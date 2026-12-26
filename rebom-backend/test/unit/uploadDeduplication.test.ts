import { describe, expect, it, vi } from 'vitest';

vi.mock('../../src/logger', () => ({
    logger: { info: vi.fn(), warn: vi.fn(), error: vi.fn(), debug: vi.fn() }
}));

import { deduplicateBom } from '../../src/services/bom/bomAddService';
import { parseBom } from '../../src/services/bom/bomComponentExtractor';

const CPE = 'cpe:2.3:a:vendor:left:1.0:*:*:*:*:*:*:*';
const lib = (name: string, fields: object) => ({ type: 'library', name, version: '1.0', ...fields });
const kept = (...components: object[]) => deduplicateBom({ components }).components;

describe('the components an upload keeps, by the purl they state', () => {
    it.each(['NOASSERTION', ' ', '', 'pkg:npm/'])('keeps different components with the purl %j', (purl) => {
        const components = [
            lib('left', { purl }), lib('right', { purl }), lib('left', { purl, version: '2.0' }),
            lib('left', { purl, group: 'g' }), lib('left', { purl, type: 'framework' }), lib('left', { purl, cpe: CPE }),
        ];
        expect(kept(...components)).toEqual(components);
    });

    it('lists 50 components with one placeholder', () => {
        const components = Array.from({ length: 50 }, (_, i) => lib(`c${i}`, { purl: 'NOASSERTION' }));
        expect(parseBom({ components: kept(...components) }).components.map((c) => c.name))
            .toEqual(components.map((c) => c.name));
    });

    it('keeps the first of equal components', () => {
        const same = lib('left', { purl: 'NOASSERTION', cpe: CPE });
        expect(kept({ ...same, 'bom-ref': 'a' }, { ...same, 'bom-ref': 'b' })).toEqual([{ ...same, 'bom-ref': 'a' }]);
    });

    it('keeps the first component of a readable purl, whatever its other fields', () => {
        const first = lib('left', { purl: 'pkg:npm/left@1.0' });
        expect(kept(first, lib('other', { purl: 'pkg:npm/left@1.0', cpe: CPE }))).toEqual([first]);
    });
});
