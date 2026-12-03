#!/usr/bin/env bash
# TPF-288: more rows for the UI nginx template, in the same set-up as upload-paths.sh (the nginx image
# ui/Dockerfile ships, the real nginx_start.sh, upload-stub.js behind it), each with literal expectations:
#   - the upload limit counts every client address apart (a second address is admitted while the first is full;
#     the second client is a container on the test network, and also 127.0.0.2 where nginx sees that apart);
#   - a check that never answers, or whose connection never completes, is refused with the generic 500 page
#     within the check's timeouts of 90 seconds, and nothing reaches the backend; a check that redirects is
#     refused the same way; a slow check (4 seconds) is waited for;
#   - the branded error pages carry the four security headers of the server, and the directory of the pages
#     answers with the branded 403 page, not the single page application.
#
#   bash ui/nginx/test/upload-clients.sh
#
# Needs docker and a curl. Host ports are picked by docker, on 127.0.0.1 only. Takes about two minutes (the two
# timeout rows wait for the real timeouts, in the background). The second client address is 127.0.0.2, which curl binds
# with --interface; where the docker network shows both addresses as one peer (the published port of a real docker
# host does), the row reports SKIP, not ok; the connect timeout row reports SKIP where the network refuses
# a connection to an unowned address at once, or ends the attempt before nginx's 90 seconds (rootless docker
# does after about 75; that row still requires the 500 page). The other rows are unaffected.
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

SUFFIX="tpf288c-$$-$RANDOM"
NET="net-$SUFFIX"
STUB="stub-$SUFFIX"
UI="ui-$SUFFIX"
UI_LIMIT="uilimit-$SUFFIX"
UI_DOWN="uidown-$SUFFIX"
UI_HOLE="uihole-$SUFFIX"
WORK="$(mktemp -d)"
O="$WORK/out"
cleanup() {
    docker rm -f "$STUB" "$UI" "$UI_LIMIT" "$UI_DOWN" "$UI_HOLE" "client-$SUFFIX" >/dev/null 2>&1 || true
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
HEADERS="$LOG.headers"
B2M="$WORK/body/b2m"
head -c 2097152 /dev/urandom > "$B2M"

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
ui_args() { # extra docker run arguments ...
    UI_ARGS=(--network "$NET"
        -v "$UI_DIR/nginx/nginx.conf:/etc/nginx/nginx.conf:ro"
        -v "$TEMPLATE:/etc/nginx/templates/default.conf.template:ro"
        -v "$UI_DIR/nginx/nginx_start.sh:/nginx_start.sh:ro"
        -v "$WORK/html:/usr/share/nginx/html:ro"
        -e HUB_HOST="$STUB" -e HUB_PORT=8086 -e KEYCLOAK_HOST="$STUB" -e KEYCLOAK_PORT=9080
        -e KEYCLOAK_ADMIN_ACCESS= -e KEYCLOAK_RELIZA_ADMIN_ACCESS=
        "$@" --entrypoint /bin/sh)
}
run_ui() { # name, extra docker run arguments ...
    local name="$1"
    shift
    ui_args "$@"
    docker run -d --name "$name" "${UI_ARGS[@]}" -p 127.0.0.1::80 "$IMAGE" /nginx_start.sh >/dev/null
}
run_ui "$UI" -e MAX_BODY_SIZE=8M
run_ui "$UI_LIMIT" -e MAX_BODY_SIZE=8M -e MAX_CONCURRENT_UPLOADS_PER_CLIENT=2
# Nothing listens on 8099: the connection is refused, as for a stopped backend pod.
run_ui "$UI_DOWN" -e MAX_BODY_SIZE=8M -e HUB_PORT=8099
# An address in the TEST-NET-1 block (RFC 5737) that nothing owns: where the network drops the packets, a
# connection to it never completes, as for a backend host that is gone.
run_ui "$UI_HOLE" -e MAX_BODY_SIZE=8M -e HUB_HOST=192.0.2.1
declare -A URL
for c in "$UI" "$UI_LIMIT" "$UI_DOWN" "$UI_HOLE"; do
    URL[$c]="http://127.0.0.1:$(host_port "$c" 80)"
    wait_for "$c" "${URL[$c]}/error_pages/generic.html" 200
done

FAILED=0
pass() { echo "ok   $*"; }
fail() { echo "FAIL $*"; FAILED=1; }
send() { # id, container, method, path, curl args ...: leaves $O/<id>.code, .b and .h; the id is the stand-in's tag
    local id="$1" c="$2" method="$3" path="$4"
    shift 4
    curl -sS --max-time 150 -D "$O/$id.h" -o "$O/$id.b" -w '%{http_code}' -X "$method" -H "X-Stub-Tag: $id" "$@" "${URL[$c]}$path" \
        > "$O/$id.code" 2>"$O/$id.err" || echo 000 > "$O/$id.code"
}
expect_status() { [ "$(cat "$O/$1.code")" = "$2" ] || PROBLEMS="$PROBLEMS status $(cat "$O/$1.code"), want $2;"; }
expect_body_file() { cmp -s "$O/$1.b" "$2" || PROBLEMS="$PROBLEMS body [$(head -c 80 "$O/$1.b" | tr '\n' ' ')], want $(basename "$2");"; }
stub_lines() { awk -v t="$1" '$1 == t { $1 = ""; sub(/^ /, ""); printf "%s%s", (n++ ? "; " : ""), $0 }' "$LOG"; }
expect_log() { # id, lines
    local got
    got="$(stub_lines "$1")"
    [ "$got" = "$2" ] || PROBLEMS="$PROBLEMS stand-in log [$got], want [$2];"
}
hdr() { # id, header-name: the value of a response header of the answer, or -
    local v
    v="$(tr -d '\r' < "$O/$1.h" | awk -v h="$(echo "$2" | tr 'A-Z' 'a-z')" 'tolower($1) == h ":" { $1 = ""; sub(/^ /, ""); print; exit }')"
    echo "${v:--}"
}
expect_header() { # id, name, value
    [ "$(hdr "$1" "$2")" = "$3" ] || PROBLEMS="$PROBLEMS $2 [$(hdr "$1" "$2")], want [$3];"
}
# The address nginx saw as the peer of the request line of this id: the last address of x-forwarded-for.
peer_of() { # id, "<method> <path>"
    awk -v t="$1" -v mp="$2" '$1 == t && ($2 " " $3) == mp { for (i = 4; i <= NF; i++) if ($i ~ /^xff=/) { v = $i; sub(/^xff=/, "", v); print v; exit } }' "$HEADERS" \
        | sed -E 's/.*[^0-9.]//' | head -n 1
}
start() { PROBLEMS=""; }
verdict() { if [ -z "$PROBLEMS" ]; then pass "$1 $2"; else fail "$1 $2:$PROBLEMS"; fi; }

CHECK='/api/programmatic/upload/check'
PROG='/api/programmatic/graphql'
OCTET=(-H 'Content-Type: application/octet-stream')
GOOD=(-H 'Authorization: Bearer stub-good')
SLOW=(-H 'X-Stub-Delay-Ms: 4000')
BG=()
bg_send() { send "$@" & BG+=($!); }
# Like bg_send, and the second at which the answer arrived is left in $O/<id>.end.
bg_timed() { ( send "$@"; date +%s > "$O/$1.end" ) & BG+=($!); }
wait_all() { local p; for p in "${BG[@]}"; do wait "$p"; done; BG=(); }

# The hung check starts first and runs in the background through the other rows: 90 seconds of nginx's
# proxy_read_timeout on the check.
T0=$(date +%s)
bg_timed hung "$UI" POST "$PROG" -H 'Authorization: Bearer stub-hang' "${OCTET[@]}" --data-binary "@$B2M"
HUNG_PID="${BG[0]}"
BG=()
# Whether this network drops the packets sent to that address (the connection then hangs: 4 seconds pass) or refuses
# them at once (a sandbox without a route), seen from here with curl.
H0=$(date +%s)
curl -s -o /dev/null --connect-timeout 4 http://192.0.2.1:8086/ || true
HOLE_HANGS=0
[ $(($(date +%s) - H0)) -ge 3 ] && HOLE_HANGS=1
# And a check whose connection never completes: nginx's proxy_connect_timeout of 90 seconds on the check.
T3=$(date +%s)
bg_timed hole "$UI_HOLE" POST "$PROG" "${GOOD[@]}" "${OCTET[@]}" --data-binary "@$B2M"
HOLE_PID="${BG[0]}"
BG=()

echo "-- the upload limit counts each client address apart (limit 2 here)"
# A second client inside the test network: a container whose own address nginx sees, wherever the published
# port shows every host client as one peer (rootless docker does). It stays up; each request is a docker exec.
CLIENT="client-$SUFFIX"
docker run -d --name "$CLIENT" --network "$NET" "$NODE_IMAGE" node -e 'setInterval(() => {}, 1 << 30)' >/dev/null
# net_send <id> <method> <path> [body bytes]: from that container straight to the limit's nginx on port 80; leaves
# $O/<id>.code. The body, when given, is that many bytes with its length declared (a large upload from 1,000,000).
net_send() {
    docker exec -e TAG="$1" -e METHOD="$2" -e TARGET="http://$UI_LIMIT:80$3" -e BYTES="${4:-0}" "$CLIENT" node -e '
const http = require("http")
const body = Buffer.alloc(Number(process.env.BYTES), 120)
const headers = { "X-Stub-Tag": process.env.TAG, "Content-Type": "application/octet-stream" }
if (body.length) headers["Content-Length"] = body.length
const r = http.request(process.env.TARGET, { method: process.env.METHOD, headers }, res => {
    res.resume()
    res.on("end", () => console.log(res.statusCode))
})
r.on("error", () => console.log("000"))
r.end(body)' > "$O/$1.code" 2>"$O/$1.err" || echo 000 > "$O/$1.code"
}
# The peer address nginx sees for each client, from small requests (small requests are not counted).
send pr1 "$UI_LIMIT" GET /api/x
send pr2 "$UI_LIMIT" GET /api/x --interface 127.0.0.2
net_send pr3 GET /api/x
PEER1="$(peer_of pr1 "GET /api/x")"
PEER2="$(peer_of pr2 "GET /api/x")"
PEER3="$(peer_of pr3 "GET /api/x")"
bg_send c1-1 "$UI_LIMIT" POST /graphql "${SLOW[@]}" "${OCTET[@]}" --data-binary "@$B2M"
bg_send c1-2 "$UI_LIMIT" POST /graphql "${SLOW[@]}" "${OCTET[@]}" --data-binary "@$B2M"
sleep 1
send c1-same "$UI_LIMIT" POST /graphql "${OCTET[@]}" --data-binary "@$B2M"
send c1-other "$UI_LIMIT" POST /graphql "${OCTET[@]}" --interface 127.0.0.2 --data-binary "@$B2M"
net_send c1-net POST /graphql 2097152
send c1-same2 "$UI_LIMIT" POST /graphql "${OCTET[@]}" --data-binary "@$B2M"
wait_all
start; expect_status c1-1 200; expect_status c1-2 200; expect_status c1-same 429; expect_status c1-same2 429
verdict LIMIT "two slow uploads fill the limit of 2; a third from the same address is 429 (before and after the other clients)"
if [ -z "$PEER3" ] || [ "$PEER1" = "$PEER3" ]; then
    start; PROBLEMS=" nginx saw the peer [$PEER1] for the host and [$PEER3] for the container on the test network;"
    verdict LIMIT "a third upload from a container on the test network"
else
    start; expect_status c1-net 200
    expect_log c1-net "POST /graphql 2097152 noauth"
    verdict LIMIT "a third upload from a container on the test network ($PEER3, not $PEER1) is admitted: not counted with the first client"
fi
if [ -z "$PEER1" ] || [ -z "$PEER2" ] || [ "$PEER1" = "$PEER2" ]; then
    echo "SKIP LIMIT a third upload from another client address: nginx saw the peer [$PEER1] and [$PEER2] for the two clients, so a second client cannot be told apart in this set-up"
else
    start; expect_status c1-other 200
    verdict LIMIT "a third upload from another client address ($PEER2, not $PEER1) is admitted: not counted with the first client"
fi

echo "-- the branded error pages keep the security headers and the directory is not the single page application"
send p1a "$UI" GET /error_pages/generic.html
start; expect_status p1a 200
expect_header p1a X-Frame-Options "SAMEORIGIN"
expect_header p1a X-Content-Type-Options "nosniff"
expect_header p1a Referrer-Policy "strict-origin-when-cross-origin"
[ "$(hdr p1a Content-Security-Policy-Report-Only | cut -c1-24)" = "default-src 'self'; scri" ] \
    || PROBLEMS="$PROBLEMS Content-Security-Policy-Report-Only [$(hdr p1a Content-Security-Policy-Report-Only | cut -c1-24)];"
verdict PAGES "GET /error_pages/generic.html: the four security headers"
send p1b "$UI_DOWN" GET /api/x
start; expect_status p1b 502; expect_body_file p1b "$PAGES/server_down.html"
expect_header p1b X-Frame-Options "SAMEORIGIN"
expect_header p1b X-Content-Type-Options "nosniff"
expect_header p1b Referrer-Policy "strict-origin-when-cross-origin"
verdict PAGES "backend down, GET /api/x: the 502 page (an internal redirect into /error_pages/) carries the headers"
send p2 "$UI" GET /error_pages/
start; expect_status p2 403; expect_body_file p2 "$PAGES/403.html"
verdict PAGES "GET /error_pages/: the branded 403 page, not the single page application"

echo "-- a check that redirects or is slow"
send r1 "$UI" POST "$PROG" -H 'Authorization: Bearer stub-redirect' "${OCTET[@]}" --data-binary "@$B2M"
start; expect_status r1 500; expect_body_file r1 "$GENERIC"; expect_log r1 "GET $CHECK 0 auth"
verdict CHECK "a check answering 302: the upload is refused with 500 and the generic page, nothing reaches the backend"
send s1 "$UI" POST "$PROG" -H 'Authorization: Bearer stub-slow-good' "${OCTET[@]}" --data-binary "@$B2M"
start; expect_status s1 200; expect_log s1 "GET $CHECK 0 auth; POST $PROG 2097152 auth"
verdict CHECK "a check answering 204 after 4 seconds is waited for: the upload is admitted"

echo "-- a check that never answers (started at the top of the script, 90 seconds)"
wait "$HUNG_PID" || true
T1="$(cat "$O/hung.end" 2>/dev/null || echo 0)"
start; expect_status hung 500; expect_body_file hung "$GENERIC"; expect_log hung "GET $CHECK 0 auth"
[ $((T1 - T0)) -ge 85 ] || PROBLEMS="$PROBLEMS refused after $((T1 - T0)) s, want about 90;"
[ $((T1 - T0)) -le 120 ] || PROBLEMS="$PROBLEMS refused after $((T1 - T0)) s, want at most 120;"
verdict CHECK "a check that never answers: 500 with the generic page after $((T1 - T0)) s (the check's read timeout of 90), no upload upstream"

echo "-- a check whose connection never completes (started at the top of the script)"
wait "$HOLE_PID" || true
T2="$(cat "$O/hole.end" 2>/dev/null || echo 0)"
# Who ended the connection attempt: nginx's own connect timeout logs upstream timed out; a network that gives up
# first (rootless docker's user-mode network refuses after about 75 seconds) makes nginx log connect() failed.
HOLE_END="$(docker logs "$UI_HOLE" 2>&1 | grep 'while connecting to upstream' | head -n 1 || true)"
if [ "$HOLE_HANGS" = 0 ]; then
    echo "SKIP CHECK a check whose connection never completes: this network refuses a connection to 192.0.2.1 at once, so the connect timeout cannot be seen in this set-up"
elif ! printf '%s' "$HOLE_END" | grep -q 'upstream timed out'; then
    # The upload must still be refused with the 500 page; only the timing of nginx's timeout cannot be seen.
    start; expect_status hole 500; expect_body_file hole "$GENERIC"
    # nginx logged no connect timeout of its own, so the network must have ended the attempt before the 90 seconds:
    # a longer attempt that nginx did not time out is a connect timeout longer than 90.
    [ $((T2 - T3)) -lt 88 ] || PROBLEMS="$PROBLEMS the attempt lasted $((T2 - T3)) s and nginx logged no connect timeout of its own (want it logged at about 90, or the network to end the attempt before 88);"
    if [ -n "$PROBLEMS" ]; then
        verdict CHECK "a check whose connection the network ends first: 500 with the generic page"
    else
        echo "SKIP CHECK a check whose connection never completes: the network ended the attempt after $((T2 - T3)) s, before nginx's connect timeout of 90 (nginx logged: $(printf '%s' "$HOLE_END" | sed -E 's/.*\[error\] [0-9#]+: [*][0-9]+ //; s/, client:.*//')), so the timeout cannot be seen in this set-up; the upload was refused with 500 and the generic page"
    fi
else
    start; expect_status hole 500; expect_body_file hole "$GENERIC"
    [ $((T2 - T3)) -ge 85 ] || PROBLEMS="$PROBLEMS refused after $((T2 - T3)) s, want about 90;"
    [ $((T2 - T3)) -le 120 ] || PROBLEMS="$PROBLEMS refused after $((T2 - T3)) s, want at most 120;"
    verdict CHECK "a check whose connection never completes: 500 with the generic page after $((T2 - T3)) s (the check's connect timeout of 90)"
fi

if [ "$FAILED" = 0 ]; then echo "upload-clients: all rows ok"; else echo "upload-clients: FAILED"; exit 1; fi
