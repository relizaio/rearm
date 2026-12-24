// The acts of the draft flow (task FDAW-32 3.5, after TEA-30 3.5.5), used by the release page's package
// section: Start, Rebuild, Discard, Confirm, Return to draft, Finalize, and Cancel of a Final head; and the
// four acts on a Final or Sent head (FDAW-10 3.7): Record as sent, Add timeline entry and Withdraw from the
// panel's forms, Add FDA number from one text input here. One act
// at a time per page (`busy`). Confirm and Finalize send the revision of the card that was clicked, read
// before the dialog opens, and require the statement to be ticked; Discard, Return to draft and Cancel
// require a reason. Every dialog is one SweetAlert2 options object with a constant title in `titleText`
// and the message in `text`: names reach it through teaOneLine, and a refused act shows the server's
// sentence as text (FDAW-32 3.0). No success dialog and no further mutation follow a refusal.
import { ref } from 'vue'
import Swal from 'sweetalert2'
import submissionQueries from './submissionQueries'
import {
    SubmissionNames, fdaNumberError, recordedFdaNumber, fdaNumberActLabel, submissionActErrorText, submissionCancelConfirm, submissionCancelKeepText, submissionCancelStillNamed,
    submissionCancelledDialog, SUBMISSION_CANCEL_CHANGED_TEXT, submissionReasonError, submissionWrittenText,
} from './submissions'
import {
    CONFIRMATION_STATEMENT, STATEMENT_REQUIRED, draftConfirmConfirm, draftDiscardConfirm, draftFinalizeConfirm, draftReturnConfirm,
    draftDocumentationLevelVariables, draftReasonEditVariables, draftStartVariables, type DraftReasonEditForm, type DraftStartForm,
} from './submissionDrafts'
import { graphqlRefusalText } from './graphqlErrorText'

export interface SubmissionActsDeps {
    client: { query: (o: any) => Promise<any>, mutate: (o: any) => Promise<any> }
    reload: () => unknown
}

function reasonOf (value: unknown): string {
    return typeof value === 'string' ? value.trim() : ''
}

/** The reason textarea of Discard, Return to draft and Cancel. */
function reasonInput (cancelButtonText: string) {
    return { input: 'textarea' as const, inputLabel: 'Reason (required)', inputAttributes: { maxlength: '2048' },
        inputValidator: (v: string) => submissionReasonError(v, true), showCancelButton: true, cancelButtonText,
        confirmButtonColor: '#d33' }
}

/** The statement checkbox of Confirm and Finalize. */
function statementInput () {
    return { input: 'checkbox' as const, inputValue: 0, inputPlaceholder: CONFIRMATION_STATEMENT,
        inputValidator: (v: any) => (v ? undefined : STATEMENT_REQUIRED), showCancelButton: true, cancelButtonText: 'Cancel' }
}

function errorDialog (err: any) {
    console.error(err)
    Swal.fire({ titleText: 'Not done', text: submissionActErrorText(err), icon: 'warning' })
}

export function useSubmissionActs (deps: SubmissionActsDeps) {
    const busy = ref(false)

    /** Sends one mutation; the act's result, or null after the error dialog. */
    async function send (mutation: any, variables: Record<string, any>, field: string): Promise<any | null> {
        try {
            const resp: any = await deps.client.mutate({ mutation, variables })
            return resp?.data?.[field] ?? {}
        } catch (err: any) {
            errorDialog(err)
            return null
        }
    }

    /** One act at a time: a call while another runs sends nothing and answers undefined. */
    async function oneAtATime<T> (run: () => Promise<T>): Promise<T | undefined> {
        if (busy.value) return undefined
        busy.value = true
        try {
            return await run()
        } finally {
            busy.value = false
        }
    }

    /** Start a draft from the panel's form, then request its first rebuild; true when startDraft succeeded. */
    async function start (release: string, kind: string, form: DraftStartForm): Promise<boolean> {
        const answered = await oneAtATime(async () => {
            const started = await send(submissionQueries.StartDraftGql, draftStartVariables(release, kind, form), 'startDraft')
            if (started) {
                const draft = started?.draft?.uuid
                if (draft) await send(submissionQueries.RebuildDraftGql, { draft }, 'rebuildDraft')
            }
            await deps.reload()
            return Boolean(started)
        })
        return answered === true
    }

    async function rebuild (draft: any) {
        await oneAtATime(async () => {
            await send(submissionQueries.RebuildDraftGql, { draft: draft.uuid }, 'rebuildDraft')
            await deps.reload()
        })
    }

    async function discard (draft: any, names: SubmissionNames) {
        await oneAtATime(async () => {
            const answer: any = await Swal.fire({ ...draftDiscardConfirm(draft, names), icon: 'warning',
                ...reasonInput('Keep draft') })
            if (!answer?.isConfirmed) return
            await send(submissionQueries.DiscardDraftGql, { draft: draft.uuid, reason: reasonOf(answer.value) }, 'discardDraft')
            await deps.reload()
        })
    }

    async function confirm (draft: any, names: SubmissionNames) {
        await oneAtATime(async () => {
            const expectedRevision = draft.revision
            const answer: any = await Swal.fire({ ...draftConfirmConfirm(draft, names), icon: 'question', ...statementInput() })
            if (!answer?.isConfirmed) return
            await send(submissionQueries.ConfirmDraftGql, { draft: draft.uuid, expectedRevision }, 'confirmDraft')
            await deps.reload()
        })
    }

    async function returnToEditing (draft: any, names: SubmissionNames) {
        await oneAtATime(async () => {
            const answer: any = await Swal.fire({ ...draftReturnConfirm(draft, names), icon: 'warning', ...reasonInput('Cancel') })
            if (!answer?.isConfirmed) return
            await send(submissionQueries.ReturnDraftToEditingGql, { draft: draft.uuid, reason: reasonOf(answer.value) },
                'returnDraftToEditing')
            await deps.reload()
        })
    }

    /**
     * FDAW-173 3.3: Change reason from the panel's modal, at the revision the modal read when it opened. A refusal is
     * answered as the server's sentence for the modal to keep showing (no dialog); success reads the panel again.
     */
    async function changeReason (draft: any, revision: number, form: DraftReasonEditForm): Promise<{ ok: boolean, error: string | null }> {
        const answered = await oneAtATime(async () => {
            try {
                await deps.client.mutate({ mutation: submissionQueries.ChangeDraftReasonGql,
                    variables: draftReasonEditVariables(draft, revision, form) })
            } catch (err: any) {
                console.error(err)
                return { ok: false, error: graphqlRefusalText(err) }
            }
            await deps.reload()
            return { ok: true, error: null }
        })
        return answered ?? { ok: false, error: null }
    }

    /**
     * FDAW-230 3.7: Edit documentation level from the panel's modal, at the revision the modal read when it opened; null
     * clears it. A refusal is answered as the server's sentence for the modal to keep showing; success reads the panel again.
     */
    async function changeDocumentationLevel (draft: any, revision: number, level: string | null): Promise<{ ok: boolean, error: string | null }> {
        const answered = await oneAtATime(async () => {
            try {
                await deps.client.mutate({ mutation: submissionQueries.ChangeDraftDocumentationLevelGql,
                    variables: draftDocumentationLevelVariables(draft, revision, level) })
            } catch (err: any) {
                console.error(err)
                return { ok: false, error: graphqlRefusalText(err) }
            }
            await deps.reload()
            return { ok: true, error: null }
        })
        return answered ?? { ok: false, error: null }
    }

    /**
     * Finalize of a draft (FDAW-316 3.1): the version number the mutation wrote when it answered with a positive
     * integer one; null when the dialog was dismissed, the mutation was refused, or no integer version came back.
     */
    async function finalize (draft: any, names: SubmissionNames, secondConfirmer: boolean | null): Promise<number | null> {
        const written = await oneAtATime(async (): Promise<number | null> => {
            const expectedRevision = draft.revision
            const answer: any = await Swal.fire({ ...draftFinalizeConfirm(draft, names, secondConfirmer), icon: 'question',
                ...statementInput() })
            if (!answer?.isConfirmed) return null
            const result = await send(submissionQueries.FinalizeDraftGql, { draft: draft.uuid, expectedRevision }, 'finalizeDraft')
            if (result) Swal.fire({ titleText: 'Submission', text: submissionWrittenText(result), icon: 'success' })
            await deps.reload()
            const n = result?.version?.version
            return Number.isInteger(n) && n > 0 ? n : null
        })
        return written ?? null
    }

    async function cancel (head: any, names: SubmissionNames) {
        await oneAtATime(async () => {
            const answer: any = await Swal.fire({ ...submissionCancelConfirm(head, names), icon: 'warning',
                ...reasonInput(submissionCancelKeepText(head)) })
            if (!answer?.isConfirmed) return
            // FDAW-402 F-1: cancelSubmission names no version; send only while the head is the one the dialog named
            let fresh: any
            try {
                const resp: any = await deps.client.query({ query: submissionQueries.SubmissionsOfReleaseGql,
                    variables: { release: head?.release }, fetchPolicy: 'no-cache' })
                fresh = (resp?.data?.submissionsOfRelease ?? []).find((h: any) => h?.uuid === head?.uuid)
            } catch (err: any) {
                errorDialog(err)
                await deps.reload()
                return
            }
            if (!submissionCancelStillNamed(head, fresh)) {
                Swal.fire({ titleText: 'Not done', text: SUBMISSION_CANCEL_CHANGED_TEXT, icon: 'warning' })
                await deps.reload()
                return
            }
            const result = await send(submissionQueries.CancelSubmissionGql, { submission: head.uuid, reason: reasonOf(answer.value) },
                'cancelSubmission')
            if (result) {
                // FDAW-402 F-5: the options stay an object literal at the call (teaSurfacesContract dialog rule)
                const done = submissionCancelledDialog(head, result)
                Swal.fire({ titleText: done.titleText, text: done.text, icon: done.icon })
            }
            await deps.reload()
        })
    }

    /** One act of a panel form (FDAW-10 3.7): true when the server took it; reload after either way. */
    async function formAct (mutation: any, variables: Record<string, any>, field: string, done: string): Promise<boolean> {
        const answered = await oneAtATime(async () => {
            const result = await send(mutation, variables, field)
            if (result) Swal.fire({ titleText: 'Submission', text: done, icon: 'success' })
            await deps.reload()
            return Boolean(result)
        })
        return answered === true
    }

    /** Record as sent, from the panel's form: the variables carry the version shown. */
    function recordSent (variables: Record<string, any>): Promise<boolean> {
        return formAct(submissionQueries.RecordSubmissionSentGql, variables, 'recordSubmissionSent', 'Recorded as sent.')
    }

    /** Add timeline entry, from the panel's form. */
    function addTimelineEntry (variables: Record<string, any>): Promise<boolean> {
        return formAct(submissionQueries.AddTimelineEntryGql, variables, 'addTimelineEntry', 'Timeline entry added.')
    }

    /** Withdraw the Sent version at FDA, from the panel's form. */
    function withdrawSent (variables: Record<string, any>): Promise<boolean> {
        return formAct(submissionQueries.WithdrawSubmissionGql, variables, 'withdrawSubmission', 'Withdrawn at FDA.')
    }

    /** Add FDA number: one text input (the object form, no html), the number as typed after the strip. */
    async function addFdaNumber (head: any) {
        await oneAtATime(async () => {
            const current = recordedFdaNumber(head)
            const label = fdaNumberActLabel(head)
            const version = 'The FDA number of the Sent version v' + (head?.currentSentVersion ?? '')
            const answer: any = await Swal.fire({ titleText: label, text: current
                ? version + ' is ' + current + '. The new number replaces it; the timeline keeps the previous one.'
                : version + '.', icon: 'question', input: 'text' as const, inputLabel: 'FDA number',
            ...(current ? { inputValue: current } : {}),
            inputAttributes: { maxlength: '32' },
            inputValidator: (v: string) => fdaNumberError(v, true)
                ?? (current && v.trim() === current ? 'This is the FDA number already recorded' : null),
            showCancelButton: true, cancelButtonText: 'Cancel', confirmButtonText: label })
            if (!answer?.isConfirmed) return
            const result = await send(submissionQueries.AddFdaNumberGql, { submission: head.uuid, fdaNumber: reasonOf(answer.value),
                reason: null }, 'addFdaNumber')
            if (result) Swal.fire({ titleText: 'Submission', text: current ? 'FDA number changed.' : 'FDA number added.', icon: 'success' })
            await deps.reload()
        })
    }

    return { busy, start, rebuild, discard, confirm, returnToEditing, changeReason, changeDocumentationLevel, finalize, cancel, recordSent, addTimelineEntry,
        withdrawSent, addFdaNumber }
}
