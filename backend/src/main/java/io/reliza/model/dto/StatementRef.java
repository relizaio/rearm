/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model.dto;

/**
 * One product reference of a VEX statement, in the statement's order (FDAW-211 / FDAW-175 3.2a), read only by the
 * release VEX import: {@code ref} is the reference as matched (a resolved CycloneDX bom-ref gives its component's
 * purl), {@code topProduct} the OpenVEX product above a subcomponent (else null), {@code kind} how it was read.
 */
public record StatementRef(String ref, String topProduct, RefKind kind) {

	/**
	 * PURL: a {@code pkg:} purl (or a bom-ref that resolved to one); BOM_LINK: a {@code urn:cdx:} BOM-Link; ROOT: the
	 * CycloneDX document's own {@code metadata.component} bom-ref; UNRESOLVED_BOM_REF: a bom-ref that resolves to no
	 * component purl; OTHER: anything else (a CPE, an IRI, {@code urn:uuid:}).
	 */
	public enum RefKind { PURL, BOM_LINK, ROOT, UNRESOLVED_BOM_REF, OTHER }

	/** The kind of a reference by its prefix alone: PURL, BOM_LINK or OTHER. */
	public static RefKind kindByPrefix(String ref) {
		if (ref == null) return RefKind.OTHER;
		if (ref.startsWith("pkg:")) return RefKind.PURL;
		if (ref.startsWith("urn:cdx:")) return RefKind.BOM_LINK;
		return RefKind.OTHER;
	}
}
