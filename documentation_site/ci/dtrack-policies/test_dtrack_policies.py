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
            COULD BE KEPT    a license is lost, and the list could have it as denied without a new report; or it
                             is denied because an allowed one covers it, and that makes a new report; or the report
                             says that it cannot be denied and it can, or the reverse.
            BY OTHERS        the list is another one, or other licenses are named as denied or as covered, if the
                             policies that are not on it are taken out of the export.
            BETTER LIST      with one entry more, one entry less, or one on the other side, the list would report less
                             that is new, or lose less, and be worse in nothing. Every such list is tried, whatever
                             the script chose. Not counted if a policy on the list is not decided, or if its allowed
                             side is not there because the allowed sides have no license in common.
            WRONG ADVICE     the report says of an entry not to add it, or why it is on the list, or that the list
                             cannot tell two licenses apart, and doing the opposite does no harm. Or it says how
                             to change the list, and that does not do what it says. Or a license is on the list as
                             allowed and reported all the same, and no line says why.
            BY UUID          the list or the report changes with the uuids of the licenses or with their order.
                             Counted for the random exports, and for every third list beside a denied group.
          All eleven must be 0. For a policy with a condition whose result is not known here the verdict is taken
          with that condition not met under ANY and met under ALL.
Pairs     every pair of policies of one or two LICENSE_GROUP conditions, with the same counts.
Beside    every list of allowed licenses beside every denied group, each with one or two ids of a family of GNU
          licenses, or with the usual ids of one, two or three versions of it, with the same counts.
Others    a list of allowed licenses, and beside it one policy of each kind that is not on the list and reported them.
Random    one to three policies of one to four conditions over ten ids of GNU licenses, some of them
          limited, not decided or left out with --skip-state, with the same counts. The numbers are drawn from a
          fixed seed.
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

@functools.lru_cache(None)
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

    for value, words in ((None, 'does not tell'), ('', 'does not tell'), ('LICENSE', 'is from Dependency-Track 5.')):
        code, said = export.policies(pol('type', 'ANY', [dict(COPYLEFT, violationType=value)]))
        check('the version of an export with the violation type %r' % value, 'The export ' + words in said, said)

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


UUID_ORDERS = ('by name', 'by name, reversed')


def other_uuids(data, how):
    """The same export from an installation in which the licenses have other uuids, in this order, and stand in another one."""
    text, names = json.dumps(data), sorted(L)
    for n, name in enumerate(reversed(names) if how.endswith('reversed') else names):
        text = text.replace(L[name]['uuid'], '00000000-0000-4000-8000-%012d' % n)
    data = json.loads(text)
    for row in data:
        if 'licenses' in row:
            row['licenses'].reverse()
    return data


def check_gnu(directory):
    """Policies in which the ids of one GNU license are named in different ways."""
    ids = [f + e for f in ('GPL-2.0', 'GPL-3.0', 'LGPL-2.0', 'LGPL-2.1') for e in ('', '-only', '-or-later', '+')]
    ids += ['LGPL-3.0-only', 'MPL-2.0', 'MIT']
    L.update((i, lic(i)) for i in ids + ['GPL-1.0-only', 'GPL-1.0-or-later'])

    def of(op, *names):
        g = group('ids ' + ' '.join(names), names)
        groups[g['uuid']] = g
        return cond('LICENSE_GROUP', op, g['uuid'])
    groups, export = {}, Export(directory)
    weak = [i for i in ids if i.startswith('LGPL')] + ['MPL-2.0']
    unless = pol('weak copyleft unless approved', 'ALL', [of('IS', *weak), of('IS_NOT', 'LGPL-2.1-or-later', 'MPL-2.0')])
    both = pol('in both groups', 'ALL', [of('IS', 'GPL-3.0-only'), of('IS', 'GPL-3.0')])
    approved = pol('only one', 'ANY', [of('IS_NOT', 'MIT', 'GPL-3.0-only')])
    deny = pol('deny one', 'ANY', [of('IS', 'GPL-3.0-only')])
    other_id = pol('only one, by its other id', 'ANY', [of('IS_NOT', 'GPL-3.0')])
    later = pol('or later', 'ANY', [of('IS_NOT', 'MIT', 'LGPL-2.1-or-later')])
    usual = pol('only and or later', 'ANY', [of('IS_NOT', 'MIT', 'LGPL-2.1-only', 'LGPL-2.1-or-later')])
    two_later = pol('two times or later', 'ANY', [of('IS_NOT', 'MIT', 'LGPL-2.0-or-later', 'LGPL-2.1-or-later')])
    approved_both = pol('two versions', 'ANY', [of('IS_NOT', 'MIT', 'GPL-3.0-only', 'GPL-2.0-or-later')])
    all_ids = pol('every id of one', 'ANY', [of('IS_NOT', 'MIT', *(i for i in ids if i.startswith('LGPL-2.1')))])
    deny_mpl = pol('deny another', 'ANY', [of('IS', 'MPL-2.0')])
    gone = pol('or not in a group that is gone', 'ANY', [of('IS', 'GPL-3.0-only'), NOT_IN_MISSING])
    # An allowed license, and another policy that denies an earlier version or another id of it.
    a, b, c, d = [(pol('allow %d' % n, 'ANY', [of('IS_NOT', 'MIT', *yes)]), pol('deny %d' % n, 'ANY', [of('IS', *no)])) for n, (yes, no) in enumerate((
        (('LGPL-2.1-only', 'LGPL-2.1-or-later'), ('LGPL-2.0-only',)), (('GPL-2.0-or-later', 'GPL-3.0-or-later'), ('GPL-1.0-only', 'GPL-1.0-or-later')),
        (('GPL-2.0-only', 'GPL-2.0-or-later'), ('GPL-1.0-only',)), (('LGPL-2.0-or-later',), ('LGPL-2.0-only',))))]
    same = (pol('allow later', 'ANY', [of('IS_NOT', 'MIT', 'GPL-3.0-or-later')]), pol('deny only', 'ANY', [of('IS', 'GPL-3.0-only')]))
    anyway = (pol('allow 3', 'ANY', [of('IS_NOT', 'MIT', 'GPL-3.0-only')]), pol('deny unless', 'ALL', [of('IS', 'GPL-2.0-or-later'), of('IS_NOT', 'GPL-3.0-only')]))
    deny_id = pol('deny another id', 'ANY', [of('IS', 'GPL-3.0+')])
    deny_two = pol('deny two ids', 'ANY', [of('IS', 'GPL-3.0', 'GPL-3.0-only')])
    # The export has no other id of this license that could stand on the other side.
    one_id = (pol('allow one id', 'ANY', [of('IS_NOT', 'MIT', 'LGPL-3.0-only')]), pol('deny the same', 'ANY', [of('IS', 'LGPL-3.0-only')]))
    alone = pol('its other id', 'ANY', [of('IS', 'GPL-3.0-only'), of('IS_NOT', 'GPL-3.0')])
    whole = (pol('allow later', 'ANY', [of('IS_NOT', 'MIT', 'GPL-3.0-or-later')]), pol('deny all', 'ANY', [of('IS', *(i for i in ids if i.startswith('GPL-3')))]))
    COVERED = 'Allowed by a policy and not on the list, because the list allows it as %s: %s. Do not add it'
    twice = 'ALLOW_LISTS_LEAVE_NOTHING'
    not_told = 'because version 4 and version 5 read it in different ways and the export does not tell its version'
    lost_3 = 'GPL-3.0, GPL-3.0+, GPL-3.0-only, GPL-3.0-or-later'
    names_3 = '%s, which no policy reported for every project%s: read by the internal Dependency-Track as GPL-3.0-only.'
    # policy, version, denied, allowed, texts of the report, texts that it must not have
    for p, version, denied, allowed, texts, not_texts in (
            (a, 5, ['LGPL-2.0-only'], ['LGPL-2.1-only', 'LGPL-2.1-or-later', 'MIT'], [ALL_ON_LIST], [LOST, 'LGPL-3.0']),
            (b, 5, ['GPL-1.0-only', 'GPL-1.0-or-later'], ['GPL-2.0-or-later', 'GPL-3.0-or-later', 'MIT'], [ALL_ON_LIST], [LOST, 'also reports', 'Do not']),
            (c, 5, ['GPL-1.0-only'], ['GPL-2.0-only', 'GPL-2.0-or-later', 'MIT'], [ALL_ON_LIST], [LOST, 'also reports', 'Do not']),
            (d, 5, ['LGPL-2.0-only'], ['LGPL-2.1-only', 'LGPL-3.0-only', 'MIT'], [ALL_ON_LIST], [LOST, 'also reports', 'Do not']),
            (same, 5, ['GPL-3.0-only'], ['GPL-3.0-or-later', 'MIT'], [ALL_ON_LIST, 'On the list as allowed, and still reported, because it is '
             'read as GPL-3.0-only, which is denied: GPL-3.0-or-later. The entry is there because it also allows GPL-2.0+, '
             'GPL-2.0-or-later.'], [LOST, 'also reports']),
            (anyway, 5, [], ['GPL-3.0-only', 'MIT'], ['Denied by a policy and not on the list, because the list reports it anyway: GPL-2.0-only. '
             'Do not add it: the list would then also report GPL-2.0+, GPL-2.0-or-later, which no policy on the list reported.', ALL_ON_LIST],
             [LOST, 'The list also reports']),
            (alone, 5, ['GPL-3.0-only'], ['GPL-3.0'], ['which is denied: GPL-3.0. The entry is there because it also allows GPL-2.0+, '
             'GPL-2.0-or-later.', ALL_ON_LIST], [LOST, 'also reports']),
            ((approved, deny_id), 4, ['GPL-2.0-or-later', 'GPL-3.0+'], ['GPL-3.0-only', 'MIT'], ['which is denied: GPL-3.0-only.\n',
             'The list also reports GPL-3.0-only, which no policy'], ['The entry is there']),
            ((approved, deny_two), 5, ['GPL-3.0', 'GPL-3.0-only'], ['GPL-3.0-or-later', 'MIT'], [ALL_ON_LIST, 'The entry is there'], [LOST, 'also reports']),
            (one_id, 5, ['LGPL-3.0-only'], ['MIT'], [ALL_ON_LIST, 'The list also reports LGPL-2.0+, LGPL-2.0-or-later, LGPL-2.1+, '
             'LGPL-2.1-or-later, which no policy reported for every project: not to be told apart in the list'], [LOST]),
            (whole, 5, ['GPL-3.0', 'GPL-3.0+', 'GPL-3.0-only'], ['GPL-3.0-or-later', 'MIT'], [ALL_ON_LIST, 'On the list as allowed, and still '
             'reported, because it is read as GPL-3.0, GPL-3.0+, GPL-3.0-only, which is denied: GPL-3.0-or-later. The entry is there because '
             'it also allows GPL-2.0+, GPL-2.0-or-later.'], [LOST, 'also reports']),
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
            (approved, 4, ['GPL-2.0-or-later'], ['GPL-3.0-only', 'MIT'], ['PARTLY_TAKEN: denied 1, allowed 2', LOST + 'GPL-3.0, '
             'GPL-3.0+, GPL-3.0-or-later. The list cannot report GPL-3.0, GPL-3.0+, GPL-3.0-or-later, read as GPL-3.0-only, which it '
             'allows.', 'Denied, because a policy reported it and the list would allow it as GPL-3.0-only: GPL-2.0-or-later.'],
             ['Every license rule', 'the most', 'does not report']),
            (approved, None, [], ['GPL-3.0-only', 'MIT'], ['The list cannot report GPL-3.0, GPL-3.0+, GPL-3.0-or-later, read as '
             'GPL-3.0-only, which it allows. The list does not report GPL-2.0+, GPL-2.0-or-later, because it allows GPL-3.0-only, '
             'which covers it. To have it reported, add it as denied: that changes nothing for the allowed one.'], ['Denied, because']),
            (later, 4, ['LGPL-2.0-or-later', 'LGPL-3.0-only'], ['LGPL-2.1-or-later', 'MIT'], [LOST + 'LGPL-2.1, LGPL-2.1+, LGPL-2.1-only. The list '
             'cannot report LGPL-2.1, LGPL-2.1+, LGPL-2.1-only, read as LGPL-2.1-or-later, which it allows.'], ['does not report']),
            (later, 5, [], ['LGPL-2.1-or-later', 'MIT'], ['TAKEN: denied 0, allowed 2', ALL_ON_LIST], [LOST, 'Denied, because']),
            (usual, 4, ['LGPL-2.0-or-later'], ['LGPL-2.1-only', 'MIT'], [LOST + 'LGPL-2.1, LGPL-2.1+. The list cannot report '
             'LGPL-2.1, LGPL-2.1+, read as LGPL-2.1-only, LGPL-2.1-or-later, which it allows.', 'allowed 3 ', COVERED %
             ('LGPL-2.1-only', 'LGPL-2.1-or-later') + ': the list would then also allow LGPL-3.0-only, which a policy reported.'], []),
            (usual, 5, [], ['LGPL-2.1-only', 'LGPL-2.1-or-later', 'MIT'], [ALL_ON_LIST], [LOST, 'not on the list, because']),
            ((all_ids, deny_mpl), 4, ['LGPL-2.0-or-later', 'MPL-2.0'], ['LGPL-2.1-only', 'MIT'], [ALL_ON_LIST],
             [LOST, 'because of other policies']),
            ((deny, gone), 4, ['GPL-3.0-only'], [], ['The list also reports GPL-3.0, GPL-3.0+, GPL-3.0-or-later, which no policy '
             'reported for every project, unless one that is not decided did: read by'], []),
            (two_later, 4, ['LGPL-3.0-only'], ['LGPL-2.1-or-later', 'MIT'], [COVERED % ('LGPL-2.1-or-later', 'LGPL-2.0-or-later')],
             ['does not report']),
            (approved_both, 4, [], ['GPL-3.0-only', 'MIT'], ['The list cannot report GPL-2.0+, read as GPL-2.0-or-later, which it '
             'allows.', COVERED % ('GPL-3.0-only', 'GPL-2.0-or-later')], ['Denied, because', 'does not report']),
            ((approved, other_id), 5, [], ['GPL-3.0', 'GPL-3.0-only'], [ALL_ON_LIST], [LOST, 'also reports', twice]),
            ((approved, other_id), 4, [], [], [twice], ['Every license rule']),
            (deny, 5, ['GPL-3.0-only'], [], [ALL_ON_LIST], ['also reports', 'GNU_LICENSE_IDS']),
            (deny, 4, ['GPL-3.0-only'], [], [names_3 % ('GPL-3.0, GPL-3.0+, GPL-3.0-or-later', ''), 'GNU_LICENSE_IDS'], [LOST]),
            (deny, None, ['GPL-3.0-only'], [], [names_3 % ('GPL-3.0, GPL-3.0+, GPL-3.0-or-later', ' if the export is from version 4')],
             ['if the export is from version 5'])):
        both_or_one = p if isinstance(p, tuple) else (p,)
        now = [exported_by(version, x) for x in both_or_one]
        named = list({c['value']: groups[c['value']] for x in both_or_one for c in x['policyConditions'] if c['value'] in groups}.values())
        export.write('licenseGroups.json', named)
        with_1 = ['GPL-1.0-only', 'GPL-1.0-or-later'] if any('GPL-1.0' in g['name'] for g in named) else []
        rows = [L[i] for i in ids + with_1]
        export.write('licenses.json', rows)
        code, said = export.policies(*now)
        lst = export.list()
        for how in UUID_ORDERS:
            export.write('policies-2.json', other_uuids(now, how))
            export.write('groups-2.json', other_uuids(named, how))
            export.write('licenses-2.json', other_uuids(rows, how))
            again = export.convert('policies-2.json', groups=('groups-2.json',), licenses='licenses-2.json')
            check('the same with other uuids: ' + how, again == (code, said) and export.list() == lst, again[1])
        check('GNU ids, "%s", version %s' % ('" and "'.join(x['name'] for x in both_or_one), version), code == 0 and side(lst, 'DENIED') == expected(denied)
              and side(lst, 'ALLOWED') == expected(allowed) and all(t in said for t in texts)
              and not any(t in said for t in not_texts), said + json.dumps(lst))


def check_not_on_list(directory):
    """Approved licenses, and another policy that reported them and is not on the list: it must not change the list."""
    ids = [f + e for f in ('GPL-2.0', 'GPL-3.0', 'LGPL-2.0', 'LGPL-2.1', 'LGPL-3.0') for e in ('', '-only', '-or-later', '+')] + ['MIT']
    L.update((i, lic(i)) for i in ids)
    groups, export = {}, Export(directory)

    def of(op, *names):
        g = group('ids ' + ' '.join(names), names)
        groups[g['uuid']] = g
        return cond('LICENSE_GROUP', op, g['uuid'])
    info = {'state': 'INFO'}
    other = [of('IS', *(i for i in ids if i.startswith('LGPL')))]
    other_gpl = [of('IS', *(i for i in ids if i.startswith('GPL')))]
    approve = [pol('approved %d' % n, 'ANY', [of('IS_NOT', 'MIT', *names)]) for n, names in enumerate((
        ('LGPL-2.1-or-later', 'LGPL-3.0-only'), ('LGPL-2.1-or-later', 'LGPL-3.0-or-later'), ('LGPL-2.0-or-later', 'LGPL-2.1-or-later'),
        ('GPL-2.0-or-later', 'GPL-3.0-only')))]
    not_on_list = [
        (pol('left out', 'ANY', other, **info), 'STATE_SKIPPED'), (pol('of a project', 'ANY', other, projects=[REARM_PROJECT]), 'LIMITED_TO_PROJECTS'),
        (pol('of a tag', 'ANY', other, tags=PROD), 'LIMITED_TO_TAGS'), (pol('the latest', 'ANY', other, latest=True), 'ONLY_LATEST_VERSION'),
        (pol('and critical', 'ALL', other + [SEVERITY]), 'OTHER_SUBJECT'), (pol('and new', 'ALL', other + [NEW_SUBJECT]), 'NOT_UNDERSTOOD'),
        (pol('new limit', 'ANY', other, newLimit='x'), 'NOT_UNDERSTOOD'), (pol('and gone', 'ALL', other + [NOT_IN_MISSING]), 'VALUE_NOT_FOUND'),
        (pol('everything', 'ANY', [of('IS_NOT')]), 'WOULD_REPORT_EVERY_COMPONENT'),
        (pol('recognized', 'ANY', [cond('LICENSE', 'IS_NOT', 'unresolved')]), 'UNRESOLVED_LICENSE_RULE'),
        (pol('bad name', 'ANY', other + [of_group('IS', 'Bad')]), 'LICENSE_NOT_EXPRESSIBLE'),
        (pol('matches', 'ANY', [of_license('MATCHES', 'LGPL-2.1-only')]), 'OPERATOR_WITHOUT_EFFECT')]
    export.write('licenses.json', [L[i] for i in ids])
    export.write('licenseGroups.json', list(groups.values()) + [G['Bad']])

    def lines(said):
        return [x for x in said.splitlines() if x.startswith(('Denied, because', 'Allowed by a policy and not'))]

    def in_other_orders(policies, first, more):
        for how in UUID_ORDERS:
            export.write('policies-2.json', other_uuids(policies, how))
            export.write('groups-2.json', other_uuids(list(groups.values()) + [G['Bad']], how))
            export.write('licenses-2.json', other_uuids([L[i] for i in ids], how))
            if export.convert('policies-2.json', groups=('groups-2.json',), licenses='licenses-2.json', more=more) != first:
                return False
        return True
    ask = ('--would-report', 'LGPL-2.1-or-later', 'LGPL-3.0-only', 'LGPL-2.0-or-later', 'GPL-2.0-or-later', 'GPL-3.0-only')
    approved_ids = ((0, 1), (0, 1), (0, 2), (3, 4))
    for n, p in enumerate(approve):
        for (q, reason), version in itertools.product(not_on_list, (4, 5, None)):
            if n == 3 and q['policyConditions'][:1] == other:
                q = dict(q, policyConditions=other_gpl + q['policyConditions'][1:])
            first, last = exported_by(version, p), exported_by(version, q)
            code, said = export.policies(first, more=ask)
            lst, before = export.list(), lines(said)
            more = ('--skip-state', 'INFO') + ask
            now = export.policies(first, last, more=more)
            answers = now[1].splitlines()[-5:]
            check('"%s" does not change "%s", version %s' % (q['name'], p['name'], version), code == now[0] == 0 and reason in now[1]
                  and export.list() == lst and lines(now[1]) == before
                  and all('": not reported' in answers[a] for a in approved_ids[n])
                  and (reason != 'STATE_SKIPPED' or in_other_orders([first, last], now, more)), now[1])

    agpl = pol('deny one', 'ANY', [of_license('IS', 'GPL-3.0-only')])
    left = pol('left out', 'ANY', [of_license('IS', 'GPL-3.0')], **info)
    code, said = export.policies(*(exported_by(4, x) for x in (agpl, left)), more=('--skip-state', 'INFO'))
    check('what only a left-out policy reported is named', 'The list also reports GPL-3.0, which only a policy that you left out reported for '
          'every project: read by the internal Dependency-Track as GPL-3.0-only.' in said and 'The list also reports GPL-3.0+, '
          'GPL-3.0-or-later, which no policy reported for every project: read' in said, said)
    code, said = export.policies(*(exported_by(4, x) for x in (agpl, left, dict(left, name='and cut', policyConditions=[
        dict(NOT_IN_MISSING)], violationState='FAIL', uuid=uid('policy/cut')))), more=('--skip-state', 'INFO'))
    check('and that one that is not decided can have', 'The list also reports GPL-3.0, which only a policy that you left out reported for '
          'every project, unless one that is not decided did: ' in said, said)
    code, said = export.policies(*(exported_by(4, x) for x in (agpl, dict(left, newLimit='x'))), more=('--skip-state', 'INFO'))
    check('and not if it can have had a limit', 'The list also reports GPL-3.0, which no policy reported for every project, unless one '
          'that is not decided did: ' in said, said)
    code, said = export.policies(*(exported_by(4, x) for x in (agpl, dict(left, projects=[REARM_PROJECT]))), more=('--skip-state', 'INFO'))
    check('and not if it had one', 'The list also reports GPL-3.0, GPL-3.0+, GPL-3.0-or-later, which no policy reported for every '
          'project: ' in said, said)
    limited = pol('one project', 'ANY', [of_license('IS', 'GPL-3.0-only')], projects=[REARM_PROJECT])
    two_ids = pol('two ids', 'ALL', [of_license('IS_NOT', 'GPL-3.0-only'), of_license('IS_NOT', 'GPL-3.0')])
    code, said = export.policies(*(exported_by(4, x) for x in (two_ids, limited)))
    check('an allowed license is not read as itself', 'The list cannot report GPL-3.0-only, which it allows.' in said, said)
    limited = pol('one project', 'ANY', [of_license('IS', 'GPL-3.0-only'), of_license('IS', 'GPL-2.0-or-later')], projects=[REARM_PROJECT])
    code, said = export.policies(*(exported_by(4, x) for x in (approve[3], limited)))
    check('an approved license is not said to be one to deny', 'The list cannot report GPL-2.0-or-later, GPL-3.0-only, which it allows.' in said
          and 'does not report' not in said, said)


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


def new_reports_of(lst, kinds):
    return {kind: new_reports(lst, kind) for kind in kinds}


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


def reports_everywhere(policy, skip):
    """Whether the policy counts when the report says what was reported before: it judged every project as ReARM creates it,
    nothing but its license conditions decides, and it is not left out."""
    op, conds, how, holds_rearm = policy
    return bool(holds_rearm) and how.get('state', 'FAIL') not in skip and not (op == 'ALL' and any(c[0] in CANNOT_TELL for c in conds))


def faults(policies, export_of, kinds=KINDS, licenses=LICENSES, skip=(), with_uuids=False):
    """The counts, each 0 or 1, for policies that are converted together. export_of: the version, or None. skip: the
    violation states that are left out. with_uuids: also with other uuids."""
    api = [exported_by(export_of, pol('p%d' % i, op, [api_condition(c) for c in conds], **how))
           for i, (op, conds, how, _) in enumerate(policies)]
    values = {c['value'] for p in api for c in p['policyConditions']}
    groups = [g for g in GROUP_OF.values() if g['uuid'] in values]
    lst, readings, _, about = conv.convert(api, groups, licenses, skip)
    # The script takes for one version what the fields say; here it must come to the same.
    versions = {v for r in readings for v in r.by_version} or {4, 5}
    new = new_reports_of(lst, kinds)
    more, more_perhaps, more_left_out = {}, set(), set()
    for u, vs, who, _ in about['also']:
        more[u] = more.get(u, ()) + (vs or tuple(versions))
        more_perhaps |= {u} if who[1] else set()
        more_left_out |= {(u, v) for v in vs or versions} if who[0] else set()
    counts = [reports_everywhere(p, skip) for p in policies]
    is_left_out = [how.get('state', 'FAIL') in skip for _, _, how, _ in policies]
    taken = [i for i, r in enumerate(readings) if r.is_taken()]
    is_all_taken = all(r.outcome() == 'TAKEN' for r in readings)
    lost = over = inexact = False
    olds, reported = [], {}
    for version in versions if export_of is None else (export_of,):
        old = [{kind: old_reports(op, conds, kind, version) for kind in kinds} for op, conds, _, _ in policies]
        olds.append(old)
        in_rearm = {k: any(o[k] for o, c in zip(old, counts) if c) for k in kinds}
        reported[version] = in_rearm
        lost |= any(o[k] and not new[k] and not is_named(r, k, version) for k in kinds for o, r in zip(old, readings))
        said = {k for k in kinds if k in L and version in more.get(L[k]['uuid'], ())}
        over |= any(new[k] and not in_rearm[k] and k not in said for k in kinds)
        inexact |= is_all_taken and any(new[k] != in_rearm[k] and k not in said for k in kinds)
    decided = [i for i, r in enumerate(readings) if not r.is_undecided() and not any(c[0] in CANNOT_TELL for c in policies[i][1])]
    not_certain = any(is_named(readings[i], k, 4) and not readings[i].at_most and not all(old[i][k] for old in olds)
                      for i in decided for k in kinds if k != TEXT)
    not_more = not any(c[0] in CANNOT_TELL for p in policies for c in p[1]) and all(p[3] is not None for p in policies) and any(
        L[k]['uuid'] in more and (not new[k] or L[k]['uuid'] not in more_perhaps and any(
            reported[v][k] for v in more[L[k]['uuid']] if v in reported)) for k in kinds if k in L)
    by_left_out = {(L[k]['uuid'], v) for v, old in zip(reported, olds) for k in kinds if k in L and any(
        o[k] for o, p, out in zip(old, policies, is_left_out) if out and p[3])}
    not_more |= len(decided) == len(readings) and any((u, v) in more_left_out and (u, v) not in by_left_out or (
        (u, v) not in more_left_out and (u, v) in by_left_out) for u, vs in more.items() for v in vs if v in reported)
    return (lost or any(not is_expression_named(p[0], p[1], r, versions) for p, r in zip(policies, readings)), over, inexact,
            any(new[k] and is_named(r, k, 4) for k in kinds for r in readings) or not_certain or not_more,
            any(not is_undecided_said(p[0], p[1], p[2], r) for p, r in zip(policies, readings)),
            any(not is_limit_right(r, p[3]) for p, r in zip(policies, readings)),
            is_wrongly_denied(lst, about, new, olds, [r.is_taken() for r in readings], kinds) or can_be_kept(
                lst, readings, new, olds, policies, kinds, versions == {export_of} or export_of is None and len(versions) == 2),
            is_changed_by_others(api, groups, licenses, skip, versions, lst, readings, about),
            is_comparable(readings, taken) and is_better_list(lst, olds, taken, kinds),
            is_wrong_advice(lst, about, olds, taken, kinds, is_comparable(readings, taken))) + (
                (is_order_seen(api, groups, licenses, lst, readings, about, skip),) if with_uuids else ())


def with_denied(lst, name):
    return dict(lst, entries=lst['entries'] + [{'kind': 'SPDX', 'value': name, 'disposition': 'DENIED'}])


@functools.lru_cache(None)
def what_it_covers(name, allowed, kinds):
    """The kinds of component, as the bits of a number, that version 5 takes for this license."""
    return sum(1 << i for i, k in enumerate(kinds) if version_5_reads(k, name, allowed))


def reported_by(denied, allowed, kinds):
    """What a list reports, as the bits of a number. allowed: None for a list that ignores what is not on it."""
    out = 0
    for d in denied:
        out |= what_it_covers(d, False, kinds)
    if allowed is not None:
        covered = 0
        for a in allowed:
            covered |= what_it_covers(a, True, kinds)
        out |= ((1 << len(kinds)) - 1) & ~covered
    return out


def sides_of(lst):
    denied, allowed = ({e['value'] for e in lst['entries'] if e['disposition'] == d} for d in ('DENIED', 'ALLOWED'))
    return denied, allowed if lst['unlistedLicenses'] == 'FLAG' else None


def on_the_list(olds, taken, kinds):
    """For each version what the policies that are on the list reported, as the bits of a number."""
    return [sum(1 << i for i, k in enumerate(kinds) if any(old[j][k] for j in taken)) for old in olds]


def one_entry_changed(denied, allowed, kinds):
    """Every list with one entry more, one entry less, or one on the other side. ReARM refuses an id that is on both sides, and an allowed side without
    any license."""
    for name in (k for k in kinds if k in L and k not in denied and k not in (allowed or ())):
        yield denied | {name}, allowed
        if allowed is not None:
            yield denied, allowed | {name}
    for name in denied:
        yield denied - {name}, allowed
        if allowed is not None and name not in allowed:
            yield denied - {name}, allowed | {name}
    if allowed is not None and len(allowed) > 1:
        for name in allowed:
            yield denied, allowed - {name}
            yield denied | {name}, allowed - {name}


def better_lists(lst, olds, taken, kinds):
    """The lists with one entry more or less that report less that is new, or lose less, and are worse in nothing: whatever
    the version, no violation of a policy on the list is lost by the change, and nothing is reported that none of them
    reported. It knows nothing of how the script chooses."""
    denied, allowed = sides_of(lst)
    now, wanted = reported_by(denied, allowed, kinds), on_the_list(olds, taken, kinds)
    if any(now != w for w in wanted):
        for sides in one_entry_changed(denied, allowed, kinds):
            then = reported_by(*sides, kinds)
            if then != now and not any((now ^ then) & (now ^ w) != now ^ then for w in wanted):
                yield sides


def is_comparable(readings, taken):
    """Whether the policies on the list are there with all that they reported. Not one that is not decided, and not an allowed
    side that is left out because the allowed sides have no license in common: the reader decides those by hand."""
    return bool(taken) and not any(readings[i].is_undecided() or 'ALLOW_LISTS_LEAVE_NOTHING' in readings[i].reasons for i in taken)


def is_better_list(lst, olds, taken, kinds):
    return any(True for _ in better_lists(lst, olds, taken, kinds))


def is_wrong_advice(lst, about, olds, taken, kinds, is_sure):
    """Follows the opposite of what the report says of the list. It must do harm. is_sure: what the policies on the list
    reported is known."""
    denied, allowed = sides_of(lst)
    now, wanted, named = reported_by(denied, allowed, kinds), on_the_list(olds, taken, kinds), set()

    def bits(names):
        return sum(1 << kinds.index(n) for n in names.split(', '))

    def lost_by(*sides):
        return now & ~reported_by(*sides, kinds) & functools.reduce(int.__or__, wanted, 0)

    def loses(*sides):
        return bool(lost_by(*sides))
    for line in conv.lines_about(about, {L[k]['uuid']: k for k in kinds if k in L}.get):
        if line.startswith('Allowed by a policy and not on the list'):
            names = line.split(': ')[1].split('. ')[0].rstrip('.').split(', ')
            said = bits(line.split('also allow ')[1].split(', which ')[0]) if 'Do not add' in line else 0
            if any(lost_by(denied, allowed | {n}) != said for n in names):
                return True
        elif line.startswith('On the list as allowed, and still reported'):
            read_as = set(line.split('read as ')[1].split(', which ')[0].split(', '))
            for name in line.split(': ')[1].split('. ')[0].rstrip('.').split(', '):
                rest = {a for a in allowed if not version_5_reads(a, name, False)}
                more = what_it_covers(name, True, kinds) & ~now & reported_by((), rest, kinds)
                if name not in allowed or not now & bits(name) or is_sure and more and not any(more & ~w for w in wanted):
                    return True
                if read_as != {d for d in denied if version_5_reads(name, d, False)} or more != (bits(line.split('also allows ')[1][:-1]) if 'also allows' in line else 0) or (
                        reported_by(denied - read_as, allowed, kinds) & what_it_covers(name, False, kinds)):   # step 5 of the page
                    return True
                named.add(name)
        elif line.startswith('Denied by a policy and not on the list'):
            names = line.split(': ')[1].split('. ')[0].split(', ')
            for n in names:
                more = reported_by(denied | {n}, allowed, kinds) & ~now
                if not now & what_it_covers(n, False, kinds) or more != bits(line.split('also report ')[1].split(', which ')[0]) or (
                        not all(more & ~w for w in wanted)):
                    return True
        elif line.startswith('The list also reports '):
            names = line[len('The list also reports '):].split(', which ')[0].split(', ')
            if 'not to be told apart' in line and allowed is not None and not all(
                    loses(denied, allowed | {n}) and n not in denied and not reported_by(denied, allowed | {n}, kinds) & bits(n) for n in names):
                return True
            for n in names if ': read by' in line else ():
                same = {d for d in denied if version_5_reads(n, d, False)}
                if not same or same != set(line.split('Dependency-Track as ')[1][:-1].split(', ')) or taken and not loses(denied - same, allowed):
                    return True
                if allowed is not None and reported_by(denied - same, allowed, kinds) & 1 << kinds.index(n):     # step 12 of the page
                    return True
    return any(now & 1 << kinds.index(a) for a in (allowed or set()) - named)     # allowed, reported, and in no line


def is_changed_by_others(api, groups, licenses, skip, versions, lst, readings, about):
    """Whether the list, or what the report says of it, is another one if the policies that are not on it are not there."""
    on_it = [p for p, r in zip(api, readings) if r.is_taken() or 'ALLOW_LISTS_LEAVE_NOTHING' in r.reasons]
    if len(on_it) == len(api) or not on_it or set(conv.versions_of(on_it)) != versions:
        return False
    alone, _, _, about_alone = conv.convert(on_it, groups, licenses, skip)
    return (alone, about_alone['added'], about_alone['covered']) != (lst, about['added'], about['covered'])


def is_wrongly_denied(lst, about, new, olds, is_taken, kinds):
    """Whether a license that is denied only because an allowed one covers it makes the list report something new."""
    names = {L[k]['uuid']: k for k in kinds if k in L}
    for u, _ in about['added']:
        without = new_reports_of(dict(lst, entries=[e for e in lst['entries'] if e['value'] != names[u] or e['disposition'] != 'DENIED']), kinds)
        if not all(any(o[q] for o, t in zip(old, is_taken) if t) for old in olds for q in kinds if new[q] and not without[q]):
            return True
    return False


def can_be_kept(lst, readings, new, olds, policies, kinds, is_version_right):
    """Whether a license that is lost could be on the list as denied without a report that is new, or the report says so of
    one that cannot, or says of one that can that it cannot."""
    if lst['unlistedLicenses'] != 'FLAG' or not is_version_right:
        return False
    names = {L[k]['uuid']: k for k in kinds if k in L}
    allowed = {e['value'] for e in lst['entries'] if e['disposition'] == 'ALLOWED'}
    is_undecided = any(x.is_undecided() for x in readings)
    taken = [i for i, x in enumerate(readings) if x.is_taken()]
    # Approved: named by a policy with an allowed side on the list, and no policy of the list reported it for certain.
    named = {q for i in taken if readings[i].allowed is not None for s, op, value in policies[i][1] if op == 'IS_NOT' and s not in CANNOT_TELL and value
             for q in ((value,) if s == 'LICENSE' else value)}
    approved = {q for q in named & set(kinds) if not any(all(old[i][q] for old in olds) for i in taken)} | allowed
    for i, r in enumerate(readings):
        for k in {names[u] for u in r.lost.ids if u in names} if not r.lost.every_but else ():
            if not any(version_5_reads(k, a, True) for a in allowed):
                continue
            then = new_reports_of(with_denied(lst, k), kinds)
            added = [q for q in kinds if then[q] and not new[q]]
            on_it = [{q: any(old[j][q] for j in taken) for q in added} for old in olds]
            if r.is_taken() and not is_undecided and not allowed & set(added) and all(old[i][k] for old in olds) and all(
                    o[q] for o in on_it for q in added):
                return True
            u = L[k]['uuid']
            if (u in r.cannot_report) == (u in r.can_be_denied):
                return True
            harms = [q for q in added if q in approved or not any(o[q] for o in on_it) and not any(old[i][q] for old in olds)]
            if not is_undecided and (u in r.cannot_report) != bool(harms):
                return True
            if u in r.can_be_denied and any(then[names[a]] and not new[names[a]] for a in r.can_be_denied[u]):
                return True
    return False


def is_order_seen(api, groups, licenses, lst, readings, about, skip):
    """Whether the list or the report changes with the uuids of the licenses."""
    def said(result, rows):
        ids = {x['uuid']: x['licenseId'] for x in rows}
        return result[0], conv.report_of(result[1], result[2], [], ids.get, result[3])
    first = said((lst, readings, [], about), licenses)
    return any(said(conv.convert(*(other_uuids(x, how) for x in (api, groups)), rows, skip), rows) != first
               for how in UUID_ORDERS for rows in [other_uuids(licenses, how)])


def check_all(what, cases):
    n, totals, first = 0, [0] * 11, None
    for case in cases:
        n += 1
        found = faults(*case)
        totals = [t + f for t, f in itertools.zip_longest(totals, found, fillvalue=False)]
        first = first or (case if any(found) else None)
    counts = ', '.join('%s %d' % c for c in zip(('LOST AND SILENT', 'OVER', 'INEXACT', 'TOO MUCH', 'NOT SAID', 'WRONG LIMIT', 'COULD BE KEPT', 'BY OTHERS', 'BETTER LIST', 'WRONG ADVICE', 'BY UUID'), totals))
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


USUAL = {f: [frozenset(f + '-' + v + e for e in ends) for v in versions for ends in (('', '-only', '-or-later', '+'), ('-only', '-or-later'))]
         + [frozenset(f + '-' + v + e for v in vs for e in ('', '-only', '-or-later', '+')) for vs in (versions[:2], versions[1:], versions)]
         for f, versions in (('GPL', ('1.0', '2.0', '3.0')), ('LGPL', ('2.0', '2.1', '3.0')))}


def allowed_and_denied():
    """Every list of allowed licenses beside every denied group, each with one or two ids of a family, or the ids of whole
    versions."""
    exports, orders = itertools.cycle((5, 5, 4, None)), itertools.cycle((True, False, False))
    for family, wholes in USUAL.items():
        ids = sorted(wholes[-1])
        kinds = tuple(ids) + ('MIT', 'BSD-3-Clause', None)
        L.update((i, lic(i)) for i in ids if i not in L)
        groups = [frozenset(c) for n in (1, 2) for c in itertools.combinations(ids, n)]
        groups += [g for g in wholes if g not in groups]
        for allowed, denied in itertools.product(groups, groups):
            yield [('ANY', [('LICENSE_GROUP', 'IS_NOT', allowed | {'MIT'})], {}, True),
                   ('ANY', [('LICENSE_GROUP', 'IS', denied)], {}, True)], next(exports), kinds, [L[k] for k in kinds if k in L], (), next(orders)


def random_policies(number):
    draw = random.Random(69)
    kinds = GNU_10 + ('GPL-1.0-or-later', 'MIT', 'BSD-3-Clause', TEXT, None)
    licenses = [L[k] for k in kinds if k in L]
    for _ in range(number):
        policies, export_of = [], draw.choice((4, 5, None))
        skip = draw.choice(((), (), ('INFO',), ('INFO', 'WARN')))
        for _ in range(draw.choice((1, 1, 2, 3))):
            conds = [(s, draw.choice(('IS', 'IS_NOT')), draw.choice(GNU_10 + ('unresolved',)) if s == 'LICENSE'
                      else frozenset(draw.sample(GNU_10 + ('MIT',), draw.choice((1, 2, 3)))) if draw.random() < 0.97 else None)
                     for s in draw.choices(('LICENSE', 'LICENSE_GROUP'), k=draw.choice((1, 2, 2, 3, 4)))]
            scope = draw.choice(SCOPES) if draw.random() < 0.2 else SCOPES[0]
            if 'invertTagMatch' in scope[0] and export_of == 4:
                scope = SCOPES[0]
            if draw.random() < 0.08:
                conds.append((draw.choice(('OTHER', 'NEW', 'NEW_OPERATOR')), 'IS', None))
            scope, holds_rearm = scope
            scope = dict(scope, state=draw.choice(('INFO', 'WARN', 'FAIL', 'FAIL')))
            policies.append((draw.choice(('ANY', 'ALL')), conds, scope, holds_rearm))
        yield policies, export_of, kinds, licenses, skip, True


with tempfile.TemporaryDirectory() as directory:
    files = Export(directory)
    check_rows(files)
    check_samples(files)
    check_exports(files)
    check_gnu(directory)
    check_not_on_list(directory)
check_all('policies', every_policy())
check_all('pairs of policies', every_pair())
check_all('allowed lists beside denied groups', allowed_and_denied())
check_all('random exports', random_policies(12000))
sys.exit(1 if fails else 0)
