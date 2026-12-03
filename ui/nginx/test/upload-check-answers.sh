#!/usr/bin/env bash
# TPF-288: what nginx does with each answer of the upload key check (location = /_upload_check), one literal row
# per answer, in the same set-up as upload-paths.sh (the nginx image ui/Dockerfile ships, the real nginx_start.sh,
# upload-stub.js behind it). A large upload (2 MiB, limit 8M) to /api/programmatic/graphql makes the check call;
# the stand-in answers it by the Authorization header "Bearer stub-answer-<status>-<m or n>" with that status, with
# the X-Rearm-Upload-Check marker (m) or without it (n). The template's comment on /_upload_check says what is
# expected: auth_request admits on any 2xx and does not read the marker there (a 2xx without it admits too); a 401
# goes to /_upload_refused (the marker decides between the backend's refusal and the 503 remedy page); a 403 is
# nginx's 403 page; every other status, and a check that closes the connection without answering, is the generic
# 500 page and nothing reaches the backend. The rows that wait for a check that never answers are in upload-clients.sh.
set -eu

TEST_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
UI_DIR="$(cd "$TEST_DIR/../.." && pwd)"
TEMPLATE="${NGINX_TEMPLATE:-$UI_DIR/nginx/default.conf.template}"
TEMPLATE="$(cd "$(dirname "$TEMPLATE")" && pwd)/$(basename "$TEMPLATE")"
PAGES="$UI_DIR/public/error_pages"
IMAGE="$(sed -n 's/^FROM \(nginx:[^ ]*\) AS runtime-base$/\1/p' "$UI_DIR/Dockerfile")"
NODE_IMAGE="$(sed -n 's/^FROM \(node:[^ ]*\) AS build-stage$/\1/p' "$UI_DIR/Dockerfile")"
if [ -z "$IMAGE" ] || [ -z "$NODE_IMAGE" ]; then
    echo "FAIL: no nginx or node FROM line in $UI_DIR/Dockerfile" >&2
    exit 1
fi

SUFFIX="tpf288a-$$-$RANDOM"
NET="net-$SUFFIX"
STUB="stub-$SUFFIX"
UI="ui-$SUFFIX"
WORK="$(mktemp -d)"
O="$WORK/out"
cleanup() {
    docker rm -f "$STUB" "$UI" >/dev/null 2>&1 || true
    docker network rm "$NET" >/dev/null 2>&1 || true
    rm -rf "$WORK"
}
trap cleanup EXIT

mkdir -p "$WORK/html/error_pages" "$O" "$WORK/stub" "$WORK/body"
cp "$PAGES"/* "$WORK/html/error_pages/"
printf '%s' '<!doctype html><title>tpf288-spa</title>' > "$WORK/html/index.html"
chmod -R a+rX "$WORK"
chmod a+rwx "$WORK/stub"
GENERIC="$PAGES/generic.html"
LOG="$WORK/stub/stub.log"
B2M="$WORK/body/b2m"
head -c 2097152 /dev/urandom > "$B2M"
B2M_SHA="$(sha256sum "$B2M" | cut -d' ' -f1)"

docker pull -q "$IMAGE" >/dev/null
docker pull -q "$NODE_IMAGE" >/dev/null
docker network create "$NET" >/dev/null
host_port() { docker port "$1" "$2/tcp" | sed -n 's/^127\.0\.0\.1:\([0-9]*\)$/\1/p' | head -n 1; }
wait_for() { # container, url, status
    local i code
    for i in $(seq 1 20); do
        code="$(curl -s -o /dev/null -w '%{http_code}' "$2" || true)"
        if [ "$code" = "$3" ]; then return 0; fi
        sleep 0.5
    done
    echo "FAIL: $1 did not answer $3 on $2 (last: $code)" >&2
    docker logs "$1" >&2 || true
    exit 1
}
docker run -d --name "$STUB" --network "$NET" \
    -v "$TEST_DIR/upload-stub.js:/stub/upload-stub.js:ro" -v "$WORK/stub:/log" -e STUB_LOG=/log/stub.log \
    -p 127.0.0.1::8086 -p 127.0.0.1::9080 "$NODE_IMAGE" node /stub/upload-stub.js >/dev/null
wait_for "$STUB" "http://127.0.0.1:$(host_port "$STUB" 8086)/" 200
docker run -d --name "$UI" --network "$NET" \
    -v "$UI_DIR/nginx/nginx.conf:/etc/nginx/nginx.conf:ro" \
    -v "$TEMPLATE:/etc/nginx/templates/default.conf.template:ro" \
    -v "$UI_DIR/nginx/nginx_start.sh:/nginx_start.sh:ro" \
    -v "$WORK/html:/usr/share/nginx/html:ro" \
    -e HUB_HOST="$STUB" -e HUB_PORT=8086 -e KEYCLOAK_HOST="$STUB" -e KEYCLOAK_PORT=9080 \
    -e KEYCLOAK_ADMIN_ACCESS= -e KEYCLOAK_RELIZA_ADMIN_ACCESS= -e MAX_BODY_SIZE=8M \
    --entrypoint /bin/sh -p 127.0.0.1::80 "$IMAGE" /nginx_start.sh >/dev/null
URL="http://127.0.0.1:$(host_port "$UI" 80)"
wait_for "$UI" "$URL/error_pages/generic.html" 200

FAILED=0
pass() { echo "ok   $*"; }
fail() { echo "FAIL $*"; FAILED=1; }
send() { # id, authorization token: a 2 MiB upload to the programmatic path; leaves $O/<id>.code, .b and .h
    curl -sS --max-time 150 -D "$O/$1.h" -o "$O/$1.b" -w '%{http_code}' -X POST -H "X-Stub-Tag: $1" \
        -H "Authorization: Bearer $2" -H 'Content-Type: application/octet-stream' --data-binary "@$B2M" \
        "$URL/api/programmatic/graphql" > "$O/$1.code" 2>"$O/$1.err" || echo 000 > "$O/$1.code"
}
start() { PROBLEMS=""; }
verdict() { if [ -z "$PROBLEMS" ]; then pass "$1 $2"; else fail "$1 $2:$PROBLEMS"; fi; }
expect_status() { [ "$(cat "$O/$1.code")" = "$2" ] || PROBLEMS="$PROBLEMS status $(cat "$O/$1.code"), want $2;"; }
hdr() { # id, name: the value of a response header, or -
    local v
    v="$(tr -d '\r' < "$O/$1.h" | awk -v h="$(echo "$2" | tr 'A-Z' 'a-z')" 'tolower($1) == h ":" { $1 = ""; sub(/^ /, ""); print; exit }')"
    echo "${v:--}"
}
expect_header() { [ "$(hdr "$1" "$2")" = "$3" ] || PROBLEMS="$PROBLEMS $2 [$(hdr "$1" "$2")], want [$3];"; }
expect_body_file() { cmp -s "$O/$1.b" "$2" || PROBLEMS="$PROBLEMS body [$(head -c 80 "$O/$1.b" | tr '\n' ' ')], want $(basename "$2");"; }
stub_lines() { awk -v t="$1" '$1 == t { $1 = ""; sub(/^ /, ""); printf "%s%s", (n++ ? "; " : ""), $0 }' "$LOG"; }
expect_log() { # id, lines
    local got
    got="$(stub_lines "$1")"
    [ "$got" = "$2" ] || PROBLEMS="$PROBLEMS stand-in log [$got], want [$2];"
}
CHECK='GET /api/programmatic/upload/check 0 auth'
UPLOAD='POST /api/programmatic/graphql 2097152 auth'
UPLOAD_ANSWER="{\"bytes\":2097152,\"sha256\":\"$B2M_SHA\"}"
REFUSED_503='{"error":"upload_check_unavailable","error_description":"this ReARM backend does not answer the upload key check; upgrade the backend or set UPLOAD_KEY_CHECK=false on the UI"}'

echo "-- every 2xx answer of the check admits the upload, marker or not: the check, then the whole upload"
for a in 200-m 200-n 201-n 202-m 204-n 206-n 299-n; do
    id="admit-$a"
    send "$id" "stub-answer-$a"
    start; expect_status "$id" 200
    printf '%s' "$UPLOAD_ANSWER" > "$WORK/expect-$id"; expect_body_file "$id" "$WORK/expect-$id"
    expect_log "$id" "$CHECK; $UPLOAD"
    verdict ANSWER "the check answers ${a%-*} (marker: ${a#*-}): admitted, the upload arrives whole"
done

echo "-- every other answer of the check, 401 and 403 apart, is 500 with the generic page and nothing reaches the backend"
for a in 301-n 304-n 307-m 400-m 402-n 404-m 404-n 405-n 408-n 413-n 429-m 500-n 501-m 502-m 503-n 504-n; do
    id="refuse-$a"
    send "$id" "stub-answer-$a"
    start; expect_status "$id" 500; expect_header "$id" Content-Type text/html
    expect_header "$id" Location -; expect_header "$id" Retry-After -; expect_header "$id" WWW-Authenticate -
    expect_body_file "$id" "$GENERIC"; expect_log "$id" "$CHECK"
    verdict ANSWER "the check answers ${a%-*} (marker: ${a#*-}): 500 with the generic page, nothing upstream"
done
send reset stub-reset
start; expect_status reset 500; expect_header reset Content-Type text/html; expect_body_file reset "$GENERIC"; expect_log reset "$CHECK"
verdict ANSWER "the check closes the connection without answering: 500 with the generic page, nothing upstream"

echo "-- 403: nginx's 403 page, with or without the marker, nothing reaches the backend"
for a in 403-m 403-n; do
    id="forbidden-$a"
    send "$id" "stub-answer-$a"
    start; expect_status "$id" 403; expect_header "$id" Content-Type text/html
    expect_body_file "$id" "$PAGES/403.html"; expect_log "$id" "$CHECK"
    verdict ANSWER "the check answers 403 (marker: ${a#*-}): the 403 page, nothing upstream"
done

echo "-- 401: the marker decides between the backend's own refusal and the 503 remedy answer"
send unauth-n stub-answer-401-n
start; expect_status unauth-n 503; expect_header unauth-n Content-Type application/json
printf '%s' "$REFUSED_503" > "$WORK/expect-503"; expect_body_file unauth-n "$WORK/expect-503"; expect_log unauth-n "$CHECK"
verdict ANSWER "the check answers 401 without the marker: 503 with the remedy text, nothing upstream"
send unauth-m stub-answer-401-m
start; expect_status unauth-m 401; expect_header unauth-m Content-Type application/json; expect_log unauth-m "$CHECK"
verdict ANSWER "the check answers 401 with the marker (no refusal headers): 401, nothing upstream"

if [ "$FAILED" = 0 ]; then echo "upload-check-answers: all rows ok"; else echo "upload-check-answers: FAILED"; exit 1; fi
