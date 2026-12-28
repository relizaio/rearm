import { describe, it, expect } from 'vitest'
import { readFileSync } from 'fs'
import { fileURLToPath } from 'url'

/**
 * FDAW-16 3.8: the draft card's readiness verbs reach the release page through the Regulatory panel, and each
 * opens the place that fixes it. No vue-tsc runs on <script setup>, so the seam is pinned on the source, comment-aware,
 * as releaseViewBulkWiring.spec.ts does for the bulk sweep.
 */
const source = readFileSync(fileURLToPath(new URL('./ReleaseView.vue', import.meta.url)), 'utf8')
const code = source
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .replace(/<!--[\s\S]*?-->/g, '')
    .split('\n')
    .map(l => l.replace(/(^|[^:])\/\/.*$/, '$1'))
    .join('\n')

function functionBody (name: string): string {
    const start = code.search(new RegExp(`\\n(async )?function ${name} \\(`))
    if (start < 0) throw new Error(`no function ${name} in ReleaseView.vue`)
    const rest = code.slice(start + 1)
    const next = rest.search(/\n(async )?function /)
    return next < 0 ? rest : rest.slice(0, next)
}

function panelTag (): string {
    const start = code.indexOf('<ReleaseSubmissionsPanel')
    if (start < 0) throw new Error('no ReleaseSubmissionsPanel in ReleaseView.vue')
    return code.slice(start, code.indexOf('/>', start))
}

describe('the readiness verbs are wired into ReleaseView (FDAW-16 3.8)', () => {
    it('the panel gets the organization-write fact and hands its fix to onReadinessFix', () => {
        expect(panelTag()).toMatch(/:can-write-org="canWriteOrg"/)
        expect(panelTag()).toMatch(/@fix="onReadinessFix"/)
    })

    it('each verb opens its place: the bulk dialog on its half, or the vendored table', () => {
        const body = functionBody('onReadinessFix')
        expect(body).toMatch(/verb === 'ADD_SUPPLIERS'\) openBulkAttest\('supplier'\)/)
        // FDAW-536 (reverses FDAW-22 3.6 item 3b): every support row opens the dialog on its Support half; the rule
        // names the Gaps tab of the dialog's link
        expect(body).toMatch(/verb === 'ASSESS_SUPPORT'\) \{\s*const landing = supportFixLanding\(rule\)\s*openBulkAttest\('support'\)\s*bulkGapsFact\.value = landing === 'DIALOG' \? null : landing/)
        // the verb no longer leaves the Regulatory tab
        expect(body).not.toContain("sbomViewMode.value = 'gaps'")
        expect(body).toMatch(/verb === 'JUSTIFY_HASHES'\) openBulkAttest\('hashes', releaseSbom\)/)
        expect(body).toMatch(/verb === 'DESCRIBE_VENDORED'\) \{\s*vendoredExpanded\.value = \['unidentified'\]\s*await goToSbomComponents\(\)/)
        expect(body).not.toContain('EDIT_COVER_SUMMARY')
    })

    it('FDAW-22: ASSESS_SUPPORT stays an organization-wide verb, and the Gaps view is a view mode', () => {
        const drafts = readFileSync(fileURLToPath(new URL('../utils/submissionDrafts.ts', import.meta.url)), 'utf8')
        expect(drafts).toMatch(/export const ORG_WIDE_VERBS = \[[^\]]*'ASSESS_SUPPORT'/)
        expect(code).toMatch(/<n-radio-button value="list" label="List" \/>\s*<n-radio-button value="tree" label="Tree" \/>\s*<n-radio-button value="gaps" label="Gaps" \/>/)
    })

    it('FDAW-173 T-16: the Open links without a verb of their own open the SBOM components or the settings pane', () => {
        const body = functionBody('onReadinessFix')
        expect(body).toMatch(/verb === 'SOURCE_SBOM_COMPONENTS'\) await goToSbomComponents\(\)/)
        expect(body).toMatch(/verb === 'SOURCE_DEVICE_DATES' \|\| verb === 'SOURCE_PACKAGE_SETTINGS'\) \{/)
        expect(body).toMatch(/router\.push\(componentSettingsRoute\(org, component, updatedRelease\.value\?\.componentDetails\?\.type,\s*verb === 'SOURCE_DEVICE_DATES' \? 'device' : 'regulatory'\)\)/)
        expect(body).toMatch(/const component = updatedRelease\.value\?\.componentDetails\?\.uuid/)
        expect(body).not.toContain('SOURCE_RELEASE_ARTIFACTS')
        expect(code).toMatch(/import \{ componentSettingsRoute \} from '@\/utils\/componentPageTab'/)
    })

    it('Assess findings opens every finding of the release, suppressed shown and KEV-only off (FDAW-17 3.3)', () => {
        const body = functionBody('onReadinessFix')
        expect(body).toMatch(/verb === 'ASSESS_FINDINGS' && updatedRelease\.value\?\.uuid\) \{\s*await viewDetailedVulnerabilitiesForRelease\(updatedRelease\.value\.uuid, '', '', \{ kevOnly: false, showSuppressed: true,\s*findingKeys: keys, findingKeysTruncated: truncated \}\)/)
        // FDAW-169 3.5: the row's item keys and their truncation come with the verb
        expect(body).toMatch(/^async function onReadinessFix \(verb: string, keys: string\[\] = \[\], truncated = false, rule = '', releaseSbom: string \| null = null\)/)
        const opener = code.slice(code.indexOf('async function viewDetailedVulnerabilitiesForRelease('),
            code.indexOf('async function viewDetailedVulnerabilities('))
        expect(opener).toContain('currentShowSuppressed.value = !!opening.showSuppressed')
        // the artifact opener resets it, so the next plain open hides suppressed findings again
        const artifactOpener = code.slice(code.indexOf('async function viewDetailedVulnerabilities('))
        expect(artifactOpener.slice(0, artifactOpener.indexOf('\n}'))).toContain('currentShowSuppressed.value = false')
        expect(code).toMatch(/<vulnerability-modal[\s\S]*?:initial-show-suppressed="currentShowSuppressed"[\s\S]*?\/>/)
    })

    it('FDAW-169 T-11: both openers set the finding keys on every call, and the modal gets them', () => {
        const opener = code.slice(code.indexOf('async function viewDetailedVulnerabilitiesForRelease('),
            code.indexOf('async function viewDetailedVulnerabilities('))
        expect(opener).toContain('currentFindingKeys.value = opening.findingKeys || []')
        expect(opener).toContain('currentFindingKeysTruncated.value = !!opening.findingKeysTruncated')
        expect(opener).toMatch(/findingKeys\?: string\[\],\s*findingKeysTruncated\?: boolean/)
        const artifactOpener = code.slice(code.indexOf('async function viewDetailedVulnerabilities('))
        const artifactBody = artifactOpener.slice(0, artifactOpener.indexOf('\n}'))
        expect(artifactBody).toContain('currentFindingKeys.value = []')
        expect(artifactBody).toContain('currentFindingKeysTruncated.value = false')
        expect(code).toMatch(/const currentFindingKeys: Ref<string\[\]> = ref\(\[\]\)/)
        expect(code).toMatch(/const currentFindingKeysTruncated: Ref<boolean> = ref\(false\)/)
        const modal = code.slice(code.indexOf('<vulnerability-modal'), code.indexOf('/>', code.indexOf('<vulnerability-modal')))
        expect(modal).toContain(':initial-finding-keys="currentFindingKeys"')
        expect(modal).toContain(':initial-finding-keys-truncated="currentFindingKeysTruncated"')
    })

    it('Confirm for this release opens the dialog for the release; a confirmation reads the draft again (FDAW-165 3.9)', () => {
        const body = functionBody('onReadinessFix')
        expect(body).toMatch(/verb === 'CONFIRM_ORG_ASSESSMENTS' && updatedRelease\.value\?\.uuid\) \{\s*showConfirmOrgAssessments\.value = true/)
        const tag = code.slice(code.indexOf('<ConfirmOrgAssessmentsModal'), code.indexOf('/>', code.indexOf('<ConfirmOrgAssessmentsModal')))
        expect(tag).toMatch(/v-model:show="showConfirmOrgAssessments"/)
        expect(tag).toMatch(/:release-uuid="updatedRelease\.uuid"/)
        expect(tag).toMatch(/:component-name="updatedRelease\?\.componentDetails\?\.name"/)
        expect(tag).toMatch(/:release-version="updatedRelease\?\.version"/)
        expect(tag).toMatch(/@confirmed="onOrgAssessmentsConfirmed"/)
        expect(panelTag()).toMatch(/ref="submissionsPanel"/)
        expect(functionBody('onOrgAssessmentsConfirmed')).toContain('await submissionsPanel.value?.read?.()')
    })

    it('the panel gets the Finding Analysis Write fact, not organization write (FDAW-17 3.10)', () => {
        expect(panelTag()).toMatch(/:can-write-finding-analysis="canWriteFindingAnalysisHere"/)
        expect(code).toMatch(/const canWriteFindingAnalysisHere[^=]*= computed\(\(\): boolean =>\s*canWriteFindingAnalysis\(/)
    })

    it('openBulkAttest opens on the half it is given, the support half by default', () => {
        const body = functionBody('openBulkAttest')
        expect(body).toMatch(/^function openBulkAttest \(half: 'support' \| 'hashes' \| 'supplier' = 'support', preferredHead: string \| null = null\)/)
        expect(body).toContain('bulkTab.value = half')
        expect(body).toContain('bulkHashesHead.value = preferredHead')
        expect(body).not.toContain("bulkTab.value = 'support'")
    })

    it('the Missing hashes panel gets the head the draft builds (FDAW-394)', () => {
        const at = code.indexOf('<missing-hashes-panel')
        expect(code.slice(at, code.indexOf('/>', at))).toContain(':preferred-head="bulkHashesHead"')
        expect(code).toMatch(/const bulkHashesHead: Ref<string \| null> = ref\(null\)/)
    })

    it('a click calls openBulkAttest with no argument, so the event never becomes the half', () => {
        expect(code).not.toMatch(/@click="openBulkAttest"/)
        expect((code.match(/@click="openBulkAttest\(\)"/g) || []).length).toBe(2)
    })

    it('the vendored collapse is controlled, so the verb can open it', () => {
        expect(code).toMatch(/<n-collapse v-if="vendoredLoaded \|\| vendoredError"[^>]*v-model:expanded-names="vendoredExpanded"/)
        expect(code).toMatch(/<n-collapse-item :title="vendoredPanelTitle\(vendoredRows\)" name="unidentified">/)
    })
})

describe('FDAW-536: the bulk dialog\'s Support half leads to the per-component Gaps view', () => {
    it('openGapsFromBulk closes the dialog and opens the Gaps view at the row\'s tab', () => {
        const body = functionBody('openGapsFromBulk')
        const steps = [
            'bulkModalOpen.value = false',
            "sbomGapsFact.value = bulkGapsFact.value ?? 'SUPPORT_DATA'",
            "sbomViewMode.value = 'gaps'",
            'await goToSbomComponents()',
        ]
        let at = -1
        for (const step of steps) {
            const next = body.indexOf(step, at + 1)
            expect(next, step).toBeGreaterThan(at)
            at = next
        }
    })

    it('openBulkAttest clears the link\'s tab before it opens the dialog, so every other opener starts clean', () => {
        const body = functionBody('openBulkAttest')
        const reset = body.indexOf('bulkGapsFact.value = null')
        expect(reset).toBeGreaterThan(-1)
        expect(reset).toBeLessThan(body.indexOf('bulkModalOpen.value = true'))
    })

    it('the link sits in the Support half after the no-bulk-undo alert, disabled while a walk or sweep runs', () => {
        const halfStart = code.indexOf("<div v-if=\"bulkStage === 'compose' && bulkTab === 'support'\">")
        expect(halfStart).toBeGreaterThan(-1)
        const half = code.slice(halfStart, code.indexOf('<n-form ', halfStart))
        const alertAt = half.indexOf('There is no bulk undo')
        const linkAt = half.indexOf('data-testid="bulk-support-gaps-link"')
        expect(alertAt).toBeGreaterThan(-1)
        expect(linkAt).toBeGreaterThan(alertAt)
        const link = half.slice(linkAt, half.indexOf('</div>', linkAt))
        expect(link).toContain('@click="openGapsFromBulk"')
        expect(link).toContain(':disabled="bulk.collecting.value || bulk.submitting.value"')
        expect(link).toContain('open the Gaps view')
        expect(link).not.toContain('v-html')
        expect(link).not.toContain('{{')
    })
})
