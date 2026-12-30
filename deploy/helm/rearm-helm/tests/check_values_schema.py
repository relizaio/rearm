#!/usr/bin/env python3
"""Checks values.schema.json against values.yaml.

Usage: check_values_schema.py [CHART_DIR]   (default: the chart this file is in)

The schema is permissive on purpose, because Helm enforces it on every install and upgrade. This
requires: every key of values.yaml is in the schema and the reverse; the schema has none of the
keywords that refuse unknown or missing keys or fix the allowed values; and where a value has a
type, the type also accepts null, for a number or a boolean a string, and for a section or a list
false and the empty string (maxLength 0 keeps other text out). Prints OK or the failures; exit 1 on
any failure. Needs PyYAML.
"""
import json
import os
import sys

import yaml

chart = sys.argv[1] if len(sys.argv) > 1 else os.path.join(os.path.dirname(os.path.abspath(__file__)), '..')
values = yaml.safe_load(open(os.path.join(chart, 'values.yaml')))
schema = json.load(open(os.path.join(chart, 'values.schema.json')))
STRICT = {'required', 'additionalProperties', 'enum', 'const', 'pattern', 'minimum', 'maximum', 'format',
          'minLength', 'minItems', 'minProperties', 'patternProperties', 'propertyNames'}
failures = []


def json_type(value):
    if isinstance(value, bool):
        return 'boolean'
    if isinstance(value, (int, float)):
        return 'number'
    return {dict: 'object', list: 'array', str: 'string', type(None): 'null'}[type(value)]


def check(value, node, path):
    for word in sorted(STRICT & set(node)):
        failures.append(f'{path or "(root)"}: "{word}" would refuse values the chart accepts today')
    types = node.get('type')
    if path and types is not None:
        needed = {json_type(value), 'null'}
        if needed & {'number', 'boolean'}:
            needed.add('string')
        if needed & {'object', 'array'}:
            needed |= {'boolean', 'string'}
        for missing in sorted(needed - set(types if isinstance(types, list) else [types])):
            failures.append(f'{path}: the type does not accept {missing}')
    if not isinstance(value, dict) or not value:
        return
    properties = node.get('properties', {})
    for key in sorted(set(value) | set(properties)):
        where = f'{path}.{key}' if path else key
        if key not in properties:
            failures.append(f'{where}: in values.yaml and not in values.schema.json')
        elif key not in value:
            failures.append(f'{where}: in values.schema.json and not in values.yaml')
        else:
            check(value[key], properties[key], where)


check(values, schema, '')
for failure in failures:
    print('FAIL', failure)
if failures:
    sys.exit(1)
print('OK')
