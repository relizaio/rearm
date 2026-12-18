/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import javax.sql.DataSource;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import io.reliza.common.CommonVariables;
import io.reliza.common.CommonVariables.OauthType;
import io.reliza.common.CommonVariables.UserStatus;
import io.reliza.common.Utils;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.User;
import io.reliza.model.UserData;
import io.reliza.model.WhoUpdated;
import io.reliza.repositories.UserRepository;
import io.reliza.ws.App;

/**
 * SAFE-38 architecture-2 section 4.1 (t1-t12, t16-t18): parsePostSignupData either saves policiesAccepted and
 * returns the saved user, or refuses with a fixed RelizaException and writes nothing; it validates only an address
 * that will get a verification mail, keeps every other stored field, locks and refreshes the row, and sends the
 * mail after its write has committed. EmailService.sendEmail is stubbed in every test, so no mail leaves.
 */
@SpringBootTest(classes = {App.class})
public class UserServicePostSignupTest {

	private static final String RATE_LIMITED = "Verification rate limit exceeded. Please try again later.";

	@Autowired private UserService userService;
	@Autowired private UserRepository userRepository;
	@Autowired private BrandingService brandingService;
	@Autowired private PlatformTransactionManager transactionManager;
	@Autowired private JdbcTemplate jdbcTemplate;
	@Autowired private DataSource dataSource;
	@MockitoSpyBean private EmailService emailService;

	@BeforeEach
	void noMailLeaves() {
		doReturn(true).when(emailService).sendEmail(any(), anyString(), anyString(), anyString());
	}

	private static String suffix() {
		return UUID.randomUUID().toString().substring(0, 12);
	}

	private UUID user(String email, boolean verified) throws RelizaException {
		String s = suffix();
		User u = userService.createUser("Signup " + s, email, verified, List.of(), "signup-sub-" + s,
				OauthType.RELIZA_KEYCLOAK_OWN, WhoUpdated.getAutoWhoUpdated());
		return u.getUuid();
	}

	private User row(UUID uuid) {
		return userRepository.findById(uuid).orElseThrow();
	}

	private record Snap(long revision, Map<String, Object> recordData) {}

	private Snap snap(UUID uuid) {
		User u = row(uuid);
		return new Snap(u.getRevision(), u.getRecordData());
	}

	private void assertNothingWritten(UUID uuid, Snap before) {
		Snap after = snap(uuid);
		assertEquals(before.revision(), after.revision());
		assertEquals(before.recordData(), after.recordData());
	}

	private RelizaException refused(UUID uuid, boolean acceptPolicies, String email) {
		return assertThrows(RelizaException.class,
				() -> userService.parsePostSignupData(uuid, acceptPolicies, false, email));
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> emailEntry(User u, String email) {
		List<Map<String, Object>> all = (List<Map<String, Object>>) u.getRecordData().get(CommonVariables.ALL_EMAILS_FIELD);
		return all.stream().filter(e -> email.equalsIgnoreCase((String) e.get(CommonVariables.EMAIL_FIELD)))
				.findFirst().orElseThrow();
	}

	private static String challengeOf(User u, String email) {
		return (String) emailEntry(u, email).get("verificationChallenge");
	}

	private static boolean policiesAccepted(User u) {
		return UserData.dataFromRecord(u).isPoliciesAccepted();
	}

	// t1: an unverified stored address the validator rejects is refused by name, nothing written, no mail
	@Test
	void t1UnverifiedInvalidStoredAddressIsRefusedByName() throws Exception {
		String stored = "signup-" + suffix() + "@example.invalid";
		UUID uuid = user(stored, false);
		Snap before = snap(uuid);
		RelizaException re = refused(uuid, true, stored);
		assertEquals(UserService.accountEmailInvalidMessage(stored, userService.getInstallationType(),
				brandingService.current().values()), re.getMessage());
		assertTrue(re.getMessage().contains(stored), re.getMessage());
		assertTrue(re.getMessage().contains(UserService.SIGNUP_ACCOUNT_EMAIL_NOT_CHANGEABLE), re.getMessage());
		assertNothingWritten(uuid, before);
		verify(emailService, never()).sendEmail(any(), any(), any(), any());
	}

	// t2: the same with email omitted (the old half-save): the flag stays false
	@Test
	void t2UnverifiedInvalidStoredAddressWithEmailOmittedSavesNothing() throws Exception {
		String stored = "signup-" + suffix() + "@example.invalid";
		UUID uuid = user(stored, false);
		Snap before = snap(uuid);
		RelizaException re = refused(uuid, true, null);
		assertEquals(UserService.accountEmailInvalidMessage(stored, userService.getInstallationType(),
				brandingService.current().values()), re.getMessage());
		assertNothingWritten(uuid, before);
		assertFalse(policiesAccepted(row(uuid)));
		verify(emailService, never()).sendEmail(any(), any(), any(), any());
	}

	// t3: no stored address, an entered address the validator rejects: fixed text, the address not echoed
	@Test
	void t3InvalidEnteredAddressIsRefusedWithoutEcho() throws Exception {
		UUID uuid = user(null, false);
		Snap before = snap(uuid);
		RelizaException re = refused(uuid, true, "signup-" + suffix() + "@example.local");
		assertEquals(UserService.SIGNUP_EMAIL_INVALID, re.getMessage());
		assertNothingWritten(uuid, before);
	}

	// FDAW-262 (REQ-390): an entered address over 254 characters is refused before the lock, the lookup and the
	// validator; the address that gets a mail is judged by EmailAddresses.isAcceptable

	/** FDAW-262 4.1: FDAW-259's hostile value, 100 000 characters the bare validator backtracks on. */
	private static final String HOSTILE = "@".repeat(100_000) + " ";

	/**
	 * FDAW-259 3.4's long address (copied from InviteAdminNoticeTest) with the tag as the first local-part
	 * characters: 64-character local part + @ + b x 63 + . + c x 63 + . + d x n + .com; n = 57 is 254 characters,
	 * 58 is 255.
	 */
	private static String longAddress(String tag, int lastLabel) {
		return tag + "a".repeat(64 - tag.length()) + "@" + "b".repeat(63) + "." + "c".repeat(63) + "."
				+ "d".repeat(lastLabel) + ".com";
	}

	// FDAW-262 4.1 case 1
	@Test
	void fdaw262aHostileEnteredValueIsRefusedQuicklyBeforeTheValidator() throws Exception {
		UUID uuid = user(null, false);
		Snap before = snap(uuid);
		RelizaException re = assertTimeoutPreemptively(Duration.ofSeconds(1),
				() -> refused(uuid, true, HOSTILE));
		assertEquals(UserService.SIGNUP_EMAIL_INVALID, re.getMessage());
		assertNothingWritten(uuid, before);
		verify(emailService, never()).sendEmail(any(), any(), any(), any());
	}

	// FDAW-262 4.1 case 2
	@Test
	void fdaw262anEnteredAddressOverTheCapIsRefused() throws Exception {
		UUID uuid = user(null, false);
		String overCap = longAddress(suffix(), 58);
		assertEquals(255, overCap.length());
		Snap before = snap(uuid);
		assertEquals(UserService.SIGNUP_EMAIL_INVALID, refused(uuid, true, overCap).getMessage());
		assertNothingWritten(uuid, before);
		verify(emailService, never()).sendEmail(any(), any(), any(), any());
	}

	// FDAW-262 4.1 case 3. Departure: the account holds the 254-character address, unverified, and the same value is
	// entered (the cap and EmailAddresses.isAcceptable both judge it). An account with no stored address cannot save
	// any entered address today: UserData.setEmail meets the null-address entry createUser(.., null, ..) stores and
	// throws a NullPointerException (pre-existing, not this task's; named in the implementation note).
	@Test
	void fdaw262theLongestAcceptedEnteredAddressIsSavedAndMailed() throws Exception {
		String longest = longAddress(suffix(), 57);
		assertEquals(254, longest.length());
		UUID uuid = user(longest, false);
		User ret = userService.parsePostSignupData(uuid, true, false, longest);
		assertTrue(policiesAccepted(ret));
		assertTrue(policiesAccepted(row(uuid)));
		verify(emailService, times(1)).sendEmail(eq(List.of(longest)), anyString(), anyString(), anyString());
		verify(emailService, times(1)).sendEmail(any(), any(), any(), any());
	}

	// FDAW-262 4.1 case 4: before, the mismatch with the stored address answered first
	@Test
	void fdaw262aHostileValueBesideAStoredAddressIsInvalidNotMismatch() throws Exception {
		String stored = "signup-" + suffix() + "@example.com";
		UUID uuid = user(stored, false);
		Snap before = snap(uuid);
		RelizaException re = assertTimeoutPreemptively(Duration.ofSeconds(1),
				() -> refused(uuid, true, HOSTILE));
		assertEquals(UserService.SIGNUP_EMAIL_INVALID, re.getMessage());
		assertNothingWritten(uuid, before);
		verify(emailService, never()).sendEmail(any(), any(), any(), any());
	}

	// FDAW-262 4.1 case 5: an unverified stored address of 255 characters is refused by name, not mailed
	@Test
	void fdaw262anUnverifiedStoredAddressOverTheCapIsRefusedByName() throws Exception {
		String stored = longAddress(suffix(), 58);
		assertEquals(255, stored.length());
		UUID uuid = user(stored, false);
		Snap before = snap(uuid);
		RelizaException re = refused(uuid, true, null);
		assertEquals(UserService.accountEmailInvalidMessage(stored, userService.getInstallationType(),
				brandingService.current().values()), re.getMessage());
		assertNothingWritten(uuid, before);
		verify(emailService, never()).sendEmail(any(), any(), any(), any());
	}

	// t4
	@Test
	void t4PoliciesNotAcceptedIsRefused() throws Exception {
		String stored = "signup-" + suffix() + "@example.com";
		UUID uuid = user(stored, true);
		Snap before = snap(uuid);
		assertEquals(UserService.SIGNUP_POLICIES_REQUIRED, refused(uuid, false, stored).getMessage());
		assertNothingWritten(uuid, before);
	}

	// t5
	@Test
	void t5NoAddressAnywhereIsRefused() throws Exception {
		UUID uuid = user(null, false);
		Snap before = snap(uuid);
		assertEquals(UserService.SIGNUP_EMAIL_REQUIRED, refused(uuid, true, null).getMessage());
		assertNothingWritten(uuid, before);
	}

	// t6
	@Test
	void t6AnAddressOtherThanTheStoredOneIsRefused() throws Exception {
		String stored = "signup-" + suffix() + "@example.com";
		UUID uuid = user(stored, true);
		Snap before = snap(uuid);
		RelizaException re = refused(uuid, true, "signup-other-" + suffix() + "@example.com");
		assertEquals(UserService.SIGNUP_EMAIL_MISMATCH, re.getMessage());
		assertNothingWritten(uuid, before);
	}

	// t7: an entered address registered to another user
	@Test
	void t7AnAddressRegisteredToAnotherUserIsRefused() throws Exception {
		String dup = "dup-" + suffix() + "@example.com";
		user(dup, true);
		UUID b = user(null, false);
		Snap before = snap(b);
		assertEquals("Email already registered", refused(b, true, dup).getMessage());
		assertNothingWritten(b, before);
	}

	// t8: the format check runs before the registration lookup
	@Test
	void t8FormatIsCheckedBeforeRegistration() throws Exception {
		String dup = "dup-" + suffix() + "@example.local";
		user(dup, true);
		UUID b = user(null, false);
		Snap before = snap(b);
		assertEquals(UserService.SIGNUP_EMAIL_INVALID, refused(b, true, dup).getMessage());
		assertNothingWritten(b, before);
	}

	// t9: the walkthrough: a verified stored address the validator rejects saves, with no mail (the loop ends)
	@Test
	void t9VerifiedInvalidStoredAddressSavesWithoutMail() throws Exception {
		String storedA = "signup-" + suffix() + "@example.invalid";
		UUID a = user(storedA, true);
		User retA = userService.parsePostSignupData(a, true, false, storedA);
		assertTrue(policiesAccepted(retA));
		assertTrue(policiesAccepted(row(a)));

		UUID b = user("signup-" + suffix() + "@example.invalid", true);
		User retB = userService.parsePostSignupData(b, true, false, null);
		assertTrue(policiesAccepted(retB));
		assertTrue(policiesAccepted(row(b)));
		verify(emailService, never()).sendEmail(any(), any(), any(), any());
	}

	// t10: a verified valid stored address with email omitted gets no mail (today it gets one)
	@Test
	void t10VerifiedValidStoredAddressEmailOmittedSendsNoMail() throws Exception {
		UUID uuid = user("signup-" + suffix() + "@example.com", true);
		userService.parsePostSignupData(uuid, true, false, null);
		assertTrue(policiesAccepted(row(uuid)));
		verify(emailService, never()).sendEmail(any(), any(), any(), any());
	}

	// t11: an unverified valid stored address: saved with a challenge, the mail sent after the commit
	@Test
	void t11UnverifiedValidStoredAddressIsMailedAfterCommit() throws Exception {
		String stored = "signup-" + suffix() + "@example.com";
		UUID uuid = user(stored, false);
		AtomicReference<Boolean> flagAtSend = new AtomicReference<>();
		AtomicReference<String> challengeAtSend = new AtomicReference<>();
		doAnswer(inv -> {
			User committed = row(uuid);
			flagAtSend.set(policiesAccepted(committed));
			challengeAtSend.set(challengeOf(committed, stored));
			return true;
		}).when(emailService).sendEmail(any(), anyString(), anyString(), anyString());

		User ret = userService.parsePostSignupData(uuid, true, false, stored);
		assertTrue(policiesAccepted(ret));
		User after = row(uuid);
		assertTrue(policiesAccepted(after));
		assertNotNull(challengeOf(after, stored));
		verify(emailService, times(1)).sendEmail(eq(List.of(stored)), anyString(), anyString(), anyString());
		assertEquals(Boolean.TRUE, flagAtSend.get());
		assertNotNull(challengeAtSend.get());
		assertEquals(challengeOf(after, stored), challengeAtSend.get());
	}

	// t12: a failed send (false, or an exception) says so and leaves the account saved with its challenge
	@Test
	void t12AFailedSendKeepsTheSaveAndSaysSo() throws Exception {
		String storedA = "signup-" + suffix() + "@example.com";
		UUID a = user(storedA, false);
		doReturn(false).when(emailService).sendEmail(any(), any(), any(), any());
		assertEquals(UserService.SIGNUP_VERIFICATION_SEND_FAILED, refused(a, true, storedA).getMessage());
		User afterA = row(a);
		assertTrue(policiesAccepted(afterA));
		assertNotNull(challengeOf(afterA, storedA));

		String storedB = "signup-" + suffix() + "@example.com";
		UUID b = user(storedB, false);
		doThrow(new RuntimeException("smtp")).when(emailService).sendEmail(any(), any(), any(), any());
		assertEquals(UserService.SIGNUP_VERIFICATION_SEND_FAILED, refused(b, true, storedB).getMessage());
		User afterB = row(b);
		assertTrue(policiesAccepted(afterB));
		assertNotNull(challengeOf(afterB, storedB));
	}

	// t16: an INACTIVE account stays INACTIVE; only the flag and the marketing choice change
	@Test
	void t16StatusAndEveryOtherFieldAreKept() throws Exception {
		String stored = "signup-" + suffix() + "@example.com";
		UUID uuid = user(stored, true);
		userService.softDeleteUser(uuid, WhoUpdated.getAutoWhoUpdated());
		User before = row(uuid);
		assertEquals(UserStatus.INACTIVE, UserData.dataFromRecord(before).getStatus());

		userService.parsePostSignupData(uuid, true, true, stored);

		User after = row(uuid);
		UserData afterData = UserData.dataFromRecord(after);
		assertTrue(afterData.isPoliciesAccepted());
		assertEquals(UserStatus.INACTIVE, afterData.getStatus());
		UserData expected = UserData.dataFromRecord(before);
		expected.setPoliciesAccepted(true);
		expected.setAcceptMarketingOnEmail(stored, true);
		assertEquals(withoutWhoUpdated(Utils.dataToRecord(expected)), withoutWhoUpdated(Utils.dataToRecord(afterData)));
		assertEquals(Boolean.TRUE, emailEntry(after, stored).get(CommonVariables.IS_ACCEPT_MARKETING));
		verify(emailService, never()).sendEmail(any(), any(), any(), any());
	}

	/** The who-updated stamp every audited save writes (WhoUpdated.injectWhoUpdatedData), not record content. */
	private static final Set<String> WHO_UPDATED_KEYS = Set.of("createdType", "lastUpdatedBy", "lastUpdatedIp",
			"updatedDate");

	private static Map<String, Object> withoutWhoUpdated(Map<String, Object> record) {
		Map<String, Object> m = new HashMap<>(record);
		m.keySet().removeAll(WHO_UPDATED_KEYS);
		return m;
	}

	// t17: a change another transaction commits while the call waits at the row lock is kept
	@Test
	void t17AWriteCommittedBeforeTheLockIsKept() throws Exception {
		String stored = "signup-" + suffix() + "@example.com";
		UUID uuid = user(stored, true);
		String renamed = "renamed-" + suffix();
		ExecutorService pool = Executors.newSingleThreadExecutor();
		try {
			AtomicReference<Future<User>> call = new AtomicReference<>();
			new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
				User locked = userRepository.findByIdWriteLocked(uuid).orElseThrow();
				UserData ud = UserData.updateUserData(UserData.dataFromRecord(locked), null, renamed, null, null, null);
				locked.setRecordData(Utils.dataToRecord(ud));
				userRepository.save(locked);
				Integer pid = jdbcTemplate.queryForObject("select pg_backend_pid()", Integer.class);
				call.set(pool.submit(() -> userService.parsePostSignupData(uuid, true, false, stored)));
				awaitWaiterBehind(pid);
			});
			User ret = call.get().get(30, TimeUnit.SECONDS);
			assertTrue(policiesAccepted(ret));
		} finally {
			pool.shutdownNow();
		}
		User after = row(uuid);
		assertEquals(renamed, UserData.dataFromRecord(after).getName());
		assertTrue(policiesAccepted(after));
	}

	/** Polls, on a connection of its own, until a transaction waits on the one the backend pid holds; 10 s at most. */
	private void awaitWaiterBehind(int holderPid) {
		String sql = "select count(*) from pg_locks w join pg_locks h on h.locktype = 'transactionid'"
				+ " and h.transactionid = w.transactionid and h.granted where not w.granted and h.pid = ?";
		long deadline = System.currentTimeMillis() + 10_000;
		try (Connection c = dataSource.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
			ps.setInt(1, holderPid);
			while (System.currentTimeMillis() < deadline) {
				try (ResultSet rs = ps.executeQuery()) {
					if (rs.next() && rs.getLong(1) >= 1) return;
				}
				Thread.sleep(50);
			}
		} catch (Exception e) {
			throw new IllegalStateException("lock poll failed", e);
		}
		throw new AssertionError("parsePostSignupData never waited behind the test transaction");
	}

	// t18: the rate limit refuses a second mail at once and writes nothing
	@Test
	void t18TheRateLimitRefusesAndWritesNothing() throws Exception {
		String stored = "signup-" + suffix() + "@example.com";
		UUID uuid = user(stored, false);
		userService.parsePostSignupData(uuid, true, false, stored);
		Snap afterFirst = snap(uuid);
		assertEquals(RATE_LIMITED, refused(uuid, true, stored).getMessage());
		assertNothingWritten(uuid, afterFirst);
		verify(emailService, times(1)).sendEmail(any(), any(), any(), any());
	}
}
