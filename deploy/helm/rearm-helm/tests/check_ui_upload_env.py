#!/usr/bin/env python3
"""TPF-288: checks the upload settings of the UI and backend containers in a rendered chart.

Usage: helm template ... | check_ui_upload_env.py CONCURRENT KEY_CHECK BODY_SIZE TIMEOUT UPLOAD_SIZE [FILE]

Reads helm template output (FILE or stdin) and requires exactly one rendered
container named rearm-ui and exactly one named rearm-backend. The rearm-ui
container has exactly one env entry each, with the keys name and value and a
string value, of MAX_CONCURRENT_UPLOADS_PER_CLIENT equal to CONCURRENT,
UPLOAD_KEY_CHECK equal to KEY_CHECK, MAX_BODY_SIZE equal to BODY_SIZE and
PROGRAMMATIC_API_TIMEOUT equal to TIMEOUT; the rearm-backend container has
exactly one such MAX_UPLOAD_SIZE equal to UPLOAD_SIZE. Prints OK or the
failures; exit 1 on any failure. Needs PyYAML.

Defaults: helm template rearm . -n rearm | python3 tests/check_ui_upload_env.py 50 true 50M 600 50MB
Set: helm template rearm . -n rearm --set max_concurrent_uploads_per_client=8 --set upload_key_check=false \\
    --set max_upload_size_in_MB=80 | python3 tests/check_ui_upload_env.py 8 false 80M 600 80MB
"""
import sys
import yaml

if len(sys.argv) not in (6, 7):
    print('usage: check_ui_upload_env.py CONCURRENT KEY_CHECK BODY_SIZE TIMEOUT UPLOAD_SIZE [FILE]')
    sys.exit(2)
concurrent, key_check, body_size, timeout, upload_size = sys.argv[1:6]
src = open(sys.argv[6]) if len(sys.argv) > 6 else sys.stdin
docs = [d for d in yaml.safe_load_all(src) if d]

UI_CONTAINER = 'rearm-ui'
BACKEND_CONTAINER = 'rearm-backend'

failures = 0


def fail(msg):
    global failures
    failures += 1
    print('FAIL', msg)


def pod_spec(doc):
    kind = doc.get('kind')
    if kind in ('Deployment', 'StatefulSet', 'DaemonSet', 'Job'):
        return doc['spec']['template']['spec']
    if kind == 'CronJob':
        return doc['spec']['jobTemplate']['spec']['template']['spec']
    return None


def containers(name):
    found = []
    for d in docs:
        pod = pod_spec(d)
        if not pod:
            continue
        for c in (pod.get('containers') or []) + (pod.get('initContainers') or []):
            if c.get('name') == name:
                found.append(c)
    return found


def check_env(container_name, expected):
    found = containers(container_name)
    if len(found) != 1:
        fail('expected one container named %s, found %d' % (container_name, len(found)))
        return
    env = found[0].get('env') or []
    for name, value in expected.items():
        entries = [e for e in env if e.get('name') == name]
        if len(entries) != 1:
            fail('%s: %d %s entries, expected 1' % (container_name, len(entries), name))
            continue
        entry = entries[0]
        if sorted(entry.keys()) != ['name', 'value']:
            fail('%s: %s entry has keys %s, expected [name, value]' % (container_name, name, sorted(entry.keys())))
        got = entry.get('value')
        if not isinstance(got, str):
            fail('%s: %s value %r is not a string' % (container_name, name, got))
        elif got != value:
            fail('%s: %s is %r, expected %r' % (container_name, name, got, value))


check_env(UI_CONTAINER, {
    'MAX_CONCURRENT_UPLOADS_PER_CLIENT': concurrent,
    'UPLOAD_KEY_CHECK': key_check,
    'MAX_BODY_SIZE': body_size,
    'PROGRAMMATIC_API_TIMEOUT': timeout,
})
check_env(BACKEND_CONTAINER, {'MAX_UPLOAD_SIZE': upload_size})

if failures:
    sys.exit(1)
print('OK')
