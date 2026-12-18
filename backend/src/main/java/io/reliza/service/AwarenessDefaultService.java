/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import io.reliza.model.AnalysisScope;
import io.reliza.model.Awareness;
import io.reliza.model.AwarenessSource;
import io.reliza.model.FindingType;
import io.reliza.model.VulnAnalysisData;
import io.reliza.repositories.ReleaseRepository;
import io.reliza.repositories.VexStatementProposalRepository;

/**
 * FDAW-226 3.2: the computed default of the awareness date, the earliest evidence ReARM holds for the record's
 * finding: its first attribution in a release of the device (of the org for an ORG or RESOURCE_GROUP record), the
 * receipt of a supplier VEX statement, the receipt of the organization's own VEX statement, and the record's first
 * history entry; on a confirm, also the organization-wide record's awareness. Every query is keyed by the record's own
 * org (and component), never by an input; nothing reads "now" or a date written inside a VEX document.
 */
@Service
public class AwarenessDefaultService {

	@Autowired
	private ReleaseRepository releaseRepository;

	@Autowired
	private VexStatementProposalRepository vexStatementProposalRepository;

	/**
	 * The default for {@code vad}, whose history holds the write's new entry; never empty, because the first entry is
	 * always a candidate. {@code confirmedOrg}: the organization-wide record's awareness on a confirm, else empty.
	 */
	public Awareness.Value defaultFor(VulnAnalysisData vad, Optional<Awareness.View> confirmedOrg) {
		List<Awareness.Candidate> candidates = new ArrayList<>();
		String org = vad.getOrg().toString();
		boolean vulnerability = FindingType.VULNERABILITY == vad.getFindingType()
				&& StringUtils.isNotBlank(vad.getLocation()) && StringUtils.isNotBlank(vad.getFindingId());
		if (vulnerability) {
			boolean device = AnalysisScope.ORG != vad.getScope() && AnalysisScope.RESOURCE_GROUP != vad.getScope()
					&& null != vad.getComponent();
			BigDecimal attributed = device
					? releaseRepository.findEarliestVulnAttributionInComponent(org, vad.getComponent().toString(),
							vad.getLocation(), vad.getFindingId())
					: releaseRepository.findEarliestVulnAttributionInOrg(org, vad.getLocation(), vad.getFindingId());
			add(candidates, attributed, AwarenessSource.FIRST_ATTRIBUTED);
			add(candidates, vexStatementProposalRepository.findEarliestSupplierProposal(org, vad.getFindingId(),
					vad.getLocation()), AwarenessSource.SUPPLIER_VEX_RECEIVED);
			add(candidates, vexStatementProposalRepository.findEarliestOwnProposal(org, vad.getFindingId(),
					vad.getLocation()), AwarenessSource.OWN_VEX_RECEIVED);
		}
		VulnAnalysisData.AnalysisHistory first = vad.getAnalysisHistory().get(0);
		if (null != first.getCreatedDate()) {
			candidates.add(new Awareness.Candidate(first.getCreatedDate().toInstant().truncatedTo(ChronoUnit.MICROS),
					AwarenessSource.FIRST_RECORDED));
		}
		Awareness.Value orgValue = null == confirmedOrg ? null : confirmedOrg.map(Awareness.View::current).orElse(null);
		return Awareness.earliest(candidates, orgValue).orElseThrow(
				() -> new IllegalStateException("VulnAnalysis has no dated history entry: " + vad.getUuid()));
	}

	private static void add(List<Awareness.Candidate> candidates, BigDecimal epochSeconds, AwarenessSource source) {
		Instant at = instantOf(epochSeconds);
		if (null != at) candidates.add(new Awareness.Candidate(at, source));
	}

	/** Decimal epoch seconds to an instant, floored to the microsecond; null stays null. */
	static Instant instantOf(BigDecimal epochSeconds) {
		if (null == epochSeconds) return null;
		long micros = epochSeconds.movePointRight(6).setScale(0, RoundingMode.FLOOR).longValueExact();
		return Instant.EPOCH.plus(micros, ChronoUnit.MICROS);
	}
}
