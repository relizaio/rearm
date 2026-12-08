import { describe, it, expect, vi } from 'vitest'
import { expectSwept } from './__fixtures__/fdaSweep'
import { belongsToLabel, generatedArtifactRows, isSyntheticArtifact, syntheticArtifactsAvailable, syntheticHistoryText,
    generatedArtifactDownloadRef, generatedArtifactOrigin, packagePartsByArtifact } from './generatedArtifacts'
import { packagePageRoute } from './submissions'

vi.mock('./fetchClient', () => ({ fetchWithAuth: vi.fn(), fetchArrayBufferWithAuth: vi.fn() }))

describe('generatedArtifactRows', () => {
    it('answers the synthetic list only, in order, marked as generated for the release', () => {
        const details = [
            { uuid: 's-2', tags: [{ key: 'syntheticArtifact', value: 'true' }] },
            { uuid: 's-1' }
        ]

        const rows = generatedArtifactRows(details, 'rel-1')

        expect(rows.map(r => r.uuid)).toEqual(['s-2', 's-1'])
        expect(rows.every(r => r.belongsTo === 'Generated' && r.belongsToUUID === 'rel-1')).toBe(true)
        expect(rows[1].tags).toEqual([])
    })

    it('is empty when nothing was loaded (CE, or before the load answers)', () => {
        expect(generatedArtifactRows(undefined, 'rel-1')).toEqual([])
        expect(generatedArtifactRows(null, 'rel-1')).toEqual([])
        expect(generatedArtifactRows([], 'rel-1')).toEqual([])
    })

    it('does not change the release it reads', () => {
        const ad = { uuid: 's-1', tags: [] }
        generatedArtifactRows([ad], 'rel-1')
        expect(ad).toEqual({ uuid: 's-1', tags: [] })
    })
})

describe('isSyntheticArtifact', () => {
    it('is true for the system tag', () => {
        expect(isSyntheticArtifact({ tags: [{ key: 'syntheticArtifact', value: 'true' }] })).toBe(true)
    })

    it('is true for a SYNTHETIC internal BOM', () => {
        expect(isSyntheticArtifact({ tags: [], internalBom: { id: 'b', belongsTo: 'SYNTHETIC' } })).toBe(true)
    })

    it('is false otherwise', () => {
        expect(isSyntheticArtifact({ tags: [{ key: 'syntheticArtifact', value: 'false' }] })).toBe(false)
        expect(isSyntheticArtifact({ tags: [], internalBom: { id: 'b', belongsTo: 'RELEASE' } })).toBe(false)
        expect(isSyntheticArtifact({})).toBe(false)
        expect(isSyntheticArtifact(null)).toBe(false)
    })
})

describe('belongsToLabel', () => {
    it('maps the belongsTo values', () => {
        expect(belongsToLabel('RELEASE')).toBe('Release')
        expect(belongsToLabel('SCE')).toBe('Source Code Entry')
        expect(belongsToLabel('DELIVERABLE')).toBe('Deliverable')
        expect(belongsToLabel('SYNTHETIC')).toBe('Generated')
    })

    it('passes an unknown value or an existing label through', () => {
        expect(belongsToLabel('AGENT_SESSION')).toBe('AGENT_SESSION')
        expect(belongsToLabel('Release')).toBe('Release')
        expect(belongsToLabel(undefined)).toBe('')
    })
})

describe('syntheticHistoryText', () => {
    const details = [{ uuid: 's-1', type: 'BOM', displayIdentifier: 'aggregated.cdx.json' }]

    it('names a bound generated artifact by type label and display id', () => {
        expect(syntheticHistoryText('s-1', details)).toBe('Generated artifact: BOM aggregated.cdx.json')
    })

    it('says the artifact is no longer attached once it is not bound, or nothing was loaded; never its uuid', () => {
        expect(syntheticHistoryText('s-gone', details)).toBe('Generated artifact (no longer attached)')
        expect(syntheticHistoryText('s-gone', [])).toBe('Generated artifact (no longer attached)')
        expect(syntheticHistoryText('s-gone', undefined)).toBe('Generated artifact (no longer attached)')
    })

    /** FDAW-78 row 12 (REQ-66): the type by its label, missing pieces dropped, no uuid. */
    it('reads in words: the type label, the display id, the fallbacks (FDAW-78 row 12)', () => {
        const id = '3bef7cde-2edb-47cb-aa4e-94487c2cdced'
        const outs = [
            syntheticHistoryText(id, [{ uuid: id, type: 'REGULATORY_DOCUMENT', displayIdentifier: 'p-2.4.0-narrative.txt' }]),
            syntheticHistoryText(id, [{ uuid: id, type: 'REGULATORY_DOCUMENT' }]),
            syntheticHistoryText(id, [{ uuid: id }]),
            syntheticHistoryText(id, []),
            syntheticHistoryText(id, null),
        ]
        expect(outs).toEqual([
            'Generated artifact: Regulatory document p-2.4.0-narrative.txt',
            'Generated artifact: Regulatory document',
            'Generated artifact',
            'Generated artifact (no longer attached)',
            'Generated artifact (no longer attached)',
        ])
        expectSwept(outs.join('\n'))
    })
})

describe('syntheticArtifactsAvailable', () => {
    // CE is pinned against the CE schema in generatedArtifactsSchemaDrift.spec.ts.
    it('is true on every licensed edition, and on an unloaded user as the rest of the UI does', () => {
        for (const t of ['SAAS', 'DEMO', 'MANAGED_SERVICE', undefined, null]) {
            expect(syntheticArtifactsAvailable(t)).toBe(true)
        }
    })
})

describe('generated artifact download and submission facts', () => {
    const ART = '0f8fad5b-d9cb-469f-a165-70867728950e'

    it('downloads the current version under the display identifier, and nothing without an integer version', () => {
        expect(generatedArtifactDownloadRef({ uuid: ART, version: '3', displayIdentifier: 'shop-1.0-default-tea-aggregate.cdx.json' }))
            .toEqual({ uuid: ART, version: 3, fileName: 'shop-1.0-default-tea-aggregate.cdx.json' })
        expect(generatedArtifactDownloadRef({ uuid: ART, version: '1', displayIdentifier: '' }))
            .toEqual({ uuid: ART, version: 1, fileName: ART })
        expect(generatedArtifactDownloadRef({ uuid: ART, version: '1.0', displayIdentifier: 'x' })).toBeNull()
        expect(generatedArtifactDownloadRef({ uuid: 'nope', version: '1', displayIdentifier: 'x' })).toBeNull()
    })

    it('names a TEA publication aggregate and its profile', () => {
        const tag = (key: string, value: string) => ({ key, value })
        expect(generatedArtifactOrigin({ tags: [tag('teaAggregate', 'true'), tag('teaProfileName', 'default'),
            tag('teaPublication', 'p-1')] })).toEqual({ title: 'TEA publication', details: [{ label: 'Profile', value: 'default' }] })
        expect(generatedArtifactOrigin({ tags: [tag('teaAggregate', 'true')] })).toEqual({ title: 'TEA publication', details: [] })
    })

    it('names a regulatory submission part from the composer tags, the manifest named as such', () => {
        const tag = (key: string, value: string) => ({ key, value })
        expect(generatedArtifactOrigin({ tags: [tag('submissionKind', 'FDA_PREMARKET'), tag('submissionPart', 'NARRATIVE'),
            tag('submissionVersion', '2')] })).toEqual({ title: 'FDA premarket submission (v2)', details: [{ label: 'Part', value: 'Cover summary' }] })
        expect(generatedArtifactOrigin({ tags: [tag('submissionKind', 'FDA_PREMARKET'), tag('submissionManifest', 'true'),
            tag('submissionVersion', '1')] })).toEqual({ title: 'FDA premarket submission (v1)', details: [{ label: 'Part', value: 'Manifest' }] })
        expect(generatedArtifactOrigin({ tags: [tag('submissionKind', 'OTHER_KIND'), tag('submissionPart', 'NEW_PART')] }))
            .toEqual({ title: 'Other kind submission', details: [{ label: 'Part', value: 'New part' }] })
    })

    it('answers null for an artifact neither a TEA publication nor a submission wrote', () => {
        expect(generatedArtifactOrigin({ tags: [{ key: 'teaAggregate', value: 'false' }] })).toBeNull()
        expect(generatedArtifactOrigin({})).toBeNull()
    })
})

// FDAW-24 row 13 (3.9): which package versions hold an artifact, and the origin that names them with a back link.
describe('the package back links (FDAW-24 row 13)', () => {
    const SBOM = 'aaaaaaaa-0000-4000-8000-00000000000a'
    const NARR = 'bbbbbbbb-0000-4000-8000-00000000000b'
    const SUBS = [
        { uuid: 's1', kind: 'FDA_PREMARKET', versions: [
            { version: 2, parts: [{ part: 'AGGREGATE_SBOM', artifact: SBOM }, { part: 'NARRATIVE', artifact: NARR }] },
            { version: 1, parts: [{ part: 'AGGREGATE_SBOM', artifact: SBOM }, { part: 'VEX', artifact: null }] },
            { version: null, parts: [{ part: 'AGGREGATE_SBOM', artifact: SBOM }] },
        ] },
    ]

    it('packagePartsByArtifact maps each artifact to its kind, version and part; no artifact and no version are skipped', () => {
        const map = packagePartsByArtifact(SUBS)
        expect([...map.keys()].sort()).toEqual([SBOM, NARR].sort())
        expect(map.get(SBOM)).toEqual([{ kind: 'FDA_PREMARKET', version: 2, part: 'AGGREGATE_SBOM' },
            { kind: 'FDA_PREMARKET', version: 1, part: 'AGGREGATE_SBOM' }])
        expect(map.get(NARR)).toEqual([{ kind: 'FDA_PREMARKET', version: 2, part: 'NARRATIVE' }])
        expect(packagePartsByArtifact(null).size).toBe(0)
    })

    it('an artifact in one version and in two: the title names the versions ascending, the link the highest', () => {
        const map = packagePartsByArtifact(SUBS)
        const tag = (key: string, value: string) => ({ key, value })
        expect(generatedArtifactOrigin({ uuid: NARR, tags: [tag('submissionKind', 'FDA_PREMARKET'), tag('submissionPart', 'NARRATIVE')] },
            map, 'r1')).toEqual({ title: 'Cover summary - FDA premarket package v2', details: [{ label: 'Part', value: 'Cover summary' }],
            link: packagePageRoute('r1', 'FDA_PREMARKET', 2) })
        // the referenced release SBOM carries no submission tags
        expect(generatedArtifactOrigin({ uuid: SBOM, tags: [] }, map, 'r1')).toEqual({ title: 'Aggregate SBOM - FDA premarket package v1, v2',
            details: [], link: packagePageRoute('r1', 'FDA_PREMARKET', 2) })
    })

    it('without a map entry the answer is the tags\' one, with no link', () => {
        const tag = (key: string, value: string) => ({ key, value })
        const ad = { uuid: 'cccccccc-0000-4000-8000-00000000000c', tags: [tag('submissionKind', 'FDA_PREMARKET'), tag('submissionPart', 'NARRATIVE'),
            tag('submissionVersion', '2')] }
        expect(generatedArtifactOrigin(ad, packagePartsByArtifact(SUBS), 'r1')).toEqual(generatedArtifactOrigin(ad))
        expect(generatedArtifactOrigin(ad, new Map(), 'r1')).toEqual({ title: 'FDA premarket submission (v2)',
            details: [{ label: 'Part', value: 'Cover summary' }] })
    })
})
