// FDAW-22: groups and fact summaries for the specs of the gap editor. Only specs import this module.
import type { SupportGapFact, SupportGapFactSummary, SupportGapGroup } from './supportGaps'

export const RULE_UUID = '6f0d0d1e-1111-4a4a-8b8b-000000000001'
export const ACT_UUID = '6f0d0d1e-2222-4a4a-8b8b-000000000002'

export function ruleGroup (over: Partial<SupportGapGroup> = {}): SupportGapGroup {
    return { kind: 'RULE', count: 380, rule: { uuid: RULE_UUID, name: 'npm maintained', version: 3, currentVersion: 3, state: 'CURRENT' }, ...over }
}

export function bulkGroup (over: Partial<SupportGapGroup> = {}): SupportGapGroup {
    return {
        kind: 'BULK', count: 12,
        bulkAct: { uuid: ACT_UUID, kind: 'SUPPORT', form: 'TYPE', type: 'npm', namespace: null, assertedByName: 'Dana', assertedDate: '2026-11-30T10:00:00Z' },
        ...over
    }
}

export function missing (type: string | null, form: 'TYPE' | 'NAMESPACE' | 'NO_NAMESPACE' = 'TYPE', namespace: string | null = null,
    count = 5): SupportGapGroup {
    return { kind: 'MISSING', count, namespaceForm: form, type, namespace, namespaceKey: namespace }
}

export function summary (fact: SupportGapFact, over: Partial<SupportGapFactSummary> = {}): SupportGapFactSummary {
    return {
        fact, total: 475, filled: 412, missing: 63, missingDev: 0, withdrawn: 0,
        sources: [ruleGroup(), { kind: 'MANUAL', count: 32 }], sourcesTruncated: false, sourcesRest: 0,
        withdrawnGroups: [], missingByType: [missing('npm', 'TYPE', null, 40), missing('maven', 'TYPE', null, 23)],
        missingByTypeTruncated: false,
        missingByNamespace: [missing('npm', 'NAMESPACE', '@acme', 30), missing('npm', 'NO_NAMESPACE', null, 10)],
        missingByNamespaceTruncated: false, missingByNamespaceRest: 0, missingByNamespaceRestGroups: 0,
        ...over
    }
}
