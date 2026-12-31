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

interface Answer {
    // The words out of SIGNATURE_WORDS that gpg answers, in its order.
    words: string[]
    verdict: VerifierVerdict
    keyId?: string
    reason?: string
}

interface Case {
    id: string
    signature: string
    key: string
    payload: 'signed' | 'changed'
    // More than one where gpg 2.4.8 and gpg 2.4.9 answer the file with different words.
    answers: Answer[]
}

const SIGNATURE_WORDS = ['GOODSIG', 'BADSIG', 'EXPSIG', 'EXPKEYSIG', 'REVKEYSIG', 'ERRSIG', 'NO_PUBKEY', 'VALIDSIG'];
const NOT_ONE = 'gpg did not report exactly one signature for this file.';
const EXPIRED = 'The signature itself has expired.';

const good = (keyId: string): Answer => ({ words: ['GOODSIG', 'VALIDSIG'], verdict: 'VERIFIED', keyId });
const BAD: Answer = { words: ['BADSIG'], verdict: 'INVALID_SIGNATURE' };
const NO_SIGNATURE: Answer = { words: [], verdict: 'ERRORED', reason: NOT_ONE };

const CASES: Case[] = [
    { id: '01', signature: 'case-01', key: 'case-01', payload: 'signed', answers: [good('6676BDD2F48CB42F')] },
    { id: '02', signature: 'case-01', key: 'case-01', payload: 'changed', answers: [BAD] },
    { id: '03', signature: 'case-03', key: 'case-03', payload: 'signed', answers: [good('C276C51C1CA987AA')] },
    { id: '04', signature: 'case-03', key: 'case-03', payload: 'changed', answers: [BAD] },
    { id: '05', signature: 'case-05', key: 'case-05', payload: 'signed', answers: [{ words: ['EXPKEYSIG', 'VALIDSIG'], verdict: 'KEY_EXPIRED' }] },
    { id: '06', signature: 'case-06', key: 'case-06', payload: 'signed', answers: [{ words: ['EXPSIG', 'VALIDSIG'], verdict: 'INVALID_SIGNATURE', reason: EXPIRED }] },
    { id: '07', signature: 'case-07', key: 'case-07', payload: 'signed', answers: [{ words: ['REVKEYSIG', 'VALIDSIG'], verdict: 'KEY_REVOKED' }] },
    { id: '08', signature: 'case-01', key: 'case-03', payload: 'signed', answers: [{ words: ['ERRSIG', 'NO_PUBKEY'], verdict: 'UNKNOWN_KEY' }] },
    { id: '09', signature: 'case-09', key: 'case-09', payload: 'changed', answers: [BAD] },
    { id: '10', signature: 'case-10', key: 'case-01', payload: 'signed', answers: [{ words: ['GOODSIG', 'VALIDSIG', 'ERRSIG', 'NO_PUBKEY'], verdict: 'ERRORED', reason: NOT_ONE }] },
    { id: '11', signature: 'case-11', key: 'case-01', payload: 'signed', answers: [NO_SIGNATURE] },
    { id: '12', signature: 'case-12', key: 'case-01', payload: 'signed', answers: [good('6676BDD2F48CB42F'), NO_SIGNATURE] },
    { id: '13', signature: 'case-12', key: 'case-01', payload: 'changed', answers: [BAD, NO_SIGNATURE] },
    { id: '14', signature: 'case-14', key: 'case-01', payload: 'changed', answers: [NO_SIGNATURE] },
    // gpg ends with 2 here.
    { id: '16', signature: 'case-16', key: 'case-01', payload: 'signed', answers: [good('6676BDD2F48CB42F')] },
    { id: '17', signature: 'case-17', key: 'case-17', payload: 'signed', answers: [good('5EC350575890DEA8')] }
];
const WEAK_DIGEST_CASES: Case[] = [
    { id: '15', signature: 'case-15', key: 'case-15', payload: 'signed', answers: [{ words: ['ERRSIG'], verdict: 'ERRORED' }] }
];

const named = (cases: Case[]) => cases.map((c) => ({ ...c, name: `case ${c.id}: ${c.answers.map((a) => a.verdict).join(' or ')}` }));

async function check (c: Case): Promise<void> {
    const result = await verifySignature({
        format: 'GPG',
        signatureB64: read('gpg-status', `${c.signature}.asc`).toString('base64'),
        payloadB64: (c.payload === 'signed' ? PAYLOAD : CHANGED).toString('base64'),
        trustStoreB64: read('gpg-status', `${c.key}-key.asc`).toString('base64')
    });

    // First what gpg answered, then the verdict that belongs to that answer.
    const lines = (result.details ?? '').split('\n');
    const words = lines.filter((line) => line.startsWith('[GNUPG:] '))
        .map((line) => line.split(' ')[1]).filter((word) => SIGNATURE_WORDS.includes(word));
    expect(c.answers.map((a) => a.words)).toContainEqual(words);
    const answer = c.answers.find((a) => a.words.join() === words.join())!;
    expect(result.verdict).toBe(answer.verdict);
    expect(result.matchedFingerprint).toBe(answer.keyId);
    expect(lines[0] === NOT_ONE || lines[0] === EXPIRED ? lines[0] : undefined).toBe(answer.reason);
}

describe('T-6791 the verdict for each status text of gpg, with the real gpg', () => {
    it.each(named(CASES))('$name', check);
});

describe('T-6794 the verdict for each status text of gpg, a digest that gpg does not check', () => {
    it.each(named(WEAK_DIGEST_CASES))('$name', check);
});
