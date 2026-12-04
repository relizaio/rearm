# Record of review, not a signature (ReARM Pro)

ReARM keeps a record of who reviewed what in a regulatory package and when. This page says what that record holds, and what it is not. Each statement links the page or section that establishes it, or quotes a text ReARM prints.

## What ReARM records

- **The acts on a draft and a version.** For each package version, the acts ReARM recorded on it (draft started, confirmed, returned to draft, finalized, and what came after), who did each, in which capacity, when, and the reason or note as typed. See [The record of review](./regulatory-packages#the-record-of-review).
- **Who concluded each residual risk conclusion.** For each exploitable finding with a residual risk conclusion, the vulnerability assessment summary of the package prints the rows "Decided in" (the reference to your risk management file), "Concluded by" and "Concluded at" (who recorded or confirmed the conclusion, and when). See [The vulnerability assessment summary](./regulatory-packages#the-vulnerability-assessment-summary). The record of review of a version lists the same rows under "Residual risk conclusions of this version", as recorded when the version was finalized.
- **The history of each analysis.** Every save of a finding analysis, a withdrawn conclusion and a confirmed carried conclusion is an entry of its history. See [Who concluded, and confirming a carried conclusion](./auditing-findings#who-concluded-and-confirming-a-carried-conclusion) and [Withdrawing a residual risk conclusion](./auditing-findings#withdrawing-a-residual-risk-conclusion).

## What it is not

It is not an electronic signature: ReARM offers no 21 CFR Part 11 electronic signature (see [Validating ReARM for FDA](./fda-validation-support#approval-of-record)). The last line of the footer of the vulnerability assessment summary says so:

> ReARM records who recorded or confirmed each residual risk conclusion. This is a record of review, not an electronic signature; the decision of record is in the manufacturer's risk management file (Decided in).

The decision of record is in the manufacturer's risk management file, which "Decided in" names. The approval of record lives in the manufacturer's quality system, which takes ReARM's output as an input identified by the manifest sha256 of the package version (see [Validating ReARM for FDA](./fda-validation-support#approval-of-record)).

## Validation

A record of review does not replace the manufacturer's validation of software used in its quality management system (ISO 13485:2016 clause 4.1.6). What ReARM gives a validator is on [Validating ReARM for FDA](./fda-validation-support).

## What the database refuses to change

Which package records database triggers keep from being updated or deleted, and the limits of that rule, are stated in [Notifications and audit](./regulatory-packages#notifications-and-audit).
