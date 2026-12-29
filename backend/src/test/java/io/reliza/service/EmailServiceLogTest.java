/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.core.LogEvent;
import org.junit.jupiter.api.Test;
import org.springframework.mail.MailSendException;

import com.sendgrid.Response;

import io.reliza.model.SystemInfoData.EmailSendType;
import io.reliza.model.SystemInfoData.SmtpProps;
import jakarta.mail.Address;
import jakarta.mail.MessagingException;
import jakarta.mail.SendFailedException;
import jakarta.mail.internet.InternetAddress;

/**
 * FDAW-364 architecture round 2, 4.2 cases 12 to 18: the mail send log lines of {@link EmailService} write no
 * address, no local part and no exception object. Plain JUnit and Mockito, no Spring, no mail server.
 */
class EmailServiceLogTest {

	private static final String ADDRESS = "alice.smith@example.com";
	private static final String MASKED = "[7dcd3a39]@example.com";

	/** Runs {@code call} inside a capture on EmailService's logger, checks the three common checks, returns the events. */
	private static Captured capture(BooleanSupplier call) {
		try (FaultLogCapture capture = new FaultLogCapture(EmailService.class)) {
			boolean answer = call.getAsBoolean();
			List<LogEvent> events = capture.events();
			assertTrue(capture.hits(ADDRESS).isEmpty(), "the address reached the log: " + text(events));
			assertTrue(capture.hits("alice.smith").isEmpty(), "the local part reached the log: " + text(events));
			for (LogEvent e : events) assertNull(e.getThrown(), "an exception object was logged: " + text(events));
			return new Captured(answer, events);
		}
	}

	private record Captured(boolean answer, List<LogEvent> events) {
		LogEvent only(Level level) {
			List<LogEvent> at = events.stream().filter(e -> e.getLevel() == level).toList();
			assertEquals(1, at.size(), level + " events: " + text(events));
			return at.get(0);
		}
	}

	private static String text(List<LogEvent> events) {
		return events.stream().map(e -> e.getLevel() + " " + e.getMessage().getFormattedMessage()).toList().toString();
	}

	private static String message(LogEvent e) {
		return e.getMessage().getFormattedMessage();
	}

	@Test
	void case12SmtpFailureIsLoggedAsAMaskedChain() throws Exception {
		MailSendException ex = new MailSendException(Map.of("m", new SendFailedException("Invalid Addresses",
				new MessagingException("550 5.1.1 <" + ADDRESS + ">: Recipient address rejected"), new Address[0],
				new Address[0], new Address[] { new InternetAddress(ADDRESS) })));
		Captured c = capture(() -> EmailService.smtpFailed("plain", ex));
		assertFalse(c.answer());
		String m = message(c.only(Level.ERROR));
		assertTrue(m.startsWith("SMTP plain send failed: org.springframework.mail.MailSendException"), m);
		assertTrue(m.contains("550 5.1.1"), m);
		assertTrue(m.contains(MASKED), m);
	}

	@Test
	void case13SendgridErrorBodyIsMasked() {
		Captured c = capture(() -> EmailService.sendgridAnswered("plain",
				new Response(400, "{\"errors\":[{\"message\":\"bad to: " + ADDRESS + "\"}]}", Map.of())));
		assertFalse(c.answer());
		String m = message(c.only(Level.ERROR));
		assertTrue(m.contains("returned 400"), m);
		assertTrue(m.contains(MASKED), m);
	}

	@Test
	void case14SendgridAcceptedIsOneInfoLine() {
		Captured c = capture(() -> EmailService.sendgridAnswered("multipart",
				new Response(202, "", Map.of("X-Message-Id", "abc123"))));
		assertTrue(c.answer());
		assertEquals(1, c.events().size(), text(c.events()));
		assertEquals("SendGrid multipart send accepted: status 202, message id abc123", message(c.only(Level.INFO)));
	}

	@Test
	void case15SendgridClientFailureIsMasked() {
		Captured c = capture(() -> EmailService.sendgridFailed("multipart", new IOException("refused for " + ADDRESS)));
		assertFalse(c.answer());
		String m = message(c.only(Level.ERROR));
		assertTrue(m.startsWith("SendGrid multipart send failed: java.io.IOException"), m);
		assertTrue(m.contains(MASKED), m);
	}

	/** An EmailService whose SMTP settings point at a local port nothing listens on. */
	private static EmailService refusingSmtp() throws IOException {
		int port;
		try (ServerSocket s = new ServerSocket(0)) {
			port = s.getLocalPort();
		}
		EmailService service = new EmailService();
		service.systemInfoService = mock(SystemInfoService.class);
		service.brandingService = mock(BrandingService.class);
		when(service.systemInfoService.getEmailSendType()).thenReturn(EmailSendType.SMTP);
		when(service.systemInfoService.getSmtpProps())
				.thenReturn(new SmtpProps("user", "pass", "127.0.0.1", port, false, false, null));
		when(service.systemInfoService.getFromEmail()).thenReturn("noreply@example.com");
		when(service.brandingService.current()).thenReturn(BrandingTestFixtures.DEFAULT);
		return service;
	}

	@Test
	void case16WholePlainSmtpPath() throws Exception {
		EmailService service = refusingSmtp();
		Captured c = capture(() -> service.sendEmail(List.of(ADDRESS), "s", "text/html", "<p>b</p>"));
		assertFalse(c.answer());
		String m = message(c.only(Level.ERROR));
		assertTrue(m.startsWith("SMTP plain send failed: org.springframework.mail.MailSendException"), m);
	}

	@Test
	void case17WholeMultipartSmtpPath() throws Exception {
		EmailService service = refusingSmtp();
		Captured c = capture(() -> service.sendMultipartEmail(List.of(ADDRESS), "s", "<p>b</p>", "b"));
		assertFalse(c.answer());
		String m = message(c.only(Level.ERROR));
		assertTrue(m.startsWith("SMTP multipart send failed: org.springframework.mail.MailSendException"), m);
	}

	@Test
	void case18SourceLogsNoExceptionObjectAndNoUnmaskedBody() throws IOException {
		String src = Files.readString(Path.of("src/main/java/io/reliza/service/EmailService.java"));
		Matcher logged = Pattern.compile("log\\.\\w+\\([^;]*,\\s*ex?\\s*\\)\\s*;", Pattern.DOTALL).matcher(src);
		assertFalse(logged.find(), () -> "an exception object is logged: " + logged.group());
		int bodies = 0;
		for (int at = src.indexOf("getBody()"); at >= 0; at = src.indexOf("getBody()", at + 1)) bodies++;
		Matcher masked = Pattern.compile("LogSafe\\.masked\\(\\w+\\.getBody\\(\\)\\)").matcher(src);
		int maskedBodies = 0;
		while (masked.find()) maskedBodies++;
		assertTrue(bodies > 0, "no getBody() read: the guard checks nothing");
		assertEquals(bodies, maskedBodies, "a getBody() outside LogSafe.masked(");
	}
}
