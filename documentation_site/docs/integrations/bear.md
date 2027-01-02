
# Reliza BEAR

ReARM supports integration with Reliza's [BEAR](https://github.com/relizaio/bear) project for BOM enrichment.

BEAR is used to enrich SBOMs/xBOMs with the following elements, if not present already:
- Supplier
- License
- Copyright string

This is particular useful for the [License Compliance workflow](../workflows/license-compliance) and to achieve regulatory compliance, such as [NTIA minimum elements](https://worklifenotes.com/2025/04/30/practical-guide-to-ntia-compliant-sbom/).

BEAR is offered as a SaaS service by Reliza for ReARM Pro users, included in the subscription, but can also be self-hosted for ReARM CE users.

## Pre-requisites
You need to have a running instance of BEAR.

## BEAR Part
Configure API token as described in the [BEAR documentation](https://github.com/relizaio/bear/tree/main/backend#3-generate-api-key-hash).

## ReARM Part
1. In ReARM, open Organization Settings from the menu on the left.
2. In the Integrations section, click on "Add BEAR Integration" button.
3. Enter your BEAR URI (if you are a ReARM Pro user, this will be provided to you by Reliza).
4. Enter your BEAR API Key (if you are a ReARM Pro user, this will be provided to you by Reliza).
5. Optionally, configure skip patterns - these are patterns to match on your organization internal components for which you would like to avoid BEAR enrichment (such components will not be sent to BEAR service for enrichment). Enter them now: enrichment begins with the connection, also for SBOMs that are stored already. For an npm scope enter both spellings, `@acme/` and `%40acme/`.
6. Click `Submit` - your BEAR integration is now configured.

Afterwards the skip patterns are edited under `Package exclusions`, on the Dependency-Track card of the same page, see [Entries by package URL](/integrations/dtrack#entries-by-package-url). Changing the address or the key of the integration leaves them as they are. Deleting the integration removes them.

## ReARM CLI Part
The ReARM CLI enriches a BOM file with BEAR before you upload it: `rearm bomutils enrich`,
`enrichsupplier` and `enrichlicense`. Since ReARM CLI 26.11.13 these commands need the BEAR URI,
from `--bearUri` or the environment variable `REARM_BEARURI`; there is no default instance. The API
key goes in `--bearApiKey` or `REARM_BEARAPIKEY`. See [BEAR enrichment](./rearmcli#bear-enrichment).
