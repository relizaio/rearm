#!/usr/bin/env bash
# TPF-288: more rows for the UI nginx template, in the same set-up as upload-paths.sh (the nginx image
# ui/Dockerfile ships, the real nginx_start.sh, upload-stub.js behind it). Where upload-paths.sh checks
# what the rules do, this script checks the edges around them, each with literal expectations:
#   - which spellings of a path are the programmatic upload path and which only look like it;
#   - the headers nginx sends upstream with the check and with the upload;
#   - that the per-client upload limit counts the TCP peer and not a header the client sends;
#   - the start script's values at the edges of what it accepts and refuses.
#
#   bash ui/nginx/test/upload-spellings.sh
#
# Needs docker and a curl. Host ports are picked by docker, on 127.0.0.1 only. Takes about a minute.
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

SUFFIX="tpf288s-$$-$RANDOM"
NET="net-$SUFFIX"
STUB="stub-$SUFFIX"
UI="ui-$SUFFIX"
UI_LIMIT="uilimit-$SUFFIX"
UI_DOWN="uidown-$SUFFIX"
UI_ACCEPTED="uiaccepted-$SUFFIX"
REFUSED="uirefused-$SUFFIX"
WORK="$(mktemp -d)"
O="$WORK/out"
cleanup() {
    docker rm -f "$STUB" "$UI" "$UI_LIMIT" "$UI_DOWN" "$UI_ACCEPTED" "$REFUSED" >/dev/null 2>&1 || true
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
declare -A URL
for c in "$UI" "$UI_LIMIT" "$UI_DOWN"; do
    URL[$c]="http://127.0.0.1:$(host_port "$c" 80)"
    wait_for "$c" "${URL[$c]}/error_pages/generic.html" 200
done

FAILED=0
pass() { echo "ok   $*"; }
fail() { echo "FAIL $*"; FAILED=1; }
send() { # id, container, method, path, curl args ...: leaves $O/<id>.code and .b; the id is the stand-in's tag
    local id="$1" c="$2" method="$3" path="$4"
    shift 4
    curl -sS --max-time 120 -o "$O/$id.b" -w '%{http_code}' -X "$method" -H "X-Stub-Tag: $id" "$@" "${URL[$c]}$path" \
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
# The headers the stand-in saw for one request line of this id: host, x-forwarded-for, x-forwarded-proto,
# connection, content-length and transfer-encoding (- for absent), then the HTTP version. The address of the
# TCP peer, whatever the docker network makes it, is written PEER.
expect_headers() { # id, "<method> <path>", expected
    local got
    got="$(awk -v t="$1" -v mp="$2" '$1 == t && ($2 " " $3) == mp { $1 = ""; $2 = ""; $3 = ""; sub(/^ +/, ""); print }' "$HEADERS" \
        | sed -E 's/(xff=([0-9.]+, )?)[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+/\1PEER/' | tr '\n' '|')"
    [ "$got" = "$3|" ] || PROBLEMS="$PROBLEMS headers of $2 [${got%|}], want [$3];"
}
start() { PROBLEMS=""; }
verdict() { if [ -z "$PROBLEMS" ]; then pass "$1 $2"; else fail "$1 $2:$PROBLEMS"; fi; }

CHECK='/api/programmatic/upload/check'
PROG='/api/programmatic/graphql'
OCTET=(-H 'Content-Type: application/octet-stream')
GOOD=(-H 'Authorization: Bearer stub-good')

echo "-- the size limits at the byte: 1 MiB on every other path, 8 MiB (MAX_BODY_SIZE=8M here) on the two upload paths"
for n in 1048576 1048577 8388608 8388609; do head -c "$n" /dev/urandom > "$WORK/body/b$n"; done
send t1444b-a "$UI" POST /api/x "${OCTET[@]}" --data-binary "@$WORK/body/b1048576"
start; expect_status t1444b-a 200; expect_log t1444b-a "POST /api/x 1048576 noauth"
verdict T-1444 "exactly 1048576 bytes to /api/x: accepted"
send t1444b-b "$UI" POST /api/x "${OCTET[@]}" --data-binary "@$WORK/body/b1048577"
start; expect_status t1444b-b 413; expect_body_file t1444b-b "$GENERIC"; expect_log t1444b-b ""
verdict T-1444 "1048577 bytes to /api/x: 413 with the generic page"
send t1445b-a "$UI" POST "$PROG" "${GOOD[@]}" "${OCTET[@]}" --data-binary "@$WORK/body/b8388608"
start; expect_status t1445b-a 200; expect_log t1445b-a "GET $CHECK 0 auth; POST $PROG 8388608 auth"
verdict T-1445 "exactly 8388608 bytes to $PROG with a valid credential: accepted after one check"
send t1445b-b "$UI" POST "$PROG" "${GOOD[@]}" "${OCTET[@]}" --data-binary "@$WORK/body/b8388609"
start; expect_status t1445b-b 413; expect_body_file t1445b-b "$GENERIC"; expect_log t1445b-b ""
verdict T-1445 "8388609 bytes to $PROG: 413 with the generic page, before any check"
send t1445b-c "$UI" POST /graphql "${OCTET[@]}" --data-binary "@$WORK/body/b8388608"
start; expect_status t1445b-c 200; expect_log t1445b-c "POST /graphql 8388608 noauth"
verdict T-1445 "exactly 8388608 bytes to /graphql: accepted"
send t1445b-d "$UI" POST /graphql "${OCTET[@]}" --data-binary "@$WORK/body/b8388609"
start; expect_status t1445b-d 413; expect_body_file t1445b-d "$GENERIC"; expect_log t1445b-d ""
verdict T-1445 "8388609 bytes to /graphql: 413 with the generic page"

head -c 7340032 /dev/urandom > "$WORK/body/b7m"
send t1440c "$UI" POST "$PROG" "${OCTET[@]}" --data-binary "@$WORK/body/b7m"
start; expect_status t1440c 401; expect_log t1440c "GET $CHECK 0 noauth"
verdict T-1440 "7 MiB (declared) to $PROG, no Authorization: the refusal, not nginx's 413 (the internal locations take MAX_BODY_SIZE)"
for p in "$PROG" /graphql; do
    id="t1449c-$(basename "$p")"
    send "$id" "$UI_DOWN" POST "$p" "${GOOD[@]}" "${OCTET[@]}" --data-binary "@$WORK/body/b7m"
    start
    if [ "$p" = "$PROG" ]; then expect_status "$id" 500; expect_body_file "$id" "$GENERIC"; else
        expect_status "$id" 502; expect_body_file "$id" "$PAGES/server_down.html"; fi
    verdict T-1449 "backend down, 7 MiB to $p: the branded page of nginx's own error, not a bare 413"
done

echo "-- spellings that only look like the programmatic upload path keep 1m (T-1444)"
i=0
for p in /api/programmatic/GraphQL /api/programmatic/graphql.json /api/programmatic/graphqlx \
        /api/programmatic/x/graphql '/api/programmatic/graphql;x=1' /api/programmatic/graphql%2F \
        /v1/api/programmatic/graphql /GraphQL /Api/programmatic/graphql; do
    i=$((i + 1))
    send "t1444s-$i" "$UI" POST "$p" "${OCTET[@]}" --data-binary "@$B2M"
    start; expect_status "t1444s-$i" 413; expect_body_file "t1444s-$i" "$GENERIC"; expect_log "t1444s-$i" ""
    verdict T-1444 "2 MiB to $p: 413 with the generic page, nothing upstream"
done

echo "-- spellings nginx resolves to the programmatic upload path are checked like it (D1)"
i=0
for p in /api/programmatic/%67raphql //api/programmatic/graphql '/api/programmatic/graphql?x=1' \
        /api/programmatic/./graphql /api/x/../programmatic/graphql; do
    i=$((i + 1))
    send "t1444r-$i" "$UI" POST "$p" "${OCTET[@]}" --path-as-is --data-binary "@$B2M"
    start; expect_status "t1444r-$i" 401; expect_log "t1444r-$i" "GET $CHECK 0 noauth"
    verdict T-1444 "2 MiB to $p, no Authorization: the check refuses it, nothing stored"
done

echo "-- /graphql is a prefix location: its sub-paths take the upload size, with no check (T-1444)"
for p in /graphql/x /graphqlx; do
    id="t1444g-$(basename "$p")"
    send "$id" "$UI" POST "$p" "${OCTET[@]}" --data-binary "@$B2M"
    start; expect_status "$id" 200; expect_log "$id" "POST $p 2097152 noauth"
    verdict T-1444 "2 MiB to $p: reaches the stand-in, no check"
done

echo "-- the error pages location answers like the SPA location for a path that is no page (D10)"
send t1444e "$UI" GET /error_pages/no-such-page.html
start; expect_status t1444e 200; printf '%s' '<!doctype html><title>tpf288-spa</title>' > "$WORK/spa"; expect_body_file t1444e "$WORK/spa"
verdict T-1444 "GET /error_pages/no-such-page.html: the SPA shell, as from location /"

echo "-- the two internal locations are not reachable from outside (T-1439)"
for p in /_upload_check /_upload_refused; do
    id="t1439-$(basename "$p")"
    send "$id" "$UI" GET "$p" -H 'Authorization: Bearer stub-good'
    start; expect_status "$id" 404; expect_log "$id" ""
    verdict T-1439 "GET $p from a client: 404, nothing upstream"
done

echo "-- the headers nginx sends upstream with the check and with the upload (T-1441)"
send t1441h "$UI" POST "$PROG" "${GOOD[@]}" "${OCTET[@]}" -H 'X-Forwarded-For: 203.0.113.9' \
    -H 'X-Forwarded-Proto: https' --data-binary "@$B2M"
start; expect_status t1441h 200
expect_headers t1441h "GET $CHECK" 'host=127.0.0.1 xff=203.0.113.9, PEER proto=https conn=- cl=- te=- ver=1.1'
expect_headers t1441h "POST $PROG" 'host=127.0.0.1 xff=203.0.113.9, PEER proto=https conn=- cl=2097152 te=- ver=1.1'
verdict T-1441 "Content-Length 2 MiB: the check has no length and no body, both carry Host, X-Forwarded-For (client then peer) and Proto"
send t1443h "$UI" POST "$PROG" "${GOOD[@]}" "${OCTET[@]}" -H 'Transfer-Encoding: chunked' -T "$B2M"
start; expect_status t1443h 200
expect_headers t1443h "GET $CHECK" 'host=127.0.0.1 xff=PEER proto=- conn=- cl=- te=- ver=1.1'
verdict T-1443 "chunked 2 MiB: the check has neither a length nor a Transfer-Encoding, the client's X-Forwarded-For absent"

echo "-- the upload limit counts the TCP peer, not a header the client sends (T-1446)"
BG=()
for n in 1 2 3; do
    send "t1446s-$n" "$UI_LIMIT" POST "$PROG" "${GOOD[@]}" "${OCTET[@]}" -H "X-Forwarded-For: 198.51.100.$n" \
        -H 'X-Stub-Delay-Ms: 4000' --data-binary "@$B2M" &
    BG+=($!)
done
for p in "${BG[@]}"; do wait "$p"; done
codes="$(for n in 1 2 3; do printf '%s\n' "$(cat "$O/t1446s-$n.code")"; done | sort | tr '\n' ' ')"
start
[ "$codes" = "200 200 429 " ] || PROBLEMS="$PROBLEMS statuses [$codes], want [200 200 429 ];"
verdict T-1446 "three uploads at once, each with another X-Forwarded-For, limit 2: two 200, one 429"

echo "-- the start script at the edges of what it accepts (T-1451)"
answers() { # url: true once it answers 200 (20 tries, half a second apart)
    local i
    for i in $(seq 1 20); do
        [ "$(curl -s -o /dev/null -w '%{http_code}' "$1" || true)" = 200 ] && return 0
        sleep 0.5
    done
    return 1
}
count() { grep -cE -- "$2" "$1" || true; }
accepted() { # description, line regexp, wanted count, docker run -e arguments ...
    local what="$1" line="$2" want="$3" n
    shift 3
    run_ui "$UI_ACCEPTED" "$@"
    URL[$UI_ACCEPTED]="http://127.0.0.1:$(host_port "$UI_ACCEPTED" 80)"
    if ! answers "${URL[$UI_ACCEPTED]}/error_pages/generic.html"; then
        fail "T-1451 (b) $what: the container did not start: $(docker logs "$UI_ACCEPTED" 2>&1 | tr '\n' ' ' | head -c 200)"
        docker rm -f "$UI_ACCEPTED" >/dev/null 2>&1 || true
        return 0
    fi
    docker exec "$UI_ACCEPTED" cat /etc/nginx/conf.d/default.conf > "$O/accepted.conf"
    docker rm -f "$UI_ACCEPTED" >/dev/null 2>&1 || true
    n="$(count "$O/accepted.conf" "$line")"
    if [ "$n" = "$want" ]; then pass "T-1451 (b) $what: nginx started, [$line] $n times"; else fail "T-1451 (b) $what: [$line] $n times, want $want"; fi
}
for v in 1k 1K 2m 1M 1g 1G; do
    accepted "MAX_BODY_SIZE=$v" "^ *client_max_body_size $v;\$" 5 -e "MAX_BODY_SIZE=$v"
done
accepted "MAX_CONCURRENT_UPLOADS_PER_CLIENT=65535" '^ *limit_conn uploads 65535;$' 2 -e MAX_CONCURRENT_UPLOADS_PER_CLIENT=65535
accepted "MAX_BODY_SIZE=0 (no limit, as in nginx)" '^ *client_max_body_size 0;$' 5 -e MAX_BODY_SIZE=0
accepted "MAX_BODY_SIZE=1K" '^ *client_max_body_size 1K;$' 5 -e MAX_BODY_SIZE=1K
accepted "MAX_BODY_SIZE=0050M" '^ *client_max_body_size 0050M;$' 5 -e MAX_BODY_SIZE=0050M
accepted "MAX_CONCURRENT_UPLOADS_PER_CLIENT=9" '^ *limit_conn uploads 9;$' 2 -e MAX_CONCURRENT_UPLOADS_PER_CLIENT=9
accepted "MAX_CONCURRENT_UPLOADS_PER_CLIENT=65000" '^ *limit_conn uploads 65000;$' 2 -e MAX_CONCURRENT_UPLOADS_PER_CLIENT=65000
refused() { # variable, value, message after the variable name
    local var="$1" v="$2" msg="$3" status=0
    ui_args -e "$var=$v"
    timeout 60 docker run --rm --name "$REFUSED" "${UI_ARGS[@]}" "$IMAGE" /nginx_start.sh \
        >"$O/refused.out" 2>"$O/refused.err" || status=$?
    docker rm -f "$REFUSED" >/dev/null 2>&1 || true
    if [ "$status" != 0 ] && [ "$(cat "$O/refused.err")" = "nginx_start.sh: $var $msg; got: $v" ] && [ ! -s "$O/refused.out" ]; then
        pass "T-1451 (c) $var=[$v] refused: exit $status and the one-line message"
    else
        fail "T-1451 (c) $var=[$v]: exit $status, stdout [$(head -c 120 "$O/refused.out" | tr '\n' ' ')], stderr [$(tr '\n' ' ' < "$O/refused.err")]"
    fi
}
for v in 50b 5kb 50MM k G ' 50M' 0x10 '5 0'; do
    refused MAX_BODY_SIZE "$v" 'must be a number followed by at most one of the units k K m M g G'
done
for v in 100000 99999999999999999999 007 ' 5' 0x10; do
    refused MAX_CONCURRENT_UPLOADS_PER_CLIENT "$v" 'must be a whole number from 1 to 65535, digits only'
done
for v in tru True false1 ' true' yes; do
    refused UPLOAD_KEY_CHECK "$v" 'must be true or false'
done

if [ "$FAILED" = 0 ]; then echo "upload-spellings: all rows ok"; else echo "upload-spellings: FAILED"; exit 1; fi
