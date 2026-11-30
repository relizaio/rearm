import { describe, it, expect, vi } from 'vitest'
// FDAW-164: the switch's own documents against the schemas. CE serves no switch while the CE sync is deferred; the
// documents are sent only behind regulatoryPackagesAvailable, which is shut on CE.
vi.mock('@/utils/graphql', () => ({ default: { query: vi.fn(), mutate: vi.fn() } }))
vi.mock('./fetchClient', () => ({ fetchWithAuth: vi.fn(), fetchArrayBufferWithAuth: vi.fn() }))
import { validate } from 'graphql'
import { ceSchema, proSchema } from './schemaDriftSupport'
import { FDA_PREMARKET_SWITCH_QUERY, SET_FDA_PREMARKET_SWITCH } from './fdaPremarketSwitch'
import { regulatoryPackagesAvailable } from './packageSettings'

describe('the FDA premarket switch documents (FDAW-164)', () => {
    it.runIf(proSchema)('validate against the Pro schema', () => {
        expect(validate(proSchema!, FDA_PREMARKET_SWITCH_QUERY).map(e => e.message)).toEqual([])
        expect(validate(proSchema!, SET_FDA_PREMARKET_SWITCH).map(e => e.message)).toEqual([])
    })

    it('are sent on CE only once CE serves them', () => {
        const ceServes = Boolean(ceSchema.getQueryType()?.getFields().fdaPremarketSwitch)
        expect(validate(ceSchema, FDA_PREMARKET_SWITCH_QUERY).length === 0).toBe(ceServes)
        if (!ceServes) expect(regulatoryPackagesAvailable('OSS')).toBe(false)
    })
})
