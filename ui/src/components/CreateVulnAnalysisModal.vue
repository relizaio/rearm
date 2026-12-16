<template>
    <n-modal
        v-model:show="isVisible"
        title="Create Finding Analysis"
        preset="dialog"
        :show-icon="false"
        style="width: 70%;"
    >
        <n-alert v-if="scopeNote" type="info" :show-icon="false" style="margin-bottom: 16px;" data-testid="analysis-scope-note">{{ scopeNote }}</n-alert>
        <n-form ref="formRef" :model="formData" :rules="rules" label-placement="left" label-width="180px">
            <n-form-item label="Finding ID" path="findingId">
                <n-tag type="info" size="medium">
                    {{ formData.findingId }}
                </n-tag>
            </n-form-item>

            <n-form-item>
                <template #label>
                    <field-label label="Finding Aliases" :tip="FIELD_HELP.findingAliases" />
                </template>
                <n-dynamic-input
                    v-model:value="formData.findingAliases"
                    placeholder="Add alias"
                    :on-create="() => ''"
                >
                    <template #default="{ index }">
                        <n-input
                            v-model:value="formData.findingAliases[index]"
                            placeholder="Enter alias"
                        />
                    </template>
                </n-dynamic-input>
            </n-form-item>

            <n-form-item label="Finding Type" path="findingType">
                <n-tag type="warning" size="medium">
                    {{ findingTypeLabel(formData.findingType) }}
                </n-tag>
            </n-form-item>

            <n-form-item label="Location" path="location">
                <n-tag type="default" size="medium" style="max-width: 100%; word-break: break-all;">
                    {{ formData.location }}
                </n-tag>
            </n-form-item>

            <n-form-item label="Location Type" path="locationType">
                <n-tag type="success" size="medium">
                    {{ locationTypeLabel(formData.locationType) }}
                </n-tag>
            </n-form-item>

            <n-form-item label="Scope" path="scope">
                <n-select
                    v-model:value="formData.scope"
                    :options="scopeOptions"
                    placeholder="Select analysis scope"
                    @update:value="onScopeChange"
                />
            </n-form-item>

            <n-form-item path="state">
                <template #label>
                    <field-label label="Analysis State" :tip="FIELD_HELP.state" />
                </template>
                <n-select
                    v-model:value="formData.state"
                    :options="stateOptions"
                    placeholder="Select analysis state"
                />
            </n-form-item>

            <n-alert
                v-if="stateGuidance"
                type="info"
                :show-icon="false"
                style="margin: -8px 0 16px 180px;"
            >
                {{ stateGuidance }}
            </n-alert>

            <div
                v-if="assessmentShown && requiredLegend"
                data-testid="assessment-required-legend"
                style="margin: -8px 0 16px 180px; font-size: 12px; opacity: 0.85;"
            >
                {{ requiredLegend }}
            </div>

            <n-form-item
                v-if="showJustification"
                path="justification"
                :show-require-mark="(assessmentShown && required.justification) || undefined"
            >
                <template #label>
                    <field-label label="Justification" :tip="FIELD_HELP.justification" />
                </template>
                <n-select
                    v-model:value="formData.justification"
                    :options="justificationOptions"
                    :placeholder="justificationRequiredByCisa ? 'Select justification (required unless details provided)' : (justificationMandatory ? 'Select justification (required by org settings)' : 'Select justification (optional)')"
                    :clearable="!justificationMandatory"
                />
            </n-form-item>

            <n-form-item path="severity">
                <template #label>
                    <field-label label="Severity" :tip="FIELD_HELP.severity" />
                </template>
                <n-select
                    v-model:value="formData.severity"
                    :options="severityOptions"
                    placeholder="Select severity (optional)"
                    clearable
                />
            </n-form-item>

            <n-form-item
                v-if="showResponses"
                path="responses"
                :show-require-mark="(assessmentShown && required.responses) || undefined"
            >
                <template #label>
                    <field-label label="Responses" :tip="FIELD_HELP.responses" />
                </template>
                <n-select
                    v-model:value="formData.responses"
                    :options="responseOptions"
                    multiple
                    :placeholder="formData.state === AnalysisState.EXPLOITABLE ? 'Select one or more responses (required unless recommendation provided)' : 'Select one or more responses (optional)'"
                    clearable
                />
            </n-form-item>

            <n-form-item
                v-if="showRecommendation"
                path="recommendation"
                :show-require-mark="(assessmentShown && required.recommendation) || undefined"
            >
                <template #label>
                    <field-label label="Recommendation" :tip="FIELD_HELP.recommendation" />
                </template>
                <n-input
                    v-model:value="formData.recommendation"
                    type="textarea"
                    placeholder="Recommended remediation (required unless responses provided)"
                    :rows="2"
                />
            </n-form-item>

            <n-form-item
                v-if="showWorkaround"
                path="workaround"
                :show-require-mark="(assessmentShown && required.workaround) || undefined"
            >
                <template #label>
                    <field-label label="Workaround" :tip="FIELD_HELP.workaround" />
                </template>
                <n-input
                    v-model:value="formData.workaround"
                    type="textarea"
                    :placeholder="assessmentShown && required.workaround ? 'Workaround description' : 'Workaround description (optional)'"
                    :rows="2"
                />
            </n-form-item>

            <n-form-item path="details" :show-require-mark="(assessmentShown && required.details) || undefined">
                <template #label>
                    <field-label label="Details (Impact Statement)" :tip="FIELD_HELP.details" />
                </template>
                <n-input
                    v-model:value="formData.details"
                    type="textarea"
                    :placeholder="(formData.state === AnalysisState.NOT_AFFECTED || formData.state === AnalysisState.FALSE_POSITIVE) ? 'Impact statement (required unless justification provided)' : (assessmentShown && required.details ? 'Additional details' : 'Additional details (optional)')"
                    :rows="3"
                />
            </n-form-item>
            <template v-if="assessmentShown">
                <n-form-item
                    v-if="visibleAssessment.discoveryMethod"
                    path="discoveryMethod"
                    :show-require-mark="required.discoveryMethod"
                >
                    <template #label>
                        <field-label label="Discovery method" :tip="FIELD_HELP.discoveryMethod" />
                    </template>
                    <n-select
                        v-model:value="assessmentForm.discoveryMethod"
                        :options="DISCOVERY_METHOD_OPTIONS"
                        placeholder="Select how the finding was found"
                        clearable
                    />
                </n-form-item>

                <n-form-item v-if="visibleAssessment.riskLevel" path="riskLevel" :show-require-mark="required.riskLevel">
                    <template #label>
                        <field-label label="Risk level" :tip="FIELD_HELP.riskLevel" />
                    </template>
                    <n-select
                        v-model:value="assessmentForm.riskLevel"
                        :options="RISK_LEVEL_OPTIONS"
                        placeholder="Select risk level"
                        clearable
                    />
                </n-form-item>

                <n-form-item
                    v-if="visibleAssessment.controls"
                    path="controls"
                    :show-require-mark="required.controls"
                    :validation-status="controlsError ? 'error' : undefined"
                    :feedback="controlsError || undefined"
                >
                    <template #label>
                        <field-label label="Risk controls" :tip="FIELD_HELP.controls" />
                    </template>
                    <n-space vertical style="width: 100%;">
                        <div
                            v-for="(control, index) in assessmentForm.controls"
                            :key="index"
                            style="display: flex; gap: 8px; width: 100%;"
                        >
                            <n-select
                                v-model:value="control.type"
                                :options="controlTypeOptions(control.type)"
                                placeholder="Kind"
                                style="width: 200px; flex-shrink: 0;"
                            />
                            <n-input
                                v-model:value="control.description"
                                placeholder="One-line description"
                                :maxlength="MAX_CONTROL_DESCRIPTION_LENGTH"
                            />
                            <n-button quaternary @click="removeControl(index)">Remove</n-button>
                        </div>
                        <n-button size="small" :disabled="assessmentForm.controls.length >= MAX_CONTROLS" @click="addControl">
                            Add risk control
                        </n-button>
                    </n-space>
                </n-form-item>
                <div v-if="visibleAssessment.controls && (controlsNotInPlace || controlsLabelingOnly)" style="margin-bottom: 12px;">
                    <n-alert v-if="controlsNotInPlace" type="warning" data-testid="controls-not-in-place">
                        {{ CONTROLS_NOT_IN_PLACE_NOTE }}
                    </n-alert>
                    <n-alert v-if="controlsLabelingOnly" type="info" data-testid="labeling-only">
                        {{ LABELING_ONLY_NOTE }}
                    </n-alert>
                </div>

                <template v-if="visibleAssessment.residualRisk && conclusionAllowedAtScope(formData.scope)">
                    <n-form-item
                        path="residualRiskAcceptability"
                        :show-require-mark="required.residualRiskAcceptability"
                    >
                        <template #label>
                            <field-label label="Residual risk conclusion" :tip="FIELD_HELP.residualRisk" />
                        </template>
                        <n-select
                            v-model:value="assessmentForm.residualRiskAcceptability"
                            :options="RESIDUAL_RISK_OPTIONS"
                            placeholder="Select acceptable or not acceptable"
                            @update:value="onAcceptabilityChange"
                        />
                    </n-form-item>

                    <n-form-item path="patchDisposition" :show-require-mark="(assessmentShown && required.patchDisposition) || undefined">
                        <template #label>
                            <field-label label="Update plan" :tip="FIELD_HELP.patchDisposition" />
                        </template>
                        <div style="width: 100%;">
                            <n-select
                                v-model:value="assessmentForm.patchDisposition"
                                :options="updatePlanOptions(assessmentForm.residualRiskAcceptability)"
                                :disabled="updatePlanLocked(assessmentForm)"
                                placeholder="Select how the fix reaches devices"
                            />
                            <div v-if="updatePlanNote" data-testid="update-plan-note" style="margin-top: 4px; font-size: 12px; opacity: 0.85;">
                                {{ updatePlanNote }}
                            </div>
                        </div>
                    </n-form-item>

                    <n-form-item path="residualRiskRationale" :show-require-mark="required.residualRiskRationale">
                        <template #label>
                            <field-label label="Residual risk rationale" :tip="FIELD_HELP.residualRiskRationale" />
                        </template>
                        <n-input
                            v-model:value="assessmentForm.residualRiskRationale"
                            type="textarea"
                            placeholder="Why the residual risk is or is not acceptable"
                            :rows="3"
                            :maxlength="MAX_RESIDUAL_RISK_RATIONALE_LENGTH"
                        />
                    </n-form-item>

                    <n-form-item path="riskFileReference">
                        <template #label>
                            <field-label label="Risk file reference (optional)" :tip="FIELD_HELP.riskFileReference" />
                        </template>
                        <n-input
                            v-model:value="assessmentForm.riskFileReference"
                            placeholder="For example SRMR-014 section 4.2"
                            :maxlength="MAX_RISK_FILE_REFERENCE_LENGTH"
                        />
                    </n-form-item>
                </template>
                <div v-if="visibleAssessment.residualRisk && !conclusionAllowedAtScope(formData.scope)" data-testid="conclusion-scope-note">{{ CONCLUSION_SCOPE_NOTE }}</div>
            </template>
        </n-form>

        <n-alert
            v-if="assessmentShown && missingText"
            type="warning"
            data-testid="assessment-missing"
            :show-icon="false"
        >
            {{ missingText }}
        </n-alert>

        <template #action>
            <n-space>
                <n-button @click="handleCancel">Cancel</n-button>
                <n-button type="primary" @click="handleSubmit" :loading="submitting">
                    Create Analysis
                </n-button>
            </n-space>
        </template>
    </n-modal>
</template>

<script lang="ts">
export default {
    name: 'CreateVulnAnalysisModal'
}
</script>

<script lang="ts" setup>
import { ref, computed, watch } from 'vue'
import { useStore } from 'vuex'
import { NModal, NForm, NFormItem, NInput, NSelect, NButton, NSpace, NTag, NDynamicInput, NAlert, useNotification, FormInst, FormItemRule, FormRules } from 'naive-ui'
import gql from 'graphql-tag'
import graphqlClient from '@/utils/graphql'
import {
    ANALYSIS_STATE_OPTIONS,
    ANALYSIS_JUSTIFICATION_OPTIONS,
    ANALYSIS_RESPONSE_OPTIONS,
    AnalysisState,
    DISCOVERY_METHOD_OPTIONS,
    MAX_CONTROL_DESCRIPTION_LENGTH,
    MAX_CONTROLS,
    MAX_RESIDUAL_RISK_RATIONALE_LENGTH,
    MAX_RISK_FILE_REFERENCE_LENGTH,
    RESIDUAL_RISK_OPTIONS,
    RISK_LEVEL_OPTIONS,
    UPDATE_PLAN_LOCKED_NOTE,
    UPDATE_PLAN_NOT_NEEDED_NOTE
} from '@/constants/vulnAnalysis'
import {
    ASSESSMENT_REQUIREMENTS,
    assessmentFieldsAvailable,
    assessmentInputOf,
    emptyAssessmentForm,
    answersOf,
    applyUpdatePlanRule,
    assessmentGapsOf,
    assessmentMissingText,
    assessmentRequiredLegend,
    assessmentSaveNotice,
    CONCLUSION_SCOPE_NOTE,
    CONTROLS_NOT_IN_PLACE_NOTE,
    controlTypeOptions,
    LABELING_ONLY_NOTE,
    labelingOnly,
    requiredAssessmentFields,
    shownAssessmentForm,
    updatePlanLocked,
    updatePlanOptions,
    validateControls,
    visibleAssessmentFields,
    type AssessmentForm
} from '@/utils/assessmentFields'
import { conclusionAllowedAtScope, defaultCreateScope, withoutConclusionAt } from '@/utils/analysisScope'
import { fdaPremarketOffered } from '@/utils/fdaPremarketSwitch'
import { FIELD_HELP, STATE_GUIDANCE } from '@/constants/vulnAnalysisFieldHelp'
import FieldLabel from './FieldLabel.vue'
import { findingTypeLabel, locationTypeLabel } from '@/utils/findingAnalysisLabels'

const store = useStore()

interface Props {
    show: boolean
    findingRow: any
    orgUuid: string
    // Context for scope selection from filters
    releaseUuid?: string
    branchUuid?: string
    componentUuid?: string
    // Component details for display
    componentName?: string
    componentType?: string
    // Branch name for display
    branchName?: string
    // Release version for display
    releaseVersion?: string
    // Feature set label from organization terminology
    featureSetLabel?: string
    // If true, only ORG scope is allowed (artifact view)
    artifactViewOnly?: boolean
    // If provided, only these scopes will be available for selection
    availableScopesOnly?: string[]
    // A note above the form, when not empty: what the offered scopes mean where the dialog was opened
    scopeNote?: string
}

const props = withDefaults(defineProps<Props>(), {
    releaseUuid: '',
    branchUuid: '',
    componentUuid: '',
    componentName: '',
    componentType: '',
    branchName: '',
    releaseVersion: '',
    featureSetLabel: 'Feature Set',
    artifactViewOnly: false,
    availableScopesOnly: () => [],
    scopeNote: ''
})

const emit = defineEmits<{
    'update:show': [value: boolean]
    'created': [analysis: any]
}>()

const notification = useNotification()
const formRef = ref<FormInst | null>(null)
const submitting = ref(false)

const isVisible = computed({
    get: () => props.show,
    set: (value: boolean) => emit('update:show', value)
})

const formData = ref({
    findingId: '',
    findingAliases: [] as string[],
    findingType: 'VULNERABILITY',
    location: '',
    locationType: 'PURL',
    scope: 'ORG',
    scopeUuid: '',
    state: AnalysisState.IN_TRIAGE as string,
    justification: null as string | null,
    severity: null as string | null,
    details: '',
    responses: [] as string[],
    recommendation: '',
    workaround: ''
})

const scopeOptions = computed(() => {
    if (props.artifactViewOnly) {
        return [{ label: 'Organization', value: 'ORG' }]
    }
    
    // Build all options with dynamic labels
    // Use props first, fall back to store lookups
    const options = [{ label: 'Organization', value: 'ORG' }]
    
    // Get component info from props or store
    const storeComponent = props.componentUuid ? store.getters.componentById(props.componentUuid) : null
    const componentName = props.componentName || storeComponent?.name || ''
    const componentType = (props.componentType || storeComponent?.type) === 'PRODUCT' ? 'Product' : 'Component'
    const isProduct = (props.componentType || storeComponent?.type) === 'PRODUCT'
    
    if (props.componentUuid) {
        options.push({ label: `${componentType}${componentName ? ' ' + componentName : ''}`, value: 'COMPONENT' })
    }
    if (props.branchUuid) {
        const storeBranch = store.getters.branchById(props.branchUuid)
        const branchName = props.branchName || storeBranch?.name || ''
        const branchType = isProduct ? props.featureSetLabel : 'Branch'
        const branchLabel = branchName ? `${branchType} ${branchName}` : branchType
        options.push({ label: `${branchLabel} of ${componentType}${componentName ? ' ' + componentName : ''}`, value: 'BRANCH' })
    }
    if (props.releaseUuid) {
        const storeRelease = store.getters.releaseById(props.releaseUuid)
        const releaseVersion = props.releaseVersion || storeRelease?.version || ''
        options.push({ label: `Release${releaseVersion ? ' ' + releaseVersion : ''} of ${componentType}${componentName ? ' ' + componentName : ''}`, value: 'RELEASE' })
    }
    
    // If availableScopesOnly is provided, filter to only those scopes
    if (props.availableScopesOnly && props.availableScopesOnly.length > 0) {
        return options.filter(opt => props.availableScopesOnly!.includes(opt.value))
    }
    
    return options
})

const stateOptions = ANALYSIS_STATE_OPTIONS
const justificationOptions = ANALYSIS_JUSTIFICATION_OPTIONS
const responseOptions = ANALYSIS_RESPONSE_OPTIONS
const severityOptions = [
    { label: 'Critical', value: 'CRITICAL' },
    { label: 'High', value: 'HIGH' },
    { label: 'Medium', value: 'MEDIUM' },
    { label: 'Low', value: 'LOW' },
    { label: 'Unassigned', value: 'UNASSIGNED' }
]

// Org-level setting — only meaningful for NOT_AFFECTED (CISA VEX).
const justificationMandatoryOrg = computed(() => {
    const org = store.getters.orgById(props.orgUuid)
    return org?.settings?.justificationMandatory === true
})
const justificationMandatory = computed(() =>
    justificationMandatoryOrg.value && formData.value.state === AnalysisState.NOT_AFFECTED
)

// Active VEX compliance framework for this org. CycloneDX is always the baseline data
// model; a framework (currently NONE or CISA) layers additional validation rules.
const vexFramework = computed<'NONE' | 'CISA'>(() => {
    const org = store.getters.orgById(props.orgUuid)
    return (org?.settings?.vexComplianceFramework === 'CISA') ? 'CISA' : 'NONE'
})
const cisaEnforced = computed(() => vexFramework.value === 'CISA')

// CISA VEX: NOT_AFFECTED and FALSE_POSITIVE each require either a justification or an
// impact statement (details). Only surfaced in the UI when the org opts into the CISA framework.
const justificationRequiredByCisa = computed(() =>
    cisaEnforced.value
    && (formData.value.state === AnalysisState.NOT_AFFECTED
        || formData.value.state === AnalysisState.FALSE_POSITIVE)
    && !formData.value.details.trim()
)

const stateGuidance = computed(() =>
    cisaEnforced.value ? (STATE_GUIDANCE[formData.value.state] || '') : ''
)

// Per-state field visibility (CISA VEX).
const showJustification = computed(() =>
    formData.value.state === AnalysisState.NOT_AFFECTED
    || formData.value.state === AnalysisState.FALSE_POSITIVE)
const showResponses = computed(() =>
    formData.value.state === AnalysisState.EXPLOITABLE ||
    formData.value.state === AnalysisState.RESOLVED
)
const showRecommendation = computed(() => formData.value.state === AnalysisState.EXPLOITABLE)
const showWorkaround = computed(() => formData.value.state === AnalysisState.EXPLOITABLE)

// Typed assessment fields (Pro): shown per state; only what the user changed is sent.
const assessmentShown = computed(() => assessmentFieldsAvailable(store.getters.myuser?.installationType))
// A known exploited (KEV) finding needs Details in every state; unknown reads as false (the KEV row stays the authority)
const knownExploited = computed(() => props.findingRow?.knownExploited === true)
const visibleAssessment = computed(() => visibleAssessmentFields(formData.value.state))
const initialAssessment = ref<AssessmentForm>(emptyAssessmentForm())
const assessmentForm = ref<AssessmentForm>(emptyAssessmentForm())
// FDAW-231 3.5: regulatory wording only once the organization's FDA premarket switch reads offered; read on each
// open, neutral until it answers and whenever it cannot be read
const regulatory = ref(false)
let regulatorySeq = 0
watch(() => props.show, async (open) => {
    const mine = ++regulatorySeq
    regulatory.value = false
    if (!open || !assessmentShown.value) return
    const offered = await fdaPremarketOffered(props.orgUuid, store.getters.myuser?.installationType)
    if (mine === regulatorySeq) regulatory.value = offered
}, { immediate: true })
// FDAW-169: the fields the regulatory package gate asks for in this state (marks and a legend), and what is still
// missing (an alert, and a warning after Save); a warning, never a block on Save
const required = computed(() => requiredAssessmentFields(formData.value.state, knownExploited.value,
    ASSESSMENT_REQUIREMENTS, assessmentForm.value.residualRiskAcceptability))
const requiredLegend = computed(() => assessmentRequiredLegend(formData.value.state, knownExploited.value,
    regulatory.value))
const gaps = computed(() => assessmentGapsOf(formData.value.state, answersOf(formData.value),
    shownAssessmentForm(initialAssessment.value, assessmentForm.value, formData.value.state), knownExploited.value))
const missingText = computed(() => assessmentMissingText(gaps.value, regulatory.value))
// FDAW-223: the planned-update warning (a gap) and the labeling-only prompt (no gap), over the shown form
const controlsNotInPlace = computed(() => assessmentShown.value && gaps.value.includes('CONTROLS_NOT_IN_PLACE'))
const controlsLabelingOnly = computed(() => assessmentShown.value && labelingOnly(formData.value.state,
    shownAssessmentForm(initialAssessment.value, assessmentForm.value, formData.value.state)))
const controlsError = ref<string | null>(null)
watch(() => assessmentForm.value.controls, () => { controlsError.value = null }, { deep: true })

const addControl = () => {
    if (assessmentForm.value.controls.length < MAX_CONTROLS) {
        assessmentForm.value.controls.push({ type: null, description: '' })
    }
}
const removeControl = (index: number) => {
    assessmentForm.value.controls.splice(index, 1)
}

// FDAW-218 3.8: the update plan follows the conclusion (Not acceptable sets and locks Out-of-cycle)
const onAcceptabilityChange = (value: string | null) => {
    assessmentForm.value.residualRiskAcceptability = value
    applyUpdatePlanRule(assessmentForm.value)
}
const updatePlanNote = computed(() => {
    if (updatePlanLocked(assessmentForm.value)) return UPDATE_PLAN_LOCKED_NOTE
    if (assessmentForm.value.patchDisposition === 'NOT_NEEDED') return UPDATE_PLAN_NOT_NEEDED_NOTE
    return null
})

/** The assessment keys to merge into the input, or null when the controls are refused (shown on the form). */
const assessmentInput = (): Record<string, unknown> | null => {
    if (!assessmentShown.value) return {}
    const shown = shownAssessmentForm(initialAssessment.value, assessmentForm.value, formData.value.state)
    controlsError.value = visibleAssessment.value.controls ? validateControls(shown.controls) : null
    if (controlsError.value) return null
    return assessmentInputOf(initialAssessment.value, shown)
}

// Clear fields that are hidden for the current state so stale values aren't submitted.
watch(() => formData.value.state, () => {
    if (!showJustification.value) formData.value.justification = null
    if (!showResponses.value) formData.value.responses = []
    if (!showRecommendation.value) formData.value.recommendation = ''
    if (!showWorkaround.value) formData.value.workaround = ''
})

const rules = computed<FormRules>(() => {
    const baseRules: FormRules = {
        findingId: [{ required: true, message: 'Finding ID is required', trigger: 'blur' }],
        findingType: [{ required: true, message: 'Finding type is required', trigger: 'change' }],
        location: [{ required: true, message: 'Location is required', trigger: 'blur' }],
        locationType: [{ required: true, message: 'Location type is required', trigger: 'change' }],
        scope: [{ required: true, message: 'Scope is required', trigger: 'change' }],
        state: [{ required: true, message: 'Analysis state is required', trigger: 'change' }]
    }
    if (justificationMandatory.value) {
        baseRules.justification = [{ required: true, message: 'Justification is required', trigger: 'change' }]
    }
    // CISA VEX rules only apply when the org opts into the CISA framework.
    if (cisaEnforced.value) {
        // NOT_AFFECTED and FALSE_POSITIVE each require justification OR details (impact statement).
        baseRules.details = [
            {
                validator: (_rule: FormItemRule, value: string) => {
                    const s = formData.value.state
                    if (s !== AnalysisState.NOT_AFFECTED && s !== AnalysisState.FALSE_POSITIVE) return true
                    if (formData.value.justification) return true
                    if (value && value.trim().length > 0) return true
                    return new Error(`${s} requires either a justification or an impact statement in details`)
                },
                trigger: ['blur', 'change']
            }
        ]
        // EXPLOITABLE requires an action statement: at least one response OR a recommendation.
        baseRules.recommendation = [
            {
                validator: (_rule: FormItemRule, value: string) => {
                    if (formData.value.state !== AnalysisState.EXPLOITABLE) return true
                    if (formData.value.responses && formData.value.responses.length > 0) return true
                    if (value && value.trim().length > 0) return true
                    return new Error('EXPLOITABLE requires an action statement: at least one response or a non-empty recommendation')
                },
                trigger: ['blur', 'change']
            }
        ]
    }
    return baseRules
})

// Helper function to set default scope based on available options (FDAW-222: COMPONENT when component context
// exists, else RELEASE, else BRANCH, else ORG; a residual risk conclusion is not recorded organization-wide)
const setDefaultScope = () => {
    const offered = props.availableScopesOnly && props.availableScopesOnly.length > 0
        ? props.availableScopesOnly
        : scopeOptions.value.map(opt => opt.value)
    const scope = defaultCreateScope(offered)
    formData.value.scope = scope

    // Set the appropriate scopeUuid based on the selected scope
    switch (scope) {
    case 'RELEASE':
        formData.value.scopeUuid = props.releaseUuid
        break
    case 'BRANCH':
        formData.value.scopeUuid = props.branchUuid
        break
    case 'COMPONENT':
        formData.value.scopeUuid = props.componentUuid
        break
    case 'ORG':
    default:
        formData.value.scopeUuid = props.orgUuid
        break
    }
}

// Reset analysis-side fields when the modal is (re)opened so values from a previous
// session don't leak into a fresh analysis. Finding-side fields (id, aliases, location,
// severity) are (re)populated by the findingRow watcher below.
watch(() => props.show, (nowShown) => {
    if (!nowShown) return
    formData.value.state = AnalysisState.IN_TRIAGE
    formData.value.justification = null
    formData.value.details = ''
    formData.value.responses = []
    formData.value.recommendation = ''
    formData.value.workaround = ''
    initialAssessment.value = emptyAssessmentForm()
    assessmentForm.value = emptyAssessmentForm()
    controlsError.value = null
})

// Watch for changes in the finding row and populate form
watch(() => props.findingRow, (newRow) => {
    if (newRow) {
        formData.value.findingId = newRow.id || ''
        formData.value.findingAliases = newRow.aliases?.map((a: any) => a.aliasId) || []
        formData.value.findingType = newRow.type?.toUpperCase() || 'VULNERABILITY'
        
        // Determine location and type
        const location = newRow.purl || newRow.location || ''
        formData.value.location = location
        // Check if location is actually a PURL (starts with 'pkg:')
        formData.value.locationType = location.startsWith('pkg:') ? 'PURL' : 'CODE_POINT'
        
        // Set severity from vulnerability data if available
        formData.value.severity = (!newRow.severity || newRow.severity === '-') ? 'UNASSIGNED' : newRow.severity
        
        setDefaultScope()
    }
}, { immediate: true })

// Watch for changes in availableScopesOnly to update default scope
watch(() => props.availableScopesOnly, () => {
    setDefaultScope()
}, { immediate: true })

const onScopeChange = (value: string) => {
    // Update scopeUuid based on selected scope
    switch (value) {
    case 'RELEASE':
        formData.value.scopeUuid = props.releaseUuid
        break
    case 'BRANCH':
        formData.value.scopeUuid = props.branchUuid
        break
    case 'COMPONENT':
        formData.value.scopeUuid = props.componentUuid
        break
    case 'ORG':
    default:
        formData.value.scopeUuid = props.orgUuid
        break
    }
}

const handleCancel = () => {
    isVisible.value = false
}

const handleSubmit = async () => {
    if (!formRef.value) return
    await formRef.value.validate()
    
    try {
        submitting.value = true
        
        const input: any = {
            org: props.orgUuid,
            location: formData.value.location,
            locationType: formData.value.locationType,
            findingId: formData.value.findingId,
            findingAliases: formData.value.findingAliases.length > 0 ? formData.value.findingAliases : null,
            findingType: formData.value.findingType,
            scope: formData.value.scope,
            scopeUuid: formData.value.scopeUuid,
            state: formData.value.state,
            details: formData.value.details || null
        }

        if (formData.value.justification) {
            input.justification = formData.value.justification
        }
        
        if (formData.value.severity) {
            input.severity = formData.value.severity === '-' ? 'UNASSIGNED' : formData.value.severity
        }
        
        if (formData.value.responses && formData.value.responses.length > 0) {
            input.responses = formData.value.responses
        }
        if (formData.value.recommendation && formData.value.recommendation.trim()) {
            input.recommendation = formData.value.recommendation.trim()
        }
        if (formData.value.workaround && formData.value.workaround.trim()) {
            input.workaround = formData.value.workaround.trim()
        }

        const assessment = assessmentInput()
        if (!assessment) return
        Object.assign(input, withoutConclusionAt(formData.value.scope, assessment))
        
        const response = await graphqlClient.mutate({
            mutation: gql`
                mutation createVulnAnalysis($analysis: CreateVulnAnalysisInput!) {
                    createVulnAnalysis(analysis: $analysis) {
                        uuid
                        org
                        location
                        locationType
                        findingId
                        findingAliases
                        findingType
                        scope
                        scopeUuid
                        analysisState
                        analysisJustification
                        severity
                        responses
                        recommendation
                        workaround
                    }
                }
            `,
            variables: { analysis: input }
        })
        
        // FDAW-169: no save is silent about what a regulatory package would still miss
        const notice = assessmentShown.value ? assessmentSaveNotice(gaps.value, regulatory.value) : null
        if (notice) {
            notification.warning({ title: 'Analysis saved', content: notice, duration: 8000 })
        } else {
            notification.success({
                content: 'Vulnerability analysis created successfully',
                duration: 3000
            })
        }
        
        emit('created', response.data.createVulnAnalysis)
        isVisible.value = false
    } catch (error: any) {
        console.error('Error creating finding analysis:', error)
        const errorMsg = error.graphQLErrors?.[0]?.message || error.message || 'Unknown error'
        notification.error({
            content: 'Failed to create finding analysis',
            meta: errorMsg,
            duration: 5000
        })
    } finally {
        submitting.value = false
    }
}
</script>
