# Auditing Findings

## Description

ReARM aggregates security and compliance findings from your release artifacts and provides a structured workflow to triage, document, and suppress them. Findings are grouped into three types:

- **Vulnerability** - a known CVE or security vulnerability in a dependency
- **Violation** - a policy violation (license, security, or operational) detected by Dependency-Track
- **Weakness** - an integration or a code-level weakness identified for example by a SAST or DAST tool (CWE-based)

This page covers how to view, triage, and manage all finding types. For license-specific setup and viewing, see [License Compliance](./license-compliance). For bulk-applying triage decisions from VEX (Vulnerability Exploitability eXchange) documents — vendor-supplied or self-authored — see [Importing VEX](./importing-vex).

## Where Findings Appear

### Overview

Findings are displayed in multiple places throughout the ReARM interface to provide comprehensive visibility and management capabilities. Usually findings are shown per release or per artifact using colored circles. Each component row displays colored circles for:

- Critical / High / Medium / Low / Unassigned vulnerabilities
- License violations
- Security violations
- Operational violations

Click any circle to open the **Findings Modal** for that release or artifact, pre-filtered to the selected severity or violation type.

On the release page, the circles are followed by:
- a **KEV** circle that counts known exploited vulnerabilities;
- **CVSS** and **EPSS** pills with the release's highest score and highest exploit probability. Click a pill to open the Findings Modal sorted by that column.

### How a Vulnerability's Severity Is Chosen

Several sources can rate one vulnerability, and they can disagree. ReARM takes the severity from the first of these that gives one:

1. A triage analysis that sets a severity (the narrowest scope wins: release, branch, component, organization)
2. NVD
3. GitHub Advisories
4. OSV
5. VulnDB
6. Any other source

The release counts, filters and approval conditions use this order. Vulnerability notifications use the same order of sources (2 to 6); your analyses then set the severity they are routed on, the narrowest scope first (see [Notifications](/configure/notifications#filters-severity-and-routes)). A source that gives no severity, or Unassigned, gets one from its own CVSS score (or from its vector when no score is given) before the next source is asked, from CVSS v4, else v3, else v2: 9.0-10.0 is Critical, 7.0-8.9 High, 4.0-6.9 Medium, 0.1-3.9 Low; CVSS v2 has no Critical, so 7.0-10.0 is High there. When one source has several advisories for the vulnerability, the most severe one counts. In the Findings Modal, hover the info icon next to a vulnerability's severity to see each source's rating in this order (GitHub shows as GHSA).

### Dashboard (Home)

The Home dashboard shows findings in several locations:

1. **Findings Over Time** - Shows the trend of findings over time for the whole organization. Findings here are shown using a line chart with points for each day. Points are clickable and would open the **Findings Modal** for that specific day filtered by the selected severity or violation type.

![Findings Over Time Widget on the Home Page](./images/home_findings_over_time.png)

2. **Most Vulnerable Components Widget** - Shows the components with the highest finding counts in your organization. 

![Most Vulnerable Components Widget on the Home Page](./images/home_most_vuln_components.png)

3. **Most Recent Releases Widget** - Shows the most recent releases in your organization.

![Most Recent Releases Widget on the Home Page](./images/home_most_recent_releases.png)

### Findings Modal

The Findings Modal is accessible from release views, component views, and the dashboard. It shows a combined table of all findings for a given scope. Each row includes:

- **Type** tag - Vulnerability, Violation, or Weakness
- **Issue ID** - CVE ID, CWE ID, or violation type (i.e. "LICENSE").
  - Clicking a vulnerability ID opens its [details](#vulnerability-details); other IDs link to the upstream advisory where applicable.
  - A **KEV** tag marks a known exploited vulnerability; click it to see which KEV catalog lists it.
- **PURL or Location** - [PURL](https://github.com/package-url/purl-spec) of the dependency or code location
- **Severity** tag (for vulnerabilities and weaknesses)
- **Score** - the finding's headline CVSS score: CVSS v4, else v3, else v2.
  - Hover to see all of the finding's scores.
  - A **computed** tag means the source published only a vector, and ReARM calculated the score from it.
- **EPSS** - the probability that the vulnerability is exploited in the next 30 days, from FIRST's Exploit Prediction Scoring System. Hover for its percentile.
- **Fixed in** - the version that fixes the finding; see [Fix Versions](#fix-versions)
- **Details** - additional details about the finding, including aliases alternative IDs (e.g., GHSA aliases for CVEs), reported License for License violations
- **Sources** - list of sources that reported the finding (specific Releases and Artifacts where finding was discoverd)

The switches above the table filter it:
- **Show closed** and **Show open** - closed findings (state `FALSE_POSITIVE`, `NOT_AFFECTED` or `RESOLVED`) are shown as strikethrough.
- **KEV Only** - only known exploited vulnerabilities.
- **Has Fix** - only findings whose advisory names a version that fixes them.
- **Group by Component** - one row per component; see [Grouping by Component](#grouping-by-component). ReARM remembers the choice.

Use **Export** to download the findings as a PDF report or as a CycloneDX 1.6 BOV (JSON) document.

![Findings Modal](./images/findings_modal.png)

#### Fix Versions

The **Fixed in** column comes from the affected version ranges in the vulnerability's advisories. ReARM fetches them from Dependency-Track when it first stores the vulnerability, and refreshes them nightly.
- For each finding, ReARM places the package's version within the ranges for that package, using the package ecosystem's version ordering. This is the same library Dependency-Track uses.
- For a Debian package, only the ranges for the finding's own Debian release count.

A cell shows:

| Cell | Meaning |
|---|---|
| a version, e.g. `2.17.1` | The advisory says this version fixes the finding. |
| `> 2.4.1` | The advisory says versions up to 2.4.1 are affected, and names no fixed version. |
| `no fix yet` | The advisory names no fixed version yet for this package. |
| `-` | No fix version could be read. Hover for the reason: the advisory has no ranges for this package yet, the version is outside the advisory's affected ranges (the finding matched by name only), or the version cannot be placed in the ranges. |

Hover over a cell to see the sources (for example, GitHub or OSV) whose ranges gave the answer.

#### Grouping by Component

With **Group by Component** on, the table shows one row per affected component, with:
- its findings by severity;
- the worst score and the highest EPSS among them;
- the **Bump to** version;
- its KEV count and total.

Expand a row to see its findings. Column filters still apply to the findings inside each group, and the line above the table says which filters are active.

**Bump to** is the one version of the component that fixes the most of the group's findings, for example `5.2.17 fixes 32 of 32`.
- **How the count works:**
  - ReARM checks each candidate version against every advisory for the component. A version fixes a finding only when it is outside all of that finding's affected ranges, not merely past the fix the finding lists.
  - The count covers the findings the filters leave visible.
- **Leaving the current major version:** when the bump does, a second line shows the best version that stays on it, for example `within 2.x: 2.2.24 fixes 18`. When no version on the current major fixes any of them, it shows `no fix on 19.x`.
- **What stays affected:** hover over the cell to see the findings the bump leaves affected, grouped by reason, such as no fix yet or no range data.
- **Which findings it fixes:** in the expanded findings, a check mark next to the **Fixed in** version marks each finding the bump fixes.

#### Vulnerability Details

Click a vulnerability's Issue ID, or an alias in **Details**, to open its details panel. It shows:
- the title and description;
- every score (CVSS, EPSS, OWASP Risk Rating) with its vector, sub-scores and source;
- the CWEs;
- the publication dates, aliases and references.

The panel also covers the affected versions and the finding's fix:
- **Affected versions** lists, for each package, the affected versions as a [vers](https://github.com/package-url/vers-spec) range, with a copy button and the sources that publish it. **Show source bounds** shows the ranges as each source wrote them.
- When the panel is opened from a finding's Issue ID, **This finding** shows the finding's package and its fix version.
  - The package ranges that fix came from are tagged **this finding**.
  - Opened from an alias, the panel leaves this line out, because the finding's fix comes from its own record.
- Users with write access to the organization can click **Refresh from Dependency-Track** to fetch the record again, affected versions included.

### Changelogs

Findings are present in various changelogs across the application, including:

- Release changelogs
- Component changelogs
- Organization-wide changelog on the home page
- Perspective-wide changelog on the home page (ReARM Pro only)

### Finding Analysis Page

The **Finding Analysis** page (accessible from the main navigation using the bug icon) provides a centralized table of all analysis records. Use this view to audit triage progress and manage findings across all components, branches, and releases. This table may be filtered by component, branch, release, or perspective (ReARM Pro only).

![Findings Analysis Page](./images/finding_analysis_page.png)

## Auditing (Triaging) Findings (Creating an Analysis)

To triage a finding, create a **Finding Analysis** record. This documents your organization's assessment of the finding and optionally suppresses it from active counts.

ReARM supports multiple analysis records for the same finding per different scopes. A broader scope covers all narrower scopes within it. When filters are active in the Finding Analysis view, only the scopes that do not already have an analysis record are offered when creating a new one. Those scopes are:

| Scope | Applies To |
|---|---|
| **Organization** | All components and releases in the org |
| **Component / Product** | All branches and releases of a specific component |
| **Branch / Feature Set** | All releases on a specific branch |
| **Release** | One specific release only. Note, however, that this would propagate accordingly to any bundle that this release is a part of |

A **Finding Analysis** record can be created from the Findings Modal or from the Finding Analysis page.

1. Creating from the Findings Modal
   - Click the **edit icon** next to any finding in the Findings Modal. This opens the "Finding Analysis Records" dialog. It may have existing records if previuos analysis were made for this specific issue ID and location. If such records exist you may click on the edit icon in the Actions column to update analysis. Note that previous analysis would be preserved as well for audit purposes.
   - If there are available scopes, you will see Add Scope button at the bottom of the dialog. Click it to add a new scope to the analysis.
2. Creating from the Finding Analysis page
   - In the Finding Analysis page, available scopes are based on the filters selected for findings. I.e., if no filters are chosen for Component/Product, you will only have access to Organization-wide scope. If filters are chosen for Component/Product, you will have access to this specific Component or Product and Organization-wide scopes. If filters are chosen also for Branch/Feature Set, you will have access to this specific Branch/Feature Set, Component/Product and Organization-wide scopes. If filters are chosen also for Release, you will have access to this specific Release, Branch/Feature Set, Component/Product and Organization-wide scopes.
   - Click the **edit icon** next to any finding in the Finding Analysis view. If no analysis exists yet, this opens the **Create Finding Analysis** dialog. If an analysis already exists, it opens the **Update** dialog. If an analysis exists and there are available scopes, you will see **plus icon** next to the analysis record. Click it to add a new scope to the analysis.

![Create Finding Analysis Dialog](./images/create_finding_analysis.png)

### Analysis Fields

When creating or updating a finding analysis, you will be able to work with the following fields:

| Field | Description |
|---|---|
| **Finding ID** | The CVE, CWE, or violation identifier - pre-filled, read-only |
| **Finding Aliases** | Alternative IDs - pre-filled from SBOM data, editable |
| **Finding Type** | `VULNERABILITY`, `VIOLATION`, or `WEAKNESS` - pre-filled |
| **Location** | PURL of the affected dependency or code path - pre-filled |
| **Location Type** | `PURL` or `CODE_POINT` - auto-detected |
| **Scope** | Level at which the analysis applies (see below) |
| **Analysis State** | Your triage decision (see below) |
| **Justification** | Reason for the decision - may be mandatory (see Admin Settings) |
| **Severity** | Optional severity override |
| **Details** | Free-form notes |
| **Discovery method** | How the finding was found: SBOM analysis, security testing, supplier notification, external report or internal review; shown once a state other than In Triage is chosen (ReARM Pro only) |
| **Risk level** | High, Medium, Low or Negligible; shown for an exploitable or resolved finding (ReARM Pro only) |
| **Risk controls** | Up to ten risk controls, each a kind (design, compensating or labeling; a planned update recorded before is kept and shown as Planned update (not yet in place)) and a one-line description; shown for an exploitable or resolved finding (ReARM Pro only) |
| **Residual risk conclusion** | Acceptable (controlled risk) or Not acceptable (uncontrolled risk): your risk management decision for the device with its controls in place; shown for an exploitable finding (ReARM Pro only). Printed in the vulnerability assessment summary of a regulatory package (fda/); not included in the VDR or VEX |
| **Update plan** | How the fix reaches devices in the field: No update needed (offered only with Acceptable), Regular update cycle, or Out-of-cycle update, as soon as possible. A Not acceptable conclusion always has an out-of-cycle update: ReARM sets it and refuses another. Shown for an exploitable finding (ReARM Pro only). Printed in the vulnerability assessment summary of a regulatory package (fda/); not included in the VDR or VEX |
| **Residual risk rationale** | Why the residual risk is or is not acceptable; shown for an exploitable finding (ReARM Pro only). Printed in the vulnerability assessment summary of a regulatory package (fda/); not included in the VDR or VEX |
| **Risk file reference** | Optional, one line: where your security risk management file records the conclusion; shown for an exploitable finding (ReARM Pro only). Printed in the vulnerability assessment summary of a regulatory package (fda/); not included in the VDR or VEX. Do not enter internal links or credentials |

In ReARM Pro a residual risk conclusion, its rationale, the risk file reference and the update plan are recorded on a release, branch or component analysis, not on an organization-wide one: the dialogs do not offer them at Organization scope, and the server refuses a write that sends them there. An organization-wide analysis recorded with a conclusion before this change keeps it; it can be withdrawn (see below), and an import or a state change keeps it. The Create dialog starts at the component scope when a component is in view, else at the release.

### Analysis States

| State | Tag Color | Meaning |
|---|---|---|
| **In Triage** | Warning | Under review, no decision yet |
| **Exploitable** | Error | Finding is confirmed and actively exploitable |
| **False Positive** | Success | Finding does not apply, should not have been reported in the first place - **suppresses** the finding |
| **Not Affected** | Info | Component is not affected - **suppresses** the finding |
| **Resolved** | Success | The finding was fixed in this component - **suppresses** the finding |

Findings in `FALSE_POSITIVE`, `NOT_AFFECTED` or `RESOLVED` state are **suppressed** and excluded from active finding counts. The screens call such a finding closed; the API, the package settings and the VDR/VEX options keep the word suppressed.

Confirm and Finalize of a regulatory package need every finding of the release assessed: not in triage, with a discovery method, and what its state asks for (a justification or an explanation for Not Affected and False Positive, an explanation for Resolved, and a risk level, at least one risk control, a response, recommendation or workaround, and a residual risk conclusion with its rationale for Exploitable; with an Acceptable (controlled risk) conclusion, also an update plan and at least one risk control that is not a planned update (a planned update does not control the risk until it ships)); a known exploited finding also needs an explanation. See [Readiness rules](./readiness-rules). An assessment that was never given a discovery method, such as one made before ReARM's analysis dialogs offered the field or created by a VEX import, has none until one is set.

In ReARM Pro the analysis dialogs mark with * the fields this asks for in the chosen state, list what is still missing above the buttons, and say it again when you save; saving is never blocked. With Acceptable and labeling as the only control in place, the dialog asks you to check that your risk management file supports that conclusion; this is a prompt, not a missing field. While FDA premarket is not offered to the organization, the dialogs say what a complete assessment still needs without naming the regulatory package. The readiness rows Every finding has an assessment and Known exploited (KEV) findings are assessed count the findings per missing field, and their Assess findings button opens the findings list showing only the findings the row names.

### Withdrawing a residual risk conclusion

In ReARM Pro a residual risk conclusion recorded by mistake, at the wrong scope, or made obsolete by new information can be withdrawn. In the Update dialog of the analysis, **Withdraw conclusion** (under the residual risk fields, shown when the record holds a conclusion) asks for a reason and then clears the residual risk conclusion, its rationale, the risk file reference and the update plan of that record. The discovery method, risk level, risk controls and the VEX statement (state, justification, details, responses, recommendation and workaround) are kept. The reason is required, at most 2048 characters, and holds no control or format character (TAB, LF and CR allowed) and no URL with a user name or password in it.

The withdrawal adds an entry to the analysis history with the reason and who withdrew it; the earlier entries, including the one with the withdrawn conclusion, are kept unchanged. It is allowed at every scope (release, branch, component, organization) for users with the Finding Analysis Write permission, and in every state; the dialog offers it while the state is Exploitable. A later update can record a conclusion again, except on an organization-wide analysis, where it is recorded on the release, branch or component instead.

An exploitable finding whose conclusion was withdrawn is not completely assessed: the open regulatory package drafts of its releases show it under the readiness row Every finding has an assessment, and Confirm and Finalize are refused, until a conclusion is recorded again (on the release, branch or component when the analysis is organization-wide) or the finding is assessed for the release. Finalized packages, the VDR and the VEX do not change; the reason is never exported.

### Who concluded, and confirming a carried conclusion

In ReARM Pro a residual risk conclusion records who recorded it and when. Any save that sends the residual risk conclusion, its rationale or the update plan records the person who saved and the time, unchanged values included; a save that changes only other fields keeps the earlier record. Confirming an organization-wide assessment for a release records the person who confirmed it. The Update dialog shows the record under the residual risk fields, for example "Concluded by Dana Analyst, 2026-12-03 10:15 UTC"; a conclusion saved with an API key or by automation shows that instead of a name. A conclusion recorded before ReARM kept this record shows the date of the history entry that first held it, marked "derived from history".

When a finding becomes exploitable again after its conclusion was recorded (for example exploitable, then not affected, then exploitable again), the conclusion is carried but must be confirmed or changed. The Update dialog then shows a notice and **Confirm this residual risk conclusion now**; saving with the box ticked records you and the time as the concluder, and changing the conclusion, its rationale or the update plan does the same. Until then the finding counts as not completely assessed ("residual risk conclusion confirmed since the finding became exploitable again" is missing): the open regulatory package drafts of its releases show it under the readiness row Every finding has an assessment, and a regulatory package cannot be finalized. Saving without the box is not blocked. Withdrawing the conclusion (above) ends the carried conclusion; the residual risk conclusion and rationale are then missing instead.

### Awareness date

In ReARM Pro, when a finding is first recorded as exploitable, ReARM stores the date your organization became aware of it: the earliest of the date the finding was first seen on the device, a VEX statement received in ReARM, and the first entry of the analysis. The Update dialog shows it with its source, and **Change awareness date** changes it with a required reason; every change stays in the history. The date is not exported in the VDR or the VEX. See [Awareness date](./fda-awareness-date.md).



## Managing Existing Analysis Records

From the **Finding Analysis** view, each record can be:

- **Updated** - change state, justification, severity, or details via the edit icon
- **Expanded** - view the full history of state changes, each with timestamp, state, justification, severity, and details

For **Vulnerability** type findings, an additional **eye icon** allows you to view all releases in the organization affected by the same CVE, helping prioritize remediation.

## Filtering the Finding Analysis View

The Finding Analysis view supports the following filters:

- **Type** - Vulnerability, Violation, or Weakness
- **Component / Product** - filter to a specific component or product
- **Branch / Feature Set** - filter to a specific branch
- **Release** - filter to a specific release version
- **Finding ID search** - free-text search across finding IDs and aliases
- **Show closed** toggle - include or exclude closed analysis records
- **Show open** toggle - include or exclude open analysis records

When component, branch, or release filters are active, the view also surfaces **new findings** from those release artifacts that have not yet been analyzed, allowing you to triage them inline.

## Admin Settings

Organization admins can configure the following under **Org Settings → Admin Settings**.

### Justification Mandatory

Enable **Justification Mandatory** to require users to select a justification when creating any finding analysis. When enabled, the justification field becomes required in the Create Analysis dialog.

### Violation Ignore Patterns

Configure regex patterns to automatically exclude the violations of specific packages from all reports. A pattern is compared with the PURL of the component and must match the whole PURL. Some characters are written differently in a pattern than in the findings, for example `@` where ReARM shows `%40`: see [Special characters in a PURL](./license-compliance.md#special-characters-in-a-purl).

- **License Violation Ignore Patterns** - for license violations; edited under `Package exclusions`, see [Entries by package URL](/integrations/dtrack#entries-by-package-url); refer to [License Compliance](./license-compliance.md) for examples
- **Security Violation Ignore Patterns** - for security violations
- **Operational Violation Ignore Patterns** - for operational violations

Any violation matching a configured pattern is excluded organization-wide. Click **Save Ignore Patterns** to apply the patterns for security and operational violations.