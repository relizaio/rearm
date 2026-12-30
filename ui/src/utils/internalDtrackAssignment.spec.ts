import { describe, expect, it } from 'vitest'
import type { InternalDtrackInstance } from './internalDtrack'
import { formatTime } from './licensePolicy'
import {
    assignText, assignedUse, instancesHint, notChosenNote, notScannedByAssignmentNotes, notUsingNote, organizationUse, pendingState, removeText, sharingText
} from './internalDtrackAssignment'

// What a global administrator reads before an organization is assigned, moved or removed, and before an instance is
// shared: whole texts, written out here, for an edition without package rules and for one with them. An empty line stands
// between what happens to the scanning, to findings and rules, what leaves the installation, and the license policy.

const ACME = { uuid: 'u-acme', name: 'Acme', assignedAt: null, origin: 'ADMINISTRATOR' as const }
const BETA = { uuid: 'u-beta', name: 'Beta', assignedAt: null, origin: 'ADMINISTRATOR' as const }
const NAMELESS = { uuid: 'u-gone', name: null, assignedAt: null, origin: 'ADMINISTRATOR' as const }
const instance = (name: string, sharing: 'EXCLUSIVE' | 'SHARED', organizations: any[] = [], more = {}) =>
    ({ name, sharing, organizations, organizationCount: organizations.length, configPresence: 'CONFIGURED', ...more }) as InternalDtrackInstance

const MOVE = 'Acme uses one now. Its SBOM data will be uploaded to two and scanned again there; findings stay visible meanwhile.\n\n'
const EXTERNAL_ON_TWO = 'Acme is assigned to two. It uses an external Dependency-Track now; two is used only when an administrator of Acme chooses it '
    + 'on the Integrations page.\n\n'
/** what follows from the first scan by an instance, and what it sends out */
const FIRST_SCAN = 'If another Dependency-Track scanned it before, its findings are replaced by those of two, license violations then come only from the '
    + 'license policy of two, and the rules of its releases are evaluated again, which can reject, lock or publish a release or send emails.\n\n'
    + 'The internal Dependency-Track asks public package registries about your packages by name and, if a Trivy server is configured, sends it the '
    + 'package list.\n\n'
const SCANNED_BY_TWO = 'Acme will be scanned by two: its SBOM data is uploaded there.\n\n' + FIRST_SCAN
const ROW_1 = 'It starts with the license policy it had when it last used an internal Dependency-Track, if any; its administrators can change it.'
const ROW_2 = 'The license policy of two applies to it. Its administrators can change that policy, for every organization on two. '
    + 'A license policy kept for Acme from earlier is removed.'
const ROW_3 = 'Its license policy moves to two and is removed from one.'
const ROW_4 = 'The license policy of two will apply to it. Its own license policy on one stops applying and is removed. '
    + 'Its administrators can change the policy of two, for every organization on two.'
const ROW_5 = 'It starts on two with a copy of the license policy of one, which its administrators can then change.'
const ROW_6 = 'The license policy of two will apply to it instead of that of one.'

describe('without package rules, before an organization is assigned', () => {
    it.each([
        ['first, exclusive', undefined, 'EXCLUSIVE', [], SCANNED_BY_TWO + ROW_1, ROW_1],
        ['first, shared: a kept license policy is removed', undefined, 'SHARED', [BETA, NAMELESS],
            'Acme will be scanned by two, together with Beta, u-gone: its SBOM data is uploaded there.\n\n' + FIRST_SCAN + ROW_2, ROW_2],
        ['first, shared without organizations', undefined, 'SHARED', [], SCANNED_BY_TWO + ROW_2, ROW_2],
        ['move, both exclusive', 'EXCLUSIVE', 'EXCLUSIVE', [], MOVE + ROW_3, ROW_3],
        ['move, exclusive to shared', 'EXCLUSIVE', 'SHARED', [BETA], MOVE + ROW_4, ROW_4],
        ['move, shared to exclusive', 'SHARED', 'EXCLUSIVE', [], MOVE + ROW_5, ROW_5],
        ['move, both shared', 'SHARED', 'SHARED', [BETA], MOVE + ROW_6, ROW_6]
    ] as const)('%s', (_name, fromSharing, toSharing, others, text, policyPart) => {
        const from = fromSharing && instance('one', fromSharing, [ACME])
        const to = instance('two', toSharing, [...others])
        expect(assignText(ACME, to, from, 'INTERNAL', null, false)).toBe(text)
        expect(assignText(ACME, to, from, 'EXTERNAL', null, false)).toBe(EXTERNAL_ON_TWO + policyPart)
    })

    it('a move from an instance that left the configuration', () => {
        const from = instance('one', 'EXCLUSIVE', [ACME], { configPresence: 'ABSENT', organizationCount: 0 })
        const to = instance('two', 'EXCLUSIVE')
        expect(assignText(ACME, to, from, 'INTERNAL', null, false)).toBe('Acme is assigned to one, which is not in the deployment configuration any '
            + 'more. Its SBOM data will be uploaded to two and scanned there; findings stay visible meanwhile.\n\n' + FIRST_SCAN + ROW_3)
        expect(assignText(ACME, to, from, 'EXTERNAL', null, false)).toBe(EXTERNAL_ON_TWO + ROW_3)
    })

    it.each([
        ['PENDING', ' The last change to the license policy of two is not applied in its Dependency-Track yet (PENDING). Until it is, '
            + 'Acme can show license violations of an earlier policy.'],
        ['FAILED', ' The last change to the license policy of two could not be applied in its Dependency-Track (FAILED); ReARM keeps '
            + 'trying. Until it is applied, Acme can show license violations of an earlier policy.'],
        ['IN_EFFECT', ''], ['REEVALUATING', ''], ['INSTANCE_NOT_READY', ''], [null, '']
    ] as const)('the license policy of the instance reads %s', (state, end) => {
        expect(assignText(ACME, instance('two', 'EXCLUSIVE'), undefined, 'INTERNAL', state, false)).toBe(SCANNED_BY_TWO + ROW_1 + end)
    })
})

describe('without package rules, before an organization is removed', () => {
    const KEPT = '\n\nIts license policy is kept and applies again when it is assigned an instance of its own; one is left without one.'
    const STAYS = '\n\nThe license policy of one stays for the organizations that use it. A copy is kept for Acme.'
    const EXTERNAL = 'Acme is no longer assigned to one. It uses an external Dependency-Track now and nothing changes for it.'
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
        expect(removeText(ACME, instance('one', 'EXCLUSIVE', [ACME], { configPresence }), use, false)).toBe(text + KEPT)
        expect(removeText(ACME, instance('one', 'SHARED', [ACME, BETA], { configPresence }), use, false)).toBe(text + STAYS)
    })
})

describe('whether an assigned organization uses its instance', () => {
    const one = instance('one', 'SHARED', [ACME, BETA])
    it.each([
        ['live', ACME, ['u-acme'], 'INTERNAL', 'INTERNAL'],
        ['live with an external integration', ACME, ['u-acme'], 'EXTERNAL', 'EXTERNAL'],
        ['live, and has not chosen the internal one', ACME, ['u-acme'], 'NOT_CHOSEN', 'NOT_CHOSEN'],
        ['archived', ACME, ['u-beta'], 'INTERNAL', 'ARCHIVED'],
        ['archived, and has not chosen the internal one', ACME, ['u-beta'], 'NOT_CHOSEN', 'ARCHIVED'],
        ['archived with an external integration', ACME, ['u-beta'], 'EXTERNAL', 'ARCHIVED'],
        ['no longer there at all', NAMELESS, ['u-beta'], 'INTERNAL', 'UNKNOWN'],
        ['no list of organizations, external', ACME, null, 'EXTERNAL', 'UNKNOWN'],
        ['no list of organizations, and has not chosen the internal one', ACME, null, 'NOT_CHOSEN', 'NOT_CHOSEN'],
        ['no list of organizations, no integration', ACME, null, 'INTERNAL', 'INTERNAL']
    ] as const)('%s', (_name, org, live, assigned, use) => {
        expect(organizationUse(org, one, live && [...live], assigned)).toBe(use)
    })
    it('no list of organizations, and the instance serves none', () => {
        expect(organizationUse(ACME, { ...one, organizationCount: 0 }, null, 'INTERNAL')).toBe('UNKNOWN')
    })

    const SINCE = '2026-12-01T10:00:00Z'
    it.each([
        ['with an external integration', { assignment: 'UNASSIGNED', mode: 'EXTERNAL', internalNotUsedSince: null }, 'EXTERNAL'],
        ['that never had a Dependency-Track', { assignment: 'UNASSIGNED', mode: 'NONE', internalNotUsedSince: null }, 'INTERNAL'],
        ['on its instance', { assignment: 'ASSIGNED', mode: 'INTERNAL', internalNotUsedSince: null }, 'INTERNAL'],
        ['that deleted its connection, unassigned', { assignment: 'UNASSIGNED', mode: 'NONE', internalNotUsedSince: SINCE }, 'NOT_CHOSEN'],
        ['that deleted its connection, assigned', { assignment: 'ASSIGNED', mode: 'NONE', internalNotUsedSince: SINCE }, 'NOT_CHOSEN'],
        ['assigned and served by none', { assignment: 'ASSIGNED', mode: 'NONE', internalNotUsedSince: null }, 'NOT_CHOSEN'],
        ['of a backend that does not say it', { assignment: 'ASSIGNED', mode: 'NONE' }, 'INTERNAL']
    ])('what an assignment means for an organization %s', (_name, served, use) => {
        expect(assignedUse(served as any)).toBe(use)
    })
})

describe('without package rules, before the mode changes', () => {
    it('to shared: who sees and who changes the license policy, and that the name is shown', () => {
        const text = 'More than one organization can then use one. They share its capacity and one license policy. The administrators of '
            + 'every organization on one can then change its license policy, and each change applies to all of them. The members of every '
            + 'organization on one can see the policy. The name of this instance, one, is shown to the administrators of every organization on it.'
        expect(sharingText(instance('one', 'EXCLUSIVE'), false)).toBe(text)
        expect(sharingText(instance('one', 'EXCLUSIVE', [ACME]), false)).toBe(text)
    })
    it('to exclusive', () => {
        expect(sharingText(instance('one', 'SHARED', [ACME]), false))
            .toBe('Only Acme can then use one. Its license policy stays and can be changed by the administrators of Acme.')
        expect(sharingText(instance('one', 'SHARED'), false)).toBe('Only one organization can then use one. Its license policy is removed.')
    })
})

describe('the note on organizations that do not use the instance', () => {
    it('counts them, and says nothing for an instance that left the configuration', () => {
        const i = instance('one', 'SHARED', [ACME, BETA, NAMELESS], { organizationCount: 1 })
        expect(notUsingNote(i)).toBe('(2 of them do not use it: an external Dependency-Track is set, the organization is archived, or its administrators '
            + 'deleted their connection to a Dependency-Track and have not chosen the internal one)')
        expect(notUsingNote({ ...i, organizationCount: 3 })).toBeNull()
        expect(notUsingNote({ ...i, configPresence: 'ABSENT', organizationCount: 0 })).toBeNull()
    })
})

// It had a Dependency-Track of its own and deleted the connection: an assignment alone does not get it scanned.
describe('an organization that has not chosen the internal Dependency-Track', () => {
    const PRESS = 'presses "Use the internal Dependency-Track" on its Integrations page.'
    const WAITS = 'Acme will be assigned to two. It is not scanned there yet: it had a connection to a Dependency-Track of its own, and scanning starts '
        + `when an administrator of Acme ${PRESS} Its administrators see a warning that says so.\n\n`
    const two = instance('two', 'EXCLUSIVE')

    it.each([[false, ROW_1], [true, ROW_1.replace('license policy', 'license policy and package rules').replace('change it', 'change them')]])(
        'assigned, package rules %s: that nothing scans it yet, and nothing of a first scan', (packageRules, policy) => {
            expect(assignText(ACME, two, undefined, 'NOT_CHOSEN', null, packageRules)).toBe(WAITS + policy)
        })

    it('assigned from an instance that left the configuration: the same, and not that anything is uploaded', () => {
        const gone = instance('one', 'EXCLUSIVE', [ACME], { configPresence: 'ABSENT', organizationCount: 0 })
        const text = assignText(ACME, two, gone, 'NOT_CHOSEN', null, false)
        expect(text).toBe(WAITS + ROW_3)
        expect(text).not.toContain('will be uploaded')
    })

    it('moved: that neither of the two scans it', () => {
        expect(assignText(ACME, two, instance('one', 'EXCLUSIVE', [ACME]), 'NOT_CHOSEN', null, false)).toBe('Acme is assigned to one and does not use it: '
            + 'its administrators deleted their connection to a Dependency-Track and have not chosen the internal one. It will be assigned to two and '
            + `will not be scanned there either, until one of its administrators ${PRESS}\n\n${ROW_3}`)
    })

    it.each(['CONFIGURED', 'ABSENT'])('removed from an instance that is %s', (configPresence) => {
        expect(removeText(ACME, instance('one', 'EXCLUSIVE', [ACME], { configPresence }), 'NOT_CHOSEN', false)).toBe('Acme is no longer assigned to one. '
            + 'Nothing scans it now, and that does not change: its administrators deleted their connection to a Dependency-Track and did not choose the '
            + 'internal one. They go on seeing a warning that says so. If an instance is assigned to Acme again later, it is still not scanned until '
            + '"Use the internal Dependency-Track" is pressed on its Integrations page.\n\nIts license policy is kept and applies again when it is '
            + 'assigned an instance of its own; one is left without one.')
    })

    const SINCE = '2026-12-01T10:00:00Z'
    it('the note beside it, below its instance and among those without one; none beside the others', () => {
        const marked = { ...ACME, internalNotUsedSince: SINCE }
        expect(notChosenNote(marked)).toBe(`not scanned: its administrators deleted their connection to a Dependency-Track (recorded ${formatTime(SINCE)}). `
            + 'Scanning starts when "Use the internal Dependency-Track" is pressed on its Integrations page.')
        for (const none of [null, undefined]) expect(notChosenNote({ ...ACME, internalNotUsedSince: none })).toBeNull()
        expect(notScannedByAssignmentNotes([{ ...BETA, internalNotUsedSince: null }, marked, NAMELESS])).toEqual([{ uuid: 'u-acme', text: 'Acme had a '
            + `connection to a Dependency-Track of its own (recorded ${formatTime(SINCE)}): after an assignment it is scanned only when "Use the internal `
            + 'Dependency-Track" is pressed on its Integrations page.' }])
    })
})

// The eleven changes an assignment or a mode can have, each with what happens to the license policy and the package rules.
describe('with package rules', () => {
    const SCANNED = SCANNED_BY_TWO
    const NEW_VIOLATIONS = 'Once Acme is scanned by two, its releases can show new violations, and release rules that read them can act on them.'
    const LEFT_BEHIND = ' Package rules written by administrators of Acme stay on one.'
    // the copy is made at the change, so what is deleted before is not in it
    const DELETE_AFTERWARDS = ' Delete those that hold names of internal packages there afterwards: a rule that is deleted before is missing in the copy.'
    const COPY_AND_DELETE = ' Copy them first if they are still needed, and delete those that hold names of internal packages.'
    const TO_OWN = 'It starts with the license policy and package rules it had when it last used an internal Dependency-Track, if any; its '
        + 'administrators can change them.'
    const TO_SHARED = 'The license policy and package rules of two apply to it. Its administrators can change both, for every organization on two. '
        + 'Any license policy and package rules kept for Acme from earlier are removed. ' + NEW_VIOLATIONS
    const OWN_TO_OWN = 'Its license policy and package rules move to two and are removed from one.'
    const OWN_TO_SHARED = 'The license policy and package rules of two will apply to it. Its administrators can change both, for every organization '
        + 'on two. ' + NEW_VIOLATIONS + ' Its own license policy and package rules on one stop applying and are removed.'
    const COPY_FIRST = ' Copy them first if they are still needed.'
    const SHARED_TO_OWN = 'It starts on two with a copy of the license policy and package rules of one, which its administrators can then change.'
        + LEFT_BEHIND
    const SHARED_TO_SHARED = 'The license policy and package rules of two will apply to it instead of those of one. ' + NEW_VIOLATIONS + LEFT_BEHIND

    it.each([
        ['1: first, exclusive', undefined, 'EXCLUSIVE', SCANNED, TO_OWN],
        ['2: first, shared', undefined, 'SHARED', SCANNED, TO_SHARED],
        ['3: exclusive to exclusive', 'EXCLUSIVE', 'EXCLUSIVE', MOVE, OWN_TO_OWN],
        ['4: exclusive to shared', 'EXCLUSIVE', 'SHARED', MOVE, OWN_TO_SHARED + COPY_FIRST],
        ['5: shared to exclusive', 'SHARED', 'EXCLUSIVE', MOVE, SHARED_TO_OWN + DELETE_AFTERWARDS],
        ['6: shared to shared', 'SHARED', 'SHARED', MOVE, SHARED_TO_SHARED + COPY_AND_DELETE]
    ] as const)('change %s', (_name, fromSharing, toSharing, scanning, text) => {
        const from = fromSharing && instance('one', fromSharing, [ACME])
        const to = instance('two', toSharing)
        expect(assignText(ACME, to, from, 'INTERNAL', null, true)).toBe(scanning + text)
        expect(assignText(ACME, to, from, 'EXTERNAL', null, true)).toBe(EXTERNAL_ON_TWO + text)
    })

    const NOT_SCANNED = 'Acme will no longer be scanned by an internal Dependency-Track, and will see a warning that says so. Findings already '
        + 'stored stay and are no longer updated.'
    const SHARED_STAYS = '\n\nThe license policy and package rules of one stay for the organizations that use it. A copy of both is kept for Acme.'
    it('change 7: removed from an exclusive instance', () => {
        expect(removeText(ACME, instance('one', 'EXCLUSIVE', [ACME]), 'INTERNAL', true)).toBe(NOT_SCANNED + '\n\nIts license policy and package '
            + 'rules are kept and apply again when it is assigned an instance of its own; one is left without either.')
    })
    it('change 8: removed from a shared instance', () => {
        expect(removeText(ACME, instance('one', 'SHARED', [ACME, BETA]), 'INTERNAL', true))
            .toBe(NOT_SCANNED + SHARED_STAYS + LEFT_BEHIND + DELETE_AFTERWARDS)
    })

    it('change 9: an instance is set to shared', () => {
        expect(sharingText(instance('one', 'EXCLUSIVE', [ACME]), true)).toBe('More than one organization can then use one. They share its capacity, '
            + 'one license policy and one set of package rules. The administrators of every organization on one can then change its license '
            + 'policy, and change and delete all of its package rules, whichever organization wrote them, and each change applies to all of '
            + 'them. Package rules written by one of these organizations are evaluated on the packages of every organization that uses one, '
            + 'and the administrators of all of them can read the rules. The members of every organization on one can see the license policy, '
            + 'and the names of package rules on violations. The name of this instance, one, is shown to the administrators of every '
            + 'organization on it.')
    })
    it('change 10: an instance with one organization is set to exclusive', () => {
        expect(sharingText(instance('one', 'SHARED', [ACME]), true)).toBe('Only Acme can then use one. Its license policy and package rules '
            + 'stay, also rules that others wrote, and can be changed by the administrators of Acme.')
    })
    it('change 11: an instance without organizations is set to exclusive', () => {
        expect(sharingText(instance('one', 'SHARED'), true)).toBe('Only one organization can then use one. Its license policy and package rules '
            + 'are removed.' + COPY_FIRST)
    })

    it('does not advise to copy or delete on an instance that left the configuration: nobody can open it', () => {
        const gone = (sharing: 'EXCLUSIVE' | 'SHARED') => instance('one', sharing, [ACME], { configPresence: 'ABSENT', organizationCount: 0 })
        const end = (toSharing: 'EXCLUSIVE' | 'SHARED', from: InternalDtrackInstance) =>
            assignText(ACME, instance('two', toSharing), from, 'EXTERNAL', null, true).slice(EXTERNAL_ON_TWO.length)
        expect(end('SHARED', gone('EXCLUSIVE'))).toBe(OWN_TO_SHARED)
        expect(end('EXCLUSIVE', gone('SHARED'))).toBe(SHARED_TO_OWN)
        expect(end('SHARED', gone('SHARED'))).toBe(SHARED_TO_SHARED)
        expect(removeText(ACME, gone('SHARED'), 'ARCHIVED', true)).toBe('Acme is archived and is no longer assigned to one.' + SHARED_STAYS + LEFT_BEHIND)
    })

    it.each([
        ['PENDING', ' The last change to the license policy or package rules of two is not applied in its Dependency-Track yet (PENDING). Until '
            + 'it is, Acme can show license violations of an earlier policy, or violations of earlier package rules.'],
        ['FAILED', ' The last change to the license policy or package rules of two could not be applied in its Dependency-Track (FAILED); ReARM '
            + 'keeps trying. Until it is applied, Acme can show license violations of an earlier policy, or violations of earlier package rules.']
    ] as const)('what is stored for the instance reads %s', (state, end) => {
        expect(assignText(ACME, instance('two', 'EXCLUSIVE'), undefined, 'INTERNAL', state, true)).toBe(SCANNED + TO_OWN + end)
    })

    it('the state of either says that a change is not applied', () => {
        expect(pendingState(null, 'PENDING')).toBe('PENDING')
        expect(pendingState('PENDING', null)).toBe('PENDING')
        expect(pendingState(null, 'FAILED')).toBe('FAILED')
        expect(pendingState('FAILED', 'PENDING')).toBe('FAILED')
        for (const applied of ['IN_EFFECT', 'REEVALUATING', 'EVALUATION_FAILING', 'INSTANCE_NOT_READY', 'DISABLED', 'REFUSED', null] as const) {
            expect(pendingState(null, applied)).toBeNull()
        }
        expect(pendingState('IN_EFFECT', 'IN_EFFECT')).toBeNull()
    })
})

describe('what an assignment and sharing do to package exclusions', () => {
    const NOT_APPLIED = (org: string) => `Package exclusions of ${org} are not applied on a shared Dependency-Track: all its packages, private ones included, are `
        + 'then asked about at public registries by name and, if a Trivy server is configured, sent to it.'
    const LEFT = 'This Dependency-Track still holds packages and package exclusions of an organization that used it before. After this step the '
        + 'exclusions are replaced or removed, and Dependency-Track then asks public registries about the packages left there by name and, if a Trivy '
        + 'server is configured, sends them to it. To prevent this, have the instance reset first by whoever deploys ReARM (documentation: To reset an '
        + 'instance). This text no longer appears once ReARM has noticed the new instance, after about ten minutes.'
    const FINDINGS = FIRST_SCAN.split('\n\n')[0] + '\n\n'
    const holds = (name: string, sharing: 'EXCLUSIVE' | 'SHARED', of: string | null, organizations: any[] = []) =>
        instance(name, sharing, organizations, { packageExclusionsOrganization: of })
    const NOT_CHOSEN = 'Acme will be assigned to two. It is not scanned there yet: it had a connection to a Dependency-Track of its own, and scanning starts when '
        + 'an administrator of Acme presses "Use the internal Dependency-Track" on its Integrations page. Its administrators see a warning that says so.\n\n'

    it('first, shared: one sentence says what leaves, not two', () => {
        const text = assignText(ACME, holds('two', 'SHARED', null), undefined, 'INTERNAL', null, false)
        expect(text).toBe('Acme will be scanned by two: its SBOM data is uploaded there.\n\n' + FINDINGS + NOT_APPLIED('Acme') + '\n\n' + ROW_2)
        expect(text).not.toContain('The internal Dependency-Track asks public package registries')
    })

    it.each([
        ['a move to a shared instance', 'EXCLUSIVE', 'INTERNAL', MOVE, ROW_4],
        ['a move between shared ones', 'SHARED', 'INTERNAL', MOVE, ROW_6],
        ['a move with an external Dependency-Track', 'EXCLUSIVE', 'EXTERNAL', EXTERNAL_ON_TWO, ROW_4],
        ['an assignment with an external Dependency-Track', undefined, 'EXTERNAL', EXTERNAL_ON_TWO, ROW_2],
        ['an assignment before the internal one is chosen', undefined, 'NOT_CHOSEN', NOT_CHOSEN, ROW_2]
    ] as const)('%s', (_name, fromSharing, use, start, end) => {
        const from = fromSharing && holds('one', fromSharing, 'u-acme', [ACME])
        expect(assignText(ACME, holds('two', 'SHARED', null), from, use, null, false)).toBe(start + NOT_APPLIED('Acme') + '\n\n' + end)
        expect(assignText(ACME, holds('two', 'SHARED', null), from, use, null, true)).toContain(start + NOT_APPLIED('Acme') + '\n\n')
    })

    it('to an exclusive instance: the texts without it', () => {
        expect(assignText(ACME, holds('two', 'EXCLUSIVE', null), undefined, 'INTERNAL', null, false)).toBe(SCANNED_BY_TWO + ROW_1)
        expect(assignText(ACME, holds('two', 'EXCLUSIVE', null), holds('one', 'SHARED', null, [ACME]), 'INTERNAL', null, false)).toBe(MOVE + ROW_5)
        expect(assignText(ACME, holds('two', 'EXCLUSIVE', null), undefined, 'EXTERNAL', null, false)).toBe(EXTERNAL_ON_TWO + ROW_1)
    })

    it('to an instance that still holds those of another organization', () => {
        expect(assignText(ACME, holds('two', 'EXCLUSIVE', 'u-beta'), undefined, 'INTERNAL', null, false)).toBe(SCANNED_BY_TWO + LEFT + '\n\n' + ROW_1)
        expect(assignText(ACME, holds('two', 'SHARED', 'u-beta'), holds('one', 'EXCLUSIVE', 'u-acme', [ACME]), 'INTERNAL', null, false))
            .toBe(MOVE + NOT_APPLIED('Acme') + '\n\n' + LEFT + '\n\n' + ROW_4)
    })

    it('not when they are its own, nor those of an organization that is still there', () => {
        expect(assignText(ACME, holds('two', 'EXCLUSIVE', 'u-acme'), undefined, 'INTERNAL', null, false)).not.toContain(LEFT)
        expect(assignText(ACME, holds('two', 'SHARED', 'u-beta', [BETA]), undefined, 'INTERNAL', null, false)).not.toContain(LEFT)
    })

    it.each([false, true])('an instance is set to shared, package rules %s', packageRules => {
        const before = (organizations: any[]) => sharingText(instance('one', 'EXCLUSIVE', organizations), packageRules)
        const text = (of: string | null, organizations: any[]) => sharingText(holds('one', 'EXCLUSIVE', of, organizations), packageRules)
        expect(text('u-acme', [ACME])).toBe(before([ACME]) + '\n\n' + NOT_APPLIED('Acme'))
        expect(text(null, [ACME, BETA])).toBe(before([ACME]) + '\n\n' + NOT_APPLIED('Acme') + '\n\n' + NOT_APPLIED('Beta'))
        expect(text('u-beta', [ACME])).toBe(before([ACME]) + '\n\n' + NOT_APPLIED('Acme') + '\n\n' + LEFT)
        expect(text('u-beta', [])).toBe(before([]) + '\n\n' + LEFT)
        expect(text(null, [])).toBe(before([]))
    })

    it.each([false, true])('an instance is set to exclusive, package rules %s: nothing of it', packageRules => {
        expect(sharingText(holds('one', 'SHARED', 'u-beta', [ACME]), packageRules)).toBe(sharingText(instance('one', 'SHARED', [ACME]), packageRules))
    })
})

describe('the hint on instances', () => {
    const START = 'Instances are created in the deployment configuration (the Helm values or the Compose overlay), not here. One more instance is '
        + 'one more Dependency-Track API server (about 2 GB of memory and 4 cores) with its own database (4 GB or more) and its own copy of the '
        + 'vulnerability data. An instance is used by one organization, or, when you set it to shared, by several: they then share its capacity'
    it('names what is shared', () => {
        expect(instancesHint(false)).toBe(START + ' and one license policy, which the administrators of each of these organizations can change.')
        expect(instancesHint(true)).toBe(START + ', one license policy and one set of package rules, which the administrators of each of these '
            + 'organizations can change.')
    })
})
