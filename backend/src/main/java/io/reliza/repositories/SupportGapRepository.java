/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.repositories;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import io.reliza.model.SbomComponent;

/**
 * The gap editor's reads (FDAW-22 3.3, 3.4): one aggregate per fact and the release page filtered to one gap
 * group. Both read the same CASE text ({@link #GAP_ROWS_HEAD} and the three fact heads), the aggregate over
 * {@link #GAP_BASE} and the page over {@link #GAP_PAGE_BASE}, so a group's count and the filtered page's total
 * cannot differ. Every statement reads the release's components in ONE scan (3.3a): the page's search, attestation
 * and cursor sit inside that scan, never in an IN or a join back to {@code sbom_components}.
 *
 * <p>The tests a group is built from are the existing ones, concatenated, never restated:
 * {@link SbomComponentSupportRepository#ATTESTED_PAYLOAD_PREDICATE} under EXISTS (the coverage gauge's numerator,
 * whose complement is the UNATTESTED page), {@link SbomComponentSupportRepository#NON_ROOT_CLAUSE} and the
 * selector's type and namespace expressions over {@link SbomComponentRepository#SELECTOR_VERSIONLESS}. The query
 * text is constant: every input is a bound parameter compared by equality, and the release set is the
 * comma-joined list of uuids the server resolved itself.
 */
public interface SupportGapRepository extends Repository<SbomComponent, UUID> {

	/** The purl without qualifiers, subpath or version: the selector's expression. */
	String VL = SbomComponentRepository.SELECTOR_VERSIONLESS;

	/**
	 * One row per non-root component of the release, with what every fact reads: the purl type and stored
	 * namespace (null for a key that is not a purl), the effective classification is DEV (manual before rule,
	 * {@code OverlayResolution}), the gauge's attested test, and the support, MANUAL and RULE overlay payloads.
	 * The support join is {@code sp}: the EXISTS declares its own {@code s}, as the page does.
	 */
	String GAP_BASE = "SELECT sc.uuid AS uuid, sc.canonical_purl AS canonical_purl,\n"
			+ "CASE WHEN sc.canonical_purl LIKE 'pkg:%' THEN split_part(split_part(" + VL
			+ ", '/', 1), ':', 2) END AS purl_type,\n"
			+ "CASE WHEN sc.canonical_purl LIKE 'pkg:%' THEN substring(" + VL
			+ " from '^pkg:[^/]+/(.+)/[^/]+$') END AS namespace_key,\n"
			+ "(COALESCE(m.record_data->>'classification', r.record_data->>'classification') = 'DEV') IS TRUE"
			+ " AS is_dev,\n"
			+ "EXISTS (\nSELECT 1 FROM rearm.sbom_component_support s WHERE s.sbom_component_uuid = sc.uuid\n"
			+ SbomComponentSupportRepository.ATTESTED_PAYLOAD_PREDICATE + ") AS attested,\n"
			+ "sp.support_data AS sd, m.record_data AS md, r.record_data AS rd\n"
			+ SbomComponentRepository.RELEASE_PAGE_FROM
			+ "LEFT JOIN rearm.sbom_component_support sp ON sp.sbom_component_uuid = sc.uuid\n"
			+ "LEFT JOIN rearm.sbom_component_overlays m ON m.org = sc.org AND m.canonical_purl = sc.canonical_purl"
			+ " AND m.provenance = 'MANUAL'\n"
			+ "LEFT JOIN rearm.sbom_component_overlays r ON r.org = sc.org AND r.canonical_purl = sc.canonical_purl"
			+ " AND r.provenance = 'RULE'\n"
			+ SbomComponentRepository.RELEASE_PAGE_POPULATION;

	/**
	 * {@link #GAP_BASE} with the page's search, attestation and keyset cursor inside the same one scan of the release
	 * (3.3a, tester run 1 T-1): the gap page and count select from it, so no statement holds a second
	 * {@code sbom_components} instance for a plan to re-run per row.
	 */
	String GAP_PAGE_BASE = GAP_BASE + SbomComponentRepository.RELEASE_PAGE_FILTERS
			+ SbomComponentRepository.RELEASE_PAGE_AFTER;

	/** The fact's missing kind: dev-classified apart (3.2 "Classified as dev"). */
	String MISSING_KIND = "CASE WHEN b.is_dev THEN 'MISSING_DEV' ELSE 'MISSING' END";

	/**
	 * SUPPORT_DATA (3.2): filled exactly when the gauge counts the row; RULE when a rule wrote the assessment,
	 * else BULK when a bulk act did, else MANUAL.
	 */
	String SUPPORT_DATA_HEAD = "SELECT 'SUPPORT_DATA' AS fact, b.uuid, b.canonical_purl, b.purl_type, b.namespace_key,\n"
			+ "CASE WHEN b.attested THEN CASE"
			+ " WHEN b.sd->>'assessmentSource' = 'RULE' AND (b.sd->'rule'->>'rule') IS NOT NULL THEN 'RULE'"
			+ " WHEN (b.sd->>'bulkAct') IS NOT NULL THEN 'BULK' ELSE 'MANUAL' END\n"
			+ "ELSE " + MISSING_KIND + " END AS kind,\n"
			+ "b.sd->'rule'->>'rule' AS cand_rule, b.sd->'rule'->>'version' AS cand_version,"
			+ " b.sd->>'bulkAct' AS cand_bulk, CAST(NULL AS text) AS cand_basis, CAST(NULL AS text) AS cand_reason\n";
	String SUPPORT_DATA_ROWS = SUPPORT_DATA_HEAD + "FROM (" + GAP_BASE + ") b\n";
	String SUPPORT_DATA_PAGE_ROWS = SUPPORT_DATA_HEAD + "FROM (" + GAP_PAGE_BASE + ") b\n";

	String EOS_DATE = "(b.sd->'milestones'->'END_OF_SUPPORT')";
	String EOS_UNKNOWN = "(b.sd->'unknowns'->'END_OF_SUPPORT')";

	/**
	 * END_OF_SUPPORT (3.2): filled when the row holds the milestone or the justified unknown in any state (the
	 * sweep's skip test), except a WITHDRAWN row, which is its own bucket. A date is MANUAL when a person stated
	 * it and STATED otherwise; an unknown is BULK with its act, RULE when it has no asserter and the row a rule,
	 * else MANUAL.
	 */
	String END_OF_SUPPORT_HEAD = "SELECT 'END_OF_SUPPORT' AS fact, b.uuid, b.canonical_purl, b.purl_type,"
			+ " b.namespace_key,\n"
			+ "CASE WHEN (" + EOS_DATE + " IS NOT NULL OR " + EOS_UNKNOWN + " IS NOT NULL)"
			+ " AND b.sd->>'state' = 'WITHDRAWN' THEN 'WITHDRAWN'\n"
			+ "WHEN " + EOS_DATE + " IS NOT NULL THEN CASE WHEN " + EOS_DATE + "->>'source' = 'MANUAL'"
			+ " THEN 'MANUAL' ELSE 'STATED' END\n"
			+ "WHEN " + EOS_UNKNOWN + " IS NOT NULL THEN CASE WHEN (" + EOS_UNKNOWN + "->>'bulkAct') IS NOT NULL"
			+ " THEN 'BULK' WHEN (" + EOS_UNKNOWN + "->>'assertedBy') IS NULL AND (b.sd->'rule'->>'rule') IS NOT NULL"
			+ " THEN 'RULE' ELSE 'MANUAL' END\n"
			+ "ELSE " + MISSING_KIND + " END AS kind,\n"
			+ "b.sd->'rule'->>'rule' AS cand_rule, b.sd->'rule'->>'version' AS cand_version,"
			+ " " + EOS_UNKNOWN + "->>'bulkAct' AS cand_bulk,\n"
			+ "CASE WHEN " + EOS_DATE + " IS NOT NULL THEN 'DATE' ELSE 'UNKNOWN' END AS cand_basis,"
			+ " " + EOS_UNKNOWN + "->>'code' AS cand_reason\n";
	String END_OF_SUPPORT_ROWS = END_OF_SUPPORT_HEAD + "FROM (" + GAP_BASE + ") b\n";
	String END_OF_SUPPORT_PAGE_ROWS = END_OF_SUPPORT_HEAD + "FROM (" + GAP_PAGE_BASE + ") b\n";

	String MANUAL_SUPPLIER = "NULLIF(btrim(b.md->>'supplier'), '')";
	String RULE_SUPPLIER = "NULLIF(btrim(b.rd->>'supplier'), '')";
	/** The RULE row's SUPPLIER rule ref, as {@code e.v}; a select item goes between the two halves. */
	String SUPPLIER_RULE_REF_HEAD = "(SELECT ";
	String SUPPLIER_RULE_REF_TAIL = " FROM jsonb_array_elements(CASE WHEN jsonb_typeof(b.rd->'rules') = 'array'"
			+ " THEN b.rd->'rules' ELSE '[]'::jsonb END) AS e(v) WHERE e.v->>'field' = 'SUPPLIER' LIMIT 1)";

	/**
	 * SUPPLIER (3.2): a supplier held in ReARM, manual outranking rule; BULK when the MANUAL row's supplier came
	 * from a sweep, MANUAL otherwise, RULE when only the RULE row holds one (its SUPPLIER rule ref).
	 */
	String SUPPLIER_HEAD = "SELECT 'SUPPLIER' AS fact, b.uuid, b.canonical_purl, b.purl_type, b.namespace_key,\n"
			+ "CASE WHEN " + MANUAL_SUPPLIER + " IS NOT NULL THEN CASE WHEN (b.md->>'supplierBulkAct') IS NOT NULL"
			+ " THEN 'BULK' ELSE 'MANUAL' END\n"
			+ "WHEN " + RULE_SUPPLIER + " IS NOT NULL THEN 'RULE'\n"
			+ "ELSE " + MISSING_KIND + " END AS kind,\n"
			+ SUPPLIER_RULE_REF_HEAD + "e.v->>'rule'" + SUPPLIER_RULE_REF_TAIL + " AS cand_rule, "
			+ SUPPLIER_RULE_REF_HEAD + "e.v->>'version'" + SUPPLIER_RULE_REF_TAIL + " AS cand_version,\n"
			+ "b.md->>'supplierBulkAct' AS cand_bulk, CAST(NULL AS text) AS cand_basis,"
			+ " CAST(NULL AS text) AS cand_reason\n";
	String SUPPLIER_ROWS = SUPPLIER_HEAD + "FROM (" + GAP_BASE + ") b\n";
	String SUPPLIER_PAGE_ROWS = SUPPLIER_HEAD + "FROM (" + GAP_PAGE_BASE + ") b\n";

	/**
	 * One row per (fact, component), each member null unless the kind carries it, so a group is the equality of
	 * every member. The rule version is text: a filter compares it as text, and no member is ever an untyped null.
	 */
	String GAP_ROWS_HEAD = "SELECT f.fact, f.uuid, f.canonical_purl, f.kind,\n"
			+ "CASE WHEN f.kind = 'RULE' THEN f.cand_rule END AS rule_uuid,\n"
			+ "CASE WHEN f.kind = 'RULE' THEN f.cand_version END AS rule_version,\n"
			+ "CASE WHEN f.kind = 'BULK' THEN f.cand_bulk END AS bulk_act,\n"
			+ "CASE WHEN f.kind IN ('RULE', 'BULK', 'MANUAL', 'STATED', 'WITHDRAWN') THEN f.cand_basis END AS basis,\n"
			+ "CASE WHEN f.kind IN ('RULE', 'BULK', 'MANUAL', 'STATED') AND f.cand_basis = 'UNKNOWN'"
			+ " THEN f.cand_reason END AS reason,\n"
			+ "CASE WHEN f.kind = 'MISSING' THEN f.purl_type END AS purl_type,\n"
			+ "CASE WHEN f.kind = 'MISSING' THEN f.namespace_key END AS namespace_key\n";
	String GAP_ROWS = GAP_ROWS_HEAD + "FROM (" + SUPPORT_DATA_ROWS + "UNION ALL\n" + END_OF_SUPPORT_ROWS + "UNION ALL\n"
			+ SUPPLIER_ROWS + ") f\n";

	/** {@link #GAP_ROWS} over {@link #GAP_PAGE_BASE}: the gap page's rows, read in one scan (3.3a). */
	String GAP_PAGE_ROWS = GAP_ROWS_HEAD + "FROM (" + SUPPORT_DATA_PAGE_ROWS + "UNION ALL\n" + END_OF_SUPPORT_PAGE_ROWS
			+ "UNION ALL\n" + SUPPLIER_PAGE_ROWS + ") f\n";

	/** A row of the aggregate: one group of one fact. */
	interface GapGroupRow {
		String getKind();
		String getRuleUuid();
		String getRuleVersion();
		String getBulkAct();
		String getBasis();
		String getReason();
		String getPurlType();
		String getNamespaceKey();
		long getCnt();
	}

	/** The groups of one fact over the release's component set (3.3 item 2). */
	@Query(value = "SELECT g.kind AS kind, g.rule_uuid AS ruleUuid, g.rule_version AS ruleVersion,"
			+ " g.bulk_act AS bulkAct, g.basis AS basis, g.reason AS reason, g.purl_type AS purlType,"
			+ " g.namespace_key AS namespaceKey, count(*) AS cnt\n"
			+ "FROM (" + GAP_ROWS + ") g WHERE g.fact = CAST(:fact AS text)\n"
			+ "GROUP BY g.kind, g.rule_uuid, g.rule_version, g.bulk_act, g.basis, g.reason, g.purl_type,"
			+ " g.namespace_key", nativeQuery = true)
	List<GapGroupRow> groupsOf(
			@Param("orgUuidAsString") String orgUuidAsString,
			@Param("componentUuids") String componentUuids,
			@Param("fact") String fact,
			@Param("validLevels") Collection<String> validLevels,
			@Param("validParties") Collection<String> validParties,
			@Param("validStates") Collection<String> validStates,
			@Param("validSources") Collection<String> validSources,
			@Param("validMilestoneTypes") Collection<String> validMilestoneTypes);

	/**
	 * The page filter (3.4): the members of exactly one group. Every member is compared by equality with
	 * {@code IS NOT DISTINCT FROM}, so an absent member selects the groups that do not carry it, never "any". For
	 * MISSING the form decides: TYPE is the type (an absent type is the non-purl group), NAMESPACE the type and
	 * stored namespace, NO_NAMESPACE the type with no namespace.
	 */
	String GAP_MEMBERS = "WHERE g.fact = CAST(:gapFact AS text) AND g.kind = CAST(:gapKind AS text)\n"
			+ "AND g.rule_uuid IS NOT DISTINCT FROM CAST(:gapRule AS text)\n"
			+ "AND g.rule_version IS NOT DISTINCT FROM CAST(:gapRuleVersion AS text)\n"
			+ "AND g.bulk_act IS NOT DISTINCT FROM CAST(:gapBulkAct AS text)\n"
			+ "AND g.basis IS NOT DISTINCT FROM CAST(:gapBasis AS text)\n"
			+ "AND g.reason IS NOT DISTINCT FROM CAST(:gapReason AS text)\n"
			+ "AND (g.kind <> 'MISSING'\n"
			+ "OR (CAST(:gapForm AS text) = 'TYPE' AND g.purl_type IS NOT DISTINCT FROM CAST(:gapType AS text))\n"
			+ "OR (CAST(:gapForm AS text) = 'NAMESPACE' AND g.purl_type = CAST(:gapType AS text)"
			+ " AND g.namespace_key = CAST(:gapNamespaceKey AS text))\n"
			+ "OR (CAST(:gapForm AS text) = 'NO_NAMESPACE' AND g.purl_type = CAST(:gapType AS text)"
			+ " AND g.namespace_key IS NULL))\n";

	/**
	 * One page of the release's non-root component ids in one gap group: the gap rows of one scan, with the page's
	 * search, attestation and cursor inside it (3.3a), in the page's {@code (canonical_purl, uuid)} order.
	 */
	@Query(value = "SELECT g.uuid FROM (" + GAP_PAGE_ROWS + ") g\n" + GAP_MEMBERS
			+ "ORDER BY g.canonical_purl ASC, g.uuid ASC LIMIT :lim", nativeQuery = true)
	List<UUID> findReleaseComponentGapPage(
			@Param("orgUuidAsString") String orgUuidAsString,
			@Param("componentUuids") String componentUuids,
			@Param("searchLike") String searchLike,
			@Param("attestation") String attestation,
			@Param("validLevels") Collection<String> validLevels,
			@Param("validParties") Collection<String> validParties,
			@Param("validStates") Collection<String> validStates,
			@Param("validSources") Collection<String> validSources,
			@Param("validMilestoneTypes") Collection<String> validMilestoneTypes,
			@Param("gapFact") String gapFact, @Param("gapKind") String gapKind,
			@Param("gapRule") String gapRule, @Param("gapRuleVersion") String gapRuleVersion,
			@Param("gapBulkAct") String gapBulkAct, @Param("gapBasis") String gapBasis,
			@Param("gapReason") String gapReason, @Param("gapForm") String gapForm,
			@Param("gapType") String gapType, @Param("gapNamespaceKey") String gapNamespaceKey,
			@Param("afterPurl") String afterPurl,
			@Param("afterUuid") UUID afterUuid,
			@Param("lim") int lim);

	/**
	 * The total of the same filtered population, for the page footer: the page's statement with the cursor bound
	 * null ({@code afterPurl}, {@code afterUuid}), so it counts the whole filtered group.
	 */
	@Query(value = "SELECT count(*) FROM (" + GAP_PAGE_ROWS + ") g\n" + GAP_MEMBERS, nativeQuery = true)
	long countReleaseComponentGapPage(
			@Param("orgUuidAsString") String orgUuidAsString,
			@Param("componentUuids") String componentUuids,
			@Param("searchLike") String searchLike,
			@Param("attestation") String attestation,
			@Param("validLevels") Collection<String> validLevels,
			@Param("validParties") Collection<String> validParties,
			@Param("validStates") Collection<String> validStates,
			@Param("validSources") Collection<String> validSources,
			@Param("validMilestoneTypes") Collection<String> validMilestoneTypes,
			@Param("gapFact") String gapFact, @Param("gapKind") String gapKind,
			@Param("gapRule") String gapRule, @Param("gapRuleVersion") String gapRuleVersion,
			@Param("gapBulkAct") String gapBulkAct, @Param("gapBasis") String gapBasis,
			@Param("gapReason") String gapReason, @Param("gapForm") String gapForm,
			@Param("gapType") String gapType, @Param("gapNamespaceKey") String gapNamespaceKey,
			@Param("afterPurl") String afterPurl,
			@Param("afterUuid") UUID afterUuid);
}
