import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';

// Stub DB access: the census query result is fed through the mock, no live PG needed.
vi.mock('../../src/utils', () => ({
    runQuery: vi.fn(),
    pool: {}
}));

import { logger } from '../../src/logger';
import { runQuery } from '../../src/utils';
import { logRawRepositoryCensus, RAW_REPO_CENSUS_LINE } from '../../src/services/oci/rawBomResolver';

/**
 * FDAW-517: the startup [RAW-REPO-CENSUS] line reports counts, not a fault. It prints once at info,
 * or at warn when there are known-split rows; only a failed census query logs at error. The message
 * and the field names are unchanged.
 */

const FAILED_LINE = '[RAW-REPO-CENSUS] census query failed';

let info: ReturnType<typeof vi.spyOn>;
let warn: ReturnType<typeof vi.spyOn>;
let error: ReturnType<typeof vi.spyOn>;
const query = runQuery as unknown as ReturnType<typeof vi.fn>;

beforeEach(() => {
    query.mockReset();
    info = vi.spyOn(logger, 'info').mockImplementation(() => undefined as any);
    warn = vi.spyOn(logger, 'warn').mockImplementation(() => undefined as any);
    error = vi.spyOn(logger, 'error').mockImplementation(() => undefined as any);
});

afterEach(() => {
    info.mockRestore();
    warn.mockRestore();
    error.mockRestore();
});

function expectOneQuery(): void {
    expect(query).toHaveBeenCalledTimes(1);
    expect(query.mock.calls[0][1]).toEqual([]);
}

describe('logRawRepositoryCensus (FDAW-517)', () => {
    it('keeps the census message byte for byte', () => {
        expect(RAW_REPO_CENSUS_LINE).toBe(
            '[RAW-REPO-CENSUS] rows pending on-demand raw-repository resolution (split rows would previously fail raw fetches with a digest error)'
        );
    });

    it('logs at info with 0 rows', async () => {
        query.mockResolvedValue({ rows: [{ unresolved: '0', split: '0' }] });
        await logRawRepositoryCensus();
        expect(info).toHaveBeenCalledTimes(1);
        expect(info).toHaveBeenCalledWith({ unresolvedRawRepoRows: 0, knownSplitRows: 0 }, RAW_REPO_CENSUS_LINE);
        expect(warn).not.toHaveBeenCalled();
        expect(error).not.toHaveBeenCalled();
        expectOneQuery();
    });

    it('logs at info with unresolved rows and no split rows', async () => {
        query.mockResolvedValue({ rows: [{ unresolved: '12', split: '0' }] });
        await logRawRepositoryCensus();
        expect(info).toHaveBeenCalledTimes(1);
        expect(info).toHaveBeenCalledWith({ unresolvedRawRepoRows: 12, knownSplitRows: 0 }, RAW_REPO_CENSUS_LINE);
        expect(warn).not.toHaveBeenCalled();
        expect(error).not.toHaveBeenCalled();
        expectOneQuery();
    });

    it('logs at warn when there are known-split rows', async () => {
        query.mockResolvedValue({ rows: [{ unresolved: '12', split: '3' }] });
        await logRawRepositoryCensus();
        expect(warn).toHaveBeenCalledTimes(1);
        expect(warn).toHaveBeenCalledWith({ unresolvedRawRepoRows: 12, knownSplitRows: 3 }, RAW_REPO_CENSUS_LINE);
        expect(info).not.toHaveBeenCalled();
        expect(error).not.toHaveBeenCalled();
        expectOneQuery();
    });

    it('logs at info with zero counts when the query returns no row', async () => {
        query.mockResolvedValue({ rows: [] });
        await logRawRepositoryCensus();
        expect(info).toHaveBeenCalledTimes(1);
        expect(info).toHaveBeenCalledWith({ unresolvedRawRepoRows: 0, knownSplitRows: 0 }, RAW_REPO_CENSUS_LINE);
        expect(warn).not.toHaveBeenCalled();
        expect(error).not.toHaveBeenCalled();
        expectOneQuery();
    });

    it('logs one error line and does not throw when the query fails', async () => {
        const dbDown = new Error('db down');
        query.mockRejectedValue(dbDown);
        await expect(logRawRepositoryCensus()).resolves.toBeUndefined();
        expect(error).toHaveBeenCalledTimes(1);
        expect(error).toHaveBeenCalledWith({ error: dbDown }, FAILED_LINE);
        expect(info).not.toHaveBeenCalled();
        expect(warn).not.toHaveBeenCalled();
        expectOneQuery();
    });
});
