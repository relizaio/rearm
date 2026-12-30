import { logger } from '../../logger';
import { BomDto, BomRecord, RebomOptions, BomInput, BomStructure, InputContext } from '../../types';
import type { BomOrigin } from './bomAddService';
import { BomStorageError } from '../../types/errors';
import { findBomObjectWithMetaById } from './bomCrudService';
import { rebindToHolderContext } from './holderContextRebind';
import { extractTldFromBom, dropExcludedAndDevComponents, assignMissingBomRefs, stripPurlCredentials, stripUrlCredentialsInEveryText, foldStripTwins, unionOf, stripPersonalDataAndLocalPaths, linkOrphanComponents, recordMergeCounts, recordRemovedNames, RemovedComponent, RemovedNames, inheritedCountOf, MergeCounts, DEV_COMPONENTS_EXCLUDED_PROPERTY, EXCLUDED_SCOPE_DROPPED_PROPERTY, OPTIONAL_SCOPE_DROPPED_PROPERTY, PERSONAL_DATA_STRIPPED_PROPERTY, LOCAL_PATHS_STRIPPED_PROPERTY, CREDENTIALS_STRIPPED_PROPERTY, ORPHAN_COMPONENTS_LINKED_PROPERTY, FILE_COMPONENTS_EXCLUDED_PROPERTY, extractFileFilteredBom, dedupeBomRefs, foldReleaseRoots, listedReleaseInputs, carryServices, dropDanglingRefs, placeholderBomObjects, declareUnknownCompositions, declareInferredCompositions, fillReleaseNode, fillAttachedRoots, markReleaseNode, linkUnfoldedRoots, establishPurl, rekeyUnlistedInputs, mergeRootKeyRecords, MergeRowMeta, recordRekeyedNodes, attachRebomToolToBom, normalizeLicensesInBom, settleLicenseFolds, logListedLicenseDrops, recordListedLicenseDrops } from './bomProcessingService';
import { mergeToolsFromInputs, mergeLifecyclesFromInputs } from './bomToolsMerge';
import { CRYPTOGRAPHIC_ASSET_TYPE, curatedLast, curatedLastOrder, curatedNodesLast, curatedOnlyKeys, inOrder, restoreFrameModules } from './cryptoMerge';
import validateBom from '../../validateBom';
import { createTmpFiles, deleteTmpFiles, shellExec } from '../../utils';
import { buildChildEnv, ChildTool } from '../../childEnv';

export async function mergeBoms(ids: string[], rebomOptions: RebomOptions, org: string): Promise<any> {
  return (await mergeBomsWithInputRecord(ids, rebomOptions, org)).bom
}

/**
 * mergeBoms, returning beside the merged document the records the merge row stores
 * (SCORE-69 ADR-3): the recorded serials of the unlisted inputs that were product rows, and the
 * root keys of the listed inputs, both computed from the original inputs and their row meta; and the
 * names of the components the merge left out, by record (FDAW-369 3.1), never written into the document.
 */
export async function mergeBomsWithInputRecord(requestedIds: string[], rebomOptions: RebomOptions, org: string): Promise<{ bom: any, nestedProductSerials: string[], listedRootKeys: string[], removedComponents?: Record<string, RemovedNames> }> {
  try {
    let mergedBom = null
    let removedComponents: Record<string, RemovedNames> | undefined
    // FDAW-19 3.2: only exactly true skips a pass; null, undefined and false all run it.
    const ignoreDev = rebomOptions.ignoreDev || false
    const keepExcludedScope = rebomOptions.keepExcludedScope === true
    const keepPersonalData = rebomOptions.keepPersonalData === true
    const keepLocalPaths = rebomOptions.keepLocalPaths === true
    const lookup = await findBomsForMerge(requestedIds, rebomOptions.tldOnly, ignoreDev, keepExcludedScope, org, rebomOptions.inputContexts)
    const inputCounts = lookup.inputCounts
    // CBOM-23 (CBOM-5 3.7): curated inputs last, decided once: ids, documents and row meta read in
    // that order, aligned by index, for every pass below (the caller's array is not modified; with
    // no curated input the arrays themselves are used). Each pass that keeps the first holder of a
    // key then keeps another input's node over a curated one.
    const order = curatedLastOrder(lookup.bomObjs)
    const ids = inOrder(requestedIds, order)
    const found = inOrder(lookup.bomObjs, order)
    const rowMeta = inOrder(lookup.rowMeta, order)
    // Component releases without an SBOM join as synthetic inputs, after the per-input
    // tldOnly/ignoreDev filters (they have no components to filter), so merge-boms places
    // them and lists them in the root's dependencies like every other input.
    found.push(...placeholderBomObjects(rebomOptions.missingSbomComponents))
    // From the original inputs, before the re-key, and from the rows' meta: what this row records of
    // the nested product rows it merged and of its own listed roots (SCORE-69 ADR-3). Not a pass.
    const records = mergeRootKeyRecords(ids, found, rebomOptions, rowMeta)
    // Before merge-boms, the only point where a node's input is known: in a product merge a node of
    // an input rearm-saas did not list that carries the product root's key, a listed root's key
    // (either list: releaseRootIds or attachedRootIds, SCORE-63 ADR-9) or another input's root key
    // is written apart, so neither merge-boms nor the de-dup folds it into that release's node
    // (SCORE-66 ADR-1). A nested product row's root key and its listed root keys are reserved
    // against every other unlisted input too, except a product row that merged that very row
    // (SCORE-69 ADR-4, ADR-5), read from the rows' meta. Same length and order: the listed entries
    // are the original objects, so the fold below sees what it saw before.
    const rekeyed = rekeyUnlistedInputs(ids, found, rebomOptions, rowMeta)
    const bomObjs = rekeyed.inputs
    if (bomObjs && bomObjs.length)
      mergedBom = await mergeBomObjects(bomObjs, rebomOptions)
    if (mergedBom) mergedBom = recordRekeyedNodes(mergedBom, rekeyed.count)
    // merge-boms carries the inputs' dependency entries but not their services; put the
    // services back first, so a service-vs-component bom-ref clash is settled before the
    // de-dup keys components by bom-ref. In the top-level-only export only the services a
    // surviving dependency entry names are carried.
    if (mergedBom) mergedBom = carryServices(mergedBom, bomObjs, { referencedOnly: rebomOptions.tldOnly === true }).bom
    // Before the file filter: the filter keys what it drops by bom-ref and assumes one
    // component per ref, and a hoisted subtree can hold file components it has to see.
    if (mergedBom) mergedBom = dedupeBomRefs(mergedBom).bom
    // FDAW-6 3.2 (B9): after the de-dup and before the fold, so what an uploaded root folds into the
    // release node is already clean and the declared facts written afterwards are never touched.
    let stripped = { personalData: 0, localPaths: 0, credentials: 0 }
    if (mergedBom) {
      const strip = stripPersonalDataAndLocalPaths(mergedBom, { personalData: !keepPersonalData, localPaths: !keepLocalPaths })
      mergedBom = strip.bom
      stripped = strip
    }
    // After the de-dup (bom-refs are unique, an equal-purl copy of the root is settled) and before
    // the fill: the uploaded roots of the release's own RELEASE-attached artifacts, as rearm-saas
    // listed them, fold into the merged root, so the declared facts fill only what the upload left
    // out (SCORE-57 ADR-1). An input rearm-saas did not list never folds (ADR-2 (c)).
    if (mergedBom) mergedBom = foldReleaseRoots(mergedBom, listedReleaseInputs(ids, bomObjs, rebomOptions.releaseRootIds), rebomOptions).bom
    // After the de-dup: an uploaded copy of the root collapsed into it has already given the
    // root its own supplier, hashes and licenses, which the release's facts never replace
    // (SCORE-30 ADR-6, SCORE-40 ADR-3).
    if (mergedBom) mergedBom = fillReleaseNode(mergedBom, rebomOptions.releaseNode).bom
    // Beside the release node's fill, from the same declared facts under the same absent-only rule:
    // the roots of the release's own SCE- and deliverable-attached uploads, as rearm-saas listed them
    // in attachedRootIds, get the declared licence where the upload wrote none (SCORE-63 ADR-1).
    // After the fold (a folded root is gone) and before the stamp (the stamp stays the last write).
    if (mergedBom) mergedBom = fillAttachedRoots(mergedBom, listedReleaseInputs(ids, bomObjs, rebomOptions.attachedRootIds, 'attached root'), rebomOptions.releaseNode, rebomOptions).bom
    // After the fill, before the file filter: stamp the merged root as the node rebom built for the
    // release, from which rearm-saas marks the organization's own entries (SCORE-58 ADR-5). Always on;
    // the CLI copies a component row's root with its properties into a product above it.
    if (mergedBom) mergedBom = markReleaseNode(mergedBom).bom
    if (mergedBom && rebomOptions.excludeFileComponents === true) {
      // On the merged graph, not per input: merge-boms re-roots the inputs, and the
      // splice has to run on the graph the root actually has. The inputs of a product
      // merge are themselves filtered merges, so what they already left out is added to
      // the count this merge writes; an upload's own entry is not ReARM's count and adds nothing
      // (FDAW-19 F-10).
      const inherited = inheritedCountOf(FILE_COMPONENTS_EXCLUDED_PROPERTY, bomObjs, rowMeta)
      mergedBom = extractFileFilteredBom(mergedBom, inherited).bom
    }
    // Every input root that survived the merge as a top-level node (an SCE- or deliverable-attached
    // root, an inbound deliverable's root; a RELEASE-attached one is folded) and that no entry names
    // yet becomes a dependency of the merged root: merge-boms drops the roots' own entries under
    // FLATTEN_UNDER_NEW_ROOT and names no root, so structure.no-orphans named each of them
    // (SCORE-64 ADR-2). After every pass that removes or renames a node, before the dangling check.
    if (mergedBom) mergedBom = linkUnfoldedRoots(mergedBom, bomObjs).bom
    // FDAW-6 3.4b (B4): every other top-level component no entry names becomes a direct dependency
    // of the merged root (the flat-inventory reading), counted; before the dangling check.
    let orphansLinked = 0
    if (mergedBom) {
      const link = linkOrphanComponents(mergedBom)
      mergedBom = link.bom
      orphansLinked = link.count
    }
    // A check on the final graph, after every pass that may repair a reference.
    if (mergedBom) mergedBom = dropDanglingRefs(mergedBom).bom
    // After it: adds no dependency ref, and describes the placeholders that survived.
    if (mergedBom) mergedBom = declareUnknownCompositions(mergedBom, rebomOptions.missingSbomComponents).bom
    // FDAW-160 3.1: the nodes whose dependency list a merge inferred (this one's root, or a component
    // release's node in a product) are stated unknown, after the placeholder entry.
    if (mergedBom) mergedBom = declareInferredCompositions(mergedBom).bom
    // FDAW-6 3.3, FDAW-19 3.2: the seven records, each only when its pass ran (the dev, credential and
    // orphan ones always, the seventh under ignoreDev), this merge's counts plus what the merge rows
    // among the inputs recorded.
    if (mergedBom) {
      const counts: MergeCounts = {
        [DEV_COMPONENTS_EXCLUDED_PROPERTY]: inputCounts.devExcluded,
        ...(keepExcludedScope ? {} : { [EXCLUDED_SCOPE_DROPPED_PROPERTY]: inputCounts.excludedScopeDropped }),
        ...(keepPersonalData ? {} : { [PERSONAL_DATA_STRIPPED_PROPERTY]: stripped.personalData }),
        ...(keepLocalPaths ? {} : { [LOCAL_PATHS_STRIPPED_PROPERTY]: stripped.localPaths }),
        [CREDENTIALS_STRIPPED_PROPERTY]: stripped.credentials + inputCounts.credentials,
        [ORPHAN_COMPONENTS_LINKED_PROPERTY]: orphansLinked,
        ...(ignoreDev ? { [OPTIONAL_SCOPE_DROPPED_PROPERTY]: inputCounts.optionalExcluded } : {})
      }
      mergedBom = recordMergeCounts(mergedBom, counts, bomObjs, rowMeta)
      // FDAW-369 3.1: the names of what the three removal records count, for the row's meta. The document is not changed.
      removedComponents = recordRemovedNames(counts, {
        [DEV_COMPONENTS_EXCLUDED_PROPERTY]: inputCounts.removed.dev,
        [EXCLUDED_SCOPE_DROPPED_PROPERTY]: inputCounts.removed.excluded,
        [OPTIONAL_SCOPE_DROPPED_PROPERTY]: inputCounts.removed.optional
      }, bomObjs, rowMeta)
    }
    return { bom: mergedBom, ...records, ...(removedComponents !== undefined ? { removedComponents } : {}) }
  } catch (e) {
    logger.error({ err: e }, "Error During merge")
    throw e
  }
}

export async function mergeAndStoreBoms(ids: string[], rebomOptions: RebomOptions, org: string, addBomFn: (bomInput: BomInput, origin?: BomOrigin) => Promise<BomRecord>): Promise<BomRecord> {
  try {
    logger.info({ bomIds: ids, serialNumber: rebomOptions.serialNumber, org }, "Starting BOM merge and store operation")
    
    const { bom: mergedBom, nestedProductSerials, listedRootKeys, removedComponents } = await mergeBomsWithInputRecord(ids, rebomOptions, org)
    // Store-side records on the row's meta, like mergeVersion (SCORE-69 ADR-3, FDAW-369 3.1).
    rebomOptions.nestedProductSerials = nestedProductSerials
    rebomOptions.listedRootKeys = listedRootKeys
    if (removedComponents !== undefined) rebomOptions.removedComponents = removedComponents
    logger.debug({ componentCount: mergedBom?.components?.length || 0 }, "BOM merge completed")
    
    const bomInput: BomInput = {
      bomInput: {
        format: 'CYCLONEDX',
        rebomOptions: rebomOptions,
        bom: mergedBom,
        org: org
      }
    }
    // Stored as rebom's own merge output: no ingest strip, meta.mod `rebom` (SCORE-60 ADR-9).
    const bomRecord = await addBomFn(bomInput, 'MERGE')
    logger.info({ bomUuid: bomRecord.uuid, serialNumber: rebomOptions.serialNumber }, "BOM merge and store completed successfully")
    
    return bomRecord
  } catch (e) {
    logger.error({ err: e, bomIds: ids, serialNumber: rebomOptions.serialNumber }, "Error during BOM merge and store")
    throw e
  }
}


/** What the per-input passes of findBomsForMerge removed or edited, summed over the inputs (FDAW-6). */
export type InputPassCounts = {
  devExcluded: number, excludedScopeDropped: number, optionalExcluded: number, credentials: number,
  // FDAW-369 3.1: the components the dev and excluded-scope filter left out, per rule, every input's appended.
  removed: { excluded: RemovedComponent[], dev: RemovedComponent[], optional: RemovedComponent[] }
}

/**
 * The per-input passes, in order: the top-level-only extract, the dev and excluded-scope filter
 * (always; optional scope only under ignoreDev, FDAW-6 3.1; excluded scope not under
 * keepExcludedScope, FDAW-19 3.2), the purl credential strip, S10 on every other text value and the fold of the
 * duplicates both made (FDAW-6 review F-13, FDAW-508: before the rekey and the root lookups), the bom-refs of keyless
 * nodes (3.4a).
 */
export function prepareMergeInput(bom: any, tldOnly: boolean, ignoreDev: boolean, keepExcludedScope: boolean, counts: InputPassCounts): any {
  let processedBom = bom
  if (tldOnly) {
    processedBom = extractTldFromBom(processedBom)
  }
  const dev = dropExcludedAndDevComponents(processedBom, { dropOptional: ignoreDev, dropExcluded: !keepExcludedScope })
  counts.devExcluded += dev.devExcluded
  counts.excludedScopeDropped += dev.excludedScopeDropped
  counts.optionalExcluded += dev.optionalExcluded
  counts.removed.excluded.push(...dev.removed.excluded)
  counts.removed.dev.push(...dev.removed.dev)
  counts.removed.optional.push(...dev.removed.optional)
  const purls = stripPurlCredentials(dev.bom)
  const texts = stripUrlCredentialsInEveryText(purls.bom)
  const twins = foldStripTwins(texts.bom, unionOf(purls.produced, texts.produced))
  counts.credentials += purls.credentials + texts.credentials
  return assignMissingBomRefs(twins.bom)
}

/** The context inputContexts names for `id` (string compare, the first entry wins), or undefined (FDAW-510 3.4). */
function inputContextOf(inputContexts: InputContext[] | null | undefined, id: string): RebomOptions | undefined {
  if (!Array.isArray(inputContexts)) return undefined
  const entry = inputContexts.find(e => e && String(e.id) === String(id))
  return entry?.context ?? undefined
}

// Each row's document and, aligned by index, its meta (SCORE-69 ADR-2): rowMeta[i] is the meta of ids[i].
// FDAW-510 3.4: a row's document is first rebound to the upload context inputContexts names for its
// id (rebindToHolderContext, a no-op for an equal or absent context), before prepareMergeInput, so
// every pass from the top-level extract on sees the merging release's root. FDAW-514 3.3: the row's stored
// document before the read-time fill goes with it, for an SPDX row's refill.
async function findBomsForMerge(ids: string[], tldOnly: boolean, ignoreDev: boolean, keepExcludedScope: boolean, org: string, inputContexts?: InputContext[] | null): Promise<{ bomObjs: any[], rowMeta: (MergeRowMeta | undefined)[], inputCounts: InputPassCounts }> {
  logger.info(`findBomsForMerge: ${ids}`)
  const rows = await Promise.all(ids.map(async (id) => findBomObjectWithMetaById(id, org)))
  const rowMeta: (MergeRowMeta | undefined)[] = rows.map(row => row?.meta)
  let bomRecords = await Promise.all(rows.map(async (row, i) =>
    (await rebindToHolderContext(row?.row, row?.bom, inputContextOf(inputContexts, ids[i]), undefined, row?.stored)).bom))
  let bomObjs: any[] = []
  const inputCounts: InputPassCounts = { devExcluded: 0, excludedScopeDropped: 0, optionalExcluded: 0, credentials: 0, removed: { excluded: [], dev: [], optional: [] } }
  logger.info(`bomrecords found # ${bomRecords.length}`)
  if (bomRecords && bomRecords.length) {
    bomObjs = bomRecords.map(bomRecord => prepareMergeInput(bomRecord, tldOnly, ignoreDev, keepExcludedScope, inputCounts));
  }
  return { bomObjs, rowMeta, inputCounts }
}

export async function mergeBomObjects(bomObjects: any[], rebomOptions: RebomOptions): Promise<any> {
  let bomPaths: string[] = []
  try {
    // Note: BOMs were already validated when stored, no need to re-validate here
    // The forEach + async pattern was also broken (doesn't actually await)
    
    const purl = establishPurl(undefined, rebomOptions)
    // merge-boms folds by purl or bom-ref under FLAT (any structure but HIERARCHICAL) and, from
    // rearm-cli 26.10.15, prints bounded `merge-boms:` lines on stderr (every same-key root fold, a
    // licence loss, a dropped keyless root, hash and property mismatches); its stderr is logged at
    // info (SCORE-68 ADR-4), and a failed merge still logs its exit code at error. From rearm-cli 26.12.7 a fold carries the
    // folded duplicate's nested components into the survivor, at every depth, with its own dependency entry (FDAW-428).
    // rebom still predicts the drops from the inputs (SCORE-40 ADR-8), at every depth,
    // to record them on the merged node (SCORE-44 ADR-2), and logs its own line beside the CLI's.
    // CBOM-23 (CBOM-5 3.7): curated inputs last, for every step that reads the inputs in order
    // (the same array when none moves or the caller already ordered them).
    const ordered = curatedLast(bomObjects)
    const drops = rebomOptions.structure !== BomStructure.HIERARCHICAL ? logListedLicenseDrops(ordered) : []
    bomPaths = await createTmpFiles(ordered)
    const command = ['bomutils', 'merge-boms']
    
    if (rebomOptions.rootComponentMergeMode) {
      command.push('--root-component-merge-mode', rebomOptions.rootComponentMergeMode);
    }
    if (rebomOptions.structure) {
      command.push('--structure', rebomOptions.structure)
    } else {
      command.push('--structure', 'FLAT')
    }
    command.push(
      '--group', rebomOptions.group,
      '--name', rebomOptions.name,
      '--version', rebomOptions.version
    )
    bomPaths.forEach(path => {
      command.push('--input-files', path)
    })
    command.push('--purl', purl)
    const mergeResponse: string = await shellExec('rearm', command, undefined, 'info', buildChildEnv(ChildTool.REARM_BOM))
    
    await deleteTmpFiles(bomPaths)

    const jsonObj = JSON.parse(mergeResponse)
    
    // Ensure required CycloneDX fields are present
    if (!jsonObj.specVersion) {
      jsonObj.specVersion = '1.6'; 
    }
    if (!jsonObj.bomFormat) {
      jsonObj.bomFormat = 'CycloneDX';
    }
    
    // Fix metadata structure for CycloneDX 1.6+
    if (!jsonObj.metadata) {
      jsonObj.metadata = {};
    }
    if (!jsonObj.metadata.timestamp) {
      jsonObj.metadata.timestamp = new Date().toISOString();
    }
    // Ensure tools structure exists for spec 1.6+ (tools.components array)
    if (!jsonObj.metadata.tools) {
      jsonObj.metadata.tools = { components: [] };
    }
    if (!jsonObj.metadata.tools.components) {
      jsonObj.metadata.tools.components = [];
    }
    // The merge writes fresh metadata: keep the tools that produced the inputs, and when.
    mergeToolsFromInputs(jsonObj, ordered)
    mergeLifecyclesFromInputs(jsonObj, ordered)

    // CBOM-23 (CBOM-5 3.7): before the validation in processBomObj, the frame field merge-boms drops
    // when empty; then the curated top-level nodes after every other, so each later fold by list
    // order keeps another input's node.
    const restored = restoreFrameModules(jsonObj).bom
    const sorted = curatedNodesLast(restored, curatedOnlyKeys(ordered))
    const processedBom = await processBomObj(sorted)
    if (!processedBom) {
      throw new Error('BOM processing failed - processBomObj returned null')
    }
    // On the CLI's output, before the validation and before the de-dup of mergeBoms (SCORE-44 ADR-2).
    recordListedLicenseDrops(processedBom, drops)
    await validateBom(processedBom)
    
    // Attach rebom tool to the merged BOM (idempotent - won't duplicate if already present)
    const finalBom = attachRebomToolToBom(processedBom)
    return finalBom

  } catch (e) {
    logger.error({ err: e }, "Error During merge")
    if (bomPaths.length > 0) {
      await deleteTmpFiles(bomPaths)
    }
    throw e
  }
}

/**
 * Normalizes a single dependency object:
 * - Ensures dependsOn is always an array
 * - Deduplicates items in dependsOn array
 * - Returns stats about transformations performed
 */
function normalizeDependency(dep: any): { dependency: any; fixed: boolean; deduped: boolean } {
  let fixed = false;
  let deduped = false;
  let normalizedDep = dep;

  // Handle non-array dependsOn
  if ('dependsOn' in dep && !Array.isArray(dep.dependsOn)) {
    fixed = true;
    logger.debug({ ref: dep.ref, dependsOn: dep.dependsOn, type: typeof dep.dependsOn }, "Fixing non-array dependsOn");
    if (dep.dependsOn == null || dep.dependsOn === '') {
      normalizedDep = { ...dep, dependsOn: [] };
    } else {
      normalizedDep = { ...dep, dependsOn: [dep.dependsOn] };
    }
  }

  // Deduplicate dependsOn array items
  if (normalizedDep.dependsOn && Array.isArray(normalizedDep.dependsOn) && normalizedDep.dependsOn.length > 0) {
    const uniqueDeps = Array.from(new Set(normalizedDep.dependsOn));
    if (uniqueDeps.length !== normalizedDep.dependsOn.length) {
      deduped = true;
      logger.debug({ ref: normalizedDep.ref, before: normalizedDep.dependsOn.length, after: uniqueDeps.length }, "Deduplicated dependsOn array");
      normalizedDep = { ...normalizedDep, dependsOn: uniqueDeps };
    }
  }

  return { dependency: normalizedDep, fixed, deduped };
}

async function processBomObj(bom: any): Promise<any> {
  let processedBom: any = {}

  processedBom = await sanitizeBom(bom, {
    '\\u003c': '<',
    '\\u003e': '>',
    '\\u0022': '',
    '\\u002B': '+',
    '\\u0027': ',',
    '\\u0060': '',
    'Purl': 'purl',
    ':git@github': ':ssh://git@github',
    'git+https://github': 'ssh://git@github',
  })

  normalizeLicensesInBom(processedBom);
  // Before the validation: a license fold of merge-boms can leave an expression beside the
  // duplicate's license entries, which CycloneDX 1.6 refuses; the survivor's stand (SCORE-40 ADR-6).
  settleLicenseFolds(processedBom);

  // NOTE: rearm-cli 26.01.12+ bomutils merge-boms now handles dependency deduplication.
  // This is lightweight defensive validation for BOMs from other sources or legacy versions.

  // Ensure dependsOn is always an array (defensive validation)
  if (processedBom.dependencies && Array.isArray(processedBom.dependencies)) {
    let fixedCount = 0;
    let dedupCount = 0;
    processedBom.dependencies = processedBom.dependencies
      .filter((dep: any) => {
        if (!dep.ref) {
          logger.warn({ dep }, "Dependency missing ref field, skipping");
          return false;
        }
        return true;
      })
      .map((dep: any) => {
        const { dependency, fixed, deduped } = normalizeDependency(dep);
        if (fixed) fixedCount++;
        if (deduped) dedupCount++;
        return dependency;
      });
    
    if (fixedCount > 0) {
      logger.info(`Fixed ${fixedCount} dependencies with non-array dependsOn`);
    }
    if (dedupCount > 0) {
      logger.info(`Deduplicated ${dedupCount} dependencies with duplicate dependsOn items`);
    }
  }

  await validateBom(processedBom)
  processedBom = deduplicateBom(processedBom)
  await validateBom(processedBom)
  
  return processedBom
}

function deduplicateBom(bom: any): any {
  let outBom: any = {
    'bomFormat': bom.bomFormat,
    'specVersion': bom.specVersion,
    'serialNumber': bom.serialNumber,
    'version': bom.version,
    'metadata': bom.metadata
  }
  
  if ('signature' in bom) outBom.signature = bom.signature
  if ('annotations' in bom) outBom.annotations = bom.annotations
  if ('formulation' in bom) outBom.formulation = bom.formulation
  if ('declarations' in bom) outBom.declarations = bom.declarations
  if ('definitions' in bom) outBom.definitions = bom.definitions
  if ('vulnerabilities' in bom) outBom.vulnerabilities = bom.vulnerabilities
  if ('compositions' in bom) outBom.compositions = bom.compositions
  if ('services' in bom) outBom.services = bom.services
  if ('externalReferences' in bom) outBom.externalReferences = bom.externalReferences
  if ('properties' in bom) outBom.properties = bom.properties
  
  let purl_dedup_map: any = {}
  let name_dedup_map: any = {}
  let out_components: any[] = []
  if (bom.components && Array.isArray(bom.components)) {
    bom.components.forEach((component: any) => {
      if ('purl' in component) {
        if (!(component.purl in purl_dedup_map)) {
          out_components.push(component)
          purl_dedup_map[component.purl] = true
        } else {
          logger.info(`deduped comp by purl: ${component.purl}`)
        }
      } else if (component.type !== CRYPTOGRAPHIC_ASSET_TYPE && 'name' in component && 'version' in component) {
        // CBOM-23 (CBOM-5 3.4): a purl-less cryptographic-asset is always kept; two with equal name
        // and version are distinct assets (the rule of the upload-side copy, CBOM-3 3.2).
        let nver: string = component.name + '_' + component.version
        if (!(nver in name_dedup_map)) {
          out_components.push(component)
          name_dedup_map[nver] = true
        } else {
          logger.info(`deduped comp by name: ${nver}`)
        }
      } else {
        out_components.push(component)
      }
    })
  }
  outBom.components = out_components
  if ('dependencies' in bom) {
    // NOTE: rearm-cli 26.01.12+ bomutils merge-boms now handles dependency deduplication.
    // This is lightweight defensive validation for BOMs from other sources or legacy versions.
    
    let fixedCount = 0;
    let dedupCount = 0;
    
    // Filter out dependencies without ref and ensure dependsOn is always an array
    outBom.dependencies = bom.dependencies
      .filter((dep: any) => {
        if (!dep.ref) {
          logger.warn({ dep }, "Dependency missing ref field, skipping");
          return false;
        }
        return true;
      })
      .map((dep: any) => {
        const { dependency, fixed, deduped } = normalizeDependency(dep);
        if (fixed) fixedCount++;
        if (deduped) dedupCount++;
        return dependency;
      });
    
    if (fixedCount > 0) {
      logger.info(`[deduplicateBom] Fixed ${fixedCount} dependencies with non-array dependsOn`);
    }
    if (dedupCount > 0) {
      logger.info(`[deduplicateBom] Deduplicated ${dedupCount} dependencies with duplicate dependsOn items`);
    }
  }

  logger.info(`Dedup BOM ${bom.serialNumber} - reduced json from ${Object.keys(bom).length} to ${Object.keys(outBom).length}`)
  return outBom
}

async function sanitizeBom(bom: any, patterns: Record<string, string>): Promise<any> {
  try {
    let jsonString = JSON.stringify(bom);
    Object.entries(patterns).forEach(([search, replace]) => {
      jsonString = jsonString.replaceAll(search, replace);
    });
    return JSON.parse(jsonString)
  } catch (e) {
    logger.error({ err: e }, "Error sanitizing bom")
    throw new BomStorageError(
      "Error sanitizing bom: " + (e instanceof Error ? e.message : String(e)),
      e instanceof Error ? e : new Error(String(e)),
      { operation: 'sanitizeBom' }
    );
  }
}
