CBOM test fixtures
==================

Test data for the CBOM (cryptography bill of materials) work. The same files, with the same bytes,
are kept in four places:

  REBOM    relizaio/rearm       rebom-backend/test/fixtures/cbom/   (all files, plus derive/)
  BACKEND  the backend test resources, under cbom/                 (all files except derive/)
  CLI      relizaio/rearm-cli   internal/cbomfixtures/testdata/     (scanner/, curated/, handwritten/)
  ACTIONS  relizaio/rearm-actions sbom-sign-scan/testdata/cbom/     (the four cdxgen files, curated/,
                                                                     secret/)

manifest.json lists every file with its sha256, the places it is kept (the tokens above), how it was
made and its expected counts. Each place has a test that checks its own files against the manifest.

These files are test data taken from tool runs and from a draft inventory at two source commits
(rearm ecf3997, rearm-cli 75d7170). They are inputs for tests, not a statement about any product.


What each file is
-----------------

scanner/backend.cbomkit3-beta3.cdx.json
    CBOMkit run on the rearm backend source, re-serialised, otherwise as written by the tool.
scanner/backend.cdxgen13120.crypto.cdx.json
scanner/rebom-backend.cdxgen13120.crypto.cdx.json
scanner/rearm-cli.cdxgen13120.crypto.unfiltered.cdx.json
scanner/rearm-cli.cdxgen13120.crypto.cdx.json
    cdxgen 13.12.0 runs (java, js, go), cut down to the cryptographic assets, a six-key root
    component and the dependencies between them. The Go file exists before and after the filter
    that drops Go identifiers reported as key material (a related-crypto-material with no
    algorithmRef, no value and a bare identifier as name).
scanner/image.trivy0770.cdx.json
    Trivy 0.77.0 image scan, CycloneDX 1.7; only the root component's name lost its directory.
curated/<target>.curated.cdx.json
    One cryptographic asset per (name, usage), built from a draft inventory of algorithm, file and
    line; one protocol asset per TLS version. Usage is one of DIRECT, LIBRARY, SUBPROCESS, CONFIG,
    PROTOCOL (property reliza:cbom:usage).
handwritten/nested-crypto.cdx.json
    Invented sample with cryptographic assets nested up to depth 3, every kind of reference inside
    cryptoProperties, and invented tool-verdict properties on invented assets.
secret/
    Secret-material cases for the upload checks. manifest.json lists, per file, whether the file
    must be refused or accepted and the JSON pointers (RFC 6901) of every string that holds secret
    material, with the rule it meets (TYPE_VALUE, PEM_PRIVATE_KEY, JWK_PRIVATE).
<fixture>.expected.tsv
    file, line and name of every cryptographic asset occurrence of the fixture next to it, at any
    depth. Characters outside U+0020..U+007E and the backslash are written as \uXXXX (lower-case
    hex, per UTF-16 code unit). Sorted by file, then line (empty first), then name.

Users: the rebom parser and preview (T1), the upload checks (T2b, T4), stripping (T7), the
sbom-sign-scan crypto step (T8b; it compares with the three cdxgen13120.crypto lists, Go after the
filter), merge (T9), the CLI (T13) and the curated CBOM (T14).


Removed from the scanner files
------------------------------

The tools' verdict properties are removed from every component of the cdxgen files: every
property whose name starts with cdx:crypto:pqc:, cdx:crypto:cnsa: or cdx:crypto:agility:, or ends
with :strength. manifest.json says how many went from each file (droppedProperties). No fixture
outside handwritten/ carries such a property.


Rules every fixture meets
-------------------------

R1  Outside secret/: no string contains a private key header, and no related-crypto-material has
    a value.
R2  No local path prefix of a build host and no internal repository name.
R3  Plain ASCII, UTF-8 without BOM, LF line ends, final newline.
R4  In the cdxgen, curated and nested files every reference resolves.
R5  Curated files hold only the fields named above.
R6  Outside handwritten/: no verdict property (see above).


Key material
------------

All key material under secret/ was generated for these fixtures and is used nowhere else. Passwords,
credentials and tokens start with TESTONLY-. Generated with:

  openssl genpkey -algorithm ed25519 -out ed25519.pem
  openssl pkey -in ed25519.pem -pubout -out ed25519.pub.pem
  openssl pkey -in ed25519.pem -outform DER -out ed25519.der
  openssl ecparam -name prime256v1 -genkey -noout -out p256.sec1.pem
  ssh-keygen -t ed25519 -N '' -f ssh_ed25519
  openssl req -x509 -key ed25519.pem -subj '/CN=secret-sample test certificate' -days 3650
  openssl rand -hex 32


How to regenerate
-----------------

Extract analysis/cbom-2026-12/attachments/t0-inputs.tar.xz of relizaio/rearm-coding-handoff-docs
(sha256 in manifest.json) into an empty directory, then in relizaio/rearm:

  node rebom-backend/test/fixtures/cbom/derive/build-fixtures.mjs \
    --inputs <extracted directory> --out rebom-backend/test/fixtures/cbom

The script writes scanner/, curated/, the .expected.tsv files and manifest.json (keeping its
secretCases list); handwritten/ and secret/ are written by hand. Copy the changed files to the other
three places.
