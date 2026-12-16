// Fixtures of the References tab specs (TPF-333, design TPF-308 section 4). Every object holds exactly
// the fields ReleaseReferencesOfReleaseGql selects, so releaseReferencesSchema.spec.ts can execute the
// document over them and get them back unchanged.
//
// DOC is a release of the document component TM (SPECIFICATION=THREAT_MODEL, COMPLIANCE_DOCUMENT=FEDRAMP),
// DOC2 a second release of TM. P is a product with releases P1, P2, P3, Q another product. A is the
// answer served for DOC and B the one for DOC2: they differ in every row (A targets P, B targets Q).

export const uuidOf = (n: number): string => `00000000-0000-4000-8000-${n.toString().padStart(12, '0')}`

export const ORG = uuidOf(9)

/** The range text holding the characters the server does not refuse in a range. */
export const RANGE_Q = 'vers:generic/>=1.0|<2.0"&\'()'

const docIds = [
    { idType: 'SPECIFICATION', idValue: 'THREAT_MODEL' },
    { idType: 'COMPLIANCE_DOCUMENT', idValue: 'FEDRAMP' }
]
export const TM = { uuid: uuidOf(1), name: 'Threat model', type: 'COMPONENT', status: 'ACTIVE', documentIdentifiers: docIds }
export const SM = { uuid: uuidOf(5), name: 'System design', type: 'COMPONENT', status: 'ACTIVE',
    documentIdentifiers: [{ idType: 'SPECIFICATION', idValue: 'ARCHITECTURE' }] }
export const P = { uuid: uuidOf(2), name: 'Payments', type: 'PRODUCT', status: 'ACTIVE', documentIdentifiers: [] }
export const Q = { uuid: uuidOf(3), name: 'Quotas', type: 'PRODUCT', status: 'ACTIVE', documentIdentifiers: [] }
export const LIB = { uuid: uuidOf(4), name: 'Ledger library', type: 'COMPONENT', status: 'ACTIVE', documentIdentifiers: [] }
export const CLI = { uuid: uuidOf(6), name: 'Cashier app', type: 'COMPONENT', status: 'ACTIVE', documentIdentifiers: [] }

/** The release documents' componentDetails of TM, with its identifiers. */
export const TM_DETAILS = { uuid: TM.uuid, name: TM.name, type: 'COMPONENT', identifiers: docIds }
/** The same component as a release document serves it without a document identifier. */
export const PLAIN_DETAILS = { uuid: P.uuid, name: P.name, type: 'PRODUCT', identifiers: [] }

const release = (n: number, version: string, day: number) =>
    ({ uuid: uuidOf(n), version, lifecycle: 'ASSEMBLED', createdDate: `2026-11-${String(day).padStart(2, '0')}T10:00:00Z` })

export const DOC = release(101, '1.0', 1)
export const DOC2 = release(102, '2.0', 2)
export const SM1 = release(111, '0.9', 3)
export const P1 = release(201, '1.1', 4)
export const P2 = release(202, '1.2', 5)
export const P3 = release(203, '1.3', 6)
export const Q1 = release(301, '7.1', 7)
export const LIB1 = release(401, '3.4.0', 8)
export const CLI1 = release(601, '5.0.1', 9)
export const CLI2 = release(602, '5.0.2', 10)

/** n releases of a product, newest first. */
export const manyReleases = (base: number, n: number) =>
    Array.from({ length: n }, (_, i) => release(base + n - i, `9.${n - i}`, 1 + ((n - i) % 27)))

interface LinkSpec {
    n: number
    type: 'DESCRIBES' | 'DERIVED_FROM'
    source: any
    sourceComponent: any
    targetComponent: any
    targetRelease?: any
    targetRange?: string
    rangeExtent?: 'BOUNDED' | 'STANDING' | null
    note?: string | null
    /** A branch link: the branch it starts at and its lifecycle; `source` is then the release it resolves to (or null). */
    sourceBranch?: any
    minLifecycle?: 'DRAFT' | 'ASSEMBLED' | 'READY_TO_SHIP' | 'GENERAL_AVAILABILITY'
    supersession?: 'CURRENT' | 'SUPERSEDED' | 'NOT_IN_EFFECT' | null
    supersededBy?: any
}

/** A link as an incoming list serves it: no scope selected. */
export function incoming (l: LinkSpec) {
    return {
        uuid: uuidOf(l.n),
        org: ORG,
        type: l.type,
        status: 'ACTIVE',
        note: l.note ?? null,
        createdDate: '2026-12-01T12:00:00Z',
        source: l.source,
        sourceComponent: l.sourceComponent,
        targetComponent: l.targetComponent,
        targetMode: l.targetRange !== undefined ? 'RANGE' : 'PIN',
        targetRelease: l.targetRelease ?? null,
        targetRange: l.targetRange ?? null,
        rangeExtent: l.targetRange !== undefined ? (l.rangeExtent ?? null) : null,
        sourceKind: l.sourceBranch ? 'BRANCH' : 'RELEASE',
        sourceBranch: l.sourceBranch ?? null,
        minLifecycle: l.sourceBranch ? (l.minLifecycle ?? 'ASSEMBLED') : null,
        supersession: l.supersession ?? null,
        supersededBy: l.supersededBy ?? null
    }
}

/** A link as the outgoing list serves it, with its scope. */
export function outgoing (l: LinkSpec, scope: any) {
    return { ...incoming(l), scope }
}

const pinScope = (r: any) => ({ state: 'RESOLVED', tested: 1, total: 1, noOrder: 0, releases: [r] })

export const A_PIN = outgoing({ n: 1001, type: 'DESCRIBES', source: DOC, sourceComponent: TM, targetComponent: P, targetRelease: P2 }, pinScope(P2))
export const A_RANGE = outgoing({ n: 1002, type: 'DESCRIBES', source: DOC, sourceComponent: TM, targetComponent: P, targetRange: RANGE_Q, rangeExtent: 'STANDING' },
    { state: 'RESOLVED', tested: 12, total: 3, noOrder: 0, releases: [P3, P2, P1] })
export const A_DERIVED_FROM = outgoing({ n: 1003, type: 'DERIVED_FROM', source: DOC, sourceComponent: TM, targetComponent: SM, targetRelease: SM1 }, pinScope(SM1))
export const A_DESCRIBED_BY = incoming({ n: 1004, type: 'DESCRIBES', source: SM1, sourceComponent: SM, targetComponent: TM, targetRelease: DOC, note: 'model of the payments flow' })
export const A_DERIVED_BY = incoming({ n: 1005, type: 'DERIVED_FROM', source: CLI1, sourceComponent: CLI, targetComponent: TM, targetRelease: DOC })

/** The base branch of the document component TM, and the feature set (a product) it is drawn on. */
export const TM_BRANCH = { uuid: uuidOf(701), name: 'main', type: 'BASE', status: 'ACTIVE' }
export const FS = { uuid: uuidOf(7), name: 'Payments docs', type: 'PRODUCT', status: 'ACTIVE', documentIdentifiers: docIds }
export const FS_BRANCH = { uuid: uuidOf(702), name: 'Release 3', type: 'FEATURE', status: 'ACTIVE' }

/** The answer for the branch page of FS_BRANCH: a range with the default lifecycle and a pin of General availability. */
export const BRANCH_RANGE = outgoing({ n: 4001, type: 'DESCRIBES', source: DOC2, sourceComponent: FS, sourceBranch: FS_BRANCH, targetComponent: P,
    targetRange: 'vers:semver/>=1.0.0|<2.0.0', rangeExtent: 'BOUNDED', supersession: 'CURRENT' },
{ state: 'RESOLVED', tested: 3, total: 3, noOrder: 0, releases: [P3, P2, P1] })
export const BRANCH_PIN = outgoing({ n: 4002, type: 'DESCRIBES', source: null, sourceComponent: FS, sourceBranch: FS_BRANCH, targetComponent: Q,
    targetRelease: Q1, minLifecycle: 'GENERAL_AVAILABILITY', supersession: 'NOT_IN_EFFECT' }, pinScope(Q1))
export const BRANCH_ANSWER = { outgoing: [BRANCH_RANGE, BRANCH_PIN] }

/** The answer for the branch page of an empty feature set. */
export const BRANCH_EMPTY = { outgoing: [] }

/** The answer for DOC: a row in every section. */
export const A = {
    outgoing: [A_PIN, A_RANGE, A_DERIVED_FROM],
    describedBy: [A_DESCRIBED_BY],
    derivedBy: [A_DERIVED_BY]
}

/** A with one more Describes link, as a reload after a save answers it. */
export const A2 = {
    ...A,
    outgoing: [outgoing({ n: 1006, type: 'DESCRIBES', source: DOC, sourceComponent: TM, targetComponent: LIB, targetRelease: LIB1 }, pinScope(LIB1)), ...A.outgoing]
}

/** The answer for DOC2: every row other than A's, targets on Q. */
export const B = {
    outgoing: [
        outgoing({ n: 2001, type: 'DESCRIBES', source: DOC2, sourceComponent: TM, targetComponent: Q, targetRelease: Q1 }, pinScope(Q1)),
        outgoing({ n: 2002, type: 'DESCRIBES', source: DOC2, sourceComponent: TM, targetComponent: Q, targetRange: 'vers:semver/>=7.0.0', rangeExtent: 'STANDING' },
            { state: 'RESOLVED', tested: 14, total: 12, noOrder: 0, releases: manyReleases(3100, 12) })
    ],
    describedBy: [incoming({ n: 2004, type: 'DESCRIBES', source: SM1, sourceComponent: SM, targetComponent: TM, targetRelease: DOC2, note: 'quota rules' })],
    derivedBy: [incoming({ n: 2005, type: 'DERIVED_FROM', source: CLI2, sourceComponent: CLI, targetComponent: TM, targetRelease: DOC2 })]
}

/** The Described by rows of product release P2: a pin from DOC, and DOC's range over P. */
export const P2_BY_PIN = incoming({ n: 3001, type: 'DESCRIBES', source: DOC, sourceComponent: TM, targetComponent: P, targetRelease: P2 })
export const P2_BY_RANGE = incoming({ n: 3002, type: 'DESCRIBES', source: DOC, sourceComponent: TM, targetComponent: P, targetRange: RANGE_Q, rangeExtent: 'STANDING' })
export const P2_ANSWER = { outgoing: [], describedBy: [P2_BY_PIN, P2_BY_RANGE], derivedBy: [] }

/** n Described by pins of one release, for the pages of a table. */
export const describedByRows = (n: number, base = 5000) => Array.from({ length: n }, (_, i) =>
    incoming({ n: base + i, type: 'DESCRIBES', source: release(base + 1000 + i, `0.${i}`, 1 + (i % 27)), sourceComponent: SM, targetComponent: P, targetRelease: P2 }))
