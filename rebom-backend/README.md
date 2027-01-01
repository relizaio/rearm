# Rebom Backend

## Encryption Service Setup

rebom stores the integration API keys of each organization (today the BEAR key) encrypted with AES-256-GCM, under a key derived from an encryption password and a hex-encoded salt. Key rotation is supported.

### Where the key comes from

rebom resolves its encryption password and salt at start, in this order. A variable that is unset or empty counts as missing.

1. **`ENCRYPTION_PASSWORD` and `ENCRYPTION_SALT`**, when both are set. `ENCRYPTION_KEY_DIR` is then ignored (one info line says so). **Only one of the two set: rebom refuses to start** and names the missing variable. Set both or neither.
2. **`ENCRYPTION_KEY_DIR`**, when neither variable is set: a directory holding two files, `password` and `salt` (surrounding whitespace, such as a trailing newline, is not part of the value). The Helm charts and the docker-compose file set it.
   - Both files there: rebom uses them.
   - Neither file there: rebom generates a password and a salt and writes them there, each created exclusively with mode 0600 (it never overwrites a file, so two starts cannot make two keys), and logs `generated a new encryption password and salt in ENCRYPTION_KEY_DIR`.
   - Only one of the two files there, or a file that cannot be read or is empty: **rebom refuses to start**, naming the file and the error code (it first waits up to about one second when the files look like another rebom process is still writing them). It never falls back to the public default while a key file exists.
   - The directory is missing, or empty and rebom cannot create the files: rebom goes on to step 3 and names the path and the error code in that line. A key file rebom created but could not write (for example on a full disk) is removed first; if it cannot be removed, rebom refuses to start and names it.
3. **Nothing usable**: rebom uses its shipped default password and salt and logs one line at **error** level containing `using default values`. **The default is public**: anyone with a copy of the database can read the integration keys stored in it. Set both variables, or `ENCRYPTION_KEY_DIR`.

The salt must be at least 16 bytes (32 hex characters). No value is ever written to the log or to an error message: only variable names, paths and error codes.

### Old keys and the move off a public key

```bash
ENCRYPTION_OLD_PASSWORD=<previous-password>
ENCRYPTION_OLD_SALT=<previous-hex-salt>
```

rebom reads stored keys with the current key first and then with the old keys: the pair in `ENCRYPTION_OLD_PASSWORD` and `ENCRYPTION_OLD_SALT` (both; only one of them set logs an error line and the old pair is not used), then the known public keys (the shipped default, and the example pair earlier releases of this README showed) when they are not the current key.

At every start rebom moves stored keys that only an old key can read to the current key, one compare-and-set update per row, and logs one line:

```
Encryption service: re-encrypted stored secrets: moved=<n>, current=<n>, unreadable=<n>, changed meanwhile=<n>
```

A row no key can read is left as it is and counted `unreadable`, with a warn line: set the key of that integration again (organization integration settings). While the current key is itself a public key, nothing is moved.

**An installation that copied the example pair of an earlier release of this README runs on a public key.** rebom logs the `using default values` error line for it, too. To move off it, set a new pair of your own (both variables, generated as below, never a copied value), or remove both variables where `ENCRYPTION_KEY_DIR` is set (a chart with rebom encryption generation on, or the compose file of this release) so the generated key takes over: either way the stored keys are moved on the next start. Do not remove the variables where `ENCRYPTION_KEY_DIR` is not set: rebom would then run on the shipped default, which is public as well.

### Generating Secure Credentials with OpenSSL

Generate the values on the installation and never copy one from a document: a literal example value copied into an installation is a public key.

**Set environment variables:**
```bash
export ENCRYPTION_PASSWORD="$(openssl rand -base64 32)"
export ENCRYPTION_SALT="$(openssl rand -hex 32)"
```

### Key Rotation

To rotate encryption keys without breaking existing encrypted data:

1. Generate new credentials using the commands above
2. Set the new credentials as `ENCRYPTION_PASSWORD` and `ENCRYPTION_SALT`
3. Move the old credentials to `ENCRYPTION_OLD_PASSWORD` and `ENCRYPTION_OLD_SALT`
4. On the next start rebom moves the stored keys to the new key (the re-encryption line above); new data is encrypted with the new key

**Example:**
```bash
# New keys
export ENCRYPTION_PASSWORD="<new-password-from-openssl>"
export ENCRYPTION_SALT="<new-salt-from-openssl>"

# Old keys (for backward compatibility)
export ENCRYPTION_OLD_PASSWORD="<previous-password>"
export ENCRYPTION_OLD_SALT="<previous-salt>"
```

---

## Enrichment Configuration

BEAR enrichment is configured via the `setBearIntegration` GraphQL mutation, which stores the BEAR URI and API key in the database.

### Optional Environment Variable

```bash
ENRICHMENT_PENDING_IF_NOT_CONFIGURED=true
```

When set to `true`, incoming BOMs are marked with `PENDING` enrichment status even if no BEAR integration is configured yet. This is useful for new environments where BOMs are arriving before enrichment has been set up — once the BEAR integration is configured, the scheduler will pick up and enrich these BOMs automatically.

Default: `false` (BOMs are marked `SKIPPED` if no BEAR integration is configured).

---

## TEA operations

rebom fetches documents from Transparency Exchange API (TEA) servers for the ReARM backend. The
GraphQL operations `teaStatus`, `teaResolve`, `teaProduct`, `teaComponent`, `teaProducts`,
`teaComponents`, `teaReleases`, `teaRelease`, `teaFetchCollection`, `teaFetchedFileChunk`,
`teaStoreFetchedSbom` and `teaReleaseFetch` run the machine mode of the bundled rearm CLI (`rearm tea machine <verb>`) as a
child process under the ceilings below. Outcomes are data in every result (`outcome`, `error`),
never GraphQL errors; `teaApiVersion` is 1.

### The caller token

Every TEA operation needs the header `X-Rebom-Caller-Token` with the value of
`REBOM_TEA_CALLER_TOKEN` (32 to 256 printable ASCII characters without spaces). Without a valid
token in rebom's environment every TEA operation answers `NOT_CONFIGURED`; a missing or wrong
header is `CALLER_REFUSED`. Generate one with `openssl rand -hex 32` and give the ReARM backend
the same value. To rotate, replace it on both sides; a call in the window is refused and retried
at the next sync. rebom's other operations do not read the header.

### Settings

Read once at start. An invalid value does not fall back to the default: the TEA operations then
answer `NOT_CONFIGURED` with reason `SETTING` and the variable's name. A caller may lower a
per-call limit, never raise it.

| Setting | Default | Range |
| --- | --- | --- |
| `REBOM_TEA_READ_DEADLINE_SECONDS` | 60 | 1 to 600 |
| `REBOM_TEA_DOWNLOAD_DEADLINE_SECONDS` | 600 | 1 to 3600 |
| `REBOM_TEA_CONNECT_TIMEOUT_SECONDS` | 5 | 1 to 60 |
| `REBOM_TEA_MAX_DOCUMENT_BYTES` | 16777216 | 1024 to 268435456 |
| `REBOM_TEA_MAX_OUTPUT_BYTES` | 8388608 | 65536 to 25165824 |
| `REBOM_TEA_MAX_PAGES` | 10 | 1 to 1000 |
| `REBOM_TEA_MAX_ARTIFACT_BYTES` | 52428800 | 1 to 2147483647 |
| `REBOM_TEA_MAX_TOTAL_BYTES` | 268435456 | 1 to 2147483647 |
| `REBOM_TEA_MAX_FILES` | 200 | 1 to 100000 |
| `REBOM_TEA_MAX_DISK_BYTES` | 1073741824 | 1048576 to 68719476736 |
| `REBOM_TEA_HOLD_SECONDS` | 600 | 10 to 3600 |
| `REBOM_TEA_MAX_CHUNK_BYTES` | 8388608 | 65536 to 33554432 |
| `REBOM_TEA_MAX_CONCURRENT_READS` | 4 | 1 to 64 |
| `REBOM_TEA_MAX_CONCURRENT_DOWNLOADS` | 2 | 1 to 16 |
| `REBOM_TEA_MAX_CONCURRENT_RESULTS` | 2 | 1 to 16 |
| `REBOM_TEA_MAX_QUEUED` | 16 | 0 to 1024 (per pool; 0: no waiting) |
| `REBOM_TEA_QUEUE_WAIT_SECONDS` | 20 | 1 to 300 |
| `REBOM_TEA_TMP_ROOT` | `<os tmpdir>/rebom-tea` | an absolute path |

`teaStatus` reports the ceilings (its `deadlineSeconds` is the download deadline).

### Scratch directory, memory and disk

Runs and held fetches live under `<REBOM_TEA_TMP_ROOT>/work`, which must be a directory owned by
rebom's user with no group or other permission bits (rebom makes it so when it creates it, and
refuses one it did not make, with reason `TMP_ROOT`). Leftovers are removed at start; a stop
kills the running processes and removes the directory. `REBOM_TEA_MAX_DISK_BYTES` bounds running
downloads and held files together; a mounted volume with a size limit bounds it from outside.

A store parses up to 50 MB of JSON in rebom's own memory, several copies of it. A pod with a
memory limit below 2 GiB should set `REBOM_TEA_MAX_CONCURRENT_RESULTS` to 1.

### Local testing

`REBOM_TEA_LOCAL_TESTING=ON` (the exact string; anything else is `OFF`) lets the CLI connect to
loopback and to this host's own addresses and accepts plain `http` roots (and
`localPlainHttpPort` on `teaResolve`). It is for a developer machine only, never in production,
and never together with a token on a network others share. `teaStatus` reports it and rebom logs
a warning at start.

### The lists

`teaProducts` and `teaComponents` answer one page of the products or the components of an API
root, sorted by name, with an optional exact lookup by identifier (`idType` and `idValue`). One
call runs the CLI once and makes one list request; rebom never follows `nextPageToken` itself and
stores nothing. The caller passes `nextPageToken` back as `pageToken`, with the same root, filter
and sort order. Without `pageSize` rebom asks for 100 rows.

- A page keeps at most 1000 rows. A longer answer is cut: `cut` is `MAX_ROWS` (or `OTHER` for a
  cut this rebom does not know) and `rowsReceived` says how many rows the server sent.
- The server's answer to a list call is bounded at 4 MiB (lower when `REBOM_TEA_MAX_DOCUMENT_BYTES`
  or the caller's `maxDocumentBytes` is lower). A source whose whole list is larger answers `LIMIT`
  on the unfiltered list and is still reached by the identifier lookup.
- `next` is `NONE` on the last page, `TOKEN` when `nextPageToken` holds the next page's token, and
  `TOKEN_UNUSABLE` when the server sent a token rebom would not accept back (over 4096 bytes or not
  printable ASCII); no token is returned then.
- `FAILED` with `httpStatus` 400 on a call that carried a token means the token is no longer valid:
  start again from the first page. Without a token it means the server refuses the filter.
- Names and identifiers are the server's text, unchanged; render them as text.

### The caller's timeout

A call is synchronous. The caller's HTTP timeout for a TEA call must be at least the effective
deadline plus 60 seconds (queue wait, kill margin, slack). A rebom without these operations
answers HTTP 400 with `GRAPHQL_VALIDATION_FAILED`.

### The CLI

The image pins the CLI release in the Dockerfile and checks at build time that it has the machine
mode. A rebom started with another `rearm` on its `PATH` checks the same on the first TEA call and
answers `NOT_AVAILABLE` (`CLI_MISSING`, `CLI_TOO_OLD`, `CLI_FORMAT`) when it lacks it. A `rearm`
without the list verbs answers `teaProducts` and `teaComponents` with `INVALID_REQUEST` and the
CLI's reason `USAGE`; the other operations work as before. The image build also checks the list
verbs: `rearm tea machine products` and `rearm tea machine components` without a flag must exit 2
with reason `USAGE` and `--api-root is required`, or the build fails. rebom itself does not probe
for them at run time.

---

## Database Migrations

Flyway command:

```bash
docker run --rm -v ./migrations:/flyway/sql flyway/flyway -url=jdbc:postgresql://host.docker.internal:5438/postgres -user=postgres -password=password -defaultSchema=rebom -schemas='rebom' migrate
```

---

## Testing

Test SARIF parser:

```bash
npx ts-node test/test-sarif.ts
```

Run all tests:

```bash
npm test
```

Run specific test suite:

```bash
npm test encryptionService
```
