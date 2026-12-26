import { describe, expect, it } from 'vitest'
import {
    STALE_AFTER_DAYS, STALE_AFTER_MS, STALE_TAG_LABEL, isPropertySetStale, staleDays, staleTagTitle
} from './propertyStaleness'

// T-1401: a property set is stale when its syncedAt is more than 30 days before the browser clock.
const NOW = Date.parse('2026-12-26T12:00:00Z')

describe('propertyStaleness (T-1401)', () => {
    it('T-1401 exactly 30 days is not stale, one second more is', () => {
        expect(isPropertySetStale('2026-11-26T12:00:00Z', NOW)).toBe(false)
        expect(isPropertySetStale('2026-11-26T11:59:59Z', NOW)).toBe(true)
    })

    it('T-1401 now and a future time are not stale', () => {
        expect(isPropertySetStale('2026-12-26T12:00:00Z', NOW)).toBe(false)
        expect(isPropertySetStale('2026-12-27T12:00:00Z', NOW)).toBe(false)
    })

    it('T-1401 offset forms are read as instants', () => {
        expect(isPropertySetStale('2026-11-26T12:00:00+00:00', NOW)).toBe(false)
        expect(isPropertySetStale('2026-11-26T13:59:59+02:00', NOW)).toBe(true)
    })

    it('T-1401 an unparsable or empty value is not stale', () => {
        expect(isPropertySetStale('not-a-date', NOW)).toBe(false)
        expect(isPropertySetStale('', NOW)).toBe(false)
    })

    it('T-1401 staleDays: whole days rounded down, 0 for the future or an unparsable value', () => {
        expect(staleDays('2026-11-01T08:00:00Z', NOW)).toBe(55)
        expect(staleDays('2026-12-27T12:00:00Z', NOW)).toBe(0)
        expect(staleDays('not-a-date', NOW)).toBe(0)
    })

    it('T-1401 the constants and the title', () => {
        expect(STALE_AFTER_DAYS).toBe(30)
        expect(STALE_AFTER_MS).toBe(2592000000)
        expect(STALE_TAG_LABEL).toBe('Stale')
        expect(staleTagTitle(55)).toBe('Not synced for 55 days. Property patterns still use these values.')
    })
})
