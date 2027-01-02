# License Compliance

## Description

ReARM tracks license policy violations detected in your component SBOMs. A license violation occurs when a dependency's license does not comply with a policy defined in your connected [Dependency-Track](https://dependencytrack.org) instance.

License violation data flows into ReARM automatically once Dependency-Track is integrated and a SBOM is uploaded for a release. ReARM stores the violation alongside the release and surfaces it in multiple views. License violation (as any other finding) is propagated to any Product release that this release is a part of.

For information on triaging and auditing, or suppressing license violations (and other finding types), see [Auditing Findings](./auditing-findings).

## SBOM License Enrichment
Reporting licensing violations relies on accurate license information from the SBOM. ReARM uses the [Reliza BEAR](../integrations/bear) integration to enrich license data. For ReARM Pro, Reliza will provide managed BEAR service. For ReARM CE, you can run your own BEAR service or you may use other means for license enrichment.

## Setting Up License Policy in Dependency-Track
License compliance enforcement in ReARM currently relies on Dependency-Track's Policy Compliance feature. Dependency-Track evaluates uploaded SBOMs against configured policies and reports any violations back to ReARM. In the future, ReARM may support other sources of license violation data.

If your organization uses the [internal Dependency-Track](../integrations/dtrack#internal-dependency-track) that ReARM manages, the policy is set in ReARM: see [License policy](../integrations/dtrack#license-policy). The guide below is for an external Dependency-Track.

### How Dependency-Track Policy Compliance Works

Dependency-Track allows you to define policies that specify which licenses are permitted, restricted, or forbidden in your projects. When a SBOM is analyzed, each component's license is evaluated against applicable policies. Violations are generated for any component whose license does not comply.

### Guide to Setting Up License Policies in Dependency-Track
*N.B.:* This guide assumes you are using Dependency-Track version 4.x.

Open Dependency-Track and navigate to the ADMINISTRATION -> Policy Management section. Navigate to the "License Groups" tab. Observe that there are already some license groups defined, such as "Permissive Licenses", "Copyleft Licenses", etc. You can create new license groups, or modify existing ones to fit your organization's needs, or use existing groups directly.

Navigate to the "Policies" tab. Here you can create new policies or modify existing ones to define which license groups are permitted, restricted, or forbidden.

For example, let's say you want to create a policy to report any non-permissive license is a violation. For this:

- Click the "Create Policy" button
- Give the policy a name, such as "Non-Permissive License Violation"
- Click on the policy you just created
- Set Violation State to Fail
- Click **plus icon** in the Conditions section
- In the left-most dropdown, select `License group`
- Select `is not` operator
- Select `Permissive` in the right-most dropdown
- Select the "Permissive Licenses" license group
- Policy is auto-saved on edits in Dependency-Track

![Non-Permissive License Violation policy in Dependency-Track](./images/dtrack_license_policy.png)

### Connecting Dependency-Track to ReARM

To receive license violations in ReARM, you must first set up the Dependency-Track integration. See the [Dependency-Track Integration](../integrations/dtrack) page for step-by-step instructions.

Once integrated, ReARM will automatically receive violation data whenever a SBOM is uploaded to a release and Dependency-Track completes its analysis.

## Viewing and Auditing (Triaging) License Violations

Refer to the [Auditing Findings](./auditing-findings) workflow for details on how to view and manage license violations.

### License Violation Ignore Patterns

Organization admins can configure regex patterns to automatically exclude the license violations of specific packages from all reports. The patterns are edited under `Package exclusions`, on the Dependency-Track card of the organization's Integrations page: add an entry by package URL and choose `Package URL matches the regular expression`. See [Entries by package URL](/integrations/dtrack#entries-by-package-url).

Enter Java-compatible regex patterns. A pattern is compared with the [PURL](https://github.com/package-url/purl-spec) of the component, not with its license, and must match the whole PURL. Any matching violation will be excluded organization-wide.

**Example patterns:**
- `pkg:npm/@acme/.*` - ignore every npm package in the `@acme` scope
- `pkg:maven/org\.example/some-lib@.*` - ignore every version of one Maven package

#### Special characters in a PURL

A few characters must be written differently in a pattern than ReARM shows them in the findings. A pattern with the wrong form is saved without an error and ignores nothing.

- **Write `@` where ReARM shows `%40`.** The findings show `pkg:npm/%40acme/widget@1.0.0`, and the pattern is `pkg:npm/@acme/widget@1\.0\.0`.
- **Write `%3A` where ReARM shows `:` in a version.** The findings show `pkg:deb/debian/zlib@1:1.2.13.dfsg-1?distro=debian-12`, and the pattern is `pkg:deb/debian/zlib@1%3A1\.2\.13\.dfsg-1.*`.
- **Write `%2B` where ReARM shows `+` in a name or version.** The findings show `pkg:deb/debian/glibc@2.36-9+deb12u14?distro=debian-12`, and the pattern is `pkg:deb/debian/glibc@2\.36-9%2Bdeb12u14.*`.

Other special characters can be encoded in the same way. If the exact version does not matter, end the pattern with `@.*` instead of writing the version. The `.*` at the end of the last two patterns covers the part after `?`.

Press `Save` to apply.
