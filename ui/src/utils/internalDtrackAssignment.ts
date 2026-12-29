import type { DtrackRuleSyncState } from './dtrackRules'
import type { InternalDtrackInstance, InternalDtrackOrganization } from './internalDtrack'
import type { LicensePolicySyncState } from './licensePolicy'

// Which organizations use which internal Dependency-Track: what System Settings says about it, and what each change
// does, for the confirmation a global administrator reads before it. Package rules follow an assignment as the license policy
// does; an edition without them (packageRules is false) says nothing about them.

const INSTANCES_COST = 'Instances are created in the deployment configuration (the Helm values or the Compose overlay), '
    + 'not here. One more instance is one more Dependency-Track API server (about 2 GB of memory and 4 cores) with its own '
    + 'database (4 GB or more) and its own copy of the vulnerability data. An instance is used by one organization, or, when '
    + 'you set it to shared, by several: they then share its capacity'

export function instancesHint (packageRules: boolean): string {
    return INSTANCES_COST + (packageRules ? ', one license policy and one set of package rules' : ' and one license policy')
        + ', which the administrators of each of these organizations can change.'
}

export const AUTOMATIC_NOTE = '(assigned automatically: the only organization)'
export const NO_ORGANIZATION_TO_OFFER = 'No organization can be listed here.'

// What the server answers to a change that the list just read already rules out.
export const USED_BY_ANOTHER = 'This instance is used by another organization. Set it to shared before assigning a second organization.'
export const MORE_THAN_ONE = 'More than one organization uses this instance. Remove assignments until one is left.'
export const CHANGED_MEANWHILE = 'The assignment changed in the meantime. The list shows it as it is now.'

type NamedOrganization = Pick<InternalDtrackOrganization, 'uuid' | 'name'>

export function organizationName (o: NamedOrganization): string {
    return o.name ?? o.uuid
}

const names = (orgs: NamedOrganization[]): string => orgs.map(organizationName).join(', ')

/** How many organizations are assigned and not served; null for none, and where the count says nothing about them. */
export function notUsingNote (i: InternalDtrackInstance): string | null {
    const n = i.organizations.length - i.organizationCount
    if (i.configPresence !== 'CONFIGURED' || n <= 0) return null
    return `(${n} of them do not use it: an external Dependency-Track is set, or the organization is archived)`
}

export function unassignedText (orgs: NamedOrganization[]): string {
    return `Not scanned by an internal Dependency-Track: ${names(orgs)}. Assign each an instance, or leave it so.`
}

/** Why organizations that can be assigned are not among those the page lists as not scanned. */
export function notListedText (orgs: NamedOrganization[]): string {
    return `Also offered: ${names(orgs)}. They are not listed as unscanned because each of them uses an external `
        + 'Dependency-Track, is the built-in organization without users and components, or is waiting for the automatic first '
        + 'assignment.'
}

/** The instance the organization is assigned to in this list. */
export function instanceOf (instances: InternalDtrackInstance[], org: string): InternalDtrackInstance | undefined {
    return instances.find(i => i.organizations.some(o => o.uuid === org))
}

/**
 * Whether an assigned organization is scanned by its instance, as far as the page can tell. UNKNOWN: it is not, and the
 * reason cannot be read.
 */
export type OrganizationUse = 'INTERNAL' | 'EXTERNAL' | 'ARCHIVED' | 'UNKNOWN'

/**
 * @param live the organizations that are not archived; null when the backend does not serve them
 * @param isExternal whether the organization has an external integration
 */
export function organizationUse (org: NamedOrganization, instance: InternalDtrackInstance, live: string[] | null, isExternal: boolean): OrganizationUse {
    if (live) {
        if (!live.includes(org.uuid)) return org.name === null ? 'UNKNOWN' : 'ARCHIVED'
        return isExternal ? 'EXTERNAL' : 'INTERNAL'
    }
    return isExternal || instance.organizationCount === 0 ? 'UNKNOWN' : 'INTERNAL'
}

/** What happens to the organization's scanning when it is assigned to `to`, coming from `from` or from no instance. */
function assignedScanningText (org: string, to: InternalDtrackInstance, from: InternalDtrackInstance | undefined, isExternal: boolean): string {
    const b = to.name
    if (isExternal) return `${org} is assigned to ${b}. It uses an external Dependency-Track now; ${b} is used only if that integration is deleted.`
    if (!from) {
        const others = to.sharing === 'SHARED' && to.organizations.length ? `, together with ${names(to.organizations)}` : ''
        return `${org} will be scanned by ${b}${others}: its SBOM data is uploaded there.`
    }
    if (from.configPresence !== 'CONFIGURED') {
        return `${org} is assigned to ${from.name}, which is not in the deployment configuration any more. Its SBOM data will be `
            + `uploaded to ${b} and scanned there; findings stay visible meanwhile.`
    }
    return `${org} uses ${from.name} now. Its SBOM data will be uploaded to ${b} and scanned again there; findings stay visible meanwhile.`
}

/** What happens to license policies with that assignment. */
function assignedPolicyText (org: string, to: InternalDtrackInstance, from: InternalDtrackInstance | undefined): string {
    const b = to.name
    const shared = to.sharing === 'SHARED'
    if (!from) {
        return shared
            ? `The license policy of ${b} applies to it. Its administrators can change that policy, for every organization on ${b}. `
                + `A license policy kept for ${org} from earlier is removed.`
            : 'It starts with the license policy it had when it last used an internal Dependency-Track, if any; its administrators can change it.'
    }
    const a = from.name
    if (from.sharing === 'SHARED') {
        return shared
            ? `The license policy of ${b} will apply to it instead of that of ${a}.`
            : `It starts on ${b} with a copy of the license policy of ${a}, which its administrators can then change.`
    }
    return shared
        ? `The license policy of ${b} will apply to it. Its own license policy on ${a} stops applying and is removed. `
            + `Its administrators can change the policy of ${b}, for every organization on ${b}.`
        : `Its license policy moves to ${b} and is removed from ${a}.`
}

/** The same for an edition with package rules: they go where the license policy goes. */
function assignedPolicyAndRulesText (org: string, to: InternalDtrackInstance, from: InternalDtrackInstance | undefined): string {
    const b = to.name
    const shared = to.sharing === 'SHARED'
    // true also for an organization that does not use its instance yet
    const newViolations = `Once ${org} is scanned by ${b}, its releases can show new violations, and release rules that read them can act on them.`
    if (!from) {
        return shared
            ? `The license policy and package rules of ${b} apply to it. Its administrators can change both, for every organization on ${b}. `
                + `Any license policy and package rules kept for ${org} from earlier are removed. ${newViolations}`
            : 'It starts with the license policy and package rules it had when it last used an internal Dependency-Track, if any; its '
                + 'administrators can change them.'
    }
    const a = from.name
    if (from.sharing === 'SHARED') {
        return (shared
            ? `The license policy and package rules of ${b} will apply to it instead of those of ${a}. ${newViolations}`
            : `It starts on ${b} with a copy of the license policy and package rules of ${a}, which its administrators can then change.`)
            + rulesLeftBehindText(org, from)
    }
    return shared
        ? `The license policy and package rules of ${b} will apply to it. Its administrators can change both, for every organization on ${b}. `
            + `${newViolations} Its own license policy and package rules on ${a} stop applying and are removed.${copyFirstText(from)}`
        : `Its license policy and package rules move to ${b} and are removed from ${a}.`
}

/** Nobody can read or delete what is stored for an instance that left the configuration. */
const canOpen = (i: InternalDtrackInstance) => i.configPresence === 'CONFIGURED'

function copyFirstText (from: InternalDtrackInstance): string {
    return canOpen(from) ? ' Copy them first if they are still needed.' : ''
}

function rulesLeftBehindText (org: string, from: InternalDtrackInstance): string {
    return ` Package rules written by administrators of ${org} stay on ${from.name}.`
        + (canOpen(from) ? ' Delete those that hold names of internal packages first.' : '')
}

/**
 * Whether the last change to the license policy or to the package rules is still missing in Dependency-Track. ReARM applies
 * both together, so the state of either says it, and one of them can have none.
 */
export function pendingState (policy: LicensePolicySyncState | null, rules: DtrackRuleSyncState | null): 'PENDING' | 'FAILED' | null {
    const states = [policy, rules]
    return (['FAILED', 'PENDING'] as const).find(s => states.includes(s)) ?? null
}

/** A policy change that is not in Dependency-Track yet: the organization is then judged by what was there before. */
function pendingPolicyText (org: string, b: string, state: LicensePolicySyncState | null, packageRules: boolean): string {
    const what = packageRules ? 'license policy or package rules' : 'license policy'
    const until = `${org} can show license violations of an earlier policy${packageRules ? ', or violations of earlier package rules' : ''}.`
    if (state === 'PENDING') {
        return ` The last change to the ${what} of ${b} is not applied in its Dependency-Track yet (PENDING). Until it is, ${until}`
    }
    if (state === 'FAILED') {
        return ` The last change to the ${what} of ${b} could not be applied in its Dependency-Track (FAILED); ReARM keeps `
            + `trying. Until it is applied, ${until}`
    }
    return ''
}

/**
 * The confirmation before an organization is assigned to `to`.
 *
 * @param from the instance it is assigned to now; undefined for none
 * @param policyState that of the license policy of `to`, and with package rules what pendingState makes of both; null for none
 */
export function assignText (org: NamedOrganization, to: InternalDtrackInstance, from: InternalDtrackInstance | undefined,
    isExternal: boolean, policyState: LicensePolicySyncState | null, packageRules: boolean): string {
    const name = organizationName(org)
    const policyText = packageRules ? assignedPolicyAndRulesText : assignedPolicyText
    return `${assignedScanningText(name, to, from, isExternal)} ${policyText(name, to, from)}${pendingPolicyText(name, to.name, policyState, packageRules)}`
}

function removedScanningText (org: string, from: InternalDtrackInstance, use: OrganizationUse): string {
    const a = from.name
    if (use === 'ARCHIVED') return `${org} is archived and is no longer assigned to ${a}.`
    if (use === 'EXTERNAL') {
        return `${org} is no longer assigned to ${a}. It uses an external Dependency-Track now and nothing changes for it until that integration is deleted.`
    }
    if (from.configPresence !== 'CONFIGURED') {
        return `${org} is no longer assigned to ${a}, which is not in the deployment configuration any more. Findings already stored stay`
            + (use === 'UNKNOWN' ? '; no internal Dependency-Track updates them.' : ' and are no longer updated.')
    }
    if (use === 'UNKNOWN') return `${org} is no longer assigned to ${a}, which it did not use. Nothing else changes for it.`
    return `${org} will no longer be scanned by an internal Dependency-Track, and will see a warning that says so. Findings already stored stay and are no longer updated.`
}

/** The confirmation before an organization is removed from an instance. */
export function removeText (org: NamedOrganization, from: InternalDtrackInstance, use: OrganizationUse, packageRules: boolean): string {
    const name = organizationName(org)
    const a = from.name
    const scanning = removedScanningText(name, from, use)
    if (packageRules) {
        return `${scanning} ` + (from.sharing === 'SHARED'
            ? `The license policy and package rules of ${a} stay for the organizations that use it. A copy of both is kept for ${name}.`
                + rulesLeftBehindText(name, from)
            : 'Its license policy and package rules are kept and apply again when it is assigned an instance of its own; '
                + `${a} is left without either.`)
    }
    return `${scanning} ` + (from.sharing === 'SHARED'
        ? `The license policy of ${a} stays for the organizations that use it. A copy is kept for ${name}.`
        : `Its license policy is kept and applies again when it is assigned an instance of its own; ${a} is left without one.`)
}

/** The confirmation before the mode of an instance is changed to the other one. */
export function sharingText (i: InternalDtrackInstance, packageRules: boolean): string {
    if (packageRules) return sharingWithRulesText(i)
    const a = i.name
    if (i.sharing === 'EXCLUSIVE') {
        return `More than one organization can then use ${a}. They share its capacity and one license policy. The administrators of `
            + `every organization on ${a} can then change its license policy, and each change applies to all of them. The members of `
            + `every organization on ${a} can see the policy. The name of this instance, ${a}, is shown to the administrators of every `
            + 'organization on it.'
    }
    if (!i.organizations.length) return `Only one organization can then use ${a}. Its license policy is removed.`
    const org = organizationName(i.organizations[0])
    return `Only ${org} can then use ${a}. Its license policy stays and can be changed by the administrators of ${org}.`
}

function sharingWithRulesText (i: InternalDtrackInstance): string {
    const a = i.name
    if (i.sharing === 'EXCLUSIVE') {
        return `More than one organization can then use ${a}. They share its capacity, one license policy and one set of package rules. `
            + `The administrators of every organization on ${a} can then change its license policy, and change and delete all of its package `
            + 'rules, whichever organization wrote them, and each change applies to all of them. Package rules written by one of these '
            + `organizations are evaluated on the packages of every organization that uses ${a}, and the administrators of all of them can `
            + `read the rules. The members of every organization on ${a} can see the license policy, and the names of package rules on `
            + `violations. The name of this instance, ${a}, is shown to the administrators of every organization on it.`
    }
    if (!i.organizations.length) {
        return `Only one organization can then use ${a}. Its license policy and package rules are removed.${copyFirstText(i)}`
    }
    const org = organizationName(i.organizations[0])
    return `Only ${org} can then use ${a}. Its license policy and package rules stay, also rules that others wrote, and can be changed by `
        + `the administrators of ${org}.`
}
