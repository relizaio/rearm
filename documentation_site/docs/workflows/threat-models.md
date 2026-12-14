---
sidebarDepth: 2
---

# Threat Models and System Models

::: warning ReARM Pro only
Components of kind Document, release references and the server's check of compliance document values are part of ReARM Pro. ReARM Community Edition does not have them: its server has no components of kind Document and no release references, although its UI shows the same **Kind** choice and **References** tab. [Breaking change: compliance document values](#breaking-change-compliance-document-values) says what changes on each edition.
:::

A system model describes the system a threat model is made for: its components, actors, zones, trust boundaries, data flows and use cases. A threat model names the assets, trust boundaries and threats the system is designed against, and their mitigations. ReARM keeps both as files on releases of components made for documents, and lets a document release say which software releases it describes and which other document it was derived from.

ReARM stores these documents and the links between releases. It does not interpret what a document says, and it does not check a document against the software it describes: see [Limits](#limits). How to write a threat model, or a CycloneDX document, is outside this page.

## Document components {#document-components}

Each document gets a component of its own, of kind **Document**; each revision of the document is a release of that component. Use one component for the system model and one for each threat model.

Create the component as in [Create First Component](../tutorials/first-bom#create-first-component). In the form:

1. Set **Kind** to **Document**. The form offers **Generic** and **Document**.
2. Under **Identifiers**, click **Add Identifier**, choose **Specification**, then choose **System model** or **Threat model**.

The kind is set when the component is created and cannot be changed afterwards: a component of another kind cannot become a Document, and a Document cannot become anything else. The component's settings (the tool icon **Component Settings**, tab **Core Settings**) then show **Component Kind** as **Document**, read-only. Identifiers can be added and removed later on the same tab, under **Identifiers**.

The two settings do different jobs. The **Specification** identifier says what the document is, and it is what lets releases of the component describe other releases ([Release references](#release-references)). The kind says how ReARM treats the files:

- The files attached to a release of a Document component are not scanned: they are not submitted to the scan that finds vulnerabilities and policy violations, and they bring no findings. In the **Artifacts** table of the release, each such BOM file carries the tag **Not scanned**.
- A Document release that bundles no other release shows no scan state and no finding counts.
- A Document release that bundles other releases is counted like any other release: it shows the findings of the releases it bundles, and they count in every product above it. Software bundled under a document is never hidden.
- Nothing is refused because of the kind: a Document release takes artifacts and can be bundled into products like any other release.

A product can be of kind **Document** too: the form for a new product has the same **Kind** field, and its settings open with the tool icon **Product Settings**. A Document product whose releases bundle only document releases shows as scanned, with zero findings.

## Holding the documents {#holding-the-documents}

Create a release of the document component for each revision of the document, as in [Create Your First Component Release](../tutorials/first-bom#create-your-first-component-release). Open the release and add the file:

1. Click the **Add Artifact** icon next to **Artifacts**.
2. Under **Select Storage Type**, choose **ReARM**.
3. Under **Select Artifact**, click **Upload File** and choose the file.
4. Fill in **Display Identifier**.
5. Set **Artifact Type** to `BOM`.
6. Click **Add Artifact**.

Attach both kinds of document, system models and threat models, as artifact type `BOM`. What tells them apart is the Specification identifier of their component, not the artifact type. The artifact type `THREAT_MODEL` remains for a threat model kept in another form, such as a PDF.

From a file of artifact type `BOM`, ReARM reads four top-level fields at upload: the format (`bomFormat` or `specFormat`), `specVersion`, `serialNumber` and `version`. For CycloneDX JSON it accepts spec versions 1.0 to 1.7 and 2.0. A CycloneDX 2.0 file is stored as it is: ReARM does not validate it against the CycloneDX 2.0 schema and does not process its content.

## One file per serial number and version {#serial-number-and-version}

ReARM treats the `serialNumber` and `version` of a CycloneDX document as its identity within your organization, and never holds two different files under the same pair:

- A file without a `serialNumber` is refused. ReARM does not make one up.
- The same file uploaded again is not a new version: ReARM answers with the document it already holds.
- A changed file with a `serialNumber` that ReARM already holds must carry a higher `version` than the newest one stored. Otherwise the upload is refused. A stored file is never replaced.

So for a new revision of a document, either keep the `serialNumber` and raise `version`, or give the file a new `serialNumber`. A tool that rewrites a document in place without raising `version` produces a file that ReARM refuses. Who may upload a new version of a `serialNumber` that other components also hold is described in [Who may upload a new version of an SBOM](./exporting-compliance-artifacts#who-may-upload-a-new-version-of-an-sbom).

This follows the CycloneDX standard and is stricter than it. [ECMA-424](https://ecma-international.org/publications-and-standards/standards/ecma-424/), 2nd edition (CycloneDX 1.7), says under "BOM Identity" in clause 5.3: "The bom element has properties for serialNumber and version. Together these two properties form the identity of a BOM." Its clause 6.4, "BOM Version", says: "Whenever an existing BOM is modified, either manually or through automated processes, the version of the BOM should be incremented by 1." The standard says "should"; ReARM requires it.

## A Document product for the set {#document-product}

To keep the documents of one system together, create a product of kind **Document** and bundle the document releases in a release of it. Open the product release while its lifecycle is **Draft** and, on the **Components** tab, click the **Add Component Release** icon next to **Components** once for each document release. [Bundling & Auto-Integrate](./bundling) describes products and their releases.

## Release references {#release-references}

A release reference is a link from one release to another. It is information for people: ReARM shows it on both releases and does nothing else with it. A link is not read by approval policies, changes no finding and no metric, and blocks nothing.

There are two types of link:

| Type | Meaning | Target |
|---|---|---|
| **Describes** | This document release describes the target, as a threat model or a system model describes a software release | One release, or a version range over the releases of one component or product |
| **Derived from** | This document release was made from the target, as a threat model is written against one release of the system model | One release |

### Links that follow a branch or feature set {#branch-links}

A **Describes** link starts either at one release of the document or at a branch of the document's component (on a product: a feature set).

- A release link is the record of exactly this release: it says that this release of the document describes the target, and it stays with that release.
- A branch link is always the current one: it stands for the newest release of the branch that has reached the lifecycle chosen on the link. When a newer release reaches that lifecycle, the link moves to it by itself. No history of what a branch link resolved to is kept.

The lifecycle is **Assembled** unless another is chosen; **Draft**, **Ready to ship** and **General availability** are the other choices. A release has reached a lifecycle when it is at that lifecycle or at a later one. A cancelled, rejected or pending release never counts. A release past general availability still counts. While no release of the branch has reached the lifecycle, the link describes nothing. "Newest" is the release created last, not the highest version: when older versions are added to a branch later, add them in order, keep them below the chosen lifecycle, or use a release link.

A branch link and a release link from the same branch may describe the same target; both are shown. A **Derived from** link always starts at one release.

Add a branch link on the page of the branch or feature set: the link icon opens its links. To change the range or the lifecycle, click **Change** and save; the old link is archived and the new one takes its place.

### Where links show {#where-links-show}

Every release page has a **References** tab. It holds up to four lists:

| List | What it shows |
|---|---|
| **Describes** | The releases and ranges this release describes |
| **Derived from** | The releases this release was derived from |
| **Derived by** | The releases that were derived from this one |
| **Described by** | The document releases that describe this one, by pin or by range |

**Described by** shows on every release, so the page of a software release names the documents that describe it. The other three lists show on releases of a component that carries a **Specification** or **Compliance document** identifier, and elsewhere only when they are not empty.

A link that follows a branch is marked with the branch or feature set it comes from; under **Described by** it shows the release it stands for now, "via feature set X".

A link is marked "superseded by release N" on a release once a newer release of the same branch has reached the link's lifecycle; N is the newest such release. For a release link that lifecycle is always Assembled: the link stays with its release and keeps the mark. For a branch link it is the lifecycle chosen on the link: the link has moved to release N.

With a lifecycle other than Assembled the two kinds can differ on the same release. Take a branch link with General availability chosen, release 1.0.0 at General availability and a newer release 1.1.0 that is only Assembled. The branch link still stands for 1.0.0 and shows there without a mark; on 1.1.0 it shows as "not in effect for this release". A release link of 1.0.0 is already marked "superseded by release 1.1.0".

### Who may add, archive and see links {#link-permissions}

- Adding a link takes write permission on both ends: on the component of the document release, and on the target component or product. Without it the server answers `Not authorized`.
- Archiving a link takes the same write permission on both ends.
- A user sees a link when the user can read both components. A user who cannot read one end does not see the link at all.
- Both ends are in the same organization.
- Links are added, read and archived by signed-in users in the UI. API keys cannot read or write them, and the ReARM CLI has no command for them.

### Adding a link {#adding-a-link}

A **Describes** link starts at a release of a component that carries a **Specification** or **Compliance document** identifier: the server refuses one from any other release. For a **Derived from** link the server has no such rule. The UI shows the **Add link** button only on releases of a component that carries one of the two identifiers, whatever the type of link. Open the document release, open **References**, click **Add link** and fill in:

- **Type**: **Describes** or **Derived from**.
- **Target**: **Component** or **Product**, then the component or product itself. For **Describes**, the target cannot be the document's own component.
- **Target mode**, for **Describes** only: **One release** or **A version range**. A **Derived from** link always names one release.
- For one release: **Branch**, then **Release**. The list offers the newest 500 releases of the branch.
- For a range: **Version range** (next section).
- **Note**: optional, up to 1000 characters.

Then click **Add link**.

### Version ranges {#version-ranges}

A range is a vers range over the release versions of the chosen component, written like `vers:semver/>=1.0.0|<2.0.0`: from 1.0.0 up to, not including, 2.0.0. No spaces; constraints in ascending order, joined with `|`; no `!=`; at most 16 constraints and 1024 characters.

The target decides the prefix, and a link takes no other vers scheme. A target whose version schema is semver, or that has no version schema set, takes `vers:semver/`. A target with any other version schema, such as a calendar one or a four-part one, takes `vers:generic/`. What a bound may look like depends on the prefix:

- Under `vers:semver/`, every bound is a full semantic version, and versions are compared by semver order. `vers:semver/>=1.0.0` is accepted. `vers:semver/>=1.0|<2.0.0` and `vers:semver/>=v1.0.0` are refused.
- Under `vers:generic/`, every bound must start with numbers separated by dots, such as `2026.1.0` or `12`, and versions are compared by those numbers in numeric order: 9.0 is below 10.0. `vers:generic/>=2026.1.0|<2027.1.0` is accepted. `vers:generic/>=main.1`, `vers:generic/>=v1.0|<v2.0` and `vers:generic/>=1.0rc1` are refused: a bound may not start with a letter, and after its numbers nothing may follow except a suffix that begins with `-` or `_`. A number of more than nine digits is refused too. A suffix on a bound, as in `1.0-rc1`, can leave two bounds without an order, and the range is then refused: write bounds without suffixes.

A refused range is answered with one sentence, whatever the rule that failed: "The range cannot be read for the target component: write one canonical vers range that starts with vers:generic/ and has no != constraint." For a semver target it names `vers:semver/` instead. The sentence names the prefix the target takes and does not say which rule failed, so check the range against the rules above.

A range without an upper bound, such as `vers:semver/>=1.0.0`, is a standing range: every later release of the target joins it by itself, new major versions included. ReARM marks such a link **standing**. Give the range an upper bound when the document should stop applying at some version.

What a range covers is worked out when it is read, from the releases the target has at that time:

- Under `vers:semver/`, a pre-release is placed by semver order: `2.0.0-rc.1` is inside `>=1.0.0|<2.0.0`. A version that is not a full semantic version, such as `feature-x.0`, `v1.2.3`, `1.2` or `1.2.3.4`, has no place in the order.
- Under `vers:generic/`, a leading `v` before a digit is ignored: `v2026.12.5` counts as `2026.12.5`. A version that does not start with a number, such as `main.5`, or that has a letter attached to a number, such as `1.0rc1`, has no place in the order. A version with a suffix is placed only when its numbers alone place it against every bound: `1.5.0-rc1` is inside `>=1.0.0|<2.0.0`, and `1.0.0-rc1` has no place there, because it has the numbers of a bound.
- A release whose version has no place in the order is never inside a range, whatever the range says.
- Cancelled and rejected releases are counted like any other.

A document release has at most one live range per type and target. To change it, click **Change range** on the link, edit the range and click **Replace range**: the old link is archived and the new one takes its place.

### Archiving a link {#archiving-a-link}

Click **Archive** on the link and confirm. Links are archived, not deleted; the UI has no list of archived links.

## Worked example {#worked-example}

All names here are made up. A team ships a software product, Storefront, versioned with semver. Its newest release is 2.3.0. The team keeps one system model and two threat models.

**1. The document components.** Three components, each created with **Kind** set to **Document** and one **Specification** identifier:

| Component | Specification identifier |
|---|---|
| Storefront system model | System model |
| Storefront threat model: checkout | Threat model |
| Storefront threat model: account recovery | Threat model |

**2. The releases and files.** Each component gets a release 1.0.0, and each release gets its document as an artifact of type `BOM`. Each file has its own `serialNumber`, for example `urn:uuid:00000000-0000-4000-8000-000000000001` for the system model, and `version` 1.

**3. The Document product.** A product, Storefront security models, created with **Kind** set to **Document**. Its release 1.0.0 bundles release 1.0.0 of each of the three components. The product release shows as scanned, with zero findings.

**4. The links.** Someone with write permission on the document components and on the product Storefront adds, on the **References** tab of each document release:

- On Storefront system model 1.0.0: **Describes**, target product Storefront, **A version range**, `vers:semver/>=2.0.0`. This is a standing range.
- On Storefront threat model: checkout 1.0.0: **Describes**, target product Storefront, **One release**, 2.3.0.
- On Storefront threat model: checkout 1.0.0: **Derived from**, target component Storefront system model, release 1.0.0.
- On Storefront threat model: account recovery 1.0.0: **Describes**, target product Storefront, **A version range**, `vers:semver/>=2.0.0|<3.0.0`.
- On Storefront threat model: account recovery 1.0.0: **Derived from**, target component Storefront system model, release 1.0.0.

**5. What then shows.** On the **References** tab of Storefront 2.3.0, **Described by** lists all three documents: the system model and the account recovery threat model by range, the checkout threat model by pin. When Storefront 2.4.0 is released, the system model and the account recovery threat model describe it without anyone doing anything; the checkout threat model does not, because its link is pinned to 2.3.0. When Storefront 3.0.0 is released, only the system model describes it. On Storefront system model 1.0.0, **Derived by** lists the two threat models.

**6. A new revision.** The checkout threat model is revised. The team creates release 1.1.0 of its component and attaches the revised file, with the same `serialNumber` and `version` 2. A link belongs to the release it was added on, so release 1.1.0 starts without links: the team adds its **Describes** and **Derived from** links again, and bundles release 1.1.0 into a new release of Storefront security models. With a link from the feature set instead, left at the default lifecycle, Assembled, release 1.1.0 would take the link over as soon as it reaches Assembled, and release 1.0.0 would show it as superseded by release 1.1.0.

## Merged SBOMs and delivery over TEA {#delivery-over-tea}

**Merged SBOMs.** A BOM file in a spec version that the SBOM merge does not read is left out of the merged SBOM of its release, of the merged SBOM of every product above it, and of the aggregated SBOM published over TEA. Today this applies to CycloneDX 2.0; the merge reads CycloneDX 1.0 to 1.7. It is a current limit, kept until the CycloneDX 2.0 specification is settled, and not a permanent rule. The file stays attached to its release. A merged SBOM or an aggregated SBOM made from the other BOM files does not say that a file was left out, and the release page shows no notice of it, so whoever reads that SBOM, a TEA consumer included, is not told. The files a publish would leave out can be read through the API, in the field `leftOutOfAggregate` of the query `releaseTeaPublicationView` (`releaseTeaPublicationViewProgrammatic` for API keys). An export of the merged SBOM of a release whose only BOM files are left out is refused, and the message names the files that were left out: the first five by name, the rest by their number.

**Publishing a release of documents.** [Transparency Exchange API](../tea/) describes publishing. A release whose only BOM files are left out has no SBOM to aggregate, and three things follow:

- It is published only by a publish that asks for it, and then with no aggregated SBOM. On the release page, **Publish on TEA** asks first, and its button reads **Publish without SBOM** (**Re-publish without SBOM** for a release that is already published). Through the API, the mutations `publishReleaseOnTea` and `republishReleaseOnTea`, and for API keys `publishReleaseOnTeaProgrammatic` and `republishReleaseOnTeaProgrammatic`, take the argument `noSbom`: with the value `PUBLISH_WITHOUT_AGGREGATE` the release is published, and without the argument, or with `REFUSE`, the publish is refused. The refusal is an error whose message begins with `No SBOMs found:` and names the files that were left out; it carries no reason code, only the classification `BAD_REQUEST`. Whether a publish would meet it can be read beforehand: the field `withoutSbom` of the query `releaseTeaPublicationView` (`releaseTeaPublicationViewProgrammatic` for API keys) lists the releases that a publish would publish and that have no SBOM. An API key can therefore publish such a release with no person involved, and so can a federated identity, a CI job that a [federated trust rule](../configure/programmatic-access#set-up-the-trust-rule) admits: it calls the same mutations as an API key. Whoever sends the publish, a person, an API key or a federated identity, needs the function **Publish Externally (TEA)** together with **Read & Write** permission, granted organization-wide, on a perspective that covers the component or product of the release, or on that component or product itself. With **Read Only** permission the function is not enough, and the server answers `Not authorized`. The organization-wide permission **Administrator** publishes without the function, whoever holds it, a key as well as a person, and so does a global administrator. A permission counts however the caller holds it: as its own, through a user group or an API key group, or from a federated trust rule, which gives the job the permissions the rule sets or lets it act as a Free Form key. Two kinds of key differ: a personal key publishes only while its owner may publish too, and a key bound to one object (the keys of the **Scoped Keys** tab, organization-wide keys among them) or an external key cannot publish at all ([Managing keys in the UI](../configure/programmatic-access#managing-keys-in-the-ui); [Gates](../tea/#gates)). The ReARM CLI has no command for publishing on TEA.
- [Automatic publication](../tea/#automatic-publication), the TEA Publish action, never publishes such a release, because it sends no `noSbom` value.
- Its documents reach a TEA consumer only as raw files, under two conditions: **Raw artifacts** in the TEA publishing settings is **All artifacts** (`ALL`), and the files are attached to the release itself, not to a deliverable or a source code entry. With **Non-BOM artifacts** (`NON_BOM`) or **None** (`NONE`) the documents are not published, because their artifact type is `BOM`. See [Ride-along artifacts](../tea/#ride-along-artifacts).

**All artifacts** also publishes the uploaded SBOM files of every other release that is published under the same settings. A component's own TEA publishing settings can be narrower than those of its product, and the narrower of the two applies.

Everything a publication delivers, these documents included, can be read by everyone the **Visibility** of the TEA publishing settings that apply to the component admits: under `PUBLIC` that is anyone, without a key. A Document component that has no TEA publishing settings of its own takes those of its perspective, or else of the organization, so where those are `PUBLIC` it is `PUBLIC` from the start: give it settings of its own with **Visibility** `PRIVATE` unless its documents are meant for everyone ([TEA publishing settings](../tea/#tea-publishing-settings)).

Release references are not served over TEA.

## Limits {#limits}

- ReARM stores the documents as files. Of a CycloneDX 2.0 file it reads the format, `specVersion`, `serialNumber` and `version` and nothing else: the content is not interpreted and not validated against the schema.
- BOM-Links inside a document are not resolved, and ReARM makes no link from what a document says. Every **Describes** and **Derived from** link is added by hand.
- Links are information only. No approval policy reads them, and nothing checks that a document matches the software it describes.
- A release link belongs to the release it was added on: a new release of the document starts without release links. A branch link follows the newest release that has reached its lifecycle instead, and ReARM keeps no history of which release it stood for earlier.
- Links are added, read and archived in the UI by signed-in users. There is no ReARM CLI command for links, and API keys cannot read or write them.
- Links are not served over TEA.
- CycloneDX 2.0 files are left out of merged SBOMs and of the aggregated SBOMs published over TEA, for now.
- A release that holds only such files is not published by automatic publication (the TEA Publish action). It is published only by a publish that names `PUBLISH_WITHOUT_AGGREGATE`, from the release page or through the API, and its files are published only as raw files under **All artifacts**.
- The kind of a component cannot be changed after creation.
- A document release holds at most 200 live links, of which at most 10 are ranges. One release can be the pinned target of at most 500 live links, and one component or product the target of at most 500 live ranges of each type. A branch or feature set holds at most 200 live links of its own, of which at most 10 are ranges.
- For a target with more than 10,000 releases, a range is tested against the newest 10,000 only. The list of releases inside a range shows the newest 200.

## Breaking change: compliance document values {#breaking-change-compliance-document-values}

**Upgrading ReARM Pro to the release that introduces components of kind Document.** This is a breaking change for an installation that holds **Compliance document** identifiers with values of its own.

From that release on, the value of a **Compliance document** identifier (`COMPLIANCE_DOCUMENT`) must be one of the 21 compliance document types of the Transparency Exchange API:

`SOC_2_TYPE_I`, `SOC_2_TYPE_II`, `SOC_3`, `ISO_27001`, `ISO_27017`, `ISO_27018`, `ISO_27701`, `ISO_42001`, `PCI_DSS`, `HIPAA`, `FEDRAMP`, `GDPR`, `CSA_STAR`, `NIST_800_53`, `NIST_800_171`, `CMMC`, `HITRUST`, `TISAX`, `CYBER_ESSENTIALS`, `CYBER_ESSENTIALS_PLUS`, `EU_DECLARATION_OF_CONFORMITY`.

The values are written exactly as listed, in upper case with underscores: FedRAMP is `FEDRAMP`. In the UI the value is chosen from a list (**Choose a compliance document**) and can no longer be typed.

What changes for you:

- A save with any other value is refused by the server, wherever it comes from: the UI, the API, or the ReARM CLI (`rearm addrelease` with `--relidentifiers` or `--odelidentifiers`). The refusal names the place and the allowed values, for example `component.identifiers[1].idValue: unknown COMPLIANCE_DOCUMENT identifier value 'FedRAMP'; expected one of SOC_2_TYPE_I, ...`.
- Values stored before the upgrade are not converted and not removed. A stored `FedRAMP` stays `FedRAMP`.
- The UI shows a stored value outside the list with a marker, for example "FedRAMP (not a TEA compliance document type)".
- While a component holds such a value, every save of its settings is refused, not only a save that touches the identifiers, until the value is chosen again from the list or the identifier is removed. The same holds for a release in **Draft**: every save from the release page is refused until the value is corrected under **Edit Release Identifiers**.
- A value outside the list is not published over TEA, and a TEA query for it finds nothing. A value outside the list that arrives from another TEA server is not taken over.

After the upgrade, open each component and each Draft release that carries a **Compliance document** identifier, and choose the listed value wherever the marker shows.

On ReARM Community Edition the server does not check the value. The UI offers the same 21 values and shows the same marker, and the server stores and publishes a value outside the list as it is.
