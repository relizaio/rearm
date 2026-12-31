#!/usr/bin/env python3
"""Checks of docs/public/dtrack/dtrack_policies_to_rearm.py. It needs no network and no Dependency-Track: the
exports are built here, in the JSON shape of the Dependency-Track API, versions 4 and 5.

Rows      one export for each row of the table on the documentation page "Moving to the Internal
          Dependency-Track", through the script's command line: outcome, reason, list and report.
Samples   all rows in one export of two pages. Export, list and report are in samples/ and must be what this
          test makes of them; --write-samples writes them again.
Exports   files that are not a whole export: the script stops, or says what is missing.
Versions  the rows are run three times: with the fields of version 4, with those of version 5, and as an export
          that does not tell its version.
Policies  every policy of one to three conditions, operator ANY and ALL, over: LICENSE with one of three
          licenses, "unresolved" or a license that does not exist, LICENSE_GROUP with each subset of the three
          licenses or a group that does not exist, each with IS, IS_NOT and MATCHES; a condition on another
          subject; an EXPRESSION of the type LICENSE and one of the type SECURITY; a subject and an operator that
          no version has; each in nine scopes (none, projects, tags, projects or tags, every project without the
          tags, the same or projects, latest version only, the latest of the projects without the tags, a limit
          that no version has), the three violation states and the three kinds of export in turn. Two of the
          three licenses are GNU licenses, which version 5 does not read by their id alone. For each policy alone
          the verdict of Dependency-Track is computed by old_reports below, as the version of the export reads
          it, or as both do if the export does not tell, for these kinds of component: one per license, those with
          other ids of the GNU licenses, one with another recognized license, one with a license text that is not
          recognized, one without a license. The list is judged as version 5 does it.
            LOST AND SILENT  Dependency-Track reported a kind, or by an expression, the list does not, and the
                             report does not say so.
            OVER             the list reports a kind that Dependency-Track did not, in a project as ReARM
                             creates it, with no tag, not the latest version and not named by a policy, and the
                             report does not say so.
            INEXACT          a policy that the report calls TAKEN, and the list reports some kind less, or more
                             without saying so.
            TOO MUCH         the report calls a kind lost that the list reports, or lost for certain when it was
                             not, or says that the list reports more when it does not.
            NOT SAID         a value is missing in the export, or something is unknown, and the policy is called
                             TAKEN, or that is not named, or the report says that nothing was reported.
            WRONG LIMIT      the report says that such a project was not judged and it was, or the reverse.
          All six must be 0. For a policy with a condition whose result is not known here the verdict is taken
          with that condition not met under ANY and met under ALL.
Pairs     every pair of policies of one or two LICENSE_GROUP conditions, with the same six counts.
Random    one to three policies of one to four conditions over ten ids of GNU licenses, with the same six counts. The
          numbers are drawn from a fixed seed.
"""
import functools
import importlib.util
import itertools
import json
import os
import random
import re
import subprocess
import sys
import tempfile
import uuid

HERE = os.path.dirname(os.path.abspath(__file__))
SAMPLES = os.path.join(HERE, 'samples')
SCRIPT = os.path.join(HERE, '..', '..', 'docs', 'public', 'dtrack', 'dtrack_policies_to_rearm.py')

sys.dont_write_bytecode = True
spec = importlib.util.spec_from_file_location('conv', SCRIPT)
conv = importlib.util.module_from_spec(spec)
spec.loader.exec_module(conv)

fails = 0


def check(what, ok, output=''):
    global fails
    fails += not ok
    print('%-58s %s' % (what, 'ok' if ok else 'FAIL\n' + output))


# ---- exports

def uid(n):
    return str(uuid.uuid5(uuid.NAMESPACE_URL, 'https://example.com/' + n))


def lic(i, custom=False, name=None, lid=None):
    return {'uuid': uid('license/' + i), 'licenseId': lid if custom else i, 'name': name or 'License ' + i,
            'isOsiApproved': False, 'isFsfLibre': False, 'isCustomLicense': custom}


L = {i: lic(i) for i in ('MIT', 'Apache-2.0', 'GPL-3.0-only', 'AGPL-3.0-only', 'BSD-3-Clause', 'SSPL-1.0')}
L['custom'] = lic('custom', True, 'Example Internal License', 'LicenseRef-example')
L['badname'] = lic('badname', True, 'Bad\u0007Name')
LICENSES_OF_ROWS = list(L.values())


def group(name, ids):
    return {'uuid': uid('group/' + name), 'name': name, 'riskWeight': 0, 'licenses': [L[i] for i in ids]}


G = {'Copyleft': group('Copyleft', ['GPL-3.0-only', 'AGPL-3.0-only']),
     'Permissive': group('Permissive', ['MIT', 'Apache-2.0', 'BSD-3-Clause']),
     'Empty': group('Empty', []), 'Mixed': group('Mixed', ['MIT', 'GPL-3.0-only']), 'Bad': group('Bad', ['badname'])}


def cond(subject, op, value, kind=None):
    c = {'uuid': uid('condition/%s/%s/%s' % (subject, op, value)), 'subject': subject, 'operator': op, 'value': value}
    return dict(c, violationType=kind) if kind else c


def of_group(op, name):
    return cond('LICENSE_GROUP', op, G[name]['uuid'])


def of_license(op, name):
    return cond('LICENSE', op, L[name]['uuid'])


def pol(name, op, conds, state='FAIL', projects=(), tags=(), latest=False, **more):
    return {'uuid': uid('policy/' + name), 'name': name, 'operator': op, 'violationState': state,
            'policyConditions': list(conds), 'projects': list(projects), 'tags': list(tags), 'includeChildren': False,
            'onlyLatestProjectVersion': latest, **more}


TYPES = {'LICENSE': 'LICENSE', 'LICENSE_GROUP': 'LICENSE', 'SEVERITY': 'SECURITY'}


def exported_by(version, policy):
    """The policy with the fields that version 4 or 5 exports; without a version, with half of them."""
    conditions = policy['policyConditions']
    if version == 5:
        policy = dict({'invertTagMatch': False}, **policy)
        conditions = [dict({'violationType': TYPES[c['subject']]}, **c) if c['subject'] in TYPES else c for c in conditions]
    elif version is None:
        policy = dict({'invertTagMatch': False}, **policy)
    return dict(policy, policyConditions=conditions)


COPYLEFT = of_group('IS', 'Copyleft')
SEVERITY = cond('SEVERITY', 'IS', 'CRITICAL')
MATCHES = of_license('MATCHES', 'MIT')
UNRESOLVED = cond('LICENSE', 'IS', 'unresolved')
MISSING = cond('LICENSE_GROUP', 'IS', uid('group/nowhere'))
NOT_IN_MISSING = cond('LICENSE_GROUP', 'IS_NOT', uid('group/nowhere'))
IS_GPL = 'component.resolved_license.id == "GPL-3.0-only"'
EXPRESSION = cond('EXPRESSION', 'MATCHES', IS_GPL, 'LICENSE')
SECURITY = cond('EXPRESSION', 'MATCHES', 'vulns.exists(v, v.is_kev)', 'SECURITY')
NEW_SUBJECT = cond('NEW_SUBJECT', 'IS', 'x')
NEW_OPERATOR = cond('LICENSE', 'NEW_OPERATOR', L['MIT']['uuid'])
PROD = [{'name': 'prod'}]
REARM_PROJECT = {'uuid': uid('project'), 'name': 'rearm-synthetic-example', 'version': 'bucket-0'}

ALL_ON_LIST = 'Every license rule of the policies read is on the list.'
EXPR = 'what this expression matches: ' + IS_GPL
UNKNOWN = 'NOT DECIDED: this script does not know '
MOST = '; this is the most it can have reported, because a part of it is not decided.'
IF_EMPTY = 'Every license rule of the policies read is on the list, if the license groups named as empty really are empty.'
LOST = 'NOT ON THE LIST, reported by this policy before: '
NOTHING = 'By license it reported nothing.'
NOT_DECIDED = 'NOT DECIDED: a condition names a license or license group that is not in the export: %s.' % uid('group/nowhere')
BOTH = 'AGPL-3.0-only, GPL-3.0-only'

# policy, outcome, reason, denied, allowed, a text of the report or several. Every other line follows from these.
ROWS = [
    (pol('limited to a project', 'ANY', [COPYLEFT], projects=[REARM_PROJECT]), 'NOT_TAKEN', 'LIMITED_TO_PROJECTS', [], [],
     LOST + BOTH + '; only when the component is in one of its projects.'),
    (pol('limited to a tag', 'ANY', [COPYLEFT], tags=[{'name': 'prod'}]), 'NOT_TAKEN', 'LIMITED_TO_TAGS', [], [],
     LOST + BOTH + '; only when the project has one of its tags.'),
    (pol('latest only', 'ANY', [COPYLEFT], latest=True), 'NOT_TAKEN', 'ONLY_LATEST_VERSION', [], [],
     LOST + BOTH + '; only when the project version is the latest.'),
    (pol('limited to projects or a tag', 'ANY', [COPYLEFT], projects=[REARM_PROJECT], tags=PROD, includeChildren=True),
     'NOT_TAKEN', 'LIMITED_TO_PROJECTS (1 projects and those below them; a ReARM project among them: yes); ', [], [],
     LOST + BOTH + '; only when either the component is in one of its projects or below them or the project has one of its tags.'),
    (pol('all but a tag', 'ANY', [of_license('IS', 'SSPL-1.0')], tags=PROD, invertTagMatch=True), 'TAKEN', 'EXCEPT_TAGS',
     ['SSPL-1.0'], [], 'ReARM creates its projects without tags, so it judged them'),
    (pol('all but a tag, and a project', 'ANY', [of_license('IS', 'SSPL-1.0')], projects=[REARM_PROJECT], tags=PROD,
         invertTagMatch=True), 'TAKEN', 'EXCEPT_TAGS', ['SSPL-1.0'], [], ALL_ON_LIST),
    (pol('all but a tag, latest only', 'ANY', [COPYLEFT], tags=PROD, invertTagMatch=True, latest=True), 'NOT_TAKEN',
     'ONLY_LATEST_VERSION; EXCEPT_TAGS', [], [], LOST + BOTH + '; only when the project version is the latest.'),
    (pol('no tag left out', 'ANY', [of_license('IS', 'SSPL-1.0')], invertTagMatch=True), 'TAKEN', None, ['SSPL-1.0'], [], None),
    (pol('new limit', 'ANY', [COPYLEFT], onlySomeProjects=True), 'NOT_DECIDED', 'NOT_UNDERSTOOD', [], [],
     (LOST + BOTH + '.', UNKNOWN + 'the field onlySomeProjects.')),
    (pol('new subject', 'ANY', [NEW_SUBJECT]), 'NOT_DECIDED', 'NOT_UNDERSTOOD', [], [], UNKNOWN + 'the subject NEW_SUBJECT.'),
    (pol('sspl or new subject', 'ANY', [of_license('IS', 'SSPL-1.0'), NEW_SUBJECT]), 'PARTLY_TAKEN', 'NOT_UNDERSTOOD',
     ['SSPL-1.0'], [], UNKNOWN + 'the subject NEW_SUBJECT.'),
    (pol('new operator', 'ANY', [NEW_OPERATOR]), 'NOT_DECIDED', 'NOT_UNDERSTOOD', [], [],
     (UNKNOWN + 'the operator NEW_OPERATOR of a LICENSE condition.', LOST + 'every recognized license, and components without a '
      'recognized license' + MOST)),
    (pol('expression', 'ANY', [EXPRESSION]), 'NOT_TAKEN', 'LICENSE_EXPRESSION', [], [], LOST + EXPR + '.'),
    (pol('sspl or expression', 'ANY', [of_license('IS', 'SSPL-1.0'), EXPRESSION]), 'PARTLY_TAKEN', 'LICENSE_EXPRESSION',
     ['SSPL-1.0'], [], LOST + EXPR + '.'),
    (pol('copyleft and expression', 'ALL', [COPYLEFT, EXPRESSION]), 'NOT_TAKEN', 'LICENSE_EXPRESSION', [], [],
     LOST + BOTH + '; only when this expression is true too: ' + IS_GPL + '.'),
    (pol('expression and critical', 'ALL', [EXPRESSION, SEVERITY]), 'NOT_TAKEN', 'OTHER_SUBJECT (SEVERITY); LICENSE_EXPRESSION',
     [], [], LOST + EXPR + '; only when its other conditions (SEVERITY) are met too.'),
    (pol('expression and matches', 'ALL', [EXPRESSION, MATCHES]), 'NOT_TAKEN', 'OPERATOR_WITHOUT_EFFECT', [], [], NOTHING),
    (pol('security expression', 'ANY', [SECURITY]), 'NOT_TAKEN', 'OTHER_SUBJECT (EXPRESSION of the type SECURITY)', [], [], NOTHING),
    (pol('expression without a type', 'ANY', [cond('EXPRESSION', 'MATCHES', IS_GPL)]), 'NOT_DECIDED', 'NOT_UNDERSTOOD', [], [],
     UNKNOWN + 'the violation type None of an expression.'),
    (pol('no condition', 'ANY', []), 'NOT_TAKEN', 'NO_CONDITION', [], [], NOTHING),
    (pol('copyleft or critical', 'ANY', [SEVERITY, COPYLEFT]), 'PARTLY_TAKEN', 'OTHER_SUBJECT (SEVERITY)',
     ['GPL-3.0-only', 'AGPL-3.0-only'], [], 'what they reported is no longer reported'),
    (pol('copyleft and critical', 'ALL', [SEVERITY, COPYLEFT]), 'NOT_TAKEN', 'OTHER_SUBJECT (SEVERITY)', [], [],
     LOST + BOTH + '; only when its other conditions (SEVERITY) are met too.'),
    (pol('critical only', 'ANY', [SEVERITY]), 'NOT_TAKEN', 'OTHER_SUBJECT (SEVERITY)', [], [], NOTHING),
    (pol('matches', 'ANY', [MATCHES]), 'NOT_TAKEN', 'OPERATOR_WITHOUT_EFFECT', [], [], NOTHING),
    (pol('agpl or matches', 'ANY', [of_license('IS', 'AGPL-3.0-only'), MATCHES]), 'TAKEN', 'OPERATOR_WITHOUT_EFFECT',
     ['AGPL-3.0-only'], [], 'that condition was never met'),
    (pol('agpl and matches', 'ALL', [of_license('IS', 'AGPL-3.0-only'), MATCHES]), 'NOT_TAKEN', 'OPERATOR_WITHOUT_EFFECT',
     [], [], NOTHING),
    (pol('unresolved', 'ANY', [UNRESOLVED]), 'NOT_TAKEN', 'UNRESOLVED_LICENSE_RULE', [], [],
     LOST + 'components without a recognized license.'),
    (pol('unknown or copyleft', 'ANY', [UNRESOLVED, COPYLEFT]), 'PARTLY_TAKEN', 'UNRESOLVED_LICENSE_RULE',
     ['GPL-3.0-only', 'AGPL-3.0-only'], [], LOST + 'components without a recognized license.'),
    (pol('any recognized license', 'ANY', [cond('LICENSE', 'IS_NOT', 'unresolved')]), 'NOT_TAKEN', 'UNRESOLVED_LICENSE_RULE',
     [], [], LOST + 'every recognized license, but not components without a recognized license.'),
    (pol('missing group', 'ANY', [MISSING]), 'NOT_DECIDED', 'VALUE_NOT_FOUND', [], [], NOT_DECIDED),
    (pol('sspl or missing group', 'ANY', [of_license('IS', 'SSPL-1.0'), MISSING]), 'PARTLY_TAKEN', 'VALUE_NOT_FOUND',
     ['SSPL-1.0'], [], NOT_DECIDED),
    (pol('sspl and missing group', 'ALL', [of_license('IS', 'SSPL-1.0'), MISSING]), 'NOT_DECIDED', 'VALUE_NOT_FOUND',
     [], [], NOT_DECIDED),
    (pol('not in missing group', 'ANY', [NOT_IN_MISSING]), 'NOT_DECIDED', 'VALUE_NOT_FOUND', [], [],
     (NOT_DECIDED, LOST + 'every recognized license, and components without a recognized license' + MOST)),
    (pol('copyleft and not in missing group', 'ALL', [COPYLEFT, NOT_IN_MISSING]), 'NOT_DECIDED', 'VALUE_NOT_FOUND', [], [],
     (NOT_DECIDED, LOST + BOTH + MOST)),
    (pol('deny copyleft or custom', 'ANY', [COPYLEFT, of_license('IS', 'custom')]), 'TAKEN', None,
     ['GPL-3.0-only', 'AGPL-3.0-only', 'custom'], [], 'id "LicenseRef-example" instead are not matched: add the id by hand as a '
     'name entry too, with the disposition Denied.'),
    (pol('deny in both', 'ALL', [COPYLEFT, of_group('IS', 'Mixed')]), 'TAKEN', None, ['GPL-3.0-only'], [], None),
    (pol('allow in both', 'ANY', [of_group('IS_NOT', 'Permissive'), of_group('IS_NOT', 'Mixed')]), 'TAKEN', None,
     [], ['MIT'], None),
    (pol('allow in either', 'ALL', [of_group('IS_NOT', 'Permissive'), of_group('IS_NOT', 'Mixed')]), 'TAKEN', None,
     [], ['MIT', 'Apache-2.0', 'BSD-3-Clause', 'GPL-3.0-only'], None),
    (pol('deny and allow', 'ANY', [of_license('IS', 'MIT'), of_group('IS_NOT', 'Permissive')]), 'TAKEN', None,
     ['MIT'], ['Apache-2.0', 'BSD-3-Clause'], None),
    (pol('deny less allow', 'ALL', [of_group('IS', 'Mixed'), of_group('IS_NOT', 'Permissive')]), 'TAKEN', None,
     ['GPL-3.0-only'], [], None),
    (pol('empty group denied', 'ANY', [of_group('IS', 'Empty')]), 'NOT_TAKEN', 'NEVER_REPORTS', [], [], IF_EMPTY),
    (pol('empty group allowed', 'ANY', [of_group('IS_NOT', 'Empty')]), 'NOT_TAKEN', 'WOULD_REPORT_EVERY_COMPONENT', [], [],
     LOST + 'every recognized license, and components without a recognized license.'),
    (pol('warn only', 'ANY', [of_license('IS', 'AGPL-3.0-only')], state='WARN'), 'TAKEN', None, ['AGPL-3.0-only'], [], None),
    (pol('bad name', 'ANY', [of_group('IS', 'Bad')]), 'NOT_TAKEN', 'LICENSE_NOT_EXPRESSIBLE', [], [], LOST + 'Bad?Name.'),
]


class Export:
    """The files of one export in a directory of their own, and the script over them."""

    def __init__(self, directory):
        self.directory = directory
        self.write('licenseGroups.json', list(G.values()))
        self.write('licenses.json', LICENSES_OF_ROWS)

    def path(self, name):
        return os.path.join(self.directory, name)

    def write(self, name, data):
        with open(self.path(name), 'w', encoding='utf-8') as f:
            json.dump(data, f, indent=1)
            f.write('\n')

    def convert(self, *pages, more=(), out='list.json', groups=('licenseGroups.json',), licenses='licenses.json'):
        if os.path.exists(self.path(out)):
            os.remove(self.path(out))
        done = subprocess.run([sys.executable, '-B', os.path.abspath(SCRIPT), '--policies', *pages, '--license-groups', *groups,
                               '--licenses', licenses, '-o', out, *more], cwd=self.directory, stdout=subprocess.PIPE,
                              stderr=subprocess.PIPE, universal_newlines=True, encoding='utf-8')
        return done.returncode, done.stdout + done.stderr

    def list(self, name='list.json'):
        with open(self.path(name), encoding='utf-8') as f:
            return json.load(f)

    def policies(self, *policies, **how):
        self.write('policies.json', list(policies))
        return self.convert('policies.json', **how)


def side(lst, disposition):
    return sorted((e['kind'], e['value']) for e in lst['entries'] if e['disposition'] == disposition)


def expected(ids):
    return sorted(('NAME', L[i]['name']) if i == 'custom' else ('SPDX', i) for i in ids)


def check_rows(export):
    for (p, outcome, reason, denied, allowed, text), version in itertools.product(ROWS, (4, 5, None)):
        if version == 4 and (p.get('invertTagMatch') or any(c['subject'] == 'EXPRESSION' for c in p['policyConditions'])):
            continue                            # version 4 has neither
        code, said = export.policies(exported_by(version, p))
        lst = export.list()
        texts = (text or ALL_ON_LIST,) if not isinstance(text, tuple) else text
        lost, undecided = (any(t.startswith(w) for t in texts) for w in (LOST, 'NOT DECIDED'))
        check('row "%s", version %s: %s' % (p['name'], version, outcome), code == 0 and '] %s: ' % outcome in said and (reason or '') in said
              and side(lst, 'DENIED') == expected(denied) and side(lst, 'ALLOWED') == expected(allowed)
              and lst['unlistedLicenses'] == ('FLAG' if allowed else 'IGNORE') and all(t in said for t in texts)
              and ('NOT ON THE LIST' in said) == lost and ('NOT DECIDED: ' in said) == undecided
              and ('Every license rule of the policies read is on the list' in said) == (not lost and not undecided)
              and (IF_EMPTY in said) == (p['name'] == 'empty group denied')
              and not (NOTHING in said and (lost or undecided)), said)


def check_samples(export):
    half = len(ROWS) // 2
    files = ['policies-1.json', 'policies-2.json', 'licenseGroups.json', 'licenses.json', 'rearm-license-list.json', 'report.txt']
    export.write(files[0], [exported_by(5, r[0]) for r in ROWS[:half]])
    export.write(files[1], [exported_by(5, r[0]) for r in ROWS[half:]])
    code, said = export.convert(files[0], files[1], out=files[4])
    with open(export.path(files[5]), 'w', encoding='utf-8') as f:
        f.write(said)
    check('all rows in an export of two pages', code == 0 and said.startswith('Policies read: %d. ' % len(ROWS))
          and 'ALLOW_LISTS_LEAVE_NOTHING' in said, said)
    for name in files:
        with open(export.path(name), encoding='utf-8') as f:
            now = f.read()
        kept = os.path.join(SAMPLES, name)
        if '--write-samples' in sys.argv:
            with open(kept, 'w', encoding='utf-8') as f:
                f.write(now)
        with open(kept, encoding='utf-8') as f:
            check('samples/' + name, f.read() == now)


def check_exports(export):
    agpl = pol('warn only', 'ANY', [of_license('IS', 'AGPL-3.0-only')], state='WARN')
    code, said = export.policies(agpl, more=('--skip-state', 'WARN'))
    check('--skip-state', 'STATE_SKIPPED' in said and LOST + 'AGPL-3.0-only.' in said and not export.list()['entries'], said)

    deny_and_allow = next(r[0] for r in ROWS if r[0]['name'] == 'deny and allow')
    code, said = export.policies(deny_and_allow, more=('--would-report', 'mit', 'Apache-2.0', 'GPL-3.0-only', 'MIT AND GPL-3.0-only'))
    check('--would-report', all(x in said for x in (
        '"mit": reported: it is denied', '"Apache-2.0": not reported: it is allowed',
        '"GPL-3.0-only": reported: it is not on the allowed side', '"MIT AND GPL-3.0-only": cannot be judged here')), said)

    def asked(*conds, licenses):
        code, said = export.policies(pol('gnu', 'ANY', conds), more=('--would-report', *licenses))
        check('the ids of the GNU licenses are said', 'The list has licenses of the GNU family.' in said, said)
        return [line.split(': ')[1].split(',')[0] for line in said.splitlines()[-len(licenses):]]
    yes, no = 'reported', 'not reported'
    check('--would-report: old ids and "or later", denied', asked(COPYLEFT, licenses=(
        'GPL-3.0', 'gpl-3.0-or-later', 'GPL-2.0-or-later', 'GPL-2.0', 'LGPL-3.0', 'AGPL-3.0')) == [yes, yes, no, no, no, yes])
    check('--would-report: old ids and "or later", allowed', asked(of_license('IS_NOT', 'GPL-3.0-only'), licenses=(
        'GPL-3.0', 'GPL-3.0-or-later', 'GPL-2.0-or-later', 'GPL-2.0', 'LGPL-3.0')) == [no, no, no, yes, yes])
    check('--would-report: ids with a plus', asked(COPYLEFT, licenses=('GPL-3.0+', 'GPL-2.0+', 'AGPL-3.0', 'Apache-2.0+')) == [
        yes, no, yes, 'cannot be judged here'])
    check('and denied themselves', [conv.verdict({'entries': [{'kind': 'SPDX', 'value': 'GPL-3.0+', 'disposition': d}],
                                                  'unlistedLicenses': u}, 'GPL-3.0-only').split(',')[0].split(':')[0]
                                    for d, u in (('DENIED', 'IGNORE'), ('ALLOWED', 'FLAG'))] == [yes, no])

    hostile = pol('x', 'AN\u001bY\n', [COPYLEFT], state='FA\u001bIL\n')
    code, said = export.policies(hostile)
    check('operator and state are printed clean', '\u001b' not in said and '[AN?Y?, FA?IL?] NOT_DECIDED' in said
          and 'the operator AN?Y?, the violation state FA?IL?' in said, said)

    allow = pol('allow permissive', 'ANY', [of_group('IS_NOT', 'Permissive')])
    for name, other in (('no recognized license', pol('unresolved', 'ANY', [UNRESOLVED])),
                        ('one project', pol('one project', 'ANY', [COPYLEFT], projects=[REARM_PROJECT]))):
        code, said = export.policies(allow, other)
        check('the allowed side of another policy reports it: ' + name, 'NOT ON THE LIST' not in said and ALL_ON_LIST in said
              and 'The finished list reports the same components' in said, said)
    code, said = export.policies(pol('unknown or MIT in one project', 'ANY', [UNRESOLVED, of_license('IS', 'MIT')],
                                     projects=[REARM_PROJECT]), allow)
    check('and what it does not report is still named', LOST + 'MIT; only when the component is in one of its projects.' in said
          and 'in 1 policies' in said, said)
    deny = pol('deny copyleft', 'ANY', [COPYLEFT])
    code, said = export.policies(pol('allow MIT in one project', 'ANY', [of_license('IS_NOT', 'MIT')], projects=[REARM_PROJECT]), deny)
    check('a denied license does not read as allowed', LOST + 'every license except MIT, and components without a recognized license; '
          'only when the component is in one of its projects. Of these the list already reports ' + BOTH + '.' in said, said)
    custom = pol('allow custom', 'ANY', [of_license('IS_NOT', 'custom')])
    code, said = export.policies(custom)
    check('an allowed custom license is added as allowed', 'with the disposition Allowed.' in said, said)

    code, said = export.policies()
    check('no policy', code == 0 and 'No policy was read.' in said and 'Every license rule' not in said, said)
    code, said = export.policies(allow)
    check('an empty group is named', 'The license group "Empty" has no license in the export.' in said and ALL_ON_LIST in said, said)

    def stops(what, words, *pages, **how):
        code, said = export.convert(*pages, **how)
        check('stops: ' + what, code != 0 and words in said and 'Traceback' not in said
              and not os.path.exists(export.path('list.json')), said)
    stops('a page of policies twice', 'is in the files twice', 'policies.json', 'policies.json')
    stops('a page of license groups twice', 'is in the files twice', 'policies.json', groups=('licenseGroups.json',) * 2)
    stops('groups given as policies', 'in another order', 'licenseGroups.json')
    stops('licenses given as policies', 'in another order', 'licenses.json')
    stops('policies given as groups', 'in another order', 'policies.json', groups=('policies.json',))
    stops('licenses given as groups', 'in another order', 'policies.json', groups=('licenses.json',))
    stops('groups given as licenses', 'in another order', 'policies.json', licenses='licenseGroups.json')
    export.write('error.json', {'status': 403})
    stops('an error answer', 'expected a JSON list', 'error.json')
    with open(export.path('cut.json'), 'w', encoding='utf-8') as f:
        f.write('[{"uuid": ')
    stops('a file that was cut off', 'this is not JSON', 'cut.json')
    broken = dict(G['Copyleft'], licenses=[dict(L['MIT'], uuid=None)])
    export.write('broken.json', [broken])
    stops('a license without a uuid', 'has a license without a uuid', 'policies.json', groups=('broken.json',))


def check_gnu(directory):
    """Policies in which the ids of one GNU license are named in different ways."""
    ids = [f + e for f in ('GPL-2.0', 'GPL-3.0', 'LGPL-2.0', 'LGPL-2.1') for e in ('', '-only', '-or-later', '+')]
    ids += ['LGPL-3.0-only', 'MPL-2.0', 'MIT']
    L.update((i, lic(i)) for i in ids)

    def of(op, *names):
        g = group('ids ' + ' '.join(names), names)
        groups[g['uuid']] = g
        return cond('LICENSE_GROUP', op, g['uuid'])
    groups, export = {}, Export(directory)
    export.write('licenses.json', [L[i] for i in ids])
    weak = [i for i in ids if i.startswith('LGPL')] + ['MPL-2.0']
    unless = pol('weak copyleft unless approved', 'ALL', [of('IS', *weak), of('IS_NOT', 'LGPL-2.1-or-later', 'MPL-2.0')])
    both = pol('in both groups', 'ALL', [of('IS', 'GPL-3.0-only'), of('IS', 'GPL-3.0')])
    approved = pol('only one', 'ANY', [of('IS_NOT', 'MIT', 'GPL-3.0-only')])
    deny = pol('deny one', 'ANY', [of('IS', 'GPL-3.0-only')])
    other_id = pol('only one, by its other id', 'ANY', [of('IS_NOT', 'GPL-3.0')])
    export.write('licenseGroups.json', list(groups.values()))
    twice = 'ALLOW_LISTS_LEAVE_NOTHING'
    not_told = 'because version 4 and version 5 read it in different ways and the export does not tell its version'
    lost_3 = 'GPL-3.0, GPL-3.0+, GPL-3.0-only, GPL-3.0-or-later'
    names_3 = '%s, which no policy reported for every project%s: read by the internal Dependency-Track as GPL-3.0-only.'
    # policy, version, denied, allowed, texts of the report, texts that it must not have
    for p, version, denied, allowed, texts, not_texts in (
            (unless, 5, ['LGPL-2.0', 'LGPL-2.0-only'], [], ['TAKEN: denied 2; GNU_LICENSE_IDS', 'The list also reports LGPL-2.0+, '
             'LGPL-2.0-or-later, which no policy reported for every project: read by the internal Dependency-Track as LGPL-2.0, '
             'LGPL-2.0-only.', ALL_ON_LIST, 'The export is from Dependency-Track 5.'], [LOST, 'LGPL-2.1']),
            (unless, 4, [i for i in weak if i not in ('LGPL-2.1-or-later', 'MPL-2.0')], [], ['The list also reports LGPL-2.1-or-later, '
             'which no policy reported for every project: read by the internal Dependency-Track as LGPL-2.1, LGPL-2.1+, LGPL-2.1-only.',
             'The export is from Dependency-Track 4.'], [LOST]),
            (unless, None, ['LGPL-2.0', 'LGPL-2.0-only'], [], ['PARTLY_TAKEN', LOST + 'LGPL-2.1, LGPL-2.1+, LGPL-2.1-only, LGPL-3.0-only; '
             'this is the most it can have reported, ' + not_told, 'The export does not tell'], ['Every license rule']),
            (both, 5, ['GPL-3.0', 'GPL-3.0-only'], [], ['TAKEN: denied 2', ALL_ON_LIST], [LOST, NOTHING, 'also reports']),
            (both, 4, [], [], ['NEVER_REPORTS', NOTHING, ALL_ON_LIST], [LOST]),
            (both, None, [], [], [LOST + lost_3 + '; this is the most', 'GNU_LICENSE_IDS'], ['Every license rule', NOTHING]),
            (approved, 5, [], ['GPL-3.0-only', 'MIT'], ['TAKEN: denied 0, allowed 2', ALL_ON_LIST], [LOST, 'also reports']),
            (approved, 4, [], ['GPL-3.0-only', 'MIT'], ['PARTLY_TAKEN', LOST + 'GPL-2.0+, GPL-2.0-or-later, GPL-3.0, GPL-3.0+, '
             'GPL-3.0-or-later. The list cannot report GPL-2.0+, GPL-2.0-or-later, GPL-3.0, GPL-3.0+, GPL-3.0-or-later, read as '
             'GPL-3.0-only, which it allows.'], ['Every license rule', 'the most']),
            ((approved, other_id), 5, [], ['GPL-3.0', 'GPL-3.0-only'], [ALL_ON_LIST], [LOST, 'also reports', twice]),
            ((approved, other_id), 4, [], [], [twice], ['Every license rule']),
            (deny, 5, ['GPL-3.0-only'], [], [ALL_ON_LIST], ['also reports', 'GNU_LICENSE_IDS']),
            (deny, 4, ['GPL-3.0-only'], [], [names_3 % ('GPL-3.0, GPL-3.0+, GPL-3.0-or-later', ''), 'GNU_LICENSE_IDS'], [LOST]),
            (deny, None, ['GPL-3.0-only'], [], [names_3 % ('GPL-3.0, GPL-3.0+, GPL-3.0-or-later', ' if the export is from version 4')],
             ['if the export is from version 5'])):
        both_or_one = p if isinstance(p, tuple) else (p,)
        code, said = export.policies(*[exported_by(version, x) for x in both_or_one])
        lst = export.list()
        check('GNU ids, "%s", version %s' % ('" and "'.join(x['name'] for x in both_or_one), version), code == 0 and side(lst, 'DENIED') == expected(denied)
              and side(lst, 'ALLOWED') == expected(allowed) and all(t in said for t in texts)
              and not any(t in said for t in not_texts), said + json.dumps(lst))


# ---- the verdict of Dependency-Track, and the list's

NAMES = ('MIT', 'GPL-3.0-only', 'GPL-2.0-or-later')
GNU = ('GPL-2.0-only', 'GPL-3.0', 'GPL-3.0-or-later', 'LGPL-3.0-only')      # that only version 5 reads as one of these
GNU_10 = tuple(f + e for f in ('GPL-2.0', 'GPL-3.0') for e in ('', '-only', '-or-later', '+')) + ('LGPL-2.1-only', 'LGPL-2.1+')
L.update((i, lic(i)) for i in NAMES + GNU + GNU_10 + ('GPL-1.0-or-later',))
TEXT = 'a license text that is not recognized'
KINDS = NAMES + GNU + ('BSD-3-Clause', TEXT, None)      # the last: one that no condition names, a text, no license
SUBSETS = [frozenset(c) for n in range(0, 4) for c in itertools.combinations(NAMES, n)]
GROUP_OF = {s: group('g' + '-'.join(sorted(s)), sorted(s)) for s in SUBSETS}
GROUPS, LICENSES = list(GROUP_OF.values()), [L[u] for u in KINDS if u in L]
OF_PROJECTS = {'projects': [{'uuid': uid('p'), 'name': 'some-project', 'version': '1'}]}
OF_TAGS = {'tags': PROD}
# Each scope, and whether it holds a project as ReARM creates it: not named, no tag, not the latest version.
SCOPES = [({}, True), (OF_PROJECTS, False), (OF_TAGS, False), (dict(OF_PROJECTS, **OF_TAGS), False),
          (dict(OF_TAGS, invertTagMatch=True), True), (dict(OF_PROJECTS, tags=PROD, invertTagMatch=True), True),
          ({'latest': True}, False), (dict(OF_TAGS, invertTagMatch=True, latest=True), False), ({'newLimit': 'x'}, None)]
CANNOT_TELL = {'OTHER': SEVERITY, 'EXPRESSION': EXPRESSION, 'SECURITY': SECURITY, 'NEW': NEW_SUBJECT, 'NEW_OPERATOR': NEW_OPERATOR}


def spdx_parts(name):
    m = re.match('(AGPL|LGPL|GPL)-([0-9.]+)(-only|-or-later|[+])?$', name or '')
    return m and (m.group(1), float(m.group(2)), m.group(3) in ('-or-later', '+'))


@functools.lru_cache(None)
def version_5_reads(kind, name, allowed):
    """Whether version 5 takes the license of a component for one of a condition, with IS_NOT (allowed) or with IS."""
    k, n = spdx_parts(kind), spdx_parts(name)
    if kind == name or not k or not n:
        return kind == name
    if k[0] != n[0] or not allowed:
        return k[:2] == n[:2]
    highest = 99                                # "or later" is a range; the ranges must have a version in common
    return max(k[1], n[1]) <= min(highest if k[2] else k[1], highest if n[2] else n[1])


def old_met(c, kind, other_met, version):
    subject, op, value = c
    if subject in CANNOT_TELL:
        return other_met
    if op not in ('IS', 'IS_NOT'):
        return False
    if subject == 'LICENSE' and value == 'unresolved':
        return (kind is None or (kind == TEXT and version == 4)) == (op == 'IS')
    if value is None and subject == 'LICENSE_GROUP':        # version 5 reads a group that is gone as an empty one
        return version == 5 and op == 'IS_NOT'
    if value is None:                       # version 4 fails for a recognized license, version 5 skips the condition
        return version == 4 and op == 'IS_NOT' and kind in (TEXT, None)
    members = {value} if subject == 'LICENSE' else value
    if version == 5:
        return any(version_5_reads(kind, m, op == 'IS_NOT') for m in members) == (op == 'IS')
    return kind in members if op == 'IS' else kind not in members


def old_reports(op, conds, kind, version):
    if all(c[0] in CANNOT_TELL for c in conds):
        return False                        # nothing by a license condition; expressions are looked at apart
    return (any if op == 'ANY' else all)(old_met(c, kind, op == 'ALL', version) for c in conds)


def new_reports(lst, kind):
    denied, allowed = ([e['value'] for e in lst['entries'] if e['disposition'] == d] for d in ('DENIED', 'ALLOWED'))
    return (any(version_5_reads(kind, d, False) for d in denied)
            or lst['unlistedLicenses'] == 'FLAG' and not any(version_5_reads(kind, a, True) for a in allowed))


def is_named(reading, kind, version):
    if kind == TEXT and version == 5 and reading.lost.every_but and 'UNRESOLVED_LICENSE_RULE' in reading.reasons:
        return True                         # that reason says how version 5 reads such a text
    if kind in (None, TEXT):
        return reading.lost.unrecognized
    return (L[kind]['uuid'] in reading.lost.ids) != reading.lost.every_but


def group_of(names):
    if names not in GROUP_OF:
        GROUP_OF[names] = group('g' + '-'.join(sorted(names)), sorted(names))
    return GROUP_OF[names]


def api_condition(c):
    subject, op, value = c
    if subject in CANNOT_TELL:
        return CANNOT_TELL[subject]
    if subject == 'LICENSE':
        return cond('LICENSE', op, uid('license/nowhere') if value is None else value if value == 'unresolved' else L[value]['uuid'])
    return cond('LICENSE_GROUP', op, uid('group/nowhere') if value is None else group_of(value)['uuid'])


def is_expression_named(op, conds, reading, versions):
    """Whether the report has what an expression of the type LICENSE reported."""
    if not any(c[0] == 'EXPRESSION' for c in conds):
        return not reading.expressions
    if op == 'ANY' or all(c[0] in CANNOT_TELL and c[0] != 'NEW_OPERATOR' for c in conds):
        return reading.is_lost() and IS_GPL in reading.expressions[0]
    met = any(old_reports(op, conds, k, version) for k in KINDS for version in versions)
    return not met or reading.lost.nothing() or any(IS_GPL in w for w in reading.only_when)


def is_undecided_said(op, conds, scope, r):
    missing = any(value is None and o != 'MATCHES' for s, o, value in conds if s not in CANNOT_TELL)
    unknown = any(s in ('NEW', 'NEW_OPERATOR') for s, _, _ in conds) or 'newLimit' in scope
    said = conv.report_of([r], [], [], str)
    return (missing == bool(r.missing) and unknown == bool(r.unknown)
            and not ((missing or unknown) and (r.outcome() == 'TAKEN' or any(NOTHING in x or 'Every license rule' in x for x in said)
                                               or not any('    NOT DECIDED: ' in x for x in said))))


def is_limit_right(r, holds_rearm):
    limited = any(x in ('LIMITED_TO_PROJECTS', 'LIMITED_TO_TAGS', 'ONLY_LATEST_VERSION') for x in r.reasons)
    return holds_rearm is None or limited != holds_rearm


def faults(policies, export_of, kinds=KINDS, licenses=LICENSES):
    """The six counts, each 0 or 1, for policies that are converted together. export_of: the version, or None."""
    api = [exported_by(export_of, pol('p%d' % i, op, [api_condition(c) for c in conds], **how))
           for i, (op, conds, how, _) in enumerate(policies)]
    values = {c['value'] for p in api for c in p['policyConditions']}
    lst, readings, _, also = conv.convert(api, [g for g in GROUP_OF.values() if g['uuid'] in values], licenses)
    # The script takes for one version what the fields say; here it must come to the same.
    versions = {v for r in readings for v in r.by_version} or {4, 5}
    new = {kind: new_reports(lst, kind) for kind in kinds}
    more = {u: vs or tuple(versions) for u, vs, _ in also}
    is_all_taken = all(r.outcome() == 'TAKEN' for r in readings)
    lost = over = inexact = False
    olds, reported = [], {}
    for version in versions if export_of is None else (export_of,):
        old = [{kind: old_reports(op, conds, kind, version) for kind in kinds} for op, conds, _, _ in policies]
        olds.append(old)
        in_rearm = {k: any(o[k] for o, p in zip(old, policies) if p[3]) for k in kinds}
        reported[version] = in_rearm
        lost |= any(o[k] and not new[k] and not is_named(r, k, version) for k in kinds for o, r in zip(old, readings))
        said = {k for k in kinds if k in L and version in more.get(L[k]['uuid'], ())}
        over |= any(new[k] and not in_rearm[k] and k not in said for k in kinds)
        inexact |= is_all_taken and any(new[k] != in_rearm[k] and k not in said for k in kinds)
    decided = [i for i, r in enumerate(readings) if not r.is_undecided() and not any(c[0] in CANNOT_TELL for c in policies[i][1])]
    not_certain = any(is_named(readings[i], k, 4) and not readings[i].at_most and not all(old[i][k] for old in olds)
                      for i in decided for k in kinds if k != TEXT)
    not_more = len(decided) == len(readings) and any(
        L[k]['uuid'] in more and (not new[k] or any(reported[v][k] for v in more[L[k]['uuid']] if v in reported)) for k in kinds if k in L)
    return (lost or any(not is_expression_named(p[0], p[1], r, versions) for p, r in zip(policies, readings)), over, inexact,
            any(new[k] and is_named(r, k, 4) for k in kinds for r in readings) or not_certain or not_more,
            any(not is_undecided_said(p[0], p[1], p[2], r) for p, r in zip(policies, readings)),
            any(not is_limit_right(r, p[3]) for p, r in zip(policies, readings)))


def check_all(what, cases):
    n, totals, first = 0, [0] * 6, None
    for case in cases:
        n += 1
        found = faults(*case)
        totals = [t + f for t, f in zip(totals, found)]
        first = first or (case if any(found) else None)
    counts = ', '.join('%s %d' % c for c in zip(('LOST AND SILENT', 'OVER', 'INEXACT', 'TOO MUCH', 'NOT SAID', 'WRONG LIMIT'), totals))
    check('%d %s: %s' % (n, what, counts), not any(totals), 'first: %s' % (first,))


def every_policy():
    operators = ('IS', 'IS_NOT', 'MATCHES')
    conditions = [('LICENSE', o, v) for v in NAMES + ('unresolved', None) for o in operators]
    conditions += [('LICENSE_GROUP', o, s) for s in SUBSETS + [None] for o in operators]
    conditions += [(s, 'IS', None) for s in CANNOT_TELL]
    states, exports = itertools.cycle(('INFO', 'WARN', 'FAIL')), itertools.cycle((4, 5, None))
    for op, size in itertools.product(('ANY', 'ALL'), (1, 2, 3)):
        for conds in itertools.combinations_with_replacement(conditions, size):
            for scope, holds_rearm in SCOPES:
                for export_of in (4, 5, None) if not scope else (next(exports),):
                    is_of_5 = scope.get('invertTagMatch') or any(c[0] in ('EXPRESSION', 'SECURITY') for c in conds)
                    yield [(op, conds, dict(scope, state=next(states)), holds_rearm)], 5 if is_of_5 and export_of == 4 else export_of
            next(states)


def every_pair():
    conditions = [('LICENSE_GROUP', o, s) for o in ('IS', 'IS_NOT') for s in SUBSETS]
    policies = [('ANY', (c,), {}, True) for c in conditions]
    policies += [(op, pair, {}, True) for op in ('ANY', 'ALL') for pair in itertools.combinations_with_replacement(conditions, 2)]
    exports = itertools.cycle((4, 5, None))
    for pair in itertools.combinations_with_replacement(policies, 2):
        yield pair, next(exports)


def random_policies(number):
    draw = random.Random(69)
    kinds = GNU_10 + ('GPL-1.0-or-later', 'MIT', 'BSD-3-Clause', TEXT, None)
    licenses = [L[k] for k in kinds if k in L]
    for _ in range(number):
        policies = []
        for _ in range(draw.choice((1, 1, 2, 3))):
            conds = [(s, draw.choice(('IS', 'IS_NOT')), draw.choice(GNU_10 + ('unresolved',)) if s == 'LICENSE'
                      else frozenset(draw.sample(GNU_10 + ('MIT',), draw.choice((1, 2, 3)))))
                     for s in draw.choices(('LICENSE', 'LICENSE_GROUP'), k=draw.choice((1, 2, 2, 3, 4)))]
            policies.append((draw.choice(('ANY', 'ALL')), conds, {}, True))
        yield policies, draw.choice((4, 5, None)), kinds, licenses


with tempfile.TemporaryDirectory() as directory:
    files = Export(directory)
    check_rows(files)
    check_samples(files)
    check_exports(files)
    check_gnu(directory)
check_all('policies', every_policy())
check_all('pairs of policies', every_pair())
check_all('random exports', random_policies(12000))
sys.exit(1 if fails else 0)
