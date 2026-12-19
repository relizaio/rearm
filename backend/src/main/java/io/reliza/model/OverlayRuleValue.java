/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import java.io.Serializable;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * What an overlay rule sets (FDAW-20 3.3): exactly the members of its field. Record equality is what moves
 * the rule's {@code value_changed_date} (3.4).
 *
 * <p>SUPPORT (3.9 item 2) sets {@code levelOfSupport} (required), a {@code justification} (required, non-blank,
 * when the level {@link LevelOfSupport#requiresJustification() requires one}, optional otherwise, a blank
 * optional one stored as absent) and an optional end-of-support justified unknown ({@code endOfSupportUnknown}
 * with its {@code endOfSupportUnknownText}), validated as a person's write validates it. CLASSIFICATION (3.8) sets
 * {@code classification} (required) and nothing else.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public record OverlayRuleValue(String supplier, LevelOfSupport levelOfSupport, String justification,
		JustifiedUnknownReason endOfSupportUnknown, String endOfSupportUnknownText,
		ComponentClassification classification) implements Serializable {

	public static final String FIELD_REQUIRED = "field is required";
	static final String SUPPLIER_ONLY = "a SUPPLIER rule sets supplier and nothing else";
	static final String SUPPORT_ONLY = "a SUPPORT rule sets levelOfSupport, a justification and an optional"
			+ " end-of-support unknown and nothing else";
	static final String LEVEL_REQUIRED = "a SUPPORT rule needs a levelOfSupport";
	static final String CLASSIFICATION_ONLY = "a CLASSIFICATION rule sets classification and nothing else";
	static final String CLASSIFICATION_REQUIRED = "a CLASSIFICATION rule needs a classification";

	/** A value without a classification (a SUPPLIER or SUPPORT value). */
	public OverlayRuleValue(String supplier, LevelOfSupport levelOfSupport, String justification,
			JustifiedUnknownReason endOfSupportUnknown, String endOfSupportUnknownText) {
		this(supplier, levelOfSupport, justification, endOfSupportUnknown, endOfSupportUnknownText, null);
	}

	/** A SUPPLIER value. */
	public OverlayRuleValue(String supplier) {
		this(supplier, null, null, null, null);
	}

	/** A CLASSIFICATION value. */
	public static OverlayRuleValue classification(ComponentClassification classification) {
		return new OverlayRuleValue(null, null, null, null, null, classification);
	}

	/** A SUPPORT value. */
	public static OverlayRuleValue support(LevelOfSupport levelOfSupport, String justification,
			JustifiedUnknownReason endOfSupportUnknown, String endOfSupportUnknownText) {
		return new OverlayRuleValue(null, levelOfSupport, justification, endOfSupportUnknown, endOfSupportUnknownText);
	}

	/**
	 * The value bounded for {@code field}: SUPPLIER needs a supplier that passes the supplier content rule;
	 * SUPPORT needs a level, the basis a negative level needs, and a valid unknown when one is given;
	 * CLASSIFICATION needs a classification. A member of another field is refused with the field's text (3.12).
	 */
	public OverlayRuleValue validatedFor(OverlayRuleField field) {
		if (null == field) throw new IllegalArgumentException(FIELD_REQUIRED);
		return switch (field) {
			case SUPPLIER -> {
				if (null != levelOfSupport || null != justification || null != endOfSupportUnknown
						|| null != endOfSupportUnknownText || null != classification) {
					throw new IllegalArgumentException(SUPPLIER_ONLY);
				}
				yield new OverlayRuleValue(SupportTextBounds.boundedRequiredSupplier(supplier));
			}
			case CLASSIFICATION -> {
				if (null != supplier || null != levelOfSupport || null != justification || null != endOfSupportUnknown
						|| null != endOfSupportUnknownText) {
					throw new IllegalArgumentException(CLASSIFICATION_ONLY);
				}
				if (null == classification) throw new IllegalArgumentException(CLASSIFICATION_REQUIRED);
				yield classification(classification);
			}
			case SUPPORT -> validatedSupport();
		};
	}

	private OverlayRuleValue validatedSupport() {
		if (null != supplier || null != classification) throw new IllegalArgumentException(SUPPORT_ONLY);
		if (null == levelOfSupport) throw new IllegalArgumentException(LEVEL_REQUIRED);
		String basis = SupportTextBounds.bounded(justification, "justification",
				SupportTextBounds.MAX_JUSTIFICATION_LENGTH);
		if (levelOfSupport.requiresJustification() && null == basis) {
			throw new IllegalArgumentException("a SUPPORT rule with levelOfSupport " + levelOfSupport.name()
					+ " needs a justification");
		}
		String text = SupportTextBounds.boundedUnknownText(endOfSupportUnknownText);
		if (null != endOfSupportUnknown || null != text) {
			JustifiedUnknownField.END_OF_SUPPORT.validate(endOfSupportUnknown, text);
		}
		// FDAW-161 3.4 item 4: a rule states its value for every component it matches, as a bulk act does
		if (SupportClaimConflict.contradicts(levelOfSupport, endOfSupportUnknown)) {
			throw new IllegalArgumentException(SupportClaimConflict.RULE_REFUSED);
		}
		return new OverlayRuleValue(null, levelOfSupport, basis, endOfSupportUnknown, text);
	}
}
