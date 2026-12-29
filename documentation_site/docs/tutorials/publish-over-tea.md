# Publish Your First SBOM over TEA

In this tutorial you publish a release of your software over the [Transparency Exchange API (TEA)](/tea/) 1.0.0 with ReARM Community Edition, then download its SBOM the way a customer would.

Time it takes: 10 minutes, once ReARM is installed.

## Pre-requisites

1. ReARM Community Edition, [installed](/installation/) with your administrative user created. The examples use the default Docker Compose address, `http://localhost:8092`; replace it with your own.
2. An SBOM in CycloneDX JSON format. If you don't have one, use [one of our samples](https://github.com/relizaio/rearm-cli/tree/main/bom_samples).
3. `curl` and [`jq`](https://jqlang.org/) for the last step. The [ReARM CLI](https://github.com/relizaio/rearm-cli/releases) 26.12.4 or later is optional.

## 1. Turn on TEA publishing

Go to **Organization Settings -> Admin Settings -> Transparency Exchange API** and set:

- **Publishing** to **Enabled**
- **Publish at shipped** to **Off**, because you will publish by hand
- **Visibility** to **Public**

![TEA publishing settings](./tea-settings.png)

Click **Save**, then confirm with **Make it public**. Saving publishes nothing by itself.

Your ReARM does not answer TEA requests yet. To turn that on, choose **Served at the organization TEA id** in **Serving mode**, above the settings you just saved. The change is saved at once, and **TEA API base** shows the address.

::: tip Public means no login
Anyone who can reach your ReARM and knows the address can read what you publish under these settings. For real releases you can choose **Private** and give each customer an [external key](/configure/programmatic-access#external-keys-tea) instead.
:::

## 2. Create a component and a release

1. Open **Components** and click the plus-circle icon to add a component.
2. Enter the name `My App`, choose **SemVer** as **Version Schema**, choose any **Feature Branch Version Schema**, and click **Submit**.
3. Open the component, select the **Branches** tab, and click the **main** branch.
4. Click the plus-circle icon to add a release, enter version `1.0.0`, and click **Create Release**.

## 3. Add the SBOM

1. Click version **1.0.0** to open the release.
2. Click the plus-circle icon next to **Artifacts**.
3. Choose **ReARM** as the storage type and select your SBOM file.
4. Enter a display identifier, such as `my-app-sbom.json`, and choose **BOM** as the artifact type.
5. Click **Add Artifact**.

## 4. Publish the release

1. Click **Draft** in the top right of the release and choose **Assembled**. Draft releases can't be published.
2. Click the **Publish on TEA** icon next to the release name, then **Publish**.

A **TEA v1** badge appears next to the release name. Click it to see what was published.

![A release published on TEA](./tea-release-published.png)

ReARM published two documents: the SBOM of the release, and a VEX document for its vulnerability information.

## 5. Download the SBOM as a customer

Nothing below uses your ReARM login.

First, ask your server where its TEA API is:

```bash
API=$(curl -s http://localhost:8092/.well-known/tea | jq -r '.endpoints[0].url')
echo $API
```

Then download the SBOM with the ReARM CLI or with plain `curl`.

### With the ReARM CLI

The CLI needs no login or API key here. `--usehttp` and `--allow-this-host` are only for a ReARM on your own machine, like the one in this tutorial; leave both out for a server with an `https` address.

Find the component, then its release:

```bash
COMPONENT=$(rearm tea machine components --api-root $API --usehttp --allow-this-host \
  | jq -r '.components[] | select(.name == "My App") | .uuid')
RELEASE=$(rearm tea machine releases --api-root $API --usehttp --allow-this-host \
  --component $COMPONENT | jq -r '.releases[0].uuid')
```

Get the version of the release's latest collection, which is the list of its published documents:

```bash
VERSION=$(rearm tea machine release --api-root $API --usehttp --allow-this-host \
  --component-release $RELEASE | jq -r '.collection.version')
```

Download the SBOM into a new directory, `my-app`:

```bash
rearm tea machine download --api-root $API --usehttp --allow-this-host \
  --component-release $RELEASE --collection-version $VERSION \
  --artifact-type BOM --file-names named --dir my-app \
  | jq '.files[] | select(.artifactType == "BOM") | {status, fileName}'
```

`"status": "VERIFIED"` means that the file matches the checksum the server published. The directory must not exist yet, so remove `my-app` before you run the command again.

### With curl

List the published releases, and keep the id of the first one:

```bash
TEA=$API/v1.0.0
curl -s $TEA/componentReleases | jq '.results[] | {componentName, version, uuid}'
RELEASE=$(curl -s $TEA/componentReleases | jq -r '.results[0].uuid')
```

```json
{
  "componentName": "My App",
  "version": "1.0.0",
  "uuid": "dcf8cd67-6dfa-4806-984f-b8c63f6a6579"
}
```

Find the SBOM in the release's latest collection, then download it:

```bash
curl -s $TEA/componentRelease/$RELEASE/collection/latest > collection.json
SBOM=$(jq -r '.artifacts[] | select(.type == "BOM") | .uuid' collection.json)
curl -s -G "$TEA/artifact/$SBOM/latest/download" \
  --data-urlencode "mediaType=application/vnd.cyclonedx+json" \
  -o my-app.cdx.json
```

Compare the file with the published checksum. The two values must match:

```bash
jq -r '.artifacts[] | select(.type == "BOM") | .formats[0].checksums[0].algValue' collection.json
sha256sum my-app.cdx.json
```

On macOS, use `shasum -a 256` in place of `sha256sum`.

## Congratulations!

You published an SBOM over TEA, and any TEA 1.0.0 client can now read it. To stop serving the release, click the **Hide from TEA** icon next to its name. To stop serving everything, set **Serving mode** back to **Not served**; what you published is kept and comes back when you turn serving on again.

## Next steps

- Group components into a product. ReARM can then publish them together, and customers can find the product release by its [TEI](/tea/#tei).
- Look up a product release by its TEI with the [ReARM CLI](/tea/#reading-with-the-rearm-cli).
- Serve TEA on [your own domain](/tea/#custom-domains-rearm-pro) with ReARM Pro.
- Collect your suppliers' releases with [Supplier Intake over TEA](/workflows/supplier-intake) (ReARM Pro).
