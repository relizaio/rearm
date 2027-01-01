import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

const log = vi.hoisted(() => ({
    info: vi.fn(), warn: vi.fn(), error: vi.fn(), debug: vi.fn(), trace: vi.fn(), fatal: vi.fn()
}));
vi.mock('../../src/logger', () => ({ logger: log }));

import * as fs from 'fs';
import * as os from 'os';
import * as path from 'path';
import { inspect } from 'util';
import { verifySignature } from '../../src/services/signatureVerifier';

/**
 * A signature check whose tool cannot start: the real spawn, with a PATH that holds no tool or a
 * file of its name that may not be run. The check has to answer, log the reason once and leave no
 * temporary directory.
 */

const FIXTURES = path.join(__dirname, '..', 'fixtures', 'signature');
const TEST_LIMIT_MS = 5000;
const fixture = (name: string) => fs.readFileSync(path.join(FIXTURES, name)).toString('base64');

const CHECKS = [
    { tool: 'gpg', format: 'GPG' as const, signature: 'gpg-payload.asc', trustStore: 'gpg-pubkey.asc', logLine: 'GPG verifier failed' },
    { tool: 'ssh-keygen', format: 'SSH' as const, signature: 'ssh-payload.sig', trustStore: 'ssh-allowed-signers', logLine: 'SSH verifier failed' }
];
const REASONS = [
    { code: 'ENOENT', state: 'is missing', prepare: (_file: string) => undefined },
    { code: 'EACCES', state: 'may not be run', prepare: (file: string) => fs.writeFileSync(file, '#!/bin/sh\nexit 0\n', { mode: 0o644 }) }
];

describe('a signature check whose tool cannot start', () => {
    let root = '';
    let binDir = '';
    let tmpDir = '';
    let savedPath: string | undefined;
    let savedTmpdir: string | undefined;

    beforeEach(() => {
        log.error.mockClear();
        root = fs.mkdtempSync(path.join(os.tmpdir(), 'missing-tool-'));
        binDir = path.join(root, 'bin');
        tmpDir = path.join(root, 'tmp');
        fs.mkdirSync(binDir);
        fs.mkdirSync(tmpDir);
        savedPath = process.env.PATH;
        savedTmpdir = process.env.TMPDIR;
        process.env.PATH = binDir;
        process.env.TMPDIR = tmpDir;
    });

    afterEach(() => {
        if (savedPath === undefined) delete process.env.PATH;
        else process.env.PATH = savedPath;
        if (savedTmpdir === undefined) delete process.env.TMPDIR;
        else process.env.TMPDIR = savedTmpdir;
        fs.rmSync(root, { recursive: true, force: true });
    });

    for (const check of CHECKS) {
        for (const reason of REASONS) {
            it(`${check.tool} ${reason.state}: ERRORED with ${reason.code}`, async () => {
                reason.prepare(path.join(binDir, check.tool));

                const result = await verifySignature({
                    format: check.format, signatureB64: fixture(check.signature), payloadB64: fixture('payload.txt'),
                    trustStoreB64: fixture(check.trustStore)
                });

                const text = `${check.tool} could not be started: ${reason.code}`;
                expect(result).toStrictEqual({ verdict: 'ERRORED', details: text });
                expect(log.error).toHaveBeenCalledTimes(1);
                const [{ err }, line] = log.error.mock.calls[0];
                expect(line).toBe(check.logLine);
                expect(err.message).toBe(text);
                expect(inspect(err)).not.toContain(tmpDir);
                expect(fs.readdirSync(tmpDir)).toStrictEqual([]);
            }, TEST_LIMIT_MS);
        }
    }
});
