/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.sql.SQLWarning;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import io.reliza.common.Utils;
import io.reliza.common.VendoredIdentifier;
import io.reliza.model.LevelOfSupport;
import io.reliza.model.Organization;
import io.reliza.model.ReleaseData;
import io.reliza.model.SbomComponentOverlayData;
import io.reliza.model.SupportAttestationRequest;

/**
 * FDAW-151 T-4 (architecture 3.3, threats 3 and 4): V122 run over seeded rows of every shape, on the rig of
 * {@link SubmissionPayloadActKindMigrationIntegrationTest} (it re-executes the migration file's text and collects
 * the statement's warnings). Keys of the row's own organization form move in the three mutable tables, the audit
 * gets one bridge row per moved key and is otherwise byte-equal, referenced component rows and conflicts stay and
 * are reported by uuid, other forms are not touched, the notices carry no user text, a second run writes nothing,
 * and the services continue from the moved rows.
 */
class VendoredKeyNamespaceMigrationIntegrationTest extends SbomComponentOverlayTestBase {

	private static final String REASON = "identifier moved to the readable form by FDAW-151; earlier rows are under "
			+ "the organization-uuid form";
	private static final Pattern MOVED = Pattern.compile("vendored keys: (\\d+) moved \\((\\d+) overlay rows, (\\d+) "
			+ "audit bridge rows, (\\d+) component rows, (\\d+) support rows\\)");
	private static final Pattern REFERENCED = Pattern.compile("vendored keys: (\\d+) component rows left on the old "
			+ "form, referenced by an artifact \\(uuids: ([^)]*)\\)");
	private static final Pattern CONFLICTS = Pattern.compile("vendored keys: (\\d+) left on the old form, the readable "
			+ "form is already in use \\(overlay uuids: ([^)]*)\\)");

	@Autowired SbomComponentService sbomComponentService;

	/** The messages of one run, in order, from the executing statement's warning chain. */
	private List<String> runV122() throws Exception {
		String sql = new String(new ClassPathResource("db/migration/V122__vendored_key_namespace.sql")
				.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		return jdbc.execute((ConnectionCallback<List<String>>) con -> {
			try (Statement st = con.createStatement()) {
				st.execute(sql);
				List<String> notices = new ArrayList<>();
				for (SQLWarning w = st.getWarnings(); null != w; w = w.getNextWarning()) notices.add(w.getMessage());
				return notices;
			}
		});
	}

	private static String record(String name, String description) {
		return Utils.OM.writeValueAsString(new SbomComponentOverlayData(null, null, description, null, name, "1", null,
				null, null));
	}

	/** An overlay row at {@code key}, of the kind and provenance, at {@code revision}. */
	private UUID overlay(UUID org, String key, String kind, String provenance, int revision, String record) {
		UUID uuid = UUID.randomUUID();
		jdbc.update("INSERT INTO rearm.sbom_component_overlays (uuid, org, canonical_purl, kind, provenance, revision, "
				+ "created_date, last_updated_date, record_data) VALUES (?, ?, ?, ?, ?, ?, now() - interval '3 days', "
				+ "now() - interval '2 days', ?::jsonb)", uuid, org, key, kind, provenance, revision, record);
		return uuid;
	}

	/** An audit row of {@code overlay} at {@code key}, asserted {@code daysAgo} days ago. */
	private void audit(UUID overlay, UUID org, String key, String kind, String provenance, int revision, String record,
			boolean removed, int daysAgo) {
		jdbc.update("INSERT INTO rearm.sbom_component_overlay_audit (overlay, org, canonical_purl, kind, provenance, "
				+ "revision, record_data, asserted_by, asserted_date, reason, removed) VALUES (?, ?, ?, ?, ?, ?, ?::jsonb, ?, "
				+ "now() - make_interval(days => ?), ?, ?)", overlay, org, key, kind, provenance, revision, record,
				UUID.randomUUID(), daysAgo, "seed " + revision, removed);
	}

	private static SupportAttestationRequest level() {
		return new SupportAttestationRequest(LevelOfSupport.ACTIVELY_MAINTAINED, null, null, null, null, null, null, null,
				null, Set.of(), null);
	}

	/** A born component row at {@code key} and its support row, as the old code wrote them, in one transaction. */
	private UUID born(UUID org, String key, String name) {
		return new TransactionTemplate(transactionManager).execute(status -> {
			UUID uuid = sbomComponentService.ensureVendoredComponent(org, key, name, "1");
			sbomComponentService.setSbomComponentSupport(uuid, level(), UUID.randomUUID());
			return uuid;
		});
	}

	private String overlayRow(UUID uuid) {
		return jdbc.queryForObject("SELECT (to_jsonb(o) - 'canonical_purl')::text || ' at ' || o.canonical_purl FROM "
				+ "rearm.sbom_component_overlays o WHERE uuid = ?", String.class, uuid);
	}

	private String componentRow(UUID uuid) {
		return jdbc.queryForObject("SELECT to_jsonb(c)::text FROM rearm.sbom_components c WHERE uuid = ?", String.class,
				uuid);
	}

	private Map<String, Object> component(UUID uuid) {
		return jdbc.queryForMap("SELECT canonical_purl, identities::text AS identities, (to_jsonb(c) - 'canonical_purl' "
				+ "- 'identities')::text AS rest FROM rearm.sbom_components c WHERE uuid = ?", uuid);
	}

	private String supportRow(UUID component) {
		return jdbc.queryForObject("SELECT to_jsonb(s)::text FROM rearm.sbom_component_support s WHERE "
				+ "sbom_component_uuid = ?", String.class, component);
	}

	private String supportPurl(UUID component) {
		return jdbc.queryForObject("SELECT canonical_purl FROM rearm.sbom_component_support WHERE sbom_component_uuid = ?",
				String.class, component);
	}

	private Set<String> auditRows(UUID... orgs) {
		Set<String> rows = new HashSet<>();
		for (UUID o : orgs) {
			rows.addAll(jdbc.queryForList("SELECT to_jsonb(a)::text FROM rearm.sbom_component_overlay_audit a WHERE org = ?",
					String.class, o));
		}
		return rows;
	}

	private Map<String, Object> bridge(UUID org, String key) {
		List<Map<String, Object>> b = jdbc.queryForList("SELECT overlay, revision, removed, asserted_by, bulk_act, kind, "
				+ "provenance, record_data::text AS record FROM rearm.sbom_component_overlay_audit WHERE org = ? AND "
				+ "canonical_purl = ? AND reason = ?", org, key, REASON);
		assertEquals(1, b.size(), key + ": " + b);
		return b.get(0);
	}

	private static Matcher one(List<String> notices, Pattern p) {
		List<Matcher> found = notices.stream().map(p::matcher).filter(Matcher::matches).toList();
		assertEquals(1, found.size(), notices.toString());
		return found.get(0);
	}

	private static List<String> uuids(String printed) {
		return printed.isEmpty() ? List.of() : Arrays.asList(printed.split(","));
	}

	@SuppressWarnings("unchecked")
	@Test
	void theMigrationMovesTheOrganizationsOwnKeysBridgesTheAuditAndReportsWhatItLeaves() throws Exception {
		// a first run makes every count this test's own on the shared test database
		runV122();
		UUID o1 = org.getUuid();
		Organization other = testInitializer.obtainOrganization();
		UUID o2 = other.getUuid();
		String salt = random().toString().substring(0, 8);

		// (a) a description with three audit rows, a born row and its support row; the name's tail is encoded
		String nameA = "lib_a%b c-" + salt;
		String newA = VendoredIdentifier.mint(o1, nameA, "1");
		String oldA = VendoredIdentifier.legacyKey(o1, newA);
		assertTrue(oldA.contains("%25") && oldA.contains("%20"), oldA);
		String recA = record(nameA, "third");
		UUID ovA = overlay(o1, oldA, "VENDORED", "MANUAL", 3, recA);
		audit(ovA, o1, oldA, "VENDORED", "MANUAL", 1, record(nameA, "first"), false, 30);
		audit(ovA, o1, oldA, "VENDORED", "MANUAL", 2, record(nameA, "second"), false, 20);
		audit(ovA, o1, oldA, "VENDORED", "MANUAL", 3, recA, false, 10);
		UUID bornA = born(o1, oldA, nameA);
		assertEquals(Utils.OM.readTree("[{\"scheme\":\"purl\",\"value\":\"" + oldA + "\"}]"),
				Utils.OM.readTree((String) component(bornA).get("identities")));
		assertEquals(oldA, supportPurl(bornA));

		// (b) a removed description: two audit rows, the last a removal, no overlay row, born and support rows left
		String nameB = "libremoved-" + salt;
		String newB = VendoredIdentifier.mint(o1, nameB, "1");
		String oldB = VendoredIdentifier.legacyKey(o1, newB);
		UUID ovB = UUID.randomUUID();
		audit(ovB, o1, oldB, "VENDORED", "MANUAL", 1, record(nameB, "d"), false, 20);
		audit(ovB, o1, oldB, "VENDORED", "MANUAL", 2, record(nameB, "d"), true, 10);
		UUID bornB = born(o1, oldB, nameB);

		// (c) a COMPONENT-kind MANUAL row and a RULE row on minted keys
		String newC1 = VendoredIdentifier.mint(o1, "libcomponent-" + salt, "1");
		String oldC1 = VendoredIdentifier.legacyKey(o1, newC1);
		UUID ovC1 = overlay(o1, oldC1, "COMPONENT", "MANUAL", 1, "{\"supplier\": \"Acme\"}");
		audit(ovC1, o1, oldC1, "COMPONENT", "MANUAL", 1, "{\"supplier\": \"Acme\"}", false, 5);
		String newC2 = VendoredIdentifier.mint(o1, "librule-" + salt, "1");
		String oldC2 = VendoredIdentifier.legacyKey(o1, newC2);
		UUID ovC2 = overlay(o1, oldC2, "COMPONENT", "RULE", 2, "{\"supplier\": \"RuleCo\"}");
		audit(ovC2, o1, oldC2, "COMPONENT", "RULE", 2, "{\"supplier\": \"RuleCo\"}", false, 5);

		// (d) a described key whose component row an artifact references, with its support row
		String newD = VendoredIdentifier.mint(o1, "libuploaded-" + salt, "1");
		String oldD = VendoredIdentifier.legacyKey(o1, newD);
		UUID ovD = overlay(o1, oldD, "VENDORED", "MANUAL", 1, record("libuploaded-" + salt, "d"));
		audit(ovD, o1, oldD, "VENDORED", "MANUAL", 1, record("libuploaded-" + salt, "d"), false, 5);
		UUID refD = components(org, null, List.of(oldD), false).get(0).getUuid();
		sbomComponentService.setSbomComponentSupportWithRetry(refD, level(), UUID.randomUUID());

		// (e) a conflict: a row at the old key and a second row at its new key
		String newE = VendoredIdentifier.mint(o1, "libconflict-" + salt, "1");
		String oldE = VendoredIdentifier.legacyKey(o1, newE);
		UUID ovE = overlay(o1, oldE, "VENDORED", "MANUAL", 1, record("libconflict-" + salt, "old"));
		audit(ovE, o1, oldE, "VENDORED", "MANUAL", 1, record("libconflict-" + salt, "old"), false, 5);
		UUID ovENew = overlay(o1, newE, "VENDORED", "MANUAL", 1, record("libconflict-" + salt, "new"));

		// (f) rows that must not move: another org's uuid as namespace, another type, the readable form without a twin
		UUID ovF1 = overlay(o1, "pkg:generic/" + o2 + "/x-" + salt + "@1", "VENDORED", "MANUAL", 1, record("x", "f"));
		audit(ovF1, o1, "pkg:generic/" + o2 + "/x-" + salt + "@1", "VENDORED", "MANUAL", 1, record("x", "f"), false, 5);
		UUID ovF2 = overlay(o1, "pkg:npm/x-" + salt + "@1", "COMPONENT", "MANUAL", 1, "{\"supplier\": \"Npm\"}");
		UUID ovF3 = overlay(o2, "pkg:generic/vendored/y-" + salt + "@1", "VENDORED", "MANUAL", 1, record("y", "f"));

		List<UUID> moving = List.of(ovA, ovC1, ovC2, ovD);
		Map<UUID, String> before = new HashMap<>();
		for (UUID u : moving) before.put(u, overlayRow(u));
		List<UUID> still = List.of(ovE, ovENew, ovF1, ovF2, ovF3);
		Map<UUID, String> stillBefore = new HashMap<>();
		for (UUID u : still) stillBefore.put(u, overlayRow(u));
		Map<String, Object> bornABefore = component(bornA);
		Map<String, Object> bornBBefore = component(bornB);
		String refDBefore = componentRow(refD);
		String refDSupport = supportRow(refD);
		Set<String> auditBefore = auditRows(o1, o2);

		List<String> notices = runV122();

		// the notices: counts and uuids only, no seeded name or key tail
		Matcher moved = one(notices, MOVED);
		assertEquals(List.of("5", "4", "5", "2", "2"), List.of(moved.group(1), moved.group(2), moved.group(3),
				moved.group(4), moved.group(5)), notices.toString());
		Matcher referenced = one(notices, REFERENCED);
		assertEquals("1", referenced.group(1));
		assertEquals(List.of(refD.toString()), uuids(referenced.group(2)));
		Matcher conflicts = one(notices, CONFLICTS);
		assertTrue(uuids(conflicts.group(2)).contains(ovE.toString()), notices.toString());
		assertFalse(uuids(conflicts.group(2)).contains(ovENew.toString()), notices.toString());
		for (String n : notices) {
			for (String text : List.of(nameA, salt, newA.substring("pkg:generic/vendored/".length()))) {
				assertFalse(n.contains(text), n);
			}
		}

		// (a), (c) and (d)'s overlay rows: the new key, every other column unchanged
		Map<UUID, String> newKeys = Map.of(ovA, newA, ovC1, newC1, ovC2, newC2, ovD, newD);
		for (UUID u : moving) {
			String was = before.get(u);
			assertEquals(was.substring(0, was.lastIndexOf(" at ")) + " at " + newKeys.get(u), overlayRow(u));
		}
		assertEquals(0, count("sbom_component_overlays", "org = ? AND canonical_purl IN (?, ?, ?, ?)", o1, oldA, oldC1,
				oldC2, oldD));

		// the born rows of (a) and (b): the new key in canonical_purl and identities, nothing else; support follows
		for (Object[] c : List.of(new Object[] {bornA, bornABefore, oldA, newA}, new Object[] {bornB, bornBBefore, oldB,
				newB})) {
			Map<String, Object> was = (Map<String, Object>) c[1];
			Map<String, Object> is = component((UUID) c[0]);
			assertEquals(c[3], is.get("canonical_purl"));
			assertEquals(((String) was.get("identities")).replace((String) c[2], (String) c[3]), is.get("identities"));
			assertEquals(was.get("rest"), is.get("rest"));
			assertEquals(c[3], supportPurl((UUID) c[0]));
		}

		// (d)'s component and support rows are unchanged
		assertEquals(refDBefore, componentRow(refD));
		assertEquals(refDSupport, supportRow(refD));

		// the audit: every earlier row byte-equal, one bridge per moved key
		Set<String> auditAfter = auditRows(o1, o2);
		assertTrue(auditAfter.containsAll(auditBefore));
		assertEquals(auditBefore.size() + 5, auditAfter.size());
		Map<String, Object> bA = bridge(o1, newA);
		assertEquals(3, bA.get("revision"));
		assertEquals(false, bA.get("removed"));
		assertEquals(ovA, bA.get("overlay"));
		assertNull(bA.get("asserted_by"));
		assertNull(bA.get("bulk_act"));
		assertEquals("VENDORED", bA.get("kind"));
		assertEquals(Utils.OM.readTree(recA), Utils.OM.readTree((String) bA.get("record")));
		Map<String, Object> bB = bridge(o1, newB);
		assertEquals(2, bB.get("revision"));
		assertEquals(true, bB.get("removed"));
		assertEquals("RULE", bridge(o1, newC2).get("provenance"));

		// (e) and (f) are untouched
		for (UUID u : still) assertEquals(stillBefore.get(u), overlayRow(u));
		assertEquals(0, count("sbom_component_overlay_audit", "org = ? AND canonical_purl = ?", o1, newE));

		// a second run writes nothing and prints zero counts
		Set<String> overlaysOnce = new HashSet<>(jdbc.queryForList("SELECT to_jsonb(o)::text FROM "
				+ "rearm.sbom_component_overlays o WHERE org IN (?, ?)", String.class, o1, o2));
		Set<String> componentsOnce = new HashSet<>(jdbc.queryForList("SELECT to_jsonb(c)::text FROM rearm.sbom_components c "
				+ "WHERE org IN (?, ?)", String.class, o1, o2));
		Set<String> supportOnce = new HashSet<>(jdbc.queryForList("SELECT to_jsonb(s)::text FROM "
				+ "rearm.sbom_component_support s WHERE org IN (?, ?)", String.class, o1, o2));
		List<String> again = runV122();
		Matcher zero = one(again, MOVED);
		assertEquals(List.of("0", "0", "0", "0", "0"), List.of(zero.group(1), zero.group(2), zero.group(3),
				zero.group(4), zero.group(5)), again.toString());
		assertEquals("0", one(again, REFERENCED).group(1));
		assertEquals(auditAfter, auditRows(o1, o2));
		assertEquals(overlaysOnce, new HashSet<>(jdbc.queryForList("SELECT to_jsonb(o)::text FROM "
				+ "rearm.sbom_component_overlays o WHERE org IN (?, ?)", String.class, o1, o2)));
		assertEquals(componentsOnce, new HashSet<>(jdbc.queryForList("SELECT to_jsonb(c)::text FROM "
				+ "rearm.sbom_components c WHERE org IN (?, ?)", String.class, o1, o2)));
		assertEquals(supportOnce, new HashSet<>(jdbc.queryForList("SELECT to_jsonb(s)::text FROM "
				+ "rearm.sbom_component_support s WHERE org IN (?, ?)", String.class, o1, o2)));

		// through the services, on the migrated data
		ReleaseData rd = releaseOfOrg();
		overlayService.describeVendored(rd, nameA, "1", description("fourth"), null, random());
		assertEquals(ovA, overlayOf(newA).getUuid());
		assertEquals(4, overlayOf(newA).getRevision());
		assertEquals(4, auditOf(newA).get(auditOf(newA).size() - 1).getRevision());
		overlayService.describeVendored(rd, nameB, "1", description("again"), null, random());
		assertEquals(3, overlayOf(newB).getRevision());
		assertEquals(3, auditOf(newB).get(auditOf(newB).size() - 1).getRevision());
		long components = count("sbom_components", "org = ?", o1);
		assertEquals(bornA, overlayService.saveVendoredSupport(rd, nameA, "1", level(), random()));
		assertEquals(components, count("sbom_components", "org = ?", o1));
	}
}
