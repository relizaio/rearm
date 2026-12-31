/**
 * SBOM component + dependency extraction.
 *
 * Parses a CycloneDX BOM into two structures consumed by ReARM backend:
 *
 *   - components: one entry per component, at every level of nesting
 *     (including the BOM's root from metadata.component when it has a purl of
 *     its own), that carries a purl. Each entry splits the purl into a canonical form (scheme +
 *     type + namespace + name + version, qualifiers and subpath stripped)
 *     and the original full purl (qualifiers preserved). Components
 *     synthesised from metadata.component carry `isRoot: true` so that
 *     the backend can flag them when upserting sbom_components.
 *
 *   - dependencies: one entry per edge declared in `bom.dependencies[]`.
 *     Each bom-ref on either side is resolved through a bom-ref → purl
 *     map built from the components scanned above. Edges whose source
 *     or target cannot be resolved (either because the ref maps to a
 *     component without a purl, or because it's an orphan ref) are
 *     silently dropped — the backend is allowed to assume every edge
 *     has a real component node on both ends.
 *
 * Purls are optional in SBOM specs. A component is keyed by its purl, else
 * by its CPE, else, when it states a purl that is not one, by a key made
 * from its fields (see {@link toParsedComponentOrFallback}). A component that
 * states none of them is excluded from the output, which means any
 * dependency edge touching it is also excluded by virtue of unresolved ref
 * lookup. That single rule covers both sides.
 */
import { createHash } from 'crypto';
import { PackageURL, type PurlTypeEntry } from 'packageurl-js';
import type { Serialize } from '@cyclonedx/cyclonedx-library';
import { logger } from '../../logger';
import { BomNestingError } from '../../types/errors';

// The CycloneDX JSON license shape (one array element): a union of
// { license: { id, ... } } | { license: { name, ... } } | { expression }.
// This is the library's own normalized-JSON type, so the licenses we pass
// through structurally are typed exactly as the spec defines them.
type CdxLicense = Serialize.JSON.Types.Normalized.License;

export interface ParsedBomComponent {
	canonicalPurl: string;
	fullPurl: string;
	type: string | null;
	group: string | null;
	name: string | null;
	version: string | null;
	isRoot: boolean;
	// cpe carried alongside the purl so downstream vuln matching can match on
	// either coordinate (NVD/CPE-keyed advisories vs purl-keyed ones), as
	// normalizeCpe reads it. null when the BOM declared no cpe for the component.
	cpe: string | null;
	// Declared licenses in EXACT CycloneDX shape: each item is
	// { license: { id | name, text?, url?, ... } } or { expression }. Passed
	// through structurally (not flattened to strings) so the precise id/name/
	// expression distinction is preserved and can be re-emitted to / matched by
	// Dependency-Track. Always an array (possibly empty).
	licenses: CdxLicense[];
}

export interface ParsedBomDependency {
	sourceCanonicalPurl: string;
	sourceFullPurl: string;
	targetCanonicalPurl: string;
	targetFullPurl: string;
	relationshipType: string;
}

export interface ParsedBom {
	components: ParsedBomComponent[];
	dependencies: ParsedBomDependency[];
}

/**
 * purl types whose identity is incomplete without specific qualifiers — the
 * purl-spec marks these `requirement: "required"` (julia/swid), plus oci where
 * the registry must be preserved to disambiguate the image, plus Linux distro
 * packages (apk/deb/rpm/bitnami) where `distro` scopes advisory matching to a
 * release branch (Alpine secdb / OSV `Alpine:v3.NN` ecosystems — without it a
 * matcher can only match across all branches, surfacing long-fixed CVEs) and
 * rpm `epoch` which is part of RPM version identity. Canonicalization keeps
 * ONLY the listed qualifiers for these types and strips everything else.
 */
const PRESERVED_QUALIFIERS: Record<string, string[]> = {
	julia: ['uuid'],
	swid: ['tag_id'],
	oci: ['repository_url'],
	apk: ['distro'],
	deb: ['distro'],
	rpm: ['distro', 'epoch'],
	bitnami: ['distro'],
};

/** The qualifiers of a purl that {@link PRESERVED_QUALIFIERS} keeps for its type; undefined when there are none. */
function preservedQualifiers(parsed: PackageURL): { [k: string]: string } | undefined {
	const preserveKeys = PRESERVED_QUALIFIERS[parsed.type];
	let qualifiers: { [k: string]: string } | undefined = undefined;
	if (preserveKeys && parsed.qualifiers) {
		for (const key of preserveKeys) {
			if ((parsed.qualifiers as any)[key] != null) {
				qualifiers = qualifiers ?? {};
				qualifiers[key] = String((parsed.qualifiers as any)[key]);
			}
		}
	}
	return qualifiers;
}

/**
 * Strip qualifiers and subpath from a purl, leaving the canonical
 * identity part: pkg:<type>/<namespace>/<name>@<version>. For purl types in
 * {@link PRESERVED_QUALIFIERS} the listed identity-bearing qualifiers are
 * retained (DTrack and OSV match on the qualifier-stripped purl, but these
 * types lose identity or advisory-matching precision without them). Returns
 * null if the input is missing or its reader refuses it, also when only the
 * rule of the package type does (see {@link readWithoutTypeRule}).
 */
export function canonicalizePurl(rawPurl: string | undefined | null): string | null {
	if (!rawPurl) return null;
	try {
		const parsed = PackageURL.fromString(rawPurl);
		const canonical = new PackageURL(
			parsed.type,
			parsed.namespace ?? undefined,
			parsed.name,
			parsed.version ?? undefined,
			preservedQualifiers(parsed),
			undefined
		);
		return canonical.toString();
	} catch (err) {
		logger.debug({ err, rawPurl }, 'Unable to canonicalize purl; skipping');
		return null;
	}
}

/** Package types whose rule other purl readers have too. {@link readWithoutTypeRule} keeps it. */
const TYPES_WITH_COMMON_RULE = new Set(['maven']);

function toPackageUrl(fields: Omit<PackageURL, 'toString'>): PackageURL {
	// Not by the constructor, which applies the rule of the package type.
	return Object.assign(Object.create(PackageURL.prototype), fields);
}

/**
 * Read a purl by the steps of its reader (the constructor of PackageURL) without the last one, the rule for its
 * package type. Such a rule asks a Go version for three numbers, a Swift package for a namespace, a CRAN package for
 * a version; other tools write and read purls without them. Throws when any other step refuses the purl, or the rule
 * of one of {@link TYPES_WITH_COMMON_RULE}.
 */
export function readWithoutTypeRule(rawPurl: string): PackageURL {
	const steps = PackageURL.Component;
	const read = (step: { normalize: (v: any) => any; validate: (v: any, throws: boolean) => boolean }, raw: unknown) => {
		const value = step.normalize(raw);
		step.validate(value, true);
		return value;
	};
	const [type, namespace, name, version, qualifiers, subpath] = PackageURL.parseString(rawPurl);
	const purl = toPackageUrl({
		type: read(steps.type, type),
		namespace: read(steps.namespace, namespace),
		name: read(steps.name, name),
		version: read(steps.version, version),
		qualifiers: read(steps.qualifiers, qualifiers),
		subpath: read(steps.subpath, subpath),
	});
	const ofType = (PackageURL.Type as { [type: string]: PurlTypeEntry | undefined })[purl.type];
	ofType?.normalize(purl);
	if (TYPES_WITH_COMMON_RULE.has(purl.type)) ofType?.validate(purl, true);
	return purl;
}

/**
 * Pass a CycloneDX component.licenses array through structurally, preserving the
 * exact shape (each item is { license: { id | name, ... } } or { expression }).
 * Only well-formed object entries are kept; the array is returned verbatim
 * otherwise so it can be re-emitted to Dependency-Track unchanged.
 */
function extractLicenses(raw: { licenses?: any } | undefined): CdxLicense[] {
	const arr = raw?.licenses;
	if (!Array.isArray(arr)) return [];
	return arr.filter((entry): entry is CdxLicense => entry && typeof entry === 'object');
}

/**
 * The code units {@link normalizeCpe} removes: those of String.prototype.trim, the control characters
 * (up to U+001F, U+007F to U+009F) and four zero-width ones (U+200B, U+200C, U+200D, U+2060); 89 in all.
 * None of them can be part of a CPE. The backend compares component keys by the same set: the two have
 * to stay equal.
 */
function isAroundCpe(unit: number): boolean {
	return unit <= 0x20
		|| (unit >= 0x7f && unit <= 0xa0)
		|| unit === 0x1680
		|| (unit >= 0x2000 && unit <= 0x200d)
		|| unit === 0x2028
		|| unit === 0x2029
		|| unit === 0x202f
		|| unit === 0x205f
		|| unit === 0x2060
		|| unit === 0x3000
		|| unit === 0xfeff;
}

function withoutUnitsBefore(value: string): string {
	let start = 0;
	while (start < value.length && isAroundCpe(value.charCodeAt(start))) start++;
	return value.slice(start);
}

/**
 * The CPE a component states, without the characters of {@link isAroundCpe} at both ends; null when it is
 * not a string or nothing is left. Nothing inside the value is changed and its form is not checked.
 * Other invisible characters, a left-to-right mark for one, stay.
 *
 * The loops take time linear in the length. A pattern with a repeated class before the end anchor takes
 * quadratic time on white space inside the value, and the value comes from an uploaded document.
 */
export function normalizeCpe(value: unknown): string | null {
	if (typeof value !== 'string') return null;
	const text = withoutUnitsBefore(value);
	let end = text.length;
	while (end > 0 && isAroundCpe(text.charCodeAt(end - 1))) end--;
	return end === 0 ? null : text.slice(0, end);
}

type RawComponent = {
	type?: any; group?: any; name?: any; version?: any; purl?: any; cpe?: any; licenses?: any;
};

/** `fullPurl` is the purl as the document states it, when `rawPurl` is another reading of it. */
function toParsedComponent(
	rawPurl: string,
	fallback: RawComponent | undefined,
	isRoot: boolean,
	fullPurl: string = rawPurl
): ParsedBomComponent | null {
	const canonicalPurl = canonicalizePurl(rawPurl);
	if (!canonicalPurl) return null;
	let parsed: PackageURL | null = null;
	try {
		parsed = PackageURL.fromString(rawPurl);
	} catch (_) {
		parsed = null;
	}
	return toPurlComponent(canonicalPurl, parsed, fallback, isRoot, fullPurl);
}

/** As {@link toParsedComponent}, for a purl that only the rule of its package type refuses. */
function toParsedComponentWithoutTypeRule(
	rawPurl: string,
	fallback: RawComponent | undefined,
	isRoot: boolean,
	fullPurl: string = rawPurl
): ParsedBomComponent | null {
	try {
		const parsed = readWithoutTypeRule(rawPurl);
		const { type, namespace, name, version } = parsed;
		const canonicalPurl = toPackageUrl(
			{ type, namespace, name, version, qualifiers: preservedQualifiers(parsed), subpath: undefined }).toString();
		return toPurlComponent(canonicalPurl, parsed, fallback, isRoot, fullPurl);
	} catch (err) {
		logger.debug({ err, rawPurl }, 'Unable to read purl; skipping');
		return null;
	}
}

function toPurlComponent(
	canonicalPurl: string,
	parsed: PackageURL | null,
	fallback: RawComponent | undefined,
	isRoot: boolean,
	fullPurl: string
): ParsedBomComponent {
	return {
		canonicalPurl,
		fullPurl,
		type: parsed?.type ?? null,
		group:
			parsed?.namespace ??
			(typeof fallback?.group === 'string' ? fallback.group : null),
		name:
			parsed?.name ?? (typeof fallback?.name === 'string' ? fallback.name : null),
		version:
			parsed?.version ??
			(typeof fallback?.version === 'string' ? fallback.version : null),
		isRoot,
		cpe: normalizeCpe(fallback?.cpe),
		licenses: extractLicenses(fallback),
	};
}

/** The fields of a component as it states them: a string, else null. */
function statedFields(component: RawComponent) {
	const text = (value: unknown) => (typeof value === 'string' ? value : null);
	return {
		type: text(component.type),
		group: text(component.group),
		name: text(component.name),
		version: text(component.version),
	};
}

/**
 * Build a component from its CPE when it has no purl. The CPE string is already
 * self-namespacing (`cpe:...`), so it serves, as {@link normalizeCpe} reads it,
 * directly as the canonical identity.
 * Used only as the purl > cpe fallback — components with neither are dropped.
 * Returns null when no usable CPE is present.
 */
function toCpeOnlyComponent(component: RawComponent, isRoot: boolean): ParsedBomComponent | null {
	const cpe = normalizeCpe(component.cpe);
	if (!cpe) return null;
	return {
		canonicalPurl: cpe,
		fullPurl: cpe,
		...statedFields(component),
		isRoot,
		cpe,
		licenses: extractLicenses(component),
	};
}

// One value of a CPE of the plain form: letters, digits, '.', '_', '-', and in a CPE 2.3 any other printable
// ASCII character behind a backslash. The alternatives share no character, so the patterns cannot backtrack
// into another reading.
const CPE_22_VALUE = '[A-Za-z0-9._-]+';
const CPE_23_VALUE = '(?:[A-Za-z0-9._-]|\\\\[!-/:-@[-`{-~])+';
const PLAIN_CPE_22 = new RegExp(`^cpe:/[aoh]:(${CPE_22_VALUE}):(${CPE_22_VALUE})(?::${CPE_22_VALUE}){0,4}$`);
const PLAIN_CPE_23 = new RegExp(`^cpe:2\\.3:[aoh]:(${CPE_23_VALUE}):(${CPE_23_VALUE})(?::(?:\\*|${CPE_23_VALUE})){8}$`);
const PLAIN_CPE_MAX_LENGTH = 255;

/**
 * Whether a CPE is of the plain form, in which it stands in for a purl that cannot be read: no wildcard inside a
 * value, no empty value, and a vendor and a product with at least one letter or digit.
 */
function isPlainCpe(cpe: string | null): boolean {
	if (cpe === null || cpe.length > PLAIN_CPE_MAX_LENGTH) return false;
	const match = PLAIN_CPE_23.exec(cpe) ?? PLAIN_CPE_22.exec(cpe);
	return match !== null && [match[1], match[2]].every((value) => /[A-Za-z0-9]/.test(value));
}

/**
 * Keep a component whose purl cannot be read and that has no CPE of the plain form. Its key is made from everything
 * that is shown of it, so that two different components never share one; the "1" is the number of this form. The key
 * is neither a purl nor a CPE. Returns null when neither the purl nor the CPE holds any text.
 */
function toUnreadablePurlComponent(component: RawComponent, isRoot: boolean): ParsedBomComponent | null {
	const text = normalizeCpe(component.purl) ?? normalizeCpe(component.cpe);
	if (text === null) return null;
	const fields = statedFields(component);
	const form = JSON.stringify(['1', fields.type, fields.group, fields.name, fields.version, text]);
	const key = `unreadable:${createHash('sha256').update(form, 'utf8').digest('hex')}`;
	return {
		canonicalPurl: key,
		fullPurl: key,
		...fields,
		isRoot,
		cpe: null,
		licenses: extractLicenses(component),
	};
}

/**
 * One component of a document. A purl is read as stated, then without the characters of {@link isAroundCpe} before
 * it (its reader drops those after it), then in the same two ways without the rule of its package type. A component
 * without a purl is taken by its CPE; one whose purl cannot be read is taken by a CPE of the plain form, else kept
 * under a key of its own.
 */
function toParsedComponentOrFallback(component: RawComponent, isRoot: boolean): ParsedBomComponent | null {
	const purl = component.purl;
	if (typeof purl !== 'string' || purl.length === 0) return toCpeOnlyComponent(component, isRoot);
	const withoutBefore = withoutUnitsBefore(purl);
	const parsed = toParsedComponent(purl, component, isRoot)
		?? toParsedComponent(withoutBefore, component, isRoot, purl)
		?? toParsedComponentWithoutTypeRule(purl, component, isRoot)
		?? toParsedComponentWithoutTypeRule(withoutBefore, component, isRoot, purl);
	if (parsed) return parsed;
	return isPlainCpe(normalizeCpe(component.cpe))
		? toCpeOnlyComponent(component, isRoot)
		: toUnreadablePurlComponent(component, isRoot);
}

// ===== The walk over the components of a document =====

/**
 * The number of the rule by which components are listed, digested and merged. The answer of parseBomById and the
 * stored meta of a merge carry it as `componentRuleVersion`. Raise it when a change of the rule gives another
 * component list or another merged document for the same SBOM.
 */
export const COMPONENT_RULE_VERSION = 1;

/** Levels of components inside one another that an uploaded SBOM may have. */
export const UPLOAD_NESTING_LEVELS = 32;
/** Levels a stored document may have: a hierarchical merge adds one for each product above an SBOM. */
export const STORED_NESTING_LEVELS = 64;

/** One component of a document as {@link walkComponents} meets it. */
export interface ComponentEntry {
	component: any;
	// 0 for the root; 1 for an entry of `components` of the document or of the root; one more for each holder.
	level: number;
	// The entry this one is nested in; null for the root and the top level.
	holder: ComponentEntry | null;
	isRoot: boolean;
}

/** What a document or a component holds in `components`; nothing when that is no array. */
function heldBy(component: any): any[] {
	return Array.isArray(component?.components) ? component.components : [];
}

/**
 * Every component of a document at every level: the root, then the top level in the order of the document, then
 * everything nested in the order of the document (what the root holds first, a holder before what it holds). So a
 * reader that keeps the first of several copies keeps the one of the top level. What is not an object is skipped.
 * Works with a stack of its own, so the depth of a document costs no call stack, and refuses a component above
 * `maxLevel`.
 */
export function walkComponents(bom: any, maxLevel: number = STORED_NESTING_LEVELS): ComponentEntry[] {
	const entries: ComponentEntry[] = [];
	const enter = (component: any, level: number, holder: ComponentEntry | null, isRoot: boolean): ComponentEntry => {
		if (level > maxLevel) throw nestingRefusal(maxLevel);
		const entry = { component, level, holder, isRoot };
		entries.push(entry);
		return entry;
	};

	const holders: ComponentEntry[] = [];
	const root = bom?.metadata?.component;
	if (root && typeof root === 'object') holders.push(enter(root, 0, null, true));
	for (const component of heldBy(bom)) {
		if (component && typeof component === 'object') holders.push(enter(component, 1, null, false));
	}

	// The next component is the last of the stack, so children go on it in reverse; one by one, since a call
	// with one argument for each child fails for a wide holder.
	const stack: { component: any; holder: ComponentEntry }[] = [];
	const stackHeld = (holder: ComponentEntry) => {
		const held = heldBy(holder.component);
		for (let i = held.length - 1; i >= 0; i--) {
			if (held[i] && typeof held[i] === 'object') stack.push({ component: held[i], holder });
		}
	};
	for (const topHolder of holders) {
		stackHeld(topHolder);
		while (stack.length > 0) {
			const { component, holder } = stack.pop()!;
			stackHeld(enter(component, holder.level + 1, holder, false));
		}
	}
	return entries;
}

function nestingRefusal(maxLevel: number): BomNestingError {
	const message = maxLevel === UPLOAD_NESTING_LEVELS
		? `The SBOM nests components more than ${maxLevel} levels deep. ReARM reads up to ${maxLevel} levels.`
		: `The stored SBOM nests components more than ${maxLevel} levels deep, which ReARM does not read. `
			+ `Make the SBOM again with at most ${UPLOAD_NESTING_LEVELS} levels and upload it.`;
	return new BomNestingError(message, maxLevel);
}

/** Whether a component of the document lies inside another one, the root included. */
export function hasNestedComponents(entries: ComponentEntry[]): boolean {
	return entries.some((entry) => entry.holder !== null);
}

/**
 * Parse components + dependencies out of a CycloneDX BOM. Components are listed at every level of nesting, a package
 * at several places once; nesting itself gives no dependency.
 *
 * Of several copies of a package the first in the order of {@link walkComponents} is listed. When the document nests
 * components, a later copy adds what the first lacks: a CPE not yet listed for the package comes as one more entry with
 * the same purls, and a first copy without licenses takes the first list that is not empty.
 *
 * Safe to call with anything non-object / missing fields — always returns
 * the two arrays (possibly empty).
 */
export function parseBom(bom: any): ParsedBom {
	const out: ParsedBom = { components: [], dependencies: [] };
	if (!bom || typeof bom !== 'object') return out;

	// bom-ref → { canonicalPurl, fullPurl } index used for resolving edges.
	const refMap = new Map<string, { canonicalPurl: string; fullPurl: string }>();
	const listed = new Map<string, ParsedBomComponent>();
	const listedCpes = new Set<string>();
	const licensed = new Set<string>();

	const entries = walkComponents(bom);
	const nested = hasNestedComponents(entries);

	const pushComponent = (pc: ParsedBomComponent | null, ref: string | undefined) => {
		if (!pc) return;
		const dedupeKey = `${pc.canonicalPurl}\u0000${pc.fullPurl}`;
		const cpeKey = pc.cpe ? `${pc.canonicalPurl}\u0000${pc.cpe}` : null;
		const first = listed.get(dedupeKey);
		if (!first) {
			listed.set(dedupeKey, pc);
			out.components.push(pc);
		} else if (nested) {
			if (!licensed.has(pc.canonicalPurl)) first.licenses = pc.licenses;
			if (cpeKey && !listedCpes.has(cpeKey)) out.components.push(pc);
		}
		if (cpeKey) listedCpes.add(cpeKey);
		if (pc.licenses.length > 0) licensed.add(pc.canonicalPurl);
		// Index by bom-ref (if present) and by the purl itself so that
		// `dependencies[]` entries can resolve whichever ref flavour they use.
		const record = { canonicalPurl: pc.canonicalPurl, fullPurl: pc.fullPurl };
		if (ref && !refMap.has(ref)) refMap.set(ref, record);
		if (!refMap.has(pc.fullPurl)) refMap.set(pc.fullPurl, record);
	};

	for (const { component, isRoot } of entries) {
		// `type: device` nodes are hardware: parseHbom owns them. Excluded here so a device that also carries a purl
		// never double-counts into the SBOM; what it holds is listed.
		if (component.type === 'device') continue;
		pushComponent(toParsedComponentOrFallback(component, isRoot), component['bom-ref']);
	}

	if (!Array.isArray(bom.dependencies)) return out;

	const seenDepKey = new Set<string>();
	for (const dep of bom.dependencies) {
		if (!dep || typeof dep !== 'object') continue;
		const sourceRef = dep.ref;
		if (typeof sourceRef !== 'string') continue;
		const sourceResolved = refMap.get(sourceRef);
		if (!sourceResolved) continue;

		const list = Array.isArray(dep.dependsOn) ? dep.dependsOn : [];
		for (const targetRef of list) {
			if (typeof targetRef !== 'string') continue;
			const targetResolved = refMap.get(targetRef);
			if (!targetResolved) continue;
			// CDX 1.6 allows dependency.type; default to DEPENDS_ON when absent.
			const relationshipType =
				typeof dep.type === 'string' && dep.type.length > 0
					? dep.type.toUpperCase()
					: 'DEPENDS_ON';

			const dedupeKey = [
				sourceResolved.fullPurl,
				targetResolved.fullPurl,
				relationshipType,
			].join('\u0000');
			if (seenDepKey.has(dedupeKey)) continue;
			seenDepKey.add(dedupeKey);

			out.dependencies.push({
				sourceCanonicalPurl: sourceResolved.canonicalPurl,
				sourceFullPurl: sourceResolved.fullPurl,
				targetCanonicalPurl: targetResolved.canonicalPurl,
				targetFullPurl: targetResolved.fullPurl,
				relationshipType,
			});
		}
	}

	return out;
}

/** @deprecated use {@link parseBom} — kept only to smooth older tests. */
export function extractBomComponents(bom: any): ParsedBomComponent[] {
	return parseBom(bom).components;
}

// ===== HBOM (hardware BOM) extraction =====
// CycloneDX HBOM components are `type: device` (with nested `type: firmware`)
// and have no purl — they are identified by party-asserted identity claims, parties
// (manufacturer/supplier/...), and board location. parseHbom flattens the
// board -> devices -> firmware tree into one entry per hardware node (carrying
// the parent bom-ref so the backend can rebuild the nesting) while preserving
// the CDX party/identity structure instead of collapsing it to single fields.

// CDX 2.0 party (PR #930 names the component field `parties`; older drafts /
// our fixtures used `entities` — accepted interchangeably on read). Roles are
// normalized to ReARM's PartyRole enum names.
export interface ParsedHbomParty {
	bomRef: string | null;
	roles: string[];
	name: string | null;
	address: any | null;
	url: string | null;
}

// CDX 2.0 identity model (spec PR #936): identifiers group identity claims by
// the asserting party (bom-ref into parties). Scheme tokens are normalized to
// the backend's identifier-type names (mpn -> MPN, part-number -> PART_NUMBER,
// serial-number -> SERIAL, ...) so claims deserialize directly server-side —
// same approach as party roles. Custom {name, description} schemes are dropped
// here; the raw BOM in storage still carries them.
export interface ParsedHbomIdentityClaim {
	idType: string;
	idValue: string;
}

export interface ParsedHbomIdentifier {
	bomRef: string | null;
	party: string | null;
	identities: ParsedHbomIdentityClaim[];
}

export interface ParsedHbomComponent {
	bomRef: string | null;
	type: string | null; // device | component-choice
	// CDX #929 choice operator (XOR / AND / OPTIONAL); null for plain devices.
	operator: string | null;
	name: string | null;
	version: string | null;
	description: string | null;
	category: string | null; // classification.category (e.g. semiconductor)
	subcategory: string | null; // classification.subcategory (e.g. voltage-regulator)
	parties: ParsedHbomParty[];
	identifiers: ParsedHbomIdentifier[];
	boardLocation: string | null;
	deviceType: string | null; // DIP / QFN / SMD / PTH
	quantity: number | null;
	parentRef: string | null;
	isRoot: boolean;
}

export interface ParsedHbom {
	components: ParsedHbomComponent[];
}

const PARTY_ROLES = new Set(['MANUFACTURER', 'ASSEMBLER', 'SUPPLIER', 'QUALITY_CONTROL', 'DISTRIBUTOR']);

function normalizeRole(role: any): string | null {
	if (typeof role !== 'string' || !role) return null;
	const up = role.toUpperCase().replace(/[\s-]+/g, '_');
	return PARTY_ROLES.has(up) ? up : 'OTHER';
}

function partiesOf(c: any): ParsedHbomParty[] {
	const raw = Array.isArray(c.parties) ? c.parties : (Array.isArray(c.entities) ? c.entities : []);
	const out: ParsedHbomParty[] = [];
	for (const p of raw) {
		if (!p || typeof p !== 'object') continue;
		const roles: string[] = [];
		if (Array.isArray(p.roles)) {
			for (const r of p.roles) { const nr = normalizeRole(r); if (nr) roles.push(nr); }
		} else {
			const nr = normalizeRole(p.role);
			if (nr) roles.push(nr);
		}
		out.push({
			bomRef: typeof p['bom-ref'] === 'string' ? p['bom-ref'] : (typeof p.bomRef === 'string' ? p.bomRef : null),
			roles,
			name: typeof p.name === 'string' ? p.name : null,
			address: p.address && typeof p.address === 'object' ? p.address : null,
			url: typeof p.url === 'string' ? p.url : null,
		});
	}
	return out;
}

const IDENTITY_SCHEMES = new Set([
	'PURL', 'CPE', 'SWID', 'SWHID', 'OMNIBORID', 'GTIN', 'GMN', 'MPN', 'PART_NUMBER',
	'MODEL_NUMBER', 'SKU', 'SERIAL', 'ASSET_TAG', 'UDI_DI', 'UDI_PI', 'FCC_ID', 'IMEI', 'MAC_ADDRESS',
]);

function normalizeScheme(scheme: any): string | null {
	if (typeof scheme !== 'string' || !scheme) return null;
	if (scheme === 'serial-number') return 'SERIAL';
	const up = scheme.toUpperCase().replace(/-/g, '_');
	return IDENTITY_SCHEMES.has(up) ? up : null;
}

function claimOf(id: any): ParsedHbomIdentityClaim | null {
	if (!id || typeof id !== 'object' || typeof id.value !== 'string') return null;
	const idType = normalizeScheme(id.scheme);
	return idType ? { idType, idValue: id.value } : null;
}

// bom-ref of the party carrying the given normalized role, when unambiguous.
function partyRefByRole(parties: ParsedHbomParty[], role: string | null): string | null {
	if (!role) return null;
	const matches = parties.filter((p) => p.roles.includes(role) && p.bomRef);
	return matches.length === 1 ? matches[0].bomRef : null;
}

function identifiersOf(c: any, parties: ParsedHbomParty[]): ParsedHbomIdentifier[] {
	const out: ParsedHbomIdentifier[] = [];
	if (Array.isArray(c.identifiers)) {
		for (const block of c.identifiers) {
			if (!block || typeof block !== 'object' || !Array.isArray(block.identities)) continue;
			// Spec PR #936 form: { party, identities: [{ scheme, value }] }.
			const claims = block.identities.map(claimOf).filter((cl: any) => cl != null) as ParsedHbomIdentityClaim[];
			if (claims.length) {
				out.push({
					bomRef: typeof block['bom-ref'] === 'string' ? block['bom-ref'] : null,
					party: typeof block.party === 'string' ? block.party : null,
					identities: claims,
				});
				continue;
			}
			// Legacy draft form: { role, identities: [{ idType: PART_NUMBER, idValue }] }.
			const role = normalizeRole(block.role);
			const legacy = block.identities
				.filter((id: any) => id?.idType === 'PART_NUMBER' && typeof id?.idValue === 'string')
				.map((id: any) => ({
					idType: role === 'MANUFACTURER' ? 'MPN' : 'PART_NUMBER',
					idValue: id.idValue,
				}));
			if (legacy.length) {
				const entityRef = typeof block.entity === 'string' ? block.entity : null;
				out.push({
					bomRef: typeof block['bom-ref'] === 'string' ? block['bom-ref'] : null,
					party: entityRef ?? partyRefByRole(parties, role),
					identities: legacy,
				});
			}
		}
	}
	// Legacy draft form: component-level identities [{ role, partNumber: [...] }].
	if (Array.isArray(c.identities)) {
		for (const id of c.identities) {
			if (!id || typeof id !== 'object' || !Array.isArray(id.partNumber)) continue;
			const role = normalizeRole(id.role);
			const claims = id.partNumber
				.filter((pn: any) => typeof pn === 'string')
				.map((pn: string) => ({
					idType: role === 'MANUFACTURER' ? 'MPN' : 'PART_NUMBER',
					idValue: pn,
				}));
			if (claims.length) out.push({ bomRef: null, party: partyRefByRole(parties, role), identities: claims });
		}
	}
	return out;
}

function classificationOf(c: any): { category: string | null; subcategory: string | null } {
	const cl = c?.classification;
	if (cl && typeof cl === 'object') {
		return {
			category: typeof cl.category === 'string' ? cl.category : null,
			subcategory: typeof cl.subcategory === 'string' ? cl.subcategory : null,
		};
	}
	return { category: null, subcategory: null };
}

function boardLocationOf(c: any): string | null {
	if (typeof c.boardLocation === 'string') return c.boardLocation;
	const ev = c?.evidence?.boardLocation;
	if (ev && typeof ev.designator === 'string') return ev.designator;
	return null;
}

export function parseHbom(bom: any): ParsedHbom {
	const out: ParsedHbom = { components: [] };
	if (!bom || typeof bom !== 'object') return out;

	const visit = (c: any, parentRef: string | null, isRoot: boolean) => {
		if (!c || typeof c !== 'object') return;
		const type = typeof c.type === 'string' ? c.type : null;
		const ref = typeof c['bom-ref'] === 'string' ? c['bom-ref'] : null;
		// HBOM = physical hardware (`type: device`) plus CDX #929 choice slots
		// (`type: component-choice`, whose options are nested device children).
		// Firmware is software and flows to the SBOM extractor when it carries
		// a purl/cpe (dropped otherwise).
		if (type === 'device' || type === 'component-choice') {
			const parties = partiesOf(c);
			out.components.push({
				bomRef: ref,
				type,
				operator: typeof c.operator === 'string' ? c.operator : null,
				name: typeof c.name === 'string' ? c.name : null,
				version: typeof c.version === 'string' ? c.version : null,
				description: typeof c.description === 'string' ? c.description : null,
				category: classificationOf(c).category,
				subcategory: classificationOf(c).subcategory,
				parties,
				identifiers: identifiersOf(c, parties),
				boardLocation: boardLocationOf(c),
				deviceType: typeof c.deviceType === 'string' ? c.deviceType : null,
				quantity: typeof c.quantity === 'number' ? c.quantity : null,
				parentRef,
				isRoot,
			});
		}
		// Recurse into nested components (firmware under devices, choice wrappers).
		if (Array.isArray(c.components)) {
			const childParent = ref ?? parentRef;
			for (const child of c.components) visit(child, childParent, false);
		}
	};

	const root = bom?.metadata?.component;
	const rootRef = root && typeof root['bom-ref'] === 'string' ? root['bom-ref'] : null;
	if (root) visit(root, null, true);
	if (Array.isArray(bom.components)) {
		for (const c of bom.components) visit(c, rootRef, false);
	}
	return out;
}
