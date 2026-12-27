
# Dependency-Track

ReARM relies on [Dependency-Track](https://dependencytrack.org) for SBOM analysis, including vulnerability scans and policy violations. If you are using ReARM Pro, Dependency Track integration will be set up for you by Reliza. If you are using ReARM Community Edition or your organization on [ReARM Public Demo](https://demo.rearmhq.com), follow these instructions below:

## Pre-requisites
You need to have a running instance of Dependency-Track, unless your ReARM installation runs [an internal one](#internal-dependency-track). Any instance works, however it was deployed. Dependency-Track 5 is recommended; Dependency-Track 4 is also supported.

If you do not have one yet, we publish a [Dependency-Track 5 Helm chart](/integrations/dtrackChart) that bundles PostgreSQL and proxies the API through the frontend, so the address you open in the browser is also the API Server URI below.

## Dependency-Track Part
1. In your Dependency-Track instance, open `Administration` section in the menu bar on the left.
2. Open `Access Management`->`Teams` in the next menu.
3. Create new Team called ReARM.
4. Click on ReARM Team and on `Plus` icon in the `API Keys` section. This will create an API Key - note this key.
5. Click on the `Plus` icon in the `Permissions` section and select the five permissions below. The set is the same on Dependency-Track 4 and Dependency-Track 5.

| Permission | ReARM uses it to | Without it |
|---|---|---|
| `BOM_UPLOAD` | upload SBOMs for analysis | SBOM uploads are refused, so nothing is analysed |
| `PORTFOLIO_MANAGEMENT` | create the Dependency-Track project before each upload, and delete projects it no longer needs | SBOM uploads fail at project creation, and projects ReARM has retired stay in Dependency-Track |
| `VIEW_PORTFOLIO` | look up existing projects and components, and read vulnerability details and latest component versions | uploads to an existing project fail and component search fails; on Dependency-Track 4, vulnerabilities are not read at all |
| `VIEW_VULNERABILITY` | read vulnerability findings, and detect findings that change after the first scan | vulnerabilities do not reach ReARM; on Dependency-Track 4, a project's first findings still arrive, but findings that appear later (for example new advisories against components already scanned) are not picked up |
| `VIEW_POLICY_VIOLATION` | read policy violations | policy violations do not reach ReARM |

Dependency-Track answers `403 Forbidden` to a call the key has no permission for. `PROJECT_CREATION_UPLOAD`, which earlier versions of this page listed, is not needed: ReARM creates the project itself before it uploads. A key that already has it keeps working.

6. Note that Dependency-Track would use configured Violation Policies and Vulnerability Scan Settings - refer to [Dependency-Track documentation](https://docs.dependencytrack.org/) to configure those for your needs.
7. On Dependency-Track 5, turn on alias synchronization (`aliasSyncEnabled`) in the settings of the OSV vulnerability source, and check it is on (the default) for GitHub Advisories if you enable that source. If OSV has already mirrored, run one full re-mirror: turn incremental mirroring off for one run, then back on.

::: tip Why alias synchronization matters
Without it, Dependency-Track 5 reports GitHub and OSV advisories without their CVE ids. ReARM then knows such a vulnerability by its GHSA or OSV id only, so matching against the CISA Known Exploited Vulnerabilities catalog, which lists CVE ids, misses it. Only a full mirror adds aliases to advisories already stored. On the next Dependency-Track sync after that, ReARM moves each such vulnerability to its CVE id without new-vulnerability notifications. That sync can still send [vulnerability update notifications](/configure/notifications#kev-known-exploited-vulnerabilities-notifications) for what the CVE id brings: a KEV listing ReARM can now match, and an EPSS score of 0.7 or more that ReARM learns for the first time.
:::


## ReARM Part
1. In ReARM, open Organization Settings from the menu on the left.
2. In the Integrations section, click on "Add Dependency-Track Integration" button.
3. Enter your Dependency-Track API Server URI. This is the only address ReARM connects to; depending on your Dependency-Track installation, it may differ from the address you open in the browser.
4. The Dependency-Track Frontend URI is optional and can stay empty: ReARM does not use it. Artifacts scanned by earlier versions of ReARM can still show links to the Dependency-Track user interface; those links keep the address they were stored with.
5. Enter your API Key established in the Dependency-Track part above.
6. Click `Submit` - your integration is now configured.

## Known-exploited marks
Dependency-Track 5.1 and later say of each vulnerability whether one of the known-exploited lists they mirror contains it. ReARM reads this report and marks the findings as known exploited, in addition to those your [KEV catalogs](/configure/notifications#kev-known-exploited-vulnerabilities-notifications) list. It does so for an external and for an internal Dependency-Track.

- **What is marked.** Every CVE id the reported vulnerability carries, its aliases included, on every finding of the organization that names the CVE. A CVE that is on no list itself is therefore marked when Dependency-Track holds it as an alias of a listed one. A vulnerability without any CVE id is not marked.
- **When.** At each scan or synchronization, and once a day for what is already scanned.
- **For how long.** A mark stays once it is set, also when Dependency-Track stops reporting the CVE.
- **What it names.** The mark has no source name. The dialog behind the KEV tag names a source only when a KEV catalog of the organization lists the CVE.
- **Dependency-Track 4** has no such report. With it, findings are marked from the KEV catalogs only.

## Internal Dependency-Track
A ReARM installation can run its own Dependency-Track 5 next to ReARM and manage it. It is off by default, and it is turned on by whoever deploys ReARM, for the whole installation:

- with Helm, as described in the [chart README](https://github.com/relizaio/rearm/tree/main/deploy/helm/rearm-helm#internal-dependency-track);
- with Docker Compose, as described in the [Compose README](https://github.com/relizaio/rearm/tree/main/deploy/docker-compose#internal-dependency-track).

Read the warning in the README before you turn it on: a new instance accepts Dependency-Track's default admin account until ReARM has taken it over.

### What it finds, and what it misses
ReARM configures every internal instance the same way and keeps it that way. Whoever deploys ReARM can add a Trivy server and a GitHub token; there is no other setting. An organization that needs something else can use [an external Dependency-Track](#using-an-external-dependency-track-instead).

- **Sources of vulnerabilities.** The National Vulnerability Database (NVD) and OSV. OSV includes the GitHub advisories for npm, Maven, PyPI, Go, NuGet, RubyGems, crates.io, Packagist, Hex, Pub and Swift, and the advisories of Debian, Ubuntu, Alpine and Red Hat. With a GitHub token the instance also reads the advisories from GitHub itself; without one it misses the few that OSV does not have.
- **Analyzers.** Dependency-Track's internal analyzer finds vulnerabilities by the purl and by the CPE of a component. With a Trivy server, Trivy looks for vulnerabilities of libraries as well.
- **What a Trivy server receives.** The name, version and purl of the components of every organization on the instance: libraries, and operating-system packages as well, although Trivy is not used to find vulnerabilities in those. The server can be outside the ReARM installation: ask whoever deployed it. An organization that does not want this can use an external Dependency-Track.
- **EPSS scores.** Dependency-Track downloads them by itself. ReARM cannot tell when that download fails.

::: warning No findings does not mean no vulnerabilities
Operating-system packages are matched only in part, and GitHub Actions not at all by their purl. ReARM shows the scan as done in all of these cases:

- **Debian, Ubuntu and Alpine.** A package is matched by its purl only if it has the same name as the source package it is built from. For example, `pkg:deb/debian/openssl@3.0.11-1~deb12u2?distro=debian-12` is matched. `pkg:deb/debian/libssl3@3.0.11-1~deb12u2?distro=debian-12`, which is built from the same source, is not.
- **Red Hat.** Packages are matched by their own name.
- **Other distributions.** Packages are matched by their CPE only.
- **GitHub Actions.** They are not matched by their purl, with or without a Trivy server or a GitHub token.

A package can also show vulnerabilities that do not apply to it: if its purl has no `distro` qualifier, because it is then compared with every release of its distribution, and if the purl of a Debian or Ubuntu package gives the epoch as a qualifier instead of in the version.
:::

- **Ids of findings on packages of a distribution.** What Debian, Ubuntu or Alpine report for a single CVE is listed under the CVE. A security advisory of a distribution is listed under its own id, for example `DSA-...`, `USN-...` or `RHSA-...`. Such a finding names no CVE, so it is not [marked as known exploited](#known-exploited-marks) even if it is about a listed CVE. One weakness can be listed twice: under the CVE and under the advisory.
- **The first minutes.** A new instance starts without vulnerability data and downloads it first. In our tests the NVD and OSV took about seven minutes; on a slow connection it takes longer. Until the download is complete, new findings can be missing, and a component that is scanned for the first time can show none. Findings ReARM already had are kept in the meantime, also if the instance was rebuilt, and one that should go stays. When the download is complete, ReARM has everything on the instance checked again by itself. The same happens when a Trivy server or a GitHub token is added or taken away. The backend log [says when the data is there](#where-to-see-the-configuration-and-its-failures).
- **If Trivy is taken away.** Vulnerabilities that only Trivy reported go from the releases of every organization on the instance when their components are next checked, within minutes to hours. Counts fall, and rules that read them see the lower counts.

- **Policies.** The instance has no policy until a global administrator sets a [license policy](#license-policy) in System Settings. Until then it reports no license violations. It reports no security or operational policy violations.

### What ReARM does on first contact
ReARM connects to the instance within about a minute of the instance answering. It then:

1. replaces the password of the default admin account with a random one, which it does not keep;
2. checks that the instance is new: no other users, teams or API keys, no projects, no policies, and nothing else that differs from a fresh installation;
3. creates its own API key and stores it encrypted.

After that, the instance is `READY`, and nobody can log in to it. Dependency-Track's user interface is not installed: its results are shown in ReARM. Global administrators see the state of the instance in System Settings, under `Internal Dependency-Track`. To open System Settings, add `/sysSettings` to your ReARM address, for example `https://rearm.example.com/sysSettings`.

### Where to see the configuration and its failures
ReARM has no page that shows what an instance is configured with: it is the same for every instance and described [above](#what-it-finds-and-what-it-misses). What is wrong with it is shown as an alert, for as long as it lasts:

- **Global administrators** see each alert with its details at the instance in System Settings (`/sysSettings`), under `Internal Dependency-Track`.
- **Administrators of an organization** that uses the instance see a short text without details on the Dependency-Track card of their organization's Integrations page. It asks them to contact the administrator of the ReARM installation.
- Nobody else sees the alerts, and ReARM sends no notification for them.

Corrections are made in the deployment configuration, by whoever deploys ReARM. ReARM reads it when the backend starts, so restart the backend after a change; the READMEs linked at the top say how.

| Alert in System Settings | What to do |
|---|---|
| `A deployment setting of the internal Dependency-Track is not in effect` | The alert names the setting: a value that is malformed, a Trivy token without a URL, or a Secret that was missing or empty when the backend started. Correct it and restart the backend. |
| `No GitHub token is configured` | Configure one, or accept that the advisories OSV does not have are missing. |
| `The Trivy server refuses the configured token`, or `The Trivy server refuses the request` if no token arrived from the deployment configuration | Correct the token (in a Secret, also the name of its key) and restart the backend. |
| `The backend cannot reach the configured Trivy server` | Check the server, its address and the network. The alert appears 5 to 15 minutes after the server stops answering. |
| `The configured Trivy URL does not answer like a Trivy server` | Check the URL. A server that redirects is refused too. |
| `The scanning configuration cannot be applied or checked` | Check that the instance is running. The alert names the step that failed; the backend log has the details. ReARM keeps trying. |
| `The last download of vulnerability data from ... failed` | The reason is in the log of Dependency-Track's API server. Check that the API server can reach the hosts listed in the [chart README](https://github.com/relizaio/rearm/tree/main/deploy/helm/rearm-helm#internal-dependency-track) and, for GitHub, that the token is valid. Dependency-Track tries again daily; a restart of the backend starts the download at once. |
| `Vulnerability data is not complete two hours after the configuration was applied` | Look for a failed download. If there is none, the connection may be slow. |
| `The instance was configured by a newer ReARM version` | This follows a return to an older ReARM version. The older version leaves the configuration as it is. |

- **How soon an alert appears or goes.** Mostly within ten to fifteen minutes. A GitHub token that is refused shows some minutes after the restart that brought it, one that expires later only after the next daily download.
- **After a problem with Trivy is solved,** a global administrator presses `Re-analyze` at the instance in System Settings. The alert goes before Trivy's findings are complete: components that were checked without Trivy can lack them until they are checked again. Findings Trivy had reported before the problem are still there, unless the instance was rebuilt or Trivy was turned off in the meantime.
- **While a Trivy setting is not in effect,** the instance keeps the Trivy configuration it had, and an instance that is set up or rebuilt has no Trivy. ReARM does not check meanwhile whether the Trivy server answers, so findings from Trivy may be missing for components checked in that time.
- **What the check of the Trivy server does not see.** ReARM checks the server from its own backend. If only Dependency-Track is cut off from it, for example by a network policy, there is no alert, and findings from Trivy can be missing. The log of Dependency-Track's API server shows the failed requests.

The backend log has the history, in lines that start with `Internal Dependency-Track scan profile`. For example with Helm (`<r>` is the release and `<ns>` its namespace):

```bash
kubectl -n <ns> logs deploy/<r>-backend | grep "Internal Dependency-Track scan profile"
```

or with Docker Compose:

```bash
docker compose logs rearm-core | grep "Internal Dependency-Track scan profile"
```

When the vulnerability data of the instance named `default` is there, the log says:

```
Internal Dependency-Track scan profile, instance default: version 1: vulnerability data downloaded, re-analysis of every project requested
```

### Who uses it
Every organization of the installation that has no external Dependency-Track integration uses the instance named `default` as soon as it is ready. All of them share that instance and its configuration; ReARM keeps their projects apart and shows each organization only its own results. An instance with another name is set up, but no organization uses it.

On the Integrations page of such an organization, the Dependency-Track card reads `Internal Dependency-Track (managed by ReARM)`.

### License policy
A license policy says which licenses are allowed and which are denied. A component that breaks it gets a license violation, which ReARM shows and counts like any other [license violation](/workflows/license-compliance). Without a policy the instance reports none.

An instance has one license policy, and it applies to every organization that uses the instance. An organization cannot have its own; it can [accept or ignore violations](#accepting-or-ignoring-a-violation) for itself.

- **Who edits it.** Global administrators, in System Settings (`/sysSettings`), with `Edit` under `License policy`.
- **Who reads it.** Organization administrators see a one-line summary on the Dependency-Track card of their organization's Integrations page. While the policy is enforced, the card also says whether it is in effect, and `View` opens the whole list.

The policy has three parts:

- **Enforcement**: `Enforced` or `Not enforced`. A policy that is not enforced is stored but reports nothing.
- **The list**: each license on it is `Allowed` or `Denied`. A license is added by its SPDX id, or [by name](#licenses-without-an-spdx-id) if it has none.
- **Licenses that are not on the list**: `Ignore them` or `Report them as violations`. To enforce a policy with `Report them as violations`, at least one license must be allowed.

::: warning Enforcing a policy changes the numbers of existing releases
License violation counts rise for every organization that uses the instance, and releases can start to fail rules that read the number of license violations. Changelogs can list the violations as newly appeared. There is no notification for a new violation itself, but a rule that reads the number can send an email or start its other actions. With `Report them as violations`, components without license information are reported too; if your SBOMs have little license data, that can be most components.
:::

#### How licenses are judged
In this example `MIT` and `Apache-2.0` are allowed, and `GPL-2.0-only` and `GPL-3.0-only` are denied. The last two columns are the two choices for licenses that are not on the list.

| License of the component | `Ignore them` | `Report them as violations` |
|---|---|---|
| `MIT` or `Apache-2.0` | no violation | no violation |
| `GPL-3.0-only` | violation | violation |
| `MIT OR GPL-3.0-only` | no violation: `MIT` can be chosen | no violation |
| `Apache-2.0 OR LGPL-2.1-or-later` | no violation | no violation: `Apache-2.0` can be chosen |
| `Apache-2.0 AND GPL-2.0-only` | violation | violation |
| `GPL-2.0-only WITH Classpath-exception-2.0` | no violation | violation |
| `OpenSSL`, an SPDX license that is not on the list | no violation | violation |
| a license name without an SPDX id that is not on the list | no violation | violation |
| no license information | no violation | violation |

What follows from this:

- **Unknown licenses.** With `Ignore them`, a component without license information, or with a license that is not on the list, is never reported. With `Report them as violations` it always is, and there is no setting to leave out components without license information. A violation of a component without license information shows the license `undetected`.
- **Exceptions.** An entry for a license does not cover the same license with an exception, such as `GPL-2.0-only WITH Classpath-exception-2.0`. Add the whole expression as a name.
- **One violation per component.** A component with a denied license is reported as one violation, not two, although it breaks both rules under `Report them as violations`.

::: warning No violation does not mean no denied license
- **Several separate licenses.** If an SBOM gives a component several separate licenses instead of one expression, Dependency-Track judges only the one it picks. For example, a component with the three licenses `MIT`, `BSD-2-Clause` and `GPL-2.0-only` got no violation although `GPL-2.0-only` was denied.
- **Components that are not checked.** ReARM does not send a component to Dependency-Track if it has neither a purl nor a CPE, or if its purl starts with `pkg:generic/` and it has no CPE. If [license enrichment](/integrations/bear) is set up, a component is sent only after ReARM has read its enriched SBOM, even if the enrichment found no license for it. A component that ReARM could not match to the enriched SBOM, or whose enriched SBOM it could not read, is not sent. A component that is not sent never gets a license violation, whatever its license.
:::

#### Licenses without an SPDX id
`Add license by name` is for a license without an SPDX id. Enter the name exactly as the violation shows it, including upper and lower case. An SPDX id is refused there: add it as an SPDX entry.

- A name that Dependency-Track knows as the name of a license means that license: `MIT License` means `MIT`.
- If a name and an SPDX entry mean the same license and one of them is denied, the license is denied.
- A name that was removed from the list can stay known to Dependency-Track as a license, because components use it. It is then treated like any other license that is not on the list. System Settings shows how many such names there are. After more than 50 names are removed at once, that number can include names that no component uses: ReARM removes at most 50 with each change of the policy. Such unused names have no effect on the results.

#### How long the list can be
Dependency-Track limits the length of the list, separately for the allowed and the denied licenses. Each of these fits on one side:

- all 699 SPDX licenses the editor offers, and 45 names of 40 characters;
- 625 names of 40 characters;
- 256 names of 255 characters, the longest name allowed.

A longer list is refused when you save it, and the stored policy stays as it was.

#### After you save
ReARM applies the policy within about a minute and then has Dependency-Track check every component again. No new SBOM upload is needed. System Settings shows the state:

| State | Meaning |
|---|---|
| `INSTANCE_NOT_READY` | The instance is not ready. The policy is applied when it is. |
| `PENDING` | The policy is saved and not applied yet. |
| `FAILED` | The policy could not be applied yet. ReARM keeps trying; System Settings shows the reason. If the reason is the list itself, change the list. |
| `REEVALUATING` | The policy is applied and components are being checked again. Violations shown may be out of date. |
| `IN_EFFECT` | The policy is in effect. The counts on releases can take a few more minutes to follow. |

- **Violations are kept in the meantime.** While a policy is being applied or cannot be applied, license violations already found stay, also those the new policy no longer reports. They are replaced when the components have been checked with the new policy. A component that is scanned for the first time in the meantime can show no license violation until then.
- **Turning it off.** With `Not enforced`, ReARM removes the policy from the instance, and the license violations go away after the components have been checked again.
- **ReARM keeps the instance in line.** While a policy is enforced, ReARM compares the instance with it every hour, repairs what was changed, and deletes every policy it did not create. After the instance is reset and set up again, ReARM puts the policy back by itself.

#### Accepting or ignoring a violation
The policy is the same for every organization on the instance. For itself, an organization can:

- **Accept a violation** with a [finding analysis](/workflows/auditing-findings#auditing-triaging-findings-creating-an-analysis) for a release, a branch, a component or product, or the whole organization. In the state False Positive, Not Affected or Resolved the violation stays in the list of findings as closed and is no longer counted. The analysis is for one version of a package and covers its license violation whatever the license is; a new version of the package is a new violation.
- **Ignore packages** with the [violation ignore patterns](/workflows/auditing-findings#violation-ignore-patterns) in the organization settings. A pattern is compared with the purl of the component, not with its license. Write `@` where ReARM shows `%40`, and see [the other special characters](/workflows/license-compliance#special-characters-in-a-purl). An ignored violation is neither shown nor counted, from the next time ReARM reads the results from Dependency-Track. A new pattern does not remove a violation that is [kept](#after-you-save) while a policy is not applied yet; it does so once the component has been checked with the policy.

Neither works for a component that has only a CPE and no purl: its violation stays and is counted, even if an analysis was saved for it.

#### Organizations with an external Dependency-Track
The license policy does not apply to them. ReARM writes no policy to an external Dependency-Track; set the policies there, as described in [License Compliance](/workflows/license-compliance#guide-to-setting-up-license-policies-in-dependency-track).

### Using an external Dependency-Track instead
An organization administrator clicks `Use an external Dependency-Track instead` on the Dependency-Track card and fills in the form as described in [ReARM Part](#rearm-part). The organization's SBOM data is then uploaded to the external instance, and the organization no longer uses the internal one.

**Deleting the external integration moves the organization back.** Scanning does not stop: the organization uses the internal instance again, and its SBOM data is uploaded there. Projects on the external Dependency-Track are not removed. Findings the external instance reported can disappear from the organization's releases, because the internal instance does not find everything: see [What it finds, and what it misses](#what-it-finds-and-what-it-misses). A single organization cannot turn scanning off while the installation runs an internal instance.

ReARM refuses an external integration whose URL points at an internal instance, with the message `This Dependency-Track URL is not allowed.`

### When an instance is refused
ReARM uses an internal instance only if it was new at first contact, and only as long as its own API key works. Otherwise the state in System Settings is `QUARANTINED`, with the reason, and no organization is scanned through the instance until it is reset. A common cause is that somebody logged in to the instance or changed its password before ReARM did. If you did not do that, find out who did before you reset the instance.

Before you reset an instance, look at its [alerts](#where-to-see-the-configuration-and-its-failures). While one of them is about Trivy, a reset loses the findings that only Trivy reports until the problem is solved and everything is checked again.

To reset an instance:

1. Delete its database as described in the README you installed it with (the `Upgrading, disabling, resetting` part of the chart README, or `Reset` in the Compose README). No ReARM data is lost.
2. If System Settings (`/sysSettings`) shows the instance as `QUARANTINED`, press `Reset` there. Press it only after the database is deleted: an instance that still has its old database is refused again.
3. An instance that was `READY` before needs no click: ReARM notices the new database within about ten minutes and sets the instance up again.

ReARM then uploads the SBOM data of every organization that uses the instance again. The new instance downloads the vulnerability data again as well, so [the first minutes](#what-it-finds-and-what-it-misses) apply: findings ReARM already had are kept until the data is there. In that time the details of a vulnerability can show a lower severity than the finding you opened them from. When the data is back, [notifications](/configure/notifications) of a raised severity can be sent for such vulnerabilities although nothing new happened.

### Other ways to deploy an instance
ReARM refuses an external integration whose URL has the host name of an internal instance's URL, or resolves to an address that host name resolves to. It does not know other addresses that lead to the same API server (in Kubernetes: the pod behind the Service) and does not refuse them, so keep the instance reachable by the ReARM backend only.
