<template>
    <!-- closed by its buttons only: a click beside it, or Escape in the confirmation, must not drop the edits -->
    <n-modal show preset="card" :title="`License policy of ${stored.instanceName}`" style="width: 820px; max-width: 95vw;"
        :mask-closable="false" :close-on-esc="false" :closable="false" :trap-focus="!saving">
        <div class="editor" data-testid="license-policy-editor">
            <div v-if="shared" data-testid="shared-policy">{{ SHARED_EDITOR_HINT }}</div>
            <div>
                <strong>Enforcement</strong>
                <n-radio-group v-model:value="draft.status" class="choice" data-testid="policy-status">
                    <n-radio value="ACTIVE">Enforced</n-radio>
                    <n-radio value="INACTIVE">Not enforced</n-radio>
                </n-radio-group>
            </div>
            <div>
                <strong>Licenses that are not on the list</strong>
                <n-radio-group v-model:value="draft.unlistedLicenses" class="choice" data-testid="policy-unlisted">
                    <div>
                        <n-radio value="IGNORE">{{ UNLISTED_CHOICE.IGNORE }}</n-radio>
                        <span class="text-muted hint">{{ IGNORE_HINT }}</span>
                    </div>
                    <div>
                        <n-radio value="FLAG">{{ UNLISTED_CHOICE.FLAG }}</n-radio>
                        <span class="text-muted hint">{{ FLAG_HINT }}</span>
                    </div>
                </n-radio-group>
                <div class="text-muted hint">{{ ONE_VIOLATION_HINT }}</div>
            </div>
            <div>
                <div class="add-head">
                    <strong>Add license</strong>
                    <n-button size="small" :disabled="catalogueLoading || !!catalogueError || saving" data-testid="import-licenses" @click="fileInput?.click()">Import from file</n-button>
                    <input ref="fileInput" class="file-input" type="file" accept=".json,application/json" aria-label="License list file" tabindex="-1" data-testid="import-file" @change="importFile">
                </div>
                <div v-if="importError" class="text-danger hint" data-testid="import-error">{{ importError }}</div>
                <div v-if="imported" class="hint" data-testid="import-summary">{{ importSummary(imported) }}</div>
                <div class="add-row">
                    <n-select v-model:value="spdxId" filterable clearable placeholder="SPDX license id" :options="spdxOptions"
                        :loading="catalogueLoading" data-testid="spdx-select" />
                    <n-select v-model:value="spdxDisposition" class="disposition" :options="DISPOSITION_OPTIONS" data-testid="spdx-disposition" />
                    <n-button :disabled="!spdxId" data-testid="add-spdx" @click="addSpdx">Add</n-button>
                </div>
                <div v-if="catalogueError" class="text-danger hint" data-testid="catalogue-error">{{ catalogueError }}</div>
            </div>
            <div>
                <strong>Add license by name</strong>
                <div class="add-row">
                    <n-input v-model:value="licenseName" :maxlength="MAX_LICENSE_NAME_LENGTH" placeholder="License name"
                        data-testid="license-name" @keydown.enter.prevent="addName" />
                    <n-select v-model:value="nameDisposition" class="disposition" :options="DISPOSITION_OPTIONS" data-testid="name-disposition" />
                    <n-button :disabled="!trimmedName || nameListed" data-testid="add-name" @click="addName">Add</n-button>
                </div>
                <div v-if="nameListed" class="text-danger hint" data-testid="name-listed">This name is already on the list.</div>
                <div class="text-muted hint">{{ NAME_HINT }}</div>
                <div class="text-muted hint">{{ DENIED_WINS_HINT }}</div>
                <div class="text-muted hint">{{ EXCEPTION_HINT }} {{ EXCEPTION_ADVICE }}</div>
            </div>
            <LicensePolicyEntries :entries="draft.entries" :marks="marks" editable @dispose="dispose" @remove="remove" />
            <n-alert v-if="saveError" type="error" :show-icon="false" data-testid="save-error">
                {{ saveError }}
                <div v-if="refused">
                    <n-button size="small" :loading="reloading" :disabled="reloading" data-testid="reload-policy" @click="emit('reload')">Discard my changes and reload</n-button>
                    <span v-if="reloadError" class="text-danger" data-testid="reload-error">{{ ' ' + reloadError }}</span>
                </div>
            </n-alert>
        </div>
        <template #footer>
            <n-space justify="end">
                <n-button :disabled="saving" data-testid="cancel" @click="emit('close')">Cancel</n-button>
                <n-button type="primary" :loading="saving" :disabled="saving || reloading" data-testid="save" @click="save">Save</n-button>
            </n-space>
        </template>
    </n-modal>
</template>

<script lang="ts" setup>
// The license policy of one internal Dependency-Track, edited on a copy of what was stored when the editor opened. The
// save names that revision, so a change somebody else made meanwhile is refused by the server and not overwritten. The
// save of an organization also sends back the assignment it read, so it cannot land on another instance.
import { computed, nextTick, onMounted, reactive, ref } from 'vue'
import { NAlert, NButton, NInput, NModal, NRadio, NRadioGroup, NSelect, NSpace } from 'naive-ui'
import Swal from 'sweetalert2'
import { PARAGRAPHS } from '@/utils/confirmation'
import graphqlClient from '@/utils/graphql'
import { graphqlRefusalText } from '@/utils/graphqlErrorText'
import { DEPENDENCY_TRACK_INSTANCE_QUERY, type DependencyTrackInstance } from '@/utils/internalDtrack'
import {
    MAX_LICENSE_FILE_BYTES, NOT_A_LICENSE_FILE, importSummary, licenseKey, mergeLicenseFile, newlyAllowedIn, parseLicenseFile,
    type LicenseImport, type LicenseMarks
} from '@/utils/licenseImport'
import LicensePolicyEntries from './LicensePolicyEntries.vue'
import {
    DENIED_WINS_HINT, DISPOSITION_TEXT, EXCEPTION_ADVICE, EXCEPTION_HINT, FLAG_HINT, IGNORE_HINT,
    MAX_LICENSE_NAME_LENGTH, NAME_HINT, NOT_ASSIGNED_TEXT, ONE_VIOLATION_HINT, SAVE_DEPENDENCY_TRACK_LICENSE_POLICY,
    SAVE_INTERNAL_DTRACK_LICENSE_POLICY, SHARED_EDITOR_HINT, SPDX_LICENSE_CATALOGUE_QUERY, UNLISTED_CHOICE, confirmText, needsConfirmation,
    type InternalDtrackLicensePolicy, type LicenseDisposition, type LicenseEntryKind, type LicensePolicyContent, type LicensePolicyEntry, type PolicyChange
} from '@/utils/licensePolicy'

const props = defineProps<{
    initial: InternalDtrackLicensePolicy
    /** The organization whose administrator edits; without it the instance is saved by its name. */
    org?: string
    /** Whether to say that other organizations are concerned. */
    shared?: boolean
    reloading?: boolean
    reloadError?: string
}>()
const emit = defineEmits<{
    (e: 'close'): void
    (e: 'reload'): void
    (e: 'saved', view: InternalDtrackLicensePolicy): void
}>()

const DISPOSITION_OPTIONS = Object.entries(DISPOSITION_TEXT).map(([value, label]) => ({ value, label }))

// The page reads the policy again while the editor is open; the edits belong to the revision they started from.
const stored = props.initial
const draft = reactive<LicensePolicyContent>({
    status: stored.policy?.status ?? 'INACTIVE',
    unlistedLicenses: stored.policy?.unlistedLicenses ?? 'IGNORE',
    entries: (stored.policy?.entries ?? []).map(({ kind, value, disposition }) => ({ kind, value, disposition }))
})

const catalogue = ref<string[]>([])
const catalogueLoading = ref(true)
const catalogueError = ref('')
const spdxId = ref<string | null>(null)
const spdxDisposition = ref<LicenseDisposition>('DENIED')
const licenseName = ref('')
const nameDisposition = ref<LicenseDisposition>('DENIED')
const fileInput = ref<HTMLInputElement | null>(null)
/** what the last import did, and what is said beside entries until the editor closes */
const imported = ref<LicenseImport | null>(null)
const marks = ref<LicenseMarks>({})
const importError = ref('')
const saving = ref(false)
const saveError = ref('')
/** Whether the error is the answer to a save. */
const refused = ref(false)

const valuesOf = (kind: LicenseEntryKind) => new Set(draft.entries.filter(e => e.kind === kind).map(e => e.value))
const spdxOptions = computed(() => {
    const listed = valuesOf('SPDX')
    return catalogue.value.filter(id => !listed.has(id)).map(id => ({ label: id, value: id }))
})
const trimmedName = computed(() => licenseName.value.trim())
const nameListed = computed(() => valuesOf('NAME').has(trimmedName.value))

onMounted(async () => {
    try {
        const resp = await graphqlClient.query<{ spdxLicenseCatalogue: string[] }>({ query: SPDX_LICENSE_CATALOGUE_QUERY })
        catalogue.value = resp.data!.spdxLicenseCatalogue
    } catch (err: any) {
        console.error(err)
        catalogueError.value = 'Could not load the SPDX license ids.'
    } finally {
        catalogueLoading.value = false
    }
})

function addSpdx () {
    if (!spdxId.value) return
    draft.entries.unshift({ kind: 'SPDX', value: spdxId.value, disposition: spdxDisposition.value })
    spdxId.value = null
}

function addName () {
    if (!trimmedName.value || nameListed.value) return
    draft.entries.unshift({ kind: 'NAME', value: trimmedName.value, disposition: nameDisposition.value })
    licenseName.value = ''
}

function dispose (entry: LicensePolicyEntry, disposition: LicenseDisposition) {
    entry.disposition = disposition
}

function remove (entry: LicensePolicyEntry) {
    draft.entries = draft.entries.filter(e => e !== entry)
    // one that is added again by hand is not one of the import
    delete marks.value[licenseKey(entry)]
}

/** Merges a license list into the draft; nothing is sent, and a file that is none changes nothing. */
async function importFile (event: Event) {
    const input = event.target as HTMLInputElement
    const file = input.files?.[0]
    if (!file) return
    imported.value = null
    importError.value = ''
    const list = file.size <= MAX_LICENSE_FILE_BYTES ? parseLicenseFile(await file.text().catch(() => '')) : null
    // the same file can be chosen again after a correction
    input.value = ''
    if (!list) {
        importError.value = NOT_A_LICENSE_FILE
        return
    }
    const merged = mergeLicenseFile(draft, list, catalogue.value, stored.policy)
    draft.unlistedLicenses = merged.unlistedLicenses
    draft.entries = merged.entries
    marks.value = { ...marks.value, ...merged.marks }
    imported.value = merged
}

/**
 * The question before the save. For an organization it is composed from how its instance is used now, which can have
 * changed since the page was opened.
 */
async function question (change: PolicyChange): Promise<string> {
    if (!props.org) return confirmText(null, true, change)
    const resp = await graphqlClient.query<{ dependencyTrackInstance: DependencyTrackInstance }>({
        query: DEPENDENCY_TRACK_INSTANCE_QUERY,
        variables: { org: props.org },
        fetchPolicy: 'no-cache'
    })
    const instance = resp.data!.dependencyTrackInstance
    if (instance.assignment !== 'ASSIGNED') throw new Error(NOT_ASSIGNED_TEXT)
    return confirmText(instance.sharing, instance.mode === 'INTERNAL', change)
}

async function send (): Promise<InternalDtrackLicensePolicy> {
    const policy = { ...draft, expectedRevision: stored.revision }
    if (!props.org) {
        const resp = await graphqlClient.mutate<{ saveInternalDtrackLicensePolicy: InternalDtrackLicensePolicy }>({
            mutation: SAVE_INTERNAL_DTRACK_LICENSE_POLICY,
            variables: { name: stored.instanceName, policy },
            fetchPolicy: 'no-cache'
        })
        return resp.data!.saveInternalDtrackLicensePolicy
    }
    const resp = await graphqlClient.mutate<{ saveDependencyTrackLicensePolicy: InternalDtrackLicensePolicy }>({
        mutation: SAVE_DEPENDENCY_TRACK_LICENSE_POLICY,
        variables: { org: props.org, assignment: stored.assignment, policy },
        fetchPolicy: 'no-cache'
    })
    return resp.data!.saveDependencyTrackLicensePolicy
}

async function save () {
    saveError.value = ''
    refused.value = false
    saving.value = true
    try {
        const change = { isStricter: needsConfirmation(stored.policy, draft), newlyAllowed: newlyAllowedIn(draft, marks.value) }
        if (change.isStricter || change.newlyAllowed) {
            const text = await question(change)
            // the editor keeps the focus to itself until it has seen that a save is on its way
            await nextTick()
            const confirm = await Swal.fire({
                titleText: 'Change the license policy?',
                text,
                icon: 'warning',
                showCancelButton: true,
                confirmButtonText: 'Yes, save',
                customClass: PARAGRAPHS
            })
            if (!confirm.isConfirmed) return
        }
        refused.value = true
        emit('saved', await send())
    } catch (err: any) {
        saveError.value = graphqlRefusalText(err)
    } finally {
        saving.value = false
    }
}
</script>

<style scoped>
.editor {
    display: grid;
    /* on a phone the table scrolls and does not widen the editor */
    grid-template-columns: minmax(0, 1fr);
    gap: 16px;
}
.choice { display: block; }
.add-head {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: 8px 12px;
    margin-bottom: 4px;
}
/* the button opens it */
.file-input { display: none; }
.add-row {
    display: flex;
    gap: 8px;
}
.disposition {
    flex: none;
    width: 130px;
}
.hint { font-size: 0.85em; }
</style>
