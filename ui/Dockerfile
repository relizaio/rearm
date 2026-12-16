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
RUN npm run build

# runtime-base is nginx, upgraded; artifact-stage is runtime-base flattened onto scratch.
FROM nginx:1.31.10-alpine3.24-slim@sha256:c293b28729906d97fa5302fce3bd79bd27a3ea9a5d9604e21c6ff0ebf14549fc AS runtime-base
# Upgrade every package: nginx:1.31.10-alpine3.24-slim still ships zlib 1.3.2-r1
# (CVE-2026-4738); the build fails unless each reached its fixed release (a missing package or an
# incomparable version fails too). The ca-certificates-bundle check stays for the October 2026 eMudhra CA
# compromise (hygiene; nginx makes no outbound TLS).
RUN apk upgrade --no-cache && apk info -e -v ca-certificates-bundle && \
    for p in zlib:1.4-r0 libssl3:3.5.9-r1 libcrypto3:3.5.9-r1; do \
        v=$(apk info -e -v "${p%%:*}" | sed "s/^${p%%:*}-//") && \
        apk version -t "$v" "${p#*:}" | grep -qx '[=>]' || { echo "${p%%:*} '$v' is older than ${p#*:}" >&2; exit 1; }; \
    done

# Flattened onto scratch: an image SBOM reads every layer, so the base layer's superseded packages
# would otherwise still be reported after the upgrade above. The copy drops the nginx image config,
# so it is restored here; STOPSIGNAL SIGQUIT matters, nginx_start.sh relies on it for a graceful
# `docker stop`. CMD is not restored: the ENTRYPOINT below resets it, as before.
FROM scratch AS artifact-stage
COPY --from=runtime-base / /
ENV PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
ENV NGINX_VERSION=1.31.10 PKG_RELEASE=1 DYNPKG_RELEASE=1
EXPOSE 80
STOPSIGNAL SIGQUIT
WORKDIR /
ARG CI_ENV=noci
ARG GIT_COMMIT=git_commit_undefined
ARG GIT_BRANCH=git_branch_undefined
ARG VERSION=not_versioned
COPY --from=build-stage /app/dist /usr/share/nginx/html
COPY nginx/nginx.conf /etc/nginx/nginx.conf
COPY nginx/default.conf.template /etc/nginx/templates/
COPY nginx/nginx_start.sh /nginx_start.sh
RUN echo "version=$VERSION" > /usr/share/nginx/html/version.html && echo "commit=$GIT_COMMIT" >> /usr/share/nginx/html/version.html && echo "branch=$GIT_BRANCH" >> /usr/share/nginx/html/version.html
RUN chmod 0770 /usr/share/nginx/html && chmod 0660 -R /usr/share/nginx/html/* && chown nginx:nginx -R /usr/share/nginx/html && find /usr/share/nginx/html -type d -exec chmod 0770 {} \;
RUN chmod 0770 /nginx_start.sh
ENV HUB_HOST=172.17.0.1
ENV HUB_PORT=8086
ENV KEYCLOAK_HOST=127.0.0.1
ENV KEYCLOAK_PORT=9080
LABEL git_commit=$GIT_COMMIT
LABEL git_branch=$GIT_BRANCH
LABEL ci_environment=$CI_ENV
LABEL org.opencontainers.image.version=$VERSION
LABEL org.opencontainers.image.vendor="Reliza Incorporated"
LABEL org.opencontainers.image.title="ReARM UI"
LABEL org.opencontainers.image.source="https://github.com/relizaio/rearm"
LABEL org.opencontainers.image.license="AGPL-3.0-only"
LABEL org.opencontainers.image.url="https://rearmhq.com"
LABEL org.opencontainers.image.base.name="registry.relizahub.com/library/rearm-ui"

ENTRYPOINT [ "/nginx_start.sh" ]

# Trust-store gate (October 2026 eMudhra CA compromise): the shipped store must refuse the
# compromised chains. release copies the marker, so this stage always builds.
FROM artifact-stage AS trust-gate
USER root
RUN apk add --no-cache curl openssl
COPY ci/trust-gate/ /gate/
RUN sh /gate/trust-gate.sh && echo "trust-gate ok $(date -u +%FT%TZ)" > /gate/ok

FROM artifact-stage AS release
COPY --from=trust-gate /gate/ok /trust-gate-ok
