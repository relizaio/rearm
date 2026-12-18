import { describe, it, expect } from 'vitest'
import { validate, parse, type GraphQLSchema } from 'graphql'
import { SBOM_COMPONENTS_GAP_PAGE_QUERY, SBOM_COMPONENTS_PAGE_QUERY, SBOM_COMPONENTS_PAGE_QUERY_FULL, SBOM_COMPONENTS_QUERY } from './sbomComponentsQuery'
import { ceSchema, proSchema } from './schemaDriftSupport'

/**
 * The only static validation these two documents get.
 *
 * scripts/validate-graphql.mjs scans `gql` literals out of source and validates them, but it
 * skips any body containing `${` -- it cannot resolve an interpolation from source text. Both
 * documents here interpolate the shared field list, so the script reports them as "2
 * dynamic/non-operation skipped" and checks neither.
 *
 * An earlier version of this file also asserted the paged query was Pro-ONLY, and that
 * assertion correctly died with the CE schema sync. Deleting the whole file with it removed
 * the document validation too, which was never about the CE lag. This is that half, restored.
 *
 * What it catches: a typo or an unbalanced brace in releaseComponentFields() or
 * COMPONENT_FULL_SELECTION. Every other gate is blind to it -- the specs mock the client,
 * `vite build` sees a template literal, and validate-graphql skips it. At runtime it is a
 * GraphQL validation error, which isSchemaDriftError reports as the server being out of date:
 * a typo of ours wearing somebody else's outdated backend as a costume. That has happened
 * twice on this feature.
 */
const DOCUMENTS: Array<[string, any]> = [
    ['paged', SBOM_COMPONENTS_PAGE_QUERY],
    ['unpaged', SBOM_COMPONENTS_QUERY]
]

function errorsAgainst (schema: GraphQLSchema, doc: any): string[] {
    return validate(schema, parse(doc.loc.source.body)).map(e => e.message)
}

describe('the interpolated SBOM component documents', () => {
    it.each([...DOCUMENTS, ['paged FULL', SBOM_COMPONENTS_PAGE_QUERY_FULL]])('%s: parses after interpolation', (_name, doc) => {
        expect(() => parse(doc.loc.source.body)).not.toThrow()
    })

    it.each(DOCUMENTS)('%s: validates against the CE schema', (_name, doc) => {
        expect(errorsAgainst(ceSchema, doc)).toEqual([])
    })

    /**
     * runIf, not an early return: an early return reports PASSED when the rearm-core checkout
     * is absent, which hides that Pro went unchecked.
     */
    it.runIf(proSchema).each(DOCUMENTS)('%s: validates against the Pro schema', (_name, doc) => {
        expect(errorsAgainst(proSchema as GraphQLSchema, doc)).toEqual([])
    })
})

/**
 * SAFE-71 u4 (REQ-7101): the table's FULL page document carries the findings and safety filters and
 * fields on #additive-field lines; CORE is FULL without them and is what CE serves until its schema
 * sync. FULL against CE may fail only on those names, so a typo elsewhere in FULL fails on CE too;
 * once the CE schema carries them the list is empty and the case still passes.
 */
describe('the SBOM table FULL / CORE page documents', () => {
    const ADDITIVE_NAMES = /safetyIncompleteReasons|\bsafety\b|\bfindings\b|SbomFindingsFilter|SbomSafetyFilter/

    it.runIf(proSchema)('FULL validates against the Pro schema', () => {
        expect(errorsAgainst(proSchema as GraphQLSchema, SBOM_COMPONENTS_PAGE_QUERY_FULL)).toEqual([])
    })

    it('CORE selects and declares none of the additive names', () => {
        const core = SBOM_COMPONENTS_PAGE_QUERY.loc.source.body
        for (const t of ['safety', 'safetyIncompleteReasons', 'findings {', '$findings', '$safety']) {
            expect(core).not.toContain(t)
        }
        const full = SBOM_COMPONENTS_PAGE_QUERY_FULL.loc!.source.body
        for (const t of ['safety {', 'safetyIncompleteReasons', 'findings {', '$findings', '$safety']) {
            expect(full).toContain(t)
        }
    })

    it('FULL against the CE schema fails only on the additive names', () => {
        for (const m of errorsAgainst(ceSchema, SBOM_COMPONENTS_PAGE_QUERY_FULL)) {
            expect(m).toMatch(ADDITIVE_NAMES)
        }
    })
})

/**
 * FDAW-22 3.6 item 8: the gap page document is Pro-only while the CE schema lags (no SupportGapFilterInput, no gap
 * argument). The page document above stays CE-valid and unchanged; this one is pinned to it line for line.
 */
describe('the gap page document (FDAW-22, Pro only while the CE schema lags)', () => {
    it('parses after interpolation', () => {
        expect(() => parse((SBOM_COMPONENTS_GAP_PAGE_QUERY as any).loc.source.body)).not.toThrow()
    })

    it.runIf(proSchema)('validates against the Pro schema', () => {
        expect(errorsAgainst(proSchema as GraphQLSchema, SBOM_COMPONENTS_GAP_PAGE_QUERY)).toEqual([])
    })

    it('validates on the CE schema exactly when CE\'s getReleaseSbomComponentsPage takes gap', () => {
        const ceTakesGap = Boolean(ceSchema.getQueryType()?.getFields().getReleaseSbomComponentsPage?.args
            .some(a => a.name === 'gap'))
        expect(errorsAgainst(ceSchema, SBOM_COMPONENTS_GAP_PAGE_QUERY).length === 0).toBe(ceTakesGap)
    })

    it('is the page document with the operation name, the $gap line and the gap line only', () => {
        const page: string = (SBOM_COMPONENTS_PAGE_QUERY as any).loc.source.body
        const gap: string = (SBOM_COMPONENTS_GAP_PAGE_QUERY as any).loc.source.body
        expect(page).not.toMatch(/\bgap\b/)
        const stripped = gap.split('\n')
            .filter(l => !l.includes('$gap: SupportGapFilterInput!') && !l.includes('gap: $gap'))
            .join('\n')
            .replace('getReleaseSbomComponentsGapPage', 'getReleaseSbomComponentsPage')
        expect(stripped).toEqual(page)
    })
})
