import { describe, it, expect } from 'vitest';
import { findSecretMaterial, isPemPrivateKey, isJwkPrivate, safeText, REDACTED } from '../../src/services/cbom/secretMaterial';
import { CbomSecretRule } from '../../src/types/enums';
import { manifest, readFixture, JSON_FIXTURES, pkcs8Block, privateJwk, pemBodyLines } from './cbomFixtureSupport';

// CBOM-3 architecture 4.3: the rebom side of the one definition of secret material, against the shared
// secretCases of the CBOM-1 manifest in both directions, the rule edges and the bounded PEM scan. All key
// material is read from the fixtures (generated test keys); assertions are on pointers and rules only.

function cdx(components: any[]): any {
    return { bomFormat: 'CycloneDX', specVersion: '1.6', version: 1, components };
}

function material(type: unknown, value: unknown): any {
    const m: any = { type };
    if (value !== undefined) m.value = value;
    return { type: 'cryptographic-asset', name: 'm', cryptoProperties: { assetType: 'related-crypto-material', relatedCryptoMaterialProperties: m } };
}

const VALUE_POINTER = '/components/0/cryptoProperties/relatedCryptoMaterialProperties/value';

function pemWithBody(body: string, label = 'PRIVATE KEY'): string {
    return `-----BEGIN ${label}-----\n${body}\n-----END ${label}-----\n`;
}

describe('the shared cases, both directions (4.3 case 1)', () => {
    const cases: any[] = manifest.secretCases;

    for (const c of cases) {
        it(`${c.path} (${c.expected})`, () => {
            const found = findSecretMaterial(readFixture(c.path));
            expect(found).toStrictEqual(c.paths.map((p: any) => ({ pointer: p.pointer, rule: p.rule })));
        });
    }

    it('every other fixture has no secret material', () => {
        const listed = new Set(cases.map((c) => c.path));
        const others = JSON_FIXTURES.filter((p) => !listed.has(p));
        expect(others).toHaveLength(JSON_FIXTURES.length - cases.length);
        expect(others.length).toBeGreaterThan(0);
        for (const p of others) expect(findSecretMaterial(readFixture(p)), p).toStrictEqual([]);
    });
});

describe('rule edges (4.3 case 2)', () => {
    const block = pkcs8Block();
    const body = pemBodyLines(block)[0];

    it('a private-key whose value is a PEM block is one TYPE_VALUE entry', () => {
        expect(findSecretMaterial(cdx([material('private-key', block)]))).toStrictEqual([{ pointer: VALUE_POINTER, rule: CbomSecretRule.TYPE_VALUE }]);
    });

    it('type is compared trimmed and in lower case, including U+00A0 and U+FEFF', () => {
        expect(findSecretMaterial(cdx([material('Private-Key ', 'TESTONLY-x')]))).toHaveLength(1);
        expect(findSecretMaterial(cdx([material('\u00A0private-key\uFEFF', 'TESTONLY-x')]))).toHaveLength(1);
    });

    it('an empty or null value is not secret; 0 and false are', () => {
        expect(findSecretMaterial(cdx([material('private-key', '')]))).toStrictEqual([]);
        expect(findSecretMaterial(cdx([material('private-key', null)]))).toStrictEqual([]);
        expect(findSecretMaterial(cdx([material('private-key', undefined)]))).toStrictEqual([]);
        expect(findSecretMaterial(cdx([material('seed', 0)]))).toStrictEqual([{ pointer: VALUE_POINTER, rule: CbomSecretRule.TYPE_VALUE }]);
        expect(findSecretMaterial(cdx([material('token', false)]))).toStrictEqual([{ pointer: VALUE_POINTER, rule: CbomSecretRule.TYPE_VALUE }]);
    });

    it('a public-key with a plain value is not secret', () => {
        expect(findSecretMaterial(cdx([material('public-key', body)]))).toStrictEqual([]);
    });

    it('a header with 39 base64 characters is not a hit; with 40 it is', () => {
        expect(body.length).toBeGreaterThanOrEqual(40);
        expect(isPemPrivateKey(pemWithBody(body.slice(0, 39)))).toBe(false);
        expect(isPemPrivateKey(pemWithBody(body.slice(0, 40)))).toBe(true);
    });

    it('an ENCRYPTED PRIVATE KEY block is a hit; labels with a digit or a lower-case word are not headers', () => {
        expect(isPemPrivateKey(pemWithBody(body, 'ENCRYPTED PRIVATE KEY'))).toBe(true);
        expect(isPemPrivateKey(pemWithBody(body, 'RSA2 PRIVATE KEY'))).toBe(false);
        expect(isPemPrivateKey(pemWithBody(body, 'Rsa PRIVATE KEY'))).toBe(false);
        expect(isPemPrivateKey(pemWithBody(body, 'PUBLIC KEY'))).toBe(false);
    });

    it('a JWK Set with one private key is a hit; d without kty is not; a JWK followed by a second value is not', () => {
        const jwk = JSON.parse(privateJwk());
        const pub = { ...jwk };
        delete pub.d;
        expect(isJwkPrivate(JSON.stringify({ keys: [pub, jwk] }))).toBe(true);
        expect(isJwkPrivate(JSON.stringify({ keys: [pub] }))).toBe(false);
        const noKty = { ...jwk };
        delete noKty.kty;
        expect(isJwkPrivate(JSON.stringify(noKty))).toBe(false);
        expect(isJwkPrivate(privateJwk() + ' {}')).toBe(false);
        expect(isJwkPrivate('  ' + privateJwk() + '\n')).toBe(true);
    });

    it('a pointer through a key holding / and ~ is escaped', () => {
        const doc = cdx([{ type: 'library', name: 'l', 'a/b~c': block }]);
        expect(findSecretMaterial(doc)).toStrictEqual([{ pointer: '/components/0/a~1b~0c', rule: CbomSecretRule.PEM_PRIVATE_KEY }]);
    });

    it('a document that is not CycloneDX gives no hits', () => {
        expect(findSecretMaterial({ components: [material('private-key', block)] })).toStrictEqual([]);
        expect(findSecretMaterial({ bomFormat: 'cyclonedx', components: [material('private-key', block)] })).toStrictEqual([]);
        expect(findSecretMaterial({ specFormat: 'CycloneDX', components: [material('private-key', block)] })).toHaveLength(1);
    });

    it('safeText: PEM, JWK and strings over 65536 units are redacted; others are kept', () => {
        expect(safeText(block)).toBe(REDACTED);
        expect(safeText(privateJwk())).toBe(REDACTED);
        expect(safeText('x'.repeat(65537))).toBe(REDACTED);
        expect(safeText('x'.repeat(65536))).toBe('x'.repeat(65536));
        expect(safeText('SHA-256')).toBe('SHA-256');
    });
});

describe('bounded work (4.3 case 3)', () => {
    const header = '-----BEGIN PRIVATE KEY-----';
    const repeated = header.repeat(Math.ceil((2 * 1024 * 1024) / header.length));

    it('2 MB of headers without bodies: no hit, under a second', () => {
        const t0 = Date.now();
        expect(isPemPrivateKey(repeated)).toBe(false);
        expect(Date.now() - t0).toBeLessThan(1000);
    });

    it('the same with one 40-character base64 run after the last header: a hit, under a second', () => {
        const body = pemBodyLines(pkcs8Block())[0].slice(0, 40);
        const t0 = Date.now();
        expect(isPemPrivateKey(repeated + body)).toBe(true);
        expect(Date.now() - t0).toBeLessThan(1000);
    });
});
