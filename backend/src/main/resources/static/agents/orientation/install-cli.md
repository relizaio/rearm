<!-- orientation section: install-cli · core 2026-11-10 -->
### 1.2 Install the CLI — `26.12.4` exactly

The CLI is the only sanctioned programmatic surface (raw HTTP is
WAF-blocked in many deployments). Use **`26.12.4`**: it is both
`rearm_cli_min` and `rearm_cli_recommended` in the front-matter, and
the oldest CLI this doc supports. Older CLIs lack some of what this doc
relies on: the board verbs (below), the `rearm agent session ...` /
`rearm agent enrollkey` subcommands, the release vulnerability/violation
output, or the feature-set release targeting (`listfeaturesets` release
fields, `switchfeatureset --release` / `--follow`, §10).

The source of truth for a release is its GitHub release page,
<https://github.com/relizaio/rearm-cli/releases/tag/26.12.4>, which
links the per-platform zips and the `sha256sums.txt` on the download
CDN (`https://cdn.rearmhq.com/rearm-download/26.12.4/`). Pick the
asset for your platform:

| OS      | Arch            | Asset                              |
|---------|-----------------|------------------------------------|
| Linux   | x86_64 / amd64  | `rearm-26.12.4-linux-amd64.zip`    |
| Linux   | aarch64 / arm64 | `rearm-26.12.4-linux-arm64.zip`    |
| Linux   | arm (32-bit)    | `rearm-26.12.4-linux-arm.zip`      |
| Linux   | i386            | `rearm-26.12.4-linux-386.zip`      |
| macOS   | Apple silicon   | `rearm-26.12.4-darwin-arm64.zip`   |
| macOS   | Intel           | `rearm-26.12.4-darwin-amd64.zip`   |
| Windows | x86_64          | `rearm-26.12.4-windows-amd64.zip`  |
| Windows | i386            | `rearm-26.12.4-windows-386.zip`    |
| FreeBSD | amd64 / i386 / arm | `rearm-26.12.4-freebsd-{amd64,386,arm}.zip` |
| OpenBSD | amd64 / i386    | `rearm-26.12.4-openbsd-{amd64,386}.zip` |
| Solaris | amd64           | `rearm-26.12.4-solaris-amd64.zip`  |

```bash
VERSION=26.12.4
# Linux / macOS: derive the asset name from uname; on Windows pick it from the table.
OS=$(uname -s | tr '[:upper:]' '[:lower:]')          # linux | darwin | freebsd | openbsd
ARCH=$(uname -m); case "$ARCH" in x86_64) ARCH=amd64;; aarch64|arm64) ARCH=arm64;; i?86) ARCH=386;; armv*) ARCH=arm;; esac
ASSET=rearm-${VERSION}-${OS}-${ARCH}.zip
curl -fsSL -O https://cdn.rearmhq.com/rearm-download/${VERSION}/${ASSET}

# Verify the SHA-256 of the downloaded zip BEFORE unpacking.
# Hashes are for the install zip, NOT the binary inside.
sha256sum "${ASSET}"     # macOS: shasum -a 256 "${ASSET}"
# Compare against the line for your asset in the table below.
```

Hashes for `26.12.4` (verbatim from the `sha256sums.txt` linked on the
GitHub release, `https://cdn.rearmhq.com/rearm-download/26.12.4/sha256sums.txt`):

```
da903c468bb9ae9aabc68a9dbafeb97a853f022eb3a38876f7e6680cdd084168  rearm-26.12.4-darwin-amd64.zip
a5b32bf2f5c8cb0f7c515a849c22e50405d7dfa6a28f7b8b4f12397504b97cea  rearm-26.12.4-darwin-arm64.zip
ca4ebf64b58bd7151216eff797df00496afbdc89fb3cf891329b78cbda22bf21  rearm-26.12.4-freebsd-386.zip
c4aae45283dbc9e02b569b7c70fe88a7ab3e277c6b3f35ee005de61b6ddd6826  rearm-26.12.4-freebsd-amd64.zip
eac5b4ce75e283839e3013cf7dd985835e19e8352f069bbe783c80aac70d5d44  rearm-26.12.4-freebsd-arm.zip
275f3e745d345e63665f67ab7b006131c7ebaa5327444fc1058ed0045d8afa7f  rearm-26.12.4-linux-386.zip
abe85799ecb33ac4257f2edc75a72972a5852b9d3875eb596fa8067b27047983  rearm-26.12.4-linux-amd64.zip
d4cfacda8127dc760e949ece4cabee20b4c0c483b56344e9dd6aaf2c10ec1f8e  rearm-26.12.4-linux-arm.zip
e0487fb62f490ed6eec423e01551d13e0a411d5552f9a9b32f5180a31eda2eaf  rearm-26.12.4-linux-arm64.zip
f62db6c2dcd04928ed21e330ca48ce116675cf2b446ec5ec8a89196bfd275f2b  rearm-26.12.4-openbsd-386.zip
38a6984954648a357acc6ada13e4514b3bc1e17bc8ca8eb0d76b54ace0068d7e  rearm-26.12.4-openbsd-amd64.zip
ff251a1ba2e7b65bf824e6497df93452591b270eb337df5564769604ff8f7108  rearm-26.12.4-solaris-amd64.zip
3fb252d67d37454a6160fcada3521db794a66433cabae8d9bc37553f3ac91086  rearm-26.12.4-windows-386.zip
68c644d2450d7bdcc177b2f581dc2a1061e1c48420abaa4bd637e15fe0b959bb  rearm-26.12.4-windows-amd64.zip
```

Container alternative (same release, pinned by digest, from the GitHub
release page):

```
registry.relizahub.com/library/rearm-cli:26.12.4@sha256:a7a0df7dce1f375a8f026e0febc87f30df34f4a602b2c273f19495bd8860f2b6
```

If the hash doesn't match, **stop**. Don't run an unverified binary.
Re-fetch from the canonical URL or escalate to the operator.

Confirm the CLI is on your `PATH`:

```bash
rearm version
```

If the version reports older than `rearm_cli_min` (front-matter at
the top of this doc), stop and ask the operator to bump.

**The board verbs need CLI `26.12.4` or later.** `task verify`, `task
push`, `agent git commit` and `agent git merge`, `session open`, `session
close --final` and `session current`, `task signoff --pr`, the brief's
`next <TYPE>: <path>` lines and the checks in `doc publish --json`, which
the board sections name, are not in older CLIs. If `rearm agent task
--help` does not list `verify`, your CLI predates them: tell the operator
what `rearm version` prints.
