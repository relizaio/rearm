// @vitest-environment happy-dom
//
// FDAW-168 3.11: the organization's Package registry hashes setting (Organization Settings > Admin Settings >
// Regulatory). It reads its own organization's setting (no-cache), sends the switch, and only for a backend without
// entries by package URL the patterns with it, shows the answer, keeps the read state and shows the server sentence as text on a refusal, and is disabled with the
// "not available" sentence while the installation does not offer the lookups and for anyone but an administrator.
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { defineComponent, h } from 'vue'
import { flushPromises, mount } from '@vue/test-utils'
import { NInput, NNotificationProvider } from 'naive-ui'

/** the reads of the setting, and those of the entries by package URL */
const query = vi.fn()
const patterns = vi.fn()
const isForPatterns = (o: any) => o.query.definitions[0].name.value === 'packagePatterns'
const mutate = vi.fn()
vi.mock('@/utils/graphql', () => ({ default: { query: (...a: any[]) => isForPatterns(a[0]) ? patterns(...a) : query(...a), mutate: (...a: any[]) => mutate(...a) } }))

const { default: Setting } = await import('./RegistryHashSetting.vue')
const { REGISTRY_HASH_SETTINGS_QUERY, SET_REGISTRY_HASH_SETTINGS, SET_REGISTRY_HASH_SWITCH, parseSkipPatterns, registryHashSettingsOf,
    skipPatternsText } = await import('@/utils/registryHashSettings')

const ON = 'When on, ReARM sends the name and version of each component without a hash to npm, PyPI or Maven'
    + ' Central (or this installation\'s mirrors) to read its published hash.'
const HELP = ON + ' Before you turn it on, add an entry under Package exclusions for every private package namespace, for example package URL'
    + ' contains @acme/: these lookups then leave it out. An internal Dependency-Track asks public registries too and needs an entry by namespace or name.'
const OLDER_HELP = ON + ' Before you turn it on, add a pattern for every private package namespace, for example @acme/: these lookups then leave it out.'
const NOT_AVAILABLE = 'Package registry lookups are not available on this installation'
const HOSTILE = '<img src=x onerror="window.__hit=1"><b>b</b>'
const READ = (s: Record<string, any> = {}) =>
    ({ data: { registryHashSettings: { available: true, enabled: false, skipPatterns: ['@acme/'], ...s } } })
const KNOWN = async () => ({ data: { packagePatterns: {} } })
const UNKNOWN = async () => { throw new Error('Validation error') }
const ANSWER = (s: Record<string, any>) =>
    ({ data: { setRegistryHashSettings: { available: true, enabled: false, skipPatterns: [], ...s } } })

async function mountSetting (props: Record<string, any> = {}) {
    const w = mount(defineComponent({
        render: () => h(NNotificationProvider, () => h(Setting, { orgUuid: 'o1', isOrgAdmin: true, ...props })),
    }), { attachTo: document.body })
    await flushPromises()
    return w
}
const sw = (w: any) => w.find('[data-testid="registry-hash-switch"]')
const isOn = (w: any) => sw(w).attributes('aria-checked') === 'true'
const isDisabled = (w: any) => sw(w).classes().join(' ').includes('n-switch--disabled')
const tid = (w: any, id: string) => w.find(`[data-testid="${id}"]`)
async function typePatterns (w: any, text: string) {
    w.findComponent(NInput).vm.$emit('update:value', text)
    await flushPromises()
}

beforeEach(() => {
    for (const m of [query, mutate, patterns]) m.mockReset()
    patterns.mockImplementation(KNOWN)
    vi.spyOn(console, 'error').mockImplementation(() => undefined)
})

describe('registryHashSettings helpers', () => {
    it('parses one pattern per line, trimmed, empty lines dropped; joins them back', () => {
        expect(parseSkipPatterns(' @acme/ \r\n\n  com.acme.  \n')).toEqual(['@acme/', 'com.acme.'])
        expect(parseSkipPatterns('')).toEqual([])
        expect(skipPatternsText(['@a/', '@b/'])).toBe('@a/\n@b/')
    })

    it('reads only a complete answer', () => {
        expect(registryHashSettingsOf({ available: true, enabled: true, skipPatterns: ['x'] }))
            .toEqual({ available: true, enabled: true, skipPatterns: ['x'] })
        expect(registryHashSettingsOf(null)).toBeNull()
        expect(registryHashSettingsOf({ available: true, enabled: null, skipPatterns: [] })).toBeNull()
        expect(registryHashSettingsOf({ available: true, enabled: true })).toBeNull()
    })
})

describe('RegistryHashSetting (FDAW-168 3.11)', () => {
    it('reads its organization once, no-cache, and shows the switch, the sentence and where the patterns are', async () => {
        query.mockResolvedValue(READ())
        const w = await mountSetting()
        expect(query.mock.calls).toEqual([[{ query: REGISTRY_HASH_SETTINGS_QUERY, variables: { orgUuid: 'o1' },
            fetchPolicy: 'no-cache' }]])
        expect(tid(w, 'registry-hash-label').text()).toBe('Package registry hashes')
        expect(tid(w, 'registry-hash-help').text()).toBe(HELP)
        expect(isOn(w)).toBe(false)
        expect(isDisabled(w)).toBe(false)
        expect(w.findComponent(NInput).exists()).toBe(false)
        expect(tid(w, 'registry-hash-patterns-moved').text()).toBe('Skip patterns are edited under Package exclusions. This list is on the'
            + ' Dependency-Track card of the organization\'s integrations.')
        expect(tid(w, 'registry-hash-not-available').exists()).toBe(false)
    })

    it('the switch sends enabled alone, which leaves the patterns as they are stored, and shows the answer', async () => {
        query.mockResolvedValue(READ())
        mutate.mockResolvedValue(ANSWER({ enabled: true, skipPatterns: ['@acme/'] }))
        const w = await mountSetting()
        await sw(w).trigger('click')
        await flushPromises()
        expect(mutate.mock.calls).toEqual([[{ mutation: SET_REGISTRY_HASH_SWITCH, variables: { orgUuid: 'o1', enabled: true },
            fetchPolicy: 'no-cache' }]])
        expect(isOn(w)).toBe(true)
    })

    it('a backend that cannot be asked about the entries keeps no field that could overwrite a list', async () => {
        query.mockResolvedValue(READ())
        patterns.mockRejectedValue(new Error('down'))
        const w = await mountSetting()
        expect(w.findComponent(NInput).exists()).toBe(false)
        expect(tid(w, 'registry-hash-patterns-moved').exists()).toBe(true)
    })

    it('an older backend: the patterns are entered here, and the switch sends them', async () => {
        patterns.mockImplementation(UNKNOWN)
        query.mockResolvedValue(READ())
        mutate.mockResolvedValue(ANSWER({ enabled: true, skipPatterns: ['@acme/', '@corp/'] }))
        const w = await mountSetting()
        expect(tid(w, 'registry-hash-help').text()).toBe(OLDER_HELP)
        expect(tid(w, 'registry-hash-patterns-moved').exists()).toBe(false)
        expect(w.findComponent(NInput).props('value')).toBe('@acme/')
        await typePatterns(w, '@acme/\n @corp/ \n')
        await sw(w).trigger('click')
        await flushPromises()
        expect(mutate.mock.calls).toEqual([[{ mutation: SET_REGISTRY_HASH_SETTINGS,
            variables: { orgUuid: 'o1', enabled: true, skipPatterns: ['@acme/', '@corp/'] }, fetchPolicy: 'no-cache' }]])
        expect(isOn(w)).toBe(true)
        expect(w.findComponent(NInput).props('value')).toBe('@acme/\n@corp/')
    })

    it('an older backend: Save patterns is enabled only after a change, and keeps the switch as it is', async () => {
        patterns.mockImplementation(UNKNOWN)
        query.mockResolvedValue(READ({ enabled: true }))
        mutate.mockResolvedValue(ANSWER({ enabled: true, skipPatterns: ['@x/'] }))
        const w = await mountSetting()
        expect(tid(w, 'registry-hash-save').attributes('disabled')).toBeDefined()
        await typePatterns(w, '@x/')
        expect(tid(w, 'registry-hash-save').attributes('disabled')).toBeUndefined()
        await tid(w, 'registry-hash-save').trigger('click')
        await flushPromises()
        expect(mutate.mock.calls[0][0].variables).toEqual({ orgUuid: 'o1', enabled: true, skipPatterns: ['@x/'] })
    })

    it('a refusal keeps the read state and shows the server sentence as text', async () => {
        query.mockResolvedValue(READ())
        mutate.mockRejectedValue({ errors: [{ message: 'A skip pattern holds a control or format character' }] })
        let w = await mountSetting()
        await sw(w).trigger('click')
        await flushPromises()
        expect(isOn(w)).toBe(false)
        expect(tid(w, 'registry-hash-error').text()).toBe('A skip pattern holds a control or format character')
        expect(query).toHaveBeenCalledTimes(1)
        w.unmount()

        mutate.mockReset()
        mutate.mockRejectedValue({ errors: [{ message: HOSTILE }] })
        w = await mountSetting()
        await sw(w).trigger('click')
        await flushPromises()
        const alert = tid(w, 'registry-hash-error')
        expect(alert.text()).toBe(HOSTILE)
        expect(alert.find('img').exists()).toBe(false)
        w.unmount()
    })

    it('not available on the installation: disabled, with the not-available sentence, and sends nothing', async () => {
        patterns.mockImplementation(UNKNOWN)
        query.mockResolvedValue(READ({ available: false }))
        const w = await mountSetting()
        expect(isDisabled(w)).toBe(true)
        expect(w.findComponent(NInput).props('disabled')).toBe(true)
        expect(tid(w, 'registry-hash-not-available').text()).toBe(NOT_AVAILABLE)
        await sw(w).trigger('click')
        await flushPromises()
        expect(mutate).not.toHaveBeenCalled()
    })

    it('not an administrator: disabled with the admin note, and sends nothing', async () => {
        query.mockResolvedValue(READ())
        const w = await mountSetting({ isOrgAdmin: false })
        expect(isDisabled(w)).toBe(true)
        expect(tid(w, 'registry-hash-admin-note').text()).toBe('An organization administrator changes this.')
        await sw(w).trigger('click')
        await flushPromises()
        expect(mutate).not.toHaveBeenCalled()
    })

    it('a failed or incomplete read renders no switch; Retry reads again', async () => {
        query.mockRejectedValue(new Error('boom'))
        const w = await mountSetting()
        expect(sw(w).exists()).toBe(false)
        expect(tid(w, 'registry-hash-load-error').text()).toContain('The setting could not be read.')
        query.mockReset()
        query.mockResolvedValue({ data: { registryHashSettings: null } })
        await tid(w, 'registry-hash-retry').trigger('click')
        await flushPromises()
        expect(query).toHaveBeenCalledTimes(1)
        expect(sw(w).exists()).toBe(false)
        query.mockResolvedValue(READ())
        await tid(w, 'registry-hash-retry').trigger('click')
        await flushPromises()
        expect(sw(w).exists()).toBe(true)
    })
})
