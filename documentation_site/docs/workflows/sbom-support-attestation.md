# SBOM Support Attestation

A support attestation is the manufacturer's statement of how a third-party component of an SBOM is supported: its level of support, who the claim is about, the basis for it, and its end-of-support dates or why a date cannot be given. ReARM records it per component, shows it on the release page, and writes it into the SBOMs it exports when the organization turns support disclosure on. This page says where each control is and what it does. What an export carries is on the [Exporting Compliance Artifacts](./exporting-compliance-artifacts#support-attestations-in-exports) page; how an FDA premarket package uses it is on the [Regulatory Packages and Submissions](./regulatory-packages) page.

::: tip Available in both ReARM Community Edition and ReARM Pro
Attesting, bulk attesting, vendored component descriptions, overlay rules and hash justifications work the same in both editions. The FDA premarket (preview) package that prints them is ReARM Pro only.
:::

## Where it is

Everything below is on the release page, tab **BOM Components**, sub-tab **SBOM Components**, in the List view. Above the list a gauge shows how many components of the release have a support disclosure, and whether the organization's support disclosure export is on. The **Support** column shows each component's state. The filter beside the search box shows **All components**, **Support disclosed** or **Not disclosed**.

The **Findings** column counts the component's open findings in the release per severity, adds `KEV <n>` and `<n> suppressed` when they apply, reads `none` when the component has no findings, and opens the component's page, which lists them. Two more filters narrow the list: `Findings: all`, `With findings` (at least one finding, suppressed ones included) or `Without findings`, and, for readers with Finding Analysis read on the release, `Safety: all`, `Safety level declared` or `No safety level declared` (see [On the SBOM components list](./safety-context#sbom-list)). All filters and the search apply together, and the count under the list (`Showing <shown> of <total> matching`) is the number of matching components; changing a filter starts the list again from its first page. The Findings column and the two filters show only when the server provides them; a ReARM Community Edition server that does not yet do so shows the list without them.

An attestation belongs to the component (its canonical purl) in the organization, not to one release: it shows on every release that holds the component. So writing one needs organization write access (READ_WRITE or ADMIN on the organization). The controls show to anyone with write access on the release's component, and with component write but without organization write:

- **Attest all shown**, the **Support** and **Supplier** halves of **Bulk support assessment**, and the vendored components' **Describe**, **Attest** and **Remove description** are disabled, with a sentence that says the action "changes organization-wide data and needs organization write access, which an organization administrator grants in Organization Settings > Users";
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

Two buttons above the list open **Bulk support assessment**:

- **Attest all shown**, shown while the filter is **Not disclosed** and the findings and safety filters are at all;
- **Bulk assessment**, shown while the findings and safety filters are at all.

Otherwise the line "Set the findings and safety filters to all to use bulk actions." shows in their place. The dialog's **Shown components** walk is unchanged: it follows the support filter and the search.

Both need write access on the release's component, and show only in the List view.

The dialog has three halves: **Support**, **Missing hashes** (see [Hash justifications](#hash-justifications)) and **Supplier**. In the Support half:

- **Components**: **Shown components** (the components the current filter shows), **By ecosystem** (a purl type, for example `npm`) or **By namespace** (a purl type and namespace).
- **Scope**, for the two selector forms: **This release**, or **Whole organization (across the organization, every product)**.
- The same fields as for one component, with **Reason for this sweep (audit only, never exported)**.

**Review selection** counts what matches; the confirm button then reads **Attest N components** or **Apply to N components**. A selector that matches more than 1000 components is refused: narrow it by namespace or to this release, or use Shown components. Components that are already attested are skipped, not rewritten. **There is no bulk undo**: correcting a sweep means withdrawing each component on its own, and a withdrawn claim stays on the record. With **Shown components**, **Stop after this batch** stops a running sweep; the selector forms offer no stop. Running the same sweep again is safe.

The **Supplier** half writes one supplier to every matching component that holds none, by ecosystem or namespace, with **Assign to N components**.

## Supplier and licence of one component

**Supplier and licence** in the Actions column fills a component's **Third-party supplier** and **Third-party licence (SPDX expression)** where the uploaded SBOM left them empty. ReARM stores them as an overlay and writes them into an export only into fields the uploaded SBOM left empty. The **Reason (audit only, never exported)** is not exported.

## Vendored components

Below the list, **Software components without an identifier** lists the software nodes of the release's merged SBOM that have no purl or other identifier, for example source code copied into the product. Files, data, cryptographic assets, models and devices are not listed. Each row shows the name, the version and its state: not described, described, or described, assessed.

- **Describe** opens a dialog titled "Describe" with the node's name and version. ReARM mints the identifier from the name and version (`pkg:generic/vendored/<name>@<version>`; the exported purl adds `?vendored=true`). Fill **Origin**, **Supplier**, **Licence (SPDX)** and **Description**, with a **Reason (audit only, never exported)**. **Copy from** copies the fields of an earlier version of the same name. From then on the export writes the node with that identifier and description.
- **Attest**, once the node is described, opens **Record support attestation (vendored component)**, the same form as for one component.
- **Remove description** makes the node unidentified again at the next export. It needs a reason. The node's support attestation is kept, and comes back if the node is described again.

A node whose name or version ReARM cannot use offers Describe disabled, with the reason.

## Overlay rules

An overlay rule writes a value to every component that matches it, now and when a later SBOM brings a new match. Rules have no screen yet: they are served by the user GraphQL API.

- `createSbomOverlayRule(orgUuid, rule)`, `updateSbomOverlayRule(ruleUuid, version, rule)` and `setSbomOverlayRuleStatus(ruleUuid, version, status)` (`ACTIVE` or `DISABLED`) need organization write; `sbomOverlayRules(orgUuid)` lists them with organization read. A rule is never deleted, only disabled.
- A rule's `field` is `SUPPLIER` (it sets `supplier`) or `SUPPORT` (it sets `levelOfSupport`, with `justification` required for `NO_LONGER_MAINTAINED` and `ABANDONED`, and an optional `endOfSupportUnknown`). The field cannot change after the rule is created.
- The `matcher` selects components by exact equality on the stored purl, every version: `TYPE` (the purl type), `NAMESPACE` (type and namespace) or `NAME` (type, optional namespace, and name). When rules disagree, the higher `priority` wins, then the more specific matcher.
- A rule is applied to matching components within about a minute. A supplier that a person entered outranks a rule's, field by field. A support rule never overwrites an attestation a person recorded: it writes only components whose support row it owns.

## Hash justifications

Some components of an SBOM have no hash. A hash justification records why. The **Missing hashes** half of **Bulk support assessment** writes them. It is offered to anyone with write access on the release's component; organization write is not needed.

- **Release SBOM**: the release SBOM to justify.
- **Components**: **Shown** (tick components in the list, or **Select all shown**), **By ecosystem** or **By namespace**.
- **Why the hash cannot be given**: "Distribution publishes no per-package hash", "Vendored source, no distributed artifact to hash", "Registry publishes a hash; the build SBOM did not record it" or "Other (explain)". npm, PyPI, Maven Central and most package registries publish a hash: choose the registry reason for a component that came from one.
- **Explanation (printed in the FDA package's missing-information document; required for Other)**.
- **Reason for this change (audit only, never printed; required to clear)**.

**Count matches** shows how many components without a hash match; **Justify** records the justification. **Clear** beside a justified component removes it, with a reason. With support disclosure export on, an SBOM export of the release writes the reason code as the property `reliza:support:justifiedUnknown:hash` on each such component. The [FDA checker rules](./fda-checker-rules) accept that property for the Component Hash check, and in ReARM Pro the [missing-information justification](./regulatory-packages#the-missing-information-justification) of an FDA premarket package prints the Explanation.
