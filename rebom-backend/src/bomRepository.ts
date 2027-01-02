import { runQuery, TxClient } from './db';
import { BomRecord } from './types';
import { logger } from './logger';

export async function findAllBoms(): Promise<BomRecord[]> {
    try {
        const queryRes = await runQuery('SELECT * FROM rebom.boms', []);
        return queryRes.rows as BomRecord[];
    } catch (error) {
        logger.error({ error }, 'Error finding all BOMs');
        throw error;
    }
}

export async function bomById(id: string): Promise<BomRecord[]> {
    try {
        const queryRes = await runQuery('SELECT * FROM rebom.boms WHERE uuid = $1', [id]);
        return queryRes.rows as BomRecord[];
    } catch (error) {
        logger.error({ error, id }, 'Error finding BOM by ID');
        throw error;
    }
}

export async function bomBySerialNumber(serialNumber: string, org: string): Promise<BomRecord[]> {
    try {
        const serialWithUrn = serialNumber.startsWith('urn:uuid:') ? serialNumber : `urn:uuid:${serialNumber}`;
        const serialWithoutUrn = serialNumber.replace('urn:uuid:', '');
        
        const queryRes = await runQuery(
            `SELECT * FROM rebom.boms 
             WHERE (meta->>'serialNumber' = $1 OR meta->>'serialNumber' = $2) 
             AND organization::text = $3 
             ORDER BY (meta->>'bomVersion')::numeric DESC NULLS LAST
             LIMIT 1`, 
            [serialWithUrn, serialWithoutUrn, org]
        );
        return queryRes.rows as BomRecord[];
    } catch (error) {
        logger.error({ error, serialNumber, org }, 'Error finding BOM by serial number');
        throw error;
    }
}

export async function allBomsBySerialNumber(serialNumber: string, org: string): Promise<BomRecord[]> {
    try {
        const serialWithUrn = serialNumber.startsWith('urn:uuid:') ? serialNumber : `urn:uuid:${serialNumber}`;
        const serialWithoutUrn = serialNumber.replace('urn:uuid:', '');
        
        const queryRes = await runQuery(
            `SELECT * FROM rebom.boms 
             WHERE (meta->>'serialNumber' = $1 OR meta->>'serialNumber' = $2) 
             AND organization::text = $3 
             ORDER BY (meta->>'bomVersion')::numeric DESC NULLS LAST`, 
            [serialWithUrn, serialWithoutUrn, org]
        );
        return queryRes.rows as BomRecord[];
    } catch (error) {
        logger.error({ error, serialNumber, org }, 'Error finding all BOMs by serial number');
        throw error;
    }
}

export async function bomsByIds(ids: string[]): Promise<BomRecord[]> {
    try {
        if (!ids || ids.length === 0) {
            return [];
        }
        
        const placeholders = ids.map((_, index) => `$${index + 1}`).join(', ');
        const queryRes = await runQuery(
            `SELECT * FROM rebom.boms WHERE uuid::text IN (${placeholders})`,
            ids
        );
        return queryRes.rows as BomRecord[];
    } catch (error) {
        logger.error({ error, idsCount: ids?.length }, 'Error finding BOMs by IDs');
        throw error;
    }
}

export async function bomByOrgAndDigest(digest: string, org: string): Promise<BomRecord[]> {
    try {
        const queryRes = await runQuery(
            `SELECT * FROM rebom.boms WHERE meta->>'bomDigest' = $1 AND organization::text = $2`,
            [digest, org]
        );
        return queryRes.rows as BomRecord[];
    } catch (error) {
        logger.error({ error, digest, org }, 'Error finding BOM by digest and organization');
        throw error;
    }
}

/**
 * Replaces the digest of one row of an organization, and nothing else of the row, when the row still has the digest
 * the caller read. In the database, so what another writer put into the meta meanwhile stays. Undefined when no row
 * was changed.
 */
export async function replaceBomDigest(client: TxClient, uuid: string, org: string, oldDigest: string | undefined, newDigest: string): Promise<BomRecord | undefined> {
    const queryRes = await client.query(
        `UPDATE rebom.boms SET meta = jsonb_set(meta, '{bomDigest}', to_jsonb($4::text))
         WHERE uuid = $1::uuid AND organization = $2::uuid AND meta->>'bomDigest' IS NOT DISTINCT FROM $3::text
         RETURNING *`,
        [uuid, org, oldDigest ?? null, newDigest]
    );
    return queryRes.rows[0] as BomRecord | undefined;
}

/** One row of an organization, read on the client of a transaction. */
export async function bomOfOrg(client: TxClient, uuid: string, org: string): Promise<BomRecord | undefined> {
    const queryRes = await client.query('SELECT * FROM rebom.boms WHERE uuid = $1::uuid AND organization = $2::uuid', [uuid, org]);
    return queryRes.rows[0] as BomRecord | undefined;
}
