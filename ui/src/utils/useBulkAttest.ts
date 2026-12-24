import { ref, type Ref } from 'vue'
import gql from 'graphql-tag'
import { loadSbomComponentsPage } from './sbomComponentsQuery'
import type { SupportAttestationFilter } from './sbomComponentsQuery'
import type { SupportGapFilterInput } from './supportGaps'
import { classifyGraphqlError, isSchemaDriftError } from './graphqlDriftFallback'
import type { DriftFallbackClient } from './graphqlDriftFallback'
import type { MutationClient } from './setSbomComponentSupport'
import type { LevelOfSupport, SupportParty } from './supportAttestationInput'
import { BULK_CLAIM_CONFLICT_ERROR, supportClaimsContradict } from './supportAttestationInput'
import { validateJustifiedUnknown } from './justifiedUnknownLabels'
import { walkedRowOf } from './bulkSweepForecast'
import type { WalkedRow } from './bulkSweepForecast'

// One definition of the backend enums, shared with the per-component form. A local copy
// would be a second place for them to drift from the schema, and this feature has already
// shipped two invented members that reached the operator as "your server is out of date".

/** Page size for the collect walk. */
export const BULK_WALK_LIMIT = 500

/**
 * Components per write.
 *
 * There is no server-side cap on the id list, and each item runs in its own REQUIRES_NEW
 * transaction so a batch holds no long lock. The real bound is wall-clock per request against
 * the ingress timeout, and per-item outcomes make a mid-batch failure recoverable. 200 keeps
 * a batch to a few seconds and means one 500-id collect page never fans out to more than
 * three writes.
 */
export const BULK_BATCH_SIZE = 200

/**
 * Ceiling on a single sweep.
 *
 * A browser is the wrong place to hold an unbounded id list, and an operator who has
 * accidentally cleared the filter should be stopped rather than served. Refusing beats
 * truncating: a silently truncated sweep would report success over a fraction of the release.
 */
export const BULK_MAX_IDS = 5000

export const BULK_SET_SUPPORT = gql`
    mutation bulkSetSbomComponentSupport(
        $sbomComponentUuids: [ID!]!
        $levelOfSupport: LevelOfSupport
        $justification: String
        $supportParty: SupportParty
        $endOfGuaranteedSupportDate: String
        $endOfSupportDate: String
        $endOfLifeDate: String
        $reason: String
        $assessedAt: String
        $endOfSupportUnknown: JustifiedUnknownInput
    ) {
        bulkSetSbomComponentSupport(
            sbomComponentUuids: $sbomComponentUuids
            levelOfSupport: $levelOfSupport
            justification: $justification
            supportParty: $supportParty
            endOfGuaranteedSupportDate: $endOfGuaranteedSupportDate
            endOfSupportDate: $endOfSupportDate
            endOfLifeDate: $endOfLifeDate
            reason: $reason
            assessedAt: $assessedAt
            endOfSupportUnknown: $endOfSupportUnknown
        ) {
            bulkAct
            matchedCount
            appliedCount
            skippedCount
            failedCount
            results { sbomComponentUuid outcome message }
        }
    }`

/**
 * NO supportNotes argument, deliberately.
 *
 * Notes are stored against a milestone and are the evidence for THAT date on THAT component.
 * A fan-out cannot carry per-component evidence: one notes string applied to hundreds of
 * components would assert the same act of checking for every one of them. Bulk is for the
 * unattested backlog -- level, basis, party -- and the per-component form is where evidence
 * belongs.
 */
export interface BulkAttestInput {
    levelOfSupport?: LevelOfSupport | null
    justification?: string | null
    party?: SupportParty | null
    endOfGuaranteedSupportDate?: string | null
    endOfSupportDate?: string | null
    endOfLifeDate?: string | null
    /**
     * End of support is a DATE or a JUSTIFIED UNKNOWN, never both (FDAW-14 3.2 item 2): the
     * mode decides which of the two the call carries, so a date left in the picker after
     * switching to Justified unknown is not sent.
     */
    endOfSupportMode?: 'DATE' | 'UNKNOWN'
    endOfSupportUnknownCode?: string | null
    endOfSupportUnknownText?: string | null
    reason?: string | null
    /**
     * ONE instant for the whole sweep, captured when the operator confirms.
     *
     * Omitting it makes the server stamp `now` inside each per-item transaction, so 800
     * components carry 800 slightly different assessment instants SPREAD ACROSS the sweep --
     * a record that reads as a stream of individual assessments rather than the one action
     * it was. The instant is what the exported BOM publishes as "a human looked, and when".
     */
    assessedAt?: string | null
}

export interface BulkOutcome {
    applied: number
    skippedAttested: number
    skippedRoot: number
    /** A justified-unknown sweep reached a component that already holds an end of support (FDAW-14). */
    skippedHasEndOfSupport: number
    /** A supplier sweep reached a component with a supplier entered by a person or given by an overlay rule (FDAW-15). */
    skippedHasSupplier: number
    failed: number
    /** What the selector matched (selector form); the ids sent (explicit form). */
    matched: number
    /** The bulk acts the server minted: one per call, so one per batch on the explicit form. */
    bulkActs: string[]
    results: Array<{ sbomComponentUuid: string, outcome: string, message: string | null }>
    /** Outcomes this build does not recognise, so the counters cannot silently stop summing. */
    unknownOutcomes: number
    /** A batch threw; earlier batches still landed. */
    aborted: boolean
    /** The operator stopped it between batches; everything already sent has landed. */
    stoppedEarly: boolean
    error: string | null
    /**
     * Whether re-running the same sweep can complete the remainder. False for schema drift
     * (the server will never accept it) and for a refused re-entry (another sweep owns the
     * work). The distinction is carried here rather than left to the UI to infer from the
     * message text: "re-running is safe and completes the remainder" is actively false
     * advice on a drifted server, and telling an operator to retry a write that cannot
     * succeed is worse than saying nothing.
     */
    retryable: boolean
    /**
     * True when anything came back SKIPPED_ATTESTED. On a fresh walk that should be zero --
     * the walk collected only UNATTESTED components -- so a non-zero count means somebody
     * attested one between the walk and the write. Surfaced rather than hidden: it tells the
     * operator their sweep raced a colleague.
     */
    concurrentWriteDetected: boolean
}

/** The per-item outcomes this build knows (user.graphqls SbomComponentSupportBulkResult). */
export type BulkItemOutcome = 'APPLIED' | 'SKIPPED_ATTESTED' | 'SKIPPED_ROOT' | 'SKIPPED_HAS_END_OF_SUPPORT'
    | 'SKIPPED_HAS_SUPPLIER' | 'FAILED'

/**
 * One reading of a server outcome, shared by the counters in `submit` and by
 * `groupNotWritten`, so the totals and the "Not written" list cannot classify differently.
 * Null for an outcome this build does not know: counted as unknown, never dropped.
 */
export function classifyBulkOutcome (outcome: string): BulkItemOutcome | null {
    return outcome === 'APPLIED' || outcome === 'SKIPPED_ATTESTED' || outcome === 'SKIPPED_ROOT'
        || outcome === 'SKIPPED_HAS_END_OF_SUPPORT' || outcome === 'SKIPPED_HAS_SUPPLIER'
        || outcome === 'FAILED' ? outcome : null
}

/**
 * Folds one response's per-item results into the counters, with no silent else: a future or
 * misspelled outcome is counted as unknown so the counters keep summing to results.length.
 * Shared by the explicit batches and the one selector call.
 */
export function tallyBulkResponse (out: BulkOutcome, r: any): void {
    out.results.push(...r.results)
    if (r.bulkAct) out.bulkActs.push(r.bulkAct)
    for (const item of r.results) {
        const known = classifyBulkOutcome(item.outcome)
        if (known === 'APPLIED') out.applied += 1
        else if (known === 'SKIPPED_ATTESTED') out.skippedAttested += 1
        else if (known === 'SKIPPED_ROOT') out.skippedRoot += 1
        else if (known === 'SKIPPED_HAS_END_OF_SUPPORT') out.skippedHasEndOfSupport += 1
        else if (known === 'SKIPPED_HAS_SUPPLIER') out.skippedHasSupplier += 1
        else if (known === 'FAILED') out.failed += 1
        else out.unknownOutcomes += 1
    }
}

/**
 * The support facts of a bulk call, the same for the explicit and the selector form. Exactly
 * one of endOfSupportDate and endOfSupportUnknown is non-null at most, chosen by the mode.
 */
export function bulkSupportVariables (input: BulkAttestInput): Record<string, unknown> {
    const unknown = input.endOfSupportMode === 'UNKNOWN' && input.endOfSupportUnknownCode
        ? { code: input.endOfSupportUnknownCode, text: (input.endOfSupportUnknownText || '').trim() || null }
        : null
    return {
        levelOfSupport: input.levelOfSupport || null,
        justification: input.justification || null,
        supportParty: input.party || null,
        endOfGuaranteedSupportDate: input.endOfGuaranteedSupportDate || null,
        endOfSupportDate: input.endOfSupportMode === 'UNKNOWN' ? null : (input.endOfSupportDate || null),
        endOfLifeDate: input.endOfLifeDate || null,
        endOfSupportUnknown: unknown,
        reason: input.reason || null,
        assessedAt: input.assessedAt || null
    }
}

/** A fresh outcome with every counter at zero. */
export function newBulkOutcome (): BulkOutcome {
    return {
        applied: 0, skippedAttested: 0, skippedRoot: 0, skippedHasEndOfSupport: 0, skippedHasSupplier: 0,
        failed: 0, matched: 0,
        bulkActs: [], results: [], aborted: false, error: null, concurrentWriteDetected: false,
        stoppedEarly: false, unknownOutcomes: 0, retryable: false
    }
}

/** How many components the confirmation shows by name. A count alone hides a wrong filter. */
export const SAMPLE_SIZE = 10

/** The empty form. One definition, so adding a field cannot miss the reset site. */
export function emptyBulkForm (): BulkAttestInput {
    return {
        levelOfSupport: null, party: null, justification: '',
        endOfSupportDate: null, reason: '',
        endOfSupportMode: 'DATE', endOfSupportUnknownCode: null, endOfSupportUnknownText: ''
    }
}

export interface BulkCollectResult {
    ids: string[]
    /** Refused outright -- too large, drift, or an error. `ids` is empty. */
    refused: boolean
    /** The filter's total from the server, for "800 of 2,431 undisclosed". */
    backlogTotal: number
    sample: Array<{ uuid: string, name: string, version: string }>
    /**
     * A name for EVERY collected id, not only the sample. The walk is the only moment the UI
     * holds the names; the done stage needs them to name each entry that was not written, and
     * re-querying after the write would read the list the sweep just changed.
     */
    labels: Record<string, BulkLabel>
    /** FDAW-377: per collected id, what the server decides a sweep on: end of support, withdrawn, attested. */
    walked: Record<string, WalkedRow>
}

/** The name and version a collected id was listed under. */
export interface BulkLabel { name: string, version: string }

/**
 * Problems that would fail EVERY item, checked before a multi-minute walk.
 *
 * Without this the operator picks ABANDONED, leaves the basis blank, waits for the walk, and
 * gets back 800 identical FAILED outcomes -- the server rejects a negative level with no
 * justification per item, and rejects a wholly empty attestation as "must record something".
 */
export function validateBulkInput (input: BulkAttestInput): string[] {
    const out: string[] = []
    const hasBasis = !!(input.justification && input.justification.trim())
    const unknownMode = input.endOfSupportMode === 'UNKNOWN'
    const hasDate = !!(input.endOfGuaranteedSupportDate || (!unknownMode && input.endOfSupportDate)
        || input.endOfLifeDate)
    const hasUnknown = unknownMode && !!input.endOfSupportUnknownCode
    if (!input.levelOfSupport && !hasDate && !hasBasis && !hasUnknown) {
        out.push('Record something: a level of support, a date, a justified unknown, or a justification.')
    }
    if (unknownMode && !input.endOfSupportUnknownCode) {
        out.push('Choose why the end-of-support date cannot be given, or switch back to Date.')
    }
    if (hasUnknown) out.push(...validateJustifiedUnknown(input.endOfSupportUnknownCode, input.endOfSupportUnknownText))
    // FDAW-161 3.4: the server refuses the pair in bulk; say so before the walk
    if (hasUnknown && supportClaimsContradict(input.levelOfSupport, input.endOfSupportUnknownCode)) out.push(BULK_CLAIM_CONFLICT_ERROR)
    // Mandatory for a sweep even though the server only demands it for un-retracting.
    // Nothing else in the record distinguishes one action across 800 components from 800
    // individual judgements: assessmentSource is MANUAL either way. reason is per-write,
    // audit-only and never exported, which makes it the right carrier for the method.
    if (!input.reason || !input.reason.trim()) {
        out.push('A bulk sweep needs a reason. It is written to every audit row and is the'
            + ' only record of why this batch happened -- and the only thing that marks these'
            + ' as one action rather than hundreds of separate judgements.')
    }
    if ((input.levelOfSupport === 'NO_LONGER_MAINTAINED'
            || input.levelOfSupport === 'ABANDONED') && !hasBasis) {
        out.push(`A level of ${input.levelOfSupport} is a negative claim about someone else's`
            + ' project, so it needs a justification -- and in a sweep that one basis is'
            + ' asserted for every component selected.')
    }
    return out
}

function emptyOutcome (why: string): BulkOutcome {
    return { ...newBulkOutcome(), aborted: true, error: why }
}

/**
 * FDAW-377: the ids of the ATTESTED slice of the same search and gap group. The page query's ATTESTED code is the
 * gauge predicate, the one runBulk reports SKIPPED_ATTESTED on. Throws rather than loops, like the walk.
 */
export async function attestedSliceIds (client: DriftFallbackClient, releaseUuid: string, search: string,
    gap: SupportGapFilterInput | null): Promise<Set<string>> {
    const out = new Set<string>()
    let after: string | null = null
    for (let pages = 0; ; pages++) {
        if (pages > Math.ceil(BULK_MAX_IDS / BULK_WALK_LIMIT)) {
            throw new Error('The attested part of this selection did not end. Bulk attest stopped rather than looping.')
        }
        const page = await loadSbomComponentsPage(client, releaseUuid, {
            attestation: 'ATTESTED', search, limit: BULK_WALK_LIMIT, after, gap
        })
        for (const row of page.items) if (row.sbomComponentUuid) out.add(row.sbomComponentUuid)
        if (!page.hasMore || !page.endCursor) return out
        if (!page.items.length) {
            throw new Error('The server returned an empty page while reporting more results. Bulk attest stopped'
                + ' rather than looping.')
        }
        after = page.endCursor
    }
}

/**
 * Bulk support attestation: walk a filter, collect ids, write them in batches.
 *
 * The shape is collect-then-write and the reasoning is in `collect`. Everything else here
 * exists because a sweep writes a regulatory claim across up to five thousand components on
 * one operator action, so every ambiguous state has to resolve toward refusing.
 */
export function useBulkAttest () {
    const collecting = ref(false)
    const submitting = ref(false)
    const collected: Ref<string[]> = ref([])
    const progress = ref(0)
    const error: Ref<string | null> = ref(null)
    const sample: Ref<Array<{ uuid: string, name: string, version: string }>> = ref([])
    const labels: Ref<Record<string, BulkLabel>> = ref({})
    const backlogTotal = ref(0)
    let cancelRequested = false

    /** Stop after the batch in flight. Nothing already sent can be recalled. */
    function requestCancel (): void { cancelRequested = true }

    /**
     * Walk the filter and collect ids. WRITES NOTHING.
     *
     * Collect-then-write, never interleaved. A keyset cursor is safe to walk while writing,
     * but every APPLIED removes a row from the UNATTESTED set the cursor is walking, and a
     * walk that does not write cannot be wrong about that at all. Obvious beats clever on a
     * surface that records a regulatory claim.
     */
    async function collect (
        client: DriftFallbackClient,
        releaseUuid: string,
        attestation: SupportAttestationFilter,
        search: string,
        // FDAW-22: the applied gap group, sent on every page, so the walk visits only that group
        gap: SupportGapFilterInput | null = null
    ): Promise<BulkCollectResult> {
        collecting.value = true
        error.value = null
        collected.value = []
        sample.value = []
        labels.value = {}
        backlogTotal.value = 0
        const ids: string[] = []
        const found: Record<string, BulkLabel> = {}
        const comps: Record<string, any> = {}
        let attested = new Set<string>()
        let after: string | null = null
        let refused = false
        try {
            for (;;) {
                const page = await loadSbomComponentsPage(client, releaseUuid, {
                    attestation, search, limit: BULK_WALK_LIMIT, after, gap
                })
                if (!ids.length) backlogTotal.value = page.totalCount
                // Refused on the FIRST page when the server already says the set is too big,
                // rather than after eleven round trips that fetch full component rows to
                // keep one field each.
                if (page.totalCount > BULK_MAX_IDS) {
                    refused = true
                    error.value = `This selection has ${page.totalCount} components, more than`
                        + ` the ${BULK_MAX_IDS} a browser sweep will attempt. Narrow it with`
                        + ' the search box and sweep in parts.'
                    break
                }
                const before = ids.length
                for (const row of page.items) {
                    // Skip rather than substitute the component uuid: the two are equal today
                    // but the mutation wants sbom_components.uuid, and guessing manufactures
                    // a FAILED outcome out of missing data.
                    const id = row.sbomComponentUuid
                    if (!id) continue
                    ids.push(id)
                    const name = row.component?.name ?? '(unnamed)'
                    const version = row.component?.version ?? ''
                    // The first occurrence of a duplicate id wins, as the dedupe below keeps
                    // the first position.
                    if (!Object.prototype.hasOwnProperty.call(found, id)) found[id] = { name, version }
                    if (!Object.prototype.hasOwnProperty.call(comps, id)) comps[id] = row.component ?? null
                    if (sample.value.length < SAMPLE_SIZE) {
                        sample.value.push({ uuid: id, name, version })
                    }
                }
                if (!page.hasMore || !page.endCursor) break
                // A page that adds nothing while claiming more would loop forever. The
                // current server cannot do that, but the loop should not depend on a
                // server invariant to terminate.
                if (ids.length === before) {
                    refused = true
                    error.value = 'The server returned an empty page while reporting more'
                        + ' results. Bulk attest stopped rather than looping.'
                    break
                }
                after = page.endCursor
            }
            // FDAW-377: which walked rows the server counts attested, for the confirm's forecast. A failure refuses.
            if (!refused) {
                attested = attestation === 'ATTESTED' ? new Set(ids)
                    : attestation === 'UNATTESTED' ? new Set<string>()
                        : await attestedSliceIds(client, releaseUuid, search, gap)
            }
        } catch (err: any) {
            refused = true
            error.value = err?.message || String(err)
        } finally {
            collecting.value = false
        }
        // NO ids when refusing. Handing back a partial list next to a flag invites a caller
        // to destructure { ids } and sweep a truncated set -- exactly the silent partial the
        // refusal exists to prevent.
        if (refused) {
            return { ids: [], refused: true, backlogTotal: backlogTotal.value, sample: [], labels: {}, walked: {} }
        }
        // Deduped. A duplicate straddling two batches is written twice, and the second write
        // re-asserts and re-dates the attestation the first just made -- the server dedupes
        // only within one request.
        const unique = Array.from(new Set(ids))
        const walked: Record<string, WalkedRow> = {}
        for (const id of unique) walked[id] = walkedRowOf(comps[id], attested.has(id))
        collected.value = unique
        labels.value = found
        return {
            ids: unique, refused: false, backlogTotal: backlogTotal.value, sample: sample.value,
            labels: found, walked
        }
    }

    /** Write in batches, aggregating per-item outcomes. */
    async function submit (
        client: MutationClient,
        ids: string[],
        input: BulkAttestInput,
        sweptFilter: SupportAttestationFilter = 'UNATTESTED'
    ): Promise<BulkOutcome> {
        // Checked, not merely set. Two concurrent submits with the same ids both see an
        // empty already-attested set server-side and both write, so the second re-asserts
        // and re-dates an attestation the first just made.
        if (submitting.value) return emptyOutcome('a sweep is already running')
        // Checked HERE, not only in the caller's gate. validateBulkInput was exported and
        // never called by the composable, so the mandatory-reason rule lived entirely in
        // ReleaseView's disabled-button binding -- and the server accepts a null reason. A
        // second caller, or a refactor of that binding, would silently write a sweep whose
        // audit rows say nothing about why it happened, which is the one thing that marks
        // thousands of writes as a single act rather than thousands of separate judgements.
        // The composable is the reusable unit, so the invariant belongs on it.
        const invalid = validateBulkInput(input)
        if (invalid.length) return emptyOutcome(invalid.join(' '))
        submitting.value = true
        cancelRequested = false
        // One composable, one place to read a failure from. Leaving a failed collect's
        // message on screen through a successful submit is its own kind of wrong answer.
        error.value = null
        progress.value = 0
        const out: BulkOutcome = newBulkOutcome()
        out.matched = ids.length
        try {
            for (let i = 0; i < ids.length; i += BULK_BATCH_SIZE) {
                // Checked between batches, never mid-batch: a batch already sent has already
                // committed, item by item, so there is nothing to stop. "Stop after the
                // current batch" is the only honest offer.
                if (cancelRequested) { out.stoppedEarly = true; break }
                const slice = ids.slice(i, i + BULK_BATCH_SIZE)
                const resp = await client.mutate({
                    mutation: BULK_SET_SUPPORT,
                    variables: { sbomComponentUuids: slice, ...bulkSupportVariables(input) }
                })
                const r = (resp.data as any)?.bulkSetSbomComponentSupport
                if (!r) throw new Error('the server returned no result for this batch')
                // No silent else inside: a future or misspelled outcome would otherwise be
                // counted nowhere, so the counters would stop summing to results.length.
                tallyBulkResponse(out, r)
                progress.value = Math.min(i + slice.length, ids.length)
            }
        } catch (err: any) {
            // A write must never degrade: a drifted server means the sweep cannot be
            // performed, not that it should be attempted narrower. Named, so the operator
            // knows it is the server and not their input.
            //
            // KEPT after the CE schema sync, unlike the sibling drift paths deleted with it.
            // Those existed only because CE lacked a field and are unreachable now that it
            // does not. This one survives because it is the only place an ATTEMPTED WRITE is
            // marked unretryable: every other failure here is worth re-running -- already
            // attested components come back SKIPPED_ATTESTED -- but a server that cannot
            // accept the mutation never will, and "re-running completes the remainder" about
            // a write that can never succeed is worse than saying nothing.
            //
            // NARROWED to a classified validation verdict, deliberately not isSchemaDriftError.
            // That helper also returns true for a BARE HTTP 400, because per GraphQL-over-HTTP
            // 400 is the validation status even when an edge proxy has stripped the body --
            // sound for a READ that can retry narrower, wrong here. This deployment has a WAF
            // in front of /graphql that does exactly that stripping, and on such a 400 this
            // branch would assert the server lacks the mutation AND tell the operator not to
            // retry: a durable capability claim, plus discouragement from the one action that
            // fixes it. An unreadable 400 falls through to the generic branch below, which
            // keeps what landed and stays retryable.
            if (classifyGraphqlError(err) === 'validation') {
                out.aborted = true
                out.error = 'This server cannot perform a bulk attestation: it does not'
                    + ' support the bulk mutation, so nothing further was written.'
                out.retryable = false
                submitting.value = false
                out.concurrentWriteDetected = false
                return out
            }
            // Batches that landed are kept: the operator needs to know how much of the work
            // is done before deciding whether to re-run. Re-running is safe -- already
            // attested components come back SKIPPED_ATTESTED -- but only if they can see it.
            out.aborted = true
            out.error = err?.message || String(err)
            out.retryable = true
        } finally {
            submitting.value = false
        }
        // Only a race signal when the walk selected UNATTESTED components. Sweeping under
        // ALL returns SKIPPED_ATTESTED for every already-attested row by design, and so does
        // the recommended re-run after a partial failure. Telling the operator a colleague
        // intervened in either case would be crying wolf, and the wolf message names a
        // colleague.
        out.concurrentWriteDetected = sweptFilter === 'UNATTESTED' && out.skippedAttested > 0
        return out
    }

    return {
        collect, submit, requestCancel, validateBulkInput,
        collecting, submitting, collected, progress, error, sample, labels, backlogTotal
    }
}

/** Why an entry of a sweep was not written. */
export type NotWrittenReason = 'SKIPPED_ROOT' | 'SKIPPED_ATTESTED' | 'SKIPPED_HAS_END_OF_SUPPORT'
    | 'SKIPPED_HAS_SUPPLIER' | 'FAILED' | 'UNKNOWN' | 'NO_RESULT'

export interface NotWrittenEntry {
    uuid: string
    /** `name version`, or the uuid when the walk holds no name for it. */
    label: string
    /** The server's message for FAILED, the raw outcome for UNKNOWN, otherwise null. */
    detail: string | null
}

export interface NotWrittenGroup {
    reason: NotWrittenReason
    title: string
    explanation: string
    entries: NotWrittenEntry[]
}

const NOT_WRITTEN_ORDER: NotWrittenReason[] =
    ['SKIPPED_ROOT', 'SKIPPED_ATTESTED', 'SKIPPED_HAS_END_OF_SUPPORT', 'SKIPPED_HAS_SUPPLIER', 'FAILED', 'UNKNOWN',
        'NO_RESULT']

function notWrittenTitle (reason: NotWrittenReason, n: number): string {
    switch (reason) {
    case 'SKIPPED_ROOT':
        return `${n} skipped: the release's own ${n === 1 ? 'component' : 'components'}`
    case 'SKIPPED_ATTESTED': return `${n} skipped: already attested`
    case 'SKIPPED_HAS_END_OF_SUPPORT': return `${n} skipped: already hold an end of support`
    case 'SKIPPED_HAS_SUPPLIER': return `${n} skipped: already have a supplier entered by a person or a rule`
    case 'FAILED': return `${n} failed`
    case 'UNKNOWN': return `${n} with a result this version cannot interpret`
    case 'NO_RESULT': return `${n} with no result`
    }
}

/**
 * What NO_RESULT means depends on how the sweep ended, and must agree with the alerts beside
 * it: a sweep the server refused is never promised a re-run, and a stop between batches is
 * (retryable stays false on that path, so this cannot key on retryable alone).
 */
function noResultExplanation (outcome: BulkOutcome): string {
    if (outcome.aborted && outcome.retryable) {
        return 'The sweep stopped during their batch or before it. Those in the batch that'
            + ' failed may still have been written: re-running the same sweep reports any that'
            + ' were as already attested, and writes the rest.'
    }
    if (outcome.aborted) {
        return 'Not written: the sweep was refused, so nothing was written for them. The error'
            + ' above says why.'
    }
    if (outcome.stoppedEarly) {
        return 'Not sent: the sweep was stopped before their batch. Re-running the same sweep'
            + ' writes them; components already attested are skipped, not rewritten.'
    }
    return 'No result came back for them. Check them before relying on this sweep.'
}

const NOT_WRITTEN_EXPLANATION: Record<Exclude<NotWrittenReason, 'NO_RESULT'>, string> = {
    SKIPPED_ROOT: 'They are not counted by the FDA support checks and are left out of the'
        + ' coverage gauge; the export marks them as the release\'s own.',
    SKIPPED_ATTESTED: 'They were already attested when the sweep reached them; their'
        + ' attestations were left untouched.',
    SKIPPED_HAS_END_OF_SUPPORT: 'They already hold an end-of-support date or a justified unknown; a'
        + ' sweep never replaces either. Change them one by one in the component editor.',
    SKIPPED_HAS_SUPPLIER: 'They already have a supplier entered by a person or given by an overlay rule; a'
        + ' sweep never replaces one of those. Change them one by one in the Supplier and licence editor.',
    FAILED: 'Nothing was written for them. The message beside each entry is the server\'s.',
    UNKNOWN: 'They are counted in none of the totals above. Check them before relying on'
        + ' this sweep.'
}

/**
 * Every entry of a sweep that was not written, grouped by reason, in a fixed order.
 *
 * Pure, so the rules are tested here rather than in ReleaseView, which no spec mounts. An id
 * with no result is found by membership in the results, never by position: a batch answered
 * with a gap must not shift the blame onto the next id.
 */
export function groupNotWritten (
    ids: string[],
    outcome: BulkOutcome,
    labels: Record<string, BulkLabel>
): NotWrittenGroup[] {
    const byReason: Record<NotWrittenReason, NotWrittenEntry[]> = {
        SKIPPED_ROOT: [], SKIPPED_ATTESTED: [], SKIPPED_HAS_END_OF_SUPPORT: [], SKIPPED_HAS_SUPPLIER: [], FAILED: [],
        UNKNOWN: [], NO_RESULT: []
    }
    const labelOf = (uuid: string): string => {
        const l = Object.prototype.hasOwnProperty.call(labels, uuid) ? labels[uuid] : undefined
        return l ? `${l.name} ${l.version}`.trim() : uuid
    }
    const answered = new Set<string>()
    for (const r of outcome.results) {
        answered.add(r.sbomComponentUuid)
        const known = classifyBulkOutcome(r.outcome)
        if (known === 'APPLIED') continue
        const uuid = r.sbomComponentUuid
        if (known === 'SKIPPED_ROOT' || known === 'SKIPPED_ATTESTED' || known === 'SKIPPED_HAS_END_OF_SUPPORT'
                || known === 'SKIPPED_HAS_SUPPLIER') {
            byReason[known].push({ uuid, label: labelOf(uuid), detail: null })
        } else if (known === 'FAILED') {
            byReason.FAILED.push({ uuid, label: labelOf(uuid), detail: r.message || 'no reason given' })
        } else {
            // The same classifier and no-silent-else as the counters in submit, so this list
            // and unknownOutcomes agree.
            byReason.UNKNOWN.push({ uuid, label: labelOf(uuid), detail: String(r.outcome) })
        }
    }
    for (const uuid of ids) {
        if (!answered.has(uuid)) byReason.NO_RESULT.push({ uuid, label: labelOf(uuid), detail: null })
    }
    return NOT_WRITTEN_ORDER
        .filter(reason => byReason[reason].length > 0)
        .map(reason => ({
            reason,
            title: notWrittenTitle(reason, byReason[reason].length),
            explanation: reason === 'NO_RESULT'
                ? noResultExplanation(outcome)
                : NOT_WRITTEN_EXPLANATION[reason],
            entries: byReason[reason]
        }))
}
