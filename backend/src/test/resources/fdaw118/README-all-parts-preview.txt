ReARM regulatory package: FDA premarket, package version 3
==========================================================

PREVIEW - not validated for submission. This package version was made while FDA premarket in
ReARM is a preview. No file of this zip, in fda/ or in internal/, has been validated for
submission to the FDA. Each HTML file under fda/ says so in its footer. The other files (SBOM,
VDR, VEX, the CSV addendum and files your organization uploaded) cannot carry a footer; this
statement covers them.

This zip is one version of a regulatory package, downloaded from ReARM. ReARM sends nothing to
the FDA: you upload the files yourself.

The record of this package version is internal/manifest.json. It was frozen when the version
was created, and it names every other file of sections 1 and 2 by its sha256. The zip is only
a container. A file may have another name here than its fileName in the manifest: the sha256
links the two, and internal/zip-index.json gives the manifest part of each file (manifestPart).

1. Files for the submission (folder fda/)
-----------------------------------------

Each file, what it is, and where it belongs in an FDA eSTAR. The wording of eSTAR sections
differs between template versions: check the template you file with.

  fda/Widget-Pro-1.2.0-rc1-fda-premarket-v3-aggregate.cdx.json
      What:   Software bill of materials (SBOM) of the release. CycloneDX JSON, machine-readable.
      eSTAR:  Cybersecurity section: software bill of materials (SBOM).

  fda/Widget-Pro-1.2.0-rc1-fda-premarket-v3-vdr.cdx.json
      What:   Vulnerability disclosure report (VDR) of the release. CycloneDX JSON. Every
              vulnerability ReARM found in the release's software components, with the advisory data
              ReARM holds for it (description, severity ratings, weaknesses, references, affected
              versions) and ReARM's assessment of it. It answers which known vulnerabilities the
              software components have, how severe each is, and what is known about each. A
              vulnerability that an earlier version had and this version no longer has is not
              listed.
      eSTAR:  Cybersecurity section: vulnerability assessment of the software components.

  fda/Widget-Pro-1.2.0-rc1-fda-premarket-v3-openvex.json
      What:   Vulnerability exploitability statements (VEX) of the release. OpenVEX JSON. One
              statement per vulnerability: whether the device is affected, with the justification or
              action. It answers whether the device is affected by each vulnerability; the advisory
              data and the severity are in the VDR. For each vulnerability the VDR lists, the
              statement is the VDR's assessment from the same build. A vulnerability still in triage
              is left out unless the package settings include it; then it is stated as in triage.
              The VEX also states as resolved each vulnerability that an earlier version of the
              device had and this version no longer has, with the version that resolved it; the VDR
              does not list those.
      eSTAR:  Cybersecurity section: vulnerability assessment of the software components.

  fda/Widget-Pro-1.2.0-rc1-fda-premarket-v3-vulnerability-assessment.html
      What:   Vulnerability assessment summary. HTML, print-ready.
      eSTAR:  Cybersecurity section: vulnerability assessment of the software components.
      Note:   This HTML file is the record, named by its sha256 in internal/manifest.json. A PDF
              printed from it is a rendering. When its footer has a line "Build fingerprint
              sha256:... (short form)", that value is the first 23 characters of
              build.fingerprint in internal/manifest.json. A footer line "Release SBOM
              urn:cdx:..." gives the serial, version and sha256 of releaseSbom in the same file.
              A footer line "Package version v..." gives the value of "version" in
              internal/manifest.json. "State when written: Final" is true of the file when
              it was stored; later acts (sent, amended, superseded, withdrawn) are in ReARM,
              not in the file.

  fda/Widget-Pro-1.2.0-rc1-fda-premarket-v3-cover-summary.html
      What:   Cover summary: the manufacturer's own summary of this release and package, as written
              in ReARM. HTML, print-ready.
      eSTAR:  No fixed eSTAR slot: a summary you may use in a cover letter or to introduce the
              cybersecurity documents. It is not the justification for missing information.
      Note:   This HTML file is the record, named by its sha256 in internal/manifest.json. A PDF
              printed from it is a rendering. When its footer has a line "Build fingerprint
              sha256:... (short form)", that value is the first 23 characters of
              build.fingerprint in internal/manifest.json. A footer line "Release SBOM
              urn:cdx:..." gives the serial, version and sha256 of releaseSbom in the same file.
              A footer line "Package version v..." gives the value of "version" in
              internal/manifest.json. "State when written: Final" is true of the file when
              it was stored; later acts (sent, amended, superseded, withdrawn) are in ReARM,
              not in the file.

  fda/Widget-Pro-1.2.0-rc1-fda-premarket-v3-support-addendum.csv
      What:   FDA software support addendum. CSV: level of support and end of support per component.
      eSTAR:  Cybersecurity section: with the SBOM, level of support and end-of-support dates.

  fda/Widget-Pro-1.2.0-rc1-fda-premarket-v3-missing-information.html
      What:   Justification for missing SBOM information: each component of the SBOM whose
              end-of-support date or hash is not given, and why; for a hash, the manufacturer's
              explanation; the hashes ReARM added from a package registry, each with the file, the
              registry and the date ReARM checked it; and, where ReARM linked components that the
              SBOM gave no dependency relationship, the node whose dependency structure was not
              determined. HTML, print-ready, generated from the SBOM in this folder and the hash
              explanations recorded in ReARM.
      eSTAR:  Cybersecurity section: with the SBOM, as the justification for missing information.
      Note:   This HTML file is the record, named by its sha256 in internal/manifest.json. A PDF
              printed from it is a rendering. When its footer has a line "Build fingerprint
              sha256:... (short form)", that value is the first 23 characters of
              build.fingerprint in internal/manifest.json. A footer line "Release SBOM
              urn:cdx:..." gives the serial, version and sha256 of releaseSbom in the same file.
              A footer line "Package version v..." gives the value of "version" in
              internal/manifest.json. "State when written: Final" is true of the file when
              it was stored; later acts (sent, amended, superseded, withdrawn) are in ReARM,
              not in the file.

  fda/Widget-Pro-1.2.0-rc1-fda-premarket-v3-methods-statement.html
      What:   SBOM methods statement: the recipe the SBOM was built with, the counts the SBOM
              records of what the merge and ReARM's export left out or changed, and how the values
              ReARM added were filled, with bulk entries labelled. HTML, print-ready.
      eSTAR:  Cybersecurity section: with the SBOM, as the description of how it was produced.
      Note:   This HTML file is the record, named by its sha256 in internal/manifest.json. A PDF
              printed from it is a rendering. When its footer has a line "Build fingerprint
              sha256:... (short form)", that value is the first 23 characters of
              build.fingerprint in internal/manifest.json. A footer line "Release SBOM
              urn:cdx:..." gives the serial, version and sha256 of releaseSbom in the same file.
              A footer line "Package version v..." gives the value of "version" in
              internal/manifest.json. "State when written: Final" is true of the file when
              it was stored; later acts (sent, amended, superseded, withdrawn) are in ReARM,
              not in the file.

  fda/Widget-Pro-1.2.0-rc1-fda-premarket-v3-device-support-statement.html
      What:   Device software support statement. HTML, print-ready.
      eSTAR:  Cybersecurity section: labeling information on the device's end of support.
      Note:   This HTML file is the record, named by its sha256 in internal/manifest.json. A PDF
              printed from it is a rendering. When its footer has a line "Build fingerprint
              sha256:... (short form)", that value is the first 23 characters of
              build.fingerprint in internal/manifest.json. A footer line "Release SBOM
              urn:cdx:..." gives the serial, version and sha256 of releaseSbom in the same file.
              A footer line "Package version v..." gives the value of "version" in
              internal/manifest.json. "State when written: Final" is true of the file when
              it was stored; later acts (sent, amended, superseded, withdrawn) are in ReARM,
              not in the file.

  fda/Widget-Pro-1.2.0-rc1-fda-premarket-v3-raw-001-..-..-etc-passwd
      What:   A file attached to the release, as uploaded. ReARM did not write or review it.
      eSTAR:  Depends on the document. ReARM does not classify it.

  fda/Widget-Pro-1.2.0-rc1-fda-premarket-v3-raw-002-Test-Report.PDF
      What:   A file attached to the release, as uploaded. ReARM did not write or review it.
      eSTAR:  Depends on the document. ReARM does not classify it.

  fda/Widget-Pro-1.2.0-rc1-fda-premarket-v3-raw-003-test-report.pdf
      What:   A file attached to the release, as uploaded. ReARM did not write or review it.
      eSTAR:  Depends on the document. ReARM does not classify it.

  fda/Widget-Pro-1.2.0-rc1-fda-premarket-v3-raw-004--
      What:   A file attached to the release, as uploaded. ReARM did not write or review it.
      eSTAR:  Depends on the document. ReARM does not classify it.

2. Files to keep with your records (folder internal/)
-----------------------------------------------------

Do not submit these files.

  internal/Widget-Pro-1.2.0-rc1-fda-premarket-v3-check-report.json
      What:   Readiness check report. JSON: the checking engine's report on the release SBOM, with
              the engine's own statuses. ReARM's judgement of each check is the rows and counts of
              the checkSummary in internal/manifest.json (passed, passedWithJustified, review,
              failed), where a check that no component meets and that rests on justifications alone
              is a review item, not a pass, and so is the dependency relationship check when ReARM
              linked components the SBOM gave no relationship; the checkSummary's verdict and score
              are the engine's, copied unchanged.

  internal/Widget-Pro-1.2.0-rc1-fda-premarket-v3-overlay-snapshot.json
      What:   Value snapshot. JSON: the values ReARM holds for the components of this version's
              SBOM, of these kinds: level of support, party and lifecycle milestones; justified
              unknowns of end of support and of hashes; supplier, licence, description and
              classification set in ReARM by a person or an organization rule; hashes from a package
              registry. Each value has its source, the rule and version that set it, the bulk act
              and the asserter, and whether the SBOM carries it. Not in it: the free text of an
              end-of-support unknown, the notes of a milestone, the origin and the name and version
              recorded for a vendored component, and the support status and other properties ReARM
              derives from these values. The next version's draft compares the values the SBOM
              carries with this one.

  internal/Widget-Pro-1.2.0-rc1-fda-premarket-v3-safety-view.json
      What:   Safety view. JSON: the safety levels of this release and of the releases it is made
              of, as the release's Safety Context tab works them out, when the package was built:
              the levels shown, with their scheme, asset, scope and package, whether each is carried
              from another version, how and when it was accepted, the most stringent level per
              scheme and the counts of the view. It is built for the organization, not for one
              reader, so it holds the levels of every release of the organization in the product,
              whoever may read them in ReARM. Not in it: who uploaded, accepted or overrode a level,
              their comments and notes, the documents the levels came from, superseded levels, and
              the safety class the manufacturer assigned.

  internal/Widget-Pro-1.2.0-rc1-fda-premarket-v3-safety-impact-report.json
      What:   Safety impact report. JSON, in the format named in the file
              (rearm-safety-impact-report, with its formatVersion): the report the release's Safety
              impact report page shows, as ReARM worked it out when the package was built: the
              safety levels the release and the releases it is made of declare, what changed since
              its baseline release, the findings on parts with a declared level and the decisions
              recorded on them, with the names of the people who recorded them as ReARM stored them.
              It is built for the organization, not for one reader, so it holds what every release
              of the organization in the product shows, whoever may read it in ReARM. Lists are cut
              as on the page; the file says where. Package URLs in it carry no credentials: a user
              name or password in their repository_url, download_url or vcs_url is removed, as in
              the TEA VEX, and a package URL cut to fit keeps no qualifiers. Not in it: the safety
              class the manufacturer assigned (manufacturerClassVisible is false in this file), who
              uploaded or accepted a level, comments and reasons, and the documents the levels came
              from. It is a record for reading: ReARM does not compare later reports with it.

  internal/Widget-Pro-1.2.0-rc1-fda-premarket-v3-cle.json
      What:   Lifecycle events of the release (CLE). JSON.

  internal/manifest.json
      What:   The record of this package version.

3. Files the manifest does not name (folder internal/)
------------------------------------------------------

internal/manifest.json does not name these files, and the line of section 5 does not check them.
ReARM wrote each of them when the zip was downloaded, except this file: ReARM stored it with the
package version, and every download of this version carries the same bytes.
Do not submit these files.

  internal/README.txt
      What:   This file. Stored with the package version: the same bytes in every download.

  internal/manifest.sha256
      What:   The sha256 of internal/manifest.json as ReARM recorded it, for sha256sum -c.

  internal/zip-index.json
      What:   Every file of this zip: name, sha256 (its own excepted), pinned, stored or rendered.

4. Not produced by ReARM
------------------------

This package is not the whole cybersecurity part of a premarket submission. That part also asks
for documents ReARM does not produce, among them:

  - threat model
  - security risk management report
  - security architecture views
  - cybersecurity testing reports
  - plan to monitor, identify and address postmarket vulnerabilities (section 524B)
  - coordinated vulnerability disclosure plan (section 524B)
  - labeling items that FDA guidance section VI.A suggests, other than the device's end-of-support
    dates (the device support statement gives those)
  - cybersecurity metrics, such as how long patches take (FDA guidance section V.A.6)

5. Verify
---------

Unpack the zip, open a shell in the folder that holds internal/, and run the line below. It
needs a POSIX shell with find, grep and sha256sum, as on Linux.

( cd internal && LC_ALL=C sha256sum -c manifest.sha256 ) && find fda internal -type f ! -path internal/manifest.json ! -path internal/README.txt ! -path internal/manifest.sha256 ! -path internal/zip-index.json -exec sha256sum {} + | while read -r h f; do if grep -qiF "\"value\":\"$h\"" internal/manifest.json; then echo "OK      $f"; else echo "FAILED  $f"; fi; done

The first line printed must be "manifest.json: OK": internal/manifest.json is then the text whose
sha256 is the one in internal/manifest.sha256. If the first line is anything else, the check
has failed, whatever is printed after it.

Then one line is printed for each file of sections 1 and 2 other than internal/manifest.json
(18 in this zip): "OK" and the file's name when the sha256 of the file is the sha256 of a part
in internal/manifest.json, "FAILED" and the name when it is not.

On its own, the line shows only that the files in this folder agree with the manifest in this
folder, not that they come from ReARM. ReARM shows the manifest sha256 of each package version.
internal/manifest.sha256 is one line, a sha256 and the name manifest.json: compare that sha256
with the one ReARM shows for this package version.

The check passes when all three are true: the first line is "manifest.json: OK"; the sha256 in
internal/manifest.sha256 equals the manifest sha256 ReARM shows for this package version; and
each of those files has a line that starts with OK, and no line starts with FAILED.

A pass shows that the content of each of those files is the content of a part of the record. It
does not show that a file is under its own name: the line compares content, not names. To see
which part a file is, look for its sha256 in internal/manifest.json, where it may be written in
upper case. The files of section 3 are not checked by this line.
