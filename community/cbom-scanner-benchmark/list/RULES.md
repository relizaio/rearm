# Counting and matching rules

## What counts
One use = one algorithm at one place in the code. A place is the line where our code or settings cause a cryptographic operation, or decide how it
is done. Only product code is listed: what runs while the product runs, or ships with it and is used then (trust stores, settings).
Tests, CI, image build steps, and key and credential values are out of scope.

- direct: our code calls a crypto API (JCA, BouncyCastle, Node crypto, Go crypto packages, SQL sha256()).
- library: a library does the crypto for us (password hashing, JWT, TLS clients, database login).
- protocol: a line that sets up, requires or restricts TLS or a mail login method.
- subprocess: we start another program that does crypto (gpg, ssh-keygen, git, kubectl).
- config: a setting that picks an algorithm, trust store or random source.

1. A constant, enum, import, type, comment or log text is not a use. The use is the call.
2. A helper function counts once, at the crypto call inside it, not at each caller.
3. If the algorithm is chosen at run time, every algorithm the code or the pinned library accepts gets a row.
4. TLS counts once per place, with its versions as a detail. A client library that uses only its TLS defaults counts once, at its first use.
   Key exchange groups are listed only where our code builds the TLS config object.
5. Random ids do not count. Random security tokens and direct calls to a random-number API do. A name-based UUID that hashes (MD5) does.
6. Uses of a hash that are not about security (ids, checksums, cache keys) count, and the purpose says so.
7. Work done by another service is not counted here. A program we start ourselves is.
8. A shipped trust store is one row per image.
9. A check that a URL is https is not a use. Code that opens or configures the connection is.
10. Random IVs and salts made inside a library belong to the operation. They are a note, not a row.
11. Code that nothing calls is not a use. Code that only the Pro edition calls stays, and its note says so.

## status and note columns
used = runs in a normal set-up when its feature is used, also when the customer has to switch the feature on.
supported = runs only if another party (server, token issuer, signer, publisher), a non-default connection setting or an unusual
request picks it. Both count in the totals. The status was set by AI from the code.

## When a report finds a use
- Same file, within 3 lines of the listed line (some uses also accept a second line, column alt_lines), and a compatible name
  (column accept lists extra names, for example TLS1.3 for TLS).
- "Exact" names the algorithm (SHA-256). "Family" names only its family (SHA-2).
- A report that names no algorithm, or only the hash inside a listed algorithm (SHA-256 at PBKDF2-HMAC-SHA256), does not find the use.
- A report is right when it matches a listed use. A report that is not right can still be a true mention, such as a constant or an import.
- A report about a certificate counts as right if it hits a listed certificate use. It is counted as naming no algorithm.
- Not scored: reports in build files (pom.xml, package.json, go.mod and similar) and in Dockerfile lines away from a listed use (65 reports).
- One report = one distinct file, line and algorithm.

## Properties in the CBOM files
- `cbom-benchmark:curated` = `true`: the CBOM was written by hand, not by a scanner.
- `cbom-benchmark:usage`: how the algorithm is used, the kind column of the list in capitals (for example DIRECT, LIBRARY).
These names are local to this folder.
