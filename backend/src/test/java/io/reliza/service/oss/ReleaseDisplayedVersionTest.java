/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service.oss;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import io.reliza.exceptions.RelizaException;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.Organization;
import io.reliza.model.Release;
import io.reliza.model.ReleaseData;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.ReleaseData.ReleaseStatus;
import io.reliza.model.ReleaseData.ReleaseUpdateAction;
import io.reliza.model.ReleaseData.ReleaseUpdateScope;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.CreateComponentDto;
import io.reliza.model.dto.ReleaseDto;
import io.reliza.repositories.ReleaseRepository;
import io.reliza.service.BranchService;
import io.reliza.service.ComponentService;
import io.reliza.service.SharedReleaseService;
import io.reliza.ws.App;
import io.reliza.ws.oss.TestInitializer;

/**
 * FDAW-74 row 5 (3.2, REQ-87, REQ-90, REQ-109): the displayed version on the update and create paths, its
 * events, the stored record and {@code validateReleaseData}, on the rig of {@link ReleaseNarrativeOverrideTest}.
 */
@SpringBootTest(classes = {App.class})
class ReleaseDisplayedVersionTest {

	@Autowired private ComponentService componentService;
	@Autowired private BranchService branchService;
	@Autowired private OssReleaseService ossReleaseService;
	@Autowired private SharedReleaseService sharedReleaseService;
	@Autowired private ReleaseRepository releaseRepository;
	@Autowired private TestInitializer testInitializer;

	private static final WhoUpdated WU = WhoUpdated.getTestWhoUpdated();

	static final String V1 = "GV-2.4.1 (Build 118)";
	static final String V2 = "GV-2.4.2";
	static final String SP = "R&D <b>\"5\"</b> =1+1, 'x'; \u00fc";
	static final String CRED = "fw https://u:p@h.example/x";
	static final String TOK = "fw https://h.example/x?token=abc";
	static final String URL = "GV-2.4.1 (https://h.example/fw)";
	static final String MAX = "9".repeat(128);
	static final String OVER = "9".repeat(129);
	static final String TOO_LONG = "The displayed version is longer than 128 characters";
	static final String BAD_CHARACTER = "The displayed version contains a character that is not allowed: "
			+ "line breaks, tabs, control and formatting characters are not accepted";
	static final String NOT_NORMALIZED = "The displayed version is stored empty or with surrounding spaces";
	static final String CREDENTIAL = "The displayed version holds a URL with a user name and password, or a "
			+ "token or signature in its query: enter the version without it";

	private record Branch(UUID component, UUID branch) {}

	private record Ev(ReleaseUpdateAction rua, String oldValue, String newValue) {}

	private Branch branch(UUID org) throws RelizaException {
		String slug = "it-displayed-" + UUID.randomUUID().toString().substring(0, 8);
		UUID componentUuid = componentService.createComponent(CreateComponentDto.builder()
				.organization(org)
				.name(slug)
				.type(ComponentType.COMPONENT)
				.versionSchema("semver")
				.featureBranchVersioning("Branch.Micro")
				.build(), WU).getUuid();
		return new Branch(componentUuid, branchService.findBranchByName(componentUuid, "main", true, WU).get().getUuid());
	}

	private UUID create(UUID org, Branch b, String version, String displayedVersion) throws RelizaException {
		return ossReleaseService.createRelease(ReleaseDto.builder()
				.component(b.component())
				.branch(b.branch())
				.org(org)
				.status(ReleaseStatus.ACTIVE)
				.lifecycle(ReleaseLifecycle.ASSEMBLED)
				.version(version)
				.displayedVersion(displayedVersion)
				.build(), WU).getUuid();
	}

	private ReleaseData current(UUID releaseUuid) {
		return sharedReleaseService.getReleaseData(releaseUuid).orElseThrow();
	}

	private List<Ev> events(UUID releaseUuid) {
		return current(releaseUuid).getUpdateEvents().stream()
				.filter(ue -> ue.rus() == ReleaseUpdateScope.DISPLAYED_VERSION)
				.map(ue -> new Ev(ue.rua(), ue.oldValue(), ue.newValue())).toList();
	}

	private void set(UUID releaseUuid, String value) throws RelizaException {
		ossReleaseService.updateRelease(ReleaseDto.builder().uuid(releaseUuid).displayedVersion(value).build(), WU);
	}

	private String refusedUpdate(UUID releaseUuid, String value) {
		return assertThrows(RelizaException.class, () -> set(releaseUuid, value), value).getMessage();
	}

	private void assertNoEmptyStored(UUID releaseUuid) {
		Release r = releaseRepository.findById(releaseUuid).orElseThrow();
		Object stored = r.getRecordData().get("displayedVersion");
		assertFalse("".equals(stored), "an empty string is never stored");
	}

	private boolean versionExists(UUID branch, String version) {
		return sharedReleaseService.listReleaseDataOfBranch(branch).stream()
				.anyMatch(rd -> version.equals(rd.getVersion()));
	}

	@Test
	void theUpdateSequenceStoresNormalizesRefusesAndRecords() throws RelizaException {
		Organization org = testInitializer.obtainOrganization();
		UUID release = create(org.getUuid(), branch(org.getUuid()), "1.0.0", null);
		assertNull(current(release).getDisplayedVersion());
		assertEquals(List.of(), events(release));

		set(release, V1);
		assertEquals(V1, current(release).getDisplayedVersion());
		assertEquals(List.of(new Ev(ReleaseUpdateAction.ADDED, null, V1)), events(release));
		assertNoEmptyStored(release);

		set(release, V1);
		ossReleaseService.updateRelease(ReleaseDto.builder().uuid(release).notes("only notes").build(), WU);
		assertEquals(V1, current(release).getDisplayedVersion());
		assertEquals(1, events(release).size());

		set(release, "  GV-2.4.2 ");
		assertEquals(V2, current(release).getDisplayedVersion());
		List<Ev> two = List.of(new Ev(ReleaseUpdateAction.ADDED, null, V1), new Ev(ReleaseUpdateAction.CHANGED, V1, V2));
		assertEquals(two, events(release));

		assertEquals(TOO_LONG, refusedUpdate(release, OVER));
		assertEquals(V2, current(release).getDisplayedVersion());
		assertEquals(two, events(release));

		assertEquals(BAD_CHARACTER, refusedUpdate(release, "GV\n2"));
		assertEquals(V2, current(release).getDisplayedVersion());
		assertEquals(two, events(release));

		for (String credential : List.of(CRED, TOK)) {
			assertEquals(CREDENTIAL, refusedUpdate(release, credential));
			assertEquals(V2, current(release).getDisplayedVersion());
			assertEquals(two, events(release));
			assertTrue(events(release).stream().noneMatch(e -> Objects.toString(e.oldValue(), "").contains("h.example")
					|| Objects.toString(e.newValue(), "").contains("h.example")));
		}

		set(release, URL);
		assertEquals(URL, current(release).getDisplayedVersion());
		assertEquals(new Ev(ReleaseUpdateAction.CHANGED, V2, URL), events(release).get(2));
		set(release, V2);
		assertEquals(V2, current(release).getDisplayedVersion());
		assertEquals(new Ev(ReleaseUpdateAction.CHANGED, URL, V2), events(release).get(3));

		set(release, "");
		assertNull(current(release).getDisplayedVersion());
		assertEquals(5, events(release).size());
		assertEquals(new Ev(ReleaseUpdateAction.REMOVED, V2, null), events(release).get(4));
		assertNoEmptyStored(release);

		set(release, "   ");
		assertNull(current(release).getDisplayedVersion());
		assertEquals(5, events(release).size());
		assertNoEmptyStored(release);

		set(release, MAX);
		assertEquals(MAX, current(release).getDisplayedVersion());
		set(release, SP);
		assertEquals(SP, current(release).getDisplayedVersion());
		assertNoEmptyStored(release);
	}

	@Test
	void theCreatePathNormalizesAndRefusesBeforeWriting() throws RelizaException {
		Organization org = testInitializer.obtainOrganization();
		Branch b = branch(org.getUuid());
		UUID created = create(org.getUuid(), b, "1.0.0", " GV-2.4.2 ");
		assertEquals(V2, current(created).getDisplayedVersion());
		assertEquals(List.of(), events(created));

		UUID blank = create(org.getUuid(), b, "1.0.1", "   ");
		assertNull(current(blank).getDisplayedVersion());
		assertNoEmptyStored(blank);

		RelizaException tooLong = assertThrows(RelizaException.class, () -> create(org.getUuid(), b, "1.0.2", OVER));
		assertEquals(TOO_LONG, tooLong.getMessage());
		assertFalse(versionExists(b.branch(), "1.0.2"));

		RelizaException credential = assertThrows(RelizaException.class, () -> create(org.getUuid(), b, "1.0.3", CRED));
		assertEquals(CREDENTIAL, credential.getMessage());
		assertFalse(versionExists(b.branch(), "1.0.3"));
		// the control: the versions created above exist by the same read
		assertTrue(versionExists(b.branch(), "1.0.0"));
	}

	@Test
	void validateReleaseDataHoldsEveryWriterToTheRule() throws RelizaException {
		Organization org = testInitializer.obtainOrganization();
		UUID release = create(org.getUuid(), branch(org.getUuid()), "1.0.0", null);
		Release r = releaseRepository.findById(release).orElseThrow();
		Map<String, String> expected = new HashMap<>();
		expected.put(OVER, "Release displayed version is invalid: " + TOO_LONG);
		expected.put(" GV", "Release displayed version is invalid: " + NOT_NORMALIZED);
		expected.put(CRED, "Release displayed version is invalid: " + CREDENTIAL);
		expected.put(V1, null);
		expected.put(URL, null);
		for (Map.Entry<String, String> e : expected.entrySet()) {
			Map<String, Object> record = new HashMap<>(r.getRecordData());
			record.put("displayedVersion", e.getKey());
			Release copy = new Release();
			copy.setUuid(r.getUuid());
			copy.setSchemaVersion(r.getSchemaVersion());
			copy.setRecordData(record);
			ReleaseData rd = ReleaseData.dataFromRecord(copy);
			List<String> errors = new ArrayList<>(ReleaseData.validateReleaseData(rd).getErrors());
			if (null == e.getValue()) {
				assertTrue(errors.isEmpty(), e.getKey() + ": " + errors);
			} else {
				assertEquals(List.of(e.getValue()), errors, e.getKey());
			}
		}
	}

	/**
	 * Round 5: a refused value in a dto that also carries the declared licence saves neither. CE's updateRelease has
	 * no FDA narrative block, so CE's copy mixes in the declared licence, which it writes before the displayed version.
	 */
	@Test
	void aMixedUpdateWithARefusedValueSavesNothing() throws RelizaException {
		Organization org = testInitializer.obtainOrganization();
		UUID release = create(org.getUuid(), branch(org.getUuid()), "2.0.0", null);
		RelizaException e = assertThrows(RelizaException.class, () -> ossReleaseService.updateRelease(
				ReleaseDto.builder().uuid(release).licenseExpression("MIT").displayedVersion(CRED).build(), WU));
		assertEquals(CREDENTIAL, e.getMessage());
		ReleaseData after = current(release);
		assertNull(after.getLicenseExpression());
		assertNull(after.getDisplayedVersion());
		assertTrue(after.getUpdateEvents().stream().noneMatch(ue -> ue.rus() == ReleaseUpdateScope.DECLARED_LICENSE
				|| ue.rus() == ReleaseUpdateScope.DISPLAYED_VERSION));

		ossReleaseService.updateRelease(
				ReleaseDto.builder().uuid(release).licenseExpression("MIT").displayedVersion(V2).build(), WU);
		assertEquals("MIT", current(release).getLicenseExpression());
		assertEquals(V2, current(release).getDisplayedVersion());
	}
}
