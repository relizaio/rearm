/**
 * FDAW-472 3.4 step 1 (child C, FDAW-498): the one-time sweep of the credentials S10 removes from the
 * stored copies of one organization. Called by the ReARM backend's CredentialStripRepairService through
 * the stripStoredCredentials mutation, never by a person.
 *
 * For each bom row of the org whose current processed copy, meta purl, or a pkg: string under meta
 * listedRootKeys or removedComponents S10 changes. The copy is read and stripped by stripCredentialsForIngest,
 * the strip of every upload (FDAW-508: the purl strip, the URL fields, every other text value and the fold of
 * strip-made twins), so a stored copy is cleaned exactly as a new upload is, and a later widening of that
 * function widens the sweep with no change here. The meta values are package URLs only, so they go through
 * the purl qualifier rule, which is what the whole-document pass applies to a pkg: value:
 * - the new bomDigest is the ingest digest of the row's retained upload (F-8): the raw copy for a
 *   CycloneDX row, the retained SPDX file converted for an SPDX row, run through ingestDocumentOf or
 *   spdxIngestDocumentOf, so it is the digest an upload of that file gets today, with or without the
 *   credential;
 * - the copy served stays the current one (enrichment kept), stripped, with a new processed serial that
 *   keeps the BOM-Link to the producer, pushed under a new tag <uuid>-c<n>;
 * - the pointer, processedFileDigest, processedFileSize, processedSerialNumber, bomDigest and the
 *   stripped meta move in one write.
 * A row whose retained upload cannot be read is left as it is and counted (rawUnreadable, 5.1 item 8).
 * Raw copies and retained SPDX files are never touched. Idempotent: a second run changes nothing.
 * The answer carries uuids, versions, digests and tags, never content; nothing here logs a value.
 */
import { logger } from '../../logger';
import { runQuery } from '../../utils';
import * as SpdxRepository from '../../spdxRepository';
import { SpdxService } from '../spdx';
import { fetchFromOci as defaultFetchFromOci, pushToOci as defaultPushToOci, getMonthlyRepositoryName } from '../oci';
import { extractRepositoryNameFromBom, extractRepositoryNameFromSpdxOciResponse } from '../oci/ociRepositoryHelpers';
import { buildCandidateRepos } from '../oci/rawBomResolver';
import { resolveProcessedTag } from '../oci/processedBomFetcher';
import {
  stripCredentialsForIngest, stripPurlQualifierCredentials, mintProcessedSerialNumber, resolveProducerLink
} from './bomProcessingService';
import { ingestDocumentOf, spdxIngestDocumentOf, BomOrigin } from './bomAddService';
import { REBOM_MERGE_MOD } from './releaseNodeStamp';
import type { BomRecord } from '../../types/bom.types';

/** One changed row: what ReARM needs to replace its REARM record (3.4 step 4d). */
export type CredentialSweepRow = {
  bomUuid: string,
  serialNumber: string,
  bomVersion: string,
  newest: boolean,
  oldBomDigest: string | null,
  newBomDigest: string,
  supersededTag: string
}

export type CredentialSweepResult = {
  dryRun: boolean,
  examined: number,
  changed: number,
  rawUnreadable: number,
  rawUnreadableUuids: string[],
  rows: CredentialSweepRow[]
}

/** The seams the vitest replaces; production uses the defaults. */
export type CredentialSweepDeps = {
  listRows: (org: string) => Promise<BomRecord[]>,
  fetchFromOci: (tag: string, repo?: string, digest?: string) => Promise<any>,
  pushToOci: (tag: string, bom: any, repo?: string) => Promise<any>,
  updateRow: (bomUuid: string, previousTag: string, bom: any, meta: any) => Promise<boolean>
}

async function listRowsOfOrg(org: string): Promise<BomRecord[]> {
  const res = await runQuery('SELECT * FROM rebom.boms WHERE organization = $1 ORDER BY created_date, uuid', [org]);
  return res.rows as BomRecord[];
}

/** The one write: pointer, digests, serial and meta, only while the row still points at the copy read. */
async function updateSweptRow(bomUuid: string, previousTag: string, bom: any, meta: any): Promise<boolean> {
  const res = await runQuery(
    `UPDATE rebom.boms SET bom = $2, meta = $3, last_updated_date = NOW()
      WHERE uuid = $1 AND COALESCE(meta->>'processedTag', uuid::text) = $4`,
    [bomUuid, bom, meta, previousTag]);
  return (res.rowCount ?? 0) === 1;
}

const DEFAULT_DEPS: CredentialSweepDeps = {
  listRows: listRowsOfOrg,
  fetchFromOci: defaultFetchFromOci,
  pushToOci: defaultPushToOci,
  updateRow: updateSweptRow
};

/** A list of strings with each pkg: string through the purl strip; the same instance when nothing changes. */
function strippedKeys(keys: any): any {
  if (!Array.isArray(keys)) return keys;
  let changed = false;
  const out = keys.map((k: any) => {
    if (typeof k !== 'string' || !k.startsWith('pkg:')) return k;
    const next = stripPurlQualifierCredentials(k);
    if (next !== k) changed = true;
    return next;
  });
  return changed ? out : keys;
}

/** meta.removedComponents (record name -> {components, truncated}) with each purl stripped; same instance when unchanged. */
function strippedRemoved(removed: any): any {
  if (!removed || typeof removed !== 'object') return removed;
  let changed = false;
  const out: any = Array.isArray(removed) ? [] : {};
  for (const [key, entry] of Object.entries<any>(removed)) {
    let next = entry;
    if (entry && Array.isArray(entry.components)) {
      const components = entry.components.map((c: any) => {
        if (!c || typeof c.purl !== 'string') return c;
        const purl = stripPurlQualifierCredentials(c.purl);
        return purl === c.purl ? c : { ...c, purl };
      });
      if (components.some((c: any, i: number) => c !== entry.components[i])) {
        next = { ...entry, components };
        changed = true;
      }
    }
    out[key] = next;
  }
  return changed ? out : removed;
}

/** The meta with its purl, listedRootKeys and removedComponents stripped; the same instance when nothing changes. */
export function strippedMeta(meta: any): any {
  if (!meta) return meta;
  const purl = typeof meta.purl === 'string' ? stripPurlQualifierCredentials(meta.purl) : meta.purl;
  const listedRootKeys = strippedKeys(meta.listedRootKeys);
  const removedComponents = strippedRemoved(meta.removedComponents);
  if (purl === meta.purl && listedRootKeys === meta.listedRootKeys && removedComponents === meta.removedComponents) return meta;
  const out = { ...meta };
  if (purl !== meta.purl) out.purl = purl;
  if (listedRootKeys !== meta.listedRootKeys) out.listedRootKeys = listedRootKeys;
  if (removedComponents !== meta.removedComponents) out.removedComponents = removedComponents;
  return out;
}

const UNREADABLE = Symbol('unreadable');

/**
 * The retained upload of a CycloneDX row: the '-raw' copy, found the way resolveAndFetchRawBom finds it
 * (the same candidate repositories, each fetch validated against meta.originalFileDigest), but without
 * its stamps or its processed substitute: a row with no raw copy is unreadable here, never digested from
 * its current copy (F-8).
 */
async function retainedCycloneDx(row: BomRecord, deps: CredentialSweepDeps): Promise<any> {
  const meta: any = row.meta || {};
  if (meta.rawBomMissing || !meta.originalFileDigest) return UNREADABLE;
  const candidates = buildCandidateRepos(meta.rawOciRepositoryName, extractRepositoryNameFromBom(row), row.created_date);
  for (const repo of candidates) {
    try {
      return await deps.fetchFromOci(row.uuid + '-raw', repo, meta.originalFileDigest);
    } catch {
      // the next candidate; a row no candidate serves is unreadable
    }
  }
  return UNREADABLE;
}

/** The retained SPDX file of an SPDX row, converted as reprocessSpdxBom converts it (:4675-4686). */
async function retainedSpdxConverted(row: BomRecord, org: string, deps: CredentialSweepDeps): Promise<any> {
  if (!row.source_spdx_uuid) return UNREADABLE;
  try {
    const spdxRecord: any = await SpdxRepository.findSpdxBomById(row.source_spdx_uuid, org);
    if (!spdxRecord || !spdxRecord.oci_response) return UNREADABLE;
    const fetchId = spdxRecord.oci_response.ociResponse?.digest || spdxRecord.uuid;
    const content = await deps.fetchFromOci(fetchId, extractRepositoryNameFromSpdxOciResponse(spdxRecord.oci_response),
      spdxRecord.file_sha256);
    const converted = await SpdxService.convertSpdxToCycloneDx(content);
    return converted.success ? converted.convertedBom : UNREADABLE;
  } catch {
    return UNREADABLE;
  }
}

/** The ingest bomDigest of the row's retained upload, or UNREADABLE. */
async function ingestDigestOf(row: BomRecord, meta: any, org: string, deps: CredentialSweepDeps): Promise<string | typeof UNREADABLE> {
  const spdx = row.source_format === 'SPDX' || !!row.source_spdx_uuid;
  try {
    if (spdx) {
      const converted = await retainedSpdxConverted(row, org, deps);
      if (converted === UNREADABLE) return UNREADABLE;
      return spdxIngestDocumentOf(converted).bomDigest;
    }
    const raw = await retainedCycloneDx(row, deps);
    if (raw === UNREADABLE) return UNREADABLE;
    const origin: BomOrigin = meta.mod === REBOM_MERGE_MOD ? 'MERGE' : 'UPLOAD';
    // A copy: ingestDocumentOf fills serialNumber, bomVersion and processedSerialNumber in the options it gets.
    return (await ingestDocumentOf(raw, { ...meta }, origin)).bomDigest;
  } catch {
    return UNREADABLE;
  }
}

function newestPerSerial(rows: BomRecord[]): Map<string, string> {
  const newest = new Map<string, { uuid: string, version: number }>();
  for (const r of rows) {
    const serial = (r.meta as any)?.serialNumber;
    if (!serial) continue;
    const version = parseInt((r.meta as any)?.bomVersion) || 0;
    const cur = newest.get(serial);
    if (!cur || version > cur.version) newest.set(serial, { uuid: r.uuid, version });
  }
  return new Map(Array.from(newest.entries()).map(([s, v]) => [s, v.uuid]));
}

export async function stripStoredCredentials(org: string, dryRun: boolean,
  deps: CredentialSweepDeps = DEFAULT_DEPS): Promise<CredentialSweepResult> {
  const rows = await deps.listRows(org);
  const newest = newestPerSerial(rows);
  const result: CredentialSweepResult = { dryRun, examined: 0, changed: 0, rawUnreadable: 0, rawUnreadableUuids: [], rows: [] };
  for (const row of rows) {
    result.examined++;
    const meta: any = row.meta || {};
    const tag = resolveProcessedTag(row);
    let copy: any;
    try {
      copy = await deps.fetchFromOci(tag, extractRepositoryNameFromBom(row), meta.processedFileDigest);
    } catch (error) {
      // The current copy cannot be read: nothing to compare, nothing written. Counted with the unreadable rows.
      result.rawUnreadable++;
      result.rawUnreadableUuids.push(row.uuid);
      continue;
    }
    const stripped = stripCredentialsForIngest(copy).bom;
    const nextMeta = strippedMeta(meta);
    if (stripped === copy && nextMeta === meta) continue;

    const digest = await ingestDigestOf(row, nextMeta, org, deps);
    if (digest === UNREADABLE) {
      result.rawUnreadable++;
      result.rawUnreadableUuids.push(row.uuid);
      continue;
    }
    result.changed++;
    if (dryRun) continue;

    const sequence = (parseInt(meta.credentialStripSequence) || 0) + 1;
    const newTag = `${row.uuid}-c${sequence}`;
    const document = mintProcessedSerialNumber(stripped, await resolveProducerLink(row.uuid, copy));
    const repositoryName = getMonthlyRepositoryName();
    const push = await deps.pushToOci(newTag, document, repositoryName);
    const bom = { ...push, ociRepositoryName: push?.ociRepositoryName || repositoryName };
    const writtenMeta = {
      ...nextMeta,
      processedTag: newTag,
      processedFileDigest: push?.fileSHA256Digest ?? null,
      processedFileSize: push?.originalSize ?? null,
      processedSerialNumber: document.serialNumber,
      bomDigest: digest,
      credentialStripSequence: sequence
    };
    const moved = await deps.updateRow(row.uuid, tag, bom, writtenMeta);
    if (!moved) {
      // The row moved on (an enrichment run) between the read and the write: left for the next run.
      result.changed--;
      logger.warn({ bomUuid: row.uuid }, 'Credential sweep: row changed while it was swept; left for the next run');
      continue;
    }
    result.rows.push({
      bomUuid: row.uuid,
      serialNumber: meta.serialNumber,
      bomVersion: String(meta.bomVersion),
      newest: newest.get(meta.serialNumber) === row.uuid,
      oldBomDigest: meta.bomDigest ?? null,
      newBomDigest: digest,
      supersededTag: tag
    });
  }
  logger.info({ org, dryRun, examined: result.examined, changed: result.changed, rawUnreadable: result.rawUnreadable },
    'Credential sweep of stored BOM copies');
  return result;
}
