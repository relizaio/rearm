/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import io.reliza.common.Utils;
import io.reliza.exceptions.PinnedBytesException;
import io.reliza.exceptions.RelizaException;
import io.reliza.exceptions.SbomScoreException;
import io.reliza.model.BuildCheck;
import io.reliza.model.ComponentData;
import io.reliza.model.ReleaseData;
import io.reliza.model.ReleaseFdaCheck;
import io.reliza.model.ReleaseFdaCheckState;
import io.reliza.model.ReleaseSbomRef;
import io.reliza.service.readiness.CheckReportReader;
import io.reliza.service.readiness.ReadinessContext;
import io.reliza.service.readiness.ReadinessReport;
import io.reliza.service.readiness.ReadinessRow;
import io.reliza.service.readiness.ReadinessService;
import io.reliza.service.readiness.rules.EngineCheckRule;
import io.reliza.service.readiness.rules.VendoredUndescribedRule;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The FDA check of a release (FDAW-197 3.3): the {@code fda-premarket} profile's check of the newest version of one of the
 * release's release SBOM heads, read as pinned and scored now, answered as the SBOM-borne readiness rows without
 * verbs. Writes nothing: no save, no version minted, no upload, no download log; rebom's score stores nothing. The
 * caller gates the release first.
 */
@Slf4j
@Service
public class ReleaseFdaCheckService {

	/** The head checked when the caller names none and the release has it (FDAW-1 D1: CE publishes on default). */
	public static final String DEFAULT_PROFILE = "default";

	/**
	 * The engine profile the FDA check asks for and reads: the FDA premarket check, fda-premarket, formerly fda
	 * (FDAW-264). Shared code cannot read Pro's package kind catalog, so the profile is named here; on Pro it is the
	 * profile of kind FDA_PREMARKET, which ReleaseFdaCheckProfileTest pins.
	 */
	public static final CheckReportReader.CheckProfile CHECK_PROFILE =
			new CheckReportReader.CheckProfile("fda-premarket", List.of("fda"));

	/** Text N: the release has no versioned release SBOM for the profile. */
	public static final String NO_RELEASE_SBOM_TEXT = "This release has no versioned release SBOM for this profile"
			+ " yet. Publishing the release to TEA creates one (on ReARM Pro, so does rebuilding a regulatory draft). To"
			+ " check the SBOM as it would be exported now, use Check this export in the export dialog.";
	/** Text U: the pinned bytes could not be read as stored. */
	public static final String UNREADABLE_TEXT = "The release SBOM could not be read as stored; publish the release"
			+ " again, and if this persists contact your ReARM administrator.";
	/** Text R: the engine's report lacks what this version reads. */
	public static final String REPORT_UNREADABLE_TEXT = "The checking engine's report does not hold the FDA checks"
			+ " this version of ReARM reads; contact your ReARM administrator.";
	/** Text V: the vendored code row is not evaluated on a document without the support disclosure. */
	public static final String VENDORED_NOT_CHECKED_TEXT = "Vendored code described: not checked, because this"
			+ " release SBOM was published without the support disclosure.";

	static final String RELATIONSHIP_RULE = "SBOM_RELATIONSHIP";

	@Autowired
	private ReleaseSbomService releaseSbomService;

	@Autowired
	private ReleaseSbomChecks releaseSbomChecks;

	@Autowired
	private RebomService rebomService;

	@Autowired
	private ReadinessService readinessService;

	@Autowired
	private GetComponentService getComponentService;

	public ReleaseFdaCheck check(ReleaseData rd, String profileName) throws RelizaException, SbomScoreException {
		// 1. the head
		List<String> profiles = releaseSbomService.profileNames(rd.getUuid());
		String head;
		if (null == profileName) {
			head = profiles.contains(DEFAULT_PROFILE) ? DEFAULT_PROFILE : profiles.isEmpty() ? null : profiles.get(0);
		} else {
			head = profiles.contains(profileName) ? profileName : null;
		}
		if (null == head) return notChecked(rd, null, profiles, ReleaseFdaCheckState.NO_RELEASE_SBOM);

		// 2. its newest pin
		Optional<ReleaseSbomRef> found = releaseSbomService.latestPin(rd.getUuid(), head);
		if (found.isEmpty()) {
			log.warn("FDA check of release {}: the release SBOM head {} has no version", rd.getUuid(), head);
			return notChecked(rd, head, profiles, ReleaseFdaCheckState.NO_RELEASE_SBOM);
		}
		ReleaseSbomRef pin = found.get();

		// 3. the pinned bytes, of this organization, as pinned
		byte[] bytes;
		try {
			bytes = releaseSbomChecks.pinnedBytes(pin, rd.getOrg());
		} catch (PinnedBytesException e) {
			log.error("FDA check of release {}: the release SBOM artifact {} v{} could not be read as pinned: {}",
					rd.getUuid(), pin.artifact(), pin.version(), e.getMessage(), e);
			return notChecked(rd, head, profiles, ReleaseFdaCheckState.UNREADABLE);
		}

		// 4. the engine's score; an SbomScoreException leaves as it leaves releaseSbomScore
		String report = rebomService.scoreBom(new String(bytes, StandardCharsets.UTF_8),
				List.of(CHECK_PROFILE.key()));

		// 5. the check, read back through the reader as Pro's CHECK_REPORT is
		BuildCheck check;
		try {
			JsonNode document = objectOf(bytes);
			JsonNode engineReport = objectOf(null == report ? null : report.getBytes(StandardCharsets.UTF_8));
			if (null == document || null == engineReport) {
				throw new IllegalArgumentException("the release SBOM or the engine's report is not a JSON object");
			}
			ObjectNode body = ReleaseSbomChecks.checkReportBody(pin, document, engineReport, rd.getOrg(),
					Instant.now().toString());
			check = CheckReportReader.read(CHECK_PROFILE, Utils.OM.writeValueAsBytes(body));
		} catch (IllegalArgumentException e) {
			log.error("FDA check of release {}: the engine's report cannot be read: {}", rd.getUuid(), e.getMessage(),
					e);
			throw new RelizaException(REPORT_UNREADABLE_TEXT);
		}

		// 6. the release-SBOM rows
		List<String> ids = new ArrayList<>(ReadinessService.RELEASE_SBOM_RULES);
		List<String> notes = new ArrayList<>();
		if (null == check.unidentifiedComponents()) {
			ids.remove(VendoredUndescribedRule.ID);
			notes.add(VENDORED_NOT_CHECKED_TEXT);
		}
		ComponentData cd = getComponentService.getComponentData(rd.getComponent()).orElse(null);
		ReadinessReport evaluated = readinessService.evaluate(
				new ReadinessContext(rd, cd, null, check, 0, null, List.of()), ids);

		// 7. read-only rows
		List<ReadinessRow> rows = evaluated.rows().stream().map(ReleaseFdaCheckService::readOnly).toList();

		// 8. the answer
		return new ReleaseFdaCheck(rd.getUuid(), head, profiles, ReleaseFdaCheckState.CHECKED, null, pin,
				check.checkerVersion(), check.ranAt(), check.verdict(), check.score(),
				new ReadinessReport(evaluated.ruleSetVersion(), rows), notes);
	}

	/**
	 * A row as the read-only list shows it (3.3 step 7): no verb, and the relationship REVIEW row without its pointer
	 * to the missing-information document, which neither CE nor the release page has.
	 */
	static ReadinessRow readOnly(ReadinessRow r) {
		String text = r.text();
		if (RELATIONSHIP_RULE.equals(r.rule()) && null != text && text.endsWith(EngineCheckRule.REVIEW_INFERRED_LINKS)) {
			text = text.substring(0, text.length() - EngineCheckRule.REVIEW_INFERRED_LINKS.length());
		}
		return new ReadinessRow(r.rule(), r.severity(), r.outcome(), r.count(), r.justified(), text, null, r.items(),
				r.itemsTruncated());
	}

	private static ReleaseFdaCheck notChecked(ReleaseData rd, String head, List<String> profiles,
			ReleaseFdaCheckState state) {
		String message = ReleaseFdaCheckState.UNREADABLE == state ? UNREADABLE_TEXT : NO_RELEASE_SBOM_TEXT;
		return new ReleaseFdaCheck(rd.getUuid(), head, profiles, state, message, null, null, null, null, null, null,
				List.of());
	}

	private static JsonNode objectOf(byte[] bytes) {
		if (null == bytes) return null;
		try {
			JsonNode n = Utils.OM.readTree(bytes);
			return null != n && n.isObject() ? n : null;
		} catch (JacksonException e) {
			return null;
		}
	}
}
