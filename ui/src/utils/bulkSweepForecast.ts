// FDAW-377: what an explicit bulk support sweep will do to each row it walked, counted from the walk, and the texts.
import { justifiedUnknownLabel } from './justifiedUnknownLabels'
import type { SupportSweepKind } from './bulkNeeds'

/** One walked row: its stored end of support, whether its assessment is withdrawn, whether the server counts it attested. */
export interface WalkedRow { eos: 'DATE' | 'UNKNOWN' | null, withdrawn: boolean, attested: boolean }
export interface SweepForm { endOfSupportMode?: 'DATE' | 'UNKNOWN', endOfSupportDate?: string | null, endOfSupportUnknownCode?: string | null }

/** A row of the walk; `attested` is membership of the ATTESTED slice (the server's SKIPPED_ATTESTED set). */
export function walkedRowOf (component: any, attested: boolean): WalkedRow {
    const eos = component?.endOfSupportDate ? 'DATE' : (component?.endOfSupportUnknown ? 'UNKNOWN' : null)
    const withdrawn = component?.attestationState === 'WITHDRAWN'
    return { eos, withdrawn, attested: attested && !withdrawn }
}

export interface SweepForecast {
    /** Rows the server will write (APPLIED unless a cause in section 5 fails them). */
    write: number
    /** LEVEL: attested rows, SKIPPED_ATTESTED. */
    skipAttested: number
    /** LEVEL with a justified unknown: rows not attested holding a date, FAILED (END_OF_SUPPORT_DATE_OR_UNKNOWN). */
    failDated: number
    /** END_OF_SUPPORT: rows holding an end of support, any state, SKIPPED_HAS_END_OF_SUPPORT. */
    skipHeld: number
    /** ...of which withdrawn. */
    skipHeldWithdrawn: number
    /** Withdrawn rows the sweep writes: forced ATTESTED, the whole withdrawn assessment current again. */
    revived: number
    /** ...of which holding an end of support (a date or a justified unknown). */
    revivedHeld: number
}

const pl = (n: number, one: string, many: string): string => (n === 1 ? one : many)
const formUnknown = (f: SweepForm): boolean => f.endOfSupportMode === 'UNKNOWN' && !!f.endOfSupportUnknownCode
const formDate = (f: SweepForm): boolean => f.endOfSupportMode !== 'UNKNOWN' && !!f.endOfSupportDate

export function forecastSweep (kind: SupportSweepKind, form: SweepForm, ids: string[],
    rows: Record<string, WalkedRow>): SweepForecast {
    const out: SweepForecast = { write: 0, skipAttested: 0, failDated: 0, skipHeld: 0, skipHeldWithdrawn: 0, revived: 0, revivedHeld: 0 }
    const none: WalkedRow = { eos: null, withdrawn: false, attested: false }
    for (const id of ids) {
        const r = Object.prototype.hasOwnProperty.call(rows, id) ? rows[id] : none
        if (kind === 'END_OF_SUPPORT') {
            if (r.eos) { out.skipHeld += 1; if (r.withdrawn) out.skipHeldWithdrawn += 1; continue }
        } else {
            if (r.attested) { out.skipAttested += 1; continue }
            if (formUnknown(form) && r.eos === 'DATE') { out.failDated += 1; continue }
        }
        out.write += 1
        if (r.withdrawn) { out.revived += 1; if (r.eos) out.revivedHeld += 1 }
    }
    return out
}

/** The END_OF_SUPPORT sweep's count line (the LEVEL line stays in the template). */
export function eosSweepCountLine (f: SweepForecast, total: number): string {
    const head = `${f.write} of ${total} ${pl(total, 'component', 'components')} will get the justified unknown`
    if (!f.skipHeld) return `${head}.`
    return `${head}; ${f.skipHeld} already ${pl(f.skipHeld, 'holds', 'hold')} an end of support and will be skipped.`
}

/** LEVEL only: the rows that will not be written, by cause; null when none. */
export function bulkConfirmSkipLine (kind: SupportSweepKind, f: SweepForecast): string | null {
    if (kind !== 'LEVEL') return null
    const out: string[] = []
    if (f.skipAttested) {
        out.push(`${f.skipAttested} ${pl(f.skipAttested, 'is', 'are')} already attested and will be skipped, not rewritten.`)
    }
    if (f.failDated) {
        out.push(`${f.failDated} ${pl(f.failDated, 'holds', 'hold')} an end-of-support date and will fail: a component`
            + ' holds a date or a justified unknown, not both. Edit each one.')
    }
    return out.length ? out.join(' ') : null
}

/** What the sweep does to the withdrawn rows it walked; null when none. */
export function bulkConfirmWithdrawnLine (kind: SupportSweepKind, form: SweepForm, f: SweepForecast): string | null {
    const out: string[] = []
    if (f.revived) {
        const r = f.revived
        out.push(`${r} of them ${pl(r, 'was', 'were')} withdrawn. Attesting ${pl(r, 'it', 'them')} again makes`
            + ` ${pl(r, 'its', 'their')} whole assessment current again: the level, party, justification, dates and`
            + ` justified unknown ${pl(r, 'it', 'they')} held, except what this sweep gives.`)
        const h = f.revivedHeld
        if (h && kind === 'LEVEL') {
            if (formUnknown(form)) {
                out.push(`${h} of those ${pl(h, 'holds', 'hold')} a justified unknown, which this sweep replaces with`
                    + ` "${justifiedUnknownLabel(form.endOfSupportUnknownCode)}".`)
            } else if (formDate(form)) {
                out.push(`${h} of those ${pl(h, 'holds', 'hold')} an end of support, which this sweep replaces with`
                    + ` ${form.endOfSupportDate}.`)
            } else {
                out.push(`${h} of those ${pl(h, 'holds', 'hold')} an end of support, which becomes current again as it`
                    + ' was entered; to change it, edit each one.')
            }
        }
    }
    if (kind === 'END_OF_SUPPORT' && f.skipHeldWithdrawn) {
        const k = f.skipHeldWithdrawn
        out.push(`${k} of the skipped ${pl(k, 'holds', 'hold')} it on a withdrawn assessment; edit each one.`)
    }
    return out.length ? out.join(' ') : null
}

/** The result: real outcomes of the rows that were withdrawn at the walk; null when none. */
export function bulkResultWithdrawnLine (results: Array<{ sbomComponentUuid: string, outcome: string }>,
    rows: Record<string, WalkedRow>): string | null {
    const seen = new Set<string>()
    let a = 0; let k = 0
    for (const res of results) {
        if (seen.has(res.sbomComponentUuid)) continue
        seen.add(res.sbomComponentUuid)
        const r = Object.prototype.hasOwnProperty.call(rows, res.sbomComponentUuid) ? rows[res.sbomComponentUuid] : undefined
        if (!r || !r.withdrawn) continue
        if (res.outcome === 'APPLIED') a += 1
        if (res.outcome === 'SKIPPED_HAS_END_OF_SUPPORT') k += 1
    }
    const out: string[] = []
    if (a) {
        out.push(`${a} of the attested had been withdrawn: ${pl(a, 'it is', 'they are')} current again as a whole,`
            + ' except what this sweep gave.')
    }
    if (k) out.push(`${k} of the skipped held it on a withdrawn assessment; edit each one.`)
    return out.length ? out.join(' ') : null
}
