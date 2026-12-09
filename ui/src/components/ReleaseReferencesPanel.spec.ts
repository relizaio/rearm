// @vitest-environment happy-dom
//
// TPF-333 (design TPF-308 4.2): the References tab of the release page. The GraphQL client is mocked;
// the popconfirm and the modal render in place, the form is a stub that counts its mounts. Where a
// row says deferred, every query (or mutate) call gets its own promise kept in `pending`, so the test
// decides the order of the answers.
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { defineComponent, h } from 'vue'
import { flushPromises, mount, RouterLinkStub, type VueWrapper } from '@vue/test-utils'
import { NDataTable } from 'naive-ui'
import {
    A, A2, B, DOC, DOC2, ORG, P, P1, P2, P2_ANSWER, P2_BY_RANGE, P3, PLAIN_DETAILS, RANGE_Q, TM, TM_DETAILS,
    describedByRows, incoming, manyReleases, outgoing, A_RANGE, A_PIN
} from '@/utils/__fixtures__/releaseReferences/fixtures'

const query = vi.fn()
const mutate = vi.fn()
vi.mock('@/utils/graphql', () => ({ default: { query: (...a: any[]) => query(...a), mutate: (...a: any[]) => mutate(...a) } }))

const { default: Panel } = await import('./ReleaseReferencesPanel.vue')
const { default: graphqlQueries } = await import('@/utils/graphqlQueries')

const clone = <T>(x: T): T => JSON.parse(JSON.stringify(x))
const RLO = '\u202E'

interface Pending { resolve: (v: any) => void, reject: (e: any) => void }
let pending: Pending[] = []
let mutations: Pending[] = []

/** Every query answers at once from the map, by release. */
function answering (answers: Record<string, any>) {
    query.mockImplementation(async (opts: any) => ({ data: clone(answers[opts.variables.releaseUuid]) }))
}
/** Every query waits until the test settles it. */
function deferredQueries () {
    query.mockImplementation(() => new Promise((resolve, reject) => { pending.push({ resolve, reject }) }))
}
function deferredMutations () {
    mutate.mockImplementation(() => new Promise((resolve, reject) => { mutations.push({ resolve, reject }) }))
}
const answer = (x: any) => ({ data: clone(x) })
const refusal = (message: string, extensions?: any) => Object.assign(new Error(message), { errors: [{ message, ...(extensions ? { extensions } : {}) }] })

// The form stub records every mount with its props and its emit.
const forms: Array<{ props: any, emit: (e: string) => void }> = []
const FormStub = defineComponent({
    name: 'ReleaseReferenceForm',
    props: ['orgUuid', 'sourceRelease', 'sourceComponent', 'outgoing', 'preset'],
    emits: ['saved', 'stale'],
    setup (props, { emit }) {
        const rec = { props, emit: (e: string) => emit(e as any) }
        forms.push(rec)
        return () => h('div', { 'data-testid': 'form-stub' })
    }
})
const ModalStub = defineComponent({
    props: { show: Boolean },
    setup (props, { slots }) { return () => props.show ? h('div', { 'data-testid': 'modal-stub' }, slots.default?.()) : null }
})
const ConfirmStub = defineComponent({
    emits: ['positive-click', 'negative-click'],
    setup (_p, { slots, emit }) {
        return () => h('div', { class: 'pc' }, [
            slots.trigger?.(),
            slots.default?.(),
            h('button', { class: 'pc-yes', onClick: () => emit('positive-click') }),
            h('button', { class: 'pc-no', onClick: () => emit('negative-click') })
        ])
    }
})
const stubs = {
    RouterLink: RouterLinkStub,
    NModal: ModalStub, Modal: ModalStub,
    NPopconfirm: ConfirmStub, Popconfirm: ConfirmStub,
    ReleaseReferenceForm: FormStub
}

const mounted: VueWrapper[] = []
function mountPanel (props: Record<string, any> = {}) {
    const w = mount(Panel, {
        props: { releaseUuid: DOC.uuid, orgUuid: ORG, component: TM_DETAILS, writable: true, ...props },
        global: { stubs }
    })
    mounted.push(w)
    return w
}

const rows = (w: VueWrapper, section: string) => w.findAll(`[data-testid="${section}-row"]`)
const tableOf = (w: VueWrapper, section: string) =>
    w.findAllComponents(NDataTable).find(t => t.attributes('data-testid') === `${section}-table`)
const linksIn = (el: any) => el.findAllComponents(RouterLinkStub).map((l: any) => l.props('to'))
const releaseLinkTo = (r: any) => ({ name: 'ReleaseView', params: { uuid: r.uuid } })
const queryCalls = () => query.mock.calls.map(c => c[0])

beforeEach(() => {
    query.mockReset()
    mutate.mockReset()
    pending = []
    mutations = []
    forms.length = 0
})
afterEach(() => {
    while (mounted.length) mounted.pop()?.unmount()
})

describe('the References tab: loading and the rows', () => {
    it('loads once and shows the Describes rows (T-2642)', async () => {
        deferredQueries()
        const w = mountPanel()
        await flushPromises()
        expect(w.find('[data-testid="references-loading"]').exists()).toBe(true)
        pending[0].resolve(answer(A))
        await flushPromises()
        expect(w.find('[data-testid="references-loading"]').exists()).toBe(false)
        const describes = rows(w, 'describes')
        expect(describes).toHaveLength(2)
        expect(describes[0].find('[data-testid="reference-pin"]').exists()).toBe(true)
        const range = describes[1]
        expect(range.find('[data-testid="reference-range"]').text()).toBe(RANGE_Q)
        expect(range.find('[data-testid="reference-standing"]').exists()).toBe(true)
        expect(range.find('[data-testid="reference-scope-line"]').text()).toBe('3 of 12 releases')
        const scopeLinks = range.findAll('[data-testid="reference-scope-release-link"]')
        expect(scopeLinks.map(l => l.findComponent(RouterLinkStub).props('to'))).toEqual([P3, P2, P1].map(releaseLinkTo))
        expect(query).toHaveBeenCalledTimes(1)
        expect(query.mock.calls[0][0]).toEqual({
            query: graphqlQueries.ReleaseReferencesOfReleaseGql,
            variables: { releaseUuid: DOC.uuid },
            fetchPolicy: 'no-cache'
        })
        // Describes and Derived from hold the outgoing links by type; Derived by and Described by the incoming ones.
        expect(rows(w, 'derived-from')).toHaveLength(1)
        expect(rows(w, 'derived-by')).toHaveLength(1)
        expect(rows(w, 'described-by')).toHaveLength(1)
        expect(rows(w, 'derived-from')[0].text()).toContain('System design')
        expect(rows(w, 'derived-by')[0].text()).toContain('Cashier app')
        expect(rows(w, 'described-by')[0].text()).toContain('System design')
        expect(rows(w, 'described-by')[0].text()).toContain('by pin')
        expect(rows(w, 'described-by')[0].text()).toContain('Specification: Architecture')
    })

    it('expands a long scope in place and words the listed and partial lines (T-2643)', async () => {
        const twelve = outgoing({ n: 1102, type: 'DESCRIBES', source: DOC, sourceComponent: TM, targetComponent: P, targetRange: 'vers:semver/>=9.0.0', rangeExtent: 'STANDING' },
            { state: 'RESOLVED', tested: 20, total: 12, noOrder: 0, releases: manyReleases(8000, 12) })
        answering({ [DOC.uuid]: { outgoing: [twelve], describedBy: [], derivedBy: [] } })
        const w = mountPanel()
        await flushPromises()
        const row = () => rows(w, 'describes')[0]
        expect(row().findAll('[data-testid="reference-scope-release-link"]')).toHaveLength(10)
        expect(row().find('[data-testid="reference-show-all"]').text()).toBe('Show all 12')
        await row().find('[data-testid="reference-show-all"]').trigger('click')
        expect(row().findAll('[data-testid="reference-scope-release-link"]')).toHaveLength(12)
        expect(row().find('[data-testid="reference-show-all"]').exists()).toBe(false)
        expect(query).toHaveBeenCalledTimes(1)

        const wide = outgoing({ n: 1103, type: 'DESCRIBES', source: DOC, sourceComponent: TM, targetComponent: P, targetRange: 'vers:semver/>=0.1.0', rangeExtent: 'STANDING' },
            { state: 'RESOLVED', tested: 5000, total: 1234, noOrder: 0, releases: manyReleases(9000, 200) })
        const partial = outgoing({ n: 1104, type: 'DESCRIBES', source: DOC, sourceComponent: TM, targetComponent: P, targetRange: 'vers:semver/>=0.2.0', rangeExtent: 'BOUNDED' },
            { state: 'PARTIAL', tested: 10000, total: 3, noOrder: 0, releases: [P3, P2, P1] })
        answering({ [DOC2.uuid]: { outgoing: [wide, partial], describedBy: [], derivedBy: [] } })
        await w.setProps({ releaseUuid: DOC2.uuid })
        await flushPromises()
        const [r1, r2] = rows(w, 'describes')
        expect(r1.text()).toContain('The newest 200 of 1234 are listed.')
        expect(r2.text()).toContain('This component has more releases than are tested: only its newest 10000 were. Older releases may be in scope too.')
    })

    it('shows only what the server serves and no count (T-2644)', async () => {
        const visible = incoming({ n: 4001, type: 'DESCRIBES', source: DOC, sourceComponent: TM, targetComponent: P, targetRelease: P2 })
        answering({ [P2.uuid]: { outgoing: [], describedBy: [visible], derivedBy: [] } })
        const w = mountPanel({ releaseUuid: P2.uuid, component: PLAIN_DETAILS })
        await flushPromises()
        expect(rows(w, 'described-by')).toHaveLength(1)
        expect(w.find('[data-testid="described-by-heading"]').text()).toBe('Described by')
        expect(w.findAll('[data-testid$="-count"]')).toHaveLength(0)
        expect(query).toHaveBeenCalledTimes(1)
        expect(mutate).not.toHaveBeenCalled()

        answering({ [P1.uuid]: { outgoing: [], describedBy: [], derivedBy: [] } })
        await w.setProps({ releaseUuid: P1.uuid })
        await flushPromises()
        const section = w.find('[data-testid="described-by-section"]')
        expect(section.text()).toBe('Described byNo document describes this release.')
        expect(rows(w, 'described-by')).toHaveLength(0)
    })

    it('renders hostile text as text and links only named routes (T-2645)', async () => {
        const bad = { ...TM, name: '<img src=x onerror=alert(1)>', documentIdentifiers: [{ idType: 'SPECIFICATION', idValue: '<b>x</b>' }] }
        const badRelease = { ...DOC, version: '"><script>x</script>' }
        const link = incoming({ n: 4101, type: 'DESCRIBES', source: badRelease, sourceComponent: bad, targetComponent: P,
            targetRange: RANGE_Q, rangeExtent: 'BOUNDED', note: `see ${RLO}here` })
        answering({ [P2.uuid]: { outgoing: [], describedBy: [link], derivedBy: [] } })
        const w = mountPanel({ releaseUuid: P2.uuid, component: PLAIN_DETAILS })
        await flushPromises()
        const text = w.text()
        expect(text).toContain('<img src=x onerror=alert(1)>')
        expect(text).toContain('"><script>x</script>')
        expect(text).toContain(RANGE_Q)
        expect(text).toContain('see [U+202E]here')
        expect(text).not.toContain(RLO)
        expect(text).toContain('<b>x</b>')
        expect(w.find('img').exists()).toBe(false)
        expect(w.find('script').exists()).toBe(false)
        expect(w.find('b').exists()).toBe(false)
        for (const to of linksIn(w)) {
            expect(typeof to).toBe('object')
            expect(['ReleaseView', 'ComponentsOfOrg', 'ProductsOfOrg']).toContain(to.name)
        }
        expect(w.find('a[href]').exists()).toBe(false)
    })

    it('shows a refused read as it comes, with Retry (T-2646)', async () => {
        query.mockRejectedValueOnce(refusal('Not authorized'))
        const w = mountPanel()
        await flushPromises()
        expect(w.find('[data-testid="references-error-text"]').text()).toBe('Not authorized')
        expect(w.find('[data-testid="describes-section"]').exists()).toBe(false)
        expect(w.find('[data-testid="described-by-section"]').exists()).toBe(false)
        answering({ [DOC.uuid]: A })
        await w.find('[data-testid="references-retry"]').trigger('click')
        await flushPromises()
        expect(query).toHaveBeenCalledTimes(2)
        expect(w.find('[data-testid="references-error"]').exists()).toBe(false)
        expect(rows(w, 'describes')).toHaveLength(2)
    })
})

describe('the References tab: controls and archive', () => {
    it('draws the controls by the write hint and the document rule (T-2647)', async () => {
        answering({ [DOC.uuid]: A, [P2.uuid]: P2_ANSWER })
        const ro = mountPanel({ writable: false })
        await flushPromises()
        for (const id of ['reference-add', 'reference-change-range', 'reference-archive']) {
            expect(ro.find(`[data-testid="${id}"]`).exists()).toBe(false)
        }

        const product = mountPanel({ releaseUuid: P2.uuid, component: PLAIN_DETAILS })
        await flushPromises()
        expect(product.find('[data-testid="reference-add"]').exists()).toBe(false)
        expect(rows(product, 'described-by')[0].find('[data-testid="reference-archive"]').exists()).toBe(true)
        // A release that is not a document shows only Described by while it has no outgoing row.
        expect(product.find('[data-testid="describes-section"]').exists()).toBe(false)

        const doc = mountPanel()
        await flushPromises()
        expect(doc.find('[data-testid="reference-add"]').exists()).toBe(true)
        const [pin, range] = rows(doc, 'describes')
        expect(pin.find('[data-testid="reference-change-range"]').exists()).toBe(false)
        expect(range.find('[data-testid="reference-change-range"]').exists()).toBe(true)
        for (const s of ['describes', 'derived-from', 'derived-by', 'described-by']) {
            for (const r of rows(doc, s)) expect(r.find('[data-testid="reference-archive"]').exists()).toBe(true)
        }
    })

    it('shows a section of a release that is not a document when it has a row', async () => {
        answering({ [P2.uuid]: { outgoing: [A_PIN], describedBy: [], derivedBy: [] } })
        const w = mountPanel({ releaseUuid: P2.uuid, component: PLAIN_DETAILS })
        await flushPromises()
        expect(rows(w, 'describes')).toHaveLength(1)
        expect(w.find('[data-testid="derived-from-section"]').exists()).toBe(false)
    })

    it('archives on confirm, reloads, and words the confirmation per row (T-2648)', async () => {
        answering({ [P2.uuid]: P2_ANSWER })
        const w = mountPanel({ releaseUuid: P2.uuid, component: PLAIN_DETAILS })
        await flushPromises()
        const [byPin, byRange] = rows(w, 'described-by')
        await byPin.find('[data-testid="reference-archive"]').trigger('click')
        const pinText = byPin.find('[data-testid="archive-confirm-text"]').text()
        expect(pinText).toBe('Archive this link?It stays stored as archived and is no longer listed on either release.')
        expect(pinText).not.toContain('every release')
        expect(pinText).not.toContain(RANGE_Q)

        const rangeText = byRange.find('[data-testid="archive-confirm-text"]').text()
        expect(rangeText).toContain(RANGE_Q)
        expect(rangeText).toContain('Threat model')
        expect(rangeText).toContain('Payments')
        expect(rangeText).toContain('later ones included')
        expect(rangeText).toContain('not only from this release')

        // cancel sends nothing
        await byRange.find('.pc-no').trigger('click')
        expect(mutate).not.toHaveBeenCalled()
        expect(query).toHaveBeenCalledTimes(1)

        mutate.mockResolvedValueOnce({ data: { archiveReleaseReference: { uuid: P2_BY_RANGE.uuid, status: 'ARCHIVED' } } })
        await byRange.find('.pc-yes').trigger('click')
        await flushPromises()
        expect(mutate).toHaveBeenCalledWith({ mutation: graphqlQueries.ArchiveReleaseReferenceGql, variables: { uuid: P2_BY_RANGE.uuid } })
        expect(query).toHaveBeenCalledTimes(2)

        mutate.mockRejectedValueOnce(refusal('Not authorized'))
        await rows(w, 'described-by')[0].find('.pc-yes').trigger('click')
        await flushPromises()
        expect(w.find('[data-testid="references-archive-error"]').text()).toBe('Not authorized')
        expect(rows(w, 'described-by')).toHaveLength(2)
        expect(query).toHaveBeenCalledTimes(2)
    })

    it('words a bounded range from the product side and a range from the document side (T-2648)', async () => {
        const bounded = { ...P2_BY_RANGE, rangeExtent: 'BOUNDED' }
        answering({ [P2.uuid]: { outgoing: [], describedBy: [bounded], derivedBy: [] }, [DOC.uuid]: A })
        const product = mountPanel({ releaseUuid: P2.uuid, component: PLAIN_DETAILS })
        await flushPromises()
        const t = rows(product, 'described-by')[0].find('[data-testid="archive-confirm-text"]').text()
        expect(t).toContain('not only from this release')
        expect(t).not.toContain('later ones included')

        const doc = mountPanel()
        await flushPromises()
        const own = rows(doc, 'describes')[1].find('[data-testid="archive-confirm-text"]').text()
        expect(own).toContain(RANGE_Q)
        expect(own).toContain('ends that for all of them')
        expect(own).not.toContain('not only from this release')
    })
})

describe('the References tab: styles of what the render functions draw (F-1)', () => {
    // The table's cells and the popconfirm's content are drawn outside the panel's scope, so their
    // styles have to be on the elements themselves: a rule of the scoped block would not reach them.
    const styleOf = (el: any) => (el.element as HTMLElement).style

    it('holds every archive confirmation to 480px and wraps it anywhere (3.6)', async () => {
        answering({ [P2.uuid]: P2_ANSWER, [DOC.uuid]: A })
        const product = mountPanel({ releaseUuid: P2.uuid, component: PLAIN_DETAILS })
        const doc = mountPanel()
        await flushPromises()
        const confirms = [
            ...product.findAll('[data-testid="archive-confirm-text"]'),
            ...doc.findAll('[data-testid="archive-confirm-text"]')
        ]
        const allRows = (w: VueWrapper) => ['describes', 'derived-from', 'derived-by', 'described-by']
            .reduce((n, section) => n + rows(w, section).length, 0)
        expect(confirms).toHaveLength(allRows(product) + allRows(doc))
        expect(confirms.length).toBeGreaterThanOrEqual(4)
        for (const c of confirms) {
            expect(styleOf(c).maxWidth).toBe('480px')
            expect(styleOf(c).overflowWrap).toBe('anywhere')
        }
    })

    it('sets each range apart from the name and the releases in scope apart from each other', async () => {
        const twelve = outgoing({ n: 1105, type: 'DESCRIBES', source: DOC, sourceComponent: TM, targetComponent: P, targetRange: 'vers:semver/>=9.0.0', rangeExtent: 'STANDING' },
            { state: 'PARTIAL', tested: 20, total: 12, noOrder: 0, releases: manyReleases(8100, 12) })
        answering({ [DOC.uuid]: { outgoing: [twelve], describedBy: [], derivedBy: [] }, [P2.uuid]: P2_ANSWER })
        const doc = mountPanel()
        const product = mountPanel({ releaseUuid: P2.uuid, component: PLAIN_DETAILS })
        await flushPromises()
        const ranges = [
            ...rows(doc, 'describes')[0].findAll('[data-testid="reference-range"]'),
            ...product.findAll('[data-testid="reference-range"]')
        ]
        expect(ranges).toHaveLength(2)
        for (const r of ranges) {
            expect(styleOf(r).marginLeft).toBe('6px')
            expect(styleOf(r).marginRight).toBe('6px')
            expect(styleOf(r).overflowWrap).toBe('anywhere')
        }
        const row = rows(doc, 'describes')[0]
        const released = row.findAll('.reference-scope-release')
        expect(released).toHaveLength(10)
        for (const r of released) expect(styleOf(r).marginRight).toBe('10px')
        expect(styleOf(row.find('.reference-scope')).marginTop).toBe('4px')
        const notes = row.findAll('[data-testid="reference-scope-note"]')
        expect(notes.length).toBeGreaterThan(0)
        for (const n of notes) expect(styleOf(n).color).toBe('var(--n-text-color-3, #666)')
    })
})

// happy-dom does no layout, so these rows pin the inline declarations a browser lays the row, the
// confirmation and the table out by; the measured result is the tester's browser check.
describe('the References tab: the parts of a row, the confirmation height and the Note column', () => {
    const styleOf = (el: any) => (el.element as HTMLElement).style
    const SECTIONS = ['describes', 'derived-from', 'derived-by', 'described-by']
    const childIds = (main: any) => [...(main.element as HTMLElement).children].map(c => c.getAttribute('data-testid'))

    it('lays out every Release cell as wrapping flex items 6px apart, the scope on its own line (F-3)', async () => {
        answering({ [DOC.uuid]: A, [P2.uuid]: P2_ANSWER })
        const doc = mountPanel()
        const product = mountPanel({ releaseUuid: P2.uuid, component: PLAIN_DETAILS })
        await flushPromises()
        const mains = [...doc.findAll('.reference-main'), ...product.findAll('.reference-main')]
        const allRows = (w: VueWrapper) => SECTIONS.reduce((n, section) => n + rows(w, section).length, 0)
        expect(mains).toHaveLength(allRows(doc) + allRows(product))
        for (const m of mains) {
            expect(styleOf(m).display).toBe('flex')
            expect(styleOf(m).flexWrap).toBe('wrap')
            expect(styleOf(m).columnGap).toBe('6px')
        }
        // The parts are the cell's own children, so the gap is between each two of them.
        const main = (section: string, i = 0) => rows(doc, section)[i].find('.reference-main')
        expect(childIds(main('derived-from'))).toEqual(['reference-component-link', 'reference-release-link', null])
        expect(childIds(main('describes', 0)).slice(0, 3)).toEqual(['reference-component-link', 'reference-pin', 'reference-release-link'])
        const byIds = childIds(main('described-by'))
        expect(byIds[0]).toBe('reference-component-link')
        expect(byIds.filter(id => id === 'reference-identifier-tag')).toHaveLength(1)
        expect(byIds.indexOf('reference-identifier-tag')).toBeLessThan(byIds.indexOf('reference-release-link'))
        const scope = rows(doc, 'describes')[1].find('.reference-scope')
        expect(scope.element.parentElement).toBe(main('describes', 1).element)
        expect(styleOf(scope).flexBasis).toBe('100%')
    })

    it('bounds every archive confirmation to half the window less its frame and scrolls a longer text in it (F-4)', async () => {
        answering({ [DOC.uuid]: A, [P2.uuid]: P2_ANSWER })
        const doc = mountPanel()
        const product = mountPanel({ releaseUuid: P2.uuid, component: PLAIN_DETAILS })
        await flushPromises()
        const confirms = [...doc.findAll('[data-testid="archive-confirm-text"]'), ...product.findAll('[data-testid="archive-confirm-text"]')]
        expect(confirms.length).toBeGreaterThanOrEqual(6)
        for (const c of confirms) {
            expect(styleOf(c).maxHeight).toBe('max(120px, calc(50vh - 100px))')
            expect(styleOf(c).overflowY).toBe('auto')
            // The question is the block's first line, where its scroll starts.
            expect((c.element as HTMLElement).firstElementChild?.textContent).toMatch(/^Archive this /)
        }
    })

    it('gives the Note column a width of its own beside the fixed Created and actions columns (F-5)', async () => {
        answering({ [DOC.uuid]: A })
        const doc = mountPanel()
        const reader = mountPanel({ writable: false })
        await flushPromises()
        for (const section of SECTIONS) {
            const keys = (w: VueWrapper) => (tableOf(w, section)!.props('columns') as any[]).map(c => [c.key, c.width])
            expect(keys(doc)).toEqual([['main', undefined], ['note', 240], ['createdDate', 170], ['actions', 190]])
            expect(keys(reader)).toEqual([['main', undefined], ['note', 240], ['createdDate', 170]])
            const cols = tableOf(doc, section)!.findAll('col').map(c => styleOf(c).width)
            expect(cols).toEqual(['', '240px', '170px', '190px'])
        }
    })
})

describe('the References tab: the release changes', () => {
    it('puts back what belonged to the previous release (T-2654)', async () => {
        deferredQueries()
        deferredMutations()
        const wide = { ...A, outgoing: [A_PIN, { ...A_RANGE, scope: { ...A_RANGE.scope, total: 12, releases: manyReleases(8100, 12) } }] }
        const w = mountPanel()
        await flushPromises()
        pending[0].resolve(answer(wide))
        await flushPromises()
        await rows(w, 'describes')[1].find('[data-testid="reference-show-all"]').trigger('click')
        expect(rows(w, 'describes')[1].findAll('[data-testid="reference-scope-release-link"]')).toHaveLength(12)
        await w.find('[data-testid="reference-add"]').trigger('click')
        expect(w.find('[data-testid="form-stub"]').exists()).toBe(true)
        await rows(w, 'describes')[0].find('.pc-yes').trigger('click')
        mutations[0].reject(refusal('Not authorized'))
        await flushPromises()
        expect(w.find('[data-testid="references-archive-error"]').exists()).toBe(true)

        await w.setProps({ releaseUuid: DOC2.uuid })
        await flushPromises()
        expect(query).toHaveBeenCalledTimes(2)
        expect(query.mock.calls[1][0].variables).toEqual({ releaseUuid: DOC2.uuid })
        expect(w.find('[data-testid="references-loading"]').exists()).toBe(true)
        for (const s of ['describes', 'derived-from', 'derived-by', 'described-by']) expect(rows(w, s)).toHaveLength(0)
        expect(w.find('[data-testid="form-stub"]').exists()).toBe(false)
        expect(w.find('[data-testid="references-error"]').exists()).toBe(false)
        expect(w.find('[data-testid="references-archive-error"]').exists()).toBe(false)

        pending[1].resolve(answer(B))
        await flushPromises()
        expect(w.text()).toContain('Quotas')
        expect(w.text()).not.toContain('Payments')
        const range = rows(w, 'describes')[1]
        expect(range.findAll('[data-testid="reference-scope-release-link"]')).toHaveLength(10)
        expect(range.find('[data-testid="reference-show-all"]').exists()).toBe(true)
    })

    it('applies only the answer of the latest load (T-2655)', async () => {
        deferredQueries()
        // (a) the earlier release answers last
        let w = mountPanel()
        await flushPromises()
        await w.setProps({ releaseUuid: DOC2.uuid })
        await flushPromises()
        pending[1].resolve(answer(B))
        await flushPromises()
        expect(w.text()).toContain('Quotas')
        pending[0].resolve(answer(A))
        await flushPromises()
        expect(w.text()).toContain('Quotas')
        expect(w.text()).not.toContain('Payments')
        expect(w.find('[data-testid="references-loading"]').exists()).toBe(false)

        // (b) the earlier release is refused last
        pending = []
        w = mountPanel()
        await flushPromises()
        await w.setProps({ releaseUuid: DOC2.uuid })
        await flushPromises()
        pending[1].resolve(answer(B))
        await flushPromises()
        pending[0].reject(refusal('Not authorized'))
        await flushPromises()
        expect(w.find('[data-testid="references-error"]').exists()).toBe(false)
        expect(w.find('[data-testid="references-retry"]').exists()).toBe(false)
        expect(w.text()).toContain('Quotas')

        // (c) one release, two loads answered in the wrong order
        pending = []
        forms.length = 0
        w = mountPanel()
        await flushPromises()
        pending[0].resolve(answer(A))
        await flushPromises()
        await w.find('[data-testid="reference-add"]').trigger('click')
        forms[0].emit('stale')
        await flushPromises()
        forms[0].emit('saved')
        await flushPromises()
        expect(pending).toHaveLength(3)
        pending[2].resolve(answer(A2))
        await flushPromises()
        pending[1].resolve(answer(A))
        await flushPromises()
        expect(rows(w, 'describes')).toHaveLength(3)
        expect(w.text()).toContain('Ledger library')
    })

    it('reloads on a change of the release only, and opens a new form every time (T-2656)', async () => {
        answering({ [DOC.uuid]: A })
        const w = mountPanel()
        await flushPromises()
        await w.find('[data-testid="reference-add"]').trigger('click')
        expect(forms).toHaveLength(1)
        await w.setProps({ component: { ...TM_DETAILS } })
        await w.setProps({ releaseUuid: DOC.uuid })
        await flushPromises()
        expect(query).toHaveBeenCalledTimes(1)
        expect(forms).toHaveLength(1)
        expect(w.find('[data-testid="form-stub"]').exists()).toBe(true)
        await w.setProps({ component: { ...TM_DETAILS, identifiers: [] } })
        await flushPromises()
        expect(query).toHaveBeenCalledTimes(1)
        expect(w.find('[data-testid="reference-add"]').exists()).toBe(false)

        // (b) a new form at every opening
        forms.length = 0
        const v = mountPanel()
        await flushPromises()
        await rows(v, 'describes')[1].find('[data-testid="reference-change-range"]').trigger('click')
        expect(forms).toHaveLength(1)
        expect(forms[0].props.preset).toEqual({ targetComponent: A_RANGE.targetComponent, targetRange: RANGE_Q })
        expect(forms[0].props.outgoing.map((l: any) => l.uuid)).toEqual(A.outgoing.map(l => l.uuid))
        ;(v.findComponent(ModalStub).vm as any).$emit('update:show', false)
        await flushPromises()
        expect(v.find('[data-testid="form-stub"]').exists()).toBe(false)
        await v.find('[data-testid="reference-add"]').trigger('click')
        expect(forms).toHaveLength(2)
        expect(forms[1].props.preset).toBeNull()
        expect(forms[1].props.sourceRelease).toBe(DOC.uuid)
        expect(forms[1].props.orgUuid).toBe(ORG)
    })

    it('shows a write answer only under the release it was started on (T-2659)', async () => {
        for (const outcome of ['reject', 'resolve'] as const) {
            query.mockReset()
            mutations = []
            answering({ [DOC.uuid]: A, [DOC2.uuid]: B })
            deferredMutations()
            const w = mountPanel()
            await flushPromises()
            await rows(w, 'describes')[0].find('.pc-yes').trigger('click')
            await w.setProps({ releaseUuid: DOC2.uuid })
            await flushPromises()
            expect(w.text()).toContain('Quotas')
            const callsBefore = query.mock.calls.length
            if (outcome === 'reject') {
                mutations[0].reject(refusal('Not authorized'))
                await flushPromises()
                expect(w.find('[data-testid="references-archive-error"]').exists()).toBe(false)
                expect(w.text()).toContain('Quotas')
                expect(query.mock.calls.length).toBe(callsBefore)
            } else {
                mutations[0].resolve({ data: { archiveReleaseReference: { uuid: A_PIN.uuid, status: 'ARCHIVED' } } })
                await flushPromises()
                expect(query.mock.calls.length).toBe(callsBefore + 1)
                expect(query.mock.calls[callsBefore][0].variables).toEqual({ releaseUuid: DOC2.uuid })
                for (const c of queryCalls().slice(1)) expect(c.variables.releaseUuid).not.toBe(DOC.uuid)
            }
        }
    })

    it('keeps the page of each table, or puts it back (T-2661)', async () => {
        const fiftyOne = describedByRows(51)
        let served: any[] = fiftyOne
        query.mockImplementation(async () => ({ data: clone({ outgoing: [], describedBy: served, derivedBy: [] }) }))
        const w = mountPanel({ releaseUuid: P2.uuid, component: PLAIN_DETAILS })
        await flushPromises()
        const pagination = () => tableOf(w, 'described-by')!.props('pagination') as any
        expect(pagination().page).toBe(1)
        expect(pagination().pageSize).toBe(50)
        pagination().onUpdatePage(2)
        await flushPromises()
        expect(pagination().page).toBe(2)
        expect(rows(w, 'described-by')).toHaveLength(1)

        served = fiftyOne.slice(0, 50)
        mutate.mockResolvedValueOnce({ data: { archiveReleaseReference: { uuid: fiftyOne[50].uuid, status: 'ARCHIVED' } } })
        await rows(w, 'described-by')[0].find('.pc-yes').trigger('click')
        await flushPromises()
        expect(mutate.mock.calls[0][0].variables).toEqual({ uuid: fiftyOne[50].uuid })
        expect(pagination().page).toBe(1)
        expect(tableOf(w, 'described-by')!.props('data')).toHaveLength(50)

        // a release change puts every table back on its first page
        served = fiftyOne
        const v = mountPanel({ releaseUuid: P2.uuid, component: PLAIN_DETAILS })
        await flushPromises()
        ;(tableOf(v, 'described-by')!.props('pagination') as any).onUpdatePage(2)
        await flushPromises()
        expect((tableOf(v, 'described-by')!.props('pagination') as any).page).toBe(2)
        await v.setProps({ releaseUuid: P3.uuid })
        await flushPromises()
        expect((tableOf(v, 'described-by')!.props('pagination') as any).page).toBe(1)
    })
})
