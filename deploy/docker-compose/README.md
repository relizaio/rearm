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

The per-service files `core.env` and `oci.env` are still honored for
backward compatibility, but new deployments should use `.env`.
`rebom.env` is not one of them: it holds rebom's own settings, among
them an own rebom encryption password and salt (see Passwords and
secrets). `.env` reaches rebom only through the variables mapped in
rebom-backend's `environment` list in `docker-compose.yml`; every
other rebom setting goes in `rebom.env`.

## Passwords and secrets

- Each PostgreSQL instance has its own password variable --
  `REARM_PG_PASS`, `KEYCLOAK_PG_PASS`, `REBOM_PG_PASS` (all default to
  a well-known value; change them for anything beyond localhost).
- `.env` holds credentials in plain text: it is gitignored -- keep it
  that way, and consider `chmod 600 .env`.
- The main PostgreSQL convenience port (5440) binds to loopback by
  default; `REARM_PG_BIND=0.0.0.0` exposes it, which you should only do
  after changing `REARM_PG_PASS`.
- rebom stores the integration API keys of the organizations (today the
  BEAR key) encrypted. Its password and salt are generated into the
  `rebom-encryption` volume (`ENCRYPTION_KEY_DIR=/var/lib/rebom/encryption`)
  on the first start of rebom and reused after; there is nothing to set.
  To use your own pair, put both `ENCRYPTION_PASSWORD` and
  `ENCRYPTION_SALT` in `rebom.env` (generate them, for example with
  `openssl rand -base64 32` and `openssl rand -hex 32`; never copy a value
  from a document). Set both or neither: rebom does not start with only
  one of them. Do not put them in the `environment` of the compose file.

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
  `rebom-encryption`, `traefik-data`). `docker compose down` keeps them;
  `down -v` deletes them, the rebom encryption key together with the
  database.
- **Back up the `rebom-encryption` volume on its own**, kept
  apart from the database backups. It holds rebom's encryption key. A backup of
  `rebom-postgres-data` without this volume cannot read the stored
  integration keys, and the key without a database backup is useless.
  Keep the copy in another store or another access scope (for example a
  secret manager), not where the database backups go: a backup set that
  holds both gives whoever obtains it the stored keys. If the volume is
  lost, rebom generates a new key, counts the stored keys as
  `unreadable`, and each organization sets its integration keys again.
- **The first start of a rebom with the key moves the stored keys.**
  Stored keys still under the public default key of earlier releases are
  re-encrypted and rebom logs one line
  `Encryption service: re-encrypted stored secrets: moved=<n>, current=<n>, unreadable=<n>, changed meanwhile=<n>`.
  A log line containing `using default values` means rebom still runs on
  a public key; see
  [Upgrading to the release that gives rebom its own encryption key](https://docs.rearmhq.com/installation/#rebom-encryption-key).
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
