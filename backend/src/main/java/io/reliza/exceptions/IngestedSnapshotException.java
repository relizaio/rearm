/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.exceptions;

/**
 * A change to the ingested snapshot of a followed upstream item was refused (TPF-182, design 3.9; TPF-195): the
 * documents ingested from an upstream source are read-only, and the version, the TEA identifiers and the component
 * links of an ingested release, and the classification, type and TEA identifiers of a followed item, are set by the
 * upstream source. {@link #getReason()} names which rule refused.
 *
 * <p>The caller decides on the reason, never on the message: {@code GraphQLExceptionHandlers} surfaces it as
 * {@code extensions.code = INGESTED_SNAPSHOT_REFUSED} with {@code extensions.reason}. The message is the fixed
 * sentence of the reason and never repeats a value the caller or a server sent.
 *
 * <p>Unchecked, so that the transaction of the refused request rolls back: a {@code @Transactional} method
 * commits on the checked {@code RelizaException}.
 */
public class IngestedSnapshotException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	public static final String ERROR_CODE = "INGESTED_SNAPSHOT_REFUSED";

	public enum Reason {
		/** An ingested artifact would be changed, replaced, moved or removed. */
		ARTIFACT_INGESTED("This document was ingested from an upstream source and cannot be changed, replaced, moved"
				+ " or removed."),
		/** An ingested release would be rebuilt or completed by creating a release. */
		RELEASE_INGESTED("This release was ingested from an upstream source and cannot be rebuilt or completed by"
				+ " creating a release."),
		/** The version of an ingested release would change. */
		VERSION_OWNED_BY_SYNC("The version of an ingested release is set by its upstream source."),
		/** A CPE, TEI, PURL or compliance document identifier of an ingested release, or of a followed item's releases. */
		IDENTIFIERS_OWNED_BY_SYNC("The CPE, TEI, PURL and compliance document identifiers of an ingested release are"
				+ " set by its upstream source."),
		/** A component link the engine made on an ingested release would be removed. */
		COMPONENT_LINK_OWNED_BY_SYNC("This component link was made from the upstream source of the release and cannot"
				+ " be removed."),
		/** An upload would store a new version of an ingested SBOM's lineage. */
		SBOM_LINEAGE_INGESTED("This SBOM continues a document that was ingested from an upstream source. A new version"
				+ " of it can only come from that source."),
		/** The classification, type or a TEA identifier of a followed item would change. */
		ITEM_OWNED_BY_SYNC("The classification, the type and the CPE, TEI, PURL and compliance document identifiers of"
				+ " a followed item are set by its upstream source.");

		private final String sentence;

		Reason(String sentence) {
			this.sentence = sentence;
		}

		/** The fixed sentence a refusal for this reason carries as its message. */
		public String sentence() {
			return sentence;
		}
	}

	private final Reason reason;

	public IngestedSnapshotException(Reason reason) {
		super(reason.sentence());
		this.reason = reason;
	}

	public Reason getReason() {
		return reason;
	}
}
