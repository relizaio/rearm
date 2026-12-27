#!/usr/bin/env python3
"""IDT-2: runs the render checks R-1 to R-33 of the internal Dependency-Track,
R-34 to R-41 of the listen addresses (global.listenAddress), R-42 to R-44 of
the GitHub token (dependencyTrack.github), R-45 to R-49 of long-running work
(the thread option and the liveness probe), and through
check_keycloak_admin.py C1 to C25 of the Keycloak admin password.

Usage (from the chart directory):
  python3 tests/run_dtrack_checks.py [--base REF] [--other OTHER_CHART_DIR]

--base   the git ref of the integration branch the chart is compared with
         for R-1, R-11, R-20, R-21, R-36 and R-48 (default: origin/2026-12-internal-dependency-track).
--other  the same chart of the other edition (a checkout of the other
         repository); with it R-8 also compares the files that must be
         byte-identical, the dependencyTrack values block and the compose
         overlay.

Every check prints PASS or FAIL with its id; exit 1 on any failure. Needs
helm (v3.13 or later, for --set-json), git, PyYAML and the scripts next to
this one. Renders with release rel and namespace ns; nothing is installed
(helm install --dry-run=client only reads NOTES.txt).
"""
import argparse
import base64
import json
import os
import re
import atexit
import shutil
import subprocess
import sys
import tempfile

import yaml

sys.dont_write_bytecode = True  # no __pycache__ in the chart directory
from check_listen_address import AS_BEFORE, KEYCLOAK_AS_BEFORE, REF  # noqa: E402

ap = argparse.ArgumentParser()
ap.add_argument('--base', default='origin/2026-12-internal-dependency-track')
ap.add_argument('--other', default='')
args = ap.parse_args()

CHART = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), '..'))
TESTS = os.path.join(CHART, 'tests')
OPT_IN = 'dependencyTrack.instances[0].name=default,dependencyTrack.instances[0].enabled=true'
OPT_IN_CMD = '--set ' + OPT_IN
WARNING_WORDS = ('default admin account', 'NetworkPolicy', 'hostNetwork')
IDENTICAL = ['templates/_dependency-track.tpl', 'templates/dependency-track.yaml',
             'templates/dependency-track-secrets.yaml', 'templates/networkpolicy.yaml', 'tests/check_dtrack.py', 'tests/normalize_render.py',
             'tests/run_dtrack_checks.py', 'tests/check_listen_address.py', 'templates/_listen-address.tpl',
             'tests/check_keycloak_admin.py', 'tests/keycloak_admin_value_forms.py', 'tests/fake_kube_api.py']

failures = []


def result(rid, ok, detail=''):
    print('%s %s%s' % ('PASS' if ok else 'FAIL', rid, (': ' + detail) if detail else ''))
    if not ok:
        failures.append(rid)


def helm(argv, chart=CHART):
    p = subprocess.run(['helm'] + argv, cwd=chart, capture_output=True, text=True)
    return p.returncode, p.stdout, p.stderr


def template(extra, chart=CHART, release='rel'):
    return helm(['template', release, '.', '-n', 'ns'] + extra, chart)


def notes(extra, chart=CHART):
    rc, out, err = helm(['install', 'rel', '.', '-n', 'ns', '--dry-run=client'] + extra, chart)
    if rc != 0:
        return None, out, err
    i = out.find('\nNOTES:\n')
    text = out[i + len('\nNOTES:\n'):] if i >= 0 else ''
    # The lines of the Keycloak admin password are checked by check_keycloak_admin.py; without them
    # NOTES.txt compares with a base that has not got them.
    text = re.sub(r'\n\nGet the Keycloak admin password \(user admin\):\n   kubectl[^\n]*\nKeycloak takes it[^\n]*\npassword than[^\n]*'
                  r'\nmade or changed[^\n]*(\nIt was generated now:[^\n]*\n[^\n]*\n[^\n]*\nwork\.)?'
                  r'(\nkeycloak\.secrets\.adminpassword is not set\.[^\n]*\n[^\n]*\n[^\n]*\n[^\n]*)?', '', text)
    return text, out, err


def script(name, argv, stdin):
    p = subprocess.run([sys.executable, os.path.join(TESTS, name)] + argv, input=stdin, capture_output=True,
                       text=True, cwd=CHART)
    return p.returncode, (p.stdout + p.stderr).strip()


def check(rid, instances, extra, opts=()):
    rc, out, err = template(extra)
    if rc != 0:
        result(rid, False, 'render failed: %s' % err.strip()[:300])
        return out
    rc, msg = script('check_dtrack.py', [instances] + list(opts), out)
    result(rid, rc == 0, msg.splitlines()[-1] if rc == 0 else msg)
    return out


def refused(rid, extra, must=(), release='rel', never=None):
    """The render fails, the message holds every text of must, and never (a value it must not quote) is not in it."""
    rc, out, err = template(extra, release=release)
    missing = [m for m in must if m not in err]
    if never and never in err:
        result(rid, False, 'the message quotes a value')
        return
    ok = rc != 0 and not missing and 'nil pointer' not in err
    lines = [ln for ln in err.strip().splitlines() if 'rror' in ln] or err.strip().splitlines() or ['render did not fail']
    result(rid, ok, lines[0][-300:])
    if missing:
        print('     message lacks: %s' % missing)


def values_comment():
    text = open(os.path.join(CHART, 'values.yaml')).read()
    i = text.find('\ndependencyTrack:\n')
    j = text.find('\n  images:', i)
    return text[i:j]


def readme_section():
    text = open(os.path.join(CHART, 'README.md')).read()
    m = re.search(r'^## Internal Dependency-Track\n(.*?)(?=^## |\Z)', text, re.S | re.M)
    return m.group(1) if m else ''


def np_values_comment():
    text = open(os.path.join(CHART, 'values.yaml')).read()
    i = text.find('\n  fileStorage:\n', text.find('\ndependencyTrack:\n'))
    return text[i:text.find('\n  networkPolicy:\n', i)]


def family_values_comment():
    text = open(os.path.join(CHART, 'values.yaml')).read()
    i = text.find('\n  sealed_secrets_scope:', text.find('\ndependencyTrack:\n'))
    return text[i:text.find('\n  apiServer:\n', i)]


def same_as_base(rid, extra, with_notes=False, flags=AS_BEFORE):
    """Base and head renders, normalized, are byte-identical (NOTES.txt too, as rendered).

    Both manifests are rendered with AS_BEFORE, whether or not the base knows its settings: the comparison says that
    the change under test alters nothing beside the default of global.listenAddress. A change that alters another
    default gives its own opt-out to both. NOTES.txt gets no flag."""
    if not base_chart:
        result(rid, False, 'no base chart')
        return
    rc1, before, e1 = template(extra + flags, base_chart)
    rc2, after, e2 = template(extra + flags)
    if rc1 or rc2:
        result(rid, False, 'render failed: %s %s' % (e1.strip()[:300], e2.strip()[:300]))
        return
    _, nb = script('normalize_render.py', [], before)
    _, na = script('normalize_render.py', [], after)
    result(rid, bool(nb) and nb == na, '' if nb == na else 'first difference near: %s' % next(
        (b + ' | ' + a for b, a in zip(nb.splitlines(), na.splitlines()) if b != a), 'length'))
    if with_notes:
        nt_b, _, _ = notes(extra, base_chart)
        nt_a, _, _ = notes(extra)
        result(rid + ', NOTES.txt', nt_b is not None and nt_b == nt_a)


def docs_by_name(extra, chart=CHART):
    rc, out, err = template(extra + AS_BEFORE, chart)
    _, normal = script('normalize_render.py', [], out) if rc == 0 else (1, '')
    return {'%s/%s' % (d['kind'], d['metadata']['name']): d for d in yaml.safe_load_all(normal) if isinstance(d, dict)}


def api_change_only(rid, extra, instances=()):
    """Head against base: only the API Deployment of each instance differs, and there only the env and the liveness
    probe. Once the base has the setting too, nothing differs."""
    if not base_chart:
        result(rid, False, 'no base chart')
        return
    before, after = docs_by_name(extra, base_chart), docs_by_name(extra)
    base_api = (yaml.safe_load(open(os.path.join(base_chart, 'values.yaml')))['dependencyTrack']).get('apiServer') or {}
    known = 'livenessFailureThreshold' in base_api
    want = [] if known else sorted('Deployment/rel-dtrack-%s-api' % n for n in instances)
    differ = sorted(k for k in set(before) | set(after) if before.get(k) != after.get(k))
    ok = bool(before) and differ == want
    for k in want if ok else ():
        old, new = (d[k]['spec']['template']['spec']['containers'][0] for d in (before, after))
        fields = sorted(x for x in set(old) | set(new) if old.get(x) != new.get(x))
        for c in (old, new):
            c.pop('env')
            c.pop('livenessProbe')
        ok = ok and fields == ['env', 'livenessProbe'] and before[k] == after[k]
    result(rid, ok, 'differ: %s' % differ if before and after else 'render failed')


def f(name):
    return ['-f', os.path.join(TESTS, 'dtrack', name)]


# ---------------------------------------------------------------- R-1
git_top = subprocess.run(['git', 'rev-parse', '--show-toplevel'], cwd=CHART, capture_output=True, text=True).stdout.strip()
prefix = os.path.relpath(CHART, git_top)
tmp = tempfile.mkdtemp(prefix='dtrack-base-')
atexit.register(shutil.rmtree, tmp, True)
base_chart = None
arch = subprocess.run('git archive %s %s | tar -x -C %s' % (args.base, prefix, tmp), shell=True, cwd=git_top,
                      capture_output=True, text=True)
base_chart = os.path.join(tmp, prefix)
if arch.returncode != 0 or not os.path.isdir(base_chart):
    result('R-1', False, 'cannot extract %s at %s: %s' % (prefix, args.base, arch.stderr.strip()))
    base_chart = None
else:
    inputs = [('default values', [])]
    inputs.append(('tests/egress/knobs.yaml', ['-f', os.path.join(TESTS, 'egress', 'knobs.yaml')]))
    inputs.append(('networkPolicy.enabled=false', ['--set', 'networkPolicy.enabled=false']))
    if os.path.exists(os.path.join(CHART, 'values-demo.yaml')):
        inputs.append(('values-demo.yaml', ['-f', os.path.join(CHART, 'values-demo.yaml')]))
    for label, extra in inputs:
        rc1, before, e1 = template(extra + AS_BEFORE, base_chart)
        rc2, after, e2 = template(extra + AS_BEFORE)
        if rc1 or rc2:
            result('R-1 %s' % label, False, 'render failed: %s %s' % (e1.strip(), e2.strip()))
            continue
        _, nb = script('normalize_render.py', [], before)
        _, na = script('normalize_render.py', [], after)
        result('R-1 %s: normalized base and head renders identical' % label, nb == na,
               '' if nb == na else 'first difference near: %s' % next(
                   (b + ' | ' + a for b, a in zip(nb.splitlines(), na.splitlines()) if b != a), 'length'))
        rc, msg = script('check_dtrack.py', [''], after)
        result('R-1 %s: no -dtrack- resource (R-20 (a): no egress policy either), no RELIZAPROP_INTERNAL_DTRACK variable' % label, rc == 0, msg)
        nt_b, _, _ = notes(extra, base_chart)
        nt_a, _, _ = notes(extra)
        result('R-1 %s: NOTES.txt identical to the base' % label, nt_b is not None and nt_b == nt_a)
    # The default form, which AS_BEFORE leaves out: compared once the base has the setting.
    base_values = yaml.safe_load(open(os.path.join(base_chart, 'values.yaml')))
    if 'listenAddress' in (base_values.get('global') or {}):
        same_as_base('R-1 default values, global.listenAddress as the charts set it: base and head identical', [], flags=KEYCLOAK_AS_BEFORE)
    else:
        print('SKIP R-1 default values, global.listenAddress as the charts set it: the base has no global.listenAddress')
    # Control: two head renders without the normalizer differ only in the generated values.
    _, r1, _ = template([])
    _, r2, _ = template([])
    diff = [(a, b) for a, b in zip(r1.splitlines(), r2.splitlines()) if a != b]
    allowed = re.compile(r'^\s+(systemSecret|token|checksum/rebom-tea-caller|ADMIN_PASSWORD):')
    odd = [a for a, b in diff if not allowed.match(a)]
    keys = sorted({a.strip().split(':')[0] for a, b in diff})
    result('R-1 control: two head renders differ only in %s (%d lines)' % (keys, len(diff)),
           not odd and len(r1.splitlines()) == len(r2.splitlines()), '; '.join(odd[:3]))

# ---------------------------------------------------------------- R-2, R-5, R-6, R-7
one = check('R-2/R-5/R-6/R-7 one.yaml (R-20 (a): no egress policy)', 'default', f('one.yaml'))
check('R-5/R-6 two.yaml', 'default,second', f('two.yaml'))
check('R-5 trivy.yaml', 'default', f('trivy.yaml'), ['--trivy', 'my-trivy'])
check('R-5 trivy.existingSecret without an instance', '', ['--set', 'dependencyTrack.trivy.existingSecret=my-trivy'])
check('R-6 one.yaml with networkPolicy.enabled=false', 'default', f('one.yaml') + ['--set', 'networkPolicy.enabled=false'],
      ['--np-off'])
for vf in ('one.yaml', 'two.yaml'):
    rc, out, err = template(f(vf))
    rc2, msg = script('check_networkpolicy.py', [], out)
    result('R-6 check_networkpolicy.py on %s' % vf, rc == 0 and rc2 == 0, '' if rc2 == 0 else msg)
check('R-6 extra-ingress.yaml', 'default', f('extra-ingress.yaml'),
      ['--extra-ingress', os.path.join(TESTS, 'dtrack', 'extra-ingress.yaml')])
refused('R-6 extraIngress rule without from is refused',
        f('one.yaml') + ['--set-json', 'dependencyTrack.networkPolicy.api.extraIngress=[{"ports":[{"port":8080}]}]'],
        ['networkPolicy.api.extraIngress[0] has no from'])
refused('R-6 postgres extraIngress rule without from is refused',
        f('one.yaml') + ['--set-json', 'dependencyTrack.networkPolicy.postgres.extraIngress=[{"ports":[{"port":5432}]}]'],
        ['networkPolicy.postgres.extraIngress[0] has no from'])
check('R-7 emptydir.yaml', 'default', f('emptydir.yaml'), ['--files', 'emptyDir'])
refused('R-7 fileStorage.type bogus is refused', f('one.yaml') + ['--set', 'dependencyTrack.fileStorage.type=bogus'],
        ['fileStorage.type "bogus"'])

# ---------------------------------------------------------------- R-3
check('R-3 plaintext.yaml', 'default', f('plaintext.yaml'),
      ['--mode', 'plaintext', '--secrets-from', os.path.join(TESTS, 'dtrack', 'plaintext.yaml')])
check('R-3 sealed.yaml', 'default', f('sealed.yaml'),
      ['--mode', 'sealed', '--secrets-from', os.path.join(TESTS, 'dtrack', 'sealed.yaml')])
check('R-3 none.yaml', 'default', f('none.yaml'), ['--mode', 'none'])
refused('R-3 plaintext with an empty secrets.kek is refused',
        f('plaintext.yaml') + ['--set', 'dependencyTrack.instances[0].secrets.kek='],
        ['dependencyTrack.instances "default"', 'requires secrets.kek'])
refused('R-3 sealed with an empty secrets.pgpassword is refused',
        f('sealed.yaml') + ['--set', 'dependencyTrack.instances[0].secrets.pgpassword='],
        ['dependencyTrack.instances "default"', 'requires secrets.pgpassword'])
refused('R-3 mode bogus is refused', f('one.yaml') + ['--set', 'dependencyTrack.create_secret_in_chart=bogus'],
        ['create_secret_in_chart "bogus"', 'generated, plaintext, sealed or none'])

# ---------------------------------------------------------------- R-4
refused('R-4 two entries named default', f('one.yaml') + ['--set', 'dependencyTrack.instances[1].name=default'],
        ['dependencyTrack.instances[1]', 'unique'])
refused('R-4 name Bad_Name', ['--set', 'dependencyTrack.instances[0].name=Bad_Name,dependencyTrack.instances[0].enabled=true'],
        ['dependencyTrack.instances[0]', 'Bad_Name'])
refused('R-4 name of 21 characters', ['--set', 'dependencyTrack.instances[0].name=%s,dependencyTrack.instances[0].enabled=true' % ('a' * 21)],
        ['dependencyTrack.instances[0]', 'a' * 21])
refused('R-4 release name too long for the StatefulSet', f('one.yaml'), ['dependencyTrack.instances[0]', 'more than 52'],
        release='r' * 29)

# ---------------------------------------------------------------- R-9
for label, extra in (('default values', []), ('one.yaml', f('one.yaml')), ('egress.yaml', f('egress.yaml')),
                     ('java-options.yaml', f('java-options.yaml')), ('ip-any.yaml', f('ip-any.yaml'))):
    rc, out, err = helm(['lint', '.'] + extra)
    result('R-9 helm lint %s' % label, rc == 0, '' if rc == 0 else (out + err).strip()[-300:])

# ---------------------------------------------------------------- R-10
rc, out, err = template(['--set', OPT_IN])
if rc != 0:
    result('R-10 (a) opt-in on the command line', False, err.strip())
else:
    rc2, msg = script('check_dtrack.py', ['default'], out)
    result('R-10 (a) opt-in on the command line', rc2 == 0, msg.splitlines()[-1] if rc2 == 0 else msg)
refused('R-10 (b) enabled=true alone is refused', ['--set', 'dependencyTrack.instances[0].enabled=true'],
        ['has no name', '--set dependencyTrack.instances[0].name=default,dependencyTrack.instances[0].enabled=true'])
refused('R-10 (c) plaintext without secrets', ['--set', OPT_IN, '--set', 'dependencyTrack.create_secret_in_chart=plaintext'],
        ['dependencyTrack.instances "default"', 'requires secrets.'])
refused('R-10 (d) sealed without secrets', ['--set', OPT_IN, '--set', 'dependencyTrack.create_secret_in_chart=sealed'],
        ['dependencyTrack.instances "default"', 'requires secrets.'])
check('R-10 (e) second entry without enabled', 'default', ['--set', OPT_IN + ',dependencyTrack.instances[1].name=second'])
for label, text in (('README.md', open(os.path.join(CHART, 'README.md')).read()), ('values.yaml', values_comment())):
    result('R-10 %s quotes the opt-in command' % label, OPT_IN_CMD in text)

# ---------------------------------------------------------------- R-11
# The sentences of today are read from the NOTES of the branch base, rendered with the same command.
knobs = ['-f', os.path.join(TESTS, 'egress', 'knobs.yaml')]
np_off = ['--set', 'networkPolicy.enabled=false']
base_off = notes(np_off, base_chart)[0] if base_chart else None
base_knobs = notes(knobs, base_chart)[0] if base_chart else None
m = re.search(r'NetworkPolicies are OFF .*?cluster\.\n', base_off or '', re.S)
OFF_TODAY = m.group(0) if m else None
m = re.search(r'To switch every policy off, set.*?together\.', base_knobs or '', re.S)
SWITCH_TODAY = m.group(0) if m else None
result('R-11 base sentences found in the base NOTES', bool(OFF_TODAY and SWITCH_TODAY))
nt, _, err = notes(np_off)
result('R-11 (a) NOTES identical to the base, OFF sentence today\'s, no Dependency-Track line',
       nt is not None and base_off is not None and nt == base_off and bool(OFF_TODAY) and OFF_TODAY in nt
       and 'Dependency-Track' not in nt, err.strip()[:200])
nt, out, err = notes(np_off + ['--set', OPT_IN])
want = ((OFF_TODAY or '')[:-len('.\n')] + ', except the internal Dependency-Track pods: their policies\n'
        '(rel-dtrack-default-api, rel-dtrack-default-postgres) are always rendered.') if OFF_TODAY else None
manifest = out[:out.find('\nNOTES:\n')] if out else ''
pols = sorted(d['metadata']['name'] for d in yaml.safe_load_all(manifest.split('\nMANIFEST:\n', 1)[-1])
              if isinstance(d, dict) and d.get('kind') == 'NetworkPolicy') if nt is not None else []
result('R-11 (b) OFF sentence names the exception; exactly the two policies rendered',
       nt is not None and bool(want) and want in nt and pols == ['rel-dtrack-default-api', 'rel-dtrack-default-postgres'], str(pols))
nt, _, _ = notes(knobs)
result('R-11 (c) NOTES identical to the base without the opt-in, switch sentence today\'s',
       nt is not None and nt == base_knobs and bool(SWITCH_TODAY) and SWITCH_TODAY + '\n' in nt and 'Dependency-Track' not in nt)
nt, _, _ = notes(knobs + ['--set', OPT_IN])
result('R-11 (c) switch sentence carries the second sentence with the opt-in',
       nt is not None and bool(SWITCH_TODAY) and ((SWITCH_TODAY or '') + ' The ingress policies of the internal Dependency-Track pods stay:\nthey have no switch.') in nt)
nt, out, _ = notes(['--set', OPT_IN])
para = nt[nt.find('Internal Dependency-Track'):] if nt else ''
secret_vals = []
for d in yaml.safe_load_all(out.split('\nMANIFEST:\n', 1)[-1].split('\nNOTES:\n')[0] if out else ''):
    if isinstance(d, dict) and d.get('kind') == 'Secret' and '-dtrack-' in d['metadata']['name']:
        for k, v in (d.get('data') or {}).items():
            if k == 'username':
                continue
            secret_vals += [v, base64.b64decode(v).decode()]
leak = [v for v in secret_vals if v and v in (nt or '')]
result('R-11 (d) NOTES paragraph printed with the warning',
       bool(para) and all(w in para for w in WARNING_WORDS), 'missing: %s' % [w for w in WARNING_WORDS if w not in para])
result('R-11 (d) NOTES holds no Secret value (%d values searched)' % len(secret_vals), bool(secret_vals) and not leak)
for label, text in (('README section', readme_section()), ('values comment', values_comment())):
    result('R-11 (d) %s carries the warning' % label, all(w in text for w in WARNING_WORDS),
           'missing: %s' % [w for w in WARNING_WORDS if w not in text])

# ---------------------------------------------------------------- R-12
# The disabling command of the README's reset step, run after values that enable the instance: with an instance still
# running, the next command of the step (kubectl delete pvc) hangs.
m = re.search(r'helm upgrade <r> \. -n <ns> -f <your values>\.yaml --set (\S+enabled=false)\n', readme_section())
result('R-12 the README reset step quotes the disabling command', bool(m))
if m:
    disable = ['--set', m.group(1).replace('<n>', 'default')]
    for values, kept in (('one.yaml', ''), ('two.yaml', 'second')):
        rid = 'R-12 the disabling command after %s leaves %s' % (values, kept or 'no instance')
        extra = ['-f', os.path.join(TESTS, 'dtrack', values)] + disable
        if kept:
            check(rid, kept, extra)
            continue
        rc, out, err = template(extra)
        left = [d['metadata']['name'] for d in yaml.safe_load_all(out)
                if isinstance(d, dict) and '-dtrack-' in d['metadata']['name']] if rc == 0 else [err.strip()[:300]]
        result(rid, not left, str(left))

# ---------------------------------------------------------------- R-20
# Outbound traffic: nothing is rendered without the switch, and an absent or null block reads as off.
NP = 'dependencyTrack.networkPolicy.'
EG = NP + 'api.egress.'
ALL4 = {'ipBlock': {'cidr': '0.0.0.0/0'}}
ALL6 = {'ipBlock': {'cidr': '::/0'}}
HTTPS = [{'port': 443, 'protocol': 'TCP'}]
ON = ['--set', EG + 'enabled=true']


def js(key, value):
    return ['--set-json', '%s=%s' % (NP + key, json.dumps(value))]


def egress_file(name):
    return ['--egress', os.path.join(TESTS, 'dtrack', name)]


def np_check(rid, extra):
    rc, out, err = template(extra)
    rc2, msg = script('check_networkpolicy.py', [], out) if rc == 0 else (1, err.strip()[:300])
    result(rid, rc2 == 0, '' if rc2 == 0 else msg)
    return out


def egress_names(out):
    return sorted(d['metadata']['name'] for d in yaml.safe_load_all(out)
                  if isinstance(d, dict) and d.get('kind') == 'NetworkPolicy' and d['metadata']['name'].endswith('-egress'))


api_change_only('R-20 (b) plaintext.yaml with ipFamily=any: base and head identical but for R-48',
                f('plaintext.yaml') + ['--set', 'dependencyTrack.ipFamily=any'], ['default'])
check('R-20 (c) the switch without an instance', '', ON)
for key in ('dependencyTrack.networkPolicy', NP + 'api', NP + 'api.egress'):
    check('R-20 (d) %s=null' % key, 'default', f('one.yaml') + ['--set', key + '=null'])
check('R-20 (d) postgres.egress=null with the switch on', 'default',
      f('egress-min.yaml') + ['--set', NP + 'postgres.egress=null'], egress_file('egress-min.yaml'))

# ---------------------------------------------------------------- R-21
# The rebom policy, whose rule pieces are shared, renders what the base renders (R-1 has knobs.yaml).
for name in ('extra.yaml', 'external-postgres.yaml', 'nat64.yaml', 'no-public.yaml', 'leftover.yaml'):
    same_as_base('R-21 tests/egress/%s: base and head identical' % name, ['-f', os.path.join(TESTS, 'egress', name)])
refused('R-21 tests/egress/no-to.yaml is refused', ['-f', os.path.join(TESTS, 'egress', 'no-to.yaml')],
        ['networkPolicy.rebomBackend.egress.extraEgress[0] has no "to"'])

# ---------------------------------------------------------------- R-22 to R-25
for rid, name, instances, opts in (('R-22', 'egress-min.yaml', 'default', []),
                                   ('R-23', 'egress.yaml', 'default,second', ['--trivy', 'my-trivy']),
                                   ('R-24', 'egress-knobs.yaml', 'default', [])):
    check('%s %s' % (rid, name), instances, f(name), opts + egress_file(name))
    np_check('%s check_networkpolicy.py on %s' % (rid, name), f(name))
check('R-25 egress-min.yaml with networkPolicy.enabled=false', 'default',
      f('egress-min.yaml') + ['--set', 'networkPolicy.enabled=false'], ['--np-off'] + egress_file('egress-min.yaml'))

# ---------------------------------------------------------------- R-26
MIN = f('egress-min.yaml')
no_to = [{'ports': [{'port': 443}]}]
every4 = [{'to': [ALL4], 'ports': HTTPS}]
refused('R-26 a Trivy Secret without a rule', f('trivy.yaml') + ON, ['trivy.existingSecret', 'extraEgress'])
refused('R-26 api rule without to', MIN + js('api.egress.extraEgress', no_to), ['api.egress.extraEgress[0] has no "to"'])
refused('R-26 postgres rule without to', MIN + js('postgres.egress.extraEgress', no_to),
        ['postgres.egress.extraEgress[0] has no "to"'])
refused('R-26 enabled is a string', f('one.yaml') + ['--set-string', EG + 'enabled=yes'], ['must be true or false'])
refused('R-26 ipFamilies IPv5', MIN + ['--set', EG + 'public.ipFamilies={IPv5}'],
        [EG + 'public.ipFamilies', 'is not IPv4 or IPv6'])
refused('R-26 extraExcept fd00::/8', MIN + ['--set', EG + 'public.extraExcept={fd00::/8}'],
        [EG + 'public.extraExcept', 'outside 2000::/3'])
refused('R-26 api.egress is a string', f('one.yaml') + ['--set', NP + 'api.egress=on'], ['api.egress must be a map'])
refused('R-26 api.egress is false', f('one.yaml') + ['--set', NP + 'api.egress=false'], ['api.egress must be a map'])
refused('R-26 postgres.egress is a string', MIN + ['--set', NP + 'postgres.egress=on'], ['postgres.egress must be a map'])
refused('R-26 api rule for 0.0.0.0/0', MIN + js('api.egress.extraEgress', every4),
        ['api.egress.extraEgress[0] names 0.0.0.0/0 without except', 'public.ports'])
refused('R-26 api rule whose second peer is ::/0',
        MIN + js('api.egress.extraEgress', [{'to': [{'ipBlock': {'cidr': '10.0.0.1/32'}}, ALL6], 'ports': HTTPS}]),
        ['names ::/0 without except'])
refused('R-26 postgres rule for 0.0.0.0/0', MIN + js('postgres.egress.extraEgress', every4),
        ['postgres.egress.extraEgress[0] names 0.0.0.0/0'])
refused('R-26 a Trivy Secret with a rule for 0.0.0.0/0', f('trivy.yaml') + ON + js('api.egress.extraEgress', every4),
        ['api.egress.extraEgress[0] names 0.0.0.0/0 without except'])
ten = ['0.0.0.0/8', '10.0.0.0/8', '100.64.0.0/10', '168.63.129.16/32', '169.254.0.0/16', '172.16.0.0/12', '192.0.0.0/24',
       '192.168.0.0/16', '198.18.0.0/15', '240.0.0.0/4']
np_check('R-26 0.0.0.0/0 with except renders', MIN + js('api.egress.extraEgress', [
    {'to': [{'ipBlock': {'cidr': '0.0.0.0/0', 'except': ten}}], 'ports': [{'port': 8443, 'protocol': 'TCP'}]}]))
out = np_check('R-26 a Trivy Secret with a /32 rule renders', f('trivy.yaml') + ON + js('api.egress.extraEgress', [
    {'to': [{'ipBlock': {'cidr': '203.0.113.10/32'}}], 'ports': HTTPS}]))
names = egress_names(out)
result('R-26 a Trivy Secret with a /32 rule has the two egress policies',
       names == ['rel-dtrack-default-api-egress', 'rel-dtrack-default-postgres-egress'], str(names))

# ---------------------------------------------------------------- R-27
check('R-27 trivy.yaml, a rule without to, switch off', 'default', f('trivy.yaml') + js('api.egress.extraEgress', no_to),
      ['--trivy', 'my-trivy'])
check('R-27 one.yaml, a rule for 0.0.0.0/0, switch off', 'default', f('one.yaml') + js('api.egress.extraEgress', every4))

# ---------------------------------------------------------------- R-28
SENTENCE = '(dependencyTrack.networkPolicy.api.egress.enabled)'
nt, _, err = notes(f('egress.yaml'))
i = (nt or '').find(SENTENCE)
result('R-28 NOTES says that outbound traffic is restricted', i >= 0 and 'CNI' in nt[i:i + 600], err.strip()[:200])
nt, _, err = notes(f('one.yaml'))
result('R-28 NOTES does not say so with the switch off', nt is not None and SENTENCE not in nt, err.strip()[:200])

# ---------------------------------------------------------------- R-29
HOSTS = ('nvd.nist.gov storage.googleapis.com api.github.com epss.empiricalsecurity.com www.cisa.gov '
         'raw.githubusercontent.com repo1.maven.org packages.atlassian.com repository.jboss.org repo.clojars.org '
         'maven.google.com registry.npmjs.org pypi.org api.nuget.org rubygems.org proxy.golang.org index.crates.io '
         'repo.packagist.org hex.pm github.com hackage.haskell.org fastapi.metacpan.org channels.nixos.org').split()
words = [EG + 'enabled', 'DT_OUTBOUND_ALLOWED_DESTINATIONS', '-postgres-egress', '`dns.to`', '`0.0.0.0/0`'] + ['`%s`' % h for h in HOSTS]
lacks = [w for w in words if w not in readme_section()]
result('R-29 README section holds the switch, the limits and the %d hosts' % len(HOSTS), len(HOSTS) == 23 and not lacks,
       'missing: %s' % lacks if lacks else '')
lacks = [w for w in ('api.egress', 'BEFORE YOU ENABLE IT', '0.0.0.0/0') if w not in np_values_comment()]
result('R-29 values comment', not lacks, 'missing: %s' % lacks if lacks else '')

# ---------------------------------------------------------------- R-30
# IPv4 only by default. Every check() above asserts it too: --ip-family IPv4 is the default of check_dtrack.py.
FAMILY = 'dependencyTrack.ipFamily'
ANY = ['--set', FAMILY + '=any']
V4 = ['--ip-family', 'IPv4']
for name, instances, opts in (
        ('one.yaml', 'default', []), ('two.yaml', 'default,second', []),
        ('plaintext.yaml', 'default', ['--mode', 'plaintext', '--secrets-from', os.path.join(TESTS, 'dtrack', 'plaintext.yaml')]),
        ('egress.yaml', 'default,second', ['--trivy', 'my-trivy'] + egress_file('egress.yaml'))):
    check('R-30 %s: IPv4 only' % name, instances, f(name), V4 + opts)
check('R-30 ipFamily=null reads as IPv4', 'default', f('one.yaml') + ['--set', FAMILY + '=null'], V4)
check('R-30 ip-any.yaml: every family', 'default', f('ip-any.yaml'), ['--ip-family', 'any'])

# ---------------------------------------------------------------- R-31
EXTRA_ENV = 'dependencyTrack.apiServer.extraEnv'
JO = 'EXTRA_JAVA_OPTIONS'
FLAG = '-Djava.net.preferIPv4Stack=true'
THREADS = '-Djdk.virtualThreadScheduler.parallelism=16'
FROM = {'secretKeyRef': {'name': 's', 'key': 'k'}}


def extra_env(entries):
    return ['--set-json', '%s=%s' % (EXTRA_ENV, json.dumps(entries))]


def added_env(rid, extra, want, instance='default'):
    """The env entries after the chart's ten are exactly these."""
    rc, out, err = template(extra)
    dep = [d for d in yaml.safe_load_all(out) if isinstance(d, dict) and d.get('kind') == 'Deployment'
           and d['metadata']['name'] == 'rel-dtrack-%s-api' % instance] if rc == 0 else []
    have = dep[0]['spec']['template']['spec']['containers'][0]['env'][10:] if dep else err.strip()[:300]
    result(rid, have == want, '' if have == want else str(have))


options = ['--extra-env', os.path.join(TESTS, 'dtrack', 'java-options.yaml')]
check('R-31 java-options.yaml: own options between the two of the chart', 'default,second', f('java-options.yaml'), V4 + options)
check('R-31 java-options.yaml with ipFamily=any: own options after the thread option', 'default,second', f('java-options.yaml') + ANY,
      ['--ip-family', 'any'] + options)
for family, last in (([], ' ' + FLAG), (ANY, '')):
    label = 'ipFamily=any, ' if family else ''
    added_env('R-31 %sfirst instance: options kept, in their place' % label, f('java-options.yaml') + family, [
        {'name': 'A', 'value': 'a'},
        {'name': JO, 'value': THREADS + ' -Dlogback.configurationFile=logback-json.xml -Xss1m' + last},
        {'name': 'B', 'value': '$(A)'}])
    added_env('R-31 %ssecond instance: its own list' % label, f('java-options.yaml') + family,
              [{'name': JO, 'value': THREADS + ' -Dx=1' + last}], 'second')
    added_env('R-31 %sthe text inside an own value is untouched' % label,
              f('one.yaml') + family + extra_env([{'name': JO, 'value': ' -Da=1  -Db=2 '}]),
              [{'name': JO, 'value': THREADS + ' -Da=1  -Db=2' + last}])
alone = {'name': JO, 'value': THREADS + ' ' + FLAG}
other_env = {'name': 'OTHER', 'valueFrom': FROM}
for label, entries, want in (
        ('an entry of another name: the options first', [other_env], [alone, other_env]),
        ('an empty value', [{'name': JO, 'value': ''}], [alone]),
        ('a value of spaces', [{'name': JO, 'value': '  '}], [alone]),
        ('no value key', [{'name': JO}], [alone]),
        ('extraEnv null', None, [alone]),
        ('extraEnv an empty string', '', [alone])):
    added_env('R-31 ' + label, f('one.yaml') + extra_env(entries), want)
    added_env('R-31 ipFamily=any, ' + label, f('one.yaml') + ANY + extra_env(entries),
              [dict(e, value=THREADS) if e == alone else e for e in want])

# ---------------------------------------------------------------- R-32
AT = 'dependencyTrack.instances "default": apiServer.extraEnv'
HIDDEN = 'hunter2'
hidden_env = {'name': 'A', 'value': HIDDEN}
refers = [hidden_env, {'name': JO, 'valueFrom': FROM}]
true_flag = [{'name': JO, 'value': FLAG}]
# With either ipFamily. The way out stands in the message, and no message quotes a value.
WAY_OUT = [AT + '[1]', JO, 'valueFrom', 'not a string', THREADS, FLAG, 'Keep the reference in an earlier entry of another name',
           '$(THAT_NAME)', 'do not copy a password into the values']
for label, entries, must in (
        ('EXTRA_JAVA_OPTIONS from a reference', refers, WAY_OUT),
        ('EXTRA_JAVA_OPTIONS as a number', [hidden_env, {'name': JO, 'value': 5}], WAY_OUT),
        ('a second EXTRA_JAVA_OPTIONS', [{'name': JO, 'value': '-Dx=' + HIDDEN}, {'name': JO, 'value': '-Dy=' + HIDDEN}],
         [AT + '[1]', 'second EXTRA_JAVA_OPTIONS']),
        ('extraEnv as a map', {JO: '-Dx=' + HIDDEN}, [AT, 'must be a list']),
        ('extraEnv as a text', '-Dx=' + HIDDEN, [AT, 'must be a list'])):
    refused('R-32 %s is refused' % label, f('one.yaml') + extra_env(entries), must, never=HIDDEN)
    refused('R-32 %s is refused with ipFamily=any' % label, f('one.yaml') + ANY + extra_env(entries), must, never=HIDDEN)
for label, name, value in (
        ('the property set to false', JO, '-Dx=%s -Djava.net.preferIPv4Stack=false' % HIDDEN),
        ('the property set to true', JO, '-Dx=%s %s' % (HIDDEN, FLAG)),
        ('the property in _JAVA_OPTIONS', '_JAVA_OPTIONS', '-Dx=%s -Djava.net.preferIPv4Stack=false' % HIDDEN)):
    refused('R-32 %s is refused' % label, f('one.yaml') + extra_env([{'name': name, 'value': value}]),
            [AT + '[0]', 'java.net.preferIPv4Stack', name], never=HIDDEN)
# The way out of the message works: the other entry keeps its reference.
through = [other_env, {'name': JO, 'value': '$(OTHER)'}]
added_env('R-32 a reference through another entry', f('one.yaml') + extra_env(through),
          [other_env, {'name': JO, 'value': '%s $(OTHER) %s' % (THREADS, FLAG)}])
added_env('R-32 a reference through another entry with ipFamily=any', f('one.yaml') + ANY + extra_env(through),
          [other_env, {'name': JO, 'value': THREADS + ' $(OTHER)'}])
for value, how in (('ipv4', '--set'), ('IPv6', '--set'), ('', '--set-string'), ('true', '--set')):
    refused('R-32 ipFamily %r is refused' % value, f('one.yaml') + [how, '%s=%s' % (FAMILY, value)],
            ['dependencyTrack.ipFamily "%s"' % value, 'IPv4', 'any'])
added_env('R-32 the property with ipFamily=any is kept', f('one.yaml') + ANY + extra_env(true_flag),
          [{'name': JO, 'value': THREADS + ' ' + FLAG}])
check('R-32 a bad ipFamily without an instance renders', '', ['--set', FAMILY + '=ipv4'])

# ---------------------------------------------------------------- R-33
nt, _, err = notes(f('one.yaml'))
lacks = [w for w in ('exec deploy/rel-dtrack-default-api -- netstat -ltn', FAMILY, 'Init:0/1') if w not in (nt or '')]
result('R-33 NOTES with IPv4: the listener check and the setting', not lacks, 'missing: %s' % lacks if lacks else '')
nt, _, err = notes(f('ip-any.yaml'))
lacks = [w for w in (FAMILY + ': any', 'link-local') if w not in (nt or '')]
result('R-33 NOTES with any: the open path, no listener check', not lacks and 'netstat' not in nt,
       'missing: %s' % lacks if lacks else '')
for label, text, words in (
        ('README section', readme_section(), (FAMILY, 'netstat -ltn', 'java.net.preferIPv4Stack', 'Init:0/1', 'link-local')),
        ('values comment', family_values_comment(), ('ipFamily', 'IPv4', 'any', 'link-local', 'Init:0/1'))):
    lacks = [w for w in words if w not in text]
    result('R-33 %s' % label, not lacks, 'missing: %s' % lacks if lacks else '')

# ---------------------------------------------------------------- R-34
LISTEN = 'global.listenAddress'
LIST = 'postgresql.primary.extraEnvVars'
CHART_VALUES = yaml.safe_load(open(os.path.join(CHART, 'values.yaml')))


def listens(rid, extra, setting='podIP', opts=()):
    rc, out, err = template(extra)
    rc2, msg = script('check_listen_address.py', [setting] + list(opts), out) if rc == 0 else (1, err.strip()[:300])
    result(rid, rc2 == 0, msg)
    return out


listens('R-34 default values', [])

# ---------------------------------------------------------------- R-35
listens('R-35 keycloak.strict_host=true', ['--set', 'keycloak.strict_host=true'])
listens('R-35 keycloak.strict_host=false', ['--set', 'keycloak.strict_host=false'])
if 'spawned' in open(os.path.join(CHART, 'templates', 'keycloak.yaml')).read():
    listens('R-35 keycloak.spawned=true', ['--set', 'keycloak.strict_host=false,keycloak.spawned=true'])

# ---------------------------------------------------------------- R-36
EVERY = ['--set', LISTEN + '=any']
NOTES_ANY = 'global.listenAddress is any: the pods listen on every address they have.'
listens('R-36 any', EVERY, 'any')
listens('R-36 any, the main database with an empty list', AS_BEFORE, 'any', ['--main-list', 'empty'])
listens('R-36 any, keycloak.strict_host=true', EVERY + ['--set', 'keycloak.strict_host=true'], 'any')
same_as_base('R-36 any and an empty list: base and head identical', [])
nt, _, err = notes(EVERY)
result('R-36 NOTES says that the setting is any', nt is not None and NOTES_ANY + '\n' in nt, err.strip()[:200])
nt, _, err = notes([])
result('R-36 NOTES does not say so by default', nt is not None and LISTEN not in nt, err.strip()[:200])

# ---------------------------------------------------------------- R-37
for value, how in (('IPv4', '--set'), ('podip', '--set'), ('PodIP', '--set'), ('', '--set-string'), ('true', '--set'), ('5', '--set')):
    refused('R-37 %r is refused' % value, [how, '%s=%s' % (LISTEN, value)],
            ['global.listenAddress "%s" is not valid: use podIP (the pods listen on their own pod address only) or any '
             '(they listen on every address they have).' % value])
listens('R-37 null reads as podIP', ['--set', LISTEN + '=null'])
listens('R-37 no global block reads as podIP', ['--set', 'global=null'])

# ---------------------------------------------------------------- R-38
FIX = ("Copy the two entries of this chart's values.yaml (REARM_POD_IP, then POSTGRESQL_EXTRA_FLAGS) into your values and add "
       'your own flags to that value, or set global.listenAddress: any.')
POD = CHART_VALUES['postgresql']['primary']['extraEnvVars'][0]
FLAGS = CHART_VALUES['postgresql']['primary']['extraEnvVars'][1]
SET = '-c listen_addresses=127.0.0.1,' + REF
OWN = {'name': 'TZ', 'value': 'UTC'}
MESSAGES = {
    '1': (LIST + ' is empty while global.listenAddress is podIP, so the main database would listen on every address.',
          '--reuse-values does not get it (use --reset-then-reuse-values, which needs Helm 3.14 or later, or -f', FIX),
    '2': (LIST + " replaces the chart's list and has no POSTGRESQL_EXTRA_FLAGS entry, so the main database would listen on every "
          'address while global.listenAddress is podIP.', FIX),
    '3': ('(POSTGRESQL_EXTRA_FLAGS) must set listen_addresses exactly once and on its first line, as ' + SET
          + ', while global.listenAddress is podIP.', FIX),
    '4': (' uses %s, and no entry REARM_POD_IP comes before it: Kubernetes fills the reference in only from an earlier entry, and '
          'without it the main database listens on 127.0.0.1 alone.' % REF, 'or remove the reference.'),
    '5': ('(POSTGRESQL_EXTRA_FLAGS) has no plain value (valueFrom, or not a string), so the chart cannot see which addresses the '
          'main database listens on.', FIX),
    '6': ('(REARM_POD_IP) must take its value from fieldRef status.podIP.', FIX),
    '6, REARM_POD_IP twice': (LIST + ' names REARM_POD_IP twice.', FIX),
    '6, POSTGRESQL_EXTRA_FLAGS twice': (LIST + ' names POSTGRESQL_EXTRA_FLAGS twice.', FIX),
    'no list': (LIST + ' must be a list while global.listenAddress is podIP.', FIX),
}


def own_flags(value):
    return dict(FLAGS, value=value)


# (state, the list, the message with podIP or None, the message with any or None)
STATES = [
    ('U0 the list of the chart', None, None, None),
    ('U1 an own list without the two entries', [OWN], '2', None),
    ('U2 the two entries and one more', [POD, FLAGS, OWN], None, None),
    ('U2b an own flag added to the value', [POD, own_flags(FLAGS['value'] + ' -c work_mem=8MB')], None, None),
    ('U2c the value ends with a line break', [POD, own_flags(SET + '\n')], None, None),
    ('U2d an own flag before the address', [POD, own_flags('-c work_mem=8MB ' + SET)], None, None),
    ('U3 every address', [POD, own_flags('-c listen_addresses=*')], '3', None),
    ('U3b the flags before REARM_POD_IP', [FLAGS, POD], '4', '4'),
    ('U3c the flags without REARM_POD_IP', [FLAGS], '4', '4'),
    ('U3d one more address', [POD, own_flags(SET + ',0.0.0.0')], '3', None),
    ('U3e own flags without listen_addresses', [POD, own_flags('-c work_mem=8MB')], '3', None),
    ('U3f the setting on a second line', [POD, own_flags('-c work_mem=8MB\n' + SET)], '3', None),
    ('U3g a second listen_addresses on a second line', [POD, own_flags(SET + '\n-c listen_addresses=*')], '3', None),
    ('U3h a second setting as listen-addresses', [POD, own_flags(SET + ' --listen-addresses=*')], '3', None),
    ('U3i a second setting as -h', [POD, own_flags(SET + ' -h *')], '3', None),
    ('U3j a second setting as -i', [POD, own_flags(SET + ' -i')], '3', None),
    ('U4 the flags from a reference', [POD, {'name': FLAGS['name'], 'valueFrom': FROM}], '5', None),
    ('U4b REARM_POD_IP as a plain value', [{'name': 'REARM_POD_IP', 'value': '10.1.2.3'}, FLAGS], '6', None),
    ('U4c the flags as a number', [POD, own_flags(5)], '5', None),
    ('U5 an empty list', [], '1', None),
    ('U6 REARM_POD_IP twice', [POD, POD, FLAGS], '6, REARM_POD_IP twice', None),
    ('U6b the flags twice', [POD, FLAGS, FLAGS], '6, POSTGRESQL_EXTRA_FLAGS twice', None),
    ('U7 a string', 'x', 'no list', None),
]
for state, entries, with_pod_ip, with_any in STATES:
    chosen = [] if entries is None else ['--set-json', '%s=%s' % (LIST, json.dumps(entries))]
    for setting, number in (('podIP', with_pod_ip), ('any', with_any)):
        rid = 'R-38 %s, %s' % (state, setting)
        extra = chosen + ['--set', '%s=%s' % (LISTEN, setting)]
        if number:
            refused('%s: message %s' % (rid, number), extra, MESSAGES[number])
            continue
        if not isinstance(entries, list) and entries is not None:
            continue  # any: the subchart's own error; the chart checks nothing
        rc, out, err = template(extra)
        db = [d for d in yaml.safe_load_all(out) if isinstance(d, dict) and d.get('kind') == 'StatefulSet'
              and d['metadata']['name'] == 'rel-postgresql'] if rc == 0 else []
        env = db[0]['spec']['template']['spec']['containers'][0]['env'] if db else []
        # The chart's value is a template: SET with podIP, empty with any.
        want = [dict(e, value=e['value'].replace(FLAGS['value'], SET if setting == 'podIP' else '')) if 'value' in e
                and isinstance(e['value'], str) else e for e in ([POD, FLAGS] if entries is None else entries)]
        have = env[len(env) - len(want):] if want else [e for e in env if e['name'] in (POD['name'], FLAGS['name'])]
        # A block value may lose its last line break in the subchart's YAML.
        same = [dict(e, value=str(e['value']).rstrip('\n')) if 'value' in e else e for e in have] \
            == [dict(e, value=str(e['value']).rstrip('\n')) if 'value' in e else e for e in want]
        result(rid + ': renders as written', bool(db) and same, '' if same else (err.strip()[:300] or str(have)))
off = ['--set', 'postgresql.enabled=false']
listens('R-38 postgresql.enabled=false with U1: nothing is checked', off + ['--set-json', '%s=%s' % (LIST, json.dumps([OWN]))],
        opts=['--absent', 'main-database'])
refused('R-38 postgresql.enabled=true with U1: message 2', ['--set', 'postgresql.enabled=true', '--set-json',
                                                           '%s=%s' % (LIST, json.dumps([OWN]))], MESSAGES['2'])

# ---------------------------------------------------------------- R-39
listens('R-39 use_external_postgres=true', ['--set', 'use_external_postgres=true'],
        opts=['--absent', 'keycloak-database,rebom-database'])
listens('R-39 keycloak.enabled=false', ['--set', 'keycloak.enabled=false'], opts=['--absent', 'keycloak,keycloak-database'])
listens('R-39 ociArtifactService.enabled=false', ['--set', 'ociArtifactService.enabled=false'], opts=['--absent', 'artifact-service'])
out = listens('R-39 the bundled registry', ['--set', 'ociArtifactService.bundledRegistry.enabled=true'])
maps = [d for d in yaml.safe_load_all(out) if isinstance(d, dict) and d.get('kind') == 'ConfigMap' and '-zot' in d['metadata']['name']]
result('R-39 the address of the bundled registry is as before',
       len(maps) == 1 and '"address": "0.0.0.0"' in ' '.join(maps[0]['data'].values()))
listens('R-39 one.yaml', f('one.yaml'))
listens('R-39 one.yaml with ipFamily=any', f('one.yaml') + ANY)

# ---------------------------------------------------------------- R-40
# That no container has an env name twice is checked in every render above.
readme = open(os.path.join(CHART, 'README.md')).read()
result('R-40 README, "Network policies", names the two settings',
       'By default the backend, Keycloak and the databases listen on their pod address only (`global.listenAddress`), and the '
       'internal Dependency-Track pods on IPv4 only (`dependencyTrack.ipFamily`); the other pods of this chart may listen on every '
       'address.' in readme and 'rebom, the artifact service and the bundled registry listen on every address' not in readme)
m = re.search(r'^## Listen addresses\n(.*?)(?=^## )', readme, re.S | re.M)
section = m.group(1) if m else ''
lacks = [w for w in ('global.listenAddress', 'podIP', '`any`', 'port-forward', 'LISTEN_HOST', '--reuse-values',
                     '`--reset-then-reuse-values` (Helm 3.14 or later)', LIST) if w not in section]
result('R-40 README section "Listen addresses"', not lacks, 'missing: %s' % lacks if lacks else '')
lines = [ln[:80] for ln in readme.replace(section, '').splitlines() if 'Upgrading' in ln and '--reuse-values' in ln
         and 'see "Listen addresses"' not in ln]
result('R-40 no other "Upgrading" point of the README names --reuse-values without a reference to it', bool(section) and not lines, str(lines) if lines else '')
text = open(os.path.join(CHART, 'values.yaml')).read()
i = text.find('\nglobal:\n')
comment = text[i:text.find('\n  listenAddress: podIP', i)]
lacks = [w for w in ('podIP', 'any', 'dependencyTrack.ipFamily') if w not in comment]
result('R-40 values comment', i >= 0 and not lacks, 'missing: %s' % lacks if lacks else '')


# ---------------------------------------------------------------- R-41
# Every container of the chart, with every optional part on: each "enabled" that is false in values.yaml, so a part
# added later is on here too, and the options that have another name or live in the subchart.
def switched_on(block):
    out = {}
    for key, value in block.items():
        if key == 'enabled' and value in (False, 'false'):
            out[key] = True
        elif isinstance(value, dict) and switched_on(value):
            out[key] = switched_on(value)
    return out


on = switched_on(CHART_VALUES)
everything = os.path.join(tmp, 'everything.yaml')
yaml.safe_dump(on, open(everything, 'w'))
every_part = ['-f', everything] + f('egress.yaml') + ['--set', 'postgresql.metrics.enabled=true,postgresql.architecture=replication']
listens('R-41 every optional part on: each container has a listen address or a reason', every_part, opts=['--used-exceptions'])
listens('R-41 the same with any', every_part + EVERY, 'any', ['--used-exceptions'])
rc, out, err = template(every_part)
docs = [d for d in yaml.safe_load_all(out) if isinstance(d, dict)] if rc == 0 else []
ui = [d for d in docs if d['kind'] == 'Deployment' and d['metadata']['name'] == 'rel-ui']
if ui:
    ui[0]['spec']['template']['spec']['containers'].append({'name': 'added-later'})
    docs.append({'kind': 'DaemonSet', 'metadata': {'name': 'rel-new'}, 'spec': {'template': {'spec': {'containers': [{'name': 'c'}]}}}})
rc, msg = script('check_listen_address.py', ['podIP'], yaml.safe_dump_all(docs))
result('R-41 control: an unknown container and an unknown workload fail by name',
       rc != 0 and 'rel-ui, container added-later' in msg and 'rel-new, container c' in msg and len(msg.splitlines()) == 2, msg if rc == 0 else '')

# ---------------------------------------------------------------- R-42
# That no variable for GitHub is rendered without the setting is checked in every check() above.
GITHUB = 'dependencyTrack.github'
WITH_GITHUB = ['--github', 'my-github']
check('R-42 github.yaml: the flag and one optional reference, on the backend only', 'default', f('github.yaml'), WITH_GITHUB)
check('R-42 github.tokenKey names another key', 'default', f('github.yaml') + ['--set', GITHUB + '.tokenKey=pat'],
      WITH_GITHUB + ['--github-key', 'pat'])
check('R-42 github.tokenKey null reads as token', 'default', f('github.yaml') + ['--set', GITHUB + '.tokenKey=null'], WITH_GITHUB)
check('R-42 both Secrets', 'default', f('github.yaml') + ['--set', 'dependencyTrack.trivy.existingSecret=my-trivy'],
      WITH_GITHUB + ['--trivy', 'my-trivy'])
check('R-42 github.existingSecret without an instance', '', ['--set', GITHUB + '.existingSecret=my-github'])
check('R-42 values without a github block (an older release, --reuse-values)', 'default', f('one.yaml') + ['--set', GITHUB + '=null'])

# Without a Dependency-Track pod among them: setting the token, or taking it away, restarts the backend alone.
# The Secrets of the instance are left out, because each render generates new ones.
NO_SECRETS = ['--set', 'dependencyTrack.create_secret_in_chart=none']
without, with_token = docs_by_name(f('one.yaml') + NO_SECRETS), docs_by_name(f('github.yaml') + NO_SECRETS)
differ = sorted(k for k in set(without) | set(with_token) if without.get(k) != with_token.get(k))
result('R-42 the setting changes the backend Deployment and no other document', differ == ['Deployment/rel-backend'], str(differ))
nt_without, _, _ = notes(f('one.yaml'))
nt_with, _, _ = notes(f('github.yaml'))
result('R-42 NOTES.txt does not change with the setting', nt_with is not None and nt_with == nt_without)

# ---------------------------------------------------------------- R-43
# A GitHub token without Trivy needs no egress rule: api.github.com is reached through the public rule.
check('R-43 github.yaml with the egress policies and no Trivy Secret renders', 'default', f('egress-min.yaml') + f('github.yaml'),
      WITH_GITHUB + egress_file('egress-min.yaml'))
refused('R-43 a GitHub Secret does not stand in for the rule of a Trivy Secret',
        f('egress-min.yaml') + f('github.yaml') + ['--set', 'dependencyTrack.trivy.existingSecret=my-trivy'],
        ['trivy.existingSecret', 'extraEgress'])

# ---------------------------------------------------------------- R-44
def scanner_values_comment():
    text = open(os.path.join(CHART, 'values.yaml')).read()
    i = text.find('\n  trivy:\n', text.find('\ndependencyTrack:\n'))
    return text[i:text.find('\n  github:\n', i)] if '\n  github:\n' in text[i:] else ''


settings = (CHART_VALUES['dependencyTrack'].get('github') or {})
result('R-44 values.yaml: no Secret is named by default', settings == {'existingSecret': '', 'tokenKey': 'token'}, str(settings))
for label, text, words in (
        ('README section', readme_section(), ('`' + GITHUB + '.existingSecret`', '`github.tokenKey`', 'rollout restart')),
        ('values comment', scanner_values_comment(), ('GitHub', 'token', 'rollout restart', 'OSV'))):
    lacks = [w for w in words if w not in text]
    result('R-44 %s' % label, not lacks, 'missing: %s' % lacks if lacks else '')
result('R-44 README: a wrong Secret no longer promises a pod that does not start', 'CreateContainerConfigError' not in readme_section())

# ---------------------------------------------------------------- R-45
# Every check() above asserts the thread option and the probes too.
for name, instances in (('one.yaml', 'default'), ('two.yaml', 'default,second')):
    check('R-45 %s: the thread option before the IPv4 flag' % name, instances, f(name), V4)
    check('R-45 %s with ipFamily=any: the thread option' % name, instances, f(name) + ANY, ['--ip-family', 'any'])

# ---------------------------------------------------------------- R-46
OWN_THREADS = '-Djdk.virtualThreadScheduler.parallelism=4'
for family, last in (([], ' ' + FLAG), (ANY, '')):
    added_env('R-46 an own value of the thread option follows the chart\'s%s' % (', ipFamily=any' if family else ''),
              f('one.yaml') + family + extra_env([{'name': JO, 'value': OWN_THREADS}]),
              [{'name': JO, 'value': '%s %s%s' % (THREADS, OWN_THREADS, last)}])

# ---------------------------------------------------------------- R-47
LIVENESS = 'apiServer.livenessFailureThreshold'
ONE_OWN = ['--set', 'dependencyTrack.instances[0].%s=40' % LIVENESS]
check('R-47 a threshold of the instance', 'default', f('one.yaml') + ONE_OWN, ['--liveness-threshold', '40'])
check('R-47 a threshold for every instance', 'default,second', f('two.yaml') + ['--set', 'dependencyTrack.%s=40' % LIVENESS],
      ['--liveness-threshold', '40'])
check('R-47 null reads as 21', 'default', f('one.yaml') + ['--set', 'dependencyTrack.%s=null' % LIVENESS], ['--liveness-threshold', '21'])
check('R-47 a threshold of the first instance only', 'default,second', f('two.yaml') + ONE_OWN, ['--liveness-threshold', '40,21'])

# ---------------------------------------------------------------- R-48
api_change_only('R-48 one.yaml: only the API Deployment changes, in env and liveness probe', f('one.yaml') + NO_SECRETS, ['default'])
api_change_only('R-48 two.yaml: the same for both instances', f('two.yaml') + NO_SECRETS, ['default', 'second'])
api_change_only('R-48 no instance: nothing changes', [])

# ---------------------------------------------------------------- R-49
def readme_part(start, end):
    text = readme_section()
    i = text.find(start)
    return text[i:text.find(end, i)] if i >= 0 else ''


for label, text, words in (
        ('README, "Long-running work"', readme_part('**Long-running work.**', '**Outbound traffic.**'),
         (THREADS, '`dependencyTrack.%s`' % LIVENESS, '`%s`' % JO, 'plain `value`', '`$(THAT_NAME)`', 'not in `JAVA_OPTIONS`',
          'rollout restart deploy/<r>-dtrack-<n>-api', 'a restart will not cure it', 'do not copy a password into the values')),
        ('README, "JVM options" points there', readme_part('- *JVM options.*', '\n'), ('with either `ipFamily`', '"Long-running work"'))):
    lacks = [w for w in words if w not in text]
    result('R-49 %s' % label, not lacks, 'missing: %s' % lacks if lacks else '')
result('R-49 README, "JVM options": the plain value does not depend on IPv4',
       'plain' not in (readme_part('- *JVM options.*', '\n') or 'plain'))
result('R-49 README names the Helm version an instance needs', 'An instance needs Helm 3.10 or later' in readme_section())
result('R-49 values.yaml: livenessFailureThreshold is 21',
       CHART_VALUES['dependencyTrack']['apiServer'].get('livenessFailureThreshold') == 21)

# ---------------------------------------------------------------- C1 to C25
p = subprocess.run([sys.executable, os.path.join(TESTS, 'check_keycloak_admin.py')] + (['--base', base_chart] if base_chart else []),
                   capture_output=True, text=True, cwd=CHART)
lines = [ln for ln in p.stdout.splitlines() if ln.startswith(('PASS ', 'FAIL ', 'SKIP '))]
print('\n'.join(lines))
failures += [ln[len('FAIL '):] for ln in lines if ln.startswith('FAIL ')]
result('C1 to C25 ran to the end', p.returncode == (1 if any(ln.startswith('FAIL ') for ln in lines) else 0) and len(lines) > 60,
       p.stderr.strip()[-300:])

# ---------------------------------------------------------------- R-8
changed = subprocess.run(['git', 'diff', '--name-only', args.base, '--', '.'], cwd=git_top, capture_output=True,
                         text=True).stdout.split()
untracked = subprocess.run(['git', 'ls-files', '--others', '--exclude-standard'], cwd=git_top, capture_output=True,
                           text=True).stdout.split()
non_ascii = []
for p in sorted(set(changed + untracked)):
    fp = os.path.join(git_top, p)
    if os.path.isfile(fp) and not p.endswith(('.tgz', '.png')) and any(b > 127 for b in open(fp, 'rb').read()):
        non_ascii.append(p)
result('R-8 plain ASCII in every new or changed file (%d files)' % len(set(changed + untracked)), not non_ascii,
       ', '.join(non_ascii))
if args.other:
    other = os.path.abspath(args.other)
    diff = [p for p in IDENTICAL + sorted('tests/dtrack/' + x for x in os.listdir(os.path.join(TESTS, 'dtrack')))
            if not os.path.exists(os.path.join(other, p)) or open(os.path.join(CHART, p), 'rb').read() != open(os.path.join(other, p), 'rb').read()]
    result('R-8 identical files in both charts', not diff, ', '.join(diff))

    def block(path):
        t = open(path).read()
        i = t.find('\n# Internal Dependency-Track (templates/dependency-track.yaml')
        return t[i:] if i >= 0 else None
    b1, b2 = block(os.path.join(CHART, 'values.yaml')), block(os.path.join(other, 'values.yaml'))
    result('R-8 identical dependencyTrack values block', b1 is not None and b1 == b2)

    def overlay(chart, name):
        top = subprocess.run(['git', 'rev-parse', '--show-toplevel'], cwd=chart, capture_output=True, text=True).stdout.strip()
        p = os.path.join(top, 'deploy', 'docker-compose', name)
        return open(p, 'rb').read() if os.path.exists(p) else None
    for name in ('docker-compose.dtrack.yml', os.path.join('tests', 'check_dtrack_overlay.py')):
        o1, o2 = overlay(CHART, name), overlay(other, name)
        result('R-8 identical %s' % name, o1 is not None and o1 == o2)

print('\n%s: %d failed%s' % ('FAILED' if failures else 'ALL PASSED', len(failures),
                            (': ' + ', '.join(failures)) if failures else ''))
sys.exit(1 if failures else 0)
