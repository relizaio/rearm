/**
 * The per-dependency auto-integrate inclusion setting of a feature set: whether auto-integrate builds
 * new product releases with an entry of the dependency list. Status decides how the entry is matched on
 * instances; this setting decides whether new product releases are built with it. Everything that
 * decides (the texts, the display rule, the send rule, the participation flag) is here; the components
 * only call these functions.
 *
 * Two rules, deliberately two functions:
 * - display (effectiveInclusion): an entry without a value is shown as yes;
 * - send (dependencyInputs): an entry is sent with its own value, and an entry without a value is sent
 *   without the key, so the server keeps what it has stored. A default is never sent in place of a
 *   missing value.
 */

export enum AutoIntegrateInclusion {
    ENABLED = 'ENABLED',
    DISABLED = 'DISABLED'
}

export const INCLUSION_FIELD = 'autoIntegrateInclusion'
export const INCLUSION_COLUMN_TITLE = 'Include in Auto-Integrate'
export const INCLUSION_YES_LABEL = 'Yes'
export const INCLUSION_NO_LABEL = 'No'
export const INCLUSION_HELP_TEXT = 'Status decides how the dependency is matched on instances. Include in Auto-Integrate decides whether new product releases are built with it: with No, the dependency stays on the list and new product releases are created without it. Existing releases are not changed. An Ignored dependency is never included.'
export const INCLUSION_EXCLUDED_TITLE = 'Excluded from auto-integrate: new product releases are created without this dependency'
export const PARTICIPATION_EXCLUDED_TAG = 'Excluded from auto-integrate'

/** The options of the select, yes first. */
export const INCLUSION_OPTIONS: ReadonlyArray<{ label: string, value: AutoIntegrateInclusion }> = [
    { label: INCLUSION_YES_LABEL, value: AutoIntegrateInclusion.ENABLED },
    { label: INCLUSION_NO_LABEL, value: AutoIntegrateInclusion.DISABLED }
]

/** The display rule: no only for exactly DISABLED; yes for anything else, a missing value included. */
export function effectiveInclusion (value: unknown): AutoIntegrateInclusion {
    return value === AutoIntegrateInclusion.DISABLED ? AutoIntegrateInclusion.DISABLED : AutoIntegrateInclusion.ENABLED
}

export enum InclusionCellKind {
    SELECT = 'select',
    TAG = 'tag',
    TEXT = 'text'
}

export type InclusionCell =
    | { kind: InclusionCellKind.SELECT }
    | { kind: InclusionCellKind.TAG, label: string, title: string }
    | { kind: InclusionCellKind.TEXT, label: string }

/** What the table cell shows: the select while the row is edited, else a tag for a no and plain text for a yes. */
export function inclusionCell (value: unknown, isEditing: boolean): InclusionCell {
    if (isEditing) return { kind: InclusionCellKind.SELECT }
    if (effectiveInclusion(value) === AutoIntegrateInclusion.DISABLED) {
        return { kind: InclusionCellKind.TAG, label: INCLUSION_NO_LABEL, title: INCLUSION_EXCLUDED_TITLE }
    }
    return { kind: InclusionCellKind.TEXT, label: INCLUSION_YES_LABEL }
}

export interface ManualEntryFields {
    uuid: string
    branch?: string | null
    status: string
    release?: string | null
    isFollowVersion: boolean
    autoIntegrateInclusion: AutoIntegrateInclusion
}

/** The manual entry the row editor builds when an edit is applied: these six fields and nothing else. */
export function manualEntryOf (fields: ManualEntryFields): ManualEntryFields {
    return {
        uuid: fields.uuid,
        branch: fields.branch,
        status: fields.status,
        release: fields.release,
        isFollowVersion: fields.isFollowVersion,
        autoIntegrateInclusion: fields.autoIntegrateInclusion
    }
}

function isInclusionValue (value: unknown): value is AutoIntegrateInclusion {
    return value === AutoIntegrateInclusion.ENABLED || value === AutoIntegrateInclusion.DISABLED
}

/**
 * The send rule: the dependency list as the branch update sends it. Each entry carries the five fields
 * it always had, and the setting only when its own value is exactly ENABLED or DISABLED.
 */
export function dependencyInputs (dependencies: any[] | null | undefined): object[] {
    if (!dependencies || !dependencies.length) return []
    return dependencies.map((p: any) => {
        const input: Record<string, unknown> = {
            uuid: p.uuid,
            branch: p.branch,
            status: p.status,
            release: p.release,
            isFollowVersion: p.isFollowVersion
        }
        if (isInclusionValue(p[INCLUSION_FIELD])) input[INCLUSION_FIELD] = p[INCLUSION_FIELD]
        return input
    })
}

/**
 * Whether a feature set builds its releases without the component or branch looked at: true when at
 * least one matching manual entry is a no. A feature set that matches only through a pattern is never
 * excluded (a pattern has no such setting).
 */
export function participationExcluded (featureSet: any, by: { componentUuid?: string, branchUuid?: string }): boolean {
    return (featureSet?.dependencies || []).some((dep: any) => {
        const matches = by.componentUuid !== undefined
            ? dep.componentDetails?.uuid === by.componentUuid
            : by.branchUuid !== undefined && dep.branch === by.branchUuid
        return matches && effectiveInclusion(dep[INCLUSION_FIELD]) === AutoIntegrateInclusion.DISABLED
    })
}
