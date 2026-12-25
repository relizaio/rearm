# CISA KEV

::: tip Available in both ReARM Community Edition and ReARM Pro
KEV notifications are ReARM Pro only; see [What ReARM does with it](#what-rearm-does-with-it).
:::

ReARM reads the CISA [Known Exploited Vulnerabilities](https://www.cisa.gov/known-exploited-vulnerabilities-catalog)
(KEV) catalog to mark findings whose vulnerability is known to be exploited.

## What is called

The ReARM backend downloads the public catalog feed:

- `https://www.cisa.gov/sites/default/files/feeds/known_exploited_vulnerabilities.json`;
- when that fails (an error, an unreadable answer or an empty catalog), CISA's own mirror of the same
  feed on GitHub:
  `https://raw.githubusercontent.com/cisagov/kev-data/refs/heads/develop/known_exploited_vulnerabilities.json`.

Rate limiting (HTTP 429) and server errors (5xx) are retried a few times with backoff before the
mirror is tried. When both fail, that sync is skipped and the KEV data already stored
is kept.

## When

Once a day: the first sync runs 2 minutes after the backend starts, and the next one 24 hours after
the previous one finished. Enabling the source for an organization also starts a sync for it at
once. The feed is downloaded once per sync, however many organizations have the source enabled.

## What data leaves ReARM

Nothing of your data. The request is a plain HTTP GET with no credential, sent with the
User-Agent `ReARM-KEV-Sync/1.0 (+https://reliza.io)`. The answer is the public catalog.

## What ReARM does with it

Each catalog entry (CVE id, vendor, product, dates, required action, known ransomware use, notes,
CWEs) is stored for every organization that has the source enabled, and findings with that CVE are
marked known exploited. On ReARM Pro, a CVE newly added to the catalog that affects one of your
vulnerability records raises a notification event; see
[KEV notifications](../configure/notifications#kev-known-exploited-vulnerabilities-notifications).

## Configure or disable

CISA KEV is enabled by default for every organization. An organization administrator turns it off
or on in **Organization Settings -> Integrations**, on the **CISA KEV** card. Turning it off stops
the sync for the organization; the KEV data already synchronized is kept, and the findings it lists
stay known exploited. Findings that Dependency-Track 5 reports as known exploited are
[still marked](./dtrack#known-exploited-marks).

While CISA KEV is off, a regulatory package's readiness check (ReARM Pro) needs the
[VulnCheck KEV](./vulncheckKev) catalog enabled and synchronized instead.
