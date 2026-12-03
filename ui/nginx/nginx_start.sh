#!/bin/sh

if [ ! -z "$REARM_PRODUCT_VERSION" ]
then
    find /usr/share/nginx/html/assets/ -type f -exec sed -i "s|54ab89bb-f1f1-459c-afbf-e4d78655b298|$REARM_PRODUCT_VERSION|" {} \;
fi

# TEA custom domains (TPF-148): default.conf.template uses TEA_CUSTOM_DOMAINS (hostnames separated by
# spaces) as the server_name of its TEA-only server block. nginx refuses an empty server_name, so with no
# hosts listed (unset, empty or blank) the block gets the reserved name tea-custom-domains.invalid
# (RFC 6761: .invalid never resolves), which no request carries. Anything but lowercase hostnames and
# spaces (a comma list, a scheme, a port, a trailing dot) stops the start here, and so do a leading dot
# (an nginx wildcard) and localhost (the main server block's own name, which keeps it): nginx would
# otherwise start with a name that matches nothing or more than listed, and a custom host could get the
# full UI. Exported, because the image entrypoint's envsubst substitutes only defined variables.
case "$TEA_CUSTOM_DOMAINS" in
    *[!\ ]*) ;;
    *) TEA_CUSTOM_DOMAINS=tea-custom-domains.invalid ;;
esac
case " $TEA_CUSTOM_DOMAINS " in
    *[!a-z0-9.\ -]*|*" ."*|*". "*|*" localhost "*)
        echo "nginx_start.sh: TEA_CUSTOM_DOMAINS must be lowercase hostnames separated by spaces (no leading or trailing dot, not localhost); got: $TEA_CUSTOM_DOMAINS" >&2
        exit 1
        ;;
esac
export TEA_CUSTOM_DOMAINS

# Programmatic API timeout (PFA-2): default.conf.template uses PROGRAMMATIC_API_TIMEOUT as the
# proxy_read_timeout and proxy_send_timeout, in seconds, of location /api/programmatic. Unset or
# empty means 600, the 10 minutes the rearm CLI waits for a call. Anything but a whole number of
# seconds from 1 to 99999 (a unit such as 10m, a sign, a space, a leading zero, 0) stops the start
# here with one line instead of an nginx configuration error. Exported, because the image
# entrypoint's envsubst substitutes only defined variables.
case "$PROGRAMMATIC_API_TIMEOUT" in
    '') PROGRAMMATIC_API_TIMEOUT=600 ;;
esac
case "$PROGRAMMATIC_API_TIMEOUT" in
    *[!0-9]*|0*|??????*)
        echo "nginx_start.sh: PROGRAMMATIC_API_TIMEOUT must be a whole number of seconds from 1 to 99999, digits only; got: $PROGRAMMATIC_API_TIMEOUT" >&2
        exit 1
        ;;
esac
export PROGRAMMATIC_API_TIMEOUT

# Upload size (TPF-288): default.conf.template uses MAX_BODY_SIZE as the request body limit of the
# two upload locations (/api/programmatic/graphql and /graphql) and of the internal and error-page
# locations an upload passes through; every other location keeps 1m. Unset or empty means 1m. A
# number followed by at most one of the units k K m M g G (0: no limit, as in nginx); anything else
# (MB, a decimal, a sign, a space) stops the start here with one line instead of an nginx
# configuration error. Exported, because the image entrypoint's envsubst substitutes only defined
# variables.
case "$MAX_BODY_SIZE" in
    '') MAX_BODY_SIZE=1m ;;
esac
case "${MAX_BODY_SIZE%[kKmMgG]}" in
    ''|*[!0-9]*)
        echo "nginx_start.sh: MAX_BODY_SIZE must be a number followed by at most one of the units k K m M g G; got: $MAX_BODY_SIZE" >&2
        exit 1
        ;;
esac
export MAX_BODY_SIZE

# Concurrent large uploads per client address (TPF-288): default.conf.template uses
# MAX_CONCURRENT_UPLOADS_PER_CLIENT as the limit_conn of the two upload locations, counting large
# requests only, per TCP peer address; one over it is refused with 429. Unset or empty means 50.
# Anything but a whole number from 1 to 65535, digits only, no leading zero, stops the start here
# with one line. Exported for envsubst.
case "$MAX_CONCURRENT_UPLOADS_PER_CLIENT" in
    '') MAX_CONCURRENT_UPLOADS_PER_CLIENT=50 ;;
esac
case "$MAX_CONCURRENT_UPLOADS_PER_CLIENT" in
    *[!0-9]*|0*|??????*) uploads_refused=1 ;;
    *) if [ "$MAX_CONCURRENT_UPLOADS_PER_CLIENT" -gt 65535 ]; then uploads_refused=1; else uploads_refused=0; fi ;;
esac
if [ "$uploads_refused" = 1 ]; then
    echo "nginx_start.sh: MAX_CONCURRENT_UPLOADS_PER_CLIENT must be a whole number from 1 to 65535, digits only; got: $MAX_CONCURRENT_UPLOADS_PER_CLIENT" >&2
    exit 1
fi
export MAX_CONCURRENT_UPLOADS_PER_CLIENT

# Credential check before a large programmatic upload is read (TPF-288): UPLOAD_KEY_CHECK is true
# (unset or empty) or false; anything else stops the start here with one line. The template reads
# UPLOAD_KEY_CHECK_URI, which is set here from it in every case (never taken from the environment):
# the internal check location, or off. false needs no backend support for the check and stores a
# large body before the backend's 401, as before.
KEY_CHECK_ON=true
KEY_CHECK_OFF=false
case "$UPLOAD_KEY_CHECK" in
    '') UPLOAD_KEY_CHECK=$KEY_CHECK_ON ;;
esac
case "$UPLOAD_KEY_CHECK" in
    "$KEY_CHECK_ON") UPLOAD_KEY_CHECK_URI=/_upload_check ;;
    "$KEY_CHECK_OFF") UPLOAD_KEY_CHECK_URI=off ;;
    *)
        echo "nginx_start.sh: UPLOAD_KEY_CHECK must be $KEY_CHECK_ON or $KEY_CHECK_OFF; got: $UPLOAD_KEY_CHECK" >&2
        exit 1
        ;;
esac
export UPLOAD_KEY_CHECK UPLOAD_KEY_CHECK_URI

# run regular entrypoint -- exec, so nginx becomes PID 1 and can be signalled at all.
# Without it this script stays PID 1: the kernel gives PID 1 in a namespace
# SIGNAL_UNKILLABLE and DISCARDS any signal left at SIG_DFL, which a plain sh has, so
# nothing was ever delivered. (docker-entrypoint.sh does exec nginx, but only replaces
# THAT shell, a child of this one.)
#
# What each caller then gets, and they differ:
#   docker/compose -- ui/Dockerfile sets STOPSIGNAL SIGQUIT (the flattened image inherits nothing), so
#     `docker stop` now performs a genuine GRACEFUL drain instead of timing out.
#   kubernetes     -- the kubelet sends SIGTERM regardless, and for nginx SIGTERM means
#     FAST shutdown (SIGQUIT is the graceful one). nginx therefore exits in
#     milliseconds, so the deployment carries a preStop sleep to cover Service-endpoint
#     propagation; without it a rollout would 502 while endpoints still point here.
exec /docker-entrypoint.sh nginx -g "daemon off;"
