/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.core.LogEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.postgresql.util.PSQLException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import graphql.GraphQLError;
import io.reliza.common.LogSafe;
import io.reliza.common.Utils;
import io.reliza.model.Committer;
import io.reliza.model.CommitterData;
import io.reliza.model.WhoUpdated;
import io.reliza.repositories.CommitterRepository;
import io.reliza.ws.App;
import io.reliza.ws.GraphQLExceptionHandlers;
import io.reliza.ws.oss.TestInitializer;

/**
 * FDAW-364 architecture round 2, 4.3 cases 19 and 20: a committer's e-mail address reaches neither the GraphQL
 * handlers' log lines nor Hibernate's SQL error logger, through the "already claimed" exception text (F-1) or the
 * Postgres unique-key detail (F-2, {@code logServerErrorDetail=false} in application.yaml). Not transactional: case
 * 20's violation fires at the repository's own commit.
 */
@ExtendWith(SpringExtension.class)
@SpringBootTest(classes = {App.class})
public class AddressLogIntegrationTest {

	private static final String HIBERNATE_SQL_ERRORS = "org.hibernate.orm.jdbc.error";
	private static final WhoUpdated WU = WhoUpdated.getTestWhoUpdated();

	@Autowired private TestInitializer testInitializer;
	@Autowired private CommitterService committerService;
	@Autowired private CommitterRepository committerRepository;

	private final GraphQLExceptionHandlers handlers = new GraphQLExceptionHandlers();

	private static String address() {
		byte[] b = new byte[4];
		ThreadLocalRandom.current().nextBytes(b);
		return "fdaw364-" + HexFormat.of().formatHex(b) + "@example.com";
	}

	/** As UpsertOrgScopingIntegrationTest.committerInput builds a committer seed. */
	private static CommitterData seed(UUID org, String email, List<String> aliases) {
		Map<String, Object> input = new HashMap<>();
		if (aliases != null) input.put("aliases", aliases);
		input.put("org", org.toString());
		input.put("name", "Committer " + email);
		input.put("email", email);
		return Utils.OM.convertValue(input, CommitterData.class);
	}

	private static String text(List<LogEvent> events) {
		return events.stream().map(e -> e.getLoggerName() + " " + e.getLevel() + " " + e.getMessage().getFormattedMessage())
				.toList().toString();
	}

	@Test
	public void case19AlreadyClaimedTextIsMaskedAndTheStackIsKept() throws Exception {
		UUID org = testInitializer.obtainOrganization().getUuid();
		String addr = address();
		CommitterData first = committerService.upsert(seed(org, addr, null), WU);
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
				() -> committerService.upsert(seed(org, "other-" + addr, List.of(addr)), WU));
		assertEquals("Email " + LogSafe.address(addr) + " is already claimed by committer " + first.getUuid(),
				ex.getMessage());
		assertFalse(ex.getMessage().contains(addr), ex.getMessage());

		try (FaultLogCapture capture = new FaultLogCapture(GraphQLExceptionHandlers.class)) {
			GraphQLError answer = handlers.handleIllegalArgument(ex, null);
			assertTrue(answer.getMessage().startsWith("Internal server error (ref "), answer.getMessage());
			List<LogEvent> errors = capture.events().stream().filter(e -> e.getLevel() == Level.ERROR).toList();
			assertEquals(1, errors.size(), text(capture.events()));
			assertTrue(errors.get(0).getMessage().getFormattedMessage().matches("Unhandled server error \\[ref [0-9a-f]{8}\\]"),
					errors.get(0).getMessage().getFormattedMessage());
			assertSame(ex, errors.get(0).getThrown());
			assertFalse(capture.hits(LogSafe.address(addr)).isEmpty(), "the masked form did not reach the log");
			assertTrue(capture.hits(addr).isEmpty(), text(capture.events()));
		}
	}

	@Test
	public void case20UniqueKeyDetailStaysOutOfTheApplicationLog() throws Exception {
		UUID org = testInitializer.obtainOrganization().getUuid();
		String addr = address();
		committerService.upsert(seed(org, addr, null), WU);
		Committer dup = new Committer();
		dup.setRecordData(Utils.dataToRecord(seed(org, addr, null)));

		try (FaultLogCapture capture = new FaultLogCapture(HIBERNATE_SQL_ERRORS, GraphQLExceptionHandlers.class.getName())) {
			DataIntegrityViolationException ex = assertThrows(DataIntegrityViolationException.class,
					() -> committerRepository.save(dup));
			handlers.handleDataIntegrity(ex, null);

			List<LogEvent> events = capture.events();
			assertTrue(events.stream().anyMatch(e -> HIBERNATE_SQL_ERRORS.equals(e.getLoggerName())
					&& e.getMessage().getFormattedMessage().contains("committers_org_email")), text(events));
			List<LogEvent> warns = events.stream().filter(e -> e.getLevel() == Level.WARN
					&& "Data integrity violation".equals(e.getMessage().getFormattedMessage())).toList();
			assertEquals(1, warns.size(), text(events));
			assertSame(ex, warns.get(0).getThrown());
			assertTrue(capture.hits(addr).isEmpty(), text(events));
			assertTrue(capture.hits("Detail:").isEmpty(), text(events));

			// control: the address was on the wire, and the driver keeps it on the exception
			PSQLException psql = null;
			for (Throwable t = ex; t != null && psql == null; t = t.getCause() == t ? null : t.getCause()) {
				if (t instanceof PSQLException p) psql = p;
			}
			assertNotNull(psql, "no PSQLException in the cause chain");
			assertNotNull(psql.getServerErrorMessage());
			assertTrue(psql.getServerErrorMessage().getDetail().contains(addr), psql.getServerErrorMessage().getDetail());
		}
	}
}
