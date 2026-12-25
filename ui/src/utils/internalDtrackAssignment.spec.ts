import { describe, expect, it } from 'vitest'
import type { InternalDtrackInstance } from './internalDtrack'
import { assignText, notUsingNote, organizationUse, removeText, sharingText } from './internalDtrackAssignment'

// What a global administrator reads before an organization is assigned, moved or removed, and before an instance is
// shared: whole texts, written out here.

const ACME = { uuid: 'u-acme', name: 'Acme', assignedAt: null, origin: 'ADMINISTRATOR' as const }
const BETA = { uuid: 'u-beta', name: 'Beta', assignedAt: null, origin: 'ADMINISTRATOR' as const }
const NAMELESS = { uuid: 'u-gone', name: null, assignedAt: null, origin: 'ADMINISTRATOR' as const }
const instance = (name: string, sharing: 'EXCLUSIVE' | 'SHARED', organizations: any[] = [], more = {}) =>
    ({ name, sharing, organizations, organizationCount: organizations.length, configPresence: 'CONFIGURED', ...more }) as InternalDtrackInstance

const MOVE = 'Acme uses one now. Its SBOM data will be uploaded to two and scanned again there; findings stay visible meanwhile. '
const EXTERNAL_ON_TWO = 'Acme is assigned to two. It uses an external Dependency-Track now; two is used only if that integration is deleted. '
const ROW_1 = 'It starts with the license policy it had when it last used an internal Dependency-Track, if any; its administrators can change it.'
const ROW_2 = 'The license policy of two applies to it. Its administrators can change that policy, for every organization on two. '
    + 'A license policy kept for Acme from earlier is removed.'
const ROW_3 = 'Its license policy moves to two and is removed from one.'
const ROW_4 = 'The license policy of two will apply to it. Its own license policy on one stops applying and is removed. '
    + 'Its administrators can change the policy of two, for every organization on two.'
const ROW_5 = 'It starts on two with a copy of the license policy of one, which its administrators can then change.'
const ROW_6 = 'The license policy of two will apply to it instead of that of one.'

describe('before an organization is assigned', () => {
    it.each([
        ['first, exclusive', undefined, 'EXCLUSIVE', [], 'Acme will be scanned by two: its SBOM data is uploaded there. ' + ROW_1, ROW_1],
        ['first, shared: a kept license policy is removed', undefined, 'SHARED', [BETA, NAMELESS],
            'Acme will be scanned by two, together with Beta, u-gone: its SBOM data is uploaded there. ' + ROW_2, ROW_2],
        ['first, shared without organizations', undefined, 'SHARED', [], 'Acme will be scanned by two: its SBOM data is uploaded there. ' + ROW_2, ROW_2],
        ['move, both exclusive', 'EXCLUSIVE', 'EXCLUSIVE', [], MOVE + ROW_3, ROW_3],
        ['move, exclusive to shared', 'EXCLUSIVE', 'SHARED', [BETA], MOVE + ROW_4, ROW_4],
        ['move, shared to exclusive', 'SHARED', 'EXCLUSIVE', [], MOVE + ROW_5, ROW_5],
        ['move, both shared', 'SHARED', 'SHARED', [BETA], MOVE + ROW_6, ROW_6]
    ] as const)('%s', (_name, fromSharing, toSharing, others, text, policyPart) => {
        const from = fromSharing && instance('one', fromSharing, [ACME])
        const to = instance('two', toSharing, [...others])
        expect(assignText(ACME, to, from, false, null)).toBe(text)
        expect(assignText(ACME, to, from, true, null)).toBe(EXTERNAL_ON_TWO + policyPart)
    })

    it('a move from an instance that left the configuration', () => {
        const from = instance('one', 'EXCLUSIVE', [ACME], { configPresence: 'ABSENT', organizationCount: 0 })
        const to = instance('two', 'EXCLUSIVE')
        expect(assignText(ACME, to, from, false, null)).toBe('Acme is assigned to one, which is not in the deployment configuration any '
            + 'more. Its SBOM data will be uploaded to two and scanned there; findings stay visible meanwhile. ' + ROW_3)
        expect(assignText(ACME, to, from, true, null)).toBe(EXTERNAL_ON_TWO + ROW_3)
    })

    it.each([
        ['PENDING', ' The last change to the license policy of two is not applied in its Dependency-Track yet (PENDING). Until it is, '
            + 'Acme can show license violations of an earlier policy.'],
        ['FAILED', ' The last change to the license policy of two could not be applied in its Dependency-Track (FAILED); ReARM keeps '
            + 'trying. Until it is applied, Acme can show license violations of an earlier policy.'],
        ['IN_EFFECT', ''], ['REEVALUATING', ''], ['INSTANCE_NOT_READY', ''], [null, '']
    ] as const)('the license policy of the instance reads %s', (state, end) => {
        expect(assignText(ACME, instance('two', 'EXCLUSIVE'), undefined, false, state))
            .toBe('Acme will be scanned by two: its SBOM data is uploaded there. ' + ROW_1 + end)
    })
})

describe('before an organization is removed', () => {
    const KEPT = ' Its license policy is kept and applies again when it is assigned an instance of its own; one is left without one.'
    const STAYS = ' The license policy of one stays for the organizations that use it. A copy is kept for Acme.'
    const EXTERNAL = 'Acme is no longer assigned to one. It uses an external Dependency-Track now and nothing changes for it until that integration is deleted.'
    const ABSENT = 'Acme is no longer assigned to one, which is not in the deployment configuration any more. Findings already stored stay'
    it.each([
        ['CONFIGURED', 'INTERNAL', 'Acme will no longer be scanned by an internal Dependency-Track, and will see a warning that says so. '
            + 'Findings already stored stay and are no longer updated.'],
        ['CONFIGURED', 'EXTERNAL', EXTERNAL],
        ['CONFIGURED', 'ARCHIVED', 'Acme is archived and is no longer assigned to one.'],
        ['CONFIGURED', 'UNKNOWN', 'Acme is no longer assigned to one, which it did not use. Nothing else changes for it.'],
        ['ABSENT', 'INTERNAL', ABSENT + ' and are no longer updated.'],
        ['ABSENT', 'EXTERNAL', EXTERNAL],
        ['ABSENT', 'ARCHIVED', 'Acme is archived and is no longer assigned to one.'],
        ['ABSENT', 'UNKNOWN', ABSENT + '; no internal Dependency-Track updates them.']
    ] as const)('%s, %s', (configPresence, use, text) => {
        expect(removeText(ACME, instance('one', 'EXCLUSIVE', [ACME], { configPresence }), use)).toBe(text + KEPT)
        expect(removeText(ACME, instance('one', 'SHARED', [ACME, BETA], { configPresence }), use)).toBe(text + STAYS)
    })
})

describe('whether an assigned organization uses its instance', () => {
    const one = instance('one', 'SHARED', [ACME, BETA])
    it.each([
        ['live', ACME, ['u-acme'], false, 'INTERNAL'],
        ['live with an external integration', ACME, ['u-acme'], true, 'EXTERNAL'],
        ['archived', ACME, ['u-beta'], false, 'ARCHIVED'],
        ['archived with an external integration', ACME, ['u-beta'], true, 'ARCHIVED'],
        ['no longer there at all', NAMELESS, ['u-beta'], false, 'UNKNOWN'],
        ['no list of organizations, external', ACME, null, true, 'UNKNOWN'],
        ['no list of organizations, no integration', ACME, null, false, 'INTERNAL']
    ] as const)('%s', (_name, org, live, isExternal, use) => {
        expect(organizationUse(org, one, live && [...live], isExternal)).toBe(use)
    })
    it('no list of organizations, and the instance serves none', () => {
        expect(organizationUse(ACME, { ...one, organizationCount: 0 }, null, false)).toBe('UNKNOWN')
    })
})

describe('before the mode changes', () => {
    it('to shared: who sees and who changes the license policy, and that the name is shown', () => {
        const text = 'More than one organization can then use one. They share its capacity and one license policy. The administrators of '
            + 'every organization on one can then change its license policy, and each change applies to all of them. The members of every '
            + 'organization on one can see the policy. The name of this instance, one, is shown to the administrators of every organization on it.'
        expect(sharingText(instance('one', 'EXCLUSIVE'))).toBe(text)
        expect(sharingText(instance('one', 'EXCLUSIVE', [ACME]))).toBe(text)
    })
    it('to exclusive', () => {
        expect(sharingText(instance('one', 'SHARED', [ACME])))
            .toBe('Only Acme can then use one. Its license policy stays and can be changed by the administrators of Acme.')
        expect(sharingText(instance('one', 'SHARED'))).toBe('Only one organization can then use one. Its license policy is removed.')
    })
})

describe('the note on organizations that do not use the instance', () => {
    it('counts them, and says nothing for an instance that left the configuration', () => {
        const i = instance('one', 'SHARED', [ACME, BETA, NAMELESS], { organizationCount: 1 })
        expect(notUsingNote(i)).toBe('(2 of them do not use it: an external Dependency-Track is set, or the organization is archived)')
        expect(notUsingNote({ ...i, organizationCount: 3 })).toBeNull()
        expect(notUsingNote({ ...i, configPresence: 'ABSENT', organizationCount: 0 })).toBeNull()
    })
})
