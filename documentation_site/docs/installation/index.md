# Installation of ReARM Community Edition
Open-source ReARM Community Edition (Licensed per AGPL 3.0) can be installed two ways: with [Docker Compose](#installation-via-docker-compose), or with the [Helm chart](#installation-via-helm-chart) on Kubernetes.

The Helm chart is the recommended option for production. Docker Compose is the quickest way to get an instance running on a single host, and suits evaluations, demos and smaller self-hosted deployments.

## Installation Via Docker Compose
Time it takes: 5 minutes.

The compose stack runs wherever Docker does - your laptop, a VM, or a server your team reaches at its own domain. The walkthrough below brings it up on localhost first because that needs no configuration at all; deploying on a remote host or domain is a couple of settings on top that are described [below](#deploying-on-a-remote-host-or-domain).

#### Pre-requisites
You need an operational Docker engine with Docker Compose version 2.24.0 or newer.

That is all. ReARM stores BOM files and other artifacts in [OCI](https://opencontainers.org/) compatible storage, and the compose stack ships with a bundled [zot](https://zotregistry.dev) registry that is enabled by default - so no external registry, and no credentials of your own, are required to get started. The registry runs inside the stack and is not published on a host port.

If you would rather keep artifacts in a registry you already run, see [using an external OCI registry](/installation/#optional-using-an-external-oci-registry) below.

#### Recommended: a Dependency-Track instance
ReARM runs perfectly well without one - you can store and version BOMs, manage releases and track dependencies between them. What you do not get is SBOM analysis: vulnerability scanning and policy violations, including licensing policies, come either from [Dependency-Track](https://dependencytrack.org) or from VDR files imported from other sources - without any of these releases carry no findings.

Therefore, connecting Dependency-Track is highly recommended. If you already run an instance, see [Dependency-Track integration](/integrations/dtrack). If you do not, we publish a [Dependency-Track 5 Helm chart](/integrations/dtrackChart) that bundles PostgreSQL and proxies the API through the frontend. Alternatively, you can use Docker Compose installation, as described in Dependency-Track's own [Quick Start tutorial](https://dependencytrack.github.io/docs/next/tutorials/quickstart/). 

Note, that Dependency-Track installation and integration can be added at any time, before or after installing ReARM.

#### Prepare Installation
1. Clone ReARM git repository:
```
git clone https://github.com/relizaio/rearm.git
```
2. In your terminal, cd into compose directory under your git clone:
```
cd deploy/docker-compose
```

#### Start the docker compose stack
```bash
docker compose up -d
```

Open `http://localhost:8092` in your browser. No configuration file is needed for a localhost deployment: every setting has a working default.

#### The rebom encryption key {#rebom-encryption-key-compose}
rebom stores the integration API keys of the organizations (today the BEAR key) encrypted. The compose file generates its key: on its first start rebom writes a generated password and salt into the `rebom-encryption` volume and reuses them on every later start. Back that volume up and keep the copy apart from the database backups, in another store or another access scope (for example a secret manager): a database backup without the key cannot read the stored integration keys, and the key without a database backup is useless, while a backup set that holds both gives whoever obtains it the stored keys. `docker compose down -v` deletes the volume together with the database. To bring your own pair instead, put both `ENCRYPTION_PASSWORD` and `ENCRYPTION_SALT` in `rebom.env`, generated on the installation (for example `openssl rand -base64 32` and `openssl rand -hex 32`), never copied from a document; set both or neither, because rebom does not start with only one of them.

#### Deploying on a remote host or domain
Nothing about the compose stack is localhost-only. To serve it to other machines, point it at the host users will type in the browser and enable the TLS front.

ReARM's security settings require TLS for anything outside localhost: the login flow depends on browser APIs that are unavailable on a plain-http page, so login fails immediately without it. An origin on `localhost` or `127.0.0.1` counts as secure, which is why the deployment above needs no TLS.

The stack includes an optional TLS front for this. Copy the template and set the host:

```bash
cp .env.example .env
```

```
REARM_HOST=rearm.example.com     # what users type in the browser
REARM_PROTOCOL=https
REARM_TLS_HOST=rearm.example.com # bare host or IP, no port
REARM_ACME_EMAIL=you@example.com # omit for a self-signed certificate
COMPOSE_PROFILES=tls
KEYCLOAK_ADMIN_PASSWORD=...      # do not leave this at the default
```

With `REARM_ACME_EMAIL` set and ports 80/443 reachable from the internet, certificates come from Let's Encrypt; without it traefik serves a self-signed certificate, which is fine for an IP-based evaluation.

Set `REARM_HOST` before the stack first starts: the Keycloak realm is imported once, with the login URIs derived from it, so changing it later means either wiping the Keycloak volume (`docker compose down -v`, which destroys local users) or fixing the URIs by hand - see [Configuring login URIs](/installation/#configuring-login-uris).

#### Optional: using an external OCI registry
Skip this if you are happy with the bundled registry.

To store artifacts in your own registry, set the following in `.env`. `OCI_USE_PLAIN_HTTP=false` matters: the default of `true` suits only the in-network bundled registry and would otherwise send credentials in the clear.

```
OCI_REGISTRY_HOST=registry.example.com
OCI_REGISTRY_USERNAME=myusername
OCI_REGISTRY_TOKEN=mypassword
OCI_REGISTRY_NAMESPACE=my-namespace
OCI_USE_PLAIN_HTTP=false
OCI_BUNDLED_REGISTRY_REPLICAS=0
```

`OCI_REGISTRY_NAMESPACE` is the relative location inside the registry: for artifacts under `https://registry.example.com/my-namespace`, the host is `registry.example.com` and the namespace is `my-namespace`. `OCI_BUNDLED_REGISTRY_REPLICAS=0` stops the bundled registry from starting, since nothing will be using it.

`.env` is gitignored and carries credentials - keep it that way, and consider `chmod 600`. Earlier releases used separate `core.env` and `oci.env` files; those are still honoured for backward compatibility, but `.env` is the supported place for new installations. `rebom.env` is not one of them: it holds rebom's own settings, among them an own encryption pair ([above](#rebom-encryption-key-compose)); `.env` reaches rebom only through the variables the compose file maps for it. See [`.env.example`](https://github.com/relizaio/rearm/blob/main/deploy/docker-compose/.env.example) for every available setting.

Then proceed to the [create administrative user](/installation/#create-your-administrative-user-and-log-in) section.

## Installation Via Helm Chart
Time it takes: 5 minutes.
Pre-requisites: You need to have a running Kubernetes cluster.

As with the compose installation, a [Dependency-Track](https://dependencytrack.org) instance is highly recommended but not required - without one ReARM works, but releases carry no vulnerability or policy-violation findings. See [Dependency-Track integration](/integrations/dtrack) to connect an existing instance, or our [Dependency-Track 5 Helm chart](/integrations/dtrackChart) to deploy one alongside ReARM.

Note: below shows quick installation method and assumes stack running on http://rearm.localhost. For various options and hardening refer to the values file of ReARM helm chart in the [GitHub repository](https://github.com/relizaio/rearm).

The chart can restrict where the rebom pod may connect to; see [Egress Policy of the rebom Pod](./rebom-egress).

Create your local values file `rearm-values.yaml` specifying custom parameters, especially the hostname and where artifacts are stored.

As with the compose stack, the chart can run a bundled [zot](https://zotregistry.dev) registry in the cluster, so no external registry or credentials are needed. Unlike compose it is **off by default**, because switching it on for an existing installation would repoint it away from the registry it already uses. The two options are shown below - pick one.

##### Option A: bundled registry (no external storage needed)

```yaml
leHost: rearm.localhost
projectHost: rearm.localhost
projectProtocol: http

keycloak:
  strict_host: true
  issuer_uri: http://rearm.localhost

ociArtifactService:
  enabled: true
  bundledRegistry:
    enabled: true
    storage: 20Gi

rebom:
  backend:
    oci:
      enabled: "true"
      serviceHost: http://rearm-oci-artifact
      registryNamespace: rearm
```

With the bundled registry, `registryNamespace` is a plain repository prefix such as `rearm`. A registry password is generated on first install and preserved across upgrades, so artifacts stay reachable; the credentials Secret and the registry volume both survive `helm uninstall`, since the stored artifacts outlive the release.

##### Option B: external OCI registry

Here `registryNamespace` is the relative location inside your registry: for artifacts under `https://registry.example.com/my-namespace`, the registry host is `registry.example.com` and the namespace is `my-namespace`.

```yaml
leHost: rearm.localhost
projectHost: rearm.localhost
projectProtocol: http

keycloak:
  strict_host: true
  issuer_uri: http://rearm.localhost

ociArtifactService:
  enabled: true
  registryHost: registry.example.com
  registryUser: registry_user
  registryToken: registry_token

rebom:
  backend:
    oci:
      enabled: "true"
      serviceHost: http://rearm-oci-artifact
      registryHost: registry.example.com
      registryNamespace: my-namespace
```

Note that there are other ways to set up the secrets in a more secure way, but we discuss the simplest approach here. In any case, make sure not to check in any secrets to a source code repository.

#### Installing the chart
Once your values file is ready, run the following command to install the helm chart:

```bash
helm upgrade --install --create-namespace -n rearm -f rearm-values.yaml rearm oci://registry.relizahub.com/library/rearm
```

Unless you are deploying on the chart's default host, set the login URIs next - see [Configuring login URIs](/installation/#configuring-login-uris). Then proceed to creating your Administrative User.

#### The rebom encryption key {#rebom-encryption-key-helm}
rebom stores the integration API keys of the organizations (today the BEAR key) encrypted. The chart generates its key: on the first install it creates the Secret `<release>-rebom-encryption` (here `rearm-rebom-encryption`) with a generated password and salt, mounts it into rebom, and keeps it on every upgrade and on `helm uninstall`. Back the Secret up (`kubectl -n rearm get secret rearm-rebom-encryption -o yaml`) and keep the copy apart from the database backups, in another store or another access scope (for example a secret manager): a database backup without the key cannot read the stored integration keys, and the key without a database backup is useless, while a backup set that holds both gives whoever obtains it the stored keys. To bring your own pair instead, put both `ENCRYPTION_PASSWORD` and `ENCRYPTION_SALT` into the secret named by `rebom.backend.rebomPropsSecretName`, generated on the installation (for example `openssl rand -base64 32` and `openssl rand -hex 32`), never copied from a document; set both or neither, because rebom does not start with only one of them. If you render the chart with `helm template` (Argo CD and other GitOps tools), set `rebom.backend.encryption.generate=false` and bring your own pair: the chart cannot read the existing Secret there and would generate a new pair on every render. The chart README's section "Encryption key of rebom" has the details.


## Keycloak Admin Credentials
Time it takes: 2 minutes.
Applies to: every installation.

ReARM delegates user management to Keycloak, whose admin console is served at your ReARM URI with the `/kauth/` suffix. Reliza ships `admin / admin` so that a first evaluation works out of the box.

Keep those defaults only where nothing else can reach the deployment - a localhost evaluation on your own machine. Anywhere else, change them: the console is reachable wherever the deployment is, and whoever reaches it controls the identity provider that guards every ReARM account.

Set them before the first start. They are bootstrapped once, so editing the configuration afterwards has no effect:

- **Compose**: `KEYCLOAK_ADMIN_USER` and `KEYCLOAK_ADMIN_PASSWORD` in `.env`
- **Helm**: `keycloak.secrets.adminpassword` in your values file

If the deployment is already running, change the password from the console instead: log in, and in the `master` realm go to `Users` -> `admin` -> `Credentials` -> `Reset password`.

### Rotating after the first login

Whatever you configure above is bootstrap material, and it stays readable where you put it - in `.env` on the compose host, or in your values file and the Kubernetes Secret the chart renders from it, which is base64-encoded rather than encrypted. Anyone with the file, the repository it is committed to, or read access to Secrets in the namespace can recover it, and `docker inspect` will show it on a compose host.

So for anything beyond a localhost evaluation we strongly recommend logging in once and rotating the password from the console, in the `master` realm: `Users` -> `admin` -> `Credentials` -> `Reset password`. That leaves the live credential somewhere the configuration never recorded it. Nothing enforces this, so it is worth doing while the installation is still fresh in mind.

If you would rather not hold the bootstrap value in plain text at all, the Helm chart can take it as a SealedSecret instead - set `keycloak.create_secret_in_chart` to `sealed` and supply kubeseal ciphertext, or to `none` and provision the Secret yourself.

## Configuring Login URIs
Time it takes: 2 minutes.
Applies to: every Helm installation, and Docker Compose deployments whose `REARM_HOST` changed after first boot.

Keycloak only redirects back to URIs its `login-app` client already knows. If those do not match the address users type in the browser, login fails with an invalid redirect error instead of returning to ReARM.

**Docker Compose** does this for you. The realm is imported with the URIs rewritten to your `REARM_PROTOCOL` and `REARM_HOST` on first boot, so nothing is needed provided those were set before the stack first started. They are seeded only once, so if you change `REARM_HOST` afterwards you must either wipe the Keycloak volume (`docker compose down -v`, which also destroys local users) or apply the manual steps below.

**Helm** does not rewrite them, so this step is always required. The chart ships a placeholder host, which will not be the one your users type.

To set them by hand:

1. Navigate to the Keycloak login path at your ReARM URI with the `/kauth/` suffix - for example `https://rearm.example.com/kauth`.
2. Log in with your [Keycloak admin credentials](/installation/#keycloak-admin-credentials). This section applies to deployments that are not on localhost, so if they are still `admin / admin`, change them.
3. In the upper left of the screen, switch realm from Keycloak to Reliza.
4. Go to the `Clients` menu and click the `login-app` client. Add your user-facing URI to `Valid redirect URIs` and `Valid post logout redirect URIs` as a pattern - for example `https://rearm.example.com/*` - and to `Web origins` as a bare origin with no path - for example `https://rearm.example.com`. You may remove the existing preset defaults.

A web origin is compared literally against the browser's `Origin` header, which never carries a path, so an entry such as `https://rearm.example.com/*` matches nothing. The symptom is a blank page right after a successful Keycloak login, with the token request answered 403 in the browser console. On Helm, fix it by setting `Web origins` as described in step 4. Docker Compose installs whose realm was imported from a `rearm-keycloak` image built before the fix have this problem out of the box; the fix is in the [Docker Compose README](https://github.com/relizaio/rearm/tree/main/deploy/docker-compose#blank-page-after-login).

## Create Your Administrative User and Log In
Time it takes: 5 minutes.
Pre-requisites: Installed ReARM via Docker Compose or a Helm chart.

User management is done via Keycloak. To create your first user, navigate to the Keycloak login path at your ReARM URI with `/kauth/` suffix. In example, for the base local docker compose installation this would be `http://localhost:8092/kauth/` .

Log in with your [Keycloak admin credentials](/installation/#keycloak-admin-credentials). If this deployment is reachable by anyone other than you and they are still `admin / admin`, change them before going further.

In the upper left part of the screen, switch realm from Keycloak to Reliza. Click on `Users`, then `Add user`. Set `Email verified` to on, enter your email and optionally First and Last Name and click 'Create'.

Then click on `Credentials` tab and click `Set password`. Enter your desired password and set `Temporary` to `Off`, then click 'Save'.

Your user is now created. Sign out of Keycloak by clicking on `admin` user name in the top right and selecting `Sign out`. Then navigate to the home URI of your ReARM installation - default for docker compose is `http://localhost:8092` .

From there, sign in with the new user account you just created. On the first sign in the system will prompt you to perform unseal procedure. For this enter unseal secret from the ReARM application settings. The default provided by Reliza and used by Docker Compose installation is `r3liza`. The Helm chart installation will generate random secret on installation.

To obtain it, use command shown in the status section of the Helm chart installation. Sample command for `rearm` namespace is

```
echo $(kubectl get secret --namespace rearm system-secret -o jsonpath="{.data.systemSecret}" | base64 --decode)
```

Note, if you're getting repeated error, try restarting (deleting) `rearm-backend` pod and then retry the unseal process.

Once you sign in and unseal the system, your user will automatically become the system administrator and the admin of the pre-created organization.

## Upgrading

Before you upgrade an installation of 26.10.52 or earlier, or one that ran a build of the main branch, run the read-only checks in [Upgrading to the release after 26.10.52](../workflows/exporting-compliance-artifacts#who-may-upload-a-new-version-of-an-sbom), at the end of that subsection. One of them is for every installation: this release's backend does not start while an agent task board has two tasks with the same number.

Before you upgrade ReARM Pro to the release that introduces components of kind Document, read [Breaking change: compliance document values](../workflows/threat-models#breaking-change-compliance-document-values): the value of a Compliance document identifier must then be one of 21 listed values, and stored values are not converted.

### Upgrading to the release with Property Patterns {#property-patterns-2026-12}

This applies to installations upgrading to the release that first carries [Property Patterns](../workflows/bundling#property-patterns). Back up the ReARM database before upgrading: restoring that backup is the only way back to an older release (see Rollback below). One database migration comes with Property Patterns and runs on its own at start: it adds the table `property_sets` and changes no existing data. In ReARM Pro the same release also carries the [FDA premarket workflow changes](#fda-premarket-workflow-2026-12) and the [URL credential and own-root changes](#url-credentials-own-roots-2026-12), with four database migrations of their own, so five in all: work through their steps too; one backup serves all of them. Property Patterns add no other step to take by hand.

Rollback: do not roll back below this release once it has run. If a rollback cannot be avoided, restore the database backup taken before the upgrade; that loses everything written since the upgrade. In ReARM Pro this is also the rule of the Rollback step of the [FDA premarket workflow changes](#fda-premarket-workflow-2026-12), and the effects listed there apply too. Running an older version over this release's data is not a supported rollback. If it is done anyway, Property Patterns add these effects and steps:

- Notifications. This release records a Feature set membership changed event each time the components that a Feature Set's auto-integrate places change: after a dependency pattern edit, an auto-integrate switch, or a repository property write or clear, also where no Property Pattern is used. An older version can read neither these events, nor a notification subscription that lists the event type, nor a team whose excluded notification types list it. An event still waiting to be sent stops the older version's notification delivery for every organization. An event already delivered makes the notification inbox pages and the delivery log that list it fail to load. A subscription that lists the type is left out of the subscription list, cannot be changed or deleted, and sends nothing for any of its event types; a team whose excluded notification types list it cannot be read. So, while this release still runs, remove Feature set membership changed from every notification subscription and from every team's excluded notification types. Then stop the backend and, before an older version starts, delete the events of that type with their deliveries and read marks, in one transaction:

```sql
BEGIN;
DELETE FROM rearm.notification_reads r
  USING rearm.notification_deliveries d, rearm.notification_outbox_events e
  WHERE r.delivery_uuid = d.uuid AND d.outbox_event_uuid = e.uuid
    AND e.event_type = 'FEATURE_SET_MEMBERSHIP_CHANGED';
DELETE FROM rearm.notification_deliveries d
  USING rearm.notification_outbox_events e
  WHERE d.outbox_event_uuid = e.uuid
    AND e.event_type = 'FEATURE_SET_MEMBERSHIP_CHANGED';
DELETE FROM rearm.notification_outbox_events
  WHERE event_type = 'FEATURE_SET_MEMBERSHIP_CHANGED';
COMMIT;
```

- Property Patterns. Before rolling back, write down the Property Patterns of your Feature Sets and delete them. While an older version runs, a Feature Set that still holds one matches nothing through it, and the older version's UI cannot load that Feature Set or its Product's list of Feature Sets, because the older version requires every pattern to have a text; other saves of that Feature Set write the pattern back without its conditions and accepted sources. After upgrading again, add the Property Patterns again. A pattern that was written back matches nothing, and its Feature Set cannot be saved until it is removed. The `property_sets` table and its rows are left alone.
- Repository properties. A `rearm syncgithubproperties` run against an older version writes nothing; the first run after upgrading again brings every registered repository's `ORG_SYNC` set up to date. `rearm setproperties` against an older version writes nothing and reports that the server does not support setting repository properties from CI; so do the `sync_custom_properties` step of the ReARM GitHub Actions initialize action and the ReARM Set Repository Properties task for Azure DevOps, which run it. The `CI_KEY` and `CI_FEDERATED` sets come back with each pipeline's next run after upgrading again.

### Upgrading to the release that gives rebom its own encryption key {#rebom-encryption-key}

rebom stores the integration API keys of the organizations (today the BEAR key) encrypted, with a key derived from `ENCRYPTION_PASSWORD` and `ENCRYPTION_SALT`. Before this release neither the Helm chart nor the compose file set them, and rebom then used a default password and salt that are written in its public repository: anyone with a copy of such an installation's rebom database could read the stored keys. From this release on the Helm chart (Secret `<release>-rebom-encryption`, value `rebom.backend.encryption.generate`, on by default) and the compose file (volume `rebom-encryption`) generate a key of the installation's own and give it to rebom through `ENCRYPTION_KEY_DIR`; see the rebom encryption key under [Docker Compose](#rebom-encryption-key-compose) and under [Helm](#rebom-encryption-key-helm), and back the key up apart from the database backups. This release adds no database migration.

1. **What happens on the first start.** rebom of this release re-encrypts the stored keys that are still under a public key with the installation's key, one row at a time, and logs one line `Encryption service: re-encrypted stored secrets: moved=<n>, current=<n>, unreadable=<n>, changed meanwhile=<n>`; on later starts the keys count as `current`. A stored key no key can read is left as it is, counted `unreadable` and logged with a warning: set that integration's key again. During a rolling update with more than one rebom replica, an older replica cannot read a key a new one has moved until it is replaced; that only delays enrichment of the organization, no data is lost.
2. **Before upgrading: set both or neither.** An installation that sets only one of `ENCRYPTION_PASSWORD` and `ENCRYPTION_SALT` (in the secret of `rebom.backend.rebomPropsSecretName`, in `rebom.env` or in the environment) must set both or remove both before upgrading: this release's rebom refuses to start with only one of them and names the missing variable. Before, it started on the default.
3. **Check whether the installation ran on a public key.** Look in the rebom log for an `error` or `warn` line containing `using default values` (for example `kubectl -n rearm logs deploy/rearm-rebom-backend | grep 'using default values'`, or `docker compose logs rebom-backend | grep 'using default values'`). An earlier rebom logged it, as a warning, when either variable was missing. This release also logs it for the example password and salt that rebom's README showed in earlier releases (`rebom-backend/README.md`, under "Set environment variables:"); an earlier rebom logged nothing for that pair, so before upgrading also compare the `ENCRYPTION_PASSWORD` and `ENCRYPTION_SALT` of the installation, wherever it sets them (the secret of `rebom.backend.rebomPropsSecretName`, `rebom.env` or the environment), with that example pair, without printing either value.
4. **An installation that uses the old README example pair** runs on a public key as well. Move off it in one of two ways; both re-encrypt the stored keys on the next start, with no `ENCRYPTION_OLD_PASSWORD` or `ENCRYPTION_OLD_SALT` needed:
   - set a new pair of your own (both variables, generated on the installation with `openssl rand -base64 32` and `openssl rand -hex 32`, never a copied value), or
   - where `ENCRYPTION_KEY_DIR` is set (the Helm chart with `rebom.backend.encryption.generate` on, or the compose file of this release), remove both variables, so that the generated key takes over.

   Do not remove the variables where `ENCRYPTION_KEY_DIR` is not set (generation off, installs rendered with `helm template`, a deployment of your own): rebom would then run on its shipped default, which is public as well. After the move the re-encryption line shows `moved` equal to the number of BEAR integrations and no `using default values` line follows. Step 5 applies to these installations too.
5. **If it ran on a public key, replace the BEAR key.** If the installation ran on a public key and a copy of the rebom database, or a backup of it, may have left the installation, treat the BEAR key as exposed: issue a new key with the BEAR provider and set it in ReARM. The move protects only database copies and dumps made after it that do not include the key; copies, backups and WAL or point-in-time archives from before the move still hold the stored keys under the public key, and only a new BEAR key helps there.
6. **Rollback.** An older rebom reads only `ENCRYPTION_PASSWORD` and `ENCRYPTION_SALT`, not `ENCRYPTION_KEY_DIR`. Before rolling rebom back, put the generated pair into those two variables, or set the BEAR key again after the rollback. The commands below print no value to the terminal.

   Helm, with the release and namespace `rearm`: when `rebom.backend.rebomPropsSecretName` is not set yet, create a secret and set the value to its name (`rearm-rebom-props` here):

   ```bash
   kubectl -n rearm create secret generic rearm-rebom-props \
     --from-literal=ENCRYPTION_PASSWORD="$(kubectl -n rearm get secret rearm-rebom-encryption -o jsonpath='{.data.password}' | base64 -d)" \
     --from-literal=ENCRYPTION_SALT="$(kubectl -n rearm get secret rearm-rebom-encryption -o jsonpath='{.data.salt}' | base64 -d)"
   ```

   When it is set already, add the two keys to that secret (replace `<props-secret>` with its name):

   ```bash
   kubectl -n rearm patch secret <props-secret> --type merge -p "{\"data\":{\"ENCRYPTION_PASSWORD\":\"$(kubectl -n rearm get secret rearm-rebom-encryption -o jsonpath='{.data.password}')\",\"ENCRYPTION_SALT\":\"$(kubectl -n rearm get secret rearm-rebom-encryption -o jsonpath='{.data.salt}')\"}}"
   ```

   Docker Compose, from the directory of `docker-compose.yml`, while the rebom of this release still runs:

   ```bash
   umask 077
   docker compose exec -T rebom-backend sh -c 'printf "ENCRYPTION_PASSWORD=%s\nENCRYPTION_SALT=%s\n" "$(cat /var/lib/rebom/encryption/password)" "$(cat /var/lib/rebom/encryption/salt)"' >> rebom.env
   ```
7. **Helm installs rendered with `helm template`** (Argo CD and other GitOps tools): set `rebom.backend.encryption.generate=false` and provide both variables through the secret of `rebom.backend.rebomPropsSecretName`, or the generated pair changes on every sync and the stored keys can no longer be read.

### Upgrading to the release with wider URL credential removal and own SBOM roots {#url-credentials-own-roots-2026-12}

This applies to ReARM Pro installations upgrading to the release that first carries the wider removal of URL credentials where values come in and on the way out, and own SBOM roots. The same release also carries the [FDA premarket workflow changes](#fda-premarket-workflow-2026-12): work through those steps too; one backup and one rebuild of each open package draft serve both. Work through these steps in order.

1. **Back up first.** Before upgrading, take a backup of the ReARM database and of the Rebom database at the same point. Restoring this backup is the only way back to an older release (step 10).
2. **Deploy order.** Deploy rebom first and let it start, then the backend, then the UI. Do not deploy them all at once: the backend sends rebom requests an older rebom refuses, and until rebom is updated, merged SBOMs fail, a release that shares an uploaded SBOM keeps its previous main component, and the processed download of a shared SBOM answers an error.
3. **Database and first start.** Two of the release's five database migrations come with these changes and run on their own at start (two more are in step 3 of the [FDA premarket workflow changes](#fda-premarket-workflow-2026-12), and one comes with [Property Patterns](#property-patterns-2026-12)). One adds a column and an index to `release_artifact_index`. Both queue an SBOM reconcile of each release that shares an uploaded SBOM file with another release; the backend then works through the queue in the background, and until a release's turn its SBOM reads reconcile-pending, as for any queued reconcile. On a test installation, about 800 queued releases took about 18 minutes, with a noticeable load on the backend and rebom. Every stored merged release SBOM is rebuilt once at its next read or export.
4. **Logs.** URL user names, passwords and tokens are now removed from ReARM log lines by a rewrite step in the shipped log4j2 files (`log4j2-json.xml`, `log4j2-plain.xml`). A deployment that mounts its own log4j2 file does not get it: add the `CredentialRewrite` appender, and `packages="io.reliza.common"` on `Configuration`, to your file.
5. **Data stored before.** This release does not change data stored before it. A user name, password or token stored in a URL before this release stays in the stored value; ReARM removes it where it writes such a value into the outputs listed in step 8, and still matches such a value to the same value stored without the login. You may notice: a component whose stored oci package URL carries a login can block Finalize at the support check when two stored copies of it carry different logins or the login is outside a qualifier; Dependency-Track receives such a stored package URL as stored, with its login; and SBOM copies, VDR snapshots, review reasons and risk file references stored before are shown and downloaded as stored. To take such a login out of use, change or revoke it where it was issued.
6. **Open package drafts.** After step 3, rebuild every open FDA premarket draft once before Confirm or Finalize; until then Confirm and Finalize show Rebuild first. Finalized versions are not changed. If a finalized package of a release that shares an SBOM file with another release names another release's main component in its SBOM, its safety view or its Component hash line, finalize a new version. After the rebuild, 'changed since' can report an overlay supplier once as newly applied when the previous Final held a URL login in it and marked it not applied; that is not a change of data.
7. **TEA.** TEA no longer serves an uploaded file published before in which ReARM finds a URL login, or an SBOM, VDR, VEX, safety context, attestation or code scanning file it cannot read as JSON or XML. Upload the file again without the login and publish again; until then the next publish skips it (`SKIPPED_RAW_CREDENTIAL`, `SKIPPED_RAW_UNREADABLE`).
8. **Other changes you may notice.**
   - URL credentials where values come in: from this release on, a user name, password or token in the repository_url, download_url or vcs_url of a package URL, or in a TEI identifier, is removed where it comes in: identifiers typed on components, releases, deliverables, devices and shipped products, uploaded SBOMs (rebom's processed copy and its metadata), the findings read from uploaded VDR and BOV files, safety context imports, device events, review reasons and risk file references. A risk file reference with a login in its URL is now accepted and stored without the login, where it was refused before.
   - URL credentials on the way out: ReARM removes the user name, password or token before the host in the URLs it writes into its outputs: the PURL and TEI identifiers TEA publishes and the CLE carries, SBOM, OBOM, CSV and Excel exports, the VDR, CycloneDX VEX and OpenVEX exports by API, the VDR snapshots release actions store, the FDA premarket package documents and the record of review, notification payloads, the download links TEA publishes and redirects to, and log lines. In free text only a URL that starts with a scheme (such as https://) is edited, and the rest of the text is kept. TEA and the raw artifacts part of an FDA premarket package leave out an uploaded file in which ReARM finds a URL login, and an SBOM, VDR, VEX, safety context, attestation or code scanning file it cannot read; a login inside a compressed or encoded file, such as a PDF, is not found.
   - Every text value of an uploaded SBOM, and every part of a package URL: in a URL that starts with a scheme, wherever it stands in a text value of an uploaded SBOM or in any part of a package URL (any qualifier, the part before the qualifiers and the part after #), a user name with a password is removed, and so is a user name or token alone except in the SSH-family schemes. Kept: a user name alone in an SSH-family URL and the git@host:org/repo form of vcs_url, a login without a scheme outside the repository_url, download_url and vcs_url qualifiers, a URL written percent-encoded outside them, a URL whose user name or password holds a raw & after the first ? (the & ends the qualifier), and each uploaded file as uploaded (record entries RO-17, RO-18, RO-19 and RO-23).
   - SPDX uploads: an SPDX upload is converted to CycloneDX after the removal is applied to every text of the uploaded document. Removed before conversion: the login of a URL with a scheme, and the login of a scheme-less repository_url, download_url or vcs_url qualifier value, except as kept below. Kept, and so still able to reach fields the converter derives from the document (such as a component's group and name): a scheme-less login in any other purl qualifier or in free text, a user name alone in an SSH-family URL or in the scp form of a vcs_url, a URL written percent-encoded (such as https%3A%2F%2F) outside those three qualifiers, and a URL whose user name or password holds a raw & after the first ? (the & ends the qualifier, so the URL is read only up to it). The retained SPDX file is kept as uploaded (record entry RO-25).
   - Value snapshot: the value snapshot of an FDA premarket package (`internal/`) writes the support justification, the overlay supplier, licence and description, the hash explanation and the registry fields with the login of a URL removed, and 'changed since' compares and shows both versions that way (record entry RO-21).
   - Safety view version 2: FDA premarket packages write the safety view with `safetyViewVersion` 2: the own-component counts and the own-entry flag of the Safety Context tab are added (record entry RO-16).
   - Manufacturer safety class: FDA premarket packages hold the manufacturer-assigned safety class current at the build in a file under internal/ whose name ends in safety-class.json (record entry RO-24).
   - Shared SBOM files: a release that shares an uploaded SBOM file with another release, and an SPDX file uploaded in more than one place, now read with each release's own main component in the release SBOM, the safety view, the Safety impact report, the SBOM component list and graph, the accept dialog's component picker and the artifact download (record entries RO-20, RO-22 and RO-26).
   - Device support window: the device support window of an artifact download and an artifact score comes only from releases whose component the caller may download from; a releaseUuid of any other release is ignored.
   - Dependency-Track keys: a wrong Dependency-Track API key is now reported on the integration card ("Key refused") and on Synchronize instead of reading Active, and the release page's scan pills read "Scan blocked" with the refusal and what an organization admin does about it. Existing integrations with a refused key show it at once on Synchronize, on the next scan that submits or reads results, and otherwise after the daily Dependency-Track resync (03:15 server time).
9. **API and CLI changes.**
   - Medical device setup as code: CATALOG entries of `applyCatalogProgrammatic` and `exportCatalogProgrammatic` gain an optional `medicalDevice` block (see the programmatic schema). The block needs device class Medical untracked or Medical tracked; its FDA parts need RESOURCE ADMIN on the organization, and on the product for the product's FDA premarket answer and SBOM recipe, and an entry with a part outside the key's permissions is refused whole. rearm-cli adds `rearm catalog apply`, `rearm catalog export`, `rearm medicaldevice set`, `rearm spec schema --kind CATALOG` (prints the JSON Schema of a CATALOG file for your editor) and medical device flags on `createcomponent`.
   - Stricter files: rearm-cli and other clients built on the new rearm-client-go refuse a CATALOG file with a key the CATALOG input does not have, naming the key, where they used to drop it. `rearm addrelease --gudid-record` with an unknown key or a wrong type stops with `Error parsing --gudid-record JSON` before the release is built.
   - New output enum constants a strict client switch may meet: `PackagePart` `MANUFACTURER_SAFETY_CLASS`; TEA publish statuses `SKIPPED_RAW_CREDENTIAL`, `SKIPPED_RAW_UNREADABLE`. The new `dependencyTrackKeyState` query and the scan status field `dependencyTrackKey` name the refused call with the enum `DependencyTrackKeyCall` (`KEY_CHECK`, `SUBMIT`, `INGEST`, `FINDINGS_RESYNC`).
10. **Rollback.** Do not roll back below this release once it has run: an older build cannot load packages holding the manufacturer safety class part. Roll back the backend before rebom. Export the affected packages (Final zips) first and never delete them to make a rollback work.

### Upgrading to the release with the Safety impact report {#safety-impact-report-2026-12}

This applies to installations upgrading to the release that first carries the Safety impact report. The Safety impact report adds no step by hand and no database migration of its own. The release that first carries it also carries the [FDA premarket workflow changes](#fda-premarket-workflow-2026-12), the [URL credential and own-root changes](#url-credentials-own-roots-2026-12) and [Property Patterns](#property-patterns-2026-12): follow the steps of all three, which include five database migrations in all. Deploy the backend before the UI, or both together. In ReARM Pro, a release now has a [Safety impact report](../workflows/safety-context#safety-impact-report); each JSON download of it is recorded in the Download Log. Do not roll back below this release once such a download has been made: an older version cannot show the Download Log of that organization.

### Upgrading to the release with the FDA premarket workflow changes {#fda-premarket-workflow-2026-12}

This applies to ReARM Pro installations upgrading to the release that first carries the FDA premarket workflow changes. Work through these steps in order.

1. **Back up first.** Before upgrading, take a backup of the ReARM database, and of the Rebom database with it so both can be restored to the same point. Restoring that backup is the only way back to an older release (see Rollback below).
2. **Deploy order.** Deploy rebom first and let it start, then the backend, then the UI; do not deploy them all at once (step 2 of [the URL credential and own-root changes](#url-credentials-own-roots-2026-12) says why). Do not run this release's UI against an older backend. An older rebom fails CSV and Excel exports of an organization that has components classified Dev, and a licence expression set in ReARM prints as an empty cell. With an older backend, the new UI's reads fail. An older UI hides the FDA half of Medical device setup until the new UI is deployed.
3. **Database and first start.** Five database migrations run on their own at start. Two of them come with these changes and change no data. One adds five new tables. The other builds two indexes on existing tables, `sbom_components_org_lower_name_idx` on `sbom_components` and `submission_acts_org_kind` on `submission_acts`. While it runs, reads go on, writes to `sbom_components` wait until it ends, and inserts into `submission_acts` wait for their own short build; its time grows with the size of `sbom_components`. An installation that cannot afford the pause can build the two indexes by hand before upgrading with the statements below; the migration then keeps a valid index of the same name. An index left invalid by a failed or cancelled build is dropped and built again at start, and then reads of that table wait too, so drop such a leftover by hand before upgrading. Two more change data: see step 3 of [the URL credential and own-root changes](#url-credentials-own-roots-2026-12). The fifth comes with [Property Patterns](#property-patterns-2026-12): it adds the table `property_sets` and changes no existing data.

   ```sql
   CREATE INDEX CONCURRENTLY IF NOT EXISTS sbom_components_org_lower_name_idx
       ON rearm.sbom_components (org, (lower(record_data->>'name')))
       WHERE octet_length(record_data->>'name') <= 512;
   CREATE INDEX CONCURRENTLY IF NOT EXISTS submission_acts_org_kind
       ON rearm.submission_acts (org, kind);
   ```

   Each time a backend process starts, it runs one background re-link pass soon after start. The first pass after this upgrade can change existing data: a component that lost a level of support or a supplier, licence or description set by a person, when ReARM earlier corrected how it identifies that component, gets it back on the corrected component where the pass can match the two safely, and SBOM exports show those values from then on; what it cannot re-link it reports (below). Later passes re-check and normally change nothing. The pass needs no action and cannot be switched off. Its time grows with the number of such components and the size of each organization's component list; on a large installation it can take a long time, and the other background jobs of the same scheduler cycle (SBOM processing, vulnerability scan updates) wait until it ends. It is safe to restart the backend while it runs: what it finished is kept and the next start continues. It writes no log line when it starts or ends. Among its log lines: an error that starts with `canonical re-link one-off run failed` when one organization or component fails, and a warning that starts with `canonical re-link detector:` when something it could not re-link remains.
4. **Package registry hash lookups** are new and off, and need nothing to stay off. The backend checks the registry hash settings at start even while the lookups are off, and a setting it cannot accept stops the start and names the setting. For the Helm value `registryHashes.enabled`, `RELIZAPROP_REGISTRYHASHES_ENABLED`, egress and mirror URLs, see [Hashes from package registries](../workflows/regulatory-packages#hashes-from-package-registries).
5. **Open package drafts.** Rebuild every open FDA premarket draft once before Confirm or Finalize. Until then Confirm and Finalize show Rebuild first and the draft lists the change "ReARM changed the documents of this package kind"; return a draft awaiting confirmation to draft first. The rebuild writes the package files with the changes listed in the next step. The readiness rows for reconfirmed conclusions (rule set 8), controls and update plans (rule set 9) and an analysable SBOM with a scan (rule set 10) refuse Confirm and Finalize from this release on; the uncontrolled risk row lists findings and does not refuse. Finalized versions are not changed. See [Switching FDA premarket on (preview)](../workflows/regulatory-packages#switching-fda-premarket-on-preview).
6. **Other changes you may notice.**
   - Assessment fields by state: the Vulnerability assessment summary, VDR and VEX of a package print a risk level and controls only for an exploitable or resolved finding, and a discovery method for any finding but one in triage.
   - Missing hashes: the missing hashes count and list of a release SBOM, in the UI and the API, no longer include the release itself (the SBOM's metadata.component), so they match the Component hash check; justifying the release's own entry through the API is refused with an error that says so. A justification of it saved earlier is kept and can be cleared.
   - Hidden characters in e-mail addresses: ReARM now refuses an e-mail address that contains an invisible, space or text-direction character when you invite a user, finish signing up, save an email notification channel, or save a client or site contact email. Addresses already saved are kept. The Org Settings user and invitation lists, the email channel list and the client and site contact lines show such characters as [U+XXXX].
   - Mail log lines: ReARM no longer writes e-mail addresses into its mail error log lines. An address appears as a short hash and its domain, for example [7dcd3a39]@example.com; to find the lines of a known address, take the first 8 characters of the SHA-256 of the address in lower case. Database constraint errors in the ReARM log no longer include the conflicting values.
   - While drafting: the submission Timeline shows a "While drafting" line that counts the work saved while each draft was open; it is not part of the record of review.
   - Flat SBOMs: a JSON release SBOM export with structure Flat (the default), the aggregate SBOM on TEA and the SBOM of a regulatory package made with structure Flat list every component at the top level of components: a component that an SBOM nested inside another is listed right after it, the dependency graph names it under the component that held it, and that component records which names ReARM added (reliza:export:containmentDependsOn). A tool that read nesting from the SBOM reads it from dependencies instead. The release's own parts stay under metadata.component; Hierarchical SBOMs are unchanged. A TEA release gets a new collection version, with new revisions of its aggregate SBOM and VEX, at its next publish when its SBOM had nested components. Merged release SBOMs no longer lose the components nested in a component that two SBOMs both list (record entry RO-10).
   - CSV and Excel columns: CSV and Excel exports list every component, nested ones included, with a new seventh and last column, contained in. A tool that reads them by column position or count must accept it.
   - SBOM methods statement: it names the components left out of the package SBOM beside each count of development tools and of components with scope optional or excluded, each once as name and version (record entry RO-4), and each development tool left out of the package SBOM on which the release's vulnerability analysis reported a finding, with the finding and the state of its assessment (record entry RO-6).
   - Value changes: the record of review and a Final version's change summary count value changes: supplier, licence, description and classification values ReARM applied that differ from the previous version. The draft card's value changes number counts the same, and the full list is under Values from ReARM. Rebuild a draft built before the upgrade if its Final version should carry the count. Validators: read change record entry RO-5.
   - Classifications that cannot be read: if ReARM cannot read or apply your organization's component classifications, SBOM exports and package drafts are still made, and components classified Dev are listed in them. An export that was not asked to include those components says so: a JSON export carries the property reliza:export:devClassificationUnavailable and an Excel export has a line on its About sheet. An export that was asked to include them, a CSV export and a score do not say so, although the suppliers, licences and descriptions set in ReARM can be missing there too. A draft built that way shows a warning and cannot be finalized until a rebuild can read and apply the classifications, and a TEA publication is refused; publish again (record entry RO-7).
   - Safety view and Safety impact report in packages: FDA premarket packages carry the release's safety view in a file under internal/ whose name ends in safety-view.json: the safety levels shown on the release's Safety Context tab when the version was built and finalized, for the whole organization, without who uploaded or accepted a level, comments, source documents, superseded levels or the manufacturer-assigned safety class. They also carry the release's Safety impact report in a file under internal/ whose name ends in safety-impact-report.json: the report as ReARM worked it out when the version was built and finalized, for the whole organization, naming the people who recorded residual risk conclusions, without the manufacturer-assigned safety class, comments or source documents. It is a record for reading.
   - User names and passwords in package URLs: in a repository_url, download_url or vcs_url that starts with a scheme (such as https://), a user name with a password (user:password@) is removed, and so is a user name or token alone (token@) except in an SSH-family URL, such as git@ in a git+ssh URL; a login in such a value without a scheme is removed too. This applies to the package URLs in the vulnerability assessment summary, the safety view, the Safety impact report, the VDR, the VEX and the record of review of FDA premarket packages; to the release's own package URL at the root of a merged release SBOM (the SBOM export, the aggregate SBOM on TEA and the SBOM of a regulatory package), and so to the link from a package's VDR and VEX to that root; and to the release identifiers in internal/manifest.json. The same release removes such logins from its other outputs and where values come in, leaves data stored before as it is, and lists what it keeps: see [the URL credential and own-root changes](#url-credentials-own-roots-2026-12).
7. **API changes.** The new queries and mutations are in the user schema, for signed-in sessions. For API keys and rearm-cli, the programmatic schema gains the `includeDevClassifiedComponents` argument of the SBOM export and score, and the SBOM export and score default and the VEX upload changes below apply.
   - Medical device setup: `MedicalDeviceSetupInput.fdaSbomProfile` is now `sbomRecipe`, `MedicalDeviceSetupStatus.fdaProfile` is now `recipeStatus`, enum `MedicalDeviceProfileStatus` is now `MedicalDeviceRecipeStatus`, step `ORG_FDA_PROFILE` is removed.
   - Supplier sweep: `bulkSetSbomComponentSupplierBySelector` without `releaseUuid` is refused with `a supplier sweep needs releaseUuid: an organization-wide supplier is set by a SUPPLIER overlay rule (createSbomOverlayRule, or Organization Settings > SBOM Rules)`. Sweeps scoped to a release are unchanged. An organization-wide supplier is set by a SUPPLIER overlay rule, which only fills an empty supplier.
   - Permissions: setting an API key's permissions (`setPermissionsOnFreeformApiKey`) without the `permissions` list is refused with `permissions: required`, because the list replaces every grant of the key; before, the call failed with an error. External (TEA) keys are unchanged: a left-out list still removes their grants. The permission-writing mutations refuse a null entry, a missing scope, type or object, and an organization grant whose object is not the organization. The refusal names the entry, for example `permissions[0].scope: required` and `permissions[0].object: must be the organization`. `updateUserPermissions` without `permissionType` keeps the member's organization-wide level.
   - Invitations and unknown objects: `inviteUser` saves the invitation first; when the email to the invitee cannot be built or is not confirmed as sent, the call returns the error "The invitation was saved, but the email to the invitee could not be confirmed as sent. The pending invitation stays usable until it expires: check the email settings and send the invitation again, or cancel it." and the invitation stays pending (with email sending not set up, nothing changes; with SMTP or SendGrid set up wrongly, an invitation that used to look sent now shows this error). An invitee address that is not accepted returns "Valid email address required, such as name@example.com; the domain must end in a public top-level domain (.local and .test are not accepted)" instead of an internal error. `adminOrganization`, `inviteUser`, `cancelInvite`, `updateUserPermissions` and `updateUserGroup` answer an organization or user group id that does not exist with "Not authorized", and a global administrator with "Organization not found" or "User group not found".
   - Residual risk conclusions: `createVulnAnalysis` and `updateVulnAnalysis` refuse an acceptability, rationale, risk file reference or update plan sent on an organization-wide or resource group analysis, with "A residual risk conclusion or update plan cannot be recorded on an organization-wide or resource group assessment; record it on the release, branch or component, or withdraw it."; a conclusion already stored there is kept. With the acceptability Not acceptable, an update plan other than out of cycle is refused with "An uncontrolled residual risk needs an out-of-cycle update.", and Not acceptable sent without an update plan stores out of cycle (`patchDisposition` `OUT_OF_CYCLE`).
   - SBOM exports and scores: `releaseSbomExport`, `releaseSbomScore`, `releaseSbomExportProgrammatic`, `releaseSbomScoreProgrammatic` and rearm-cli `exportreleasebom`/`scorereleasebom` leave out components classified Dev unless `includeDevClassifiedComponents` is true (rearm-cli `--includedevclassified`). Components classified Dev are out of the SBOM of TEA publications and FDA packages whatever the request asks; the VDR (also a package's VDR part) and the single-artifact download list them. If ReARM cannot read or apply the classifications, nothing is left out and the server logs an error: a JSON export that was not asked to include these components then carries the property reliza:export:devClassificationUnavailable (one that was asked to include them carries no such record), a TEA publication is refused, and an FDA package draft built that way cannot be finalized until a rebuild can read and apply them.
   - VEX uploads, on `addArtifactManual`, `addArtifactProgrammatic` and `rearm addartifact`: a Not affected statement without a justification, in an organization that requires one, is staged for review; a statement that would change a finding concluded Not acceptable (uncontrolled risk), or would answer for one, is staged for review instead of applied; a statement whose details, recommendation or workaround is over 20000 characters or holds a control or invisible formatting character is refused and counted as errored; a CycloneDX VEX with an entry ReARM cannot read imports the other entries and reports that one. Accepting a staged proposal applies the same justification and text checks. `rearm addartifact` with VEX or safety context artifacts exits 0 when each of them imported at least one statement (a statement staged for review counts), 3 when one of them imported nothing, for example because every statement in it was refused, unless `--allow-import-failure` is given, and 1 when the upload itself failed. The exit codes are not new; a file whose every statement is now refused moves a job from 0 to 3.
   - Uploads without storage: `addArtifactManual` with a file and no `storedIn` stores the file in ReARM.
   - Export contents: a supplier, licence or description a person set replaces the uploaded value in merged release SBOM exports in CycloneDX JSON, TEA publications, VDRs and the CycloneDX VEX export; CSV and Excel exports have no supplier or description column, so of these three only a licence a person set replaces the uploaded one there. A single-artifact download is the uploaded file as it is. VDR and VEX exports carry the CVSS ratings ReARM holds for a finding (score, vector and source); a planned update prints as "Planned update (not yet in place)". In a CSV export, a cell that starts with `=`, `+`, `-`, `@`, a tab or a carriage return is written with a leading `'`, so a spreadsheet does not read it as a formula (a scoped group such as `@angular` is written `'@angular`, a version such as `-1` is written `'-1`), and a cell that holds a carriage return is quoted; the header row and Excel exports are unchanged.
   - New output enum constants a strict client switch may meet: `ImportDemotionReason` `UNCONTROLLED_RISK_CONFLICT`, `PERSON_DECISION_REQUIRED`, `JUSTIFICATION_REQUIRED`; `SubmissionActKind` `CHANGE_DRAFT_REASON`, `CHANGE_DRAFT_DOCUMENTATION_LEVEL`; `OverlayRuleField` `CLASSIFICATION`; `PackagePart` `METHODS_STATEMENT`, `OVERLAY_SNAPSHOT`, `SAFETY_VIEW`, `SAFETY_IMPACT_REPORT`, `MANUFACTURER_SAFETY_CLASS`.
   - Authorization: This release adds no permission function, permission scope, permission type or API key type. Its new queries and mutations need a signed-in session (an API key cannot call them) and use the existing permissions: the FDA check of a release needs Artifact Download read on the release; the new finding analysis reads need Finding Analysis Read on the release, and the preview of a release VEX import needs read on the release as well; confirming organization-wide assessments for a release, withdrawing a conclusion and editing an awareness date or a correction reference need Finding Analysis Write, as updating an analysis does; applying a release VEX import needs write on the release and Finding Analysis Write at the chosen scope; reading the package registry hash settings needs read on the organization, changing them needs organization administrator, and a registry hash lookup needs write on the release's component and is refused while the lookups are off; changing a draft's reason or documentation level needs write on the draft's component; the organization's package list needs membership and shows the packages of components the caller can read. One fallback changed: when the stored default organization no longer exists, some installation-wide administration calls that check for an administrator of that organization now admit a global administrator and refuse everyone else; before, they failed with an error for every caller.
   - New queries, mutations and fields are additive. The changes listed in this section are the ones a working setup is expected to notice. Some edge cases are also answered differently, among them `updateUserPermissions` for a user id that does not exist (now the same answer as for a user who is not a member), an address over 254 characters at sign-up (refused), and the stored default organization that no longer exists (above).
8. **Rollback.** Do not roll back below this release once it has run. Running an older build over this release's data is not a supported rollback. If a rollback cannot be avoided, restore the database backup taken before the upgrade; that loses everything written since the upgrade. An older build has these effects: packages holding the new act kinds or parts cannot be loaded; staged VEX proposals with the new reasons and CLASSIFICATION overlay rules cannot be read; the five new tables and the column that step 3 of [the URL credential and own-root changes](#url-credentials-own-roots-2026-12) adds are left alone; values the startup re-link restored stay. An older build does not know the new fields of stored records and loses them when it saves such a record. On finding analyses they are the decision record: who concluded and when, conclusion withdrawals with their reasons, the awareness date with its source, reason and edit history, the correction or CAPA reference with its edit history, the update plan, and where a record was confirmed or imported from. Package drafts lose their documentation level, and an organization loses its registry hash lookup opt-in. Components lose a Dev or Runtime classification set on them when the older build saves their SBOM overlay, for example on a supplier edit. While the older build runs, it leaves no component out as Dev; after upgrading again, a component that lost its classification appears in SBOM exports and scores, TEA publications and FDA packages built from then on until it is classified again. An open package draft the older build saved must be rebuilt again after upgrading again. Export the affected packages (Final zips) first and never delete them, or any table or record, to make a rollback work. Property Patterns add effects and a step by hand of their own: see the Rollback paragraph of [Property Patterns](#property-patterns-2026-12).

### Moving to rearm-postgres 0.1.7 {#rearm-postgres-0-1-7}

The databases now run PostgreSQL 17.12 on the `rearm-postgres` 0.1.7 image. It is the same major version, so no dump and restore is needed; each database pod or container restarts once.

A database first created on a Debian-based `rearm-postgres` (0.1.0 to 0.1.4, including the Dependency-Track chart's 0.1.3) logs `collation version mismatch` on every new connection after moving to 0.1.7, because the operating system's glibc moves from 2.41 to 2.39. The data and sort order are unaffected. Run the step below once per database server: it rebuilds the indexes and records the new collation version in every database that accepts connections, `postgres` and `template1` included. A database created on 0.1.6 needs nothing.

The step reads the password from the container's own environment. Applications, Dependency-Track included, keep running while it runs. On a large database, replace `REINDEX DATABASE` with `REINDEX DATABASE CONCURRENTLY` to avoid long locks; if a concurrent run fails, it can leave invalid indexes behind, so run it again.

Helm, with the release and namespace from [Installing the chart](/installation/#installing-the-chart) (`rearm`):

| Database | Pod | Container |
|---|---|---|
| ReARM | `rearm-postgresql-0` | `postgresql` |
| Keycloak | `rearm-keycloak-postgres-0` | `rearm-keycloak-postgres` |
| Rebom | `rearm-rebom-postgres-0` | `postgres-container` |
| Dependency-Track ([dtrack5 chart](/integrations/dtrackChart), release and namespace `dtrack5`) | `dtrack5-postgres-0` | `dtrack5-postgres` |

```bash
kubectl -n rearm exec rearm-postgresql-0 -c postgresql -- sh -c '
export PGPASSWORD="${POSTGRESQL_POSTGRES_PASSWORD:-${POSTGRESQL_PASSWORD:-$POSTGRES_PASSWORD}}"
psql -h 127.0.0.1 -U postgres -d postgres -Atc "SELECT datname FROM pg_database WHERE datallowconn" |
while IFS= read -r db; do
  psql -h 127.0.0.1 -U postgres -d "$db" -v ON_ERROR_STOP=1 \
    -c "REINDEX DATABASE \"$db\"" -c "ALTER DATABASE \"$db\" REFRESH COLLATION VERSION" </dev/null || exit 1
done'
```

Repeat with the namespace, pod and container of each database in the table.

Docker Compose, from the directory of `docker-compose.yml`:

```bash
for svc in rearm-postgresql keycloak-postgres rebom-postgresql; do
  docker compose exec -T "$svc" sh -c '
export PGPASSWORD="${POSTGRESQL_POSTGRES_PASSWORD:-${POSTGRESQL_PASSWORD:-$POSTGRES_PASSWORD}}"
psql -h 127.0.0.1 -U postgres -d postgres -Atc "SELECT datname FROM pg_database WHERE datallowconn" |
while IFS= read -r db; do
  psql -h 127.0.0.1 -U postgres -d "$db" -v ON_ERROR_STOP=1 \
    -c "REINDEX DATABASE \"$db\"" -c "ALTER DATABASE \"$db\" REFRESH COLLATION VERSION" </dev/null || exit 1
done'
done
```
