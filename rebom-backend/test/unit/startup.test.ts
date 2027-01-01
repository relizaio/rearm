import { describe, it, expect, beforeEach, afterEach, vi } from 'vitest';
import * as fs from 'fs';
import * as os from 'os';
import * as path from 'path';

vi.mock('../../src/graphqlServer', () => ({
    createGraphqlServer: vi.fn(() => ({})),
    startGraphqlHttp: vi.fn(async () => ({ url: 'http://localhost:4000/' })),
}));
vi.mock('../../src/services/enrichmentScheduler', () => ({
    startEnrichmentScheduler: vi.fn(),
    stopEnrichmentScheduler: vi.fn(),
}));

import { createGraphqlServer, startGraphqlHttp } from '../../src/graphqlServer';
import { startEnrichmentScheduler } from '../../src/services/enrichmentScheduler';
import { handleStartupFailure, startApolloServer } from '../../src/startup';
import { SHIPPED_DEFAULT_PASSWORD, SHIPPED_DEFAULT_SALT, README_EXAMPLE_PASSWORD, README_EXAMPLE_SALT } from '../../src/services/encryptionDefaults';
import { logger } from '../../src/logger';

/**
 * FDAW-538 I-7 (design 3.3, F-2): a refused encryption start rejects startApolloServer before anything
 * listens, and the handler src/index.ts uses logs it and exits 1. No process is spawned.
 */
describe('I-7 the start refuses on a half-set encryption pair', () => {
    const PW = 'made-up-start-password-0007';
    const SALT = '7a6b5c4d3e2f10091827364554637281';
    const isRoot = process.getuid?.() === 0;
    let captured: string[];
    const dirs: string[] = [];

    function render(arg: unknown): string {
        if (typeof arg === 'string') return arg;
        if (arg instanceof Error) return arg.message;
        try { return JSON.stringify(arg, (_k, v) => (v instanceof Error ? v.message : v)); } catch { return String(arg); }
    }

    function expectNoValue(out: string, extra: string[]) {
        [SHIPPED_DEFAULT_PASSWORD, SHIPPED_DEFAULT_SALT, README_EXAMPLE_PASSWORD, README_EXAMPLE_SALT, ...extra].forEach((value, i) => {
            expect(out.includes(value), `value #${i} appears in the output`).toBe(false);
        });
    }

    function clearEnv() {
        for (const v of ['ENCRYPTION_PASSWORD', 'ENCRYPTION_SALT', 'ENCRYPTION_OLD_PASSWORD', 'ENCRYPTION_OLD_SALT', 'ENCRYPTION_KEY_DIR']) {
            delete process.env[v];
        }
    }

    function expectNothingStarted() {
        expect(createGraphqlServer).not.toHaveBeenCalled();
        expect(startGraphqlHttp).not.toHaveBeenCalled();
        expect(startEnrichmentScheduler).not.toHaveBeenCalled();
    }

    beforeEach(() => {
        clearEnv();
        vi.clearAllMocks();
        captured = [];
        for (const level of ['error', 'warn', 'info', 'debug'] as const) {
            vi.spyOn(logger, level).mockImplementation(((...args: unknown[]) => {
                captured.push(args.map(render).join(' '));
            }) as never);
        }
    });

    afterEach(() => {
        vi.restoreAllMocks();
        clearEnv();
        for (const dir of dirs.splice(0)) {
            for (const f of fs.existsSync(dir) ? fs.readdirSync(dir) : []) {
                try { fs.chmodSync(path.join(dir, f), 0o600); } catch { /* gone */ }
            }
            fs.rmSync(dir, { recursive: true, force: true });
        }
    });

    it('only ENCRYPTION_PASSWORD set: rejects, nothing listens; the handler logs it and exits 1, no value', async () => {
        process.env.ENCRYPTION_PASSWORD = PW;
        let err: unknown;
        await expect(startApolloServer().catch((e) => { err = e; throw e; })).rejects.toThrow('ENCRYPTION_SALT is not set');
        expectNothingStarted();

        const exit = vi.fn();
        handleStartupFailure(err, exit);
        expect(exit).toHaveBeenCalledTimes(1);
        expect(exit).toHaveBeenCalledWith(1);
        const out = captured.join('\n');
        expect(out).toContain('ENCRYPTION_SALT is not set');
        expectNoValue(out, [PW]);
    });

    it('src/index.ts starts through the tested handler', () => {
        const index = fs.readFileSync(path.resolve(__dirname, '../../src/index.ts'), 'utf8');
        expect(index).toContain('startApolloServer().catch(handleStartupFailure)');
    });

    it.skipIf(isRoot)('a key directory with a chmod 000 salt: rejects with the U-15 message, nothing started', async () => {
        const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'rebom-start-'));
        dirs.push(dir);
        fs.writeFileSync(path.join(dir, 'password'), PW);
        fs.writeFileSync(path.join(dir, 'salt'), SALT);
        fs.chmodSync(path.join(dir, 'salt'), 0o000);
        process.env.ENCRYPTION_KEY_DIR = dir;
        let err: unknown;
        await expect(startApolloServer().catch((e) => { err = e; throw e; })).rejects.toThrow(`cannot use key file ${path.join(dir, 'salt')}: EACCES`);
        expectNothingStarted();
        const exit = vi.fn();
        handleStartupFailure(err, exit);
        expect(exit).toHaveBeenCalledWith(1);
        const out = captured.join('\n');
        expect(out).not.toContain('using default values');
        expectNoValue(out, [PW, SALT]);
    });
});
