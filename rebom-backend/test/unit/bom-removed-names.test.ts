import { describe, it, expect } from 'vitest';
import {
    dropExcludedAndDevComponents,
    settleRemoved,
    wellFormedField,
    cutField,
    removedText,
    REMOVED_NAMES_CAP,
    REMOVED_FIELD_CAP,
    REMOVED_BYTES_CAP,
    RemovedComponent
} from '../../src/services/bom/bomProcessingService';

/**
 * FDAW-369 T-1, T-2 (architecture 3.1): the dev and excluded-scope filter names every node it counts,
 * and settleRemoved cleans, cuts, de-duplicates, sorts and caps the lists. Only es2021 calls (F-12).
 */

const DEV = [{ name: 'cdx:npm:package:development', value: 'true' }];
const EMOJI = String.fromCodePoint(0x1F600);
const LONE_HIGH = String.fromCharCode(0xD83D);
const NUL = String.fromCharCode(0);
const FFFD = String.fromCharCode(0xFFFD);

/** True when the string holds a lone surrogate or U+0000 (es2021: no isWellFormed). */
function illFormed(s: string): boolean {
    for (let i = 0; i < s.length; i++) {
        const c = s.charCodeAt(i);
        if (c === 0) return true;
        if (c >= 0xD800 && c <= 0xDBFF) {
            const d = i + 1 < s.length ? s.charCodeAt(i + 1) : 0;
            if (d >= 0xDC00 && d <= 0xDFFF) { i++; continue; }
            return true;
        }
        if (c >= 0xDC00 && c <= 0xDFFF) return true;
    }
    return false;
}

/** JSON.stringify of a field holds no escape of a surrogate code unit and none of U+0000. */
function jsonEscapeFree(s: string): boolean {
    return !/\\u(d[89a-f][0-9a-f]{2}|0000)/i.test(JSON.stringify(s));
}

describe('dropExcludedAndDevComponents names what it counts (FDAW-369 T-1)', () => {
    const bom = {
        metadata: { component: { name: 'root', version: '1.0.0', 'bom-ref': 'root' } },
        components: [
            {
                type: 'library', group: 'org.ex', name: 'excluded-parent', version: '1.0', scope: 'excluded', 'bom-ref': 'ep',
                components: [{ type: 'library', name: 'nested-dev', version: '2.0', properties: DEV, 'bom-ref': 'nd' }]
            },
            { type: 'library', name: 'dev-tool', version: '3.0', properties: DEV, 'bom-ref': 'dt' },
            { type: 'library', name: 'opt', version: '4.0', scope: 'optional', 'bom-ref': 'op' },
            { type: 'library', properties: DEV },
            { type: 'library', name: 'cred', version: '5.0', properties: DEV, purl: 'pkg:npm/cred@5.0?repository_url=https://u:p@h/x', 'bom-ref': 'cr' },
            { type: 'library', name: 'kept', version: '6.0', 'bom-ref': 'kp' }
        ]
    };

    it('lists one entry per node counted, under the rule of the counts, nested nodes under the parent', () => {
        const result = dropExcludedAndDevComponents(bom, { dropOptional: true });
        expect(result.removed.excluded).toStrictEqual([
            { group: 'org.ex', name: 'excluded-parent', version: '1.0' },
            { name: 'nested-dev', version: '2.0' }
        ]);
        expect(result.removed.dev).toStrictEqual([
            { name: 'dev-tool', version: '3.0' },
            {},
            { name: 'cred', version: '5.0', purl: 'pkg:npm/cred@5.0?repository_url=https://h/x' }
        ]);
        expect(result.removed.optional).toStrictEqual([{ name: 'opt', version: '4.0' }]);
        expect(result.removed.excluded).toHaveLength(result.excludedScopeDropped);
        expect(result.removed.dev).toHaveLength(result.devExcluded);
        expect(result.removed.optional).toHaveLength(result.optionalExcluded);
    });

    it('leaves the credential userinfo out of a stored purl', () => {
        const purls = dropExcludedAndDevComponents(bom, { dropOptional: true }).removed.dev.map(c => c.purl).filter(Boolean);
        expect(purls.join(' ')).not.toContain('u:p@');
    });

    it('empty lists when nothing is dropped; the optional rule only with dropOptional', () => {
        const keep = { components: [{ name: 'kept', version: '1' }] };
        expect(dropExcludedAndDevComponents(keep, { dropOptional: true }).removed).toStrictEqual({ excluded: [], dev: [], optional: [] });
        expect(dropExcludedAndDevComponents(bom, { dropOptional: false }).removed.optional).toStrictEqual([]);
        expect(dropExcludedAndDevComponents(bom, { dropOptional: true, dropExcluded: false }).removed.excluded).toStrictEqual([]);
    });
});

describe('settleRemoved (FDAW-369 T-2)', () => {
    it('distinct by text and purl, sorted by text then purl, groups first', () => {
        const out = settleRemoved([
            [{ name: 'b', version: '1' }, { group: 'g', name: 'a', version: '1' }, { name: 'a', version: '1', purl: 'pkg:npm/a@1?z' }],
            [{ name: 'b', version: '1' }, { name: 'a', version: '1', purl: 'pkg:npm/a@1' }, { name: 'a', version: '1', purl: 'pkg:npm/a@1?z' }]
        ], false);
        expect(out).toStrictEqual({
            components: [
                { name: 'a', version: '1', purl: 'pkg:npm/a@1' },
                { name: 'a', version: '1', purl: 'pkg:npm/a@1?z' },
                { name: 'b', version: '1' },
                { group: 'g', name: 'a', version: '1' }
            ],
            truncated: false
        });
        expect(out.components.map(removedText)).toStrictEqual(['a 1', 'a 1', 'b 1', 'g/a 1']);
    });

    it('cuts a long name to the field cap and leaves a long purl out', () => {
        const out = settleRemoved([[{ name: 'n'.repeat(1000), version: '1', purl: 'pkg:npm/' + 'p'.repeat(2000) }]], false);
        expect(out.components).toHaveLength(1);
        expect(out.components[0].name).toBe('n'.repeat(REMOVED_FIELD_CAP));
        expect(out.components[0]).not.toHaveProperty('purl');
        expect(out.truncated).toBe(false);
    });

    it('keeps the first 500 of 600 distinct and is truncated', () => {
        const all: RemovedComponent[] = [];
        for (let i = 0; i < 600; i++) all.push({ name: 'c' + String(i).padStart(3, '0'), version: '1' });
        const out = settleRemoved([all.slice().reverse()], false);
        expect(out.components).toHaveLength(REMOVED_NAMES_CAP);
        expect(out.components[0].name).toBe('c000');
        expect(out.components[499].name).toBe('c499');
        expect(out.truncated).toBe(true);
    });

    it('stops at the last entry whose running byte total fits the byte cap', () => {
        const all: RemovedComponent[] = [];
        for (let i = 0; i < 300; i++) all.push({ name: String(i).padStart(3, '0') + 'x'.repeat(250), version: 'v'.repeat(250), purl: 'pkg:x/' + 'y'.repeat(60) + i });
        const size = (c: RemovedComponent) => Buffer.byteLength(JSON.stringify(c), 'utf8') + 1;
        const out = settleRemoved([all], false);
        const total = out.components.reduce((s, c) => s + size(c), 0);
        expect(out.components.length).toBeLessThan(300);
        expect(total).toBeLessThanOrEqual(REMOVED_BYTES_CAP);
        expect(total + size(all[out.components.length])).toBeGreaterThan(REMOVED_BYTES_CAP);
        expect(out.components).toStrictEqual(all.slice(0, out.components.length));
        expect(out.truncated).toBe(true);
    });

    it('is truncated when an input was incomplete, keeping both entries', () => {
        const out = settleRemoved([[{ name: 'a', version: '1' }, { name: 'b', version: '2' }]], true);
        expect(out.components).toHaveLength(2);
        expect(out.truncated).toBe(true);
    });

    it('F-11: cuts on a code point boundary and makes every field well-formed', () => {
        const out = settleRemoved([[
            { name: 'a'.repeat(255) + EMOJI, version: '1' },
            { name: 'b'.repeat(254) + EMOJI, version: '1' },
            { name: 'c', version: '1' + LONE_HIGH, group: 'g' + NUL + 'h' }
        ]], false);
        const [a, b, c] = out.components;
        expect(a.name).toBe('a'.repeat(255));
        expect(a.name!.length).toBe(255);
        expect(b.name).toBe('b'.repeat(254) + EMOJI);
        expect(b.name!.length).toBe(256);
        expect(c.version).toBe('1' + FFFD);
        expect(c.group).toBe('g' + FFFD + 'h');
        for (const entry of out.components) {
            for (const value of Object.values(entry)) {
                expect(illFormed(value as string)).toBe(false);
                expect(jsonEscapeFree(value as string)).toBe(true);
            }
        }
    });
});

describe('wellFormedField and cutField (FDAW-369 F-11, F-12)', () => {
    it('replaces each lone half and U+0000 by U+FFFD, keeping the length and every whole pair', () => {
        const low = String.fromCharCode(0xDE00);
        expect(wellFormedField('plain')).toBe('plain');
        expect(wellFormedField('x' + LONE_HIGH + 'y')).toBe('x' + FFFD + 'y');
        expect(wellFormedField('x' + NUL + 'y')).toBe('x' + FFFD + 'y');
        expect(wellFormedField(low + LONE_HIGH)).toBe(FFFD + FFFD);
        expect(wellFormedField('a' + EMOJI)).toBe('a' + EMOJI);
        expect(wellFormedField(LONE_HIGH + LONE_HIGH + low)).toBe(FFFD + LONE_HIGH + low);
    });

    it('cuts to 256, or 255 when the 256th unit is a high half; idempotent', () => {
        expect(cutField('a'.repeat(300))).toHaveLength(256);
        expect(cutField('a'.repeat(255) + EMOJI)).toBe('a'.repeat(255));
        expect(cutField('a'.repeat(255) + LONE_HIGH)).toBe('a'.repeat(255) + FFFD);
        const once = cutField('a'.repeat(255) + EMOJI + 'tail');
        expect(cutField(once)).toBe(once);
    });
});
