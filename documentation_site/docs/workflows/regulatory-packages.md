# Regulatory Packages and Submissions

::: warning ReARM Pro only
A ReARM Community Edition installation offers no regulatory packages or submissions: its UI shows no package settings and no submissions, and its server serves none (a submission read answers an empty list and a submission act answers `EDITION_UNSUPPORTED`; package settings are ReARM Pro only). See the [edition differences](../tea/#edition-differences) of the TEA page.
:::

A regulatory package is what ReARM assembles for one regulator from one release. A package kind names the regime (`FDA_PREMARKET` today), lists the parts the package holds and says which of them are required. Package settings at a scope say which SBOM profile feeds the SBOM part and how each part is produced. A submission is the immutable record of one assembly of a package for one release: version 1 when its first draft is finalized, and one more version each time a later draft is finalized, each with its manifest and its generated documents, kept for as long as the release is.

**Submissions are never public.** They are never served on the [Transparency Exchange API](../tea/), no external key can read them, and nothing of a submission appears on TEA, whatever the release's TEA publishing settings say.

## Switching FDA premarket on (preview)

FDA premarket is a preview: its packages are not validated for a submission to the FDA. It is off by default, at two levels, and both must be on before anything of it is offered.

1. **The installation.** The operator of the installation makes it available: the Helm value `fdaPremarketAvailable: true`, which sets the backend's `RELIZAPROP_FDA_PREMARKET_AVAILABLE`. Without it, no organization can switch FDA premarket on: an attempt is refused with "FDA premarket (preview) is not available on this ReARM installation. The operator of the installation can make it available."
2. **The organization.** An organization administrator switches it on under **Organization Settings > Admin Settings > Regulatory**, with the switch **FDA premarket (preview)**. Admin Settings is shown to organization administrators only, so only they see the switch in the UI. The API serves the switch to anyone who can read the organization (`fdaPremarketSwitch`); only an organization administrator changes it (`setFdaPremarketSwitch`). Switching it off is always allowed. While the installation does not make it available, the switch is greyed out with "Not available on this ReARM installation: the operator of the installation makes it available."

While FDA premarket is not offered (either level off):

- The UI hides the FDA screens: the FDA half of a component's Medical device tab, a product's Submissions tab, the Regulatory tab of the component settings and of a release, and the package settings editors of the organization and of a perspective. The device class, UDI and support window fields of the Medical device tab stay. While the organization's switch is off (and the installation makes it available), an organization administrator sees a line on a product page saying Submissions are hidden, with a link to Organization Settings > Admin Settings > Regulatory. Other members see nothing.
- The server refuses every act on an FDA premarket draft or submission (start, rebuild, confirm, finalize, discard, return, change reason, edit documentation level, cancel, record as sent, add an FDA number, add a timeline entry, withdraw). While the installation does not make FDA premarket available, the refusal reads "FDA premarket (preview) is not available on this ReARM installation. The operator of the installation can make it available."; while the installation makes it available and the organization has not switched it on, it reads "FDA premarket (preview) is switched off for this organization. An organization administrator can switch it on under Organization Settings > Admin Settings > Regulatory." The Prepare view answers `FDA_PREMARKET_OFF`. A package settings save that would leave `FDA_PREMARKET` enabled is refused, and so is a Medical device setup that asks for the FDA steps; a save that disables, follows a perspective or deletes is allowed.
- The TEA device support statement is withdrawn from a release's collection on its next publish, with the matching sentence above as the skip reason.
- Reads and downloads stay: the submissions, versions, drafts and package settings already stored are listed and read as before, and a version's zip downloads as before.

Every package version built while FDA premarket is a preview carries the stamp **PREVIEW - not validated for submission**:

- as the first footer line of every generated HTML document of the package (the cover summary, the vulnerability assessment summary, the missing information justification and the device support statement);
- in `internal/README.txt`, from its fourth line, and in a draft's README;
- in the record of review: the paragraph in `internal/record-of-review.html` and `"preview": true` in `internal/record-of-review.json`;
- as `"preview": true` in the `build` object of `internal/manifest.json`.

The build records whether it was a preview, and the stamp follows that record, never the switch: a version keeps its stamp when the switch is turned off later. A draft built before the stamp existed must be rebuilt before it can be confirmed or finalized.

## Package kinds and parts

`FDA_PREMARKET` is the only package kind. Its parts, in the order the manifest lists them:

| Part | Requirement | Default selection | File suffix | Media type | What it holds |
|---|---|---|---|---|---|
| `AGGREGATE_SBOM` | `REQUIRED` | `INCLUDE` | `aggregate.cdx.json` | `application/vnd.cyclonedx+json` | The release's aggregated SBOM, generated with the SBOM profile the package settings name |
| `VDR` | `REQUIRED` | `INCLUDE` | `vdr.cdx.json` | `application/vnd.cyclonedx+json` | The vulnerability disclosure report of the release |
| `VEX` | `OPTIONAL` | `INCLUDE` | `vex-statements.cdx.json` or `openvex.json` | `application/vnd.cyclonedx+json` or `application/json` | The exploitability statements of the release, in the format `vexFormat` chooses; a CycloneDX VEX holds the statements only (see [VDR and VEX](#vdr-and-vex)) |
| `VULNERABILITY_ASSESSMENT` | `REQUIRED` | `INCLUDE` | `vulnerability-assessment.html` | `text/html; charset=utf-8` | The vulnerability assessment summary: each finding of the release with its assessment and, where one is recorded, its analyst and date |
| `NARRATIVE` | `REQUIRED` | `INCLUDE` | `cover-summary.html` | `text/html; charset=utf-8` | The cover summary: the release's own, else the organization's template, as print-ready HTML. A version made before this release holds it as `narrative.txt`. |
| `SUPPORT_ADDENDUM` | `REQUIRED` | `INCLUDE` | `support-addendum.csv` | `text/csv; charset=utf-8` | The software support addendum |
| `MISSING_INFORMATION` | `REQUIRED` | `INCLUDE` | `missing-information.html` | `text/html; charset=utf-8` | The justification for missing SBOM information: each component of the package SBOM whose end-of-support date or hash is given as a justified unknown, and the reason; for a missing hash, the manufacturer's explanation; the hashes ReARM added from a package registry, each with the file, the registry and the date ReARM checked it; and, where ReARM linked components that the SBOM gave no dependency relationship, the node whose dependency structure was not determined. Generated from that SBOM and the hash explanations recorded in ReARM. |
| `METHODS_STATEMENT` | `REQUIRED` | `INCLUDE` | `methods-statement.html` | `text/html; charset=utf-8` | The SBOM methods statement: the recipe the SBOM was built with, the counts the SBOM records of what the merge and ReARM's export left out or changed, the findings on the development tools left out, and how the values ReARM added were filled, with bulk entries labelled |
| `DEVICE_SUPPORT_STATEMENT` | `OPTIONAL` | `EXCLUDE` | `device-support-statement.html` | `text/html; charset=utf-8` | The device software support statement; product releases only |
| `RAW_ARTIFACTS` | `OPTIONAL` | `EXCLUDE` | no file | - | References to the release's own artifacts of the chosen artifact types |
| `CHECK_REPORT` | `REQUIRED` | `INCLUDE` | `check-report.json` | `application/json` | The readiness check of the release SBOM the build pinned: the pin, the counts of components without an identifier and of those that may be described as vendored, the dependency links ReARM inferred, and the checking engine's report. For your own records: the zip puts it under `internal/`, not `fda/`. The UI calls it **Check report** |
| `OVERLAY_SNAPSHOT` | `REQUIRED` | `INCLUDE` | `overlay-snapshot.json` | `application/json` | The value snapshot, in `internal/`: the values ReARM holds for the components of the version's SBOM, of these kinds: level of support, party and lifecycle milestones, justified unknowns, supplier, licence, description and classification set by a person or an organization rule, and hashes from a package registry; each with its source and whether the SBOM carries it. Not in it: the free text of an end-of-support unknown, milestone notes, the origin and the recorded name and version of a vendored component, and the properties ReARM derives from these values. The next version's draft compares with it |
| `SAFETY_VIEW` | `REQUIRED` | `INCLUDE` | `safety-view.json` | `application/json` | The safety view, in `internal/`: the safety levels of the release and of the releases it is made of, with their scheme, asset, scope and package, as the release's Safety Context tab works them out when the package is built, built for the organization and not for one reader, with the most stringent level per scheme and the counts. Not in it: who uploaded, accepted or overrode a level, their comments, the source documents, superseded levels and the manufacturer-assigned safety class. A Final version's file is the view at its Finalize: a level accepted after the build makes the draft read as changed (Rebuild first) |
| `SAFETY_IMPACT_REPORT` | `REQUIRED` | `INCLUDE` | `safety-impact-report.json` | `application/json` | The Safety impact report, in `internal/`: the report of the release as its [Safety impact report](./safety-context#safety-impact-report) page works it out when the package is built, in its own JSON format, built for the organization and not for one reader: levels, changes since the baseline, findings on parts with a declared level and the decisions on them, with the names of the people who recorded them. Package URLs in it carry no credentials: a user name or password in their repository_url, download_url or vcs_url is removed, as in the TEA VEX, and a package URL cut to fit keeps no qualifiers. Not in it: the manufacturer-assigned safety class, who uploaded or accepted a level, comments and the source documents. It is a record for reading: ReARM does not compare later reports with it. A Final version's file is the report at its Finalize: a change after the build makes the draft read as changed (Rebuild first) |
| `MANUFACTURER_SAFETY_CLASS` | `REQUIRED` | `INCLUDE` | `safety-class.json` | `application/json` | The manufacturer-assigned safety class, in `internal/`: for each scheme, the class current for the component or product of the package when it is built, and when it was declared; an empty list when none was declared. Not in it: the reason, the risk file reference, who declared it, earlier declarations and the classes of a product's components. A Final version's file is the class at its Finalize: a declaration after the build makes the draft read as changed (Rebuild first) |

A required part cannot be excluded. A required part that produces nothing refuses the act; an optional one is recorded as `SKIPPED` with its reason: `NOT_APPLICABLE`, `NO_CONTENT` or `EXCLUDED_BY_SETTINGS`.

`CLE` exists as a part but belongs to no kind: ReARM's CLE export is not CLE 1.0.0 conformant, and a package carries no document that claims a conformance it lacks. The kinds and their part lists are code (see [Not implemented](#not-implemented)).

Every generated file is named `<stem>-<suffix>`, with the stem `<component name>-<release version>-fda-premarket-v<version>`; characters outside `[A-Za-z0-9._-]` become `-`, and the stem is at most 160 characters. For example, version 3 of a submission of release `1.2.0-rc1` of `Widget Pro` has the support addendum `Widget-Pro-1.2.0-rc1-fda-premarket-v3-support-addendum.csv`. These names differ from the file names of the UI's own downloads of the addendum and the statement on the [Exporting Compliance Artifacts](./exporting-compliance-artifacts) page.

## The documents

No part is a PDF: the addendum is CSV, and the statement, the vulnerability assessment summary, the cover summary, the justification for missing SBOM information and the SBOM methods statement are HTML, by operator decision, and ReARM renders no PDF. The package page can hand each of these documents of a version to the browser's print dialog (see [Printing the statement and the summary](#printing-the-statement-and-the-summary)); a PDF saved there is made by the browser and is not a part.

### The support addendum

The file is titled "FDA software support addendum". A header block (the device, the release, the support window, the counts and a note that the SBOM's support properties are worked out from ReARM's records and are not the attestation) comes first, then the ten columns Component, Version, PURL, Level of support, End of support, Justification, Attestation state, Last assessed, Source and Asserted by, with one row per listed component (see below) in a fixed order (display name lower-cased, version, purl, then uuid), so the same data renders the same bytes. An empty release renders its header and the column row. Source says how the level of support was recorded (for example `manual`, with ` (bulk)` when a bulk act wrote it, or `rule <name> v<version>` when an organization's support rule wrote it, with the name the rule had then), followed by `; justification` or `; bulk justification` when the end of support is a justified unknown. Attestation state says `attested`, or `attested (bulk entry)` when a bulk act wrote the level or the justified unknown. Asserted by names the user who asserted the level of support, followed by `; justification: ` and a second name when another user justified the unknown. No attestation note or party is in the file. How the levels of support, end-of-support dates, vendored component descriptions and hash justifications are recorded is on the [SBOM Support Attestation](./sbom-support-attestation) page.

The file is RFC 4180 CSV with a UTF-8 byte order mark first (a parser strips U+FEFF) and CRLF line ends; the quoting rule is the one the UI's addendum download uses. A cell whose first character is `=`, `+`, `-`, `@`, TAB or CR gets one apostrophe before it, so a spreadsheet never evaluates it. The server-rendered file also puts one apostrophe before such a character when it follows a `;` or a line break inside a cell, so a bulleted or indented line of a multi-line justification shows `'-` in every reader.

Whenever your spreadsheet's list separator is not a comma (a `;` locale, or a separator set by hand to any other character), open the addendum through the spreadsheet's text import with the comma delimiter (in Excel, Data > From Text/CSV with the delimiter set to Comma), never by double-click. ReARM cannot neutralize a separator set by hand; this import is the reader's answer to it.

The addendum downloaded from the release page's export modal (the "Support addendum (CSV)" of the [Exporting Compliance Artifacts](./exporting-compliance-artifacts) page) neutralizes only a leading `=`, `+`, `-`, `@`, TAB or CR. A double-click in a `;` locale can therefore evaluate a formula that follows a `;` or a line break inside a cell of that file, and the text import is the only protection for it. The server-rendered part of a submission also neutralizes those positions; the browser download does not have that rule, which is a UI change.

The server file lists what the package's aggregated SBOM lists: the components of the release that the aggregated SBOM holds, one row for each vendored component described in ReARM (its PURL followed by ` (vendored, described in ReARM)`), and one row for each component of the aggregated SBOM without an identifier. Its count block has four more lines after `Components with no support attestation`: `Components without an identifier`, `Components of this release left out of the aggregate SBOM`, `Components of the aggregate SBOM without a row of this release` and `Vendored components described in ReARM`. The line `Components of the aggregate SBOM without a row of this release` names, after its count, up to 20 of the components it counts, with `(the organization's own component)` after the release's own entries, such as the component release a product folds in. The UI download lists every component of the release and has none of these four lines. When the server file's `Components without an identifier`, `Components of this release left out of the aggregate SBOM` and `Vendored components described in ReARM` read 0, the two files agree except for those four lines, the Generated row, the order of rows that share a lower-cased display name, the apostrophe after a `;` or a line break, and values that begin or end with a space or another blank character, which the two trim differently; otherwise their component rows and `Components in this release` differ as well. The submission's file is the regulatory record.

#### Filling gaps in bulk

The release page's Bulk assessment dialog fills the facts the addendum and the package read, in three halves: Support (a level of support, a justification, a party or an end of support), Missing hashes (why a component of the release SBOM has no hash) and Supplier. Each half lists the components of this release that still need its fact, with a count, and By ecosystem offers the purl types present in the release (an ecosystem the release does not have is named as such, so a supplier's name typed there says so instead of matching nothing). The Support half follows the sweep its form makes: with only an end-of-support justified unknown it lists the components with no end-of-support date or reason, otherwise the ones with no support attestation. Every free-text box carries one of three tags: Exported (the text goes out with the SBOM or the FDA package), Kept in ReARM (shown in ReARM only) or Audit log only (written to the audit log, never leaves ReARM). For components of an ecosystem whose registry publishes a hash for every package file (npm, Maven, PyPI, NuGet, RubyGems, Cargo, Go), the better fix is to regenerate the SBOM with hashes and upload it again, and to justify only what still has no hash.

### The footer of the HTML documents

Every print-ready HTML document of a package ends with the package version (`Package version v2`), the sentence `State when written: Final. Later acts (sent, amended, superseded, withdrawn) are in the ReARM record, not in this file.`, the release SBOM it was built from, the short build fingerprint, and the ReARM version. The file is the record and is never changed after Finalize, so the state of a package version (sent, superseded, withdrawn) is read in ReARM, not from a printed copy. The manifest sha256 is not in the footer: a file cannot carry the sha256 of the manifest that names it. `internal/manifest.json` and the README's verify line link the file to the record. In a draft zip, the copy of each document says "State when written: Draft, not written." in place of that sentence: the copy was made before Finalize. The file of the version, as Finalize stores it, says Final.

### The device support statement

The "Device software support statement" is generated for a product release only; on a component release the part is skipped with `NOT_APPLICABLE`. It needs the three prose slots of Organization Settings (the submission and labeling text) and is refused, naming the missing one, when one is not authored. It renders the device's support window and the coverage sentences, every URL as text and never as a link, under a Content Security Policy that forbids scripts, styles from outside the document, and images. On unchanged data it is byte-identical.

### The cover summary

The cover summary is the manufacturer's own text, under the device, version and organization, in print-ready HTML with the pinned footer. It is not a justification for missing information.

When the draft states an FDA documentation level, the cover summary and the missing-information justification print it under the organization as "Documentation level (stated by the manufacturer): Basic" or "Enhanced"; with none stated, no line is printed.

### The missing-information justification

The "Justification for missing SBOM information" lists each component of the package SBOM whose end-of-support date or hash is given as a justified unknown, grouped by reason, with counts read the way the readiness check counts them, and the number of components that have a hash. Components of type `cryptographic-asset` are not assessed for a hash: they are not counted among the components that have a hash and are not listed under a missing hash, and the summary states how many components were assessed for a hash. It prints the reason code's text and, for a missing hash, the Explanation entered with the hash justification (never the audit Reason); the free text of an end-of-support justification is not printed. A hash justification with the reason Other and no Explanation, or one whose record changed during the build, refuses the build; so does an Explanation over 512 characters or holding a control character or a URL credential. The reason code `PUBLISHED_HASH_NOT_CAPTURED` ("the package registry publishes a hash for this component; the SBOM of the build did not record it") is the one for a component from npm, PyPI, Maven Central, NuGet, crates.io or another registry that publishes hashes, when the build SBOM did not record the hash. When ReARM added hashes from a package registry, a section "Hashes added from package registries" lists each such component with the file, the registry and the date ReARM checked it (see [Hashes from package registries](#hashes-from-package-registries)). When ReARM linked components that the SBOM gave no dependency relationship under the node that holds them, the document ends with a section "Dependency relationships not determined" that names that node (or, when the SBOM records no node, says the components were linked under the node that holds them) and says its dependency structure was not determined; the package SBOM states the same with a compositions entry, aggregate unknown, and readiness shows the dependency relationships row as a review item.

### The SBOM methods statement

The "SBOM methods statement" says how the package SBOM was made, in three sections. How the SBOM was built names the SBOM recipe and where it is set (ReARM's built-in recipe, or a recipe set for the organization, the product or a perspective, with its revision) and each setting of the recipe that decides how the SBOM is built. The Structure row says what the setting means: flat lists every component once at the top level, with a component that an uploaded SBOM nested inside another listed right after it, named under it in the dependency graph and recorded in that component's reliza:export:containmentDependsOn; hierarchical lists each merged SBOM's components under its root. What was left out or changed gives the counts the merge and ReARM's export recorded in the SBOM's metadata, each under its property name: development tools, components with scope optional or excluded, file components, personal data, local paths, credentials, dependency entries naming no component, components linked under the root, and component releases without an SBOM; a count that is not in the SBOM says why, or "not recorded". It also counts two records the merge wrote on the components concerned, with how many components carry them: licence expressions the merge dropped in favour of the licence kept (reliza:license:dropped), and uploaded roots it folded into a release's component (reliza:export:foldedRoot). The counts come from those records, not from a count made when the statement is written. Beside the counts of development tools, of components with scope optional or excluded and of components your organization classified as development tools, the statement names the components left out, each once as name and version, at most 500 to a line and fewer when their names are long; a line that has more ends "and more not listed", and a count whose names ReARM did not record says "names not recorded". For the development tools it left out, the statement then names each one on which the release's vulnerability analysis reported a finding, with the finding and the state of its assessment, or says that there is none. Where a line of development tools has no count or no names recorded, ends "and more not listed", or names a component without a package URL, it says what was not compared. It does not say whether such a component is in the device: that is stated in the finding's assessment. The SBOM's other records, such as its signature records and the version it displays, describe the document and are not listed. Known unknowns and how values were filled counts the components of the SBOM, the levels of support by how they were recorded (one by one, in bulk, by an organization rule, from a supplier's SBOM or enrichment), the justified unknowns (the same counts as the missing-information justification, with those entered in bulk labelled), and the suppliers, licences and descriptions set in ReARM, with each rule that set values by its name and version. It counts only values the SBOM carries: a supplier from an organization rule is not used where the uploaded SBOM names a supplier, and is counted on a line of its own. It ends with how ReARM's values and the uploaded SBOM's are combined: a supplier, licence or description a person entered replaces the uploaded one; a supplier from a rule only fills an empty one; support data and lifecycle milestones replace the uploaded ones; registry hashes are added only where there is no hash.

### Hashes from package registries

An SBOM generator that records no hashes leaves its components hashless, but npm, PyPI and Maven Central publish a digest for every file they serve. ReARM can read those: for a component of a release SBOM that has no hash and whose purl names an npm, PyPI or Maven package from the public registry, it downloads the file the registry publishes for that name and version, checks it against every digest the registry publishes, and, only when all of them match, adds its own SHA-256 and SHA-512 of the file to the SBOMs it serves (the TEA publication and the package's SBOM). Such a component also carries the properties `reliza:support:hashOrigin` (`PACKAGE_REGISTRY`), `reliza:support:hashRegistry` (`npm`, `pypi` or `maven-central`), `reliza:support:hashFile` (the registry's file name), `reliza:support:hashFetchedAt` (when it was checked) and, when the file was read through a mirror the installation configured, `reliza:support:hashMirror` (all five are listed in ReARM's CycloneDX taxonomy, `cyclonedx-taxonomy.md` in the repository). A registry hash identifies the registry's file for that name and version, not necessarily the file the build used, and it is never written beside or instead of a hash the build SBOM carries, nor on the device's own components. The missing-information justification then prints a section "Hashes added from package registries" with one line per such component, and the readiness hash row counts those hashes like any other. A component with a registry hash needs no hash justification; the rest are justified as before. The hashes ride the support metadata of the served SBOM, so an organization with support metadata off gets none, and a document served again keeps a registry hash only while the lookup still stands (an uploaded copy of `reliza:support:hashOrigin` costs that component its hashes).

It is off by default, at two levels:

1. **The installation.** The operator sets the Helm value `registryHashes.enabled: true` (backend `RELIZAPROP_REGISTRYHASHES_ENABLED`). The backend then needs egress to `registry.npmjs.org`, `pypi.org`, `files.pythonhosted.org` and `repo1.maven.org`. An installation with internal mirrors that serve the same APIs (npm version documents, the PyPI JSON API, the Maven repository layout) points `registryHashes.npmUrl`, `registryHashes.pypiUrl`, `registryHashes.pypiFilesUrl` and `registryHashes.mavenUrl` (backend `RELIZAPROP_REGISTRYHASHES_NPMURL`, `_PYPIURL`, `_PYPIFILESURL`, `_MAVENURL`) at them instead; empty values keep the public registries. A URL that is not `https` (plain `http` is accepted only for a mirror), or that holds user information, a query, a fragment, an empty, `.` or `..` path segment, a `;`, or an encoded `.`, `/`, `\`, `%` or `;`, stops the backend at start, naming the property. An air-gapped installation leaves it off and makes no call.
2. **The organization.** An organization administrator turns on **Package registry hashes** under **Organization Settings > Admin Settings > Regulatory**. When on, ReARM sends the name and version of each component without a hash to npm, PyPI or Maven Central (or this installation's mirrors) to read its published hash. Add a skip pattern (one per line) for every private package namespace, for example `@acme/`, so its name is never sent to a public registry. A component whose purl names another repository (`repository_url`), a download URL off the registry, or a VCS URL is never looked up either. While the installation does not make the lookups available, the switch is greyed out with "Package registry lookups are not available on this installation".

The Missing hashes half of the release page's Bulk assessment dialog shows a **Package registry** text after each hashless component: Off, Not looked up (not an npm, PyPI or Maven package from the public registry, or a skip pattern matches it), Not requested, Pending, Found, Not found, Several files (the registry publishes several files for the version and the SBOM does not say which), Too large, Digest mismatch (the file did not match the published digest; the hash is not used) or Failed (tried again later), each with its sentence. New release SBOM versions are queued for lookup on their own; **Look up in package registries** queues the head's hashless components now and asks again for those not found or failed. It needs write permission on the component, and is disabled while the lookups are off. A lookup that ends after a draft was built reaches the package only at the next Rebuild: the dialog then says "Rebuild the draft to add the hashes found", and the draft's readiness shows the change since the build. A Final or Sent version keeps the bytes it was built with.

A PyPI component gets a hash only when its purl names the file with a file_name qualifier, or the version has a single file; most SBOM generators do not write file_name.

### The vulnerability assessment summary

The "Vulnerability assessment summary" has one block per finding of the release (a finding that its sources report with two states has one block per state), closed ones (not affected, false positive or resolved) included, with the severity (with whether an assessment set it or it is as reported by the scan or import that found it) and its CVSS ratings (version, score, band, vector and source, or "not available"), KEV, state, justification, response, discovery method, risk level, controls, the residual risk conclusion, update plan, "Decided in" (the risk file reference, or "not referenced"), "Concluded by" and "Concluded at" (who recorded or confirmed the conclusion and when, marked "derived from history" for a conclusion recorded before ReARM kept this record) of an exploitable finding with its rationale, analyst, date and scope, and what is missing from its assessment. No cell is left empty: a field that the finding's state does not ask for reads "not applicable" with the state, for example "Risk level: not applicable: not affected" (a risk level, controls, a response and a residual risk conclusion are asked only of an exploitable finding), and a field that is asked for but missing reads "not recorded" and is listed under Missing. A discovery method, risk level or controls kept from an earlier state of the finding print only for a state that shows them in the finding analysis dialog (a risk level and controls for an exploitable or resolved finding, a discovery method for any state but in triage); otherwise the cell reads as for a finding that never had one, so a finding moved from exploitable to not affected reads "Risk level: not applicable: not affected". The header names the KEV catalog the readiness check reads (CISA KEV while it is enabled, else VulnCheck KEV), its date and its last synchronization, while a finding is marked KEV when any KEV source of the organization lists or has listed it. Each analyst is named by the user's name in ReARM; the summary never reads a user's e-mail address. The last line of its footer reads: "ReARM records who recorded or confirmed each residual risk conclusion. This is a record of review, not an electronic signature; the decision of record is in the manufacturer's risk management file (Decided in)." It is refused while the release's vulnerability scan is pending, as the VDR is. A draft copy is marked. A finding on a component that the package's release SBOM does not list, for example one the SBOM generator marked as a development, test or build tool, which the recipe leaves out, is listed like any other, with "In the release SBOM" answered no and a count and a note in the header. It is still a finding of the release: the readiness rows count it, and a known exploited one needs its assessment and explanation before Confirm and Finalize.

#### Organization-wide assessments

An assessment recorded once for the whole organization (scope Organization) is not a statement about this device: before a package can be finalized, each finding of the release that rests on one must be confirmed for the release or assessed for it. Until then the must-fix readiness row **Organization-wide assessments confirmed for this release** is open, and Confirm and Finalize are refused. Its button, **Confirm for this release**, needs the Finding Analysis Write permission and lists those assessments with their state, justification, full explanation, analyst and date; an assessment that is not complete cannot be confirmed and must be completed, or the finding assessed for the release. Confirming one records a release-scoped analysis under the confirming person's name, copied word for word from the organization-wide entry, together with that entry; the organization-wide record is not changed. For a product, a finding that comes from a component release is confirmed on that component release. Rebuild the draft after confirming. The summary prints each finding's assessment scope (an organization-wide assessment not confirmed, or confirmed for this release or for the component release the finding comes from, with the date of the organization-wide entry) and two counts in its header: the findings resting on an organization-wide assessment not confirmed for this release, and the findings confirmed from one.

### The SBOM and vulnerability parts

The aggregated SBOM uses the named SBOM profile's recipe exactly as a TEA publication would, as a fresh document with its own serial number and version 1, never the TEA aggregate of the release. `VDR` and `VEX` take `suppressedFindings` (`INCLUDE` or `EXCLUDE`; default `INCLUDE`: each suppressed finding is listed and marked as suppressed), `VEX` also takes `inTriageFindings` (default `EXCLUDE`) and `vexFormat` (`CYCLONEDX_VEX` or `OPENVEX`; default `CYCLONEDX_VEX`). A package settings row saved in the editor with its own part settings (the organization's, or a perspective's or a component's set to Override) before the ReARM release that added the vulnerability assessment summary holds `EXCLUDE` for suppressed findings whether or not anyone chose it, and keeps leaving them out until it is set to `INCLUDE`; the editor says so under such a part. In a package, each finding of the VDR and of a CycloneDX VEX names its component by purl and by a BOM-Link to the component's node in the package's release SBOM, and names the device by a BOM-Link to that SBOM's root. A finding whose component the release SBOM does not list has no component BOM-Link and carries the property `reliza:assessment:outsideReleaseSbom`. No release uuid is used. An OpenVEX VEX names the device by the same BOM-Link as its product.

### VDR and VEX

The VDR carries every finding of the release with the advisory data ReARM holds for it (description, severity ratings, weaknesses, references, affected versions) and ReARM's assessment of it. The VEX carries the statements only: for each vulnerability, its id and source, its other ids (the vulnerability's aliases), whether the device is affected (analysis state, justification, response, detail), the recommended action and workaround, and the assessment properties, naming the same components and the device by the same links as the VDR. In the detail, a planned update is listed as 'Planned update (not yet in place)', not as a risk control. A CycloneDX VEX lists only the components its statements name by purl, with their identity (type, group, name, version, purl). Severity ratings, the assessed severity included, are in the VDR only. The VEX also states as resolved each vulnerability that an earlier version of the device had and this version no longer has, which the VDR does not list; with in-triage findings included, a vulnerability not yet assessed is stated as in triage. The package README says what each file answers. A package version made before this change holds a full-form `vex.cdx.json`, which repeats the VDR's advisory data, severity ratings and components, and its README says so. The release VEX export and TEA's VEX keep the full form. Importing the package's CycloneDX VEX keeps every statement and its other ids. It carries no severity, so the import takes the severity from the importing organization's own analyses or vulnerability records; when it has none, a statement that would be accepted automatically is staged for review instead.

### The raw artifacts

`RAW_ARTIFACTS` is a filter over the release's own artifacts by artifact type, and the part copies no bytes. The manifest lists each artifact as its own `REFERENCED` entry, with the artifact's uuid, version, file name, media type and SHA-256 digest
and no size. An archived, externally stored or digest-less artifact is left out and logged.

## Package settings

Package settings are one row per scope and kind, at the organization, a perspective (ReARM Pro) and a component or product; a component's row is an override or a choice to follow a perspective. They resolve as a whole, like TEA publishing settings, with the same conflict rule, for a product as for a component: a conflict refuses the act with `SETTINGS_CONFLICT`.

The fields:

- the SBOM profile: a name from the SBOM profile catalog, resolved at the component when the package is assembled (`fda` in the built-in);
- per-part options: `selection` (`INCLUDE` or `EXCLUDE`) for every part; `suppressedFindings` for `VDR` and `VEX`; `inTriageFindings` and `vexFormat` for `VEX`; `artifactTypes` for `RAW_ARTIFACTS`;
- a description.

The built-in default for FDA premarket names the SBOM profile `fda` with the kind's default selections, and the kind switched off; saved settings keep the SBOM profile they name. `fda` is ReARM's built-in FDA recipe and cannot be edited: to use other settings, save a copy under another name. Saving a copy does not use it yet. Choose it in the Regulatory settings of the organization, and of each product that has its own settings.

Kinds start switched off: a kind is never on until someone switches it on, at the organization (On by default) or for a product or component (Enabled, or the [Medical device setup](#medical-device-setup)). Start draft, a rebuild, Finalize and the preview on a release whose effective settings leave the kind off are refused with `KIND_DISABLED`; reading, cancelling and the acts on a Final or Sent version stay open. A save is refused when a required part is excluded, when an included `RAW_ARTIFACTS` has no artifact type, when an option does not apply to its part, or when the named SBOM profile does not resolve at the scope. Package settings carry no visibility: nothing they shape is ever public. What the API enforces: reading package settings needs read access on the scope's object, and `savePackageSettings` and `deletePackageSettings` need ADMIN on it (an ADMIN grant on the component or product, on the perspective, or organization-wide; an organization admin holds it at every scope). In the UI, the package settings editor is editable by organization admins, and a perspective, component or product admin can also save through the user GraphQL API.

The package settings editor is per scope and kind, generic over the kinds the server lists. The organization's package settings are under Organization Settings > Admin Settings > Regulatory, in the section "Regulatory package settings" below **Submission and labeling text**, collapsed until opened; a component's or product's on the Regulatory tab of its settings; and a perspective's in its TEA profile dialog on the Perspectives tab of Organization Settings, in the section "Package settings of this perspective" (ReARM Pro). Every one of these editors, the organization's included, shows only while FDA premarket is offered.

The editor's fields:

- **Package kind**: the kind to edit.
- **Mode** (not at the organization): for a component or product, "Inherit: use the perspective or organization settings", "Override: this component defines its own package settings" or "Follow one of its perspectives", with **Followed perspective** for the last; for a perspective, "Inherit: use the organization settings" or "Override: this perspective defines its own package settings".
- **On by default** at the organization, **Enabled** elsewhere: whether the kind is switched on at this scope. The help line under it says what the value does. A component's help line adds "On the Medical device tab this is question 2" (see [Medical device setup](#medical-device-setup)).
- **SBOM profile**: the profile picker for the SBOM part.
- The parts table, with the columns Part, Requirement, Selection and Options. Selection is **Included** or **Excluded**; a required part has no choice and reads "Always included: FDA premarket requires this part".
- **Description**.

**Save** stores the row; at the organization, **Remove** deletes a stored row. A user without the right sees "Read-only: changing regulatory package settings needs admin rights here."

The user GraphQL API serves `packageKinds`, `packageSettings(org, scope, object, kind)`, `packageSettingsOfScope(org, scope, object)`, `packageSettingsOfOrg(org)`, `packageSettingsEffective(org, scope, object, kind)`, `packageSettingsEditorView(org, scope, object, kind)`, `savePackageSettings(org, scope, object, kind, settings)` and `deletePackageSettings(org, scope, object, kind)`; there is no programmatic operation for package settings. Deleting an SBOM profile that package settings name is refused while they would stop resolving it.


### Known exploited vulnerabilities catalog

The readiness check needs the organization's known exploited vulnerabilities (KEV) catalog to have synchronized at least once. It reads the CISA KEV catalog while CISA KEV is enabled for the organization (every organization has it enabled from its creation), else the VulnCheck KEV catalog when that is enabled. So enabling VulnCheck KEV alone does not meet the requirement while CISA KEV is enabled. With neither enabled the row **Known exploited (KEV) findings are assessed** fails with "No KEV catalog is enabled for this organization, so the release cannot be checked against one; an organization administrator enables the CISA KEV integration under Organization Settings > Integrations"; with the catalog in use never synchronized it fails with:

- CISA KEV: "The CISA KEV catalog is enabled for this organization but has not been synchronized yet, so the release cannot be checked against it; it synchronizes on a schedule, and at once when an organization administrator turns CISA KEV off and on again under Organization Settings > Integrations. If it does not synchronize then, see Known exploited vulnerabilities catalog on the Regulatory Packages and Submissions page of the ReARM documentation"
- VulnCheck KEV: "The VulnCheck KEV catalog is enabled for this organization but has not been synchronized yet, so the release cannot be checked against it; it synchronizes on a schedule, and at once when an organization administrator saves the VulnCheck token under Organization Settings > Integrations. If it does not synchronize then, check the token and see Known exploited vulnerabilities catalog on the Regulatory Packages and Submissions page of the ReARM documentation"

Whether a finding is known exploited is read from the listings of every KEV source of the organization, not only the catalog the check reads. A finding stays known exploited when the source that listed it is turned off and when the catalog withdraws the entry: it keeps needing the KEV explanation, counts for the review row **Known exploited (KEV) findings that affect the device**, and stays marked in the VDR, the VEX and the vulnerability assessment summary.

When a catalog synchronizes:

- at once, for one organization, when an organization administrator switches CISA KEV on or saves a VulnCheck token (turning a source off synchronizes nothing);
- on a schedule, every 24 hours by default from two minutes after the backend starts (`relizaprops.kevSyncInterval`, `relizaprops.kevSyncInitialDelay`), unless the installation turns scheduling off.

Where CISA's catalog comes from: `relizaprops.kevFeedUrl` (default `https://www.cisa.gov/sites/default/files/feeds/known_exploited_vulnerabilities.json`) and, when that fetch fails, `relizaprops.kevFeedBackupUrl` (default `https://raw.githubusercontent.com/cisagov/kev-data/refs/heads/develop/known_exploited_vulnerabilities.json`). An installation whose backend cannot reach either can point them at a copy it can reach; that copy must be of CISA's catalog, and it is trusted as CISA's feed is. A fetch that fails stamps nothing, so the catalog stays unsynchronized until a fetch succeeds. A catalog that has synchronized once stays usable however old; there is no staleness limit. ReARM has no upload of a catalog.

KEV notifications are described in [KEV (Known Exploited Vulnerabilities) notifications](../configure/notifications#kev-known-exploited-vulnerabilities-notifications).

## Medical device setup

The Medical device tab of a product's or component's settings sets a device up for FDA premarket packages in one save. Its link text elsewhere in the UI is "Settings > Medical device", for example on the Submissions tab of a product that is not set up.

The tab asks two questions:

1. **"Is Widget Pro a medical device?"** (with the name of the product or component) Yes or No, with the checkbox "Subject to an FDA tracking order (21 CFR 821)". Answering No removes the device support dates. For a device, the tab also shows the UDI fields (Issuing agency, UDI-bearing component, Brand name, Company name, GMDN code) and the **Device support window**.
2. **"Prepare FDA premarket submissions (US)?"** Yes or No. Shown for a device while FDA premarket is offered. Yes switches the kind on in the product's own package settings. On a product, Yes also includes the device support statement, unless the product's row already stores a choice for that part. The line under the answer says which settings apply ("Using organization defaults (FDA recipe)", or "Customized for this product: ..."); **Customize** or **Edit** opens the Regulatory tab.

Under question 2 the tab lists the organization steps, each as done (with a check mark) or as "Not done yet: ...":

- support information (level of support, end-of-support dates) is included in the SBOMs the organization exports;
- the FDA recipe for SBOMs is ready (SBOM profile `fda`);
- the organization's FDA premarket defaults use the FDA recipe.

**Save** writes, in one transaction and in this order, the organization's support disclosure export switch, the organization's FDA premarket package settings (changed to `fda` only when they name `default`; the organization's own on/off state is never changed), the product's own FDA premarket row, and the device answers. Each step runs only where you have the right: the device answers need write on the component, the product's row needs ADMIN on it, and the organization steps need an organization administrator. A step you cannot make is listed as "Still to do: ..." with the server's sentence, for example "An organization administrator must finish the organization steps, under Organization Settings > Admin Settings: General (Support disclosure export), SBOM Profiles and Regulatory". When you hold no unsaved edit, both questions are answered Yes, and at least one step that you can make is pending, the tab offers **Complete setup** in place of Save.

Answering No to question 1 does not switch FDA premarket off: the tab says "FDA premarket submissions stay switched on for Widget Pro: switch them off under Settings > Regulatory".

In the API, `medicalDeviceSetupStatus(component)` (read access on the component) answers the organization's three facts, the product's own row and state, the must-fix lines and the pending steps, and `setUpMedicalDevice(component, setup)` makes the save and answers each step as `WRITTEN`, `UNCHANGED`, `NOT_AUTHORIZED` or `NOT_REQUESTED`. A setup that asks for the FDA steps is refused while FDA premarket is not offered.

To keep this setup in a file, or set it with the CLI or Terraform, see [Medical device setup as code](./medical-device-setup-as-code.md).

## Submissions

### What a submission is

There is one submission per release and kind, with versions numbered from 1. A version is immutable: it is never updated or deleted by the application. A later version is written when a later draft of the release is finalized; it turns the Final version before it `SUPERSEDED`, and the earlier versions stay readable. A cancellation turns a Final version `CANCELLED` and keeps every version and document. A Final version recorded as sent to FDA is `SENT`; a later version of the same submission recorded as sent turns it `AMENDED`; a version of another release that replaces it, once recorded as sent, turns it `SUPERSEDED`; and a Sent version can be withdrawn at FDA (`WITHDRAWN`). Every version stays readable in each of these states.

### Drafting, finalizing, sending, cancelling

A version is written only by finalizing a draft: Start draft, Rebuild, Confirm and Finalize, with Return to draft and Discard on the way (see [Drafting a package in the UI](#drafting-a-package-in-the-ui)). Finalize writes the version from the build it verified and generates nothing again. **Cancel v&lt;n&gt;** (the button names the Final version, for example **Cancel v2**; a reason is required) turns the Final version `CANCELLED`, writes no version, deletes nothing and records nothing at FDA. It cannot be undone: the version can no longer be recorded as sent, and a draft finalized as the next version can be sent instead. Before it sends, Cancel reads the submission again: if the latest version, its state or the Sent version changed since the page was read (for example, another version was finalized, or the version was sent or cancelled), nothing is cancelled and the page asks you to review it again. Other changes, such as a new FDA number or a timeline entry, do not stop it. In a rare race, a version finalized between that check and the cancellation is the one cancelled, and the message after Cancel names it. A version that is not Final cannot be cancelled. Cancel is not Withdraw, which records that a Sent version was withdrawn at FDA.

Four acts record what happens at FDA once a version is Final. **Record as sent** records the latest version, which must be Final, as sent: it names the version shown on the page, a sent date, the submission type (510(k) Traditional, Special or Abbreviated, De Novo, PMA, PMA supplement, PDP, HDE or Pre-Submission) and an optional FDA number. While an earlier version is Sent, the form starts with its FDA number; a blank number also keeps it. The form links FDA's page for the chosen submission type; ReARM records the type and does not check it. The sent date must lie between the day before the version was written and tomorrow (UTC). Recording as sent cannot be undone: the version can no longer be cancelled, and its sent date and submission type cannot be changed; the FDA number can, and **Withdraw** records a withdrawal at FDA. The form says this under its fields, and names a missing field only after you change a field, leave the submission type field, or press **Record as sent**. An earlier Sent version of the same submission becomes `AMENDED` by the version sent; when the version sent names a version of another release that it replaces and that version is the Sent one, it becomes `SUPERSEDED`. **Add FDA number** records the FDA number of the Sent version, and reads **Change FDA number** once one is recorded, to replace it (the timeline keeps the previous one) (1 to 32 letters, digits, `/` or `-`, for example K263456, DEN230012 or P200003/S004). **Add timeline entry** records an AI request received, a response sent, or FDA's decision (Cleared or Not cleared, for a decision entry only) with its date and an optional note; it changes no state, and there is no clock or reminder. **Withdraw** withdraws the Sent version at FDA, with a date and a required reason; a later Final version of the submission stays Final, and a later cancelled one stays Cancelled. The date of a timeline entry or a withdrawal must lie between the Sent version's sent date and tomorrow (UTC). `AMENDED` and `SUPERSEDED` are written by the system and name no person. These acts, like Cancel, also run on an archived release or component.

An act answers the act it recorded, the submission, the version and the draft as it left them, or a refusal. Start draft and Finalize need the release at ASSEMBLED or beyond, and neither the release nor its component archived. An act waits up to 30 seconds for any other publish, hide or submission act on the same release, then is refused with `SUBMISSION_IN_PROGRESS` and can be repeated. A failed act leaves no version (what it uploaded is archived).

### The reason

Start draft takes a reason category and a reason text, the text required for every category but "First version"; Discard, Return to draft, Cancel and Withdraw require a reason. A reason is stripped, at most 2048 characters, and holds no control character (C0, DEL, C1) and no format character (bidirectional controls, zero-width characters, the byte order mark) other than TAB, LF and CR (`REASON_INVALID`). While a draft is Editing, **Change reason** replaces its category and text under the same rules as Start; the change is a "Draft reason changed" act of the draft, which keeps the earlier category and text and is listed in the record of review, and the version, the manifest and the History row carry the reason as it stands at Finalize. A draft's reason is stored on the version it becomes, in the manifest and in the release History; a cancellation's reason is stored on its CANCEL act and in the History row, and the UI shows it on the version and on the History row. It is **never part of a notification** (see [Notifications and audit](#notifications-and-audit)).

### The documentation level

A draft can state the Documentation Level of FDA's 2023 premarket guidance for device software functions, Basic or Enhanced. Every draft starts with none stated. While the draft is Editing, **Edit documentation level** sets or clears it; the change is a "Documentation level changed" act of the draft, which keeps the earlier level and is listed in the record of review, and it makes the build stale, so rebuild before Confirm or Finalize. The Final version stores the level as it stands at Finalize. ReARM records the level and does not check it; it is not a readiness check.

### Where they appear

The product page's Submissions tab lists the releases of one feature set at a time with their submissions by kind, the latest version, the state and the last act, and names the submissions on releases of the product's other feature sets. It has no actions: a release without a version of a kind shows the link "Start or open a draft on the release page", or the lifecycle it still needs (Assembled or later). The release links, the draft link and each submission's state open the release page on its Regulatory tab (the package page). Until Finalize writes a version, the tab says "No version written yet": a draft lives on its release page. The last act reads "&lt;act&gt; on &lt;time&gt;" on this tab and "&lt;act&gt; on &lt;time&gt; by &lt;name&gt;" on the release page, and names the version it was on when that is not the latest, for example "Withdrawn (v1) on 2026-12-18 10:46 UTC" next to v2 when v1 was withdrawn while v2 is Final.

The release page's Regulatory tab (ReARM Pro; not shown on a document round's release page) is the package page of that release: per kind the submission's state and last act, Start draft while the kind has no draft, **Cancel v&lt;n&gt;** on a Final submission, the draft card, the version switcher (pick a version to see its files, its zip and record of review to download, its manifest, the confirmations recorded for it and its Attached documents section) and the version history with each version's state (a State column).

Once a version is sent, the state reads with its dates and number: "Sent to FDA 2026-11-15 (K263456)", "Withdrawn at FDA 2026-11-20", "Amended by v2", or "Superseded by 2.4.1 v1" (the release version and version of the replacement). A submission whose Sent version is an earlier one shows one more line, for example "v1 sent to FDA 2026-11-15 (K263456)". A Final submission offers **Record as sent** before **Cancel v&lt;n&gt;**; while a version is Sent the submission offers **Add FDA number** (**Change FDA number** once a number is recorded), **Add timeline entry** and **More** > **Withdraw**. Under the submission, the **timeline** lists every act of the package, one line each: the draft acts, the finalizing, the sent, FDA number, timeline, amended, superseded, withdrawn and cancelled acts, and the acts of discarded drafts (marked "discarded draft"), by the day each one names (the day entered for a sent date, a timeline entry or a withdrawal), oldest first, with who recorded it where a person did; when the release is shared with customers on TEA, a last line gives the day it was last published.

#### Drafting a package in the UI

- **Start draft** asks for a reason: "First version" for a kind without a submission; otherwise a response to an FDA request, a correction or other, with a reason text. An earlier Final or Sent version of another release of the component can be named as the one this version replaces (optional). A kind whose package carries the cover summary asks for the release's own cover summary first: the organization default is shown read-only as a starting point, and the prompt does not continue while the text is the organization default unchanged. The first rebuild is requested at once.
- **The draft card** shows the draft's state, who started it and why, the rebuild job (requested, running, built or failed, with the failure text), and, once built, the contents (each part with its size, SHA-256 and a download named by the server), the release SBOM version it pins, and what changed against the previous version (components added, removed or with a changed version, support changes, findings, and value changes: the supplier, licence, description or classification values ReARM applied to a component in both versions that differ from the previous version's value snapshot; a change of a value's source alone is not counted, and a classification that moves a component into or out of the SBOM counts as a component change instead; "value changes not counted (rebuild to count them)" for a draft built before ReARM counted them; "values not compared" when the previous version or this build has no value snapshot, when this version of ReARM does not read the previous version's, or when ReARM could not read or apply the component classifications for this build). **Values from ReARM** lists every value ReARM applied, or its source, that differs from that snapshot, a level of support, a rule version or a milestone among them; support changes already count those the SBOM's support properties show. Once the job stands at built, **Download draft zip** gives the draft's files as one zip with a draft mark (see [Downloading a draft as a zip](#downloading-a-draft-as-a-zip)); a file downloaded from the contents table is the stored file, without a draft mark. The page reads a rebuild in progress every 5 seconds for up to 15 minutes, then every 30 seconds. The contents list the files the draft built; the aggregate SBOM it pins and any attached document it references are in the draft zip, not in this list.
- **Readiness** is checked at each rebuild: the release SBOM the draft pins is checked against the FDA expectations once, and the result is kept with the build as the **Check report** part. The draft card lists one row per check: the ten SBOM checks (SBOM author, SBOM timestamp, supplier name, component name, component version, component hash, unique identifier, dependency relationships, level of support, end-of-support date), vendored code described, the cover summary, every finding assessed, the known exploited (KEV) findings assessed, organization-wide assessments confirmed for this release and a vulnerability scan run on an SBOM of each release, which must be fixed, and the device support dates, the optional parts left out, known exploited findings that affect the device, support claims that disagree (actively maintained with the end-of-support reason "community project, no support commitment") and uncontrolled risks in this release, which are for review. An SBOM check that the engine passes while no component meets it (it rests on justifications alone, or there is nothing to check) is shown as a review row, not a pass, and a Final version's check summary counts it under review. Confirm and Finalize are refused while a must-fix row is open ("must-fix items open", with each row's text) or while readiness could not be checked for the build (rebuild the draft; a build made before readiness was checked needs one rebuild). Fix the rows, then rebuild the draft: Confirm and Finalize are refused when, after the draft was built, a finding of the release was added or removed or its reported state changed, an assessment of one was saved, a finding became known exploited, or the KEV catalog in use changed or synchronized for the first time. A withdrawn residual risk conclusion counts as missing: an exploitable finding whose conclusion was withdrawn fails the every finding assessed row until a conclusion is recorded again (see [Withdrawing a residual risk conclusion](./auditing-findings#withdrawing-a-residual-risk-conclusion)). A row with a button opens the screen that fixes it; a must-fix row without a button is corrected in the SBOM uploaded to the release or, for a product, to the component release that carries the entry, unless its text names another place. The rows and when each passes are listed in [Readiness rules](./readiness-rules); a Final version's check summary names the rule set that judged it. For the rows that page is the authority: where this paragraph and the list differ, the list is right. The optional-parts row lists each optional part the package does not hold and why: left out by the package settings, or the part's own reason, such as no inventory artifact of the selected types.
- **The banner** says "Not built yet", "Inputs unchanged", or how many changes there are since the build, with what moved in words (for example "cover summary changed" or "files of a release changed"), never the identifiers behind them. The count is of changes since the build and the list is of the kinds of input that differ from it, so they can differ: one input can carry several changes (Assign suppliers counts one per component), and an input can be listed without being counted, for example a variant's outbound deliverables, or findings after a catalog update. The banner then says how many inputs, for example "6 changes since this build, in 2 inputs". While a rebuild is requested or running, the readiness rows are greyed and each is tagged "Rebuilding"; after a failed rebuild they are tagged "Not rechecked". Either way they are of the earlier build and may not show changes made since. After a change, until the draft is rebuilt, each open "Must fix" row keeps its red tag and is also tagged "Changed, rebuild to update", whichever input the change was to: the tag does not say the item is fixed, only the rebuild checks it again.
- **A build without the component classifications** shows a warning on the card. ReARM could not read or apply your organization's component classifications when it made the build: its SBOM also lists any component classified Dev and has none of the suppliers, licences and descriptions set in ReARM, so a readiness row can fail for a value you set there, and values are not compared with the previous version. The warning does not turn Confirm off; Finalize is refused. Rebuild the draft, after returning it to editing when it awaits confirmation. A rebuild made while the cause lasts is marked again.
- **Greyed buttons** say why on hover: Confirm and Finalize while a rebuild is in progress or the inputs changed since the build ("Rebuild first"), Finalize while the build was made without the component classifications, Discard while a rebuild is requested, Finalize for the person who confirmed when a second confirmer is required, below Assembled, or when the package already has the version the draft planned. When Finalize or Confirm is off, the card says why under the buttons.
- **Confirm** and **Finalize** each ask to tick the statement "I reviewed the contents and the accepted items and confirm this package is ready for submission." Finalize writes the Final version from the build the card shows; nothing is generated again. **Discard**, **Return to draft** and **Cancel v&lt;n&gt;** ask for a reason, and **Add FDA number** (or **Change FDA number**) for the number; **Record as sent**, **Add timeline entry** and **Withdraw** are forms. A refused act shows the server's sentence and the page reads again.
- **The second confirmer** is a switch under Organization Settings > Admin Settings > Regulatory, "Require a second confirmer for regulatory packages", off by default; an organization administrator changes it. When it is on, one person confirms a built draft and a different person finalizes it. A change applies to drafts already open at their next act: a draft confirmed while it was on and finalized after it was switched off records the finalizer alone, and a draft being edited when it is switched on needs a Confirm by one person and a Finalize by another. An open release page reads the setting again within 30 seconds.
- **While a draft is Editing** a writer edits its sources from the card, never a copy inside the draft: **Edit reason** opens Change reason (see [The reason](#the-reason)), **Edit documentation level** sets or clears the FDA documentation level the draft states (Not stated, Basic or Enhanced; see [The documentation level](#the-documentation-level)), and, for a kind whose package carries the cover summary, **Edit cover summary** edits the release's own cover summary; saving it marks the draft changed, and it needs a Rebuild. Every readiness row, passing or not, has an **Open** link to where its data is kept, except a row whose button already goes there and the SBOM author and SBOM timestamp rows: ReARM sets both when it pins the release SBOM (the author from the organization's name), so those two rows have no Open link and say so instead. Once a draft awaits confirmation, none of these is offered; return it to draft first.

The release History tab records each act as a row of scope SUBMISSION: ADDED when a draft is started and for the first version, CHANGED for a later version (also one finalized over a cancelled version), CHANGED also when a version is recorded as sent (`FINAL v<n>` to `SENT v<n>`) and when a replacement supersedes it (`SENT v<m>` to `SUPERSEDED v<m>`, on the release of the replaced submission); REMOVED when a draft is discarded, a version is cancelled or a Sent version is withdrawn at FDA, with the reason shown with the row when one was given.

### The package page and the organization list

The package page of a kind has its own address: `<your ReARM URL>/release/show/<release uuid>?tab=regulatory&kind=FDA_PREMARKET&version=2`. Opening it shows the release page on its Regulatory tab with that version picked; without `version` the newest version is shown, and a version the package does not have shows the newest too. Picking a version or another tab updates the address in place, so the address can be copied and shared, and the browser's Back button leaves the release.

The **version switcher** above the version history picks the version shown: its files, its downloads, its manifest and its confirmations. Each choice reads the version and its state, and the version on file with FDA (the one currently sent) is marked "(on file with FDA)". The page opens on the newest version unless its address names another. While an older version is shown, a line under the switcher names the newest one, with a button to show it, and a Finalize moves the page to the version it wrote. The Version cell of each history row picks that version too.

**Attached documents** lists the documents the package references (the raw artifacts part) apart from the generated files, each with its file name, media type, size, SHA-256 and a download. A version without one says "No attached documents in this version", or why they were left out.

The **timeline** lists every act of the package, including the acts of drafts that were discarded, so a draft that never became a version still leaves its trace. Under each draft that became a version after this change, and under the open draft once the package has a version, one "While drafting" line counts these kinds of work saved while the draft was open: supplier sweeps, supplier, licence and description edits, support entries, hash justifications, hashes found in package registries, finding assessment changes, organization-wide assessments confirmed for the release, release content changes, edits of the cover summary, the displayed version, the device support dates, the organization FDA statements, the package settings and the SBOM profile, changes of the support disclosure and package registry lookup settings, and builds. Other changes, such as a variant's outbound deliverables, new BOMs of deliverables or source code entries, settings that no longer apply, or scan results, are not counted here; while a draft is open, the banner on its card (above) lists the inputs that changed since its last build. The line names no one and is not part of the record of review, which lists the acts of its version and of the draft it was finalized from; what the work recorded is in the version's documents. When the organization requires a second confirmer, the Confirm line is the first confirmation and the Finalize line of the person who finalized reads "(second confirmation)", for example "Finalized: v2 (second confirmation)".

The package page, the draft card, their dialogs and the submission lists show times in UTC, to the minute, as the generated documents print them (for example 2026-12-18 10:46 UTC). A timeline line for an act with a date you entered (Record as sent, Add timeline entry, Withdraw) shows that date first, then when it was entered in ReARM, for example "2026-12-18 (entered 2026-12-18 10:48 UTC)".

The organization's **Submissions** page (left navigation, shown while FDA premarket is offered to the organization) lists every package of the organization, newest activity first, 50 per page: one row per release and kind with its product, release, kind, version, state, sent day, FDA number and last activity, and one row per discarded draft, with who discarded it and why. The sent day shows only while a version is sent. When the sent day or the FDA number belongs to an earlier version than the one the row shows, it names that version, for example "2026-12-16 (v1)" and "K263140 (v1)"; an FDA number kept from a version that was withdrawn or superseded says so, for example "K263140 (v1, withdrawn)". It lists only packages of components you can read; the others are left out before the count, so the total is yours. Each release links to its package page at the version the row shows. On ReARM CE the page says that regulatory submissions are a ReARM Pro feature.

### The manifest

Every version has a manifest, a JSON document with these fields in this order, a field that is null left out:

- `manifestVersion` (2), `submission`, `version`, `kind`, `createdDate`, `createdBy` (a user uuid, never a name or an e-mail), `reason`;
- `organization`, `organizationName`, `component`, `componentName`, `componentType`, `release`, `releaseVersion`, `releaseIdentifiers` (`idType:idValue`, in the release's order);
- `settings` (`row`, `revision`, `source`, `sourceObject`): the package settings row used;
- `sbomProfile` (`name`, `row`, `revision`, `source`, `sourceObject`): the SBOM profile used, with no `row` and revision 0 for the built-in; `sourceObject` of either is absent for an ORGANIZATION or DEFAULT source;
- `releaseSbom` (`serial`, `version`, `sha256`, `artifact`): the release SBOM the version pins;
- `build` (`fingerprint`, `builtAt`, `closure`, `requestedBy`, `requestedByName`, `preview`): the draft build the version was finalized from, with the releases it read (`closure`) and who asked for it; `preview` is `true` when the build was stamped PREVIEW and absent otherwise;
- `confirmations`, a list of entries (`actor`, `actorName`, `actorEmail`, `capacity`, `confirmedAt`, `statementVersion`): the person who finalized as `AUTHOR`, or, when a second confirmer is required, the person who confirmed as `AUTHOR` and the person who finalized as `SECOND_CONFIRMER`;
- `checkSummary` (`checkerVersion`, `ruleSetVersion`, `profile`, `ranAt`, `verdict`, `score`, `passed`, `passedWithJustified`, `failed`, `review`, `rows` of `rule`, `severity`, `outcome`, `count` and `justified`, and `releaseSbom`): the readiness check that judged the version, every row in rule order (see [Readiness rules](./readiness-rules));
- `newVersionReason` (the reason category, for example `FIRST_VERSION`), `replaces` and `replacesVersion` (the submission and the version number a replacement replaces);
- `parts`, a list of entries (`part`, `requirement`, `outcome`, `artifact`, `artifactVersion`, `fileName`, `mediaType`, `size`, `digests` of `alg` and `value`, `documentSerial`, `documentVersion`, `skipReason`, `detail`): one entry per `PRODUCED` part, one entry for the release SBOM (`AGGREGATE_SBOM`, `REFERENCED`), one entry per referenced artifact of a `REFERENCED` `RAW_ARTIFACTS` part (the `part` value repeats), one entry per `SKIPPED` part with no artifact, no size and no digest. `artifactVersion` is a string (`"1"` for a generated document, the release SBOM's document version for the release SBOM), and `size` an integer on `PRODUCED` entries only: a `REFERENCED` entry keeps the file's stored name in `fileName` and has no `size`. `documentSerial` and `documentVersion` name the document identity of the release SBOM, the VDR and the VEX.

The manifest of version 1 of an `FDA_PREMARKET` submission of a component release, with package settings stored at the organization that include the statement and the raw artifacts, finalized without a second confirmer:

```json
{
  "manifestVersion": 2,
  "submission": "55555555-5555-4555-8555-555555555555",
  "version": 1,
  "kind": "FDA_PREMARKET",
  "createdDate": "2026-10-20T12:00:00Z",
  "createdBy": "55555555-5555-4555-8555-555555555555",
  "reason": "Initial premarket submission",
  "organization": "55555555-5555-4555-8555-555555555555",
  "organizationName": "Example Devices",
  "component": "55555555-5555-4555-8555-555555555555",
  "componentName": "Widget Pro",
  "componentType": "COMPONENT",
  "release": "55555555-5555-4555-8555-555555555555",
  "releaseVersion": "1.2.0-rc1",
  "releaseIdentifiers": ["PURL:pkg:generic/widget-pro@1.2.0-rc1"],
  "settings": {
    "row": "55555555-5555-4555-8555-555555555555",
    "revision": 2,
    "source": "ORGANIZATION"
  },
  "sbomProfile": {
    "name": "fda",
    "revision": 0,
    "source": "DEFAULT"
  },
  "releaseSbom": {
    "serial": "55555555-5555-4555-8555-555555555555",
    "version": 3,
    "sha256": "<64 hex characters>",
    "artifact": "55555555-5555-4555-8555-555555555555"
  },
  "build": {
    "fingerprint": "sha256:<64 hex characters>",
    "builtAt": "2026-10-20T11:40:00Z",
    "closure": ["55555555-5555-4555-8555-555555555555"],
    "requestedBy": "55555555-5555-4555-8555-555555555555",
    "requestedByName": "Dana Example",
    "preview": true
  },
  "confirmations": [
    {
      "actor": "55555555-5555-4555-8555-555555555555",
      "actorName": "Dana Example",
      "actorEmail": "dana@example.com",
      "capacity": "AUTHOR",
      "confirmedAt": "2026-10-20T12:00:00Z",
      "statementVersion": 1
    }
  ],
  "checkSummary": {
    "checkerVersion": "<engine name and version>",
    "ruleSetVersion": "<rule set number>",
    "profile": "fda-premarket",
    "ranAt": "2026-10-20T11:40:00Z",
    "verdict": "<engine verdict>",
    "score": 90,
    "passed": 9,
    "passedWithJustified": 1,
    "failed": 0,
    "review": 0,
    "rows": [
      {"rule": "SBOM_AUTHOR", "severity": "MUST_FIX", "outcome": "PASS", "count": 1},
      {"rule": "SBOM_SUPPLIER", "severity": "MUST_FIX", "outcome": "PASS", "count": 214, "justified": 3}
    ],
    "releaseSbom": {
      "serial": "55555555-5555-4555-8555-555555555555",
      "version": 3,
      "sha256": "<64 hex characters>",
      "artifact": "55555555-5555-4555-8555-555555555555"
    }
  },
  "newVersionReason": "FIRST_VERSION",
  "parts": [
    {
      "part": "AGGREGATE_SBOM",
      "requirement": "REQUIRED",
      "outcome": "REFERENCED",
      "artifact": "55555555-5555-4555-8555-555555555555",
      "artifactVersion": "3",
      "fileName": "Widget Pro-1.2.0-rc1-fda-tea-aggregate.cdx.json",
      "mediaType": "application/vnd.cyclonedx+json",
      "digests": [{"alg": "SHA-256", "value": "<64 hex characters>"}],
      "documentSerial": "urn:uuid:55555555-5555-4555-8555-555555555555",
      "documentVersion": 3
    },
    {
      "part": "VDR",
      "requirement": "REQUIRED",
      "outcome": "PRODUCED",
      "artifact": "55555555-5555-4555-8555-555555555555",
      "artifactVersion": "1",
      "fileName": "Widget-Pro-1.2.0-rc1-fda-premarket-v1-vdr.cdx.json",
      "mediaType": "application/vnd.cyclonedx+json",
      "size": 9120,
      "digests": [{"alg": "SHA-256", "value": "<64 hex characters>"}],
      "documentSerial": "urn:uuid:55555555-5555-4555-8555-555555555555",
      "documentVersion": 1
    },
    {
      "part": "VEX",
      "requirement": "OPTIONAL",
      "outcome": "PRODUCED",
      "artifact": "55555555-5555-4555-8555-555555555555",
      "artifactVersion": "1",
      "fileName": "Widget-Pro-1.2.0-rc1-fda-premarket-v1-vex-statements.cdx.json",
      "mediaType": "application/vnd.cyclonedx+json",
      "size": 2210,
      "digests": [{"alg": "SHA-256", "value": "<64 hex characters>"}],
      "documentSerial": "urn:uuid:55555555-5555-4555-8555-555555555555",
      "documentVersion": 1
    },
    {
      "part": "VULNERABILITY_ASSESSMENT",
      "requirement": "REQUIRED",
      "outcome": "PRODUCED",
      "artifact": "55555555-5555-4555-8555-555555555555",
      "artifactVersion": "1",
      "fileName": "Widget-Pro-1.2.0-rc1-fda-premarket-v1-vulnerability-assessment.html",
      "mediaType": "text/html; charset=utf-8",
      "size": 6045,
      "digests": [{"alg": "SHA-256", "value": "<64 hex characters>"}]
    },
    {
      "part": "NARRATIVE",
      "requirement": "REQUIRED",
      "outcome": "PRODUCED",
      "artifact": "55555555-5555-4555-8555-555555555555",
      "artifactVersion": "1",
      "fileName": "Widget-Pro-1.2.0-rc1-fda-premarket-v1-cover-summary.html",
      "mediaType": "text/html; charset=utf-8",
      "size": 1480,
      "digests": [{"alg": "SHA-256", "value": "<64 hex characters>"}]
    },
    {
      "part": "SUPPORT_ADDENDUM",
      "requirement": "REQUIRED",
      "outcome": "PRODUCED",
      "artifact": "55555555-5555-4555-8555-555555555555",
      "artifactVersion": "1",
      "fileName": "Widget-Pro-1.2.0-rc1-fda-premarket-v1-support-addendum.csv",
      "mediaType": "text/csv; charset=utf-8",
      "size": 3306,
      "digests": [{"alg": "SHA-256", "value": "<64 hex characters>"}]
    },
    {
      "part": "MISSING_INFORMATION",
      "requirement": "REQUIRED",
      "outcome": "PRODUCED",
      "artifact": "55555555-5555-4555-8555-555555555555",
      "artifactVersion": "1",
      "fileName": "Widget-Pro-1.2.0-rc1-fda-premarket-v1-missing-information.html",
      "mediaType": "text/html; charset=utf-8",
      "size": 2875,
      "digests": [{"alg": "SHA-256", "value": "<64 hex characters>"}]
    },
    {
      "part": "METHODS_STATEMENT",
      "requirement": "REQUIRED",
      "outcome": "PRODUCED",
      "artifact": "55555555-5555-4555-8555-555555555555",
      "artifactVersion": "1",
      "fileName": "Widget-Pro-1.2.0-rc1-fda-premarket-v1-methods-statement.html",
      "mediaType": "text/html; charset=utf-8",
      "size": 4120,
      "digests": [{"alg": "SHA-256", "value": "<64 hex characters>"}]
    },
    {
      "part": "DEVICE_SUPPORT_STATEMENT",
      "requirement": "OPTIONAL",
      "outcome": "SKIPPED",
      "skipReason": "NOT_APPLICABLE",
      "detail": "The device support statement describes a DEVICE, so it is generated from a product release. This release is a component release; open the product release that ships it and generate the statement there."
    },
    {
      "part": "RAW_ARTIFACTS",
      "requirement": "OPTIONAL",
      "outcome": "REFERENCED",
      "artifact": "55555555-5555-4555-8555-555555555555",
      "artifactVersion": "3",
      "fileName": "widget-pro-1.2.0-rc1-build-attestation.json",
      "mediaType": "application/json",
      "digests": [{"alg": "SHA-256", "value": "<64 hex characters>"}]
    },
    {
      "part": "RAW_ARTIFACTS",
      "requirement": "OPTIONAL",
      "outcome": "REFERENCED",
      "artifact": "55555555-5555-4555-8555-555555555555",
      "artifactVersion": "1",
      "fileName": "widget-pro-1.2.0-rc1-build-log.txt",
      "mediaType": "text/plain; charset=utf-8",
      "digests": [{"alg": "SHA-256", "value": "<64 hex characters>"}]
    },
    {
      "part": "CHECK_REPORT",
      "requirement": "REQUIRED",
      "outcome": "PRODUCED",
      "artifact": "55555555-5555-4555-8555-555555555555",
      "artifactVersion": "1",
      "fileName": "Widget-Pro-1.2.0-rc1-fda-premarket-v1-check-report.json",
      "mediaType": "application/json",
      "size": 18342,
      "digests": [{"alg": "SHA-256", "value": "<64 hex characters>"}]
    },
    {
      "part": "OVERLAY_SNAPSHOT",
      "requirement": "REQUIRED",
      "outcome": "PRODUCED",
      "artifact": "55555555-5555-4555-8555-555555555555",
      "artifactVersion": "1",
      "fileName": "Widget-Pro-1.2.0-rc1-fda-premarket-v1-overlay-snapshot.json",
      "mediaType": "application/json",
      "size": 5634,
      "digests": [{"alg": "SHA-256", "value": "<64 hex characters>"}]
    },
    {
      "part": "SAFETY_VIEW",
      "requirement": "REQUIRED",
      "outcome": "PRODUCED",
      "artifact": "55555555-5555-4555-8555-555555555555",
      "artifactVersion": "1",
      "fileName": "Widget-Pro-1.2.0-rc1-fda-premarket-v1-safety-view.json",
      "mediaType": "application/json",
      "size": 2210,
      "digests": [{"alg": "SHA-256", "value": "<64 hex characters>"}]
    },
    {
      "part": "SAFETY_IMPACT_REPORT",
      "requirement": "REQUIRED",
      "outcome": "PRODUCED",
      "artifact": "66666666-6666-4666-8666-666666666666",
      "artifactVersion": "1",
      "fileName": "Widget-Pro-1.2.0-rc1-fda-premarket-v1-safety-impact-report.json",
      "mediaType": "application/json",
      "size": 6120,
      "digests": [{"alg": "SHA-256", "value": "<64 hex characters>"}]
    },
    {
      "part": "MANUFACTURER_SAFETY_CLASS",
      "requirement": "REQUIRED",
      "outcome": "PRODUCED",
      "artifact": "77777777-7777-4777-8777-777777777777",
      "artifactVersion": "1",
      "fileName": "Widget-Pro-1.2.0-rc1-fda-premarket-v1-safety-class.json",
      "mediaType": "application/json",
      "size": 310,
      "digests": [{"alg": "SHA-256", "value": "<64 hex characters>"}]
    }
  ]
}
```

Every uuid above is a placeholder; in a stored manifest the release SBOM entry's `artifact` is the `artifact` of `releaseSbom`, its `artifactVersion` and `documentVersion` are the `version` of `releaseSbom`, and its `documentSerial` is `urn:uuid:` and the `serial` of `releaseSbom`. `digests[].value`, the `sha256` values and the hex of `build.fingerprint` are written as placeholders here and are 64 lowercase hex characters in a stored manifest; the digest algorithm label is
`SHA-256`. Sizes, names, instants and the check summary's counts and rows are examples: `checkSummary.rows` holds every row of the readiness check, two are shown, and `checkerVersion`, `verdict` and `score` are the checking engine's, copied unchanged. `detail` is the server's own text and may differ. A part excluded by the package settings appears as `SKIPPED` with `skipReason` `EXCLUDED_BY_SETTINGS` and no `detail`. The release SBOM keeps its stored name in the manifest; the zip names it like the generated files (see [Downloading a version as one zip](#downloading-a-version-as-one-zip)).

The manifest is serialized once, stored verbatim with its sha256, and uploaded as its own document. It carries ReARM's own identifiers, never TEA ids (nothing of a submission has one), and `createdBy` as a user uuid, never a name or an e-mail.

### Downloading the documents

Every part and the manifest is a generated artifact of the release at version `1`. From the UI, download them in the Regulatory submissions section of the release page. From the API:

```
GET <your ReARM URL>/api/manual/v1/artifact/<artifact uuid>/rawdownload?version=1
GET <your ReARM URL>/api/programmatic/v1/artifact/<artifact uuid>/rawdownload?version=1
```

The first is for a signed-in user, the second for a FREEFORM or USER API key or a federated identity (a CI job that a federated trust rule admits). The answer carries the part's media type as `Content-Type` and a `Content-Disposition` attachment with the file name. Downloading needs the Artifact Download function on the release's component, so a member who may finalize a draft may still be unable to download its parts. A generated document is not an artifact of the release's inventory and never becomes one.

### Downloading a version as one zip

On the release page's Regulatory tab every version of a package has **Download zip**. The zip holds the files of that version as they are pinned, each under a name that starts with the component name, the release version, the kind and the version number: the files for the submission under `fda/`, and under `internal/` the manifest (`manifest.json`), its check file (`manifest.sha256`), the files that are for your own records, the record of review as HTML and as JSON, an index of the zip (`zip-index.json`) and `README.txt`, which names every file and says how to check it. The zip of a version is made each time it is asked for; the pinned files in it are byte for byte the stored ones. `README.txt` is stored with the version too, at Finalize (or, for a version made before ReARM stored READMEs, at its first download), so every download of a version carries the same README.

The version's file table on the package page names each generated file, and the release SBOM, as the zip names it (without its folder), with its size. The manifest keeps the release SBOM's stored name in its `fileName` and gives it no `size`, because the package references that file rather than generating it.

```
GET <your ReARM URL>/api/manual/v1/submission/<submission uuid>/version/<version number>/zip
```

The route is for a signed-in user; there is no route for an API key. It needs the Artifact Download function covering the release's component, as a part's download does. Each zip that is served is recorded in the [Download Log](./exporting-compliance-artifacts#download-log) before its first byte is sent.

What the page says, under the buttons of that version, when the answer is not the zip. The sentence stays until the next click on a button of that version:

| Answer | The page says | What to do |
|---|---|---|
| `401` | Your session is not valid any more. Sign in again, then try again. | Reload the page and sign in |
| `403` | ReARM refused this download. It needs the Artifact Download permission on the component of this release. | Ask an organization admin for the function. An unknown submission and a submission of another organization get the same answer |
| `404` | This version of the package was not found. Reload the page. | Reload |
| `409` | This version cannot be delivered as recorded. Nothing was downloaded. Give this message to the administrator of this ReARM instance: (then the server's sentence, which names at most one file of the zip) | A stored file could not be read, no longer matches the sha256 recorded for it, or has none. Nothing is delivered; give the message to the administrator of the ReARM instance |
| `429` | ReARM got too many requests from your account in a short time and refused this one. Try again in about 30 seconds. (the number is the server's) | Wait, then press the button again |
| `503` with `Retry-After` | ReARM is making other package zips right now, or another zip of this organization. Nothing was downloaded. Try again in about 30 seconds. | Press the button again later. ReARM makes two package zips at a time and one per organization: a second zip of your organization is refused at once while one is being made or sent, and a request waits up to 10 seconds for one of the two places. The page does not try again by itself |
| `503` without `Retry-After` | ReARM is not serving downloads at the moment. Try again later; if this stays, tell the administrator of this ReARM instance. | The instance is sealed or its license is not valid |
| any other status | The download failed on the server (HTTP status 500). Try again; if this stays, tell the administrator of this ReARM instance the time of the attempt. (with the status that came) | Try again; the server log of that time holds the reason |

When no answer comes at all the page says "The download did not complete. Check the connection and try again; if this stays, reload the page."

### The record of review

**Record of review (HTML)** and **Record of review (JSON)** download, for one version, the acts ReARM recorded on it (draft started, confirmed, returned to draft, finalized, and what came after, such as superseded or cancelled): who did each, in which capacity, when, and the reason or note as typed, with the manifest sha256 of the version. The Finalize act lists the changes shown before Finalize: components added, removed and changed, support changes, findings changed and value changes; a version whose draft was built before ReARM counted value changes, or whose values were not compared, has no value changes. It names people, with their e-mail: it is an internal record of your organization, not one of the files for the submission. After the acts, a version finalized since ReARM records who concluded lists "Residual risk conclusions of this version": for each exploitable finding with a residual risk conclusion, the conclusion, the update plan, Decided in, Concluded by and Concluded at, as recorded in ReARM when the version was finalized, with the same record-of-review sentence as the summary. A later download of the version shows the same rows, whatever happened to the analyses since. Versions finalized before have no such section. The zip carries the same record under `internal/`, as it stood when that zip was made. The HTML form is a document for a reader: open the saved file in a browser and print it from there. Each export is recorded in the Download Log. A refused export gets the sentences of the table above, except two: an export has no `409`, and it never waits for a turn, so every `503` of an export reads "ReARM is not serving downloads at the moment. Try again later; if this stays, tell the administrator of this ReARM instance."

```
GET <your ReARM URL>/api/manual/v1/submission/<submission uuid>/version/<version number>/record-of-review.html
GET <your ReARM URL>/api/manual/v1/submission/<submission uuid>/version/<version number>/record-of-review.json
```

### Downloading a draft as a zip

Once a draft's rebuild job stands at built, its card has **Download draft zip**. It is a copy for review, not a record: no package version exists yet, so the zip has no manifest, no check file and no record of review, and its `README_DRAFT.txt` says so. Every file name in it carries `_DRAFT`, the zip's own name ends with `_DRAFT.zip`, and each HTML document ReARM generated is delivered as a copy whose title starts with "DRAFT - ", whose page starts with a draft header, and whose footer says "State when written: Draft, not written." where the document of the build says Final. Look at every page of a print or PDF of such a copy before you pass it on: a browser may not repeat the mark on each printed page. The zip also holds the aggregate SBOM and any attached document the package references, and internal/README_DRAFT.txt and internal/zip-index_DRAFT.json, which describe the zip and are not parts.

A file downloaded from the contents table of the draft card is the stored file, without a draft mark; use the draft zip when a draft document is to be passed on.

```
GET <your ReARM URL>/api/manual/v1/submission-draft/<draft uuid>/zip
```

The same function is needed and the same Download Log applies. The server answers `409` with a sentence when the draft has no finished build, changed while the zip was being made, or holds a file that cannot be delivered; the page shows that sentence on the card, as the server wrote it, and reads the draft again. Where that sentence says to rebuild the draft, a member without write access also reads "A rebuild needs write access; ask a member who has it." For a draft that was finalized or discarded (`403`) the card says "ReARM refused this download. It needs the Artifact Download permission on the component of this release. A draft that was finalized or discarded can no longer be downloaded." The other answers read as for the zip of a version, except `404`, which a draft does not have.

### Checking a downloaded zip

`internal/README.txt` of every zip of a version holds one command line made for that zip. Unpack the zip, open a shell in the folder that holds `internal/`, and run it. It needs a POSIX shell with `find`, `grep` and `sha256sum`, as on Linux. Its general form, for a zip that has files under `fda/`, is:

```
( cd internal && LC_ALL=C sha256sum -c manifest.sha256 ) && find fda internal -type f ! -path internal/manifest.json ! -path internal/README.txt ! -path internal/manifest.sha256 ! -path internal/record-of-review.html ! -path internal/record-of-review.json ! -path internal/zip-index.json -exec sha256sum {} + | while read -r h f; do if grep -qiF "\"value\":\"$h\"" internal/manifest.json; then echo "OK      $f"; else echo "FAILED  $f"; fi; done
```

Prefer the line of the README of the zip you hold: it is written for the files of that zip. In a zip without a folder `fda/` the general form above also prints `find: 'fda': No such file or directory`, and the README's own line does not name `fda`.

The check passes when all three are true:

1. The first line printed is `manifest.json: OK`. If it is anything else, the check has failed, whatever is printed after it.
2. The sha256 in `internal/manifest.sha256` equals the manifest sha256 ReARM shows for this package version: on the release page's Regulatory tab, beside **Download manifest** ("manifest sha256") and in the version table. Without this comparison the line shows only that the files in the folder agree with the manifest in the folder, not that they come from ReARM.
3. Each file of `fda/`, and each file of `internal/` other than the six the line leaves out, has a line that starts with `OK`, and no line starts with `FAILED`.

A pass shows that the content of each of those files is the content of a part of the record. It does not show that a file is under its own name: the line compares content, not names. The check file, the index and the two record-of-review files are made when the zip is made, and the README is stored with the version; none of them is checked by this line. A draft zip has no manifest and no such line.

### Printing the statement and the summary

On a version, the device support statement, the vulnerability assessment summary, the cover summary, the justification for missing SBOM information and the SBOM methods statement each have **Print or save as PDF** beside their download. The page fetches the stored document as a download does (the fetch is recorded in the Download Log as a raw artifact download), and hands it to the browser's print dialog, where "Save as PDF" is the browser's own. The document is shown to the browser in a frame that runs no script. A PDF made this way is made by your browser, not by ReARM: it is not a part of the package, it has no sha256 in the manifest, and two browsers can lay it out differently. The stored HTML document stays the record.

The page prints only a document that starts as ReARM writes its generated HTML; for any other file it says "This file is not a document in the form ReARM generates, so this page does not print it. Download the file and open it instead." When the document cannot be fetched, the page says why under the buttons of that version, in the sentences of a download: without the Artifact Download function, "ReARM refused this download. It needs the Artifact Download permission on the component of this release." The draft card has no print button: a draft document is passed on from the draft zip, where it is marked.

### Permissions

| Act | Needs |
|---|---|
| Start draft, Rebuild, Confirm, Return to draft, Change reason, Edit documentation level, Discard, Finalize, Cancel, Record as sent, Add FDA number, Add timeline entry, Withdraw | Read & Write (or higher) covering the release's component: a grant on the component itself, on a perspective that contains it (ReARM Pro; a perspective grant covers every component of the perspective for every act), or the organization-wide type. A release-scoped grant does not suffice, and a Read & Write grant on a product covers the acts on the product's own releases only, not on its components' releases (reach those through a perspective grant). Organization admins have it |
| List a release's submissions, read a submission or a version | Read access covering the release: a grant on the release, on its component, on a perspective that contains the component, on a product that pulls the component in, or the organization-wide type |
| List a product's or component's submissions, preview | Read access covering the component the same way; a release-scoped grant does not suffice |
| Download a part or the manifest | The Artifact Download function in a grant that covers the release's component: on the component, on a perspective that contains it, on a product that pulls it in, or organization-wide |
| Download the zip of a version, a draft zip or the record of review; print an HTML document of a version | The Artifact Download function in a grant that covers the release's component. The buttons are shown to every member who sees the tab; the server decides |

FREEFORM and USER API keys, and federated identities, read through the four programmatic operations below with the same read access, and cannot act on a draft or a submission. EXTERNAL keys (TEA consumer keys) are refused everywhere outside TEA (`401`) and never see a submission. A release, submission, component or artifact of another organization is "not found".

### Refusals

An act or a preview that cannot go ahead answers one of these `SubmissionRefusal` values, with a sentence. The sentences quoted below are the server's; `...` stands for a name or a list that the sentence fills in.

| Value | Meaning |
|---|---|
| `RELEASE_NOT_FOUND` | The release, or its component, does not exist |
| `RELEASE_ARCHIVED` | The release is archived (Start draft and Finalize) |
| `COMPONENT_ARCHIVED` | The release's component is archived (Start draft and Finalize) |
| `LIFECYCLE_TOO_LOW` | The release is below ASSEMBLED (Start draft and Finalize) |
| `ALREADY_SUBMITTED` | No act answers it any more; the value stays in the enum |
| `NOT_SUBMITTED` | An act on a submission (Cancel and the four acts on a Final or Sent version) names no existing submission |
| `STALE_HEAD` | The draft changed since it was opened (Confirm and Finalize), or the draft was planned for a version the package already has (Finalize), or Record as sent named a version that is not the latest |
| `REASON_REQUIRED` | Discard, Return to draft, Cancel or Withdraw without a reason; Start draft without a reason category, without a reason text for any category but "First version", or with "First version" for a kind that has a submission |
| `SUBMISSION_IN_PROGRESS` | Another publish, hide or submission act on the same release held it for 30 seconds; repeat the act |
| `SETTINGS_CONFLICT` | The package settings resolve to a conflict between perspectives |
| `SETTINGS_INVALID` | A stored settings row fails a rule, for example `RAW_ARTIFACTS` included with no artifact type |
| `PROFILE_CONFLICT` | The SBOM profile the package settings name resolves to a conflict at the component |
| `PROFILE_NOT_FOUND` | The SBOM profile the package settings name does not resolve at the component |
| `PART_GENERATOR_MISSING` | The server has no generator for an included part |
| `PART_MISSING` | A required part produced nothing |
| `PART_FAILED` | A part's producer failed, for example a missing prose slot of the statement |
| `GENERATION_FAILED` | The act lost its lease, or a stored document did not read back as uploaded |
| `REASON_INVALID` | The reason is longer than 2048 characters or holds a control character (C0, DEL, C1) or a format character (bidirectional controls, zero-width characters, the byte order mark) other than TAB, LF and CR |
| `ACTOR_NOT_MEMBER` | The acting user is not a current member of the release's organization ("the acting user is not a current member of the organization"), or the user who requested a rebuild no longer is one with write on the component ("Rebuild failed: the user who requested this rebuild is no longer a member with write on this component; request it again") |
| `EDITION_UNSUPPORTED` | The server has no submission support (a ReARM Community Edition server) |
| `KIND_DISABLED` | The kind is not switched on in the component's effective package settings (Start draft, a rebuild, Finalize and the preview), for example "Release Widget Pro 1.2.0: the FDA premarket package is not switched on for product Widget Pro; switch it on under the product's Settings > Regulatory" |
| `INVENTORY_CHANGED` | A file the build pinned or references was removed from the release or archived while the package was being composed ("... was removed from the release or archived; rebuild the draft") |
| `DRAFT_EXISTS` | Start draft while the release already holds a draft of this kind ("A draft already exists for this release and kind") |
| `DRAFT_NOT_FOUND` | No such draft, or one of another organization ("Draft not found") |
| `DRAFT_AWAITING_CONFIRMATION` | The act needs a draft being edited, and this one awaits its second confirmation ("Return to draft first") |
| `BUILD_IN_PROGRESS` | A rebuild of the draft is requested or running ("A rebuild of this draft is in progress; wait for it to finish") |
| `NO_BUILD` | The draft has no usable build ("Rebuild first: this draft has no build", "Rebuild first: the last rebuild of this draft did not finish", "Rebuild first: this build was made before a draft could be finalized" or "Rebuild first: this build was made before readiness was checked") |
| `REBUILD_FIRST` | The inputs moved since the draft's build ("Rebuild first: 3 changes since this build"), or the confirmation was given for an earlier build ("The confirmation was given for an earlier build; return the draft to editing and confirm again"), or the build was made without the component classifications ("Rebuild first: ReARM could not read or apply the component classifications when it made this build, so its SBOM can list components classified Dev.") |
| `CONFIRMATION_REQUIRED` | Finalize without the Confirm the second confirmer needs ("Confirm first; this organization requires a second confirmer"); Confirm where the organization uses no second confirmer; Return to draft on a draft that is not awaiting confirmation |
| `SAME_CONFIRMER` | Finalize by the person who confirmed, while a second confirmer is required ("The second confirmation must come from a different person than the first; ask another member to finalize") |
| `NOT_FINAL` | The act needs a Final latest version (Cancel, Record as sent) |
| `REPLACES_NOT_FOUND` | The version that Start draft names as replaced is missing, of another organization or component, or not readable by you ("The version to replace was not found") |
| `REPLACES_NOT_REPLACEABLE` | The version named as replaced is neither Final nor Sent |
| `SUPPORT_DISCLOSURE_OFF` | A rebuild while support information is not exported: the organization's Support disclosure export is off, or the SBOM profile the package uses leaves support information out |
| `SUPPORT_INJECTION_FAILED` | A rebuild whose merged SBOM carries no support disclosure marker ("Rebuild failed: the merged SBOM carries no support disclosure marker") |
| `PART_MISMATCH` | A stored part no longer matches the build ("... no longer matches this build; rebuild the draft") |
| `PIN_MISMATCH` | The release SBOM the build pinned is no longer stored as built ("The release SBOM this build pinned (version 2) is no longer stored as built; rebuild the draft") |
| `REBUILD_LIMIT` | The organization already has 2 rebuilds in progress ("Rebuild limit: this organization already has 2 rebuilds in progress; wait for one to finish") |
| `MUST_FIX_OPEN` | Confirm or Finalize while a must-fix readiness row of the build is open ("2 must-fix items open: ...", with each row's text) |
| `READINESS_CHECK_FAILED` | Confirm or Finalize when readiness could not be checked for the build ("Readiness could not be checked, so nothing was changed: ... Rebuild the draft; if it fails again, contact your ReARM administrator.") |
| `NOT_SENT` | The act needs a Sent version and the submission has none (Add FDA number, Add timeline entry, Withdraw) |
| `FDA_NUMBER_INVALID` | The FDA number is not 1 to 32 letters, digits, `/` or `-` (Add FDA number; Record as sent when one is given) |
| `DATE_INVALID` | A date is not written as `yyyy-MM-dd`, or lies outside its window: a sent date from the day before the version was written to tomorrow (UTC), a timeline or withdrawal date from the Sent version's sent date to tomorrow (UTC) |
| `DECISION_INVALID` | A decision entry without Cleared or Not cleared, or another entry with a decision |
| `ORGANIZATION_ARCHIVED` | The organization is archived (Start draft and Finalize) |
| `FDA_PREMARKET_OFF` | FDA premarket is not offered to the organization: the installation does not make it available, or the organization switched it off (see [Switching FDA premarket on](#switching-fda-premarket-on-preview)) |

The preview, `submissionPreview(release, kind)`, reports the plan and the first refusal before anything is generated.

### Archiving a product or organization that holds package versions

A product, a component or an organization that holds package versions is archived only after the zip of each of its versions has been downloaded, with all the acts recorded on that version. Until then the archive is refused, nothing is archived, and the refusal says which versions to download, for example:

> Product GlucoView cannot be archived: 2 package versions have no recorded zip download that lists all their acts. Download the zip of each version on its release page (Regulatory tab), then archive again. Versions to download: GlucoView 2.1.0, FDA premarket v1; GlucoView 2.2.0, FDA premarket v1 (acts recorded since its last zip download).

The refusal names at most 20 versions and then says how many more there are. A program reads the error's `extensions.code`, `PACKAGE_EXPORT_REQUIRED`, and `extensions.count`, the number of versions; not the sentence.

What counts is a download of **Download zip** of the version on its release page, by any member who may download it, whose record of review lists every act recorded on that version. A draft zip, a record of review export or a download of one part does not count. Any act recorded on the version after its last zip download (Record as sent, an FDA number, a timeline entry, a withdrawal, a cancellation, or the next version of the same package, which supersedes or amends it) makes that zip count no longer: the version is named again with the note "(acts recorded since its last zip download)", and one more download clears it. The zip of a cancelled, superseded or withdrawn version can still be downloaded. Zip downloads made before this rule came in do not count.

ReARM records that a zip was served, not that anyone kept it: keep the zips you downloaded. Archiving deletes nothing, and ReARM has no delete of a product, a component or an organization. There is no override: no role, flag or setting skips this rule.

The same rule holds for an authoritative catalog apply that archives what the file leaves out: the component is reported as an `ERROR` whose message gives the number of versions only, the other entries are applied, and a dry run reports the same. The duplicate-component repair leaves a duplicate that holds such versions as it is and logs it.

In an archived organization, Start draft, the preview, a draft build and Finalize are refused with `ORGANIZATION_ARCHIVED`, `organization <name> is archived`; a draft build fails with the same sentence. Acts on versions that are already stored (Record as sent, Add FDA number, Add timeline entry, Withdraw, Cancel), zip downloads and record of review exports stay possible for a remaining administrator, also on an archived component. Such an act after the archive is not in a zip downloaded before it.

### Notifications and audit

Notification subscriptions can listen for `RELEASE_SUBMISSION_CREATED` (a first version or a later one; the payload's `act` says `FINALIZE`; the version tells a first version from a later one) and `RELEASE_SUBMISSION_WITHDRAWN` (a cancellation, act `CANCEL` and state `CANCELLED`, or a withdrawal at FDA, act `WITHDRAW` and state `WITHDRAWN`). Record as sent, Add FDA number and Add timeline entry send no notification. The payload carries the release, the submission id, the kind, the state, the version and the act, and no free text: the reason is never rendered in Slack, Teams, e-mail, the inbox or Sentinel, and the e-mail subject is the headline alone, so a webhook consumer that needs the reason reads the version through the API. Every act is a History row and an audit record. See [Notifications](../configure/notifications).

Package versions and every submission act (on a draft or on a version) are insert-only in ReARM: the application adds them and never updates or deletes one, except the one-time fill of a version's reserved signature slot, which nothing writes today. The application never updates an audit row of a submission; the operator's audit rotation can move older audit rows out of the live database. The database does not enforce any of this: protecting the database and its backups is the operator's.

Package notifications now name the act as `FINALIZE` or `CANCEL`. The values `CREATED`, `RESUBMITTED`, `WITHDRAWN` and `CANCELLED` are no longer sent: not in `event.submissionAct` of a subscription filter, not in `act` of a webhook body's payload, not in the Sentinel column `SubmissionAct`. A filter that waits for one of the old values no longer fires. A filter that excludes one of the old values (`!=`, or `!(... in [...])`) now matches every package notification, cancellations included, so a channel that was set up to leave them out starts to receive them: rewrite every filter that names `submissionAct`, and every rule of your own in a webhook receiver or a Sentinel workspace that reads the act; the upgrade's database migration log lists the subscriptions by id. The same two directions apply to `event.submissionState`, whose values became `FINAL` and `CANCELLED` (were `ACTIVE` and `WITHDRAWN`).

The act `WITHDRAW` and the state `WITHDRAWN` are sent again, now for a withdrawal of a Sent version at FDA. A filter kept from before the migration that tests `event.submissionState == "WITHDRAWN"` (then a cancellation) now fires for withdrawals at FDA only, not for cancellations.

| A filter that meant | Write |
|---|---|
| a first version only (was `event.submissionAct == "CREATED"`) | `event.submissionAct == "FINALIZE" && event.submissionVersion == 1` |
| a later version only (was `event.submissionAct == "RESUBMITTED"`) | `event.submissionAct == "FINALIZE" && event.submissionVersion != 1` |
| a cancellation (was `== "WITHDRAWN"` or `== "CANCELLED"`) | `event.submissionAct == "CANCEL"` |
| everything but cancellations (was `!= "WITHDRAWN"`, `!= "CANCELLED"` or `!(event.submissionAct in ["CANCELLED", "WITHDRAWN"])`) | `event.submissionAct == "FINALIZE"` |
| a withdrawal at FDA | `event.submissionAct == "WITHDRAW"` |
| a cancellation or a withdrawal at FDA | `event.submissionAct in ["CANCEL", "WITHDRAW"]` |

### Never public

Submissions are never public. A submission's documents carry no TEA id and no TEA tag, the TEA artifact endpoints answer `404 OBJECT_UNKNOWN` for them, a TEA publication's ride-along artifacts are taken from the release's inventory only, and a PUBLIC TEA publication with Raw artifacts ALL publishes none of them.

### Submissions in the API

The user GraphQL API serves `submissionsOfRelease(release)`, `submissionsOfComponent(component, kind, state)`, `submission(uuid)`, `submissionVersion(submission, version)`, `submissionPreview(release, kind)`, `draft(uuid)` (a draft of a next version, with read access on its release), `submissionVersionCheckRerun(submission, version)`, `submissionsOfOrg(org, kind, limit, offset)` (the organization list; only packages of components the caller can read, filtered before paging), `draftActivityOfRelease(release)`, `Release.submissions` and `Release.discardedDrafts`, and the acts `startDraft(release, kind, reasonCategory, reasonText, replacesSubmission, replacesVersion)`, `discardDraft(draft, reason)`, `confirmDraft(draft, expectedRevision)`, `finalizeDraft(draft, expectedRevision)`, `rebuildDraft(draft)`, `returnDraftToEditing(draft, reason)`, `changeDraftReason(draft, expectedRevision, reasonCategory, reasonText)`, `changeDraftDocumentationLevel(draft, expectedRevision, documentationLevel)`, `cancelSubmission(submission, reason)`, `recordSubmissionSent(submission, version, sentDate, submissionType, fdaNumber)`, `addFdaNumber(submission, fdaNumber, reason)`, `addTimelineEntry(submission, entryKind, entryDate, decision, note)` and `withdrawSubmission(submission, withdrawnDate, reason)`.

`submissionVersionCheckRerun` runs the readiness check of a Final version again: it answers the report its `CHECK_REPORT` part stored and the report the checking engine gives now on the same pinned release SBOM, side by side (`storedChecker`, `stored`, `freshChecker`, `fresh`). It needs the Artifact Download function on the version's release, writes nothing, and is an error for a version finalized before readiness was checked.

The FDA premarket switch is `fdaPremarketSwitch(org)` (read access on the organization), also served as `Release.fdaPremarketSwitch` and `Component.fdaPremarketSwitch`, and `setFdaPremarketSwitch(org, on)` (ADMIN on the organization). Each answers `available` (the installation makes it available), `on` (the organization switched it on), `offered` (both) and `previewText` (the stamp every package carries while FDA premarket is a preview). The Medical device setup is `medicalDeviceSetupStatus(component)` and `setUpMedicalDevice(component, setup)` (see [Medical device setup](#medical-device-setup)).

`createSubmission` and `resubmitSubmission` are no longer served (Start draft, Rebuild, Finalize and Cancel replace them). `withdrawSubmission` is served again, for a Sent version and with a required `withdrawnDate`, so a call in the retired shape `withdrawSubmission(submission, reason)` is refused with a GraphQL validation error and writes nothing. `Submission.lastActKind` and `SubmissionActResult.outcome` are gone (`Submission.lastAct` and the kind of the answer's `act` replace them). A request that names one of them, an API key's read that selects `lastActKind` included, is refused with a GraphQL validation error and writes nothing.

## Programmatic access

FREEFORM and USER API keys, and federated identities, with read access read submissions with `submissionsOfReleaseProgrammatic`, `submissionsOfComponentProgrammatic`, `submissionProgrammatic` and `submissionVersionProgrammatic`, the SBOM profiles behind them with `sbomProfilesProgrammatic` and `sbomProfileEffectiveProgrammatic`, and download the documents at `<your ReARM URL>/api/programmatic/v1/artifact/<artifact uuid>/rawdownload?version=1`. Package settings have no programmatic API, and no key type can act on a draft or a submission. See [Programmatic Access](../configure/programmatic-access).

## Edition differences

Regulatory packages and submissions are ReARM Pro only; the [edition differences](../tea/#edition-differences) of the TEA page cover them together with TEA and SBOM profiles.

## Not implemented

- **Data-driven package definitions.** The kinds and their part lists are code; adding a kind is a server change, and `FDA_PREMARKET` is the only kind.
- **Signing.** Every version has a reserved signature slot that is empty today; the digests in the manifest are the only integrity evidence. Signing waits on a server change.
- **PDF rendering of the addendum, the statement and the summary by ReARM.** Not planned, by operator decision. The package page offers the browser's print dialog for the statement, the summary, the cover summary, the justification for missing SBOM information and the SBOM methods statement of a version; see [Printing the statement and the summary](#printing-the-statement-and-the-summary).
- **Programmatic acts.** The programmatic API has no act on a draft or a submission; a server change.
- **CLE in a package.** It waits on the CLE 1.0.0 alignment listed under [Not implemented yet](../tea/#not-implemented-yet) on the TEA page.
