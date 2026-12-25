#!/usr/bin/env python3
"""Every form in which a values file or a command line can give keycloak.secrets.adminpassword, and
what two charts write into ADMIN_PASSWORD for it: the same bytes, or a stopped render in both.

Usage: keycloak_admin_value_forms.py REFERENCE_CHART CHART

REFERENCE_CHART is a chart in which the value has a fixed default and is written as it is given.
Only the forms in which the value is not set may differ: there CHART keeps the password of the
Secret or generates one. helm template only, no cluster. A form whose flag this helm does not know is
left out. check_keycloak_admin.py calls compare(). Exit 1 on any other difference.
"""
import base64
import os
import re
import subprocess
import sys
import tempfile

LONG = "L0ng-" + "abcdefghij" * 409 + "-end"       # 4099 characters
K = "keycloak.secrets.adminpassword"
STOP_MESSAGE = "must be a string, and Helm read it as"
# (name, kind, text). kind "file": text is what stands after "adminpassword:" in a values file (a whole
# YAML scalar or block; None: the key is not there); kind "args": the helm arguments.
CASES = [
    ("file: key not named", "file", None),
    ("file: plain word  Abcdef-1", "file", " Abcdef-1"),
    ("file: quoted string  \"Abc-123\"", "file", ' "Abc-123"'),
    ("file: empty string  \"\"", "file", ' ""'),
    ("file: no value after the colon", "file", ""),
    ("file: ~", "file", " ~"),
    ("file: null", "file", " null"),
    ("file: integer of 7 digits  1234567", "file", " 1234567"),
    ("file: integer of 8 digits  12345678", "file", " 12345678"),
    ("file: integer of 22 digits", "file", " 1234567890123456789012"),
    ("file: leading zeros  0012345", "file", " 0012345"),
    ("file: leading zeros, not octal  0089", "file", " 0089"),
    ("file: 0o17", "file", " 0o17"),
    ("file: 0x1F", "file", " 0x1F"),
    ("file: 1e5", "file", " 1e5"),
    ("file: float  1234.5678", "file", " 1234.5678"),
    ("file: 1.0", "file", " 1.0"),
    ("file: negative  -42", "file", " -42"),
    ("file: .inf", "file", " .inf"),
    ("file: .nan", "file", " .nan"),
    ("file: true", "file", " true"),
    ("file: false", "file", " false"),
    ("file: yes", "file", " yes"),
    ("file: on", "file", " on"),
    ("file: date-looking  2024-01-01", "file", " 2024-01-01"),
    ("file: quoted number  \"12345678\"", "file", ' "12345678"'),
    ("file: quoted  \"0012345\"", "file", ' "0012345"'),
    ("file: quoted  \"true\"", "file", ' "true"'),
    ("file: quoted  \"null\"", "file", ' "null"'),
    ("file: list  [a, b]", "file", " [a, b]"),
    ("file: map  {a: b}", "file", " {a: b}"),
    ("file: string with a double quote", "file", " 'pa\"ss'"),
    ("file: string with a single quote", "file", ' "pa\'ss"'),
    ("file: string with $ and %", "file", ' "pa$ss%20%s"'),
    ("file: string with a backslash", "file", " 'pa\\ss\\n'"),
    ("file: string  a*", "file", ' "a*"'),
    ("file: string with two spaces inside", "file", ' "a  b"'),
    ("file: string with a leading space", "file", ' " lead"'),
    ("file: string with a trailing space", "file", ' "trail "'),
    ("file: string with a tab", "file", ' "a\\tb"'),
    ("file: string with a newline inside", "file", ' "x\\ny"'),
    ("file: string with a trailing newline", "file", ' "x\\n"'),
    ("file: block scalar (ends with a newline)", "file", " |\n      blockpw"),
    ("file: string of one space", "file", ' " "'),
    ("file: unicode  e-acute, CJK, emoji", "file", ' "p\\u00e9-\\u6f22\\u5b57-\\U0001F511"'),
    ("file: template-looking  {{ .Release.Name }}", "file", ' "{{ .Release.Name }}"'),
    ("file: string with # and : ", "file", ' "a #b: c"'),
    ("file: string that starts with -", "file", ' "-n"'),
    ("file: string of 4099 characters", "file", ' "%s"' % LONG),
    ("--set Abcdef-1", "args", ["--set", K + "=Abcdef-1"]),
    ("--set 1234567", "args", ["--set", K + "=1234567"]),
    ("--set 12345678", "args", ["--set", K + "=12345678"]),
    ("--set integer of 22 digits", "args", ["--set", K + "=1234567890123456789012"]),
    ("--set 0012345", "args", ["--set", K + "=0012345"]),
    ("--set 1e5", "args", ["--set", K + "=1e5"]),
    ("--set 1234.5678", "args", ["--set", K + "=1234.5678"]),
    ("--set true", "args", ["--set", K + "=true"]),
    ("--set null", "args", ["--set", K + "=null"]),
    ("--set (empty)", "args", ["--set", K + "="]),
    ("--set a\\,b", "args", ["--set", K + "=a\\,b"]),
    ("--set-string 1234567", "args", ["--set-string", K + "=1234567"]),
    ("--set-string 0012345", "args", ["--set-string", K + "=0012345"]),
    ("--set-string true", "args", ["--set-string", K + "=true"]),
    ("--set-string (empty)", "args", ["--set-string", K + "="]),
    ("--set-json 1234567", "args", ["--set-json", K + "=1234567"]),
    ("--set-json \"str\"", "args", ["--set-json", K + '="str"']),
    ("--set-json null", "args", ["--set-json", K + "=null"]),
    ("--set-json true", "args", ["--set-json", K + "=true"]),
    ("--set-json [1]", "args", ["--set-json", K + "=[1]"]),
    ("--set-json {\"a\":1}", "args", ["--set-json", K + '={"a":1}']),
    ("--set-literal 1234567", "args", ["--set-literal", K + "=1234567"]),
]

# the forms in which the value is not set
NOT_NAMED = "file: key not named"
NOT_SET = (NOT_NAMED, 'file: empty string  ""', "--set (empty)", "--set-string (empty)", "file: no value after the colon",
           "file: ~", "file: null", "--set null", "--set-json null")


def default_of(chart):
    """The default of the value in a chart's values.yaml."""
    m = re.search(r"(?m)^    adminpassword:[ ]*(\S*)", open(os.path.join(chart, "values.yaml")).read())
    return m.group(1).strip('"') if m else ""


def render(chart, mode, kind, text, default, tmp):
    """What the key holds: its bytes, <default>, <random>, or STOP; None when helm does not know the flag."""
    argv = ["helm", "template", "rel", chart, "-n", "ns"]
    if kind == "file":
        path = os.path.join(tmp, "form.yaml")
        with open(path, "w") as f:
            f.write("projectHost: rearm.example.test\n")
            if text is not None:
                f.write("keycloak:\n  secrets:\n    adminpassword:%s\n" % text)
        argv += ["-f", path]
    else:
        argv += text
    if mode == "sealed":
        argv += ["--set", "keycloak.create_secret_in_chart=sealed", "--set-string", "keycloak.secrets.pgpassword=AgBpg"]
    p = subprocess.run(argv, env=dict(os.environ, KUBECONFIG=os.path.join(tmp, "none")), capture_output=True)
    out, err = p.stdout.decode("utf-8", "replace"), p.stderr.decode("utf-8", "replace")
    if p.returncode:
        if "unknown flag" in err:
            return None
        # only an error about the value counts as a stop; any other one is shown and never equals a stop
        known = STOP_MESSAGE in err or "b64enc" in err or "Inf" in err or "NaN" in err or "unsupported value" in err
        return "STOP" if known else "ERROR " + " ".join(err.split())[-160:]
    want = "Secret" if mode == "regular" else "SealedSecret"
    for doc in out.split("\n---"):
        if re.search(r"(?m)^kind: %s$" % want, doc) and re.search(r"(?m)^  name: rel-keycloak$", doc):
            raw = re.search(r"(?m)^\s+ADMIN_PASSWORD:[ ]?(.*)$", doc).group(1)
            if mode == "sealed":
                return "<default>" if raw.strip('"') == default else "text " + raw
            value = base64.b64decode(raw.strip('"'))
            if value.decode("utf-8", "replace") == default:
                return "<default>"
            return "<random>" if re.fullmatch(rb"[A-Za-z0-9]{32}", value) else "bytes " + ascii(value)
    return "ERROR no such document"


def compare(reference, chart):
    """(forms compared, [differences that are not allowed], [allowed differences])"""
    default = default_of(reference)
    count, bad, allowed = 0, [], []
    with tempfile.TemporaryDirectory(prefix="value-forms-") as tmp:
        for mode in ("regular", "sealed"):
            for name, kind, text in CASES:
                before = render(reference, mode, kind, text, default, tmp)
                if before is None:
                    continue
                after = render(chart, mode, kind, text, default, tmp)
                count += 1
                not_set = name in NOT_SET if mode == "regular" else name == NOT_NAMED
                expected = ("<random>" if mode == "regular" else 'text ""') if not_set else before
                line = "%s, %s: %s, before %s" % (mode, name, after, before)
                if after != expected or before.startswith("ERROR"):
                    bad.append(line)
                elif after != before:
                    allowed.append(line)
    return count, bad, allowed


if __name__ == "__main__":
    total, wrong, other = compare(*sys.argv[1:3])
    print("%d forms compared, %d differ because the value is not set, %d differ otherwise" % (total, len(other), len(wrong)))
    print("\n".join(["not set: " + x for x in other] + ["WRONG: " + x for x in wrong]))
    sys.exit(1 if wrong else 0)
