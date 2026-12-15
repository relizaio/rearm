import { describe, it, expect } from 'vitest'
import { Kind, parse, validate, type FieldNode, type GraphQLSchema, type SelectionSetNode } from 'graphql'
import { SBOM_COMPONENT_OVERLAY_DETAIL, SET_SBOM_COMPONENT_OVERLAY } from './overlayInput'
import { DESCRIBE_VENDORED_COMPONENT, RELEASE_UNIDENTIFIED_COMPONENTS, REMOVE_VENDORED_DESCRIPTION,
    VENDORED_DESCRIPTIONS_BY_NAME, VENDORED_IDENTIFIER } from './vendoredComponents'
import { SET_VENDORED_COMPONENT_SUPPORT } from './setSbomComponentSupport'
import { BULK_SET_SUPPLIER_BY_SELECTOR } from './bulkSelectorForm'
import { SBOM_COMPONENT_SUPPORT_DETAIL } from './sbomComponentSupportDetail'
import { CREATE_SBOM_OVERLAY_RULE, SBOM_OVERLAY_RULES, SET_SBOM_OVERLAY_RULE_STATUS, UPDATE_SBOM_OVERLAY_RULE } from './overlayRules'
import { ADDITIVE_FIELD_MARKER, withoutAdditiveFields } from './graphqlDriftFallback'
import { ceSchema, proSchema } from './schemaDriftSupport'

/**
 * FDAW-51 3.3.4 (F-4): the static validation of the overlay documents. The specs of rows 14 to
 * 16 mock the client, so a typo in one of these would otherwise first surface at request
 * time. Each is validated against the CE mirror's schema, which this PR carries, and against
 * Pro's when the rearm-core checkout (or REARM_PRO_SCHEMA) is present.
 *
 * FDAW-61 (ARCHITECTURE r3 3.2, row 24): the four rule documents join; the CE schema lags C2b (no classification),
 * so each document validates against Pro in full and against CE without its #additive-field lines.
 */
const DOCUMENTS: Array<[string, any]> = [
    ['SBOM_COMPONENT_OVERLAY_DETAIL', SBOM_COMPONENT_OVERLAY_DETAIL],
    ['SET_SBOM_COMPONENT_OVERLAY', SET_SBOM_COMPONENT_OVERLAY],
    ['RELEASE_UNIDENTIFIED_COMPONENTS', RELEASE_UNIDENTIFIED_COMPONENTS],
    ['VENDORED_IDENTIFIER', VENDORED_IDENTIFIER],
    ['VENDORED_DESCRIPTIONS_BY_NAME', VENDORED_DESCRIPTIONS_BY_NAME],
    ['DESCRIBE_VENDORED_COMPONENT', DESCRIBE_VENDORED_COMPONENT],
    ['REMOVE_VENDORED_DESCRIPTION', REMOVE_VENDORED_DESCRIPTION],
    ['SET_VENDORED_COMPONENT_SUPPORT', SET_VENDORED_COMPONENT_SUPPORT],
    ['BULK_SET_SUPPLIER_BY_SELECTOR', BULK_SET_SUPPLIER_BY_SELECTOR],
    ['SBOM_OVERLAY_RULES', SBOM_OVERLAY_RULES],
    ['CREATE_SBOM_OVERLAY_RULE', CREATE_SBOM_OVERLAY_RULE],
    ['UPDATE_SBOM_OVERLAY_RULE', UPDATE_SBOM_OVERLAY_RULE],
    ['SET_SBOM_OVERLAY_RULE_STATUS', SET_SBOM_OVERLAY_RULE_STATUS]
]

/** The documents FDAW-61 touched: each `classification` line, and no other, carries #additive-field. */
const CLASSIFICATION_DOCUMENTS: Array<[string, any]> = [
    ['SBOM_COMPONENT_OVERLAY_DETAIL', SBOM_COMPONENT_OVERLAY_DETAIL],
    ['SET_SBOM_COMPONENT_OVERLAY', SET_SBOM_COMPONENT_OVERLAY],
    ['SBOM_OVERLAY_RULES', SBOM_OVERLAY_RULES],
    ['CREATE_SBOM_OVERLAY_RULE', CREATE_SBOM_OVERLAY_RULE],
    ['UPDATE_SBOM_OVERLAY_RULE', UPDATE_SBOM_OVERLAY_RULE],
    ['SET_SBOM_OVERLAY_RULE_STATUS', SET_SBOM_OVERLAY_RULE_STATUS]
]

function errorsAgainst (schema: GraphQLSchema, doc: any): string[] {
    return validate(schema, parse(doc.loc.source.body)).map(e => e.message)
}

describe('the overlay documents', () => {
    it('are thirteen', () => {
        expect(DOCUMENTS).toHaveLength(13)
    })

    it.each(DOCUMENTS)('%s: parses', (_name, doc) => {
        expect(() => parse(doc.loc.source.body)).not.toThrow()
    })

    it.each(DOCUMENTS)('%s: validates against the CE schema without its additive fields', (_name, doc) => {
        expect(errorsAgainst(ceSchema, withoutAdditiveFields(doc))).toEqual([])
    })

    /** runIf, never an early return: an absent Pro schema must read SKIPPED, not PASSED. */
    it.runIf(proSchema).each(DOCUMENTS)('%s: validates against the Pro schema', (_name, doc) => {
        expect(errorsAgainst(proSchema as GraphQLSchema, doc)).toEqual([])
    })
})

describe('the classification lines (FDAW-61)', () => {
    it.each(CLASSIFICATION_DOCUMENTS)('%s: every classification line, and no other but a documentValues one, carries #additive-field', (_name, doc) => {
        const lines: string[] = doc.loc.source.body.split('\n')
        const marked = lines.filter(l => l.includes(ADDITIVE_FIELD_MARKER))
        expect(marked.length).toBeGreaterThan(0)
        expect(marked.every(l => /\bclassification\b/.test(l) || /\bdocumentValues\b/.test(l))).toBe(true)
        expect(lines.filter(l => /\bclassification\b/.test(l)).every(l => l.includes(ADDITIVE_FIELD_MARKER))).toBe(true)
    })

    it('the full overlay detail document validates on CE exactly when CE serves ComponentClassification and ComponentDocumentValues', () => {
        const ceServes = Boolean(ceSchema.getType('ComponentClassification')) && Boolean(ceSchema.getType('ComponentDocumentValues'))
        expect(errorsAgainst(ceSchema, SBOM_COMPONENT_OVERLAY_DETAIL).length === 0).toBe(ceServes)
    })
})

/** FDAW-277 (FDAW-266 3.2.1): the two reads that carry documentValues mark it #additive-field, on one line each. */
describe('the documentValues lines (FDAW-277)', () => {
    it.each([
        ['SBOM_COMPONENT_OVERLAY_DETAIL', SBOM_COMPONENT_OVERLAY_DETAIL],
        ['RELEASE_UNIDENTIFIED_COMPONENTS', RELEASE_UNIDENTIFIED_COMPONENTS]
    ])('%s: selects the three lists on one #additive-field line, gone from the core document', (_name, doc: any) => {
        const lines: string[] = doc.loc.source.body.split('\n').filter((l: string) => /\bdocumentValues\b/.test(l))
        expect(lines).toHaveLength(1)
        expect(lines[0]).toMatch(/documentValues \{ licences suppliers descriptions \} #additive-field$/)
        expect(withoutAdditiveFields(doc).loc?.source.body).not.toContain('documentValues')
    })
})

/** The leaf paths of a selection set, `a`, `b { c }` read as `a`, `b.c`. */
function leafPaths (set: SelectionSetNode | undefined, prefix = ''): string[] {
    const out: string[] = []
    for (const s of set?.selections ?? []) {
        if (s.kind !== Kind.FIELD) continue
        const path = prefix + s.name.value
        if (s.selectionSet) out.push(...leafPaths(s.selectionSet, path + '.'))
        else out.push(path)
    }
    return out.sort()
}

/** The selection under `component` of the document's one root field. */
function componentSelection (doc: any): string[] {
    const op = parse(doc.loc.source.body).definitions[0] as any
    const root = op.selectionSet.selections[0] as FieldNode
    const component = root.selectionSet?.selections
        .find(s => s.kind === Kind.FIELD && s.name.value === 'component') as FieldNode | undefined
    return leafPaths(component?.selectionSet)
}

/**
 * FDAW-51 3.3.1 (row 14): the vendored Attest form seeds from the panel's document, so its
 * selection under `component` must name every field the component form's seed names, or a
 * re-opened vendored attestation loses a stored fact the component form keeps.
 */
describe('the vendored seed selection', () => {
    it('names every field SBOM_COMPONENT_SUPPORT_DETAIL selects under component', () => {
        const seed = componentSelection(SBOM_COMPONENT_SUPPORT_DETAIL)
        expect(seed.length).toBeGreaterThan(10)
        expect(componentSelection(RELEASE_UNIDENTIFIED_COMPONENTS)).toEqual(seed)
    })
})
