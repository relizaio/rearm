// @vitest-environment happy-dom
//
// FDAW-165 T-11: the Confirm for this release dialog. The GraphQL client and the notification are mocked and the
// dialog renders in place (the teleporting modal is stubbed).
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { readFileSync } from 'fs'
import { resolve } from 'path'

const query = vi.fn()
const mutate = vi.fn()
vi.mock('@/utils/graphql', () => ({ default: { query: (q: any) => query(q), mutate: (m: any) => mutate(m) } }))
const success = vi.fn()
vi.mock('naive-ui', async (orig) => ({ ...(await orig() as any), useNotification: () => ({ success, error: vi.fn() }) }))

const { default: Modal } = await import('./ConfirmOrgAssessmentsModal.vue')
const { NCheckbox } = await import('naive-ui')

const COMPLETE = {
    orgAnalysis: '11111111-1111-1111-1111-111111111111', entryAt: '2026-10-01T08:15:42.123456Z',
    vulnId: 'CVE-2099-0001', purl: 'pkg:npm/left-pad@1.3.0', state: 'NOT_AFFECTED', justification: 'CODE_NOT_REACHABLE',
    details: 'The device never loads it.\nChecked in the build graph.', analyst: 'Dana Analyst (dana@example.com)',
    assessedAt: '2026-10-01 08:15 UTC', complete: true,
}
const SECOND = { ...COMPLETE, orgAnalysis: '22222222-2222-2222-2222-222222222222', entryAt: '2026-10-02T09:00:00Z',
    vulnId: 'CVE-2099-0002', state: 'FALSE_POSITIVE', justification: null, details: 'Not this package.' }
const INCOMPLETE = { ...COMPLETE, orgAnalysis: '33333333-3333-3333-3333-333333333333', entryAt: '2026-10-03T10:00:00Z',
    vulnId: 'CVE-2099-0003', state: 'IN_TRIAGE', justification: null, details: 'Looking.', complete: false }
const INCOMPLETE_TEXT = 'Not complete: complete the organization-wide assessment, or assess the finding for this release'

const global = { stubs: { Modal: { props: ['show'], template: '<div v-if="show"><slot/></div>' } } }

function answer (list: any[]) {
    query.mockResolvedValue({ data: { orgAssessmentsToConfirm: list } })
}

async function open (list: any[] = [COMPLETE, SECOND, INCOMPLETE]) {
    answer(list)
    const w = mount(Modal, {
        props: { show: true, releaseUuid: 'r1', componentName: 'Infusion pump', releaseVersion: '4.2.0' }, global,
    })
    await flushPromises()
    return w
}
const entries = (w: any) => w.findAll('[data-testid="confirm-org-assessments-entry"]')
const boxes = (w: any) => w.findAllComponents(NCheckbox)
const button = (w: any) => w.find('[data-testid="confirm-org-assessments-confirm"]')
async function check (w: any, i: number) {
    boxes(w)[i].vm.$emit('update:checked', true)
    await flushPromises()
}

beforeEach(() => {
    query.mockReset()
    mutate.mockReset()
    success.mockReset()
})

describe('ConfirmOrgAssessmentsModal (FDAW-165 T-11)', () => {
    it('loads the list of the release and renders each row: labels, full explanation, analyst, date', async () => {
        const w = await open()
        expect(query).toHaveBeenCalledTimes(1)
        expect(query.mock.calls[0][0].variables).toEqual({ release: 'r1' })
        const rows = entries(w)
        expect(rows).toHaveLength(3)
        const first = rows[0].text()
        expect(first).toContain('CVE-2099-0001 on pkg:npm/left-pad@1.3.0')
        expect(first).toContain('Not Affected')
        expect(first).toContain('Code Not Reachable')
        expect(first).toContain('Dana Analyst (dana@example.com)')
        expect(first).toContain('2026-10-01 08:15 UTC')
        expect(rows[0].find('[data-testid="confirm-org-assessments-details"]').element.textContent)
            .toBe('The device never loads it.\nChecked in the build graph.')
        expect(first).not.toContain('NOT_AFFECTED')
    })

    it('an incomplete row has no checkbox and shows its sentence', async () => {
        const w = await open()
        const rows = entries(w)
        expect(rows[2].find('[data-testid="confirm-org-assessments-check"]').exists()).toBe(false)
        expect(rows[2].find('[data-testid="confirm-org-assessments-incomplete"]').text()).toBe(INCOMPLETE_TEXT)
        expect(rows[0].find('[data-testid="confirm-org-assessments-incomplete"]').exists()).toBe(false)
        expect(boxes(w)).toHaveLength(2)
    })

    it('nothing is preselected and the button is disabled at 0; it counts the selection (FDAW-319)', async () => {
        const w = await open()
        expect(boxes(w).map((b: any) => b.props('checked'))).toEqual([false, false])
        expect(button(w).text()).toBe('Confirm for this release')
        expect(button(w).text()).not.toMatch(/\d/)
        expect(button(w).attributes('disabled')).toBeDefined()
        await check(w, 1)
        expect(button(w).text()).toBe('Confirm 1 for this release')
        expect(button(w).attributes('disabled')).toBeUndefined()
        boxes(w)[1].vm.$emit('update:checked', false)
        await flushPromises()
        expect(button(w).text()).toBe('Confirm for this release')
        expect(button(w).attributes('disabled')).toBeDefined()
    })

    it('Select all complete selects only the complete rows', async () => {
        const w = await open()
        await w.find('[data-testid="confirm-org-assessments-select-all"]').trigger('click')
        await flushPromises()
        expect(boxes(w).map((b: any) => b.props('checked'))).toEqual([true, true])
        expect(button(w).text()).toBe('Confirm 2 for this release')
    })

    it('the statement names the component and version', async () => {
        const w = await open()
        expect(w.find('[data-testid="confirm-org-assessments-statement"]').text()).toBe('I confirm that each selected'
            + ' organization-wide assessment is true for Infusion pump 4.2.0. ReARM records it as this release\'s'
            + ' assessment, under my name.')
    })

    it('sends the loaded orgAnalysis and entryAt; success notifies and emits confirmed', async () => {
        mutate.mockResolvedValue({ data: { confirmOrgAssessmentsForRelease: [{ uuid: 'a' }, { uuid: 'b' }] } })
        const w = await open()
        await w.find('[data-testid="confirm-org-assessments-select-all"]').trigger('click')
        await button(w).trigger('click')
        await flushPromises()
        expect(mutate).toHaveBeenCalledTimes(1)
        expect(mutate.mock.calls[0][0].variables).toEqual({
            release: 'r1',
            confirmations: [
                { orgAnalysis: COMPLETE.orgAnalysis, entryAt: COMPLETE.entryAt },
                { orgAnalysis: SECOND.orgAnalysis, entryAt: SECOND.entryAt },
            ],
        })
        expect(success).toHaveBeenCalledTimes(1)
        expect(success.mock.calls[0][0].content).toBe('2 assessments confirmed for this release. Rebuild the draft to use them.')
        expect(w.emitted('confirmed')).toEqual([[2]])
        expect(w.emitted('update:show')).toEqual([[false]])
    })

    it('one confirmation says "1 assessment" (FDAW-319 D-2)', async () => {
        mutate.mockResolvedValue({ data: { confirmOrgAssessmentsForRelease: [{ uuid: 'a' }] } })
        const w = await open()
        await check(w, 0)
        await button(w).trigger('click')
        await flushPromises()
        expect(success).toHaveBeenCalledTimes(1)
        expect(success.mock.calls[0][0].content).toBe('1 assessment confirmed for this release. Rebuild the draft to use them.')
        expect(w.emitted('confirmed')).toEqual([[1]])
    })

    it('a refusal shows the server text and reloads the list', async () => {
        const text = 'CVE-2099-0001 on pkg:npm/left-pad@1.3.0: the organization-wide assessment changed since you opened'
            + ' it; reload and review it again'
        mutate.mockRejectedValue({ graphQLErrors: [{ message: text }] })
        const w = await open()
        await check(w, 0)
        answer([SECOND])
        await button(w).trigger('click')
        await flushPromises()
        expect(w.find('[data-testid="confirm-org-assessments-refusal"]').text()).toBe(text)
        expect(query).toHaveBeenCalledTimes(2)
        expect(entries(w)).toHaveLength(1)
        expect(button(w).text()).toBe('Confirm for this release')
        expect(w.emitted('confirmed')).toBeUndefined()
        expect(success).not.toHaveBeenCalled()
    })

    it('(a) the source has no v-html and no innerHTML, comments included', () => {
        const source = readFileSync(resolve(__dirname, 'ConfirmOrgAssessmentsModal.vue'), 'utf8')
        expect(source).not.toContain('v-html')
        expect(source).not.toContain('innerHTML')
    })

    it('(b) markup in an explanation stays literal text and its line break is kept with CSS', async () => {
        const details = '<img src=x onerror=alert(1)>\nsecond line'
        const w = await open([{ ...COMPLETE, details }])
        expect(w.find('img').exists()).toBe(false)
        const el = w.find('[data-testid="confirm-org-assessments-details"]')
        expect(el.element.textContent).toBe(details)
        expect(el.text()).toContain('<img src=x onerror=alert(1)>')
        expect(el.text()).toContain('second line')
        expect((el.element as HTMLElement).style.whiteSpace).toBe('pre-wrap')
    })
})
