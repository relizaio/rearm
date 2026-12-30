# ReARM CE via Docker Compose

Single-file deployment of ReARM Community Edition: backend, UI,
Keycloak (SSO), three PostgreSQL instances, rebom (BOM service) and the
OCI artifact service, plus an optional TLS front for non-localhost
deployments.

All configuration is optional and lives in a single gitignored `.env`
file next to `docker-compose.yml` -- see [`.env.example`](./.env.example)
for every knob. With no `.env` at all you get a working localhost
deployment.

## October 2026 eMudhra CA compromise: pull the fixed images

The private keys of eight eMudhra intermediate CAs were compromised (https://emudhra.we-have-a-problem.com/). Browsers block the chains; the TLS clients inside the ReARM images check no revocation, so every image built before the fix accepts a certificate an attacker can mint for any host the services call (GitHub, Dependency-Track, OSV, identity providers, SMTP, webhooks, OCI registries). The fixed images are the tags below and every later tag; each carries the marker file `/trust-gate-ok` (`docker run --rm --entrypoint cat <image> /trust-gate-ok`; the OCI service image has no shell: `docker create` and `docker cp`), written only when the build's trust-store gate passed.

| image | first fixed tag |
|---|---|
| registry.relizahub.com/library/rearm-backend | pending the pin PR |
| registry.relizahub.com/library/rearm-ui | pending the pin PR |
| registry.relizahub.com/library/rearm-oci-artifact-service | pending the pin PR |
| registry.relizahub.com/library/rearm-keycloak | pending the pin PR |
| registry.relizahub.com/library/rebom-backend | pending the pin PR |
| registry.relizahub.com/library/rearm-documentation, rearm-landing | `:latest` built after the pin PR's commit date |

The Helm chart (`deploy/helm/rearm-helm/values.yaml`) and the compose file (`deploy/docker-compose/docker-compose.yml`) pin these tags from the pin commit on; an existing install takes them with `helm upgrade` or `docker compose pull && docker compose up -d`. The rearm CLI you run outside the images: install the release named in the same commit or later (older CLI releases keep working and, on Linux, are covered by your host's store once it is patched). The edge: the compose `tls` profile's Traefik v3.7.8 is not yet rebuilt on a fixed Go; it only talks to Let's Encrypt outbound, which fails safe (a forged ACME endpoint cannot obtain a certificate for your name); bump when a fixed Traefik exists. Your nodes' OS stores (kubelet image pulls, any curl on the host): Ubuntu `apt-get update && apt-get install -y --only-upgrade ca-certificates` (20260816ubuntu0.<release>.1); Debian the page's `sed` on /etc/ca-certificates.conf plus `update-ca-certificates`; Alpine `apk upgrade ca-certificates ca-certificates-bundle` (20261020-r0). Check with `curl https://dv-g3b-emudhra.we-have-a-problem.com/` and `curl https://dv-g3b-aaa-emudhra.we-have-a-problem.com/`: both must fail with a certificate error (curl exit 60); any HTTP answer means the store still trusts the compromised chain.

## Scenario 1: localhost (default)

```bash
docker compose up -d
```

Open http://localhost:8092 -- no TLS, no configuration. Localhost is a
[secure context](https://developer.mozilla.org/en-US/docs/Web/Security/Secure_Contexts),
so the login flow works over plain http.

## Scenario 2: remote host by IP (eval)

Nothing here blocks plain http; browsers do. Parts of the Web Crypto API
are exposed only in secure contexts, and keycloak-js uses them to build
the login request -- `crypto.randomUUID` for the OIDC state and nonce,
`crypto.subtle` for the PKCE challenge. A secure context means https, or
an origin on localhost / 127.0.0.1, so a deployment users reach at its
own hostname or IP **must** run the TLS profile; over plain http the page
fails immediately with `Web Crypto API is not available`.

Note the state and nonce are generated before PKCE is even considered, so
this is not a consequence of the S256 setting -- turning PKCE off would
not make plain http work (and keycloak-js 26 accepts no other value).

```bash
cp .env.example .env
# in .env:
#   REARM_HOST=203.0.113.7:8443     # what users type in the browser
#   REARM_PROTOCOL=https
#   REARM_TLS_HOST=203.0.113.7      # bare host/IP, no port
#   REARM_TLS_PORT=8443             # omit both port lines to use 443
#   COMPOSE_PROFILES=tls
docker compose up -d
```

Open https://203.0.113.7:8443 -- traefik serves a self-signed
certificate, so the browser shows a warning once (Advanced -> Proceed).
The connection is still a secure context, so login works.

## Scenario 3: real domain with Let's Encrypt

Requires a public DNS record for the host and ports 443/80 reachable
from the internet (the ACME challenge and the http->https redirect use
port 80).

```bash
cp .env.example .env
# in .env:
#   REARM_HOST=rearm.example.com
#   REARM_PROTOCOL=https
#   REARM_TLS_HOST=rearm.example.com
#   REARM_ACME_EMAIL=you@example.com
#   COMPOSE_PROFILES=tls
docker compose up -d
```

Certificates are obtained and renewed automatically; no browser
warnings.

> Setting `REARM_ACME_EMAIL` is what switches traefik from the
> self-signed default certificate to Let's Encrypt. Custom
> `REARM_TLS_PORT`/`REARM_TLS_HTTP_PORT` values break the ACME
> challenge -- use the defaults for this scenario.

## First login

Self-registration is disabled in the shipped realm. Create the first
user through the Keycloak admin console:

1. Open `<your origin>/kauth/admin/` (e.g.
   http://localhost:8092/kauth/admin/) and log in with the Keycloak
   admin credentials (`admin` / `admin` by default -- change them for
   anything internet-facing).
2. Switch the realm selector from **master** to **Reliza**.
3. Users -> Create new user: set *Email* (used as the username), mark
   it verified, then set a password under Credentials (temporary: off).
4. Log in at your ReARM origin with that email and password.

Command-line alternative (no browser needed):

```bash
docker compose exec keycloak bash -c '
/opt/keycloak/bin/kcadm.sh config credentials --server http://localhost:9080/kauth --realm master --user admin --password admin
/opt/keycloak/bin/kcadm.sh create users -r Reliza -s username=you@example.com -s email=you@example.com -s enabled=true -s emailVerified=true
U=$(/opt/keycloak/bin/kcadm.sh get users -r Reliza -q email=you@example.com --fields id --format csv --noquotes | head -1)
/opt/keycloak/bin/kcadm.sh set-password -r Reliza --userid "$U" --new-password "ChangeMe12345!"'
```

### Blank page after login

Symptom: the Keycloak login succeeds and redirects back, then ReARM
renders a blank page. The browser console shows the token request
(`/kauth/realms/Reliza/protocol/openid-connect/token`) answered with
403.

Cause: the realm shipped in `rearm-keycloak` images built before this
fix gives the `login-app` client path patterns as web origins
(`http://localhost:8092/*`). Keycloak compares a web origin literally
against the browser's `Origin` header, which never carries a path, so
the token exchange is refused. Later images ship bare origins. The realm
is imported only on first start, so an install created from an affected
image keeps the old value until it is corrected -- upgrading the image
does not fix it.

Fix, keeping all users (replace the origin with yours, e.g.
`https://rearm.example.com` -- scheme, host and port, no path; the
client id is the one the shipped realm pins for `login-app`; use your
Keycloak admin password if you changed it):

```bash
docker compose exec keycloak /opt/keycloak/bin/kcadm.sh config credentials --server http://localhost:9080/kauth --realm master --user admin --password admin
docker compose exec keycloak /opt/keycloak/bin/kcadm.sh update clients/977414f0-8e18-46c7-956d-f0dd3a30a395 -r Reliza -s 'webOrigins=["http://localhost:8092"]'
```

Then reload ReARM and log in again.

## OCI artifact storage

BOMs and artifacts are stored in an OCI registry. By default a bundled
single-container [zot](https://zotregistry.dev) registry runs as part of
the stack, so artifact storage works out of the box with no
configuration: it lives only on the compose network (no published
ports), credentials default to `rearm` / `zotRegistryPass` (override
with `OCI_REGISTRY_USERNAME` / `OCI_REGISTRY_TOKEN` in `.env`; the
htpasswd file is regenerated from these on every start), and artifacts
persist in the `rearm-zot-data` volume. The storage profile matches
ReARM's access pattern (push once, fetch by digest, no deletes):
deduplication and garbage collection are off, and the minimal zot image
ships no UI/search extensions.

To use an external registry instead, set in `.env`:

```sh
OCI_REGISTRY_NAMESPACE=your-namespace
OCI_REGISTRY_HOST=registry.example.com
OCI_REGISTRY_USERNAME=myusername
OCI_REGISTRY_TOKEN=mypassword
OCI_USE_PLAIN_HTTP=false      # the plain-http default only suits the bundled zot
OCI_BUNDLED_REGISTRY_REPLICAS=0   # optional: don't run the (unused) bundled zot
```

Note: like traefik (see the comment in `docker-compose.yml`), zot needs
an inotify instance at startup; on hosts with exhausted inotify
instances it exits with "couldn't initialize inotify: too many open
files" -- raise `fs.inotify.max_user_instances` (e.g.
`sysctl -w fs.inotify.max_user_instances=512`).

The legacy per-service files (`core.env`, `oci.env`, `rebom.env`) are
still honored for backward compatibility, but new deployments should
use `.env`.

## Passwords and secrets

- Each PostgreSQL instance has its own password variable --
  `REARM_PG_PASS`, `KEYCLOAK_PG_PASS`, `REBOM_PG_PASS` (all default to
  a well-known value; change them for anything beyond localhost).
- `.env` holds credentials in plain text: it is gitignored -- keep it
  that way, and consider `chmod 600 .env`.
- The main PostgreSQL convenience port (5440) binds to loopback by
  default; `REARM_PG_BIND=0.0.0.0` exposes it, which you should only do
  after changing `REARM_PG_PASS`.

## Things to know

- **`REARM_HOST` is baked in at first boot.** The Keycloak realm import
  (login-app redirect URIs) only runs when the realm does not exist
  yet. To change the host later: `docker compose down -v` (destroys all
  data, including users) and boot fresh, or edit the `login-app` client
  under the Reliza realm in the Keycloak admin console.
- **Ports published by default**: 8092 (UI, the single external
  origin), 9080 (Keycloak direct -- its console redirects to the main
  origin anyway), 5440 (PostgreSQL, loopback-only). The `tls` profile
  adds `REARM_TLS_PORT`/`REARM_TLS_HTTP_PORT` (443/80 by default).
- **Data lives in named volumes** (`rearm-postgres-data`,
  `rearm-keycloak-compose-postgres-data`, `rebom-postgres-data`,
  `traefik-data`). `docker compose down` keeps them; `down -v` deletes
  them.
- **Upgrades**: pull a compose file tagged to a newer ReARM release
  (image digests are pinned per release), then `docker compose up -d`.
  A database first created on a Debian-based `rearm-postgres` (0.1.0 to
  0.1.4) logs `collation version mismatch` after moving to 0.1.7; run
  the one-time step in
  [Moving to rearm-postgres 0.1.7](https://docs.rearmhq.com/installation/#rearm-postgres-0-1-7).
- **Logs**: `docker compose logs -f rearm-core` (or `rearm-ui`,
  `keycloak`, `traefik`, ...).
- **rebom's outbound connections are not restricted here.** Docker Compose
  has no equivalent of the Helm chart's opt-in egress NetworkPolicy for the
  rebom pod (`networkPolicy.rebomBackend.egress`), so the only guard on where
  rebom may connect when it fetches from TEA servers is the one in the rearm
  CLI it runs, which refuses loopback, link-local and unspecified addresses,
  a fixed list of cloud metadata addresses, and the addresses of the
  container it runs in.

## Internal Dependency-Track

`docker-compose.dtrack.yml` is an opt-in overlay that runs Dependency-Track 5 (the API server only, no frontend) with its own PostgreSQL next to ReARM, for the ReARM backend to use. Without the overlay the stack is unchanged, and external Dependency-Track integrations work as before either way.

**Before you use it.** The ReARM backend takes over Dependency-Track's default admin account of the instance within about a minute of the instance answering: it replaces the password with a random one that it does not keep, creates its own API key, and refuses to use an instance that is not new. Until it has done so, the instance accepts the default admin account, and only the compose networks protect it. Start the overlay together with the backend of this compose file, and do not use it on a host other users can log in to. ReARM assigns the instance named `default` to the organization by itself if the installation has only one. With several, a global administrator assigns them in System Settings. An organization that has or had a Dependency-Track integration of its own is scanned there only after `Use the internal Dependency-Track` is pressed on its Integrations page, not by deleting the integration and not by the assignment; see the [Dependency-Track page](https://docs.rearmhq.com/integrations/dtrack.html#internal-dependency-track) of the documentation.

Set `DTRACK_PG_PASS` in `.env` (required, no default; see `.env.example`), then:

```bash
docker compose -f docker-compose.yml -f docker-compose.dtrack.yml up -d
```

or list both files in `COMPOSE_FILE` in `.env` (separated by `:`) to make it the default for this checkout.

- **Who can reach it.** No port is published. The API server shares the network `dtrack-api` with the backend only, so the UI and every other service cannot connect to it; its database sits on the internal network `dtrack-db` with the API server only. A process on the Docker host itself can still reach the containers' bridge addresses. Outbound connections of the API server are not restricted here: Docker Compose has no equivalent of the Helm chart's opt-in egress policies (`dependencyTrack.networkPolicy.api.egress`); the database is on an internal network and has no outbound access.
- **First start** runs every database migration and takes several minutes. With no key-encryption key configured, Dependency-Track creates its own keyset on the `dtrack-data` volume, with its file storage.
- **Long-running work.** The API server starts with `-Djdk.virtualThreadScheduler.parallelism=16`, so that long analyses do not keep it from answering. JVM options of your own go into `DTRACK_EXTRA_JAVA_OPTIONS` in `.env`; they follow it. Do not set `EXTRA_JAVA_OPTIONS` in an override file: that replaces the line, and the option above is lost. Put no password into `DTRACK_EXTRA_JAVA_OPTIONS`: Java options are visible in the process list of the host. For a proxy with a password set `DT_HTTP_PROXY_AUTH_PASSWORD` and its companions for `dtrack-apiserver` in an override file. Compose does not restart a container that hangs. If scans stay pending for hours while the API server keeps its processors fully busy, or if it stops answering, restart it: `docker compose -f docker-compose.yml -f docker-compose.dtrack.yml restart dtrack-apiserver`. No data is lost; work that was interrupted is taken up again after a few minutes. If the same happens again after a restart, a restart will not cure it: please write to info@reliza.io.
- **Trivy.** `DTRACK_TRIVY_URL` and `DTRACK_TRIVY_TOKEN` in `.env` are passed to the backend only (blank when unset). With a URL, ReARM turns the Trivy analyzer of the instance on and stores the token in the instance; leave the token blank for a server without one.
  - The name, version and purl of the components of every organization that uses the instance are sent to this server, operating-system packages included, so name only a server you trust.
  - The URL is `http` or `https`, with a host and without a user name, a query or a fragment, and the server must answer there itself and not redirect: Dependency-Track follows a redirect and sends the token along. Dependency-Track refuses loopback addresses such as `localhost`.
  - Dependency-Track and the backend must both reach the server. ReARM checks it from the backend only. A Trivy container that shares only the default network of this stack is reached by the backend and not by Dependency-Track, and ReARM shows no alert: put it on the network `dtrack-api`.
  - A setting ReARM cannot use (a token without a URL, a malformed URL or token) does not stop the backend and shows as an alert in System Settings. The instance keeps the Trivy configuration it has, and ReARM does not check the Trivy server meanwhile, so findings from Trivy may be missing for components analyzed in that time. After a correction press `Re-analyze` at the instance in System Settings.
  - Taking the URL away turns Trivy off. Vulnerabilities that only Trivy reported then go from the releases when their components are next analyzed.
- **GitHub token.** `DTRACK_GITHUB_TOKEN` in `.env` holds a GitHub personal access token for the GitHub advisory source, passed to the backend only (blank when unset). Create the token without any scope: advisories are public data. If GitHub refuses it, the alert on a failed download shows it. It takes effect with a backend version that reads it; without a token GitHub advisories are read through OSV only, which misses some, and an alert in System Settings says so.
- **What it scans with.** The NVD, OSV and, with a GitHub token, GitHub as sources of vulnerabilities; Dependency-Track's internal analyzer and, with a Trivy server, Trivy for libraries. ReARM sets this and keeps it that way; the values above are the only settings. See [What it finds, and what it misses](https://docs.rearmhq.com/integrations/dtrack.html#what-it-finds-and-what-it-misses) in the documentation. The API server needs outbound access to `nvd.nist.gov`, `storage.googleapis.com` and, with a GitHub token, `api.github.com`; the table under "Outbound traffic" in the README of the Helm chart lists every host.
- **Where to see what is wrong.** At the instance in System Settings (`/sysSettings` on your ReARM address), as a global administrator; the documentation [lists the alerts](https://docs.rearmhq.com/integrations/dtrack.html#where-to-see-the-configuration-and-its-failures). The history is in the backend log (`docker compose logs rearm-core`), in lines that start with `Internal Dependency-Track scan profile`; the reason of a failed download is in the log of `dtrack-apiserver`.
- **Changing them.** The backend reads these values at start. After a change in `.env` run the `up -d` command above again; `docker compose restart` keeps the old values.
- **Reset.** The instance is disposable: ReARM holds the source data. Before you reset it, look at its alerts in System Settings: while one of them is about Trivy, a reset loses the findings that only Trivy reports until the problem is solved and everything is analyzed again. Stop the stack with the overlay and remove the two volumes (compose prefixes them with the project name, by default the directory name):

  ```bash
  docker compose -f docker-compose.yml -f docker-compose.dtrack.yml down
  docker volume rm <project>_dtrack-data <project>_dtrack-postgres-data
  ```

  Then start the stack with the overlay again. ReARM notices the new instance within about ten minutes and sets it up again by itself; until then the new instance accepts the default admin account. Then look at System Settings, as a global administrator, at `/sysSettings` on your ReARM address: if it shows the instance as refused (`QUARANTINED`), press Reset there.

- **Check.** `python3 tests/check_dtrack_overlay.py` checks the merged configuration (networks, published ports, pins).
