DRAFT of a ReARM regulatory package: FDA premarket, planned package version 2
=============================================================================

DRAFT. This zip is not the record of a package version and is not for submission. It is a copy,
for review, of the last build of a draft in ReARM. No package version had been written from the
draft when this zip was made: ReARM writes the version, and the manifest that names its files,
at Finalize. Until then the draft can change, so the files of the version can differ from these.

How a file of this zip is marked. Every file name in this zip contains _DRAFT. A file listed
below with "Copy: DRAFT marks added" is an HTML document that ReARM generated. Its copy here
differs from the document of the build in three places, added when this zip was made: its title
starts with "DRAFT - ", its page starts with a DRAFT header, and its footer says "Draft, not
written" where the document of the build says "Final". The header holds a pale word
DRAFT that a browser is asked to repeat on every printed page. A browser may not do so: look
at each page of a print or PDF of the copy before you pass it on. A file listed with
"Copy: as built" is the file of the build, unchanged: only its name says that it is a draft, so do
not rename it.

1. Draft copies of the files for the submission (folder fda/)
-------------------------------------------------------------

  fda/Caf--Pump-1.0-fda-premarket-v2_DRAFT-aggregate.cdx.json
      What:   Software bill of materials (SBOM) of the release. CycloneDX JSON, machine-readable.
      Copy:   as built

  fda/Caf--Pump-1.0-fda-premarket-v2_DRAFT-vdr.cdx.json
      What:   Vulnerability disclosure report (VDR) of the release. CycloneDX JSON. Every
              vulnerability ReARM found in the release's software components, with the advisory data
              ReARM holds for it (description, severity ratings, weaknesses, references, affected
              versions) and ReARM's assessment of it. It answers which known vulnerabilities the
              software components have, how severe each is, and what is known about each. A
              vulnerability that an earlier version had and this version no longer has is not
              listed.
      Copy:   as built

  fda/Caf--Pump-1.0-fda-premarket-v2_DRAFT-device-support-statement.html
      What:   Device software support statement. HTML, print-ready.
      Copy:   DRAFT marks added

  fda/Caf--Pump-1.0-fda-premarket-v2_DRAFT-raw-001-pen-test.html
      What:   A file attached to the release, as uploaded. ReARM did not write or review it.
      Copy:   as built

2. Draft copies of the files to keep with your records (folder internal/)
-------------------------------------------------------------------------

  internal/Caf--Pump-1.0-fda-premarket-v2_DRAFT-check-report.json
      What:   Readiness check report. JSON: the checking engine's report on the release SBOM, with
              the engine's own statuses. ReARM's judgement of each check is the rows and counts of
              the checkSummary in internal/manifest.json (passed, passedWithJustified, review,
              failed), where a check that no component meets and that rests on justifications alone
              is a review item, not a pass, and so is the dependency relationship check when ReARM
              linked components the SBOM gave no relationship; the checkSummary's verdict and score
              are the engine's, copied unchanged.
      Copy:   as built

3. Files written when this zip was made (folder internal/)
----------------------------------------------------------

  internal/README_DRAFT.txt
      What:   This file.

  internal/zip-index_DRAFT.json
      What:   List of every file of this zip: name, sha256 (its own excepted) and origin.
              origin is "built" for a file of the build, unchanged; "marked" for a copy with the
              DRAFT marks (title, header, footer state line), where sha256 is of the copy in
              this zip and buildSha256 is of the document of the build; "rendered" for a file
              written when this zip was made.

4. Not in a draft zip
---------------------

  - internal/manifest.json and internal/manifest.sha256: a draft has no manifest.
  - A record of review.
  - A verify command: no manifest names the files of a draft.
