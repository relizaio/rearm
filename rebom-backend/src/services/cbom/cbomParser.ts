import { isProcessableCycloneDxSpec } from '../cyclonedx/cdxSpecDowngrade';
import { canonicalizePurl } from '../bom/bomComponentExtractor';
import { isRearmToolEntry, wellFormedField } from '../bom/bomProcessingService';
import { CbomAssetType, CbomParseStatus, CbomProducerKind, CbomScope, CbomUsage } from '../../types/enums';
import { safeText } from './secretMaterial';
import { AlgorithmSlots, CanonicalAlgorithm, algorithmIdentityKey, canonicalAlgorithm } from './cbomNames';

/**
 * CBOM-3 3.3 to 3.6: the crypto assets of one CycloneDX document, as rows with a stable identity, plus
 * the document's producers and counts. Pure: no database, no registry, no log. Never throws on shape: a
 * value of the wrong type is skipped. Every string taken from the document goes through safeText on its
 * full value before it is used in a key, a label or a name, and is cut to OUTPUT_FIELD_CAP units only when
 * it is written into the answer.
 */

/** Raised on any change to what the parse returns for the same stored document (rule, field, cap, secret rules). */
export const CBOM_PARSER_VERSION = 1;
export const MAX_CBOM_ASSETS = 2000;
export const MAX_ASSET_BOM_REFS = 50;
export const MAX_ASSET_OCCURRENCES = 20;
export const MAX_ASSET_USED_BY = 20;
export const MAX_ASSET_TOOL_VERDICTS = 20;
export const MAX_PROTOCOL_CIPHER_SUITES = 50;
export const MAX_PROTOCOL_RELATED_ASSETS = 50;
export const MAX_CBOM_PRODUCERS = 20;
/** Every string written into the answer is cut to this many UTF-16 code units, made well formed. */
export const OUTPUT_FIELD_CAP = 1024;

/** Lower-case producer names that mark a crypto scanner (3.6). */
export const KNOWN_CRYPTO_SCANNERS: ReadonlySet<string> = new Set([
    'cdxgen', 'dep-scan', 'depscan', 'trivy', 'cbomkit', 'cbomkit-theia', 'sonar cryptography plugin'
]);

const CRYPTO_ASSET = 'cryptographic-asset';
const USAGE_PROPERTY = 'reliza:cbom:usage';
const CURATED_PROPERTY = 'reliza:cbom:curated';
const TEST_ONLY_PROPERTY = 'cdx:crypto:testOnly';
const VERDICT_PREFIXES = ['cdx:crypto:pqc:', 'cdx:crypto:cnsa:', 'cdx:crypto:agility:'];
const VERDICT_SUFFIX = ':strength';

const TRUST_STORE_MARKS = ['/ca-certificates', '/cacerts', '/etc/ssl/certs/', '/etc/pki/'];
const OS_PACKAGE_KEY_MARKS = ['/apk/keys/', '/usr/share/keyrings/', '/etc/apt/trusted.gpg', '/rpm-gpg/'];
const TEST_MARKS = ['/src/test/', '/test/', '/tests/', '/testdata/', '/ci/'];
const SCOPE_PRIORITY = [CbomScope.APPLICATION, CbomScope.TRUST_STORE, CbomScope.OS_PACKAGE_KEY, CbomScope.TEST];

export interface CbomProducer { name: string | null; version: string | null }
export interface CbomOccurrence { location: string; line: number | null; usage: CbomUsage; scope: CbomScope }
export interface CbomToolVerdict { name: string; value: string | null }
export interface CbomCipherSuite { name: string | null; algorithms: string[] }
export interface CbomAlgorithm {
    canonicalName: string; family: string | null; primitive: string | null; parameterSetIdentifier: string | null;
    curve: string | null; mode: string | null; padding: string | null; cryptoFunctions: string[];
    classicalSecurityLevel: number | null; nistQuantumSecurityLevel: number | null;
}
export interface CbomCertificate {
    subjectName: string | null; issuerName: string | null; notValidBefore: string | null; notValidAfter: string | null;
    signatureAlgorithm: string | null; subjectPublicKey: string | null; format: string | null; selfSigned: boolean;
}
export interface CbomProtocol { type: string | null; version: string | null; cipherSuites: CbomCipherSuite[]; relatedAssets: string[] }
export interface CbomMaterial {
    type: string | null; size: number | null; state: string | null; format: string | null; expirationDate: string | null;
    algorithm: string | null; securedByMechanism: string | null; securedByAlgorithm: string | null;
}
export interface CbomAsset {
    identityKey: string;
    assetType: CbomAssetType;
    rawName: string | null;
    displayName: string | null;
    oid: string | null;
    bomRefs: string[];
    componentCount: number;
    scope: CbomScope;
    usages: CbomUsage[];
    occurrences: CbomOccurrence[];
    occurrenceTotal: number;
    occurrencesTruncated: boolean;
    usedBy: string[];
    usedByTotal: number;
    toolVerdicts: CbomToolVerdict[];
    algorithm: CbomAlgorithm | null;
    certificate: CbomCertificate | null;
    protocol: CbomProtocol | null;
    material: CbomMaterial | null;
}

/** What parseCbom answers; parseCbomById adds the secret report. */
export interface ParsedCbomDocument {
    parserVersion: number;
    status: CbomParseStatus;
    bomVersion: number;
    specVersion: string | null;
    cryptoAssetCount: number;
    otherComponentCount: number;
    assetTotal: number;
    assetsTruncated: boolean;
    unresolvedRefCount: number;
    producerKind: CbomProducerKind;
    producers: CbomProducer[];
    assets: CbomAsset[];
}

// ---------------------------------------------------------------------------------------------------
// Strings: judge (safeText) on the full value, then use; cut only when written.

/** The judged value of a document string, or null when it is not a string. */
function judged(v: unknown): string | null {
    return typeof v === 'string' ? safeText(v) : null;
}

/** A judged string as written into the answer: well formed, at most OUTPUT_FIELD_CAP units. */
export function cutOutput(s: string): string {
    const w = wellFormedField(s);
    if (w.length <= OUTPUT_FIELD_CAP) return w;
    const c = w.charCodeAt(OUTPUT_FIELD_CAP - 1);
    return w.slice(0, c >= 0xD800 && c <= 0xDBFF ? OUTPUT_FIELD_CAP - 1 : OUTPUT_FIELD_CAP);
}

/** A document string as an output field: judged, then cut; null when not a string. */
function field(v: unknown): string | null {
    const j = judged(v);
    return j === null ? null : cutOutput(j);
}

/** A judged, trimmed, non-empty string, or null. */
function judgedText(v: unknown): string | null {
    const j = judged(v);
    if (j === null) return null;
    const t = j.trim();
    return t === '' ? null : t;
}

function isObject(v: unknown): v is Record<string, any> {
    return v !== null && typeof v === 'object' && !Array.isArray(v);
}

function intOrNull(v: unknown): number | null {
    return typeof v === 'number' && Number.isInteger(v) && v >= -2147483648 && v <= 2147483647 ? v : null;
}

function asArray(v: unknown): any[] {
    return Array.isArray(v) ? v : [];
}

/** A judged date string as a UTC instant with Z, or null when it is not a date. */
function utcInstant(v: unknown): string | null {
    const j = judgedText(v);
    if (j === null) return null;
    const ms = Date.parse(j);
    return Number.isNaN(ms) ? null : new Date(ms).toISOString();
}

// ---------------------------------------------------------------------------------------------------
// Walk

interface Walked {
    c: Record<string, any>;
    /** The non-crypto component (or metadata.component) that holds c as a nested child, if any. */
    holder: Record<string, any> | null;
}

/** Iterative walk of bom.components and metadata.component.components at any depth (3.3). */
function walkComponents(bom: Record<string, any>): Walked[] {
    const out: Walked[] = [];
    const root = isObject(bom.metadata) && isObject(bom.metadata.component) ? bom.metadata.component : null;
    const stack: Array<[any, Record<string, any> | null]> = [];
    const pushList = (list: unknown, holder: Record<string, any> | null) => {
        const arr = asArray(list);
        for (let i = arr.length - 1; i >= 0; i--) stack.push([arr[i], holder]);
    };
    // Document order: top-level components first, then the root's nested components.
    pushList(root ? root.components : undefined, root);
    pushList(bom.components, null);
    while (stack.length > 0) {
        const [c, holder] = stack.pop()!;
        if (!isObject(c)) continue;
        out.push({ c, holder });
        pushList(c.components, c.type === CRYPTO_ASSET ? null : c);
    }
    return out;
}

function assetTypeOf(c: Record<string, any>): CbomAssetType {
    const t = isObject(c.cryptoProperties) ? c.cryptoProperties.assetType : undefined;
    switch (t) {
        case 'algorithm': return CbomAssetType.ALGORITHM;
        case 'certificate': return CbomAssetType.CERTIFICATE;
        case 'protocol': return CbomAssetType.PROTOCOL;
        case 'related-crypto-material': return CbomAssetType.RELATED_MATERIAL;
        default: return CbomAssetType.UNKNOWN;
    }
}

function propertiesOf(c: Record<string, any>): Array<{ name: string; value: unknown }> {
    return asArray(c.properties).filter((p) => isObject(p) && typeof p.name === 'string') as any;
}

function usageOf(c: Record<string, any>): CbomUsage {
    const p = propertiesOf(c).find((x) => x.name === USAGE_PROPERTY);
    const v = p ? judgedText(p.value)?.toUpperCase() : undefined;
    return v !== undefined && v !== CbomUsage.UNKNOWN && (Object.values(CbomUsage) as string[]).includes(v) ? v as CbomUsage : CbomUsage.UNKNOWN;
}

function isTestOnly(c: Record<string, any>): boolean {
    return propertiesOf(c).some((x) => x.name === TEST_ONLY_PROPERTY && x.value === 'true');
}

/** The usedBy label of a non-crypto component: canonical purl, else name@version, else the name (each part judged first). */
function holderLabel(c: Record<string, any>): string | null {
    const purl = judged(c.purl);
    const canonical = purl !== null ? canonicalizePurl(purl) : null;
    if (canonical) return cutOutput(canonical);
    const name = judged(c.name);
    const version = judged(c.version);
    if (name !== null && version !== null) return cutOutput(cutOutput(name) + '@' + cutOutput(version));
    return name !== null ? cutOutput(name) : null;
}

function scopeOf(location: string, testOnly: boolean): CbomScope {
    let l = location.replace(/\\/g, '/').toLowerCase();
    if (!l.startsWith('/')) l = '/' + l;
    if (TRUST_STORE_MARKS.some((m) => l.includes(m))) return CbomScope.TRUST_STORE;
    if (OS_PACKAGE_KEY_MARKS.some((m) => l.includes(m))) return CbomScope.OS_PACKAGE_KEY;
    if (testOnly || TEST_MARKS.some((m) => l.includes(m)) || l.endsWith('_test.go')) return CbomScope.TEST;
    return CbomScope.APPLICATION;
}

/** The CN of a distinguished name (RFC 4514 form, or the slash form), unescaped and trimmed; null without one. */
export function commonNameOf(dn: string): string | null {
    const slash = dn.trim().startsWith('/');
    const parts: string[] = [];
    let cur = '';
    for (let i = 0; i < dn.length; i++) {
        const ch = dn[i];
        if (ch === '\\' && i + 1 < dn.length) { cur += ch + dn[i + 1]; i++; continue; }
        if ((!slash && (ch === ',' || ch === '+')) || (slash && ch === '/')) { parts.push(cur); cur = ''; continue; }
        cur += ch;
    }
    parts.push(cur);
    for (const part of parts) {
        const t = part.trim();
        if (t.length > 3 && t.slice(0, 3).toUpperCase() === 'CN=') {
            const v = t.slice(3).replace(/\\(.)/g, '$1').trim();
            if (v !== '') return v;
        }
    }
    return null;
}

// ---------------------------------------------------------------------------------------------------
// Per-component reading

interface CryptoComponent {
    c: Record<string, any>;
    holder: Record<string, any> | null;
    assetType: CbomAssetType;
    /** Judged name, or null. */
    name: string | null;
    /** Judged bom-ref, or null. */
    bomRef: string | null;
    usage: CbomUsage;
    testOnly: boolean;
    key: string;
    /** Algorithms only. */
    canonical?: CanonicalAlgorithm;
    slots?: AlgorithmSlots;
    /** Material only: the resolved algorithm ref target. */
    materialAlgorithm?: RefTarget | null;
}

interface RefTarget { key: string; assetType: CbomAssetType; canonicalName: string | null }

function props(c: Record<string, any>, key: string): Record<string, any> {
    const cp = isObject(c.cryptoProperties) ? c.cryptoProperties : {};
    return isObject(cp[key]) ? cp[key] : {};
}

function algorithmSlotsOf(c: Record<string, any>): AlgorithmSlots {
    const a = props(c, 'algorithmProperties');
    return {
        primitive: judged(a.primitive),
        parameterSetIdentifier: typeof a.parameterSetIdentifier === 'number' ? String(a.parameterSetIdentifier) : judged(a.parameterSetIdentifier),
        mode: judged(a.mode),
        padding: judged(a.padding),
        curve: judged(a.curve)
    };
}

function keyPart(s: string | null | undefined): string {
    return s === null || s === undefined ? '' : cutOutput(s);
}

function nameSuffix(name: string | null): string {
    return `|name=${keyPart(name)}`;
}

function sizeOf(m: Record<string, any>): number | null {
    return intOrNull(m.size);
}

/** The identityKey of a non-algorithm crypto component (3.4); material needs its resolved algorithm. */
function otherKeyOf(x: CryptoComponent): string {
    switch (x.assetType) {
        case CbomAssetType.CERTIFICATE: {
            const cert = props(x.c, 'certificateProperties');
            const subject = judgedText(cert.subjectName);
            if (subject === null) return `certificate${nameSuffix(x.name)}`.toLowerCase();
            const issuer = judgedText(cert.issuerName);
            return `certificate|${keyPart(subject)}|${keyPart(issuer)}|${utcInstant(cert.notValidAfter) ?? ''}`.toLowerCase();
        }
        case CbomAssetType.RELATED_MATERIAL: {
            const m = props(x.c, 'relatedCryptoMaterialProperties');
            const size = sizeOf(m);
            const alg = x.materialAlgorithm ? x.materialAlgorithm.key : '';
            let key = `material|${keyPart(judgedText(m.type))}|${size === null ? '' : String(size)}|${alg}`;
            if (size === null && alg === '') key += nameSuffix(x.name);
            return key.toLowerCase();
        }
        case CbomAssetType.PROTOCOL: {
            const p = props(x.c, 'protocolProperties');
            const type = judgedText(p.type);
            let key = `protocol|${keyPart(type)}|${keyPart(judgedText(p.version))}`;
            const t = type?.toLowerCase();
            if (t === undefined || t === 'other' || t === 'unknown') key += nameSuffix(x.name);
            return key.toLowerCase();
        }
        default:
            return `unknown|${keyPart(x.name)}`.toLowerCase();
    }
}

// ---------------------------------------------------------------------------------------------------
// Assets

interface AssetBuilder {
    first: CryptoComponent;
    components: CryptoComponent[];
    bomRefs: string[];
    bomRefSet: Set<string>;
    occurrences: CbomOccurrence[];
    occurrenceKeys: Set<string>;
    scopes: Set<CbomScope>;
    usages: CbomUsage[];
    usedBy: Set<string>;
    verdicts: CbomToolVerdict[];
    verdictKeys: Set<string>;
}

function newBuilder(first: CryptoComponent): AssetBuilder {
    return {
        first, components: [], bomRefs: [], bomRefSet: new Set(), occurrences: [], occurrenceKeys: new Set(),
        scopes: new Set(), usages: [], usedBy: new Set(), verdicts: [], verdictKeys: new Set()
    };
}

function addComponent(b: AssetBuilder, x: CryptoComponent): void {
    b.components.push(x);
    if (x.bomRef !== null) {
        const ref = cutOutput(x.bomRef);
        if (!b.bomRefSet.has(ref)) { b.bomRefSet.add(ref); b.bomRefs.push(ref); }
    }
    if (!b.usages.includes(x.usage)) b.usages.push(x.usage);
    const evidence = isObject(x.c.evidence) ? x.c.evidence : {};
    for (const o of asArray(evidence.occurrences)) {
        if (!isObject(o)) continue;
        const loc = judged(o.location);
        if (loc === null) continue;
        const location = cutOutput(loc);
        const line = intOrNull(o.line);
        const k = JSON.stringify([location, line, x.usage]);
        if (b.occurrenceKeys.has(k)) continue;
        b.occurrenceKeys.add(k);
        const scope = scopeOf(loc, x.testOnly);
        b.scopes.add(scope);
        if (b.occurrences.length < MAX_ASSET_OCCURRENCES) b.occurrences.push({ location, line, usage: x.usage, scope });
    }
    for (const p of propertiesOf(x.c)) {
        if (!(VERDICT_PREFIXES.some((pre) => p.name.startsWith(pre)) || p.name.endsWith(VERDICT_SUFFIX))) continue;
        const name = cutOutput(safeText(p.name));
        const value = field(p.value);
        const k = JSON.stringify([name, value]);
        if (b.verdictKeys.has(k)) continue;
        b.verdictKeys.add(k);
        if (b.verdicts.length < MAX_ASSET_TOOL_VERDICTS) b.verdicts.push({ name, value });
    }
    if (x.holder) {
        const label = holderLabel(x.holder);
        if (label !== null) b.usedBy.add(label);
    }
}

export function parseCbom(bom: any, bomVersion?: number): ParsedCbomDocument {
    const doc: Record<string, any> = isObject(bom) ? bom : {};
    const version = intOrNull(bomVersion) ?? intOrNull(doc.version) ?? 0;
    const base: ParsedCbomDocument = {
        parserVersion: CBOM_PARSER_VERSION,
        status: CbomParseStatus.PARSED,
        bomVersion: version,
        specVersion: field(doc.specVersion),
        cryptoAssetCount: 0,
        otherComponentCount: 0,
        assetTotal: 0,
        assetsTruncated: false,
        unresolvedRefCount: 0,
        producerKind: CbomProducerKind.UPLOADED,
        producers: [],
        assets: []
    };
    if (!isProcessableCycloneDxSpec(typeof doc.specVersion === 'string' ? doc.specVersion : undefined)) {
        return { ...base, status: CbomParseStatus.UNSUPPORTED_SPEC };
    }

    const walked = walkComponents(doc);
    const crypto: CryptoComponent[] = [];
    for (const w of walked) {
        if (w.c.type !== CRYPTO_ASSET) continue;
        crypto.push({
            c: w.c, holder: w.holder, assetType: assetTypeOf(w.c), name: judged(w.c.name), bomRef: judged(w.c['bom-ref']),
            usage: usageOf(w.c), testOnly: isTestOnly(w.c), key: ''
        });
    }
    base.cryptoAssetCount = crypto.length;
    base.otherComponentCount = walked.length - crypto.length;

    // Keys and the bom-ref map, in the order algorithms, material, certificates, protocols, unknown
    // (first holder of a repeated bom-ref wins).
    let unresolved = 0;
    const refMap = new Map<string, RefTarget>();
    const register = (x: CryptoComponent) => {
        if (x.bomRef !== null && !refMap.has(x.bomRef)) {
            refMap.set(x.bomRef, { key: x.key, assetType: x.assetType, canonicalName: x.canonical?.canonicalName ?? null });
        }
    };
    const resolve = (ref: unknown): RefTarget | null => {
        const r = judged(ref);
        if (r === null) return null;
        const t = refMap.get(r);
        if (!t) { unresolved++; return null; }
        return t;
    };
    for (const x of crypto.filter((y) => y.assetType === CbomAssetType.ALGORITHM)) {
        x.slots = algorithmSlotsOf(x.c);
        x.canonical = canonicalAlgorithm(x.name ?? '', x.slots);
        x.key = algorithmIdentityKey(x.canonical, x.slots, cutOutput);
        register(x);
    }
    for (const x of crypto.filter((y) => y.assetType === CbomAssetType.RELATED_MATERIAL)) {
        const m = props(x.c, 'relatedCryptoMaterialProperties');
        let target: RefTarget | null = null;
        if (m.algorithmRef !== undefined && m.algorithmRef !== null) {
            const r = judged(m.algorithmRef);
            if (r !== null) {
                const t = refMap.get(r);
                if (t && t.assetType === CbomAssetType.ALGORITHM) target = t;
                else unresolved++;
            }
        }
        x.materialAlgorithm = target;
        x.key = otherKeyOf(x);
        register(x);
    }
    for (const type of [CbomAssetType.CERTIFICATE, CbomAssetType.PROTOCOL, CbomAssetType.UNKNOWN]) {
        for (const x of crypto.filter((y) => y.assetType === type)) {
            x.key = otherKeyOf(x);
            register(x);
        }
    }

    // One asset per key, in the order of first appearance.
    const builders = new Map<string, AssetBuilder>();
    for (const x of crypto) {
        let b = builders.get(x.key);
        if (!b) { b = newBuilder(x); builders.set(x.key, b); }
        addComponent(b, x);
    }

    // usedBy through dependencies: the non-crypto component (the root included) whose entry names one of
    // the asset's bom-refs in provides or dependsOn.
    const nonCryptoLabels = new Map<string, string | null>();
    const root = isObject(doc.metadata) && isObject(doc.metadata.component) ? doc.metadata.component : null;
    for (const c of root ? [root, ...walked.map((w) => w.c)] : walked.map((w) => w.c)) {
        if (c.type === CRYPTO_ASSET) continue;
        const ref = judged(c['bom-ref']);
        if (ref !== null && !nonCryptoLabels.has(ref)) nonCryptoLabels.set(ref, holderLabel(c));
    }
    for (const dep of asArray(doc.dependencies)) {
        if (!isObject(dep)) continue;
        const from = judged(dep.ref);
        if (from === null || !nonCryptoLabels.has(from)) continue;
        const label = nonCryptoLabels.get(from);
        if (label === null || label === undefined) continue;
        for (const target of [...asArray(dep.provides), ...asArray(dep.dependsOn)]) {
            const t = judged(target);
            const hit = t !== null ? refMap.get(t) : undefined;
            if (hit) builders.get(hit.key)?.usedBy.add(label);
        }
    }

    const assets: CbomAsset[] = [];
    for (const b of builders.values()) {
        const asset = buildAsset(b, resolve);
        if (assets.length < MAX_CBOM_ASSETS) assets.push(asset);
    }
    // Material refs resolved above; the other refs are counted while the assets are built.
    base.unresolvedRefCount = unresolved;
    base.assetTotal = builders.size;
    base.assetsTruncated = builders.size > MAX_CBOM_ASSETS;
    base.assets = assets;

    const { producers, scanner } = producersOf(doc);
    base.producers = producers;
    const curated = isObject(doc.metadata) && asArray(doc.metadata.properties)
        .some((p) => isObject(p) && p.name === CURATED_PROPERTY && p.value === 'true');
    base.producerKind = curated && scanner ? CbomProducerKind.MIXED
        : curated ? CbomProducerKind.CURATED
        : scanner ? CbomProducerKind.SCANNER
        : CbomProducerKind.UPLOADED;
    return base;
}

function buildAsset(b: AssetBuilder, resolve: (ref: unknown) => RefTarget | null): CbomAsset {
    const x = b.first;
    // Every folded component's refs are read (and counted when they resolve to nothing); the fields
    // come from the first component.
    const resolvedPerComponent = b.components.map((y) => resolveRefsOf(y, resolve));
    const refs = resolvedPerComponent[0];

    let scope = CbomScope.UNKNOWN;
    for (const s of SCOPE_PRIORITY) if (b.scopes.has(s)) { scope = s; break; }

    const usedBy = [...b.usedBy].sort();
    const asset: CbomAsset = {
        identityKey: x.key,
        assetType: x.assetType,
        rawName: x.name === null ? null : cutOutput(x.name),
        displayName: null,
        oid: null,
        bomRefs: b.bomRefs.slice(0, MAX_ASSET_BOM_REFS),
        componentCount: b.components.length,
        scope,
        usages: b.usages,
        occurrences: b.occurrences,
        occurrenceTotal: b.occurrenceKeys.size,
        occurrencesTruncated: b.occurrenceKeys.size > b.occurrences.length,
        usedBy: usedBy.slice(0, MAX_ASSET_USED_BY),
        usedByTotal: usedBy.length,
        toolVerdicts: b.verdicts,
        algorithm: null,
        certificate: null,
        protocol: null,
        material: null
    };
    for (const y of b.components) {
        const oid = judgedText(isObject(y.c.cryptoProperties) ? y.c.cryptoProperties.oid : undefined);
        if (oid !== null) { asset.oid = cutOutput(oid); break; }
    }
    const nameOut = asset.rawName;

    switch (x.assetType) {
        case CbomAssetType.ALGORITHM: {
            const a = props(x.c, 'algorithmProperties');
            const functions = new Set<string>();
            let classical: number | null = null;
            let quantum: number | null = null;
            for (const y of b.components) {
                const ya = props(y.c, 'algorithmProperties');
                for (const f of asArray(ya.cryptoFunctions)) {
                    const v = field(f);
                    if (v !== null) functions.add(v);
                }
                if (classical === null) classical = intOrNull(ya.classicalSecurityLevel);
                if (quantum === null) quantum = intOrNull(ya.nistQuantumSecurityLevel);
            }
            const canonicalName = cutOutput(x.canonical!.canonicalName);
            asset.algorithm = {
                canonicalName,
                family: x.canonical!.family,
                primitive: field(a.primitive),
                parameterSetIdentifier: typeof a.parameterSetIdentifier === 'number' ? String(a.parameterSetIdentifier) : field(a.parameterSetIdentifier),
                curve: field(a.curve),
                mode: field(a.mode),
                padding: field(a.padding),
                cryptoFunctions: [...functions].sort(),
                classicalSecurityLevel: classical,
                nistQuantumSecurityLevel: quantum
            };
            asset.displayName = canonicalName;
            break;
        }
        case CbomAssetType.CERTIFICATE: {
            const cert = props(x.c, 'certificateProperties');
            const subject = judgedText(cert.subjectName);
            const issuer = judgedText(cert.issuerName);
            asset.certificate = {
                subjectName: field(cert.subjectName),
                issuerName: field(cert.issuerName),
                notValidBefore: utcInstant(cert.notValidBefore),
                notValidAfter: utcInstant(cert.notValidAfter),
                signatureAlgorithm: refs.signatureAlgorithm,
                subjectPublicKey: refs.subjectPublicKey,
                format: field(cert.certificateFormat),
                selfSigned: subject !== null && issuer !== null && subject === issuer
            };
            const cn = subject !== null ? commonNameOf(subject) : null;
            asset.displayName = cn !== null ? cutOutput(cn) : nameOut;
            break;
        }
        case CbomAssetType.PROTOCOL: {
            const p = props(x.c, 'protocolProperties');
            asset.protocol = {
                type: field(p.type),
                version: field(p.version),
                cipherSuites: refs.cipherSuites,
                relatedAssets: refs.relatedAssets
            };
            asset.displayName = nameOut;
            break;
        }
        case CbomAssetType.RELATED_MATERIAL: {
            const m = props(x.c, 'relatedCryptoMaterialProperties');
            const securedBy = isObject(m.securedBy) ? m.securedBy : {};
            const alg = x.materialAlgorithm ?? null;
            asset.material = {
                type: field(m.type),
                size: sizeOf(m),
                state: field(m.state),
                format: field(m.format),
                expirationDate: utcInstant(m.expirationDate),
                algorithm: alg ? alg.key : null,
                securedByMechanism: field(securedBy.mechanism),
                securedByAlgorithm: refs.securedByAlgorithm
            };
            const type = judgedText(m.type);
            asset.displayName = alg && alg.canonicalName !== null
                ? cutOutput(cutOutput(alg.canonicalName) + (type !== null ? ' ' + cutOutput(type).replace(/-/g, ' ') : ''))
                : nameOut;
            break;
        }
        default:
            asset.displayName = nameOut;
    }
    return asset;
}

interface ResolvedRefs {
    signatureAlgorithm: string | null;
    subjectPublicKey: string | null;
    securedByAlgorithm: string | null;
    cipherSuites: CbomCipherSuite[];
    relatedAssets: string[];
}

/** The refs of one component (3.4 list, material algorithmRef aside), resolved to identity keys. */
function resolveRefsOf(x: CryptoComponent, resolve: (ref: unknown) => RefTarget | null): ResolvedRefs {
    const out: ResolvedRefs = { signatureAlgorithm: null, subjectPublicKey: null, securedByAlgorithm: null, cipherSuites: [], relatedAssets: [] };
    const present = (v: unknown) => v !== undefined && v !== null;
    switch (x.assetType) {
        case CbomAssetType.CERTIFICATE: {
            const cert = props(x.c, 'certificateProperties');
            if (present(cert.signatureAlgorithmRef)) out.signatureAlgorithm = resolve(cert.signatureAlgorithmRef)?.key ?? null;
            if (present(cert.subjectPublicKeyRef)) out.subjectPublicKey = resolve(cert.subjectPublicKeyRef)?.key ?? null;
            break;
        }
        case CbomAssetType.RELATED_MATERIAL: {
            const m = props(x.c, 'relatedCryptoMaterialProperties');
            const securedBy = isObject(m.securedBy) ? m.securedBy : {};
            if (present(securedBy.algorithmRef)) out.securedByAlgorithm = resolve(securedBy.algorithmRef)?.key ?? null;
            break;
        }
        case CbomAssetType.PROTOCOL: {
            const p = props(x.c, 'protocolProperties');
            for (const suite of asArray(p.cipherSuites)) {
                if (!isObject(suite)) continue;
                const algorithms: string[] = [];
                for (const ref of asArray(suite.algorithms)) {
                    const t = resolve(ref);
                    if (t && !algorithms.includes(t.key)) algorithms.push(t.key);
                }
                if (out.cipherSuites.length < MAX_PROTOCOL_CIPHER_SUITES) out.cipherSuites.push({ name: field(suite.name), algorithms });
            }
            for (const ref of asArray(p.cryptoRefArray)) {
                const t = resolve(ref);
                if (t && !out.relatedAssets.includes(t.key) && out.relatedAssets.length < MAX_PROTOCOL_RELATED_ASSETS) out.relatedAssets.push(t.key);
            }
            break;
        }
        default:
            break;
    }
    return out;
}

/** Producers (3.6): metadata.tools entries without rebom's own, at most MAX_CBOM_PRODUCERS; whether one is a known scanner. */
function producersOf(doc: Record<string, any>): { producers: CbomProducer[]; scanner: boolean } {
    const tools = isObject(doc.metadata) ? doc.metadata.tools : undefined;
    const entries: any[] = Array.isArray(tools) ? tools
        : isObject(tools) ? [...asArray(tools.components), ...asArray(tools.services)] : [];
    const producers: CbomProducer[] = [];
    let scanner = false;
    for (const t of entries) {
        if (!isObject(t) || isRearmToolEntry(t)) continue;
        const name = judged(t.name);
        if (name !== null && KNOWN_CRYPTO_SCANNERS.has(name.trim().toLowerCase())) scanner = true;
        if (producers.length < MAX_CBOM_PRODUCERS) producers.push({ name: name === null ? null : cutOutput(name), version: field(t.version) });
    }
    return { producers, scanner };
}
