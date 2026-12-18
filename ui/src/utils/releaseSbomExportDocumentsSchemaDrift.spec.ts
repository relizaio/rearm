import { describe, it, expect } from 'vitest'
import { validate } from 'graphql'
import graphqlQueries from './graphqlQueries'
import { ceSchema, proSchema } from './schemaDriftSupport'
import { SBOM_EXPORT_CORE, SBOM_EXPORT_WITH_DEV_SWITCH, SBOM_EXPORT_WITH_FILE_SWITCH, SBOM_EXPORT_WITH_METADATA_FLAGS } from './releaseSbomExportDocuments'

// The release BOM export documents and the release score query against both schemas (SCORE-11,
// T-10). The file switch is in Pro, and the CE backend in this repo has it since the CE sync of
// October 2026 (SCORE-11 ADR-7), so every document validates on both. A CE backend older than
// that rejects the switched document as drift, which the dialog answers by disabling the switch,
// while the two documents sent with the switch off stay valid there.
const EXPORT_DOCUMENTS: Array<[string, any]> = [
    ['SBOM_EXPORT_WITH_FILE_SWITCH', SBOM_EXPORT_WITH_FILE_SWITCH],
    ['SBOM_EXPORT_WITH_METADATA_FLAGS', SBOM_EXPORT_WITH_METADATA_FLAGS],
    ['SBOM_EXPORT_CORE', SBOM_EXPORT_CORE],
]

function argumentNames (doc: any): string[] {
    return doc.definitions[0].selectionSet.selections[0].arguments.map((a: any) => a.name.value)
}

describe('release BOM export documents vs the schemas', () => {
    it.runIf(proSchema).each(EXPORT_DOCUMENTS)('%s is valid against the Pro schema', (_name, doc) => {
        expect(validate(proSchema as any, doc).map(e => e.message)).toEqual([])
    })

    it('the switched export and the release score both name excludeFileComponents', () => {
        expect(argumentNames(SBOM_EXPORT_WITH_FILE_SWITCH)).toContain('excludeFileComponents')
        expect(argumentNames(graphqlQueries.ReleaseSbomScoreGql)).toContain('excludeFileComponents')
    })

    it('only the switched document names it: the switch-off exports are what they were', () => {
        expect(argumentNames(SBOM_EXPORT_WITH_METADATA_FLAGS)).not.toContain('excludeFileComponents')
        expect(argumentNames(SBOM_EXPORT_CORE)).not.toContain('excludeFileComponents')
        expect(argumentNames(SBOM_EXPORT_WITH_FILE_SWITCH).filter(a => a !== 'excludeFileComponents'))
            .toEqual(argumentNames(SBOM_EXPORT_WITH_METADATA_FLAGS))
    })

    it('the switch-off documents are valid against the CE schema', () => {
        expect(validate(ceSchema, SBOM_EXPORT_WITH_METADATA_FLAGS).map(e => e.message)).toEqual([])
        expect(validate(ceSchema, SBOM_EXPORT_CORE).map(e => e.message)).toEqual([])
    })

    it('the switched document is valid against the CE schema', () => {
        expect(validate(ceSchema, SBOM_EXPORT_WITH_FILE_SWITCH).map(e => e.message)).toEqual([])
    })
})

// FDAW-280 U3: the Dev switch's document. Pro serves the argument; the CE mirror lacks it until the
// ce-sync (CE deferred), so the canary pins graphql 16.14.2's message for it and flips to empty
// once CE serves the argument, as fdaPremarketSwitchSchema.spec.ts does.
describe('the Dev switch export document (FDAW-280)', () => {
    it.runIf(proSchema)('is valid against the Pro schema', () => {
        expect(validate(proSchema as any, SBOM_EXPORT_WITH_DEV_SWITCH).map(e => e.message)).toEqual([])
    })

    it('is the file switch document plus includeDevClassifiedComponents, last', () => {
        const names = argumentNames(SBOM_EXPORT_WITH_DEV_SWITCH)
        expect(names[names.length - 1]).toBe('includeDevClassifiedComponents')
        expect(names.filter(a => a !== 'includeDevClassifiedComponents')).toEqual(argumentNames(SBOM_EXPORT_WITH_FILE_SWITCH))
        const variables = SBOM_EXPORT_WITH_DEV_SWITCH.definitions[0].variableDefinitions.map((v: any) => v.variable.name.value)
        expect(variables.filter((v: string) => v !== 'includeDevClassifiedComponents'))
            .toEqual(SBOM_EXPORT_WITH_FILE_SWITCH.definitions[0].variableDefinitions.map((v: any) => v.variable.name.value))
    })

    it('no other export document names includeDevClassifiedComponents', () => {
        for (const [name, doc] of EXPORT_DOCUMENTS) {
            expect(argumentNames(doc), name).not.toContain('includeDevClassifiedComponents')
        }
    })

    it('CE canary: rejected for the unknown argument until CE serves it, then valid', () => {
        const ceServes = Boolean(ceSchema.getMutationType()?.getFields().releaseSbomExport?.args
            .some(a => a.name === 'includeDevClassifiedComponents'))
        expect(validate(ceSchema, SBOM_EXPORT_WITH_DEV_SWITCH).map(e => e.message)).toEqual(ceServes ? [] : [
            'Unknown argument "includeDevClassifiedComponents" on field "Mutation.releaseSbomExport". Did you mean "excludeFileComponents"?'
        ])
        for (const [name, doc] of EXPORT_DOCUMENTS) {
            expect(validate(ceSchema, doc).map(e => e.message), name).toEqual([])
        }
    })
})
