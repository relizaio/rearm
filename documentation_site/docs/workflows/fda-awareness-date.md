# Awareness date (ReARM Pro)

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

## Findings recorded as exploitable before this release

A finding that was exploitable before ReARM kept the awareness date shows a date estimated from its history, labelled "Estimated (recorded before awareness tracking)". No readiness gap is raised for it, and the date can be changed like any other.

## Where it appears

The awareness date appears in the Update dialog of the analysis and in the analysis history. It is not in the VDR, the VEX, or the documents of a regulatory package.
