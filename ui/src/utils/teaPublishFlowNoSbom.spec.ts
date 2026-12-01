import { describe, it, expect, vi } from 'vitest'
vi.mock('./fetchClient', () => ({ fetchWithAuth: vi.fn(), fetchArrayBufferWithAuth: vi.fn() }))
import { runTeaPublishFlow } from './teaPublishFlow'
import { teaPublishConfirm, teaPublishSummary, teaPublishVariables, type TeaReleaseWithoutSbom } from './teaPublication'

// FDAW-193 (FDAW-190 part B, merge of rearm main): main's no-SBOM publish (TPF-257) runs inside the
// FDAW-39 publish flow. The page reads the list and builds the variables; the flow names the list in the
// publish confirmation, next to the cascade part, and sends those variables only after the confirmation.
// A share sends its own variables whatever it is given.

const COMPONENT = { release: 'r1', kind: 'COMPONENT_RELEASE', canPublish: true, effectiveVisibility: 'PRIVATE',
    profileSource: 'ORGANIZATION', cascades: false, cascadeChildren: 0, profileRevision: 3, publication: null,
    profiles: ['default'], publishing: 'ENABLED' }
const NAMES = { component: 'Pump', version: '1.2.0', perspectives: {} }
const SHARE = { kind: 'FDA_PREMARKET', latestVersion: 2, state: 'FINAL', profileName: 'default' }
const OWN: TeaReleaseWithoutSbom = { release: 'r1', componentName: 'Pump', version: '1.2.0', profiles: ['default'] }
const RESULT = { outcome: 'PUBLISHED', collection: { version: 1 }, publication: { aggregateArtifacts: [] }, artifacts: [] }
const NO_SBOM_DOC = { doc: 'PublishReleaseOnTeaNoSbom' }

function deps (answer: any) {
    const log: any[] = []
    const d = {
        client: {
            query: vi.fn(async () => { throw new Error('no read expected') }),
            mutate: vi.fn(async (o: any) => { log.push(['mutate', o]); return { data: { publishReleaseOnTea: RESULT } } }),
        },
        fire: vi.fn(async (o: any) => { log.push(['fire', o]); return o.title === 'TEA' ? {} : answer }),
        progress: vi.fn(),
        withProgress: async (_act: any, _view: any, run: () => Promise<void>) => { await run() },
        isOrgAdmin: true,
        org: 'o1',
        installationType: 'OSS',
        componentOf: () => null,
    }
    return { d, log }
}

describe('runTeaPublishFlow with the releases without an SBOM (FDAW-193)', () => {
    it('names the list in the publish confirmation and sends the page variables after it is confirmed', async () => {
        const { d, log } = deps({ isConfirmed: true })
        const variables = teaPublishVariables('r1', [OWN])
        await runTeaPublishFlow(d, { view: COMPONENT, names: NAMES, mutation: NO_SBOM_DOC, field: 'publishReleaseOnTea',
            withoutSbom: [OWN], variables })
        expect(log[0]).toEqual(['fire', teaPublishConfirm(COMPONENT, NAMES, null, [OWN])])
        expect(log[0][1].confirmButtonText).toBe('Publish without SBOM')
        expect(log[1]).toEqual(['mutate', { mutation: NO_SBOM_DOC, variables: { release: 'r1', noSbom: 'PUBLISH_WITHOUT_AGGREGATE' },
            fetchPolicy: 'no-cache' }])
    })

    it('sends nothing when the confirmation is cancelled', async () => {
        const { d } = deps({ isConfirmed: false, isDismissed: true })
        await runTeaPublishFlow(d, { view: COMPONENT, names: NAMES, mutation: NO_SBOM_DOC, field: 'publishReleaseOnTea',
            withoutSbom: [OWN], variables: teaPublishVariables('r1', [OWN]) })
        expect(d.client.mutate).not.toHaveBeenCalled()
    })

    it('without a list or variables it is the flow of the FDA branch: the plain dialog and the release alone', async () => {
        const { d, log } = deps({ isConfirmed: true })
        await runTeaPublishFlow(d, { view: COMPONENT, names: NAMES, mutation: 'plain', field: 'publishReleaseOnTea' })
        expect(log[0]).toEqual(['fire', teaPublishConfirm(COMPONENT, NAMES)])
        expect(log[1][1].variables).toEqual({ release: 'r1' })
    })

    it('a share keeps its own variables and dialog whatever list or variables it is given', async () => {
        const { d, log } = deps({ isConfirmed: true })
        await runTeaPublishFlow(d, { view: COMPONENT, names: NAMES, mutation: 'plain', field: 'publishReleaseOnTea',
            share: SHARE, withoutSbom: [OWN], variables: { release: 'r1', noSbom: 'PUBLISH_WITHOUT_AGGREGATE' } })
        expect(log[0][1].confirmButtonText).not.toContain('without SBOM')
        expect(log[1][1].variables).toEqual({ release: 'r1', comment: expect.any(String) })
    })
})

describe('teaPublishConfirm takes the cascade part and the list together (FDAW-193)', () => {
    it('the list form (TPF-257) and the partial form with the list give the same dialog when no partial is read', () => {
        expect(teaPublishConfirm(COMPONENT, NAMES, [OWN])).toEqual(teaPublishConfirm(COMPONENT, NAMES, null, [OWN]))
        expect(teaPublishConfirm(COMPONENT, NAMES, null)).toEqual(teaPublishConfirm(COMPONENT, NAMES, []))
    })

    it('a cascading product names its component releases first, then the releases without an SBOM', () => {
        const product = { ...COMPONENT, kind: 'PRODUCT_RELEASE', cascades: true, cascadeChildren: 2 }
        const c = teaPublishConfirm(product, NAMES, null, [OWN])
        const cascade = c.text.indexOf('Its 2 component releases are published with it')
        const noSbom = c.text.indexOf('This release has no SBOM for the SBOM profile default')
        expect(cascade).toBeGreaterThan(0)
        expect(noSbom).toBeGreaterThan(cascade)
        expect(c.icon).toBe('warning')
    })
})

describe('the share summary (worded) says what was published with no aggregated SBOM (FDAW-193)', () => {
    const child = { release: 'c1', componentName: 'Lib', version: '0.1', outcome: 'PUBLISHED', withoutAggregate: ['default'] }

    it('a published result names the release and each child without an aggregate, as the plain summary does', () => {
        const result = { ...RESULT, withoutAggregate: ['default'], children: [child] }
        const worded = teaPublishSummary(result, { worded: true })
        expect(worded).toContain('no aggregated SBOM for: default')
        expect(worded).toContain('Lib 0.1: published with no aggregated SBOM (default)')
        expect(teaPublishSummary(result)).toContain('Lib 0.1: published with no aggregated SBOM (default)')
    })

    it('an unchanged result that lists its children keeps the share lead and adds the no-aggregate parts', () => {
        const worded = teaPublishSummary({ outcome: 'UNCHANGED', collection: { version: 4 }, withoutAggregate: ['top'],
            children: [child] }, { worded: true })
        expect(worded.startsWith('This release is unchanged since collection version 4; no aggregated SBOM for: top; ')).toBe(true)
        expect(worded).toContain('Lib 0.1: published with no aggregated SBOM (default)')
    })

    it('a result without the field reads as on the FDA branch', () => {
        expect(teaPublishSummary({ outcome: 'UNCHANGED', collection: { version: 4 }, children: [{ ...child, withoutAggregate: undefined }] },
            { worded: true })).toBe('This release is unchanged since collection version 4; 1 component releases published, 0 skipped, 0 refused')
    })
})
