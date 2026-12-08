// @vitest-environment happy-dom
//
// FDAW-164 U-2: the switch's state never offers by mistake: an error, a refusal and the OSS edition read as all
// false, the query is skipped on OSS, and the label follows the preview text.
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises } from '@vue/test-utils'
import { ref } from 'vue'

const query = vi.fn()
vi.mock('@/utils/graphql', () => ({ default: { query: (...a: any[]) => query(...a), mutate: vi.fn() } }))
vi.mock('@/utils/fetchClient', () => ({ fetchWithAuth: vi.fn(), fetchArrayBufferWithAuth: vi.fn() }))

const { FDA_PREMARKET_SWITCH_OFF, FDA_PREMARKET_SWITCH_QUERY, fdaPremarketLabel, fdaPremarketOffered, fdaPremarketSwitchOf,
    SUBMISSIONS_SWITCH_OFF_HINT_LEAD, SUBMISSIONS_SWITCH_OFF_HINT_LINK, SUBMISSIONS_SWITCH_OFF_HINT_TAIL,
    submissionsSwitchOffHintShown, useFdaPremarketSwitch } = await import('./fdaPremarketSwitch')

const OFF = { available: false, on: false, offered: false, previewText: null }
const PREVIEW = 'PREVIEW - not validated for submission'

describe('fdaPremarketSwitch (FDAW-164 U-2)', () => {
    beforeEach(() => { query.mockReset() })

    it('reads the organization with no-cache and takes exactly true', async () => {
        query.mockResolvedValue({ data: { fdaPremarketSwitch: { available: true, on: true, offered: true, previewText: PREVIEW } } })
        const h = useFdaPremarketSwitch(ref('o1'), ref('SAAS'))
        await flushPromises()
        expect(query.mock.calls).toEqual([[{ query: FDA_PREMARKET_SWITCH_QUERY, variables: { org: 'o1' }, fetchPolicy: 'no-cache' }]])
        expect(h.fdaSwitch.value).toEqual({ available: true, on: true, offered: true, previewText: PREVIEW })
        expect(h.loaded.value).toBe(true)
    })

    it('a query error gives all false', async () => {
        query.mockRejectedValue(new Error('boom'))
        const warn = vi.spyOn(console, 'warn').mockImplementation(() => {})
        const h = useFdaPremarketSwitch(ref('o1'), ref('SAAS'))
        await flushPromises()
        expect(h.fdaSwitch.value).toEqual(OFF)
        expect(h.loadError.value).toBe(true)
        warn.mockRestore()
    })

    it('a refused read (errors in the answer) gives all false', async () => {
        query.mockResolvedValue({ errors: [{ message: 'denied' }], data: { fdaPremarketSwitch: { available: true, on: true, offered: true } } })
        const warn = vi.spyOn(console, 'warn').mockImplementation(() => {})
        const h = useFdaPremarketSwitch(ref('o1'), ref('SAAS'))
        await flushPromises()
        expect(h.fdaSwitch.value).toEqual(OFF)
        warn.mockRestore()
    })

    it('skips the query on OSS and without an organization, all false', async () => {
        const h = useFdaPremarketSwitch(ref('o1'), ref('OSS'))
        const g = useFdaPremarketSwitch(ref(''), ref('SAAS'))
        await flushPromises()
        expect(query).not.toHaveBeenCalled()
        expect(h.fdaSwitch.value).toEqual(OFF)
        expect(g.fdaSwitch.value).toEqual(OFF)
    })

    it('all false until loaded; apply() takes an answered state', async () => {
        let resolve: (v: any) => void = () => {}
        query.mockReturnValue(new Promise(r => { resolve = r }))
        const h = useFdaPremarketSwitch(ref('o1'), ref('SAAS'))
        expect(h.fdaSwitch.value).toEqual(OFF)
        h.apply({ available: true, on: true, offered: true, previewText: PREVIEW })
        resolve({ data: { fdaPremarketSwitch: { available: true, on: false, offered: false } } })
        await flushPromises()
        expect(h.fdaSwitch.value.offered).toBe(true) // the late read does not overwrite the applied answer
    })

    it('a served object is normalised: only exactly true counts, an empty preview text is none', () => {
        expect(fdaPremarketSwitchOf(null)).toEqual(OFF)
        expect(fdaPremarketSwitchOf({ available: 'true', on: 1, offered: null, previewText: '' })).toEqual(OFF)
        expect(fdaPremarketSwitchOf({ available: true, on: false, offered: false, previewText: PREVIEW }))
            .toEqual({ available: true, on: false, offered: false, previewText: PREVIEW })
    })

    it('the label follows the preview text', () => {
        expect(fdaPremarketLabel(PREVIEW)).toBe('FDA premarket (preview)')
        expect(fdaPremarketLabel(null)).toBe('FDA premarket')
        expect(fdaPremarketLabel('')).toBe('FDA premarket')
    })
})

describe('fdaPremarketOffered (FDAW-231 T-11)', () => {
    beforeEach(() => { query.mockReset() })
    const answer = (offered: unknown) => ({ data: { fdaPremarketSwitch: { available: true, on: true, offered,
        previewText: PREVIEW } } })

    it('is true only for offered exactly true, read with no-cache', async () => {
        query.mockResolvedValue(answer(true))
        expect(await fdaPremarketOffered('o1', 'SAAS')).toBe(true)
        expect(query.mock.calls).toEqual([[{ query: FDA_PREMARKET_SWITCH_QUERY, variables: { org: 'o1' }, fetchPolicy: 'no-cache' }]])
        query.mockResolvedValue(answer(false))
        expect(await fdaPremarketOffered('o1', 'SAAS')).toBe(false)
        query.mockResolvedValue(answer('true'))
        expect(await fdaPremarketOffered('o1', 'SAAS')).toBe(false)
    })

    it('is false on a refusal and on a thrown query', async () => {
        const warn = vi.spyOn(console, 'warn').mockImplementation(() => {})
        query.mockResolvedValue({ ...answer(true), errors: [{ message: 'Not authorized' }] })
        expect(await fdaPremarketOffered('o1', 'SAAS')).toBe(false)
        query.mockRejectedValue(new Error('network'))
        expect(await fdaPremarketOffered('o1', 'SAAS')).toBe(false)
        warn.mockRestore()
    })

    it('sends no query on OSS or without an organization', async () => {
        query.mockResolvedValue(answer(true))
        expect(await fdaPremarketOffered('o1', 'OSS')).toBe(false)
        expect(await fdaPremarketOffered(null, 'SAAS')).toBe(false)
        expect(await fdaPremarketOffered(undefined, 'SAAS')).toBe(false)
        expect(query).not.toHaveBeenCalled()
    })
})

describe('FDAW-256 hint', () => {
    const SWITCHED_OFF = { available: true, on: false, offered: false, previewText: null }
    const OPTS = { isProduct: true, isOrgAdmin: true, installationType: 'SAAS' }

    it('shows for an administrator on a product while the installation makes it available and the organization has it off', () => {
        expect(submissionsSwitchOffHintShown(SWITCHED_OFF, OPTS)).toBe(true)
    })

    it('does not show when any one condition changes', () => {
        expect(submissionsSwitchOffHintShown(SWITCHED_OFF, { ...OPTS, isOrgAdmin: false })).toBe(false)
        expect(submissionsSwitchOffHintShown(SWITCHED_OFF, { ...OPTS, isProduct: false })).toBe(false)
        expect(submissionsSwitchOffHintShown(SWITCHED_OFF, { ...OPTS, installationType: 'OSS' })).toBe(false)
        expect(submissionsSwitchOffHintShown({ ...SWITCHED_OFF, on: true, offered: true }, OPTS)).toBe(false)
        expect(submissionsSwitchOffHintShown({ ...SWITCHED_OFF, available: false }, OPTS)).toBe(false)
        expect(submissionsSwitchOffHintShown(FDA_PREMARKET_SWITCH_OFF, OPTS)).toBe(false)
        expect(submissionsSwitchOffHintShown(null, OPTS)).toBe(false)
        expect(submissionsSwitchOffHintShown(undefined, OPTS)).toBe(false)
    })

    it('the three texts word for word, with none of the banned words (FDAW-214 list)', () => {
        expect(SUBMISSIONS_SWITCH_OFF_HINT_LEAD).toBe('Submissions are hidden: FDA premarket (preview) is switched off for'
            + ' this organization. You can switch it on under ')
        expect(SUBMISSIONS_SWITCH_OFF_HINT_LINK).toBe('Organization Settings > Admin Settings > Regulatory')
        expect(SUBMISSIONS_SWITCH_OFF_HINT_TAIL).toBe('.')
        const t = SUBMISSIONS_SWITCH_OFF_HINT_LEAD + SUBMISSIONS_SWITCH_OFF_HINT_LINK + SUBMISSIONS_SWITCH_OFF_HINT_TAIL
        for (const w of ['signed', 'approved', 'authorized', 'Sign', 'critical', 'Known unacceptable', 'reportable']) {
            expect(t.includes(w), `${w} in ${t}`).toBe(false)
        }
    })
})
