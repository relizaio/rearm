# Repository Properties from GitHub and CI

[Property Patterns](../workflows/bundling#property-patterns) of a Feature Set match components by the properties of their VCS repository. This page is about getting those properties into ReARM: from GitHub custom properties through one org-wide job, or from each repository's own pipeline (GitHub Actions, Azure DevOps, GitLab CI, Jenkins).

Properties belong to the repository: every component bound to it gets them, and there are no per-component properties. In a monorepo, make exceptions with manual dependencies or name patterns, see [Monorepos](../workflows/monorepos#property-patterns-in-a-monorepo).

## Setup checklist {#setup-checklist}

1. Register every repository in ReARM under the URI its pipelines use: the release steps do this when they create the component. A repository registered under another form (a trailing `.git`, `git@...`, `ssh://`) is not found.
2. Choose the path: the [org-wide sync](#org-wide-sync) for a GitHub organization, or [writes from each repository's pipeline](#per-repository), or both. They write different sources and never overwrite each other.
3. Give the writer a credential from the [table below](#who-may-write), and keep it to the jobs that need it.
4. Add the properties: GitHub custom properties for the org-wide sync and the GitHub action; pipeline variables for Azure DevOps, GitLab and Jenkins. Never put a secret in a property.
5. In each Property Pattern, accept only the sources whose writers you trust, see [What accepting a source trusts](#trust).
6. Use a ReARM CLI release that has the command you run: `syncgithubproperties`, or `setproperties` for the per-repository path.

## Who may write, and which source ReARM stores {#who-may-write}

ReARM derives the source of every set from the credential that wrote it and never takes it from input. A repository holds at most one set per source.

| Credential | Org-wide sync (`rearm syncgithubproperties`) | Per-repository write (`rearm setproperties`) |
|---|---|---|
| Organization read-write key (`ORGANIZATION_RW`) | allowed, `ORG_SYNC` | any repository of the organization, `CI_KEY` |
| Free Form or personal (USER) key | with read-write on the organization, `ORG_SYNC` | with write on every component of the repository (organization-wide write when it has no component that is not archived), `CI_KEY` |
| Component key | refused | only when its component is the repository's only component that is not archived, `CI_KEY` |
| A Free Form key through a key-bound trust rule | refused | as that key, always `CI_KEY` |
| GitHub Actions identity through a template trust rule ([federated login](./githubActionsFederated)) | refused | with write on every component of the repository; `CI_FEDERATED` when every condition below holds, otherwise `CI_KEY` |
| Organization read-only key, any other key type, a browser session | refused | refused |

A GitHub Actions identity is stored as `CI_FEDERATED` only when all of these hold; when one does not, the write is still stored, as `CI_KEY`:
- the repository has at least one component that is not archived;
- the identity's repository is this repository;
- a trust rule of the organization that admits the identity grants `READ_WRITE` or more on the calling repository's components (a template rule);
- the run's ref is `refs/heads/<base branch>` of every component of the repository, as ReARM stores the base branch;
- the run's event is present and is not a `pull_request` event (`pull_request`, `pull_request_target` and the other `pull_request*` events).

Only GitHub Actions has federated login, so writes from Azure DevOps, GitLab and Jenkins are always `CI_KEY`. Every refusal of the credential or the target reads `Not authorized`, also for a repository that is not registered, archived, or matched by two registered repositories: then name the component with `--component <uuid>` instead. A component without a VCS repository reads `component: has no VCS repository`. A stale time, a time ahead of ReARM's clock, an invalid property or a limit is refused with `ReARM refused the write: ...` and the reason.

An organization-wide key, such as the one the org-wide sync uses, may also write every repository's `CI_KEY` set. Keep that key to the one sync job.

## Choosing a path {#paths}

- The [org-wide sync](#org-wide-sync) is one scheduled job per GitHub organization that copies every repository's custom properties. It writes `ORG_SYNC`. Each run lists, and counts for the guard, only the ORG_SYNC sets stored under its own host and organization, `<host>/<org>/` (any letter case, with or without `https://` or `http://`); the sets stored under another organization or host are left to that organization's job: a stderr line counts them and the JSON lists them in `otherUnlistedVcsUris`.
- The [per-repository path](#per-repository) writes one repository's set from its own pipeline: on Azure DevOps, GitLab and Jenkins, or on GitHub when you prefer it to an org-wide job. It writes `CI_KEY` or `CI_FEDERATED`.

## Org-wide sync {#org-wide-sync}

The command, its flags, the token it needs, what data leaves GitHub and ReARM, and a sample scheduled workflow are on the CLI page: [Synchronize GitHub custom properties](./rearmcli#syncgithubproperties).

- What is called: `GET /orgs/<organization>/properties/values` on the GitHub API, then ReARM's org-wide batch write, in pages of 50 repositories.
- When: on the schedule of the job, and when you start it by hand.
- What data leaves ReARM: each repository's outcome, the URI ReARM stored for it, refusal reasons, the counts, and the stored URIs of repositories that hold an `ORG_SYNC` set but were not in the read. The job's log lists every repository with its properties.
- Configure or disable: stop the scheduled job. Sets already written stay until an organization admin clears them ([Clearing a set](#clearing)).
- Give the API key secret only in the environment variable `REARM_APIKEY`. The command refuses `-k`/`--apikey` with exit 2, because a command line shows in process lists and CI logs.

## From a repository's pipeline {#per-repository}

Each run of `rearm setproperties` replaces this repository's set of the source ReARM derives, and every component of the repository gets the properties. The CLI section is [Set repository properties from CI](./rearmcli#setproperties). These rules hold for every recipe below:

- The target is the repository URI your release steps register (`--vcsuri`), or a component UUID (`--component`). With `--component`, the component's repository is written.
- Give the API key secret only in the environment variable `REARM_APIKEY`. The command refuses `-k`/`--apikey` with exit 2, because a command line shows in process lists and CI logs.
- Pass values from CI variables through environment variables or task inputs, never by pasting a CI expression into script text: a value that holds a quote or `$(...)` would run as part of your script.
- Never pass a secret as a property, a secret variable included. Property values are stored in ReARM, readable by everyone who can read the repository's components, and printed in the JSON the command writes to stdout.
- The time of the properties (`--observedat`) decides which write wins. ReARM refuses a time more than 5 minutes ahead of its own clock, and a time older than the stored set's as stale: nothing is written. The GitHub action sends the time it read the values; the Azure DevOps task and the GitLab and Jenkins recipes send the commit time of the built commit, so a run of an older commit that finishes last does not overwrite a newer one.
- An empty set is refused unless `--allow-empty` is given, which clears the repository's set.
- A write that changes which components a Feature Set's patterns place sends a *Feature set membership changed* event to the organization's subscriptions for that event type.

## GitHub Actions {#github-actions}

The `relizaio/rearm-actions/initialize` action reads this repository's custom property values and sends them with `rearm setproperties` when its input `sync_custom_properties` is `'true'`. It needs a rearm-actions release that has these inputs, and a ReARM CLI release that has `setproperties`; until `setup-cli` installs such a CLI by default, set its `version` and `digest`. `rearm-docker-action` and `rearm-helm-action` take the same four inputs and pass them to `initialize`, in a release whose rearm-actions pin has them and whose `setup-cli` installs a CLI release with `setproperties` by default: the wrappers have no input for the CLI version, and they do not expose the two outputs.

```yaml
name: Build and Release
on:
  push:
    branches: [main]
  schedule:
    - cron: '17 3 * * *'
permissions:
  contents: read
jobs:
  build:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
        with:
          fetch-depth: 0
      - uses: relizaio/rearm-actions/setup-cli@REPLACE_WITH_REARM_ACTIONS_SHA
        with:
          # a ReARM CLI release that has setproperties, and the sha256 of its linux-amd64 zip
          version: 'REPLACE_WITH_CLI_VERSION'
          digest: 'REPLACE_WITH_SHA256'
      - name: Initialize ReARM Release
        uses: relizaio/rearm-actions/initialize@REPLACE_WITH_REARM_ACTIONS_SHA
        with:
          rearm_api_url: ${{ secrets.REARM_URI }}
          rearm_api_id: ${{ secrets.REARM_API_ID }}
          rearm_api_key: ${{ secrets.REARM_API_KEY }}
          sync_custom_properties: 'true'
```

For [federated login](./githubActionsFederated), drop `rearm_api_id` and `rearm_api_key`, add `rearm_auth: github-oidc`, and give the job `permissions: { contents: read, id-token: write }`.

| Input | Default | Meaning |
|---|---|---|
| `sync_custom_properties` | `'false'` | `'true'` sends this repository's custom property values to ReARM after the release initialization. |
| `custom_properties_include` | empty | Send only the properties whose name matches one of these globs, one per line or comma-separated. Default every property. A glob that matches nothing is a warning, and with nothing left the set is cleared. |
| `sync_custom_properties_refs` | empty | Further refs on which the sync runs too, as globs on the full ref name, for example `refs/tags/v*`. Never applies to pull request events. |
| `sync_custom_properties_fatal` | `'false'` | `'true'` fails the job when the sync fails; by default a failure is a warning and the job goes on. |

| Output | Meaning |
|---|---|
| `custom_properties_result` | `SKIPPED`, `CHANGED`, `UNCHANGED`, `STALE` or `FAILED`; empty when the sync is off. |
| `custom_properties_source` | `CI_KEY` or `CI_FEDERATED`, the source ReARM stored, when the result is `CHANGED` or `UNCHANGED`. |

### What is called
- GitHub: `GET /repos/<owner>/<repository>/properties/values` at `GITHUB_API_URL` (so GitHub Enterprise Server and ghe.com work), with the job's default `GITHUB_TOKEN`, over https only. The token goes to curl on its standard input, never on a command line. The values are read when the step runs, never from the event payload, so a re-run sends the current values.
- ReARM: `rearm setproperties` for the repository `$GITHUB_SERVER_URL/$GITHUB_REPOSITORY`, with the values exactly as GitHub returned them, the time of the read, and `--allow-empty`: an empty read means the repository has no property left, and clears the set. A failed read sends nothing.

### When
- After `initialize` succeeded, whether or not a build is needed.
- On the default branch (`push`, `workflow_dispatch`) and on `schedule` runs; on other refs only when they match `sync_custom_properties_refs`.
- Never on `pull_request` events (`pull_request`, `pull_request_target` and the other `pull_request*` events), and never for a repository of a personal account (only organization repositories have custom properties). Each skip is a notice.
- Runs of the default branch's workflows that others can start, such as `workflow_run` after a fork pull request's workflow, or `issue_comment`, are default-branch runs and do run.

This gate prevents accidental writes; it is not a control. Whoever can edit the workflow on another branch can remove it or call the CLI with any value, see [What accepting a source trusts](#trust).

Which source ReARM stores:
- with an API key, every write is `CI_KEY`;
- with `rearm_auth: github-oidc`, a default-branch or schedule run under a trust rule granting `READ_WRITE` or more is `CI_FEDERATED` when ReARM's base branch of every component is the GitHub default branch; otherwise it is `CI_KEY`, and the step adds a notice;
- with `rearm_auth: github-oidc`, a run on another branch or tag (matched by `sync_custom_properties_refs`) is `CI_KEY` under a trust rule that admits every ref, kept apart from the `CI_FEDERATED` set; under a trust rule that admits only the default branch, the login is refused and nothing is written.

### What data leaves ReARM
- To the job: the outcome (`CHANGED` or `UNCHANGED`), the source stored, and the URI ReARM stored for the repository, or the reason of a refusal. The step prints these, with every character outside printable ASCII and every `::` and `##` neutralised; it never prints the values it sent.
- In ReARM: the values, stored as this repository's set, readable by everyone who can read the repository's organization or one of its components.

### Configure or disable
- `sync_custom_properties: 'false'` (the default) turns it off; the other three inputs above shape it; the two outputs let later steps act on the result. A write refused because ReARM holds a newer read is a notice, never a failure.
- Permissions: none beyond the default `GITHUB_TOKEN`; `permissions: {}` is enough for the read. Add `id-token: write` for `rearm_auth: github-oidc`.
- Prerequisites: jq and curl 7.76 or later (the read uses `--fail-with-body`). GitHub-hosted runners have both; on an older self-hosted runner the step warns with curl exit 2.
- The credential needs write on every component of the repository ([table](#who-may-write)). Several jobs of a monorepo may sync the same repository; the write is the same.

## Azure DevOps {#azure-devops}

The `RearmSetProperties` task of the ReARM extension sends pipeline variables as the repository's properties. Its writes are always `CI_KEY`. See [Set repository properties on Azure DevOps](./adoSetProperties).

## GitLab CI {#gitlab}

GitLab has no ReARM task of its own; the job runs the ReARM CLI. Its writes are always `CI_KEY`. Keep the key in a protected, masked CI/CD variable: GitLab passes a protected variable only to pipelines that run on protected branches or protected tags, and hides a masked one in job logs. A protected variable reaches every protected branch and every protected tag, wildcard protections such as `release/*` or `v*` included, so it reaches only the default branch when that is the project's only protected branch and no tag is protected.

```yaml
rearm-properties:
  stage: .post
  rules:
    - if: '$CI_COMMIT_BRANCH == $CI_DEFAULT_BRANCH && $CI_PIPELINE_SOURCE != "merge_request_event"'
  variables:
    PROP_TEAM: payments
    PROP_TIER: "1"
  script:
    - OBSERVED_AT="$(git show -s --format=%cI "$CI_COMMIT_SHA")"
    - >
      rearm --uri="$REARM_URI" --apikeyid="$REARM_APIKEYID" --auth=key setproperties
      --vcsuri="$CI_PROJECT_URL" --observedat="$OBSERVED_AT"
      --property="team=$PROP_TEAM" --property="tier=$PROP_TIER"
      > rearm-properties.json
```

The CI/CD variables `REARM_URI`, `REARM_APIKEYID` and `REARM_APIKEY` are protected; `REARM_APIKEY` is also masked. The job's image needs the ReARM CLI (a release with `setproperties`) and git.

### What is called
- ReARM only: `rearm setproperties` for the repository `$CI_PROJECT_URL`, with the properties of the `--property` lines and the commit time of `$CI_COMMIT_SHA`. Nothing is called on GitLab.

### When
- Only on the default branch, never in a merge request pipeline (the `rules:` line). Without the protected variables, a job on an unprotected branch has no key and its call is refused.

### What data leaves ReARM
- To the job: the outcome, the source (`CI_KEY`), and the URI ReARM stored for the repository, or the reason of a refusal. The JSON on stdout repeats every value sent, so the recipe writes it to `rearm-properties.json`, which it does not publish as an artifact; the log shows the CLI's one-line summary on stderr.
- In ReARM: the values, stored as this repository's `CI_KEY` set.

### Configure or disable
- Remove the job, or its `rules:` match, to stop writing. Edit the `variables:` (or project variables) to change the properties; each value passes into the command as a quoted shell variable, never as text in the script.
- A protected variable narrows who holds the key to the default branch only when the default branch is the only protected branch, no tag is protected, and no job on another branch holds another key with write on the repository's components, such as a release key; see [What accepting a source trusts](#trust).

## Jenkins {#jenkins}

Jenkins runs the ReARM CLI in a pipeline stage. Its writes are always `CI_KEY`. Keep the key secret as a Jenkins credential and bind it with `withCredentials`, which masks it in the build log. In a multibranch project, every branch and pull request build whose Jenkinsfile Jenkins runs can bind the credentials of the project, its parent folders and the global store, and a pusher can drop the `when` block on their branch: the recipe below prevents accidents, it does not keep the key to `main`.

```groovy
stage('ReARM properties') {
  when {
    allOf {
      branch 'main'
      not { changeRequest() }
    }
  }
  environment {
    PROP_TEAM = 'payments'
    PROP_TIER = '1'
  }
  steps {
    withCredentials([
      string(credentialsId: 'rearm-api-key-id', variable: 'REARM_APIKEYID'),
      string(credentialsId: 'rearm-api-key', variable: 'REARM_APIKEY')
    ]) {
      sh '''
        OBSERVED_AT="$(git show -s --format=%cI HEAD)"
        rearm --uri="$REARM_URI" --auth=key setproperties \
          --vcsuri="$GIT_URL" --observedat="$OBSERVED_AT" \
          --property="team=$PROP_TEAM" --property="tier=$PROP_TIER" \
          > rearm-properties.json
      '''
    }
  }
}
```

The `sh` script is in single quotes, so Groovy does not interpolate it: the shell reads the credentials and values from the environment. `REARM_URI` is set in the pipeline's or the agent's environment, and the agent needs the ReARM CLI (a release with `setproperties`) and git.

### What is called
- ReARM only: `rearm setproperties` for the repository `$GIT_URL` (the URL the Git plugin checked out), with the properties of the `--property` lines and the commit time of `HEAD`.

### When
- In a multibranch pipeline, only on `main` and never for a pull request build (`when`).

### What data leaves ReARM
- To the build: the outcome, the source (`CI_KEY`), and the URI ReARM stored for the repository, or the reason of a refusal. The JSON on stdout repeats every value sent, so the recipe writes it to `rearm-properties.json`, which it does not archive; the log shows the CLI's one-line summary on stderr.
- In ReARM: the values, stored as this repository's `CI_KEY` set.

### Configure or disable
- Remove the stage, or change its `when`, to stop writing; edit `environment` to change the properties.
- To keep the key to `main`, run the stage in a separate Pipeline job that builds only the default branch, in a folder of its own whose credential store holds the key, and keep the key out of the multibranch project, its parent folders and the global store. Remove the `when` block there: `branch` and `changeRequest` conditions work only in multibranch pipelines. This narrows who holds the key only when no build of another branch holds another key with write on the repository's components; see [What accepting a source trusts](#trust).

## What accepting a source trusts {#trust}

- `ORG_SYNC` trusts anything that holds the org-wide sync's credential. Keep it to the one sync job.
- `CI_KEY` trusts every job that holds a ReARM credential with write on the repository's components, on any branch, and any federated CI run that a trust rule lets write the repository's components but that is not Federated CI from the base branch: runs from other branches, from pull requests, or from other repositories. When the same key makes releases on every branch, as the ReARM actions, the Azure DevOps template and most pipelines do, a branch condition on the properties step only prevents accidental writes: such a job can call the CLI with any values. So accepting `CI_KEY` in a pattern trusts everyone who can push a branch or edit the pipeline.
- Main-only writes need that no other branch holds a key that can write the set. Any key that can make this repository's ReARM releases can write it (an organization read-write key, a key with write on every component, or the component key of a single-component repository). So with keys, main-only writes mean that no other branch makes ReARM releases with a key, except in a monorepo whose other branches hold only keys without write on every component (component keys, or Free Form keys scoped to some components). A second key for the default branch narrows nothing while other branches keep their release key.
- Once no other branch holds a key, the default branch's job can keep its key where only that branch reaches it: on GitHub a GitHub environment; on GitLab a protected variable, when the default branch is the only protected branch and no tag is protected (a protected variable reaches every protected branch and tag); on Jenkins a credential in the store of a folder that holds only a Pipeline job building the default branch, not in a multibranch project, its parent folders or the global store (every branch and pull request build of a multibranch project can bind those). For a GitHub environment, create it before the first run; under its deployment branches choose "Selected branches and tags" with a rule naming the default branch (not "Protected branches only", which lets in every protected branch, and every branch when none is protected); and delete any repository secrets of the same names. Environment secrets and deployment branch limits on private or internal repositories need a GitHub plan that offers them (GitHub Pro, Team or Enterprise); on GitHub Free they exist only for public repositories.
- On GitHub, the route that is main-only without stopping releases on other branches is `rearm_auth: github-oidc` with a trust rule granting `READ_WRITE` or more and a pattern that accepts only `CI_FEDERATED`: other refs then write a separate `CI_KEY` set (a trust rule admitting every ref) or nothing (a trust rule admitting only the default branch).
- `CI_FEDERATED` trusts the default branch's writers, whoever may change the base branch in ReARM (write on the base branch, which can rename it or set its VCS branch), and any code that the default branch's workflows run in a job with `id-token: write`, including `workflow_run` and `issue_comment` runs started by others: such runs pass the action's gate, and ReARM stores them as `CI_FEDERATED` because it refuses only pull request events. A workflow that runs pull request code or artifacts in a job holding a ReARM credential or `id-token: write` hands that code a writer of the set. GitHub's guidance on such workflows applies; the action cannot make such a workflow safe.
- The values themselves are whatever the GitHub organization (and repository admins, where a property lets them) or the pipeline's variables set.

What these writers can do with a pattern that accepts their source, the Required hold-back and the reach of read permissions, is in [Property Patterns](../workflows/bundling#property-patterns).

## Clearing a set {#clearing}

An organization admin can clear one source's set of a repository with the `clearRepositoryProperties` operation, which needs ADMIN on the organization in a signed-in session. The set is kept with no property, stamped with the server's time. So after a clear, a write whose time is older than the clear is refused as stale: with the commit time (the Azure DevOps task, the GitLab and Jenkins recipes), until a commit made after the clear is built. A clear does not undo a later-dated write either: when a write from another branch carries a later commit date than main's newest commit, main's runs are refused as stale until a newer main commit is built, and a clear leaves the same wait.

## After changing a repository's URI {#uri-change}

Changing a registered repository's URI to point at another repository does not change its property sets: its `CI_KEY` and `CI_FEDERATED` sets stay with the record, and Property Patterns read the old repository's values under the new URI until the new repository's pipelines replace them or an organization admin [clears](#clearing) them. From then on ReARM compares federated writes with the new URI: runs of the repository the URI now names can write `CI_FEDERATED` from its base branch, as for any registered repository; a federated run of the old repository reaches the record only by naming its component with `--component`, and is stored as `CI_KEY`.
