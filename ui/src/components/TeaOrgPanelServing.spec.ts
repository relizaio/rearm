// @vitest-environment happy-dom
//
// The organization TEA panel's serving choices (task TPF-144, architecture round 3 section 6.2): the
// assigned domain or the notice without one, the serving mode (NONE, the legacy TEA id path, the
// assigned domain) saved on change with the effective API base the server answers, the
// /.well-known/tea hosting choice with its URL, the not-served states, the refusal text with the
// server's state re-read, and, on CE, the two choices it offers with the notice while publishing is
// enabled and nothing is served. The
// GraphQL client is mocked and answers by operation with clones of the fixtures; the profile editor
// is stubbed; the edition rows take installationType from the real store. Task TPF-151 (rows 1, 7a, 7c,
// 9, 14, 15, 16): the legacy TEA id path is offered without a TEA id, since the server mints one on a
// serving mode other than NONE, and the save renders the minted id and API base it answers.
import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { defineComponent, h } from 'vue'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { NNotificationProvider, NRadio, NRadioGroup } from 'naive-ui'
import { createMemoryHistory, createRouter } from 'vue-router'

const query = vi.fn()
const mutate = vi.fn()
vi.mock('@/utils/graphql', () => ({ default: { query: (...a: any[]) => query(...a), mutate: (...a: any[]) => mutate(...a) } }))
vi.mock('@/utils/keycloak', () => ({ default: { token: 'test', updateToken: vi.fn(), login: vi.fn() } }))
vi.mock('./TeaProfileEditor.vue', () => ({ default: { name: 'TeaProfileEditor', render: () => null } }))

const { default: Panel } = await import('./TeaOrgPanel.vue')
const store = (await import('@/store')).default.store
const graphqlQueries = (await import('@/utils/graphqlQueries')).default
const { TEA_CE_OTHER_MODE, TEA_CE_PUBLISHING_NOT_SERVED, TEA_CE_SERVING_DESCRIPTIONS, TEA_SERVING_DESCRIPTIONS } = await import('@/utils/teaProfile')

const ORG = '44444444-4444-4444-8444-444444444444'
const TEA = '55555555-5555-4555-8555-555555555555'
const HOST = 'tea.acme.example'
const LEGACY_API = 'https://rearm.example.com/tea/' + TEA
const DOMAIN_API = 'https://' + HOST + '/tea'
const WK = 'https://' + HOST + '/.well-known/tea'
const doc = (api: string) => '{"schemaVersion":1,"endpoints":[{"url":"' + api + '","versions":["1.0.0"],"priority":1}]}'

const NONE_NO_DOMAIN = { org: ORG, teaUuid: TEA, apiBase: null, wellKnownDocument: null, assignedHost: null,
    teaServing: 'NONE', teaWellKnownHosting: 'NONE', wellKnownUrl: null }
const NONE_DOMAIN = { ...NONE_NO_DOMAIN, assignedHost: HOST }
const DOMAIN_SERVED = { ...NONE_DOMAIN, teaServing: 'DOMAIN', apiBase: DOMAIN_API, wellKnownDocument: doc(DOMAIN_API) }
const DOMAIN_HOSTED = { ...DOMAIN_SERVED, teaWellKnownHosting: 'DOMAIN', wellKnownUrl: WK }
const LEGACY_DOMAIN = { ...NONE_DOMAIN, teaServing: 'LEGACY_UUID', apiBase: LEGACY_API, wellKnownDocument: doc(LEGACY_API) }
const DOMAIN_NO_ID = { ...NONE_DOMAIN, teaUuid: null, teaServing: 'DOMAIN' }
const DOMAIN_LOST = { ...NONE_NO_DOMAIN, teaServing: 'DOMAIN' }
const LEGACY_NO_DOMAIN = { ...LEGACY_DOMAIN, assignedHost: null }
const NONE_NO_ID = { ...NONE_NO_DOMAIN, teaUuid: null }
const NONE_DOMAIN_NO_ID = { ...NONE_DOMAIN, teaUuid: null }
// The server's answer after the mint: teaUuid is TEA.
const LEGACY_MINTED = { ...NONE_NO_DOMAIN, teaServing: 'LEGACY_UUID', apiBase: LEGACY_API, wellKnownDocument: doc(LEGACY_API) }
// DOMAIN stored without an id and without an assignable host.
const DOMAIN_LOST_NO_ID = { ...DOMAIN_LOST, teaUuid: null }

const TEA_NO_DOMAIN_NOTICE = 'No TEA domain is assigned to this organization. A global administrator can assign one in System Settings.'
const TEA_NOT_SERVED = 'Not served: the TEA API of this organization answers nothing. Choose a serving mode above to enable it.'
const TEA_NOT_SERVED_NO_ID = 'Not served yet: this organization has no TEA id. Choosing Not served and then this serving mode again mints one, as does choosing the Legacy path with the organization TEA id.'
const TEA_DOMAIN_LOST = 'Not served: this organization has no assignable TEA domain any more. A global administrator can assign one in System Settings, or choose another serving mode.'
const TEA_HOSTING_NEEDS_DOMAIN = 'The instance hosts /.well-known/tea on the domain only while the serving mode is On the assigned domain.'
const TEA_SERVING_PUBLIC_NOTE = "Choosing a serving mode makes this organization's public TEA content reachable at the API base below at once."
const NO_DOMAIN_REFUSAL = 'No TEA domain is assigned to this organization; a global administrator assigns one'
const PRO_NOT_MINTED = 'Not minted yet: choosing a serving mode other than Not served mints it, as does enabling publishing on a profile.'


/** A refusal as Apollo 4 hands it over: the server's entry, then graphql-java's null-propagation entry. */
function refusal (msg: string) {
    const e: any = new Error(msg + ' ... Cannot return null for non-nullable field')
    e.errors = [{ message: msg, extensions: { classification: 'BAD_REQUEST' } },
        { message: 'The field at path ... was declared as a non null type', extensions: { classification: 'NullValueInNonNullableField' } }]
    return e
}

const operation = (opts: any) => (opts.query ?? opts.mutation)?.definitions?.[0]?.name?.value
const byId = (w: any, id: string) => w.find('[data-testid="' + id + '"]')
const callsOf = (name: string) => query.mock.calls.filter(c => operation(c[0]) === name)
const servingGroup = (w: any) => byId(w, 'tea-serving-mode').findComponent(NRadioGroup)
const hostingGroup = (w: any) => byId(w, 'tea-well-known-hosting').findComponent(NRadioGroup)
const checked = (w: any, id: string) => (byId(w, id).find('input').element as HTMLInputElement).checked
// What the browser renders: NRadio's disabled prop defaults to undefined, so props('disabled') cannot tell unset from false.
const inputDisabled = (w: any, id: string) => (byId(w, id).find('input').element as HTMLInputElement).disabled
const missingText = (w: any) => byId(w, 'tea-org-uuid-missing').text().replace(/\s+/g, ' ').trim()

/** The n-th TeaOrgServing read answers the n-th discovery (the last repeats; a function is called and may throw). */
let profileRows: any[] = []
function answers (...discoveries: any[]) {
    let n = 0
    query.mockImplementation(async (opts: any) => {
        switch (operation(opts)) {
        case 'TeaOrgServing': {
            const d = discoveries[Math.min(n++, discoveries.length - 1)]
            return { data: { teaOrgDiscovery: structuredClone(typeof d === 'function' ? d() : d) } }
        }
        case 'TeaProfilesOfOrg': return { data: { teaProfilesOfOrg: structuredClone(profileRows) } }
        default: throw new Error('unexpected query ' + operation(opts))
        }
    })
}

const mounted: VueWrapper[] = []

async function mountPanel (props: Record<string, any> = {}) {
    const router = createRouter({ history: createMemoryHistory(), routes: [{ path: '/:any(.*)*', component: { render: () => null } }] })
    const all = { orgUuid: ORG, isOrgAdmin: true, installationType: 'MANAGED_SERVICE', components: [], perspectives: [], ...props }
    const w = mount(defineComponent({ render: () => h(NNotificationProvider, () => h(Panel, all)) }), { global: { plugins: [router] } })
    mounted.push(w)
    await flushPromises()
    return w
}

async function mountWith (discovery: any, props: Record<string, any> = {}) {
    answers(discovery)
    return mountPanel(props)
}

async function emitServing (w: any, v: string) {
    servingGroup(w).vm.$emit('update:value', v)
    await flushPromises()
}

function setResult (d: any) {
    mutate.mockResolvedValueOnce({ data: { setTeaOrgServing: structuredClone(d) } })
}

describe('TeaOrgPanel serving choices', () => {
    let errors: any

    beforeEach(() => {
        query.mockReset()
        mutate.mockReset()
        profileRows = []
        store.commit('SET_MY_USER', {})
        errors = vi.spyOn(console, 'error').mockImplementation(() => {})
    })

    afterEach(() => {
        mounted.splice(0).forEach(w => w.unmount())
        errors.mockRestore()
    })

    it('1: no domain, default NONE: the notice, NONE and LEGACY_UUID only, not served', async () => {
        const w = await mountWith(NONE_NO_DOMAIN)
        expect(byId(w, 'tea-no-domain-notice').text()).toBe(TEA_NO_DOMAIN_NOTICE)
        expect(byId(w, 'tea-assigned-domain').exists()).toBe(false)
        expect(byId(w, 'tea-serving-option-NONE').exists()).toBe(true)
        expect(byId(w, 'tea-serving-option-LEGACY_UUID').exists()).toBe(true)
        expect(byId(w, 'tea-serving-option-DOMAIN').exists()).toBe(false)
        expect(servingGroup(w).props('value')).toBe('NONE')
        expect(inputDisabled(w, 'tea-serving-option-LEGACY_UUID')).toBe(false)
        expect(byId(w, 'tea-serving-public-note').text()).toBe(TEA_SERVING_PUBLIC_NOTE)
        expect(byId(w, 'tea-not-served').text()).toBe(TEA_NOT_SERVED)
        for (const id of ['tea-api-base', 'tea-not-served-no-id', 'tea-domain-lost', 'tea-well-known-hosting', 'tea-well-known-url', 'tea-well-known']) {
            expect(byId(w, id).exists()).toBe(false)
        }
        expect(byId(w, 'tea-org-uuid').text()).toBe(TEA)
        expect(errors).not.toHaveBeenCalled()
    })

    it('2: a domain assigned: the domain, its serving option, the hosting choice with DOMAIN disabled', async () => {
        const w = await mountWith(NONE_DOMAIN)
        expect(byId(w, 'tea-assigned-domain').text()).toContain(HOST)
        expect(byId(w, 'tea-no-domain-notice').exists()).toBe(false)
        expect(byId(w, 'tea-serving-option-DOMAIN').text()).toBe('On the assigned domain')
        expect(byId(w, 'tea-well-known-hosting').exists()).toBe(true)
        const domainHosting = byId(w, 'tea-hosting-option-DOMAIN')
        expect(domainHosting.findComponent(NRadio).props('disabled')).toBe(true)
        expect(domainHosting.text()).toBe('Hosted on tea.acme.example')
        expect(byId(w, 'tea-hosting-help').text()).toBe(TEA_HOSTING_NEEDS_DOMAIN)
        expect(errors).not.toHaveBeenCalled()
    })

    it('2b: every offered serving mode carries a help icon with its description', async () => {
        const w = await mountWith(NONE_DOMAIN)
        for (const m of ['NONE', 'LEGACY_UUID', 'DOMAIN'] as const) {
            const help = byId(byId(w, 'tea-serving-option-' + m) as any, 'tea-serving-help-' + m)
            expect(help.exists()).toBe(true)
            expect(help.attributes('aria-label')).toBe(TEA_SERVING_DESCRIPTIONS[m])
        }
        const w2 = await mountWith(NONE_NO_DOMAIN)
        expect(byId(w2, 'tea-serving-help-DOMAIN').exists()).toBe(false)
        expect(errors).not.toHaveBeenCalled()
    })

    it('3: NONE to DOMAIN calls the mutation and the API base follows the answer', async () => {
        const w = await mountWith(NONE_DOMAIN)
        setResult(DOMAIN_SERVED)
        await emitServing(w, 'DOMAIN')
        expect(mutate).toHaveBeenCalledTimes(1)
        expect(operation(mutate.mock.calls[0][0])).toBe('SetTeaOrgServing')
        expect(mutate.mock.calls[0][0].variables).toEqual({ org: ORG, teaServing: 'DOMAIN', teaWellKnownHosting: 'NONE' })
        expect(byId(w, 'tea-api-base').text()).toBe(DOMAIN_API)
        expect(byId(w, 'tea-not-served').exists()).toBe(false)
        expect(servingGroup(w).props('value')).toBe('DOMAIN')
        expect(byId(w, 'tea-hosting-option-DOMAIN').findComponent(NRadio).props('disabled')).toBe(false)
        expect(byId(w, 'tea-hosting-help').exists()).toBe(false)
        expect(byId(w, 'tea-well-known-self-host').exists()).toBe(true)
        expect((byId(w, 'tea-well-known').find('textarea').element as HTMLTextAreaElement).value).toBe(doc(DOMAIN_API))
        expect(byId(w, 'tea-well-known-url').exists()).toBe(false)
        expect(errors).not.toHaveBeenCalled()
    })

    it('4: hosting NONE to DOMAIN calls the mutation and the hosted URL follows the answer', async () => {
        const w = await mountWith(DOMAIN_SERVED)
        setResult(DOMAIN_HOSTED)
        hostingGroup(w).vm.$emit('update:value', 'DOMAIN')
        await flushPromises()
        expect(mutate.mock.calls[0][0].variables).toEqual({ org: ORG, teaServing: 'DOMAIN', teaWellKnownHosting: 'DOMAIN' })
        expect(byId(w, 'tea-well-known-url').text()).toBe(WK)
        expect(byId(w, 'tea-well-known-self-host').exists()).toBe(false)
        expect(byId(w, 'tea-api-base').text()).toBe(DOMAIN_API)
        expect(errors).not.toHaveBeenCalled()
    })

    it('5: leaving DOMAIN sends hosting NONE', async () => {
        const w = await mountWith(DOMAIN_HOSTED)
        setResult(LEGACY_DOMAIN)
        await emitServing(w, 'LEGACY_UUID')
        expect(mutate.mock.calls[0][0].variables).toEqual({ org: ORG, teaServing: 'LEGACY_UUID', teaWellKnownHosting: 'NONE' })
        expect(byId(w, 'tea-api-base').text()).toBe(LEGACY_API)
        expect(byId(w, 'tea-well-known-url').exists()).toBe(false)
        expect(byId(w, 'tea-well-known-self-host').exists()).toBe(true)
        expect(byId(w, 'tea-hosting-help').exists()).toBe(true)

        setResult(NONE_DOMAIN)
        await emitServing(w, 'NONE')
        expect(mutate.mock.calls[1][0].variables).toEqual({ org: ORG, teaServing: 'NONE', teaWellKnownHosting: 'NONE' })
        expect(byId(w, 'tea-not-served').exists()).toBe(true)
        expect(byId(w, 'tea-api-base').exists()).toBe(false)
        expect(byId(w, 'tea-well-known').exists()).toBe(false)
        expect(errors).not.toHaveBeenCalled()
    })

    it('6: a refusal renders verbatim after the discovery is re-read, and the next success clears it', async () => {
        const w = await mountWith(NONE_DOMAIN)
        mutate.mockRejectedValueOnce(refusal(NO_DOMAIN_REFUSAL))
        await emitServing(w, 'DOMAIN')
        const reads = callsOf('TeaOrgServing')
        expect(reads).toHaveLength(2)
        expect(reads[1][0].variables).toEqual({ org: ORG })
        expect(reads[1][0].fetchPolicy).toBe('no-cache')
        expect(callsOf('TeaProfilesOfOrg')).toHaveLength(1)
        expect(byId(w, 'tea-serving-error').text()).toBe(NO_DOMAIN_REFUSAL)
        expect(servingGroup(w).props('value')).toBe('NONE')
        expect(byId(w, 'tea-not-served').exists()).toBe(true)
        expect(byId(w, 'tea-api-base').exists()).toBe(false)
        expect(errors).toHaveBeenCalledTimes(1)

        setResult(DOMAIN_SERVED)
        await emitServing(w, 'DOMAIN')
        expect(byId(w, 'tea-serving-error').exists()).toBe(false)
    })

    it('7a: not NONE without a TEA id (stored before the mint): not served yet, LEGACY_UUID offered', async () => {
        const w = await mountWith(DOMAIN_NO_ID)
        expect(byId(w, 'tea-not-served-no-id').text()).toBe(TEA_NOT_SERVED_NO_ID)
        expect(byId(w, 'tea-domain-lost').exists()).toBe(false)
        expect(byId(w, 'tea-api-base').exists()).toBe(false)
        expect(byId(w, 'tea-not-served').exists()).toBe(false)
        expect(inputDisabled(w, 'tea-serving-option-LEGACY_UUID')).toBe(false)
        expect(missingText(w)).toBe(PRO_NOT_MINTED)
        expect(errors).not.toHaveBeenCalled()
    })

    it('7b: DOMAIN without an assignable host: the checked DOMAIN option and the domain-lost text', async () => {
        const w = await mountWith(DOMAIN_LOST)
        expect(byId(w, 'tea-serving-option-DOMAIN').exists()).toBe(true)
        expect(servingGroup(w).props('value')).toBe('DOMAIN')
        expect(byId(w, 'tea-domain-lost').text()).toBe(TEA_DOMAIN_LOST)
        expect(byId(w, 'tea-no-domain-notice').exists()).toBe(true)
        expect(byId(w, 'tea-well-known-hosting').exists()).toBe(false)
        expect(errors).not.toHaveBeenCalled()
    })

    it('7c: DOMAIN without a TEA id and without an assignable host: domain lost, LEGACY_UUID offered and minting', async () => {
        const w = await mountWith(DOMAIN_LOST_NO_ID)
        // (a)
        expect(byId(w, 'tea-domain-lost').text()).toBe(TEA_DOMAIN_LOST)
        for (const id of ['tea-not-served-no-id', 'tea-not-served', 'tea-api-base']) expect(byId(w, id).exists(), id).toBe(false)
        expect(byId(w, 'tea-no-domain-notice').exists()).toBe(true)
        expect(byId(w, 'tea-serving-option-DOMAIN').exists()).toBe(true)
        expect(servingGroup(w).props('value')).toBe('DOMAIN')
        expect(inputDisabled(w, 'tea-serving-option-LEGACY_UUID')).toBe(false)
        expect(missingText(w)).toBe(PRO_NOT_MINTED)
        // (b)
        setResult(LEGACY_MINTED)
        await emitServing(w, 'LEGACY_UUID')
        expect(mutate.mock.calls[0][0].variables).toEqual({ org: ORG, teaServing: 'LEGACY_UUID', teaWellKnownHosting: 'NONE' })
        expect(byId(w, 'tea-org-uuid').text()).toBe(TEA)
        expect(byId(w, 'tea-api-base').text()).toBe(LEGACY_API)
        expect(byId(w, 'tea-domain-lost').exists()).toBe(false)
        expect(byId(w, 'tea-serving-option-DOMAIN').exists()).toBe(false)
        expect(errors).not.toHaveBeenCalled()
    })

    it('8: read-only for a non-administrator', async () => {
        const w = await mountWith(NONE_DOMAIN, { isOrgAdmin: false })
        expect(servingGroup(w).props('disabled')).toBe(true)
        expect(hostingGroup(w).props('disabled')).toBe(true)
        await emitServing(w, 'DOMAIN')
        expect(mutate).not.toHaveBeenCalled()
    })

    it('9: wiring and source pins', () => {
        const source = readFileSync(resolve(__dirname, 'TeaOrgPanel.vue'), 'utf8')
        const count = (sub: string) => source.split(sub).length - 1
        // (a)
        expect(count("import { graphqlRefusalText } from '@/utils/graphqlErrorText'")).toBe(1)
        const teaProfileImport = source.split('\n').find(l => l.includes("from '@/utils/teaProfile'"))!
        expect(teaProfileImport).toContain('TEA_SERVING_LABELS')
        // (b)
        expect(source).toContain('graphqlQueries.TeaOrgServingGql')
        expect(source).toContain('graphqlQueries.SetTeaOrgServingGql')
        expect(source).not.toContain('TeaOrgDiscoveryGql')
        // (c)
        expect(source).not.toContain('v-html')
        // (d)
        for (const s of ["'https://' +", "+ '/.well-known/tea'", 'assignedHost +', 'apiBase +']) expect(source).not.toContain(s)
        // (e)
        for (const t of [TEA_NOT_SERVED, TEA_NOT_SERVED_NO_ID, TEA_DOMAIN_LOST, TEA_HOSTING_NEEDS_DOMAIN, TEA_NO_DOMAIN_NOTICE]) {
            expect(count(t)).toBe(1)
        }
        // (g)
        expect(count(PRO_NOT_MINTED)).toBe(1)
        // (h)
        expect(source).not.toContain('disabled: !discovery.value?.teaUuid')
        expect(source).not.toContain('LEGACY_UUID needs a TEA id')
        const options = source.slice(source.indexOf('const servingOptions'))
        expect(options.slice(0, options.indexOf('})')).includes('teaUuid')).toBe(false)
        // (i)
        expect(count('v-else-if="!discovery.teaUuid && discovery.assignedHost" data-testid="tea-not-served-no-id"')).toBe(1)
        // (f)
        expect(count('async function refreshDiscovery')).toBe(1)
        const setServing = source.slice(source.indexOf('async function setServing'), source.indexOf('async function refreshDiscovery'))
        expect(setServing.indexOf('await refreshDiscovery()')).toBeGreaterThan(-1)
        expect(setServing.indexOf('await refreshDiscovery()')).toBeLessThan(setServing.indexOf('servingError.value = text'))
    })

    it('10a: a refusal after the domain was unassigned elsewhere renders the server state and keeps the text', async () => {
        answers(LEGACY_DOMAIN, LEGACY_NO_DOMAIN)
        const w = await mountPanel()
        expect(byId(w, 'tea-assigned-domain').exists()).toBe(true)
        expect(byId(w, 'tea-serving-option-DOMAIN').exists()).toBe(true)
        expect(byId(w, 'tea-well-known-hosting').exists()).toBe(true)
        mutate.mockRejectedValueOnce(refusal(NO_DOMAIN_REFUSAL))
        await emitServing(w, 'DOMAIN')
        expect(byId(w, 'tea-no-domain-notice').text()).toBe(TEA_NO_DOMAIN_NOTICE)
        expect(byId(w, 'tea-assigned-domain').exists()).toBe(false)
        expect(byId(w, 'tea-serving-option-DOMAIN').exists()).toBe(false)
        expect(byId(w, 'tea-well-known-hosting').exists()).toBe(false)
        expect(servingGroup(w).props('value')).toBe('LEGACY_UUID')
        expect(byId(w, 'tea-api-base').text()).toBe(LEGACY_API)
        expect(byId(w, 'tea-serving-error').text()).toBe(NO_DOMAIN_REFUSAL)
        expect(servingGroup(w).props('disabled')).toBe(false)
        expect(errors).toHaveBeenCalledTimes(1)
    })

    it('10b: a refusal whose re-read fails keeps the previous state, the text and the stored choice', async () => {
        answers(LEGACY_DOMAIN, () => { throw new Error('boom') })
        const w = await mountPanel()
        mutate.mockRejectedValueOnce(refusal(NO_DOMAIN_REFUSAL))
        await emitServing(w, 'DOMAIN')
        expect(byId(w, 'tea-serving-error').text()).toBe(NO_DOMAIN_REFUSAL)
        expect(byId(w, 'tea-assigned-domain').exists()).toBe(true)
        expect(errors).toHaveBeenCalledTimes(2)
        // D9 (F-5): a refusal never shows the refused choice.
        expect(servingGroup(w).props('value')).toBe('LEGACY_UUID')
        expect(checked(w, 'tea-serving-option-LEGACY_UUID')).toBe(true)
        expect(checked(w, 'tea-serving-option-DOMAIN')).toBe(false)
    })

    it('14: an organization without a TEA id offers LEGACY_UUID; saving it renders the minted id and base', async () => {
        store.commit('SET_MY_USER', { uuid: 'u1', installationType: 'MANAGED_SERVICE' })
        answers(NONE_NO_ID)
        const w = await mountPanel({ installationType: store.getters.myuser.installationType })
        // (a)
        expect(byId(w, 'tea-serving-option-LEGACY_UUID').exists()).toBe(true)
        expect(inputDisabled(w, 'tea-serving-option-LEGACY_UUID')).toBe(false)
        expect(byId(w, 'tea-serving-option-DOMAIN').exists()).toBe(false)
        expect(servingGroup(w).props('value')).toBe('NONE')
        expect(byId(w, 'tea-not-served').text()).toBe(TEA_NOT_SERVED)
        expect(byId(w, 'tea-not-served-no-id').exists()).toBe(false)
        expect(byId(w, 'tea-org-uuid').exists()).toBe(false)
        expect(missingText(w)).toBe(PRO_NOT_MINTED)
        // (b)
        setResult(LEGACY_MINTED)
        await emitServing(w, 'LEGACY_UUID')
        expect(mutate).toHaveBeenCalledTimes(1)
        expect(operation(mutate.mock.calls[0][0])).toBe('SetTeaOrgServing')
        expect(mutate.mock.calls[0][0].variables).toEqual({ org: ORG, teaServing: 'LEGACY_UUID', teaWellKnownHosting: 'NONE' })
        // (c)
        expect(byId(w, 'tea-org-uuid').text()).toBe(TEA)
        expect(byId(w, 'tea-org-uuid-missing').exists()).toBe(false)
        expect(byId(w, 'tea-api-base').text()).toBe(LEGACY_API)
        expect(byId(w, 'tea-not-served').exists()).toBe(false)
        expect(byId(w, 'tea-not-served-no-id').exists()).toBe(false)
        expect(servingGroup(w).props('value')).toBe('LEGACY_UUID')
        expect((byId(w, 'tea-well-known').find('textarea').element as HTMLTextAreaElement).value).toBe(doc(LEGACY_API))
        expect(byId(w, 'tea-well-known-self-host').exists()).toBe(true)
        expect(byId(w, 'tea-serving-error').exists()).toBe(false)
        expect(callsOf('TeaOrgServing')).toHaveLength(1)
        expect(errors).not.toHaveBeenCalled()
    })

    it('15: DOMAIN without a TEA id: the rule is unchanged and the save renders the answer', async () => {
        // (a)
        let w = await mountWith(NONE_NO_ID)
        expect(byId(w, 'tea-serving-option-DOMAIN').exists()).toBe(false)
        // (b)
        w = await mountWith(NONE_DOMAIN_NO_ID)
        expect(byId(w, 'tea-serving-option-DOMAIN').exists()).toBe(true)
        expect(byId(w, 'tea-serving-option-LEGACY_UUID').exists()).toBe(true)
        expect(inputDisabled(w, 'tea-serving-option-DOMAIN')).toBe(false)
        expect(inputDisabled(w, 'tea-serving-option-LEGACY_UUID')).toBe(false)
        setResult(DOMAIN_SERVED)
        await emitServing(w, 'DOMAIN')
        expect(mutate.mock.calls[0][0].variables).toEqual({ org: ORG, teaServing: 'DOMAIN', teaWellKnownHosting: 'NONE' })
        expect(byId(w, 'tea-org-uuid').text()).toBe(TEA)
        expect(byId(w, 'tea-api-base').text()).toBe(DOMAIN_API)
        expect(byId(w, 'tea-org-uuid-missing').exists()).toBe(false)
        expect(errors).not.toHaveBeenCalled()
    })

    it('16: an organization with a TEA id is unchanged', async () => {
        const w = await mountWith(NONE_NO_DOMAIN)
        expect(inputDisabled(w, 'tea-serving-option-LEGACY_UUID')).toBe(false)
        expect(byId(w, 'tea-org-uuid').text()).toBe(TEA)
        expect(byId(w, 'tea-org-uuid-missing').exists()).toBe(false)
        setResult(LEGACY_MINTED)
        await emitServing(w, 'LEGACY_UUID')
        expect(mutate.mock.calls[0][0].variables).toEqual({ org: ORG, teaServing: 'LEGACY_UUID', teaWellKnownHosting: 'NONE' })
        expect(byId(w, 'tea-org-uuid').text()).toBe(TEA)
        expect(byId(w, 'tea-api-base').text()).toBe(LEGACY_API)
        expect(errors).not.toHaveBeenCalled()
    })

    it('12: Pro sends the serving read and renders the controls', async () => {
        store.commit('SET_MY_USER', { uuid: 'u1', installationType: 'MANAGED_SERVICE' })
        answers(NONE_DOMAIN)
        const w = await mountPanel({ installationType: store.getters.myuser.installationType })
        const reads = callsOf('TeaOrgServing')
        expect(reads).toHaveLength(1)
        expect(reads[0][0].query).toBe(graphqlQueries.TeaOrgServingGql)
        expect(callsOf('TeaOrgDiscovery')).toHaveLength(0)
        expect(byId(w, 'tea-serving-mode').exists()).toBe(true)
        expect(byId(w, 'tea-assigned-domain').exists()).toBe(true)
        expect(byId(w, 'tea-well-known-hosting').exists()).toBe(true)
        setResult(DOMAIN_SERVED)
        await emitServing(w, 'DOMAIN')
        expect(mutate).toHaveBeenCalledTimes(1)
        expect(operation(mutate.mock.calls[0][0])).toBe('SetTeaOrgServing')
        expect(errors).not.toHaveBeenCalled()
    })

    it('13: edition wiring pins', () => {
        const source = readFileSync(resolve(__dirname, 'TeaOrgPanel.vue'), 'utf8')
        const org = readFileSync(resolve(__dirname, 'OrgSettings.vue'), 'utf8')
        const count = (s: string, sub: string) => s.split(sub).length - 1
        // (a)
        expect(count(source, "import { isProEdition } from '@/utils/editionCapabilities'")).toBe(1)
        expect(count(source, 'isProEdition(props.installationType)')).toBe(1)
        // (b)
        const guard = 'if (!props.isOrgAdmin || !discovery.value) return'
        expect(count(source, guard)).toBe(1)
        expect(source.indexOf(guard)).toBeLessThan(source.indexOf('graphqlQueries.SetTeaOrgServingGql'))
        // (e)
        expect(org).toContain('const myUser: ComputedRef<any> = computed((): any => store.getters.myuser)')
        const tag = org.slice(org.indexOf('<TeaOrgPanel'), org.indexOf('/>', org.indexOf('<TeaOrgPanel')))
        expect(tag).toContain(':installation-type="myUser.installationType"')
    })
})

describe('TeaOrgPanel serving choices on ReARM CE', () => {
    let errors: any

    const NOTICE = 'Nothing is served. Publishing is enabled in a TEA profile of this organization, but Serving mode is Not served. '
        + 'To serve it, an organization administrator chooses Served at the organization TEA id above; what is already published '
        + 'becomes reachable at once.'
    const OTHER_MODE = 'A serving mode that ReARM CE does not offer is stored for this organization. An organization administrator can '
        + 'replace it with one of the two above.'
    const HELP = {
        NONE: "The organization's TEA API answers nothing, whatever its TEA profiles publish.",
        LEGACY_UUID: "TEA clients reach the organization's TEA API at <your ReARM URL>/tea/<organization TEA id>. Its TEA profiles "
            + 'decide what they can read there: Public releases without a key, Private ones with an external key.',
    }
    /** What only Pro has: the rows of an assigned domain and of the hosting on it. */
    const PRO_ONLY = ['tea-assigned-domain', 'tea-no-domain-notice', 'tea-serving-option-DOMAIN', 'tea-serving-help-DOMAIN',
        'tea-not-served-no-id', 'tea-domain-lost', 'tea-well-known-hosting', 'tea-hosting-option-NONE', 'tea-hosting-option-DOMAIN',
        'tea-hosting-help', 'tea-well-known-hosted', 'tea-well-known-url']

    const profileRow = (scope: string, changes: Record<string, any> = {}) => ({ uuid: 'row-' + scope, scope,
        object: scope === 'ORGANIZATION' ? null : 'c1', mode: scope === 'COMPONENT' ? 'OVERRIDE' : null,
        publishing: 'ENABLED', visibility: 'PRIVATE', ...changes })
    const COMPONENTS = [{ uuid: 'c1', name: 'widget', status: 'ACTIVE', type: 'COMPONENT' }]
    const optionLabels = (w: any) => w.findAll('[data-testid^="tea-serving-option-"]').map((o: any) => o.text())
    const checkedModes = (w: any) => ['NONE', 'LEGACY_UUID'].filter(m => checked(w, 'tea-serving-option-' + m))
    const notice = (w: any) => byId(w, 'tea-publishing-not-served')

    /** The panel as the page mounts it: the installation type comes from the store. */
    async function mountCe (discovery: any, props: Record<string, any> = {}) {
        store.commit('SET_MY_USER', { uuid: 'u1', installationType: 'OSS' })
        answers(discovery)
        return mountPanel({ installationType: store.getters.myuser.installationType, components: COMPONENTS, ...props })
    }

    /** One click on a choice, as a person makes it. */
    async function choose (w: any, mode: string) {
        await byId(w, 'tea-serving-option-' + mode).find('input').setValue(true)
        await flushPromises()
    }

    async function editorEvent (w: any, event: 'saved' | 'removed') {
        w.findComponent({ name: 'TeaProfileEditor' }).vm.$emit(event)
        await flushPromises()
    }

    beforeEach(() => {
        query.mockReset()
        mutate.mockReset()
        profileRows = []
        store.commit('SET_MY_USER', {})
        errors = vi.spyOn(console, 'error').mockImplementation(() => {})
    })

    afterEach(() => {
        mounted.splice(0).forEach(w => w.unmount())
        errors.mockRestore()
    })

    it('offers exactly two choices, Not served checked, with or without an installation type', async () => {
        for (const props of [{}, { installationType: undefined }]) {
            query.mockClear()
            const w = await mountCe(NONE_NO_ID, props)
            expect(optionLabels(w)).toEqual(['Not served', 'Served at the organization TEA id'])
            expect(checkedModes(w)).toEqual(['NONE'])
            for (const m of ['NONE', 'LEGACY_UUID'] as const) {
                expect(byId(w, 'tea-serving-help-' + m).attributes('aria-label')).toBe(HELP[m])
                expect(TEA_CE_SERVING_DESCRIPTIONS[m]).toBe(HELP[m])
                expect(inputDisabled(w, 'tea-serving-option-' + m)).toBe(false)
            }
            expect(byId(w, 'tea-serving-public-note').text()).toBe(TEA_SERVING_PUBLIC_NOTE)
            expect(missingText(w)).toBe(PRO_NOT_MINTED)
            expect(byId(w, 'tea-not-served').text()).toBe(TEA_NOT_SERVED)
            for (const id of [...PRO_ONLY, 'tea-api-base', 'tea-well-known', 'tea-serving-other-mode', 'tea-publishing-not-served']) {
                expect(byId(w, id).exists(), id).toBe(false)
            }
            expect(query.mock.calls.map(c => operation(c[0])).sort()).toEqual(['TeaOrgServing', 'TeaProfilesOfOrg'])
            expect(mutate).not.toHaveBeenCalled()
        }
        expect(errors).not.toHaveBeenCalled()
    })

    it('one click serves the organization at its TEA id, and one click stops it', async () => {
        const w = await mountCe(NONE_NO_ID)
        setResult(LEGACY_MINTED)
        await choose(w, 'LEGACY_UUID')
        expect(operation(mutate.mock.calls[0][0])).toBe('SetTeaOrgServing')
        expect(mutate.mock.calls[0][0].variables).toEqual({ org: ORG, teaServing: 'LEGACY_UUID', teaWellKnownHosting: 'NONE' })
        expect(checkedModes(w)).toEqual(['LEGACY_UUID'])
        expect(byId(w, 'tea-org-uuid').text()).toBe(TEA)
        expect(byId(w, 'tea-api-base').text()).toBe(LEGACY_API)
        expect(byId(w, 'tea-not-served').exists()).toBe(false)
        expect((byId(w, 'tea-well-known').find('textarea').element as HTMLTextAreaElement).value).toBe(doc(LEGACY_API))
        expect(byId(w, 'tea-well-known-self-host').exists()).toBe(true)
        expect(byId(w, 'tea-well-known-copy').exists()).toBe(true)

        setResult(NONE_NO_DOMAIN)
        await choose(w, 'NONE')
        expect(mutate).toHaveBeenCalledTimes(2)
        expect(mutate.mock.calls[1][0].variables).toEqual({ org: ORG, teaServing: 'NONE', teaWellKnownHosting: 'NONE' })
        expect(checkedModes(w)).toEqual(['NONE'])
        expect(byId(w, 'tea-org-uuid').text()).toBe(TEA)
        expect(byId(w, 'tea-not-served').text()).toBe(TEA_NOT_SERVED)
        for (const id of ['tea-api-base', 'tea-well-known', 'tea-well-known-copy']) expect(byId(w, id).exists(), id).toBe(false)
        expect(errors).not.toHaveBeenCalled()
    })

    it('a stored choice at the organization TEA id is shown as served, with no act needed', async () => {
        const w = await mountCe(LEGACY_NO_DOMAIN)
        expect(checkedModes(w)).toEqual(['LEGACY_UUID'])
        expect(byId(w, 'tea-api-base').text()).toBe(LEGACY_API)
        expect(mutate).not.toHaveBeenCalled()
    })

    it('a refused switch shows the text of the server, keeps the stored choice and reads the state again', async () => {
        const w = await mountCe(NONE_NO_DOMAIN)
        mutate.mockRejectedValueOnce(refusal('Not authorized'))
        await choose(w, 'LEGACY_UUID')
        expect(byId(w, 'tea-serving-error').text()).toBe('Not authorized')
        expect(checkedModes(w)).toEqual(['NONE'])
        expect(callsOf('TeaOrgServing')).toHaveLength(2)
        expect(byId(w, 'tea-api-base').exists()).toBe(false)
    })

    // DOMAIN can be stored on a CE: through the API, or in a database that came from ReARM Pro.
    it('a stored mode CE does not offer checks neither choice, says so, and each choice leaves it', async () => {
        expect(TEA_CE_OTHER_MODE).toBe(OTHER_MODE)
        for (const [stored, base] of [[DOMAIN_SERVED, DOMAIN_API], [DOMAIN_HOSTED, DOMAIN_API], [DOMAIN_LOST, null]] as const) {
            for (const mode of ['NONE', 'LEGACY_UUID']) {
                mutate.mockReset()
                const w = await mountCe(stored)
                expect(optionLabels(w)).toHaveLength(2)
                expect(checkedModes(w)).toEqual([])
                expect(byId(w, 'tea-serving-other-mode').text()).toBe(OTHER_MODE)
                if (base) expect(byId(w, 'tea-api-base').text()).toBe(base)
                else expect(byId(w, 'tea-not-served').text()).toBe(TEA_NOT_SERVED)
                setResult(mode === 'NONE' ? NONE_NO_DOMAIN : LEGACY_NO_DOMAIN)
                await choose(w, mode)
                expect(mutate).toHaveBeenCalledTimes(1)
                expect(mutate.mock.calls[0][0].variables).toEqual({ org: ORG, teaServing: mode, teaWellKnownHosting: 'NONE' })
                expect(checkedModes(w)).toEqual([mode])
                expect(byId(w, 'tea-serving-other-mode').exists()).toBe(false)
            }
        }
        expect(errors).not.toHaveBeenCalled()
    })

    it('the notice stands where publishing is enabled and nothing is served, and nowhere else', async () => {
        expect(TEA_CE_PUBLISHING_NOT_SERVED).toBe(NOTICE)
        const org = (c = {}) => profileRow('ORGANIZATION', c)
        const component = (c = {}) => profileRow('COMPONENT', c)
        const off = { publishing: 'DISABLED' }
        const follows = { mode: 'FOLLOW_PERSPECTIVE', publishing: null, visibility: null }
        const cases: [string, any[], any, Record<string, any>, boolean][] = [
            ['the organization, Private', [org()], NONE_NO_DOMAIN, {}, true],
            ['the organization, Public', [org({ visibility: 'PUBLIC' })], NONE_NO_DOMAIN, {}, true],
            ['an override alone', [org(off), component()], NONE_NO_DOMAIN, {}, true],
            ['an override with no organization row', [component()], NONE_NO_ID, {}, true],
            ['no row', [], NONE_NO_DOMAIN, {}, false],
            ['all disabled', [org(off), component(off)], NONE_NO_DOMAIN, {}, false],
            ['a following row', [org(off), component(follows)], NONE_NO_DOMAIN, {}, false],
            ['served', [org()], LEGACY_NO_DOMAIN, {}, false],
            ['another stored mode', [org()], DOMAIN_LOST, {}, false],
            ['another stored mode that serves', [org()], DOMAIN_SERVED, {}, false],
            ['Pro', [org({ visibility: 'PUBLIC' })], NONE_NO_DOMAIN, { installationType: 'MANAGED_SERVICE' }, false],
        ]
        for (const [what, rows, discovery, props, shown] of cases) {
            profileRows = rows
            const w = await mountCe(discovery, props)
            expect(notice(w).exists(), what).toBe(shown)
            if (shown) expect(notice(w).text(), what).toBe(NOTICE)
        }
        expect(errors).not.toHaveBeenCalled()
    })

    it('the notice follows a save, a removal and the switch on the open page', async () => {
        const w = await mountCe(NONE_NO_DOMAIN)
        expect(notice(w).exists()).toBe(false)
        profileRows = [profileRow('ORGANIZATION')]
        await editorEvent(w, 'saved')
        expect(notice(w).exists()).toBe(true)

        setResult(LEGACY_NO_DOMAIN)
        await choose(w, 'LEGACY_UUID')
        expect(notice(w).exists()).toBe(false)
        setResult(NONE_NO_DOMAIN)
        await choose(w, 'NONE')
        expect(notice(w).exists()).toBe(true)

        profileRows = [profileRow('ORGANIZATION', { publishing: 'DISABLED' })]
        await editorEvent(w, 'saved')
        expect(notice(w).exists()).toBe(false)
        profileRows = [profileRow('ORGANIZATION')]
        await editorEvent(w, 'saved')
        expect(notice(w).exists()).toBe(true)
        profileRows = []
        await editorEvent(w, 'removed')
        expect(notice(w).exists()).toBe(false)
        expect(errors).not.toHaveBeenCalled()
    })

    it('someone who is not an administrator reads the state and the notice and changes nothing', async () => {
        profileRows = [profileRow('ORGANIZATION')]
        const w = await mountCe(NONE_NO_DOMAIN, { isOrgAdmin: false })
        expect(checkedModes(w)).toEqual(['NONE'])
        expect(notice(w).text()).toBe(NOTICE)
        for (const m of ['NONE', 'LEGACY_UUID']) expect(inputDisabled(w, 'tea-serving-option-' + m)).toBe(true)
        await emitServing(w, 'LEGACY_UUID')
        expect(mutate).not.toHaveBeenCalled()
    })

    it('CE never speaks of an assigned domain or a legacy path, whatever is stored', async () => {
        // The TEI domain, where an organization hosts its own document, is another thing and may be named.
        const words = (w: any) => byId(w, 'tea-discovery').text().replace('https://<your TEI domain>/', '')
        const clean = (w: any, what: string) => {
            expect(words(w), what).not.toMatch(/domain|assign|legacy|\bpath\b/i)
            for (const el of byId(w, 'tea-discovery').findAll('[aria-label]')) {
                expect(el.attributes('aria-label'), what).not.toMatch(/domain|assign|legacy|\bpath\b/i)
            }
            for (const id of PRO_ONLY) expect(byId(w, id).exists(), what + ' ' + id).toBe(false)
            expect(w.findAllComponents(NRadioGroup), what).toHaveLength(1)
        }
        const states = { NONE_NO_ID, NONE_NO_DOMAIN, NONE_DOMAIN, LEGACY_NO_DOMAIN, DOMAIN_SERVED, DOMAIN_LOST, DOMAIN_LOST_NO_ID }
        for (const [name, state] of Object.entries(states)) {
            for (const isOrgAdmin of [true, false]) clean(await mountCe(state, { isOrgAdmin }), name + ' ' + isOrgAdmin)
        }
        const w = await mountCe(NONE_NO_DOMAIN)
        mutate.mockRejectedValueOnce(refusal('Not authorized'))
        await choose(w, 'LEGACY_UUID')
        expect(byId(w, 'tea-serving-error').exists()).toBe(true)
        clean(w, 'a refused switch')
    })
})
