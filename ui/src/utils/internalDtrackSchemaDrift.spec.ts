import { describe, expect, it } from 'vitest'
import { print, validate, type DocumentNode } from 'graphql'
import * as dtrackRules from './dtrackRules'
import * as internalDtrack from './internalDtrack'
import * as licensePolicy from './licensePolicy'
import * as packageExclusions from './packageExclusions'
import * as packagePatterns from './packagePatterns'
import { withoutAdditiveFields } from './graphqlDriftFallback'
import { proSchema } from './schemaDriftSupport'

// Several of these documents are built from a field list, which validate:graphql does not read.
const DOCUMENTS = Object.entries({ ...internalDtrack, ...licensePolicy, ...dtrackRules, ...packageExclusions, ...packagePatterns })
    .filter((e): e is [string, DocumentNode & string] => (e[1] as any)?.kind === 'Document')

describe('the documents of the internal Dependency-Track on the Pro schema', () => {
    it('are all here', () => expect(DOCUMENTS.length).toBe(32))
    it.runIf(proSchema).each(DOCUMENTS)('%s validates', (_name, document) => {
        expect(validate(proSchema!, document).map(e => e.message)).toEqual([])
    })
})

describe('what a backend is asked that does not say which organization has chosen the internal Dependency-Track', () => {
    const { DEPENDENCY_TRACK_ASSIGNMENT_QUERY, INTERNAL_DTRACK_INSTANCES_QUERY, INTERNAL_DTRACK_UNASSIGNED_QUERY } = internalDtrack
    it.runIf(proSchema).each([
        ['assignment', DEPENDENCY_TRACK_ASSIGNMENT_QUERY], ['instances', INTERNAL_DTRACK_INSTANCES_QUERY], ['unassigned', INTERNAL_DTRACK_UNASSIGNED_QUERY]
    ])('%s: the same document without that field', (_name, document) => {
        const older = withoutAdditiveFields(document)
        expect(print(document)).toContain('internalNotUsedSince')
        expect(print(older)).not.toContain('internalNotUsedSince')
        expect(validate(proSchema!, older).map(e => e.message)).toEqual([])
    })
    it('neither for package exclusions, and no action on an instance asks for the choice', () => {
        const instances = print(INTERNAL_DTRACK_INSTANCES_QUERY)
        expect(instances).toContain('packageExclusionsOrganization')
        expect(print(withoutAdditiveFields(INTERNAL_DTRACK_INSTANCES_QUERY))).not.toContain('packageExclusionsOrganization')
        for (const [name, document] of DOCUMENTS) if (print(document).startsWith('mutation')) expect(print(document), name).not.toContain('internalNotUsedSince')
    })
})
