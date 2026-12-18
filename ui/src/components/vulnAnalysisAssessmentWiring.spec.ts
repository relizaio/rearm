import { describe, it, expect } from 'vitest'
import { readFileSync } from 'fs'
import { fileURLToPath } from 'url'
import { withoutComments } from '@/utils/specText'
import { FDA_SUMMARY_ONLY, FIELD_HELP } from '@/constants/vulnAnalysisFieldHelp'

/**
 * FDAW-17c (FDAW-73 row 17): wiring guard for the typed assessment fields of the triage
 * dialogs and for the shared selection and permission check of the two finding analysis views.
 * Scope is imports and bindings only: the behaviour runs in assessmentFields.spec.ts,
 * assessmentInput.schema.spec.ts and vulnAnalysisQueries.spec.ts. What only a scan can check:
 * the helpers are imported and used (no vue-tsc, so a missing import is a runtime
 * ReferenceError), the fields are gated on the edition, and the inline permission check is gone.
 */
function source (file: string): string {
    return withoutComments(readFileSync(fileURLToPath(new URL(file, import.meta.url)), 'utf8'))
}

const importBlockOf = (code: string) => (code.match(/^import\s[^;]*?\sfrom\s+'[^']+'/gms) || []).join('\n')
const withoutImports = (code: string) => code.replace(/^import\s[^;]*?\sfrom\s+'[^']+'/gms, '')

function expectImportedAndUsed (code: string, name: string) {
    expect(importBlockOf(code), `${name} imported`).toMatch(new RegExp(`\\b${name}\\b`))
    expect(withoutImports(code), `${name} used`).toMatch(new RegExp(`\\b${name}\\b`))
}

describe.each(['./CreateVulnAnalysisModal.vue', './UpdateVulnAnalysisModal.vue'])('%s assessment fields', (file) => {
    const code = source(file)

    it.each([
        'assessmentInputOf', 'visibleAssessmentFields', 'validateControls', 'shownAssessmentForm',
        'assessmentFieldsAvailable', 'DISCOVERY_METHOD_OPTIONS', 'RISK_LEVEL_OPTIONS', 'controlTypeOptions', 'MAX_CONTROLS'
    ])('imports %s, which it uses', (name) => {
        expectImportedAndUsed(code, name)
    })

    it('binds each option list to its select', () => {
        expect(code).toMatch(/v-model:value="assessmentForm\.discoveryMethod"\s+:options="DISCOVERY_METHOD_OPTIONS"/)
        expect(code).toMatch(/v-model:value="assessmentForm\.riskLevel"\s+:options="RISK_LEVEL_OPTIONS"/)
        // FDAW-218 3.8: a row offers PLANNED_UPDATE only when it already holds it
        expect(code).toMatch(/v-model:value="control\.type"\s+:options="controlTypeOptions\(control\.type\)"/)
        expect(code).not.toContain('RISK_CONTROL_TYPE_OPTIONS')
    })

    it('gates the three controls on the edition not being OSS, then each on the state', () => {
        expect(code).toMatch(/const assessmentShown = computed\(\(\) => assessmentFieldsAvailable\(store\.getters\.myuser\?\.installationType\)\)/)
        const block = code.match(/<template v-if="assessmentShown">([\s\S]*?)\n {12}<\/template>/)?.[1] || ''
        expect(block).toContain('v-if="visibleAssessment.discoveryMethod"')
        expect(block).toContain('v-if="visibleAssessment.riskLevel"')
        expect(block).toContain('v-if="visibleAssessment.controls"')
        expect(code).toMatch(/const visibleAssessment = computed\(\(\) => visibleAssessmentFields\(formData\.value\.state\)\)/)
    })

    it('labels the fields as the documentation names them', () => {
        expect(code).toContain('label="Discovery method"')
        expect(code).toContain('label="Risk level"')
        expect(code).toContain('label="Risk controls"')
    })

    it('disables adding a control at the maximum', () => {
        expect(code).toMatch(/:disabled="assessmentForm\.controls\.length >= MAX_CONTROLS"/)
    })

    it('merges only the changed assessment keys into the input, and stops on refused controls', () => {
        // FDAW-220: the Update dialog also passes the confirm-carried-conclusion box
        expect(code).toMatch(/return assessmentInputOf\(initialAssessment\.value, shown(, reconfirmConclusion\.value)?\)/)
        // FDAW-222: no conclusion key is sent at ORG or RESOURCE_GROUP scope
        expect(code).toMatch(/const assessment = assessmentInput\(\)\s+if \(!assessment\) return\s+Object\.assign\(input, withoutConclusionAt\((formData\.value\.scope|props\.analysisRecord\?\.scope), assessment\)\)/)
        expect(code).toMatch(/if \(!assessmentShown\.value\) return \{\}/)
    })
})

describe.each(['./CreateVulnAnalysisModal.vue', './UpdateVulnAnalysisModal.vue'])('%s residual risk conclusion (FDAW-162 T-15)', (file) => {
    const code = source(file)
    const assessmentBlock = code.match(/<template v-if="assessmentShown">([\s\S]*?)\n {12}<\/template>/)?.[1] || ''
    const residualBlock = assessmentBlock.match(/<template v-if="visibleAssessment\.residualRisk(?: && conclusionAllowedAtScope\(formData\.scope\))?">([\s\S]*?)\n {16}<\/template>/)?.[1] || ''

    it.each(['assessmentGapsOf', 'assessmentMissingText', 'assessmentSaveNotice', 'requiredAssessmentFields',
        'assessmentRequiredLegend', 'RESIDUAL_RISK_OPTIONS', 'MAX_RESIDUAL_RISK_RATIONALE_LENGTH',
        'MAX_RISK_FILE_REFERENCE_LENGTH', 'withoutConclusionAt', 'conclusionAllowedAtScope'])('imports %s, which it uses', (name) => {
        expectImportedAndUsed(code, name)
    })

    it('the three items sit under visibleAssessment.residualRisk inside assessmentShown, after the risk controls', () => {
        expect(residualBlock).toContain('path="residualRiskAcceptability"')
        expect(residualBlock).toContain('path="residualRiskRationale"')
        expect(residualBlock).toContain('path="riskFileReference"')
        expect(assessmentBlock.indexOf('path="controls"')).toBeLessThan(assessmentBlock.indexOf('visibleAssessment.residualRisk'))
    })

    it('binds the options, the two maximum lengths and the three tips', () => {
        expect(residualBlock).toMatch(/v-model:value="assessmentForm\.residualRiskAcceptability"\s+:options="RESIDUAL_RISK_OPTIONS"/)
        expect(residualBlock).toMatch(/v-model:value="assessmentForm\.residualRiskRationale"\s+type="textarea"[\s\S]*?:maxlength="MAX_RESIDUAL_RISK_RATIONALE_LENGTH"/)
        expect(residualBlock).toMatch(/v-model:value="assessmentForm\.riskFileReference"[\s\S]*?:maxlength="MAX_RISK_FILE_REFERENCE_LENGTH"/)
        expect(residualBlock).toContain(':tip="FIELD_HELP.residualRisk"')
        expect(residualBlock).toContain(':tip="FIELD_HELP.residualRiskRationale"')
        expect(residualBlock).toContain(':tip="FIELD_HELP.riskFileReference"')
        expect(residualBlock).toContain('label="Residual risk conclusion"')
        expect(residualBlock).toContain('label="Residual risk rationale"')
        expect(residualBlock).toContain('label="Risk file reference (optional)"')
    })

    it('FDAW-218 T-13: the Update plan item sits right after the conclusion and before the rationale, bound and locked', () => {
        expectImportedAndUsed(code, 'updatePlanOptions')
        expectImportedAndUsed(code, 'updatePlanLocked')
        expectImportedAndUsed(code, 'applyUpdatePlanRule')
        expectImportedAndUsed(code, 'UPDATE_PLAN_LOCKED_NOTE')
        expectImportedAndUsed(code, 'UPDATE_PLAN_NOT_NEEDED_NOTE')
        const conclusion = residualBlock.indexOf('path="residualRiskAcceptability"')
        const plan = residualBlock.indexOf('path="patchDisposition"')
        expect(conclusion).toBeGreaterThanOrEqual(0)
        expect(plan).toBeGreaterThan(conclusion)
        expect(plan).toBeLessThan(residualBlock.indexOf('path="residualRiskRationale"'))
        expect(residualBlock).toContain('label="Update plan" :tip="FIELD_HELP.patchDisposition"')
        expect(residualBlock).toMatch(/v-model:value="assessmentForm\.patchDisposition"\s+:options="updatePlanOptions\(assessmentForm\.residualRiskAcceptability\)"\s+:disabled="(?:conclusionLocked \|\| )?updatePlanLocked\(assessmentForm\)"/)
        expect(residualBlock).toMatch(/:options="RESIDUAL_RISK_OPTIONS"[\s\S]*?@update:value="onAcceptabilityChange"/)
        expect(code).toMatch(/applyUpdatePlanRule\(assessmentForm\.value\)/)
        expect(residualBlock).not.toContain('v-html')
    })

    it('FDAW-222 T-12: the residual block is hidden at ORG in Create and locked in Update, with the scope note as text', () => {
        expect(residualBlock.length).toBeGreaterThan(0)
        if (file.includes('Create')) {
            expect(code).toContain('<template v-if="visibleAssessment.residualRisk && conclusionAllowedAtScope(formData.scope)">')
            expect(code).not.toContain('conclusionLocked')
            expectImportedAndUsed(code, 'defaultCreateScope')
        } else {
            expect(code).toContain('<template v-if="visibleAssessment.residualRisk">')
            expect(code).toContain(':disabled="conclusionLocked || updatePlanLocked(assessmentForm)"')
            expect(code).toMatch(/const conclusionLocked = computed\(\(\) => !conclusionAllowedAtScope\(props\.analysisRecord\?\.scope\)\)/)
            expectImportedAndUsed(code, 'ORG_CONCLUSION_KEPT_NOTE')
        }
        expectImportedAndUsed(code, 'CONCLUSION_SCOPE_NOTE')
        expect(code).toContain('data-testid="conclusion-scope-note"')
        const note = code.match(/<div v-if="[^"]*" data-testid="conclusion-scope-note">[\s\S]*?<\/div>/)?.[0] || ''
        expect(note.length).toBeGreaterThan(0)
        expect(note).not.toContain('v-html')
        expect(residualBlock).not.toContain('v-html')
    })

    it('FDAW-169 T-13: the marks, the legend and the missing list come from the gate mirror; no per-item warning', () => {
        // FDAW-223 T-13: the conclusion shown in the dialog decides the rows that need one (Update plan with Acceptable)
        expect(code).toMatch(/const required = computed\(\(\) => requiredAssessmentFields\(formData\.value\.state, knownExploited\.value,\s+ASSESSMENT_REQUIREMENTS, assessmentForm\.value\.residualRiskAcceptability\)\)/)
        expect(code).toMatch(/const gaps = computed\(\(\) => assessmentGapsOf\(formData\.value\.state, answersOf\(formData\.value\),\s+shownAssessmentForm\(initialAssessment\.value, assessmentForm\.value, formData\.value\.state\), knownExploited\.value\)\)/)
        expect(residualBlock).toMatch(/path="residualRiskAcceptability"\s+:show-require-mark="required\.residualRiskAcceptability"\s*>/)
        expect(residualBlock).not.toContain(':validation-status')
        expect(residualBlock).not.toContain(':feedback')
        expect(code).toContain('data-testid="assessment-missing"')
        expect(code).toContain('data-testid="assessment-required-legend"')
    })

    it('FDAW-169 T-13: the Save handler never returns on the gaps, and says them only after the mutation', () => {
        const submit = code.match(/const handleSubmit = async \(\) => \{[\s\S]*?\n\}/)?.[0] || ''
        expect(submit.length).toBeGreaterThan(0)
        expect(submit).not.toMatch(/if\s*\([^)]*gaps[^)]*\)\s*\{?\s*return/)
        const mutate = submit.indexOf('graphqlClient.mutate(') >= 0 ? submit.indexOf('graphqlClient.mutate(') : submit.indexOf('graphqlClient.mutate<')
        expect(mutate).toBeGreaterThan(0)
        expect(submit.indexOf('assessmentSaveNotice(')).toBeGreaterThan(mutate)
        expect(code).not.toContain('residualRiskWarning')
        expect(code).not.toContain('residualRiskMissing')
    })
})

describe.each(['./CreateVulnAnalysisModal.vue', './UpdateVulnAnalysisModal.vue'])('%s table-driven marks and wording (FDAW-231 T-9)', (file) => {
    const code = source(file)
    const OLD_KEY = /required\.response\b/

    it('the old-key check itself catches the old binding and passes the new ones', () => {
        expect(OLD_KEY.test('required.response) || undefined')).toBe(true)
        expect(OLD_KEY.test('required.response ? ')).toBe(true)
        expect(OLD_KEY.test('required.responses) || undefined')).toBe(false)
    })

    it('binds the three response keys and the update plan mark; no old key', () => {
        expect(code).toMatch(/path="responses"\s+:show-require-mark="\(assessmentShown && required\.responses\) \|\| undefined"/)
        expect(code).toMatch(/path="recommendation"\s+:show-require-mark="\(assessmentShown && required\.recommendation\) \|\| undefined"/)
        expect(code).toMatch(/path="workaround"\s+:show-require-mark="\(assessmentShown && required\.workaround\) \|\| undefined"/)
        // FDAW-223 T-13: the update plan mark in the other items' form
        expect(code).toContain('<n-form-item path="patchDisposition" :show-require-mark="(assessmentShown && required.patchDisposition) || undefined">')
        expect(code).toContain(":placeholder=\"assessmentShown && required.workaround ? 'Workaround description'")
        expect(code).not.toMatch(OLD_KEY)
    })

    it('reads the switch on open and passes regulatory.value to the three texts', () => {
        expectImportedAndUsed(code, 'fdaPremarketOffered')
        expect(code).toMatch(/assessmentRequiredLegend\(formData\.value\.state, knownExploited\.value,\s+regulatory\.value\)/)
        expect(code).toMatch(/assessmentMissingText\(gaps\.value, regulatory\.value\)/)
        expect(code).toMatch(/assessmentSaveNotice\(gaps\.value, regulatory\.value\)/)
        expect(code).toMatch(/watch\(\(\) => props\.show, async \(open\) => \{[\s\S]*?fdaPremarketOffered\([\s\S]*?\}, \{ immediate: true \}\)/)
        expect(code).not.toContain('v-html')
    })
})

describe.each(['./CreateVulnAnalysisModal.vue', './UpdateVulnAnalysisModal.vue'])('%s planned-update and labeling notes (FDAW-223 T-13)', (file) => {
    const code = source(file)

    it.each(['CONTROLS_NOT_IN_PLACE_NOTE', 'LABELING_ONLY_NOTE', 'labelingOnly', 'ASSESSMENT_REQUIREMENTS'])('imports %s, which it uses', (name) => {
        expectImportedAndUsed(code, name)
    })

    it('the warning follows the gap and the prompt the shown form, after the Risk controls item, as text', () => {
        expect(code).toMatch(/const controlsNotInPlace = computed\(\(\) => assessmentShown\.value && gaps\.value\.includes\('CONTROLS_NOT_IN_PLACE'\)\)/)
        expect(code).toMatch(/const controlsLabelingOnly = computed\(\(\) => assessmentShown\.value && labelingOnly\(formData\.value\.state,\s+shownAssessmentForm\(initialAssessment\.value, assessmentForm\.value, formData\.value\.state\)\)\)/)
        const controlsItem = code.indexOf('path="controls"')
        const block = code.match(/<div v-if="visibleAssessment\.controls && \(controlsNotInPlace \|\| controlsLabelingOnly\)"[\s\S]*?\n {16}<\/div>/)?.[0] || ''
        expect(block.length).toBeGreaterThan(0)
        expect(code.indexOf(block)).toBeGreaterThan(controlsItem)
        expect(block).toContain('<n-alert v-if="controlsNotInPlace" type="warning" data-testid="controls-not-in-place">')
        expect(block).toContain('{{ CONTROLS_NOT_IN_PLACE_NOTE }}')
        expect(block).toContain('<n-alert v-if="controlsLabelingOnly" type="info" data-testid="labeling-only">')
        expect(block).toContain('{{ LABELING_ONLY_NOTE }}')
        expect(code).not.toContain('v-html')
    })
})

describe('the residual risk help texts say where the fields go (FDAW-162 F-3)', () => {
    it('the shared sentence, and the three entries that end with it', () => {
        expect(FDA_SUMMARY_ONLY).toBe('Printed in the vulnerability assessment summary of a regulatory package (fda/); not included in the VDR or VEX.')
        expect(FIELD_HELP.residualRisk.endsWith(' ' + FDA_SUMMARY_ONLY)).toBe(true)
        expect(FIELD_HELP.residualRiskRationale.endsWith(' ' + FDA_SUMMARY_ONLY)).toBe(true)
        // FDAW-218: the update plan follows the same rule; the decided help texts lead
        expect(FIELD_HELP.patchDisposition.startsWith('How the fix reaches devices in the field. FD&C Act 524B(b)(2): ')).toBe(true)
        expect(FIELD_HELP.patchDisposition.endsWith(' ' + FDA_SUMMARY_ONLY)).toBe(true)
        expect(FIELD_HELP.residualRisk.startsWith('Your risk management decision for this device with its controls in place: ')).toBe(true)
        expect(FIELD_HELP.controls).toContain('A planned update is no longer offered as a kind')
        expect(FIELD_HELP.riskFileReference.endsWith(' ' + FDA_SUMMARY_ONLY + ' Do not enter internal links or credentials.')).toBe(true)
    })
})

describe('UpdateVulnAnalysisModal fills the fields from the record', () => {
    const code = source('./UpdateVulnAnalysisModal.vue')

    it('initial and form both come from the record', () => {
        expectImportedAndUsed(code, 'assessmentFormOf')
        expect(code).toMatch(/initialAssessment\.value = assessmentFormOf\(newRecord\)/)
        expect(code).toMatch(/assessmentForm\.value = assessmentFormOf\(newRecord\)/)
    })
})

describe('CreateVulnAnalysisModal starts each open with empty fields', () => {
    const code = source('./CreateVulnAnalysisModal.vue')

    it('resets initial and form on open', () => {
        const onOpen = code.match(/watch\(\(\) => props\.show, \(nowShown\) => \{[\s\S]*?\n\}\)/)?.[0] || ''
        expect(onOpen).toMatch(/initialAssessment\.value = emptyAssessmentForm\(\)/)
        expect(onOpen).toMatch(/assessmentForm\.value = emptyAssessmentForm\(\)/)
    })
})

describe.each(['./VulnerabilityAnalysis.vue', './ViewVulnAnalysisModal.vue'])('%s reads and permission', (file) => {
    const code = source(file)

    it.each(['vulnAnalysisFieldsFragment', 'canWriteFindingAnalysis', 'assessmentFieldsAvailable'])('imports %s, which it uses', (name) => {
        expectImportedAndUsed(code, name)
    })

    it('selects the Pro fields only on an edition that has them', () => {
        expect(code).toMatch(/vulnAnalysisFieldsFragment\(assessmentFieldsAvailable\(myuser\.value\?\.installationType\)\)/)
    })

    it('no longer holds the inline FINDING_ANALYSIS_WRITE test', () => {
        expect(code).not.toContain("functions.includes('FINDING_ANALYSIS_WRITE')")
        expect(code).not.toContain('FINDING_ANALYSIS_WRITE')
    })
})

describe.each(['./VulnerabilityAnalysis.vue', './ViewVulnAnalysisModal.vue'])('%s history tooltip (FDAW-219 T-11)', (file) => {
    it('lists the typed fields and the withdrawal of each history entry', () => {
        const code = source(file)
        expectImportedAndUsed(code, 'assessmentSummaryLines')
        expect(code).toMatch(/tooltipLines\.push\(\.\.\.assessmentSummaryLines\(history\)\)/)
    })
})
