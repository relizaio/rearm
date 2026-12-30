import { describe, it, expect, beforeAll } from 'vitest';
import * as CDX from '@cyclonedx/cyclonedx-library';
import { parseCbom, ParsedCbomDocument, CbomAsset, MAX_CBOM_ASSETS, MAX_ASSET_BOM_REFS } from '../../src/services/cbom/cbomParser';
import { parseBom } from '../../src/services/bom/bomComponentExtractor';
import { CbomAssetType, CbomParseStatus, CbomProducerKind, CbomScope, CbomUsage } from '../../src/types/enums';
import {
    manifest, readFixture, ingested, ingestedFixture, allComponents, allStrings, allKeys, pkcs8Block, privateJwk,
    CDX_OUTSIDE_SECRET, NESTED, TRIVY, CBOMKIT, CDXGEN_BACKEND, CDXGEN_REBOM, CDXGEN_CLI, CDXGEN_CLI_UNFILTERED,
    CURATED_BACKEND, CURATED_REBOM, CURATED_CLI
} from './cbomFixtureSupport';

// CBOM-3 architecture 4.1: parseCbom over the ingested CBOM-1 fixtures and built documents. No database,
// no registry. Secret material is read from the fixtures at run time; no test prints it.

const LITERAL_COUNTS: Record<string, [number, number]> = {
    [NESTED]: [10, 3],
    [TRIVY]: [266, 17],
    [CBOMKIT]: [4, 0],
    [CDXGEN_BACKEND]: [4, 0],
    [CDXGEN_REBOM]: [3, 0],
    [CDXGEN_CLI]: [6, 0],
    [CDXGEN_CLI_UNFILTERED]: [86, 0],
    [CURATED_BACKEND]: [37, 0],
    [CURATED_REBOM]: [16, 0],
    [CURATED_CLI]: [37, 0]
};
const SCANNER_FILES = CDX_OUTSIDE_SECRET.filter((p) => p.startsWith('scanner/'));
const CURATED_USAGES = ['DIRECT', 'LIBRARY', 'SUBPROCESS', 'CONFIG', 'PROTOCOL'];

const docs: Record<string, any> = {};
const parsed: Record<string, ParsedCbomDocument> = {};

beforeAll(async () => {
    for (const f of CDX_OUTSIDE_SECRET) {
        docs[f] = await ingestedFixture(f);
        parsed[f] = parseCbom(docs[f]);
    }
});

function asset(p: ParsedCbomDocument, key: string): CbomAsset {
    const a = p.assets.find((x) => x.identityKey === key);
    expect(a, `asset ${key}`).toBeDefined();
    return a!;
}

function cryptoComponent(name: string, assetType: string, extra: any = {}): any {
    return { type: 'cryptographic-asset', name, cryptoProperties: { assetType, ...(extra.cryptoProperties ?? {}) }, ...extra.component };
}

function builtDoc(components: any[], extra: any = {}): any {
    return { bomFormat: 'CycloneDX', specVersion: '1.6', version: 1, metadata: { ...(extra.metadata ?? {}) }, components, ...(extra.doc ?? {}) };
}

function usageOfComponent(c: any): string {
    const p = (c.properties ?? []).find((x: any) => x.name === 'reliza:cbom:usage');
    return p ? String(p.value).trim().toUpperCase() : 'UNKNOWN';
}

describe('counts at any depth (4.1 case 1)', () => {
    it('every fixture outside secret/ has the manifest counts and the design literals', () => {
        const withCounts = manifest.files.filter((f: any) => f.counts && !f.path.startsWith('secret/'));
        expect(withCounts.map((f: any) => f.path).sort()).toStrictEqual([...CDX_OUTSIDE_SECRET].sort());
        for (const f of withCounts) {
            const p = parsed[f.path];
            expect(p.status, f.path).toBe(CbomParseStatus.PARSED);
            expect([p.cryptoAssetCount, p.otherComponentCount], f.path).toStrictEqual([f.counts.cryptoAssets, f.counts.otherComponents]);
            expect([p.cryptoAssetCount, p.otherComponentCount], f.path).toStrictEqual(LITERAL_COUNTS[f.path]);
        }
    });
});

describe('same name and version kept through ingest (4.1 case 2, the name_version test)', () => {
    it('the nested sample keeps both RSA 2048 components and parses them as two keys', () => {
        const rsa = allComponents(docs[NESTED]).filter((c) => c.name === 'RSA' && c.version === '2048');
        expect(rsa).toHaveLength(2);
        const keys = parsed[NESTED].assets.map((a) => a.identityKey);
        expect(keys).toContain('algorithm|rsa-pkcs1-1.5-2048|signature');
        expect(keys).toContain('algorithm|rsa-oaep-2048|pke');
    });

    it('two purl-less library components of equal name and version still fold into one (the fix is limited to crypto assets)', async () => {
        const raw = builtDoc([
            { type: 'library', name: 'twin', version: '1.0.0', 'bom-ref': 'twin-a' },
            { type: 'library', name: 'twin', version: '1.0.0', 'bom-ref': 'twin-b' }
        ], { doc: { serialNumber: 'urn:uuid:00000000-0000-4000-8000-0000000003f2' }, metadata: { component: { type: 'application', name: 'twin-root', version: '1.0.0', 'bom-ref': 'twin-root' } } });
        const doc = await ingested(raw);
        expect(allComponents(doc).filter((c) => c.name === 'twin')).toHaveLength(1);
    });
});

describe('nested sample assets (4.1 case 3)', () => {
    it('9 assets, N5 and N7 one AES-256-GCM asset, N4 AES-128-CBC, nothing unresolved', () => {
        const p = parsed[NESTED];
        expect(p.assets).toHaveLength(9);
        expect(p.assetTotal).toBe(9);
        expect(p.assetsTruncated).toBe(false);
        const gcm = asset(p, 'algorithm|aes-256-gcm|ae');
        expect(gcm.componentCount).toBe(2);
        expect(gcm.bomRefs).toStrictEqual(['crypto/algorithm/aes-256-gcm']);
        asset(p, 'algorithm|aes-128-cbc|block-cipher');
        expect(p.unresolvedRefCount).toBe(0);
    });
});

describe('refs resolved (4.1 case 4)', () => {
    const N1 = 'algorithm|rsa-pkcs1-1.5-2048|signature';
    const GCM = 'algorithm|aes-256-gcm|ae';
    const SHA = 'algorithm|sha-256|hash';

    it('material, certificate and protocol refs name the identity keys of their targets', () => {
        const p = parsed[NESTED];
        const material = p.assets.find((a) => a.assetType === CbomAssetType.RELATED_MATERIAL)!;
        expect(material.material!.algorithm).toBe(N1);
        expect(material.material!.securedByAlgorithm).toBe(GCM);
        const cert = p.assets.find((a) => a.assetType === CbomAssetType.CERTIFICATE)!;
        expect(cert.certificate!.signatureAlgorithm).toBe('algorithm|rsa-pkcs1-1.5-sha-256|signature');
        expect(cert.certificate!.subjectPublicKey).toBe(material.identityKey);
        const tls = p.assets.find((a) => a.assetType === CbomAssetType.PROTOCOL)!;
        expect(tls.protocol!.cipherSuites).toHaveLength(1);
        expect(tls.protocol!.cipherSuites[0].algorithms).toStrictEqual([GCM, SHA]);
        expect(tls.protocol!.relatedAssets).toStrictEqual([cert.identityKey]);
    });

    it('with N6 removed the signature algorithm is null and one ref is unresolved (the dependencies entry is not counted)', async () => {
        const raw = readFixture(NESTED);
        raw.components = raw.components.filter((c: any) => c['bom-ref'] !== 'crypto/algorithm/rsa-pkcs1-sha256');
        const p = parseCbom(await ingested(raw));
        const cert = p.assets.find((a) => a.assetType === CbomAssetType.CERTIFICATE)!;
        expect(cert.certificate!.signatureAlgorithm).toBeNull();
        expect(p.unresolvedRefCount).toBe(1);
    });
});

describe('no value, no free text (4.1 case 5)', () => {
    for (const f of ['secret/secret-value.cdx.json', 'secret/go-key-literal.cdx.json']) {
        it(`${f}: no material value in the answer and no value key under a material`, async () => {
            const raw = readFixture(f);
            const values = allComponents(raw)
                .map((c) => c.cryptoProperties?.relatedCryptoMaterialProperties?.value)
                .filter((v) => typeof v === 'string' && v !== '');
            expect(values.length, f).toBeGreaterThan(0);
            const p = parseCbom(await ingested(raw));
            const out = JSON.stringify(p);
            for (const v of values) expect(out.includes(v), `a value of ${f} is in the answer`).toBe(false);
            for (const a of p.assets) {
                if (a.material) expect(Object.keys(a.material), f).not.toContain('value');
            }
        });
    }

    it('nested: no description, no symbol, no additionalContext', () => {
        const out = JSON.stringify(parsed[NESTED]);
        expect(out).not.toContain('free text about');
        expect(out).not.toContain('encrypt');
        expect(out).not.toContain('nameSource');
    });
});

describe('output strings are judged before they are cut or used (4.1 case 6)', () => {
    const REDACTED = '[redacted]';

    function longJwk(): string {
        const jwk = JSON.parse(privateJwk());
        const d = jwk.d;
        let s = JSON.stringify(jwk);
        while (s.length <= 1600) { jwk.d += d; s = JSON.stringify(jwk); }
        return s;
    }

    it('a crypto component named with a PKCS#8 block: rawName and displayName redacted', () => {
        const p = parseCbom(builtDoc([cryptoComponent(pkcs8Block(), 'algorithm')]));
        expect(p.assets[0].rawName).toBe(REDACTED);
        expect(p.assets[0].displayName).toBe(REDACTED);
    });

    it('a private JWK longer than 1024 units in six kinds of output string is redacted everywhere, keys included', () => {
        const jwk = longJwk();
        expect(jwk.length).toBeGreaterThan(1600);
        const doc = builtDoc([
            cryptoComponent(jwk, 'algorithm', {
                component: {
                    'bom-ref': 'alg-1',
                    properties: [{ name: 'cdx:crypto:pqc:class', value: jwk }],
                    evidence: { occurrences: [{ location: jwk, line: 3 }] }
                }
            }),
            cryptoComponent(jwk, 'related-crypto-material', { cryptoProperties: { relatedCryptoMaterialProperties: { type: 'public-key' } } }),
            { type: 'library', name: jwk, components: [cryptoComponent('SHA-256', 'algorithm', { cryptoProperties: { algorithmProperties: { primitive: 'hash' } } })] }
        ], { metadata: { tools: { components: [{ type: 'application', name: jwk, version: '1.0' }] } } });
        const p = parseCbom(doc);

        const alg = p.assets.find((a) => a.assetType === CbomAssetType.ALGORITHM && a.rawName === REDACTED)!;
        expect(alg).toBeDefined();
        expect(alg.displayName).toBe(REDACTED);
        expect(alg.identityKey).toBe('algorithm|[redacted]|');
        expect(alg.toolVerdicts).toStrictEqual([{ name: 'cdx:crypto:pqc:class', value: REDACTED }]);
        expect(alg.occurrences.map((o) => o.location)).toStrictEqual([REDACTED]);
        const material = p.assets.find((a) => a.assetType === CbomAssetType.RELATED_MATERIAL)!;
        expect(material.rawName).toBe(REDACTED);
        expect(material.displayName).toBe(REDACTED);
        expect(material.identityKey.endsWith('|name=[redacted]')).toBe(true);
        expect(p.producers.map((x) => x.name)).toStrictEqual([REDACTED]);
        expect(asset(p, 'algorithm|sha-256|hash').usedBy).toStrictEqual([REDACTED]);

        const out = JSON.stringify(p) + '\n' + allStrings(p).join('\n');
        let leaked = 0;
        for (let i = 0; i + 40 <= jwk.length; i++) if (out.includes(jwk.slice(i, i + 40))) leaked++;
        expect(leaked, 'no 40-unit substring of the built JWK is in the answer').toBe(0);
    });

    it('a PEM block whose header starts at unit 1000 of a 3000-unit name: redacted', () => {
        const block = pkcs8Block();
        let name = 'n'.repeat(1000) + block;
        name += 'n'.repeat(3000 - name.length);
        expect(name.length).toBe(3000);
        const p = parseCbom(builtDoc([cryptoComponent(name, 'algorithm')]));
        expect(p.assets[0].rawName).toBe(REDACTED);
        expect(p.assets[0].identityKey).toBe('algorithm|[redacted]|');
    });

    it('a 70000-unit name that holds no key: redacted', () => {
        const p = parseCbom(builtDoc([cryptoComponent('plain words '.repeat(6000).slice(0, 70000), 'algorithm')]));
        expect(p.assets[0].rawName).toBe(REDACTED);
    });

    it('a 2000-unit ordinary name: cut to 1024, not redacted', () => {
        const name = 'abcdefghij'.repeat(200);
        const p = parseCbom(builtDoc([cryptoComponent(name, 'algorithm')]));
        expect(p.assets[0].rawName).toBe(name.slice(0, 1024));
        expect(p.assets[0].identityKey).toBe(`algorithm|${name.slice(0, 1024)}|`);
    });
});

describe('occurrences and caps (4.1 case 7)', () => {
    it('nested: N1 at src/a.c line 10, the certificate without a line', () => {
        const n1 = asset(parsed[NESTED], 'algorithm|rsa-pkcs1-1.5-2048|signature');
        expect(n1.occurrences).toStrictEqual([{ location: 'src/a.c', line: 10, usage: CbomUsage.UNKNOWN, scope: CbomScope.APPLICATION }]);
        const cert = parsed[NESTED].assets.find((a) => a.assetType === CbomAssetType.CERTIFICATE)!;
        expect(cert.occurrences).toStrictEqual([{ location: 'src/tls/ca.pem', line: null, usage: CbomUsage.UNKNOWN, scope: CbomScope.APPLICATION }]);
    });

    it('every fixture outside secret/: the occurrence totals and lists match the components named by bomRefs', () => {
        for (const f of CDX_OUTSIDE_SECRET) {
            const byRef = new Map<string, any>();
            for (const c of allComponents(docs[f])) if (c.type === 'cryptographic-asset' && c['bom-ref'] && !byRef.has(c['bom-ref'])) byRef.set(c['bom-ref'], c);
            for (const a of parsed[f].assets) {
                const expected = new Set<string>();
                for (const ref of a.bomRefs) {
                    const c = byRef.get(ref);
                    for (const o of c?.evidence?.occurrences ?? []) expected.add(JSON.stringify([o.location, Number.isInteger(o.line) ? o.line : null, usageOfComponent(c)]));
                }
                // All folded components named (componentCount == bomRefs): exact; an asset past the bomRefs cap or
                // with a ref-less component: the named ones are a subset.
                if (a.componentCount === a.bomRefs.length) expect(a.occurrenceTotal, `${f} ${a.identityKey}`).toBe(expected.size);
                else expect(a.occurrenceTotal, `${f} ${a.identityKey}`).toBeGreaterThanOrEqual(expected.size);
                expect(a.occurrences.length, `${f} ${a.identityKey}`).toBe(Math.min(20, a.occurrenceTotal));
                expect(a.occurrencesTruncated, `${f} ${a.identityKey}`).toBe(a.occurrenceTotal > 20);
                if (a.componentCount === a.bomRefs.length) {
                    for (const o of a.occurrences) expect(expected.has(JSON.stringify([o.location, o.line, o.usage])), `${f} ${a.identityKey}`).toBe(true);
                }
            }
        }
        expect(parsed[TRIVY].assets.some((a) => a.bomRefs.length === MAX_ASSET_BOM_REFS && a.componentCount > MAX_ASSET_BOM_REFS)).toBe(true);
    });

    it('25 occurrences on one asset: 20 returned, total 25, truncated', () => {
        const occurrences = Array.from({ length: 25 }, (_, i) => ({ location: `src/f${i}.c`, line: i + 1 }));
        const p = parseCbom(builtDoc([cryptoComponent('SHA-256', 'algorithm', { component: { evidence: { occurrences } } })]));
        expect(p.assets[0].occurrences).toHaveLength(20);
        expect(p.assets[0].occurrenceTotal).toBe(25);
        expect(p.assets[0].occurrencesTruncated).toBe(true);
    });

    it('2001 distinct algorithm names: 2000 assets, assetTotal 2001, truncated, the full count', () => {
        const components = Array.from({ length: 2001 }, (_, i) => cryptoComponent(`FooCipher${i}`, 'algorithm'));
        const p = parseCbom(builtDoc(components));
        expect(p.assets).toHaveLength(MAX_CBOM_ASSETS);
        expect(p.assetTotal).toBe(2001);
        expect(p.assetsTruncated).toBe(true);
        expect(p.cryptoAssetCount).toBe(2001);
        expect(p.assets[0].rawName).toBe('FooCipher0');
    });
});

describe('scope (4.1 case 8)', () => {
    it('Trivy: every asset is TRUST_STORE or OS_PACKAGE_KEY, and both occur', () => {
        for (const a of parsed[TRIVY].assets) expect([CbomScope.TRUST_STORE, CbomScope.OS_PACKAGE_KEY], a.identityKey).toContain(a.scope);
        // Every Trivy component with an apk key location folds into an asset that also sits in a trust store,
        // and TRUST_STORE comes first in an asset's scope (3.5), so both scopes are asserted over the occurrences.
        const occurrenceScopes = new Set(parsed[TRIVY].assets.flatMap((a) => a.occurrences.map((o) => o.scope)));
        expect([...occurrenceScopes].sort()).toStrictEqual([CbomScope.OS_PACKAGE_KEY, CbomScope.TRUST_STORE]);
    });

    const scopeOf = (occurrences: any[], properties: any[] = []) =>
        parseCbom(builtDoc([cryptoComponent('SHA-256', 'algorithm', { component: { properties, evidence: occurrences.length ? { occurrences } : undefined } })])).assets[0].scope;

    it('src/test/ gives TEST; cdx:crypto:testOnly gives TEST; test and application gives APPLICATION; none gives UNKNOWN', () => {
        expect(scopeOf([{ location: 'module\\src\\test\\java\\A.java', line: 1 }])).toBe(CbomScope.TEST);
        expect(scopeOf([{ location: 'src/main/A.java', line: 1 }], [{ name: 'cdx:crypto:testOnly', value: 'true' }])).toBe(CbomScope.TEST);
        expect(scopeOf([{ location: 'pkg/a_test.go', line: 1 }, { location: 'pkg/a.go', line: 2 }])).toBe(CbomScope.APPLICATION);
        expect(scopeOf([])).toBe(CbomScope.UNKNOWN);
    });
});

describe('Trivy through the downgrade (4.1 case 9)', () => {
    it('the ingested document is 1.6 and passes the 1.6 strict validator', async () => {
        expect(docs[TRIVY].specVersion).toBe('1.6');
        const errors = await new CDX.Validation.JsonStrictValidator(CDX.Spec.Version.v1dot6).validate(JSON.stringify(docs[TRIVY]));
        expect(errors).toBeNull();
    });

    it('135 assets (118 certificates, 5 material, 12 algorithms), refs resolved, dates in UTC, no fingerprint or serial', () => {
        const p = parsed[TRIVY];
        expect(p.assets).toHaveLength(135);
        const count = (t: CbomAssetType) => p.assets.filter((a) => a.assetType === t).length;
        expect([count(CbomAssetType.CERTIFICATE), count(CbomAssetType.RELATED_MATERIAL), count(CbomAssetType.ALGORITHM)]).toStrictEqual([118, 5, 12]);
        expect(p.unresolvedRefCount).toBe(0);
        for (const a of p.assets.filter((x) => x.assetType === CbomAssetType.CERTIFICATE)) {
            expect(a.certificate!.signatureAlgorithm, a.identityKey).not.toBeNull();
            expect(a.certificate!.subjectPublicKey, a.identityKey).not.toBeNull();
            expect(a.certificate!.notValidBefore!.endsWith('Z')).toBe(true);
            expect(a.certificate!.notValidAfter!.endsWith('Z')).toBe(true);
        }
        expect(p.assets.filter((a) => a.displayName === 'RSA-4096 public key')).toHaveLength(1);
        const keys = allKeys(p);
        expect(keys).not.toContain('fingerprint');
        expect(keys).not.toContain('serialNumber');
    });
});

describe('producers (4.1 case 10)', () => {
    it('cdxgen backend: mvn then cdxgen, rebom left out, SCANNER', () => {
        expect(parsed[CDXGEN_BACKEND].producers).toStrictEqual([{ name: 'mvn', version: '3.9.16' }, { name: 'cdxgen', version: '13.12.0' }]);
        expect(parsed[CDXGEN_BACKEND].producerKind).toBe(CbomProducerKind.SCANNER);
    });

    it('cbomkit (services form): CBOMkit and Sonar Cryptography Plugin, SCANNER', () => {
        expect(parsed[CBOMKIT].producers.map((x) => x.name)).toStrictEqual(['CBOMkit', 'Sonar Cryptography Plugin']);
        expect(parsed[CBOMKIT].producerKind).toBe(CbomProducerKind.SCANNER);
    });

    it('curated: no producers, CURATED; nested: UPLOADED; curated with a cdxgen tool entry: MIXED', async () => {
        for (const f of [CURATED_BACKEND, CURATED_REBOM, CURATED_CLI]) {
            expect(parsed[f].producers, f).toStrictEqual([]);
            expect(parsed[f].producerKind, f).toBe(CbomProducerKind.CURATED);
        }
        expect(parsed[NESTED].producerKind).toBe(CbomProducerKind.UPLOADED);
        const raw = readFixture(CURATED_BACKEND);
        raw.metadata.tools = { components: [{ type: 'application', name: 'cdxgen', version: '13.12.0' }] };
        expect(parseCbom(await ingested(raw)).producerKind).toBe(CbomProducerKind.MIXED);
    });
});

describe('usage and curated folding (4.1 case 11)', () => {
    it('curated files: 28, 11 and 27 assets, usages from the five curated values', () => {
        expect([CURATED_BACKEND, CURATED_REBOM, CURATED_CLI].map((f) => parsed[f].assets.length)).toStrictEqual([28, 11, 27]);
        for (const f of [CURATED_BACKEND, CURATED_REBOM, CURATED_CLI]) {
            for (const a of parsed[f].assets) {
                expect(a.usages.length, `${f} ${a.identityKey}`).toBeGreaterThan(0);
                for (const u of a.usages) expect(CURATED_USAGES, `${f} ${a.identityKey}`).toContain(u);
            }
        }
    });

    it('backend CSPRNG: three components, three bomRefs, three usages, each occurrence with its component usage', () => {
        const csprng = asset(parsed[CURATED_BACKEND], 'algorithm|csprng|drbg');
        expect(csprng.componentCount).toBe(3);
        expect(csprng.bomRefs).toHaveLength(3);
        expect(csprng.usages).toHaveLength(3);
        const comps = allComponents(docs[CURATED_BACKEND]).filter((c) => csprng.bomRefs.includes(c['bom-ref']));
        expect(csprng.occurrences.length).toBeGreaterThan(0);
        for (const o of csprng.occurrences) {
            const holder = comps.find((c) => (c.evidence?.occurrences ?? []).some((x: any) => x.location === o.location && (x.line ?? null) === o.line && usageOfComponent(c) === o.usage));
            expect(holder, JSON.stringify(o)).toBeDefined();
        }
    });

    it('scanner fixtures: every usage UNKNOWN', () => {
        for (const f of SCANNER_FILES) for (const a of parsed[f].assets) expect(a.usages, `${f} ${a.identityKey}`).toStrictEqual([CbomUsage.UNKNOWN]);
    });
});

describe('tool verdicts (4.1 case 12)', () => {
    it('nested: the R6 properties on N1, N8 and the AES-256-GCM asset, nothing else', () => {
        const p = parsed[NESTED];
        expect(asset(p, 'algorithm|rsa-pkcs1-1.5-2048|signature').toolVerdicts.map((v) => v.name))
            .toStrictEqual(['cdx:crypto:pqc:class', 'cdx:crypto:pqc:deprecatedAfter', 'cdx:crypto:pqc:disallowedAfter', 'cdx:crypto:cnsa:status']);
        expect(asset(p, 'algorithm|sha-256|hash').toolVerdicts).toStrictEqual([{ name: 'cdx:golem:crypto:strength', value: 'strong' }]);
        expect(asset(p, 'algorithm|aes-256-gcm|ae').toolVerdicts).toStrictEqual([{ name: 'cdx:crypto:agility:callSites', value: '1' }]);
        const names = new Set(p.assets.flatMap((a) => a.toolVerdicts.map((v) => v.name)));
        expect(names.size).toBe(6);
    });

    it('scanner fixtures: no tool verdicts', () => {
        for (const f of SCANNER_FILES) for (const a of parsed[f].assets) expect(a.toolVerdicts, f).toStrictEqual([]);
    });
});

describe('unsupported spec and bad shapes (4.1 case 13)', () => {
    it('specVersion 2.0: UNSUPPORTED_SPEC, zero counts, no assets', () => {
        const p = parseCbom({ ...builtDoc([cryptoComponent('SHA-256', 'algorithm')]), specVersion: '2.0' });
        expect(p.status).toBe(CbomParseStatus.UNSUPPORTED_SPEC);
        expect([p.cryptoAssetCount, p.otherComponentCount, p.assetTotal, p.assets.length]).toStrictEqual([0, 0, 0, 0]);
    });

    it('null, {} and wrong-typed components do not throw; a crypto component without cryptoProperties is UNKNOWN', () => {
        expect(() => parseCbom(null)).not.toThrow();
        expect(() => parseCbom({})).not.toThrow();
        const p = parseCbom(builtDoc(['a string', 42, { type: 'cryptographic-asset', name: 'bare' }] as any[]));
        expect(p.cryptoAssetCount).toBe(1);
        expect(p.otherComponentCount).toBe(0);
        expect(p.assets).toHaveLength(1);
        expect(p.assets[0].assetType).toBe(CbomAssetType.UNKNOWN);
        expect(p.assets[0].identityKey).toBe('unknown|bare');
    });
});

describe('software SBOM with crypto (4.1 case 14)', () => {
    it('50 libraries with purls and 2 crypto assets: counts 2 and 50; parseBom returns the 50 libraries only', () => {
        const libs = Array.from({ length: 50 }, (_, i) => ({ type: 'library', name: `lib${i}`, version: '1.0.0', purl: `pkg:npm/lib${i}@1.0.0`, 'bom-ref': `pkg:npm/lib${i}@1.0.0` }));
        const doc = builtDoc([...libs, cryptoComponent('SHA-256', 'algorithm'), cryptoComponent('AES-256-GCM', 'algorithm')]);
        const p = parseCbom(doc);
        expect([p.cryptoAssetCount, p.otherComponentCount]).toStrictEqual([2, 50]);
        expect(p.assets).toHaveLength(2);
        const sbom = parseBom(doc);
        expect(sbom.components).toHaveLength(50);
        expect(sbom.components.some((c) => c.name === 'SHA-256' || c.name === 'AES-256-GCM')).toBe(false);
    });
});

describe('parseBom unchanged (4.1 case 15)', () => {
    it('Trivy 17 and 24, nested 2 and 1, curated backend 1 and 0', () => {
        const counts = (f: string) => { const b = parseBom(docs[f]); return [b.components.length, b.dependencies.length]; };
        expect(counts(TRIVY)).toStrictEqual([17, 24]);
        expect(counts(NESTED)).toStrictEqual([2, 1]);
        expect(counts(CURATED_BACKEND)).toStrictEqual([1, 0]);
    });
});
