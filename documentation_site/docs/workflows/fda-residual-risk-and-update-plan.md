# Residual risk conclusion and update plan

::: warning ReARM Pro only
:::

This page explains the two fields ReARM records for an exploitable finding, how they relate to the update plan help text of the analysis dialogs, and where they appear. It states only what the screens, the pages it links, and the help text already establish. It makes no claim that a choice meets FDA expectations.

## What you record

For an exploitable finding, the analysis dialogs offer:

- **Residual risk conclusion**: Acceptable (controlled risk) or Not acceptable (uncontrolled risk).
- **Update plan**: No update needed, Regular update cycle, or Out-of-cycle update, as soon as possible.

The help of the residual risk conclusion in the dialogs reads:

> Your risk management decision for this device with its controls in place: acceptable or not acceptable residual risk as in ISO 14971, IEC 61508 and ISO 26262. FDA cybersecurity guidance calls these controlled and uncontrolled risk (for FDA, the residual risk of patient harm). ReARM records your review; the decision of record is in your risk management file. Needed with its rationale for an exploitable finding before a regulatory package can be confirmed or finalized. Shown for an exploitable finding. Printed in the vulnerability assessment summary of a regulatory package (fda/); not included in the VDR or VEX.

Every field of an analysis is listed in [Analysis Fields](./auditing-findings#analysis-fields).

## The rules ReARM applies

As [Analysis Fields](./auditing-findings#analysis-fields) states them:

- A Not acceptable (uncontrolled risk) conclusion always has an out-of-cycle update: ReARM sets it and locks it, and the server refuses any other value with "An uncontrolled residual risk needs an out-of-cycle update."
- No update needed is offered only with Acceptable (controlled risk). Its note in the dialog reads "Say why in the rationale."
- A Not acceptable conclusion recorded before update plans existed reads as an out-of-cycle update.
- A planned update is no longer a kind of risk control: record how the fix ships in the update plan. A planned-update control recorded before is kept and shown as "Planned update (not yet in place)".
- An Acceptable (controlled risk) conclusion also needs an update plan and at least one risk control in place; a planned update is not one until it ships. With labeling as the only control in place, the dialog asks you to check your risk management file.

## How the options relate to FD&C Act section 524B(b)(2)

The help of the update plan in the dialogs cites the statute:

> FD&C Act 524B(b)(2): a regular cycle covers (A) known unacceptable vulnerabilities; out of cycle covers (B) critical vulnerabilities that could cause uncontrolled risks.

How ReARM's options relate to the two buckets of that help text:

| ReARM | The help text's bucket |
|---|---|
| Not acceptable (uncontrolled risk), Out-of-cycle update, as soon as possible | (B) |
| Acceptable (controlled risk), Regular update cycle | (A) |
| Acceptable (controlled risk), Out-of-cycle update, as soon as possible | Allowed: you choose to update faster |
| Acceptable (controlled risk), No update needed | Neither bucket: the rationale says why |

This page relates ReARM's options to the help text. Whether a vulnerability is in either bucket is the manufacturer's decision, recorded in its risk management file.

## Why ReARM does not use the statute's words as labels

The word the statute uses for its out-of-cycle bucket would collide with the CVSS rating of the same name, which every VDR prints for a vulnerability's severity. And the statute's regular-cycle bucket is the one whose words name the vulnerabilities it covers as unacceptable, so those words must never label a Not acceptable conclusion, which ReARM always pairs with an out-of-cycle update. ReARM's labels therefore say what you decided (controlled or uncontrolled risk) and how the fix ships, and the statute is cited in the help text only.

## Where the conclusion appears

- In the vulnerability assessment summary of a regulatory package, in the rows "Residual risk conclusion" and "Update plan" of each exploitable finding (see [The vulnerability assessment summary](./regulatory-packages#the-vulnerability-assessment-summary)), and in the analysis dialogs and the analysis history.
- In the VDR and the VEX detail, a planned update is listed as "Planned update (not yet in place)", not as a risk control (see [VDR and VEX](./regulatory-packages#vdr-and-vex)).
- A conclusion recorded by mistake, at the wrong scope or made obsolete can be withdrawn (see [Withdrawing a residual risk conclusion](./auditing-findings#withdrawing-a-residual-risk-conclusion)).
- An organization-wide assessment is not a statement about one device: the release's draft asks you to **Confirm for this release** (see [Organization-wide assessments](./regulatory-packages#organization-wide-assessments)). A residual risk conclusion is recorded on the release, branch or component, not organization-wide; the server refuses one sent on an organization-wide assessment with "A residual risk conclusion or update plan cannot be recorded on an organization-wide or resource group assessment; record it on the release, branch or component, or withdraw it."
- When a finding is first recorded as exploitable, ReARM stores the date your organization became aware of it; see [Awareness date](./fda-awareness-date.md).
- While a finding is assessed as exploitable with the residual risk conclusion Not acceptable (uncontrolled risk), ReARM shows the days since its awareness date, and the readiness row Uncontrolled risks in this release lists it; see [Awareness date and the 30/60-day flag](./fda-awareness-date.md).

## What ReARM does not decide

The decision of record is in the manufacturer's risk management file; ReARM records the review of it (see [Record of review, not a signature](./fda-record-of-review)). Passing ReARM's checks is not a statement that FDA expectations are met (see [Validating ReARM for FDA](./fda-validation-support)).
