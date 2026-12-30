# SBOM Support Attestation

A support attestation is the manufacturer's statement of how a third-party component of an SBOM is supported: its level of support, who the claim is about, the basis for it, and its end-of-support dates or why a date cannot be given. ReARM records it per component, shows it on the release page, and writes it into the SBOMs it exports when the organization turns support disclosure on. This page says where each control is and what it does. What an export carries is on the [Exporting Compliance Artifacts](./exporting-compliance-artifacts#support-attestations-in-exports) page; how an FDA premarket package uses it is on the [Regulatory Packages and Submissions](./regulatory-packages) page.

::: tip Available in both ReARM Community Edition and ReARM Pro
Attesting, bulk attesting, vendored component descriptions, overlay rules and hash justifications work the same in both editions. The FDA premarket (preview) package that prints them is ReARM Pro only.
:::

## Where it is

Everything below is on the release page, tab **BOM Components**, sub-tab **SBOM Components**, in the List view, except [The Gaps view](#the-gaps-view), which is the third view beside List and Tree. Above the list a gauge shows how many components of the release have a support disclosure, and whether the organization's support disclosure export is on. The **Support** column shows each component's state. The filter beside the search box shows **All components**, **Support disclosed** or **Not disclosed**. While a group opened from the Gaps view is shown, a **Showing:** line above the list names it, and **Clear** returns to the whole list.

The **Findings** column counts the component's open findings in the release per severity, adds `KEV <n>` and `<n> suppressed` when they apply, reads `none` when the component has no findings, and opens the component's page, which lists them. Two more filters narrow the list: `Findings: all`, `With findings` (at least one finding, suppressed ones included) or `Without findings`, and, for readers with Finding Analysis read on the release, `Safety: all`, `Safety level declared` or `No safety level declared` (see [On the SBOM components list](./safety-context#sbom-list)). All filters and the search apply together, and the count under the list (`Showing <shown> of <total> matching`) is the number of matching components; changing a filter starts the list again from its first page. The Findings column and the two filters show only when the server provides them; a ReARM Community Edition server that does not yet do so shows the list without them.

An attestation belongs to the component (its canonical purl) in the organization, not to one release: it shows on every release that holds the component. So writing one needs organization write access (READ_WRITE or ADMIN on the organization). The controls show to anyone with write access on the release's component, and with component write but without organization write:

- **Attest all shown**, the **Support** and **Supplier** halves of the bulk dialog, and the vendored components' **Describe**, **Attest** and **Remove description** are disabled, with a sentence that says the action "changes organization-wide data and needs organization write access, which an organization administrator grants in Organization Settings > Users";
- **Supplier and licence** opens read-only, with the same sentence;
- **Attest** on a component is not disabled: the form opens, and **Save** is refused by the server.

The **Missing hashes** half needs only component write ([Hash justifications](#hash-justifications)). The release's own root component is never attested: Attest and Supplier and licence are not offered on it.

Support information reaches an exported SBOM only while **Support disclosure export** is on under Organization Settings > Admin Settings > General. It is off by default.

## Attest one component

**Attest** in the Actions column of a component opens **Record support attestation**:

- **Level of support**: Actively maintained, No longer maintained or Abandoned.
- **Who the claim is about**: First party (our own component) or Third party (someone else's project).
- **Justification (basis for the claim -- exported)**.
- **End of support is**: **Date**, with the dates End of guaranteed support, End of support and End of life (end of sale), each with its notes; or **Justified unknown**, with **Why the end-of-support date cannot be given** (No committed end of support; Community project, no support commitment; Supplier publishes no end-of-support date; Other (explain)) and an **Explanation (required for Other; stays in ReARM)**.
- **Reason for this edit (audit only, never exported)**: asked for when the edit removes or replaces something.
- **Assessed, nothing published**: for when you asked and the supplier would not state a level. It records your basis alone, with no level and no dates. Type the basis and press **Replace form with this**.
- **Remove recorded values**: Clear the justification, Clear the justified unknown, and **Clear dates**. Removing needs a reason.

**Save** records the attestation. Every save is audited.

## Attest many components

Two buttons above the list open the bulk dialog:

- **Attest all shown**, shown while the filter is **Not disclosed** and the findings and safety filters are at all;
- **Bulk assessment**, shown while the findings and safety filters are at all.

Otherwise the line "Set the findings and safety filters to all to use bulk actions." shows in their place. The dialog's **Shown components** walk is unchanged: it follows the support filter and the search.

Both need write access on the release's component, and show only in the List view. While a group from the Gaps view is shown, they cover only that group's components, and the confirmation names the group.

The dialog has three halves: **Support**, **Missing hashes** (see [Hash justifications](#hash-justifications)) and **Supplier**. Its title follows the half: **Bulk support assessment**, **Justify missing hashes** or **Assign suppliers**. In the Support half:

- **Components**: **Shown components** (the components the current filter, search and Gaps group show), **By ecosystem** (a purl type, for example `npm`) or **By namespace** (a purl type and namespace).
- **Scope**, for the two selector forms: **This release**, or **Whole organization (across the organization, every product)**.
- The same fields as for one component, with **Reason for this sweep (audit only, never exported)**.

**Review selection** counts the components before you confirm. With **Shown components** the confirm button reads **Attest N components**, where N is the number of components the sweep will write, without those it will skip or expects to fail, and it cannot be pressed when that number is 0. With **By ecosystem** or **By namespace** it reads **Apply to N components**, where N is the number of components the selector matches. A selector that matches more than 1000 components is refused: narrow it by namespace or to this release, or use Shown components. Components that are already attested are skipped, not rewritten. A component whose assessment was withdrawn is attested again as a whole: the level, party, justification, dates and justified unknown it held become current again, except what the sweep gives. A sweep that gives a justified unknown fails on every component that holds an end-of-support date and is not already attested, withdrawn or not; a sweep that records only a justified unknown skips every component that holds an end of support. With **Shown components**, the confirmation counts each case before you confirm. **There is no bulk undo**: correcting a sweep means withdrawing each component on its own, and a withdrawn claim stays on the record. With **Shown components**, **Stop after this batch** stops a running sweep; the selector forms offer no stop. Running the same sweep again is safe.

The **Supplier** half writes one supplier, by ecosystem or namespace, to every matching component of this release that has no supplier entered by a person or a rule, with **Assign to N components**. It offers **This release** only, and the release only selects the components: the supplier is set on each component for the whole organization, so it shows in every release and export that holds that component, and it replaces a supplier the SBOM states. The API refuses a supplier sweep without `releaseUuid`. For a supplier across the organization use an overlay rule: **Make it a rule** opens Organization Settings, tab SBOM Rules. A rule's supplier is used only where the SBOM states none, so it does not do what an organization-wide sweep did: to replace a supplier the SBOM states, run the sweep in a release that holds the component, or set it on the component (**Supplier and licence**).

## The Gaps view

**Gaps**, beside List and Tree, shows for the release how three facts were filled and what is still missing: **Support assessment**, **End of support** and **Supplier held in ReARM**. Each tab starts with a line such as "412 of 475 components have a support assessment: 380 by rule, 32 entered one by one. 63 have none." Below it, one row for each way the values were filled (each rule and version, with its state; each bulk assessment, with what it selected, its date and who ran it; entered one by one; for end of support, also from the supplier's SBOM or enrichment), and the components still missing the fact, grouped by ecosystem (purl type) and by namespace. A namespace list longer than 100 rows is cut, with a line that says how many components are left; show their ecosystem to page through them.

Components classified Dev are counted on their own line. They are out of the SBOM of TEA publications and FDA packages whatever the request asks, and out of the release SBOM export unless that export includes components classified Dev; the VDR (also a package's VDR part) and the single-artifact download list them. If ReARM cannot read or apply the classifications, nothing is left out and the server logs an error: a JSON export that was not asked to include these components then carries the property reliza:export:devClassificationUnavailable (one that was asked to include them carries no such record), a TEA publication is refused, and an FDA package draft built that way cannot be finalized until a rebuild can read and apply them.

**Show components** opens the List view with only that group's components, clears the search, and sets the filter to **Not disclosed** for a group without a support assessment (so **Attest all shown** covers exactly the group) and to **All components** otherwise. **Bulk assessment** and **Set supplier for this release** open the bulk dialog with the group's ecosystem or namespace filled in. **Make a rule** opens Organization Settings, tab SBOM Rules, with a new rule's matcher filled in. These three need organization write; Show components needs only read access to the release.

The supplier tab counts suppliers held in ReARM, not suppliers in the SBOM: ReARM does not record which components the uploaded SBOM names a supplier for. A supplier entered in ReARM, one by one or by the Supplier half, replaces the SBOM's; a rule's supplier is used only where the SBOM names none. The FDA package's supplier name check counts the suppliers the SBOM itself names.

On a draft's readiness, **Assess support** (or **Open**) on the level of support, end-of-support date and support claims rows opens the bulk dialog on its Support half. The dialog writes one answer for every component it selects; its link **open the Gaps view** leaves the dialog for the Gaps view, at End of support when opened from the end-of-support date row and at Support assessment otherwise, to assess components one by one.

## Supplier and licence of one component

**Supplier and licence** in the Actions column sets a component's **Third-party supplier** and **Third-party licence (SPDX expression)**. ReARM stores them as an overlay. A supplier or licence you save replaces the uploaded or enriched SBOM's value in every document ReARM produces: the merged SBOM export (JSON, CSV and Excel), the vulnerability report (VDR), TEA and the FDA package. CSV and Excel have no supplier column, so there only the licence column shows your value. The supplier is written with its name only; a url or contact the SBOM gave for another supplier is dropped. A supplier written by the **Supplier** half of the bulk dialog counts as yours. A supplier that comes from an overlay rule is used only where the SBOM states no supplier. Below each field, **In this release's SBOM** shows what the release's own merged SBOM states for the component before your value applies, or "none". The raw SBOM download stays as uploaded, and Dependency-Track keeps reading the uploaded licence. The **Reason (audit only, never exported)** is not exported.

## Vendored components

Below the list, **Software components without an identifier** lists the software nodes of the release's merged SBOM that have no purl or other identifier, for example source code copied into the product. Files, data, cryptographic assets, models and devices are not listed. Each row shows the name, the version and its state: not described, described, or described, assessed.

- **Describe** opens a dialog titled "Describe" with the node's name and version. ReARM mints the identifier from the name and version (`pkg:generic/vendored/<name>@<version>`; the exported purl adds `?vendored=true`). Fill **Origin**, **Supplier**, **Licence (SPDX)** and **Description**, with a **Reason (audit only, never exported)**. **Copy from** copies the fields of an earlier version of the same name. From then on the export writes the node with that identifier and description; a supplier, licence or description you save replaces the one the SBOM states. Below each of the three, **In this release's SBOM** shows what the SBOM states for the node.
- **Attest**, once the node is described, opens **Record support attestation (vendored component)**, the same form as for one component.
- **Remove description** makes the node unidentified again at the next export. It needs a reason. The node's support attestation is kept, and comes back if the node is described again.

A node whose name or version ReARM cannot use offers Describe disabled, with the reason.

## Overlay rules

An overlay rule writes a value to every component that matches it, now and when a later SBOM brings a new match. Rules are managed in Organization Settings, tab SBOM Rules (organization write; readers see them read-only), and through the user GraphQL API.

- `createSbomOverlayRule(orgUuid, rule)`, `updateSbomOverlayRule(ruleUuid, version, rule)` and `setSbomOverlayRuleStatus(ruleUuid, version, status)` (`ACTIVE` or `DISABLED`) need organization write; `sbomOverlayRules(orgUuid)` lists them with organization read. A rule is never deleted, only disabled.
- A rule's `field` is `SUPPLIER` (it sets `supplier`), `CLASSIFICATION` (it sets `classification`, `DEV` or `RUNTIME`) or `SUPPORT` (it sets `levelOfSupport`, with `justification` required for `NO_LONGER_MAINTAINED` and `ABANDONED`, and an optional `endOfSupportUnknown`). The field cannot change after the rule is created.
- The `matcher` selects components by exact equality on the stored purl, every version: `TYPE` (the purl type), `NAMESPACE` (type and namespace) or `NAME` (type, optional namespace, and name). When rules disagree, the higher `priority` wins, then the more specific matcher.
- A rule is applied to matching components within about a minute. Use a SUPPLIER rule for a supplier across the organization; its supplier fills only components whose SBOM states none. The supplier sweep selects components in one release and writes a person's supplier on each of them for the whole organization, replacing the SBOM's. A supplier that a person entered outranks a rule's, field by field. The **Supplier** half of the bulk dialog skips components that have a supplier from a rule. A support rule never overwrites an attestation a person recorded: it writes only components whose support row it owns.
- A component classified DEV, by a person on the component or by a CLASSIFICATION rule, is left out of the release SBOM ReARM merges: the SBOM export in every media type unless the export includes such components (Include components classified Dev), and the SBOM of TEA publications and regulatory packages. The VDR, also a regulatory package's VDR part, and a single artifact's download still list it. If ReARM cannot read or apply the classifications, nothing is left out and the server logs an error: a JSON export that was not asked to include these components then carries the property reliza:export:devClassificationUnavailable (one that was asked to include them carries no such record), a TEA publication is refused, and an FDA package draft built that way cannot be finalized until a rebuild can read and apply them. A classification a person enters outranks a rule's.

## Hash justifications

Some components of an SBOM have no hash. A hash justification records why. The **Missing hashes** half of the bulk dialog, titled **Justify missing hashes**, writes them. It lists the components of the release SBOM as the Component Hash check counts them: the release itself (the SBOM's `metadata.component`) is not listed. It is offered to anyone with write access on the release's component; organization write is not needed.

- **Release SBOM**: the release SBOM to justify.
- **Components**: **Shown** (tick components in the list, or **Select all shown**), **By ecosystem** or **By namespace**.
- **Why the hash cannot be given**: "Distribution publishes no per-package hash", "Vendored source, no distributed artifact to hash", "Registry publishes a hash; the build SBOM did not record it" or "Other (explain)". npm, PyPI, Maven Central and most package registries publish a hash: choose the registry reason for a component that came from one.
- **Explanation (printed in the FDA package's missing-information document; required for Other)**.
- **Reason for this change (audit only, never printed; required to clear)**.

**Count matches** shows how many components without a hash match; **Justify** records the justification and shows what it wrote and how many of the components without a hash are now justified; **Justify more** goes back to the form. **Clear** beside a justified component removes it, with a reason. With support disclosure export on, an SBOM export of the release writes the reason code as the property `reliza:support:justifiedUnknown:hash` on each such component. The [FDA checker rules](./fda-checker-rules) accept that property for the Component Hash check, and in ReARM Pro the [missing-information justification](./regulatory-packages#the-missing-information-justification) of an FDA premarket package prints the Explanation.
