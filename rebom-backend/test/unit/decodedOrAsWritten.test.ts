import { describe, it, expect } from 'vitest';
import { computeRootDepIndex, decodedOrAsWritten } from '../../src/services/bom/bomProcessingService';

/** A reference of an SBOM is free text: it is decoded when it is percent-encoded, else taken whole as written. */
describe('decodedOrAsWritten', () => {
    it.each([
        ['a%20b', 'a b'],
        ['100%25', '100%'],
        ['%C3%A9', '\u00e9'],
        ['a+b', 'a+b'],
        ['plain', 'plain'],
        ['', ''],
        ['\ud800', '\ud800'],
    ])('decodes %j to %j', (text, decoded) => {
        expect(decodedOrAsWritten(text)).toBe(decoded);
    });

    it.each(['%', '100%', '%2', '%zz', '%C3', 'a%20b%', '%\ud800'])('gives %j back whole', (text) => {
        expect(decodedOrAsWritten(text)).toBe(text);
    });
});

describe('computeRootDepIndex with a reference that is not percent-encoded', () => {
    const index = (root: string, ...refs: string[]) =>
        computeRootDepIndex({ metadata: { component: { 'bom-ref': root } }, dependencies: refs.map((ref) => ({ ref })) });

    it.each<[string, string[], number]>([
        ['x%', ['lib', 'x%'], 1],
        ['x%', ['x%25', 'x%'], 1],
        ['x%', ['lib', 'x%25'], 1],
        ['x%25', ['lib-50%', 'x%'], 1],
        ['a b', ['lib-50%', 'a%20b'], 1],
        ['x%@1', ['lib', 'x%'], 1],
        ['x%', ['lib', 'y%'], -1],
        ['a%20b%', ['a b%', 'a%20b%25x'], -1],
    ])('root %j, entries %j: %i', (root, refs, expected) => {
        expect(index(root, ...refs)).toBe(expected);
    });
});
