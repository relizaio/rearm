/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.util.Set;
import java.util.UUID;

import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.model.IssuerClass;
import io.reliza.model.ReleaseData;

/**
 * Where an uploaded import file is attached, and the issuer class that binding implies (SAFE-1
 * REQ-104): the org's own release, source code entry or outbound deliverable is SELF; an inbound
 * deliverable (something the release received) is VENDOR; any other binding value is THIRD_PARTY.
 * An upload's issuer override is applied on top by {@link ImportIssuerPolicy}.
 */
public record ImportOrigin(ArtifactBelongsTo belongsTo, IssuerClass bindingIssuer) {

	/**
	 * The origin of an upload bound to {@code rd}.
	 *
	 * @param deliverable the deliverable a DELIVERABLE upload attaches to, or null
	 * @param outboundDeliverables the outbound deliverables of rd's variants; a DELIVERABLE upload is
	 *        SELF only when its deliverable is one of these and not one of rd's inbound deliverables
	 *        (inbound wins); a null deliverable, or one that is neither, is VENDOR
	 */
	public static ImportOrigin of(ArtifactBelongsTo belongsTo, ReleaseData rd, UUID deliverable,
			Set<UUID> outboundDeliverables) {
		if (ArtifactBelongsTo.RELEASE == belongsTo || ArtifactBelongsTo.SCE == belongsTo) {
			return new ImportOrigin(belongsTo, IssuerClass.SELF);
		}
		if (ArtifactBelongsTo.DELIVERABLE == belongsTo) {
			boolean inbound = deliverable == null || (rd != null && rd.getInboundDeliverables() != null
					&& rd.getInboundDeliverables().contains(deliverable));
			boolean outbound = !inbound && outboundDeliverables != null && outboundDeliverables.contains(deliverable);
			return new ImportOrigin(belongsTo, outbound ? IssuerClass.SELF : IssuerClass.VENDOR);
		}
		return new ImportOrigin(belongsTo, IssuerClass.THIRD_PARTY);
	}
}
