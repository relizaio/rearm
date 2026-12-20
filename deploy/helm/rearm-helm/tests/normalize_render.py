#!/usr/bin/env python3
"""IDT-2: normalizes helm template output for a before/after comparison.

Usage: helm template ... | normalize_render.py [FILE] > normalized.yaml

Two renders of the same chart differ in values generated per render. This
replaces the VALUE of exactly these keys with the fixed string NORMALIZED
and leaves everything else as rendered (each line, its key, indentation,
comments and order), so a real change next to one of them still shows:

- systemSecret: under data of a Secret;
- token: under data or stringData of a Secret whose name ends in
  -rebom-tea-caller;
- every checksum/rebom-tea-caller: annotation;
- every helm.sh/chart: label (the chart version, which CI bumps).

It works line by line on the documents helm prints (separated by ---), not
by re-serializing the YAML. Needs nothing but Python 3.
"""
import re
import sys

src = open(sys.argv[1]) if len(sys.argv) > 1 else sys.stdin
text = src.read()

KIND = re.compile(r'^kind:\s*(\S+)\s*$')
NAME = re.compile(r'^  name:\s*(\S+)\s*$')
SECTION = re.compile(r'^(data|stringData):\s*$')
TOP = re.compile(r'^\S')


def value_re(key):
    return re.compile(r'^(\s+%s:)(\s*).*$' % re.escape(key))


SYSTEM_SECRET = value_re('systemSecret')
TOKEN = value_re('token')
CHECKSUM = value_re('checksum/rebom-tea-caller')
CHART = value_re('helm.sh/chart')


def replace(m):
    return m.group(1) + ' NORMALIZED'


def normalize(doc):
    lines = doc.split('\n')
    kind, name = None, None
    in_meta = False
    for ln in lines:
        m = KIND.match(ln)
        if m:
            kind = m.group(1)
        if ln.startswith('metadata:'):
            in_meta = True
            continue
        if in_meta:
            m = NAME.match(ln)
            if m and name is None:
                name = m.group(1).strip('"\'')
            if TOP.match(ln):
                in_meta = False
    out = []
    section = None
    for ln in lines:
        if TOP.match(ln):
            m = SECTION.match(ln)
            section = m.group(1) if m else None
        if CHART.match(ln) or CHECKSUM.match(ln):
            ln = CHART.sub(replace, ln) if CHART.match(ln) else CHECKSUM.sub(replace, ln)
        elif kind == 'Secret' and section == 'data' and SYSTEM_SECRET.match(ln):
            ln = SYSTEM_SECRET.sub(replace, ln)
        elif kind == 'Secret' and section in ('data', 'stringData') and name and name.endswith('-rebom-tea-caller') \
                and TOKEN.match(ln):
            ln = TOKEN.sub(replace, ln)
        out.append(ln)
    return '\n'.join(out)


parts = re.split(r'(^---[^\n]*$)', text, flags=re.M)
sys.stdout.write(''.join(p if re.match(r'^---', p) else normalize(p) for p in parts))
