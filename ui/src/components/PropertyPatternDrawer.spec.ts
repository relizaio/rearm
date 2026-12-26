// @vitest-environment happy-dom
//
// T-715, T-716, T-717 and the drawer cell of T-719: the drawer that edits one property pattern of a feature set.
// naive-ui teleports a drawer's content to document.body, so the drawer and its content are stubbed to render in
// place (under both their exported and registered names); each test first finds the Apply button, so a stub that
// renders nothing fails instead of passing the absence checks.
import { describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { nextTick } from 'vue'

vi.mock('@/utils/graphql', () => ({ default: { query: vi.fn(), mutate: vi.fn() } }))
vi.mock('@/utils/keycloak', () => ({ default: { token: 'test', updateToken: vi.fn(), login: vi.fn(), logout: vi.fn() } }))

const { default: PropertyPatternDrawer } = await import('./PropertyPatternDrawer.vue')
const { NAutoComplete, NCheckbox, NInput, NSelect } = await import('naive-ui')
const pp = await import('@/utils/propertyPatterns')

const drawerStub = { props: ['show'], template: '<div v-if="show"><slot/></div>' }
const contentStub = { template: '<div><slot/><slot name="footer"/></div>' }
const global = { stubs: { NDrawer: drawerStub, NDrawerContent: contentStub, Drawer: drawerStub, DrawerContent: contentStub } }

const K1 = {
    keys: [
        { key: 'team', source: 'ORG_SYNC', repositories: 41 },
        { key: 'team', source: 'CI_KEY', repositories: 3 },
        { key: 'tier', source: 'ORG_SYNC', repositories: 12 }
    ],
    truncated: false
}
const P1: any = {
    __typename: 'DependencyPattern', uuid: 'u1', pattern: null, targetBranchName: null, defaultStatus: 'TRANSIENT',
    fallbackToBase: 'ENABLED', matchTarget: 'PROPERTY',
    propertyConditions: [
        { __typename: 'PropertyCondition', key: 'team', values: [' payments ', 'search'] },
        { __typename: 'PropertyCondition', key: 'tier', values: ['2', '1'] }
    ],
    acceptedSources: ['CI_KEY', 'ORG_SYNC']
}
const H1 = '<img src=x onerror=alert(1)>'
const H2 = 'https://evil.example/x'

function previewOf (n: number, inScope: number): any {
    const match = { component: { uuid: 'c', name: 'c' }, branch: { uuid: 'b', name: 'main' }, status: 'TRANSIENT', matchedBy: null }
    return { matches: Array.from({ length: n }, () => match), componentsInScope: inScope, nearMisses: [], nearMissesTruncated: false }
}

function mountDrawer (over: any = {}): any {
    const props = {
        show: true,
        pattern: pp.newPropertyPatternDraft(),
        storedPatterns: [],
        keys: K1,
        conditionsEditable: true,
        orgUuid: 'o1',
        previewFn: vi.fn().mockResolvedValue(previewOf(1, 1000)),
        confirmFn: vi.fn().mockResolvedValue(true),
        ...over
    }
    const w = mount(PropertyPatternDrawer, { props, global })
    expect(w.find('[data-testid="apply"]').exists()).toBe(true)
    return { w, props }
}

const source = (w: any, s: string): any => w.find(`[data-testid="source-${s}"]`)
const applyButton = (w: any): any => w.find('[data-testid="apply"]')
async function setKey (w: any, i: number, key: string): Promise<void> {
    w.find(`[data-testid="condition-${i}"]`).findComponent(NAutoComplete).vm.$emit('update:value', key)
    await nextTick()
}
async function setValue (w: any, i: number, j: number, value: string): Promise<void> {
    w.find(`[data-testid="value-${i}-${j}"]`).findComponent(NInput).vm.$emit('update:value', value)
    await nextTick()
}
async function check (w: any, s: string, on = true): Promise<void> {
    source(w, s).findComponent(NCheckbox).vm.$emit('update:checked', on)
    await nextTick()
}
async function setStatus (w: any, status: string): Promise<void> {
    w.findComponent(NSelect).vm.$emit('update:value', status)
    await nextTick()
}
async function validDraft (w: any): Promise<void> {
    await setKey(w, 0, 'team')
    await setValue(w, 0, 0, 'payments')
    await check(w, 'ORG_SYNC')
}

describe('T-715 PropertyPatternDrawer: a new draft', () => {
    it('preselects nothing, starts TRANSIENT, offers the keys and shows labels, trust notes and counts', async () => {
        const { w } = mountDrawer()
        for (const s of pp.PROPERTY_SOURCES) {
            expect(source(w, s.value).findComponent(NCheckbox).props('checked')).toBe(false)
            expect(source(w, s.value).text()).toContain(s.label)
            expect(source(w, s.value).text()).toContain(s.trusts)
        }
        expect(w.findComponent(NSelect).props('value')).toBe('TRANSIENT')
        expect(w.findComponent(NAutoComplete).props('options')).toEqual(['team', 'tier'])
        await setKey(w, 0, 'team')
        expect(w.find('[data-testid="counts-ORG_SYNC"]').text()).toBe('team: 41 repositories')
        expect(w.find('[data-testid="counts-CI_KEY"]').text()).toBe('team: 3 repositories')
        expect(w.find('[data-testid="counts-CI_FEDERATED"]').text()).toBe('team: 0 repositories')
    })

    it('disables Apply until a source is accepted', async () => {
        const { w } = mountDrawer()
        await setKey(w, 0, 'team')
        await setValue(w, 0, 0, 'payments')
        expect(applyButton(w).attributes('disabled')).toBeDefined()
        expect(w.find('[data-testid="validation"]').text()).toBe('A property pattern needs at least one accepted source')
        await check(w, 'ORG_SYNC')
        expect(applyButton(w).attributes('disabled')).toBeUndefined()
        expect(w.find('[data-testid="validation"]').exists()).toBe(false)
    })

    it('notes a leading space and emits the value untrimmed', async () => {
        const { w } = mountDrawer()
        await setKey(w, 0, 'team')
        await setValue(w, 0, 0, ' payments')
        await check(w, 'ORG_SYNC')
        expect(w.find('[data-testid="value-0-0"]').text()).toContain(pp.SPACE_NOTE)
        await applyButton(w).trigger('click')
        await flushPromises()
        const emitted = w.emitted('apply')
        expect(emitted).toHaveLength(1)
        expect(emitted[0][0].propertyConditions[0].values).toEqual([' payments'])
    })

    it('warns for REQUIRED with a CI source only, and shows the CI_KEY trust note whole', async () => {
        const { w } = mountDrawer()
        await validDraft(w)
        await setStatus(w, 'REQUIRED')
        expect(w.find('[data-testid="required-ci-warning"]').exists()).toBe(false)
        await check(w, 'CI_KEY')
        expect(w.find('[data-testid="required-ci-warning"]').text()).toBe(pp.REQUIRED_CI_WARNING)
        expect(source(w, 'CI_KEY').find('.trusts').text()).toBe(pp.PROPERTY_SOURCES[1].trusts)
        expect(pp.PROPERTY_SOURCES[1].trusts).toContain('runs from other branches, from pull requests, or from other repositories')
    })
})

describe('T-716 PropertyPatternDrawer: the match-count confirmation', () => {
    const QUESTION = 'This pattern places 26 of the 1000 components you can read. Apply it?'

    it('asks above the limit and applies only on confirm', async () => {
        for (const answer of [false, true]) {
            const confirmFn = vi.fn().mockResolvedValue(answer)
            const { w } = mountDrawer({ previewFn: vi.fn().mockResolvedValue(previewOf(26, 1000)), confirmFn })
            await validDraft(w)
            await applyButton(w).trigger('click')
            await flushPromises()
            expect(confirmFn).toHaveBeenCalledTimes(1)
            expect(confirmFn).toHaveBeenCalledWith(QUESTION)
            if (answer) {
                expect(w.emitted('apply')).toHaveLength(1)
                expect(w.emitted('apply')[0][0].propertyConditions).toEqual([{ key: 'team', values: ['payments'] }])
            } else {
                expect(w.emitted('apply')).toBeUndefined()
            }
        }
    })

    it('does not ask at 25 matches', async () => {
        const confirmFn = vi.fn()
        const { w } = mountDrawer({ previewFn: vi.fn().mockResolvedValue(previewOf(25, 1000)), confirmFn })
        await validDraft(w)
        await applyButton(w).trigger('click')
        await flushPromises()
        expect(confirmFn).not.toHaveBeenCalled()
        expect(w.emitted('apply')).toHaveLength(1)
    })

    it('neither previews nor asks for an unchanged condition set', async () => {
        const previewFn = vi.fn()
        const confirmFn = vi.fn()
        const { w } = mountDrawer({ pattern: P1, storedPatterns: [P1], previewFn, confirmFn })
        await setStatus(w, 'REQUIRED')
        await applyButton(w).trigger('click')
        await flushPromises()
        expect(previewFn).not.toHaveBeenCalled()
        expect(confirmFn).not.toHaveBeenCalled()
        expect(w.emitted('apply')).toHaveLength(1)
        expect(w.emitted('apply')[0][0].defaultStatus).toBe('REQUIRED')
    })

    it('shows a preview error as it comes and emits nothing', async () => {
        const { w } = mountDrawer({ previewFn: vi.fn().mockRejectedValue(new Error('Not authorized')) })
        await validDraft(w)
        await applyButton(w).trigger('click')
        await flushPromises()
        expect(w.find('[data-testid="preview-error"]').text()).toBe('Not authorized')
        expect(w.emitted('apply')).toBeUndefined()
    })
})

describe('T-717 PropertyPatternDrawer: read-only conditions', () => {
    it('disables conditions and sources, shows the note, and keeps the identity on a status change', async () => {
        const previewFn = vi.fn()
        const confirmFn = vi.fn()
        const { w } = mountDrawer({ pattern: P1, storedPatterns: [P1], conditionsEditable: false, previewFn, confirmFn })
        expect(w.find('[data-testid="read-only-note"]').text()).toBe(pp.READ_ONLY_CONDITIONS_NOTE)
        for (const c of w.findAllComponents(NAutoComplete)) expect(c.props('disabled')).toBe(true)
        const valueInputs = w.findAll('[data-testid^="value-"]').map((v: any) => v.findComponent(NInput))
        expect(valueInputs).toHaveLength(4)
        for (const v of valueInputs) expect(v.props('disabled')).toBe(true)
        for (const s of pp.PROPERTY_SOURCES) expect(source(w, s.value).findComponent(NCheckbox).props('disabled')).toBe(true)
        expect(w.find('[data-testid="add-value"]').attributes('disabled')).toBeDefined()
        expect(w.find('[data-testid="add-condition"]').attributes('disabled')).toBeDefined()
        await setStatus(w, 'JOB')
        await applyButton(w).trigger('click')
        await flushPromises()
        const applied = w.emitted('apply')[0][0]
        expect(pp.propertyPatternIdentity(applied)).toBe(pp.propertyPatternIdentity(P1))
        expect(applied.defaultStatus).toBe('JOB')
        expect(previewFn).not.toHaveBeenCalled()
        expect(confirmFn).not.toHaveBeenCalled()
    })
})

describe('T-719 PropertyPatternDrawer: hostile values', () => {
    it('keeps them as input values and text, never markup or a link', () => {
        const hostile = JSON.parse(JSON.stringify(P1))
        hostile.propertyConditions[0].values = [H1, H2]
        const { w } = mountDrawer({ pattern: hostile, storedPatterns: [P1] })
        const inputs = w.findAll('[data-testid^="value-0-"] input')
        expect(inputs.map((i: any) => (i.element as HTMLInputElement).value)).toEqual([H1, H2])
        expect(w.find('img').exists()).toBe(false)
        expect(w.find('a[href*="evil.example"]').exists()).toBe(false)
        expect(pp.summaryText(hostile)).toContain(JSON.stringify(H1))
    })
})
