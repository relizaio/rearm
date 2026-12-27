import { describe, it, expect } from 'vitest'
import { scanBlockedText, type DtrackKeyState } from './dtrackKeyState'

/** FDAW-526 architecture test 6: what a release page says about a stored refusal. */
const state = (over: Partial<DtrackKeyState>): DtrackKeyState => ({
    rejected: true, httpStatus: 401, rejectedAt: '2026-12-25T15:30:00Z', during: 'submit', message: null, ...over
})

describe('FDAW-526 scanBlockedText', () => {
    it('is null while nothing is refused', () => {
        expect(scanBlockedText(null)).toBeNull()
        expect(scanBlockedText(undefined)).toBeNull()
        expect(scanBlockedText(state({ rejected: false }))).toBeNull()
        expect(scanBlockedText(state({ rejected: false, message: 'card', scanMessage: 'release' }))).toBeNull()
    })

    it('prefers the release-page sentence', () => {
        expect(scanBlockedText(state({ message: 'card text', scanMessage: 'release text' }))).toBe('release text')
    })

    it('falls back to the card message, then to the fixed line', () => {
        expect(scanBlockedText(state({ message: 'card text' }))).toBe('card text')
        expect(scanBlockedText(state({ message: 'card text', scanMessage: null }))).toBe('card text')
        expect(scanBlockedText(state({ message: null, scanMessage: null }))).toBe('Dependency-Track refused the organization\'s API key.')
        expect(scanBlockedText(state({ message: '', scanMessage: '' }))).toBe('Dependency-Track refused the organization\'s API key.')
    })
})
