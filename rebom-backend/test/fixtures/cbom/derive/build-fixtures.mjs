#!/usr/bin/env node
// Builds the CBOM test fixtures of this directory from the extracted T0 input archive.
//
//   node build-fixtures.mjs --inputs <extracted archive> --out <fixture directory>
//
// Writes scanner/, curated/, every *.expected.tsv and manifest.json (all but its secretCases list,
// which is kept from the manifest already in --out). Reads handwritten/*.cdx.json, secret/* and
// README.txt from --out to hash and count them; never writes them. Standard library only: no network,
// no child process, nothing loaded from the input directory. Two runs give the same bytes.
// Stops with an error when an input or an output breaks one of the rules R1 to R6 of README.txt.

import { createHash } from 'node:crypto';
import { existsSync, mkdirSync, readFileSync, readdirSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';

// ---------------------------------------------------------------------------------------------
// Constants
// ---------------------------------------------------------------------------------------------

const ATTACHMENT = {
  path: 'analysis/cbom-2026-12/attachments/t0-inputs.tar.xz',
  sha256: 'e5a85eba2f5b5f4ed217e09dbe1fffaf0238ec360bc01231ca4602aa4ed2aed1',
};
const SOURCE_COMMITS = { rearm: 'ecf3997', 'rearm-cli': '75d7170' };

const Repo = Object.freeze({ REBOM: 'REBOM', BACKEND: 'BACKEND', CLI: 'CLI', ACTIONS: 'ACTIONS' });
const ALL_REPOS = [Repo.REBOM, Repo.BACKEND, Repo.CLI, Repo.ACTIONS];
const NO_ACTIONS = [Repo.REBOM, Repo.BACKEND, Repo.CLI];
const NO_CLI = [Repo.REBOM, Repo.BACKEND, Repo.ACTIONS];

const Kind = Object.freeze({ DERIVED: 'DERIVED', HANDWRITTEN: 'HANDWRITTEN', EXPECTED: 'EXPECTED' });
const Step = Object.freeze({
  CRYPTO_ONLY: 'CRYPTO_ONLY',
  DROP_VERDICTS: 'DROP_VERDICTS',
  GOLEM_FILTER: 'GOLEM_FILTER',
  AS_IS: 'AS_IS',
  RENAME_ROOT: 'RENAME_ROOT',
  CURATED_FROM_BASELINE: 'CURATED_FROM_BASELINE',
});
const Usage = Object.freeze({
  DIRECT: 'DIRECT', LIBRARY: 'LIBRARY', SUBPROCESS: 'SUBPROCESS', CONFIG: 'CONFIG', PROTOCOL: 'PROTOCOL',
});
const LeftOut = Object.freeze({ MATERIAL: 'MATERIAL', NO_ASSET: 'NO_ASSET' });

// Verdict properties (rule R6): removed from the scanner files.
const VERDICT_PREFIXES = ['cdx:crypto:pqc:', 'cdx:crypto:cnsa:', 'cdx:crypto:agility:'];
const VERDICT_SUFFIXES = [':strength'];
// Properties that state a location, a tool mechanism or a fact of the algorithm: kept.
const KEPT_PROPERTY_NAMES = new Set([
  'cdx:crypto:sourceLocation',
  'cdx:crypto:sourceType',
  'cdx:crypto:primitive',
  'cdx:crypto:orderBits',
  'internal:SrcFile',
  'cdx:golem:crypto:sourceLocation',
  'cdx:golem:crypto:symbol',
  'cdx:golem:crypto:usageScope',
  'cdx:golem:crypto:callstackEngine',
  'cdx:golem:crypto:callstackGranularity',
]);
const KEPT_PROPERTY_PREFIXES = ['cdx:atom:crypto:'];

const ROOT_KEYS = ['type', 'group', 'name', 'version', 'purl', 'bom-ref'];
const TOP_KEYS = ['bomFormat', 'specVersion', 'serialNumber', 'version', 'metadata', 'components', 'dependencies'];
const METADATA_KEYS = ['timestamp', 'tools', 'lifecycles'];

const CURATED_TIMESTAMP = '2026-12-30T00:00:00Z';
const CURATED_SERIALS = {
  backend: 'urn:uuid:00000000-0000-4000-8000-0000000000b1',
  'rebom-backend': 'urn:uuid:00000000-0000-4000-8000-0000000000b2',
  'rearm-cli': 'urn:uuid:00000000-0000-4000-8000-0000000000b3',
};
const NO_ASSET_TOKENS = new Set(['CONSTANT-TIME-COMPARE', 'UNKNOWN-git-transport', 'X509-CERT', 'X509-SPKI']);

// What rebom's validator (CDX.Validation.JsonStrictValidator for the file's own spec version) says
// for each CycloneDX file; the rebom test cbomFixtures.test.ts asserts these values.
const SCHEMA_VALID = {
  'scanner/backend.cbomkit3-beta3.cdx.json': true,
  'scanner/backend.cdxgen13120.crypto.cdx.json': true,
  'scanner/rebom-backend.cdxgen13120.crypto.cdx.json': true,
  'scanner/rearm-cli.cdxgen13120.crypto.unfiltered.cdx.json': true,
  'scanner/rearm-cli.cdxgen13120.crypto.cdx.json': true,
  'scanner/image.trivy0770.cdx.json': true,
  'curated/backend.curated.cdx.json': true,
  'curated/rebom-backend.curated.cdx.json': true,
  'curated/rearm-cli.curated.cdx.json': true,
  'handwritten/nested-crypto.cdx.json': true,
  'secret/secret-value.cdx.json': true,
  'secret/key-block-in-string.cdx.json': true,
  'secret/jwk-private.cdx.json': true,
  'secret/go-key-literal.cdx.json': true,
  'secret/secret-as-other.json': true,
  'secret/bare-pem-header.cdx.json': true,
  'secret/public-material.cdx.json': true,
};

const HASH_ALG = 'sha256';

// ---------------------------------------------------------------------------------------------
// Helpers
// ---------------------------------------------------------------------------------------------

function fail(message) {
  throw new Error(message);
}

function sha256(bytes) {
  return createHash(HASH_ALG).update(bytes).digest('hex');
}

function hex4(code) {
  return '\\u' + code.toString(16).padStart(4, '0');
}

/** JSON.stringify with two-space indent, a final newline, and every character above U+007F as \uXXXX. */
function serialize(doc) {
  const text = JSON.stringify(doc, null, 2) + '\n';
  return text.replace(/[\u0080-\uffff]/g, (c) => hex4(c.charCodeAt(0)));
}

/** tsv field encoding: every UTF-16 unit outside U+0020..U+007E, and the backslash, as \uXXXX. */
function encodeField(value) {
  let out = '';
  for (let i = 0; i < value.length; i++) {
    const code = value.charCodeAt(i);
    out += code < 0x20 || code > 0x7e || code === 0x5c ? hex4(code) : value[i];
  }
  return out;
}

function byteCompare(a, b) {
  return a < b ? -1 : a > b ? 1 : 0;
}

function pick(obj, keys) {
  const out = {};
  for (const k of keys) {
    if (obj !== undefined && obj !== null && Object.prototype.hasOwnProperty.call(obj, k)) out[k] = obj[k];
  }
  return out;
}

function sortedObject(obj) {
  const out = {};
  for (const k of Object.keys(obj).sort(byteCompare)) out[k] = obj[k];
  return out;
}

function parseArgs(argv) {
  const args = {};
  for (let i = 0; i < argv.length; i += 2) {
    const key = argv[i];
    const value = argv[i + 1];
    if (key !== '--inputs' && key !== '--out') fail(`unknown argument ${key}`);
    if (value === undefined) fail(`missing value for ${key}`);
    args[key.slice(2)] = value;
  }
  if (!args.inputs || !args.out) fail('usage: node build-fixtures.mjs --inputs <dir> --out <dir>');
  return args;
}

/** Walks components at any depth; calls fn(component, depth). */
function walkComponents(components, fn, depth = 0) {
  for (const c of components ?? []) {
    fn(c, depth);
    walkComponents(c.components, fn, depth + 1);
  }
}

/** Calls fn(value, key) for every string, key or value, anywhere in a JSON value. */
function walkStrings(value, fn) {
  if (typeof value === 'string') {
    fn(value);
  } else if (Array.isArray(value)) {
    for (const v of value) walkStrings(v, fn);
  } else if (value !== null && typeof value === 'object') {
    for (const [k, v] of Object.entries(value)) {
      fn(k);
      walkStrings(v, fn);
    }
  }
}

function isVerdictName(name) {
  return VERDICT_PREFIXES.some((p) => name.startsWith(p)) || VERDICT_SUFFIXES.some((s) => name.endsWith(s));
}

function isKeptName(name) {
  return KEPT_PROPERTY_NAMES.has(name) || KEPT_PROPERTY_PREFIXES.some((p) => name.startsWith(p));
}

// ---------------------------------------------------------------------------------------------
// Steps
// ---------------------------------------------------------------------------------------------

function guardFlat(doc, label) {
  for (const c of doc.components ?? []) {
    if (Array.isArray(c.components)) fail(`${label}: input has a nested components array (${c['bom-ref'] ?? c.name})`);
  }
}

function isGolemIdentifier(c) {
  const rcm = c.cryptoProperties?.relatedCryptoMaterialProperties;
  return (
    c.type === 'cryptographic-asset' &&
    c.cryptoProperties?.assetType === 'related-crypto-material' &&
    !rcm?.algorithmRef &&
    !rcm?.value &&
    typeof c.name === 'string' &&
    /^[A-Za-z_][A-Za-z0-9_]*$/.test(c.name)
  );
}

function golemFilter(doc) {
  const before = doc.components.length;
  const out = { ...doc, components: doc.components.filter((c) => !isGolemIdentifier(c)) };
  return { doc: out, dropped: before - out.components.length };
}

function dropVerdicts(component, label) {
  if (!Array.isArray(component.properties)) return { component, dropped: 0 };
  const kept = [];
  let dropped = 0;
  for (const p of component.properties) {
    if (isVerdictName(p.name)) {
      dropped++;
    } else if (isKeptName(p.name)) {
      kept.push(p);
    } else {
      fail(`${label}: property name ${p.name} is in neither the kept nor the removed list`);
    }
  }
  const out = { ...component };
  if (kept.length > 0) out.properties = kept;
  else delete out.properties;
  return { component: out, dropped };
}

function cryptoOnly(doc, label) {
  const rootRef = doc.metadata?.component?.['bom-ref'];
  const kept = [];
  let droppedProps = 0;
  let droppedFrom = 0;
  for (const c of doc.components ?? []) {
    if (c.type !== 'cryptographic-asset') continue;
    const r = dropVerdicts(c, label);
    if (r.dropped > 0) {
      droppedProps += r.dropped;
      droppedFrom++;
    }
    kept.push(r.component);
  }
  const keptRefs = new Set(kept.map((c) => c['bom-ref']).filter((r) => r !== undefined));
  const metadata = pick(doc.metadata, METADATA_KEYS);
  if (doc.metadata?.component) metadata.component = pick(doc.metadata.component, ROOT_KEYS);
  const dependencies = [];
  for (const d of doc.dependencies ?? []) {
    const isRoot = d.ref === rootRef;
    if (!isRoot && !keptRefs.has(d.ref)) continue;
    const entry = { ref: d.ref };
    for (const field of ['dependsOn', 'provides']) {
      if (Array.isArray(d[field])) {
        const refs = d[field].filter((r) => keptRefs.has(r));
        if (refs.length > 0) entry[field] = refs;
      }
    }
    if (!isRoot && !entry.dependsOn && !entry.provides) continue;
    dependencies.push(entry);
  }
  const out = {};
  for (const k of TOP_KEYS) {
    if (k === 'metadata') out.metadata = metadata;
    else if (k === 'components') out.components = kept;
    else if (k === 'dependencies') out.dependencies = dependencies;
    else if (doc[k] !== undefined) out[k] = doc[k];
  }
  return { doc: out, droppedProperties: { count: droppedProps, components: droppedFrom } };
}

// ---------------------------------------------------------------------------------------------
// Curated sample
// ---------------------------------------------------------------------------------------------

const ALG = (name, primitive) => ({ name, cryptoProperties: { assetType: 'algorithm', algorithmProperties: { primitive } } });
const PROTO = (name, type, version) => {
  const protocolProperties = { type };
  if (version !== undefined) protocolProperties.version = version;
  return { name, cryptoProperties: { assetType: 'protocol', protocolProperties } };
};

const NAME_MAP = (() => {
  const m = new Map();
  for (const t of ['SHA-1', 'SHA-256', 'SHA-384', 'SHA-512', 'SHA3-256', 'SHA3-384', 'SHA3-512',
    'BLAKE2b-256', 'BLAKE2b-384', 'BLAKE2b-512', 'MD4', 'MD5']) m.set(t, () => [ALG(t, 'hash')]);
  m.set('HMAC-SHA256', () => [ALG('HMAC-SHA-256', 'mac')]);
  m.set('JWT-HS256', () => [ALG('HMAC-SHA-256', 'mac')]);
  m.set('HMAC-MD5', () => [ALG('HMAC-MD5', 'mac')]);
  m.set('HKDF-SHA256', () => [ALG('HKDF-SHA-256', 'kdf')]);
  m.set('PBKDF2-HMAC-SHA1', () => [ALG('PBKDF2-SHA-1', 'kdf')]);
  m.set('PBKDF2-HMAC-SHA256', () => [ALG('PBKDF2-SHA-256', 'kdf')]);
  m.set('Argon2id', () => [ALG('Argon2id', 'kdf')]);
  m.set('AES-256-GCM', () => [ALG('AES-256-GCM', 'ae')]);
  m.set('DES', () => [ALG('DES', 'block-cipher')]);
  m.set('Ed25519', () => [ALG('Ed25519', 'signature')]);
  for (const [t, n] of [['P256', 'P-256'], ['P384', 'P-384'], ['P521', 'P-521']]) {
    m.set(`ECDSA-${t}`, () => [ALG(`ECDSA-${n}`, 'signature')]);
    m.set(`ECDH-${t}`, () => [ALG(`ECDH-${n}`, 'key-agree')]);
  }
  m.set('JWT-ES256', () => [ALG('ECDSA-P-256-SHA-256', 'signature')]);
  m.set('JWT-ES384', () => [ALG('ECDSA-P-384-SHA-384', 'signature')]);
  m.set('JWT-ES512', () => [ALG('ECDSA-P-521-SHA-512', 'signature')]);
  for (const b of ['256', '384', '512']) {
    m.set(`JWT-RS${b}`, () => [ALG(`RSA-PKCS1-1.5-SHA-${b}`, 'signature')]);
    m.set(`JWT-PS${b}`, () => [ALG(`RSA-PSS-SHA-${b}`, 'signature')]);
  }
  m.set('X25519', () => [ALG('x25519', 'key-agree')]);
  for (const t of ['SecP256r1MLKEM768', 'SecP384r1MLKEM1024', 'X25519MLKEM768']) m.set(t, () => [ALG(t, 'key-agree')]);
  m.set('CSPRNG', () => [ALG('CSPRNG', 'drbg')]);
  m.set('TLS', (versions) => {
    const list = versions.split(',').map((v) => v.trim()).filter((v) => v !== '');
    if (list.length === 0) return [PROTO('TLS', 'tls')];
    return list.map((v) => PROTO(`TLSv${v}`, 'tls', v));
  });
  m.set('SCRAM-SHA-256', () => [PROTO('SCRAM-SHA-256', 'other')]);
  m.set('PGP', () => [PROTO('OpenPGP', 'other')]);
  m.set('SSH-SIG', () => [PROTO('SSHSIG', 'other')]);
  return m;
})();

const READ_COLUMNS = ['scope', 'kind', 'algorithm', 'file', 'line', 'versions'];

function readBaseline(text, label) {
  const lines = text.split('\n').filter((l) => l !== '');
  const header = lines[0].split('\t');
  const idx = {};
  for (const col of READ_COLUMNS) {
    const i = header.indexOf(col);
    if (i < 0) fail(`${label}: column ${col} missing`);
    idx[col] = i;
  }
  return lines.slice(1).map((line, n) => {
    const cells = line.split('\t');
    if (cells.length !== header.length) fail(`${label}: line ${n + 2} has ${cells.length} cells, header ${header.length}`);
    const row = {};
    for (const col of READ_COLUMNS) row[col] = cells[idx[col]];
    return row;
  });
}

function buildCurated(target, rows, root) {
  const product = rows.filter((r) => r.scope === 'product');
  const leftOut = { [LeftOut.MATERIAL]: 0, [LeftOut.NO_ASSET]: 0 };
  const assets = new Map();
  let used = 0;
  for (const r of product) {
    if (r.kind === 'material') {
      leftOut[LeftOut.MATERIAL]++;
      continue;
    }
    if (NO_ASSET_TOKENS.has(r.algorithm)) {
      leftOut[LeftOut.NO_ASSET]++;
      continue;
    }
    const usage = Usage[r.kind.toUpperCase()];
    if (!usage) fail(`curated ${target}: kind ${r.kind} has no usage value`);
    const make = NAME_MAP.get(r.algorithm);
    if (!make) fail(`curated ${target}: algorithm token ${r.algorithm} is not in the name table`);
    if (r.line !== '' && !/^[0-9]+$/.test(r.line)) fail(`curated ${target}: line ${r.line} is not a number`);
    used++;
    for (const a of make(r.versions)) {
      const ref = `curated/${a.name}/${usage.toLowerCase()}`;
      if (!assets.has(ref)) assets.set(ref, { ref, usage, asset: a, occ: new Map() });
      const occ = { location: r.file };
      if (r.line !== '') occ.line = Number(r.line);
      assets.get(ref).occ.set(`${r.file}\t${r.line}`, occ);
    }
  }
  const refs = [...assets.keys()].sort(byteCompare);
  const components = refs.map((ref) => {
    const a = assets.get(ref);
    const occurrences = [...a.occ.values()].sort(
      (x, y) => byteCompare(x.location, y.location) || (x.line ?? -1) - (y.line ?? -1));
    return {
      type: 'cryptographic-asset',
      'bom-ref': ref,
      name: a.asset.name,
      cryptoProperties: a.asset.cryptoProperties,
      properties: [{ name: 'reliza:cbom:usage', value: a.usage }],
      evidence: { occurrences },
    };
  });
  const doc = {
    bomFormat: 'CycloneDX',
    specVersion: '1.6',
    serialNumber: CURATED_SERIALS[target],
    version: 1,
    metadata: {
      timestamp: CURATED_TIMESTAMP,
      component: root,
      properties: [{ name: 'reliza:cbom:curated', value: 'true' }],
    },
    components,
    dependencies: [{ ref: root['bom-ref'], provides: refs }],
  };
  return { doc, rows: { product: product.length, used, leftOut } };
}

// ---------------------------------------------------------------------------------------------
// Expected lists and counts
// ---------------------------------------------------------------------------------------------

function expectedRows(doc) {
  const rows = new Map();
  walkComponents(doc.components, (c) => {
    if (c.type !== 'cryptographic-asset') return;
    for (const o of c.evidence?.occurrences ?? []) {
      const file = encodeField(String(o.location ?? ''));
      const line = o.line === undefined || o.line === null ? '' : String(o.line);
      const name = encodeField(String(c.name ?? ''));
      rows.set(`${file}\t${line}\t${name}`, { file, line, name });
    }
  });
  return [...rows.values()].sort((a, b) => byteCompare(a.file, b.file)
    || (a.line === '' ? -1 : Number(a.line)) - (b.line === '' ? -1 : Number(b.line))
    || byteCompare(a.name, b.name));
}

function expectedTsv(doc) {
  const rows = expectedRows(doc);
  return { text: 'file\tline\tname\n' + rows.map((r) => `${r.file}\t${r.line}\t${r.name}\n`).join(''), count: rows.length };
}

function counts(doc, rowCount) {
  const byAssetType = {};
  const byDepth = {};
  let crypto = 0;
  let other = 0;
  walkComponents(doc.components, (c, depth) => {
    if (c.type === 'cryptographic-asset') {
      crypto++;
      const t = c.cryptoProperties?.assetType ?? 'unknown';
      byAssetType[t] = (byAssetType[t] ?? 0) + 1;
      byDepth[String(depth)] = (byDepth[String(depth)] ?? 0) + 1;
    } else {
      other++;
    }
  });
  return { cryptoAssets: crypto, byAssetType: sortedObject(byAssetType), byDepth: sortedObject(byDepth),
    otherComponents: other, expectedRows: rowCount };
}

// ---------------------------------------------------------------------------------------------
// Rules R1 to R6
// ---------------------------------------------------------------------------------------------

const R2_PATH = /(^|[ "'=:\t\n])(\/home\/|\/root\/|\/tmp\/|\/Users\/|\/img\/)/;
const R2_WORD = /saas|claude/i;

function checkR1(doc, label) {
  walkStrings(doc, (s) => {
    if (s.includes('PRIVATE KEY')) fail(`R1 ${label}: a string contains PRIVATE KEY`);
  });
  walkComponents(doc.components, (c) => {
    const rcm = c.cryptoProperties?.relatedCryptoMaterialProperties;
    if (c.cryptoProperties?.assetType === 'related-crypto-material' && rcm && rcm.value !== undefined) {
      fail(`R1 ${label}: related-crypto-material ${c['bom-ref'] ?? c.name} has a value`);
    }
  });
}

function checkR2Text(text, label) {
  if (R2_PATH.test(text)) fail(`R2 ${label}: a local path prefix`);
  if (R2_WORD.test(text)) fail(`R2 ${label}: a forbidden word`);
}

function checkR2Json(doc, label) {
  walkStrings(doc, (s) => checkR2Text(s, label));
}

function checkR3(bytes, label) {
  for (let i = 0; i < bytes.length; i++) {
    if (bytes[i] > 0x7f) fail(`R3 ${label}: non-ASCII byte at ${i}`);
    if (bytes[i] === 0x0d) fail(`R3 ${label}: CR at ${i}`);
  }
  if (bytes.length === 0 || bytes[bytes.length - 1] !== 0x0a) fail(`R3 ${label}: no final newline`);
}

function cryptoRefs(cp) {
  const refs = [];
  const push = (r) => { if (typeof r === 'string') refs.push(r); };
  push(cp?.relatedCryptoMaterialProperties?.algorithmRef);
  push(cp?.relatedCryptoMaterialProperties?.securedBy?.algorithmRef);
  push(cp?.certificateProperties?.signatureAlgorithmRef);
  push(cp?.certificateProperties?.subjectPublicKeyRef);
  for (const s of cp?.protocolProperties?.cipherSuites ?? []) for (const r of s.algorithms ?? []) push(r);
  for (const r of cp?.protocolProperties?.cryptoRefArray ?? []) push(r);
  return refs;
}

function checkR4(doc, label) {
  const known = new Set();
  if (doc.metadata?.component?.['bom-ref']) known.add(doc.metadata.component['bom-ref']);
  walkComponents(doc.components, (c) => { if (c['bom-ref']) known.add(c['bom-ref']); });
  const need = (r, where) => { if (!known.has(r)) fail(`R4 ${label}: ${where} ${r} does not resolve`); };
  for (const d of doc.dependencies ?? []) {
    need(d.ref, 'ref');
    for (const r of d.dependsOn ?? []) need(r, 'dependsOn');
    for (const r of d.provides ?? []) need(r, 'provides');
  }
  walkComponents(doc.components, (c) => { for (const r of cryptoRefs(c.cryptoProperties)) need(r, 'cryptoProperties ref'); });
}

const R5_TOP = ['bomFormat', 'specVersion', 'serialNumber', 'version', 'metadata', 'components', 'dependencies'];
const R5_COMPONENT = ['type', 'bom-ref', 'name', 'cryptoProperties', 'properties', 'evidence'];

function checkR5(doc, label) {
  const only = (obj, keys, where) => {
    for (const k of Object.keys(obj)) if (!keys.includes(k)) fail(`R5 ${label}: ${where} has ${k}`);
  };
  only(doc, R5_TOP, 'document');
  only(doc.metadata, ['timestamp', 'component', 'properties'], 'metadata');
  for (const c of doc.components) {
    only(c, R5_COMPONENT, 'component');
    only(c.evidence, ['occurrences'], 'evidence');
    for (const o of c.evidence.occurrences) only(o, ['location', 'line'], 'occurrence');
    if (c.properties.length !== 1 || c.properties[0].name !== 'reliza:cbom:usage') fail(`R5 ${label}: properties`);
  }
}

function checkR6(doc, label) {
  const check = (c, where) => {
    for (const p of c?.properties ?? []) {
      if (typeof p.name === 'string' && isVerdictName(p.name)) fail(`R6 ${label}: ${where} has ${p.name}`);
    }
  };
  check(doc.metadata?.component, 'metadata.component');
  walkComponents(doc.components, (c) => check(c, c['bom-ref'] ?? c.name));
}

// ---------------------------------------------------------------------------------------------
// Main
// ---------------------------------------------------------------------------------------------

function main() {
  const args = parseArgs(process.argv.slice(2));
  const inDir = args.inputs;
  const outDir = args.out;

  const inputs = new Map();
  const readInput = (path) => {
    if (!inputs.has(path)) {
      const bytes = readFileSync(join(inDir, path));
      inputs.set(path, { bytes, sha256: sha256(bytes) });
    }
    return inputs.get(path);
  };
  const readInputJson = (path) => {
    const doc = JSON.parse(readInput(path).bytes.toString('utf8'));
    guardFlat(doc, path);
    return doc;
  };

  const written = new Map(); // path -> { bytes, doc? }
  const entries = [];
  const put = (path, text, doc) => {
    const bytes = Buffer.from(text, 'utf8');
    written.set(path, { bytes, doc });
    return bytes;
  };

  // Scanner files
  const cdxgen = [
    { target: 'backend', language: 'java', input: 'agents/a8-rerun/out/backend.cdxgen13120-excl.cdx.json',
      out: 'scanner/backend.cdxgen13120.crypto' },
    { target: 'rebom-backend', language: 'js', input: 'agents/a8-rerun/out/rebom-backend.cdxgen13120-excl.cdx.json',
      out: 'scanner/rebom-backend.cdxgen13120.crypto' },
    { target: 'rearm-cli', language: 'go', input: 'agents/a8-rerun/out/rearm-cli.cdxgen13120-excl.cdx.json',
      out: 'scanner/rearm-cli.cdxgen13120.crypto.unfiltered' },
    { target: 'rearm-cli', language: 'go', input: 'agents/a8-rerun/out/rearm-cli.cdxgen13120-excl.cdx.json',
      out: 'scanner/rearm-cli.cdxgen13120.crypto', golem: true },
  ];
  const roots = {};
  const derived = [];
  for (const f of cdxgen) {
    let doc = readInputJson(f.input);
    const steps = [];
    let golemDropped;
    if (f.golem) {
      const g = golemFilter(doc);
      doc = g.doc;
      golemDropped = g.dropped;
      steps.push(Step.GOLEM_FILTER);
    }
    const r = cryptoOnly(doc, f.out);
    steps.push(Step.CRYPTO_ONLY, Step.DROP_VERDICTS);
    roots[f.target] = r.doc.metadata.component;
    const extra = { droppedProperties: r.droppedProperties };
    if (golemDropped !== undefined) extra.golemFilter = { droppedComponents: golemDropped };
    derived.push({ ...f, doc: r.doc, steps, extra, in: ALL_REPOS, rules: ['R1', 'R4', 'R6'] });
  }
  {
    const input = 'evidence/generation/backend.cbomkit3-beta3.cdx.json';
    derived.push({ target: 'backend', language: 'java', input, out: 'scanner/backend.cbomkit3-beta3',
      doc: readInputJson(input), steps: [Step.AS_IS], extra: {}, in: NO_ACTIONS, rules: ['R1', 'R6'] });
  }
  {
    const input = 'agents/a7-bench/out/image.trivy0770-pub.cdx.json';
    const doc = readInputJson(input);
    const name = doc.metadata?.component?.name;
    if (typeof name !== 'string' || !name.startsWith('/img/')) fail(`${input}: unexpected root name`);
    doc.metadata.component.name = name.slice('/img/'.length);
    derived.push({ target: 'image', input, out: 'scanner/image.trivy0770', doc, steps: [Step.RENAME_ROOT],
      extra: {}, in: NO_ACTIONS, rules: ['R1', 'R6'] });
  }

  // Curated files
  const curatedRows = {};
  for (const target of ['backend', 'rebom-backend', 'rearm-cli']) {
    const input = `baseline3/final/${target}/baseline.tsv`;
    const rows = readBaseline(readInput(input).bytes.toString('utf8'), input);
    const c = buildCurated(target, rows, roots[target]);
    curatedRows[target] = c.rows;
    derived.push({ target, input, out: `curated/${target}.curated`, doc: c.doc, steps: [Step.CURATED_FROM_BASELINE],
      extra: {}, in: ALL_REPOS, rules: ['R1', 'R4', 'R5', 'R6'] });
  }

  // Derived documents and their lists
  for (const d of derived) {
    const path = `${d.out}.cdx.json`;
    for (const rule of d.rules) ({ R1: checkR1, R4: checkR4, R5: checkR5, R6: checkR6 })[rule](d.doc, path);
    checkR2Json(d.doc, path);
    const bytes = put(path, serialize(d.doc), d.doc);
    const tsvPath = `${d.out}.expected.tsv`;
    const tsv = expectedTsv(d.doc);
    put(tsvPath, tsv.text);
    const entry = { path, sha256: sha256(bytes), in: d.in, kind: Kind.DERIVED,
      input: { path: d.input, sha256: inputs.get(d.input).sha256 }, steps: d.steps, ...d.extra };
    if (d.language) entry.language = d.language;
    entry.target = d.target;
    entry.specVersion = d.doc.specVersion;
    entry.schemaValid = schemaValid(path);
    entry.counts = counts(d.doc, tsv.count);
    entry.expected = tsvPath;
    entries.push(entry);
    entries.push(tsvEntry(tsvPath, path, d.in, written));
  }

  // Hand-written documents, read from --out
  {
    const path = 'handwritten/nested-crypto.cdx.json';
    const bytes = readFileSync(join(outDir, path));
    const doc = JSON.parse(bytes.toString('utf8'));
    checkR1(doc, path);
    checkR2Json(doc, path);
    checkR4(doc, path);
    written.set(path, { bytes, doc, handwritten: true });
    const tsvPath = 'handwritten/nested-crypto.expected.tsv';
    const tsv = expectedTsv(doc);
    put(tsvPath, tsv.text);
    entries.push({ path, sha256: sha256(bytes), in: NO_ACTIONS, kind: Kind.HANDWRITTEN, specVersion: doc.specVersion,
      schemaValid: schemaValid(path), counts: counts(doc, tsv.count), expected: tsvPath });
    entries.push(tsvEntry(tsvPath, path, NO_ACTIONS, written));
  }
  const secretDir = join(outDir, 'secret');
  for (const name of readdirSync(secretDir).sort(byteCompare)) {
    const path = `secret/${name}`;
    const bytes = readFileSync(join(secretDir, name));
    const doc = JSON.parse(bytes.toString('utf8'));
    checkR2Json(doc, path);
    checkR6(doc, path);
    written.set(path, { bytes, doc, handwritten: true });
    const entry = { path, sha256: sha256(bytes), in: NO_CLI, kind: Kind.HANDWRITTEN };
    if (doc.bomFormat === 'CycloneDX') {
      entry.specVersion = doc.specVersion;
      entry.schemaValid = schemaValid(path);
    }
    entries.push(entry);
  }
  {
    const path = 'README.txt';
    const bytes = readFileSync(join(outDir, path));
    checkR2Text(bytes.toString('utf8'), path);
    written.set(path, { bytes, handwritten: true });
    entries.push({ path, sha256: sha256(bytes), in: ALL_REPOS, kind: Kind.HANDWRITTEN });
  }

  entries.sort((a, b) => byteCompare(a.path, b.path));

  // Manifest
  const manifestPath = join(outDir, 'manifest.json');
  const previous = existsSync(manifestPath) ? JSON.parse(readFileSync(manifestPath, 'utf8')) : {};
  const manifest = {
    schema: 1,
    attachment: ATTACHMENT,
    sourceCommits: SOURCE_COMMITS,
    droppedPropertyNames: { prefixes: VERDICT_PREFIXES, suffixes: VERDICT_SUFFIXES },
    files: entries,
    curatedRows,
    secretCases: previous.secretCases ?? [],
  };
  for (const e of entries) for (const r of e.in) if (!ALL_REPOS.includes(r)) fail(`unknown repository token ${r}`);
  const manifestText = serialize(manifest);
  checkR2Text(manifestText, 'manifest.json');

  // R3 over everything this directory will hold
  for (const [path, w] of written) checkR3(w.bytes, path);
  checkR3(Buffer.from(manifestText, 'utf8'), 'manifest.json');

  // Write
  for (const [path, w] of written) {
    if (w.handwritten) continue;
    const target = join(outDir, path);
    mkdirSync(dirname(target), { recursive: true });
    writeFileSync(target, w.bytes);
  }
  writeFileSync(manifestPath, manifestText);
  process.stdout.write(`wrote ${[...written.values()].filter((w) => !w.handwritten).length + 1} files to ${outDir}\n`);
}

function schemaValid(path) {
  if (!Object.prototype.hasOwnProperty.call(SCHEMA_VALID, path)) fail(`no schemaValid value recorded for ${path}`);
  return SCHEMA_VALID[path];
}

function tsvEntry(tsvPath, of, repos, written) {
  return { path: tsvPath, sha256: sha256(written.get(tsvPath).bytes), in: repos, kind: Kind.EXPECTED, of };
}

main();
