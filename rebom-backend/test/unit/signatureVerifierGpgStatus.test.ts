import { afterAll, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

// childProcess.ts captures spawn at load, so it is patched before any import runs. gpg gets a
// stand-in child (an event emitter with stdin, stdout and stderr and no process) that answers with
// the texts and the exit code of the case: importAnswer for --import, verifyAnswer for --verify.
const fake = vi.hoisted(() => {
    const cp = (process as any).getBuiltinModule('node:child_process');
    const { EventEmitter } = (process as any).getBuiltinModule('node:events');
    const original = cp.spawn;
    type Answer = { stdout?: string, stderr?: string, code: number | null };
    const state = {
        cp,
        original,
        steps: [] as string[],
        importAnswer: { code: 0 } as Answer,
        verifyAnswer: { code: 0 } as Answer
    };
    cp.spawn = (cmd: string, args: string[], options: any) => {
        if (cmd !== 'gpg') return original(cmd, args, options);
        const isImport = args.includes('--import');
        state.steps.push(isImport ? 'import' : 'verify');
        const answer = isImport ? state.importAnswer : state.verifyAnswer;
        const child: any = new EventEmitter();
        child.stdin = { write: () => true, end: () => undefined };
        child.stdout = new EventEmitter();
        child.stderr = new EventEmitter();
        child.kill = () => true;
        const signal = answer.code === null ? 'SIGKILL' : null;
        setImmediate(() => {
            if (answer.stdout) child.stdout.emit('data', Buffer.from(answer.stdout));
            if (answer.stderr) child.stderr.emit('data', Buffer.from(answer.stderr));
            child.emit('exit', answer.code, signal);
            child.emit('close', answer.code, signal);
        });
        return child;
    };
    return state;
});

import { ApolloServer } from '@apollo/server';
import { createGraphqlServer } from '../../src/graphqlServer';
import { TeaRequestContext } from '../../src/services/tea/teaCallerGate';
import { VerifierVerdict, verifySignature } from '../../src/services/signatureVerifier';

const KEY_ID = '0123456789ABCDEF';
const FINGERPRINT = `00112233445566778899AABB${KEY_ID}`;
const NOT_ONE = 'gpg did not report exactly one signature for this file.';
const EXPIRED = 'The signature itself has expired.';

// One status line for each word, as gpg writes it.
const LINE: Record<string, string> = {
    NEWSIG: '[GNUPG:] NEWSIG',
    GOODSIG: `[GNUPG:] GOODSIG ${KEY_ID} case <case@example.invalid>`,
    BADSIG: `[GNUPG:] BADSIG ${KEY_ID} case <case@example.invalid>`,
    EXPSIG: `[GNUPG:] EXPSIG ${KEY_ID} case <case@example.invalid>`,
    EXPKEYSIG: `[GNUPG:] EXPKEYSIG ${KEY_ID} case <case@example.invalid>`,
    REVKEYSIG: `[GNUPG:] REVKEYSIG ${KEY_ID} case <case@example.invalid>`,
    ERRSIG: `[GNUPG:] ERRSIG ${KEY_ID} 22 10 00 1735689600 9 ${FINGERPRINT}`,
    VALIDSIG: `[GNUPG:] VALIDSIG ${FINGERPRINT} 2025-01-01 1735689600 0 4 0 22 10 00 ${FINGERPRINT}`,
    KEYREVOKED: '[GNUPG:] KEYREVOKED',
    KEYEXPIRED: '[GNUPG:] KEYEXPIRED 1735689600',
    SIGEXPIRED: '[GNUPG:] SIGEXPIRED deprecated-use-keyexpired-instead',
    NO_PUBKEY: `[GNUPG:] NO_PUBKEY ${KEY_ID}`,
    NODATA: '[GNUPG:] NODATA 4',
    UNEXPECTED: '[GNUPG:] UNEXPECTED 0',
    FAILURE: '[GNUPG:] FAILURE gpg-exit 33554433'
};
const statusText = (words: string): string => words.split(' ').filter((w) => w).map((w) => `${LINE[w]}\n`).join('');

const b64 = (text: string) => Buffer.from(text).toString('base64');
const INPUT = { signatureB64: b64('signature'), payloadB64: b64('payload'), trustStoreB64: b64('key') };
const verifyGpg = () => verifySignature({ format: 'GPG', ...INPUT });

beforeEach(() => {
    fake.steps.length = 0;
    fake.importAnswer = { code: 0 };
    fake.verifyAnswer = { code: 0 };
});

afterAll(() => { fake.cp.spawn = fake.original; });

describe('T-6790 the verdict for each status text of gpg', () => {
    const cases: { words: string, code: number | null, verdict: VerifierVerdict, reason?: string }[] = [
        { words: 'BADSIG FAILURE', code: 1, verdict: 'INVALID_SIGNATURE' },
        { words: 'GOODSIG VALIDSIG BADSIG FAILURE', code: 1, verdict: 'INVALID_SIGNATURE' },
        { words: 'BADSIG GOODSIG VALIDSIG FAILURE', code: 1, verdict: 'INVALID_SIGNATURE' },
        { words: 'GOODSIG BADSIG', code: 0, verdict: 'INVALID_SIGNATURE' },
        { words: 'BADSIG GOODSIG', code: 0, verdict: 'INVALID_SIGNATURE' },
        { words: 'BADSIG BADSIG', code: 1, verdict: 'INVALID_SIGNATURE' },
        { words: 'ERRSIG NO_PUBKEY BADSIG FAILURE', code: 1, verdict: 'INVALID_SIGNATURE' },
        { words: '', code: 0, verdict: 'ERRORED', reason: NOT_ONE },
        { words: 'VALIDSIG', code: 0, verdict: 'ERRORED', reason: NOT_ONE },
        { words: 'NODATA FAILURE', code: 2, verdict: 'ERRORED', reason: NOT_ONE },
        { words: 'UNEXPECTED FAILURE', code: 2, verdict: 'ERRORED', reason: NOT_ONE },
        { words: 'NO_PUBKEY', code: 2, verdict: 'ERRORED', reason: NOT_ONE },
        { words: 'GOODSIG VALIDSIG GOODSIG VALIDSIG', code: 0, verdict: 'ERRORED', reason: NOT_ONE },
        { words: 'GOODSIG VALIDSIG ERRSIG NO_PUBKEY FAILURE', code: 2, verdict: 'ERRORED', reason: NOT_ONE },
        { words: 'GOODSIG EXPSIG', code: 0, verdict: 'ERRORED', reason: NOT_ONE },
        { words: 'GOODSIG EXPKEYSIG', code: 0, verdict: 'ERRORED', reason: NOT_ONE },
        { words: 'GOODSIG REVKEYSIG', code: 0, verdict: 'ERRORED', reason: NOT_ONE },
        { words: 'ERRSIG NO_PUBKEY FAILURE', code: 2, verdict: 'UNKNOWN_KEY' },
        { words: 'ERRSIG FAILURE', code: 2, verdict: 'ERRORED' },
        { words: 'EXPSIG VALIDSIG FAILURE', code: 1, verdict: 'INVALID_SIGNATURE', reason: EXPIRED },
        { words: 'REVKEYSIG VALIDSIG KEYREVOKED', code: 0, verdict: 'KEY_REVOKED' },
        { words: 'EXPKEYSIG VALIDSIG', code: 0, verdict: 'KEY_EXPIRED' },
        { words: 'NEWSIG GOODSIG VALIDSIG', code: 0, verdict: 'VERIFIED' },
        { words: 'GOODSIG', code: 0, verdict: 'VERIFIED' },
        { words: 'NODATA GOODSIG VALIDSIG FAILURE', code: 2, verdict: 'VERIFIED' },
        { words: 'GOODSIG VALIDSIG', code: 1, verdict: 'ERRORED' },
        { words: 'GOODSIG VALIDSIG', code: 3, verdict: 'ERRORED' },
        { words: 'GOODSIG VALIDSIG', code: null, verdict: 'ERRORED' },
        { words: 'BADSIG FAILURE', code: 2, verdict: 'INVALID_SIGNATURE' },
        { words: 'BADSIG FAILURE', code: null, verdict: 'INVALID_SIGNATURE' },
        { words: 'NO_PUBKEY ERRSIG FAILURE', code: 2, verdict: 'UNKNOWN_KEY' },
        { words: 'ERRSIG NO_PUBKEY FAILURE', code: 1, verdict: 'UNKNOWN_KEY' },
        { words: 'NO_PUBKEY GOODSIG VALIDSIG', code: 0, verdict: 'VERIFIED' },
        { words: 'EXPSIG VALIDSIG', code: 0, verdict: 'INVALID_SIGNATURE', reason: EXPIRED },
        { words: 'EXPKEYSIG VALIDSIG', code: 1, verdict: 'KEY_EXPIRED' },
        { words: 'REVKEYSIG VALIDSIG KEYREVOKED', code: 1, verdict: 'KEY_REVOKED' },
        { words: 'KEYEXPIRED SIGEXPIRED GOODSIG VALIDSIG', code: 0, verdict: 'VERIFIED' },
        { words: 'KEYREVOKED GOODSIG VALIDSIG', code: 0, verdict: 'VERIFIED' }
    ];
    const rows = cases.map((c, i) => ({ ...c, name: `case ${String(i + 1).padStart(2, '0')}: ${c.words || 'no status'}, exit code ${c.code ?? 'none'}` }));

    it.each(rows)('$name', async ({ words, code, verdict, reason }) => {
        const stdout = statusText(words);
        fake.verifyAnswer = { stdout, stderr: 'gpg: a message\n', code };

        const result = await verifyGpg();

        expect(result.verdict).toBe(verdict);
        expect(result.matchedFingerprint).toBe(verdict === 'VERIFIED' ? KEY_ID : undefined);
        const output = `${stdout}\ngpg: a message`.trim();
        expect(result.details).toBe(reason ? `${reason}\n${output}` : output);
        expect(fake.steps).toStrictEqual(['import', 'verify']);
    });

    it('standard error decides nothing: status lines there only', async () => {
        fake.verifyAnswer = { stderr: statusText('GOODSIG VALIDSIG'), code: 0 };

        const result = await verifyGpg();

        expect(result.verdict).toBe('ERRORED');
        expect(result.matchedFingerprint).toBeUndefined();
        expect(result.details).toBe(`${NOT_ONE}\n${statusText('GOODSIG VALIDSIG').trim()}`);
    });

    it('standard error decides nothing: BADSIG there and GOODSIG on standard output', async () => {
        fake.verifyAnswer = { stdout: statusText('GOODSIG VALIDSIG'), stderr: statusText('BADSIG'), code: 0 };

        expect((await verifyGpg()).verdict).toBe('VERIFIED');
    });

    it('a status line begins with the prefix', async () => {
        fake.verifyAnswer = { stdout: ` ${LINE.GOODSIG}\nGOODSIG ${KEY_ID}\n`, code: 0 };

        expect((await verifyGpg()).verdict).toBe('ERRORED');
    });

    it.each([
        { name: 'other text in front of the prefix', stdout: `gpg: ${LINE.GOODSIG}\n` },
        { name: 'the prefix further on in the line', stdout: `comment: GOODSIG ${KEY_ID} [GNUPG:] \n` }
    ])('a status line begins with the prefix: $name', async ({ stdout }) => {
        fake.verifyAnswer = { stdout, code: 0 };

        expect((await verifyGpg()).verdict).toBe('ERRORED');
    });

    it('a status line ends at a line feed only', async () => {
        fake.verifyAnswer = { stdout: `${LINE.NEWSIG}\r${LINE.GOODSIG}\n`, code: 0 };

        expect((await verifyGpg()).verdict).toBe('ERRORED');
    });

    it('matchedFingerprint is in capitals', async () => {
        fake.verifyAnswer = { stdout: `[GNUPG:] GOODSIG ${KEY_ID.toLowerCase()} case\n`, code: 0 };

        expect((await verifyGpg()).matchedFingerprint).toBe(KEY_ID);
    });
});

describe('T-6792 the end of the import does not decide', () => {
    const IMPORT_TEXT = 'gpg: a message of the import';

    it.each([
        { code: 2, words: 'GOODSIG VALIDSIG', verdict: 'VERIFIED', fingerprint: KEY_ID, reason: '' },
        { code: null, words: 'GOODSIG VALIDSIG', verdict: 'VERIFIED', fingerprint: KEY_ID, reason: '' },
        { code: 2, words: 'VALIDSIG', verdict: 'ERRORED', fingerprint: undefined, reason: `${NOT_ONE}\n` }
    ])('import exit code $code, then $words: $verdict, with the text of the import', async ({ code, words, verdict, fingerprint, reason }) => {
        fake.importAnswer = { stderr: `${IMPORT_TEXT}\n`, code };
        fake.verifyAnswer = { stdout: statusText(words), code: 0 };

        const result = await verifyGpg();

        expect(result.verdict).toBe(verdict);
        expect(result.matchedFingerprint).toBe(fingerprint);
        expect(result.details).toBe(`${reason}${IMPORT_TEXT}\n${statusText(words).trim()}`);
    });

    it('status lines in the output of the import are not read', async () => {
        fake.importAnswer = { stdout: statusText('BADSIG'), code: 0 };
        fake.verifyAnswer = { stdout: statusText('GOODSIG'), code: 0 };

        const result = await verifyGpg();

        expect(result.verdict).toBe('VERIFIED');
        expect(result.details).toBe(LINE.GOODSIG);
    });

    it.each([
        { words: 'GOODSIG', details: LINE.GOODSIG },
        { words: '', details: NOT_ONE }
    ])('import exit code 2 without a text: no empty line in the details, status "$words"', async ({ words, details }) => {
        fake.importAnswer = { code: 2 };
        fake.verifyAnswer = { stdout: statusText(words), code: 0 };

        expect((await verifyGpg()).details).toBe(details);
    });

    it('import exit code 0: the text of the import is not in the details', async () => {
        fake.importAnswer = { stderr: `${IMPORT_TEXT}\n`, code: 0 };
        fake.verifyAnswer = { stdout: statusText('GOODSIG'), code: 0 };

        expect((await verifyGpg()).details).toBe(LINE.GOODSIG);
    });
});

describe('T-6793 KEY_EXPIRED and KEY_REVOKED through the schema', () => {
    let server: ApolloServer<TeaRequestContext>;

    beforeAll(async () => { server = createGraphqlServer(); await server.start(); });
    afterAll(async () => { await server.stop(); });

    it.each([
        { words: 'EXPKEYSIG VALIDSIG', verdict: 'KEY_EXPIRED' },
        { words: 'REVKEYSIG VALIDSIG KEYREVOKED', verdict: 'KEY_REVOKED' }
    ])('$words: verifySignature answers $verdict', async ({ words, verdict }) => {
        fake.verifyAnswer = { stdout: statusText(words), code: 0 };

        const response = await server.executeOperation({
            query: 'mutation($input: VerifySignatureInput!) { verifySignature(input: $input) { verdict matchedFingerprint details } }',
            variables: { input: { format: 'GPG', ...INPUT } }
        }, { contextValue: { teaCallerToken: null } as any });

        expect(response.body.kind).toBe('single');
        const { data, errors } = (response.body as any).singleResult;
        expect(errors).toBeUndefined();
        expect(data.verifySignature).toEqual({ verdict, matchedFingerprint: null, details: statusText(words).trim() });
    });
});
