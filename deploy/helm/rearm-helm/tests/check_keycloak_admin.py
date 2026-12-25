#!/usr/bin/env python3
"""Checks C1 to C25: the Keycloak admin password (keycloak.secrets.adminpassword).

A new installation gets a random password in the Secret <release>-keycloak and keeps it; a value that
is set is used as it is; an upgrade leaves the password an installation has.

Usage (from the chart directory):
  python3 tests/check_keycloak_admin.py [--base BASE_CHART_DIR] [--old OLD_CHART_DIR]

--base  the chart the change is compared with (run_dtrack_checks.py passes the one of its --base).
--old   a released chart in which the password has a fixed default, for the upgrades. Without it the check
        makes one: a copy of this chart with the fixed default and the plain value in the Secret.

Runs with the helm of the PATH, 3.8 or later, and touches no cluster: C1 to C6, C18 and C25 get a
kubeconfig that points at a closed port, the others the stand-in API server fake_kube_api.py on
127.0.0.1. C22 also needs kubectl. A step this helm or machine cannot run prints SKIP. Every check
prints PASS or FAIL with its id; exit 1 on any failure. No password is printed.
"""
import argparse
import atexit
import base64
import gzip
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import urllib.error
import urllib.request

sys.dont_write_bytecode = True  # no __pycache__ in the chart directory
import fake_kube_api  # noqa: E402
from keycloak_admin_value_forms import compare, default_of  # noqa: E402

ap = argparse.ArgumentParser()
ap.add_argument('--base', default='')
ap.add_argument('--old', default='')
args = ap.parse_args()

CHART = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), '..'))
TMP = tempfile.mkdtemp(prefix='keycloak-admin-')
atexit.register(shutil.rmtree, TMP, True)
KEY = 'keycloak.secrets.adminpassword'
OWN = 'Xvalue-1'
SET_OWN = ['--set', KEY + '=' + OWN]
KEEP = 'helm.sh/resource-policy'
MEMO = 'rearmKeycloakAdminResolved'
RANDOM = re.compile(r'[A-Za-z0-9]{32}')
READ = 'Get the Keycloak admin password (user admin):\n'
GENERATED = 'It was generated now: '
SEALED_MISSING = KEY + ' is not set. With create_secret_in_chart sealed'
SEALED = ['--set', 'keycloak.create_secret_in_chart=sealed', '--set-string', 'keycloak.secrets.pgpassword=AgBpg']
SEALED_OWN = ['--set-string', KEY + '=AgBadmin']
OFF = ['--set', 'keycloak.enabled=false']
RESET = ['--reset-values']
failures = []


def result(rid, ok, detail=''):
    print('%s %s%s' % ('PASS' if ok else 'FAIL', rid, (': ' + str(detail)) if detail and not ok else ''), flush=True)
    if not ok:
        failures.append(rid)


def skip(rid, why):
    print('SKIP %s: %s' % (rid, why), flush=True)


# ---------------------------------------------------------------- helm, the stand-in and the charts
def kubeconfig(name, url):
    path = os.path.join(TMP, name)
    with open(path, 'w') as out:
        json.dump({'apiVersion': 'v1', 'kind': 'Config', 'current-context': 'c', 'users': [{'name': 'u', 'user': {}}],
                   'clusters': [{'name': 'c', 'cluster': {'server': url}}],
                   'contexts': [{'name': 'c', 'context': {'cluster': 'c', 'user': 'u'}}]}, out)
    os.chmod(path, 0o600)
    return path


server, API = fake_kube_api.start()
STAND_IN = kubeconfig('stand-in', API)
NO_CLUSTER = kubeconfig('no-cluster', 'http://127.0.0.1:9')
opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))


def helm(*argv, config=STAND_IN):
    p = subprocess.run(['helm'] + list(argv), env=dict(os.environ, KUBECONFIG=config), capture_output=True)
    return p.returncode, p.stdout.decode('utf-8', 'replace'), p.stderr.decode('utf-8', 'replace')


version = re.match(r'v(\d+)\.(\d+)', helm('version', '--short')[1])
VERSION = (int(version.group(1)), int(version.group(2)))
SERVER_DRY_RUN = VERSION >= (3, 13)
RESET_THEN_REUSE = VERSION >= (3, 14)


def template(chart, *argv):
    """helm template without a cluster."""
    return helm('template', 'rel', chart, '-n', 'ns', *argv, config=NO_CLUSTER)


def write(verb, chart, *argv, rel='rel', ns='ns'):
    """helm install or upgrade against the stand-in, which has no schema and runs no hook."""
    return helm(verb, rel, chart, '-n', ns, '--disable-openapi-validation', '--no-hooks', *argv)


def api(method, path, body=None):
    req = urllib.request.Request(API + path, method=method, data=None if body is None else json.dumps(body).encode(),
                                 headers={'Content-Type': 'application/json'})
    try:
        with opener.open(req) as answer:
            return json.loads(answer.read())
    except urllib.error.HTTPError as e:
        if e.code == 404:
            return None
        raise


def fresh():
    api('POST', '/_reset')


def path_of(rel='rel', ns='ns'):
    return '/api/v1/namespaces/%s/secrets/%s-keycloak' % (ns, rel)


def snapshot():
    """The live Secret without the fields the server sets."""
    s = api('GET', path_of())
    return s and {'data': s['data'], 'annotations': s['metadata'].get('annotations'), 'labels': s['metadata'].get('labels'),
                  'type': s.get('type')}


def live():
    """(password, resource policy) of the live Secret; (None, None) without a Secret."""
    s = snapshot()
    if s is None:
        return None, None
    return base64.b64decode(s['data'].get('ADMIN_PASSWORD', '')).decode('utf-8', 'replace'), (s['annotations'] or {}).get(KEEP)


def put_key(content, rel='rel', ns='ns'):
    s = api('GET', path_of(rel, ns))
    s['data'].pop('ADMIN_PASSWORD', None)
    if content is not None:
        s['data']['ADMIN_PASSWORD'] = base64.b64encode(content).decode()
    api('PUT', path_of(rel, ns), s)


def document(manifest, kind='Secret'):
    for doc in manifest.split('\n---'):
        if re.search(r'(?m)^kind: %s$' % kind, doc) and re.search(r'(?m)^  name: rel-keycloak$', doc):
            return doc.strip()
    return None


def key_of(doc):
    return base64.b64decode(re.search(r'(?m)^\s+ADMIN_PASSWORD: "(.*)"$', doc).group(1)).decode('utf-8', 'replace')


def rendered(revision):
    return document(helm('get', 'manifest', 'rel', '-n', 'ns', '--revision', str(revision))[1])


def notes(out):
    i = out.find('\nNOTES:\n')
    return out[i:] if i >= 0 else ''


def random(value):
    return RANDOM.fullmatch(value or '') is not None


def shown(value):
    """A value as a detail of a failure: never the value itself."""
    if value is None:
        return 'no Secret'
    return 'sha256 ' + hashlib.sha256(value.encode()).hexdigest()[:8] + ', %d characters' % len(value)


def values_file(name, text):
    """A values file that always names a key: helm takes an empty one for 'no values given'."""
    path = os.path.join(TMP, name)
    with open(path, 'w') as out:
        out.write('projectHost: rearm.example.test\n' + text)
    return path


def password_file(name, text):
    return values_file(name, 'keycloak:\n  secrets:\n    adminpassword: %s\n' % text)


def chart_with_default():
    """A copy of this chart in which the password has a fixed default and is written as it is given."""
    out = os.path.join(TMP, 'old')
    shutil.copytree(CHART, out, ignore=shutil.ignore_patterns('tests'))
    for name, before, after in (
            ('values.yaml', '\n    adminpassword: ""\n', '\n    adminpassword: old-default\n'),
            ('templates/keycloak.yaml', '  {{- if include "rearm.keycloakAdmin.keep" . }}\n  annotations:\n    ' + KEEP
             + ': keep\n  {{- end }}\n', ''),
            ('templates/keycloak.yaml', 'include "rearm.keycloakAdmin.password" . | b64enc', '.Values.' + KEY + ' | b64enc')):
        text = open(os.path.join(out, name)).read()
        if text.count(before) != 1:
            sys.exit('FAIL C0 %s: the text to replace is there %d times' % (name, text.count(before)))
        open(os.path.join(out, name), 'w').write(text.replace(before, after))
    return out


COPY = chart_with_default()
OLD = os.path.abspath(args.old) if args.old else COPY
BASE = os.path.abspath(args.base) if args.base else COPY
DEFAULT = default_of(OLD)
if not DEFAULT:
    sys.exit('FAIL C0 the chart of --old has no default password')

# ---------------------------------------------------------------- C1 to C6, C18: helm template, no cluster
docs = [document(template(CHART)[1]) or '' for _ in (1, 2)]
keys = [key_of(d) if d else None for d in docs]
result('C1 not set: a random value at every render, policy keep, no default in values.yaml',
       all(random(k) and k != DEFAULT for k in keys) and keys[0] != keys[1] and all(KEEP + ': keep' in d for d in docs)
       and default_of(CHART) == '')


def normalized(out):
    p = subprocess.run([sys.executable, os.path.join(CHART, 'tests', 'normalize_render.py')], input=out, capture_output=True, text=True)
    return p.stdout


rc, out, err = template(CHART, *SET_OWN)
rc2, before, _ = template(COPY, *SET_OWN)
doc = document(out) or ''
result('C2 set: the value as it is, no policy; nothing else in the manifest differs from the chart with a default',
       rc == rc2 == 0 and key_of(doc) == OWN and 'annotations' not in doc and len(out) > 1000
       and normalized(out) == normalized(before), err.strip()[:200])
result('C2 set: the Secret equals the one of the base chart', bool(doc) and document(template(BASE, *SET_OWN)[1]) == doc)

rc, out, err = template(CHART, *SEALED)
doc = document(out, 'SealedSecret') or ''
result('C3 sealed, not set: the render passes with an empty text and no Secret',
       rc == 0 and '\n    ADMIN_PASSWORD: ""' in doc and document(out) is None, err.strip()[:200])
rc, out, err = template(CHART, *SEALED, *SEALED_OWN)
doc = document(out, 'SealedSecret') or ''
result('C3 sealed, set: the SealedSecret equals the one of the base chart',
       rc == 0 and '\n    ADMIN_PASSWORD: "AgBadmin"' in doc
       and document(template(BASE, *SEALED, *SEALED_OWN)[1], 'SealedSecret') == doc, err.strip()[:200])

for rid, extra in (('C4 none', ['--set', 'keycloak.create_secret_in_chart=none', '--set', KEY + '=1234567']),
                   ('C5 keycloak.enabled=false', OFF + ['--set', KEY + '=true'])):
    rc, out, err = template(CHART, *extra)
    result(rid + ': no Secret, and the value is not looked at',
           rc == 0 and document(out) is None and document(out, 'SealedSecret') is None, err.strip()[:200])

for label, extra, kind, never in (
        ('12345678 in a file', ['-f', password_file('n1.yaml', '12345678')], 'float64', ('12345678', '1.2345678e+07')),
        ('0012345 in a file', ['-f', password_file('n2.yaml', '0012345')], 'float64', ('0012345', '5349')),
        ('true in a file', ['-f', password_file('n3.yaml', 'true')], 'bool', ()),
        ('a list in a file', ['-f', password_file('n4.yaml', '[a, b]')], 'slice', ('[a b]', '[a, b]')),
        ('--set 1234567', ['--set', KEY + '=1234567'], 'int64', ('1234567',))):
    rc, out, err = template(CHART, *extra)
    result('C6 %s: refused, the message names the kind and not the value' % label,
           rc != 0 and KEY + ' must be a string, and Helm read it as %s.' % kind in err and 'put the value in quotes' in err
           and not any(w in out + err for w in never), 'exit %d' % rc)
for label, extra, want in (('"12345678" in a file', ['-f', password_file('s1.yaml', '"12345678"')], '12345678'),
                           ('"0012345" in a file', ['-f', password_file('s2.yaml', '"0012345"')], '0012345'),
                           ('--set-string 1234567', ['--set-string', KEY + '=1234567'], '1234567')):
    rc, out, err = template(CHART, *extra)
    result('C6 %s: written as it is' % label, rc == 0 and key_of(document(out)) == want, err.strip()[:200])

# Once the base has no default either, the copy with one is the chart to compare with.
count, wrong, allowed = compare(BASE if default_of(BASE) else COPY, CHART)
result('C18 %d forms of the value: the same bytes or a stop as before, but for the %d in which it is not set' % (count, len(allowed)),
       count >= 128 and not wrong and 9 <= len(allowed) <= 10, '; '.join(wrong) or '%d differ' % len(allowed))

# ---------------------------------------------------------------- C16: NOTES.txt
COMMAND = ('   kubectl get secret --namespace %s %s-keycloak -o jsonpath="{.data.ADMIN_PASSWORD}" | base64 --decode; echo\n')
for label, extra, want in (('not set', [], (1, 1, 0)), ('set', SET_OWN, (1, 0, 0)),
                           ('none', ['--set', 'keycloak.create_secret_in_chart=none'], (1, 0, 0)),
                           ('sealed, not set', SEALED, (1, 0, 1)), ('sealed, set', SEALED + SEALED_OWN, (1, 0, 0)),
                           ('keycloak.enabled=false', OFF, (0, 0, 0))):
    fresh()
    rc, out, err = write('install', CHART, '--dry-run', *extra)
    text = notes(out)
    got = tuple(text.count(p) for p in (READ, GENERATED, SEALED_MISSING))
    doc = document(out)
    leak = OWN in text or (doc is not None and key_of(doc) in text)
    result('C16 NOTES, %s: the paragraphs that belong there, no password' % label,
           rc == 0 and got == want and text.count(COMMAND % ('ns', 'rel')) == want[0] and not leak, '%s %s' % (got, err.strip()[:200]))

# ---------------------------------------------------------------- C7 to C10, C12, C15: one new installation
fresh()
rc, out, err = write('install', CHART)
MINE, policy = live()
text = notes(out)
result('C7 helm install: a random value, policy keep, the command and the paragraph in NOTES, not the value',
       rc == 0 and random(MINE) and policy == 'keep' and READ in text and GENERATED in text and MINE not in out + err, err.strip()[:200])
record = json.loads(gzip.decompress(base64.b64decode(base64.b64decode(
    api('GET', '/api/v1/namespaces/ns/secrets/sh.helm.release.v1.rel.v1')['data']['release']))))
rc, out, _ = helm('get', 'values', 'rel', '-n', 'ns', '--all')
result('C7 the release holds the value in its manifest only, not in its values',
       rc == 0 and MEMO not in out and MEMO not in json.dumps(record) and MINE not in json.dumps(record)
       and base64.b64encode(MINE.encode()).decode() in record['manifest'])

rc, out, err = write('upgrade', CHART)
result('C8 helm upgrade: the same value and policy, the same document, no paragraph about a new one',
       rc == 0 and live() == (MINE, 'keep') and rendered(1) == rendered(2) is not None and GENERATED not in out, err.strip()[:200])

rc, out, err = write('upgrade', CHART, '--dry-run')
preview = key_of(document(out)) if rc == 0 else None
result('C9 helm upgrade --dry-run: another value, and the Secret is not touched',
       random(preview) and preview != MINE and live() == (MINE, 'keep'), err.strip()[:200])
for verb in ('upgrade', 'template'):
    rid = 'C9 helm %s --dry-run=server: the kept value' % verb
    if not SERVER_DRY_RUN:
        skip(rid, 'needs Helm 3.13')
        continue
    rc, out, err = write(verb, CHART, '--dry-run=server')
    result(rid, rc == 0 and key_of(document(out)) == MINE, err.strip()[:200])

rc, _, err = write('upgrade', CHART, *SET_OWN)
result('C12 a value set later: written, policy kept', rc == 0 and live() == (OWN, 'keep'), err.strip()[:200])
rc, _, err = helm('rollback', 'rel', '2', '-n', 'ns')
result('C12 helm rollback: the value of that revision', rc == 0 and live() == (MINE, 'keep'), err.strip()[:200])
rc, _, err = write('upgrade', CHART, *RESET)
result('C12 --reset-values: the value of the Secret', rc == 0 and live() == (MINE, 'keep'), err.strip()[:200])

rc, _, err = write('upgrade', CHART, '--set', 'keycloak.create_secret_in_chart=none')
there = live()[0]
rc2, _, err2 = write('upgrade', CHART, *RESET)
result('C15 to none and back: the Secret stays with its value', rc == rc2 == 0 and there == live()[0] == MINE, (err + err2).strip()[:200])

rc, out, err = helm('uninstall', 'rel', '-n', 'ns')
there = live()[0]
rc2, out2, err2 = write('install', CHART)
result('C10 helm uninstall keeps the Secret and names it; a new install takes it over',
       rc == rc2 == 0 and '[Secret] rel-keycloak' in out + err and there == live()[0] == MINE and GENERATED not in out2,
       (err + err2).strip()[:200])

# ---------------------------------------------------------------- C11, C13, C17, C23: installations of an older chart
fresh()
rc, _, err = write('install', OLD)
before, had = snapshot(), live()
rc2, out, err2 = write('upgrade', CHART)
result('C11 upgrade from an older chart: Secret and document unchanged, no policy, NOTES with the command only',
       rc == rc2 == 0 and had == (DEFAULT, None) and before == snapshot() and rendered(1) == rendered(2) is not None
       and READ in out and GENERATED not in out, (err + err2).strip()[:200])
rc, _, err = helm('uninstall', 'rel', '-n', 'ns')
result('C11 helm uninstall removes that Secret, as before', rc == 0 and snapshot() is None, err.strip()[:200])

fresh()
write('install', OLD, '--set', KEY + '=')
had = live()
rc, _, err = write('upgrade', CHART, *RESET)
result('C13 a key that is there and empty stays empty', rc == 0 and had == live() == ('', None), err.strip()[:200])

unset_file, own_file = values_file('unset.yaml', ''), password_file('own.yaml', OWN)
for at_install, given in (('not set', unset_file), ('set', own_file)):
    # helm carries the value itself in the forms marked True
    for form, extra, carried in (('-f the same file', ['-f', given], True), ('-f a file without the key', ['-f', unset_file], False),
                                 ('no values option', [], True),
                                 # a release of a chart without global.listenAddress needs it with --reuse-values
                                 ('--reuse-values', ['--reuse-values', '--set', 'global.listenAddress=any'], True),
                                 ('--reset-values', RESET, False),
                                 ('--reset-then-reuse-values', ['--reset-then-reuse-values'], True)):
        for state in ('left', 'deleted'):
            rid = 'C17 older chart, value %s at install, upgrade with %s, Secret %s' % (at_install, form, state)
            if form == '--reset-then-reuse-values' and not RESET_THEN_REUSE:
                skip(rid, 'needs Helm 3.14')
                continue
            fresh()
            write('install', OLD, '-f', given)
            had = live()
            first = OWN if given == own_file else DEFAULT
            if state == 'deleted':
                api('DELETE', path_of())
            rc, out, err = write('upgrade', CHART, *extra)
            now = live()
            if state == 'left' or (carried and given == own_file) or form == '--reuse-values':
                # --reuse-values: helm takes the defaults of the chart that made the release
                ok = now == (first, None) and GENERATED not in out
                what = 'the same password'
            else:
                ok = random(now[0]) and now[0] != first and now[1] == 'keep' and GENERATED in out
                what = 'a new password, policy keep'
            result('%s: %s' % (rid, what), rc == 0 and had == (first, None) and ok, '%s %s' % (shown(now[0]), err.strip()[:200]))

CONTENTS = [('a word', b'Abc-123'), ('a*', b'a*'), ('two spaces inside', b'a  b'), ('a space in front', b' lead'),
            ('a space at the end', b'trail '), ('a tab', b'a\tb'), ('a newline inside', b'x\ny'), ('a newline at the end', b'x\n'),
            ('a backslash and n', b'pa\\ss\\n'), ('-n', b'-n'), ('-e x', b'-e x'), ('a variable and a backquote', b'$HOME `id`'),
            ('percent signs', b'100%s%'), ('quotes', b'pa"s\'s'), ('letters outside ASCII', 'p\u00e9-\u6f22\u5b57'.encode()),
            ('nothing', b''), ('4099 characters', b'L0ng-' + b'abcdefghij' * 409 + b'-end'),
            ('bytes that are not UTF-8', b'\xff\xfe\x00\x01pw'), ('carriage return and newline', b'pw\r\n')]
odd = []
for label, content in CONTENTS:
    fresh()
    write('install', OLD)
    put_key(content)
    rc, _, err = write('upgrade', CHART, *RESET)
    encoded = base64.b64encode(content).decode()
    if rc or snapshot()['data'].get('ADMIN_PASSWORD') != encoded or 'ADMIN_PASSWORD: "%s"' % encoded not in rendered(2):
        odd.append(label)
result('C23 an upgrade writes the bytes the Secret holds, for %d contents' % len(CONTENTS), not odd, odd)

# ---------------------------------------------------------------- C14: who reads the Secret
if SERVER_DRY_RUN:
    for mode, reads in (('regular', True), ('sealed', False), ('none', False)):
        fresh()
        rc, _, err = write('template', CHART, '--dry-run=server', '--set', 'keycloak.create_secret_in_chart=' + mode,
                           '--set-string', KEY + '=AgBx', '--set-string', 'keycloak.secrets.pgpassword=AgBy')
        gets = [p for m, p in api('GET', '/_log') if m == 'GET' and p.endswith('/secrets/rel-keycloak')]
        result('C14 %s: the Secret is %s' % (mode, 'read' if reads else 'not read'), rc == 0 and bool(gets) == reads, err.strip()[:200])
else:
    skip('C14 which modes read the Secret', 'needs Helm 3.13')

# ---------------------------------------------------------------- C19, C20, C24: limits the README names
fresh()
write('install', CHART)
first = live()
rc, _, err = write('upgrade', OLD)
older = live()
rc2, out, err2 = write('upgrade', CHART)
result('C19 an older chart in between writes its default and drops the policy; the first value stays in the manifest of revision 1',
       rc == rc2 == 0 and random(first[0]) and older == live() == (DEFAULT, None) and key_of(rendered(1)) == first[0]
       and GENERATED not in out, (err + err2).strip()[:200])

for label, start in (('an older chart', OLD), ('this chart', CHART)):
    fresh()
    write('install', start)
    first = live()
    rc, _, err = write('upgrade', CHART, *OFF)
    off = live()
    rc2, out, err2 = write('upgrade', CHART, *RESET)
    now = live()
    if start == OLD:
        ok = off == (None, None) and random(now[0]) and now[0] != first[0] and now[1] == 'keep' and GENERATED in out
        what = 'a new value'
    else:
        ok = random(first[0]) and first == off == now and GENERATED not in out
        what = 'the Secret stays'
    result('C20 Keycloak off and on, installed with %s: %s' % (label, what), rc == rc2 == 0 and ok, (err + err2).strip()[:200])

fresh()
write('install', OLD, *SEALED, *SEALED_OWN)
# what the controller made at the install
api('POST', '/api/v1/namespaces/ns/secrets', {
    'apiVersion': 'v1', 'kind': 'Secret', 'metadata': {'name': 'rel-keycloak', 'namespace': 'ns'},
    'data': {'ADMIN_PASSWORD': base64.b64encode(b'unsealed').decode()}})
before = snapshot()
rc, out, err = write('upgrade', CHART, *RESET, *SEALED)
sealed = api('GET', '/apis/bitnami.com/v1alpha1/namespaces/ns/sealedsecrets/rel-keycloak') or {'spec': {'encryptedData': {}}}
result('C24 sealed, the value no longer given: the upgrade passes, the text is empty, NOTES say so, the Secret stays',
       rc == 0 and sealed['spec']['encryptedData'].get('ADMIN_PASSWORD') == '' and SEALED_MISSING in out and snapshot() == before,
       err.strip()[:200])

# ---------------------------------------------------------------- C22: the command of NOTES.txt
if shutil.which('kubectl'):
    fresh()
    rel, ns = 'a.b-c1', 'team-7'
    rc, out, err = write('install', CHART, rel=rel, ns=ns)
    command = COMMAND % (ns, rel)
    folder = os.path.join(TMP, 'folder')
    os.mkdir(folder)
    for name in ('a1', 'ab'):  # what a* would match
        open(os.path.join(folder, name), 'w').close()
    runs, odd = 0, []
    for label, content in CONTENTS + [('the key removed', None), ('the Secret deleted', None)]:
        if label == 'the Secret deleted':
            api('DELETE', path_of(rel, ns))
        else:
            put_key(content, rel, ns)
        for shell in ('sh', 'bash'):
            p = subprocess.run([shell, '-c', command], env=dict(os.environ, KUBECONFIG=STAND_IN), cwd=folder, capture_output=True)
            runs += 1
            if p.stdout != (content or b'') + b'\n':
                odd.append('%s in %s' % (label, shell))
    result('C22 the command of NOTES prints the bytes of the key and a newline, %d runs of sh and bash' % runs,
           rc == 0 and command in out and not odd, odd or err.strip()[:200])
else:
    skip('C22 the command of NOTES', 'needs kubectl')

# ---------------------------------------------------------------- C25: the texts
readme = open(os.path.join(CHART, 'README.md')).read()
m = re.search(r'^## Keycloak admin password\n(.*?)(?=^## )', readme, re.S | re.M)
section = m.group(1) if m else ''
lacks = [w for w in ((COMMAND % ('<namespace>', '<release>')).strip(), 'ReARM CD in its Argo CD modes',
                     'The upgrade does not replace an old default password. If you never set a password and never changed it in the '
                     'console, change it in the console now',
                     'A random password in the Secret does not mean that Keycloak has it', 'The Secret still holds the old password',
                     '`--dry-run=server` (Helm 3.13 or later)', '**Uninstalling.**', '**sealed and none.**') if w not in section]
result('C25 README section "Keycloak admin password"', not lacks, 'missing: %s' % lacks)
values = open(os.path.join(CHART, 'values.yaml')).read()
comment = values[values.find('# The Keycloak admin password (user admin).'):values.find('\n    adminpassword: ""')]
lacks = [w for w in ('new install', 'Argo CD', 'must be a string', 'sealed', 'none') if w not in comment]
result('C25 values comment', not lacks and len(comment) < 1200, 'missing: %s' % lacks)

server.shutdown()
print('Keycloak admin password, Helm %d.%d: %d failed' % (VERSION + (len(failures),)))
sys.exit(1 if failures else 0)
