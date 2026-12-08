// @vitest-environment happy-dom
//
// TPF-323: the guard form warns when the condition reads scan counters without waiting for the
// release's first scan, and offers a button that adds the flag. The modal is rendered in place;
// the expression builder is not stubbed, because the textarea the author types into is its own.
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, VueWrapper } from '@vue/test-utils'
import { NInput, NRadioGroup, NSelect } from 'naive-ui'

const dispatch = vi.fn()
vi.mock('vuex', () => ({ useStore: () => ({ dispatch, getters: {} }) }))
// commonFunctions pulls in the GraphQL client, which waits for a Keycloak login that never comes here.
vi.mock('@/utils/commonFunctions', () => ({ default: { extractGraphQLErrorMessage: (e: any) => e?.message } }))
vi.mock('naive-ui', async (orig) => ({ ...(await orig() as any), useNotification: () => ({ success: vi.fn(), error: vi.fn() }) }))

const { default: ActionGuards } = await import('./ActionGuards.vue')

const TEN = ['criticalVulns', 'highVulns', 'mediumVulns', 'lowVulns', 'unassignedVulns', 'kevCount', 'hasKevFinding',
    'securityViolations', 'operationalViolations', 'licenseViolations']
const SAMPLE_12 = 'action.targetLifecycle in ["READY_TO_SHIP", "GENERAL_AVAILABILITY"]'
    + ' ? release.firstScanned == true && release.criticalVulns == 0 && release.kevCount == 0 : true'

const modal = { props: ['show'], template: '<div v-if="show"><slot/></div>' }

let stored: any[] = []
function answering () {
    dispatch.mockReset()
    dispatch.mockImplementation(async (action: string, payload: any) => {
        if (action.startsWith('fetch')) return stored
        return payload?.guards ?? []
    })
}

async function mounted () {
    const w = mount(ActionGuards, {
        props: { scope: 'COMPONENT', uuid: 'c1', isWritable: true },
        global: { stubs: { NModal: modal, Modal: modal } },
    })
    await flushPromises()
    return w
}

const vm = (w: VueWrapper) => w.vm as any
const warning = (w: VueWrapper) => w.find('[data-testid="guard-first-scan-warning"]')
const addButton = (w: VueWrapper) => w.find('[data-testid="guard-first-scan-add"]')
const blockedLine = (w: VueWrapper) => w.find('[data-testid="guard-first-scan-blocked"]')
const textarea = (w: VueWrapper) => w.find('textarea')
const nonFetchCalls = () => dispatch.mock.calls.filter(c => !String(c[0]).startsWith('fetch'))

async function openAdd (w: VueWrapper) {
    vm(w).openAdd()
    await flushPromises()
}

async function type (w: VueWrapper, text: string) {
    await textarea(w).setValue(text)
    await flushPromises()
}

async function setName (w: VueWrapper, name: string) {
    w.findAllComponents(NInput)[0].vm.$emit('update:value', name)
    await flushPromises()
}

async function setMode (w: VueWrapper, mode: 'BLOCK' | 'WARN' | 'OFF') {
    const group = w.findAllComponents(NRadioGroup).find(g => ['BLOCK', 'WARN', 'OFF'].includes(g.props('value') as string))
    group!.vm.$emit('update:value', mode)
    await flushPromises()
}

function saveButton (w: VueWrapper) {
    return w.findAll('button').find(b => b.text() === 'Save')!
}

describe('TPF-323: the guard form and the first scan', () => {
    beforeEach(() => {
        stored = []
        answering()
    })

    it('T-2911 each counter warns in the form, and the flag clears it', async () => {
        const w = await mounted()
        for (const name of TEN) {
            await openAdd(w)
            await type(w, `release.${name} > 0`)
            expect(warning(w).exists(), name).toBe(true)
            expect(warning(w).text(), name).toContain(`release.${name}`)
            await type(w, `release.${name} > 0 && release.firstScanned == true`)
            expect(warning(w).exists(), name).toBe(false)
            expect(addButton(w).exists(), name).toBe(false)
        }
    })

    it('T-2912 no counter or no expression, no warning', async () => {
        const w = await mounted()
        await openAdd(w)
        expect(textarea(w).exists()).toBe(true)
        expect(warning(w).exists()).toBe(false)
        await type(w, 'release.dependencies.all(d, d.maturity >= 3)')
        expect(warning(w).exists()).toBe(false)
        await type(w, '   ')
        expect(warning(w).exists()).toBe(false)
    })

    it('T-2913 mode Off shows none; Block and Warn show it', async () => {
        const w = await mounted()
        await openAdd(w)
        await type(w, 'release.criticalVulns == 0')
        expect(vm(w).draft.mode).toBe('BLOCK')
        expect(warning(w).exists()).toBe(true)
        await setMode(w, 'OFF')
        expect(warning(w).exists()).toBe(false)
        await setMode(w, 'WARN')
        expect(warning(w).exists()).toBe(true)
        await setMode(w, 'BLOCK')
        expect(warning(w).exists()).toBe(true)
    })

    it('T-2914 the button writes the expression, once, and only into the form', async () => {
        const w = await mounted()
        await openAdd(w)
        await setName(w, 'scan gate')
        await type(w, 'release.criticalVulns == 0 || release.lifecycle == "DRAFT"')
        await addButton(w).trigger('click')
        await flushPromises()
        const wrapped = '(release.criticalVulns == 0 || release.lifecycle == "DRAFT") && release.firstScanned == true'
        expect((textarea(w).element as HTMLTextAreaElement).value).toBe(wrapped)
        expect(warning(w).exists()).toBe(false)
        expect(addButton(w).exists()).toBe(false)
        expect(nonFetchCalls()).toEqual([])
        await saveButton(w).trigger('click')
        await flushPromises()
        const saves = nonFetchCalls()
        expect(saves).toHaveLength(1)
        expect(saves[0][0]).toBe('setComponentActionGuards')
        expect(saves[0][1].guards[0].cel).toBe(wrapped)
    })

    it('T-2915 a stored guard warns when opened, and the form follows the guard it is opened for', async () => {
        stored = [
            { name: 'A', action: 'RELEASE_PROMOTION', cel: 'release.highVulns == 0', mode: 'BLOCK' },
            { name: 'B', action: 'RELEASE_PROMOTION', cel: 'release.dependencies.all(d, d.maturity >= 2)', mode: 'BLOCK' },
            { name: 'C', action: 'RELEASE_PROMOTION', cel: 'release.highVulns == 0', mode: 'OFF' },
        ]
        const w = await mounted()
        vm(w).openEdit(0)
        await flushPromises()
        expect(warning(w).exists()).toBe(true)
        expect(warning(w).text()).toContain('release.highVulns')
        expect(nonFetchCalls()).toEqual([])
        vm(w).openEdit(1)
        await flushPromises()
        expect(warning(w).exists()).toBe(false)
        vm(w).openEdit(0)
        await flushPromises()
        expect(warning(w).exists()).toBe(true)
        vm(w).openEdit(2)
        await flushPromises()
        expect(warning(w).exists()).toBe(false)
        await openAdd(w)
        expect(warning(w).exists()).toBe(false)
        expect(nonFetchCalls()).toEqual([])
    })

    it('T-2916 no sample leaves the warning', async () => {
        const w = await mounted()
        await openAdd(w)
        const uses = w.findAll('button').filter(b => b.text() === 'Use')
        expect(uses).toHaveLength(12)
        for (const [i, use] of uses.entries()) {
            await use.trigger('click')
            await flushPromises()
            expect(warning(w).exists(), `sample ${i + 1}`).toBe(false)
        }
        expect((textarea(w).element as HTMLTextAreaElement).value).toBe(SAMPLE_12)
    })

    it('T-2917 what the warning says', async () => {
        const w = await mounted()
        await openAdd(w)
        await type(w, 'release.criticalVulns == 0 && release.kevCount == 0')
        await setName(w, 'scan gate')
        const text = warning(w).text()
        for (const phrase of ['release.criticalVulns, release.kevCount', 'nothing has scanned yet',
            'created at Draft or later', 'Document component', 'never scanned']) {
            expect(text, phrase).toContain(phrase)
        }
        expect(addButton(w).text()).toBe('Add release.firstScanned == true')
        expect(saveButton(w).attributes('disabled')).toBeUndefined()
        expect(w.text()).not.toContain('Enable Wait for First Scan')
        w.findAllComponents(NSelect)[0].vm.$emit('update:value', 'RELEASE_APPROVAL')
        await flushPromises()
        expect(vm(w).draft.action).toBe('RELEASE_APPROVAL')
        expect(warning(w).exists()).toBe(true)
        expect(warning(w).text()).not.toContain('created at Draft or later')
        expect(warning(w).text()).toContain('Document component')
    })

    it('T-2923 a text the button cannot wrap: the warning stays, the button is disabled, the line says why', async () => {
        const w = await mounted()
        await openAdd(w)
        await setName(w, 'scan gate')
        const misordered = 'release.criticalVulns == 0) || (release.kevCount == 0'
        await type(w, misordered)
        expect(warning(w).exists()).toBe(true)
        expect(warning(w).text()).toContain('release.criticalVulns, release.kevCount')
        expect(addButton(w).exists()).toBe(true)
        expect(addButton(w).attributes('disabled')).toBeDefined()
        expect(blockedLine(w).exists()).toBe(true)
        expect(blockedLine(w).text()).toContain('parentheses or quotes do not match')

        await addButton(w).trigger('click')
        await flushPromises()
        expect((textarea(w).element as HTMLTextAreaElement).value).toBe(misordered)
        expect(warning(w).exists()).toBe(true)
        expect(blockedLine(w).exists()).toBe(true)
        vm(w).addFirstScanFlag()
        await flushPromises()
        expect((textarea(w).element as HTMLTextAreaElement).value).toBe(misordered)
        expect(vm(w).draft.cel).toBe(misordered)
        expect(warning(w).exists()).toBe(true)
        expect(blockedLine(w).exists()).toBe(true)
        expect(nonFetchCalls()).toEqual([])
        expect(saveButton(w).attributes('disabled')).toBeUndefined()

        await type(w, '(release.criticalVulns == 0) || (release.kevCount == 0)')
        expect(warning(w).exists()).toBe(true)
        expect(blockedLine(w).exists()).toBe(false)
        expect(addButton(w).attributes('disabled')).toBeUndefined()
        await addButton(w).trigger('click')
        await flushPromises()
        expect((textarea(w).element as HTMLTextAreaElement).value)
            .toBe('((release.criticalVulns == 0) || (release.kevCount == 0)) && release.firstScanned == true')
        expect(warning(w).exists()).toBe(false)

        await type(w, 'release.kevCount == 0 && release.version == "x')
        expect(warning(w).exists()).toBe(true)
        expect(addButton(w).attributes('disabled')).toBeDefined()
        expect(blockedLine(w).exists()).toBe(true)
    })
})
