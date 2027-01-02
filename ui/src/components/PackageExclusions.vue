<template>
    <div v-if="view || loadError" class="package-exclusions" data-testid="package-exclusions">
        <div>
            <strong>Package exclusions</strong>
            <span v-if="view && patternView !== undefined" data-testid="package-exclusions-count">{{ ` (${entryCountText(view.exclusions.length + (patternView?.patterns.length ?? 0))})` }}</span>
        </div>
        <div v-if="loadError" class="text-danger" data-testid="package-exclusions-load-error">{{ loadError }}</div>
        <template v-if="view">
            <n-alert v-if="view.dependencyTrackState === 'SHARED'" type="warning" :show-icon="false" data-testid="package-exclusions-state">{{ exclusionsStateText(view, usesInternal) }}</n-alert>
            <div v-else data-testid="package-exclusions-state">{{ exclusionsStateText(view, usesInternal) }}</div>
            <div ref="opener"><n-button size="small" :loading="opening" :disabled="opening" data-testid="open-package-exclusions" @click="open">{{ editable ? 'Edit' : 'Show' }}</n-button></div>
        </template>
        <!-- closed by its buttons only: a click beside it, or Escape in the confirmation, must not drop the edits -->
        <n-modal v-if="opened && view" show preset="card" title="Package exclusions" style="width: 820px; max-width: 95vw;"
            :mask-closable="false" :close-on-esc="false" :closable="false" :trap-focus="!asking" @after-enter="scrollToRefusal">
            <div ref="editor" class="exclusions-editor" data-testid="package-exclusions-editor">
                <n-alert v-if="saveError" type="error" :show-icon="false" data-testid="save-error">
                    {{ saveError }}
                    <div v-if="canReload">
                        <n-button size="small" :loading="opening" :disabled="opening" data-testid="reload-exclusions" @click="open">Discard my changes and reload</n-button>
                        <span v-if="loadError" class="text-danger" data-testid="reload-error">{{ ' ' + loadError }}</span>
                    </div>
                </n-alert>
                <h3 v-if="openedPatterns" class="exclusions-part" data-testid="exclusions-part">Entries by namespace or name, for the internal Dependency-Track</h3>
                <n-alert v-if="view.dependencyTrackState === 'SHARED'" type="warning" :show-icon="false" data-testid="editor-state">{{ exclusionsStateText(view, usesInternal) }}</n-alert>
                <div v-else data-testid="editor-state">{{ exclusionsStateText(view, usesInternal) }}</div>
                <div v-if="exclusionsIntro(view.dependencyTrackState)" data-testid="editor-intro">{{ exclusionsIntro(view.dependencyTrackState) }}</div>
                <div v-for="note in exclusionsNotes(view.dependencyTrackState, !!openedPatterns)" :key="note" data-testid="editor-note">{{ note }}</div>
                <div v-if="!draft.length" data-testid="no-exclusions">No entries by namespace or name.</div>
                <div v-for="(e, n) in draft" :key="e.id" class="exclusion" data-testid="exclusion">
                    <div v-if="editable" class="exclusion-controls">
                        <n-select v-model:value="e.field" class="exclusion-field" :options="FIELD_OPTIONS" :disabled="saving" :aria-label="`Entry ${n + 1}: field`" data-testid="exclusion-field" />
                        <n-select v-model:value="e.match" class="exclusion-match" :options="MATCH_OPTIONS" :disabled="saving" :aria-label="`Entry ${n + 1}: match`" data-testid="exclusion-match" />
                        <n-input v-model:value="e.value" class="exclusion-value" :disabled="saving" :placeholder="e.field === 'NAMESPACE' ? '@acme' : 'widget'"
                            :input-props="{ 'aria-label': `Entry ${n + 1}: value`, autocapitalize: 'off', spellcheck: false }" data-testid="exclusion-value" />
                        <n-button :disabled="saving" :aria-label="`Remove entry ${n + 1}`" data-testid="remove-exclusion" @click="remove(e)">Remove</n-button>
                    </div>
                    <div v-else data-testid="exclusion-text">{{ entryText(e) }}</div>
                    <div v-if="openedPatterns" data-testid="exclusion-acts-on">{{ nameEntryEffect(view.dependencyTrackState) }}</div>
                    <n-alert v-if="refusalOf(e)" type="error" :show-icon="false" data-testid="exclusion-refusal">{{ refusalOf(e) }}</n-alert>
                    <n-alert v-else-if="matchesOf(e)?.isWarning" type="warning" :show-icon="false" data-testid="exclusion-matches">{{ matchesOf(e)!.text }}</n-alert>
                    <div v-else-if="matchesOf(e)" class="text-muted" data-testid="exclusion-matches">{{ matchesOf(e)!.text }}</div>
                </div>
                <div v-if="counted && isSameList(counted, draft) && coveredText(counted)" data-testid="exclusions-covered">{{ coveredText(counted) }}</div>
                <div v-if="editable"><n-button size="small" :disabled="saving" :aria-label="openedPatterns ? 'Add entry by namespace or name' : undefined" data-testid="add-exclusion" @click="add">Add entry</n-button></div>
                <PackageExclusionProposals v-if="editable && openedPatterns" :org="org" :state="view.dependencyTrackState" :uses-internal="usesInternal" :entries="inputs(draft)"
                    :disabled="saving" @accept="e => draft.push({ ...e, id: ++ids })" />
                <table class="exclusions-help" data-testid="exclusions-help">
                    <thead><tr><th>Private packages</th><th>What to enter</th></tr></thead>
                    <tbody>
                        <tr v-for="h in EXCLUSIONS_HELP" :key="h.packages">
                            <td v-for="(cell, c) in [h.packages, h.entry]" :key="c"><CodeText :text="cell" /></td>
                        </tr>
                    </tbody>
                </table>
                <template v-if="openedPatterns">
                    <h3 class="exclusions-part" data-testid="exclusions-part">Entries by package URL, for enrichment{{ withRegistryHashes ? ', registry hashes' : '' }} and license violations</h3>
                    <PackagePatternEntries v-model:entries="patternDraft" :view="openedPatterns" :counted="countedPatterns" :editable="editable" :disabled="saving"
                        :with-registry-hashes="withRegistryHashes" />
                    <div v-if="editable"><n-button size="small" :disabled="saving" aria-label="Add entry by package URL" data-testid="add-pattern" @click="addPattern">Add entry</n-button></div>
                </template>
            </div>
            <template #footer>
                <n-space justify="end">
                    <n-button :disabled="saving" data-testid="close-exclusions" @click="close">{{ editable ? 'Cancel' : 'Close' }}</n-button>
                    <n-button v-if="editable" type="primary" :loading="saving" :disabled="saving || opening || !(isChanged || arePatternsChanged)" data-testid="save-exclusions" @click="save">Save</n-button>
                </n-space>
            </template>
        </n-modal>
    </div>
</template>

<script lang="ts" setup>
// The package exclusions of an organization, on the Dependency-Track card whatever scans the organization: the list can be
// entered before there is an internal Dependency-Track. The card says how far the list is on that instance; the entries, with
// what they do and cost, are in a window of their own. On a backend that does not have the list nothing is shown.
//
// The window has two kinds of entries, which the server keeps and saves apart: by namespace or name, for the internal
// Dependency-Track, and by package URL, for enrichment, registry hashes and license violations. A backend that knows only the
// first kind has the window without the second.
import { computed, nextTick, onMounted, ref, shallowRef, watch } from 'vue'
import { NAlert, NButton, NInput, NModal, NSelect, NSpace } from 'naive-ui'
import Swal from 'sweetalert2'
import { PARAGRAPHS, joinParagraphs } from '@/utils/confirmation'
import { graphqlRefusalText } from '@/utils/graphqlErrorText'
import { isSchemaDriftError } from '@/utils/graphqlDriftFallback'
import {
    previewPackageExclusions, previewPackagePatterns, readPackageExclusions, readPackagePatterns, savePackageExclusions, savePackagePatterns
} from '@/utils/packageExclusionsApi'
import {
    EXCLUSIONS_HELP, FIELD_OPTIONS, MATCH_OPTIONS, coveredText, entryCountText, entryRefusal, entryText, exclusionsIntro, exclusionsNotes,
    exclusionsStateText, isSameList, isStaleRefusal, matchCountIn, matchesText, nameEntryEffect, saveExclusionsText, type PackageExclusionInput,
    type PackageExclusions
} from '@/utils/packageExclusions'
import {
    effectsOffered, hasRegistryHashEntry, isEffectOpen, isUnknownSave, patternAsSent, patternInputs, patternRefusal, savePatternsText, type DraftPattern,
    type PackagePatterns
} from '@/utils/packagePatterns'
import CodeText from './CodeText.vue'
import PackageExclusionProposals from './PackageExclusionProposals.vue'
import PackagePatternEntries from './PackagePatternEntries.vue'

const props = defineProps<{
    org: string
    /** Whether the user administers the organization; anybody else reads. */
    editable: boolean
    /** Whether the internal Dependency-Track scans the organization now; true also while that is not known. */
    usesInternal: boolean
    /** Whether this edition has registry hash lookups. */
    hasRegistryHashes?: boolean
    /** Counts how often the page read again how the organization is scanned or enriched: the list is then read again too. */
    follows?: number
}>()

interface DraftEntry extends PackageExclusionInput { id: number }
interface Lists { names: PackageExclusions, patterns: PackagePatterns | null }

const view = shallowRef<PackageExclusions | null>(null)
/** The entries by package URL; null from a backend without them, undefined while they are not read. */
const patternView = shallowRef<PackagePatterns | null | undefined>()
const loadError = ref('')
const opening = ref(false)
/** The lists the open window started from: a save names their revisions, also when the card has read later ones. null while closed. */
const opened = shallowRef<PackageExclusions | null>(null)
const openedPatterns = shallowRef<PackagePatterns | null>(null)
const draft = ref<DraftEntry[]>([])
const patternDraft = ref<DraftPattern[]>([])
/** The answers the numbers beside the entries are from. */
const counted = shallowRef<PackageExclusions | null>(null)
const countedPatterns = shallowRef<PackagePatterns | null>(null)
const editor = ref<HTMLElement | null>(null)
const opener = ref<HTMLElement | null>(null)
const saving = ref(false)
/** While the question is open, which takes the focus. The window builds its content anew when this changes, so it is not the whole save. */
const asking = ref(false)
const saveError = ref('')
/** Whether what is stored can differ from what the window started from. */
const canReload = ref(false)
/** Whether the last save was refused because of an entry; the entries then say what is wrong until they are corrected. */
const hasRefusedEntry = ref(false)
let ids = 0
let newestRead = 0

const inputs = (entries: PackageExclusionInput[]): PackageExclusionInput[] =>
    entries.map(({ field, match, value, effects }) => ({ field, match, value: value.trim(), effects: [...effects] }))
const isChanged = computed(() => !!opened.value && JSON.stringify(inputs(opened.value.exclusions)) !== JSON.stringify(inputs(draft.value)))
const arePatternsChanged = computed(() => !!openedPatterns.value
    && JSON.stringify(patternInputs(openedPatterns.value.patterns)) !== JSON.stringify(patternInputs(patternDraft.value)))
const withRegistryHashes = computed(() => props.hasRegistryHashes || (!!openedPatterns.value && hasRegistryHashEntry(openedPatterns.value)))

onMounted(load)
watch(() => props.follows, () => load())

async function readPatterns (withNumbers: boolean): Promise<PackagePatterns | null> {
    try {
        return await readPackagePatterns(props.org, withNumbers)
    } catch (err) {
        if (isSchemaDriftError(err)) return null
        throw err
    }
}

/**
 * Reads both lists and answers them; undefined when one could not be read or a later read overtook this one.
 * @param withNumbers also how many packages the entries by package URL match, which the card does not show
 */
async function load (withNumbers = false): Promise<Lists | undefined> {
    const read = ++newestRead
    const [names, patterns] = await Promise.allSettled([readPackageExclusions(props.org), readPatterns(withNumbers)])
    if (read !== newestRead) return
    if (names.status === 'rejected' && isSchemaDriftError(names.reason)) return
    const failed = [names, patterns].find(r => r.status === 'rejected')
    if (names.status === 'fulfilled') view.value = names.value
    patternView.value = patterns.status === 'fulfilled' ? patterns.value : undefined
    loadError.value = failed ? 'Could not load the package exclusions.' : ''
    if (failed) console.error(failed.reason)
    return names.status === 'fulfilled' && patterns.status === 'fulfilled' ? { names: names.value, patterns: patterns.value } : undefined
}

/** Opens the window on what is stored now, or starts it anew; when the read fails it stays as it is. */
async function open () {
    opening.value = true
    const lists = await load(true)
    opening.value = false
    if (!lists) return
    startNames(lists.names)
    startPatterns(lists.patterns)
    saveError.value = ''
    canReload.value = false
}

function startNames (list: PackageExclusions) {
    opened.value = list
    counted.value = list
    draft.value = inputs(list.exclusions).map(e => ({ ...e, id: ++ids }))
    hasRefusedEntry.value = false
}

function startPatterns (list: PackagePatterns | null) {
    openedPatterns.value = list
    countedPatterns.value = list
    patternDraft.value = patternInputs(list?.patterns ?? []).map(e => ({ ...e, id: ++ids }))
}

function close () {
    opened.value = null
    openedPatterns.value = null
    // the window gives the focus back to the page while it goes
    void nextTick(() => opener.value?.querySelector('button')?.focus())
}

function add () {
    draft.value.push({ id: ++ids, field: 'NAMESPACE', match: 'EXACT', value: '', effects: ['NO_OUTSIDE_LOOKUP'] })
    focusNewest('exclusion')
}

function addPattern () {
    patternDraft.value.push({ id: ++ids, kind: 'SUBSTRING', value: '',
        effects: effectsOffered('SUBSTRING', withRegistryHashes.value).filter(e => isEffectOpen(e, openedPatterns.value!.enrichment)) })
    focusNewest('pattern')
}

/** Puts the focus on how the new entry is compared, its first field. */
function focusNewest (entry: 'exclusion' | 'pattern') {
    void nextTick(() => [...editor.value?.querySelectorAll(`[data-testid="${entry}"]`) ?? []].at(-1)?.querySelector<HTMLElement>('[tabindex="0"]')?.focus())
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

/** Asks with the numbers of the lists as they would be, and saves those that were changed. */
async function save () {
    const names = isChanged.value ? inputs(draft.value) : null
    const patterns = arePatternsChanged.value ? patternInputs(patternDraft.value) : null
    saveError.value = ''
    canReload.value = false
    hasRefusedEntry.value = false
    patternDraft.value.forEach(e => { delete e.refused })
    saving.value = true
    try {
        const [namesPreview, patternsPreview] = await Promise.allSettled([
            names && previewPackageExclusions(props.org, names), patterns && previewPackagePatterns(props.org, patterns)])
        if (patternsPreview.status === 'rejected') showPatternRefusal(patternsPreview.reason)
        if (namesPreview.status === 'rejected') showRefusal(graphqlRefusalText(namesPreview.reason), names!)
        if (patternsPreview.status === 'rejected' || namesPreview.status === 'rejected') return
        if (namesPreview.value) counted.value = namesPreview.value
        if (patternsPreview.value) countedPatterns.value = patternsPreview.value
        // the window keeps the focus to itself until it has seen that the question comes
        asking.value = true
        await nextTick()
        const confirm = await Swal.fire({
            titleText: 'Save the package exclusions?',
            text: joinParagraphs(patternsPreview.value && savePatternsText(openedPatterns.value!, patternsPreview.value),
                namesPreview.value && saveExclusionsText(opened.value!, namesPreview.value, props.usesInternal)),
            icon: 'warning',
            showCancelButton: true,
            confirmButtonText: 'Yes, save',
            customClass: PARAGRAPHS,
            width: '46em',
            // Save is still switched off when the question closes, and gets the focus below
            returnFocus: false
        })
        asking.value = false
        if (!confirm.isConfirmed) return
        if (patterns && !await storePatterns(patterns)) return
        if (names && !await storeNames(names, !!patterns)) return
        close()
    } finally {
        asking.value = false
        saving.value = false
        if (opened.value) void nextTick(() => document.querySelector<HTMLElement>('[data-testid="save-exclusions"]')?.focus({ preventScroll: true }))
    }
}

async function storePatterns (patterns: ReturnType<typeof patternInputs>): Promise<boolean> {
    try {
        const saved = await savePackagePatterns(props.org, openedPatterns.value!.revision, patterns)
        // the answer of a read that is still on its way is older
        newestRead++
        patternView.value = saved
        startPatterns(saved)
        return true
    } catch (err) {
        showPatternRefusal(err)
        return false
    }
}

/** @param afterPatterns whether the other list was saved just before, which a refusal then has to say */
async function storeNames (names: PackageExclusionInput[], afterPatterns: boolean): Promise<boolean> {
    try {
        const saved = await savePackageExclusions(props.org, opened.value!.revision, names)
        newestRead++
        view.value = saved
        loadError.value = ''
        return true
    } catch (err) {
        const text = graphqlRefusalText(err)
        if (afterPatterns) showAbove(`The entries by package URL were saved. The entries by namespace or name were not: ${text}`, isStaleRefusal(text))
        else showRefusal(text, names)
        return false
    }
}

/** The server names no entry, so its text goes to the entries it is about, and above the list when it is about none. */
function showRefusal (text: string, list: PackageExclusionInput[]) {
    hasRefusedEntry.value = list.some(e => entryRefusal(e) === text)
    if (hasRefusedEntry.value) scrollToRefusal()
    else showAbove(text, isStaleRefusal(text))
}

/** Of the entries by package URL the server says which one it refuses, by its place in the list that was sent. */
function showPatternRefusal (err: unknown) {
    const text = graphqlRefusalText(err)
    const refusal = patternRefusal(text)
    const entry = refusal && patternDraft.value[refusal.index]
    if (!entry) return showAbove(text, isStaleRefusal(text) || isUnknownSave(text))
    entry.refused = { text: refusal.text, entry: patternAsSent(entry) }
    scrollToRefusal()
}

/** @param isOutdated whether something else is stored by now: the card is then read again, and what is typed stays until it is discarded */
function showAbove (text: string, isOutdated: boolean) {
    saveError.value = [saveError.value, text].filter(Boolean).join(' ')
    canReload.value ||= isOutdated
    scrollToRefusal()
    if (isOutdated) void load()
}

/** Save stands below a list that can be longer than the window. Called again when the content has opened anew, which moves it. */
function scrollToRefusal () {
    void nextTick(() => editor.value?.querySelector('[data-testid="save-error"], [data-testid="exclusion-refusal"], [data-testid="pattern-refusal"]')?.scrollIntoView({ block: 'center' }))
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
.exclusions-part {
    margin: 0;
    font-size: 1.15em;
    font-weight: 600;
}
.exclusions-help + .exclusions-part {
    margin-top: 12px;
    padding-top: 16px;
    border-top: 1px solid #E5E7EB;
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
