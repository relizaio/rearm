# Set Repository Properties on Azure DevOps

The `RearmSetProperties` task of the [ReARM Azure DevOps extension](https://marketplace.visualstudio.com/items?itemName=Reliza.rearm-cli-tasks) sends pipeline variables to ReARM as the properties of the pipeline's own repository, for [Property Patterns](../workflows/bundling#property-patterns). Every component of the repository gets them. The rules shared by every CI system, the credential table and what accepting a source trusts are on [Repository Properties from GitHub and CI](./githubCustomProperties).

It needs a ReARM CLI release that has `setproperties` on the agent. Set both inputs of `RearmCliInstall`, `rearmCliVersion` and `rearmCliSha256`, to such a release and the sha256 of its zip: a version without its digest logs an error and installs the default pinned version instead, which has no `setproperties`. With an older CLI the task fails with a message that says so, and nothing is sent.

```yaml
steps:
  - task: RearmCliInstall@1
    inputs:
      # a ReARM CLI release that has setproperties, and the sha256 of its zip
      rearmCliVersion: 'REPLACE_WITH_CLI_VERSION'
      rearmCliSha256: 'REPLACE_WITH_SHA256'
  - checkout: self
  - task: RearmSetProperties@1
    displayName: Send repository properties to ReARM
    condition: eq(variables['Build.SourceBranch'], 'refs/heads/main')
    inputs:
      rearmApiKey: '$(REARM_API_KEY)'
      rearmApiKeyId: '$(REARM_API_KEY_ID)'
      rearmUrl: 'https://rearm.example.com'
      properties: |
        team=$(rearmTeam)
        tier=gold
```

`REARM_API_KEY` is a secret variable. The `$(...)` macros stand only in task inputs, never in a `script:` step: the task passes each property to the CLI as one argument, without a shell.

| Input | Meaning |
|---|---|
| `rearmApiKey` | The key secret. Use a secret variable, never the key as plain text: a run with `system.debug` true logs the task's inputs, and the agent masks only secret variables. |
| `rearmApiKeyId` | The key id. |
| `rearmUrl` | The ReARM server URL. |
| `properties` | One property per line as `key=value`. The value is everything after the first `=`; spaces and tabs around the key and the value are removed; the same key on several lines gives several values. Blank lines and lines starting with `#` are skipped. A line with an unexpanded `$(...)` fails the task. |
| `includeKeys` | Send only the properties whose key matches one of these globs, one per line or comma-separated. |
| `allowEmpty` | Allow an empty set: with no property left, the repository's `CI_KEY` set is cleared. Default false. |
| `workingDirectory` | A directory inside the pipeline's checkout, where git reads the commit time. Default: the sources directory. |

## What is called
- ReARM only: `rearm setproperties` for the repository `Build.Repository.Uri`, with the key in the environment variable `REARM_APIKEY` (never on the command line), the properties of `properties`, and the committer time of `Build.SourceVersion` as the time of the properties. Nothing else is called.

## When
- When the step runs: the sample's `condition` limits it to `main`. In a pull request build this task writes nothing: it logs a warning and succeeds. Other steps of the same build that hold the key are not stopped by that, see below.
- The condition prevents accidental writes; it is not a control, see below.

## What data leaves ReARM
- To the pipeline: the outcome, the source (always `CI_KEY`) and the URI ReARM stored for the repository, or the reason of a refusal. The task logs these and the keys it sent, never the values.
- In ReARM: the values, stored as the repository's `CI_KEY` set, readable by everyone who can read the repository's components.

## Configure or disable
- Remove the step to stop writing. On error the task fails the job; `continueOnError: true` makes it non-fatal. A run of an older commit that ReARM refuses as stale, because it holds properties observed later, is a warning, not a failure.
- Never put a secret in `properties`, and do not make the variables used there settable at queue time.
- The repository must be registered in ReARM as `Build.Repository.Uri` gives it, as `RearmReleaseInitialize` with component creation does.
- The key needs write on every component of the repository (an organization read-write key, or a component key when the repository has only that component).
- Any job holding a key with write on the repository's components can write these properties, from any branch or pull request build. A pipeline whose builds on every branch hold such a key (for example, release steps that run on every branch with the same key) lets everyone who can push a branch or edit the pipeline write the set, so accept `CI_KEY` in a property pattern only with that trust in mind. Main-only writes need that no build of another branch holds a key that can write the set. A write from another branch with a later commit date makes main's runs stale until a newer main commit is built.

## In the ReARM build template
The template `azure-build-submit-template.yml` of the ReARM repository takes a parameter `rearmProperties`. When it is not empty, the template adds this task right after `RearmReleaseInitialize`, on `main` only, with the template's own `rearmApiKey`, `rearmApiKeyId` and `rearmUrl` parameters, and its `properties` input set to the `rearmProperties` parameter. The template's release steps use the same key on every branch build and on every pull request build that receives the pipeline's secrets, so the trust sentence above applies to it: each such build holds a key that can write the `CI_KEY` set, whatever the condition of this step. The template installs the CLI with `RearmCliInstall` at its default version and has no parameter for the CLI version, so until that default has `setproperties`, setting `rearmProperties` makes every `main` build fail at this step: leave `rearmProperties` empty until then.
