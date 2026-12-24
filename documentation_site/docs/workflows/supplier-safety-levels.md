# Supplier Safety Levels vs Your Safety Class

## What ReARM shows

ReARM shows the safety integrity levels that suppliers, and you, declared for components. The **Safety Context** tab of every release also gives the most stringent of them per scheme ([Which level a release shows](./safety-context#which-level-a-release-shows)). These levels are declared, not verified ([What it is and what it is not](./safety-context#what-it-is)).

## A lower bound, not your class

The most stringent level is a lower bound, not your device's safety class. Under IEC 62304 (clause 4.3), the manufacturer assigns the software safety class.

ReARM does not assign, derive or check a class from supplier levels.

## Why the card can show less, or other, than you expect

- **Only accepted levels count, and accepted is not verified.** Accepted means accepted in your organization's ReARM, by a reviewer or automatically by the trust rules, not that ReARM or the reviewer verified the classification ([What it is and what it is not](./safety-context#what-it-is)). A level that is still pending, for any reason (unmatched, ambiguous, SBOM still being processed, no Finding Analysis write, a Vendor lowest level, a Third-party issuer, Lower, Not comparable), or that was rejected, is not on the card. So a supplier's Class C waiting for review leaves the card at a lower class, or, when nothing else is accepted, at `No safety integrity levels apply to this product release or its component releases.` (on a component release: `No safety integrity levels apply to this release.`) with no banner. That text means no accepted level, not that no supplier declared one: check the Pending proposals in the inbox, or on each component release's **Safety Context** tab, before you read it as "no level" ([Reviewing staged levels](./safety-context#inbox)).
- **SBOMs still being processed, BOM documents that could not be analysed, and the read cap.** Levels of packages not yet indexed, or listed only in a BOM document that could not be analysed, are missing, and when a release has more levels than can be listed the rows and the card may be incomplete. On a product release the tab says so in a banner in each of these cases. On a component release only a BOM document that could not be analysed has a banner; while an SBOM is still being processed, or when the release has more levels than can be listed, there is no banner and the tab's count line is absent ([SBOMs used for matching](./safety-context#sbom-formats), [A partly analysed SBOM](./safety-context#partly-analysed-sbom), [Packages without a level](./safety-context#undeclared-count)).
- **Hidden component releases and the evaluation cap.** Component releases you cannot read, and releases beyond the number evaluated per view, are left out of the card, and the tab says so in a banner ([Safety Context](./safety-context)).
- **Levels of different schemes are never compared** ([Schemes and level order](./safety-context#schemes-and-level-order)).
- **Schemes ReARM cannot rank.** ReARM ranks only the five predefined schemes. A safety or security level scheme without a predefined value, for example ISO/SAE 21434 CAL or IEC 62443 SL, can only be uploaded as a custom scheme object; a scheme string such as `ISO-21434` is ignored with a message. Custom-scheme levels are never ranked and are never the most stringent level: the tab tags them `unranked scheme`, and the card gives each custom scheme its own line, `CUSTOM:<name>: unranked scheme (<levels>)`. An ISO 26262 decomposed level such as `ASIL B(D)`, and level text a predefined scheme does not recognise, are never ranked either: the card lists them after the scheme's most stringent level, or as `<scheme>: cannot be ranked (<levels>)` when the scheme has no ranked level ([Schemes and level order](./safety-context#schemes-and-level-order)).
- **Carried levels.** A package version with no level of its own can show the level of an earlier accepted version of the same package ([Which level a release shows](./safety-context#which-level-a-release-shows)).

## Your safety class in ReARM

You can record the class you assigned on any component or product: open its settings, then the Safety class tab. Pick the scheme (IEC 62304, IEC 61508 or ISO 26262) and the level, and give a reason; a risk file reference is optional. Every declaration is kept with who made it and when, and the latest one per scheme is the current class. You need write access to the component or product.

On a release's **Safety Context** tab, product or not, a table shows one row per scheme: **Your class** (the current class; hover or tap it for who recorded it and when) and **Parts declare (most stringent)**, the most stringent accepted supplier-declared level of the packages in the release's SBOM, with the line "ReARM shows the gap; your risk file decides." **About this comparison** gives the rules: the class is the class of the component or product now, not when the release was made; it is not recorded with a release; an FDA premarket package keeps the class current when it was built (see [Regulatory packages](./regulatory-packages)). ReARM draws no conclusion from the two values. A scheme with no class reads none declared, a scheme with no accepted level reads none accepted; pending levels are not counted, and every supplier cell ends (incomplete: may be higher) when the supplier levels of the release are incomplete. On a component release, the packages include the release's own SBOM entry: when the most stringent level comes only from a level declared for the release itself, the cell ends with "; for this release itself, not a part".

Only accepted supplier levels are shown there, and accepted is not verified ([Safety Context: What it is and what it is not](./safety-context#what-it-is)). A supplier level still pending review is not counted, so check the pending proposals before you read a lower or missing supplier level as the supplier's ([Safety Context: Reviewing staged levels](./safety-context#inbox)).

## Related

- [Safety Context](./safety-context)
- [Importing VEX](./importing-vex)
