import { describe, it, expect } from 'vitest';
import { createHash } from 'node:crypto';
import { readFileSync, readdirSync, statSync } from 'node:fs';
import { join, relative, sep } from 'node:path';
import * as CDX from '@cyclonedx/cyclonedx-library';

// CBOM fixtures (CBOM-1): checks the committed files of test/fixtures/cbom against manifest.json,
// against the counts of the design written here as literals, and against rules R1 to R6 of its
// README.txt. No database, no OCI. The secret-material predicates below are test helpers only: they
// are not the upload gate, and no production code may import them.

const DIR = join(__dirname, '..', 'fixtures', 'cbom');
const REPO_TOKENS = ['REBOM', 'BACKEND', 'CLI', 'ACTIONS'];
const OWN_TOKEN = 'REBOM';
const SECRET_TYPES = ['private-key', 'secret-key', 'key', 'shared-secret', 'seed', 'password', 'credential', 'token'];
const USAGES = ['DIRECT', 'LIBRARY', 'SUBPROCESS', 'CONFIG', 'PROTOCOL'];
const ROOT_KEYS = ['type', 'group', 'name', 'version', 'purl', 'bom-ref'];
const VERDICT_PREFIXES = ['cdx:crypto:pqc:', 'cdx:crypto:cnsa:', 'cdx:crypto:agility:'];
const VERDICT_SUFFIX = ':strength';

type Json = any;

const manifest: Json = JSON.parse(readFileSync(join(DIR, 'manifest.json'), 'utf8'));
const readText = (p: string) => readFileSync(join(DIR, p), 'utf8');
const readJson = (p: string): Json => JSON.parse(readText(p));

function listFiles(dir: string): string[] {
	const out: string[] = [];
	for (const name of readdirSync(dir)) {
		const full = join(dir, name);
		if (statSync(full).isDirectory()) out.push(...listFiles(full));
		else out.push(relative(DIR, full).split(sep).join('/'));
	}
	return out.sort();
}

const ALL_FILES = listFiles(DIR);
const FIXTURE_DOCS = ALL_FILES.filter((p) => p.endsWith('.json') && p !== 'manifest.json');
const CDX_OUTSIDE_SECRET = ALL_FILES.filter((p) => p.endsWith('.cdx.json') && !p.startsWith('secret/'));
const OUTSIDE_SECRET_DOCS = FIXTURE_DOCS.filter((p) => !p.startsWith('secret/'));
const TSV_FILES = ALL_FILES.filter((p) => p.endsWith('.expected.tsv'));

function walkComponents(components: Json[] | undefined, fn: (c: Json, depth: number) => void, depth = 0) {
	for (const c of components ?? []) {
		fn(c, depth);
		walkComponents(c.components, fn, depth + 1);
	}
}

/** Calls fn(string, pointer, parent, key) for every string value; keys too when withKeys. */
function walkStrings(value: Json, fn: (s: string, pointer: string, parent: Json, key: string | number) => void,
	pointer = '', parent: Json = null, key: string | number = '') {
	if (typeof value === 'string') fn(value, pointer, parent, key);
	else if (Array.isArray(value)) value.forEach((v, i) => walkStrings(v, fn, `${pointer}/${i}`, value, i));
	else if (value !== null && typeof value === 'object') {
		for (const [k, v] of Object.entries(value)) {
			walkStrings(v, fn, `${pointer}/${k.replace(/~/g, '~0').replace(/\//g, '~1')}`, value, k);
		}
	}
}

function allKeysAndStrings(value: Json): string[] {
	const out: string[] = [];
	const walk = (v: Json) => {
		if (typeof v === 'string') out.push(v);
		else if (Array.isArray(v)) v.forEach(walk);
		else if (v !== null && typeof v === 'object') for (const [k, x] of Object.entries(v)) { out.push(k); walk(x); }
	};
	walk(value);
	return out;
}

function resolvePointer(doc: Json, pointer: string): Json {
	let cursor = doc;
	for (const seg of pointer.split('/').slice(1).map((s) => s.replace(/~1/g, '/').replace(/~0/g, '~'))) {
		if (cursor === null || cursor === undefined) return undefined;
		cursor = Array.isArray(cursor) ? cursor[Number(seg)] : cursor[seg];
	}
	return cursor;
}

function hex4(code: number) {
	return '\\u' + code.toString(16).padStart(4, '0');
}

function encodeField(value: string): string {
	let out = '';
	for (let i = 0; i < value.length; i++) {
		const code = value.charCodeAt(i);
		out += code < 0x20 || code > 0x7e || code === 0x5c ? hex4(code) : value[i];
	}
	return out;
}

function recomputeTsv(doc: Json): string {
	const rows = new Map<string, { file: string; line: string; name: string }>();
	walkComponents(doc.components, (c) => {
		if (c.type !== 'cryptographic-asset') return;
		for (const o of c.evidence?.occurrences ?? []) {
			const file = encodeField(String(o.location ?? ''));
			const line = o.line === undefined || o.line === null ? '' : String(o.line);
			const name = encodeField(String(c.name ?? ''));
			rows.set(`${file}\t${line}\t${name}`, { file, line, name });
		}
	});
	const cmp = (a: string, b: string) => (a < b ? -1 : a > b ? 1 : 0);
	const num = (l: string) => (l === '' ? -1 : Number(l));
	const sorted = [...rows.values()].sort((a, b) => cmp(a.file, b.file) || num(a.line) - num(b.line) || cmp(a.name, b.name));
	return 'file\tline\tname\n' + sorted.map((r) => `${r.file}\t${r.line}\t${r.name}\n`).join('');
}

function countDoc(doc: Json) {
	const byAssetType: Record<string, number> = {};
	const byDepth: Record<string, number> = {};
	let cryptoAssets = 0;
	let otherComponents = 0;
	walkComponents(doc.components, (c, depth) => {
		if (c.type === 'cryptographic-asset') {
			cryptoAssets++;
			const t = c.cryptoProperties?.assetType ?? 'unknown';
			byAssetType[t] = (byAssetType[t] ?? 0) + 1;
			byDepth[String(depth)] = (byDepth[String(depth)] ?? 0) + 1;
		} else {
			otherComponents++;
		}
	});
	return { cryptoAssets, byAssetType, byDepth, otherComponents };
}

const entryOf = (path: string): Json => manifest.files.find((f: Json) => f.path === path);

// Secret-material predicates (test helpers, not the gate).
const PEM_PRIVATE = /-----BEGIN [A-Z ]*PRIVATE KEY-----\r?\n[A-Za-z0-9+/=]+\r?\n/;
function isPemPrivateKey(s: string): boolean {
	return PEM_PRIVATE.test(s);
}
function isJwkPrivate(s: string): boolean {
	try {
		const v = JSON.parse(s);
		return v !== null && typeof v === 'object' && !Array.isArray(v) && typeof v.d === 'string';
	} catch {
		return false;
	}
}
function isTypeValue(parent: Json, key: string | number): boolean {
	return key === 'value' && parent !== null && typeof parent === 'object' && SECRET_TYPES.includes(parent.type);
}

describe('CBOM fixtures', () => {
	it('case 1: manifest and files agree', () => {
		for (const f of manifest.files) {
			for (const token of f.in) expect(REPO_TOKENS).toContain(token);
		}
		const own = manifest.files.filter((f: Json) => f.in.includes(OWN_TOKEN));
		for (const f of own) {
			const sum = createHash('sha256').update(readFileSync(join(DIR, f.path))).digest('hex');
			expect(sum, f.path).toBe(f.sha256);
		}
		const listed = new Set(own.map((f: Json) => f.path));
		const unlisted = ALL_FILES.filter((p) => p !== 'manifest.json' && !p.startsWith('derive/') && !listed.has(p));
		expect(unlisted).toEqual([]);
	});

	it('case 2: counts equal the manifest and the design', () => {
		const expected: Record<string, Json> = {
			'scanner/backend.cbomkit3-beta3.cdx.json': { cryptoAssets: 4, byAssetType: { algorithm: 3, 'related-crypto-material': 1 }, byDepth: { 0: 4 }, otherComponents: 0, expectedRows: 27 },
			'scanner/backend.cdxgen13120.crypto.cdx.json': { cryptoAssets: 4, byAssetType: { algorithm: 4 }, byDepth: { 0: 4 }, otherComponents: 0, expectedRows: 27 },
			'scanner/rebom-backend.cdxgen13120.crypto.cdx.json': { cryptoAssets: 3, byAssetType: { algorithm: 3 }, byDepth: { 0: 3 }, otherComponents: 0, expectedRows: 14 },
			'scanner/rearm-cli.cdxgen13120.crypto.unfiltered.cdx.json': { cryptoAssets: 86, byAssetType: { 'related-crypto-material': 81, algorithm: 3, protocol: 1, certificate: 1 }, byDepth: { 0: 86 }, otherComponents: 0, expectedRows: 116 },
			'scanner/rearm-cli.cdxgen13120.crypto.cdx.json': { cryptoAssets: 6, byAssetType: { algorithm: 3, protocol: 1, certificate: 1, 'related-crypto-material': 1 }, byDepth: { 0: 6 }, otherComponents: 0, expectedRows: 18 },
			'scanner/image.trivy0770.cdx.json': { cryptoAssets: 266, byAssetType: { certificate: 118, 'related-crypto-material': 136, algorithm: 12 }, byDepth: { 0: 266 }, otherComponents: 17, expectedRows: 305 },
			'curated/backend.curated.cdx.json': { cryptoAssets: 37, byAssetType: { algorithm: 31, protocol: 6 }, byDepth: { 0: 37 }, otherComponents: 0, expectedRows: 112 },
			'curated/rebom-backend.curated.cdx.json': { cryptoAssets: 16, byAssetType: { algorithm: 9, protocol: 7 }, byDepth: { 0: 16 }, otherComponents: 0, expectedRows: 30 },
			'curated/rearm-cli.curated.cdx.json': { cryptoAssets: 37, byAssetType: { algorithm: 28, protocol: 9 }, byDepth: { 0: 37 }, otherComponents: 0, expectedRows: 54 },
			'handwritten/nested-crypto.cdx.json': { cryptoAssets: 10, byAssetType: { algorithm: 7, 'related-crypto-material': 1, certificate: 1, protocol: 1 }, byDepth: { 0: 6, 1: 1, 2: 2, 3: 1 }, otherComponents: 3, expectedRows: 6 },
		};
		expect(Object.keys(expected).sort()).toEqual([...CDX_OUTSIDE_SECRET].sort());
		for (const [path, want] of Object.entries(expected)) {
			const doc = readJson(path);
			const got = countDoc(doc);
			const tsvRows = readText(path.replace(/\.cdx\.json$/, '.expected.tsv')).split('\n').filter((l) => l !== '').length - 1;
			expect({ ...got, expectedRows: tsvRows }, path).toEqual(want);
			expect(entryOf(path).counts, path).toEqual(want);
		}
		expect(manifest.curatedRows).toEqual({
			backend: { product: 113, used: 103, leftOut: { MATERIAL: 6, NO_ASSET: 4 } },
			'rebom-backend': { product: 33, used: 28, leftOut: { MATERIAL: 3, NO_ASSET: 2 } },
			'rearm-cli': { product: 55, used: 50, leftOut: { MATERIAL: 0, NO_ASSET: 5 } },
		});
	});

	it('case 3: expected lists equal what the fixtures hold', () => {
		for (const path of CDX_OUTSIDE_SECRET) {
			const tsvPath = path.replace(/\.cdx\.json$/, '.expected.tsv');
			expect(TSV_FILES, tsvPath).toContain(tsvPath);
			expect(readText(tsvPath).split('\n'), tsvPath).toEqual(recomputeTsv(readJson(path)).split('\n'));
		}
		expect(TSV_FILES.length).toBe(CDX_OUTSIDE_SECRET.length);
		const trivyNames = readText('scanner/image.trivy0770.expected.tsv').split('\n').slice(1).map((l) => l.split('\t')[2] ?? '');
		expect(trivyNames.some((n) => n.includes('F\\u0151tan\\u00fas\\u00edtv\\u00e1ny'))).toBe(true);
		expect(trivyNames.some((n) => n.includes('CO.\\u005c,LTD.'))).toBe(true);
	});

	it('case 4: the Go filter result', () => {
		const unfiltered = readJson('scanner/rearm-cli.cdxgen13120.crypto.unfiltered.cdx.json');
		const filtered = readJson('scanner/rearm-cli.cdxgen13120.crypto.cdx.json');
		const isGolemIdentifier = (c: Json) => {
			const rcm = c.cryptoProperties?.relatedCryptoMaterialProperties;
			return c.type === 'cryptographic-asset'
				&& c.cryptoProperties?.assetType === 'related-crypto-material'
				&& !rcm?.algorithmRef
				&& !rcm?.value
				&& /^[A-Za-z_][A-Za-z0-9_]*$/.test(c.name ?? '');
		};
		const dropped = unfiltered.components.filter(isGolemIdentifier);
		expect(dropped.length).toBe(80);
		expect(filtered.components).toEqual(unfiltered.components.filter((c: Json) => !isGolemIdentifier(c)));
		expect(filtered.components.length).toBe(6);
		const rootRef = filtered.metadata.component['bom-ref'];
		const rootDep = filtered.dependencies.find((d: Json) => d.ref === rootRef);
		expect(rootDep.provides.length).toBe(6);
	});

	it('case 5: schema validity matches the manifest', async () => {
		const cdxFiles = manifest.files.filter((f: Json) => f.specVersion !== undefined);
		expect(cdxFiles.length).toBe(17);
		for (const f of cdxFiles) {
			const validator = new CDX.Validation.JsonStrictValidator(f.specVersion as CDX.Spec.Version);
			const errors: Json = await validator.validate(readText(f.path));
			const paths = Array.isArray(errors) ? errors.map((e: Json) => e.instancePath) : [];
			// On a failure only the instance paths are printed, never the values.
			expect(errors === null, `${f.path} ${JSON.stringify(paths)}`).toBe(f.schemaValid);
			if (!f.path.startsWith('scanner/')) expect(f.schemaValid, f.path).toBe(true);
		}
	});

	describe('case 6: rules', () => {
		it('R1: outside secret/ no private key block and no material value', () => {
			for (const path of OUTSIDE_SECRET_DOCS) {
				const doc = readJson(path);
				expect(allKeysAndStrings(doc).filter((s) => s.includes('PRIVATE KEY')), path).toEqual([]);
				walkComponents(doc.components, (c) => {
					if (c.cryptoProperties?.assetType === 'related-crypto-material') {
						expect(c.cryptoProperties.relatedCryptoMaterialProperties?.value, path).toBeUndefined();
					}
				});
			}
		});

		it('R2: no local path prefix and no internal name', () => {
			const pathRe = /(^|[ "'=:\t\n])(\/home\/|\/root\/|\/tmp\/|\/Users\/|\/img\/)/;
			const wordRe = /saas|claude/i;
			const texts: [string, string[]][] = [
				...FIXTURE_DOCS.map((p): [string, string[]] => [p, allKeysAndStrings(readJson(p))]),
				...[...TSV_FILES, 'manifest.json', 'README.txt'].map((p): [string, string[]] => [p, [readText(p)]]),
			];
			for (const [path, strings] of texts) {
				expect(strings.filter((s) => pathRe.test(s) || wordRe.test(s)), path).toEqual([]);
			}
		});

		it('R3: plain ASCII, no BOM, LF, final newline, every file', () => {
			for (const path of ALL_FILES) {
				const bytes = readFileSync(join(DIR, path));
				expect(bytes.findIndex((b) => b > 0x7f || b === 0x0d), path).toBe(-1);
				expect(bytes[bytes.length - 1], path).toBe(0x0a);
			}
			expect(ALL_FILES).toContain('derive/build-fixtures.mjs');
		});

		it('R4: every reference resolves in the cdxgen, curated and nested files', () => {
			const files = CDX_OUTSIDE_SECRET.filter((p) => p.includes('cdxgen') || p.startsWith('curated/') || p.startsWith('handwritten/'));
			expect(files.length).toBe(8);
			for (const path of files) {
				const doc = readJson(path);
				const known = new Set<string>([doc.metadata.component['bom-ref']]);
				walkComponents(doc.components, (c) => { if (c['bom-ref']) known.add(c['bom-ref']); });
				const refs: string[] = [];
				for (const d of doc.dependencies ?? []) refs.push(d.ref, ...(d.dependsOn ?? []), ...(d.provides ?? []));
				walkComponents(doc.components, (c) => {
					const cp = c.cryptoProperties ?? {};
					const rcm = cp.relatedCryptoMaterialProperties ?? {};
					const cert = cp.certificateProperties ?? {};
					const proto = cp.protocolProperties ?? {};
					refs.push(...[rcm.algorithmRef, rcm.securedBy?.algorithmRef, cert.signatureAlgorithmRef, cert.subjectPublicKeyRef]
						.filter((r) => r !== undefined));
					for (const s of proto.cipherSuites ?? []) refs.push(...(s.algorithms ?? []));
					refs.push(...(proto.cryptoRefArray ?? []));
				});
				expect(refs.filter((r) => !known.has(r)), path).toEqual([]);
			}
		});

		it('R5: curated files hold only the curated fields', () => {
			for (const path of CDX_OUTSIDE_SECRET.filter((p) => p.startsWith('curated/'))) {
				const doc = readJson(path);
				expect(Object.keys(doc), path).toEqual(['bomFormat', 'specVersion', 'serialNumber', 'version', 'metadata', 'components', 'dependencies']);
				expect(Object.keys(doc.metadata), path).toEqual(['timestamp', 'component', 'properties']);
				for (const c of doc.components) {
					expect(Object.keys(c), path).toEqual(['type', 'bom-ref', 'name', 'cryptoProperties', 'properties', 'evidence']);
					expect(Object.keys(c.evidence), path).toEqual(['occurrences']);
					for (const o of c.evidence.occurrences) expect(['location', 'line']).toEqual(expect.arrayContaining(Object.keys(o)));
					const cpKeys = Object.keys(c.cryptoProperties);
					expect([['assetType', 'algorithmProperties'], ['assetType', 'protocolProperties']], path).toContainEqual(cpKeys);
				}
				expect(doc.dependencies.length, path).toBe(1);
			}
		});

		it('R6: no verdict property outside handwritten/', () => {
			const isVerdict = (n: string) => VERDICT_PREFIXES.some((p) => n.startsWith(p)) || n.endsWith(VERDICT_SUFFIX);
			const verdictsOf = (doc: Json) => {
				const found: string[] = [];
				const check = (c: Json) => { for (const p of c?.properties ?? []) if (isVerdict(p.name)) found.push(p.name); };
				check(doc.metadata?.component);
				walkComponents(doc.components, check);
				return found;
			};
			for (const path of FIXTURE_DOCS.filter((p) => !p.startsWith('handwritten/'))) {
				expect(verdictsOf(readJson(path)), path).toEqual([]);
			}
			expect(entryOf('scanner/backend.cdxgen13120.crypto.cdx.json').droppedProperties).toEqual({ count: 8, components: 2 });
			expect(entryOf('scanner/rebom-backend.cdxgen13120.crypto.cdx.json').droppedProperties).toEqual({ count: 8, components: 2 });
			expect(entryOf('scanner/rearm-cli.cdxgen13120.crypto.unfiltered.cdx.json').droppedProperties).toEqual({ count: 14, components: 3 });
			expect(entryOf('scanner/rearm-cli.cdxgen13120.crypto.cdx.json').droppedProperties).toEqual({ count: 14, components: 3 });
			const nested = readJson('handwritten/nested-crypto.cdx.json');
			const byRef: Record<string, string[]> = {};
			walkComponents(nested.components, (c) => {
				const names = (c.properties ?? []).map((p: Json) => p.name).filter(isVerdict);
				if (names.length > 0) byRef[c['bom-ref']] = names;
			});
			expect(byRef).toEqual({
				'crypto/algorithm/rsa-2048-sig': ['cdx:crypto:pqc:class', 'cdx:crypto:pqc:deprecatedAfter', 'cdx:crypto:pqc:disallowedAfter', 'cdx:crypto:cnsa:status'],
				'crypto/algorithm/aes-256-gcm': ['cdx:crypto:agility:callSites'],
				'crypto/algorithm/sha-256': ['cdx:golem:crypto:strength'],
			});
		});
	});

	it('case 7: secret cases are self-consistent', () => {
		const secretFiles = ALL_FILES.filter((p) => p.startsWith('secret/'));
		expect(manifest.secretCases.map((c: Json) => c.path).sort()).toEqual(secretFiles);
		for (const sc of manifest.secretCases) {
			const doc = readJson(sc.path);
			expect(['REFUSE', 'ACCEPT'], sc.path).toContain(sc.expected);
			expect(sc.expected === 'ACCEPT' ? sc.paths.length === 0 : sc.paths.length > 0, sc.path).toBe(true);
			for (const p of sc.paths) {
				const value = resolvePointer(doc, p.pointer);
				expect(typeof value, `${sc.path} ${p.pointer}`).toBe('string');
				if (p.rule === 'TYPE_VALUE') {
					expect(p.pointer.endsWith('/value'), p.pointer).toBe(true);
					const parent = resolvePointer(doc, p.pointer.slice(0, -'/value'.length));
					expect(SECRET_TYPES, p.pointer).toContain(parent.type);
				} else if (p.rule === 'PEM_PRIVATE_KEY') {
					expect(isPemPrivateKey(value), p.pointer).toBe(true);
				} else if (p.rule === 'JWK_PRIVATE') {
					expect(isJwkPrivate(value), p.pointer).toBe(true);
				} else {
					throw new Error(`unknown rule ${p.rule} in ${sc.path}`);
				}
			}
			if (sc.cycloneDx) {
				expect(doc.bomFormat, sc.path).toBe('CycloneDX');
				const hits: string[] = [];
				walkStrings(doc, (s, pointer, parent, key) => {
					if (isTypeValue(parent, key)) hits.push(`${pointer} TYPE_VALUE`);
					if (isPemPrivateKey(s)) hits.push(`${pointer} PEM_PRIVATE_KEY`);
					if (isJwkPrivate(s)) hits.push(`${pointer} JWK_PRIVATE`);
				});
				expect(hits.sort(), sc.path).toEqual(sc.paths.map((p: Json) => `${p.pointer} ${p.rule}`).sort());
			} else {
				expect(doc.bomFormat, sc.path).toBeUndefined();
				expect(doc.specFormat, sc.path).toBeUndefined();
				const pem: string[] = [];
				walkStrings(doc, (s) => { if (isPemPrivateKey(s)) pem.push(s); });
				expect(pem.length, sc.path).toBeGreaterThan(0);
			}
		}
		const counts = Object.fromEntries(manifest.secretCases.map((c: Json) => [c.path, c.paths.length]));
		expect(counts).toEqual({
			'secret/secret-value.cdx.json': 8,
			'secret/key-block-in-string.cdx.json': 3,
			'secret/jwk-private.cdx.json': 2,
			'secret/go-key-literal.cdx.json': 1,
			'secret/secret-as-other.json': 1,
			'secret/bare-pem-header.cdx.json': 0,
			'secret/public-material.cdx.json': 0,
			'secret/quoted-key.sarif.json': 0,
		});
	});

	it('case 8: curated shape', () => {
		const targets = ['backend', 'rebom-backend', 'rearm-cli'];
		for (const t of targets) {
			const path = `curated/${t}.curated.cdx.json`;
			const doc = readJson(path);
			expect(doc.metadata.properties, path).toEqual([{ name: 'reliza:cbom:curated', value: 'true' }]);
			const refs = doc.components.map((c: Json) => c['bom-ref']);
			expect(new Set(refs).size, path).toBe(refs.length);
			for (const c of doc.components) {
				expect(c['bom-ref'].startsWith('curated/'), c['bom-ref']).toBe(true);
				const usage = c.properties.filter((p: Json) => p.name === 'reliza:cbom:usage');
				expect(usage.length, c['bom-ref']).toBe(1);
				expect(USAGES, c['bom-ref']).toContain(usage[0].value);
				expect(c.description, c['bom-ref']).toBeUndefined();
			}
			const scannerRoot = readJson(`scanner/${t}.cdxgen13120.crypto.cdx.json`).metadata.component;
			expect(Object.keys(doc.metadata.component).every((k) => ROOT_KEYS.includes(k)), path).toBe(true);
			expect(doc.metadata.component, path).toEqual(scannerRoot);
			const tls = (name: string) => doc.components.filter((c: Json) => c.name === name && c.cryptoProperties.assetType === 'protocol');
			expect(tls('TLSv1.2').length, path).toBeGreaterThan(0);
			expect(tls('TLSv1.3').length, path).toBeGreaterThan(0);
			for (const c of tls('TLSv1.2')) expect(c.cryptoProperties.protocolProperties.version).toBe('1.2');
			for (const c of tls('TLSv1.3')) expect(c.cryptoProperties.protocolProperties.version).toBe('1.3');
		}
	});
});
