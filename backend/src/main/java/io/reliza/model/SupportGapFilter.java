/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The page filter of the gap editor (FDAW-22 3.4): the members of exactly one group of
 * {@code releaseSupportGaps}. Each member is required or refused for the kind (the member rule, F-6); nothing is
 * optional and an absent member never means "any". {@link #validated} checks in the design's order and refuses
 * with the 3.7 texts: fact and kind present, members refused for the kind, members required for the kind, uuid
 * parsing, the type pattern, the namespace key bounds.
 */
public record SupportGapFilter(SupportGapFact fact, SupportGapGroupKind kind, UUID rule, Integer ruleVersion,
		UUID bulkAct, SupportGapBasis basis, JustifiedUnknownReason reason, SupportGapNamespaceForm namespaceForm,
		String type, String namespaceKey) {

	public static final int MAX_NAMESPACE_KEY_LENGTH = 255;

	static final String PREFIX = "gap filter: ";
	static final String BASIS_FACT = PREFIX + "basis is used with END_OF_SUPPORT only";
	static final String WITHDRAWN_FACT = PREFIX + "WITHDRAWN is used with END_OF_SUPPORT only";
	static final String REASON_BASIS = PREFIX + "reason needs basis UNKNOWN";
	static final String NAMESPACE_KEY_LONG = PREFIX + "namespaceKey is longer than " + MAX_NAMESPACE_KEY_LENGTH
			+ " characters";
	static final String NAMESPACE_KEY_CONTROL = PREFIX + "namespaceKey holds a control character";
	static final String TYPE_REFUSED = SupportBulkSelector.TYPE_REFUSED.replace("bulk selector: ", PREFIX);

	/** The members after fact and kind, in the order the checks walk them. */
	enum Member {
		rule, ruleVersion, bulkAct, basis, reason, namespaceForm, type, namespaceKey
	}

	/** The filter's members from a {@code SupportGapFilterInput}, validated; refused with an IllegalArgumentException. */
	public static SupportGapFilter validated(Map<String, Object> input) {
		Map<String, Object> in = null == input ? Map.of() : input;
		SupportGapFact fact = enumOf(SupportGapFact.class, in.get("fact"));
		SupportGapGroupKind kind = enumOf(SupportGapGroupKind.class, in.get("kind"));
		if (null == fact) throw new IllegalArgumentException(PREFIX + "fact is required");
		if (null == kind) throw new IllegalArgumentException(PREFIX + "kind is required");
		Map<Member, Object> present = new LinkedHashMap<>();
		for (Member m : Member.values()) {
			Object v = in.get(m.name());
			if (null != v) present.put(m, v);
		}
		SupportGapBasis basis = enumOf(SupportGapBasis.class, present.get(Member.basis));
		SupportGapNamespaceForm form = enumOf(SupportGapNamespaceForm.class, present.get(Member.namespaceForm));
		boolean eos = SupportGapFact.END_OF_SUPPORT == fact;
		String label = labelOf(kind, form);

		// members refused for the kind
		if (SupportGapGroupKind.WITHDRAWN == kind && !eos) throw new IllegalArgumentException(WITHDRAWN_FACT);
		if (null != basis && !eos) throw new IllegalArgumentException(BASIS_FACT);
		Set<Member> refused = refusedFor(kind, form);
		for (Member m : present.keySet()) {
			if (refused.contains(m)) throw new IllegalArgumentException(PREFIX + m + " is not used with " + label);
		}
		if (present.containsKey(Member.reason) && SupportGapBasis.UNKNOWN != basis) {
			throw new IllegalArgumentException(REASON_BASIS);
		}

		// members required for the kind
		for (Member m : requiredFor(fact, kind, form, basis)) {
			if (!present.containsKey(m)) {
				String of = (Member.basis == m || Member.reason == m) ? fact + " " + kind : label;
				throw new IllegalArgumentException(PREFIX + m + " is required for " + of);
			}
		}

		UUID rule = uuidOf(Member.rule, present.get(Member.rule));
		UUID bulkAct = uuidOf(Member.bulkAct, present.get(Member.bulkAct));
		String type = stringOf(present.get(Member.type));
		if (null != type && !SupportBulkSelector.TYPE_CHARSET.matcher(type).matches()) {
			throw new IllegalArgumentException(TYPE_REFUSED);
		}
		String namespaceKey = stringOf(present.get(Member.namespaceKey));
		if (null != namespaceKey) {
			if (namespaceKey.length() > MAX_NAMESPACE_KEY_LENGTH) throw new IllegalArgumentException(NAMESPACE_KEY_LONG);
			if (SupportTextBounds.holdsControlCharacter(namespaceKey, false)) {
				throw new IllegalArgumentException(NAMESPACE_KEY_CONTROL);
			}
		}
		Object version = present.get(Member.ruleVersion);
		Integer ruleVersion = null == version ? null
				: version instanceof Number n ? Integer.valueOf(n.intValue()) : Integer.valueOf(version.toString());
		return new SupportGapFilter(fact, kind, rule, ruleVersion, bulkAct, basis,
				enumOf(JustifiedUnknownReason.class, present.get(Member.reason)), form, type, namespaceKey);
	}

	/** {@code <kind>}, followed for MISSING by its form ({@code MISSING NAMESPACE}). */
	static String labelOf(SupportGapGroupKind kind, SupportGapNamespaceForm form) {
		return SupportGapGroupKind.MISSING == kind && null != form ? kind + " " + form : kind.name();
	}

	/** The members a kind (and, for MISSING, its form) refuses: the "Refused" column of 3.4. */
	static Set<Member> refusedFor(SupportGapGroupKind kind, SupportGapNamespaceForm form) {
		return switch (kind) {
			case RULE -> EnumSet.of(Member.bulkAct, Member.namespaceForm, Member.type, Member.namespaceKey);
			case BULK -> EnumSet.of(Member.rule, Member.ruleVersion, Member.namespaceForm, Member.type,
					Member.namespaceKey);
			case MANUAL, STATED -> EnumSet.of(Member.rule, Member.ruleVersion, Member.bulkAct, Member.namespaceForm,
					Member.type, Member.namespaceKey);
			case WITHDRAWN -> EnumSet.of(Member.reason, Member.rule, Member.ruleVersion, Member.bulkAct,
					Member.namespaceForm, Member.type, Member.namespaceKey);
			case MISSING_DEV -> EnumSet.allOf(Member.class);
			case MISSING -> {
				Set<Member> s = EnumSet.of(Member.rule, Member.ruleVersion, Member.bulkAct, Member.basis, Member.reason);
				if (SupportGapNamespaceForm.TYPE == form || SupportGapNamespaceForm.NO_NAMESPACE == form) {
					s.add(Member.namespaceKey);
				}
				yield s;
			}
		};
	}

	/** The members a kind requires: the "Required" column of 3.4. */
	static List<Member> requiredFor(SupportGapFact fact, SupportGapGroupKind kind, SupportGapNamespaceForm form,
			SupportGapBasis basis) {
		List<Member> out = new ArrayList<>();
		boolean eos = SupportGapFact.END_OF_SUPPORT == fact;
		switch (kind) {
			case RULE -> {
				out.add(Member.rule);
				out.add(Member.ruleVersion);
			}
			case BULK -> out.add(Member.bulkAct);
			case MISSING -> {
				out.add(Member.namespaceForm);
				if (SupportGapNamespaceForm.NAMESPACE == form) {
					out.add(Member.type);
					out.add(Member.namespaceKey);
				} else if (SupportGapNamespaceForm.NO_NAMESPACE == form) {
					out.add(Member.type);
				}
			}
			default -> { }
		}
		if (eos && kind != SupportGapGroupKind.MISSING && kind != SupportGapGroupKind.MISSING_DEV) {
			out.add(Member.basis);
			if (SupportGapBasis.UNKNOWN == basis && kind != SupportGapGroupKind.WITHDRAWN) out.add(Member.reason);
		}
		return out;
	}

	private static UUID uuidOf(Member m, Object v) {
		if (null == v) return null;
		try {
			return UUID.fromString(v.toString());
		} catch (IllegalArgumentException e) {
			// NumberFormatException included: a 36-character non-hex string throws it (the FDAW-262 lesson)
			throw new IllegalArgumentException(PREFIX + m + " is not a uuid");
		}
	}

	private static String stringOf(Object v) {
		return null == v ? null : v.toString();
	}

	private static <E extends Enum<E>> E enumOf(Class<E> type, Object v) {
		if (null == v) return null;
		if (type.isInstance(v)) return type.cast(v);
		return Enum.valueOf(type, v.toString());
	}
}
