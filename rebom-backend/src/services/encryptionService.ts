import crypto from 'crypto';
import fs from 'fs';
import path from 'path';
import { logger } from '../logger';
import { KNOWN_PUBLIC_PAIRS, SHIPPED_DEFAULT_PASSWORD, SHIPPED_DEFAULT_SALT } from './encryptionDefaults';

const ALGORITHM = 'aes-256-gcm';
const KEY_LENGTH = 32; // 256 bits
const IV_LENGTH = 12; // 96 bits (recommended for GCM)
const AUTH_TAG_LENGTH = 16; // 128 bits
const PBKDF2_ITERATIONS = 100_000;
const PBKDF2_DIGEST = 'sha256';

/** The two files of ENCRYPTION_KEY_DIR. */
export const KEY_FILE_PASSWORD = 'password';
export const KEY_FILE_SALT = 'salt';

/** Re-reads while another process may still be writing the key files (FDAW-538 design 3.1 step 2, as amended by FDAW-583 3.3 and FDAW-591 3.5, 3.6). */
const RACE_REREADS = 10;
const RACE_REREAD_WAIT_MS = 100;

/**
 * The error line for a public key: no variables, no usable key directory, or a resolved pair that is a
 * known public pair. Keep `using default values`: the operator's log check greps for it (FDAW-538 3.1).
 * Never add a value to it.
 */
export const PUBLIC_KEY_ERROR_LINE = 'Encryption service: the encryption key in use is publicly known -- using default values or another published password and salt. Anyone with a copy of this database can read the integration keys stored in it. Set both ENCRYPTION_PASSWORD and ENCRYPTION_SALT, or ENCRYPTION_KEY_DIR (see the installation docs).';

/** The file operations initEncryption uses on ENCRYPTION_KEY_DIR; a parameter so the tests can make them fail. */
export interface KeyFileOps {
  readFileSync(file: string, encoding: 'utf8'): string;
  writeFileSync(file: string, data: string, options: { flag: string; mode: number }): void;
  unlinkSync(file: string): void;
}

const realKeyFileOps: KeyFileOps = {
  readFileSync: (file, encoding) => fs.readFileSync(file, encoding),
  writeFileSync: (file, data, options) => fs.writeFileSync(file, data, options),
  unlinkSync: (file) => fs.unlinkSync(file),
};

let currentKey: Buffer = Buffer.alloc(0);
let oldKeys: Buffer[] = [];
let currentIsKnownPublic = false;
let initialized = false;

// Derived keys of the known public pairs, so a re-init does not derive them again.
const publicKeyCache = new Map<string, Buffer>();

/**
 * Derives an AES-256 key from a password and hex-encoded salt using PBKDF2.
 */
function deriveKey(password: string, saltHex: string): Buffer {
  const salt = Buffer.from(saltHex, 'hex');
  return crypto.pbkdf2Sync(password, salt, PBKDF2_ITERATIONS, KEY_LENGTH, PBKDF2_DIGEST);
}

function derivePublicKey(index: number): Buffer {
  const pair = KNOWN_PUBLIC_PAIRS[index];
  const cacheKey = String(index);
  let key = publicKeyCache.get(cacheKey);
  if (!key) {
    key = deriveKey(pair.password, pair.salt);
    publicKeyCache.set(cacheKey, key);
  }
  return key;
}

/** Index in KNOWN_PUBLIC_PAIRS of the pair equal to (password, salt), or -1. */
function knownPublicPairIndex(password: string, salt: string): number {
  return KNOWN_PUBLIC_PAIRS.findIndex((p) => p.password === password && p.salt === salt);
}

function errorCode(err: unknown): string {
  const code = (err as NodeJS.ErrnoException | null)?.code;
  return typeof code === 'string' && code !== '' ? code : 'unknown';
}

function halfSetMessage(missing: string, present: string): string {
  return `Encryption service: ${missing} is not set but ${present} is. Set both or neither; rebom does not start with one of them.`;
}

function unusableFileMessage(file: string, code: string): string {
  return `Encryption service: cannot use key file ${file}: ${code}. Fix its permissions or content, or remove it; rebom does not start on the public default while a key file exists.`;
}

type KeyFileState =
  | { kind: 'absent' }
  | { kind: 'present'; value: string }
  | { kind: 'unusable'; code: string };

function readKeyFile(ops: KeyFileOps, file: string): KeyFileState {
  let content: string;
  try {
    content = ops.readFileSync(file, 'utf8');
  } catch (err) {
    const code = errorCode(err);
    return code === 'ENOENT' ? { kind: 'absent' } : { kind: 'unusable', code };
  }
  const value = String(content).trim();
  return value === '' ? { kind: 'unusable', code: 'empty' } : { kind: 'present', value };
}

type KeyDirResult =
  | { kind: 'pair'; password: string; salt: string }
  // No key file exists (and none could be created); `detail` names the path and the code.
  | { kind: 'none'; detail?: string };

/** Applies the rules of design 3.1 step 2 to the two files; throws on every case that refuses to start. */
function classifyKeyFiles(pwFile: string, pw: KeyFileState, saltFile: string, salt: KeyFileState): KeyDirResult | 'absent' {
  if (pw.kind === 'unusable') throw new Error(unusableFileMessage(pwFile, pw.code));
  if (salt.kind === 'unusable') throw new Error(unusableFileMessage(saltFile, salt.code));
  if (pw.kind === 'present' && salt.kind === 'present') return { kind: 'pair', password: pw.value, salt: salt.value };
  if (pw.kind === 'present') throw new Error(halfSetMessage(saltFile, pwFile));
  if (salt.kind === 'present') throw new Error(halfSetMessage(pwFile, saltFile));
  return 'absent';
}

function sleepSync(ms: number): void {
  Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, ms);
}

function isEmpty(s: KeyFileState): boolean {
  return s.kind === 'unusable' && s.code === 'empty';
}

/**
 * Whether another rebom process may still be writing the key files: either file is empty (created by an exclusive
 * create, not yet written), or one file is there and the other not: the password before the salt is written, or a salt
 * read after a password read that came just before the other process wrote both (the two reads are not one snapshot).
 */
function beingWritten(pw: KeyFileState, salt: KeyFileState): boolean {
  return isEmpty(pw) || isEmpty(salt)
    || (pw.kind === 'present' && salt.kind === 'absent')
    || (pw.kind === 'absent' && salt.kind === 'present');
}

/**
 * Reads both key files; while they look like being written, re-reads both up to RACE_REREADS times,
 * RACE_REREAD_WAIT_MS apart. Returns the last read; the caller applies the rules to it unchanged.
 */
function readSettled(ops: KeyFileOps, pwFile: string, saltFile: string): { pw: KeyFileState; salt: KeyFileState } {
  let pw = readKeyFile(ops, pwFile);
  let salt = readKeyFile(ops, saltFile);
  for (let i = 0; i < RACE_REREADS && beingWritten(pw, salt); i++) {
    sleepSync(RACE_REREAD_WAIT_MS);
    pw = readKeyFile(ops, pwFile);
    salt = readKeyFile(ops, saltFile);
  }
  return { pw, salt };
}

/** Another process created a key file first: read both again, waiting a little while it writes them. */
function rereadAfterRace(ops: KeyFileOps, pwFile: string, saltFile: string): KeyDirResult {
  const { pw, salt } = readSettled(ops, pwFile, saltFile);
  const result = classifyKeyFiles(pwFile, pw, saltFile, salt);
  if (result === 'absent') {
    // The file that was there a moment ago is gone again: nothing usable is known to exist, and
    // falling back here would be a guess. Refuse rather than start on the public default.
    throw new Error(unusableFileMessage(pwFile, 'EEXIST'));
  }
  return result;
}

/**
 * Whether a failed exclusive create made the file: writeFileSync opens with O_EXCL (syscall 'open'), then writes and
 * closes, so only a failure of the open itself leaves nothing behind. An error without a syscall counts as made.
 */
function createdBeforeFailure(err: unknown): boolean {
  return (err as NodeJS.ErrnoException | null)?.syscall !== 'open';
}

/**
 * A create of `failedFile` failed with `code` (not EEXIST): remove `created` in order (ENOENT counts as removed).
 * All removed: no key file of this call is left (step 3). A removal failed: refuse, naming paths and codes only.
 */
function noKeyFileLeft(ops: KeyFileOps, failedFile: string, code: string, created: string[]): KeyDirResult {
  const left: string[] = [];
  for (const file of created) {
    try {
      ops.unlinkSync(file);
    } catch (unlinkErr) {
      const unlinkCode = errorCode(unlinkErr);
      if (unlinkCode !== 'ENOENT') left.push(`key file ${file}: ${unlinkCode}`);
    }
  }
  if (left.length > 0) {
    throw new Error(`Encryption service: cannot create key file ${failedFile}: ${code}, and cannot remove ${left.join(', ')} created a moment before. Remove it or fix the directory; rebom does not start with a key file it could not write.`);
  }
  return { kind: 'none', detail: `${failedFile}: ${code}` };
}

/** ENCRYPTION_KEY_DIR (design 3.1 step 2): use, generate, refuse, or report that no key file exists. */
function resolveKeyDir(dir: string, ops: KeyFileOps): KeyDirResult {
  const pwFile = path.join(dir, KEY_FILE_PASSWORD);
  const saltFile = path.join(dir, KEY_FILE_SALT);

  const first = readSettled(ops, pwFile, saltFile);
  const found = classifyKeyFiles(pwFile, first.pw, saltFile, first.salt);
  if (found !== 'absent') return found;

  // Both absent: generate. Exclusive create, so two starts can never produce two keys.
  const password = crypto.randomBytes(32).toString('base64');
  const salt = crypto.randomBytes(32).toString('hex');
  try {
    ops.writeFileSync(pwFile, password, { flag: 'wx', mode: 0o600 });
  } catch (err) {
    const code = errorCode(err);
    if (code === 'EEXIST') return rereadAfterRace(ops, pwFile, saltFile);
    return noKeyFileLeft(ops, pwFile, code, createdBeforeFailure(err) ? [pwFile] : []);
  }
  try {
    ops.writeFileSync(saltFile, salt, { flag: 'wx', mode: 0o600 });
  } catch (err) {
    const code = errorCode(err);
    if (code === 'EEXIST') return rereadAfterRace(ops, pwFile, saltFile);
    return noKeyFileLeft(ops, saltFile, code, createdBeforeFailure(err) ? [saltFile, pwFile] : [pwFile]);
  }
  logger.info('Encryption service: generated a new encryption password and salt in ENCRYPTION_KEY_DIR');
  return { kind: 'pair', password, salt };
}

/**
 * Initializes the encryption service. Must be called before encrypt/decrypt operations.
 *
 * The current pair (FDAW-538 design 3.1), a variable that is unset or empty counting as missing:
 *   1. ENCRYPTION_PASSWORD and ENCRYPTION_SALT, when both are set (one of them alone: refuses to start);
 *   2. else ENCRYPTION_KEY_DIR: its files `password` and `salt`, generated when neither exists; refuses to
 *      start when key material is there but cannot be used, waiting up to about one second while another
 *      rebom process is writing them;
 *   3. else the public shipped default, with an error line.
 * A current pair equal to a known public pair (encryptionDefaults.ts) also logs that error line.
 * The salt is hex-encoded, at least 16 bytes (32 hex characters).
 *
 * Old keys, tried by decrypt() after the current key: ENCRYPTION_OLD_PASSWORD and ENCRYPTION_OLD_SALT
 * (both, for a rotation of your own), then each known public pair that is not the current pair.
 *
 * @param fileOps the key-directory file operations (tests only)
 * @throws when rebom must not start (a half-set pair, an unusable key file, a short salt)
 */
export function initEncryption(fileOps: KeyFileOps = realKeyFileOps): void {
  initialized = false;

  const envPassword = process.env.ENCRYPTION_PASSWORD;
  const envSalt = process.env.ENCRYPTION_SALT;
  const keyDir = process.env.ENCRYPTION_KEY_DIR;

  let password: string;
  let salt: string;
  let publicLineLogged = false;

  if (envPassword && envSalt) {
    password = envPassword;
    salt = envSalt;
    if (keyDir) {
      logger.info('Encryption service: ENCRYPTION_PASSWORD and ENCRYPTION_SALT are set; ENCRYPTION_KEY_DIR is ignored');
    }
  } else if (envPassword) {
    throw new Error(halfSetMessage('ENCRYPTION_SALT', 'ENCRYPTION_PASSWORD'));
  } else if (envSalt) {
    throw new Error(halfSetMessage('ENCRYPTION_PASSWORD', 'ENCRYPTION_SALT'));
  } else {
    const fromDir: KeyDirResult = keyDir ? resolveKeyDir(keyDir, fileOps) : { kind: 'none' };
    if (fromDir.kind === 'pair') {
      password = fromDir.password;
      salt = fromDir.salt;
    } else {
      password = SHIPPED_DEFAULT_PASSWORD;
      salt = SHIPPED_DEFAULT_SALT;
      logger.error(fromDir.detail
        ? `${PUBLIC_KEY_ERROR_LINE} Could not create key file ${fromDir.detail}.`
        : PUBLIC_KEY_ERROR_LINE);
      publicLineLogged = true;
    }
  }

  if (salt.length < 32) {
    throw new Error('ENCRYPTION_SALT must be at least 16 bytes (32 hex characters)');
  }

  const publicIndex = knownPublicPairIndex(password, salt);
  if (publicIndex >= 0 && !publicLineLogged) {
    logger.error(PUBLIC_KEY_ERROR_LINE);
  }

  const keys: Buffer[] = [];
  const oldPassword = process.env.ENCRYPTION_OLD_PASSWORD;
  const oldSalt = process.env.ENCRYPTION_OLD_SALT;
  if (oldPassword && oldSalt) {
    keys.push(deriveKey(oldPassword, oldSalt));
  } else if (oldPassword) {
    logger.error('Encryption service: ENCRYPTION_OLD_SALT is not set but ENCRYPTION_OLD_PASSWORD is; the old key is ignored. Set both or neither.');
  } else if (oldSalt) {
    logger.error('Encryption service: ENCRYPTION_OLD_PASSWORD is not set but ENCRYPTION_OLD_SALT is; the old key is ignored. Set both or neither.');
  }
  KNOWN_PUBLIC_PAIRS.forEach((_, i) => {
    if (i !== publicIndex) keys.push(derivePublicKey(i));
  });

  currentKey = publicIndex >= 0 ? derivePublicKey(publicIndex) : deriveKey(password, salt);
  oldKeys = keys;
  currentIsKnownPublic = publicIndex >= 0;
  initialized = true;

  logger.info(oldPassword && oldSalt
    ? 'Encryption service: Initialized with new and old keys (rotation enabled)'
    : 'Encryption service: Initialized with new key and the known public keys as old keys');
}

/**
 * Returns whether the encryption service is initialized and ready.
 */
export function isEncryptionConfigured(): boolean {
  return initialized;
}

/** Whether the current pair is a known public pair (re-encrypting to it would protect nothing). */
export function isCurrentKeyKnownPublic(): boolean {
  return initialized && currentIsKnownPublic;
}

/** How many old keys decrypt() tries after the current key. */
export function oldKeyCount(): number {
  return initialized ? oldKeys.length : 0;
}

function requireInitialized(): void {
  if (!isEncryptionConfigured()) {
    throw new Error('Encryption service not initialized -- call initEncryption() first');
  }
}

/**
 * Encrypts plaintext using AES-256-GCM with the current key.
 *
 * Output format (hex-encoded): IV (12 bytes) + ciphertext + authTag (16 bytes)
 *
 * @param plainText - string to encrypt
 * @returns hex-encoded ciphertext
 * @throws if encryption service is not initialized
 */
export function encrypt(plainText: string): string {
  requireInitialized();

  const iv = crypto.randomBytes(IV_LENGTH);
  const cipher = crypto.createCipheriv(ALGORITHM, currentKey, iv, { authTagLength: AUTH_TAG_LENGTH });

  const encrypted = Buffer.concat([
    cipher.update(plainText, 'utf8'),
    cipher.final()
  ]);

  const authTag = cipher.getAuthTag();

  // Format: IV + ciphertext + authTag
  return Buffer.concat([iv, encrypted, authTag]).toString('hex');
}

/**
 * Decrypts hex-encoded ciphertext with the current key only.
 *
 * @returns decrypted plaintext, or null if the current key does not fit
 */
export function decryptWithCurrentKey(cypherText: string): string | null {
  requireInitialized();
  return decryptWithKey(cypherText, currentKey);
}

/**
 * Decrypts hex-encoded ciphertext with the old keys only, in order (see initEncryption).
 *
 * @returns decrypted plaintext, or null if no old key fits
 */
export function decryptWithOldKeys(cypherText: string): string | null {
  requireInitialized();
  for (const key of oldKeys) {
    const result = decryptWithKey(cypherText, key);
    if (result !== null) {
      return result;
    }
  }
  return null;
}

/**
 * Decrypts hex-encoded ciphertext produced by encrypt().
 * Tries the current key first, then each old key (rotation and the known public keys).
 *
 * @param cypherText - hex-encoded ciphertext (IV + ciphertext + authTag)
 * @returns decrypted plaintext, or null if decryption fails with every key
 */
export function decrypt(cypherText: string): string | null {
  const result = decryptWithCurrentKey(cypherText);
  if (result !== null) {
    return result;
  }

  const oldResult = decryptWithOldKeys(cypherText);
  if (oldResult !== null) {
    return oldResult;
  }

  logger.warn('Encryption service: Decryption failed with both new and old keys');
  return null;
}

/**
 * Attempts to decrypt ciphertext with a specific key.
 *
 * @returns decrypted plaintext, or null on failure
 */
function decryptWithKey(cypherText: string, key: Buffer): string | null {
  try {
    const data = Buffer.from(cypherText, 'hex');

    if (data.length < IV_LENGTH + AUTH_TAG_LENGTH) {
      return null;
    }

    const iv = data.subarray(0, IV_LENGTH);
    const authTag = data.subarray(data.length - AUTH_TAG_LENGTH);
    const encrypted = data.subarray(IV_LENGTH, data.length - AUTH_TAG_LENGTH);

    const decipher = crypto.createDecipheriv(ALGORITHM, key, iv, { authTagLength: AUTH_TAG_LENGTH });
    decipher.setAuthTag(authTag);

    const decrypted = Buffer.concat([
      decipher.update(encrypted),
      decipher.final()
    ]);

    return decrypted.toString('utf8');
  } catch {
    return null;
  }
}
