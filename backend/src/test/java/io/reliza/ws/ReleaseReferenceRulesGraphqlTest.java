/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import graphql.ExecutionResult;
import graphql.GraphQLError;
import io.reliza.model.RearmIdentifierType;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.service.ReleaseReferenceService;

/**
 * Release references, the rules of a create (TPF-306, design 3.6; tests T-2038 to T-2043): one refusal per reason,
 * the identifier rule, one live link per key under a race, the replace, and the limits. TPF-352 (T-4505, T-4509):
 * the four reasons of a source branch with their sentences, the sentences a branch input gets for DUPLICATE and
 * REPLACES_MISMATCH, and the replace of a branch link.
 */
class ReleaseReferenceRulesGraphqlTest extends ReleaseReferenceTestBase {

	/** Refused for {@code expected}, and nothing is written in the organization. */
	private GraphQLError refused(UUID org, Map<String, Object> in, String expected) {
		int before = rowsOfOrg(org);
		ExecutionResult r = create(in);
		assertEquals(expected, reason(r), in.toString());
		assertEquals(before, rowsOfOrg(org), "a refusal writes nothing: " + in);
		return refusal(r);
	}

	@Test
	void t2038_oneRefusalPerReason() throws Exception {
		World w = world();
		UUID d2 = release(w.org(), w.d(), "2.0.0");
		UUID dArchived = documentComponent(w.org(), RearmIdentifierType.SPECIFICATION);
		UUID dArchived1 = release(w.org(), dArchived, "1.0.0");
		UUID pArchived = product(w.org());
		UUID pArchived1 = release(w.org(), pArchived, "1.0.0");
		UUID plain = plainComponent(w.org());
		UUID plain1 = release(w.org(), plain, "1.0.0");
		UUID compliance = documentComponent(w.org(), RearmIdentifierType.COMPLIANCE_DOCUMENT);
		UUID compliance1 = release(w.org(), compliance, "1.0.0");
		UUID q = product(w.org());
		UUID q1 = release(w.org(), q, "1.0.0");
		World other = world();
		Map<UUID, PermissionType> grants = new HashMap<>();
		for (UUID c : List.of(w.d(), w.p(), dArchived, pArchived, plain, compliance, q)) {
			grants.put(c, PermissionType.READ_WRITE);
		}
		UserData u = user(w.org(), grants);
		componentService.archiveComponent(dArchived, WU);
		componentService.archiveComponent(pArchived, WU);
		signInAs(u);

		Map<String, Object> p100 = pin(w.d1(), "DESCRIBES", w.p(), w.p100());
		refused(w.org(), with(p100, "targetRange", "vers:semver/>=1.0.0"), "TARGET_REQUIRED");
		Map<String, Object> neither = new HashMap<>(p100);
		neither.remove("targetRelease");
		refused(w.org(), neither, "TARGET_REQUIRED");
		refused(w.org(), with(neither, "targetRange", "   "), "TARGET_REQUIRED");

		refused(w.org(), with(range(w.d1(), w.p(), "vers:semver/>=1.0.0"), "type", "DERIVED_FROM"), "RANGE_NOT_ALLOWED");

		refused(w.org(), with(p100, "note", "n".repeat(ReleaseReferenceService.MAX_NOTE_LENGTH + 1)), "NOTE_TOO_LONG");
		Map<String, Object> noted = data(create(with(p100, "note", "n".repeat(ReleaseReferenceService.MAX_NOTE_LENGTH))),
				"createReleaseReference");
		assertEquals(ReleaseReferenceService.MAX_NOTE_LENGTH, ((String) noted.get("note")).length());

		refused(w.org(), pin(dArchived1, "DESCRIBES", w.p(), w.p150()), "COMPONENT_ARCHIVED");
		refused(w.org(), pin(w.d1(), "DESCRIBES", pArchived, pArchived1), "COMPONENT_ARCHIVED");

		refused(w.org(), pin(plain1, "DESCRIBES", w.p(), w.p100()), "SOURCE_NOT_A_DOCUMENT");
		data(create(pin(compliance1, "DESCRIBES", w.p(), w.p100())), "createReleaseReference");
		data(create(pin(w.d1(), "DESCRIBES", w.p(), w.p150())), "createReleaseReference");

		refused(w.org(), pin(w.d1(), "DESCRIBES", w.d(), d2), "SAME_COMPONENT");

		String text = refused(w.org(), pin(w.d1(), "DESCRIBES", w.p(), q1), "TARGET_RELEASE_NOT_OF_COMPONENT")
				.getMessage();
		assertEquals(text, refused(w.org(), pin(w.d1(), "DESCRIBES", w.p(), UUID.randomUUID()),
				"TARGET_RELEASE_NOT_OF_COMPONENT").getMessage());
		assertEquals(text, refused(w.org(), pin(w.d1(), "DESCRIBES", w.p(), other.p100()),
				"TARGET_RELEASE_NOT_OF_COMPONENT").getMessage());

		refused(w.org(), pin(w.d1(), "DERIVED_FROM", w.d(), w.d1()), "SAME_RELEASE");

		Map<String, String> invalid = Map.of(
				"vers:generic/>=1.0", "OTHER_SCHEME",
				"vers:semver/<2.0.0|>=1.0.0", "NOT_CANONICAL",
				"vers:semver/>=1.0.0|!=1.5.0|<2.0.0", "NOT_EQUAL_CONSTRAINT",
				"vers:semver/>=1.0.0|<2.0.0-" + "a".repeat(1100), "TOO_LONG");
		for (Map.Entry<String, String> e : invalid.entrySet()) {
			GraphQLError err = refused(w.org(), range(w.d1(), w.p(), e.getKey()), "RANGE_INVALID");
			assertEquals(e.getValue(), err.getExtensions().get("detail"), e.getKey());
			assertTrue(err.getMessage().contains("vers:semver/"), err.getMessage());
		}
	}

	@Test
	void t2039_derivedFromNeedsNoDocumentIdentifier() throws Exception {
		World w = world();
		UUID plain = plainComponent(w.org());
		UUID plain1 = release(w.org(), plain, "1.0.0");
		signInAs(user(w.org(), Map.of(plain, PermissionType.READ_WRITE, w.p(), PermissionType.READ_WRITE)));
		Map<String, Object> link = data(create(pin(plain1, "DERIVED_FROM", w.p(), w.p100())), "createReleaseReference");
		assertEquals("DERIVED_FROM", link.get("type"));
		assertEquals(1, rowsOfOrg(w.org()));
	}

	@Test
	void t2040_oneLiveLinkPerKey() throws Exception {
		World w = world();
		signInAs(w.w());
		UUID first = uuidOf(data(create(pin(w.d1(), "DESCRIBES", w.p(), w.p100())), "createReleaseReference"));
		assertEquals("DUPLICATE", reason(create(pin(w.d1(), "DESCRIBES", w.p(), w.p100()))));
		UUID rangeLink = uuidOf(data(create(range(w.d1(), w.p(), "vers:semver/>=1.0.0")), "createReleaseReference"));
		assertEquals("DUPLICATE", reason(create(range(w.d1(), w.p(), "vers:semver/>=1.0.0|<2.0.0"))),
				"one live range per source, type and target component, whatever the text");
		data(create(pin(w.d1(), "DESCRIBES", w.p(), w.p150())), "createReleaseReference");
		assertEquals(3, rowsOfOrg(w.org()), "a pin and a range on P, and two pins on two releases of P");

		data(archive(first), "archiveReleaseReference");
		data(archive(rangeLink), "archiveReleaseReference");
		data(create(pin(w.d1(), "DESCRIBES", w.p(), w.p100())), "createReleaseReference");
		data(create(range(w.d1(), w.p(), "vers:semver/>=1.0.0|<2.0.0")), "createReleaseReference");
		assertEquals(5, rowsOfOrg(w.org()));
	}

	@Test
	void t2041_twoCreatesOfOnePinReleasedTogetherLeaveOneLiveRow() throws Exception {
		World w = world();
		signInAs(w.w());
		for (int i = 0; i < 20; i++) {
			UUID target = release(w.org(), w.p(), "3.0." + i);
			Map<String, Object> in = pin(w.d1(), "DESCRIBES", w.p(), target);
			List<ExecutionResult> rs = concurrently(w.w(), in);
			int ok = 0;
			for (ExecutionResult r : rs) {
				if (r.getErrors().isEmpty()) {
					ok++;
				} else {
					assertEquals("DUPLICATE", reason(r), "repetition " + i);
				}
			}
			assertEquals(1, ok, "repetition " + i + ": " + rs.get(0).getErrors() + " / " + rs.get(1).getErrors());
			assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM rearm.release_references"
					+ " WHERE record_data->>'targetRelease' = ? AND record_data->>'status' = 'ACTIVE'", Integer.class,
					target.toString()));
		}
	}

	private List<ExecutionResult> concurrently(UserData u, Map<String, Object> in) throws Exception {
		doReturn(Optional.of(u)).when(userService).getUserDataByAuth(any());
		CountDownLatch ready = new CountDownLatch(2);
		CountDownLatch go = new CountDownLatch(1);
		ExecutorService pool = Executors.newFixedThreadPool(2);
		try {
			List<Future<ExecutionResult>> futures = new ArrayList<>();
			for (int i = 0; i < 2; i++) {
				futures.add(pool.submit(() -> {
					Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject("tpf-306-test").build();
					SecurityContext ctx = SecurityContextHolder.createEmptyContext();
					ctx.setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
					SecurityContextHolder.setContext(ctx);
					try {
						ready.countDown();
						go.await();
						return create(in);
					} finally {
						SecurityContextHolder.clearContext();
					}
				}));
			}
			assertTrue(ready.await(10, TimeUnit.SECONDS));
			go.countDown();
			List<ExecutionResult> out = new ArrayList<>();
			for (Future<ExecutionResult> f : futures) out.add(f.get(30, TimeUnit.SECONDS));
			return out;
		} finally {
			pool.shutdownNow();
		}
	}

	@Test
	void t2042_replace() throws Exception {
		World w = world();
		UUID q = product(w.org());
		UUID d2 = release(w.org(), w.d(), "2.0.0");
		UserData u = user(w.org(), Map.of(w.d(), PermissionType.READ_WRITE, w.p(), PermissionType.READ_WRITE,
				q, PermissionType.READ_WRITE));
		signInAs(u);
		UUID old = uuidOf(data(create(range(w.d1(), w.p(), "vers:semver/>=1.0.0")), "createReleaseReference"));
		Map<String, Object> replacing = with(range(w.d1(), w.p(), "vers:semver/>=1.0.0|<2.0.0"), "replaces",
				old.toString());
		UUID fresh = uuidOf(data(create(replacing), "createReleaseReference"));
		assertEquals("ARCHIVED", status(old));
		assertEquals("ACTIVE", status(fresh));

		refused(w.org(), with(range(w.d1(), w.p(), "vers:semver/>=1.0.0|!=1.5.0"), "replaces", fresh.toString()),
				"RANGE_INVALID");
		assertEquals("ACTIVE", status(fresh));
		assertEquals(0, revision(fresh));

		UUID ofOtherSource = uuidOf(data(create(range(d2, w.p(), "vers:semver/>=1.0.0")), "createReleaseReference"));
		UUID ofOtherType = uuidOf(data(create(pin(w.d1(), "DERIVED_FROM", w.p(), w.p100())), "createReleaseReference"));
		UUID ofOtherTarget = uuidOf(data(create(range(w.d1(), q, "vers:semver/>=1.0.0")), "createReleaseReference"));
		World other = world();
		// all of it but the organization matches; a pin, since the live range of d1 on P holds the range key
		UUID ofOtherOrg = insert(other.org(), "DESCRIBES", "ACTIVE", w.d1(), w.d(), w.p(), UUID.randomUUID(), null);
		String text = null;
		for (UUID replaced : List.of(ofOtherSource, ofOtherType, ofOtherTarget, old, ofOtherOrg, UUID.randomUUID())) {
			Map<String, Object> in = with(range(w.d1(), w.p(), "vers:semver/>=1.5.0"), "replaces", replaced.toString());
			String message = refused(w.org(), in, "REPLACES_MISMATCH").getMessage();
			if (null == text) text = message;
			assertEquals(text, message, "one text for every mismatch");
		}
		for (UUID live : List.of(fresh, ofOtherSource, ofOtherType, ofOtherTarget, ofOtherOrg)) {
			assertEquals("ACTIVE", status(live));
			assertEquals(0, revision(live));
		}
		assertEquals("ARCHIVED", status(old));
		assertEquals(1, revision(old));
	}

	private static final String RELEASE_DUPLICATE = "A live link of this source release, type and target already exists.";
	private static final String BRANCH_DUPLICATE =
			"A live link of this source branch or feature set, type and target already exists.";
	private static final String RELEASE_MISMATCH =
			"The link to replace is not a live link of this source release, type and target component.";
	private static final String BRANCH_MISMATCH =
			"The link to replace is not a live link of this source branch or feature set, type and target component.";

	/** Refused for {@code expected} with the typed code and exactly {@code sentence}; nothing is written. */
	private void refusedWith(UUID org, Map<String, Object> in, String expected, String sentence) {
		GraphQLError e = refused(org, in, expected);
		assertEquals("RELEASE_REFERENCE_REFUSED", e.getExtensions().get("code"), in.toString());
		assertEquals(sentence, e.getMessage(), in.toString());
	}

	@Test
	void t4505_theReasonsOfABranchSourceAndTheSentencesOfABranchInput() throws Exception {
		World w = world();
		UUID base = baseBranch(w.d());
		UUID archivedFeature = featureBranch(w.d());
		branchService.archiveBranch(archivedFeature, WU);
		signInAs(w.w());

		refusedWith(w.org(), with(pin(w.d1(), "DESCRIBES", w.p(), w.p100()), "sourceBranch", base.toString()),
				"SOURCE_REQUIRED", "Give exactly one of a source release and a source branch or feature set.");
		refusedWith(w.org(), with(branchPin(base, w.p(), w.p100()), "type", "DERIVED_FROM"), "BRANCH_SOURCE_NOT_ALLOWED",
				"A DERIVED_FROM link starts at one release; a source branch or feature set is for DESCRIBES links only.");
		refusedWith(w.org(), with(pin(w.d1(), "DESCRIBES", w.p(), w.p100()), "minLifecycle", "ASSEMBLED"),
				"LIFECYCLE_NOT_ALLOWED", "A lifecycle is chosen only for a link that starts at a branch or feature set.");
		refusedWith(w.org(), branchPin(archivedFeature, w.p(), w.p100()), "BRANCH_ARCHIVED",
				"A link cannot be made from an archived branch or feature set.");

		// DUPLICATE and REPLACES_MISMATCH: the sentence follows the kind of the input
		UUID releasePin = uuidOf(data(create(pin(w.d1(), "DESCRIBES", w.p(), w.p100())), "createReleaseReference"));
		UUID branchLink = uuidOf(data(create(branchPin(base, w.p(), w.p100())), "createReleaseReference"));
		refusedWith(w.org(), pin(w.d1(), "DESCRIBES", w.p(), w.p100()), "DUPLICATE", RELEASE_DUPLICATE);
		refusedWith(w.org(), with(branchPin(base, w.p(), w.p100()), "minLifecycle", "DRAFT"), "DUPLICATE",
				BRANCH_DUPLICATE);
		refusedWith(w.org(), with(pin(w.d1(), "DESCRIBES", w.p(), w.p150()), "replaces", UUID.randomUUID().toString()),
				"REPLACES_MISMATCH", RELEASE_MISMATCH);
		refusedWith(w.org(), with(branchPin(base, w.p(), w.p150()), "replaces", UUID.randomUUID().toString()),
				"REPLACES_MISMATCH", BRANCH_MISMATCH);
		assertEquals("ACTIVE", status(releasePin));
		assertEquals("ACTIVE", status(branchLink));
	}

	@Test
	void t4509_aBranchLinkIsReplacedOnlyByALinkOfItsOwnBranchTypeAndTargetComponent() throws Exception {
		World w = world();
		UUID base = baseBranch(w.d());
		UUID feature = featureBranch(w.d());
		UUID q = product(w.org());
		UUID q1 = release(w.org(), q, "1.0.0");
		signInAs(user(w.org(), Map.of(w.d(), PermissionType.READ_WRITE, w.p(), PermissionType.READ_WRITE,
				q, PermissionType.READ_WRITE)));

		// a new range, then the same range with another lifecycle
		UUID first = uuidOf(data(create(branchRange(base, w.p(), "vers:semver/>=1.0.0")), "createReleaseReference"));
		UUID second = uuidOf(data(create(with(branchRange(base, w.p(), "vers:semver/>=1.5.0"), "replaces",
				first.toString())), "createReleaseReference"));
		Map<String, Object> third = data(create(with(with(branchRange(base, w.p(), "vers:semver/>=1.5.0"),
				"minLifecycle", "GENERAL_AVAILABILITY"), "replaces", second.toString())), "createReleaseReference");
		assertEquals("GENERAL_AVAILABILITY", third.get("minLifecycle"));
		assertEquals("vers:semver/>=1.5.0", third.get("targetRange"));
		for (UUID old : List.of(first, second)) {
			assertEquals("ARCHIVED", status(old));
			assertEquals(1, auditRows(old));
		}
		assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM rearm.release_references WHERE record_data->>'sourceBranch'"
				+ " = ? AND record_data->>'status' = 'ACTIVE' AND record_data->>'targetRange' IS NOT NULL", Integer.class,
				base.toString()));

		// a pin keeps its release and changes its lifecycle
		UUID pinned = uuidOf(data(create(branchPin(base, q, q1)), "createReleaseReference"));
		Map<String, Object> repinned = data(create(with(with(branchPin(base, q, q1), "minLifecycle", "DRAFT"), "replaces",
				pinned.toString())), "createReleaseReference");
		assertEquals("DRAFT", repinned.get("minLifecycle"));
		assertEquals("ARCHIVED", status(pinned));

		// what a branch input may not replace, and a release input may not replace a branch link
		UUID ofARelease = uuidOf(data(create(range(w.d1(), q, "vers:semver/>=1.0.0")), "createReleaseReference"));
		UUID ofOtherBranch = uuidOf(data(create(branchRange(feature, q, "vers:semver/>=1.0.0")), "createReleaseReference"));
		UUID ofOtherType = uuidOf(data(create(pin(w.d1(), "DERIVED_FROM", q, q1)), "createReleaseReference"));
		UUID ofOtherTarget = uuidOf(data(create(branchRange(base, q, "vers:semver/>=1.0.0")), "createReleaseReference"));
		UUID live = uuidOf(third);
		for (UUID replaced : List.of(ofARelease, ofOtherBranch, ofOtherType, ofOtherTarget, first, UUID.randomUUID())) {
			refusedWith(w.org(), with(branchRange(base, w.p(), "vers:semver/>=2.0.0"), "replaces", replaced.toString()),
					"REPLACES_MISMATCH", BRANCH_MISMATCH);
		}
		refusedWith(w.org(), with(range(w.d1(), w.p(), "vers:semver/>=2.0.0"), "replaces", live.toString()),
				"REPLACES_MISMATCH", RELEASE_MISMATCH);
		for (UUID kept : List.of(ofARelease, ofOtherBranch, ofOtherType, ofOtherTarget, live)) {
			assertEquals("ACTIVE", status(kept));
			assertEquals(0, revision(kept));
		}

		// a replace refused by a limit leaves the old link live: a pin replaced by a range frees none of the ten ranges
		UUID featurePin = uuidOf(data(create(branchPin(feature, w.p(), w.p100())), "createReleaseReference"));
		seedBranch(ReleaseReferenceService.MAX_LIVE_RANGES_PER_SOURCE - 1, w.org(), feature, w.d(),
				"vers:semver/>=1.0.0");
		refused(w.org(), with(branchRange(feature, w.p(), "vers:semver/>=1.0.0"), "replaces", featurePin.toString()),
				"LIMIT_REACHED");
		assertEquals("ACTIVE", status(featurePin));
		assertEquals(0, revision(featurePin));
	}

	@Test
	void t2043_limits() throws Exception {
		World w = world();
		signInAs(w.w());

		// live links of a source
		UUID kept = uuidOf(data(create(pin(w.d1(), "DESCRIBES", w.p(), w.p100())), "createReleaseReference"));
		seed(ReleaseReferenceService.MAX_LIVE_PER_SOURCE - 1, w.org(), "DESCRIBES", w.d1(), w.d(), null, null, null);
		refused(w.org(), pin(w.d1(), "DESCRIBES", w.p(), w.p150()), "LIMIT_REACHED");
		data(create(with(pin(w.d1(), "DESCRIBES", w.p(), w.p150()), "replaces", kept.toString())),
				"createReleaseReference");

		// live ranges of a source
		UUID d2 = release(w.org(), w.d(), "2.0.0");
		UUID q = product(w.org());
		UserData u = user(w.org(), Map.of(w.d(), PermissionType.READ_WRITE, w.p(), PermissionType.READ_WRITE,
				q, PermissionType.READ_WRITE));
		signInAs(u);
		UUID keptRange = uuidOf(data(create(range(d2, q, "vers:semver/>=1.0.0")), "createReleaseReference"));
		seed(ReleaseReferenceService.MAX_LIVE_RANGES_PER_SOURCE - 1, w.org(), "DESCRIBES", d2, w.d(), null, null,
				"vers:semver/>=1.0.0");
		refused(w.org(), range(d2, w.p(), "vers:semver/>=1.0.0"), "LIMIT_REACHED");
		data(create(pin(d2, "DESCRIBES", w.p(), w.p100())), "createReleaseReference");
		data(create(with(range(d2, q, "vers:semver/>=2.0.0"), "replaces", keptRange.toString())),
				"createReleaseReference");

		// live ranges of a target component
		UUID d3 = release(w.org(), w.d(), "3.0.0");
		UUID d4 = release(w.org(), w.d(), "4.0.0");
		UUID keptOfTarget = uuidOf(data(create(range(d3, w.p(), "vers:semver/>=1.0.0")), "createReleaseReference"));
		seed(ReleaseReferenceService.MAX_LIVE_RANGES_PER_TARGET_COMPONENT - 1, w.org(), "DESCRIBES", null, w.d(),
				w.p(), null, "vers:semver/>=1.0.0");
		refused(w.org(), range(d4, w.p(), "vers:semver/>=1.0.0"), "LIMIT_REACHED");
		data(create(with(range(d3, w.p(), "vers:semver/>=2.0.0"), "replaces", keptOfTarget.toString())),
				"createReleaseReference");

		// live pins of a target release
		UUID d5 = release(w.org(), w.d(), "5.0.0");
		UUID d6 = release(w.org(), w.d(), "6.0.0");
		UUID keptPin = uuidOf(data(create(pin(d5, "DESCRIBES", w.p(), w.p200())), "createReleaseReference"));
		seed(ReleaseReferenceService.MAX_LIVE_PINS_PER_TARGET_RELEASE - 1, w.org(), "DESCRIBES", null, w.d(), w.p(),
				w.p200(), null);
		refused(w.org(), pin(d6, "DESCRIBES", w.p(), w.p200()), "LIMIT_REACHED");
		data(create(with(with(pin(d5, "DESCRIBES", w.p(), w.p200()), "note", "replaced"), "replaces",
				keptPin.toString())), "createReleaseReference");
	}
}
