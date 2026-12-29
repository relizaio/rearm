# Awareness date and the 30/60-day flag

::: warning ReARM Pro only
:::

The awareness date of a finding analysis is the date your organization became aware of the vulnerability. Time limits that count from awareness, such as the 30 and 60 days of an uncontrolled risk, count from this date.

## When ReARM sets it

ReARM sets the date once, when the finding is first recorded as exploitable: by a save in the analysis dialogs, by a VEX import, or by confirming an organization-wide assessment for a release. It is never recomputed afterwards. Later saves, other states, and a finding becoming exploitable again keep the date that was stored.

## How ReARM sets it

The date is the earliest of the following, each shown with its source label:

| Source label | What it is |
| --- | --- |
| First seen on this device | The finding was first seen in a release of the device (the component of the analysis), or of the organization for an organization-wide analysis. |
| Supplier VEX received | A supplier's VEX statement about the finding was received in ReARM. |
| Own VEX received | Your organization's own VEX statement about the finding was received in ReARM, whether it was applied or not. |
| First recorded in ReARM | The first entry of the analysis, when ReARM holds no earlier evidence. |
| Advisory published | Set by a person to the advisory's published date (see below). |
| Edited | Set by a person, with a reason. |
| Estimated (recorded before awareness tracking) | The finding was recorded as exploitable before ReARM kept this date; the date is estimated from the analysis history. |

A VEX statement counts with the issuer class the import ran with. An issuer class override that was not allowed does not count.

When an organization-wide assessment is confirmed for a release, the date of the organization-wide analysis is used for the release when it is earlier than the release's own evidence.

These do not count:

- the advisory's published date (the change dialog offers it as a hint);
- any date written inside a VEX document;
- a third-party VEX statement;
- a statement uploaded in the Reject mode, which ReARM does not keep.

## Changing it

In the Update dialog of the analysis, **Change awareness date** opens a dialog with the date and a reason.

- Anyone who can write finding analyses (the Finding Analysis Write permission) can change it.
- A reason is required every time, at most 512 characters, on one line, with no URL that holds a user name or password.
- The date cannot be in the future (UTC).
- A date later than the one ReARM first stored is allowed; the dialog then shows "Later than ReARM first saw this finding".
- For a vulnerability, the dialog shows the advisory's published date when it is earlier than the awareness date, and **Use this date** takes it. A date equal to the advisory's published date is labelled Advisory published.

Every change adds an entry to the analysis history with the date, the reason and who changed it. Earlier entries are kept. A change does not change who concluded the residual risk conclusion, nor the analyst and assessment date the documents show.

## The 30/60-day flag

A finding assessed as exploitable with the residual risk conclusion Not acceptable is an uncontrolled risk. When it has an awareness date, ReARM shows the days since that date:

- Day 0 is the awareness date. Days are counted in whole UTC days.
- The flag also gives the dates of day 30 and day 60, for example "Uncontrolled risk: day 12 since awareness (day 30: 2026-12-20, day 60: 2027-01-19)".
- Colours: neutral before day 20, warning from day 20 to day 30, error after day 30.
- It shows in the Update dialog of the analysis and on the Finding Analysis page.
- It stops when the conclusion becomes Acceptable, when the state is no longer exploitable, or when the finding is resolved, normally by a person's change.

An imported VEX statement that would change the state of an analysis recorded as an uncontrolled risk, or that would make another analysis answer for that finding in a release (for example a release-level statement under an organization-wide analysis, or a statement on a product release whose finding is answered by its component release's analysis), is staged for review and changes nothing until a person with Finding Analysis write accepts it. ReARM checks the releases that list the finding when the statement is imported. A release created or scanned later shows whichever analysis then answers for it, which can be an analysis an earlier import wrote. See [Importing VEX](./importing-vex.md). An imported statement that sets a finding back to exploitable while a Not acceptable conclusion is stored starts the flag again.

ReARM counts days only. It sends no notification, keeps no checklist, and does not decide whether the conditions of FDA's postmarket cybersecurity guidance (section VIII.B) are met. An estimated awareness date counts as any other. A finding whose awareness date cannot be read shows "Uncontrolled risk: no awareness date" and no day.

## Uncontrolled risks list

On the Finding Analysis page, **Uncontrolled risk only** lists the uncontrolled risks of the chosen scope, with the number of such records beside the switch. While it is on, the list adds five columns: **Aware since** (the date, UTC, and its source label), **Day**, **Update plan**, **Decided in** (the risk file reference, or "not referenced") and **Correction/CAPA reference** (see below, or "-"). The Scope Details and Finding ID columns name the device and the finding. The list includes findings without an awareness date. A link to the page with `?uncontrolled=1` opens the list.

When the records cannot be read, the page says "Uncontrolled risks could not be read" instead of a number.

## Correction/CAPA reference

An uncontrolled risk can carry one **Correction/CAPA reference**: where your organization tracks the correction of the risk, for example a CAPA number. In the Update dialog of the analysis, a user with Finding Analysis Write sets it with **Set Correction/CAPA reference** (or **Change Correction/CAPA reference** once one is stored).

- It is one line of at most 512 characters, without control characters and without a user name or password in a URL.
- It can be set only on an analysis assessed as exploitable with the residual risk conclusion Not acceptable (uncontrolled risk). A stored reference can be cleared at any time, also after the conclusion changed.
- Every change adds an entry to the analysis history with the reference and who set or cleared it; the dialog shows who set it and when. A change does not change who concluded the residual risk conclusion, the awareness date, nor the analyst and assessment date the documents show.
- It is shown with the day count, which then ends with "- tracked in" and the reference, for example "Uncontrolled risk: day 12 since awareness (day 30: 2026-12-20, day 60: 2027-01-19) - tracked in CAPA-2026-014". It does not end the count and does not change the colour.
- It is not exported: it is in ReARM only.

## Readiness

The readiness row Uncontrolled risks in this release counts each finding of the release whose answering analysis is assessed as exploitable with the residual risk conclusion Not acceptable. It reads the conclusion as recorded and does not judge whether a risk is controlled. A finding with no assessment recorded in ReARM, an exploitable state that only a scanner reports, a finding on a component without a package URL, and a vulnerability the scan did not find are not counted.

It is a review row: it lists each such finding on the readiness card of a regulatory package, with its awareness date, so that the submission can justify it. It does not refuse Confirm or Finalize. Like every readiness row, it refuses both when it cannot be checked. A finalized version keeps the row's text, which gives the number of such findings and no finding, date or reference.

## Findings recorded as exploitable before this release

A finding that was exploitable before ReARM kept the awareness date shows a date estimated from its history, labelled "Estimated (recorded before awareness tracking)". The estimated date raises no readiness gap of its own, and it can be changed like any other. If the finding's conclusion is Not acceptable (uncontrolled risk), the readiness row Uncontrolled risks in this release lists it whatever its date (see Readiness).

## Where it appears

The awareness date appears in the Update dialog of the analysis and in the analysis history. The day count, the uncontrolled risks list and the correction/CAPA reference appear in ReARM only. None of them, nor the awareness date, is in the VDR, the VEX, or the documents of a regulatory package; the readiness row's text names no date and no reference.
