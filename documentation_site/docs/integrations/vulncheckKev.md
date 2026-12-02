# VulnCheck KEV

::: tip Available in both ReARM Community Edition and ReARM Pro
KEV notifications are ReARM Pro only; see [CISA KEV](./cisaKev#what-rearm-does-with-it).
:::

ReARM can read the [VulnCheck](https://vulncheck.com) Known Exploited Vulnerabilities catalog, a
larger KEV catalog than CISA's, as a second KEV source next to [CISA KEV](./cisaKev). It is off
until an organization administrator sets a VulnCheck API token.

## What is called

The ReARM backend reads `https://api.vulncheck.com/v3/index/vulncheck-kev`, page by page (1000
entries per page), with the organization's token as an `Authorization: Bearer` header. If a page
fetch fails, nothing from that sync is applied, and the KEV data already stored is kept. Reading
stops at an empty page or after 50 pages.

## When

Once a day, with the CISA KEV sync (see [CISA KEV](./cisaKev#when)), and right away when a token
is set. Organizations that set the same token share one download per sync.

## What data leaves ReARM

The VulnCheck API token, and the page number and page size in the query. Nothing of your releases,
components or findings is sent.

## Configure or disable

1. Get a free API token at [vulncheck.com](https://vulncheck.com).
2. In ReARM, open **Organization Settings -> Integrations** and choose the **VulnCheck KEV** card.
3. Paste the token and click **Submit**. The token is stored encrypted, and the first sync starts
   in the background.

The pencil icon on the card replaces the token. The delete icon removes it: VulnCheck is then no
longer called for the organization. Both need an organization administrator.
