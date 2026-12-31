#!/usr/bin/env python3
"""FDAW-538 (design 3.5): checks the rebom encryption key settings of the CE compose file.

Usage: python3 check_rebom_encryption.py [FILE]    (default: ../docker-compose.yml)

Requires the rebom-backend service to carry exactly one environment entry
ENCRYPTION_KEY_DIR=/var/lib/rebom/encryption, to mount the named volume
rebom-encryption at /var/lib/rebom/encryption, and the top-level volumes to
declare rebom-encryption. Requires the service's environment to set none of
ENCRYPTION_PASSWORD, ENCRYPTION_SALT, ENCRYPTION_OLD_PASSWORD and
ENCRYPTION_OLD_SALT: environment overrides env_file, so even an empty entry
would wipe a pair an installation keeps in rebom.env. The expected values are
written here as literals on purpose. Prints OK or the failures; exit 1 on any
failure. Needs PyYAML.
"""
import os
import sys
import yaml

KEY_DIR = '/var/lib/rebom/encryption'
VOLUME = 'rebom-encryption'
FORBIDDEN = ['ENCRYPTION_PASSWORD', 'ENCRYPTION_SALT', 'ENCRYPTION_OLD_PASSWORD', 'ENCRYPTION_OLD_SALT']

path = sys.argv[1] if len(sys.argv) > 1 else os.path.join(
    os.path.dirname(os.path.abspath(__file__)), '..', 'docker-compose.yml')
with open(path) as f:
    doc = yaml.safe_load(f)

failures = 0


def fail(msg):
    global failures
    failures += 1
    print('FAIL', msg)


svc = (doc.get('services') or {}).get('rebom-backend')
if not isinstance(svc, dict):
    fail('no service rebom-backend')
    svc = {}

env = svc.get('environment') or []
if isinstance(env, dict):
    env = ['%s=%s' % (k, '' if v is None else v) for k, v in env.items()]
if not isinstance(env, list):
    fail('rebom-backend: environment is neither a list nor a mapping')
    env = []
env = [str(e) for e in env]
names = [e.split('=', 1)[0] for e in env]

same = [e for e in env if e.split('=', 1)[0] == 'ENCRYPTION_KEY_DIR']
if same != ['ENCRYPTION_KEY_DIR=' + KEY_DIR]:
    fail('rebom-backend: entries named ENCRYPTION_KEY_DIR are %s, expected exactly [ENCRYPTION_KEY_DIR=%s]'
         % (same, KEY_DIR))
for name in FORBIDDEN:
    if name in names:
        # Name only, never the value.
        fail('rebom-backend: environment sets %s; keep the pair in rebom.env or the generated volume' % name)

mounts = []
for v in svc.get('volumes') or []:
    if isinstance(v, str):
        parts = v.split(':')
        if len(parts) >= 2:
            mounts.append((parts[0], parts[1]))
    elif isinstance(v, dict):
        mounts.append((v.get('source'), v.get('target')))
at_dir = [m for m in mounts if m[1] == KEY_DIR]
if at_dir != [(VOLUME, KEY_DIR)]:
    fail('rebom-backend: mounts at %s are %s, expected exactly the named volume %s' % (KEY_DIR, at_dir, VOLUME))

top = doc.get('volumes') or {}
if not isinstance(top, dict) or VOLUME not in top:
    fail('top-level volumes do not declare %s' % VOLUME)

if failures:
    sys.exit(1)
print('OK')
