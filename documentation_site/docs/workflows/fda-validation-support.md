# Validating ReARM for FDA premarket packages (ReARM Pro)

This page gathers, by link, what ReARM gives a person who validates it as software used to prepare FDA premarket packages. Each statement below is established by the page or section it links; this page adds no fact of its own. It is the manufacturer's validation, not ReARM's.

## What ReARM gives a validator

- **The FDA checker rules.** [`fda` checker rules](./fda-checker-rules) lists what each check of the checking engine reads and when it passes, under a rule set number given at the head of the page. A check report names that number and the engine that ran.
- **The readiness rules.** [Readiness rules](./readiness-rules) lists the rows a draft is checked against, under its own rule set number given at the head of the page. A Final version's check summary names the rule set that judged it.
- **The regulated output changes record.** [Regulated output changes](./regulated-output-changes) lists ReARM's regulated outputs and records each change to them. Note the number of the last entry when you validate; after an upgrade, read the entries above that number.
- **The stored check report.** Each Final version keeps the check of the release SBOM it was built from as its **Check report** part, with the engine that made it (see [Package kinds and parts](./regulatory-packages#package-kinds-and-parts)). **Re-run check** runs that check again on the same pinned release SBOM and shows the stored and the fresh report side by side (see [Submissions in the API](./regulatory-packages#submissions-in-the-api)).
- **The build version.** Every generated HTML document of a package names the ReARM version in its footer (see [The footer of the HTML documents](./regulatory-packages#the-footer-of-the-html-documents)), and the manifest records the build (see [The manifest](./regulatory-packages#the-manifest)).
- **The record of review.** For each version, the acts ReARM recorded on it, who did each, in which capacity, when, and the reason (see [The record of review](./regulatory-packages#the-record-of-review) and [Record of review, not a signature](./fda-record-of-review)).
- **What the database refuses to change.** Package versions, every submission act (on a draft or on a version) and the audit rows of submissions are insert-only: database triggers refuse every update and every delete of them, except the one-time fill of a version's reserved signature slot, which nothing writes today. Other rows of the audit table, package settings included, keep their ordinary audit history, and a trigger does not bind the database owner. The scope and its limits are stated in [Notifications and audit](./regulatory-packages#notifications-and-audit).
- **The retention guard.** A product, a component or an organization that holds package versions is archived only after the zip of each of its versions, listing all the acts recorded on that version, has been downloaded; ReARM has no delete of a product, a component or an organization (see [Archiving a product or organization that holds package versions](./regulatory-packages#archiving-a-product-or-organization-that-holds-package-versions)).
- **The PREVIEW stamp.** While FDA premarket is a preview, every package version carries **PREVIEW - not validated for submission**, and keeps it when the switch changes later (see [Switching FDA premarket on (preview)](./regulatory-packages#switching-fda-premarket-on-preview)).

## Approval of record

The approval of record lives in the manufacturer's quality system. ReARM's output is an input to it, identified by the manifest sha256 of the package version (see [Checking a downloaded zip](./regulatory-packages#checking-a-downloaded-zip)). ReARM offers no 21 CFR Part 11 electronic signature. What ReARM's record of review is, and is not, is on [Record of review, not a signature](./fda-record-of-review).

## Not provided

- A golden test corpus.
- Any statement that ReARM, a package, or a document that passes the checks meets FDA expectations. As the rule pages say, a list of what is checked and when it passes is not a statement that a package or a document which passes meets a regulator's expectations ([Readiness rules](./readiness-rules), [`fda` checker rules](./fda-checker-rules)).
