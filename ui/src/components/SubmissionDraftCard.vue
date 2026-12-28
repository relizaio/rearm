<template>
    <div class="submission-draft-card" data-testid="draft-card">
        <div data-testid="draft-heading" class="draft-heading">
            Draft of v{{ draft.plannedVersion }}
            <n-tag size="small" data-testid="draft-state" style="margin-left: 8px;">{{ labelOf(DRAFT_STATE_LABELS, draft.state) }}</n-tag>
        </div>
        <div data-testid="draft-started" class="draft-line">
            {{ startedText }}{{ draft.reasonText ? ' - ' : '' }}<span v-if="draft.reasonText" data-testid="draft-reason" class="draft-reason">{{ draft.reasonText }}</span>
        </div>
        <!-- FDAW-230 3.7: the FDA documentation level the draft states, always shown -->
        <div data-testid="draft-documentation-level" class="draft-line">FDA documentation level: {{ documentationLevelText(draft.documentationLevel) }}</div>
        <!-- FDAW-173 3.3: the reason and the release's cover summary are edited at their source while Editing -->
        <div v-if="editable" data-testid="draft-edit-actions" class="draft-line draft-edit-actions">
            <n-button size="tiny" data-testid="draft-edit-reason" :disabled="busy" @click="emit('edit-reason')">Edit reason</n-button>
            <n-button size="tiny" data-testid="draft-edit-documentation-level" :disabled="busy"
                @click="emit('edit-documentation-level')">Edit documentation level</n-button>
            <n-button v-if="coverSummaryEditable" size="tiny" data-testid="draft-edit-cover-summary" :disabled="busy"
                @click="emit('fix', 'EDIT_COVER_SUMMARY', [], false)">Edit cover summary</n-button>
        </div>
        <details v-if="reasonChanges.length" data-testid="draft-reason-history" class="draft-line">
            <summary>Reason changed ({{ reasonChanges.length }})</summary>
            <div v-for="c in reasonChanges" :key="c.key" data-testid="draft-reason-change" class="draft-reason-change">{{
                c.when }} by {{ c.by }}; was: {{ c.was }}</div>
        </details>
        <div v-if="draft.replaces" data-testid="draft-replaces-line" class="draft-line">
            Replaces version {{ draft.replaces.version }} of an earlier submission
        </div>
        <div data-testid="draft-job" class="draft-line">{{ jobText }}</div>
        <div v-if="draft.job?.state === 'FAILED'" data-testid="draft-failure" class="draft-line text-danger">{{ draft.job?.failureText || 'Rebuild failed' }}</div>
        <div v-if="draft.build && draft.job?.state !== 'BUILT'" data-testid="draft-kept-build" class="draft-line text-muted">
            The contents below are of the build of {{ submissionDateText(draft.build.builtAt) }}
        </div>
        <div v-if="stillRunning" data-testid="draft-still-running" class="draft-line">
            {{ STILL_RUNNING }}
            <n-button size="tiny" style="margin-left: 8px;" data-testid="draft-refresh" @click="emit('refresh')">Refresh</n-button>
        </div>
        <div v-if="confirmationLine" data-testid="draft-confirmation" class="draft-line">{{ confirmationLine }}</div>
        <div v-if="isWritable && secondConfirmer === null" data-testid="draft-setting-unread" class="draft-line text-muted">{{ SETTING_UNREAD }}</div>
        <n-alert data-testid="draft-stale" :type="staleType" :show-icon="false" class="draft-line">
            {{ stale.text }}
            <ul v-if="stale.kind === 'changed' && stale.labels.length" data-testid="draft-stale-lines" class="draft-stale-lines">
                <li v-for="l in stale.labels" :key="l">{{ l }}</li>
            </ul>
            <div v-if="staleCountNote" data-testid="draft-stale-count-note" class="text-muted draft-stale-count-note">{{ staleCountNote }}</div>
        </n-alert>
        <n-alert v-if="classificationWarning" data-testid="draft-classification-unavailable" type="warning" :show-icon="false" class="draft-line">{{ classificationWarning }}</n-alert>
        <!-- Readiness (FDAW-16 3.8): the server's rows over this build's stored check, read before any button and
             before the confirmation statement. A verb's button writes nothing here: the card emits fix. -->
        <div v-if="draft.build" data-testid="draft-readiness" class="draft-line">
            <div v-if="!draft.readiness" data-testid="draft-readiness-unchecked">{{ uncheckedText }}</div>
            <template v-else>
                <div v-if="staleText" data-testid="draft-readiness-stale" class="text-muted draft-readiness-stale-line">{{ staleText }}</div>
                <div v-for="r in readiness" :key="r.rule" data-testid="draft-readiness-row"
                    :class="['draft-readiness-row', { 'draft-readiness-row-stale': staleTag !== null }]">
                    <span data-testid="draft-readiness-text" class="draft-readiness-text">{{ r.text }}</span>
                    <n-tag v-if="r.tag" size="small"
                        :type="staleTag !== null ? 'default' : (r.tag === READINESS_TAGS.MUST_FIX ? 'error' : 'warning')"
                        data-testid="draft-readiness-tag" style="margin-left: 8px;">{{ r.tag }}</n-tag>
                    <n-tag v-if="staleTag" size="small" data-testid="draft-readiness-stale-tag" :title="staleTagTitle"
                        style="margin-left: 8px;">{{ staleTag }}</n-tag>
                    <n-tag v-if="changedTag && r.tag === READINESS_TAGS.MUST_FIX" size="small" data-testid="draft-readiness-changed-tag"
                        :title="staleTagTitle" style="margin-left: 8px;">{{ changedTag }}</n-tag>
                    <n-button v-if="r.verb" size="tiny" style="margin-left: 8px;" data-testid="draft-readiness-verb"
                        :disabled="r.verbDisabled" @click="emit('fix', r.verb, r.itemKeys, r.itemKeysTruncated, r.rule)">{{ r.verbLabel }}</n-button>
                    <!-- FDAW-173 3.4: a quiet link to where the row's data is kept; F-1: a value ReARM sets itself says so -->
                    <n-button v-if="r.review" size="tiny" text type="primary" style="margin-left: 8px;" data-testid="draft-readiness-review"
                        :disabled="r.review.disabled" :title="r.review.title" :aria-label="READINESS_REVIEW_LABEL + ': ' + r.text"
                        @click="emit('fix', r.review.source, [], false, r.rule)">{{ READINESS_REVIEW_LABEL }}</n-button>
                    <span v-else-if="r.noSource" class="text-muted draft-readiness-no-source" data-testid="draft-readiness-no-source">{{
                        r.noSource }}</span>
                    <div v-if="r.sentence" data-testid="draft-readiness-org-write" class="text-muted draft-readiness-sentence">{{ r.sentence }}</div>
                    <ul v-if="r.items.length" data-testid="draft-readiness-items" class="draft-readiness-items">
                        <li v-for="(i, n) in r.items" :key="n" data-testid="draft-readiness-item">{{ i }}</li>
                        <li v-if="r.itemsTruncated" class="text-muted">{{ READINESS_ITEMS_TRUNCATED }}</li>
                    </ul>
                </div>
                <div v-if="mustFixOpen(draft) > 0" data-testid="draft-readiness-fix" class="draft-line text-muted">{{ READINESS_FIX_TEXT }}</div>
            </template>
        </div>
        <div v-if="draft.build" data-testid="draft-diff" class="draft-line">
            <div data-testid="draft-diff-summary">{{ draftDiffSummary(draft.build.diff) }}</div>
            <template v-for="s in diffSections" :key="s.key">
                <details v-if="s.count > 0" :data-testid="'draft-diff-' + s.key" class="draft-diff-section">
                    <summary>{{ s.title }} ({{ s.count }})</summary>
                    <div v-for="(row, i) in s.rows" :key="i" class="draft-diff-line">{{ row }}</div>
                    <div v-if="s.more > 0" class="draft-diff-line text-muted">and {{ s.more }} more</div>
                </details>
            </template>
        </div>
        <table v-if="draft.build" data-testid="draft-parts" class="draft-parts">
            <thead>
                <tr><th>Part</th><th>Size (bytes)</th><th>SHA-256</th><th>Download</th></tr>
            </thead>
            <tbody>
                <tr v-for="r in partRows" :key="r.key" data-testid="draft-part">
                    <td :title="PACKAGE_PART_HELP[r.key]">{{ r.label }}</td>
                    <td>{{ r.size != null ? String(r.size) : '' }}</td>
                    <td><span :title="r.sha256">{{ r.sha256Short }}</span></td>
                    <td>
                        <n-button v-if="r.download" size="tiny" data-testid="draft-part-download" :aria-label="'Download ' + r.label"
                            @click="download(r.download)">Download</n-button>
                    </td>
                </tr>
            </tbody>
        </table>
        <div v-if="draft.build" data-testid="draft-files-hint" class="draft-line text-muted">{{ DRAFT_FILES_HINT }}</div>
        <div v-if="zipOffered" data-testid="draft-zip-extras" class="draft-line text-muted">{{ zipExtras }}</div>
        <div v-if="zipOffered" data-testid="draft-zip" class="draft-line">
            <n-button size="tiny" data-testid="draft-zip-download" :loading="zipBusy" :disabled="zipBusy" @click="downloadZip">Download draft zip</n-button>
        </div>
        <n-alert v-if="zipMessage" data-testid="draft-zip-message" type="warning" :show-icon="false" class="draft-line">{{ zipMessage }}</n-alert>
        <div v-if="draft.build?.releaseSbom" data-testid="draft-pin" class="draft-line">Release SBOM version {{ draft.build.releaseSbom.version }}</div>
        <!-- FDAW-240 (FDAW-239 Finding 3): a plain flex row, not n-space: NSpace re-parents each v-if button into an item
             wrapper of its own with one shared key, so Confirm (three buttons hidden, two shown in one update) left stale
             Finalize buttons in the row until a reload. -->
        <div v-if="anyButton" class="draft-actions" data-testid="draft-actions">
            <n-button v-if="buttons.rebuild.shown" size="tiny" data-testid="draft-rebuild" :disabled="buttons.rebuild.disabled"
                :title="buttons.rebuild.title" @click="emit('rebuild')">Rebuild</n-button>
            <n-button v-if="buttons.discard.shown" size="tiny" type="error" data-testid="draft-discard" :disabled="buttons.discard.disabled"
                :title="buttons.discard.title" @click="emit('discard')">Discard</n-button>
            <n-button v-if="buttons.confirm.shown" size="tiny" data-testid="draft-confirm" :disabled="buttons.confirm.disabled"
                :title="buttons.confirm.title" @click="emit('confirm')">Confirm</n-button>
            <n-button v-if="buttons.returnToEditing.shown" size="tiny" data-testid="draft-return" :disabled="buttons.returnToEditing.disabled"
                :title="buttons.returnToEditing.title" @click="emit('return')">Return to draft</n-button>
            <n-button v-if="buttons.finalize.shown" size="tiny" type="primary" data-testid="draft-finalize" :disabled="buttons.finalize.disabled"
                :title="buttons.finalize.title" @click="emit('finalize')">Finalize</n-button>
        </div>
        <div v-if="blockedLine" data-testid="draft-blocked-reason" class="draft-line text-muted">{{ blockedLine }}</div>
    </div>
</template>

<script setup lang="ts">
// One draft of a submission's next version on the release's Regulatory tab (task FDAW-32 3.6): its state,
// reason, job, held confirmation, stale banner, readiness rows with their verbs (FDAW-16 3.8), diff, contents and
// the five draft buttons. It emits the acts and never calls the client itself except for a part's download. Every value is a text binding;
// a moved fingerprint line is shown by its label only.
import { computed, ref, watch } from 'vue'
import { NAlert, NButton, NTag, useNotification } from 'naive-ui'
import { DRAFT_JOB_STATE_LABELS, DRAFT_STATE_LABELS, NEW_VERSION_REASON_LABELS, labelOf, submissionActorText, submissionDateText } from '@/utils/submissions'
import {
    DRAFT_FILES_HINT, READINESS_FIX_TEXT, READINESS_ITEMS_TRUNCATED, READINESS_TAGS, READINESS_UNCHECKED, READINESS_UNCHECKED_AWAITING, SETTING_UNREAD, STALE_NOT_BUILT,
    STILL_RUNNING, contentDispositionFileName, draftBlockedLine, draftButtons, draftConfirmationLine, draftDiffSections, draftDiffSummary, draftPartRows,
    draftStaleBanner, draftStaleCountNote, draftZipOffered, mustFixOpen, readinessChangedTag, readinessRows, readinessStaleTag, readinessStaleTagTitle,
    readinessStaleText, type DraftPartDownload,
} from '@/utils/submissionDrafts'
// FDAW-173: the card's edit actions, the reason's history and the readiness rows' Open link
import { READINESS_REVIEW_LABEL, documentationLevelText, draftClassificationWarning, draftEditable, draftReasonChanges } from '@/utils/submissionDrafts'
import { DOWNLOAD_NOT_ASKED, draftZipUrl, fetchPackageFile, packageFallbackName, saveFile } from '@/utils/packageDownloads'
import { artifactDownloadUrl, downloadArtifactFile, saveBlob } from '@/utils/artifactDownload'
// FDAW-214 C-12: the hover of the VDR, VEX and Value snapshot part names
import { PACKAGE_PART_HELP } from '@/utils/packageSettings'
// FDAW-403: the line under the contents table naming what the draft zip adds
import { draftZipExtrasText } from '@/utils/submissionDrafts'

const props = withDefaults(defineProps<{
    draft: any
    secondConfirmer?: boolean | null
    isWritable?: boolean
    canWriteOrg?: boolean
    canWriteFindingAnalysis?: boolean
    busy?: boolean
    stillRunning?: boolean
    names?: Record<string, any>
    currentUser?: string | null
    lifecycle?: string | null
    head?: any
    /** FDAW-173 3.3: the kind carries a cover summary, so the card offers Edit cover summary while Editing. */
    coverSummaryEditable?: boolean
}>(), {
    secondConfirmer: null,
    isWritable: false,
    canWriteOrg: false,
    canWriteFindingAnalysis: false,
    busy: false,
    stillRunning: false,
    names: () => ({}),
    currentUser: null,
    lifecycle: null,
    head: null,
    coverSummaryEditable: false,
})

const emit = defineEmits<{
    (e: 'rebuild'): void, (e: 'discard'): void, (e: 'confirm'): void, (e: 'return'): void, (e: 'finalize'): void, (e: 'refresh'): void,
    (e: 'fix', verb: string, keys?: string[], truncated?: boolean, rule?: string): void, (e: 'edit-reason'): void,
    (e: 'edit-documentation-level'): void
}>()

const notification = useNotification()

const startedText = computed(() => 'Started on ' + submissionDateText(props.draft?.startedAt) + ' by '
    + submissionActorText(props.draft?.startedBy?.actorName, props.draft?.startedBy?.actor) + ': '
    + labelOf(NEW_VERSION_REASON_LABELS, props.draft?.reasonCategory))

const jobText = computed(() => {
    const job = props.draft?.job ?? {}
    switch (job.state) {
    case 'NONE': return STALE_NOT_BUILT
    case 'REQUESTED': return 'Rebuild requested on ' + submissionDateText(job.requestedAt) + ' by '
        + submissionActorText(job.requestedBy?.actorName, job.requestedBy?.actor)
    case 'RUNNING': return 'Rebuilding since ' + submissionDateText(job.startedAt) + ' (attempt ' + (job.attempt ?? '') + ')'
    case 'BUILT': return 'Built on ' + submissionDateText(props.draft?.build?.builtAt)
    case 'FAILED': return 'Rebuild failed on ' + submissionDateText(job.finishedAt)
    default: return labelOf(DRAFT_JOB_STATE_LABELS, job.state)
    }
})

const stale = computed(() => draftStaleBanner(props.draft))
const classificationWarning = computed(() => draftClassificationWarning(props.draft))
const staleType = computed(() => stale.value.kind === 'changed' ? 'warning' : (stale.value.kind === 'unchanged' ? 'success' : 'default'))
const diffSections = computed(() => draftDiffSections(props.draft?.build?.diff))
const partRows = computed(() => draftPartRows(props.draft))
const confirmationLine = computed(() => draftConfirmationLine(props.draft, props.secondConfirmer))
const buttons = computed(() => draftButtons(props.draft, { secondConfirmer: props.secondConfirmer, writable: props.isWritable,
    busy: props.busy, currentUser: props.currentUser, lifecycle: props.lifecycle, head: props.head }))
const anyButton = computed(() => Object.values(buttons.value).some(b => b.shown))
// FDAW-172 3.1: why a shown Finalize or Confirm is off, as text under the buttons (the tooltip stays)
const blockedLine = computed(() => draftBlockedLine(buttons.value))
// FDAW-401: the rows of an earlier build while a rebuild runs or failed, and the count note under the banner's list
const staleText = computed(() => readinessStaleText(props.draft))
const staleTag = computed(() => readinessStaleTag(props.draft))
const staleTagTitle = computed(() => readinessStaleTagTitle(props.draft))
// FDAW-537: the grey tag of each open must-fix row while the inputs changed since the build; the red Must fix tag stays
const changedTag = computed(() => readinessChangedTag(props.draft))
const staleCountNote = computed(() => draftStaleCountNote(props.draft))
const readiness = computed(() => readinessRows(props.draft, { writable: props.isWritable, canWriteOrg: props.canWriteOrg,
    canWriteFindingAnalysis: props.canWriteFindingAnalysis }))
// FDAW-173 3.3: Edit reason and Edit cover summary for a writer while Editing; the reason's changes in every state
const editable = computed(() => draftEditable(props.draft, props.isWritable))
const reasonChanges = computed(() => draftReasonChanges(props.draft))
const uncheckedText = computed(() => props.draft?.state === 'AWAITING_CONFIRMATION' ? READINESS_UNCHECKED_AWAITING : READINESS_UNCHECKED)

// The draft zip (FDAW-122): offered at job BUILT, to everyone who sees the card; the server decides who gets it.
const zipOffered = computed(() => draftZipOffered(props.draft))
const zipExtras = computed(() => draftZipExtrasText(props.draft))
const zipBusy = ref(false)
const zipMessage = ref('')
// The message is about one draft. It stays when the panel reads that draft again (a 409 asks for that read at
// once), and goes when the card is given another draft.
watch(() => props.draft?.uuid, () => { zipMessage.value = '' })

/** One request; a refusal stays on the card as text, and a 409 has the panel read the draft again. */
async function downloadZip () {
    if (zipBusy.value || !zipOffered.value) return
    zipBusy.value = true
    zipMessage.value = ''
    const asked = props.draft.uuid
    try {
        const result = await fetchPackageFile('draft-zip', draftZipUrl(asked),
            packageFallbackName('draft-zip', props.draft.plannedVersion), { writable: props.isWritable })
        if (result.ok) saveFile(result.blob, result.fileName)
        else if (props.draft?.uuid === asked) {
            // said only on the card of the draft that was asked for
            zipMessage.value = result.message
            if (result.status === 409) emit('refresh')
        }
    } catch (err: any) {
        // the browser refused the save: a constant sentence, never the thrown text
        console.error(err)
        if (props.draft?.uuid === asked) zipMessage.value = DOWNLOAD_NOT_ASKED
    } finally {
        zipBusy.value = false
    }
}

/** A part's raw download, named by the server's Content-Disposition (cleaned), else the fallback name. */
async function download (part: DraftPartDownload) {
    try {
        const file = await downloadArtifactFile(artifactDownloadUrl(part.uuid, true))
        saveBlob(file.bytes, contentDispositionFileName(file.disposition, part.fallbackName), file.mediaType || undefined)
    } catch (err: any) {
        console.error(err)
        notification.error({ content: 'Download failed: ' + String(err?.message ?? err), duration: 5000 })
    }
}
</script>

<style scoped>
.submission-draft-card {
    border: 1px solid var(--n-border-color, #e0e0e6);
    border-radius: 4px;
    padding: 8px;
    margin-bottom: 0.5rem;
}
.draft-heading {
    font-weight: 600;
    margin-bottom: 4px;
}
.draft-line {
    margin-top: 4px;
}
.draft-reason {
    white-space: pre-wrap;
}
.draft-stale-lines {
    margin: 4px 0 0 1rem;
}
.draft-readiness-row {
    margin-top: 2px;
}
.draft-readiness-row-stale .draft-readiness-text, .draft-readiness-row-stale .draft-readiness-items {
    opacity: 0.55;
}
.draft-readiness-stale-line {
    font-style: italic;
}
.draft-stale-count-note {
    margin-top: 4px;
    font-size: 12px;
}
.draft-edit-actions {
    display: flex;
    gap: 8px;
}
.draft-reason-change {
    margin-left: 1rem;
    white-space: pre-wrap;
}
.draft-readiness-no-source {
    margin-left: 8px;
    font-size: 12px;
}
.draft-readiness-sentence {
    margin-left: 1rem;
    font-size: 12px;
}
.draft-readiness-items {
    margin: 2px 0 0 1rem;
    padding-left: 1rem;
    font-size: 12px;
}
.draft-diff-line {
    margin-left: 1rem;
    word-break: break-all;
}
.draft-parts {
    margin-top: 6px;
    border-collapse: collapse;
}
.draft-parts th, .draft-parts td {
    padding: 2px 8px;
    text-align: left;
}
/* FDAW-240: the gap of n-space medium (row 8px, column 12px), without its item wrappers */
.draft-actions {
    margin-top: 6px;
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: 8px 12px;
}
</style>
