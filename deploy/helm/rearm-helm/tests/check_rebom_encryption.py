#!/usr/bin/env python3
"""FDAW-538: checks the encryption key Secret of rebom in a rendered chart.

Usage: helm template rearm . -n rearm [--set ...] | check_rebom_encryption.py generated|off [FILE]

Reads helm template output (FILE or stdin) of a release named rearm and requires exactly one
rendered container named rebom-backend-container.

generated: exactly one Secret rearm-rebom-encryption, with the annotation
helm.sh/resource-policy: keep and the data keys password (at least 32 characters) and salt
(exactly 64 characters of 0-9a-f); the rebom container has exactly one env entry
ENCRYPTION_KEY_DIR=/var/lib/rebom/encryption and a readOnly mount of the volume rebom-encryption
at that path; the pod has a volume rebom-encryption from that Secret.

off: no Secret rearm-rebom-encryption, no ENCRYPTION_KEY_DIR anywhere in the output, no volume
rebom-encryption and no volume from that Secret.

Both modes: the output names none of ENCRYPTION_PASSWORD, ENCRYPTION_SALT,
ENCRYPTION_OLD_PASSWORD and ENCRYPTION_OLD_SALT anywhere (the chart never sets them).
Never prints a value. Prints OK or the failures; exit 1 on any failure. Needs PyYAML.
"""
import base64
import re
import sys

import yaml

SECRET = 'rearm-rebom-encryption'
VOLUME = 'rebom-encryption'
KEY_DIR = '/var/lib/rebom/encryption'
FORBIDDEN = ('ENCRYPTION_PASSWORD', 'ENCRYPTION_SALT', 'ENCRYPTION_OLD_PASSWORD', 'ENCRYPTION_OLD_SALT')

if len(sys.argv) not in (2, 3) or sys.argv[1] not in ('generated', 'off'):
    print('usage: check_rebom_encryption.py generated|off [FILE]')
    sys.exit(2)
mode = sys.argv[1]
text = (open(sys.argv[2]) if len(sys.argv) > 2 else sys.stdin).read()
docs = [d for d in yaml.safe_load_all(text) if d]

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


for name in FORBIDDEN:
    if re.search(r'\b%s\b' % name, text):
        fail('the rendered output names %s' % name)

if mode == 'off' and 'ENCRYPTION_KEY_DIR' in text:
    fail('the rendered output names ENCRYPTION_KEY_DIR')

secrets = [d for d in docs if d.get('kind') == 'Secret' and (d.get('metadata') or {}).get('name') == SECRET]

rebom = []
for d in docs:
    pod = pod_spec(d)
    if not pod:
        continue
    for c in (pod.get('containers') or []) + (pod.get('initContainers') or []):
        if c.get('name') == 'rebom-backend-container':
            rebom.append((pod, c))

if len(rebom) != 1:
    fail('expected one container named rebom-backend-container, found %d' % len(rebom))
    pod, container = {}, {}
else:
    pod, container = rebom[0]

env = [e for e in container.get('env') or [] if e.get('name') == 'ENCRYPTION_KEY_DIR']
mounts = [m for m in container.get('volumeMounts') or [] if m.get('name') == VOLUME or m.get('mountPath') == KEY_DIR]
volumes = [v for v in pod.get('volumes') or []
           if v.get('name') == VOLUME or (v.get('secret') or {}).get('secretName') == SECRET]

if mode == 'generated':
    if len(secrets) != 1:
        fail('expected one Secret %s, found %d' % (SECRET, len(secrets)))
    else:
        s = secrets[0]
        if s.get('type') != 'Opaque':
            fail('Secret %s: type is not Opaque' % SECRET)
        if ((s.get('metadata') or {}).get('annotations') or {}).get('helm.sh/resource-policy') != 'keep':
            fail('Secret %s: no annotation helm.sh/resource-policy: keep' % SECRET)
        data = s.get('data') or {}
        if sorted(data) != ['password', 'salt']:
            fail('Secret %s: data keys are %s, expected [password, salt]' % (SECRET, sorted(data)))
        decoded = {}
        for key in ('password', 'salt'):
            try:
                decoded[key] = base64.b64decode(data.get(key) or '', validate=True).decode('utf-8')
            except Exception:
                fail('Secret %s: %s is not base64 of UTF-8 text' % (SECRET, key))
        if 'password' in decoded and len(decoded['password'].strip()) < 32:
            fail('Secret %s: password is shorter than 32 characters' % SECRET)
        if 'salt' in decoded and not re.fullmatch(r'[0-9a-f]{64}', decoded['salt']):
            fail('Secret %s: salt is not exactly 64 characters of 0-9a-f' % SECRET)
    if len(env) != 1:
        fail('rebom-backend-container: %d ENCRYPTION_KEY_DIR entries, expected 1' % len(env))
    elif sorted(env[0]) != ['name', 'value'] or env[0].get('value') != KEY_DIR:
        fail('rebom-backend-container: ENCRYPTION_KEY_DIR is not the value %s' % KEY_DIR)
    if len(mounts) != 1:
        fail('rebom-backend-container: %d mounts of %s or at %s, expected 1' % (len(mounts), VOLUME, KEY_DIR))
    else:
        m = mounts[0]
        if m.get('name') != VOLUME or m.get('mountPath') != KEY_DIR:
            fail('rebom-backend-container: the mount is not %s at %s' % (VOLUME, KEY_DIR))
        if m.get('readOnly') is not True:
            fail('rebom-backend-container: the mount at %s is not readOnly' % KEY_DIR)
    if len(volumes) != 1:
        fail('rebom pod: %d volumes %s or from Secret %s, expected 1' % (len(volumes), VOLUME, SECRET))
    else:
        v = volumes[0]
        if v.get('name') != VOLUME or (v.get('secret') or {}).get('secretName') != SECRET:
            fail('rebom pod: volume %s does not name Secret %s' % (VOLUME, SECRET))
else:
    if secrets:
        fail('found %d Secret %s, expected none' % (len(secrets), SECRET))
    if env:
        fail('rebom-backend-container: %d ENCRYPTION_KEY_DIR entries, expected none' % len(env))
    if mounts:
        fail('rebom-backend-container: %d mounts of %s or at %s, expected none' % (len(mounts), VOLUME, KEY_DIR))
    if volumes:
        fail('rebom pod: %d volumes %s or from Secret %s, expected none' % (len(volumes), VOLUME, SECRET))

if failures:
    sys.exit(1)
print('OK')
