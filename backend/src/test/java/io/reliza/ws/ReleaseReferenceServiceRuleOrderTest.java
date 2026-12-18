/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

import io.reliza.exceptions.ReleaseReferenceRefusedException;
import io.reliza.exceptions.ReleaseReferenceRefusedException.Reason;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.RearmIdentifier;
import io.reliza.model.RearmIdentifierType;
import io.reliza.model.RearmSpecificationType;
import io.reliza.model.ReleaseReferenceMinLifecycle;
import io.reliza.model.ReleaseReferenceType;
import io.reliza.model.dto.CreateComponentDto;
import io.reliza.model.dto.ReleaseReferenceInput;
import io.reliza.model.dto.ReleaseReferenceView;
import io.reliza.service.ReleaseReferenceService;

/**
 * Release references, the rules of a create called on the service (TPF-306, design 3.6; mutation round): the twelve
 * reasons in their order, each refused together with a later one; the reload of the source release and of both
 * components against the organization and the authorized component; what a create stores for a note, a range and a
 * target of each kind; the scheme the range is read under. The service is called directly, as the fetcher calls it
 * once it authorized the caller, so the arms the fetcher keeps out are reached. TPF-352 (T-4504): the four reasons
 * of a branch source in their places among the others.
 */
class ReleaseReferenceServiceRuleOrderTest extends ReleaseReferenceTestBase {

	private ReleaseReferenceView create(World w, ReleaseReferenceInput in) {
		return releaseReferenceService.create(w.org(), in, componentOf(in.sourceRelease()), WU);
	}

	/** The component a release lives in, as the fetcher would have authorized it. */
	private UUID componentOf(UUID release) {
		return UUID.fromString(jdbc.queryForObject("SELECT record_data->>'component' FROM rearm.releases WHERE uuid = ?",
				String.class, release));
	}

	/** A component of {@code org} that carries exactly these identifiers. */
	private UUID componentWith(UUID org, List<RearmIdentifier> identifiers) throws Exception {
		return componentService.createComponent(CreateComponentDto.builder().name("tpf306-ids-" + suffix())
				.organization(org).type(ComponentType.COMPONENT).versionSchema("semver")
				.featureBranchVersioning("Branch.Micro").identifiers(identifiers).build(), WU).getUuid();
	}

	private static ReleaseReferenceInput in(UUID source, ReleaseReferenceType type, UUID targetComponent, UUID targetRelease,
			String range, String note, UUID replaces) {
		return new ReleaseReferenceInput(source, null, null, type, targetComponent, targetRelease, range, note, replaces);
	}

	/** A create that is meant to succeed: a refusal is a failed assertion and not an error. */
	private ReleaseReferenceView created(World w, ReleaseReferenceInput in) {
		return assertDoesNotThrow(() -> create(w, in), "the link is created: " + in);
	}

	private Reason reasonOf(World w, ReleaseReferenceInput in) {
		int before = rowsOfOrg(w.org());
		ReleaseReferenceRefusedException e = assertThrows(ReleaseReferenceRefusedException.class, () -> create(w, in),
				in.toString());
		assertEquals(before, rowsOfOrg(w.org()), "a refusal writes nothing");
		return e.getReason();
	}

	/** The reason of a refused create from a source the fetcher authorized as {@code authorizedSourceComponent}. */
	private Reason reasonOf(World w, ReleaseReferenceInput in, UUID authorizedSourceComponent) {
		int before = rowsOfOrg(w.org());
		ReleaseReferenceRefusedException e = assertThrows(ReleaseReferenceRefusedException.class,
				() -> releaseReferenceService.create(w.org(), in, authorizedSourceComponent, WU), in.toString());
		assertEquals(before, rowsOfOrg(w.org()), "a refusal writes nothing");
		return e.getReason();
	}

	@Test
	void everyReasonOfABranchSourceIsRefusedAfterTheEarlierRulesAndAheadOfTheLaterOnes() throws Exception {
		World w = world();
		UUID base = baseBranch(w.d());
		UUID plain = plainComponent(w.org());
		UUID plainFeature = featureBranch(plain);
		UUID archivedFeature = featureBranch(w.d());
		branchService.archiveBranch(archivedFeature, WU);
		UUID plainArchived = featureBranch(plain);
		branchService.archiveBranch(plainArchived, WU);
		UUID archivedDoc = documentComponent(w.org(), RearmIdentifierType.SPECIFICATION);
		UUID archivedDocFeature = featureBranch(archivedDoc);
		branchService.archiveBranch(archivedDocFeature, WU);
		componentService.archiveComponent(archivedDoc, WU);
		String longNote = "n".repeat(1001);
		ReleaseReferenceMinLifecycle assembled = ReleaseReferenceMinLifecycle.ASSEMBLED;
		ReleaseReferenceType describes = ReleaseReferenceType.DESCRIBES;
		ReleaseReferenceType derived = ReleaseReferenceType.DERIVED_FROM;

		// 0 SOURCE_REQUIRED, both sources or neither, with no target (1) and whatever component was authorized
		assertEquals(Reason.SOURCE_REQUIRED, reasonOf(w, new ReleaseReferenceInput(w.d1(), base, null, describes, w.p(),
				null, null, null, null), w.d()));
		assertEquals(Reason.SOURCE_REQUIRED, reasonOf(w, new ReleaseReferenceInput(null, null, assembled, derived, w.p(),
				w.p100(), "vers:semver/*", longNote, null), UUID.randomUUID()));
		// 1 TARGET_REQUIRED from a branch, with 2a BRANCH_SOURCE_NOT_ALLOWED
		assertEquals(Reason.TARGET_REQUIRED, reasonOf(w, branchInput(base, null, derived, w.p(), w.p100(),
				"vers:semver/*", null, null), w.d()));
		// 2 RANGE_NOT_ALLOWED from a branch, with 2a
		assertEquals(Reason.RANGE_NOT_ALLOWED, reasonOf(w, branchInput(base, null, derived, w.p(), null,
				"vers:semver/*", longNote, null), w.d()));
		// 2a BRANCH_SOURCE_NOT_ALLOWED with a pin and 3 NOTE_TOO_LONG, a lifecycle or none
		assertEquals(Reason.BRANCH_SOURCE_NOT_ALLOWED, reasonOf(w, branchInput(base, null, derived, w.p(), w.p100(),
				null, longNote, null), w.d()));
		assertEquals(Reason.BRANCH_SOURCE_NOT_ALLOWED, reasonOf(w, branchInput(archivedFeature, assembled, derived,
				w.p(), w.p100(), null, null, null), w.d()));
		// 2b LIFECYCLE_NOT_ALLOWED after 1 and 2, and with 3
		assertEquals(Reason.TARGET_REQUIRED, reasonOf(w, new ReleaseReferenceInput(w.d1(), null, assembled, describes,
				w.p(), w.p100(), "vers:semver/*", null, null), w.d()));
		assertEquals(Reason.RANGE_NOT_ALLOWED, reasonOf(w, new ReleaseReferenceInput(w.d1(), null, assembled, derived,
				w.p(), null, "vers:semver/*", null, null), w.d()));
		assertEquals(Reason.LIFECYCLE_NOT_ALLOWED, reasonOf(w, new ReleaseReferenceInput(w.d1(), null,
				ReleaseReferenceMinLifecycle.DRAFT, describes, w.p(), w.p100(), null, longNote, null), w.d()));
		// 4 COMPONENT_ARCHIVED with 4a BRANCH_ARCHIVED: an archived branch of an archived component
		assertEquals(Reason.COMPONENT_ARCHIVED, reasonOf(w, branchInput(archivedDocFeature, null, describes, w.p(),
				w.p100(), null, null, null), archivedDoc));
		// 3 before 4a; 4a BRANCH_ARCHIVED with 5 SOURCE_NOT_A_DOCUMENT: an archived branch of a live plain component
		assertEquals(Reason.NOTE_TOO_LONG, reasonOf(w, branchInput(archivedFeature, null, describes, w.p(), w.p100(),
				null, longNote, null), w.d()));
		assertEquals(Reason.BRANCH_ARCHIVED, reasonOf(w, branchInput(plainArchived, null, describes, w.p(), w.p100(),
				null, null, null), plain));
		// 5 SOURCE_NOT_A_DOCUMENT from a live branch of a plain component, with 6 SAME_COMPONENT
		UUID plain1 = release(w.org(), plain, "1.0.0");
		assertEquals(Reason.SOURCE_NOT_A_DOCUMENT, reasonOf(w, branchInput(plainFeature, null, describes, plain, plain1,
				null, null, null), plain));
		// 6 SAME_COMPONENT: a branch link to a release of its own component, with 7
		assertEquals(Reason.SAME_COMPONENT, reasonOf(w, branchInput(base, null, describes, w.d(), w.p100(), null, null,
				null), w.d()));
		// 7 TARGET_RELEASE_NOT_OF_COMPONENT, with 10 REPLACES_MISMATCH
		UUID nowhere = UUID.randomUUID();
		assertEquals(Reason.TARGET_RELEASE_NOT_OF_COMPONENT, reasonOf(w, branchInput(base, null, describes, w.p(),
				w.d1(), null, null, nowhere), w.d()));
		// 9 RANGE_INVALID with 10
		assertEquals(Reason.RANGE_INVALID, reasonOf(w, branchInput(base, null, describes, w.p(), null,
				"vers:semver/>=1.0.0|!=1.5.0", null, nowhere), w.d()));
		// 10 REPLACES_MISMATCH with 11 DUPLICATE, 11 with 12 LIMIT_REACHED, then 12
		UUID live = releaseReferenceService.create(w.org(), branchInput(base, null, describes, w.p(), w.p100(), null,
				null, null), w.d(), WU).uuid();
		assertEquals(Reason.REPLACES_MISMATCH, reasonOf(w, branchInput(base, null, describes, w.p(), w.p100(), null,
				null, nowhere), w.d()));
		seedBranch(ReleaseReferenceService.MAX_LIVE_PER_SOURCE - 1, w.org(), base, w.d(), null);
		assertEquals(Reason.DUPLICATE, reasonOf(w, branchInput(base, assembled, describes, w.p(), w.p100(), null, null,
				null), w.d()));
		assertEquals(Reason.LIMIT_REACHED, reasonOf(w, branchInput(base, null, describes, w.p(), w.p150(), null, null,
				null), w.d()));
		assertEquals("ACTIVE", status(live));
		assertEquals(0, revision(live));
	}

	@Test
	void everyReasonIsRefusedAheadOfTheLaterOnesItIsCombinedWith() throws Exception {
		World w = world();
		UUID d2 = release(w.org(), w.d(), "2.0.0");
		UUID plain = plainComponent(w.org());
		UUID plain1 = release(w.org(), plain, "1.0.0");
		UUID archivedDoc = documentComponent(w.org(), RearmIdentifierType.SPECIFICATION);
		UUID archivedDoc1 = release(w.org(), archivedDoc, "1.0.0");
		componentService.archiveComponent(archivedDoc, WU);
		UUID live = created(w, in(w.d1(), ReleaseReferenceType.DESCRIBES, w.p(), w.p100(), null, null, null)).uuid();
		String longNote = "n".repeat(1001);

		// 1 TARGET_REQUIRED: both a pin and a range, together with 2 RANGE_NOT_ALLOWED
		assertEquals(Reason.TARGET_REQUIRED, reasonOf(w, in(w.d1(), ReleaseReferenceType.DERIVED_FROM, w.p(), w.p100(),
				"vers:semver/>=1.0.0", longNote, null)));
		// 2 RANGE_NOT_ALLOWED with 3 NOTE_TOO_LONG
		assertEquals(Reason.RANGE_NOT_ALLOWED, reasonOf(w, in(w.d1(), ReleaseReferenceType.DERIVED_FROM, w.p(), null,
				"vers:semver/>=1.0.0", longNote, null)));
		// 3 NOTE_TOO_LONG with 4 COMPONENT_ARCHIVED
		assertEquals(Reason.NOTE_TOO_LONG, reasonOf(w, in(archivedDoc1, ReleaseReferenceType.DESCRIBES, w.p(), w.p100(),
				null, longNote, null)));
		// 4 COMPONENT_ARCHIVED with 5 SOURCE_NOT_A_DOCUMENT (the archived source is a document: use a plain target side)
		UUID archivedPlain = plainComponent(w.org());
		UUID archivedPlain1 = release(w.org(), archivedPlain, "1.0.0");
		componentService.archiveComponent(archivedPlain, WU);
		assertEquals(Reason.COMPONENT_ARCHIVED, reasonOf(w, in(archivedPlain1, ReleaseReferenceType.DESCRIBES, w.p(),
				w.p100(), null, null, null)));
		// 5 SOURCE_NOT_A_DOCUMENT with 6 SAME_COMPONENT
		UUID plain2 = release(w.org(), plain, "2.0.0");
		assertEquals(Reason.SOURCE_NOT_A_DOCUMENT, reasonOf(w, in(plain1, ReleaseReferenceType.DESCRIBES, plain, plain2,
				null, null, null)));
		// 6 SAME_COMPONENT with 7 TARGET_RELEASE_NOT_OF_COMPONENT
		assertEquals(Reason.SAME_COMPONENT, reasonOf(w, in(w.d1(), ReleaseReferenceType.DESCRIBES, w.d(), w.p100(),
				null, null, null)));
		// 7 TARGET_RELEASE_NOT_OF_COMPONENT with 8 SAME_RELEASE
		assertEquals(Reason.TARGET_RELEASE_NOT_OF_COMPONENT, reasonOf(w, in(w.d1(), ReleaseReferenceType.DERIVED_FROM,
				w.p(), w.d1(), null, null, null)));
		assertEquals(Reason.SAME_RELEASE, reasonOf(w, in(w.d1(), ReleaseReferenceType.DERIVED_FROM, w.d(), w.d1(),
				null, null, null)));
		// 7 with 10 REPLACES_MISMATCH, and 8 with 10
		UUID nowhere = UUID.randomUUID();
		assertEquals(Reason.TARGET_RELEASE_NOT_OF_COMPONENT, reasonOf(w, in(w.d1(), ReleaseReferenceType.DESCRIBES, w.p(),
				d2, null, null, nowhere)));
		assertEquals(Reason.SAME_RELEASE, reasonOf(w, in(w.d1(), ReleaseReferenceType.DERIVED_FROM, w.d(), w.d1(),
				null, null, nowhere)));
		// 9 RANGE_INVALID with 10 REPLACES_MISMATCH and with 11 DUPLICATE
		assertEquals(Reason.RANGE_INVALID, reasonOf(w, in(w.d1(), ReleaseReferenceType.DESCRIBES, w.p(), null,
				"vers:semver/>=1.0.0|!=1.5.0", null, nowhere)));
		// 10 REPLACES_MISMATCH with 11 DUPLICATE (the pin of d1 on p100 is live)
		assertEquals(Reason.REPLACES_MISMATCH, reasonOf(w, in(w.d1(), ReleaseReferenceType.DESCRIBES, w.p(), w.p100(),
				null, null, nowhere)));
		// 11 DUPLICATE with 12 LIMIT_REACHED
		seed(199, w.org(), "DESCRIBES", w.d1(), w.d(), null, null, null);
		assertEquals(Reason.DUPLICATE, reasonOf(w, in(w.d1(), ReleaseReferenceType.DESCRIBES, w.p(), w.p100(), null,
				null, null)));
		assertEquals(Reason.LIMIT_REACHED, reasonOf(w, in(w.d1(), ReleaseReferenceType.DESCRIBES, w.p(), w.p150(), null,
				null, null)));
		assertEquals("ACTIVE", status(live));
		assertEquals(0, revision(live));
	}

	@Test
	void aBlankRangeBesideAPinIsDroppedAndStoresNothing() throws Exception {
		World w = world();
		String[] blanks = {" ", "   ", "\t", ""};
		for (int i = 0; i < blanks.length; i++) {
			UUID target = release(w.org(), w.p(), "9.0." + i);
			ReleaseReferenceView v = created(w, in(w.d1(), ReleaseReferenceType.DESCRIBES, w.p(), target, blanks[i], null, null));
			assertNull(v.targetRange());
			assertEquals("PIN", v.targetMode().name());
			Map<String, Object> rec = jdbc.queryForMap("SELECT record_data->>'targetRange' AS range,"
					+ " record_data->>'targetRelease' AS pin FROM rearm.release_references WHERE uuid = ?", v.uuid());
			assertNull(rec.get("range"), "no range is stored for a pin: [" + blanks[i] + "]");
			assertEquals(target.toString(), rec.get("pin"));
		}
	}

	@Test
	void theNoteIsTrimmedBeforeTheLimitAndABlankNoteIsNotStored() throws Exception {
		World w = world();
		UUID[] t = new UUID[8];
		for (int i = 0; i < t.length; i++) t[i] = release(w.org(), w.p(), "7.0." + i);
		ReleaseReferenceView at = created(w, in(w.d1(), ReleaseReferenceType.DESCRIBES, w.p(), t[0], null,
				"  " + "n".repeat(1000) + "  ", null));
		assertEquals("n".repeat(1000), at.note(), "trimmed, then 1000 characters is allowed");
		assertEquals("n".repeat(1000), jdbc.queryForObject("SELECT record_data->>'note' FROM rearm.release_references"
				+ " WHERE uuid = ?", String.class, at.uuid()));
		assertEquals(Reason.NOTE_TOO_LONG, reasonOf(w, in(w.d1(), ReleaseReferenceType.DESCRIBES, w.p(), t[1], null,
				" " + "n".repeat(1001), null)));
		assertEquals(Reason.NOTE_TOO_LONG, reasonOf(w, in(w.d1(), ReleaseReferenceType.DESCRIBES, w.p(), t[1], null,
				"n".repeat(1001) + " ", null)));
		// the refusal names the limit and never repeats the caller's note (mutant tester T-2)
		ReleaseReferenceRefusedException longNote = assertThrows(ReleaseReferenceRefusedException.class,
				() -> create(w, in(w.d1(), ReleaseReferenceType.DESCRIBES, w.p(), t[1], null, "q".repeat(1001), null)));
		assertEquals("The note is longer than 1000 characters.", longNote.getMessage());
		assertNull(longNote.getDetail());
		assertEquals(999, create(w, in(w.d1(), ReleaseReferenceType.DESCRIBES, w.p(), t[2], null, "n".repeat(999),
				null)).note().length());
		String[] blanks = {"   ", "\t\n", ""};
		for (int i = 0; i < blanks.length; i++) {
			ReleaseReferenceView v = created(w, in(w.d1(), ReleaseReferenceType.DESCRIBES, w.p(), t[3 + i], null,
					blanks[i], null));
			assertNull(v.note(), "a blank note is no note");
			assertNull(jdbc.queryForObject("SELECT record_data->>'note' FROM rearm.release_references WHERE uuid = ?",
					String.class, v.uuid()), "nothing is stored for a blank note");
		}
	}

	@Test
	void aDerivedFromLinkMayStayInOneComponentAndNeedsNoDocument() throws Exception {
		World w = world();
		UUID plain = plainComponent(w.org());
		UUID plain1 = release(w.org(), plain, "1.0.0");
		UUID plain2 = release(w.org(), plain, "2.0.0");
		ReleaseReferenceView v = created(w, in(plain1, ReleaseReferenceType.DERIVED_FROM, plain, plain2, null, null, null));
		assertEquals(ReleaseReferenceType.DERIVED_FROM, v.type());
		assertEquals(plain, v.sourceComponent().uuid());
		assertEquals(plain, v.targetComponent().uuid());
		assertEquals(plain2, v.targetRelease().uuid());
		// a DESCRIBES link from a document to another release of the same component is the one refused
		UUID d2 = release(w.org(), w.d(), "2.0.0");
		assertEquals(Reason.SAME_COMPONENT, reasonOf(w, in(w.d1(), ReleaseReferenceType.DESCRIBES, w.d(), d2, null, null, null)));
		assertEquals(ReleaseReferenceType.DERIVED_FROM, create(w, in(w.d1(), ReleaseReferenceType.DERIVED_FROM, w.d(), d2,
				null, null, null)).type());
	}

	@Test
	void aDocumentIsAComponentWithOneOfTheTwoDocumentIdentifiers() throws Exception {
		World w = world();
		RearmIdentifier spec = new RearmIdentifier(RearmIdentifierType.SPECIFICATION,
				RearmSpecificationType.ARCHITECTURE.name());
		RearmIdentifier compliance = new RearmIdentifier(RearmIdentifierType.COMPLIANCE_DOCUMENT, "tpf306-" + suffix());
		RearmIdentifier sku = new RearmIdentifier(RearmIdentifierType.SKU, "sku-" + suffix());
		UUID[] documents = {componentWith(w.org(), List.of(spec)), componentWith(w.org(), List.of(compliance)),
				componentWith(w.org(), List.of(sku, spec)), componentWith(w.org(), List.of(sku, compliance))};
		UUID[] others = {plainComponent(w.org()), componentWith(w.org(), List.of(sku)),
				componentWith(w.org(), List.of(sku, new RearmIdentifier(RearmIdentifierType.SKU, "sku-" + suffix())))};
		for (int i = 0; i < documents.length; i++) {
			UUID source = release(w.org(), documents[i], "1.0.0");
			assertEquals(ReleaseReferenceType.DESCRIBES, create(w, in(source, ReleaseReferenceType.DESCRIBES, w.p(),
					w.p100(), null, null, null)).type(), "document " + i);
		}
		for (int i = 0; i < others.length; i++) {
			UUID source = release(w.org(), others[i], "1.0.0");
			assertEquals(Reason.SOURCE_NOT_A_DOCUMENT, reasonOf(w, in(source, ReleaseReferenceType.DESCRIBES, w.p(),
					w.p100(), null, null, null)), "component " + i);
		}
	}

	@Test
	void aRangeIsReadUnderTheSchemeOfTheTargetComponentAndNotTheSources() throws Exception {
		World w = world();
		UUID generic = componentService.createComponent("tpf306-gen-" + suffix(), w.org(), ComponentType.PRODUCT,
				"Micro", "Branch.Micro", null, WU).getUuid();
		release(w.org(), generic, "1.0.0");
		ReleaseReferenceView ok = created(w, in(w.d1(), ReleaseReferenceType.DESCRIBES, generic, null,
				"vers:generic/>=1.0.0|<2.0.0", null, null));
		assertEquals("BOUNDED", ok.rangeExtent().name());
		ReleaseReferenceRefusedException semver = assertThrows(ReleaseReferenceRefusedException.class,
				() -> create(w, in(w.d1(), ReleaseReferenceType.DESCRIBES, w.p(), null, "vers:generic/>=1.0.0", null, null)));
		assertEquals(Reason.RANGE_INVALID, semver.getReason());
		assertEquals("OTHER_SCHEME", semver.getDetail());
		assertTrue(semver.getMessage().contains("vers:semver/"), semver.getMessage());
		UUID d2 = release(w.org(), w.d(), "2.0.0");
		ReleaseReferenceRefusedException other = assertThrows(ReleaseReferenceRefusedException.class,
				() -> create(w, in(d2, ReleaseReferenceType.DESCRIBES, generic, null, "vers:semver/>=1.0.0", null, null)));
		assertEquals("OTHER_SCHEME", other.getDetail());
		assertTrue(other.getMessage().contains("vers:generic/"), other.getMessage());
		assertFalse(other.getMessage().contains("vers:semver/"), other.getMessage());
	}

	@Test
	void theServiceReloadsTheSourceAndBothComponentsAgainstTheOrganizationAndTheAuthorizedComponent() throws Exception {
		World w = world();
		World other = world();
		ReleaseReferenceInput pin = in(w.d1(), ReleaseReferenceType.DESCRIBES, w.p(), w.p100(), null, null, null);
		int rows = rowsOfOrg(w.org()) + rowsOfOrg(other.org());
		// the organization named is not the one of the release
		assertThrows(AccessDeniedException.class, () -> releaseReferenceService.create(other.org(), pin, w.d(), WU));
		// the component authorized is not the one the release lives in
		assertThrows(AccessDeniedException.class, () -> releaseReferenceService.create(w.org(), pin, w.p(), WU));
		assertThrows(AccessDeniedException.class, () -> releaseReferenceService.create(w.org(), pin, other.d(), WU));
		// a release that is gone
		assertThrows(AccessDeniedException.class, () -> releaseReferenceService.create(w.org(),
				in(UUID.randomUUID(), ReleaseReferenceType.DESCRIBES, w.p(), w.p100(), null, null, null), w.d(), WU));
		// a target component of another organization or gone: a pin of its release, and a range
		assertThrows(AccessDeniedException.class, () -> releaseReferenceService.create(w.org(),
				in(w.d1(), ReleaseReferenceType.DESCRIBES, other.p(), other.p100(), null, null, null), w.d(), WU));
		assertThrows(AccessDeniedException.class, () -> releaseReferenceService.create(w.org(),
				in(w.d1(), ReleaseReferenceType.DESCRIBES, other.p(), null, "vers:semver/>=1.0.0", null, null), w.d(), WU));
		assertThrows(AccessDeniedException.class, () -> releaseReferenceService.create(w.org(),
				in(w.d1(), ReleaseReferenceType.DESCRIBES, UUID.randomUUID(), null, "vers:semver/>=1.0.0", null, null),
				w.d(), WU));
		// a source release of another organization, with the matching organization and component
		assertThrows(AccessDeniedException.class, () -> releaseReferenceService.create(w.org(),
				in(other.d1(), ReleaseReferenceType.DESCRIBES, w.p(), w.p100(), null, null, null), other.d(), WU));
		assertEquals(rows, rowsOfOrg(w.org()) + rowsOfOrg(other.org()));
		assertEquals(w.d(), releaseReferenceService.create(w.org(), pin, w.d(), WU).sourceComponent().uuid());
	}

	@Test
	void aReleaseOfAnotherOrganizationIsNotTakenForTheComponentsOwnAtEitherEnd() throws Exception {
		World w = world();
		UUID elsewhere = UUID.randomUUID();
		UUID d2 = release(w.org(), w.d(), "2.0.0");
		UUID p300 = release(w.org(), w.p(), "3.0.0");
		for (UUID r : new UUID[] {d2, p300}) {
			jdbc.update("UPDATE rearm.releases SET record_data = jsonb_set(record_data, '{org}', to_jsonb(CAST(? AS text)))"
					+ " WHERE uuid = ?", elsewhere.toString(), r);
		}
		int rows = rowsOfOrg(w.org());
		AccessDeniedException source = assertThrows(AccessDeniedException.class,
				() -> create(w, in(d2, ReleaseReferenceType.DESCRIBES, w.p(), w.p100(), null, null, null)));
		assertEquals("release reference: the source release is gone, of another organization or moved", source.getMessage());
		assertEquals(Reason.TARGET_RELEASE_NOT_OF_COMPONENT, reasonOf(w, in(w.d1(), ReleaseReferenceType.DESCRIBES, w.p(),
				p300, null, null, null)));
		assertEquals(rows, rowsOfOrg(w.org()));
	}

	@Test
	void aNoteIsTrimmedOfControlCharactersAndSpacesOnlyAndNotOfOtherWhitespace() throws Exception {
		World w = world();
		String em = String.valueOf((char) 0x2003);
		ReleaseReferenceView padded = created(w, in(w.d1(), ReleaseReferenceType.DESCRIBES, w.p(), w.p100(), null,
				"  " + em + "note" + em + "\t ", null));
		assertEquals(em + "note" + em, padded.note());
		ReleaseReferenceView onlyEm = created(w, in(w.d1(), ReleaseReferenceType.DERIVED_FROM, w.p(), w.p150(), null, em, null));
		assertEquals(em, onlyEm.note());
		ReleaseReferenceView blank = created(w, in(w.d1(), ReleaseReferenceType.DESCRIBES, w.p(), w.p200(), null, " \t ", null));
		assertNull(blank.note());
	}

	// ---- mutation round 2 (TPF-376, mutant tester T-1): a repeated key is DUPLICATE (rule 11) ahead of the limits
	// (rule 12) for every finder. The unique index answers a repeated key too, but only after the limit rule, so away
	// from a limit a dead finder costs nothing: each test below puts the source AT a limit, where only the finder can
	// answer DUPLICATE, and ends with a key that is not repeated, which the limit refuses (the test is at the limit).

	private static final String RANGE = "vers:semver/>=1.0.0";

	/** A source at a limit: the repeated key is a duplicate, a key that is not repeated is the limit. */
	private void assertDuplicateAheadOfLimit(World w, ReleaseReferenceInput repeated, ReleaseReferenceInput another,
			UUID live) {
		assertEquals(Reason.DUPLICATE, reasonOf(w, repeated, componentOfSource(repeated)),
				"a key that is already live is a duplicate, also at a limit");
		assertEquals(Reason.LIMIT_REACHED, reasonOf(w, another, componentOfSource(another)),
				"a key that is not live is refused by the limit: the source is at it");
		assertEquals("ACTIVE", status(live));
		assertEquals(0, revision(live));
	}

	/** The component the fetcher would have authorized for the input's source release or branch. */
	private UUID componentOfSource(ReleaseReferenceInput in) {
		return null != in.sourceRelease() ? componentOf(in.sourceRelease()) : UUID.fromString(jdbc.queryForObject(
				"SELECT record_data->>'component' FROM rearm.branches WHERE uuid = ?", String.class, in.sourceBranch()));
	}

	@Test
	void aRepeatedRangeOfABranchIsADuplicateAheadOfTheLimitOfTenRanges() throws Exception {
		World w = world();
		UUID branch = featureBranch(w.d());
		UUID live = insertBranchLink(w.org(), "ACTIVE", branch, w.d(), w.p(), null, RANGE);
		seedBranch(ReleaseReferenceService.MAX_LIVE_RANGES_PER_SOURCE - 1, w.org(), branch, w.d(), RANGE);
		assertDuplicateAheadOfLimit(w,
				branchInput(branch, null, ReleaseReferenceType.DESCRIBES, w.p(), null, "vers:semver/>=2.0.0", null, null),
				branchInput(branch, null, ReleaseReferenceType.DESCRIBES, plainComponent(w.org()), null, RANGE, null, null),
				live);
	}

	@Test
	void aRepeatedRangeOfABranchIsADuplicateAheadOfTheLimitOfTwoHundredLiveLinks() throws Exception {
		World w = world();
		UUID branch = featureBranch(w.d());
		UUID live = insertBranchLink(w.org(), "ACTIVE", branch, w.d(), w.p(), null, RANGE);
		seedBranch(ReleaseReferenceService.MAX_LIVE_PER_SOURCE - 1, w.org(), branch, w.d(), null);
		assertDuplicateAheadOfLimit(w,
				branchInput(branch, null, ReleaseReferenceType.DESCRIBES, w.p(), null, "vers:semver/>=2.0.0", null, null),
				branchInput(branch, null, ReleaseReferenceType.DESCRIBES, plainComponent(w.org()), null, RANGE, null, null),
				live);
	}

	@Test
	void aRepeatedPinOfABranchIsADuplicateAheadOfTheLimitOfTwoHundredLiveLinks() throws Exception {
		World w = world();
		UUID branch = featureBranch(w.d());
		UUID live = insertBranchLink(w.org(), "ACTIVE", branch, w.d(), w.p(), w.p100(), null);
		seedBranch(ReleaseReferenceService.MAX_LIVE_PER_SOURCE - 1, w.org(), branch, w.d(), null);
		assertDuplicateAheadOfLimit(w,
				branchInput(branch, null, ReleaseReferenceType.DESCRIBES, w.p(), w.p100(), null, null, null),
				branchInput(branch, null, ReleaseReferenceType.DESCRIBES, w.p(), w.p150(), null, null, null), live);
	}

	@Test
	void aRepeatedRangeOfAReleaseIsADuplicateAheadOfTheLimitOfTenRanges() throws Exception {
		World w = world();
		UUID live = created(w, in(w.d1(), ReleaseReferenceType.DESCRIBES, w.p(), null, RANGE, null, null)).uuid();
		seed(ReleaseReferenceService.MAX_LIVE_RANGES_PER_SOURCE - 1, w.org(), "DESCRIBES", w.d1(), w.d(), null, null,
				RANGE);
		assertDuplicateAheadOfLimit(w,
				in(w.d1(), ReleaseReferenceType.DESCRIBES, w.p(), null, "vers:semver/>=2.0.0", null, null),
				in(w.d1(), ReleaseReferenceType.DESCRIBES, plainComponent(w.org()), null, RANGE, null, null), live);
	}

	@Test
	void aRepeatedRangeOfAReleaseIsADuplicateAheadOfTheLimitOfTwoHundredLiveLinks() throws Exception {
		World w = world();
		UUID live = created(w, in(w.d1(), ReleaseReferenceType.DESCRIBES, w.p(), null, RANGE, null, null)).uuid();
		seed(ReleaseReferenceService.MAX_LIVE_PER_SOURCE - 1, w.org(), "DESCRIBES", w.d1(), w.d(), null, null, null);
		assertDuplicateAheadOfLimit(w,
				in(w.d1(), ReleaseReferenceType.DESCRIBES, w.p(), null, "vers:semver/>=2.0.0", null, null),
				in(w.d1(), ReleaseReferenceType.DESCRIBES, plainComponent(w.org()), null, RANGE, null, null), live);
	}
}
