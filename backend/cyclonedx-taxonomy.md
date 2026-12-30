<!--
  SOURCE OF TRUTH: backend/cyclonedx-taxonomy.md in the rearm-core repository, beside the code
  that emits these properties. The copy in relizaio/rearm is GENERATED from it by
  backend/copy-src.sh, so a change made only in that copy is reverted by the next sync.

  It lives next to the code because it did not used to: this file existed only in the
  public mirror, which the Pro build never touches, and that is how properties came to
  be emitted into a REGISTERED CycloneDX namespace with no published definition. Keeping
  it beside the emitters means a change adding a PROP_* constant can define it in the
  same diff, and CyclonedxTaxonomyDocSyncTest fails the build if it does not.
-->
# `reliza` CycloneDX Taxonomy

This is the namespace for CycloneDX properties used by [Reliza](https://reliza.io/) and particularly by [ReARM](https://rearmhq.com).

For details about the taxonomy, refer to the official CycloneDX Taxonomy Repository [here](https://github.com/CycloneDX/cyclonedx-property-taxonomy).

----

## reliza Namespace Taxonomy

| Property | Description |
|----------|-------------|
| `reliza:containerSafeVersion` | The variant of the release version that is safe to use as a container tag, i.e. if the full version is "1.2.3+metadata", this will be "1.2.3" |
| `reliza:displayedVersion` | The version the device or product shows its user, as the manufacturer entered it on the release. Written on `metadata.component` of a merged release BOM when set; absent when not set. It does not replace `metadata.component.version`. |
| `reliza:rearmImport` | Namespace for properties used when importing CycloneDX components to ReARM |
| `reliza:devops` | Namespace for properties used for managing DevOps operations from ReARM |
| `reliza:componentMetadata` | Namespace for additional component metadat properties |
| `reliza:support` | Namespace for per-component software support disclosure (level of support, end-of-support dates and their provenance, and the justified unknowns of the FDA baseline) |
| `reliza:device` | Namespace for the enclosing device release's own lifecycle dates |
| `reliza:export` | Namespace for records of how an exported BOM was produced (document-level, plus four node-level records: `foldedRoot`, `dependenciesInferred` and `containmentDependsOn`, kept, and `releaseNode`, internal) |
| `reliza:license` | Namespace for component-level records of what a merge decided about a node's licence |
| `reliza:assessment` | Namespace for the per-finding vulnerability assessment markers and fields of a generated VDR or VEX |


## reliza:rearmImport Namespace Taxonomy

| Property | Description |
|----------|-------------|
| `reliza:rearmImport:rearmImportable` | Set to "true" if this comopnent can be imported to ReARM, otherwise it will be skipped on import |
| `reliza:rearmImport:componentName` | Component name to use on import (required) |
| `reliza:rearmImport:baseBranch` | Base branch of component, defaults to "main" |
| `reliza:rearmImport:vcsBranch` | VCS branch for this release, defaults to base branch |
| `reliza:rearmImport:vcsUri` | VCS Uri used for this component |
| `reliza:rearmImport:vcsPath` | Path for this component inside VCS repository, defaults to "." |
| `reliza:rearmImport:vcsTag` | VCS Tag for this release |
| `reliza:rearmImport:componentVersionSchema` | Component versioning schema |
| `reliza:rearmImport:branchVersionSchema` | Versioning schema for branches outside of base branch |

## reliza:devops Namespace Taxonomy

| Property | Description |
|----------|-------------|
| `reliza:devops:integrationType` | Enum, known values: FOLLOW, INTEGRATE, TARGET, NONE, UNINSTALL |

## reliza:componentMetadata Namespace Taxonomy

| Property | Description |
|----------|-------------|
| `reliza:componentMetadata:componentDistribution` | Enum, known values: PRIVATE, PUBLIC |

## reliza:support Namespace Taxonomy

Per-component support disclosure, written by ReARM onto components in a served
CycloneDX BOM. Aimed at the software-level-of-support and end-of-support elements
recommended by FDA's premarket cybersecurity guidance (section V.A.4(b)), but not
specific to medical devices.

**`reliza:support:*` and `reliza:device:*` are RESERVED PREFIXES.** Any property under
them found in an uploaded BOM is STRIPPED when ReARM serves the document and re-emitted
from ReARM's own record. A supplier cannot pre-populate them and should not try: values
written upstream will not survive. Their presence in a BOM served by ReARM therefore means
ReARM wrote them. The one exception is the raw download, which serves the artifact as
uploaded: ReARM does not alter it and does not claim to have authored anything in it.

Unless stated otherwise, each property MUST occur at most once per component and is
placed in `components[].properties`. Two exceptions are noted in the table:
`reliza:support:disclosure` and the three component counts
(`reliza:support:unidentifiedComponents`, `reliza:support:unassessedComponents`,
`reliza:support:selfComponents`) are written
once per document in `metadata.properties`, and the `reliza:device:*` pair is written on
`metadata.component`.

The **Since** column says which build emits a property, so a reader can tell what their
own version produces. "unreleased" means it is in the ReARM source but has not reached a
CE release yet; those arrive together at the next source sync.

> **Applicability.** Releases before per-milestone support disclosure emit
> `reliza:support:source` and `reliza:support:lastAssessed` WITHOUT the `:<milestone>`
> suffix, carrying one value for the whole component. The suffix was added because a
> single component's dates can legitimately come from different sources, which one value
> could not express. Those properties are emitted by CE 26.08.95 only when a component
> carries support data, and no CE release has shipped a UI to enter any, so no published
> BOM carries the unsuffixed form.

| Property | Description | Since |
|----------|-------------|-------|
| `reliza:support:levelOfSupport` | The manufacturer's ATTESTED claim about what the component's upstream maintainer is doing. **The value is FDA's phrase verbatim and lowercase -- `actively maintained`, `no longer maintained`, `abandoned` -- NOT an enum name.** Match on those strings; there is no `ACTIVELY_MAINTAINED` on the wire. Absent when nobody has attested a level. Never emitted without `reliza:support:assessedAt`. Assessed per component by a person, or declared by an organisation-wide support rule when `reliza:support:source:levelOfSupport` is `RULE` beside it | unreleased; reaches CE at the next sync |
| `reliza:support:assessedAt` | When a human assessed this component, as an RFC-3339 UTC instant. Caller-supplied, so it may precede the moment the assessment was recorded. Also emitted on its own, with no level, to record that a component WAS assessed and no upstream dates were found. Beside `reliza:support:source:levelOfSupport` = `RULE` it is when a person last saved that rule's value, not a review of this component | unreleased; reaches CE at the next sync |
| `reliza:support:justification` | The manufacturer's stated BASIS for the claim -- what they checked and what they found. Required by ReARM before a negative level (`no longer maintained`, `abandoned`) may be recorded, so a claim about a third party's project always ships with its evidence. Also carries the reason no upstream dates could be found, which is the whole disclosure for a component whose upstream publishes none | unreleased; reaches CE at the next sync |
| `reliza:support:status` | DERIVED, never attested: the support state the recorded dates entail as of the moment the BOM was served. Known values: `SECURITY_ONLY`, `END_OF_SUPPORT`, `WITHIN_SUPPORT_WINDOW` (an end-of-support or end-of-guaranteed-support date is on record and none has passed yet; this says nothing about whether the component is maintained today), `UNKNOWN` (neither date is on record; an end-of-life date alone, which means end of sale, derives nothing). See the note on derived values below | CE 26.08.95; `WITHIN_SUPPORT_WINDOW` unreleased, reaches CE at the next sync |
| `reliza:support:party` | Whether the organisation serving the BOM is the FIRST party for this component's support facts (its own software) or a THIRD party describing a component it does not control. Known values: `FIRST_PARTY`, `THIRD_PARTY` | unreleased; reaches CE at the next sync |
| `reliza:support:source:levelOfSupport` | Provenance of the level-of-support claim. Known value: `RULE`: the level, its `reliza:support:assessedAt` and its justification were declared by an organisation-wide support rule for every matching component, and `assessedAt` is when a person last saved that rule's value. Absent when a person assessed the component | unreleased; reaches CE at the next sync |
| `reliza:support:source:<milestone>` | Provenance of one milestone's date, where `<milestone>` is `endOfGuaranteedSupport`, `endOfSupport` or `endOfLife`. Known values: `MANUAL` (a human recorded it), `SUPPLIER` (from a supplier-provided BOM), `ENRICHED` (machine-gathered). Per milestone, because one component's dates can come from different places | suffixed form unreleased; reaches CE at the next sync; unsuffixed in CE 26.08.95 |
| `reliza:support:lastAssessed:<milestone>` | When that milestone's date was last assessed, as an RFC-3339 UTC instant. Per milestone, same reasoning | suffixed form unreleased; reaches CE at the next sync; unsuffixed in CE 26.08.95 |
| `reliza:support:deviceSupportRisk` | DERIVED: whether the component's end-of-support falls before the enclosing device release's own end-of-support. Known values: `OK`, `EOS_BEFORE_DEVICE`, `UNKNOWN`. Emitted only for a product/device release | unreleased; reaches CE at the next sync |
| `reliza:support:disclosure` | Document-level marker in `metadata.properties` (NOT on `metadata.component`, where the `reliza:device:*` pair goes), describing how the support properties in this BOM were produced. Known values: `derived-non-attested-current-state` (support properties in this document were derived from recorded dates at serve time; a component with none means no date is recorded for it) and `provenance-stripped-no-disclosure` (server-owned properties were removed so nothing here is an uploader's forged claim, but NOTHING was disclosed either -- absence of a support property says nothing about what is recorded; emitted on the SPDX-augmented download and the JSON release SBOM export). TWO KINDS OF DOCUMENT CARRY NO MARKER: the raw download, which is served as uploaded and makes no claim about its contents, and any export whose caller passed `includeSupportMetadata=false`, because the marker qualifies a support statement and a caller who declined the disclosure is not making one. Both are still SWEPT -- the sweep is the anti-spoofing control, the marker is a statement about it. Do not read the second value as the first, and do not read an ABSENT marker as either | first value CE 26.08.95; second unreleased, reaches CE at the next sync |
| `reliza:support:unidentifiedComponents` | Document-level, in `metadata.properties`, written only beside `reliza:support:disclosure` = `derived-non-attested-current-state` (never with the second value, never without a marker). The number of component nodes in this document, as a decimal string, that could not be identified, so no support fact can be matched to them. Identified = purl, or a purl-shaped bom-ref, or cpe. Counts every node in `components[]` at any depth and `metadata.component`, so two nodes with the same purl count twice. `0` is written too | unreleased; reaches CE at the next sync |
| `reliza:support:unassessedComponents` | Document-level, in `metadata.properties`, written only beside `reliza:support:disclosure` = `derived-non-attested-current-state`. The number of component nodes in this document, as a decimal string, that were identified but carry no support property because nobody has assessed them (or the assessment was withdrawn). Identified = purl, or a purl-shaped bom-ref, or cpe. Same node walk as `reliza:support:unidentifiedComponents`; `0` is written too; a node marked `reliza:support:selfComponent` is not counted | unreleased; reaches CE at the next sync |
| `reliza:support:selfComponent` | Written on a component node that is the organization's own release or artifact rather than a third-party dependency: its `sbom_components` row is a root (the `metadata.component` of an SBOM the organization uploaded), or ReARM's merge wrote the node as a release's root and the organization lists its purl nowhere as a component. The value is the literal `true`. The fda-premarket support checks of `rearm bomutils score` do not judge such a node; the coverage gauge and bulk attestation leave it out for the same reason. Server-owned: a copy in an uploaded document is removed | unreleased; reaches CE at the next sync |
| `reliza:support:selfComponents` | Document-level, beside the other two counts: the number of nodes carrying `reliza:support:selfComponent`, as a decimal string; `0` is written too; `reliza:support:unassessedComponents` does not count them | unreleased; reaches CE at the next sync |
| `reliza:support:justifiedUnknown:endOfSupport` | On `components[].properties`, on a component whose end-of-support date cannot be given (FDA guidance V.A.4(b): "a justification for why the information cannot be included"). The value is one `JustifiedUnknownReason` enum name, exactly one of `NO_COMMITTED_END_OF_SUPPORT`, `COMMUNITY_PROJECT`, `SUPPLIER_PUBLISHES_NO_DATE`, `DISTRIBUTION_PUBLISHES_NO_HASH`, `VENDORED_SOURCE_NO_HASH`, `PUBLISHED_HASH_NOT_CAPTURED`, `OTHER`; the free-text reason and any bulk label stay in ReARM and are not written. Written by ReARM from the component's recorded unknown, never from an upload: server-owned and stripped like every `reliza:support:*`. Read only by `rearm bomutils score --profile fda-premarket` (`fda.component.end-of-support`): a component without the end-of-support date but with a recognised code counts as `justified`, and any other value counts as missing. `cisa-2026` and `ntia-2021` ignore it | unreleased; reaches CE at the next sync |
| `reliza:support:justifiedUnknown:hash` | On `components[].properties`, on a component whose hash cannot be given (FDA guidance V.A.4(b): "a justification for why the information cannot be included"). The value is one `JustifiedUnknownReason` enum name, exactly one of `NO_COMMITTED_END_OF_SUPPORT`, `COMMUNITY_PROJECT`, `SUPPLIER_PUBLISHES_NO_DATE`, `DISTRIBUTION_PUBLISHES_NO_HASH`, `VENDORED_SOURCE_NO_HASH`, `PUBLISHED_HASH_NOT_CAPTURED`, `OTHER`; the free-text reason and any bulk label stay in ReARM and are not written. Written by ReARM from the release SBOM's hash justification, never from an upload: server-owned and stripped like every `reliza:support:*`. Read only by `rearm bomutils score --profile fda-premarket` (`fda.baseline.component-hash`): a component without the hash but with a recognised code counts as `justified`, and any other value counts as missing. `cisa-2026` and `ntia-2021` ignore it. The explanation of a hash justification is printed in the FDA package's missing-information document, not in the SBOM. | unreleased; reaches CE at the next sync |
| `reliza:support:hashOrigin` | On `components[].properties`, on a component whose `hashes` ReARM added from a package registry. The value is `PACKAGE_REGISTRY`: every entry of this component's `hashes` was added by ReARM from a package registry and was not in the SBOM the build produced. Written only when the installation has package registry lookups on and the organization has turned on Package registry hashes, only on a component that had no hash (never beside or instead of a build-time hash, never on `metadata.component` or a component marked `reliza:support:selfComponent`), and only after ReARM downloaded the registry's file for the component's name and version and every digest the registry publishes for it matched; the hashes written are ReARM's own SHA-256 and SHA-512 of that file. Such a hash identifies the registry's file, not necessarily the file the build used. Written by ReARM only: server-owned and stripped like every `reliza:support:*`, and a component that carries it in a document ReARM serves again loses its `hashes` together with the mark, so a registry hash never appears without it (an uploaded copy of the mark costs that component its hashes) | unreleased; reaches CE at the next sync |
| `reliza:support:hashRegistry` | Beside `reliza:support:hashOrigin`: the registry the hashes were taken from. Known values: `npm`, `pypi`, `maven-central`. Written by ReARM only, stripped like every `reliza:support:*` | unreleased; reaches CE at the next sync |
| `reliza:support:hashMirror` | Beside `reliza:support:hashOrigin`, only when the file was read through a mirror the installation configured instead of the public registry: the literal `true`. The mirror's address is never written. Written by ReARM only, stripped like every `reliza:support:*` | unreleased; reaches CE at the next sync |
| `reliza:support:hashFile` | Beside `reliza:support:hashOrigin`: the name of the registry file the hashes are of, for example `left-pad-1.3.0.tgz`. Written by ReARM only, stripped like every `reliza:support:*` | unreleased; reaches CE at the next sync |
| `reliza:support:hashFetchedAt` | Beside `reliza:support:hashOrigin`: when ReARM downloaded the file and checked it against the registry's published digests, as an RFC-3339 UTC instant. Written by ReARM only, stripped like every `reliza:support:*` | unreleased; reaches CE at the next sync |

### A note for renderer authors

The CSV and EXCEL forms of the release SBOM export are rendered from the stored BOM and do
NOT pass through the property sweep that the JSON forms get. They are safe today only
because they read a fixed column list -- `name`, `group`, `version`, `purl`, `author`,
`license` -- and never look at `components[].properties`. **Adding a properties column to
either renderer would serve an uploader's forged `reliza:support:*` values under ReARM's
attribution, with no sweep in front of it.** If you add one, route those exports through the
sweep first. Since FDAW-280 they do pass the classification step, which leaves out components the organization classified DEV; nothing else of the JSON seam.

### A note on derived values

`reliza:support:status` and `reliza:support:deviceSupportRisk` are COMPUTED from the
recorded dates at the moment the BOM is served. They are not claims by the
manufacturer, and unlike `reliza:support:levelOfSupport` nobody attested them. Two
consequences for a consumer:

* they can change between two downloads of the same BOM without any data changing,
  because the computation is relative to the current date;
* where a derived value and an attested one appear to disagree -- a
  `levelOfSupport` of `no longer maintained` alongside a far-future
  `cdx:lifecycle:milestone:endOfSupport`, say -- **that disagreement is deliberate and
  is not reconciled**. The attested claim is what a human asserts; the derived one is
  what the dates imply. Both are shown so a reader can judge.

## reliza bom-ref identifiers in the `declarations` block

Not properties. These are `bom-ref` identifiers ReARM mints inside the document-level
CycloneDX `declarations` block (Layer B of the support disclosure), and they use the
registered `reliza` namespace for the same reason the properties do: so a consumer can
tell what this server wrote from what an uploader did. They are listed here because the
namespace is one namespace, and a reader who finds `reliza:claim:...` in a BOM comes
looking in this file.

`declarations` is CycloneDX 1.6+. A BOM served at an earlier spec version carries the
support properties only -- emitting the block there would produce a document that fails
its own declared schema.

| Identifier | Description | Since |
|----------|-------------|-------|
| `reliza:claim:<componentKey>` | `bom-ref` of one `claims[]` entry: what ReARM attests about one component. `<componentKey>` is the component's canonical purl, or its cpe when there is no purl -- the same key the injector matches on | unreleased; reaches CE at the next sync |
| `reliza:evidence:<n>:<componentKey>` | `bom-ref` of one `evidence[]` entry backing a claim. `<n>` is a per-document ordinal, present only to keep the ref unique when one component has several pieces of evidence | unreleased; reaches CE at the next sync |
| `reliza:assessor:<partyRole>` | `bom-ref` of one `assessors[]` entry, where `<partyRole>` is the CycloneDX party role: `manufacturer` for a first-party assessment, `supplier` for a third-party one. Joined to the claims it made by an `attestations[]` entry -- an assessor nothing points at would tell a reader nothing | unreleased; reaches CE at the next sync |
| `reliza:bomref:<componentKey>` | A `bom-ref` ReARM ASSIGNED to a component that arrived without one, so a claim has something to target. Namespaced rather than set to the bare component key for two reasons: it cannot collide with a ref the document already had, and it cannot accidentally resolve a `dependsOn` edge that was dangling before ReARM touched the document. Removed again on any egress that strips, so it never outlives the claim it was minted for | unreleased; reaches CE at the next sync |

Two values inside the block are worth naming because they are not obvious from the
identifiers:

* `claims[].predicate` is `reliza:support:levelOfSupport: <value>` when a level is
  attested, and the bare string `reliza:support:assessed` when the component was
  assessed but no level was published. The second is a real state, not a placeholder:
  the assessment having happened IS the record, and dropping it would make this block
  disagree with the properties about whether the component was assessed at all.
* `evidence[].propertyName` reuses the property names from the `reliza:support` and
  `cdx:lifecycle:milestone` taxonomies above rather than inventing parallel ones, which
  is what lets a consumer reconcile the two layers. `propertyName` is defined by
  CycloneDX as a taxonomy-property reference, so this is its intended use. **The VALUES
  match too**: `reliza:support:party` carries `FIRST_PARTY`/`THIRD_PARTY` in the
  evidence exactly as it does in the property, never the CycloneDX party role. The role
  has its own slot -- the `assessors[]` entry and its `bom-ref` -- because one
  documented property must not carry two vocabularies depending on which layer a
  consumer reads it from.
* The milestone dates (`cdx:lifecycle:milestone:endOfSupport` and its siblings) appear
  as evidence too, each with its OWN assessment instant in `created`, which is what
  per-milestone provenance is for. An attestation whose only content is a date is a
  real and common state: it produces a claim with milestone evidence and no level.
* A level an organisation-wide support rule declared carries one more evidence entry,
  `propertyName` `reliza:support:source:levelOfSupport` with content `RULE` and the level
  evidence's `created`, and neither entry names an `author`: no person assessed it.

**ReARM strips any inbound `declarations` block from an uploaded BOM before serving it,
on every egress and whichever way the export setting is set** -- the same server-owned
guarantee the property namespaces get, and for a stronger reason: `declarations` is the
standard's own attestation vocabulary, so a forged one is more credible than a forged
property, not less.

## reliza:device Namespace Taxonomy

The enclosing device release's own lifecycle dates, written on `metadata.component`
so a reader can compare component dates against the device's. Emitted only for a
product/device release that declares at least one of them.

| Property | Description | Since |
|----------|-------------|-------|
| `reliza:device:endOfSupport` | The device release's end-of-support date (ISO-8601 `YYYY-MM-DD`) | unreleased; reaches CE at the next sync |
| `reliza:device:endOfLife` | The device release's end-of-life date (ISO-8601 `YYYY-MM-DD`) | unreleased; reaches CE at the next sync |

## reliza:export Namespace Taxonomy

Document-level records, in `metadata.properties`, of what an export option did to the
document and whether ReARM signed it, and four node-level records: `reliza:export:foldedRoot`,
of an uploaded root the merge folded into a release's node, `reliza:export:dependenciesInferred`,
of the components a merge linked under a node because no dependency entry named them,
`reliza:export:containmentDependsOn`, of the dependencies the flat structure added under a component, and
`reliza:export:releaseNode`, rebom's stamp on the node it built for a release. A record describes the document a reader
holds, so the "include internal metadata" option does not remove it, unless its row says it is
internal: `releaseNode` is, because the server reads it to mark the organization's own entries
and the reader needs the marker, not the stamp.

| Property | Description | Since |
|----------|-------------|-------|
| `reliza:export:fileComponentsExcluded` | Written by the merge of a release BOM exported with "Leave out file components" (`excludeFileComponents: true`): the number of components of CycloneDX type `file` left out of this document, as a decimal string. `0` means the option was on and nothing matched; an ABSENT property means the option was off and nothing was left out. On a product release it adds what the component merges it was made from had already left out | unreleased; reaches CE at the next sync |
| `reliza:export:danglingRefsDropped` | Written by the merge of a release BOM when `dependencies[]` named bom-refs that resolve to no component or service of the document: the number of dependency entries and `dependsOn`/`provides` items dropped for it, as a decimal string. ABSENT means every reference resolved and nothing was dropped. Counts this document's merge only, not what the merges it was made from dropped | unreleased; reaches CE at the next sync |
| `reliza:export:devComponentsExcluded` | Written by every merge of a release BOM, always (`0` included): the number of components the SBOM generator marked as development, test or build tools (`cdx:npm:package:development=true`, `cdx:maven:component_scope=test`, `cdx:nuget:development=true`, `cdx:go:build_tag`, `cdx:gradle:component_scope` of a test or build configuration) left out of this document, with their nested components, as a decimal string. On a product release it adds what the component merges it was made from had already left out | unreleased; reaches CE at the next sync |
| `reliza:export:optionalScopeDropped` | Written by a merge whose profile leaves scope: optional components out (componentScope RUNTIME_ONLY): the number left out, with their nested components, as a decimal string; absent when the profile keeps them. On a product release it adds what the component merges it was made from had already left out | unreleased; reaches CE at the next sync |
| `reliza:export:devClassifiedExcluded` | Written by ReARM at export into metadata.properties when components the organization classified as development tools (by hand or by an organization rule) were left out: the number of nodes left out, with their nested components, as a decimal string; absent when none was. The release SBOM export leaves them out unless the request asks to include them; the SBOM of TEA publications and FDA packages leaves them out whatever the request asks; the VDR (also a package's VDR part) and the single-artifact download list them. If ReARM cannot read or apply the classifications, nothing is left out, this property is absent and the server logs an error; devClassificationUnavailable is then written, unless the export asked to include these components. Unlike devComponentsExcluded it is not a generator's signal and not a merge count | unreleased; reaches CE at the next sync |
| `reliza:export:devClassifiedIncluded` | Written by ReARM at export into metadata.properties when the export asked to include components the organization classified as development tools (includeDevClassifiedComponents: true) and the document lists some: their number, with their nested components, as a decimal string; absent when none is, or when ReARM cannot read the classifications. Never beside devClassifiedExcluded, never in a TEA publication or an FDA package | unreleased; reaches CE at the next sync |
| `reliza:export:devClassificationUnavailable` | Written by ReARM into metadata.properties, value true, when it could not read or apply the organization's component classifications and the values set in ReARM for a release SBOM that was not asked to include components classified as development tools: none was left out for that classification, so the document can list them, and it carries no supplier, licence or description set in ReARM. Not written when the export asked to include such components, although that export can lack the same values; absent otherwise. Never in a TEA publication, which is refused, nor in a Final FDA package, because a draft with it cannot be finalized. A copy in an uploaded SBOM is not carried into a release SBOM | unreleased; reaches CE at the next sync |
| `reliza:export:excludedScopeDropped` | Written by every merge of a release BOM: the number of components with `scope: excluded` left out of this document, as a decimal string. On a product release it adds what the merges it was made from had left out. Absent when the profile keeps these (FDAW-19) | unreleased; reaches CE at the next sync |
| `reliza:export:personalDataStripped` | Written by every merge of a release BOM: the number of personal-data properties removed and fields edited (maintainer e-mails and npm maintainer or publisher lists in properties, e-mails in `author`, `publisher`, `authors`, contacts and names), as a decimal string. On a product release it adds what the merges it was made from had stripped. Absent when the profile keeps these (FDAW-19) | unreleased; reaches CE at the next sync |
| `reliza:export:localPathsStripped` | Written by every merge of a release BOM: the number of local build paths (absolute `SrcFile`, npm bin and node_modules paths) and `file:` references removed, as a decimal string. On a product release it adds what the merges it was made from had stripped. Absent when the profile keeps these (FDAW-19) | unreleased; reaches CE at the next sync |
| `reliza:export:credentialsStripped` | Written by every merge of a release BOM, always: the number of URLs whose userinfo carried a credential and was removed (external references, URL-valued properties, service endpoints, licence URLs, purl URL qualifiers), as a decimal string. On a product release it adds what the merges it was made from had stripped | unreleased; reaches CE at the next sync |
| `reliza:export:orphanComponentsLinked` | Written by every merge of a release BOM, always: the number of top-level components no dependency entry named that were made direct dependencies of the document's root, as a decimal string. On a product release it adds what the merges it was made from had linked. A copy of any of these seven on a node other than the document's `metadata.properties` is removed on export. Each node they were linked under carries `reliza:export:dependenciesInferred` | unreleased; reaches CE at the next sync |
| `reliza:export:componentsWithoutSbom` | Written by the merge of a product release BOM when it lists component releases ReARM holds no SBOM for: the number of components carrying `reliza:sbom:missing`, as a decimal string. ABSENT means every component release of the product had an SBOM | unreleased; reaches CE at the next sync |
| `reliza:export:foldedRoot` | Written by the merge of a component or product release BOM on its root (`metadata.component`) when an SBOM uploaded against the release itself (for a product, the product release's own upload) described the release (its root purl carries `belongsto=RELEASE` and its name, version and group are the release's): that uploaded root was folded into the release's own node, which took the upload's values and kept its own where the upload had none. One entry per folded root, the value that root's bom-ref. It travels with the node: in a product release BOM it sits on that release's node. ABSENT means no uploaded root was folded | unreleased; reaches CE at the next sync |
| `reliza:export:dependenciesInferred` | Written by the merge of a component or product release BOM on its root (`metadata.component`) when that merge made top-level components that no dependency entry named direct dependencies of the root: their number, as a decimal string. A `compositions` entry with `aggregate: unknown` lists every node carrying it: whether each listed component is a direct or a transitive dependency of the node was not determined. It travels with the node: in a product release BOM it sits on that release's node. Kept on export; rebom removes it from every uploaded document, when the upload is stored and whenever it serves a row it did not merge, so it is only ever rebom's own record. ABSENT means the merge linked nothing under that node | unreleased; reaches CE at the next sync |
| `reliza:export:containmentDependsOn` | Written by ReARM on a top-level component of a release SBOM made with structure `FLAT` (or none): the JSON export, the aggregate SBOM published on TEA and the SBOM of an FDA package, when ReARM moved the components an uploaded SBOM nested inside that component to the top level and added their bom-refs to the component's `dependsOn`, where the graph did not already name them. The value is a JSON array of strings (RFC 8259, compact), one per bom-ref added, in the order added; never empty, no duplicates. Parse it as JSON; it is ReARM's record only if it is an array of strings, and each string is compared exactly with the `dependsOn` values of the dependency entry whose `ref` is the component's bom-ref. A `dependsOn` value not in the array came from the uploaded SBOMs or from the merge. Never in a `HIERARCHICAL` document. Kept on export (a record of the document). Every copy in an uploaded SBOM is removed before ReARM makes these documents, and by the processed download of an uploaded SBOM; the raw download of an uploaded SBOM serves it as uploaded, and a document ReARM made before it wrote this property can hold an uploaded copy | unreleased; reaches CE at the next sync |
| `reliza:export:releaseNode` | Written by rebom on the `metadata.component` of every merged release BOM it builds, value `true`; travels into a product export on each component release's root. Internal: the server reads it to mark the organization's own entries (`reliza:support:selfComponent`) and the include internal metadata option removes it; rebom removes it from every uploaded document, when the upload is stored and whenever it serves a row it did not merge, so the property is only ever rebom's own stamp (SCORE-60 ADR-9) | unreleased; reaches CE at the next sync |
| `reliza:export:signed` | Written by ReARM on every merged CycloneDX JSON release export, last on the way out and inside the signed payload: `true` when the document carries a root JSF `signature` made with the exporting organization's current SBOM signing key, `false` when it does not (see `reliza:export:unsignedReason`). An ABSENT property means the export predates signing. A copy anywhere else in the document, an uploaded component's included, is removed before the stamp | unreleased; reaches CE at the next sync |
| `reliza:export:signatureKeyId` | Written beside `reliza:export:signed` = `true`: the `keyId` of the organization key that signed this document, equal to the root signature's `keyId` and to the `kid` of the key in the organization's public JWKS | unreleased; reaches CE at the next sync |
| `reliza:export:unsignedReason` | Written beside `reliza:export:signed` = `false`: why the document is unsigned. `NO_KEY` = the organization has no current signing key (none made, or the current one revoked); `SIGNING_ERROR` = it has one and signing failed (the server logs the cause) | unreleased; reaches CE at the next sync |

## reliza:sbom Namespace Taxonomy

Component-level records of what ReARM does not hold. Like `reliza:export`, they describe the
document a reader holds, so the "include internal metadata" option does not remove them.

| Property | Description | Since |
|----------|-------------|-------|
| `reliza:sbom:missing` | On a component of a product release BOM that stands for a component release ReARM holds no SBOM for. Its bom-ref is `urn:rearm:release:<release uuid>`, the product root depends on it, and a `compositions` entry with `aggregate: unknown` names it: its own dependencies are unknown, not empty. Value: `NO_SBOM_ARTIFACT` (the release has no SBOM artifact) or `COVERAGE_EXCLUDED` (every SBOM artifact it has was left out by the export's coverage filter) | unreleased; reaches CE at the next sync |

## reliza:assessment Namespace Taxonomy

Per-finding records of a vulnerability disclosure report (VDR) or VEX that ReARM generates, on
`vulnerabilities[].properties`, in the order of this table. Each is written only under its
condition, and a vulnerability none applies to carries none of these names. The discovery method, risk
level and controls are also written in `analysis.detail`, after the details, as items on one line,
each preceded by ` | `. The living VEX ReARM publishes to customers through TEA, and a VDR
snapshot a release trigger stores, carry only the first two properties and none of those items.
An entry the CycloneDX VEX appends for a finding resolved in an earlier release (the one with
`rearm:vex:resolvedInVersion`, and outside a package also `rearm:vex:resolvedInRelease`) is not a finding of the release: it carries none of these
properties, whatever its state, and none of those items.

| Property | Description | Since |
|----------|-------------|-------|
| `reliza:assessment:knownExploited` | `true` when a KEV source of the organization (CISA KEV or VulnCheck KEV) lists or has listed the vulnerability or one of its aliases, also a source since turned off; absent otherwise | unreleased; reaches CE at the next sync |
| `reliza:assessment:suppressed` | `true` when the assessment's state is false positive, not affected or resolved; absent otherwise | unreleased; reaches CE at the next sync |
| `reliza:assessment:discoveryMethod` | How the manufacturer learned of the finding, the enum name: `SBOM_ANALYSIS`, `SECURITY_TESTING`, `SUPPLIER_NOTIFICATION`, `EXTERNAL_REPORT` or `INTERNAL_REVIEW`; absent when the assessment records none or the finding is in triage | unreleased; reaches CE at the next sync |
| `reliza:assessment:riskLevel` | The manufacturer's assessed risk of the finding, the enum name: `HIGH`, `MEDIUM`, `LOW` or `NEGLIGIBLE`; absent when the assessment records none, and for a finding that is not exploitable or resolved | unreleased; reaches CE at the next sync |
| `reliza:assessment:control` | One risk control, `<TYPE>: <description>`, where the type is `DESIGN`, `COMPENSATING`, `LABELING` or `PLANNED_UPDATE`; one property per control, in the order the assessment holds them; none for a finding that is not exploitable or resolved | unreleased; reaches CE at the next sync |
| `reliza:assessment:outsideReleaseSbom` | `true` on a finding of a package VDR or VEX whose component (its purl) is not a node of the release SBOM the document names in `metadata.component.externalReferences`, for example a component the SBOM generator marked as a development, test or build tool, which the SBOM's recipe leaves out. Such an entry's affects are its purl and the device, and no BOM-Link to a component. Absent otherwise, and on every document that is not part of a package: release exports, a VDR a release trigger stores, and the living VEX ReARM publishes through TEA, which names a release SBOM too | unreleased; reaches CE at the next sync |

## reliza:license Namespace Taxonomy

Component-level records of what a merge did to a node's licence. Like `reliza:sbom`, they
describe the document a reader holds, so the "include internal metadata" option does not remove
them.

| Property | Description | Since |
|----------|-------------|-------|
| `reliza:license:dropped` | On a component of a merged release or product BOM: one entry per distinct listed licence expression that the merge dropped in favour of the licence kept on that node (the licence the release declares, or the licence its own SBOM carries). The value is the expression text as the input listed it. May repeat on one node, one entry per expression. Nothing is recorded for `NOASSERTION`, `NONE` or an expression the node still holds. Licence ids are not recorded: they are merged beside kept ids or names and dropped beside a kept expression, where only the server log names them | unreleased; reaches CE at the next sync |

## Standard CycloneDX lifecycle keys written by ReARM

ReARM also writes three keys from the official `cdx:lifecycle:milestone` taxonomy
rather than inventing its own. It uses CycloneDX's definitions, and this section
records what it INFERS from each, so the inference is public rather than implied.

| Property | How ReARM uses it |
|----------|-------------------|
| `cdx:lifecycle:milestone:endOfGuaranteedSupport` | CycloneDX's definition applies: the manufacturer no longer provides assured services, and any support beyond this point is discretionary. **ReARM derives `reliza:support:status` = `SECURITY_ONLY` after this date -- meaning assured support has ended and only security fixes are expected.** This is a derived EXPECTATION, not a claim that security fixes are guaranteed: under CycloneDX's own definition nothing after this milestone is assured, and the value must not be read as a promise |
| `cdx:lifecycle:milestone:endOfSupport` | CycloneDX's definition applies: all support ceases. ReARM derives `reliza:support:status` = `END_OF_SUPPORT` on and after this date, and compares it against the device's own end-of-support for `reliza:support:deviceSupportRisk` |
| `cdx:lifecycle:milestone:endOfLife` | CycloneDX's definition applies: the manufacturer stops SELLING the product after its defined useful life. Because that is an end-of-sale event and routinely precedes end of support, ReARM derives NO support state from it and does not order it against the other two milestones. A component past this date may still be supported |
