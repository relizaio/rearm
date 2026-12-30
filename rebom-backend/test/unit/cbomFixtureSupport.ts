import { readFileSync, readdirSync, statSync } from 'node:fs';
import { join, relative, sep } from 'node:path';
import { ingestDocumentOf } from '../../src/services/bom/bomAddService';

// CBOM-3: shared reading of the CBOM-1 fixtures (test/fixtures/cbom) for the parser, name, secret and
// preview tests. The fixtures are read, never written. Secret fixtures hold generated test keys only;
// tests assert on pointers and absence and never print a value.

export const CBOM_DIR = join(__dirname, '..', 'fixtures', 'cbom');

export const manifest: any = JSON.parse(readFileSync(join(CBOM_DIR, 'manifest.json'), 'utf8'));

export function readFixture(path: string): any {
    return JSON.parse(readFileSync(join(CBOM_DIR, path), 'utf8'));
}

function listFiles(dir: string): string[] {
    const out: string[] = [];
    for (const name of readdirSync(dir)) {
        const full = join(dir, name);
        if (statSync(full).isDirectory()) out.push(...listFiles(full));
        else out.push(relative(CBOM_DIR, full).split(sep).join('/'));
    }
    return out.sort();
}

export const ALL_FIXTURE_FILES = listFiles(CBOM_DIR);
export const CDX_OUTSIDE_SECRET = ALL_FIXTURE_FILES.filter((p) => p.endsWith('.cdx.json') && !p.startsWith('secret/'));
export const JSON_FIXTURES = ALL_FIXTURE_FILES.filter((p) => p.endsWith('.json') && p !== 'manifest.json');

export const NESTED = 'handwritten/nested-crypto.cdx.json';
export const TRIVY = 'scanner/image.trivy0770.cdx.json';
export const CBOMKIT = 'scanner/backend.cbomkit3-beta3.cdx.json';
export const CDXGEN_BACKEND = 'scanner/backend.cdxgen13120.crypto.cdx.json';
export const CDXGEN_REBOM = 'scanner/rebom-backend.cdxgen13120.crypto.cdx.json';
export const CDXGEN_CLI = 'scanner/rearm-cli.cdxgen13120.crypto.cdx.json';
export const CDXGEN_CLI_UNFILTERED = 'scanner/rearm-cli.cdxgen13120.crypto.unfiltered.cdx.json';
export const CURATED_BACKEND = 'curated/backend.curated.cdx.json';
export const CURATED_REBOM = 'curated/rebom-backend.curated.cdx.json';
export const CURATED_CLI = 'curated/rearm-cli.curated.cdx.json';

const CONTEXT = { name: 'cbom-sample', group: 'Demo Org', version: '1.0.0', belongsTo: 'RELEASE', supplierName: 'Demo Org' };

/** The processed document ingest writes for an upload (as holderContextRebind.test.ts does). */
export async function ingested(raw: any): Promise<any> {
    return (await ingestDocumentOf(structuredClone(raw), { ...CONTEXT } as any, 'UPLOAD')).document;
}

export async function ingestedFixture(path: string): Promise<any> {
    return ingested(readFixture(path));
}

/** Every component of bom.components and metadata.component.components, at any depth. */
export function allComponents(bom: any): any[] {
    const out: any[] = [];
    const walk = (list: any) => {
        for (const c of Array.isArray(list) ? list : []) {
            if (c === null || typeof c !== 'object' || Array.isArray(c)) continue;
            out.push(c);
            walk(c.components);
        }
    };
    walk(bom?.components);
    walk(bom?.metadata?.component?.components);
    return out;
}

/** Every string value of a JSON value (object keys left out). */
export function allStrings(value: any): string[] {
    const out: string[] = [];
    const walk = (v: any) => {
        if (typeof v === 'string') out.push(v);
        else if (Array.isArray(v)) v.forEach(walk);
        else if (v !== null && typeof v === 'object') Object.values(v).forEach(walk);
    };
    walk(value);
    return out;
}

/** Every object key of a JSON value, at any depth. */
export function allKeys(value: any): string[] {
    const out: string[] = [];
    const walk = (v: any) => {
        if (Array.isArray(v)) v.forEach(walk);
        else if (v !== null && typeof v === 'object') for (const [k, x] of Object.entries(v)) { out.push(k); walk(x); }
    };
    walk(value);
    return out;
}

/** The value a RFC 6901 pointer names. */
export function resolvePointer(doc: any, pointer: string): any {
    let cursor = doc;
    for (const seg of pointer.split('/').slice(1).map((s) => s.replace(/~1/g, '/').replace(/~0/g, '~'))) {
        if (cursor === null || cursor === undefined) return undefined;
        cursor = Array.isArray(cursor) ? cursor[Number(seg)] : cursor[seg];
    }
    return cursor;
}

/** The PKCS#8 private key block of secret/key-block-in-string.cdx.json (generated test key). */
export function pkcs8Block(): string {
    return readFixture('secret/key-block-in-string.cdx.json').components[0].properties[0].value;
}

/** The SEC1 private key block of secret/key-block-in-string.cdx.json (generated test key). */
export function sec1Block(): string {
    return readFixture('secret/key-block-in-string.cdx.json').components[1].components[0].description;
}

/** The private JWK string of secret/jwk-private.cdx.json (generated test key). */
export function privateJwk(): string {
    return readFixture('secret/jwk-private.cdx.json').components[0].properties[0].value;
}

/** The base64 lines of a PEM block (its body), for absence checks. */
export function pemBodyLines(block: string): string[] {
    return block.split('\n').filter((l) => l !== '' && !l.startsWith('-----'));
}
