// What the pages say about each thing that can be wrong with the scanning of an internal Dependency-Track: in full to a
// global administrator, one sentence without any detail to the administrators of an organization.
import { describe, expect, it } from 'vitest'
import { orgScanAlerts, scanAlertText, type InternalDtrackScanProfileAlert, type InternalDtrackScanProfileAlertKind } from './internalDtrack'

const KINDS: InternalDtrackScanProfileAlertKind[] = ['SETTINGS_INVALID', 'GITHUB_TOKEN_MISSING', 'TRIVY_TOKEN_REFUSED', 'TRIVY_UNREACHABLE',
    'TRIVY_UNEXPECTED_RESPONSE', 'PASS_FAILING', 'DOWNLOAD_FAILED', 'DOWNLOAD_LATE', 'NEWER_VERSION']
const EMPTY = { problem: null, step: null, error: null, httpStatus: null, source: null, extension: null, configKey: null,
    timeBudgetUsedUp: null, tokenSent: null }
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
    const FROM = (source: string) => `The last download of vulnerability data${source} failed. Dependency-Track tries again daily. Until a `
        + `download succeeds, vulnerability data${source} is missing or out of date.`
    const PASS = (details: string) => `The scanning configuration cannot be applied or checked${details}. Details are in the backend log.`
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
            + 'known findings are kept meanwhile.'],
        ['NEWER_VERSION', {}, 'The instance was configured by a newer ReARM version; this version does not check it.'],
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
    const DOWNLOAD = 'Vulnerability data is missing or out of date; findings can be incomplete.' + CONTACT

    it.each([
        ['SETTINGS_INVALID', 'A part of the scanning configuration of your Dependency-Track instance is not in effect; some findings may be missing.' + CONTACT],
        ['GITHUB_TOKEN_MISSING', 'GitHub advisories are read in part only.' + CONTACT],
        ['TRIVY_TOKEN_REFUSED', TRIVY],
        ['TRIVY_UNREACHABLE', TRIVY],
        ['TRIVY_UNEXPECTED_RESPONSE', TRIVY],
        ['PASS_FAILING', 'ReARM cannot check or apply the scanning configuration of your Dependency-Track instance at the moment.' + CONTACT],
        ['DOWNLOAD_FAILED', DOWNLOAD],
        ['DOWNLOAD_LATE', DOWNLOAD]
    ] as [InternalDtrackScanProfileAlertKind, string][])('%s', (kind, expected) => {
        expect(orgScanAlerts([kind])).toEqual([{ kind, text: expected }])
    })

    it('NEWER_VERSION and a kind this build does not know: nothing', () => {
        expect(orgScanAlerts(['NEWER_VERSION', 'A_LATER_KIND' as InternalDtrackScanProfileAlertKind])).toEqual([])
    })

    it('the same sentence once, under the first kind that has it', () => {
        expect(orgScanAlerts(KINDS).map(a => a.kind)).toEqual(['SETTINGS_INVALID', 'GITHUB_TOKEN_MISSING', 'TRIVY_TOKEN_REFUSED', 'PASS_FAILING', 'DOWNLOAD_FAILED'])
    })
})
