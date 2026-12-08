import { describe, expect, it } from 'vitest'
import { REGISTRY_HASH_STATE_LABELS, REGISTRY_LOOKUP_BUTTON, REGISTRY_OFF_DETAIL, REGISTRY_REBUILD_LINE,
    registryHashStateLabel, registryHashText, registryLookupView } from './registryHashLabels'
import type { RegistryHashLookup, RegistryHashState } from './registryHashLabels'
import { enumValuesOf, proSchema } from './schemaDriftSupport'

// FDAW-168 T-13 (3.11): every state of RegistryHashState has a label, and the panel's fixed texts.
const STATES: RegistryHashState[] = ['NOT_APPLICABLE', 'OFF', 'NOT_REQUESTED', 'PENDING', 'FOUND', 'NOT_FOUND',
    'AMBIGUOUS', 'TOO_LARGE', 'MISMATCH', 'FAILED']
const lookup = (state: RegistryHashState, detail = 'd'): RegistryHashLookup =>
    ({ state, registry: null, file: null, fetchedAt: null, detail })

describe('registryHashLabels (FDAW-168 T-13)', () => {
    it('every state has a non-empty label, and only the states have one', () => {
        expect(Object.keys(REGISTRY_HASH_STATE_LABELS).sort()).toEqual([...STATES].sort())
        for (const s of STATES) {
            expect(REGISTRY_HASH_STATE_LABELS[s].trim()).not.toBe('')
            expect(registryHashStateLabel(s)).toBe(REGISTRY_HASH_STATE_LABELS[s])
        }
        expect(new Set(Object.values(REGISTRY_HASH_STATE_LABELS)).size).toBe(STATES.length)
    })

    it.runIf(proSchema)('the states are exactly the Pro schema enum RegistryHashState', () => {
        expect(enumValuesOf(proSchema!, 'RegistryHashState').sort()).toEqual([...STATES].sort())
    })

    it('an unknown state shows its name; none shows nothing', () => {
        expect(registryHashStateLabel('NEW_STATE')).toBe('NEW_STATE')
        expect(registryHashStateLabel(null)).toBe('')
    })

    it('the row text is the label then the server sentence', () => {
        expect(registryHashText(lookup('FOUND', 'Found in the package registry; rebuild the draft to add it to the SBOM')))
            .toBe('Package registry: Found \u2014 Found in the package registry; rebuild the draft to add it to the SBOM')
        expect(registryHashText(lookup('PENDING', ''))).toBe('Package registry: Pending')
        expect(registryHashText(null)).toBeNull()
        expect(registryHashText(undefined)).toBeNull()
    })

    it('the fixed texts are literal', () => {
        expect(REGISTRY_LOOKUP_BUTTON).toBe('Look up in package registries')
        expect(REGISTRY_REBUILD_LINE).toBe('Rebuild the draft to add the hashes found')
        expect(REGISTRY_OFF_DETAIL).toBe('Package registry lookups are off for this organization or not available on'
            + ' this installation')
    })

    it('registryLookupView: shown, off with the row detail, any FOUND', () => {
        expect(registryLookupView([])).toEqual({ shown: false, off: false, offDetail: REGISTRY_OFF_DETAIL,
            anyFound: false })
        expect(registryLookupView([{}, { registryHash: null }]).shown).toBe(false)
        expect(registryLookupView([{ registryHash: lookup('OFF', 'off here') }]))
            .toEqual({ shown: true, off: true, offDetail: 'off here', anyFound: false })
        expect(registryLookupView([{ registryHash: lookup('OFF', '') }]).offDetail).toBe(REGISTRY_OFF_DETAIL)
        expect(registryLookupView([{ registryHash: lookup('PENDING') }, { registryHash: lookup('FOUND') }]))
            .toEqual({ shown: true, off: false, offDetail: REGISTRY_OFF_DETAIL, anyFound: true })
    })
})
