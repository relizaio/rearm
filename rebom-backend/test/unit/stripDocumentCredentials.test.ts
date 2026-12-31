import { describe, it, expect } from 'vitest';
import {
    stripDocumentCredentials, stripCredentialsForIngest, stripPurlCredentials, stripPersonalDataAndLocalPaths,
    stripUrlCredentialsInEveryText, foldStripTwins, unionOf
} from '../../src/services/bom/bomProcessingService';

// FDAW-583 3.9 (b), test 4.9: stripDocumentCredentials is the one credential strip sequence of a whole
// document. It equals the explicit composition of the passes it replaces, in ingest (URL fields on) and
// for a merge input (URL fields off).
const CRED_PURL = 'pkg:generic/x@1.0?download_url=https%3A%2F%2Fu%3Ap%40h.example%2Fx.tgz';
const CLEAN_PURL = 'pkg:generic/x@1.0?download_url=https%3A%2F%2Fh.example%2Fx.tgz';

function doc(): any {
    return {
        bomFormat: 'CycloneDX', specVersion: '1.6', version: 1,
        metadata: { component: { type: 'application', name: 'app', 'bom-ref': 'pkg:npm/app@1.0.0' } },
        components: [
            // a purl qualifier login
            { type: 'library', name: 'x', version: '1.0', purl: CRED_PURL, 'bom-ref': CRED_PURL },
            // a twin the strip makes: the same purl without the login, already there
            { type: 'library', name: 'x', version: '1.0', purl: CLEAN_PURL, 'bom-ref': CLEAN_PURL },
            // a login in a URL field
            { type: 'library', name: 'lib', version: '1.0.0', purl: 'pkg:npm/lib@1.0.0', 'bom-ref': 'pkg:npm/lib@1.0.0',
                externalReferences: [{ type: 'vcs', url: 'https://u:p@h.example/lib.git' }],
                // a login in free text
                description: 'mirror at https://u:p@h.example/mirror' }
        ],
        dependencies: [{ ref: 'pkg:npm/app@1.0.0', dependsOn: ['pkg:npm/lib@1.0.0', CRED_PURL, CLEAN_PURL] }]
    };
}

function composed(bom: any, urlFields: boolean): { bom: any, credentials: number } {
    const purls = stripPurlCredentials(bom);
    const fields = urlFields
        ? stripPersonalDataAndLocalPaths(purls.bom, { personalData: false, localPaths: false })
        : { bom: purls.bom, credentials: 0 };
    const texts = stripUrlCredentialsInEveryText(fields.bom);
    const twins = foldStripTwins(texts.bom, unionOf(purls.produced, texts.produced));
    return { bom: twins.bom, credentials: purls.credentials + fields.credentials + texts.credentials };
}

describe('FDAW-583 stripDocumentCredentials', () => {
    it('URL fields on: equals the explicit composition and stripCredentialsForIngest', () => {
        const got = stripDocumentCredentials(doc(), { urlFields: true });
        const want = composed(doc(), true);
        expect(got.bom).toStrictEqual(want.bom);
        expect(got.credentials).toBe(want.credentials);
        expect(got.credentials).toBeGreaterThan(0);
        expect(JSON.stringify(got.bom)).not.toContain('u:p@');
        expect(JSON.stringify(got.bom)).not.toContain('u%3Ap%40');
        const ingest = stripCredentialsForIngest(doc());
        expect(ingest.bom).toStrictEqual(got.bom);
        expect(ingest.removed).toBe(got.credentials);
    });

    it('the twin the strip makes is folded: one component per bom-ref', () => {
        const got = stripDocumentCredentials(doc(), { urlFields: true });
        const refs = got.bom.components.map((c: any) => c['bom-ref']);
        expect(new Set(refs).size).toBe(refs.length);
        expect(refs.filter((r: string) => r === CLEAN_PURL)).toHaveLength(1);
    });

    it('URL fields off: equals the composition without the URL-fields pass', () => {
        const got = stripDocumentCredentials(doc(), { urlFields: false });
        const want = composed(doc(), false);
        expect(got.bom).toStrictEqual(want.bom);
        expect(got.credentials).toBe(want.credentials);
        expect(got.credentials).toBeGreaterThan(0);
    });

    it.each([true, false])('nothing to strip (urlFields %s): the same instance with 0', (urlFields) => {
        const clean = { bomFormat: 'CycloneDX', specVersion: '1.6', components: [
            { type: 'library', name: 'lib', version: '1.0.0', purl: 'pkg:npm/lib@1.0.0', 'bom-ref': 'pkg:npm/lib@1.0.0',
                externalReferences: [{ type: 'vcs', url: 'https://h.example/lib.git' }] }] };
        const got = stripDocumentCredentials(clean, { urlFields });
        expect(got.bom).toBe(clean);
        expect(got.credentials).toBe(0);
    });
});
