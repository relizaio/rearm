#!/usr/bin/env python3
"""A small stand-in for a Kubernetes API server, for check_keycloak_admin.py: helm install,
upgrade, rollback, uninstall and lookup run against it on a machine without a cluster.

It is an object store with discovery documents. It runs no controller: no pod
starts, no volume claim is made, no SealedSecret is unsealed. It has no
admission, no validation and no RBAC. A patch is a recursive merge (lists
replaced, keys starting with "$" dropped); a server-side apply replaces the
object. For a Secret that is what Kubernetes does; conclude nothing from it
for other kinds. It serves no OpenAPI document, so helm needs
--disable-openapi-validation, and --no-hooks for a chart with hooks.

Usage: from fake_kube_api import start; server, url = start()   (a free port of 127.0.0.1)
Beside the API: GET /_log (the requests so far), POST /_reset (empties the store).
"""
import base64
import json
import threading
import time
import urllib.parse
import uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

import yaml

CORE = [("secrets", "Secret", True), ("configmaps", "ConfigMap", True), ("services", "Service", True),
        ("persistentvolumeclaims", "PersistentVolumeClaim", True), ("serviceaccounts", "ServiceAccount", True),
        ("pods", "Pod", True), ("namespaces", "Namespace", False), ("events", "Event", True)]
GROUPS = {
    "apps/v1": [("statefulsets", "StatefulSet", True), ("deployments", "Deployment", True), ("daemonsets", "DaemonSet", True)],
    "batch/v1": [("cronjobs", "CronJob", True), ("jobs", "Job", True)],
    "networking.k8s.io/v1": [("networkpolicies", "NetworkPolicy", True), ("ingresses", "Ingress", True)],
    "policy/v1": [("poddisruptionbudgets", "PodDisruptionBudget", True)],
    "rbac.authorization.k8s.io/v1": [("roles", "Role", True), ("rolebindings", "RoleBinding", True)],
    "autoscaling/v2": [("horizontalpodautoscalers", "HorizontalPodAutoscaler", True)],
    "bitnami.com/v1alpha1": [("sealedsecrets", "SealedSecret", True)],
    "traefik.io/v1alpha1": [("ingressroutes", "IngressRoute", True), ("middlewares", "Middleware", True)],
    "traefik.containo.us/v1alpha1": [("ingressroutes", "IngressRoute", True), ("middlewares", "Middleware", True)],
}
VERBS = ["create", "delete", "get", "list", "patch", "update", "watch"]
STORE = {}          # path (without query) -> object
LOCK = threading.Lock()
RV = [0]
LOG = []


def pb_varint(buf, i):
    """(value, next index) of the varint at i."""
    value = shift = 0
    while True:
        byte = buf[i]
        i += 1
        value |= (byte & 0x7F) << shift
        shift += 7
        if byte < 0x80:
            return value, i


def pb_fields(buf):
    """Yield (field number, wire type, value) of one protobuf message."""
    i = 0
    while i < len(buf):
        key, i = pb_varint(buf, i)
        number, wire = key >> 3, key & 7
        if wire == 0:
            value, i = pb_varint(buf, i)
        elif wire in (1, 2, 5):
            size = 8 if wire == 1 else 4
            if wire == 2:
                size, i = pb_varint(buf, i)
            value = buf[i:i + size]
            i += size
        else:
            raise ValueError("wire type %d" % wire)
        yield number, wire, value


def pb_map(entries, binary=False):
    out = {}
    for e in entries:
        k = v = b""
        for num, _, val in pb_fields(e):
            if num == 1:
                k = val
            elif num == 2:
                v = val
        out[k.decode()] = base64.b64encode(v).decode() if binary else v.decode()
    return out


def pb_secret(raw):
    """Decode a Secret sent in the Kubernetes protobuf envelope (helm 4 stores its
    release records that way). Only the fields a Secret made by helm carries."""
    assert raw[:4] == b"k8s\x00"
    inner = b""
    for num, _, val in pb_fields(raw[4:]):
        if num == 2:
            inner = val
    obj = {"apiVersion": "v1", "kind": "Secret", "metadata": {}}
    data = []
    for num, _, val in pb_fields(inner):
        if num == 1:
            labels, ann = [], []
            for n2, _, v2 in pb_fields(val):
                if n2 == 1:
                    obj["metadata"]["name"] = v2.decode()
                elif n2 == 3:
                    obj["metadata"]["namespace"] = v2.decode()
                elif n2 == 11:
                    labels.append(v2)
                elif n2 == 12:
                    ann.append(v2)
            if labels:
                obj["metadata"]["labels"] = pb_map(labels)
            if ann:
                obj["metadata"]["annotations"] = pb_map(ann)
        elif num == 2:
            data.append(val)
        elif num == 3:
            obj["type"] = val.decode()
    if data:
        obj["data"] = pb_map(data, binary=True)
    return obj


def reslist(gv, items):
    return {"kind": "APIResourceList", "apiVersion": "v1", "groupVersion": gv,
            "resources": [{"name": n, "singularName": k.lower(), "namespaced": ns, "kind": k, "verbs": VERBS}
                          for n, k, ns in items]}


def merge(dst, patch):
    for k, v in patch.items():
        if k.startswith("$"):
            continue
        if v is None:
            dst.pop(k, None)
        elif isinstance(v, dict) and isinstance(dst.get(k), dict):
            merge(dst[k], v)
        else:
            dst[k] = strip(v)
    return dst


def strip(v):
    if isinstance(v, dict):
        return {k: strip(x) for k, x in v.items() if not k.startswith("$") and x is not None}
    if isinstance(v, list):
        return [strip(x) for x in v]
    return v


def kind_of(path):
    parts = path.strip("/").split("/")
    if parts[0] == "api":
        gv, rest, table = "v1", parts[2:], CORE
    else:
        gv, rest, table = parts[1] + "/" + parts[2], parts[3:], GROUPS.get(parts[1] + "/" + parts[2], [])
    if rest and rest[0] == "namespaces" and len(rest) >= 3:
        res = rest[2]
    else:
        res = rest[0] if rest else ""
    for n, k, _ in table:
        if n == res:
            return gv, k
    return gv, "Unknown"


class H(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    disable_nagle_algorithm = True      # header and body are two writes; without it each answer waits 40 ms

    def log_message(self, *a):
        pass

    def send(self, code, obj):
        body = json.dumps(obj).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def status(self, code, reason, msg):
        self.send(code, {"kind": "Status", "apiVersion": "v1", "metadata": {}, "status": "Failure",
                         "message": msg, "reason": reason, "code": code})

    def body(self):
        n = int(self.headers.get("Content-Length") or 0)
        raw = self.rfile.read(n) if n else b""
        if not raw:
            return {}
        if raw[:4] == b"k8s\x00":
            return pb_secret(raw)
        try:
            return json.loads(raw)
        except ValueError:
            return yaml.safe_load(raw)

    def route(self):
        u = urllib.parse.urlsplit(self.path)
        return u.path.rstrip("/"), urllib.parse.parse_qs(u.query)

    def stamp(self, obj, path, new):
        gv, kind = kind_of(path)
        obj.setdefault("apiVersion", gv)
        obj.setdefault("kind", kind)
        md = obj.setdefault("metadata", {})
        RV[0] += 1
        md["resourceVersion"] = str(RV[0])
        if new:
            md["uid"] = str(uuid.uuid4())
            md["creationTimestamp"] = time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())
        md.pop("managedFields", None)
        return obj

    def do_GET(self):
        path, q = self.route()
        LOG.append(("GET", self.path))
        if path == "/_log":
            return self.send(200, LOG)
        if path == "/version":
            return self.send(200, {"major": "1", "minor": "29", "gitVersion": "v1.29.0", "platform": "linux/amd64"})
        if path == "/api":
            return self.send(200, {"kind": "APIVersions", "versions": ["v1"]})
        if path == "/apis":
            gs = []
            for gv in GROUPS:
                g, v = gv.split("/")
                e = {"groupVersion": gv, "version": v}
                gs.append({"name": g, "versions": [e], "preferredVersion": e})
            return self.send(200, {"kind": "APIGroupList", "apiVersion": "v1", "groups": gs})
        if path == "/api/v1":
            return self.send(200, reslist("v1", CORE))
        if path.startswith("/apis/") and path[6:] in GROUPS:
            return self.send(200, reslist(path[6:], GROUPS[path[6:]]))
        if not (path.startswith("/api/") or path.startswith("/apis/")):
            return self.status(404, "NotFound", "%s not served" % path)
        with LOCK:
            if path in STORE:
                return self.send(200, STORE[path])
            # a collection?
            gv, kind = kind_of(path + "/x")
            last = path.rsplit("/", 1)[-1]
            names = [n for n, _, _ in CORE] + [n for t in GROUPS.values() for n, _, _ in t]
            if last in names:
                sel = {}
                for part in (q.get("labelSelector", [""])[0]).split(","):
                    if "=" in part:
                        k, v = part.split("=", 1)
                        sel[k.rstrip("=!")] = v.lstrip("=")
                items = []
                for p, o in STORE.items():
                    if p.rsplit("/", 1)[0] == path:
                        labels = (o.get("metadata") or {}).get("labels") or {}
                        if all(labels.get(k) == v for k, v in sel.items()):
                            items.append(o)
                return self.send(200, {"kind": kind + "List", "apiVersion": gv,
                                       "metadata": {"resourceVersion": str(RV[0])}, "items": items})
        return self.status(404, "NotFound", "%s not found" % path)

    def do_POST(self):
        path, q = self.route()
        LOG.append(("POST", self.path))
        if path == "/_reset":
            with LOCK:
                STORE.clear()
                del LOG[:]
            return self.send(200, {})
        obj = self.body()
        name = (obj.get("metadata") or {}).get("name")
        key = path + "/" + str(name)
        with LOCK:
            if key in STORE:
                return self.status(409, "AlreadyExists", "%s already exists" % key)
            STORE[key] = self.stamp(obj, key, True)
            return self.send(201, STORE[key])

    def do_PUT(self):
        path, q = self.route()
        LOG.append(("PUT", self.path))
        obj = self.body()
        with LOCK:
            if path not in STORE:
                return self.status(404, "NotFound", "%s not found" % path)
            old = STORE[path]
            obj.setdefault("metadata", {})["uid"] = old["metadata"].get("uid")
            obj["metadata"]["creationTimestamp"] = old["metadata"].get("creationTimestamp")
            STORE[path] = self.stamp(obj, path, False)
            return self.send(200, STORE[path])

    def do_PATCH(self):
        path, q = self.route()
        ct = self.headers.get("Content-Type", "")
        LOG.append(("PATCH " + ct, self.path))
        patch = self.body()
        with LOCK:
            if "apply-patch" in ct:
                new = path not in STORE
                if not new:
                    old = STORE[path]
                    patch.setdefault("metadata", {})["uid"] = old["metadata"].get("uid")
                    patch["metadata"]["creationTimestamp"] = old["metadata"].get("creationTimestamp")
                STORE[path] = self.stamp(strip(patch), path, new)
                return self.send(201 if new else 200, STORE[path])
            if path not in STORE:
                return self.status(404, "NotFound", "%s not found" % path)
            if "json-patch" in ct:
                return self.status(415, "UnsupportedMediaType", "json patch not modelled")
            STORE[path] = self.stamp(merge(STORE[path], patch), path, False)
            return self.send(200, STORE[path])

    def do_DELETE(self):
        path, q = self.route()
        LOG.append(("DELETE", self.path))
        self.body()
        with LOCK:
            if path in STORE:
                obj = STORE.pop(path)
                return self.send(200, obj)
        return self.status(404, "NotFound", "%s not found" % path)


def start():
    """Serve on a free port of 127.0.0.1 in a thread of this process; returns the server and its URL."""
    server = ThreadingHTTPServer(("127.0.0.1", 0), H)
    server.daemon_threads = True
    threading.Thread(target=server.serve_forever, daemon=True).start()
    return server, "http://127.0.0.1:%d" % server.server_address[1]
