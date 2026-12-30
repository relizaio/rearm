import { CbomSecretRule } from '../../types/enums';

/**
 * CBOM-3 3.7: the rebom side of the one definition of secret material (three rules: TYPE_VALUE,
 * PEM_PRIVATE_KEY, JWK_PRIVATE). Used by the CBOM parser (its secret report and the judgement of every
 * output string, safeText) and by the validation preview (redactForPreview). Nothing here returns or
 * logs a value: only RFC 6901 pointers, rule names and the fixed text REDACTED.
 */

/** What a judged string becomes. */
export const REDACTED = '[redacted]';

/** Longest string the JWK rule parses, and longest string safeText lets through (UTF-16 code units). */
export const SECRET_STRING_LIMIT = 65536;

/** Material types whose value is secret (compared trimmed and in lower case). */
export const SECRET_MATERIAL_TYPES: ReadonlySet<string> = new Set([
    'private-key', 'secret-key', 'key', 'shared-secret', 'seed', 'password', 'credential', 'token'
]);

const PEM_BEGIN = '-----BEGIN ';
const PEM_LABEL_END = 'PRIVATE KEY-----';
const PEM_END = '-----END';
const PEM_MIN_BODY_RUN = 40;
const PEM_BODY_WINDOW = 65536;

export interface SecretPath {
    pointer: string;
    rule: CbomSecretRule;
}

function isBase64Char(c: number): boolean {
    return (c >= 65 && c <= 90) || (c >= 97 && c <= 122) || (c >= 48 && c <= 57) || c === 43 || c === 47;
}

function isUpperAscii(c: number): boolean {
    return c >= 65 && c <= 90;
}

/**
 * The end of the PEM private key header whose `-----BEGIN ` starts at `at`, or -1: zero or more words
 * of the letters A to Z each followed by one space, then `PRIVATE KEY-----`. Reads only letters and
 * spaces, so it never reads into the next `-----BEGIN `.
 */
function pemHeaderEnd(s: string, at: number): number {
    let q = at + PEM_BEGIN.length;
    for (;;) {
        if (s.startsWith(PEM_LABEL_END, q)) return q + PEM_LABEL_END.length;
        let r = q;
        while (r < s.length && isUpperAscii(s.charCodeAt(r))) r++;
        if (r === q || r >= s.length || s.charCodeAt(r) !== 32) return -1;
        q = r + 1;
    }
}

/**
 * PEM_PRIVATE_KEY (3.7): a private key header followed, before the next `-----END` and at most 65536
 * characters on, by a run of at least 40 characters of A-Z a-z 0-9 + /. Linear in the string length:
 * headers are taken left to right, and the two positions (next `-----END`, next 40-character run) only
 * move forward; no window is rescanned per header and no regular expression is used.
 */
export function isPemPrivateKey(s: string): boolean {
    if (typeof s !== 'string' || s.length < PEM_BEGIN.length + PEM_LABEL_END.length) return false;
    // Next `-----END` at or after a position: -2 not looked up yet, -1 none to the end of the string.
    let endPos = -2;
    // Start of the next run of PEM_MIN_BODY_RUN base64 characters at or after a position (same codes).
    let runPos = -2;
    let from = 0;
    for (;;) {
        const begin = s.indexOf(PEM_BEGIN, from);
        if (begin < 0) return false;
        const h = pemHeaderEnd(s, begin);
        if (h < 0) {
            from = begin + 1;
            continue;
        }
        if (endPos !== -1 && endPos < h) endPos = s.indexOf(PEM_END, h);
        if (runPos !== -1 && runPos < h) {
            runPos = -1;
            let count = 0;
            for (let i = h; i < s.length; i++) {
                if (isBase64Char(s.charCodeAt(i))) {
                    if (++count === PEM_MIN_BODY_RUN) { runPos = i - PEM_MIN_BODY_RUN + 1; break; }
                } else {
                    count = 0;
                }
            }
        }
        if (runPos >= 0) {
            const limit = Math.min(endPos >= 0 ? endPos : Number.MAX_SAFE_INTEGER, h + PEM_BODY_WINDOW);
            if (runPos + PEM_MIN_BODY_RUN <= limit) return true;
        }
        from = h;
    }
}

function isPrivateJwkObject(o: any): boolean {
    return o !== null && typeof o === 'object' && !Array.isArray(o)
        && typeof o.kty === 'string' && typeof o.d === 'string' && o.d !== '';
}

/**
 * JWK_PRIVATE (3.7): a string that, trimmed (String.prototype.trim), starts with `{`, ends with `}`, is
 * at most 65536 code units and parses (JSON.parse, nothing after it) as one object with a string `kty`
 * and a non-empty string `d`, or with a `keys` array holding such an object.
 */
export function isJwkPrivate(s: string): boolean {
    if (typeof s !== 'string') return false;
    const t = s.trim();
    if (t.length > SECRET_STRING_LIMIT || !t.startsWith('{') || !t.endsWith('}')) return false;
    let o: any;
    try {
        o = JSON.parse(t);
    } catch {
        return false;
    }
    if (o === null || typeof o !== 'object' || Array.isArray(o)) return false;
    if (isPrivateJwkObject(o)) return true;
    return Array.isArray(o.keys) && o.keys.some(isPrivateJwkObject);
}

/** The string rule a string meets (PEM first), or null. */
export function stringSecretRule(s: string): CbomSecretRule | null {
    if (isPemPrivateKey(s)) return CbomSecretRule.PEM_PRIVATE_KEY;
    if (isJwkPrivate(s)) return CbomSecretRule.JWK_PRIVATE;
    return null;
}

/**
 * CBOM-3 3.5: the judgement every string the parser takes from a document goes through before any use
 * or cut. REDACTED when the full string meets the PEM or the JWK rule or is longer than 65536 code
 * units; the string itself otherwise.
 */
export function safeText(source: string): string {
    if (source.length > SECRET_STRING_LIMIT) return REDACTED;
    return stringSecretRule(source) === null ? source : REDACTED;
}

/** A root object whose bomFormat or specFormat is exactly `CycloneDX`. */
export function isCycloneDxDocument(doc: any): boolean {
    return doc !== null && typeof doc === 'object' && !Array.isArray(doc)
        && (doc.bomFormat === 'CycloneDX' || doc.specFormat === 'CycloneDX');
}

function escapePointerSegment(seg: string): string {
    return seg.replace(/~/g, '~0').replace(/\//g, '~1');
}

function isPlainObject(v: any): boolean {
    return v !== null && typeof v === 'object' && !Array.isArray(v);
}

/** An object under relatedCryptoMaterialProperties whose type is a secret type and whose value is present. */
function isSecretTypedMaterial(o: any): boolean {
    if (!isPlainObject(o) || typeof o.type !== 'string') return false;
    if (!SECRET_MATERIAL_TYPES.has(o.type.trim().toLowerCase())) return false;
    return o.value !== undefined && o.value !== null && o.value !== '';
}

/**
 * CBOM-3 3.7: the RFC 6901 pointers of every secret material string of a CycloneDX document, one entry
 * per pointer, in document order, with the rule it meets (TYPE_VALUE wins over the string rules). The
 * walk is iterative. Object keys are not inspected; a document that is not CycloneDX gives none.
 */
export function findSecretMaterial(doc: any): SecretPath[] {
    const out: SecretPath[] = [];
    if (!isCycloneDxDocument(doc)) return out;
    const stack: Array<[any, string, WalkMode]> = [[doc, '', WalkMode.PLAIN]];
    while (stack.length > 0) {
        const [value, pointer, mode] = stack.pop()!;
        if (mode === WalkMode.SECRET_VALUE) {
            out.push({ pointer, rule: CbomSecretRule.TYPE_VALUE });
            continue;
        }
        if (typeof value === 'string') {
            const rule = stringSecretRule(value);
            if (rule !== null) out.push({ pointer, rule });
        } else if (Array.isArray(value)) {
            for (let i = value.length - 1; i >= 0; i--) stack.push([value[i], `${pointer}/${i}`, WalkMode.PLAIN]);
        } else if (isPlainObject(value)) {
            const keys = Object.keys(value);
            for (let i = keys.length - 1; i >= 0; i--) {
                const k = keys[i];
                const child = value[k];
                let childMode = WalkMode.PLAIN;
                if (mode === WalkMode.SECRET_MATERIAL && k === 'value') childMode = WalkMode.SECRET_VALUE;
                else if (k === 'relatedCryptoMaterialProperties' && isSecretTypedMaterial(child)) childMode = WalkMode.SECRET_MATERIAL;
                stack.push([child, `${pointer}/${escapePointerSegment(k)}`, childMode]);
            }
        }
    }
    return out;
}

/** How findSecretMaterial visits a value: plain, a secret-typed material object, or that object's value. */
enum WalkMode {
    PLAIN,
    SECRET_MATERIAL,
    SECRET_VALUE
}

/** Keys whose short string values a preview under cryptoProperties keeps (3.8). */
const PREVIEW_KEPT_CRYPTO_KEYS: ReadonlySet<string> = new Set([
    'assetType', 'primitive', 'type', 'mode', 'padding', 'state', 'format', 'certificateFormat',
    'executionEnvironment', 'implementationPlatform', 'certificationLevel', 'cryptoFunctions', 'mechanism'
]);
const PREVIEW_KEPT_MAX_LENGTH = 40;
const CRYPTO_PROPERTIES = 'cryptoProperties';

function previewString(s: string, ownKey: string | null, underCrypto: boolean): string {
    if (underCrypto && !(ownKey !== null && PREVIEW_KEPT_CRYPTO_KEYS.has(ownKey) && s.length <= PREVIEW_KEPT_MAX_LENGTH)) {
        return REDACTED;
    }
    return safeText(s);
}

function isIndexSegment(seg: string): boolean {
    return /^(0|[1-9][0-9]*)$/.test(seg);
}

/**
 * CBOM-3 3.8: a copy of a validation error's node for its preview. A string at or under a
 * cryptoProperties key becomes REDACTED unless its own key (for an array element, the array's key) is
 * one of the enum-valued fields and it is at most 40 characters; anywhere, a string that meets the PEM
 * or JWK rule (or is longer than safeText judges) becomes REDACTED. Numbers, booleans and null stay.
 * `pointerSegments` are the decoded segments of the node's instancePath: whether the node is under
 * cryptoProperties, and a scalar node's own key, are read from them.
 */
export function redactForPreview(value: any, pointerSegments: string[]): any {
    const underCryptoAtNode = pointerSegments.includes(CRYPTO_PROPERTIES);
    let ownKey: string | null = null;
    for (let i = pointerSegments.length - 1; i >= 0; i--) {
        if (!isIndexSegment(pointerSegments[i])) { ownKey = pointerSegments[i]; break; }
    }
    return redactNode(value, ownKey, underCryptoAtNode);
}

function redactNode(value: any, ownKey: string | null, underCrypto: boolean): any {
    if (typeof value === 'string') return previewString(value, ownKey, underCrypto);
    if (Array.isArray(value)) return value.map((v) => redactNode(v, ownKey, underCrypto));
    if (isPlainObject(value)) {
        const out: any = {};
        for (const k of Object.keys(value)) {
            out[k] = redactNode(value[k], k, underCrypto || k === CRYPTO_PROPERTIES);
        }
        return out;
    }
    return value;
}
