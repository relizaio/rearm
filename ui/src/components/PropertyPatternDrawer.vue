<template>
    <n-drawer :show="show" :width="720" placement="right" @update:show="onShowUpdate">
        <n-drawer-content title="Property pattern" closable>
            <div class="propertyPatternDrawer">
                <h4>Conditions</h4>
                <p class="caption">A component matches when its repository has every condition.</p>
                <p class="caption">Keys and values are compared exactly: case-sensitive, not trimmed, no wildcards. Any one value of a condition is enough.</p>
                <n-alert v-if="!conditionsEditable" type="info" :show-icon="false" data-testid="read-only-note">{{ READ_ONLY_CONDITIONS_NOTE }}</n-alert>
                <div v-for="(c, i) in draft.propertyConditions" :key="i" class="conditionRow" :data-testid="'condition-' + i">
                    <div class="conditionKey">
                        <label>Key</label>
                        <n-auto-complete :value="c.key" :options="keyChoicesFor(c.key)" :disabled="!conditionsEditable"
                            placeholder="property key" :get-show="() => true"
                            @update:value="(v: string) => { c.key = v ?? '' }" />
                    </div>
                    <div class="conditionValues">
                        <label>Values</label>
                        <div v-for="(v, j) in c.values" :key="j" class="valueRow" :data-testid="'value-' + i + '-' + j">
                            <n-input :value="v" placeholder="exact value" :disabled="!conditionsEditable"
                                @update:value="(nv: string) => { c.values[j] = nv }" />
                            <n-button size="small" quaternary :disabled="!conditionsEditable || c.values.length <= 1"
                                title="Remove value" @click="c.values.splice(j, 1)">Remove</n-button>
                            <div v-if="hasOuterSpace(v)" class="spaceNote">{{ SPACE_NOTE }}</div>
                        </div>
                        <n-button size="small" :disabled="!conditionsEditable || c.values.length >= MAX_VALUES"
                            data-testid="add-value" @click="c.values.push('')">Add value</n-button>
                    </div>
                    <n-button size="small" quaternary :disabled="!conditionsEditable || draft.propertyConditions.length <= 1"
                        title="Remove condition" @click="draft.propertyConditions.splice(i, 1)">Remove condition</n-button>
                </div>
                <n-button size="small" :disabled="!conditionsEditable || draft.propertyConditions.length >= MAX_CONDITIONS"
                    data-testid="add-condition" @click="draft.propertyConditions.push({ key: '', values: [''] })">Add condition</n-button>

                <h4>Accepted sources</h4>
                <p class="caption">Properties from other sources are ignored. Nothing is preselected.</p>
                <div v-for="s in PROPERTY_SOURCES" :key="s.value" class="sourceRow" :data-testid="'source-' + s.value">
                    <n-checkbox :checked="draft.acceptedSources.includes(s.value)" :disabled="!conditionsEditable"
                        @update:checked="(on: boolean) => toggleSource(s.value, on)">{{ s.label }}</n-checkbox>
                    <div class="trusts">{{ s.trusts }}</div>
                    <div v-if="keys && counts[s.value].length" class="counts" :data-testid="'counts-' + s.value">{{ countText(s.value) }}</div>
                </div>
                <p v-if="keys && keys.truncated" class="caption">{{ KEYS_TRUNCATED }}</p>

                <h4>Status, target branch and fallback</h4>
                <div class="field">
                    <label>Status</label>
                    <n-select :value="draft.defaultStatus" :options="STATUS_OPTIONS" data-testid="status"
                        @update:value="(v: string) => { draft.defaultStatus = v }" />
                    <div class="caption">REQUIRED: the dependency is required for the feature set to be built. IGNORED: the dependency is ignored. TRANSIENT: required, and affects matching in the future ReARM DevOps module. JOB: schedule-driven workload, excluded from product-release matching.</div>
                </div>
                <n-alert v-if="requiredWithCiSource(draft)" type="warning" data-testid="required-ci-warning">{{ REQUIRED_CI_WARNING }}</n-alert>
                <div class="field">
                    <label>Target branch</label>
                    <n-input :value="draft.targetBranchName || ''" placeholder="Leave empty for BASE branch"
                        @update:value="(v: string) => { draft.targetBranchName = v || null }" />
                    <div class="caption">If not set, defaults to the BASE branch of the component. If set but the branch is not found, behaviour is controlled by the "Fallback To Base" flag.</div>
                </div>
                <div class="field">
                    <n-checkbox :checked="draft.fallbackToBase === 'ENABLED'"
                        @update:checked="(on: boolean) => { draft.fallbackToBase = on ? 'ENABLED' : 'DISABLED' }">Fallback To Base</n-checkbox>
                    <div class="caption">If enabled, missing target branch defaults to BASE. If disabled, the dependency will not be included when the target branch is missing.</div>
                </div>

                <h4>Preview</h4>
                <n-button size="small" :disabled="!!validation || previewing" data-testid="preview" @click="runPreview">Preview</n-button>
                <n-alert v-if="previewError" type="error" data-testid="preview-error">{{ previewError }}</n-alert>
                <property-pattern-preview v-if="preview" :preview="preview" />

                <n-alert v-if="validation" type="error" :show-icon="false" data-testid="validation">{{ validation }}</n-alert>
            </div>
            <template #footer>
                <n-space>
                    <n-button data-testid="cancel" @click="emit('close')">Cancel</n-button>
                    <n-button type="primary" :disabled="!!validation || applying" data-testid="apply" @click="apply">Apply</n-button>
                </n-space>
            </template>
        </n-drawer-content>
    </n-drawer>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { NAlert, NAutoComplete, NButton, NCheckbox, NDrawer, NDrawerContent, NInput, NSelect, NSpace } from 'naive-ui'
import graphqlClient from '@/utils/graphql'
import commonFunctions from '@/utils/commonFunctions'
import { PREVIEW_DEPENDENCY_PATTERN_QUERY } from '@/utils/propertyPatternQueries'
import PropertyPatternPreview from './PropertyPatternPreview.vue'
import {
    KEYS_TRUNCATED, MAX_CONDITIONS, MAX_VALUES, PROPERTY_SOURCES, READ_ONLY_CONDITIONS_NOTE, REQUIRED_CI_WARNING, SPACE_NOTE,
    identityAmongStored, keyOptions, matchCountQuestion, needsMatchCountConfirmation, requiredWithCiSource, sourceCounts,
    toPatternInput, validatePropertyDraft, type PropertySource
} from '@/utils/propertyPatterns'

// Edits one property pattern of a feature set. Nothing is saved here: Apply hands the pattern back to the feature set
// form, which saves it with Save Changes. Keys, values and preview strings are rendered as text only. The match-count
// dialog is supplied by the caller (confirmFn), so this file opens no dialog of its own.
const STATUS_OPTIONS = [
    { label: 'REQUIRED', value: 'REQUIRED' },
    { label: 'IGNORED', value: 'IGNORED' },
    { label: 'TRANSIENT', value: 'TRANSIENT' },
    { label: 'JOB', value: 'JOB' }
]

async function defaultPreviewFn (input: any, orgUuid: string): Promise<any> {
    const response = await graphqlClient.query({
        query: PREVIEW_DEPENDENCY_PATTERN_QUERY,
        variables: { orgUuid, pattern: input },
        fetchPolicy: 'no-cache'
    })
    return response.data.previewDependencyPattern
}

const props = withDefaults(defineProps<{
    show: boolean
    pattern: any
    storedPatterns: any[]
    keys: any | null
    conditionsEditable: boolean
    orgUuid: string
    previewFn?: (input: any, orgUuid: string) => Promise<any>
    confirmFn: (text: string) => Promise<boolean>
}>(), {
    previewFn: undefined
})
const emit = defineEmits<{ (e: 'apply', pattern: any): void, (e: 'close'): void }>()

function copyOf (p: any): any {
    const c = commonFunctions.deepCopy(p || {})
    c.propertyConditions = (c.propertyConditions || []).map((x: any) => ({ key: x.key ?? '', values: [...(x.values || [])] }))
    c.acceptedSources = [...(c.acceptedSources || [])]
    return c
}

const draft = ref<any>(copyOf(props.pattern))
const preview = ref<any>(null)
const previewedInput = ref<string>('')
const previewError = ref<string>('')
const previewing = ref(false)
const applying = ref(false)

watch(() => [props.show, props.pattern], () => {
    draft.value = copyOf(props.pattern)
    preview.value = null
    previewedInput.value = ''
    previewError.value = ''
})

const keyChoices = computed(() => keyOptions(props.keys?.keys))
const keyChoicesFor = (typed: string): string[] => keyChoices.value.filter(k => !typed || k.includes(typed))
const counts = computed(() => sourceCounts(props.keys?.keys, draft.value.propertyConditions.map((c: any) => c.key)))
const validation = computed(() => props.conditionsEditable ? validatePropertyDraft(draft.value) : null)

const countText = (source: PropertySource): string =>
    counts.value[source].map(c => `${c.key}: ${c.repositories} repositories`).join(', ')
const hasOuterSpace = (v: string): boolean => typeof v === 'string' && v.length > 0 && (v.startsWith(' ') || v.endsWith(' '))

function toggleSource (source: string, on: boolean): void {
    const rest = draft.value.acceptedSources.filter((s: string) => s !== source)
    draft.value.acceptedSources = on ? [...rest, source] : rest
}

function onShowUpdate (value: boolean): void {
    if (!value) emit('close')
}

async function runPreview (): Promise<any> {
    const input = toPatternInput(draft.value)
    previewError.value = ''
    previewing.value = true
    try {
        const fn = props.previewFn ?? defaultPreviewFn
        const result = await fn(input, props.orgUuid)
        preview.value = result
        previewedInput.value = JSON.stringify(input)
        return result
    } catch (e: any) {
        preview.value = null
        previewedInput.value = ''
        previewError.value = commonFunctions.extractGraphQLErrorMessage(e)
        throw e
    } finally {
        previewing.value = false
    }
}

/** The pattern Apply hands back: with read-only conditions, the original conditions and sources unchanged. */
function patternToApply (): any {
    if (props.conditionsEditable) return copyOf(draft.value)
    const original = copyOf(props.pattern)
    return {
        ...copyOf(draft.value),
        propertyConditions: original.propertyConditions,
        acceptedSources: original.acceptedSources
    }
}

async function apply (): Promise<void> {
    if (validation.value) return
    applying.value = true
    try {
        if (props.conditionsEditable && !identityAmongStored(draft.value, props.storedPatterns || [])) {
            let shown = preview.value
            if (!shown || previewedInput.value !== JSON.stringify(toPatternInput(draft.value))) {
                try {
                    shown = await runPreview()
                } catch (e) {
                    return
                }
            }
            const matches = shown.matches.length
            if (needsMatchCountConfirmation(matches, shown.componentsInScope) &&
                !(await props.confirmFn(matchCountQuestion(matches, shown.componentsInScope)))) {
                return
            }
        }
        emit('apply', patternToApply())
    } finally {
        applying.value = false
    }
}
</script>

<style scoped>
.caption { color: #666; font-size: 0.9em; }
.conditionRow { border: 1px solid #eee; border-radius: 4px; padding: 0.5rem; margin-bottom: 0.5rem; }
.valueRow { display: flex; flex-wrap: wrap; gap: 0.25rem; align-items: center; margin-bottom: 0.25rem; }
.spaceNote { flex-basis: 100%; color: #b26a00; font-size: 0.85em; }
.sourceRow { margin-bottom: 0.5rem; }
.trusts { color: #555; font-size: 0.9em; margin-left: 1.5rem; }
.counts { color: #333; font-size: 0.9em; margin-left: 1.5rem; }
.field { margin: 0.5rem 0; }
h4 { margin-top: 1rem; }
</style>
