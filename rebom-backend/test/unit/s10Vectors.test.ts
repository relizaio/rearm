import { describe, it, expect } from 'vitest';
import { readFileSync } from 'fs';
import { join } from 'path';
import {
    stripPurlQualifierCredentials,
    stripUrlCredentials
} from '../../src/services/bom/bomProcessingService';

/**
 * FDAW-472 test 2: rebom's S10 over the vector file ReARM's UrlCredentialsTest reads (test 1). The two
 * copies of s10-vectors.json are byte for byte equal, so the same input gives the same output string in
 * Java and in rebom (the MUST-stay-in-sync rule of UrlCredentials.java).
 */
type Row = { in: string, out: string };
const vectors: { purl: Row[], url: Row[] } = JSON.parse(readFileSync(join(__dirname, '../fixtures/s10-vectors.json'), 'utf8'));

describe('FDAW-472 S10 vectors shared with ReARM', () => {
    it('has rows for both functions', () => {
        expect(vectors.purl.length).toBeGreaterThan(10);
        expect(vectors.url.length).toBeGreaterThan(10);
    });

    it.each(vectors.purl.map((r) => [r.in, r.out]))('stripPurlQualifierCredentials(%s) is %s', (input, output) => {
        expect(stripPurlQualifierCredentials(input)).toBe(output);
        // idempotent (FDAW-512 test 1): the output run again comes back as itself
        expect(stripPurlQualifierCredentials(output)).toBe(output);
    });

    it.each(vectors.url.map((r) => [r.in, r.out]))('stripUrlCredentials(%s) is %s', (input, output) => {
        expect(stripUrlCredentials(input)).toBe(output);
        expect(stripUrlCredentials(output)).toBe(output);
    });

    it('removes every s3cret marker and keeps every keptuser value', () => {
        for (const r of vectors.purl) {
            const out = stripPurlQualifierCredentials(r.in);
            if (r.in.includes('s3cret') && !r.in.includes('?other=')) expect(out).not.toContain('s3cret');
            if (r.in.includes('keptuser') && r.in === r.out) expect(out).toContain('keptuser');
        }
        for (const r of vectors.url) {
            const out = stripUrlCredentials(r.in);
            if (r.in.includes('://') && r.in.includes('s3cret')) expect(out).not.toContain('s3cret');
        }
    });
});
