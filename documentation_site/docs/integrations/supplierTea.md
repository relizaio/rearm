# Supplier TEA Servers

::: warning ReARM Pro only
:::

With [Supplier Intake over TEA](../workflows/supplier-intake), ReARM reads what your suppliers
publish on their Transparency Exchange API (TEA) servers. This page lists what leaves your
installation; the feature itself is described on that page.

## What is called

The TEA server root of each upstream source an organization administrator adds, and the hosts its
answers point at: redirects, and documents the server names by an address of its own. Ingesting one
release by its TEI also reads `https://<TEI domain>/.well-known/tea` of the domain the TEI names. The requests
are made by the rebom pod, which runs the ReARM CLI's [TEA machine mode](./rearmcli#tea-machine-mode-and-oolong).
The ReARM backend never connects to a TEA server.

## When

- a probe, when a source is saved with a new root or a new credential, or when **Probe** is clicked;
- a sync of each followed product or component, on the source's sync interval (1440 minutes by
  default), or when **Sync now** is clicked;
- an ingest or a **Refresh** of one release by its TEI.

A source with no active follow is not synced.

## What data leaves ReARM

TEA read requests: the uuids of the products, components, releases and collections being read, and
the TEI being resolved. When the source has a credential, a bearer token, or for an API key the key
id and secret at the server's token endpoint, is sent only to addresses under the source's root; see
[Where the credential is sent](../workflows/supplier-intake#where-the-credential-is-sent). Nothing
else of your organization is sent.

## Configure or disable

Sources are added, changed and archived in **Organization Settings -> Upstream Sources**; see
[Supplier Intake over TEA](../workflows/supplier-intake). Archiving a source, or unfollowing what it
follows, stops the calls to it.

Which addresses the rebom pod may reach is set by the egress policy of the Helm chart; see
[Egress Policy of the rebom Pod](../installation/rebom-egress).
