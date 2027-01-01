/**
 * The encryption password and salt pairs that are public (FDAW-538 design 3.1, "known public pairs").
 * Ciphertext made with either pair protects nothing: anyone with a copy of the database can read it.
 * rebom logs an error line (`using default values`) when the current pair is one of them, reads rows
 * made under them as implied old keys, and moves those rows to the current key when it is not public.
 *
 * Name these pairs by their location only, never by value, in docs, comments and log lines.
 */

/** The pair rebom has used when ENCRYPTION_PASSWORD or ENCRYPTION_SALT was not set (initEncryption, until FDAW-538). */
export const SHIPPED_DEFAULT_PASSWORD = 'bPeC2NQ+4cldt3ehhB/u5JGlqwKVqrQm9VqxuXc83RY=';
export const SHIPPED_DEFAULT_SALT = 'd33476046a4d76cfc97ca98d72d381da';

/**
 * The pair rebom-backend/README.md showed from commit 6757c996 until FDAW-538 ("Example output" and
 * "Set environment variables:"). Installations may have copied it.
 */
export const README_EXAMPLE_PASSWORD = 'AT8P34WD8P1sHmB9Pz9pPD9pID8P2VVPz8cMj8NCg4=';
export const README_EXAMPLE_SALT = 'a1b2c3d4e5f6a7b8c9d0e1f2a3b4c5d6';

export interface KnownPublicPair {
  /** A location label, used only in tests and code comments. */
  readonly label: 'shipped default' | 'README example';
  readonly password: string;
  readonly salt: string;
}

/** Both known public pairs, in the order they are tried as implied old keys. */
export const KNOWN_PUBLIC_PAIRS: readonly KnownPublicPair[] = Object.freeze([
  Object.freeze({ label: 'shipped default', password: SHIPPED_DEFAULT_PASSWORD, salt: SHIPPED_DEFAULT_SALT } as const),
  Object.freeze({ label: 'README example', password: README_EXAMPLE_PASSWORD, salt: README_EXAMPLE_SALT } as const),
]);
