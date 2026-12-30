FROM node:26.14.0-alpine3.24@sha256:0b8e30cad39525bc7475b098af04fae90f37a981945a51bc129288087ec9129f AS build-stage
WORKDIR /app
# October 2026 eMudhra CA compromise: the fixed Alpine bundle, and Node on it (--use-openssl-ca)
# until FIXED_NODE is set in ci/trust-gate/trust-gate.mjs.
RUN apk upgrade --no-cache ca-certificates ca-certificates-bundle && apk info -e -v ca-certificates-bundle
ENV NODE_OPTIONS=--use-openssl-ca SSL_CERT_FILE=/etc/ssl/certs/ca-certificates.crt
COPY package*.json ./
RUN npm ci --ignore-scripts
COPY ./ .
# Trust-store probe: the node that ran npm ci refuses the compromised chains.
RUN node ci/trust-gate/trust-gate.mjs
RUN echo "40231d25315f5bcb853f552902fdcdd88ed8d2161a3521103faad20ffd8a2549  docs/workflows/readiness-rules.md" > /tmp/readiness-rules.sha256 && sha256sum -c /tmp/readiness-rules.sha256
RUN echo "4875586836e5b09c3c3be96513ff3a8fd375223d92ff72b3d0baae4e55f9761c  docs/workflows/regulated-output-changes.md" > /tmp/regulated-output-changes.sha256 && sha256sum -c /tmp/regulated-output-changes.sha256
RUN node --test ci/regulated-outputs/regulated-outputs.test.mjs
RUN node ci/regulated-outputs/regulated-outputs.mjs pages
# The script for download that turns license policies into a list: compared with the meaning of the policies.
RUN apk add --no-cache python3 && python3 ci/dtrack-policies/test_dtrack_policies.py
RUN npm run docs:build
RUN echo "33567b9a8b2a7ff0875352d0204c5061bb5cb51c3f53259f83635a134eb02b70  docs/workflows/fda-checker-rules.md" > /tmp/rules.sha256 && sha256sum -c /tmp/rules.sha256
RUN test ! -e ci/regulated-outputs/regulated-outputs.mjs || node --input-type=module -e "import { PAGES, NOT_COMPARED } from './ci/regulated-outputs/regulated-outputs.mjs'; if (PAGES['fda-checker-rules'] !== 'docs/workflows/fda-checker-rules.md' || Object.hasOwn(NOT_COMPARED, 'fda-checker-rules')) { console.error('docs/workflows/fda-checker-rules.md is in this documentation: ci/regulated-outputs/regulated-outputs.mjs must map fda-checker-rules to it in PAGES and leave it out of NOT_COMPARED (FDAW-125)'); process.exit(1) }"

FROM nginx:1.31.10-alpine3.24-slim@sha256:c293b28729906d97fa5302fce3bd79bd27a3ea9a5d9604e21c6ff0ebf14549fc AS artifact-stage
ARG CI_ENV=noci
ARG GIT_COMMIT=git_commit_undefined
ARG GIT_BRANCH=git_branch_undefined
ARG VERSION=not_versioned
# October 2026 eMudhra CA compromise: the fixed Alpine bundle (hygiene; nginx makes no outbound TLS).
RUN apk upgrade --no-cache ca-certificates ca-certificates-bundle && apk info -e -v ca-certificates-bundle
COPY --from=build-stage /app/docs/.vitepress/dist /usr/share/nginx/html
RUN echo "version=$VERSION" > /usr/share/nginx/html/version.html && echo "commit=$GIT_COMMIT" >> /usr/share/nginx/html/version.html && echo "branch=$GIT_BRANCH" >> /usr/share/nginx/html/version.html
RUN chmod 0755 /usr/share/nginx/html && chmod 0644 -R /usr/share/nginx/html/*
RUN find /usr/share/nginx/html -type d -exec chmod 0755 {} \;
COPY nginx/default.conf /etc/nginx/conf.d/
COPY nginx/nginx.conf /etc/nginx/
LABEL git_commit=$GIT_COMMIT
LABEL git_branch=$GIT_BRANCH
LABEL ci_environment=$CI_ENV
LABEL version=$VERSION

# Trust-store gate (October 2026 eMudhra CA compromise): the shipped store must refuse the
# compromised chains. release copies the marker, so this stage always builds.
FROM artifact-stage AS trust-gate
USER root
RUN apk add --no-cache curl openssl
COPY ci/trust-gate/ /gate/
RUN sh /gate/trust-gate.sh && echo "trust-gate ok $(date -u +%FT%TZ)" > /gate/ok

FROM artifact-stage AS release
COPY --from=trust-gate /gate/ok /trust-gate-ok
