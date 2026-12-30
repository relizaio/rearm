import { describe, it, expect } from 'vitest';
import { prepareMergeInput, InputPassCounts } from '../../src/services/bom/bomMergeService';

/**
 * FDAW-472 test 28, the MERGE_VERSION 25 rebuild: a stored processed copy that still holds a scheme-less login in an
 * oci repository_url (uploaded before the widened rule) loses it in the per-input pass of the merge, so the merged
 * release SBOM a rebuild writes holds the stripped purl; an SSH-family user name alone is kept.
 */
const counts = (): InputPassCounts => ({
    devExcluded: 0, excludedScopeDropped: 0, optionalExcluded: 0, credentials: 0,
    removed: { excluded: [], dev: [], optional: [] }
});

describe('FDAW-472: the merge input pass strips the widened S10 rule', () => {
    it('removes a scheme-less login in an oci repository_url and counts it', () => {
        const bom = {
            bomFormat: 'CycloneDX', specVersion: '1.6',
            metadata: { component: { 'bom-ref': 'root', type: 'application', name: 'root' } },
            components: [
                { 'bom-ref': 'pkg:oci/app@sha256%3Aab12?repository_url=u%3As3cretM%40ghcr.io%2Fns', type: 'container', name: 'app',
                  purl: 'pkg:oci/app@sha256%3Aab12?repository_url=u%3As3cretM%40ghcr.io%2Fns' },
                { 'bom-ref': 'kept', type: 'library', name: 'kept',
                  purl: 'pkg:generic/kept@1?vcs_url=git%2Bssh%3A%2F%2Fkeptuser%40host%2Frepo' }
            ]
        };
        const c = counts();
        const out = prepareMergeInput(bom, false, false, false, c);
        const text = JSON.stringify(out);
        expect(text).not.toContain('s3cretM');
        expect(out.components[0].purl).toBe('pkg:oci/app@sha256%3Aab12?repository_url=ghcr.io%2Fns');
        expect(text).toContain('keptuser');
        expect(c.credentials).toBeGreaterThan(0);
        expect(JSON.stringify(bom)).toContain('s3cretM');
    });
});
