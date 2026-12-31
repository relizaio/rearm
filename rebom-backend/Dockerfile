# Node 26.14.0, the release the UI, landing and documentation images build on. Its binary needs
# libatomic.so.1, so the plain alpine deliverable below installs libatomic (the TPF-80 risk 1
# follow-up: node stayed on 26.7.0 until then).
FROM node:26.14.0-alpine3.24@sha256:0b8e30cad39525bc7475b098af04fae90f37a981945a51bc129288087ec9129f AS builder

ARG TARGETARCH
ARG TARGETOS
# The rearm CLI release rebom runs (bomutils merge-boms, bomutils score, tea machine), checked with
# sha256sum -c against its zip line in tools.amd64.sha256 and tools.arm64.sha256 before it is
# unpacked. To move it: change this value and both zip lines, with hashes from
# <cdn>/rearm-download/<version>/sha256sums.txt (SCORE-7 design 3.5). The move needs an RO-1
# correction, or once a release carries RO-1, a new entry for rebom-engine and rebom-tools
# (FDAW-127). 26.12.4 is rearm-cli main e7e6d244: the engine (merge-boms, score, FDA checker rule
# set 3) is unchanged from 26.12.2 (rearm-cli#221: the scoring profile fda is named fda-premarket, fda
# still accepted); it is built on Go 1.26.12 with golang.org/x/crypto v0.60.0 (rearm-cli#234, Go
# standard library and x/crypto CVEs) by rearm-cli's digest-pinned Dockerfile.exec. The release pin
# replaced the FDAW-111 source pin at promotion (decision 190c, FDAW-196). Keep
# test/fixtures/score/full.justified.cdx.json equal to the release commit's
# internal/bomscore/testdata/full.justified.cdx.json.
# The engine checks in the builder's tools RUN fail the build on another version or an older engine:
# `rearm version` must print exactly this release. The report on test/fixtures/score/full.self.cdx.json,
# asked for under the older profile name fda, must carry both "skippedTypes" (SCORE-20) and
# "selfComponentsSkipped" (SCORE-59; pinned by SCORE-60 ADR-2) and must carry "ruleSetVersion": "3"
# (FDAW-75, FDAW-125; rule set 2 from FDAW-177/FDAW-159: the score counts present elements only, and
# the report names the checks that rest on justifications only; rule set 3 is rule set 2 with the
# profile's new name): a release with another FDA rule set needs
# documentation_site/docs/workflows/fda-checker-rules.md replaced with its docs/fda-checker-rules.md,
# and this number and the sum in documentation_site/Dockerfile changed. The report on
# full.justified.cdx.json, asked for under the new name fda-premarket, so the build tries both names,
# must carry a "justified" count of 1 or more (FDAW-13, FDAW-111), and
# the merge of the two engine-check fixtures (test/fixtures/merge/engine-check-a.cdx.json and
# engine-check-b.cdx.json) must print `folds into root` on stderr (SCORE-67; pinned by SCORE-68 ADR-2).
# The TEA operations run the CLI's machine mode (TPF-180 design 3.9): `rearm tea machine` without a
# verb must exit 2 with a TEA_ERROR object of format version 1 on stderr, or the build fails. The
# list verbs `products` and `components` (TPF-240) must each, without a flag, exit 2 with reason
# USAGE and `--api-root is required`. Since TPF-255 and TPF-263 the BEAR enrich commands require the
# URI (no default); rebom always passes --bearUri, so enrichment is unchanged. merge-boms and score
# behave as in rearm-cli 26.10.15 apart from the profile's new name, so the "rearm-cli 26.10.15"
# behaviour notes in src/ and test/ still hold. From 26.12.7 merge-boms carries the nested components of a
# folded duplicate, with its own dependency entry (FDAW-428); the merge of the two carry fixtures
# (test/fixtures/merge/engine-check-carry-a.cdx.json and engine-check-carry-b.cdx.json) must keep the nested
# component pkg:npm/n1@1, or the build fails.
ARG REARM_CLI_VERSION=26.12.7

# October 2026 eMudhra CA compromise: the fixed Alpine bundle, and Node on it (--use-openssl-ca)
# until FIXED_NODE is set in ci/trust-gate/trust-gate.mjs.
RUN apk upgrade --no-cache ca-certificates ca-certificates-bundle && apk info -e -v ca-certificates-bundle
ENV NODE_OPTIONS=--use-openssl-ca SSL_CERT_FILE=/etc/ssl/certs/ca-certificates.crt

# Install PostgreSQL and unzip for running tests (same approach as the ReARM backend). The ICU and
# C++ runtime packages of the shipped stage let cyclonedx-cli run here under its shipped settings
# (TPF-256 design 3.9); openssh-keygen and gnupg let the signature verifier tests run the real tools.
RUN apk add postgresql postgresql-contrib unzip wget libstdc++ libatomic icu-data-full icu-libs openssh-keygen gnupg

# Initialize PostgreSQL database for tests
RUN mkdir /run/postgresql && \
    chown postgres:postgres /run/postgresql/ && \
    su - postgres -c "mkdir /var/lib/postgresql/data && \
                      chmod 0700 /var/lib/postgresql/data && \
                      initdb -D /var/lib/postgresql/data && \
                      echo \"port = 5438\" > /var/lib/postgresql/data/postgresql.conf && \
                      sed -i \"s#/run/postgresql#/tmp#g\" /var/lib/postgresql/data/postgresql.conf" && \
    su - postgres -c "pg_ctl -D /var/lib/postgresql/data start" && \
    su - postgres -c "psql -p 5438 -c \"alter role postgres with encrypted password 'password'\"" && \
    su - postgres -c "pg_ctl -D /var/lib/postgresql/data stop"

RUN mkdir /app
WORKDIR /app

# Download rearm-cli and cyclonedx-cli before tests (needed for merge/diff operations)
COPY tools.${TARGETARCH}.sha256 /tmp/tools.sha256
COPY test/fixtures/score/full.self.cdx.json /tmp/engine-check.cdx.json
COPY test/fixtures/merge/engine-check-a.cdx.json /tmp/engine-check-a.cdx.json
COPY test/fixtures/merge/engine-check-b.cdx.json /tmp/engine-check-b.cdx.json
COPY test/fixtures/merge/engine-check-carry-a.cdx.json /tmp/engine-check-carry-a.cdx.json
COPY test/fixtures/merge/engine-check-carry-b.cdx.json /tmp/engine-check-carry-b.cdx.json
COPY test/fixtures/score/full.justified.cdx.json /tmp/engine-check-justified.cdx.json
RUN wget https://d7ge14utcyki8.cloudfront.net/rearm-download/${REARM_CLI_VERSION}/rearm-${REARM_CLI_VERSION}-linux-${TARGETARCH}.zip && \
    if [ "$TARGETARCH" = "amd64" ]; then \
        wget https://github.com/CycloneDX/cyclonedx-cli/releases/download/v0.32.0/cyclonedx-linux-musl-x64 ;\
        mv cyclonedx-linux-musl-x64 /usr/local/bin/cyclonedx-cli ;\
    elif [ "$TARGETARCH" = "arm64" ]; then \
        wget https://github.com/CycloneDX/cyclonedx-cli/releases/download/v0.32.0/cyclonedx-${TARGETOS}-${TARGETARCH} ;\
        mv cyclonedx-${TARGETOS}-${TARGETARCH} /usr/local/bin/cyclonedx-cli ;\
    fi && \
    sha256sum -c /tmp/tools.sha256 && \
    unzip rearm-${REARM_CLI_VERSION}-linux-${TARGETARCH}.zip && \
    mv rearm /usr/local/bin/rearm && \
    rm -f rearm-${REARM_CLI_VERSION}-linux-${TARGETARCH}.zip && \
    chmod +x /usr/local/bin/rearm && \
    chmod +x /usr/local/bin/cyclonedx-cli && \
    rearm version | grep -qx "ReARM CLI version: ${REARM_CLI_VERSION}" && \
    rearm bomutils score --help | grep -q -- '--profile' && \
    rearm bomutils score --format json --profile fda --infile /tmp/engine-check.cdx.json > /tmp/engine-check.json && \
    grep -q '"skippedTypes"' /tmp/engine-check.json && \
    grep -q '"selfComponentsSkipped"' /tmp/engine-check.json && \
    grep -q '"ruleSetVersion": "3"' /tmp/engine-check.json && \
    rearm bomutils score --format json --profile fda-premarket --infile /tmp/engine-check-justified.cdx.json > /tmp/engine-check-justified.json && \
    grep -Eq '"justified": ?[1-9]' /tmp/engine-check-justified.json && \
    rearm bomutils merge-boms --name engine-check --version 1.0.0 --input-files /tmp/engine-check-a.cdx.json --input-files /tmp/engine-check-b.cdx.json --outfile /tmp/engine-check-merged.json 2> /tmp/engine-check-merge.err && \
    test -s /tmp/engine-check-merged.json && \
    grep -q 'folds into root' /tmp/engine-check-merge.err && \
    rearm bomutils merge-boms --name engine-check --version 1.0.0 --input-files /tmp/engine-check-carry-a.cdx.json --input-files /tmp/engine-check-carry-b.cdx.json --outfile /tmp/engine-check-carry.json && \
    grep -q '"pkg:npm/n1@1"' /tmp/engine-check-carry.json && \
    (rearm tea machine > /dev/null 2> /tmp/tea-machine.err; test $? -eq 2) && \
    grep -q '"formatVersion":1,"kind":"TEA_ERROR"' /tmp/tea-machine.err && \
    (rearm tea machine products > /dev/null 2> /tmp/tea-products.err; test $? -eq 2) && \
    grep -q '"reason":"USAGE"' /tmp/tea-products.err && grep -q -- '--api-root is required' /tmp/tea-products.err && \
    (rearm tea machine components > /dev/null 2> /tmp/tea-components.err; test $? -eq 2) && \
    grep -q '"reason":"USAGE"' /tmp/tea-components.err && grep -q -- '--api-root is required' /tmp/tea-components.err && \
    rm -f /tmp/engine-check.cdx.json /tmp/engine-check.json /tmp/engine-check-a.cdx.json /tmp/engine-check-b.cdx.json /tmp/engine-check-merged.json /tmp/engine-check-merge.err /tmp/engine-check-carry-a.cdx.json /tmp/engine-check-carry-b.cdx.json /tmp/engine-check-carry.json /tmp/engine-check-justified.cdx.json /tmp/engine-check-justified.json /tmp/tea-machine.err /tmp/tea-products.err /tmp/tea-components.err

# cyclonedx-cli has no musl build for arm64 (v0.32.0 publishes cyclonedx-linux-musl-x64 and
# cyclonedx-linux-musl-arm only); the arm64 pin is the glibc build and needs gcompat on alpine
# (SCORE-7 design round 3, ADR-8). Nothing is installed on amd64.
RUN if [ "$TARGETARCH" = "arm64" ]; then apk add --no-cache gcompat; fi

COPY package*.json ./
RUN npm ci --ignore-scripts
COPY ./ .
# Trust-store probe: the node that ran npm ci refuses the compromised chains.
RUN node ci/trust-gate/trust-gate.mjs

# Run ALL tests (unit + integration) with PostgreSQL running
ENV MOCK_OCI=true
ENV POSTGRES_HOST=localhost
ENV POSTGRES_PORT=5438
ENV POSTGRES_USER=postgres
ENV POSTGRES_PASSWORD=password
ENV POSTGRES_DATABASE=postgres
# The settings the shipped stage gives the tools, so the tests run them with the short child
# environment as an install does (TPF-256 design 3.9).
ENV DOTNET_SYSTEM_GLOBALIZATION_INVARIANT=false LC_ALL=en_US.UTF-8 LANG=en_US.UTF-8

# Start PostgreSQL, create schema, run migrations, run tests, then stop PostgreSQL
RUN su - postgres -c "pg_ctl -D /var/lib/postgresql/data start" && \
    sleep 2 && \
    su - postgres -c "psql -p 5438 -d postgres -c 'CREATE SCHEMA IF NOT EXISTS rebom;'" && \
    su - postgres -c "psql -p 5438 -d postgres -c 'SET search_path TO rebom, public;'" && \
    for migration in /app/migrations/*.sql; do \
        echo "Running migration: $migration"; \
        su - postgres -c "psql -p 5438 -d postgres -v ON_ERROR_STOP=1 -c 'SET search_path TO rebom, public;' -f $migration"; \
    done && \
    npm test && \
    su - postgres -c "pg_ctl -D /var/lib/postgresql/data stop"

# Build after tests pass
RUN npm run build

# Production node_modules, installed here because the deliverable stage
# deliberately has no npm (see below)
RUN mkdir /prod && cp package.json package-lock.json /prod/ && \
    cd /prod && npm ci --ignore-scripts --omit=dev

# Runtime base is plain alpine, NOT node:alpine: the app only needs the node
# BINARY (copied from the builder, so it is the same official node 26 build),
# while node:alpine also ships the npm CLI in a base layer we cannot remove --
# and npm's vendored tree (tar, brace-expansion, ip-address, undici) is where
# every npm-ecosystem CVE in this image's scans has come from. With no npm in
# any layer, that finding class is gone structurally, not just until the next
# npm release. Runtime deps stay installable via apk (gpg / ssh-keygen for
# signature verification, ICU for cyclonedx-cli); libstdc++ and libatomic are for node itself
# (node 26.14.0 links libatomic.so.1).
# On arm64 only, gcompat lets the glibc-linked cyclonedx-cli start on musl (no musl
# arm64 build exists; SCORE-7 design round 3, ADR-8).
# runtime-base is that alpine, upgraded; deliverable is runtime-base flattened onto scratch.
FROM alpine:3.24.4@sha256:f59abe656b692d901e184be3445e084786602108599d2a51d229c0f5a48c71bf AS runtime-base
# Upgrade every package: alpine:3.24.4 still ships zlib 1.3.2-r1 (CVE-2026-4738); the build fails if the
# upgrade did not reach zlib 1.4-r0.
RUN apk upgrade --no-cache && \
    apk version -t "$(apk info -e -v zlib | sed 's/^zlib-//')" 1.4-r0 | grep -qv '<'

# Flattened onto scratch: an image SBOM reads every layer, so the base layer's superseded packages
# would otherwise still be reported after the upgrade above. Alpine's image config sets only PATH.
FROM scratch AS deliverable
COPY --from=runtime-base / /
ENV PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin

ARG CI_ENV=noci
ARG GIT_COMMIT=git_commit_undefined
ARG GIT_BRANCH=git_branch_undefined
ARG VERSION=not_versioned
ARG TARGETARCH

COPY --from=builder /usr/local/bin/node /usr/local/bin/node
COPY --from=builder /usr/local/bin/cyclonedx-cli /usr/local/bin/
COPY --from=builder /usr/local/bin/rearm /usr/local/bin/

# NODE_OPTIONS and SSL_CERT_FILE: Node reads the fixed Alpine bundle (October 2026 eMudhra CA
# compromise) until FIXED_NODE is set in ci/trust-gate/trust-gate.mjs.
ENV \
    DOTNET_SYSTEM_GLOBALIZATION_INVARIANT=false \
    LC_ALL=en_US.UTF-8 \
    LANG=en_US.UTF-8 \
    NODE_OPTIONS=--use-openssl-ca \
    SSL_CERT_FILE=/etc/ssl/certs/ca-certificates.crt
# The ca-certificates upgrade is a no-op after runtime-base's full upgrade; it stays as the eMudhra
# trust-store pattern shared with the other images.
RUN apk upgrade --no-cache ca-certificates ca-certificates-bundle && apk info -e -v ca-certificates-bundle && \
    apk add --no-cache \
    libstdc++ \
    libatomic \
    icu-data-full \
    icu-libs \
    openssh-keygen \
    gnupg && \
    if [ "$TARGETARCH" = "arm64" ]; then apk add --no-cache gcompat; fi && \
    mkdir /app && echo "version=$VERSION" > /app/version && echo "commit=$GIT_COMMIT" >> /app/version && echo "branch=$GIT_BRANCH" >> /app/version

WORKDIR /app

RUN addgroup -S apprunner && adduser -S apprunner -G apprunner && chown apprunner:apprunner -R /app && chown apprunner:apprunner /usr/local/bin/cyclonedx-cli && chmod a+x /usr/local/bin/cyclonedx-cli 

COPY --chown=apprunner:apprunner package*.json ./
COPY --from=builder --chown=apprunner:apprunner /app/dist ./
COPY --from=builder --chown=apprunner:apprunner /prod/node_modules ./node_modules
COPY --chown=apprunner:apprunner migrations /app/migrations

# ENCRYPTION_KEY_DIR of the compose file (FDAW-538 design 3.3): a new named volume mounted here takes
# this owner and mode, so rebom can generate its encryption password and salt there as apprunner.
RUN mkdir -p /var/lib/rebom/encryption && chown apprunner:apprunner /var/lib/rebom/encryption && chmod 700 /var/lib/rebom/encryption

USER apprunner

LABEL git_commit=$GIT_COMMIT
LABEL git_branch=$GIT_BRANCH
LABEL ci_environment=$CI_ENV
LABEL version=$VERSION

# Run time default. The Helm chart sets the same variable from
# rebom.backend.nodeEnv. Not set in the builder: npm ci there needs the
# dev dependencies for the tests and the build.
ENV NODE_ENV=production

EXPOSE 4000

CMD ["node", "src/index.js"]

# Trust-store gate (October 2026 eMudhra CA compromise): the shipped store must refuse the
# compromised chains. release copies the marker, so this stage always builds.
FROM deliverable AS trust-gate
USER root
# The shipped stage must carry the production default.
RUN test "$NODE_ENV" = "production"
# The tools as the run user with the short environment rebom gives them (TPF-256 design 3.9):
# cyclonedx-cli with its row, the rearm CLI with a HOME that does not exist.
COPY test/fixtures/merge/engine-check-a.cdx.json /gate/child-env.cdx.json
RUN su apprunner -s /bin/sh -c 'env -i PATH="/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin" LANG=en_US.UTF-8 LC_ALL=en_US.UTF-8 DOTNET_SYSTEM_GLOBALIZATION_INVARIANT=false HOME=/home/apprunner cyclonedx-cli validate --input-format json --input-file /gate/child-env.cdx.json' && \
    su apprunner -s /bin/sh -c 'env -i PATH="/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin" LANG=en_US.UTF-8 LC_ALL=en_US.UTF-8 HOME=/nonexistent rearm bomutils score --format json --infile /gate/child-env.cdx.json > /dev/null'
RUN apk add --no-cache curl openssl
COPY ci/trust-gate/ /gate/
RUN sh /gate/trust-gate.sh && node /gate/trust-gate.mjs && echo "trust-gate ok $(date -u +%FT%TZ)" > /gate/ok

FROM deliverable AS release
COPY --from=trust-gate /gate/ok /trust-gate-ok
