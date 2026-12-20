#!/usr/bin/env python3
"""IDT-2: checks the internal Dependency-Track compose overlay (C-1).

Usage: python3 check_dtrack_overlay.py [BASE_REF]
       (run from anywhere; BASE_REF default origin/2026-12-internal-dependency-track)

Runs `docker compose -f docker-compose.yml -f docker-compose.dtrack.yml
config --format json` in the compose directory with DTRACK_PG_PASS set and
requires: dtrack-apiserver and dtrack-postgres publish no port;
dtrack-apiserver is on exactly dtrack-api and dtrack-db, dtrack-postgres on
exactly dtrack-db; dtrack-db is internal; the only services on dtrack-api
are rearm-core and dtrack-apiserver; rearm-core is still on default and has
RELIZAPROP_INTERNAL_DTRACK_INSTANCES=default=http://dtrack-apiserver:8080;
both images are pinned by digest and equal the pins of the Helm chart's
dependencyTrack.images. Without DTRACK_PG_PASS the same command must fail.
docker-compose.yml must be unchanged from BASE_REF.
Prints OK or the failures; exit 1 on any failure. Needs docker compose, git
and PyYAML.
"""
import json
import os
import subprocess
import sys

import yaml

HERE = os.path.dirname(os.path.abspath(__file__))
COMPOSE = os.path.abspath(os.path.join(HERE, '..'))
BASE = sys.argv[1] if len(sys.argv) > 1 else 'origin/2026-12-internal-dependency-track'
CMD = ['docker', 'compose', '-f', 'docker-compose.yml', '-f', 'docker-compose.dtrack.yml', 'config', '--format', 'json']

failures = 0


def fail(msg):
    global failures
    failures += 1
    print('FAIL', msg)


def run(env_extra, drop=()):
    env = {k: v for k, v in os.environ.items() if k not in drop and not k.startswith('DTRACK_')}
    env.update(env_extra)
    return subprocess.run(CMD, cwd=COMPOSE, env=env, capture_output=True, text=True)


if os.path.exists(os.path.join(COMPOSE, '.env')):
    print('note: %s/.env exists and is read by docker compose' % COMPOSE)

p = run({'DTRACK_PG_PASS': 'check-only-password'})
if p.returncode != 0:
    fail('config with DTRACK_PG_PASS failed: %s' % p.stderr.strip())
    print('FAILED: %d' % failures)
    sys.exit(1)
cfg = json.loads(p.stdout)
svcs = cfg.get('services') or {}


def nets(name):
    return sorted((svcs.get(name) or {}).get('networks') or {})


for s in ('dtrack-apiserver', 'dtrack-postgres'):
    if s not in svcs:
        fail('no service %s' % s)
    elif svcs[s].get('ports'):
        fail('%s publishes %s' % (s, svcs[s]['ports']))
if nets('dtrack-apiserver') != ['dtrack-api', 'dtrack-db']:
    fail('dtrack-apiserver networks %s, expected [dtrack-api, dtrack-db]' % nets('dtrack-apiserver'))
if nets('dtrack-postgres') != ['dtrack-db']:
    fail('dtrack-postgres networks %s, expected [dtrack-db]' % nets('dtrack-postgres'))
if not ((cfg.get('networks') or {}).get('dtrack-db') or {}).get('internal'):
    fail('network dtrack-db is not internal')
on_api = sorted(n for n in svcs if 'dtrack-api' in ((svcs[n].get('networks') or {})))
if on_api != ['dtrack-apiserver', 'rearm-core']:
    fail('services on dtrack-api: %s, expected [dtrack-apiserver, rearm-core]' % on_api)
on_db = sorted(n for n in svcs if 'dtrack-db' in ((svcs[n].get('networks') or {})))
if on_db != ['dtrack-apiserver', 'dtrack-postgres']:
    fail('services on dtrack-db: %s, expected [dtrack-apiserver, dtrack-postgres]' % on_db)
if 'default' not in nets('rearm-core'):
    fail('rearm-core left the default network: %s' % nets('rearm-core'))
env = (svcs.get('rearm-core') or {}).get('environment') or {}
if env.get('RELIZAPROP_INTERNAL_DTRACK_INSTANCES') != 'default=http://dtrack-apiserver:8080':
    fail('rearm-core RELIZAPROP_INTERNAL_DTRACK_INSTANCES is %r' % env.get('RELIZAPROP_INTERNAL_DTRACK_INSTANCES'))
for k in ('RELIZAPROP_INTERNAL_DTRACK_TRIVY_URL', 'RELIZAPROP_INTERNAL_DTRACK_TRIVY_TOKEN'):
    if env.get(k) != '':
        fail('rearm-core %s is %r, expected blank when DTRACK_TRIVY_* are unset' % (k, env.get(k)))

top = subprocess.run(['git', 'rev-parse', '--show-toplevel'], cwd=COMPOSE, capture_output=True, text=True).stdout.strip()
chart_values = [os.path.join(top, p, 'values.yaml') for p in ('deploy/helm/rearm-helm', 'deploy/rearm-helm')]
chart_values = [p for p in chart_values if os.path.exists(p)]
if len(chart_values) != 1:
    fail('cannot find the Helm chart values.yaml: %s' % chart_values)
else:
    imgs = yaml.safe_load(open(chart_values[0]))['dependencyTrack']['images']
    for s, key in (('dtrack-apiserver', 'apiServer'), ('dtrack-postgres', 'postgres')):
        img = (svcs.get(s) or {}).get('image', '')
        if '@sha256:' not in img:
            fail('%s image %s is not pinned by digest' % (s, img))
        if img != imgs[key]:
            fail('%s image %s differs from the chart pin %s' % (s, img, imgs[key]))

p = run({}, drop=('DTRACK_PG_PASS',))
if p.returncode == 0:
    fail('config without DTRACK_PG_PASS succeeded; expected it to stop')
elif 'DTRACK_PG_PASS' not in p.stderr:
    fail('config without DTRACK_PG_PASS failed without naming it: %s' % p.stderr.strip())

d = subprocess.run(['git', 'diff', '--quiet', BASE, '--', 'docker-compose.yml'], cwd=COMPOSE)
if d.returncode != 0:
    fail('docker-compose.yml differs from %s' % BASE)

print('OK' if not failures else 'FAILED: %d' % failures)
sys.exit(1 if failures else 0)
