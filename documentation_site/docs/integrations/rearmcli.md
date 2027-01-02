## Rearm CLI

Open source Rearm CLI project can be found at <https://github.com/relizaio/rearm-cli>. Documentation can be found in the same repository.

This project provides variety of common integration scenarios with Reliza's ReARM and can be used in any home-made or 3rd party tool.

For how the CLI authenticates (signing in with an API key id and secret, signing in from your
browser with no secret to store, authenticating a GitHub Actions job with its own identity token
with `--auth github-oidc`, and `rearm whoami` / `rearm logout`) see
[Programmatic Access](../configure/programmatic-access).

The CLI also carries the **`rearm agent`** subcommand family, which an AI coding agent runs against
a ReARM instance after the operator hands it the FREEFORM `AGENT` key, and **`rearm boards`**, the
board actions a person takes from a terminal. See
[AI agent and task board commands](#ai-agent-and-task-board-commands) below, and
[Bootstrap an AI Agent](../workflows/agentic) for the operator-facing setup and the agent-side
contract URL.

- **`rearm bomutils score`** scores an SBOM file locally against the CISA 2026, NTIA 2021 and
  FDA minimum elements and writes the same report the ReARM UI shows; see
  [Scoring an SBOM for CISA 2026 and FDA Readiness](../workflows/sbom-scoring#from-the-command-line).
- **`rearm tea discovery`** and **`rearm tea full_tea_flow`** read a Transparency Exchange API
  1.0.0 server, a ReARM organization's TEA API included; see
  [Reading with the ReARM CLI](../tea/#reading-with-the-rearm-cli).
- **`rearm bomutils enrich`**, **`enrichsupplier`** and **`enrichlicense`** fill in missing
  suppliers, licenses and copyright strings from a [BEAR](./bear) instance; see
  [BEAR enrichment](#bear-enrichment).
- **`rearm tea machine`** is the TEA client for services, and **`rearm oolong`** writes the content
  directory of an Oolong TEA server; see [TEA machine mode and Oolong](#tea-machine-mode-and-oolong).
- **`rearm syncgithubproperties`** copies the custom properties of every repository of a GitHub
  organization into ReARM, for [Property Patterns](../workflows/bundling#property-patterns); see
  [Synchronize GitHub custom properties](#syncgithubproperties).
- `rearm setproperties` replaces one repository's CI property set in ReARM from that repository's own pipeline; see [Set repository properties from CI](#setproperties).

### BEAR enrichment

`rearm bomutils enrich` enriches the supplier (if missing), the license (if missing or a
`LicenseRef-scancode` one) and the copyright (if missing) of every component of a CycloneDX BOM, using
[BEAR](./bear). `enrichsupplier` and `enrichlicense` do one of these only. The BOM is read from
`-f` (`--infile`) and written to `-o` (`--outfile`).

::: warning Breaking change in ReARM CLI 26.11.13
The BEAR URI is required: there is no default instance any more. Earlier releases sent requests to
the public demo instance (`https://beardemo.rearmhq.com`) when no URI was given. A run without a URI
is refused before the BOM is read, with exit code 2 and the line
`Error: no BEAR URI given: pass --bearUri or set REARM_BEARURI (there is no default)`. If you relied
on the default, pass `--bearUri https://beardemo.rearmhq.com`.
:::

| Flag | Environment variable | Meaning |
|---|---|---|
| `--bearUri` | `REARM_BEARURI` | The BEAR instance, an absolute http or https URI with a host. Required. |
| `--bearApiKey` | `REARM_BEARAPIKEY` | The BEAR API key, sent as the `X-API-Key` header when set. The variable keeps the key off the command line. |
| `--skipPattern` | | `enrich` only. Skip components whose purl contains this pattern; repeatable. Skipped components are not sent to BEAR. |
| `--resilientDns` | | On by default: treat the BEAR host as a fully qualified name and retry transient resolver errors. Set `--resilientDns=false` when BEAR is in the cluster and resolves only through search domains. |

The flag wins when both a flag and its variable are given. The key is sent with the requests to the URI of the run
(and to any redirect it answers with); the first output line, `Using BEAR at <uri>`, names it.

```bash
export REARM_BEARURI=https://bear.example.com
export REARM_BEARAPIKEY=...
rearm bomutils enrich -f sbom.cdx.json -o sbom.enriched.cdx.json
```

### TEA machine mode and Oolong

`rearm tea machine <verb>` reads a TEA 1.0.0 server for a program rather than a person: every
setting is on the command line, it never prompts, stdout carries at most one JSON document, and
every read is bounded. ReARM Pro's rebom uses it to fetch from supplier TEA servers (see
[Supplier TEA Servers](./supplierTea)).

| Verb | What it returns |
|---|---|
| `resolve --tei` | The product release(s) a TEI names, and on which servers |
| `product`, `component` | One product or component by uuid |
| `products`, `components` | One page of a server's products or components |
| `releases` | The releases of a product or a component, paged |
| `release` | One release with its latest collection and lifecycle |
| `download` | The artifacts of one collection version, checksum-verified, into a new directory |

Every verb except `resolve` takes `--api-root`. The machine mode ignores proxy variables and refuses
some target addresses, such as cloud metadata and link-local addresses, see
[The address refusal of the ReARM CLI](../installation/rebom-egress#the-address-refusal-of-the-rearm-cli).
Flags, limits, the JSON contract and the exit codes are in the CLI's own
[TEA commands documentation](https://github.com/relizaio/rearm-cli/blob/main/docs/tea.md#116-machine-mode).

`rearm oolong` manages the content directory of an Oolong TEA server: `add_product`, `add_component`, `add_component_release`, `add_product_release`,
`add_artifact`, `add_artifact_to_releases` and `add_distribution_to_component_release`. Each writes
YAML files under `--contentdir` in the TEA 1.0.0 content layout. See the CLI's
[Oolong documentation](https://github.com/relizaio/rearm-cli/blob/main/docs/oolong.md).

### Upload limit (HTTP 413)

ReARM refuses an upload larger than its upload limit with HTTP 413. The CLI then prints, for example:

```
Error: the request of 72.4 MB exceeds the upload limit of this server (HTTP 413). The default limit is 50 MB, but it may be different on this server; it is set by the server's administrator (Helm value max_upload_size_in_MB).
```

The message adds who answered: the ReARM web server (nginx) or the ReARM backend, both governed by
that Helm value, or something in front of ReARM (an ingress, a gateway) with a limit of its own,
whose answer is quoted. For `addreleases` it adds "For a batch, send fewer releases per call."

The Helm value `max_upload_size_in_MB` (default `50`) sets both the backend limit (`MAX_UPLOAD_SIZE`)
and the UI nginx body limit (`MAX_BODY_SIZE`). When you raise it, also check
`programmatic_api_timeout_in_seconds` (default `600`), how long the UI nginx waits for the backend on
a CLI call. Raising the upload limit alone can turn the 413 of a large batch into a 504: the batch is
accepted, takes longer than the proxy waits, and the backend still completes it. Any proxy or load
balancer in front of the UI must wait at least as long.

The UI nginx accepts bodies up to that limit only on the two upload paths: `/api/programmatic/graphql`,
which the CLI and API keys use, and `/graphql`, which the web UI uses. Every other path accepts 1 MB.

Two more Helm values govern large uploads, that is requests of 1,000,000 bytes or more, or sent without
a declared length. Smaller requests are not affected by either.

- `max_concurrent_uploads_per_client` (default `50`): how many large uploads the UI nginx accepts at
  once from one client address, on the two upload paths together. One more is refused with **HTTP 429**
  (an HTML error page) until one of them ends; send fewer uploads in parallel, or retry after the
  running ones complete. Behind an ingress or a load balancer the UI sees the same address for every
  client, so the number then applies to all clients together; raise it if many clients upload at the
  same time. A whole number from 1 to 65535. In Docker Compose it is `MAX_CONCURRENT_UPLOADS_PER_CLIENT`
  of the `rearm-ui` service.
- `upload_key_check` (default `true`): before the UI nginx reads a large upload on
  `/api/programmatic/graphql`, ReARM checks the credential, so an upload without a valid API key or
  token is refused with the usual HTTP 401 before its body is stored. A rate-limited check is answered
  HTTP 429 with a `Retry-After` header, as any rate-limited call. The check needs a ReARM backend that
  supports it. With an older backend, large CLI uploads are refused with **HTTP 503** and the error
  `upload_check_unavailable`. Either upgrade the backend to the release that matches the UI, or set
  `upload_key_check: false` until you do (in Docker Compose, `UPLOAD_KEY_CHECK=false` on the `rearm-ui`
  service). With `false`, uploads work as before the check existed. `true` or `false`.

### Compressed uploads

::: warning Needs ReARM CLI 26.12.1 or newer
Older CLI releases send every file as it is. A CLI that compresses also needs a ReARM server that
supports compressed uploads; against any other server it sends the files as it always did, and the
upload works as before.
:::

Large text files are often mostly repetition: an SBOM or a VEX document packs to a fraction of its size.
The CLI therefore sends such a file compressed (gzip), which makes the upload faster and smaller on the
wire. Nothing changes in how you run it. Every command that uploads artifact files does this on its own:
`addrelease`, `addreleases`, `addartifact`, `addodeliverable`, `getversion` with artifacts,
`rearm agent session add-artifact` and the reports of `rearm agent session open` and `close`.

A file is sent compressed when all of these hold:

- its last extension, in any case, is one of `json`, `xml`, `txt`, `md`, `yaml`, `yml`, `csv`, `tsv`,
  `sarif`, `spdx`, `rdf`, `html`, `htm`, `log`, `jsonl`, `ndjson` or `svg` (so `bom.cdx.json` counts);
- it is at least 102400 bytes (100 KB);
- compressing makes it smaller.

Every other file is sent as it is: a smaller file, an image, an archive, an already compressed file such
as `sbom.json.gz` and a file without an extension. The CLI asks the server once per run, from its public
schema and without sending any credential, whether it supports compressed uploads. If the server does not,
or the answer does not come, every file is sent as it is.

The server unpacks each file before anything reads it. What ReARM stores is the original file, with its
original name, and its digests are those of the original, exactly as if it had been sent as it is.

To switch compression off, for example when a proxy between the CLI and ReARM mishandles the upload, use
any one of:

- the flag `--upload-compression off`;
- the environment variable `REARM_UPLOAD_COMPRESSION=off`;
- the key `upload-compression: off` in a YAML file passed with `--config`.

The default is `auto`. Any other value is refused before anything is sent. With `--debug true` the CLI
prints one line per file on stderr that says how it was sent, for example:

```
upload compression: bom.json 307200 -> 21934 bytes (gzip)
upload compression: logo.png 52113 bytes sent as is (format not compressed)
```

The server refuses a compressed file that is not one complete gzip stream with HTTP 400. The CLI then
prints the server's message and suggests running the command again with `--upload-compression off`.

#### The upload limit applies to the unpacked size

Compression makes the transfer smaller; it does not let larger files in. The upload limit of the server
applies to the unpacked size of all the files of one request, compressed or not. A request over it is
refused with HTTP 413, and the CLI prints, for example:

```
Error: the files of this request are 72.4 MB unpacked, which exceeds the upload limit of this server (HTTP 413). The CLI sent them compressed, but the limit applies to their unpacked size. The default limit is 50 MB, but it may be different on this server; it is set by the server's administrator (Helm value max_upload_size_in_MB).
```

If an upload of compressed files is refused with a 413 that names the size of the request on the wire
instead, the CLI adds the unpacked size of the files, because the limit applies to that size too. To
stay under the limit, send fewer files or fewer releases per call.

For administrators: the backend limit on the unpacked size is the environment variable
`MAX_UNPACKED_UPLOAD_SIZE` of the ReARM backend, in the same syntax as `MAX_UPLOAD_SIZE` (for example
`50MB`). When it is not set it equals `MAX_UPLOAD_SIZE`, which the Helm value `max_upload_size_in_MB`
sets, so changing that value changes both and no further setting is needed. Raising the unpacked limit
above the upload limit lets larger files in and raises the memory the backend needs per upload, as
raising the upload limit does.

The UI nginx accepts bodies up to that limit only on the two upload paths: `/api/programmatic/graphql`,
which the CLI and API keys use, and `/graphql`, which the web UI uses. Every other path accepts 1 MB.

Two more Helm values govern large uploads, that is requests of 1,000,000 bytes or more, or sent without
a declared length. Smaller requests are not affected by either.

- `max_concurrent_uploads_per_client` (default `50`): how many large uploads the UI nginx accepts at
  once from one client address, on the two upload paths together. One more is refused with **HTTP 429**
  (an HTML error page) until one of them ends; send fewer uploads in parallel, or retry after the
  running ones complete. Behind an ingress or a load balancer the UI sees the same address for every
  client, so the number then applies to all clients together; raise it if many clients upload at the
  same time. A whole number from 1 to 65535. In Docker Compose it is `MAX_CONCURRENT_UPLOADS_PER_CLIENT`
  of the `rearm-ui` service.
- `upload_key_check` (default `true`): before the UI nginx reads a large upload on
  `/api/programmatic/graphql`, ReARM checks the credential, so an upload without a valid API key or
  token is refused with the usual HTTP 401 before its body is stored. A rate-limited check is answered
  HTTP 429 with a `Retry-After` header, as any rate-limited call. The check needs a ReARM backend that
  supports it. With an older backend, large CLI uploads are refused with **HTTP 503** and the error
  `upload_check_unavailable`. Either upgrade the backend to the release that matches the UI, or set
  `upload_key_check: false` until you do (in Docker Compose, `UPLOAD_KEY_CHECK=false` on the `rearm-ui`
  service). With `false`, uploads work as before the check existed. `true` or `false`.

### Compressed uploads

::: warning Needs ReARM CLI 26.12.1 or newer
Older CLI releases send every file as it is. A CLI that compresses also needs a ReARM server that
supports compressed uploads; against any other server it sends the files as it always did, and the
upload works as before.
:::

Large text files are often mostly repetition: an SBOM or a VEX document packs to a fraction of its size.
The CLI therefore sends such a file compressed (gzip), which makes the upload faster and smaller on the
wire. Nothing changes in how you run it. Every command that uploads artifact files does this on its own:
`addrelease`, `addreleases`, `addartifact`, `addodeliverable`, `getversion` with artifacts,
`rearm agent session add-artifact` and the reports of `rearm agent session open` and `close`.

A file is sent compressed when all of these hold:

- its last extension, in any case, is one of `json`, `xml`, `txt`, `md`, `yaml`, `yml`, `csv`, `tsv`,
  `sarif`, `spdx`, `rdf`, `html`, `htm`, `log`, `jsonl`, `ndjson` or `svg` (so `bom.cdx.json` counts);
- it is at least 102400 bytes (100 KB);
- compressing makes it smaller.

Every other file is sent as it is: a smaller file, an image, an archive, an already compressed file such
as `sbom.json.gz` and a file without an extension. The CLI asks the server once per run, from its public
schema and without sending any credential, whether it supports compressed uploads. If the server does not,
or the answer does not come, every file is sent as it is.

The server unpacks each file before anything reads it. What ReARM stores is the original file, with its
original name, and its digests are those of the original, exactly as if it had been sent as it is.

To switch compression off, for example when a proxy between the CLI and ReARM mishandles the upload, use
any one of:

- the flag `--upload-compression off`;
- the environment variable `REARM_UPLOAD_COMPRESSION=off`;
- the key `upload-compression: off` in a YAML file passed with `--config`.

The default is `auto`. Any other value is refused before anything is sent. With `--debug true` the CLI
prints one line per file on stderr that says how it was sent, for example:

```
upload compression: bom.json 307200 -> 21934 bytes (gzip)
upload compression: logo.png 52113 bytes sent as is (format not compressed)
```

The server refuses a compressed file that is not one complete gzip stream with HTTP 400. The CLI then
prints the server's message and suggests running the command again with `--upload-compression off`.

#### The upload limit applies to the unpacked size

Compression makes the transfer smaller; it does not let larger files in. The upload limit of the server
applies to the unpacked size of all the files of one request, compressed or not. A request over it is
refused with HTTP 413, and the CLI prints, for example:

```
Error: the files of this request are 72.4 MB unpacked, which exceeds the upload limit of this server (HTTP 413). The CLI sent them compressed, but the limit applies to their unpacked size. The default limit is 50 MB, but it may be different on this server; it is set by the server's administrator (Helm value max_upload_size_in_MB).
```

If an upload of compressed files is refused with a 413 that names the size of the request on the wire
instead, the CLI adds the unpacked size of the files, because the limit applies to that size too. To
stay under the limit, send fewer files or fewer releases per call.

For administrators: the backend limit on the unpacked size is the environment variable
`MAX_UNPACKED_UPLOAD_SIZE` of the ReARM backend, in the same syntax as `MAX_UPLOAD_SIZE` (for example
`50MB`). When it is not set it equals `MAX_UPLOAD_SIZE`, which the Helm value `max_upload_size_in_MB`
sets, so changing that value changes both and no further setting is needed. Raising the unpacked limit
above the upload limit lets larger files in and raises the memory the backend needs per upload, as
raising the upload limit does.

### Rebuilds and SBOM serial numbers

A rebuild uploads a new SBOM. If your generator pins `serialNumber`, it must also increment
`version` per build, otherwise the upload is refused; alternatively let the generator mint a fresh
serial number.

The refusal names the serial number and both versions, and applies to `rearm addrelease --rebuild`
and to any `rearm addartifact` that re-uses an existing serial. It exists because a stored raw SBOM
is immutable: ReARM keeps the bytes it was given as the record of what was actually uploaded and
scanned, so a second upload claiming the same identity cannot replace them. A higher version of
a serialNumber that other components of the organization hold is refused unless the key can write
to all of them. See
[Who may upload a new version of an SBOM](../workflows/exporting-compliance-artifacts#who-may-upload-a-new-version-of-an-sbom).

### Importing VEX and safety context from CI

::: warning Needs a ReARM CLI release newer than 26.11.13
The import summary, the exit code 3, `--wait-for-sbom`, `--allow-import-failure`, the
`importScope` / `importMode` field names and the refusals before any request described in this
section are on the CLI's main branch and not yet in a release. ReARM CLI 26.11.13 uploads a VEX
document with the `vexScope` and `vexImportMode` fields, prints no import summary and does not check
that the import took effect.
:::

A VEX document or a SAFETY_CONTEXT document (a CycloneDX 2.x JSON snapshot of declared safety levels)
is uploaded with `rearm addartifact` as an artifact of type `VEX` or `SAFETY_CONTEXT`, and the server
imports it into the release. The CLI prints the result of each import and fails the step when an
artifact imported nothing, so a green step means the document was imported.

#### SBOM first

The release's SBOM must be indexed before the import runs. Upload the SBOM in its own `addartifact`
(or `addrelease`) call, then the VEX or SAFETY_CONTEXT document; an SBOM in the same call does not
count. `--wait-for-sbom 10m` retries the upload while the release has no indexed SBOM, for at most
that long; nothing is stored while the server refuses. `0`, the default, does not wait.

```bash
rearm addartifact --component "$COMPONENT_UUID" --version "$RELEASE_VERSION" \
    --artifacts '[{"filePath": "sbom.cdx.json", "type": "BOM", "bomFormat": "CYCLONEDX", "displayIdentifier": "sbom"}]'

rearm addartifact --component "$COMPONENT_UUID" --version "$RELEASE_VERSION" \
    --wait-for-sbom 10m \
    --artifacts '[{"filePath": "vendor-vex.cdx.json", "type": "VEX", "displayIdentifier": "vendor-vex", "importScope": "COMPONENT", "importMode": "STAGE"}]'
```

A SAFETY_CONTEXT document is uploaded the same way:

```bash
rearm addartifact --component "$COMPONENT_UUID" --version "$RELEASE_VERSION" \
    --wait-for-sbom 10m \
    --artifacts '[{"filePath": "safety-context.cdx.json", "type": "SAFETY_CONTEXT", "displayIdentifier": "iec62304-classes", "importScope": "COMPONENT"}]'
```

#### Import fields

| Field | Values | Default |
|---|---|---|
| `importScope` | `ORG`, `RESOURCE_GROUP`, `COMPONENT`, `BRANCH`, `RELEASE` | `COMPONENT` |
| `importMode` | `AUTO_ACCEPT`, `STAGE`, `REJECT` | `AUTO_ACCEPT` |
| `userIssuerClassOverride` | `SELF`, `VENDOR`, `THIRD_PARTY` | derived by the server |

`vexScope` and `vexImportMode` are deprecated aliases of `importScope` and `importMode`; when both are
set, the generic field wins. An artifact field the CLI does not know is refused before anything is
sent. See [Importing VEX](../workflows/importing-vex#uploading-a-vex-artifact) for what scope, mode and
issuer class mean.

#### Who can make an import take effect

Any key that may add artifacts to the release can upload the document. A statement or level takes
effect automatically only when the uploading key itself holds Finding Analysis write at the import
scope: on the release for `RELEASE`, on the component for `COMPONENT`, at the organization for
`BRANCH` and `ORG`; `RESOURCE_GROUP` never takes effect automatically. Otherwise it is staged for
review (reason `NO_FINDING_ANALYSIS_WRITE` in the summary); other reasons can stage it too, and the
summary names them. Component keys and organization-wide read-write keys never hold Finding Analysis
write: use a FREEFORM key granted it at the scope you import to. A personal (USER) key holds only what
both the key and its owner hold now. A `userIssuerClassOverride` that raises trust (`THIRD_PARTY`,
then `VENDOR`, then `SELF`) also needs that permission; without it the override is ignored and the
summary says so. After `rearm login`, the key the session is bound to is judged. For the Finding
Analysis write grant each scope needs, see
[Who can make levels take effect](../workflows/safety-context#who-can-make-levels-take-effect).

#### The import summary

stdout keeps the JSON answer. For each VEX or SAFETY_CONTEXT artifact the CLI prints the server's
import summary on stderr, then a final check line. A FREEFORM key without Finding Analysis write that
uploads a VEX to a release with an indexed SBOM gets, for example:

```
import VEX --artifacts[0] "vendor-vex" artifact 0f1e2d3c-4b5a-6978-8a9b-0c1d2e3f4a5b: IMPORTED
  total=12 auto-accepted=0 staged=9 unchanged=0 unmatched=3 errored=0 auto-rejected=0 attestations-deferred=0 awaiting-sbom=-
  staged-by-reason: NO_FINDING_ANALYSIS_WRITE=9
  note: the uploading key does not hold Finding Analysis write at the import scope; these statements wait for review
import check passed: 1 of 1 VEX/SAFETY_CONTEXT artifacts imported
```

An artifact counts as imported when the server stored at least one of its statements or levels
(auto-accepted, staged, auto-rejected or unchanged). Statements that matched no component of the
release's SBOM, errored statements and an unreadable document import nothing; the block then reads
`NOTHING IMPORTED: ...` with the reason, followed by the server's messages. A count the server does not
report prints as `-`, as `awaiting-sbom` does above.

A SAFETY_CONTEXT level that matched no component is still stored as a pending proposal: it is counted
in both `staged` and `unmatched`, and not counted as imported. See
[Unmatched levels](../workflows/safety-context#unmatched-levels).

#### Exit codes

| Exit | Meaning |
|---|---|
| 0 | every VEX or SAFETY_CONTEXT artifact imported something (or the upload completed and `--allow-import-failure` was given) |
| 1 | the call did not complete or nothing was sent: an input error, the server refused the call, the server refused the CLI's question about which import result fields it reports, a transport error, or `--wait-for-sbom` ran out |
| 3 | the upload completed, but an artifact imported nothing or its result is unknown; the artifacts are stored, so a re-run uploads them again |

When an artifact fails the check the final line reads
`import check failed: <f> of <k> VEX/SAFETY_CONTEXT artifacts imported nothing or have no known result; the artifacts are stored (exit 3). Pass --allow-import-failure to accept this.`

#### `--allow-import-failure`

With `--allow-import-failure` on the command line, `addartifact` exits 0 even when an artifact imported
nothing or its result is unknown, and still prints the summary; the final line then reads
`import check: <f> of <k> VEX/SAFETY_CONTEXT artifacts imported nothing or have no known result; accepted by --allow-import-failure`.

The flag does not cover a server that refuses the CLI's question about which import result fields it reports: the CLI then uploads nothing and exits 1 with or without the flag, and re-running the step is safe.

The flag is read only from the command line. No environment variable and no config file key sets it,
so a CI variable cannot turn the check off: put the flag on the step's own command.

#### What is refused before any request

- an artifact field the CLI does not know;
- `--artifacts` together with `--releasearts`, `--deliverablearts` or `--scearts` (put release
  artifacts in `--releasearts`);
- a VEX or SAFETY_CONTEXT artifact on a source code entry (`--scearts`) or nested under another
  artifact, unless `--allow-import-failure` is given, because its result cannot be checked. Use
  `--releasearts`: the import runs against the release either way. With the flag, such an artifact is
  uploaded unchecked and its block reads `NOT REPORTED` (source code entry) or `NOT IMPORTED` (nested);
- a `digestRecords` scope `AS_UPLOADED`, `RAW_OCI_STORAGE` or `REARM`: ReARM computes those.

`addrelease`, `addreleases`, `addodeliverable` and `getversion` store a VEX or SAFETY_CONTEXT artifact
but never import it, so they refuse one unless `--allow-import-failure` is given; with the flag each
such artifact gets a notice and the call runs as before. Upload the document with `addartifact` once
the release's SBOM is indexed.

### Synchronize GitHub custom properties {#syncgithubproperties}

`rearm syncgithubproperties` reads the custom property values of every repository of one GitHub organization and replaces each registered repository's `ORG_SYNC` property set in ReARM, which [Property Patterns](../workflows/bundling#property-patterns) read. Run it from one scheduled job per GitHub organization. Each run lists, and counts for the guard, only the ORG_SYNC sets stored under its own host and organization, `<host>/<org>/` (any letter case, with or without `https://` or `http://`); the sets stored under another organization or host are left to that organization's job: a stderr line counts them and the JSON lists them in `otherUnlistedVcsUris`. It needs a ReARM CLI release that has the command, and a ReARM server that has the org-wide sync: against an older server it stops with `the ReARM server does not support the org-wide property sync (setRepositoryPropertiesBatch with clearedSets); upgrade ReARM; nothing was sent`.

What it does, in order:
1. reads every page of the organization's property values from GitHub; if any page fails, nothing is sent to ReARM;
2. sends every repository of the read to ReARM as a dry run, in pages of 50, and lists the repositories that hold an `ORG_SYNC` set in ReARM but were not in the read;
3. applies the mass-clear guard to the whole run (below);
4. sends the same pages for real, unless `--dry-run` is given.

A repository whose properties have no value is sent with none, which clears its `ORG_SYNC` set. A repository of the read that is not registered in ReARM is reported and nothing is created. A repository that holds an ORG_SYNC set in ReARM under `<host>/<org>/` and is missing from the read (deleted, renamed, transferred, or not visible to the token) is never changed: it is listed so an organization admin can clear it in ReARM. The admin clears it with the `clearRepositoryProperties` operation, which needs ADMIN on the organization in a signed-in session. A repository transferred to another organization keeps the uri ReARM stored, so the job of the organization it left lists it.

ReARM finds a repository by the URI the command builds, `<GitHub host>/<organization>/<repository>`, for example `github.com/my-org/payments-api`. A repository registered in ReARM as `github.com/my-org/payments-api` or `https://github.com/my-org/payments-api` is found (on github.com also when only the letter case differs). One registered in another form, for example with a trailing `.git`, as `git@github.com:...`, with `ssh://`, a port or a trailing slash, is not found and is reported as not registered.

#### The GitHub token
The token is read from the environment variable `GITHUB_TOKEN` only, never from a flag or a config file. A fine-grained token needs the organization permission *Custom properties: read* and nothing else. The token is sent only to the origin of `--github-api-url`, over https, and no redirect is followed.

#### The ReARM key
The ReARM credential needs organization-wide write: an ORGANIZATION_RW key, or a FREEFORM or USER key with READ_WRITE or ADMIN on the organization. A GitHub Actions identity (`--auth github-oidc`) is refused. Keep that key to this one sync job: anything that holds it writes the `ORG_SYNC` source that Property Patterns trust. Give the API key secret in the environment variable `REARM_APIKEY` (or `REARM_API_KEY`) or a config file, never with `-k`/`--apikey`: the command refuses a key secret on its command line with exit 2, before anything is read or sent.

#### The mass-clear guard
A run that would clear more than 10 ORG_SYNC sets, or more than 20% of those stored under `<host>/<org>/` (`githubOrgSets`: the organization's sets less those listed under another organization or host), is refused before anything is written, and so is an `--include-key` that matches no property of the read. `--allow-mass-clear` sends it anyway. The guard counts the whole run; ReARM checks each page again.

#### Flags
The flags of this command are read from the command line only, never from the environment or a config file.

| Flag | Meaning |
|---|---|
| `--github-org` | The GitHub organization. Required. |
| `--include-key` | Send only the properties whose name matches this glob. Repeatable, case-sensitive; default every property. Use it when a repository has more properties than ReARM accepts (200 entries, 100 keys). |
| `--dry-run` | Write nothing and print what would change; exits as the real run would. |
| `--allow-mass-clear` | Send even when the guard or the `--include-key` check would refuse the run. |
| `--github-url` | The GitHub web URL the repository URIs are built from, default `https://github.com`; never contacted. On GitHub Enterprise Server pass `$GITHUB_SERVER_URL`. |
| `--github-api-url` | The GitHub API URL, https only; default `https://api.github.com` for github.com, otherwise `<github-url>/api/v3`. On GitHub Enterprise Server pass `$GITHUB_API_URL`. |

The ReARM server, key id and key come from `-u` and `-i`, or the environment variables `REARM_URI`, `REARM_APIKEYID` and `REARM_APIKEY`.

#### Output and exit codes
stdout carries one JSON document: the organization, `observedAt`, the result (`OK`, `REFUSED_ENTRIES`, `MASS_CLEAR_REFUSED` or `FAILED`), the counts, `clearedSets` (cleared by the pages ReARM answered), `clearedSetsUnknown` (the clears of a failed real page's dry run, which may or may not have happened), `organizationSets`, `githubOrgSets`, one entry per repository with its properties and outcome (`CHANGED`, `UNCHANGED`, `SKIPPED_NOT_REGISTERED`, `REFUSED`, `UNKNOWN` or `NOT_SENT`), `unlistedVcsUris` and `otherUnlistedVcsUris`. Every other line goes to stderr, prefixed `syncgithubproperties: `.

- `0`: every repository was changed, unchanged or is not registered in ReARM.
- `1`: a GitHub or ReARM error, a ReARM server too old for the org-wide sync, or a repository refused, not sent or unknown (a real page that fails after it was sent may or may not have been written: its repositories are `UNKNOWN`, the pages before it are written and those after it are `NOT_SENT`; running again is safe).
- `2`: the run was refused before anything was written (a flag, a key secret on the command line, the token, the auth mode, the guard or the `--include-key` check).

#### What data leaves GitHub and ReARM
- From GitHub to the job: the command calls `GET /orgs/<organization>/properties/values` on the GitHub API, 100 repositories per page, and nothing else on GitHub.
- From the job to ReARM: for every repository of the read, registered in ReARM or not, its URI and its property names and values (only those `--include-key` keeps), and the time of the read. GitHub repository ids are not sent. Nothing is stored for a repository that is not registered.
- In ReARM: each registered repository's properties are stored as its `ORG_SYNC` set. People who can read the repository's organization, or one of its components, can read them.
- From ReARM to the job: each repository's outcome, the URI ReARM has stored for the repository it matched, the reason of a refusal, the counts, and the stored URIs of the repositories that hold an `ORG_SYNC` set but were not in the read.
- In the job's log: the JSON lists every repository of the read with its properties, and the stderr lines name refused repositories, the repositories a run would clear, and those not in the read. Run the job from a private repository whose run logs only the organization's admins can read, never from a public one.

#### A scheduled workflow
Run the job from a private repository. Everyone who can push to that repository, or run its workflows from another branch, can read its secrets, so give write access to it only to people you trust with an organization-wide ReARM key. Keep the four secrets of the sample, the GitHub token and the ReARM key among them, as secrets of a GitHub environment (here `rearm-property-sync`) whose deployment branches are limited to the protected default branch, not as repository secrets, if your plan has environments (see the plan note below): a workflow run from any other branch then gets none of them. Then run:

```yaml
name: Sync GitHub custom properties to ReARM
on:
  schedule:
    - cron: '17 3 * * *'
  workflow_dispatch:
permissions: {}
concurrency:
  group: rearm-syncgithubproperties
  cancel-in-progress: false
jobs:
  sync:
    runs-on: ubuntu-latest
    environment: rearm-property-sync
    steps:
      - uses: relizaio/rearm-actions/setup-cli@5ba80f9be9d1fd96a37488e780c7e9e3238feab8 # v1.10.0
        with:
          # a ReARM CLI release that has syncgithubproperties, and the sha256 of its linux-amd64 zip
          version: 'REPLACE_WITH_CLI_VERSION'
          digest: 'REPLACE_WITH_SHA256'
      - name: Sync custom properties
        env:
          GITHUB_TOKEN: ${{ secrets.ORG_PROPERTIES_READ_TOKEN }}
          REARM_URI: ${{ secrets.REARM_URI }}
          REARM_APIKEYID: ${{ secrets.REARM_SYNC_API_KEY_ID }}
          REARM_APIKEY: ${{ secrets.REARM_SYNC_API_KEY }}
        run: rearm syncgithubproperties --github-org my-org
```

- `environment`: the secrets are read from the environment `rearm-property-sync`. Create it in the repository settings before the first run; otherwise GitHub creates it on that run with no rules and no secrets, and the sync step runs with empty variables and fails. Under its deployment branches choose "Selected branches and tags" and add a rule that names the default branch (not "Protected branches only", which lets in every protected branch, and every branch when none is protected). Protect the default branch. Add the four secrets to the environment and delete any repository secrets of the same names, which would still reach a run that does not name the environment.
- Environments with secrets and deployment branches in a private repository need GitHub Team or GitHub Enterprise for an organization (GitHub Pro for a personal account); they also work on GitHub Enterprise Server. Without such a plan, remove the `environment:` line and keep the four secrets as repository secrets of the private repository. Everyone with write access to that repository then holds the organization-wide ReARM key, so limit write access to the people you trust with it.
- `permissions: {}`: the job's own `GITHUB_TOKEN` needs no permission. The step's `GITHUB_TOKEN` is the fine-grained token from the secret, given to this step only.
- `concurrency`: two runs at once can make the second stop with `the organization's ORG_SYNC sets changed during the dry run`; the group queues them instead.
- Try it first with `--dry-run` added to the command.
- On GitHub Enterprise Server add `--github-url "$GITHUB_SERVER_URL" --github-api-url "$GITHUB_API_URL"`.

### Set repository properties from CI {#setproperties}

`rearm setproperties` replaces the CI property set of one VCS repository in ReARM, from that repository's own pipeline, for [Property Patterns](../workflows/bundling#property-patterns). Every component of the repository gets the properties. One run sends one call. Recipes for GitHub Actions, Azure DevOps, GitLab and Jenkins, and the table of which credential writes which source, are on [Repository Properties from GitHub and CI](./githubCustomProperties). It needs a ReARM CLI release that has the command, and a ReARM server that has it: against an older server it stops with `the ReARM server does not support setting repository properties from CI (setPropertiesProgrammatic); upgrade ReARM; nothing was written`.

- The target is exactly one of `--vcsuri <uri>` and `--component <uuid>`. With `--component` the component's repository is written; it takes a UUID only, never a name. For a URI that two registered repositories match, use `--component`.
- The properties come from `--property key=value` (repeatable; the value is everything after the first `=`), or from a file with `--propertiesfile <path>` and `--propertiesformat github-rest` (the answer of `GET /repos/{owner}/{repo}/properties/values`) or `github-event` (the object `github.event.repository.custom_properties` of a GitHub Actions event), never both. A file is read whole before anything is sent: a regular file of at most 1 MiB, UTF-8, exactly one JSON value; a file holding `null`, a GitHub error answer, a name twice, or a value that is not a string, null or an array of strings is refused, and nothing is sent.
- Prefer `github-rest`. GitHub replays an event unchanged when a run is re-run, so use `github-event` only on a run's first attempt: on a re-run (`GITHUB_RUN_ATTEMPT` above 1) `github-event` without `--observedat` is refused; use `github-rest` there, which reads the properties now. A re-run's own clock is never a correct `--observedat`: the event carries no time, and a re-run's clock would stamp the old set as fresh again.
- `--include-key <glob>` (repeatable, case-sensitive) keeps only the properties whose name matches. A glob that matches nothing is a warning and the run goes on.
- An empty set is refused unless `--allow-empty` is given, which clears the set; `--allow-empty` alone clears it too.
- `--observedat` (RFC 3339) is when the properties were observed at their source; default the runner's clock when the command starts. ReARM refuses a time more than 5 minutes ahead of its own, and a time older than the stored set's as stale.
- The credential needs write on every component of the repository. Give the API key secret in the environment variable `REARM_APIKEY` (or `REARM_API_KEY`) or a config file, never with `-k`/`--apikey`: the command refuses a key secret on its command line with exit 2. A GitHub Actions identity (`--auth github-oidc`) needs no secret.
- ReARM decides the source and never takes it from the command: `CI_FEDERATED` only for a GitHub Actions identity writing its own repository from the base branch of every component under a trust rule granting `READ_WRITE` or more, outside a pull request event; `CI_KEY` for every other write. After a `github-oidc` write stored as `CI_KEY`, a line on stderr says why.
- Values are printed: the properties sent appear in the JSON on stdout. Never pass a secret, a CI secret variable included, as a property.

#### Flags
The flags of this command are read from the command line only, never from the environment or a config file.

| Flag | Meaning |
|---|---|
| `--vcsuri` | URI of the VCS repository whose properties are replaced (or `--component`). |
| `--component` | UUID of a component whose VCS repository is written (or `--vcsuri`). |
| `--property` | A property as `key=value`. Repeatable. |
| `--propertiesfile` | A file in the shape `--propertiesformat` names. |
| `--propertiesformat` | `github-rest` or `github-event`. |
| `--include-key` | Send only the properties whose name matches this glob. Repeatable. |
| `--allow-empty` | Send an empty set, which clears the repository's set. |
| `--observedat` | When the properties were observed at their source, RFC 3339 (default now). |

The ReARM server, key id and key come from `-u` and `-i`, or the environment variables `REARM_URI`, `REARM_APIKEYID` and `REARM_APIKEY`.

#### Output and exit codes
stdout carries one JSON document whenever the call was sent: `vcsUri`, `component`, `observedAt`, `includeKeys`, `allowEmpty`, the `properties` sent, `result` (`OK` or `FAILED`), `error`, and ReARM's `outcome` (`CHANGED` or `UNCHANGED`), `source` and `repositoryUri`. Every other line goes to stderr, prefixed `setproperties: `.

- `0`: the set was written (changed or unchanged).
- `1`: ReARM refused the write (not authorized, stale, a limit, a server too old for this command) or could not be reached; after a transport error the write may or may not have happened, and running again is safe.
- `2`: the command was refused before anything was sent (a flag, the key secret on the command line, the file, an empty set without `--allow-empty`, `github-event` on a re-run).

### AI agent and task board commands

These commands are in ReARM CLI 26.11.13. Each one's `--help` has the full rules; the agent learns
when to run which from the orientation document (`$REARM_URL/api/agents/orientation.md`). Commands
marked "Coordinator" need the board's coordinator seat session (`--session`). Board files are
described in [Task Boards as Files](../workflows/agent-boards-as-files).

#### `rearm agent session`

| Command | Purpose |
|---|---|
| `session open` | Init, the orientation report and the current session for this repository, in one step (`--agent-name`, `--agent-model`, `--board`, `--role`) |
| `session init` / `show` / `touch` / `close` | Open a session, show its state, heartbeat, close it (`close --final` files the FINAL report first) |
| `session current` | Print or record the current session for this repository |
| `session add-artifact` | Upload an artifact and bind it to the session |
| `session inbox` | Poll the release lifecycle, approval and policy events of the session |
| `session update-meta` / `usage` | Update the title or the conversation working it; report tokens, turns and tool calls |

Also under `rearm agent`: `enrollkey` (enrol a signing public key), `orientation` (print the
orientation, or one `--section`), `release show`, `presets apply` / `presets export` (role presets
as a file), `claude hooks install` / `uninstall` and `claude usage` (Claude Code usage reporting).

#### `rearm agent task`

| Command | Purpose and key flags |
|---|---|
| `task next` | Worker poll: the lowest-ordered task the session can claim, with its role and prompt (`--board`, `--role`, `--session`) |
| `task assign` | Bind a QUEUED task to the session |
| `task brief` | Everything a fresh context needs for one task: prompt, documents, repository, rules, notes |
| `task show` / `task list` | One or more tasks; a board's tasks by `--status`, `--tag`, `--group` or `--changed-since` |
| `task signoff` | Record the hop's sign-off: `--outcome PASSED` or `REJECTED`, `--note`, `--pr`, `--outputs`. `--no-change` on a PASSED answer that changes nothing to build; `--no-split` (with `--note`, by the design role) waives the coordinator checkpoint for a design that fits one coder pass |
| `task return` | Hand the task back to the coordinator with `--reason` (`TASK_UNCLEAR`, `ROLE_MISMATCH`, `MISSING_CAPABILITY`, `BLOCKED_ON_DEPENDENCY`, `NEEDS_HUMAN`, `SPLIT`, `OTHER`). With `SPLIT`, `--children-json` proposes the children |
| `task verify` | Run the hand-over checks locally before the sign-off |
| `task push` | Push HEAD to the head branch of the task's linked PR, fast-forward only, and verify it landed |
| `task linkpr` / `unlinkpr` / `supersedepr` / `mergeplan` | Attach, unlink or supersede a delivering PR; print per PR the tested head and the merge command |
| `task register` / `withdraw` | Register a tracker item as a PENDING_INTAKE task; withdraw it while it waits on intake |
| `task commission` | Ask a role for an investigation report that comes back pinned on your task |
| `task hold` | Coordinator: put the task ON_HOLD (`--reason`), or park it for an operator decision (`--operator --question`) |
| `task authorize` | Coordinator: queue the task for a role (`--role`, `--depends-on`, `--budget`, `--required-strength`). With a split request on the task, `--note` says why it is sent on rather than split |
| `task split` | Coordinator: split into PENDING_INTAKE children (`--children-json`); `--from-request` takes the children a role proposed with `return --reason SPLIT` |
| `task confirm-answer` | Coordinator: `--verdict CONFIRMED` or `REFUSED` for an answer signed off `--no-change` (`--note`) |
| `task lifthold` / `escalate` / `reopen` / `unassign` | Coordinator: lift a hold, hand a hold to the operator, send a finished task back, unassign a stalled one |
| `task complete` / `cancel` / `order` / `tag` / `setgroup` / `work-level` / `requirereview` | Coordinator: finish, cancel, re-prioritize, tag, group, set the work level, require human review |
| `task declare-delivery` | Declare that a PR merged, a push landed, or a unit is abandoned |
| `task bindref` | Bind a draft split child's tracker ref once its issue exists |

`rearm agent wait` waits for work in the background: a worker waits for `task next` to offer a task,
a coordinator (`--coordinator`) for something that needs it. It exits 0 with the work, 2 on the
`--timeout`, 1 on repeated errors.

#### `rearm agent board`

| Command | Purpose and key flags |
|---|---|
| `board list` / `show` / `snapshot` | The organization's boards; one board; every task with who holds it and what it waits on |
| `board agents` / `events` | Each session's state, last poll and spend; the board's events since a point |
| `board apply` / `export` | Apply a board file (`-f`, `--dry-run`); export a board as a board file |
| `board coordinate` | Claim the board's coordinator seat for the calling session |
| `board pause` / `resume` / `postevent` | Coordinator: pause or resume new assignments; post an ALERT or INFO event |
| `board group set` / `list` / `close` / `reopen` | A board's task groups |
| `board roleconfig list` | A board's role configs in order |
| `board roleconfig set` | Coordinator: create or change a role config (`--name`, `--order`, `--prompt` or `--prompt-file`, `--wip-limit`, `--inactive`). `--run-when-tagged-any` and `--run-when-tagged-none` limit an OPTIONAL role to tasks with or without these tag keys, `--run-when-clear` removes the condition. `--coordinator-checkpoint` is operator-only: set it in the board file or the UI |

#### Documents, notes and git

| Command | Purpose |
|---|---|
| `agent doc publish` | Publish a document version (review items, test reports, designs) committed in the board's documents repository (`--board`, `--task`, `--type`, `--file`, `--dry-run`) |
| `agent doc elements` / `element-check` | Print the element index a document would publish; re-run a document's element checks |
| `agent notes append` / `tail` | Append a dated line to `notes/<role>.md` in the documents repository, committed and pushed; print its last lines |
| `agent git commit` | Stage exactly the named paths and commit them, signed, with the session's trailer block |
| `agent git merge` | Merge a ref with `--no-ff` and commit the merge with the session's trailer block |

#### `rearm boards`

The board actions a person takes, recorded under their name. They run on a browser login
(`rearm login`) or a personal key and need the organization's admin permission; an organization key
is refused. A task argument takes the task's uuid or its key, for example `RD-42`.

| Command | Purpose |
|---|---|
| `boards list` / `tasks` / `apply` | The organization's boards; a board's tasks; apply a board file |
| `boards register` / `authorize` / `signoff` / `complete` / `cancel` | Register a task by hand, authorize it for a role, sign off a task in a human role, complete or cancel it |
| `boards answer` | Answer the questions a task waits on |
| `boards confirm-answer` | Confirm or refuse an answer signed off `--no-change`, as the coordinator does |
| `boards review` / `decide` / `require-review` | A verdict on a human gate (`--accept` or `--reject`); decide review items; require a human review |
| `boards hold` / `lifthold` | Put an operator hold on a task, which the coordinator cannot lift; lift a hold (`--note` answers a question hold) |
| `boards pause` / `resume` | Operator pause of the board, which the coordinator cannot lift |
| `boards order` / `tag` / `group` / `setgroup` / `unassign` / `declare-delivery` | Order, tags, groups, unassign a stalled task, declare a delivery |
| `boards budget` / `strength` / `work-level` | What one task may spend, the model strength it needs, its work level |
