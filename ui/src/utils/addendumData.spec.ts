import { describe, it, expect, vi } from 'vitest'
import { resolveNarrative, toAddendumComponent, isLiveAttestation, collectAddendumData,
    ADDENDUM_PAGE_QUERY, ADDENDUM_PAGE_QUERY_CORE, ADDENDUM_RELEASE_QUERY, ADDENDUM_ORG_QUERY,
    ADDENDUM_MAX_COMPONENTS } from './addendumData'
import { BULK_WALK_LIMIT } from './useBulkAttest'
import { RELEASE_DISPLAYED_VERSION_QUERY } from './displayedVersion'
// The shipment cases below assert on the RENDERED statement: the failure they guard is the
// dates and the provenance line disagreeing, which only the document shows.
import { buildDeviceSupportStatementDefinition } from './deviceSupportStatement'

describe('resolveNarrative', () => {
    // The seam every document reads through. Reading either stored field directly is the
    // rework it exists to prevent -- both failure modes produce a plausible document.
    it('prefers the per-release override', () => {
        expect(resolveNarrative({ fdaAssessmentNarrative: 'device' }, { fdaAssessmentNarrative: 'org' }))
            .toEqual({ narrative: 'device', perRelease: true })
    })

    it('falls back to the org default', () => {
        expect(resolveNarrative({ fdaAssessmentNarrative: null }, { fdaAssessmentNarrative: 'org' }))
            .toEqual({ narrative: 'org', perRelease: false })
    })

    it('treats a blank override as absent, so it cannot shadow a real default', () => {
        expect(resolveNarrative({ fdaAssessmentNarrative: '   ' }, { fdaAssessmentNarrative: 'org' }))
            .toEqual({ narrative: 'org', perRelease: false })
    })

    it('returns null when neither level has one, so callers can refuse to render', () => {
        expect(resolveNarrative({}, {})).toEqual({ narrative: null, perRelease: false })
        expect(resolveNarrative(null, null)).toEqual({ narrative: null, perRelease: false })
    })

    it('reports the SCOPE, which the document states beside the text', () => {
        expect(resolveNarrative({ fdaAssessmentNarrative: 'x' }, null).perRelease).toBe(true)
        expect(resolveNarrative(null, { fdaAssessmentNarrative: 'x' }).perRelease).toBe(false)
    })
})

describe('toAddendumComponent', () => {
    it('flattens a page row without rendering anything', () => {
        expect(toAddendumComponent({
            sbomComponentUuid: 'sc-1',
            component: {
                name: 'log4j-core', group: 'org.apache', version: '2.14.1',
                canonicalPurl: 'pkg:maven/org.apache/log4j-core@2.14.1',
                attestationState: 'ATTESTED', attestedLevelOfSupport: 'ACTIVELY_MAINTAINED',
                attestedLevelOfSupportText: 'actively maintained',
                endOfSupportDate: '2030-01-01', justification: null, assessedAt: '2026-09-01T00:00:00Z'
            }
        })).toEqual({
            sbomComponentUuid: 'sc-1', name: 'log4j-core', group: 'org.apache', version: '2.14.1',
            purl: 'pkg:maven/org.apache/log4j-core@2.14.1', attestationState: 'ATTESTED',
            levelOfSupport: 'actively maintained', levelOfSupportEnum: 'ACTIVELY_MAINTAINED',
            endOfSupportDate: '2030-01-01',
            justification: null, assessedAt: '2026-09-01T00:00:00Z',
            source: null, bulk: false, ruleName: null, ruleVersion: null, endOfSupportUnknownCode: null, endOfSupportUnknownBulk: false,
            assertedByName: null, justifiedByName: null
        })
    })

    it('normalises blank strings to null so a renderer can tell absent from empty', () => {
        const c = toAddendumComponent({ component: { name: '  ', justification: '' } })
        expect(c.name).toBeNull()
        expect(c.justification).toBeNull()
    })

    it('derives justifiedByName from the uuids, not the names (FDAW-14 3.7)', () => {
        const row = (assertedBy: string | null, u: any) => toAddendumComponent({ component: {
            assessmentSource: 'MANUAL', supportBulkAct: 'act-1', assertedBy, assertedByName: 'Sam', endOfSupportUnknown: u } })
        const sameName = row('user-a', { code: 'OTHER', bulkAct: null, assertedBy: 'user-b', assertedByName: 'Sam' })
        expect(sameName.justifiedByName).toBe('Sam')
        expect(sameName.assertedByName).toBe('Sam')
        expect(sameName.source).toBe('MANUAL')
        expect(sameName.bulk).toBe(true)
        expect(sameName.endOfSupportUnknownCode).toBe('OTHER')
        expect(sameName.endOfSupportUnknownBulk).toBe(false)
        expect(row('user-a', { code: 'OTHER', assertedBy: 'user-a', assertedByName: 'Sam' }).justifiedByName).toBeNull()
        expect(row('user-a', { code: 'OTHER', assertedBy: null }).justifiedByName).toBeNull()
        expect(row('user-a', { code: 'OTHER', assertedBy: 'user-b', assertedByName: null }).justifiedByName).toBe('')
        expect(row('user-a', null).justifiedByName).toBeNull()
    })

    it('survives a row with no component object at all', () => {
        expect(toAddendumComponent({}).name).toBeNull()
        expect(toAddendumComponent(null).purl).toBeNull()
    })
})

describe('isLiveAttestation', () => {
    // WITHDRAWN keeps its history but is not injected into exports, so counting it as
    // assessed would make the addendum disagree with the BOM it accompanies.
    it('counts ATTESTED only', () => {
        expect(isLiveAttestation({ attestationState: 'ATTESTED' } as any)).toBe(true)
        expect(isLiveAttestation({ attestationState: 'WITHDRAWN' } as any)).toBe(false)
        expect(isLiveAttestation({ attestationState: null } as any)).toBe(false)
    })
})

// ---- the walk ----

function componentRow (i: number, state = 'ATTESTED') {
    return { sbomComponentUuid: `sc-${i}`, component: {
        name: `c${i}`, version: '1.0.0', canonicalPurl: `pkg:generic/c${i}@1.0.0`,
        attestationState: state, attestedLevelOfSupport: 'ACTIVELY_MAINTAINED',
        attestedLevelOfSupportText: 'actively maintained',
        endOfSupportDate: '2030-01-01', justification: null, assessedAt: '2026-09-01T00:00:00Z'
    } }
}

/**
 * A client that answers each document. `pages` is consumed in order for the paged walk.
 */
function fakeClient (opts: {
    pages?: any[], release?: any, org?: any, coverage?: any, throwOn?: string, pageDrift?: boolean
}) {
    const pages = [...(opts.pages || [])]
    return {
        query: vi.fn(async ({ query, variables }: any) => {
            if (opts.throwOn && query === (({ page: ADDENDUM_PAGE_QUERY, release: ADDENDUM_RELEASE_QUERY,
                org: ADDENDUM_ORG_QUERY } as any)[opts.throwOn])) {
                throw new Error('boom')
            }
            if (query === ADDENDUM_RELEASE_QUERY) return { data: { release: 'release' in opts ? opts.release : { uuid: 'r1' } } }
            if (query === ADDENDUM_ORG_QUERY) {
                const o = 'org' in opts ? opts.org : { uuid: 'o1' }
                return { data: { organizations: o ? [o] : [] } }
            }
            if (opts.pageDrift && query === ADDENDUM_PAGE_QUERY) {
                throw new Error("Validation error (FieldUndefined@[supportRule]) : Field 'supportRule' in type"
                    + " 'SbomComponent' is undefined")
            }
            if (query === ADDENDUM_PAGE_QUERY || query === ADDENDUM_PAGE_QUERY_CORE) {
                const page = pages.shift()
                if (page === undefined) throw new Error('walked past the end of the fixture')
                return { data: { getReleaseSbomComponentsPage: page } }
            }
            // the coverage document, reached through loadReleaseSupportCoverage
            return { data: { sbomComponentSupportCoverage: opts.coverage ?? { total: 0, attested: 0, supportExportState: 'FULL' } } }
        })
    }
}

// D7: the device window is declared on the PRODUCT COMPONENT. The release's own eos/eol are
// deliberately set to DIFFERENT dates here so that any code reading them instead would produce
// visibly wrong output rather than an accidentally-passing test.
const okRelease = { uuid: 'r1', version: '1.4.5', eos: '2030-06-30', eol: '2033-01-01',
    fdaAssessmentNarrative: null,
    componentDetails: { uuid: 'c1', name: 'Pump', type: 'PRODUCT',
        medicalProfile: { deviceSupportWindow: { eos: '2031-01-31', eol: '2034-12-31' } } } }
const okOrg = { uuid: 'o1', name: 'Acme', settings: { fdaAssessmentNarrative: 'org words' } }

describe('collectAddendumData', () => {
    it('collects one page and reports the facts unrendered', async () => {
        const client = fakeClient({
            release: okRelease, org: okOrg, coverage: { total: 2, attested: 2 },
            pages: [{ items: [componentRow(1), componentRow(2)], totalCount: 2, endCursor: null, hasMore: false }]
        })
        const res = await collectAddendumData(client as any, 'r1', 'o1')
        expect(res.ok).toBe(true)
        if (!res.ok) return
        expect(res.data.components).toHaveLength(2)
        // The PRODUCT COMPONENT's window, not the release's eos/eol (D7). The fixture gives
        // the release different dates on purpose: if this ever reads them again, these two
        // assertions fail with the release's values rather than passing by coincidence.
        expect(res.data.deviceEos).toBe('2031-01-31')
        expect(res.data.deviceEol).toBe('2034-12-31')
        expect(res.data.narrative).toBe('org words')
        expect(res.data.narrativeIsPerRelease).toBe(false)
        // Fetched by the query and previously discarded. The Device Support Statement is one
        // document per PRODUCT release and must refuse on a component release.
        expect(res.data.componentType).toBe('PRODUCT')
        expect(res.data.unassessedComponents).toBe(0)
    })

    it('follows the cursor across pages', async () => {
        const client = fakeClient({
            release: okRelease, org: okOrg, coverage: { total: 3, attested: 3 },
            pages: [
                { items: [componentRow(1), componentRow(2)], totalCount: 3, endCursor: 'sc-2', hasMore: true },
                { items: [componentRow(3)], totalCount: 3, endCursor: null, hasMore: false }
            ]
        })
        const res = await collectAddendumData(client as any, 'r1', 'o1')
        expect(res.ok).toBe(true)
        if (!res.ok) return
        expect(res.data.components.map(c => c.sbomComponentUuid)).toEqual(['sc-1', 'sc-2', 'sc-3'])
    })

    it('maps the rule that wrote the level, and null without one (FDAW-21 3.4)', () => {
        const ruled = toAddendumComponent({ sbomComponentUuid: 's', component: { assessmentSource: 'RULE',
            supportRule: { name: 'npm maintained', version: 2 } } })
        expect([ruled.ruleName, ruled.ruleVersion]).toEqual(['npm maintained', 2])
        const plain = toAddendumComponent({ sbomComponentUuid: 's', component: { assessmentSource: 'MANUAL' } })
        expect([plain.ruleName, plain.ruleVersion]).toEqual([null, null])
    })

    it('answers from the core page document on a backend without supportRule, and stays there', async () => {
        const client = fakeClient({
            release: okRelease, org: okOrg, coverage: { total: 3, attested: 3 }, pageDrift: true,
            pages: [
                { items: [componentRow(1), componentRow(2)], totalCount: 3, endCursor: 'sc-2', hasMore: true },
                { items: [componentRow(3)], totalCount: 3, endCursor: null, hasMore: false }
            ]
        })
        const res = await collectAddendumData(client as any, 'r1', 'o1')
        expect(res.ok).toBe(true)
        const asked = client.query.mock.calls.map((c: any) => c[0].query)
            .filter((q: any) => q === ADDENDUM_PAGE_QUERY || q === ADDENDUM_PAGE_QUERY_CORE)
        expect(asked).toEqual([ADDENDUM_PAGE_QUERY, ADDENDUM_PAGE_QUERY_CORE, ADDENDUM_PAGE_QUERY_CORE])
    })

    it('walks with the same page size the bulk sweep uses', async () => {
        const client = fakeClient({
            release: okRelease, org: okOrg, coverage: { total: 1, attested: 1 },
            pages: [{ items: [componentRow(1)], totalCount: 1, endCursor: null, hasMore: false }]
        })
        await collectAddendumData(client as any, 'r1', 'o1')
        const pageCall = client.query.mock.calls.find((c: any) => c[0].query === ADDENDUM_PAGE_QUERY)
        expect(pageCall[0].variables.limit).toBe(BULK_WALK_LIMIT)
    })

    // A truncated addendum is the dangerous output: a document that looks complete and
    // under-reports how many components are unassessed.
    it('REFUSES above the sweep ceiling rather than truncating', async () => {
        const client = fakeClient({
            release: okRelease, org: okOrg, coverage: { total: ADDENDUM_MAX_COMPONENTS + 1, attested: 0 },
            pages: [{ items: [componentRow(1)], totalCount: ADDENDUM_MAX_COMPONENTS + 1, endCursor: 'sc-1', hasMore: true }]
        })
        const res = await collectAddendumData(client as any, 'r1', 'o1')
        expect(res.ok).toBe(false)
        if (res.ok) return
        expect(res.error).toContain(String(ADDENDUM_MAX_COMPONENTS))
    })

    it('REFUSES on an empty page that claims more, rather than looping forever', async () => {
        const client = fakeClient({
            release: okRelease, org: okOrg, coverage: { total: 5, attested: 0 },
            pages: [{ items: [], totalCount: 5, endCursor: 'x', hasMore: true }]
        })
        const res = await collectAddendumData(client as any, 'r1', 'o1')
        expect(res.ok).toBe(false)
    })

    // The counts are what a reviewer actually reads. A document stating a number its own
    // rows contradict is worse than no document.
    it('REFUSES when the gauge total and the collected rows disagree', async () => {
        const client = fakeClient({
            release: okRelease, org: okOrg, coverage: { total: 9, attested: 1 },
            pages: [{ items: [componentRow(1)], totalCount: 9, endCursor: null, hasMore: false }]
        })
        const res = await collectAddendumData(client as any, 'r1', 'o1')
        expect(res.ok).toBe(false)
        if (res.ok) return
        expect(res.error).toContain('1 rows collected, 9 reported')
    })

    // A schema-drift error means the server could not serve the support selection. There is
    // deliberately NO narrower fallback: a degraded document would be missing exactly the
    // columns the addendum exists to carry, and would look like an unassessed release.
    it('REFUSES when a query throws, returning no data at all', async () => {
        const client = fakeClient({ release: okRelease, org: okOrg, coverage: { total: 1, attested: 1 },
            throwOn: 'page',
            pages: [{ items: [componentRow(1)], totalCount: 1, endCursor: null, hasMore: false }] })
        const res = await collectAddendumData(client as any, 'r1', 'o1')
        expect(res.ok).toBe(false)
        expect((res as any).data).toBeUndefined()
    })

    it('REFUSES when the release cannot be loaded', async () => {
        const client = fakeClient({ release: null, org: okOrg, coverage: { total: 0, attested: 0 }, pages: [] })
        const res = await collectAddendumData(client as any, 'r1', 'o1')
        expect(res.ok).toBe(false)
    })

    it('prefers a per-release narrative and says so', async () => {
        const client = fakeClient({
            release: { ...okRelease, fdaAssessmentNarrative: 'device words' },
            org: okOrg, coverage: { total: 0, attested: 0 },
            pages: [{ items: [], totalCount: 0, endCursor: null, hasMore: false }]
        })
        const res = await collectAddendumData(client as any, 'r1', 'o1')
        expect(res.ok).toBe(true)
        if (!res.ok) return
        expect(res.data.narrative).toBe('device words')
        expect(res.data.narrativeIsPerRelease).toBe(true)
    })

    it('reports unassessed as total minus attested, from the gauge', async () => {
        const client = fakeClient({
            release: okRelease, org: okOrg, coverage: { total: 2, attested: 1 },
            pages: [{ items: [componentRow(1), componentRow(2, 'WITHDRAWN')], totalCount: 2, endCursor: null, hasMore: false }]
        })
        const res = await collectAddendumData(client as any, 'r1', 'o1')
        expect(res.ok).toBe(true)
        if (!res.ok) return
        expect(res.data.unassessedComponents).toBe(1)
    })

    // PDF-READY: the next PR consumes this unchanged, so nothing here may be CSV-shaped.
    it('returns raw facts, never rendered text', async () => {
        const client = fakeClient({
            release: { ...okRelease,
                componentDetails: { ...okRelease.componentDetails, medicalProfile: null } }, org: okOrg,
            coverage: { total: 0, attested: 0 },
            pages: [{ items: [], totalCount: 0, endCursor: null, hasMore: false }]
        })
        const res = await collectAddendumData(client as any, 'r1', 'o1')
        expect(res.ok).toBe(true)
        if (!res.ok) return
        expect(res.data.deviceEos).toBeNull()
        expect(res.data.deviceEol).toBeNull()
        // No renderer-specific vocabulary may leak into the collected data: 'not declared'
        // and 'not assessed' are things the CSV SAYS, and a PDF may well word them
        // differently. If they appear here, the second document inherits a spreadsheet's
        // phrasing or re-derives them and the two drift.
        const serialised = JSON.stringify(res.data)
        expect(serialised).not.toContain('not declared')
        expect(serialised).not.toContain('not assessed')
        expect(serialised).not.toContain('\r\n')
    })

    // LAYER 1 HIGH, proved with a throwaway spec before it was fixed: a cursor that does not
    // advance was walked 200 times, and because the duplicated row count happened to equal
    // the gauge total, the reconciliation PASSED -- ok:true, a regulatory document listing
    // one component 200 times. With a non-matching total the same input never terminated at
    // all: frozen tab, spinner stuck, finally never reached.
    it('REFUSES a cursor that does not advance, rather than looping', async () => {
        // DISTINCT rows each time, so the dedupe and empty-page guards do not fire first and
        // this actually exercises the cursor check.
        let n = 0
        const client = fakeClient({
            release: okRelease, org: okOrg, coverage: { total: 200, attested: 200 },
            pages: Array.from({ length: 50 }, () => ({
                get items () { return [componentRow(++n)] },
                totalCount: 200, endCursor: 'same', hasMore: true
            }))
        })
        const res = await collectAddendumData(client as any, 'r1', 'o1')
        expect(res.ok).toBe(false)
        if (res.ok) return
        expect(res.error).toContain('same page cursor twice')
    })

    // The identical-rows form of the same failure, which the dedupe catches one guard
    // earlier. Asserted separately because BOTH inputs must refuse -- before the fix this
    // one produced ok:true with the same component listed 200 times, because the duplicated
    // row count happened to equal the gauge total.
    it('REFUSES a stuck cursor that repeats the same row', async () => {
        const client = fakeClient({
            release: okRelease, org: okOrg, coverage: { total: 200, attested: 200 },
            pages: Array.from({ length: 50 }, () => ({
                items: [componentRow(1)], totalCount: 200, endCursor: 'same', hasMore: true
            }))
        })
        const res = await collectAddendumData(client as any, 'r1', 'o1')
        expect(res.ok).toBe(false)
    })

    it('dedupes a component repeated across pages rather than inflating the count', async () => {
        const client = fakeClient({
            release: okRelease, org: okOrg, coverage: { total: 2, attested: 2 },
            pages: [
                { items: [componentRow(1), componentRow(2)], totalCount: 2, endCursor: 'a', hasMore: true },
                { items: [componentRow(1)], totalCount: 2, endCursor: null, hasMore: false }
            ]
        })
        const res = await collectAddendumData(client as any, 'r1', 'o1')
        expect(res.ok).toBe(true)
        if (!res.ok) return
        expect(res.data.components).toHaveLength(2)
    })

    // The ceiling now bounds rows actually held, not just the server's self-reported total.
    it('REFUSES when the rows collected exceed the ceiling regardless of totalCount', async () => {
        const many = Array.from({ length: 600 }, (_, i) => componentRow(i))
        const client = fakeClient({
            release: okRelease, org: okOrg, coverage: { total: 1, attested: 1 },
            pages: Array.from({ length: 12 }, (_, p) => ({
                items: many.map((r, i) => componentRow(p * 600 + i)),
                totalCount: 1, endCursor: `cur-${p}`, hasMore: true
            }))
        })
        const res = await collectAddendumData(client as any, 'r1', 'o1')
        expect(res.ok).toBe(false)
        if (res.ok) return
        expect(res.error).toContain(String(ADDENDUM_MAX_COMPONENTS))
    })

    // isLiveAttestation reads attestationState; the gauge additionally requires a MANUAL
    // source. They agree today, and this makes the day they stop agreeing loud.
    it('REFUSES when the attested count disagrees with the live rows', async () => {
        const client = fakeClient({
            release: okRelease, org: okOrg, coverage: { total: 2, attested: 2 },
            pages: [{ items: [componentRow(1), componentRow(2, 'WITHDRAWN')], totalCount: 2,
                endCursor: null, hasMore: false }]
        })
        const res = await collectAddendumData(client as any, 'r1', 'o1')
        expect(res.ok).toBe(false)
        if (res.ok) return
        expect(res.error).toContain('attestation counts do not agree')
    })

    // The org carries three of the four labeling statements; tolerating a null organization
    // would emit a document silently missing what it exists to carry.
    // REGRESSION: this used organization(orgUuid:), which is declared in the schema but has
    // NO RESOLVER and always returns null. Nothing static caught it -- the field exists, so
    // validate-graphql and the drift spec both passed. Only the live probe did, by refusing.
    it('reads the org from the organizations LIST, which has a resolver', async () => {
        const client = fakeClient({
            release: okRelease, org: okOrg, coverage: { total: 0, attested: 0 },
            pages: [{ items: [], totalCount: 0, endCursor: null, hasMore: false }]
        })
        const res = await collectAddendumData(client as any, 'r1', 'o1')
        expect(res.ok).toBe(true)
        if (!res.ok) return
        expect(res.data.orgName).toBe('Acme')
    })

    it('picks the right org out of a multi-org list', async () => {
        const client = {
            query: async ({ query }: any) => {
                if (query === ADDENDUM_RELEASE_QUERY) return { data: { release: okRelease } }
                if (query === ADDENDUM_ORG_QUERY) return { data: { organizations: [
                    { uuid: 'other', name: 'Wrong Org', settings: { fdaAssessmentNarrative: 'wrong' } },
                    okOrg
                ] } }
                if (query === ADDENDUM_PAGE_QUERY) return { data: { getReleaseSbomComponentsPage: { items: [], totalCount: 0, endCursor: null, hasMore: false } } }
                return { data: { sbomComponentSupportCoverage: { total: 0, attested: 0, supportExportState: 'FULL' } } }
            }
        }
        const res = await collectAddendumData(client as any, 'r1', 'o1')
        expect(res.ok).toBe(true)
        if (!res.ok) return
        expect(res.data.orgName).toBe('Acme')
        expect(res.data.narrative).toBe('org words')
    })

    it('REFUSES when the organization cannot be loaded', async () => {
        const client = fakeClient({ release: okRelease, org: null,
            coverage: { total: 0, attested: 0 },
            pages: [{ items: [], totalCount: 0, endCursor: null, hasMore: false }] })
        const res = await collectAddendumData(client as any, 'r1', 'o1')
        expect(res.ok).toBe(false)
    })

    // A null SETTINGS is different from a null org: nobody has authored the prose yet.
    it('accepts an organization with no settings authored', async () => {
        const client = fakeClient({ release: okRelease, org: { uuid: 'o1', name: 'Acme' },
            coverage: { total: 0, attested: 0 },
            pages: [{ items: [], totalCount: 0, endCursor: null, hasMore: false }] })
        const res = await collectAddendumData(client as any, 'r1', 'o1')
        expect(res.ok).toBe(true)
        if (!res.ok) return
        expect(res.data.narrative).toBeNull()
        expect(res.data.patchesMayCeaseStatement).toBeNull()
    })

    // loadReleaseSupportCoverage throws rather than returning null, so this is the path a
    // real coverage failure takes.
    it('REFUSES when the coverage query throws', async () => {
        const client = {
            query: async ({ query }: any) => {
                if (query === ADDENDUM_RELEASE_QUERY) return { data: { release: okRelease } }
                if (query === ADDENDUM_ORG_QUERY) return { data: { organization: okOrg } }
                if (query === ADDENDUM_PAGE_QUERY) {
                    return { data: { getReleaseSbomComponentsPage: { items: [], totalCount: 0, endCursor: null, hasMore: false } } }
                }
                return { data: { sbomComponentSupportCoverage: null } }
            }
        }
        const res = await collectAddendumData(client as any, 'r1', 'o1')
        expect(res.ok).toBe(false)
    })

    // PDF-readiness: the FDA text cannot be mapped back to the enum (the schema says so
    // explicitly), so a renderer wanting to group or style by level needs the token.
    it('carries the level as an enum token alongside the FDA phrase', async () => {
        const client = fakeClient({
            release: okRelease, org: okOrg, coverage: { total: 1, attested: 1 },
            pages: [{ items: [componentRow(1)], totalCount: 1, endCursor: null, hasMore: false }]
        })
        const res = await collectAddendumData(client as any, 'r1', 'o1')
        expect(res.ok).toBe(true)
        if (!res.ok) return
        expect(res.data.components[0].levelOfSupportEnum).toBe('ACTIVELY_MAINTAINED')
        expect(res.data.components[0].levelOfSupport).toBe('actively maintained')
    })
})


/**
 * A statement generated from a SHIPMENT (plan 7h).
 *
 * The assertions land on the RENDERED document, not on the collected facts, because the
 * failure this guards is the two disagreeing: a provenance line naming a batch over the
 * dates that batch overrode. Collected data alone cannot show that.
 */
describe('collectAddendumData: the displayed version (FDAW-74 row 20 f)', () => {
    const page = { items: [componentRow(1)], totalCount: 1, endCursor: null, hasMore: false }
    /** The spec's fakeClient, extended to answer (or reject) the displayed version's own document. */
    function withDisplayed (answer: () => Promise<any>) {
        const base = fakeClient({ release: okRelease, org: okOrg, coverage: { total: 1, attested: 1 }, pages: [page] })
        const inner = base.query
        return { query: vi.fn(async (opts: any) => opts.query === RELEASE_DISPLAYED_VERSION_QUERY ? answer() : inner(opts)) }
    }
    function driftError (): any {
        const err: any = new Error('Validation error (FieldUndefined@[release/displayedVersion]) : Field \'displayedVersion\' in type \'Release\' is undefined')
        err.errors = [{ message: err.message, extensions: { classification: 'ValidationError' } }]
        return err
    }

    it('carries the value its own document answers', async () => {
        const client = withDisplayed(async () => ({ data: { release: { uuid: 'r1', displayedVersion: 'GV-2.4.1 (Build 118)' } } }))
        const res = await collectAddendumData(client as any, 'r1', 'o1')
        expect(res.ok).toBe(true)
        if (res.ok) expect(res.data.displayedVersion).toBe('GV-2.4.1 (Build 118)')
    })

    it('is null with the unextended client, and on drift; any other failure refuses the document', async () => {
        const plain = fakeClient({ release: okRelease, org: okOrg, coverage: { total: 1, attested: 1 }, pages: [page] })
        const res = await collectAddendumData(plain as any, 'r1', 'o1')
        expect(res.ok).toBe(true)
        if (res.ok) expect(res.data.displayedVersion).toBeNull()
        const drift = await collectAddendumData(withDisplayed(async () => { throw driftError() }) as any, 'r1', 'o1')
        expect(drift.ok).toBe(true)
        if (drift.ok) expect(drift.data.displayedVersion).toBeNull()
        const boom = await collectAddendumData(withDisplayed(async () => { throw new Error('boom') }) as any, 'r1', 'o1')
        expect(boom).toEqual({ ok: false, error: 'boom' })
    })
})

describe('a statement generated from a shipment', () => {
    const flat = (n: any): string =>
        typeof n === 'string' ? n
            : Array.isArray(n) ? n.map(flat).join(' ')
                : n && typeof n === 'object' ? Object.values(n).map(flat).join(' ') : ''
    const shipment = {
        siteName: 'St Elsewhere ICU', shipDate: '2026-04-02', batchIdentifier: 'LOT:77, SERIAL:A9',
        eos: '2029-03-31', eol: '2030-09-30', windowSource: 'SHIPMENT' as const
    }
    const collectForShipment = async (over: any = {}) => {
        const client = fakeClient({
            release: okRelease, org: okOrg, coverage: { total: 0, attested: 0 },
            pages: [{ items: [], totalCount: 0, endCursor: null, hasMore: false }]
        })
        return await collectAddendumData(client as any, 'r1', 'o1', { ...shipment, ...over }) as any
    }

    it('prints the batch-overridden dates in the PDF, not the model default', async () => {
        const res = await collectForShipment()
        expect(res.ok).toBe(true)
        // The fixture's model window is 2031-01-31 / 2034-12-31 -- deliberately different, so
        // a collector that kept reading the model would produce visibly wrong output.
        expect(res.data.deviceEos).toBe('2029-03-31')
        expect(res.data.deviceEol).toBe('2030-09-30')
        const text = flat(buildDeviceSupportStatementDefinition(res.data))
        expect(text).toMatch(/2029-03-31/)
        expect(text).toMatch(/2030-09-30/)
        expect(text).not.toMatch(/2031-01-31/)
        expect(text).not.toMatch(/2034-12-31/)
    })

    it('names the delivery the dates came from, in the same document', async () => {
        const text = flat(buildDeviceSupportStatementDefinition((await collectForShipment()).data))
        expect(text).toMatch(/delivered to St Elsewhere ICU/)
        expect(text).toMatch(/on 2026-04-02/)
        // The batch identifiers as recorded, so a reader can match them to a delivery note.
        expect(text).toMatch(/\(batch LOT:77, SERIAL:A9\)/)
        expect(text).toMatch(/may differ from other deliveries of the same device/)
        expect(text).not.toMatch(/apply to every unit of it/)
    })

    /**
     * The refusal that keeps the two from drifting apart. Falling through to the model
     * default here would print the model's dates under a line naming a batch -- a statement
     * that contradicts itself about which units it covers.
     */
    it('refuses a delivery with no effective window instead of falling back to the model', async () => {
        const res = await collectForShipment({ eos: null, eol: null })
        expect(res.ok).toBe(false)
        expect(res.error).toMatch(/no device support window in force/)
    })

    /**
     * A delivery that INHERITED the model window is not batch-specific. Saying "these dates
     * apply to the units delivered to X, and may differ from other deliveries" over inherited
     * dates asserts a scope that does not exist -- and the release-generated statement for the
     * same device says the opposite, so two patient-facing documents would contradict each
     * other. The provenance follows the dates, not the entry point.
     */
    it('says the MODEL line when the delivery inherited the model window', async () => {
        const res = await collectForShipment({
            windowSource: 'COMPONENT', eos: '2031-01-31', eol: '2034-12-31'
        })
        expect(res.ok).toBe(true)
        expect(res.data.deviceWindowSource).toEqual({ level: 'COMPONENT', productName: 'Pump' })
        const text = flat(buildDeviceSupportStatementDefinition(res.data))
        expect(text).toMatch(/declared on Pump and apply to every unit of it/)
        expect(text).not.toMatch(/delivered to St Elsewhere ICU/)
        expect(text).not.toMatch(/may differ from other deliveries/)
        expect(text).toMatch(/2031-01-31/)
    })

    it('still generates from the release when no shipment is named', async () => {
        const client = fakeClient({
            release: okRelease, org: okOrg, coverage: { total: 0, attested: 0 },
            pages: [{ items: [], totalCount: 0, endCursor: null, hasMore: false }]
        })
        const res: any = await collectAddendumData(client as any, 'r1', 'o1')
        expect(res.data.deviceEos).toBe('2031-01-31')
        expect(res.data.deviceWindowSource).toEqual({ level: 'COMPONENT', productName: 'Pump' })
    })
})

describe('the device window source (D7)', () => {
    /**
     * A release carrying its own eos/eol whose component declares NO window must report the
     * device window as not declared. Without this the move off the release would be cosmetic:
     * every document would keep rendering the release's lifecycle dates as a device support
     * commitment, and nothing would notice.
     */
    it('never falls back to the release lifecycle dates', async () => {
        const client = fakeClient({
            release: { ...okRelease, eos: '2030-06-30', eol: '2033-01-01',
                componentDetails: { ...okRelease.componentDetails, medicalProfile: null } },
            org: okOrg, coverage: { total: 0, attested: 0 },
            pages: [{ items: [], totalCount: 0, endCursor: null, hasMore: false }]
        })
        const res: any = await collectAddendumData(client as any, 'r1', 'o1')
        expect(res.ok).toBe(true)
        expect(res.data.deviceEos).toBeNull()
        expect(res.data.deviceEol).toBeNull()
    })

    /**
     * A CORE response -- what a CE backend can answer -- carries no medicalProfile at all.
     * "Not declared" is the honest reading; inventing a window from the release would not be.
     */
    it('reports not-declared on a response that could not carry the window', async () => {
        const client = fakeClient({
            release: { uuid: 'r1', version: '1.4.5', eos: '2030-06-30', eol: '2033-01-01',
                fdaAssessmentNarrative: null,
                componentDetails: { uuid: 'c1', name: 'Pump', type: 'PRODUCT' } },
            org: okOrg, coverage: { total: 0, attested: 0 },
            pages: [{ items: [], totalCount: 0, endCursor: null, hasMore: false }]
        })
        const res: any = await collectAddendumData(client as any, 'r1', 'o1')
        expect(res.data.deviceEos).toBeNull()
    })
})
