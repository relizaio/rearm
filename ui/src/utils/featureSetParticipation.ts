import { AutoIntegrateInclusion } from './autoIntegrateInclusion'

/**
 * The "Feature Sets Including This Component / Branch" view: the server decides which feature sets include a
 * component or branch, with which status and through which entry, and this module only turns its answer into
 * rows and texts. Nothing here compares a pattern with a name or a property. Every user-visible string of the
 * view is an exported constant, so the specs read the same text the view shows.
 */

export enum ParticipationMode {
    COMPONENT = 'component',
    BRANCH = 'branch'
}

export enum DependencySource {
    MANUAL = 'MANUAL',
    PATTERN = 'PATTERN'
}

export enum MatchTarget {
    NAME = 'NAME',
    PROPERTY = 'PROPERTY'
}

export enum IncludedByKind {
    MANUAL = 'MANUAL',
    PATTERN = 'PATTERN',
    NAME_PATTERN = 'NAME_PATTERN',
    PROPERTY_PATTERN = 'PROPERTY_PATTERN'
}

export enum MatchedByKind {
    SHOWN = 'SHOWN',
    HIDDEN = 'HIDDEN',
    NONE = 'NONE'
}

export enum WhyNotPropertiesKind {
    LOAD_ERROR = 'LOAD_ERROR',
    HIDDEN = 'HIDDEN',
    NO_VCS = 'NO_VCS',
    NO_PROPERTIES = 'NO_PROPERTIES',
    TABLE = 'TABLE'
}

export const UNKNOWN_STATUS = 'UNKNOWN'
export const NONE_PLACEHOLDER = '-'
export const NO_FEATURE_SETS = 'No feature sets include this item.'
export const PARTICIPATION_LOAD_ERROR = 'Could not load the feature sets.'
export const INCLUDED_BY_TITLE = 'Included by'
export const INCLUDED_BY_MANUAL = 'Manual entry'
export const INCLUDED_BY_PATTERN = 'Pattern'
export const INCLUDED_BY_NAME_PATTERN = 'Name pattern'
export const INCLUDED_BY_PROPERTY_PATTERN = 'Property pattern'
export const MATCHED_HIDDEN_TEXT = 'Matched properties are hidden: they need read access to this component.'
export const WHY_NOT_NAME = 'why-not'
export const WHY_NOT_TITLE = 'Why is a feature set not listed?'
export const WHY_NOT_RULE = 'A feature set includes this component only through a manual entry for it or a dependency ' +
    'pattern that matches it. Name patterns match the component name. Property patterns match the properties of the ' +
    'component\'s VCS repository, listed below: keys and values are compared exactly (case-sensitive, not trimmed), and ' +
    'only properties from the sources a pattern accepts count.'
export const WHY_NOT_BRANCH_RULE = 'A pattern can match the component and still place another of its branches (target ' +
    'branch name, fallback to base); such a feature set is listed on that branch, not here.'
export const WHY_NOT_AUTO_INTEGRATE_RULE = 'This list counts dependency patterns only in feature sets whose ' +
    'auto-integrate is enabled. A feature set with auto-integrate disabled is listed here only through a manual ' +
    'entry, even when one of its patterns matches.'
export const NO_MATCH_COMPONENT = 'No pattern of a feature set with auto-integrate enabled matches this component, ' +
    'and no feature set has a manual entry for it.'
export const NO_MATCH_BRANCH = 'No feature set includes this branch: no manual entry names it and no pattern of a ' +
    'feature set with auto-integrate enabled places the component at this branch.'
export const PROPERTIES_LOAD_ERROR = 'Could not load the repository properties.'
export const PROPERTIES_HIDDEN = 'You cannot see the repository properties of this component: they need read access ' +
    'to the component.'
export const NO_VCS = 'This component has no VCS repository, so no property pattern can match it.'
export const NO_PROPERTIES = 'The component\'s VCS repository has no properties, so no property pattern can match it.'

/** A matched property as the server returns it. */
export interface PropertyMatch {
    key: string
    value: string
    source: string
}

export type MatchedBy =
    | { kind: MatchedByKind.SHOWN, entries: PropertyMatch[] }
    | { kind: MatchedByKind.HIDDEN }
    | { kind: MatchedByKind.NONE }

export type IncludedBy =
    | { kind: IncludedByKind.MANUAL }
    | { kind: IncludedByKind.PATTERN }
    | { kind: IncludedByKind.NAME_PATTERN, text: string }
    | { kind: IncludedByKind.PROPERTY_PATTERN, matched: MatchedBy }

export interface ParticipationRow {
    key: string
    org: string
    productUuid: string
    productName: string
    featureSetUuid: string
    featureSetName: string
    branchName: string | null
    status: string
    excluded: boolean
    includedBy: IncludedBy
}

/** How the server says a feature set includes the item: from the row's source and source pattern only. */
export function includedByOf (item: any): IncludedBy {
    if (item?.source === DependencySource.MANUAL) return { kind: IncludedByKind.MANUAL }
    const pattern = item?.sourcePattern
    if (!pattern) return { kind: IncludedByKind.PATTERN }
    if (pattern.matchTarget === MatchTarget.PROPERTY) {
        const matchedBy = item.matchedBy
        let matched: MatchedBy
        if (matchedBy === null || matchedBy === undefined) matched = { kind: MatchedByKind.HIDDEN }
        else if (matchedBy.length === 0) matched = { kind: MatchedByKind.NONE }
        else matched = { kind: MatchedByKind.SHOWN, entries: matchedBy }
        return { kind: IncludedByKind.PROPERTY_PATTERN, matched }
    }
    return { kind: IncludedByKind.NAME_PATTERN, text: pattern.pattern ?? '' }
}

/** The text of one matched property: key and value as returned, spaces kept. */
export function matchedByText (entry: PropertyMatch): string {
    return `${entry.key} = ${entry.value}`
}

function compareText (a: string, b: string): number {
    return a.localeCompare(b, undefined, { sensitivity: 'base' })
}

function compareRows (a: ParticipationRow, b: ParticipationRow): number {
    return compareText(a.productName, b.productName) ||
        compareText(a.featureSetName, b.featureSetName) ||
        (a.featureSetUuid < b.featureSetUuid ? -1 : a.featureSetUuid > b.featureSetUuid ? 1 : 0)
}

/**
 * One row per item the server returned, sorted for display by product name, feature set name, then uuid.
 * No row is added, dropped or changed.
 */
export function participationRows (items: any[] | null | undefined): ParticipationRow[] {
    return (items || []).map((item: any): ParticipationRow => ({
        key: item.featureSet.uuid,
        org: item.featureSet.org,
        productUuid: item.featureSet.componentDetails?.uuid ?? '',
        productName: item.featureSet.componentDetails?.name ?? '',
        featureSetUuid: item.featureSet.uuid,
        featureSetName: item.featureSet.name ?? '',
        branchName: item.branch ? item.branch.name : null,
        status: item.status ?? UNKNOWN_STATUS,
        excluded: item.autoIntegrateInclusion === AutoIntegrateInclusion.DISABLED,
        includedBy: includedByOf(item)
    })).sort(compareRows)
}

/** What the properties query of the view answered: failed, or the component (null when absent). */
export type PropertiesResult =
    | { failed: true }
    | { failed: false, component: { vcs?: string | null, properties?: any[] | null } | null | undefined }

export type WhyNotProperties =
    | { kind: WhyNotPropertiesKind.LOAD_ERROR }
    | { kind: WhyNotPropertiesKind.HIDDEN }
    | { kind: WhyNotPropertiesKind.NO_VCS }
    | { kind: WhyNotPropertiesKind.NO_PROPERTIES }
    | { kind: WhyNotPropertiesKind.TABLE, rows: any[] }

/**
 * The properties block of the why-not section, from Component.properties only. Properties the caller may not
 * read (null) give the hidden state and nothing derived from them: no vcs, no count.
 */
export function whyNotProperties (result: PropertiesResult): WhyNotProperties {
    if (result.failed) return { kind: WhyNotPropertiesKind.LOAD_ERROR }
    const component = result.component
    const properties = component?.properties
    if (!component || properties === null || properties === undefined) return { kind: WhyNotPropertiesKind.HIDDEN }
    if (properties.length === 0) {
        return component.vcs ? { kind: WhyNotPropertiesKind.NO_PROPERTIES } : { kind: WhyNotPropertiesKind.NO_VCS }
    }
    return { kind: WhyNotPropertiesKind.TABLE, rows: properties }
}

/** The no-match text of the mode, shown only when the participation query returned no rows. */
export function noMatchText (mode: string): string {
    return mode === ParticipationMode.BRANCH ? NO_MATCH_BRANCH : NO_MATCH_COMPONENT
}
