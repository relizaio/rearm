import { describe, it, expect } from 'vitest'
import { readFileSync } from 'fs'
import { join } from 'path'
import { parse, validate, type GraphQLSchema } from 'graphql'
import { enumValuesOf, proSchema } from './schemaDriftSupport'

// The same-agent rule (task TPF-390, T-5369): what the task page reads (notTaken, the standing allowance, the
// allowance on each sign-off) and the person's mutation are declared on Pro, and the status trigger exists. The
// store's own texts are read, so a field selected there and missing on the server fails here. No CE row: the CE
// mirror lacks the fields until its sync.
const store = readFileSync(join(process.cwd(), 'src/store.ts'), 'utf8')
const literal = (start: number) => store.slice(store.indexOf('`', start) + 1, store.indexOf('`', store.indexOf('`', start) + 1))
const selection = literal(store.indexOf('const AGENT_TASK_SELECTION = `'))
const mutationAt = store.indexOf('async agentTaskAllowSameAgent (')
const mutation = literal(store.indexOf('gql`', mutationAt))

describe('the same-agent reads and mutation in the store', () => {
    it('selects notTaken, the standing allowance and the sign-off\'s allowance on every task read', () => {
        expect(selection).toContain('notTaken { reason role queuedSince barStands lastSignOffRole lastSignOffAt alertedAt message }')
        const allowance = 'sameAgentAllowance { role roleUuid agent againstSignedOffAt grantedBy { kind uuid name } grantedAt reason }'
        expect(selection.split('\n').find(l => l.trim().startsWith('sameAgentAllowance'))?.trim()).toBe(allowance)
        expect(selection.split('\n').find(l => l.includes('signOffs {'))).toContain(allowance)
        expect(mutationAt).toBeGreaterThan(0)
        expect(mutation).toContain('agentTaskAllowSameAgent(taskUuid: $taskUuid, reason: $reason)')
    })
})

describe('the same-agent reads vs the Pro schema (skipped when it is not checked out alongside)', () => {
    it.runIf(proSchema)('Pro declares every field the task selection reads', () => {
        const doc = parse(`query sameAgentReads($uuid: ID!) { agentTask(uuid: $uuid) { ${selection} } }`)
        expect(validate(proSchema as GraphQLSchema, doc).map(e => e.message)).toEqual([])
    })

    it.runIf(proSchema)('Pro declares the person\'s mutation with the arguments the store sends', () => {
        expect(validate(proSchema as GraphQLSchema, parse(mutation)).map(e => e.message)).toEqual([])
    })

    it.runIf(proSchema)('Pro has the ALLOW_SAME_AGENT trigger and both notTaken reasons', () => {
        expect(enumValuesOf(proSchema as GraphQLSchema, 'AgentStatusTrigger')).toContain('ALLOW_SAME_AGENT')
        expect(enumValuesOf(proSchema as GraphQLSchema, 'AgentTaskNotTakenReason').sort()).toEqual(['NO_ACTIVE_SEAT', 'SAME_AGENT_BARRED'])
    })
})
