#!/usr/bin/env python3
"""TPF-288: checks the upload settings of the CE compose file.

Usage: python3 check_ui_upload_env.py [FILE]    (default: ../docker-compose.yml)

Requires the rearm-ui service to carry exactly one environment entry each of
MAX_BODY_SIZE=50M, PROGRAMMATIC_API_TIMEOUT=600,
MAX_CONCURRENT_UPLOADS_PER_CLIENT=50 and UPLOAD_KEY_CHECK=true, and none
named UPLOAD_KEY_CHECK_URI (the start script sets that one); requires the
rearm-core service to carry exactly one MAX_UPLOAD_SIZE=50MB. The expected
values are written here as literals on purpose. Prints OK or the failures;
exit 1 on any failure. Needs PyYAML.
"""
import os
import sys
import yaml

path = sys.argv[1] if len(sys.argv) > 1 else os.path.join(
    os.path.dirname(os.path.abspath(__file__)), '..', 'docker-compose.yml')
with open(path) as f:
    doc = yaml.safe_load(f)

failures = 0


def fail(msg):
    global failures
    failures += 1
    print('FAIL', msg)


def entries(service):
    svc = (doc.get('services') or {}).get(service)
    if not isinstance(svc, dict):
        fail('no service %s' % service)
        return []
    env = svc.get('environment') or []
    if not isinstance(env, list):
        fail('%s: environment is not a list of NAME=value strings' % service)
        return []
    return [str(e) for e in env]


def require(service, expected):
    env = entries(service)
    for want in expected:
        name = want.split('=', 1)[0]
        same = [e for e in env if e.split('=', 1)[0] == name]
        if same != [want]:
            fail('%s: entries named %s are %s, expected exactly [%s]' % (service, name, same, want))


require('rearm-ui', [
    'MAX_BODY_SIZE=50M',
    'PROGRAMMATIC_API_TIMEOUT=600',
    'MAX_CONCURRENT_UPLOADS_PER_CLIENT=50',
    'UPLOAD_KEY_CHECK=true',
])
if [e for e in entries('rearm-ui') if e.split('=', 1)[0] == 'UPLOAD_KEY_CHECK_URI']:
    fail('rearm-ui sets UPLOAD_KEY_CHECK_URI; the start script owns it')
require('rearm-core', ['MAX_UPLOAD_SIZE=50MB'])

if failures:
    sys.exit(1)
print('OK')
