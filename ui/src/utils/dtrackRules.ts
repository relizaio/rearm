import gql from 'graphql-tag'
import type { DependencyTrackInstance, InternalDtrackSharing } from './internalDtrack'
import { formatTime, syncErrorText, waitText, type DtrackPolicySyncError } from './licensePolicy'

// The package rules of an internal Dependency-Track: expressions in Dependency-Track's own language that are true for the
// packages to report, with the fixed texts the editor shows.

export type DtrackRuleViolationType = 'LICENSE' | 'SECURITY' | 'OPERATIONAL'
export type DtrackRuleStatus = 'ACTIVE' | 'DISABLED'
export type DtrackRuleSyncState = 'DISABLED' | 'INSTANCE_NOT_READY' | 'REFUSED' | 'FAILED' | 'PENDING' | 'REEVALUATING'
    | 'EVALUATION_FAILING' | 'IN_EFFECT'

/** What an author edits. */
export interface DtrackRuleContent {
    name: string
    description: string | null
    expression: string
    violationType: DtrackRuleViolationType
    status: DtrackRuleStatus
}

export interface DtrackComponentRule extends DtrackRuleContent {
    id: string
    syncState: DtrackRuleSyncState
    /** one reason per line; only with REFUSED */
    refusal: string | null
    /** the rule reads nothing of a package but its CPE and its vulnerabilities */
    followsCpe: boolean
    /** null when it has no bound */
    work: number | null
    workPerVulnerability: number | null
    /** the costliest part in words; null when none is worth naming */
    workPart: string | null
}

export interface DtrackComponentRuleSet {
    /** null when nothing is stored */
    revision: number | null
    rules: DtrackComponentRule[]
    unreadable: boolean
    /** null when nothing is stored */
    lastUpdated: string | null
    /** Stands for the organization's assignment at the time of the read, and goes back with its save; absent in a read by name. */
    assignment?: string | null
    maxRules: number
    lastError: DtrackPolicySyncError | null
    appliedAt: string | null
    /** groups of packages that count, those without a result of the rules applied last, and those of them that keep failing */
    groups: number
    groupsNotJudged: number
    groupsFailing: number
    /** not among groups */
    groupsAtRest: number
    /** packages the instance is not sent; not there from a backend that does not say it */
    packagesNotSent?: number
    dataLoading: boolean
    waitingSince: string | null
    usedWork: number
    maxWork: number
    usedWorkPerVulnerability: number
    maxWorkPerVulnerability: number
}

/** A rule as it is sent: without an id it is new. */
export interface DtrackComponentRuleInput extends DtrackRuleContent {
    id: string | null
}

/** Something the author has to correct; nothing was saved then. */
export interface DtrackComponentRuleError {
    /** the position in what was sent */
    ruleIndex: number
    field: string
    /** in the expression, from 1; null when the error has no place there */
    line: number | null
    column: number | null
    message: string
}

export interface DtrackComponentRuleSaveResult {
    /** null when there are errors */
    ruleSet: DtrackComponentRuleSet | null
    errors: DtrackComponentRuleError[]
}

const RULE_SET_FIELDS = `
    revision unreadable lastUpdated maxRules lastError appliedAt groups groupsNotJudged groupsFailing groupsAtRest dataLoading waitingSince
    usedWork maxWork usedWorkPerVulnerability maxWorkPerVulnerability
    packagesNotSent #additive-field
    rules { id name description expression violationType status syncState refusal followsCpe work workPerVulnerability workPart }
`

export const INTERNAL_DTRACK_COMPONENT_RULES_QUERY = gql`
    query internalDtrackComponentRules($name: String!) {
        internalDtrackComponentRules(name: $name) { ${RULE_SET_FIELDS} }
    }`

export const SAVE_INTERNAL_DTRACK_COMPONENT_RULES = gql`
    mutation saveInternalDtrackComponentRules($name: String!, $rules: DtrackComponentRuleSetInput!) {
        saveInternalDtrackComponentRules(name: $name, rules: $rules) {
            ruleSet { ${RULE_SET_FIELDS} }
            errors { ruleIndex field line column message }
        }
    }`

/**
 * The rules of the instance an organization is assigned to, with how that instance is used. The license policy is asked for
 * the name of the instance its assignment stands for: the rules do not say it.
 */
export const DEPENDENCY_TRACK_COMPONENT_RULES_QUERY = gql`
    query dependencyTrackComponentRules($org: ID!) {
        dependencyTrackComponentRules(org: $org) { ${RULE_SET_FIELDS} assignment }
        dependencyTrackInstance(org: $org) { assignment mode instanceName sharing state health }
        dependencyTrackLicensePolicyForAdmin(org: $org) { instanceName assignment }
    }`

export interface OrgComponentRulesAnswer {
    /** null for an organization that is assigned to no instance */
    dependencyTrackComponentRules: DtrackComponentRuleSet | null
    dependencyTrackInstance: DependencyTrackInstance
    dependencyTrackLicensePolicyForAdmin: { instanceName: string, assignment: string | null } | null
}

export const SAVE_DEPENDENCY_TRACK_COMPONENT_RULES = gql`
    mutation saveDependencyTrackComponentRules($org: ID!, $assignment: String!, $rules: DtrackComponentRuleSetInput!) {
        saveDependencyTrackComponentRules(org: $org, assignment: $assignment, rules: $rules) {
            ruleSet { ${RULE_SET_FIELDS} assignment }
            errors { ruleIndex field line column message }
        }
    }`

export const VIOLATION_TYPE_TEXT: Record<DtrackRuleViolationType, string> = {
    OPERATIONAL: 'Operational', SECURITY: 'Security', LICENSE: 'License'
}
export const STATUS_TEXT: Record<DtrackRuleStatus, string> = { ACTIVE: 'Switched on', DISABLED: 'Switched off' }

export const NO_RULES_TEXT = 'No package rules.'
export const UNREADABLE_TEXT = 'The stored rules cannot be read. Dependency-Track keeps the rules it has. Saving replaces them.'
export const FURTHER_CPE_HINT = 'This rule reads the package and its vulnerabilities together. It does not see vulnerabilities '
    + 'found only through a further CPE of a package.'
export const REFUSED_NOT_COUNTED = 'Rules that are refused are not counted here. While an active rule is refused for the work of '
    + 'the set, no rule can be added, switched on or made costlier: disable or delete the refused rule first.'
export const TYPE_HINT = 'ReARM rules read the number of violations of a type. They cannot tell two package rules of one type apart.'

/** For an organization that is assigned an instance and does not use it, or not yet. */
export const RULES_NOT_USED_HINT = 'These rules apply when the organization uses the internal Dependency-Track.'

/** What an administrator of an organization on a shared instance has to know, in paragraphs. */
export const SHARED_RULES_HINTS: string[] = [
    'This Dependency-Track is shared. These rules are evaluated on the packages of every organization that uses it, and their '
        + 'results appear on the releases of all of them. Administrators of the other organizations can read and change these '
        + 'rules too. The limit of rules and the limit of work are shared. The names of the rules appear on violations and can be '
        + 'read by the members of all these organizations.',
    'When a rule is switched off or deleted, or changed so that it no longer matches a package, its violations disappear from the '
        + 'releases of all these organizations, and release rules that rely on them can pass. What a release rule did because of '
        + 'a violation, for example a rejected release, is not taken back when the rule is changed or removed.',
    recheckText('the packages of every organization') + ', in all organizations on this instance.'
]
export const OWN_RULES_HINT = recheckText('the packages of this organization') + '.'

/** Without the full stop. A rule that is off is not on the instance, so nothing is checked again for it. */
function recheckText (packages: string): string {
    return 'When a rule that is switched on is added, deleted or gets another expression or type, and when a rule is switched on or '
        + `off, ${packages} are checked again, which can take hours on a large installation. Until then a release with a package `
        + 'that is scanned for the first time stays on Scan pending'
}

/** Whether this backend tries again what it does not send; an older one has nothing to try again. */
const triesAgain = (set: DtrackComponentRuleSet): boolean => set.packagesNotSent !== undefined && set.packagesNotSent !== null
/** packagesNotSent counts whole packages only, so it cannot say that nothing is tried again. */
const TRIED_AGAIN = 'Packages that are not sent, or are sent without a CPE or their license, are tried again after a change of the '
    + 'rules or Synchronize.'

/** For the people who run the Dependency-Track, when a check takes long. */
export function longCheckAdvice (set: DtrackComponentRuleSet): string {
    const again = triesAgain(set)
    return 'Disabling or deleting a rule stops new evaluations of it. It does not end an evaluation that is '
        + 'already running in Dependency-Track. After a change of rules the check of all groups can take hours on a large '
        + 'installation; that is no fault while the number of groups still to be checked goes down. '
        + (again ? `${TRIED_AGAIN} While that goes on the number can stand still for an hour or more, and it ends by itself. The scan `
            + 'status of an SBOM says what is being tried again. ' : '')
        + `If that number has not gone down for 30 minutes${again ? ',' : ' and'} no vulnerability data is being loaded`
        + `${again ? ' and no such packages are being tried again' : ''}, disable the rule that was added or changed last, wait until the `
        + 'change is no longer pending, and restart Dependency-Track. A hanging evaluation ends only with a restart of '
        + 'Dependency-Track. If this does not help, the cause is not a package rule.'
}
const LONG_CHECK_MS = 30 * 60_000

/** What a rule can and cannot say. */
export const RULE_HELP: string[] = [
    'A rule is evaluated by Dependency-Track for one package at a time. It sees the package (component), its known '
        + 'vulnerabilities (vulns) and the time (now).',
    'Dependency-Track does not see your products, releases or ReARM components. ReARM sends it each package of the organization '
        + 'once, in technical groups. A rule therefore cannot say \'only in product X\' or \'only in release 2.1\'; it applies to '
        + 'the package wherever it is used, and the violation shows on every release that holds the package.',
    'The package\'s dependency graph is not sent. project, depends_on, is_dependency_of, is_exclusive_dependency_of, '
        + 'is_direct_dependency_of, version_distance and message literals are not available. replace, join and format are not '
        + 'available. Hashes, properties and scope are empty. Publication dates and latest versions are filled only when '
        + 'Dependency-Track could look the package up, and for a new package often only after its first check, so a rule on them '
        + 'can miss it until the package is checked again, for example after Re-analyze.',
    'component.group and component.name are those of the package URL. A group that only the SBOM states is empty. A package that '
        + 'the package exclusions of its organization cover has no publication date.',
    'This is not the language of ReARM\'s approval rules, action guards and agent policies. release, approvals, branch and the '
        + 'other ReARM variables do not exist here, and component means a package here, not a ReARM component. To act on the '
        + 'result in a ReARM rule, read release.operationalViolations, release.securityViolations or release.licenseViolations.',
    'A release shows one violation per package and type. In the findings list its line names the rules that matched, after '
        + '\'Package rules:\'. A line names at most 24 rules, the first in sorted order (capital letters before small ones). When '
        + 'more rules of one type match a package the others are left out of the line; the package still counts once. Changelogs '
        + 'and their PDF show the type and the package only; notifications give the numbers of violations; the Finding '
        + 'Analysis page does not show the names.',
    'After a change Dependency-Track checks every package again; until a group of packages is checked, releases show the earlier '
        + 'result for it. A violation that begins or ends by itself in Dependency-Track, and a renamed rule, show on releases when '
        + 'ReARM next reads the results of that group of packages: after a change of its packages or of the rules, with '
        + 'Synchronize once Dependency-Track has evaluated the group again, or with Re-analyze, which asks for that evaluation. '
        + 'Until then it stays as it was, without a limit of time. Example: the violation of a rule on packages younger than 14 '
        + 'days ends on the fifteenth day in Dependency-Track and stays on the releases until such a read.',
    'A package can have more than one CPE. Dependency-Track judges each further CPE as an entry of its own, without purl, group '
        + 'or version. A rule that reads only vulns, or of component only its cpe, is judged on every entry and shown on the '
        + 'package when it is true for any of them; so a rule that tests that the CPE does not contain something is true for a '
        + 'package with a further CPE of another product. A rule that reads anything else of component is judged on the package\'s '
        + 'main entry only: it does not see vulnerabilities that are found only through a further CPE, and a count over vulns is '
        + 'per entry.',
    'A rule that fails for a package reports nothing for it, and ReARM cannot tell that from a rule that does not match. '
        + 'vulns[0].severity == "CRITICAL" fails for every package without a vulnerability; write vulns.exists(v, v.severity == '
        + '"CRITICAL"). Use has(...) before a field that can be missing.',
    'A rule that cannot be evaluated for a package reports nothing for it. Test the kind of package first, for example '
        + 'component.purl.startsWith("pkg:npm/") && component.matches_range("vers:npm/<4.17.21").',
    'A rule can check the license expression once, with spdx_expr_allows or spdx_expr_requires_any: put all licenses into one '
        + 'list. At most four rules that are switched on can do so, counted for the whole instance.',
    'A loop over vulns cannot run inside another loop. Filter first, then test: vulns.filter(v, ...).exists(v, ...).',
    'Dependency-Track can know a vulnerability under another id than the CVE, for example a GHSA id with the CVE as an alias. To '
        + 'find one by id, test both: vulns.exists(v, v.id == "CVE-2021-44228" || v.aliases.exists(a, a.id == "CVE-2021-44228")).',
    'Dependency-Track does not know the assessments made in ReARM. A vulnerability assessed as not affected or false positive in '
        + 'ReARM is still in vulns.',
    'Accepting a violation in ReARM is per package and type. An accepted operational violation of a package covers every rule of '
        + 'type OPERATIONAL for that package, also a rule added later.',
    'Examples in Dependency-Track\'s own documentation can be written for a newer version than this instance runs. A rule that '
        + 'gives a text instead of true or false is one such case.'
]

export const RULE_EXAMPLES: { text: string, expression: string }[] = [
    { text: 'Packages by name', expression: 'component.name in ["left-pad", "event-stream", "colors", "faker"]' },
    { text: 'A known exploited vulnerability', expression: 'vulns.exists(v, v.is_kev)' },
    { text: 'No license at all',
        expression: 'component.resolved_license.id == "" && component.license_name == "" && component.license_expression == ""' },
    { text: 'A critical vulnerability that is likely to be exploited',
        expression: 'vulns.filter(v, v.severity == "CRITICAL").exists(v, v.epss_score > 0.5)' }
]

const number = (n: number) => n.toLocaleString('en-US')
const packagesText = (n: number) => n === 1 ? '1 package' : `${number(n)} packages`

const isActive = (rule: DtrackComponentRule) => rule.status === 'ACTIVE'
/** The state of a rule that is neither switched off nor refused is that of the whole set. */
const sharesState = (rule: DtrackComponentRule) => rule.syncState !== 'DISABLED' && rule.syncState !== 'REFUSED'

/** The rule whose state is that of every rule the instance is to have; undefined when it is to have none. */
export function stateRule (set: DtrackComponentRuleSet): DtrackComponentRule | undefined {
    return set.rules.find(sharesState)
}

/** Whether ReARM or Dependency-Track still works on the rules, so that the page reads them again. */
export function isRuleSetSettling (set: DtrackComponentRuleSet): boolean {
    return set.rules.some(r => ['PENDING', 'FAILED', 'REEVALUATING', 'EVALUATION_FAILING'].includes(r.syncState))
}

/** Green only when nothing is missing: with groups that are not read at present, or packages that are not sent, the rules are not in effect for all. */
export function ruleStateTagType (rule: DtrackComponentRule, set: DtrackComponentRuleSet): 'success' | 'error' | 'default' | 'warning' {
    switch (rule.syncState) {
    case 'IN_EFFECT': return set.groupsAtRest > 0 || set.packagesNotSent ? 'warning' : 'success'
    case 'FAILED': case 'REFUSED': case 'EVALUATION_FAILING': return 'error'
    case 'DISABLED': return 'default'
    default: return 'warning'
    }
}

/**
 * What the state of a rule means. The reasons of a refusal are not in it: they are texts of their own.
 *
 * @param isShared whether several organizations can use the instance
 */
export function ruleStateText (rule: DtrackComponentRule, set: DtrackComponentRuleSet, isShared = false): string {
    switch (rule.syncState) {
    case 'DISABLED': return 'Switched off. Dependency-Track does not evaluate it.'
    case 'INSTANCE_NOT_READY':
        return `The internal Dependency-Track is not ready. The rule is applied when it is. Releases show the earlier result. ${waitText(isShared)}`
    case 'REFUSED':
        return 'The rule is refused and not applied. Its violations are removed from releases as the packages are checked again, so a '
            + 'ReARM rule that reads the number of violations of this type can pass where it failed before.'
    case 'FAILED': return `${failedText(set.lastError)} ${waitText(isShared)}`
    case 'PENDING': return `Saved. ReARM applies it at its next pass. Releases show the earlier result. ${waitText(isShared)}`
    case 'REEVALUATING':
        return [`Applied${set.appliedAt ? ' ' + formatTime(set.appliedAt) : ''}. Dependency-Track has not yet checked `
            + `${number(set.groupsNotJudged)} of ${number(set.groups)} groups of packages. Releases show the earlier result for those.`,
        ...(set.waitingSince ? [`The one waiting longest was sent ${formatTime(set.waitingSince)}.`] : []), ...addedTexts(set)].join(' ')
    case 'EVALUATION_FAILING': return [failingText(set), ...addedTexts(set)].join(' ')
    case 'IN_EFFECT': return [set.packagesNotSent ? `In effect, except for ${packagesText(set.packagesNotSent)}.` : 'In effect.', ...addedTexts(set)].join(' ')
    // a state this build has no text for is shown by its name
    default: return rule.syncState
    }
}

function failedText (error: DtrackPolicySyncError | null): string {
    const until = 'Until then Dependency-Track judges by the rules it had, or by part of the new ones.'
    switch (error) {
    case 'POLICY_TOO_LARGE': case 'LICENSE_UNKNOWN_TO_DTRACK':
        return 'The rules are not applied yet, because the license policy of this Dependency-Track cannot be applied: '
            + syncErrorText(error, undefined)
    case 'UNREACHABLE':
        return `The rules are not applied yet: Dependency-Track did not answer. ReARM keeps trying. ${until}`
    case 'UNEXPECTED_RESPONSE':
        return 'The rules are not applied yet: Dependency-Track gave an answer ReARM does not expect. ReARM keeps trying; the backend '
            + `log has the request. ${until}`
    default: return `The rules are not applied yet${error ? `: ${error}` : ''}. ReARM keeps trying. ${until}`
    }
}

function failingText (set: DtrackComponentRuleSet): string {
    const costliest = costliestRule(set)
    return `Dependency-Track gave no result for ${number(set.groupsFailing)} of ${number(set.groups)} groups of packages, twice or `
        + `more in a row (${number(set.groupsNotJudged)} are not checked since the rules were applied`
        + `${set.appliedAt ? ' ' + formatTime(set.appliedAt) : ''}). ReARM sends them again. Releases show the earlier result for `
        + 'those; rule violations, license violations and vulnerabilities of those packages are not updated. '
        + (triesAgain(set) ? `${TRIED_AGAIN} This state can come from that, and then it ends by itself. If it does not, and` : 'If')
        + ' a rule was added or changed shortly before this began, switch it off: a rule that needs much work can be the cause. '
        + (costliest ? `The active rule that needs the most work is "${costliest.name}": ${workText(costliest)}. ` : '')
        + 'Otherwise the logs of Dependency-Track and of ReARM have the reason.'
}

function addedTexts (set: DtrackComponentRuleSet): string[] {
    const added: string[] = []
    if (set.dataLoading) {
        added.push('Dependency-Track is still loading its vulnerability data. Until it has, releases keep the vulnerabilities and rule '
            + 'violations they had.')
    }
    if (set.lastError) added.push(syncErrorText(set.lastError, 'IN_EFFECT'))
    if (set.groupsAtRest > 0) {
        added.push(`${set.groupsAtRest === 1 ? '1 group of packages is' : `${number(set.groupsAtRest)} groups of packages are`} not read at `
            + 'present; the findings state of their organization says why.')
    }
    if (set.packagesNotSent) {
        added.push(`${packagesText(set.packagesNotSent)} ${set.packagesNotSent === 1 ? 'is' : 'are'} not sent to this Dependency-Track, `
            + `so no rule is evaluated for ${set.packagesNotSent === 1 ? 'it' : 'them'}. The scan status of an SBOM names its own.`)
    }
    return added
}

/** Whether to show the advice on a check that takes long. */
export function isLongCheck (rule: DtrackComponentRule, set: DtrackComponentRuleSet): boolean {
    if (rule.syncState === 'EVALUATION_FAILING') return true
    return rule.syncState === 'REEVALUATING' && !!set.waitingSince && Date.now() - new Date(set.waitingSince).getTime() > LONG_CHECK_MS
}

/** The rule on the instance that needs the most work for a package, then for a vulnerability; the first of equals. */
function costliestRule (set: DtrackComponentRuleSet): DtrackComponentRule | undefined {
    const work = (r: DtrackComponentRule) => r.work ?? 0
    const perVulnerability = (r: DtrackComponentRule) => r.workPerVulnerability ?? 0
    // a stable sort keeps the first of equals in front
    return set.rules.filter(r => sharesState(r) && r.work !== null)
        .sort((a, b) => work(b) - work(a) || perVulnerability(b) - perVulnerability(a))[0]
}

/** What a rule needs; empty for one without a bound. */
export function workText (rule: DtrackComponentRule): string {
    if (rule.work === null) return ''
    return `${number(rule.work)} for one package, ${number(rule.workPerVulnerability ?? 0)} for each of its vulnerabilities`
}

export function usedWorkText (set: DtrackComponentRuleSet): string {
    return `${number(set.rules.length)} of at most ${number(set.maxRules)} rules. Work of the active rules: ${number(set.usedWork)} of `
        + `${number(set.maxWork)} for one package, ${number(set.usedWorkPerVulnerability)} of ${number(set.maxWorkPerVulnerability)} for `
        + 'each of its vulnerabilities.'
}

/** Empty when nothing is stored. */
export function rulesChangedText (set: DtrackComponentRuleSet): string {
    return set.lastUpdated ? `Last changed ${formatTime(set.lastUpdated)}.` : ''
}

export function hasRefusedRule (set: DtrackComponentRuleSet): boolean {
    return set.rules.some(r => isActive(r) && r.syncState === 'REFUSED')
}

/** Whether to say that vulnerabilities of a further CPE are not seen. */
export function missesFurtherCpes (rule: DtrackComponentRule): boolean {
    return !rule.followsCpe && /\bvulns\b/.test(rule.expression)
}

export function toInput (rule: DtrackComponentRule): DtrackComponentRuleInput {
    const { id, name, description, expression, violationType, status } = rule
    return { id, name, description, expression, violationType, status }
}

/**
 * The page asks before a rule reaches every release: a rule that is switched on and is new, or was switched off, or reports
 * other packages or another type than before.
 *
 * @param stored undefined for a new rule
 */
export function ruleNeedsConfirmation (stored: DtrackRuleContent | undefined, next: DtrackRuleContent): boolean {
    if (next.status !== 'ACTIVE') return false
    return stored?.status !== 'ACTIVE' || stored.expression !== next.expression || stored.violationType !== next.violationType
}

/** @param organizations how many use the instance now */
export function ruleConfirmText (type: DtrackRuleViolationType, organizations: number): string {
    const whose = organizations === 1 ? '1 organization that uses' : `${number(organizations)} organizations that use`
    const reach = organizations > 0 ? `This rule will be evaluated for every package of the ${whose} this Dependency-Track.`
        : 'No organization uses this Dependency-Track yet; the rule will be evaluated for every package of those that will.'
    return reach + matchText(type) + (organizations > 1 ? NAME_IS_SEEN : '')
}

/**
 * The same for an administrator of an organization, who is told of no number of others.
 *
 * @param sharing how the instance is used now; when it is not known the text speaks of every organization
 * @param isUsed whether the organization uses the instance it is assigned to
 */
export function orgRuleConfirmText (type: DtrackRuleViolationType, sharing: InternalDtrackSharing | null, isUsed: boolean): string {
    const isOwn = sharing === 'EXCLUSIVE'
    return `This rule will be evaluated for every package of ${isOwn ? 'this organization' : 'all organizations that use this Dependency-Track'}.`
        + matchText(type) + (isOwn ? '' : NAME_IS_SEEN)
        + (isUsed ? '' : ' For this organization it takes effect when it uses the internal Dependency-Track.')
}

const NAME_IS_SEEN = ' Members of all these organizations can see the name of the rule.'

function matchText (type: DtrackRuleViolationType): string {
    const kind = (VIOLATION_TYPE_TEXT[type] ?? type).toLowerCase()
    return ` ReARM cannot say beforehand how many packages it matches. Every match is ${type === 'OPERATIONAL' ? 'an' : 'a'} `
        + `${kind} violation on each release that holds the package, and releases can start to fail ReARM rules that read the number `
        + `of ${kind} violations. To look first, save the rule with a violation type that none of your ReARM rules reads, look at the `
        + 'violations it raises, then change the type.'
}

/** @param isShared whether several organizations can use the instance */
export function deleteRuleText (rule: DtrackComponentRule, isShared = false): string {
    return rule.syncState === 'DISABLED' ? 'The rule and its expression are gone then.'
        : 'The rule and its expression are gone then. Its violations are removed from releases '
            + (isShared ? 'of all organizations that use this Dependency-Track ' : '') + 'as the packages are checked again, so a '
            + 'ReARM rule that reads the number of violations of this type can pass where it failed before.'
}

/** An error at its place in the expression, when it has one. */
export function ruleErrorText (e: DtrackComponentRuleError): string {
    if (e.line === null) return e.message
    return `Line ${e.line}${e.column === null ? '' : `, column ${e.column}`}: ${e.message}`
}
