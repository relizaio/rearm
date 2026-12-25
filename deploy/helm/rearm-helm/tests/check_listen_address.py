#!/usr/bin/env python3
"""Checks which addresses the pods of a rendered chart listen on (global.listenAddress).

Usage: helm template ... | check_listen_address.py podIP|any [--absent NAME[,NAME]] [--main-list chart|empty|own]
                                                            [--used-exceptions]

Reads helm template output from stdin. Every container of every Deployment,
StatefulSet and DaemonSet (init containers excluded: they listen on nothing)
must be one of COVERED, with the settings below, or one of EXCEPTIONS; any
other container fails by its name, so a pod or container added to the chart
needs an entry in one of the two lists.

podIP: a covered container has REARM_POD_IP from status.podIP, once, before
every entry that names $(REARM_POD_IP), and the setting of its program: the
variable in COVERED with exactly that value, or for Keycloak the command line.
any:   it has none of these settings; only the main database keeps its two
entries, POSTGRESQL_EXTRA_FLAGS empty.
In both, no container of any workload, init containers and jobs included, has
an env name twice.

--absent           the covered containers this render must not have (all others must be there).
--main-list        the main database's list: the chart's (default), empty, or the operator's own (its flags
                   are then not compared).
--used-exceptions  also requires that every exception is in the render, so that the list holds no old entry.

Prints OK and a count, or the failures; exit 1 on any failure. Needs PyYAML.
"""
import argparse
import re
import sys

import yaml

# Renders with these flags listen as a chart version without global.listenAddress does. A comparison with the base
# branch gives them to both renders, the base and the head. The Keycloak admin password, which is random when it is not
# set, is the same fixed value in both.
KEYCLOAK_AS_BEFORE = ['--set', 'keycloak.secrets.adminpassword=as-before']
AS_BEFORE = ['--set', 'global.listenAddress=any', '--set-json', 'postgresql.primary.extraEnvVars=[]'] + KEYCLOAK_AS_BEFORE

REF = '$(REARM_POD_IP)'
POD_IP = {'name': 'REARM_POD_IP', 'valueFrom': {'fieldRef': {'fieldPath': 'status.podIP'}}}
DB_FLAGS = ('POSTGRESQL_EXTRA_FLAGS', '-c listen_addresses=127.0.0.1,' + REF)
# short name: (workload without the release name, container, the variable and its value; None: the command line)
COVERED = {
    'backend': (r'backend', r'.+-backend', ('SERVER_ADDRESS', REF)),
    'rebom': (r'rebom-backend', r'rebom-backend-container', ('LISTEN_HOST', REF)),
    'artifact-service': (r'oci-artifact', r'rearm-oci-artifact', ('LISTEN_HOST', REF)),
    'keycloak': (r'keycloak', r'rearm-keycloak', None),
    'main-database': (r'postgresql(-primary)?', r'postgresql', DB_FLAGS),
    'keycloak-database': (r'keycloak-postgres', r'rearm-keycloak-postgres', DB_FLAGS),
    'rebom-database': (r'rebom-postgres', r'postgres-container', DB_FLAGS),
}
# (workload without the release name, container, why the key does not apply)
EXCEPTIONS = [
    (r'ui', r'rearm-ui', 'the public entry of the release; serves the ingress controller'),
    (r'zot', r'zot', 'the bundled registry; asks for its credential on every request'),
    (r'dtrack-.+-api', r'api-server', 'set by dependencyTrack.ipFamily'),
    (r'dtrack-.+-postgres', r'postgres', 'set by dependencyTrack.ipFamily'),
    (r'postgresql-read', r'postgresql', 'read replicas of the subchart, off by default; ask for the password'),
    (r'postgresql(-primary|-read)?', r'metrics', 'metrics exporter of the subchart, off by default; the README says that the '
                                                 'key does not change it'),
]
SETTINGS = ('REARM_POD_IP', 'SERVER_ADDRESS', 'LISTEN_HOST', 'POSTGRESQL_EXTRA_FLAGS')


def pod_spec(doc):
    spec = doc.get('spec') or {}
    if doc.get('kind') == 'CronJob':
        spec = spec['jobTemplate']['spec']
    return (spec.get('template') or {}).get('spec') or {}


def key_of(table, workload, container):
    """The keys (or indexes) of the entries of a table that match a container."""
    items = table.items() if isinstance(table, dict) else enumerate(table)
    return [k for k, v in items if re.fullmatch(v[0], workload) and re.fullmatch(v[1], container)]


def check_container(short, container, setting, main_list):
    """The failures of one covered container."""
    env = container.get('env') or []
    values = {e['name']: e for e in env}
    command = ' '.join(container.get('command') or [])
    want = COVERED[short][2]
    out = []
    if setting == 'any':
        found = [n for n in SETTINGS if n in values]
        if short == 'main-database' and main_list == 'chart':
            if values.get('POSTGRESQL_EXTRA_FLAGS') != {'name': 'POSTGRESQL_EXTRA_FLAGS', 'value': ''}:
                out.append('POSTGRESQL_EXTRA_FLAGS is not an empty value')
        elif found and not (short == 'main-database' and main_list == 'own'):
            out.append('has %s' % found)
        if want is None and ('--http-host 0.0.0.0 ' not in command or '--cache' in command):
            out.append('the command line is not --http-host 0.0.0.0 without --cache')
        return out
    if values.get('REARM_POD_IP') != POD_IP:
        out.append('no REARM_POD_IP from status.podIP')
    names = [e['name'] for e in env]
    uses = [i for i, e in enumerate(env) if REF in str(e.get('value') or '')]
    if 'REARM_POD_IP' in names and uses and uses[0] < names.index('REARM_POD_IP'):
        out.append('%s names %s before the entry REARM_POD_IP' % (names[uses[0]], REF))
    if want is None:
        if '--http-host %s --cache=local ' % REF not in command or command.count('--http-host') != 1:
            out.append('the command line is not --http-host %s --cache=local' % REF)
    elif not (short == 'main-database' and main_list == 'own') and values.get(want[0]) != {'name': want[0], 'value': want[1]}:
        out.append('%s is %r, expected %r' % (want[0], (values.get(want[0]) or {}).get('value'), want[1]))
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('setting', choices=('podIP', 'any'))
    ap.add_argument('--absent', default='')
    ap.add_argument('--main-list', choices=('chart', 'empty', 'own'), default='chart')
    ap.add_argument('--used-exceptions', action='store_true')
    args = ap.parse_args()
    failures, seen, used = [], [], set()
    for doc in yaml.safe_load_all(sys.stdin):
        if not isinstance(doc, dict) or doc.get('kind') not in ('Deployment', 'StatefulSet', 'DaemonSet', 'Job', 'CronJob', 'Pod'):
            continue
        name = doc['metadata']['name']
        release = ((doc['metadata'].get('labels') or {}).get('app.kubernetes.io/instance') or 'rel') + '-'
        workload = name[len(release):] if name.startswith(release) else name
        spec = doc.get('spec') or {} if doc['kind'] == 'Pod' else pod_spec(doc)
        for c in (spec.get('containers') or []) + (spec.get('initContainers') or []):
            names = [e.get('name') for e in c.get('env') or []]
            twice = sorted({n for n in names if names.count(n) > 1})
            if twice:
                failures.append('%s, container %s: twice in env: %s' % (name, c['name'], twice))
        if doc['kind'] in ('Job', 'CronJob'):
            continue
        for c in spec.get('containers') or []:
            at = '%s, container %s' % (name, c['name'])
            covered = key_of(COVERED, workload, c['name'])
            excepted = key_of(EXCEPTIONS, workload, c['name'])
            if len(covered) + len(excepted) != 1:
                failures.append('%s: in %d entries of COVERED and EXCEPTIONS, expected one: give it a listen address '
                                '(templates/_listen-address.tpl), or an exception with its reason'
                                % (at, len(covered) + len(excepted)))
                continue
            used.update(excepted)
            if excepted and 'REARM_POD_IP' in [e.get('name') for e in c.get('env') or []]:
                failures.append('%s: an exception, but it has REARM_POD_IP' % at)
            for short in covered:
                seen.append(short)
                failures += ['%s: %s' % (at, f) for f in check_container(short, c, args.setting, args.main_list)]
    expected = sorted(set(COVERED) - set(filter(None, args.absent.split(','))))
    if sorted(seen) != expected:
        failures.append('containers with a listen address: %s, expected %s' % (sorted(seen), expected))
    if args.used_exceptions:
        failures += ['no container for the exception %s, container %s' % e[:2] for i, e in enumerate(EXCEPTIONS) if i not in used]
    if failures:
        print('\n'.join('FAIL ' + f for f in failures))
        return 1
    print('OK: %d containers %s, %d exceptions' % (len(seen), args.setting, len(used)))
    return 0


if __name__ == '__main__':
    sys.exit(main())
