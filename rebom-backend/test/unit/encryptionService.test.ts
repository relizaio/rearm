import { describe, it, expect, beforeEach, afterEach, vi } from 'vitest';
import * as fs from 'fs';
import * as os from 'os';
import * as path from 'path';
import {
    encrypt, decrypt, initEncryption, isEncryptionConfigured, decryptWithCurrentKey, decryptWithOldKeys,
    isCurrentKeyKnownPublic, KeyFileOps, PUBLIC_KEY_ERROR_LINE
} from '../../src/services/encryptionService';
import {
    SHIPPED_DEFAULT_PASSWORD, SHIPPED_DEFAULT_SALT, README_EXAMPLE_PASSWORD, README_EXAMPLE_SALT
} from '../../src/services/encryptionDefaults';
import { logger } from '../../src/logger';

describe('EncryptionService', () => {
    const TEST_PASSWORD = 'test-password-for-encryption';
    const TEST_SALT = 'a1b2c3d4e5f6a7b8a1b2c3d4e5f6a7b8'; // 32 hex chars = 16 bytes
    const OLD_PASSWORD = 'old-password-for-rotation';
    const OLD_SALT = 'f8e7d6c5b4a3f2e1f8e7d6c5b4a3f2e1';

    beforeEach(() => {
        // Clean env vars before each test
        delete process.env.ENCRYPTION_PASSWORD;
        delete process.env.ENCRYPTION_SALT;
        delete process.env.ENCRYPTION_OLD_PASSWORD;
        delete process.env.ENCRYPTION_OLD_SALT;
        delete process.env.ENCRYPTION_KEY_DIR;
    });

    describe('initEncryption', () => {
        it('should initialize with new key only', () => {
            process.env.ENCRYPTION_PASSWORD = TEST_PASSWORD;
            process.env.ENCRYPTION_SALT = TEST_SALT;

            initEncryption();

            expect(isEncryptionConfigured()).toBe(true);
        });

        it('should initialize with new and old keys', () => {
            process.env.ENCRYPTION_PASSWORD = TEST_PASSWORD;
            process.env.ENCRYPTION_SALT = TEST_SALT;
            process.env.ENCRYPTION_OLD_PASSWORD = OLD_PASSWORD;
            process.env.ENCRYPTION_OLD_SALT = OLD_SALT;

            initEncryption();

            expect(isEncryptionConfigured()).toBe(true);
        });

        it('should throw if salt is too short', () => {
            process.env.ENCRYPTION_PASSWORD = TEST_PASSWORD;
            process.env.ENCRYPTION_SALT = 'abcd'; // too short

            expect(() => initEncryption()).toThrow('ENCRYPTION_SALT must be at least 16 bytes');
        });
    });

    describe('encrypt and decrypt', () => {
        beforeEach(() => {
            process.env.ENCRYPTION_PASSWORD = TEST_PASSWORD;
            process.env.ENCRYPTION_SALT = TEST_SALT;
            initEncryption();
        });

        it('should encrypt and decrypt a simple string', () => {
            const plainText = 'hello world';
            const encrypted = encrypt(plainText);
            const decrypted = decrypt(encrypted);

            expect(decrypted).toBe(plainText);
        });

        it('should encrypt and decrypt an empty string', () => {
            const plainText = '';
            const encrypted = encrypt(plainText);
            const decrypted = decrypt(encrypted);

            expect(decrypted).toBe(plainText);
        });

        it('should encrypt and decrypt unicode text', () => {
            const plainText = '日本語テスト 🔐';
            const encrypted = encrypt(plainText);
            const decrypted = decrypt(encrypted);

            expect(decrypted).toBe(plainText);
        });

        it('should encrypt and decrypt a long string', () => {
            const plainText = 'a'.repeat(10000);
            const encrypted = encrypt(plainText);
            const decrypted = decrypt(encrypted);

            expect(decrypted).toBe(plainText);
        });

        it('should produce different ciphertext for the same plaintext (random IV)', () => {
            const plainText = 'deterministic test';
            const encrypted1 = encrypt(plainText);
            const encrypted2 = encrypt(plainText);

            expect(encrypted1).not.toBe(encrypted2);

            // Both should decrypt to the same value
            expect(decrypt(encrypted1)).toBe(plainText);
            expect(decrypt(encrypted2)).toBe(plainText);
        });

        it('should return hex-encoded output', () => {
            const encrypted = encrypt('test');
            expect(encrypted).toMatch(/^[0-9a-f]+$/);
        });

        it('should return null for tampered ciphertext', () => {
            const encrypted = encrypt('test');
            // Flip a character in the middle of the ciphertext
            const mid = Math.floor(encrypted.length / 2);
            const tampered = encrypted.substring(0, mid) +
                (encrypted[mid] === 'a' ? 'b' : 'a') +
                encrypted.substring(mid + 1);

            expect(decrypt(tampered)).toBeNull();
        });

        it('should return null for garbage input', () => {
            expect(decrypt('not-valid-hex')).toBeNull();
        });

        it('should return null for too-short input', () => {
            expect(decrypt('abcd')).toBeNull();
        });
    });

    describe('key rotation', () => {
        it('should decrypt data encrypted with old key after rotation', () => {
            // Step 1: Encrypt with "old" key (which is current at the time)
            process.env.ENCRYPTION_PASSWORD = OLD_PASSWORD;
            process.env.ENCRYPTION_SALT = OLD_SALT;
            initEncryption();

            const plainText = 'secret data before rotation';
            const encryptedWithOldKey = encrypt(plainText);

            // Step 2: Rotate to new key, keeping old key for fallback
            process.env.ENCRYPTION_PASSWORD = TEST_PASSWORD;
            process.env.ENCRYPTION_SALT = TEST_SALT;
            process.env.ENCRYPTION_OLD_PASSWORD = OLD_PASSWORD;
            process.env.ENCRYPTION_OLD_SALT = OLD_SALT;
            initEncryption();

            // Should decrypt old ciphertext via fallback
            expect(decrypt(encryptedWithOldKey)).toBe(plainText);
        });

        it('should encrypt with new key after rotation', () => {
            // Set up rotated keys
            process.env.ENCRYPTION_PASSWORD = TEST_PASSWORD;
            process.env.ENCRYPTION_SALT = TEST_SALT;
            process.env.ENCRYPTION_OLD_PASSWORD = OLD_PASSWORD;
            process.env.ENCRYPTION_OLD_SALT = OLD_SALT;
            initEncryption();

            const plainText = 'new data after rotation';
            const encrypted = encrypt(plainText);

            // Should decrypt with current key
            expect(decrypt(encrypted)).toBe(plainText);

            // Verify it was encrypted with NEW key (not old)
            // Re-init with only new key — should still decrypt
            delete process.env.ENCRYPTION_OLD_PASSWORD;
            delete process.env.ENCRYPTION_OLD_SALT;
            initEncryption();

            expect(decrypt(encrypted)).toBe(plainText);
        });

        it('should return null if neither key can decrypt', () => {
            process.env.ENCRYPTION_PASSWORD = TEST_PASSWORD;
            process.env.ENCRYPTION_SALT = TEST_SALT;
            process.env.ENCRYPTION_OLD_PASSWORD = OLD_PASSWORD;
            process.env.ENCRYPTION_OLD_SALT = OLD_SALT;
            initEncryption();

            // Encrypt with a completely different key
            process.env.ENCRYPTION_PASSWORD = 'totally-different-password';
            process.env.ENCRYPTION_SALT = 'deadbeefdeadbeefdeadbeefdeadbeef';
            delete process.env.ENCRYPTION_OLD_PASSWORD;
            delete process.env.ENCRYPTION_OLD_SALT;
            initEncryption();

            const encrypted = encrypt('some data');

            // Re-init with original keys — neither should work
            process.env.ENCRYPTION_PASSWORD = TEST_PASSWORD;
            process.env.ENCRYPTION_SALT = TEST_SALT;
            process.env.ENCRYPTION_OLD_PASSWORD = OLD_PASSWORD;
            process.env.ENCRYPTION_OLD_SALT = OLD_SALT;
            initEncryption();

            expect(decrypt(encrypted)).toBeNull();
        });
    });

    describe('default values', () => {
        it('should initialize with defaults when no env vars are set', () => {
            // Clean env
            delete process.env.ENCRYPTION_PASSWORD;
            delete process.env.ENCRYPTION_SALT;
            delete process.env.ENCRYPTION_OLD_PASSWORD;
            delete process.env.ENCRYPTION_OLD_SALT;

            initEncryption();

            // Service should initialize with default values
            expect(isEncryptionConfigured()).toBe(true);
        });

        it('should encrypt and decrypt with default values', () => {
            // Clean env
            delete process.env.ENCRYPTION_PASSWORD;
            delete process.env.ENCRYPTION_SALT;
            delete process.env.ENCRYPTION_OLD_PASSWORD;
            delete process.env.ENCRYPTION_OLD_SALT;

            initEncryption();

            const plainText = 'test with defaults';
            const encrypted = encrypt(plainText);
            const decrypted = decrypt(encrypted);

            expect(decrypted).toBe(plainText);
        });
    });
});

/**
 * FDAW-538 part 1 (FDAW-563), design 3.1 and 3.2, tests U-1..U-21. "No value" (design section 4, F-4):
 * the captured output (logger lines and thrown messages) contains neither the known public values
 * (imported) nor any password, salt or key-file content the test set or generated.
 */
describe('FDAW-538 key resolution', () => {
    const PW_A = 'made-up-password-alpha-0001';
    const SALT_A = '0a1b2c3d4e5f60718293a4b5c6d7e8f9';
    const PW_B = 'made-up-password-bravo-0002';
    const SALT_B = '9f8e7d6c5b4a39281706f5e4d3c2b1a0';
    const PW_C = 'made-up-password-charlie-0003';
    const SALT_C = '1234567890abcdef1234567890abcdef';
    const PUBLIC_VALUES = [SHIPPED_DEFAULT_PASSWORD, SHIPPED_DEFAULT_SALT, README_EXAMPLE_PASSWORD, README_EXAMPLE_SALT];
    const isRoot = process.getuid?.() === 0;

    let lines: { level: string; text: string }[];
    let thrown: string[];
    const dirs: string[] = [];

    function render(arg: unknown): string {
        if (typeof arg === 'string') return arg;
        if (arg instanceof Error) return arg.message;
        try {
            return JSON.stringify(arg, (_k, v) => (v instanceof Error ? v.message : v));
        } catch {
            return String(arg);
        }
    }

    function tempDir(): string {
        const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'rebom-enc-'));
        dirs.push(dir);
        return dir;
    }

    function clearEnv() {
        delete process.env.ENCRYPTION_PASSWORD;
        delete process.env.ENCRYPTION_SALT;
        delete process.env.ENCRYPTION_OLD_PASSWORD;
        delete process.env.ENCRYPTION_OLD_SALT;
        delete process.env.ENCRYPTION_KEY_DIR;
    }

    function useVars(password: string, salt: string) {
        clearEnv();
        process.env.ENCRYPTION_PASSWORD = password;
        process.env.ENCRYPTION_SALT = salt;
    }

    function output(): string {
        return [...lines.map((l) => l.text), ...thrown].join('\n');
    }

    function errorLines(): string[] {
        return lines.filter((l) => l.level === 'error').map((l) => l.text);
    }

    function defaultLines(): string[] {
        return errorLines().filter((t) => t.includes('using default values'));
    }

    /** No public value and none of `extra` in the captured output; the failure message names no value. */
    function expectNoValue(extra: string[] = []) {
        const out = output();
        [...PUBLIC_VALUES, ...extra].forEach((value, i) => {
            expect(out.includes(value), `value #${i} appears in the output`).toBe(false);
        });
    }

    /** Runs initEncryption, which must throw; the message is captured as output and returned. */
    function initThrows(ops?: KeyFileOps): string {
        try {
            initEncryption(ops);
        } catch (err) {
            const message = (err as Error).message;
            thrown.push(message);
            return message;
        }
        throw new Error('initEncryption did not throw');
    }

    function writeKeyFiles(dir: string, password: string | null, salt: string | null) {
        if (password !== null) fs.writeFileSync(path.join(dir, 'password'), password);
        if (salt !== null) fs.writeFileSync(path.join(dir, 'salt'), salt);
    }

    function errnoError(code: string, syscall?: string): NodeJS.ErrnoException {
        const err: NodeJS.ErrnoException = new Error(`${code}: made-up failure`);
        err.code = code;
        if (syscall !== undefined) err.syscall = syscall;
        return err;
    }

    /** The real file operations, with writeFileSync and unlinkSync overridable per path. */
    function fileOps(over: { write?: (file: string, data: string) => void; unlink?: (file: string) => void } = {}): KeyFileOps {
        return {
            readFileSync: (file, encoding) => fs.readFileSync(file, encoding),
            writeFileSync: (file, data, options) => {
                if (over.write) over.write(file, data);
                fs.writeFileSync(file, data, options);
            },
            unlinkSync: (file) => {
                if (over.unlink) over.unlink(file);
                fs.unlinkSync(file);
            },
        };
    }

    beforeEach(() => {
        clearEnv();
        lines = [];
        thrown = [];
        for (const level of ['error', 'warn', 'info', 'debug'] as const) {
            vi.spyOn(logger, level).mockImplementation(((...args: unknown[]) => {
                lines.push({ level, text: args.map(render).join(' ') });
            }) as never);
        }
    });

    afterEach(() => {
        vi.restoreAllMocks();
        clearEnv();
        for (const dir of dirs.splice(0)) {
            try {
                fs.chmodSync(dir, 0o700);
                for (const f of fs.readdirSync(dir)) {
                    try { fs.chmodSync(path.join(dir, f), 0o700); } catch { /* gone */ }
                }
            } catch { /* gone */ }
            fs.rmSync(dir, { recursive: true, force: true });
        }
    });

    it('U-1 both variables set: configured, no error line', () => {
        useVars(PW_A, SALT_A);
        initEncryption();
        expect(isEncryptionConfigured()).toBe(true);
        expect(isCurrentKeyKnownPublic()).toBe(false);
        expect(errorLines()).toEqual([]);
        expectNoValue([PW_A, SALT_A]);
    });

    it('U-2 both missing, no ENCRYPTION_KEY_DIR: the shipped default, one error line, no value', () => {
        initEncryption();
        expect(isEncryptionConfigured()).toBe(true);
        expect(isCurrentKeyKnownPublic()).toBe(true);
        const errors = errorLines();
        expect(errors).toHaveLength(1);
        expect(errors[0]).toContain('using default values');
        expect(errors[0]).toContain('ENCRYPTION_PASSWORD');
        expect(errors[0]).toContain('ENCRYPTION_SALT');
        expectNoValue();
        // it is the shipped default: a ciphertext decrypts after an init with that pair as variables
        const c = encrypt('u2');
        useVars(SHIPPED_DEFAULT_PASSWORD, SHIPPED_DEFAULT_SALT);
        initEncryption();
        expect(decryptWithCurrentKey(c)).toBe('u2');
    });

    it('U-3 only ENCRYPTION_PASSWORD set: refuses, naming ENCRYPTION_SALT, no value', () => {
        process.env.ENCRYPTION_PASSWORD = PW_A;
        const message = initThrows();
        expect(message).toContain('ENCRYPTION_SALT is not set');
        expect(isEncryptionConfigured()).toBe(false);
        expect(defaultLines()).toEqual([]);
        expectNoValue([PW_A]);
    });

    it('U-4 only ENCRYPTION_SALT set: refuses, naming ENCRYPTION_PASSWORD, no value', () => {
        process.env.ENCRYPTION_SALT = SALT_A;
        const message = initThrows();
        expect(message).toContain('ENCRYPTION_PASSWORD is not set');
        expectNoValue([SALT_A]);
    });

    it('U-5 an empty string counts as missing: password empty and salt set refuses', () => {
        process.env.ENCRYPTION_PASSWORD = '';
        process.env.ENCRYPTION_SALT = SALT_A;
        expect(initThrows()).toContain('ENCRYPTION_PASSWORD is not set');
        expectNoValue([SALT_A]);
    });

    it('U-6 ENCRYPTION_KEY_DIR with both files: used, trimmed', () => {
        const dir = tempDir();
        writeKeyFiles(dir, `${PW_B}\n`, `  ${SALT_B}\n`);
        process.env.ENCRYPTION_KEY_DIR = dir;
        initEncryption();
        expect(errorLines()).toEqual([]);
        const c = encrypt('u6');
        useVars(PW_B, SALT_B);
        initEncryption();
        expect(decryptWithCurrentKey(c)).toBe('u6');
        expectNoValue([PW_B, SALT_B]);
    });

    it('U-7 ENCRYPTION_KEY_DIR empty and writable: generates both files 0600, a second init reuses them', () => {
        const dir = tempDir();
        process.env.ENCRYPTION_KEY_DIR = dir;
        initEncryption();
        const pwFile = path.join(dir, 'password');
        const saltFile = path.join(dir, 'salt');
        expect(fs.statSync(pwFile).mode & 0o777).toBe(0o600);
        expect(fs.statSync(saltFile).mode & 0o777).toBe(0o600);
        const pw = fs.readFileSync(pwFile, 'utf8');
        const salt = fs.readFileSync(saltFile, 'utf8');
        expect(/^[0-9a-f]{64}$/.test(salt)).toBe(true);
        expect(Buffer.from(pw, 'base64').length).toBe(32);
        expect(isCurrentKeyKnownPublic()).toBe(false);
        expect(lines.some((l) => l.level === 'info' && l.text.includes('generated a new encryption password and salt in ENCRYPTION_KEY_DIR'))).toBe(true);
        expect(defaultLines()).toEqual([]);
        const c = encrypt('u7');

        initEncryption();
        expect(fs.readFileSync(pwFile, 'utf8')).toBe(pw);
        expect(fs.readFileSync(saltFile, 'utf8')).toBe(salt);
        expect(decryptWithCurrentKey(c)).toBe('u7');
        expectNoValue([pw, salt]);
    });

    it('U-8 ENCRYPTION_KEY_DIR with only password: refuses, naming the salt file, creates nothing', () => {
        const dir = tempDir();
        writeKeyFiles(dir, PW_B, null);
        process.env.ENCRYPTION_KEY_DIR = dir;
        const message = initThrows();
        expect(message).toContain(path.join(dir, 'salt'));
        expect(fs.readdirSync(dir)).toEqual(['password']);
        expect(fs.readFileSync(path.join(dir, 'password'), 'utf8')).toBe(PW_B);
        expect(defaultLines()).toEqual([]);
        expectNoValue([PW_B]);
    });

    it.skipIf(isRoot)('U-9 ENCRYPTION_KEY_DIR empty and not writable: the shipped default, the error line names the path and EACCES', () => {
        const dir = tempDir();
        fs.chmodSync(dir, 0o500);
        process.env.ENCRYPTION_KEY_DIR = dir;
        initEncryption();
        expect(isCurrentKeyKnownPublic()).toBe(true);
        const errors = defaultLines();
        expect(errors).toHaveLength(1);
        expect(errors[0]).toContain(path.join(dir, 'password'));
        expect(errors[0]).toContain('EACCES');
        expectNoValue();
    });

    it('U-9 ENCRYPTION_KEY_DIR nonexistent: the shipped default, the error line names the path and ENOENT', () => {
        const dir = path.join(tempDir(), 'missing');
        process.env.ENCRYPTION_KEY_DIR = dir;
        initEncryption();
        expect(isEncryptionConfigured()).toBe(true);
        expect(isCurrentKeyKnownPublic()).toBe(true);
        const errors = defaultLines();
        expect(errors).toHaveLength(1);
        expect(errors[0]).toContain(path.join(dir, 'password'));
        expect(errors[0]).toContain('ENOENT');
        expect(fs.existsSync(dir)).toBe(false);
        expectNoValue();
    });

    it('U-10 variables and ENCRYPTION_KEY_DIR both set: the variables win', () => {
        const dir = tempDir();
        writeKeyFiles(dir, PW_B, SALT_B);
        useVars(PW_A, SALT_A);
        process.env.ENCRYPTION_KEY_DIR = dir;
        initEncryption();
        expect(lines.some((l) => l.level === 'info' && l.text.includes('ENCRYPTION_KEY_DIR is ignored'))).toBe(true);
        const c = encrypt('u10');
        useVars(PW_A, SALT_A);
        initEncryption();
        expect(decryptWithCurrentKey(c)).toBe('u10');
        expectNoValue([PW_A, SALT_A, PW_B, SALT_B]);
    });

    it('U-11 implied old key: a row under the default reads after a move to a new pair, and only through the old keys', () => {
        initEncryption();
        const c = encrypt('u11');
        useVars(PW_A, SALT_A);
        initEncryption();
        expect(decrypt(c)).toBe('u11');
        expect(decryptWithCurrentKey(c)).toBeNull();
        expect(decryptWithOldKeys(c)).toBe('u11');
        const fresh = encrypt('u11-new');
        clearEnv();
        initEncryption();
        expect(decrypt(fresh)).toBeNull();
    });

    it('U-12 explicit old pair plus the implied default: rows under either read after a re-init with a third pair', () => {
        initEncryption();
        const underDefault = encrypt('u12-default');
        useVars(PW_A, SALT_A);
        initEncryption();
        const underA = encrypt('u12-a');
        useVars(PW_C, SALT_C);
        process.env.ENCRYPTION_OLD_PASSWORD = PW_A;
        process.env.ENCRYPTION_OLD_SALT = SALT_A;
        initEncryption();
        expect(decrypt(underA)).toBe('u12-a');
        expect(decrypt(underDefault)).toBe('u12-default');
        expect(decryptWithCurrentKey(underA)).toBeNull();
        expect(decryptWithCurrentKey(underDefault)).toBeNull();
    });

    it('U-13 the shipped default set as variables: the error line once', () => {
        useVars(SHIPPED_DEFAULT_PASSWORD, SHIPPED_DEFAULT_SALT);
        initEncryption();
        expect(isCurrentKeyKnownPublic()).toBe(true);
        expect(defaultLines()).toHaveLength(1);
        expectNoValue();
    });

    it('U-14 only ENCRYPTION_OLD_PASSWORD set: an error line naming ENCRYPTION_OLD_SALT, no throw, the old pair not used', () => {
        useVars(PW_B, SALT_B);
        initEncryption();
        const underB = encrypt('u14');
        useVars(PW_A, SALT_A);
        process.env.ENCRYPTION_OLD_PASSWORD = PW_B;
        initEncryption();
        expect(isEncryptionConfigured()).toBe(true);
        expect(errorLines().some((t) => t.includes('ENCRYPTION_OLD_SALT'))).toBe(true);
        expect(defaultLines()).toEqual([]);
        expect(decrypt(underB)).toBeNull();
        expectNoValue([PW_A, SALT_A, PW_B, SALT_B]);
    });

    it.skipIf(isRoot).each(['salt', 'password'])('U-15 both files present, %s chmod 000: refuses with path and EACCES, no default line, files unchanged', (locked) => {
        const dir = tempDir();
        writeKeyFiles(dir, PW_B, SALT_B);
        fs.chmodSync(path.join(dir, locked), 0o000);
        process.env.ENCRYPTION_KEY_DIR = dir;
        const message = initThrows();
        expect(message).toContain(path.join(dir, locked));
        expect(message).toContain('EACCES');
        expect(defaultLines()).toEqual([]);
        expect(isEncryptionConfigured()).toBe(false);
        fs.chmodSync(path.join(dir, locked), 0o600);
        expect(fs.readdirSync(dir).sort()).toEqual(['password', 'salt']);
        expect(fs.readFileSync(path.join(dir, 'password'), 'utf8')).toBe(PW_B);
        expect(fs.readFileSync(path.join(dir, 'salt'), 'utf8')).toBe(SALT_B);
        expectNoValue([PW_B, SALT_B]);
    });

    it('U-16 password a directory: refuses with the path and EISDIR', () => {
        const dir = tempDir();
        fs.mkdirSync(path.join(dir, 'password'));
        writeKeyFiles(dir, null, SALT_B);
        process.env.ENCRYPTION_KEY_DIR = dir;
        const message = initThrows();
        expect(message).toContain(path.join(dir, 'password'));
        expect(message).toContain('EISDIR');
        expect(defaultLines()).toEqual([]);
        expectNoValue([SALT_B]);
    });

    it.each([['empty', ''], ['whitespace only', ' \n\t\n']])('U-16 salt %s beside a present password: refuses with the path and empty', (_name, content) => {
        const dir = tempDir();
        writeKeyFiles(dir, PW_B, content);
        process.env.ENCRYPTION_KEY_DIR = dir;
        const message = initThrows();
        expect(message).toContain(path.join(dir, 'salt'));
        expect(message).toContain(': empty');
        expect(defaultLines()).toEqual([]);
        expectNoValue([PW_B]);
    });

    describe('U-17 EEXIST on the password create: re-read', () => {
        it('another process wrote both files: that pair is used', () => {
            const dir = tempDir();
            process.env.ENCRYPTION_KEY_DIR = dir;
            const ops = fileOps({
                write: (file) => {
                    if (file === path.join(dir, 'password')) {
                        writeKeyFiles(dir, PW_C, SALT_C);
                        throw errnoError('EEXIST');
                    }
                }
            });
            initEncryption(ops);
            expect(defaultLines()).toEqual([]);
            const c = encrypt('u17');
            useVars(PW_C, SALT_C);
            initEncryption();
            expect(decryptWithCurrentKey(c)).toBe('u17');
            expectNoValue([PW_C, SALT_C]);
        });

        it('only password written: refuses after the bounded re-reads, naming the salt file', () => {
            const dir = tempDir();
            process.env.ENCRYPTION_KEY_DIR = dir;
            const ops = fileOps({
                write: (file) => {
                    if (file === path.join(dir, 'password')) {
                        writeKeyFiles(dir, PW_C, null);
                        throw errnoError('EEXIST');
                    }
                }
            });
            const start = Date.now();
            const message = initThrows(ops);
            expect(Date.now() - start).toBeLessThan(2000);
            expect(message).toContain(path.join(dir, 'salt'));
            expect(fs.readdirSync(dir)).toEqual(['password']);
            expect(defaultLines()).toEqual([]);
            expectNoValue([PW_C]);
        });

        it.skipIf(isRoot)('password written and chmod 000: refuses naming EACCES', () => {
            const dir = tempDir();
            process.env.ENCRYPTION_KEY_DIR = dir;
            const ops = fileOps({
                write: (file) => {
                    if (file === path.join(dir, 'password')) {
                        writeKeyFiles(dir, PW_C, null);
                        fs.chmodSync(file, 0o000);
                        throw errnoError('EEXIST');
                    }
                }
            });
            const message = initThrows(ops);
            expect(message).toContain(path.join(dir, 'password'));
            expect(message).toContain('EACCES');
            expect(defaultLines()).toEqual([]);
            expectNoValue([PW_C]);
        });
    });

    describe('U-18 partial generation', () => {
        it('the salt create fails with ENOSPC: the shipped default, the line names the salt path and ENOSPC, no key file left', () => {
            const dir = tempDir();
            process.env.ENCRYPTION_KEY_DIR = dir;
            const written: string[] = [];
            const ops = fileOps({
                write: (file, data) => {
                    written.push(data);
                    if (file === path.join(dir, 'salt')) throw errnoError('ENOSPC');
                }
            });
            initEncryption(ops);
            expect(isCurrentKeyKnownPublic()).toBe(true);
            const errors = defaultLines();
            expect(errors).toHaveLength(1);
            expect(errors[0]).toContain(path.join(dir, 'salt'));
            expect(errors[0]).toContain('ENOSPC');
            expect(fs.readdirSync(dir)).toEqual([]);
            expect(written).toHaveLength(2);
            expectNoValue(written);
        });

        it('and the removal of password fails with EACCES: refuses, naming both paths and both codes', () => {
            const dir = tempDir();
            process.env.ENCRYPTION_KEY_DIR = dir;
            const written: string[] = [];
            const ops = fileOps({
                write: (file, data) => {
                    written.push(data);
                    if (file === path.join(dir, 'salt')) throw errnoError('ENOSPC');
                },
                unlink: () => { throw errnoError('EACCES'); }
            });
            const message = initThrows(ops);
            expect(message).toContain(path.join(dir, 'salt'));
            expect(message).toContain('ENOSPC');
            expect(message).toContain(path.join(dir, 'password'));
            expect(message).toContain('EACCES');
            expect(defaultLines()).toEqual([]);
            expect(written).toHaveLength(2);
            expectNoValue(written);
        });
    });

    it('U-19 the README example pair as variables: configured, the error line exactly once, no value', () => {
        useVars(README_EXAMPLE_PASSWORD, README_EXAMPLE_SALT);
        initEncryption();
        expect(isEncryptionConfigured()).toBe(true);
        expect(isCurrentKeyKnownPublic()).toBe(true);
        expect(defaultLines()).toHaveLength(1);
        expectNoValue();
    });

    it('U-19 the README example pair in ENCRYPTION_KEY_DIR files: the error line exactly once, no value', () => {
        const dir = tempDir();
        writeKeyFiles(dir, `${README_EXAMPLE_PASSWORD}\n`, `${README_EXAMPLE_SALT}\n`);
        process.env.ENCRYPTION_KEY_DIR = dir;
        initEncryption();
        expect(isCurrentKeyKnownPublic()).toBe(true);
        expect(defaultLines()).toHaveLength(1);
        expectNoValue();
    });

    it('U-20 implied README old key: a row under the README pair reads after a move, only through the old keys', () => {
        useVars(README_EXAMPLE_PASSWORD, README_EXAMPLE_SALT);
        initEncryption();
        const underReadme = encrypt('u20');
        useVars(PW_A, SALT_A);
        initEncryption();
        expect(decrypt(underReadme)).toBe('u20');
        expect(decryptWithCurrentKey(underReadme)).toBeNull();
        expect(decryptWithOldKeys(underReadme)).toBe('u20');
    });

    it('U-20 current pair the shipped default: the README pair is an old key, the current pair is never also an old key', () => {
        useVars(README_EXAMPLE_PASSWORD, README_EXAMPLE_SALT);
        initEncryption();
        const underReadme = encrypt('u20-readme');
        clearEnv();
        initEncryption();
        const underDefault = encrypt('u20-default');
        expect(decryptWithOldKeys(underReadme)).toBe('u20-readme');
        expect(decryptWithCurrentKey(underReadme)).toBeNull();
        expect(decryptWithCurrentKey(underDefault)).toBe('u20-default');
        expect(decryptWithOldKeys(underDefault)).toBeNull();
    });

    it('U-21 rebom-backend/README.md contains none of the known public values', () => {
        // No skip when the file is absent: the image build must keep README.md (.dockerignore !README.md)
        const readme = fs.readFileSync(path.resolve(__dirname, '../../README.md'), 'utf8');
        const values: [string, string][] = [
            ['README_EXAMPLE_PASSWORD', README_EXAMPLE_PASSWORD],
            ['README_EXAMPLE_SALT', README_EXAMPLE_SALT],
            ['SHIPPED_DEFAULT_PASSWORD', SHIPPED_DEFAULT_PASSWORD],
            ['SHIPPED_DEFAULT_SALT', SHIPPED_DEFAULT_SALT],
        ];
        for (const [name, value] of values) {
            expect(readme.includes(value), `README.md contains the value of ${name}`).toBe(false);
        }
    });

    describe('FDAW-583 3.2 the error line wording', () => {
        it('keeps the grepped substring and no longer says the variables are not set', () => {
            expect(PUBLIC_KEY_ERROR_LINE).toContain('using default values');
            expect(PUBLIC_KEY_ERROR_LINE).not.toContain('are not set');
        });

        it('no variables and no ENCRYPTION_KEY_DIR: the logged line starts with the constant, no value', () => {
            initEncryption();
            const errors = defaultLines();
            expect(errors).toHaveLength(1);
            expect(errors[0].startsWith(PUBLIC_KEY_ERROR_LINE)).toBe(true);
            expectNoValue();
        });

        it.skipIf(isRoot)('key directory not writable: the logged line starts with the constant, no value', () => {
            const dir = tempDir();
            fs.chmodSync(dir, 0o500);
            process.env.ENCRYPTION_KEY_DIR = dir;
            initEncryption();
            const errors = defaultLines();
            expect(errors).toHaveLength(1);
            expect(errors[0].startsWith(PUBLIC_KEY_ERROR_LINE)).toBe(true);
            expectNoValue();
        });

        it('a known pair set in the variables: the logged line starts with the constant, no value', () => {
            useVars(README_EXAMPLE_PASSWORD, README_EXAMPLE_SALT);
            initEncryption();
            const errors = defaultLines();
            expect(errors).toHaveLength(1);
            expect(errors[0].startsWith(PUBLIC_KEY_ERROR_LINE)).toBe(true);
            expectNoValue();
        });
    });

    /**
     * FDAW-583 3.3 (amends FDAW-538 design 3.1 step 2): while another rebom process may still be writing
     * the key files (an empty file, or one file present and the other absent, either order: FDAW-591 3.6), the first read and the re-read
     * after an EEXIST wait, then apply the unchanged rules. Other unusable codes refuse without waiting.
     */
    describe('U-22 key files being written by another process', () => {
        const DIR = '/rebom-u22-keys';
        const PW_FILE = path.join(DIR, 'password');
        const SALT_FILE = path.join(DIR, 'salt');

        /** One step of a scripted read: the content, or an error code thrown by readFileSync. */
        type Step = string | { code: string };

        /**
         * KeyFileOps whose reads follow a script per file (the last step repeats) and whose writes are
         * recorded; the exclusive create of password throws EEXIST (another process created it first).
         */
        function scriptedOps(pwSteps: Step[], saltSteps: Step[]) {
            const reads = { [PW_FILE]: 0, [SALT_FILE]: 0 } as Record<string, number>;
            const writes: string[] = [];
            const scripts: Record<string, Step[]> = { [PW_FILE]: pwSteps, [SALT_FILE]: saltSteps };
            const ops: KeyFileOps = {
                readFileSync: (file) => {
                    const script = scripts[file];
                    if (!script) throw errnoError('ENOENT');
                    const step = script[Math.min(reads[file], script.length - 1)];
                    reads[file]++;
                    if (typeof step === 'string') return step;
                    throw errnoError(step.code);
                },
                writeFileSync: (file) => {
                    writes.push(file);
                    if (file === PW_FILE) throw errnoError('EEXIST');
                    throw new Error('U-22: unexpected write of ' + file);
                },
                unlinkSync: (file) => {
                    throw new Error('U-22: unexpected unlink of ' + file);
                },
            };
            return { ops, reads, writes };
        }

        const ABSENT: Step = { code: 'ENOENT' };

        function expectPairUsed(password: string, salt: string) {
            expect(isEncryptionConfigured()).toBe(true);
            expect(defaultLines()).toEqual([]);
            const c = encrypt('u22');
            useVars(password, salt);
            initEncryption();
            expect(decryptWithCurrentKey(c)).toBe('u22');
        }

        it('(a) first read: password empty for two reads, then the pair: that pair is used, nothing written', () => {
            process.env.ENCRYPTION_KEY_DIR = DIR;
            const { ops, writes } = scriptedOps(['', '', PW_B], [ABSENT, ABSENT, SALT_B]);
            initEncryption(ops);
            expect(writes).toEqual([]);
            expectPairUsed(PW_B, SALT_B);
            expectNoValue([PW_B, SALT_B]);
        });

        it('(b) first read: salt empty beside a present password for two reads, then the pair: used', () => {
            process.env.ENCRYPTION_KEY_DIR = DIR;
            const { ops, writes } = scriptedOps([PW_C], ['', '', SALT_C]);
            initEncryption(ops);
            expect(writes).toEqual([]);
            expectPairUsed(PW_C, SALT_C);
            expectNoValue([PW_C, SALT_C]);
        });

        it('(c) EEXIST on the password create, then password empty for three reads, then the pair: used', () => {
            process.env.ENCRYPTION_KEY_DIR = DIR;
            const { ops, writes } = scriptedOps([ABSENT, '', '', '', PW_A], [ABSENT, ABSENT, ABSENT, ABSENT, SALT_A]);
            initEncryption(ops);
            expect(writes).toEqual([PW_FILE]);
            expectPairUsed(PW_A, SALT_A);
            expectNoValue([PW_A, SALT_A]);
        });

        it('(d) password stays empty, salt absent: refuses with the password path and empty in under 2 s', () => {
            process.env.ENCRYPTION_KEY_DIR = DIR;
            const { ops, writes } = scriptedOps([''], [ABSENT]);
            const start = Date.now();
            const message = initThrows(ops);
            expect(Date.now() - start).toBeLessThan(2000);
            expect(message).toContain(PW_FILE + ': empty');
            expect(writes).toEqual([]);
            expect(isEncryptionConfigured()).toBe(false);
            expect(defaultLines()).toEqual([]);
            expectNoValue();
        });

        it('(e) password present and salt absent on every read: refuses naming the salt path in under 2 s', () => {
            process.env.ENCRYPTION_KEY_DIR = DIR;
            const { ops, reads, writes } = scriptedOps([PW_B], [ABSENT]);
            const start = Date.now();
            const message = initThrows(ops);
            expect(Date.now() - start).toBeLessThan(2000);
            expect(message).toContain(SALT_FILE);
            expect(reads[PW_FILE]).toBe(11);
            expect(writes).toEqual([]);
            expect(defaultLines()).toEqual([]);
            expectNoValue([PW_B]);
        });

        it('(f) EEXIST, then both files absent on every re-read: refuses with EEXIST', () => {
            process.env.ENCRYPTION_KEY_DIR = DIR;
            const { ops, writes } = scriptedOps([ABSENT], [ABSENT]);
            const message = initThrows(ops);
            expect(message).toContain(PW_FILE);
            expect(message).toContain('EEXIST');
            expect(writes).toEqual([PW_FILE]);
            expect(defaultLines()).toEqual([]);
            expectNoValue();
        });

        it('(g) password EISDIR, salt absent: refuses at once after one read of each file', () => {
            process.env.ENCRYPTION_KEY_DIR = DIR;
            const { ops, reads, writes } = scriptedOps([{ code: 'EISDIR' }], [ABSENT]);
            const start = Date.now();
            const message = initThrows(ops);
            expect(Date.now() - start).toBeLessThan(100);
            expect(message).toContain(PW_FILE);
            expect(message).toContain('EISDIR');
            expect(reads).toEqual({ [PW_FILE]: 1, [SALT_FILE]: 1 });
            expect(writes).toEqual([]);
            expect(defaultLines()).toEqual([]);
        });

        it('(g) salt EACCES beside a present password: refuses at once after one read of each file', () => {
            process.env.ENCRYPTION_KEY_DIR = DIR;
            const { ops, reads, writes } = scriptedOps([PW_B], [{ code: 'EACCES' }]);
            const start = Date.now();
            const message = initThrows(ops);
            expect(Date.now() - start).toBeLessThan(100);
            expect(message).toContain(SALT_FILE);
            expect(message).toContain('EACCES');
            expect(reads).toEqual({ [PW_FILE]: 1, [SALT_FILE]: 1 });
            expect(writes).toEqual([]);
            expect(defaultLines()).toEqual([]);
            expectNoValue([PW_B]);
        });

        it('(h) first read: password absent for two reads while the salt is there, then the pair: used, nothing written', () => {
            process.env.ENCRYPTION_KEY_DIR = DIR;
            const { ops, writes } = scriptedOps([ABSENT, ABSENT, PW_B], [SALT_B]);
            initEncryption(ops);
            expect(writes).toEqual([]);
            expectPairUsed(PW_B, SALT_B);
            expectNoValue([PW_B, SALT_B]);
        });

        it('(i) password absent and salt present on every read: refuses naming the password path in under 2 s', () => {
            process.env.ENCRYPTION_KEY_DIR = DIR;
            const { ops, reads, writes } = scriptedOps([ABSENT], [SALT_B]);
            const start = Date.now();
            const message = initThrows(ops);
            expect(Date.now() - start).toBeLessThan(2000);
            expect(message).toContain(PW_FILE + ' is not set but ' + SALT_FILE + ' is');
            expect(reads[PW_FILE]).toBe(11);
            expect(writes).toEqual([]);
            expect(defaultLines()).toEqual([]);
            expectNoValue([SALT_B]);
        });
    });

    /**
     * FDAW-591 3.5 (amends FDAW-538 design 3.1 step 2): a key file the exclusive create made but the write after it
     * could not fill (a full disk) is removed, salt before password, before the fall-through to the shipped default;
     * a removal that fails refuses to start. A failure of the open itself (syscall 'open') created nothing and removes
     * nothing of that file.
     */
    describe('U-23 a key file created but not written', () => {
        /**
         * The real file operations; a write of `failing` first creates the file exclusively with `content(data)` and then
         * throws ENOSPC from the write, so the real write after the override is not reached. Every written value is
         * recorded, and so is every unlink.
         */
        function failingWrite(failing: string, content: (data: string) => string, unlinkErr?: string) {
            const written: string[] = [];
            const unlinked: string[] = [];
            const ops = fileOps({
                write: (file, data) => {
                    written.push(data);
                    if (file === failing) {
                        fs.writeFileSync(file, content(data), { flag: 'wx', mode: 0o600 });
                        throw errnoError('ENOSPC', 'write');
                    }
                },
                unlink: (file) => {
                    unlinked.push(file);
                    if (unlinkErr) throw errnoError(unlinkErr);
                }
            });
            return { ops, written, unlinked };
        }

        it('(a) password created empty, write fails: no key file left, the default line, and the next start generates', () => {
            const dir = tempDir();
            process.env.ENCRYPTION_KEY_DIR = dir;
            const pwFile = path.join(dir, 'password');
            const { ops, written } = failingWrite(pwFile, () => '');
            initEncryption(ops);
            expect(isCurrentKeyKnownPublic()).toBe(true);
            const errors = defaultLines();
            expect(errors).toHaveLength(1);
            expect(errors[0]).toContain('using default values');
            expect(errors[0]).toContain(pwFile);
            expect(errors[0]).toContain('ENOSPC');
            expect(fs.readdirSync(dir)).toEqual([]);
            expectNoValue(written);

            lines = [];
            initEncryption();
            expect(lines.some((l) => l.level === 'info' && l.text.includes('generated a new encryption password and salt in ENCRYPTION_KEY_DIR'))).toBe(true);
            expect(fs.readdirSync(dir).sort()).toEqual(['password', 'salt']);
            expect(isCurrentKeyKnownPublic()).toBe(false);
        });

        it('(b) password created holding part of the value, write fails: no key file left, the default line, no value', () => {
            const dir = tempDir();
            process.env.ENCRYPTION_KEY_DIR = dir;
            const pwFile = path.join(dir, 'password');
            const { ops, written } = failingWrite(pwFile, (data) => data.slice(0, 10));
            initEncryption(ops);
            expect(fs.readdirSync(dir)).toEqual([]);
            const errors = defaultLines();
            expect(errors).toHaveLength(1);
            expect(errors[0]).toContain(pwFile);
            expect(errors[0]).toContain('ENOSPC');
            expect(written).toHaveLength(1);
            expectNoValue([...written, written[0].slice(0, 10)]);
        });

        it('(c) password written, salt created empty, salt write fails: no key file left, the line names the salt path', () => {
            const dir = tempDir();
            process.env.ENCRYPTION_KEY_DIR = dir;
            const saltFile = path.join(dir, 'salt');
            const { ops, written } = failingWrite(saltFile, () => '');
            initEncryption(ops);
            expect(fs.readdirSync(dir)).toEqual([]);
            const errors = defaultLines();
            expect(errors).toHaveLength(1);
            expect(errors[0]).toContain(saltFile);
            expect(errors[0]).toContain('ENOSPC');
            expect(written).toHaveLength(2);
            expectNoValue(written);
        });

        it('(d) password created empty, write fails, and its removal fails with EACCES: refuses, naming the path and both codes', () => {
            const dir = tempDir();
            process.env.ENCRYPTION_KEY_DIR = dir;
            const pwFile = path.join(dir, 'password');
            const { ops, written } = failingWrite(pwFile, () => '', 'EACCES');
            const message = initThrows(ops);
            expect(message).toContain(pwFile);
            expect(message).toContain('ENOSPC');
            expect(message).toContain('EACCES');
            expect(defaultLines()).toEqual([]);
            expect(isEncryptionConfigured()).toBe(false);
            expectNoValue(written);
        });

        it('(e) the password create fails at the open: nothing removed, the default line names the password path and EACCES', () => {
            const dir = tempDir();
            process.env.ENCRYPTION_KEY_DIR = dir;
            const pwFile = path.join(dir, 'password');
            const unlinked: string[] = [];
            const ops = fileOps({
                write: (file) => {
                    if (file === pwFile) throw errnoError('EACCES', 'open');
                },
                unlink: (file) => { unlinked.push(file); }
            });
            initEncryption(ops);
            expect(unlinked).toEqual([]);
            const errors = defaultLines();
            expect(errors).toHaveLength(1);
            expect(errors[0]).toContain(pwFile);
            expect(errors[0]).toContain('EACCES');
            expect(fs.readdirSync(dir)).toEqual([]);
            expectNoValue();
        });

        it('(f) the salt create fails at the open: only the password is removed', () => {
            const dir = tempDir();
            process.env.ENCRYPTION_KEY_DIR = dir;
            const pwFile = path.join(dir, 'password');
            const saltFile = path.join(dir, 'salt');
            const unlinked: string[] = [];
            const written: string[] = [];
            const ops = fileOps({
                write: (file, data) => {
                    written.push(data);
                    if (file === saltFile) throw errnoError('ENOSPC', 'open');
                },
                unlink: (file) => { unlinked.push(file); }
            });
            initEncryption(ops);
            expect(unlinked).toEqual([pwFile]);
            expect(fs.readdirSync(dir)).toEqual([]);
            const errors = defaultLines();
            expect(errors).toHaveLength(1);
            expect(errors[0]).toContain(saltFile);
            expect(errors[0]).toContain('ENOSPC');
            expectNoValue(written);
        });
    });
});
