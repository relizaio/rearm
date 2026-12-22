// @vitest-environment happy-dom
//
// FDAW-22 row 14 (3.6 item 2): the gap editor mounted. The three tabs, the headline, the source and missing rows,
// the actions and their emits, the org-write sentence, the load error (never zeros), the tab following initialFact,
// and every value bound as text.
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { readFileSync } from 'fs'
import { resolve } from 'path'

const query = vi.fn()
vi.mock('@/utils/graphql', () => ({ default: { query: (...a: any[]) => query(...a) } }))

const { default: Editor } = await import('./SupportGapEditor.vue')
const { GAP_ORG_WRITE_SENTENCE, headline } = await import('@/utils/supportGaps')
const { missing, summary } = await import('@/utils/supportGapsFixtures')

const source = readFileSync(resolve(__dirname, 'SupportGapEditor.vue'), 'utf8')

const FACTS = [summary('SUPPORT_DATA', { missingDev: 2 }), summary('END_OF_SUPPORT', { withdrawn: 1,
    withdrawnGroups: [{ kind: 'WITHDRAWN', count: 1, basis: 'DATE' }] }), summary('SUPPLIER')]
const answer = (facts: any[] = FACTS) => ({ data: { releaseSupportGaps: { release: 'rel-1', facts } } })

async function mountEditor (props: any = {}) {
    const w = mount(Editor, { props: { releaseUuid: 'rel-1', canWriteOrg: true, ...props }, attachTo: document.body })
    await flushPromises()
    return w
}
const testid = (w: any, id: string) => w.find(`[data-testid="${id}"]`)
const buttons = (w: any, id: string) => w.findAll(`[data-testid="${id}"]`)

beforeEach(() => {
    query.mockReset()
    document.body.innerHTML = ''
})

describe('SupportGapEditor', () => {
    it('loads once on mount with the release and shows the first tab', async () => {
        query.mockResolvedValue(answer())
        const w = await mountEditor()
        expect(query).toHaveBeenCalledTimes(1)
        expect(query.mock.calls[0][0].variables).toEqual({ releaseUuid: 'rel-1' })
        expect(testid(w, 'gap-headline-SUPPORT_DATA').text()).toBe(headline(FACTS[0]))
        expect(testid(w, 'gap-missing-heading-SUPPORT_DATA').text()).toBe('No support assessment')
        const text = testid(w, 'gap-missing-SUPPORT_DATA').text()
        expect(text).toContain('classified Dev (out of the SBOM of TEA publications and FDA packages, and by default of the release SBOM export): 2')
        expect(text).toContain('npm: 40')
        expect(text).toContain('npm/@acme: 30')
        expect(text).toContain('npm, no namespace: 10')
        expect(testid(w, 'gap-sources-SUPPORT_DATA').text()).toContain('rule npm maintained v3: 380')
        w.unmount()
    })

    it('Show components emits the group and its filter; Bulk assessment and Make a rule emit their prefills', async () => {
        query.mockResolvedValue(answer())
        const w = await mountEditor()
        const table = testid(w, 'gap-missing-SUPPORT_DATA')
        const show = table.findAll('[data-testid="gap-action-SHOW"]')
        await show[1].trigger('click')
        expect(w.emitted('show-components')![0]).toEqual(['SUPPORT_DATA', missing('npm', 'TYPE', null, 40),
            { fact: 'SUPPORT_DATA', kind: 'MISSING', namespaceForm: 'TYPE', type: 'npm' }])
        await table.findAll('[data-testid="gap-action-BULK_SUPPORT"]')[0].trigger('click')
        expect(w.emitted('open-bulk')![0]).toEqual(['support', { form: 'TYPE', type: 'npm', namespace: '' }])
        await table.findAll('[data-testid="gap-action-MAKE_RULE"]')[2].trigger('click')
        expect(w.emitted('open-rule')![0]).toEqual([{ field: 'SUPPORT', form: 'NAMESPACE', type: 'npm', namespace: '@acme' }])
        await testid(w, 'gap-sources-SUPPORT_DATA').find('[data-testid="gap-action-OPEN_RULES"]').trigger('click')
        expect(w.emitted('open-rule')![1]).toEqual([null])
        w.unmount()
    })

    it('without organization write: the writes are disabled with the sentence, Show components is not', async () => {
        query.mockResolvedValue(answer())
        const w = await mountEditor({ canWriteOrg: false })
        expect(testid(w, 'gap-org-write').text()).toBe(GAP_ORG_WRITE_SENTENCE)
        for (const b of buttons(w, 'gap-action-BULK_SUPPORT')) {
            expect((b.element as HTMLButtonElement).disabled).toBe(true)
            expect(b.attributes('title')).toBe(GAP_ORG_WRITE_SENTENCE)
        }
        for (const b of buttons(w, 'gap-action-SHOW')) expect((b.element as HTMLButtonElement).disabled).toBe(false)
        w.unmount()
    })

    it('follows initialFact, also while open; the end-of-support tab shows the withdrawn line', async () => {
        query.mockResolvedValue(answer())
        const w = await mountEditor({ initialFact: 'SUPPLIER' })
        expect(testid(w, 'gap-headline-SUPPLIER').exists()).toBe(true)
        expect(w.findAll('[data-testid="gap-supplier-note"]').map((n: any) => n.text())).toContain('Each component'
            + ' here needs its own supplier: open the components, or make a rule by name in SBOM Rules.')
        await w.setProps({ initialFact: 'END_OF_SUPPORT' })
        await flushPromises()
        expect(testid(w, 'gap-withdrawn-line').text()).toBe('1 component holds an end of support on a withdrawn assessment. A bulk assessment that records'
            + ' only a justified unknown skips it. Any other bulk assessment attests it again as a whole: what'
            + ' it held becomes current again, except what the assessment gives, and one that gives a justified'
            + ' unknown fails on it if it holds a date. To change it alone, edit it.')
        expect(testid(w, 'gap-withdrawn').text()).toContain('dated, on a withdrawn assessment: 1')
        w.unmount()
    })

    // 3.7a (round 3, T-3 and T-2): the rendered texts, as literals.
    it('renders each tab heading, Reload, the empty fact and the withdrawn unknown row as their exact texts', async () => {
        const eos = summary('END_OF_SUPPORT', { withdrawn: 1, withdrawnGroups: [{ kind: 'WITHDRAWN', count: 1,
            basis: 'UNKNOWN' }] })
        query.mockResolvedValue(answer([summary('SUPPORT_DATA'), eos, summary('SUPPLIER')]))
        const w = await mountEditor()
        expect(testid(w, 'gap-reload').text()).toBe('Reload')
        expect(testid(w, 'gap-missing-heading-SUPPORT_DATA').text()).toBe('No support assessment')
        await w.setProps({ initialFact: 'END_OF_SUPPORT' })
        await flushPromises()
        expect(testid(w, 'gap-missing-heading-END_OF_SUPPORT').text()).toBe('No end of support')
        expect(testid(w, 'gap-withdrawn').text()).toContain('justified unknown, on a withdrawn assessment: 1')
        await w.setProps({ initialFact: 'SUPPLIER' })
        await flushPromises()
        expect(testid(w, 'gap-missing-heading-SUPPLIER').text()).toBe('No supplier held in ReARM')
        w.unmount()

        query.mockResolvedValue(answer([summary('SUPPORT_DATA', { total: 0, filled: 0, missing: 0, sources: [],
            missingByType: [], missingByNamespace: [] }), summary('END_OF_SUPPORT'), summary('SUPPLIER')]))
        const empty = await mountEditor()
        expect(testid(empty, 'gap-headline-SUPPORT_DATA').text()).toBe('This release has no components to assess.')
        expect(testid(empty, 'gap-missing-heading-SUPPORT_DATA').exists()).toBe(false)
        empty.unmount()
    })

    it('a failed load shows the error and never zeros; Reload reads again', async () => {
        query.mockRejectedValueOnce(new Error('Validation error (FieldUndefined@[releaseSupportGaps])'))
        const w = await mountEditor()
        expect(testid(w, 'gap-load-error').text()).toContain('Could not load the gaps: ')
        expect(testid(w, 'gap-tabs').exists()).toBe(false)
        expect(buttons(w, 'gap-action-SHOW').length).toBe(0)
        query.mockResolvedValueOnce(answer())
        await testid(w, 'gap-reload').trigger('click')
        await flushPromises()
        expect(testid(w, 'gap-load-error').exists()).toBe(false)
        expect(testid(w, 'gap-tabs').exists()).toBe(true)
        w.unmount()
    })

    it('spins while loading', async () => {
        let resolve: (v: any) => void = () => {}
        query.mockReturnValueOnce(new Promise((r) => { resolve = r }))
        const w = mount(Editor, { props: { releaseUuid: 'rel-1', canWriteOrg: true }, attachTo: document.body })
        await flushPromises()
        expect((testid(w, 'gap-reload').element as HTMLButtonElement).disabled).toBe(true)
        expect(w.findComponent({ name: 'Spin' }).props('show')).toBe(true)
        resolve(answer())
        await flushPromises()
        expect(w.findComponent({ name: 'Spin' }).props('show')).toBe(false)
        w.unmount()
    })

    it('reloads when the release changes', async () => {
        query.mockResolvedValue(answer())
        const w = await mountEditor()
        await w.setProps({ releaseUuid: 'rel-2' })
        await flushPromises()
        expect(query.mock.calls[1][0].variables).toEqual({ releaseUuid: 'rel-2' })
        w.unmount()
    })

    it('renders a namespace as text: markup in it creates no element', async () => {
        const evil = '<img src=x onerror=alert(1)>'
        query.mockResolvedValue(answer([summary('SUPPLIER', { missingByNamespace: [missing('npm', 'NAMESPACE', evil, 3)] })]))
        const w = await mountEditor({ initialFact: 'SUPPLIER' })
        expect(testid(w, 'gap-missing-SUPPLIER').text()).toContain(`npm/${evil}: 3`)
        expect(w.find('img').exists()).toBe(false)
        w.unmount()
    })

    it.each([/\bv-html\b/, /\binnerHTML\b/, /<n-space/, /NSpace/])('holds no %s', (re) => {
        expect(source).not.toMatch(re)
    })
})
