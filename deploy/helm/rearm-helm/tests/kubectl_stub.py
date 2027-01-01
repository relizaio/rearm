#!/usr/bin/env python3
"""A stand-in for kubectl: the calls of the README section, and "set env", against the stand-in API
server at $STANDIN. Anything else is an error, so a changed README command shows. "set env" does what
updateEnv in kubectl does (pkg/cmd/set/helper.go, v0.34.0): the new entry replaces the whole old one.
With $KUBECTL set, the real program of that name does every call but rollout undo and rollout status,
which need the controllers of a cluster: with --server at the stand-in and an empty KUBECONFIG."""
import json
import os
import pathlib
import re
import subprocess
import sys
import urllib.error
import urllib.request

import yaml

PATHS = {"Secret": "/api/v1/namespaces/%s/secrets", "ConfigMap": "/api/v1/namespaces/%s/configmaps", "Deployment": "/apis/apps/v1/namespaces/%s/deployments"}
KINDS = {"secret": "Secret", "configmap": "ConfigMap", "deploy": "Deployment"}
# The go-templates of the README, word for word.
ENV_LIST = """{{range .spec.template.spec.containers}}{{if eq .name "NAME"}}{{range .env}}{{.name}}{{range $kind, $from := .valueFrom}} {{$kind}} {{or $from.name ""}} {{or $from.key ""}}{{else}} value{{end}}{{"\\n"}}{{end}}{{if .envFrom}}envFrom{{"\\n"}}{{end}}{{end}}{{end}}"""
PAIRS = """{{with .data}}{{or (index . "encryption-pass") ""}} {{or (index . "encryption-salt") ""}}{{"\\n"}}{{or (index . "encryption-pass-old") ""}} {{or (index . "encryption-salt-old") ""}}{{end}}"""
ONE_KEY = r'''\{\{with \.data\}\}\{\{with index \. "([^"]+)"\}\}\{\{\.\}\}\{\{end\}\}\{\{end\}\}'''
BEFORE = os.environ["HOME"] + "/deployment-before-the-patch"
opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))


def die(text):
    sys.exit("kubectl stub: " + text)


def call(method, path, obj=None, kind="application/json", missing=False):
    body = None if obj is None else json.dumps(obj).encode()
    try:
        return json.load(opener.open(urllib.request.Request(os.environ["STANDIN"] + path, method=method, data=body,
                                                            headers={"Content-Type": kind})))
    except urllib.error.HTTPError as e:
        status = json.load(e)
        if e.code == 404 and missing:
            return None
        die("Error from server (%s): %s" % (status["reason"], status["message"]))


def jsonpath(obj, path):
    m = re.fullmatch(r"\{\.data\.([a-z-]+)\}", path)
    if m:
        return (obj.get("data") or {}).get(m[1], "")
    m = re.fullmatch(r"\{\.spec\.template\.spec\.containers\[\?\(@\.name=='([^']+)'\)\]\.env\[\?\(@\.name=='([^']+)'\)\]\.value\}", path)
    if m:
        return "".join(e.get("value", "") for c in obj["spec"]["template"]["spec"]["containers"] if c["name"] == m[1]
                       for e in c.get("env") or [] if e["name"] == m[2])
    die("jsonpath " + path)


def go_template(obj, text):
    data = obj.get("data") or {}
    m = re.fullmatch(ONE_KEY, text)
    if m:
        return data.get(m[1], "")
    if text == PAIRS:
        return "%s %s\n%s %s" % tuple(data.get("encryption-" + k, "") for k in ("pass", "salt", "pass-old", "salt-old")) if data else ""
    if obj["kind"] == "Deployment" and text == ENV_LIST.replace("NAME", obj["metadata"]["name"]):
        out = ""
        for c in obj["spec"]["template"]["spec"]["containers"]:
            if c["name"] == obj["metadata"]["name"]:
                for e in c.get("env") or []:
                    kinds = sorted((e.get("valueFrom") or {}).items())
                    out += e["name"] + ("".join(" %s %s %s" % (k, f.get("name", ""), f.get("key", "")) for k, f in kinds) or " value") + "\n"
                out += "envFrom\n" if c.get("envFrom") else ""
        return out
    die("go-template " + text)


def option(name):
    return args[args.index(name) + 1]


args = sys.argv[1:]
if os.environ.get("KUBECTL") and args[2:4] not in (["rollout", "undo"], ["rollout", "status"]):
    if args[2:4] == ["patch", "deploy"]:  # for rollout undo
        pathlib.Path(BEFORE).write_text(json.dumps(call("GET", PATHS["Deployment"] % args[1] + "/" + args[4])))
    empty = pathlib.Path(os.environ["HOME"]) / "empty-kubeconfig"
    empty.touch()
    more = ["--validate=false"] if "apply" in args else []  # the stand-in serves no OpenAPI document
    sys.exit(subprocess.run([os.environ["KUBECTL"], "--server", os.environ["STANDIN"], *args, *more],
                            env={**os.environ, "KUBECONFIG": str(empty)}).returncode)
ns = None
if args[0] == "-n":
    ns, args = args[1], args[2:]
if args[0] == "get" and args[1] in KINDS:
    obj = call("GET", PATHS[KINDS[args[1]]] % ns + "/" + args[2], missing="--ignore-not-found" in args)
    out = option("-o")
    if obj is None:
        pass
    elif out == "yaml":
        print(yaml.safe_dump(obj))
    elif out.startswith("go-template="):
        print(go_template(obj, out.removeprefix("go-template=")), end="")
    else:
        print(jsonpath(obj, out.removeprefix("jsonpath=")), end="")
elif args[0] == "patch" and args[1] in KINDS:
    if args[1] == "deploy":  # for rollout undo
        pathlib.Path(BEFORE).write_text(json.dumps(call("GET", PATHS["Deployment"] % ns + "/" + args[2])))
    patch = sys.stdin if "--patch-file" in args and option("--patch-file") == "/dev/stdin" else option("-p")
    call("PATCH", PATHS[KINDS[args[1]]] % ns + "/" + args[2], yaml.safe_load(patch),
         {"merge": "application/merge-patch+json", "strategic": "application/strategic-merge-patch+json"}[option("--type")])
    print("%s/%s patched" % (args[1], args[2]))
elif args[0] == "apply" and args[1] == "-f":
    for obj in yaml.safe_load_all(sys.stdin if args[2] == "-" else open(args[2])):
        assert all(isinstance(v, str) for v in obj["data"].values()), "data must be strings"
        md = obj["metadata"]
        path = PATHS[obj["kind"]] % md["namespace"]
        md["annotations"] = {**(md.get("annotations") or {}), "kubectl.kubernetes.io/last-applied-configuration": json.dumps(obj)}
        if call("GET", path + "/" + md["name"], missing=True) is None:
            call("POST", path, obj)
            print("secret/%s created" % md["name"])
        else:
            call("PATCH", path + "/" + md["name"], obj, "application/strategic-merge-patch+json")
            print("secret/%s configured" % md["name"])
elif args[:2] == ["set", "env"]:
    name = args[2].removeprefix("deploy/")
    env = []
    if args[3].startswith("--from="):
        kind, source = args[3].removeprefix("--from=").split("/")
        env = [{"name": k, "valueFrom": {kind.replace("map", "Map") + "KeyRef": {"name": source, "key": k}}}
               for k in call("GET", PATHS[KINDS[kind]] % ns + "/" + source)["data"]]
        for e in env:  # the whole old entry goes, updateEnv
            call("PATCH", PATHS["Deployment"] % ns + "/" + name, {"spec": {"template": {"spec": {"containers": [
                {"name": name, "env": [{"name": e["name"], "$patch": "delete"}]}]}}}}, "application/strategic-merge-patch+json")
    for a in args[3:] if not env else []:
        if a.endswith("-") and "=" not in a:
            env.append({"name": a[:-1], "$patch": "delete"})
        else:
            env.append({"name": a.split("=", 1)[0], "value": a.split("=", 1)[1], "valueFrom": None})
    call("PATCH", PATHS["Deployment"] % ns + "/" + name,
         {"spec": {"template": {"spec": {"containers": [{"name": name, "env": env}]}}}}, "application/strategic-merge-patch+json")
elif args[:2] in (["rollout", "restart"], ["rollout", "status"]):
    pass
elif args[:2] == ["rollout", "undo"]:
    call("PUT", PATHS["Deployment"] % ns + "/" + args[2].removeprefix("deploy/"), json.loads(pathlib.Path(BEFORE).read_text()))
elif args[:2] == ["delete", "secret"]:
    call("DELETE", PATHS["Secret"] % ns + "/" + args[2])
else:
    die(" ".join(args[:3]))
