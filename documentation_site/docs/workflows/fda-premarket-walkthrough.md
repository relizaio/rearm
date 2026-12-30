# FDA premarket, start to finish

::: warning ReARM Pro only
:::

This page walks a first-time user from switching FDA premarket on to a package version recorded as sent. Each step says what to click and what you see, and links the reference section that holds the detail and the rules; this page restates none of them. FDA premarket is a preview: every package carries the stamp **PREVIEW - not validated for submission** (see [Switching FDA premarket on](./regulatory-packages#switching-fda-premarket-on-preview)).

What ReARM gives a validator of these packages is on [Validating ReARM for FDA](./fda-validation-support).

## 1. Switch it on

FDA premarket is off at two levels. The operator of the installation makes it available, then an organization administrator turns on **FDA premarket (preview)** under **Organization Settings > Admin Settings > Regulatory**. Until both are on, the FDA screens are hidden. See [Switching FDA premarket on (preview)](./regulatory-packages#switching-fda-premarket-on-preview).

## 2. Mark the product a medical device

Open the product's settings, tab **Medical device**. Answer Yes to "Is ... a medical device?", fill the **Device support window**, and answer Yes to **Prepare FDA premarket submissions (US)?**. One **Save** (or **Complete setup**) writes the answers and, where you have the right, the organization steps the tab lists. See [Medical device setup](./regulatory-packages#medical-device-setup).

## 3. Package defaults and the cover summary template

Under **Organization Settings > Admin Settings > Regulatory**, **Submission and labeling text** comes first: write the **Cover summary template (submission)** and the three labeling texts the device support statement needs, **Patches may cease at end of support (labeling)**, **Risk-transfer process reference (labeling)** and **Risk increases over time (labeling)**, then **Save texts**. Below it, the collapsed section "Regulatory package settings" holds the organization's package settings, whose defaults fit most organizations. Until all three are written, the first Rebuild fails for that part and names the missing text. A product that needs its own settings has them on the **Regulatory** tab of its settings. See [Package settings](./regulatory-packages#package-settings).

## 4. Get the release ready

Upload the release's SBOMs and let the vulnerability scan run. Move the release to **Assembled** or later: the lifecycle badge in the release header shows where it stands. The "Base Feature Set" and the "Perspective" you meet on the way are ReARM's release line and view filter; the FDA flow does not need either changed.

## 5. Start a draft and Rebuild

On the release page, tab **Regulatory**, click **Start draft**, give a reason, and for a package that carries the cover summary write the release's own cover summary. The first rebuild is requested at once; **Rebuild** builds it again after a change. The banner over the card says "Inputs unchanged", or how many changes there are since the build: something the build reads moved, and the next Confirm or Finalize needs a Rebuild first. The contents list each part. VDR stands for Vulnerability Disclosure Report: every known vulnerability of the release and its assessment. VEX stands for Vulnerability Exploitability eXchange: for each vulnerability, whether it affects the device. Hover a part name on the card to see the same text. See [Drafting a package in the UI](./regulatory-packages#drafting-a-package-in-the-ui) and [Package kinds and parts](./regulatory-packages#package-kinds-and-parts).

## 6. Work the readiness rows

The draft card lists the readiness rows. Each must-fix row stops Confirm and Finalize until it passes; a row that shows a button opens the screen that fixes it, and every other row, passing or not, has an **Open** link to where its data is kept while the draft is Editing. The SBOM author and SBOM timestamp rows have no link: ReARM sets both, and the row says so. Rebuild the draft after each fix. What to fix, by row:

- Suppliers, hashes, levels of support and end-of-support dates: the release page's **Bulk assessment** dialog, or one component at a time. See [Filling gaps in bulk](./regulatory-packages#filling-gaps-in-bulk) and [SBOM Support Attestation](./sbom-support-attestation).
- Vendored code without an identifier: describe it. See [Vendored components](./sbom-support-attestation#vendored-components).
- Finding assessments and known exploited (KEV) findings: **Assess findings** opens the findings the row names. For an exploitable finding, record the residual risk conclusion and update plan (see [Residual risk conclusion and update plan](./fda-residual-risk-and-update-plan)). See [Analysis Fields](./auditing-findings#analysis-fields) and [Importing VEX](./importing-vex).
- Organization-wide assessments: **Confirm for this release** confirms each one for this release. A residual risk conclusion is recorded on the release, branch or component, not organization-wide. See [Organization-wide assessments](./regulatory-packages#organization-wide-assessments).

Every row and when it passes is listed in [Readiness rules](./readiness-rules).

## 7. Confirm and Finalize

**Confirm** (when the organization requires a second confirmer) and **Finalize** each ask you to tick the statement on the dialog. Finalize writes the Final version from the build the card shows. When Finalize says "Rebuild first", an input moved after the build, for example an SBOM uploaded to the release or a text changed: rebuild the draft and finalize again. A refused act opens a "Not done" dialog with the server's sentence. See [Drafting a package in the UI](./regulatory-packages#drafting-a-package-in-the-ui) and [Refusals](./regulatory-packages#refusals).

ReARM keeps a record of review of each act: who did it, in which capacity, when, and the reason. It is not a signature; see [Record of review, not a signature](./fda-record-of-review).

## 8. Download, check and print

On the version, **Download zip** gives the package as one zip. Its `internal/README.txt` holds the line that checks it; run it as [Checking a downloaded zip](./regulatory-packages#checking-a-downloaded-zip) says. **Print or save as PDF** hands the device support statement, the vulnerability assessment summary, the cover summary, the justification for missing SBOM information or the SBOM methods statement to the browser's print dialog; such a PDF is made by the browser and is not a part of the package. See [Downloading a version as one zip](./regulatory-packages#downloading-a-version-as-one-zip) and [Printing the statement and the summary](./regulatory-packages#printing-the-statement-and-the-summary). The zip holds the files ReARM made; the files it does not hold are named in its README.

## 9. Record as sent, and after

**Record as sent** records the version you sent, with the sent date, the submission type and, if you have it, the FDA number; **Add FDA number** adds the number later. **Add timeline entry** records an AI request, a response sent or FDA's decision. To answer a request with a new version, start a new draft with the reason for it. **Cancel v&lt;n&gt;** (with a reason) turns the Final version Cancelled; it records nothing at FDA and cannot be undone. **More** > **Withdraw** records a withdrawal of the Sent version at FDA. Record as sent cannot be undone either; its form says what changes. See [Drafting, finalizing, sending, cancelling](./regulatory-packages#drafting-finalizing-sending-cancelling) and [Where they appear](./regulatory-packages#where-they-appear).

## 10. Share with customers on TEA

From Final onward, the package head offers **Share with customers**, which publishes the release on TEA. Customers get the release SBOM, its living VEX and the device support statement when the organization text is authored; they never get the package. See [Share with customers on the package](../tea/#share-with-customers-on-the-package), [What customers get](../tea/#what-customers-get) and [The living VEX](../tea/#the-living-vex).

## 11. For hospitals: the MDS2 form

Hospitals often ask for the Manufacturer Disclosure Statement for Medical Device Security (MDS2), section Software Bill of Materials. The manufacturer answers the form; ReARM does not fill it in. This table says where in ReARM each topic of that section is found:

| What the form asks about | Where it is in ReARM |
|---|---|
| That an SBOM is available, and in a standard format | The release SBOM on TEA, in CycloneDX ([What customers get](../tea/#what-customers-get)) |
| Component names, versions and suppliers | The components of that SBOM ([SBOM Support Attestation](./sbom-support-attestation)) |
| How the SBOM is kept up to date | The living SBOM and VEX on TEA, with a new serial version per change ([The living VEX](../tea/#the-living-vex)) |
| Level of support and end of support per component | The support data in the SBOM, and the support addendum of the package ([The support addendum](./regulatory-packages#the-support-addendum)) |
| The device's own support dates | The device support statement ([The device support statement](./regulatory-packages#the-device-support-statement)) |
| Known vulnerabilities and their assessment | The VEX on TEA ([The living VEX](../tea/#the-living-vex)) |
