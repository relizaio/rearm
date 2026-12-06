/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import io.reliza.model.AgentTaskData;
import io.reliza.model.RearmSpecificationType;
import io.reliza.model.ReleaseData;
import io.reliza.repositories.ReleaseRepository.DocumentMark;
import io.reliza.service.AgentDocumentService;
import io.reliza.service.AgentDocumentService.PublishRequest;
import io.reliza.service.AgentTaskService.BoardSnapshot;
import io.reliza.service.AgentTaskService.TaskSnapshot;
import io.reliza.service.StatementCounter;
import jakarta.persistence.EntityManagerFactory;

/**
 * The snapshot's newest document per type (TPF-279, T-1425 and T-1426): read from one projection of the linked
 * releases, with today's loop kept, so every task's list equals the per-release read it replaces, order included.
 */
@SpringBootTest(classes = {App.class})
public class BoardSnapshotDocumentsIntegrationTest extends BoardSnapshotTestBase {

	private static final RearmSpecificationType X = RearmSpecificationType.ARCHITECTURE;
	private static final RearmSpecificationType Y = RearmSpecificationType.THREAT_MODEL;
	private static final String DOCS = "https://github.com/acme/snap-docs";

	@Autowired private AgentDocumentService agentDocumentService;
	@Autowired private EntityManagerFactory emf;

	private Map<UUID, List<UUID>> latest(BoardSnapshot snap) {
		Map<UUID, List<UUID>> out = new LinkedHashMap<>();
		for (TaskSnapshot ts : snap.tasks()) out.put(ts.task().getUuid(), ts.latestDocuments());
		return out;
	}

	private static Map<String, Object> reviewIndex(String... ids) {
		List<Map<String, Object>> items = new ArrayList<>();
		for (String id : ids) {
			Map<String, Object> f = new LinkedHashMap<>();
			f.put("id", id);
			f.put("priority", 1);
			f.put("status", "OPEN");
			f.put("title", "issue " + id);
			items.add(f);
		}
		Map<String, Object> i = new LinkedHashMap<>();
		i.put("kind", "BOARD_REVIEW_ITEMS");
		i.put("verdict", "REJECTED");
		i.put("reviewItems", items);
		return i;
	}

	private PublishRequest atPath(UUID task, String path, String digest, Map<String, Object> index) {
		return new PublishRequest(task, RearmSpecificationType.BOARD_REVIEW_ITEMS, null, path, digest,
				"text/markdown", path.replace(".md", ".json"), "idx-" + digest, index, "c-" + digest, DOCS, "review round",
				ZonedDateTime.now(), null);
	}

	/** T-1425: for every case the snapshot's list equals today's per-release loop and the literal expectation. */
	@Test
	public void theNewestLiveDocumentPerTypeIsTodaysListForEveryCase() throws Exception {
		Rig r = rig();
		agentBoardService.setDocumentsConfig(r.board().getUuid(), DOCS, null, WU);
		Map<UUID, List<UUID>> expected = new LinkedHashMap<>();

		// (a) no release
		AgentTaskData a = task(r, null);
		expected.put(a.getUuid(), List.of());
		// (b) three rounds of one type: the third
		UUID b1 = document(r, X), b2 = document(r, X), b3 = document(r, X);
		AgentTaskData b = link(task(r, null), List.of(b1, b2, b3));
		expected.put(b.getUuid(), List.of(b3));
		// (c) X1, Y1, X2: the type of the first live release first, with the uuid of its last
		UUID x1 = document(r, X), y1 = document(r, Y), x2 = document(r, X);
		AgentTaskData c = link(task(r, null), List.of(x1, y1, x2));
		expected.put(c.getUuid(), List.of(x2, y1));
		// (d) the newest round of a type superseded, an older one live
		UUID dOld = document(r, X), dNew = superseded(r, X);
		AgentTaskData d = link(task(r, null), List.of(dOld, dNew));
		expected.put(d.getUuid(), List.of(dOld));
		// (e) every round of a type superseded, another type live
		UUID e1 = superseded(r, X), e2 = superseded(r, X), eY = document(r, Y);
		AgentTaskData e = link(task(r, null), List.of(e1, e2, eY));
		expected.put(e.getUuid(), List.of(eY));
		// (f) releases without a document: no key, and a JSON null
		AgentTaskData f = link(task(r, null), List.of(save(plainRelease(r)), save(nullDocumentRelease(r))));
		expected.put(f.getUuid(), List.of());
		// (g) a linked uuid with no release row
		AgentTaskData g = link(task(r, null), List.of(UUID.randomUUID()));
		expected.put(g.getUuid(), List.of());
		// (h) one release linked twice
		UUID h1 = document(r, Y);
		AgentTaskData h = link(task(r, null), List.of(h1, h1));
		expected.put(h.getUuid(), List.of(h1));
		// (i) a round replaced within a hop through publish (task RD4-7): the replaced and the replacing release
		AgentTaskData i = held(r);
		ReleaseData v1 = agentDocumentService.publish(r.session(), atPath(i.getUuid(), "snap-1.md", "d1",
				reviewIndex("F-1")), WU);
		ReleaseData v2 = agentDocumentService.publish(r.session(), atPath(i.getUuid(), "snap-1.md", "d2",
				reviewIndex("F-1", "F-2")), WU);
		AgentTaskData iNow = reload(i);
		assertTrue(iNow.getReleases().containsAll(List.of(v1.getUuid(), v2.getUuid())), iNow.getReleases().toString());
		assertEquals(v2.getUuid(), sharedReleaseService.getReleaseData(v1.getUuid()).orElseThrow().getDocument()
				.supersededBy(), "the fixture replaced the round");
		expected.put(i.getUuid(), List.of(v2.getUuid()));

		Map<UUID, List<UUID>> served = latest(agentTaskService.snapshot(board(r)));
		assertEquals(expected.keySet(), served.keySet());
		for (Map.Entry<UUID, List<UUID>> en : expected.entrySet()) {
			AgentTaskData td = agentTaskService.getTaskData(en.getKey()).orElseThrow();
			assertEquals(documentsOracle(td), served.get(en.getKey()), "today's loop, task " + td.getUuid());
			assertEquals(en.getValue(), served.get(en.getKey()), "the literal, task " + td.getUuid());
		}
	}

	/** T-1426: the marks read filters, names and flags as the entity read does, and issues no statement for nothing. */
	@Test
	public void theMarksReadReturnsOnlyDocumentReleasesInOneStatement() throws Exception {
		Rig r = rig();
		UUID live = document(r, X);
		UUID replaced = superseded(r, Y);
		UUID noDocument = save(plainRelease(r));
		UUID nullDocument = save(nullDocumentRelease(r));
		UUID unknown = UUID.randomUUID();
		List<UUID> ids = List.of(live, replaced, noDocument, nullDocument, unknown);

		Map<UUID, DocumentMark> marks = sharedReleaseService.getDocumentMarks(new LinkedHashSet<>(ids));
		assertEquals(Set.of(live, replaced), marks.keySet());
		assertEquals(X.name(), marks.get(live).getSpecification());
		assertFalse(marks.get(live).getSuperseded());
		assertEquals(Y.name(), marks.get(replaced).getSpecification());
		assertTrue(marks.get(replaced).getSuperseded());

		assertTrue(sharedReleaseService.getDocumentMarks(List.of()).isEmpty());
		assertEquals(0, StatementCounter.fewest(emf, 3, () -> sharedReleaseService.getDocumentMarks(List.of())),
				"an empty set reads nothing");
		assertEquals(1, StatementCounter.fewest(emf, 3, () -> sharedReleaseService.getDocumentMarks(ids)),
				"five uuids, one statement");
	}
}
