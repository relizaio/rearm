# Safety Context

ReARM imports the safety integrity levels that a manufacturer, a supplier or an assessor declares for software components (IEC 62304 software safety classes, ISO 26262 ASILs, IEC 61508 and EN 50128 SILs, DO-178C DALs, or your own scheme) from a CycloneDX 2.0 document uploaded as a `SAFETY_CONTEXT` artifact. It matches each level to a component of the release's SBOM and shows on each release the levels that apply to it.

For the same import rules applied to vulnerability statements, see [Importing VEX](./importing-vex).

::: tip Available in both ReARM Community Edition and ReARM Pro
Safety Context works the same in both editions: the upload, the import rules, the review, the release and product views and the TEA rule. Two parts are ReARM Pro only: the [Safety impact report](#safety-impact-report), and perspectives, so on CE a Finding Analysis write grant through a perspective does not apply.
:::

## What it is and what it is not {#what-it-is}

Levels are **declared, not verified**. ReARM records who declared a level, on which document, and who accepted it. It does not check that a classification is right: an accepted level is a record of a declaration and of its acceptance, by a reviewer or automatically by the trust rules ([What happens to each level](#what-happens-to-each-level)), not evidence that the classification was performed correctly. The UI says so wherever accepted levels are shown: "Declared by the issuer; not verified by ReARM."

Safety Context is not a risk-management or classification tool, and it does not replace the safety classification rationale in your own records. ReARM is not a qualified or certified tool under any of these standards.

Levels show on the release page, tab **BOM Components**, sub-tab **Safety Context**.

## The document: CycloneDX 2.0 {#the-document}

The document is CycloneDX JSON with `specFormat` `"CycloneDX"` and a `specVersion` starting with `2.`. Levels sit in `blueprints[].assets[].classification.safetyIntegrityLevels[]` as `{scheme, level}` pairs. Each asset names its component by `componentRef`, which must be the `refId` of exactly one component in `definitions.components`, and that component must carry a `purl` identity. Other parts of the document (metadata, inventories, assumptions) are kept with the artifact but not imported. Blueprint assumptions that apply to an asset still count when ReARM decides whether a level is the same as one it already has ([Uploading the same document again](#re-uploading)).

A sample:

<!-- sample: backend/src/test/resources/cdx20/rearm-safety-context-2.0.json -->
```json
{
  "$schema": "https://cyclonedx.org/schema/2.0/cyclonedx-2.0.schema.json",
  "specFormat": "CycloneDX",
  "specVersion": "2.0",
  "serialNumber": "urn:uuid:5d1c7a3e-2b4f-4c6a-9e8d-1f2a3b4c5d6e",
  "version": 1,
  "metadata": {
    "timestamp": "2026-11-08T09:00:00Z",
    "manufacturer": {
      "refId": "acme-medical",
      "name": "Acme Medical"
    }
  },
  "definitions": {
    "components": [
      {
        "refId": "comp-pump-firmware",
        "type": "firmware",
        "name": "acme-pump-firmware",
        "version": "3.2.0",
        "identifiers": [
          {
            "refId": "pump-firmware-identity",
            "party": "acme-medical",
            "identities": [
              {
                "scheme": "purl",
                "value": "pkg:generic/acme/acme-pump-firmware@3.2.0"
              },
              {
                "scheme": {
                  "name": "acme-device-catalogue",
                  "description": "Acme internal device catalogue number."
                },
                "value": "DEV-0042"
              }
            ]
          }
        ],
        "hashes": [
          {
            "alg": "SHA-256",
            "content": "9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08"
          }
        ]
      },
      {
        "refId": "comp-globex-tls",
        "type": "library",
        "name": "globex-tls",
        "version": "1.4.2",
        "identifiers": [
          {
            "party": "acme-medical",
            "identities": [
              {
                "scheme": "purl",
                "value": "pkg:maven/com.globex/globex-tls@1.4.2"
              }
            ]
          }
        ]
      }
    ]
  },
  "inventories": [
    {
      "refId": "inv-pump",
      "subject": {
        "ref": "comp-pump-firmware"
      },
      "components": [
        {
          "ref": "comp-globex-tls"
        }
      ]
    }
  ],
  "blueprints": [
    {
      "refId": "bp-pump-deployment",
      "name": "Infusion pump, hospital deployment",
      "modelTypes": [
        "data-flow"
      ],
      "scope": {
        "name": "Therapy command path",
        "description": "Pump firmware and its TLS link to the hospital gateway."
      },
      "assets": [
        {
          "refId": "asset-therapy-path",
          "name": "Therapy command path",
          "componentRef": "comp-pump-firmware",
          "classification": {
            "safetyIntegrityLevels": [
              {
                "scheme": "IEC-62304",
                "level": "class-c"
              }
            ]
          }
        },
        {
          "refId": "asset-tls-link",
          "componentRef": "comp-globex-tls",
          "classification": {
            "safetyIntegrityLevels": [
              {
                "scheme": {
                  "name": "acme-hazard-tier",
                  "description": "Acme internal hazard tiering."
                },
                "level": "tier-2"
              }
            ]
          }
        }
      ],
      "assumptions": [
        {
          "refId": "assume-gateway-pinned",
          "description": "The hospital gateway certificate is pinned in the pump firmware.",
          "validity": "verified",
          "relatedAssets": [
            "asset-tls-link"
          ]
        }
      ]
    }
  ]
}
```

It declares the pump firmware `pkg:generic/acme/acme-pump-firmware@3.2.0` at IEC 62304 Class C (written `class-c`) and the TLS library `pkg:maven/com.globex/globex-tls@1.4.2` at level `tier-2` of a custom scheme `acme-hazard-tier`.

### Limits

| Limit | What happens when it is exceeded |
|---|---|
| document at most 5 MB; JSON nesting at most 64 levels deep | the document is stored; none of its levels is imported |
| at most 50 blueprints, 5000 assets, 8 levels per asset, 5000 levels to import in all, 64 KB of JSON per asset | the document is stored; none of its levels is imported |
| at most 100000 asset-assumption pairs per document: each blueprint assumption counts once for every asset with levels that it applies to | the document is stored; none of its levels is imported |
| level text at most 64 characters, ref ids at most 256 characters, purl at most 1024 characters | that level is ignored and counted as errored |

### One proposal per asset and scheme

- The same level written twice for one asset and scheme is one level.
- Two different levels for one scheme on one asset become one staged proposal that cannot be accepted ("The asset declares conflicting levels for this scheme; reject it and correct the document").
- The same asset and scheme declared twice for one scope target: the later entry is ignored.

## Formats {#formats}

What ReARM reads:

- A `SAFETY_CONTEXT` artifact holding one CycloneDX JSON document with `specFormat` `"CycloneDX"` and a `specVersion` starting with `2.`.
- Only the safety integrity level part of the CycloneDX 2.0 draft: `blueprints[].assets[].classification.safetyIntegrityLevels[]`, with the components they name in `definitions.components` and `inventories`. The document is not validated against the schema. The fields ReARM reads follow the CycloneDX 2.0 development draft at commit `af522c00`; the 2.0 specification is not final. Each imported level records the draft commit it was read against (`specCommit`). Levels imported while ReARM followed the earlier commit `ea8c3605` keep that commit; the change of commit does not re-import or re-stage them.

Not supported:

- **CycloneDX 1.x, in any form.** A CycloneDX 1.x document uploaded as `SAFETY_CONTEXT` is stored, but none of its levels is imported; the import summary says so ([Messages](#messages)). Levels written as properties or annotations of a CycloneDX 1.x SBOM are not read: the `SAFETY_CONTEXT` import is the only place ReARM reads safety integrity levels.
- **XML.** A CycloneDX XML document is stored, but none of its levels is imported: `SAFETY_CONTEXT document is not readable JSON or exceeds the import limits`.
- **Uploads on a product release.** A `SAFETY_CONTEXT` document on a product release is refused and nothing is stored. Upload it to the component releases the document describes.
- **The CycloneDX 2.0 risk parts** (risks, assessments, conclusions, likelihood, risk methodology) are not read. Fields outside the safety integrity level part are ignored.
- **VEX inside a CycloneDX 2.0 document** is not read. VEX is imported from separate VEX artifacts, in CycloneDX-VEX 1.4 to 1.7 and OpenVEX 0.2.0; see [Importing VEX](./importing-vex).
- **CSAF as VEX.** ReARM recognises a CSAF 2.0 or 2.1 document's format, but does not import CSAF as VEX.
- **Any CycloneDX 2.0 output.** ReARM writes no CycloneDX 2.0 document.
- **Blueprint assumptions** are kept with the artifact and not imported as levels. A change to an assumption that applies to an asset means that asset's levels are no longer counted unchanged: they are decided again by the usual rules ([Uploading the same document again](#re-uploading)).

### SBOMs used for matching {#sbom-formats}

Levels are matched against the components ReARM analysed from the release's BOM artifacts:

- **Analysed:** a BOM artifact stored with a BOM format. ReARM detects the format from JSON content only: CycloneDX JSON (`bomFormat` or `specFormat` `CycloneDX` with a `specVersion`) and SPDX JSON (`spdxVersion` 2.0 to 2.3, or 3.0). Upload SBOMs as CycloneDX JSON or SPDX JSON.
- **Stored but not analysed:** a BOM artifact stored without a BOM format, because its format could not be detected (for example CycloneDX XML, SPDX tag-value, or JSON without a recognisable spec version) and the upload named none. Such a document is counted as not analysable each time the release's SBOM is processed.
- Levels of packages listed only in such a document stay Pending with component match `UNMATCHED`, the release's Safety Context tab shows a banner that a BOM document could not be analysed, and the release's findings tag such packages `not in analysed SBOM` ([A partly analysed SBOM](#partly-analysed-sbom)).
- Those levels are checked again when the release's SBOM is processed again with an analysable document.

## Schemes and level order {#schemes-and-level-order}

| `scheme` value (exact, case-sensitive) | Levels, lowest first | Lowest level |
|---|---|---|
| `IEC-62304` | Class A, Class B, Class C | Class A |
| `ISO-26262` | QM, ASIL A, ASIL B, ASIL C, ASIL D | QM |
| `IEC-61508` | SIL 0, SIL 1, SIL 2, SIL 3, SIL 4 | SIL 0 |
| `EN-50128` | SIL 0, SIL 1, SIL 2, SIL 3, SIL 4 | SIL 0 |
| `DO-178C` | DAL E, DAL D, DAL C, DAL B, DAL A | DAL E |

- Level text is matched ignoring case, spaces, `_`, `-`, `.` and `:`, and the scheme's word (ASIL, SIL, DAL or LEVEL, or CLASS), so `class-c`, `Class C` and `C` are the same IEC 62304 level.
- For IEC 61508, `none`, `non-SIL` and `no SIL` read as SIL 0.
- An ISO 26262 decomposed level such as `ASIL B(D)` is kept but not ranked. Any other text under a predefined scheme is also kept but not ranked.
- A scheme written as an object, `{"name": ...}`, is a custom scheme. Its name must be 1 to 64 letters, digits, spaces, `.`, `_` or `-`, and its levels are never ranked. On the **Safety Context** tab its levels carry the tag `unranked scheme`, and the product card lists the scheme as `CUSTOM:<name>: unranked scheme (<levels>)`.
- A scheme string that is none of the five values above, or a custom name outside that pattern, is ignored with a message.
- Levels compare only within one scheme. Two unranked levels compare equal only when their text matches after the same folding; otherwise they are "not comparable".

EN 50716 replaced EN 50128 for railway software; the CycloneDX scheme value is still `EN-50128`.

## Uploading {#uploading}

From the release page, click **Add Artifact** and choose the type `SAFETY_CONTEXT`. The form shows three settings: **Scope** (default Component), **Import mode** (default Auto-accept) and **Issuer class** (default empty: the upload's own class). From CI, use `rearm addartifact` (see [CI ordering](#ci-ordering) and [Importing VEX and safety context from CI](../integrations/rearmcli#importing-vex-and-safety-context-from-ci)); the three settings are the artifact fields `importScope`, `importMode` and `userIssuerClassOverride`.

**The release must already have an indexed SBOM.** Otherwise the upload is refused and nothing is stored: `Cannot import SAFETY_CONTEXT: release has no SBOM components yet. Upload an SBOM/BOM artifact for this release first.`

**Not on a product release.** A product release takes no SAFETY_CONTEXT document. The upload is refused and nothing is stored: `Cannot import SAFETY_CONTEXT on a product release. Upload the document to the component releases it describes; the product release's Safety Context tab shows their levels.` See [The product (device) view](#product-view).

**Where the document is attached.** The document may be attached to the release, to one of its deliverables or to its source code entry. Where it is attached sets the upload's own issuer class: attached to the release itself, to its source code entry or to an outbound deliverable (one the release ships), it is Self; attached to any other deliverable, such as an inbound deliverable (something the release received), it is Vendor. Third party is never derived from where a document is attached: choose it with the issuer override below.

With the CLI, attach the document to the release (`--releasearts` or `--artifacts`). The server reports no import result for a source code entry upload, so the CLI (a release newer than 26.11.13, see [CI ordering](#ci-ordering)) refuses a SAFETY_CONTEXT document in `--scearts` before sending anything (exit 1) unless `--allow-import-failure` is on the command line; with the flag it is uploaded unchecked and its summary block reads `NOT REPORTED`.

**Import mode.**

| Mode | What happens |
|---|---|
| Auto-accept (default) | the trust rules below decide each level |
| Stage all for review | every level is staged |
| Reject all | nothing is imported and no proposal is stored; the levels are counted as auto-rejected |

**Scope.** Component (default), Release, Branch or Organization. A level applies at that scope target for the upload's release: the release, its branch, its component or the whole organization. Resource group is not supported (`Import scope <scope> is not supported for SAFETY_CONTEXT`).

**Issuer override.** The trust order is Third party, then Vendor, then Self. Choosing a less trusted class than the upload's own always applies. Choosing a more trusted class applies only when the uploader holds Finding Analysis write at the chosen scope; otherwise the upload's own class is used and the import says so (`Issuer override <class> ignored: raising trust needs Finding Analysis write at the <scope> scope; the upload's own class <class> was used`). An override is recorded on every level.

## Who can make levels take effect {#who-can-make-levels-take-effect}

Anyone who may add artifacts to the release can upload the document. Levels take effect automatically only when the uploading credential itself holds Finding Analysis write that covers the import's target. Otherwise every level of the upload is staged for review with the reason `NO_FINDING_ANALYSIS_WRITE`, and the import says so: `Finding Analysis write at the <scope> scope is needed for levels to take effect; all levels were staged for review`.

| Import scope | The import's target | A Finding Analysis write grant that covers it |
|---|---|---|
| Release | the upload's release | on that release; on its component, directly or through a perspective that contains it; or on the organization. A grant on a product covers only the product itself for writes |
| Component | the release's component | on that component, directly or through a perspective that contains it; or on the organization |
| Branch | the organization (the branch must be the release's own) | on the organization |
| Organization | the organization | on the organization |
| Resource group | none | none: a SAFETY_CONTEXT document is stored and none of its levels is imported; a VEX upload records no import result |

An organization Administrator permission covers every target, and so does a global administrator user. Accepting or rejecting a staged level uses the same mapping on the level's own scope target.

The credential is judged, not the person behind it:

- a signed-in user, by the user's own grants and the grants of the user's groups;
- a FREEFORM key, by its grants;
- a personal (USER) key, by what both the key and its owner hold at that moment;
- a federated key, by its trust rule;
- component keys and organization-wide read-write keys never hold Finding Analysis write. CI that should auto-accept uses a FREEFORM key granted Finding Analysis write at the scope it imports to, and no wider;
- after `rearm login`, the key the session is bound to is judged.

Holding Finding Analysis write does not skip the trust rules: a lower or not comparable level is staged for every credential (see [Lower levels and downgrades](#downgrades)).

Accepting or rejecting a staged level needs Finding Analysis write at that level's own scope target, with the same mapping as the table. Accept and reject are done in the UI by a signed-in user.

The same rule applies to VEX imports: see [Importing VEX: Who can make an import take effect](./importing-vex#who-can-make-an-import-take-effect).

### What happens to each level

For each level of an upload, the first step that applies decides:

1. The whole document is refused (too large, unreadable, not CycloneDX 2.x, unsupported scope, a limit exceeded, too many pending proposals, the import aborted): the document is stored, but none of its levels is imported, and the summary counts one errored statement with the message. The CLI reports `NOTHING IMPORTED: statements errored` and exits 3.
2. The level is invalid (no scheme or level, too long, unknown scheme, an asset without exactly one component, no usable purl): it is ignored and counted as errored.
3. The level is identical to the accepted level at the same scope target, or to a pending or rejected proposal from the same upload source (identical as defined in [Uploading the same document again](#re-uploading), assumptions included) ([Uploading the same document again](#re-uploading)): it is counted unchanged and nothing is written.
4. The level is staged before the trust rules run when its component is unmatched, ambiguous or the SBOM is still being processed, when the asset declares conflicting levels, or else when the credential lacks Finding Analysis write at the target (`NO_FINDING_ANALYSIS_WRITE`). Its comparison with the current level is still computed and shown.
5. The trust rules in the table below decide.
6. The import mode applies, least permissive wins: Reject all turns any outcome into auto-rejected (nothing stored); Stage all for review turns an automatic acceptance into a staged level ("Staged by the upload's import mode").
7. A level that would still be accepted automatically is staged instead when a reviewer rejected the same level for the same package version (purl) and scheme, and no reviewer has accepted that level since where that ends the rejection's hold (`PREVIOUSLY_REJECTED`, [Uploading the same document again](#re-uploading)).
8. An accepted level takes effect, and an earlier accepted level at the same scope target becomes superseded; a staged level becomes a pending proposal.

The trust rules, by issuer class (after the override rule) and by how the level compares with the current one ([Lower levels and downgrades](#downgrades)). "staged: ..." shows the reason the inbox gives under "Why it was staged"; "-" marks a combination that cannot occur.

| Issuer | Level | New | Raised | Unchanged | Not comparable | Lower |
|---|---|---|---|---|---|---|
| Self | ranked, any (the lowest included) | accepted automatically | accepted automatically | accepted automatically | staged: Not comparable with the current level | staged: Lower than the current level |
| Self | unranked (custom scheme, unrecognised text, ASIL decomposition) | accepted automatically | - | accepted automatically | staged: Not comparable with the current level | - |
| Vendor | ranked above the scheme's lowest | accepted automatically | accepted automatically | accepted automatically | staged: Not comparable with the current level | staged: Lower than the current level |
| Vendor | the scheme's lowest (Class A, QM, SIL 0, DAL E) | staged: Vendor, lowest level of the scheme | - | staged: Vendor, lowest level of the scheme | staged: Not comparable with the current level | staged: Lower than the current level |
| Vendor | custom scheme | staged: Vendor, custom scheme | - | staged: Vendor, custom scheme | staged: Not comparable with the current level | - |
| Vendor | ASIL decomposition | staged: Vendor, ASIL decomposition | - | staged: Vendor, ASIL decomposition | staged: Not comparable with the current level | - |
| Vendor | text not recognised for the scheme | staged: Vendor, level not recognised | - | staged: Vendor, level not recognised | staged: Not comparable with the current level | - |
| Third party | any | staged: Third-party issuer | staged: Third-party issuer | staged: Third-party issuer | staged: Not comparable with the current level | staged: Lower than the current level |

Every "accepted automatically" cell needs step 4 not to have staged the level, so it needs Finding Analysis write at the target and a matched component; the import mode can still stage or reject it. A level staged for `NO_FINDING_ANALYSIS_WRITE` is shown by that name. A level staged by step 7 is shown as `PREVIOUSLY_REJECTED`.

The upload's own issuer class is only ever Self or Vendor (see [Uploading](#uploading)), so the Third party row applies only when an upload chooses Third party with the issuer override; that is a lowering, so it always applies.

## Which level a release shows {#which-level-a-release-shows}

- A release shows the accepted levels set for the packages in its SBOM at the release, its branch, its component and the organization, one per package version, scheme and asset. When several of these scopes set one, the most specific wins: release over branch over component over organization. The row names the broader level it overrides ("overrides &lt;scope&gt;: &lt;level&gt;").
- A package version with no level of its own shows the level of the latest accepted other version of the same package at those same scope targets, marked "carried from &lt;version&gt;", until a level is declared for it. A level set on another release or another branch is never carried.
- Where several assets declare levels for one component and scheme, the highest ranked is marked.
- **Show superseded levels** lists the levels that an accepted later level replaced at the same scope target.
- A level whose source release the reader cannot read shows the level and why it applies, but not where it came from: the source reads "uploaded on a release not visible to you" and the acceptor "reviewer (not visible to you)". The uploader, override and decision details are withheld too.

A card, **Most stringent level per scheme**, gives the highest ranked level of each scheme among the levels the tab shows. On a product release it also gives the number of releases at that level; on any other release it gives the level alone (`<scheme>: <level>`). Levels of that scheme that cannot be ranked follow it (`; also cannot be ranked: <levels>`). A predefined scheme with no ranked level reads `<scheme>: cannot be ranked (<levels>)`, and a custom scheme `CUSTOM:<name>: unranked scheme (<levels>)`. With no level the card reads "No safety integrity levels apply to this release." on a release that is not a product, or "No safety integrity levels are shown, but the levels of this release are incomplete: some may be missing." when the levels of the release are incomplete.

### Live view {#live-view}

The **Safety Context** tab of every release shows, under the one-line box "Declared by the issuer; not verified by ReARM." (its **How levels apply** button lists the rules), the note `Live view, recomputed on every read, not a snapshot: levels accepted after this release was created (<time>) are included. A Final FDA premarket package keeps the view of its build in the file ending safety-view.json under internal/.` The time is the release's creation time in UTC, to the minute (`yyyy-MM-dd HH:mm UTC`), as every time on the tab. When the release has no creation time, the note leaves it out: `levels accepted after this release was created are included.`

The tab works out its levels each time it is read, from the levels accepted so far: a level accepted after the release was created shows on it, and a level superseded since then no longer does (unless **Show superseded levels** is on). It is not a record of the levels at the time of the release.

A Final FDA premarket package is: its `internal/` folder holds a file whose name ends in `safety-view.json`, the view as it stood when the version was built and finalized, worked out for the whole organization (see [Regulatory packages](./regulatory-packages)). A version finalized before ReARM wrote that file has none.

### Packages without a level {#undeclared-count}

Under the banners, the tab gives the number of packages with no accepted level of their own: `<n> of <m> components declare no safety level of their own; levels carried from a previous package version are not counted` (`component`, and `declares no safety level of its own`, when the number is 1; when `<n>` is 0 the part after the semicolon is left out). The count includes the release's own entry in its SBOM (the main component of the SBOM, not a package it contains). When that entry declares no level, the line says so before the semicolon: `(incl. this release)`. When two BOMs of the release name different main components it reads `(incl. <k> entries for this release)`, or `(incl. <u> of the <k> entries for this release)` when only some of them declare no level. On a product release the same forms name entries for component releases, for example `(incl. 1 entry for a component release)`. When the release's own entry declares a level, the line has no label; the entry is still counted, its level is listed as a row of the tab, and it shows in the card when it is the most stringent of its scheme. An SBOM whose main component is not clear, because several components are flagged as such and none is reached by the others' dependency edges, adds no label; the entry is still counted.

- `<m>` counts the distinct packages, by purl, in the analysed SBOM of the release. On a product release it counts the packages of the component releases the view evaluates and you can read; the product release's own SBOM, and that of a nested product release, is not counted. A package in several component releases counts once.
- `<n>` counts those with no accepted level of their own on any scheme. A package whose levels on the release are all carried from another version counts as declaring none; a package with a level of its own on one scheme counts as declaring one, even if its other levels are carried. On a product release, a package without a level of its own in any one of the component releases that contain it counts as declaring none.
- Only accepted levels count. A level still pending review, or rejected, does not: a package whose supplier's level waits for review counts as declaring none ([What it is and what it is not](#what-it-is), [Reviewing staged levels](#inbox)).
- When a BOM document of a release in the view could not be analysed, the line reads `<n> of <m> components declare no safety level of their own (incl. this release); levels carried from a previous package version are not counted; packages listed only in a BOM document that could not be analysed are not counted` (the label only when it applies, in the forms given above) ([A partly analysed SBOM](#partly-analysed-sbom)).
- There is no line when the counted releases list no package, when the view has more levels than can be listed, or while the SBOM of a counted release is still being processed. On a release that is not a product release no banner says so in those last two cases; the line shows once processing has finished, or once the release has fewer levels than the listing limit. Component releases you cannot read, and releases beyond the number evaluated per view, are not counted; the banners say so ([The product (device) view](#product-view)).

### On the SBOM components list {#sbom-list}

The **Safety** column of the release's **SBOM Components** list (tab **BOM Components**, List view) shows, per package:

- `<scheme>: <level> (<issuer>)` for each accepted level of its own that the Safety Context tab shows, where `<issuer>` is Self, Vendor or Third party; carried levels are not listed;
- `undeclared` when a release the tab counts holds the package and has no accepted level of its own for it (the rule of [Packages without a level](#undeclared-count)), followed by the levels other counting releases declare for the package, with a help text saying so: "No level of its own in at least one release the Safety Context tab counts; the levels listed are declared in the other releases that hold it.";
- `-` when the tab does not count the package. Its help reads: "Not counted on the Safety Context tab: the package is only in releases you cannot read, in releases beyond those evaluated or in product releases, or a release that holds it has more levels than can be listed.";
- `level pending review` under any of them when a level for the package waits for review.

The filter `Safety level declared` lists the packages that every counting release declares, and `No safety level declared` those shown as `undeclared`; a package shown as `-` is listed only under `Safety: all`.

The line `Safety levels may be incomplete: <reasons>.` shows above the list when some levels may be missing. Its reasons are: `some component releases are not visible to you`, `not every component release was evaluated`, `an SBOM is still being processed`, `a BOM document could not be analysed` and `some releases have more levels than can be listed`.

Readers without Finding Analysis read on the release see no Safety column, no safety filter and no such line.

The list leaves out the SBOM main components (the release's own entry and, on a product release, the entries for its component releases) and any package flagged as a main component in another release; the count of [Packages without a level](#undeclared-count) includes all of them. Levels are declared by their issuer and not verified by ReARM.

### The product (device) view {#product-view}

The **Safety Context** tab of a product release lists the levels that apply to the product release and to each component release it contains. Each component release is resolved the way its own Safety Context tab resolves it, and a **Release** column names the release each row applies to. The card (see [Which level a release shows](#which-level-a-release-shows)) gives the number of releases at each scheme's level.

The warnings give counts of releases, not their names:

- A component release the reader cannot read is counted, not shown: "&lt;n&gt; component release(s) are not visible to you; &lt;m&gt; level(s) on them are not shown. The most stringent level of this product may be higher than shown."
- At most 200 releases are evaluated per view; when more exist: "Only &lt;n&gt; of &lt;m&gt; releases were evaluated. The most stringent level of this product may be higher than shown."
- "The SBOM of &lt;n&gt; release(s) is still being processed; levels for packages not yet indexed are missing."
- "The SBOM of &lt;n&gt; release(s) includes a BOM document that could not be analysed; levels for packages listed only in such a document are not shown. The most stringent level of this product may be higher than shown."
- "Some releases have more levels than can be listed; the rows and the summary may be incomplete."
- The levels themselves are uploaded to the component releases. A product release takes no SAFETY_CONTEXT document ([Uploading](#uploading)).

### A partly analysed SBOM {#partly-analysed-sbom}

When a BOM document of the release could not be analysed, the release's analysed SBOM may miss packages that the document lists. ReARM says so instead of treating them as absent:

- the Safety Context tab shows the banner "The SBOM of this release includes a BOM document that could not be analysed; levels for packages listed only in it are not shown. The most stringent level of this release may be higher than shown.";
- a level whose package is not in the analysed SBOM is staged with the reason "Component not found in the analysed SBOM; a BOM document on this release could not be analysed", and is checked again when the SBOM is next processed ([Unmatched levels](#unmatched-levels));
- in the release's findings, with **Group by Component** on, a package that the analysed SBOM does not list carries the tag "not in analysed SBOM".

## Safety impact report {#safety-impact-report}

::: warning ReARM Pro only
:::

The **Safety impact report** is a page per release that says what the release declares about safety levels, what changed since an earlier release, which findings are on parts with a declared level and what has been decided about them. Open it with the **Safety impact report** link under the heading of the release's **Safety Context** tab; the link shows when you can read the tab. The page is a record of review: it lists and groups levels, and it draws no conclusion. The decision of record stays in your risk management file. Times on the page read `yyyy-MM-dd HH:mm UTC`; the downloaded JSON keeps the full UTC instants.

**Device picture.** The first section shows:

- under **Your class**, the current manufacturer safety class of the release's component per scheme, with the time it was declared, when you can read the component; otherwise "Your manufacturer safety class is not shown: you need read access to the component.";
- under **Parts declare (most stringent)**, the same most stringent level per scheme, and then the same warnings, as the Safety Context tab ([The product (device) view](#product-view));
- the number of levels uploaded on the release that are still pending review; they are not counted in section 1, which gives only their number; section 4 lists them under Safety levels waiting for review;
- one row per level the tab shows, with its package (and the asset or blueprint the level was declared for, when set), scheme, level and who declared it. Levels are shown as declared, never as checked by ReARM: "Supplier-declared level (unverified)" for a Vendor or Third party issuer, "Self-declared level (imported, unverified)" for a Self issuer.

**Changes since the baseline.** The second section compares the release with a baseline. The baseline is the latest earlier release of the same component that has a finalized FDA premarket package, on any branch. Without one, it is the previous release on the same branch; cancelled releases are skipped. A cancelled release is compared only with an earlier release that has a finalized FDA premarket package; without one it has no baseline. A release with no such package and no earlier release on its branch has no baseline either. In both cases the section says so. When you cannot read the baseline release, the section says only that it is not visible to you.

- Changes are listed by kind: level removed, lowered, changed (not comparable by rank), raised or added, declared by a different issuer, another package version with the same level, or "Same level on both sides, but the baseline release's level was recorded after the baseline: the level at the baseline is not known". Each row shows the levels on each side it has (an added level has no baseline side, a removed level no current side), and names the asset or blueprint when the level was declared for one. A side lists each level as "level, who declared it", with the package version on its own line under it. Levels with no change are counted, not listed. "No changes" and the count of unchanged levels appear only when a baseline was compared.
- The report is computed when you open it. Both releases are resolved with the levels recorded today and their inventories as they are today, not as they stood at the baseline. The baseline time is when the package version was finalized, or else when the baseline release was created.
- A level the baseline release shows that was recorded after the baseline time is never counted as unchanged. When the level is the same on both sides, the row is listed under the last kind above; only such a row is.
- A row whose level changed keeps its change (for example lowered) even when the baseline release's level was recorded after the baseline; it then carries the note "Baseline level recorded after the baseline". An added row has no baseline side and never carries it.
- A component whose release is hidden from you, not evaluated, or not fully read on either side is not compared. The section gives the number of such components and the reasons.

**Findings on parts with a declared level.** The third section lists the findings of the release whose package is exactly a package the first section shows (same version; a level carried from another version counts). Each row gives the finding, its package, severity, analysis state and justification, the source analysis state when the finding is split by it, and the levels of that package. Rows are grouped as "Needs a safety impact review" (exploitable, or not affected because of a protection), "Investigate first" (in triage or not analysed) and "Context" (everything else). The groups are a sort to help you start a review; they draw no conclusion. A finding whose analysis is recorded on a component release you cannot read is not listed; the section gives only their number. When the findings of the release cannot be read, the section says so and lists none.

**Open decisions.** The fourth section has one row per finding of the third section. "Open decisions" lists the decisions still open: those that need a safety impact review and have no residual risk conclusion first, then those whose conclusion was recorded before the finding last became exploitable and must be confirmed again; without any it reads "No open decisions." Recorded conclusions are listed after them under "Conclusions recorded". Each row gives the residual risk conclusion and its update plan, who concluded and when, the awareness date, and the level (release, branch, component or organization) the analysis was recorded at. Who concluded is the name ReARM stored with the conclusion when it was recorded; ReARM does not look it up, so a conclusion recorded before names were stored shows "a user (name not recorded)", and an API key or automation is named as such. Free text of the analysis (details, rationale, controls, references) is not in the report. The section then lists the levels uploaded on the release that are waiting for review.

Each table lists at most 2000 rows, each side of a change and each finding at most 20 levels or entries, those that differ from the other side first for a change; the page says when a list is cut. **Download JSON** saves the same report as `safety-impact-report-<release uuid>.json` (format `rearm-safety-impact-report`, version 2; see [The JSON download](#safety-impact-report-json)). It holds what the page shows you and nothing more; it names the people who recorded residual risk conclusions, and each download is recorded in the organization's download log.

### The JSON download {#safety-impact-report-json}

The file is one JSON object. Its first two keys are `format` (always `rearm-safety-impact-report`) and `formatVersion` (a number, now 2). The other keys are:

| Key | What it holds |
|---|---|
| `release` | The release the report is about: its uuid, version, component name, whether it is a product release, and when it was created. |
| `generatedAt` | When the report was computed. |
| `recordNote` | The note that says what kind of record the report is, as the page shows it. |
| `devicePicture` | Section 1: your class, the levels the parts declare, and how complete that picture is. |
| `changes` | Section 2: the baseline and the changes since it. |
| `findings` | Section 3: the findings on parts with a declared level. |
| `decisions` | Section 4: the decisions on those findings, and the levels waiting for review. |

**Absent values.** Every key is always written. A value that does not apply is `null`; its key is never left out. A count is `null`, not 0, when nothing was counted, for example when there is no baseline, when you cannot read it, or when the findings could not be read.

**Times.** These seven values are times, each a UTC instant as text, ending in `Z`, with up to nine fraction digits:

- `generatedAt`
- `release.createdAt`
- `devicePicture.manufacturerClasses[].declaredAt`
- `changes.baselineRelease.createdAt`
- `changes.baselineInstant`
- `decisions.rows[].concludedAt`
- `decisions.rows[].awarenessAt`

**Listed values and cut lists.** A key that takes one of a fixed list of values, such as `analysisState` or `declarer`, has that list in the schema. The `...Text` keys beside such keys carry the words the page shows. Where a list can be cut, `...Total` gives the full number and `...Truncated` says whether it was cut; the limits are in the paragraph above this section.

**Schema.** The JSON Schema (draft 2020-12) of version 2 is at [https://docs.rearmhq.com/schemas/rearm-safety-impact-report-2.schema.json](https://docs.rearmhq.com/schemas/rearm-safety-impact-report-2.schema.json). The schema is closed: a key or a listed value it does not name is not version 2. It describes keys and the form of values; it does not hold the words of the text keys or what the report of a given release contains.

**Format versions.** A format version names one fixed set of keys, value forms and listed values. Once a ReARM release has written a format version, that version never changes: a change to a key, to the form of a value or to a listed value gets a new `formatVersion` and a new schema file, and the schema of every earlier version stays published at its address, unchanged. Check `format` and `formatVersion` before you read a file, and refuse a version you do not know.

A Final FDA premarket package keeps a copy: its `internal/` folder holds a file whose name ends in `safety-impact-report.json`, the report as it stood when the version was built and finalized, worked out for the whole organization rather than for one reader, without the manufacturer safety class (see [Regulatory packages](./regulatory-packages)). A version finalized before ReARM wrote that file has none.

## Lower levels and downgrades {#downgrades}

Every level is compared, at upload and again when a reviewer accepts it, with the strictest of:

- what the release already shows for that package version at the upload's scope or broader;
- what the release shows carried from another version;
- the latest accepted level of the same package (any version, any scope) in the component, or in the whole organization for an Organization-scope upload;
- the latest accepted level of the package on the release's own chain (release, branch, component, organization) at the upload's scope or broader.

The outcome is New, Raised, Unchanged, Not comparable or Lower, and it is shown with the proposal under "Compared with the current level".

- A Lower or Not comparable level is always staged, for every issuer and every credential, Finding Analysis write included. A reviewer can accept it only with a comment ("Accepting a level lower than, or not comparable with, the current one needs a comment"), and the comparison is redone when the reviewer accepts.
- So a narrower scope cannot quietly lower what a release shows (a Release-scope Class B over a Component-scope Class C is staged), and a new package version cannot quietly start lower (Class B declared for the next version of a package that was Class C is staged).
- The one way a lower level becomes the baseline: a reviewer accepts it with a comment. From then on it is the latest level of that package, and the same level declared for later versions is Unchanged and is accepted automatically where the trust rules allow.
- A level set for another component, or on a release or branch of another component, is never compared, except by an Organization-scope upload.

Where an existing level of the same package sits, and whether a new level is compared with it:

| Existing level | Same package version | Previous version |
|---|---|---|
| at the upload's scope or broader on this release | compared, as what the release shows | compared, as the latest level of the package (and shown carried on the release) |
| narrower than the upload's scope on this release | compared, as the latest level of the package | compared, as the latest level of the package (and shown carried on the release) |
| elsewhere in the same component (another branch or another release) | compared, as the latest level of the package | compared, as the latest level of the package |
| in another component, or on a branch or release of another component | not compared (New), unless the upload is Organization scope | not compared, unless the upload is Organization scope |
| anywhere in the organization, for an Organization-scope upload | compared, as the latest level of the package in the organization | compared, as the latest level of the package in the organization |

"Compared" means, for example, that an existing Class C makes a new Class B Lower (staged), an existing Class B makes it Unchanged, and an existing Class A makes it Raised. When several existing levels apply, the latest accepted one counts.

## Reviewing staged levels {#inbox}

The inbox is in the left navigation: **Finding Analysis**, tab **Safety Context**. It lists the organization's proposals by status (Pending, Accepted, Rejected, Superseded) and needs Finding Analysis read on the organization. With a component or release grant instead, use the release page's **Safety Context** tab, which lists every proposal of that release under "Proposals for this release" and needs Finding Analysis read on the release.

The accept dialog shows:

- the component;
- the level, as normalized and as declared;
- the current level it is compared with, its scope, how it was found ("Compared as"), the release it was uploaded on ("Source release") and who accepted it and when ("Accepted"); a reader who cannot read that release sees "not visible to you" instead of the source and the acceptor;
- "Compared with the current level". If the comparison changed since the upload, the dialog says so;
- "Why it was staged": the first rule that staged the level. When a level is staged for more than one reason, for example unmatched and lower, the reason shown is the first, and the comparison is shown separately;
- the issuer, and whether an override raised it;
- the component match;
- the document serial number and version.

A comment is required to accept a Lower or Not comparable level. For an unmatched or ambiguous level the reviewer must pick the release component it applies to ([Unmatched levels](#unmatched-levels)).

Reject needs a reason. Accept and reject comments are at most 2000 characters. A decided proposal cannot be decided again. If the current level changes while the dialog is open, the accept is refused: `The current level changed since you opened this proposal; review it again`.

The release page shows the number of pending proposals uploaded to the release beside the **BOM Components** tab label, the tab that holds the **Safety Context** sub-tab ("&lt;n&gt; pending"), with a second tag for those lower than the current level ("&lt;n&gt; downgrades"). Hover it for the full counts. It needs Finding Analysis read on the release.

In the proposal lists, hover or tap the Change value (NEW, UNCHANGED, UPGRADE, DOWNGRADE, UNCOMPARABLE) for what it means (UPGRADE is Raised), the PENDING status for "waiting for a reviewer; it does not count until accepted", and the icon beside **Why** for what staged means. A tapped or clicked help text stays open until you tap or click it again, tap or click elsewhere, or press Escape.

A pending or accepted proposal shows "Level &lt;level&gt; was rejected on version &lt;version&gt;." under its level and in the accept dialog when a reviewer rejected the same level and scheme for an earlier version of the same package and that rejection still holds there ([Uploading the same document again](#re-uploading)); with more such versions it ends "and 1 other version." or "and &lt;n&gt; other versions.". Earlier means earlier in the version order of the package type (for example Maven 3.2.0 before 3.10.0); versions that cannot be ordered, later versions, and the same version with other qualifiers are not shown. A version with an epoch shows it before a colon (for example 1:7.50.3-1.fc25), and the epoch is compared first. Only rejections at a scope target where you have Finding Analysis read, uploaded on a release you can read, are counted. It is a note only: each package version is still staged or accepted by its own rules.

### Rejecting several levels, and undoing an upload {#bulk-reject}

- **Reject selected.** Tick pending proposals in the release's **Proposals for this release** list, or in the inbox with the Pending filter, and click **Reject selected (&lt;n&gt;)**. One reason is required and is recorded on every level. At most 500 proposals at a time (`Select at most 500 proposals at a time`). The rejection is recorded as a reviewer's rejection: the same level uploaded again unchanged, to the same release, through the same kind of attachment, with the same issuer class, by the same uploader and at the same scope target, is counted unchanged and not staged again. Any other upload of that level for the same package version and scheme, including one to another release, with changes, from another uploader, for another asset or at another scope target, is not accepted automatically while the rejection holds ([Uploading the same document again](#re-uploading)).
- **Undo this upload.** The action **Undo this upload: reject all its pending levels** on a pending proposal rejects every pending level of that uploaded document, also levels not listed on the page. Pending levels from an earlier upload that this one replaced come back to review. The status reads "REJECTED (upload undone)". A level rejected this way does not block the same level when it is uploaded again, so uploading the document again, or a corrected one, imports its levels again. A level a reviewer rejected before still is not accepted automatically while that rejection holds ([Uploading the same document again](#re-uploading)). Levels that the upload accepted automatically stay in force until a later accepted level replaces them ([Known limits](#known-limits), No withdrawal). A document with more than 10000 pending levels is refused (`This document has more than 10000 pending levels; select them in parts`): reject its levels with Reject selected instead.
- Each level is rejected only where you hold Finding Analysis write at its scope target. The result lists how many were rejected, how many someone else had already decided, how many you may not reject (left pending), how many were not found (a selected proposal that does not exist or that you cannot see; `Not found: <n>.`), and how many came back to review.
- Accept is still one level at a time.

## Unmatched levels {#unmatched-levels}

- **SAFETY_CONTEXT.** A level whose component purl is not in the release's indexed SBOM is still stored as a pending proposal, with component match `UNMATCHED` ("Component not in the release SBOM"). It is `AMBIGUOUS` when the purl matches several SBOM components, and `SBOM_PENDING` ("SBOM still being processed") when the release's inventory is being rebuilt at upload time. `UNMATCHED` and `AMBIGUOUS` levels are counted in `staged` and in `unmatched` in the import summary; `SBOM_PENDING` levels are counted in `staged` and in `awaiting-sbom`, with the message `<n> levels are waiting for the release's SBOM to finish processing; they are re-checked automatically when it completes`. A reviewer accepts an unmatched or ambiguous level by choosing the release component it applies to, or rejects it.
- **Re-check.** When the release's SBOM finishes processing, ReARM matches each `SBOM_PENDING` level again and decides it as the import would have, with the same trust rules. It is accepted automatically only when the uploading credential held Finding Analysis write at the target both at upload and now, and the level is not one a reviewer rejected before (step 7 of [What happens to each level](#what-happens-to-each-level)). It can also stay staged for another reason, or become `UNMATCHED`. A level staged because a BOM document could not be analysed ([A partly analysed SBOM](#partly-analysed-sbom)) is re-checked the same way. A plain `UNMATCHED` level is not matched again: a reviewer accepts it by choosing its component, or rejects it.
- **The SBOM changes.** When a later SBOM no longer lists a matched pending level's package, the level becomes unmatched; if the package comes back, it is matched again.
- **VEX.** A statement whose product matches no release in scope creates no proposal and counts only as unmatched.
- **The CLI counts unmatched levels as not imported.** A SAFETY_CONTEXT upload whose levels are all unmatched ends with `NOTHING IMPORTED: no statement matched a component in the release's SBOM` and exit 3, although its levels wait in the inbox. `SBOM_PENDING` levels count as imported.

## Uploading the same document again {#re-uploading}

- Two levels are the same only when the document gives them the same scheme and level text, the same whole asset entry (with all its levels) and the same blueprint assumptions that apply to the asset, each as written: a reordered key counts as a change, white space between values does not. An assumption applies to an asset when its `relatedAssets` lists the asset's `refId`, or when it lists no asset; then it applies to every asset of its blueprint. So a document whose only change is to such an assumption is not counted unchanged: its levels are decided again by the usual rules ([What happens to each level](#what-happens-to-each-level)). Its comparison is with the current level, as for any level ([Lower levels and downgrades](#downgrades)): Unchanged when the current level has the same level text, New when there is none. A pending proposal from the same upload source is replaced. If a reviewer rejected the same level, it is not accepted automatically (see below). A change to an assumption that applies to no asset with levels changes nothing.
- A level identical to the accepted level at the same scope target is counted unchanged.
- A level identical to a pending or rejected proposal uploaded to the same release, through the same kind of attachment, with the same issuer class and by the same uploader, is also counted unchanged: it is not staged again, and a rejected level stays rejected. A changed level, one that is not the same as defined in the first bullet (including one whose only change is to an assumption that applies to its asset or to the order of keys in its asset entry), is decided again by the trust rules, which may accept it automatically unless a reviewer rejected that level ([What happens to each level](#what-happens-to-each-level)); a level accepted that way stays in force until a later accepted level replaces it ([Known limits](#known-limits), No withdrawal). A pending proposal is decided in the inbox. A level rejected by [Undo this upload](#bulk-reject) is the exception: it is imported again.
- A level a reviewer rejected is always reviewed again. A later upload of the same level for the same package version (purl) and scheme, with any assumptions, any key order, any asset or blueprint reference, from any uploader and at any scope target in the organization, is staged with the reason `PREVIOUSLY_REJECTED` where the trust rules would accept it automatically. Level texts that ReARM reads as one level (for example `class-c` and `Class C`) count as the same, and so do custom scheme names that differ only in case, spaces, dots, dashes or underscores. A level text that ReARM cannot rank (any level of a custom scheme, or a text that is not one of the scheme's levels) is always reviewed again after any rejection for that package version and scheme.
- The hold on a rejection ends when a reviewer accepts that level, after the rejection, at the scope target where it was rejected or at Organization scope. A level rejected at Release scope is also released by an acceptance at that release's branch or component. Nothing else ends it: an acceptance at a narrower scope target, on another branch or component, at Component scope for a level rejected at Branch scope (rejecting there needed Finding Analysis write on the organization), or made before the rejection. So rejecting a duplicate proposal of a level you have just accepted holds that level again. Levels already in force stay in force, and an upload identical to the accepted level at its scope target, or to a pending or rejected proposal uploaded to the same release, through the same kind of attachment, with the same issuer class and by the same uploader at the same scope target, is still counted unchanged. Stage all for review and Reject all work as before. Only a reviewer's rejection counts: a level rejected by [Undo this upload](#bulk-reject), or by the upload's import mode, does not.
- A changed level from the same upload source replaces that source's pending proposal, which becomes Superseded. A pending proposal from another document or uploader for the same component and scheme is flagged as a conflicting declaration on both ("Another declaration for this component and scheme disagrees with this one.").

## CI ordering {#ci-ordering}

::: warning Needs a ReARM CLI release newer than 26.11.13
`--wait-for-sbom`, the import summary, exit code 3, `--allow-import-failure` and the refusals described in this section are in the ReARM CLI's main branch, not in release 26.11.13. ReARM CLI 26.11.13 also drops the `importScope` and `importMode` fields without a message; with it, use the older names `vexScope` and `vexImportMode`, which the server reads for SAFETY_CONTEXT too.
:::

Upload the SBOM first, in its own `rearm addartifact` call:

```bash
rearm addartifact --component "$COMPONENT_UUID" --version "$RELEASE_VERSION" \
    --artifacts '[{"filePath": "sbom.cdx.json", "type": "BOM", "bomFormat": "CYCLONEDX", "displayIdentifier": "sbom"}]'
```

Then the SAFETY_CONTEXT document, in a second `rearm addartifact` call with `--wait-for-sbom`:

```bash
rearm addartifact --component "$COMPONENT_UUID" --version "$RELEASE_VERSION" \
    --wait-for-sbom 10m \
    --artifacts '[{"filePath": "safety-context.cdx.json", "type": "SAFETY_CONTEXT", "displayIdentifier": "iec62304-classes", "importScope": "COMPONENT"}]'
```

`--wait-for-sbom` retries the identical upload while the server answers that the release's SBOM is not indexed, waiting 5, 10, 20, then 30 seconds between tries. Nothing is stored while the server refuses. When the time runs out the step fails with exit 1 and `Error: the release's SBOM was not indexed within <duration>; nothing was uploaded. Server: <message>`.

**Exit codes.** See the [exit codes](../integrations/rearmcli#exit-codes) of the CLI page. Exit 0 does not mean that levels took effect: staged levels count as imported, so read `staged=` and `staged-by-reason:` in the summary. A credential without Finding Analysis write gets, for example:

```
import SAFETY_CONTEXT --artifacts[0] "iec62304-classes" artifact 0f1e2d3c-4b5a-6978-8a9b-0c1d2e3f4a5b: IMPORTED
  total=2 auto-accepted=0 staged=1 unchanged=1 unmatched=0 errored=0 auto-rejected=0 attestations-deferred=0 awaiting-sbom=-
  staged-by-reason: NO_FINDING_ANALYSIS_WRITE=1
  note: the uploading key does not hold Finding Analysis write at the import scope; these statements wait for review
  message: "Finding Analysis write at the COMPONENT scope is needed for levels to take effect; all levels were staged for review"
import check passed: 1 of 1 VEX/SAFETY_CONTEXT artifacts imported
```

**When a step fails.** After exit 1, read the CLI's last lines before you re-run the step:

- The CLI refused the input before any request, with a line `Error: <ref>: ...` naming the artifact (for example an unknown field, or a document on `--scearts` or nested under another artifact): nothing was sent. Fix the input and re-run the step.
- The CLI could not ask the server which import result fields it reports (`Error: could not read which import result fields this server reports: <error>; nothing was uploaded`), or `--wait-for-sbom` ran out (`Error: the release's SBOM was not indexed within <duration>; nothing was uploaded. Server: <message>`): nothing was stored. Re-run the step, with a longer `--wait-for-sbom` if the SBOM is still being indexed.
- The server refused because the SBOM is not indexed, on a step without `--wait-for-sbom` (`hint: upload the SBOM first; pass --wait-for-sbom 10m to retry until it is indexed`): nothing was stored. Upload the SBOM first, or add `--wait-for-sbom`.
- `no import result is reported: the server refused the call; parts it processed before the refusal may be stored`, or `the upload may or may not have been stored; no import result is known`: parts of the upload may be stored. Check the release's artifacts before you re-run the step: a re-run uploads the document again.

After exit 3 the document is stored: read the summary block first. If it says `NOTHING IMPORTED: statements errored`, the messages in the summary say why no level was imported ([Messages](#messages)); fix the document or the cause and upload again. If it says `NOTHING IMPORTED: no statement matched a component in the release's SBOM`, the levels are pending as unmatched ([Unmatched levels](#unmatched-levels)), and re-running the same step with the same key reports them unchanged and exits 0 without matching them ([Uploading the same document again](#re-uploading)). Fix the purls in the document or the SBOM and upload the corrected document, or accept the pending levels by choosing their components.

**The import check.** By default `addartifact` exits 3 when a VEX or SAFETY_CONTEXT artifact of the call imported nothing or has no known result; the artifacts are stored.

- With `--allow-import-failure`, `addartifact` exits 0 although an artifact imported nothing or its result is unknown, the summary is still printed, and the final line reads `import check: <f> of <k> VEX/SAFETY_CONTEXT artifacts imported nothing or have no known result; accepted by --allow-import-failure`. It does so for every artifact of that call, so a safety pipeline should not carry the flag routinely: a green step then no longer means the document was imported. It does not apply when the server refuses the CLI's question about which import result fields it reports: then nothing is uploaded and the exit is 1, with or without the flag.
- With the flag, `addartifact` also uploads a VEX or SAFETY_CONTEXT artifact on a source code entry (`--scearts`) or nested under another artifact, unchecked, reported `NOT REPORTED` or `NOT IMPORTED`. Without it, those are refused before anything is sent (exit 1).
- An artifact field the CLI does not know is refused (exit 1) with or without the flag.
- `addrelease`, `addreleases`, `addodeliverable` and `getversion --scearts` store a VEX or SAFETY_CONTEXT artifact but never import it, so they refuse one at any depth, nested ones included, before any request (exit 1). Nothing is sent, so that call does not create or change the release. The error line reads `Error: <ref>: <command> stores a <TYPE> artifact but never imports it, so nothing would take effect; upload it with addartifact once the release's SBOM is indexed, or pass --allow-import-failure to store it without an import`. With `--allow-import-failure` on that command's own line, each such artifact prints `notice: <ref>: <command> stores this <TYPE> artifact but does not import it (accepted by --allow-import-failure)` and the call runs as before: the document is stored and not imported. The recommended fix is not the flag: move the document out of those commands into an `addartifact` step after the SBOM step, with `--wait-for-sbom`, as in the two command blocks above.
- Pipelines built on the ReARM GitHub Actions: `finalize` runs `rearm addrelease` with the `scearts` and `odelartsjson` inputs it is given, and `add-multi-release` runs `rearm addreleases`; neither action has an input that adds `--allow-import-failure`. So do not put a VEX or SAFETY_CONTEXT document in those actions' artifact inputs: such a step fails with exit 1 before anything is sent. Upload the document in a later step that runs `rearm addartifact` (installed by `setup-cli`) with `--wait-for-sbom`, after the step that uploads the SBOM.
- `--allow-import-failure` is read only from the command line. No environment variable and no config file key sets it, so a CI variable cannot turn the check off.

## Messages {#messages}

| Message | When it appears |
|---|---|
| `Cannot import SAFETY_CONTEXT: release has no SBOM components yet. Upload an SBOM/BOM artifact for this release first.` | the release has no indexed SBOM; the upload is refused and nothing is stored |
| `A SAFETY_CONTEXT artifact must be attached to a release, a deliverable or a source code entry of a release` | the upload is refused |
| `SAFETY_CONTEXT document is empty or larger than 5 MB; nothing was imported` | in the import summary; the document is stored, none of its levels is imported, and the summary counts one errored statement |
| `SAFETY_CONTEXT document is not readable JSON or exceeds the import limits` | in the import summary; the document is stored, none of its levels is imported, and the summary counts one errored statement |
| `SAFETY_CONTEXT document is not a CycloneDX 2.x JSON document` | in the import summary; the document is stored, none of its levels is imported, and the summary counts one errored statement |
| `This is a CycloneDX <version> document; safety context needs a CycloneDX 2.0 draft document with blueprints[].assets[].classification.safetyIntegrityLevels.` | in the import summary, for a JSON document whose `bomFormat` or `specFormat` is `CycloneDX` and whose `specVersion` is a string of `1.` and one or two digits, such as `"1.6"`; the document is stored, none of its levels is imported, and the summary counts one errored statement; any other JSON document that is not CycloneDX 2.x gets `SAFETY_CONTEXT document is not a CycloneDX 2.x JSON document`; see [Formats](#formats) |
| `Blueprint assumptions apply to too many assets (limit 100000 asset-assumption pairs)` | in the import summary; the document is stored, none of its levels is imported, and the summary counts one errored statement ([Limits](#limits)) |
| `Finding Analysis write at the <scope> scope is needed for levels to take effect; all levels were staged for review` | in the import summary; the credential lacks Finding Analysis write at the target |
| `Import scope <scope> is not supported for SAFETY_CONTEXT` | in the import summary; the document is stored, none of its levels is imported, and the summary counts one errored statement (Resource group) |
| `Issuer override <class> ignored: raising trust needs Finding Analysis write at the <scope> scope; the upload's own class <class> was used` | in the import summary (the same text for VEX) |
| `The document declares no safety integrity levels; nothing was imported` | in the import summary |
| `Cannot import SAFETY_CONTEXT on a product release. Upload the document to the component releases it describes; the product release's Safety Context tab shows their levels.` | the upload is refused and nothing is stored ([The product (device) view](#product-view)) |
| `This upload would leave <n> pending safety context proposals on this release (limit 10000); review or reject pending levels first. Nothing was imported.` | in the import summary; the document is stored, none of its levels is imported, and the summary counts one errored statement; the CLI prints `NOTHING IMPORTED: statements errored` and exits 3 |
| `<n> levels are waiting for the release's SBOM to finish processing; they are re-checked automatically when it completes` | in the import summary; levels staged `SBOM_PENDING` |
| `SAFETY_CONTEXT import aborted; nothing was stored. Retry the upload.` | in the import summary; the document is stored, none of its levels is imported, and the summary counts one errored statement ("nothing was stored" refers to the levels) |
| `Accepting a level lower than, or not comparable with, the current one needs a comment` | accept refused |
| `Choose the release component this level applies to` | accept of an unmatched or ambiguous level without a component |
| `The chosen component is not part of this release` | accept with a component outside the release's SBOM |
| `Safety context proposal is not pending (was <status>)` | accept or reject of a proposal already decided |
| `The asset declares conflicting levels for this scheme; reject it and correct the document` | accept of a proposal whose asset declares conflicting levels |
| `The current level changed since you opened this proposal; review it again` | accept refused; the level it is compared with changed while the dialog was open |
| `This document has more than 10000 pending levels; select them in parts` | [Undo this upload](#bulk-reject) on a document with more than 10000 pending levels |
| `Select at most 500 proposals at a time` | [Reject selected](#bulk-reject) with more than 500 proposals |

Messages about a single level (too long, unknown scheme, no usable purl, and so on) are listed with the import result and count the level as errored.

## Rollback {#rollback}

Once an installation holds SAFETY_CONTEXT artifacts, do not roll it back to a ReARM release older than the one that runs it now without checking what the older release lacks.

- A build older than the first release that knows the SAFETY_CONTEXT type cannot load releases that hold such an artifact.
- A build from that release on, but older than the release that adds a rule, loads those releases and acts on them without applying that rule: the import review, who may make an import take effect, the downgrade check, the TEA rule ([Known limits](#known-limits)) and the withholding of source details. The same holds for who may make a VEX import take effect. For example, below the TEA rule the next TEA publish of a release again publishes a SAFETY_CONTEXT document with pending or rejected levels.
- If such a rollback cannot be avoided, export and archive the affected releases' SAFETY_CONTEXT (and VEX) artifacts first. Never delete them to make a rollback work.

## Known limits {#known-limits}

- **Levels uploaded before the SBOM is indexed.** With no indexed component at all, the upload is refused, and `--wait-for-sbom` retries it (a ReARM CLI newer than 26.11.13, [CI ordering](#ci-ordering)). A level staged `SBOM_PENDING` is re-checked when the SBOM finishes processing, but a level staged `UNMATCHED` is not matched again: a reviewer accepts it by choosing its component, or rejects it ([Unmatched levels](#unmatched-levels)).
- **Re-uploads.** Uploading an unchanged document again does not re-stage or re-match a pending or rejected level ([Uploading the same document again](#re-uploading)), so a fixed SBOM does not by itself match levels left unmatched. Undo the upload ([Rejecting several levels, and undoing an upload](#bulk-reject)) and upload it again, or accept each level by choosing its component.
- **Not on a product release.** A SAFETY_CONTEXT document cannot be uploaded to a product release. Upload it to the component releases; the product release shows their levels ([The product (device) view](#product-view)).
- **Transparency Exchange API.** TEA publishes a SAFETY_CONTEXT document of a release only when every level it declares is the level ReARM applies to that release, accepted from an identical declaration (the same asset entry and applicable assumptions, see [Uploading the same document again](#re-uploading)), in effect, not carried and not overridden. Otherwise the document is left out of the publication (`SKIPPED_SAFETY_NOT_ACCEPTED`).
- **Reviewing.** Accept is one level at a time; reject can take a selection or a whole upload ([Rejecting several levels, and undoing an upload](#bulk-reject)). A release holds at most 10000 pending proposals.
- **No withdrawal.** An accepted level cannot be withdrawn; it can only be replaced by a later accepted level. Undoing an upload leaves the levels it accepted automatically in force.
- **Custom schemes have no order.** A different level of a custom scheme is always "not comparable" and is staged. Its levels are tagged `unranked scheme` and are never the most stringent level.
- **Export and API.** Levels are exported in the [Safety impact report](#safety-impact-report) JSON download, which only a signed-in user can make, and in FDA premarket packages: their files under `internal/` whose names end in `safety-view.json` and `safety-impact-report.json` carry the safety view and the Safety impact report (see [Regulatory packages](./regulatory-packages)). Those package files, and the uploaded SAFETY_CONTEXT documents, are downloaded like any other artifact, and only with the Artifact Download function on the release's component: by a signed-in user, and at `<your ReARM URL>/api/programmatic/v1/artifact/<artifact uuid>/rawdownload` (or `/download`) by three kinds of credential: a FREEFORM API key, by its grants (also when a federated trust rule lets a CI job act as it); a personal (USER) API key, while its owner holds the function too; and a federated identity, a CI job that a federated trust rule admits, by the permissions the rule gives. After `rearm login`, the key the session is bound to counts. Keys bound to one object (the keys of the **Scoped Keys** tab, organization-wide keys among them) cannot download them, and an external key reads only what TEA publishes: never these package files, and a SAFETY_CONTEXT document only under the rule above. The package zips are for a signed-in user only. No API key or federated identity can read levels through the API: the Safety Context queries, the safety column of the SBOM components list and the Safety impact report answer signed-in users only. No API key or federated identity can accept or reject a staged level: accept and reject are UI actions of a signed-in user. An upload by a credential with Finding Analysis write can still have its levels accepted automatically ([Who can make levels take effect](#who-can-make-levels-take-effect)).
- **Resource group scope.** A Resource group scope is not supported.

## Worked example: IEC 62304 {#worked-example-iec-62304}

The organization Acme Medical has a component `infusion-pump` with branch `main`. Its release 3.2.0 has an SBOM listing `pkg:generic/acme/acme-pump-firmware@3.2.0` and `pkg:maven/com.globex/globex-tls@1.4.2`, each once. CI uses a FREEFORM key granted Finding Analysis write on the `infusion-pump` component (the "CI key"); every step below where a level is accepted automatically needs that grant. The reviewer is a user with Finding Analysis write on the component. Uploads are attached to the release (so the issuer is Self) with Component scope unless said otherwise.

**Step 1. First upload.** CI uploads the SBOM, then the [sample](#the-document) with `--wait-for-sbom 10m` ([CI ordering](#ci-ordering); the flag and the import summary below need a ReARM CLI newer than 26.11.13). The firmware's Class C is matched, the CI key holds write on the component, there is no earlier level (New), and the issuer is Self: accepted automatically. The TLS library's `tier-2` (custom scheme) is Self too: accepted automatically. The CLI prints:

```
import SAFETY_CONTEXT --artifacts[0] "iec62304-classes" artifact 7c9e6679-7425-40de-944b-e07fc1f90ae7: IMPORTED
  total=2 auto-accepted=2 staged=0 unchanged=0 unmatched=0 errored=0 auto-rejected=0 attestations-deferred=0 awaiting-sbom=-
import check passed: 1 of 1 VEX/SAFETY_CONTEXT artifacts imported
```

Release 3.2.0's Safety Context tab shows Class C for the firmware and tier-2 for the TLS library, both Self, accepted automatically.

**Step 2. Next release.** Release 3.3.0's SBOM has the firmware at 3.3.0 and the same TLS library. Before any upload, its tab shows the firmware's Class C "carried from 3.2.0" and the TLS library's tier-2.

**Step 3. The wrong key.** A second pipeline, using a component key by mistake, uploads the sample edited for 3.3.0 (firmware version and purl `@3.3.0`, level `class-b`). A component key holds no Finding Analysis write, so the firmware level is staged with `NO_FINDING_ANALYSIS_WRITE`; its comparison is still recorded: Lower than the Class C. The TLS level is identical to the accepted level, so it is counted unchanged. The CLI prints:

```
import SAFETY_CONTEXT --artifacts[0] "iec62304-classes" artifact 0f1e2d3c-4b5a-6978-8a9b-0c1d2e3f4a5b: IMPORTED
  total=2 auto-accepted=0 staged=1 unchanged=1 unmatched=0 errored=0 auto-rejected=0 attestations-deferred=0 awaiting-sbom=-
  staged-by-reason: NO_FINDING_ANALYSIS_WRITE=1
  note: the uploading key does not hold Finding Analysis write at the import scope; these statements wait for review
  message: "Finding Analysis write at the COMPONENT scope is needed for levels to take effect; all levels were staged for review"
import check passed: 1 of 1 VEX/SAFETY_CONTEXT artifacts imported
```

The step exits 0 and is green although nothing took effect. Release 3.3.0 still shows Class C, carried.

**Step 4. The right key, a lower level.** The CI key uploads the same edited document. It comes from another uploader, so it is not counted unchanged. The firmware's Class B is Lower than the Class C, so it is staged ("Lower than the current level") although the key holds write and the issuer is Self. It is staged next to step 3's proposal, and both are flagged as conflicting declarations. The TLS level is unchanged. The summary reads `total=2 auto-accepted=0 staged=1 unchanged=1`, with no `staged-by-reason:` line, and the step exits 0.

**Step 5. Review.** The reviewer opens Finding Analysis, tab Safety Context. Step 4's proposal shows "Lower than the current level". Accepting it without a comment is refused (`Accepting a level lower than, or not comparable with, the current one needs a comment`). With a comment that records the classification rationale (for example: the hazardous function moved to a hardware interlock outside the software, so the firmware is Class B under IEC 62304), it is accepted. The reviewer rejects step 3's proposal with a reason. Release 3.3.0 now shows Class B for firmware 3.3.0; release 3.2.0 still shows Class C for 3.2.0.

**Step 6. The reviewed level is the baseline.** On release 3.4.0, with the firmware at 3.4.0, the CI key uploads the document edited for 3.4.0 with `class-b`. The latest accepted level of the package is now the Class B (accepted after the Class C), so the outcome is Unchanged and the Self level is accepted automatically.

**Step 7. A narrower scope cannot lower it.** On release 3.4.0, someone with write on the component uploads a document declaring the firmware 3.4.0 at Class A with Release scope. What the release shows for that version at Release scope or broader is the Component-scope Class B, so the level is Lower and is staged.

**Step 8. A supplier's statement.** The TLS supplier's own statement arrives as a CycloneDX 2.0 document declaring `globex-tls@1.4.2` at `IEC-62304` "Class A". CI attaches it to release 3.4.0 with `userIssuerClassOverride` `VENDOR`: a lowering from Self, so it always applies (the summary shows `issuer-override: LOWERED`). The level is the lowest of its scheme from a Vendor, so it is staged ("Vendor, lowest level of the scheme"), whatever the credential holds.

## Related {#related}

- [Importing VEX](./importing-vex)
- [ReARM CLI: Importing VEX and safety context from CI](../integrations/rearmcli#importing-vex-and-safety-context-from-ci)
- [Concepts: Issuer class](../concepts/#issuer-class)
- [Users and User Groups Permissions](../configure/user-and-user-group-permissions) (Finding Analysis functions)
- [Functional Safety use case](https://rearmhq.com/use-cases/functional-safety/)
- [Medical Devices use case](https://rearmhq.com/use-cases/medical-devices/)
