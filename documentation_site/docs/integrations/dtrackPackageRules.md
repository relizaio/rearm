# Package Rules (ReARM Pro)

::: warning ReARM Pro only
Package rules are part of ReARM Pro. ReARM Community Edition does not have them. They need the [internal Dependency-Track](/integrations/dtrack#internal-dependency-track) that ReARM manages.
:::

A package rule says which packages ReARM reports as a violation. It is an expression that is true for the packages to report, for example "packages with this name" or "packages with a known exploited vulnerability". Dependency-Track evaluates the rule. ReARM shows the result on every release that holds the package.

For a list of allowed and denied licenses, use the [license policy](/integrations/dtrack#license-policy). It needs no expression. An instance can have a license policy and package rules at the same time.

## Where the rules are

Each internal instance has one list of package rules, with the title `Package rules (Dependency-Track CEL)`, below its `License policy`. The same list is shown in two places:

| Who | Where |
|---|---|
| the administrators of every organization that is assigned to the instance | the Dependency-Track card on the organization's Integrations page |
| global administrators | System Settings (`/sysSettings`), at the instance under `Internal Dependency-Track` |

- **The rules apply to every organization that uses the instance.** An organization that is alone on its instance has rules of its own. Organizations on a shared instance have one list together, see [On a shared instance](#on-a-shared-instance).
- **An exclusive instance needs an organization** before it can have rules. Until then the buttons in System Settings are disabled.
- **Who sees what.** The administrators named above see the whole list, with descriptions and expressions, and when it was last changed. The names of the rules are also shown in the findings list, to every member of the organization who can see the release. So do not write anything confidential in a name.

An organization with an external Dependency-Track is not checked with package rules. ReARM writes nothing to an external Dependency-Track. Create policies in that Dependency-Track itself. If the organization is also assigned to an internal instance, its administrators can already edit the rules of that instance. They apply to the organization from the moment it uses the internal instance.

## On a shared instance

Several organizations can use one [shared instance](/integrations/dtrack#sharing-an-instance). They then have one list of rules:

- **Everybody edits the same list.** The administrators of each organization can read, change and delete every rule, also those that others wrote.
- **Every rule applies to all.** It is checked on the packages of every organization, and its violations appear on the releases of all of them. Members of all these organizations can see the names of the rules on violations.
- **The limits are shared.** The number of rules and [the work they need](#how-much-work-a-rule-needs) are counted for all organizations together.
- **Violations can disappear for all.** When a rule is switched off or deleted, or changed so that it no longer matches a package, its violations go from the releases of all these organizations. ReARM rules that rely on them can then pass.
- **After most changes everybody waits.** The packages of every organization are checked again, see [After you save](#after-you-save).

An organization that needs package rules nobody else's administrators can read or change must have an instance of its own. Global administrators can read and change the rules of every instance.

Do not put names of internal packages, suppliers or registries in the rules of a shared instance. The administrators of the other organizations can read them, also after your organization has left the instance.

If a rule that somebody else needs reports packages you do not want to count, your organization can [accept the violation or ignore the package](#what-releases-show) for itself.

## When an organization is assigned, moved or removed

Global administrators [assign organizations to instances](/integrations/dtrack#assigning-moving-and-removing-an-organization). The package rules then go where the license policy goes:

| The organization | To an exclusive instance | To a shared instance |
|---|---|---|
| had no instance | It starts with the rules kept for it from earlier, or with none. | The rules of the instance apply. Rules kept for it from earlier are removed. |
| comes from an exclusive instance | Its rules move with it. | The rules of the instance apply. Its own rules are removed. |
| comes from a shared instance | It starts with a copy of the rules of the instance it left. | The rules of the new instance apply. |

- **Removed from an instance.** The rules of its own instance, or a copy of the rules of the shared instance, are kept for the organization. They apply again when it is given an instance of its own. They are not shown anywhere until then.
- **What stays behind.** An exclusive instance that its organization left has no rules. A shared instance keeps its rules, also those that administrators of this organization wrote. They can no longer read or delete them there. If such rules hold names of internal packages, ask a global administrator to delete them on the shared instance after the organization has left. A rule that is deleted before is missing in the copy the organization gets.
- **Sharing.** The rules stay when an instance is set to shared, and when it is set to exclusive with one organization on it. If it is set to exclusive without an organization, its rules are removed.

::: warning Removed rules cannot be brought back
ReARM has no page that shows removed rules. Copy the rules of an organization before it moves from its own instance to a shared one, if they are still needed: `Edit` at a rule shows its expression, the list does not. Copy them also before an instance is taken out of the deployment configuration: after that its rules cannot be read. They still move along if the organization is given another instance of its own. The same goes for the rules of a shared instance without an organization, before you set it to exclusive. Rules that are kept for an organization without an instance cannot be copied: they are removed when it joins a shared instance. Give it an instance of its own first if you need them.
:::

**An instance that another organization used before.** ReARM needs about a minute to apply the rules of the new organization, or to remove those of the earlier one, and longer while the state is `PENDING` or `FAILED`. Until then, and until the packages are checked again, releases of the new organization can show violations of the earlier rules. They show no rule name. An organization that joins a shared instance can get new violations as well, and ReARM rules that read them act on them.

## Add a rule

1. Click `Add rule` below the rules.
2. Fill in the form:

   | Field | What to enter |
   |---|---|
   | `Name` | Shown on the violations of the rule. At most 80 characters, no semicolon. Each rule needs a different name; upper and lower case count as the same. |
   | `Description` | Optional, at most 500 characters. |
   | `Violation type` | `Operational`, `Security` or `License`. ReARM counts the violations of each type separately. |
   | `Status` | `Switched on` or `Switched off`. A rule that is switched off is stored, but Dependency-Track does not evaluate it. |
   | `Dependency-Track expression (CEL)` | The expression, at most 4,000 characters. `Examples` offers four to start with. |

3. Click `Save`. If the rule is switched on, ReARM asks you to confirm.

ReARM and Dependency-Track check a new expression before it is stored. This can take up to half a minute.

- **"Refused. Nothing was saved."** Something in the form is wrong. The reason is shown at the field, for an expression with line and column.
- **"The save did not go through."** The rule was not judged, for example because Dependency-Track is not ready. The reason is shown. Your text stays in the form, so you can try again later. You can still switch a rule off, rename it or delete it while Dependency-Track is not ready.

ReARM checks one save with a new expression at a time for each instance, and only a few for all instances together. While others are saving, you can see "Another change of package rules is being checked. Try again in a moment." You can switch a rule off, rename it or delete it meanwhile.

If somebody else changed the rules after you opened the form, or your organization was moved to another instance, the save does not go through either, and nothing is overwritten. Your text stays until you click `Discard my changes and reload` or `Cancel`.

`Edit` and `Delete` are beside each rule. A deleted rule cannot be brought back. To stop a rule for some time, set it to `Switched off`.

::: warning A rule changes the numbers of existing releases
ReARM cannot say beforehand how many packages a rule matches. Every match is a violation on each release that holds the package. Releases can start to fail ReARM rules that read the number of violations.

To look first, save the rule with a violation type that none of your ReARM rules reads. Look at the violations it raises. Then change the type.
:::

## Examples

Each expression reports the packages named above it. You can copy it as it is.

Packages by name:

```txt
component.name in ["left-pad", "event-stream", "colors", "faker"]
```

Packages by group and name:

```txt
component.group == "org.apache.logging.log4j" && component.name == "log4j-core"
```

A package in a range of versions:

```txt
component.purl.startsWith("pkg:npm/lodash@") && component.matches_range("vers:npm/<4.17.21")
```

Packages with a known exploited vulnerability:

```txt
vulns.exists(v, v.is_kev)
```

Packages with a given vulnerability:

```txt
vulns.exists(v, v.id == "CVE-2021-44228" || v.aliases.exists(a, a.id == "CVE-2021-44228"))
```

Packages with a critical vulnerability that is likely to be exploited:

```txt
vulns.filter(v, v.severity == "CRITICAL").exists(v, v.epss_score > 0.5)
```

Packages without any license information:

```txt
component.resolved_license.id == "" && component.license_name == "" && component.license_expression == ""
```

Packages published more than two years ago:

```txt
has(component.published_at) && component.published_at < now - duration("730d")
```

A new package can be missing at first, see [After you save](#after-you-save).

## What a rule sees

Dependency-Track evaluates a rule for one package at a time. The rule can read three variables:

| Variable | What it is |
|---|---|
| `component` | the package |
| `vulns` | the list of its known vulnerabilities |
| `now` | the time of the evaluation |

**Fields of `component`**

| Field | Content |
|---|---|
| `purl` | the package URL |
| `group`, `name` | taken from the package URL. A group that only the SBOM states is empty. |
| `version` | the version |
| `cpe` | a CPE of the package, see [Packages with more than one CPE](#packages-with-more-than-one-cpe) |
| `resolved_license` | the license, if Dependency-Track knows it: `id`, `name`, `groups`, `is_osi_approved`, `is_fsf_libre`, `is_deprecated_id`, `is_custom` |
| `license_name` | the name of a license that Dependency-Track does not know |
| `license_expression` | a license expression, for example `MIT OR Apache-2.0` |
| `published_at`, `latest_version`, `latest_version_published_at` | filled only when Dependency-Track could look the package up, and for a new package often only after its first check, see [After you save](#after-you-save). Not looked up any more for a package that the [package exclusions](/integrations/dtrack#private-packages) of its organization cover. |
| `is_internal` | true only for a package that the [package exclusions](/integrations/dtrack#private-packages) of its organization cover |
| `classifier` | always `LIBRARY` |
| hashes, `properties`, `scope` | always empty |

**Fields of a vulnerability in `vulns`**

| Field | Content |
|---|---|
| `id`, `source` | the id, and where it comes from, for example `NVD` |
| `aliases` | other ids of the same vulnerability, each with `id` and `source` |
| `severity` | `CRITICAL`, `HIGH`, `MEDIUM`, `LOW`, `INFO` or `UNASSIGNED` |
| `cvssv2_base_score`, `cvssv3_base_score`, `cvssv4_score` | the CVSS scores |
| `epss_score`, `epss_percentile` | the EPSS values, for example `0.5` |
| `is_kev` | true for a known exploited vulnerability |
| `cwes` | the list of CWE numbers |
| `published`, `updated` | dates |

**A rule does not see your products, releases or ReARM components.** ReARM sends each package of an organization to Dependency-Track once, in technical groups. A rule therefore cannot say "only in product X" or "only in release 2.1". It applies to the package wherever it is used.

**A rule does not see assessments.** A vulnerability that was assessed as not affected or false positive in ReARM is still in `vulns`.

## What an expression can use

- Comparisons, `&&`, `||`, `!`, `in`, and `has(...)` to test whether a field is filled.
- `exists`, `exists_one`, `all`, `filter` and `map` to go through a list, and `size()` to count it. `map` can pick or convert a value, but not build a longer one.
- For text: `startsWith`, `endsWith`, `contains`, `matches`, `lowerAscii`, `split` and others.
- For time: `duration("90d")` and `timestamp("2026-01-31T00:00:00Z")`.
- Functions of Dependency-Track: `component.matches_range(...)`, `component.compare_age(">", "P730D")`, `spdx_expr_allows(...)` and `spdx_expr_requires_any(...)`.

Not available:

| Not available | Remark |
|---|---|
| `project` | The technical groups are no product, release or component of ReARM. |
| `depends_on`, `is_dependency_of`, `is_exclusive_dependency_of`, `is_direct_dependency_of`, `version_distance` | ReARM does not send the dependency graph of a package. |
| `replace`, `join`, `format` | |
| message literals such as `v1.Component{...}`, maps, `dyn` | |
| `release`, `approvals`, `branch` and the other variables of ReARM rules | See [Two languages with the same name](#two-languages-with-the-same-name). |
| a loop over `vulns` inside another loop, and more than two loops inside each other | Filter first, then test: `vulns.filter(v, v.severity == "CRITICAL").exists(v, v.epss_score > 0.5)` |
| in the pattern of `matches`: flags such as `(?i)`, look-ahead, letter classes such as `\p{L}`, a repetition above 16 | To ignore upper and lower case, use `lowerAscii()` on the text and write the pattern in small letters. |

The pattern of `matches`, the version range, the period of `compare_age`, the text of `duration` and the list of license ids must be written in the expression itself. They cannot come from a field.

Examples in the documentation of Dependency-Track can be written for a newer version than your instance runs. An expression must give true or false. One that gives a text is refused.

### How much work a rule needs

ReARM calculates from the text of a rule how much work it can need at most: for one package, and for each vulnerability of the package. There is a limit for one rule, a limit for all rules together that are switched on, and a limit for the number of rules. The page shows above the rules how much is used and how much is allowed, and at each rule what it needs and which part needs the most.

A rule above a limit is refused. The message names the part that needs the most work and says what needs less. If all rules together are above the limit, make a rule simpler, switch one off or delete one.

A rule can check the license expression once, with `spdx_expr_allows` or `spdx_expr_requires_any`. Put all licenses into one list; it can have up to 100. An instance can have at most four such rules that are switched on, for all its organizations together. For ordinary lists of allowed and denied licenses, use the [license policy](/integrations/dtrack#license-policy).

## Write rules that work

**A rule that fails for a package reports nothing.** ReARM cannot tell this from a rule that does not match. So write rules that cannot fail:

- `vulns[0].severity == "CRITICAL"` fails for every package without a vulnerability. Write `vulns.exists(v, v.severity == "CRITICAL")`.
- Use `has(...)` before a field that can be missing, as in the example with `published_at`.
- Test the kind of package before you compare versions, as in the example with `matches_range`.

**Test the id and the aliases of a vulnerability.** Dependency-Track can know a vulnerability under another id than the CVE, for example a GHSA id with the CVE as an alias. The example for a given vulnerability tests both.

### Packages with more than one CPE

Dependency-Track checks each further CPE of a package as an entry of its own. Such an entry has no purl, group or version.

- **A rule that reads only `vulns`, or of `component` only `cpe`,** is checked on every entry. The package is reported when the rule is true for any of them. Take care with rules that say "not": a rule that tests that the CPE does *not* contain a text is also true for a package with a further CPE of another product.
- **A rule that reads anything else of `component`** is checked on the main entry only. It does not see vulnerabilities that are found only through a further CPE. The page says so at a rule that also reads `vulns`.
- **A count over `vulns`** is made for each entry separately.

## After you save

ReARM applies the rules within about a minute. Then Dependency-Track checks every package of every organization on the instance again, group by group. No new SBOM upload is needed. Until a group of packages is checked, releases show the earlier result for it. On a large installation the check of all groups can take hours.

The packages are checked again when a rule that is switched on is added, deleted or gets another expression or violation type, and when a rule is switched on or off. A new name or description alone does not start a check, and neither does a change of a rule that stays switched off.

The state of the rules is shown with the rules, on the Integrations page and in System Settings:

| State | Meaning |
|---|---|
| `INSTANCE_NOT_READY` | The internal Dependency-Track is not ready. The rule is applied when it is. |
| `PENDING` | The rule is saved and not applied yet. |
| `FAILED` | The rules could not be applied yet. ReARM keeps trying. The reason is shown. |
| `REEVALUATING` | The rules are applied. Dependency-Track has not yet checked all groups of packages. The number of groups still to be checked is shown. |
| `EVALUATION_FAILING` | Dependency-Track gave no result for at least one group, twice or more in a row. ReARM sends the group again. Until there is a result, violations and vulnerabilities of its packages are not updated. This can also come from packages that are [not sent to Dependency-Track](/integrations/dtrack#components-that-were-not-scanned), or are sent without a CPE or their license: ReARM tries them again after a change of the rules or `Synchronize D-Track Projects`. The state then ends by itself. |
| `IN_EFFECT` | The rules are in effect. The counts on releases can take a few more minutes to follow. |
| `REFUSED` | This rule is refused and not applied. The reason is shown at the rule. This can happen after an upgrade of ReARM or of Dependency-Track. The other rules still work. Correct the expression, or delete the rule. |
| `DISABLED` | The rule is switched off. |

- **The number of groups does not change.** When the number of groups still to be checked stays the same for a day without new uploads, the backend log has the reason. See also [When the check takes long](#when-the-check-takes-long).
- **`IN_EFFECT` in amber instead of green** means that ReARM does not read some groups of packages at present. The text beside the state gives their number. The Dependency-Track card on the Integrations page shows the reason to the administrators of their organization. The state is also amber when some packages are [not sent to Dependency-Track](/integrations/dtrack#components-that-were-not-scanned): no rule is evaluated for them, and the text gives their number.
- **Packages that are scanned for the first time** wait for the rules. A release with such a package stays on `Scan pending`, on a shared instance in all organizations. The wait ends when the change is applied and the package was checked with it. If the checks keep failing, and not only because packages that are not sent, or not in full, are tried again, switch off the rule that was changed last. A rule that is `REFUSED` makes nobody wait.
- **Rules on publication dates and latest versions** can miss new packages at first, also when the state is `IN_EFFECT`. Dependency-Track looks a new package up while it checks it, and does not wait for the answer. This concerns `published_at`, `latest_version`, `latest_version_published_at` and `compare_age`. The violations appear when the group of packages was checked again and ReARM has read the result, for example after `Re-analyze`.
- **When a rule is refused, switched off or deleted,** its violations are removed from releases as the packages are checked again. A ReARM rule that reads the number of violations can then pass where it failed before.
- **What a ReARM rule already did** because of a violation, such as rejecting a release or sending an email, is not taken back when the package rule is changed or removed. This also holds for violations of rules that [another organization](#when-an-organization-is-assigned-moved-or-removed) left on the instance.

### When the check takes long

It is no fault if the check takes long, as long as the number of groups still to be checked goes down. Packages that are [not sent to Dependency-Track, or are sent without a CPE or their license](/integrations/dtrack#components-that-were-not-scanned), are tried again after a change of the rules or `Synchronize D-Track Projects`. The number can then stand still for an hour or more, and this ends by itself. The scan status of an SBOM says what is being tried again.

If the number has not gone down for 30 minutes, no vulnerability data is being loaded and no such packages are being tried again:

1. Switch off the rule that was added or changed last.
2. Wait until the state is no longer `PENDING`. If no other rule is switched on, wait two minutes.
3. Restart Dependency-Track, or ask whoever deploys ReARM to do it. An evaluation that hangs ends only with a restart. Switching a rule off or deleting it stops new evaluations of it, not one that is already running.

If this does not help, the cause is not a package rule.

### Violations that begin or end by themselves

A violation can begin or end in Dependency-Track without a change of your packages or rules, for example because of new vulnerability data or because the rule reads `now`. ReARM shows this, and the new name of a renamed rule, when it next reads the results of that group of packages. This happens:

- after a change of the packages in the group, or of the rules;
- with `Synchronize D-Track Projects` on the organization's Integrations page, once Dependency-Track has evaluated the group again;
- with `Re-analyze` at the instance in System Settings, where a global administrator asks Dependency-Track for that evaluation. An administrator of an organization can ask for it with `Ask Dependency-Track to check this organization's components again` on the Integrations page.

Until then the releases stay as they were, without a limit of time. For example, a rule reports packages younger than 14 days. On the fifteenth day the violation ends in Dependency-Track, but it stays on the releases until ReARM reads the results again.

## What releases show

A release shows one violation for each package and violation type. In the findings list, the `Details` column names the rules that matched, after `Package rules:`.

- If several rules of one type match a package, they are named on one line and count as one violation. The line names at most 24 rules, the first in sorted order, capital letters before small ones.
- If a rule of type `License` and the license policy report the same package, this is one violation too.
- The PDF of the findings list names the rules as well. Changelogs and their PDF show the type and the package only. Notifications give the numbers of violations. The Finding Analysis page does not show the names.

Each organization can do the following for itself:

- **Accept a violation** with a [finding analysis](/workflows/auditing-findings#auditing-triaging-findings-creating-an-analysis). This is done for a package and a violation type, not for a rule. An accepted operational violation of a package covers every rule of type `Operational` for that package, also a rule added later.
- **Ignore packages** with the [violation ignore patterns](/workflows/auditing-findings#violation-ignore-patterns). There is one list of patterns for each violation type; the one for license violations is edited under [Package exclusions](/integrations/dtrack#entries-by-package-url).

## Use the result in a ReARM rule

A package rule only reports. To act on the result, for example to block a release, read the number of violations in a ReARM rule such as an approval rule or an action guard:

| Violation type | What the ReARM rule reads |
|---|---|
| `Operational` | `release.operationalViolations` |
| `Security` | `release.securityViolations` |
| `License` | `release.licenseViolations` |

For example, `release.operationalViolations > 0` is true for a release with at least one operational violation. ReARM rules cannot tell two package rules of one type apart.

### Two languages with the same name

ReARM rules and package rules are both written in CEL (Common Expression Language), but they are evaluated in different places and see different things:

| | ReARM rules | Package rules |
|---|---|---|
| Written in | the rules and policies of an organization or a component | the organization's Integrations page or System Settings, at the internal Dependency-Track |
| Evaluated by | ReARM | Dependency-Track |
| About | a release, an agent session or a notification | one package |
| Variables | `release`, `approvals`, `branch` and others | `component`, `vulns`, `now` |
| `component` means | a ReARM component | a package |
| Example | `release.criticalVulns > 0` | `vulns.exists(v, v.severity == "CRITICAL")` |
