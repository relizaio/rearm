/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import io.reliza.common.Utils;
import io.reliza.model.AnalysisJustification;
import io.reliza.model.AnalysisResponse;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.DiscoveryMethod;
import io.reliza.model.RearmIdentifier;
import io.reliza.model.RearmIdentifierType;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.ReleaseData.ReleaseStatus;
import io.reliza.model.RiskControl;
import io.reliza.model.RiskControlType;
import io.reliza.model.RiskLevel;
import io.reliza.model.dto.ReleaseDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;
import io.reliza.service.OpenVexService;

/**
 * Writes the two exported fixtures of FDAW-211 / FDAW-175 r4 section 4 under
 * {@code backend/src/test/resources/vex-release-import/}: {@code rearm-full.cdx.json} from
 * {@code ReleaseService.generateCdxVex(rd, true, true, null, null)} and {@code rearm.openvex.json} from
 * {@code OpenVexService.generateOpenVex(rd, true, true, null, null)}, for one release with three findings on
 * {@link #PURL} of the release {@link #DEVICE_PURL}: {@link #TYPED} NOT_AFFECTED with multi-line details, a
 * discovery method, a risk level and three controls (the last a planned update, FDAW-218's label);
 * {@link #EXPLOITABLE} with a response; {@link #IN_TRIAGE} without an analysis. The fixtures are committed; the
 * tests read them. Run only on request:
 * {@code mvn test -Dtest=ReleaseVexImportFixtureWriterTest -Dvex.fixtures.write=true}.
 */
@EnabledIfSystemProperty(named = "vex.fixtures.write", matches = "true")
class ReleaseVexImportFixtureWriterTest extends ReleaseVexImportTestBase {

	static final String PURL = "pkg:npm/fixture-widget@2.4.1";
	static final String TYPED = "CVE-2026-41001";
	static final String EXPLOITABLE = "CVE-2026-41002";
	static final String IN_TRIAGE = "CVE-2026-41003";
	static final String DEVICE_VERSION = "3.1.0";
	static final String DEVICE_PURL = "pkg:generic/acme/fixture-device@" + DEVICE_VERSION;

	@org.springframework.beans.factory.annotation.Autowired OpenVexService openVexService;

	@Test
	void writeFixtures() throws Exception {
		World world = world();
		// The device release carries a PURL identifier, so the OpenVEX product and the CycloneDX root are its purl.
		UUID device = ossReleaseService.createRelease(ReleaseDto.builder().component(world.a().getUuid())
				.org(world.orgUuid()).branch(world.branch().getUuid()).version(DEVICE_VERSION)
				.status(ReleaseStatus.ACTIVE).lifecycle(ReleaseLifecycle.ASSEMBLED)
				.identifiers(new ArrayList<>(List.of(new RearmIdentifier(RearmIdentifierType.PURL, DEVICE_PURL))))
				.build(), WU).getUuid();
		World w = new World(world.org(), world.a(), world.branch(), device, world.bom(), world.inbound(),
				world.outbound(), PURL);
		seedFindings(w.release(), finding(PURL, TYPED, VulnerabilitySeverity.HIGH),
				finding(PURL, EXPLOITABLE, VulnerabilitySeverity.CRITICAL),
				finding(PURL, IN_TRIAGE, VulnerabilitySeverity.MEDIUM));
		createAnalysis(w, AnalysisScope.RELEASE, PURL, TYPED, d -> {
			d.setState(AnalysisState.NOT_AFFECTED);
			d.setJustification(AnalysisJustification.CODE_NOT_REACHABLE);
			d.setSeverity(VulnerabilitySeverity.HIGH);
			d.setDetails("The parser is never called with input from the network.\nOnly the build reads it.");
			d.setDiscoveryMethod(DiscoveryMethod.SUPPLIER_NOTIFICATION);
			d.setRiskLevel(RiskLevel.LOW);
			d.setControls(List.of(new RiskControl(RiskControlType.COMPENSATING, "Network segmentation"),
					new RiskControl(RiskControlType.LABELING, "Stated in the instructions for use"),
					new RiskControl(RiskControlType.PLANNED_UPDATE, "Parser update in 2.5.0")));
		});
		createAnalysis(w, AnalysisScope.RELEASE, PURL, EXPLOITABLE, d -> {
			d.setState(AnalysisState.EXPLOITABLE);
			d.setSeverity(VulnerabilitySeverity.CRITICAL);
			d.setDetails("Reachable from the service port.");
			d.setResponses(List.of(AnalysisResponse.UPDATE));
		});
		Path dir = Path.of("src/test/resources/vex-release-import");
		Files.createDirectories(dir);
		String cdx = releaseService.generateCdxVex(rd(w.release()), true, true, null, null);
		String openvex = openVexService.generateOpenVex(rd(w.release()), true, true, null, null);
		Files.writeString(dir.resolve("rearm-full.cdx.json"),
				Utils.OM.writerWithDefaultPrettyPrinter().writeValueAsString(Utils.OM.readTree(cdx)) + "\n",
				StandardCharsets.UTF_8);
		Files.writeString(dir.resolve("rearm.openvex.json"),
				Utils.OM.writerWithDefaultPrettyPrinter().writeValueAsString(Utils.OM.readTree(openvex)) + "\n",
				StandardCharsets.UTF_8);
	}
}
