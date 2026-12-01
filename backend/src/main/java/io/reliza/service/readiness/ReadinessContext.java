/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service.readiness;

import java.util.Collection;
import java.util.List;

import io.reliza.model.AssessmentSnapshot;
import io.reliza.model.BuildCheck;
import io.reliza.model.ComponentData;
import io.reliza.model.ReleaseData;

/**
 * What a readiness rule reads (FDAW-16 3.2), plain data so that no rule reads a row: the release and its
 * component, the organization's default narrative (null without one), the draft build's check, and the number of
 * the kind's OPTIONAL parts the build did not produce or reference, and (FDAW-17 3.3 A-3) the assessment reading
 * the gate judges: the one the fingerprint comparison read, taken by the caller; the context reads nothing.
 * {@code supportFacts} (FDAW-161 3.5) are the support facts of the build's component keys, read by the caller
 * through the same read the fingerprint uses, as plain data; null means the caller read none, which the rule that needs them
 * answers with its error row.
 */
public record ReadinessContext(ReleaseData release, ComponentData component, String organizationNarrative,
		BuildCheck check, int optionalPartsOff, AssessmentSnapshot assessment,
		Collection<ReadinessSupportFact> supportFacts) {

	/** A context with no support facts (an empty list): for rules and tests that do not read them. */
	public ReadinessContext(ReleaseData release, ComponentData component, String organizationNarrative,
			BuildCheck check, int optionalPartsOff, AssessmentSnapshot assessment) {
		this(release, component, organizationNarrative, check, optionalPartsOff, assessment, List.of());
	}
}
