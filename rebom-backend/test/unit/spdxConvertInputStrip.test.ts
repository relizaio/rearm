import { describe, it, expect, vi, beforeEach } from 'vitest';
import { readFileSync, writeFileSync } from 'fs';
import { join } from 'path';

// FDAW-499 a (FDAW-499 ARCHITECTURE round 4, 3.1; tests 3 and 4): convertSpdxToCycloneDx strips every text of the
// SPDX document before rearm-cli converts it.
// Fixtures (test/fixtures/spdx-input-strip): spdx-sample-clean.json is rearm-integration-tests'
// features/fixtures/spdx_2.2_sample.json cut down to its root package and three packages; spdx-sample-planted.json is
// what the harness's plantedSpdx makes of it (name n, fixed namespace): zlib gains the purl
// pkg:oci/n@1.0.0?repository_url=u:s3cretH@ghcr.io/ns. spdx-sample-planted.converted.cdx.json is
// `rearm bomutils convert-spdx` (CLI 26.12.6) of the planted file unstripped: the converter cuts zlib's group from
// the purl at its last slash, inside the qualifier value, so group holds u:s3cretH@ghcr.io with no scheme.
const log = vi.hoisted(() => ({ info: vi.fn(), warn: vi.fn(), error: vi.fn(), debug: vi.fn(), trace: vi.fn(), fatal: vi.fn() }));
const conv = vi.hoisted(() => ({
    tempInputs: [] as any[],
    written: [] as string[],
    output: null as any
}));

vi.mock('../../src/logger', () => ({ logger: log }));
vi.mock('../../src/utils', async (importOriginal) => {
    const actual: any = await importOriginal();
    return {
        ...actual,
        runQuery: vi.fn(async () => ({ rows: [] })),
        pool: {},
        // The real temp file, with the object it was given recorded.
        createTempFile: async (data: any) => {
            conv.tempInputs.push(data);
            return actual.createTempFile(data);
        },
        // rearm-cli stands in: it records the bytes of its input file and writes the prepared output;
        // cyclonedx-cli validates.
        shellExec: async (cmd: string, args: string[]) => {
            if (cmd === 'rearm') {
                conv.written.push(readFileSync(args[args.indexOf('--infile') + 1], 'utf8'));
                writeFileSync(args[args.indexOf('--outfile') + 1], JSON.stringify(conv.output));
            }
            return '';
        }
    };
});

import { SpdxService } from '../../src/services/spdx/spdxService';
import { stripCredentialsForIngest } from '../../src/services/bom/bomProcessingService';

const read = (name: string) => JSON.parse(readFileSync(join(__dirname, '..', 'fixtures', 'spdx-input-strip', name), 'utf8'));
const logged = () => JSON.stringify([...log.info.mock.calls, ...log.debug.mock.calls, ...log.warn.mock.calls, ...log.error.mock.calls]);

beforeEach(() => {
    conv.tempInputs.length = 0;
    conv.written.length = 0;
    conv.output = read('spdx-sample-planted.converted.cdx.json');
    for (const f of Object.values(log)) f.mockClear();
});

describe('FDAW-499 a test 3: convertSpdxToCycloneDx converts the stripped document', () => {
    it('the planted SPDX: the converter input holds no s3cretH, the uploaded object is not mutated, one count line', async () => {
        const planted = read('spdx-sample-planted.json');
        const before = JSON.stringify(planted);

        const result = await SpdxService.convertSpdxToCycloneDx(planted);

        expect(result.success).toBe(true);
        expect(conv.tempInputs.length).toBe(2);
        expect(conv.tempInputs[0]).not.toBe(planted);
        expect(JSON.stringify(conv.tempInputs[0])).not.toContain('s3cretH');
        expect(conv.written).toHaveLength(1);
        expect(conv.written[0]).not.toContain('s3cretH');
        expect(conv.written[0]).toContain('pkg:oci/n@1.0.0?repository_url=ghcr.io/ns');
        expect(JSON.stringify(planted)).toBe(before);
        expect(log.info).toHaveBeenCalledWith('SPDX credential strip before conversion: 1 text values edited');
        expect(logged()).not.toContain('s3cret');
    });

    it('the clean SPDX: the object passed to the converter is the input itself, and no count line', async () => {
        const clean = read('spdx-sample-clean.json');

        const result = await SpdxService.convertSpdxToCycloneDx(clean);

        expect(result.success).toBe(true);
        expect(conv.tempInputs[0]).toBe(clean);
        expect(conv.written[0]).toBe(JSON.stringify(clean));
        expect(log.info.mock.calls.some((c) => String(c[0]).startsWith('SPDX credential strip before conversion'))).toBe(false);
    });
});

describe('FDAW-499 a test 4: the post-conversion strip alone does not suffice (residual pin)', () => {
    it('a document converted from the unstripped planted SPDX keeps s3cretH in group after stripCredentialsForIngest', () => {
        // Design 3.1: the converter moves the scheme-less repository_url login into group, where the S10 rule reads
        // it as free text (an e-mail-like a:b@c, kept by design) and leaves it. This is why convertSpdxToCycloneDx
        // strips its input: removing that strip in the belief that the ingest strip suffices makes this leak real.
        const converted = read('spdx-sample-planted.converted.cdx.json');
        const zlibOf = (bom: any) => bom.components.find((c: any) => c.name === 'zlib');
        expect(zlibOf(converted).group).toBe('n@1.0.0?repository_url=u:s3cretH@ghcr.io');

        const { bom } = stripCredentialsForIngest(converted);

        expect(zlibOf(bom).purl).toBe('pkg:oci/n@1.0.0?repository_url=ghcr.io/ns');
        expect(zlibOf(bom).group).toBe('n@1.0.0?repository_url=u:s3cretH@ghcr.io');
        expect(JSON.stringify(bom)).toContain('s3cretH');
    });
});
