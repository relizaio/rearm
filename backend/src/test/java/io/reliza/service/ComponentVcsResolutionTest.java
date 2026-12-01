/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import org.apache.logging.log4j.Level;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import io.reliza.model.WhoUpdated;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.Organization;
import io.reliza.model.VcsRepository;
import io.reliza.model.dto.CreateComponentDto;
import io.reliza.service.ComponentService.ComponentResolution;
import io.reliza.service.ComponentService.ComponentResolutionStatus;
import io.reliza.service.tea.TeaLogCapture;
import io.reliza.ws.App;
import io.reliza.ws.oss.TestInitializer;

/**
 * Pins VCS-based component resolution against the duplicate-registration
 * incident (30+ components for one (vcs, repoPath), +1 per CI run):
 *
 * <ol>
 *   <li>URI-form stability: resolve and create must canonicalize identically.
 *       The resolve side used to apply less canonicalization than the create
 *       side, so the ordinary '.git' clone URL never resolved the component it
 *       had just created -- while the create side kept finding the one VCS row
 *       and minting a new component against it, silently, every build.</li>
 *   <li>Tri-state outcomes: AMBIGUOUS is data, not an exception to be caught --
 *       the create-on-missing callers used to treat every resolution failure as
 *       "not found", turning two duplicates into N.</li>
 * </ol>
 */
@ExtendWith(SpringExtension.class)
@SpringBootTest(classes = {App.class})
public class ComponentVcsResolutionTest {

	@Autowired private ComponentService componentService;
	@Autowired private VcsRepositoryService vcsRepositoryService;
	@Autowired private TestInitializer testInitializer;

	private static final String REPO_PATH = "svc/alpha";

	private record Fixture(UUID orgUuid, UUID vcsUuid, String rawGitUri, String bareUri) {}

	/** One VCS row (stored canonical), created through the same path CI creation uses. */
	private Fixture fixture() {
		Organization org = testInitializer.obtainOrganization();
		String slug = "it-dupres-" + UUID.randomUUID().toString().substring(0, 8);
		String rawGitUri = "https://github.com/it-dup/" + slug + ".git";
		VcsRepository vcs = vcsRepositoryService
				.getVcsRepositoryByUri(org.getUuid(), rawGitUri, null, null, true, WhoUpdated.getTestWhoUpdated()).get();
		return new Fixture(org.getUuid(), vcs.getUuid(), rawGitUri, "github.com/it-dup/" + slug);
	}

	private UUID createComponentOn(Fixture fx, String name) throws RelizaException {
		CreateComponentDto dto = CreateComponentDto.builder()
				.organization(fx.orgUuid())
				.name(name)
				.type(ComponentType.COMPONENT)
				.vcs(fx.vcsUuid())
				.repoPath(REPO_PATH)
				.versionSchema("semver")
				.featureBranchVersioning("Branch.Micro")
				.build();
		return componentService.createComponent(dto, WhoUpdated.getTestWhoUpdated()).getUuid();
	}

	/** Both the .git clone URL and the bare form must resolve the one component. */
	@Test
	public void gitSuffixedUriResolvesTheComponentItCreated() throws Exception {
		Fixture fx = fixture();
		UUID componentId = createComponentOn(fx, "resolves-either-form");

		for (String uriForm : new String[] { fx.rawGitUri(), fx.bareUri(), "https://" + fx.bareUri() }) {
			ComponentResolution resolution =
					componentService.resolveComponentResolutionByVcsUriAndPath(fx.orgUuid(), uriForm, REPO_PATH);
			assertEquals(ComponentResolutionStatus.FOUND, resolution.status(),
					"uri form must resolve: " + uriForm + " -> " + resolution.detail());
			assertEquals(componentId, resolution.componentId(), "wrong component for uri form " + uriForm);
		}
	}

	/** An unknown VCS is NOT_FOUND -- the only status that may legitimize creation. */
	@Test
	public void unknownVcsIsNotFoundNotError() {
		Fixture fx = fixture();
		ComponentResolution resolution = componentService.resolveComponentResolutionByVcsUriAndPath(
				fx.orgUuid(), "https://github.com/it-dup/never-created-" + UUID.randomUUID() + ".git", REPO_PATH);
		assertEquals(ComponentResolutionStatus.NOT_FOUND, resolution.status());
		assertNotNull(resolution.detail());
	}

	/** Duplicate registrations resolve AMBIGUOUS -- data, not a swallowed throw. */
	@Test
	public void duplicateRegistrationsResolveAmbiguous() throws Exception {
		Fixture fx = fixture();
		UUID first = createComponentOn(fx, "dup-a");
		UUID second = createComponentOn(fx, "dup-b");

		ComponentResolution resolution =
				componentService.resolveComponentResolutionByVcsUriAndPath(fx.orgUuid(), fx.rawGitUri(), REPO_PATH);
		assertEquals(ComponentResolutionStatus.AMBIGUOUS, resolution.status());
		assertTrue(resolution.detail().contains("Multiple components found"),
				"detail must carry the operator diagnostic: " + resolution.detail());
		assertTrue(resolution.detail().contains(first.toString()) && resolution.detail().contains(second.toString()),
				"detail must enumerate the duplicate component ids: " + resolution.detail());

		// The throwing wrapper (no-create callers: synchronizeBranch, getLatestRelease,
		// versionFeatureSet overrides) surfaces the same diagnostic as an error.
		RelizaException ex = assertThrows(RelizaException.class,
				() -> componentService.findComponentDataByVcsAndPath(fx.vcsUuid(), fx.orgUuid(), REPO_PATH));
		assertTrue(ex.getMessage().contains("Multiple components found"));
	}

	// ---------- TPF-250: the lookup logs nothing above DEBUG for a not-found ----------

	/** The captured lines that name any of {@code keys} (this test's own repository, VCS uuid or repoPath). */
	private static List<String> naming(List<String> lines, String... keys) {
		return lines.stream().filter(l -> Arrays.stream(keys).anyMatch(l::contains)).toList();
	}

	/**
	 * T-940: an unregistered repository (a) and a registered one with no component at the repoPath (b) are
	 * NOT_FOUND with today's detail, write no ERROR and no WARN, and carry the lookup's facts.
	 */
	@Test
	public void notFoundWritesNothingAboveDebugAndCarriesTheLookup() throws Exception {
		Organization org = testInitializer.obtainOrganization();
		String slug = "it-tpf250-" + UUID.randomUUID().toString().substring(0, 8);
		String unregistered = "github.com/it-dup/" + slug;
		String repoPathA = "svc/" + slug + "-a";
		try (TeaLogCapture log = TeaLogCapture.of(ComponentService.class, Level.DEBUG)) {
			ComponentResolution a = componentService.resolveComponentResolutionByVcsUriAndPath(org.getUuid(), unregistered, repoPathA);
			assertEquals(ComponentResolutionStatus.NOT_FOUND, a.status());
			assertEquals("VCS repository " + unregistered + " not found in this organization", a.detail());
			assertNotNull(a.lookup(), "a not-found carries the lookup");
			assertEquals(org.getUuid(), a.lookup().orgUuid());
			assertEquals(unregistered, a.lookup().vcsUri());
			assertEquals(repoPathA, a.lookup().repoPath());
			assertNull(a.lookup().vcsUuid(), "an unregistered repository has no VCS uuid");
			assertEquals(List.of(), naming(log.errors(), slug), "no ERROR for a not-found");
			assertEquals(List.of(), naming(log.warnings(), slug), "no WARN for a not-found");
		}

		Fixture fx = fixture();
		String repoPathB = "svc/" + slug + "-b";
		try (TeaLogCapture log = TeaLogCapture.of(ComponentService.class, Level.DEBUG)) {
			ComponentResolution b = componentService.resolveComponentResolutionByVcsUriAndPath(fx.orgUuid(), fx.bareUri(), repoPathB);
			assertEquals(ComponentResolutionStatus.NOT_FOUND, b.status());
			assertEquals("Component not found for VCS UUID '" + fx.vcsUuid() + "' and repo path '" + repoPathB + "'", b.detail());
			assertNotNull(b.lookup(), "a not-found carries the lookup");
			assertEquals(fx.orgUuid(), b.lookup().orgUuid());
			assertEquals(fx.bareUri(), b.lookup().vcsUri());
			assertEquals(repoPathB, b.lookup().repoPath());
			assertEquals(fx.vcsUuid(), b.lookup().vcsUuid());
			assertEquals(List.of(), naming(log.errors(), repoPathB, fx.vcsUuid().toString()), "no ERROR for a not-found");
			assertEquals(List.of(), naming(log.warnings(), repoPathB, fx.vcsUuid().toString()), "no WARN for a not-found");
		}
	}

	/**
	 * T-941: an ambiguous resolution writes exactly one ERROR, the inner lookup's, both through the lookup and
	 * through findComponentDataByVcsAndPath; no second line, no WARN.
	 */
	@Test
	public void ambiguousWritesExactlyOneError() throws Exception {
		Fixture fx = fixture();
		createComponentOn(fx, "tpf250-dup-a");
		createComponentOn(fx, "tpf250-dup-b");
		String vcsUuid = fx.vcsUuid().toString();

		try (TeaLogCapture log = TeaLogCapture.of(ComponentService.class, Level.DEBUG)) {
			ComponentResolution r = componentService.resolveComponentResolutionByVcsUriAndPath(fx.orgUuid(), fx.rawGitUri(), REPO_PATH);
			assertEquals(ComponentResolutionStatus.AMBIGUOUS, r.status());
			assertAmbiguousLoggedOnce(log, vcsUuid);
		}
		try (TeaLogCapture log = TeaLogCapture.of(ComponentService.class, Level.DEBUG)) {
			RelizaException ex = assertThrows(RelizaException.class,
					() -> componentService.findComponentDataByVcsAndPath(fx.vcsUuid(), fx.orgUuid(), REPO_PATH));
			assertTrue(ex.getMessage().contains("Multiple components found"), ex.getMessage());
			assertAmbiguousLoggedOnce(log, vcsUuid);
		}
	}

	private static void assertAmbiguousLoggedOnce(TeaLogCapture log, String vcsUuid) {
		List<String> errors = naming(log.errors(), vcsUuid);
		assertEquals(1, errors.size(), "exactly one ERROR: " + errors);
		assertTrue(errors.get(0).startsWith("Multiple components found (ambiguous)"), errors.get(0));
		assertEquals(List.of(), log.errors().stream().filter(l -> l.contains("Component resolution failed")).toList(),
				"no second error line");
		assertEquals(List.of(), naming(log.warnings(), vcsUuid), "no WARN");
	}
}
