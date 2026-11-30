import { describe, expect, it } from 'vitest'
import {
    END_OF_SUPPORT_CODES, HASH_CODES, HASH_EXPLANATION_LABEL, HASH_REASON_LABEL, JUSTIFIED_UNKNOWN_LABELS, REGISTRY_HINT,
    justifiedUnknownLabel, justifiedUnknownOptions, showsRegistryHint,
} from './justifiedUnknownLabels'

// FDAW-159 tests 9 and 10: the new hash code, the order of the hash codes, and the two box labels and the registry
// hint the missing-hashes panel reads from here.
describe('justifiedUnknownLabels', () => {
    it('labels PUBLISHED_HASH_NOT_CAPTURED', () => {
        expect(JUSTIFIED_UNKNOWN_LABELS.PUBLISHED_HASH_NOT_CAPTURED)
            .toBe('Registry publishes a hash; the build SBOM did not record it')
        expect(justifiedUnknownLabel('PUBLISHED_HASH_NOT_CAPTURED'))
            .toBe('Registry publishes a hash; the build SBOM did not record it')
    })

    it('HASH_CODES are the server\'s, in its order, OTHER last; END_OF_SUPPORT_CODES are unchanged', () => {
        expect(HASH_CODES).toEqual(['DISTRIBUTION_PUBLISHES_NO_HASH', 'VENDORED_SOURCE_NO_HASH',
            'PUBLISHED_HASH_NOT_CAPTURED', 'OTHER'])
        expect(END_OF_SUPPORT_CODES).toEqual(['NO_COMMITTED_END_OF_SUPPORT', 'COMMUNITY_PROJECT',
            'SUPPLIER_PUBLISHES_NO_DATE', 'OTHER'])
        expect(justifiedUnknownOptions(HASH_CODES).map(o => o.label)).toEqual([
            'Distribution publishes no per-package hash', 'Vendored source, no distributed artifact to hash',
            'Registry publishes a hash; the build SBOM did not record it', 'Other (explain)'])
    })

    it('the panel\'s two box labels say what is printed and what is not', () => {
        expect(HASH_EXPLANATION_LABEL)
            .toBe('Explanation (printed in the FDA package\'s missing-information document; required for Other)')
        expect(HASH_REASON_LABEL).toBe('Reason for this change (audit only, never printed; required to clear)')
    })

    it('the registry hint shows for OTHER and DISTRIBUTION_PUBLISHES_NO_HASH, not for the new code', () => {
        expect(REGISTRY_HINT).toBe('npm, PyPI, Maven Central and most package registries publish a hash: if the'
            + ' component came from one, choose "Registry publishes a hash; the build SBOM did not record it".')
        expect(REGISTRY_HINT).toContain(JUSTIFIED_UNKNOWN_LABELS.PUBLISHED_HASH_NOT_CAPTURED)
        expect(showsRegistryHint('OTHER')).toBe(true)
        expect(showsRegistryHint('DISTRIBUTION_PUBLISHES_NO_HASH')).toBe(true)
        expect(showsRegistryHint('PUBLISHED_HASH_NOT_CAPTURED')).toBe(false)
        expect(showsRegistryHint('VENDORED_SOURCE_NO_HASH')).toBe(false)
        expect(showsRegistryHint(null)).toBe(false)
    })
})
