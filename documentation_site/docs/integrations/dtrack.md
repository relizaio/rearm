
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

## Internal Dependency-Track
A ReARM installation can run its own Dependency-Track 5 next to ReARM and manage it. It is off by default, and it is turned on by whoever deploys ReARM, for the whole installation:

- with Helm, as described in the [chart README](https://github.com/relizaio/rearm/tree/main/deploy/helm/rearm-helm#internal-dependency-track);
- with Docker Compose, as described in the [Compose README](https://github.com/relizaio/rearm/tree/main/deploy/docker-compose#internal-dependency-track).

Read the warning in the README before you turn it on: a new instance accepts Dependency-Track's default admin account until ReARM has taken it over.

### What it finds, and what it misses
::: warning No findings does not mean no vulnerabilities
The internal Dependency-Track runs with Dependency-Track's default vulnerability settings. Its only source of vulnerabilities is the National Vulnerability Database (NVD), which identifies software by CPE. The GitHub Advisories and OSV sources and the Trivy analyzer are off, and ReARM has no setting to turn them on.

**A component that has a purl but no CPE therefore gets no vulnerability findings.** For example, `log4j-core` 2.14.1 listed in an SBOM only as `pkg:maven/org.apache.logging.log4j/log4j-core@2.14.1` is reported without a single vulnerability, although it is affected by Log4Shell. ReARM shows the scan as done, with zero findings for that component.

Check that the components in your SBOMs carry a `cpe`. If they do not, or if you need the GitHub Advisories, OSV or Trivy, use [an external Dependency-Track](#using-an-external-dependency-track-instead) with those sources turned on.
:::

- **The first minutes.** A new instance starts without vulnerability data and downloads the NVD first. This took about four minutes in our tests and takes longer on a slow connection. A release scanned before the download is complete can miss findings. When it is complete, a global administrator can press `Re-analyze` in System Settings to have everything checked again. The log of the API server says when the download is complete, for example with Helm (`<r>` is the release and `<ns>` its namespace):

  ```bash
  kubectl -n <ns> logs deploy/<r>-dtrack-default-api | grep "Completed mirror"
  ```

- **Policies.** The instance has no policies, so it reports no policy violations.

### What ReARM does on first contact
ReARM connects to the instance within about a minute of the instance answering. It then:

1. replaces the password of the default admin account with a random one, which it does not keep;
2. checks that the instance is new: no other users, teams or API keys, no projects, no policies, and nothing else that differs from a fresh installation;
3. creates its own API key and stores it encrypted.

After that, the instance is `READY`, and nobody can log in to it. Dependency-Track's user interface is not installed: its results are shown in ReARM. Global administrators see the state of the instance in System Settings, under `Internal Dependency-Track`. To open System Settings, add `/sysSettings` to your ReARM address, for example `https://rearm.example.com/sysSettings`.

### Who uses it
Every organization of the installation that has no external Dependency-Track integration uses the instance named `default` as soon as it is ready. All of them share that instance and its configuration; ReARM keeps their projects apart and shows each organization only its own results. An instance with another name is set up, but no organization uses it.

On the Integrations page of such an organization, the Dependency-Track card reads `Internal Dependency-Track (managed by ReARM)`.

### Using an external Dependency-Track instead
An organization administrator clicks `Use an external Dependency-Track instead` on the Dependency-Track card and fills in the form as described in [ReARM Part](#rearm-part). The organization's SBOM data is then uploaded to the external instance, and the organization no longer uses the internal one.

**Deleting the external integration moves the organization back.** Scanning does not stop: the organization uses the internal instance again, and its SBOM data is uploaded there. Projects on the external Dependency-Track are not removed. Findings the external instance reported can disappear from the organization's releases, because the internal instance does not find everything: see [What it finds, and what it misses](#what-it-finds-and-what-it-misses). A single organization cannot turn scanning off while the installation runs an internal instance.

ReARM refuses an external integration whose URL points at an internal instance, with the message `This Dependency-Track URL is not allowed.`

### When an instance is refused
ReARM uses an internal instance only if it was new at first contact, and only as long as its own API key works. Otherwise the state in System Settings is `QUARANTINED`, with the reason, and no organization is scanned through the instance until it is reset. A common cause is that somebody logged in to the instance or changed its password before ReARM did. If you did not do that, find out who did before you reset the instance.

To reset an instance:

1. Delete its database as described in the README you installed it with (the `Upgrading, disabling, resetting` part of the chart README, or `Reset` in the Compose README). No ReARM data is lost.
2. If System Settings (`/sysSettings`) shows the instance as `QUARANTINED`, press `Reset` there. Press it only after the database is deleted: an instance that still has its old database is refused again.
3. An instance that was `READY` before needs no click: ReARM notices the new database within about ten minutes and sets the instance up again.

ReARM then uploads the SBOM data of every organization that uses the instance again. The new instance downloads the NVD again as well, so the note on the first minutes above applies.

### Other ways to deploy an instance
ReARM refuses an external integration whose URL has the host name of an internal instance's URL, or resolves to an address that host name resolves to. It does not know other addresses that lead to the same API server (in Kubernetes: the pod behind the Service) and does not refuse them, so keep the instance reachable by the ReARM backend only.
