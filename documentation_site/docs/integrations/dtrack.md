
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

Ids of the form `DEBIAN-CVE-...`, `UBUNTU-CVE-...` and `ALPINE-CVE-...` do not need it: ReARM reads the CVE id out of them to match the catalog. The ids of a distribution's security advisories, such as `DSA-...` or `RHSA-...`, contain no CVE id and are not matched.
:::


## ReARM Part
1. In ReARM, open Organization Settings from the menu on the left.
2. In the Integrations section, click `Add` on the Dependency-Track card. If the organization uses an internal instance, click `Use an external Dependency-Track instead`.
3. Enter your Dependency-Track API Server URI. This is the only address ReARM connects to; depending on your Dependency-Track installation, it may differ from the address you open in the browser. The URI starts with `http://` or `https://`, has no user name or password in it, and names its host by an IP address or by a name made of letters, digits, hyphens and dots.
4. The Dependency-Track Frontend URI is optional and can stay empty: ReARM does not use it. Artifacts scanned by earlier versions of ReARM can still show links to the Dependency-Track user interface; those links keep the address they were stored with.
5. Enter your API Key established in the Dependency-Track part above.
6. Click `Submit` - your integration is now configured.

## Known-exploited marks
Dependency-Track 5.1 and later say of each vulnerability whether one of the known-exploited lists they mirror contains it. ReARM reads this report and marks the findings as known exploited, in addition to those your [KEV catalogs](/configure/notifications#kev-known-exploited-vulnerabilities-notifications) list. It does so for an external and for an internal Dependency-Track.

- **What is marked.** Every CVE id the reported vulnerability carries, its aliases included, on every finding of the organization that names the CVE. A CVE that is on no list itself is therefore marked when Dependency-Track holds it as an alias of a listed one. A vulnerability without any CVE id is not marked.
- **Debian and Ubuntu packages on an external Dependency-Track.** A finding listed as `DEBIAN-CVE-...` or `UBUNTU-CVE-...` is marked by the CVE id it contains. When the NVD reports the same CVE for the same package, there are two lines: each needs its own assessment, and both count among the known exploited vulnerabilities. On an internal Dependency-Track they are [one line](#what-it-finds-and-what-it-misses).
- **When.** At each scan or synchronization, and once a day for what is already scanned.
- **For how long.** A mark stays once it is set, also when Dependency-Track stops reporting the CVE.
- **What it names.** The mark has no source name. The dialog behind the KEV tag names a source only when a KEV catalog of the organization lists the CVE.
- **Dependency-Track 4** has no such report. With it, findings are marked from the KEV catalogs only.

## Components that were not scanned
A component that Dependency-Track could not scan does not hold up the others: ReARM leaves it out and scans the rest. The SBOM and its release then count as scanned, and ReARM says what is missing. This is the same with an internal and with an external Dependency-Track.

**Where it is shown**

- **On an artifact.** The status reads `Scanned, 2 components not scanned`. Click it, or the icon `Explain scan status`, to see the components.
- **On a release.** `2 components not scanned` stands beside the numbers of vulnerabilities. The number is the sum over the SBOMs of the release; for a product it is the sum over its releases.
- **On the Integrations page.** An administrator of the organization sees on the Dependency-Track card how many components of the organization are concerned.

**What the scan status lists**

- **Components not scanned by Dependency-Track.** Their vulnerabilities and policy violations can be missing. Findings that were known before stay and are not updated.
- **Components looked up without part of their data.** They are scanned, without one of their CPEs or without their license as the SBOM states it. What only the missing CPE would find is missing. License policies of Dependency-Track see the missing license only as a text, or not at all.

Each entry gives the reason, and the date since when the component or the part is not sent.

**When it ends**

- ReARM tries an entry with a date one more time by itself, on a later day. After that it is tried again only after an update of Dependency-Track, a move to another one, a change of the license policy or the package rules of an internal Dependency-Track, or when an administrator of the organization clicks `Synchronize D-Track Projects` on the Integrations page.
- For a component that is not scanned at all, it also ends with a new version of the SBOM that no longer has the component, or has it under a corrected package URL or CPE.
- An entry without a date is about data that ReARM does not send, for example a CPE that names no product. It is not tried again.

An SBOM of which none of the components could be looked up shows `No scannable components`. Its scan status names each component with the reason.

A ReARM rule can read both numbers: `release.componentsNotScanned` and `release.componentsPartlyLookedUp`. To approve a release only when all its components were scanned, add `release.componentsNotScanned == 0` beside `release.firstScanned == true`. Think twice before a rule requires `release.componentsPartlyLookedUp == 0`: any SBOM of the organization that adds a CPE to a package can raise this number for every release with the package, of every team.

### When Dependency-Track does not finish
ReARM sends components in batches. When Dependency-Track does not finish processing a batch, and ReARM cannot tell which component is the cause, the SBOMs with components of the batch show `Scan incomplete`, and the Integrations page lists the batch for the administrators of the organization.

- **Dependency-Track does not finish processing the batch.** ReARM sends it again every hour.
- **Dependency-Track has been processing the batch for more than a day.** ReARM sends nothing more of it until Dependency-Track has finished, and asks once an hour whether it has. If it does not finish, ask the administrator of Dependency-Track: a restart ends it.

## Internal Dependency-Track
A ReARM installation can run its own Dependency-Track 5 next to ReARM and manage it. It is off by default, and it is turned on by whoever deploys ReARM, for the whole installation:

- with Helm, as described in the [chart README](https://github.com/relizaio/rearm/tree/main/deploy/helm/rearm-helm#internal-dependency-track);
- with Docker Compose, as described in the [Compose README](https://github.com/relizaio/rearm/tree/main/deploy/docker-compose#internal-dependency-track).

Read the warning in the README before you turn it on: a new instance accepts Dependency-Track's default admin account until ReARM has taken it over.

### What it finds, and what it misses
ReARM configures every internal instance the same way and keeps it that way. Whoever deploys ReARM can add a Trivy server and a GitHub token; there is no other setting. An organization that needs something else can use [an external Dependency-Track](#using-an-external-dependency-track-instead).

- **Sources of vulnerabilities.** The National Vulnerability Database (NVD) and OSV. OSV includes the GitHub advisories for npm, Maven, PyPI, Go, NuGet, RubyGems, crates.io, Packagist, Hex, Pub and Swift, and the advisories of Debian, Ubuntu, Alpine and Red Hat. With a GitHub token the instance also reads the advisories from GitHub itself; without one it misses the few that OSV does not have.
- **Analyzers.** Dependency-Track's internal analyzer finds vulnerabilities by the purl and by the CPE of a component. With a Trivy server, Trivy looks for vulnerabilities of libraries as well.
- **What a Trivy server receives.** The name, version and purl of the components of every organization on the instance: libraries, and operating-system packages as well, although Trivy is not used to find vulnerabilities in those. The server can be outside the ReARM installation: ask whoever deployed it. An organization that does not want this for its private packages can [list them](#private-packages), and one that does not want it at all can use an external Dependency-Track.
- **EPSS scores.** Dependency-Track downloads them by itself. ReARM cannot tell when that download fails.

::: warning No findings does not mean no vulnerabilities
Operating-system packages are matched only in part, and GitHub Actions not at all by their purl. ReARM shows the scan as done in all of these cases:

- **Debian, Ubuntu and Alpine.** A package is matched by its purl only if it has the same name as the source package it is built from. For example, `pkg:deb/debian/openssl@3.0.11-1~deb12u2?distro=debian-12` is matched. `pkg:deb/debian/libssl3@3.0.11-1~deb12u2?distro=debian-12`, which is built from the same source, is not.
- **Red Hat.** Packages are matched by their own name.
- **Other distributions.** Packages are matched by their CPE only.
- **GitHub Actions.** They are not matched by their purl, with or without a Trivy server or a GitHub token.

A package can also show vulnerabilities that do not apply to it: if its purl has no `distro` qualifier, because it is then compared with every release of its distribution, and if the purl of a Debian or Ubuntu package gives the epoch as a qualifier instead of in the version.
:::

- **Ids of findings on packages of a distribution.** What Debian, Ubuntu or Alpine report for a single CVE is listed under the CVE, in one line with what the NVD reports for the same package. Known-exploited marks, the KEV filter, the KEV notifications and the KEV readiness checks cover it like any other CVE.
- **Security advisories of a distribution.** They are listed under their own id, for example `DSA-...`, `DLA-...`, `USN-...` or `RHSA-...`. For Red Hat packages this is the usual case. Such a finding names no CVE, so it is not [marked as known exploited](#known-exploited-marks) even if it is about a listed CVE, and the KEV filter, the KEV notifications and the KEV readiness checks do not catch it. One weakness can be listed twice, under the CVE and under the advisory, and each line needs its own assessment.
- **Severity of these advisories.** A finding listed under `DSA-...`, `DLA-...` or `USN-...` has the severity Unassigned. A rule on a release that counts only critical or high vulnerabilities does not see it. Let the rule count unassigned vulnerabilities as well if it should.
- **VEX documents for packages of a distribution.** Name the CVE id in them. A [VEX document uploaded as an artifact](/workflows/importing-vex#uploading-a-vex-artifact) keeps the ids it was written with, so a statement that names only `DEBIAN-CVE-...`, `UBUNTU-CVE-...` or `ALPINE-CVE-...` does not apply to the finding, which is listed under the CVE.
- **The first minutes.** A new instance starts without vulnerability data and downloads it first. In our tests the NVD and OSV took about seven minutes; on a slow connection it takes longer. Until the download is complete, new findings can be missing. Findings ReARM already had are kept in the meantime, also if the instance was rebuilt, and one that should go stays. When the download is complete, ReARM has everything on the instance checked again by itself. The same happens when a Trivy server or a GitHub token is added or taken away: every source has to complete once again then. The backend log [says when the data is there](#where-to-see-the-configuration-and-its-failures).
- **`Scan pending` while the data is loaded.** A component that is scanned for the first time before the data is complete has no result yet. Its release and its SBOM artifact show `Scan pending`; point at the label to read the reason. ReARM has the component checked again when the data is there, and shows then what is found. Releases whose components were all scanned before do not wait. A component also waits while the [license policy](#after-you-save) or a [package rule](/integrations/dtrackPackageRules#after-you-save) is not applied yet. If a release waits longer than a day, a global administrator finds the cause among the [alerts](#where-to-see-the-configuration-and-its-failures) of the instance, or at its license policy or package rules, in System Settings.
- **If Trivy is taken away.** Vulnerabilities that only Trivy reported go from the releases of every organization on the instance when their components are next checked, within minutes to hours. Counts fall, and rules that read them see the lower counts.

- **Policies.** The instance has no policy until an administrator sets a [license policy](#license-policy): an administrator of an organization that uses the instance, on the organization's Integrations page, or a global administrator in System Settings. Until then it reports no license violations, unless a [package rule](/integrations/dtrackPackageRules) of type `License` is set (ReARM Pro). It reports security or operational policy violations only for package rules (ReARM Pro).

### Private packages
By default an internal Dependency-Track asks the public registry of a package's type about every package with a package URL, by name. It sends every such package to the Trivy server as well, if one is configured. An organization can list its private packages, so that neither happens for them: `Package exclusions` on the Dependency-Track card of its Integrations page, open to the organization's administrators.

This section is about entries by namespace or name. The same window has [entries by package URL](#entries-by-package-url), which act on other places.

An entry names a namespace or a name, exactly or by its beginning. ReARM compares it with the package URL only: a group or a name that only the SBOM states is not read. The list can be entered at any time, also before an internal Dependency-Track is deployed or assigned.

**When the list is applied.** When the organization is alone on its instance. While entries are not on the instance yet, ReARM uploads nothing of the organization to it, so a package that is uploaded for the first time after its entry was saved is kept back from the start. For a package that was uploaded earlier, the questions to registries stop about a minute after the save. Trivy stops receiving it once Dependency-Track has marked its stored packages, which the card shows. What was sent before stays sent.

**SBOM checks in pipelines.** A check can be refused for about a minute after the list was changed, and for as long as the card says that the list is not yet on the instance. The command then ends with an error that says to try again: run the job again.

**What a listed package loses:**

- It is checked only against the instance's own vulnerability data. Findings that only Trivy reports for it are no longer shown. This holds for every entry, and for a public package that an entry matches, so enter private packages only.
- Dependency-Track no longer looks up its latest version or its publication date. The latest version shown stays at the last one known, and a [package rule](#package-rules) on the age of a package has no date for one that was covered from the start.

The license policy still applies to a listed package, and so do package rules; a rule can read whether a package is listed as `component.is_internal`.

**What to enter:**

| Private packages | What to enter |
|---|---|
| An npm scope `@acme` | Namespace is exactly `@acme`. Typed as in the decoded package URL: not `%40acme`, not `@acme/` |
| A Maven group `com.acme` and the groups below it | Namespace is exactly `com.acme`, and namespace begins with `com.acme.` |
| Go modules of an own host | Namespace is exactly `git.acme.example`, and namespace begins with `git.acme.example/` |
| Go modules of an own organization on a public host | Namespace is exactly `github.com/acme`, and namespace begins with `github.com/acme/`. Never the host alone: `github.com` covers nearly every Go module |
| Types without a namespace (PyPI, NuGet, RubyGems, Cargo) and npm packages without a scope | Name, exactly or its beginning. For PyPI as the package URL has it: `-` in place of `_`. A name entry matches every package type. A group that only the SBOM states is not read: a namespace entry does nothing for these |
| Debian, RPM, Alpine packages | Name (their namespace is the distribution). Only Trivy receives them; no registry is asked |
| Packages known by a CPE only | Nothing to enter: they are sent nowhere |
| A name with another character than letters, digits and `@ . _ ~ + / -` | Cannot be entered |

Upper and lower case make no difference. The list shows for each entry how many of the organization's packages it matches. An entry that matches none keeps nothing back.

**When to enter the list:**

- An existing installation: upgrade with the internal Dependency-Track turned off, enter the lists, then turn it on.
- A new installation: enter the list before the first SBOM is uploaded. An installation with one organization is assigned an instance automatically, and nobody is asked first.
- An organization that uses an external Dependency-Track: enter the list before you press `Use the internal Dependency-Track`. Patterns for internal components that are set in the external Dependency-Track are not read or carried over.

::: warning On a shared instance the list is not applied
Dependency-Track keeps one set of patterns for all organizations on an instance. The names of all packages of an organization on a [shared instance](#sharing-an-instance) are therefore sent to public registries and, if a Trivy server is configured, to that server. The entries are kept, and the card says that they are not applied.

A global administrator can cause this without the organization, by assigning or moving it to a shared instance or by setting its instance to shared. All its names can then leave within minutes, also without a new upload. The global administrator reads this in the confirmation, the organization on the card afterwards. If the instance named `default` was set to shared while nobody used it, an organization that is then assigned to it automatically is told only on the card.

What helps: an instance of its own for the organization. Where that is not possible, whoever deploys ReARM can do without a Trivy server outside the installation, and can keep the API server from the package registries with a network rule (the [chart README](https://github.com/relizaio/rearm/tree/main/deploy/helm/rearm-helm#internal-dependency-track) lists their hosts). The rule costs the latest version and the publication date of all packages.
:::

**When an organization stops using an instance,** because its assignment is removed, it is moved or it is archived, its packages and its exclusions stay on that instance, and Dependency-Track goes on keeping the listed names back. When another organization is then assigned to the instance, or the instance is set to shared, the exclusions are replaced or removed, and the packages left there are named to the registries and sent to Trivy. The global administrator reads this in the confirmation. To prevent it, have the instance [reset](#when-an-instance-is-refused) before that step by whoever deploys ReARM: `Reset` in System Settings alone does not delete what the instance holds. ReARM notices the new instance after about ten minutes, and the confirmation then no longer says it.

**What else to know:**

- An entry by namespace or name acts on the internal Dependency-Track only. It does not stop enrichment or registry hash lookups. Both send package names outside the installation when they are turned on, and [entries by package URL](#entries-by-package-url) hold packages back from them.
- Dependency-Track writes the group and the name of each package whose mark changes into the log of its API server (level INFO). If that log is sent elsewhere, the names go with it.
- An upload that was on its way when an entry was saved can leave a package unmarked. It is then still sent to Trivy until the packages are marked again, which ReARM has done every six hours.
- On an instance without an organization, ReARM does not repair the patterns if somebody changes them there.
- Every change of the entries by namespace or name has all packages of the organization analyzed again.
- On request, the window proposes what the organization's own components, products and releases name as their package URL. A proposal means that your organization names the package as its own, and not that the package is private. A listed package is no longer checked by Trivy. Nothing is added by itself: `Add to the list` makes an entry, and `Save` stores it.

### Entries by package URL
The window `Package exclusions` has a second kind of entry. It is compared with the whole package URL and holds packages back from [BEAR enrichment](/integrations/bear), from [registry hash lookups](/workflows/regulatory-packages#hashes-from-package-registries), or from the report of [license violations](/workflows/license-compliance#license-violation-ignore-patterns). These entries never act on a Dependency-Track, and they act whether or not the organization uses an internal one.

| Entry | Acts on | A package matches when |
|---|---|---|
| Package URL contains | Enrichment: not sent to the enrichment service | the package URL as the SBOM writes it contains the text |
| Package URL contains | Registry hashes: not looked up at the package registry | the package URL, as written or decoded, contains the text |
| Package URL matches the regular expression | License violations: not reported | the whole package URL matches the Java regular expression |

The text in `Package URL contains` is compared without regard to case, and one entry can act on enrichment, on registry hashes, or on both.

- Enrichment compares with the package URL as the SBOM writes it. Registry hash lookups also compare with the decoded package URL. For an npm scope, `@acme/` stops registry hash lookups for both spellings and enrichment only where the SBOM writes `@`; add `%40acme/` for the other.
- A regular expression must match the whole package URL. It hides license violations only; security and operational violations have [ignore patterns of their own](/workflows/auditing-findings#violation-ignore-patterns) in the organization settings. Some characters are written differently than in the findings, see [Special characters in a PURL](/workflows/license-compliance#special-characters-in-a-purl).
- An entry by namespace or name acts on the internal Dependency-Track only. It does not stop enrichment or registry hash lookups. To keep a private npm scope from all three, enter the namespace `@acme`, and the texts `@acme/` and `%40acme/`.
- Packages whose package URL contains `pkg:generic/` are never sent to the enrichment service. This is built in and not in the list.

**While something is not set up.** An entry can act on enrichment only once the organization has a [BEAR integration](/integrations/bear): the first skip patterns are entered together with it, and they are removed when it is deleted. An entry for registry hashes is kept while the lookups are off and acts when they are on.

**The numbers.** Each entry says, for each place it acts on, how many of the organization's packages it matches in the package URLs ReARM has stored. ReARM stores them without most qualifiers, so an entry on a qualifier such as `repository_url` can act and still match none there. An SBOM can also spell a package URL differently than ReARM stores it, so the number is no promise about one package. An entry that matches everything gets a warning.

**From when a change acts:**

- Enrichment: from the next SBOM on. An SBOM whose enrichment has begun is finished with the old patterns. What was sent before stays sent, and licenses filled in before stay. After an entry is removed, SBOMs that were enriched in the meantime keep their gaps until somebody has them enriched again.
- Registry hashes: a package that already waits for its lookup can still be asked for after the save. Hashes found earlier for a package that matches are left out of the SBOMs ReARM serves from then on. After an entry is removed, its packages can be looked up with the next release SBOM, or when somebody starts a lookup.
- License violations: when ReARM next reads the results from Dependency-Track. Until then the violations stay as they are.

When an entry for enrichment or registry hashes is removed, the names of its packages can be sent outside the installation, which cannot be undone.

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
| `The last download of vulnerability data from ... failed` | The reason is in the log of Dependency-Track's API server. Check that the API server can reach the hosts listed in the [chart README](https://github.com/relizaio/rearm/tree/main/deploy/helm/rearm-helm#internal-dependency-track) and, for GitHub, that the token is valid. Until every source was downloaded completely once, ReARM tries again every hour; after that Dependency-Track tries again daily. A restart of the backend starts the download at once. |
| `Vulnerability data is not complete two hours after the configuration was applied` | Look for a failed download. If there is none, the connection may be slow. Components that are scanned for the first time [stay on `Scan pending`](#what-it-finds-and-what-it-misses) until the data is complete. |
| `Dependency-Track has not marked its stored packages by the package exclusions` | Of the packages uploaded earlier, those newly [listed](#private-packages) are still sent to Trivy, and those taken off the list are still not checked by Trivy. ReARM keeps trying; the backend log has the details. |
| `The instance was configured by a newer ReARM version` | This follows a return to an older ReARM version. The older version leaves the configuration as it is. If the [package exclusions](#private-packages) of an organization are not on the instance, its uploads wait and its SBOM checks are refused until the newer version runs again. |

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
An organization that never had an external Dependency-Track integration uses the internal instance from the moment one is assigned to it. An organization that has an integration, or had one and deleted it, uses the internal instance only after `Use the internal Dependency-Track` is pressed on its Integrations page, also when the instance is assigned later or by itself. Deleting the integration stops its scanning and does not switch it: see [Moving from your own Dependency-Track](#moving-from-your-own-dependency-track-to-the-internal-one). Global administrators assign organizations in System Settings (`/sysSettings`), under `Internal Dependency-Track`. ReARM shows each organization only its own results.

- **An installation with one organization** needs no assignment by hand: ReARM assigns the instance named `default` to it, and System Settings shows `(assigned automatically: the only organization)`. ReARM decides this once, as soon as the instance is configured and an organization is in use. If several organizations are in use at that moment, it assigns none. It does not assign organizations that are created later. The built-in organization `User Organization` counts as in use only when it has a user or a component. If the organization has an external Dependency-Track, or had one, it is scanned on the instance only after `Use the internal Dependency-Track` is pressed.
- **Exclusive or shared.** An instance is `Exclusive` at first: one organization can use it. A global administrator can set it to `Shared`, and several organizations can then use it. See [Sharing an instance](#sharing-an-instance).
- **An organization without an instance** is not scanned, unless it has an external Dependency-Track. Its administrators see a warning in ReARM, and System Settings lists it as not scanned. A global administrator can assign it an instance, or an organization administrator can connect an [external Dependency-Track](#using-an-external-dependency-track-instead). If it had an external Dependency-Track before, the assignment alone does not start the scanning: one of its administrators then presses `Use the internal Dependency-Track`.
- **ReARM Community Edition** has one organization, `User Organization`. It gets the instance `default` by itself once it has a user or a component. `Assign organization` lists no organization there, so do not set the instance to shared before it is assigned, and do not remove the assignment: it cannot be given back in System Settings.

::: tip Where people can register themselves
On an installation with several organizations where people can register themselves, set the instance named `default` to shared, or assign it, before you open the registration. Otherwise the first organization created gets it. Leaving the instance exclusive does not prevent that. Once you have set it to shared, ReARM assigns no organization by itself: assign each one, your own included, with `Assign organization`.
:::

Instances are created in the deployment configuration (the Helm values or the Compose overlay), not in ReARM; the [chart README](https://github.com/relizaio/rearm/tree/main/deploy/helm/rearm-helm#internal-dependency-track) describes the list of instances. One more instance is one more Dependency-Track API server (about 2 GB of memory and 4 cores) with its own database (4 GB or more) and its own copy of the vulnerability data. If an instance is taken out of the deployment configuration, its organizations are not scanned by an internal Dependency-Track until they are assigned to another one.

### Who manages what

| What | Who | Where |
|---|---|---|
| Which instances exist | whoever deploys ReARM | the deployment configuration |
| Scanning settings: vulnerability sources and analyzers | ReARM, with what the deployment configuration sets. They are the same for every instance, and nobody can change them in ReARM | the deployment configuration |
| Which organization uses which instance, and whether an instance is shared | global administrators | System Settings |
| Resetting an instance, or having everything on it checked again | global administrators | System Settings |
| The [license policy](#license-policy) of an instance | the administrators of every organization that is assigned to it, and global administrators | the organization's Integrations page; System Settings |
| The [package rules](#package-rules) of an instance (ReARM Pro) | the administrators of every organization that is assigned to it, and global administrators | the organization's Integrations page; System Settings |
| The [package exclusions](#private-packages) of an organization | the organization's administrators | the organization's Integrations page |
| Using an external Dependency-Track instead | the organization's administrators | the organization's Integrations page |

On the Integrations page of an organization that uses an internal instance, the Dependency-Track card reads `Internal Dependency-Track (managed by ReARM)`. Below that, the organization's administrators see the name of the instance, whether it is `Shared`, and its state. When the instance is ready, the icons on the card act on the data of this organization only:

- `Synchronize D-Track Projects` reads the results from Dependency-Track again;
- `Force re-upload all data to D-Track` uploads all SBOM data again. It is heavy, and meant for recovery only;
- `Ask Dependency-Track to check this organization's components again` has the components checked again, without an upload.

Only the administrators of an organization see its Integrations page.

### Assigning, moving and removing an organization
These buttons are at each instance in System Settings. ReARM says what a change does and asks before it makes it.

- **Assign:** `Assign organization` on the instance. An exclusive instance offers it only while no organization is assigned.
- **Move:** the same button, on the instance the organization is to use. Organizations that already have an instance are listed with its name, for example `(on default)`.
- **Remove:** `Remove` beside the organization.

What happens to scanning:

- **Assigned or moved.** The organization's SBOM data is uploaded to the new instance and scanned there. Findings stay visible until the new results replace them. This does not happen by itself for an organization that has an external Dependency-Track, or had one and has not pressed `Use the internal Dependency-Track` since.
- **Removed.** The organization is not scanned any more, unless it has an external Dependency-Track. Findings already stored stay and are no longer updated.
- **External Dependency-Track.** An organization that has one can be assigned an instance too. It goes on using the external one until one of its administrators presses `Use the internal Dependency-Track`. Deleting the external integration does not switch it.

What happens to the [license policy](#license-policy):

| The organization | To an exclusive instance | To a shared instance |
|---|---|---|
| had no instance | It starts with the policy kept for it from earlier, or with none. | The policy of the instance applies. A policy kept for it from earlier is removed. |
| comes from an exclusive instance | Its policy moves with it. | The policy of the instance applies. Its own policy is removed. |
| comes from a shared instance | It starts with a copy of the policy of the instance it left. | The policy of the new instance applies. |

When an organization is removed from an instance of its own, its license policy is kept and applies again when the organization is given an instance of its own. When it is removed from a shared instance, a copy of that instance's policy is kept in the same way. A kept policy is not shown anywhere while the organization has no instance. An exclusive instance that its organization left has no license policy; that of a shared instance stays.

The [package rules](#package-rules) (ReARM Pro) go where the license policy goes. Removed rules cannot be brought back, so copy them first if they are still needed: see [what happens to the rules](/integrations/dtrackPackageRules#when-an-organization-is-assigned-moved-or-removed).

::: warning Before you give an instance to a different organization
Projects of an organization can remain in the instance it left. ReARM never shows them to another organization. If the previous organization's data must not stay in the instance, [reset the instance](#when-an-instance-is-refused) first. Do so too if it had listed [private packages](#private-packages).
:::

### Sharing an instance
`Set to shared` lets several organizations use the instance. If an organization is assigned already, its license policy becomes the common one, and so do its package rules (ReARM Pro). They then share:

- **its capacity;**
- **one license policy.** The administrators of every organization on the instance can change it, and each change applies to all of them. Members of every organization on the instance are allowed to read it;
- **one list of [package rules](#package-rules) (ReARM Pro).** The administrators of every organization on the instance can read, change and delete all of them, and each change applies to all organizations. Members of all these organizations can see the names of the rules on violations. See [package rules on a shared instance](/integrations/dtrackPackageRules#on-a-shared-instance);
- **its name.** It is shown to the administrators of every organization on the instance. Do not name an instance you intend to share after one of the organizations.

The [package exclusions](#private-packages) of an organization are not applied on a shared instance.

`Set to exclusive` is offered when at most one organization is assigned. The license policy then stays with that organization. If no organization is assigned, the policy is removed. The same happens to the package rules (ReARM Pro).

### License policy
A license policy says which licenses are allowed and which are denied. A component that breaks it gets a license violation, which ReARM shows and counts like any other [license violation](/workflows/license-compliance). Without a policy the instance reports none, unless a [package rule](#package-rules) of type `License` is set (ReARM Pro).

An instance has one license policy, and it applies to every organization that uses the instance. An organization that is alone on its instance has a policy of its own; organizations on a shared instance have one together. Each organization can [accept or ignore violations](#accepting-or-ignoring-a-violation) for itself.

- **Who edits it.** The administrators of every organization that is assigned to the instance, with `Edit` under `License policy` on the Dependency-Track card of the organization's Integrations page, and global administrators, with `Edit` under `License policy` in System Settings (`/sysSettings`). On a shared instance a change made by one organization's administrator applies to all organizations that use it. An exclusive instance needs an organization before it can have a policy.
- **Who sees it there.** The same administrators. Both pages show a one-line summary, when the policy was last changed and [whether it is in effect](#after-you-save); `Edit` opens the whole list.
- **Two people at once.** If somebody else changed the policy after you opened the editor, or the organization was moved to another instance, your save is refused and nothing is overwritten. What you entered stays on the screen until you press `Discard my changes and reload` or `Cancel`.

An organization that needs a license policy nobody else's administrators can change must have an instance of its own. Global administrators can change every policy.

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
- A name that was removed from the list can stay known to Dependency-Track as a license, because components use it. It is then treated like any other license that is not on the list. The number of such names is shown with the policy. After more than 50 names are removed at once, that number can include names that no component uses: ReARM removes at most 50 with each change of the policy. Such unused names have no effect on the results.

#### How long the list can be
Dependency-Track limits the length of the list, separately for the allowed and the denied licenses. Each of these fits on one side:

- all 699 SPDX licenses the editor offers, and 45 names of 40 characters;
- 625 names of 40 characters;
- 256 names of 255 characters, the longest name allowed.

A longer list is refused when you save it, and the stored policy stays as it was.

#### After you save
ReARM applies the policy within about a minute and then has Dependency-Track check every component again. No new SBOM upload is needed. The state is shown with the policy, on the organization's Integrations page and in System Settings:

| State | Meaning |
|---|---|
| `INSTANCE_NOT_READY` | The instance is not ready. The policy is applied when it is. |
| `PENDING` | The policy is saved and not applied yet. |
| `FAILED` | The policy could not be applied yet. ReARM keeps trying; the reason is shown below the state. If the reason is the list itself, change the list. |
| `REEVALUATING` | The policy is applied and components are being checked again. Violations shown may be out of date. |
| `IN_EFFECT` | The policy is in effect. The counts on releases can take a few more minutes to follow. |

- **Violations are kept in the meantime.** While a policy is being applied or cannot be applied, license violations already found stay, also those the new policy no longer reports. They are replaced when the components have been checked with the new policy.
- **Components that are scanned for the first time** wait for the policy. A release with such a component stays on `Scan pending`, also for its vulnerabilities, on a shared instance in all organizations. The wait ends when the policy is applied and the component was checked with it. If the state stays `FAILED`, correct the list or what the reason names.
- **An instance that another organization used before.** For the first minutes after an organization is given such an instance, its components can show license violations of the earlier organization's policy. They disappear when ReARM has applied the organization's own policy, or removed the earlier one, and the components have been checked again. They stay longer while the state is `FAILED`. What a rule did in the meantime because of them, such as rejecting a release or sending an email, is not taken back. To avoid this, assign the next organization only when System Settings shows the state `IN_EFFECT`, or no state at all, under `License policy` of the instance.
- **Turning it off.** With `Not enforced`, ReARM removes the policy from the instance, and its license violations go away after the components have been checked again.
- **ReARM keeps the instance in line.** While a policy is enforced, ReARM compares the instance with it every hour, repairs what was changed, and deletes every policy it did not create. After the instance is reset and set up again, ReARM puts the policy back by itself.

#### Accepting or ignoring a violation
The policy is the same for every organization on the instance. For itself, an organization can:

- **Accept a violation** with a [finding analysis](/workflows/auditing-findings#auditing-triaging-findings-creating-an-analysis) for a release, a branch, a component or product, or the whole organization. In the state False Positive, Not Affected or Resolved the violation stays in the list of findings as closed and is no longer counted. The analysis is for one version of a package and covers its license violation whatever the license is; a new version of the package is a new violation.
- **Ignore packages** with the [license violation ignore patterns](#entries-by-package-url) under `Package exclusions`. A pattern is compared with the purl of the component, not with its license. Write `@` where ReARM shows `%40`, and see [the other special characters](/workflows/license-compliance#special-characters-in-a-purl). An ignored violation is neither shown nor counted, from the next time ReARM reads the results from Dependency-Track. A new pattern does not remove a violation that is [kept](#after-you-save) while a policy is not applied yet; it does so once the component has been checked with the policy.

Neither works for a component that has only a CPE and no purl: its violation stays and is counted, even if an analysis was saved for it.

#### Organizations with an external Dependency-Track
The license policy does not apply to them. An organization that has been assigned an internal instance and still uses its external Dependency-Track can already set the license policy of that instance, on the same card. It applies to the organization from the moment it uses the internal instance. ReARM writes no policy to an external Dependency-Track; set the policies there, as described in [License Compliance](/workflows/license-compliance#guide-to-setting-up-license-policies-in-dependency-track).

### Package rules
::: warning ReARM Pro only
:::

A package rule reports packages by other things than their license, for example by name, version or known vulnerabilities. A package that matches gets an operational, security or license violation with the name of the rule. The rules are written by the administrators of every organization that is assigned to the instance, on the organization's Integrations page, and by global administrators in System Settings (`/sysSettings`). In both places they are below the license policy. The rules apply to every organization that uses the instance.

An organization that needs package rules nobody else's administrators can read or change must have an instance of its own.

[Package Rules](/integrations/dtrackPackageRules) describes how to write a rule, what it can read, what the states mean, what organizations on a shared instance should know, and what happens to the rules when an organization is assigned, moved or removed.

### Using an external Dependency-Track instead
An organization administrator clicks `Use an external Dependency-Track instead` on the Dependency-Track card, or `Add` if the organization has no instance, and fills in the form as described in [ReARM Part](#rearm-part). The organization's SBOM data is then uploaded to the external instance, and the organization no longer uses the internal one. An assignment to an internal instance stays, for the time after the external integration.

**Deleting the external integration stops scanning,** whether or not the organization is assigned to an internal instance. ReARM says so before it deletes the integration.

- Findings already stored stay and are no longer updated.
- Nothing scans the organization until an integration is entered again, or an administrator of the organization presses `Use the internal Dependency-Track`. That button is there only if an internal instance is assigned.
- Projects on the external Dependency-Track are not removed.

**To change the address or the key,** delete the integration and add it again. Note the address before you delete, because ReARM does not show it, and have a key at hand. In between the organization is not scanned, and nothing is uploaded to the internal instance.

**Turning scanning off.** An administrator of an organization that uses an external Dependency-Track turns its scanning off by deleting the integration. For an organization that uses an internal instance, a global administrator removes the assignment in System Settings. Findings stored so far stay. Release rules, approvals and exported vulnerability reports go on using them, and new vulnerabilities are not found.

ReARM does not accept an external integration whose URL points at an internal instance, or whose URL does not have the form given in [ReARM Part](#rearm-part), and answers `This Dependency-Track URL is not allowed.` An integration that was stored with such a URL is shown as stopped, and the organization is not scanned until the integration is replaced.

### Moving from your own Dependency-Track to the internal one
An organization that uses its own Dependency-Track moves to the internal instance when one of its administrators presses `Use the internal Dependency-Track` on the Dependency-Track card of its Integrations page. The button is there if an internal instance is assigned to the organization. ReARM then removes the integration and uploads the organization's SBOM data to the internal instance. It copies nothing from your Dependency-Track, and it neither stops nor changes it because of the move.

Findings and license violations can differ afterwards. [Moving to the Internal Dependency-Track](/integrations/dtrackMove) says what will differ, how to carry your license policies over before the move, how to compare the result, and how to go back.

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
