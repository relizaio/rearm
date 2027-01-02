import { describe, expect, it } from 'vitest'
import { parse, validate, type GraphQLSchema } from 'graphql'
import { LOOK_UP_REGISTRY_HASHES, RELEASE_SBOM_HASHLESS_QUERY, RELEASE_SBOM_HASHLESS_REGISTRY_QUERY }
    from './releaseSbomHashJustification'
import { REGISTRY_HASH_SETTINGS_QUERY, SET_REGISTRY_HASH_SETTINGS, SET_REGISTRY_HASH_SWITCH } from './registryHashSettings'
import { ceSchema, proSchema } from './schemaDriftSupport'

// FDAW-168 3.7 / 3.11: the registry hash documents validate against the Pro schema (rearm-core checkout or
// REARM_PRO_SCHEMA). The list without the lookup still validates against the CE mirror: the panel falls back to it
// while the CE backend has no registryHash (ce-sync deferred).
const PRO_DOCUMENTS: Array<[string, any]> = [
    ['RELEASE_SBOM_HASHLESS_REGISTRY_QUERY', RELEASE_SBOM_HASHLESS_REGISTRY_QUERY],
    ['LOOK_UP_REGISTRY_HASHES', LOOK_UP_REGISTRY_HASHES],
    ['REGISTRY_HASH_SETTINGS_QUERY', REGISTRY_HASH_SETTINGS_QUERY],
    ['SET_REGISTRY_HASH_SETTINGS', SET_REGISTRY_HASH_SETTINGS],
    ['SET_REGISTRY_HASH_SWITCH', SET_REGISTRY_HASH_SWITCH]
]

function errorsAgainst (schema: GraphQLSchema, doc: any): string[] {
    return validate(schema, parse(doc.loc.source.body)).map(e => e.message)
}

describe('the registry hash documents', () => {
    it.runIf(proSchema).each(PRO_DOCUMENTS)('%s: valid against the Pro schema', (_name, doc) => {
        expect(errorsAgainst(proSchema!, doc)).toEqual([])
    })

    it('the fallback list query is valid against the CE schema', () => {
        expect(errorsAgainst(ceSchema, RELEASE_SBOM_HASHLESS_QUERY)).toEqual([])
    })
})
