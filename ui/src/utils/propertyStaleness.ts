/**
 * The stale indicator of repository properties: a property set whose last store or confirmation by the
 * server (syncedAt, stamped with the server clock) is more than 30 days before the browser clock is
 * shown as stale. Exactly 30 days is not stale; a syncedAt in the future (browser clock behind) or one
 * that does not parse is never stale. Pure: callers pass Date.now(), tests a fixed instant.
 */

export const STALE_AFTER_DAYS = 30
export const STALE_AFTER_MS = STALE_AFTER_DAYS * 24 * 60 * 60 * 1000
const DAY_MS = 24 * 60 * 60 * 1000

export const STALE_TAG_LABEL = 'Stale'

/** Milliseconds from syncedAt to nowMs, or null when syncedAt does not parse. */
function ageMs (syncedAt: string, nowMs: number): number | null {
    if (typeof syncedAt !== 'string' || syncedAt === '') return null
    const at = Date.parse(syncedAt)
    return Number.isNaN(at) ? null : nowMs - at
}

/** True when syncedAt parses and is more than STALE_AFTER_MS before nowMs (the browser clock). */
export function isPropertySetStale (syncedAt: string, nowMs: number): boolean {
    const age = ageMs(syncedAt, nowMs)
    return age !== null && age > STALE_AFTER_MS
}

/** Whole days from syncedAt to nowMs, rounded down; 0 when syncedAt is in the future or does not parse. */
export function staleDays (syncedAt: string, nowMs: number): number {
    const age = ageMs(syncedAt, nowMs)
    return age === null || age <= 0 ? 0 : Math.floor(age / DAY_MS)
}

/** The stale tag's title: a number and fixed words, never a value. */
export function staleTagTitle (days: number): string {
    return `Not synced for ${days} days. Property patterns still use these values.`
}
