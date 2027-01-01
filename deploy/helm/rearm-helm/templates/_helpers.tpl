{{/*
Expand the name of the chart.
*/}}
{{- define "rearm.name" -}}
{{- default .Chart.Name .Values.nameOverride | trunc 63 | trimSuffix "-" }}
{{- end }}

{{/*
Create a default fully qualified app name.
We truncate at 63 chars because some Kubernetes name fields are limited to this (by the DNS naming spec).
If release name contains chart name it will be used as a full name.
*/}}
{{- define "rearm.fullname" -}}
{{- if .Values.fullnameOverride }}
{{- .Values.fullnameOverride | trunc 63 | trimSuffix "-" }}
{{- else }}
{{- $name := default .Chart.Name .Values.nameOverride }}
{{- if contains $name .Release.Name }}
{{- .Release.Name | trunc 63 | trimSuffix "-" }}
{{- else }}
{{- printf "%s-%s" .Release.Name $name | trunc 63 | trimSuffix "-" }}
{{- end }}
{{- end }}
{{- end }}

{{/*
Create chart name and version as used by the chart label.
*/}}
{{- define "rearm.chart" -}}
{{- printf "%s-%s" .Chart.Name .Chart.Version | replace "+" "_" | trunc 63 | trimSuffix "-" }}
{{- end }}

{{/*
Common labels
*/}}
{{- define "rearm.labels" -}}
helm.sh/chart: {{ include "rearm.chart" . }}
{{ include "rearm.selectorLabels" . }}
{{- if .Chart.AppVersion }}
app.kubernetes.io/version: {{ .Chart.AppVersion | quote }}
{{- end }}
app.kubernetes.io/managed-by: {{ .Release.Service }}
{{- end }}

{{/*
Selector labels
*/}}
{{- define "rearm.selectorLabels" -}}
app.kubernetes.io/name: {{ include "rearm.name" . }}
app.kubernetes.io/instance: {{ .Release.Name }}
{{- end }}

{{/*
Bundled registry password.

Single source of truth: the zot Secret renders it, and the OCI artifact
service checksums it to roll when it changes. In "generated" mode the
existing Secret is looked up first so an upgrade does not rotate the
password out from under artifacts already pushed under it. In "external"
mode the chart never sees the value, so this renders empty.
*/}}
{{- define "rearm.zotPassword" -}}
{{- $br := .Values.ociArtifactService.bundledRegistry -}}
{{- $mode := $br.create_secret_in_chart | default "generated" -}}
{{- if eq $mode "plaintext" -}}
{{- if not $br.password -}}
{{- fail "ociArtifactService.bundledRegistry.password is required when create_secret_in_chart is \"plaintext\"" -}}
{{- end -}}
{{- $br.password -}}
{{- else if eq $mode "generated" -}}
{{- if not (hasKey .Values "zotGeneratedPassword") -}}
{{- $existing := lookup "v1" "Secret" .Release.Namespace (printf "%s-zot-credentials" .Release.Name) -}}
{{- $pw := "" -}}
{{- if and $existing $existing.data (index $existing.data "REGISTRY_TOKEN") -}}
{{- $pw = index $existing.data "REGISTRY_TOKEN" | b64dec -}}
{{- else -}}
{{- $pw = randAlphaNum 32 -}}
{{- end -}}
{{- /* Memoized: this template is rendered by both the Secret and the
       artifact service's rollout checksum. On a first install lookup
       finds nothing and randAlphaNum would hand each caller a DIFFERENT
       password, so the checksum would describe a credential the Secret
       never received and every deployment would roll once for nothing. */}}
{{- $_ := set .Values "zotGeneratedPassword" $pw -}}
{{- end -}}
{{- .Values.zotGeneratedPassword -}}
{{- end -}}
{{- end -}}

{{/*
FDAW-538: the encryption password and salt of rebom (design 3.4).

rearm.rebomEncryptionSecretName: the generated Secret <release>-rebom-encryption.

rearm.rebomEncryptionGenerate: renders "true" when the chart generates and
mounts that Secret, nothing otherwise. rebom.backend.encryption absent or null:
on. The section false or "": off. A section map: generate absent or null is on;
false, "false" or "" is off (toString, so --set and --set-string agree); any
other value is on. Read with hasKey/index, never with `default`, which would
turn false into the default.

rearm.rebomEncryptionData: memoizes the pair in .Values.rebomEncryptionGenerated
(a dict with password and salt) and renders nothing. Modelled on
rearm.zotPassword: the existing Secret is looked up first so an upgrade keeps
the key; a Secret with only one of the two keys stops the render; else
password = randAlphaNum 48 and salt = sha256sum of randAlphaNum 64 (64
lowercase hex). Values are rendered nowhere but the Secret's data.
*/}}
{{- define "rearm.rebomEncryptionSecretName" -}}
{{- printf "%s-rebom-encryption" .Release.Name -}}
{{- end -}}

{{- define "rearm.rebomEncryptionGenerate" -}}
{{- $on := true -}}
{{- $backend := .Values.rebom.backend -}}
{{- if and (kindIs "map" $backend) (hasKey $backend "encryption") -}}
{{- $enc := index $backend "encryption" -}}
{{- if kindIs "map" $enc -}}
{{- if hasKey $enc "generate" -}}
{{- $gen := index $enc "generate" -}}
{{- if and (not (kindIs "invalid" $gen)) (has (toString $gen) (list "false" "")) -}}
{{- $on = false -}}
{{- end -}}
{{- end -}}
{{- else if and (not (kindIs "invalid" $enc)) (has (toString $enc) (list "false" "")) -}}
{{- $on = false -}}
{{- end -}}
{{- end -}}
{{- if $on -}}true{{- end -}}
{{- end -}}

{{- define "rearm.rebomEncryptionData" -}}
{{- if not (hasKey .Values "rebomEncryptionGenerated") -}}
{{- $name := include "rearm.rebomEncryptionSecretName" . -}}
{{- $existing := lookup "v1" "Secret" .Release.Namespace $name -}}
{{- $data := dict -}}
{{- if and $existing $existing.data -}}
{{- $data = $existing.data -}}
{{- end -}}
{{- $hasPassword := hasKey $data "password" -}}
{{- $hasSalt := hasKey $data "salt" -}}
{{- $pair := dict -}}
{{- if and $hasPassword $hasSalt -}}
{{- $pair = dict "password" (index $data "password" | b64dec) "salt" (index $data "salt" | b64dec) -}}
{{- else if or $hasPassword $hasSalt -}}
{{- fail (printf "Secret %s has only one of password and salt; rebom does not start with one of them. Restore the missing key or delete the Secret (stored integration keys then need setting again)." $name) -}}
{{- else -}}
{{- $pair = dict "password" (randAlphaNum 48) "salt" (randAlphaNum 64 | sha256sum) -}}
{{- end -}}
{{- $_ := set .Values "rebomEncryptionGenerated" $pair -}}
{{- end -}}
{{- end -}}

{{/*
Registry connection env for everything that talks to the artifact
registry. CE has a single consumer (the OCI artifact service); the
helper mirrors the Pro chart so the two stay diffable.

Kept in one place because these have to agree: pointing one at the
bundled registry while the other still reads the external
oci-registry-secrets (which the chart stops creating when the bundled
registry is on) leaves it authenticating with nothing.

The external-registry secret is REQUIRED. It used to be optional, on the
reasoning that a deployment managing it outside the chart should not be
blocked from starting -- but the artifact service has no anonymous mode,
so "starts without credentials" is not a working state, only a slower
failure. See the note on the refs below before making it optional again.
*/}}
{{- define "rearm.ociRegistryEnv" -}}
{{- $br := .Values.ociArtifactService.bundledRegistry -}}
{{- if $br.enabled }}
{{- $zotSecret := $br.existingSecret | default (printf "%s-zot-credentials" .Release.Name) }}
- name: REGISTRY_HOST
  value: {{ printf "%s-zot:5000" .Release.Name | quote }}
- name: REGISTRY_USERNAME
  valueFrom:
    secretKeyRef:
      name: {{ $zotSecret }}
      key: REGISTRY_USERNAME
- name: REGISTRY_TOKEN
  valueFrom:
    secretKeyRef:
      name: {{ $zotSecret }}
      key: REGISTRY_TOKEN
{{- else }}
{{- /* NOT optional. The oci-artifact service has no anonymous mode: healthCheck
     (main.go, wired at r.GET("/health")) calls Fatal when REGISTRY_USERNAME,
     REGISTRY_TOKEN or REGISTRY_HOST is empty, logging "REGISTRY_USERNAME or
     REGISTRY_TOKEN or REGISTRY_HOST not set". Note it dies on the first health
     PROBE rather than at startup -- the process comes up, the liveness probe hits
     /health, and it exits -- so there is no configuration in which an absent secret
     is survivable, only one in which the failure looks briefly like a healthy boot.

     With optional: true, a missing oci-registry-secrets does not stop the pod starting:
     it starts with empty credentials and dies, and keeps dying. Observed in a live
     deployment at 1560 restarts, showing only CrashLoopBackOff, with the actual cause
     (create_secret_in_chart false and no externally-managed secret) visible nowhere
     except the container log.

     Required instead, so kubernetes reports the real fault on the pod:
     CreateContainerConfigError, secret "oci-registry-secrets" not found. */}}
- name: REGISTRY_HOST
  value: {{ .Values.ociArtifactService.registryHost }}
- name: REGISTRY_USERNAME
  valueFrom:
    secretKeyRef:
      name: oci-registry-secrets
      key: REGISTRY_USERNAME
- name: REGISTRY_TOKEN
  valueFrom:
    secretKeyRef:
      name: oci-registry-secrets
      key: REGISTRY_TOKEN
{{- end }}
{{- end -}}

{{/*
Whether registry traffic is plain HTTP. The bundled registry is
in-cluster HTTP; an external one must not be, so the configured value
only applies when the bundled registry is off.
*/}}
{{- define "rearm.ociPlainHttp" -}}
{{- ternary "true" (.Values.ociArtifactService.usePlainHttp | default "false" | toString) .Values.ociArtifactService.bundledRegistry.enabled -}}
{{- end -}}
