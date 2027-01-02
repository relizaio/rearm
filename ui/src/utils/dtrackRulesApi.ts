import graphqlClient from './graphql'
import { sendOrWithoutAdditiveFields } from './graphqlDriftFallback'
import {
    DEPENDENCY_TRACK_COMPONENT_RULES_QUERY, INTERNAL_DTRACK_COMPONENT_RULES_QUERY, SAVE_DEPENDENCY_TRACK_COMPONENT_RULES,
    SAVE_INTERNAL_DTRACK_COMPONENT_RULES, type DtrackComponentRuleInput, type DtrackComponentRuleSaveResult,
    type DtrackComponentRuleSet, type OrgComponentRulesAnswer
} from './dtrackRules'
import type { DependencyTrackInstance } from './internalDtrack'

// The reads and the save of package rules, by the name of an instance or by an organization that is assigned to one.

/** The rules, null when there are none to show, and for an organization how its instance is used. */
export interface RulesAnswer {
    rules: DtrackComponentRuleSet | null
    instance: DependencyTrackInstance | null
}

const MAX_READS = 3

export async function readRulesByName (name: string): Promise<RulesAnswer> {
    const resp = await sendOrWithoutAdditiveFields(INTERNAL_DTRACK_COMPONENT_RULES_QUERY,
        query => graphqlClient.query<{ internalDtrackComponentRules: DtrackComponentRuleSet | null }>({ query, variables: { name }, fetchPolicy: 'no-cache' }))
    return { rules: resp.data?.internalDtrackComponentRules ?? null, instance: null }
}

/**
 * The organization can be moved while the server puts the answer together, so parts that do not belong to one assignment are
 * read again. Without knowing how the instance is used there is no answer.
 */
export async function readRulesOfOrg (org: string): Promise<RulesAnswer> {
    for (let i = 0; i < MAX_READS; i++) {
        const resp = await sendOrWithoutAdditiveFields(DEPENDENCY_TRACK_COMPONENT_RULES_QUERY,
            query => graphqlClient.query<OrgComponentRulesAnswer>({ query, variables: { org }, fetchPolicy: 'no-cache' }))
        const { dependencyTrackComponentRules: rules, dependencyTrackInstance: instance, dependencyTrackLicensePolicyForAdmin: policy } = resp.data!
        const name = instance.assignment === 'ASSIGNED' ? instance.instanceName : null
        if ((policy?.instanceName ?? null) !== name || (policy?.assignment ?? null) !== (rules?.assignment ?? null)) continue
        if (rules && !instance.sharing) throw new Error('It is not known how the instance of the organization is used')
        return { rules, instance }
    }
    throw new Error('The Dependency-Track of the organization changed during each read')
}

/**
 * Saves the whole list. It names the revision, and for an organization the assignment, that `from` was read with, so the
 * server refuses to overwrite what somebody else changed since, and to write to another instance.
 */
export async function saveRules (of: { name?: string, org?: string }, from: DtrackComponentRuleSet, list: DtrackComponentRuleInput[]): Promise<DtrackComponentRuleSaveResult> {
    const rules = { rules: list, expectedRevision: from.revision }
    if (of.org) {
        const resp = await sendOrWithoutAdditiveFields(SAVE_DEPENDENCY_TRACK_COMPONENT_RULES,
            mutation => graphqlClient.mutate<{ saveDependencyTrackComponentRules: DtrackComponentRuleSaveResult }>({
                mutation,
                variables: { org: of.org, assignment: from.assignment, rules },
                fetchPolicy: 'no-cache'
            }))
        return resp.data!.saveDependencyTrackComponentRules
    }
    const resp = await sendOrWithoutAdditiveFields(SAVE_INTERNAL_DTRACK_COMPONENT_RULES,
        mutation => graphqlClient.mutate<{ saveInternalDtrackComponentRules: DtrackComponentRuleSaveResult }>({
            mutation,
            variables: { name: of.name, rules },
            fetchPolicy: 'no-cache'
        }))
    return resp.data!.saveInternalDtrackComponentRules
}
