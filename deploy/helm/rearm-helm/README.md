# ReARM Helm chart

[ReARM](https://rearmhq.com) is a release and supply chain evidence manager: it stores SBOMs, xBOMs, VEX and other release artifacts per release, tracks their vulnerabilities and serves them over the Transparency Exchange API (TEA). This chart installs ReARM Community Edition on Kubernetes.

## Installing

Prerequisites: a Kubernetes cluster and Helm 3.10 or later.

Prepare a values file (`rearm-values.yaml`) as described in the [installation guide](https://docs.rearmhq.com/installation/), then run:

```bash
helm upgrade --install --create-namespace -n rearm -f rearm-values.yaml rearm oci://registry.relizahub.com/library/rearm
```

The guide also covers the login URIs, the Keycloak admin credentials and the first administrative user.

## Reference

Every option of this chart is documented in `values.yaml`, next to the value. The sections below hold what needs more room than a comment.

`values.schema.json` holds the type and a short description of each value. Helm checks your values against it on every install, upgrade and `helm template`. It is permissive: it refuses only a value of the wrong kind, such as text where a section belongs, and it accepts keys it does not know. A change to the keys of `values.yaml` needs the same change there: `python3 tests/check_values_schema.py` compares the two.

## Run mode of the artifact service

The value `ociArtifactService.ginMode` sets the gin mode of the oci-artifact service; the chart renders it as `GIN_MODE` of the `rearm-oci-artifact` container.

- `release`, the default. Empty, `null` or a values file without the key also give `release`, so an upgrade with an old values file needs no edit.
- `debug`, for debugging only. The service then prints the gin warning, its route list and gin debug lines at start, and the log line of a recovered panic also holds the request line and headers.
- Any other value stops `helm template`, `helm install` and `helm upgrade` with `ociArtifactService.ginMode: "<value>" is not release or debug.`, and the running pod is not touched.

Request logging (`logFormatType`, `logLevel`) is the service's own and does not depend on the mode. The line to wait for at start is `Server starting on port 8083`. Render check: `helm template rearm . -n rearm | python3 tests/check_oci_gin_mode.py release` (or `debug` with `--set ociArtifactService.ginMode=debug`).

## Encryption password of the backend

The backend encrypts the credentials it stores in the database (integration keys, webhook and notification secrets, the SBOM signing key and the like) with a password and a salt, and it signs the short-lived API tokens with keys made from the same pair.

With `useDefaultSecrets: true`, the chart keeps the pair in the Secret `<release>-backend-encryption`:

| Key | Content |
|---|---|
| `encryption-pass` | the password in use |
| `encryption-salt` | the salt in use: hexadecimal digits, an even number of them, no line break at the end |
| `encryption-pass-old`, `encryption-salt-old` | an earlier pair, used only to read what was stored with it. Optional, both or none |

- **A new installation** gets a random pair. When it finds the database volume of an earlier installation, it also gets the default pair of earlier releases as the old pair: see "A database that is older than the Secret" below.
- **An upgrade** keeps the pair the installation runs on. The first upgrade to this chart from a release without the Secret writes down the default password of earlier releases, which that installation runs on. `helm upgrade` prints a note while it is in use: see "Set a password of your own" below.
- **The Secret is never changed by the chart** once it exists, and `helm uninstall` leaves it in place. A later installation under the same release name in the same namespace uses it again.

With `useDefaultSecrets: false`, the backend reads the same four keys from your own Secret `reliza-props`, as before, and the chart makes no pair. Before you change from true to false, copy the pair into `reliza-props`: the backend needs all four keys there, so without an old pair put the pair in use into the old keys too.

**Keep a copy of the Secret** outside of the cluster and not beside the database backups. The backup jobs of the chart do not save it, and without it the stored credentials cannot be read, also not from a restored database.

`helm` reads the Secrets, the backend Deployment and the database volume claim of the namespace to find out which case applies. If one of these reads is refused, the installation or upgrade stops and nothing is changed.

### Set a password of your own

What is stored already stays encrypted with the pair in use now, so that pair moves to the old keys. Do this once, and only while the old keys are absent or hold the same values as the pair in use: there is room for one old pair, and **the old pair must stay in the Secret for good**, because this release does not encrypt stored values again. Do not set the variables on the backend Deployment itself, also when the log of the backend asks for `RELIZAPROP_PASS`: the next upgrade would stop.

```bash
umask 077; ns=<ns>; release=<release>; secret=$release-backend-encryption; now=$(date +%Y%m%d-%H%M%S)
key() { kubectl -n $ns get secret $secret -o jsonpath="{.data.$1}"; }
pass=; salt=
old_pass=$(key encryption-pass-old) && old_salt=$(key encryption-salt-old) && pass=$(key encryption-pass) && salt=$(key encryption-salt)
if [ -z "$pass" ] || [ -z "$salt" ]; then
  echo "The Secret could not be read, nothing was changed."
elif [ -n "$old_pass" ] && [ "$old_pass $old_salt" != "$pass $salt" ]; then
  echo "The Secret has an old pair of its own already, nothing was changed."
else
  kubectl -n $ns get secret $secret -o yaml > backend-encryption-$now-before.yaml
  new_pass=$(openssl rand -hex 32 | tr -d '\n' | base64 | tr -d '\n')
  new_salt=$(openssl rand -hex 32 | tr -d '\n' | base64 | tr -d '\n')
  kubectl -n $ns patch secret $secret --type merge -p "{\"data\":{\"encryption-pass\":\"$new_pass\",\"encryption-salt\":\"$new_salt\",\"encryption-pass-old\":\"$pass\",\"encryption-salt-old\":\"$salt\"}}"
  kubectl -n $ns get secret $secret -o yaml > backend-encryption-$now-after.yaml
fi
```

Keep both files as your copies, and not in a source code repository.

Then run `helm upgrade` once, with the chart version and the values the installation has now, and restart the backend after it:

```bash
helm upgrade $release <chart> --version <version> --namespace $ns --values <your values file>
kubectl -n $ns rollout restart deploy/$release-backend
```

The upgrade changes nothing else, but from then on helm has the new pair in its last revision. Without it, the next upgrade that fails and is rolled back (`--atomic`, `helm rollback`) writes the earlier pair back.

What is stored after the restart uses the new pair. API tokens issued before are still accepted until they expire.

`helm rollback` to a revision from before the change puts the earlier content of the Secret back: put your copy of the new Secret in place again after it. When Helm 4 stops this rollback with a conflict at the Secret, the same rollback goes through with `--force-conflicts`. After a rollback to a release from before the Secret, the backend runs on the default pair of its image, and reads what was stored with a later pair only after the next upgrade.

### A database that is older than the Secret

A new installation can meet a database that an earlier one filled: its volume claim outlived the uninstall, a backup was restored, or `use_external_postgres` points to it. The backend reads the stored credentials only if the pair of the earlier installation, its password and its salt, is in the Secret as the pair in use or as the old pair. Until then the integrations fail as if they had no key, and the log of the backend (`kubectl -n <ns> logs deploy/<release>-backend`) says `decryption failed` when one is used. Nothing is lost by that: they work again as soon as the right old pair is in the Secret and the backend was restarted. What you store meanwhile uses the pair in use, and stays readable as long as that pair is in the Secret.

- **An earlier installation of the same ReARM edition, on the default password of earlier releases:** when the chart finds the volume claim, it makes a new random pair and sets that default pair as the old pair. The stored credentials can be read, and nothing else is needed for it. In a restored backup or an external database the chart cannot see it: put the pair in as below.
- **An earlier installation of another ReARM edition:** the volume does not say which edition filled it, so the chart sets the default pair of its own edition as the old pair, and that one reads nothing here. Put in the pair of the other edition as below.
- **An earlier installation with any other pair:** put that pair in as below. If its Secret has an old pair that differs from the pair in use, take over all four values instead ("Make or restore the Secret by hand"), and do it before you store anything new: there is room for one old pair.

| The earlier installation ran on | Where its password and salt are |
|---|---|
| the default password of this edition | in this chart, which `helm pull <chart> --version <version> --untar` unpacks: `templates/_backend-encryption.tpl`, the two values after `pass` and `salt` in `rearm.backendEncryption.formerPair`, as plain text and without the quotes |
| the default password of another ReARM edition | in the same place of the newest chart of that edition: `helm pull <chart of that edition> --untar`. The pair is the same for every earlier release of that edition. When that chart has no such file, it is in the backend image of the release you ran, see below |
| a password of its own, or one that a chart had generated | in your copy of its Secret, `reliza-props` or `<release>-backend-encryption`. The values there are base64: decode each with `base64 -d` |

The image is `image.backEndImage` in the `values.yaml` of the chart you ran. `docker run --rm --entrypoint cat <image> /app/config/application.yaml` shows the file. The pair is under `relizaprops`, `encryption`: `shippedDefault` and `shippedDefaultSalt`, or in releases that do not have these two the defaults of `password` and `salt`, the part between the colon and the closing brace.

Keep a copy of the Secret as it is now. Then put the two into the old keys, as plain text: the commands encode them. If another edition or an installation with another password filled the database, the old keys may hold the default pair of this edition, which the chart has set. It reads nothing there: replace it. The pair in use stays as it is.

```bash
ns=<ns>; release=<release>; secret=$release-backend-encryption
{
  printf 'Password of the earlier installation: '; IFS= read -rs pass; echo
  printf 'Its salt: '; IFS= read -rs salt; echo
  if [ -z "$pass" ] || [ -z "$salt" ]; then
    echo "The password or the salt is empty, nothing was changed."
  else
    old_pass=$(printf %s "$pass" | base64 | tr -d '\n'); old_salt=$(printf %s "$salt" | base64 | tr -d '\n')
    kubectl -n $ns patch secret $secret --type merge -p "{\"data\":{\"encryption-pass-old\":\"$old_pass\",\"encryption-salt-old\":\"$old_salt\"}}"
  fi
}
```

Then run `helm upgrade` once, with the chart version and the values the installation has now, restart the backend, and save a new copy of the Secret:

```bash
helm upgrade $release <chart> --version <version> --namespace $ns --values <your values file>
kubectl -n $ns rollout restart deploy/$release-backend
```

If the log still says `decryption failed` when an earlier integration is used, one of the two was not right: repeat both blocks.

The same holds for a release that gets another name: its Secret has another name too, so copy the four values.

### GitOps tools and helm template

A tool that renders the chart without the cluster (`helm template`, Argo CD) cannot see which pair is in use. The output then has no Secret, only the reference to it, and is the same at each render. Make the Secret once by hand, before the first sync:

- For an installation that ran on the default password of earlier releases, use that pair, as the pair in use and as the old pair. It is in `templates/_backend-encryption.tpl` of this chart, `rearm.backendEncryption.formerPair`; for a database that another ReARM edition filled it is the pair of that edition, see the table above. Any other password makes the stored credentials unreadable. The default pair is the same for all installations on default settings, and no note will remind you of it here, because such a tool does not show the notes of helm. So the next step is "Set a password of your own", without the `helm upgrade` in it.
- For a new installation, make a random pair.

Until the Secret exists, the new backend pod waits with `CreateContainerConfigError` and the old one keeps running.

### Make or restore the Secret by hand

The labels and annotations let a later `helm upgrade` take the Secret over; without them helm stops with `invalid ownership metadata`. The values under `data` are base64. A copy of this Secret made with `kubectl get secret -o yaml` has all of this already: remove `resourceVersion`, `uid` and `creationTimestamp` from its `metadata`, then `kubectl apply -f` it.

```yaml
apiVersion: v1
kind: Secret
metadata:
  name: <release>-backend-encryption
  namespace: <ns>
  labels:
    app.kubernetes.io/managed-by: Helm
  annotations:
    meta.helm.sh/release-name: <release>
    meta.helm.sh/release-namespace: <ns>
    helm.sh/resource-policy: keep
type: Opaque
data:
  encryption-pass: <base64>
  encryption-salt: <base64>
  encryption-pass-old: <base64>
  encryption-salt-old: <base64>
```

### Variables set on the Deployment by hand

`kubectl set env` and the like can change `RELIZAPROP_PASS`, `RELIZAPROP_SALT` or the old pair on the backend Deployment itself: to a value, or to a reference to another Secret or a ConfigMap. So can a tool that changes what helm renders (a post-renderer, kustomize): take the change out of the tool before step 4, not earlier.

- **With `useDefaultSecrets: true`** the next upgrade then stops before it changes anything.
- **With `useDefaultSecrets: false`** the chart does not look at the variables, and the next upgrade can fail at them (`env[...].valueFrom: Invalid value`, or a conflict on Helm 4) or set them back. Take the steps before it, with `secret=reliza-props` in place of the Secret in the first line of step 1.

**Do not remove the variables:** what was stored since the change can be read only with their values. The steps move the values into the Secret and let the Deployment read them from there. Run the blocks one at a time, in the same bash shell.

**1. Save what is there now**, before anything else:

```bash
umask 077; ns=<ns>; release=<release>; secret=$release-backend-encryption; now=$(date +%Y%m%d-%H%M%S)
kubectl -n $ns get deploy $release-backend -o yaml > backend-deployment-$now.yaml
kubectl -n $ns get secret $secret -o yaml > backend-encryption-$now-before.yaml
```

Keep both files as your copies, and not in a source code repository. Do not delete a Secret or ConfigMap that the variables name before step 4 is done, and after it only when nothing in the Deployment names it any more. `NotFound` for the Secret is right when `useDefaultSecrets` is true and the installation comes from a release without it. When you get it although `helm -n <ns> get manifest <release>` shows the Secret itself, it was lost: restore it from your copy, or make it by hand with the values of the last upgrade that this manifest shows, without the old keys when it has none ("Make or restore the Secret by hand"). Not with `helm rollback`, which can change the variables. Then run this block again.

**2. Put the pair in use into the Secret**, and the pair from before the change into its old keys. The block reads each value where the Deployment takes it. If a variable is set nowhere, the backend has the default of earlier releases from its image, and the block asks for that default password and its salt. **Do not enter your own there.** What you type is not shown. The table in "A database that is older than the Secret" says where the two are in the chart you upgrade to: in its first row, or in the second when this upgrade also changes the ReARM edition.

```bash
{
  key() { kubectl -n $ns get $1 $2 -o go-template="{{with .data}}{{with index . \"$3\"}}{{.}}{{end}}{{end}}"; }
  value() ( # variable $1 in base64, or - when it is set nowhere; $2 is its key in the Secret
    set -o pipefail; read -r kind name key < <(sed -n "s/^$1 //p" <<< "$env")
    case $kind:$name:$key in
      value::) v=$(kubectl -n $ns get deploy $release-backend -o jsonpath="{.spec.template.spec.containers[?(@.name=='$release-backend')].env[?(@.name=='$1')].value}" && echo .) && v=${v%.} d='$' &&
        [[ ${v//$d$d/} != *"$d("* ]] && printf %s "${v//$d$d/$d}" | base64 | tr -d '\n' | grep . ;; # Kubernetes makes one $ of $$
      secretKeyRef:$secret:$2) key secret $name $key ;;
      secretKeyRef:$secret:*) false ;;
      secretKeyRef:reliza-props:*) echo "$1 reads reliza-props, see the table below." >&2; exit 1 ;;
      secretKeyRef:*) key secret $name $key | grep . ;;
      configMapKeyRef:*) key configmap $name $key | base64 | tr -d '\n' | grep . ;;
      ::) [[ $env != *envFrom* ]] && printf - ;;
      *) false ;;
    esac || { echo "$1 could not be read (${kind:-envFrom}${name:+ $name $key})." >&2; exit 1; }
  )
  default_pair=; old_by_hand=
  if env=$(kubectl -n $ns get deploy $release-backend -o go-template='{{range .spec.template.spec.containers}}{{if eq .name "'$release-backend'"}}{{range .env}}{{.name}}{{range $kind, $from := .valueFrom}} {{$kind}} {{or $from.name ""}} {{or $from.key ""}}{{else}} value{{end}}{{"\n"}}{{end}}{{if .envFrom}}envFrom{{"\n"}}{{end}}{{end}}{{end}}') && [ -n "$env" ] &&
     pairs=$(kubectl -n $ns get secret $secret --ignore-not-found -o go-template='{{with .data}}{{or (index . "encryption-pass") ""}} {{or (index . "encryption-salt") ""}}{{"\n"}}{{or (index . "encryption-pass-old") ""}} {{or (index . "encryption-salt-old") ""}}{{end}}') &&
     pass=$(value RELIZAPROP_PASS encryption-pass) && salt=$(value RELIZAPROP_SALT encryption-salt) &&
     old_pass=$(value RELIZAPROP_PASS_OLD encryption-pass-old) && old_salt=$(value RELIZAPROP_SALT_OLD encryption-salt-old); then
    held=$(sed 1d <<< "$pairs")
    if [ "${old_pass/#-/${held% *}} ${old_salt/#-/${held#* }}" != "${held:- }" ]; then
      old_by_hand=1; old_pass=${old_pass:--}; old_salt=${old_salt:--}
    elif [[ $old_pass$old_salt == *-* ]] && { [ -z "${held% }" ] || [[ $env != *" $secret "* ]]; }; then
      default_pair=-; old_pass=-
    fi
    if [[ "$pass $salt $old_pass $old_salt" == *-* ]]; then
      printf 'Default password of earlier releases: '; IFS= read -rs default_pass; echo
      printf 'Default salt of earlier releases: '; IFS= read -rs default_salt; echo
      default_pass=$(printf %s "$default_pass" | base64 | tr -d '\n'); default_salt=$(printf %s "$default_salt" | base64 | tr -d '\n')
      pass=${pass/#-/$default_pass}; salt=${salt/#-/$default_salt}; old_pass=${old_pass/#-/$default_pass}; old_salt=${old_salt/#-/$default_salt}
      default_pair=${default_pair:+$default_pass $default_salt}
      if [ -z "$default_pass" ] || [ -z "$default_salt" ]; then pass=; fi
    fi
    others=$(printf '%s\n' "$pass $salt" "$pairs" "$default_pair" | awk 'NR == 1 { use = $0 } NF && $0 != use && !seen[$0]++')
    if [ -z "$pass" ] || [ -z "$salt" ]; then
      echo "A password or a salt is missing, nothing was changed."
    elif [ -z "$old_by_hand" ] && [[ $others == *$'\n'* ]]; then
      if [[ $'\n'$pairs$'\n\n' == *$'\n'"$default_pair"$'\n'* ]]; then
        echo "The Secret has an old pair of its own already, nothing was changed."
      else
        echo "The Secret does not hold the default pair of earlier releases, nothing was changed."
      fi
    else
      if [ -z "$old_by_hand" ]; then read -r old_pass old_salt <<< "${others:-$pass $salt}"; fi
      data="data: {encryption-pass: \"$pass\", encryption-salt: \"$salt\", encryption-pass-old: \"$old_pass\", encryption-salt-old: \"$old_salt\"}"
      if [ $secret = reliza-props ]; then
        kubectl -n $ns patch secret $secret --type merge --patch-file /dev/stdin <<< "$data"
      else
        kubectl apply -f - <<EOF
apiVersion: v1
kind: Secret
metadata:
  name: $secret
  namespace: $ns
  labels: {app.kubernetes.io/managed-by: Helm}
  annotations: {meta.helm.sh/release-name: $release, meta.helm.sh/release-namespace: $ns, helm.sh/resource-policy: keep}
type: Opaque
$data
EOF
      fi
    fi
  else
    echo "The variables or the Secret could not be read, nothing was changed."
  fi
}
```

| The block says | |
|---|---|
| `created`, `configured`, `unchanged` or `patched` | Go on with step 3. When a tool of yours writes `reliza-props`, change the values at its source too, before step 3. A warning about `last-applied-configuration` has no meaning here |
| The Secret has an old pair of its own already | Three pairs are in play, and there is room for two. The Secret stays as it is, and with step 3 the backend goes back to its pair. What was stored since the change cannot be read any more then and has to be entered again. If that is too much, do not go on: the backend runs as before, and only the upgrade waits. In step 3 try only an integration from before the change, and do not go back for the others. The pair that was set by hand is then only in the first file of step 1, or in the object that the variables name |
| The Secret does not hold the default pair of earlier releases | No variable reads this Secret: it was made by hand, or comes from another installation. Put the default pair into its old keys as in "A database that is older than the Secret", without the upgrade there, then start again with step 1 |
| ... reads `reliza-props` | `useDefaultSecrets` is false, or was until this upgrade: leave it false for now, and start again with step 1 and `secret=reliza-props`. If it was true all along, do as in the next row |
| ... could not be read (...) | Nothing was changed, and the backend runs as before. Put a missing object or key back. When the value comes from another kind of place, or from another key of this Secret, set the variable to that value in plain text (in a Secret it is base64), with each `$` in it written twice: `kubectl -n $ns set env deploy/$release-backend '<NAME>=<value>'`. Then start again with step 1 |
| anything else | Nothing was changed, and the backend runs as before. Do not go on: put right what the message names, then run step 2 again |

**3. Save the new Secret, and let the Deployment read it:**

```bash
umask 077; optional=true; if [ "$secret" = reliza-props ]; then optional=null; fi
kubectl -n $ns get secret ${secret:?is not set, run the first line of step 1 again with the same Secret} -o yaml > backend-encryption-$now-after.yaml &&
kubectl -n $ns patch deploy $release-backend --type strategic -p "
spec:
  template:
    spec:
      containers:
        - name: $release-backend
          env:
            - {name: RELIZAPROP_PASS, value: null, valueFrom: {configMapKeyRef: null, fieldRef: null, resourceFieldRef: null, secretKeyRef: {name: $secret, key: encryption-pass, optional: null}}}
            - {name: RELIZAPROP_SALT, value: null, valueFrom: {configMapKeyRef: null, fieldRef: null, resourceFieldRef: null, secretKeyRef: {name: $secret, key: encryption-salt, optional: null}}}
            - {name: RELIZAPROP_PASS_OLD, value: null, valueFrom: {configMapKeyRef: null, fieldRef: null, resourceFieldRef: null, secretKeyRef: {name: $secret, key: encryption-pass-old, optional: $optional}}}
            - {name: RELIZAPROP_SALT_OLD, value: null, valueFrom: {configMapKeyRef: null, fieldRef: null, resourceFieldRef: null, secretKeyRef: {name: $secret, key: encryption-salt-old, optional: $optional}}}
" && kubectl -n $ns rollout status deploy/$release-backend
```

If `kubectl get` or `kubectl patch` itself prints an error, the Deployment is as before: put the cause right and repeat this block.

Then use an integration that was stored before the change by hand, which the backend reads with the old pair, and one stored since that change. If the new pod does not start or its log says `decryption failed`, go back, which brings the variables back as they were changed by hand, and look for the cause:

```bash
# only to go back, after the patch was made
kubectl -n $ns rollout undo deploy/$release-backend
```

If step 2 asked you for the default password and salt, one of the two may not have been right. Then also delete the Secret, if step 2 said `created`, and start again with step 1. When you notice the mistake before step 3, leave out `rollout undo`. **Never delete a Secret that was there before step 2:** put your copy from step 1 in its place again instead ("Make or restore the Secret by hand").

```bash
# only when step 2 said: created
kubectl -n $ns delete secret $secret
```

**4. Run the upgrade**, without `--atomic` or `--rollback-on-failure`:

```bash
helm upgrade $release <chart> --version <version> --namespace $ns --values <your values file>
```

If it fails, put the cause right and repeat it. If helm rolled it back, the earlier content of the Secret can be back too: before you repeat the upgrade, put your copy from step 3 in place again ("Make or restore the Secret by hand"), and restart the backend after it with `kubectl -n $ns rollout restart deploy/$release-backend`.

### When an upgrade stops

| Message | What to do |
|---|---|
| Secret ... is missing and the deployed backend reads its encryption password from it | Restore the Secret from your copy. If you have none, or an upgrade with `--cleanup-on-fail` removed it, run `helm -n <ns> rollback <release> <revision>` with the revision that `helm -n <ns> history <release>` shows as `deployed`. Then upgrade again |
| Secret ... must hold encryption-pass and encryption-salt; holds one of ... without the other | Restore the Secret from your copy, or complete it |
| The deployed backend runs on the default encryption password of its image, and the Secret ... does not hold it | The Secret was made by hand, comes from another installation, or you rolled back to a release from before it. Keep your copy of it for good, because an old pair in it is written over now. Then put the default pair of earlier releases into its old keys: it is in `templates/_backend-encryption.tpl`, `rearm.backendEncryption.formerPair`, and the values under `data` are base64 |
| The deployed backend takes variables from envFrom | Something other than this chart added `envFrom` to the Deployment. Make the Secret by hand (above) with the four values in use: those from there, and for each one that is not there the default of earlier releases |
| The encryption password, its salt or the old pair was changed by hand or by a tool on the Deployment ... | Do not remove the variables: "Variables set on the Deployment by hand" has the commands for each step |
| conflict occurred while applying object ..., with `RELIZAPROP_PASS`, `RELIZAPROP_SALT` or the old pair among the fields (Helm 4); or `env[...].valueFrom: Invalid value` | The variables were last changed on the Deployment itself, by hand or by step 3 of "Variables set on the Deployment by hand", and helm does not write over that. First put the four values in use into the Secret that this upgrade reads: `reliza-props` with `useDefaultSecrets: false`, `<release>-backend-encryption` with true. Steps 1 to 3 of that section do it. When the variables read the other one of these two Secrets already, copy the four values from there instead, also when the Secret that this upgrade reads exists: save a copy of that one first. Then run the same upgrade again, and if the conflict is still there, once with `--force-conflicts`. The flag writes over every change by hand in this release |
| The deployed backend has an encryption password or salt of its own; reads its encryption password from another place | The backend reads `reliza-props`, as with `useDefaultSecrets: false`. Set it back to false, or copy the four values of `reliza-props` into the Secret (above) first |
| The deployed backend is of another ReARM edition | Upgrade with the newest chart of the edition you run first, then change the edition |
| Neither the Deployment ... nor the Secret ... exists | Restore the Secret from your copy, or run `helm -n <ns> rollback <release> <revision>` with the revision that `helm -n <ns> history <release>` shows as `deployed`. Then upgrade again |

A backend image without built-in values stops when it gets no pair, and names `RELIZAPROP_PASS` and `RELIZAPROP_SALT` in its log. If that follows a change of the image tag alone, upgrade the chart as well: it writes down the pair the installation ran on. Do not set a new password on an existing database without the old pair.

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

## Network policies

The chart renders Kubernetes NetworkPolicies from the `networkPolicy` block of `values.yaml` (template `templates/networkpolicy.yaml`).

- **Ingress policies, on by default** (`networkPolicy.enabled`): every chart pod accepts connections only from the pods that need it. See the comment above `networkPolicy` in `values.yaml`.
- **One egress policy, for the rebom backend pod, off by default** (`networkPolicy.rebomBackend.egress.enabled`): described below. No other pod's outbound traffic is restricted.

NetworkPolicies are enforced only by a CNI that implements them (Calico, Cilium, Antrea, kube-router as in k3s, and others). A cluster without one accepts the objects and silently ignores them, so `kubectl get networkpolicy` listing a policy proves nothing: run the checks.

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

Everything else is refused, because it is not allowed: private ranges, carrier-grade NAT, link-local addresses (the cloud metadata address `169.254.169.254` among them), every IPv6 address by default (with IPv6 added: still unique-local `fc00::/7`, link-local `fe80::/10` and everything else outside `2000::/3`), and every other pod of the cluster, in any namespace.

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

**IPv6: off until you add it, and what to list first.** With the default, `egress.public.ipFamilies: [IPv4]`, no IPv6 address is reachable from the pod, apart from DNS on port 53, the chart's two pods and your `extraEgress` rules. `[IPv4, IPv6]`, or `[IPv6]` on an IPv6-only cluster, adds public IPv6 addresses: `2000::/3`, which is all of global unicast. Before you set it:

- **List your own IPv6 ranges in `egress.public.extraExcept`. This is not optional.** IPv6 has no private ranges that the chart could refuse for you. The pod, service and node ranges of a dual-stack or IPv6 cluster, and the other hosts of your network or cloud VPC, normally have global unicast addresses, inside `2000::/3`, exactly like public hosts. Whatever you do not list, rebom can reach. List every IPv6 range of the cluster (`kubectl get nodes -o jsonpath='{.items[*].spec.podCIDRs}'` and `kubectl get servicecidrs` print both families; node addresses: `kubectl get nodes -o custom-columns=NAME:.metadata.name,ADDRESSES:.status.addresses[*].address`) and every IPv6 range of your network that the internet must not reach through rebom. The check below finds a missing pod range. It cannot find a missing service, node or network range.
- **Refused in any case**, also with IPv6 on: everything outside `2000::/3` (unique-local, link-local and IPv4-mapped addresses among them); 6to4 (`2002::/16`) and Teredo (`2001::/32`), whose addresses carry an IPv4 address; and the documentation prefixes (`2001:db8::/32`, `3fff::/20`), which are never public hosts and which example cluster configurations use for pod and service ranges.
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

The check probes a pod address. It says nothing about the other ranges you had to list for IPv6 (services, nodes, your network, a NAT64 prefix): for those, dial an address of each range from the rebom pod the same way (`kubectl -n <ns> exec deploy/<r>-rebom-backend -- nc -z -w 5 <address> <port>; echo exit=$?`) and expect `exit=1`.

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

## NODE_ENV of the rebom pod

The rebom container runs with `NODE_ENV` from `rebom.backend.nodeEnv`, which is `production` by default.

- **Allowed values: `production` and `development`.** Empty, `null` or a missing key give `production`. Any other value, a typo or another case included, stops the render with `rebom.backend.nodeEnv: "<value>" is not production or development.`, so the pod is never started in a mode nobody asked for.
- **`production`** turns off GraphQL introspection on port 4000, serves the production landing page instead of the sandbox page, and answers a malformed, too large or wrongly encoded request body with the status text only, without a stack trace. Status codes do not change, and ReARM does not use introspection.
- **`development` is for debugging only.** It turns introspection, the sandbox landing page and the stack traces in error responses back on. Set it for the time of the debugging and remove it afterwards.
- **The log level is not set by this value**, but by `rebom.backend.logLevel`.
- **The chart value takes precedence over a `NODE_ENV` in the secret of `rebom.backend.rebomPropsSecretName`.** An install that kept `NODE_ENV=development` there runs on `production` after the upgrade; set `rebom.backend.nodeEnv: development` instead.
- **Upgrading.** An upgrade with an old values file, or with `--reuse-values`, gets `production` with no change to the values; the rebom pod restarts once because its template changed. The init container `rebom-backend-init` only copies the migrations and gets no `NODE_ENV`.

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
- **Upgrading.** An upgrade with an old values file, or with `--reuse-values`, renders nothing new, and the rebom pod is not restarted by this value. The change comes with the rebom-backend image: from the image that has it, a variable you set on the rebom pod for one of the tools (a Go or .NET run time setting, `TZ`, a locale variable other than `LANG` and `LC_ALL`) no longer reaches the tool until its name is listed here, and a Go setting no longer reaches the enrichment run at all. `REARM_` variables and a rearm configuration file in the home directory are no longer read by the CLI, and that cannot be turned back. An image from before the change ignores this value and passes its whole environment to the tools.

Check a running install:

```bash
kubectl -n <ns> logs deploy/<r>-rebom-backend | grep 'child environment passthrough'
```
