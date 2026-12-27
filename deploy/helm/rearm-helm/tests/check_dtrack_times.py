#!/usr/bin/env python3
"""Checks the two Dependency-Track times of the backend, in a rendered chart or in a Compose file.

Usage: helm template ... | check_dtrack_times.py REQUEST READ [FILE]
  defaults:                                    check_dtrack_times.py 120 300
  --set dtrack_read_deadline_seconds=900:      check_dtrack_times.py 120 900
  the Compose file:                            check_dtrack_times.py 120 300 ../../docker-compose/docker-compose.yml

Requires exactly one entry DTRACK_REQUEST_TIMEOUT_SECONDS and one
DTRACK_READ_DEADLINE_SECONDS in all containers together, both on the backend
(container rearm-backend, Compose service rearm-core), whose values are the
strings REQUEST and READ. Prints OK or the failures; exit 1 on any failure.
Needs PyYAML.
"""
import sys
import yaml

if len(sys.argv) not in (3, 4):
    print('usage: check_dtrack_times.py REQUEST READ [FILE]')
    sys.exit(2)
expected = {'DTRACK_REQUEST_TIMEOUT_SECONDS': sys.argv[1], 'DTRACK_READ_DEADLINE_SECONDS': sys.argv[2]}
BACKEND = ('rearm-backend', 'rearm-core')


def entries(doc):
    """(container or service, variable, value) for each variable of the document."""
    if 'services' in doc:
        for name, service in doc['services'].items():
            for e in service.get('environment') or []:
                variable, _, value = e.partition('=')
                yield name, variable, value
    elif doc.get('kind') == 'Deployment':
        for c in doc['spec']['template']['spec'].get('containers') or []:
            for e in c.get('env') or []:
                yield c.get('name'), e.get('name'), e.get('value')


src = open(sys.argv[3]) if len(sys.argv) > 3 else sys.stdin
found = [e for doc in yaml.safe_load_all(src) if doc for e in entries(doc)]
failures = 0
for name, value in expected.items():
    got = [(where, v) for where, n, v in found if n == name]
    if len(got) != 1 or got[0][0] not in BACKEND or got[0][1] != value:
        print('FAIL %s: found %s, expected one entry %r on the backend' % (name, got, value))
        failures += 1
print('OK' if not failures else '%d failure(s)' % failures)
sys.exit(1 if failures else 0)
