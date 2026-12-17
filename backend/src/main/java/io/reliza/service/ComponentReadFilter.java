/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * The components a caller may read, as one request sees them (TPF-306, design 3.5): built once per request from
 * {@link AuthorizationService#readableComponentUuids}, whose "null means no filter" convention is closed in here, so
 * that no caller can mistake a null for an empty set or the reverse. {@link #covers} is how a link is decided; the
 * statement form of the filter reads {@link #isAll} and {@link #readableTexts}.
 */
public final class ComponentReadFilter {

	private static final ComponentReadFilter ALL = new ComponentReadFilter(null);

	/** Null means every component of the organization; never exposed. */
	private final Set<UUID> readable;

	private ComponentReadFilter(Set<UUID> readable) {
		this.readable = readable;
	}

	/** The filter of {@code readableComponentUuids}: null is every component, an empty set is none. */
	public static ComponentReadFilter of(Set<UUID> readable) {
		if (null == readable) return ALL;
		return new ComponentReadFilter(readable.stream().filter(Objects::nonNull)
				.collect(Collectors.toUnmodifiableSet()));
	}

	/** Every component: the writers of a mutation answer, who were checked on both ends already. */
	public static ComponentReadFilter all() {
		return ALL;
	}

	/**
	 * Whether the caller may read {@code component}. Without a filter every row passes, so that a row with a missing
	 * end reaches the dangling-row rule and its warning; with one, a null component is not covered.
	 */
	public boolean covers(UUID component) {
		if (null == readable) return true;
		return null != component && readable.contains(component);
	}

	/** Whether the filter lets every component through, so that a statement needs no filter of its own. */
	public boolean isAll() {
		return null == readable;
	}

	/**
	 * The readable components as uuid texts, for a statement's {@code = ANY(:array)} bind; empty for {@link #all()},
	 * which a caller asks with {@link #isAll} first.
	 */
	public String[] readableTexts() {
		if (null == readable) return new String[0];
		return readable.stream().map(UUID::toString).toArray(String[]::new);
	}
}
