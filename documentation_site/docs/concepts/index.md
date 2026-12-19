# Concepts

## ReARM
ReARM is an abbreviation for "Reliza's Artifact and Release Management". It is a DevSecOps and Supply Chain Security tool to organize product releases with their metadata, including various Bills of Materials (xBOMs). 

ReARM allows organizations to maintain compliance within the various regulatory frameworks, among them:
- European [CRA regulations](https://eur-lex.europa.eu/eli/reg/2024/2847/oj), [BSI TR-03183](https://www.bsi.bund.de/EN/Themen/Unternehmen-und-Organisationen/Standards-und-Zertifizierung/Technische-Richtlinien/TR-nach-Thema-sortiert/tr03183/tr-03183.html), implied use of xBOMs in [NIS2 Directive](https://eur-lex.europa.eu/eli/dir/2022/2555/oj/eng) and [DORA](https://eur-lex.europa.eu/eli/reg/2022/2554/oj/eng)
- US executive order [14028](https://www.federalregister.gov/documents/2021/05/17/2021-10460/improving-the-nations-cybersecurity)
- US Army [Memorandum](https://federalnewsnetwork.com/wp-content/uploads/2024/09/081624_Army_SBOM_Memo.pdf) on SBOMs
- US executive order [14144](https://www.federalregister.gov/documents/2025/01/17/2025-01470/strengthening-and-promoting-innovation-in-the-nations-cybersecurity) (later [amended](https://rearmhq.com/blog/sbom-remains-attestations-out-amending-executive-order-14144))
- Section 524B of the US [FD&C Act](https://www.govinfo.gov/content/pkg/COMPS-973/pdf/COMPS-973.pdf)
- Reserve Bank of India (RBI) and the Securities and Exchange Board of India (SEBI) Cybersecurity and Cyber Resilience Framework SBOM [requirements](https://www.sebi.gov.in/legal/circulars/aug-2024/cybersecurity-and-cyber-resilience-framework-cscrf-for-sebi-regulated-entities-res-_85964.html) with [faq](https://www.sebi.gov.in/sebi_data/faqfiles/jun-2025/1749647139924.pdf)

## Component
Component refers to software or hardware that is being developed or used by an organization and in case of software usually maps to a version control system (VCS) repository (i.e., this could be a Git repository). In other words, if you are working on a software which has its own Version Control repository or is a component in a Monorepo - that would be a Component.

Developers and Engineers usually think in terms of Components when discussing what they are currently working on.

A component can also hold documents instead of software, such as a system model or a threat model: see [Threat Models and System Models](../workflows/threat-models#document-components) (ReARM Pro).

## Branch
Branch is a part of the *Component* and, for software, usually has same meaning as a branch in a version control system branch (i.e., Git).

Usually branches are divided into *Base* branch (main), *Feature* branches (short-term) and *Release* branches (long-term). In practical sense, *Feature* branches, usually have different naming and versioning conventions, i.e. they can be named after tasks like *feature/ticket-2*. Some systems also include *Develop* and *Hotfix* branches.

There are 3 well-known work organization systems that deal with branching:

- [Trunk-Based Development or TBD](https://trunkbaseddevelopment.com/)
- [GitHub Flow](https://githubflow.github.io/)
- [GitFlow](https://nvie.com/posts/a-successful-git-branching-model/)

While all of the above are supported by ReARM, we at Reliza recommend using Trunk-Based Development where possible.

## Product
Product is a customer-facing, operational piece of software or hardware. This is what customer buys. Products are not mapped directly to a version control repository, but rather through their Components. Products may themselves be components of other Products.

Customers, Project Managers and Product Marketing teams usually think in terms of Products when describing software or hardware produced by organization.

Using Product-Component relationships helps communication between Development, Ops and Product Marketing teams.

## Feature Set
Feature Set is a part of a *Product*. It is understood as specific set of functionality as to be delivered to the customer. A *Feature Set* for a *Product* is similar to what a *Branch* is for a *Component*.

## Deliverable
Deliverable may be a binary resource, container image, a collection of directories and/or files or a piece of hardware.
ReARM supports Deliverable types as per CycloneDX specification of *Component Type* resource - currently using [CycloneDX schema v1.6](https://github.com/CycloneDX/specification/blob/master/schema/bom-1.6.schema.json).

We assume that 2 software Deliverables are equal if they are of the same type and their known digests (such as sha256 or sha512) are equal.

## Artifact
Artifact is a Metadata document that describes specific release. Here are the types currently supported by ReARM:

- BOM
- Attestation
- VDR
- VEX
- User Documentation
- Development Documentation
- Project Documentation
- Marketing Documentation
- Test Report
- SARIF file
- Build Metadata Document
- Certification
- Formulation
- License
- Release Notes
- Security Text File
- Thread Model
- Signature
- Signed Payload
- Public Key
- X509 Certificate
- PGP Certificate
- Other

## Issuer Class

When a VEX (Vulnerability Exploitability eXchange) document or a SAFETY_CONTEXT document (declared safety integrity levels) is imported, ReARM classifies the issuer's relationship to the receiving org. This drives the default trust gate (whether a statement or level auto-applies or is staged for review). See [Importing VEX](../workflows/importing-vex) and [Safety Context](../workflows/safety-context) for the workflows.

| Issuer class | Meaning | Examples |
|---|---|---|
| **SELF** | Your org's own assertion about your own software | VEX or safety statement bound to one of your releases, your own SCE, or an outbound deliverable you ship |
| **VENDOR** | Vendor-supplied VEX or safety statement bundled with software you consume | A VEX file your supplier shipped alongside their deliverable |
| **THIRD_PARTY** | Standalone VEX or safety statement from an external party not tied to a delivery | A research org's VEX about a CVE in some library (choose it with the issuer override) |

The default comes from where the document is attached: Self for the release, its source code entry or an outbound deliverable (one the release ships); Vendor for any other deliverable, such as an inbound deliverable (something the release received). Third party is never derived; it is only chosen with the issuer override. An override to a less trusted class always applies; one to a more trusted class needs Finding Analysis write at the import scope, otherwise the upload's own class is used. See [Importing VEX: Issuer class](../workflows/importing-vex#issuer-class) and [Safety Context: Uploading](../workflows/safety-context#uploading).

## Source Code Entry
Source Code Entry is a pointer to a specific commit or revision in a version control system. Unlike commit in a distributed VCS, Source Code Entry also points to a specific VCS repository to ensure auditability.

## Release
Release may belong to a Component or a Product.

In the case of a Component Release, Release points to a specific Source Code Entry and may have several Deliverables.

In the case of a Product Release, Release would only have components (other Releases). It may have its own Deliverables, in example this could be a tarball containing Deliverables of parent releases.

## Instance
Instance is a medium which runs software built by organization (Components or Products). This could be a VM, a set of VMs, a Kubernetes cluster, a PaaS solution - literally anything that is configured to run software. Instance is defined by its URI.

In ReARM Pro, an Instance is also the unit ReARM tracks deployments against: it records which [Feature Set](#feature-set) and releases are targeted per namespace, and the in-cluster `rearm-cd` agent can reconcile the running deployment to match. See the [DevOps workflow](../workflows/devops).

## Cluster
Cluster is a set of instances. In example, Kubernetes may be considered a cluster with Instances running inside its namespaces. A Cluster lets ReARM Pro manage feature-set deploys and secrets across the instances it contains.

## Agent
An Agent is an autonomous worker — typically an AI coding agent such as Claude Code, Cursor, Aider, or a custom runtime — that acts against ReARM under its own identity, distinct from human users. An Agent is described by its name, model, and vendor, and authenticates with a FREEFORM API key carrying the `AGENT` permission function. Work an Agent performs is attributed back to it: commits it authors carry a `ReARM-Agent` trailer, and ReARM records every [Session](#session) the Agent runs — giving a full audit trail of which agent (and model) did what. Agents are available in **both ReARM Community Edition and ReARM Pro**; policy-based gating of agent behaviour is a ReARM Pro addition. See the [agentic workflow](../workflows/agentic).

## Session
A Session (Agent Session) is a bounded unit of work an [Agent](#agent) opens when it starts a task and closes when the work is done. It carries a client-supplied session id, the agent identity and model, any artifacts the agent attaches (for example orientation and final reports), and — in ReARM Pro — the verdicts of any agent policies evaluated against it. Commits made during the Session carry a `ReARM-Agentic-Session` trailer that links them back to it, so a release can be traced to the exact session — and agent — that produced it. The Session's whole lifecycle (open, blocked, artifacts, policy verdicts, close) is captured in the audit trail.

## Sub-agent
A Sub-agent is an [Agent](#agent) spawned by a root Agent to handle part of a task — for example a coding agent that delegates focused subtasks to specialized helper agents. A Sub-agent is registered under its root: it inherits the root's API key and is appended to the root's sub-agents list, and it **does not own its own [Session](#session)**. Instead, its work contributes to the root Agent's Session, so attribution rolls up to the root. This mirrors how agentic runtimes spawn child agents within a single task while keeping one coherent, auditable session.

## Evidence Store
A Supply-Chain Evidence Store is a system of record that collects, stores, versions, verifies, and traces all digital artefacts required to prove the integrity, safety, and compliance of software, firmware, and hardware throughout their lifecycle.

This includes SBOMs, HBOMs, FBOMs, VEX, BOV, SARIF, attestations, build metadata, and OCI artefacts (all cryptographically linked, diffable, and retained for regulatory and audit-readiness, e.g., EU CRA 10-year and longer retention requirement).

The system provides traceability from sources to build, component, component release, product, product release, deployment and then decomission across multi-tier suppliers, and supports sharing with customers, auditors, and regulators through manual export and sharing and/or controlled transparency APIs.

## SBOM Profile
An SBOM Profile is a named recipe of an aggregated SBOM (dependency depth, structure, sources, excluded coverage, support and internal metadata), defined at the organization, a perspective or a component scope; a lower scope overrides a higher one by defining the same name. It carries no visibility: TEA publishing settings and package settings name SBOM profiles, and decide where what they produce goes. See [SBOM profiles](../tea/#sbom-profiles).

## TEA Publishing Settings
TEA Publishing Settings say whether, how and to whom a scope's releases are published on the Transparency Exchange API, and which SBOM profiles are published, one aggregated SBOM each. They own visibility, TEI, the product cascade and the ride-along artifacts. See [TEA publishing settings](../tea/#tea-publishing-settings).

## Regulatory Package and Submission
A Regulatory Package is what ReARM assembles for one regulator from one release: a package kind (`FDA_PREMARKET` today) lists its parts, and package settings at a scope say how each part is produced. A Submission is the immutable, versioned record of one assembly of a package for one release, and it is never public. ReARM Pro only. See [Regulatory Packages and Submissions](../workflows/regulatory-packages).

## Changelog

Changelog is a date-range comparison that shows what changed across one or more components between two points in time. It covers three types of changes: Code, SBOM dependencies, and Security Findings.

### Aggregation Modes

Changelogs support two aggregation modes, selectable per view:

- **NONE** — per-release breakdown. Each release in the date range is shown individually with its own changes. This is useful for auditing exactly what changed and when.
- **AGGREGATED** — summary view. All changes across the date range are collapsed into a single diff, eliminating intermediate noise. A dependency added then removed within the same period does not appear as a net change. Applies to Code, SBOM, and Finding changes.

### Code Changelog

Shows Git commits associated with releases in the selected period. In NONE mode, commits are listed per release. In AGGREGATED mode, commits are grouped by branch (or by component for Products).

### SBOM Changelog

Tracks changes to SBOM dependencies (by package URL / purl) across the period.

- **Added** — packages that are net-new across the period
- **Removed** — packages no longer present by the end of the period
- **Redistributed** *(AGGREGATED only)* — packages moved between components; present in the organization but added in one component while removed from another
- **Transient** *(AGGREGATED only)* — packages that appeared and disappeared within the same component during the period without leaving a net trace

### Finding Changelog

Tracks security findings (vulnerabilities, policy violations, weaknesses) across the period.

**Component-level** (3 categories):
- **New** — findings first detected in this component during the period
- **Still Present** — findings that pre-date the period and remain unresolved
- **Resolved** — findings that existed before and are no longer detected

**Organization-level** (4 categories, across all components):
- **New** — first occurrence of this finding across the entire organization
- **Partially Resolved** — resolved in some components but still present in others
- **Inherited Technical Debt** — pre-existed throughout the entire period in the components being compared; unresolved carry-over
- **Fully Resolved** — eliminated across all affected components, not present in any latest release

A **Net Change** metric is shown for both levels: new findings minus resolved findings for the period.