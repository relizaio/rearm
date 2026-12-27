{{- /*
Internal Dependency-Track (dependencyTrack.* in values.yaml): helpers.

Each enabled entry of dependencyTrack.instances runs one Dependency-Track 5
API server (no frontend, no ingress) with its own PostgreSQL, two Secrets
(database credentials and the key-encryption key), a file storage volume and
two ingress NetworkPolicies: the API admits only the ReARM backend pods on
8080, the database only the API pod of the same instance on 5432; and, when
networkPolicy.api.egress.enabled says so, two egress NetworkPolicies. The
templates are templates/dependency-track.yaml and
templates/dependency-track-secrets.yaml; the backend learns the instances
through rearm.dtrack.backendEnv, included in templates/backend-deployment.yaml.
With no enabled entry nothing here renders anything. With
dependencyTrack.ipFamily IPv4 (the default) both pods listen on IPv4 only.

This file, the two templates above and the dependencyTrack values block are
byte-identical in both editions of the chart: use nothing that only one of
them defines.

Every key of an entry but name may be absent, so entries are read through
"default dict" / "default" and never dereferenced directly: a short entry
gets the chart's own message, never a nil pointer error.
*/ -}}

{{- /*
rearm.dtrack.instances: JSON {"instances": [...]} of the ENABLED entries of
dependencyTrack.instances, in list order, each a dict with name, secrets and
apiServer, postgres and fileStorage merged over the dependencyTrack defaults.
Validates every entry (enabled or not: a name, unique, of the right form)
and, for the enabled ones, the release-dependent name length, the file
storage type, the secret mode and its values, ipFamily, the extraIngress
rules and the egress blocks.
Fails the render with a message naming the entry otherwise.
Call: (include "rearm.dtrack.instances" . | fromJson).instances
*/ -}}
{{- define "rearm.dtrack.instances" -}}
{{- $dt := .Values.dependencyTrack | default dict -}}
{{- $list := $dt.instances | default list -}}
{{- if not (kindIs "slice" $list) -}}
{{- fail "dependencyTrack.instances must be a list of entries, each with a name" -}}
{{- end -}}
{{- $seen := dict -}}
{{- $out := list -}}
{{- range $i, $raw := $list -}}
{{- $e := $raw | default dict -}}
{{- if not (kindIs "map" $e) -}}
{{- fail (printf "dependencyTrack.instances[%d] is not a map: write the entry in full, for example --set dependencyTrack.instances[%d].name=default,dependencyTrack.instances[%d].enabled=true" $i $i $i) -}}
{{- end -}}
{{- $name := "" -}}
{{- if not (kindIs "invalid" $e.name) -}}
{{- $name = toString $e.name -}}
{{- end -}}
{{- if eq $name "" -}}
{{- fail (printf "dependencyTrack.instances[%d] has no name. Overriding the list replaces it whole: write the entry in full, for example --set dependencyTrack.instances[%d].name=default,dependencyTrack.instances[%d].enabled=true" $i $i $i) -}}
{{- end -}}
{{- if not (regexMatch "^[a-z0-9]([a-z0-9-]{0,18}[a-z0-9])?$" $name) -}}
{{- fail (printf "dependencyTrack.instances[%d] name %q is not valid: 1 to 20 characters, lower-case letters, digits and -, starting and ending with a letter or digit" $i $name) -}}
{{- end -}}
{{- if hasKey $seen $name -}}
{{- fail (printf "dependencyTrack.instances[%d] name %q is already used by dependencyTrack.instances[%d]: names must be unique" $i $name (index $seen $name)) -}}
{{- end -}}
{{- $_ := set $seen $name $i -}}
{{- $enabled := false -}}
{{- if not (kindIs "invalid" $e.enabled) -}}
{{- if not (kindIs "bool" $e.enabled) -}}
{{- fail (printf "dependencyTrack.instances[%d] (%q): enabled must be true or false, not %q" $i $name (toString $e.enabled)) -}}
{{- end -}}
{{- $enabled = $e.enabled -}}
{{- end -}}
{{- if $enabled -}}
{{- $sts := printf "%s-dtrack-%s-postgres" $.Release.Name $name -}}
{{- if gt (len $sts) 52 -}}
{{- fail (printf "dependencyTrack.instances[%d] (%q): the StatefulSet name %s is %d characters, more than 52 (Kubernetes refuses the pod labels of a longer one): use a shorter release or instance name" $i $name $sts (len $sts)) -}}
{{- end -}}
{{- $secrets := $e.secrets | default dict -}}
{{- if not (kindIs "map" $secrets) -}}
{{- fail (printf "dependencyTrack.instances %q: secrets must be a map with the keys pgpassword and kek" $name) -}}
{{- end -}}
{{- $inst := dict "name" $name "secrets" $secrets -}}
{{- range $k := list "apiServer" "postgres" "fileStorage" -}}
{{- $over := index $e $k | default dict -}}
{{- if not (kindIs "map" $over) -}}
{{- fail (printf "dependencyTrack.instances %q: %s must be a map (the keys of dependencyTrack.%s)" $name $k $k) -}}
{{- end -}}
{{- $_ := set $inst $k (mergeOverwrite (deepCopy (index $dt $k | default dict)) (deepCopy $over)) -}}
{{- end -}}
{{- $fsType := toString ($inst.fileStorage.type | default "") -}}
{{- if not (has $fsType (list "pvc" "emptyDir")) -}}
{{- fail (printf "dependencyTrack.instances %q: fileStorage.type %q is not valid: use pvc or emptyDir" $name $fsType) -}}
{{- end -}}
{{- $out = append $out $inst -}}
{{- end -}}
{{- end -}}
{{- if $out -}}
{{- $mode := toString ($dt.create_secret_in_chart | default "") -}}
{{- if not (has $mode (list "generated" "plaintext" "sealed" "none")) -}}
{{- fail (printf "dependencyTrack.create_secret_in_chart %q is not valid: use generated, plaintext, sealed or none" $mode) -}}
{{- end -}}
{{- if eq $mode "sealed" -}}
{{- $scope := toString ($dt.sealed_secrets_scope | default "") -}}
{{- if not (has $scope (list "namespace-wide" "cluster-wide" "strict")) -}}
{{- fail (printf "dependencyTrack.sealed_secrets_scope %q is not valid: use namespace-wide, cluster-wide or strict" $scope) -}}
{{- end -}}
{{- end -}}
{{- if or (eq $mode "plaintext") (eq $mode "sealed") -}}
{{- range $inst := $out -}}
{{- if not (toString ($inst.secrets.pgpassword | default "")) -}}
{{- if eq $mode "plaintext" -}}
{{- fail (printf "dependencyTrack.instances %q: create_secret_in_chart=plaintext requires secrets.pgpassword" $inst.name) -}}
{{- else -}}
{{- fail (printf "dependencyTrack.instances %q: create_secret_in_chart=sealed requires secrets.pgpassword to carry kubeseal ciphertext" $inst.name) -}}
{{- end -}}
{{- end -}}
{{- if not (toString ($inst.secrets.kek | default "")) -}}
{{- if eq $mode "plaintext" -}}
{{- fail (printf "dependencyTrack.instances %q: create_secret_in_chart=plaintext requires secrets.kek (generate with: openssl rand -base64 32)" $inst.name) -}}
{{- else -}}
{{- fail (printf "dependencyTrack.instances %q: create_secret_in_chart=sealed requires secrets.kek to carry kubeseal ciphertext" $inst.name) -}}
{{- end -}}
{{- end -}}
{{- end -}}
{{- end -}}
{{- $ipFamily := include "rearm.dtrack.ipFamily" . -}}
{{- if not (has $ipFamily (list "IPv4" "any")) -}}
{{- fail (printf "dependencyTrack.ipFamily %q is not valid: use IPv4 (the API server and the database of every instance listen on IPv4 only) or any (they listen on every address family the pod has)" $ipFamily) -}}
{{- end -}}
{{- $np := $dt.networkPolicy | default dict -}}
{{- range $k := list "api" "postgres" -}}
{{- $rules := (index $np $k | default dict).extraIngress | default list -}}
{{- if not (kindIs "slice" $rules) -}}
{{- fail (printf "dependencyTrack.networkPolicy.%s.extraIngress must be a list of ingress rules" $k) -}}
{{- end -}}
{{- range $j, $r := $rules -}}
{{- if or (not (kindIs "map" $r)) (not (and (kindIs "map" $r) $r.from)) -}}
{{- fail (printf "dependencyTrack.networkPolicy.%s.extraIngress[%d] has no from: a rule without peers admits every source. Name the pods, namespaces or address blocks it is for." $k $j) -}}
{{- end -}}
{{- end -}}
{{- end -}}
{{- $egPath := "dependencyTrack.networkPolicy.api.egress" -}}
{{- $egRaw := ($np.api | default dict).egress -}}
{{- if not (or (kindIs "invalid" $egRaw) (kindIs "map" $egRaw)) -}}
{{- fail (printf "%s must be a map (enabled, dns, public, extraEgress)" $egPath) -}}
{{- end -}}
{{- $eg := $egRaw | default dict -}}
{{- if not (or (kindIs "invalid" $eg.enabled) (kindIs "bool" $eg.enabled)) -}}
{{- fail (printf "%s.enabled must be true or false, not %q" $egPath (toString $eg.enabled)) -}}
{{- end -}}
{{- if $eg.enabled -}}
{{- include "rearm.networkPolicy.egressCheck" (dict "eg" $eg "path" $egPath) -}}
{{- $pgPath := "dependencyTrack.networkPolicy.postgres.egress" -}}
{{- $pgRaw := ($np.postgres | default dict).egress -}}
{{- if not (or (kindIs "invalid" $pgRaw) (kindIs "map" $pgRaw)) -}}
{{- fail (printf "%s must be a map (extraEgress)" $pgPath) -}}
{{- end -}}
{{- $pgRules := ($pgRaw | default dict).extraEgress -}}
{{- include "rearm.networkPolicy.egressCheck" (dict "eg" (dict "extraEgress" $pgRules) "path" $pgPath) -}}
{{- range $k, $rules := dict "api" $eg.extraEgress "postgres" $pgRules -}}
{{- range $i, $rule := $rules -}}
{{- range $peer := $rule.to -}}
{{- $block := ternary $peer dict (kindIs "map" $peer) | dig "ipBlock" dict | default dict -}}
{{- if and (kindIs "map" $block) (has (toString $block.cidr) (list "0.0.0.0/0" "::/0")) (not $block.except) -}}
{{- $hint := ternary " Public addresses are already allowed by the public rule (public.ipFamilies, public.ports): see README.md, \"Outbound traffic\"." "" (eq $k "api") -}}
{{- fail (printf "dependencyTrack.networkPolicy.%s.egress.extraEgress[%d] names %s without except: that is every address, private ranges and the cloud metadata address included, and it undoes the policy. Name the addresses the rule is for.%s" $k $i (toString $block.cidr) $hint) -}}
{{- end -}}
{{- end -}}
{{- end -}}
{{- end -}}
{{- if and ($dt.trivy | default dict).existingSecret (not $eg.extraEgress) -}}
{{- fail (printf "%s.enabled with dependencyTrack.trivy.existingSecret: the chart cannot read the Trivy URL from the Secret, so the policy would cut the instances off from a Trivy server on a private or in-cluster address, and findings that only Trivy reports would stop without an error in ReARM. Add a rule for the Trivy server to %s.extraEgress, for example: - to: [{namespaceSelector: {matchLabels: {kubernetes.io/metadata.name: trivy}}, podSelector: {matchLabels: {app.kubernetes.io/name: trivy}}}] with ports: [{port: 4954, protocol: TCP}] (the port the pod listens on, not the Service's), or - to: [{ipBlock: {cidr: 10.20.0.15/32}}] with ports: [{port: 443, protocol: TCP}]. A server on a public address is already reachable through the public rule, provided public.ports is empty or holds its port and public.ipFamilies holds its address family; the rule is then needed for this check alone, and one current address of the server as a /32 (IPv6: /128) with its port is enough, also when that address changes later. Never write 0.0.0.0/0 or ::/0 in extraEgress." $egPath $egPath) -}}
{{- end -}}
{{- end -}}
{{- end -}}
{{- toJson (dict "instances" $out) -}}
{{- end -}}

{{- /*
rearm.dtrack.ipFamily: dependencyTrack.ipFamily as a string, IPv4 when it is
absent or null. rearm.dtrack.instances refuses every value but IPv4 and any.
Argument: root context.
*/ -}}
{{- define "rearm.dtrack.ipFamily" -}}
{{- $v := (.Values.dependencyTrack | default dict).ipFamily -}}
{{- ternary "IPv4" (toString $v) (kindIs "invalid" $v) -}}
{{- end -}}

{{- /*
rearm.dtrack.apiExtraEnv: the env entries of the API container after the
chart's own: apiServer.extraEnv, with exactly one EXTRA_JAVA_OPTIONS among
them, which the image puts on the java command line. The chart writes into it
- first -Djdk.virtualThreadScheduler.parallelism=16, so that long analyses do
  not keep the API server from answering. Of two equal options the JVM takes
  the later one, so the same option in the administrator's text is the one
  that counts;
- then the administrator's text, trimmed at both ends and otherwise untouched;
- last, with ipFamily IPv4, -Djava.net.preferIPv4Stack=true (asked for
  0.0.0.0, a JVM that has IPv6 listens on every address of both families).
The administrator's entry keeps its place; without one the chart's is an entry
of its own before the others. What cannot be combined fails the render. The
messages never quote a value: it may be a credential.
Arguments: ctx (root context), inst (an entry of rearm.dtrack.instances).
*/ -}}
{{- define "rearm.dtrack.apiExtraEnv" -}}
{{- $env := .inst.apiServer.extraEnv | default list -}}
{{- $var := "EXTRA_JAVA_OPTIONS" -}}
{{- $threads := "-Djdk.virtualThreadScheduler.parallelism=16" -}}
{{- $prop := "java.net.preferIPv4Stack" -}}
{{- $flag := printf "-D%s=true" $prop -}}
{{- $ipv4 := eq (include "rearm.dtrack.ipFamily" .ctx) "IPv4" -}}
{{- $last := ternary $flag "" $ipv4 -}}
{{- $path := printf "dependencyTrack.instances %q: apiServer.extraEnv" .inst.name -}}
{{- if not (kindIs "slice" $env) -}}
{{- fail (printf "%s must be a list of env entries, each with a name" $path) -}}
{{- end -}}
{{- $seen := false -}}
{{- $out := list -}}
{{- range $i, $e := $env -}}
{{- if kindIs "map" $e -}}
{{- if and $ipv4 (kindIs "string" $e.value) (contains $prop (toString $e.value)) -}}
{{- fail (printf "%s[%d] (%s) names %s, which the chart sets itself while dependencyTrack.ipFamily is IPv4: remove it from the value, or set ipFamily: any" $path $i (toString $e.name) $prop) -}}
{{- end -}}
{{- if eq (toString $e.name) $var -}}
{{- if $seen -}}
{{- fail (printf "%s[%d] is a second %s entry: write all the options in one entry" $path $i $var) -}}
{{- end -}}
{{- $seen = true -}}
{{- if or (not (kindIs "invalid" $e.valueFrom)) (not (or (kindIs "invalid" $e.value) (kindIs "string" $e.value))) -}}
{{- fail (printf "%s[%d] sets %s from a reference (valueFrom) or with a value that is not a string. The chart writes its own options into this variable (%s before yours, and %s after them while dependencyTrack.ipFamily is IPv4), and it can do that only to a plain value. Keep the reference in an earlier entry of another name and write $(THAT_NAME) as the value of %s; do not copy a password into the values" $path $i $var $threads $flag $var) -}}
{{- end -}}
{{- $e = set (omit $e "valueFrom") "value" (join " " (compact (list $threads ($e.value | default "" | trim) $last))) -}}
{{- end -}}
{{- end -}}
{{- $out = append $out $e -}}
{{- end -}}
{{- if not $seen -}}
{{- $out = prepend $out (dict "name" $var "value" (join " " (compact (list $threads $last)))) -}}
{{- end -}}
{{- toYaml $out -}}
{{- end -}}

{{- /* rearm.dtrack.apiUrl: base URL of an instance's API. Arguments: ctx (root context), name. */ -}}
{{- define "rearm.dtrack.apiUrl" -}}
{{- printf "http://%s-dtrack-%s-api:8080" .ctx.Release.Name .name -}}
{{- end -}}

{{- /*
rearm.dtrack.backendEnv: the env entries of the backend container (contract
with the backend). With at least one enabled instance:
RELIZAPROP_INTERNAL_DTRACK_INSTANCES = name=url pairs, comma-separated, in
list order; when dependencyTrack.trivy.existingSecret is set, the Trivy URL
and token, and when dependencyTrack.github.existingSecret is set, the GitHub
token. These are optional secretKeyRefs: a wrong Secret name or key leaves the
variable out and does not keep the backend pod from starting. The flag
*_SECRET_SET before them says that a Secret is named, so that the backend can
tell a value that did not arrive from one that is not configured. With none:
the empty string, whatever trivy and github hold.
Included with "with", so the empty string leaves no line behind.
*/ -}}
{{- define "rearm.dtrack.backendEnv" -}}
{{- $inst := (include "rearm.dtrack.instances" . | fromJson).instances -}}
{{- if $inst -}}
{{- $pairs := list -}}
{{- range $inst -}}
{{- $pairs = append $pairs (printf "%s=%s" .name (include "rearm.dtrack.apiUrl" (dict "ctx" $ "name" .name))) -}}
{{- end -}}
- name: RELIZAPROP_INTERNAL_DTRACK_INSTANCES
  value: {{ join "," $pairs | quote }}
{{- $tv := (.Values.dependencyTrack | default dict).trivy | default dict -}}
{{- with $tv.existingSecret }}
- name: RELIZAPROP_INTERNAL_DTRACK_TRIVY_SECRET_SET
  value: "true"
- name: RELIZAPROP_INTERNAL_DTRACK_TRIVY_URL
  valueFrom:
    secretKeyRef:
      name: {{ . | quote }}
      key: {{ $tv.urlKey | default "url" | quote }}
      optional: true
- name: RELIZAPROP_INTERNAL_DTRACK_TRIVY_TOKEN
  valueFrom:
    secretKeyRef:
      name: {{ . | quote }}
      key: {{ $tv.tokenKey | default "token" | quote }}
      optional: true
{{- end -}}
{{- $gh := (.Values.dependencyTrack | default dict).github | default dict -}}
{{- with $gh.existingSecret }}
- name: RELIZAPROP_INTERNAL_DTRACK_GITHUB_SECRET_SET
  value: "true"
- name: RELIZAPROP_INTERNAL_DTRACK_GITHUB_TOKEN
  valueFrom:
    secretKeyRef:
      name: {{ . | quote }}
      key: {{ $gh.tokenKey | default "token" | quote }}
      optional: true
{{- end -}}
{{- end -}}
{{- end -}}

{{- /* rearm.dtrack.podLabels: the stable identity (spec.selector) of an instance's pod. Arguments: ctx, name (instance), role (api or postgres). */ -}}
{{- define "rearm.dtrack.podLabels" -}}
{{ include "rearm.selectorLabels" .ctx }}
name: rearm-dtrack-{{ .role }}
dtrack-instance: {{ .name | quote }}
{{- end -}}

{{- /* rearm.dtrack.policyNames: comma-separated names of the NetworkPolicies of the enabled instances (NOTES.txt). Argument: root context. */ -}}
{{- define "rearm.dtrack.policyNames" -}}
{{- $names := list -}}
{{- range (include "rearm.dtrack.instances" . | fromJson).instances -}}
{{- $names = append $names (printf "%s-dtrack-%s-api" $.Release.Name .name) -}}
{{- $names = append $names (printf "%s-dtrack-%s-postgres" $.Release.Name .name) -}}
{{- end -}}
{{- join ", " $names -}}
{{- end -}}
