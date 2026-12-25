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

`.env` is gitignored and carries credentials - keep it that way, and consider `chmod 600`. Earlier releases used separate `core.env`, `oci.env` and `rebom.env` files; those are still honoured for backward compatibility, but `.env` is the supported place for new installations. See [`.env.example`](https://github.com/relizaio/rearm/blob/main/deploy/docker-compose/.env.example) for every available setting.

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


## Keycloak Admin Credentials
Time it takes: 2 minutes.
Applies to: every installation.

ReARM delegates user management to Keycloak, whose admin console is served at your ReARM URI with the `/kauth/` suffix. The admin user is `admin`.

**Helm**: a new installation generates a random admin password, unless you set `keycloak.secrets.adminpassword` in your values file (as a string: put a password of digits in quotes). Read it from the Secret `<release>-keycloak`:

```bash
kubectl get secret --namespace rearm rearm-keycloak -o jsonpath="{.data.ADMIN_PASSWORD}" | base64 --decode; echo
```

An installation made with an earlier chart version keeps the password it has. The upgrade does not replace an old default password. If you never set a password and never changed it in the console, change it in the console now, as described below. After that the Secret still holds the old password, and a Keycloak database made anew would start with it: set `keycloak.secrets.adminpassword` to the new password, or use `sealed` or `none`.

`helm upgrade` with access to the cluster changes neither the Secret nor Keycloak of such an installation; a password you set in your values is written into the Secret as before. The Secret does get a new value, while Keycloak keeps its password, in these cases: the chart is rendered without access to the cluster (next paragraph); the Secret was deleted or lost its key before the upgrade; Keycloak was switched off with `keycloak.enabled: false` and on again; the release was uninstalled and installed again. The chart README lists every case in which the Secret and Keycloak differ, under "Keycloak admin password".

If you deploy by rendering the chart without access to the cluster (`helm template`, Argo CD, ReARM CD in its Argo CD modes), the chart cannot read the Secret and renders a new password every time. On a new installation set `keycloak.secrets.adminpassword`, or use `sealed` or `none`, before the first deployment. On an existing installation do it before you upgrade: if Keycloak still has the default password, first change it in the console, then set the value to the new one; otherwise set the value to the password Keycloak has. If you do not, the Secret shows a new value after every render, while Keycloak keeps its password. A random password in the Secret does not mean that Keycloak has it: until it is changed in the console, the old password stays valid.

**Docker Compose** keeps the default `admin / admin` until you set `KEYCLOAK_ADMIN_USER` and `KEYCLOAK_ADMIN_PASSWORD` in `.env`. Keep the default only where nothing else can reach the deployment - a localhost evaluation on your own machine. Anywhere else, set them: the console is reachable wherever the deployment is, and whoever reaches it controls the identity provider that guards every ReARM account.

The password is taken once, when Keycloak first starts on an empty database: set it before the first start, editing the configuration afterwards has no effect. If the deployment is already running, change the password from the console instead: log in, and in the `master` realm go to `Users` -> `admin` -> `Credentials` -> `Reset password`.

### Rotating after the first login

Whatever you configure above is bootstrap material, and it stays readable where you put it - in `.env` on the compose host, or in your values file and the Kubernetes Secret the chart renders from it, which is base64-encoded rather than encrypted. A generated password is readable in that Secret in the same way. Anyone with the file, the repository it is committed to, or read access to Secrets in the namespace can recover it, and `docker inspect` will show it on a compose host.

So for anything beyond a localhost evaluation we strongly recommend logging in once and rotating the password from the console, in the `master` realm: `Users` -> `admin` -> `Credentials` -> `Reset password`. That leaves the live credential somewhere the configuration never recorded it. Nothing enforces this, so it is worth doing while the installation is still fresh in mind.

If you would rather not hold the bootstrap value in plain text at all, the Helm chart can take it as a SealedSecret instead - set `keycloak.create_secret_in_chart` to `sealed` and supply kubeseal ciphertext, or to `none` and provision the Secret yourself. With `sealed` the value is the kubeseal ciphertext; without it Keycloak of a new installation does not start.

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

### Upgrading to the release with the FDA premarket workflow changes {#fda-premarket-workflow-2026-12}

This applies to ReARM Pro installations upgrading to the release that first carries the FDA premarket workflow changes. Work through these steps in order.

1. **Back up first.** Before upgrading, take a backup of the ReARM database, and of the Rebom database with it so both can be restored to the same point. Restoring that backup is the only way back to an older release (see Rollback below).
2. **Deploy order.** Deploy rebom, then the backend, then the UI, or all three at once. Do not run this release's UI against an older backend. An older rebom fails CSV and Excel exports of an organization that has components classified Dev, and a licence expression set in ReARM prints as an empty cell. With an older backend, the new UI's reads fail. An older UI hides the FDA half of Medical device setup until the new UI is deployed.
3. **Database and first start.** One database migration adds five new tables. It runs on its own at start and changes no existing table; it needs no step by hand.

   Each time a backend process starts, it runs one background re-link pass soon after start. The first pass after this upgrade can change existing data: a component that lost a level of support or a supplier, licence or description set by a person, when ReARM earlier corrected how it identifies that component, gets it back on the corrected component where the pass can match the two safely, and SBOM exports show those values from then on; what it cannot re-link it reports (below). Later passes re-check and normally change nothing. The pass needs no action and cannot be switched off. Its time grows with the number of such components and the size of each organization's component list; on a large installation it can take a long time, and the other background jobs of the same scheduler cycle (SBOM processing, vulnerability scan updates) wait until it ends. It is safe to restart the backend while it runs: what it finished is kept and the next start continues. It writes no log line when it starts or ends. Among its log lines: an error that starts with `canonical re-link one-off run failed` when one organization or component fails, and a warning that starts with `canonical re-link detector:` when something it could not re-link remains.
4. **Package registry hash lookups** are new and off, and need nothing to stay off. The backend checks the registry hash settings at start even while the lookups are off, and a setting it cannot accept stops the start and names the setting. For the Helm value `registryHashes.enabled`, `RELIZAPROP_REGISTRYHASHES_ENABLED`, egress and mirror URLs, see [Hashes from package registries](../workflows/regulatory-packages#hashes-from-package-registries).
5. **Open package drafts.** Rebuild every open FDA premarket draft once before Confirm or Finalize. The readiness rows for reconfirmed conclusions (rule set 8), controls and update plans (rule set 9) and an analysable SBOM with a scan (rule set 10) refuse Confirm and Finalize from this release on; the uncontrolled risk row lists findings and does not refuse. Finalized versions are not changed. See [Switching FDA premarket on (preview)](../workflows/regulatory-packages#switching-fda-premarket-on-preview).
6. **API changes.** The new queries and mutations are in the user schema, for signed-in sessions. For API keys and rearm-cli, the programmatic schema gains the `includeDevClassifiedComponents` argument of the SBOM export and score, and the SBOM export and score default and the VEX upload changes below apply.
   - Medical device setup: `MedicalDeviceSetupInput.fdaSbomProfile` is now `sbomRecipe`, `MedicalDeviceSetupStatus.fdaProfile` is now `recipeStatus`, enum `MedicalDeviceProfileStatus` is now `MedicalDeviceRecipeStatus`, step `ORG_FDA_PROFILE` is removed.
   - Supplier sweep: `bulkSetSbomComponentSupplierBySelector` without `releaseUuid` is refused with `a supplier sweep needs releaseUuid: an organization-wide supplier is set by a SUPPLIER overlay rule (createSbomOverlayRule, or Organization Settings > SBOM Rules)`. Sweeps scoped to a release are unchanged. An organization-wide supplier is set by a SUPPLIER overlay rule, which only fills an empty supplier.
   - Permissions: setting an API key's permissions (`setPermissionsOnFreeformApiKey`) without the `permissions` list is refused with `permissions: required`, because the list replaces every grant of the key; before, the call failed with an error. External (TEA) keys are unchanged: a left-out list still removes their grants. The permission-writing mutations refuse a null entry, a missing scope, type or object, and an organization grant whose object is not the organization. The refusal names the entry, for example `permissions[0].scope: required` and `permissions[0].object: must be the organization`. `updateUserPermissions` without `permissionType` keeps the member's organization-wide level.
   - Invitations and unknown objects: `inviteUser` saves the invitation first; when the email to the invitee cannot be built or is not confirmed as sent, the call returns the error "The invitation was saved, but the email to the invitee could not be confirmed as sent. The pending invitation stays usable until it expires: check the email settings and send the invitation again, or cancel it." and the invitation stays pending (with email sending not set up, nothing changes; with SMTP or SendGrid set up wrongly, an invitation that used to look sent now shows this error). An invitee address that is not accepted returns "Valid email address required, such as name@example.com; the domain must end in a public top-level domain (.local and .test are not accepted)" instead of an internal error. `adminOrganization`, `inviteUser`, `cancelInvite`, `updateUserPermissions` and `updateUserGroup` answer an organization or user group id that does not exist with "Not authorized", and a global administrator with "Organization not found" or "User group not found".
   - Residual risk conclusions: `createVulnAnalysis` and `updateVulnAnalysis` refuse an acceptability, rationale, risk file reference or update plan sent on an organization-wide or resource group analysis, with "A residual risk conclusion or update plan cannot be recorded on an organization-wide or resource group assessment; record it on the release, branch or component, or withdraw it."; a conclusion already stored there is kept. With the acceptability Not acceptable, an update plan other than out of cycle is refused with "An uncontrolled residual risk needs an out-of-cycle update.", and Not acceptable sent without an update plan stores out of cycle (`patchDisposition` `OUT_OF_CYCLE`).
   - SBOM exports and scores: `releaseSbomExport`, `releaseSbomScore`, `releaseSbomExportProgrammatic`, `releaseSbomScoreProgrammatic` and rearm-cli `exportreleasebom`/`scorereleasebom` leave out components classified Dev unless `includeDevClassifiedComponents` is true (rearm-cli `--includedevclassified`). Components classified Dev are out of the SBOM of TEA publications and FDA packages whatever the request asks; the VDR (also a package's VDR part) and the single-artifact download list them. If ReARM cannot read the classifications, nothing is left out and the server logs an error.
   - VEX uploads, on `addArtifactManual`, `addArtifactProgrammatic` and `rearm addartifact`: a Not affected statement without a justification, in an organization that requires one, is staged for review; a statement that would change a finding concluded Not acceptable (uncontrolled risk), or would answer for one, is staged for review instead of applied; a statement whose details, recommendation or workaround is over 20000 characters or holds a control or invisible formatting character is refused and counted as errored; a CycloneDX VEX with an entry ReARM cannot read imports the other entries and reports that one. Accepting a staged proposal applies the same justification and text checks. `rearm addartifact` with VEX or safety context artifacts exits 0 when each of them imported at least one statement (a statement staged for review counts), 3 when one of them imported nothing, for example because every statement in it was refused, unless `--allow-import-failure` is given, and 1 when the upload itself failed. The exit codes are not new; a file whose every statement is now refused moves a job from 0 to 3.
   - Uploads without storage: `addArtifactManual` with a file and no `storedIn` stores the file in ReARM.
   - Export contents: a supplier, licence or description a person set replaces the uploaded value in merged release SBOM exports in CycloneDX JSON, TEA publications, VDRs and the CycloneDX VEX export; CSV and Excel exports have no supplier or description column, so of these three only a licence a person set replaces the uploaded one there. A single-artifact download is the uploaded file as it is. VDR and VEX exports carry the CVSS ratings ReARM holds for a finding (score, vector and source); a planned update prints as "Planned update (not yet in place)".
   - New output enum constants a strict client switch may meet: `ImportDemotionReason` `UNCONTROLLED_RISK_CONFLICT`, `PERSON_DECISION_REQUIRED`, `JUSTIFICATION_REQUIRED`; `SubmissionActKind` `CHANGE_DRAFT_REASON`, `CHANGE_DRAFT_DOCUMENTATION_LEVEL`; `OverlayRuleField` `CLASSIFICATION`; `PackagePart` `METHODS_STATEMENT`, `OVERLAY_SNAPSHOT`.
   - Authorization: This release adds no permission function, permission scope, permission type or API key type. Its new queries and mutations need a signed-in session (an API key cannot call them) and use the existing permissions: the FDA check of a release needs Artifact Download read on the release; the new finding analysis reads need Finding Analysis Read on the release, and the preview of a release VEX import needs read on the release as well; confirming organization-wide assessments for a release, withdrawing a conclusion and editing an awareness date or a correction reference need Finding Analysis Write, as updating an analysis does; applying a release VEX import needs write on the release and Finding Analysis Write at the chosen scope; reading the package registry hash settings needs read on the organization, changing them needs organization administrator, and a registry hash lookup needs write on the release's component and is refused while the lookups are off; changing a draft's reason or documentation level needs write on the draft's component; the organization's package list needs membership and shows the packages of components the caller can read. One fallback changed: when the stored default organization no longer exists, some installation-wide administration calls that check for an administrator of that organization now admit a global administrator and refuse everyone else; before, they failed with an error for every caller.
   - New queries, mutations and fields are additive. The changes listed in this section are the ones a working setup is expected to notice. Some edge cases are also answered differently, among them `updateUserPermissions` for a user id that does not exist (now the same answer as for a user who is not a member), an address over 254 characters at sign-up (refused), and the stored default organization that no longer exists (above).
7. **Rollback.** Do not roll back below this release once it has run. Running an older build over this release's data is not a supported rollback. If a rollback cannot be avoided, restore the database backup taken before the upgrade; that loses everything written since the upgrade. An older build has these effects: packages holding the new act kinds or parts cannot be loaded; staged VEX proposals with the new reasons and CLASSIFICATION overlay rules cannot be read; the five new tables are left alone; values the startup re-link restored stay. An older build does not know the new fields of stored records and loses them when it saves such a record. On finding analyses they are the decision record: who concluded and when, conclusion withdrawals with their reasons, the awareness date with its source, reason and edit history, the correction or CAPA reference with its edit history, the update plan, and where a record was confirmed or imported from. Package drafts lose their documentation level, and an organization loses its registry hash lookup opt-in. Components lose a Dev or Runtime classification set on them when the older build saves their SBOM overlay, for example on a supplier edit. While the older build runs, it leaves no component out as Dev; after upgrading again, a component that lost its classification appears in SBOM exports and scores, TEA publications and FDA packages built from then on until it is classified again. An open package draft the older build saved must be rebuilt again after upgrading again. Export the affected packages (Final zips) first and never delete them, or any table or record, to make a rollback work.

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
