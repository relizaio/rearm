/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.ZonedDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.stream.Collectors;

import org.hibernate.Session;
import org.hibernate.engine.spi.EntityKey;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.orm.jpa.support.OpenEntityManagerInViewInterceptor;
import org.springframework.web.context.request.ServletWebRequest;

import io.reliza.model.AgentBoardData;
import io.reliza.model.AgentSessionUsage;
import io.reliza.model.AgentTaskData;
import io.reliza.model.ModelOntologyData;
import io.reliza.model.PricingEntry.PricingSelector;
import io.reliza.model.PricingEntry.PricingSelector.ReasoningMatch;
import io.reliza.model.RearmSpecificationType;
import io.reliza.model.Release;
import io.reliza.model.SessionUsageHosting;
import io.reliza.model.SessionUsageSource;
import io.reliza.service.AgentSessionUsageService;
import io.reliza.service.AgentSessionUsageService.UsageLine;
import io.reliza.service.AgentSessionUsageService.UsageReport;
import io.reliza.service.AgentTaskService.BoardSnapshot;
import io.reliza.service.AgentTaskService.TaskSnapshot;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.PersistenceContext;

/**
 * The snapshot's spend per task (TPF-279, T-1427 and T-1428): read from one projection of the board's
 * task-attributed usage rows and priced by the unchanged {@code costOf}, so every task's figure equals both
 * unchanged paths, for every selector pricing reads; and neither snapshot read leaves an entity behind.
 */
@SpringBootTest(classes = {App.class})
public class BoardSnapshotSpendIntegrationTest extends BoardSnapshotTestBase {

	@Autowired private AgentSessionUsageService usageService;
	@Autowired private EntityManagerFactory emf;
	@PersistenceContext private EntityManager entityManager;

	/** The rows and tasks of T-1427, with the figure each task must show. */
	private record SpendBoard(Rig r, Map<String, AgentTaskData> tasks, Map<String, Long> expected) {}

	private AgentSessionUsage row(Rig r, AgentTaskData t, ModelOntologyData m) {
		return usageRow(r, null == t ? null : t.getUuid(), m.getUuid());
	}

	/** A report through the service, for the selectors the report itself writes (hosting, reasoning level). */
	private void report(Rig r, AgentTaskData t, ModelOntologyData m, SessionUsageHosting hosting,
			String reasoningLevel, long input, long output) throws Exception {
		usageService.report(agentSessionService.getSessionData(r.session().getUuid()).orElseThrow(),
				new UsageReport(r.session().getUuid(), null, SEQ.incrementAndGet(), SessionUsageSource.TRANSCRIPT,
						ZonedDateTime.now().minusMinutes(1), ZonedDateTime.now(), 1, 1, 60, reasoningLevel,
						t.getUuid(), Map.of("payload", "raw"),
						List.of(new UsageLine(m.getName(), hosting, null, 1, input, output, 0, 0, null, 100L, 100L,
								null))), WU);
	}

	private SpendBoard spendBoard() throws Exception {
		Rig r = rig();
		Map<String, AgentTaskData> tasks = new LinkedHashMap<>();
		Map<String, Long> expected = new LinkedHashMap<>();
		// Model A: cache reads at 0.3 micros a token, so rounding per row shows; a long-context entry, a variant
		// entry and a reasoning rate. Model B: one micro per input token.
		ModelOntologyData a = model(r,
				price(1_000_000L, 2_000_000L, 300_000L, 5_000_000L, null),
				price(2_000_000L, 4_000_000L, 600_000L, null, new PricingSelector(200_000L, null, null, null, null)),
				price(3_000_000L, null, null, null, new PricingSelector(null, "1m", null, null, null)));
		ModelOntologyData b = model(r, price(1_000_000L, 0L, 0L, null, null));
		ModelOntologyData unpriced = model(r);
		ModelOntologyData synthetic = modelOntologyService.syntheticModel(r.org().getUuid(), WU);

		// P: three rows of 2 cache-read tokens: 1 + 1 + 1, where the summed tokens would give 2
		AgentTaskData p = task(r, null);
		for (int i = 0; i < 3; i++) {
			AgentSessionUsage u = row(r, p, a);
			u.setCacheReadTokens(2);
			usageRepository.save(u);
		}
		tasks.put("P", p);
		expected.put("P", 3L);
		// Q: a row above the long-context threshold and one below it
		AgentTaskData q = task(r, null);
		AgentSessionUsage above = row(r, q, a);
		above.setInputTokens(1000);
		above.setMaxRequestContextTokens(250_000);
		above.setMinRequestContextTokens(240_000);
		usageRepository.save(above);
		AgentSessionUsage below = row(r, q, b);
		below.setInputTokens(1000);
		below.setMaxRequestContextTokens(1000);
		usageRepository.save(below);
		tasks.put("Q", q);
		expected.put("Q", 3000L);
		// V: variants that select the more specific entry
		AgentTaskData v = task(r, null);
		AgentSessionUsage variant = row(r, v, a);
		variant.setInputTokens(1000);
		variant.getRecordData().put("variants", new LinkedHashMap<>(Map.of("contextVariant", "1m")));
		usageRepository.save(variant);
		tasks.put("V", v);
		expected.put("V", 3000L);
		// W: reasoning tokens on a model with a reasoning rate
		AgentTaskData w = task(r, null);
		AgentSessionUsage reasoning = row(r, w, a);
		reasoning.getRecordData().put("reasoningTokens", 1000L);
		usageRepository.save(reasoning);
		tasks.put("W", w);
		expected.put("W", 5000L);
		// N: a model without a price and the synthetic one, both 0
		AgentTaskData n = task(r, null);
		AgentSessionUsage noPrice = row(r, n, unpriced);
		noPrice.setInputTokens(1000);
		usageRepository.save(noPrice);
		AgentSessionUsage placeholder = row(r, n, synthetic);
		placeholder.setInputTokens(1000);
		usageRepository.save(placeholder);
		tasks.put("N", n);
		expected.put("N", 0L);
		// the coordinator seat's row: no task, in no task's figure
		AgentSessionUsage seat = row(r, null, a);
		seat.setInputTokens(1_000_000);
		usageRepository.save(seat);
		// C: a coordinator share and no row
		AgentTaskData c = task(r, null);
		AgentTaskData cd = reload(c);
		cd.setCoordinatorEstimateMicros(777L);
		agentTaskService.saveData(cd, WU);
		tasks.put("C", c);
		expected.put("C", 777L);
		// Z: neither
		AgentTaskData z = task(r, null);
		tasks.put("Z", z);
		expected.put("Z", 0L);

		// D: a row dated one minute before the end of an older price entry (round 2, F-1)
		ZonedDateTime boundary = ZonedDateTime.now().minusDays(30);
		ModelOntologyData dated = model(r,
				price(boundary.minusDays(30), boundary, 2_000_000L, 0L, 0L, null, null),
				price(boundary, null, 5_000_000L, 0L, 0L, null, null));
		AgentTaskData dTask = task(r, null);
		AgentSessionUsage old = row(r, dTask, dated);
		old.setInputTokens(1000);
		old.setReportedAt(boundary.minusMinutes(1));
		usageRepository.save(old);
		tasks.put("D", dTask);
		expected.put("D", 2000L);
		// H: a row hosted on BEDROCK, with a base entry and a BEDROCK entry
		ModelOntologyData hosted = model(r, price(1_000_000L, 0L, 0L, null, null),
				price(3_000_000L, 0L, 0L, null, new PricingSelector(null, null, null, SessionUsageHosting.BEDROCK, null)));
		AgentTaskData hTask = held(r);
		report(r, hTask, hosted, SessionUsageHosting.BEDROCK, null, 1000, 0);
		tasks.put("H", hTask);
		expected.put("H", 3000L);
		// R: a row reported with reasoningLevel high, with a base entry and a reasoning-ON entry
		ModelOntologyData reasoned = model(r, price(0L, 1_000_000L, 0L, null, null),
				price(0L, 4_000_000L, 0L, null, new PricingSelector(null, null, null, null, ReasoningMatch.ON)));
		AgentTaskData rTask = held(r);
		report(r, rTask, reasoned, null, "high", 0, 1000);
		tasks.put("R", rTask);
		expected.put("R", 4000L);
		return new SpendBoard(r, tasks, expected);
	}

	/** T-1427: every task's spend equals both unchanged paths and its literal, the coordinator rows left out. */
	@Test
	public void theNarrowReadPricesEveryTaskAsTheFullReadDoes() throws Exception {
		SpendBoard sb = spendBoard();
		AgentBoardData board = board(sb.r());
		BoardSnapshot snap = agentTaskService.snapshot(board);
		Map<UUID, Long> served = new LinkedHashMap<>();
		for (TaskSnapshot ts : snap.tasks()) {
			assertNotNull(ts.spentMicros(), "never null: " + ts.task().getUuid());
			served.put(ts.task().getUuid(), ts.spentMicros());
		}
		long sum = 0;
		for (Map.Entry<String, AgentTaskData> en : sb.tasks().entrySet()) {
			long want = sb.expected().get(en.getKey());
			UUID t = en.getValue().getUuid();
			assertEquals(want, served.get(t), "the snapshot, task " + en.getKey());
			assertOracles(board, en.getValue(), want, "task " + en.getKey());
			sum += served.get(t);
		}
		assertEquals(sb.tasks().size(), snap.tasks().size());
		assertEquals(3 + 3000 + 3000 + 5000 + 0 + 777 + 0 + 2000 + 3000 + 4000, sum,
				"the coordinator row's million micros are in no task");
		assertTrue(budgetService.boardSpend(board).boardCost() >= 1_000_000, "while the board total counts it");
	}

	private <T> T inView(Callable<T> call) throws Exception {
		OpenEntityManagerInViewInterceptor interceptor = new OpenEntityManagerInViewInterceptor();
		interceptor.setEntityManagerFactory(emf);
		ServletWebRequest web = new ServletWebRequest(new MockHttpServletRequest());
		interceptor.preHandle(web);
		try {
			return call.call();
		} finally {
			interceptor.afterCompletion(web, null);
		}
	}

	private Set<String> loadedEntities() {
		return entityManager.unwrap(Session.class).getStatistics().getEntityKeys().stream()
				.map(k -> ((EntityKey) k).getEntityName()).collect(Collectors.toSet());
	}

	/** T-1428: in one request's EntityManager the snapshot loads no release and no usage entity. */
	@Test
	public void theSnapshotLoadsNoReleaseOrUsageEntityIntoTheRequest() throws Exception {
		SpendBoard sb = spendBoard();
		AgentTaskData p = sb.tasks().get("P");
		link(p, List.of(document(sb.r(), RearmSpecificationType.ARCHITECTURE),
				document(sb.r(), RearmSpecificationType.THREAT_MODEL)));
		String release = Release.class.getName();
		String usage = AgentSessionUsage.class.getName();
		inView(() -> {
			BoardSnapshot snap = agentTaskService.snapshot(board(sb.r()));
			assertEquals(2, snap.tasks().stream().filter(ts -> ts.task().getUuid().equals(p.getUuid()))
					.findFirst().orElseThrow().latestDocuments().size());
			Set<String> loaded = loadedEntities();
			assertFalse(loaded.contains(release), "no release entity: " + loaded);
			assertFalse(loaded.contains(usage), "no usage entity: " + loaded);
			List<AgentSessionUsage> rows = usageRepository.findByTask(p.getUuid());
			assertEquals(3, rows.size());
			for (AgentSessionUsage u : rows) {
				assertTrue(u.getRecordData().containsKey("raw"), "the managed row is the stored one, raw included");
			}
			return null;
		});
	}
}
