#!/usr/bin/env python3
"""TPF-288: pins the CE chart's upload settings, with every expected value written here as a literal.

Usage: python3 check_ui_upload_defaults.py        (needs helm on the PATH, and PyYAML)

Renders the chart with `helm template`: with its default values, with
--set max_concurrent_uploads_per_client=8 --set upload_key_check=false
--set max_upload_size_in_MB=80, with other valid values, and with the invalid limits
0 and 65536 (which the chart must pass on unchanged). In each render the rearm-ui container must have
exactly one env entry each (keys name and value, string values) of
MAX_CONCURRENT_UPLOADS_PER_CLIENT, UPLOAD_KEY_CHECK, MAX_BODY_SIZE and
PROGRAMMATIC_API_TIMEOUT, none named UPLOAD_KEY_CHECK_URI, and the rearm-backend
container exactly one MAX_UPLOAD_SIZE. It also reads values.yaml: the defaults
are the integer 50 and the boolean true, and the neighbouring defaults are
unchanged. Prints OK or the failures; exit 1 on any failure.
"""
import os
import subprocess
import sys
import yaml

CHART = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..')

RENDERS = [
    ('defaults', [], {
        'MAX_CONCURRENT_UPLOADS_PER_CLIENT': '50',
        'UPLOAD_KEY_CHECK': 'true',
        'MAX_BODY_SIZE': '50M',
        'PROGRAMMATIC_API_TIMEOUT': '600',
    }, '50MB'),
    ('set', ['--set', 'max_concurrent_uploads_per_client=8', '--set', 'upload_key_check=false',
             '--set', 'max_upload_size_in_MB=80'], {
        'MAX_CONCURRENT_UPLOADS_PER_CLIENT': '8',
        'UPLOAD_KEY_CHECK': 'false',
        'MAX_BODY_SIZE': '80M',
        'PROGRAMMATIC_API_TIMEOUT': '600',
    }, '80MB'),
    ('other-set', ['--set', 'max_concurrent_uploads_per_client=65535', '--set', 'upload_key_check=true',
                   '--set', 'programmatic_api_timeout_in_seconds=1200'], {
        'MAX_CONCURRENT_UPLOADS_PER_CLIENT': '65535',
        'UPLOAD_KEY_CHECK': 'true',
        'MAX_BODY_SIZE': '50M',
        'PROGRAMMATIC_API_TIMEOUT': '1200',
    }, '50MB'),
    # An invalid limit reaches the container as it is, so that nginx_start.sh refuses to start on it;
    # the chart must not replace it by a default of its own (values.yaml: "refuses to start").
    ('invalid-limit-zero', ['--set', 'max_concurrent_uploads_per_client=0'], {
        'MAX_CONCURRENT_UPLOADS_PER_CLIENT': '0',
        'UPLOAD_KEY_CHECK': 'true',
        'MAX_BODY_SIZE': '50M',
        'PROGRAMMATIC_API_TIMEOUT': '600',
    }, '50MB'),
    ('invalid-limit-too-big', ['--set', 'max_concurrent_uploads_per_client=65536'], {
        'MAX_CONCURRENT_UPLOADS_PER_CLIENT': '65536',
        'UPLOAD_KEY_CHECK': 'true',
        'MAX_BODY_SIZE': '50M',
        'PROGRAMMATIC_API_TIMEOUT': '600',
    }, '50MB'),
]

failures = 0


def fail(msg):
    global failures
    failures += 1
    print('FAIL', msg)


def containers(docs, name):
    found = []
    for d in docs:
        kind = d.get('kind')
        if kind in ('Deployment', 'StatefulSet', 'DaemonSet', 'Job'):
            pod = d['spec']['template']['spec']
        elif kind == 'CronJob':
            pod = d['spec']['jobTemplate']['spec']['template']['spec']
        else:
            continue
        for c in (pod.get('containers') or []) + (pod.get('initContainers') or []):
            if c.get('name') == name:
                found.append(c)
    return found


def check_env(label, docs, container_name, expected):
    found = containers(docs, container_name)
    if len(found) != 1:
        fail('%s: %d containers named %s, expected 1' % (label, len(found), container_name))
        return
    env = found[0].get('env') or []
    for name, value in expected.items():
        entries = [e for e in env if e.get('name') == name]
        if len(entries) != 1:
            fail('%s: %s has %d %s entries, expected 1' % (label, container_name, len(entries), name))
            continue
        if sorted(entries[0].keys()) != ['name', 'value']:
            fail('%s: %s entry %s has keys %s' % (label, container_name, name, sorted(entries[0].keys())))
        got = entries[0].get('value')
        if not isinstance(got, str) or got != value:
            fail('%s: %s %s is %r, expected the string %r' % (label, container_name, name, got, value))
    if container_name == 'rearm-ui' and [e for e in env if e.get('name') == 'UPLOAD_KEY_CHECK_URI']:
        fail('%s: rearm-ui sets UPLOAD_KEY_CHECK_URI; the start script owns it' % label)


for label, args, ui_env, backend_size in RENDERS:
    p = subprocess.run(['helm', 'template', 'rearm', CHART, '-n', 'rearm'] + args,
                       capture_output=True, text=True, timeout=120)
    if p.returncode != 0:
        fail('%s: helm template failed: %s' % (label, p.stderr.strip()[-300:]))
        continue
    docs = [d for d in yaml.safe_load_all(p.stdout) if d]
    check_env(label, docs, 'rearm-ui', ui_env)
    check_env(label, docs, 'rearm-backend', {'MAX_UPLOAD_SIZE': backend_size})

with open(os.path.join(CHART, 'values.yaml')) as f:
    values = yaml.safe_load(f)
for key, want in (('max_concurrent_uploads_per_client', 50), ('upload_key_check', True),
                  ('max_upload_size_in_MB', 50), ('programmatic_api_timeout_in_seconds', 600)):
    got = values.get(key)
    if got != want or type(got) is not type(want):
        fail('values.yaml: %s is %r, expected %r' % (key, got, want))

if failures:
    sys.exit(1)
print('OK')
