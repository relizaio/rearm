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
      What:   Vulnerability disclosure report (VDR) of the release. CycloneDX JSON.
      eSTAR:  Cybersecurity section: vulnerability assessment of the software components.

  fda/Widget-Pro-1.2.0-rc1-fda-premarket-v3-openvex.json
      What:   Vulnerability exploitability statements (VEX) of the release. OpenVEX JSON.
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
              explanation; and, where ReARM linked components that the SBOM gave no dependency
              relationship, the node whose dependency structure was not determined. HTML,
              print-ready, generated from the SBOM in this folder and the hash explanations recorded
              in ReARM.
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

  internal/Widget-Pro-1.2.0-rc1-fda-premarket-v3-cle.json
      What:   Lifecycle events of the release (CLE). JSON.

  internal/manifest.json
      What:   The record of this package version.

3. Files written at download (folder internal/)
-----------------------------------------------

ReARM wrote these files when the zip was downloaded. internal/manifest.json does not name them.
Do not submit these files.

  internal/README.txt
      What:   This file.

  internal/manifest.sha256
      What:   The sha256 of internal/manifest.json as ReARM recorded it, for sha256sum -c.

  internal/zip-index.json
      What:   List of every file of this zip: name, sha256 (its own excepted), pinned or rendered.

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
(14 in this zip): "OK" and the file's name when the sha256 of the file is the sha256 of a part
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
