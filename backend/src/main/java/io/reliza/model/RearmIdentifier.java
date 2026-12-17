/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.util.Arrays;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import io.reliza.model.tea.TeaComplianceDocumentType;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * A ReARM-native typed identifier. The single identifier shape stored on the
 * {@code identifiers} JSONB list of components, releases, deliverables,
 * shipped products, and devices. {@link RearmIdentifierType} is a superset of
 * the code-generated TEA enum; TEA export filters to the TEA-representable
 * subset and converts to {@link io.reliza.model.tea.TeaIdentifier}.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class RearmIdentifier {

	@JsonProperty
	private RearmIdentifierType idType;

	@JsonProperty
	private String idValue;

	/** The values TEA 1.0.0 allows for COMPLIANCE_DOCUMENT, in the specification's order. */
	public static final List<String> COMPLIANCE_DOCUMENT_VALUES =
			Arrays.stream(TeaComplianceDocumentType.values()).map(TeaComplianceDocumentType::getValue).toList();

	private static final List<String> SPECIFICATION_VALUES =
			Arrays.stream(RearmSpecificationType.values()).map(RearmSpecificationType::name).toList();

	/**
	 * Whether values of the type come from a closed list: SPECIFICATION (the names of
	 * {@link RearmSpecificationType}) and COMPLIANCE_DOCUMENT (TEA 1.0.0's
	 * {@code compliance-document-type}). Every other type carries a value from somebody else's
	 * namespace (a purl, a CPE, a UDI) and is taken as given.
	 *
	 * <p>The rule is enforced on client input at the API boundary
	 * ({@code IdentifierVocabularyInstrumentation}) and where another party's text becomes an
	 * identifier; never on read and never on a save of a stored list, so a record holding a value
	 * outside the list stays readable and writable.
	 */
	public static boolean constrains(RearmIdentifierType type) {
		return RearmIdentifierType.SPECIFICATION == type || RearmIdentifierType.COMPLIANCE_DOCUMENT == type;
	}

	/**
	 * True for a type that is not constrained (null included); otherwise exact, case-sensitive
	 * membership in {@link #allowedValues}: no trimming, no case folding. null is not a member.
	 */
	public static boolean valueAllowed(RearmIdentifierType type, String value) {
		if (!constrains(type)) return true;
		if (null == value) return false;
		if (RearmIdentifierType.SPECIFICATION == type) return null != RearmSpecificationType.fromValue(value);
		return COMPLIANCE_DOCUMENT_VALUES.contains(value);
	}

	/** The closed list of a constrained type, in declaration order; empty for any other type. */
	public static List<String> allowedValues(RearmIdentifierType type) {
		if (RearmIdentifierType.SPECIFICATION == type) return SPECIFICATION_VALUES;
		if (RearmIdentifierType.COMPLIANCE_DOCUMENT == type) return COMPLIANCE_DOCUMENT_VALUES;
		return List.of();
	}
}
