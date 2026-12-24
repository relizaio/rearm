import { logger } from '../../logger';
import { RebomOptions, RootComponentMergeMode, HIERARCHICHAL, BomStructure, normalizeBomStructure, EnrichmentStatus, BomRecord, MissingSbomComponent, BomHash, ReleaseNodeFacts, ArtifactBelongsTo, normalizeArtifactBelongsTo, RemovedComponent, RemovedNames, RemovedComponentList } from '../../types';
export type { RemovedComponent, RemovedNames } from '../../types';
import { BomValidationError, BomStorageError, OciStorageError, BomConversionError } from '../../types/errors';
import { PackageURL } from 'packageurl-js';
import { createTempFile, deleteTempFile, shellExec, runQuery } from '../../utils';
import { 
  fetchFromOci, 
  pushToOci, 
  getMonthlyRepositoryName,
  extractRepositoryNameFromBom,
  extractRepositoryNameFromSpdxOciResponse,
  validateOciPushResult,
  resolveAndFetchRawBom,
  fetchProcessedBomWithRetry
} from '../oci';
import * as BomRepository from '../../bomRepository';
import * as SpdxRepository from '../../spdxRepository';
import { getBearCredentials, getBearIntegration } from '../integrationService';
import { SpdxService } from '../spdx';
import { downgradeCycloneDxSpecIfNeeded } from '../cyclonedx/cdxSpecDowngrade';
import { effectiveSkipPatterns } from './enrichmentSkipPatterns';
import { buildEnrichmentChildEnv } from './enrichmentChildEnv';
import { boundFailureText, ChildFailureKind, ChildProcessError } from '../../childFailure';
import { RELEASE_NODE_PROPERTY, DEPENDENCIES_INFERRED_PROPERTY, isReleaseNodeStamp, isRebomMergeOutput, stripReleaseNodeStamps } from './releaseNodeStamp';
export { RELEASE_NODE_PROPERTY, DEPENDENCIES_INFERRED_PROPERTY } from './releaseNodeStamp';
import { SPDX as CDXSpdx } from '@cyclonedx/cyclonedx-library';
const canonicalize = require('canonicalize');
import { createHash } from 'crypto';
import { v4 as uuidv4 } from 'uuid';

/** Stamped on every enrichment entry so a bad ruleset can be found by its runs. */
const ENRICHER_VERSION = process.env.REBOM_VERSION || require('../../../package.json').version;
import * as fs from 'fs';

// Enrichment timeout constant - used by both enrichCycloneDxBom and triggerEnrichment
const ENRICHMENT_TIMEOUT_MS = 1800000; // 30 minutes timeout
const ENRICHMENT_GRACE_PERIOD_MS = 300000; // 5 minutes grace period for stale PENDING status

export function extractTldFromBom(bom: any): any {
  let newBom: any = {}
  let rootComponentRef: string
  try {
    rootComponentRef = bom.metadata?.component?.['bom-ref']
    if (!rootComponentRef) {
      logger.warn("BOM does not have metadata.component['bom-ref'], skipping TLD extraction and returning full BOM")
      return bom
    }
  } catch (e) {
    logger.warn({ err: e }, "Cannot extract TLD from BOM, returning full BOM")
    return bom
  }
  let rootDepObj: any
  if (!bom.components || !Array.isArray(bom.components)) {
    logger.warn("BOM does not have components array, skipping TLD extraction and returning full BOM")
    return bom
  }
  if (!bom.dependencies || !Array.isArray(bom.dependencies)) {
    logger.warn("BOM does not have dependencies array, skipping TLD extraction and returning full BOM")
    return bom
  }
  logger.info(`Bom components length before tld extract: ${bom.components.length}`)
  logger.info(`rootComponentRef: ${rootComponentRef}`)
  if (rootComponentRef && bom.dependencies.length) {
    rootDepObj = bom.dependencies.find((dep: any) => dep.ref === rootComponentRef)

    if (rootDepObj && rootDepObj.dependsOn && Array.isArray(rootDepObj.dependsOn) && rootDepObj.dependsOn.length && bom.components && bom.components.length) {
      newBom.components = bom.components.filter((comp: any) => {
        return rootDepObj.dependsOn.includes(comp["bom-ref"])
      })
      newBom.dependencies = []
      newBom.dependencies[0] = {
        ...rootDepObj,
        dependsOn: Array.isArray(rootDepObj.dependsOn) ? rootDepObj.dependsOn : []
      }
    }
  }

  const finalBom = Object.assign(bom, newBom)
  logger.info(`Bom components length AFTER tld extract: ${finalBom.components.length}`)

  return finalBom
}

const DEV_DEPENDENCY_PATTERNS = {
  maven: {
    propertyName: 'cdx:maven:component_scope',
    devValues: ['test']
  },
  npm: {
    propertyName: 'cdx:npm:package:development', 
    devValues: ['true']
  },
  nuget: {
    propertyName: 'cdx:nuget:development',
    devValues: ['true']
  },
  golang: {
    propertyName: 'cdx:go:build_tag',
    devValues: ['test', 'testing', 'dev', 'development']
  },
  gradle: {
    propertyName: 'cdx:gradle:component_scope',
    devValues: ['testImplementation', 'testCompile', 'testRuntime']
  }
};

/** A generator-written dev, test or build classification: a DEV_DEPENDENCY_PATTERNS property matches. */
function isDevMarked(component: any): boolean {
  if (!Array.isArray(component?.properties)) return false
  for (const [ecosystem, pattern] of Object.entries(DEV_DEPENDENCY_PATTERNS)) {
    const property = component.properties.find((prop: any) => prop?.name === pattern.propertyName)
    if (property && pattern.devValues.includes(property.value)) {
      logger.debug(`Component ${component['bom-ref']} marked as dev dependency (${ecosystem}): ${property.name}=${property.value}`)
      return true
    }
  }
  return false
}

/** Metadata property of a merged BOM (FDAW-6 3.3): how many generator-marked dev components were left out. */
export const DEV_COMPONENTS_EXCLUDED_PROPERTY = 'reliza:export:devComponentsExcluded'
/** Metadata property of a merged BOM (FDAW-6 3.3): how many `scope: excluded` components were left out. */
export const EXCLUDED_SCOPE_DROPPED_PROPERTY = 'reliza:export:excludedScopeDropped'
/** Metadata property of a merged BOM (FDAW-19 3.2): how many `scope: optional` components an ignoreDev merge left out. */
export const OPTIONAL_SCOPE_DROPPED_PROPERTY = 'reliza:export:optionalScopeDropped'

export type DevExclusionResult = {
  bom: any,
  devExcluded: number,
  excludedScopeDropped: number,
  optionalExcluded: number,
  // FDAW-369 3.1: one entry for every node counted, under the same rule, so each list is as long as its count.
  removed: { excluded: RemovedComponent[], dev: RemovedComponent[], optional: RemovedComponent[] }
}

type DevDropRule = 'excluded' | 'dev' | 'optional'

/** The rule of FDAW-6 3.1 that drops a component, in precedence order, or undefined when it stays. */
function devDropRule(component: any, dropOptional: boolean, dropExcluded: boolean): DevDropRule | undefined {
  if (dropExcluded && component?.scope === 'excluded') return 'excluded'
  if (isDevMarked(component)) return 'dev'
  if (dropOptional && component?.scope === 'optional') return 'optional'
  return undefined
}

/** Every node of a subtree, the node itself included. */
function subtreeOf(component: any): any[] {
  const out: any[] = [component]
  if (Array.isArray(component?.components)) for (const c of component.components) out.push(...subtreeOf(c))
  return out
}

/**
 * FDAW-6 3.1 (B6, B10): leaves out of one input the components the generator itself put outside the
 * shipped inventory, for every merge: `scope: excluded` (always), a DEV_DEPENDENCY_PATTERNS
 * property (always) and, with `dropOptional` (the profile excludes optional dependencies, ignoreDev),
 * `scope: optional`; `dropExcluded` false (a profile keeping the excluded scope, FDAW-19 3.2) skips
 * the first rule. A component matching several rules counts once, under the first in that order.
 * The root (`metadata.component`) is never dropped; `components[]` is walked at any depth and a
 * dropped component takes its nested components with it, each counted under the dropped node's rule.
 * Every dependency entry whose `ref` is a dropped ref goes and every dropped ref leaves every
 * `dependsOn` and `provides`; nothing is re-evaluated transitively. Services are untouched. Pure:
 * with nothing to drop it returns the input itself.
 */
export function dropExcludedAndDevComponents(bom: any, opts: { dropOptional: boolean, dropExcluded?: boolean }): DevExclusionResult {
  const dropExcluded = opts.dropExcluded ?? true
  const none = { bom, devExcluded: 0, excludedScopeDropped: 0, optionalExcluded: 0, removed: { excluded: [], dev: [], optional: [] } }
  if (!bom || typeof bom !== 'object' || !Array.isArray(bom.components)) return none
  const counts: Record<DevDropRule, number> = { excluded: 0, dev: 0, optional: 0 }
  const removed: Record<DevDropRule, RemovedComponent[]> = { excluded: [], dev: [], optional: [] }
  const dropped = new Set<string>()
  const filter = (components: any[]): any[] => {
    let changed = false
    const kept: any[] = []
    for (const component of components) {
      const rule = devDropRule(component, opts.dropOptional, dropExcluded)
      if (rule) {
        changed = true
        for (const node of subtreeOf(component)) {
          counts[rule]++
          removed[rule].push(removedComponentOf(node))
          const ref = bomRefOf(node)
          if (ref) dropped.add(ref)
        }
        continue
      }
      if (Array.isArray(component?.components)) {
        const nested = filter(component.components)
        if (nested !== component.components) {
          changed = true
          kept.push({ ...component, components: nested })
          continue
        }
      }
      kept.push(component)
    }
    return changed ? kept : components
  }
  const components = filter(bom.components)
  if (components === bom.components) return none
  // The root keeps its ref even when a dropped node shares it.
  const rootRef = bomRefOf(bom.metadata?.component)
  if (rootRef) dropped.delete(rootRef)

  const out: any = { ...bom, components }
  if (Array.isArray(bom.dependencies)) {
    out.dependencies = bom.dependencies
      .filter((dep: any) => !(typeof dep?.ref === 'string' && dropped.has(dep.ref)))
      .map((dep: any) => {
        let next = dep
        for (const key of ['dependsOn', 'provides']) {
          if (!Array.isArray(dep?.[key]) || !dep[key].some((r: any) => dropped.has(r))) continue
          next = next === dep ? { ...dep } : next
          next[key] = dep[key].filter((r: any) => !dropped.has(r))
        }
        return next
      })
  }
  const total = counts.excluded + counts.dev + counts.optional
  logger.info(`Dev and excluded-scope filter: ${total} components left out (excluded scope ${counts.excluded}, dev ${counts.dev}, optional ${counts.optional})`)
  return { bom: out, devExcluded: counts.dev, excludedScopeDropped: counts.excluded, optionalExcluded: counts.optional, removed }
}

/**
 * FDAW-369 3.1: the name fields of a node left out, as the input gave them: each non-empty string of
 * group, name, version and purl; the purl without a credential userinfo (stripPurlQualifierCredentials,
 * the rule stripPurlCredentials applies to kept nodes). Cleaned and cut later, in settleRemoved.
 */
function removedComponentOf(node: any): RemovedComponent {
  const out: RemovedComponent = {}
  for (const key of ['group', 'name', 'version'] as const) {
    const value = node?.[key]
    if (typeof value === 'string' && value !== '') out[key] = value
  }
  if (typeof node?.purl === 'string' && node.purl !== '') out.purl = stripPurlQualifierCredentials(node.purl)
  return out
}

/** The filter of the `ignoreDev` knob: dev, excluded and optional components left out (FDAW-6 3.1). */
export function extractDevFilteredBom(bom: any): any {
  return dropExcludedAndDevComponents(bom, { dropOptional: true }).bom
}

/**
 * Metadata property a file-filtered merged BOM carries: how many components of type
 * `file` were left out of it. Absent means the document was not filtered; "0" means it
 * was filtered and nothing matched. Kept outside the reliza:support:* namespace, which
 * ReARM strips from every export.
 */
export const FILE_COMPONENTS_EXCLUDED_PROPERTY = 'reliza:export:fileComponentsExcluded'

/** The CycloneDX component type the file filter leaves out (SCORE-10 3.2's definition, exactly). */
export const CDX_COMPONENT_TYPE_FILE = 'file'

export type FileFilterResult = {
  bom: any,
  excludedCount: number
}

function isFileComponent(component: any): boolean {
  return component?.type === CDX_COMPONENT_TYPE_FILE
}

/**
 * Drops the file components of a list, walking nested components. A non-file component
 * nested under a dropped file takes the file's place in the parent list, so filtering
 * never removes anything but files. Collects the dropped bom-refs into `dropped`.
 */
function dropFileComponents(components: any[], dropped: Set<string>, rootRef: string | undefined): { kept: any[], count: number } {
  const kept: any[] = []
  let count = 0
  for (const component of components) {
    const ref = component?.['bom-ref']
    const nested = Array.isArray(component?.components) ? dropFileComponents(component.components, dropped, rootRef) : null
    if (nested) count += nested.count
    if (isFileComponent(component) && ref !== rootRef) {
      count++
      if (ref) dropped.add(ref)
      if (nested) kept.push(...nested.kept)
    } else if (nested) {
      kept.push({ ...component, components: nested.kept })
    } else {
      kept.push(component)
    }
  }
  return { kept, count }
}

/**
 * The non-dropped refs a dropped ref stood for in the graph: what its own entry depended
 * on, following further dropped refs transitively, first-seen order. A cycle through
 * dropped refs terminates on the visited set. Only complete answers are memoised (one per
 * top-level call), so a partial result from inside a cycle is never reused.
 */
function spliceTargets(ref: string, dropped: Set<string>, edges: Map<string, string[]>, memo: Map<string, string[]>): string[] {
  const known = memo.get(ref)
  if (known) return known
  const out: string[] = []
  const visited = new Set<string>([ref])
  const walk = (from: string) => {
    for (const next of edges.get(from) || []) {
      if (!dropped.has(next)) {
        out.push(next)
      } else if (memo.has(next)) {
        out.push(...memo.get(next)!)
      } else if (!visited.has(next)) {
        visited.add(next)
        walk(next)
      }
    }
  }
  walk(ref)
  const unique = Array.from(new Set(out))
  memo.set(ref, unique)
  return unique
}

function withoutDropped(refs: any, dropped: Set<string>): any {
  return Array.isArray(refs) ? refs.filter((r: any) => !dropped.has(r)) : refs
}

function hadRefs(refs: any): boolean {
  return Array.isArray(refs) && refs.length > 0
}

function isEmptyList(refs: any): boolean {
  return !Array.isArray(refs) || refs.length === 0
}

/**
 * Leaves the CycloneDX components of type `file` out of a BOM (SCORE-11), repairing every
 * reference to them so the document stays consistent:
 * - dependencies: a dropped component's own entry goes; in every other entry a dropped
 *   ref is replaced by the non-file refs it depended on (transitively), so code reached
 *   only through a file stays reachable from what depended on the file; `provides` is
 *   filtered without splicing;
 * - compositions: dropped refs leave `assemblies` and `dependencies`; an entry the filter
 *   emptied (and that names no vulnerabilities) goes; `aggregate` is unchanged;
 * - vulnerabilities[].affects and annotations[].subjects: dropped refs go, and an entry
 *   the filter emptied goes.
 * `metadata.component` is never dropped, but its own nested components are filtered like the
 * rest (counted too, so a root that carries file children in any merge reports them); kept
 * components are neither changed nor re-ordered. Writes FILE_COMPONENTS_EXCLUDED_PROPERTY into
 * metadata.properties: the
 * number left out here plus `inheritedCount` (what the inputs of a merge had already
 * left out), replacing a value already present so the document carries exactly one.
 */
export function extractFileFilteredBom(bom: any, inheritedCount: number = 0): FileFilterResult {
  const rootRef: string | undefined = bom?.metadata?.component?.['bom-ref']
  const dropped = new Set<string>()
  const top = Array.isArray(bom?.components)
    ? dropFileComponents(bom.components, dropped, rootRef)
    : { kept: bom?.components, count: 0 }
  const kept = top.kept
  // The root's own children too: the bom-ref de-dup and the release root fold (SCORE-57) hoist
  // the children of a folded copy of the root there.
  const rootChildren = Array.isArray(bom?.metadata?.component?.components)
    ? dropFileComponents(bom.metadata.component.components, dropped, rootRef)
    : null
  const count = top.count + (rootChildren ? rootChildren.count : 0)
  logger.info(`File filter: ${count} file components left out, ${Array.isArray(kept) ? kept.length : 0} top-level kept`)

  const out: any = { ...bom }
  if (bom?.components !== undefined) out.components = kept

  if (Array.isArray(bom?.dependencies)) {
    const edges = new Map<string, string[]>()
    for (const dep of bom.dependencies) {
      if (dep?.ref && Array.isArray(dep.dependsOn)) edges.set(dep.ref, dep.dependsOn)
    }
    const memo = new Map<string, string[]>()
    out.dependencies = bom.dependencies
      .filter((dep: any) => !dropped.has(dep?.ref))
      .map((dep: any) => {
        if (!dropped.size) return dep
        const repaired: any = { ...dep }
        if (Array.isArray(dep.dependsOn)) {
          const refs: string[] = []
          for (const r of dep.dependsOn) {
            if (dropped.has(r)) refs.push(...spliceTargets(r, dropped, edges, memo))
            else refs.push(r)
          }
          repaired.dependsOn = Array.from(new Set(refs)).filter(r => r !== dep.ref)
        }
        if (Array.isArray(dep.provides)) repaired.provides = withoutDropped(dep.provides, dropped)
        return repaired
      })
  }

  if (Array.isArray(bom?.compositions) && dropped.size) {
    out.compositions = bom.compositions
      .map((c: any) => {
        const next = { ...c }
        if (Array.isArray(c.assemblies)) next.assemblies = withoutDropped(c.assemblies, dropped)
        if (Array.isArray(c.dependencies)) next.dependencies = withoutDropped(c.dependencies, dropped)
        return next
      })
      .filter((c: any, i: number) => {
        const before = bom.compositions[i]
        const emptiedByFilter = (hadRefs(before.assemblies) || hadRefs(before.dependencies))
          && isEmptyList(c.assemblies) && isEmptyList(c.dependencies)
        return !(emptiedByFilter && isEmptyList(c.vulnerabilities))
      })
  }

  if (Array.isArray(bom?.vulnerabilities) && dropped.size) {
    out.vulnerabilities = bom.vulnerabilities
      .map((v: any) => Array.isArray(v.affects)
        ? { ...v, affects: v.affects.filter((a: any) => !dropped.has(a?.ref)) }
        : v)
      .filter((v: any, i: number) => !(hadRefs(bom.vulnerabilities[i].affects) && isEmptyList(v.affects)))
  }

  if (Array.isArray(bom?.annotations) && dropped.size) {
    out.annotations = bom.annotations
      .map((a: any) => Array.isArray(a.subjects) ? { ...a, subjects: withoutDropped(a.subjects, dropped) } : a)
      .filter((a: any, i: number) => !(hadRefs(bom.annotations[i].subjects) && isEmptyList(a.subjects)))
  }

  const excludedCount = count + inheritedCount
  const metadata = { ...(bom?.metadata || {}) }
  if (rootChildren && rootChildren.count > 0) metadata.component = { ...metadata.component, components: rootChildren.kept }
  const properties = Array.isArray(metadata.properties)
    ? metadata.properties.filter((p: any) => p?.name !== FILE_COMPONENTS_EXCLUDED_PROPERTY)
    : []
  properties.push({ name: FILE_COMPONENTS_EXCLUDED_PROPERTY, value: String(excludedCount) })
  metadata.properties = properties
  out.metadata = metadata

  return { bom: out, excludedCount }
}

/** The file-component count a BOM says was already left out of it, 0 when it says nothing. */
export function fileComponentsExcludedOf(bom: any): number {
  const props = bom?.metadata?.properties
  if (!Array.isArray(props)) return 0
  const prop = props.find((p: any) => p?.name === FILE_COMPONENTS_EXCLUDED_PROPERTY)
  const n = prop ? parseInt(prop.value, 10) : 0
  return Number.isFinite(n) && n > 0 ? n : 0
}

/**
 * Metadata property a merged BOM carries when the merge had to fold components that
 * shared one bom-ref (SCORE-13): how many copies were folded into their first
 * occurrence. Written only when that number is above 0, so a merge without a duplicate
 * produces the same document as before.
 */
export const BOM_REFS_DEDUPLICATED_PROPERTY = 'reliza:export:bomRefsDeduplicated'

export type BomRefDedupResult = {
  bom: any,
  count: number
}

/** Fields that never move from a duplicate onto its survivor (the survivor's stand). */
const DEDUP_SKIPPED_FIELDS = new Set(['bom-ref', 'type', 'components'])

function bomRefOf(component: any): string | undefined {
  const ref = component?.['bom-ref']
  return typeof ref === 'string' && ref !== '' ? ref : undefined
}

function isEmptyValue(value: any): boolean {
  if (value === undefined || value === null || value === '') return true
  if (Array.isArray(value)) return value.length === 0
  if (typeof value === 'object') return Object.keys(value).length === 0
  return false
}

/**
 * The survivor's list followed by the duplicate's entries whose key it does not hold yet,
 * in their order. Returns the survivor's own list (same object) when nothing is added.
 */
function unionByKey(survivor: any, duplicate: any, keyOf: (entry: any) => string, prepare?: (list: any[]) => any[]): any {
  if (!Array.isArray(duplicate) || duplicate.length === 0) return survivor
  if (isEmptyValue(survivor)) return duplicate
  if (!Array.isArray(survivor)) return survivor
  const seen = new Set<string>((prepare ? prepare(survivor) : survivor).map(keyOf))
  const added: any[] = []
  for (const entry of (prepare ? prepare(duplicate) : duplicate)) {
    const key = keyOf(entry)
    if (seen.has(key)) continue
    seen.add(key)
    added.push(entry)
  }
  return added.length ? [...survivor, ...added] : survivor
}

/**
 * The license-object fields that make two entries with one id (or name) different entries of a list, per CycloneDX
 * version: `bom-ref` from 1.5, `acknowledgement` from 1.6 (TPF-56 architecture 3.2). The same rows as
 * EXPRESSION_FIELDS_KEPT_ON_LICENSE today, kept apart on purpose: that list may grow (TPF-55 5.3), this one must not.
 */
const LICENSE_DISTINGUISHING_FIELDS = new Map<string, readonly string[]>([
  ['1.5', ['bom-ref']],
  ['1.6', ['acknowledgement', 'bom-ref']],
  ['1.7', ['acknowledgement', 'bom-ref']],
]);

/** `<acknowledgement>\u0000<bom-ref>` of a license object; a part is blank unless the version defines the field and the value is a string. */
function licenseDiscriminator(license: any, specVersion?: string): string {
  const fields = typeof specVersion === 'string' ? LICENSE_DISTINGUISHING_FIELDS.get(specVersion) : undefined;
  const part = (field: string) => (fields?.includes(field) && typeof license?.[field] === 'string') ? license[field] : '';
  return `${part('acknowledgement')}\u0000${part('bom-ref')}`;
}

function licenseKey(entry: any, specVersion?: string): string {
  if (typeof entry?.expression === 'string') return `expression:${entry.expression}`
  if (typeof entry?.license?.id === 'string') return `id:${entry.license.id}\u0000${licenseDiscriminator(entry.license, specVersion)}`
  if (typeof entry?.license?.name === 'string') return `name:${entry.license.name}\u0000${licenseDiscriminator(entry.license, specVersion)}`
  return `json:${JSON.stringify(entry)}`
}

/** Whether a `licenses` entry is an `expression` entry. */
function isExpressionEntry(entry: any): boolean {
  return !!entry && typeof entry === 'object' && 'expression' in entry
}

/** Whether a `licenses` list holds an `expression` entry. */
function hasExpressionEntry(list: any[]): boolean {
  return list.some(isExpressionEntry)
}

/**
 * SCORE-40 ADR-9: whether a fold that keeps `kept` and drops `dropped` loses an entry, that is
 * whether `dropped` holds an entry whose licenseKey (expression text, else id, else name) no entry
 * of `kept` has. A fold line is logged only then: an expression beside the same expression loses
 * nothing.
 */
function losesLicenseEntry(kept: any[], dropped: any[], specVersion?: string): boolean {
  return losesLicenseEntryBy(kept, dropped, (e: any) => licenseKey(e, specVersion))
}

/**
 * losesLicenseEntry with the key given: whether `dropped` holds an entry whose key no entry of
 * `kept` has. An entry keyed '' is ignored on both sides (SCORE-68 ADR-3: merge-boms ignores it).
 */
function losesLicenseEntryBy(kept: any[], dropped: any[], keyOf: (entry: any) => string): boolean {
  const keys = new Set(kept.map(keyOf).filter((k: string) => k !== ''))
  return dropped.some((entry: any) => {
    const k = keyOf(entry)
    return k !== '' && !keys.has(k)
  })
}

/** The expression texts that assert no licence (SCORE-44 ADR-2): a fold that drops one loses nothing. */
const NO_LICENSE_ASSERTED = new Set(['NOASSERTION', 'NONE'])

/**
 * SCORE-44 ADR-2: the listed licence expressions a fold that keeps `kept` and drops `dropped` loses,
 * both lists as the fold compared them. The `expression` entries of `dropped`, in order, whose
 * licenseKey no entry of `kept` has, leaving out NOASSERTION and NONE (trimmed, any case), each
 * distinct text once. Ids and names are never returned. A non-array on either side returns none.
 */
export function droppedLicenseExpressions(kept: any, dropped: any, specVersion?: string): string[] {
  if (!Array.isArray(kept) || !Array.isArray(dropped)) return []
  const keys = new Set(kept.map((e: any) => licenseKey(e, specVersion)))
  const out: string[] = []
  for (const entry of dropped) {
    if (!isExpressionEntry(entry) || typeof entry.expression !== 'string') continue
    if (keys.has(licenseKey(entry, specVersion))) continue
    if (NO_LICENSE_ASSERTED.has(entry.expression.trim().toUpperCase())) continue
    if (!out.includes(entry.expression)) out.push(entry.expression)
  }
  return out
}

/**
 * SCORE-44 ADR-1: records on a component each dropped licence expression it does not record yet,
 * as a DROPPED_LICENSE_PROPERTY entry with the text as the value, appended after its properties in
 * the given order. Always writes a new `properties` array, never into the one it found: a list a
 * de-dup fold took from a duplicate is the duplicate's own object. Returns the number appended; a
 * non-object component or no expression is a no-op.
 */
export function recordDroppedLicenses(component: any, expressions: string[]): number {
  if (!component || typeof component !== 'object' || Array.isArray(component)) return 0
  if (!Array.isArray(expressions) || expressions.length === 0) return 0
  const found = Array.isArray(component.properties) ? component.properties : []
  const recorded = new Set(found.filter((p: any) => p?.name === DROPPED_LICENSE_PROPERTY).map((p: any) => p.value))
  const added: any[] = []
  for (const expression of expressions) {
    if (typeof expression !== 'string' || recorded.has(expression)) continue
    recorded.add(expression)
    added.push({ name: DROPPED_LICENSE_PROPERTY, value: expression })
  }
  if (added.length > 0) component.properties = [...found, ...added]
  return added.length
}

/**
 * SCORE-40 ADR-6: two `licenses` lists folded into one. Both are normalised first, so a
 * single-id expression counts as an id. An empty or absent survivor list takes the duplicate's
 * whole; when either list holds an `expression` entry the survivor's list stands whole, the same
 * object, and the duplicate's is dropped (CycloneDX 1.6 cannot union an expression with
 * anything), logged when the duplicate held an entry the survivor lacks (ADR-9); otherwise the two
 * are unioned by expression, id or name, survivor first. `dropped` holds the listed expressions
 * the fold lost (SCORE-44 ADR-2), for the caller to record on the survivor.
 */
function foldLicenseLists(survivor: any, duplicate: any, ref?: string, specVersion?: string): { licenses: any, dropped: string[] } {
  if (!Array.isArray(duplicate) || duplicate.length === 0) return { licenses: survivor, dropped: [] }
  if (isEmptyValue(survivor)) return { licenses: duplicate, dropped: [] }
  if (!Array.isArray(survivor)) return { licenses: survivor, dropped: [] }
  const kept = normalizeLicenses(survivor, specVersion) || []
  const added = normalizeLicenses(duplicate, specVersion) || []
  if (hasExpressionEntry(kept) || hasExpressionEntry(added)) {
    if (losesLicenseEntry(kept, added, specVersion)) {
      logger.info({ bomRef: ref, kept: survivor, dropped: duplicate }, 'bom-ref de-dup: an expression cannot be unioned, the survivor licenses stand')
    }
    return { licenses: survivor, dropped: droppedLicenseExpressions(kept, added, specVersion) }
  }
  const union = unionByKey(kept, added, (e: any) => licenseKey(e, specVersion))
  return { licenses: union === kept ? survivor : union, dropped: [] }
}

const DEDUP_LIST_UNIONS: Record<string, (survivor: any, duplicate: any) => any> = {
  hashes: (s, d) => unionByKey(s, d, (h) => `${h?.alg}`),
  externalReferences: (s, d) => unionByKey(s, d, (r) => `${r?.type}\u0000${r?.url}`),
  properties: (s, d) => unionByKey(s, d, (p) => `${p?.name}\u0000${p?.value}`),
  tags: (s, d) => unionByKey(s, d, (t) => (typeof t === 'string' ? t : JSON.stringify(t)))
}

/**
 * SCORE-13 ADR-4: the survivor wins, nothing is dropped. A field the survivor lacks or has empty
 * is taken from the duplicate; a non-empty survivor value is never overwritten. The
 * identity lists are unioned, survivor first; the one exception is a `licenses` list
 * beside an expression, which the survivor keeps whole (SCORE-40 ADR-6), recording each listed
 * expression it loses (SCORE-44 ADR-2). The duplicate's `type` is dropped and its
 * `components` are hoisted by the caller.
 */
function mergeDuplicateInto(survivor: any, duplicate: any, specVersion?: string): void {
  let dropped: string[] = []
  for (const key of Object.keys(duplicate)) {
    if (DEDUP_SKIPPED_FIELDS.has(key)) continue
    const union = DEDUP_LIST_UNIONS[key]
    if (key === 'licenses') {
      const fold = foldLicenseLists(survivor.licenses, duplicate.licenses, bomRefOf(survivor), specVersion)
      survivor.licenses = fold.licenses
      dropped = fold.dropped
    } else if (union) {
      survivor[key] = union(survivor[key], duplicate[key])
    } else if (isEmptyValue(survivor[key]) && !isEmptyValue(duplicate[key])) {
      survivor[key] = duplicate[key]
    }
  }
  // After the duplicate's own properties, which may carry records of a lower merge, are unioned.
  recordDroppedLicenses(survivor, dropped)
}

function hasRepeatedBomRef(bom: any): boolean {
  const seen = new Set<string>()
  let repeated = false
  const visit = (component: any) => {
    if (repeated || !component || typeof component !== 'object') return
    const ref = bomRefOf(component)
    if (ref) {
      if (seen.has(ref)) {
        repeated = true
        return
      }
      seen.add(ref)
    }
    if (Array.isArray(component.components)) component.components.forEach(visit)
  }
  visit(bom?.metadata?.component)
  if (Array.isArray(bom?.components)) bom.components.forEach(visit)
  return repeated
}

/**
 * SCORE-13 ADR-3: one pre-order, depth-first walk, `metadata.component` first, then `components[]`
 * in document order, each component before its own children. The first occurrence of a
 * bom-ref survives; a later one is removed where it sits, merged into the survivor, and
 * its children are appended after the survivor's children (once the survivor's own list
 * has been walked) and walked in turn, so a duplicate nested in a duplicate is found too.
 * Works on shallow copies: the input is never changed.
 */
function dedupeComponentTree(root: any, components: any, specVersion?: string): { root: any, components: any, count: number } {
  const survivors = new Map<string, any>()
  // A survivor whose children are being walked, with the children of its duplicates
  // found meanwhile, appended once the current list is done.
  const open = new Map<any, any[]>()
  let count = 0

  const fill = (survivor: any, children: any[]) => {
    const pending = open.get(survivor)
    if (pending) {
      pending.push(...children)
      return
    }
    if (!Array.isArray(survivor.components)) survivor.components = []
    let batch = children
    while (batch.length) {
      open.set(survivor, [])
      walkInto(batch, survivor.components)
      batch = open.get(survivor)!
    }
    open.delete(survivor)
  }

  const place = (component: any, out: any[]): void => {
    if (!component || typeof component !== 'object') {
      out.push(component)
      return
    }
    const ref = bomRefOf(component)
    const survivor = ref ? survivors.get(ref) : undefined
    if (survivor) {
      count++
      mergeDuplicateInto(survivor, component, specVersion)
      if (Array.isArray(component.components) && component.components.length) fill(survivor, component.components)
      return
    }
    const copy = { ...component }
    if (ref) survivors.set(ref, copy)
    out.push(copy)
    if (Array.isArray(component.components)) {
      copy.components = []
      fill(copy, component.components)
    }
  }

  const walkInto = (list: any[], out: any[]) => {
    for (const component of list) place(component, out)
  }

  let rootOut = root
  if (root && typeof root === 'object') {
    const rootList: any[] = []
    place(root, rootList)
    rootOut = rootList[0]
  }
  let componentsOut = components
  if (Array.isArray(components)) {
    componentsOut = []
    walkInto(components, componentsOut)
  }
  return { root: rootOut, components: componentsOut, count }
}

function uniqueInOrder(refs: any[]): any[] {
  return Array.from(new Set(refs))
}

function hasRepeats(refs: any): boolean {
  return Array.isArray(refs) && new Set(refs).size !== refs.length
}

/** Entries with one `ref` folded into the first; the named lists unioned in order. */
function foldByRef(entries: any, listKeys: string[], unionList: (a: any[], b: any[]) => any[]): any {
  if (!Array.isArray(entries)) return entries
  const position = new Map<string, number>()
  const out: any[] = []
  let folded = false
  for (const entry of entries) {
    const ref = entry?.ref
    if (typeof ref !== 'string' || !position.has(ref)) {
      if (typeof ref === 'string') position.set(ref, out.length)
      out.push(entry)
      continue
    }
    folded = true
    const index = position.get(ref)!
    const merged = { ...out[index] }
    for (const key of listKeys) {
      if (!Array.isArray(entry[key])) continue
      merged[key] = unionList(Array.isArray(merged[key]) ? merged[key] : [], entry[key])
    }
    out[index] = merged
  }
  return folded ? out : entries
}

function withoutRepeats(entry: any, keys: string[]): any {
  if (!keys.some((key) => hasRepeats(entry?.[key]))) return entry
  const next = { ...entry }
  for (const key of keys) if (hasRepeats(entry[key])) next[key] = uniqueInOrder(entry[key])
  return next
}

/** The list itself when no entry changed, else a new list of the (possibly new) entries. */
function mapIfChanged(list: any, fn: (entry: any) => any): any {
  if (!Array.isArray(list)) return list
  const mapped = list.map(fn)
  return mapped.some((entry, i) => entry !== list[i]) ? mapped : list
}

function affectedVersionKey(v: any): string {
  return JSON.stringify([v?.version, v?.range, v?.status])
}

/**
 * Folds the components that share one bom-ref into its first occurrence (SCORE-13).
 * CycloneDX requires bom-refs to be unique; merge-boms reads only the top level of its
 * inputs, and carries a folded duplicate's nested components into the survivor (rearm-cli
 * 26.12.7, FDAW-428), so a component an input repeats inside its own subtree (and the nesting a
 * HIERARCHICAL merge builds) reaches the merged document twice. Rules:
 * - the key is the bom-ref string exactly (SCORE-13 ADR-2); components without one are not touched;
 * - walk and survivor as in dedupeComponentTree (SCORE-13 ADR-3), fields as in mergeDuplicateInto
 *   (SCORE-13 ADR-4);
 * - reference lists (SCORE-13 ADR-5): no ref changes, because the survivor keeps the bom-ref every
 *   reference already names; `dependencies` entries of one ref are folded into the first
 *   (`dependsOn` and `provides` unioned in order), composition `assemblies` and
 *   `dependencies` lose repeats, `vulnerabilities[].affects` of one ref are folded
 *   (`versions` unioned), `annotations[].subjects` lose repeats; a list with nothing to
 *   repair is the same object.
 * With no duplicate the input is returned as is; otherwise the document gains
 * BOM_REFS_DEDUPLICATED_PROPERTY with the number of copies folded.
 */
export function dedupeBomRefs(bom: any): BomRefDedupResult {
  if (!bom || typeof bom !== 'object' || !hasRepeatedBomRef(bom)) return { bom, count: 0 }

  const tree = dedupeComponentTree(bom.metadata?.component, bom.components, bom.specVersion)
  const out: any = { ...bom }
  if (bom.components !== undefined) out.components = tree.components

  if ('dependencies' in bom) {
    out.dependencies = foldByRef(bom.dependencies, ['dependsOn', 'provides'], (a, b) => uniqueInOrder([...a, ...b]))
  }
  if ('compositions' in bom) {
    out.compositions = mapIfChanged(bom.compositions, (c: any) => withoutRepeats(c, ['assemblies', 'dependencies']))
  }
  if ('vulnerabilities' in bom) {
    out.vulnerabilities = mapIfChanged(bom.vulnerabilities, (v: any) => {
      if (!Array.isArray(v?.affects)) return v
      const affects = foldByRef(v.affects, ['versions'], (a, b) => unionByKey(a, b, affectedVersionKey))
      return affects === v.affects ? v : { ...v, affects }
    })
  }
  if ('annotations' in bom) {
    out.annotations = mapIfChanged(bom.annotations, (a: any) => withoutRepeats(a, ['subjects']))
  }

  const metadata = { ...(bom.metadata || {}) }
  if (bom.metadata?.component !== undefined) metadata.component = tree.root
  const properties = Array.isArray(metadata.properties)
    ? metadata.properties.filter((p: any) => p?.name !== BOM_REFS_DEDUPLICATED_PROPERTY)
    : []
  properties.push({ name: BOM_REFS_DEDUPLICATED_PROPERTY, value: String(tree.count) })
  metadata.properties = properties
  out.metadata = metadata

  logger.info(`bom-ref de-dup: ${tree.count} duplicate components folded into their first occurrence`)
  return { bom: out, count: tree.count }
}

export type ServiceCarryResult = {
  bom: any,
  count: number
}

/** Every component bom-ref in the tree: `metadata.component`, `components[]`, at any depth. */
function componentBomRefs(bom: any): Set<string> {
  const refs = new Set<string>()
  const visit = (component: any) => {
    if (!component || typeof component !== 'object') return
    const ref = bomRefOf(component)
    if (ref) refs.add(ref)
    if (Array.isArray(component.components)) component.components.forEach(visit)
  }
  visit(bom?.metadata?.component)
  if (Array.isArray(bom?.components)) bom.components.forEach(visit)
  return refs
}

/** A service's own bom-ref and those of the services nested inside it. */
function serviceBomRefs(service: any, into: Set<string> = new Set<string>()): Set<string> {
  if (!service || typeof service !== 'object') return into
  const ref = bomRefOf(service)
  if (ref) into.add(ref)
  if (Array.isArray(service.services)) service.services.forEach((s: any) => serviceBomRefs(s, into))
  return into
}

/** Every ref a dependency entry names: its `ref`, its `dependsOn[]` and its `provides[]`. */
function dependencyRefsNamed(bom: any): Set<string> {
  const named = new Set<string>()
  if (!Array.isArray(bom?.dependencies)) return named
  for (const dep of bom.dependencies) {
    if (typeof dep?.ref === 'string') named.add(dep.ref)
    for (const key of ['dependsOn', 'provides']) {
      if (Array.isArray(dep?.[key])) dep[key].forEach((r: any) => { if (typeof r === 'string') named.add(r) })
    }
  }
  return named
}

/**
 * Re-attaches the inputs' `services[]` to a merged BOM (SCORE-14 ADR-1, ADR-2). rearm-cli
 * merge-boms carries the inputs' dependency entries but never reads their services, so an
 * entry whose `ref` is a service resolves to nothing in the merged document. Rules:
 * - top-level `services[]` of every input, in input order; nested services stay in their parent;
 * - union into the merged document's own `services` (its entries first) keyed by the exact
 *   bom-ref string: the first occurrence wins whole, later ones are dropped (and not counted);
 *   a service without a bom-ref is carried once per distinct JSON serialization;
 * - a service whose bom-ref is also a component bom-ref anywhere in the merged tree is skipped
 *   (warn): the component wins;
 * - `referencedOnly` (the top-level-only export): only a service named, itself or a service
 *   nested in it, by a dependency entry of the merged document (`ref`, `dependsOn[]`,
 *   `provides[]`) is carried.
 * Returns the input object as is when nothing is carried; `count` is the number of services added.
 */
export function carryServices(bom: any, inputs: any[], opts: { referencedOnly: boolean }): ServiceCarryResult {
  if (!bom || typeof bom !== 'object' || !Array.isArray(inputs)) return { bom, count: 0 }
  const candidates = inputs.flatMap((input: any) => Array.isArray(input?.services) ? input.services : [])
  if (!candidates.length) return { bom, count: 0 }

  const existing: any[] = Array.isArray(bom.services) ? bom.services : []
  const seenRefs = new Set<string>()
  const seenUnreferenced = new Set<string>()
  for (const service of existing) {
    const ref = bomRefOf(service)
    if (ref) seenRefs.add(ref)
    else seenUnreferenced.add(JSON.stringify(service))
  }
  const components = componentBomRefs(bom)
  const named = opts.referencedOnly ? dependencyRefsNamed(bom) : null

  const added: any[] = []
  for (const service of candidates) {
    if (!service || typeof service !== 'object') continue
    const ref = bomRefOf(service)
    if (named && !Array.from(serviceBomRefs(service)).some(r => named.has(r))) continue
    if (!ref) {
      const key = JSON.stringify(service)
      if (seenUnreferenced.has(key)) continue
      seenUnreferenced.add(key)
      added.push(service)
      continue
    }
    if (seenRefs.has(ref)) continue
    if (components.has(ref)) {
      logger.warn(`Service carry: service ${ref} shares its bom-ref with a component, the component is kept and the service skipped`)
      continue
    }
    seenRefs.add(ref)
    added.push(service)
  }
  if (!added.length) return { bom, count: 0 }

  logger.info(`Service carry: ${added.length} services carried from the merge inputs`)
  return { bom: { ...bom, services: [...existing, ...added] }, count: added.length }
}

/**
 * Metadata property a merged BOM carries when dependency references that resolve to nothing
 * were dropped from it (SCORE-14 ADR-3): how many entries and list items were removed. Written
 * only when that number is above 0.
 */
export const DANGLING_REFS_DROPPED_PROPERTY = 'reliza:export:danglingRefsDropped'

export type DanglingRefsResult = {
  bom: any,
  count: number
}

const DANGLING_REFS_LOGGED = 20

/**
 * Drops the `dependencies[]` references that resolve to no component or service of the
 * document (SCORE-14 ADR-3), as the last pass of a merge. Resolvable refs are the bom-refs of
 * `metadata.component`, of `components[]` and of `services[]`, at any depth. An entry whose
 * `ref` does not resolve goes; `dependsOn[]` and `provides[]` lose the items that do not
 * resolve, and an entry whose lists become empty stays (an empty `dependsOn` is valid).
 * Every removed entry and every removed item counts 1. `compositions` and
 * `vulnerabilities[].affects` are left alone. With nothing to drop the input is returned as
 * is; otherwise the document gains DANGLING_REFS_DROPPED_PROPERTY with the count, replacing
 * a value already present.
 */
export function dropDanglingRefs(bom: any): DanglingRefsResult {
  if (!bom || typeof bom !== 'object' || !Array.isArray(bom.dependencies)) return { bom, count: 0 }

  const resolvable = componentBomRefs(bom)
  if (Array.isArray(bom.services)) bom.services.forEach((s: any) => serviceBomRefs(s, resolvable))
  const resolves = (ref: any) => typeof ref === 'string' && resolvable.has(ref)

  const dropped: string[] = []
  const dependencies: any[] = []
  for (const dep of bom.dependencies) {
    if (!resolves(dep?.ref)) {
      dropped.push(String(dep?.ref))
      continue
    }
    let next = dep
    for (const key of ['dependsOn', 'provides']) {
      if (!Array.isArray(dep[key]) || dep[key].every(resolves)) continue
      const kept = dep[key].filter((r: any) => {
        if (resolves(r)) return true
        dropped.push(String(r))
        return false
      })
      next = next === dep ? { ...dep } : next
      next[key] = kept
    }
    dependencies.push(next)
  }
  if (!dropped.length) return { bom, count: 0 }

  const shown = dropped.slice(0, DANGLING_REFS_LOGGED).join(', ')
  const more = dropped.length > DANGLING_REFS_LOGGED ? ` and ${dropped.length - DANGLING_REFS_LOGGED} more` : ''
  logger.warn(`Dangling refs: ${dropped.length} dependency references resolve to nothing and were dropped: ${shown}${more}`)

  const metadata = { ...(bom.metadata || {}) }
  const properties = Array.isArray(metadata.properties)
    ? metadata.properties.filter((p: any) => p?.name !== DANGLING_REFS_DROPPED_PROPERTY)
    : []
  properties.push({ name: DANGLING_REFS_DROPPED_PROPERTY, value: String(dropped.length) })
  metadata.properties = properties
  return { bom: { ...bom, dependencies, metadata }, count: dropped.length }
}

/**
 * Property a placeholder component carries (SCORE-15 ADR-2, ADR-3): ReARM holds no SBOM for the
 * component release it stands for, so its dependencies are unknown. The value is the
 * MissingSbomReason ReARM sent.
 */
export const SBOM_MISSING_PROPERTY = 'reliza:sbom:missing'

/**
 * Property a merged component carries once per distinct listed licence expression a fold dropped
 * in favour of the licence kept on that node (SCORE-44 ADR-1): the value is the expression text
 * as the input listed it. Never written for NOASSERTION, NONE or an expression the node still
 * holds; licence ids and names a fold drops are not recorded.
 */
export const DROPPED_LICENSE_PROPERTY = 'reliza:license:dropped'

/**
 * Metadata property a merged BOM carries when it lists placeholder components (SCORE-15 ADR-3):
 * how many, as a decimal string. Absent means every component release of the merge had an SBOM.
 */
export const COMPONENTS_WITHOUT_SBOM_PROPERTY = 'reliza:export:componentsWithoutSbom'

/** The bom-ref of the placeholder for one component release, a ReARM release uuid (SCORE-15 ADR-2). */
export const RELEASE_BOM_REF_PREFIX = 'urn:rearm:release:'

/** The CycloneDX composition aggregate that states the dependencies of the placeholders are unknown. */
export const COMPOSITION_AGGREGATE_UNKNOWN = 'unknown'

export function placeholderBomRef(releaseUuid: string): string {
  return RELEASE_BOM_REF_PREFIX + releaseUuid
}

/**
 * One synthetic merge input per component release ReARM holds no SBOM for (SCORE-15 ADR-1,
 * ADR-2): `metadata.component` describes the release with the bom-ref placeholderBomRef(uuid)
 * and the SBOM_MISSING_PROPERTY marker, `components` is empty and the one dependency entry has
 * an empty `dependsOn`, like every other input root. merge-boms then makes it a component of the
 * merged document and a direct dependency of the merged root. `group`, `supplier`, `purl`,
 * `hashes` (SCORE-30 ADR-3) and `licenses` (SCORE-40 ADR-4, declaredLicenses) are left out when
 * ReARM sent none: a purl or a license is never made up. Nothing is stored for these inputs.
 */
export function placeholderBomObjects(list: MissingSbomComponent[] | null | undefined): any[] {
  if (!Array.isArray(list)) return []
  return list.map(missing => {
    const ref = placeholderBomRef(missing.releaseUuid)
    const component: any = { type: missing.type, name: missing.name, version: missing.version }
    if (missing.group) component.group = missing.group
    if (missing.supplierName) component.supplier = { name: missing.supplierName }
    if (missing.purl) component.purl = missing.purl
    const hashes = cycloneDxHashes(missing.hashes)
    if (hashes.length) component.hashes = hashes
    const licenses = declaredLicenses(missing.licenseExpression, missing.licenseUrl)
    if (licenses) component.licenses = licenses
    component['bom-ref'] = ref
    component.properties = [{ name: SBOM_MISSING_PROPERTY, value: missing.reason }]
    return {
      bomFormat: 'CycloneDX',
      specVersion: '1.6',
      metadata: { component },
      components: [],
      dependencies: [{ ref, dependsOn: [] }]
    }
  })
}

/** The CycloneDX 1.6 `hash-alg` names; a hash under any other name fails schema validation. */
const CYCLONEDX_HASH_ALGS = new Set(['MD5', 'SHA-1', 'SHA-256', 'SHA-384', 'SHA-512', 'SHA3-256', 'SHA3-384',
  'SHA3-512', 'BLAKE2b-256', 'BLAKE2b-384', 'BLAKE2b-512', 'BLAKE3'])

/** The CycloneDX 1.6 `hash-content` pattern. */
const CYCLONEDX_HASH_CONTENT = /^([a-fA-F0-9]{32}|[a-fA-F0-9]{40}|[a-fA-F0-9]{64}|[a-fA-F0-9]{96}|[a-fA-F0-9]{128})$/

/**
 * The entries of `list` a CycloneDX 1.6 document can carry, as plain `{ alg, content }` objects in
 * the order given (SCORE-30 ADR-7). ReARM sends the digest records it holds as recorded; one whose
 * algorithm or value the schema refuses is left out and logged, since stored as is it would fail
 * the merged document's validation and with it the whole export.
 */
function cycloneDxHashes(list: BomHash[] | null | undefined): BomHash[] {
  if (!Array.isArray(list)) return []
  const kept: BomHash[] = []
  for (const h of list) {
    const alg = typeof h?.alg === 'string' ? h.alg.trim() : ''
    const content = typeof h?.content === 'string' ? h.content.trim() : ''
    if (!alg || !content) continue
    if (!CYCLONEDX_HASH_ALGS.has(alg) || !CYCLONEDX_HASH_CONTENT.test(content)) {
      logger.info({ alg }, 'a release digest CycloneDX cannot carry was left out')
      continue
    }
    kept.push({ alg, content })
  }
  return kept
}

/** One SPDX `LicenseRef-` term alone: no operator, no parenthesis, no `+` (SCORE-40 ADR-2). */
const SINGLE_LICENSE_REF = /^LicenseRef-[A-Za-z0-9.-]+$/

/**
 * The CycloneDX 1.6 `licenses` a node carries for the license ReARM declares (SCORE-40 ADR-2):
 * - `expression` not a string or blank after trimming: undefined, nothing to write;
 * - exactly one `LicenseRef-` term with a non-blank `url`: the named form
 *   `[{ license: { name: expression, url } }]`, the one place the url is carried;
 * - anything else: `normalizeLicenses([{ expression }])`, which is `[{ license: { id } }]` for one
 *   SPDX list id (in the list's casing) and `[{ expression }]` for the rest (a compound, a `+` or
 *   `WITH` form, a parenthesised one, a LicenseRef without a url); the url is dropped, CycloneDX
 *   cannot carry one beside an expression.
 * Both values are trimmed and written as sent otherwise: rearm-saas validates them. A fresh array
 * on every call.
 */
export function declaredLicenses(expression: string | null | undefined, url: string | null | undefined): any[] | undefined {
  const value = typeof expression === 'string' ? expression.trim() : ''
  const link = typeof url === 'string' ? url.trim() : ''
  if (value === '') {
    if (link !== '') logger.debug({ url: link }, 'a license url without a license expression was left out')
    return undefined
  }
  if (link !== '' && SINGLE_LICENSE_REF.test(value)) return [{ license: { name: value, url: link } }]
  return normalizeLicenses([{ expression: value }])
}

/** Whether a component names its supplier: a `supplier` object with a non-blank `name`. */
function hasSupplierName(component: any): boolean {
  const name = component?.supplier?.name
  return typeof name === 'string' && name.trim() !== ''
}

/** Whether a component carries at least one hash. */
function hasHashes(component: any): boolean {
  return Array.isArray(component?.hashes) && component.hashes.length > 0
}

/**
 * Whether a component carries a license: a non-empty `licenses` array. An entry asserting
 * NOASSERTION or NONE counts: it is the generator's statement, not ReARM's to replace.
 */
function hasLicenses(component: any): boolean {
  return Array.isArray(component?.licenses) && component.licenses.length > 0
}

/** `component.supplier` with `name` set, keeping any other supplier field already there. */
function withSupplierName(component: any, name: string): any {
  const supplier = component.supplier && typeof component.supplier === 'object' ? component.supplier : {}
  return { ...supplier, name }
}

/** Algorithms an attachment reference names by prefix, and the hex length each must have. */
const REFERENCE_PREFIX_ALGS: Record<string, { alg: string, length: number }> = {
  sha1: { alg: 'SHA-1', length: 40 },
  sha256: { alg: 'SHA-256', length: 64 },
  sha512: { alg: 'SHA-512', length: 128 }
}

const HEX = /^[0-9a-fA-F]+$/

/**
 * The hash a deliverable reference stands for (SCORE-30 ADR-4): the `hash` ReARM stores with an
 * upload attached to a deliverable, its digest. An optional prefix
 * `sha1:`, `sha256:` or `sha512:` (any case) names the algorithm, and the rest must be hex of its
 * length (40, 64, 128); without one, 40 hex characters are SHA-1, 64 SHA-256 and 128 SHA-512.
 * Anything else (a short value, a tag, another algorithm) has no hash: undefined. The content is
 * the hex lower-cased; surrounding whitespace is ignored.
 */
export function hashFromReference(ref: string | null | undefined): BomHash | undefined {
  if (typeof ref !== 'string') return undefined
  let hex = ref.trim()
  let named: { alg: string, length: number } | undefined
  const colon = hex.indexOf(':')
  if (colon >= 0) {
    named = REFERENCE_PREFIX_ALGS[hex.substring(0, colon).toLowerCase()]
    if (!named) return undefined
    hex = hex.substring(colon + 1)
  } else {
    named = Object.values(REFERENCE_PREFIX_ALGS).find(a => a.length === hex.length)
  }
  if (!named || hex.length !== named.length || !HEX.test(hex)) return undefined
  return { alg: named.alg, content: hex.toLowerCase() }
}

/**
 * The attachment facts rebom stores with every upload (the flat row meta) that its root is filled
 * from: the supplier ReARM names for it, what it is attached to and the attachment's reference.
 */
export type RecordMetaFacts = Partial<Pick<RebomOptions, 'supplierName' | 'belongsTo' | 'hash'>>

/** Whether a component's pedigree lists at least one commit. */
function hasPedigreeCommits(component: any): boolean {
  return Array.isArray(component?.pedigree?.commits) && component.pedigree.commits.length > 0
}

/**
 * Fills the root of an uploaded document from the facts ReARM stored with it (SCORE-30 ADR-4,
 * ADR-6, ADR-12), each only where the root carries none:
 * - `supplier.name` = `supplierName`, the supplier ReARM decided for the upload; a row without
 *   it (every row stored before the field) gets no supplier, and `group` is never read;
 * - `belongsTo` DELIVERABLE (any case): `hashes` = the deliverable digest the reference stands
 *   for (hashFromReference), when it parses;
 * - `belongsTo` SCE: `pedigree.commits` = [{ uid: reference }], the source commit, other pedigree
 *   members kept; a commit id addresses a commit object, not the root's bytes, so no `hashes`;
 * - any other `belongsTo` (RELEASE, AGENT_SESSION, none): neither, whatever `hash` holds.
 * A value the root already carries always stands; `licenses` is never touched. Returns a copy when
 * something was filled, else the input itself; the input is never changed.
 */
export function fillRootFromRecordMeta(bom: any, meta: RecordMetaFacts | null | undefined): any {
  const root = bom?.metadata?.component
  if (!root || typeof root !== 'object' || !meta) return bom
  const supplierName = typeof meta.supplierName === 'string' ? meta.supplierName.trim() : ''
  const belongsTo = normalizeArtifactBelongsTo(meta.belongsTo)
  const reference = typeof meta.hash === 'string' ? meta.hash.trim() : ''
  const hash = belongsTo === ArtifactBelongsTo.DELIVERABLE ? hashFromReference(reference) : undefined
  const fillSupplier = supplierName !== '' && !hasSupplierName(root)
  const fillHashes = hash !== undefined && !hasHashes(root)
  const fillCommit = belongsTo === ArtifactBelongsTo.SCE && reference !== '' && !hasPedigreeCommits(root)
  if (!fillSupplier && !fillHashes && !fillCommit) return bom
  const component = { ...root }
  if (fillSupplier) component.supplier = withSupplierName(root, supplierName)
  if (fillHashes) component.hashes = [hash]
  if (fillCommit) {
    const pedigree = root.pedigree && typeof root.pedigree === 'object' ? root.pedigree : {}
    component.pedigree = { ...pedigree, commits: [{ uid: reference }] }
  }
  return { ...bom, metadata: { ...bom.metadata, component } }
}

/**
 * Metadata property a merged BOM carries when uploaded roots that describe the release itself were
 * folded into the merged root (SCORE-57 ADR-5): how many. Written only above 0; internal, stripped
 * on egress like BOM_REFS_DEDUPLICATED_PROPERTY.
 */
export const RELEASE_ROOTS_FOLDED_PROPERTY = 'reliza:export:releaseRootsFolded'

/**
 * Property the merged root carries once per uploaded root folded into it (SCORE-57 ADR-5), with that
 * root's bom-ref as the value, in input order. Kept on egress (rearm-saas DOCUMENT_RECORD_PROPERTIES).
 */
export const FOLDED_ROOT_PROPERTY = 'reliza:export:foldedRoot'

export type ReleaseRootFoldResult = {
  bom: any,
  count: number
}

/**
 * SCORE-57 ADR-2 (c), ADR-11: the merge inputs whose ids rearm-saas listed, in input order: in
 * `releaseRootIds` the merging release's own RELEASE-attached BOM artifacts, in `attachedRootIds` its
 * own SCE- and outbound-deliverable-attached ones (SCORE-63). `inputs[i]` is the document
 * of `ids[i]` (findBomsForMerge keeps the order); inputs beyond `ids.length` (the placeholders) are
 * never returned. The ids are compared as strings exactly, each list repeat counted once; an id
 * listed that is not among `ids` is one warn line, naming the list by `label` (SCORE-63 ADR-1:
 * `'attached root'` for `attachedRootIds`). An absent or empty list returns none.
 */
export function listedReleaseInputs(ids: string[], inputs: any[], releaseRootIds: string[] | null | undefined, label: string = 'release root'): any[] {
  if (!Array.isArray(releaseRootIds) || releaseRootIds.length === 0) return []
  if (!Array.isArray(ids) || !Array.isArray(inputs)) return []
  const listed = new Set(releaseRootIds)
  const known = new Set(ids)
  for (const id of listed) {
    if (!known.has(id)) logger.warn({ releaseRootId: id }, `${label} listed but not an input`)
  }
  const out: any[] = []
  for (let i = 0; i < ids.length && i < inputs.length; i++) {
    if (listed.has(ids[i])) out.push(inputs[i])
  }
  return out
}

/**
 * SCORE-69 ADR-1 to ADR-4: what the merge reads of a row's meta, beside its document. `mod` and the
 * mode tell the row's kind; `serialNumber` is the row's recorded serial (the CLI's, stored once,
 * never the served copy's); the two records are the row's own merge's (ADR-3).
 */
export type MergeRowMeta = Pick<RebomOptions, 'mod' | 'rootComponentMergeMode' | 'serialNumber' | 'nestedProductSerials' | 'listedRootKeys' | 'removedComponents'>

/**
 * SCORE-69 ADR-1: a product row is a row rebom stored from its own merge (`mod` `rebom`, written
 * from the in-process origin, never from a request) under a mode other than FLATTEN_UNDER_NEW_ROOT
 * (absent read as PRESERVE). An upload row carries PRESERVE too, which is why `mod` is required.
 */
export function isProductRow(meta: MergeRowMeta | undefined): boolean {
  if (!meta || typeof meta !== 'object') return false
  return isRebomMergeOutput(meta) && meta.rootComponentMergeMode !== RootComponentMergeMode.FLATTEN_UNDER_NEW_ROOT
}

/** A root's purl and bom-ref, the non-empty strings among them, once each (SCORE-66 ADR-1). */
function rootKeysOf(root: any): string[] {
  const keys = new Set<string>()
  if (root && typeof root === 'object') {
    if (typeof root.purl === 'string' && root.purl !== '') keys.add(root.purl)
    const ref = bomRefOf(root)
    if (ref) keys.add(ref)
  }
  return Array.from(keys)
}

/** The non-empty strings of `value` when it is an array, else none. */
function stringsOf(value: any): string[] {
  return Array.isArray(value) ? value.filter((v: any) => typeof v === 'string' && v !== '') : []
}

/** The recorded serial of a row's meta when it is a non-empty string. */
function recordedSerialOf(meta: MergeRowMeta | undefined): string | undefined {
  const serial = meta?.serialNumber
  return typeof serial === 'string' && serial !== '' ? serial : undefined
}

/**
 * SCORE-69 ADR-3: the two records a merge row stores, from the merge's original inputs (before the
 * re-key; a placeholder has no id and records nothing) and the rows' meta. `listedRootKeys`: the root purl and bom-ref of
 * every input whose id is in `releaseRootIds` or `attachedRootIds`. `nestedProductSerials`: the
 * recorded serial (`rowMeta[i].serialNumber`, never the document's) of every unlisted input that is a
 * product row (isProductRow); a placeholder (no row) or an input without a recorded serial records
 * nothing. Each sorted and de-duplicated. Pure.
 */
export function mergeRootKeyRecords(ids: string[], inputs: any[],
  options: Pick<RebomOptions, 'releaseRootIds' | 'attachedRootIds'>,
  rowMeta: ReadonlyArray<MergeRowMeta | undefined> = []): { nestedProductSerials: string[], listedRootKeys: string[] } {
  const idList = Array.isArray(ids) ? ids : []
  const inputList = Array.isArray(inputs) ? inputs : []
  const metaList = Array.isArray(rowMeta) ? rowMeta : []
  const listedIds = new Set([...stringsOf(options?.releaseRootIds), ...stringsOf(options?.attachedRootIds)])
  const serials = new Set<string>()
  const listedKeys = new Set<string>()
  for (let i = 0; i < idList.length; i++) {
    if (listedIds.has(idList[i])) {
      rootKeysOf(inputList[i]?.metadata?.component).forEach(k => listedKeys.add(k))
      continue
    }
    if (!isProductRow(metaList[i])) continue
    const serial = recordedSerialOf(metaList[i])
    if (serial) serials.add(serial)
  }
  return { nestedProductSerials: Array.from(serials).sort(), listedRootKeys: Array.from(listedKeys).sort() }
}

/**
 * Metadata property a merged BOM carries when nodes of unlisted inputs were re-keyed before the
 * merge (SCORE-66 ADR-6): how many nodes, components and services, each counted once. Written only
 * above 0; internal, stripped on egress like BOM_REFS_DEDUPLICATED_PROPERTY.
 */
export const NODES_REKEYED_PROPERTY = 'reliza:export:nodesRekeyed'

export type RekeyResult = {
  inputs: any[],
  count: number
}

const REARM_INPUT_QUALIFIER = 'rearm_input'
const NODE_REKEYED_LINE = 'node re-keyed: an unlisted input carries a reserved key'
const NESTED_PRODUCT_KEYS_LINE = 'nested product keys reserved'
const NESTED_PRODUCT_EXEMPT_LINE = 'nested product exemption: the input merged this product row'
const NESTED_PRODUCT_DENIED_LINE = 'nested product exemption denied'

type RekeyReason = 'release key' | 'nested product key' | 'root collision'
const REASON_PRECEDENCE: RekeyReason[] = ['release key', 'nested product key', 'root collision']

/**
 * SCORE-66 ADR-4: `purl` with the qualifier `rearm_input=<encodeURIComponent(base)>`. Textual, no
 * parse: the subpath (from the first `#`) is kept as it is, the qualifier goes at the end of the
 * head (`&` after an existing `?`, else `?`), and a `rearm_input` qualifier already in the head is
 * replaced, never doubled. Every other byte of the purl is left as it was.
 */
function withRearmInputQualifier(purl: string, base: string): string {
  const qualifier = `${REARM_INPUT_QUALIFIER}=${encodeURIComponent(base)}`
  const hashAt = purl.indexOf('#')
  const head = hashAt < 0 ? purl : purl.slice(0, hashAt)
  const subpath = hashAt < 0 ? '' : purl.slice(hashAt)
  const queryAt = head.indexOf('?')
  if (queryAt < 0) return `${head}?${qualifier}${subpath}`
  if (queryAt === head.length - 1) return `${head}${qualifier}${subpath}`
  const pairs = head.slice(queryAt + 1).split('&')
  const isRearmInput = (pair: string) => pair.split('=')[0].toLowerCase() === REARM_INPUT_QUALIFIER
  if (!pairs.some(isRearmInput)) return `${head}&${qualifier}${subpath}`
  const kept: string[] = []
  let placed = false
  for (const pair of pairs) {
    if (!isRearmInput(pair)) kept.push(pair)
    else if (!placed) {
      kept.push(qualifier)
      placed = true
    }
  }
  return `${head.slice(0, queryAt)}?${kept.join('&')}${subpath}`
}

/** `list` with every renamed ref read as its new name; the same list when it names none. */
function renameList(list: any, renamed: Map<string, string>): any {
  if (!Array.isArray(list) || !list.some((r: any) => typeof r === 'string' && renamed.has(r))) return list
  return list.map((r: any) => (typeof r === 'string' && renamed.has(r) ? renamed.get(r) : r))
}

/**
 * SCORE-66 ADR-4: every reference inside one input to a re-keyed bom-ref, re-pointed to its new
 * name: `dependencies[].ref`, `dependsOn[]` and `provides[]`, `compositions[].assemblies` and
 * `.dependencies`, `vulnerabilities[].affects[].ref`, `annotations[].subjects`. Shallow copies on the
 * changed path only.
 */
function renameReferences(bom: any, renamed: Map<string, string>): any {
  const out: any = { ...bom }
  if (Array.isArray(bom.dependencies)) {
    out.dependencies = mapIfChanged(bom.dependencies, (dep: any) => {
      if (!dep || typeof dep !== 'object') return dep
      let next = dep
      if (typeof dep.ref === 'string' && renamed.has(dep.ref)) next = { ...dep, ref: renamed.get(dep.ref) }
      for (const key of ['dependsOn', 'provides']) {
        const list = renameList(dep[key], renamed)
        if (list === dep[key]) continue
        next = next === dep ? { ...dep } : next
        next[key] = list
      }
      return next
    })
  }
  if (Array.isArray(bom.compositions)) {
    out.compositions = mapIfChanged(bom.compositions, (c: any) => {
      if (!c || typeof c !== 'object') return c
      const assemblies = renameList(c.assemblies, renamed)
      const dependencies = renameList(c.dependencies, renamed)
      if (assemblies === c.assemblies && dependencies === c.dependencies) return c
      return { ...c, ...(assemblies !== c.assemblies ? { assemblies } : {}), ...(dependencies !== c.dependencies ? { dependencies } : {}) }
    })
  }
  if (Array.isArray(bom.vulnerabilities)) {
    out.vulnerabilities = mapIfChanged(bom.vulnerabilities, (v: any) => {
      if (!Array.isArray(v?.affects)) return v
      const affects = mapIfChanged(v.affects, (a: any) => (typeof a?.ref === 'string' && renamed.has(a.ref) ? { ...a, ref: renamed.get(a.ref) } : a))
      return affects === v.affects ? v : { ...v, affects }
    })
  }
  if (Array.isArray(bom.annotations)) {
    out.annotations = mapIfChanged(bom.annotations, (a: any) => {
      if (!a || typeof a !== 'object') return a
      const subjects = renameList(a.subjects, renamed)
      return subjects === a.subjects ? a : { ...a, subjects }
    })
  }
  return out
}

/**
 * SCORE-66 ADR-1 to ADR-5: in a product merge (`rootComponentMergeMode` PRESERVE_UNDER_NEW_ROOT, or
 * absent, as the CLI reads it), writes apart, before the CLI merge, every node of an input
 * rearm-saas did not list whose key would make it fold into a release's node:
 * - the release keys `K`: the merged root's key (`establishPurl(undefined, options)`, the `--purl`
 *   mergeBomObjects sends) and the root purl and bom-ref of every listed input (`ids[i]` in
 *   `releaseRootIds` or in `attachedRootIds`, SCORE-63 ADR-9: the release's own SCE- and
 *   deliverable-attached uploads are a release's nodes too, each list read on its own); they apply
 *   to every component node at any depth and every service at any depth;
 * - the root collision `C_i`: the root purl and bom-ref of every other unlisted input, the
 *   placeholders included; it applies to the input's root only.
 * A reserved bom-ref becomes `<base>#<ref>` and every reference to it inside that input is re-pointed;
 * a reserved purl gains the qualifier `rearm_input=<base>` (withRearmInputQualifier); a field not
 * reserved is kept. `base` is the input's serialNumber, else its root bom-ref, else `input-<i>`.
 * SCORE-69 ADR-4, ADR-5: with `rowMeta` (aligned with `ids`), every unlisted input `p` that is a
 * product row (isProductRow) reserves `M_p`: its root's keys, its row's `listedRootKeys` and their
 * images under `p`'s base (`<base_p>#<k>`, the purl qualified with `base_p`), against every
 * component node and service at any depth of every other unlisted input `j`, placeholders included,
 * unless `j` is a product row whose `nestedProductSerials` names `p`'s recorded serial and no other
 * unlisted root carries a key of `p`'s root. Reasons in precedence: release key, nested product key,
 * root collision.
 * A listed input is never touched, nor is any input of a FLATTEN_UNDER_NEW_ROOT merge. One info line
 * per re-keyed node and one with the count. Returns the same array (and count 0) when nothing is
 * re-keyed; otherwise a new array of the same length and order whose changed entries are shallow
 * copies, the inputs untouched.
 */
export function rekeyUnlistedInputs(ids: string[], inputs: any[],
  options: Pick<RebomOptions, 'name' | 'version' | 'group' | 'purl' | 'belongsTo' | 'hash' | 'tldOnly' | 'structure' | 'rootComponentMergeMode' | 'releaseRootIds' | 'attachedRootIds'>,
  rowMeta: ReadonlyArray<MergeRowMeta | undefined> = []): RekeyResult {
  const none = { inputs, count: 0 }
  if (!Array.isArray(inputs) || inputs.length === 0) return none
  // ADR-2: compared as sent; anything but FLATTEN is a product merge, an absent mode included.
  if (options?.rootComponentMergeMode === RootComponentMergeMode.FLATTEN_UNDER_NEW_ROOT) return none

  // SCORE-63 ADR-9: listed by either list, each read on its own (a product with an SCE upload and
  // no RELEASE upload sends attachedRootIds alone).
  const listedIds = new Set([
    ...(Array.isArray(options.releaseRootIds) ? options.releaseRootIds : []),
    ...(Array.isArray(options.attachedRootIds) ? options.attachedRootIds : [])
  ])
  const idList = Array.isArray(ids) ? ids : []
  const isListed = (i: number) => i < idList.length && listedIds.has(idList[i])
  const keysOf = rootKeysOf
  const metaList: ReadonlyArray<MergeRowMeta | undefined> = Array.isArray(rowMeta) ? rowMeta : []
  // ADR-1: a row of `ids` (never a placeholder), unlisted, whose meta says product row.
  const isProductInput = (i: number) => i < idList.length && !isListed(i) && isProductRow(metaList[i])
  const baseOf = (input: any, i: number): string => {
    const serial = typeof input?.serialNumber === 'string' && input.serialNumber !== '' ? input.serialNumber : undefined
    return serial ?? bomRefOf(input?.metadata?.component) ?? `input-${i}`
  }

  const releaseKeys = new Set<string>()
  const mergedRootKey = establishPurl(undefined, options as RebomOptions)
  if (mergedRootKey) releaseKeys.add(mergedRootKey)
  inputs.forEach((input: any, i: number) => {
    if (isListed(i)) keysOf(input?.metadata?.component).forEach(k => releaseKeys.add(k))
  })
  // How many unlisted roots carry each key: a key is in C_i when another unlisted root carries it.
  const rootKeyCount = new Map<string, number>()
  const rootKeys: string[][] = inputs.map((input: any, i: number) => (isListed(i) ? [] : keysOf(input?.metadata?.component)))
  rootKeys.forEach(keys => keys.forEach(k => rootKeyCount.set(k, (rootKeyCount.get(k) || 0) + 1)))

  // ADR-4: the nested product keys, M_p per product row p, from the original inputs before any
  // input is walked: key -> the product rows that reserve it.
  const productRows: number[] = []
  const reservedBy = new Map<string, number[]>()
  inputs.forEach((input: any, p: number) => {
    if (!isProductInput(p) || !input || typeof input !== 'object') return
    productRows.push(p)
    const baseP = baseOf(input, p)
    const ownKeys = new Set([...keysOf(input.metadata?.component), ...stringsOf(metaList[p]?.listedRootKeys)])
    const reserved = new Set<string>(ownKeys)
    ownKeys.forEach(k => {
      reserved.add(`${baseP}#${k}`)
      reserved.add(withRearmInputQualifier(k, baseP))
    })
    reserved.forEach(k => {
      const rows = reservedBy.get(k)
      if (rows) rows.push(p)
      else reservedBy.set(k, [p])
    })
    logger.info({ input: baseP, keys: reserved.size }, NESTED_PRODUCT_KEYS_LINE)
  })
  // ADR-5: j is exempt from M_p when j is a product row whose record names p's recorded serial and
  // p's root is the only unlisted root under each of its keys. Per (p, j), decided once.
  const exemptions = new Map<string, boolean>()
  const isExempt = (p: number, j: number): boolean => {
    const pair = `${p}:${j}`
    const known = exemptions.get(pair)
    if (known !== undefined) return known
    let exempt = false
    const serialP = recordedSerialOf(metaList[p])
    if (isProductInput(j) && serialP !== undefined && stringsOf(metaList[j]?.nestedProductSerials).includes(serialP)) {
      const shared = keysOf(inputs[p]?.metadata?.component).find(k => rootKeyCount.get(k) !== 1)
      const bases = { input: baseOf(inputs[j], j), product: baseOf(inputs[p], p), recordedSerial: serialP }
      if (shared === undefined) {
        exempt = true
        logger.debug(bases, NESTED_PRODUCT_EXEMPT_LINE)
      } else {
        logger.debug({ ...bases, key: shared }, NESTED_PRODUCT_DENIED_LINE)
      }
    }
    exemptions.set(pair, exempt)
    return exempt
  }
  // Every pair decided up front, so each debug line is written once whatever the walk meets.
  inputs.forEach((_: any, j: number) => {
    if (!isListed(j)) productRows.forEach(p => { if (p !== j) isExempt(p, j) })
  })

  let count = 0
  const out = inputs.map((input: any, i: number) => {
    if (isListed(i) || !input || typeof input !== 'object') return input
    const own = new Set(rootKeys[i])
    const collides = (key: string) => (rootKeyCount.get(key) || 0) - (own.has(key) ? 1 : 0) > 0
    const reservedForMe = (key: string) => (reservedBy.get(key) || []).some(p => p !== i && !isExempt(p, i))
    const reasonOf = (value: string | undefined, isRoot: boolean): RekeyReason | undefined => {
      if (value === undefined || value === '') return undefined
      if (releaseKeys.has(value)) return 'release key'
      if (reservedForMe(value)) return 'nested product key'
      if (isRoot && collides(value)) return 'root collision'
      return undefined
    }
    const base = baseOf(input, i)
    const renamed = new Map<string, string>()

    const rekeyNode = (node: any, kind: 'component' | 'service', isRoot: boolean): any => {
      if (!node || typeof node !== 'object' || Array.isArray(node)) return node
      const ref = bomRefOf(node)
      const purl = kind === 'component' && typeof node.purl === 'string' && node.purl !== '' ? node.purl : undefined
      const refReason = reasonOf(ref, isRoot)
      const purlReason = reasonOf(purl, isRoot)
      let next = node
      if (refReason || purlReason) {
        next = { ...node }
        if (refReason) {
          const q = `${base}#${ref}`
          next['bom-ref'] = q
          renamed.set(ref as string, q)
        }
        if (purlReason) next.purl = withRearmInputQualifier(purl as string, base)
        count++
        logger.info({
          input: base,
          kind,
          reason: REASON_PRECEDENCE.find(r => r === refReason || r === purlReason),
          from: { bomRef: ref, purl },
          to: { bomRef: next['bom-ref'], purl: kind === 'component' ? next.purl : undefined }
        }, NODE_REKEYED_LINE)
      }
      const childKey = kind === 'component' ? 'components' : 'services'
      const children = mapIfChanged(node[childKey], (child: any) => rekeyNode(child, kind, false))
      if (children !== node[childKey]) {
        next = next === node ? { ...node } : next
        next[childKey] = children
      }
      return next
    }

    const root = input.metadata?.component
    const rootOut = rekeyNode(root, 'component', true)
    const components = mapIfChanged(input.components, (c: any) => rekeyNode(c, 'component', false))
    const services = mapIfChanged(input.services, (s: any) => rekeyNode(s, 'service', false))
    if (rootOut === root && components === input.components && services === input.services) return input

    const next: any = renamed.size ? renameReferences(input, renamed) : { ...input }
    if (rootOut !== root) next.metadata = { ...input.metadata, component: rootOut }
    if (components !== input.components) next.components = components
    if (services !== input.services) next.services = services
    return next
  })
  if (count === 0) return none
  logger.info(`node re-key: ${count} nodes of unlisted merge inputs re-keyed before the merge`)
  return { inputs: out, count }
}

/**
 * SCORE-66 ADR-6: writes NODES_REKEYED_PROPERTY with `count` on the merged document's
 * `metadata.properties`, replacing a value already there. With 0 (or no document) the document
 * itself is returned; otherwise a copy.
 */
export function recordRekeyedNodes(bom: any, count: number): any {
  if (!bom || typeof bom !== 'object' || !(count > 0)) return bom
  const metadata = { ...(bom.metadata || {}) }
  const properties = Array.isArray(metadata.properties)
    ? metadata.properties.filter((p: any) => p?.name !== NODES_REKEYED_PROPERTY)
    : []
  properties.push({ name: NODES_REKEYED_PROPERTY, value: String(count) })
  metadata.properties = properties
  return { ...bom, metadata }
}

/**
 * Why a listed input's root is not folded (ADR-2 (a), (b)), or undefined when it is a candidate.
 * `silent`: the identifier case (a purl without a belongsto qualifier), left to dedupeBomRefs.
 */
function releaseRootSkip(root: any, options: Pick<RebomOptions, 'name' | 'version' | 'group'>): { reason: string, silent?: boolean, detail?: any } | undefined {
  if (!root || typeof root !== 'object' || Array.isArray(root)) return { reason: 'the input has no metadata.component' }
  if (typeof root.purl !== 'string' || root.purl === '') return { reason: 'the input root has no purl' }
  let parsed: PackageURL
  try {
    parsed = PackageURL.fromString(root.purl)
  } catch (e) {
    return { reason: 'the input root purl does not parse', detail: { purl: root.purl } }
  }
  const qualifiers: Record<string, unknown> = parsed.qualifiers ? { ...parsed.qualifiers } : {}
  const key = Object.keys(qualifiers).find((k) => k.toLowerCase() === 'belongsto')
  if (key === undefined) return { reason: 'identifier', silent: true }
  const kind = normalizeArtifactBelongsTo(qualifiers[key])
  if (kind !== ArtifactBelongsTo.RELEASE) return { reason: 'the input root is attached to another kind', detail: { purl: root.purl, belongsTo: qualifiers[key] } }
  if (root.name !== options.name || root.version !== options.version || root.group !== options.group) {
    return {
      reason: 'release root listed but its identity fields differ',
      detail: {
        purl: root.purl,
        name: [root.name, options.name],
        version: [root.version, options.version],
        group: [root.group, options.group]
      }
    }
  }
  return undefined
}

/** `list` with every folded ref read as `into`, repeats removed; the same list when it names none. */
function repointList(list: any, folded: Set<string>, into: string): any {
  if (!Array.isArray(list) || !list.some((r: any) => typeof r === 'string' && folded.has(r))) return list
  return uniqueInOrder(list.map((r: any) => (typeof r === 'string' && folded.has(r) ? into : r)))
}

/**
 * ADR-4: `dependencies[]` after the fold. The folded refs' entries are folded into the root's entry
 * (`dependsOn` and `provides` unioned root-first; the entry is created where the first folded one
 * stood when the root has none), every other entry reads the root's ref for a folded one, and the
 * root's entry names neither a folded ref nor itself. The same list when nothing changes.
 */
function repointDependencies(deps: any, folded: Set<string>, rootRef: string): any {
  if (!Array.isArray(deps)) return deps
  const isFolded = (dep: any) => typeof dep?.ref === 'string' && folded.has(dep.ref)
  const foldedEntries = deps.filter(isFolded)
  let changed = foldedEntries.length > 0
  const out: any[] = []
  let rootIndex = -1
  let firstFoldedAt = -1
  for (const dep of deps) {
    if (isFolded(dep)) {
      if (firstFoldedAt < 0) firstFoldedAt = out.length
      continue
    }
    let next = dep
    for (const key of ['dependsOn', 'provides']) {
      const list = repointList(dep?.[key], folded, rootRef)
      if (list === dep?.[key]) continue
      next = next === dep ? { ...dep } : next
      next[key] = list
    }
    if (next !== dep) changed = true
    if (rootIndex < 0 && dep?.ref === rootRef) rootIndex = out.length
    out.push(next)
  }
  if (!changed) return deps
  if (rootIndex < 0 && foldedEntries.length === 0) return out
  let rootEntry: any = rootIndex >= 0 ? { ...out[rootIndex] } : { ref: rootRef }
  for (const key of ['dependsOn', 'provides']) {
    const lists = [rootEntry[key], ...foldedEntries.map((e: any) => e?.[key])].filter(Array.isArray)
    if (lists.length === 0) continue
    rootEntry[key] = uniqueInOrder(lists.flat().map((r: any) => (typeof r === 'string' && folded.has(r) ? rootRef : r)))
      .filter((r: any) => r !== rootRef)
  }
  if (rootIndex >= 0) out[rootIndex] = rootEntry
  else out.splice(firstFoldedAt, 0, rootEntry)
  return out
}

/**
 * SCORE-57: folds the uploaded roots that describe the merging release itself into the merged root
 * (`metadata.component`). Runs after dedupeBomRefs (bom-refs are unique, an equal-purl copy of the
 * root already settled) and before fillReleaseNode (the declared facts fill only what the upload
 * left out, SCORE-30 ADR-6). `candidates` are the inputs listedReleaseInputs returned: an input
 * rearm-saas did not list is never a candidate (ADR-2 (c)). Each candidate's root must carry a
 * belongsto=RELEASE qualifier and the options' name, version and group exactly (ADR-2 (a), (b));
 * the node folded is the top-level component with that root's bom-ref. Survivor-wins with the
 * merged root as survivor (mergeDuplicateInto, ADR-3), references re-pointed (ADR-4),
 * FOLDED_ROOT_PROPERTY on the root per fold and RELEASE_ROOTS_FOLDED_PROPERTY on the document
 * (ADR-5). Where the node's children go depends on the structure (SCORE-62 ADR-8): under
 * HIERARCHICAL they are the upload's top-level components the merge nested under its root, so each
 * folded node is replaced at the top level, in its place, by its children; under FLAT (or no
 * structure) they are an assembly the upload declared under its root and are hoisted after the
 * merged root's own. With nothing to fold the input itself is returned; otherwise a copy, the
 * input and the candidates untouched.
 */
export function foldReleaseRoots(bom: any, candidates: any[], options: Pick<RebomOptions, 'name' | 'version' | 'group'> & { structure?: string }): ReleaseRootFoldResult {
  const none = { bom, count: 0 }
  const root = bom?.metadata?.component
  if (!root || typeof root !== 'object' || !Array.isArray(candidates) || candidates.length === 0) return none
  const rootRef = bomRefOf(root)
  const components: any[] = Array.isArray(bom.components) ? bom.components : []
  if (!rootRef) {
    logger.info('release root fold: the merged root has no bom-ref, nothing folded')
    return none
  }

  const folded = new Set<string>()
  const nodes: any[] = []
  for (const candidate of candidates) {
    const candidateRoot = candidate?.metadata?.component
    const skip = releaseRootSkip(candidateRoot, options)
    if (skip) {
      if (!skip.silent) logger.info({ ...(skip.detail || {}) }, `release root fold: listed input skipped: ${skip.reason}`)
      continue
    }
    const ref = bomRefOf(candidateRoot)
    if (!ref) {
      logger.info({ purl: candidateRoot.purl }, 'release root fold: listed input skipped: the input root has no bom-ref')
      continue
    }
    if (ref === rootRef) {
      logger.info({ bomRef: ref }, 'release root fold: listed input skipped: its root is the merged root (settled by the bom-ref de-dup)')
      continue
    }
    if (folded.has(ref)) {
      logger.info({ bomRef: ref }, 'release root fold: listed input skipped: its bom-ref was folded already')
      continue
    }
    const node = components.find((c: any) => bomRefOf(c) === ref)
    if (!node) {
      logger.info({ bomRef: ref }, 'release root fold: listed input skipped: no top-level component carries its bom-ref')
      continue
    }
    folded.add(ref)
    nodes.push(node)
  }
  if (nodes.length === 0) return none

  const hierarchical = normalizeBomStructure(options?.structure ?? '') === BomStructure.HIERARCHICAL
  const survivor: any = { ...root }
  for (const node of nodes) {
    mergeDuplicateInto(survivor, node, bom.specVersion)
    if (!hierarchical && Array.isArray(node.components) && node.components.length) {
      survivor.components = [...(Array.isArray(survivor.components) ? survivor.components : []), ...node.components]
    }
    logger.info({ folded: bomRefOf(node), into: rootRef }, 'release root folded into the merged root')
  }
  const found = Array.isArray(survivor.properties) ? survivor.properties : []
  const records = nodes
    .map((node: any) => ({ name: FOLDED_ROOT_PROPERTY, value: bomRefOf(node) }))
    .filter((p: any) => !found.some((f: any) => f?.name === p.name && f?.value === p.value))
  survivor.properties = [...found, ...records]

  const out: any = {
    ...bom,
    components: hierarchical
      ? components.flatMap((c: any) => (folded.has(bomRefOf(c) as string) ? (Array.isArray(c.components) ? c.components : []) : [c]))
      : components.filter((c: any) => !folded.has(bomRefOf(c) as string))
  }
  if ('dependencies' in bom) out.dependencies = repointDependencies(bom.dependencies, folded, rootRef)
  if ('compositions' in bom) {
    out.compositions = mapIfChanged(bom.compositions, (c: any) => {
      if (!c || typeof c !== 'object') return c
      const assemblies = repointList(c.assemblies, folded, rootRef)
      const dependencies = repointList(c.dependencies, folded, rootRef)
      if (assemblies === c.assemblies && dependencies === c.dependencies) return c
      const next = { ...c }
      if (assemblies !== c.assemblies) next.assemblies = assemblies
      if (dependencies !== c.dependencies) next.dependencies = dependencies
      return next
    })
  }
  if ('vulnerabilities' in bom) {
    out.vulnerabilities = mapIfChanged(bom.vulnerabilities, (v: any) => {
      if (!Array.isArray(v?.affects) || !v.affects.some((a: any) => typeof a?.ref === 'string' && folded.has(a.ref))) return v
      const renamed = v.affects.map((a: any) => (typeof a?.ref === 'string' && folded.has(a.ref) ? { ...a, ref: rootRef } : a))
      const affects = foldByRef(renamed, ['versions'], (a, b) => unionByKey(a, b, affectedVersionKey))
      return { ...v, affects }
    })
  }
  if ('annotations' in bom) {
    out.annotations = mapIfChanged(bom.annotations, (a: any) => {
      if (!a || typeof a !== 'object') return a
      const subjects = repointList(a.subjects, folded, rootRef)
      return subjects === a.subjects ? a : { ...a, subjects }
    })
  }

  const metadata = { ...(bom.metadata || {}), component: survivor }
  const properties = Array.isArray(metadata.properties)
    ? metadata.properties.filter((p: any) => p?.name !== RELEASE_ROOTS_FOLDED_PROPERTY)
    : []
  properties.push({ name: RELEASE_ROOTS_FOLDED_PROPERTY, value: String(nodes.length) })
  metadata.properties = properties
  out.metadata = metadata

  logger.info(`release root fold: ${nodes.length} uploaded roots that describe the release folded into the merged root`)
  return { bom: out, count: nodes.length }
}

export type ReleaseNodeFillResult = {
  bom: any,
  filled: { supplier: boolean, hashes: boolean, licenses: boolean }
}

/**
 * Fills the merged root, the node that describes the release itself, from what ReARM holds about
 * the release (SCORE-30 ADR-1, ADR-7; SCORE-40 ADR-3): `supplier.name` from `facts.supplierName`,
 * `hashes` from `facts.hashes` (those CycloneDX can carry, in order) and `licenses` from
 * `facts.licenseExpression` and `facts.licenseUrl` (declaredLicenses), each only when the root has
 * none (ADR-6): runs after dedupeBomRefs, so an uploaded copy of the root collapsed into it has
 * already given it its own. A license the root carries, NOASSERTION or NONE included, stands.
 * Writes no marker property. With no facts, or nothing to fill, the input comes back unchanged;
 * otherwise a copy, the input untouched.
 */
export function fillReleaseNode(bom: any, facts: ReleaseNodeFacts | null | undefined): ReleaseNodeFillResult {
  const none = { bom, filled: { supplier: false, hashes: false, licenses: false } }
  const root = bom?.metadata?.component
  if (!root || typeof root !== 'object' || !facts) return none
  const supplierName = typeof facts.supplierName === 'string' ? facts.supplierName.trim() : ''
  const hashes = cycloneDxHashes(facts.hashes)
  const licenses = declaredLicenses(facts.licenseExpression, facts.licenseUrl)
  const supplier = supplierName !== '' && !hasSupplierName(root)
  const fillHashes = hashes.length > 0 && !hasHashes(root)
  const fillLicenses = licenses !== undefined && !hasLicenses(root)
  if (!supplier && !fillHashes && !fillLicenses) return none
  const component = { ...root }
  if (supplier) component.supplier = withSupplierName(root, supplierName)
  if (fillHashes) component.hashes = hashes
  if (fillLicenses) component.licenses = licenses
  return {
    bom: { ...bom, metadata: { ...bom.metadata, component } },
    filled: { supplier, hashes: fillHashes, licenses: fillLicenses }
  }
}

export type AttachedRootFillResult = {
  bom: any,
  count: number
}

/**
 * Why a listed attached input's root is not filled (SCORE-63 ADR-2 (a), (b)), or, when it is a
 * candidate, its belongsto qualifier as written (undefined for none). A purl without a belongsto
 * qualifier is accepted: the deliverable identifier case (rearm-saas sent the deliverable's
 * identifier as the purl), where the list says what the row is.
 */
function attachedRootSkip(root: any, options: Pick<RebomOptions, 'name' | 'version' | 'group'>): { reason: string, detail?: any } | { belongsTo: unknown } {
  if (!root || typeof root !== 'object' || Array.isArray(root)) return { reason: 'the input has no metadata.component' }
  if (typeof root.purl !== 'string' || root.purl === '') return { reason: 'the input root has no purl' }
  let parsed: PackageURL
  try {
    parsed = PackageURL.fromString(root.purl)
  } catch (e) {
    return { reason: 'the input root purl does not parse', detail: { purl: root.purl } }
  }
  const qualifiers: Record<string, unknown> = parsed.qualifiers ? { ...parsed.qualifiers } : {}
  const key = Object.keys(qualifiers).find((k) => k.toLowerCase() === 'belongsto')
  if (key !== undefined) {
    const kind = normalizeArtifactBelongsTo(qualifiers[key])
    if (kind === ArtifactBelongsTo.RELEASE) {
      return { reason: 'attached root listed but its root is attached to the release; the fold owns it', detail: { purl: root.purl } }
    }
    if (kind !== ArtifactBelongsTo.SCE && kind !== ArtifactBelongsTo.DELIVERABLE) {
      return { reason: 'the input root is attached to another kind', detail: { purl: root.purl, belongsTo: qualifiers[key] } }
    }
  }
  if (root.name !== options.name || root.version !== options.version || root.group !== options.group) {
    return {
      reason: 'attached root listed but its identity fields differ',
      detail: {
        purl: root.purl,
        name: [root.name, options.name],
        version: [root.version, options.version],
        group: [root.group, options.group]
      }
    }
  }
  return { belongsTo: key === undefined ? undefined : qualifiers[key] }
}

/**
 * SCORE-63 ADR-1 to ADR-3: writes the release's declared licence (`facts.licenseExpression` and
 * `facts.licenseUrl`, declaredLicenses) on the roots of the merging release's own SCE- and
 * deliverable-attached uploads where the upload wrote none. `candidates` are the inputs
 * listedReleaseInputs returned for `attachedRootIds`: an input rearm-saas did not list is never a
 * candidate (ADR-2 (c)). Each candidate's root must carry a belongsto qualifier of SCE or
 * DELIVERABLE, or none (the identifier case), and the options' name, version and group exactly
 * (ADR-2 (a), (b)); the node filled is the top-level component with that root's bom-ref, never the
 * merged root. Absent-only: a node that carries a license, NOASSERTION or NONE included, stands
 * (SCORE-30 ADR-6, SCORE-40 ADR-3). Writes `licenses` only: no hash, supplier or property (ADR-3).
 * With nothing to fill the input itself is returned; otherwise a copy sharing every untouched
 * subtree, the input and the candidates untouched.
 */
export function fillAttachedRoots(bom: any, candidates: any[], facts: ReleaseNodeFacts | null | undefined, options: Pick<RebomOptions, 'name' | 'version' | 'group'>): AttachedRootFillResult {
  const none = { bom, count: 0 }
  if (!bom || typeof bom !== 'object' || !Array.isArray(candidates) || candidates.length === 0 || !facts) return none
  if (declaredLicenses(facts.licenseExpression, facts.licenseUrl) === undefined) return none
  if (!Array.isArray(bom.components) || bom.components.length === 0) return none
  const components: any[] = bom.components
  const rootRef = bomRefOf(bom.metadata?.component)

  const seen = new Set<string>()
  const fill = new Map<number, unknown>()
  for (const candidate of candidates) {
    const candidateRoot = candidate?.metadata?.component
    const checked = attachedRootSkip(candidateRoot, options)
    if ('reason' in checked) {
      logger.info({ ...(checked.detail || {}) }, `attached root fill: listed input skipped: ${checked.reason}`)
      continue
    }
    const ref = bomRefOf(candidateRoot)
    if (!ref) {
      logger.info({ purl: candidateRoot.purl }, 'attached root fill: listed input skipped: the input root has no bom-ref')
      continue
    }
    if (ref === rootRef) {
      logger.info({ bomRef: ref }, 'attached root fill: listed input skipped: its root is the merged root')
      continue
    }
    if (seen.has(ref)) {
      logger.info({ bomRef: ref }, 'attached root fill: listed input skipped: its bom-ref was looked at already')
      continue
    }
    seen.add(ref)
    const index = components.findIndex((c: any) => bomRefOf(c) === ref)
    if (index < 0) {
      logger.info({ bomRef: ref }, 'attached root fill: listed input skipped: no top-level component carries its bom-ref')
      continue
    }
    if (hasLicenses(components[index])) {
      logger.info({ bomRef: ref }, 'attached root keeps its own licence')
      continue
    }
    fill.set(index, checked.belongsTo)
  }
  if (fill.size === 0) return none

  const out = components.map((c: any, i: number) => {
    if (!fill.has(i)) return c
    logger.info({ bomRef: bomRefOf(c), belongsTo: fill.get(i) }, 'declared licence filled on an attached root')
    // A fresh array per node: declaredLicenses returns a new one on every call.
    return { ...c, licenses: declaredLicenses(facts.licenseExpression, facts.licenseUrl) }
  })
  logger.info(`attached root fill: the declared licence filled on ${fill.size} attached roots`)
  return { bom: { ...bom, components: out }, count: fill.size }
}

export type ReleaseNodeMarkResult = {
  bom: any,
  marked: boolean
}

/**
 * Stamps the merged root as the node rebom built for a release: `reliza:export:releaseNode` =
 * `true`, last in the root's `properties`, any earlier entry of that name replaced (SCORE-58 ADR-5,
 * built as SCORE-60 ADR-1). rearm-saas marks a node it holds no row for as the organization's own
 * from this stamp. Only the root: `components[]` and every nested node are left as they are. Without
 * a `metadata.component` the input comes back unchanged; otherwise a copy in the fillReleaseNode
 * shape, the input and its root untouched.
 */
export function markReleaseNode(bom: any): ReleaseNodeMarkResult {
  const root = bom?.metadata?.component
  if (!root || typeof root !== 'object' || Array.isArray(root)) return { bom, marked: false }
  const kept = Array.isArray(root.properties)
    ? root.properties.filter((p: any) => !isReleaseNodeStamp(p))
    : []
  const component = { ...root, properties: [...kept, { name: RELEASE_NODE_PROPERTY, value: 'true' }] }
  return { bom: { ...bom, metadata: { ...bom.metadata, component } }, marked: true }
}

export type UnfoldedRootLinkResult = {
  bom: any,
  count: number
}

/**
 * SCORE-64 ADR-2: makes every input root that survived the merge as a top-level node a direct
 * dependency of the merged root. merge-boms under FLATTEN_UNDER_NEW_ROOT drops the input roots'
 * own dependency entries and names no root, so structure.no-orphans named each one. `inputs` is the
 * aligned list merge-boms was handed, in order; no list of ids is read (every input is the merging
 * release's own). An input root is skipped when it has no bom-ref, carries the merged root's
 * bom-ref, was looked at already, no top-level component carries its bom-ref (exact match), or a
 * `dependencies[]` entry whose own `ref` resolves to a component or service already names it as
 * `ref` or in `dependsOn` (an entry with an unresolvable ref is one dropDanglingRefs removes next, so
 * it names nothing). The others are appended, in input order, to the `dependsOn` of the merged
 * root's entry (the first entry with its ref; created at index 0 when there is none); the store
 * sorts every `dependsOn` list, so a stored row reads them sorted. With nothing to link the input
 * itself is returned; otherwise a copy sharing every untouched entry and subtree, the input and the
 * inputs untouched. No property is written: the edge is the record. Skips log at debug (one line
 * per input at most), so a product merge of many rows logs no line per row at info (ADR-2).
 */
export function linkUnfoldedRoots(bom: any, inputs: any[]): UnfoldedRootLinkResult {
  const none = { bom, count: 0 }
  if (!bom || typeof bom !== 'object' || !Array.isArray(inputs) || inputs.length === 0) return none
  const rootRef = bomRefOf(bom.metadata?.component)
  if (!rootRef) return none
  if (!Array.isArray(bom.components) || bom.components.length === 0) return none
  const dependencies: any[] = Array.isArray(bom.dependencies) ? bom.dependencies : []

  const topLevel = new Set<string>()
  for (const c of bom.components) {
    const ref = bomRefOf(c)
    if (ref) topLevel.add(ref)
  }
  const named = namedByResolvableEntries(bom)

  const seen = new Set<string>()
  const linked: string[] = []
  for (const input of inputs) {
    const ref = bomRefOf(input?.metadata?.component)
    if (!ref) {
      logger.debug('unfolded root link: input skipped: its root has no bom-ref')
      continue
    }
    if (ref === rootRef) {
      logger.debug({ bomRef: ref }, 'unfolded root link: input skipped: its root is the merged root')
      continue
    }
    if (seen.has(ref)) {
      logger.debug({ bomRef: ref }, 'unfolded root link: input skipped: its bom-ref was looked at already')
      continue
    }
    seen.add(ref)
    if (!topLevel.has(ref)) {
      logger.debug({ bomRef: ref }, 'unfolded root link: input skipped: no top-level component carries its bom-ref')
      continue
    }
    if (named.has(ref)) {
      logger.debug({ bomRef: ref }, 'unfolded root link: input skipped: a dependency entry names it already')
      continue
    }
    linked.push(ref)
  }
  if (linked.length === 0) return none

  for (const bomRef of linked) logger.info({ bomRef }, 'unfolded input root linked under the merged root')
  logger.info(`unfolded root link: ${linked.length} input roots linked under the merged root`)

  return { bom: { ...bom, dependencies: appendUnderRoot(dependencies, rootRef, linked) }, count: linked.length }
}

export type UnknownCompositionsResult = {
  bom: any,
  count: number
}

/** The bom-refs of the components, at any depth, that carry the SBOM_MISSING_PROPERTY marker. */
function placeholderRefsOf(bom: any): Set<string> {
  const refs = new Set<string>()
  const visit = (component: any) => {
    if (!component || typeof component !== 'object') return
    const ref = bomRefOf(component)
    const marked = Array.isArray(component.properties)
      && component.properties.some((p: any) => p?.name === SBOM_MISSING_PROPERTY)
    if (ref && marked) refs.add(ref)
    if (Array.isArray(component.components)) component.components.forEach(visit)
  }
  if (Array.isArray(bom?.components)) bom.components.forEach(visit)
  return refs
}

/**
 * States that the dependencies of the placeholder components are unknown (SCORE-15 ADR-4), as
 * the last pass of a merge: the placeholders are the components, at any depth, that carry the
 * SBOM_MISSING_PROPERTY marker, so the ones a product merge took from a nested product's merge
 * count too. Appends one `compositions` entry `{ aggregate: unknown, dependencies: [their
 * bom-refs, sorted] }` after any entry already there, and sets COMPONENTS_WITHOUT_SBOM_PROPERTY
 * to their number, replacing a value already present. With no placeholder the input is returned
 * as is. A placeholder of `requested` that the merged document does not hold (merge-boms kept
 * another component with the same purl, ADR-6) is described elsewhere in the merge: nothing is
 * added for it, and it is logged.
 */
export function declareUnknownCompositions(bom: any, requested: MissingSbomComponent[] | null | undefined): UnknownCompositionsResult {
  if (!bom || typeof bom !== 'object') return { bom, count: 0 }
  const refs = placeholderRefsOf(bom)
  if (Array.isArray(requested)) {
    for (const missing of requested) {
      const ref = placeholderBomRef(missing.releaseUuid)
      if (!refs.has(ref)) {
        logger.info(`Component release without SBOM ${ref} is described elsewhere in the merge: another component with its purl was kept`)
      }
    }
  }
  if (!refs.size) return { bom, count: 0 }

  const dependencies = [...refs].sort()
  const compositions = [
    ...(Array.isArray(bom.compositions) ? bom.compositions : []),
    { aggregate: COMPOSITION_AGGREGATE_UNKNOWN, dependencies }
  ]
  const metadata = { ...(bom.metadata || {}) }
  const properties = Array.isArray(metadata.properties)
    ? metadata.properties.filter((p: any) => p?.name !== COMPONENTS_WITHOUT_SBOM_PROPERTY)
    : []
  properties.push({ name: COMPONENTS_WITHOUT_SBOM_PROPERTY, value: String(dependencies.length) })
  metadata.properties = properties
  return { bom: { ...bom, metadata, compositions }, count: dependencies.length }
}

/** A DEPENDENCIES_INFERRED_PROPERTY value that counts: a positive decimal integer (FDAW-160 3.1 item 3). */
const DEPENDENCIES_INFERRED_VALUE = /^[1-9][0-9]{0,8}$/

/**
 * FDAW-160 3.1 item 3, the last pass of a merge, after declareUnknownCompositions: states that the
 * dependencies of every node whose dependency list ReARM inferred are unknown. Collects the bom-refs
 * of `metadata.component` and of every component at any depth that carries
 * DEPENDENCIES_INFERRED_PROPERTY with a positive decimal integer value; a node without a bom-ref, or
 * with another value, is skipped and logged at debug. Appends one `compositions` entry
 * `{ aggregate: unknown, dependencies: [their bom-refs, sorted, each once] }` after any entry already
 * there; writes no property and adds no dependency reference. With none, the input itself.
 */
export function declareInferredCompositions(bom: any): UnknownCompositionsResult {
  if (!bom || typeof bom !== 'object') return { bom, count: 0 }
  const refs = new Set<string>()
  const visit = (node: any) => {
    if (!node || typeof node !== 'object') return
    const stamp = Array.isArray(node.properties)
      ? node.properties.find((p: any) => p?.name === DEPENDENCIES_INFERRED_PROPERTY)
      : undefined
    if (stamp) {
      const ref = bomRefOf(node)
      const valid = typeof stamp.value === 'string' && DEPENDENCIES_INFERRED_VALUE.test(stamp.value)
      if (ref && valid) refs.add(ref)
      else logger.debug({ ref, value: stamp.value }, 'dependencies inferred record skipped: no bom-ref or not a positive integer')
    }
    if (Array.isArray(node.components)) node.components.forEach(visit)
  }
  visit(bom.metadata?.component)
  if (Array.isArray(bom.components)) bom.components.forEach(visit)
  if (!refs.size) return { bom, count: 0 }
  const dependencies = [...refs].sort()
  const compositions = [
    ...(Array.isArray(bom.compositions) ? bom.compositions : []),
    { aggregate: COMPOSITION_AGGREGATE_UNKNOWN, dependencies }
  ]
  return { bom: { ...bom, compositions }, count: dependencies.length }
}

// ---------------------------------------------------------------------------------------------
// FDAW-6 3.2 (B9): personal data, local paths and URL credentials out of the merged document.
// A closed catalogue by exact name and by shape; a value is never traced across fields.
// ---------------------------------------------------------------------------------------------

/** Metadata property of a merged BOM (FDAW-6 3.3): personal-data properties and fields removed or edited. */
export const PERSONAL_DATA_STRIPPED_PROPERTY = 'reliza:export:personalDataStripped'
/** Metadata property of a merged BOM (FDAW-6 3.3): local-path properties and `file:` references removed. */
export const LOCAL_PATHS_STRIPPED_PROPERTY = 'reliza:export:localPathsStripped'
/** Metadata property of a merged BOM (FDAW-6 3.3, D10): URL fields whose credential userinfo was removed. */
export const CREDENTIALS_STRIPPED_PROPERTY = 'reliza:export:credentialsStripped'
/** Metadata property of a merged BOM (FDAW-6 3.3): top-level components linked under the root by linkOrphanComponents. */
export const ORPHAN_COMPONENTS_LINKED_PROPERTY = 'reliza:export:orphanComponentsLinked'

/**
 * The records of a merge, in the order recordMergeCounts writes them: the six of FDAW-6 3.3, written
 * whenever their pass ran, and the seventh of FDAW-19 3.2, written only by an ignoreDev merge.
 */
export const MERGE_COUNT_PROPERTIES = [
  DEV_COMPONENTS_EXCLUDED_PROPERTY,
  EXCLUDED_SCOPE_DROPPED_PROPERTY,
  PERSONAL_DATA_STRIPPED_PROPERTY,
  LOCAL_PATHS_STRIPPED_PROPERTY,
  CREDENTIALS_STRIPPED_PROPERTY,
  ORPHAN_COMPONENTS_LINKED_PROPERTY,
  OPTIONAL_SCOPE_DROPPED_PROPERTY
] as const

/** S1: properties that name people (npm maintainers and publishers, PyPI uploaders), removed whole. */
export const PERSONAL_DATA_PROPERTY_NAMES: ReadonlySet<string> = new Set([
  'cdx:npm:publisherEmail',
  'cdx:npm:maintainerSet',
  'cdx:npm:priorMaintainerSet',
  'cdx:npm:publisher',
  'cdx:npm:priorPublisher',
  'cdx:pypi:uploaderSet',
  'cdx:pypi:priorUploaderSet'
])

/** S6: properties that carry a path of the machine the generator ran on, removed whole. */
export const LOCAL_PATH_PROPERTY_NAMES: ReadonlySet<string> = new Set([
  'cdx:npm:binPaths',
  'LocalNodeModulesPath'
])

/**
 * S2/S4: an e-mail address token. The local part has no `/`, `:` or `@` and starts the value or
 * follows whitespace or one of `< ( [ " ' , ; :`; the domain is dotted labels ending in a letter-only
 * label of two or more and ends the value or is followed by whitespace or one of `> ) ] " ' , ; .`.
 * So an `@` in a URL, a scoped path segment, a scp-style git reference or a `name@version` token is
 * not an address. No nested quantifier: linear on any input.
 */
export const ADDRESS_PATTERN = /(?:^|(?<=[\s<(\["',;:]))[A-Za-z0-9._%+-]+@(?:[A-Za-z0-9-]+\.)+[A-Za-z]{2,}(?=$|[\s>)\]"',;.])/

/**
 * S10: a URL token, a scheme, `://` and the authority up to the first `/`, `?`, `#` or whitespace.
 * Bounded on the left by any character that cannot be part of a scheme, so it is found at the start
 * of a value, inside free text and after `=` (FDAW-6 departure: wider than ADDRESS_PATTERN's bound).
 * Group 1 is the scheme, group 2 the authority. Single character classes only: linear on any input.
 */
export const CREDENTIAL_URL_PATTERN = /(?<![A-Za-z0-9+.-])([A-Za-z][A-Za-z0-9+.-]*):\/\/([^\/?#\s]*)/

/**
 * FDAW-472 3.1: the schemes in which a user name alone (no `:`, no raw `@`) is kept, because SSH
 * authenticates by key and the name is a fixed account name. In every other scheme any userinfo is a
 * credential. MUST stay in sync with SSH_SCHEMES in ReARM's UrlCredentials.java.
 */
const SSH_SCHEMES = new Set(['ssh', 'git+ssh', 'ssh+git', 'sftp', 'scp', 'svn+ssh'])

/** The three URL-valued purl qualifiers the purl specification defines. */
const URL_PURL_QUALIFIERS = new Set(['repository_url', 'download_url', 'vcs_url'])

/** The properties named SrcFile whose value is an absolute local path are removed (S7). */
const SRC_FILE_PROPERTY = 'SrcFile'
const ABSOLUTE_LOCAL_PATH = /^(?:\/|~\/|\\\\|[A-Za-z]:\\)/

/**
 * The userinfo of an authority (everything before its last `@`, RFC 3986) when it is a credential:
 * a userinfo with a password (`user:pass`), any userinfo in a scheme outside SSH_SCHEMES (FDAW-472 3.1), or a userinfo that itself
 * carries a raw `@` in any scheme (malformed: RFC 3986 encodes it, so a hand-written `u:p@ss@host` or
 * `git@token@host` is read as hiding a secret). Undefined otherwise.
 */
function credentialUserinfo(scheme: string, authority: string): string | undefined {
  const at = authority.lastIndexOf('@')
  if (at <= 0) return undefined
  const userinfo = authority.slice(0, at)
  if (userinfo.includes(':') || userinfo.includes('@') || !SSH_SCHEMES.has(scheme.toLowerCase())) return userinfo
  return undefined
}

/**
 * Every URL token of a string with its credential userinfo removed (S10). Returns the string itself
 * when no token carries a credential.
 */
export function stripUrlCredentials(value: string): string {
  if (typeof value !== 'string' || !value.includes('://')) return value
  const pattern = new RegExp(CREDENTIAL_URL_PATTERN.source, 'g')
  let changed = false
  const out = value.replace(pattern, (whole: string, scheme: string, authority: string) => {
    const userinfo = credentialUserinfo(scheme, authority)
    if (userinfo === undefined) return whole
    changed = true
    return `${scheme}://${authority.slice(userinfo.length + 1)}`
  })
  return changed ? out : value
}

/** True when a string carries a URL with a credential userinfo (the test T8 runs on the output). */
export function carriesUrlCredential(value: unknown): boolean {
  return typeof value === 'string' && stripUrlCredentials(value) !== value
}

/** True when a string carries an e-mail address token. */
export function carriesAddress(value: unknown): boolean {
  return typeof value === 'string' && ADDRESS_PATTERN.test(value)
}

/**
 * S4: `author` or `publisher` with every address token removed, `<...>` tokens holding one removed
 * whole; separators (`,`, `;`, whitespace) collapse only where a token was removed. Returns the value
 * itself when nothing matched, '' when nothing but separators is left.
 */
export function stripAddressTokens(value: string): string {
  if (typeof value !== 'string' || !value.includes('@')) return value
  const ranges: Array<[number, number]> = []
  for (const m of value.matchAll(/<[^<>]*>/g)) {
    if (ADDRESS_PATTERN.test(m[0].slice(1, -1))) ranges.push([m.index!, m.index! + m[0].length])
  }
  for (const m of value.matchAll(new RegExp(ADDRESS_PATTERN.source, 'g'))) {
    const at = m.index!
    if (!ranges.some(([s, e]) => at >= s && at < e)) ranges.push([at, at + m[0].length])
  }
  if (!ranges.length) return value
  ranges.sort((a, b) => a[0] - b[0])
  const pieces: string[] = []
  let from = 0
  for (const [s, e] of ranges) {
    pieces.push(value.slice(from, s))
    from = e
  }
  pieces.push(value.slice(from))
  const SEP_TAIL = /[\s,;]+$/
  const SEP_HEAD = /^[\s,;]+/
  let out = pieces[0]
  for (let i = 1; i < pieces.length; i++) {
    const left = out.replace(SEP_TAIL, '')
    const right = pieces[i].replace(SEP_HEAD, '')
    if (!left) { out = right; continue }
    if (!right) { out = out + pieces[i]; continue }
    const separators = out.slice(left.length) + pieces[i].slice(0, pieces[i].length - right.length)
    const sep = separators.match(/[,;]/)
    out = left + (sep ? `${sep[0]} ` : ' ') + right
  }
  return out.replace(SEP_TAIL, '').replace(SEP_HEAD, '').trim()
}

export type PersonalDataStripResult = {
  bom: any,
  personalData: number,
  localPaths: number,
  credentials: number
}

/** Which rule groups of the strip run (FDAW-19 3.2): S1 to S5, S6 to S8. S10 has no switch (F-9). */
export type StripRules = { personalData: boolean, localPaths: boolean }

type StripCounts = { personalData: number, localPaths: number, credentials: number, rules: StripRules }

/**
 * One `properties[]` list (S1, S6, S7, S8, S10, S2 in that order, one count per property). A
 * property no removal rule took is edited by S10 first; S2 then tests the edited value, so a
 * credential URL without a path is not read as an address (FDAW-6 review F-14). `pathRules` is false
 * on a service (S6 and S7 do not apply there). A rule group switched off leaves its properties to
 * the S10 edit like any other.
 */
function stripProperties(properties: any, counts: StripCounts, pathRules: boolean): any {
  if (!Array.isArray(properties)) return properties
  let changed = false
  const kept: any[] = []
  for (const p of properties) {
    const name = p?.name
    const value = p?.value
    if (counts.rules.personalData && typeof name === 'string' && PERSONAL_DATA_PROPERTY_NAMES.has(name)) {
      counts.personalData++; changed = true; continue
    }
    if (pathRules && counts.rules.localPaths && typeof name === 'string' && LOCAL_PATH_PROPERTY_NAMES.has(name)) {
      counts.localPaths++; changed = true; continue
    }
    if (pathRules && counts.rules.localPaths && name === SRC_FILE_PROPERTY && typeof value === 'string' && ABSOLUTE_LOCAL_PATH.test(value)) {
      counts.localPaths++; changed = true; continue
    }
    if (counts.rules.localPaths && typeof value === 'string' && /^file:/i.test(value)) {
      counts.localPaths++; changed = true; continue
    }
    const edited = typeof value === 'string' ? stripUrlCredentials(value) : value
    if (counts.rules.personalData && carriesAddress(edited)) {
      counts.personalData++; changed = true; continue
    }
    if (edited !== value) {
      counts.credentials++; changed = true
      kept.push({ ...p, value: edited })
      continue
    }
    kept.push(p)
  }
  return changed ? kept : properties
}

/**
 * S4's address-token edit on the `name` of a contact, an author or an organizational entity (FDAW-6
 * departure: PyPI metadata writes `Name <address>` into `authors[].name`, 19 of the walkthrough's
 * aggregate do): counted once as personal data; the field removed when nothing is left.
 */
function stripNameField(entry: any, next: any, counts: StripCounts): any {
  const name = entry?.name
  if (typeof name !== 'string') return next
  const edited = stripAddressTokens(name)
  if (edited === name) return next
  counts.personalData++
  const out = next === entry ? { ...entry } : next
  if (edited === '') delete out.name
  else out.name = edited
  return out
}

/**
 * S3/S5: `email` and `phone` out of every entry, an address token out of its `name`; an entry left
 * empty goes; undefined when the list empties.
 */
function stripContactList(list: any, counts: StripCounts): any {
  if (!Array.isArray(list)) return list
  let changed = false
  const kept: any[] = []
  for (const entry of list) {
    if (!entry || typeof entry !== 'object') { kept.push(entry); continue }
    let next = stripNameField(entry, entry, counts)
    for (const field of ['email', 'phone']) {
      if (field in entry) {
        counts.personalData++
        if (next === entry) next = { ...entry }
        delete next[field]
      }
    }
    if (next !== entry) {
      changed = true
      if (Object.keys(next).length === 0) continue
    }
    kept.push(next)
  }
  if (!changed) return list
  return kept.length ? kept : undefined
}

/** S10 over a list of URL strings. */
function stripUrlList(list: any, counts: StripCounts): any {
  return mapIfChanged(list, (u: any) => {
    if (typeof u !== 'string') return u
    const next = stripUrlCredentials(u)
    if (next !== u) counts.credentials++
    return next
  })
}

/** S5 and S10 on an organizational entity (supplier, manufacturer, provider), and S4's edit on its name. */
function stripOrganizationalEntity(entity: any, counts: StripCounts): any {
  if (!entity || typeof entity !== 'object') return entity
  let next = entity
  if (counts.rules.personalData) {
    next = stripNameField(entity, entity, counts)
    const contact = stripContactList(entity.contact, counts)
    if (contact !== entity.contact) {
      next = { ...next }
      if (contact === undefined) delete next.contact
      else next.contact = contact
    }
  }
  const url = stripUrlList(entity.url, counts)
  if (url !== entity.url) next = { ...next, url }
  return next
}

/** S8 and S10 on `externalReferences[]`: a `file:` reference goes, a credential userinfo leaves the url. */
function stripExternalReferences(list: any, counts: StripCounts): any {
  if (!Array.isArray(list)) return list
  let changed = false
  const kept: any[] = []
  for (const ref of list) {
    const url = ref?.url
    if (counts.rules.localPaths && typeof url === 'string' && /^file:/i.test(url)) {
      counts.localPaths++; changed = true; continue
    }
    if (typeof url === 'string') {
      const next = stripUrlCredentials(url)
      if (next !== url) {
        counts.credentials++; changed = true
        kept.push({ ...ref, url: next })
        continue
      }
    }
    kept.push(ref)
  }
  return changed ? kept : list
}

/** S10 on `licenses[].license.url`. */
function stripLicenseUrls(licenses: any, counts: StripCounts): any {
  return mapIfChanged(licenses, (entry: any) => {
    const url = entry?.license?.url
    if (typeof url !== 'string') return entry
    const next = stripUrlCredentials(url)
    if (next === url) return entry
    counts.credentials++
    return { ...entry, license: { ...entry.license, url: next } }
  })
}

/** Writes `value` at `key` of a lazily copied node; undefined removes the key. */
function setOrDelete(node: any, copy: any, key: string, value: any): any {
  const out = copy ?? { ...node }
  if (value === undefined) delete out[key]
  else out[key] = value
  return out
}

/** One component (the root, a component at any depth, a tool): S1 to S8 and S10. The purl is never read. */
function stripComponent(component: any, counts: StripCounts): any {
  if (!component || typeof component !== 'object') return component
  let copy: any = null
  const properties = stripProperties(component.properties, counts, true)
  if (properties !== component.properties) copy = setOrDelete(component, copy, 'properties', properties)
  if (counts.rules.personalData) {
    for (const field of ['author', 'publisher']) {
      const value = component[field]
      if (typeof value !== 'string') continue
      const next = stripAddressTokens(value)
      if (next === value) continue
      counts.personalData++
      copy = setOrDelete(component, copy, field, next === '' ? undefined : next)
    }
    if (Array.isArray(component.authors)) {
      const authors = stripContactList(component.authors, counts)
      if (authors !== component.authors) copy = setOrDelete(component, copy, 'authors', authors)
    }
  }
  for (const field of ['supplier', 'manufacturer']) {
    const entity = stripOrganizationalEntity(component[field], counts)
    if (entity !== component[field]) copy = setOrDelete(component, copy, field, entity)
  }
  const refs = stripExternalReferences(component.externalReferences, counts)
  if (refs !== component.externalReferences) copy = setOrDelete(component, copy, 'externalReferences', refs)
  const licenses = stripLicenseUrls(component.licenses, counts)
  if (licenses !== component.licenses) copy = setOrDelete(component, copy, 'licenses', licenses)
  if (Array.isArray(component.components)) {
    const nested = mapIfChanged(component.components, (c: any) => stripComponent(c, counts))
    if (nested !== component.components) copy = setOrDelete(component, copy, 'components', nested)
  }
  return copy ?? component
}

/** One service at any depth: S1, S2, S8 and S10 on its properties, S5 and S10 on its provider, S10 on endpoints and references. */
function stripService(service: any, counts: StripCounts): any {
  if (!service || typeof service !== 'object') return service
  let copy: any = null
  const properties = stripProperties(service.properties, counts, false)
  if (properties !== service.properties) copy = setOrDelete(service, copy, 'properties', properties)
  const provider = stripOrganizationalEntity(service.provider, counts)
  if (provider !== service.provider) copy = setOrDelete(service, copy, 'provider', provider)
  const endpoints = stripUrlList(service.endpoints, counts)
  if (endpoints !== service.endpoints) copy = setOrDelete(service, copy, 'endpoints', endpoints)
  const refs = stripExternalReferences(service.externalReferences, counts)
  if (refs !== service.externalReferences) copy = setOrDelete(service, copy, 'externalReferences', refs)
  if (Array.isArray(service.services)) {
    const nested = mapIfChanged(service.services, (s: any) => stripService(s, counts))
    if (nested !== service.services) copy = setOrDelete(service, copy, 'services', nested)
  }
  return copy ?? service
}

/**
 * FDAW-6 3.2 (B9) on the merged document: S1 to S8 and S10 over `metadata.component`, every
 * component at any depth, `metadata.tools` (components and services, or the legacy list; ReARM's own
 * entry, isRearmToolEntry, is left as rebom wrote it) and every service at any depth. Purls and bom-refs are not read here: their credentials leave per input
 * (stripPurlCredentials). Pure: with nothing to strip it returns the input itself; otherwise a copy
 * sharing every untouched subtree. `rules` removes rule groups from the walk, never the walk: S10
 * lives inside it and runs under every combination (FDAW-19 decision 14, review item F-9).
 */
export function stripPersonalDataAndLocalPaths(bom: any, rules: StripRules = { personalData: true, localPaths: true }): PersonalDataStripResult {
  const counts: StripCounts = { personalData: 0, localPaths: 0, credentials: 0, rules }
  if (!bom || typeof bom !== 'object') return { bom, personalData: 0, localPaths: 0, credentials: 0 }
  let out: any = null
  const set = (key: string, value: any) => { out = out ?? { ...bom }; out[key] = value }

  const metadata = bom.metadata
  if (metadata && typeof metadata === 'object') {
    let meta: any = null
    const root = stripComponent(metadata.component, counts)
    if (root !== metadata.component) meta = { ...(meta ?? metadata), component: root }
    // ReARM's own tool entry is rebom's statement, attached after the inputs, with ReARM's corporate
    // contact: not an upload's personal data, and counting it would put 1 on every document.
    const stripTool = (t: any) => (isRearmToolEntry(t) ? t : stripComponent(t, counts))
    const tools = metadata.tools
    if (Array.isArray(tools)) {
      const next = mapIfChanged(tools, stripTool)
      if (next !== tools) meta = { ...(meta ?? metadata), tools: next }
    } else if (tools && typeof tools === 'object') {
      let t: any = null
      const comps = mapIfChanged(tools.components, stripTool)
      if (comps !== tools.components) t = { ...tools, components: comps }
      const svcs = mapIfChanged(tools.services, (s: any) => stripService(s, counts))
      if (svcs !== tools.services) t = { ...(t ?? tools), services: svcs }
      if (t) meta = { ...(meta ?? metadata), tools: t }
    }
    if (meta) set('metadata', meta)
  }
  const components = mapIfChanged(bom.components, (c: any) => stripComponent(c, counts))
  if (components !== bom.components) set('components', components)
  const services = mapIfChanged(bom.services, (s: any) => stripService(s, counts))
  if (services !== bom.services) set('services', services)

  if (counts.personalData || counts.localPaths || counts.credentials) {
    logger.info(`Personal data and local path strip: ${counts.personalData} personal-data, ${counts.localPaths} local-path, ${counts.credentials} credential fields removed or edited`)
  }
  return { bom: out ?? bom, personalData: counts.personalData, localPaths: counts.localPaths, credentials: counts.credentials }
}

/**
 * S10 on one purl-shaped string (FDAW-6 review F-12, widened by FDAW-512 3.1): the name is kept, but the
 * rule now covers every part of the value, in five steps: (1) split at the first `#` into the head and the
 * subpath (`#` included), and the head at its first `?` into the base and the query; (2) the base through
 * stripUrlCredentials; (3) the query split on `&`, each pair first, for a `repository_url`, `download_url`
 * or `vcs_url` key, by string surgery on its encoded value (decoded with decodeURIComponent, a `+` staying
 * a `+`, for the test; when it carries a credential userinfo, the userinfo's bytes, from after `://` (raw
 * or `%3A%2F%2F`) up to and including the last `@` (raw or `%40`) before the authority ends, are cut from
 * the encoded value), then every pair through stripUrlCredentials; (4) the subpath through
 * stripUrlCredentials; (5) the parts joined again. Each qualifier is read on its own, so a URL never runs
 * across the `&` between two qualifiers. Every other byte is kept; the string itself when nothing changed.
 * MUST stay in sync with stripPurl in ReARM's UrlCredentials.java.
 */
export function stripPurlQualifierCredentials(purl: string): string {
  if (typeof purl !== 'string') return purl
  const hashAt = purl.indexOf('#')
  const head = hashAt < 0 ? purl : purl.slice(0, hashAt)
  const subpath = hashAt < 0 ? '' : purl.slice(hashAt)
  const queryAt = head.indexOf('?')
  const base = queryAt < 0 ? head : head.slice(0, queryAt)
  const strippedBase = stripUrlCredentials(base)
  const strippedSubpath = stripUrlCredentials(subpath)
  let changed = strippedBase !== base || strippedSubpath !== subpath
  if (queryAt < 0) return changed ? `${strippedBase}${strippedSubpath}` : purl
  const pairs = head.slice(queryAt + 1).split('&')
  const edited = pairs.map((pair) => {
    const next = stripUrlCredentials(stripQualifierPair(pair))
    if (next !== pair) changed = true
    return next
  })
  if (!changed) return purl
  return `${strippedBase}?${edited.join('&')}${strippedSubpath}`
}

/**
 * One `key=value` pair of a purl with the credential of a `repository_url`, `download_url` or `vcs_url`
 * value cut (step 3 of stripPurlQualifierCredentials); the pair itself otherwise. MUST stay in sync with
 * stripQualifier in ReARM's UrlCredentials.java.
 */
function stripQualifierPair(pair: string): string {
  const eq = pair.indexOf('=')
  if (eq < 0) return pair
  const key = pair.slice(0, eq)
  if (!URL_PURL_QUALIFIERS.has(key.toLowerCase())) return pair
  const encoded = pair.slice(eq + 1)
  let decoded: string
  try { decoded = decodeURIComponent(encoded) } catch { decoded = encoded }
  const m = new RegExp(`^${CREDENTIAL_URL_PATTERN.source}`).exec(decoded)
  if (!m) return stripSchemelessQualifier(key, encoded, decoded, pair)
  if (credentialUserinfo(m[1], m[2]) === undefined) return pair
  const sep = /:\/\/|%3A%2F%2F/i.exec(encoded)
  if (!sep) return pair
  const authStart = sep.index + sep[0].length
  const endMatch = /\/|%2F|\?|%3F|#|%23/i.exec(encoded.slice(authStart))
  const authEnd = endMatch ? authStart + endMatch.index : encoded.length
  const authority = encoded.slice(authStart, authEnd)
  let cut = -1
  for (const m2 of authority.matchAll(/@|%40/gi)) cut = m2.index! + m2[0].length
  if (cut < 0) return pair
  return `${key}=${encoded.slice(0, authStart)}${encoded.slice(authStart + cut)}`
}

/**
 * FDAW-472 3.1 (FDAW-471): a qualifier value with no scheme, such as `user:pw@ghcr.io/ns` (the purl
 * specification writes an oci registry that way). Its authority is the decoded value up to the first
 * `/`, `?` or `#`; when that holds an `@` after a non-empty userinfo, the encoded value is cut from its
 * start up to and including the last `@` (raw or `%40`) inside the encoded authority. Kept: the scp form
 * of a `vcs_url` (`git@github.com:org/repo`: a user name with no `:` and no `@`, and a host part holding
 * a `:`). Only for qualifier values, never for free text, where a scheme-less `a:b@c` reads as an
 * e-mail address. MUST stay in sync with stripSchemelessQualifier in ReARM's UrlCredentials.java.
 */
function stripSchemelessQualifier(key: string, encoded: string, decoded: string, pair: string): string {
  const endAt = decoded.search(/[\/?#]/)
  const authority = endAt < 0 ? decoded : decoded.slice(0, endAt)
  const at = authority.lastIndexOf('@')
  if (at <= 0) return pair
  const user = authority.slice(0, at)
  const host = authority.slice(at + 1)
  if (key.toLowerCase() === 'vcs_url' && !user.includes(':') && !user.includes('@') && host.includes(':')) return pair
  const endMatch = /\/|%2F|\?|%3F|#|%23/i.exec(encoded)
  const encodedEnd = endMatch ? endMatch.index : encoded.length
  let cut = -1
  for (const m of encoded.slice(0, encodedEnd).matchAll(/@|%40/gi)) cut = m.index! + m[0].length
  if (cut < 0) return pair
  return `${key}=${encoded.slice(cut)}`
}

export type PurlCredentialResult = {
  bom: any,
  credentials: number,
  /** FDAW-508 3.4: each new purl and bom-ref the strip wrote; present only when it edited something. */
  produced?: Set<string>
}

/**
 * S10 on purls, per input (FDAW-6 review F-13): before the engine, the rekey and every pass that finds
 * an input's root by its bom-ref, so the inputs those passes read carry the same bom-ref as the
 * merged node. Every node at any depth, `metadata.component` included: the `purl` and a purl-shaped
 * (`pkg:`) `bom-ref` lose a credential userinfo in every part, the three URL qualifiers also by their
 * own rule (stripPurlQualifierCredentials, FDAW-512); a renamed bom-ref is re-pointed everywhere in the input
 * (renameReferences). One count per node edited. Pure: the input itself when nothing changed.
 */
export function stripPurlCredentials(bom: any): PurlCredentialResult {
  if (!bom || typeof bom !== 'object') return { bom, credentials: 0 }
  let credentials = 0
  const renamed = new Map<string, string>()
  const produced = new Set<string>()
  const visit = (node: any): any => {
    if (!node || typeof node !== 'object') return node
    let copy: any = null
    let edited = false
    if (typeof node.purl === 'string') {
      const purl = stripPurlQualifierCredentials(node.purl)
      if (purl !== node.purl) { copy = { ...node, purl }; edited = true; produced.add(purl) }
    }
    const ref = bomRefOf(node)
    if (ref && ref.startsWith('pkg:')) {
      const next = stripPurlQualifierCredentials(ref)
      if (next !== ref) {
        copy = { ...(copy ?? node), 'bom-ref': next }
        edited = true
        renamed.set(ref, next)
        produced.add(next)
      }
    }
    if (edited) credentials++
    if (Array.isArray(node.components)) {
      const nested = mapIfChanged(node.components, visit)
      if (nested !== node.components) copy = { ...(copy ?? node), components: nested }
    }
    return copy ?? node
  }
  let out: any = bom
  const root = visit(bom.metadata?.component)
  if (root !== bom.metadata?.component) out = { ...out, metadata: { ...bom.metadata, component: root } }
  const components = mapIfChanged(bom.components, visit)
  if (components !== bom.components) out = { ...out, components }
  if (!credentials) return { bom, credentials: 0 }
  if (renamed.size) out = renameReferences(out, renamed)
  logger.info(`Purl credential strip: ${credentials} nodes lost a credential userinfo from a URL qualifier`)
  return { bom: out, credentials, produced }
}

export type IngestStripResult = {
  bom: any,
  removed: number
}

/**
 * FDAW-472 3.2.2, FDAW-508 3.2: the credential strip of every ingest path (CycloneDX and SPDX uploads,
 * both reprocess functions, both probes): stripPurlCredentials, then S10 over the URL fields
 * (stripPersonalDataAndLocalPaths with personal data and local paths off: only S10 runs), then S10 on
 * every other text value (stripUrlCredentialsInEveryText; a `pkg:` value by the package-URL rule, every
 * part, FDAW-512), then the fold of the duplicates the strip made (foldStripTwins). `removed` is the sum
 * of the three credential counts; each pass counts only what the passes before it left. Pure: the input itself when nothing changed.
 */
export function stripCredentialsForIngest(bom: any): IngestStripResult {
  const purls = stripPurlCredentials(bom)
  const fields = stripPersonalDataAndLocalPaths(purls.bom, { personalData: false, localPaths: false })
  const texts = stripUrlCredentialsInEveryText(fields.bom)
  const twins = foldStripTwins(texts.bom, unionOf(purls.produced, texts.produced))
  return { bom: twins.bom, removed: purls.credentials + fields.credentials + texts.credentials }
}

/** The union of the produced sets of the strip passes (FDAW-508 3.4); a set given alone is returned as it is. */
export function unionOf(...sets: (Set<string> | undefined)[]): Set<string> {
  const given = sets.filter((s): s is Set<string> => !!s && s.size > 0)
  if (given.length === 1) return given[0]
  const out = new Set<string>()
  for (const s of given) for (const v of s) out.add(v)
  return out
}

export type EveryTextStripResult = {
  bom: any,
  credentials: number,
  produced: Set<string>
}

/**
 * FDAW-508 3.2: S10 on every string value of a document, at any depth (object keys are never edited).
 * A value that starts with `pkg:` goes through the package-URL rule, every part (stripPurlQualifierCredentials,
 * FDAW-512 3.1: the part before `?`, each qualifier and the subpath, the three URL qualifiers also by their
 * own rule); every other value through the scheme-URL rule (stripUrlCredentials). Each string is edited
 * by a pure function of itself, so a bom-ref and every reference to it get the same text with no rename
 * map. One count per text value
 * edited; `produced` holds each edited value. Copy on change: an unchanged subtree is the same instance,
 * and a document with nothing to strip is returned as the input itself. Logs the count only.
 */
export function stripUrlCredentialsInEveryText(bom: any): EveryTextStripResult {
  let credentials = 0
  const produced = new Set<string>()
  const visit = (value: any): any => {
    if (typeof value === 'string') {
      const next = value.startsWith('pkg:') ? stripPurlQualifierCredentials(value) : stripUrlCredentials(value)
      if (next !== value) {
        credentials++
        produced.add(next)
      }
      return next
    }
    if (!value || typeof value !== 'object') return value
    if (Array.isArray(value)) return mapIfChanged(value, visit)
    let copy: any = null
    for (const key of Object.keys(value)) {
      const child = value[key]
      const next = visit(child)
      if (next !== child) {
        copy = copy ?? { ...value }
        copy[key] = next
      }
    }
    return copy ?? value
  }
  const out = visit(bom)
  if (!credentials) return { bom, credentials: 0, produced }
  logger.info(`URL credential strip, whole document: ${credentials} text values edited`)
  return { bom: out, credentials, produced }
}

/** FDAW-508 3.4 (b): the string lists in which a later copy of a value the strip made is dropped. */
const TWIN_STRING_LISTS = new Set(['dependsOn', 'provides', 'assemblies', 'subjects'])
/** FDAW-508 3.4 (c): the arrays in which a later element equal to an earlier one, with a strip-made key, is dropped. */
const TWIN_NODE_LISTS = new Set(['components', 'services'])

/**
 * FDAW-508 3.4: folds the duplicates the credential strip itself made, so an upload that only the
 * logins kept valid is not refused (uniqueItems). One post-order walk, at every depth:
 * (a) a `dependencies` entry whose `ref` is in `produced` and equals an earlier entry's is merged into
 * it (`dependsOn` and `provides`: union, in first-seen order) and removed; (b) in every string list under
 * `dependsOn`, `provides`, `assemblies`, `subjects` and a compositions entry's `dependencies`, a later
 * copy of a value in `produced` is dropped; (c) in every `components` and `services` array, a later
 * element whose JSON equals an earlier sibling's and whose `bom-ref` or `purl` is in `produced` is dropped.
 * Duplicates of other values are left alone. Equality in (c) is by a structural id (shapeId) computed once
 * per node: linear in the document, no pairwise comparison. The id maps are made per call. Copy on change:
 * the input itself when `produced` is empty or nothing folds. Logs the count only.
 */
export function foldStripTwins(bom: any, produced: Set<string>): { bom: any, folded: number } {
  if (!produced || produced.size === 0 || !bom || typeof bom !== 'object') return { bom, folded: 0 }
  let folded = 0
  // Per call (F-6): an id means something only in the map that made it.
  const interned = new Map<string, number>()
  const ids = new WeakMap<object, number>()
  const signOf = (value: any): string =>
    (value !== null && typeof value === 'object' ? `#${shapeId(value)}` : JSON.stringify(value === undefined ? null : value))
  const shapeId = (node: any): number => {
    const known = ids.get(node)
    if (known !== undefined) return known
    let sig: string
    if (Array.isArray(node)) {
      sig = `[${node.map(signOf).join(',')}]`
    } else {
      const items: string[] = []
      for (const key of Object.keys(node)) {
        if (node[key] === undefined) continue
        items.push(`${JSON.stringify(key)}:${signOf(node[key])}`)
      }
      sig = `{${items.join(',')}}`
    }
    let id = interned.get(sig)
    if (id === undefined) {
      id = interned.size
      interned.set(sig, id)
    }
    ids.set(node, id)
    return id
  }
  const isCandidate = (node: any) => !!node && typeof node === 'object' && !Array.isArray(node)
    && ((typeof node['bom-ref'] === 'string' && produced.has(node['bom-ref'])) || (typeof node.purl === 'string' && produced.has(node.purl)))

  const foldStrings = (list: any[]): any[] => {
    const seen = new Set<string>()
    let out: any[] | null = null
    list.forEach((v, i) => {
      if (typeof v === 'string' && produced.has(v)) {
        if (seen.has(v)) {
          out = out ?? list.slice(0, i)
          folded++
          return
        }
        seen.add(v)
      }
      if (out) out.push(v)
    })
    return out ?? list
  }
  const unionInto = (kept: any, later: any, key: string): any => {
    const extra = later?.[key]
    if (!Array.isArray(extra) || extra.length === 0) return kept
    const base: any[] = Array.isArray(kept[key]) ? kept[key] : []
    const have = new Set(base)
    const added = extra.filter((v: any) => !have.has(v) && (have.add(v), true))
    if (!added.length && Array.isArray(kept[key])) return kept
    return { ...kept, [key]: [...base, ...added] }
  }
  const foldEntries = (list: any[]): any[] => {
    const byRef = new Map<string, number>()
    let out: any[] | null = null
    list.forEach((entry, i) => {
      const ref = entry && typeof entry === 'object' ? entry.ref : undefined
      if (typeof ref === 'string') {
        const at = byRef.get(ref)
        if (at !== undefined && produced.has(ref)) {
          out = out ?? list.slice(0, i)
          out[at] = unionInto(unionInto(out[at], entry, 'dependsOn'), entry, 'provides')
          folded++
          return
        }
        if (at === undefined) byRef.set(ref, out ? out.length : i)
      }
      if (out) out.push(entry)
    })
    return out ?? list
  }
  const foldNodes = (list: any[]): any[] => {
    const kept = new Set<number>()
    let out: any[] | null = null
    list.forEach((node, i) => {
      if (isCandidate(node)) {
        const id = shapeId(node)
        if (kept.has(id)) {
          out = out ?? list.slice(0, i)
          folded++
          return
        }
        kept.add(id)
      }
      if (out) out.push(node)
    })
    return out ?? list
  }
  const visit = (value: any, key: string | undefined): any => {
    if (!value || typeof value !== 'object') return value
    if (Array.isArray(value)) {
      const items = mapIfChanged(value, (v: any) => visit(v, undefined))
      if (key === undefined) return items
      if (TWIN_NODE_LISTS.has(key)) return foldNodes(items)
      if (TWIN_STRING_LISTS.has(key)) return foldStrings(items)
      if (key === 'dependencies') {
        // A compositions entry's dependencies is a list of refs; a document's is a list of entries.
        return items.some((v: any) => typeof v === 'string') ? foldStrings(items) : foldEntries(items)
      }
      return items
    }
    let copy: any = null
    for (const k of Object.keys(value)) {
      const child = value[k]
      const next = visit(child, k)
      if (next !== child) {
        copy = copy ?? { ...value }
        copy[k] = next
      }
    }
    return copy ?? value
  }
  const out = visit(bom, undefined)
  if (!folded) return { bom, folded: 0 }
  logger.info(`Credential strip twin fold: ${folded} duplicates folded`)
  return { bom: out, folded }
}

// ---------------------------------------------------------------------------------------------
// FDAW-6 3.4 (B4): keyless components stay, and every listed component is in the graph.
// ---------------------------------------------------------------------------------------------

/**
 * FDAW-6 3.4a, per input after the dev filter: every component at any depth with no bom-ref gets
 * `<name>@<version>` (`<name>` without a version). When that string is already the bom-ref of
 * another node of the input with the same name and version it is reused (the engine and the de-dup
 * fold the two, as they do any two purl-less nodes of one name and version); when it belongs to a
 * node of another name or version (or a service), `#2`, `#3`... is appended until free. A node
 * without a name is left as it is. Logged at info per node. Pure: the input itself when nothing changed.
 */
export function assignMissingBomRefs(bom: any): any {
  if (!bom || typeof bom !== 'object') return bom
  // Every bom-ref of the input and what holds it: a component (at any depth, the root included) or a service.
  const holders = new Map<string, { node: any, service: boolean }>()
  const note = (node: any, service: boolean) => {
    const ref = bomRefOf(node)
    if (ref && !holders.has(ref)) holders.set(ref, { node, service })
  }
  const collect = (node: any) => {
    if (!node || typeof node !== 'object') return
    note(node, false)
    if (Array.isArray(node.components)) node.components.forEach(collect)
  }
  collect(bom.metadata?.component)
  if (Array.isArray(bom.components)) bom.components.forEach(collect)
  const collectServices = (s: any) => {
    if (!s || typeof s !== 'object') return
    note(s, true)
    if (Array.isArray(s.services)) s.services.forEach(collectServices)
  }
  if (Array.isArray(bom.services)) bom.services.forEach(collectServices)

  const versionOf = (n: any) => (n?.version === undefined || n?.version === null || n?.version === '' ? null : n.version)
  const reusable = (node: any, holder: { node: any, service: boolean }) =>
    !holder.service && holder.node?.name === node.name && versionOf(holder.node) === versionOf(node)
  let assigned = 0
  const visit = (node: any): any => {
    if (!node || typeof node !== 'object') return node
    let copy: any = null
    if (!bomRefOf(node) && typeof node.name === 'string' && node.name !== '') {
      const version = versionOf(node)
      const base = version === null ? node.name : `${node.name}@${version}`
      let ref = base
      for (let n = 2; holders.has(ref) && !reusable(node, holders.get(ref)!); n++) ref = `${base}#${n}`
      if (!holders.has(ref)) holders.set(ref, { node, service: false })
      copy = { ...node, 'bom-ref': ref }
      assigned++
      logger.info({ name: node.name, bomRef: ref }, 'keyless component given a bom-ref')
    }
    if (Array.isArray(node.components)) {
      const nested = mapIfChanged(node.components, visit)
      if (nested !== node.components) copy = { ...(copy ?? node), components: nested }
    }
    return copy ?? node
  }
  const components = mapIfChanged(bom.components, visit)
  if (!assigned) return bom
  return { ...bom, components }
}

/**
 * The refs the dependency graph names (FDAW-6 3.4b, shared with linkUnfoldedRoots): `ref` and
 * `dependsOn[]` of every entry whose own `ref` resolves to a component or service of the document;
 * an entry with an unresolvable ref names nothing (dropDanglingRefs removes it).
 */
function namedByResolvableEntries(bom: any): Set<string> {
  const resolvable = componentBomRefs(bom)
  if (Array.isArray(bom?.services)) bom.services.forEach((s: any) => serviceBomRefs(s, resolvable))
  const named = new Set<string>()
  for (const dep of Array.isArray(bom?.dependencies) ? bom.dependencies : []) {
    if (typeof dep?.ref !== 'string' || !resolvable.has(dep.ref)) continue
    named.add(dep.ref)
    if (Array.isArray(dep?.dependsOn)) dep.dependsOn.forEach((r: any) => { if (typeof r === 'string') named.add(r) })
  }
  return named
}

/** `refs` appended to the merged root's entry (the first with its ref; created at index 0 when absent). */
function appendUnderRoot(dependencies: any[], rootRef: string, refs: string[]): any[] {
  const index = dependencies.findIndex((d: any) => d?.ref === rootRef)
  return index < 0
    ? [{ ref: rootRef, dependsOn: refs }, ...dependencies]
    : dependencies.map((d: any, i: number) => i !== index ? d
      : { ...d, dependsOn: [...(Array.isArray(d.dependsOn) ? d.dependsOn : []), ...refs] })
}

export type OrphanLinkResult = {
  bom: any,
  count: number
}

/**
 * FDAW-6 3.4b, on the merged document after linkUnfoldedRoots and before dropDanglingRefs: every
 * top-level component (`components[]` only) with a bom-ref that no resolvable dependency entry names
 * as `ref` or in `dependsOn`, and that is not the merged root, is appended in component order to the
 * merged root's `dependsOn`. Under FLAT the merged root is the release, and a component an input
 * lists without any edge is, on everything the document knows, its direct dependency. When it links
 * any, the root (`metadata.component`) carries exactly one DEPENDENCIES_INFERRED_PROPERTY entry with
 * their number, any entry of that name already on it removed first (FDAW-160 3.1). Pure: the input
 * itself when nothing is linked.
 */
export function linkOrphanComponents(bom: any): OrphanLinkResult {
  const none = { bom, count: 0 }
  if (!bom || typeof bom !== 'object' || !Array.isArray(bom.components) || !bom.components.length) return none
  const rootRef = bomRefOf(bom.metadata?.component)
  if (!rootRef) return none
  const named = namedByResolvableEntries(bom)
  const linked: string[] = []
  const seen = new Set<string>()
  for (const c of bom.components) {
    const ref = bomRefOf(c)
    if (!ref || ref === rootRef || named.has(ref) || seen.has(ref)) continue
    seen.add(ref)
    linked.push(ref)
  }
  if (!linked.length) return none
  logger.info(`orphan link: ${linked.length} top-level components in no dependency entry linked under the merged root`)
  const dependencies: any[] = Array.isArray(bom.dependencies) ? bom.dependencies : []
  const root = bom.metadata.component
  const rootProperties = Array.isArray(root.properties)
    ? root.properties.filter((p: any) => p?.name !== DEPENDENCIES_INFERRED_PROPERTY)
    : []
  const component = { ...root, properties: [...rootProperties, { name: DEPENDENCIES_INFERRED_PROPERTY, value: String(linked.length) }] }
  return {
    bom: { ...bom, metadata: { ...bom.metadata, component }, dependencies: appendUnderRoot(dependencies, rootRef, linked) },
    count: linked.length
  }
}

// ---------------------------------------------------------------------------------------------
// FDAW-6 3.3, FDAW-19 3.2: the records of the passes that ran.
// ---------------------------------------------------------------------------------------------

/** The count a BOM records under `property` in metadata.properties; 0 when absent or not a non-negative integer (logged). */
export function countOf(bom: any, property: string): number {
  const props = bom?.metadata?.properties
  if (!Array.isArray(props)) return 0
  const prop = props.find((p: any) => p?.name === property)
  if (!prop) return 0
  const raw = typeof prop.value === 'string' ? prop.value.trim() : String(prop.value)
  if (!/^\d+$/.test(raw)) {
    logger.info({ property, value: prop.value }, 'merge count record: an input carries a non-numeric value, read as 0')
    return 0
  }
  return parseInt(raw, 10)
}

export type MergeCounts = Partial<Record<(typeof MERGE_COUNT_PROPERTIES)[number], number>>

/**
 * The sum of an inherited count over the inputs whose row rebom stored from its own merge (FDAW-19
 * decision 15, review item F-10). Any other input, an upload or a placeholder, adds nothing: its
 * value is never read, so countOf's non-numeric line never logs it.
 */
export function inheritedCountOf(name: string, inputs: any[], rowMeta: ReadonlyArray<MergeRowMeta | undefined>): number {
  return (Array.isArray(inputs) ? inputs : []).reduce((sum: number, b: any, i: number) => (isRebomMergeOutput(rowMeta[i]) ? sum + countOf(b, name) : sum), 0)
}

/**
 * FDAW-6 3.3, the last pass of a merge: writes into metadata.properties each of the
 * MERGE_COUNT_PROPERTIES present in `counts` (absent means the pass did not run in this merge: no
 * entry and nothing inherited), this merge's count plus inheritedCountOf (a product merge's inputs
 * are merged rows that record what they did), `"0"` included. Every entry of a listed name is
 * removed first, so a record is replaced, never doubled, and a skipped pass leaves no stale count.
 * Each input that is no merge output and carries listed names gets one log line, by name, never by value.
 * `rowMeta` is aligned with `inputs` by index; placeholders past its end have no meta.
 */
export function recordMergeCounts(bom: any, counts: MergeCounts, inputs: any[], rowMeta: ReadonlyArray<MergeRowMeta | undefined>): any {
  if (!bom || typeof bom !== 'object') return bom
  const metadata = { ...(bom.metadata || {}) }
  const names = new Set<string>(MERGE_COUNT_PROPERTIES)
  const properties = Array.isArray(metadata.properties)
    ? metadata.properties.filter((p: any) => !names.has(p?.name))
    : []
  for (const name of MERGE_COUNT_PROPERTIES) {
    const count = counts[name]
    if (count === undefined) continue
    properties.push({ name, value: String(count + inheritedCountOf(name, inputs, rowMeta)) })
  }
  for (const [i, input] of (Array.isArray(inputs) ? inputs : []).entries()) {
    const carriedProperties = input?.metadata?.properties
    if (isRebomMergeOutput(rowMeta[i]) || !Array.isArray(carriedProperties)) continue
    const carried = MERGE_COUNT_PROPERTIES.filter(name => carriedProperties.some((p: any) => p?.name === name))
    if (carried.length) logger.info({ properties: carried }, 'merge count record: an uploaded input carries merge count properties, ignored')
  }
  metadata.properties = properties
  return { ...bom, metadata }
}

// ---------------------------------------------------------------------------------------------
// FDAW-369 3.1: the names of the components a merge left out, kept in the merge row's meta, never in
// the document.
// ---------------------------------------------------------------------------------------------

/** At most this many components per record. */
export const REMOVED_NAMES_CAP = 500
/** Group, name and version: at most this many UTF-16 code units, cut on a code point boundary (F-11). */
export const REMOVED_FIELD_CAP = 256
/** A purl longer than this many UTF-16 code units is left out, not cut. */
export const REMOVED_PURL_CAP = 1024
/** At most this many UTF-8 bytes of serialized entries (JSON.stringify of each, plus one) per record. */
export const REMOVED_BYTES_CAP = 131072

/** The records whose components are named, in the order BomMeta.removedComponents serves them. */
export const REMOVED_NAME_PROPERTIES = [
  DEV_COMPONENTS_EXCLUDED_PROPERTY,
  EXCLUDED_SCOPE_DROPPED_PROPERTY,
  OPTIONAL_SCOPE_DROPPED_PROPERTY
] as const

/**
 * FDAW-369 F-11, F-12: every lone surrogate and every U+0000 becomes U+FFFD, one code unit for one, so
 * the length does not change; a high surrogate followed by a low one is kept. Written out because the
 * es2021 lib of tsconfig.json declares no such string method (F-12); the same rule as
 * ExclusionNames.RemovedComponent.wellFormed in rearm-saas.
 */
export function wellFormedField(s: string): string {
  let out = ''
  let from = 0
  for (let i = 0; i < s.length; i++) {
    const c = s.charCodeAt(i)
    if (c >= 0xD800 && c <= 0xDBFF && i + 1 < s.length) {
      const d = s.charCodeAt(i + 1)
      if (d >= 0xDC00 && d <= 0xDFFF) { i++; continue }
    }
    if (c === 0 || (c >= 0xD800 && c <= 0xDFFF)) {
      out += s.slice(from, i) + '\uFFFD'
      from = i + 1
    }
  }
  return from === 0 ? s : out + s.slice(from)
}

/** FDAW-369 F-11: wellFormedField, then at most REMOVED_FIELD_CAP code units, one fewer when a pair would be split. */
export function cutField(s: string): string {
  const w = wellFormedField(s)
  if (w.length <= REMOVED_FIELD_CAP) return w
  const c = w.charCodeAt(REMOVED_FIELD_CAP - 1)
  return w.slice(0, c >= 0xD800 && c <= 0xDBFF ? REMOVED_FIELD_CAP - 1 : REMOVED_FIELD_CAP)
}

/** The sort and distinct key of an entry, after the cuts: [group/]name version, as rearm-saas prints it. */
export function removedText(c: RemovedComponent): string {
  return (c.group ? c.group + '/' : '') + (c.name ?? '(no name)') + ' ' + (c.version ?? '(no version)')
}

/** One entry cleaned and cut: group, name and version through cutField, the purl well-formed and left out past the cap. */
function settledComponent(c: any): RemovedComponent {
  const out: RemovedComponent = {}
  for (const key of ['group', 'name', 'version'] as const) {
    const value = c?.[key]
    if (typeof value === 'string' && value !== '') out[key] = cutField(value)
  }
  if (typeof c?.purl === 'string' && c.purl !== '') {
    const purl = wellFormedField(c.purl)
    if (purl.length <= REMOVED_PURL_CAP) out.purl = purl
  }
  return out
}

/**
 * FDAW-369 3.1: the lists concatenated, each entry cleaned and cut, the first of each distinct
 * (removedText, purl) kept, sorted by removedText then purl (UTF-16 code unit order, as Java's
 * String.compareTo), then kept in that order while fewer than REMOVED_NAMES_CAP are kept and the
 * running total of the entries' UTF-8 JSON bytes plus one each stays within REMOVED_BYTES_CAP; it stops
 * at the first entry that does not fit. truncated: an entry was left out by a cap, or inheritedIncomplete.
 */
export function settleRemoved(lists: RemovedComponent[][], inheritedIncomplete: boolean): RemovedNames {
  const distinct = new Map<string, { text: string, purl: string, entry: RemovedComponent }>()
  for (const list of Array.isArray(lists) ? lists : []) {
    for (const raw of Array.isArray(list) ? list : []) {
      const entry = settledComponent(raw)
      const text = removedText(entry)
      const purl = entry.purl ?? ''
      // A cleaned field holds no U+0000, so it separates the two parts of the key.
      const key = text + '\u0000' + purl
      if (!distinct.has(key)) distinct.set(key, { text, purl, entry })
    }
  }
  const sorted = Array.from(distinct.values()).sort((a, b) =>
    a.text < b.text ? -1 : a.text > b.text ? 1 : a.purl < b.purl ? -1 : a.purl > b.purl ? 1 : 0)
  const components: RemovedComponent[] = []
  let bytes = 0
  for (const { entry } of sorted) {
    if (components.length >= REMOVED_NAMES_CAP) break
    const size = Buffer.byteLength(JSON.stringify(entry), 'utf8') + 1
    if (bytes + size > REMOVED_BYTES_CAP) break
    bytes += size
    components.push(entry)
  }
  return { components, truncated: components.length < sorted.length || inheritedIncomplete === true }
}

/**
 * FDAW-369 3.1: the names record of a merge row, for each of REMOVED_NAME_PROPERTIES present in
 * `counts` (the presence rule of recordMergeCounts): this merge's own list plus the property's list in
 * the meta of every input that is a rebom merge output (isRebomMergeOutput), settled. Inherited
 * incomplete when such an input counts the property above 0 and has no list for it, or a truncated one.
 * An input that is no merge output adds nothing: an upload's document or meta is never read as a list.
 * `rowMeta` is aligned with `inputs` by index; placeholders past its end have no meta.
 */
export function recordRemovedNames(counts: MergeCounts, own: Record<string, RemovedComponent[]>, inputs: any[],
  rowMeta: ReadonlyArray<MergeRowMeta | undefined>): Record<string, RemovedNames> {
  const out: Record<string, RemovedNames> = {}
  const inputList = Array.isArray(inputs) ? inputs : []
  const metaList = Array.isArray(rowMeta) ? rowMeta : []
  for (const property of REMOVED_NAME_PROPERTIES) {
    if (counts[property] === undefined) continue
    const lists: RemovedComponent[][] = [Array.isArray(own?.[property]) ? own[property] : []]
    let inheritedIncomplete = false
    for (let i = 0; i < inputList.length; i++) {
      const meta = metaList[i]
      if (!isRebomMergeOutput(meta)) continue
      const record: any = meta?.removedComponents?.[property]
      if (record && typeof record === 'object' && Array.isArray(record.components)) {
        lists.push(record.components)
        if (record.truncated === true) inheritedIncomplete = true
      } else if (countOf(inputList[i], property) > 0) {
        inheritedIncomplete = true
      }
    }
    out[property] = settleRemoved(lists, inheritedIncomplete)
  }
  return out
}

/** FDAW-369 3.1: BomMeta.removedComponents of a row's meta, in the order of REMOVED_NAME_PROPERTIES; null when it has none. */
export function removedComponentListsOf(meta: any): RemovedComponentList[] | null {
  const record = meta?.removedComponents
  if (!record || typeof record !== 'object') return null
  return REMOVED_NAME_PROPERTIES
    .filter(property => record[property] && typeof record[property] === 'object' && Array.isArray(record[property].components))
    .map(property => ({ property, components: record[property].components, truncated: record[property].truncated === true }))
}

export function establishPurl(origPurl: string | undefined, rebomOverride: RebomOptions): string {
  let purlStr = rebomOverride.purl
  if (!purlStr) {
    if (!rebomOverride.name || !rebomOverride.version || !rebomOverride.group) {
      logger.error({ rebomOverride }, "Missing required fields for PURL generation");
      throw new BomValidationError(
        `Missing required fields for PURL generation: name=${rebomOverride.name}, version=${rebomOverride.version}, group=${rebomOverride.group}`,
        {
          field: 'rebomOptions',
          constraint: 'name, version, and group are required for PURL generation',
          value: { name: rebomOverride.name, version: rebomOverride.version, group: rebomOverride.group }
        }
      );
    }
    
    let origPurlParsed: PackageURL | undefined = undefined
    if (origPurl) {
      try {
        origPurlParsed = PackageURL.fromString(origPurl)
      } catch (e: any) {
        throw new BomValidationError(
          e.message,
          {
            field: 'purl',
            value: origPurl,
            constraint: 'must be a valid Package URL'
          }
        );
      }
    }
    const type = (origPurlParsed && origPurlParsed.type && origPurlParsed.type !== "container" && origPurlParsed.type !== "application") ? origPurlParsed.type : 'generic'
    // Raw segments in, one encoding out: PackageURL.toString() percent-encodes the namespace
    // and the name, and fromString() above decodes them, so pre-encoding here would encode
    // twice (a space read %2520).
    const namespace = (origPurlParsed && (origPurlParsed.namespace || type === 'oci')) ? origPurlParsed.namespace : rebomOverride.group
    const name = (origPurlParsed && origPurlParsed.name && origPurlParsed.name !== 'app' && origPurlParsed.name !== '.') ? origPurlParsed.name : rebomOverride.name

    const version = rebomOverride.version
    const qualifiers = (origPurlParsed && origPurlParsed.qualifiers) ? origPurlParsed.qualifiers : {}
    if (rebomOverride.belongsTo) qualifiers.belongsTo = rebomOverride.belongsTo
    if (rebomOverride.hash) qualifiers.hash = rebomOverride.hash
    if (rebomOverride.tldOnly) qualifiers.tldOnly = 'true'
    if (rebomOverride.structure && rebomOverride.structure.toLowerCase() === HIERARCHICHAL.toLowerCase()) qualifiers.structure = HIERARCHICHAL
    try {
      const purl = new PackageURL(
        type,
        namespace,
        name,
        version,
        qualifiers,
        undefined
      )
      purlStr = purl.toString()
    } catch (e: any) {
      throw new BomValidationError(
        e.message,
        {
          field: 'purl',
          constraint: 'must be a valid Package URL',
          value: { type, namespace, name, version }
        }
      );
    }
  }
  // FDAW-472 3.2.2 (F-9): the stored root and the read override never carry a qualifier credential,
  // also when the purl is built from the original purl's qualifiers.
  return stripPurlQualifierCredentials(purlStr || '')
}

/**
 * True when a parsed purl segment is the raw value encoded one time too many: the segment as
 * parsed (decoded once) is not the raw value, and decoding it once more gives the raw value.
 */
function isDoubleEncodedSegment(parsed: string | undefined | null, raw: unknown): boolean {
  if (typeof raw !== 'string' || !raw || typeof parsed !== 'string' || parsed === raw) return false
  try {
    return decodeURIComponent(parsed) === raw
  } catch {
    return false
  }
}

/**
 * Repairs the root purl an upload stored before the purl fix (establishPurl percent-encoded
 * group and name before PackageURL encoded them again, so a space read %2520). The raw truth
 * sits beside the purl: augmentBomWithComponentContext writes `group` and `name` raw on
 * metadata.component. Each segment is judged on its own and rebuilt from the raw value; the
 * old string is then replaced wherever it references the root (purl, bom-ref, dependencies
 * ref and dependsOn). Idempotent, a no-op on a single-encoded root, and never throws: anything
 * it cannot read is returned as it came.
 */
export function repairDoubleEncodedRoot(bom: any): any {
  const root = bom?.metadata?.component
  const oldPurl = root?.purl
  if (!root || typeof oldPurl !== 'string' || !oldPurl) return bom
  try {
    const parsed = PackageURL.fromString(oldPurl)
    const namespaceDoubled = isDoubleEncodedSegment(parsed.namespace, root.group)
    const nameDoubled = isDoubleEncodedSegment(parsed.name, root.name)
    if (!namespaceDoubled && !nameDoubled) return bom
    const newPurl = new PackageURL(
      parsed.type,
      namespaceDoubled ? root.group : parsed.namespace,
      nameDoubled ? root.name : parsed.name,
      parsed.version,
      parsed.qualifiers,
      parsed.subpath
    ).toString()
    if (newPurl === oldPurl) return bom
    const swap = (ref: any) => (ref === oldPurl ? newPurl : ref)
    const component = { ...root, purl: newPurl }
    if (root['bom-ref'] === oldPurl) component['bom-ref'] = newPurl
    const repaired: any = { ...bom, metadata: { ...bom.metadata, component } }
    if (Array.isArray(bom.dependencies)) {
      repaired.dependencies = bom.dependencies.map((dep: any) => {
        if (!dep || typeof dep !== 'object') return dep
        const out = { ...dep, ref: swap(dep.ref) }
        if (Array.isArray(dep.dependsOn)) out.dependsOn = dep.dependsOn.map(swap)
        return out
      })
    }
    logger.debug({ oldPurl, newPurl }, 'repaired a double-encoded root purl')
    return repaired
  } catch (e: any) {
    logger.warn({ purl: oldPurl, err: e?.message }, 'root purl repair skipped')
    return bom
  }
}

export function computeRootDepIndex(bom: any): number {
  const rootComponentPurl: string = bom.metadata?.component?.["bom-ref"]
  if (!rootComponentPurl) {
    logger.error("No bom-ref found in metadata.component");
    return -1;
  }
  
  let rootdepIndex: number = bom.dependencies?.findIndex((dep: any) => {
    return dep.ref === rootComponentPurl
  })
  if (rootdepIndex < 0) {
    const decodedRootPurl = decodeURIComponent(rootComponentPurl)
    rootdepIndex = bom.dependencies?.findIndex((dep: any) => {
      return decodeURIComponent(dep.ref) === decodedRootPurl
    })
  }
  if (rootdepIndex < 0) {
    const versionStrippedRootComponentPurl = rootComponentPurl.split("@")[0]
    rootdepIndex = bom.dependencies?.findIndex((dep: any) => {
      return dep.ref === versionStrippedRootComponentPurl
    })
  }
  return rootdepIndex
}

/**
 * Augments a BOM's root component with release/component context.
 * Adds: name, version, group, purl, authors, supplier, timestamp; and on the root the supplier
 * ReARM names for the upload, the deliverable digest or the source commit where it carries none
 * (fillRootFromRecordMeta, SCORE-30).
 * 
 * This augmentation adds component metadata to the BOM's root component,
 * making it clear which release/component this BOM belongs to.
 * 
 * @param bom - Processed BOM (already sanitized, deduplicated, validated)
 * @param componentDetails - Release/component metadata (name, version, group, etc.)
 * @param lastUpdatedDate - Optional timestamp for metadata
 * @returns BOM with augmented root component
 */
export function augmentBomWithComponentContext(bom: any, componentDetails: RebomOptions, lastUpdatedDate?: string | Date): any {
  const newMetadata = { ...bom.metadata };
  const origPurl = (bom.metadata && bom.metadata.component && bom.metadata.component.purl) ? bom.metadata.component.purl : undefined;
  const newPurl = establishPurl(origPurl, componentDetails);
  logger.debug(`established purl: ${newPurl}`);

  // metadata.component.type is required by CycloneDX. Some scanners
  // emit a BOM with no metadata.component at all (or with one missing
  // the type field) — without this fallback those BOMs fail downstream
  // schema validation, e.g. Dependency-Track rejects with
  // `$.metadata.component.type: does not have a value in the
  // enumeration [...]`. Existing type wins; "application" is the
  // safest default for a release-level BOM (the BOM identifies a
  // component the org ships, not a library it consumes).
  const existingType = (bom.metadata && bom.metadata.component && bom.metadata.component.type) || undefined;
  newMetadata.component = {
    ...newMetadata.component,
    type: existingType || 'application',
    purl: newPurl,
    ['bom-ref']: newPurl,
    name: componentDetails.name,
    version: componentDetails.version,
    group: componentDetails.group
  };
  newMetadata['authors'] = [{ name: componentDetails.group }];
  newMetadata['supplier'] = { name: componentDetails.group };
  if (lastUpdatedDate) {
    newMetadata['timestamp'] = (new Date(lastUpdatedDate)).toISOString();
  }

  const rootdepIndex = computeRootDepIndex(bom);
  const dependenciesArray = Array.isArray(bom.dependencies) ? bom.dependencies : [];
  const newDependencies = [...dependenciesArray];
  if (rootdepIndex > -1) newDependencies[rootdepIndex]['ref'] = newPurl;

  // The root's supplier, deliverable digest or source commit from the facts the upload came
  // with (SCORE-30 ADR-4, ADR-12), where the generator wrote none.
  return fillRootFromRecordMeta({
    ...bom,
    metadata: newMetadata,
    dependencies: newDependencies
  }, componentDetails);
}

/**
 * @deprecated Use augmentBomWithComponentContext instead. This alias is kept for backward compatibility.
 */
export function overrideRootComponent(bom: any, rebomOverride: RebomOptions, lastUpdatedDate?: string | Date): any {
  return augmentBomWithComponentContext(bom, rebomOverride, lastUpdatedDate);
}

/**
 * The version for the rearm tool entry: the ReARM product version the deployment passes
 * (REARM_PRODUCT_VERSION, the chart's appVersion, which is also what the UI shows as the ReARM
 * version), trimmed, or undefined when the deployment passes none (unset or blank). No constant
 * stands in for it: the entry then names ReARM without a version, as the backend's tool entry
 * does (Utils.rearmProductVersion). rebom's own release is not used: the entry names ReARM, and
 * rebom's version is not one a reader can match to a ReARM release.
 */
export function rebomToolVersion(): string | undefined {
  const v = process.env.REARM_PRODUCT_VERSION?.trim();
  return v ? v : undefined;
}

/** The startup warning logged when the deployment passes no REARM_PRODUCT_VERSION. */
export const PRODUCT_VERSION_WARNING =
  'REARM_PRODUCT_VERSION is not set: SBOMs this service writes will name ReARM without a version. '
  + 'Set it to the ReARM version of this deployment (the Pro chart sets it from appVersion).';

/**
 * {@link PRODUCT_VERSION_WARNING} when {@link rebomToolVersion} has no value (variable unset or
 * blank), else undefined. Reads the environment on each call and logs nothing itself.
 */
export function productVersionWarning(): string | undefined {
  return rebomToolVersion() === undefined ? PRODUCT_VERSION_WARNING : undefined;
}

function isLegacyToolsSpec(specVersion?: string): boolean {
  const v = typeof specVersion === 'string' && specVersion ? specVersion : '1.4';
  return parseFloat(v.split('.').slice(0, 2).join('.')) < 1.5;
}

/**
 * ReARM's tool entry in the shape the BOM's spec version defines.
 *
 * 1.5 and later: a tool component. 1.4 and earlier: a legacy tool, which allows only vendor,
 * name, version, hashes and (from 1.4) externalReferences -- writing the component shape there
 * (group, supplier, licenses, ...) made every 1.4 document fail schema validation.
 */
export function createRebomToolObject(specVersion: string): any {
  // version only when the deployment names one: absent, never null or ""
  const version = rebomToolVersion();
  if (isLegacyToolsSpec(specVersion)) {
    const legacyTool: any = { vendor: "io.reliza", name: "rearm" };
    if (version !== undefined) legacyTool.version = version;
    if (specVersion === '1.4' || !specVersion) {
      legacyTool.externalReferences = [
        { url: "ssh://git@github.com/relizaio/rearm.git", type: "vcs" },
        { url: "https://rearmhq.com", type: "website" }
      ];
    }
    return legacyTool;
  }
  const rebomTool: any = {
    type: "application",
    name: "rearm",
    group: "io.reliza",
    ...(version !== undefined ? { version } : {}),
    supplier: { name: "Reliza Incorporated" },
    description: "The evidence store for your entire supply chain",
    licenses: [
      { license: { id: "AGPL-3.0-only" } }
    ],
    externalReferences: [
      { url: "ssh://git@github.com/relizaio/rearm.git", type: "vcs" },
      { url: "https://rearmhq.com", type: "website" }
    ]
  };
  if (specVersion === '1.6' || specVersion === '1.7') {
    rebomTool["authors"] = [{ name: "Reliza Incorporated", email: "info@reliza.io" }];
  } else {
    rebomTool["author"] = "Reliza Incorporated";
  }
  return rebomTool;
}

/** Whether a tool entry is ReARM's own: the io.reliza namespace (group, or a 1.4 vendor) under
 * the current name or the historic "rebom". */
export function isRearmToolEntry(tool: any): boolean {
  return !!tool && (tool.name === 'rearm' || tool.name === 'rebom')
    && (tool.group === 'io.reliza' || tool.vendor === 'io.reliza');
}

/**
 * Attaches rebom tool information to a BOM's metadata.
 * This marks the BOM as having been processed by rebom.
 *
 * An entry already present is REPLACED by the current one rather than kept: a stored BOM
 * processed by an older rebom carries that rebom's entry (before the version fix, one with no
 * version at all), and keeping it would serve the stale entry forever. Never more than one
 * ReARM entry results, so the call stays idempotent.
 *
 * Handles both CycloneDX formats:
 * - 1.4 and earlier: metadata.tools is an array
 * - 1.5 and later: metadata.tools is an object with components array
 *
 * @param finalBom - BOM to attach tool information to
 * @returns BOM with rebom tool information added
 */
export function attachRebomToolToBom(finalBom: any): any {
  const rebomTool = createRebomToolObject(finalBom.specVersion);

  // Determine spec version to handle format differences
  const specVersion = finalBom.specVersion || '1.4';
  const majorMinor = specVersion.split('.').slice(0, 2).join('.');
  const isLegacyFormat = parseFloat(majorMinor) < 1.5;
  if (!finalBom.metadata) {
    finalBom.metadata = {};
  }

  if (isLegacyFormat) {
    // CycloneDX 1.4 and earlier: tools is an array
    // Ensure it's an array (in case it was missing or incorrectly set as object)
    if (!Array.isArray(finalBom.metadata.tools)) {
      finalBom.metadata.tools = [];
    }
    finalBom.metadata.tools = finalBom.metadata.tools.filter((t: any) => !isRearmToolEntry(t));
    finalBom.metadata.tools.push(rebomTool);
  } else {
    // CycloneDX 1.5+: tools is an object with components array
    // Ensure it's an object (in case it was missing or incorrectly set as array)
    if (!finalBom.metadata.tools || Array.isArray(finalBom.metadata.tools)) {
      finalBom.metadata.tools = { components: [] };
    }
    if (!Array.isArray(finalBom.metadata.tools.components)) {
      finalBom.metadata.tools.components = [];
    }
    finalBom.metadata.tools.components = finalBom.metadata.tools.components.filter((t: any) => !isRearmToolEntry(t));
    finalBom.metadata.tools.components.push(rebomTool);
  }

  return finalBom;
}

/**
 * Marks the external reference that points a processed document back at the
 * document it was derived from. rebom writes it and rebom recognises it, so a
 * refresh replaces the entry it finds instead of appending a second one.
 */
export const PRODUCER_BOM_REFERENCE_COMMENT = 'Source document as uploaded by the producer';

function isProducerBomReference(ref: any): boolean {
  return !!ref && ref.type === 'bom' && ref.comment === PRODUCER_BOM_REFERENCE_COMMENT;
}

/**
 * A CycloneDX BOM-Link for one document: `urn:cdx:<serial>/<version>`.
 *
 * Returns null when there is no serial to point at. A link we cannot build
 * honestly is a link we do not write.
 */
export function bomLink(serialNumber?: string | null, version?: unknown): string | null {
  if (typeof serialNumber !== 'string' || !serialNumber) return null;
  const uuid = serialNumber.replace(/^urn:uuid:/, '');
  const parsed = parseInt(String(version ?? ''), 10);
  // CycloneDX treats an absent version as 1, and BOM-Link has no form without one.
  return `urn:cdx:${uuid}/${Number.isFinite(parsed) && parsed > 0 ? parsed : 1}`;
}

/** The producer link a document already carries, if rebom wrote one. */
export function producerBomLink(bom: any): string | null {
  const refs = bom?.externalReferences;
  if (!Array.isArray(refs)) return null;
  const ref = refs.find(isProducerBomReference);
  return typeof ref?.url === 'string' ? ref.url : null;
}

/**
 * Give a document rebom is about to push its own CycloneDX identity.
 *
 * serial + version is the identity of ONE CycloneDX document. rebom writes more
 * than one document per upload -- the producer's bytes, the augmented copy, and
 * a further copy for every enrichment run -- and until this existed they all
 * claimed the producer's identity. A BOM-Link to that identity was ambiguous, a
 * cached augmented copy was indistinguishable from a later enrichment of it, and
 * a verifier checking the augmented download against the producer's signature
 * failed on a document the producer never claimed.
 *
 * `version` is deliberately left alone: rearm-core reads the artifact's latest
 * version out of the processed document body, so a processed copy cannot carry a
 * version counter of its own. A fresh serial is spec-correct without one --
 * version is only meaningful within a serial.
 *
 * @param bom document about to be pushed
 * @param sourceLink BOM-Link of the document this one was derived from. Omit to
 *        derive it: the link the document already carries, else the document's
 *        own identity, which is the right answer on the first pass because the
 *        document still carries the producer's serial. Pass null to write no
 *        link, for a source that has no BOM-Link form (an SPDX upload).
 * @returns a new document; its `serialNumber` is the minted serial
 */
export function mintProcessedSerialNumber(bom: any, sourceLink?: string | null): any {
  if (!bom || typeof bom !== 'object') return bom;

  const link = sourceLink === undefined
    ? (producerBomLink(bom) ?? bomLink(bom.serialNumber, bom.version))
    : sourceLink;

  // Rebuilt rather than mutated: the caller's array may be shared with the raw
  // document, which is never ours to touch.
  const kept = Array.isArray(bom.externalReferences)
    ? bom.externalReferences.filter((ref: any) => !isProducerBomReference(ref))
    : [];
  const externalReferences = link
    ? [...kept, { type: 'bom', url: link, comment: PRODUCER_BOM_REFERENCE_COMMENT }]
    : kept;

  const minted: any = { ...bom, serialNumber: `urn:uuid:${uuidv4()}` };
  if (externalReferences.length || Array.isArray(bom.externalReferences)) {
    minted.externalReferences = externalReferences;
  }
  return minted;
}

/**
 * Fully augments a BOM with component context and rebom tool information.
 * This is a convenience function that combines augmentBomWithComponentContext
 * and attachRebomToolToBom in a single call.
 * 
 * Use this when preparing a BOM for storage that should include full augmentation.
 *
 * Deliberately does NOT mint a serialNumber. Augmentation is not what makes a
 * stored copy a different document from the producer's -- processing,
 * deduplication and the dependency fixes upstream of it already did that -- so
 * the identity is minted where the document is pushed (see
 * mintProcessedSerialNumber and its callers), not here. Tying the two together
 * would mean turning augmentation off silently republished a deduplicated
 * document under the producer's serial.
 * 
 * @param bom - Processed BOM (already sanitized, deduplicated, validated)
 * @param componentDetails - Release/component metadata (name, version, group, etc.)
 * @param lastUpdatedDate - Optional timestamp for metadata
 * @returns Fully augmented BOM ready for storage
 */
export function augmentBomForStorage(bom: any, componentDetails: RebomOptions, lastUpdatedDate?: string | Date): any {
  const augmentedBom = augmentBomWithComponentContext(bom, componentDetails, lastUpdatedDate);
  return attachRebomToolToBom(augmentedBom);
}

/**
 * Fix the narrow case where an upstream source (notably npm) emits a license
 * name like "CC BY-SA 4.0" inside `{expression: ...}` alongside the properly
 * resolved `{license: {id: "CC-BY-SA-4.0"}}`. The CycloneDX `licenses`
 * `oneOf` accepts an array of license-objects OR a single expression — never
 * a mix — so the BOM fails both branches.
 *
 * Convert any expression that resolves to a known SPDX id via fixupSpdxId
 * (retried with whitespace-to-dash for the npm variant) into a license
 * object, then drop an entry whose id, acknowledgement and bom-ref (the
 * latter two where the BOM's version defines them; see
 * LICENSE_DISTINGUISHING_FIELDS) repeat an earlier entry's. The rewritten
 * license object keeps the expression entry's fields that the CycloneDX
 * schema of the BOM's version
 * (`specVersion`) defines the same way on both objects, with a value that
 * schema accepts (`bom-ref` from 1.5, `acknowledgement` from 1.6; see
 * EXPRESSION_FIELDS_KEPT_ON_LICENSE), and drops the rest; with no version or
 * an unknown one it keeps none. We deliberately do NOT touch
 * compound expressions ("MIT OR Apache-2.0"), do NOT dedupe by `name`
 * (freeform — siblings may differ in url/text), and do NOT try to reconcile
 * mixed expression+license arrays beyond what dedupe-by-id resolves.
 * Anything ambiguous falls through to validation as before.
 */
/**
 * Fields a single-id expression keeps when normalizeLicenses rewrites it into a license object: the fields the
 * CycloneDX schema of the BOM's version defines, with the same definition, on both the expression entry and the
 * license object (TPF-55 architecture 3.2). 1.4 and older, an unknown version and no version keep none.
 */
const EXPRESSION_FIELDS_KEPT_ON_LICENSE = new Map<string, readonly string[]>([
  ['1.5', ['bom-ref']],
  ['1.6', ['acknowledgement', 'bom-ref']],
  ['1.7', ['acknowledgement', 'bom-ref']],
]);

/** A value the license object's schema accepts: refType is a non-empty string, the acknowledgement an enum value. */
function isKeepableLicenseField(field: string, value: unknown): boolean {
  if (field === 'bom-ref') return typeof value === 'string' && value.length > 0;
  if (field === 'acknowledgement') return value === 'declared' || value === 'concluded';
  return false;
}

export function normalizeLicenses(licenses: any, specVersion?: string): any[] | undefined {
  if (!Array.isArray(licenses) || licenses.length === 0) return licenses;

  const converted = licenses.map((entry: any) => {
    if (entry && typeof entry === 'object') {
      // A bare license expression that resolves to a single SPDX id -> {license:{id}}.
      if (typeof entry.expression === 'string') {
        const expr = entry.expression;
        const fixedId = CDXSpdx.fixupSpdxId(expr) ?? CDXSpdx.fixupSpdxId(expr.replace(/\s+/g, '-'));
        if (fixedId) {
          const license: any = { id: fixedId };
          const kept = typeof specVersion === 'string' ? EXPRESSION_FIELDS_KEPT_ON_LICENSE.get(specVersion) : undefined;
          for (const field of kept ?? []) {
            if (isKeepableLicenseField(field, entry[field])) license[field] = entry[field];
          }
          return { license };
        }
        return entry;
      }
      // license.id must be a recognized SPDX id — Dependency-Track strict-validates
      // it against the SPDX enum, so a non-SPDX value (e.g. "LGPL", "Apache 2.0", a
      // proprietary string) fails the whole BOM upload. Canonicalize the casing of a
      // valid id; otherwise move the value to the freeform name field (unconstrained,
      // always valid). Mirrors the backend CdxLicenseUtil emit-time guard.
      const lic = entry.license;
      if (lic && typeof lic === 'object' && typeof lic.id === 'string') {
        const fixedId = CDXSpdx.fixupSpdxId(lic.id);
        if (fixedId) {
          const { name, ...rest } = lic;   // drop a conflicting name; a valid id wins
          return { license: { ...rest, id: fixedId } };
        }
        const { id, ...rest } = lic;
        return { license: { ...rest, name: typeof lic.name === 'string' && lic.name ? lic.name : lic.id } };
      }
    }
    return entry;
  });

  const seen = new Set<string>();
  const out: any[] = [];
  for (const entry of converted) {
    if (typeof entry?.license?.id === 'string') {
      const key = licenseKey(entry, specVersion);
      if (seen.has(key)) continue;
      seen.add(key);
    }
    out.push(entry);
  }
  return out;
}

export function normalizeLicensesInBom(bom: any): any {
  if (!bom || typeof bom !== 'object') return bom;
  const specVersion = bom.specVersion;

  const walkComponents = (comps: any) => {
    if (!Array.isArray(comps)) return;
    for (const c of comps) {
      if (!c || typeof c !== 'object') continue;
      if (c.licenses) c.licenses = normalizeLicenses(c.licenses, specVersion);
      if (c.components) walkComponents(c.components);
    }
  };

  walkComponents(bom.components);
  walkComponents(bom.services);
  if (bom.metadata?.component) {
    if (bom.metadata.component.licenses) {
      bom.metadata.component.licenses = normalizeLicenses(bom.metadata.component.licenses, specVersion);
    }
    walkComponents(bom.metadata.component.components);
  }
  if (bom.metadata?.licenses) {
    bom.metadata.licenses = normalizeLicenses(bom.metadata.licenses, specVersion);
  }
  return bom;
}

/**
 * SCORE-40 ADR-6: settles the `licenses` arrays a fold left mixed, so the document passes the
 * CycloneDX 1.6 `oneOf` (a list of `license` objects, or exactly one `expression`). rearm-cli
 * merge-boms folds components of one purl survivor first: it appends the duplicate's `license`
 * entries to the survivor's list and drops the duplicate's `expression` entries, so a survivor
 * holding an expression ends up with a mixed array. Walks `metadata.component` and
 * `components[]` at every depth (not `services[]`). On an array of more than one entry that holds
 * an `expression` entry: when the first entry (the survivor's) is an expression, the array
 * becomes that one entry; otherwise its `expression` entries are removed and the `license`
 * entries stay in order. Every other value is left as it is, the same object. Changes the
 * document in place, logs each node it changed, and returns the number of nodes changed. The
 * arrays it meets are mixed (the CLI never appends an expression), so a settle always loses an
 * entry the kept list lacks and ADR-9 never withholds its line. Each expression a settle drops
 * is recorded on the node (SCORE-44 ADR-2); the pinned CLI never appends one, so that is a
 * hand-built node's case.
 */
export function settleLicenseFolds(bom: any): number {
  if (!bom || typeof bom !== 'object') return 0
  let count = 0
  const settle = (component: any) => {
    if (!component || typeof component !== 'object') return
    const licenses = component.licenses
    if (Array.isArray(licenses) && licenses.length > 1 && licenses.some(isExpressionEntry)) {
      const kept = isExpressionEntry(licenses[0]) ? [licenses[0]] : licenses.filter((entry: any) => !isExpressionEntry(entry))
      const dropped = licenses.filter((entry: any) => !kept.includes(entry))
      logger.info({ bomRef: component['bom-ref'], kept, dropped }, 'license fold settled: the survivor licenses stand')
      component.licenses = kept
      recordDroppedLicenses(component, droppedLicenseExpressions(kept, dropped))
      count++
    }
    if (Array.isArray(component.components)) component.components.forEach(settle)
  }
  settle(bom.metadata?.component)
  if (Array.isArray(bom.components)) bom.components.forEach(settle)
  if (count > 0) logger.info(`license fold settle: ${count} licenses arrays a fold left mixed settled`)
  return count
}

/**
 * One fold logListedLicenseDrops logged (SCORE-44 ADR-2), at every depth (FDAW-428): the survivor's
 * merge-boms key and bom-ref, the lists the line names, and the listed expressions the fold loses
 * (droppedLicenseExpressions over the normalised lists; may be empty, for a dropped NOASSERTION the
 * line still reports). `path` holds the merge-boms keys from the top-level node down to the node the
 * fold is on; `key` is its last entry, and a top-level drop has `path = [key]`.
 */
export interface ListedLicenseDrop {
  key: string
  path: string[]
  bomRef: any
  kept: any[]
  dropped: any[]
  expressions: string[]
}

/** The key rearm-cli merge-boms folds a component by: its purl, else its bom-ref, else none. */
function mergeBomsKey(component: any): string {
  if (typeof component?.purl === 'string' && component.purl !== '') return component.purl
  if (typeof component?.['bom-ref'] === 'string') return component['bom-ref']
  return ''
}

/**
 * A licence entry's key as rearm-cli merge-boms (26.10.15, SCORE-67 ADR-1) keys it in the licence
 * fold: licenseKey read as for 1.6 (an expression's text, else the id, else the name, each with the
 * acknowledgement and the licence bom-ref) whatever the document's specVersion, since the CLI reads
 * both fields from every entry; '' for an entry with no non-empty expression, id or name, which the
 * CLI ignores (never licenseKey's `json:` fallback).
 */
function mergeBomsLicenseKey(entry: any): string {
  if (isMergeBomsExpression(entry)) return licenseKey(entry, '1.6')
  const license = entry?.license
  if (isNonEmptyString(license?.id)) return licenseKey({ license }, '1.6')
  // an empty id reads as none in the CLI: key by the name
  if (isNonEmptyString(license?.name)) return licenseKey({ license: { ...license, id: undefined } }, '1.6')
  return ''
}

function isNonEmptyString(value: any): boolean {
  return typeof value === 'string' && value !== ''
}

/** An expression entry as merge-boms reads one: a non-empty `expression` (an empty one is no expression to the CLI). */
function isMergeBomsExpression(entry: any): boolean {
  return isNonEmptyString(entry?.expression)
}

/**
 * SCORE-68 ADR-3: one merge-boms licence fold of `folded` into `survivor`, on the tracked lists, as
 * rearm-cli 26.10.15 applies it (SCORE-67 ADR-1 to ADR-3), "absent" meaning no array or `[]`:
 * (1) the folded list absent: nothing; (2) the survivor's absent: it takes the folded list whole;
 * (3) an expression entry (a non-empty `expression`, as the CLI reads it) on either side: the survivor's list stands whole, and when the folded list
 * holds an entry whose mergeBomsLicenseKey the survivor's lacks (ids included) the line is logged and
 * the drop pushed; (4) otherwise the union by mergeBomsLicenseKey, the folded list's new keyed
 * entries appended in its order, nothing logged. Never writes to the inputs: a changed list is a new
 * array on the tracked survivor. `path` is the survivor's place (ListedLicenseDrop.path), at every
 * depth (FDAW-428).
 */
function trackMergeBomsFold(survivor: { bomRef: any, licenses: any }, folded: { bomRef: any, licenses: any }, path: string[], drops: ListedLicenseDrop[]): void {
  const listed = folded.licenses
  if (!Array.isArray(listed) || listed.length === 0) return
  if (!Array.isArray(survivor.licenses) || survivor.licenses.length === 0) {
    survivor.licenses = listed
    return
  }
  const kept: any[] = survivor.licenses
  if (kept.some(isMergeBomsExpression) || listed.some(isMergeBomsExpression)) {
    if (losesLicenseEntryBy(kept, listed, mergeBomsLicenseKey)) {
      logger.info({ bomRef: survivor.bomRef, kept, dropped: listed }, 'merge-boms will drop the listed expression: the survivor licenses stand')
      drops.push({
        key: path[path.length - 1],
        path,
        bomRef: survivor.bomRef,
        kept,
        dropped: listed,
        expressions: droppedLicenseExpressions(normalizeLicenses(kept), normalizeLicenses(listed))
      })
    }
    return
  }
  const seen = new Set(kept.map(mergeBomsLicenseKey).filter((k: string) => k !== ''))
  const added = listed.filter((entry: any) => {
    const k = mergeBomsLicenseKey(entry)
    if (k === '' || seen.has(k)) return false
    seen.add(k)
    return true
  })
  if (added.length > 0) survivor.licenses = [...kept, ...added]
}

/**
 * A node as logListedLicenseDrops tracks it through the folds (FDAW-428): its bom-ref and licences as
 * merge-boms holds them, and its nested components, read from the input on first use
 * (`children` undefined until then) and rebuilt by every carrying fold into the node.
 */
interface TrackedNode {
  bomRef: any
  licenses: any
  nested: any[] | undefined
  children: Map<string, TrackedNode> | undefined
}

function trackedNodeOf(component: any): TrackedNode {
  return {
    bomRef: component?.['bom-ref'],
    licenses: component?.licenses,
    nested: Array.isArray(component?.components) ? component.components : undefined,
    children: undefined
  }
}

/**
 * The nested entries of a tracked node in the order merge-boms reads them, each with its key; a
 * keyless entry (neither purl nor bom-ref) is left out, since it never folds and no path names it.
 */
function trackedChildrenOf(node: TrackedNode): [string, TrackedNode][] {
  if (node.children) return [...node.children.entries()]
  const out: [string, TrackedNode][] = []
  for (const component of node.nested ?? []) {
    if (!component || typeof component !== 'object') continue
    const key = mergeBomsKey(component)
    if (key !== '') out.push([key, trackedNodeOf(component)])
  }
  return out
}

/**
 * SCORE-40 ADR-8, re-aligned by SCORE-68 ADR-3 and, for nested components, by FDAW-428: logs, from
 * the inputs alone and before rearm-cli merge-boms runs under FLAT, the listed licences the CLI will
 * drop, at every depth, replaying rearm-cli 26.12.7 (SCORE-67 ADR-1 to ADR-3; FDAW-428 3.1, the
 * carry). The CLI keys every input's `metadata.component` in input order by purl else bom-ref (a
 * keyless root is dropped); the first root of a key survives and a later root of the key folds into
 * it. Then every input's top-level `components[]` in input order: a new key is placed, a taken key
 * folds into the holder, which survives; a keyless component is skipped. Each fold applies the licence
 * rule of trackMergeBomsFold: an absent or `[]` list on the folded side changes nothing, an absent or
 * `[]` survivor takes the folded list whole, an expression on either side keeps the survivor's list
 * whole, otherwise the union by licence key (id or name with acknowledgement and licence bom-ref).
 * A fold whose folded node holds nested components carries them (rearm-cli `foldInto`): the
 * survivor's nested list is rebuilt as `unionChildren` builds it, the survivor's entries then the
 * folded node's, the first of a key kept and a later one of the key folded into it by the same rule,
 * at every depth; a fold whose folded node holds none leaves the survivor's nested list as it is. A
 * carrying or nested fold gives a survivor without a bom-ref the folded node's. One info line per
 * fold beside an expression that loses an entry by that key (ids included; SCORE-40 ADR-9: nothing is
 * lost when every entry is already kept), with the survivor's bom-ref, its licences as the CLI holds
 * them at that fold, and the folded list. The CLI prints its own `merge-boms:` line for the same
 * loss; this one is kept because the record on the merged node (recordListedLicenseDrops, SCORE-44
 * ADR-2) needs the prediction. Walks with an explicit work list, in the CLI's order, never by
 * recursion (uploaded trees may be deep). Reads the inputs only and returns one ListedLicenseDrop per
 * line logged, with the path of its node.
 */
export function logListedLicenseDrops(bomObjects: any[]): ListedLicenseDrop[] {
  const drops: ListedLicenseDrop[] = []
  if (!Array.isArray(bomObjects)) return drops
  type Fold = { survivor: TrackedNode, folded: TrackedNode, path: string[], nested: boolean }
  // pending folds, the next one last: a fold's own nested folds run before the folds after it, as in the CLI
  const work: Fold[] = []
  const run = (first: Fold) => {
    work.push(first)
    while (work.length > 0) {
      const { survivor, folded, path, nested } = work.pop()!
      trackMergeBomsFold(survivor, folded, path, drops)
      const carrying = Array.isArray(folded.nested) && folded.nested.length > 0
      if ((carrying || nested) && !isNonEmptyString(survivor.bomRef) && isNonEmptyString(folded.bomRef)) survivor.bomRef = folded.bomRef
      if (!carrying) continue
      const united = new Map<string, TrackedNode>()
      const next: Fold[] = []
      for (const [key, child] of [...trackedChildrenOf(survivor), ...trackedChildrenOf(folded)]) {
        const kept = united.get(key)
        if (kept) next.push({ survivor: kept, folded: child, path: [...path, key], nested: true })
        else united.set(key, child)
      }
      survivor.children = united
      for (let i = next.length - 1; i >= 0; i--) work.push(next[i])
    }
  }
  const survivors = new Map<string, TrackedNode>()
  const place = (key: string, component: any) => {
    const entry = trackedNodeOf(component)
    const survivor = survivors.get(key)
    if (survivor) run({ survivor, folded: entry, path: [key], nested: false })
    else survivors.set(key, entry)
  }
  for (const bom of bomObjects) {
    const root = bom?.metadata?.component
    const key = mergeBomsKey(root)
    if (key !== '') place(key, root)
  }
  for (const bom of bomObjects) {
    if (!Array.isArray(bom?.components)) continue
    for (const component of bom.components) {
      const key = mergeBomsKey(component)
      if (key !== '') place(key, component)
    }
  }
  return drops
}

/**
 * SCORE-44 ADR-2 site 3: records on the merged document the listed expressions merge-boms dropped,
 * as logListedLicenseDrops predicted them from the inputs, at every depth (FDAW-428). merge-boms
 * writes every FLAT survivor as a top-level component, so each drop's node is found by its `path`:
 * the first top-level component of `path[0]` (never `metadata.component`, which the CLI writes
 * fresh, nor a nested copy of the key), then within its `components` the first of `path[1]`, and so
 * on (a drop without a path is read as `[key]`). Only the expressions the node's served `licenses`
 * lacks by key are recorded, so a CLI that kept one leaves no record; a path that does not resolve
 * logs one info line and records nothing. Returns the number of properties added.
 */
export function recordListedLicenseDrops(bom: any, drops: ListedLicenseDrop[]): number {
  if (!Array.isArray(drops) || drops.length === 0) return 0
  let count = 0
  for (const drop of drops) {
    if (drop.expressions.length === 0) continue
    const path = Array.isArray(drop.path) && drop.path.length > 0 ? drop.path : [drop.key]
    let node: any = undefined
    let level: any[] = Array.isArray(bom?.components) ? bom.components : []
    for (const key of path) {
      node = level.find((component: any) => component && typeof component === 'object' && mergeBomsKey(component) === key)
      if (!node) break
      level = Array.isArray(node.components) ? node.components : []
    }
    if (!node) {
      logger.info({ key: drop.key, expressions: drop.expressions }, 'merge-boms left no top-level component of the key: the dropped licence expression is not recorded')
      continue
    }
    const served = new Set((Array.isArray(node.licenses) ? node.licenses : []).map(licenseKey))
    count += recordDroppedLicenses(node, drop.expressions.filter((expression: string) => !served.has(licenseKey({ expression }))))
  }
  return count
}

function extractComponentIdentity(components: any[]): any[] {
  if (!components || !Array.isArray(components)) return []
  
  return components.map(comp => {
    const identity: any = {}
    
    if (comp.purl) identity.purl = comp.purl
    if (comp['bom-ref']) identity['bom-ref'] = comp['bom-ref']
    if (comp.name) identity.name = comp.name
    if (comp.version) identity.version = comp.version
    if (comp.group) identity.group = comp.group
    if (comp.type) identity.type = comp.type
    if (comp.hashes) identity.hashes = comp.hashes
    if (comp.licenses) identity.licenses = comp.licenses
    
    return identity
  })
}

export function computeBomDigest(bom: any): string {
  let bomForDigest: any = {}
  
  bomForDigest["components"] = extractComponentIdentity(bom["components"])
  bomForDigest["dependencies"] = bom["dependencies"] ? JSON.parse(JSON.stringify(bom["dependencies"])) : []
  
  const ROOT_PLACEHOLDER = '__ROOT_COMPONENT__'
  const rootComponentRef: string = bom.metadata?.component?.['bom-ref']
  
  const rootdepIndex = computeRootDepIndex(bom)
  if (rootdepIndex > -1) {
    bomForDigest["dependencies"][rootdepIndex]['ref'] = ROOT_PLACEHOLDER
  }

  // Build set of known component refs to detect self-referential dependency entries.
  // These are entries in dependencies whose ref is not in the components list
  // (e.g. the Maven JAR of the app itself: pkg:maven/io.reliza/rearm-pro-backend@26.04.x?type=jar)
  // which cdxgen adds for container image BOMs but does not include in the components array.
  const componentRefSet = new Set<string>(
    (bom["components"] || []).map((c: any) => c['bom-ref'] || c.purl || '').filter((r: string) => r !== '')
  )
  for (const dep of bomForDigest["dependencies"]) {
    if (dep.ref !== ROOT_PLACEHOLDER && !componentRefSet.has(dep.ref)) {
      // Self-referential entry: normalize by stripping the version from the purl
      // (version is the segment between @ and ? or end-of-string)
      dep.ref = dep.ref.replace(/@[^?#]*/, '')
    }
  }
  
  for (const dep of bomForDigest["dependencies"]) {
    if (dep.dependsOn && Array.isArray(dep.dependsOn)) {
      dep.dependsOn = dep.dependsOn
        .map((ref: string) => ref === rootComponentRef ? ROOT_PLACEHOLDER : ref)
        .sort()
    }
  }
  
  bomForDigest["dependencies"].sort((a: any, b: any) => 
    (a.ref || '').localeCompare(b.ref || '')
  )
  
  if (bomForDigest["components"]) {
    bomForDigest["components"].sort((a: any, b: any) => 
      (a['bom-ref'] || a.purl || '').localeCompare(b['bom-ref'] || b.purl || '')
    )
  }
 
  const canonBom = canonicalize(bomForDigest)
  return computeSha256Hash(canonBom)
}

function computeSha256Hash(obj: string): string {
  try {
    const hash = createHash('sha256');
    hash.update(obj);
    return hash.digest('hex');
  } catch (error) {
    throw new BomStorageError(
      `Failed to compute hash: ${error instanceof Error ? error.message : 'Unknown error'}`,
      error instanceof Error ? error : new Error(String(error)),
      { operation: 'computeDigest' }
    );
  }
}

/**
 * Enriches a CycloneDX BOM using rearm-cli bomutils enrich command.
 * Credentials are passed as parameters — resolved by the caller from DB or env vars.
 * 
 * @param bom - CycloneDX BOM to enrich
 * @param bearUri - BEAR service URI
 * @param bearApiKey - BEAR API key; handed to the CLI in its environment (REARM_BEARAPIKEY), never as an argument
 * @param skipPatterns - Optional skip patterns for enrichment
 * @param bomUuid - UUID of the BOM record (for logging)
 * @returns EnrichmentResult with success status and enriched BOM or error
 */
export async function enrichCycloneDxBom(
  bom: any,
  bearUri: string,
  bearApiKey: string,
  skipPatterns: string[] = [],
  bomUuid?: string
): Promise<EnrichmentResult> {
  let inputFile: string | null = null;
  let outputFile: string | null = null;

  try {
    logger.info({ serialNumber: bom.serialNumber, bomUuid }, 'Starting CycloneDX BOM enrichment using rearm-cli');

    // The key goes to the child in its environment only (REARM_BEARAPIKEY), never in its arguments.
    const childEnv = buildEnrichmentChildEnv(bearApiKey);

    inputFile = await createTempFile(bom);
    outputFile = await createTempFile({});
    logger.debug({ inputFile, outputFile }, 'Created temporary files for enrichment');

    const args = [
      'bomutils',
      'enrich',
      '--bearUri', bearUri,
      '-f', inputFile,
      '-o', outputFile
    ];
    
    // Built-in skip patterns (unresolvable purl types) merged with the
    // org-configured ones — see enrichmentSkipPatterns.ts for why.
    const patterns = effectiveSkipPatterns(skipPatterns);
    for (const pattern of patterns) {
      args.push('--skipPattern', pattern);
    }
    logger.debug({ skipPatterns: patterns }, 'Added skip patterns to enrichment command');

    logger.info('Running enrichment: rearm-cli bomutils enrich');
    const result = await shellExec('rearm', args, ENRICHMENT_TIMEOUT_MS, 'error', childEnv);
    logger.debug({ enrichmentOutputChars: result.length }, 'rearm-cli enrichment completed');

    const enrichedContent = await fs.promises.readFile(outputFile, 'utf8');
    const enrichedBom = JSON.parse(enrichedContent);
    logger.info({
      componentCount: enrichedBom?.components?.length || 0,
      serialNumber: enrichedBom?.serialNumber,
      bomUuid
    }, 'CycloneDX BOM enrichment successful');

    await Promise.all([
      deleteTempFile(inputFile),
      deleteTempFile(outputFile)
    ]);

    return { success: true, enrichedBom };

  } catch (error) {
    if (inputFile) await deleteTempFile(inputFile);
    if (outputFile) await deleteTempFile(outputFile);

    const errorMessage = boundFailureText(error instanceof Error ? error.message : String(error));
    const isTimeout = error instanceof ChildProcessError && error.kind === ChildFailureKind.TIMEOUT;
    
    logger.error({ 
      error: errorMessage, 
      serialNumber: bom.serialNumber, 
      bomUuid,
      isTimeout,
      timeoutMs: isTimeout ? ENRICHMENT_TIMEOUT_MS : undefined
    }, isTimeout ? 'CycloneDX BOM enrichment timed out' : 'CycloneDX BOM enrichment failed');
    
    return { success: false, error: errorMessage };
  }
}

/**
 * Checks if BEAR enrichment is configured by looking up the integration in the DB.
 *
 * ENRICHMENT_PENDING_IF_NOT_CONFIGURED=true forces this to true as well, mirroring
 * getInitialEnrichmentStatus: the flag means "treat enrichment as configured and
 * pending" for environments where BEAR will be wired up later. The synthetic
 * Dependency-Track gate then holds components back (they never enrich, so
 * enriched_at is never stamped) instead of shipping them un-enriched — letting the
 * gate be exercised before a real BEAR integration exists.
 */
export async function isEnrichmentConfigured(org: string): Promise<boolean> {
  if (process.env.ENRICHMENT_PENDING_IF_NOT_CONFIGURED === 'true') {
    return true;
  }
  const integration = await getBearIntegration(org);
  return integration.configured;
}

/**
 * Gets the initial enrichment status based on configuration.
 * Returns PENDING if BEAR is configured in DB.
 * If not configured, returns PENDING when ENRICHMENT_PENDING_IF_NOT_CONFIGURED=true
 * (useful for new environments where enrichment will be set up later).
 * Otherwise returns SKIPPED.
 */
export async function getInitialEnrichmentStatus(org: string): Promise<EnrichmentStatus> {
  const pendingIfNotConfigured = process.env.ENRICHMENT_PENDING_IF_NOT_CONFIGURED === 'true';
  if (pendingIfNotConfigured) {
    return EnrichmentStatus.PENDING;
  }
  return (await isEnrichmentConfigured(org)) ? EnrichmentStatus.PENDING : EnrichmentStatus.SKIPPED;
}

export async function computeBomDigestOnly(format: string, bom: any): Promise<string> {
  let cdxBom = bom;
  if (format === 'SPDX') {
    const result = await SpdxService.convertSpdxToCycloneDx(bom);
    if (!result.success || !result.convertedBom) {
      throw new BomConversionError(`SPDX to CycloneDX conversion failed: ${result.error}`);
    }
    cdxBom = result.convertedBom;
  }
  // FDAW-472 3.2.2: the ingest strip first (on the CycloneDX document; for SPDX, the converted one).
  // This probe still runs no processBomObj, so its digest can differ from the ingest digest.
  return computeBomDigest(stripCredentialsForIngest(cdxBom).bom);
}

export interface EnrichedBomProbeResult {
  status: EnrichmentStatus;
  enrichedBom?: string;
}

export async function computeEnrichedBomContent(format: string, bom: any, org: string): Promise<EnrichedBomProbeResult> {
  let cdxBom = bom;
  if (format === 'SPDX') {
    const convResult = await SpdxService.convertSpdxToCycloneDx(bom);
    if (!convResult.success || !convResult.convertedBom) {
      throw new BomConversionError(`SPDX to CycloneDX conversion failed: ${convResult.error}`);
    }
    cdxBom = convResult.convertedBom;
  }
  // FDAW-472 3.2.2: the ingest strip first, so BEAR never sees a credential and the result holds none.
  cdxBom = stripCredentialsForIngest(cdxBom).bom;
  const credentials = await getBearCredentials(org);
  if (!credentials) {
    return { status: EnrichmentStatus.SKIPPED };
  }
  const result = await enrichCycloneDxBom(cdxBom, credentials.bearUri, credentials.bearApiKey, credentials.skipPatterns);
  if (!result.success) {
    return { status: EnrichmentStatus.FAILED };
  }
  return { status: EnrichmentStatus.COMPLETED, enrichedBom: JSON.stringify(result.enrichedBom) };
}

export interface EnrichmentResult {
  success: boolean;
  enrichedBom?: any;
  error?: string;
}

/**
 * The producer's document identity for a row, as a BOM-Link.
 *
 * Read off the document when it already carries one -- every processed document
 * rebom has written since serials diverged does. A legacy row's processed copy
 * does not, but it still carries the producer's own serial, so for a CycloneDX
 * upload that document IS the answer. An SPDX upload has no CycloneDX document
 * to point at and gets no link rather than an invented one.
 */
export async function resolveProducerLink(bomUuid: string, bom: any): Promise<string | null> {
  const carried = producerBomLink(bom);
  if (carried) return carried;
  try {
    const row: any = (await BomRepository.bomById(bomUuid))?.[0];
    if (!row) return null;
    if (row.source_format === 'SPDX' || row.source_spdx_uuid) return null;
    return bomLink(row.meta?.serialNumber, row.meta?.bomVersion);
  } catch (error) {
    logger.warn({ bomUuid, error },
      'Could not resolve the producer BOM-Link; the enriched document will carry no source reference');
    return null;
  }
}

/**
 * Performs async BOM enrichment and updates the database record.
 * This function is meant to be called without await (fire-and-forget).
 * 
 * @param bomUuid - UUID of the BOM record to enrich
 * @param bom - The BOM content to enrich
 * @param org - Organization ID
 * @param existingCredentials - Pre-resolved credentials (skips DB lookup if provided)
 */
export async function enrichBomAsync(bomUuid: string, bom: any, org: string, existingCredentials?: { bearUri: string; bearApiKey: string; skipPatterns: string[] } | null): Promise<void> {
  const credentials = existingCredentials ?? await getBearCredentials(org);
  if (!credentials) {
    logger.debug({ bomUuid }, 'Enrichment not configured, skipping async enrichment');
    return;
  }

  // Defensive shim: an artifact uploaded *before* the addCycloneDxBom shim
  // deployed has its canonical OCI copy stored at an unsupported spec
  // (e.g. 1.7), and the enrichment scheduler re-queries FAILED rows every
  // cycle — without this line the BEAR call would fail "invalid
  // specification version" forever and the FAILED→retry→FAILED loop never
  // clears. Applying the shim here means one successful cycle rewrites the
  // canonical OCI copy at the supported spec, so the next scheduler run
  // sees a 1.6 BOM and the loop self-heals. No-op when the BOM is already
  // at a supported spec (covers new uploads that were shimmed on ingest).
  downgradeCycloneDxSpecIfNeeded(bom);

  // Perform enrichment
  const result = await enrichCycloneDxBom(bom, credentials.bearUri, credentials.bearApiKey, credentials.skipPatterns, bomUuid);
  
  if (!result.success) {
    // Enrichment failed (timeout or other error)
    await updateEnrichmentStatus(bomUuid, EnrichmentStatus.FAILED, result.error);
    return;
  }
  
  // Check if enrichment actually changed the BOM
  const wasEnriched = result.enrichedBom !== bom;
  
  // Reserve first. Without a sequence there is no tag to push to, and the only
  // tag available without one is the bare uuid -- which is the in-place
  // overwrite this whole change exists to remove. A run that cannot reserve
  // does not run: it is marked FAILED and the next cycle retries it.
  let sequence: number;
  try {
    sequence = await reserveEnrichmentRun(bomUuid, 'scheduler');
  } catch (error) {
    const errorMessage = error instanceof Error ? error.message : String(error);
    logger.error({ bomUuid, error: errorMessage }, 'Could not reserve an enrichment sequence; skipping the run');
    await updateEnrichmentStatus(bomUuid, EnrichmentStatus.FAILED,
      `Could not reserve an enrichment sequence: ${errorMessage}`);
    return;
  }

  if (wasEnriched) {
    // A NEW tag every time. Overwriting the bytes at <uuid> is what let a
    // reader validate fresh bytes against the digest it had already read.
    try {
      const repositoryName = getMonthlyRepositoryName();
      const tag = enrichmentTag(bomUuid, sequence);

      // A new tag holds a new document, and a new document gets a new identity
      // -- otherwise the second enrichment reintroduces the ambiguity the first
      // one resolved. Resolved off the pre-enrichment document, which is what
      // the row currently points at, so a BEAR run that drops the reference
      // cannot lose the provenance.
      const enrichedBom = mintProcessedSerialNumber(result.enrichedBom,
        await resolveProducerLink(bomUuid, bom));
      const pushResult = await pushToOci(tag, enrichedBom, repositoryName);

      // Validate repository name was set
      validateOciPushResult(pushResult, 'enrichment', bomUuid);

      // Pointer and history move together, in one write: a crash between them
      // would leave the row pointing at -e<n> while its entry still read
      // RUNNING, breaking the invariant that the pointer is the last COMPLETED
      // entry -- which is the thing retention will read.
      await updateEnrichmentStatusWithBom(bomUuid, EnrichmentStatus.COMPLETED, pushResult,
        pushResult.ociRepositoryName, tag, sequence, enrichedBom.serialNumber);

      logger.info({ 
        bomUuid, 
        serialNumber: enrichedBom.serialNumber,
        producerSerialNumber: bom.serialNumber,
        tag,
        repositoryName: pushResult.ociRepositoryName
      }, 'Async BOM enrichment completed successfully');
    } catch (error) {
      const errorMessage = error instanceof Error ? error.message : String(error);
      logger.error({ bomUuid, error: errorMessage }, 'Failed to push enriched BOM to OCI');
      await updateEnrichmentStatus(bomUuid, EnrichmentStatus.FAILED, errorMessage);
      // A failed run closes its own entry and moves no pointer.
      await closeEnrichmentRun(bomUuid, sequence, { status: 'FAILED', error: errorMessage });
    }
  } else {
    logger.info({ bomUuid, serialNumber: bom.serialNumber }, 'BOM enrichment skipped - no enrichment needed');
    await updateEnrichmentStatus(bomUuid, EnrichmentStatus.COMPLETED);
    // Completed, pushed nothing: the entry has no tag, which is the difference
    // between "ran and changed nothing" and "never ran". No pointer to move.
    await closeEnrichmentRun(bomUuid, sequence, { status: 'COMPLETED', error: null });
  }
}

/**
 * Reserve the next enrichment sequence for a row, appending its RUNNING entry.
 *
 * The sequence has to exist before the push, because it names the tag the bytes
 * go to. Two schedulers reserving at once must not mint the same tag, so the
 * number is read and written inside one UPDATE: postgres serialises the two
 * statements on the row and the second sees the first's entry. A reservation
 * that never completes stays as a RUNNING entry, which is the honest record of
 * a run that died mid-flight.
 *
 * Legacy rows get entry 0 synthesised here from the fields they already carry,
 * so the history explains every artifact the row has ever pointed at rather
 * than starting mid-story.
 */
/** A run that has not reported back in this long is not coming back. */
const ABANDON_RUNNING_AFTER = '6 hours';

/**
 * Mark runs that started and never reported back, across the table.
 *
 * Swept by the enrichment scheduler rather than at reservation time. Ageing at
 * reservation only ever tidied rows that get ANOTHER run, which are the rows
 * that need it least -- a row whose single run died never reserves again, and
 * its entry would have stayed RUNNING for ever. It is also not the reservation's
 * job: that statement's correctness argument is narrow enough without carrying
 * housekeeping beside it.
 *
 * Bounded by LIMIT so one cycle cannot turn into a long write, and idempotent,
 * so whatever is left over is picked up next time. Six hours rather than minutes
 * because two schedulers working the same row at once is a legitimate state: a
 * run is only abandoned when no plausible reading has it still alive.
 */
export async function abandonStaleEnrichmentRuns(limit = 200): Promise<number> {
  const staleEntry = `
    SELECT 1 FROM jsonb_array_elements(b.meta->'enrichments') e
    WHERE e->>'status' = 'RUNNING'
      AND (e->>'startedAt')::timestamptz < NOW() - INTERVAL '${ABANDON_RUNNING_AFTER}'`;
  const queryText = `
    WITH stale AS (
      SELECT b.uuid
      FROM rebom.boms b
      WHERE jsonb_typeof(b.meta->'enrichments') = 'array'
        AND EXISTS (${staleEntry})
      LIMIT $1
    )
    UPDATE rebom.boms b
    SET meta = jsonb_set(b.meta, '{enrichments}', (
          SELECT jsonb_agg(
            CASE WHEN e->>'status' = 'RUNNING'
                  AND (e->>'startedAt')::timestamptz < NOW() - INTERVAL '${ABANDON_RUNNING_AFTER}'
                 THEN e || jsonb_build_object('status', 'ABANDONED',
                        'error', 'run did not report back within ${ABANDON_RUNNING_AFTER}')
                 ELSE e END)
          FROM jsonb_array_elements(b.meta->'enrichments') e)),
        last_updated_date = NOW()
    FROM stale
    WHERE b.uuid = stale.uuid
  `;
  try {
    const res = await runQuery(queryText, [limit]);
    const count = res.rowCount || 0;
    if (count) {
      logger.warn({ rows: count },
        'Marked enrichment runs abandoned: they started and never reported back');
    }
    return count;
  } catch (error) {
    logger.error({ error }, 'Could not age out stale enrichment runs');
    return 0;
  }
}

export async function reserveEnrichmentRun(
  bomUuid: string,
  source: 'scheduler' | 'on-upload' | 'manual'
): Promise<number> {
  // One statement, and every expression in it reads the TARGET row's own
  // columns. That is what makes it safe under concurrency, and it is a narrow
  // property worth stating: under READ COMMITTED, when a concurrent statement
  // has updated the target row, Postgres re-evaluates the command against the
  // NEW version of that row -- but only for the target. Rows pulled in by any
  // other scan in the same statement, including a CTE or a self-join over this
  // same table, keep the snapshot they were read with. An earlier version of
  // this query computed the run list in a CTE for readability, which meant two
  // schedulers reserving at once both read the pre-update list, both minted the
  // same sequence, and the second write dropped the first's entry -- exactly
  // the collision the reservation exists to prevent.
  //
  // So the CASE is inlined twice rather than named once. The duplication is the
  // price of correctness here; do not refactor it into a CTE.
  const runsExpr = `
    CASE
      WHEN jsonb_typeof(meta->'enrichments') = 'array' THEN meta->'enrichments'
      ELSE jsonb_build_array(jsonb_strip_nulls(jsonb_build_object(
             'sequence', 0,
             'tag', COALESCE(meta->>'processedTag', uuid::text),
             'repository', bom->>'ociRepositoryName',
             'digest', meta->>'processedFileDigest',
             'size', meta->'processedFileSize',
             -- Absent on a row uploaded before processed documents carried
             -- their own identity, and stripped rather than written as null:
             -- on those rows the upload's serial is the producer's, and it is
             -- already in meta.serialNumber.
             'serialNumber', meta->>'processedSerialNumber',
             'status', 'COMPLETED',
             'source', 'on-upload')))
    END`;
  const queryText = `
    UPDATE rebom.boms
    SET meta = jsonb_set(meta, '{enrichments}',
          (${runsExpr}) || jsonb_build_object(
            'sequence', jsonb_array_length(${runsExpr}),
            -- The tag is written NOW, not at close. A run that dies after its
            -- push has still created an artifact, and if its name only appeared
            -- on completion nothing would know that artifact exists -- which is
            -- a hole in the one thing this history is for. Built from the same
            -- length as the sequence so the two cannot disagree.
            'tag', $1::text || '-e' || jsonb_array_length(${runsExpr})::text,
            'status', 'RUNNING',
            'startedAt', $2::text,
            'source', $3::text,
            'enricherVersion', $4::text)),
        last_updated_date = NOW()
    WHERE uuid = $1
    RETURNING jsonb_array_length(meta->'enrichments') - 1 AS sequence
  `;
  const res = await runQuery(queryText, [bomUuid, new Date().toISOString(), source, ENRICHER_VERSION]);
  const sequence = res.rows[0]?.sequence;
  if (typeof sequence !== 'number') {
    throw new BomStorageError('Enrichment sequence reservation returned no sequence', undefined,
      { bomId: bomUuid, operation: 'reserveEnrichmentRun' });
  }
  return sequence;
}

/** Close the reserved entry, whatever happened, without touching the pointer. */
async function closeEnrichmentRun(
  bomUuid: string,
  sequence: number,
  fields: Record<string, unknown>
): Promise<void> {
  const queryText = `
    UPDATE rebom.boms
    SET meta = jsonb_set(meta, ARRAY['enrichments', $2::text],
          COALESCE(meta->'enrichments'->$3::int, '{}'::jsonb) || $4::jsonb),
        last_updated_date = NOW()
    WHERE uuid = $1 AND jsonb_typeof(meta->'enrichments') = 'array'
  `;
  try {
    await runQuery(queryText, [bomUuid, String(sequence), sequence,
      JSON.stringify({ completedAt: new Date().toISOString(), ...fields })]);
  } catch (error) {
    logger.error({ bomUuid, sequence, error }, 'Failed to close the enrichment run entry');
  }
}

/** The tag an enrichment run writes to. Never the bare uuid: that artifact is somebody's current. */
function enrichmentTag(bomUuid: string, sequence: number): string {
  return `${bomUuid}-e${sequence}`;
}

async function updateEnrichmentStatus(
  bomUuid: string, 
  status: EnrichmentStatus, 
  errorMessage?: string
): Promise<void> {
  try {
    const queryText = `
      UPDATE rebom.boms 
      SET meta = jsonb_set(
        jsonb_set(
          jsonb_set(meta, '{enrichmentStatus}', $2::jsonb),
          '{enrichmentTimestamp}', $3::jsonb
        ),
        '{enrichmentError}', $4::jsonb
      ),
      last_updated_date = NOW()
      WHERE uuid = $1
    `;
    
    await runQuery(queryText, [
      bomUuid,
      JSON.stringify(status),
      JSON.stringify(new Date().toISOString()),
      JSON.stringify(errorMessage ? (boundFailureText(errorMessage) || null) : null)
    ]);
  } catch (error) {
    logger.error({ bomUuid, status, error }, 'Failed to update enrichment status');
  }
}

export interface EnrichmentTriggerResult {
  triggered: boolean;
  message?: string;
  bomUuid?: string;
}

/**
 * Triggers enrichment for a BOM if conditions are met:
 * 1. enrichmentStatus is FAILED, SKIPPED, or null/undefined
 * 2. enrichmentStatus is PENDING but more time than timeout + grace period has passed since creation
 * 3. If force=true, also triggers on COMPLETED status (for API calls)
 * 
 * @param id - UUID or serial number of the BOM
 * @param org - Organization ID
 * @param force - If true, triggers enrichment even if status is COMPLETED (default: false)
 * @returns EnrichmentTriggerResult indicating if enrichment was triggered
 */
export async function triggerEnrichment(id: string, org: string, force: boolean = false): Promise<EnrichmentTriggerResult> {
  logger.info({ id, org, force }, 'triggerEnrichment called');
  
  const credentials = await getBearCredentials(org);
  if (!credentials) {
    return { triggered: false, message: 'Enrichment not configured (no BEAR integration found in DB or env vars)' };
  }
  
  // Find BOM by UUID or serial number
  let bomResults = await BomRepository.bomById(id);
  if (!bomResults || bomResults.length === 0) {
    bomResults = await BomRepository.bomBySerialNumber(id, org);
  }
  
  if (!bomResults || bomResults.length === 0) {
    return { triggered: false, message: `BOM not found: ${id}` };
  }
  
  const bomRecord = bomResults[0];
  const enrichmentStatus = bomRecord.meta?.enrichmentStatus;
  const createdDate = new Date(bomRecord.created_date);
  const now = new Date();
  const timeSinceCreation = now.getTime() - createdDate.getTime();
  const staleThreshold = ENRICHMENT_TIMEOUT_MS + ENRICHMENT_GRACE_PERIOD_MS;
  
  // Check if enrichment should be triggered
  let shouldTrigger = false;
  let reason = '';
  
  if (!enrichmentStatus || enrichmentStatus === EnrichmentStatus.FAILED || enrichmentStatus === EnrichmentStatus.SKIPPED) {
    shouldTrigger = true;
    reason = `Status is ${enrichmentStatus || 'null'}`;
  } else if (enrichmentStatus === EnrichmentStatus.PENDING && timeSinceCreation > staleThreshold) {
    shouldTrigger = true;
    reason = `Status is PENDING and ${Math.round(timeSinceCreation / 1000)}s elapsed (threshold: ${Math.round(staleThreshold / 1000)}s)`;
  } else if (enrichmentStatus === EnrichmentStatus.PENDING) {
    return { 
      triggered: false, 
      message: `Enrichment already pending (${Math.round(timeSinceCreation / 1000)}s elapsed, threshold: ${Math.round(staleThreshold / 1000)}s)`,
      bomUuid: bomRecord.uuid 
    };
  } else if (enrichmentStatus === EnrichmentStatus.COMPLETED) {
    if (force) {
      shouldTrigger = true;
      reason = 'Force re-enrichment requested (status was COMPLETED)';
    } else {
      return { triggered: false, message: 'Enrichment already completed', bomUuid: bomRecord.uuid };
    }
  }
  
  if (!shouldTrigger) {
    return { triggered: false, message: 'Enrichment conditions not met', bomUuid: bomRecord.uuid };
  }
  
  logger.info({ bomUuid: bomRecord.uuid, reason, force }, 'Triggering enrichment');
  
  // For forced re-enrichment, we need to re-process from raw artifacts
  if (force) {
    reprocessAndEnrichAsync(bomRecord, org, credentials).catch(err => {
      logger.error({ err, bomUuid: bomRecord.uuid }, 'Forced re-enrichment failed');
    });
  } else {
    // Normal enrichment - fetch current augmented BOM. Race-tolerant: a manual
    // trigger's most likely collision is ANOTHER enrichment finishing its push
    // just before its row update lands.
    const bomContent = await fetchProcessedBomWithRetry(bomRecord);
    enrichBomAsync(bomRecord.uuid, bomContent, org).catch(err => {
      logger.error({ err, bomUuid: bomRecord.uuid }, 'Async enrichment trigger failed');
    });
  }
  
  return { triggered: true, message: reason, bomUuid: bomRecord.uuid };
}

/**
 * Re-processes a BOM from raw artifacts and performs enrichment.
 * For CycloneDX: pulls raw artifact (uuid-raw), re-augments, then enriches.
 * For SPDX: pulls raw SPDX, re-converts, re-augments, then enriches.
 * Only pushes the final enriched artifact.
 */
async function reprocessAndEnrichAsync(bomRecord: BomRecord, org: string, credentials?: { bearUri: string; bearApiKey: string; skipPatterns: string[] }): Promise<void> {
  const bomUuid = bomRecord.uuid;
  const sourceFormat = bomRecord.source_format;
  const sourceSpdxUuid = bomRecord.source_spdx_uuid;
  
  logger.info({ bomUuid, sourceFormat, sourceSpdxUuid }, 'Starting forced re-enrichment from raw artifacts');
  
  try {
    let bomToEnrich: any;
    
    if (sourceFormat === 'SPDX' && sourceSpdxUuid) {
      // SPDX-sourced BOM - fetch raw SPDX and re-convert
      bomToEnrich = await reprocessSpdxBom(bomRecord, sourceSpdxUuid, org);
    } else {
      // CycloneDX BOM - fetch raw and re-augment
      bomToEnrich = await reprocessCycloneDxBom(bomRecord);
    }
    
    if (!bomToEnrich) {
      await updateEnrichmentStatus(bomUuid, EnrichmentStatus.FAILED, 'Failed to reprocess raw artifact');
      return;
    }
    
    // Now perform enrichment - resolve credentials if not passed
    const creds = credentials || await getBearCredentials(org);
    if (!creds) {
      await updateEnrichmentStatus(bomUuid, EnrichmentStatus.FAILED, 'No BEAR credentials available');
      return;
    }
    const result = await enrichCycloneDxBom(bomToEnrich, creds.bearUri, creds.bearApiKey, creds.skipPatterns, bomUuid);
    
    if (!result.success) {
      await updateEnrichmentStatus(bomUuid, EnrichmentStatus.FAILED, result.error);
      return;
    }
    
    // Push only the final enriched BOM, to its own tag in the current month's
    // repository. The artifact the row points at right now is left alone.
    const repositoryName = getMonthlyRepositoryName();
    // Same rule as the scheduler path: no sequence, no run. The catch below
    // marks it FAILED -- it never falls back to overwriting the bare uuid.
    const sequence = await reserveEnrichmentRun(bomUuid, 'manual');
    const tag = enrichmentTag(bomUuid, sequence);

    // Its own identity, same as every other pushed document. The source link is
    // taken from the row rather than derived: this path rebuilt the document
    // from the raw artifact, and for an SPDX upload that artifact is SPDX --
    // there is no CycloneDX document to link to.
    const enrichedBom = mintProcessedSerialNumber(result.enrichedBom,
      (sourceFormat === 'SPDX' || sourceSpdxUuid)
        ? null
        : bomLink(bomRecord.meta?.serialNumber, bomRecord.meta?.bomVersion));

    let pushResult;
    try {
      pushResult = await pushToOci(tag, enrichedBom, repositoryName);
    } catch (error) {
      await closeEnrichmentRun(bomUuid, sequence, {
        status: 'FAILED', error: error instanceof Error ? error.message : String(error) });
      throw error;
    }

    // Validate repository name was set
    if (!pushResult.ociRepositoryName) {
      throw new OciStorageError('Re-enrichment OCI push succeeded but repository name is missing', 'push', bomUuid);
    }
    
    // Pointer and history in one write; see the scheduler path. If it throws,
    // the artifact exists and the row still points elsewhere: close the entry
    // FAILED so the history says so, and let the outer catch mark the run.
    try {
      await updateEnrichmentStatusWithBom(bomUuid, EnrichmentStatus.COMPLETED, pushResult,
        pushResult.ociRepositoryName, tag, sequence, enrichedBom.serialNumber);
    } catch (error) {
      await closeEnrichmentRun(bomUuid, sequence, {
        status: 'FAILED', error: error instanceof Error ? error.message : String(error) });
      throw error;
    }
    
    logger.info({ bomUuid, tag, serialNumber: enrichedBom.serialNumber },
      'Forced re-enrichment completed successfully');
    
  } catch (error) {
    const errorMessage = error instanceof Error ? error.message : String(error);
    logger.error({ bomUuid, error: errorMessage }, 'Forced re-enrichment failed');
    await updateEnrichmentStatus(bomUuid, EnrichmentStatus.FAILED, errorMessage);
  }
}

/**
 * Reprocesses a CycloneDX BOM from its raw artifact.
 * Fetches uuid-raw, applies augmentation, returns BOM ready for enrichment.
 */
export async function reprocessCycloneDxBom(bomRecord: BomRecord): Promise<any | null> {
  try {
    let rawBom = await resolveAndFetchRawBom(bomRecord);

    // Apply the same 1.7→1.6 downgrade shim that addCycloneDxBom uses on
    // ingest. Forced re-enrichment is the recovery path for artifacts that
    // were uploaded *before* the shim deployed and got stuck in the
    // FAILED-enrichment loop because their canonical copy is still 1.7.
    // Mutating in place is safe — `rawBom` was just fetched fresh from OCI.
    downgradeCycloneDxSpecIfNeeded(rawBom);

    // The raw copy is the uploaded document by contract, uploaded stamps included: a row rebom did
    // not merge is re-stored without them, as at ingest (SCORE-60 ADR-9 (f)).
    if (!isRebomMergeOutput(bomRecord.meta)) {
      const stripped = stripReleaseNodeStamps(rawBom);
      if (stripped.count > 0) logger.debug({ bomUuid: bomRecord.uuid, removed: stripped.count }, 'Removed rebom node stamps from a re-processed upload');
      rawBom = stripped.bom;
    }

    // FDAW-472 3.2.2: the raw copy keeps the upload's credentials; the rebuilt copy does not.
    rawBom = stripCredentialsForIngest(rawBom).bom;

    // Re-augment the BOM with component context
    const rebomOptions = bomRecord.meta;
    const augmentedBom = augmentBomForStorage(rawBom, rebomOptions, new Date());

    logger.debug({ bomUuid: bomRecord.uuid }, 'CycloneDX BOM reprocessed (augmented)');
    return augmentedBom;
    
  } catch (error) {
    logger.error({ 
      bomUuid: bomRecord.uuid, 
      error: error instanceof Error ? error.message : String(error) 
    }, 'Failed to fetch/reprocess raw CycloneDX BOM');
    return null;
  }
}

/**
 * Reprocesses an SPDX-sourced BOM from its raw SPDX artifact.
 * Fetches raw SPDX, re-converts to CycloneDX, returns BOM ready for enrichment.
 */
export async function reprocessSpdxBom(bomRecord: BomRecord, spdxUuid: string, org: string): Promise<any | null> {
  try {
    logger.debug({ spdxUuid, bomUuid: bomRecord.uuid }, 'Fetching raw SPDX BOM for reprocessing');
    
    // Fetch the SPDX record to get OCI reference
    const spdxRecord = await SpdxRepository.findSpdxBomById(spdxUuid, org);
    if (!spdxRecord || !spdxRecord.oci_response) {
      logger.error({ spdxUuid }, 'SPDX record not found or missing OCI response');
      return null;
    }
    
    // Fetch raw SPDX content from OCI
    const fetchId = spdxRecord.oci_response.ociResponse?.digest || spdxRecord.uuid;
    const spdxRepositoryName = extractRepositoryNameFromSpdxOciResponse(spdxRecord.oci_response);
    // Use file_sha256 field as authoritative source for SPDX digest validation
    const spdxDigest = spdxRecord.file_sha256;
    const spdxContent = await fetchFromOci(fetchId, spdxRepositoryName, spdxDigest);
    
    // Re-convert SPDX to CycloneDX
    const conversionResult = await SpdxService.convertSpdxToCycloneDx(spdxContent);
    if (!conversionResult.success) {
      logger.error({ spdxUuid, error: conversionResult.error }, 'SPDX re-conversion failed');
      return null;
    }
    
    logger.debug({ bomUuid: bomRecord.uuid }, 'SPDX BOM reprocessed (converted to CycloneDX)');
    // FDAW-472 3.2.2: the retained SPDX file keeps the upload's credentials; the rebuilt copy does not.
    return stripCredentialsForIngest(conversionResult.convertedBom).bom;
    
  } catch (error) {
    logger.error({ 
      spdxUuid, 
      bomUuid: bomRecord.uuid, 
      error: error instanceof Error ? error.message : String(error) 
    }, 'Failed to fetch/reprocess raw SPDX BOM');
    return null;
  }
}

/**
 * Move the row onto the artifact this run produced: pointer, digest, size,
 * repository, serial AND the run's history entry, in one statement.
 *
 * The history entry is closed here rather than in a following write because the
 * two have to agree. A crash between them would leave processedTag at
 * <uuid>-e<n> with that entry still RUNNING, and the invariant retention will
 * read -- the pointer is the last COMPLETED entry -- would be quietly false.
 */
export async function updateEnrichmentStatusWithBom(
  bomUuid: string,
  status: EnrichmentStatus,
  oasResponse: any,
  repositoryName?: string,
  processedTag?: string,
  sequence?: number,
  processedSerialNumber?: string
): Promise<void> {
  try {
    // Update enrichment status in meta and repository name in bom field
    // Repository name is stored in bom.ociRepositoryName (OASResponse), not in meta
    // This ensures extractRepositoryNameFromBom() can find it correctly
    
    // If repository name is provided, update it in the OASResponse
    let updatedOasResponse = oasResponse;
    if (repositoryName) {
      updatedOasResponse = {
        ...oasResponse,
        ociRepositoryName: repositoryName
      };
    }
    
    const queryText = `
      UPDATE rebom.boms 
      SET 
        bom = $2,
        meta = jsonb_set(
                 jsonb_set(
                   jsonb_set(
                     jsonb_set(
                       jsonb_set(
                         jsonb_set(
                           jsonb_set(meta, '{enrichmentStatus}', $3::jsonb),
                           '{enrichmentTimestamp}', $4::jsonb),
                         '{enrichmentError}', $5::jsonb),
                       '{processedFileDigest}', $6::jsonb),
                     '{processedFileSize}', $7::jsonb),
                   '{processedTag}', $8::jsonb),
                 '{processedSerialNumber}', $9::jsonb),
        last_updated_date = NOW()
      WHERE uuid = $1
    `;
    // With a sequence, the same statement also closes that run's entry, so the
    // pointer and the history it summarises can never disagree.
    const closingQueryText = `
      UPDATE rebom.boms
      SET 
        bom = $2,
        meta = jsonb_set(
                 jsonb_set(
                   jsonb_set(
                     jsonb_set(
                       jsonb_set(
                         jsonb_set(
                           jsonb_set(
                             jsonb_set(meta, '{enrichmentStatus}', $3::jsonb),
                             '{enrichmentTimestamp}', $4::jsonb),
                           '{enrichmentError}', $5::jsonb),
                         '{processedFileDigest}', $6::jsonb),
                       '{processedFileSize}', $7::jsonb),
                     '{processedTag}', $8::jsonb),
                   '{processedSerialNumber}', $9::jsonb),
                 ARRAY['enrichments', $10::text],
                 COALESCE(meta->'enrichments'->$11::int, '{}'::jsonb) || $12::jsonb),
        last_updated_date = NOW()
      WHERE uuid = $1 AND jsonb_typeof(meta->'enrichments') = 'array'
    `;

    const params: any[] = [
      bomUuid,
      updatedOasResponse,
      JSON.stringify(status),
      JSON.stringify(new Date().toISOString()),
      JSON.stringify(null),
      JSON.stringify(oasResponse.fileSHA256Digest || null),
      JSON.stringify(oasResponse.originalSize || null),
      JSON.stringify(processedTag || bomUuid),
      // The serial travels with the pointer for the same reason the digest
      // does: it describes the bytes the row now points at, and a reader
      // comparing the served document against the row has nothing else to
      // check the identity against.
      JSON.stringify(processedSerialNumber || null)
    ];
    if (typeof sequence === 'number') {
      params.push(String(sequence), sequence, JSON.stringify({
        status: 'COMPLETED',
        completedAt: new Date().toISOString(),
        tag: processedTag || bomUuid,
        repository: repositoryName || null,
        digest: oasResponse.fileSHA256Digest || null,
        size: oasResponse.originalSize || null,
        serialNumber: processedSerialNumber || null,
        error: null
      }));
      await runQuery(closingQueryText, params);
    } else {
      await runQuery(queryText, params);
    }
    
    if (repositoryName) {
      logger.debug({ bomUuid, repositoryName }, 'Updated OCI repository name in bom field during enrichment');
    }
  } catch (error) {
    // Rethrown, not swallowed. This write is what makes the pushed artifact the
    // row's current one; if it fails, the artifact exists and nothing points at
    // it. Swallowing meant the caller went on to log the run as completed
    // successfully and to leave its history entry RUNNING for ever -- a false
    // success and a stale record from one failed statement. The callers mark
    // the run FAILED and close its entry.
    logger.error({ bomUuid, status, error }, 'Failed to update enrichment status with BOM');
    throw error;
  }
}
