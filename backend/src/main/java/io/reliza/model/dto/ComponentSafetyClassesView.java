/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model.dto;

import java.util.List;
import java.util.UUID;

/**
 * The GraphQL {@code ComponentSafetyClasses} answer (SAFE-58 3.4): the current declaration per scheme,
 * every declaration newest first, and whether the caller may declare now.
 */
public record ComponentSafetyClassesView(UUID component, List<DeclaredSafetyClassView> current,
		List<DeclaredSafetyClassView> history, boolean canDeclare) {

	/** One declaration with the declaring user's name resolved; {@code declaredByName} null when that user is gone. */
	public record DeclaredSafetyClassView(String scheme, String level, String reason, String riskFileReference,
			UUID declaredBy, String declaredByName, String declaredAt) {}
}
