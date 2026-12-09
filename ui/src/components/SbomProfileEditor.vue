<template>
    <div class="sbom-profile-editor">
        <n-spin :show="loading">
            <div v-if="loadError" data-testid="sbom-load-error" class="text-danger">{{ loadError }}</div>
            <n-alert v-if="!isWritable" type="default" class="sbom-alert">
                Read-only: changing SBOM profiles needs admin rights here.
            </n-alert>
            <n-alert v-if="builtInOnly" data-testid="sbom-built-in" type="info" class="sbom-alert">
                fda is the built-in FDA recipe. It cannot be changed.
                <template v-if="isWritable">To use other settings, save a copy under another name.
                    Saving a copy does not use it yet. {{ copyUseHint }}</template>
            </n-alert>
            <n-form label-placement="left" label-width="210" :disabled="formDisabled" size="small">
                <n-form-item v-if="createMode" label-for="sbom-name">
                    <template #label><FieldLabel label="Name" :tip="SBOM_FIELD_HELP.name" /></template>
                    <div class="sbom-name-block">
                        <n-input data-testid="sbom-name" :input-props="{ id: 'sbom-name' }" v-model:value="typedName"
                            placeholder="e.g. top-level" @blur="loadTyped" @update:value="scheduleTypedLoad" />
                        <div v-if="nameError && typedName" data-testid="sbom-name-error" class="text-danger">{{ nameError }}</div>
                        <div v-else-if="copyNameTaken" data-testid="sbom-name-taken" class="text-danger">This name is already in use: choose another name</div>
                    </div>
                </n-form-item>

                <template v-if="view && !copying">
                    <p v-if="!builtInOnly" data-testid="sbom-source" class="text-muted">{{ sourceLine }}</p>
                    <p v-else-if="view.stored" data-testid="sbom-source" class="text-muted">A profile of this name is saved for this {{ scopeWord }}: it is not used, and can be deleted.</p>
                    <p data-testid="sbom-effective" class="text-muted">{{ effectiveLine }}</p>
                    <n-alert v-if="view.parent?.status === 'CONFLICT'" data-testid="sbom-conflict" type="warning" class="sbom-alert">
                        {{ sourceLine }}
                    </n-alert>
                </template>

                <n-form-item v-if="showMode" label-for="sbom-mode">
                    <template #label><FieldLabel label="Mode" :tip="SBOM_FIELD_HELP.mode" /></template>
                    <div class="sbom-field">
                        <n-radio-group data-testid="sbom-mode" v-model:value="form.mode">
                            <n-radio v-for="o in modeOptions" :key="o.value" :value="o.value" :label="o.label" />
                        </n-radio-group>
                        <div v-if="createMode && !definingPerspectives.length" data-testid="sbom-follow-unavailable" class="text-muted">
                            {{ SBOM_FOLLOW_UNAVAILABLE }}
                        </div>
                    </div>
                </n-form-item>
                <n-form-item v-if="follows" label="Followed perspective" label-for="sbom-follow-perspective">
                    <n-select data-testid="sbom-follow-perspective" v-model:value="form.followedPerspective"
                        :options="followOptions" :filterable="false" placeholder="Choose one of this component's perspectives" />
                </n-form-item>

                <div v-if="!follows" data-testid="sbom-fields">
                    <n-form-item v-for="f in selectFields" :key="f.field" :label-for="f.testid">
                        <template #label><FieldLabel :label="f.label" :tip="SBOM_FIELD_HELP[f.field]" /></template>
                        <div class="sbom-field" :title="SBOM_FIELD_HELP[f.field]">
                            <n-select :data-testid="f.testid" v-model:value="(form as any)[f.field]" :options="f.options"
                                :multiple="f.multiple" :filterable="false" :disabled="f.disabled || formDisabled" />
                            <div v-if="f.field === 'supportMetadata' && injectionOff" data-testid="sbom-support-metadata-reason" class="text-muted">
                                The organization's support injection is off, so support metadata stays excluded.
                            </div>
                        </div>
                    </n-form-item>
                    <n-form-item label-for="sbom-description">
                        <template #label><FieldLabel label="Description" :tip="SBOM_FIELD_HELP.description" /></template>
                        <n-input data-testid="sbom-description" :input-props="{ id: 'sbom-description' }" v-model:value="form.description"
                            type="textarea" :maxlength="SBOM_DESCRIPTION_MAX" show-count :autosize="{ minRows: 1, maxRows: 4 }" />
                    </n-form-item>
                </div>
            </n-form>

            <n-space v-if="isWritable">
                <n-button v-if="builtInOnly" data-testid="sbom-copy" type="primary" :disabled="copyDisabled" @click="startCopy">
                    Save a copy under another name
                </n-button>
                <n-button v-else data-testid="sbom-save" type="primary" :loading="saving" :disabled="saveDisabled" @click="save">Save</n-button>
                <n-button v-if="!createMode && view?.stored" data-testid="sbom-delete" type="error" @click="remove">Delete</n-button>
                <n-button v-if="scope === 'ORGANIZATION' && effectiveName === SBOM_DEFAULT_NAME && !copying" data-testid="sbom-reset" @click="resetToDefaults">
                    Reset to built-in defaults
                </n-button>
            </n-space>
            <div v-if="isWritable && injectionOff && (builtInOnly || copying)" data-testid="sbom-copy-reason" class="text-muted">
                Turn on Support disclosure export first. A copy saved now would leave out support information.
            </div>
        </n-spin>
    </div>
</template>

<script setup lang="ts">
// The SBOM profile editor (task TEA-30, design 3.3.2): one name at one scope, in the shape of
// TeaProfileEditor -- the stored row, the effective resolution and the parent it pre-fills from in
// one read. Every field is an enum select with its tooltip. ReARM Pro's built-in `fda` is shown read
// only: a copy of it is saved under a name nothing uses yet. Errors show through the SweetAlert2
// object form with the server's text in `text` (design 3.8, D18).
import { computed, nextTick, onMounted, ref, watch } from 'vue'
import { NAlert, NButton, NForm, NFormItem, NInput, NRadio, NRadioGroup, NSelect, NSpace, NSpin } from 'naive-ui'
import Swal from 'sweetalert2'
import graphqlClient from '@/utils/graphql'
import profilesQueries from '@/utils/profilesQueries'
import { graphqlRefusalText } from '@/utils/graphqlErrorText'
import FieldLabel from './FieldLabel.vue'
import {
    Option, SbomProfileForm, SbomScope, SBOM_DEFAULT_NAME, SBOM_DEPENDENCY_DEPTH_OPTIONS, SBOM_DESCRIPTION_MAX, SBOM_FDA_NAME,
    SBOM_COMPONENT_SCOPE_OPTIONS, SBOM_EXCLUDED_COVERAGE_OPTIONS, SBOM_EXCLUDED_SCOPE_OPTIONS, SBOM_FIELD_HELP,
    SBOM_INTERNAL_METADATA_OPTIONS, SBOM_LOCAL_PATHS_OPTIONS, SBOM_MODE_OPTIONS, SBOM_PERSONAL_DATA_OPTIONS,
    SBOM_SOURCES_OPTIONS, SBOM_STRUCTURE_OPTIONS, SBOM_SUPPORT_METADATA_OPTIONS,
    SBOM_FOLLOW_UNAVAILABLE, SBOM_VULNERABILITY_DOCUMENTS_OPTIONS, sbomBuiltInDefaults, sbomEffectiveLine,
    sbomFormFromView, sbomNameError, sbomPerspectivesDefiningName, sbomProfileInput,
    sbomResetRecipe, sbomScopeWord, sbomSourceLine,
} from '@/utils/sbomProfile'
import { deleteSbomProfileConfirmed } from '@/utils/sbomProfileDelete'
import { isProEdition } from '@/utils/editionCapabilities'

const props = withDefaults(defineProps<{
    orgUuid: string
    scope: SbomScope
    objectUuid?: string | null
    objectName?: string | null
    objectIsProduct?: boolean
    name?: string | null
    isWritable?: boolean
    perspectiveOptions?: Option[]
    installationType?: string
    names?: Record<string, string>
}>(), {
    objectUuid: null,
    objectName: null,
    objectIsProduct: false,
    name: null,
    isWritable: false,
    perspectiveOptions: () => [],
    installationType: 'OSS',
    names: () => ({}),
})

const emit = defineEmits<{ (e: 'saved', profile: any): void, (e: 'removed', name: string): void, (e: 'cancel'): void }>()

const view = ref<any>(null)
// A new name at COMPONENT scope starts as an Override: the mode radio never opens with nothing chosen.
const form = ref<SbomProfileForm>({ ...sbomBuiltInDefaults(), mode: props.scope === 'COMPONENT' ? 'OVERRIDE' : null })
const typedName = ref('')
const loading = ref(false)
const saving = ref(false)
const loadError = ref<string | null>(null)

// The built-in fda's recipe is being saved under a new name: the form keeps it whatever name is typed.
const copying = ref(false)

const createMode = computed(() => !props.name || copying.value)
const builtInOnly = computed(() => props.name === SBOM_FDA_NAME && !copying.value && isProEdition(props.installationType))
const formDisabled = computed(() => !props.isWritable || builtInOnly.value)
const effectiveName = computed(() => createMode.value ? typedName.value.trim() : props.name ?? '')
const nameError = computed(() => createMode.value ? sbomNameError(typedName.value) : null)
const allNames = computed((): Record<string, string> => {
    const names: Record<string, string> = { ...props.names }
    for (const o of props.perspectiveOptions) names[o.value] = o.label
    for (const p of view.value?.parent?.conflictingPerspectives ?? []) names[p.uuid] = p.name
    for (const p of view.value?.effective?.conflictingPerspectives ?? []) names[p.uuid] = p.name
    return names
})
const showMode = computed(() => props.scope === 'COMPONENT' && isProEdition(props.installationType) && !builtInOnly.value)
const follows = computed(() => props.scope === 'COMPONENT' && form.value.mode === 'FOLLOW_PERSPECTIVE')
// Create mode offers Follow only where one of the component's perspectives defines the typed name,
// and lists only those; the edit of a stored name keeps every mode and every perspective.
const definingPerspectives = computed(() => sbomPerspectivesDefiningName(view.value))
const modeOptions = computed(() => !createMode.value || definingPerspectives.value.length
    ? SBOM_MODE_OPTIONS : SBOM_MODE_OPTIONS.filter(o => o.value !== 'FOLLOW_PERSPECTIVE'))
const followOptions = computed((): Option[] => !createMode.value ? props.perspectiveOptions
    : definingPerspectives.value.map(p => ({ value: p.uuid, label: allNames.value[p.uuid] || p.name || p.uuid })))
const injectionOff = computed(() => view.value?.supportInjection === 'DISABLED')
const sourceLine = computed(() => sbomSourceLine(view.value, allNames.value, effectiveName.value || SBOM_DEFAULT_NAME,
    scopeWord.value))
const effectiveLine = computed(() => sbomEffectiveLine(view.value?.effective, allNames.value, effectiveName.value))
const scopeWord = computed(() => sbomScopeWord(props.scope, props.objectIsProduct))
// A copy is stored at this scope, so it can be chosen only here and below.
const copyUseHint = computed(() => props.scope === 'ORGANIZATION'
    ? 'Choose it in the Regulatory settings of the organization, and of each product that has its own settings.'
    : 'Choose it in the Regulatory settings of this ' + scopeWord.value + '.')
// Any status but NOT_FOUND: a name of a higher scope or a built-in has nothing stored here, and the copy would replace it.
const copyNameTaken = computed(() => copying.value && Boolean(view.value) && view.value.effective?.status !== 'NOT_FOUND')
const copyDisabled = computed(() => !view.value || loading.value || Boolean(loadError.value) || injectionOff.value)
const saveDisabled = computed(() => Boolean(nameError.value) || !effectiveName.value || copyNameTaken.value
    || (copying.value && injectionOff.value))

const selectFields = computed(() => [
    { field: 'dependencyDepth', label: 'Dependency depth', testid: 'sbom-dependency-depth', options: SBOM_DEPENDENCY_DEPTH_OPTIONS, multiple: false, disabled: false },
    { field: 'componentScope', label: 'Component scope', testid: 'sbom-component-scope', options: SBOM_COMPONENT_SCOPE_OPTIONS, multiple: false, disabled: false },
    { field: 'structure', label: 'SBOM structure', testid: 'sbom-structure', options: SBOM_STRUCTURE_OPTIONS, multiple: false, disabled: false },
    { field: 'sources', label: 'SBOM sources', testid: 'sbom-sources', options: SBOM_SOURCES_OPTIONS, multiple: true, disabled: false },
    { field: 'excludedCoverage', label: 'Excluded coverage', testid: 'sbom-excluded-coverage', options: SBOM_EXCLUDED_COVERAGE_OPTIONS, multiple: true, disabled: false },
    { field: 'supportMetadata', label: 'Support metadata', testid: 'sbom-support-metadata', options: SBOM_SUPPORT_METADATA_OPTIONS, multiple: false, disabled: injectionOff.value },
    { field: 'internalMetadata', label: 'Internal metadata', testid: 'sbom-internal-metadata', options: SBOM_INTERNAL_METADATA_OPTIONS, multiple: false, disabled: false },
    { field: 'excludedScope', label: 'Excluded-scope components', testid: 'sbom-excluded-scope', options: SBOM_EXCLUDED_SCOPE_OPTIONS, multiple: false, disabled: false },
    { field: 'personalData', label: 'Personal data', testid: 'sbom-personal-data', options: SBOM_PERSONAL_DATA_OPTIONS, multiple: false, disabled: false },
    { field: 'localPaths', label: 'Local build paths', testid: 'sbom-local-paths', options: SBOM_LOCAL_PATHS_OPTIONS, multiple: false, disabled: false },
    { field: 'vulnerabilityDocuments', label: 'Vulnerability documents', testid: 'sbom-vulnerability-documents', options: SBOM_VULNERABILITY_DOCUMENTS_OPTIONS, multiple: false, disabled: true },
])

watch(injectionOff, (off) => { if (off && !copying.value) form.value.supportMetadata = 'EXCLUDE' })

// A Follow chosen in create mode falls back to Override once the typed name is one no perspective
// defines, and drops a followed perspective that no longer defines it.
watch(definingPerspectives, (defining) => {
    if (!createMode.value || props.scope !== 'COMPONENT' || form.value.mode !== 'FOLLOW_PERSPECTIVE') return
    if (!defining.length) {
        form.value.mode = 'OVERRIDE'
        form.value.followedPerspective = null
    } else if (form.value.followedPerspective && !defining.some(p => p.uuid === form.value.followedPerspective)) {
        form.value.followedPerspective = null
    }
})

// Only the newest read counts: one for an earlier name may answer last.
let lastLoad = 0

/** Whether the view of the name was read and is the newest. */
async function load (): Promise<boolean> {
    const thisLoad = ++lastLoad
    const name = effectiveName.value
    if (!name || (createMode.value && nameError.value)) {
        view.value = null
        loading.value = false
        return false
    }
    loading.value = true
    loadError.value = null
    try {
        const resp: any = await graphqlClient.query({
            query: profilesQueries.SbomProfileEditorViewGql,
            variables: { org: props.orgUuid, scope: props.scope, object: props.objectUuid, name },
            fetchPolicy: 'no-cache',
        })
        if (thisLoad !== lastLoad) return false
        view.value = resp.data.sbomProfileEditorView
        if (copying.value) return Boolean(view.value)
        form.value = sbomFormFromView(builtInOnly.value ? { parent: view.value?.effective } : view.value, props.scope)
        if (props.scope === 'COMPONENT' && props.installationType === 'OSS') form.value.mode = 'OVERRIDE'
        if (injectionOff.value) form.value.supportMetadata = 'EXCLUDE'
        return true
    } catch (err: any) {
        console.error(err)
        if (thisLoad === lastLoad) loadError.value = graphqlRefusalText(err)
        return false
    } finally {
        if (thisLoad === lastLoad) loading.value = false
    }
}

function startCopy () {
    copying.value = true
    typedName.value = ''
    view.value = null
}

// Create mode: the view follows the typed name, so the pre-fill and the source line do.
let typedTimer: ReturnType<typeof setTimeout> | null = null
function scheduleTypedLoad () {
    if (typedTimer) clearTimeout(typedTimer)
    typedTimer = setTimeout(loadTyped, 400)
}
function loadTyped () {
    if (typedTimer) clearTimeout(typedTimer)
    typedTimer = null
    // An invalid name clears the view (load answers null for it), so nothing follows a stale name.
    if (createMode.value) load()
}

async function save () {
    const name = effectiveName.value
    if (!name || nameError.value) return
    // A pending read of the typed name would make the read below stale.
    if (typedTimer) clearTimeout(typedTimer)
    typedTimer = null
    saving.value = true
    try {
        // The name may have been taken, or the export turned off, since it was typed.
        if (copying.value && (!await load() || saveDisabled.value || name !== effectiveName.value)) return
        const resp: any = await graphqlClient.mutate({
            mutation: profilesQueries.SaveSbomProfileGql,
            variables: { org: props.orgUuid, scope: props.scope, object: props.objectUuid, name,
                profile: sbomProfileInput(form.value, props.scope) },
        })
        const copied = copying.value
        copying.value = false
        if (copied) typedName.value = ''
        emit('saved', resp.data.saveSbomProfile)
        // A saved copy is opened by the host under its own name, which loads it; a host that keeps the
        // name gets the view of that name again.
        await nextTick()
        if (!copied || props.name === SBOM_FDA_NAME) await load()
    } catch (err: any) {
        console.error(err)
        Swal.fire({ title: 'Error!', text: graphqlRefusalText(err), icon: 'error' })
    } finally {
        saving.value = false
    }
}

async function remove () {
    const name = effectiveName.value
    const outcome = await deleteSbomProfileConfirmed(graphqlClient, { orgUuid: props.orgUuid, scope: props.scope,
        objectUuid: props.objectUuid, name, scopeWord: scopeWord.value, installationType: props.installationType })
    if (outcome !== 'deleted') return
    emit('removed', name)
    await load()
}

// Resets `default` to the built-in the parent resolves, or to the built-in defaults; mode,
// followed perspective and description stay as they are.
function resetToDefaults () {
    form.value = { ...form.value, ...sbomResetRecipe(view.value) }
    if (injectionOff.value) form.value.supportMetadata = 'EXCLUDE'
}

onMounted(load)
watch(() => [props.orgUuid, props.scope, props.objectUuid, props.name], () => {
    copying.value = false
    load()
})

defineExpose({ load })
</script>

<style scoped>
.sbom-alert {
    margin-bottom: 0.75rem;
}
.sbom-field, .sbom-name-block {
    width: 100%;
}
</style>
