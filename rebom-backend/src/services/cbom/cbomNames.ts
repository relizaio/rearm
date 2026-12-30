/**
 * CBOM-3 3.4: the algorithm name normaliser. canonicalAlgorithm reads a name (and the declared algorithm
 * properties for the slots the name leaves open) and returns a canonical name, a family and the primitive
 * the name fixes. Inputs are strings already judged by safeText; nothing here reads a document.
 *
 * The rules work on the squashed name: lower case, the word `with` removed, then every character outside
 * a-z, 0-9 and `.` removed. They are tried in table order; the first that matches the whole squashed name
 * wins. A name no rule matches keeps its own spelling (trimmed, inner white space collapsed).
 */

/** The family of a matched rule; on the wire an open String (an older backend must read a newer rebom). */
export enum CbomAlgorithmFamily {
    MD = 'MD',
    SHA_1 = 'SHA-1',
    SHA_2 = 'SHA-2',
    SHA_3 = 'SHA-3',
    BLAKE = 'BLAKE',
    RIPEMD = 'RIPEMD',
    SHAKE = 'SHAKE',
    HMAC = 'HMAC',
    HKDF = 'HKDF',
    PBKDF2 = 'PBKDF2',
    ARGON2 = 'ARGON2',
    SCRYPT = 'SCRYPT',
    BCRYPT = 'BCRYPT',
    AES = 'AES',
    DES = 'DES',
    TRIPLE_DES = '3DES',
    RC4 = 'RC4',
    CHACHA20 = 'CHACHA20',
    RSA = 'RSA',
    ECDSA = 'ECDSA',
    ECDH = 'ECDH',
    EC = 'EC',
    EDDSA = 'EDDSA',
    XDH = 'XDH',
    DSA = 'DSA',
    DH = 'DH',
    ML_KEM = 'ML-KEM',
    ML_DSA = 'ML-DSA',
    SLH_DSA = 'SLH-DSA',
    HYBRID_KEM = 'HYBRID-KEM',
    RNG = 'RNG'
}

/** The declared algorithmProperties slots the normaliser reads (already judged strings, or absent). */
export interface AlgorithmSlots {
    primitive?: string | null;
    parameterSetIdentifier?: string | null;
    mode?: string | null;
    padding?: string | null;
    curve?: string | null;
}

export interface CanonicalAlgorithm {
    canonicalName: string;
    family: CbomAlgorithmFamily | null;
    /** The primitive the name fixes, or null when the declared one stands. */
    fixedPrimitive: string | null;
    /** Whether a rule matched (rule 8 otherwise). */
    matched: boolean;
}

/** No rule matches a squashed name longer than this; longer names skip the table. */
const MAX_RULE_INPUT = 64;

const DIGEST = 'sha2?(?:512224|512256|224|256|384|512)|sha1|sha3(?:224|256|384|512)|md[245]|blake2b(?:256|384|512)|blake2s256|blake3|ripemd160|shake(?:128|256)';
const CURVE = 'p256|p384|p521|secp256r1|secp384r1|secp521r1|prime256v1|secp256k1';
const AES_MODES = ['gcm', 'ccm', 'cbc', 'ecb', 'ctr', 'cfb', 'ofb', 'xts', 'kw'];

export function squashAlgorithmName(name: string): string {
    return name.toLowerCase().replace(/with/g, '').replace(/[^a-z0-9.]/g, '');
}

interface DigestInfo { name: string; family: CbomAlgorithmFamily }

/** Rule 1 on a squashed digest; null when it is not one. */
function digestOf(d: string): DigestInfo | null {
    let m: RegExpMatchArray | null;
    if (d === 'sha1') return { name: 'SHA-1', family: CbomAlgorithmFamily.SHA_1 };
    if ((m = d.match(/^sha2?(512224|512256)$/))) return { name: 'SHA-512/' + m[1].slice(3), family: CbomAlgorithmFamily.SHA_2 };
    if ((m = d.match(/^sha2?(224|256|384|512)$/))) return { name: 'SHA-' + m[1], family: CbomAlgorithmFamily.SHA_2 };
    if ((m = d.match(/^sha3(224|256|384|512)$/))) return { name: 'SHA3-' + m[1], family: CbomAlgorithmFamily.SHA_3 };
    if ((m = d.match(/^md([245])$/))) return { name: 'MD' + m[1], family: CbomAlgorithmFamily.MD };
    if ((m = d.match(/^blake2b(256|384|512)$/))) return { name: 'BLAKE2b-' + m[1], family: CbomAlgorithmFamily.BLAKE };
    if (d === 'blake2s256') return { name: 'BLAKE2s-256', family: CbomAlgorithmFamily.BLAKE };
    if (d === 'blake3') return { name: 'BLAKE3', family: CbomAlgorithmFamily.BLAKE };
    if (d === 'ripemd160') return { name: 'RIPEMD-160', family: CbomAlgorithmFamily.RIPEMD };
    if ((m = d.match(/^shake(128|256)$/))) return { name: 'SHAKE' + m[1], family: CbomAlgorithmFamily.SHAKE };
    return null;
}

function digestSuffix(d: string | undefined): string {
    if (!d) return '';
    const info = digestOf(d);
    return info ? '-' + info.name : '';
}

/** A curve written in a name or declared (a `nist/` prefix dropped): P-256, P-384, P-521, secp256k1, else as declared. */
function canonicalCurve(raw: string): string {
    const squashed = raw.toLowerCase().replace(/[^a-z0-9]/g, '');
    if (squashed === 'p256' || squashed === 'secp256r1' || squashed === 'prime256v1') return 'P-256';
    if (squashed === 'p384' || squashed === 'secp384r1') return 'P-384';
    if (squashed === 'p521' || squashed === 'secp521r1') return 'P-521';
    if (squashed === 'secp256k1') return 'secp256k1';
    return raw.trim();
}

function declaredCurve(slots: AlgorithmSlots): string | null {
    const c = text(slots.curve);
    if (c === null) return null;
    const dropped = c.replace(/^nist\//i, '');
    return dropped === '' ? null : canonicalCurve(dropped);
}

function text(v: unknown): string | null {
    if (typeof v === 'number' && Number.isFinite(v)) return String(v);
    if (typeof v !== 'string') return null;
    const t = v.trim();
    return t === '' ? null : t;
}

function keyLength(fromName: string | undefined, slots: AlgorithmSlots, allowed: RegExp): string | null {
    if (fromName) return fromName;
    const p = text(slots.parameterSetIdentifier);
    return p !== null && allowed.test(p) ? p : null;
}

const NAME_LENGTH = /^[0-9]{3,5}$/;

function result(canonicalName: string, family: CbomAlgorithmFamily, fixedPrimitive: string | null): CanonicalAlgorithm {
    return { canonicalName, family, fixedPrimitive, matched: true };
}

type Rule = (s: string, slots: AlgorithmSlots) => CanonicalAlgorithm | null;

const RULES: Rule[] = [
    // 1. Digests.
    (s) => {
        const d = digestOf(s);
        return d ? result(d.name, d.family, 'hash') : null;
    },
    // 2. MACs and KDFs.
    (s) => {
        const m = s.match(new RegExp(`^hmac(${DIGEST})?$`));
        return m ? result('HMAC' + digestSuffix(m[1]), CbomAlgorithmFamily.HMAC, 'mac') : null;
    },
    (s) => {
        const m = s.match(new RegExp(`^hkdf(${DIGEST})?$`));
        return m ? result('HKDF' + digestSuffix(m[1]), CbomAlgorithmFamily.HKDF, 'kdf') : null;
    },
    (s) => {
        const m = s.match(new RegExp(`^pbkdf2(?:hmac)?(${DIGEST})?$`));
        return m ? result('PBKDF2' + digestSuffix(m[1]), CbomAlgorithmFamily.PBKDF2, 'kdf') : null;
    },
    (s) => {
        const m = s.match(/^argon2(id|i|d)$/);
        if (m) return result('Argon2' + m[1], CbomAlgorithmFamily.ARGON2, 'kdf');
        if (s === 'scrypt') return result('scrypt', CbomAlgorithmFamily.SCRYPT, 'kdf');
        if (s === 'bcrypt') return result('bcrypt', CbomAlgorithmFamily.BCRYPT, 'kdf');
        return null;
    },
    // 3. Symmetric ciphers.
    (s, slots) => {
        const m = s.match(new RegExp(`^aes(128|192|256)?(${AES_MODES.join('|')})?$`));
        if (!m) return null;
        const len = keyLength(m[1], slots, /^(128|192|256)$/);
        let mode: string | null = m[2] ?? null;
        if (mode === null) {
            const declared = text(slots.mode)?.toLowerCase() ?? null;
            if (declared !== null && AES_MODES.includes(declared)) mode = declared;
        }
        const name = 'AES' + (len ? '-' + len : '') + (mode ? '-' + mode.toUpperCase() : '');
        const primitive = mode === null ? null : (mode === 'gcm' || mode === 'ccm' ? 'ae' : 'block-cipher');
        return result(name, CbomAlgorithmFamily.AES, primitive);
    },
    (s) => {
        if (s === 'des') return result('DES', CbomAlgorithmFamily.DES, null);
        if (['3des', 'des3', 'tripledes', 'desede', 'tdea'].includes(s)) return result('3DES', CbomAlgorithmFamily.TRIPLE_DES, null);
        if (['rc4', 'arc4', 'arcfour'].includes(s)) return result('RC4', CbomAlgorithmFamily.RC4, null);
        const m = s.match(/^chacha20(poly1305)?$/);
        return m ? result('ChaCha20' + (m[1] ? '-Poly1305' : ''), CbomAlgorithmFamily.CHACHA20, null) : null;
    },
    // 4. RSA, with the JCA form <digest>withRSA (PKCS1-1.5 with that digest).
    (s, slots) => {
        let scheme: string | null = null;
        let digest: string | undefined;
        let len: string | undefined;
        const java = s.match(new RegExp(`^(${DIGEST})rsa$`));
        if (java) {
            scheme = 'PKCS1-1.5';
            digest = java[1];
        } else {
            const m = s.match(new RegExp(`^(?:rsa|rsassa)(pkcs11\\.5|pkcs1v1\\.5|pkcs1v15|pkcs1|pss|oaep)?(${DIGEST})?([0-9]{3,5})?$`));
            if (!m) return null;
            if (m[1]) scheme = m[1] === 'pss' ? 'PSS' : m[1] === 'oaep' ? 'OAEP' : 'PKCS1-1.5';
            digest = m[2];
            len = m[3];
        }
        if (scheme === null) {
            const padding = text(slots.padding)?.toLowerCase() ?? null;
            if (padding === 'pkcs1v15') scheme = 'PKCS1-1.5';
            else if (padding === 'pss') scheme = 'PSS';
            else if (padding === 'oaep') scheme = 'OAEP';
        }
        const length = keyLength(len, slots, NAME_LENGTH);
        const name = 'RSA' + (scheme ? '-' + scheme : '') + digestSuffix(digest) + (length ? '-' + length : '');
        let primitive: string | null = null;
        if (scheme === 'PSS' || (scheme === 'PKCS1-1.5' && digest)) primitive = 'signature';
        else if (scheme === 'OAEP') primitive = 'pke';
        return result(name, CbomAlgorithmFamily.RSA, primitive);
    },
    // 5. Elliptic curves.
    (s, slots) => {
        let curve: string | undefined;
        let digest: string | undefined;
        const m = s.match(new RegExp(`^ecdsa(${CURVE})?(${DIGEST})?$`));
        const back = m ? null : s.match(new RegExp(`^(${DIGEST})ecdsa$`));
        if (!m && !back) return null;
        if (m) { curve = m[1]; digest = m[2]; } else { digest = back![1]; }
        const c = curve ? canonicalCurve(curve) : declaredCurve(slots);
        return result('ECDSA' + (c ? '-' + c : '') + digestSuffix(digest), CbomAlgorithmFamily.ECDSA, 'signature');
    },
    (s, slots) => {
        const m = s.match(new RegExp(`^ecdhe?(${CURVE})?$`));
        if (!m) return null;
        const c = m[1] ? canonicalCurve(m[1]) : declaredCurve(slots);
        return result('ECDH' + (c ? '-' + c : ''), CbomAlgorithmFamily.ECDH, 'key-agree');
    },
    (s, slots) => {
        const m = s.match(new RegExp(`^ec(${CURVE})?$`));
        if (!m) return null;
        const c = m[1] ? canonicalCurve(m[1]) : declaredCurve(slots);
        return result('EC' + (c ? '-' + c : ''), CbomAlgorithmFamily.EC, null);
    },
    // 6. Edwards and Montgomery curves, DSA, DH.
    (s, slots) => {
        if (s === 'ed25519') return result('Ed25519', CbomAlgorithmFamily.EDDSA, 'signature');
        if (s === 'ed448') return result('Ed448', CbomAlgorithmFamily.EDDSA, 'signature');
        if (s === 'eddsa') return result('EdDSA', CbomAlgorithmFamily.EDDSA, null);
        if (s === 'x25519') return result('X25519', CbomAlgorithmFamily.XDH, 'key-agree');
        if (s === 'x448') return result('X448', CbomAlgorithmFamily.XDH, 'key-agree');
        let m = s.match(/^dsa([0-9]{3,5})?$/);
        if (m) {
            const len = keyLength(m[1], slots, NAME_LENGTH);
            return result('DSA' + (len ? '-' + len : ''), CbomAlgorithmFamily.DSA, null);
        }
        m = s.match(/^(?:dh|ffdh|diffiehellman)([0-9]{3,5})?$/);
        if (m) {
            const len = keyLength(m[1], slots, NAME_LENGTH);
            return result('DH' + (len ? '-' + len : ''), CbomAlgorithmFamily.DH, null);
        }
        return null;
    },
    // 7. Post-quantum, hybrids, random number generators.
    (s, _slots) => {
        let m = s.match(/^mlkem(512|768|1024)$/);
        if (m) return result('ML-KEM-' + m[1], CbomAlgorithmFamily.ML_KEM, null);
        m = s.match(/^mldsa(44|65|87)$/);
        if (m) return result('ML-DSA-' + m[1], CbomAlgorithmFamily.ML_DSA, null);
        if (s === 'x25519mlkem768') return result('X25519MLKEM768', CbomAlgorithmFamily.HYBRID_KEM, null);
        if (s === 'secp256r1mlkem768') return result('SecP256r1MLKEM768', CbomAlgorithmFamily.HYBRID_KEM, null);
        if (s === 'secp384r1mlkem1024') return result('SecP384r1MLKEM1024', CbomAlgorithmFamily.HYBRID_KEM, null);
        if (s === 'csprng') return result('CSPRNG', CbomAlgorithmFamily.RNG, 'drbg');
        if (s === 'prng') return result('PRNG', CbomAlgorithmFamily.RNG, 'drbg');
        return null;
    }
];

/** The canonical name, family and fixed primitive of an algorithm name (3.4 rules 1 to 8). */
export function canonicalAlgorithm(name: string, slots: AlgorithmSlots = {}): CanonicalAlgorithm {
    const squashed = squashAlgorithmName(name);
    if (squashed !== '' && squashed.length <= MAX_RULE_INPUT) {
        if (squashed.startsWith('slhdsa')) {
            return result(name.trim().toUpperCase(), CbomAlgorithmFamily.SLH_DSA, null);
        }
        for (const rule of RULES) {
            const r = rule(squashed, slots);
            if (r) return r;
        }
    }
    return { canonicalName: name.trim().replace(/\s+/g, ' '), family: null, fixedPrimitive: null, matched: false };
}

/** A declared primitive as a key part: `unknown`, `other` and absent are the empty string. */
function primitiveKeyPart(declared: string | null | undefined): string {
    const p = text(declared)?.toLowerCase() ?? '';
    return p === 'unknown' || p === 'other' ? '' : p;
}

/**
 * The identityKey of an algorithm (3.4): `algorithm|<canonicalName>|<primitive>`, lower case; the
 * primitive the rule fixes, else the declared one. Without a rule the declared parameterSetIdentifier,
 * curve, mode and padding are appended (`|p=..|c=..|m=..|pad=..`, absent ones left out). `cut` is applied
 * to every part taken from the document (the 1024-unit cut of 3.5).
 */
export function algorithmIdentityKey(canonical: CanonicalAlgorithm, slots: AlgorithmSlots, cut: (s: string) => string = (s) => s): string {
    const primitive = canonical.fixedPrimitive ?? primitiveKeyPart(slots.primitive);
    let key = `algorithm|${cut(canonical.canonicalName)}|${cut(primitive)}`;
    if (!canonical.matched) {
        const parts: Array<[string, unknown]> = [['p', slots.parameterSetIdentifier], ['c', slots.curve], ['m', slots.mode], ['pad', slots.padding]];
        for (const [k, v] of parts) {
            const t = text(v);
            if (t !== null) key += `|${k}=${cut(t)}`;
        }
    }
    return key.toLowerCase();
}
