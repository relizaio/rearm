import { describe, expect, it } from 'vitest'
import { validate, type DocumentNode } from 'graphql'
import * as dtrackRules from './dtrackRules'
import * as internalDtrack from './internalDtrack'
import * as licensePolicy from './licensePolicy'
import { proSchema } from './schemaDriftSupport'

// Several of these documents are built from a field list, which validate:graphql does not read.
const DOCUMENTS = Object.entries({ ...internalDtrack, ...licensePolicy, ...dtrackRules })
    .filter((e): e is [string, DocumentNode & string] => (e[1] as any)?.kind === 'Document')

describe('the documents of the internal Dependency-Track on the Pro schema', () => {
    it('are all here', () => expect(DOCUMENTS.length).toBe(23))
    it.runIf(proSchema).each(DOCUMENTS)('%s validates', (_name, document) => {
        expect(validate(proSchema!, document).map(e => e.message)).toEqual([])
    })
})
