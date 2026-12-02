/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import io.reliza.model.AnalysisJustification;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AnalysisState;
import io.reliza.model.ProposalStatus;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.service.ImportAuthorityTestBase;
import io.reliza.service.VexImportAuthorityReportService.VexImportAuthorityReport;

/**
 * SAFE-1 design 4.2 item 18, the gate of {@code vexImportAuthorityReport} (REQ-111): org admins only.
 * An organization READ_WRITE user (with Finding Analysis write) and a component ADMIN user are
 * refused; an organization ADMIN user is answered.
 */
class VexImportAuthorityReportGateTest extends ImportAuthorityTestBase {

	@Autowired private VexStatementProposalDataFetcher fetcher;

	/** Installs a JWT security context whose user resolves to {@code user}. */
	private void signedInAs(UserData user) {
		doReturn(Optional.of(user)).when(userService).getUserDataByAuth(any());
		Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject("safe1-report-gate").build();
		SecurityContext ctx = SecurityContextHolder.createEmptyContext();
		ctx.setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
		SecurityContextHolder.setContext(ctx);
	}

	@Test
	void onlyAnOrganizationAdminIsAnswered() throws Exception {
		World w = world();
		UUID org = w.org().getUuid();
		UUID row = seedOld(proposalData(org, AnalysisScope.ORG, org, AnalysisState.NOT_AFFECTED,
				AnalysisJustification.CODE_NOT_REACHABLE), ProposalStatus.ACCEPTED, api(UUID.randomUUID()));

		UserData orgWriter = member(w.org(), PermissionScope.ORGANIZATION, org, PermissionType.READ_WRITE, FAW);
		signedInAs(orgWriter);
		assertThrows(AccessDeniedException.class, () -> fetcher.vexImportAuthorityReport(org, false),
				"organization READ_WRITE");
		assertThrows(AccessDeniedException.class, () -> fetcher.vexImportAuthorityReport(org, true),
				"organization READ_WRITE, includeHeld");

		UserData componentAdmin = member(w.org(), PermissionScope.COMPONENT, w.a().getUuid(), PermissionType.ADMIN,
				FAW);
		signedInAs(componentAdmin);
		assertThrows(AccessDeniedException.class, () -> fetcher.vexImportAuthorityReport(org, false),
				"component ADMIN");

		signedInAs(orgAdmin(w.org()));
		VexImportAuthorityReport report = fetcher.vexImportAuthorityReport(org, null);
		assertFalse(report.truncated());
		assertEquals(List.of(row), report.rows().stream().map(r -> r.proposal()).toList());
	}
}
