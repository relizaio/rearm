import {
    MAX_LICENSE_ENTRIES, MAX_LICENSE_NAME_LENGTH, newlyAllowedText,
    type LicenseEntryKind, type LicensePolicyContent, type LicensePolicyEntry, type UnlistedLicenseHandling
} from './licensePolicy'

// A license list from a file, merged into the unsaved draft of the license policy editor. The file is read in the browser and
// nothing is sent: what the merge did is shown, and the person saves with the button of the editor.

export const NOT_A_LICENSE_FILE = 'This is not a license list file.'
export const MAX_LICENSE_FILE_BYTES = 1024 * 1024

export interface LicenseFile {
    unlistedLicenses: UnlistedLicenseHandling
    entries: LicensePolicyEntry[]
}

function isObjectWith (x: any, keys: string[]): boolean {
    return x !== null && typeof x === 'object' && !Array.isArray(x)
        && Object.keys(x).length === keys.length && keys.every(k => Object.hasOwn(x, k))
}

function isEntry (e: any): e is LicensePolicyEntry {
    return isObjectWith(e, ['kind', 'value', 'disposition']) && ['SPDX', 'NAME'].includes(e.kind) && ['ALLOWED', 'DENIED'].includes(e.disposition)
        && typeof e.value === 'string' && e.value.trim() !== '' && e.value.trim().length <= MAX_LICENSE_NAME_LENGTH
}

/** The license list the text holds; null for anything else, also when one entry of it is wrong. */
export function parseLicenseFile (text: string): LicenseFile | null {
    let content: any
    try {
        content = JSON.parse(text)
    } catch {
        return null
    }
    if (!isObjectWith(content, ['unlistedLicenses', 'entries']) || !['IGNORE', 'FLAG'].includes(content.unlistedLicenses)
        || !Array.isArray(content.entries) || !content.entries.every(isEntry)) return null
    return { unlistedLicenses: content.unlistedLicenses,
        entries: content.entries.map((e: LicensePolicyEntry) => ({ kind: e.kind, value: e.value.trim(), disposition: e.disposition })) }
}

/**
 * Why an entry is marked until the editor closes. CONFLICT: list and file differed on it. NEWLY_ALLOWED: it is reported today.
 * TAKEN_AS_ID: the file allows a name that is an SPDX id, so more components can match it than by the name.
 */
export type LicenseMark = 'CONFLICT' | 'NEWLY_ALLOWED' | 'TAKEN_AS_ID'
export type LicenseMarks = Record<string, LicenseMark>

export const MARK_TEXT: Record<LicenseMark, string> = {
    CONFLICT: 'set to denied: list and file differ',
    NEWLY_ALLOWED: 'reported today',
    TAKEN_AS_ID: 'name taken as SPDX id'
}

export const licenseKey = (e: Pick<LicensePolicyEntry, 'kind' | 'value'>): string => `${e.kind}:${e.value}`

export interface LicenseImport {
    unlistedLicenses: UnlistedLicenseHandling
    entries: LicensePolicyEntry[]
    /** those of this import; an earlier mark of an entry that this one did not touch stands */
    marks: LicenseMarks
    addedDenied: number
    addedAllowed: number
    alreadyListed: number
    conflicts: number
    /** SPDX values the catalogue does not hold */
    takenAsNames: number
    /** of addedAllowed: those that are reported today */
    newlyAllowed: number
}

/** Merges the file into the draft, which is left as it is. New entries come first, as those that are added by hand. */
export function mergeLicenseFile (draft: LicensePolicyContent, file: LicenseFile, catalogue: string[], stored: LicensePolicyContent | null): LicenseImport {
    // an id that the catalogue lost can still be on the list
    const ids = new Map([...draft.entries.filter(e => e.kind === 'SPDX').map(e => e.value), ...catalogue].map(id => [id.toLowerCase(), id]))
    const merged = new Map(draft.entries.map(e => [licenseKey(e), { ...e }]))
    const added = new Map<string, LicensePolicyEntry>()
    const conflicts = new Set<string>()
    const namesTakenAsIds = new Set<string>()
    let alreadyListed = 0
    let takenAsNames = 0
    for (const { kind, value, disposition } of file.entries) {
        const id = ids.get(value.toLowerCase())
        const is: LicenseEntryKind = id ? 'SPDX' : 'NAME'
        if (kind === 'SPDX' && !id) takenAsNames++
        const entry: LicensePolicyEntry = { kind: is, value: id ?? value, disposition }
        const key = licenseKey(entry)
        const present = merged.get(key) ?? added.get(key)
        if (!present) {
            added.set(key, entry)
            if (kind === 'NAME' && id && disposition === 'ALLOWED') namesTakenAsIds.add(key)
        } else if (conflicts.has(key) || present.disposition === disposition) {
            alreadyListed++
        } else {
            present.disposition = 'DENIED'
            conflicts.add(key)
        }
    }
    const kept = [...added].filter(([key]) => !conflicts.has(key))
    const allowed = kept.filter(([, e]) => e.disposition === 'ALLOWED').map(([key]) => key)
    const newlyAllowed = allowed.filter(key => isReportedToday(key, stored))
    const mark = (keys: Iterable<string>, as: LicenseMark) => Object.fromEntries([...keys].map(key => [key, as]))
    return {
        unlistedLicenses: file.unlistedLicenses === 'FLAG' ? 'FLAG' : draft.unlistedLicenses,
        entries: [...added.values(), ...merged.values()],
        marks: { ...mark(allowed.filter(key => namesTakenAsIds.has(key)), 'TAKEN_AS_ID'), ...mark(newlyAllowed, 'NEWLY_ALLOWED'), ...mark(conflicts, 'CONFLICT') },
        addedDenied: kept.length - allowed.length,
        addedAllowed: allowed.length,
        alreadyListed,
        conflicts: conflicts.size,
        takenAsNames,
        newlyAllowed: newlyAllowed.length
    }
}

/** Whether the stored list is enforced, reports what is not on it, and does not allow the license. */
function isReportedToday (key: string, stored: LicensePolicyContent | null): boolean {
    return stored?.status === 'ACTIVE' && stored.unlistedLicenses === 'FLAG'
        && !stored.entries.some(e => e.disposition === 'ALLOWED' && licenseKey(e) === key)
}

/** How many licenses a save of the draft allows because of an import although they are reported today. */
export function newlyAllowedIn (draft: LicensePolicyContent, marks: LicenseMarks): number {
    if (draft.status !== 'ACTIVE') return 0
    return draft.entries.filter(e => e.disposition === 'ALLOWED' && marks[licenseKey(e)] === 'NEWLY_ALLOWED').length
}

export function importSummary (i: LicenseImport): string {
    return `${i.addedDenied} added as denied, ${i.addedAllowed} added as allowed, ${i.alreadyListed} already on the list, `
        + `${i.conflicts} conflicts set to denied, ${i.takenAsNames} taken as names.`
        + (i.newlyAllowed ? ` ${newlyAllowedText(i.newlyAllowed)}` : '')
        + (i.entries.length > MAX_LICENSE_ENTRIES
            ? ` The list is too long: it has ${i.entries.length} entries, and a save with more than ${MAX_LICENSE_ENTRIES} is refused.` : '')
}
