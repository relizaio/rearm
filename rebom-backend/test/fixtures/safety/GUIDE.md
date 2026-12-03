# SAFETY_CONTEXT import - smoke test

End-to-end check of the CycloneDX 2.0 SAFETY_CONTEXT import through the API, before the UI
exists. Run against a sandbox with an org, a component and a release you can write to.

## Fixtures

| File | Purpose |
|---|---|
| `sbom.cdx.json` | CycloneDX 1.6 SBOM with the two purls the safety documents reference |
| `safety-self.cdx20.json` | IEC 62304 Class C (pump firmware) and IEC 61508 SIL 2 (TLS library) |
| `safety-downgrade.cdx20.json` | Same assets, pump lowered to Class B |
| `safety-unmatched.cdx20.json` | Pump purl changed to a version not in the SBOM |
| `safety-release-scope-lower.cdx20.json` | Pump only, Class B (step 9, uploaded at import scope RELEASE) |
| `sbom-next-version.cdx.json` | The same SBOM with the pump at the next version, 3.3.0 (step 10) |
| `safety-next-version-lower.cdx20.json` | Pump 3.3.0, Class B (step 10) |
| `safety-next-version-same.cdx20.json` | Pump 3.3.0, Class C (step 10) |
| `sbom-pump-dropped.cdx.json` | The SBOM without the pump firmware, TLS library only (steps 16 and 17) |
| `supplier-globex-tls.cdx20.json` | Globex Corp. supplier statement: TLS library, IEC 62304 Class B (uploaded with `userIssuerClassOverride: VENDOR`) |

## Steps

1. Upload `sbom.cdx.json` to the release as a BOM artifact and wait until the release's SBOM
   components are indexed (an earlier SAFETY_CONTEXT upload is refused with "release has no SBOM
   components yet").
2. Upload `safety-self.cdx20.json` to the release as artifact type `SAFETY_CONTEXT` (attached to the
   release, so the issuer is SELF). Read the artifact's `importSummary`:
   `statementsTotal 2, proposalsAutoAccepted 2`, and the invariant
   `total = created + autoAccepted + autoRejected + unchanged + errored` holds.
3. Records:
   ```graphql
   query { getSafetyContextRecordsByRelease(org: "<org>", release: "<release>") {
     componentPurl schemeKey levelRaw levelNormalized levelRank acceptedVia verificationStatus
     gateRule issuerClassEffective specCommit sourceDeleted componentMostConservative } }
   ```
   Two rows, `acceptedVia AUTO_SELF`, `verificationStatus UNVERIFIED`.
4. Upload `safety-self.cdx20.json` again: `statementsUnchanged 2`, no new rows.
5. Upload `safety-downgrade.cdx20.json`: `proposalsCreated 1, statementsUnchanged 1`. The inbox
   shows the pump proposal with `gateRule DOWNGRADE`, `levelChange DOWNGRADE`:
   ```graphql
   query { getSafetyContextProposals(org: "<org>", status: PENDING) {
     uuid componentPurl levelRaw levelChange gateRule notes matchStatus } }
   ```
6. Accept it without a comment: refused. Accept with a comment:
   ```graphql
   mutation { acceptSafetyContextProposal(uuid: "<proposal>", comment: "re-assessed") { proposalStatus } }
   ```
   `getSafetyContextRecordsByRelease(..., includeSuperseded: true)` now shows the Class C record
   SUPERSEDED with `supersededBy` pointing at the new Class B record (`acceptedVia MANUAL`).
7. Upload `safety-unmatched.cdx20.json`: the pump level stages with `matchStatus UNMATCHED`.
   Accepting it needs `component: "<an SBOM component uuid of the release>"`; a uuid outside the
   release is refused. Or reject it:
   `rejectSafetyContextProposal(uuid: "<proposal>", reason: "wrong version")`. Re-uploading the same
   file then reports it unchanged (a rejection holds until the content changes).
8. `getSafetyContextSourceAssertion(uuid: "<proposal or record>")` returns that asset's JSON only.
   With a user lacking Finding Analysis read on the org, it and every by-uuid call answer
   "Safety context entry not found", the same as for a uuid that does not exist.

9. A narrower lower level is a downgrade. Start from an ACTIVE COMPONENT-scope Class C on the pump
   (re-upload `safety-self.cdx20.json` at import scope COMPONENT if step 6 left Class B; it
   auto-accepts as an upgrade). Upload `safety-release-scope-lower.cdx20.json` with
   `importScope: RELEASE`: `proposalsCreated 1, proposalsAutoAccepted 0`; the proposal has
   `levelChange DOWNGRADE`, `comparedWith SHOWN_ON_RELEASE`, and `comparedRecordUuid` names the Class C
   record (for a reader with Finding Analysis read at that record's scope). The release still shows
   Class C, and accepting without a comment is refused. After an accept with a comment the release
   shows the Class B row with `overridesScope COMPONENT`, `overridesLevel "Class C"`; other releases of
   the component still show Class C.
10. A lower level for the next package version is a downgrade. Create a second release of the same
    component and upload `sbom-next-version.cdx.json` to it. Its Safety Context tab (or
    `getSafetyContextRecordsByRelease { carried shownForPurl }`) shows the Class C carried
    (`carried true`, `shownForPurl` the 3.3.0 purl, "carried from 3.2.0"). Upload
    `safety-next-version-lower.cdx20.json` to it: it stages with `levelChange DOWNGRADE`,
    `comparedWith LATEST_FOR_PACKAGE`. Then upload `safety-next-version-same.cdx20.json`: it
    auto-accepts with `levelChange UNCHANGED`.
11. A product release refuses SAFETY_CONTEXT (SAFE-4 REQ-416 (a)). Take a product release whose
    SBOMs all sit on its component releases (no SBOM of its own). Before SAFE-4 is deployed, an
    upload of `safety-self.cdx20.json` to it is refused with "Cannot import SAFETY_CONTEXT: release
    has no SBOM components yet. Upload an SBOM/BOM artifact for this release first." After SAFE-4,
    the same upload is refused with "Cannot import SAFETY_CONTEXT on a product release. Upload the
    document to the component releases it describes; the product release's Safety Context tab shows
    their levels." No proposal is written in either case.
12. The device view (SAFE-4 REQ-416 (b)). Make a product release whose parent releases are a release
    of the pump component with a Class C level (step 2) and a release of a second component with a
    Class A level. As an org-wide reader:
    ```graphql
    query { getSafetyContextReleaseView(org: "<org>", release: "<product release>") {
      productView totalRows complete incompleteReasons hiddenReleaseCount hiddenLevelCount
      summary { schemeKey level levelRank releaseCount recordCount fromCarriedOnly unrankedLevels }
      rows { appliesToRelease appliesToReleaseVersion appliesToComponentName componentPurl levelRaw } } }
    ```
    `productView true`, one row per component release level, each naming its release and component;
    the IEC 62304 summary says Class C; `complete true`. The product release's Safety Context tab
    lists both rows.
13. Source details of a release you cannot read (SAFE-4 REQ-416 (c)). On the pump release of step 2,
    upload a SAFETY_CONTEXT at import scope ORGANIZATION and accept it by hand. Create a second release
    of the pump component and give a user only a RELEASE-scope Finding Analysis read grant on it. As
    that user, `getSafetyContextRecordsByRelease` on the second release returns the ORG-scope row
    with `sourceRedacted true` and null `releaseUuid`, `sourceReleaseVersion`, `acceptedBy` and
    `acceptedByName`; the tab shows "uploaded on a release not visible to you" and no acceptor name.
    An org-wide reader sees the first release's version and the acceptor.
14. TEA publishes a SAFETY_CONTEXT document only when its levels are in effect (SAFE-4 REQ-416 (d)).
    Use a TEA profile with raw artifacts `NON_BOM` (or `ALL`). On a release of the pump component with
    no level yet, upload `safety-self.cdx20.json` with `importScope: RELEASE` and `importMode: STAGE`
    (its levels are PENDING).
    Publish the release on TEA: the outcome list names the SAFETY_CONTEXT artifact as
    `SKIPPED_SAFETY_NOT_ACCEPTED` with the detail "2 of 2 safety levels in the document are not in
    effect for this release; see its Safety Context tab", and
    the TEA collection has no entry for it; the release's other artifacts are published as before.
    Accept both pending levels, publish again: the artifact is `PUBLISHED` and its TEA entry carries the
    document's SHA-256.
15. An auto-rejected level keeps the document off TEA (SAFE-4 REQ-416 (e)). Create a second release of
    the pump component with the same SBOM (step 14's levels are release-scope, so it has no level for
    them yet) and upload the same document to it with `importScope: RELEASE` and `importMode: REJECT`:
    the import summary shows `proposalsAutoRejected` and no proposal is listed for the artifact.
    Publish that release on TEA: the artifact is `SKIPPED_SAFETY_NOT_ACCEPTED` with the "not in
    effect" detail.

16. Levels uploaded with a changed SBOM wait for it (SAFE-3 REQ-316 (a)). Use a new release of the
    component and an API key that holds Finding Analysis write at the component (a FREEFORM or USER
    key; a component key has none, so its levels stage with `gateRule NO_FINDING_ANALYSIS_WRITE`).
    Upload `sbom-pump-dropped.cdx.json` to the release and wait until its components are indexed
    (step 1). Then send the changed SBOM and the levels in one call:
    ```sh
    rearm-cli addartifact -i <api-key-id> -k <api-key-secret> -u <rearm-url> --release <release-uuid> \
      --artifacts '[{"filePath": "sbom.cdx.json", "type": "BOM", "bomFormat": "CYCLONEDX", "storedIn": "REARM", "inventoryTypes": ["SOFTWARE"], "displayIdentifier": "pump-sbom"},
                    {"filePath": "safety-self.cdx20.json", "type": "SAFETY_CONTEXT", "storedIn": "REARM", "displayIdentifier": "pump-safety"}]'
    ```
    The SAFETY_CONTEXT artifact's `importSummary` reads `proposalsCreated 2,
    statementsAwaitingReconcile 2, statementsUnmatched 0`, and `errorMessages` contains "2 levels are
    waiting for the release's SBOM to finish processing; they are re-checked automatically when it
    completes". `getSafetyContextProposalsByRelease` shows both with `matchStatus SBOM_PENDING`. Within
    two scheduler ticks after the release's SBOM reconcile completes, both are `proposalStatus
    ACCEPTED` with the note `RECHECKED_AFTER_RECONCILE`, and `getSafetyContextRecordsByRelease` shows
    the two levels (`acceptedVia AUTO_SELF`, `notes` including `RECHECKED_AFTER_RECONCILE`).
17. A new SBOM that drops a package flags its levels (SAFE-3 REQ-316 (b)). On the release of step 16,
    upload `safety-downgrade.cdx20.json` (no BOM in that call): the pump proposal stages with
    `matchStatus MATCHED`, `gateRule DOWNGRADE`. Then make the inventory lose the pump: detach the
    `pump-sbom` artifact from the release (`updateRelease` with `artifacts` listing every artifact of
    the release except it), so only `sbom-pump-dropped.cdx.json` remains. After the release's
    reconcile completes:
    ```graphql
    query { getSafetyContextRecordsByComponent(org: "<org>", component: "<component>") {
      uuid componentPurl releaseUuid uploadReleaseInventory } }
    ```
    The pump's ACTIVE record uploaded on that release reads `uploadReleaseInventory NOT_IN_INVENTORY`;
    the TLS record keeps `null` (never found missing). `getSafetyContextProposalsByRelease` shows the
    pending pump proposal with `matchStatus UNMATCHED`, the note `NOT_IN_RELEASE_INVENTORY` and
    `statusReason` "Component not in the release SBOM after its last processing". Attaching
    `sbom.cdx.json` again brings both back after the next reconcile (`IN_INVENTORY`, MATCHED, note gone).

## Reviewer context (SAFE-8)

Post-merge acceptance on the integration build, logged in through the browser (the tester seat has no
browser; vitest carries the UI behaviour). The API behind each step is named so it can also be checked
with GraphQL.

1. Decision dialog. With the step-9 setup (an ACTIVE COMPONENT-scope Class C, a staged RELEASE-scope
   Class B DOWNGRADE), open Accept on the Class B proposal: "Current level" Class C, "Scope" Component,
   "Compared as" shown on this release, the source release as component and version, accepted by and the
   UTC time (`getSafetyContextDecisionContext(uuid)`: `baselineDetail FULL`). As a user with Finding
   Analysis write on the release only, the same dialog shows "not visible to you" for the source release
   and accepted by when the Class C was uploaded at org scope (`baselineDetail LEVEL_ONLY`, baseline
   `sourceReleaseState NOT_VISIBLE`).
2. Staleness. Open Accept on one proposal in two tabs; accept an UPGRADE of the same package line in the
   first; accepting in the second is refused with "The current level changed since you opened this
   proposal; review it again" (`acceptSafetyContextProposal(..., expectedBaseline: <baselineToken>)`).
3. Bulk reject. Upload a THIRD_PARTY document with three levels; on one of its rows choose "Undo this
   upload: reject all its pending levels" with a reason: "Rejected: 3."; each row REJECTED with the
   reason; the release badge drops to the remaining count
   (`rejectSafetyContextProposals(org, selection: {sourceArtifact, sourceDocumentHash}, reason)`).
4. Multi-select two rows of two releases in the org inbox, one already accepted in another tab:
   "Rejected: 1." and "Already decided by someone else, left as they are: 1."
   (`selection: {proposals: [...]}`).
5. With a DOWNGRADE pending the release badge shows the red downgrade tag
   (`getSafetyContextReleaseSummary(org, release)`); the inbox Release column shows component and version
   (`sourceComponentName`, `sourceReleaseVersion`).
6. A user with release read but no Finding Analysis read opens the Safety tab: the note, no popup, no badge
   (`getSafetyContextReleaseSummary`: `canRead false`, counts null).
7. Undo and corrected upload. Upload document D1 (two levels, staged), then D2 by the same user keeping one
   of D1's levels, changing the other and adding one; D1's changed row shows SUPERSEDED. Undo D2:
   "Rejected: 2." and "Earlier pending levels this upload had replaced, back in review: 1."; D1's row is
   PENDING again; D2's rows show "REJECTED (upload undone)" (`rejectKind UPLOAD_UNDONE`). Upload D2 again
   unchanged: the import summary reports 2 created and 1 unchanged (the level D2 shares with D1, held by
   D1's PENDING row); D1's restored row is SUPERSEDED again. Rows superseded before this build carry no
   pointer and are not restored by an undo; upload that earlier document again to stage its levels.
   Levels the wrong upload auto-accepted are not undone: they stay in force until a corrected level is
   reviewed.
8. A user with Finding Analysis read and write on the release only, on a release whose document was
   uploaded at the default COMPONENT scope: "Undo this upload" answers "Not permitted (needs Finding
   Analysis write at the level's scope), left pending: <n>." (not "Nothing to reject"); Accept on one of
   its rows shows "Could not load the current level: You need Finding Analysis read and write at the
   COMPONENT scope to decide this level".

The pending cap (10000 PENDING proposals per release) counts only the levels an upload stores as PENDING,
net of the PENDING levels it supersedes; an upload over it is refused whole with "This upload would leave
<n> pending safety context proposals on this release (limit 10000); review or reject pending levels
first. Nothing was imported."

## Issuer override

An upload's `userIssuerClassOverride` is honoured only when the uploading user holds Finding
Analysis write on the org; otherwise the summary says it was ignored and the row carries the
`OVERRIDE_IGNORED` note. A VENDOR upload auto-accepts unless the level is the scheme's bottom
(QM, SIL 0, DAL E, IEC 62304 Class A), an ISO 26262 decomposition, unmapped, or a custom scheme.
