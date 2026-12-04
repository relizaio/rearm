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
