<template>
    <n-modal
        v-model:show="isVisible"
        :title="modalTitle"
        preset="dialog"
        :show-icon="false"
        style="width: 60%;"
    >
        <n-form ref="formRef" :model="formData" :rules="rules" label-placement="left" label-width="180px">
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

            <n-form-item path="state">
                <template #label>
                    <field-label label="Current State" :tip="FIELD_HELP.state" />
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

            <div v-if="awarenessShown" style="margin: -8px 0 16px 180px;" data-testid="awareness-block">
                <div style="display: flex; align-items: center; gap: 8px; flex-wrap: wrap;">
                    <span data-testid="awareness-line">{{ awarenessText(awareness) }}</span>
                    <n-tag size="small" :bordered="false" data-testid="awareness-source">{{ awarenessSourceLabel }}</n-tag>
                    <n-button
                        v-if="canWrite"
                        size="tiny"
                        secondary
                        data-testid="awareness-edit"
                        @click="openAwarenessEdit"
                    >
                        {{ AWARENESS_EDIT_TITLE }}
                    </n-button>
                </div>
                <div v-if="awarenessLater" data-testid="awareness-later" style="font-size: 12px; opacity: 0.85;">
                    {{ awarenessLater }}
                </div>
                <div v-if="awarenessReasonShown" data-testid="awareness-reason" style="font-size: 12px; opacity: 0.85;">
                    Reason: {{ awareness?.reason }}
                </div>
            </div>

            <!-- FDAW-252 round 2 (T-3): the tag is capped at the form column and its text wraps inside it (an n-tag is
                 nowrap at a fixed height), so a long correction/CAPA reference suffix never leaves the dialog -->
            <div v-if="uncontrolledBadge" style="margin: -8px 0 16px 180px; min-width: 0; max-width: 100%;" data-testid="uncontrolled-badge-dialog-line">
                <n-tooltip trigger="hover">
                    <template #trigger>
                        <n-tag
                            size="small"
                            :type="uncontrolledTone"
                            style="max-width: 100%; height: auto; white-space: normal; line-height: 16px; padding-top: 2px; padding-bottom: 2px;"
                            data-testid="uncontrolled-badge"
                        ><span style="white-space: normal; overflow-wrap: anywhere;">{{ uncontrolledBadge }}</span></n-tag>
                    </template>
                    {{ uncontrolledHelp }}
                </n-tooltip>
            </div>

            <div v-if="correctionShown" style="margin: -8px 0 16px 180px;" data-testid="correction-reference-block">
                <div style="display: flex; align-items: center; gap: 8px; flex-wrap: wrap;">
                    <span data-testid="correction-reference">{{ CORRECTION_REFERENCE_LABEL }}: {{ correctionLine }}</span>
                    <n-button
                        v-if="canWrite"
                        size="tiny"
                        secondary
                        data-testid="correction-reference-edit"
                        @click="openCorrectionEdit"
                    >
                        {{ correctionStored ? 'Change' : 'Set' }} {{ CORRECTION_REFERENCE_LABEL }}
                    </n-button>
                </div>
            </div>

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
                    :placeholder="justificationPlaceholder"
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

                <template v-if="visibleAssessment.residualRisk">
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
                            :disabled="conclusionLocked"
                            @update:value="onAcceptabilityChange"
                        />
                    </n-form-item>
                    <n-form-item v-if="awarenessNotAcceptable" :show-label="false">
                        <div style="margin-left: 180px;" data-testid="awareness-not-acceptable">{{ awarenessNotAcceptable }}</div>
                    </n-form-item>

                    <n-form-item path="patchDisposition" :show-require-mark="(assessmentShown && required.patchDisposition) || undefined">
                        <template #label>
                            <field-label label="Update plan" :tip="FIELD_HELP.patchDisposition" />
                        </template>
                        <div style="width: 100%;">
                            <n-select
                                v-model:value="assessmentForm.patchDisposition"
                                :options="updatePlanOptions(assessmentForm.residualRiskAcceptability)"
                                :disabled="conclusionLocked || updatePlanLocked(assessmentForm)"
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
                            :disabled="conclusionLocked"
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
                            :disabled="conclusionLocked"
                        />
                    </n-form-item>

                    <div v-if="conclusionLocked" data-testid="conclusion-scope-note">
                        {{ hasConclusion(initialAssessment) ? ORG_CONCLUSION_KEPT_NOTE : CONCLUSION_SCOPE_NOTE }}
                    </div>
                    <n-form-item v-if="conclusionStamp" :show-label="false">
                        <div style="margin-left: 180px;" data-testid="conclusion-stamp">{{ conclusionStamp }}</div>
                    </n-form-item>
                    <n-form-item v-if="carried" :show-label="false">
                        <div style="margin-left: 180px;">
                            <n-alert
                                type="warning"
                                :show-icon="false"
                                data-testid="conclusion-carried"
                            >
                                {{ carriedText }}
                            </n-alert>
                            <n-checkbox
                                v-if="!conclusionLocked"
                                v-model:checked="reconfirmConclusion"
                                data-testid="confirm-carried-conclusion"
                                style="margin-top: 8px;"
                            >
                                Confirm this residual risk conclusion now
                            </n-checkbox>
                        </div>
                    </n-form-item>

                    <n-form-item v-if="withdrawShown" :show-label="false">
                        <div style="margin-left: 180px;">
                            <n-button
                                size="small"
                                secondary
                                data-testid="withdraw-conclusion"
                                @click="openWithdraw"
                            >
                                Withdraw conclusion
                            </n-button>
                        </div>
                    </n-form-item>
                </template>
            </template>
        </n-form>

        <n-modal
            v-model:show="withdrawVisible"
            preset="dialog"
            :show-icon="false"
            :title="WITHDRAW_TITLE"
            style="width: 40%;"
            data-testid="withdraw-conclusion-dialog"
        >
            <p data-testid="withdraw-conclusion-text">{{ WITHDRAW_TEXT }}</p>
            <n-form-item label="Reason" label-placement="top" :show-feedback="false">
                <n-input
                    v-model:value="withdrawReason"
                    type="textarea"
                    data-testid="withdraw-conclusion-reason"
                    placeholder="Why the conclusion no longer stands"
                    :rows="3"
                    :maxlength="MAX_WITHDRAWAL_REASON_LENGTH"
                    show-count
                />
            </n-form-item>
            <template #action>
                <n-space>
                    <n-button data-testid="withdraw-conclusion-cancel" @click="withdrawVisible = false">Cancel</n-button>
                    <n-button
                        type="warning"
                        data-testid="withdraw-conclusion-confirm"
                        :disabled="!withdrawReason.trim()"
                        :loading="withdrawing"
                        @click="confirmWithdraw"
                    >
                        Withdraw conclusion
                    </n-button>
                </n-space>
            </template>
        </n-modal>

        <n-modal
            v-model:show="awarenessEditVisible"
            preset="dialog"
            :show-icon="false"
            :title="AWARENESS_EDIT_TITLE"
            style="width: 40%;"
            data-testid="awareness-edit-dialog"
        >
            <p data-testid="awareness-edit-text">{{ AWARENESS_EDIT_TEXT }}</p>
            <n-form-item label="Awareness date" label-placement="top" :show-feedback="false">
                <n-date-picker
                    v-model:formatted-value="awarenessEditDate"
                    type="date"
                    value-format="yyyy-MM-dd"
                    :is-date-disabled="(ts: number) => awarenessDateDisabled(ts, Date.now())"
                    data-testid="awareness-edit-date"
                />
            </n-form-item>
            <div v-if="awarenessHint" data-testid="awareness-advisory" style="margin: 8px 0;">
                <div data-testid="awareness-advisory-text">{{ awarenessHint.text }}</div>
                <div v-if="awarenessHint.disclosed" data-testid="awareness-advisory-disclosed">{{ awarenessHint.disclosed }}</div>
                <n-button size="tiny" secondary data-testid="awareness-use-advisory" @click="useAdvisoryDate">Use this date</n-button>
            </div>
            <n-form-item label="Reason" label-placement="top" :show-feedback="false">
                <n-input
                    v-model:value="awarenessEditReason"
                    data-testid="awareness-edit-reason"
                    placeholder="Why the date is changed"
                    :maxlength="MAX_AWARENESS_REASON_LENGTH"
                    show-count
                />
            </n-form-item>
            <template #action>
                <div style="display: flex; gap: 8px;">
                    <n-button data-testid="awareness-edit-cancel" @click="awarenessEditVisible = false">Cancel</n-button>
                    <n-button
                        type="primary"
                        data-testid="awareness-edit-confirm"
                        :disabled="!awarenessEditDate || !awarenessEditReason.trim()"
                        :loading="awarenessSaving"
                        @click="confirmAwarenessEdit"
                    >
                        Save awareness date
                    </n-button>
                </div>
            </template>
        </n-modal>

        <n-modal
            v-model:show="correctionEditVisible"
            preset="dialog"
            :show-icon="false"
            :title="CORRECTION_REFERENCE_LABEL"
            style="width: 40%;"
            data-testid="correction-reference-dialog"
        >
            <p data-testid="correction-reference-text">{{ CORRECTION_REFERENCE_TEXT }}</p>
            <n-form-item :label="CORRECTION_REFERENCE_LABEL" label-placement="top" :show-feedback="false">
                <n-input
                    v-model:value="correctionEditValue"
                    data-testid="correction-reference-input"
                    placeholder="For example CAPA-2026-014"
                    :maxlength="MAX_CORRECTION_REFERENCE_LENGTH"
                    show-count
                />
            </n-form-item>
            <div v-if="correctionError" data-testid="correction-reference-error" style="margin-top: 8px; color: var(--n-error-color, #d03050);">
                {{ correctionError }}
            </div>
            <template #action>
                <div style="display: flex; gap: 8px;">
                    <n-button data-testid="correction-reference-cancel" @click="correctionEditVisible = false">Cancel</n-button>
                    <n-button
                        v-if="correctionStored"
                        data-testid="correction-reference-clear"
                        :loading="correctionSaving"
                        @click="saveCorrection(null)"
                    >
                        Clear
                    </n-button>
                    <n-button
                        type="primary"
                        data-testid="correction-reference-save"
                        :disabled="!correctionEditValue.trim()"
                        :loading="correctionSaving"
                        @click="saveCorrection(correctionEditValue.trim())"
                    >
                        Save
                    </n-button>
                </div>
            </template>
        </n-modal>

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
                    Update Analysis
                </n-button>
            </n-space>
        </template>
    </n-modal>
</template>

<script lang="ts">
export default {
    name: 'UpdateVulnAnalysisModal'
}
</script>

<script lang="ts" setup>
import { ref, computed, watch } from 'vue'
import { useStore } from 'vuex'
import { NModal, NForm, NFormItem, NSelect, NInput, NButton, NSpace, NDynamicInput, NAlert, NCheckbox, NDatePicker, NTag, NTooltip, useNotification, FormInst, FormItemRule, FormRules } from 'naive-ui'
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
    advisoryHint,
    AWARENESS_EDIT_TEXT,
    AWARENESS_EDIT_TITLE,
    AWARENESS_SOURCE_LABELS,
    awarenessDateDisabled,
    awarenessDate,
    awarenessLaterText,
    awarenessNotAcceptableText,
    awarenessText,
    MAX_AWARENESS_REASON_LENGTH,
    type AwarenessRecord,
    ASSESSMENT_REQUIREMENTS,
    assessmentFieldsAvailable,
    assessmentInputOf,
    assessmentFormOf,
    emptyAssessmentForm,
    answersOf,
    applyUpdatePlanRule,
    assessmentGapsOf,
    assessmentMissingText,
    assessmentRequiredLegend,
    assessmentSaveNotice,
    canWriteFindingAnalysis,
    conclusionCarried,
    conclusionCarriedText,
    conclusionStampText,
    CONCLUSION_SCOPE_NOTE,
    CONTROLS_NOT_IN_PLACE_NOTE,
    controlTypeOptions,
    hasConclusion,
    LABELING_ONLY_NOTE,
    labelingOnly,
    ORG_CONCLUSION_KEPT_NOTE,
    requiredAssessmentFields,
    shownAssessmentForm,
    updatePlanLocked,
    updatePlanOptions,
    validateControls,
    visibleAssessmentFields,
    uncontrolledBadgeHelp,
    uncontrolledBadgeText,
    uncontrolledBadgeTone,
    CORRECTION_REFERENCE_LABEL,
    CORRECTION_REFERENCE_TEXT,
    correctionReferenceOf,
    correctionReferenceText,
    isUncontrolledRisk,
    MAX_CORRECTION_REFERENCE_LENGTH,
    type AssessmentForm
} from '@/utils/assessmentFields'
import { conclusionAllowedAtScope, withoutConclusionAt } from '@/utils/analysisScope'
import { fdaPremarketOffered } from '@/utils/fdaPremarketSwitch'
import { FIELD_HELP, STATE_GUIDANCE } from '@/constants/vulnAnalysisFieldHelp'
import { clearVulnAnalysisConclusionMutation, updateVulnAnalysisAwarenessMutation, updateVulnAnalysisCorrectionReferenceMutation } from '@/utils/vulnAnalysisQueries'
import FieldLabel from './FieldLabel.vue'
import { analysisScopeLabel } from '@/utils/findingAnalysisLabels'

interface Props {
    show: boolean
    analysisRecord: any
    // FDAW-169: the finding is known exploited (KEV); unknown reads as false
    knownExploited?: boolean
}

const props = withDefaults(defineProps<Props>(), {
    knownExploited: false
})

const emit = defineEmits<{
    'update:show': [value: boolean]
    'updated': [analysis: any]
}>()

const store = useStore()
const featureSetLabel = computed(() => store.getters.myorg?.terminology?.featureSetLabel || 'Feature Set')
const notification = useNotification()
const formRef = ref<FormInst | null>(null)
const submitting = ref(false)

// Org-level setting — only meaningful for NOT_AFFECTED (CISA VEX).
const justificationMandatoryOrg = computed(() => {
    const orgUuid = props.analysisRecord?.org
    if (!orgUuid) return false
    const org = store.getters.orgById(orgUuid)
    return org?.settings?.justificationMandatory === true
})
const justificationMandatory = computed(() =>
    justificationMandatoryOrg.value && formData.value.state === AnalysisState.NOT_AFFECTED
)

// Active VEX compliance framework for this org. CycloneDX is always the baseline data
// model; a framework (currently NONE or CISA) layers additional validation rules.
const vexFramework = computed<'NONE' | 'CISA'>(() => {
    const orgUuid = props.analysisRecord?.org
    if (!orgUuid) return 'NONE'
    const org = store.getters.orgById(orgUuid)
    return (org?.settings?.vexComplianceFramework === 'CISA') ? 'CISA' : 'NONE'
})
const cisaEnforced = computed(() => vexFramework.value === 'CISA')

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
// FDAW-227 3.4: the 30/60-day flag of the stored record (not the unsaved form), Pro only
const uncontrolledBadge = computed(() => assessmentShown.value ? uncontrolledBadgeText(props.analysisRecord) : null)
const uncontrolledTone = computed(() => uncontrolledBadgeTone(props.analysisRecord))
const uncontrolledHelp = computed(() => uncontrolledBadgeHelp(props.analysisRecord))
const knownExploited = computed(() => props.knownExploited === true)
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
    const offered = await fdaPremarketOffered(props.analysisRecord?.org, store.getters.myuser?.installationType)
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

// FDAW-219 3.7: withdraw the residual risk conclusion of the record as opened, with a required reason (Pro, writers)
const WITHDRAW_TITLE = 'Withdraw residual risk conclusion'
const WITHDRAW_TEXT = 'This clears the residual risk conclusion, its rationale, the risk file reference and the update'
    + ' plan of this record. Discovery method, risk level, risk controls and the VEX statement are kept. The withdrawn'
    + ' conclusion stays in the history with your reason. Unsaved changes in the Update dialog are discarded.'
const MAX_WITHDRAWAL_REASON_LENGTH = MAX_RESIDUAL_RISK_RATIONALE_LENGTH
const withdrawVisible = ref(false)
const withdrawReason = ref('')
const withdrawing = ref(false)
const canWrite = computed(() => canWriteFindingAnalysis(
    Object.values(store.getters.myuser?.permissions?.permissions || {}), props.analysisRecord?.org))
/** FDAW-222: an organization-wide (or resource group) record records no residual risk conclusion; a stored one stays visible. */
const conclusionLocked = computed(() => !conclusionAllowedAtScope(props.analysisRecord?.scope))
const withdrawShown = computed(() => assessmentShown.value && canWrite.value && hasConclusion(initialAssessment.value))
const openWithdraw = () => {
    withdrawReason.value = ''
    withdrawVisible.value = true
}
/** The gaps of a record as the server returned it, as the regulatory package gate reads its newest entry. */
const recordGaps = (record: any) => {
    const history = record?.analysisHistory || []
    const latest = history.length ? history[history.length - 1] : {}
    return assessmentGapsOf(record?.analysisState, answersOf({
        justification: record?.analysisJustification,
        details: latest?.details,
        responses: latest?.responses,
        recommendation: latest?.recommendation,
        workaround: latest?.workaround
    }), assessmentFormOf(record), knownExploited.value)
}
const confirmWithdraw = async () => {
    const reason = withdrawReason.value.trim()
    if (!reason || !props.analysisRecord?.uuid) return
    withdrawing.value = true
    try {
        const response = await graphqlClient.mutate<{ clearVulnAnalysisConclusion: any }>({
            mutation: gql(clearVulnAnalysisConclusionMutation()),
            variables: { analysisUuid: props.analysisRecord.uuid, reason }
        })
        const record = response.data?.clearVulnAnalysisConclusion
        const notice = record?.analysisState === AnalysisState.EXPLOITABLE ? assessmentSaveNotice(recordGaps(record), regulatory.value) : null
        notification.success({ content: 'Residual risk conclusion withdrawn', meta: notice || undefined, duration: notice ? 8000 : 3000 })
        emit('updated', record)
        withdrawVisible.value = false
        isVisible.value = false
    } catch (error: any) {
        notification.error({
            content: 'Failed to withdraw the residual risk conclusion',
            meta: error?.message || 'Unknown error',
            duration: 5000
        })
    } finally {
        withdrawing.value = false
    }
}

// FDAW-220 3.8: who concluded and when, and the confirm of a conclusion carried into a new exploitable period; a save
// without the box keeps the gap (a warning, never a block)
const reconfirmConclusion = ref(false)
watch(() => props.show, (open) => { if (open) reconfirmConclusion.value = false })
const conclusionStamp = computed(() => conclusionStampText(props.analysisRecord?.conclusionRecord))
const carried = computed(() => conclusionCarried(props.analysisRecord, formData.value.state))
const carriedText = computed(() => conclusionCarriedText(props.analysisRecord?.conclusionRecord))

// FDAW-226 3.7: the awareness date of the record as opened (Pro), and its change with a required reason (writers)
const awareness = computed<AwarenessRecord | null>(() => props.analysisRecord?.awareness || null)
const awarenessShown = computed(() => assessmentShown.value && !!awareness.value)
const awarenessSourceLabel = computed(() => {
    const source = awareness.value?.source || ''
    return AWARENESS_SOURCE_LABELS[source] || source
})
const awarenessLater = computed(() => awarenessShown.value ? awarenessLaterText(awareness.value) : null)
const awarenessReasonShown = computed(() => awarenessShown.value && !!awareness.value?.reason)
const awarenessNotAcceptable = computed(() => awarenessShown.value
    && assessmentForm.value.residualRiskAcceptability === 'NOT_ACCEPTABLE' ? awarenessNotAcceptableText(awareness.value) : null)
const awarenessEditVisible = ref(false)
const awarenessEditDate = ref<string | null>(null)
const awarenessEditReason = ref('')
const awarenessSaving = ref(false)
const advisoryPublished = ref<string | null>(null)
const awarenessHint = computed(() => advisoryHint(awareness.value, advisoryPublished.value))
const openAwarenessEdit = async () => {
    awarenessEditDate.value = awareness.value?.at ? awarenessDate(awareness.value.at) : null
    awarenessEditReason.value = ''
    advisoryPublished.value = null
    awarenessEditVisible.value = true
    const record = props.analysisRecord
    if (record?.findingType !== 'VULNERABILITY' || !record?.org || !record?.findingId) return
    try {
        const response = await graphqlClient.query<{ vulnerabilityRecordDetails: { published?: string | null } | null }>({
            query: gql`query vulnerabilityRecordPublished($orgUuid: ID!, $vulnId: String!) {
                vulnerabilityRecordDetails(orgUuid: $orgUuid, vulnId: $vulnId) { published }
            }`,
            variables: { orgUuid: record.org, vulnId: record.findingId },
            fetchPolicy: 'no-cache'
        })
        advisoryPublished.value = response?.data?.vulnerabilityRecordDetails?.published || null
    } catch {
        advisoryPublished.value = null
    }
}
const useAdvisoryDate = () => {
    if (awarenessHint.value) awarenessEditDate.value = awarenessHint.value.date
}
const confirmAwarenessEdit = async () => {
    const reason = awarenessEditReason.value.trim()
    const date = awarenessEditDate.value
    if (!reason || !date || !props.analysisRecord?.uuid) return
    awarenessSaving.value = true
    try {
        const response = await graphqlClient.mutate<{ updateVulnAnalysisAwareness: any }>({
            mutation: gql(updateVulnAnalysisAwarenessMutation()),
            variables: { analysisUuid: props.analysisRecord.uuid, date, reason }
        })
        notification.success({ content: 'Awareness date changed', duration: 3000 })
        emit('updated', response.data?.updateVulnAnalysisAwareness)
        awarenessEditVisible.value = false
        isVisible.value = false
    } catch (error: any) {
        notification.error({
            content: 'Failed to change the awareness date',
            meta: error?.message || 'Unknown error',
            duration: 5000
        })
    } finally {
        awarenessSaving.value = false
    }
}

// FDAW-227 3.6: the correction/CAPA reference of the record as opened (Pro): shown on an uncontrolled risk or while
// one is stored; set, changed or cleared by a writer in its own dialog. Rendered as text, never as HTML.
const correctionStored = computed(() => !!correctionReferenceOf(props.analysisRecord))
const correctionShown = computed(() => assessmentShown.value
    && (isUncontrolledRisk(props.analysisRecord) || correctionStored.value))
const correctionLine = computed(() => correctionReferenceText(props.analysisRecord) || 'none')
const correctionEditVisible = ref(false)
const correctionEditValue = ref('')
const correctionError = ref<string | null>(null)
const correctionSaving = ref(false)
const openCorrectionEdit = () => {
    correctionEditValue.value = correctionReferenceOf(props.analysisRecord) || ''
    correctionError.value = null
    correctionEditVisible.value = true
}
const saveCorrection = async (reference: string | null) => {
    if (!props.analysisRecord?.uuid) return
    correctionSaving.value = true
    correctionError.value = null
    try {
        const response = await graphqlClient.mutate<{ updateVulnAnalysisCorrectionReference: any }>({
            mutation: gql(updateVulnAnalysisCorrectionReferenceMutation()),
            variables: { analysisUuid: props.analysisRecord.uuid, reference }
        })
        notification.success({
            content: reference ? 'Correction/CAPA reference set' : 'Correction/CAPA reference cleared',
            duration: 3000
        })
        emit('updated', response.data?.updateVulnAnalysisCorrectionReference)
        correctionEditVisible.value = false
        isVisible.value = false
    } catch (error: any) {
        correctionError.value = error?.message || 'Unknown error'
        notification.error({
            content: 'Failed to change the correction/CAPA reference',
            meta: correctionError.value,
            duration: 5000
        })
    } finally {
        correctionSaving.value = false
    }
}

/** The assessment keys to merge into the input, or null when the controls are refused (shown on the form). */
const assessmentInput = (): Record<string, unknown> | null => {
    if (!assessmentShown.value) return {}
    const shown = shownAssessmentForm(initialAssessment.value, assessmentForm.value, formData.value.state)
    controlsError.value = visibleAssessment.value.controls ? validateControls(shown.controls) : null
    if (controlsError.value) return null
    return assessmentInputOf(initialAssessment.value, shown, reconfirmConclusion.value)
}

const justificationPlaceholder = computed(() => {
    const s = formData.value.state
    if ((s === AnalysisState.NOT_AFFECTED || s === AnalysisState.FALSE_POSITIVE) && !formData.value.details.trim()) {
        return 'Select justification (required unless details provided)'
    }
    if (justificationMandatory.value) return 'Select justification (required by org settings)'
    return 'Select justification (optional)'
})

const isVisible = computed({
    get: () => props.show,
    set: (value: boolean) => emit('update:show', value)
})

const modalTitle = computed(() => {
    if (props.analysisRecord) {
        const findingId = props.analysisRecord.findingId || 'Unknown'
        const location = props.analysisRecord.location || 'Unknown'
        const scope = props.analysisRecord.scope || 'ORG'
        const scopeText = analysisScopeLabel(scope, props.analysisRecord.componentDetails?.type, featureSetLabel.value)
        return `Update Finding Analysis (${scopeText}): ${findingId} @ ${location}`
    }
    return 'Update Finding Analysis'
})

const formData = ref({
    findingAliases: [] as string[],
    state: AnalysisState.IN_TRIAGE as string,
    justification: null as string | null,
    severity: null as string | null,
    details: '',
    responses: [] as string[],
    recommendation: '',
    workaround: ''
})

// Clear fields that are hidden for the current state so stale values aren't submitted.
watch(() => formData.value.state, () => {
    if (!showJustification.value) formData.value.justification = null
    if (!showResponses.value) formData.value.responses = []
    if (!showRecommendation.value) formData.value.recommendation = ''
    if (!showWorkaround.value) formData.value.workaround = ''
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

const rules = computed<FormRules>(() => {
    const baseRules: FormRules = {
        state: [{ required: true, message: 'Analysis state is required', trigger: 'change' }],
        // Org-level setting: justification always required (independent of framework).
        justification: justificationMandatory.value
            ? [{ required: true, message: 'Justification is required by organization settings', trigger: 'change' }]
            : []
    }
    if (cisaEnforced.value) {
        // CISA VEX: NOT_AFFECTED and FALSE_POSITIVE each require justification OR details.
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
        // CISA VEX: EXPLOITABLE requires responses OR recommendation.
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

// Watch for changes in the analysis record and populate form
watch(() => props.analysisRecord, (newRecord) => {
    if (newRecord) {
        formData.value.findingAliases = newRecord.findingAliases || []
        formData.value.state = newRecord.analysisState || AnalysisState.IN_TRIAGE
        formData.value.justification = newRecord.analysisJustification || null
        formData.value.severity = newRecord.severity || null
        const history = newRecord.analysisHistory || []
        const latestDetails = history.length > 0 ? (history[history.length - 1].details || '') : ''
        formData.value.details = latestDetails
        formData.value.responses = newRecord.responses || []
        formData.value.recommendation = newRecord.recommendation || ''
        formData.value.workaround = newRecord.workaround || ''
        initialAssessment.value = assessmentFormOf(newRecord)
        assessmentForm.value = assessmentFormOf(newRecord)
        controlsError.value = null
    }
}, { immediate: true })

const handleCancel = () => {
    isVisible.value = false
}

const handleSubmit = async () => {
    if (!formRef.value) return
    
    try {
        await formRef.value.validate()
        submitting.value = true
        
        const input: any = {
            analysisUuid: props.analysisRecord.uuid,
            findingAliases: formData.value.findingAliases.length > 0 ? formData.value.findingAliases : null,
            state: formData.value.state,
            details: formData.value.details || null
        }

        if (formData.value.justification) {
            input.justification = formData.value.justification
        }
        
        if (formData.value.severity) {
            input.severity = formData.value.severity
        }
        
        // Always send these fields so clearing them in the form is persisted
        // (backend treats null as "preserve previous", so we must send explicit values).
        input.responses = formData.value.responses || []
        input.recommendation = (formData.value.recommendation || '').trim()
        input.workaround = (formData.value.workaround || '').trim()

        const assessment = assessmentInput()
        if (!assessment) return
        Object.assign(input, withoutConclusionAt(props.analysisRecord?.scope, assessment))
        
        const response = await graphqlClient.mutate<{ updateVulnAnalysis: any }>({
            mutation: gql`
                mutation updateVulnAnalysis($analysis: UpdateVulnAnalysisInput!) {
                    updateVulnAnalysis(analysis: $analysis) {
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
                        analysisHistory {
                            state
                            justification
                            details
                            createdDate
                            responses
                            recommendation
                            workaround
                        }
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
                content: 'Vulnerability analysis updated successfully',
                duration: 3000
            })
        }
        
        emit('updated', response.data?.updateVulnAnalysis)
        isVisible.value = false
    } catch (error: any) {
        console.error('Error updating vulnerability analysis:', error)
        notification.error({
            content: 'Failed to update vulnerability analysis',
            meta: error.message || 'Unknown error',
            duration: 5000
        })
    } finally {
        submitting.value = false
    }
}
</script>
