// FDAW-385 (ARCHITECTURE round 5, 3.4 and 4.3): the draft whose build was made without the component classifications.
import { describe, expect, it, vi } from 'vitest'
vi.mock('./fetchClient', () => ({ fetchWithAuth: vi.fn() }))

import * as D from './submissionDrafts'

const WARNING = "ReARM could not read or apply your organization's component classifications when it made this build. Its SBOM also "
    + 'lists any component classified Dev, and has none of the suppliers, licences and descriptions set in ReARM. '
const draft = (over: any = {}, unavailable: boolean | null = true): any => ({
    uuid: 'd1', kind: 'FDA_PREMARKET', state: 'EDITING', revision: 2, plannedVersion: 1, job: { state: 'BUILT' },
    build: { builtAt: '2026-12-21T00:00:00Z', parts: [], classificationUnavailable: unavailable },
    changesSinceBuild: { count: 0, fingerprintEqual: true, movedLines: [] },
    readiness: { ruleSetVersion: '1', rows: [] }, ...over,
})
const buttons = (d: any, o: any = {}) => D.draftButtons(d, { writable: true, busy: false, lifecycle: 'ASSEMBLED', secondConfirmer: false, ...o })
const MUST_FIX = { ruleSetVersion: '1', rows: [{ rule: 'SBOM_SUPPLIER', severity: 'MUST_FIX', outcome: 'FAIL', text: 'x', items: [] }] }
const CHANGED = { count: 1, fingerprintEqual: false, movedLines: [] }

describe('draftClassificationWarning', () => {
    it('says to rebuild while editing', () => {
        expect(D.draftClassificationWarning(draft())).toBe(WARNING
            + 'Rebuild the draft: it cannot be finalized until a rebuild can read and apply them.')
    })
    it('says to return the draft first while it awaits confirmation', () => {
        expect(D.draftClassificationWarning(draft({ state: 'AWAITING_CONFIRMATION' }))).toBe(WARNING
            + 'Return the draft to editing and rebuild it: it cannot be finalized until a rebuild can read and apply them.')
    })
    it('is null without the flag, without a build and without a draft', () => {
        for (const d of [draft({}, null), draft({}, false), draft({ build: null }), null]) {
            expect(D.draftClassificationWarning(d)).toBeNull()
        }
    })
})

describe('draftButtons of a marked build', () => {
    it('editing: Finalize is off with Rebuild first, and on without the mark', () => {
        expect(buttons(draft()).finalize).toEqual({ shown: true, disabled: true, title: 'Rebuild first' })
        expect(buttons(draft({}, null)).finalize).toEqual({ shown: true, disabled: false, title: '' })
    })
    it('awaiting confirmation: Finalize is off and says to return the draft', () => {
        const d = draft({ state: 'AWAITING_CONFIRMATION', confirmation: { actor: 'u1' } })
        expect(buttons(d, { secondConfirmer: true, currentUser: 'u2' }).finalize).toEqual({ shown: true, disabled: true,
            title: 'Return the draft to editing and rebuild; the component classifications could not be read or applied for this build' })
    })
    it('Confirm and Rebuild do not change', () => {
        const b = buttons(draft(), { secondConfirmer: true })
        expect(b.confirm).toEqual({ shown: true, disabled: false, title: '' })
        expect(b.rebuild).toEqual({ shown: true, disabled: false, title: '' })
    })
    it("the order is the server's: after the build in flight, before the confirmer, the inputs and the readiness", () => {
        const awaiting = { state: 'AWAITING_CONFIRMATION', confirmation: { actor: 'u1' }, changesSinceBuild: CHANGED, readiness: MUST_FIX }
        expect(buttons(draft({ ...awaiting, job: { state: 'RUNNING' } }), { secondConfirmer: true, currentUser: 'u1' }).finalize.title)
            .toBe(D.REBUILD_IN_PROGRESS_TITLE)
        expect(buttons(draft(awaiting), { secondConfirmer: true, currentUser: 'u1' }).finalize.title)
            .toBe(D.RETURN_AND_REBUILD_CLASSIFICATION_TITLE)
    })
})
