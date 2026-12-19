/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import io.reliza.common.CommonVariables.OauthType;
import io.reliza.exceptions.AccountRefusedException;
import io.reliza.exceptions.AccountRefusedException.AccountRefusalKind;
import io.reliza.model.User;
import io.reliza.model.UserData;
import io.reliza.model.WhoUpdated;
import io.reliza.repositories.UserRepository;
import io.reliza.ws.App;

/**
 * A sign-in to a deactivated account is refused with the DEACTIVATED reason and its text, whether the
 * identity provider sends the account's own subject or only its email, and creates no account. After
 * reactivation the same sign-in resolves to the same account.
 */
@SpringBootTest(classes = {App.class})
public class ResolveUserDeactivatedTest {

	private static final WhoUpdated WU = WhoUpdated.getTestWhoUpdated();

	@Autowired private UserService userService;
	@Autowired private UserRepository userRepository;

	private static String tag() {
		return UUID.randomUUID().toString().substring(0, 8);
	}

	private static String emailOf(String tag) {
		return "deactivated-" + tag + "@sso.io";
	}

	private static String subOf(String tag) {
		return "deactivated-sub-" + tag;
	}

	private static JwtAuthenticationToken jwt(String sub, String email) {
		Jwt j = Jwt.withTokenValue("t").header("alg", "none").subject(sub)
				.claim("sub", sub).claim("email", email).claim("name", "Deactivated " + sub)
				.claim("groups", List.of()).build();
		return new JwtAuthenticationToken(j, List.of());
	}

	/** An account with the tag's subject and email, deactivated. */
	private UUID deactivatedAccount(String t) throws Exception {
		User u = userService.createUser("Deactivated " + t, emailOf(t), true, List.of(), subOf(t),
				OauthType.RELIZA_KEYCLOAK_OWN, WU);
		userService.softDeleteUser(u.getUuid(), WU);
		return u.getUuid();
	}

	private static void assertDeactivatedRefusal(AccountRefusedException e) {
		assertEquals("LICENSE_SEAT_REFUSED", e.getErrorCode());
		assertEquals(AccountRefusalKind.DEACTIVATED, e.getReason());
		assertEquals(AccountRefusedException.DEACTIVATED_TEXT, e.getMessage());
	}

	@Test
	public void refusedAsDeactivatedBySubject() throws Exception {
		String t = tag();
		deactivatedAccount(t);
		AccountRefusedException e = assertThrows(AccountRefusedException.class,
				() -> userService.resolveUser(jwt(subOf(t), emailOf(t))));
		assertDeactivatedRefusal(e);
		assertEquals(1, userRepository.findAnyUserByEmail(emailOf(t)).size(), "no second account");
	}

	@Test
	public void refusedAsDeactivatedByEmailUnderAnotherSubject() throws Exception {
		String t = tag();
		deactivatedAccount(t);
		AccountRefusedException e = assertThrows(AccountRefusedException.class,
				() -> userService.resolveUser(jwt("another-" + subOf(t), emailOf(t))));
		assertDeactivatedRefusal(e);
		assertEquals(1, userRepository.findAnyUserByEmail(emailOf(t)).size(), "no second account");
	}

	@Test
	public void resolvesToTheSameAccountAfterReactivation() throws Exception {
		String t = tag();
		UUID uuid = deactivatedAccount(t);
		userService.reactivateUser(uuid, WU);
		UserData ud = userService.resolveUser(jwt(subOf(t), emailOf(t)));
		assertEquals(uuid, ud.getUuid());
	}
}
