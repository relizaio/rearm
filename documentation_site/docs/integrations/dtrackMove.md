# Moving to the Internal Dependency-Track

This page is for an organization that uses its own Dependency-Track, version 4 or 5, and wants to use the [internal Dependency-Track](/integrations/dtrack#internal-dependency-track) that ReARM manages. It is written for an installation with one organization. In the steps, "the old Dependency-Track" is your own.

## In short

- **The move is one button.** An administrator of the organization presses `Use the internal Dependency-Track` on the Dependency-Track card of the organization's Integrations page. The button is there only if an internal instance is assigned to the organization. Without one there is no button and no move.
- **Deleting the integration is not the move.** It stops scanning. The organization is not scanned again until the button is pressed or an integration is entered.
- **Nothing happens by itself.** ReARM moves no organization that has or had an integration, also when an internal instance is assigned to it later.
- **Nothing is copied.** ReARM uploads the SBOM data of the organization to the internal instance, and it is scanned there. Projects, policies, suppressions and other decisions stay behind in the old Dependency-Track.
- **ReARM never stops the old Dependency-Track and never changes it because of the move.** You keep it, or shut it down when you are satisfied. As long as it runs you can [go back](#going-back).

If you want to stay on your own Dependency-Track, you have to do nothing: see [Staying on your own Dependency-Track](#staying-on-your-own-dependency-track).

## What will differ

Read this before you decide. The dialog of the button says the same in short.

- **License violations** come from the license policy of the internal instance, not from the policies of the old Dependency-Track. The steps below carry the license policies over. Violations of policies on other things, for example severity, age or coordinates, are no longer reported. In ReARM Pro, [package rules](/integrations/dtrackPackageRules) can report packages by such things.
- **Findings go.** What only an analyzer of the old Dependency-Track reported, one that the internal instance does not have, disappears. See [What it finds, and what it misses](/integrations/dtrack#what-it-finds-and-what-it-misses).
- **Findings come.** The internal instance can read sources that the old Dependency-Track did not have turned on.
- **Suppressed findings are listed again.** ReARM never saw what you suppressed in the old Dependency-Track. Record such a decision in ReARM as a [finding analysis](/workflows/auditing-findings#auditing-triaging-findings-creating-an-analysis).
- **Ids and severities change.** A finding that was listed under `DEBIAN-CVE-...`, `UBUNTU-CVE-...` or `ALPINE-CVE-...` is listed under its CVE id. The severity of a finding can be another one.
- **Assessments.** One made under such an id of a distribution no longer applies. One made under a CVE id can close a finding that is open today.
- **Rules and notifications act.** The rules of every release whose findings change are evaluated again, those of old and shipped releases as well. A rule can reject or lock a release, start a build, publish or send an email, and most of this is not taken back. Each vulnerability that is new to the organization sends one notification to each subscription that matches.
- **What leaves the installation.** The internal instance asks public package registries about your packages by name. If a Trivy server is configured, it is sent the list of packages. Patterns for private packages that you set in the old Dependency-Track are not carried over.

Until a package has been scanned on the internal instance, its releases show the earlier findings. A release with a package that was never scanned before waits as `Scan pending`.

## The steps

Steps 2 to 9 carry the license policies over before the move, so that no release is without its license violations in between.

::: tip You have one policy with one list of allowed licenses
If your old Dependency-Track has a single policy, about a single list of allowed licenses, and you have that list at hand, skip steps 2 to 6 and step 9. In step 7 type the licenses instead of importing them.

If your old Dependency-Track has no license policy and you want none, do step 1 and go on with step 10.
:::

### 1. Before you start

- An internal instance is assigned to the organization: its Integrations page shows the button `Use the internal Dependency-Track`. If it does not, ask a global administrator to [assign one](/integrations/dtrack#assigning-moving-and-removing-an-organization). The instance is `READY` in System Settings.
- The vulnerability data of the internal instance should be loaded. The dialog of the button says so if it is not: press the button, read the dialog, and press `Cancel`. The move is possible before that. But until the data is loaded ReARM then keeps, for every package it knows, the vulnerabilities it has today, finds no new ones, and step 11 cannot be completed.
- Write down the address of the old Dependency-Track and keep the API key ReARM uses there. ReARM shows neither of them again, and you need both to go back.
- You can sign in to the old Dependency-Track as an administrator, and you have a machine with `curl`, `jq` and Python 3.8 or later that reaches it.
- Choose one release with many packages to compare before and after. Take a release of a component, not of a product, whose SBOM artifacts all read `yes`: click the icon `Explain scan status` at each SBOM artifact and look at the row `Read from the present Dependency-Track`. An SBOM that does not read `yes` before the move may not do so after it either.

### 2. Make a key for the export

The key ReARM uses is not allowed to read policies. In the old Dependency-Track open `Administration` -> `Access Management` -> `Teams`, create a team named `rearm-policy-export`, give it the permission `POLICY_MANAGEMENT` and no other, create an API key for it and copy the key. Do not add the permission to the team of ReARM's own key.

**This key can change your policies.** Delete the team right after step 6, and also if you stop before that.

### 3. Export the policies

Work in a new directory that only you can read. The address begins with `https://`: over `http://` the key can be read on the way. If your Dependency-Track has no `https://` address, run these lines on its own host. Run this block alone:

```bash
umask 077; mkdir dt-export; cd dt-export
DT=https://dtrack.example.com    # the API server of the old Dependency-Track, without a slash at the end
```

Then run this line alone, paste the key and press Enter. The key is not shown and not kept in the history of the shell. If you paste other lines together with this one, the next line is taken as the key.

```bash
read -rs DT_KEY
```

Then the rest:

```bash
printf 'X-Api-Key: %s\n' "$DT_KEY" > key.h; unset DT_KEY
curl -fsS -D policy-1.h -H @key.h "$DT/api/v1/policy?pageNumber=1&pageSize=100" -o policy-1.json
curl -fsS -D group-1.h  -H @key.h "$DT/api/v1/licenseGroup?pageNumber=1&pageSize=100" -o group-1.json
curl -fsS -H @key.h "$DT/api/v1/license/concise" -o licenses.json
grep -i '^x-total-count' policy-1.h group-1.h; jq length policy-1.json group-1.json
```

The first two numbers are how many policies and license groups there are, the last two how many you have. They must be the same. If there are more than 100 of a kind, fetch `pageNumber=2` into `policy-2.json` or `group-2.json`, and so on, until this gives the total:

```bash
jq -s 'map(length) | add' policy-*.json
jq -s 'map(length) | add' group-*.json
```

If `curl` reports the error 403, the key lacks `POLICY_MANAGEMENT`; no file is written then.

### 4. Make the list

Download <a href="/dtrack/dtrack_policies_to_rearm.py" download>dtrack_policies_to_rearm.py</a> into the same directory. The script needs only Python, reads the files you name, writes one file, and sends nothing anywhere.

```bash
python3 dtrack_policies_to_rearm.py --policies policy-*.json \
    --license-groups group-*.json --licenses licenses.json \
    -o rearm-license-list.json | tee rearm-license-report.txt
```

It writes the list to `rearm-license-list.json` and a report to the screen and to `rearm-license-report.txt`. Nothing is changed in ReARM yet. If the script stops with a message instead, for example because a page was fetched twice, export again.

### 5. Read the report

The report has an entry for each policy, with `TAKEN`, `PARTLY_TAKEN`, `NOT_TAKEN` or `NOT_DECIDED` and the reasons. Below the policies it says how it stands with the whole list:

- `Every license rule of the policies read is on the list.` You are done with this step. If the sentence goes on with "if the license groups named as empty really are empty", look at these groups in the old Dependency-Track first.
- `License rules that are NOT on the list: in ... policies.` Look for the lines that begin with `NOT ON THE LIST, reported by this policy before:`. For each, decide with the [table below](#what-the-script-does-with-a-policy) whether to add the licenses by hand in step 7.
- `NOT DECIDED: ... policies name something that is not in the export.` Export again. If the license or license group is still missing, it was deleted in the old Dependency-Track, and that condition reported nothing.

If the report names a custom license that is on the list by its name, add its id in step 7 as a second name entry, with the disposition the report gives.

ReARM has one kind of license violation, so policies with the violation state `INFO`, `WARN` and `FAIL` become rules alike. To leave out those of a state, run step 4 again with `--skip-state INFO` or `--skip-state WARN` after `rearm-license-list.json`, before the `|`.

### 6. Check the list

Take the SPDX ids of some license violations that ReARM shows today and of some licenses that must stay allowed, and ask what the list says of them. Use the same options as in step 4, `--skip-state` included if you used it:

```bash
python3 dtrack_policies_to_rearm.py --policies policy-*.json \
    --license-groups group-*.json --licenses licenses.json \
    -o rearm-license-list.json --would-report GPL-3.0-only MIT | tail -n 2
```

Each answer must be what you expect: `reported: it is denied`, `reported: it is not on the allowed side`, or `not reported: ...`. An expression with `AND`, `OR` or `WITH` cannot be judged by the script. If you have no license violation today, ask for the licenses your policies forbid.

**Now delete the team** `rearm-policy-export` in the old Dependency-Track. That ends its key.

### 7. Enter the list in ReARM

Open the license policy of the internal instance: on the organization's Integrations page, on the Dependency-Track card, click `Edit` below `License policy`. A global administrator can also do it in System Settings (`/sysSettings` at the end of your ReARM address), at the instance under `Internal Dependency-Track`. If the instance is [shared](/integrations/dtrack#sharing-an-instance), the list applies to every organization that uses it.

- **From the file:** click `Import from file` and choose `rearm-license-list.json`. A line says how many licenses were added as denied and as allowed, how many were on the list already, and how many conflicts were set to denied. The import adds to the list that is there and removes nothing. Add by hand what you decided in step 5.
- **By typing a list of allowed licenses:** choose `Allowed` beside the license before you add the first one, because the editor starts with `Denied`. It keeps your choice for the next ones. Then choose `Report them as violations` under `Licenses that are not on the list`.

Set `Enforced` and click `Save`. Before the move the list has no effect on your releases, unless other organizations use the instance already.

### 8. Wait until the list is in effect, and note today's state

Wait until the state of the license policy is `IN_EFFECT`. Then note for the release you chose in step 1:

- its SBOM artifacts, how many and which;
- the number of license violations, and the components that have one.

### 9. Clean up the export

Move `rearm-license-report.txt` and `rearm-license-list.json` to a place where you keep them: you need the report in step 12, and nothing else says which rules were given up. Then delete the directory `dt-export`. Its files hold the names of your policies and projects, and `key.h` holds the key. Check that the team of step 2 is deleted.

### 10. Move

Check once more that you have the address and the key of step 1. On the organization's Integrations page press `Use the internal Dependency-Track` and read the dialog.

- **Do not delete the integration first.** The button removes it itself. A deleted integration leaves the organization unscanned until the button is pressed.
- **If the dialog says that no license list is in effect,** or that one is not in effect yet, cancel and go back to step 7. If you want no list, this is expected, and no license violation will be reported.
- **If it says that the vulnerability data is not loaded yet,** cancel and wait, unless you accept what step 1 says about it.

Confirm with `Yes, use it`.

### 11. Wait for the scan

ReARM uploads every package again. How long that takes depends on the number of packages and on the instance.

On the page of the release you chose, open `Explain scan status` at each SBOM artifact of step 8 and read the row `Read from the present Dependency-Track`. Do not go by `Last scanned`: it can be later than the move while the release still shows the old findings.

| The row reads | Meaning |
|---|---|
| `yes` | The findings of this artifact are those of the internal instance. |
| `no package to scan` | It counts as `yes`. |
| `not yet`, and the result is about to be written | Every package has been read. Look again in some minutes. |
| `not yet` with a number of packages, and `Blocking components` is 0 | Wait. Either the first run after the move has not started yet. Or the internal instance is still loading its vulnerability data: ReARM keeps the earlier vulnerabilities until then, every organization on the instance reads `not yet`, and a global administrator finds the cause in the [alerts](/integrations/dtrack#where-to-see-the-configuration-and-its-failures) in System Settings. Or the license policy or the package rules are not applied yet. |
| `not yet` with a number of packages, and `Blocking components` is not 0 | A table on the panel lists packages whose results are not read yet, with the state of their upload. `SUBMITTED`: the internal instance is still analyzing. `FAILED`: the upload failed and is tried again. `AT_REST`: see below. If the reason given is that the data is not loaded, it is the case of the row above. |

- **An artifact that has read `yes` once since the move is done,** also if it goes back to `not yet`. That is normal: packages are uploaded in groups, and a group is read again when a new SBOM adds a package to it.
- **`AT_REST`, or `Scan incomplete` because results could not be read.** ReARM tried several times to read the results of a group of packages. It keeps the findings it has. Press `Synchronize D-Track Projects` on the Dependency-Track card to have it tried again. If the group comes to rest again, whoever runs the ReARM installation finds the reason in the backend log.
- **The license policy must be `IN_EFFECT` too.** Until it is, the license violations shown can still be those of the old Dependency-Track, whatever the row reads.
- **If nothing has changed after a working day,** look for a fault of the installation, not of the list.

When every SBOM artifact has read `yes` and the license policy is in effect, click the icon `Recompute findings from current scan and KEV state (no re-scan)` beside the counts of the release, and wait for the message `Recomputed`. You need write permission on the component for it.

If a release that had many vulnerabilities shows none, do not compare. Ask a global administrator to check the instance in System Settings.

### 12. Compare

Compare the license violations of the release with your notes of step 8. These differences are expected:

- Violations named in a `NOT ON THE LIST` line of the report are gone, if you did not add their licenses by hand.
- Violations of policies on other things than licenses are gone.
- A component with a license expression (`AND`, `OR`, `WITH`) can be judged differently.
- A license that is on the list by its name is compared with the name a component declares. The old Dependency-Track may have recognized it in another way.
- The internal Dependency-Track knows more license ids than Dependency-Track 4.

For any other difference, look at the rows of step 11 again. If all is read, correct the list in the editor. After each change of the list wait until it is `IN_EFFECT` and every SBOM artifact reads `yes` again, recompute the release, and compare again.

### 13. If you do not accept the result

[Go back](#going-back), as long as the old Dependency-Track runs.

### 14. When you are satisfied

The old Dependency-Track is yours to keep or to shut down. If you keep it, delete ReARM's own team or key there. After it is shut down there is no way back.

## What the script does with a policy

A license list can hold two things: licenses that are denied, and licenses that are allowed while everything else is reported, components without license information included. The script takes a policy, or the part of it, that says one of these. The reason in the first column is the one in the report.

| Policy in the old Dependency-Track | What goes on the list | What you do |
|---|---|---|
| License or license group `IS`, one condition or several with `ANY` | denied: all these licenses | nothing |
| The same with `ALL` | denied: the licenses that are in every condition | nothing |
| License or license group `IS_NOT`, one condition or several with `ANY` | allowed: the licenses that are in every condition; everything else is reported | nothing |
| The same with `ALL` | allowed: all these licenses; everything else is reported | nothing |
| `IS` and `IS_NOT` with `ANY` | denied: the licenses of `IS`. Allowed: those in every `IS_NOT`, without the denied ones; everything else is reported | nothing |
| `IS` and `IS_NOT` with `ALL` | denied: the licenses in every `IS` and in no `IS_NOT` | nothing |
| Several policies that are taken | denied: the licenses that one of them denies. Allowed: those that every policy with an allowed side allows, without the denied ones | nothing |
| `ALLOW_LISTS_LEAVE_NOTHING`: policies whose allowed licenses have none in common | only what they deny | Decide which licenses are allowed, and add them by hand. |
| `OTHER_SUBJECT`: a condition on something else, such as severity, age, coordinates, package URL or CPE, with `ANY` beside license conditions | the license conditions, as above | What the other conditions reported is no longer reported. In ReARM Pro, a [package rule](/integrations/dtrackPackageRules) can report packages by such things. |
| `OTHER_SUBJECT`: the same with `ALL` | nothing | The list cannot say "this license and that severity". Add the licenses by hand if they shall be denied in any case; that denies more than before. |
| `OTHER_SUBJECT`: only such conditions | nothing | It reported nothing by license. As two rows above. |
| `UNRESOLVED_LICENSE_RULE`: `LICENSE IS unresolved` | nothing for this condition; the others beside it with `ANY` are taken | ReARM reports components without license information only together with all licenses that are not on the list. Decide whether you want that. |
| `UNRESOLVED_LICENSE_RULE`: `LICENSE IS_NOT unresolved`, or everything but some licenses and without the components that have none | nothing | The list cannot report unlisted licenses and leave out components without license information. Decide for a list of allowed licenses, or for none. |
| `VALUE_NOT_FOUND`: a condition names a license or license group that is not in the export | the other conditions, with `ANY`; nothing with `ALL` | Export again. If it is still missing, it was deleted, and the condition reported nothing. |
| `OPERATOR_WITHOUT_EFFECT`: a license condition with another operator than `IS` and `IS_NOT` | the other conditions, with `ANY`; nothing with `ALL` | Nothing: Dependency-Track does not evaluate such a condition. With `ALL` the whole policy reported nothing. |
| `LIMITED_TO_PROJECTS`: a policy for the projects it names | nothing | The report says whether a project of ReARM is among them. If not, nothing changes for ReARM. If so, add the licenses by hand if the rule shall hold for all packages. |
| `LIMITED_TO_TAGS`: a policy for projects with certain tags | nothing | ReARM creates its projects without tags. If nobody tagged them by hand, nothing changes for ReARM. If somebody did, as in the row above. |
| `ONLY_LATEST_VERSION`: a policy for the latest version of a project only | nothing | The list has no such limit. Add the licenses by hand if the rule shall hold for all packages. |
| `WOULD_REPORT_EVERY_COMPONENT`: `IS_NOT` that leaves no allowed license, for example an empty license group | nothing | ReARM refuses a list that reports everything. Decide which licenses are allowed. |
| `LICENSE_NOT_EXPRESSIBLE`: a license with an empty name, one over 255 characters, or one with control characters | nothing of this policy | Rename the license in the old Dependency-Track and export again, or add the others by hand. |
| `NO_CONDITION`, `NEVER_REPORTS`: a policy without a condition, or one whose conditions leave no license | nothing | Nothing: it reported nothing. |
| `STATE_SKIPPED`: a violation state left out with `--skip-state` | nothing | You chose this. |

A custom license goes on the list by its name, every other license by its SPDX id. If ReARM does not know an SPDX id, the import takes it as a name.

If a policy was not taken but the finished list reports the same components because of other policies, the report says so and does not count it as lost.

## Going back

An organization administrator clicks `Use an external Dependency-Track instead` on the Dependency-Track card and enters the address and the key of the old Dependency-Track again. If you no longer have the key, create a new one for ReARM's team there. ReARM refuses the address if no Dependency-Track answers there, and changes nothing then. It does not check the key.

| What | After you went back |
|---|---|
| Findings and license violations | ReARM uploads all packages to the old Dependency-Track again. As soon as they are read, its findings and the violations of its policies are shown again. Until then the releases show those of the internal instance. |
| Suppressions and decisions in the old Dependency-Track | They are as you left them, as long as its projects still exist. |
| The internal instance | It stays assigned to the organization, and its license policy stays saved. ReARM deletes the organization's projects there. To move again, press the button again. |
| Assessments in ReARM | They are not changed by the move or by going back. |
| What rules did, and notifications that were sent | They are not taken back. Rules are evaluated again when findings change once more. |

## Staying on your own Dependency-Track

You have to do nothing. ReARM goes on using your Dependency-Track, also when an internal instance is assigned to the organization.

To change the address or the key, delete the integration and add it again. In between the organization is not scanned, and it never uses the internal instance on the way. Note the address before you delete: ReARM does not show it. After the new integration is saved, all packages are uploaded again.
