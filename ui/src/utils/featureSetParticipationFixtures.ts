/**
 * TEST-ONLY: world F of the participation specs, shaped as the server's answers to the participation and
 * properties documents. Seven feature sets of one product; FS1 and FS7 include the component through a property
 * pattern, FS3 and FS5 through a name pattern, FS2, FS4 and FS6 through a manual entry (FS4 excluded from
 * auto-integrate).
 */

export const NOW = Date.parse('2026-12-26T12:00:00Z')

export const P = { uuid: 'pat-p', pattern: null, matchTarget: 'PROPERTY' }
export const N = { uuid: 'pat-n', pattern: '^payments-api$', matchTarget: 'NAME' }
export const M = { key: 'team', value: 'payments', source: 'ORG_SYNC' }

const BRANCHES: Record<string, { uuid: string, name: string }> = {
    main: { uuid: 'br-main', name: 'main' },
    develop: { uuid: 'br-dev', name: 'develop' }
}

export function featureSet (n: number) {
    return { uuid: `fs-${n}`, name: `FS${n}`, org: 'org-1', componentDetails: { uuid: 'prod-1', name: 'Payments Platform' } }
}

export function item (n: number, source: string, status: string | null, branch: string | null, inclusion: string,
    sourcePattern: any, matchedBy: any[] | null): any {
    return {
        featureSet: featureSet(n),
        source,
        status,
        branch: branch === null ? null : BRANCHES[branch],
        autoIntegrateInclusion: inclusion,
        sourcePattern,
        matchedBy
    }
}

export const FS: Record<number, any> = {
    1: item(1, 'PATTERN', 'TRANSIENT', 'main', 'ENABLED', P, [M]),
    2: item(2, 'MANUAL', 'REQUIRED', 'main', 'ENABLED', null, null),
    3: item(3, 'PATTERN', 'IGNORED', 'main', 'ENABLED', N, null),
    4: item(4, 'MANUAL', 'REQUIRED', 'main', 'DISABLED', null, null),
    5: item(5, 'PATTERN', 'REQUIRED', 'develop', 'ENABLED', N, null),
    6: item(6, 'MANUAL', 'REQUIRED', 'main', 'ENABLED', null, null),
    7: item(7, 'PATTERN', 'TRANSIENT', 'develop', 'ENABLED', P, [M])
}

/** All seven rows, unsorted, as the component query returns them. */
export const F_COMPONENT = () => [FS[7], FS[3], FS[1], FS[6], FS[2], FS[5], FS[4]]

/** What the branch query returns at develop to a reader with BRANCH READ only: FS7's matchedBy is withheld. */
export const F_BRANCH_DEVELOP_READER = () => [FS[5], { ...FS[7], matchedBy: null }]

export const PR_LIST = () => ({
    uuid: 'comp-a',
    vcs: 'vcs-x',
    properties: [
        { key: 'team', value: 'payments', source: 'ORG_SYNC', syncedAt: '2026-11-01T08:00:00Z' },
        { key: 'tier', value: '1', source: 'ORG_SYNC', syncedAt: '2026-11-01T08:00:00Z' },
        { key: 'team', value: 'payments', source: 'CI_KEY', syncedAt: '2026-12-20T08:00:00Z' }
    ]
})
export const PR_NULL = () => ({ uuid: 'comp-a', vcs: 'vcs-x', properties: null })
export const PR_EMPTY_NOVCS = () => ({ uuid: 'comp-a', vcs: null, properties: [] })
export const PR_EMPTY_VCS = () => ({ uuid: 'comp-a', vcs: 'vcs-x', properties: [] })
