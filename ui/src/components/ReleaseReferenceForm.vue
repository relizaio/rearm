<template>
    <div class="release-reference-form" data-testid="reference-form">
        <n-form label-placement="top" :show-feedback="false">
            <n-form-item v-if="!branchMode" label="Type">
                <n-radio-group :value="type" name="referenceType" data-testid="reference-type" @update:value="onType">
                    <n-radio v-for="o in REFERENCE_TYPE_OPTIONS" :key="o.value" :value="o.value" :label="o.label" />
                </n-radio-group>
            </n-form-item>
            <n-form-item label="Target">
                <div class="reference-target">
                    <n-radio-group :value="targetKind" name="referenceTargetKind" data-testid="reference-target-kind" @update:value="onTargetKind">
                        <n-radio v-for="o in TARGET_KIND_OPTIONS" :key="o.value" :value="o.value" :label="o.label" />
                    </n-radio-group>
                    <n-select
                        :value="targetComponent"
                        :options="componentOptions"
                        filterable
                        placeholder="Choose the target"
                        data-testid="reference-target-component"
                        @update:value="onTargetComponent"
                    />
                </div>
            </n-form-item>
            <n-form-item v-if="branchMode" label="Follows the newest release that has reached">
                <n-select
                    :value="minLifecycle"
                    :options="MIN_LIFECYCLE_OPTIONS"
                    data-testid="reference-min-lifecycle"
                    @update:value="(v: string) => { minLifecycle = v }"
                />
            </n-form-item>
            <n-form-item v-if="type !== ReferenceType.DERIVED_FROM" label="Target mode">
                <n-radio-group :value="mode" name="referenceTargetMode" data-testid="reference-mode" @update:value="onMode">
                    <n-radio v-for="o in TARGET_MODE_OPTIONS" :key="o.value" :value="o.value" :label="o.label" />
                </n-radio-group>
            </n-form-item>
            <template v-if="sentMode === TargetMode.PIN">
                <n-form-item label="Branch">
                    <n-select
                        :value="branch"
                        :options="branchOptions"
                        :disabled="!targetComponent"
                        filterable
                        placeholder="Choose a branch"
                        data-testid="reference-branch"
                        @update:value="onBranch"
                    />
                </n-form-item>
                <n-form-item label="Release">
                    <n-select
                        :value="targetRelease"
                        :options="candidates"
                        :disabled="!branch && !targetRelease"
                        :loading="candidatesLoading"
                        filterable
                        placeholder="Choose a release"
                        data-testid="reference-release"
                        @update:value="(v: string) => { targetRelease = v }"
                    />
                </n-form-item>
            </template>
            <n-form-item v-else label="Version range">
                <div class="reference-range-field">
                    <n-input
                        :value="targetRange"
                        :maxlength="RANGE_MAX_LENGTH"
                        :placeholder="RANGE_EXAMPLE_BOUNDED"
                        data-testid="reference-range-input"
                        @update:value="(v: string) => { targetRange = v }"
                    />
                    <p class="reference-range-help" data-testid="reference-range-help">
                        <template v-for="(part, i) in RANGE_HELP_PARTS" :key="i"><code v-if="i % 2 === 1">{{ part }}</code><span v-else>{{ part }}</span></template>
                    </p>
                    <n-space size="small">
                        <n-button size="tiny" data-testid="reference-range-example-bounded" @click="targetRange = RANGE_EXAMPLE_BOUNDED">{{ RANGE_EXAMPLE_BOUNDED }}</n-button>
                        <n-button size="tiny" data-testid="reference-range-example-standing" @click="targetRange = RANGE_EXAMPLE_STANDING">{{ RANGE_EXAMPLE_STANDING }}</n-button>
                    </n-space>
                </div>
            </n-form-item>
            <n-form-item label="Note">
                <n-input
                    type="textarea"
                    :value="note"
                    :maxlength="NOTE_MAX_LENGTH"
                    show-count
                    placeholder="Optional"
                    data-testid="reference-note"
                    @update:value="(v: string) => { note = v }"
                />
            </n-form-item>
        </n-form>
        <n-alert v-if="replaced" type="info" :show-icon="false" data-testid="reference-replace-notice">{{ branchMode ? branchReplaceNotice(replaced) : replaceNotice(replaced) }}</n-alert>
        <n-alert v-if="error !== null" type="error" :show-icon="false" data-testid="reference-form-error">{{ error }}</n-alert>
        <div class="reference-form-actions">
            <n-button type="primary" :disabled="!submittable" :loading="pending" data-testid="reference-submit" @click="submit">
                {{ replaced ? (branchMode ? 'Replace link' : 'Replace range') : 'Add link' }}
            </n-button>
        </div>
    </div>
</template>

<script lang="ts" setup>
// The add form of the References tab (TPF-333, design TPF-308 3.6). A new form at every opening: its
// first state comes from the preset and from nothing else. Changing the target kind or the target
// clears the branch, the release and the candidates; the candidates request has its own run number,
// so the releases of a branch chosen earlier never appear under the branch chosen now. The server
// decides every rule; a refusal is shown as it comes and the form keeps its input.
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useStore } from 'vuex'
import { NAlert, NButton, NForm, NFormItem, NInput, NRadio, NRadioGroup, NSelect, NSpace } from 'naive-ui'
import graphqlClient from '@/utils/graphql'
import graphqlQueries from '@/utils/graphqlQueries'
import {
    DEFAULT_MIN_LIFECYCLE, MIN_LIFECYCLE_OPTIONS, NOTE_MAX_LENGTH, PIN_CANDIDATES_LIMIT, RANGE_EXAMPLE_BOUNDED, RANGE_EXAMPLE_STANDING, RANGE_HELP, RANGE_MAX_LENGTH,
    REFERENCE_TYPE_OPTIONS, ReferenceType, STALE_REASONS, TARGET_KIND_OPTIONS, TARGET_MODE_OPTIONS, TargetKind, TargetMode,
    branchReplaceNotice, canSubmit, createInput, effectiveMode, pinCandidateOptions, plainText, refusalOf, replaceNotice, replacedLink, targetOptions,
    type ReferenceForm, type RefLink, type TargetKindName
} from '@/utils/releaseReferences'

const props = defineProps<{
    orgUuid: string
    sourceRelease?: string
    /** A branch form (the page of a branch or feature set) makes a link that follows the branch. */
    sourceBranch?: string | null
    sourceComponent: any
    outgoing: RefLink[]
    preset?: {
        targetComponent: { uuid: string, type?: string | null }
        targetRange: string
        targetRelease?: { uuid: string, version?: string | null } | null
        minLifecycle?: string | null
    } | null
}>()
const emit = defineEmits<{ (e: 'saved'): void, (e: 'stale'): void }>()

const store = useStore()
const RANGE_HELP_PARTS = RANGE_HELP.split('`')

const preset = props.preset ?? null
const branchMode = computed(() => !!props.sourceBranch)
const minLifecycle = ref<string>(preset?.minLifecycle || DEFAULT_MIN_LIFECYCLE)
const type = ref<string>(ReferenceType.DESCRIBES)
const targetKind = ref<TargetKindName>(preset?.targetComponent?.type === TargetKind.PRODUCT ? TargetKind.PRODUCT : TargetKind.COMPONENT)
const targetComponent = ref<string | null>(preset?.targetComponent?.uuid ?? null)
// A preset with a pinned release (Change of a branch link that pins one) shows that release as the only
// choice until another branch is picked; a preset with a range is a range.
const presetPin = preset?.targetRelease ?? null
const mode = ref<string>(preset && !presetPin ? TargetMode.RANGE : TargetMode.PIN)
const branch = ref<string | null>(null)
const targetRelease = ref<string | null>(presetPin?.uuid ?? null)
const targetRange = ref<string>(preset?.targetRange ?? '')
const note = ref<string>('')
const candidates = ref<Array<{ label: string, value: string }>>(
    presetPin ? [{ label: plainText(presetPin.version), value: presetPin.uuid }] : [])
const candidatesLoading = ref(false)
const pending = ref(false)
const error = ref<string | null>(null)

let candidatesRun = 0
let unmounted = false

const sentMode = computed(() => effectiveMode({ type: type.value, mode: mode.value }))
const form = computed<ReferenceForm>(() => ({
    sourceRelease: props.sourceRelease ?? '',
    sourceBranch: props.sourceBranch ?? null,
    minLifecycle: props.sourceBranch ? minLifecycle.value : null,
    type: type.value,
    targetComponent: targetComponent.value,
    mode: mode.value,
    targetRelease: targetRelease.value,
    targetRange: targetRange.value,
    note: note.value
}))
const replaced = computed(() => replacedLink({ ...form.value, mode: sentMode.value }, props.outgoing))
const submittable = computed(() => canSubmit(form.value) && !pending.value)

const componentOptions = computed(() => {
    const rows = targetKind.value === TargetKind.PRODUCT
        ? store.getters.productsOfOrg(props.orgUuid)
        : store.getters.componentsOfOrg(props.orgUuid)
    return targetOptions(rows, props.orgUuid, type.value, props.sourceComponent?.uuid)
})
const branchOptions = computed(() => {
    if (!targetComponent.value) return []
    const rows = store.getters.branchesOfComponent(targetComponent.value) || []
    return rows.map((b: any) => ({ label: plainText(b.name), value: b.uuid }))
})

function fetchTargets (): void {
    const action = targetKind.value === TargetKind.PRODUCT ? 'fetchProducts' : 'fetchComponents'
    Promise.resolve(store.dispatch(action, props.orgUuid)).catch((e: unknown) => console.error(e))
}
function fetchBranches (componentUuid: string): void {
    Promise.resolve(store.dispatch('fetchBranches', componentUuid)).catch((e: unknown) => console.error(e))
}

function clearBranch (): void {
    candidatesRun += 1
    branch.value = null
    targetRelease.value = null
    candidates.value = []
    candidatesLoading.value = false
}
function clearTarget (): void {
    targetComponent.value = null
    clearBranch()
}

function onType (value: string): void {
    type.value = value
    if (value === ReferenceType.DESCRIBES && targetComponent.value && targetComponent.value === props.sourceComponent?.uuid) {
        clearTarget()
    }
}
function onTargetKind (value: TargetKindName): void {
    if (value === targetKind.value) return
    targetKind.value = value
    clearTarget()
    fetchTargets()
}
function onTargetComponent (value: string | null): void {
    targetComponent.value = value
    clearBranch()
    if (value) fetchBranches(value)
}
function onMode (value: string): void {
    mode.value = value
}
async function onBranch (value: string | null): Promise<void> {
    clearBranch()
    branch.value = value
    if (!value) return
    const mine = candidatesRun
    candidatesLoading.value = true
    try {
        const res: any = await graphqlClient.query({
            query: graphqlQueries.ReleaseReferencePinCandidatesGql,
            variables: { branchUuid: value, numRecords: PIN_CANDIDATES_LIMIT },
            fetchPolicy: 'no-cache'
        })
        if (unmounted || mine !== candidatesRun) return
        candidates.value = pinCandidateOptions(res?.data?.releases)
    } catch (err) {
        if (unmounted || mine !== candidatesRun) return
        error.value = refusalOf(err).text
    } finally {
        if (!unmounted && mine === candidatesRun) candidatesLoading.value = false
    }
}

async function submit (): Promise<void> {
    if (!canSubmit(form.value) || pending.value) return
    pending.value = true
    error.value = null
    try {
        await graphqlClient.mutate({
            mutation: graphqlQueries.CreateReleaseReferenceGql,
            variables: { input: createInput(form.value, props.outgoing) }
        })
        if (!unmounted) emit('saved')
    } catch (err) {
        if (unmounted) return
        const refusal = refusalOf(err)
        error.value = refusal.text
        if (refusal.reason !== null && STALE_REASONS.includes(refusal.reason)) emit('stale')
    } finally {
        if (!unmounted) pending.value = false
    }
}

onMounted(() => {
    fetchTargets()
    if (targetComponent.value) fetchBranches(targetComponent.value)
})
onBeforeUnmount(() => {
    unmounted = true
    candidatesRun += 1
})

defineExpose({ submit })
</script>

<style scoped>
.reference-target {
    display: flex;
    flex-direction: column;
    gap: 8px;
    width: 100%;
}
.reference-range-field {
    width: 100%;
}
.reference-range-help {
    font-size: 12px;
    margin: 6px 0;
}
.reference-form-actions {
    margin-top: 12px;
    display: flex;
    justify-content: flex-end;
}
</style>
