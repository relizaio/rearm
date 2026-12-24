/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.common.CommonVariables;
import io.reliza.common.CommonVariables.OauthType;
import io.reliza.model.dto.EmailWebDto;

/**
 * FDAW-8 T-12 (FDAW-1 F-26 item 2, F-28 item 1): {@code getEmail(org)} answers the address the user
 * holds for that organization, and {@code this.email} when none is tagged, whatever {@code isPrimary}
 * flags the other addresses carry. Built from a record, because no public method tags an address.
 *
 * <p>FDAW-363 (architecture 4.1): an account without an address is stored with a null address and no
 * {@code allEmails} entry, a blank address counts as none, and no lookup throws on, or matches, an entry
 * without an address (null or blank) written before the fix.
 */
class UserDataEmailTest {

	private static final UUID A = UUID.randomUUID();
	private static final UUID B = UUID.randomUUID();

	private static Map<String, Object> address(String email, boolean primary, UUID... orgs) {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put(CommonVariables.EMAIL_FIELD, email);
		m.put(CommonVariables.IS_PRIMARY_FIELD, primary);
		m.put(CommonVariables.IS_VERIFIED_FIELD, true);
		List<String> o = new ArrayList<>();
		for (UUID u : orgs) o.add(u.toString());
		m.put(CommonVariables.ORGANIZATION_FIELD, o);
		return m;
	}

	private static UserData user(String email, List<Map<String, Object>> allEmails) {
		Map<String, Object> rec = new LinkedHashMap<>();
		rec.put(CommonVariables.NAME_FIELD, "Writer One");
		rec.put(CommonVariables.EMAIL_FIELD, email);
		rec.put(CommonVariables.ALL_EMAILS_FIELD, allEmails);
		rec.put(CommonVariables.ORGANIZATION_FIELD, List.of(A.toString(), B.toString()));
		User u = new User();
		u.setUuid(UUID.randomUUID());
		u.setRecordData(rec);
		return UserData.dataFromRecord(u);
	}

	@Test
	void anAddressTaggedForAnOrganizationIsThatOrganizationsAndTheOtherGetsThePrimary() {
		UserData ud = user("primary@example.com", List.of(address("primary@example.com", true),
				address("regulatory@device.example", false, A)));
		assertEquals("regulatory@device.example", ud.getEmail(A));
		assertEquals("primary@example.com", ud.getEmail(B));
		assertTrue(ud.getEmailObject(B).isEmpty(), "no tagged object for B, and no primary stand-in");
	}

	@Test
	void withoutATaggedAddressTheAnswerIsThisEmailEvenWithTwoPrimaries() {
		UserData ud = user("current@example.com", List.of(address("old@example.com", true),
				address("current@example.com", true)));
		assertEquals("current@example.com", ud.getEmail(A));
		assertTrue(ud.getEmailObject(A).isEmpty());
	}

	@Test
	void eachOrganizationGetsItsOwnTaggedAddress() {
		UserData ud = user("primary@example.com", List.of(address("primary@example.com", true),
				address("a@device.example", false, A), address("b@device.example", false, B)));
		assertEquals("a@device.example", ud.getEmail(A));
		assertEquals("b@device.example", ud.getEmail(B));
	}

	// FDAW-363 4.1 case 1
	@Test
	void aNullAddressIsStoredAsNoneWithNoEntry() {
		UserData ud = UserData.userDataFactory("n", null, List.of(), "sub", OauthType.RELIZA_KEYCLOAK_OWN, true);
		assertNull(ud.getEmail());
		assertTrue(UserData.toWebDto(ud).getAllEmails().isEmpty());
		assertFalse(ud.isPrimaryEmailVerified());
	}

	// FDAW-363 4.1 case 2
	@Test
	void aBlankAddressIsStoredAsNoneWithNoEntry() {
		for (String blank : List.of("", "  ")) {
			UserData ud = UserData.userDataFactory("n", blank, List.of(), "sub", OauthType.RELIZA_KEYCLOAK_OWN, true);
			assertNull(ud.getEmail(), "[" + blank + "]");
			assertTrue(UserData.toWebDto(ud).getAllEmails().isEmpty(), "[" + blank + "]");
		}
	}

	// FDAW-363 4.1 case 3
	@Test
	void aStoredNullAddressEntryBreaksNoLookup() {
		UserData ud = user(null, List.of(address(null, true)));
		assertFalse(assertDoesNotThrow(() -> ud.isPrimaryEmailVerified()));
		assertFalse(assertDoesNotThrow(() -> ud.hasEmail("a@example.com")));
		assertFalse(assertDoesNotThrow(() -> ud.updateEmail("a@example.com", "s", null, null)));
		assertDoesNotThrow(() -> ud.setAcceptMarketingOnEmail("a@example.com", true));
	}

	// FDAW-363 4.1 case 3b (F-2): blank is no address, on both sides of the match
	@Test
	void aStoredBlankAddressEntryMatchesNothing() {
		UserData ud = user("", List.of(address("", true)));
		assertFalse(ud.isPrimaryEmailVerified());
		assertFalse(ud.hasEmail(""));
		assertFalse(ud.hasEmail("  "));
		assertFalse(ud.updateEmail("", "s", null, null));
		UserData beside = user("a@example.com", List.of(address("", true), address("a@example.com", true)));
		assertTrue(beside.isPrimaryEmailVerified(), "a blank entry beside a real one does not hide it");
	}

	// FDAW-363 4.1 case 4
	@Test
	void aStoredNullAddressEntryBesideARealOneIsSkipped() {
		UserData ud = user("a@example.com", List.of(address(null, true), address("a@example.com", true)));
		assertTrue(ud.isVerificationRateLimitAllowed("a@example.com"));
		assertTrue(ud.isPrimaryEmailVerified());
		assertTrue(ud.hasEmail("A@Example.com"));
	}

	// FDAW-363 4.1 case 5: the defect itself
	@Test
	void anAddressSetOnANullEntryRecordReplacesTheEntry() {
		assertReplacedBy(user(null, List.of(address(null, true))), "new@example.com");
	}

	// FDAW-363 4.1 case 5b
	@Test
	void anAddressSetOnABlankEntryRecordReplacesTheEntry() {
		assertReplacedBy(user("", List.of(address("", true))), "new@example.com");
	}

	private static void assertReplacedBy(UserData legacy, String address) {
		UserData ud = assertDoesNotThrow(() -> UserData.updateUserData(legacy, null, null, address, false, false,
				null, null, null));
		assertEquals(address, ud.getEmail());
		List<EmailWebDto> entries = UserData.toWebDto(ud).getAllEmails();
		assertEquals(1, entries.size(), entries.toString());
		assertEquals(address, entries.get(0).getEmail());
		assertEquals(Boolean.TRUE, entries.get(0).getIsPrimary());
		assertEquals(Boolean.FALSE, entries.get(0).getIsVerified());
		assertTrue(ud.updateEmail(address, "s", null, null));
	}

	// FDAW-363 4.1 case 6
	@Test
	void aBlankAddressKeepsTheStoredOne() {
		UserData ud = UserData.updateUserData(user("a@example.com", List.of(address("a@example.com", true))),
				null, null, "", false, false, null, null, null);
		assertEquals("a@example.com", ud.getEmail());
		assertEquals(1, UserData.toWebDto(ud).getAllEmails().size());
	}
}
