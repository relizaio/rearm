#!/usr/bin/env python3
"""Turn the license policies exported from a Dependency-Track into a license list for ReARM.

Reads three kinds of JSON files, as the Dependency-Track API answers them:
  --policies        GET /api/v1/policy          (one file per page)
  --license-groups  GET /api/v1/licenseGroup    (one file per page)
  --licenses        GET /api/v1/license/concise (one file)
Writes a list file for the license policy editor of ReARM ("Import from file") and prints a report that names
every policy: what of it is on the list, and what it reported by license that the list does not report.
Nothing is sent anywhere.

How a policy is read (from the source of Dependency-Track 4.13.6, 4.14.2 and 5.2.3): every condition is met or
not for a component; operator ANY reports when one condition is met, ALL when every condition is met. A license
condition with IS is met by a license of the group (or by the license named), with IS_NOT by every other license
and by a component without a recognized license; the value "unresolved" stands for such a component; any other
operator is never met. The export does not say which version it is from. Where the versions differ, only what
holds for both goes on the list, and the report names the most that one of them reported. Whatever the script does
not know in a policy is named in the report, and the policy is not called taken.

Python 3.8 or later, standard library only.
"""
import argparse
import json
import re
import sys
import unicodedata

LICENSE_SUBJECTS = ('LICENSE', 'LICENSE_GROUP')
OTHER_SUBJECTS = ('AGE', 'COORDINATES', 'CPE', 'PACKAGE_URL', 'SEVERITY', 'SWID_TAGID', 'VERSION', 'COMPONENT_HASH',
                  'IS_INTERNAL', 'CWE', 'VULNERABILITY_ID', 'VERSION_DISTANCE', 'EPSS')
# Operators that Dependency-Track has and does not evaluate for licenses
OPERATORS_WITHOUT_EFFECT = ('MATCHES', 'NO_MATCH', 'NUMERIC_GREATER_THAN', 'NUMERIC_LESS_THAN', 'NUMERIC_EQUAL',
                            'NUMERIC_NOT_EQUAL', 'NUMERIC_GREATER_THAN_OR_EQUAL', 'NUMERIC_LESSER_THAN_OR_EQUAL',
                            'CONTAINS_ALL', 'CONTAINS_ANY')
# Every field of a policy and of a condition in versions 4 and 5. "global" says that there are no projects and tags.
POLICY_FIELDS = ('uuid', 'name', 'operator', 'violationState', 'policyConditions', 'projects', 'tags', 'global',
                 'includeChildren', 'invertTagMatch', 'onlyLatestProjectVersion')
CONDITION_FIELDS = ('uuid', 'subject', 'operator', 'value', 'violationType')
# Licenses of which Dependency-Track 5 reads several ids as one
GNU_ID = re.compile(r'^(AGPL|GPL|LGPL|GFDL)-(\d+\.\d+)(-only|-or-later)?$', re.IGNORECASE)
MAX_NAME = 255
MAX_ENTRIES = 2000
# ReARM's own projects in a Dependency-Track
REARM_PROJECT_PREFIX = 'rearm-synthetic-'

WHAT_TO_DO = {
    'STATE_SKIPPED': 'Left out because of its violation state (option --skip-state).',
    'LIMITED_TO_PROJECTS': 'It judged only the projects named. If none of them is a ReARM project, nothing changes '
                           'for ReARM. If one is, decide whether the rule shall hold for all packages and add the '
                           'licenses named below by hand.',
    'LIMITED_TO_TAGS': 'It judged only projects with these tags. ReARM creates its projects without tags, so it judged '
                       'them only if somebody tagged them by hand. Decide as for a policy limited to projects.',
    'EXCEPT_TAGS': 'It judged every project without these tags. ReARM creates its projects without tags, so it judged '
                   'them, and it is read as a policy without this limit. If somebody gave a ReARM project one of these '
                   'tags by hand, it did not judge that project unless it names it; the list does.',
    'ONLY_LATEST_VERSION': 'It judged only the latest version of a project. ReARM does not mark its projects as the '
                           'latest version, so it judged them only if somebody marked them by hand. Decide as for a '
                           'policy limited to projects.',
    'NO_CONDITION': 'It has no condition and reported nothing.',
    'OTHER_SUBJECT': 'It has conditions that are not about licenses. A license list cannot hold them: what they '
                     'reported is no longer reported. In ReARM Pro a package rule can report packages by name, '
                     'version or known vulnerabilities.',
    'LICENSE_EXPRESSION': 'It has a license rule written as an expression. A license list cannot hold it, and this '
                          'script does not know which licenses it means. Add them by hand. In ReARM Pro a package rule '
                          'of the type License can hold the expression, if it uses only what package rules allow.',
    'NOT_UNDERSTOOD': 'This script does not know a part of the policy, named above. Look at the policy in '
                      'Dependency-Track and decide by hand.',
    'OPERATOR_WITHOUT_EFFECT': 'A license condition uses an operator Dependency-Track does not evaluate for licenses; '
                               'that condition was never met.',
    'UNRESOLVED_LICENSE_RULE': 'It is about components without a recognized license ("unresolved"). A ReARM list '
                               'reports those only together with every license that is not on the list ("Report them '
                               'as violations"), not on their own. For a rule with the value "unresolved", '
                               'Dependency-Track 5 counts a license text it does not know as a license; version 4 '
                               'counts it as none.',
    'VALUE_NOT_FOUND': 'Export again. If a license group is still missing, it was deleted in Dependency-Track. With IS '
                       'that condition was never met. With IS_NOT it was met by every component in Dependency-Track 5, '
                       'and by none in version 4.',
    'NEVER_REPORTS': 'Its conditions leave no component that it would report.',
    'WOULD_REPORT_EVERY_COMPONENT': 'It reports every component (an allowed side without any license). ReARM refuses '
                                    'such a list. Decide which licenses are allowed and add them by hand.',
    'LICENSE_NOT_EXPRESSIBLE': 'One of its licenses has a name ReARM does not accept (empty, longer than 255 '
                               'characters, or with control characters). Nothing of the policy is taken; rename the '
                               'license and export again, or add the others by hand.',
    'ALLOW_LISTS_LEAVE_NOTHING': 'The allowed sides of the policies read have no license in common, so together they '
                                 'report every component, and ReARM refuses such a list. The allowed side of this '
                                 'policy is not taken; decide the allowed side by hand.',
}


def printable(value):
    """Text from the export as it can be shown on a terminal."""
    return ''.join(c if c.isprintable() else '?' for c in str(value))[:MAX_NAME]


def one_line(value):
    """A whole expression on one line of the report."""
    return ''.join(c if c.isprintable() else ' ' for c in str(value)).strip()


def clean_name(s):
    """A license name as ReARM accepts it, or None."""
    if not isinstance(s, str):
        return None
    s = s.strip()
    if not s or len(s) > MAX_NAME:
        return None
    if any(unicodedata.category(c) in ('Cc', 'Cf', 'Zl', 'Zp', 'Co', 'Cs', 'Cn') for c in s):
        return None
    return s


def entry_of(lic):
    """(kind, value) for one Dependency-Track license, or None when ReARM cannot hold it."""
    if lic.get('isCustomLicense') or not lic.get('licenseId'):
        name = clean_name(lic.get('name'))
        return ('NAME', name) if name else None
    lid = clean_name(lic.get('licenseId'))
    return ('SPDX', lid) if lid else None


def load(files):
    out = []
    for name in files:
        try:
            with open(name, encoding='utf-8') as f:
                data = json.load(f)
        except ValueError:
            sys.exit('%s: this is not JSON. Export again.' % name)
        if not isinstance(data, list) or not all(isinstance(x, dict) for x in data):
            sys.exit('%s: expected a JSON list, as the Dependency-Track API answers. Is this an error answer?' % name)
        out.extend(data)
    return out


def check_export(policies, groups, licenses):
    """Stops when the files cannot be a whole export."""
    looks_like = (('policies', '--policies', policies, lambda x: 'operator' in x or 'policyConditions' in x),
                  ('license groups', '--license-groups', groups,
                   lambda x: not any(k in x for k in ('operator', 'policyConditions', 'licenseId', 'isCustomLicense'))),
                  ('licenses', '--licenses', licenses, lambda x: 'licenseId' in x or 'isCustomLicense' in x))
    for kind, option, rows, fits in looks_like:
        for row in rows:
            if not fits(row):
                sys.exit('%s in the files of %s is not one of the %s that Dependency-Track exports. Were the files given '
                         'in another order?' % (json.dumps(row.get('name')), option, kind))
    for kind, rows in (('policy', policies), ('license group', groups)):
        seen = set()
        for row in rows:
            uuid = row.get('uuid')
            if not uuid:
                sys.exit('The %s %s has no uuid. Export again.' % (kind, json.dumps(row.get('name'))))
            if uuid in seen:
                sys.exit('The %s %s (%s) is in the files twice. A page was probably fetched twice, and then another '
                         'one is missing. Export again.' % (kind, json.dumps(row.get('name')), printable(uuid)))
            seen.add(uuid)
    where = [('The license list', licenses)]
    where += [('The license group %s' % json.dumps(g.get('name')), g.get('licenses') or []) for g in groups]
    for name, rows in where:
        for lic in rows:
            if not lic.get('uuid'):
                sys.exit('%s has a license without a uuid (%s). Export again.' % (name, json.dumps(lic.get('name'))))


class Reported:
    """The components a rule reports, by license: some licenses, or every license but some (every_but), and whether
    components without a recognized license are among them. ids are uuids of licenses."""
    __slots__ = ('every_but', 'ids', 'unrecognized')

    def __init__(self, every_but=False, ids=frozenset(), unrecognized=False):
        self.every_but, self.ids, self.unrecognized = every_but, frozenset(ids), unrecognized

    def but_not(self, other):
        return self.intersection(Reported(not other.every_but, other.ids, not other.unrecognized))

    def union(self, other):
        a, b, unrecognized = self, other, self.unrecognized or other.unrecognized
        if a.every_but and b.every_but:
            return Reported(True, a.ids & b.ids, unrecognized)
        if a.every_but:
            return Reported(True, a.ids - b.ids, unrecognized)
        if b.every_but:
            return Reported(True, b.ids - a.ids, unrecognized)
        return Reported(False, a.ids | b.ids, unrecognized)

    def intersection(self, other):
        a, b, unrecognized = self, other, self.unrecognized and other.unrecognized
        if a.every_but and b.every_but:
            return Reported(True, a.ids | b.ids, unrecognized)
        if a.every_but:
            return Reported(False, b.ids - a.ids, unrecognized)
        if b.every_but:
            return Reported(False, a.ids - b.ids, unrecognized)
        return Reported(False, a.ids & b.ids, unrecognized)

    def nothing(self):
        return not self.every_but and not self.ids and not self.unrecognized


NOBODY = Reported()
UNRECOGNIZED = Reported(unrecognized=True)
EVERYBODY = Reported(True, (), True)


class Reading:
    """What one policy reported by license, and what the finished list does not report of it."""

    def __init__(self, policy):
        self.uuid = policy.get('uuid')
        self.name = clean_name(policy.get('name')) or '(unnamed)'
        self.operator = printable(policy.get('operator'))
        self.state = printable(policy.get('violationState'))
        self.reasons = []
        self.reported = NOBODY          # by license; the most it can have reported, if a part is not decided
        self.at_most = False            # whether it can have reported less than that
        self.expressions = []           # license rules written as an expression
        self.unknown = []               # what the script does not know in it
        self.uses_unresolved = False
        self.denied = frozenset()       # what of it goes on the list
        self.allowed = None             # the licenses of its allowed side, when it has one that can go on the list
        self.lost = NOBODY              # by license, and not on the finished list
        self.only_when = []             # limits under which it reported at all
        self.subjects = []              # of conditions that are not about licenses
        self.missing = []               # values of license conditions that are not in the export
        self.empty_groups = set()       # license groups it names that have no license in the export
        self.projects = None            # (number, whether a project of ReARM is among them)
        self.on_list_anyway = False     # not taken as a whole, and the finished list reports it all the same

    def is_taken(self):
        return bool(self.denied) or self.allowed is not None

    def outcome(self):
        if not self.is_taken():
            return 'NOT_DECIDED' if self.is_undecided() else 'NOT_TAKEN'
        return 'PARTLY_TAKEN' if self.is_lost() or self.subjects or self.is_undecided() else 'TAKEN'

    def is_undecided(self):
        return bool(self.missing or self.unknown)

    def is_lost(self):
        return bool(self.expressions) or not self.lost.nothing()


def unknown_fields(row, known):
    """Fields that this script does not know and that are set."""
    return ['the field %s' % printable(k) for k in sorted(row) if k not in known and row[k] not in (None, False, '', [], {})]


def unknown_in_condition(c):
    """What the script does not know in a condition, as texts for the report."""
    subject, op, kind = c.get('subject'), c.get('operator'), c.get('violationType')
    out = unknown_fields(c, CONDITION_FIELDS)
    if subject == 'EXPRESSION':
        if kind not in ('LICENSE', 'SECURITY', 'OPERATIONAL'):
            out.append('the violation type %s of an expression' % printable(kind))
    elif subject in LICENSE_SUBJECTS:
        if op not in ('IS', 'IS_NOT') + OPERATORS_WITHOUT_EFFECT:
            out.append('the operator %s of a %s condition' % (printable(op), subject))
        if kind not in (None, 'LICENSE'):
            out.append('the violation type %s of a %s condition' % (printable(kind), subject))
    elif subject not in OTHER_SUBJECTS:
        out.append('the subject %s' % printable(subject))
    elif kind == 'LICENSE':
        out.append('the violation type LICENSE of a %s condition' % subject)
    return out


def all_of(expressions):
    return expressions[0] if len(expressions) == 1 else ' && '.join('(%s)' % e for e in expressions)


def read_limits(r, policy):
    """The reasons why the policy did not judge every component of ReARM. Projects and tags are joined by "or"."""
    limits, where = [], []
    projects, tags = policy.get('projects') or [], policy.get('tags') or []
    if tags and policy.get('invertTagMatch'):
        # Also with projects beside it: it judged those and every project without the tags.
        r.reasons.append('EXCEPT_TAGS')
    else:
        if projects:
            limits.append('LIMITED_TO_PROJECTS')
            names = [str(p.get('name', '')) for p in projects]
            r.projects = (len(names), any(n.startswith(REARM_PROJECT_PREFIX) for n in names),
                          bool(policy.get('includeChildren')))
            where.append('the component is in one of its projects' + (' or below them' if r.projects[2] else ''))
        if tags:
            limits.append('LIMITED_TO_TAGS')
            where.append('the project has one of its tags')
    if where:
        r.only_when.append(' or '.join(where) if len(where) == 1 else 'either ' + ' or '.join(where))
    if policy.get('onlyLatestProjectVersion'):
        limits.append('ONLY_LATEST_VERSION')
        r.only_when.append('the project version is the latest')
    return limits


def read_policy(policy, by_uuid, group_by_uuid, skip_states):
    """The part of the conversion that looks at one policy alone."""
    r = Reading(policy)
    r.unknown = unknown_fields(policy, POLICY_FIELDS)
    if policy.get('operator') not in ('ANY', 'ALL'):
        r.unknown.append('the operator %s' % r.operator)
    if policy.get('violationState') not in ('INFO', 'WARN', 'FAIL'):
        r.unknown.append('the violation state %s' % r.state)
    limits = ['NOT_UNDERSTOOD'] if r.unknown else []
    conditions = policy.get('policyConditions') or []
    if not conditions:
        r.reasons = limits + ['NO_CONDITION']
        return r
    is_any = policy.get('operator') != 'ALL'
    # For each license condition: who met it for certain, and who can have met it at most.
    certain, at_most, denied_side, notes = [], [], frozenset(), set()
    expressions, not_read = [], []
    for c in conditions:
        subject, op, value = c.get('subject'), c.get('operator'), c.get('value')
        unknown = unknown_in_condition(c)
        if unknown:
            r.unknown += unknown
            notes.add('NOT_UNDERSTOOD')
            if subject in LICENSE_SUBJECTS:
                certain.append(NOBODY)
                at_most.append(EVERYBODY)
            else:
                not_read.append(printable(subject))
            continue
        if subject == 'EXPRESSION' and c.get('violationType') == 'LICENSE':
            expressions.append(one_line(value))
            notes.add('LICENSE_EXPRESSION')
            continue
        if subject not in LICENSE_SUBJECTS:
            r.subjects.append(subject if subject != 'EXPRESSION' else 'EXPRESSION of the type %s' % c['violationType'])
            continue
        if op not in ('IS', 'IS_NOT'):
            notes.add('OPERATOR_WITHOUT_EFFECT')
            certain.append(NOBODY)
            at_most.append(NOBODY)
            continue
        if subject == 'LICENSE' and value == 'unresolved':
            r.uses_unresolved = True
            certain.append(UNRECOGNIZED if op == 'IS' else Reported(True))
            at_most.append(certain[-1])
            continue
        if subject == 'LICENSE':
            members = [value] if value in by_uuid else None
        elif value in group_by_uuid:
            members = [lic['uuid'] for lic in group_by_uuid[value].get('licenses') or []]
            if not members:
                r.empty_groups.add(value)
        else:
            members = None
        if members is None:
            notes.add('VALUE_NOT_FOUND')
            r.missing.append(printable(value))
            # Version 4 skips the condition; for version 5 a group that is gone is one without a license.
            certain.append(NOBODY)
            at_most.append(EVERYBODY if op == 'IS_NOT' else NOBODY)
            continue
        certain.append(Reported(False, members) if op == 'IS' else Reported(True, members, True))
        at_most.append(certain[-1])
        if op == 'IS':
            denied_side |= frozenset(members)
    r.subjects = sorted(set(r.subjects))
    r.unknown = sorted(set(r.unknown))
    others = ['OTHER_SUBJECT'] if r.subjects else []
    notes = sorted(notes - set(limits))

    limits = (['STATE_SKIPPED'] if policy.get('violationState') in skip_states else []) + limits
    beside = r.subjects + sorted(set(not_read))
    if beside and not is_any:
        r.only_when.append('its other conditions (%s) are met too' % ', '.join(beside))
    if expressions and certain and not is_any:
        r.only_when.append('this expression is true too: ' + all_of(expressions))
    limits += read_limits(r, policy)
    said = r.reasons                                    # what read_limits says of a policy that can be taken

    if not certain:                                     # no license condition that can be read
        r.reasons = limits + said + others + notes
        r.expressions = [all_of(expressions)] if expressions and not is_any else expressions
        return r
    x, most = certain[0], at_most[0]
    for a, b in zip(certain[1:], at_most[1:]):
        x, most = (x.union(a), most.union(b)) if is_any else (x.intersection(a), most.intersection(b))
    r.reported = r.lost = most
    r.at_most = any(a is not b for a, b in zip(certain, at_most))
    r.expressions = expressions if is_any else []       # with ALL they are a limit of the license conditions
    if most.nothing():
        if not is_any:
            others, notes = [], [n for n in notes if n != 'LICENSE_EXPRESSION']
        r.reasons = limits + said + (others + notes or ['NEVER_REPORTS'])
    elif limits or ((beside or expressions) and not is_any) or x.nothing():     # the list has no such limit
        r.reasons = limits + said + others + notes
    elif any(entry_of(by_uuid[u]) is None for u in x.ids | (denied_side if is_any else frozenset())):
        r.reasons = ['LICENSE_NOT_EXPRESSIBLE'] + said + others + notes
    elif x.every_but and not x.unrecognized:            # every license but some, yet not those without one
        r.reasons = ['UNRESOLVED_LICENSE_RULE'] + said + others + notes
    elif x.every_but and not x.ids:
        r.reasons = ['WOULD_REPORT_EVERY_COMPONENT'] + said + others + notes
    else:
        r.reasons = (['UNRESOLVED_LICENSE_RULE'] if not x.every_but and x.unrecognized else []) + said + others + notes
        r.denied = (denied_side if is_any else frozenset()) if x.every_but else x.ids
        r.allowed = x.ids if x.every_but else None
    return r


def licenses_by_uuid(groups, licenses):
    by_uuid = {lic['uuid']: lic for g in groups for lic in g.get('licenses') or []}
    by_uuid.update((lic['uuid'], lic) for lic in licenses)
    return by_uuid


def convert(policies, groups, licenses, skip_states=()):
    """Returns (list, readings, custom). list: {'unlistedLicenses', 'entries'}, as ReARM reads it. readings: one
    Reading for each policy. custom: (name, id, disposition) of custom licenses that are on the list by their name."""
    by_uuid = licenses_by_uuid(groups, licenses)
    group_by_uuid = {g['uuid']: g for g in groups}
    readings = [read_policy(p, by_uuid, group_by_uuid, skip_states) for p in policies]

    denied = frozenset().union(*[r.denied for r in readings])
    allowed_sides = [r.allowed for r in readings if r.allowed is not None]
    allowed = (frozenset.intersection(*allowed_sides) - denied) if allowed_sides else frozenset()
    if allowed_sides and not allowed:
        for r in readings:
            if r.allowed is not None:
                r.allowed = None
                r.reasons.insert(0, 'ALLOW_LISTS_LEAVE_NOTHING')
    on_list = Reported(False, denied)
    if allowed:
        on_list = on_list.union(Reported(True, allowed, True))
    for r in readings:
        # Compared with the finished list: what another policy put on it is not lost.
        r.lost = r.reported.but_not(on_list)
        r.on_list_anyway = not r.is_lost() and not r.reported.but_not(taken_alone(r)).nothing()
        if r.uses_unresolved and not r.lost.nothing() and 'UNRESOLVED_LICENSE_RULE' not in r.reasons:
            r.reasons.append('UNRESOLVED_LICENSE_RULE')

    entries = []
    for disposition, side in (('DENIED', denied), ('ALLOWED', allowed)):
        entries += [{'kind': kind, 'value': value, 'disposition': disposition}
                    for kind, value in sorted({entry_of(by_uuid[u]) for u in side})]
    custom = sorted({(by_uuid[u]['name'], by_uuid[u]['licenseId'], disposition)
                     for disposition, side in (('Denied', denied), ('Allowed', allowed)) for u in side
                     if entry_of(by_uuid[u])[0] == 'NAME' and by_uuid[u].get('licenseId')})
    return {'unlistedLicenses': 'FLAG' if allowed else 'IGNORE', 'entries': entries}, readings, custom


def taken_alone(r):
    """What the part of the policy that goes on the list reports."""
    denied = Reported(False, r.denied)
    return denied if r.allowed is None else denied.union(Reported(True, r.allowed, True))


def limits_of(r):
    return '; only when ' + ' and '.join(r.only_when) if r.only_when else ''


def describe(r, label):
    """What a policy reported by license and the list does not, in one sentence. Of a policy that reported every license
    but some, those that the list denies are named apart, so that they do not read as allowed."""
    lost = r.lost
    already = lost.ids - r.reported.ids if lost.every_but else frozenset()
    names = ', '.join(sorted(label(u) for u in lost.ids - already))
    if lost.every_but:
        s = ('every license except ' + names) if names else 'every recognized license'
        s += (', and' if lost.unrecognized else ', but not') + ' components without a recognized license'
    else:
        s = ' and '.join(([names] if names else [])
                         + (['components without a recognized license'] if lost.unrecognized else []))
    s += limits_of(r)
    if r.at_most:
        s += '; this is the most it can have reported, because a part of it is not decided'
    if already:
        s += '. Of these the list already reports ' + ', '.join(sorted(label(u) for u in already))
    return s


def report_of(readings, custom, empty_groups, label):
    """The lines about the policies."""
    def count(outcome):
        return sum(1 for r in readings if r.outcome() == outcome)
    lines = ['Policies read: %d. Taken into the list: %d. Partly taken: %d. Not taken: %d. Not decided: %d.' % (
        len(readings), count('TAKEN'), count('PARTLY_TAKEN'), count('NOT_TAKEN'), count('NOT_DECIDED'))]
    for r in readings:
        said = []
        if r.is_taken():
            said.append('denied %d%s' % (len(r.denied), '' if r.allowed is None else
                                         ', allowed %d (everything else is reported)' % len(r.allowed - r.denied)))
        for reason in r.reasons:
            if reason == 'OTHER_SUBJECT':
                reason += ' (%s)' % ', '.join(r.subjects)
            if reason == 'LIMITED_TO_PROJECTS':
                reason += ' (%d projects%s; a ReARM project among them: %s)' % (
                    r.projects[0], ' and those below them' if r.projects[2] else '', 'yes' if r.projects[1] else 'no')
            said.append(reason)
        lines.append('- %s [%s, %s] %s: %s' % (json.dumps(r.name), r.operator, r.state, r.outcome(), '; '.join(said)))
        if r.missing:
            lines.append('    NOT DECIDED: a condition names a license or license group that is not in the export: %s.'
                         % ', '.join(sorted(set(r.missing))))
        if r.unknown:
            lines.append('    NOT DECIDED: this script does not know %s.' % ', '.join(r.unknown))
        lines += ['    ' + WHAT_TO_DO[reason] for reason in r.reasons]
        if not r.lost.nothing():
            lines.append('    NOT ON THE LIST, reported by this policy before: %s.' % describe(r, label))
        lines += ['    NOT ON THE LIST, reported by this policy before: what this expression matches: %s%s.' % (
            expression, limits_of(r)) for expression in r.expressions]
        if r.on_list_anyway and not r.unknown:
            lines.append('    The finished list reports the same components, because of other policies. Nothing of it is lost.')
        elif r.reported.nothing() and not r.expressions and not r.is_undecided():
            lines.append('    By license it reported nothing.')
    for name in empty_groups:
        lines.append('The license group %s has no license in the export. If it has some in Dependency-Track, the export '
                     'was cut off: export again.' % json.dumps(name))
    return lines + summary_of(readings) + [
        'The custom license %s is on the list by its name. Components that declare its id %s instead are not matched: '
        'add the id by hand as a name entry too, with the disposition %s. License expressions that hold it are not '
        'covered.' % (json.dumps(name), json.dumps(lid), disposition) for name, lid, disposition in custom]


def summary_of(readings):
    lost = sum(1 for r in readings if r.is_lost())
    undecided = sum(1 for r in readings if r.missing)
    unknown = sum(1 for r in readings if r.unknown)
    others = sum(1 for r in readings if r.subjects)
    lines = []
    if not readings:
        lines.append('No policy was read.')
    if lost:
        lines.append('License rules that are NOT on the list: in %d policies. Read their lines above.' % lost)
    if undecided:
        lines.append('NOT DECIDED: %d policies name something that is not in the export. Export again.' % undecided)
    if unknown:
        lines.append('NOT DECIDED: %d policies hold something that this script does not know. Read their lines '
                     'above.' % unknown)
    if readings and not lost and not undecided and not unknown:
        lines.append('Every license rule of the policies read is on the list%s.' % (
            ', if the license groups named as empty really are empty' if any(r.empty_groups for r in readings) else ''))
    if others:
        lines.append('Conditions that are not about licenses are in %d policies; none of them is on the list.' % others)
    return lines


def gnu_id(value):
    """(family, version, whether it says "or later") for a license of which Dependency-Track 5 reads several ids."""
    m = GNU_ID.match(value)
    if not m:
        return None
    return m.group(1).upper(), [int(n) for n in m.group(2).split('.')], (m.group(3) or '').lower() == '-or-later'


def is_read_as(query, entry):
    """Whether the internal Dependency-Track takes the license of a component for this entry of the list."""
    if query.lower() == entry['value'].lower():
        return True
    q, e = gnu_id(query), gnu_id(entry['value'])
    if entry['kind'] != 'SPDX' or not q or not e or q[0] != e[0]:
        return False
    if q[1] == e[1]:
        return True
    if entry['disposition'] == 'DENIED':
        return False
    return (q[2] or q[1] > e[1]) if e[2] else (q[2] and e[1] > q[1])


def verdict(lst, query):
    """What the list says of one SPDX id or license name."""
    if any(w in query.upper().split() for w in ('AND', 'OR', 'WITH')) or '(' in query or query.strip().endswith('+'):
        return 'cannot be judged here: this is an expression, not a single license id or name'
    for disposition, said in (('DENIED', 'reported: it is denied'), ('ALLOWED', 'not reported: it is allowed')):
        hits = [e['value'] for e in lst['entries'] if e['disposition'] == disposition and is_read_as(query, e)]
        if hits:
            same = any(h.lower() == query.lower() for h in hits)
            return said if same else '%s, because it is read as %s' % (said, sorted(hits)[0])
    if lst['unlistedLicenses'] == 'FLAG':
        return 'reported: it is not on the allowed side'
    return 'not reported: it is not on the list'


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__.split('\n')[0])
    ap.add_argument('--policies', nargs='+', required=True, metavar='FILE')
    ap.add_argument('--license-groups', nargs='+', required=True, metavar='FILE')
    ap.add_argument('--licenses', nargs='+', required=True, metavar='FILE')
    ap.add_argument('--skip-state', action='append', default=[], choices=['INFO', 'WARN', 'FAIL'],
                    help='leave out policies of this violation state (ReARM counts every violation alike)')
    ap.add_argument('-o', '--output', default='rearm-license-list.json', metavar='FILE')
    ap.add_argument('--would-report', nargs='+', metavar='LICENSE', default=[],
                    help='after the conversion, say for each SPDX id or license name whether the list reports it')
    a = ap.parse_args(argv)
    policies, groups, licenses = load(a.policies), load(a.license_groups), load(a.licenses)
    check_export(policies, groups, licenses)
    lst, readings, custom = convert(policies, groups, licenses, a.skip_state)

    by_uuid = licenses_by_uuid(groups, licenses)
    lines = report_of(readings, custom, [g.get('name') for g in groups if not g.get('licenses')],
                      lambda u: printable(by_uuid.get(u, {}).get('licenseId') or by_uuid.get(u, {}).get('name') or 'license %s' % u))
    with open(a.output, 'w', encoding='utf-8') as f:
        json.dump(lst, f, indent=1, sort_keys=True)
        f.write('\n')
    denied = sum(1 for e in lst['entries'] if e['disposition'] == 'DENIED')
    lines.append('List written to %s: %d denied, %d allowed. Licenses that are not on the list: %s.' % (
        a.output, denied, len(lst['entries']) - denied,
        'report them as violations' if lst['unlistedLicenses'] == 'FLAG' else 'ignore them'))
    if not lst['entries']:
        lines.append('The list is empty: no policy could be taken.')
    if len(lst['entries']) > MAX_ENTRIES:
        lines.append('WARNING: more than %d entries; ReARM refuses such a list.' % MAX_ENTRIES)
    if any(e['kind'] == 'SPDX' and gnu_id(e['value']) for e in lst['entries']):
        lines.append('The list has licenses of the GNU family. The internal Dependency-Track reads an id without an ending, '
                     'with "-only" and with "-or-later" as the same license, for example GPL-3.0, GPL-3.0-only and '
                     'GPL-3.0-or-later. Version 4 told them apart, so such components can be judged differently. Ask with '
                     '--would-report.')
    lines += ['%s: %s' % (json.dumps(q), verdict(lst, q)) for q in a.would_report]
    print('\n'.join(lines))
    return 0


if __name__ == '__main__':
    sys.exit(main())
