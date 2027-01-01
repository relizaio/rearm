#!/usr/bin/env python3
"""Plays installations, upgrades and rollbacks of the chart and checks the encryption pair of the backend.

helm runs against the stand-in API server of fake_kube_api.py on 127.0.0.1, with a KUBECONFIG of its own:
no cluster is contacted. The rows cover how the chart decides about the Secret <release>-backend-encryption,
its notes, and the way out of every stop. The commands of README.md, "Encryption password of the backend",
are taken out of that file and run in bash as they stand, with kubectl_stub.py as kubectl; a changed command
is a changed test. Run it after a change of the template or of a block of that section.

The former pair is read from the chart. No value of a pair is printed, only its kind, and a row checks that
helm prints none either. "The last release", from before the Secret, is a copy of the chart without the parts
that make it: see last_release().

Usage: check_backend_encryption.py [CHART_DIR]   (default: the chart this file is in)
Needs helm in the PATH, 3.10 or later or 4.x, bash, base64, openssl, awk, sed and PyYAML; about four minutes.
With KUBECTL=<the real program> that one makes the calls of the README, but for those that need a controller.
Before 3.13 helm has no --dry-run=server, and that row is left out. Prints one line per row; exit 1 when one
is wrong. former_pair_files.txt lists the files of the repository that may hold the former password.
"""
import atexit
import base64
import copy
import json
import os
import pathlib
import re
import shlex
import shutil
import subprocess
import sys
import tempfile
import urllib.error
import urllib.request

sys.dont_write_bytecode = True
import fake_kube_api  # noqa: E402
import yaml  # noqa: E402

HERE = pathlib.Path(__file__).resolve().parent
CHART = pathlib.Path(sys.argv[1]).resolve() if len(sys.argv) > 1 else HERE.parent
FORMER = re.search(r'dict "pass" "([^"]+)" "salt" "([^"]+)"', (CHART / "templates/_backend-encryption.tpl").read_text()).groups()
# Dummies. OWN: a pair the administrator made. HAND: set on the Deployment. EARLIER: of another installation.
OWN, EARLIER = ("dummyOwnPass", "0123abcd4567"), ("dummyEarlierPass", "00ff00ee00dd")
HAND = {"RELIZAPROP_PASS": "dummy \"Hand\" $Pass='1'\\", "RELIZAPROP_SALT": "55aa55aa55aa", "RELIZAPROP_PASS_OLD": "dummyHandOldPass",
        "RELIZAPROP_SALT_OLD": "66bb66bb66bb"}
HELM = tuple(int(x) for x in subprocess.run(["helm", "version", "--short"], capture_output=True, text=True,
                                             env={"PATH": os.environ["PATH"], "HOME": "/nonexistent"}).stdout[1:].split(".")[:2])
ROLL_BACK = "--rollback-on-failure" if HELM >= (4, 0) else "--atomic"
DRY_RUN = "--dry-run=client" if HELM >= (3, 13) else "--dry-run"
# Helm 3 sends nothing for an object that did not change, so the upgrades that shall fail at the
# database change its StatefulSet.
TOUCH = ("--set", "postgresql.primary.podAnnotations.test=touched")
KEYS = ("encryption-pass", "encryption-salt", "encryption-pass-old", "encryption-salt-old")
NAMES = ("RELIZAPROP_PASS", "RELIZAPROP_SALT", "RELIZAPROP_PASS_OLD", "RELIZAPROP_SALT_OLD")

DENY, FAIL = set(), set()
get_, patch_, body_ = fake_kube_api.H.do_GET, fake_kube_api.H.do_PATCH, fake_kube_api.H.body


class Refused(Exception):
    pass


def do_get(self):
    path = self.path.split("?")[0].rstrip("/")
    if any(re.search(p, path) for p in DENY):
        return self.status(403, "Forbidden", "%s is forbidden" % path)
    return get_(self)


def do_patch(self):
    if any(re.search(p, self.path) for p in FAIL):
        self.body()
        return self.status(422, "Invalid", "refused by the test")
    try:
        return patch_(self)
    except Refused as e:
        return self.status(422, "Invalid", str(e))


def containers(obj):
    return ((((obj or {}).get("spec") or {}).get("template") or {}).get("spec") or {}).get("containers") or []


def check_env(obj):
    """Kubernetes refuses a variable with a value and a reference, or with two references (validation.go)."""
    for c in containers(obj):
        for e in c.get("env") or []:
            if e.get("value") and e.get("valueFrom"):
                raise Refused("%s: valueFrom may not be specified when value is not empty" % e["name"])
            if len(e.get("valueFrom") or {}) > 1:
                raise Refused("%s: valueFrom may not have more than one field specified at a time" % e["name"])
    return obj


def body(self):
    """The stand-in replaces an object at a server-side apply. Kubernetes leaves a value, or another kind
    of reference, that another field manager set, as kubectl set env does: so it stays here for the four
    variables. It knows no owners, so it never answers with a conflict."""
    obj = body_(self)
    if "apply-patch" in self.headers.get("Content-Type", ""):
        live = {(c["name"], e["name"]): e for c in containers(fake_kube_api.STORE.get(self.route()[0])) for e in c.get("env") or []}
        for c in containers(obj):
            for e in c.get("env") or []:
                was = live.get((c["name"], e["name"]), {})
                if e["name"] in NAMES and was.get("value"):
                    e.setdefault("value", was["value"])
                for kind, ref in (was.get("valueFrom") or {}).items() if e["name"] in NAMES else ():
                    if kind != "secretKeyRef":
                        e.setdefault("valueFrom", {})[kind] = ref
        check_env(obj)
    return obj


def reslist(gv, items):
    """Discovery with the short name that kubectl looks for."""
    out = reslist_(gv, items)
    for r in out["resources"]:
        if r["name"] == "deployments":
            r["shortNames"] = ["deploy"]
    return out


reslist_, fake_kube_api.reslist = fake_kube_api.reslist, reslist
fake_kube_api.H.do_GET, fake_kube_api.H.do_PATCH, fake_kube_api.H.body = do_get, do_patch, body

# Helm 3 sends a strategic merge patch, in which these lists are merged by a key. The stand-in
# replaces a list, as Helm 4 (server-side apply) needs it.
MERGE_KEY = {"containers": "name", "initContainers": "name", "env": "name", "volumes": "name", "volumeMounts": "mountPath"}


def merge(dst, patch):
    for k, v in patch.items():
        if k in MERGE_KEY and isinstance(v, list) and isinstance(dst.get(k), list):
            key = MERGE_KEY[k]
            items = {x[key]: x for x in dst[k]}
            for item in v:
                if item.get("$patch") == "delete":
                    items.pop(item[key], None)
                elif item[key] in items:
                    merge(items[item[key]], item)
                else:
                    items[item[key]] = fake_kube_api.strip(item)
            dst[k] = list(items.values())
        elif isinstance(v, dict) and isinstance(dst.get(k), dict):
            merge(dst[k], v)
        else:
            plain_merge(dst, {k: v})
    return dst


plain_merge = fake_kube_api.merge
fake_kube_api.merge = lambda dst, patch: check_env(merge(copy.deepcopy(dst), patch))
server, URL = fake_kube_api.start()
opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
tmp = pathlib.Path(tempfile.mkdtemp(prefix="backend-encryption-"))
atexit.register(shutil.rmtree, tmp, True)
conf = tmp / "config"
conf.write_text(json.dumps({"apiVersion": "v1", "kind": "Config", "current-context": "t",
                            "clusters": [{"name": "t", "cluster": {"server": URL}}],
                            "contexts": [{"name": "t", "context": {"cluster": "t", "user": "t"}}],
                            "users": [{"name": "t", "user": {}}]}))
(tmp / "bin").mkdir()
(tmp / "bin/kubectl").write_text('#!/bin/sh\nexec "%s" -B "%s" "$@"\n' % (sys.executable, HERE / "kubectl_stub.py"))
(tmp / "bin/kubectl").chmod(0o755)
ENV = {"PATH": "%s:%s" % (tmp / "bin", os.environ["PATH"]), "HOME": str(tmp), "KUBECONFIG": str(conf), "STANDIN": URL, "KUBECTL": os.environ.get("KUBECTL", "")}
rows, wrong = 0, 0
printed, headings = [], set()  # what keep_output() finds


def last_release():
    """The chart as it was before the Secret: without its two templates, the note, and the branch of the
    backend Deployment for useDefaultSecrets true."""
    old = tmp / "last-release"
    shutil.copytree(CHART, old, ignore=shutil.ignore_patterns("tests"))
    for name in ("_backend-encryption.tpl", "backend-encryption-secret.yaml"):
        (old / "templates" / name).unlink()
    notes, deployment = old / "templates/NOTES.txt", old / "templates/backend-deployment.yaml"
    text, line = notes.read_text(), '{{- include "rearm.backendEncryption.notes" . }}\n'
    assert text.count(line) == 1
    notes.write_text(text.replace(line, ""))
    text = deployment.read_text()
    start = text.index("{{- else }}\n", text.index("{{- if not .Values.useDefaultSecrets}}"))
    end = text.index("{{- end }}", start)
    assert "RELIZAPROP_SALT_OLD" in text[start:end]
    deployment.write_text(text[:start] + text[end:])
    return str(old)


NEW, OLD = str(CHART), last_release()


def known_values():
    """Every value of a pair that this test knows or that is in the stand-in, plain and base64."""
    values = {*FORMER, *OWN, *EARLIER, *HAND.values()}
    for path, obj in list(fake_kube_api.STORE.items()):
        if path.endswith("-backend-encryption") or path.endswith("/reliza-props"):
            values |= {base64.b64decode(v).decode() for v in (obj.get("data") or {}).values()}
    values -= {"", "kept"}
    return values | {base64.b64encode(v.encode()).decode() for v in values}


def masked(text):
    for v in sorted(known_values(), key=len, reverse=True):
        text = text.replace(v, "<value>")
    return text


def without_the_secret(text):
    """The output of helm without the documents that have to show the pair."""
    return "\n---".join(d for d in text.split("\n---") if not re.search(r"\nkind: Secret\n(.*\n)*?  name: \S+-backend-encryption\n", d))


def keep_output(command, text, values=frozenset()):
    """For the two rows at the end: no value in it, and the headings it names are in README.md."""
    text = without_the_secret(text)
    if any(v in text for v in known_values() | values):
        printed.append("a value in the output of " + command)
    headings.update(" ".join(h).strip() for h in re.findall(r'README\.md(?: of the chart)?,\s+(?:"([^"]+)"|section ([^."]+)\.)', text))


def api(method, path, obj=None):
    req = urllib.request.Request(URL + path, method=method, data=json.dumps(obj).encode() if obj is not None else None,
                                 headers={"Content-Type": "application/json"})
    try:
        return json.load(opener.open(req))
    except urllib.error.HTTPError as e:
        if e.code == 404:
            return None
        raise


def cluster():
    """Everything but the release records of helm."""
    return {k: v for k, v in copy.deepcopy(fake_kube_api.STORE).items() if "sh.helm.release" not in k}


def reset():
    DENY.clear()
    FAIL.clear()
    api("POST", "/_reset")


def helm(*args):
    before = known_values()
    r = subprocess.run(["helm", *args, "-n", "ns"], capture_output=True, text=True, env=ENV)
    keep_output("helm " + args[0], r.stdout + r.stderr, before)
    return r.returncode, r.stdout, r.stderr


def real(verb, chart, *args, rel="rel"):
    return helm(verb, rel, chart, "--disable-openapi-validation", "--no-hooks", *args)


def secret(name="rel-backend-encryption"):
    s = api("GET", "/api/v1/namespaces/ns/secrets/" + name)
    return None if s is None else {k: base64.b64decode(v).decode() for k, v in (s.get("data") or {}).items()}


def seed_secret(data, name="rel-backend-encryption", owned=True):
    md = {"name": name, "namespace": "ns"}
    if owned:
        md["labels"] = {"app.kubernetes.io/managed-by": "Helm"}
        md["annotations"] = {"meta.helm.sh/release-name": "rel", "meta.helm.sh/release-namespace": "ns",
                             "helm.sh/resource-policy": "keep"}
    api("POST", "/api/v1/namespaces/ns/secrets",
        {"apiVersion": "v1", "kind": "Secret", "metadata": md, "type": "Opaque",
         "data": {k: base64.b64encode(v.encode()).decode() for k, v in data.items()}})


def seed_claim(name="data-rel-postgresql-0"):
    api("POST", "/api/v1/namespaces/ns/persistentvolumeclaims",
        {"apiVersion": "v1", "kind": "PersistentVolumeClaim", "metadata": {"name": name, "namespace": "ns"}, "spec": {}})


def kubectl(*args):
    r = subprocess.run(["kubectl", "-n", "ns", *args], capture_output=True, text=True, env=ENV)
    assert r.returncode == 0, masked(r.stderr[-300:])
    return r.stdout


README = (CHART / "README.md").read_text()


def blocks(heading, language="bash"):
    """The code blocks of one part of the README section, with the names of this test filled in."""
    text = README.split("\n### %s\n" % heading)[1].split("\n### ")[0].split("\n## ")[0]
    for a, b in (("<ns>", "ns"), ("<release>", "rel"), (" --values <your values file>", ""),
                 ("<chart> --version <version>", "%s --disable-openapi-validation --no-hooks" % shlex.quote(NEW))):
        text = text.replace(a, b)
    return re.findall(r"```%s\n(.*?)```" % language, text, re.S)


def play(script, *stdin):
    """Runs commands of the README; returns the exit code and the output of both streams."""
    (tmp / "work").mkdir(exist_ok=True)
    r = subprocess.run(["bash", "-c", script], input="".join(x + "\n" for x in stdin), capture_output=True, text=True, env=ENV, cwd=tmp / "work")
    keep_output("the commands of the README", r.stdout + r.stderr)
    return r.returncode, r.stdout + r.stderr


def backend():
    d = api("GET", "/apis/apps/v1/namespaces/ns/deployments/rel-backend")
    if d is None:
        return None
    return {e["name"]: e for e in d["spec"]["template"]["spec"]["containers"][0]["env"]}


def what(s):
    """The kind of pair, never a value."""
    if s is None:
        return "none"
    names = {FORMER[0]: "former", OWN[0]: "own", EARLIER[0]: "earlier", None: "-", HAND[NAMES[0]]: "hand", HAND[NAMES[2]]: "hand"}
    cur, old = s.get(KEYS[0]), s.get(KEYS[2])
    kind = names.get(cur, "random" if re.fullmatch(r"[A-Za-z0-9]{48}", cur or "") and
                     re.fullmatch(r"[0-9a-f]{64}", s.get(KEYS[1]) or "") else "OTHER")
    return "%s, old %s" % (kind, names.get(old, "OTHER"))


def row(name, want, got, extra=""):
    global rows, wrong
    ok = want == got
    rows, wrong = rows + 1, wrong + (not ok)
    print(masked("%-5s| %-78s| %-34s| %s" % ("ok" if ok else "WRONG", name, got, extra if ok else "expected %s; %s" % (want, extra))), flush=True)


def reason(err):
    m = re.search(r"execution error at \([^)]*\): (.*)", err) or re.search(r"(forbidden|invalid ownership metadata|refused by the test)", err)
    return " ".join((m.group(1) if m else err[-160:]).split()[:9])


def note(out):
    m = re.search(r"Encryption password of the backend: .*", out, re.S)
    if not m:
        return "no note"
    t = m.group(0)
    for key, word in (("default password of earlier\nreleases, which", "note: default password"), ("Another ReARM edition", "note: older volume, names another edition"),
                      ("filled your database", "note: own database"), ("It was generated now.", "note: generated"), ("Keep a copy", "note: keep a copy")):
        if key in t:
            return word
    return "note: ?"


def run(name, want, verb, chart, *args, rel="rel", says=None, check=None):
    """One helm install or upgrade. want: "stop", or the kind of pair in the Secret after it; says: the note."""
    code, out, err = real(verb, chart, *args, rel=rel)
    if code:
        row(name, want, "stop", reason(err))
        return
    kept, said = secret(rel + "-backend-encryption"), note(out)
    row(name, want, what(kept), said + ("" if check is None else ", " + check()))
    if says:
        row("  the note after it", says, said)
    if "useDefaultSecrets=false" not in args:
        row("  the note names the default password when that is the pair in use", kept is not None and tuple(kept[k] for k in KEYS[:2]) == FORMER,
            said == "note: default password")


def old_install(*args):
    code, _, err = real("install", OLD, *args)
    assert code == 0, masked(err[-400:])


NO_START = "the pod does not start"


def value_of(entry, image):
    """What the backend gets for one variable of the Deployment, wherever it comes from. Without the
    variable, or with an optional reference to nothing, that is the value of the image."""
    if entry is None:
        return image
    if not entry.get("valueFrom"):
        return entry.get("value", "").replace("$$", "$")  # as Kubernetes does; no test has a name it knows in $(...)
    (kind, ref), = entry["valueFrom"].items()
    if kind == "fieldRef":
        return "rel-backend-0"
    path = {"secretKeyRef": "secrets/", "configMapKeyRef": "configmaps/"}[kind] + ref["name"]
    data = (api("GET", "/api/v1/namespaces/ns/" + path) or {}).get("data") or {}
    if ref["key"] not in data:
        return image if ref.get("optional") else NO_START
    return base64.b64decode(data[ref["key"]]).decode() if kind == "secretKeyRef" else data[ref["key"]]


def runs_on():
    """The four values the backend gets, with the values of the image of the last release for the rest."""
    env = backend()
    return [value_of(env.get(n), image) for n, image in zip(NAMES, (*FORMER, *FORMER))]


def reads_only_the_secret(name="rel-backend-encryption"):
    """Every variable is a reference to the key of the chart in the Secret, and nothing else."""
    env = backend()
    return all(not env[n].get("value") and list(env[n]["valueFrom"]) == ["secretKeyRef"] and
               (env[n]["valueFrom"]["secretKeyRef"]["name"], env[n]["valueFrom"]["secretKeyRef"]["key"]) == (name, k)
               for n, k in zip(NAMES, KEYS))


def as_rendered(*args):
    """The four entries of the Deployment are those that helm template gives with the same values. A
    difference is a conflict on Helm 4 when somebody else than helm wrote the entry."""
    docs = yaml.safe_load_all(helm("template", "rel", NEW, "--show-only", "templates/backend-deployment.yaml", *args)[1])
    (want,), have = [d for d in docs if d and d["kind"] == "Deployment"], api("GET", "/apis/apps/v1/namespaces/ns/deployments/rel-backend")
    four = [sorted((e for e in containers(d)[0]["env"] if e["name"] in NAMES), key=lambda e: e["name"]) for d in (want, have)]
    return four[0] == four[1] and len(four[0]) == 4


def copy_of(text):
    """A copy made with kubectl get secret -o yaml, without the three lines the README names."""
    obj = yaml.safe_load(text)
    for key in ("resourceVersion", "uid", "creationTimestamp"):
        obj["metadata"].pop(key, None)
    return yaml.safe_dump(obj)


def copy_of_secret():
    return copy_of(kubectl("get", "secret", "rel-backend-encryption", "-o", "yaml"))


def by_manifest(*values):
    """The Secret by the manifest of the README; without an old pair its two lines are left out."""
    text = blocks("Make or restore the Secret by hand", "yaml")[0]
    for v in values:
        text = text.replace("<base64>", base64.b64encode(v.encode()).decode(), 1)
    return "".join(line + "\n" for line in text.split("\n") if "<base64>" not in line)


def apply(text):
    r = subprocess.run(["kubectl", "apply", "-f", "-"], input=text, capture_output=True, text=True, env=ENV)
    assert r.returncode == 0, masked(r.stderr[-300:])


def roll_back_to_deployed():
    n = [str(x["revision"]) for x in json.loads(helm("history", "rel", "-o", "json")[1]) if x["status"] == "deployed"]
    return len(n) == 1 and helm("rollback", "rel", n[0], "--no-hooks")[0] == 0


def lose():
    api("DELETE", "/api/v1/namespaces/ns/secrets/rel-backend-encryption")


STEPS = blocks("Variables set on the Deployment by hand")
assert len(STEPS) == 6
SAVE, FILL, REFER, UNDO, DROP, UPGRADE = STEPS
SAVE_PROPS = SAVE.replace("secret=$release-backend-encryption", "secret=reliza-props")  # useDefaultSecrets false
assert SAVE_PROPS != SAVE

OWNPROPS = dict(zip(KEYS, (*OWN, *OWN)))
F2 = "former, old former"

# No Secret
reset(); old_install()
run("upgrade, backend of the last release without the variables", F2, "upgrade", NEW, says="note: default password")
first = secret()
run("  a second upgrade", F2, "upgrade", NEW)
assert secret() == first
row("  the second upgrade changed the Secret", False, secret() != first)
row("  helm get values holds the memo", False, "rearmBackend" in helm("get", "values", "rel", "-a")[1])

reset(); old_install()
run("upgrade with --reuse-values", F2, "upgrade", NEW, "--reuse-values")
reset(); old_install()
run("upgrade with --reset-values", F2, "upgrade", NEW, "--reset-values")
reset(); old_install("--set", "useDefaultSecrets=true")
run("upgrade --install", F2, "upgrade", NEW, "--install")

reset()
run("install, empty namespace", "random, old -", "install", NEW, says="note: generated")
first = secret()
run("  upgrade after it", "random, old -", "upgrade", NEW, says="note: keep a copy")
row("  the upgrade changed the Secret", False, secret() != first)
helm("uninstall", "rel", "--no-hooks")
row("  uninstall: the Secret is left", True, secret() == first)
run("  install after it, same name", "random, old -", "install", NEW)
row("  the install changed the Secret", False, secret() != first)
api("DELETE", "/api/v1/namespaces/ns/secrets/rel-backend-encryption")
run("  upgrade after the Secret was deleted", "stop", "upgrade", NEW)

reset(); seed_claim()
run("install, the claim of the database exists", "random, old former", "install", NEW, says="note: older volume, names another edition")
reset(); seed_claim("mine")
run("install, a claim of the administrator (existingClaim)", "random, old former", "install", NEW,
    "--set", "postgresql.primary.persistence.existingClaim=mine")
reset(); seed_claim()
run("install, use_external_postgres true", "random, old -", "install", NEW, "--set", "use_external_postgres=true",
    says="note: own database")
reset()
run("install with upgrade --install", "random, old -", "upgrade", NEW, "--install")

reset(); old_install()
api("DELETE", "/apis/apps/v1/namespaces/ns/deployments/rel-backend")
run("upgrade, no Deployment and no claim", "random, old -", "upgrade", NEW)
reset(); old_install(); seed_claim()
api("DELETE", "/apis/apps/v1/namespaces/ns/deployments/rel-backend")
run("upgrade, no Deployment, the claim exists", "stop", "upgrade", NEW)
reset(); old_install("--set", "use_external_postgres=true")
api("DELETE", "/apis/apps/v1/namespaces/ns/deployments/rel-backend")
run("upgrade, no Deployment, use_external_postgres true", "stop", "upgrade", NEW, "--set", "use_external_postgres=true")

# Half a Secret
FORMERPROPS = dict(zip(KEYS, (*FORMER, *FORMER)))
for drop, want in (((0,), "stop"), ((1,), "stop"), ((2,), "stop"), ((3,), "stop"), ((2, 3), "former, old -")):
    reset(); old_install()
    seed_secret({k: v for i, (k, v) in enumerate(FORMERPROPS.items()) if i not in drop})
    run("upgrade, Secret without " + ", ".join(KEYS[i] for i in drop), want, "upgrade", NEW)
reset(); seed_secret(OWNPROPS, owned=False)
run("install, Secret made by hand without the Helm labels", "stop", "install", NEW)
reset(); seed_secret(OWNPROPS)
run("install, Secret made by hand with the Helm labels", "own, old own", "install", NEW)

# A Secret that is there while the deployed backend still runs on the values of its image
reset(); old_install(); seed_secret(OWNPROPS)
run("upgrade, the Secret holds another pair than the one the backend runs on", "stop", "upgrade", NEW)
reset(); old_install(); seed_secret(dict(zip(KEYS, (*OWN, *FORMER))))
run("  the same with the pair in use as the old pair", "own, old former", "upgrade", NEW, says="note: keep a copy")
reset(); old_install(); seed_secret(dict(zip(KEYS, (*OWN, FORMER[0], OWN[1]))))
run("  the same with the right password and a wrong salt", "stop", "upgrade", NEW)

# Variables from envFrom, which the chart cannot read
def env_from():
    d = api("GET", "/apis/apps/v1/namespaces/ns/deployments/rel-backend")
    d["spec"]["template"]["spec"]["containers"][0]["envFrom"] = [{"secretRef": {"name": "mine"}}]
    api("PUT", "/apis/apps/v1/namespaces/ns/deployments/rel-backend", d)


reset(); old_install(); env_from()
run("upgrade, the backend has envFrom, no Secret", "stop", "upgrade", NEW)
seed_secret(OWNPROPS)
run("  the Secret made by hand first", "own, old own", "upgrade", NEW)


def set_own():
    """What the README commands do: the pair in use becomes the old pair, a new one takes its place."""
    now = secret()
    pair = {KEYS[0]: OWN[0], KEYS[1]: OWN[1], KEYS[2]: now[KEYS[0]], KEYS[3]: now[KEYS[1]]}
    s = api("GET", "/api/v1/namespaces/ns/secrets/rel-backend-encryption")
    s["data"] = {k: base64.b64encode(v.encode()).decode() for k, v in pair.items()}
    api("PUT", "/api/v1/namespaces/ns/secrets/rel-backend-encryption", s)


# Variables on the Deployment by hand, which neither chart sets
def set_by_hand(names):
    kubectl("set", "env", "deploy/rel-backend", *("%s=%s" % (n, HAND[n]) for n in names))


for name in NAMES:
    reset(); old_install(); set_by_hand([name])
    run("upgrade, only %s was set by hand" % name, "stop", "upgrade", NEW)
    row("  a Secret was written", False, secret() is not None)


def refer_by_hand(names, kind="secret"):
    """kubectl set env --from makes the names of the variables out of the keys of the object."""
    if kind == "secret":
        seed_secret({n: HAND[n] for n in names}, "mine", owned=False)
    else:
        api("POST", "/api/v1/namespaces/ns/configmaps", {"apiVersion": "v1", "kind": "ConfigMap", "metadata": {"name": "mine", "namespace": "ns"},
                                                         "data": {n: HAND[n] for n in names}})
    kubectl("set", "env", "deploy/rel-backend", "--from=%s/mine" % kind)


def point(name, source):
    kubectl("patch", "deploy", "rel-backend", "--type", "strategic", "-p", json.dumps(
        {"spec": {"template": {"spec": {"containers": [{"name": "rel-backend", "env": [{"name": name, "value": None, "valueFrom": source}]}]}}}}))


def way(name, want, said="secret/rel-backend-encryption", stdin=()):
    """From the stop to the upgrade that goes through, by the steps of the README."""
    was, held = runs_on()[:2], secret()
    run(name + ": the upgrade", "stop", "upgrade", NEW)
    row("  the Secret is as before", True, secret() == held)
    code, out = play(SAVE + FILL, *stdin)
    row("  step 2 says", True, said in out, said)
    kept = runs_on()[:2] == was
    if said.startswith("secret/"):
        code, out = play(SAVE + FILL, *stdin)
        row("  step 2 once more changes nothing", True, secret() == want, "writes the same again" if said in out else "says something else")
    code, out = play(SAVE + REFER)
    row("  after step 3 the four entries are those of helm template", (0, True), (code, as_rendered()))
    kept = kept and (runs_on()[:2] == was) == ("nothing was changed" not in said)
    code, out = play(SAVE + "set -e\n" + UPGRADE)
    row("  steps 3 and 4: the upgrade", (0, True), (code, "has been upgraded" in out), reason(out) if code else note(out))
    kept = kept and runs_on()[:2] == [want[k] for k in KEYS[:2]]
    row("  the Secret is right, all four variables read it and nothing else", (True, True), (secret() == want, reads_only_the_secret()), what(secret()))
    row("  the pair in use was the same before and after each step", True, kept)
    run("  the next upgrade", what(want), "upgrade", NEW)


BOTH, OLD_PAIR = NAMES[:2], NAMES[2:]
CASES = (("password and salt", BOTH), ("the password alone", NAMES[:1]), ("the salt alone", NAMES[1:2]), ("the old pair alone", OLD_PAIR), ("all four", NAMES))


def expected(names, base):
    values = [HAND[n] if n in names else v for n, v in zip(NAMES, (*base, *base))]
    return dict(zip(KEYS, values))


for label, names in CASES:
    reset(); old_install(); set_by_hand(names)
    way("no Secret yet, by hand: " + label, expected(names, FORMER), stdin=FORMER)
for label, names in CASES:
    reset(); real("install", NEW); base = [secret()[k] for k in KEYS[:2]]; set_by_hand(names)
    way("new installation, then by hand: " + label, expected(names, base))
reset(); old_install(); real("upgrade", NEW); set_by_hand(BOTH)
way("default password written down, then by hand: password and salt", expected(BOTH, FORMER))
for i in (2, 3):
    reset(); seed_claim(); real("install", NEW); set_by_hand(NAMES[i:i + 1])
    way("the Secret has an old pair, by hand: only " + NAMES[i], dict(secret(), **{KEYS[i]: HAND[NAMES[i]]}))
reset(); seed_claim(); real("install", NEW); first = secret(); set_by_hand(BOTH)
way("three pairs (default, generated, by hand)", first, said="has an old pair of its own already, nothing was changed")

# The same with references to another Secret or a ConfigMap, and with a variable that was removed
reset(); old_install(); refer_by_hand(NAMES[:1])
way("no Secret yet, from another Secret: the password alone", expected(NAMES[:1], FORMER), stdin=FORMER)
for label, names, kind in (("another Secret: the password alone", NAMES[:1], "secret"), ("another Secret: the salt alone", NAMES[1:2], "secret"),
                           ("another Secret: the old pair alone", OLD_PAIR, "secret"), ("a ConfigMap: password and salt", BOTH, "configmap")):
    reset(); real("install", NEW); base = [secret()[k] for k in KEYS[:2]]; refer_by_hand(names, kind)
    way("new installation, then from " + label, expected(names, base))
reset(); real("install", NEW); base = [secret()[k] for k in KEYS[:2]]; refer_by_hand(BOTH)
for name in BOTH:
    point(name, {"secretKeyRef": {"name": "mine", "key": name, "optional": True}})
way("new installation, then from another Secret with optional: true", expected(BOTH, base))
reset(); real("install", NEW); base = [secret()[k] for k in KEYS[:2]]; refer_by_hand(NAMES[:1]); set_by_hand(NAMES[1:2])
way("new installation, then the password from another Secret and the salt as a value", expected(BOTH, base))
reset(); real("install", NEW); base = [secret()[k] for k in KEYS[:2]]; kubectl("set", "env", "deploy/rel-backend", NAMES[1] + "-")
way("new installation, then the salt removed: the backend takes that of its image", dict(zip(KEYS, (base[0], FORMER[1], *base))), stdin=FORMER)
reset(); real("install", NEW); base = [secret()[k] for k in KEYS[:2]]; kubectl("set", "env", "deploy/rel-backend", NAMES[0] + "=dummy$$$Hand$$")
way("new installation, then a password with $$ in it, of which Kubernetes makes $", dict(zip(KEYS, ("dummy$$Hand$", base[1], *base))))
reset(); old_install(); seed_secret(dict(zip(KEYS, (*OWN, *EARLIER)))); set_by_hand(BOTH); first = secret()
row("last release, a Secret of another installation, by hand: step 2 says", (True, True),
    ("does not hold the default pair of earlier releases" in play(SAVE + FILL, *FORMER)[1], secret() == first))


# What the steps do not do
def refused(name, said, *args):
    """The upgrade stops with the message of the section, step 2 says why it cannot help and changes nothing."""
    was, held = runs_on(), secret()
    code, _, err = real("upgrade", NEW, *args)
    row(name + ": the upgrade", (True, True), (code != 0, "changed by hand or by a tool on the Deployment" in " ".join(err.split())), reason(err) if code else "")
    out = play(SAVE + FILL, *FORMER)[1]
    row("  step 2 changes nothing and says", (True, True), (said in out and "nothing was changed" in out, (runs_on(), secret()) == (was, held)), said)


reset(); real("install", NEW); point(NAMES[1], {"secretKeyRef": None, "fieldRef": {"fieldPath": "metadata.uid"}})
refused("the salt from a field of the pod", "RELIZAPROP_SALT could not be read (fieldRef)")
reset(); real("install", NEW); refer_by_hand(NAMES[:1]); api("DELETE", "/api/v1/namespaces/ns/secrets/mine")
refused("the password from a Secret that is gone", "RELIZAPROP_PASS could not be read (secretKeyRef mine RELIZAPROP_PASS)")
reset(); real("install", NEW); base = [secret()[k] for k in KEYS[:2]]; kubectl("set", "env", "deploy/rel-backend", NAMES[0] + "=dummy$(NAME)")
refused("a password with $( in it, where Kubernetes puts in another variable", "RELIZAPROP_PASS could not be read (value)")
kubectl("set", "env", "deploy/rel-backend", NAMES[0] + "=dummy$$(NAME)")
way("  set to its value, each $ twice, as the README says", dict(zip(KEYS, ("dummy$(NAME)", base[1], *base))))
reset(); old_install(); env_from(); set_by_hand(NAMES[:1])
refused("the password by hand, envFrom beside it", "RELIZAPROP_SALT could not be read (envFrom)")
reset(); real("install", NEW); set_own(); real("upgrade", NEW); point(NAMES[0], {"secretKeyRef": {"name": "rel-backend-encryption", "key": KEYS[2]}})
refused("the password from another key of the Secret", "RELIZAPROP_PASS could not be read (secretKeyRef rel-backend-encryption encryption-pass-old)")
reset(); old_install(); set_by_hand(BOTH)
row("step 2 without the default password", (True, "none"), ("missing, nothing was changed" in play(SAVE + FILL, "", "")[1], what(secret())))
DENY.add(r"secrets/rel-backend-encryption$")
row("step 2 when the Secret cannot be read", True, "could not be read, nothing was changed" in play(SAVE + FILL, *FORMER)[1])
DENY.clear(); DENY.add(r"deployments/rel-backend$")
row("step 2 when the Deployment cannot be read", True, "could not be read, nothing was changed" in play(SAVE + FILL, *FORMER)[1])
DENY.clear()
row("  no Secret was written", "none", what(secret()))
run("useDefaultSecrets false instead of the steps", "stop", "upgrade", NEW, "--set", "useDefaultSecrets=false")
reset(); real("install", NEW); first = secret()
play(SAVE + FILL)
row("step 2 without a variable changed by hand: the same pair, also as the old one", True, secret() == dict(zip(KEYS, [first[k] for k in KEYS[:2]] * 2)))

# A step that goes wrong
reset(); old_install(); set_by_hand(BOTH); play(SAVE + FILL, *FORMER); was = cluster()
row("step 3 in a new shell where secret is not set", (True, True), ("secret: is not set" in play("ns=ns; release=rel\n" + REFER)[1], cluster() == was))
row("  with a Secret that is not there", (True, True), ("NotFound" in play(SAVE + "secret=nothing\n" + REFER)[1], cluster() == was))
reset(); old_install(); set_by_hand(NAMES[:1]); was = runs_on()
play(SAVE + FILL, FORMER[0], "00ff00ff00ff"); play(SAVE + REFER)
row("a wrong default salt entered: the backend has another pair after step 3", True, runs_on()[:2] != was[:2])
play(SAVE + UNDO + DROP)
row("  the two steps taken back: as before, no Secret", (True, "none"), (runs_on() == was, what(secret())))
way("  and again from step 1", expected(NAMES[:1], FORMER), stdin=FORMER)
for label, start, base in (("no Secret yet", old_install, FORMER), ("new installation", lambda: real("install", NEW), None)):
    reset(); start(); want = expected(BOTH, base or [secret()[k] for k in KEYS[:2]]); set_by_hand(BOTH)
    play(SAVE + FILL, *FORMER); play(SAVE + REFER); saved = kubectl("get", "secret", "rel-backend-encryption", "-o", "yaml")
    FAIL.add("statefulsets/rel-postgresql")
    run(label + ", by hand: step 4 fails and is rolled back by helm", "stop", "upgrade", NEW, ROLL_BACK, "--timeout", "5s", *TOUCH)
    FAIL.clear()
    row("  the Secret after it, %s" % label, what(want) if base else "random, old -", what(secret()), "documented")
    apply(copy_of(saved)); code, _, err = real("upgrade", NEW)
    row("  the copy of step 3 put in place again, then an upgrade", (0, True, True), (code, secret() == want, runs_on() == [want[k] for k in KEYS]), reason(err) if code else "")

# The Secret is lost as well
def in_manifest():
    return "backend-encryption" in helm("get", "manifest", "rel")[1]


reset(); old_install()
row("helm get manifest names the Secret: the last release", False, in_manifest())
reset(); real("install", NEW)
row("helm get manifest names the Secret: a release with it", True, in_manifest())


def from_manifest():
    """The Secret by hand, with the values that helm get manifest shows."""
    docs = [d for d in yaml.safe_load_all(helm("get", "manifest", "rel")[1]) if d and d["kind"] == "Secret" and "backend-encryption" in d["metadata"]["name"]]
    apply(by_manifest(*(base64.b64decode(docs[0]["data"][k]).decode() for k in KEYS if k in docs[0]["data"])))


for how, change in (("as a value", set_by_hand), ("from another Secret", refer_by_hand)):
    for label, back in (("a copy is there", lambda: apply(saved)), ("no copy", from_manifest)):
        reset(); real("install", NEW); base = [secret()[k] for k in KEYS[:2]]; saved = copy_of_secret(); change(NAMES[:1]); lose()
        refused("the password by hand %s and the Secret lost, %s" % (how, label), "RELIZAPROP_SALT could not be read (secretKeyRef rel-backend-encryption encryption-salt)")
        back()
        row("  the Secret is back, the password as before", (True, True), ([secret()[k] for k in KEYS[:2]] == base, runs_on()[0] == HAND[NAMES[0]]))
        way("  then", expected(NAMES[:1], base))
reset(); real("install", NEW); refer_by_hand(NAMES[:1]); lose(); roll_back_to_deployed()
row("why not helm rollback: it puts the reference back", False, runs_on()[0] == HAND[NAMES[0]], "the backend has the generated password again")

# useDefaultSecrets false and the switches
reset(); seed_secret(OWNPROPS, "reliza-props", owned=False); old_install("--set", "useDefaultSecrets=false")
run("upgrade, useDefaultSecrets false", "none", "upgrade", NEW, "--set", "useDefaultSecrets=false", says="no note",
    check=lambda: "reads " + backend()["RELIZAPROP_PASS"]["valueFrom"]["secretKeyRef"]["name"])
run("  switched false to true, no Secret", "stop", "upgrade", NEW, "--set", "useDefaultSecrets=true")
seed_secret({KEYS[0]: EARLIER[0], KEYS[1]: EARLIER[1]})
run("  switched false to true, the Secret holds another pair", "stop", "upgrade", NEW, "--set", "useDefaultSecrets=true")
api("DELETE", "/api/v1/namespaces/ns/secrets/rel-backend-encryption"); seed_secret({KEYS[0]: OWN[0], KEYS[1]: "00ff00ff00ff"})
run("  switched false to true, the right password and a wrong salt", "stop", "upgrade", NEW, "--set", "useDefaultSecrets=true")
api("DELETE", "/api/v1/namespaces/ns/secrets/rel-backend-encryption"); seed_secret(OWNPROPS)
run("  switched false to true, the pair was copied first", "own, old own", "upgrade", NEW, "--set", "useDefaultSecrets=true",
    check=lambda: "reads " + backend()["RELIZAPROP_PASS"]["valueFrom"]["secretKeyRef"]["name"])
run("  switched true to false", "own, old own", "upgrade", NEW, "--set", "useDefaultSecrets=false",
    check=lambda: "reads " + backend()["RELIZAPROP_PASS"]["valueFrom"]["secretKeyRef"]["name"])

# reliza-props together with something else
reset(); seed_secret(dict(zip(KEYS, (*OWN, *EARLIER))), "reliza-props", owned=False); old_install("--set", "useDefaultSecrets=false"); seed_secret(OWNPROPS)
run("switched false to true, only the pair in use was copied", "stop", "upgrade", NEW, "--set", "useDefaultSecrets=true")
reset(); seed_secret(OWNPROPS, "reliza-props", owned=False); real("install", NEW)
point(NAMES[1], {"secretKeyRef": {"name": "reliza-props", "key": KEYS[1]}})
refused("the password from the Secret, the salt from reliza-props", "RELIZAPROP_SALT reads reliza-props, see the table below")
kubectl("set", "env", "deploy/rel-backend", "%s=%s" % (NAMES[1], OWN[1])); base = [secret()[k] for k in KEYS[:2]]
way("  the salt set to its value, as the README says", dict(zip(KEYS, (base[0], OWN[1], *base))))
for label, names, change in (("password as a value", NAMES[:1], set_by_hand), ("password from another Secret", NAMES[:1], refer_by_hand),
                             ("salt as a value", NAMES[1:2], set_by_hand), ("old pair as a value", OLD_PAIR, set_by_hand)):
    reset(); seed_secret(dict(OWNPROPS, other="kept"), "reliza-props", owned=False); before = api("GET", "/api/v1/namespaces/ns/secrets/reliza-props")["metadata"]
    old_install("--set", "useDefaultSecrets=false"); change(names); was = runs_on()[:2]; want = expected(names, OWN)
    refused("switched false to true, by hand: the " + label, "reads reliza-props, see the table below", "--set", "useDefaultSecrets=true")
    code, out = play(SAVE_PROPS + FILL)
    row("  left at false, the steps with secret=reliza-props: step 2 says", (True, True), ("secret/reliza-props patched" in out, runs_on()[:2] == was))
    after = api("GET", "/api/v1/namespaces/ns/secrets/reliza-props")["metadata"]
    row("  the four keys are right, the other key and the metadata as before", (True, True),
        (secret("reliza-props") == dict(want, other="kept"), [after.get(k) for k in ("labels", "annotations")] == [before.get(k) for k in ("labels", "annotations")]))
    code, out = play(SAVE_PROPS + REFER)
    row("  step 3: all four read reliza-props, the same pair", (0, True, True), (code, reads_only_the_secret("reliza-props"), runs_on() == [want[k] for k in KEYS]))
    row("  after step 3 the four entries are those of helm template", True, as_rendered("--set", "useDefaultSecrets=false"))
    code, _, err = real("upgrade", NEW, "--set", "useDefaultSecrets=false")
    row("  the upgrade", (0, True, "none"), (code, runs_on() == [want[k] for k in KEYS], what(secret())), reason(err) if code else "reads reliza-props, the same pair")
reset(); seed_secret(dict(zip(KEYS, (*OWN, *EARLIER))), "reliza-props", owned=False); old_install("--set", "useDefaultSecrets=false"); set_by_hand(BOTH); first = secret("reliza-props")
row("useDefaultSecrets false, three pairs: step 2 says", (True, True), ("has an old pair of its own already, nothing was changed" in play(SAVE_PROPS + FILL)[1], secret("reliza-props") == first))

# Rollback, a failed upgrade, two releases, another edition
reset(); old_install()
real("upgrade", NEW)
code, _, err = helm("rollback", "rel", "1", "--no-hooks")
row("rollback to the last release: the Secret stays", F2, what(secret()), "backend has the variable: %s" % ("RELIZAPROP_PASS" in backend()))
run("  upgrade again", F2, "upgrade", NEW)

reset(); old_install(); FAIL.add("deployments/rel-backend")
run("upgrade that fails at the Deployment", "stop", "upgrade", NEW)
row("  the Secret after it", F2, what(secret()))
FAIL.clear()
run("  the next try", F2, "upgrade", NEW)

reset(); old_install(); FAIL.add("statefulsets/rel-postgresql")
run("upgrade with --cleanup-on-fail that fails after the Deployment", "stop", "upgrade", NEW, "--cleanup-on-fail", *TOUCH)
row("  the Secret after it", "none", what(secret()), "backend has the variable: %s" % ("RELIZAPROP_PASS" in backend()))
FAIL.clear()
run("  the next try", "stop" if "RELIZAPROP_PASS" in backend() else F2, "upgrade", NEW)
helm("rollback", "rel", "1", "--no-hooks")
run("  rollback, then the next try", F2, "upgrade", NEW)



def of_another_edition():
    """The deployed backend says that it is of the other edition; the variable is all that the chart looks at."""
    d = api("GET", "/apis/apps/v1/namespaces/ns/deployments/rel-backend")
    kind = next(e for e in containers(d)[0]["env"] if e["name"] == "RELIZAPROP_INSTALLATION_TYPE")
    kind["value"] = "SAAS" if kind["value"] == "OSS" else "OSS"
    api("PUT", "/apis/apps/v1/namespaces/ns/deployments/rel-backend", d)


OTHER = "The deployed backend is of another ReARM edition"
reset(); old_install(); of_another_edition()
code, _, err = real("upgrade", NEW)
row("the backend of another edition, last release: the upgrade", (True, True, "none"), (code != 0, OTHER in " ".join(err.split()), what(secret())), OTHER)
seed_secret(OWNPROPS)
code, _, err = real("upgrade", NEW)
row("  the same with a Secret that is there already", (True, True), (code != 0, OTHER in " ".join(err.split())), OTHER)
reset(); real("install", NEW); of_another_edition()
run("the backend of another edition that reads the Secret already", "random, old -", "upgrade", NEW)

# The volume was filled by another edition, or by an installation with another password
ENTER = blocks("A database that is older than the Secret")
reset(); seed_claim()
run("install on the volume of an earlier installation", "random, old former", "install", NEW, says="note: older volume, names another edition")
before = secret(); code, out = play("set -e\n" + ENTER[0] + ENTER[1], *EARLIER)
row("  the pair of the earlier one put in by the README, with its upgrade", (0, "random, old earlier"), (code, what(secret())), note(out))
row("  the pair in use is unchanged, the note does not ask about the volume", (True, "note: keep a copy"), (all(secret()[k] == before[k] for k in KEYS[:2]), note(out)))
before = secret()
row("  the same block with an empty salt changes nothing", (True, True), ("nothing was changed" in play(ENTER[0], EARLIER[0], "")[1], secret() == before))


reset(); old_install(); real("upgrade", NEW); set_own()
run("the administrator set a password of his own, then an upgrade", "own, old former", "upgrade", NEW)
FAIL.add("statefulsets/rel-postgresql")
run("  then an upgrade that fails and is rolled back by helm", "stop", "upgrade", NEW, ROLL_BACK, "--timeout", "5s", *TOUCH)
FAIL.clear()
row("  the Secret after it", "own, old former", what(secret()))
helm("rollback", "rel", "1", "--no-hooks")
row("  rollback to the last release: the Secret stays", "own, old former", what(secret()), "backend has the variable: %s" % ("RELIZAPROP_PASS" in backend()))
run("  upgrade again", "own, old former", "upgrade", NEW)
helm("rollback", "rel", "2", "--no-hooks")
row("  rollback to a revision that held the earlier pair", F2, what(secret()), "documented")

reset(); old_install(); real("upgrade", NEW); set_own()
FAIL.add("statefulsets/rel-postgresql")
run("password of his own, no upgrade after it: one that fails and is rolled back", "stop", "upgrade", NEW, ROLL_BACK, "--timeout", "5s", *TOUCH)
FAIL.clear()
row("  the Secret after it: why the README commands end with an upgrade", F2, what(secret()), "documented")

reset()
for rel in ("one", "two"):
    # one after the other: another object of the chart has a name without the release in it
    assert real("install", NEW, rel=rel)[0] == 0
    helm("uninstall", rel, "--no-hooks")
seen = [secret(rel + "-backend-encryption") for rel in ("one", "two")]
row("two release names in one namespace: two Secrets, two passwords", True, seen[0][KEYS[0]] != seen[1][KEYS[0]])

# Lookup refused
for pattern, state in ((r"secrets/rel-backend-encryption$", "get of the Secret"), (r"deployments/rel-backend$", "get of the Deployment")):
    reset(); old_install(); DENY.add(pattern)
    run("upgrade, %s is refused (403)" % state, "stop", "upgrade", NEW)
reset(); DENY.add(r"persistentvolumeclaims/")
run("install, get of the claim is refused (403)", "stop", "install", NEW)
reset(); DENY.add(r"namespaces/ns/secrets$")
run("install, list of the Secrets is refused (403)", "stop", "install", NEW)

# Every other stop: what its row in the README says, then the upgrade
def way_out(name, out, want, *args, upgrade=NEW, message):
    """The stop with its message, what the README says, and the upgrade again."""
    code, _, err = real("upgrade", upgrade, *args)
    row("%s: the upgrade" % name, (True, True), (code != 0, message in " ".join(err.split())), message)
    ok = out()
    row("  done as the README says", True, ok is None or ok)
    run("  the upgrade again", want, "upgrade", upgrade, *args)


LOST, HALF, IMAGE = "is missing and the deployed backend reads", "one of them is missing or empty", "runs on the default encryption password of its image"
reset(); old_install(); real("upgrade", NEW); set_own(); real("upgrade", NEW); saved = copy_of_secret(); lose()
way_out("Secret lost, a copy is there", lambda: apply(saved), "own, old former", message=LOST)
lose()
way_out("Secret lost, no copy", roll_back_to_deployed, "own, old former", message=LOST)
reset(); old_install(); FAIL.add("statefulsets/rel-postgresql"); real("upgrade", NEW, "--cleanup-on-fail", *TOUCH); FAIL.clear()
way_out("Secret removed by --cleanup-on-fail", roll_back_to_deployed, F2, message=LOST if "RELIZAPROP_PASS" in backend() else "")
reset(); real("install", NEW); set_own(); real("upgrade", NEW); saved = copy_of_secret(); kind = what(secret())
api("PATCH", "/api/v1/namespaces/ns/secrets/rel-backend-encryption", {"data": {KEYS[1]: None}})
way_out("password or salt missing, a copy is there", lambda: apply(saved), kind, message=HALF)
api("PATCH", "/api/v1/namespaces/ns/secrets/rel-backend-encryption", {"data": {KEYS[3]: None}})
way_out("half an old pair, a copy is there", lambda: apply(saved), kind, message="without the other")
api("PATCH", "/api/v1/namespaces/ns/secrets/rel-backend-encryption", {"data": {KEYS[3]: None}})
way_out("half an old pair, completed", lambda: api("PATCH", "/api/v1/namespaces/ns/secrets/rel-backend-encryption", {"data": {KEYS[3]: yaml.safe_load(saved)["data"][KEYS[3]]}}) and None, kind, message="without the other")

reset(); real("install", NEW); kubectl("set", "env", "deploy/rel-backend", *(n + "-" for n in NAMES))
way_out("the backend runs on its image, the Secret lacks that pair", lambda: play(ENTER[0], *FORMER)[0] == 0, "random, old former", message=IMAGE)
reset(); old_install(); env_from()
way_out("envFrom, a password and no other value in it", lambda: apply(by_manifest(OWN[0], FORMER[1], *FORMER)), "own, old former", message="takes variables from envFrom")

reset(); seed_secret(OWNPROPS, "reliza-props", owned=False); old_install("--set", "useDefaultSecrets=false")
way_out("reliza-props, no Secret, the pair copied", lambda: apply(by_manifest(*OWN, *OWN)), "own, old own", "--set", "useDefaultSecrets=true",
        message="has an encryption password or salt of its own")
reset(); seed_secret(OWNPROPS, "reliza-props", owned=False); old_install("--set", "useDefaultSecrets=false"); real("upgrade", NEW, "--set", "useDefaultSecrets=true")
run("reliza-props, no Secret, useDefaultSecrets back to false", "none", "upgrade", NEW, "--set", "useDefaultSecrets=false")
seed_secret({KEYS[0]: EARLIER[0], KEYS[1]: EARLIER[1]})
way_out("reliza-props, another pair in the Secret, the pair copied", lambda: apply(by_manifest(*OWN, *OWN)), "own, old own", "--set", "useDefaultSecrets=true",
        message="reads its encryption password from another place")

NEITHER, GONE = "so this upgrade cannot tell which encryption password", "/apis/apps/v1/namespaces/ns/deployments/rel-backend"
reset(); old_install(); seed_claim(); api("DELETE", GONE)
row("neither Deployment nor Secret, one revision: helm rollback without a number", "stop", "stop" if helm("rollback", "rel", "--no-hooks")[0] else "goes through")
way_out("neither Deployment nor Secret, only the last release", roll_back_to_deployed, F2, message=NEITHER)
set_own(); real("upgrade", NEW); saved = copy_of_secret(); lose(); api("DELETE", GONE)
way_out("neither Deployment nor Secret, a copy is there", lambda: apply(saved), "own, old former", message=NEITHER)
lose(); api("DELETE", GONE)
way_out("neither Deployment nor Secret, no copy", roll_back_to_deployed, "own, old former", message=NEITHER)

for pattern, state in ((r"secrets/rel-backend-encryption$", "Secret"), (r"deployments/rel-backend$", "Deployment")):
    reset(); old_install(); DENY.add(pattern)
    way_out("get of the %s refused (403), then allowed" % state, DENY.clear, F2, message="forbidden")
reset(); old_install(); seed_secret(FORMERPROPS, owned=False)
way_out("Secret without the labels of helm", lambda: apply(by_manifest(*FORMER, *FORMER)), F2, message="invalid ownership metadata")

# The commands for a password of one's own, and a rollback to a revision from before it
CHANGE = blocks("Set a password of your own")
reset(); old_install(); real("upgrade", NEW)
code, out = play("set -e\n" + CHANGE[0] + CHANGE[1]); mine = secret()
row("the commands for a password of one's own", (0, True, True), (code, mine[KEYS[0]] != FORMER[0], (mine[KEYS[2]], mine[KEYS[3]]) == FORMER), note(out))
row("  once more", (True, True), ("has an old pair of its own already" in play(CHANGE[0])[1], secret() == mine))
saved = copy_of_secret(); helm("rollback", "rel", "2", "--no-hooks")
row("  rollback to the revision from before", F2, what(secret()))
apply(saved); code, _, _ = real("upgrade", NEW)
row("  the copy put in place again, then an upgrade", (0, True), (code, secret() == mine))
reset(); real("install", NEW); set_by_hand(NAMES[1:2]); play(SAVE + FILL); play(SAVE + REFER); mine = secret()
row("  refused when the old pair differs in the salt alone", (True, True), ("has an old pair of its own already" in play(CHANGE[0])[1], secret() == mine))

# Renders
SHOW = ("--show-only", "templates/backend-encryption-secret.yaml")
reset(); old_install()
code, out, err = helm("template", "rel", NEW)
docs = [d for d in yaml.safe_load_all(out) if d]
row("helm template: a Secret document", False, any(d["metadata"]["name"] == "rel-backend-encryption" for d in docs))
row("  two renders are the same in the backend Deployment and here", True,
    len({helm("template", "rel", NEW, *SHOW)[1] for _ in range(2)}) == 1)
code, out, err = helm("template", "rel", NEW, "--is-upgrade", *SHOW)
row("  with --is-upgrade: a Secret document", False, "kind: Secret" in out)
code, out, err = helm("upgrade", "rel", NEW, DRY_RUN, "--no-hooks", "--disable-openapi-validation")
row("upgrade --dry-run (client): renders, no Secret document", (0, False), (code, "name: rel-backend-encryption\n  namespace" in out))
if HELM >= (3, 13):
    code, out, err = helm("upgrade", "rel", NEW, "--dry-run=server", "--no-hooks", "--disable-openapi-validation")
    sec = [d for d in yaml.safe_load_all(out[out.index("MANIFEST:") + 9:out.index("NOTES:")]) if d and d["metadata"]["name"] == "rel-backend-encryption"]
    row("upgrade --dry-run=server", F2, what({k: base64.b64decode(v).decode() for k, v in sec[0]["data"].items()}))

# useDefaultSecrets false renders as before, byte for byte, NOTES.txt too. Lines that differ between
# two renders of the OLD chart hold a random value (registry password and the like) and are left out.
def rendered(chart, *args):
    code, out, err = helm("install", "rel", chart, DRY_RUN, "--disable-openapi-validation", "--set", "useDefaultSecrets=false", *args)
    assert code == 0, masked(err[-300:])
    return [line for line in out.split("\n") if not line.startswith("LAST DEPLOYED: ")]


reset()
for args in ((), ("--set", "use_external_postgres=true"), ("--set", "ociArtifactService.bundledRegistry.enabled=true")):
    one, two, new = rendered(OLD, *args), rendered(OLD, *args), rendered(NEW, *args)
    assert len(one) == len(two)
    random = {i for i, (x, y) in enumerate(zip(one, two)) if x != y}
    same = len(one) == len(new) and all(x == y for i, (x, y) in enumerate(zip(one, new)) if i not in random)
    row("useDefaultSecrets false renders as before %s" % " ".join(args), True, same,
        "%d lines, %d with a random value left out" % (len(one), len(random)))

# The files that the README writes are for their owner alone
def written(*scripts):
    """The modes of the files that these commands write, each script in a shell with the usual umask."""
    shutil.rmtree(tmp / "work", ignore_errors=True)
    for script, stdin in scripts:
        play("umask 022\n" + script, *stdin)
    return [oct(f.stat().st_mode & 0o777) for f in (tmp / "work").iterdir()]


reset(); old_install(); real("upgrade", NEW)
row("a password of one's own: the two files are for their owner alone", ["0o600"] * 2, written((CHANGE[0], ())))
reset(); old_install(); set_by_hand(BOTH)
row("steps 1 to 3: the three files are for their owner alone", ["0o600"] * 3,
    written((SAVE + FILL, FORMER), ("ns=ns; release=rel; secret=$release-backend-encryption; now=again\n" + REFER, ())))

# What helm and the commands printed in every row
row("no output has a value of a pair, plain or base64, outside of the Secret", [], sorted(set(printed)))
missing = sorted(h for h in headings if not re.search(r"(?m)^##+ %s$" % re.escape(h), README))
row("the headings that notes and messages name are in README.md", ([], True), (missing, len(headings) >= 5), ", ".join(sorted(headings)))

# The former password stands only where it has to
top = subprocess.run(["git", "-C", NEW, "rev-parse", "--show-toplevel"], capture_output=True, text=True)
if top.returncode == 0 and (HERE / "former_pair_files.txt").is_file():
    listed = {line for line in (HERE / "former_pair_files.txt").read_text().splitlines() if line and not line.startswith("#")}
    found = subprocess.run(["git", "-C", top.stdout.strip(), "grep", "-lF", "-f", "-"], input=FORMER[0], capture_output=True, text=True).stdout.split("\n")
    row("the former password is in no other tracked file", [], sorted(set(found) - listed - {""}))
else:
    print("left out: the files with the former password, this is not a git checkout")

print("%d rows, %d wrong, helm %d.%d" % (rows, wrong, *HELM))
sys.exit(wrong > 0)
