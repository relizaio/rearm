import { describe, it, expect, beforeAll } from 'vitest';
import { canonicalAlgorithm, algorithmIdentityKey, AlgorithmSlots, CbomAlgorithmFamily } from '../../src/services/cbom/cbomNames';
import { parseCbom, ParsedCbomDocument } from '../../src/services/cbom/cbomParser';
import { CbomAssetType } from '../../src/types/enums';
import { ingestedFixture, CDXGEN_BACKEND, CDXGEN_REBOM, CDXGEN_CLI, CURATED_BACKEND, CURATED_REBOM, CURATED_CLI } from './cbomFixtureSupport';

// CBOM-3 architecture 4.2: the algorithm name normaliser, one case per line of the design's table, and
// the dedup probes across the cdxgen and curated file of each target.

interface Row { name: string; slots?: AlgorithmSlots; canonicalName: string; family: CbomAlgorithmFamily | null; key: string }

function run(name: string, slots: AlgorithmSlots = {}) {
    const c = canonicalAlgorithm(name, slots);
    return { canonicalName: c.canonicalName, family: c.family, key: algorithmIdentityKey(c, slots) };
}

const F = CbomAlgorithmFamily;
const ROWS: Row[] = [
    { name: 'SHA-256', canonicalName: 'SHA-256', family: F.SHA_2, key: 'algorithm|sha-256|hash' },
    { name: 'sha256', canonicalName: 'SHA-256', family: F.SHA_2, key: 'algorithm|sha-256|hash' },
    { name: 'SHA2-256', canonicalName: 'SHA-256', family: F.SHA_2, key: 'algorithm|sha-256|hash' },
    { name: 'SHA256', canonicalName: 'SHA-256', family: F.SHA_2, key: 'algorithm|sha-256|hash' },
    { name: 'SHA-1', canonicalName: 'SHA-1', family: F.SHA_1, key: 'algorithm|sha-1|hash' },
    { name: 'SHA1', canonicalName: 'SHA-1', family: F.SHA_1, key: 'algorithm|sha-1|hash' },
    { name: 'SHA-512/256', canonicalName: 'SHA-512/256', family: F.SHA_2, key: 'algorithm|sha-512/256|hash' },
    { name: 'SHA3-256', canonicalName: 'SHA3-256', family: F.SHA_3, key: 'algorithm|sha3-256|hash' },
    { name: 'MD5', canonicalName: 'MD5', family: F.MD, key: 'algorithm|md5|hash' },
    { name: 'BLAKE2b-256', canonicalName: 'BLAKE2b-256', family: F.BLAKE, key: 'algorithm|blake2b-256|hash' },

    { name: 'HMAC-SHA-256', canonicalName: 'HMAC-SHA-256', family: F.HMAC, key: 'algorithm|hmac-sha-256|mac' },
    { name: 'HmacSHA256', canonicalName: 'HMAC-SHA-256', family: F.HMAC, key: 'algorithm|hmac-sha-256|mac' },
    { name: 'HMAC-SHA256', canonicalName: 'HMAC-SHA-256', family: F.HMAC, key: 'algorithm|hmac-sha-256|mac' },
    { name: 'HMAC-MD5', canonicalName: 'HMAC-MD5', family: F.HMAC, key: 'algorithm|hmac-md5|mac' },

    { name: 'hkdfWithSha256', canonicalName: 'HKDF-SHA-256', family: F.HKDF, key: 'algorithm|hkdf-sha-256|kdf' },
    { name: 'HKDF-SHA-256', canonicalName: 'HKDF-SHA-256', family: F.HKDF, key: 'algorithm|hkdf-sha-256|kdf' },
    { name: 'PBKDF2WithHmacSHA256', canonicalName: 'PBKDF2-SHA-256', family: F.PBKDF2, key: 'algorithm|pbkdf2-sha-256|kdf' },
    { name: 'PBKDF2-HMAC-SHA256', canonicalName: 'PBKDF2-SHA-256', family: F.PBKDF2, key: 'algorithm|pbkdf2-sha-256|kdf' },
    { name: 'PBKDF2-SHA-256', canonicalName: 'PBKDF2-SHA-256', family: F.PBKDF2, key: 'algorithm|pbkdf2-sha-256|kdf' },
    { name: 'PBKDF2', canonicalName: 'PBKDF2', family: F.PBKDF2, key: 'algorithm|pbkdf2|kdf' },

    { name: 'AES', slots: { parameterSetIdentifier: '256', mode: 'gcm', primitive: 'block-cipher' }, canonicalName: 'AES-256-GCM', family: F.AES, key: 'algorithm|aes-256-gcm|ae' },
    { name: 'AES-256-GCM', slots: { primitive: 'unknown' }, canonicalName: 'AES-256-GCM', family: F.AES, key: 'algorithm|aes-256-gcm|ae' },
    { name: 'aes256gcm', canonicalName: 'AES-256-GCM', family: F.AES, key: 'algorithm|aes-256-gcm|ae' },
    { name: 'AES256-GCM', slots: { primitive: 'ae' }, canonicalName: 'AES-256-GCM', family: F.AES, key: 'algorithm|aes-256-gcm|ae' },
    { name: 'AES', slots: { primitive: 'block-cipher' }, canonicalName: 'AES', family: F.AES, key: 'algorithm|aes|block-cipher' },
    { name: 'DESede', canonicalName: '3DES', family: F.TRIPLE_DES, key: 'algorithm|3des|' },

    { name: 'RSA', slots: { parameterSetIdentifier: '2048', padding: 'pkcs1v15', primitive: 'signature' }, canonicalName: 'RSA-PKCS1-1.5-2048', family: F.RSA, key: 'algorithm|rsa-pkcs1-1.5-2048|signature' },
    { name: 'RSA-PKCS1-1.5-SHA-256', canonicalName: 'RSA-PKCS1-1.5-SHA-256', family: F.RSA, key: 'algorithm|rsa-pkcs1-1.5-sha-256|signature' },
    { name: 'SHA256withRSA', canonicalName: 'RSA-PKCS1-1.5-SHA-256', family: F.RSA, key: 'algorithm|rsa-pkcs1-1.5-sha-256|signature' },
    { name: 'RSA-PSS-SHA-384', canonicalName: 'RSA-PSS-SHA-384', family: F.RSA, key: 'algorithm|rsa-pss-sha-384|signature' },
    { name: 'RSA-OAEP', canonicalName: 'RSA-OAEP', family: F.RSA, key: 'algorithm|rsa-oaep|pke' },
    { name: 'RSA-2048', slots: { primitive: 'unknown' }, canonicalName: 'RSA-2048', family: F.RSA, key: 'algorithm|rsa-2048|' },

    { name: 'ECDSA-P-256', canonicalName: 'ECDSA-P-256', family: F.ECDSA, key: 'algorithm|ecdsa-p-256|signature' },
    { name: 'ECDSA', slots: { curve: 'nist/P-256' }, canonicalName: 'ECDSA-P-256', family: F.ECDSA, key: 'algorithm|ecdsa-p-256|signature' },
    { name: 'ecdsa-secp256r1', canonicalName: 'ECDSA-P-256', family: F.ECDSA, key: 'algorithm|ecdsa-p-256|signature' },
    { name: 'ECDSA-P-256-SHA-256', canonicalName: 'ECDSA-P-256-SHA-256', family: F.ECDSA, key: 'algorithm|ecdsa-p-256-sha-256|signature' },
    { name: 'ECDSA-SHA-256', canonicalName: 'ECDSA-SHA-256', family: F.ECDSA, key: 'algorithm|ecdsa-sha-256|signature' },
    { name: 'EC-P-384', slots: { primitive: 'unknown' }, canonicalName: 'EC-P-384', family: F.EC, key: 'algorithm|ec-p-384|' },
    { name: 'ECDH-P-521', canonicalName: 'ECDH-P-521', family: F.ECDH, key: 'algorithm|ecdh-p-521|key-agree' },

    { name: 'Ed25519', canonicalName: 'Ed25519', family: F.EDDSA, key: 'algorithm|ed25519|signature' },
    { name: 'x25519', canonicalName: 'X25519', family: F.XDH, key: 'algorithm|x25519|key-agree' },
    { name: 'X25519', canonicalName: 'X25519', family: F.XDH, key: 'algorithm|x25519|key-agree' },
    { name: 'ML-KEM-768', slots: { primitive: 'kem' }, canonicalName: 'ML-KEM-768', family: F.ML_KEM, key: 'algorithm|ml-kem-768|kem' },
    { name: 'X25519MLKEM768', slots: { primitive: 'key-agree' }, canonicalName: 'X25519MLKEM768', family: F.HYBRID_KEM, key: 'algorithm|x25519mlkem768|key-agree' },
    { name: 'CSPRNG', canonicalName: 'CSPRNG', family: F.RNG, key: 'algorithm|csprng|drbg' },
    { name: 'PRNG', canonicalName: 'PRNG', family: F.RNG, key: 'algorithm|prng|drbg' },

    { name: 'FooCipher', slots: { parameterSetIdentifier: '128' }, canonicalName: 'FooCipher', family: null, key: 'algorithm|foocipher||p=128' },
    { name: 'FooCipher', slots: { parameterSetIdentifier: '256' }, canonicalName: 'FooCipher', family: null, key: 'algorithm|foocipher||p=256' }
];

describe('the name table (4.2)', () => {
    for (const row of ROWS) {
        it(`${row.name} ${JSON.stringify(row.slots ?? {})}`, () => {
            expect(run(row.name, row.slots)).toStrictEqual({ canonicalName: row.canonicalName, family: row.family, key: row.key });
        });
    }

    it('same-key and different-key groups hold', () => {
        expect(run('hkdfWithSha256').key).toBe(run('HKDF-SHA-256').key);
        expect(run('PBKDF2').key).not.toBe(run('PBKDF2-SHA-256').key);
        expect(run('PBKDF2').family).toBe(run('PBKDF2-SHA-256').family);
        expect(run('SHA256withRSA').key).toBe(run('RSA-PKCS1-1.5-SHA-256').key);
        expect(new Set([run('ECDSA-P-256-SHA-256').key, run('ECDSA-SHA-256').key, run('ECDSA-P-256').key]).size).toBe(3);
        expect(run('CSPRNG').key).not.toBe(run('PRNG').key);
    });

    it('a name with no rule keeps its spelling, trimmed, inner white space collapsed', () => {
        expect(run('  Foo   Cipher  X ').canonicalName).toBe('Foo Cipher X');
    });
});

describe('cdxgen and curated names meet (4.2 cross-file case)', () => {
    const parsed: Record<string, ParsedCbomDocument> = {};
    beforeAll(async () => {
        for (const f of [CDXGEN_BACKEND, CDXGEN_REBOM, CDXGEN_CLI, CURATED_BACKEND, CURATED_REBOM, CURATED_CLI]) parsed[f] = parseCbom(await ingestedFixture(f));
    });

    const shared = (scanner: string, curated: string): string[] => {
        const curatedKeys = new Set(parsed[curated].assets.map((a) => a.identityKey));
        return parsed[scanner].assets
            .filter((a) => a.assetType === CbomAssetType.ALGORITHM && curatedKeys.has(a.identityKey))
            .map((a) => a.algorithm!.canonicalName)
            .sort();
    };

    it('backend, rebom-backend and rearm-cli share exactly the design names', () => {
        expect(shared(CDXGEN_BACKEND, CURATED_BACKEND)).toStrictEqual(['Ed25519', 'HKDF-SHA-256', 'HMAC-SHA-256', 'SHA-256']);
        expect(shared(CDXGEN_REBOM, CURATED_REBOM)).toStrictEqual(['AES-256-GCM', 'SHA-256']);
        expect(shared(CDXGEN_CLI, CURATED_CLI)).toStrictEqual(['HMAC-SHA-256', 'SHA-256', 'SHA-512']);
    });

    it('no other asset of a cdxgen file shares a key with its curated file', () => {
        for (const [scanner, curated] of [[CDXGEN_BACKEND, CURATED_BACKEND], [CDXGEN_REBOM, CURATED_REBOM], [CDXGEN_CLI, CURATED_CLI]]) {
            const curatedKeys = new Set(parsed[curated].assets.map((a) => a.identityKey));
            const nonAlgorithmShared = parsed[scanner].assets.filter((a) => a.assetType !== CbomAssetType.ALGORITHM && curatedKeys.has(a.identityKey));
            expect(nonAlgorithmShared.map((a) => a.identityKey), scanner).toStrictEqual([]);
        }
    });
});
