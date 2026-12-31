import { describe, expect, it } from 'vitest';
import * as fs from 'fs';
import * as path from 'path';
import { VerifierVerdict, verifySignature } from '../../src/services/signatureVerifier';

/**
 * The verdict for each status text of the real gpg. It runs in the image's builder stage with the
 * gpg of the image and does not skip when gpg is missing. The fixtures under
 * test/fixtures/signature/gpg-status are public material only: case-NN.asc is a signature file and
 * case-NN-key.asc an armoured public key of a throwaway key. No private key was kept. The dates of
 * the keys and signatures are in January 2025, so no case depends on the day it runs.
 */

const FIXTURES = path.join(__dirname, '..', 'fixtures', 'signature');
const read = (...name: string[]) => fs.readFileSync(path.join(FIXTURES, ...name));
const PAYLOAD = read('payload.txt');
const CHANGED = Buffer.concat([PAYLOAD, Buffer.from('one line more\n')]);

interface Case {
    id: string
    signature: string
    key: string
    payload: 'signed' | 'changed'
    // The status words of gpg, in its order, that the case is about.
    words: string[]
    verdict: VerifierVerdict
    keyId?: string
    reason?: string
}

const NOT_ONE = 'gpg did not report exactly one signature for this file.';
const EXPIRED = 'The signature itself has expired.';

const CASES: Case[] = [
    { id: '01', signature: 'case-01', key: 'case-01', payload: 'signed', words: ['GOODSIG', 'VALIDSIG'], verdict: 'VERIFIED', keyId: '6676BDD2F48CB42F' },
    { id: '02', signature: 'case-01', key: 'case-01', payload: 'changed', words: ['BADSIG'], verdict: 'INVALID_SIGNATURE' },
    { id: '03', signature: 'case-03', key: 'case-03', payload: 'signed', words: ['GOODSIG', 'VALIDSIG'], verdict: 'VERIFIED', keyId: 'C276C51C1CA987AA' },
    { id: '04', signature: 'case-03', key: 'case-03', payload: 'changed', words: ['BADSIG'], verdict: 'INVALID_SIGNATURE' },
    { id: '05', signature: 'case-05', key: 'case-05', payload: 'signed', words: ['EXPKEYSIG', 'VALIDSIG'], verdict: 'KEY_EXPIRED' },
    { id: '06', signature: 'case-06', key: 'case-06', payload: 'signed', words: ['EXPSIG', 'VALIDSIG'], verdict: 'INVALID_SIGNATURE', reason: EXPIRED },
    { id: '07', signature: 'case-07', key: 'case-07', payload: 'signed', words: ['REVKEYSIG', 'VALIDSIG'], verdict: 'KEY_REVOKED' },
    { id: '08', signature: 'case-01', key: 'case-03', payload: 'signed', words: ['ERRSIG', 'NO_PUBKEY'], verdict: 'UNKNOWN_KEY' },
    { id: '09', signature: 'case-09', key: 'case-09', payload: 'changed', words: ['BADSIG'], verdict: 'INVALID_SIGNATURE' },
    { id: '10', signature: 'case-10', key: 'case-01', payload: 'signed', words: ['GOODSIG', 'VALIDSIG', 'ERRSIG', 'NO_PUBKEY'], verdict: 'ERRORED', reason: NOT_ONE },
    { id: '11', signature: 'case-11', key: 'case-01', payload: 'signed', words: ['NODATA'], verdict: 'ERRORED', reason: NOT_ONE },
    { id: '12', signature: 'case-12', key: 'case-01', payload: 'signed', words: ['GOODSIG', 'VALIDSIG'], verdict: 'VERIFIED', keyId: '6676BDD2F48CB42F' },
    { id: '13', signature: 'case-12', key: 'case-01', payload: 'changed', words: ['BADSIG'], verdict: 'INVALID_SIGNATURE' },
    { id: '14', signature: 'case-14', key: 'case-01', payload: 'changed', words: [], verdict: 'ERRORED', reason: NOT_ONE }
];
const WEAK_DIGEST_CASES: Case[] = [
    { id: '15', signature: 'case-15', key: 'case-15', payload: 'signed', words: ['ERRSIG'], verdict: 'ERRORED' }
];

const DECISIVE = ['GOODSIG', 'BADSIG', 'EXPSIG', 'EXPKEYSIG', 'REVKEYSIG', 'ERRSIG', 'NO_PUBKEY'];
const named = (cases: Case[]) => cases.map((c) => ({ ...c, name: `case ${c.id}: ${c.words.join(' ') || 'no signature status'}, ${c.payload} payload: ${c.verdict}` }));

async function check (c: Case): Promise<void> {
    const result = await verifySignature({
        format: 'GPG',
        signatureB64: read('gpg-status', `${c.signature}.asc`).toString('base64'),
        payloadB64: (c.payload === 'signed' ? PAYLOAD : CHANGED).toString('base64'),
        trustStoreB64: read('gpg-status', `${c.key}-key.asc`).toString('base64')
    });

    expect(result.verdict).toBe(c.verdict);
    expect(result.matchedFingerprint).toBe(c.keyId);
    // The status words show that gpg answered what the case is about.
    const lines = (result.details ?? '').split('\n');
    const words = lines.filter((line) => line.startsWith('[GNUPG:] ')).map((line) => line.split(' ')[1]);
    for (const word of c.words) expect(words).toContain(word);
    for (const word of DECISIVE) expect(words.includes(word)).toBe(c.words.includes(word));
    if (c.reason) expect(lines[0]).toBe(c.reason);
    else expect(lines).not.toContain(NOT_ONE);
}

describe('T-6791 the verdict for each status text of gpg, with the real gpg', () => {
    it.each(named(CASES))('$name', check);
});

describe('T-6794 the verdict for each status text of gpg, a digest that gpg does not check', () => {
    it.each(named(WEAK_DIGEST_CASES))('$name', check);
});
