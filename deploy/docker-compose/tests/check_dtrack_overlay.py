#!/usr/bin/env python3
"""IDT-2: checks the internal Dependency-Track compose overlay (C-1).

Usage: python3 check_dtrack_overlay.py       (run from anywhere)

Runs `docker compose -f docker-compose.yml -f docker-compose.dtrack.yml
config --format json` in the compose directory with DTRACK_PG_PASS set and
requires: dtrack-apiserver and dtrack-postgres publish no port;
dtrack-apiserver is on exactly dtrack-api and dtrack-db, dtrack-postgres on
exactly dtrack-db; dtrack-db is internal; the only services on dtrack-api
are rearm-core and dtrack-apiserver; rearm-core is still on default and has
RELIZAPROP_INTERNAL_DTRACK_INSTANCES=default=http://dtrack-apiserver:8080;
DTRACK_TRIVY_URL, DTRACK_TRIVY_TOKEN and DTRACK_GITHUB_TOKEN reach rearm-core
and no other service, and are blank there when unset (no message holds a value);
the java options of dtrack-apiserver are the thread option of the overlay and
then those of DTRACK_EXTRA_JAVA_OPTIONS, which reach no other service and which
.env.example names; its restart policy is on-failure, and the overlay gives it
no healthcheck;
both images are pinned by digest and equal the pins of the Helm chart's
dependencyTrack.images. Without DTRACK_PG_PASS the same command must fail.
docker-compose.yml alone names nothing of the internal Dependency-Track.
Prints OK or the failures; exit 1 on any failure. Needs docker compose
and PyYAML.
"""
import json
import os
import subprocess
import sys

import yaml

HERE = os.path.dirname(os.path.abspath(__file__))
COMPOSE = os.path.abspath(os.path.join(HERE, '..'))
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
THREADS = '-Djdk.virtualThreadScheduler.parallelism=16'
OWN = ['-Dcheck.one=1', '-Dcheck.two=2']


def java_options(services):
    return str(((services.get('dtrack-apiserver') or {}).get('environment') or {}).get('EXTRA_JAVA_OPTIONS')).split()


if java_options(svcs) != [THREADS]:
    fail('dtrack-apiserver: EXTRA_JAVA_OPTIONS is not %s alone when DTRACK_EXTRA_JAVA_OPTIONS is unset' % THREADS)
p = run({'DTRACK_PG_PASS': 'check-only-password', 'DTRACK_EXTRA_JAVA_OPTIONS': ' '.join(OWN)})
with_own = (json.loads(p.stdout).get('services') or {}) if p.returncode == 0 else {}
if java_options(with_own) != [THREADS] + OWN:
    fail('dtrack-apiserver: EXTRA_JAVA_OPTIONS is not %s and then the options of DTRACK_EXTRA_JAVA_OPTIONS' % THREADS)
holders = sorted(name for name, svc in with_own.items() if OWN[0] in json.dumps(svc))
if holders != ['dtrack-apiserver']:
    fail('DTRACK_EXTRA_JAVA_OPTIONS reaches %s, expected dtrack-apiserver alone' % holders)
api = svcs.get('dtrack-apiserver') or {}
if 'healthcheck' in api or ((api.get('deploy') or {}).get('restart_policy') or {}).get('condition') != 'on-failure':
    fail('dtrack-apiserver has a healthcheck of the overlay, or its restart policy is not on-failure')
if '\n#DTRACK_EXTRA_JAVA_OPTIONS=\n' not in open(os.path.join(COMPOSE, '.env.example')).read():
    fail('.env.example does not list DTRACK_EXTRA_JAVA_OPTIONS')

SCANNERS = ('DTRACK_TRIVY_URL', 'DTRACK_TRIVY_TOKEN', 'DTRACK_GITHUB_TOKEN')
for k in SCANNERS:
    var = 'RELIZAPROP_INTERNAL_' + k
    if env.get(var) != '':
        fail('rearm-core %s is %s, expected blank when %s is unset' % (var, 'set' if env.get(var) else 'not there', k))

p = run(dict({k: 'check-only-' + k for k in SCANNERS}, DTRACK_PG_PASS='check-only-password'))
if p.returncode != 0:
    fail('config with %s failed' % ', '.join(SCANNERS))
for name, svc in (json.loads(p.stdout).get('services') or {}).items() if p.returncode == 0 else ():
    got = svc.get('environment') or {}
    for k in SCANNERS:
        holders = sorted(var for var, value in got.items() if 'check-only-' + k in str(value))
        want = ['RELIZAPROP_INTERNAL_' + k] if name == 'rearm-core' else []
        if holders != want:
            fail('%s: %s is in %s, expected %s' % (name, k, holders, want))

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

# The two times count for an external Dependency-Track too, so docker-compose.yml sets them.
base = open(os.path.join(COMPOSE, 'docker-compose.yml')).read()
for name in ('DTRACK_REQUEST_TIMEOUT_SECONDS', 'DTRACK_READ_DEADLINE_SECONDS'):
    base = base.replace(name, '')
if 'dtrack' in base.lower():
    fail('docker-compose.yml names the internal Dependency-Track; only the overlay may')

print('OK' if not failures else 'FAILED: %d' % failures)
sys.exit(1 if failures else 0)
