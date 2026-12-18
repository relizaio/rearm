<template>
    <div data-testid="missing-hashes-panel">
        <n-spin v-if="loadingHeads" size="small" />
        <n-alert v-else-if="loadError" type="error" :show-icon="false">{{ loadError }}</n-alert>
        <!-- No identity: the sentence and nothing else (3.9). -->
        <div v-else-if="!heads.length" data-testid="missing-hashes-no-identity" style="font-size: 13px;">
            {{ NO_IDENTITY_SENTENCE }}
        </div>
        <div v-else>
            <!-- The form until a Justify succeeds; then the result screen (FDAW-396 walk item 11). -->
            <template v-if="!done">
            <n-form label-placement="top" :disabled="saving">
                <!-- One head: one line, no profile name; two or more: the select tells them apart (3.5, D-4). -->
                <n-form-item v-if="heads.length > 1" label="Release SBOM">
                    <n-select v-model:value="headUuid" :options="headOptions" data-testid="missing-hashes-head"
                        @update:value="loadComponents" />
                </n-form-item>
                <div v-else data-testid="missing-hashes-head-line" style="font-size: 13px; margin-bottom: 12px;">
                    {{ singleHeadLine(heads[0]) }}
                </div>
                <!-- How many listed rows are justified, so a partly justified head reads like the check row (FDAW-396). -->
                <div v-if="justifiedState" data-testid="missing-hashes-justified-state"
                    style="font-size: 12px; margin: -4px 0 12px;">{{ justifiedState }}</div>
                <n-form-item label="Components">
                    <n-radio-group v-model:value="choice.form" size="small" data-testid="missing-hashes-selector">
                        <n-radio-button v-for="o in SELECTOR_FORM_OPTIONS" :key="o.value" :value="o.value"
                            :label="o.value === 'EXPLICIT' ? 'Shown' : o.label" />
                    </n-radio-group>
                </n-form-item>
                <bulk-ecosystem-fields :choice="choice" :rows="componentRows" where="releaseSbom" :disabled="saving" />
                <bulk-needs-list :summary="needs" />
                <div v-if="choice.form === 'EXPLICIT'" style="max-height: 240px; overflow-y: auto; margin-bottom: 12px;">
                    <n-button size="small" text type="primary" data-testid="missing-hashes-select-all"
                        @click="selectAllShown">Select all shown</n-button>
                    <div v-for="c in components" :key="c.key" style="font-size: 12px; margin: 2px 0;">
                        <n-checkbox :checked="checked.includes(c.key)" @update:checked="v => toggle(c.key, v)">
                            {{ c.name || c.key }} {{ c.version || '' }}
                        </n-checkbox>
                        <!-- A justified row shows what an explicit set would replace (3.2a). -->
                        <span v-if="c.justification" data-testid="missing-hashes-justified">
                            &mdash; {{ justifiedUnknownLabel(c.justification.code) }}
                            <n-tag v-if="c.justification.bulkAct" size="tiny">bulk</n-tag>
                            <n-button size="tiny" text type="error" style="margin-left: 6px;"
                                data-testid="missing-hashes-clear" @click="clearOne(c.key)">Clear</n-button>
                        </span>
                        <!-- The package registry lookup of the row (FDAW-168 3.11): label and the server's sentence. -->
                        <div v-if="registryHashText(c.registryHash)" data-testid="missing-hashes-registry-state"
                            style="color: #8a8a8a; margin-left: 24px;">{{ registryHashText(c.registryHash) }}</div>
                    </div>
                </div>
                <n-alert v-if="hashHint" type="info" :show-icon="false" style="margin-bottom: 12px; font-size: 12px;"
                    data-testid="missing-hashes-ecosystem-hint">{{ hashHint }}</n-alert>
                <!-- Package registry lookups (FDAW-168 3.11): shown only when the backend serves the rows' lookup. -->
                <div v-if="registryView.shown" data-testid="missing-hashes-registry" style="margin-bottom: 12px;">
                    <n-tooltip :disabled="!registryView.off" trigger="hover">
                        <template #trigger>
                            <span>
                                <n-button size="small" data-testid="missing-hashes-registry-lookup"
                                    :disabled="registryView.off || lookingUp || saving" :loading="lookingUp"
                                    @click="lookUp">{{ REGISTRY_LOOKUP_BUTTON }}</n-button>
                            </span>
                        </template>
                        <span data-testid="missing-hashes-registry-off">{{ registryView.offDetail }}</span>
                    </n-tooltip>
                    <div v-if="registryView.anyFound" data-testid="missing-hashes-registry-rebuild"
                        style="font-size: 12px; margin-top: 6px;">{{ REGISTRY_REBUILD_LINE }}</div>
                </div>
                <n-form-item label="Why the hash cannot be given" show-require-mark>
                    <n-select v-model:value="input.code" :options="justifiedUnknownOptions(HASH_CODES)"
                        placeholder="Choose a reason" />
                </n-form-item>
                <div v-if="showsRegistryHint(input.code)" data-testid="missing-hashes-registry-hint"
                    style="font-size: 12px; margin: -12px 0 12px;">{{ REGISTRY_HINT }}</div>
                <div data-testid="bulk-text-legend" style="font-size: 12px; color: #8a8a8a; margin-bottom: 8px;">
                    {{ BULK_TEXT_LEGEND }}</div>
                <n-form-item :show-require-mark="input.code === 'OTHER'" :feedback="HASH_EXPLANATION_HELP">
                    <template #label><bulk-text-label name="Explanation (required for Other)" kind="EXPORTED" /></template>
                    <n-input v-model:value="input.text" type="textarea" :rows="2" />
                </n-form-item>
                <n-form-item :feedback="HASH_REASON_HELP">
                    <template #label><bulk-text-label name="Audit note (required to clear)" kind="AUDIT" /></template>
                    <n-input v-model:value="input.reason" />
                </n-form-item>
            </n-form>
            <!-- Errors only once Justify or Count matches was clicked (3.5, item 12); then they follow the form. -->
            <template v-if="attempted">
                <n-alert v-for="e in errors" :key="e" type="error" :show-icon="false"
                    style="margin-top: 4px; font-size: 12px;">{{ e }}</n-alert>
            </template>
            <div v-if="choice.form !== 'EXPLICIT' && previewCount !== null" data-testid="missing-hashes-count"
                style="font-size: 12px; margin-top: 6px;">
                <template v-if="previewCount === 0">{{ hashNoMatchText(selectorLabel(choice)) }}</template>
                <template v-else>
                    Matches {{ previewCount }} {{ previewCount === 1 ? 'component' : 'components' }} without a hash
                    in this release SBOM.
                    <div data-testid="missing-hashes-skip-note" style="color: #8a8a8a;">{{ HASH_SELECTOR_SKIP_NOTE }}</div>
                </template>
            </div>
            <n-alert v-if="writeError" type="error" :show-icon="false" style="margin-top: 8px;">{{ writeError }}</n-alert>
            <div v-if="result" data-testid="missing-hashes-result" style="font-size: 12px; margin-top: 8px;">
                {{ hashClearDoneText(result.revision) }}
                <ul v-if="result.skippedKeys.length" style="margin: 4px 0 0 18px;">
                    <li v-for="line in skippedKeysText(result)" :key="line">{{ line }}</li>
                </ul>
            </div>
            <n-space justify="end" style="margin-top: 12px;">
                <n-button v-if="choice.form !== 'EXPLICIT'" size="small" :disabled="selectorErrors.length > 0 || saving"
                    data-testid="missing-hashes-preview" @click="preview">Count matches</n-button>
                <n-button size="small" type="primary" data-testid="missing-hashes-confirm"
                    :disabled="saving || (choice.form === 'EXPLICIT' && !checked.length) || (choice.form !== 'EXPLICIT' && previewCount === null)"
                    :loading="saving" @click="submit">Justify</n-button>
            </n-space>
            </template>
            <div v-else data-testid="missing-hashes-done">
                <n-alert :type="done.added + done.replaced > 0 ? 'success' : 'info'" :show-icon="true">
                    <div data-testid="missing-hashes-done-counts">{{ hashWriteDoneText(done) }}</div>
                    <div v-if="justifiedState" data-testid="missing-hashes-done-state" style="margin-top: 4px;">
                        {{ justifiedState }}</div>
                    <div v-if="done.added + done.replaced > 0" data-testid="missing-hashes-done-rebuild"
                        style="font-size: 12px; margin-top: 4px;">{{ HASH_DONE_REBUILD_LINE }}</div>
                    <ul v-if="result?.skippedKeys.length" style="font-size: 12px; margin: 4px 0 0 18px;">
                        <li v-for="line in skippedKeysText(result)" :key="line">{{ line }}</li>
                    </ul>
                </n-alert>
                <n-space justify="end" style="margin-top: 12px;">
                    <n-button size="small" type="primary" data-testid="missing-hashes-more" @click="justifyMore">Justify more</n-button>
                </n-space>
            </div>
        </div>
    </div>
</template>

<script lang="ts" setup>
// The Missing hashes tab of the bulk dialog (FDAW-14 3.9). COMPONENT WRITE: offered under
// isWritable, and canWriteOrg is not read here. The rules live in releaseSbomHashJustification
// and bulkSelectorForm, which have specs; this is selection and display.
import { computed, onMounted, reactive, ref, watch } from 'vue'
import type { Ref } from 'vue'
import { NAlert, NButton, NCheckbox, NForm, NFormItem, NInput, NRadioButton, NRadioGroup, NSelect, NSpace, NSpin,
    NTag, NTooltip } from 'naive-ui'
import graphqlClient from '../utils/graphql'
import { SELECTOR_FORM_OPTIONS, emptySelectorChoice, selectorLabel, validateSelector } from '@/utils/bulkSelectorForm'
import type { BulkSelectorChoice } from '@/utils/bulkSelectorForm'
import { HASH_CODES, REGISTRY_HINT, justifiedUnknownLabel, justifiedUnknownOptions, showsRegistryHint }
    from '@/utils/justifiedUnknownLabels'
import { HASH_DONE_REBUILD_LINE, HASH_SELECTOR_SKIP_NOTE, NO_IDENTITY_SENTENCE, clearHashJustification,
    countHashlessBySelector, hashClearDoneText, hashNoMatchText, hashWriteDoneText, hashWriteSummary, headLabel,
    justifiedStateText, loadHashlessComponents, loadReleaseSbomHeads, lookUpRegistryHashes, singleHeadLine,
    skippedKeysText, submitHashJustification, validateHashJustification } from '@/utils/releaseSbomHashJustification'
import { REGISTRY_LOOKUP_BUTTON, REGISTRY_REBUILD_LINE, registryHashText, registryLookupView }
    from '@/utils/registryHashLabels'
import { graphqlRefusalText } from '@/utils/graphqlErrorText'
import { ecosystemHashHint, hashPublishingCounts, matchingRows, needsSummary, purlParts } from '@/utils/bulkNeeds'
import type { NeedsRow } from '@/utils/bulkNeeds'
import { BULK_TEXT_LEGEND, HASH_EXPLANATION_HELP, HASH_REASON_HELP } from '@/utils/bulkTextKinds'
import BulkEcosystemFields from './BulkEcosystemFields.vue'
import BulkNeedsList from './BulkNeedsList.vue'
import BulkTextLabel from './BulkTextLabel.vue'
import type { HashJustificationInput, HashJustificationResult, HashWriteSummary, HashlessComponent, ReleaseSbomHead }
    from '@/utils/releaseSbomHashJustification'

const props = defineProps<{ releaseUuid: string, preferredHead?: string | null }>()
/** true after a successful Justify (the dialog footer reads Close), false on Justify more (FDAW-396). */
const emit = defineEmits<{ (e: 'done', finished: boolean): void }>()

const heads: Ref<ReleaseSbomHead[]> = ref([])
const headUuid: Ref<string | null> = ref(null)
const components: Ref<HashlessComponent[]> = ref([])
const checked: Ref<string[]> = ref([])
const loadingHeads = ref(true)
const loadError: Ref<string | null> = ref(null)
const saving = ref(false)
const writeError: Ref<string | null> = ref(null)
const result: Ref<HashJustificationResult | null> = ref(null)
const previewCount: Ref<number | null> = ref(null)
const lookingUp = ref(false)
const choice: BulkSelectorChoice = reactive(emptySelectorChoice())
const input: HashJustificationInput = reactive({ code: null, text: '', reason: '' })
/** What the last Justify wrote; non-null shows the result screen instead of the form (FDAW-396). */
const done: Ref<HashWriteSummary | null> = ref(null)

const headOptions = computed(() => heads.value.map(h => ({ label: headLabel(h, h.uuid === props.preferredHead), value: h.uuid })))
const errors = computed(() => validateHashJustification(choice, checked.value, input))
/** How many listed hashless components are justified, or null (FDAW-396). */
const justifiedState = computed(() => justifiedStateText(components.value))
/** Count matches is held back only by the selector itself, not by a missing code (3.5). */
const selectorErrors = computed(() => validateSelector(choice))
/** Errors render once Justify or Count matches was clicked (item 12). */
const attempted = ref(false)

/** The hashless rows as needs rows: their purl key read for type and namespace (3.5). */
const componentRows = computed((): NeedsRow[] => components.value.map(c => {
    const parts = purlParts(c.key)
    return { key: c.key, name: c.name || c.key, version: c.version || '', type: parts?.type ?? null,
        namespace: parts?.namespace ?? null }
}))
const unjustifiedRows = computed((): NeedsRow[] => componentRows.value.filter((_r, i) =>
    !components.value[i].justification))
const needs = computed(() => needsSummary(unjustifiedRows.value, matchingRows(unjustifiedRows.value, choice), 'hashes',
    choice))
/** The rows' package registry lookups: whether to offer the button, its OFF state and the rebuild line. */
const registryView = computed(() => registryLookupView(components.value))
/** The rows the write would reach: the checked ones (Shown) or the unjustified matches (selector). */
const hashHint = computed((): string | null => {
    const selection = choice.form === 'EXPLICIT'
        ? componentRows.value.filter(r => checked.value.includes(r.key))
        : matchingRows(unjustifiedRows.value, choice)
    return ecosystemHashHint(hashPublishingCounts(selection), registryView.value.shown && !registryView.value.off)
})

// A preview counted for another selector is not this selector's count.
watch(() => [choice.form, choice.type, choice.namespace, headUuid.value], () => { previewCount.value = null })

onMounted(async () => {
    try {
        heads.value = await loadReleaseSbomHeads(graphqlClient as any, props.releaseUuid)
        if (heads.value.length) {
            headUuid.value = heads.value.find(h => h.uuid === props.preferredHead)?.uuid ?? heads.value[0].uuid
            await loadComponents()
        }
    } catch (err: any) {
        loadError.value = err?.message || String(err)
    } finally {
        loadingHeads.value = false
    }
})

async function loadComponents () {
    checked.value = []
    if (!headUuid.value) return
    try {
        components.value = await loadHashlessComponents(graphqlClient as any, headUuid.value)
    } catch (err: any) {
        components.value = []
        writeError.value = err?.message || String(err)
    }
}

function toggle (key: string, on: boolean) {
    checked.value = on ? [...new Set([...checked.value, key])] : checked.value.filter(k => k !== key)
}

function selectAllShown () { checked.value = components.value.map(c => c.key) }

async function preview () {
    attempted.value = true
    if (!headUuid.value || selectorErrors.value.length) return
    writeError.value = null
    try {
        previewCount.value = await countHashlessBySelector(graphqlClient as any, headUuid.value, choice)
    } catch (err: any) {
        writeError.value = err?.message || String(err)
    }
}

async function submit () {
    attempted.value = true
    if (!headUuid.value || errors.value.length) return
    saving.value = true
    writeError.value = null
    const explicit = choice.form === 'EXPLICIT'
    const ticked = [...checked.value]
    const before = components.value
    try {
        const r = await submitHashJustification(graphqlClient as any, headUuid.value, choice, checked.value, input)
        result.value = r
        await loadComponents()
        done.value = hashWriteSummary(explicit, ticked, before, components.value, r)
        attempted.value = false
        previewCount.value = null
        emit('done', true)
    } catch (err: any) {
        writeError.value = err?.message || String(err)
    } finally {
        saving.value = false
    }
}

/** Back to the form after the result screen: the code, explanation, audit note and selector stay (FDAW-396). */
function justifyMore () {
    done.value = null
    result.value = null
    attempted.value = false
    previewCount.value = null
    writeError.value = null
    emit('done', false)
}

/** Queue the lookups, then read the list again (FDAW-168 3.11); the lookup itself runs later on the server. */
async function lookUp () {
    if (!headUuid.value || registryView.value.off) return
    lookingUp.value = true
    writeError.value = null
    try {
        await lookUpRegistryHashes(graphqlClient as any, headUuid.value)
        await loadComponents()
    } catch (err: any) {
        writeError.value = graphqlRefusalText(err)
    } finally {
        lookingUp.value = false
    }
}

async function clearOne (key: string) {
    if (!headUuid.value) return
    writeError.value = null
    try {
        result.value = await clearHashJustification(graphqlClient as any, headUuid.value, [key], input.reason)
        await loadComponents()
    } catch (err: any) {
        writeError.value = err?.message || String(err)
    }
}
</script>
