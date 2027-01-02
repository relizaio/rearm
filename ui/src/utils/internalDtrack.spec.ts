// What the pages say about each thing that can be wrong with the scanning of an internal Dependency-Track: in full to a
// global administrator, one sentence without any detail to the administrators of an organization. And what they say before
// an organization goes to the internal Dependency-Track or deletes the connection to its own.
import { describe, expect, it } from 'vitest'
import { deleteDtrackText, notScannedText, orgScanAlerts, scanAlertText, useInternalText, type InternalDtrackScanProfileAlert, type InternalDtrackScanProfileAlertKind } from './internalDtrack'
import { formatTime } from './licensePolicy'
import type { PackageExclusions } from './packageExclusions'

const KINDS: InternalDtrackScanProfileAlertKind[] = ['SETTINGS_INVALID', 'GITHUB_TOKEN_MISSING', 'TRIVY_TOKEN_REFUSED', 'TRIVY_UNREACHABLE',
    'TRIVY_UNEXPECTED_RESPONSE', 'PASS_FAILING', 'DOWNLOAD_FAILED', 'DOWNLOAD_LATE', 'IDENTIFY_LATE', 'NEWER_VERSION']
const EMPTY = { since: null, problem: null, step: null, error: null, httpStatus: null, source: null, extension: null, configKey: null,
    timeBudgetUsedUp: null, tokenSent: null }
const WAITS = ' If this instance has not loaded all its data yet, packages scanned for the first time stay on Scan pending until it has.'
const text = (kind: string, more: Partial<InternalDtrackScanProfileAlert> = {}) =>
    scanAlertText({ ...EMPTY, kind: kind as InternalDtrackScanProfileAlertKind, ...more })

describe('the alert for a global administrator', () => {
    const KEEPS = 'The instance keeps the Trivy configuration it had (none, if it had none); an instance set up or rebuilt meanwhile has no Trivy.'
    const NOT_CHECKED = 'ReARM does not check meanwhile whether that Trivy server answers; findings from Trivy may be missing for '
        + 'components analyzed meanwhile.'
    const NOT_IN_EFFECT = 'A deployment setting of the internal Dependency-Track is not in effect'
    const CORRECT = 'Correct it and restart the backend.'
    const IF_THERE = 'If it is there now, restart the backend.'

    it.each([
        ['TRIVY_SECRET_UNREADABLE', 'the Secret named for Trivy was not there, or had no URL, when the backend started', IF_THERE],
        ['TRIVY_TOKEN_WITHOUT_URL', 'a Trivy token is configured without a Trivy URL', CORRECT],
        ['TRIVY_URL_INVALID', 'the Trivy URL is not an http or https URL with a host and without a user name, a query or a fragment', CORRECT],
        ['TRIVY_TOKEN_INVALID', 'the Trivy token is too long, or has a space or a character that is not printable ASCII', CORRECT]
    ])('SETTINGS_INVALID, %s: says what the instance keeps and that nobody checks it', (problem, words, toDo) => {
        expect(text('SETTINGS_INVALID', { problem })).toBe(`${NOT_IN_EFFECT}: ${words}. ${toDo} ${KEEPS} ${NOT_CHECKED}`)
    })

    it.each([
        ['GITHUB_SECRET_UNREADABLE', 'the Secret named for the GitHub token was not there, or had no token, when the backend started', IF_THERE],
        ['GITHUB_TOKEN_INVALID', 'the GitHub token is too long, or has a space or a character that is not printable ASCII', CORRECT],
        ['A_LATER_PROBLEM', 'A_LATER_PROBLEM', CORRECT]
    ])('SETTINGS_INVALID, %s: nothing about Trivy', (problem, words, toDo) => {
        expect(text('SETTINGS_INVALID', { problem })).toBe(`${NOT_IN_EFFECT}: ${words}. ${toDo}`)
    })

    const REFUSED_WITHOUT_TOKEN = 'The Trivy server refuses the request, and no token arrived from the deployment configuration: analyses run '
        + 'without Trivy. Check the Secret and its token key, then restart the backend.'
    const FROM = (source: string) => `The last download of vulnerability data${source} failed. Until the first complete download ReARM tries again `
        + `every hour; after that Dependency-Track tries again daily. Until a download succeeds, vulnerability data${source} is missing or out of date.${WAITS}`
    const NOT_MARKED = (since: string) => `Dependency-Track has not marked its stored packages by the package exclusions${since}. Of the packages `
        + 'uploaded earlier, newly listed ones are still sent to Trivy, and ones taken off the list are still not checked by Trivy. ReARM keeps '
        + 'trying. Details are in the backend log.'
    const PASS = (details: string) => `The scanning configuration cannot be applied or checked${details}. Details are in the backend log.${WAITS}`
    it.each([
        ['SETTINGS_INVALID', {}, `${NOT_IN_EFFECT}. ${CORRECT}`],
        ['GITHUB_TOKEN_MISSING', {}, 'No GitHub token is configured: GitHub advisories are read through OSV only, which misses some.'],
        ['TRIVY_TOKEN_REFUSED', { tokenSent: true }, 'The Trivy server refuses the configured token: analyses run without Trivy until the '
            + 'server accepts it. If the token is wrong, correct it and restart the backend.'],
        ['TRIVY_TOKEN_REFUSED', { tokenSent: false }, REFUSED_WITHOUT_TOKEN],
        ['TRIVY_TOKEN_REFUSED', {}, REFUSED_WITHOUT_TOKEN],
        ['TRIVY_UNREACHABLE', {}, 'The backend cannot reach the configured Trivy server.'],
        ['TRIVY_UNEXPECTED_RESPONSE', { httpStatus: 200 }, 'The configured Trivy URL does not answer like a Trivy server (HTTP 200).'],
        ['TRIVY_UNEXPECTED_RESPONSE', {}, 'The configured Trivy URL does not answer like a Trivy server.'],
        ['DOWNLOAD_FAILED', { source: 'nvd' }, FROM(' from NVD')],
        ['DOWNLOAD_FAILED', { source: 'osv' }, FROM(' from OSV')],
        ['DOWNLOAD_FAILED', { source: 'github' }, FROM(' from GitHub') + ' Check the GitHub token.'],
        ['DOWNLOAD_FAILED', { source: 'later' }, FROM(' from later')],
        ['DOWNLOAD_FAILED', {}, FROM('')],
        ['DOWNLOAD_LATE', {}, 'Vulnerability data is not complete two hours after the configuration was applied. Findings can be incomplete; '
            + 'known findings are kept meanwhile. Packages scanned for the first time stay on Scan pending until it is complete. Check that '
            + 'the instance can reach the sources; the upgrade note says what else helps.'],
        ['NEWER_VERSION', {}, 'The instance was configured by a newer ReARM version; this version does not check it. Until that version runs '
            + 'again, uploads of organizations whose package exclusions are not on the instance wait, and their SBOM checks are refused.'],
        ['IDENTIFY_LATE', { since: '2026-12-01T10:00:00Z' }, NOT_MARKED(`, waiting since ${formatTime('2026-12-01T10:00:00Z')}`)],
        ['IDENTIFY_LATE', {}, NOT_MARKED('')],
        ['PASS_FAILING', { step: 'PATTERN_READ' }, PASS(': reading the package exclusions on the instance')],
        ['PASS_FAILING', { step: 'PATTERN_WRITE' }, PASS(': writing the package exclusions to the instance')],
        ['PASS_FAILING', { step: 'IDENTIFY_READ' }, PASS(': reading whether the stored packages are marked by the package exclusions')],
        ['PASS_FAILING', { step: 'IDENTIFY_START' }, PASS(': having the stored packages marked by the package exclusions')],
        ['A_LATER_KIND', {}, 'A_LATER_KIND']
    ])('%s, %o', (kind, more, expected) => expect(text(kind, more)).toBe(expected))

    it.each([
        [{}, ''],
        [{ step: 'CONFIG_WRITE', error: 'UNEXPECTED_RESPONSE', httpStatus: 400, extension: 'vuln-analyzer/trivy' },
            ': writing the configuration of an extension, unexpected answer from the instance, HTTP 400, extension vuln-analyzer/trivy'],
        [{ step: 'CONFIG_SCHEMA', error: 'UNEXPECTED_RESPONSE', extension: 'vuln-data-source/osv', configKey: 'ecosystems' },
            ': reading what an extension can be configured with, unexpected answer from the instance, extension vuln-data-source/osv, '
            + 'configuration key ecosystems'],
        [{ step: 'SECRET', error: 'UNREACHABLE' }, ': storing a token in Dependency-Track, no answer from the instance'],
        [{ step: 'EXTENSION_LIST', error: 'UNSUPPORTED_VERSION' }, ': reading the list of extensions, the version of the instance is not supported'],
        [{ step: 'A_LATER_STEP', error: 'A_LATER_ERROR' }, ': A_LATER_STEP, A_LATER_ERROR'],
        // the instance may have answered every request: the time is the reason, whatever the error says
        [{ step: 'MIRROR_READ', error: 'UNREACHABLE', timeBudgetUsedUp: true },
            ': reading the state of a vulnerability data download, the instance answered too slowly'],
        [{ step: 'MIRROR_START', error: 'UNREACHABLE', timeBudgetUsedUp: false }, ': starting a vulnerability data download, no answer from the instance']
    ])('PASS_FAILING, %o', (more, details) => expect(text('PASS_FAILING', more)).toBe(PASS(details)))

    it.each(['CONFIG_READ', 'SECRET_REMOVAL'])('PASS_FAILING has words for the step %s', (step) => {
        expect(text('PASS_FAILING', { step })).toMatch(/^The scanning configuration cannot be applied or checked: [a-z][a-z ]+\. Details/)
    })

    it.each(KINDS)('%s: a field that is not there leaves no trace', (kind) => {
        expect(text(kind)).not.toMatch(/null|undefined|NaN|: \.|, ,|\(\)| {2}/)
    })
})

describe('the alert for the administrators of an organization', () => {
    const CONTACT = ' Contact the administrator of this ReARM installation.'
    const TRIVY = 'The Trivy server does not pass ReARM\'s check; findings from Trivy may be missing.' + CONTACT
    const DOWNLOAD = 'Vulnerability data is missing or out of date; findings can be incomplete.' + WAITS + CONTACT

    it.each([
        ['SETTINGS_INVALID', 'A part of the scanning configuration of your Dependency-Track instance is not in effect; some findings may be missing.' + CONTACT],
        ['GITHUB_TOKEN_MISSING', 'GitHub advisories are read in part only.' + CONTACT],
        ['TRIVY_TOKEN_REFUSED', TRIVY],
        ['TRIVY_UNREACHABLE', TRIVY],
        ['TRIVY_UNEXPECTED_RESPONSE', TRIVY],
        ['PASS_FAILING', 'ReARM cannot check or apply the scanning configuration of your Dependency-Track instance at the moment.' + WAITS + CONTACT],
        ['DOWNLOAD_FAILED', DOWNLOAD],
        ['DOWNLOAD_LATE', DOWNLOAD]
    ] as [InternalDtrackScanProfileAlertKind, string][])('%s', (kind, expected) => {
        expect(orgScanAlerts([kind])).toEqual([{ kind, text: expected }])
    })

    it('IDENTIFY_LATE: what is and is not sent meanwhile, after an entry was added and after one was removed', () => {
        expect(orgScanAlerts(['IDENTIFY_LATE'])).toEqual([{ kind: 'IDENTIFY_LATE', text: 'Marking the packages uploaded earlier by your package exclusions does '
            + 'not succeed: newly listed ones are still sent to Trivy, and ones taken off the list are still not checked by Trivy. Contact the '
            + 'administrator of this ReARM installation.' }])
    })

    it('NEWER_VERSION and a kind this build does not know: nothing', () => {
        expect(orgScanAlerts(['NEWER_VERSION', 'A_LATER_KIND' as InternalDtrackScanProfileAlertKind])).toEqual([])
    })

    it('the same sentence once, under the first kind that has it', () => {
        expect(orgScanAlerts(KINDS).map(a => a.kind)).toEqual(['SETTINGS_INVALID', 'GITHUB_TOKEN_MISSING', 'TRIVY_TOKEN_REFUSED', 'PASS_FAILING', 'DOWNLOAD_FAILED', 'IDENTIFY_LATE'])
    })
})

const PRESSES = '"Use the internal Dependency-Track"'
const ADDRESS = 'Note the address first, and keep the API key: ReARM does not show it again, and you need both to go back.'

describe('before an organization uses the internal Dependency-Track', () => {
    const CHECK = { canUseInternal: true, targetHasData: true, licenseList: 'IN_EFFECT' as const }
    const USES = 'This organization will use the internal Dependency-Track.'
    const REMOVED = ` The connection to your own Dependency-Track is removed in the same step: ReARM forgets its address and key. ${ADDRESS} `
        + 'Its projects and ReARM\'s API key stay in your Dependency-Track until you delete them there.'
    const SCANNING = 'ReARM uploads all its packages there and then shows what that one finds. Findings will differ. Until a package has been scanned '
        + 'there, its releases show the earlier findings, and new releases can wait for their scan; on an installation with several organizations, '
        + 'scans of the others wait until this organization\'s packages are uploaded.'
    const RULES = 'For every release whose findings change, shipped and old ones included, the release\'s rules are evaluated again: a rule can reject a '
        + 'release, lock it, start a build, publish or send an email, and most of these are not taken back. Every vulnerability that is new to this '
        + 'organization sends one notification to each subscription that matches. This can be many at once, also for findings you had suppressed in your '
        + 'Dependency-Track: ReARM never saw those suppressions and lists the findings again.'
    const policies = (more: string) => 'The policies of your Dependency-Track do not move. License violations will come from the license list of the '
        + `internal Dependency-Track${more}; other policies no longer report. Assessments made under a distribution's id no longer apply, and `
        + 'assessments made under a CVE id can close findings that are open today.'
    const BACK = 'To go back, enter the address and key of your Dependency-Track again while it still runs: its findings return, and what rules did and '
        + 'what was sent stays.'
    const NO_DATA = 'The internal Dependency-Track has not loaded its vulnerability data yet. You can switch now. Until the data is loaded, packages '
        + 'ReARM already knows keep the vulnerabilities they have today, no new vulnerability is found for them, and a release with a package that was '
        + 'never scanned waits. If the data does not load, this stays so; a global administrator sees the cause under System Settings.'
    const NO_LIST = 'No license list is in effect on the internal Dependency-Track. After the move no license violation is reported, also for packages '
        + 'you add later. Save and enforce a list first.'
    const NOT_IN_EFFECT = 'A license list is saved on the internal Dependency-Track and is not in effect yet. Wait until it is.'
    const REGISTRIES = 'The internal Dependency-Track asks public package registries about your packages by name and, if a Trivy server is configured, '
        + 'sends it the package list. Patterns for private packages set in your own Dependency-Track are not carried over.'

    it('with an integration: what is removed and what stays behind', () => {
        expect(useInternalText(true, CHECK, false).split('\n\n')).toEqual([USES + REMOVED, SCANNING, RULES, policies(''), BACK, REGISTRIES])
    })
    it('without one: nothing about a connection that is removed', () => {
        expect(useInternalText(false, CHECK, false).split('\n\n')).toEqual([USES, SCANNING, RULES, policies(''), BACK, REGISTRIES])
    })
    it('the package exclusions stand directly after what leaves the installation', () => {
        const shared: PackageExclusions = { exclusions: [], revision: 'r', dependencyTrackState: 'SHARED', dependencyTrackAppliedAt: null, packageCount: 4, coveredCount: 0 }
        expect(useInternalText(true, { ...CHECK, targetHasData: false, licenseList: 'NO_LIST' }, true, shared).split('\n\n').at(-1)).toBe(REGISTRIES
            + ' This organization is on a shared internal Dependency-Track: package exclusions are not applied there, so this holds for all its packages.')
        expect(useInternalText(false, CHECK, false, { ...shared, dependencyTrackState: 'APPLIED' }).split('\n\n').at(-1)).toBe(REGISTRIES
            + ' This organization has no entries by namespace or name under Package exclusions. Enter the namespaces and names of your private packages there before you switch.')
    })
    it('an edition with package rules names those of the instance, one without them says nothing', () => {
        expect(useInternalText(false, CHECK, true).split('\n\n')[3]).toBe(policies(', and its package rules apply'))
        expect(useInternalText(false, CHECK, false)).not.toContain('package rules')
    })
    it.each([
        ['no data yet', { targetHasData: false }, [NO_DATA]],
        ['no list', { licenseList: 'NO_LIST' }, [NO_LIST]],
        ['a list that is not enforced', { licenseList: 'INACTIVE' }, [NO_LIST]],
        ['a list that is not applied', { licenseList: 'NOT_IN_EFFECT' }, [NOT_IN_EFFECT]],
        ['no data and no list', { targetHasData: false, licenseList: 'NO_LIST' }, [NO_DATA, NO_LIST]],
        ['nothing known of either', { targetHasData: null, licenseList: null }, []]
    ])('%s', (_name, more, lines) => {
        expect(useInternalText(true, { ...CHECK, ...more } as any, false).split('\n\n').slice(5)).toEqual([...lines, REGISTRIES])
    })
    it.each(['NO_LIST', 'INACTIVE'] as const)('%s, with package rules: a rule can still report license violations', licenseList => {
        expect(useInternalText(true, { ...CHECK, licenseList }, true).split('\n\n')[5]).toBe('No license list is in effect on the internal Dependency-Track. '
            + 'After the move license violations are reported only by package rules with the violation type License, also for packages you add later. '
            + 'Save and enforce a list first.')
    })
})

describe('before the external integration is deleted', () => {
    const EXTERNAL = { mode: 'EXTERNAL', state: 'READY', internalState: 'READY', version: 'V4', dtrackRelease: null } as const
    const CAN = { canUseInternal: true, targetHasData: true, licenseList: null }
    const CANNOT = { canUseInternal: false, targetHasData: null, licenseList: null }
    const STAYS = 'Findings stored so far stay and are no longer updated. Release rules, approvals and exported vulnerability reports go on using them, '
        + 'and new vulnerabilities are not found.'
    const STOPS = ['Deleting this integration stops scanning for this organization.', STAYS + ' Projects on the external Dependency-Track are not removed.', ADDRESS]
    const INSTEAD = `To scan on the internal Dependency-Track of this installation instead, cancel and use ${PRESSES}.`
    const NONE_ASSIGNED = 'Deleting this integration stops scanning. This ReARM installation runs its own Dependency-Track, and none is assigned to this organization. '
    const AFTER = `the organization is scanned there only after ${PRESSES} is pressed on this page.`

    it.each([
        ['an instance is assigned', EXTERNAL, 'ASSIGNED', CAN, [...STOPS, INSTEAD]],
        ['there is no internal instance', { ...EXTERNAL, internalState: null }, 'NO_INTERNAL_INSTANCE', CANNOT, STOPS],
        ['none is assigned', EXTERNAL, 'UNASSIGNED', CANNOT, [`${NONE_ASSIGNED}If one is assigned to it later, ${AFTER}`, STAYS, ADDRESS]],
        ['the first assignment is on its way', EXTERNAL, 'AUTOMATIC_PENDING', CANNOT,
            [`${NONE_ASSIGNED}This installation may assign its own Dependency-Track to this organization by itself; ${AFTER}`, STAYS, ADDRESS]],
        ['the check could not be read', EXTERNAL, 'ASSIGNED', undefined, STOPS],
        ['the status could not be read', undefined, 'ASSIGNED', CAN, STOPS],
        ['nothing could be read', undefined, undefined, undefined, STOPS]
    ] as const)('%s', (_name, status, assignment, check, paragraphs) => {
        expect(deleteDtrackText(status, assignment, check).split('\n\n')).toEqual(paragraphs)
    })

    // there the delete is still what takes the organization to the internal instance
    it.each([
        ['READY', EXTERNAL, 'ASSIGNED', /^Deleting this integration does not stop scanning\. .* its SBOM data will be uploaded there\./],
        ['NOT_READY', { ...EXTERNAL, internalState: 'NOT_READY' }, 'ASSIGNED', /^Deleting this integration stops scanning for now\./],
        ['no internal instance', { ...EXTERNAL, internalState: null }, undefined, /^This will remove the integration configuration\.$/],
        ['none assigned', EXTERNAL, 'UNASSIGNED', /none is assigned to this organization\.$/],
        ['a status that could not be read', undefined, undefined, /^This will remove the integration configuration\. ReARM could not check/]
    ] as const)('a backend without the check keeps its texts: %s', (_name, status, assignment, text) => {
        expect(deleteDtrackText(status, assignment, 'UNSUPPORTED')).toMatch(text)
    })
})

describe('the banner of an organization that is not scanned', () => {
    const NOT_SCANNED = 'This organization is not scanned for vulnerabilities and license violations. '
    const OWN = 'This ReARM installation runs its own Dependency-Track, and none is assigned to this organization. A global administrator can assign one in System Settings'
    const CONNECT = 'rganization administrator can connect an external Dependency-Track on the Integrations page.'
    const SINCE = '2026-12-01T10:00:00Z'
    it.each([
        ['none assigned', { assignment: 'UNASSIGNED', mode: 'NONE', internalNotUsedSince: null }, `${NOT_SCANNED}${OWN}; an o${CONNECT}`],
        ['none assigned, on a backend without the field', { assignment: 'UNASSIGNED', mode: 'NONE' }, `${NOT_SCANNED}${OWN}; an o${CONNECT}`],
        ['none assigned, and a connection deleted before', { assignment: 'UNASSIGNED', mode: 'NONE', internalNotUsedSince: SINCE },
            `${NOT_SCANNED}${OWN}. After that, an organization administrator presses ${PRESSES} on the Integrations page to start scanning. An o${CONNECT}`],
        ['assigned and not used', { assignment: 'ASSIGNED', mode: 'NONE', internalNotUsedSince: SINCE }, NOT_SCANNED + 'An internal Dependency-Track is '
            + 'assigned to it and it does not use it. An organization administrator can switch to it, or connect an external Dependency-Track, on the Integrations page.'],
        ['assigned, on a backend without the field', { assignment: 'ASSIGNED', mode: 'NONE' }, null],
        ['in use', { assignment: 'ASSIGNED', mode: 'INTERNAL', internalNotUsedSince: null }, null],
        ['an external one', { assignment: 'UNASSIGNED', mode: 'EXTERNAL', internalNotUsedSince: null }, null],
        ['the first assignment is on its way', { assignment: 'AUTOMATIC_PENDING', mode: 'NONE', internalNotUsedSince: SINCE }, null],
        ['no internal instance', { assignment: 'NO_INTERNAL_INSTANCE', mode: 'NONE', internalNotUsedSince: SINCE }, null],
        ['nothing known', undefined, null]
    ])('%s', (_name, served, text) => expect(notScannedText(served as any)).toBe(text))
})
