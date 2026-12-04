## Rearm CLI

Open source Rearm CLI project can be found at <https://github.com/relizaio/rearm-cli>. Documentation can be found in the same repository.

This project provides variety of common integration scenarios with Reliza's ReARM and can be used in any home-made or 3rd party tool.

For how the CLI authenticates — signing in with an API key id and secret, signing in from your
browser with no secret to store, authenticating a GitHub Actions job with its own identity token
(`--auth github-oidc`), and `rearm whoami` / `rearm logout` — see
[Programmatic Access](../configure/programmatic-access). The browser and federated-identity flows
are **preview** functionality that has not shipped in a released version yet.

The CLI also carries the **`rearm agent`** subcommand family
(`session init / show / touch / close / add-artifact / inbox`,
plus `enrollkey`) — these are what an AI coding agent runs against
a ReARM Pro instance after the operator hands it the FREEFORM
`AGENT` key. See [Bootstrap an AI Agent](../workflows/agentic) for
the operator-facing setup and the agent-side contract URL.

- **`rearm bomutils score`** scores an SBOM file locally against the CISA 2026, NTIA 2021 and
  FDA minimum elements and writes the same report the ReARM UI shows; see
  [Scoring an SBOM for CISA 2026 and FDA Readiness](../workflows/sbom-scoring#from-the-command-line).
- **`rearm tea discovery`** and **`rearm tea full_tea_flow`** read a Transparency Exchange API
  1.0.0 server, a ReARM organization's TEA API included; see
  [Reading with the ReARM CLI](../tea/#reading-with-the-rearm-cli).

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
