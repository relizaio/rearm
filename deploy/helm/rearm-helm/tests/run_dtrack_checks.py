#!/usr/bin/env python3
"""IDT-2: runs the render checks R-1 to R-33 of the internal Dependency-Track.

Usage (from the chart directory):
  python3 tests/run_dtrack_checks.py [--base REF] [--other OTHER_CHART_DIR]

--base   the git ref of the integration branch the chart is compared with
         for R-1, R-11, R-20 and R-21 (default: origin/2026-12-internal-dependency-track).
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
             'tests/run_dtrack_checks.py']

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
    return (out[i + len('\nNOTES:\n'):] if i >= 0 else ''), out, err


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


def refused(rid, extra, must=(), release='rel'):
    rc, out, err = template(extra, release=release)
    missing = [m for m in must if m not in err]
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


def same_as_base(rid, extra, with_notes=False):
    """Base and head renders, normalized, are byte-identical (NOTES.txt too, as rendered)."""
    if not base_chart:
        result(rid, False, 'no base chart')
        return
    rc1, before, e1 = template(extra, base_chart)
    rc2, after, e2 = template(extra)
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
        rc1, before, e1 = template(extra, base_chart)
        rc2, after, e2 = template(extra)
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
    # Control: two head renders without the normalizer differ only in the generated values.
    _, r1, _ = template([])
    _, r2, _ = template([])
    diff = [(a, b) for a, b in zip(r1.splitlines(), r2.splitlines()) if a != b]
    allowed = re.compile(r'^\s+(systemSecret|token|checksum/rebom-tea-caller):')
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


# With ipFamily any: the default adds the IPv4 settings (R-30). Manifests only: NOTES.txt name the setting.
same_as_base('R-20 (b) plaintext.yaml with ipFamily=any: base and head identical',
             f('plaintext.yaml') + ['--set', 'dependencyTrack.ipFamily=any'])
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
check('R-31 java-options.yaml: the flag is appended', 'default,second', f('java-options.yaml'), V4 + options)
check('R-31 java-options.yaml with ipFamily=any: as written', 'default,second', f('java-options.yaml') + ANY,
      ['--ip-family', 'any'] + options)
added_env('R-31 first instance: options kept, in their place', f('java-options.yaml'), [
    {'name': 'A', 'value': 'a'}, {'name': JO, 'value': '-Dlogback.configurationFile=logback-json.xml -Xss1m ' + FLAG},
    {'name': 'B', 'value': '$(A)'}])
added_env('R-31 second instance: its own list', f('java-options.yaml'), [{'name': JO, 'value': '-Dx=1 ' + FLAG}], 'second')
alone = {'name': JO, 'value': FLAG}
other_env = {'name': 'OTHER', 'valueFrom': FROM}
for label, entries, want in (
        ('an entry of another name: the flag first', [other_env], [alone, other_env]),
        ('an empty value', [{'name': JO, 'value': ''}], [alone]),
        ('a value of spaces', [{'name': JO, 'value': '  '}], [alone]),
        ('no value key', [{'name': JO}], [alone]),
        ('extraEnv null', None, [alone]),
        ('extraEnv an empty string', '', [alone]),
        ('a reference through another entry', [other_env, {'name': JO, 'value': '$(OTHER)'}],
         [other_env, {'name': JO, 'value': '$(OTHER) ' + FLAG}])):
    added_env('R-31 ' + label, f('one.yaml') + extra_env(entries), want)

# ---------------------------------------------------------------- R-32
AT = 'dependencyTrack.instances "default": apiServer.extraEnv'
refers = [{'name': 'A', 'value': 'a'}, {'name': JO, 'valueFrom': FROM}]
true_flag = [{'name': JO, 'value': FLAG}]
for label, entries, must in (
        ('EXTRA_JAVA_OPTIONS from a reference', refers, [AT + '[1]', 'valueFrom', 'ipFamily: any']),
        ('EXTRA_JAVA_OPTIONS as a number', [{'name': JO, 'value': 5}], [AT + '[0]', 'not a string', 'ipFamily: any']),
        ('a second EXTRA_JAVA_OPTIONS', [{'name': JO, 'value': '-Dx=1'}, {'name': JO, 'value': '-Dy=1'}],
         [AT + '[1]', 'second EXTRA_JAVA_OPTIONS']),
        ('the property set to false', [{'name': JO, 'value': '-Djava.net.preferIPv4Stack=false'}],
         [AT + '[0]', 'java.net.preferIPv4Stack', JO]),
        ('the property set to true', true_flag, [AT + '[0]', 'java.net.preferIPv4Stack', JO]),
        ('the property in _JAVA_OPTIONS', [{'name': '_JAVA_OPTIONS', 'value': '-Djava.net.preferIPv4Stack=false'}],
         [AT + '[0]', 'java.net.preferIPv4Stack', '_JAVA_OPTIONS']),
        ('extraEnv as a map', {JO: '-Dx=1'}, [AT, 'must be a list'])):
    refused('R-32 %s is refused' % label, f('one.yaml') + extra_env(entries), must)
rc, out, err = template(f('one.yaml') + extra_env([{'name': JO, 'value': '-Dsecret=hunter2 -Djava.net.preferIPv4Stack=true'}]))
result('R-32 a refusal quotes no env value', rc != 0 and 'hunter2' not in err)
for value, how in (('ipv4', '--set'), ('IPv6', '--set'), ('', '--set-string'), ('true', '--set')):
    refused('R-32 ipFamily %r is refused' % value, f('one.yaml') + [how, '%s=%s' % (FAMILY, value)],
            ['dependencyTrack.ipFamily "%s"' % value, 'IPv4', 'any'])
added_env('R-32 a reference with ipFamily=any renders as written', f('one.yaml') + ANY + extra_env(refers), refers)
added_env('R-32 the property with ipFamily=any renders as written', f('one.yaml') + ANY + extra_env(true_flag), true_flag)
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

    def overlay(chart):
        top = subprocess.run(['git', 'rev-parse', '--show-toplevel'], cwd=chart, capture_output=True, text=True).stdout.strip()
        p = os.path.join(top, 'deploy', 'docker-compose', 'docker-compose.dtrack.yml')
        return open(p, 'rb').read() if os.path.exists(p) else None
    o1, o2 = overlay(CHART), overlay(other)
    result('R-8 identical docker-compose.dtrack.yml', o1 is not None and o1 == o2)

print('\n%s: %d failed%s' % ('FAILED' if failures else 'ALL PASSED', len(failures),
                            (': ' + ', '.join(failures)) if failures else ''))
sys.exit(1 if failures else 0)
