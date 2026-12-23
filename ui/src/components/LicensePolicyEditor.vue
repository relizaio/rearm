<template>
    <!-- closed by its buttons only: a click beside it, or Escape in the confirmation, must not drop the edits -->
    <n-modal show preset="card" :title="`License policy of ${stored.instanceName}`" style="width: 820px; max-width: 95vw;"
        :mask-closable="false" :close-on-esc="false" :closable="false" :trap-focus="!saving">
        <div class="editor" data-testid="license-policy-editor">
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
                <strong>Add license</strong>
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
            <LicensePolicyEntries :entries="draft.entries" editable @dispose="dispose" @remove="remove" />
            <n-alert v-if="saveError" type="error" :show-icon="false" data-testid="save-error">{{ saveError }}</n-alert>
        </div>
        <template #footer>
            <n-space justify="end">
                <n-button :disabled="saving" data-testid="cancel" @click="emit('close')">Cancel</n-button>
                <n-button type="primary" :loading="saving" :disabled="saving" data-testid="save" @click="save">Save</n-button>
            </n-space>
        </template>
    </n-modal>
</template>

<script lang="ts" setup>
// The license policy of one internal Dependency-Track, edited on a copy of what was stored when the editor opened. The
// save names that revision, so a change somebody else made meanwhile is refused by the server and not overwritten.
import { computed, nextTick, onMounted, reactive, ref } from 'vue'
import { NAlert, NButton, NInput, NModal, NRadio, NRadioGroup, NSelect, NSpace } from 'naive-ui'
import Swal from 'sweetalert2'
import graphqlClient from '@/utils/graphql'
import { graphqlRefusalText } from '@/utils/graphqlErrorText'
import LicensePolicyEntries from './LicensePolicyEntries.vue'
import {
    CONFIRM_TEXT, DENIED_WINS_HINT, DISPOSITION_TEXT, EXCEPTION_ADVICE, EXCEPTION_HINT, FLAG_HINT, IGNORE_HINT,
    MAX_LICENSE_NAME_LENGTH, NAME_HINT, ONE_VIOLATION_HINT, SAVE_INTERNAL_DTRACK_LICENSE_POLICY, SPDX_LICENSE_CATALOGUE_QUERY,
    UNLISTED_CHOICE, needsConfirmation,
    type InternalDtrackLicensePolicy, type LicenseDisposition, type LicenseEntryKind, type LicensePolicyContent, type LicensePolicyEntry
} from '@/utils/licensePolicy'

const props = defineProps<{ initial: InternalDtrackLicensePolicy }>()
const emit = defineEmits<{
    (e: 'close'): void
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
const saving = ref(false)
const saveError = ref('')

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
}

async function save () {
    saveError.value = ''
    saving.value = true
    try {
        if (needsConfirmation(stored.policy, draft)) {
            // the editor keeps the focus to itself until it has seen that a save is on its way
            await nextTick()
            const confirm = await Swal.fire({
                titleText: 'Change the license policy?',
                text: CONFIRM_TEXT,
                icon: 'warning',
                showCancelButton: true,
                confirmButtonText: 'Yes, save'
            })
            if (!confirm.isConfirmed) return
        }
        const resp = await graphqlClient.mutate<{ saveInternalDtrackLicensePolicy: InternalDtrackLicensePolicy }>({
            mutation: SAVE_INTERNAL_DTRACK_LICENSE_POLICY,
            variables: { name: stored.instanceName, policy: { ...draft, expectedRevision: stored.revision } },
            fetchPolicy: 'no-cache'
        })
        emit('saved', resp.data!.saveInternalDtrackLicensePolicy)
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
    gap: 16px;
}
.choice { display: block; }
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
