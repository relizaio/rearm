<template>
    <div class="overlay-rules-panel" data-testid="overlay-rules-panel">
        <n-alert v-if="!canWriteOrg" type="info" :show-icon="true" class="mb-2" data-testid="rules-org-write">
            {{ RULES_ORG_WRITE_SENTENCE }}
        </n-alert>
        <div class="overlay-rules-intro" data-testid="rules-intro">
            <p v-for="(p, i) in OVERLAY_RULES_INTRO" :key="i" class="text-muted">{{ p }}</p>
        </div>
        <n-alert v-if="loadError" type="error" :show-icon="true" class="mb-2" data-testid="rules-load-error">
            {{ loadError }}
        </n-alert>
        <n-alert v-if="actionError" type="error" :show-icon="true" class="mb-2" data-testid="rules-error">
            {{ actionError }}
        </n-alert>
        <n-space v-if="canWriteOrg && !formOpen" class="mb-2">
            <n-button type="primary" size="small" data-testid="rules-create" @click="openCreate">Add rule</n-button>
        </n-space>

        <div v-if="formOpen" class="overlay-rule-form" data-testid="rule-form">
            <n-form label-placement="top">
                <n-form-item label="Name">
                    <n-input v-model:value="form.name" data-testid="rule-name" />
                </n-form-item>
                <n-form-item label="Field">
                    <n-select v-model:value="form.field" :options="fieldOptions" :disabled="editing !== null"
                        data-testid="rule-field" />
                </n-form-item>
                <n-form-item label="Priority">
                    <n-input-number v-model:value="form.priority" data-testid="rule-priority" />
                </n-form-item>
                <n-form-item label="Match by">
                    <n-select v-model:value="form.matcherForm" :options="matcherFormOptions" data-testid="rule-matcher-form" />
                </n-form-item>
                <n-form-item label="Package type">
                    <n-input v-model:value="form.matcherType" placeholder="e.g. npm" data-testid="rule-matcher-type" />
                </n-form-item>
                <n-form-item v-if="form.matcherForm !== 'TYPE'" label="Namespace">
                    <n-input v-model:value="form.matcherNamespace" data-testid="rule-matcher-namespace" />
                </n-form-item>
                <n-form-item v-if="form.matcherForm === 'NAME'" label="Package name">
                    <n-input v-model:value="form.matcherName" data-testid="rule-matcher-name" />
                </n-form-item>
                <n-form-item v-if="form.field === 'SUPPLIER'" label="Supplier">
                    <n-input v-model:value="form.supplier" data-testid="rule-supplier" />
                </n-form-item>
                <n-form-item v-if="form.field === 'CLASSIFICATION'" label="Classification">
                    <n-select v-model:value="form.classification" :options="classificationOptions"
                        data-testid="rule-classification" />
                </n-form-item>
                <template v-if="form.field === 'SUPPORT'">
                    <n-form-item label="Level of support">
                        <n-select v-model:value="form.levelOfSupport" :options="levelOptions" data-testid="rule-level" />
                    </n-form-item>
                    <n-form-item label="Justification">
                        <n-input v-model:value="form.justification" type="textarea" :rows="2"
                            data-testid="rule-justification" />
                    </n-form-item>
                    <n-form-item label="End of support unknown (optional)">
                        <n-select v-model:value="form.endOfSupportCode" :options="endOfSupportOptions" clearable
                            placeholder="Choose a reason" data-testid="rule-eos-code" />
                    </n-form-item>
                    <n-form-item v-if="form.endOfSupportCode === 'OTHER'" label="Why the end of support is unknown">
                        <n-input v-model:value="form.endOfSupportText" data-testid="rule-eos-text" />
                    </n-form-item>
                </template>
            </n-form>
            <n-alert v-if="basisMissing" type="warning" :show-icon="false" class="mb-2" data-testid="rule-basis-missing">
                {{ basisMissing }}
            </n-alert>
            <n-space>
                <n-button size="small" data-testid="rule-cancel" @click="closeForm">Cancel</n-button>
                <n-button size="small" type="primary" :disabled="saving || problems.length > 0" :loading="saving"
                    data-testid="rule-save" @click="save">Save</n-button>
            </n-space>
        </div>

        <n-spin :show="loading">
            <p v-if="loaded && !rules.length" data-testid="rules-empty">{{ RULES_EMPTY_TEXT }}</p>
            <table v-else-if="rules.length" class="table overlay-rules-table" data-testid="rules-table">
                <thead>
                    <tr>
                        <th>Name</th>
                        <th>Field</th>
                        <th>Matches</th>
                        <th>Value</th>
                        <th>Priority</th>
                        <th>Status</th>
                        <th>Last updated</th>
                        <th v-if="canWriteOrg"></th>
                    </tr>
                </thead>
                <tbody>
                    <tr v-for="r in rules" :key="r.uuid" :data-testid="'rule-row-' + r.uuid">
                        <td>{{ r.name }}</td>
                        <td>{{ ruleFieldLabel(r.field) }}</td>
                        <td data-testid="rule-matcher">{{ matcherLabel(r.matcher) }}</td>
                        <td data-testid="rule-value">{{ ruleValueText(r) }}</td>
                        <td>{{ r.priority }}</td>
                        <td>
                            {{ r.status === 'ACTIVE' ? 'Active' : r.status === 'DISABLED' ? 'Disabled' : r.status }}
                            <n-tag v-if="ruleApplying(r)" size="small" type="warning" data-testid="rule-applying">
                                {{ RULES_APPLYING }}</n-tag>
                        </td>
                        <td>{{ r.lastUpdatedByName || '' }} {{ r.lastUpdatedDate || '' }}</td>
                        <td v-if="canWriteOrg">
                            <n-space size="small">
                                <n-button size="tiny" data-testid="rule-edit" @click="openEdit(r)">Edit</n-button>
                                <n-button size="tiny" :disabled="busy" data-testid="rule-status" @click="toggleStatus(r)">
                                    {{ r.status === 'ACTIVE' ? 'Disable' : 'Enable' }}</n-button>
                            </n-space>
                        </td>
                    </tr>
                </tbody>
            </table>
        </n-spin>
    </div>
</template>

<script lang="ts" setup>
// Org Settings, "SBOM Rules" (FDAW-61, ARCHITECTURE r3 3.3): the organisation's overlay rules (SUPPLIER,
// CLASSIFICATION, SUPPORT), a create and edit form, and enable or disable per row. Read-only with the sentence for
// a caller without organization write; the server's ORGANIZATION WRITE gate stays the authority. Every value shown
// is a user's or the server's text, bound as text only (3.4.1): no markup binding, no tooltip, no bound title.
// A refused save or status change shows the server's message in this panel's own alert; the panel raises no
// notification of its own.
import { computed, reactive, ref, watch } from 'vue'
import { NAlert, NButton, NForm, NFormItem, NInput, NInputNumber, NSelect, NSpace, NSpin, NTag } from 'naive-ui'
import graphqlClient from '../utils/graphql'
import commonFunctions from '@/utils/commonFunctions'
import { LEVEL_OF_SUPPORT_OPTIONS } from '@/utils/supportAttestationInput'
import { END_OF_SUPPORT_CODES, justifiedUnknownOptions } from '@/utils/justifiedUnknownLabels'
import {
    OVERLAY_RULES_INTRO, RULE_CLASSIFICATION_OPTIONS, RULE_MATCHER_FORM_OPTIONS, RULE_STALE_TEXT, RULES_APPLYING,
    RULES_EMPTY_TEXT, RULES_ORG_WRITE_SENTENCE, loadOverlayRules, matcherLabel, ruleApplying, ruleFieldLabel,
    ruleFieldOptions, ruleFormOf, ruleFormProblems, ruleValueText, ruleVariables, saveRule, setRuleStatus,
    supportJustificationMissing, type OverlayRule
} from '@/utils/overlayRules'
import type { RuleRoutePrefill } from '@/utils/supportGaps'

const props = defineProps<{
    orgUuid: string
    canWriteOrg: boolean
    // FDAW-22 3.6 item 7: a Make a rule from the Gaps view opens the create form once with this matcher
    prefill?: RuleRoutePrefill | null
}>()

const rules = ref<OverlayRule[]>([])
const degraded = ref(false)
const loaded = ref(false)
const loading = ref(false)
const loadError = ref('')
const actionError = ref('')
const saving = ref(false)
const busy = ref(false)
const formOpen = ref(false)
const editing = ref<OverlayRule | null>(null)
const form = reactive(ruleFormOf(null))

const fieldOptions = computed(() => ruleFieldOptions(degraded.value))
const matcherFormOptions = RULE_MATCHER_FORM_OPTIONS.map((o) => ({ ...o }))
const classificationOptions = RULE_CLASSIFICATION_OPTIONS.map((o) => ({ ...o }))
const levelOptions = LEVEL_OF_SUPPORT_OPTIONS.map((o) => ({ ...o }))
const endOfSupportOptions = justifiedUnknownOptions(END_OF_SUPPORT_CODES)
const problems = computed((): string[] => ruleFormProblems(form))
const basisMissing = computed((): string | null => supportJustificationMissing(form))

function isStale (message: string): boolean {
    return message.includes(RULE_STALE_TEXT)
}

async function load () {
    if (!props.orgUuid) return
    loading.value = true
    try {
        const r = await loadOverlayRules(graphqlClient as any, props.orgUuid)
        rules.value = r.rules
        degraded.value = r.degraded
        loaded.value = true
        loadError.value = ''
        // An edit kept open after a stale refusal continues from the version just read.
        if (editing.value) editing.value = r.rules.find((x) => x.uuid === editing.value?.uuid) ?? editing.value
    } catch (e: any) {
        loadError.value = commonFunctions.extractGraphQLErrorMessage(e)
    } finally {
        loading.value = false
    }
}
watch(() => props.orgUuid, () => load(), { immediate: true })

// Once per prefill, after the rules have loaded and only for a caller with organization write (otherwise ignored).
// Name and value stay empty: the person names the rule and chooses its value.
let prefilledFrom = ''
watch(() => [props.prefill, loaded.value, props.canWriteOrg] as const, () => {
    const p = props.prefill
    if (!p || !loaded.value || !props.canWriteOrg) return
    const key = JSON.stringify(p)
    if (key === prefilledFrom) return
    prefilledFrom = key
    openCreate()
    form.field = p.field
    form.matcherForm = p.form
    form.matcherType = p.type
    form.matcherNamespace = p.form === 'NAMESPACE' ? p.namespace : ''
}, { immediate: true })

function openCreate () {
    if (!props.canWriteOrg) return
    editing.value = null
    Object.assign(form, ruleFormOf(null))
    actionError.value = ''
    formOpen.value = true
}

function openEdit (rule: OverlayRule) {
    if (!props.canWriteOrg) return
    editing.value = rule
    Object.assign(form, ruleFormOf(rule))
    actionError.value = ''
    formOpen.value = true
}

function closeForm () {
    formOpen.value = false
    editing.value = null
}

async function save () {
    if (!props.canWriteOrg || saving.value || problems.value.length) return
    saving.value = true
    actionError.value = ''
    try {
        const rule = ruleVariables(form)
        if (editing.value) {
            await saveRule(graphqlClient as any, 'update', degraded.value,
                { ruleUuid: editing.value.uuid, version: editing.value.version }, rule)
        } else {
            await saveRule(graphqlClient as any, 'create', degraded.value, { orgUuid: props.orgUuid }, rule)
        }
        closeForm()
        await load()
    } catch (e: any) {
        // The server's text as is; the form stays. A stale version also reloads the list.
        actionError.value = commonFunctions.extractGraphQLErrorMessage(e)
        if (isStale(actionError.value)) await load()
    } finally {
        saving.value = false
    }
}

async function toggleStatus (rule: OverlayRule) {
    if (!props.canWriteOrg || busy.value) return
    busy.value = true
    actionError.value = ''
    try {
        await setRuleStatus(graphqlClient as any, degraded.value, rule.uuid, rule.version,
            rule.status === 'ACTIVE' ? 'DISABLED' : 'ACTIVE')
        await load()
    } catch (e: any) {
        actionError.value = commonFunctions.extractGraphQLErrorMessage(e)
        if (isStale(actionError.value)) await load()
    } finally {
        busy.value = false
    }
}

defineExpose({ reload: load })
</script>

<style scoped>
.overlay-rules-intro p {
    margin: 0 0 8px 0;
    max-width: 900px;
}
.overlay-rule-form {
    max-width: 600px;
    margin-bottom: 16px;
}
.overlay-rules-table td {
    vertical-align: top;
}
</style>
