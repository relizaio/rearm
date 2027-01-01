# Medical device setup as code

The Medical device setup of a component or product can be kept in a file next to your code and applied with the ReARM CLI or Terraform, instead of being clicked in the Medical device tab. The setup is: whether it is a device (and the 21 CFR 821 tracking flag), the issuing agency, UDI-bearing, the GUDID defaults (brand name, company name, GMDN code), the device support window and, on a product with ReARM Pro, the FDA premarket answer with its SBOM recipe. The file is the existing declarative CATALOG file: the setup is an optional `medicalDevice` block on a component entry.

## Where the shape of the file is defined

The GraphQL API that ReARM serves to API keys is the one definition. A JSON Schema of the CATALOG file is generated from it, never written by hand, and published:

- at `https://docs.rearmhq.com/schemas/declarative/catalog.v1.schema.json`, its `$id`: YAML editors (the yaml-language-server modeline below, VS Code, IntelliJ) and CI pipelines can validate a file against it;
- by `rearm spec schema --kind CATALOG`, which prints the copy built into the CLI.

The file carries `kind` and `version`. A new optional field keeps `version: 1` (and the same schema URL); a change that would refuse a file that was valid before comes as a new `version` with a new schema file. The CLI refuses a key the file format does not have (a misspelt `issuingAgncy:`, say) before it sends anything. The server checks every file again: the schema is a convenience for editors and pipelines, not a security control.

## Example file

```yaml
# yaml-language-server: $schema=https://docs.rearmhq.com/schemas/declarative/catalog.v1.schema.json
kind: CATALOG
version: 1
components:
  - name: Infusion Pump
    type: PRODUCT
    versionSchema: semver
    deviceClass: MEDICAL_UNTRACKED
    medicalDevice:
      issuingAgency: GS1
      udiBearing: true
      gudidDefaults: { brandName: Acme Pump, companyName: Acme Medical, gmdnCode: "12345" }
      deviceSupportWindow: { eos: "2034-12-31", eol: "2031-06-30" }
      fdaPremarket: ENABLED
```

An entry that creates the component or product needs `versionSchema` (here `semver`); an entry of type COMPONENT that creates one also needs `featureBranchVersioning` (for example `Branch.Micro`). Without them the entry is refused with "Version schema is required ..." or "Feature branch versioning is required ...". An entry for a component that already exists may leave both out: the stored values are kept.

| Field | What it sets |
|---|---|
| `deviceClass` | `NONE`, `MEDICAL_UNTRACKED` or `MEDICAL_TRACKED` (subject to an FDA tracking order, 21 CFR 821). A `medicalDevice` block needs `MEDICAL_UNTRACKED` or `MEDICAL_TRACKED`, in the file or stored. |
| `medicalDevice.issuingAgency` | `GS1`, `HIBCC` or `ICCBBA` |
| `medicalDevice.udiBearing` | `true` or `false` |
| `medicalDevice.gudidDefaults` | `brandName`, `companyName`, `gmdnCode`: at most 512 characters each, no control or invisible formatting character; surrounding spaces are removed |
| `medicalDevice.deviceSupportWindow` | `eos` (end of support) and `eol` (end of life), `YYYY-MM-DD`. Left out: the stored window is kept. A date left out keeps the stored one. An end of support before the end of life is stored and reported as a warning on the change, as in the UI. |
| `medicalDevice.clearDeviceSupportWindow` | `true` removes the stored window; not together with `deviceSupportWindow` |
| `medicalDevice.fdaPremarket` | ReARM Pro, products only: `ENABLED` or `DISABLED`, the answer to "Prepare FDA premarket submissions (US)?" (question 2 of the [Medical device tab](./regulatory-packages.md#medical-device-setup)). Left out: the FDA package settings are left alone. |
| `medicalDevice.sbomRecipe` | ReARM Pro, products only, needs `fdaPremarket`: the SBOM profile the product's FDA package names (Customize in the tab). Left out: the organization's recipe. |

The block declares the profile whole: an `issuingAgency`, `udiBearing` or `gudidDefaults` left out of a block that is present is cleared (`udiBearing` becomes `false`). A file without a `medicalDevice` block leaves the stored setup as it is. The date the support window was assessed and who asserted it are not in the file: ReARM stamps them when it writes.

The organization texts used in the FDA documents are not part of the file; they are set in Organization Settings > Admin Settings > Regulatory.

## CLI commands

The commands below are in rearm-cli 26.12.8 and later.

- `rearm catalog apply -f catalog.yaml [--dry-run] [--no-source]`: applies a CATALOG file. Each entry applies on its own; an entry that is refused is one ERROR line with the reason and nothing of that entry is written, and the command exits 1 when the result holds an error, dry run or not.
- `rearm catalog export [--component <name> ...] [-o catalog.yaml]`: writes the CATALOG file, `medicalDevice` included, in a form that applies again unchanged (see [What an export writes](#what-an-export-writes-and-what-an-unchanged-re-apply-does)).
- `rearm medicaldevice set --component <name> [flags]`: sets the setup of one component or product without a file. Flags: `--type COMPONENT|PRODUCT` (asks to create the component when it does not exist; the command has no version schema flag, so the server refuses that create with "Version schema is required ...": create the component first, with a CATALOG entry or `rearm createcomponent`), `--device-class NONE|MEDICAL_UNTRACKED|MEDICAL_TRACKED`, `--issuing-agency GS1|HIBCC|ICCBBA`, `--udi-bearing=true|false`, `--brand-name`, `--company-name`, `--gmdn-code`, `--end-of-support YYYY-MM-DD`, `--end-of-life YYYY-MM-DD`, `--clear-support-window`, `--fda-premarket ENABLED|DISABLED`, `--sbom-recipe <name>`, `--dry-run`. The command exports the entry first and fills every profile field you do not pass from it, so `--gmdn-code X` alone changes only the GMDN code. On a component that is not a device the kept profile is not carried back: pass the profile flags with `--device-class`.
- `rearm spec schema --kind CATALOG`: prints the JSON Schema of the file.
- `rearm createcomponent ... --device-class MEDICAL_UNTRACKED --issuing-agency GS1 --udi-bearing=true --brand-name <b> --company-name <c> --gmdn-code <g>`: creates a component with its device class and profile. The profile flags need `--device-class MEDICAL_UNTRACKED` or `MEDICAL_TRACKED`. The device support window and the FDA premarket answer are set with `rearm medicaldevice set` or a CATALOG file.

## Terraform

The `rearm_component` resource of the ReARM Terraform provider has a `medical_device` block with the same fields: `issuing_agency`, `udi_bearing`, `brand_name`, `company_name`, `gmdn_code`, `end_of_support`, `end_of_life`, `fda_premarket`, `sbom_recipe`. The block is available from the terraform-provider-rearm release that adds it; earlier releases of the provider do not have it.

```hcl
resource "rearm_component" "pump" {
  name         = "Infusion Pump"
  type         = "PRODUCT"
  device_class = "MEDICAL_UNTRACKED"

  medical_device = {
    issuing_agency = "GS1"
    udi_bearing    = true
    brand_name     = "Acme Pump"
    company_name   = "Acme Medical"
    gmdn_code      = "12345"
    end_of_support = "2034-12-31"
    end_of_life    = "2031-06-30"
    fda_premarket  = "ENABLED"
  }
}
```

The provider checks the values at plan (enums, dates, the GUDID string rule, `sbom_recipe` needs `fda_premarket`, no FDA answer on a COMPONENT). Its documentation of `rearm_component` says how the block reads back.

## Who may apply what

- A file, `rearm medicaldevice set` and Terraform need an API key with CONFIGURATION_WRITE on the organization. That is enough for the device answers (device class, profile, support window), also when the entry creates the component.
- The FDA premarket answer needs what the Save of the Medical device tab needs for the same steps: the product's own FDA premarket settings need ADMIN on the product (or the organization), and the organization steps (support disclosure export, the organization's FDA premarket defaults naming the FDA recipe) need organization ADMIN. A key holds them through its permissions; an organization read-write key holds neither.
- An entry that creates a product with `fdaPremarket` needs organization ADMIN.
- An entry asking for a step the key may not make is refused whole, also on a dry run: nothing of the entry is written, and the ERROR line is the step's own sentence. ReARM never half-applies a regulatory setup. A key with CONFIGURATION_WRITE but without organization ADMIN can therefore create a medical product with its device answers in one entry, but not with `fdaPremarket`.
- A part of the block equal to what is stored writes nothing and needs no gate (next section).

## The COMPONENT rule

`fdaPremarket` and `sbomRecipe` apply to products. On a COMPONENT entry they are refused: "fdaPremarket applies to a PRODUCT; set it on the product that ships this component, or in the UI". The device answers are accepted on a component. FDA setup made in the UI on a component is not part of the export and is left as it is by an apply.

## ReARM Pro only

`fdaPremarket` and `sbomRecipe` need ReARM Pro; against ReARM CE an entry carrying either is refused with "fdaPremarket needs ReARM Pro". The device answers and the `createcomponent` flags work in both editions.

## While FDA premarket is off

While FDA premarket is off, a file or Terraform configuration that sets `fdaPremarket: ENABLED` or `sbomRecipe` is refused with the switch's text; export again, or remove those fields, and the stored FDA setup is left as it is. `fdaPremarket: DISABLED` alone applies while off. An export made while FDA premarket is off leaves the FDA part out, so it applies again cleanly.

## An apply changes only what differs

An apply changes only what differs from what is stored. An `fdaPremarket` (and `sbomRecipe`) equal to the product's stored answer changes nothing and does not run the organization's FDA setup again; if the organization's setup has changed since (support metadata export off, or its FDA package settings naming `default`), the product's Medical device tab lists the pending steps and an organization admin completes them there. A file runs question 2 again only when the answer changes (for example another `sbomRecipe`); turning `fdaPremarket` to DISABLED and back is not the way: the first apply writes the product's row DISABLED and turns its FDA packages off in between.

GUDID strings stored before 2026-12 that hold a control or invisible formatting character, or more than 512 characters, are refused when a file resends them, naming the field: edit the value. Surrounding spaces are removed on the first apply.

## What an export writes and what an unchanged re-apply does

An export writes only what an apply in the same state accepts, and leaves out the rest, which an apply then leaves alone. It leaves out:

- the profile kept on a component that is not a device (its device class was set back to No, or it was created with a profile and no device class);
- the FDA answer on a COMPONENT (set in the UI);
- the FDA answer while FDA premarket is off.

"Device" below means `MEDICAL_UNTRACKED` or `MEDICAL_TRACKED`; "own answer" means the product's own FDA premarket settings (not following its perspective). FDA premarket is on unless a row says otherwise. A re-apply of the unchanged export gives the same result whatever the key's permissions.

| # | Stored | The export writes | Applying that export again |
|---|---|---|---|
| 1 | Not a device, no profile | `deviceClass`, no block | UNCHANGED |
| 2 | Not a device, with a kept profile | no block | UNCHANGED; the profile is kept |
| 3 | A product that is not a device and keeps an own FDA answer | no block | UNCHANGED; the answer is kept |
| 4 | A device with no profile and no own FDA answer | no block | UNCHANGED |
| 5 | A device with a profile (with or without a window), no own FDA answer | block: profile (and window) | UNCHANGED |
| 6 | A device whose window was set and then removed, leaving an empty profile | block: the empty profile | UNCHANGED |
| 7 | A device product with its own FDA answer Yes and a recipe, organization steps done | block: profile, `fdaPremarket: ENABLED`, `sbomRecipe` | UNCHANGED |
| 8 | Row 7, then the organization's support export turned off | as row 7 | UNCHANGED; the support export stays off and the Medical device tab lists it as pending |
| 9 | Row 7, with the organization's FDA premarket defaults naming `default` | as row 7 | UNCHANGED; the organization's defaults are kept and listed as pending |
| 10 | An own answer Yes saved on the package settings page, with no device support statement choice | as row 7 | UNCHANGED; no statement is added; the product's settings are listed as pending |
| 11 | An own answer No | block: `fdaPremarket: DISABLED`, `sbomRecipe` | UNCHANGED |
| 12 | A device product with no profile and an own FDA answer | block with the FDA answer only | UNCHANGED; no empty profile is written |
| 13 | Any of rows 7 to 12 while FDA premarket is off | no FDA answer (row 12: no block) | UNCHANGED; the own answer is kept |
| 14 | A COMPONENT with FDA settings of its own (set in the UI) | no FDA answer | UNCHANGED; the settings are kept |
| 15 | Rows 7 to 12, applied with a key without product or organization ADMIN (the usual Terraform key) | as there | UNCHANGED, nothing written, no refusal |
| 16 | A stored support window (row 5, or rows 7 to 11) | `eos`, `eol` | UNCHANGED; the assessed date is kept |
| 17 | A GUDID string stored before 2026-12 with surrounding spaces, or blank | the stored string | UPDATE once: the trimmed value (blank: none) is written; the next re-apply is UNCHANGED |
| 18 | A GUDID string stored before 2026-12 with a control or invisible formatting character, or over 512 characters | the stored string | ERROR naming the field, nothing written, until the value is edited (in the file or in the Medical device tab) |
| 19 | (not a re-apply) A file exported while FDA premarket was on, applied after it was turned off | - | ERROR with the switch's text: remove `fdaPremarket` and `sbomRecipe`, or export again |

A file whose FDA answer differs from the stored one is question 2 again: from row 8's state, an entry that changes `sbomRecipe` asks for the organization's support export again and is refused for a key without organization ADMIN.

## See also

- [Regulatory Packages and Submissions: Medical device setup](./regulatory-packages.md#medical-device-setup)
- [Programmatic Access](../configure/programmatic-access.md)
