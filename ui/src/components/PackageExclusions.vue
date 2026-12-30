<template>
    <div v-if="view || loadError" class="package-exclusions" data-testid="package-exclusions">
        <div>
            <strong>Package exclusions</strong>
            <span v-if="view" data-testid="package-exclusions-count">{{ ` (${entryCountText(view.exclusions.length)})` }}</span>
        </div>
        <div v-if="loadError" class="text-danger" data-testid="package-exclusions-load-error">{{ loadError }}</div>
        <template v-if="view">
            <n-alert v-if="view.dependencyTrackState === 'SHARED'" type="warning" :show-icon="false" data-testid="package-exclusions-state">{{ exclusionsStateText(view, usesInternal) }}</n-alert>
            <div v-else data-testid="package-exclusions-state">{{ exclusionsStateText(view, usesInternal) }}</div>
            <n-button size="small" :loading="opening" :disabled="opening" data-testid="open-package-exclusions" @click="open">{{ editable ? 'Edit' : 'Show' }}</n-button>
        </template>
        <!-- closed by its buttons only: a click beside it, or Escape in the confirmation, must not drop the edits -->
        <n-modal v-if="opened && view" show preset="card" title="Package exclusions" style="width: 820px; max-width: 95vw;"
            :mask-closable="false" :close-on-esc="false" :closable="false" :trap-focus="!saving">
            <div ref="editor" class="exclusions-editor" data-testid="package-exclusions-editor">
                <n-alert v-if="view.dependencyTrackState === 'SHARED'" type="warning" :show-icon="false" data-testid="editor-state">{{ exclusionsStateText(view, usesInternal) }}</n-alert>
                <div v-else data-testid="editor-state">{{ exclusionsStateText(view, usesInternal) }}</div>
                <div v-if="exclusionsIntro(view.dependencyTrackState)" data-testid="editor-intro">{{ exclusionsIntro(view.dependencyTrackState) }}</div>
                <div v-for="note in EXCLUSIONS_NOTES" :key="note" data-testid="editor-note">{{ note }}</div>
                <n-alert v-if="saveError" type="error" :show-icon="false" data-testid="save-error">
                    {{ saveError }}
                    <div v-if="isStaleRefusal(saveError)">
                        <n-button size="small" :loading="opening" :disabled="opening" data-testid="reload-exclusions" @click="open">Discard my changes and reload</n-button>
                        <span v-if="loadError" class="text-danger" data-testid="reload-error">{{ ' ' + loadError }}</span>
                    </div>
                </n-alert>
                <div v-if="!draft.length" data-testid="no-exclusions">No entries.</div>
                <div v-for="(e, n) in draft" :key="e.id" class="exclusion" data-testid="exclusion">
                    <div v-if="editable" class="exclusion-controls">
                        <n-select v-model:value="e.field" class="exclusion-field" :options="FIELD_OPTIONS" :disabled="saving" :aria-label="`Entry ${n + 1}: field`" data-testid="exclusion-field" />
                        <n-select v-model:value="e.match" class="exclusion-match" :options="MATCH_OPTIONS" :disabled="saving" :aria-label="`Entry ${n + 1}: match`" data-testid="exclusion-match" />
                        <n-input v-model:value="e.value" class="exclusion-value" :disabled="saving" :placeholder="e.field === 'NAMESPACE' ? '@acme' : 'widget'"
                            :input-props="{ 'aria-label': `Entry ${n + 1}: value`, autocapitalize: 'off', spellcheck: false }" data-testid="exclusion-value" />
                        <n-button :disabled="saving" :aria-label="`Remove entry ${n + 1}`" data-testid="remove-exclusion" @click="remove(e)">Remove</n-button>
                    </div>
                    <div v-else data-testid="exclusion-text">{{ entryText(e) }}</div>
                    <n-alert v-if="refusalOf(e)" type="error" :show-icon="false" data-testid="exclusion-refusal">{{ refusalOf(e) }}</n-alert>
                    <n-alert v-else-if="matchesOf(e)?.isWarning" type="warning" :show-icon="false" data-testid="exclusion-matches">{{ matchesOf(e)!.text }}</n-alert>
                    <div v-else-if="matchesOf(e)" class="text-muted" data-testid="exclusion-matches">{{ matchesOf(e)!.text }}</div>
                </div>
                <div v-if="counted && isSameList(counted, draft) && coveredText(counted)" data-testid="exclusions-covered">{{ coveredText(counted) }}</div>
                <div v-if="editable"><n-button size="small" :disabled="saving" data-testid="add-exclusion" @click="add">Add entry</n-button></div>
                <table class="exclusions-help" data-testid="exclusions-help">
                    <thead><tr><th>Private packages</th><th>What to enter</th></tr></thead>
                    <tbody>
                        <tr v-for="h in EXCLUSIONS_HELP" :key="h.packages">
                            <td v-for="(cell, c) in [h.packages, h.entry]" :key="c">
                                <template v-for="(part, p) in cell.split('`')" :key="p"><code v-if="p % 2">{{ part }}</code><template v-else>{{ part }}</template></template>
                            </td>
                        </tr>
                    </tbody>
                </table>
            </div>
            <template #footer>
                <n-space justify="end">
                    <n-button :disabled="saving" data-testid="close-exclusions" @click="opened = null">{{ editable ? 'Cancel' : 'Close' }}</n-button>
                    <n-button v-if="editable" type="primary" :loading="saving" :disabled="saving || opening || !isChanged" data-testid="save-exclusions" @click="save">Save</n-button>
                </n-space>
            </template>
        </n-modal>
    </div>
</template>

<script lang="ts" setup>
// The package exclusions of an organization, on the Dependency-Track card whatever scans the organization: the list can be
// entered before there is an internal Dependency-Track. The card says how far the list is on that instance; the entries, with
// what they do and cost, are in a window of their own. On a backend that does not have the list nothing is shown.
import { computed, nextTick, onMounted, ref, shallowRef, watch } from 'vue'
import { NAlert, NButton, NInput, NModal, NSelect, NSpace } from 'naive-ui'
import Swal from 'sweetalert2'
import { PARAGRAPHS } from '@/utils/confirmation'
import { graphqlRefusalText } from '@/utils/graphqlErrorText'
import { isSchemaDriftError } from '@/utils/graphqlDriftFallback'
import { previewPackageExclusions, readPackageExclusions, savePackageExclusions } from '@/utils/packageExclusionsApi'
import {
    EXCLUSIONS_HELP, EXCLUSIONS_NOTES, FIELD_OPTIONS, MATCH_OPTIONS, coveredText, entryCountText, entryRefusal, entryText, exclusionsIntro,
    exclusionsStateText, isSameList, isStaleRefusal, matchCountIn, matchesText, saveExclusionsText, type PackageExclusionInput, type PackageExclusions
} from '@/utils/packageExclusions'

const props = defineProps<{
    org: string
    /** Whether the user administers the organization; anybody else reads. */
    editable: boolean
    /** Whether the internal Dependency-Track scans the organization now. */
    usesInternal: boolean
    /** Counts how often the page read again how the organization is scanned: the list is then read again too. */
    follows?: number
}>()

interface DraftEntry extends PackageExclusionInput { id: number }

const view = shallowRef<PackageExclusions | null>(null)
const loadError = ref('')
const opening = ref(false)
/** The list the open window started from: a save names its revision, also when the card has read a later one. null while closed. */
const opened = shallowRef<PackageExclusions | null>(null)
const draft = ref<DraftEntry[]>([])
/** The answer the numbers beside the entries are from. */
const counted = shallowRef<PackageExclusions | null>(null)
const editor = ref<HTMLElement | null>(null)
const saving = ref(false)
const saveError = ref('')
/** Whether the last save was refused because of an entry; the entries then say what is wrong until they are corrected. */
const hasRefusedEntry = ref(false)
let ids = 0
let newestRead = 0

const inputs = (entries: PackageExclusionInput[]): PackageExclusionInput[] =>
    entries.map(({ field, match, value, effects }) => ({ field, match, value: value.trim(), effects: [...effects] }))
const isChanged = computed(() => !!opened.value && JSON.stringify(inputs(opened.value.exclusions)) !== JSON.stringify(inputs(draft.value)))

onMounted(load)
watch(() => props.follows, () => load())

/** Reads the list and answers it; undefined when it could not be read or a later read overtook it. */
async function load (): Promise<PackageExclusions | undefined> {
    const read = ++newestRead
    try {
        const answer = await readPackageExclusions(props.org)
        if (read !== newestRead) return
        view.value = answer
        loadError.value = ''
        return answer
    } catch (err) {
        if (read !== newestRead || isSchemaDriftError(err)) return
        console.error(err)
        loadError.value = 'Could not load the package exclusions.'
    }
}

/** Opens the window on what is stored now, or starts it anew; when the read fails it stays as it is. */
async function open () {
    opening.value = true
    const answer = await load()
    opening.value = false
    if (!answer) return
    opened.value = answer
    counted.value = answer
    draft.value = inputs(answer.exclusions).map(e => ({ ...e, id: ++ids }))
    saveError.value = ''
    hasRefusedEntry.value = false
}

function add () {
    draft.value.push({ id: ++ids, field: 'NAMESPACE', match: 'EXACT', value: '', effects: ['NO_OUTSIDE_LOOKUP'] })
}

function remove (entry: DraftEntry) {
    draft.value = draft.value.filter(e => e.id !== entry.id)
}

const refusalOf = (e: DraftEntry) => (hasRefusedEntry.value ? entryRefusal(e) : null)

/** Nothing for an entry that was typed since the packages were counted. */
function matchesOf (e: DraftEntry) {
    const count = counted.value ? matchCountIn(counted.value, e) : undefined
    return count === undefined ? null : matchesText(count, counted.value!.packageCount)
}

/** Asks with the numbers of the list as it would be, and saves it. */
async function save () {
    const from = opened.value!
    const list = inputs(draft.value)
    saveError.value = ''
    hasRefusedEntry.value = false
    saving.value = true
    try {
        const preview = await previewPackageExclusions(props.org, list)
        counted.value = preview
        // the window keeps the focus to itself until it has seen that a save is on its way
        await nextTick()
        const confirm = await Swal.fire({
            titleText: 'Save the package exclusions?',
            text: saveExclusionsText(preview, props.usesInternal),
            icon: 'warning',
            showCancelButton: true,
            confirmButtonText: 'Yes, save',
            customClass: PARAGRAPHS
        })
        if (!confirm.isConfirmed) return
        const saved = await savePackageExclusions(props.org, from.revision, list)
        // the answer of a read that is still on its way is older
        newestRead++
        view.value = saved
        loadError.value = ''
        opened.value = null
    } catch (err: any) {
        showRefusal(graphqlRefusalText(err), list)
    } finally {
        saving.value = false
    }
}

/** The server names no entry, so its text goes to the entries it is about, and above the list when it is about none. */
function showRefusal (text: string, list: PackageExclusionInput[]) {
    hasRefusedEntry.value = list.some(e => entryRefusal(e) === text)
    if (!hasRefusedEntry.value) saveError.value = text
    // Save stands below a list that can be longer than the window
    void nextTick(() => editor.value?.querySelector('[data-testid="save-error"], [data-testid="exclusion-refusal"]')?.scrollIntoView({ block: 'center' }))
    // what is typed stays until it is discarded
    if (isStaleRefusal(text)) void load()
}
</script>

<style scoped>
.package-exclusions {
    display: grid;
    grid-template-columns: minmax(0, 1fr);
    gap: 4px;
    justify-items: start;
    margin-top: 12px;
    overflow-wrap: anywhere;
}
.exclusions-editor {
    display: grid;
    grid-template-columns: minmax(0, 1fr);
    gap: 12px;
    overflow-wrap: anywhere;
}
.exclusion {
    display: grid;
    grid-template-columns: minmax(0, 1fr);
    gap: 4px;
}
.exclusion-controls {
    display: flex;
    flex-wrap: wrap;
    gap: 8px;
}
.exclusion-field, .exclusion-match {
    flex: none;
    width: 130px;
}
.exclusion-value {
    flex: 1 1 200px;
    min-width: 0;
}
.exclusions-help {
    border-collapse: collapse;
    font-size: 0.9em;
}
.exclusions-help th, .exclusions-help td {
    padding: 4px 8px;
    border: 1px solid #E5E7EB;
    text-align: left;
    vertical-align: top;
}
.exclusions-help th:first-child { width: 38%; }
</style>
