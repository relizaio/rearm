import { describe, it, expect } from 'vitest';
import { readFileSync } from 'fs';
import { join } from 'path';
import {
    stripCredentialText, stripCredentialsInEveryString, stripPurlQualifierCredentials, stripUrlCredentials
} from '../../src/services/bom/urlCredentials';

// FDAW-499 a (FDAW-499 ARCHITECTURE round 4, 3.1; tests 1 and 2): the S10 rule on every string of an SPDX
// document before it is converted. The planted marker is s3cretH (the harness's plantedSpdx); kept values hold
// keptuser and no s3cret marker.
const FIXTURES = join(__dirname, '..', 'fixtures');
const read = (name: string) => JSON.parse(readFileSync(join(FIXTURES, 'spdx-input-strip', name), 'utf8'));
const zlib = (doc: any) => doc.packages.find((p: any) => p.name === 'zlib');
const purlRef = (p: any) => p.externalRefs.find((e: any) => e.referenceType === 'purl');

describe('FDAW-499 a test 1: stripCredentialsInEveryString', () => {
    it('the planted SPDX loses its repository_url login, count 1, the input left as it was', () => {
        const planted = read('spdx-sample-planted.json');
        const before = JSON.parse(JSON.stringify(planted));

        const { value, count } = stripCredentialsInEveryString(planted);

        expect(count).toBe(1);
        expect(purlRef(zlib(value)).referenceLocator).toBe('pkg:oci/n@1.0.0?repository_url=ghcr.io/ns');
        expect(JSON.stringify(value)).not.toContain('s3cretH');
        expect(planted).toStrictEqual(before);
        expect(JSON.stringify(planted)).toContain('u:s3cretH@ghcr.io/ns');
    });

    it('copies only the path that changed: an untouched package is the same instance', () => {
        const planted = read('spdx-sample-planted.json');

        const { value } = stripCredentialsInEveryString(planted);

        expect(value).not.toBe(planted);
        expect(value.packages).not.toBe(planted.packages);
        expect(zlib(value)).not.toBe(zlib(planted));
        expect(value.packages[0]).toBe(planted.packages[0]);
        expect(value.relationships).toBe(planted.relationships);
        expect(value.creationInfo).toBe(planted.creationInfo);
    });

    it('the clean sample comes back as the input itself, count 0', () => {
        const clean = read('spdx-sample-clean.json');

        const result = stripCredentialsInEveryString(clean);

        expect(result.value).toBe(clean);
        expect(result.count).toBe(0);
    });

    it('kept (3.4 kept list): a scheme-less login in a qualifier other than the three URL qualifiers is unchanged, count 0', () => {
        // The child a record entry keeps a scheme-less login in any purl qualifier other than repository_url,
        // download_url and vcs_url (FDAW-472 3.1, FDAW-512 REQ-512-2); such a login can still reach group (3.4).
        const doc = { packages: [{ name: 'x', externalRefs: [{ referenceCategory: 'PACKAGE-MANAGER', referenceType: 'purl',
            referenceLocator: 'pkg:oci/x@1.0.0?foo=keptuser:keptpw@ghcr.io/ns' }] }] };

        const result = stripCredentialsInEveryString(doc);

        expect(result.value).toBe(doc);
        expect(result.count).toBe(0);
        expect(result.value.packages[0].externalRefs[0].referenceLocator).toBe('pkg:oci/x@1.0.0?foo=keptuser:keptpw@ghcr.io/ns');
    });

    it('a scheme URL login in downloadLocation is removed and the rest of the URL kept', () => {
        const doc = { packages: [{ name: 'x', downloadLocation: 'https://u:s3cretH@host/x', versionInfo: '1' }] };

        const { value, count } = stripCredentialsInEveryString(doc);

        expect(count).toBe(1);
        expect(value.packages[0].downloadLocation).toBe('https://host/x');
        expect(value.packages[0].versionInfo).toBe('1');
    });

    it('never edits an object key, even one that holds a login', () => {
        const doc = { annotations: { 'https://u:s3cretH@host/k': 'https://u:s3cretH@host/v' } };

        const { value, count } = stripCredentialsInEveryString(doc);

        expect(count).toBe(1);
        expect(Object.keys(value.annotations)).toStrictEqual(['https://u:s3cretH@host/k']);
        expect(value.annotations['https://u:s3cretH@host/k']).toBe('https://host/v');
    });

    it('counts one per string value edited, at any depth and in arrays, and leaves non-strings as they are', () => {
        const doc = { a: ['https://u:s3cretH@h1/x', 'clean', 7, null, true, { b: 'see https://u:s3cretH@h2/y' }],
            c: 'pkg:generic/f@1?download_url=s3cretH@host:8080/f' };

        const { value, count } = stripCredentialsInEveryString(doc);

        expect(count).toBe(3);
        expect(value).toStrictEqual({ a: ['https://h1/x', 'clean', 7, null, true, { b: 'see https://h2/y' }],
            c: 'pkg:generic/f@1?download_url=host:8080/f' });
    });

    it('a scalar or empty input is returned as it is', () => {
        expect(stripCredentialsInEveryString(null)).toStrictEqual({ value: null, count: 0 });
        expect(stripCredentialsInEveryString(undefined)).toStrictEqual({ value: undefined, count: 0 });
        expect(stripCredentialsInEveryString(5)).toStrictEqual({ value: 5, count: 0 });
        expect(stripCredentialsInEveryString('https://u:s3cretH@h/x')).toStrictEqual({ value: 'https://h/x', count: 1 });
    });
});

describe('FDAW-583 3.9 (a): the onEdited callback of stripCredentialsInEveryString', () => {
    it('is called once per edited value with its new text, never for an unchanged value', () => {
        const doc = { a: ['https://u:s3cretH@h1/x', 'clean', 'https://h3/z'], b: { c: 'see https://u:s3cretH@h2/y' }, d: 7 };
        const seen: string[] = [];

        const { value, count } = stripCredentialsInEveryString(doc, (next) => seen.push(next));

        expect(count).toBe(2);
        expect(seen).toStrictEqual(['https://h1/x', 'see https://h2/y']);
        expect(value).toStrictEqual(stripCredentialsInEveryString(doc).value);
    });

    it('is never called when nothing changes, and the input comes back as it is', () => {
        const doc = { a: ['clean', 'https://h/x'], b: { c: 'pkg:npm/lib@1.0.0' } };
        const seen: string[] = [];

        const result = stripCredentialsInEveryString(doc, (next) => seen.push(next));

        expect(seen).toStrictEqual([]);
        expect(result).toStrictEqual({ value: doc, count: 0 });
        expect(result.value).toBe(doc);
    });

    it('gives the same result with and without the callback', () => {
        const doc = { packages: [{ downloadLocation: 'https://u:s3cretH@host/x' }], c: 'pkg:generic/f@1?download_url=s3cretH@host:8080/f' };

        const withCallback = stripCredentialsInEveryString(doc, () => undefined);
        const without = stripCredentialsInEveryString(doc);

        expect(withCallback).toStrictEqual(without);
    });
});

describe('FDAW-499 a test 2: stripCredentialText is the per-string rule stripUrlCredentialsInEveryText applied inline', () => {
    type Row = { in: string, out: string };
    const vectors: { purl: Row[], url: Row[] } = JSON.parse(readFileSync(join(FIXTURES, 's10-vectors.json'), 'utf8'));
    const inline = (value: string) => value.startsWith('pkg:') ? stripPurlQualifierCredentials(value) : stripUrlCredentials(value);

    it('gives the old inline result on every pkg: row and text row of s10-vectors.json, in and out', () => {
        const values = [...vectors.purl, ...vectors.url].flatMap((r) => [r.in, r.out]);
        expect(vectors.purl.length).toBeGreaterThan(0);
        expect(vectors.url.length).toBeGreaterThan(0);
        for (const v of values) expect(stripCredentialText(v), v).toBe(inline(v));
    });

    it('returns the same string when nothing changes', () => {
        for (const r of [...vectors.purl, ...vectors.url].filter((r) => r.in === r.out)) {
            expect(stripCredentialText(r.in)).toBe(r.in);
        }
    });
});
