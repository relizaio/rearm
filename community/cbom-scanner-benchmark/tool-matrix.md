# CBOM tools vs a hand-made list (product scope, 2026-12-29)

How this was made, and its limits: [README.md](README.md).

## Summary

- List: three AI analysts listed every crypto use by hand, blind to each other and to tool output; others then checked every row. Uses / algorithms:
  backend (Java) 101 / 31, rebom-backend (TS) 30 / 12, rearm-cli (Go) 55 / 29; 186 uses in total. No person has checked the rows; two AI reviewers re-checked 14 disputed
  places on 2026-12-29, which removed 6 uses in code that nothing calls and added the used/supported mark.
- 136 of the 186 normally run (used). 50 run only if another party or a non-default setting picks them (supported). 11 rows are in code that only the Pro edition calls (marked "Pro"). The tools find 66 and 9 of the used and supported ones.
- 46% of the uses are direct crypto calls (85). The rest: inside libraries (62), connections such as TLS and mail login (20), other
  programs we start, such as gpg and ssh-keygen (14), settings (5).
- cdxgen 13.12.0 with its Go plugins and our Go filter finds 27% of all uses and 56% of direct calls, and 90% of what it
  reports is right.
- oqs-scanner and CryptoScan find a little more (33% and 33%) and pqaudit about the same (29%), but 84-92% of what these three report matches no listed use.
- All tools together find 75 of 186: 68 of 85 direct calls, 7 of the other 101.
- Public-key algorithms a quantum computer could break: 28 uses, all tools together find 14, cdxgen 13.12.0 finds 3.
  Legacy algorithms (MD5, MD4, DES, SHA-1 and what is built on them): 24 uses, found by no tool.
- Found by no tool: sign-in token algorithms (JWT RS, PS and ES); SHA3 and BLAKE2b download checksums; TLS key exchange (ECDH, X25519, ML-KEM hybrids); PGP and SSH signatures; MD5, MD4, DES, HMAC-MD5, SHA-1, PBKDF2-HMAC-SHA1; Argon2id, SCRAM-SHA-256; constant-time compare; git transport.

## Scores

| Tool | Found (right + generic) | Reports right | Right, of reports naming an algorithm | Direct | Library | Protocol | Subprocess | Config | Notes |
|---|---|---|---|---|---|---|---|---|---|
| cdxgen 13.12.0 + Go filter | 27% (49 + 2) | 90% (52 of 58) | 94% | 48/85 | 2/62 | 1/20 | 0/14 | 0/5 | Go variable names filtered out |
| cdxgen 13.12.0 | 27% (49 + 2) | 33% (52 of 156) | 94% | 48/85 | 2/62 | 1/20 | 0/14 | 0/5 | 98 Go variable names reported as keys |
| dep-scan 7.0.0 + Go filter | 27% (48 + 2) | 85% (51 of 60) | 89% | 48/85 | 1/62 | 1/20 | 0/14 | 0/5 | runs cdxgen 13.12.0 inside |
| dep-scan 7.0.0 | 27% (48 + 2) | 32% (51 of 158) | 89% | 48/85 | 1/62 | 1/20 | 0/14 | 0/5 | same Go variable names |
| cdxgen 13.11.0 + Go filter | 17% (30 + 2) | 56% (33 of 59) | 58% | 29/85 | 2/62 | 1/20 | 0/14 | 0/5 | older version; names 19 Java SHA-256 sites SHA-1 |
| CBOMkit 3.0.0-beta.3 (backend only) | 23% (23 + 0) | 82% (23 of 28) | 92% | 23/43 | 0/45 | 0/11 | 0/0 | 0/2 | pre-release; no TypeScript; Go not tested (licence) |
| oqs-scanner 2.2.1 | 33% (55 + 7) | 16% (75 of 481) | 16% | 57/85 | 5/62 | 0/20 | 0/14 | 0/5 | most found; runs CryptoScan inside; 6 engines not installed |
| CryptoScan 1.5.0 | 33% (0 + 61) | 8% (73 of 896) | 15% | 59/85 | 1/62 | 0/20 | 0/14 | 1/5 | generic names only; 414 certificate remarks |
| pqaudit 0.6.0 | 29% (46 + 8) | 13% (80 of 639) | 13% | 53/85 | 1/62 | 0/20 | 0/14 | 0/5 | its CBOM is not schema-valid: component type crypto-asset instead of cryptographic-asset |
| qrp-mcp 0.62.0 | 11% (14 + 6) | 21% (25 of 119) | 21% | 19/85 | 1/62 | 0/20 | 0/14 | 0/5 | does not report SHA-2, HMAC, AES or key derivation by design: finds 20 of the 86 uses it covers |

A report is right when it matches a listed use. Differences of 1 to 3 uses between tools mean nothing. All tools were the latest release on 2026-12-29
(cdxgen 13.11.0 is kept for comparison). Every tool read the same copy of the code, without tests, docs and CI files; outputs were not edited.

## What each tool gets right and misses

| Tool | Finds | Misses |
|---|---|---|
| cdxgen 13.12.0 | SHA-256 38/46, Ed25519 3/8, AES-256-GCM 2/4, HMAC-SHA256 2/2, HKDF-SHA256 1/1, JWT-HS256 1/4, PBKDF2-HMAC-SHA256 1/1, SHA-512 1/3, TLS 1/15, X509-SPKI 1/3 | 37 direct calls (CSPRNG 11, MD5 6, Ed25519 5, SHA-256 3, ECDSA-P256 2, ECDSA-P384 2, ECDSA-P521 2, SHA-384 2, CONSTANT-TIME-COMPARE 1, SHA-1 1, SHA-512 1, X509-SPKI 1) and 98 of the 101 other uses |
| dep-scan 7.0.0 | SHA-256 38/46, Ed25519 3/8, AES-256-GCM 2/4, HMAC-SHA256 2/2, HKDF-SHA256 1/1, PBKDF2-HMAC-SHA256 1/1, SHA-512 1/3, TLS 1/15, X509-SPKI 1/3 | 37 direct calls (CSPRNG 11, MD5 6, Ed25519 5, SHA-256 3, ECDSA-P256 2, ECDSA-P384 2, ECDSA-P521 2, SHA-384 2, CONSTANT-TIME-COMPARE 1, SHA-1 1, SHA-512 1, X509-SPKI 1) and 99 of the 101 other uses |
| CBOMkit (backend only) | SHA-256 19/23, CSPRNG 3/10, HMAC-SHA256 1/1 | 20 direct calls (Ed25519 6, MD5 6, SHA-256 3, HKDF-SHA256 1, SHA-1 1, SHA-384 1, SHA-512 1, X509-SPKI 1) and 58 of the 58 other uses |
| oqs-scanner | SHA-256 40/46, Ed25519 8/8, JWT-HS256 4/4, ECDSA-P256 2/2, ECDSA-P384 2/2, ECDSA-P521 2/2, HMAC-SHA256 2/2, HKDF-SHA256 1/1, SHA-512 1/3 | 28 direct calls (CSPRNG 11, MD5 6, AES-256-GCM 2, SHA-384 2, X509-SPKI 2, CONSTANT-TIME-COMPARE 1, PBKDF2-HMAC-SHA256 1, SHA-1 1, SHA-256 1, SHA-512 1) and 96 of the 101 other uses |
| CryptoScan | SHA-256 40/46, Ed25519 8/8, ECDSA-P256 2/2, ECDSA-P384 2/2, ECDSA-P521 2/2, HMAC-SHA256 2/2, HKDF-SHA256 1/1, SHA-384 1/3, SHA-512 1/3, X509-CERT 1/3, X509-SPKI 1/3 | 26 direct calls (CSPRNG 11, MD5 6, AES-256-GCM 2, CONSTANT-TIME-COMPARE 1, PBKDF2-HMAC-SHA256 1, SHA-1 1, SHA-256 1, SHA-384 1, SHA-512 1, X509-SPKI 1) and 99 of the 101 other uses |
| pqaudit | SHA-256 38/46, Ed25519 8/8, ECDSA-P256 2/2, ECDSA-P384 2/2, ECDSA-P521 2/2, SHA-384 1/3, SHA-512 1/3 | 32 direct calls (CSPRNG 11, MD5 6, SHA-256 3, AES-256-GCM 2, HMAC-SHA256 2, X509-SPKI 2, CONSTANT-TIME-COMPARE 1, HKDF-SHA256 1, PBKDF2-HMAC-SHA256 1, SHA-1 1, SHA-384 1, SHA-512 1) and 100 of the 101 other uses |
| qrp-mcp | Ed25519 8/8, CSPRNG 6/19, ECDSA-P256 2/2, ECDSA-P384 2/2, ECDSA-P521 2/2 | 66 direct calls (SHA-256 41, MD5 6, CSPRNG 5, AES-256-GCM 2, HMAC-SHA256 2, SHA-384 2, SHA-512 2, X509-SPKI 2, CONSTANT-TIME-COMPARE 1, HKDF-SHA256 1, PBKDF2-HMAC-SHA256 1, SHA-1 1) and 100 of the 101 other uses |

## How to read the rows

Y = found with the right algorithm; g = found, generic name only (for example "SHA-2", "ECC"); X = reported here, but as another algorithm or only
the hash inside it; . = missed; n/a = tool not run on this codebase. Match = same file, within 3 lines of the line or a second accepted line.
cdx12 = cdxgen 13.12.0 (the Go filter changes no row), cdx11 = cdxgen 13.11.0, dep = dep-scan, cbk = CBOMkit, oqs = oqs-scanner, csc = CryptoScan,
pqa = pqaudit, qrp = qrp-mcp. Normally runs: used = runs in a normal set-up when its feature is used; supported = only if another party or a
non-default connection setting picks it, or on an unusual request; Pro = the code is called only in the Pro edition. The reason is in the note column of the list files. This mark is an AI judgement and changes no score. Code: rearm ecf3997, rearm-cli 75d7170.

## backend: 101 uses, 31 algorithms, 37 found by some tool

| kind | algorithm | purpose | file:line | evidence | normally runs | cdx12 | cdx11 | dep | cbk | oqs | csc | pqa | qrp |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| direct | CSPRNG | CLI login user code | src/main/java/io/reliza/common/CliSessionCodes.java:43 | sb.append(USER_CODE_ALPHABET[RANDOM.nextInt(USER_CODE_ALPHABET.length)]); | used | . | . | . | Y | . | . | . | Y |
| direct | CSPRNG | device code / refresh token secret | src/main/java/io/reliza/common/CliSessionCodes.java:59 | RANDOM.nextBytes(b); | used | . | . | . | Y | . | . | . | Y |
| direct | CSPRNG | per-installation token pepper | src/main/java/io/reliza/service/SystemInfoService.java:391 | new SecureRandom().nextBytes(raw); | used | . | . | . | Y | . | . | . | Y |
| direct | Ed25519 | sign an SBOM (JSF) | src/main/java/io/reliza/service/LocalKeySigner.java:51 | Signature signature = Signature.getInstance(ED25519); | used | . | . | . | . | Y | g | Y | Y |
| direct | Ed25519 | load the private signing key | src/main/java/io/reliza/service/LocalKeySigner.java:78 | return KeyFactory.getInstance(ED25519).generatePrivate(new PKCS8EncodedKeySpec(der)); | used | . | . | . | . | Y | g | Y | Y |
| direct | Ed25519 | generate SBOM signing key | src/main/java/io/reliza/service/SbomSigningKeyService.java:158 | pair = KeyPairGenerator.getInstance(ED25519).generateKeyPair(); | used | . | . | . | . | Y | g | Y | Y |
| direct | Ed25519 | load imported private key | src/main/java/io/reliza/service/SbomSigningKeyService.java:178 | PrivateKey privateKey = KeyFactory.getInstance(ED25519) | used | Y | Y | Y | . | Y | g | Y | Y |
| direct | Ed25519 | read back derived public key | src/main/java/io/reliza/service/SbomSigningKeyService.java:184 | KeyFactory.getInstance(ED25519).generatePublic(new X509EncodedKeySpec(spki)); | used | . | . | . | . | Y | g | Y | Y |
| direct | Ed25519 | parse imported PKCS#8 key | src/main/java/io/reliza/service/SbomSigningKeyService.java:254 | PrivateKey pk = KeyFactory.getInstance(ED25519).generatePrivate(new PKCS8EncodedKeySpec... | used | Y | Y | Y | . | Y | g | Y | Y |
| direct | HKDF-SHA256 | token signing key derivation | src/main/java/io/reliza/service/ApiTokenService.java:359 | javax.crypto.KDF kdf = javax.crypto.KDF.getInstance("HKDF-SHA256"); | used | Y | X | Y | . | g | g | X | . |
| direct | HMAC-SHA256 | webhook payload signature | src/main/java/io/reliza/service/WebhookChannelDispatcher.java:234 | Mac mac = Mac.getInstance("HmacSHA256"); | used | Y | Y | Y | Y | Y | g | X | . |
| direct | MD5 | name-based UUID (non-security) | src/main/java/io/reliza/service/CanonicalContentPolicy.java:99 | return UUID.nameUUIDFromBytes((CONTENT_KEY_PREFIX + org + ":" + digest).getBytes(Standa... | used | . | . | . | . | . | . | . | . |
| direct | MD5 | name-based UUID (non-security) | src/main/java/io/reliza/service/OpenVexService.java:402 | UUID id = UUID.nameUUIDFromBytes(seed.getBytes(StandardCharsets.UTF_8)); | used | . | . | . | . | . | . | . | . |
| direct | MD5 | name-based UUID (non-security) | src/main/java/io/reliza/service/ReleaseService.java:6004 | UUID serialUuid = UUID.nameUUIDFromBytes(serialSeed.getBytes(java.nio.charset.StandardC... | used | . | . | . | . | . | . | . | . |
| direct | MD5 | name-based UUID (non-security) | src/main/java/io/reliza/service/ReleaseService.java:6030 | UUID serialUuid = UUID.nameUUIDFromBytes(serialSeed.getBytes(java.nio.charset.StandardC... | used | . | . | . | . | . | . | . | . |
| direct | MD5 | name-based UUID (non-security) | src/main/java/io/reliza/service/SbomComponentService.java:3321 | return UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)); | used | . | . | . | . | . | . | . | . |
| direct | MD5 | name-based UUID (non-security) | src/main/java/io/reliza/service/tea/TeaTransformerService.java:255 | return UUID.nameUUIDFromBytes((DISTRIBUTION_ID_NAMESPACE + deliverable).getBytes(Standa... | used | . | . | . | . | . | . | . | . |
| direct | SHA-1 | digests of a registry download | src/main/java/io/reliza/service/registryhash/CappedDigestingSubscriber.java:50 | for (String alg : FILE_ALGORITHMS) digests.put(alg, MessageDigest.getInstance(alg)); | used | . | . | . | . | . | . | . | . |
| direct | SHA-256 | shortened hash of a value for logs | src/main/java/io/reliza/common/LogSafe.java:239 | byte[] d = MessageDigest.getInstance("SHA-256").digest(lower.getBytes(StandardCharsets.... | used | Y | X | Y | Y | Y | g | Y | . |
| direct | SHA-256 | SSH public key fingerprint | src/main/java/io/reliza/common/SigningKeyFingerprintUtil.java:42 | byte[] digest = MessageDigest.getInstance("SHA-256").digest(keyBytes); | used | Y | X | Y | Y | Y | g | Y | . |
| direct | SHA-256 | digest of an uploaded artifact stream | src/main/java/io/reliza/common/Utils.java:534 | md = MessageDigest.getInstance("SHA-256"); | used | Y | X | Y | Y | Y | g | Y | . |
| direct | SHA-256 | digest of artifact bytes | src/main/java/io/reliza/common/Utils.java:556 | return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); | used | Y | X | Y | Y | Y | g | Y | . |
| direct | SHA-256 | notification dedup hash | src/main/java/io/reliza/service/AgentBoardNotifier.java:155 | byte[] d = MessageDigest.getInstance("SHA-256").digest(String.valueOf(message).getBytes... | used | Y | X | Y | Y | Y | g | Y | . |
| direct | SHA-256 | board content hash | src/main/java/io/reliza/service/AgentBoardService.java:2113 | MessageDigest md = MessageDigest.getInstance("SHA-256"); | used | Y | X | Y | Y | Y | g | Y | . |
| direct | SHA-256 | board content hash | src/main/java/io/reliza/service/AgentBoardService.java:2129 | MessageDigest md = MessageDigest.getInstance("SHA-256"); | used | Y | X | Y | Y | Y | g | Y | . |
| direct | SHA-256 | document content hash | src/main/java/io/reliza/service/AgentDocumentService.java:777 | actual = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); | used | Y | X | Y | Y | Y | g | Y | . |
| direct | SHA-256 | document content hash | src/main/java/io/reliza/service/AgentDocumentService.java:2518 | return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json)); | used | Y | X | Y | Y | Y | g | Y | . |
| direct | SHA-256 | cache key derived from an API key check | src/main/java/io/reliza/service/ApiKeyService.java:225 | MessageDigest md = MessageDigest.getInstance("SHA-256"); | used | Y | X | Y | Y | Y | g | Y | . |
| direct | SHA-256 | token signing key id | src/main/java/io/reliza/service/ApiTokenService.java:164 | byte[] h = MessageDigest.getInstance("SHA-256").digest(key); | used | Y | X | Y | Y | Y | g | Y | . |
| direct | SHA-256 | secret/key fingerprint | src/main/java/io/reliza/service/ApiTokenService.java:370 | byte[] h = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_... | used | Y | Y | Y | Y | Y | g | Y | . |
| direct | SHA-256 | content hash of a branding asset | src/main/java/io/reliza/service/BrandingService.java:286 | byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes); | used | Y | X | Y | Y | Y | g | Y | . |
| direct | SHA-256 | content hash of a declarative config | src/main/java/io/reliza/service/DeclarativeConfigService.java:663 | MessageDigest md = MessageDigest.getInstance("SHA-256"); | used | Y | X | Y | Y | Y | g | Y | . |
| direct | SHA-256 | catalogue content hash | src/main/java/io/reliza/service/ElementCheckCatalogueService.java:370 | return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json)); | used | Y | X | Y | Y | Y | g | Y | . |
| direct | SHA-256 | finding dimension key (non-security) | src/main/java/io/reliza/service/FindingDimKey.java:83 | return MessageDigest.getInstance("SHA-256").digest(input); | used | Y | X | Y | Y | Y | g | Y | . |
| direct | SHA-256 | preview/selection hash | src/main/java/io/reliza/service/SupportBulkActService.java:78 | MessageDigest md = MessageDigest.getInstance("SHA-256"); | used | Y | X | Y | Y | Y | g | Y | . |
| direct | SHA-256 | content key of a component slice | src/main/java/io/reliza/service/SyntheticSbomService.java:754 | MessageDigest md = MessageDigest.getInstance("SHA-256"); | used | Y | X | Y | Y | Y | g | Y | . |
| direct | SHA-256 | import dedup hash | src/main/java/io/reliza/service/VexImportService.java:1682 | return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content)); | used | Y | X | Y | Y | Y | g | Y | . |
| direct | SHA-256 | digests of a registry download | src/main/java/io/reliza/service/registryhash/CappedDigestingSubscriber.java:50 | for (String alg : FILE_ALGORITHMS) digests.put(alg, MessageDigest.getInstance(alg)); | used | . | . | . | . | . | . | . | . |
| direct | SHA-256 | content hash in SQL migration | src/main/resources/db/migration/V107__fda_workflow.sql:292 | encode(sha256(convert_to(uuid::text // state // latest_version::text // record_data::te... | used | . | . | . | . | Y | g | . | . |
| direct | SHA-256 | content hash in SQL migration | src/main/resources/db/migration/V107__fda_workflow.sql:302 | encode(sha256(convert_to(s.uuid::text // s.state // s.latest_version::text // s.record_... | used | . | . | . | . | Y | g | . | . |
| direct | SHA-384 | digests of a registry download | src/main/java/io/reliza/service/registryhash/CappedDigestingSubscriber.java:50 | for (String alg : FILE_ALGORITHMS) digests.put(alg, MessageDigest.getInstance(alg)); | used | . | . | . | . | . | . | . | . |
| direct | SHA-512 | digests of a registry download | src/main/java/io/reliza/service/registryhash/CappedDigestingSubscriber.java:50 | for (String alg : FILE_ALGORITHMS) digests.put(alg, MessageDigest.getInstance(alg)); | used | . | . | . | . | . | . | . | . |
| direct | X509-SPKI | encode the generated public key | src/main/java/io/reliza/service/SbomSigningKeyService.java:162 | byte[] spki = pair.getPublic().getEncoded(); | used | . | . | . | . | . | . | . | . |
| library | AES-256-GCM | secret-at-rest encryptor (Spring Encryptors.delux) | src/main/java/io/reliza/service/EncryptionService.java:26 | this.teNew = Encryptors.delux(relizaConfigProps.getEncryption().password(), | used | . | . | . | . | . | . | . | . |
| library | AES-256-GCM | secret-at-rest encryptor (Spring Encryptors.delux) | src/main/java/io/reliza/service/EncryptionService.java:28 | this.teOld = Encryptors.delux(relizaConfigProps.getEncryption().oldPassword(), | used | . | . | . | . | . | . | . | . |
| library | Argon2id | verify invitation secret | src/main/java/io/reliza/model/OrganizationData.java:864 | if (encoder.matches(secret, curInv.secret)) { | used, Pro | . | . | . | . | . | . | . | . |
| library | Argon2id | verify email verification secret | src/main/java/io/reliza/model/UserData.java:481 | && encoder.matches(secret, eo.verificationChallenge) | used, Pro | . | . | . | . | . | . | . | . |
| library | Argon2id | verify API key secret | src/main/java/io/reliza/service/ApiKeyService.java:645 | if (encoder.matches(ahp.getApiKey(), sec.getHash())) { | used | . | . | . | . | . | . | . | . |
| library | Argon2id | hash API key secret | src/main/java/io/reliza/service/ApiKeyService.java:895 | return Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8().encode(cleartext); | used | . | . | . | . | . | . | . | . |
| library | Argon2id | hash invitation secret | src/main/java/io/reliza/service/OrganizationService.java:708 | String secret = encoder.encode(urlSafeKey); | used, Pro | . | . | . | . | . | . | . | . |
| library | Argon2id | hash email verification secret | src/main/java/io/reliza/service/UserService.java:975 | String secret = encoder.encode(urlSafeKey); | used | . | . | . | . | . | . | . | . |
| library | CONSTANT-TIME-COMPARE | CSRF token comparison in Spring Security | src/main/java/io/reliza/ws/App.java:424 | .csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse()) | supported | . | . | . | . | . | . | . | . |
| library | CSPRNG | API key secret (Spring KeyGenerators) | src/main/java/io/reliza/service/ApiKeyService.java:890 | for (int i = 0; i < 4; i++) keyBuilder.append(KeyGenerators.string().generateKey()); | used | . | . | . | . | . | . | . | . |
| library | CSPRNG | DIGEST-MD5 client nonce | src/main/java/io/reliza/service/EmailService.java:82 | props.put("mail.smtp.auth", "true"); | supported | . | . | . | . | . | . | . | . |
| library | CSPRNG | DIGEST-MD5 client nonce | src/main/java/io/reliza/service/EmailService.java:162 | props.put("mail.smtp.auth", "true"); | supported, Pro | . | . | . | . | . | . | . | . |
| library | CSPRNG | invitation secret (Spring KeyGenerators) | src/main/java/io/reliza/service/OrganizationService.java:700 | keyBuilder.append(KeyGenerators.string().generateKey()); | used, Pro | . | . | . | . | . | . | . | . |
| library | CSPRNG | email verification secret (Spring KeyGenerators) | src/main/java/io/reliza/service/UserService.java:969 | keyBuilder.append(KeyGenerators.string().generateKey()); | used | . | . | . | . | . | . | . | . |
| library | CSPRNG | CSRF token (random UUID in the Spring repository) | src/main/java/io/reliza/ws/App.java:424 | .csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse()) | used | . | . | . | . | . | . | . | . |
| library | Ed25519 | derive public key from seed (BouncyCastle) | src/main/java/io/reliza/service/SbomSigningKeyService.java:180 | byte[] x = new Ed25519PrivateKeyParameters(seedBytes, 0).generatePublicKey().getEncoded(); | used | Y | Y | Y | . | Y | g | Y | Y |
| library | JWT-ES256 | verify federated CI assertion, algorithms from issuer JWKS | src/main/java/io/reliza/service/FederatedAssertionService.java:280 | NimbusJwtDecoder decoder = NimbusJwtDecoder.withIssuerLocation(issuer).restOperations(r... | supported | . | . | . | . | . | . | . | . |
| library | JWT-ES384 | verify federated CI assertion, algorithms from issuer JWKS | src/main/java/io/reliza/service/FederatedAssertionService.java:280 | NimbusJwtDecoder decoder = NimbusJwtDecoder.withIssuerLocation(issuer).restOperations(r... | supported | . | . | . | . | . | . | . | . |
| library | JWT-ES512 | verify federated CI assertion, algorithms from issuer JWKS | src/main/java/io/reliza/service/FederatedAssertionService.java:280 | NimbusJwtDecoder decoder = NimbusJwtDecoder.withIssuerLocation(issuer).restOperations(r... | supported | . | . | . | . | . | . | . | . |
| library | JWT-HS256 | sign an access token (Nimbus) | src/main/java/io/reliza/service/ApiTokenService.java:224 | jwt.sign(new MACSigner(signing.byKid().get(signing.currentKid()))); | used | . | . | . | . | Y | . | . | . |
| library | JWT-HS256 | sign an access token (Nimbus) | src/main/java/io/reliza/service/ApiTokenService.java:262 | jwt.sign(new MACSigner(signing.byKid().get(signing.currentKid()))); | used | . | . | . | . | Y | . | . | . |
| library | JWT-HS256 | sign an access token (Nimbus) | src/main/java/io/reliza/service/ApiTokenService.java:289 | jwt.sign(new MACSigner(signing.byKid().get(signing.currentKid()))); | used | Y | Y | . | . | Y | . | . | . |
| library | JWT-HS256 | verify an access token (Nimbus) | src/main/java/io/reliza/service/ApiTokenService.java:306 | if (!jwt.verify(new MACVerifier(key))) return Optional.empty(); | used | . | . | . | . | Y | . | . | . |
| library | JWT-PS256 | verify federated CI assertion, algorithms from issuer JWKS | src/main/java/io/reliza/service/FederatedAssertionService.java:280 | NimbusJwtDecoder decoder = NimbusJwtDecoder.withIssuerLocation(issuer).restOperations(r... | supported | . | . | . | . | . | . | . | . |
| library | JWT-PS384 | verify federated CI assertion, algorithms from issuer JWKS | src/main/java/io/reliza/service/FederatedAssertionService.java:280 | NimbusJwtDecoder decoder = NimbusJwtDecoder.withIssuerLocation(issuer).restOperations(r... | supported | . | . | . | . | . | . | . | . |
| library | JWT-PS512 | verify federated CI assertion, algorithms from issuer JWKS | src/main/java/io/reliza/service/FederatedAssertionService.java:280 | NimbusJwtDecoder decoder = NimbusJwtDecoder.withIssuerLocation(issuer).restOperations(r... | supported | . | . | . | . | . | . | . | . |
| library | JWT-RS256 | verify federated CI assertion, algorithms from issuer JWKS | src/main/java/io/reliza/service/FederatedAssertionService.java:280 | NimbusJwtDecoder decoder = NimbusJwtDecoder.withIssuerLocation(issuer).restOperations(r... | used | . | . | . | . | . | . | . | . |
| library | JWT-RS256 | verify login JWT (NimbusJwtDecoder default) | src/main/java/io/reliza/ws/App.java:163 | NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(jwkSetUri).build(); | used | . | . | . | . | . | . | . | . |
| library | JWT-RS384 | verify federated CI assertion, algorithms from issuer JWKS | src/main/java/io/reliza/service/FederatedAssertionService.java:280 | NimbusJwtDecoder decoder = NimbusJwtDecoder.withIssuerLocation(issuer).restOperations(r... | supported | . | . | . | . | . | . | . | . |
| library | JWT-RS512 | verify federated CI assertion, algorithms from issuer JWKS | src/main/java/io/reliza/service/FederatedAssertionService.java:280 | NimbusJwtDecoder decoder = NimbusJwtDecoder.withIssuerLocation(issuer).restOperations(r... | supported | . | . | . | . | . | . | . | . |
| library | MD5 | PostgreSQL password authentication (pgjdbc) | application.yaml:67 | jdbc:postgresql URL, auth method chosen by the server | supported | . | . | . | . | . | . | . | . |
| library | MD5 | PGP key fingerprint, v3/v4/v5+ keys (BouncyCastle) | src/main/java/io/reliza/common/SigningKeyFingerprintUtil.java:56 | PGPPublicKeyRingCollection rings = new PGPPublicKeyRingCollection(in, new JcaKeyFingerp... | supported | . | . | . | . | . | . | . | . |
| library | MD5 | SMTP AUTH DIGEST-MD5 if the server offers it | src/main/java/io/reliza/service/EmailService.java:82 | props.put("mail.smtp.auth", "true"); | supported | . | . | . | . | . | . | . | . |
| library | MD5 | SMTP AUTH DIGEST-MD5 if the server offers it | src/main/java/io/reliza/service/EmailService.java:162 | props.put("mail.smtp.auth", "true"); | supported, Pro | . | . | . | . | . | . | . | . |
| library | PBKDF2-HMAC-SHA1 | secret-at-rest encryptor (Spring Encryptors.delux) | src/main/java/io/reliza/service/EncryptionService.java:26 | this.teNew = Encryptors.delux(relizaConfigProps.getEncryption().password(), | used | . | . | . | . | . | . | . | . |
| library | PBKDF2-HMAC-SHA1 | secret-at-rest encryptor (Spring Encryptors.delux) | src/main/java/io/reliza/service/EncryptionService.java:28 | this.teOld = Encryptors.delux(relizaConfigProps.getEncryption().oldPassword(), | used | . | . | . | . | . | . | . | . |
| library | PGP | parse PGP public key | src/main/java/io/reliza/common/SigningKeyFingerprintUtil.java:56 | PGPPublicKeyRingCollection rings = new PGPPublicKeyRingCollection(in, new JcaKeyFingerp... | used | . | . | . | . | . | . | . | . |
| library | SCRAM-SHA-256 | PostgreSQL password authentication (pgjdbc) | application.yaml:67 | jdbc:postgresql URL, auth method chosen by the server | used | . | . | . | . | . | . | . | . |
| library | SHA-1 | PGP key fingerprint, v3/v4/v5+ keys (BouncyCastle) | src/main/java/io/reliza/common/SigningKeyFingerprintUtil.java:56 | PGPPublicKeyRingCollection rings = new PGPPublicKeyRingCollection(in, new JcaKeyFingerp... | used | . | . | . | . | . | . | . | . |
| library | SHA-256 | PGP key fingerprint, v3/v4/v5+ keys (BouncyCastle) | src/main/java/io/reliza/common/SigningKeyFingerprintUtil.java:56 | PGPPublicKeyRingCollection rings = new PGPPublicKeyRingCollection(in, new JcaKeyFingerp... | supported | . | . | . | . | . | . | . | . |
| library | TLS | HTTPS client defaults (Reactor Netty via WebClient/RestTemplate) | src/main/java/io/reliza/service/AbstractHttpChannelDispatcher.java:92 | first construction site of this HTTP library | used | . | . | . | . | . | . | . | . |
| library | TLS | HTTPS client defaults (SendGrid, Apache HttpClient) | src/main/java/io/reliza/service/EmailService.java:109 | SendGrid sg = new SendGrid(systemInfoService.getSendGridKey()); | used | . | . | . | . | . | . | . | . |
| library | TLS | HTTPS client defaults (HttpURLConnection) | src/main/java/io/reliza/service/FederatedAssertionService.java:288 | SimpleClientHttpRequestFactory f = new SimpleClientHttpRequestFactory(); | used | . | . | . | . | . | . | . | . |
| library | TLS | HTTPS client defaults (java.net.http) | src/main/java/io/reliza/service/registryhash/RegistryHttp.java:47 | this(HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER) | used | . | . | . | . | . | . | . | . |
| library | X509-SPKI | encode public signing key | src/main/java/io/reliza/service/SbomSigningKeyService.java:181 | byte[] spki = new SubjectPublicKeyInfo(new AlgorithmIdentifier(EdECObjectIdentifiers.id... | used | . | . | . | . | . | . | . | . |
| protocol | DES | SMTP AUTH mechanisms the client accepts (DIGEST-MD5, NTLM) | src/main/java/io/reliza/service/EmailService.java:82 | props.put('mail.smtp.auth', 'true'); | supported | . | . | . | . | . | . | . | . |
| protocol | DES | SMTP AUTH mechanisms the client accepts (DIGEST-MD5, NTLM) | src/main/java/io/reliza/service/EmailService.java:162 | props.put('mail.smtp.auth', 'true'); | supported, Pro | . | . | . | . | . | . | . | . |
| protocol | HMAC-MD5 | SMTP AUTH mechanisms the client accepts (DIGEST-MD5, NTLM) | src/main/java/io/reliza/service/EmailService.java:82 | props.put('mail.smtp.auth', 'true'); | supported | . | . | . | . | . | . | . | . |
| protocol | HMAC-MD5 | SMTP AUTH mechanisms the client accepts (DIGEST-MD5, NTLM) | src/main/java/io/reliza/service/EmailService.java:162 | props.put('mail.smtp.auth', 'true'); | supported, Pro | . | . | . | . | . | . | . | . |
| protocol | MD4 | SMTP AUTH mechanisms the client accepts (DIGEST-MD5, NTLM) | src/main/java/io/reliza/service/EmailService.java:82 | props.put('mail.smtp.auth', 'true'); | supported | . | . | . | . | . | . | . | . |
| protocol | MD4 | SMTP AUTH mechanisms the client accepts (DIGEST-MD5, NTLM) | src/main/java/io/reliza/service/EmailService.java:162 | props.put('mail.smtp.auth', 'true'); | supported, Pro | . | . | . | . | . | . | . | . |
| protocol | TLS | PostgreSQL connection, pgjdbc sslmode default prefer | application.yaml:67 | jdbc:postgresql URL without sslmode | supported | . | . | . | . | . | . | . | . |
| protocol | TLS | SMTP STARTTLS | src/main/java/io/reliza/service/EmailService.java:83 | if (smtpProps.isStarttls()) props.put("mail.smtp.starttls.enable", "true"); | used | . | . | . | . | . | . | . | . |
| protocol | TLS | SMTPS | src/main/java/io/reliza/service/EmailService.java:84 | if (smtpProps.isSsl()) props.put("mail.smtp.ssl.enable", "true"); | used | . | . | . | . | . | . | . | . |
| protocol | TLS | SMTP STARTTLS | src/main/java/io/reliza/service/EmailService.java:163 | if (smtpProps.isStarttls()) props.put("mail.smtp.starttls.enable", "true"); | used, Pro | . | . | . | . | . | . | . | . |
| protocol | TLS | SMTPS | src/main/java/io/reliza/service/EmailService.java:164 | if (smtpProps.isSsl()) props.put("mail.smtp.ssl.enable", "true"); | used, Pro | . | . | . | . | . | . | . | . |
| config | CSPRNG | JVM SecureRandom seed source | start-core.sh:68 | exec java -Djava.security.egd=file:/dev/./urandom \ | used | . | . | . | . | . | . | . | . |
| config | X509-CERT | trust store of the shipped JRE (edited cacerts, copied by jlink) | Dockerfile:44 | RUN sh /gate/jdk-distrust.sh | used | . | . | . | . | . | . | X | . |

## rebom-backend: 30 uses, 12 algorithms, 14 found by some tool

| kind | algorithm | purpose | file:line | evidence | normally runs | cdx12 | cdx11 | dep | cbk | oqs | csc | pqa | qrp |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| direct | AES-256-GCM | encrypt a secret | src/services/encryptionService.ts:94 | const cipher = crypto.createCipheriv(ALGORITHM, newKeyPair.key, iv, { authTagLength: AU... | used | Y | Y | Y | n/a | . | . | . | . |
| direct | AES-256-GCM | decrypt a secret | src/services/encryptionService.ts:154 | const decipher = crypto.createDecipheriv(ALGORITHM, key, iv, { authTagLength: AUTH_TAG_... | used | Y | Y | Y | n/a | . | . | . | . |
| direct | CONSTANT-TIME-COMPARE | compare caller secret | src/services/tea/teaCallerGate.ts:37 | return timingSafeEqual(digest(presented), digest(expected)); | used | . | . | . | n/a | . | . | . | . |
| direct | CSPRNG | random name or token | src/bomResolver.ts:58 | const ref = randomBytes(4).toString('hex'); | used | . | . | . | n/a | . | . | . | . |
| direct | CSPRNG | AES-GCM IV | src/services/encryptionService.ts:93 | const iv = crypto.randomBytes(IV_LENGTH); | used | . | . | . | n/a | . | . | . | Y |
| direct | CSPRNG | random name or token | src/services/tea/teaFetchStore.ts:68 | const fetchId = randomBytes(16).toString('hex'); | used | . | . | . | n/a | . | . | . | . |
| direct | CSPRNG | random name or token | src/services/tea/teaSbomStore.ts:136 | const ref = randomBytes(4).toString('hex'); | used | . | . | . | n/a | . | . | X | . |
| direct | CSPRNG | random name or token | src/services/tea/teaSbomStore.ts:214 | const ref = randomBytes(4).toString('hex'); | used | . | . | . | n/a | . | . | . | . |
| direct | PBKDF2-HMAC-SHA256 | key for secrets at rest | src/services/encryptionService.ts:25 | return crypto.pbkdf2Sync(password, salt, PBKDF2_ITERATIONS, KEY_LENGTH, PBKDF2_DIGEST); | used | g | g | g | n/a | . | . | . | . |
| direct | SHA-256 | content digest | src/services/bom/bomAddService.ts:354 | const newRawDigest = createHash('sha256').update(JSON.stringify(rawBom)).digest('hex'); | used | Y | Y | Y | n/a | Y | g | Y | . |
| direct | SHA-256 | content digest | src/services/bom/bomProcessingService.ts:3950 | const hash = createHash('sha256'); | used | Y | Y | Y | n/a | Y | g | Y | . |
| direct | SHA-256 | digest of a pulled artifact | src/services/oci/ociService.ts:141 | const actualDigest = createHash('sha256').update(rawContent).digest('hex'); | used | Y | Y | Y | n/a | Y | g | Y | . |
| direct | SHA-256 | content digest | src/services/spdx/spdxService.ts:32 | createHash('sha256').update(spdxContent.documentNamespace).digest('hex').substring(0, 8) : | used | Y | Y | Y | n/a | Y | g | Y | . |
| direct | SHA-256 | content digest | src/services/spdx/spdxService.ts:287 | hash: createHash('sha256').update(metadataString).digest('hex').substring(0, 16), | used | Y | Y | Y | n/a | Y | g | Y | . |
| direct | SHA-256 | content digest | src/services/spdx/spdxService.ts:297 | return createHash('sha256').update(JSON.stringify(spdxContent)).digest('hex'); | used | Y | Y | Y | n/a | Y | g | Y | . |
| direct | SHA-256 | hash of the caller secret | src/services/tea/teaCallerGate.ts:32 | return createHash('sha256').update(value, 'utf8').digest(); | used | Y | Y | Y | n/a | Y | g | Y | . |
| direct | SHA-256 | content digest | src/services/tea/teaSbomStore.ts:76 | return createHash('sha256').update(JSON.stringify(doc)).digest('hex'); | used | Y | Y | Y | n/a | Y | g | Y | . |
| direct | SHA-256 | content digest | src/services/tea/teaService.ts:433 | const hash = createHash('sha256'); | used | Y | Y | Y | n/a | Y | g | Y | . |
| library | CSPRNG | CSP nonce of the Apollo Server default landing page | src/graphqlServer.ts:106 | new ApolloServer(...); 5.5.1 landing page nonce = sha256(crypto.randomUUID()) | supported | . | . | . | n/a | . | . | . | . |
| library | MD5 | PostgreSQL password authentication (node-pg) | src/db/pool.ts:3 | export const pool = new pg.Pool({ | supported | . | . | . | n/a | . | . | . | . |
| library | SCRAM-SHA-256 | PostgreSQL password authentication (node-pg) | src/db/pool.ts:3 | export const pool = new pg.Pool({ | used | . | . | . | n/a | . | . | . | . |
| library | SHA-256 | query hash (Apollo Server) | src/graphqlServer.ts:106 | return new ApolloServer<TeaRequestContext>({ | used | . | . | . | n/a | . | . | . | . |
| library | TLS | HTTPS client defaults (Node fetch) | src/services/health/healthService.ts:30 | first construction site of this HTTP library | supported | . | . | . | n/a | . | . | . | . |
| protocol | TLS | PostgreSQL TLS when enabled | src/db/pool.ts:9 | ssl: (process.env.POSTGRES_SSL === 'true') ? true : false | supported | . | . | . | n/a | . | . | . | . |
| subprocess | PGP | import trusted PGP key | src/services/signatureVerifier.ts:234 | await runProc('gpg', ['--batch', '--import', keysPath], env) | used | . | . | . | n/a | . | . | . | . |
| subprocess | PGP | verify PGP signature | src/services/signatureVerifier.ts:237 | const verify = await runProc('gpg', ['--batch', '--status-fd', '1', '--verify', sigPath... | used | . | . | . | n/a | . | . | . | . |
| subprocess | SHA-1 | gpg key fingerprint for v4 keys | src/services/signatureVerifier.ts:237 | const verify = await runProc('gpg', ['--batch', '--status-fd', '1', '--verify', sigPath... | used | . | . | . | n/a | . | . | . | . |
| subprocess | SHA-256 | SSH key fingerprint | src/services/signatureVerifier.ts:201 | const proc = spawnChild('ssh-keygen', ['-lf', keyPath], { env: buildChildEnv(ChildTool.... | used | . | . | . | n/a | . | . | . | . |
| subprocess | SSH-SIG | verify SSH signature | src/services/signatureVerifier.ts:130 | const proc = spawnChild('ssh-keygen', [ | used | . | . | . | n/a | . | . | . | . |
| config | X509-CERT | trust store of the shipped image (Node on the OpenSSL bundle) | Dockerfile:196 | SSL_CERT_FILE set to the Alpine CA bundle, node --use-openssl-ca | used | . | . | . | n/a | . | g | . | . |

## rearm-cli: 55 uses, 29 algorithms, 24 found by some tool

| kind | algorithm | purpose | file:line | evidence | normally runs | cdx12 | cdx11 | dep | cbk | oqs | csc | pqa | qrp |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| direct | CSPRNG | random import check tag | cmd/importSummary.go:354 | if _, err := io.ReadFull(importCheckRandom, b); err != nil { | used | . | . | . | n/a | . | . | . | . |
| direct | CSPRNG | random serial number bytes | cmd/merge_boms.go:284 | _, err := rand.Read(b) | used | . | . | . | n/a | . | . | . | Y |
| direct | CSPRNG | random UUID or id bytes | cmd/spdx_helpers.go:458 | _, err := rand.Read(b) | used | . | . | . | n/a | . | . | . | Y |
| direct | ECDSA-P256 | verify JSF signature | internal/bomscore/signature.go:497 | return ecdsa.Verify(k, spec.hash(canonical), r, s) | supported | . | . | . | n/a | g | g | g | g |
| direct | ECDSA-P256 | public key from JWK point | internal/bomscore/signature_key.go:251 | pub, err := ecdsa.ParseUncompressedPublicKey(curve, point) | supported | . | . | . | n/a | g | g | g | g |
| direct | ECDSA-P384 | verify JSF signature | internal/bomscore/signature.go:497 | return ecdsa.Verify(k, spec.hash(canonical), r, s) | supported | . | . | . | n/a | g | g | g | g |
| direct | ECDSA-P384 | public key from JWK point | internal/bomscore/signature_key.go:251 | pub, err := ecdsa.ParseUncompressedPublicKey(curve, point) | supported | . | . | . | n/a | g | g | g | g |
| direct | ECDSA-P521 | verify JSF signature | internal/bomscore/signature.go:497 | return ecdsa.Verify(k, spec.hash(canonical), r, s) | supported | . | . | . | n/a | g | g | g | g |
| direct | ECDSA-P521 | public key from JWK point | internal/bomscore/signature_key.go:251 | pub, err := ecdsa.ParseUncompressedPublicKey(curve, point) | supported | . | . | . | n/a | g | g | g | g |
| direct | Ed25519 | verify JSF signature | internal/bomscore/signature.go:492 | return len(k) == ed25519.PublicKeySize && ed25519.Verify(k, canonical, value) | used | . | . | . | n/a | Y | g | Y | Y |
| direct | HMAC-SHA256 | token cache entry key | cmd/tokenCache.go:127 | m := hmac.New(sha256.New, []byte(c.secret)) | used | Y | Y | Y | n/a | Y | g | X | . |
| direct | SHA-256 | state file key | cmd/agentCurrentSession.go:153 | sum := sha256.Sum256([]byte(filepath.Clean(repo))) | used | Y | Y | Y | n/a | Y | g | Y | . |
| direct | SHA-256 | document hash | cmd/agentDoc.go:91 | sum := sha256.Sum256(b) | used | Y | Y | Y | n/a | Y | g | Y | . |
| direct | SHA-256 | content hash | cmd/agentTaskPush.go:269 | sum := sha256.Sum256([]byte(filepath.Clean(top))) | used | Y | Y | Y | n/a | Y | g | Y | . |
| direct | SHA-256 | digest | cmd/checkimages.go:210 | inputSha256 := sha256.Sum256(input) | used | Y | Y | Y | n/a | Y | g | Y | . |
| direct | SHA-256 | event fingerprint (non-security) | cmd/instevent.go:130 | sum := sha256.Sum256([]byte(deploymentName + "/" + phase + "/" + failureClass + "/" + n... | used | Y | Y | Y | n/a | Y | g | Y | . |
| direct | SHA-256 | input document digest | internal/bomscore/report.go:133 | sum := sha256.Sum256(input) | used | Y | Y | Y | n/a | Y | g | Y | . |
| direct | SHA-256 | message digest for ECDSA verification | internal/bomscore/signature.go:466 | algorithmES256: {curve: curveP256, valueSize: 64, hash: func(b []byte) []byte { h := sh... | supported | Y | Y | Y | n/a | Y | g | Y | X |
| direct | SHA-256 | element content hash | internal/elements/elements.go:363 | sum := sha256.Sum256([]byte(strings.Join(lines[start:end], "\n"))) | used | Y | Y | Y | n/a | Y | g | Y | . |
| direct | SHA-256 | element content hash | internal/elements/elements.go:541 | sum := sha256.Sum256([]byte(strings.Join(content, "\n"))) | used | Y | Y | Y | n/a | Y | g | Y | . |
| direct | SHA-256 | element content hash | internal/elements/elements.go:596 | sum := sha256.Sum256(out) | used | Y | Y | Y | n/a | Y | g | Y | . |
| direct | SHA-384 | message digest for ECDSA verification | internal/bomscore/signature.go:467 | algorithmES384: {curve: curveP384, valueSize: 96, hash: func(b []byte) []byte { h := sh... | supported | . | . | . | n/a | X | g | g | X |
| direct | SHA-512 | message digest for ECDSA verification | internal/bomscore/signature.go:468 | algorithmES512: {curve: curveP521, valueSize: 132, hash: func(b []byte) []byte { h := s... | supported | Y | Y | Y | n/a | Y | g | g | X |
| direct | X509-SPKI | parse PEM public key | internal/bomscore/signature_key.go:164 | pub, err := x509.ParsePKIXPublicKey(block.Bytes) | used | g | g | g | n/a | . | g | . | . |
| library | BLAKE2b-256 | verify artifact checksums (tea-client-go) | cmd/teaMachineDownload.go:363 | res, err := api.DownloadArtifact(m.ctx, ref, r.format, cw, tea.DownloadOptions{MaxBytes... | supported | . | . | . | n/a | . | . | . | . |
| library | BLAKE2b-384 | verify artifact checksums (tea-client-go) | cmd/teaMachineDownload.go:363 | res, err := api.DownloadArtifact(m.ctx, ref, r.format, cw, tea.DownloadOptions{MaxBytes... | supported | . | . | . | n/a | . | . | . | . |
| library | BLAKE2b-512 | verify artifact checksums (tea-client-go) | cmd/teaMachineDownload.go:363 | res, err := api.DownloadArtifact(m.ctx, ref, r.format, cw, tea.DownloadOptions{MaxBytes... | supported | . | . | . | n/a | . | . | . | . |
| library | SHA-1 | verify artifact checksums (tea-client-go) | cmd/teaMachineDownload.go:363 | res, err := api.DownloadArtifact(m.ctx, ref, r.format, cw, tea.DownloadOptions{MaxBytes... | supported | . | . | . | n/a | . | . | . | . |
| library | SHA-256 | verify artifact checksums (tea-client-go) | cmd/teaMachineDownload.go:363 | res, err := api.DownloadArtifact(m.ctx, ref, r.format, cw, tea.DownloadOptions{MaxBytes... | used | . | . | . | n/a | . | . | . | . |
| library | SHA-384 | verify artifact checksums (tea-client-go) | cmd/teaMachineDownload.go:363 | res, err := api.DownloadArtifact(m.ctx, ref, r.format, cw, tea.DownloadOptions{MaxBytes... | supported | . | . | . | n/a | . | . | . | . |
| library | SHA-512 | verify artifact checksums (tea-client-go) | cmd/teaMachineDownload.go:363 | res, err := api.DownloadArtifact(m.ctx, ref, r.format, cw, tea.DownloadOptions{MaxBytes... | supported | . | . | . | n/a | . | . | . | . |
| library | SHA3-256 | verify artifact checksums (tea-client-go) | cmd/teaMachineDownload.go:363 | res, err := api.DownloadArtifact(m.ctx, ref, r.format, cw, tea.DownloadOptions{MaxBytes... | supported | . | . | . | n/a | . | . | . | . |
| library | SHA3-384 | verify artifact checksums (tea-client-go) | cmd/teaMachineDownload.go:363 | res, err := api.DownloadArtifact(m.ctx, ref, r.format, cw, tea.DownloadOptions{MaxBytes... | supported | . | . | . | n/a | . | . | . | . |
| library | SHA3-512 | verify artifact checksums (tea-client-go) | cmd/teaMachineDownload.go:363 | res, err := api.DownloadArtifact(m.ctx, ref, r.format, cw, tea.DownloadOptions{MaxBytes... | supported | . | . | . | n/a | . | . | . | . |
| library | TLS | fetch agent orientation over HTTPS (net/http) | cmd/agentOrientation.go:72 | hc := &http.Client{Timeout: 30 * time.Second} | used | . | . | . | n/a | . | . | . | . |
| library | TLS | HTTPS client defaults (tea-client-go) | cmd/tea.go:344 | return tea.New(opts...) | used | . | . | . | n/a | . | . | . | . |
| protocol | ECDH-P256 | TLS client of tea machine mode, Go defaults | cmd/teaMachineGuard.go:384 | tlsConfig := &tls.Config{} | supported | . | . | . | n/a | . | . | . | . |
| protocol | ECDH-P384 | TLS client of tea machine mode, Go defaults | cmd/teaMachineGuard.go:384 | tlsConfig := &tls.Config{} | used | . | . | . | n/a | . | . | . | . |
| protocol | ECDH-P521 | TLS client of tea machine mode, Go defaults | cmd/teaMachineGuard.go:384 | tlsConfig := &tls.Config{} | supported | . | . | . | n/a | . | . | . | . |
| protocol | SecP256r1MLKEM768 | TLS client of tea machine mode, Go defaults | cmd/teaMachineGuard.go:384 | tlsConfig := &tls.Config{} | supported | . | . | . | n/a | . | . | . | . |
| protocol | SecP384r1MLKEM1024 | TLS client of tea machine mode, Go defaults | cmd/teaMachineGuard.go:384 | tlsConfig := &tls.Config{} | supported | . | . | . | n/a | . | . | . | . |
| protocol | TLS | TLS client of tea machine mode, Go defaults | cmd/teaMachineGuard.go:384 | tlsConfig := &tls.Config{} | used | Y | Y | Y | n/a | . | . | . | . |
| protocol | X25519 | TLS client of tea machine mode, Go defaults | cmd/teaMachineGuard.go:384 | tlsConfig := &tls.Config{} | supported | . | . | . | n/a | . | . | . | . |
| protocol | X25519MLKEM768 | TLS client of tea machine mode, Go defaults | cmd/teaMachineGuard.go:384 | tlsConfig := &tls.Config{} | used | . | . | . | n/a | . | . | . | . |
| subprocess | PGP | read PGP key (gpg) | cmd/agentEnrollkey.go:120 | cmd := exec.Command("gpg", "--batch", "--with-colons", "--show-keys", pubkeyFile) | used | . | . | . | n/a | . | . | . | . |
| subprocess | PGP | signed git commit | cmd/agentGit.go:374 | if out, err := helperGit(message, commit...); err != nil { | used | . | . | . | n/a | . | . | . | . |
| subprocess | SHA-1 | gpg v4 key fingerprint | cmd/agentEnrollkey.go:120 | cmd := exec.Command("gpg", "--batch", "--with-colons", "--show-keys", pubkeyFile) | used | . | . | . | n/a | . | . | . | . |
| subprocess | SHA-256 | SSH key fingerprint (ssh-keygen) | cmd/agentEnrollkey.go:108 | out, err := exec.Command("ssh-keygen", "-lf", pubkeyFile).Output() | used | . | . | . | n/a | . | . | . | . |
| subprocess | SSH-SIG | signed git commit | cmd/agentGit.go:374 | if out, err := helperGit(message, commit...); err != nil { | used | . | . | . | n/a | . | . | . | . |
| subprocess | TLS | kubectl apply to cluster API | cmd/plainsecret.go:28 | cmd := exec.Command(ShellToUse, "-c", command) | used | . | . | . | n/a | . | . | . | . |
| subprocess | UNKNOWN-git-transport | git remote access, HTTPS or SSH by remote URL | cmd/agentDocRepo.go:77 | cmd := exec.Command('git', args...) | used | . | . | . | n/a | . | . | . | . |
| subprocess | UNKNOWN-git-transport | git remote access, HTTPS or SSH by remote URL | cmd/agentTaskPush.go:46 | c := exec.Command('git', args...) | used | . | . | . | n/a | . | . | . | . |
| subprocess | UNKNOWN-git-transport | git remote access, HTTPS or SSH by remote URL | cmd/agentTaskVerify.go:591 | c := exec.Command('git', args...) | used | . | . | . | n/a | . | . | . | . |
| config | SSH-SIG | commit signing format passed to git | cmd/agentGit.go:200 | run.signing = append(run.signing, "-c", "gpg.format="+id.SigningFormat) | used | . | . | . | n/a | . | . | . | . |
| config | X509-CERT | CA bundle of the scratch image | Dockerfile:90 | COPY --from=build-stage /etc/ssl/certs/ca-certificates.crt /etc/ssl/certs/ca-certificat... | used | . | . | . | n/a | . | . | . | . |

## Algorithm level: found at least once (Y right, g generic, . never)

| codebase | algorithm | uses | cdx12 | cdx11 | dep | cbk | oqs | csc | pqa | qrp |
|---|---|---|---|---|---|---|---|---|---|---|
| backend | AES-256-GCM | 2 (library 2) | . | . | . | . | . | . | . | . |
| backend | Argon2id | 6 (library 6) | . | . | . | . | . | . | . | . |
| backend | CONSTANT-TIME-COMPARE | 1 (library 1) | . | . | . | . | . | . | . | . |
| backend | CSPRNG | 10 (direct 3 library 6 config 1) | . | . | . | Y | . | . | . | Y |
| backend | DES | 2 (protocol 2) | . | . | . | . | . | . | . | . |
| backend | Ed25519 | 7 (direct 6 library 1) | Y | Y | Y | . | Y | g | Y | Y |
| backend | HKDF-SHA256 | 1 (direct 1) | Y | . | Y | . | g | g | . | . |
| backend | HMAC-MD5 | 2 (protocol 2) | . | . | . | . | . | . | . | . |
| backend | HMAC-SHA256 | 1 (direct 1) | Y | Y | Y | Y | Y | g | . | . |
| backend | JWT-ES256 | 1 (library 1) | . | . | . | . | . | . | . | . |
| backend | JWT-ES384 | 1 (library 1) | . | . | . | . | . | . | . | . |
| backend | JWT-ES512 | 1 (library 1) | . | . | . | . | . | . | . | . |
| backend | JWT-HS256 | 4 (library 4) | Y | Y | . | . | Y | . | . | . |
| backend | JWT-PS256 | 1 (library 1) | . | . | . | . | . | . | . | . |
| backend | JWT-PS384 | 1 (library 1) | . | . | . | . | . | . | . | . |
| backend | JWT-PS512 | 1 (library 1) | . | . | . | . | . | . | . | . |
| backend | JWT-RS256 | 2 (library 2) | . | . | . | . | . | . | . | . |
| backend | JWT-RS384 | 1 (library 1) | . | . | . | . | . | . | . | . |
| backend | JWT-RS512 | 1 (library 1) | . | . | . | . | . | . | . | . |
| backend | MD4 | 2 (protocol 2) | . | . | . | . | . | . | . | . |
| backend | MD5 | 10 (direct 6 library 4) | . | . | . | . | . | . | . | . |
| backend | PBKDF2-HMAC-SHA1 | 2 (library 2) | . | . | . | . | . | . | . | . |
| backend | PGP | 1 (library 1) | . | . | . | . | . | . | . | . |
| backend | SCRAM-SHA-256 | 1 (library 1) | . | . | . | . | . | . | . | . |
| backend | SHA-1 | 2 (direct 1 library 1) | . | . | . | . | . | . | . | . |
| backend | SHA-256 | 23 (direct 22 library 1) | Y | Y | Y | Y | Y | g | Y | . |
| backend | SHA-384 | 1 (direct 1) | . | . | . | . | . | . | . | . |
| backend | SHA-512 | 1 (direct 1) | . | . | . | . | . | . | . | . |
| backend | TLS | 9 (library 4 protocol 5) | . | . | . | . | . | . | . | . |
| backend | X509-CERT | 1 (config 1) | . | . | . | . | . | . | . | . |
| backend | X509-SPKI | 2 (direct 1 library 1) | . | . | . | . | . | . | . | . |
| rebom-backend | AES-256-GCM | 2 (direct 2) | Y | Y | Y | n/a | . | . | . | . |
| rebom-backend | CONSTANT-TIME-COMPARE | 1 (direct 1) | . | . | . | n/a | . | . | . | . |
| rebom-backend | CSPRNG | 6 (direct 5 library 1) | . | . | . | n/a | . | . | . | Y |
| rebom-backend | MD5 | 1 (library 1) | . | . | . | n/a | . | . | . | . |
| rebom-backend | PBKDF2-HMAC-SHA256 | 1 (direct 1) | g | g | g | n/a | . | . | . | . |
| rebom-backend | PGP | 2 (subprocess 2) | . | . | . | n/a | . | . | . | . |
| rebom-backend | SCRAM-SHA-256 | 1 (library 1) | . | . | . | n/a | . | . | . | . |
| rebom-backend | SHA-1 | 1 (subprocess 1) | . | . | . | n/a | . | . | . | . |
| rebom-backend | SHA-256 | 11 (direct 9 library 1 subprocess 1) | Y | Y | Y | n/a | Y | g | Y | . |
| rebom-backend | SSH-SIG | 1 (subprocess 1) | . | . | . | n/a | . | . | . | . |
| rebom-backend | TLS | 2 (library 1 protocol 1) | . | . | . | n/a | . | . | . | . |
| rebom-backend | X509-CERT | 1 (config 1) | . | . | . | n/a | . | g | . | . |
| rearm-cli | BLAKE2b-256 | 1 (library 1) | . | . | . | n/a | . | . | . | . |
| rearm-cli | BLAKE2b-384 | 1 (library 1) | . | . | . | n/a | . | . | . | . |
| rearm-cli | BLAKE2b-512 | 1 (library 1) | . | . | . | n/a | . | . | . | . |
| rearm-cli | CSPRNG | 3 (direct 3) | . | . | . | n/a | . | . | . | Y |
| rearm-cli | ECDH-P256 | 1 (protocol 1) | . | . | . | n/a | . | . | . | . |
| rearm-cli | ECDH-P384 | 1 (protocol 1) | . | . | . | n/a | . | . | . | . |
| rearm-cli | ECDH-P521 | 1 (protocol 1) | . | . | . | n/a | . | . | . | . |
| rearm-cli | ECDSA-P256 | 2 (direct 2) | . | . | . | n/a | g | g | g | g |
| rearm-cli | ECDSA-P384 | 2 (direct 2) | . | . | . | n/a | g | g | g | g |
| rearm-cli | ECDSA-P521 | 2 (direct 2) | . | . | . | n/a | g | g | g | g |
| rearm-cli | Ed25519 | 1 (direct 1) | . | . | . | n/a | Y | g | Y | Y |
| rearm-cli | HMAC-SHA256 | 1 (direct 1) | Y | Y | Y | n/a | Y | g | . | . |
| rearm-cli | PGP | 2 (subprocess 2) | . | . | . | n/a | . | . | . | . |
| rearm-cli | SHA-1 | 2 (library 1 subprocess 1) | . | . | . | n/a | . | . | . | . |
| rearm-cli | SHA-256 | 12 (direct 10 library 1 subprocess 1) | Y | Y | Y | n/a | Y | g | Y | . |
| rearm-cli | SHA-384 | 2 (direct 1 library 1) | . | . | . | n/a | . | g | g | . |
| rearm-cli | SHA-512 | 2 (direct 1 library 1) | Y | Y | Y | n/a | Y | g | g | . |
| rearm-cli | SHA3-256 | 1 (library 1) | . | . | . | n/a | . | . | . | . |
| rearm-cli | SHA3-384 | 1 (library 1) | . | . | . | n/a | . | . | . | . |
| rearm-cli | SHA3-512 | 1 (library 1) | . | . | . | n/a | . | . | . | . |
| rearm-cli | SSH-SIG | 2 (subprocess 1 config 1) | . | . | . | n/a | . | . | . | . |
| rearm-cli | SecP256r1MLKEM768 | 1 (protocol 1) | . | . | . | n/a | . | . | . | . |
| rearm-cli | SecP384r1MLKEM1024 | 1 (protocol 1) | . | . | . | n/a | . | . | . | . |
| rearm-cli | TLS | 4 (library 2 protocol 1 subprocess 1) | Y | Y | Y | n/a | . | . | . | . |
| rearm-cli | UNKNOWN-git-transport | 3 (subprocess 3) | . | . | . | n/a | . | . | . | . |
| rearm-cli | X25519 | 1 (protocol 1) | . | . | . | n/a | . | . | . | . |
| rearm-cli | X25519MLKEM768 | 1 (protocol 1) | . | . | . | n/a | . | . | . | . |
| rearm-cli | X509-CERT | 1 (config 1) | . | . | . | n/a | . | . | . | . |
| rearm-cli | X509-SPKI | 1 (direct 1) | g | g | g | n/a | . | g | . | . |
