import { describe, it, expect, vi } from 'vitest'
import { readFileSync } from 'fs'
import { fileURLToPath } from 'url'
import ts from 'typescript'
import gql from 'graphql-tag'
import { graphql, print, visit, GraphQLInputObjectType, GraphQLObjectType, type DocumentNode } from 'graphql'
import { withoutHtmlComments } from './specText'
import { ceSchema, enumValuesOf } from './schemaDriftSupport'
import graphqlQueries from './graphqlQueries'
import { OUTPUT_EVENT_FIELDS, OUTPUT_EVENT_FIELDS_GQL, outputEventInput } from './outputEventFields'

const page = withoutHtmlComments(readFileSync(fileURLToPath(new URL('../components/OrgSettings.vue', import.meta.url)), 'utf8'))

/** saveGlobalOutputEvents of the page, over a server that keeps what it is sent and answers the selection of the CE schema. */
function savePage (rows: any[]) {
    const start = page.indexOf('async function saveGlobalOutputEvents () {')
    const code = page.slice(start, page.indexOf('\n}\n', start) + 2)
    const sent: any[][] = []
    const refs: any = {
        gql, OUTPUT_EVENT_FIELDS_GQL, outputEventInput,
        globalOutputEvents: { value: rows },
        selectedPolicyUuid: { value: 'policy' },
        approvalPoliciesFullData: { value: [{ uuid: 'policy', globalOutputEvents: rows }] },
        loadTeaOrgExposure: vi.fn(),
        notify: vi.fn(),
        commonFunctions: { parseGraphQLError: (m: string) => m },
        graphqlClient: {
            mutate: async ({ mutation, variables }: { mutation: DocumentNode, variables: any }) => {
                sent.push(variables.events)
                const answer = await graphql({
                    schema: ceSchema, source: print(mutation), variableValues: variables,
                    rootValue: {
                        setGlobalOutputEvents: ({ events }: any) => ({
                            uuid: 'policy', globalOutputEvents: events.map((e: any) => ({ ...e, scope: 'GLOBAL' })),
                        }),
                    },
                })
                if (answer.errors) throw new Error(answer.errors[0].message)
                const data: any = JSON.parse(JSON.stringify(answer.data))
                data.setGlobalOutputEvents.globalOutputEvents.forEach((e: any) => { e.__typename = 'ReleaseOutputEvent' })
                return { data }
            },
        },
    }
    const js = ts.transpileModule(code, { compilerOptions: { target: ts.ScriptTarget.ES2022 } }).outputText
    const save = new Function('refs', `with (refs) { ${js}\nreturn saveGlobalOutputEvents }`)(refs)
    return { save, refs, sent }
}

const filled = (type: string) => ({
    uuid: 'action-' + type, name: 'Action ' + type, type, toReleaseLifecycle: 'DRAFT', integration: 'integration-1',
    users: ['user-1'], notificationMessage: 'message', vcs: 'vcs-1', eventType: 'event', clientPayload: '{"a":1}',
    celClientPayload: 'release.version', schedule: '42', includeSuppressed: true, snapshotApprovalEntry: 'entry-1',
    snapshotLifecycle: 'ASSEMBLED', approvedEnvironment: 'PRODUCTION', checkName: 'check', lockScope: 'COMPONENT',
    lockUnlockLevel: 'ADMIN', lockAttestationRequirement: enumValuesOf(ceSchema, 'AttestationRequirement').at(-1),
    lockReason: 'reason',
})
const types = enumValuesOf(ceSchema, 'EventType')
const without = ({ __typename, scope, ...row }: any) => row

describe('policy-wide actions: the save sends and reads all fields of the form', () => {
    it.each(types)('%s: every field goes out and comes back', async (type) => {
        const row = filled(type)
        expect(Object.keys(row).sort()).toEqual([...OUTPUT_EVENT_FIELDS].sort())
        const { save, refs, sent } = savePage([row])
        await save()
        expect(refs.notify.mock.calls.map((c: any[]) => c[0])).toEqual(['success'])
        expect(sent).toEqual([[row]])
        expect(refs.globalOutputEvents.value.map(without)).toEqual([row])
        expect(refs.approvalPoliciesFullData.value[0].globalOutputEvents).toBe(refs.globalOutputEvents.value)
    })

    it('a save after a change of one row sends the other rows as they were answered', async () => {
        const { save, refs, sent } = savePage(types.map(filled))
        await save()
        refs.globalOutputEvents.value[0] = { ...refs.globalOutputEvents.value[0], name: 'Renamed' }
        await save()
        expect(sent[1][0]).toEqual({ ...sent[0][0], name: 'Renamed' })
        expect(sent[1].slice(1)).toEqual(sent[0].slice(1))
    })

    it('empty values are left out, false is sent, users is always a list', () => {
        expect(outputEventInput({
            __typename: 'ReleaseOutputEvent', scope: 'GLOBAL', uuid: '', name: 'n', type: 'RELEASE_LIFECYCLE_CHANGE',
            toReleaseLifecycle: null, users: null, lockReason: '', includeSuppressed: false,
        })).toEqual({ name: 'n', type: 'RELEASE_LIFECYCLE_CHANGE', users: [], includeSuppressed: false })
        const setupRow = { name: 'n', type: 'RELEASE_LIFECYCLE_CHANGE', toReleaseLifecycle: 'READY_TO_SHIP' }
        expect(outputEventInput(setupRow)).toEqual({ ...setupRow, users: [] })
    })
})

describe('the list of fields', () => {
    const fieldsOf = (name: string) => Object.keys((ceSchema.getType(name) as GraphQLInputObjectType | GraphQLObjectType).getFields())

    it('is the input type, and the output type has every field', () => {
        expect([...OUTPUT_EVENT_FIELDS].sort()).toEqual(fieldsOf('ReleaseOutputEventInput').sort())
        expect(fieldsOf('ReleaseOutputEvent')).toEqual(expect.arrayContaining(OUTPUT_EVENT_FIELDS))
    })

    it('has every field the policy page binds or sets', () => {
        const used = [...page.matchAll(/\bglobalOutputEvent(?:\.value)?\.(\w+)/g)].map(m => m[1]).filter(n => n !== 'value')
        expect(new Set(used).size).toBeGreaterThan(15)
        expect(OUTPUT_EVENT_FIELDS).toEqual(expect.arrayContaining([...new Set(used)]))
    })

    it('is what the policy page selects, in its query and in the answer of the save', () => {
        expect(page.split('${OUTPUT_EVENT_FIELDS_GQL}').length - 1).toBe(2)
    })

    it('is read by the component queries', () => {
        const lists: string[][] = []
        visit(graphqlQueries.ComponentMutate, {
            Field (node) {
                if (node.name.value === 'outputTriggers' || node.name.value === 'globalOutputEvents') {
                    lists.push(node.selectionSet!.selections.map((s: any) => s.name.value))
                }
            },
        })
        expect(lists.length).toBeGreaterThanOrEqual(2)
        for (const list of lists) expect(list).toEqual(expect.arrayContaining(OUTPUT_EVENT_FIELDS))
    })
})
