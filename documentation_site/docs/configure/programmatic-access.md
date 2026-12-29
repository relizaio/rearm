---
sidebarDepth: 2
---

# Programmatic Access

::: tip Available in both ReARM Community Edition and ReARM Pro
Programmatic access (API keys, access tokens, CLI browser login and federated identity) is part of
the shared ReARM codebase and works on both **ReARM CE** and **ReARM Pro**. The differences are in
what a permission can point at, see [Edition differences](#edition-differences).
:::

ReARM has always authenticated machine callers with an **API key id and secret**. That still
works everywhere it used to. This page covers what is new alongside it:

- **[Personal keys and key management](#managing-keys-in-the-ui)**: a reworked Programmatic
  Access area, personal (user) keys, and Free Form keys that members can request.
- **[Access tokens](#access-tokens)**: trade the key secret once for a short-lived bearer token
  instead of sending the secret on every call.
- **[Two secrets per key](#secrets-rotation-expiry-and-the-kill-switch)**: rotate a secret with no
  downtime, give each secret an expiry, and deactivate a key as a kill switch.
- **[Keys without a secret](#keys-without-a-secret)**: create a key id first, then bind it to a
  federated trust rule or mint its secret later, from the UI or with `rearm apikey mint`.
- **[CLI browser login](#signing-the-cli-in-from-your-browser)**: sign the CLI in from your
  browser (device authorization), with no secret to copy or store, and bound how long such a
  session may last.
- **[GitHub Actions without a secret](#github-actions-without-a-secret)**: let a workflow
  authenticate with the identity token GitHub issues to the job, so CI holds no key at all.
- **[External keys (TEA)](#external-keys-tea)** - hand a party outside your organization a key
  that reads what you published on the Transparency Exchange API, and nothing else: no write, no
  download, no regulatory submission (ReARM Pro).

## Edition differences

Everything on this page behaves the same on both editions, except for the objects a permission can
point at, the answer to a refused federated exchange, and external keys, regulatory submissions and
the number of SBOM profiles a TEA publishing settings row may name, which differ by edition:

| Where | ReARM Pro | ReARM CE |
|---|---|---|
| Permissions on Free Form and personal keys, and on the key a CLI login creates | Per-perspective permissions, instance and cluster permissions, and the DevOps Read / DevOps Write functions | Not offered: CE has no perspectives, instances or clusters to grant on, and does not show the DevOps functions |
| Federated trust rules, extra static permissions | Scopes `Component / Product`, `Perspective` and `Instance / Cluster` | `Instance / Cluster` is hidden. `Perspective` is listed, but there is nothing to select in it, because CE has no perspectives |
| Creating a component into a perspective (`perspective` input, `--perspective`) | Supported | Not applicable: CE has no perspectives |
| A federated exchange that no trust rule admits (an unknown issuer, an identity token that does not verify, no rule matching the identity) | One answer, `invalid_grant` `assertion not accepted: ...`; the cause is in the server log | The answer names the cause, for example `no trust rule matches this identity` |
| External keys (the **External Keys** tab and the TEA token endpoint) | Supported | Supported, with grants on the organization, products and components (CE has no perspectives; a perspective grant is refused) |
| Customers (the **Customers** tab: groups of external keys with TEA grants) | Supported | Supported, with grants on the organization, products and components (CE has no perspectives; a perspective grant is refused) |
| SBOM profiles and TEA publishing (the programmatic reads `sbomProfilesProgrammatic` and `sbomProfileEffectiveProgrammatic`, the publish preview `releaseTeaPublicationViewProgrammatic`, and the publish, re-publish and hide operations; no programmatic operation reads or writes TEA publishing settings) | Organization, perspective and component scope; a TEA publishing settings row names up to 10 SBOM profiles | Organization and component scope (CE has no perspectives), the one SBOM profile `default`, and a TEA publishing settings row names exactly one SBOM profile |
| Regulatory submissions (the programmatic reads `submissionsOfReleaseProgrammatic`, `submissionsOfComponentProgrammatic`, `submissionProgrammatic`, `submissionVersionProgrammatic`, and the part downloads) | Supported for FREEFORM and USER keys with read access; no key can act on a draft or a submission | Not offered: on CE these reads answer an empty list (by release or by component) or nothing (by submission), there is no part to download, and no key can act on any edition |

## Managing keys in the UI

Keys for an organization live under **Organization Settings -> Programmatic Access**, which only
organization administrators see. It is split into these tabs:

| Tab | What it holds |
|---|---|
| **Free Form Keys** | Organization keys whose permissions you compose yourself. Used by CI, integrations and agents. **Key Requests**, requests from members for a Free Form key, sit at the top of this tab when there are any. |
| **API Key Groups** | Groups of Free Form keys that share one set of permissions; a key holds its own permissions plus those of every active group it belongs to. |
| **User Keys** | Personal keys belonging to members of the organization. |
| **Scoped Keys** | Keys bound to one object (component, instance, cluster, organization-wide and approval keys), carrying that object's access. |
| **Federated Identities** | Trust rules that let CI authenticate with its own identity token instead of a stored secret, plus the per-repository identities those rules have created. See [GitHub Actions without a secret](#github-actions-without-a-secret). |
| **External Keys** | Keys for parties outside the organization, which read what the organization published on TEA and nothing else: they hold no write authority, reach no download and never see a regulatory submission. See [External keys (TEA)](#external-keys-tea). |
| **Customers** | Groups of external keys, one per outside party, whose TEA grants every key in the group reads. See [Customers](#customers). |

Your own keys are on your profile, in the **API Keys** tab under **Your API Keys**. From there you
can **Create key** for yourself, or **Request a Free Form key** if you need one an administrator has
to grant.

::: tip A personal key never holds more than its owner
Whatever is set on a personal key, by its owner or by an administrator, is stored **reduced to
what the owner holds** in the organization at that moment, and every call is checked against the
owner's permissions again. A personal key cannot be a way to act above the person it belongs to.
:::

::: tip The secret is shown once
Whenever a secret is generated, the plaintext value is displayed **only at that moment**. Copy it
into your secret store immediately: ReARM stores only a hash and cannot show it again.
:::

### Creating a Free Form key

On the **Free Form Keys** tab, click **Create Free Form Key** (the plus icon under the table). This
creates the **key id only, with no secret**. ReARM then offers to **Generate secret** right away;
choose **Later** to leave the key without one (see [Keys without a secret](#keys-without-a-secret)).
Set what the key may do with **Set Permissions For Key** in its **Manage** column.

A personal key made with **Create key** on your profile also starts with no secret and **no
permissions**: it is refused everywhere until you set its permissions from the **Manage** column,
and it needs a secret (or a [CLI login](#signing-the-cli-in-from-your-browser)) to be used.

### Key requests and holders

A member with write access in the organization can **Request a Free Form key** from their profile,
with a purpose and the permissions they propose. The request appears under **Key Requests** for the
administrators, who can **Review / Edit Permissions**, then **Approve** or **Deny** it (a denial
takes an optional reason, which the requester sees).

- An approved key becomes **active, still without a secret**. The requester is its **holder**, and
  only the holder can generate or regenerate its secrets: administrators do not see them.
- Administrators keep the other controls of a held key (permissions, retiring or deleting a secret,
  deactivating the key), and can reassign the holder, or clear it, with the **Holder (who mints the
  secrets)** icon. A new holder must be a member of the organization.
- On a key without a holder, secrets can be minted by anyone with write access on the
  organization; in the UI that happens on the Programmatic Access tab, which administrators see.
  On a personal key, only its owner mints secrets, administrators included.

## Access tokens

Rather than sending the key id and secret on every request, exchange them **once** for a
short-lived bearer token and use that token for subsequent calls. The secret then travels over the
wire a single time per hour instead of on every call.

Exchange the key for a token with the OAuth 2.0 `client_credentials` grant. The key id and secret
go in as HTTP Basic credentials:

```bash
curl -s -u "$REARM_APIKEYID:$REARM_APIKEY" \
  -X POST "$REARM_URI/api/programmatic/token" \
  -d "grant_type=client_credentials"
```

```json
{
  "access_token": "eyJhbGciOi...",
  "token_type": "Bearer",
  "expires_in": 3600
}
```

Then call the programmatic API with the token:

```bash
curl -s "$REARM_URI/api/programmatic/graphql" \
  -H "Authorization: Bearer $ACCESS_TOKEN" \
  -H 'Content-Type: application/json' \
  -d '{"query":"query { organizations { uuid name } }"}'
```

Things worth knowing:

- **Tokens last one hour** (`expires_in` is `3600`). Exchange again when the token expires; there
  is no refresh for the `client_credentials` grant.
- **A token is bound to the secret it came from.** Retiring or deactivating that secret
  invalidates its outstanding tokens immediately — you do not have to wait for the hour to run
  out.
- The key id and secret may also be sent as `client_id` and `client_secret` form parameters if
  HTTP Basic is awkward for your client.
- The token carries exactly the key's permissions. It is not an elevation of any kind.
- A programmatic call with **no credential at all** is answered `401` with a
  `WWW-Authenticate: Bearer` challenge, as is a call with an invalid or expired token. Artifact and
  signature downloads are served `Cache-Control: private, no-store`, so nothing access-controlled
  lands in a shared cache.

## External keys (TEA)

An **external key** is a key you hand to a party outside your organization, for example a
customer or an auditor that consumes your SBOMs, so that it can read what the organization
published on the [Transparency Exchange API](../tea/) (TEA). It authenticates at the TEA token
endpoint of your organization and nowhere else:

- it reaches no programmatic GraphQL API, no artifact or signature download and no CLI command
  that talks to the ReARM API, and it backs no browser login of the CLI: the programmatic token
  endpoint answers `invalid_client` for it, exactly as for an unknown key. The CLI's `rearm tea`
  commands read TEA and take it through variables of their own, see
  [Reading with the ReARM CLI](../tea/#reading-with-the-rearm-cli);
- it reads only what its grants cover, and only objects the organization published on TEA;
- the TEA endpoints accept tokens of external keys only, so no other key reaches TEA either.

::: tip Both editions
External keys work on ReARM Pro and ReARM Community Edition. On Community Edition a key's grants name the organization, products and components, since CE has no perspectives.
:::

### Creating an external key

Organization administrators manage external keys under **Organization Settings -> Programmatic
Access -> External Keys**:

1. **Create** a key with the plus icon. Give the **holder**, the name of the outside party (up to
   200 characters), and optional notes. The key id is created with no secret. If the
   organization has no TEA id yet, creating its first external key mints it.
2. **Set grants** from the Manage column. Grants are read-only: pick the whole organization, or
   the perspectives (ReARM Pro), products and components the party may read. A product grant
   covers the product and its components. There are no functions or approvals to choose: every
   grant is stored as read-only with the TEA Read function. A key with no grant reads nothing.
3. **Add a secret** in the Secrets column. The secret is shown once. Minting a secret of an
   external key takes an organization administrator, since the secret leaves the organization.
   Any member with write access on the organization can cut an outside party off (deactivate the
   key, retire or delete a secret, shorten an expiry); only an organization administrator can
   restore or extend access (re-activate the key, re-enable a secret, clear or extend an expiry,
   mint a secret).
4. Hand the **key id** (the API ID in the IDs column) and the secret to the party, together with
   the token URL shown at the top of the tab. A key reads nothing, and gets no token, while the
   organization is not served on TEA: see [Serving modes](../tea/#serving-modes).

The key id has the form `EXTERNAL__<organization TEA id>__ord__<key order>`. Rotation, secret
expiry, deactivation and deletion work as for every other key: see
[Rotating without downtime](#rotating-without-downtime).

External keys are managed in the External Keys tab only. They cannot be declared in a key file,
and the programmatic key listing (`rearm apikey list`, the Terraform provider) never shows them,
whatever the calling key's permissions.

### Exchanging an external key for a token

The token endpoint sits on the organization's TEA API base, which is
`<your ReARM URL>/tea/<organization TEA id>`, or `https://<domain>/tea` when the organization is
served on a [custom domain](../tea/#custom-domains-rearm-pro) (ReARM Pro):

```bash
curl -s -u "$KEY_ID:$KEY_SECRET" \
  -X POST "$API_BASE/v1.0.0/token" \
  -d "grant_type=client_credentials"
```

```json
{
  "access_token": "eyJhbGciOi...",
  "token_type": "Bearer",
  "expires_in": 3600
}
```

The endpoint takes the OAuth 2.0 `client_credentials` grant and nothing else. The credentials go
in one of two ways, never both in one request:

- **HTTP Basic.** Per RFC 6749 section 2.3.1, the key id and the secret are each
  `application/x-www-form-urlencoded` encoded, then joined with a colon and Base64 encoded. ReARM
  key ids and secrets contain no character that this encoding changes, so `curl -u` sends the
  right header; a client that applies the encoding is accepted as well.
- **Form fields** `client_id` and `client_secret` in the request body.

| Status | Answer | When |
|---|---|---|
| `200` | `access_token`, `token_type` `Bearer`, `expires_in` `3600` | The key and secret match. `expires_in` is lower when the secret expires within the hour. |
| `400` | `{"error": "unsupported_grant_type"}` | Any grant other than `client_credentials`. There are no refresh tokens. |
| `400` | `{"error": "invalid_request"}` | `grant_type` is missing, a token-request parameter (`grant_type`, `client_id`, `client_secret`, `device_code`, `refresh_token`, `assertion`) is sent in the URL query string or more than once, or the credentials are sent both as Basic and as form fields. |
| `401` | `{"error": "invalid_client"}` with `WWW-Authenticate: Basic realm="tea"` | No credentials, malformed credentials, an unknown key, a wrong or expired secret, a deactivated key, or a key of another organization. |
| `404` | `{"error": "OBJECT_UNKNOWN"}` | The organization TEA id in the path is unknown or archived, or the organization is not served there (see [Serving modes](../tea/#serving-modes)). |

The token lasts one hour and is bound to the secret it came from: retiring, regenerating or
deleting that secret, or deactivating the key, ends it at once. Exchange the key again when the
token expires, and send the token as `Authorization: Bearer <token>` on TEA requests.

### What the outside party sees

- An object whose TEA publishing settings are **PUBLIC** is served to every caller; a token sent
  along is ignored. Visibility is a setting of the TEA publishing settings a component resolves to,
  never of an SBOM profile.
- A **PRIVATE** object requested with no token is answered `401` with the challenge
  `WWW-Authenticate: Bearer realm="tea"`.
- An invalid, expired or revoked token is answered `401` with `error="invalid_token"` in the
  challenge: exchange the key again and retry once.
- With a valid token, a PRIVATE object is served when the key's grants cover it. Anything the key
  may not read is answered `404` with `{"error": "OBJECT_UNKNOWN"}`, exactly as an object that does
  not exist or is not published, so the party cannot tell the two apart.
- A listing shows the public objects, plus the private objects the key covers.

The TEA endpoints that apply these rules are documented on the [Transparency Exchange API](../tea/)
page.

### Customers

A customer is a group of external keys, usually all the keys of one outside party, with TEA
grants. Every key in the group reads what the customer's grants cover, on top of the key's own
grants: a key may belong to several customers, and its own grants still count. The grants are
read-only and TEA-only, like a key's, and they are read live on every TEA request, so a change
takes effect at the key's next request.

Customers are managed under **Organization Settings -> Programmatic Access -> Customers**, by
organization administrators. The tab creates a customer, picks its keys from the organization's
external keys, sets its grants, and deactivates or restores it. Deactivating a customer stops
every key in it from reading what the customer grants at the key's next request; the keys keep
their own grants. The **Customers** column of the **External Keys** tab names the active customers
holding each key, and sets them from the key's row.

- A customer's name holds at most 512 characters and its description at most 2048; neither may
  hold a control or format character.
- Membership never mixes: only external keys can join a customer, and a Free Form key cannot. An
  external key cannot join an API key group either.
- Names do mix: customers and API key groups share one set of names in the organization, inactive
  groups included, so a name used by either is refused for the other. Restore an inactive group
  rather than creating a new one under its name.

## Secrets: rotation, expiry and the kill switch

A Free Form or personal key holds **up to two secrets at once**, in slots `#1` and `#2`. Both work
until one is retired, regenerated, deleted or expires. The **Secrets** column of the key tables
shows each slot as `active`, `retired` or `expired`, with its created, last-used and expiry dates
behind the info icon, and the actions below.

| Action | What it does |
|---|---|
| **Add secret** / **Add second secret (rotation)** | Mints a secret in the free slot and shows it once. You can give it an expiry as you add it. Refused when both slots are taken. |
| **Regenerate** | Replaces the secret in that slot with a new one, shown once. The old value, and every access token exchanged with it, stop working immediately; the other slot is unaffected. |
| **Retire** / **Enable** | Retiring keeps the secret on file but refuses it, and the access tokens exchanged with it, until it is enabled again. |
| **Delete** | Removes the secret for good and frees its slot. The secret and every access token exchanged with it stop working. |
| **Expiry** | Sets, changes or clears when the secret stops working. It must be in the future. Access tokens exchanged with the secret end at that time at the latest. |

Retiring or deleting the **last active secret** leaves the key unable to authenticate with a
secret until a new one is added; ReARM warns before doing it.

### Rotating without downtime

1. On the key, choose **Add second secret (rotation)**. The new secret is shown once; capture it.
2. Roll the new secret out to whatever uses the key, while the old one still works.
3. Once everything is on the new secret, **Retire** the old one, and **Delete** it when you are
   sure nothing needs it.

### The kill switch

To cut a key off entirely, **Deactivate** it in the **Status** column. Every secret and every access
token of that key id are refused until it is activated again; nothing is deleted. When an
organization administrator deactivates a key, the key is marked **disabled by an admin**: its owner
or holder can no longer re-activate it, only an administrator can. **Delete** removes the key
outright: the key id, its secrets and every access token stop working, and this cannot be undone.

## Keys without a secret

A Free Form key created on the **Free Form Keys** tab, approved from a key request, or created by
applying an `API_KEYS` file with `rearm apikey apply` starts as a **key id with no secret**. It
cannot authenticate with a secret until one is minted, but it can still be used in two ways.

### Bound to a federated trust rule

A [federated trust rule](#set-up-the-trust-rule) whose grant is **Act as a Free Form key** binds
that key: a GitHub Actions job the rule admits exchanges its identity token for an access token
**of that key**, with the key's permissions and attribution. The key needs no secret for this:
ReARM counts a Free Form key as able to authenticate when it is active and has either a usable
secret or a usable trust rule bound to it.

- The bound key must be an **active Free Form key of the same organization** as the rule.
- When several rules match one identity, the key-bound rules take precedence over template rules,
  and they must all bind the same key.
- Deactivating the key stops the exchange; disabling, editing or deleting the rule invalidates the
  access tokens minted through it at once.

### Minting a secret later

- **In the UI**: **Add secret** on the key's row, see
  [Secrets](#secrets-rotation-expiry-and-the-kill-switch). On a held key only its holder can do it.
- **With the CLI**: `rearm apikey mint` mints a secret for a **declared** key and prints it once:

  ```bash
  rearm apikey mint <key> --slot 1            # mint slot 1 if it is empty
  rearm apikey mint <key> --slot 2 --rotate   # replace the secret slot 2 holds
  ```

  `<key>` is the key's declared name, its key id or its uuid; `--slot` is `1` (the default) or
  `2`. A slot that already holds a secret is left alone and no value comes back (the CLI notes
  this on stderr), unless `--rotate`, which replaces it so the old value stops working at once. The secret's expiry follows the key's
  `secretExpiresDays` setting (no expiry when it is not set).

  The command needs CLI 26.10.2 or later and a caller with the **Configuration Write** function. It
  is refused for a key that no `API_KEYS` file declares (an organization administrator can declare
  a key made by hand with **Declare as…** on its row), for a key that a person holds (its holder
  mints on the keys page), and for a key with more permissions than the caller.

## Signing the CLI in from your browser

The CLI can sign in through your browser, so there is no secret to copy onto the machine at all.
This is the OAuth 2.0 device authorization flow: the CLI asks ReARM for a login request, and you
approve it in a browser that is signed in to ReARM, on the same machine or on any other. Run
`rearm login` with **no key flags**:

```bash
rearm login -u https://rearm.example.com
```

The CLI prints a short code and a link, and tries to open the link in your browser:

```
Open this link in your browser and approve the sign-in:
  https://rearm.example.com/cli-login?user_code=WDJB-MJHT
Code: WDJB-MJHT
```

On a machine without a browser, open the link (or `/cli-login` on your ReARM, and type the code)
anywhere else. The request waits **10 minutes** for approval; after that, run `rearm login` again.

### Approving the request

Signed in to ReARM, you see the request and choose **what the CLI should act as**:

- **Create a personal key for this session**: a new personal key in the organization you pick,
  with the notes you give it (by default `CLI session on <host>`). You set **what it may do** on
  the approval form: an organization-wide level, functions, and per-object grants. The form only
  offers what you hold yourself, and whatever is sent is stored **reduced to your own
  permissions** in that organization; every call is checked against them again, so the session
  key can never exceed you. You must be a member of the organization. The key is deleted when the
  session ends.
- **Use one of my keys**: one of your active **personal keys**, or an active **Free Form key you
  hold**. The session acts with exactly that key's permissions.

Either way, approving a login never grants more than you already have. **Deny** refuses the
request, and the CLI reports that the sign-in was denied.

Before approving, check the request is the one you started. The page shows two groups of details
and labels them by how much to trust them:

- **Reported by the CLI**: host name, operating system, time zone and client version. The CLI
  sends these, so the requester controls them.
- **Observed by the server**: the address the request came from (the first address of
  `X-Forwarded-For` when a proxy sets it).

The approval form also has an optional **Session lifetime** in minutes, see below. Approve, and
the CLI is signed in: it prints the key it acts as, the organization, and when the session ends.

::: tip Signing in with a key still works
`rearm login -u <uri> -i <api-key-id> -k <api-key-secret>` behaves as before and writes the key to
the credentials file. The browser flow is what happens when you omit `--apikeyid`/`--apikey`; it is
an addition, not a replacement.
:::

### Session lifetime and refresh

- **No secret is stored.** The CLI receives a refresh token, delivered once and kept by ReARM only
  as a hash, and trades it for the usual **one-hour access tokens** as it needs them. A signed-in
  CLI keeps working between commands without you doing anything.
- **Sliding expiry.** Each refresh extends the session to **30 days** from that moment, but never
  past **90 days** after approval. A CLI used at least once a month stays signed in until the
  90 days are up.
- **Rotating refresh tokens.** Every refresh replaces the refresh token. The previous one is still
  honoured for **2 minutes** (a retry, or a crash before the new one was saved); presented after
  that, it means two holders, and ReARM revokes the session.
- **A hard end per key: `sessionMaxMinutes`.** A personal or Free Form key can bound the
  device-login sessions approved on it, from **1 to 129600 minutes** (90 days); empty means no
  bound beyond the 90-day cap. A session approved on such a key ends that many minutes after
  approval, refreshes included. Set it on the key's permissions dialog, in the **Device Login**
  tab (**Device-login session limit**); the key's owner or holder, or an organization
  administrator, can change it. A change applies to sessions approved afterwards, not to open
  ones. It does not affect the key's secrets, which are bounded by their own expiry.
- **The approver can shorten it.** The **Session lifetime** on the approval page may be shorter
  than the key's limit, never longer; for a new personal key, which has no limit, it can be 1 to
  129600 minutes. A session of 60 minutes or less gets one access token and no refresh token.
- **What else ends a session:** the key behind it being deactivated or deleted (a refresh then
  fails, and the kill switch refuses its access tokens), the session being revoked, or
  `rearm logout`.

### `rearm whoami` and `rearm logout`

Check what the CLI is currently acting as:

```bash
rearm whoami
```

For a browser login it prints the mode (`browser-login session`), the key id, the organization and,
when known, `sessionExpiresAt` and `sessionHardExpiry`. With an API key it prints the key id; in a
GitHub Actions job with `--auth github-oidc` it prints the identity the job acts as.

Sign out when you are done. This revokes the session on the server, deletes the key if it was
created for that session, and clears the session from the local credentials file:

```bash
rearm logout
```

The credentials file is `$HOME/.rearm.env` (or the file given with `--config`), written with
owner-only permissions. Treat it like any other credential: on a shared or throwaway machine, run
`rearm logout` when you are finished rather than leaving the session behind.

### Seeing and revoking sessions

- **Your own sessions**: your profile, **API Keys** tab, **CLI sessions**. Each row shows the host,
  system and time zone the CLI reported, the address the server saw, the key it acts as, the
  organization, when it signed in, was last used and expires, and its hard end (**Ends (key
  limit)**) when the key bounds it. **Revoke** signs that CLI out at once.
- **Sessions on a key** (organization administrators): in **Organization Settings -> Programmatic
  Access**, the **CLI sessions on this key** icon on a Free Form or User key lists the active
  sessions riding it, and can revoke them.

Revoking a session ends it immediately, together with its access tokens. A key that was created
for the session is deleted with it, unless another active session still uses it. The key a session
was created for shows up among the **User Keys**, like any other personal key.

## GitHub Actions without a secret

A GitHub Actions job can authenticate with the **identity token GitHub issues to the job itself**.
There is then no ReARM key and no secret stored in the repository at all — nothing to rotate and
nothing to leak. An organization administrator sets the trust up once, and every repository it
covers authenticates without further configuration.

### Set up the trust rule

In *Organization Settings → Programmatic Access → **Federated Identities***, add a **Trust Rule**.
A rule has two halves: who is trusted, and what they may do.

**Who is trusted.** The **Owner on the provider** — your GitHub organization or user — is required.
Narrow it from there:

| Field | Purpose |
|---|---|
| **Repositories** | Globs over the name or `owner/name`. Empty means every repository of the owner. |
| **Excluded repositories** | Carved back out of the above. |
| **Refs** | `main`, `release/*`, `refs/tags/v*`. A bare pattern matches both branches and tags. |
| **Environments** | Restrict to a GitHub deployment environment. |
| **Events** | Restrict to `push`, `release`, `workflow_dispatch` and so on. |
| **Subject globs** | Advanced: match the raw `sub` claim, e.g. `repo:myorg/*:environment:prod`. |
| **Expires** | Optional. After this time the rule stops matching. |

::: warning `*` spans separators
In repository and subject globs `*` matches across `/` and `:` too. That cuts both ways — write
inclusions no broader than you mean, and check that an exclusion really covers what you think.
:::

**What it may do.** Either a scope that is evaluated per token, or one fixed key:

- **Scope by repository** (the usual choice). A level on **the calling repository's own**
  components, branches and releases, optionally the right to **create** components for that
  repository, and any extra static permissions a repository cannot express by itself. Each job gets
  only what its own repository maps to. The **organization-wide read** level is optional and
  defaults to **none** — leave it there for an ordinary build: `getversion`, `addrelease` and the
  rest authorize against the component they resolve, which the repository level already covers.
  An organization-wide level allows reads on *every* object of the organization, so grant it only
  to a workflow that genuinely lists or reads beyond its own repository.
- **Act as a Free Form key**. The job takes that key's permissions and attribution exactly. The
  key needs no secret, see [Keys without a secret](#keys-without-a-secret).

**GitHub Actions** is the only provider today. The **Issuer** field is only for GitHub Enterprise
Server (`https://HOST/_services/token`) — leave it empty for github.com.

### Use it in a workflow

Grant the job `id-token: write` and let the CLI do the rest:

```yaml
permissions:
  id-token: write
  contents: read
steps:
  - run: rearm getversion --vcsuri "https://github.com/${{ github.repository }}" -b "${{ github.ref_name }}" -u https://rearm.example.com
    env:
      REARM_AUTH: github-oidc
```

The CLI requests the identity token with your ReARM URL as its audience, exchanges it at the token
endpoint for the usual one-hour access token, and renews it on its own as needed. In a job that has
`id-token: write` and no other credentials present, this mode is selected **automatically** —
`REARM_AUTH: github-oidc` (or `--auth github-oidc`) simply makes the choice explicit. `--auth` also
takes `key` and `session`.

Pass `--org <organization uuid>` (or `REARM_ORG`) only when **several** organizations trust the
same repository, which would otherwise be ambiguous.

For end-to-end sample pipelines with the ReARM GitHub Actions and a troubleshooting list, see
[Federated (Keyless) Login from GitHub Actions](../integrations/githubActionsFederated).

`rearm whoami --auth github-oidc` reports which key and repository the job is acting as, or ReARM's
answer when the exchange is refused. When several organizations match, or the repository was
renamed since its identity was pinned, the answer says so. Every exchange that no trust rule admits
(an unknown issuer, an identity token that does not verify, no rule matching the repository) gets
one answer, `assertion not accepted`, and the cause is in the ReARM server log; ReARM CE names it
in the answer. See [Troubleshooting](../integrations/githubActionsFederated#troubleshooting).

### Identities, pinning and revocation

The first successful exchange for a repository records a **federated identity** under the same tab —
one row per repository, holding no secret. Each row shows when it was **last used** and the
**pinned ids** it is bound to, which together tell you which repositories are actually relying on
the rule.

- **To cut access off**, disable or delete the **trust rule**. Tokens minted through it stop working
  at once. (Deleting an identity row does not revoke anything on its own — a job the rule still
  matches simply re-creates it on its next run.)
- **Pinning** protects against a repository being renamed or recreated to impersonate an earlier
  one: the identity is bound to the provider's numeric owner and repository ids on first use, and a
  mismatch is refused. When a rename is legitimate, an administrator **resets the pin** to accept
  the new ids.

## Which method should I use?

| Situation | Use |
|---|---|
| A person working from a laptop or a remote shell | **CLI browser login** — nothing to copy or store |
| A GitHub Actions workflow | **Federated identity** — `id-token: write` and a trust rule, no secret in the repository |
| Other CI, an integration, or any unattended caller | **API key + access token** — exchange the secret for a bearer token |
| An existing pipeline already using key id and secret | **No change required** — it keeps working as-is |
