#!/usr/bin/env python3
"""TPF-288: the upload documentation says what the configuration does.

Usage: python3 check_ui_upload_docs.py        (run from anywhere in a checkout)

Every number, status code, name and path is a literal below, searched for
in two places that have to agree: the words that describe it (the
"Upload limit (HTTP 413)" section of documentation_site/docs/integrations/
rearmcli.md, the comments of the chart's values.yaml) and the file that
does it (ui/nginx/default.conf.template, ui/nginx/nginx_start.sh, the chart,
the compose file). Changing a number in one place without the other fails
here. Prints OK or the failures; exit 1 on any failure.
"""
import os
import re
import sys

ROOT = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', '..', '..', '..'))


def read(rel):
    with open(os.path.join(ROOT, rel)) as f:
        return f.read()


failures = 0


def fail(msg):
    global failures
    failures += 1
    print('FAIL', msg)


def need(label, text, phrases):
    for p in phrases:
        if p not in text:
            fail('%s lacks [%s]' % (label, p))


md = read('documentation_site/docs/integrations/rearmcli.md')
m = re.search(r'^### Upload limit \(HTTP 413\)\n(.*?)(?=^### )', md, re.S | re.M)
if not m:
    fail('rearmcli.md has no section "Upload limit (HTTP 413)"')
    doc = ''
else:
    doc = re.sub(r'\s+', ' ', m.group(1))
values = read('deploy/helm/rearm-helm/values.yaml')
values_comments = re.sub(r'\s+', ' ', ' '.join(
    l.lstrip('# ').rstrip() for l in values.splitlines() if l.startswith('#')))
template = read('ui/nginx/default.conf.template')
start = read('ui/nginx/nginx_start.sh')
compose = read('deploy/docker-compose/docker-compose.yml')

need('rearmcli.md Upload limit section', doc, [
    'only on the two upload paths: `/api/programmatic/graphql`, which the CLI and API keys use, '
    'and `/graphql`, which the web UI uses. Every other path accepts 1 MB.',
    'that is requests of 1,000,000 bytes or more, or sent without a declared length',
    '`max_concurrent_uploads_per_client` (default `50`)',
    'One more is refused with **HTTP 429**',
    'A whole number from 1 to 65535.',
    '`MAX_CONCURRENT_UPLOADS_PER_CLIENT` of the `rearm-ui` service',
    '`upload_key_check` (default `true`)',
    'A rate-limited check is answered HTTP 429 with a `Retry-After` header',
    'large CLI uploads are refused with **HTTP 503** and the error `upload_check_unavailable`',
    'set `upload_key_check: false` until you do',
    '`UPLOAD_KEY_CHECK=false` on the `rearm-ui` service',
    '`true` or `false`.',
    'The Helm value `max_upload_size_in_MB` (default `50`)',
])
need('values.yaml comments', values_comments, [
    'accepts bodies of this size only on the two upload paths, /api/programmatic/graphql (the CLI '
    'and API keys) and /graphql (the UI); every other path accepts 1 MB.',
    'Large uploads (1,000,000 bytes or more, or sent without a declared length)',
    'one more is refused with HTTP 429',
    'A whole number from 1 to 65535',
    'A whole number from 1 to 65535: the UI container refuses to start on anything else.',
    '(HTTP 401, as from the backend)',
    'refused with HTTP 503 and the error upload_check_unavailable',
    'set false until it is',
    'true or false.',
])
# The same facts in the files that act on them.
need('default.conf.template', template, [
    '"~^HTTP/1\\.[01]\\|\\|[0-9]{0,6}$" 0;',      # six digits at most: under 1,000,000 bytes
    'client_max_body_size 1m;',                    # every other path
    'limit_conn_status 429;',
    'return 503 \'{"error":"upload_check_unavailable"',
    'return 429 $upload_refusal_body;',
    'return 401 $upload_refusal_body;',
    'location = /api/programmatic/graphql {',
    'location /graphql {',
])
need('nginx_start.sh', start, [
    "'') MAX_CONCURRENT_UPLOADS_PER_CLIENT=50 ;;",
    '-gt 65535',
    "'') MAX_BODY_SIZE=1m ;;",
    'KEY_CHECK_ON=true',
    'KEY_CHECK_OFF=false',
    'UPLOAD_KEY_CHECK=$KEY_CHECK_ON',
])
need('docker-compose.yml', compose, [
    '- MAX_CONCURRENT_UPLOADS_PER_CLIENT=50\n',
    '- UPLOAD_KEY_CHECK=true\n',
    '(HTTP 429 over it)',
    '(false for a backend without the check)',
])
# The numbers must not be anything else: no other figure for the large-request threshold or bounds.
for label, text in (('rearmcli.md Upload limit section', doc), ('values.yaml comments', values_comments)):
    for bad in ('65536', '10,000,000', '100,000 bytes', '(default `5`)', '(default `500`)'):
        if bad in text:
            fail('%s contains [%s]' % (label, bad))
for status in re.findall(r'HTTP (\d{3})', doc):
    if status not in ('413', '429', '503', '401'):
        fail('rearmcli.md Upload limit section names HTTP %s, which the configuration never answers here' % status)
for status in re.findall(r'HTTP (\d{3})', values_comments):
    if status not in ('413', '429', '503', '401', '504'):
        fail('values.yaml comments name HTTP %s' % status)

if failures:
    sys.exit(1)
print('OK')
