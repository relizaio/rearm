// @vitest-environment happy-dom
//
// FDAW-24 row 8: the organization list's rows (3.5) for the four row shapes, the Sent day of the current Sent
// version, the unknown kind and component, and no uuid in any row text.
import { describe, expect, it, vi } from 'vitest'

vi.mock('./fetchClient', () => ({ fetchWithAuth: vi.fn(), fetchArrayBufferWithAuth: vi.fn() }))
const { orgSubmissionRows, ORG_SUBMISSIONS_EMPTY, ORG_SUBMISSIONS_PAGE_SIZE, ORG_SUBMISSIONS_PRO_ONLY } = await import('./orgSubmissions')
const { packagePageRoute } = await import('./submissions')

const ORG = '0f0f0f0f-0000-4000-8000-00000000000f'
const R1 = '11111111-1111-4111-8111-111111111111'
const C1 = 'c1c1c1c1-0000-4000-8000-0000000000c1'
const D1 = 'd1d1d1d1-0000-4000-8000-0000000000d1'
const UUID = /[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/i

const SENT_HEAD = { uuid: 'aaaaaaaa-0000-4000-8000-00000000000a', kind: 'FDA_PREMARKET', state: 'SENT', latestVersion: 2,
    currentSentVersion: 2, fdaNumber: 'K263456', legacyState: null,
    versionStates: [{ version: 1, state: 'AMENDED', byVersion: 2, sentDate: '2026-11-01' }, { version: 2, state: 'SENT', sentDate: '2026-11-10' }] }
// a Final v2 over a Sent v1: the Sent day is v1's, the current Sent version
const FINAL_OVER_SENT = { ...SENT_HEAD, state: 'FINAL', currentSentVersion: 1,
    versionStates: [{ version: 1, state: 'SENT', sentDate: '2026-11-03' }, { version: 2, state: 'FINAL', sentDate: null }] }
const WITHDRAWN_THEN_FINAL = { ...SENT_HEAD, state: 'FINAL', currentSentVersion: null,
    versionStates: [{ version: 1, state: 'WITHDRAWN', sentDate: '2026-11-03', withdrawnDate: '2026-11-20' }, { version: 2, state: 'FINAL', sentDate: null }] }
const SUPERSEDED_THEN_FINAL = { ...SENT_HEAD, state: 'FINAL', currentSentVersion: null,
    versionStates: [{ version: 1, state: 'SUPERSEDED', sentDate: '2026-11-03', replacedBy: { releaseVersion: '2.4.1', version: 1 } }, { version: 2, state: 'FINAL', sentDate: null }] }
const row = (changes: Record<string, any>) => ({ release: R1, releaseVersion: '1.0.0', component: C1, componentName: 'widget',
    componentType: 'PRODUCT', kind: 'FDA_PREMARKET', lastActivity: '2026-11-20T10:00:00Z', head: null, draft: null, discarded: null,
    ...changes })

describe('orgSubmissionRows (FDAW-24 row 8)', () => {
    it('the constants of the page', () => {
        expect(ORG_SUBMISSIONS_PAGE_SIZE).toBe(50)
        expect(ORG_SUBMISSIONS_PRO_ONLY).toBe('Regulatory submissions are a ReARM Pro feature')
        expect(ORG_SUBMISSIONS_EMPTY).toBe('No package on a release you can read')
    })

    it('a head only: its latest version, its state, the Sent day of the current Sent version and the FDA number', () => {
        const [r] = orgSubmissionRows([row({ head: SENT_HEAD })], ORG)
        expect(r.versionText).toBe('v2')
        expect(r.stateText).toBe('Sent to FDA 2026-11-10 (K263456)')
        expect(r.sentText).toBe('2026-11-10')
        expect(r.fdaNumber).toBe('K263456')
        expect(r.packageText).toBe('FDA premarket')
        expect(r.productText).toBe('widget')
        expect(r.releaseText).toBe('1.0.0')
        expect(r.releaseLink).toEqual(packagePageRoute(R1, 'FDA_PREMARKET', 2))
        expect(r.productLink).toEqual({ name: 'ProductsOfOrg', params: { orguuid: ORG, compuuid: C1 } })
    })

    it('FDAW-317 case c: Sent older than the shown version: the Sent day and the FDA number name the earlier Sent version', () => {
        const [r] = orgSubmissionRows([row({ head: FINAL_OVER_SENT })], ORG)
        expect(r.versionText).toBe('v2')
        expect(r.sentText).toBe('2026-11-03 (v1)')
        expect(r.fdaNumber).toBe('K263456 (v1)')
    })

    it('FDAW-317 cases b, b\': the Sent version is the shown one: no suffix, with and without an open draft', () => {
        for (const draft of [null, { uuid: D1, kind: 'FDA_PREMARKET', state: 'EDITING', plannedVersion: 3 }]) {
            const [r] = orgSubmissionRows([row({ head: SENT_HEAD, draft })], ORG)
            expect(r.sentText).toBe('2026-11-10')
            expect(r.fdaNumber).toBe('K263456')
        }
    })

    it('FDAW-317 cases d, e, i, j: a number kept from a withdrawn or superseded version names it and the Sent day is empty', () => {
        const cell = (head: any) => { const [r] = orgSubmissionRows([row({ head })], ORG); return [r.sentText, r.fdaNumber] }
        expect(cell(WITHDRAWN_THEN_FINAL)).toEqual(['', 'K263456 (v1, withdrawn)'])
        expect(cell(SUPERSEDED_THEN_FINAL)).toEqual(['', 'K263456 (v1, superseded)'])
        expect(cell({ ...SENT_HEAD, state: 'FINAL', latestVersion: 3, currentSentVersion: null, versionStates: [
            { version: 1, state: 'AMENDED', byVersion: 2, sentDate: '2026-11-01' },
            { version: 2, state: 'WITHDRAWN', sentDate: '2026-11-10', withdrawnDate: '2026-11-20' },
            { version: 3, state: 'FINAL', sentDate: null }] })).toEqual(['', 'K263456 (v2, withdrawn)'])
        expect(cell({ ...WITHDRAWN_THEN_FINAL, state: 'CANCELLED', versionStates: [WITHDRAWN_THEN_FINAL.versionStates[0], { version: 2, state: 'CANCELLED', sentDate: null }] }))
            .toEqual(['', 'K263456 (v1, withdrawn)'])
        for (const head of [WITHDRAWN_THEN_FINAL, SUPERSEDED_THEN_FINAL]) expect(cell({ ...head, fdaNumber: null })[1]).toBe('')
    })

    it('FDAW-317 cases f, g, k: the withdrawn or superseded version is the shown one, or no sent day anywhere: the number stays alone', () => {
        const one = (state: string, extra: any) => ({ ...SENT_HEAD, state, latestVersion: 1, currentSentVersion: null,
            versionStates: [{ version: 1, state, sentDate: '2026-11-03', ...extra }] })
        const [f] = orgSubmissionRows([row({ head: one('WITHDRAWN', { withdrawnDate: '2026-11-20' }) })], ORG)
        expect([f.versionText, f.stateText, f.sentText, f.fdaNumber]).toEqual(['v1', 'Withdrawn at FDA 2026-11-20', '', 'K263456'])
        const [g] = orgSubmissionRows([row({ head: one('SUPERSEDED', { replacedBy: { releaseVersion: '2.4.1', version: 1 } }) })], ORG)
        expect([g.stateText, g.sentText, g.fdaNumber]).toEqual(['Superseded by 2.4.1 v1', '', 'K263456'])
        const [k] = orgSubmissionRows([row({ head: { ...SENT_HEAD, state: 'FINAL', latestVersion: 1, currentSentVersion: null,
            versionStates: [{ version: 1, state: 'FINAL' }] } })], ORG)
        expect([k.sentText, k.fdaNumber]).toEqual(['', 'K263456'])
    })

    it('FDAW-317 cases c\', c\'\', h: no number, no sent day, and the newest Sent version older than the shown one', () => {
        const [c1] = orgSubmissionRows([row({ head: { ...FINAL_OVER_SENT, fdaNumber: null } })], ORG)
        expect([c1.sentText, c1.fdaNumber]).toEqual(['2026-11-03 (v1)', ''])
        const [c2] = orgSubmissionRows([row({ head: { ...FINAL_OVER_SENT, versionStates: [{ version: 1, state: 'SENT', sentDate: null }, FINAL_OVER_SENT.versionStates[1]] } })], ORG)
        expect([c2.sentText, c2.fdaNumber]).toEqual(['v1', 'K263456 (v1)'])
        const [h] = orgSubmissionRows([row({ head: { ...SENT_HEAD, state: 'FINAL', latestVersion: 3,
            versionStates: [...SENT_HEAD.versionStates, { version: 3, state: 'FINAL', sentDate: null }] } })], ORG)
        expect([h.versionText, h.sentText, h.fdaNumber]).toEqual(['v3', '2026-11-10 (v2)', 'K263456 (v2)'])
    })

    // FDAW-306 F1: the Final text reads the newest version's confirmations, which the list now selects
    it('a Final head states its confirmations: with one, none, legacy, and with an open draft', () => {
        const FINAL = { ...SENT_HEAD, state: 'FINAL', currentSentVersion: null, fdaNumber: null,
            versionStates: [{ version: 2, state: 'FINAL', sentDate: null }] }
        const text = (head: any, draft: any = null) => orgSubmissionRows([row({ head, draft })], ORG)[0].stateText
        expect(text({ ...FINAL, latest: { version: 2, confirmations: [{ confirmedAt: '2026-11-12T10:00:00Z' }] } })).toBe('Final - not sent')
        expect(text({ ...FINAL, latest: { version: 2, confirmations: [] } })).toBe('Final (no confirmation record) - not sent')
        expect(text({ ...FINAL, legacyState: 'ACTIVE', latest: { version: 2, confirmations: [] } }))
            .toBe('Final (legacy, no confirmation record) - not sent')
        expect(text({ ...FINAL, latest: { version: 2, confirmations: [{ confirmedAt: '2026-11-12T10:00:00Z' }] } },
            { uuid: D1, kind: 'FDA_PREMARKET', state: 'EDITING', plannedVersion: 3 })).toBe('Final - not sent · Draft of v3 open')
    })

    it('a head and its open draft: the head, then the draft of the next version', () => {
        const [r] = orgSubmissionRows([row({ head: SENT_HEAD, draft: { uuid: D1, kind: 'FDA_PREMARKET', state: 'EDITING', plannedVersion: 3 } })], ORG)
        expect(r.versionText).toBe('v2')
        expect(r.stateText).toBe('Sent to FDA 2026-11-10 (K263456) · Draft of v3 open')
    })

    it('a draft only: its planned version marked draft and the draft state; no Sent day, no FDA number, no version in the link', () => {
        const [r] = orgSubmissionRows([row({ componentType: 'COMPONENT',
            draft: { uuid: D1, kind: 'FDA_PREMARKET', state: 'AWAITING_CONFIRMATION', plannedVersion: 1 } })], ORG)
        expect(r.versionText).toBe('v1 (draft)')
        expect(r.stateText).toBe('Awaiting second confirmation')
        expect(r.sentText).toBe('')
        expect(r.fdaNumber).toBe('')
        expect(r.releaseLink).toEqual(packagePageRoute(R1, 'FDA_PREMARKET'))
        expect(r.productLink).toEqual({ name: 'ComponentsOfOrg', params: { orguuid: ORG, compuuid: C1 } })
    })

    it('a discarded draft: no version, Draft discarded by whom and why from its last DISCARD_DRAFT act, the reason kept as text', () => {
        const acts = [{ kind: 'START_DRAFT', actedAt: '2026-11-01T00:00:00Z', actorName: 'Ann', reasonText: 'first', cause: 'USER' },
            { kind: 'DISCARD_DRAFT', actedAt: '2026-11-02T00:00:00Z', actorName: 'Bo', reasonText: '<b>x</b>\nline', cause: 'USER' }]
        const [r] = orgSubmissionRows([row({ discarded: { draft: D1, kind: 'FDA_PREMARKET', acts } })], ORG)
        expect(r.versionText).toBe('')
        expect(r.stateText).toBe('Draft discarded by Bo: <b>x</b>\nline')
        const [bare] = orgSubmissionRows([row({ discarded: { draft: D1, kind: 'FDA_PREMARKET',
            acts: [{ kind: 'DISCARD_DRAFT', actedAt: '2026-11-02T00:00:00Z', actorName: null, reasonText: '  ', cause: 'USER' }] } })], ORG)
        expect(bare.stateText).toBe('Draft discarded')
    })

    it('an unknown kind reads Package, a missing name Component and a missing version Release; no row text holds a uuid', () => {
        const rows = orgSubmissionRows([
            row({ kind: null, componentName: null, releaseVersion: null, discarded: { draft: D1, kind: null, acts: [] } }),
            row({ head: SENT_HEAD }),
            row({ draft: { uuid: D1, kind: 'FDA_PREMARKET', state: 'EDITING', plannedVersion: 1 } }),
        ], ORG)
        expect(rows[0].packageText).toBe('Package')
        expect(rows[0].productText).toBe('Component')
        expect(rows[0].releaseText).toBe('Release')
        expect(rows[0].releaseLink).toEqual(packagePageRoute(R1))
        for (const r of rows) {
            for (const k of ['releaseText', 'productText', 'packageText', 'versionText', 'stateText', 'sentText', 'fdaNumber', 'lastActivityText'] as const) {
                expect([k, UUID.test(r[k])]).toEqual([k, false])
            }
        }
        expect(new Set(rows.map(r => r.key)).size).toBe(3)
    })

    it('no rows, no answer', () => {
        expect(orgSubmissionRows(null)).toEqual([])
        expect(orgSubmissionRows(undefined, ORG)).toEqual([])
    })
})
