/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model.dto;

import io.reliza.model.SafetyContextData.ComparedWith;
import io.reliza.model.SafetyContextData.LevelChange;
import lombok.Data;

/**
 * What accepting a PENDING proposal would compare it with now (GraphQL type
 * SafetyContextDecisionContext, SAFE-8 REQ-801): the decision baseline recomputed at dialog time
 * and a token of it, which accept can check under its lock (REQ-803).
 */
@Data
public class SafetyContextDecisionContextWebDto {

	/** FULL: the baseline record as any entry; LEVEL_ONLY: the caller may not read it, so only its level. */
	public enum BaselineDetail { FULL, LEVEL_ONLY }

	private SafetyContextEntryWebDto proposal;
	private LevelChange levelChange;
	private ComparedWith comparedWith;
	// Null with NEW.
	private SafetyContextEntryWebDto baseline;
	// Null with NEW.
	private BaselineDetail baselineDetail;
	private String baselineToken;
}
