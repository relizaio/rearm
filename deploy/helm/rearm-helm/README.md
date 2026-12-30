# ReARM Helm chart

[ReARM](https://rearmhq.com) is a release and supply chain evidence manager: it stores SBOMs, xBOMs, VEX and other release artifacts per release, tracks their vulnerabilities and serves them over the Transparency Exchange API (TEA). This chart installs ReARM Community Edition on Kubernetes.

## Installing

Prerequisites: a Kubernetes cluster and Helm 3.8 or later (for OCI charts); an internal Dependency-Track needs Helm 3.10 or later.

Prepare a values file (`rearm-values.yaml`) as described in the [installation guide](https://docs.rearmhq.com/installation/), then run:

```bash
helm upgrade --install --create-namespace -n rearm -f rearm-values.yaml rearm oci://registry.relizahub.com/library/rearm
```

The guide also covers the login URIs, the Keycloak admin credentials and the first administrative user.

## Reference

Every option of this chart is documented in `values.yaml`, next to the value. The sections below hold what needs more room than a comment.

## Run mode of the artifact service

The value `ociArtifactService.ginMode` sets the gin mode of the oci-artifact service; the chart renders it as `GIN_MODE` of the `rearm-oci-artifact` container.

- `release`, the default. Empty, `null` or a values file without the key also give `release`, so an upgrade with an old values file needs no edit.
- `debug`, for debugging only. The service then prints the gin warning, its route list and gin debug lines at start, and the log line of a recovered panic also holds the request line and headers.
- Any other value stops `helm template`, `helm install` and `helm upgrade` with `ociArtifactService.ginMode: "<value>" is not release or debug.`, and the running pod is not touched.

Request logging (`logFormatType`, `logLevel`) is the service's own and does not depend on the mode. The line to wait for at start is `Server starting on port 8083`. Render check: `helm template rearm . -n rearm | python3 tests/check_oci_gin_mode.py release` (or `debug` with `--set ociArtifactService.ginMode=debug`).

## Log level of rebom

The value `rebom.backend.logLevel` sets the log level of the rebom backend; the chart renders it as `LOG_LEVEL` of the `rebom-backend-container` container. The default is `info`.

- **Levels: `trace`, `debug`, `info`, `warn`, `error`, `fatal` and `silent`**, in lower case. Any other value, another case included, stops `helm template`, `helm install` and `helm upgrade` with `rebom.backend.logLevel: "<value>" is not trace, debug, info, warn, error, fatal or silent.`, and the running pod is not touched.
- **`warn` and above hide the info lines**: the server ready and shutdown lines, the enrichment scheduler lines, the integration configured and deleted lines. Refusals are logged at warn and failures at error, so both stay up to `error`. **`silent` turns off every line, errors included.**
- **The chart value takes precedence over a `LOG_LEVEL` in the secret of `rebom.backend.rebomPropsSecretName`**: a variable in `env` wins over the same variable from `envFrom`. Before this value existed, any `LOG_LEVEL` that rebom was given, whatever it said, made it log at debug. An install that keeps `LOG_LEVEL` in that secret runs at `info` after the upgrade; set `rebom.backend.logLevel` to the level it wants, or to empty so that the secret decides.
- **Empty** (`""` or `null`): `LOG_LEVEL` is not rendered. The secret decides, or the service default applies: `info`, or `debug` when `NODE_ENV` is `development`.
- **Older rebom images.** A rebom image older than the one this chart pins logs at debug for any `LOG_LEVEL`, the rendered `info` included. With such an image (an override of `image.rebomBackend`), set the value to empty.
- **Outside the chart** (compose, `docker run`): rebom reads `LOG_LEVEL` trimmed and in any letter case. A value that is not a level starts the service at `info` with one warn line that begins `LOG_LEVEL is set to a value that is not a log level; using info.` and does not repeat the value.

Check the value of a running install:

```bash
kubectl -n <ns> exec deploy/<r>-rebom-backend -- printenv LOG_LEVEL
```

Render check: `helm template rearm . -n rearm | python3 tests/check_rebom_log_level.py info` (or `warn` with `--set rebom.backend.logLevel=warn`, or `absent` with `--set rebom.backend.logLevel=`).

## Times of the Dependency-Track requests

`dtrack_request_timeout_seconds` (default 120) and `dtrack_read_deadline_seconds` (default 300) say how long one request to a Dependency-Track, and one whole read of a project's findings, may take. The comment in `values.yaml` says when to raise them. A backend image that does not know them ignores them.

Render check: `helm template rearm . -n rearm | python3 tests/check_dtrack_times.py 120 300` (or `120 900` with `--set dtrack_read_deadline_seconds=900`). For the Compose file: `python3 tests/check_dtrack_times.py 120 300 ../../docker-compose/docker-compose.yml`.

## Network policies

The chart renders Kubernetes NetworkPolicies from the `networkPolicy` block of `values.yaml` (template `templates/networkpolicy.yaml`).

- **Ingress policies, on by default** (`networkPolicy.enabled`): every chart pod accepts connections only from the pods that need it. See the comment above `networkPolicy` in `values.yaml`.
- **One egress policy, for the rebom backend pod, off by default** (`networkPolicy.rebomBackend.egress.enabled`): described below. The pods of an internal Dependency-Track instance have egress policies of their own, also off by default ("Internal Dependency-Track", "Outbound traffic"). No other pod's outbound traffic is restricted.

The two ingress policies of an enabled internal Dependency-Track instance (dependencyTrack.instances) are rendered regardless of this switch (`networkPolicy.enabled`) and have none of their own (see "Internal Dependency-Track").

NetworkPolicies are enforced only by a CNI that implements them (Calico, Cilium, Antrea, kube-router as in k3s, and others). A cluster without one accepts the objects and silently ignores them, so `kubectl get networkpolicy` listing a policy proves nothing: run the checks.

On some network plugins IPv6 link-local traffic (`fe80::/10`) between pods on one node passes every NetworkPolicy, ingress policies included, even where pods have IPv4 addresses only (seen on k3s with kube-router). By default the backend, Keycloak and the databases listen on their pod address only (`global.listenAddress`), and the internal Dependency-Track pods on IPv4 only (`dependencyTrack.ipFamily`); the other pods of this chart may listen on every address.

### Egress policy of the rebom pod

**What it is for.** rebom is the pod that fetches from other servers on behalf of ReARM: TEA servers and the hosts their answers point at, and the enrichment endpoint. A hostile or compromised server can answer with addresses inside your network (in a discovery answer, a redirect or an artifact link). With the policy on, the pod cannot open a connection to such an address unless you allowed it.

**What the pod may connect to when it is on.**

| Destination | Ports | Set by |
|---|---|---|
| DNS, any destination | 53 UDP and TCP | `egress.dns.to`, `egress.dns.ports` |
| The chart's rebom postgres pod | 5432 TCP | rendered unless `use_external_postgres` |
| The chart's artifact service pod | 8083 TCP (the Service's port 80) | rendered when `ociArtifactService.enabled` |
| Public IPv4 addresses: everything except `0.0.0.0/8`, `10.0.0.0/8`, `100.64.0.0/10`, `168.63.129.16/32`, `169.254.0.0/16`, `172.16.0.0/12`, `192.0.0.0/24`, `192.168.0.0/16`, `198.18.0.0/15`, `240.0.0.0/4` | every port | `egress.public.ipFamilies`, `egress.public.ports`, `egress.public.extraExcept` |
| Public IPv6 addresses, only if you add `IPv6` to `egress.public.ipFamilies` (see "IPv6" below): `2000::/3` except `2001::/32`, `2001:db8::/32`, `2002::/16`, `3fff::/20` | every port | the same |
| What you add | what you add | `egress.extraEgress` |

Everything else is refused, because it is not allowed: private ranges, carrier-grade NAT, link-local addresses (the cloud metadata address `169.254.169.254` among them), every IPv6 address by default (with IPv6 added: still unique-local `fc00::/7`, link-local `fe80::/10` and everything else outside `2000::/3`; but see the last point of "What it does not do"), and every other pod of the cluster, in any namespace.

**What it does not do.**

- It covers the whole pod, not only TEA fetches: the database connection, the artifact service, enrichment and the init containers go through the same rules.
- It knows address ranges, not host names. A name that resolves to a refused address is refused; a name cannot be allowed by name.
- It cannot tell an internal IPv6 address from a public one. IPv4 has private ranges and the policy refuses them; the IPv6 addresses of a cluster and of the network around it are normally global unicast, like every public host. So IPv6 is off by default, and when you add it, the ranges to refuse are yours to list ("IPv6" below).
- It does nothing on a cluster whose CNI does not enforce NetworkPolicy, and nothing under Docker Compose.
- Loopback (`127.0.0.0/8`, `::1`) never leaves the pod, and the pod can always reach itself on its own address: no NetworkPolicy stands in the way of either. For fetches from TEA servers, the rearm CLI that rebom runs refuses both itself, together with link-local and unspecified addresses and a fixed list of cloud metadata addresses.
- NetworkPolicies add up: another policy that selects the rebom pod and allows more egress (one of your own, a namespace-wide allow-all) widens this one.
- The node the pod runs on may stay reachable: Kubernetes lets a network plugin always allow traffic between a pod and its own node. Where the cloud metadata service is answered on the node itself, or a pod runs on the host network, a NetworkPolicy does not stand in the way.
- A public address that forwards to an internal service is a public address to the policy: a reverse proxy, or an egress proxy the pod is configured to use (then the policy sees only the proxy).
- A refused connection is not an error message from ReARM. It shows as a connect timeout on most CNIs (Calico, Cilium) and as an immediate "connection refused" or "host unreachable" on others (kube-router).
- On some network plugins it is not applied to IPv6 link-local traffic (`fe80::/10`) between pods on one node, even on a cluster whose pods have IPv4 addresses only (seen on k3s with kube-router). Kubernetes does not list these addresses, so the check below does not probe them.

**Before you enable it.** Add a rule to `networkPolicy.rebomBackend.egress.extraEgress` for each of these that applies to your install; without it the pod loses that connection:

1. `use_external_postgres: true`: the address of `rebom_postgres_host`, public or private, on ports 5432 (the migration init container always dials 5432) and `rebom_postgres_port`. The chart refuses to render the policy with `use_external_postgres` and no `extraEgress` rule at all.
2. `rebom.backend.oci.serviceHost` pointing at an artifact service outside this release.
3. An enrichment (BEAR) endpoint on a private or in-cluster address. The endpoints are set per organization and stored in the rebom database: `select organization, config->>'uri' from rebom.integrations where config->>'type' = 'BEAR';`
4. A TEA server, an artifact host or a registry on a private address.
5. An egress proxy the pod uses, or a network that hands out addresses from a private or carrier-grade NAT range for public names (some zero-trust and transparent-proxy products do).

And one value instead of a rule: on an IPv6-only cluster, or if rebom must reach a host that has only IPv6 addresses, add `IPv6` to `egress.public.ipFamilies`, after reading "IPv6" below. With the default, `[IPv4]`, no public IPv6 address is reachable.

Then check the cluster's own IPv4 ranges. The policy assumes pod, service and node addresses are inside the refused ranges above. Look at them (`kubectl get pods -A -o wide`, `kubectl get svc -A`, `kubectl get nodes -o wide`); the ranges themselves come from `kubectl get nodes -o jsonpath='{.items[*].spec.podCIDRs}'`, `kubectl get servicecidrs` (Kubernetes 1.33 and later) or your provider's console. If any of them is a public-looking range, list it in `networkPolicy.rebomBackend.egress.public.extraExcept`: on many CNIs the public rule would otherwise let rebom reach every pod. `-o wide` shows one address per pod and node, the primary family only; the two range commands show both families.

```yaml
networkPolicy:
  rebomBackend:
    egress:
      enabled: true
      public:
        extraExcept: [ 11.0.0.0/8 ]            # only if your pod, service or node range is public-looking
      extraEgress:
        - to: [ { ipBlock: { cidr: 10.20.0.15/32 } } ]      # external rebom postgres
          ports: [ { port: 5432, protocol: TCP } ]
        - to: [ { ipBlock: { cidr: 10.30.4.0/24 } } ]       # an internal TEA server and its artifact host
          ports: [ { port: 443, protocol: TCP } ]
        - to:                                               # an enrichment endpoint in this cluster
            - namespaceSelector: { matchLabels: { kubernetes.io/metadata.name: bear } }
              podSelector: { matchLabels: { app: bear } }
          ports: [ { port: 8080, protocol: TCP } ]
```

An `ipBlock` in `extraEgress` is the widest thing in the policy: every address in it becomes reachable on the ports you list, so keep it as narrow as the service it is for. For pods prefer selectors; whether an `ipBlock` matches a pod address depends on the CNI. A rule without `to` is refused by the chart.

**IPv6: off until you add it, and what to list first.** With the default, `egress.public.ipFamilies: [IPv4]`, no IPv6 address is reachable from the pod, apart from DNS on port 53, the chart's two pods and your `extraEgress` rules (but see the last point of "What it does not do"). `[IPv4, IPv6]`, or `[IPv6]` on an IPv6-only cluster, adds public IPv6 addresses: `2000::/3`, which is all of global unicast. Before you set it:

- **List your own IPv6 ranges in `egress.public.extraExcept`. This is not optional.** IPv6 has no private ranges that the chart could refuse for you. The pod, service and node ranges of a dual-stack or IPv6 cluster, and the other hosts of your network or cloud VPC, normally have global unicast addresses, inside `2000::/3`, exactly like public hosts. Whatever you do not list, rebom can reach. List every IPv6 range of the cluster (`kubectl get nodes -o jsonpath='{.items[*].spec.podCIDRs}'` and `kubectl get servicecidrs` print both families; node addresses: `kubectl get nodes -o custom-columns=NAME:.metadata.name,ADDRESSES:.status.addresses[*].address`) and every IPv6 range of your network that the internet must not reach through rebom. The check below finds a missing pod range. It cannot find a missing service, node or network range.
- **Refused in any case**, also with IPv6 on: everything outside `2000::/3` (unique-local, link-local and IPv4-mapped addresses among them; but see the last point of "What it does not do"); 6to4 (`2002::/16`) and Teredo (`2001::/32`), whose addresses carry an IPv4 address; and the documentation prefixes (`2001:db8::/32`, `3fff::/20`), which are never public hosts and which example cluster configurations use for pod and service ranges.
- **NAT64: an IPv6 address that carries an IPv4 address.** On a network that reaches IPv4 hosts through a NAT64 translator, an address under the translator's prefix is delivered to the IPv4 address embedded in it: under a /96 prefix, `<prefix>::a00:5` is `10.0.0.5` and `<prefix>::a9fe:a9fe` is `169.254.169.254`. The packet is IPv6, so the IPv4 exceptions of this policy never see it, and whether the translator refuses private IPv4 addresses itself depends on the translator.
  - A prefix of your own, inside `2000::/3`: the public rule allows it as soon as IPv6 is on. List the refused IPv4 ranges, in their embedded form under your prefix, in `extraExcept`.
  - The well-known prefix `64:ff9b::/96` (and the local-use prefix `64:ff9b:1::/48`): outside `2000::/3`, so refused unless you open it. If rebom must reach IPv4 hosts through it, open it in `extraEgress` as an `ipBlock` with the same embedded forms as its `except`. Never open it bare: a bare `64:ff9b::/96` makes every IPv4 address reachable, the private ranges and the metadata address included.

In this example `2001:db8:...` stands for your own ranges (the chart refuses `2001:db8::/32` itself), and the NAT64 prefix of the network is `2001:db8:64::/96`:

```yaml
networkPolicy:
  rebomBackend:
    egress:
      enabled: true
      public:
        ipFamilies: [ IPv4, IPv6 ]
        extraExcept:
          - "2001:db8:42::/56"            # IPv6 pod range of the cluster
          - "2001:db8:43::/112"           # IPv6 service range of the cluster
          - "2001:db8:1000::/48"          # IPv6 range of your network or VPC
          # a NAT64 prefix of your own, here 2001:db8:64::/96: the refused IPv4 ranges under it
          - "2001:db8:64::/104"           # 0.0.0.0/8
          - "2001:db8:64::a00:0/104"      # 10.0.0.0/8
          - "2001:db8:64::6440:0/106"     # 100.64.0.0/10
          - "2001:db8:64::7f00:0/104"     # 127.0.0.0/8
          - "2001:db8:64::a83f:8110/128"  # 168.63.129.16/32
          - "2001:db8:64::a9fe:0/112"     # 169.254.0.0/16
          - "2001:db8:64::ac10:0/108"     # 172.16.0.0/12
          - "2001:db8:64::c000:0/120"     # 192.0.0.0/24
          - "2001:db8:64::c0a8:0/112"     # 192.168.0.0/16
          - "2001:db8:64::c612:0/111"     # 198.18.0.0/15
          - "2001:db8:64::f000:0/100"     # 240.0.0.0/4
      extraEgress:
        # the well-known NAT64 prefix, only if rebom needs it: never without the except list
        - to:
            - ipBlock:
                cidr: "64:ff9b::/96"
                except:
                  - "64:ff9b::/104"           # 0.0.0.0/8
                  - "64:ff9b::a00:0/104"      # 10.0.0.0/8
                  - "64:ff9b::6440:0/106"     # 100.64.0.0/10
                  - "64:ff9b::7f00:0/104"     # 127.0.0.0/8
                  - "64:ff9b::a83f:8110/128"  # 168.63.129.16/32
                  - "64:ff9b::a9fe:0/112"     # 169.254.0.0/16
                  - "64:ff9b::ac10:0/108"     # 172.16.0.0/12
                  - "64:ff9b::c000:0/120"     # 192.0.0.0/24
                  - "64:ff9b::c0a8:0/112"     # 192.168.0.0/16
                  - "64:ff9b::c612:0/111"     # 198.18.0.0/15
                  - "64:ff9b::f000:0/100"     # 240.0.0.0/4
```

How an embedded form is made, for a /96 prefix: the IPv4 range `a.b.c.d/n` becomes the prefix followed by the four bytes in hexadecimal as two groups, with the length `96 + n`. `10.0.0.0/8` is `0a00:0000`, so `<prefix>::a00:0/104`. Add the form of every IPv4 range you put in `extraExcept` yourself. `127.0.0.0/8` is in the lists because behind a translator it is the translator's own loopback. With a prefix of another length (/32, /40, /48, /56, /64) the IPv4 bits sit elsewhere in the address and skip bits 64 to 71; RFC 6052, section 2.2, has the layout.

**Check that it is enforced.** `helm` prints these commands, filled in, after every install and upgrade with the policy on (`helm get notes <r> -n <ns>` prints them again). `<ns>` is the namespace, `<r>` the release name, `<image>` a busybox image your cluster can pull.

<!-- These command lines are the ones templates/NOTES.txt prints, with <ns>, <r> and <image> filled in. This file is the source: a change to one is a change to both. -->

```bash
echo '{"apiVersion":"networking.k8s.io/v1","kind":"NetworkPolicy","metadata":{"name":"np-egress-target"},"spec":{"podSelector":{"matchLabels":{"run":"np-egress-target"}},"policyTypes":["Ingress"],"ingress":[{"ports":[{"port":8080,"protocol":"TCP"}]}]}}' | kubectl -n <ns> apply -f -
kubectl -n <ns> run np-egress-target --restart=Never --image=<image> -- httpd -f -p 8080 -h /tmp
kubectl -n <ns> wait --for=condition=Ready pod/np-egress-target
n=0; for T in $(kubectl -n <ns> get pod np-egress-target -o jsonpath='{.status.podIPs[*].ip}'); do n=$((n+1)); kubectl -n <ns> run np-egress-probe-$n --rm -i --restart=Never --image=<image> -- nc -z -w 5 "$T" 8080; echo "control $T exit=$?"; done
for T in $(kubectl -n <ns> get pod np-egress-target -o jsonpath='{.status.podIPs[*].ip}'); do kubectl -n <ns> exec deploy/<r>-rebom-backend -- nc -z -w 5 "$T" 8080; echo "private $T exit=$?"; done
kubectl -n <ns> exec deploy/<r>-rebom-backend -- nc -z -w 5 <r>-rebom-postgres 5432; echo database exit=$?
kubectl -n <ns> exec deploy/<r>-rebom-backend -- nc -z -w 5 registry.relizahub.com 443; echo public exit=$?
kubectl -n <ns> delete pod/np-egress-target networkpolicy/np-egress-target
```

What they do, line by line:

- Line 1: a temporary NetworkPolicy that admits every pod to port 8080 of the listener. NetworkPolicies add up, so this lifts a default-deny of the namespace (`networkPolicy.namespaceDefaultDeny: true`, or one of your own) for the listener and for nothing else. Without it such a namespace refuses the listener to everybody, and a refused connection would say nothing about egress.
- Lines 2 and 3: the listener, a pod that serves an empty directory on port 8080. Its addresses are pod addresses, outside everything the egress policy allows. It is not the node and not on the host network, so it may sit on the same node as rebom.
- Line 4, `control`: for each address of the listener, a throwaway pod that the egress policy does not select dials it. This shows whether the listener can be reached at all on that address.
- Line 5, `private`: for each address of the listener, the rebom pod dials it.
- Lines 6 and 7, `database` and `public`: the rebom pod dials its database by name and a public host. `helm` leaves the database line out with `use_external_postgres`.
- Line 8 removes the listener and the temporary policy.

Lines 4 and 5 print one result per address of the listener, with the address in it: one address on a single-stack cluster, an IPv4 and an IPv6 address on a dual-stack cluster. A pod has both there, and the policy treats the two families by different rules, so both are probed. Read `control` and `private` of the same address as a pair:

| `control` | `private` | Meaning |
|---|---|---|
| `exit=0` | `exit=1` | **Enforced for this address family.** A plain pod reaches the listener and the rebom pod does not: egress from the rebom pod is filtered. The policy is enforced only if **every** address shows this pair. |
| `exit=0` | `exit=0` | **Not enforced, or allowed.** Your CNI does not enforce NetworkPolicy egress for this family; or the pod range of this family is missing from `public.extraExcept` (IPv4: a public-looking range; IPv6: with IPv6 added, any pod range you did not list); or a rule of `extraEgress`, or another policy that selects the rebom pod, allows the pod range. |
| `exit=1` | `exit=1` | **Proves nothing for this address family.** The listener cannot be reached from anywhere on this address, so rebom's refusal says nothing about egress. Repeat line 4 after a few seconds (a new pod may wait for its rules). If it stays `exit=1`: the listener is not running (`kubectl -n <ns> get pod np-egress-target`), the probe pod was not admitted or could not pull its image, a policy outside NetworkPolicy refuses the listener (a cluster-wide policy of Calico or Cilium, an AdminNetworkPolicy), or an egress policy of your own selects the probe pod. Do not read `private exit=1` as enforcement until `control` prints `exit=0`. |
| `exit=1` | `exit=0` | **Not enforced, or allowed**, as the second row: the rebom pod reached a pod address it must not reach. That the control failed only says the probe pod is restricted by something of yours. |

To see that it is this policy that filters and not another one of yours, turn it off (`helm upgrade` with `--set networkPolicy.rebomBackend.egress.enabled=false`), repeat line 5, which must now print `exit=0` for every address, and turn it on again; no pod restarts.

The check probes a pod address. It says nothing about link-local addresses, nor about the other ranges you had to list for IPv6 (services, nodes, your network, a NAT64 prefix): for the latter, dial an address of each range from the rebom pod the same way (`kubectl -n <ns> exec deploy/<r>-rebom-backend -- nc -z -w 5 <address> <port>; echo exit=$?`) and expect `exit=1`.

`database exit=0` and `public exit=0` show that DNS, the database and a public address work, and that `nc` runs in the rebom container: if neither prints `exit=0`, `private exit=1` proves nothing either. `database exit=1`: see the table below. `public exit=1` is expected when the policy has no public IPv4 rule on port 443 (`public.ipFamilies` without `IPv4`, or `public.ports` without 443; the probe host has IPv4 addresses only) and on a cluster with no direct route to the internet; to tell, run the same `nc` from a plain pod (`kubectl -n <ns> run np-egress-probe-0 --rm -i --restart=Never --image=<image> -- nc -z -w 5 registry.relizahub.com 443; echo exit=$?`).

**If something stops working after you enable it.**

| Symptom | Cause | Fix |
|---|---|---|
| rebom logs `getaddrinfo EAI_AGAIN <name>`; `nslookup <r>-rebom-postgres` in the pod fails | the DNS pods do not listen on port 53 (OpenShift: 5353), or `dns.to` is too narrow | `egress.dns.ports`, `egress.dns.to` |
| the rebom pod does not start: the `rebom-backend-migrations` init container fails to connect | an external database that is not in `extraEgress` | item 1 above |
| enrichment fails for an organization | its enrichment endpoint is on a private or in-cluster address | item 3 above |
| fetching from a TEA server fails with a connect timeout (or an immediate refusal) | the server, a host it redirects to, or an artifact host is on a refused address | item 4 above, if you trust that address |
| every public destination fails | an egress proxy, or public names resolving to private or carrier-grade NAT addresses | item 5 above |
| a host that has only IPv6 addresses cannot be reached, or every public destination fails on an IPv6-only cluster | IPv6 is not in `egress.public.ipFamilies` (the default) | "IPv6" above |

To turn it off: `networkPolicy.rebomBackend.egress.enabled: false`. No pod restarts when it is turned on or off.

**Upgrading.** An upgrade to a chart version that has this policy changes nothing: it is off until you set `networkPolicy.rebomBackend.egress.enabled: true`. It needs `networkPolicy.enabled: true`; the chart refuses to render with the egress policy on and `networkPolicy.enabled` off, so to switch every policy off set both to `false`.

## Listen addresses

`global.listenAddress` sets which addresses the pods listen on.

- `podIP` (default): the backend, Keycloak and the three databases listen on the address Kubernetes reports for their pod, of whatever family it is; the databases also on 127.0.0.1. rebom and the artifact service do the same from the rebom-backend and artifact service images that read `LISTEN_HOST`; an older image listens on every address. Keycloak runs with a local cache (`--cache=local`), as fits its one replica. Services, probes and the calls between the pods of the release use the pod address and work unchanged. `kubectl port-forward` to these pods does not connect, and nothing inside them answers on 127.0.0.1, the databases excepted; the Keycloak admin CLI inside the pod must name the pod address (`http://$REARM_POD_IP:9080/kauth`, with brackets around an IPv6 address).
- `any`: they listen on every address the pod has, and Keycloak starts as before. Use it when something must reach one of these pods on 127.0.0.1 or on a second address of a cluster with two address families.

The main database gets its setting through `postgresql.primary.extraEnvVars`. If you set that list yourself, keep the two entries of this chart's values.yaml in it, `REARM_POD_IP` first; add your own flags to the value of `POSTGRESQL_EXTRA_FLAGS`, on its one line.

**Upgrading.** An upgrade with your values file (`-f`) gets the default and restarts the backend, Keycloak, the databases, rebom and the artifact service once. An upgrade with `--reuse-values` from a chart version without this key does not get the list and stops with a message that says so: use `--reset-then-reuse-values` (Helm 3.14 or later) or your values file. `helm get values <r> -n <ns> -o yaml` prints the values set on a release, passwords included.

The key does not change the UI, the bundled registry, the internal Dependency-Track, or the subchart's metrics exporter and read replicas if you turn them on. The UI listens on IPv4 only, so a cluster whose Services have IPv6 addresses only or first cannot reach it yet. To see what a pod listens on, run `ss -ltn` in its network namespace from the node; rebom and the artifact service also log it at start (`listening on <address>:<port>`) when their image reads `LISTEN_HOST`.

Render check: `helm template rearm . -n rearm | python3 tests/check_listen_address.py podIP` (or `any` with `--set global.listenAddress=any`).

## Keycloak admin password

The admin user of Keycloak is `admin`. With `keycloak.create_secret_in_chart: regular` (the default) and `keycloak.secrets.adminpassword` not set, a new installation gets a random password of 32 characters in the Secret `<release>-keycloak`, key `ADMIN_PASSWORD`. The install notes print the command that reads it:

```bash
kubectl get secret --namespace <namespace> <release>-keycloak -o jsonpath="{.data.ADMIN_PASSWORD}" | base64 --decode; echo
```

Keycloak takes the password when it first starts on an empty database, and not again.

**Setting it.** `keycloak.secrets.adminpassword` must be a string. Write a password that consists of digits, or one that reads `true`, `false`, `yes` or `no`, in quotes (`adminpassword: "12345678"`), or give it with `--set-string`. Helm reads such a value without quotes as a number or a boolean and changes its form, so the chart stops the render with a message. An empty value counts as not set.

**Upgrading.** `helm upgrade` with access to the cluster keeps the password the Secret holds: the chart reads the Secret and renders its value again. This is so for an installation made by an earlier chart version, whatever password it has, and with `-f`, `--reuse-values`, `--reset-values` and `--reset-then-reuse-values` (whether `--reuse-values` is possible at all: see "Listen addresses"). A value you set is written into the Secret as before, whatever the Secret holds; with `--reuse-values` on a release made by an earlier chart version, that version's default password counts as a value you set (case 10 below). Keycloak does not take a value after its first start.

The upgrade does not replace an old default password. If you never set a password and never changed it in the console, change it in the console now: log in as `admin`, and in the `master` realm go to `Users` -> `admin` -> `Credentials` -> `Reset password`. The Secret still holds the old password after that, and a Keycloak database made anew would start with it: set `keycloak.secrets.adminpassword` to the new password, or use `sealed` or `none`.

**Rendering without cluster access.** `helm template`, Argo CD, ReARM CD in its Argo CD modes and other tools that render and then apply cannot read the Secret. With the value not set they render a new password every time, and the Secret then shows a password Keycloak does not have. With such a tool set `keycloak.secrets.adminpassword`, or use `sealed` or `none`: on a new installation before the first deployment, on an existing installation before the upgrade. If the existing installation still has the default password, first change it in the console, then set the value to the new one; otherwise set it to the password Keycloak has. A random password in the Secret does not mean that Keycloak has it: until it is changed in the console, the old password stays valid. `helm upgrade --dry-run` and diff tools show a new password for the same reason; `--dry-run=server` (Helm 3.13 or later) shows the real result.

**Uninstalling.** A Secret with a generated password carries `helm.sh/resource-policy: keep` and survives `helm uninstall`, as the Keycloak database volume does; a later install of the same release name in the same namespace takes it over. Helm 4.0.0 alone cannot take over an object that was kept and stops with `metadata.managedFields must be nil`: use another version, or add `--server-side=false`. Delete it by hand, with the volume, for a clean start. To move such a release to `sealed`, delete the Secret first.

**When the Secret does not show the password Keycloak has.** Keycloak keeps the password of its first start, so the two differ after each of these:

1. The password was changed in the Keycloak admin console.
2. `keycloak.secrets.adminpassword` was set or changed after Keycloak's first start; with `sealed`, a newly sealed password was given.
3. The Secret was edited by hand.
4. The chart is rendered without access to the cluster and the value is not set (see above).
5. The Secret was deleted, or lost its key, and the next upgrade generated a new password. The install notes of that upgrade say "It was generated now".
6. Keycloak was switched off with `keycloak.enabled: false` and on again. Switching it off removes a Secret that has no keep policy, which is every Secret made by an earlier chart version; the database volume stays.
7. The release was uninstalled and installed again while the Keycloak database volume stayed and the Secret did not. A Secret made by an earlier chart version is removed with its release.
8. An older chart version was deployed in between with `helm upgrade`. It writes its own default password into the Secret and removes the keep policy, and the newer chart then keeps that value. Read the password before you go to an older chart version, or set it.
9. `helm rollback` brought back the Secret of an earlier revision.
10. `--reuse-values` was used on a release made by an earlier chart version after its Secret was deleted or edited. Helm then gives the chart that version's default password as a set value.

In each case Keycloak works with the password it has: use that one, change it in the console if it is still a default, and set `keycloak.secrets.adminpassword` to it if the Secret should show it again. If it is lost, recover the admin account as the Keycloak documentation describes ("Bootstrapping and recovering an admin account").

**sealed and none.** With `sealed`, `keycloak.secrets.adminpassword` is the kubeseal ciphertext of the password. Without it the SealedSecret cannot be unsealed: a Secret that exists stays as it is, a new installation gets none and Keycloak does not start, and the install notes say what is missing. `none` reads neither value.

## NODE_ENV of the rebom pod

The rebom container runs with `NODE_ENV` from `rebom.backend.nodeEnv`, which is `production` by default.

- **Allowed values: `production` and `development`.** Empty, `null` or a missing key give `production`. Any other value, a typo or another case included, stops the render with `rebom.backend.nodeEnv: "<value>" is not production or development.`, so the pod is never started in a mode nobody asked for.
- **`production`** turns off GraphQL introspection on port 4000, serves the production landing page instead of the sandbox page, and answers a malformed, too large or wrongly encoded request body with the status text only, without a stack trace. Status codes do not change, and ReARM does not use introspection.
- **`development` is for debugging only.** It turns introspection, the sandbox landing page and the stack traces in error responses back on. Set it for the time of the debugging and remove it afterwards.
- **The log level is not set by this value**, but by `rebom.backend.logLevel`.
- **The chart value takes precedence over a `NODE_ENV` in the secret of `rebom.backend.rebomPropsSecretName`.** An install that kept `NODE_ENV=development` there runs on `production` after the upgrade; set `rebom.backend.nodeEnv: development` instead.
- **Upgrading.** An upgrade with an old values file gets `production` with no change to the values; the rebom pod restarts once because its template changed. The init container `rebom-backend-init` only copies the migrations and gets no `NODE_ENV`.

Check the value of a running install:

```bash
kubectl -n <ns> exec deploy/<r>-rebom-backend -- printenv NODE_ENV
```

## Environment of the tools rebom runs

rebom starts other programs for part of its work: the rearm CLI (merge, enrichment, SPDX conversion, score), cyclonedx-cli (diff, validation), ssh-keygen and gpg (signature checks). Each is started with a short fixed list of environment variables and nothing else of the pod environment, so a tool that reads a file from outside does not hold the database password, the encryption settings or anything else of the secret of `rebom.backend.rebomPropsSecretName`.

- **What the tools get.** All of them: `PATH`, `LANG`, `LC_ALL`. The rearm CLI: a `HOME` that does not exist, so it reads no configuration file. The enrichment run only: `SSL_CERT_FILE`, `SSL_CERT_DIR`, the proxy variables, `REARM_RESILIENTDNS` and the BEAR key of the organisation. cyclonedx-cli: `HOME`, `TMPDIR`, `DOTNET_SYSTEM_GLOBALIZATION_INVARIANT`, `DOTNET_BUNDLE_EXTRACT_BASE_DIR`. gpg: a `GNUPGHOME` made for the one call.
- **`rebom.backend.childEnvPassthrough`** is a list of extra variable names, empty by default. A listed name is passed, with the value it has in the rebom container, to every tool above, except that the enrichment run never gets a name that starts with `GO` (Go run time settings such as `GODEBUG` and `GOTRACEBACK`), `DEBUG_HTTP2_GOROUTINES` or `SSLKEYLOGFILE`: it is the one tool that holds a credential, the BEAR key, and a Go debug setting can make it print its request headers, the key included, to the rebom log. Such a name still reaches the other tools. Use the list only when a tool needs one more variable and that variable holds no secret:

  ```yaml
  rebom:
    backend:
      childEnvPassthrough:
        - TZ
  ```

- **Names only.** An entry is made of letters, digits and underscores, does not start with a digit and is at most 128 characters long. A value that is not a list, or an entry that is not such a name (`NAME=value` included), stops the render with a message that gives the position of the entry, not its text. The list is not a secret: it is part of the pod specification and rebom logs it.
- **Refused names.** rebom never passes: its own settings (names that start with `POSTGRES_`, `ENCRYPTION_`, `REBOM_` or `REARM_`); a name that contains `PASS`, `PWD`, `SECRET`, `TOKEN`, `KEY`, `SALT`, `CREDENTIAL` or `AUTH`, in any case; `NODE_OPTIONS`, `DOTNET_STARTUP_HOOKS` and names that start with `LD_` or `CORECLR_`; and the names of the first point, which it manages itself and which cannot be added to another tool or changed this way. A refused name is not an error: the pod starts, the name is left out and reported.
- **A secret with an unusual name is not recognised.** A variable such as a connection string that holds a password is passed when you list it. Do not list it.
- **One log line at start** says what rebom took: `child environment passthrough`, with the accepted names, the refused names, the accepted names that the enrichment run does not get (`withheldFromEnrichment`) and the number of malformed entries. It is a warning when a name was refused or an entry was malformed, and it never holds a value. With a rebom log level above info the line is written only when it is a warning.
- **TEA.** The runs that fetch from TEA servers have their own, shorter list and never get the extra names.
- **Empty list.** An empty or missing value renders no variable. A `REBOM_CHILD_ENV_PASSTHROUGH` (names separated by commas) in the secret of `rebom.backend.rebomPropsSecretName` is then honoured; a chart value that is not empty takes precedence over it.
- **Upgrading.** An upgrade with an old values file renders nothing new for this value, and the rebom pod is not restarted by this value. The change comes with the rebom-backend image: from the image that has it, a variable you set on the rebom pod for one of the tools (a Go or .NET run time setting, `TZ`, a locale variable other than `LANG` and `LC_ALL`) no longer reaches the tool until its name is listed here, and a Go setting no longer reaches the enrichment run at all. `REARM_` variables and a rearm configuration file in the home directory are no longer read by the CLI, and that cannot be turned back. An image from before the change ignores this value and passes its whole environment to the tools.

Check a running install:

```bash
kubectl -n <ns> logs deploy/<r>-rebom-backend | grep 'child environment passthrough'
```

## Internal Dependency-Track

The chart can run Dependency-Track 5 (the API server only: no frontend, no ingress) next to ReARM, with its own PostgreSQL, reachable only by the ReARM backend. It is off by default: an installation that does not enable an instance renders no Dependency-Track resource, and external Dependency-Track integrations are not affected either way. Templates: `templates/dependency-track.yaml`, `templates/dependency-track-secrets.yaml`, helpers in `templates/_dependency-track.tpl`; values: the `dependencyTrack` block of `values.yaml`.

**Before you enable one.** The ReARM backend takes over Dependency-Track's default admin account of an instance within about a minute of the instance answering: it replaces the password with a random one that it does not keep, creates its own API key, and refuses to use an instance that is not new. Until it has done so, the instance accepts the default admin account. That is the first minutes of every new instance, and for as long as the backend is not running or is a version older than the one this chart installs. Only the instance's NetworkPolicy protects it then, and a NetworkPolicy does not shut out the node the pod runs on or hostNetwork pods on that node. Do not enable an instance on a cluster whose CNI does not enforce NetworkPolicy. ReARM assigns the instance named `default` to the organization by itself if the installation has only one. With several, a global administrator assigns them in System Settings. An organization that has or had a Dependency-Track integration of its own is scanned there only after `Use the internal Dependency-Track` is pressed on its Integrations page, not by deleting the integration and not by the assignment; see the [Dependency-Track page](https://docs.rearmhq.com/integrations/dtrack.html#internal-dependency-track) of the documentation.

**Opting in.** An instance needs Helm 3.10 or later: an older Helm stops with an error when it renders one. Helm replaces the `dependencyTrack.instances` list with yours instead of merging it, so write the entry in full, on the command line:

```bash
helm upgrade --install <r> . -n <ns> --set dependencyTrack.instances[0].name=default,dependencyTrack.instances[0].enabled=true
```

or in a values file:

```yaml
dependencyTrack:
  instances:
    - name: default
      enabled: true
```

`--set dependencyTrack.instances[0].enabled=true` alone gives an entry without a name, and the render stops with a message that gives the full form. For the same reason a list that adds a second instance must repeat the first: an entry you leave out is an instance removed. `name` (1 to 20 characters of `a-z`, `0-9` and `-`) names every resource of the instance and is its identity for the backend: do not change it once the instance holds data.

**What an enabled instance runs** (`<r>` the release, `<n>` the instance name):

| Resource | Name |
|---|---|
| Deployment (1 replica, `Recreate`) and ClusterIP Service on port 8080 | `<r>-dtrack-<n>-api` |
| StatefulSet and ClusterIP Service on port 5432 (image `rearm-postgres`) | `<r>-dtrack-<n>-postgres` |
| Secrets: database credentials, key-encryption key | `<r>-dtrack-<n>-db`, `<r>-dtrack-<n>-kek` |
| File storage claim (`fileStorage.type: pvc`, the default) | `<r>-dtrack-<n>-files` |
| NetworkPolicies | `<r>-dtrack-<n>-api`, `<r>-dtrack-<n>-postgres`; with `networkPolicy.api.egress.enabled` also `<r>-dtrack-<n>-api-egress`, `<r>-dtrack-<n>-postgres-egress` |

The ReARM backend refuses an external Dependency-Track integration whose URL names the API Service of an instance or resolves to the address of that Service. It does not know the address of the pod behind the Service and does not refuse a URL that names it: a request sent there carries the API key the organization entered, never the key ReARM uses for the instance. Keep the instance reachable by the ReARM backend only.

The backend gets `RELIZAPROP_INTERNAL_DTRACK_INSTANCES` (`<n>=http://<r>-dtrack-<n>-api:8080`, comma-separated for several instances) and nothing else of the instance: no database credential and no key. Dependency-Track runs its database migrations at start; the first start takes several minutes (the startup probe allows 30). Usage telemetry starts switched off (`apiServer.telemetry`). Size the API server by the upstream recommendation, about 2 GB of memory and 4 cores (at least 1 GB and 2 cores), and its database with 4 GB or more (`apiServer.resources`, `postgres.resources`).

**Network.** Policy `<r>-dtrack-<n>-api` admits only the ReARM backend pods, on 8080; policy `<r>-dtrack-<n>-postgres` admits only the API pod of the same instance, on 5432. Both ingress policies are rendered whatever `networkPolicy.enabled` says and have no switch of their own. `dependencyTrack.networkPolicy.api.extraIngress` and `.postgres.extraIngress` append rules; each needs a `from`. No Service exposes the management port (9000) and no Ingress is rendered. Outbound traffic of the pods is not restricted unless you turn the egress policies on ("Outbound traffic" below). Check that the policy is enforced once the API pod is Ready:

```bash
kubectl -n <ns> run dt-probe --rm -i --restart=Never --image=docker.io/library/busybox:1.37 -- nc -z -w 5 <r>-dtrack-<n>-api 8080; echo exit=$?
kubectl -n <ns> exec deploy/<r>-backend -- wget -q -O - http://<r>-dtrack-<n>-api:8080/api/version; echo " exit=$?"
```

The first must print `exit=1` (a plain pod is refused) and the second a version and `exit=0` (the backend is admitted, so the refusal is the policy's). `exit=0` for the first means the policy is not enforced. Both commands dial the Service, an address Kubernetes knows: they say nothing about link-local addresses. What the API server listens on is shown by

```bash
kubectl -n <ns> exec deploy/<r>-dtrack-<n>-api -- netstat -ltn
```

With `ipFamily: IPv4` it must list `0.0.0.0:8080` and `0.0.0.0:9000`. A line with `:::8080` or `:::9000` means the API server also listens on IPv6.

*IPv4 only.* By default (`dependencyTrack.ipFamily: IPv4`) the API server and the database of every instance listen on IPv4 addresses only, and the API server connects out over IPv4 only.

- *Why.* Every pod has an IPv6 link-local address that Kubernetes does not list, and on some network plugins traffic between such addresses of pods on one node passes every NetworkPolicy. It was seen on k3s with kube-router, on a cluster whose pods have IPv4 addresses only. No NetworkPolicy of this chart can close that. Not listening on IPv6 does, for these two pods.
- *What it costs.* The API server cannot reach a destination that has only IPv6 addresses (a Trivy server, a proxy, S3 storage). `IPv6` in `networkPolicy.api.egress.public.ipFamilies` and IPv6 rules in `api.egress.extraEgress` have no use for the API pod.
- *When to set `any`.* On a cluster whose Services or pods have IPv6 addresses only, or first. With `IPv4` there, the API pod stays in `Init:0/1`: its init container waits for a database it cannot reach, and the instance never becomes ready. With `any` the pods use every address family they have, and whether link-local traffic is filtered is then up to the network plugin. Where it is not, a pod on the same node can reach the API, also while the default admin account is still valid, and the `exit=1` of the first command above does not show it.
- *JVM options.* The chart writes `-Djava.net.preferIPv4Stack=true` at the end of `EXTRA_JAVA_OPTIONS`, after options of your own; an `apiServer.extraEnv` entry whose value names `java.net.preferIPv4Stack` is refused. With `any` it does neither. How to set options of your own, with either `ipFamily`: "Long-running work" below.
- Changing the setting replaces the API pod and the database pod of every instance once.

**Long-running work.** The API server starts with `-Djdk.virtualThreadScheduler.parallelism=16`, so that long analyses do not keep it from answering. Its liveness probe restarts it only after about five minutes without an answer (`dependencyTrack.apiServer.livenessFailureThreshold`, 21 checks 15 seconds apart): an instance that is busy is not restarted. If scans stay pending for hours while the API server keeps its processors fully busy, restart it: `kubectl -n <ns> rollout restart deploy/<r>-dtrack-<n>-api`. No data is lost; work that was interrupted is taken up again after a few minutes. If the same happens again after a restart, a restart will not cure it: please write to info@reliza.io.

The chart writes the option at the start of `EXTRA_JAVA_OPTIONS`. `apiServer.extraEnv` may hold one `EXTRA_JAVA_OPTIONS` entry, and it must be a plain `value`; its options follow the chart's, so the same option written there is the one that counts. Write it there and not in `JAVA_OPTIONS`, which stands before the chart's options. For options from a Secret or ConfigMap, keep the reference in an earlier entry of another name and write `$(THAT_NAME)` as the value of `EXTRA_JAVA_OPTIONS`; do not copy a password into the values.

**Outbound traffic.** By default no egress policy is rendered for an instance: its pods may connect wherever the cluster lets them, and an upgrade changes nothing about that.

`dependencyTrack.networkPolicy.api.egress.enabled: true` renders two more policies per instance, whatever `networkPolicy.enabled` says. `<r>-dtrack-<n>-api-egress` lets the API pod connect only to DNS, the database pod of its own instance on 5432, public IPv4 addresses and the rules of `api.egress.extraEgress`. `<r>-dtrack-<n>-postgres-egress` lets the database pod open no connection at all, apart from the rules of `postgres.egress.extraEgress`. The database pod is included because the API pod holds the database's superuser credentials, and a superuser can run programs in the database pod: left open, it would be a way around the restriction. It is one setting for all instances. No pod restarts when you turn it on or off. With Helm 4, turning it on by an upgrade has the effect described under "Helm 4 and an instance created by an upgrade" below: the first later upgrade that changes the rules fails once and needs `--force-conflicts`.

The keys `dns`, `public` and `extraEgress` are those of the rebom pod's policy. "Egress policy of the rebom pod" above describes the refused ranges, IPv6, cluster ranges that are not private (`public.extraExcept`), what a NetworkPolicy does not do, and how to check that the CNI enforces it. Run that check with `deploy/<r>-dtrack-<n>-api` in place of `deploy/<r>-rebom-backend` and `<r>-dtrack-<n>-postgres` in place of `<r>-rebom-postgres`.

```yaml
dependencyTrack:
  trivy:
    existingSecret: my-trivy
  networkPolicy:
    api:
      egress:
        enabled: true
        public:
          ports: [443]
        extraEgress:
          - to:                                             # the Trivy server, here in the namespace trivy
              - namespaceSelector: { matchLabels: { kubernetes.io/metadata.name: trivy } }
                podSelector: { matchLabels: { app.kubernetes.io/name: trivy } }
            ports: [ { port: 4954, protocol: TCP } ]
  instances:
    - name: default
      enabled: true
```

The Trivy rule names the port the pod listens on, not the port of the Service in front of it.

*Before you turn it on*, add a rule to `api.egress.extraEgress` for each of these that applies:

- The Trivy server. The render is refused with `dependencyTrack.trivy.existingSecret` set and no rule at all, because the chart cannot read the server's address from the Secret.
  - On a private or in-cluster address the server needs its rule.
  - On a public address it is already reached through the public rule, provided `public.ports` is empty or holds the server's port and `public.ipFamilies` holds its address family. A server with only IPv6 addresses also needs `dependencyTrack.ipFamily: any`; without it the findings that only Trivy reports are missing, and ReARM shows no error. Its rule is then needed for that check alone: one current address of the server as a `/32` (IPv6: `/128`) with its port is enough, and it does no harm when the address changes later.
- An HTTP proxy (`DT_HTTP_PROXY_HOST`, `DT_HTTP_PROXY_PORT`) or S3 storage set in `apiServer.extraEnv`.
- Any other destination on a private or in-cluster address.

Never write `0.0.0.0/0` or `::/0` in `extraEgress`: it opens the private ranges and the metadata address to the pod. The chart refuses it without `except`.

*What the API server contacts* on public addresses, on port 443, depending on how it is configured. The public rule covers every host here that has a public IPv4 address:

| Host | For |
|---|---|
| `nvd.nist.gov` | vulnerabilities, NVD |
| `storage.googleapis.com` | vulnerabilities, OSV |
| `api.github.com` | vulnerabilities, GitHub advisories |
| `epss.empiricalsecurity.com` | exploit prediction scores (EPSS) |
| `www.cisa.gov` | exploited vulnerabilities, CISA |
| `raw.githubusercontent.com` | exploited vulnerabilities, ENISA |
| `repo1.maven.org`, `packages.atlassian.com`, `repository.jboss.org`, `repo.clojars.org`, `maven.google.com`, `registry.npmjs.org`, `pypi.org`, `api.nuget.org`, `rubygems.org`, `proxy.golang.org`, `index.crates.io`, `repo.packagist.org`, `hex.pm`, `github.com`, `hackage.haskell.org`, `fastapi.metacpan.org`, `channels.nixos.org` | package registries, for the latest version of a component |
| your Trivy server, if it has a public address | the Trivy analyzer |

The list holds the addresses Dependency-Track is configured with. A host may redirect to another, and those are not listed: for example `packages.atlassian.com` to `maven.artifacts.atlassian.com`, `maven.google.com` to `dl.google.com` and `channels.nixos.org` to `releases.nixos.org`. For an allow list of exact host names it is a start and not complete. A missing registry host costs latest-version information only.

The registries are asked about packages by name; see [Private packages](https://docs.rearmhq.com/integrations/dtrack.html#private-packages) in the documentation for how an organization keeps its own packages out.

*The limits.*

- A NetworkPolicy knows addresses and not host names. The hosts above sit on content delivery networks whose addresses change, so the policy cannot be narrowed to them: it keeps the pods away from private and in-cluster addresses, not from the public internet.
- It works only on a CNI that enforces NetworkPolicy.
- Other policies that select the same pods add to it.
- On a cluster whose nodes have public addresses the public rule reaches the nodes, and with them the Kubernetes API, until you list those addresses in `public.extraExcept`.
- `public.ipFamilies: []` switches the public rule off, and nothing else does: `public: false` leaves it on.
- Connections that were open before the policy was turned on may stay open, depending on the CNI. After an incident, delete the pods as well.

*Restricting host names.* Dependency-Track has an allow list of its own, `DT_OUTBOUND_ALLOWED_DESTINATIONS` in `dependencyTrack.apiServer.extraEnv`. Its default, `external,private`, allows public and private addresses and refuses loopback and link-local ones. Replace it with host names (the table above is a start) and the Trivy server's, and Dependency-Track's own requests are restricted to them, except the download of GitHub advisories (with a GitHub token): it does not go through this list, only the egress policy limits it. Through an HTTP proxy the list checks address literals only.

If a proxy is to filter host names, three settings belong together: a rule for the proxy in `api.egress.extraEgress`, `public.ipFamilies: []`, and `dns.to` naming the DNS servers of the cluster. Without the third, port 53 stays open to every address, the internet included, and the proxy never sees that traffic. The comment on `dns.to` in `values.yaml` has the selector and the NodeLocal DNS address. Dependency-Track then sends its requests to the Trivy server through the proxy too, unless `DT_HTTP_PROXY_EXCLUSIONS` names it. A Trivy server it reaches through the proxy needs no rule of its own, since the proxy's rule satisfies the check; such a rule would be a way past the proxy.

*If something stops after you turn it on.* The API pod stays in its init container when names do not resolve or the database is not reached: look at `dns.ports` (OpenShift: `[5353]`) and `dns.to`. On a cluster whose Services or pods have IPv6 addresses only or first, the cause is `ipFamily: IPv4` ("IPv4 only" above), whether this policy is on or not. A refused destination shows in the API server's log (`kubectl -n <ns> logs deploy/<r>-dtrack-<n>-api`) as a connect timeout, or as an immediate refusal on some CNIs. ReARM reports it only for a download from the NVD, OSV or GitHub, as an alert in System Settings, and not for the other destinations, the Trivy server among them. To go back: `enabled: false`.

**Secrets.** `dependencyTrack.create_secret_in_chart` governs both Secrets of every instance: `generated` (the default) creates random values on first install and reuses them on every upgrade; `plaintext` takes `secrets.pgpassword` and `secrets.kek` of the entry (generate the KEK with `openssl rand -base64 32`); `sealed` takes kubeseal ciphertext in the same keys; `none` renders neither, and you provide `<r>-dtrack-<n>-db` (keys `username`, `password`) and `<r>-dtrack-<n>-kek` (key `kek`). `generated` relies on `lookup`, which finds nothing under `helm template` and in render-then-apply pipelines such as Argo CD: there every render mints new values and breaks the instance, so use `sealed`, `none` or `plaintext`.

**File storage.** Dependency-Track keeps uploaded BOMs under `/data` while it processes them: a claim by default, or `fileStorage.type: emptyDir`, which loses the files of BOMs not yet processed at every restart. For S3, set `fileStorage.type: emptyDir` and pass `DT_FILE_STORAGE_PROVIDER=s3` and the `DT_FILE_STORAGE_S3_*` variables in `apiServer.extraEnv` (not tested by this chart).

**Trivy.** `dependencyTrack.trivy.existingSecret` names a Secret you create with the URL and token of the Trivy server (keys `trivy.urlKey`, `trivy.tokenKey`). A server without a token needs no token key. ReARM turns the Trivy analyzer of every instance on with this URL and stores the token in the instance as a Dependency-Track secret. Without this setting the instances scan without Trivy.

- *What the server receives.* The name, version and purl of the components of every organization that uses an instance are sent to it, operating-system packages included. Name only a server you trust, and tell the organizations if it is outside your installation.
- *The URL* is `http` or `https`, with a host and without a user name, a query or a fragment. The server must answer at this URL itself and not redirect: Dependency-Track follows a redirect and sends the token along. Use `https` for a server outside the cluster, because the token travels in a request header, and a token of its own for each installation.
- *Who has to reach it.* The API pod, and the ReARM backend too: it checks the URL and the token itself. The check is made from the backend, so it does not show an API pod that is cut off from the Trivy server, for example by a network policy. Findings from Trivy can then be missing without an alert; only the API server's log shows the failed requests.
- *A setting ReARM cannot use* (a Secret that delivers no URL, a malformed URL or token) does not stop the backend and shows as an alert in System Settings. Each instance keeps the Trivy configuration it has; one that is set up or rebuilt meanwhile has no Trivy. ReARM does not check the Trivy server meanwhile, so findings from Trivy may be missing for components analyzed in that time.
- *After you corrected the setting, the token or the server*, press `Re-analyze` at the instance in System Settings. The alert goes with the next check, but Trivy's findings are complete again only when every project has been analyzed again. If the setting or the token was wrong, restart the backend first (see "Both Secrets" below).
- *Taking the setting away* turns Trivy off in every instance. Vulnerabilities that only Trivy reported then go from the releases of every organization on it when its components are next analyzed, within minutes to hours: counts fall, and rules that read them see the lower counts.

**GitHub token.** `dependencyTrack.github.existingSecret` names a Secret you create with a GitHub personal access token (key `github.tokenKey`, by default `token`) for the GitHub advisory source of the instances. Create the token without any scope: advisories are public data. It takes effect with a backend version that reads it; without a token GitHub advisories are read through OSV only, which misses some, and an alert in System Settings says so. A token GitHub refuses shows as a failed download, some minutes after the restart of the backend that brought it. A token that expires later shows only after the next daily download.

**Both Secrets** are in the release namespace. The chart passes their values to the backend only and never reads or prints them. The backend reads them at start: create a Secret before you name it, and after changing one run `kubectl -n <ns> rollout restart deploy/<r>-backend`. Naming another Secret, or none, restarts the backend by itself. A wrong name or key does not keep the backend from starting; the value is then missing until the name or the Secret is corrected and the backend restarted, and an alert in System Settings says so. The same holds for a Secret you create after the backend has started.

**What an instance scans with.** ReARM configures every instance the same way and keeps it that way. The sources of vulnerabilities are the NVD, OSV (with the GitHub advisories and the advisories of Debian, Ubuntu, Alpine and Red Hat) and, with a GitHub token, GitHub itself. The analyzers are Dependency-Track's internal one and, with a Trivy server, Trivy for libraries. The two Secrets above are the only settings. Operating-system packages are matched only in part; the [Dependency-Track page](https://docs.rearmhq.com/integrations/dtrack.html#what-it-finds-and-what-it-misses) of the documentation says which. A new instance downloads the data first. In our tests the NVD and OSV took about 7 minutes and 3.2 GB of the database volume (`postgres.storage`, 10Gi by default).

**Where to see it.** ReARM has no page that shows this configuration. What is wrong with an instance is shown as an alert at the instance in System Settings (`/sysSettings` on your ReARM address), to global administrators, and in short on the Integrations page, to the administrators of the organizations that use the instance. The [Dependency-Track page](https://docs.rearmhq.com/integrations/dtrack.html#where-to-see-the-configuration-and-its-failures) of the documentation lists the alerts and what to do. The history is in the backend log, in lines that start with `Internal Dependency-Track scan profile`; the reason of a failed download is in the log of the API server. Dependency-Track tries a failed download again at its next daily run, and a restart of the backend starts it at once.

**Upgrading, disabling, resetting.**

- An upgrade that does not enable an instance renders no Dependency-Track resource.
- Enabling an instance on an existing release adds the resources above and rolls the backend once (its environment changes).
- **Helm 4 and an instance created by an upgrade.** With Helm 4 (server-side apply; Helm 3 is not affected), when an upgrade creates the instance (enabled on an existing release, or enabled again after being disabled), Helm records its resources under an update instead of an apply. Every later upgrade that changes one of their fields then fails with `conflict occurred while applying object ... conflict with "helm"` until that field has been applied once with `--force-conflicts`. In practice: the next upgrade to a new chart version fails once (the chart and version labels of every instance resource change), and so does the first change of each `dependencyTrack` value (`apiServer.resources`, say). Run the failed upgrade again with `helm upgrade --force-conflicts ...`; a field applied that way changes cleanly afterwards. An upgrade that changes nothing of the instance passes, and an install that enables the instance from the start is not affected. A deploy tool that neither passes `--force-conflicts` nor retries stops at the failed upgrade until one forced deploy is made.
- Disabling an instance, or uninstalling, deletes its workloads, Services, policies and file storage claim. Its database volume claim `postgres-data-<r>-dtrack-<n>-postgres-0` stays, and in `generated` mode so do both Secrets: enabling the instance again finds the same database with the same credentials.
- The instance is disposable: ReARM holds the source data. Before you reset one, look at its alerts in System Settings: while one of them is about Trivy, a reset loses the findings that only Trivy reports until the problem is solved and everything is analyzed again. To reset an instance, first disable it. Pass the values files you deploy with, and wait until its database pod is gone:

  ```bash
  helm upgrade <r> . -n <ns> -f <your values>.yaml --set dependencyTrack.instances[0].name=<n>,dependencyTrack.instances[0].enabled=false
  kubectl -n <ns> wait --for=delete pod/<r>-dtrack-<n>-postgres-0 --timeout=5m
  ```

  `[0]` is the first entry of the list; use the index of the entry that has the name `<n>`. If the second command times out, the instance is still enabled: do not go on, because its claim cannot be deleted while the pod runs. Then delete the claim and the Secrets:

  ```bash
  kubectl -n <ns> delete pvc postgres-data-<r>-dtrack-<n>-postgres-0
  kubectl -n <ns> delete secret <r>-dtrack-<n>-db
  kubectl -n <ns> delete secret <r>-dtrack-<n>-kek
  ```

  Enable the instance again with the same upgrade and `enabled=true`. ReARM notices the new instance within about ten minutes and sets it up again by itself; until then the new instance accepts the default admin account. Then look at System Settings, as a global administrator, at `/sysSettings` on your ReARM address: if it shows the instance as refused (`QUARANTINED`), press Reset there.

- A newer Dependency-Track is a new pin in `dependencyTrack.images.apiServer`; its migrations run at start. Going back to an older Dependency-Track across a migration is not supported: reset the instance instead.

**Render checks.** From this directory, `python3 tests/run_dtrack_checks.py` runs every check (`tests/check_dtrack.py` and `tests/normalize_render.py` over `helm template` output with the values files in `tests/dtrack/`), including the comparison with the integration branch (`--base <ref>`).
