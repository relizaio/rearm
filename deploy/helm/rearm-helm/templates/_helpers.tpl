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

{{/*
Keycloak admin password (create_secret_in_chart: regular).

rearm.keycloakAdmin.resolve decides once per render where the value of
ADMIN_PASSWORD in the Secret <release>-keycloak comes from, and keeps the
answer in .Values.rearmKeycloakAdminResolved (not a setting) so that the
Secret and NOTES.txt of one render see the same value:

  values     keycloak.secrets.adminpassword is set: used as it is. It must
             be a string: Helm reads an unquoted number, true or false in
             another form than it was written, so such a value stops the
             render (as it did before this helper), with a message that does
             not print it.
  existing   it is not set and the Secret already has the key: that value,
             so an upgrade never changes it.
  generated  it is not set and the Secret has no such key: 32 random
             characters, and the Secret gets helm.sh/resource-policy: keep
             (the Keycloak database volume survives helm uninstall, and
             Keycloak takes the password only when it first starts on an
             empty database). The policy is kept at later upgrades.

Rendered without cluster access (helm template, render-then-apply) lookup
finds nothing, so an unset value is generated anew at every render: set
the value, or use sealed or none.

Written without and/or over the lookup result: Helm before 3.10 evaluates
every argument.
*/}}
{{- define "rearm.keycloakAdmin.resolve" -}}
{{- if not (kindIs "map" .Values.rearmKeycloakAdminResolved) -}}
{{- $given := "" -}}
{{- if kindIs "map" .Values.keycloak.secrets -}}
{{- if not (kindIs "invalid" .Values.keycloak.secrets.adminpassword) -}}
{{- if not (kindIs "string" .Values.keycloak.secrets.adminpassword) -}}
{{- fail (printf "keycloak.secrets.adminpassword must be a string, and Helm read it as %s. Helm changes the form of a number, true or false that is written without quotes: put the value in quotes in the values file, or give it with --set-string." (kindOf .Values.keycloak.secrets.adminpassword)) -}}
{{- end -}}
{{- $given = .Values.keycloak.secrets.adminpassword -}}
{{- end -}}
{{- end -}}
{{- $existing := lookup "v1" "Secret" .Release.Namespace (printf "%s-keycloak" .Release.Name) -}}
{{- $data := dict -}}
{{- $annotations := dict -}}
{{- if kindIs "map" $existing -}}
{{- if kindIs "map" $existing.data -}}{{- $data = $existing.data -}}{{- end -}}
{{- if kindIs "map" $existing.metadata -}}
{{- if kindIs "map" $existing.metadata.annotations -}}{{- $annotations = $existing.metadata.annotations -}}{{- end -}}
{{- end -}}
{{- end -}}
{{- $keep := eq (toString (get $annotations "helm.sh/resource-policy")) "keep" -}}
{{- $password := "" -}}
{{- $source := "" -}}
{{- if $given -}}
{{- $password = $given -}}
{{- $source = "values" -}}
{{- else if hasKey $data "ADMIN_PASSWORD" -}}
{{- $password = toString (get $data "ADMIN_PASSWORD") | b64dec -}}
{{- $source = "existing" -}}
{{- else -}}
{{- $password = randAlphaNum 32 -}}
{{- $source = "generated" -}}
{{- $keep = true -}}
{{- end -}}
{{- $_ := set .Values "rearmKeycloakAdminResolved" (dict "password" $password "source" $source "keep" $keep) -}}
{{- end -}}
{{- end -}}

{{- define "rearm.keycloakAdmin.password" -}}
{{- include "rearm.keycloakAdmin.resolve" . -}}
{{- .Values.rearmKeycloakAdminResolved.password -}}
{{- end -}}

{{- define "rearm.keycloakAdmin.source" -}}
{{- include "rearm.keycloakAdmin.resolve" . -}}
{{- .Values.rearmKeycloakAdminResolved.source -}}
{{- end -}}

{{- define "rearm.keycloakAdmin.keep" -}}
{{- include "rearm.keycloakAdmin.resolve" . -}}
{{- if .Values.rearmKeycloakAdminResolved.keep -}}true{{- end -}}
{{- end -}}

{{/*
create_secret_in_chart: sealed. The chart cannot seal a value, so it cannot generate one. The
SealedSecret renders keycloak.secrets.adminpassword as it is, set or not, and never stops the render:
an upgrade of an installation whose Secret was unsealed earlier goes through, and the controller
leaves that Secret alone while it cannot unseal the new document. This helper only tells NOTES.txt
that the value is missing.
*/}}
{{- define "rearm.keycloakAdmin.sealedMissing" -}}
{{- $missing := true -}}
{{- if kindIs "map" .Values.keycloak.secrets -}}
{{- if .Values.keycloak.secrets.adminpassword -}}{{- $missing = false -}}{{- end -}}
{{- end -}}
{{- if $missing -}}true{{- end -}}
{{- end -}}
