import * as IntegrationRepository from '../integrationRepository';
import { logger } from '../logger';
import {
  decryptWithCurrentKey,
  decryptWithOldKeys,
  encrypt,
  isCurrentKeyKnownPublic,
  oldKeyCount,
} from './encryptionService';

export interface ReencryptionCounts {
  moved: number;
  current: number;
  unreadable: number;
  changedMeanwhile: number;
}

/**
 * Moves stored secrets off the old keys (ENCRYPTION_OLD_* and the known public pairs) to the current
 * key (FDAW-538 design 3.2). Runs at every start, not awaited: decrypt() reads rows under an old key
 * meanwhile. Each row is one compare-and-set UPDATE on the value read, so a concurrent write or a
 * second replica never loses an update. Logs counts only: never an organization, uuid or value.
 *
 * Does nothing, without reading the table, while the current pair is a known public pair (moving from
 * one public key to another protects nothing) or when there is no old key.
 */
export async function reencryptStoredSecrets(): Promise<ReencryptionCounts> {
  const counts: ReencryptionCounts = { moved: 0, current: 0, unreadable: 0, changedMeanwhile: 0 };
  if (isCurrentKeyKnownPublic() || oldKeyCount() === 0) {
    return counts;
  }

  const rows = await IntegrationRepository.listSecretsForReencryption();
  for (const row of rows) {
    if (decryptWithCurrentKey(row.encrypted_value) !== null) {
      counts.current++;
      continue;
    }
    const plain = decryptWithOldKeys(row.encrypted_value);
    if (plain === null) {
      counts.unreadable++;
      continue;
    }
    const replaced = await IntegrationRepository.replaceSecretIfUnchanged(row.uuid, encrypt(plain), row.encrypted_value);
    if (replaced) {
      counts.moved++;
    } else {
      counts.changedMeanwhile++;
    }
  }

  logger.info(`Encryption service: re-encrypted stored secrets: moved=${counts.moved}, current=${counts.current}, unreadable=${counts.unreadable}, changed meanwhile=${counts.changedMeanwhile}`);
  if (counts.unreadable > 0) {
    logger.warn(`Encryption service: ${counts.unreadable} stored secret(s) cannot be read with the current or an old key; the affected integrations must have their key set again (organization integration settings).`);
  }
  return counts;
}
