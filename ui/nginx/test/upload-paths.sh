#!/usr/bin/env bash
# TPF-288: runs the UI nginx template through the nginx image ui/Dockerfile ships and through the real
# nginx_start.sh, in front of a backend and Keycloak stand-in (upload-stub.js), and checks the upload
# rules: request bodies over 1m only on the two upload paths (/api/programmatic/graphql and /graphql),
# up to MAX_BODY_SIZE; at most MAX_CONCURRENT_UPLOADS_PER_CLIENT large uploads at once per client
# address (429 over it); and on the programmatic upload path a credential check by the backend before
# nginx reads a large body, the backend's refusal relayed to the client, a 503 when the backend does
# not answer the check, and UPLOAD_KEY_CHECK=false to switch the check off. A large request is one of
# 1,000,000 bytes or more, one with no declared length (chunked), or one on any protocol but HTTP/1.x.
#
#   bash ui/nginx/test/upload-paths.sh
#
# NGINX_TEMPLATE overrides the template under test, for example to see the rows the old template
# fails: git show origin/main:ui/nginx/default.conf.template > /tmp/main.conf.template, then
# NGINX_TEMPLATE=/tmp/main.conf.template bash ui/nginx/test/upload-paths.sh
# Needs docker and a curl with HTTP2 among its features. Host ports are picked by docker, on 127.0.0.1
# only. Takes about two minutes.
set -eu

TEST_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
UI_DIR="$(cd "$TEST_DIR/../.." && pwd)"
TEMPLATE="${NGINX_TEMPLATE:-$UI_DIR/nginx/default.conf.template}"
TEMPLATE="$(cd "$(dirname "$TEMPLATE")" && pwd)/$(basename "$TEMPLATE")"
PAGES="$UI_DIR/public/error_pages"

IMAGE="$(sed -n 's/^FROM \(nginx:[^ ]*\) AS runtime-base$/\1/p' "$UI_DIR/Dockerfile")"
if [ -z "$IMAGE" ]; then
    echo "FAIL: no 'FROM nginx:... AS runtime-base' line in $UI_DIR/Dockerfile" >&2
    exit 1
fi
NODE_IMAGE="$(sed -n 's/^FROM \(node:[^ ]*\) AS build-stage$/\1/p' "$UI_DIR/Dockerfile")"
if [ -z "$NODE_IMAGE" ]; then
    echo "FAIL: no 'FROM node:... AS build-stage' line in $UI_DIR/Dockerfile" >&2
    exit 1
fi
# T-1457 needs HTTP/2 from curl: a curl without it fails the script rather than skipping the row.
if ! curl --version | grep -i '^features:' | grep -qw HTTP2; then
    echo "FAIL: this curl has no HTTP2 feature (curl --version); T-1457 needs it" >&2
    exit 1
fi
echo "image:    $IMAGE"
echo "node:     $NODE_IMAGE"
echo "template: $TEMPLATE"

SUFFIX="tpf288-$$-$RANDOM"
NET="net-$SUFFIX"
STUB="stub-$SUFFIX"
UI="ui-$SUFFIX"
UI_LIMIT="uilimit-$SUFFIX"
UI_OFF="uioff-$SUFFIX"
UI_DOWN_ON="uidownon-$SUFFIX"
UI_DOWN_OFF="uidownoff-$SUFFIX"
UI_H2="uih2-$SUFFIX"
UI_DEFAULTS="uidefaults-$SUFFIX"
UI_ACCEPTED="uiaccepted-$SUFFIX"
REFUSED="uirefused-$SUFFIX"
WORK="$(mktemp -d)"
O="$WORK/out"

cleanup() {
    docker rm -f "$STUB" "$UI" "$UI_LIMIT" "$UI_OFF" "$UI_DOWN_ON" "$UI_DOWN_OFF" "$UI_H2" "$UI_DEFAULTS" \
        "$UI_ACCEPTED" "$REFUSED" >/dev/null 2>&1 || true
    docker network rm "$NET" >/dev/null 2>&1 || true
    rm -rf "$WORK"
}
trap cleanup EXIT

# The document root: the branded pages and a stand-in SPA shell, readable by nginx's worker. The
# stand-in's log directory, writable by its container.
SPA='<!doctype html><title>tpf288-spa</title>'
mkdir -p "$WORK/html/error_pages" "$O" "$WORK/stub" "$WORK/body" "$WORK/expect"
cp "$PAGES"/* "$WORK/html/error_pages/"
printf '%s' "$SPA" > "$WORK/html/index.html"
chmod -R a+rX "$WORK"
chmod a+rwx "$WORK/stub"
GENERIC="$PAGES/generic.html"
SERVER_DOWN="$PAGES/server_down.html"
LOG="$WORK/stub/stub.log"

# Bodies: random bytes, so that a byte count and a SHA-256 the stand-in reports prove the body whole.
body() { # name, bytes
    head -c "$2" /dev/urandom > "$WORK/body/$1"
    echo "$WORK/body/$1"
}
B100="$(body b100 100)"
B10K="$(body b10k 10240)"
B512K="$(body b512k 524288)"
B999999="$(body b999999 999999)"
B1000000="$(body b1000000 1000000)"
B2M="$(body b2m 2097152)"
B4M="$(body b4m 4194304)"
B6M="$(body b6m 6291456)"
B9M="$(body b9m 9437184)"

# The template with HTTP/2 switched on in the main server (T-1457); the shipped template stays as it is.
H2_TEMPLATE="$WORK/h2.conf.template"
awk '{ print } /^    listen       80 default_server;$/ { print "    http2 on;"; n++ } END { if (n != 1) exit 1 }' \
    "$TEMPLATE" > "$H2_TEMPLATE" || { echo "FAIL: no main server listen line in $TEMPLATE" >&2; exit 1; }
chmod a+r "$H2_TEMPLATE"

docker pull -q "$IMAGE" >/dev/null
docker pull -q "$NODE_IMAGE" >/dev/null
docker network create "$NET" >/dev/null

host_port() { # container, container port -> the 127.0.0.1 port docker published it on
    docker port "$1" "$2/tcp" | sed -n 's/^127\.0\.0\.1:\([0-9]*\)$/\1/p' | head -n 1
}

# Waits until url answers status: 20 tries, half a second apart. Prints the logs and exits otherwise.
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

# 1. The stand-in first, so the UI's first upstream connection never fails: a refused connection marks
#    the upstream down for ten seconds (max_fails 1) and would turn rows red.
docker run -d --name "$STUB" --network "$NET" \
    -v "$TEST_DIR/upload-stub.js:/stub/upload-stub.js:ro" -v "$WORK/stub:/log" -e STUB_LOG=/log/stub.log \
    -p 127.0.0.1::8086 -p 127.0.0.1::9080 "$NODE_IMAGE" node /stub/upload-stub.js >/dev/null
wait_for "$STUB" "http://127.0.0.1:$(host_port "$STUB" 8086)/" 200
wait_for "$STUB" "http://127.0.0.1:$(host_port "$STUB" 9080)/" 200

# 2. The UI nginx through the real start script. REARM_PRODUCT_VERSION is not set, so the script's
#    sed -i over the UI assets does not run against the read-only mount. Extra docker run arguments
#    follow the name; with -d the container runs detached, without it the run waits for the exit.
ui_args() { # template, extra docker run arguments ...
    local template="$1"
    shift
    UI_ARGS=(--network "$NET"
        -v "$UI_DIR/nginx/nginx.conf:/etc/nginx/nginx.conf:ro"
        -v "$template:/etc/nginx/templates/default.conf.template:ro"
        -v "$UI_DIR/nginx/nginx_start.sh:/nginx_start.sh:ro"
        -v "$WORK/html:/usr/share/nginx/html:ro"
        -e HUB_HOST="$STUB" -e KEYCLOAK_HOST="$STUB" -e KEYCLOAK_PORT=9080
        -e KEYCLOAK_ADMIN_ACCESS= -e KEYCLOAK_RELIZA_ADMIN_ACCESS=
        "$@" --entrypoint /bin/sh)
}
run_ui() { # name, template, extra docker run arguments ...
    local name="$1"
    shift
    ui_args "$@"
    docker run -d --name "$name" "${UI_ARGS[@]}" -p 127.0.0.1::80 "$IMAGE" /nginx_start.sh >/dev/null
}
UP=(-e HUB_PORT=8086)
# Nothing listens on 8099: the connection is refused, as for a stopped backend pod.
DOWN=(-e HUB_PORT=8099)
run_ui "$UI" "$TEMPLATE" "${UP[@]}" -e MAX_BODY_SIZE=8M
run_ui "$UI_LIMIT" "$TEMPLATE" "${UP[@]}" -e MAX_BODY_SIZE=8M -e MAX_CONCURRENT_UPLOADS_PER_CLIENT=2
run_ui "$UI_OFF" "$TEMPLATE" "${UP[@]}" -e MAX_BODY_SIZE=8M -e MAX_CONCURRENT_UPLOADS_PER_CLIENT=2 -e UPLOAD_KEY_CHECK=false
run_ui "$UI_DOWN_ON" "$TEMPLATE" "${DOWN[@]}" -e MAX_BODY_SIZE=8M
run_ui "$UI_DOWN_OFF" "$TEMPLATE" "${DOWN[@]}" -e MAX_BODY_SIZE=8M -e UPLOAD_KEY_CHECK=false
run_ui "$UI_H2" "$H2_TEMPLATE" "${UP[@]}" -e MAX_BODY_SIZE=8M
run_ui "$UI_DEFAULTS" "$TEMPLATE" "${UP[@]}"
declare -A URL
ALL_UI=("$UI" "$UI_LIMIT" "$UI_OFF" "$UI_DOWN_ON" "$UI_DOWN_OFF" "$UI_H2" "$UI_DEFAULTS")
for c in "${ALL_UI[@]}"; do
    URL[$c]="http://127.0.0.1:$(host_port "$c" 80)"
done
for c in "${ALL_UI[@]}"; do
    wait_for "$c" "${URL[$c]}/error_pages/generic.html" 200
done

FAILED=0
pass() { echo "ok   $*"; }
fail() { echo "FAIL $*"; FAILED=1; }

# send <id> <container> <method> <path> [curl args ...]: one request, tagged with its id for the
# stand-in's log. Leaves $O/<id>.code, .time, .ver (status, seconds, HTTP version), .hb (the last
# header block, names lower-cased, CR removed) and .b (the body).
send() {
    local id="$1" c="$2" method="$3" path="$4"
    shift 4
    local how=(-X "$method")
    [ "$method" = HEAD ] && how=(-I)
    local w
    if ! w="$(curl -sS --max-time 120 -D "$O/$id.h" -o "$O/$id.b" -w '%{http_code} %{time_total} %{http_version}' "${how[@]}" \
            -H "X-Stub-Tag: $id" "$@" "${URL[$c]}$path" 2>"$O/$id.err")"; then
        echo "curl error: $(tr '\n' ' ' < "$O/$id.err")" > "$O/$id.curl"
    fi
    set -- $w
    echo "${1:-000}" > "$O/$id.code"
    echo "${2:-0}" > "$O/$id.time"
    echo "${3:-}" > "$O/$id.ver"
    awk '/^HTTP\//{ n++; delete lines } { sub(/\r$/, ""); i = index($0, ":")
        if (i) lines[n] = lines[n] tolower(substr($0, 1, i - 1)) substr($0, i) "\n"; else lines[n] = lines[n] $0 "\n" }
        END { printf "%s", lines[n] }' "$O/$id.h" > "$O/$id.hb"
}

# The assertions of one request collect their problems in PROBLEMS; verdict prints the row.
expect_status() { [ "$(cat "$O/$1.code")" = "$2" ] || PROBLEMS="$PROBLEMS status $(cat "$O/$1.code"), want $2;"; }
header_values() { awk -v n="$2" '{ i = index($0, ":"); if (i && substr($0, 1, i - 1) == n) { v = substr($0, i + 1); sub(/^[ \t]+/, "", v); print v } }' "$O/$1.hb"; }
expect_header() { # id, name (lower case), value
    local got
    got="$(header_values "$1" "$2" | tr '\n' '|')"
    [ "$got" = "$3|" ] || PROBLEMS="$PROBLEMS header $2 [${got%|}], want [$3];"
}
expect_no_header() { # id, name (lower case)
    local got
    got="$(header_values "$1" "$2" | tr '\n' '|')"
    [ -z "$got" ] || PROBLEMS="$PROBLEMS header $2 [${got%|}], want none;"
}
expect_body_file() { cmp -s "$O/$1.b" "$2" || PROBLEMS="$PROBLEMS body [$(head -c 120 "$O/$1.b" | tr '\n' ' ')], want $(basename "$2");"; }
expect_body() { # id, text
    printf '%s' "$2" > "$WORK/expect/$1"
    expect_body_file "$1" "$WORK/expect/$1"
}
# The stand-in's upload answer for a body file: its byte count and SHA-256.
expect_upload() { # id, body file
    local want
    want="{\"bytes\":$(wc -c < "$2" | tr -d ' '),\"sha256\":\"$(sha256sum "$2" | cut -d' ' -f1)\"}"
    expect_body "$1" "$want"
}
# The lines the stand-in logged for this request, in order, as <method> <path> <bytes> <auth|noauth>
# joined by "; " (empty when nothing reached it).
stub_lines() { awk -v t="$1" '$1 == t { $1 = ""; sub(/^ /, ""); printf "%s%s", (n++ ? "; " : ""), $0 }' "$LOG"; }
expect_log() { # id, lines ("" for none)
    local got
    got="$(stub_lines "$1")"
    [ "$got" = "$2" ] || PROBLEMS="$PROBLEMS stand-in log [$got], want [$2];"
}
expect_faster() { # id, seconds
    awk -v t="$(cat "$O/$1.time")" -v m="$2" 'BEGIN { exit (t < m) ? 0 : 1 }' \
        || PROBLEMS="$PROBLEMS took $(cat "$O/$1.time")s, want under $2s;"
}
start() { PROBLEMS=""; [ -f "$O/$1.curl" ] && PROBLEMS=" $(cat "$O/$1.curl");" || true; }
verdict() { # row, description
    if [ -z "$PROBLEMS" ]; then pass "$1 $2"; else fail "$1 $2:$PROBLEMS"; fi
}

REFUSED_BODY='{"error":"invalid_token","error_description":"stub refusal"}'
LIMITED_BODY='{"error":"Rate limit exceeded"}'
UNAVAILABLE_BODY='{"error":"upload_check_unavailable","error_description":"this ReARM backend does not answer the upload key check; upgrade the backend or set UPLOAD_KEY_CHECK=false on the UI"}'
CHECK='/api/programmatic/upload/check'
PROG='/api/programmatic/graphql'
GOOD=(-H 'Authorization: Bearer stub-good')
OCTET=(-H 'Content-Type: application/octet-stream')
NO_EXPECT=(-H 'Expect:')
CHUNKED=(-H 'Transfer-Encoding: chunked')
short() { case "$1" in "$PROG") echo prog ;; /graphql) echo gql ;; *) basename "$1" ;; esac; }

# The relayed 401 of the stand-in's refusal, for a request without Authorization.
expect_relayed_401() { # id
    expect_status "$1" 401
    expect_header "$1" www-authenticate 'Bearer realm="rearm"'
    expect_header "$1" cache-control no-store
    expect_header "$1" x-rate-limit-remaining 42
    expect_header "$1" content-type application/json
    expect_no_header "$1" retry-after
    expect_body "$1" "$REFUSED_BODY"
}

echo "-- a refused large upload is answered with the backend's refusal before its body is read (T-1440)"
send t1440a "$UI" POST "$PROG" "${OCTET[@]}" --data-binary "@$B2M"
start t1440a; expect_relayed_401 t1440a; expect_log t1440a "GET $CHECK 0 noauth"
verdict T-1440 "(a) 2 MiB, no Authorization, with Expect: 100-continue"
send t1440a2 "$UI" POST "$PROG" "${OCTET[@]}" "${NO_EXPECT[@]}" --data-binary "@$B2M"
start t1440a2; expect_relayed_401 t1440a2; expect_log t1440a2 "GET $CHECK 0 noauth"
verdict T-1440 "(a) 2 MiB, no Authorization, without Expect"
send t1440b "$UI" POST "$PROG" "${OCTET[@]}" "${NO_EXPECT[@]}" --limit-rate 64k --data-binary "@$B4M"
start t1440b; expect_relayed_401 t1440b; expect_log t1440b "GET $CHECK 0 noauth"; expect_faster t1440b 10
verdict T-1440 "(b) 4 MiB at 64 KiB/s, without Expect: answered in $(cat "$O/t1440b.time")s"
send t1440b2 "$UI" POST "$PROG" "${OCTET[@]}" --limit-rate 64k --data-binary "@$B4M"
start t1440b2; expect_relayed_401 t1440b2; expect_log t1440b2 "GET $CHECK 0 noauth"; expect_faster t1440b2 10
verdict T-1440 "(b) 4 MiB at 64 KiB/s, with Expect: answered in $(cat "$O/t1440b2.time")s"

echo "-- a valid credential's upload arrives whole after one check (T-1441)"
send t1441 "$UI" POST "$PROG" "${GOOD[@]}" "${OCTET[@]}" --data-binary "@$B6M"
start t1441; expect_status t1441 200; expect_upload t1441 "$B6M"
expect_log t1441 "GET $CHECK 0 auth; POST $PROG 6291456 auth"
verdict T-1441 "6 MiB with a valid credential"

echo "-- small requests make no check call (T-1442)"
for b in "$B10K" "$B999999"; do
    id="t1442a-$(basename "$b")"
    send "$id" "$UI" POST "$PROG" "${OCTET[@]}" --data-binary "@$b"
    start "$id"; expect_status "$id" 200; expect_upload "$id" "$b"
    expect_log "$id" "POST $PROG $(wc -c < "$b" | tr -d ' ') noauth"
    verdict T-1442 "(a) $(wc -c < "$b" | tr -d ' ') bytes, no Authorization: the stand-in's answer, no check"
done
send t1442a-b1000000 "$UI" POST "$PROG" "${OCTET[@]}" --data-binary "@$B1000000"
start t1442a-b1000000; expect_relayed_401 t1442a-b1000000; expect_log t1442a-b1000000 "GET $CHECK 0 noauth"
verdict T-1442 "(a) 1000000 bytes, no Authorization: checked and refused"
BACKEND_JSON='{"stub":"backend"}'
for m in GET DELETE; do
    send "t1442b-$m" "$UI" "$m" "$PROG"
    start "t1442b-$m"; expect_status "t1442b-$m" 200; expect_body "t1442b-$m" "$BACKEND_JSON"
    expect_log "t1442b-$m" "$m $PROG 0 noauth"
    verdict T-1442 "(b) $m without a length: the stand-in's answer, no check"
done
send t1442b-HEAD "$UI" HEAD "$PROG"
start t1442b-HEAD; expect_status t1442b-HEAD 200; expect_log t1442b-HEAD "HEAD $PROG 0 noauth"
verdict T-1442 "(b) HEAD without a length: the stand-in's answer, no check"
send t1442b-post "$UI" POST "$PROG"
start t1442b-post; expect_status t1442b-post 200; expect_upload t1442b-post /dev/null
expect_log t1442b-post "POST $PROG 0 noauth"
verdict T-1442 "(b) POST without a body and without a length: the stand-in's answer, no check"
send t1442b-http10 "$UI" GET "$PROG" --http1.0
start t1442b-http10; expect_status t1442b-http10 200; expect_body t1442b-http10 "$BACKEND_JSON"
expect_log t1442b-http10 "GET $PROG 0 noauth"
verdict T-1442 "(b) GET over HTTP/1.0: the stand-in's answer, no check"
send t1442b-len0 "$UI" POST "$PROG" "${OCTET[@]}" --data-binary ''
start t1442b-len0; expect_status t1442b-len0 200; expect_upload t1442b-len0 /dev/null
expect_log t1442b-len0 "POST $PROG 0 noauth"
verdict T-1442 "(b) POST with Content-Length: 0: the stand-in's answer, no check"
FORM=(-H 'Content-Type: application/x-www-form-urlencoded' --data 'grant_type=client_credentials')
for p in /api/programmatic/token /api/programmatic/device/code; do
    id="t1442c-$(basename "$p")"
    send "$id" "$UI" POST "$p" "${FORM[@]}"
    start "$id"; expect_status "$id" 200; expect_body "$id" "$BACKEND_JSON"
    expect_log "$id" "POST $p 29 noauth"
    verdict T-1442 "(c) form POST to $p: the stand-in's answer, no check"
done

echo "-- a body with no declared length is large whatever its size (T-1443)"
send t1443-noauth "$UI" POST "$PROG" "${OCTET[@]}" "${CHUNKED[@]}" -T "$B2M"
start t1443-noauth; expect_relayed_401 t1443-noauth; expect_log t1443-noauth "GET $CHECK 0 noauth"
verdict T-1443 "chunked 2 MiB, no Authorization: checked and refused"
send t1443-good "$UI" POST "$PROG" "${GOOD[@]}" "${OCTET[@]}" "${CHUNKED[@]}" -T "$B2M"
start t1443-good; expect_status t1443-good 200; expect_upload t1443-good "$B2M"
expect_log t1443-good "GET $CHECK 0 auth; POST $PROG 2097152 auth"
verdict T-1443 "chunked 2 MiB with a valid credential: arrives whole after one check"
send t1443-small "$UI" POST "$PROG" "${OCTET[@]}" "${CHUNKED[@]}" -T "$B100"
start t1443-small; expect_relayed_401 t1443-small; expect_log t1443-small "GET $CHECK 0 noauth"
verdict T-1443 "chunked 100 bytes, no Authorization: checked and refused"

echo "-- 1m on every other location, the prefix included; /graphql keeps the upload size (T-1444)"
KEYCLOAK_JSON='{"stub":"keycloak"}'
OTHER_PATHS=(/api/programmatic/token /api/programmatic/v1/webhook/a/b /api/programmatic/graphql/ /api/x /v1/x
    /tea/v1/x /.well-known/tea /kauth/realms/Reliza/x /kauth/admin/realms/Reliza/x /)
i=0
for p in "${OTHER_PATHS[@]}"; do
    i=$((i + 1))
    send "t1444-big-$i" "$UI" POST "$p" "${OCTET[@]}" --data-binary "@$B2M"
    start "t1444-big-$i"; expect_status "t1444-big-$i" 413; expect_header "t1444-big-$i" content-type text/html
    expect_body_file "t1444-big-$i" "$GENERIC"; expect_log "t1444-big-$i" ""
    verdict T-1444 "2 MiB to $p: 413 with the generic page, nothing upstream"
    send "t1444-small-$i" "$UI" POST "$p" "${OCTET[@]}" --data-binary "@$B512K"
    start "t1444-small-$i"
    case "$p" in
        /kauth/*) expect_status "t1444-small-$i" 200; expect_body "t1444-small-$i" "$KEYCLOAK_JSON"
            expect_log "t1444-small-$i" "POST $p 524288 noauth" ;;
        /) # As before this change: nginx's 405 for a POST to the static SPA, with the generic page.
            expect_status "t1444-small-$i" 405; expect_body_file "t1444-small-$i" "$GENERIC"
            expect_log "t1444-small-$i" "" ;;
        *) expect_status "t1444-small-$i" 200; expect_body "t1444-small-$i" "$BACKEND_JSON"
            expect_log "t1444-small-$i" "POST $p 524288 noauth" ;;
    esac
    verdict T-1444 "512 KiB to $p: answered as before"
done
send t1444-graphql "$UI" POST /graphql "${OCTET[@]}" --data-binary "@$B2M"
start t1444-graphql; expect_status t1444-graphql 200; expect_upload t1444-graphql "$B2M"
expect_log t1444-graphql "POST /graphql 2097152 noauth"
verdict T-1444 "2 MiB to /graphql without a credential: arrives whole, no check"

echo "-- MAX_BODY_SIZE bounds the upload paths, before the check (T-1445)"
for p in "$PROG" /graphql; do
    for who in noauth good; do
        id="t1445-$(short "$p")-$who"
        auth=()
        [ "$who" = good ] && auth=("${GOOD[@]}")
        send "$id" "$UI" POST "$p" ${auth[@]+"${auth[@]}"} "${OCTET[@]}" --data-binary "@$B9M"
        start "$id"; expect_status "$id" 413; expect_header "$id" content-type text/html
        expect_body_file "$id" "$GENERIC"; expect_log "$id" ""
        verdict T-1445 "9 MiB to $p ($who): 413 with the generic page, no check, nothing upstream"
    done
done

echo "-- at most MAX_CONCURRENT_UPLOADS_PER_CLIENT large uploads at once, small ones not counted (T-1446)"
SLOW=(-H 'X-Stub-Delay-Ms: 4000')
# bg_send <id> ...: send in the background; wait_all waits for every one started.
BG=()
bg_send() { send "$@" & BG+=($!); }
wait_all() { local p; for p in "${BG[@]}"; do wait "$p"; done; BG=(); }
# Three at once: two answered, one refused with 429 and no check call.
three_at_once() { # row, container, extra curl args ...
    local row="$1" c="$2" n codes
    shift 2
    for n in 1 2 3; do bg_send "$row-$n" "$c" POST "$PROG" "$@" "${SLOW[@]}" "${OCTET[@]}" --data-binary "@$B2M"; done
    wait_all
    codes="$(for n in 1 2 3; do cat "$O/$row-$n.code"; done | sort | tr '\n' ' ')"
    PROBLEMS=""
    [ "$codes" = "200 200 429 " ] || PROBLEMS="$PROBLEMS statuses [$codes], want [200 200 429 ];"
    for n in 1 2 3; do
        if [ "$(cat "$O/$row-$n.code")" = 429 ]; then
            expect_header "$row-$n" content-type text/html; expect_body_file "$row-$n" "$GENERIC"; expect_log "$row-$n" ""
        fi
    done
}
three_at_once t1446a "$UI_LIMIT" "${GOOD[@]}"
verdict T-1446 "(a) three 2 MiB uploads at once with the limit at 2: two 200, one 429 with the generic page, no check for it"
bg_send t1446b-1 "$UI_LIMIT" POST "$PROG" "${GOOD[@]}" "${SLOW[@]}" "${OCTET[@]}" --data-binary "@$B2M"
bg_send t1446b-2 "$UI_LIMIT" POST /graphql "${SLOW[@]}" "${OCTET[@]}" --data-binary "@$B2M"
sleep 1
send t1446b-3 "$UI_LIMIT" POST /graphql "${OCTET[@]}" --data-binary "@$B2M"
wait_all
start t1446b-3; expect_status t1446b-3 429; expect_body_file t1446b-3 "$GENERIC"; expect_log t1446b-3 ""
expect_status t1446b-1 200; expect_status t1446b-2 200
verdict T-1446 "(b) one on each upload path, then a third to /graphql: 429 (one count for both paths)"
bg_send t1446c-1 "$UI_LIMIT" POST "$PROG" "${GOOD[@]}" "${SLOW[@]}" "${OCTET[@]}" --data-binary "@$B2M"
bg_send t1446c-2 "$UI_LIMIT" POST /graphql "${SLOW[@]}" "${OCTET[@]}" --data-binary "@$B2M"
sleep 1
PROBLEMS=""
for p in "$PROG" /graphql; do
    for n in $(seq 1 10); do
        id="t1446c-small-$(short "$p")-$n"
        send "$id" "$UI_LIMIT" POST "$p" "${OCTET[@]}" --data-binary "@$B10K"
        expect_status "$id" 200; expect_upload "$id" "$B10K"
    done
    for n in $(seq 1 5); do
        id="t1446c-get-$(short "$p")-$n"
        send "$id" "$UI_LIMIT" GET "$p"
        expect_status "$id" 200; expect_body "$id" "$BACKEND_JSON"
    done
done
# Still full: a large one now is refused, so the small ones above were sent while the limit was full.
send t1446c-full "$UI_LIMIT" POST /graphql "${OCTET[@]}" --data-binary "@$B2M"
expect_status t1446c-full 429
wait_all
expect_status t1446c-1 200; expect_status t1446c-2 200
verdict T-1446 "(c) while two are in flight: twenty 10 KiB POSTs and ten GETs without a length answered, none 429"
send t1446d "$UI_LIMIT" POST "$PROG" "${GOOD[@]}" "${OCTET[@]}" --data-binary "@$B2M"
start t1446d; expect_status t1446d 200; expect_upload t1446d "$B2M"
verdict T-1446 "(d) after they finished: one more large upload is 200 (the slots were released)"

echo "-- a rate-limited check reaches the client as the limiter's answer (T-1447)"
send t1447 "$UI" POST "$PROG" -H 'Authorization: Bearer stub-limited' "${OCTET[@]}" --data-binary "@$B2M"
start t1447; expect_status t1447 429; expect_header t1447 retry-after 7; expect_body t1447 "$LIMITED_BODY"
expect_header t1447 content-type application/json; expect_no_header t1447 www-authenticate
expect_log t1447 "GET $CHECK 0 auth"
verdict T-1447 "2 MiB with a rate-limited credential: 429 with Retry-After and the limiter's body"

echo "-- a backend without the check, and a failing check (T-1448)"
send t1448-old "$UI" POST "$PROG" -H 'Authorization: Bearer stub-old' "${OCTET[@]}" --data-binary "@$B2M"
start t1448-old; expect_status t1448-old 503; expect_header t1448-old content-type application/json
expect_body t1448-old "$UNAVAILABLE_BODY"; expect_log t1448-old "GET $CHECK 0 auth"
verdict T-1448 "a refusal without the marker: 503 with the fixed JSON, nothing upstream"
send t1448-broken "$UI" POST "$PROG" -H 'Authorization: Bearer stub-broken' "${OCTET[@]}" --data-binary "@$B2M"
start t1448-broken; expect_status t1448-broken 500; expect_header t1448-broken content-type text/html
expect_body_file t1448-broken "$GENERIC"; expect_log t1448-broken "GET $CHECK 0 auth"
verdict T-1448 "a failing check: 500 with the generic page, nothing upstream"
send t1448-method "$UI" POST "$PROG" -H 'Authorization: Bearer stub-method' "${OCTET[@]}" --data-binary "@$B2M"
start t1448-method; expect_status t1448-method 500; expect_header t1448-method content-type text/html
expect_no_header t1448-method allow
expect_body_file t1448-method "$GENERIC"; expect_log t1448-method "GET $CHECK 0 auth"
verdict T-1448 "a check answering 405 with the marker and Allow: GET: 500 with the generic page, nothing upstream"
send t1448-forbidden "$UI" POST "$PROG" -H 'Authorization: Bearer stub-forbidden' "${OCTET[@]}" --data-binary "@$B2M"
start t1448-forbidden; expect_status t1448-forbidden 403; expect_header t1448-forbidden content-type text/html
expect_body_file t1448-forbidden "$PAGES/403.html"; expect_log t1448-forbidden "GET $CHECK 0 auth"
verdict T-1448 "a check answering 403: nginx's 403 page, nothing upstream"
# The marker is read on the refusal path only: on the allow path the backend is trusted, so a 2xx
# without the marker admits the upload like a 204 (the template's comment on /_upload_check says so).
send t1448-nomarker "$UI" POST "$PROG" -H 'Authorization: Bearer stub-ok-nomarker' "${OCTET[@]}" --data-binary "@$B2M"
start t1448-nomarker; expect_status t1448-nomarker 200; expect_upload t1448-nomarker "$B2M"
expect_log t1448-nomarker "GET $CHECK 0 auth; POST $PROG 2097152 auth"
verdict T-1448 "a check answering 200 without the marker: admitted, the upload arrives whole after one check"

echo "-- nginx's own errors for a large upload keep their pages (T-1449)"
for c in "$UI_DOWN_OFF" "$UI_DOWN_ON"; do
    for p in "$PROG" /graphql; do
        id="t1449-${c%%-*}-$(short "$p")"
        send "$id" "$c" POST "$p" "${GOOD[@]}" "${OCTET[@]}" --data-binary "@$B2M"
        start "$id"; expect_header "$id" content-type text/html
        if [ "$c" = "$UI_DOWN_ON" ] && [ "$p" = "$PROG" ]; then
            expect_status "$id" 500; expect_body_file "$id" "$GENERIC"
            verdict T-1449 "backend down, check on, $p: 500 with the generic page"
        else
            expect_status "$id" 502; expect_body_file "$id" "$SERVER_DOWN"
            verdict T-1449 "backend down, ${c%%-*}, $p: 502 with the server-down page"
        fi
    done
done

echo "-- UPLOAD_KEY_CHECK=false turns off the check only (T-1450)"
send t1450-noauth "$UI_OFF" POST "$PROG" "${OCTET[@]}" --data-binary "@$B2M"
start t1450-noauth; expect_status t1450-noauth 200; expect_upload t1450-noauth "$B2M"
expect_log t1450-noauth "POST $PROG 2097152 noauth"
verdict T-1450 "2 MiB without a credential reaches the stand-in, no check"
send t1450-9m "$UI_OFF" POST "$PROG" "${OCTET[@]}" --data-binary "@$B9M"
start t1450-9m; expect_status t1450-9m 413; expect_body_file t1450-9m "$GENERIC"; expect_log t1450-9m ""
verdict T-1450 "9 MiB: 413"
three_at_once t1450c "$UI_OFF" "${GOOD[@]}"
verdict T-1450 "three 2 MiB uploads at once with the limit at 2: two 200, one 429"

echo "-- the start script: defaults, accepted and refused values (T-1451)"
docker exec "$UI_DEFAULTS" cat /etc/nginx/conf.d/default.conf > "$O/defaults.conf"
count() { grep -cE -- "$2" "$1" || true; }
PROBLEMS=""
n="$(count "$O/defaults.conf" '^ *client_max_body_size 1m;$')"
[ "$n" = 6 ] || PROBLEMS="$PROBLEMS client_max_body_size 1m; $n times, want 6 (the server's and the five of MAX_BODY_SIZE);"
n="$(count "$O/defaults.conf" '[$][{](MAX_BODY_SIZE|MAX_CONCURRENT_UPLOADS_PER_CLIENT|UPLOAD_KEY_CHECK_URI)[}]')"
[ "$n" = 0 ] || PROBLEMS="$PROBLEMS $n lines still name a placeholder;"
n="$(count "$O/defaults.conf" '^ *limit_conn uploads 50;$')"
[ "$n" = 2 ] || PROBLEMS="$PROBLEMS limit_conn uploads 50; $n times, want 2;"
n="$(count "$O/defaults.conf" '^ *auth_request /_upload_check;$')"
[ "$n" = 1 ] || PROBLEMS="$PROBLEMS auth_request /_upload_check; $n times, want 1;"
verdict T-1451 "(a) no variable set: 1m in the five places, limit 50 twice, the check on"
send t1451a "$UI_DEFAULTS" POST "$PROG" "${GOOD[@]}" "${OCTET[@]}" --data-binary "@$B2M"
start t1451a; expect_status t1451a 413; expect_body_file t1451a "$GENERIC"; expect_log t1451a ""
verdict T-1451 "(a) no variable set: a 2 MiB upload is 413"
# accepted <description> <wanted line in the render, a regular expression> <wanted count> <docker run -e args ...>
accepted() {
    local what="$1" line="$2" want="$3" n
    shift 3
    run_ui "$UI_ACCEPTED" "$TEMPLATE" "${UP[@]}" "$@"
    URL[$UI_ACCEPTED]="http://127.0.0.1:$(host_port "$UI_ACCEPTED" 80)"
    wait_for "$UI_ACCEPTED" "${URL[$UI_ACCEPTED]}/error_pages/generic.html" 200
    docker exec "$UI_ACCEPTED" cat /etc/nginx/conf.d/default.conf > "$O/accepted.conf"
    docker rm -f "$UI_ACCEPTED" >/dev/null 2>&1 || true
    n="$(count "$O/accepted.conf" "$line")"
    if [ "$n" = "$want" ]; then pass "T-1451 (b) $what: nginx started, [$line] $n times"; else fail "T-1451 (b) $what: [$line] $n times, want $want"; fi
}
for v in 50M 50m 512k 1G 1048576; do
    accepted "MAX_BODY_SIZE=$v" "^ *client_max_body_size $v;\$" 5 -e "MAX_BODY_SIZE=$v"
done
for v in 1 65535; do
    accepted "MAX_CONCURRENT_UPLOADS_PER_CLIENT=$v" "^ *limit_conn uploads $v;\$" 2 -e "MAX_CONCURRENT_UPLOADS_PER_CLIENT=$v"
done
accepted "UPLOAD_KEY_CHECK=true" '^ *auth_request /_upload_check;$' 1 -e UPLOAD_KEY_CHECK=true
accepted "UPLOAD_KEY_CHECK=false" '^ *auth_request off;$' 1 -e UPLOAD_KEY_CHECK=false
# UPLOAD_KEY_CHECK_URI is the script's, never the environment's.
accepted "UPLOAD_KEY_CHECK=false with UPLOAD_KEY_CHECK_URI=/x set" '^ *auth_request off;$' 1 \
    -e UPLOAD_KEY_CHECK=false -e UPLOAD_KEY_CHECK_URI=/x
accepted "UPLOAD_KEY_CHECK unset with UPLOAD_KEY_CHECK_URI=off set" '^ *auth_request /_upload_check;$' 1 \
    -e UPLOAD_KEY_CHECK_URI=off
# refused <variable> <value> <message after the variable name>
refused() {
    local var="$1" v="$2" msg="$3" status=0
    ui_args "$TEMPLATE" "${UP[@]}" -e "$var=$v"
    timeout 60 docker run --rm --name "$REFUSED" "${UI_ARGS[@]}" "$IMAGE" /nginx_start.sh \
        >"$O/refused.out" 2>"$O/refused.err" || status=$?
    docker rm -f "$REFUSED" >/dev/null 2>&1 || true
    local want="nginx_start.sh: $var $msg; got: $v"
    if [ "$status" != 0 ] && [ "$(cat "$O/refused.err")" = "$want" ] && [ ! -s "$O/refused.out" ]; then
        pass "T-1451 (c) $var=[$v] refused: exit $status and the one-line message"
    else
        fail "T-1451 (c) $var=[$v]: exit $status, stdout [$(head -c 120 "$O/refused.out" | tr '\n' ' ')], stderr [$(tr '\n' ' ' < "$O/refused.err")]"
    fi
}
for v in 50MB M 1.5M -1 '50 M' '50M;'; do
    refused MAX_BODY_SIZE "$v" 'must be a number followed by at most one of the units k K m M g G'
done
for v in 0 05 65536 -1 1.5 ten '5;'; do
    refused MAX_CONCURRENT_UPLOADS_PER_CLIENT "$v" 'must be a whole number from 1 to 65535, digits only'
done
for v in on off TRUE 1 no; do
    refused UPLOAD_KEY_CHECK "$v" 'must be true or false'
done

echo "-- with HTTP/2 enabled on a copy of the template, nothing is small (T-1457)"
PROBLEMS=""
[ "$(grep -cx '    http2 on;' "$H2_TEMPLATE")" = 1 ] || PROBLEMS="$PROBLEMS the copy has no http2 on line;"
verdict T-1457 "the copy with http2 on started (the pinned image has the HTTP/2 module)"
H2=(--http2-prior-knowledge)
expect_h2() { [ "$(cat "$O/$1.ver")" = 2 ] || PROBLEMS="$PROBLEMS HTTP version [$(cat "$O/$1.ver")], want 2;"; }
send t1457a "$UI_H2" POST "$PROG" "${H2[@]}" "${OCTET[@]}" -T - < "$B2M"
start t1457a; expect_h2 t1457a; expect_relayed_401 t1457a; expect_log t1457a "GET $CHECK 0 noauth"
verdict T-1457 "(a) HTTP/2, 2 MiB from standard input without a length, no Authorization: checked and refused"
send t1457b "$UI_H2" POST "$PROG" "${H2[@]}" "${GOOD[@]}" "${OCTET[@]}" -T - < "$B2M"
start t1457b; expect_h2 t1457b; expect_status t1457b 200; expect_upload t1457b "$B2M"
expect_log t1457b "GET $CHECK 0 auth; POST $PROG 2097152 auth"
verdict T-1457 "(b) HTTP/2, 2 MiB without a length, valid credential: arrives whole after one check"
send t1457c "$UI_H2" POST "$PROG" "${H2[@]}" "${OCTET[@]}" --data-binary "@$B10K"
start t1457c; expect_h2 t1457c; expect_relayed_401 t1457c; expect_log t1457c "GET $CHECK 0 noauth"
verdict T-1457 "(c) HTTP/2, 10 KiB with its length, no Authorization: checked and refused"
send t1457d "$UI_H2" GET "$PROG" "${H2[@]}"
start t1457d; expect_h2 t1457d; expect_relayed_401 t1457d; expect_log t1457d "GET $CHECK 0 noauth"
verdict T-1457 "(d) HTTP/2, GET, no Authorization: checked and refused"

if [ "$FAILED" -ne 0 ]; then
    echo "upload-paths: FAILED"
    exit 1
fi
echo "upload-paths: all rows ok"
