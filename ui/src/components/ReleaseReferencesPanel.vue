<template>
    <div class="release-references" data-testid="release-references-panel">
        <div v-if="canAdd" class="references-actions">
            <n-button size="small" type="primary" data-testid="reference-add" @click="openForm(null)">Add link</n-button>
        </div>
        <div v-if="loading" class="references-loading" data-testid="references-loading">
            <n-spin size="medium" />
        </div>
        <n-alert v-if="loadError !== null" type="error" data-testid="references-error" :show-icon="false">
            <span data-testid="references-error-text">{{ loadError }}</span>
            <div><n-button size="small" data-testid="references-retry" @click="load">Retry</n-button></div>
        </n-alert>
        <n-alert v-if="archiveError !== null" type="error" data-testid="references-archive-error" :show-icon="false">{{ archiveError }}</n-alert>
        <template v-if="loaded && loadError === null">
            <section v-for="s in shownSections" :key="s.key" class="references-section" :data-testid="`${s.testid}-section`">
                <h3 :data-testid="`${s.testid}-heading`">{{ s.title }}</h3>
                <p v-if="branchMode" class="references-hint" data-testid="reference-branch-hint">{{ branchHint }}</p>
                <p v-if="!lists[s.key].length" :data-testid="`${s.testid}-empty`">{{ emptyText(s.key) }}</p>
                <n-data-table
                    v-else
                    size="small"
                    :data-testid="`${s.testid}-table`"
                    :columns="columnsOf(s)"
                    :data="lists[s.key]"
                    :row-key="rowKey"
                    :row-props="rowPropsOf(s)"
                    :pagination="paginationOf(s.key)"
                />
            </section>
        </template>
        <n-modal
            :show="formOpen"
            preset="card"
            :title="formPreset ? (branchMode ? 'Change link' : 'Change range') : 'Add link'"
            style="width: 760px"
            data-testid="reference-form-modal"
            @update:show="onModalShow"
        >
            <release-reference-form
                v-if="formOpen"
                :key="formKey"
                :org-uuid="orgUuid"
                :source-release="props.releaseUuid ?? ''"
                :source-branch="props.branchUuid ?? null"
                :source-component="component"
                :outgoing="outgoing"
                :preset="formPreset"
                @saved="onSaved"
                @stale="load"
            />
        </n-modal>
    </div>
</template>

<script lang="ts" setup>
// The References tab of the release page (TPF-333, design TPF-308 3.3 to 3.6). Four lists of the
// links of one release, the add form and the archive action. The page is reused for another release
// without a remount, so nothing here is loaded once for good: a change of releaseUuid puts back
// everything that belonged to the previous release and loads again, and an answer is applied only
// when it belongs to the latest load started (a run number, D16).
// TPF-378 (TPF-352 child 3): the same panel serves the page of a branch or feature set (branchUuid in
// place of releaseUuid): one section with the links that start at the branch, each following the
// newest release that has reached its own lifecycle. The fence, the reset and the watch work on
// whichever of the two uuids the panel was given.
import { computed, h, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import type { VNodeChild } from 'vue'
import { RouterLink } from 'vue-router'
import { NAlert, NButton, NDataTable, NModal, NPopconfirm, NSpin, NTag } from 'naive-ui'
import type { DataTableColumns } from 'naive-ui'
import graphqlClient from '@/utils/graphql'
import graphqlQueries from '@/utils/graphqlQueries'
import ReleaseReferenceForm from '@/components/ReleaseReferenceForm.vue'
import {
    COLLAPSED_RELEASES, ComponentStatus, EMPTY_TEXTS, LinkSide, RangeExtent, REFERENCES_PAGE_SIZE, STANDING_TITLE, Supersession, TargetMode,
    archiveConfirmLines, branchRoute, branchWord, clampPage, componentRoute, documentIdentifierTags, followsText, isDocumentRelease,
    nothingYetText, plainText, rangeView, refusalOf, releaseRoute, scopeLines, shownReleases, splitReferences,
    startsAtBranch, supersessionText, supersessionTitle, thresholdLabel, viaText,
    type LinkSideName, type RefComponent, type RefLink, type RefRelease, type SplitReferences
} from '@/utils/releaseReferences'

const props = defineProps<{
    /** Exactly one of releaseUuid and branchUuid. */
    releaseUuid?: string
    branchUuid?: string
    orgUuid: string
    component: any
    writable: boolean
}>()

type SectionKey = keyof SplitReferences
interface Section { key: SectionKey, title: string, testid: string, side: LinkSideName, outgoing: boolean }
const SECTIONS: Section[] = [
    { key: 'describes', title: 'Describes', testid: 'describes', side: LinkSide.SOURCE, outgoing: true },
    { key: 'derivedFrom', title: 'Derived from', testid: 'derived-from', side: LinkSide.SOURCE, outgoing: true },
    { key: 'derivedBy', title: 'Derived by', testid: 'derived-by', side: LinkSide.TARGET, outgoing: true },
    { key: 'describedBy', title: 'Described by', testid: 'described-by', side: LinkSide.TARGET, outgoing: false }
]

const emptyLists = (): SplitReferences => ({ describes: [], derivedFrom: [], derivedBy: [], describedBy: [] })
const lists = reactive<SplitReferences>(emptyLists())
const loaded = ref(false)
const loading = ref(false)
const loadError = ref<string | null>(null)
const archiveError = ref<string | null>(null)
const archivePending = ref(false)
const expanded = ref<Set<string>>(new Set())
const pages = reactive<Record<SectionKey, number>>({ describes: 1, derivedFrom: 1, derivedBy: 1, describedBy: 1 })
const formOpen = ref(false)
const formKey = ref(0)
const formPreset = ref<any>(null)

// The fence: every load, every release change and the unmount advance it; an answer is applied only
// while its number is still the current one.
let run = 0
let unmounted = false

const branchMode = computed(() => !!props.branchUuid)
/** The uuid the lists belong to: the branch on a branch page, else the release. */
const subject = () => props.branchUuid || props.releaseUuid || ''
const documentRelease = computed(() => isDocumentRelease(props.component))
const canAdd = computed(() => props.writable && documentRelease.value)
const shownSections = computed(() => branchMode.value
    ? SECTIONS.filter(s => s.key === 'describes')
    : SECTIONS.filter(s => !s.outgoing || documentRelease.value || lists[s.key].length > 0))
const branchHint = computed(() =>
    `Each link follows the newest release of this ${branchWord(props.component)} that has reached the lifecycle shown on its row.`)
const emptyText = (key: SectionKey): string => branchMode.value
    ? `No link follows this ${branchWord(props.component)} yet.`
    : EMPTY_TEXTS[key]
const outgoing = computed<RefLink[]>(() => [...lists.describes, ...lists.derivedFrom])

function assignLists (next: SplitReferences): void {
    for (const s of SECTIONS) {
        lists[s.key] = next[s.key]
        pages[s.key] = clampPage(pages[s.key], next[s.key].length, REFERENCES_PAGE_SIZE)
    }
    const served = new Set(next.describes.map(l => l.uuid))
    expanded.value = new Set([...expanded.value].filter(u => served.has(u)))
}

async function load (): Promise<void> {
    const mine = ++run
    loading.value = true
    loadError.value = null
    try {
        const res: any = await graphqlClient.query(branchMode.value
            ? {
                query: graphqlQueries.ReleaseReferencesOfBranchGql,
                variables: { branchUuid: props.branchUuid },
                fetchPolicy: 'no-cache'
            }
            : {
                query: graphqlQueries.ReleaseReferencesOfReleaseGql,
                variables: { releaseUuid: props.releaseUuid },
                fetchPolicy: 'no-cache'
            })
        if (mine !== run) return
        assignLists(splitReferences(res?.data))
        loaded.value = true
    } catch (err) {
        if (mine !== run) return
        loadError.value = refusalOf(err).text
    } finally {
        if (mine === run) loading.value = false
    }
}

/** A new release: put back everything that belonged to the previous one. */
function resetForRelease (): void {
    run += 1
    assignLists(emptyLists())
    for (const s of SECTIONS) pages[s.key] = 1
    expanded.value = new Set()
    loaded.value = false
    loading.value = false
    loadError.value = null
    archiveError.value = null
    archivePending.value = false
    formOpen.value = false
    formPreset.value = null
}

watch(subject, (next, previous) => {
    if (next === previous) return
    resetForRelease()
    void load()
})

onMounted(() => { void load() })
onBeforeUnmount(() => {
    unmounted = true
    run += 1
})

function openForm (preset: any): void {
    formPreset.value = preset
    formKey.value += 1
    formOpen.value = true
}
function onModalShow (show: boolean): void {
    if (!show) formOpen.value = false
}
function onSaved (): void {
    formOpen.value = false
    void load()
}

async function archive (link: RefLink): Promise<void> {
    const startedOn = subject()
    archivePending.value = true
    archiveError.value = null
    try {
        await graphqlClient.mutate({
            mutation: graphqlQueries.ArchiveReleaseReferenceGql,
            variables: { uuid: link.uuid }
        })
        // The lists on screen were read before the write, whichever release they belong to now.
        if (!unmounted) void load()
    } catch (err) {
        // A refusal belongs to the release it was started on; under another release its row is not shown.
        if (!unmounted && subject() === startedOn) archiveError.value = refusalOf(err).text
    } finally {
        if (!unmounted && subject() === startedOn) archivePending.value = false
    }
}

// Elements built here with h() get no scope attribute: they are created while n-data-table renders its
// cells and n-popconfirm its slot (the popover is teleported to the body), so a rule of the scoped
// style block never reaches them. Their styles go on them inline (TPF-333 F-1).
// The parts of a row's Release cell (names, versions, tags, the range) are flex items with a gap, so no
// two of them touch and two neighbouring links never read as one; the scope starts its own line.
const MAIN_STYLE = { display: 'flex', flexWrap: 'wrap', alignItems: 'baseline', columnGap: '6px', rowGap: '4px' }
const RANGE_STYLE = { overflowWrap: 'anywhere', margin: '0 6px' }
const SCOPE_STYLE = { marginTop: '4px', flexBasis: '100%' }
const SCOPE_RELEASE_STYLE = { marginRight: '10px' }
const SCOPE_NOTE_STYLE = { color: 'var(--n-text-color-3, #666)' }
// The confirmation is bounded in height as well as width: the popover takes the side of its trigger with
// more room, which is at least half the window less the trigger, so a block of at most half the window
// less the popover's own frame (icon, buttons, padding, arrow) always fits there, and a longer text
// scrolls inside it from its first line, the question.
const ARCHIVE_CONFIRM_STYLE = {
    maxWidth: '480px',
    overflowWrap: 'anywhere',
    maxHeight: 'max(120px, calc(50vh - 100px))',
    overflowY: 'auto'
}
// The Note column has a width of its own: without one the table's automatic layout gives a long range
// almost all of the free width, and a note beside it breaks every few characters (TPF-333 F-5).
const NOTE_COLUMN_WIDTH = 240

const rowKey = (row: RefLink) => row.uuid
const rowPropsOf = (s: Section) => () => ({ 'data-testid': `${s.testid}-row` })

function paginationOf (key: SectionKey) {
    return {
        page: pages[key],
        pageSize: REFERENCES_PAGE_SIZE,
        onUpdatePage: (page: number) => { pages[key] = page }
    }
}

function linkTo (to: any, text: string, testid: string): VNodeChild {
    return to
        ? h(RouterLink, { to, 'data-testid': testid }, () => text)
        : h('span', { 'data-testid': testid }, text)
}
const componentLink = (c: RefComponent, org: unknown, testid: string) =>
    linkTo(componentRoute(c, org), plainText(c?.name), testid)
const releaseLink = (r: RefRelease | null | undefined, testid: string) =>
    linkTo(releaseRoute(r?.uuid), plainText(r?.version), testid)
const lifecycleOf = (r: RefRelease | null | undefined): VNodeChild =>
    r?.lifecycle ? h('span', { class: 'reference-lifecycle' }, ' ' + plainText(r.lifecycle)) : null

function identifierTags (c: RefComponent): VNodeChild[] {
    const { tags, more } = documentIdentifierTags(c)
    const out: VNodeChild[] = tags.map(t => h(NTag, { size: 'small', 'data-testid': 'reference-identifier-tag' },
        () => `${t.kind}: ${plainText(t.label)}`))
    if (more > 0) out.push(h(NTag, { size: 'small', 'data-testid': 'reference-identifier-more' }, () => `+${more} more`))
    return out
}

function standingTag (): VNodeChild {
    return h(NTag, { size: 'small', type: 'info', title: STANDING_TITLE, 'data-testid': 'reference-standing' }, () => 'standing')
}

function rangeBlock (row: RefLink): VNodeChild[] {
    const view = rangeView(row)
    if (!view) return []
    const out: VNodeChild[] = [h('code', { class: 'reference-range', style: RANGE_STYLE, 'data-testid': 'reference-range' }, plainText(view.text))]
    if (view.standing) out.push(standingTag())
    if (view.unreadable) out.push(h(NTag, { size: 'small', type: 'warning', 'data-testid': 'reference-unreadable' }, () => 'unreadable'))
    const lines = scopeLines(view)
    const isExpanded = expanded.value.has(row.uuid)
    const scope: VNodeChild[] = [h('div', { 'data-testid': 'reference-scope-line' }, lines.count)]
    scope.push(h('div', { class: 'reference-scope-releases' },
        shownReleases(view.releases, isExpanded).map(r => h('span', { class: 'reference-scope-release', style: SCOPE_RELEASE_STYLE },
            [releaseLink(r, 'reference-scope-release-link'), lifecycleOf(r)]))))
    if (!isExpanded && view.releases.length > COLLAPSED_RELEASES) {
        scope.push(h(NButton, {
            text: true, size: 'tiny', type: 'primary', 'data-testid': 'reference-show-all',
            onClick: () => { expanded.value = new Set([...expanded.value, row.uuid]) }
        }, () => `Show all ${view.releases.length}`))
    }
    for (const line of [lines.listed, lines.state, lines.noOrder]) {
        if (line) scope.push(h('div', { class: 'reference-scope-note', style: SCOPE_NOTE_STYLE, 'data-testid': 'reference-scope-note' }, line))
    }
    out.push(h('div', { class: 'reference-scope', style: SCOPE_STYLE }, scope))
    return out
}

/** The tag of a link that starts at a branch: names the branch's kind, links to its page, titled with the link's own lifecycle. */
function kindTag (row: RefLink): VNodeChild {
    const title = followsText(row)
    const word = branchWord(row.sourceComponent)
    const to = branchRoute(row)
    return to
        ? h(RouterLink, { to, title, 'data-testid': 'reference-kind-branch' }, () => h(NTag, { size: 'small', type: 'info' }, () => word))
        : h(NTag, { size: 'small', type: 'info', title, 'data-testid': 'reference-kind-branch' }, () => word)
}

/** The tag of a link whose branch or feature set is archived: the link still shows, and says where it comes from. */
function archivedBranchTag (row: RefLink): VNodeChild {
    return row.sourceBranch?.status === ComponentStatus.ARCHIVED
        ? h(NTag, { size: 'small', 'data-testid': 'reference-archived-branch' }, () => 'archived')
        : null
}

/** The mark of a link that is not this release's, titled with the rule of its own kind. */
function supersessionMark (row: RefLink): VNodeChild {
    const text = supersessionText(row)
    if (!text) return null
    const content: VNodeChild[] = row.supersession === Supersession.SUPERSEDED && row.supersededBy
        ? ['superseded by release ', releaseLink(row.supersededBy, 'reference-supersession-release')]
        : [text]
    return h(NTag, { size: 'small', type: 'warning', title: supersessionTitle(row), 'data-testid': 'reference-supersession' }, () => content)
}

/** The lifecycle chosen on a branch link, and the release it stands for now (or what stands in its place). */
function thresholdParts (row: RefLink): VNodeChild[] {
    const parts: VNodeChild[] = [h(NTag, { size: 'small', title: followsText(row), 'data-testid': 'reference-threshold' }, () => thresholdLabel(row))]
    if (row.source) {
        parts.push(h('span', { 'data-testid': 'reference-resolved' }, [releaseLink(row.source, 'reference-resolved-release'), lifecycleOf(row.source)]))
    } else {
        parts.push(h('span', { 'data-testid': 'reference-nothing-yet' }, nothingYetText(row)))
    }
    return parts
}

function mainCell (s: Section, row: RefLink): VNodeChild {
    const parts: VNodeChild[] = []
    const fromBranch = startsAtBranch(row)
    if (s.key === 'describes') {
        if (fromBranch && !branchMode.value) parts.push(kindTag(row), archivedBranchTag(row))
        parts.push(componentLink(row.targetComponent, row.org, 'reference-component-link'))
        if (row.targetComponent?.status === ComponentStatus.ARCHIVED) parts.push(h(NTag, { size: 'small', 'data-testid': 'reference-archived-component' }, () => 'archived'))
        if (row.targetMode === TargetMode.RANGE) {
            parts.push(...rangeBlock(row))
        } else {
            parts.push(h(NTag, { size: 'small', 'data-testid': 'reference-pin' }, () => 'pin'))
            parts.push(releaseLink(row.targetRelease, 'reference-release-link'), lifecycleOf(row.targetRelease))
        }
        if (branchMode.value && fromBranch) parts.push(...thresholdParts(row))
        else parts.push(supersessionMark(row))
    } else if (s.key === 'derivedFrom') {
        parts.push(componentLink(row.targetComponent, row.org, 'reference-component-link'))
        parts.push(releaseLink(row.targetRelease, 'reference-release-link'), lifecycleOf(row.targetRelease))
    } else {
        parts.push(componentLink(row.sourceComponent, row.org, 'reference-component-link'))
        parts.push(...identifierTags(row.sourceComponent))
        if (fromBranch) {
            parts.push(kindTag(row), archivedBranchTag(row))
            if (row.source) {
                parts.push(releaseLink(row.source, 'reference-release-link'), lifecycleOf(row.source))
                parts.push(h('span', { 'data-testid': 'reference-via' }, viaText(row)))
            } else {
                parts.push(h('span', { 'data-testid': 'reference-nothing-yet' }, nothingYetText(row)))
            }
        } else {
            parts.push(releaseLink(row.source, 'reference-release-link'), lifecycleOf(row.source))
        }
        if (s.key === 'describedBy') {
            if (row.targetMode === TargetMode.RANGE) {
                parts.push(h('span', { 'data-testid': 'reference-by' }, ' by range '))
                parts.push(h('code', { class: 'reference-range', style: RANGE_STYLE, 'data-testid': 'reference-range' }, plainText(row.targetRange)))
                if (row.rangeExtent === RangeExtent.STANDING) parts.push(standingTag())
            } else {
                parts.push(h('span', { 'data-testid': 'reference-by' }, ' by pin'))
            }
            if (!fromBranch) parts.push(supersessionMark(row))
        }
    }
    return h('div', { class: 'reference-main', style: MAIN_STYLE }, parts)
}

function actionsCell (s: Section, row: RefLink): VNodeChild {
    const els: VNodeChild[] = []
    if (s.key === 'describes' && branchMode.value) {
        els.push(h(NButton, {
            size: 'tiny', disabled: archivePending.value, 'data-testid': 'reference-change',
            onClick: () => openForm({
                targetComponent: row.targetComponent,
                targetRange: row.targetRange ?? '',
                targetRelease: row.targetMode === TargetMode.PIN ? row.targetRelease ?? null : null,
                minLifecycle: row.minLifecycle ?? null
            })
        }, () => 'Change'))
    } else if (s.key === 'describes' && row.targetMode === TargetMode.RANGE && !startsAtBranch(row)) {
        els.push(h(NButton, {
            size: 'tiny', disabled: archivePending.value, 'data-testid': 'reference-change-range',
            onClick: () => openForm({ targetComponent: row.targetComponent, targetRange: row.targetRange ?? '' })
        }, () => 'Change range'))
    }
    const lines = archiveConfirmLines(row, s.side)
    els.push(h(NPopconfirm, {
        positiveText: 'Archive',
        negativeText: 'Cancel',
        onPositiveClick: () => { void archive(row) }
    }, {
        trigger: () => h(NButton, { size: 'tiny', disabled: archivePending.value, 'data-testid': 'reference-archive' }, () => 'Archive'),
        default: () => h('div', { class: 'archive-confirm', style: ARCHIVE_CONFIRM_STYLE, 'data-testid': 'archive-confirm-text' },
            lines.map(line => h('div', line)))
    }))
    return h('div', { class: 'reference-actions' }, els)
}

function columnsOf (s: Section): DataTableColumns<RefLink> {
    const columns: DataTableColumns<RefLink> = [
        { title: branchMode.value ? 'Link' : 'Release', key: 'main', render: (row: RefLink) => mainCell(s, row) },
        { title: 'Note', key: 'note', width: NOTE_COLUMN_WIDTH, render: (row: RefLink) => h('span', { 'data-testid': 'reference-note' }, plainText(row.note)) },
        { title: 'Created', key: 'createdDate', width: 170,
            render: (row: RefLink) => row.createdDate ? new Date(row.createdDate).toLocaleString('en-CA') : '' }
    ]
    if (props.writable) {
        columns.push({ title: '', key: 'actions', width: 190, render: (row: RefLink) => actionsCell(s, row) })
    }
    return columns
}

defineExpose({ pages, load })
</script>

<style scoped>
.references-actions {
    margin-bottom: 12px;
}
.references-loading {
    margin: 12px 0;
}
.references-section {
    margin-bottom: 20px;
}
.references-hint {
    font-size: 13px;
    margin: 4px 0 8px;
}
</style>
