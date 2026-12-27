import { describe, it, expect, vi, beforeEach } from 'vitest';

// No live PG: the raw resolver's stamps go to a stub.
vi.mock('../../src/utils', async (importOriginal) => {
    const actual: any = await importOriginal();
    return { ...actual, runQuery: vi.fn(async () => ({ rows: [] })) };
});

import { rebindToHolderContext, spdxFactsKey } from '../../src/services/bom/holderContextRebind';
import { fillRootFromRecordMeta, hashFromReference } from '../../src/services/bom/bomProcessingService';
import { logger } from '../../src/logger';

/**
 * FDAW-514 test 1 (ARCH 3.3): an SPDX row held by a second context is refilled from that context's supplier,
 * belongsTo and hash on the stored document before the read-time fill, with nothing fetched; equal facts return
 * the document untouched; a caller that passes no stored document is refused.
 */

const SERIAL = 'urn:uuid:5140c0de-0000-4000-8000-000000000514';
const UUID = '5140c0de-aaaa-4bbb-8ccc-000000000514';
const D1 = '9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08';
const D2 = 'ca978112ca1bbdcafac231b39a23dc4da786eff8147c4e72b9807785afee48bb';
const C1 = 'abcdef0123456789abcdef0123456789abcdef01';
const C2 = '0123456789abcdef0123456789abcdef01234567';
const S1 = 'First Supplier Inc';
const S2 = 'Second Supplier Ltd';

/** The converted CycloneDX of an SPDX upload, as the SPDX ingest stores it: a root with no supplier, hashes or pedigree. */
function converted(rootExtra: any = {}): any {
    const libs = ['a', 'b'].map(n => ({ type: 'library', name: 'lib-' + n, version: '1.0.0', purl: `pkg:npm/lib-${n}@1.0.0`, 'bom-ref': `pkg:npm/lib-${n}@1.0.0` }));
    return {
        bomFormat: 'CycloneDX', specVersion: '1.6', serialNumber: SERIAL, version: 1,
        metadata: { component: { type: 'application', name: 'spdx-doc', version: '2.0.0', group: 'acme', purl: 'pkg:generic/acme/spdx-doc@2.0.0', 'bom-ref': 'root-ref', ...rootExtra } },
        components: libs,
        dependencies: [{ ref: 'root-ref', dependsOn: libs.map(l => l['bom-ref']) }]
    };
}

function spdxRow(meta: any, rowExtra: any = {}): any {
    return {
        uuid: UUID, created_date: new Date('2026-12-01T10:00:00Z'), source_format: 'SPDX', source_spdx_uuid: '5140c0de-5bd0-4000-8000-000000000514',
        meta: { serialNumber: SERIAL, mod: 'raw', ...meta }, bom: { ociRepositoryName: 'repo-a' }, ...rowExtra
    };
}

const DEL_1 = { name: 'r1', version: '1.0.0', belongsTo: 'DELIVERABLE', hash: 'sha256:' + D1, supplierName: S1 };
const DEL_2 = { name: 'r2', version: '2.0.0', belongsTo: 'DELIVERABLE', hash: 'sha256:' + D2, supplierName: S2 };

/** What the read-time fill serves for the row: the stored document filled from the row meta. */
function served(stored: any, row: any): any {
    return fillRootFromRecordMeta(stored, row.meta);
}

beforeEach(() => vi.restoreAllMocks());

describe('rebindToHolderContext: an SPDX row in another context (FDAW-514 test 1)', () => {
    it('writes the context supplier and deliverable digest on the root; everything else as stored; nothing fetched', async () => {
        const stored = converted();
        const row = spdxRow(DEL_1);
        const doc = served(stored, row);
        expect(doc.metadata.component.supplier).toStrictEqual({ name: S1 });
        const before = structuredClone(stored);
        const fetch = vi.fn(async () => { throw new Error('no fetch expected'); });
        const info = vi.spyOn(logger, 'info');

        const out = await rebindToHolderContext(row, doc, { ...DEL_2 } as any, fetch, stored);

        expect(out.rebound).toBe(true);
        const root = out.bom.metadata.component;
        expect(root.supplier).toStrictEqual({ name: S2 });
        expect(root.hashes).toStrictEqual([hashFromReference('sha256:' + D2)]);
        expect(root.hashes).toStrictEqual([{ alg: 'SHA-256', content: D2 }]);
        for (const k of ['name', 'version', 'group', 'purl', 'bom-ref']) expect(root[k]).toBe(stored.metadata.component[k]);
        expect(out.bom.components).toStrictEqual(stored.components);
        expect(out.bom.dependencies).toStrictEqual(stored.dependencies);
        expect(JSON.stringify(out.bom)).not.toContain(S1);
        expect(JSON.stringify(out.bom)).not.toContain(D1);
        expect(stored).toStrictEqual(before);
        expect(fetch).not.toHaveBeenCalled();
        expect(info).toHaveBeenCalledWith(expect.objectContaining({ sourceFormat: 'SPDX', rowUuid: UUID, belongsTo: 'DELIVERABLE' }),
            'merge input rebound to the merging release context');
    });

    it('the same digest as bare hex and the same supplier: not rebound, the same object returned', async () => {
        const stored = converted();
        const row = spdxRow(DEL_1);
        const doc = served(stored, row);
        const fetch = vi.fn();

        const out = await rebindToHolderContext(row, doc, { ...DEL_2, hash: D1.toUpperCase(), supplierName: S1 } as any, fetch, stored);

        expect(out.rebound).toBe(false);
        expect(out.bom).toBe(doc);
        expect(fetch).not.toHaveBeenCalled();
    });

    it('a source code entry commit C2 against a row of commit C1: pedigree.commits is [{ uid: C2 }]', async () => {
        const stored = converted();
        const row = spdxRow({ name: 'r1', version: '1.0.0', belongsTo: 'SCE', hash: C1, supplierName: S1 });
        const doc = served(stored, row);
        expect(doc.metadata.component.pedigree).toStrictEqual({ commits: [{ uid: C1 }] });

        const out = await rebindToHolderContext(row, doc, { name: 'r2', version: '2.0.0', belongsTo: 'SCE', hash: C2, supplierName: S1 } as any, vi.fn(), stored);

        expect(out.rebound).toBe(true);
        expect(out.bom.metadata.component.pedigree).toStrictEqual({ commits: [{ uid: C2 }] });
        expect(out.bom.metadata.component.hashes).toBeUndefined();
    });

    it('a supplier the converted root already carries stands (the fill rule)', async () => {
        const stored = converted({ supplier: { name: 'Converter Named Supplier' } });
        const row = spdxRow(DEL_1);
        const doc = served(stored, row);

        const out = await rebindToHolderContext(row, doc, { ...DEL_2 } as any, vi.fn(), stored);

        expect(out.rebound).toBe(true);
        expect(out.bom.metadata.component.supplier).toStrictEqual({ name: 'Converter Named Supplier' });
        expect(out.bom.metadata.component.hashes).toStrictEqual([{ alg: 'SHA-256', content: D2 }]);
    });

    it('a row known as SPDX only by its source_spdx_uuid is refilled the same way', async () => {
        const stored = converted();
        const row = spdxRow(DEL_1, { source_format: 'CYCLONEDX' });

        const out = await rebindToHolderContext(row, served(stored, row), { ...DEL_2 } as any, vi.fn(), stored);

        expect(out.rebound).toBe(true);
        expect(out.bom.metadata.component.supplier).toStrictEqual({ name: S2 });
    });

    it('no stored document for an SPDX row with a differing context: throws', async () => {
        const stored = converted();
        const row = spdxRow(DEL_1);

        await expect(rebindToHolderContext(row, served(stored, row), { ...DEL_2 } as any, vi.fn()))
            .rejects.toThrow('rebind of an SPDX row needs the stored document');
    });

    it('spdxFactsKey: one key for the digest forms, null for empty, other facts ignored', () => {
        expect(spdxFactsKey(DEL_1)).toBe(spdxFactsKey({ ...DEL_1, hash: D1, name: 'other', version: '9', purl: 'pkg:x/y@1' } as any));
        expect(spdxFactsKey({ ...DEL_1, supplierName: '' })).toBe(spdxFactsKey({ ...DEL_1, supplierName: undefined }));
        expect(spdxFactsKey({ ...DEL_1, belongsTo: 'deliverable' })).toBe(spdxFactsKey(DEL_1));
        expect(spdxFactsKey(DEL_1)).not.toBe(spdxFactsKey(DEL_2));
    });
});
