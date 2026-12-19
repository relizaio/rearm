# Security Policy

Reliza takes the security of ReARM seriously. This policy explains how to report a
vulnerability in ReARM CE, ReARM Pro, the rearm CLI and integrations, or the
reliza.io and rearmhq.com websites, and what you can expect from us.

## Reporting a vulnerability

Please report privately. Do not open a public issue, pull request or discussion.

- Preferred: GitHub private vulnerability reporting on the affected repository
  (Security tab, "Report a vulnerability").
- Email: security@reliza.io, with "SECURITY" in the subject.

Include the product and version (for example 26.11.59), CE or Pro, the impact,
steps to reproduce, and whether the issue is public or exploited. We have no paid
bug bounty; we credit reporters in the advisory unless they prefer not to be named.

## What to expect

- Acknowledgement within 2 business days, and a severity rating (CVSS v4.0)
  within 5 business days.
- Status updates at least every 14 days.
- Fix targets: for actively exploited issues, a mitigation within 72 hours and a
  fix within 7 days; otherwise 14 days Critical, 30 days High, 90 days Medium, and
  the next regular release Low. These are targets, not guarantees.

## Supported versions

Security fixes ship in the latest ReARM release only. ReARM Pro instances are
upgraded by Reliza; ReARM CE users should upgrade to the latest release, which is free.

## Disclosure

Every published ReARM release has a Transparency Exchange Identifier (TEI). Its
VEX, which states for each vulnerability whether the release is affected or
fixed, is available through that TEI over the Transparency Exchange API (TEA),
together with the release's SBOMs. This is the primary, machine-readable source
for the security status of a release. The rearm CLI resolves a TEI and downloads
what it lists:

- `rearm tea discovery --tei <TEI>` resolves the TEI to the release;
- `rearm tea full_tea_flow --tei <TEI>` lists the release's artifacts, the VEX
  and SBOMs among them, with their download URLs;
- `rearm tea machine download` downloads an artifact.

For a fixed vulnerability we also publish a GitHub security advisory (with a CVE
where applicable), release notes and a news post on rearmhq.com. We disclose once
the fix is out or 90 days after the report, whichever comes first, on a date agreed
with the reporter.

## Safe harbor

We will not pursue legal action for good-faith research that follows this policy:
test on your own ReARM CE installation where possible, use only your own accounts
on demo.rearmhq.com, do not access others' data, and do not run denial-of-service
or automated scanning against Reliza-hosted services.

## Out of scope

Third-party issues that do not affect ReARM (report them upstream), self-hosted
instances run by others, findings without security impact, social engineering,
physical attacks and denial of service.
