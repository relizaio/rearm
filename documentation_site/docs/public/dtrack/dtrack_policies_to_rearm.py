#!/usr/bin/env python3
"""Turn the license policies exported from a Dependency-Track into a license list for ReARM.

Reads three kinds of JSON files, as the Dependency-Track API answers them:
  --policies        GET /api/v1/policy          (one file per page)
  --license-groups  GET /api/v1/licenseGroup    (one file per page)
  --licenses        GET /api/v1/license/concise (one file)
Writes a list file for the license policy editor of ReARM ("Import from file") and prints a report that names
every policy: what of it is on the list, and what it reported by license that the list does not report.
Nothing is sent anywhere.

How a policy is read (from the source of Dependency-Track 4.13.6: PolicyEngine, LicensePolicyEvaluator and
LicenseGroupPolicyEvaluator): every condition is met or not for a component; operator ANY reports when one
condition is met, ALL when every condition is met. A license condition with IS is met by a license of the
group (or by the license named), with IS_NOT by every other license and by a component without a recognized
license; the value "unresolved" stands for such a component; any other operator is never met.

Python 3.8 or later, standard library only.
"""
import argparse
import json
import sys
import unicodedata

LICENSE_SUBJECTS = ('LICENSE', 'LICENSE_GROUP')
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
    'ONLY_LATEST_VERSION': 'It judged only the latest version of a project. ReARM has no such limit; add the licenses '
                           'named below by hand if the rule shall hold for all packages.',
    'NO_CONDITION': 'It has no condition and reported nothing.',
    'OTHER_SUBJECT': 'It has conditions that are not about licenses. A license list cannot hold them: what they '
                     'reported is no longer reported. In ReARM Pro a package rule can report packages by name, '
                     'version or known vulnerabilities.',
    'OPERATOR_WITHOUT_EFFECT': 'A license condition uses an operator Dependency-Track does not evaluate for licenses; '
                               'that condition was never met.',
    'UNRESOLVED_LICENSE_RULE': 'It is about components without a recognized license ("unresolved"). A ReARM list '
                               'reports those only together with every license that is not on the list ("Report them '
                               'as violations"), not on their own.',
    'VALUE_NOT_FOUND': 'Export again. If it is still missing, it was deleted in Dependency-Track, and that condition '
                       'reported nothing.',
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
        self.operator = policy.get('operator')
        self.state = policy.get('violationState')
        self.reasons = []
        self.reported = NOBODY          # by license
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
            return 'NOT_DECIDED' if self.missing else 'NOT_TAKEN'
        return 'TAKEN' if self.lost.nothing() and not self.subjects and not self.missing else 'PARTLY_TAKEN'


def read_policy(policy, by_uuid, group_by_uuid, skip_states):
    """The part of the conversion that looks at one policy alone."""
    r = Reading(policy)
    conditions = policy.get('policyConditions') or []
    if not conditions:
        r.reasons.append('NO_CONDITION')
        return r
    is_any = policy.get('operator') != 'ALL'
    sets, denied_side, notes = [], frozenset(), set()
    for c in conditions:
        subject, op, value = c.get('subject'), c.get('operator'), c.get('value')
        if subject not in LICENSE_SUBJECTS:
            r.subjects.append(printable(subject))
            continue
        if op not in ('IS', 'IS_NOT'):
            notes.add('OPERATOR_WITHOUT_EFFECT')
            sets.append(NOBODY)
            continue
        if subject == 'LICENSE' and value == 'unresolved':
            sets.append(UNRECOGNIZED if op == 'IS' else Reported(True))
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
            # Dependency-Track skips a group that is gone. A license that is gone is read as "every component" with
            # IS_NOT, which names more rather than less.
            sets.append(EVERYBODY if subject == 'LICENSE' and op == 'IS_NOT' else NOBODY)
        elif op == 'IS':
            sets.append(Reported(False, members))
            denied_side |= frozenset(members)
        else:
            sets.append(Reported(True, members, True))
    r.subjects = sorted(set(r.subjects))
    notes = sorted(notes)
    others = ['OTHER_SUBJECT'] if r.subjects else []

    limits = ['STATE_SKIPPED'] if r.state in skip_states else []
    if r.subjects and not is_any:
        r.only_when.append('its other conditions (%s) are met too' % ', '.join(r.subjects))
    if policy.get('projects'):
        limits.append('LIMITED_TO_PROJECTS')
        names = [str(p.get('name', '')) for p in policy['projects']]
        r.projects = (len(names), any(n.startswith(REARM_PROJECT_PREFIX) for n in names))
        r.only_when.append('the component is in one of its projects')
    if policy.get('tags'):
        limits.append('LIMITED_TO_TAGS')
        r.only_when.append('the project has one of its tags')
    if policy.get('onlyLatestProjectVersion'):
        limits.append('ONLY_LATEST_VERSION')
        r.only_when.append('the project version is the latest')

    if not sets:                                        # no license condition at all
        r.reasons = limits + others
        return r
    x = sets[0]
    for s in sets[1:]:
        x = x.union(s) if is_any else x.intersection(s)
    r.reported = r.lost = x
    if x.nothing():
        r.reasons = limits + ((others if is_any else []) + notes or ['NEVER_REPORTS'])
    elif limits or (others and not is_any):             # the list has no such limit
        r.reasons = limits + others + notes
    elif any(entry_of(by_uuid[u]) is None for u in x.ids | (denied_side if is_any else frozenset())):
        r.reasons = ['LICENSE_NOT_EXPRESSIBLE'] + notes
    elif x.every_but and not x.unrecognized:            # every license but some, yet not those without one
        r.reasons = ['UNRESOLVED_LICENSE_RULE'] + others + notes
    elif x.every_but and not x.ids:
        r.reasons = ['WOULD_REPORT_EVERY_COMPONENT'] + others + notes
    else:
        r.reasons = (['UNRESOLVED_LICENSE_RULE'] if not x.every_but and x.unrecognized else []) + others + notes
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
        r.on_list_anyway = r.lost.nothing() and not r.reported.but_not(taken_alone(r)).nothing()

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
    if r.only_when:
        s += '; only when ' + ' and '.join(r.only_when)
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
                reason += ' (%d projects; a ReARM project among them: %s)' % (r.projects[0], 'yes' if r.projects[1] else 'no')
            said.append(reason)
        lines.append('- %s [%s, %s] %s: %s' % (json.dumps(r.name), r.operator, r.state, r.outcome(), '; '.join(said)))
        if r.missing:
            lines.append('    NOT DECIDED: a condition names a license or license group that is not in the export: %s.'
                         % ', '.join(sorted(set(r.missing))))
        lines += ['    ' + WHAT_TO_DO[reason] for reason in r.reasons]
        if not r.lost.nothing():
            lines.append('    NOT ON THE LIST, reported by this policy before: %s.' % describe(r, label))
        elif r.on_list_anyway:
            lines.append('    The finished list reports the same components, because of other policies. Nothing of it is lost.')
        elif r.reported.nothing() and not r.missing:
            lines.append('    By license it reported nothing.')
    for name in empty_groups:
        lines.append('The license group %s has no license in the export. If it has some in Dependency-Track, the export '
                     'was cut off: export again.' % json.dumps(name))
    return lines + summary_of(readings) + [
        'The custom license %s is on the list by its name. Components that declare its id %s instead are not matched: '
        'add the id by hand as a name entry too, with the disposition %s. License expressions that hold it are not '
        'covered.' % (json.dumps(name), json.dumps(lid), disposition) for name, lid, disposition in custom]


def summary_of(readings):
    lost = sum(1 for r in readings if not r.lost.nothing())
    undecided = sum(1 for r in readings if r.missing)
    others = sum(1 for r in readings if r.subjects)
    lines = []
    if not readings:
        lines.append('No policy was read.')
    if lost:
        lines.append('License rules that are NOT on the list: in %d policies. Read their lines above.' % lost)
    if undecided:
        lines.append('NOT DECIDED: %d policies name something that is not in the export. Export again.' % undecided)
    if readings and not lost and not undecided:
        lines.append('Every license rule of the policies read is on the list%s.' % (
            ', if the license groups named as empty really are empty' if any(r.empty_groups for r in readings) else ''))
    if others:
        lines.append('Conditions that are not about licenses are in %d policies; none of them is on the list.' % others)
    return lines


def verdict(lst, query):
    """What the list says of one SPDX id or license name."""
    if any(w in query.upper().split() for w in ('AND', 'OR', 'WITH')) or '(' in query or query.strip().endswith('+'):
        return 'cannot be judged here: this is an expression, not a single license id or name'
    hit = {e['disposition'] for e in lst['entries'] if e['value'].lower() == query.lower()}
    if 'DENIED' in hit:
        return 'reported: it is denied'
    if hit:
        return 'not reported: it is allowed'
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
    lines += ['%s: %s' % (json.dumps(q), verdict(lst, q)) for q in a.would_report]
    print('\n'.join(lines))
    return 0


if __name__ == '__main__':
    sys.exit(main())
