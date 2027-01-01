import { afterAll, afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

// childProcess.ts captures spawn at load, so it is patched before any import runs. Each call gets a
// stand-in child without a process; the case's script decides what that child does.
const fake = vi.hoisted(() => {
    const cp = (process as any).getBuiltinModule('node:child_process');
    const { EventEmitter } = (process as any).getBuiltinModule('node:events');
    const original = cp.spawn;
    const state = {
        cp,
        original,
        calls: [] as string[],
        script: (_child: any, _cmd: string, _args: string[]): void => undefined,
        newStream: () => Object.assign(new EventEmitter(), { write: () => true, end: () => undefined })
    };
    cp.spawn = (cmd: string, args: string[]) => {
        state.calls.push([cmd, args[0]].join(' '));
        const child: any = new EventEmitter();
        child.kill = () => true;
        state.script(child, cmd, args);
        return child;
    };
    return state;
});
const log = vi.hoisted(() => ({
    info: vi.fn(), warn: vi.fn(), error: vi.fn(), debug: vi.fn(), trace: vi.fn(), fatal: vi.fn()
}));
vi.mock('../../src/logger', () => ({ logger: log }));

import * as fs from 'fs';
import * as os from 'os';
import * as path from 'path';
import { verifySignature } from '../../src/services/signatureVerifier';

/** How the signature verifier takes a tool that does not start, or that ends before it read its input. */

const TEST_LIMIT_MS = 5000;
const SSH_KEYGEN_EXIT_ERROR = 255;
const b64 = (text: string) => Buffer.from(text).toString('base64');
const SSH_INPUT = {
    format: 'SSH' as const, signatureB64: b64('stand-in signature'), payloadB64: b64('payload'),
    trustStoreB64: b64('dev@example.invalid ssh-ed25519 AAAAStandInKeyMaterialOnly\n')
};
const GPG_INPUT = {
    format: 'GPG' as const, signatureB64: b64('stand-in signature'), payloadB64: b64('payload'), trustStoreB64: b64('stand-in key')
};

function startError(code: string): NodeJS.ErrnoException {
    return Object.assign(new Error(`spawn ${code}`), { code });
}

function addStreams(child: any): void {
    child.stdin = fake.newStream();
    child.stdout = fake.newStream();
    child.stderr = fake.newStream();
}

function endWith(child: any, code: number, stderr = ''): void {
    if (stderr) child.stderr.emit('data', Buffer.from(stderr));
    child.emit('exit', code, null);
    child.emit('close', code, null);
}

describe('the start of a tool of the signature verifier', () => {
    let tmpDir = '';
    let savedTmpdir: string | undefined;

    beforeEach(() => {
        fake.calls.length = 0;
        log.error.mockClear();
        savedTmpdir = process.env.TMPDIR;
        tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'verifier-start-'));
        process.env.TMPDIR = tmpDir;
    });

    afterEach(() => {
        if (savedTmpdir === undefined) delete process.env.TMPDIR;
        else process.env.TMPDIR = savedTmpdir;
        fs.rmSync(tmpDir, { recursive: true, force: true });
    });

    afterAll(() => {
        fake.cp.spawn = fake.original;
    });

    const FINGERPRINT_FAILURES = [
        {
            name: 'ends with an error event',
            fail: (child: any) => { setImmediate(() => child.emit('error', startError('EAGAIN'))); },
            message: 'ssh-keygen could not be started: EAGAIN'
        },
        { name: 'throws', fail: () => { throw new Error('spawn refused'); }, message: 'spawn refused' }
    ];
    for (const failure of FINGERPRINT_FAILURES) {
        it(`a good SSH signature stays VERIFIED without a fingerprint when the start for the fingerprint ${failure.name}`, async () => {
            fake.script = (child, _cmd, args) => {
                addStreams(child);
                if (args[0] === '-lf') failure.fail(child);
                else setImmediate(() => endWith(child, 0));
            };

            const result = await verifySignature(SSH_INPUT);

            expect(result).toMatchObject({ verdict: 'VERIFIED', matchedFingerprint: null });
            expect(fake.calls).toStrictEqual(['ssh-keygen -Y', 'ssh-keygen -lf']);
            expect(log.error).toHaveBeenCalledTimes(1);
            expect(log.error.mock.calls[0][0].err.message).toBe(failure.message);
            expect(log.error.mock.calls[0][1]).toBe('SSH key fingerprint failed');
            expect(fs.readdirSync(tmpDir)).toStrictEqual([]);
        }, TEST_LIMIT_MS);
    }

    for (const { tool, input } of [{ tool: 'gpg', input: GPG_INPUT }, { tool: 'ssh-keygen', input: SSH_INPUT }]) {
        it(`${tool}: a child without streams that gives EMFILE is ERRORED`, async () => {
            fake.script = (child) => { setImmediate(() => child.emit('error', startError('EMFILE'))); };

            const result = await verifySignature(input);

            expect(result).toStrictEqual({ verdict: 'ERRORED', details: `${tool} could not be started: EMFILE` });
            expect(fake.calls).toHaveLength(1);
            expect(fs.readdirSync(tmpDir)).toStrictEqual([]);
        }, TEST_LIMIT_MS);
    }

    it('ssh-keygen ends before it read the payload: its own text gives the answer, the write error does not', async () => {
        const text = "Couldn't parse signature: invalid format";
        const thrown: unknown[] = [];
        fake.script = (child) => {
            addStreams(child);
            setImmediate(() => {
                try {
                    child.stdin.emit('error', startError('EPIPE'));
                } catch (e) {
                    thrown.push(e);
                }
                endWith(child, SSH_KEYGEN_EXIT_ERROR, text);
            });
        };

        const result = await verifySignature(SSH_INPUT);

        expect(thrown).toStrictEqual([]);
        expect(result).toStrictEqual({ verdict: 'ERRORED', details: text });
        expect(fs.readdirSync(tmpDir)).toStrictEqual([]);
    }, TEST_LIMIT_MS);
});
