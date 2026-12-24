/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.github.packageurl.MalformedPackageURLException;
import com.github.packageurl.PackageURL;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import io.reliza.common.Utils;
import io.reliza.model.ArtifactData.SpecVersion;
import io.reliza.model.DeviceLifecycle;
import io.reliza.model.DisplayedVersion;
import io.reliza.model.DeviceSupportRisk;
import io.reliza.model.JustifiedUnknown;
import io.reliza.model.JustifiedUnknownReason;
import io.reliza.model.RegistryHashData;
import io.reliza.model.SbomComponent;
import io.reliza.model.SupportData;
import io.reliza.model.SupportMilestoneFact;
import io.reliza.model.SupportMilestoneType;
import io.reliza.model.SupportParty;
import io.reliza.model.SupportSource;
import io.reliza.model.SupportState;
import io.reliza.model.SupportStatus;
import io.reliza.service.registryhash.RegistryHashFacts;
import lombok.extern.slf4j.Slf4j;

/**
 * Pure, DB-free injector that weaves per-component support disclosure into a CycloneDX BOM
 * JSON tree at read time (FDA-Readiness-1 PR2a). Two entry points:
 *
 * <ul>
 *   <li>{@link #collectKeys} -- the identity key of every component node, so the caller
 *       (a service with repository access) can resolve them to {@code sbom_components} rows;</li>
 *   <li>{@link #inject} -- append the support properties onto each matched component node.</li>
 * </ul>
 *
 * <p>The split keeps this class pure: the caller does the encoding-aware two-pass match and
 * hands back a {@code Map} keyed by {@link #componentKey}, so PR6's frozen snapshot can reuse
 * the exact same injection with {@code asOf} pinned to a cutoff instead of now.
 *
 * <p>Mutates the tree in place via Jackson (append onto any existing {@code properties} array,
 * never overwrite; never re-serialize through the CycloneDX object model, which would rewrite
 * specVersion and drop unknown fields). NEVER emits the internal {@code notes} field, nor the
 * audit row's {@code reason}; {@code justification} IS emitted, because it is the stated basis
 * for a claim and a claim without its basis is worse than no claim.
 *
 * <p><b>Scope of the anti-spoofing guarantee.</b> {@link #inject} strips every
 * {@code reliza:support:*} and {@code reliza:device:*} property tree-wide before writing its
 * own, so on any egress that routes through it, such a property was provably written here.
 * That is every document this server PRODUCES: the CycloneDX artifact download, the
 * SPDX-augmented download (the converted CycloneDX form) and the JSON merged release SBOM
 * export -- each swept ALWAYS, injected when the org enables it, and marked unless the caller
 * explicitly declined the disclosure.
 *
 * <p>An explicit {@code includeSupportMetadata=false} is the second document that carries no
 * marker, alongside the raw download below. It is still SWEPT: the sweep is the anti-spoofing
 * control and the marker is a statement about it, so declining the statement never waives the
 * control. (Operator decision 2026-09-22.)
 *
 * <p>The raw download is outside it, deliberately. Raw means AS UPLOADED: it serves the
 * uploader's own document and makes no claim about its contents, so nothing is stripped from
 * it and no marker is stamped on it. A reserved-namespace property found there is the
 * uploader's, and TEA labels that URL "Raw Artifact as Uploaded" so a reader knows which kind
 * of document they hold. (Decided 2026-09-11, reversing a sweep briefly added there.)
 *
 * <p>The CSV and EXCEL media types of the release export are the one remaining gap, and they
 * are rebom's renderers, not this class's: they read a fixed column list that does not include
 * component properties, so no forged property reaches them today. That is rebom's behaviour,
 * not a guarantee made here -- adding a properties column would reopen the hole silently, and
 * the taxonomy says so where a renderer author would look.
 *
 * <p>The guarantee was previously stated with no boundary at all while three egresses did not
 * strip -- a claim that outran the code, which is the worse half of the defect, because the
 * claim is what makes the properties credible. The structural fix, so that no stored BOM
 * carries a reserved property in the first place, is board task
 * {@code t20260905-155742-30573}; until then these sweeps are the only control.
 */
@Slf4j
public final class SupportBomInjector {

	private SupportBomInjector() {}

	static final String PROP_STATUS = "reliza:support:status";
	static final String PROP_SOURCE_PREFIX = "reliza:support:source:";
	static final String PROP_LAST_ASSESSED_PREFIX = "reliza:support:lastAssessed:";
	static final String PROP_PARTY = "reliza:support:party";
	/** The manufacturer's ATTESTED level: assessed per component by a person, or declared by an
	 * organisation rule when {@link #PROP_LEVEL_SOURCE} says RULE -- see {@link SupportData}. Never
	 * emitted without {@link #PROP_ASSESSED_AT} beside it. */
	static final String PROP_LEVEL = "reliza:support:levelOfSupport";
	/** When the level or the assessment was made: a person's caller-supplied instant, or, beside
	 * {@link #PROP_LEVEL_SOURCE} RULE, when a person last saved that rule's value. NOT when the row
	 * was written. */
	static final String PROP_ASSESSED_AT = "reliza:support:assessedAt";
	/** Provenance of the level-of-support claim: written, value {@code RULE}, only when an
	 * organisation's support rule wrote the level (FDAW-20 3.9 item 10); absent when a person did. */
	static final String PROP_LEVEL_SOURCE = "reliza:support:source:levelOfSupport";
	/** The manufacturer's stated basis for the claim. See the emit site for why it ships. */
	public static final String PROP_JUSTIFICATION = "reliza:support:justification";
	static final String PROP_EOGS = "cdx:lifecycle:milestone:endOfGuaranteedSupport";
	public static final String PROP_EOS = "cdx:lifecycle:milestone:endOfSupport";
	static final String PROP_EOL = "cdx:lifecycle:milestone:endOfLife";
	static final String PROP_DEVICE_SUPPORT_RISK = "reliza:support:deviceSupportRisk";
	static final String PROP_DEVICE_EOS = "reliza:device:endOfSupport";
	static final String PROP_DEVICE_EOL = "reliza:device:endOfLife";
	public static final String PROP_DISCLOSURE = "reliza:support:disclosure";
	public static final String DISCLOSURE_CURRENT_STATE = "derived-non-attested-current-state";
	/**
	 * How many component nodes of a disclosed document could not be identified: no purl, no
	 * purl-shaped bom-ref and no cpe, so no support fact can ever be matched to them (SCORE-12
	 * ADR-7). Stamped beside {@link #PROP_DISCLOSURE} only when the marker is
	 * {@link #DISCLOSURE_CURRENT_STATE}, so an absent support property can be told apart from
	 * "this component cannot be looked up at all".
	 */
	public static final String PROP_UNIDENTIFIED = "reliza:support:unidentifiedComponents";
	/**
	 * How many component nodes of a disclosed document were identified but carry no support
	 * statement, because nobody assessed them (or the attestation was withdrawn). Same stamping
	 * rule as {@link #PROP_UNIDENTIFIED}. A node marked {@link #PROP_SELF} is not counted here
	 * (SCORE-58 ADR-8).
	 */
	static final String PROP_UNASSESSED = "reliza:support:unassessedComponents";
	/**
	 * The organization's own entry: written, value {@code true}, on a component node that is the
	 * organization's own release or artifact rather than a third-party dependency (SCORE-58
	 * ADR-3, built as SCORE-60). The support checks of the fda-premarket profile of
	 * {@code rearm bomutils score} do not judge such a node. In the reserved
	 * {@code reliza:support:} namespace, so {@link #stripReservedEverywhere} removes every copy
	 * an upload carried before the injector writes its own, and {@link #DISCLOSURE_PREFIXES}
	 * keeps it through the internal strip; it rides the support disclosure switch. Not
	 * {@link #PROP_PARTY}: that is a stored attestation fact, never derived from {@code isRoot}.
	 */
	public static final String PROP_SELF = "reliza:support:selfComponent";
	/**
	 * The justified unknowns of the FDA baseline (FDAW-1 D5): on a component that lacks its
	 * end-of-support date or its hash, the {@link io.reliza.model.JustifiedUnknownReason} name
	 * the manufacturer recorded for why the fact cannot be given. Nothing writes them yet: the
	 * writes from {@code SupportData} and the release SBOM's hash justifications land with
	 * FDAW-14. The fda-premarket profile of {@code rearm bomutils score} reads them, counting such a
	 * component as {@code justified} on {@code fda.component.end-of-support} and
	 * {@code fda.baseline.component-hash}. Under {@link #RELIZA_SUPPORT_PREFIX}, so
	 * {@link #stripReservedEverywhere} and {@link #stripOnly} already remove every copy an upload
	 * carried, with no code of their own: a justification in a document ReARM produces can only
	 * be ReARM's. Declared ahead of their writer so the taxonomy rows publish the names before a
	 * CLI release reads them ({@code CyclonedxTaxonomyDocSyncTest} needs an emitted literal at or
	 * under every documented name).
	 */
	public static final String PROP_JUSTIFIED_END_OF_SUPPORT = "reliza:support:justifiedUnknown:endOfSupport";
	/** See {@link #PROP_JUSTIFIED_END_OF_SUPPORT}: the hash's justification, same rules. */
	public static final String PROP_JUSTIFIED_HASH = "reliza:support:justifiedUnknown:hash";
	/**
	 * FDAW-168 3.6 (built as FDAW-208): on a node whose {@code hashes} ReARM added from a package registry, the value
	 * {@link #HASH_ORIGIN_PACKAGE_REGISTRY}: every entry of the node's {@code hashes} was added by ReARM and was not in
	 * the SBOM the build produced. A node carrying it loses its {@code hashes} with the mark in every sweep
	 * ({@link #stripReservedEverywhere}), so a registry hash never leaves without its mark.
	 */
	public static final String PROP_HASH_ORIGIN = "reliza:support:hashOrigin";
	/** The value of {@link #PROP_HASH_ORIGIN}. */
	public static final String HASH_ORIGIN_PACKAGE_REGISTRY = "PACKAGE_REGISTRY";
	/** Beside {@link #PROP_HASH_ORIGIN}: {@code npm}, {@code pypi} or {@code maven-central}. */
	public static final String PROP_HASH_REGISTRY = "reliza:support:hashRegistry";
	/** Beside {@link #PROP_HASH_ORIGIN}, only when a configured mirror served the file: {@code true}. No URL is written. */
	public static final String PROP_HASH_MIRROR = "reliza:support:hashMirror";
	/** Beside {@link #PROP_HASH_ORIGIN}: the name of the file the hashes are of. */
	public static final String PROP_HASH_FILE = "reliza:support:hashFile";
	/** Beside {@link #PROP_HASH_ORIGIN}: when ReARM downloaded and checked the file, RFC 3339 UTC. */
	public static final String PROP_HASH_FETCHED_AT = "reliza:support:hashFetchedAt";
	/**
	 * How many component nodes of a disclosed document carry {@link #PROP_SELF} (SCORE-58
	 * ADR-8). Same stamping rule as {@link #PROP_UNIDENTIFIED}; a self node is in neither other
	 * count.
	 */
	static final String PROP_SELF_COUNT = "reliza:support:selfComponents";
	/**
	 * The marker for a document we swept but did not inject into. A distinct value because
	 * the two say different things and a reader acts on the difference: CURRENT_STATE means
	 * "the support properties here were produced by current-state derivation", so an absent
	 * property means we hold no fact for that component. Stamping that on an egress that
	 * injects nothing would turn "this document carries no disclosure" into "we looked and
	 * there is nothing to report" -- across every component at once, including ones we DO
	 * hold an end-of-support date for. Same reasoning as applyToComponent's: absence is not
	 * a benign "supported".
	 */
	static final String DISCLOSURE_STRIPPED_ONLY = "provenance-stripped-no-disclosure";

	/** Server-owned namespaces: any reliza:support:* / reliza:device:* an uploader baked into the
	 * BOM is stripped before we write our own, so their presence provably came from HERE. This
	 * also covers the per-milestone reliza:support:source: and reliza:support:lastAssessed:
	 * properties below -- only the CDX standard milestone keys live outside this namespace and
	 * need an explicit strip. */
	public static final String RELIZA_SUPPORT_PREFIX = "reliza:support:";
	static final String RELIZA_DEVICE_PREFIX = "reliza:device:";
	/**
	 * Everything ReARM namespaces, disclosure and internal alike.
	 *
	 * <p>The "include internal metadata" flag is defined by SUBTRACTION from this: an internal
	 * marker is a reliza-namespaced property that is not part of the support disclosure. Writing
	 * the rule that way round is deliberate -- a future {@code reliza:foo:} property added
	 * anywhere in the codebase is internal by default and gets stripped, which is the safe
	 * direction for a flag whose promise is "only the manufacturer's own content". An
	 * allow-list of known-internal prefixes would leak every marker nobody remembered to add.
	 */
	static final String RELIZA_NAMESPACE_PREFIX = "reliza:";
	/**
	 * The reliza namespaces that ARE the support disclosure, and therefore survive an internal
	 * strip.
	 *
	 * <p>{@code reliza:device:*} belongs here and not on the internal side, though it is not
	 * spelled {@code reliza:support:}. Those two properties carry the DEVICE's own support
	 * window -- the section 524B commitment -- stamped by {@link #inject} as part of the same
	 * disclosure and read by the same auditor. Classing them as ReARM-internal would let an
	 * export ask for the support disclosure and silently receive it with the device window
	 * removed, which is the one combination an FDA premarket submission cannot use.
	 */
	private static final Set<String> DISCLOSURE_PREFIXES =
			Set.of(RELIZA_SUPPORT_PREFIX, RELIZA_DEVICE_PREFIX);
	/**
	 * rebom's record on a merged release BOM that file components were left out of it, and how
	 * many (SCORE-11, design ADR-5): written at merge time into {@code metadata.properties} when
	 * the export asked for {@code excludeFileComponents}.
	 */
	public static final String FILE_COMPONENTS_EXCLUDED_PROPERTY = "reliza:export:fileComponentsExcluded";
	/**
	 * rebom's record on a merged release BOM that dependency references resolving to no
	 * component or service were dropped from it, and how many (SCORE-14, design ADR-3): written
	 * at merge time into {@code metadata.properties}, only when something was dropped.
	 */
	public static final String DANGLING_REFS_DROPPED_PROPERTY = "reliza:export:danglingRefsDropped";
	/**
	 * rebom's marker on a component of a merged product BOM that stands for a component release
	 * ReARM holds no SBOM for (SCORE-15, design ADR-3): its value says why, and the document's
	 * {@code compositions} state that component's dependencies unknown.
	 */
	static final String SBOM_MISSING_PROPERTY = "reliza:sbom:missing";
	/**
	 * rebom's record on a component of a merged release or product BOM of a listed licence
	 * expression the merge dropped in favour of the licence kept on that node (SCORE-44, design
	 * ADR-1): one entry per distinct dropped expression, the value the expression as the input
	 * listed it.
	 */
	public static final String DROPPED_LICENSE_PROPERTY = "reliza:license:dropped";
	/**
	 * rebom's record on the root of a merged release BOM of an uploaded root that described the
	 * release itself and was folded into it (SCORE-57, design ADR-5): one entry per folded root,
	 * the value that root's bom-ref.
	 */
	public static final String FOLDED_ROOT_PROPERTY = "reliza:export:foldedRoot";
	/**
	 * rebom's record on the root of a merged release BOM whose merge made top-level components that no
	 * dependency entry named direct dependencies of that root: their number, as a decimal string (FDAW-160
	 * 3.1). It travels with the node into a product. rebom removes it from every document it did not merge,
	 * so a copy reaching here is rebom's own.
	 */
	public static final String DEPENDENCIES_INFERRED_PROPERTY = "reliza:export:dependenciesInferred";
	/**
	 * ReARM's record, on a component, of the bom-refs the FLAT structure added to that component's dependsOn to
	 * restate containment (FDAW-416 3.10): a JSON array of strings. Written only by {@link FlatComponents#lift};
	 * reserved inbound ({@link #isReservedNamespace}) and kept by the internal strip
	 * ({@link #DOCUMENT_RECORD_PROPERTIES}).
	 */
	public static final String CONTAINMENT_DEPENDS_ON_PROPERTY = "reliza:export:containmentDependsOn";
	/**
	 * rebom's stamp, value {@code true}, on the {@code metadata.component} of every merged
	 * release BOM it builds; it travels into a product export on each component release's root
	 * (SCORE-58 ADR-5, built as SCORE-60). The injector reads it to decide {@link #PROP_SELF}
	 * for a node it holds no row for. Internal, so deliberately NOT in
	 * {@link #DOCUMENT_RECORD_PROPERTIES}: the internal strip removes it, a reader needs the
	 * marker, not the stamp. rebom removes it from every document it did not merge (SCORE-60
	 * ADR-9), so a copy reaching here is rebom's own.
	 */
	static final String RELEASE_NODE_PROPERTY = "reliza:export:releaseNode";
	/**
	 * rebom's record on a merged product BOM of how many components carry
	 * {@link #SBOM_MISSING_PROPERTY} (SCORE-15, design ADR-3): written at merge time into
	 * {@code metadata.properties}, only when there is one.
	 */
	public static final String COMPONENTS_WITHOUT_SBOM_PROPERTY = "reliza:export:componentsWithoutSbom";
	/**
	 * rebom's records on every merged release and product BOM of what the default merge left out,
	 * removed or added (FDAW-6, design 3.3): written by its last pass into {@code metadata.properties},
	 * always, {@code "0"} included, each this merge's count plus what its inputs recorded. Components
	 * the generator marked as development, test or build tools that were left out.
	 */
	public static final String DEV_COMPONENTS_EXCLUDED_PROPERTY = "reliza:export:devComponentsExcluded";
	/** See {@link #DEV_COMPONENTS_EXCLUDED_PROPERTY}: components with {@code scope: excluded} that were left out. */
	public static final String EXCLUDED_SCOPE_DROPPED_PROPERTY = "reliza:export:excludedScopeDropped";
	/** See {@link #DEV_COMPONENTS_EXCLUDED_PROPERTY}: personal-data properties and fields (maintainer e-mails, npm handles) removed or edited. */
	public static final String PERSONAL_DATA_STRIPPED_PROPERTY = "reliza:export:personalDataStripped";
	/** See {@link #DEV_COMPONENTS_EXCLUDED_PROPERTY}: local build paths and {@code file:} references removed. */
	public static final String LOCAL_PATHS_STRIPPED_PROPERTY = "reliza:export:localPathsStripped";
	/** See {@link #DEV_COMPONENTS_EXCLUDED_PROPERTY}: URL fields whose credential userinfo was removed. */
	public static final String CREDENTIALS_STRIPPED_PROPERTY = "reliza:export:credentialsStripped";
	/** See {@link #DEV_COMPONENTS_EXCLUDED_PROPERTY}: top-level components in no dependency entry, linked under the root. */
	public static final String ORPHAN_COMPONENTS_LINKED_PROPERTY = "reliza:export:orphanComponentsLinked";
	/**
	 * See {@link #DEV_COMPONENTS_EXCLUDED_PROPERTY}: components with {@code scope: optional} (and their
	 * nested components) that a profile with componentScope RUNTIME_ONLY left out (FDAW-19); written
	 * only by a merge that ran that pass.
	 */
	public static final String OPTIONAL_SCOPE_DROPPED_PROPERTY = "reliza:export:optionalScopeDropped";
	/**
	 * The seven records of {@link #DEV_COMPONENTS_EXCLUDED_PROPERTY}, in the order rebom writes them,
	 * {@link #OPTIONAL_SCOPE_DROPPED_PROPERTY} last (FDAW-19). A merge writes the record of a pass only
	 * when the pass ran.
	 */
	static final List<String> MERGE_COUNT_PROPERTIES = List.of(DEV_COMPONENTS_EXCLUDED_PROPERTY,
			EXCLUDED_SCOPE_DROPPED_PROPERTY, PERSONAL_DATA_STRIPPED_PROPERTY, LOCAL_PATHS_STRIPPED_PROPERTY,
			CREDENTIALS_STRIPPED_PROPERTY, ORPHAN_COMPONENTS_LINKED_PROPERTY, OPTIONAL_SCOPE_DROPPED_PROPERTY);
	/**
	 * ReARM's record, written at the export seam into {@code metadata.properties} by
	 * {@link OverlayClassificationExclusion} (FDAW-20 3.8 item 5), of how many nodes (with their nested components)
	 * were left out because the organization classified them as development tools; absent when none was. A
	 * document record ({@link #DOCUMENT_RECORD_PROPERTIES}), and removed from every node but
	 * {@code metadata.properties} on every egress ({@link #stripMergeCountCopies}); not one of rebom's
	 * {@link #MERGE_COUNT_PROPERTIES}.
	 */
	public static final String DEV_CLASSIFIED_EXCLUDED_PROPERTY = "reliza:export:devClassifiedExcluded";
	/**
	 * ReARM's record, written at the export seam into {@code metadata.properties} by
	 * {@link OverlayClassificationExclusion#include} (FDAW-280 3.3) when the release SBOM export asked to list the
	 * components the organization classified as development tools: how many nodes (with their nested components) the
	 * document lists although DEV; absent when none. Never beside {@link #DEV_CLASSIFIED_EXCLUDED_PROPERTY}. A document
	 * record ({@link #DOCUMENT_RECORD_PROPERTIES}), and removed from every node but {@code metadata.properties} on every
	 * egress ({@link #stripMergeCountCopies}).
	 */
	public static final String DEV_CLASSIFIED_INCLUDED_PROPERTY = "reliza:export:devClassifiedIncluded";
	/**
	 * ReARM's record, value {@code true}, written at the export seam into {@code metadata.properties} by
	 * {@link OverlayClassificationExclusion#markUnavailable} (FDAW-385 3.1) when the overlay step of a release SBOM that
	 * was not asked to include the DEV-classified components failed: none was left out for that classification and no
	 * overlay value is in the document; absent otherwise. Finalize and a TEA publication refuse a document that carries
	 * it, so the seam removes every inbound copy first ({@link OverlayClassificationExclusion#stripUnavailable}). A
	 * document record ({@link #DOCUMENT_RECORD_PROPERTIES}), never beside either count above.
	 */
	public static final String DEV_CLASSIFICATION_UNAVAILABLE_PROPERTY = "reliza:export:devClassificationUnavailable";
	/**
	 * ReARM's statement, inside the signed payload of a merged JSON export, that the served
	 * document carries a root signature ({@code "true"}) or not ({@code "false"}); written last on
	 * the egress by {@link SbomExportSigningService} (SCORE-31 ADR-8, SCORE-33 section 3.5).
	 */
	static final String SIGNED_PROPERTY = "reliza:export:signed";
	/** Why a merged JSON export is unsigned: a {@code SbomExportSigningService.UnsignedReason} name. */
	static final String UNSIGNED_REASON_PROPERTY = "reliza:export:unsignedReason";
	/** The {@code keyId} of the organization key that signed a merged JSON export. */
	static final String SIGNATURE_KEY_ID_PROPERTY = "reliza:export:signatureKeyId";
	/**
	 * The three signing records: statements only the export signer makes, so every egress sweep
	 * removes a copy that arrived in an uploaded document ({@link #isReservedNamespace}), and the
	 * internal-metadata strip keeps the one the signer wrote ({@link #DOCUMENT_RECORD_PROPERTIES}).
	 */
	static final Set<String> SIGNING_RECORD_PROPERTIES = Set.of(SIGNED_PROPERTY, UNSIGNED_REASON_PROPERTY,
			SIGNATURE_KEY_ID_PROPERTY);
	/**
	 * The root JSF signature member. Only the merged export's signer writes one; an uploaded
	 * document's root signature is removed by the egress sweep ({@link #stripInboundSignature}).
	 */
	static final String NODE_SIGNATURE = "signature";
	/**
	 * Reliza-namespaced properties that describe the served document itself and so survive the
	 * internal-metadata strip, by exact name. Not a prefix: the strip's rule stays "every reliza
	 * property nobody named is internal", and this names one.
	 *
	 * <p>{@link #FILE_COMPONENTS_EXCLUDED_PROPERTY} is here because it is the only thing in the
	 * file that says components were left out of it. Stripping it from an export that asked to
	 * leave out file components -- and the Export Release BOM dialog sends
	 * {@code includeInternalMetadata=false} by default -- would hand the reader a document that
	 * silently lacks part of the product's inventory, which is the opposite of what an internal
	 * strip is for.
	 *
	 * <p>{@link #DANGLING_REFS_DROPPED_PROPERTY} is here for the same reason (SCORE-14 ADR-6): it
	 * says the served document lacks part of its inputs' dependency graph. rebom's
	 * {@code reliza:export:bomRefsDeduplicated} is not: a fold loses nothing.
	 *
	 * <p>{@link #SBOM_MISSING_PROPERTY} and {@link #COMPONENTS_WITHOUT_SBOM_PROPERTY} are here
	 * because they ARE the explicitly identified unknown (SCORE-15 ADR-3, CISA 2026): without
	 * them a reader cannot tell a component release ReARM holds no SBOM for from one whose SBOM
	 * lists nothing. The first sits on components, which the strip walks as well.
	 *
	 * <p>{@link #DROPPED_LICENSE_PROPERTY} is here because it is the record that a merge dropped a
	 * listed licence expression on that node (SCORE-44 ADR-5): without it a reader cannot tell
	 * why the node's licence differs from the consumer's SBOM. It sits on components too.
	 *
	 * <p>{@link #FOLDED_ROOT_PROPERTY} is here because it is the record that the release node took
	 * its description, supplier and licence from an uploaded root folded into it (SCORE-57 ADR-5):
	 * without it a reader cannot tell where those fields came from. It sits on
	 * {@code metadata.component}, and on that node's copy in a product above it.
	 *
	 * <p>{@link #DEPENDENCIES_INFERRED_PROPERTY} is here because it is the record of which node's
	 * dependency list ReARM made up (FDAW-160 3.3): the merge listed components no dependency entry named
	 * as that node's direct dependencies, and the document's {@code compositions} entry with
	 * {@code aggregate: unknown} names the node. Without it a reader, and the missing-information
	 * document, cannot tell which node's dependency structure was not determined. It sits on
	 * {@code metadata.component}, and on that node's copy in a product above it.
	 *
	 * <p>{@link #SIGNED_PROPERTY}, {@link #UNSIGNED_REASON_PROPERTY} and
	 * {@link #SIGNATURE_KEY_ID_PROPERTY} are here because they say whether the served document is
	 * signed, by which key, or why not (SCORE-33 section 3.5): stripping them would leave a reader
	 * unable to tell a pre-signing export from an unsigned one.
	 *
	 * <p>The seven {@link #MERGE_COUNT_PROPERTIES} are here for the reason the file count is (FDAW-6
	 * design 3.3): each says how the served document differs from its inputs, components left out
	 * ({@link #DEV_COMPONENTS_EXCLUDED_PROPERTY}, {@link #EXCLUDED_SCOPE_DROPPED_PROPERTY},
	 * {@link #OPTIONAL_SCOPE_DROPPED_PROPERTY}), fields
	 * removed ({@link #PERSONAL_DATA_STRIPPED_PROPERTY}, {@link #LOCAL_PATHS_STRIPPED_PROPERTY},
	 * {@link #CREDENTIALS_STRIPPED_PROPERTY}) or dependency edges added
	 * ({@link #ORPHAN_COMPONENTS_LINKED_PROPERTY}); the default export declines internal metadata, and
	 * a reader of it must still see them. The set is derived from that list (FDAW-19), so a record
	 * added to the list cannot be stripped by being missed here.
	 */
	static final Set<String> DOCUMENT_RECORD_PROPERTIES = Stream.concat(Stream.of(
			FILE_COMPONENTS_EXCLUDED_PROPERTY, DANGLING_REFS_DROPPED_PROPERTY, SBOM_MISSING_PROPERTY,
			COMPONENTS_WITHOUT_SBOM_PROPERTY, DROPPED_LICENSE_PROPERTY, FOLDED_ROOT_PROPERTY,
			DEPENDENCIES_INFERRED_PROPERTY, SIGNED_PROPERTY, UNSIGNED_REASON_PROPERTY, SIGNATURE_KEY_ID_PROPERTY,
			DisplayedVersion.PROPERTY, DEV_CLASSIFIED_EXCLUDED_PROPERTY, DEV_CLASSIFIED_INCLUDED_PROPERTY,
			DEV_CLASSIFICATION_UNAVAILABLE_PROPERTY, CONTAINMENT_DEPENDS_ON_PROPERTY),
			MERGE_COUNT_PROPERTIES.stream())
			.collect(Collectors.toUnmodifiableSet());
	/**
	 * The document-level attestation block (CycloneDX 1.6+), server-owned exactly like the
	 * reliza namespaces above -- and NOT reachable by the property sweep, which walks property
	 * KEYS. An uploader-forged block here would otherwise be served back under our attribution.
	 */
	static final String NODE_DECLARATIONS = "declarations";
	private static final String FIELD_BOM_REF = "bom-ref";
	/**
	 * Prefix for a {@code bom-ref} THIS CLASS assigned to a component that arrived without one,
	 * so a claim has something to target. Reserved like the property namespaces, and load-bearing
	 * for two reasons beyond tidiness.
	 *
	 * <p><b>It cannot silently resolve someone else's dangling edge.</b> Assigning the bare
	 * component key would mean a document whose {@code dependencies[].dependsOn} named a purl
	 * that no component carried as a {@code bom-ref} suddenly had that edge resolve -- a
	 * support-disclosure feature quietly changing the dependency-graph semantics of a served
	 * BOM it did not author. A prefixed ref matches nothing that was already there.
	 *
	 * <p><b>It is removable.</b> {@link #stripAssignedBomRefs} takes them back out, so a caller
	 * that injects and then strips (the VDR enrichment path) is left with the document it would
	 * have had, rather than with our scaffolding embedded in it.
	 */
	static final String ASSIGNED_REF_PREFIX = "reliza:bomref:";
	/**
	 * The CycloneDX versions that define {@code declarations} -- 1.6 and everything after it.
	 *
	 * <p>Explicit membership rather than {@code ordinal() >= CYCLONEDX_1_6.ordinal()}, which
	 * would be wrong and quietly so: {@link SpecVersion} declares four unrelated format
	 * families in one enum, so every SPDX, SARIF, OpenVEX and CSAF member outranks
	 * {@code CYCLONEDX_1_6} and an ordinal test would call an SPDX document declarations-capable.
	 */
	private static final Set<SpecVersion> DECLARATIONS_CAPABLE = EnumSet.of(
			SpecVersion.CYCLONEDX_1_6, SpecVersion.CYCLONEDX_1_7, SpecVersion.CYCLONEDX_2_0);
	/** Standard milestone keys we replace (never duplicate) on a component we attest. */
	private static final Set<String> MILESTONE_KEYS = Set.of(PROP_EOGS, PROP_EOS, PROP_EOL);

	/**
	 * Bundle of a component's identity row plus its stored attestation, keyed for the
	 * injector's {@code factsByKey}. {@code support} is null when the component resolved
	 * but was never assessed. {@code supportRow} and {@code supportRevision} are the uuid and
	 * revision of the support row {@code support} was parsed from (FDAW-30 3.5 step 6), null and 0
	 * when there is none or its payload did not parse.
	 */
	public record ComponentSupportFacts(SbomComponent component, SupportData support, UUID supportRow,
			int supportRevision) {

		/** Facts without the support row's identity, as before FDAW-30. */
		public ComponentSupportFacts(SbomComponent component, SupportData support) {
			this(component, support, null, 0);
		}

		/** Milestones asserted by this attestation; empty when none (or when unassessed). */
		public Map<SupportMilestoneType, SupportMilestoneFact> milestones() {
			return null == support ? Map.of() : support.milestones();
		}

		/**
		 * Most recent assessment instant across the attestation and its milestones, or null.
		 * Used only to break a tie between two encoding-variant rows for the same identity,
		 * so it must not throw on an unparseable stored value -- an unusable timestamp simply
		 * does not participate in the comparison.
		 */
		public ZonedDateTime mostRecentlyAssessed() {
			if (null == support) return null;
			return Stream.concat(
							Stream.of(support.assessedAt()),
							support.milestones().values().stream().map(SupportMilestoneFact::lastAssessed))
					.filter(Objects::nonNull)
					.map(SupportBomInjector::parseInstantOrNull)
					.filter(Objects::nonNull)
					.max(ZonedDateTime::compareTo)
					.orElse(null);
		}
	}

	/** Lenient parse of a stored RFC-3339 instant string; null when absent or malformed. */
	static ZonedDateTime parseInstantOrNull(String value) {
		if (null == value || value.isBlank()) return null;
		try {
			return ZonedDateTime.parse(value);
		} catch (DateTimeParseException e) {
			return null;
		}
	}

	private static String cdxMilestoneKey(SupportMilestoneType type) {
		return switch (type) {
			case END_OF_GUARANTEED_SUPPORT -> PROP_EOGS;
			case END_OF_SUPPORT -> PROP_EOS;
			case END_OF_LIFE -> PROP_EOL;
		};
	}

	private static String milestoneSuffix(SupportMilestoneType type) {
		return switch (type) {
			case END_OF_GUARANTEED_SUPPORT -> "endOfGuaranteedSupport";
			case END_OF_SUPPORT -> "endOfSupport";
			case END_OF_LIFE -> "endOfLife";
		};
	}

	/**
	 * The person who recorded an attestation, for {@code evidence[].author} -- DECISION D4.
	 *
	 * <p><b>Name and role, never an email address.</b> A name identifies the attester to a
	 * reviewer, which is the point; an email adds nothing a regulator needs and turns a
	 * redistributable BOM into a harvestable contact list.
	 *
	 * <p>The role does NOT travel in {@code author}. CycloneDX's {@code organizationalContact}
	 * is {@code additionalProperties: false} over {@code bom-ref}/{@code name}/{@code email}/
	 * {@code phone} -- it has no role field, so writing one there produces a document that
	 * fails the 1.6 schema. It goes in the evidence {@code description} instead, which is a
	 * free-text field meant for exactly this. Both halves of D4 still reach the reader; only
	 * the slot differs, because the standard has no better one.
	 */
	public record Attester(String name, String role) {
		public Attester {
			// D4 ENFORCED BY CONSTRUCTION, not by remembering not to read the email field.
			//
			// UserData.name comes from the IdP's `name` claim, and Keycloak/Okta/Entra
			// deployments routinely fall back to the username -- which is an email address.
			// A user provisioned without a display name would therefore have shipped
			// "jane@acme.example" as evidence[].author.name in a redistributable BOM: exactly
			// the harvestable contact list D4 forbids, arriving through the one door D4 did
			// not think to watch. Not emitting ud.getEmail() is not sufficient protection.
			//
			// An unnamed attester is dropped rather than masked. A partially redacted address
			// is still a contact hint, and "no author" is a state this emitter already handles
			// honestly.
			if (null != name && name.contains("@")) {
				name = null;
			}
		}
	}

	/**
	 * The document-scoped inputs to the {@code declarations} block: who the assessing
	 * organization is, and how to name the people behind {@code assertedBy} UUIDs.
	 *
	 * <p>Passed in rather than looked up here because this class is pure and deliberately
	 * repository-free; {@code SupportInjectionService} owns the user lookup D4 requires.
	 *
	 * <p>A null context means EMIT NO DECLARATIONS -- which is what the frozen-snapshot path
	 * wants until it decides what an attested-as-of document should claim, and what the
	 * property-only overloads below give existing callers.
	 */
	public record DeclarationContext(String organizationName, Map<UUID, Attester> attesters) {
		public DeclarationContext {
			attesters = (null == attesters) ? Map.of() : Map.copyOf(attesters);
		}

		Attester attester(UUID assertedBy) {
			return (null == assertedBy) ? null : attesters.get(assertedBy);
		}
	}

	/**
	 * Identity key of a component node: the preserving-canonical purl (byte-compatible with
	 * how rebom persists {@code sbom_components.canonical_purl}), else a purl written only in the
	 * {@code bom-ref} canonicalised the same way, else the raw cpe, else null (a component with
	 * none of them cannot match a stored row).
	 *
	 * <p>The bom-ref step exists for tools that put a component's purl in its bom-ref and leave
	 * the purl field empty (Trivy does this for Go's {@code stdlib}). Only a bom-ref that parses
	 * as a purl is a key: any other bom-ref is a per-document label, never an identity
	 * (SCORE-12 ADR-6, ADR-10). The purl field always wins over the bom-ref.
	 */
	public static String componentKey(JsonNode component) {
		if (component == null || !component.isObject()) {
			return null;
		}
		JsonNode purl = component.get("purl");
		if (purl != null && purl.isTextual() && !purl.asText().isBlank()) {
			String canonical = canonicalPurlOrNull(purl.asText());
			if (canonical != null) {
				return canonical;
			}
			// A non-pkg / unparseable purl falls through to the bom-ref, then cpe.
		}
		JsonNode bomRef = component.get(FIELD_BOM_REF);
		if (bomRef != null && bomRef.isTextual() && bomRef.asText().startsWith("pkg:")
				&& parsesAsPurl(bomRef.asText())) {
			String canonical = canonicalPurlOrNull(bomRef.asText());
			if (canonical != null) {
				return canonical;
			}
		}
		JsonNode cpe = component.get("cpe");
		if (cpe != null && cpe.isTextual() && !cpe.asText().isBlank()) {
			return cpe.asText();
		}
		return null;
	}

	private static String canonicalPurlOrNull(String purl) {
		try {
			return Utils.canonicalizePurlPreservingEncoding(purl);
		} catch (RuntimeException malformed) {
			return null;
		}
	}

	/**
	 * The parse {@code SupportInjectionService.resolveSupportFactsForBom} applies to a key, so a
	 * bom-ref is a key only when the facts lookup could read it. {@code +} (Debian versions,
	 * {@code g++}) is encoded first exactly as the lookup encodes it, so the two parses cannot
	 * disagree.
	 */
	private static boolean parsesAsPurl(String candidate) {
		try {
			new PackageURL(candidate.replace("+", "%2B"));
			return true;
		} catch (MalformedPackageURLException notAPurl) {
			return false;
		}
	}

	/**
	 * Every resolvable component identity key in the BOM. Recurses nested
	 * {@code components[].components[]} and includes {@code metadata.component} (the root
	 * self-component) -- the flat extraction loop used elsewhere would miss nested children.
	 */
	public static Set<String> collectKeys(JsonNode bom) {
		Set<String> keys = new LinkedHashSet<>();
		if (bom == null || !bom.isObject()) {
			return keys;
		}
		collectFrom(bom.get("components"), keys);
		JsonNode metadata = bom.get("metadata");
		if (metadata != null && metadata.isObject()) {
			JsonNode root = metadata.get("component");
			addKey(root, keys);
			if (root != null) {
				collectFrom(root.get("components"), keys);
			}
		}
		return keys;
	}

	private static void collectFrom(JsonNode components, Set<String> keys) {
		if (components == null || !components.isArray()) {
			return;
		}
		for (JsonNode c : components) {
			addKey(c, keys);
			collectFrom(c.get("components"), keys);
		}
	}

	private static void addKey(JsonNode component, Set<String> keys) {
		String key = componentKey(component);
		if (key != null) {
			keys.add(key);
		}
	}

	/**
	 * Append per-component support properties onto every matched component node, and a
	 * document-level disclosure marker on {@code metadata.properties} labelling this as the
	 * derived, non-attested, current-state view (not the frozen attested record). Mutates and
	 * returns the same tree. {@code factsByKey} is keyed by {@link #componentKey}; a component
	 * with no entry, or whose facts carry no milestones, gets nothing (absence is not a benign
	 * "supported"). {@code asOf} is the derivation clock (now for the live view).
	 * No device context: neither the device-support-risk verdict nor the device-anchor
	 * properties are emitted.
	 */
	public static JsonNode inject(JsonNode bom, Map<String, ComponentSupportFacts> factsByKey, LocalDate asOf) {
		return inject(bom, factsByKey, asOf, null);
	}

	/**
	 * As {@link #inject(JsonNode, Map, LocalDate)}, but for a PRODUCT (device) download also
	 * (a) stamps the discriminated {@code reliza:support:deviceSupportRisk} verdict
	 * ({@link DeviceSupportRisk}) on every assessed component, and (b) stamps the device's own
	 * support window ({@code reliza:device:endOfSupport}/{@code endOfLife}) on
	 * {@code metadata.component} so each per-component verdict is independently re-checkable from
	 * the file alone. {@code device} is null on a non-PRODUCT release or when the download has no
	 * unambiguous device release, in which case neither is emitted (the raw component milestone
	 * dates are still injected).
	 */
	public static JsonNode inject(JsonNode bom, Map<String, ComponentSupportFacts> factsByKey, LocalDate asOf,
			DeviceLifecycle device) {
		return inject(bom, factsByKey, asOf, device, null);
	}

	/**
	 * As above, additionally emitting the document-level {@code declarations} block (Layer B)
	 * when {@code declarationContext} is non-null and the document is CycloneDX 1.6 or later.
	 *
	 * <p>Layer B rides the SAME setting as the properties, because it is the same disclosure
	 * said in the standard's own vocabulary rather than a second, separately-governed one. The
	 * inbound strip does NOT ride it -- see {@link #stripInboundDeclarations}.
	 */
	public static JsonNode inject(JsonNode bom, Map<String, ComponentSupportFacts> factsByKey, LocalDate asOf,
			DeviceLifecycle device, DeclarationContext declarationContext) {
		return inject(bom, factsByKey, asOf, device, declarationContext, Map.of());
	}

	/**
	 * As above, additionally writing {@link #PROP_JUSTIFIED_HASH} = the code's name on every node whose
	 * {@code hashes} is absent or empty and whose {@link #componentKey} is in
	 * {@code hashJustificationsByKey} (FDAW-1 D5, FDAW-14 3.5): the release SBOM head's hash
	 * justifications. Independent of a support row (a node with no {@code sbom_components} row can be
	 * justified), applied to {@code metadata.component} and every nested node as the support facts are,
	 * and never beside a hash. Nothing is stamped in {@code metadata.properties} for hashes.
	 */
	public static JsonNode inject(JsonNode bom, Map<String, ComponentSupportFacts> factsByKey, LocalDate asOf,
			DeviceLifecycle device, DeclarationContext declarationContext,
			Map<String, JustifiedUnknownReason> hashJustificationsByKey) {
		return inject(bom, factsByKey, asOf, device, declarationContext, hashJustificationsByKey,
				RegistryHashFacts.none());
	}

	/**
	 * As above, additionally writing a package registry hash (FDAW-168 3.6, built as FDAW-208) on every node of
	 * {@code components[]} at any depth and of the root's children that is hashless after the sweep, is not the
	 * organization's own entry ({@link #PROP_SELF}) and whose {@code RegistryHashKey.of} key, with the facts' skip
	 * patterns and hosts, has a FOUND fact: {@code hashes} = the fact's entries, then {@link #PROP_HASH_ORIGIN},
	 * {@link #PROP_HASH_REGISTRY}, {@link #PROP_HASH_MIRROR} (only through a mirror), {@link #PROP_HASH_FILE} and
	 * {@link #PROP_HASH_FETCHED_AT}. Such a node then has a hash, so no {@link #PROP_JUSTIFIED_HASH} is written on it.
	 * {@code metadata.component} itself never gets one. An empty {@code registryHashes} writes nothing.
	 */
	public static JsonNode inject(JsonNode bom, Map<String, ComponentSupportFacts> factsByKey, LocalDate asOf,
			DeviceLifecycle device, DeclarationContext declarationContext,
			Map<String, JustifiedUnknownReason> hashJustificationsByKey, RegistryHashFacts registryHashes) {
		if (bom == null || !bom.isObject() || factsByKey == null) {
			return bom;
		}
		Map<String, JustifiedUnknownReason> hashCodes =
				null == hashJustificationsByKey ? Map.of() : hashJustificationsByKey;
		RegistryHashFacts registry = null == registryHashes ? RegistryHashFacts.none() : registryHashes;
		// reliza:support:* and reliza:device:* are server-owned namespaces. Strip EVERY occurrence
		// anywhere in the tree BEFORE we write our own -- not just the component array but pedigree,
		// services, metadata.tools.components, vulnerabilities, etc. -- so an uploader cannot spoof
		// our provenance on any document that passes through here. See the class javadoc for the
		// exact scope of that guarantee: it is not every served document.
		stripReservedEverywhere(bom);
		stripMergeCountCopies(bom);
		stripInboundDeclarations((ObjectNode) bom);
		stripInboundSignature((ObjectNode) bom);
		stripAssignedBomRefs(bom);
		injectInto(bom.get("components"), factsByKey, asOf, device, hashCodes, registry);
		// metadata.component is the root self-component (injected too if matched). The
		// document-level disclosure marker is ALWAYS stamped so the download is labelled
		// non-attested current-state -- creating metadata if the BOM somehow lacks it.
		JsonNode metadata = bom.get("metadata");
		ObjectNode metaObj;
		if (metadata != null && metadata.isObject()) {
			metaObj = (ObjectNode) metadata;
			JsonNode root = metaObj.get("component");
			if (root != null && root.isObject()) {
				// the root is the release itself: never a registry hash (FDAW-168 3.6 step 1)
				applyToComponent((ObjectNode) root, factsByKey, asOf, device, hashCodes, RegistryHashFacts.none());
				injectInto(root.get("components"), factsByKey, asOf, device, hashCodes, registry);
			}
		} else {
			metaObj = ((ObjectNode) bom).putObject("metadata");
		}
		// Stamp the device's own support window on metadata.component (the device self-component)
		// so a reader can recompute every deviceSupportRisk verdict from the file alone.
		if (device != null && device.declaresAnyDate()) {
			JsonNode root = metaObj.get("component");
			if (root != null && root.isObject()) {
				ArrayNode rootProps = properties((ObjectNode) root);
				if (device.endOfSupport() != null) {
					addProperty(rootProps, PROP_DEVICE_EOS, device.endOfSupport().toString());
				}
				if (device.endOfLife() != null) {
					addProperty(rootProps, PROP_DEVICE_EOL, device.endOfLife().toString());
				}
			}
		}
		// Exactly one disclosure marker (the global sweep already removed any forged one).
		ArrayNode metaProps = properties(metaObj);
		addProperty(metaProps, PROP_DISCLOSURE, DISCLOSURE_CURRENT_STATE);
		stampComponentCounts((ObjectNode) bom, metaProps, factsByKey);
		emitDeclarations((ObjectNode) bom, factsByKey, declarationContext);
		return bom;
	}

	/**
	 * The three count properties of a disclosed document (SCORE-12 ADR-7, SCORE-58 ADR-8),
	 * written once each, also when 0. The walk is the one {@link #collectKeys} makes, and it
	 * counts component NODES, not distinct keys: two nodes with the same purl count twice, as
	 * they do in a score's total. "Assessed" means {@link #applyToComponent} writes a support
	 * statement on the node. A node carrying {@link #PROP_SELF} (written by this inject call:
	 * the sweep removed every other copy) is counted self and in neither other count, so
	 * {@code unidentified + unassessed + self + (keyed non-self nodes with a statement) = nodes}.
	 */
	private static void stampComponentCounts(ObjectNode bom, ArrayNode metaProps,
			Map<String, ComponentSupportFacts> factsByKey) {
		int unidentified = 0;
		int unassessed = 0;
		int self = 0;
		for (ObjectNode component : collectComponentNodes(bom)) {
			String key = componentKey(component);
			if (carriesProperty(component, PROP_SELF, "true")) {
				self++;
			} else if (key == null) {
				unidentified++;
			} else if (emittableSupport(factsByKey.get(key)) == null) {
				unassessed++;
			}
		}
		addProperty(metaProps, PROP_UNIDENTIFIED, Integer.toString(unidentified));
		addProperty(metaProps, PROP_UNASSESSED, Integer.toString(unassessed));
		addProperty(metaProps, PROP_SELF_COUNT, Integer.toString(self));
	}

	/**
	 * Strip the server-owned namespaces and mark the document as swept, injecting NOTHING.
	 * For egresses that must not carry an uploader's forged support claim but do not (yet)
	 * carry ours either: the merged release SBOM export and the SPDX-augmented download.
	 *
	 * <p>Marked with {@link #DISCLOSURE_STRIPPED_ONLY}, never the current-state value -- see
	 * that constant for why the distinction is load-bearing rather than cosmetic.
	 */
	public static JsonNode stripOnly(JsonNode bom) {
		if (!sweepServerOwnedNamespaces(bom)) {
			return bom;
		}
		JsonNode metadata = bom.get("metadata");
		ObjectNode metaObj = (metadata != null && metadata.isObject())
				? (ObjectNode) metadata
				: ((ObjectNode) bom).putObject("metadata");
		addProperty(properties(metaObj), PROP_DISCLOSURE, DISCLOSURE_STRIPPED_ONLY);
		return bom;
	}

	/**
	 * Strip the server-owned namespaces and say NOTHING -- no disclosure marker.
	 *
	 * <p>For the one case where silence is the honest answer: a caller that explicitly sent
	 * {@code includeSupportMetadata=false}. The marker exists to disambiguate an ABSENT support
	 * property -- "we hold no attestation for this component" versus "this document asserts
	 * nothing about support" -- and that ambiguity is real only in a document that is making a
	 * support statement at all. A caller who has declined the disclosure outright is not making
	 * one, so the marker has nothing to qualify and is simply our name on their file.
	 *
	 * <p>NOT the org-DISABLED path, which keeps its marker. That document is the product of an
	 * organization-wide policy the reader had no part in, and it is exactly where "why is there
	 * no support data here?" needs an answer. The distinction is deliberate: silence is only
	 * correct when the person holding the file is the one who asked for it.
	 *
	 * <p>The STRIP itself is unchanged and unconditional -- an uploader's forged
	 * {@code reliza:support:*} is removed here as everywhere else. Only the marker is withheld.
	 */
	public static JsonNode stripSilently(JsonNode bom) {
		sweepServerOwnedNamespaces(bom);
		return bom;
	}

	/**
	 * The three sweeps both strip paths share.
	 *
	 * @return false when there was nothing to sweep because the input is not a JSON object --
	 *         the same guard every public entry point in this class writes for itself. A
	 *         document that IS an object but happens to carry none of our namespaces returns
	 *         true: it was swept, and the caller may mark it.
	 */
	private static boolean sweepServerOwnedNamespaces(JsonNode bom) {
		if (bom == null || !bom.isObject()) {
			return false;
		}
		stripReservedEverywhere(bom);
		stripMergeCountCopies(bom);
		stripInboundDeclarations((ObjectNode) bom);
		stripInboundSignature((ObjectNode) bom);
		stripAssignedBomRefs(bom);
		return true;
	}

	/**
	 * Remove every copy of the seven {@link #MERGE_COUNT_PROPERTIES}, of
	 * {@link #DEV_CLASSIFIED_EXCLUDED_PROPERTY} (FDAW-20 3.8), of {@link #DEV_CLASSIFIED_INCLUDED_PROPERTY}
	 * (FDAW-280) and of {@link #DEV_CLASSIFICATION_UNAVAILABLE_PROPERTY} (FDAW-385) from every node but the document's
	 * own {@code metadata.properties} (FDAW-6 T17): rebom (or the seam) writes them there and nowhere else, so a copy on
	 * a component, a service, the root or a tool arrived in an uploaded document and would otherwise be
	 * served as a record of the merge. Not in {@link #isReservedNamespace}: that sweep runs document wide
	 * and would take rebom's own records with it.
	 */
	private static void stripMergeCountCopies(JsonNode bom) {
		Set<String> names = Stream.concat(MERGE_COUNT_PROPERTIES.stream(),
				Stream.of(DEV_CLASSIFIED_EXCLUDED_PROPERTY, DEV_CLASSIFIED_INCLUDED_PROPERTY,
						DEV_CLASSIFICATION_UNAVAILABLE_PROPERTY))
				.collect(Collectors.toUnmodifiableSet());
		for (Map.Entry<String, JsonNode> field : bom.properties()) {
			if (!"metadata".equals(field.getKey())) {
				stripPropertiesNamedEverywhere(field.getValue(), names);
				continue;
			}
			for (Map.Entry<String, JsonNode> m : field.getValue().properties()) {
				if (!"properties".equals(m.getKey())) stripPropertiesNamedEverywhere(m.getValue(), names);
			}
		}
	}

	/**
	 * Remove any inbound top-level {@code declarations} block, UNCONDITIONALLY, on every egress
	 * that routes through this class -- injected or strip-only, setting on or off.
	 *
	 * <p>This is the Layer B half of the server-owned-namespace guarantee, and it needed its own
	 * method because {@link #stripReservedEverywhere} cannot reach it: that sweep walks
	 * {@code properties} KEYS, and {@code declarations} is a sibling of {@code components}, not
	 * a property. A forged block would therefore have survived it untouched on the
	 * single-artifact download -- the path the merge never rebuilds -- and been served back
	 * carrying an attacker's "assessor", "claim" and named "author" under this server's
	 * attribution. That is a strictly worse spoof than a forged property, because
	 * {@code declarations} is the standard's vocabulary for attestation.
	 *
	 * <p>THE WHOLE BLOCK GOES, not the reliza-looking parts of it. An upload never legitimately
	 * carries ours, and a filter that kept "someone else's" declarations would have to decide
	 * which claims are foreign from content alone -- exactly the judgement an attacker gets to
	 * influence. Dropping it is the only rule with no such seam.
	 *
	 * <p>Unconditional, unlike the emit: a security control and a content choice are not the
	 * same switch. Turning injection off must never stop us removing a forged attestation.
	 */
	private static void stripInboundDeclarations(ObjectNode bom) {
		bom.remove(NODE_DECLARATIONS);
	}

	/**
	 * Remove an inbound root {@code signature}, UNCONDITIONALLY, on every egress that routes through
	 * this class (SCORE-33 security review). A served document that ReARM has swept is no longer the
	 * bytes its uploader signed, and a root signature naming the organization's {@code keyId} next to
	 * an uploader's own {@code publicKey} would read as ReARM's. The raw download, which serves the
	 * uploaded bytes untouched, does not pass through here and keeps it; the merged export gets its
	 * own signature afterwards from {@link SbomExportSigningService}.
	 */
	private static void stripInboundSignature(ObjectNode bom) {
		bom.remove(NODE_SIGNATURE);
	}

	/**
	 * Remove every {@code bom-ref} this class assigned (see {@link #ASSIGNED_REF_PREFIX}).
	 *
	 * <p>Runs on BOTH paths, which is what keeps the scaffolding from outliving its purpose.
	 * The case the STRIP path needs is the VDR enrichment path, which fetches a BOM through the
	 * INJECTING read and then strips it back down: without this, an org with injection on would
	 * get a VDR carrying component identifiers that exist only because a declarations block was
	 * briefly emitted and then removed.
	 *
	 * <p>The case the INJECT path needs is a component that STOPS being attested -- withdrawn,
	 * or deleted -- between two injections of the same document. {@link #ensureBomRef} reuses a
	 * ref it finds, so re-injection alone never accumulates; but nothing else would ever remove
	 * a ref belonging to a claim that is no longer emitted, and it would sit there permanently
	 * as an identifier for a component this server no longer says anything about.
	 *
	 * <p>Only OUR prefix is touched. A {@code bom-ref} the uploader wrote is not ours to remove
	 * and is what the strip is protecting, not attacking.
	 */
	private static void stripAssignedBomRefs(JsonNode node) {
		if (node == null) {
			return;
		}
		if (node.isObject()) {
			ObjectNode obj = (ObjectNode) node;
			JsonNode ref = obj.get(FIELD_BOM_REF);
			if (ref != null && ref.isTextual() && ref.asText().startsWith(ASSIGNED_REF_PREFIX)) {
				obj.remove(FIELD_BOM_REF);
			}
		}
		for (JsonNode child : node) {
			stripAssignedBomRefs(child);
		}
	}

	/**
	 * Whether this document can carry {@code declarations} at all: CycloneDX 1.6 introduced the
	 * block, so writing it into a 1.4 or 1.5 document produces a BOM that fails its OWN declared
	 * schema. We serve BOMs at whatever version was uploaded, so this is reachable in practice
	 * and not a theoretical guard -- and the failure it prevents is the nastiest kind, a
	 * document that validates nowhere while looking richer.
	 *
	 * <p>Parsed to {@link SpecVersion} at this boundary and compared as an enum, which is what
	 * the codebase already does with this field. Unknown, absent or non-CycloneDX versions
	 * parse to null and are treated as incapable, which is the safe direction.
	 */
	private static boolean declarationsFit(ObjectNode bom) {
		JsonNode version = bom.get("specVersion");
		if (version == null || !version.isTextual()) {
			return false;
		}
		return DECLARATIONS_CAPABLE.contains(
				SpecVersion.fromCycloneDxVersionString(version.asText()));
	}

	/**
	 * Emit the Layer B {@code declarations} block: who assessed, what they claimed, and the
	 * evidence behind it, in CycloneDX's own attestation vocabulary rather than ours.
	 *
	 * <p>Emits NOTHING (not even an empty block) when there is nothing to say. An empty
	 * {@code declarations} is not neutral -- it reads as "we ran an attestation process and it
	 * produced no claims", which is a different statement from "this export carries no
	 * attestations" and the one an auditor would act on.
	 *
	 * <p>Two rules are enforced structurally rather than by review:
	 * <ul>
	 *   <li>a WITHDRAWN row yields no claim, ever. Withdrawal supersedes; republishing it as a
	 *       live claim in a second vocabulary would undo Layer A's retraction through a door
	 *       Layer A does not watch;</li>
	 *   <li>{@code levelOfSupport} evidence is never emitted without {@code created} beside it,
	 *       the same Contemporaneous rule Layer A applies to {@code assessedAt} -- and here it
	 *       falls out of the code rather than sitting next to it: an unparseable stored instant
	 *       produces no {@code created}, and no {@code created} produces no level evidence.
	 * </ul>
	 */
	private static void emitDeclarations(ObjectNode bom, Map<String, ComponentSupportFacts> factsByKey,
			DeclarationContext ctx) {
		if (ctx == null || factsByKey.isEmpty() || !declarationsFit(bom)) {
			return;
		}
		// Decide WHAT is emittable before creating any node, so the "emit nothing rather than an
		// empty block" rule cannot be got wrong by an early return leaving a half-built block.
		List<ObjectNode> emittable = new ArrayList<>();
		for (ObjectNode component : collectComponentNodes(bom)) {
			String key = componentKey(component);
			ComponentSupportFacts facts = (key == null) ? null : factsByKey.get(key);
			if (facts == null || facts.support() == null) {
				continue;
			}
			SupportData support = facts.support();
			// Same retraction rule as applyToComponent, deliberately restated rather than shared:
			// the two emit into different vocabularies, and a claim is a stronger statement than
			// a property, so each layer must independently refuse to republish a withdrawal.
			if (SupportState.WITHDRAWN == support.state()) {
				continue;
			}
			if (support.milestones().isEmpty() && support.levelOfSupport() == null
					&& support.assessedAt() == null) {
				continue;
			}
			emittable.add(component);
		}
		if (emittable.isEmpty()) {
			return;
		}
		ObjectNode declarations = bom.putObject(NODE_DECLARATIONS);
		ArrayNode claims = declarations.putArray("claims");
		ArrayNode evidence = declarations.putArray("evidence");
		// Both arrays are pruned below if they end up empty -- see the end of this method.
		// Claim refs grouped by the party that asserted them, so attestations[] can link an
		// assessor to its claims. Ordered so the emitted document is reproducible.
		Map<SupportParty, List<String>> claimsByParty = new LinkedHashMap<>();
		Set<String> assignedRefs = collectExistingRefs(bom);
		int ordinal = 0;
		for (ObjectNode component : emittable) {
			String key = componentKey(component);
			SupportData support = factsByKey.get(key).support();
			String target = ensureBomRef(component, key, assignedRefs);
			Attester attester = ctx.attester(support.assertedBy());
			// P2's Contemporaneous rule, enforced by construction: an absent or unparseable
			// assessment instant leaves created null, and the level evidence below requires it.
			String created = rfc3339OrNull(support.assessedAt());
			List<String> evidenceRefs = new ArrayList<>();
			if (support.levelOfSupport() != null && created != null) {
				evidenceRefs.add(addEvidence(evidence, ++ordinal, target, PROP_LEVEL,
						support.levelOfSupport().getWireValue(), created, attester));
				// A RULE-written level says so in this layer too (FDAW-20 3.9 item 10), with the property and
				// value Layer A writes. The attester of a rule-written row is null (no asserter), so neither
				// entry names a person as the assessor of a level a rule declared.
				if (SupportSource.RULE == support.assessmentSource()) {
					evidenceRefs.add(addEvidence(evidence, ++ordinal, target, PROP_LEVEL_SOURCE,
							SupportSource.RULE.name(), created, attester));
				}
			}
			// The MILESTONE DATES, which are the FDA-relevant facts and were absent from Layer B
			// entirely: a milestone-only attestation produced a claim saying "assessed" and no
			// evidence at all, while Layer A carried the actual end-of-support date. Named with
			// the same cdx:lifecycle:milestone:* keys Layer A writes, so the two layers stay
			// reconcilable. Each milestone carries its OWN assessment instant, which is the
			// whole point of storing provenance per milestone.
			for (Map.Entry<SupportMilestoneType, SupportMilestoneFact> m : support.milestones().entrySet()) {
				SupportMilestoneFact fact = m.getValue();
				if (fact == null || fact.dateValue() == null) {
					continue;
				}
				String milestoneCreated = rfc3339OrNull(fact.lastAssessed());
				evidenceRefs.add(addEvidence(evidence, ++ordinal, target, cdxMilestoneKey(m.getKey()),
						fact.dateValue().toString(),
						milestoneCreated != null ? milestoneCreated : created, attester));
			}
			if (support.party() != null) {
				// name(), NOT getCycloneDxPartyRole(): this evidence entry declares
				// propertyName = reliza:support:party, and Layer A emits FIRST_PARTY/THIRD_PARTY
				// under that exact name. Emitting "supplier" here would give one taxonomy
				// property two value vocabularies depending on which layer a consumer read it
				// from -- which would defeat the whole reason the two layers share names, and
				// contradict what cyclonedx-taxonomy.md documents the property's values to be.
				// The CycloneDX party role still reaches the document, where it has a slot of
				// its own: the assessors[] entry and its bom-ref.
				evidenceRefs.add(addEvidence(evidence, ++ordinal, target, PROP_PARTY,
						support.party().name(), created, attester));
			}
			ObjectNode claim = claims.addObject();
			// Derived from the TARGET, not from the component key. Two component nodes can share
			// one key -- the same purl appearing twice in a merged multi-artifact BOM is the
			// ordinary case -- and keying the claim off it minted ONE ref for TWO claims. The
			// JSON schema does not enforce bom-ref uniqueness, so the validator cannot catch
			// that; the target is already uniquified, so deriving from it cannot recur.
			String claimRef = "reliza:claim:" + target;
			claim.put(FIELD_BOM_REF, claimRef);
			claim.put("target", target);
			if (support.party() != null) {
				claimsByParty.computeIfAbsent(support.party(), k -> new ArrayList<>()).add(claimRef);
			}
			claim.put("predicate", support.levelOfSupport() != null
					? PROP_LEVEL + ": " + support.levelOfSupport().getWireValue()
					// "Assessed, nothing published" IS a claim -- the row's existence is the
					// diligence record, and the reasoning below is what it has to say. The same
					// case applyToComponent exists for; dropping it here would make the two
					// layers disagree about whether the component was assessed at all.
					: "reliza:support:assessed");
			if (support.justification() != null && !support.justification().isBlank()) {
				claim.put("reasoning", support.justification());
			}
			if (!evidenceRefs.isEmpty()) {
				ArrayNode refs = claim.putArray("evidence");
				evidenceRefs.forEach(refs::add);
			}
		}
		// Last, because the set of parties is only known once the claims are built. Key order
		// carries no meaning in JSON, and building it here beats a speculative pre-pass.
		if (!claimsByParty.isEmpty()) {
			ArrayNode assessors = declarations.putArray("assessors");
			for (SupportParty party : claimsByParty.keySet()) {
				ObjectNode assessor = assessors.addObject();
				assessor.put(FIELD_BOM_REF, assessorRef(party));
				assessor.put("thirdParty", party.isThirdParty());
				if (ctx.organizationName() != null && !ctx.organizationName().isBlank()) {
					assessor.putObject("organization").put("name", ctx.organizationName());
				}
			}
			// attestations[] is what JOINS an assessor to the claims it made. Without it the
			// assessor block is decorative: a consumer reading claims[] has no way to tell who
			// asserted them -- the same dangling-reference failure claims[].target was careful
			// to avoid, pointing the other way. `requirement` is optional inside map[], so this
			// needs no invented conformance requirement to be valid; verified against the 1.6
			// schema rather than assumed.
			ArrayNode attestations = declarations.putArray("attestations");
			for (Map.Entry<SupportParty, List<String>> e : claimsByParty.entrySet()) {
				ObjectNode attestation = attestations.addObject();
				attestation.put("summary", "ReARM support disclosure for components assessed as "
						+ e.getKey().getCycloneDxPartyRole());
				attestation.put("assessor", assessorRef(e.getKey()));
				ArrayNode claimRefs = attestation.putArray("map").addObject().putArray("claims");
				e.getValue().forEach(claimRefs::add);
			}
		}
		// An EMPTY array says the same wrong thing an empty block would -- "we ran this and it
		// produced nothing" -- one level further down, where it is easier to miss. A row with a
		// claim but no datable evidence is a real state; it should read as a claim with no
		// evidence, not as an evidence process that came back empty.
		if (evidence.isEmpty()) {
			declarations.remove("evidence");
		}
	}

	/** One {@code evidence[]} entry; returns its bom-ref so the claim can point at it. */
	private static String addEvidence(ArrayNode evidence, int ordinal, String target,
			String propertyName, String value, String created, Attester attester) {
		ObjectNode e = evidence.addObject();
		String ref = "reliza:evidence:" + ordinal + ":" + target;
		e.put(FIELD_BOM_REF, ref);
		// propertyName is DEFINED as a taxonomy-property reference, so the reliza:support:*
		// names double as the taxonomy here -- Layer A and Layer B name the same fact
		// identically, which is what lets a consumer reconcile the two.
		e.put("propertyName", propertyName);
		e.putArray("data").addObject().put("name", propertyName)
				.putObject("contents").putObject("attachment").put("content", value);
		if (created != null) {
			e.put("created", created);
		}
		if (attester != null && attester.name() != null && !attester.name().isBlank()) {
			// NAME ONLY in author -- organizationalContact has no role field and forbids
			// additional ones, so a role written there fails the 1.6 schema. The role rides in
			// description instead. See Attester's javadoc; both halves of D4 still reach a reader.
			e.putObject("author").put("name", attester.name());
			if (attester.role() != null && !attester.role().isBlank()) {
				e.put("description", "Recorded by " + attester.name()
						+ " (organization role: " + attester.role() + ")");
			}
		}
		return ref;
	}

	private static String assessorRef(SupportParty party) {
		return "reliza:assessor:" + party.getCycloneDxPartyRole();
	}

	/**
	 * The bom-ref a claim can target, ASSIGNING one when the component has none.
	 *
	 * <p>Necessary, not incidental: {@code claims[].target} is a {@code refLinkType}, which
	 * resolves against a {@code bom-ref} in the same document, and observed exports carry
	 * {@code bom-ref} on the root self-component ONLY. Without this every claim would dangle,
	 * which is the failure mode a consumer is least likely to notice -- the block parses, and
	 * the claims silently attach to nothing.
	 *
	 * <p>Assignment is additive and is namespaced under {@link #ASSIGNED_REF_PREFIX}, so it can
	 * neither collide with a ref the document already had nor accidentally resolve a
	 * {@code dependsOn} edge that was dangling before we touched it. A collision among our own
	 * assignments (two nodes for one component identity) is suffixed, so the standard's
	 * "unique within the BOM" rule holds for refs we mint as well as for refs we find.
	 */
	private static String ensureBomRef(ObjectNode component, String key, Set<String> assignedRefs) {
		JsonNode existing = component.get(FIELD_BOM_REF);
		if (existing != null && existing.isTextual() && !existing.asText().isBlank()) {
			return existing.asText();
		}
		String ref = ASSIGNED_REF_PREFIX + key;
		int suffix = 2;
		while (assignedRefs.contains(ref)) {
			ref = ASSIGNED_REF_PREFIX + key + "#" + suffix++;
		}
		assignedRefs.add(ref);
		component.put(FIELD_BOM_REF, ref);
		return ref;
	}

	/** Every bom-ref already present anywhere in the tree, so an assigned one cannot collide. */
	private static Set<String> collectExistingRefs(JsonNode node) {
		Set<String> refs = new HashSet<>();
		collectExistingRefs(node, refs);
		return refs;
	}

	private static void collectExistingRefs(JsonNode node, Set<String> refs) {
		if (node == null) {
			return;
		}
		if (node.isObject()) {
			JsonNode ref = node.get(FIELD_BOM_REF);
			if (ref != null && ref.isTextual()) {
				refs.add(ref.asText());
			}
		}
		for (JsonNode child : node) {
			collectExistingRefs(child, refs);
		}
	}

	/**
	 * The component nodes of {@code bom} the injector walks (FDAW-21 3.3): {@code components} with their nested
	 * components, then {@code metadata.component} and its nested components; empty for a bom that is not an object.
	 */
	public static List<ObjectNode> componentNodesOf(JsonNode bom) {
		return null == bom || !bom.isObject() ? List.of() : collectComponentNodes((ObjectNode) bom);
	}

	/** How many entries of a node record a document holds, and on how many nodes (FDAW-21 3.2 rows 12 and 13). */
	public record NodeRecords(int entries, int nodes) {}

	/**
	 * The entries of the node record {@code property} over the nodes {@link #componentNodesOf} walks (FDAW-21 3.2,
	 * F-12): {@code entries} counts the {@code properties} entries named {@code property} whose value is a string, and
	 * {@code nodes} the nodes that hold at least one. A bom that is not an object reads (0, 0).
	 */
	public static NodeRecords nodeRecordsOf(JsonNode bom, String property) {
		int entries = 0;
		int nodes = 0;
		for (ObjectNode node : componentNodesOf(bom)) {
			JsonNode props = node.get("properties");
			if (null == props || !props.isArray()) continue;
			int here = 0;
			for (JsonNode p : props) {
				JsonNode name = p.get("name");
				JsonNode value = p.get("value");
				if (null != name && name.isTextual() && property.equals(name.asText()) && null != value
						&& value.isTextual()) {
					here++;
				}
			}
			entries += here;
			if (here > 0) nodes++;
		}
		return new NodeRecords(entries, nodes);
	}

	/**
	 * Every component node the injector considers, in document order: the component array
	 * (nested included) plus {@code metadata.component} and its children -- the same surface
	 * {@link #inject} walks, so Layer A and Layer B cannot end up describing different sets
	 * of components.
	 */
	private static List<ObjectNode> collectComponentNodes(ObjectNode bom) {
		List<ObjectNode> out = new ArrayList<>();
		collectComponentNodes(bom.get("components"), out);
		JsonNode metadata = bom.get("metadata");
		if (metadata != null && metadata.isObject()) {
			JsonNode root = metadata.get("component");
			if (root != null && root.isObject()) {
				out.add((ObjectNode) root);
				collectComponentNodes(root.get("components"), out);
			}
		}
		return out;
	}

	static void collectComponentNodes(JsonNode components, List<ObjectNode> out) {
		if (components == null || !components.isArray()) {
			return;
		}
		for (JsonNode c : components) {
			if (c.isObject()) {
				out.add((ObjectNode) c);
			}
			collectComponentNodes(c.get("components"), out);
		}
	}

	/**
	 * A stored assessment instant as an RFC-3339 UTC instant, or null if absent/unparseable.
	 * {@code evidence[].created} is schema-constrained to {@code date-time}, so a value we
	 * cannot normalize must be omitted rather than passed through -- and omitting it also
	 * suppresses the level evidence, which is the rule we want.
	 */
	private static String rfc3339OrNull(String storedInstant) {
		ZonedDateTime parsed = parseInstantOrNull(storedInstant);
		return parsed == null ? null : DateTimeFormatter.ISO_INSTANT.format(parsed.toInstant());
	}

	/**
	 * Recursively remove every reliza:support:* and reliza:device:* property, and every signing
	 * record ({@link #SIGNING_RECORD_PROPERTIES}), from every node's {@code properties} array,
	 * everywhere in the tree -- the server-owned-namespace guarantee must hold document wide, not
	 * just on the primary component surface.
	 */
	private static void stripReservedEverywhere(JsonNode node) {
		stripRegistryHashesEverywhere(node);
		stripPropertiesEverywhere(node, SupportBomInjector::isReservedNamespace);
	}

	/**
	 * FDAW-168 3.6, re-serving: before the property sweep, every node whose {@code properties} hold
	 * {@link #PROP_HASH_ORIGIN} = {@link #HASH_ORIGIN_PACKAGE_REGISTRY} loses its {@code hashes} (removed, not
	 * emptied), so the sweep that takes the mark never leaves a registry hash that would read as the build's. No
	 * database read: every branch that sweeps (inject, {@link #stripOnly}, {@link #stripSilently}) does it. An
	 * uploader who writes the mark on a node of their own loses that node's hashes: they wrote ReARM's statement that
	 * the hashes were not in the SBOM the build produced, and dropping them is the conservative reading. Any object
	 * node of the tree, not only the component surface, as the sweep itself.
	 */
	private static void stripRegistryHashesEverywhere(JsonNode node) {
		if (node == null) {
			return;
		}
		if (node.isObject() && carriesProperty((ObjectNode) node, PROP_HASH_ORIGIN, HASH_ORIGIN_PACKAGE_REGISTRY)) {
			((ObjectNode) node).remove("hashes");
		}
		for (JsonNode child : node) {
			stripRegistryHashesEverywhere(child);
		}
	}

	/**
	 * The server-owned namespaces and the signing records, as one predicate rather than passes over
	 * every node. The signing records are here because {@link #DOCUMENT_RECORD_PROPERTIES} exempts
	 * them from the internal strip: without this, an uploaded {@code reliza:export:signed=true} would
	 * be served by every egress the signer does not run on (SCORE-33 security review).
	 * {@link #CONTAINMENT_DEPENDS_ON_PROPERTY} is here for the same reason (FDAW-416 3.10): only the FLAT lift,
	 * which runs after this sweep, writes it.
	 */
	private static boolean isReservedNamespace(String propertyName) {
		return propertyName.startsWith(RELIZA_SUPPORT_PREFIX)
				|| propertyName.startsWith(RELIZA_DEVICE_PREFIX)
				|| SIGNING_RECORD_PROPERTIES.contains(propertyName)
				|| CONTAINMENT_DEPENDS_ON_PROPERTY.equals(propertyName);
	}

	/**
	 * Remove every {@code properties[]} entry matching {@code doomed}, from every node in the
	 * tree.
	 *
	 * <p>ONE walker for both sweeps. The internal-marker sweep arrived as a near-verbatim copy
	 * of this method and of its node-level half, differing only in the predicate -- two copies
	 * of a recursion is how one of them stops covering a node shape the other covers, and the
	 * guarantee both are protecting is "document wide, not just the component surface".
	 *
	 * @param doomed given a property NAME, whether it should go
	 */
	private static void stripPropertiesEverywhere(JsonNode node, Predicate<String> doomed) {
		if (node == null) {
			return;
		}
		if (node.isObject()) {
			stripMatchingProperties((ObjectNode) node, doomed);
		}
		// Iterating a value node yields nothing, so this safely recurses only containers.
		for (JsonNode child : node) {
			stripPropertiesEverywhere(child, doomed);
		}
	}

	/**
	 * Remove every {@code properties[]} entry whose name is one of {@code names}, from every node of
	 * the tree (the walk of {@link #stripPropertiesEverywhere}, by exact name).
	 */
	static void stripPropertiesNamedEverywhere(JsonNode node, Set<String> names) {
		stripPropertiesEverywhere(node, names::contains);
	}

	/**
	 * The release's displayed version on a merged release SBOM (FDAW-74 3.3): every copy of
	 * {@link DisplayedVersion#PROPERTY} goes, at every depth, then {@code value}, when non-null, is appended as the
	 * last entry of {@code metadata.component.properties}. Nothing else of the document is written: not the
	 * root's name, version, group, purl or bom-ref, not the serial, version or timestamp. Returns {@code bom}.
	 */
	static JsonNode stampDisplayedVersion(JsonNode bom, String value) {
		if (null == bom) return bom;
		stripPropertiesNamedEverywhere(bom, Set.of(DisplayedVersion.PROPERTY));
		if (null != value) {
			JsonNode metadata = bom.get("metadata");
			JsonNode component = null == metadata ? null : metadata.get("component");
			if (null != component && component.isObject()) {
				appendProperty((ObjectNode) component, DisplayedVersion.PROPERTY, value);
			}
		}
		return bom;
	}

	/** Append the property {@code name} = {@code value} to the {@code properties} of {@code node}, created when absent. */
	static void appendProperty(ObjectNode node, String name, String value) {
		addProperty(properties(node), name, value);
	}

	/** The node-level half of {@link #stripPropertiesEverywhere}. */
	private static void stripMatchingProperties(ObjectNode node, Predicate<String> doomed) {
		JsonNode props = node.get("properties");
		if (props == null || !props.isArray()) {
			return;
		}
		ArrayNode arr = (ArrayNode) props;
		boolean removedAny = false;
		for (int i = arr.size() - 1; i >= 0; i--) {
			JsonNode name = arr.get(i).get("name");
			if (name != null && name.isTextual() && doomed.test(name.asText())) {
				arr.remove(i);
				removedAny = true;
			}
		}
		dropEmptiedProperties(node, arr, removedAny);
	}

	/**
	 * Remove ReARM's OWN markers from a served document, leaving the support disclosure and the
	 * uploader's content untouched.
	 *
	 * <p>This is the {@code includeInternalMetadata=false} step, and it runs LAST on the egress
	 * seam -- after inject-or-strip -- precisely so the support properties it must not touch are
	 * already in their final state. Running it first would strip an inbound forged
	 * {@code reliza:containerSafeVersion} and then have the injector write the disclosure on top,
	 * which is the same outcome by luck rather than by construction.
	 *
	 * <p>WHAT GOES:
	 * <ul>
	 *   <li>every {@code properties[]} entry, anywhere in the tree, whose name starts with
	 *       {@code reliza:} and is not in {@link #DISCLOSURE_PREFIXES} -- today that is
	 *       {@code reliza:containerSafeVersion}, {@code reliza:devops:integrationType} and
	 *       {@code reliza:rearmImport:*}, and by construction anything added later;</li>
	 * </ul>
	 *
	 * <p>WHAT STAYS, and why each one is not an oversight:
	 * <ul>
	 *   <li><b>{@code reliza:support:*} and {@code reliza:device:*}</b> -- the disclosure. Governed
	 *       by the other flag, which is the whole point of having two.</li>
	 *   <li><b>{@code reliza:export:fileComponentsExcluded}</b> -- the record that the export left
	 *       file components out ({@link #DOCUMENT_RECORD_PROPERTIES}). It describes the document
	 *       the reader holds, not ReARM's working state.</li>
	 *   <li><b>{@code reliza:export:danglingRefsDropped}</b> -- the record that the merge dropped
	 *       dependency references that resolved to nothing ({@link #DOCUMENT_RECORD_PROPERTIES}),
	 *       for the same reason.</li>
	 *   <li><b>{@code reliza:sbom:missing}</b> on a component and
	 *       {@code reliza:export:componentsWithoutSbom} on the document -- the components the
	 *       product merge lists for component releases without an SBOM, and their number
	 *       ({@link #DOCUMENT_RECORD_PROPERTIES}): what makes their unknown dependencies
	 *       explicit.</li>
	 *   <li><b>{@code reliza:license:dropped}</b> on a component -- the record that the merge
	 *       dropped a listed licence expression in favour of the licence kept on that node
	 *       ({@link #DOCUMENT_RECORD_PROPERTIES}): what explains a licence that differs from the
	 *       consumer's SBOM.</li>
	 *   <li><b>{@code reliza:export:foldedRoot}</b> on the release node -- the record of an uploaded
	 *       root that described the release and was folded into it ({@link #DOCUMENT_RECORD_PROPERTIES}):
	 *       what explains where the node's description, supplier and licence came from.</li>
	 *   <li><b>{@code reliza:export:dependenciesInferred}</b> on a node -- the record that the merge
	 *       listed components no dependency entry named as that node's direct dependencies
	 *       ({@link #DOCUMENT_RECORD_PROPERTIES}): which node's dependency structure was not determined.</li>
	 *   <li><b>the seven {@code reliza:export:*} merge counts</b> ({@link #MERGE_COUNT_PROPERTIES}) on the
	 *       document -- what the default merge left out, removed or linked ({@link #DOCUMENT_RECORD_PROPERTIES}).</li>
	 *   <li><b>{@code reliza:bomref:*} bom-refs and the {@code reliza:claim:} /
	 *       {@code reliza:evidence:} / {@code reliza:assessor:} refs inside
	 *       {@code declarations}</b> -- these are reference IDENTIFIERS, not properties, and they
	 *       are load-bearing for the disclosure that the other flag decided to keep: removing
	 *       them leaves every claim targeting nothing, which is a worse document than either
	 *       flag setting asks for. When support metadata is EXCLUDED they are already gone --
	 *       {@link #stripOnly} drops the declarations block and the assigned refs -- so there is
	 *       no combination in which they outlive their purpose.</li>
	 *   <li><b>Every entry under {@code metadata.tools}, ReARM's own included</b> -- a scanner, a
	 *       build system, rearm-cli are the manufacturer's own toolchain, and ReARM's entry names
	 *       the tool that generated the served document (the merge, the support disclosure) and
	 *       its version. Which tools produced an SBOM is part of what a reader is owed; it was
	 *       removed here once, which left exported documents naming no producer at all
	 *       (operator decision 2026-10-02).</li>
	 *   <li><b>Everything the SBOM generator wrote</b> -- cdxgen's {@code internal:*} properties,
	 *       component evidence, npm registry analysis, annotations, formulation. Those are the
	 *       producer's content and are served as uploaded. Removing them was tried (2026-10) and
	 *       withdrawn: the generator's working data has no reliable marker ({@code SrcFile} and
	 *       friends are unprefixed before cdxgen 13), and removing it by tracing values deleted
	 *       legitimate properties that happened to share a value and mangled free text. A producer
	 *       who must not disclose build paths has to remove them before upload.</li>
	 * </ul>
	 *
	 * <p>CSV and EXCEL exports do not reach this method and do not need to: rebom renders them
	 * from a fixed column list (name, version, purl, license, author) that carries no properties
	 * and no metadata, so there is nothing of ours in them to remove. See
	 * {@code ReleaseService.exportReleaseSbom} for the same boundary stated from the other side.
	 * Since FDAW-280 they do pass the classification step of the seam (components the organization
	 * classified DEV are left out unless the export asks to include them), and nothing else of it.
	 */
	public static JsonNode stripInternalMarkers(JsonNode bom) {
		if (bom == null || !bom.isObject()) {
			return bom;
		}
		stripPropertiesEverywhere(bom, SupportBomInjector::isInternalMarker);
		return bom;
	}

	/** Ours, and neither part of the support disclosure nor a record of what the document is. */
	private static boolean isInternalMarker(String propertyName) {
		if (!propertyName.startsWith(RELIZA_NAMESPACE_PREFIX)
				|| DOCUMENT_RECORD_PROPERTIES.contains(propertyName)) {
			return false;
		}
		return DISCLOSURE_PREFIXES.stream().noneMatch(propertyName::startsWith);
	}

	private static void injectInto(JsonNode components, Map<String, ComponentSupportFacts> factsByKey, LocalDate asOf,
			DeviceLifecycle device, Map<String, JustifiedUnknownReason> hashCodes, RegistryHashFacts registry) {
		if (components == null || !components.isArray()) {
			return;
		}
		for (JsonNode c : components) {
			if (c.isObject()) {
				applyToComponent((ObjectNode) c, factsByKey, asOf, device, hashCodes, registry);
			}
			injectInto(c.get("components"), factsByKey, asOf, device, hashCodes, registry);
		}
	}

	/**
	 * Whether {@link #applyToComponent} writes a support attestation for these facts (FDAW-21 3.3): false for no row
	 * and for a WITHDRAWN one.
	 */
	public static boolean emits(ComponentSupportFacts facts) {
		return emittableSupport(facts) != null;
	}

	/**
	 * The attestation {@link #applyToComponent} writes for these facts, or null when it writes
	 * nothing. Shared with {@link #stampComponentCounts} so the unassessed count and the
	 * properties on the components cannot disagree.
	 */
	private static SupportData emittableSupport(ComponentSupportFacts facts) {
		if (facts == null || facts.support() == null) {
			return null;
		}
		SupportData support = facts.support();
		// A WITHDRAWN attestation is retracted: it must not be re-emitted as a live claim.
		// The row and its history stay on record -- withdrawal supersedes, it does not erase --
		// but the served BOM says nothing, which reads as "not assessed". That is the honest
		// degradation: the alternative is publishing a claim the manufacturer has taken back.
		if (SupportState.WITHDRAWN == support.state()) {
			return null;
		}
		// Emit for an attestation carrying NO dates and NO level -- "assessed, nothing
		// published" -- which the previous shape could not even store. The row's existence
		// with an assessment instant IS the diligence record, and it is the case this whole
		// redesign exists for.
		//
		// Keep this in step with countAttestedNonRootByOrg. An earlier revision required a
		// milestone or a level here while the coverage query counted any MANUAL row, so the
		// flagship case was counted as covered and then emitted into nothing: the readiness
		// gauge reported coverage the served BOM did not contain -- the same gauge-vs-artifact
		// divergence the WITHDRAWN exclusion was added to prevent, through another door.
		//
		// They agree TODAY, and only because MANUAL and RULE (FDAW-20 3.9 item 9) are the only
		// writers, both counted. This condition is not the mirror of that query and must not be
		// read as one: it ignores assessmentSource entirely, while coverage deliberately counts
		// MANUAL and RULE only. The first SUPPLIER or
		// ENRICHED writer diverges immediately and in the opposite direction -- emitted but
		// not counted -- which is arguably correct (a machine-sourced fact is a disclosure but
		// not a manufacturer attestation) and must be decided deliberately rather than
		// discovered.
		boolean hasAnythingToSay = !support.milestones().isEmpty()
				|| support.levelOfSupport() != null
				|| support.assessedAt() != null;
		return hasAnythingToSay ? support : null;
	}

	/**
	 * SCORE-58 ADR-4: whether a node is the organization's own entry. (1) a row that is a root
	 * says yes; (2) a row that is not a root says no, whatever the node carries; (3) no row and
	 * rebom's {@link #RELEASE_NODE_PROPERTY} stamp with the exact value {@code true} says yes;
	 * (4) otherwise no. A keyless node is never self. Rule 3 may trust the stamp because rebom
	 * removes it from every document it did not merge (SCORE-60 ADR-9).
	 */
	private static boolean selfComponent(ObjectNode component, String key, ComponentSupportFacts facts) {
		if (key == null) {
			return false;
		}
		if (facts != null) {
			boolean root = facts.component().isRoot();
			if (!root && carriesReleaseNodeStamp(component)) {
				log.info("release node stamp on a row the organization lists as a dependency; counted: {}", key);
			}
			return root;
		}
		return carriesReleaseNodeStamp(component);
	}

	static boolean carriesReleaseNodeStamp(ObjectNode component) {
		return carriesProperty(component, RELEASE_NODE_PROPERTY, "true");
	}

	/** Whether the node's {@code properties} hold an entry with this name and exactly this value. */
	private static boolean carriesProperty(ObjectNode node, String name, String value) {
		JsonNode props = node.get("properties");
		if (props == null || !props.isArray()) {
			return false;
		}
		for (JsonNode p : props) {
			JsonNode n = p.get("name");
			JsonNode v = p.get("value");
			if (n != null && n.isTextual() && name.equals(n.asText())
					&& v != null && v.isTextual() && value.equals(v.asText())) {
				return true;
			}
		}
		return false;
	}

	private static void applyToComponent(ObjectNode component, Map<String, ComponentSupportFacts> factsByKey, LocalDate asOf,
			DeviceLifecycle device, Map<String, JustifiedUnknownReason> hashCodes, RegistryHashFacts registry) {
		// reliza:support:* was already stripped tree-wide by stripReservedEverywhere; here we
		// only (re)write on a component we actually attest.
		String key = componentKey(component);
		ComponentSupportFacts facts = key == null ? null : factsByKey.get(key);
		// Before the early return: an own entry is marked whether or not anyone attested it
		// (SCORE-58 ADR-4); an operator's statement on it is still written below (ADR-2).
		boolean self = selfComponent(component, key, facts);
		if (self) {
			addProperty(properties(component), PROP_SELF, "true");
		}
		// FDAW-168 3.6: a package registry hash, after the own-entry mark and before the hash justification, only on a
		// node that is not the organization's own and has no hash (the sweep removed every earlier registry hash with
		// its mark); the justification below then sees a hash and writes nothing
		if (!self && !hasHash(component)) {
			registry.factFor(component).ifPresent(fact -> applyRegistryHash(component, fact));
		}
		// Also before the early return: a hash justification belongs to the release SBOM head, not to a
		// support row, so a node no one attested can carry one. Only where the fact is absent: a node
		// with a hash passes as today and is never also justified (D5).
		JustifiedUnknownReason hashCode = key == null ? null : hashCodes.get(key);
		if (null != hashCode && !hasHash(component)) {
			addProperty(properties(component), PROP_JUSTIFIED_HASH, hashCode.name());
		}
		SupportData support = emittableSupport(facts);
		if (support == null) {
			return;
		}
		SupportMilestoneFact eogsM = support.milestones().get(SupportMilestoneType.END_OF_GUARANTEED_SUPPORT);
		SupportMilestoneFact eosM = support.milestones().get(SupportMilestoneType.END_OF_SUPPORT);
		SupportMilestoneFact eolM = support.milestones().get(SupportMilestoneType.END_OF_LIFE);
		LocalDate eogs = eogsM == null ? null : eogsM.dateValue();
		LocalDate eos = eosM == null ? null : eosM.dateValue();
		// Dates only: derive() no longer takes a source. The reserved ABANDONED-inference
		// parameter was withdrawn with D5 -- a machine inferring abandonment about a named
		// third party and publishing it under the manufacturer's name is what section 3
		// forbids. End-of-life is absent too: since D5 it means end of SALE.
		SupportStatus status = SupportStatus.derive(eogs, eos, asOf);
		// We own the standard milestone keys for a component we attest: replace any existing
		// (incl. an upstream-supplied one) so there is never a duplicate/conflict. Provenance is
		// ALWAYS co-emitted per milestone as reliza:support:source:<milestone>, independently of
		// the other milestones on the same component -- this is what makes "EOS from a supplier
		// BOM, EOL manually asserted" representable.
		stripByNames(component, MILESTONE_KEYS);
		ArrayNode props = properties(component);
		emitMilestone(props, SupportMilestoneType.END_OF_GUARANTEED_SUPPORT, eogsM);
		emitMilestone(props, SupportMilestoneType.END_OF_SUPPORT, eosM);
		emitMilestone(props, SupportMilestoneType.END_OF_LIFE, eolM);
		// The end-of-support justified unknown, only when no end-of-support date was emitted: the fact
		// wins (D5). The code only: its free text and its bulk act stay in ReARM.
		JustifiedUnknown eosUnknown = support.endOfSupportUnknown();
		if (null != eosUnknown && null != eosUnknown.code() && (null == eosM || null == eosM.dateValue())) {
			addProperty(props, PROP_JUSTIFIED_END_OF_SUPPORT, eosUnknown.code().name());
		}
		addProperty(props, PROP_STATUS, status.name());
		// The ATTESTED level is emitted ALONGSIDE the derived status, never instead of it, and
		// the two are deliberately NOT reconciled here. A maintainer can publish a far-future
		// end-of-life and have abandoned the library in practice; when the human says so and
		// the dates disagree, a reader must be able to see both and judge. Collapsing them in
		// code would reintroduce, in the opposite direction, the defect this replaces.
		//
		// Never emit a level bare: assessedAt goes with it, so the claim carries its own date
		// and a reader can weigh its age. An undated claim cannot be weighed at all.
		// The VALUE is FDA's phrase verbatim (LevelOfSupport.getWireValue), not the constant
		// name: a consumer checking against the guidance's words -- which CycloneDX taxonomy
		// PR #186 says to use verbatim -- must match, and an enum name would not.
		//
		// Attribution is deliberately NOT emitted here: the attester is an internal user uuid,
		// which is meaningless to a BOM consumer and a needless disclosure in a customer-facing
		// file. Named attribution belongs in the attestation history and the labeling document.
		//
		// A level an organisation's support rule wrote says so (FDAW-20 3.9 item 10): PROP_LEVEL_SOURCE
		// RULE right after PROP_ASSESSED_AT, which then dates when a person last stated the rule's value.
		// Any other source emits nothing new, so a row a person wrote keeps today's bytes.
		boolean ruleWritten = SupportSource.RULE == support.assessmentSource();
		if (support.levelOfSupport() != null && support.assessedAt() != null) {
			addProperty(props, PROP_LEVEL, support.levelOfSupport().getWireValue());
			addProperty(props, PROP_ASSESSED_AT, support.assessedAt());
			if (ruleWritten) addProperty(props, PROP_LEVEL_SOURCE, SupportSource.RULE.name());
		} else if (support.assessedAt() != null) {
			// Assessed, with no level and possibly no dates. The instant alone is the
			// disclosure: it says a human looked and when, which is exactly what the
			// manufacturer is claiming. Without this the row is countable and invisible.
			addProperty(props, PROP_ASSESSED_AT, support.assessedAt());
			if (ruleWritten) addProperty(props, PROP_LEVEL_SOURCE, SupportSource.RULE.name());
		}
		// THE BASIS SHIPS WITH THE CLAIM. FDA L1021-1022 asks for a justification when the
		// information cannot be provided, and NO_LONGER_MAINTAINED / ABANDONED are factual
		// assertions about a named third party's project that the write path refuses to
		// record without one. Exporting the claim while keeping its basis internal would
		// publish the accusation and withhold the evidence -- and for the commonest case
		// here, "assessed, upstream publishes nothing", the basis IS the entire disclosure.
		//
		// This is `justification`, never the audit row's `reason` (why an edit happened) and
		// never `notes` (internal). They are separate fields precisely so a milestone removal
		// note can never surface here as the stated reason a project was called abandoned.
		if (support.justification() != null && !support.justification().isBlank()) {
			addProperty(props, PROP_JUSTIFICATION, support.justification());
		}
		if (support.party() != null) {
			addProperty(props, PROP_PARTY, support.party().name());
		}
		// Device-support risk (the Feb-2026 FDA signal): emit the DISCRIMINATED verdict on every
		// ASSESSED component (OK / EOS_BEFORE_DEVICE) so absence means only
		// "not assessed", never a false-benign read. Same derive() as the UI/API surface, so the
		// file and the app can never disagree. UNKNOWN (no device horizon here) emits nothing.
		// The device axis compares END-OF-SUPPORT only. EOGS is out of its scope, and since D5
		// end-of-life is out too: it means end of sale, so a component leaving the price list
		// before the device horizon carries no support risk to disclose.
		DeviceSupportRisk deviceSupportRisk = DeviceSupportRisk.derive(eos, device);
		if (deviceSupportRisk != DeviceSupportRisk.UNKNOWN) {
			addProperty(props, PROP_DEVICE_SUPPORT_RISK, deviceSupportRisk.name());
		}
		// notes is internal-only and is DELIBERATELY never emitted, for any milestone.
	}

	/**
	 * Writes {@code fact} on a hashless node (FDAW-168 3.6): {@code hashes} = a new array of the fact's entries, in its
	 * order, then the provenance properties. The mirror's URL is never written.
	 */
	private static void applyRegistryHash(ObjectNode component, RegistryHashFacts.Fact fact) {
		ArrayNode hashes = component.arrayNode();
		for (RegistryHashData.Hash h : fact.hashes()) {
			hashes.addObject().put("alg", h.alg()).put("content", h.content());
		}
		component.set("hashes", hashes);
		ArrayNode props = properties(component);
		addProperty(props, PROP_HASH_ORIGIN, HASH_ORIGIN_PACKAGE_REGISTRY);
		addProperty(props, PROP_HASH_REGISTRY, fact.registry());
		if (fact.mirror()) addProperty(props, PROP_HASH_MIRROR, "true");
		addProperty(props, PROP_HASH_FILE, fact.file());
		addProperty(props, PROP_HASH_FETCHED_AT, fact.fetchedAt());
	}

	/** Whether a node carries at least one hash: a {@code hashes} array that is present and not empty. */
	static boolean hasHash(JsonNode component) {
		JsonNode hashes = component.get("hashes");
		return hashes != null && hashes.isArray() && !hashes.isEmpty();
	}

	/**
	 * One component node of a document as the hash half reads it (FDAW-14 3.3). {@code subject} is true for
	 * {@code metadata.component} and every node nested under it (FDAW-396): the hash check does not count them.
	 */
	public record DocumentNode(String key, String name, String version, boolean hashed, boolean subject) {}

	/**
	 * Every keyed component node of {@code bom} in document order, at every depth, {@code metadata.component}
	 * included, marked {@code subject} (FDAW-396): the hash check does not count it. The walk {@link #inject}
	 * makes, so a key a justification is written for is exactly a key the injector can emit it on.
	 */
	public static List<DocumentNode> documentNodes(JsonNode bom) {
		List<DocumentNode> out = new ArrayList<>();
		if (bom == null || !bom.isObject()) {
			return out;
		}
		List<ObjectNode> components = new ArrayList<>();
		collectComponentNodes(bom.get("components"), components);
		addDocumentNodes(components, false, out);
		JsonNode metadata = bom.get("metadata");
		if (metadata != null && metadata.isObject()) {
			JsonNode root = metadata.get("component");
			if (root != null && root.isObject()) {
				List<ObjectNode> subject = new ArrayList<>();
				subject.add((ObjectNode) root);
				collectComponentNodes(root.get("components"), subject);
				addDocumentNodes(subject, true, out);
			}
		}
		return out;
	}

	private static void addDocumentNodes(List<ObjectNode> nodes, boolean subject, List<DocumentNode> out) {
		for (ObjectNode n : nodes) {
			String key = componentKey(n);
			if (key == null) continue;
			JsonNode name = n.get("name");
			JsonNode version = n.get("version");
			out.add(new DocumentNode(key, name != null && name.isTextual() ? name.asText() : null,
					version != null && version.isTextual() ? version.asText() : null, hasHash(n), subject));
		}
	}

	/** Emit one milestone's CDX date plus its own per-milestone source/lastAssessed provenance. */
	private static void emitMilestone(ArrayNode props, SupportMilestoneType type, SupportMilestoneFact milestone) {
		if (milestone == null || milestone.dateValue() == null) {
			return;
		}
		String suffix = milestoneSuffix(type);
		addProperty(props, cdxMilestoneKey(type), milestone.dateValue().toString());
		if (milestone.source() != null) {
			addProperty(props, PROP_SOURCE_PREFIX + suffix, milestone.source().name());
		}
		if (milestone.lastAssessed() != null) {
			addProperty(props, PROP_LAST_ASSESSED_PREFIX + suffix, milestone.lastAssessed());
		}
	}

	/**
	 * Remove a {@code properties} array THIS SWEEP emptied.
	 *
	 * <p>A component whose only properties were forged {@code reliza:*} ones was left carrying
	 * {@code "properties": []} -- valid, and noise: it says "this component has properties" to
	 * a reader and to any consumer that branches on the key's presence, when what happened is
	 * that it had none of its own. Spotted in a served export during the operator walkthrough
	 * (board t20260909-061338-23148).
	 *
	 * <p>ONLY when we emptied it. An empty array the uploader supplied is left exactly as it
	 * arrived: the strip's remit is the reserved namespaces, not tidying someone else's
	 * document, and a sweep that quietly edits untouched structure is harder to reason about
	 * than one that leaves a little noise.
	 */
	private static void dropEmptiedProperties(ObjectNode node, ArrayNode arr, boolean removedAny) {
		if (removedAny && arr.isEmpty()) {
			node.remove("properties");
		}
	}

	/** Remove every property whose name is in {@code names} from a node's array. */
	private static void stripByNames(ObjectNode node, Set<String> names) {
		JsonNode props = node.get("properties");
		if (props == null || !props.isArray()) {
			return;
		}
		ArrayNode arr = (ArrayNode) props;
		boolean removedAny = false;
		for (int i = arr.size() - 1; i >= 0; i--) {
			JsonNode name = arr.get(i).get("name");
			if (name != null && name.isTextual() && names.contains(name.asText())) {
				arr.remove(i);
				removedAny = true;
			}
		}
		dropEmptiedProperties(node, arr, removedAny);
	}

	private static ArrayNode properties(ObjectNode node) {
		JsonNode existing = node.get("properties");
		if (existing != null && existing.isArray()) {
			return (ArrayNode) existing;
		}
		return node.putArray("properties");
	}

	private static void addProperty(ArrayNode props, String name, String value) {
		ObjectNode prop = Utils.OM.createObjectNode();
		prop.put("name", name);
		prop.put("value", value);
		props.add(prop);
	}
}
