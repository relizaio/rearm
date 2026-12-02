/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import graphql.ExecutionResult;
import graphql.GraphQLError;
import io.reliza.common.CommonVariables.Removable;
import io.reliza.common.CommonVariables.TagRecord;
import io.reliza.model.Branch;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.ParentRelease;
import io.reliza.model.ReleaseData;
import io.reliza.model.User;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.model.dto.CreateComponentDto;
import io.reliza.model.dto.ReleaseDto;

/**
 * SAFE-27: the reads the release page fires without a click, per reader scope. A holder of a
 * RELEASE-scope (or COMPONENT-scope) grant without an organization-wide grant gets an answer for
 * every read the page needs on its release, and is still refused the organization's release tag
 * keys, which only an organization-wide grant of ESSENTIAL_READ or more clears. A holder of another
 * release is refused every read. Nothing here changes a check: the class pins today's outcomes so a
 * later widening or narrowing shows up red.
 */
class ReleasePageScopeReadsTest extends SafetyContextDataFetcherTestBase {

	private static final List<PermissionFunction> FAR = List.of(PermissionFunction.RESOURCE,
		PermissionFunction.FINDING_ANALYSIS_READ);
	private static final String NOT_AUTHORIZED = "Not authorized";

	/** P6: the type detect of the release page. */
	private static final String TYPE_DETECT = "query($r: ID!) { release(releaseUuid: $r) "
		+ "{ uuid componentDetails { uuid type } } }";
	private static final String RELEASE_FIELDS = "uuid org tags { key value } "
		+ "componentDetails { uuid type vcsRepositoryDetails { uuid } agentBoard { uuid } } "
		+ "syntheticArtifactDetails { uuid } regulatoryPackageKinds effectiveLicense { expression url level }";
	/** P7 to P9: the release document and the Release fields its loaders read. */
	private static final String RELEASE_DOC = "query($r: ID!, $o: ID) { release(releaseUuid: $r, orgUuid: $o) { "
		+ RELEASE_FIELDS + " } }";
	/** P9: the TEA publication view. */
	private static final String TEA_VIEW = "query($r: ID!) { releaseTeaPublicationView(release: $r) "
		+ "{ release canPublish } }";
	/** P15: the Safety Context tab's release view. */
	private static final String SAFETY_VIEW = "query($o: ID!, $r: ID!) { getSafetyContextReleaseView(org: $o, "
		+ "release: $r) { release productView } }";
	/** P16: the Safety Context tab's proposals. */
	private static final String SAFETY_PROPOSALS = "query($o: ID!, $r: ID!) { "
		+ "getSafetyContextProposalsByRelease(org: $o, release: $r) { uuid } }";
	/** P10: the organization's release tag keys. */
	private static final String TAG_KEYS = "query($o: ID!) { releaseTagKeys(orgUuid: $o) }";

	private enum PageRead { TYPE_DETECT, RELEASE_DOC, TEA_VIEW, SAFETY_VIEW, SAFETY_PROPOSALS }

	private ExecutionResult read(UserData u, PageRead pageRead, UUID release) {
		String o = org.getUuid().toString();
		String r = release.toString();
		return switch (pageRead) {
			case TYPE_DETECT -> as(u, TYPE_DETECT, Map.of("r", r));
			case RELEASE_DOC -> as(u, RELEASE_DOC, Map.of("r", r, "o", o));
			case TEA_VIEW -> as(u, TEA_VIEW, Map.of("r", r));
			case SAFETY_VIEW -> as(u, SAFETY_VIEW, Map.of("o", o, "r", r));
			case SAFETY_PROPOSALS -> as(u, SAFETY_PROPOSALS, Map.of("o", o, "r", r));
		};
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> data(ExecutionResult r) {
		return (Map<String, Object>) r.getData();
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> field(ExecutionResult r, String name) {
		return (Map<String, Object>) data(r).get(name);
	}

	private UserData holder(PermissionType orgType, List<PermissionFunction> orgFunctions,
			PermissionScope scope, UUID object, PermissionType type) throws Exception {
		User u = member();
		if (orgType != null) {
			userService.setUserPermission(u.getUuid(), org.getUuid(), PermissionScope.ORGANIZATION, org.getUuid(),
				orgType, orgFunctions, null, WU);
		}
		if (scope != null) {
			userService.setUserPermission(u.getUuid(), org.getUuid(), scope, object, type, FAR, null, WU);
		}
		return reload(u);
	}

	/** H1: an explicit ORGANIZATION NONE grant plus RELEASE READ_ONLY RESOURCE and FAR on r2 (SAFE-25 (c)). */
	private UserData h1() throws Exception {
		return holder(PermissionType.NONE, List.of(), PermissionScope.RELEASE, r2, PermissionType.READ_ONLY);
	}

	/** H1b: H1's RELEASE grant, no ORGANIZATION grant. */
	private UserData h1b() throws Exception {
		return holder(null, null, PermissionScope.RELEASE, r2, PermissionType.READ_ONLY);
	}

	/** H2: ORGANIZATION ESSENTIAL_READ plus H1's RELEASE grant. */
	private UserData h2() throws Exception {
		return holder(PermissionType.ESSENTIAL_READ, List.of(PermissionFunction.RESOURCE), PermissionScope.RELEASE, r2,
			PermissionType.READ_ONLY);
	}

	/** H3: no ORGANIZATION grant, COMPONENT READ_WRITE RESOURCE and FAR on the component (a writer). */
	private UserData h3() throws Exception {
		return holder(null, null, PermissionScope.COMPONENT, component, PermissionType.READ_WRITE);
	}

	/** H4: no ORGANIZATION grant, RELEASE READ_ONLY RESOURCE and FAR on r1 only. */
	private UserData h4() throws Exception {
		return holder(null, null, PermissionScope.RELEASE, r1, PermissionType.READ_ONLY);
	}

	/** H5: ORGANIZATION READ_ONLY with RESOURCE and FAR. */
	private UserData h5() throws Exception {
		return holder(PermissionType.READ_ONLY, FAR, null, null, null);
	}

	private void assertReadsAnswer(UserData u, UUID release, String who) {
		for (PageRead pageRead : PageRead.values()) {
			ExecutionResult r = read(u, pageRead, release);
			assertTrue(r.getErrors().isEmpty(), who + " " + pageRead + ": " + r.getErrors());
			switch (pageRead) {
				case TYPE_DETECT, RELEASE_DOC ->
					assertEquals(release.toString(), field(r, "release").get("uuid"), who + " " + pageRead);
				case TEA_VIEW -> assertEquals(release.toString(), field(r, "releaseTeaPublicationView").get("release"),
					who + " " + pageRead);
				case SAFETY_VIEW -> assertEquals(release.toString(),
					field(r, "getSafetyContextReleaseView").get("release"), who + " " + pageRead);
				case SAFETY_PROPOSALS -> assertNotNull(data(r).get("getSafetyContextProposalsByRelease"),
					who + " " + pageRead);
			}
		}
	}

	/**
	 * Exactly one "Not authorized" error and no data for the field. A non-null field
	 * (releaseTeaPublicationView) also carries graphql-java's null-bubbling error; nothing else may.
	 */
	private void assertNotAuthorized(ExecutionResult r, String fieldName, String who) {
		List<GraphQLError> errors = r.getErrors();
		assertEquals(1, errors.stream().filter(e -> NOT_AUTHORIZED.equals(e.getMessage())).count(),
			who + " " + fieldName + ": " + errors);
		assertTrue(errors.stream().allMatch(e -> NOT_AUTHORIZED.equals(e.getMessage())
			|| String.valueOf(e.getMessage()).contains("was declared as a non null type")), who + " " + fieldName + ": " + errors);
		assertTrue(data(r) == null || data(r).get(fieldName) == null, who + " " + fieldName + ": " + data(r));
	}

	/** A release of the fixture component carrying a fresh tag key, so b3 owns its data in the shared org. */
	private String tagR1() throws Exception {
		String key = "safe27-key-" + UUID.randomUUID();
		ossReleaseService.updateRelease(ReleaseDto.builder().uuid(r1)
			.tags(List.of(new TagRecord(key, "v", Removable.YES))).build(), WU);
		return key;
	}

	@Test
	void b1_releaseScopeReadersGetEveryPageReadOfTheirRelease() throws Exception {
		assertReadsAnswer(h1(), r2, "H1");
		assertReadsAnswer(h1b(), r2, "H1b");
		// F-3: H3's COMPONENT grant reads r2, so b2's refusal of H3 is about the ORGANIZATION scope.
		assertReadsAnswer(h3(), r2, "H3");
	}

	@Test
	void b2_objectScopedHoldersAreRefusedTheOrgTagKeys() throws Exception {
		tagR1();
		Map<String, UserData> holders = new LinkedHashMap<>();
		holders.put("H1", h1());
		holders.put("H1b", h1b());
		holders.put("H3", h3());
		for (Map.Entry<String, UserData> h : holders.entrySet()) {
			ExecutionResult r = as(h.getValue(), TAG_KEYS, Map.of("o", org.getUuid().toString()));
			assertEquals(1, r.getErrors().size(), h.getKey() + ": " + r.getErrors());
			assertNotAuthorized(r, "releaseTagKeys", h.getKey());
		}
	}

	@Test
	@SuppressWarnings("unchecked")
	void b3_orgWideReadersGetTheOrgTagKeys() throws Exception {
		String key = tagR1();
		Map<String, UserData> holders = new LinkedHashMap<>();
		holders.put("H2", h2());
		holders.put("H5", h5());
		for (Map.Entry<String, UserData> h : holders.entrySet()) {
			ExecutionResult r = as(h.getValue(), TAG_KEYS, Map.of("o", org.getUuid().toString()));
			assertTrue(r.getErrors().isEmpty(), h.getKey() + ": " + r.getErrors());
			List<String> keys = (List<String>) data(r).get("releaseTagKeys");
			assertNotNull(keys, h.getKey());
			assertTrue(keys.contains(key), h.getKey() + ": " + keys);
		}
	}

	@Test
	void b4_holderOfAnotherReleaseIsRefusedEveryPageRead() throws Exception {
		UserData u = h4();
		// Precondition: H4's grant is live, it reads r1.
		assertTrue(read(u, PageRead.TYPE_DETECT, r1).getErrors().isEmpty(), "H4 reads r1");
		for (PageRead pageRead : PageRead.values()) {
			ExecutionResult r = read(u, pageRead, r2);
			String fieldName = switch (pageRead) {
				case TYPE_DETECT, RELEASE_DOC -> "release";
				case TEA_VIEW -> "releaseTeaPublicationView";
				case SAFETY_VIEW -> "getSafetyContextReleaseView";
				case SAFETY_PROPOSALS -> "getSafetyContextProposalsByRelease";
			};
			assertNotAuthorized(r, fieldName, "H4 " + pageRead);
		}
	}

	@Test
	@SuppressWarnings("unchecked")
	void b5_holderOfAProductReleaseGetsTheProductDocument() throws Exception {
		UUID product = componentService.createComponent(CreateComponentDto.builder()
			.organization(org.getUuid()).name("safe27-product-" + UUID.randomUUID()).type(ComponentType.PRODUCT)
			.versionSchema("semver").featureBranchVersioning("Branch.Micro").build(), WU).getUuid();
		Branch main = branchService.findBranchByName(product, "main", true, WU).orElseThrow();
		List<ParentRelease> parents = new ArrayList<>();
		parents.add(ParentRelease.minimalParentReleaseFactory(r2, null));
		UUID p = ossReleaseService.createRelease(ReleaseDto.builder().component(product).branch(main.getUuid())
			.org(org.getUuid()).status(ReleaseData.ReleaseStatus.ACTIVE).lifecycle(ReleaseData.ReleaseLifecycle.DRAFT)
			.version("1.0.0").parentReleases(parents).build(), WU).getUuid();
		UserData u = holder(null, null, PermissionScope.RELEASE, p, PermissionType.READ_ONLY);

		ExecutionResult r = as(u, "query($r: ID!, $o: ID) { release(releaseUuid: $r, orgUuid: $o) { " + RELEASE_FIELDS
			+ " parentReleases { release } } }", Map.of("r", p.toString(), "o", org.getUuid().toString()));
		assertTrue(r.getErrors().isEmpty(), r.getErrors().toString());
		Map<String, Object> rel = field(r, "release");
		assertEquals(p.toString(), rel.get("uuid"));
		List<Map<String, Object>> parentRows = (List<Map<String, Object>>) rel.get("parentReleases");
		assertEquals(r2.toString(), parentRows.get(0).get("release"));
	}
}
