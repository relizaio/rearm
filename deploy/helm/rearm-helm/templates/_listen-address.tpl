{{/*
Listen addresses of the released pods (global.listenAddress in values.yaml). These helpers must render with
Helm 3.8: before Helm 3.10 "and" and "or" evaluate every argument, so a test of a value's kind is an "if"
of its own around the test of its content.
*/}}

{{/*
rearm.listenAddress: podIP (default, also for an absent or null key) or any.
*/}}
{{- define "rearm.listenAddress" -}}
{{- $value := (.Values.global | default dict).listenAddress -}}
{{- $setting := ternary "podIP" (toString $value) (kindIs "invalid" $value) -}}
{{- if not (has $setting (list "podIP" "any")) -}}
{{- fail (printf "global.listenAddress \"%s\" is not valid: use podIP (the pods listen on their own pod address only) or any (they listen on every address they have)." $setting) -}}
{{- end -}}
{{- $setting -}}
{{- end -}}

{{/*
rearm.listenAddress.env: the first env entries of a container that listens on the pod address. Empty with any.
REARM_POD_IP comes first: Kubernetes fills $(REARM_POD_IP) in only in entries after it.
Input: dict "ctx" <root>, and with "name" and "value" the variable the program reads its address from.
*/}}
{{- define "rearm.listenAddress.env" -}}
{{- if eq (include "rearm.listenAddress" .ctx) "podIP" -}}
- name: REARM_POD_IP
  valueFrom:
    fieldRef:
      fieldPath: status.podIP
{{- if .name }}
- name: {{ .name }}
  value: {{ .value | quote }}
{{- end }}
{{- end -}}
{{- end -}}

{{/*
rearm.listenAddress.postgresEnv: the same for the two databases of the chart's own templates.
*/}}
{{- define "rearm.listenAddress.postgresEnv" -}}
{{- include "rearm.listenAddress.env" (dict "ctx" . "name" "POSTGRESQL_EXTRA_FLAGS" "value" "-c listen_addresses=127.0.0.1,$(REARM_POD_IP)") -}}
{{- end -}}

{{/*
rearm.listenAddress.keycloakHost: the value of --http-host, and the local cache: the chart runs one replica.
*/}}
{{- define "rearm.listenAddress.keycloakHost" -}}
{{- if eq (include "rearm.listenAddress" .) "podIP" -}}
$(REARM_POD_IP) --cache=local
{{- else -}}
0.0.0.0
{{- end -}}
{{- end -}}

{{/*
rearm.listenAddress.checkPostgresql: refuses a postgresql.primary.extraEnvVars with which the main database would
not follow global.listenAddress. The subchart gets its setting through this list only, and a list of the
operator replaces the chart's. Reads the list as written, before the subchart's tpl. Renders nothing.
Only postgresql.enabled=false turns the database off; the key is absent by default.
*/}}
{{- define "rearm.listenAddress.checkPostgresql" -}}
{{- $podIP := eq (include "rearm.listenAddress" .) "podIP" -}}
{{- $pg := .Values.postgresql | default dict -}}
{{- $enabled := true -}}
{{- if kindIs "bool" $pg.enabled -}}{{- $enabled = $pg.enabled -}}{{- end -}}
{{- if $enabled -}}
{{- $key := "postgresql.primary.extraEnvVars" -}}
{{- $fix := "Copy the two entries of this chart's values.yaml (REARM_POD_IP, then POSTGRESQL_EXTRA_FLAGS) into your values and add your own flags to that value, or set global.listenAddress: any." -}}
{{- $list := ($pg.primary | default dict).extraEnvVars -}}
{{- if $list -}}
{{- if kindIs "slice" $list -}}
{{- $names := list -}}
{{- range $list -}}{{- if kindIs "map" . -}}{{- $names = append $names (toString .name) -}}{{- end -}}{{- end -}}
{{- if $podIP -}}
{{- range $name := list "REARM_POD_IP" "POSTGRESQL_EXTRA_FLAGS" -}}
{{- $n := 0 -}}
{{- range $names -}}{{- if eq . $name -}}{{- $n = add $n 1 -}}{{- end -}}{{- end -}}
{{- if gt (int $n) 1 -}}
{{- fail (printf "%s names %s twice. %s" $key $name $fix) -}}
{{- end -}}
{{- end -}}
{{- if not (has "POSTGRESQL_EXTRA_FLAGS" $names) -}}
{{- fail (printf "%s replaces the chart's list and has no POSTGRESQL_EXTRA_FLAGS entry, so the main database would listen on every address while global.listenAddress is podIP. %s" $key $fix) -}}
{{- end -}}
{{- end -}}
{{- $seen := false -}}
{{- range $i, $entry := $list -}}
{{- if kindIs "map" $entry -}}
{{- $name := toString $entry.name -}}
{{- $at := printf "%s[%d] (%s)" $key $i $name -}}
{{- $value := "" -}}
{{- if kindIs "string" $entry.value -}}{{- $value = $entry.value -}}{{- end -}}
{{- if not $seen -}}
{{- if contains "$(REARM_POD_IP)" $value -}}
{{- fail (printf "%s uses $(REARM_POD_IP), and no entry REARM_POD_IP comes before it: Kubernetes fills the reference in only from an earlier entry, and without it the main database listens on 127.0.0.1 alone. Put the entry REARM_POD_IP of this chart's values.yaml before it, or remove the reference." $at) -}}
{{- end -}}
{{- end -}}
{{- if eq $name "REARM_POD_IP" -}}
{{- $seen = true -}}
{{- if $podIP -}}
{{- $path := "" -}}
{{- if kindIs "map" $entry.valueFrom -}}{{- if kindIs "map" $entry.valueFrom.fieldRef -}}{{- $path = toString $entry.valueFrom.fieldRef.fieldPath -}}{{- end -}}{{- end -}}
{{- if ne $path "status.podIP" -}}
{{- fail (printf "%s must take its value from fieldRef status.podIP. %s" $at $fix) -}}
{{- end -}}
{{- end -}}
{{- else if eq $name "POSTGRESQL_EXTRA_FLAGS" -}}
{{- if $podIP -}}
{{- if or (not (kindIs "string" $entry.value)) (hasKey $entry "valueFrom") -}}
{{- fail (printf "%s has no plain value (valueFrom, or not a string), so the chart cannot see which addresses the main database listens on. %s" $at $fix) -}}
{{- end -}}
{{- /* The image reads the first line of the value only. PostgreSQL also takes listen-addresses, and -h and -i
       set the same thing. */ -}}
{{- $set := regexMatch "listen_addresses=127\\.0\\.0\\.1,\\$\\(REARM_POD_IP\\)([ \\t{]|$)" (first (splitList "\n" $value)) -}}
{{- $times := len (regexFindAll "(?i)listen[-_]addresses|(^|[\\s}])-[hi]" $value -1) -}}
{{- if or (not $set) (ne $times 1) -}}
{{- fail (printf "%s must set listen_addresses exactly once and on its first line, as -c listen_addresses=127.0.0.1,$(REARM_POD_IP), while global.listenAddress is podIP. %s" $at $fix) -}}
{{- end -}}
{{- end -}}
{{- end -}}
{{- end -}}
{{- end -}}
{{- else if $podIP -}}
{{- fail (printf "%s must be a list while global.listenAddress is podIP. %s" $key $fix) -}}
{{- end -}}
{{- else if $podIP -}}
{{- fail (printf "%s is empty while global.listenAddress is podIP, so the main database would listen on every address. The list is a default of this chart version: an upgrade with --reuse-values does not get it (use --reset-then-reuse-values, which needs Helm 3.14 or later, or -f with your values file), and a list set to [] removes it. %s" $key $fix) -}}
{{- end -}}
{{- end -}}
{{- end -}}
