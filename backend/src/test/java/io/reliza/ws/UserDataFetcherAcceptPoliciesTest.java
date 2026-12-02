/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import io.reliza.exceptions.RelizaException;
import io.reliza.model.UserData;
import io.reliza.service.UserService;

/**
 * SAFE-38 t13 (REQ-3804): a refusal of parsePostSignupData leaves acceptUserPolicies as the same RelizaException,
 * so the client reads its text from handleReliza instead of "Internal server error".
 */
@ExtendWith(MockitoExtension.class)
class UserDataFetcherAcceptPoliciesTest {

	@Mock private UserService userService;
	@InjectMocks private UserDataFetcher fetcher;

	@BeforeEach
	void ownSecurityContext() {
		SecurityContext ctx = SecurityContextHolder.createEmptyContext();
		ctx.setAuthentication(mock(JwtAuthenticationToken.class));
		SecurityContextHolder.setContext(ctx);
	}

	@Test
	void aSignupRefusalPropagatesUnwrapped() throws Exception {
		UUID userUuid = UUID.randomUUID();
		UserData ud = mock(UserData.class);
		when(ud.getUuid()).thenReturn(userUuid);
		when(userService.resolveUser(any())).thenReturn(ud);
		RelizaException refusal = new RelizaException(UserService.SIGNUP_EMAIL_INVALID);
		when(userService.parsePostSignupData(eq(userUuid), anyBoolean(), anyBoolean(), any())).thenThrow(refusal);

		RelizaException thrown = assertThrows(RelizaException.class,
				() -> fetcher.acceptUserPolicies(true, false, "signup@example.local"));
		assertSame(refusal, thrown);
	}
}
