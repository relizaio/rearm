{{/*
The encryption password and salt of the backend (RELIZAPROP_PASS,
RELIZAPROP_SALT and the old pair) when useDefaultSecrets is true. With
useDefaultSecrets false the backend reads the Secret reliza-props and nothing
of this file is used.

The pair is in the Secret <release>-backend-encryption, with the keys of
reliza-props. A Secret that exists is never changed. Without one,
rearm.backendEncryption.resolve looks at the backend that is deployed and
decides, so that an upgrade never replaces the pair an installation runs on:

  deployed backend without the variables     it runs on the values its image
                                             had: they are written down; with
                                             a Secret that lacks them: stop
  all four read this Secret                  the Secret is lost: stop
  all four read reliza-props                 as with useDefaultSecrets false:
                                             stop, unless this Secret holds
                                             the same pairs
  anything else on the deployed backend,     changed by hand: stop, also with
  a mixture of the three as well             a Secret, or with one lost
  no backend, but the database claim exists  a new random pair, with the
                                             former values as the old pair
  no backend and no claim                    a new random pair
  the render does not see the cluster        no Secret, only the reference
                                             (helm template, GitOps tools)

The answer is kept in .Values.rearmBackendEncryption (not a setting) so that
the Secret and NOTES.txt of one render see the same values.
*/}}
{{- define "rearm.backendEncryption.secretName" -}}
{{- printf "%s-backend-encryption" .Release.Name -}}
{{- end -}}

{{/* The values the images of this edition had before the chart kept the pair in a Secret. */}}
{{- define "rearm.backendEncryption.formerPair" -}}
{{- dict "pass" "pleasechange" "salt" "aaaaaaaa" | toJson -}}
{{- end -}}

{{- define "rearm.backendEncryption.installationType" -}}
OSS
{{- end -}}

{{/* Password and salt of a Secret as one string to compare; "" without a password. Takes data, password key, salt key. */}}
{{- define "rearm.backendEncryption.pair" -}}
{{- $data := index . 0 -}}
{{- $salt := index $data (index . 2) | default "" -}}
{{- with index $data (index . 1) -}}{{- printf "%s.%s" . $salt -}}{{- end -}}
{{- end -}}

{{- define "rearm.backendEncryption.resolve" -}}
{{- if not (kindIs "map" .Values.rearmBackendEncryption) -}}
{{- $ns := .Release.Namespace -}}
{{- $name := include "rearm.backendEncryption.secretName" . -}}
{{- $backend := printf "%s-backend" .Release.Name -}}
{{- $see := "See README.md of the chart, section Encryption password of the backend." -}}
{{- $former := include "rearm.backendEncryption.formerPair" . | fromJson -}}
{{- $formerPass := $former.pass | b64enc -}}
{{- $formerSalt := $former.salt | b64enc -}}
{{- $data := dict -}}
{{- $created := "" -}}

{{- /* What the deployed backend runs on. */ -}}
{{- $deployment := lookup "apps/v1" "Deployment" $ns $backend -}}
{{- $env := dict -}}
{{- $envFrom := false -}}
{{- if $deployment -}}
{{- range $deployment.spec.template.spec.containers -}}
{{- if eq .name $backend -}}
{{- range .env -}}{{- $_ := set $env .name . -}}{{- end -}}
{{- $envFrom = not (empty .envFrom) -}}
{{- end -}}
{{- end -}}
{{- end -}}
{{- /* Where the four variables come from. What is not named here counts as changed by hand. */ -}}
{{- $from := dict -}}
{{- range $var, $key := dict "RELIZAPROP_PASS" "encryption-pass" "RELIZAPROP_SALT" "encryption-salt" "RELIZAPROP_PASS_OLD" "encryption-pass-old" "RELIZAPROP_SALT_OLD" "encryption-salt-old" -}}
{{- $entry := index $env $var -}}
{{- $ref := ((($entry | default dict).valueFrom | default dict).secretKeyRef | default dict) -}}
{{- if not $entry -}}
{{- $_ := set $from "image" true -}}
{{- else if and (has $ref.name (list $name "reliza-props")) (eq ($ref.key | default "") $key) -}}
{{- $_ := set $from $ref.name true -}}
{{- else -}}
{{- $_ := set $from "hand" true -}}
{{- end -}}
{{- end -}}
{{- $place := ternary (keys $from | first) "hand" (eq (len $from) 1) -}}
{{- $byHand := printf "The encryption password, its salt or the old pair was changed by hand or by a tool on the Deployment %s. Save the Deployment first and do not remove the variables: the stored credentials need their values. The steps that move them into the Secret %s are in README.md of the chart, section Variables set on the Deployment by hand." $backend $name -}}
{{- $onImageValues := and $deployment (eq $place "image") (not $envFrom) -}}
{{- $type := (index $env "RELIZAPROP_INSTALLATION_TYPE" | default dict).value | default "" -}}
{{- if and $onImageValues (ne (eq $type "OSS") (eq (include "rearm.backendEncryption.installationType" .) "OSS")) -}}
{{- fail (printf "The deployed backend is of another ReARM edition and runs on the encryption password of its image. Upgrade it with the newest chart of its own edition first, which writes that password into the Secret %s, then change to this chart. %s" $name $see) -}}
{{- end -}}

{{- $secret := lookup "v1" "Secret" $ns $name -}}
{{- if $secret -}}
{{- $data = $secret.data | default dict -}}
{{- if not (and (index $data "encryption-pass") (index $data "encryption-salt")) -}}
{{- fail (printf "Secret %s must hold encryption-pass and encryption-salt, and one of them is missing or empty. Restore it from your copy. %s" $name $see) -}}
{{- end -}}
{{- if ne (empty (index $data "encryption-pass-old")) (empty (index $data "encryption-salt-old")) -}}
{{- fail (printf "Secret %s holds one of encryption-pass-old and encryption-salt-old without the other. Set both or none. %s" $name $see) -}}
{{- end -}}
{{- $held := list (include "rearm.backendEncryption.pair" (list $data "encryption-pass" "encryption-salt")) (include "rearm.backendEncryption.pair" (list $data "encryption-pass-old" "encryption-salt-old")) | compact -}}
{{- if and $onImageValues (not (has (printf "%s.%s" $formerPass $formerSalt) $held)) -}}
{{- fail (printf "The deployed backend runs on the default encryption password of its image, and the Secret %s does not hold it. Add that pair to the Secret as the old pair. %s" $name $see) -}}
{{- end -}}
{{- if eq $place "hand" -}}
{{- fail $byHand -}}
{{- end -}}
{{- if eq $place "reliza-props" -}}
{{- $own := (lookup "v1" "Secret" $ns $place).data | default dict -}}
{{- $current := include "rearm.backendEncryption.pair" (list $own "encryption-pass" "encryption-salt") -}}
{{- $old := include "rearm.backendEncryption.pair" (list $own "encryption-pass-old" "encryption-salt-old") | default $current -}}
{{- if not (and (has $current $held) (has $old $held)) -}}
{{- fail (printf "The deployed backend reads its encryption password from another place than the Secret %s, and that Secret does not hold the same pair. Keep useDefaultSecrets false, or copy the pair into the Secret first. %s" $name $see) -}}
{{- end -}}
{{- end -}}

{{- else if $deployment -}}
{{- if eq $place "hand" -}}
{{- fail $byHand -}}
{{- end -}}
{{- if eq $place $name -}}
{{- fail (printf "Secret %s is missing and the deployed backend reads its encryption password from it. Restore it from your copy; a new password would make the stored integration keys unreadable. %s" $name $see) -}}
{{- end -}}
{{- if eq $place "reliza-props" -}}
{{- fail (printf "The deployed backend has an encryption password or salt of its own, and useDefaultSecrets true would replace it. Keep useDefaultSecrets false, or copy the pair into the Secret %s first. %s" $name $see) -}}
{{- end -}}
{{- if $envFrom -}}
{{- fail (printf "The deployed backend takes variables from envFrom, which this chart does not set, and an encryption password may be among them. Make the Secret %s by hand with the pair in use. %s" $name $see) -}}
{{- end -}}
{{- $created = "former" -}}
{{- $data = dict "encryption-pass" $formerPass "encryption-salt" $formerSalt "encryption-pass-old" $formerPass "encryption-salt-old" $formerSalt -}}

{{- else if not (lookup "v1" "Secret" $ns "") -}}
{{- /* A list is never empty on a cluster, also without a single item. Empty means lookup is off. */ -}}
{{- $created = "blind" -}}

{{- else -}}
{{- $external := .Values.use_external_postgres -}}
{{- $claim := false -}}
{{- if not $external -}}
{{- $storage := .Values.postgresql.primary.persistence -}}
{{- $claimName := $storage.existingClaim | default (printf "%s-%s-postgresql-0" ($storage.volumeName | default "data") .Release.Name) -}}
{{- $claim = not (empty (lookup "v1" "PersistentVolumeClaim" $ns $claimName)) -}}
{{- end -}}
{{- if and .Release.IsUpgrade (or $external $claim) -}}
{{- fail (printf "Neither the Deployment %s nor the Secret %s exists, so this upgrade cannot tell which encryption password the database was written with. Restore the Secret from your copy, or bring the Deployment back with helm rollback and upgrade again. %s" $backend $name $see) -}}
{{- end -}}
{{- $created = ternary "external" (ternary "claim" "new" $claim) (not (empty $external)) -}}
{{- $data = dict "encryption-pass" (randAlphaNum 48 | b64enc) "encryption-salt" (randAlphaNum 64 | sha256sum | b64enc) -}}
{{- if $claim -}}
{{- $_ := set $data "encryption-pass-old" $formerPass -}}
{{- $_ := set $data "encryption-salt-old" $formerSalt -}}
{{- end -}}
{{- end -}}

{{- $isFormer := eq (include "rearm.backendEncryption.pair" (list $data "encryption-pass" "encryption-salt")) (printf "%s.%s" $formerPass $formerSalt) -}}
{{- $_ := set .Values "rearmBackendEncryption" (dict "data" $data "created" $created "isFormer" $isFormer) -}}
{{- end -}}
{{- end -}}

{{/* The part of NOTES.txt. Prints no value. */}}
{{- define "rearm.backendEncryption.notes" -}}
{{- if .Values.useDefaultSecrets }}
{{- include "rearm.backendEncryption.resolve" . }}
{{- $r := .Values.rearmBackendEncryption }}
{{- $name := include "rearm.backendEncryption.secretName" . }}
{{- if ne $r.created "blind" }}

Encryption password of the backend: Secret {{ $name }}.
{{- if $r.isFormer }}
This installation encrypts the integration keys it stores with the default password of earlier
releases, which every installation on default settings shares. Nothing changed for it now. Set a
password of your own, and keep the one in use now as the old pair, because what is stored already
is read with it: README.md of the chart, "Set a password of your own".
{{- else }}
Keep a copy of the Secret outside of the cluster, and not beside the database backups: without it
the integration keys in the database, or in a backup of it, cannot be read.
   kubectl get secret --namespace {{ .Release.Namespace }} {{ $name }} -o yaml
{{- if eq $r.created "claim" }}
It was generated now, for a database volume that exists already. The integration keys in it are read
with the password and salt of the earlier installation, which have to be in the Secret as the old
pair. Which installation filled the volume?
 - The same ReARM edition as this one, on the default password of earlier releases: its keys can be
   read, the chart has set that password and its salt as the old pair.
 - Another ReARM edition, or an installation with another password: its keys cannot be read yet, and
   they are not lost. Put its password and salt in as the old pair: README.md of the chart,
   "A database that is older than the Secret".
{{- else if eq $r.created "external" }}
It was generated now. If an earlier installation of ReARM filled your database, put its password and
salt in as the old pair: README.md of the chart, "A database that is older than the Secret".
{{- else if eq $r.created "new" }}
It was generated now.
{{- end }}
{{- end }}
{{- end }}
{{- end }}
{{- end -}}
