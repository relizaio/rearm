import { describe, it, expect, vi, beforeEach, afterEach, afterAll } from 'vitest';
import crypto from 'node:crypto';
import * as fs from 'fs';
import * as os from 'os';
import * as path from 'path';

import { runQuery } from '../../src/utils';
import { logger } from '../../src/logger';
import * as IntegrationRepository from '../../src/integrationRepository';
import { setBearIntegration, getBearCredentials } from '../../src/services/integrationService';
import { decryptWithCurrentKey, encrypt, initEncryption } from '../../src/services/encryptionService';
import { reencryptStoredSecrets } from '../../src/services/secretReencryptionService';
import {
    SHIPPED_DEFAULT_PASSWORD, SHIPPED_DEFAULT_SALT, README_EXAMPLE_PASSWORD, README_EXAMPLE_SALT
} from '../../src/services/encryptionDefaults';

/**
 * FDAW-538 part 1 (FDAW-563), design 3.2, tests I-1..I-6 and I-8: the upgrade, the move of stored keys
 * off the old keys, against the rebom test database. rebom.secrets is cleared before each test (no
 * other test file writes it), because reencryptStoredSecrets reads the whole table.
 */
describe('the move of stored secrets to the current key', () => {
    const PW_A = 'made-up-move-password-alpha';
    const SALT_A = 'aa11bb22cc33dd44ee55ff6600778899';
    const PW_B = 'made-up-move-password-bravo';
    const SALT_B = 'bb22cc33dd44ee55ff66007788990011';
    const PW_X = 'made-up-unrelated-password-x';
    const SALT_X = 'cc33dd44ee55ff660077889900112233';
    const BEAR_KEY = 'made-up-bear-key-5f1e0c';
    const URI = 'http://bear.example.invalid';
    const PUBLIC_VALUES = [SHIPPED_DEFAULT_PASSWORD, SHIPPED_DEFAULT_SALT, README_EXAMPLE_PASSWORD, README_EXAMPLE_SALT];

    let org: string;
    let captured: { level: string; text: string }[];
    const dirs: string[] = [];

    function render(arg: unknown): string {
        if (typeof arg === 'string') return arg;
        if (arg instanceof Error) return arg.message;
        try { return JSON.stringify(arg, (_k, v) => (v instanceof Error ? v.message : v)); } catch { return String(arg); }
    }

    function capture() {
        captured = [];
        for (const level of ['error', 'warn', 'info', 'debug'] as const) {
            vi.spyOn(logger, level).mockImplementation(((...args: unknown[]) => {
                captured.push({ level, text: args.map(render).join(' ') });
            }) as never);
        }
    }

    function output(): string {
        return captured.map((l) => l.text).join('\n');
    }

    function expectNoSecretInOutput(extra: string[]) {
        const out = output();
        [...PUBLIC_VALUES, ...extra].forEach((value, i) => {
            expect(out.includes(value), `value #${i} appears in the log output`).toBe(false);
        });
    }

    function clearEnv() {
        for (const v of ['ENCRYPTION_PASSWORD', 'ENCRYPTION_SALT', 'ENCRYPTION_OLD_PASSWORD', 'ENCRYPTION_OLD_SALT', 'ENCRYPTION_KEY_DIR']) {
            delete process.env[v];
        }
    }

    function initWith(password: string | null, salt: string | null, extra: Record<string, string> = {}) {
        clearEnv();
        if (password !== null) process.env.ENCRYPTION_PASSWORD = password;
        if (salt !== null) process.env.ENCRYPTION_SALT = salt;
        Object.assign(process.env, extra);
        initEncryption();
    }

    async function storedRow(): Promise<{ uuid: string; encrypted_value: string; last_updated_date: Date }> {
        const res = await runQuery('SELECT uuid, encrypted_value, last_updated_date FROM rebom.secrets WHERE organization = $1', [org]);
        expect(res.rows).toHaveLength(1);
        return res.rows[0];
    }

    beforeEach(async () => {
        org = crypto.randomUUID();
        clearEnv();
        await runQuery('DELETE FROM rebom.secrets', []);
    });

    afterEach(async () => {
        vi.restoreAllMocks();
        clearEnv();
        await runQuery('DELETE FROM rebom.integrations WHERE organization = $1', [org]);
        await runQuery('DELETE FROM rebom.secrets WHERE organization = $1', [org]);
        for (const dir of dirs.splice(0)) fs.rmSync(dir, { recursive: true, force: true });
    });

    afterAll(() => {
        // clear the variables this file set; vitest runs each test file in its own module context, so no other file sees this state
        clearEnv();
    });

    it('I-1 upgrade: a row stored under the default moves to the new pair; the line has the four counts and no value', async () => {
        initWith(null, null);
        await setBearIntegration(org, URI, BEAR_KEY);
        const before = await storedRow();

        initWith(PW_A, SALT_A);
        capture();
        const counts = await reencryptStoredSecrets();
        expect(counts).toEqual({ moved: 1, current: 0, unreadable: 0, changedMeanwhile: 0 });

        const after = await storedRow();
        expect(after.encrypted_value).not.toBe(before.encrypted_value);
        expect(decryptWithCurrentKey(after.encrypted_value)).toBe(BEAR_KEY);
        expect((await getBearCredentials(org))?.bearApiKey).toBe(BEAR_KEY);

        const line = captured.find((l) => l.level === 'info' && l.text.includes('re-encrypted stored secrets'));
        expect(line?.text).toContain('moved=1, current=0, unreadable=0, changed meanwhile=0');
        expectNoSecretInOutput([org, after.uuid, BEAR_KEY, PW_A, SALT_A]);
    });

    it('I-2 a second run moves nothing and leaves last_updated_date unchanged', async () => {
        initWith(null, null);
        await setBearIntegration(org, URI, BEAR_KEY);
        initWith(PW_A, SALT_A);
        expect((await reencryptStoredSecrets()).moved).toBe(1);
        const moved = await storedRow();

        const again = await reencryptStoredSecrets();
        expect(again).toEqual({ moved: 0, current: 1, unreadable: 0, changedMeanwhile: 0 });
        const after = await storedRow();
        expect(after.encrypted_value).toBe(moved.encrypted_value);
        expect(after.last_updated_date.getTime()).toBe(moved.last_updated_date.getTime());
    });

    it('I-3 a row under an unrelated key is counted unreadable and left byte-identical; the warn line has no value', async () => {
        initWith(PW_X, SALT_X);
        await setBearIntegration(org, URI, BEAR_KEY);
        const before = await storedRow();

        initWith(PW_A, SALT_A);
        capture();
        const counts = await reencryptStoredSecrets();
        expect(counts).toEqual({ moved: 0, current: 0, unreadable: 1, changedMeanwhile: 0 });
        const after = await storedRow();
        expect(after.encrypted_value).toBe(before.encrypted_value);
        expect(after.last_updated_date.getTime()).toBe(before.last_updated_date.getTime());

        const warn = captured.filter((l) => l.level === 'warn');
        expect(warn).toHaveLength(1);
        expect(warn[0].text).toContain('set again');
        expectNoSecretInOutput([org, after.uuid, BEAR_KEY, PW_A, SALT_A, PW_X, SALT_X]);
    });

    it('I-4 compare-and-set: a value changed between the read and the update stays; counted changedMeanwhile', async () => {
        initWith(null, null);
        await setBearIntegration(org, URI, BEAR_KEY);
        initWith(PW_A, SALT_A);
        const newer = encrypt('made-up-newer-bear-key');

        const real = IntegrationRepository.replaceSecretIfUnchanged;
        const spy = vi.spyOn(IntegrationRepository, 'replaceSecretIfUnchanged').mockImplementationOnce(async (uuid, next, read) => {
            await runQuery('UPDATE rebom.secrets SET encrypted_value = $1 WHERE uuid = $2', [newer, uuid]);
            return real(uuid, next, read);
        });

        const counts = await reencryptStoredSecrets();
        expect(spy).toHaveBeenCalledTimes(1);
        expect(counts).toEqual({ moved: 0, current: 0, unreadable: 0, changedMeanwhile: 1 });
        expect((await storedRow()).encrypted_value).toBe(newer);
    });

    it('I-5 own rotation: rows under pair A move to pair B with ENCRYPTION_OLD_* = A; B alone reads them', async () => {
        initWith(PW_A, SALT_A);
        await setBearIntegration(org, URI, BEAR_KEY);

        initWith(PW_B, SALT_B, { ENCRYPTION_OLD_PASSWORD: PW_A, ENCRYPTION_OLD_SALT: SALT_A });
        expect((await reencryptStoredSecrets()).moved).toBe(1);

        initWith(PW_B, SALT_B);
        expect(decryptWithCurrentKey((await storedRow()).encrypted_value)).toBe(BEAR_KEY);
        expect((await getBearCredentials(org))?.bearApiKey).toBe(BEAR_KEY);
    });

    it('I-6 current pair the shipped default, no explicit old pair: all zeros, the table is not read', async () => {
        initWith(null, null);
        await setBearIntegration(org, URI, BEAR_KEY);
        const before = await storedRow();
        const list = vi.spyOn(IntegrationRepository, 'listSecretsForReencryption');
        const replace = vi.spyOn(IntegrationRepository, 'replaceSecretIfUnchanged');

        expect(await reencryptStoredSecrets()).toEqual({ moved: 0, current: 0, unreadable: 0, changedMeanwhile: 0 });
        expect(list).not.toHaveBeenCalled();
        expect(replace).not.toHaveBeenCalled();
        expect((await storedRow()).encrypted_value).toBe(before.encrypted_value);
    });

    it('I-6 mirror: current pair the README example pair: all zeros, no UPDATE, a row under the shipped default left byte-identical', async () => {
        initWith(null, null);
        await setBearIntegration(org, URI, BEAR_KEY);
        const before = await storedRow();

        initWith(README_EXAMPLE_PASSWORD, README_EXAMPLE_SALT);
        const list = vi.spyOn(IntegrationRepository, 'listSecretsForReencryption');
        const replace = vi.spyOn(IntegrationRepository, 'replaceSecretIfUnchanged');
        expect(await reencryptStoredSecrets()).toEqual({ moved: 0, current: 0, unreadable: 0, changedMeanwhile: 0 });
        expect(list).not.toHaveBeenCalled();
        expect(replace).not.toHaveBeenCalled();
        const after = await storedRow();
        expect(after.encrypted_value).toBe(before.encrypted_value);
        expect(after.last_updated_date.getTime()).toBe(before.last_updated_date.getTime());
    });

    it('I-8 (a) off the README example pair to a new pair of variables: moved, reads with the current key; no value', async () => {
        initWith(README_EXAMPLE_PASSWORD, README_EXAMPLE_SALT);
        await setBearIntegration(org, URI, BEAR_KEY);

        capture();
        initWith(PW_B, SALT_B);
        expect((await reencryptStoredSecrets()).moved).toBe(1);
        const row = await storedRow();
        expect(decryptWithCurrentKey(row.encrypted_value)).toBe(BEAR_KEY);
        expect((await getBearCredentials(org))?.bearApiKey).toBe(BEAR_KEY);
        expectNoSecretInOutput([org, row.uuid, BEAR_KEY, PW_B, SALT_B]);
    });

    it('I-8 (b) off the README example pair by removing both variables where ENCRYPTION_KEY_DIR is set: generated, moved, no default line', async () => {
        initWith(README_EXAMPLE_PASSWORD, README_EXAMPLE_SALT);
        await setBearIntegration(org, URI, BEAR_KEY);

        const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'rebom-move-'));
        dirs.push(dir);
        capture();
        initWith(null, null, { ENCRYPTION_KEY_DIR: dir });
        expect(captured.some((l) => l.text.includes('using default values'))).toBe(false);
        expect((await reencryptStoredSecrets()).moved).toBe(1);

        const generatedPw = fs.readFileSync(path.join(dir, 'password'), 'utf8');
        const generatedSalt = fs.readFileSync(path.join(dir, 'salt'), 'utf8');
        const row = await storedRow();
        expect(decryptWithCurrentKey(row.encrypted_value)).toBe(BEAR_KEY);
        // the generated pair as variables reads it: it was moved to that pair
        initWith(generatedPw, generatedSalt);
        expect(decryptWithCurrentKey(row.encrypted_value)).toBe(BEAR_KEY);
        expect((await getBearCredentials(org))?.bearApiKey).toBe(BEAR_KEY);
        expectNoSecretInOutput([org, row.uuid, BEAR_KEY, generatedPw, generatedSalt]);
    });
});
