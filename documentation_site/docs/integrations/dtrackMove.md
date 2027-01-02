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
- **What leaves the installation.** The internal instance asks public package registries about your packages by name. If a Trivy server is configured, it is sent the list of packages. Patterns for private packages that you set in the old Dependency-Track are not carried over: enter your private packages under `Package exclusions` before the move, see [Private packages](/integrations/dtrack#private-packages). What was sent once cannot be called back.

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
- If you have private packages whose names must not leave the installation, an administrator of the organization enters them now under `Package exclusions` on the Dependency-Track card. [Private packages](/integrations/dtrack#private-packages) says what to enter. The list can be saved while the organization still uses the old Dependency-Track. On a [shared instance](/integrations/dtrack#sharing-an-instance) it is not applied.
- Write down the address of the old Dependency-Track and keep the API key ReARM uses there. ReARM shows neither of them again, and you need both to go back.
- You can sign in to the old Dependency-Track as an administrator, and you have a machine with `curl`, `jq` and Python 3.8 or later that reaches it.
- Choose one release with many packages to compare before and after. Take a release of a component, not of a product, whose SBOM artifacts all read `yes`: click the icon `Explain scan status` at each SBOM artifact and look at the row `Read from the present Dependency-Track`. An SBOM that does not read `yes` before the move may not do so after it either.

### 2. Make a key for the export

The key ReARM uses is not allowed to read policies. In the old Dependency-Track open `Administration` -> `Access Management` -> `Teams`, create a team named `rearm-policy-export`, give it the permission `POLICY_MANAGEMENT` and no other, create an API key for it and copy the key. Do not add the permission to the team of ReARM's own key.

If portfolio access control is turned on in a Dependency-Track 5, give the team the permission `PORTFOLIO_ACCESS_CONTROL_BYPASS` as well. Without it the export leaves out the projects that the team cannot see, and a policy that is limited to them reads as one for all projects.

**This key can change your policies.** Delete the team right after step 6, and also if you stop before that.

### 3. Export the policies

Work in a new directory that only you can read. In the block below, replace `https://dtrack.example.com` with the address of the API server of the old Dependency-Track, without a slash at the end. The address begins with `https://`: over `http://` the key can be read on the way. If your Dependency-Track has no `https://` address, run these lines on its own host. Run this block alone:

```bash
umask 077; mkdir dt-export; cd dt-export
DT=https://dtrack.example.com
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

It writes the list to `rearm-license-list.json` and a report to the screen and to `rearm-license-report.txt`. Nothing is changed in ReARM yet. If the script stops with a message instead, for example because a page was fetched twice, export again. If it says that the files were given in another order, correct the command.

### 5. Read the report

The report has an entry for each policy, with `TAKEN`, `PARTLY_TAKEN`, `NOT_TAKEN` or `NOT_DECIDED` and the reasons. The second line says whether the export is from Dependency-Track 4 or 5; the script sees it in the fields of the export. Below the policies the report says how it stands with the whole list:

- `Every license rule of the policies read is on the list.` You are done with this step, unless a line `The list also reports` follows. If the sentence goes on with "if the license groups named as empty really are empty", look at these groups in the old Dependency-Track first.
- `License rules that are NOT on the list: in ... policies.` Look for the lines that begin with `NOT ON THE LIST, reported by this policy before:`. For each, decide with the [table below](#what-the-script-does-with-a-policy) whether to add the licenses by hand in step 7. If a line says that this is the most the policy can have reported, it also says why. If it says that `The list cannot report` a license, because it allows it or reads it as one it allows, do not add that license as denied: the allowed one would then be reported too. If it says that `The list does not report` a license because it allows another one, which covers it, you can add it as denied: that changes nothing for the allowed one.
- `NOT DECIDED: ... policies name something that is not in the export.` Export again. If a license group is still missing, it was deleted in the old Dependency-Track. A condition with `IS` on such a group was never met. One with `IS_NOT` was met by every component in version 5, and by none in version 4. If your old Dependency-Track is version 5, the `NOT ON THE LIST` line of the policy says what is lost.
- `NOT DECIDED: ... policies hold something that this script does not know.` The line at the policy names it. Look at the policy in the old Dependency-Track, and decide by hand.
- `The list also reports ..., which no policy reported for every project`: components with these licenses get a new violation after the move, because of the way the internal Dependency-Track reads the ids of the GNU licenses. If you approved one of them, correct the list in step 7: see [step 12](#_12-compare). If the line says `unless one that is not decided did`, look at the policies with `NOT DECIDED` first. If it says `which only a policy that you left out reported`, the list reports these licenses all the same, because it cannot tell them apart from others that are denied. Both can be in one line: then such a policy reported them, and one that is not decided can have reported them too.
- `Denied, because a policy reported it and the list would allow it as ...`: nothing to do. An allowed `LGPL-2.1-or-later` would also allow version 3.0. If the old policy reported that version, the script denies it, and `LGPL-2.1-or-later` stays allowed.
- `Allowed by a policy and not on the list, because the list allows it as ...`: nothing to do. A license that another allowed one covers needs no entry. If the line says `Do not add it`, the entry would also allow the licenses it names after that, which a policy reported.
- `Denied by a policy and not on the list, because the list reports it anyway`: nothing to do. The license is reported because it is not on the allowed side. Do not add it: the list would then also report the licenses the line names after that, which no policy on the list reported.
- `On the list as allowed, and still reported, because it is read as ..., which is denied`: one rule allows an id of a license, and another rule denies an id of the same license. The denied one decides, as in Dependency-Track 5. If the entry also allows other licenses, the line names them at its end: the entry is there for them. If the license should be allowed, take the denied ids the line names off the list in step 7. Then all ids of that license are allowed.

If the report names a custom license that is on the list by its name, add its id in step 7 as a second name entry, with the disposition the report gives.

ReARM has one kind of license violation, so policies with the violation state `INFO`, `WARN` and `FAIL` become rules alike. To leave out those of a state, run step 4 again with `--skip-state INFO` or `--skip-state WARN` after `rearm-license-list.json`, before the `|`. A policy that you leave out does not change what the others put on the list.

### 6. Check the list

Take the SPDX ids of some license violations that ReARM shows today and of some licenses that must stay allowed, and ask what the list says of them. Use the same options as in step 4, `--skip-state` included if you used it:

```bash
python3 dtrack_policies_to_rearm.py --policies policy-*.json \
    --license-groups group-*.json --licenses licenses.json \
    -o rearm-license-list.json --would-report GPL-3.0-only MIT | tail -n 2
```

Each answer must be what you expect: `reported: it is denied`, `reported: it is not on the allowed side`, or `not reported: ...`. For more than two ids, write their number in place of the `2` in `tail -n 2`. An expression with `AND`, `OR` or `WITH` cannot be judged by the script. If you have no license violation today, ask for the licenses your policies forbid.

The GNU licenses have several ids. The internal Dependency-Track reads `GPL-3.0`, `GPL-3.0-only`, `GPL-3.0-or-later` and `GPL-3.0+` as the same license, and the answer says so if it is given for that reason. On the allowed side, a license "or later" also covers the later versions, and a component with a license "or later" is allowed if a later version is.

**Now delete the team** `rearm-policy-export` in the old Dependency-Track. That ends its key.

### 7. Enter the list in ReARM

Open the license policy of the internal instance: on the organization's Integrations page, on the Dependency-Track card, click `Edit` below `License policy`. A global administrator can also do it in System Settings (`/sysSettings` at the end of your ReARM address), at the instance under `Internal Dependency-Track`. If the instance is [shared](/integrations/dtrack#sharing-an-instance), the list applies to every organization that uses it.

- **From the file:** click `Import from file` and choose `rearm-license-list.json`. A line says how many licenses were added as denied and as allowed, how many were on the list already, and how many conflicts were set to denied. The import adds to the list that is there and removes nothing. Add by hand what you decided in step 5.
- **By typing a list of allowed licenses:** choose `Allowed` beside the license before you add the first one, because the editor starts with `Denied`. It keeps your choice for the next ones. The row `Add license by name` has a choice of its own: choose `Allowed` there too before you add a license by its name. Then choose `Report them as violations` under `Licenses that are not on the list`.

Set `Enforced` and click `Save`. If ReARM asks whether to change the license policy, confirm with `Yes, save`. Before the move the list has no effect on your releases, unless other organizations use the instance already.

### 8. Wait until the list is in effect, and note today's state

Wait until the state of the license policy is `IN_EFFECT`. Then note for the release you chose in step 1:

- its SBOM artifacts, how many and which;
- the number of license violations, and the components that have one.

### 9. Clean up the export

Move `rearm-license-report.txt` and `rearm-license-list.json` to a place where you keep them: you need the report in step 12, and nothing else says which rules were given up. Then delete the directory `dt-export`. Its files hold the names of your policies and projects, and `key.h` holds the key. Check that the team of step 2 is deleted.

### 10. Move

Check once more that you have the address and the key of step 1, and that your private packages are entered under `Package exclusions`. On the organization's Integrations page press `Use the internal Dependency-Track` and read the dialog.

- **Do not delete the integration first.** The button removes it itself. A deleted integration leaves the organization unscanned until the button is pressed.
- **If the dialog says that no license list is in effect,** or that one is not in effect yet, cancel and go back to step 7. If you want no list, this is expected, and no license violation will be reported.
- **If it says that there are no entries by namespace or name, or that entries keep nothing back or are not yet in effect,** and you have private packages, cancel and do first what it says. See [Private packages](/integrations/dtrack#private-packages).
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
- **`AT_REST`, or `Scan incomplete` because results could not be read.** ReARM tried several times to read the results of a group of packages. It keeps the findings it has. Click the icon `Synchronize D-Track Projects` on the Dependency-Track card to have it tried again. If the group comes to rest again, whoever runs the ReARM installation finds the reason in the backend log.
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
- The internal Dependency-Track reads the ids of a GNU license as one, for example `GPL-3.0`, `GPL-3.0-only`, `GPL-3.0-or-later` and `GPL-3.0+`. Dependency-Track 4 told them apart: with `GPL-3.0-only` denied, a component with `GPL-3.0` or `GPL-3.0-or-later` is now reported too, and with `GPL-3.0-only` allowed it is no longer reported. Dependency-Track 5 reads them as one too, but a policy with several conditions can have judged two of the ids differently, and the list cannot. The report names these licenses in the lines `The list also reports` and `NOT ON THE LIST`. If you approved one of these ids, take the other ids of the same license off the denied side: the list cannot tell them apart.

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
| `UNRESOLVED_LICENSE_RULE`: `LICENSE IS_NOT unresolved`, or everything but some licenses and without the components that have none | nothing | The list cannot report unlisted licenses and leave out components without license information. Decide for a list of allowed licenses, or for none. For a rule with `unresolved`, version 5 counts a license text it does not know as a license, and version 4 counts it as none. |
| `LICENSE_EXPRESSION`: a license rule written as an expression (Dependency-Track 5) | nothing for the expression; the license conditions beside it with `ANY` are taken | The report shows the expression. Add the licenses it means by hand. In ReARM Pro, a [package rule](/integrations/dtrackPackageRules) of the type `License` can hold the expression, if it uses only [what package rules allow](/integrations/dtrackPackageRules#what-an-expression-can-use). |
| `VALUE_NOT_FOUND`: a condition names a license or license group that is not in the export | the other conditions, with `ANY`; nothing with `ALL` | Export again. If a license group is still missing, it was deleted. With `IS` the condition was never met. With `IS_NOT` it was met by every component in version 5, and by none in version 4: decide by hand, with the version you have. |
| `GNU_LICENSE_IDS`: the policy is about GNU licenses, and the list judges some of their ids differently, or versions 4 and 5 do and the export does not tell its version | what the policy reported for certain | Read the lines `NOT ON THE LIST` and `The list also reports`. If you approved one of the ids they name, see [step 12](#_12-compare). |
| `NOT_UNDERSTOOD`: the policy holds a condition, an operator or a limit that the script does not know | the license conditions beside an unknown condition, with `ANY`; otherwise nothing | The report names what it is. Look at the policy in the old Dependency-Track, and decide by hand. |
| `OPERATOR_WITHOUT_EFFECT`: a license condition with another operator than `IS` and `IS_NOT` | the other conditions, with `ANY`; nothing with `ALL` | Nothing: Dependency-Track does not evaluate such a condition. With `ALL` the whole policy reported nothing. |
| `LIMITED_TO_PROJECTS`: a policy for the projects it names | nothing | The report says whether a project of ReARM is among them, and whether projects below them were judged too. ReARM puts its projects below no other. If none of its projects was judged, nothing changes for ReARM. If one was, add the licenses by hand if the rule shall hold for all packages. |
| `LIMITED_TO_TAGS`: a policy for projects with certain tags | nothing | ReARM creates its projects without tags. If nobody tagged them by hand, nothing changes for ReARM. If somebody did, as in the row above. A policy with projects and tags judged the projects that match either. |
| `EXCEPT_TAGS`: a policy for every project without certain tags (Dependency-Track 5), also with projects beside it | the policy as if it had no such limit | Nothing. ReARM creates its projects without tags, so the policy judged them. If somebody gave one of them such a tag by hand, the list judges more than the policy did. |
| `ONLY_LATEST_VERSION`: a policy for the latest version of a project only | nothing | The list has no such limit. ReARM does not mark its projects as the latest version. If nobody marked them by hand, nothing changes for ReARM. If somebody did, add the licenses by hand if the rule shall hold for all packages. |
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
