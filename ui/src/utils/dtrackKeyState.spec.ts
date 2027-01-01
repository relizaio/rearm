import { describe, it, expect } from 'vitest'
import { readFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { dtrackCardStatus, syncAnswer, DtrackKeyState, DependencyTrackKeyCall, SCAN_BLOCKED_LABEL } from './dtrackKeyState'

/** FDAW-511 architecture test 13: the card status and the Synchronize answer for each stored key state. */
/** The message is server-built text: it names the call by its lowercase words, the wire carries the enum name. */
const refused = (httpStatus: number, during: DependencyTrackKeyCall, words: string): DtrackKeyState => ({
    rejected: true,
    httpStatus,
    rejectedAt: '2026-12-25T00:00:00Z',
    during,
    message: `Dependency-Track refused the API key (HTTP ${httpStatus}, during ${words}) at 2026-12-25T00:00:00Z.`
})

describe('FDAW-511 dtrackKeyState', () => {
    it('reads Active while nothing is refused', () => {
        const active = { label: 'Active', pillClass: 'pill-success', dotClass: 'ok', reason: null }
        expect(dtrackCardStatus(null)).toEqual(active)
        expect(dtrackCardStatus({ rejected: false, httpStatus: null, rejectedAt: null, during: null, message: null })).toEqual(active)
    })

    it('reads Key refused with the message for a 401 and a 403', () => {
        for (const s of [refused(401, 'SUBMIT', 'submit'), refused(403, 'KEY_CHECK', 'key check')]) {
            expect(dtrackCardStatus(s)).toEqual({ label: 'Key refused', pillClass: 'pill-danger', dotClass: 'err', reason: s.message })
        }
    })

    it('answers a sync with success unless a refusal is still stored', () => {
        const ok = { type: 'success', text: 'Key accepted. Synchronization started; results appear as Dependency-Track finishes its analysis.' }
        expect(syncAnswer(null)).toEqual(ok)
        expect(syncAnswer({ rejected: false, httpStatus: null, rejectedAt: null, during: null, message: null })).toEqual(ok)
        const s = refused(403, 'SUBMIT', 'submit')
        const answer = syncAnswer(s)
        expect(answer.type).toBe('warning')
        expect(answer.text.startsWith('Key accepted for reading; synchronization started. ')).toBe(true)
        expect(answer.text.endsWith(s.message!)).toBe(true)
    })
})

describe('FDAW-583 the Scan blocked label and the key-state wording', () => {
    it('SCAN_BLOCKED_LABEL is Scan blocked', () => {
        expect(SCAN_BLOCKED_LABEL).toBe('Scan blocked')
    })

    it('(C-11) neither dtrackKeyState.ts nor OrgIntegrations.vue says the refusal is from the last call', () => {
        for (const rel of ['./dtrackKeyState.ts', '../components/OrgIntegrations.vue']) {
            const text = readFileSync(fileURLToPath(new URL(rel, import.meta.url)), 'utf8')
            expect(text, rel).not.toContain('on the last call')
        }
    })
})
