#!/usr/bin/env python3
"""IDT-2: checks the internal Dependency-Track resources of a rendered chart.

Usage: helm template ... | check_dtrack.py EXPECTED_INSTANCES [FILE] [options]

EXPECTED_INSTANCES is the comma-separated list of the instance names the
render must hold, in list order; empty ('') for none. FILE is helm template
output (stdin when absent).

With no instance: no resource whose name contains -dtrack- and no backend
env name that starts with RELIZAPROP_INTERNAL_DTRACK.

Per expected instance N (release R read from the backend Deployment):
- the resources of the design (Deployment and Service R-dtrack-N-api, claim
  R-dtrack-N-files with --files pvc, StatefulSet and Service
  R-dtrack-N-postgres, the two Secrets per --mode, NetworkPolicies
  R-dtrack-N-api and R-dtrack-N-postgres), each with the chart labels;
- the API Service and the PostgreSQL Service are of type ClusterIP and
  not headless (no clusterIP and no publishNotReadyAddresses field, so the
  cluster assigns each a cluster IP; check C-1), the API Service with the
  one port 8080; no Ingress, IngressRoute or HTTPRoute mentions a -dtrack-
  name;
- the API pod: env (the ten variables in order, credentials as ${file::}
  references, telemetry "false"), probes, security context, service account
  token off, Recreate with 1 replica, the non-root wait-for-postgres init
  container, secret volumes and mounts, /data per --files;
- the PostgreSQL pod: POSTGRES_PASSWORD from R-dtrack-N-db, its volume, the
  volumeClaimTemplate in the form the API server stores it;
- every image of the two pods is pinned by digest;
- the Secrets per --mode (generated: keep annotation, 32-character password,
  a kek of 32 bytes; plaintext and sealed: the values of --secrets-from;
  none: nothing rendered while the pods reference both names);
- no rendered document carries a value: for a Trivy or GitHub variable but
  the two flags *_SECRET_SET ("true"), and only the backend container names
  one;
- the backend container: exactly one RELIZAPROP_INTERNAL_DTRACK_INSTANCES
  with the expected name=url pairs, the Trivy references per --trivy and the
  GitHub token per --github and --github-key, each as an optional reference
  after a flag that says that a Secret is named, no repeated env name, no
  reference to the instance Secrets; no TRIVY or GITHUB env on the
  Dependency-Track pods;
- the policies: ingress-only, each selects exactly its own pod template; the
  API policy's first rule admits only pod-selector peers matching the
  backend pod template and no other, on 8080 only; the postgres policy's
  first rule only the API pod template of the same instance, on 5432; no
  rule names port 9000; the rules after the first are exactly the
  networkPolicy.<api|postgres>.extraIngress of the values file given with
  --extra-ingress (none without it);
  without --egress no egress policy; with --egress VALUES_FILE also
  R-dtrack-N-api-egress and R-dtrack-N-postgres-egress, policyTypes Egress
  only, each selecting exactly its own pod: the API one with, in order, the
  DNS rule, the database pod of the same instance on 5432, the public rule
  and the api.egress.extraEgress of that file, the database one with exactly
  its postgres.egress.extraEgress;
  with --np-off no NetworkPolicy but the Dependency-Track ones;
- the API container has exactly one EXTRA_JAVA_OPTIONS, a plain value whose
  first word is -Djdk.virtualThreadScheduler.parallelism=16. With --ip-family
  IPv4 (the default) its last word is -Djava.net.preferIPv4Stack=true, which
  nothing else names, and the database container has POSTGRESQL_EXTRA_FLAGS =
  -c listen_addresses=0.0.0.0. With --ip-family any neither is there, unless
  the --extra-env file names the property. No env name occurs twice on the
  API container. With --extra-env VALUES_FILE the entries after the chart's
  ten are the apiServer.extraEnv of that file (the instance's own list where
  it has one), its EXTRA_JAVA_OPTIONS combined with the chart's options;
- the liveness probe: every 15 s, 5 s for an answer, and the failures of
  --liveness-threshold (default 21; one number for all instances, or one per
  instance, comma-separated); readiness 3 failures, startup 60.

Prints OK or the failures; exit 1 on any failure. Needs PyYAML.
"""
import argparse
import base64
import sys
import yaml

ap = argparse.ArgumentParser()
ap.add_argument('instances')
ap.add_argument('file', nargs='?')
ap.add_argument('--mode', default='generated', choices=['generated', 'plaintext', 'sealed', 'none'])
ap.add_argument('--scope', default='namespace-wide', choices=['namespace-wide', 'cluster-wide', 'strict'])
ap.add_argument('--files', default='pvc', choices=['pvc', 'emptyDir'])
ap.add_argument('--trivy', default='', help='expected trivy.existingSecret (empty: no Trivy variable)')
ap.add_argument('--github', default='', help='expected github.existingSecret (empty: no GitHub variable)')
ap.add_argument('--github-key', default='token', help='expected key of the token in the Secret of --github')
ap.add_argument('--secrets-from', default='', help='values file holding the instances secrets (plaintext, sealed)')
ap.add_argument('--np-off', action='store_true', help='rendered with networkPolicy.enabled=false')
ap.add_argument('--extra-ingress', default='', help='values file whose dependencyTrack.networkPolicy.*.extraIngress the policies must append')
ap.add_argument('--egress', default='', help='values file whose dependencyTrack.networkPolicy.*.egress the egress policies must render')
ap.add_argument('--ip-family', default='IPv4', choices=['IPv4', 'any'], help='dependencyTrack.ipFamily of the render')
ap.add_argument('--extra-env', default='', help='values file whose apiServer.extraEnv the API containers must carry')
ap.add_argument('--liveness-threshold', default='21', help='expected failureThreshold of the liveness probe: one number, or one per instance')
args = ap.parse_args()

expected = [n for n in args.instances.split(',') if n]
src = open(args.file) if args.file else sys.stdin
docs = [d for d in yaml.safe_load_all(src) if isinstance(d, dict)]
liveness = [int(x) for x in args.liveness_threshold.split(',')]
liveness = dict(zip(expected, liveness * len(expected) if len(liveness) == 1 else liveness))

failures = 0


def fail(msg):
    global failures
    failures += 1
    print('FAIL', msg)


def find(kind, name):
    hit = [d for d in docs if d.get('kind') == kind and d['metadata']['name'] == name]
    return hit[0] if len(hit) == 1 else None


def pod_templates():
    out = []
    for d in docs:
        kind = d.get('kind')
        tpl = None
        if kind in ('Deployment', 'StatefulSet', 'DaemonSet', 'Job'):
            tpl = d['spec']['template']
        elif kind == 'CronJob':
            tpl = d['spec']['jobTemplate']['spec']['template']
        if tpl:
            out.append(('%s/%s' % (kind, d['metadata']['name']), (tpl.get('metadata') or {}).get('labels') or {}))
    return out


def match(sel, labels):
    if set(sel.keys()) - {'matchLabels'}:
        return False
    ml = sel.get('matchLabels') or {}
    return bool(ml) and all(labels.get(k) == v for k, v in ml.items())


def env_of(container):
    return container.get('env') or []


backends = [d for d in docs if d.get('kind') == 'Deployment' and d['metadata']['name'].endswith('-backend')
            and not d['metadata']['name'].endswith('-rebom-backend')]
if len(backends) != 1:
    fail('expected one backend Deployment, found %d' % len(backends))
    print('FAILED: %d' % failures)
    sys.exit(1)
backend = backends[0]
release = backend['metadata']['name'][:-len('-backend')]
backend_pod = backend['spec']['template']['spec']
backend_c = backend_pod['containers'][0]
backend_env = env_of(backend_c)
backend_names = [e.get('name') for e in backend_env]
repeated = sorted({n for n in backend_names if backend_names.count(n) > 1})
if repeated:
    fail('backend: env names repeated: %s' % repeated)
dt_env = [e for e in backend_env if str(e.get('name', '')).startswith('RELIZAPROP_INTERNAL_DTRACK')]
pods = pod_templates()
pols = [d for d in docs if d.get('kind') == 'NetworkPolicy']

if not expected:
    names = sorted('%s/%s' % (d.get('kind'), d['metadata']['name']) for d in docs
                   if '-dtrack-' in str(d.get('metadata', {}).get('name', '')))
    if names:
        fail('no instance expected, found %s' % names)
    if dt_env:
        fail('no instance expected, backend has %s' % [e['name'] for e in dt_env])
    print('OK (no instance)' if not failures else 'FAILED: %d' % failures)
    sys.exit(1 if failures else 0)

# --- backend contract (REQ-208)
pairs = ','.join('%s=http://%s-dtrack-%s-api:8080' % (n, release, n) for n in expected)
inst_env = [e for e in backend_env if e.get('name') == 'RELIZAPROP_INTERNAL_DTRACK_INSTANCES']
if len(inst_env) != 1:
    fail('backend: %d RELIZAPROP_INTERNAL_DTRACK_INSTANCES entries, expected 1' % len(inst_env))
elif inst_env[0] != {'name': 'RELIZAPROP_INTERNAL_DTRACK_INSTANCES', 'value': pairs}:
    fail('backend: RELIZAPROP_INTERNAL_DTRACK_INSTANCES is %r, expected value %r' % (inst_env[0], pairs))
T = 'RELIZAPROP_INTERNAL_DTRACK_'
# What the backend is given for the scanners, in order: a flag that a Secret is named, then its keys. The references are
# optional: a wrong name or key does not keep the pod from starting, and the flag tells the backend that a value is missing.
wanted = []
for word, secret, keys in (('TRIVY', args.trivy, (('TRIVY_URL', 'url'), ('TRIVY_TOKEN', 'token'))),
                           ('GITHUB', args.github, (('GITHUB_TOKEN', args.github_key),))):
    if secret:
        wanted.append({'name': T + word + '_SECRET_SET', 'value': 'true'})
        wanted += [{'name': T + var, 'valueFrom': {'secretKeyRef': {'name': secret, 'key': key, 'optional': True}}}
                   for var, key in keys]
SCANNER_WORDS = ('TRIVY', 'GITHUB')
FLAG_NAMES = (T + 'TRIVY_SECRET_SET', T + 'GITHUB_SECRET_SET')


def names_scanner(name):
    return isinstance(name, str) and any(w in name for w in SCANNER_WORDS)


scanner_env = [e for e in backend_env if names_scanner(e.get('name'))]
if scanner_env != wanted:
    fail('backend: the Trivy and GitHub variables are %s, expected exactly %s' % (scanner_env, wanted))


def walk(node, path):
    if isinstance(node, dict):
        yield node, path
        for k, v in node.items():
            yield from walk(v, path + [str(k)])
    elif isinstance(node, list):
        for i, v in enumerate(node):
            yield from walk(v, path + [str(i)])


# R-5: no rendered document anywhere carries a value: for a Trivy or GitHub
# variable but the two flags, and none but the backend container names one.
backend_ids = {id(e) for e in backend_env}
for d in docs:
    for node, path in walk(d, []):
        nm = node.get('name')
        if names_scanner(nm) and ('value' in node or 'valueFrom' in node):
            where = '%s/%s %s' % (d.get('kind'), d['metadata'].get('name'), '.'.join(path))
            if 'value' in node and nm not in FLAG_NAMES:
                fail('%s: %s has a value:' % (where, nm))
            if id(node) not in backend_ids:
                fail('%s: %s outside the backend container' % (where, nm))
if {e.get('name') for e in dt_env} - {T + 'INSTANCES'} - {e['name'] for e in wanted}:
    fail('backend: unknown RELIZAPROP_INTERNAL_DTRACK variables %s' % [e.get('name') for e in dt_env])
backend_text = yaml.safe_dump(backend)
for n in expected:
    for s in ('db', 'kek'):
        if '%s-dtrack-%s-%s' % (release, n, s) in backend_text:
            fail('backend Deployment references Secret %s-dtrack-%s-%s' % (release, n, s))

# --- no route from outside (REQ-200, 3.2)
for d in docs:
    if d.get('kind') in ('Ingress', 'IngressRoute', 'HTTPRoute') and '-dtrack-' in yaml.safe_dump(d):
        fail('%s/%s names or targets a -dtrack- resource' % (d['kind'], d['metadata']['name']))
expected_names = {'%s-dtrack-%s' % (release, n) for n in expected}
for d in docs:
    nm = str(d['metadata'].get('name', ''))
    if '-dtrack-' in nm and not any(nm.startswith(b + '-') for b in expected_names):
        fail('%s/%s belongs to no expected instance' % (d.get('kind'), nm))


def labels_ok(d):
    lab = d['metadata'].get('labels') or {}
    for k in ('helm.sh/chart', 'app.kubernetes.io/instance', 'app.kubernetes.io/managed-by'):
        if k not in lab:
            fail('%s/%s: label %s missing (rearm.labels)' % (d['kind'], d['metadata']['name'], k))


extra_np = {}
if args.extra_ingress:
    with open(args.extra_ingress) as f:
        extra_np = ((yaml.safe_load(f) or {}).get('dependencyTrack') or {}).get('networkPolicy') or {}

egress_np = {}
if args.egress:
    with open(args.egress) as f:
        egress_np = ((yaml.safe_load(f) or {}).get('dependencyTrack') or {}).get('networkPolicy') or {}

IPV4_PROP = 'java.net.preferIPv4Stack'
IPV4_FLAG = '-D%s=true' % IPV4_PROP
THREADS_FLAG = '-Djdk.virtualThreadScheduler.parallelism=16'
PG_FLAGS = {'name': 'POSTGRESQL_EXTRA_FLAGS', 'value': '-c listen_addresses=0.0.0.0'}

extra_env = {}
if args.extra_env:
    with open(args.extra_env) as f:
        dt_vals = (yaml.safe_load(f) or {}).get('dependencyTrack') or {}
    for e in dt_vals.get('instances') or []:
        own = e.get('apiServer') or {}
        extra_env[e['name']] = (own if 'extraEnv' in own else dt_vals.get('apiServer') or {}).get('extraEnv') or []


def with_chart_options(entries, ip_family):
    """The entries the chart must render: its options around the text of EXTRA_JAVA_OPTIONS, or an entry of its own first."""
    def around(text):
        return ' '.join(x for x in (THREADS_FLAG, text, IPV4_FLAG if ip_family == 'IPv4' else '') if x)
    if not any(e.get('name') == 'EXTRA_JAVA_OPTIONS' for e in entries):
        return [{'name': 'EXTRA_JAVA_OPTIONS', 'value': around('')}] + entries
    return [{'name': e['name'], 'value': around((e.get('value') or '').strip())}
            if e.get('name') == 'EXTRA_JAVA_OPTIONS' else e for e in entries]


secret_values = {}
if args.secrets_from:
    with open(args.secrets_from) as f:
        vals = yaml.safe_load(f)
    for e in vals['dependencyTrack']['instances']:
        secret_values[e['name']] = e.get('secrets') or {}

FILE_ENV = [
    ('DT_DATASOURCE_URL', None),
    ('DT_DATASOURCE_USERNAME', '${file::/etc/dt/secrets/db/username}'),
    ('DT_DATASOURCE_PASSWORD', '${file::/etc/dt/secrets/db/password}'),
    ('DT_SECRET_MANAGEMENT_PROVIDER', 'database'),
    ('DT_SECRET_MANAGEMENT_DATABASE_KEK', '${file::/etc/dt/secrets/sm/database/kek/kek}'),
    ('DT_FILE_STORAGE_PROVIDER', 'local'),
    ('DT_FILE_STORAGE_LOCAL_DIRECTORY', '/data'),
    ('DT_MANAGEMENT_PORT', '9000'),
    ('DT_METRICS_ENABLED', 'false'),
    ('DT_TELEMETRY_SUBMISSION_DEFAULT_ENABLED', 'false'),
]

for n in expected:
    base = '%s-dtrack-%s' % (release, n)
    api_labels = None
    pg_labels = None
    # --- resources (3.2)
    want = [('Deployment', base + '-api'), ('Service', base + '-api'), ('StatefulSet', base + '-postgres'),
            ('Service', base + '-postgres'), ('NetworkPolicy', base + '-api'), ('NetworkPolicy', base + '-postgres')]
    if args.egress:
        want += [('NetworkPolicy', base + '-api-egress'), ('NetworkPolicy', base + '-postgres-egress')]
    if args.files == 'pvc':
        want.append(('PersistentVolumeClaim', base + '-files'))
    if args.mode in ('generated', 'plaintext'):
        want += [('Secret', base + '-db'), ('Secret', base + '-kek')]
    elif args.mode == 'sealed':
        want += [('SealedSecret', base + '-db'), ('SealedSecret', base + '-kek')]
    for kind, name in want:
        d = find(kind, name)
        if d is None:
            fail('%s/%s missing or rendered more than once' % (kind, name))
        else:
            labels_ok(d)
    have = sorted((d['kind'], d['metadata']['name']) for d in docs if d['metadata']['name'].startswith(base + '-'))
    if have != sorted(want):
        fail('%s: resources %s, expected %s' % (n, have, sorted(want)))

    # --- API Service
    svc = find('Service', base + '-api')
    if svc:
        spec = svc['spec']
        if spec.get('type') != 'ClusterIP':
            fail('%s: Service type %s, expected ClusterIP' % (svc['metadata']['name'], spec.get('type')))
        # C-1: a Service with a cluster IP of its own, which the cluster assigns: not headless, and
        # no address published before the pod is ready
        if 'clusterIP' in spec or 'publishNotReadyAddresses' in spec:
            fail('%s: clusterIP %r publishNotReadyAddresses %r, expected neither field (a Service with a cluster IP)'
                 % (svc['metadata']['name'], spec.get('clusterIP'), spec.get('publishNotReadyAddresses')))
        ports = spec.get('ports') or []
        if len(ports) != 1 or ports[0].get('port') != 8080 or ports[0].get('targetPort') not in ('web', 8080):
            fail('%s: ports %s, expected exactly 8080 to web' % (svc['metadata']['name'], ports))

    # --- API Deployment (REQ-202, REQ-205, REQ-207)
    dep = find('Deployment', base + '-api')
    if dep:
        spec = dep['spec']
        if spec.get('replicas') != 1 or (spec.get('strategy') or {}).get('type') != 'Recreate':
            fail('%s: replicas %s strategy %s, expected 1 and Recreate' % (base, spec.get('replicas'), spec.get('strategy')))
        api_labels = spec['template']['metadata']['labels']
        want_l = {'name': 'rearm-dtrack-api', 'dtrack-instance': n, 'app.kubernetes.io/instance': release}
        if any(api_labels.get(k) != v for k, v in want_l.items()) or spec['selector']['matchLabels'] != api_labels:
            fail('%s: pod labels %s / selector %s' % (base, api_labels, spec['selector']['matchLabels']))
        pod = spec['template']['spec']
        if pod.get('automountServiceAccountToken') is not False:
            fail('%s: automountServiceAccountToken is not false' % base)
        if pod.get('enableServiceLinks') is not False:
            fail('%s: enableServiceLinks is not false' % base)
        if (pod.get('securityContext') or {}).get('fsGroup') != 1000:
            fail('%s: pod fsGroup is not 1000' % base)
        if 'serviceAccountName' in pod:
            fail('%s: sets a serviceAccountName' % base)
        inits = pod.get('initContainers') or []
        if [c.get('name') for c in inits] != ['wait-for-postgres']:
            fail('%s: init containers %s, expected [wait-for-postgres]' % (base, [c.get('name') for c in inits]))
        else:
            sc = inits[0].get('securityContext') or {}
            if sc.get('runAsNonRoot') is not True or sc.get('runAsUser') != 65534 or sc.get('readOnlyRootFilesystem') is not True \
                    or sc.get('allowPrivilegeEscalation') is not False or (sc.get('capabilities') or {}).get('drop') != ['ALL']:
                fail('%s: wait-for-postgres security context %s' % (base, sc))
            if '%s-postgres 5432' % base not in ' '.join(inits[0].get('command') or []):
                fail('%s: wait-for-postgres does not wait for %s-postgres 5432' % (base, base))
        cs = pod.get('containers') or []
        if [c.get('name') for c in cs] != ['api-server']:
            fail('%s: containers %s, expected [api-server]' % (base, [c.get('name') for c in cs]))
        for c in inits + cs:
            if '@sha256:' not in str(c.get('image')):
                fail('%s: image %s of %s is not pinned by digest' % (base, c.get('image'), c.get('name')))
            for e in env_of(c):
                if names_scanner(e.get('name')):
                    fail('%s: container %s has %s' % (base, c.get('name'), e.get('name')))
        if cs:
            c = cs[0]
            ports = {p.get('name'): p.get('containerPort') for p in c.get('ports') or []}
            if ports != {'web': 8080, 'management': 9000}:
                fail('%s: ports %s' % (base, ports))
            env = env_of(c)
            head = env[:len(FILE_ENV)]
            for i, (var, val) in enumerate(FILE_ENV):
                if val is None:
                    val = 'jdbc:postgresql://%s-postgres:5432/postgres?reWriteBatchedInserts=true' % base
                if i >= len(head) or head[i] != {'name': var, 'value': val}:
                    fail('%s: env[%d] is %s, expected %s=%r' % (base, i, head[i] if i < len(head) else None, var, val))
            for e in env:
                if e.get('name') in ('DT_DATASOURCE_USERNAME', 'DT_DATASOURCE_PASSWORD', 'DT_SECRET_MANAGEMENT_DATABASE_KEK'):
                    if not str(e.get('value', '')).startswith('${file::') or 'valueFrom' in e:
                        fail('%s: %s is not a ${file::} reference' % (base, e.get('name')))
            # java options, and listeners: IPv4 only, or every family. No message prints an env value.
            env_names = [e.get('name') for e in env]
            twice = sorted({str(x) for x in env_names if env_names.count(x) > 1})
            if twice:
                fail('%s: env names repeated: %s' % (base, twice))
            named = [e.get('name') for e in env if IPV4_PROP in str(e.get('value', ''))]
            opts = [e for e in env if e.get('name') == 'EXTRA_JAVA_OPTIONS']
            plain = None
            if len(opts) != 1:
                fail('%s: %d EXTRA_JAVA_OPTIONS entries, expected 1' % (base, len(opts)))
            elif 'valueFrom' in opts[0] or not isinstance(opts[0].get('value'), str):
                fail('%s: EXTRA_JAVA_OPTIONS is not a plain value' % base)
            else:
                plain = opts[0]['value']
                if plain.split()[:1] != [THREADS_FLAG]:
                    fail('%s: EXTRA_JAVA_OPTIONS does not begin with %s' % (base, THREADS_FLAG))
            if args.ip_family == 'IPv4':
                if plain is not None and (plain.split()[-1:] != [IPV4_FLAG] or plain.count(IPV4_PROP) != 1):
                    fail('%s: EXTRA_JAVA_OPTIONS does not end with the one mention of %s' % (base, IPV4_FLAG))
                if named != ['EXTRA_JAVA_OPTIONS']:
                    fail('%s: %s is named by %s, expected EXTRA_JAVA_OPTIONS alone' % (base, IPV4_PROP, named))
            else:
                own = [e.get('name') for e in extra_env.get(n, []) if IPV4_PROP in str(e.get('value', ''))]
                if named != own:
                    fail('%s: %s is named by %s, expected %s' % (base, IPV4_PROP, named, own))
            if args.extra_env:
                want_env = with_chart_options(extra_env.get(n, []), args.ip_family)
                if env[len(FILE_ENV):] != want_env:
                    fail('%s: the env entries %s after the chart\'s ten are not those of the values file: %s'
                         % (base, env_names[len(FILE_ENV):], [e.get('name') for e in want_env]))
            sc = c.get('securityContext') or {}
            want_sc = {'allowPrivilegeEscalation': False, 'runAsNonRoot': True, 'readOnlyRootFilesystem': True}
            if any(sc.get(k) is not v for k, v in want_sc.items()) or (sc.get('capabilities') or {}).get('drop') != ['ALL'] \
                    or (sc.get('seccompProfile') or {}).get('type') != 'RuntimeDefault':
                fail('%s: api-server security context %s' % (base, sc))
            probes = {'startupProbe': '/health/started', 'livenessProbe': '/health/live', 'readinessProbe': '/health/ready'}
            for k, path in probes.items():
                g = (c.get(k) or {}).get('httpGet') or {}
                if g.get('path') != path or g.get('port') != 'management':
                    fail('%s: %s is %s, expected GET %s on management' % (base, k, c.get(k), path))
            for k, numbers in (('startupProbe', (30, 5, 60)), ('livenessProbe', (15, 5, liveness.get(n))), ('readinessProbe', (5, 5, 3))):
                have = tuple((c.get(k) or {}).get(x) for x in ('periodSeconds', 'timeoutSeconds', 'failureThreshold'))
                if have != numbers:
                    fail('%s: %s has period, timeout and failures %s, expected %s' % (base, k, have, numbers))
            mounts = {m['mountPath']: m for m in c.get('volumeMounts') or []}
            vols = {v['name']: v for v in pod.get('volumes') or []}
            for path, vol, secret in (('/etc/dt/secrets/db', None, base + '-db'),
                                      ('/etc/dt/secrets/sm/database/kek', None, base + '-kek')):
                m = mounts.get(path)
                v = vols.get(m['name']) if m else None
                if not m or m.get('readOnly') is not True or not v or (v.get('secret') or {}).get('secretName') != secret \
                        or (v.get('secret') or {}).get('defaultMode') != 0o444:
                    fail('%s: %s is not Secret %s mounted read-only with mode 0444' % (base, path, secret))
            m = mounts.get('/tmp')
            if not m or 'emptyDir' not in vols.get(m['name'], {}):
                fail('%s: /tmp is not an emptyDir' % base)
            m = mounts.get('/data')
            v = vols.get(m['name'], {}) if m else {}
            if args.files == 'pvc':
                if (v.get('persistentVolumeClaim') or {}).get('claimName') != base + '-files':
                    fail('%s: /data is %s, expected claim %s-files' % (base, v, base))
            elif 'emptyDir' not in v:
                fail('%s: /data is %s, expected an emptyDir' % (base, v))

    # --- PostgreSQL (REQ-203)
    sts = find('StatefulSet', base + '-postgres')
    if sts:
        spec = sts['spec']
        pg_labels = spec['template']['metadata']['labels']
        want_l = {'name': 'rearm-dtrack-postgres', 'dtrack-instance': n, 'app.kubernetes.io/instance': release}
        if any(pg_labels.get(k) != v for k, v in want_l.items()) or spec['selector']['matchLabels'] != pg_labels:
            fail('%s-postgres: pod labels %s' % (base, pg_labels))
        if spec.get('replicas') != 1:
            fail('%s-postgres: replicas %s' % (base, spec.get('replicas')))
        cs = spec['template']['spec']['containers']
        for c in cs:
            if '@sha256:' not in str(c.get('image')):
                fail('%s-postgres: image %s is not pinned by digest' % (base, c.get('image')))
            for e in env_of(c):
                if names_scanner(e.get('name')):
                    fail('%s-postgres: container %s has %s' % (base, c.get('name'), e.get('name')))
        pw = [e for e in env_of(cs[0]) if e.get('name') == 'POSTGRES_PASSWORD']
        if pw != [{'name': 'POSTGRES_PASSWORD', 'valueFrom': {'secretKeyRef': {'name': base + '-db', 'key': 'password'}}}]:
            fail('%s-postgres: POSTGRES_PASSWORD is %s' % (base, pw))
        pg_flags = [e for e in env_of(cs[0]) if e.get('name') == 'POSTGRESQL_EXTRA_FLAGS']
        want_flags = [PG_FLAGS] if args.ip_family == 'IPv4' else []
        if pg_flags != want_flags:
            fail('%s-postgres: POSTGRESQL_EXTRA_FLAGS is %s, expected %s' % (base, pg_flags, want_flags))
        vct = [t['metadata']['name'] for t in spec.get('volumeClaimTemplates') or []]
        mounts = {m['mountPath']: m for m in cs[0].get('volumeMounts') or []}
        m = mounts.get('/relizaio/postgresql')
        if vct != ['postgres-data'] or not m or m.get('name') != 'postgres-data' or m.get('subPath') != 'postgres':
            fail('%s-postgres: data volume %s / %s' % (base, vct, m))
        # T-1: the template in the form the API server stores it (server-side apply compares the atomic list).
        for t in spec.get('volumeClaimTemplates') or []:
            if t.get('apiVersion') != 'v1' or t.get('kind') != 'PersistentVolumeClaim' \
                    or (t.get('spec') or {}).get('volumeMode') != 'Filesystem' or t.get('status') != {'phase': 'Pending'}:
                fail('%s-postgres: volumeClaimTemplate %s is not in its stored form' % (base, t))
    psvc = find('Service', base + '-postgres')
    if psvc and ((psvc['spec'].get('type') or 'ClusterIP') != 'ClusterIP' or [p.get('port') for p in psvc['spec'].get('ports') or []] != [5432]
                 or 'clusterIP' in psvc['spec'] or 'publishNotReadyAddresses' in psvc['spec']):
        fail('%s-postgres: Service %s' % (base, psvc['spec']))

    # --- Secrets (REQ-204)
    if args.mode in ('generated', 'plaintext'):
        db, kek = find('Secret', base + '-db'), find('Secret', base + '-kek')
        if db and kek:
            dd, kd = db.get('data') or {}, kek.get('data') or {}
            if sorted(dd) != ['password', 'username'] or sorted(kd) != ['kek']:
                fail('%s: Secret keys %s / %s' % (base, sorted(dd), sorted(kd)))
            else:
                user = base64.b64decode(dd['username']).decode()
                pw = base64.b64decode(dd['password']).decode()
                kv = base64.b64decode(kd['kek']).decode()
                if user != 'postgres':
                    fail('%s: username %r' % (base, user))
                keep = [(s.get('metadata', {}).get('annotations') or {}).get('helm.sh/resource-policy') for s in (db, kek)]
                if args.mode == 'generated':
                    if keep != ['keep', 'keep']:
                        fail('%s: resource-policy %s, expected keep on both' % (base, keep))
                    if len(pw) != 32:
                        fail('%s: generated password has %d characters, expected 32' % (base, len(pw)))
                    try:
                        if len(base64.b64decode(kv, validate=True)) != 32:
                            fail('%s: kek does not decode to 32 bytes' % base)
                    except Exception:
                        fail('%s: kek is not base64' % base)
                else:
                    if keep != [None, None]:
                        fail('%s: plaintext Secrets carry resource-policy %s' % (base, keep))
                    sv = secret_values.get(n, {})
                    if pw != str(sv.get('pgpassword')) or kv != str(sv.get('kek')):
                        fail('%s: plaintext values differ from --secrets-from' % base)
    elif args.mode == 'sealed':
        for s, key in (('db', 'password'), ('kek', 'kek')):
            d = find('SealedSecret', '%s-%s' % (base, s))
            if not d:
                continue
            ann = d['metadata'].get('annotations') or {}
            want_ann = {} if args.scope == 'strict' else {'sealedsecrets.bitnami.com/%s' % args.scope: 'true'}
            if ann != want_ann:
                fail('%s-%s: annotations %s, expected %s' % (base, s, ann, want_ann))
            sv = secret_values.get(n, {})
            want_v = str(sv.get('pgpassword' if s == 'db' else 'kek'))
            if d['spec'].get('encryptedData') != {key: want_v}:
                fail('%s-%s: encryptedData %s' % (base, s, d['spec'].get('encryptedData')))
            if s == 'db' and ((d['spec'].get('template') or {}).get('data') or {}) != {'username': 'postgres'}:
                fail('%s-db: template.data %s, expected username postgres' % (base, d['spec'].get('template')))
        for s in ('db', 'kek'):
            if find('Secret', '%s-%s' % (base, s)):
                fail('%s-%s: a Secret is rendered in sealed mode' % (base, s))
    else:
        for s in ('db', 'kek'):
            for kind in ('Secret', 'SealedSecret'):
                if find(kind, '%s-%s' % (base, s)):
                    fail('%s/%s-%s rendered in none mode' % (kind, base, s))
    text = yaml.safe_dump(dep) + yaml.safe_dump(sts) if dep and sts else ''
    for s in ('db', 'kek'):
        if 'secretName: %s-%s' % (base, s) not in text and 'name: %s-%s' % (base, s) not in text:
            fail('%s: the pods do not reference Secret %s-%s' % (base, base, s))

    # --- NetworkPolicies (REQ-209, REQ-210)
    backend_labels = backend['spec']['template']['metadata']['labels']
    for which, own_labels, peer_labels, port in (('api', api_labels, backend_labels, 8080),
                                                 ('postgres', pg_labels, api_labels, 5432)):
        p = find('NetworkPolicy', '%s-%s' % (base, which))
        if not p or own_labels is None or peer_labels is None:
            continue
        pname, spec = p['metadata']['name'], p['spec']
        if spec.get('policyTypes') != ['Ingress'] or 'egress' in spec:
            fail('%s: policyTypes %s, expected [Ingress] only' % (pname, spec.get('policyTypes')))
        sel = [k for k, l in pods if match(spec['podSelector'], l)]
        own = [k for k, l in pods if l == own_labels]
        if sel != own or len(sel) != 1:
            fail('%s: selects %s, expected exactly %s' % (pname, sel, own))
        rules = spec.get('ingress') or []
        want_extra = ((extra_np.get(which) or {}).get('extraIngress') or [])
        if len(rules) != 1 + len(want_extra):
            fail('%s: %d ingress rules, expected %d' % (pname, len(rules), 1 + len(want_extra)))
        elif rules[1:] != want_extra:
            fail('%s: rules after the backend rule are %s, expected the values file\'s %s' % (pname, rules[1:], want_extra))
        if not rules:
            continue
        r0 = rules[0]
        if r0.get('ports') != [{'port': port, 'protocol': 'TCP'}]:
            fail('%s: first rule ports %s, expected only %d/TCP' % (pname, r0.get('ports'), port))
        peers = r0.get('from') or []
        if not peers:
            fail('%s: first rule has no from' % pname)
        for peer in peers:
            if set(peer.keys()) != {'podSelector'} or not (peer['podSelector'].get('matchLabels')):
                fail('%s: peer %s is not a non-empty podSelector alone' % (pname, peer))
                continue
            hit = [k for k, l in pods if match(peer['podSelector'], l)]
            want_hit = [k for k, l in pods if l == peer_labels]
            if hit != want_hit or len(hit) != 1:
                fail('%s: peer matches %s, expected exactly %s' % (pname, hit, want_hit))
        for r in rules:
            for pp in r.get('ports') or []:
                if pp.get('port') in (9000, 'management'):
                    fail('%s: a rule names the management port' % pname)
        for r in rules[1:]:
            if not r.get('from'):
                fail('%s: an extra rule has no from' % pname)

    # --- egress policies, only with the switch on
    for which, own_labels in (('api', api_labels), ('postgres', pg_labels)) if args.egress else ():
        p = find('NetworkPolicy', '%s-%s-egress' % (base, which))
        if not p or own_labels is None or pg_labels is None:
            continue
        pname, spec = p['metadata']['name'], p['spec']
        eg = (egress_np.get(which) or {}).get('egress') or {}
        if spec.get('policyTypes') != ['Egress'] or 'ingress' in spec:
            fail('%s: policyTypes %s, expected [Egress] only' % (pname, spec.get('policyTypes')))
        sel = [k for k, l in pods if match(spec['podSelector'], l)]
        own = [k for k, l in pods if l == own_labels]
        if sel != own or len(sel) != 1:
            fail('%s: selects %s, expected exactly %s' % (pname, sel, own))
        rules = spec.get('egress')
        if not isinstance(rules, list):
            fail('%s: egress is %r, expected a list' % (pname, rules))
            continue
        want_extra = eg.get('extraEgress') or []
        if which == 'postgres':
            if rules != want_extra:
                fail('%s: rules %s, expected exactly the values file\'s %s' % (pname, rules, want_extra))
            continue
        dns, pub = eg.get('dns') or {}, eg.get('public') or {}
        families = pub['ipFamilies'] or [] if 'ipFamilies' in pub else ['IPv4']
        fixed = 3 if families else 2
        if len(rules) != fixed + len(want_extra) or rules[fixed:] != want_extra:
            fail('%s: %d rules, expected DNS, database%s and then the values file\'s %s; the rules are %s' % (
                pname, len(rules), ', public' if families else '', want_extra, rules))
            continue
        want_dns = {'ports': [{'port': n_, 'protocol': pr} for n_ in dns.get('ports') or [53] for pr in ('UDP', 'TCP')]}
        if dns.get('to'):
            want_dns['to'] = dns['to']
        if rules[0] != want_dns:
            fail('%s: DNS rule %s, expected %s' % (pname, rules[0], want_dns))
        peers = rules[1].get('to') or []
        if rules[1].get('ports') != [{'port': 5432, 'protocol': 'TCP'}] or len(peers) != 1 or set(peers[0]) != {'podSelector'}:
            fail('%s: database rule %s, expected one podSelector peer on 5432/TCP' % (pname, rules[1]))
        else:
            hit = [k for k, l in pods if match(peers[0]['podSelector'], l)]
            want_hit = [k for k, l in pods if l == pg_labels]
            if hit != want_hit or len(hit) != 1:
                fail('%s: database peer matches %s, expected exactly %s' % (pname, hit, want_hit))
        if families:
            blocks = [q.get('ipBlock') or {} for q in rules[2].get('to') or []]
            want_cidrs = [c for f_, c in (('IPv4', '0.0.0.0/0'), ('IPv6', '2000::/3')) if f_ in families]
            if [b.get('cidr') for b in blocks] != want_cidrs:
                fail('%s: public blocks %s, expected %s' % (pname, [b.get('cidr') for b in blocks], want_cidrs))
            for b in blocks:
                six = ':' in str(b.get('cidr'))
                missing = [x for x in pub.get('extraExcept') or [] if (':' in x) == six and x not in (b.get('except') or [])]
                if missing:
                    fail('%s: public block %s lacks the extraExcept entries %s' % (pname, b.get('cidr'), missing))
            want_ports = [{'port': n_, 'protocol': 'TCP'} for n_ in pub.get('ports') or []] or None
            if rules[2].get('ports') != want_ports or ('ports' in rules[2]) != bool(want_ports):
                fail('%s: public rule ports %s, expected %s' % (pname, rules[2].get('ports'), want_ports))

if args.np_off:
    dt_pols = {'%s-dtrack-%s-%s' % (release, n, w) for n in expected for w in ('api', 'postgres')}
    if args.egress:
        dt_pols |= {p + '-egress' for p in dt_pols}
    other = sorted(p['metadata']['name'] for p in pols if p['metadata']['name'] not in dt_pols)
    if other:
        fail('networkPolicy.enabled=false, yet other NetworkPolicies are rendered: %s' % other)

print('OK (%s)' % ', '.join(expected) if not failures else 'FAILED: %d' % failures)
sys.exit(1 if failures else 0)
