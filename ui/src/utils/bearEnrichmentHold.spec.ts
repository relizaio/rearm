import { describe, it, expect, vi, afterEach } from 'vitest'
import { validate, type GraphQLSchema } from 'graphql'

// bearEnrichmentHold imports the graphql client, which boots keycloak at module load; the tests pass their own client.
vi.mock('./graphql', () => ({ default: { query: vi.fn() } }))

import {
    loadEnrichmentWaitsForBear, waitsForBear, ENRICHMENT_WAITS_FOR_BEAR_QUERY,
    BEAR_HOLD_MESSAGE, BEAR_HOLD_TITLE, BEAR_HOLD_LABEL
} from './bearEnrichmentHold'
import { proSchema } from './schemaDriftSupport'
import { readFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'

/**
 * FDAW-540 architecture test 4: the loader answers the server's true / false and null otherwise (never
 * rejects), reads network-only, and the page says the BEAR wait only when told true and an artifact is PENDING.
 */
const ORG = '00000000-0000-0000-0000-000000000540'

function client (answer: any) {
    return { query: vi.fn().mockResolvedValue(answer) }
}

afterEach(() => {
    vi.restoreAllMocks()
})

describe('loadEnrichmentWaitsForBear (FDAW-540)', () => {
    it('(a) answers true and false as given', async () => {
        expect(await loadEnrichmentWaitsForBear(ORG, client({ data: { enrichmentWaitsForBear: true } }))).toBe(true)
        expect(await loadEnrichmentWaitsForBear(ORG, client({ data: { enrichmentWaitsForBear: false } }))).toBe(false)
    })

    it('(a) answers null for null, a missing field and an empty answer', async () => {
        expect(await loadEnrichmentWaitsForBear(ORG, client({ data: { enrichmentWaitsForBear: null } }))).toBeNull()
        expect(await loadEnrichmentWaitsForBear(ORG, client({ data: {} }))).toBeNull()
        expect(await loadEnrichmentWaitsForBear(ORG, client({}))).toBeNull()
    })

    it('(a) answers null when the read fails, and logs it once', async () => {
        const err = vi.spyOn(console, 'error').mockImplementation(() => {})
        const failing = { query: vi.fn().mockRejectedValue(new Error('Cannot query field')) }
        await expect(loadEnrichmentWaitsForBear(ORG, failing)).resolves.toBeNull()
        expect(err).toHaveBeenCalledTimes(1)
    })

    it('(a) answers null for an empty org without asking', async () => {
        const c = client({ data: { enrichmentWaitsForBear: true } })
        expect(await loadEnrichmentWaitsForBear('', c)).toBeNull()
        expect(c.query).not.toHaveBeenCalled()
    })

    it('(b) sends the document, the org and network-only', async () => {
        const c = client({ data: { enrichmentWaitsForBear: true } })
        await loadEnrichmentWaitsForBear(ORG, c)
        expect(c.query).toHaveBeenCalledTimes(1)
        const arg = c.query.mock.calls[0][0]
        expect(arg.query).toBe(ENRICHMENT_WAITS_FOR_BEAR_QUERY)
        expect(arg.variables).toEqual({ org: ORG })
        expect(arg.fetchPolicy).toBe('network-only')
    })
})

describe('waitsForBear (FDAW-540)', () => {
    const pending = [{ type: 'BOM', enrichmentStatus: 'COMPLETED' }, { type: 'BOM', enrichmentStatus: 'PENDING' }]
    const none = [{ type: 'BOM', enrichmentStatus: 'COMPLETED' }, { type: 'BOM' }]

    it('(c) is true only when told true and an artifact is PENDING', () => {
        expect(waitsForBear(pending, true)).toBe(true)
        expect(waitsForBear(pending, false)).toBe(false)
        expect(waitsForBear(pending, null)).toBe(false)
        expect(waitsForBear(pending, undefined)).toBe(false)
        expect(waitsForBear(none, true)).toBe(false)
        expect(waitsForBear(null, true)).toBe(false)
    })
})

describe('the BEAR wait texts (FDAW-540)', () => {
    it("(d) the message is the human's, byte for byte, and the title starts with it", () => {
        expect(BEAR_HOLD_MESSAGE).toBe("Waiting for BEAR, which isn't set up in this organization")
        expect(BEAR_HOLD_TITLE.startsWith(BEAR_HOLD_MESSAGE)).toBe(true)
        expect(BEAR_HOLD_LABEL).toBe('Waiting for BEAR')
    })
})

describe('the query against the Pro schema (FDAW-540, skipped if absent)', () => {
    it.runIf(proSchema)('(e) validates against Pro', () => {
        expect(validate(proSchema as GraphQLSchema, ENRICHMENT_WAITS_FOR_BEAR_QUERY).map((e) => e.message)).toEqual([])
    })
})

describe('one BEAR hold rule (FDAW-583)', () => {
    const read = (rel: string) => readFileSync(fileURLToPath(new URL(rel, import.meta.url)), 'utf8')

    it('releaseScanStatus.ts and ReleaseView.vue decide the hold through waitsForBear only', () => {
        const status = read('./releaseScanStatus.ts')
        expect(status).toContain('waitsForBear(artifacts, bearHold)')
        expect(status).not.toContain('bearHold === true')
        expect(read('../components/ReleaseView.vue')).not.toContain('bearHold.value === true')
    })
})
