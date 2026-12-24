/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;

import org.apache.commons.lang3.StringUtils;
import org.cyclonedx.model.vulnerability.Vulnerability.Analysis.State;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import io.reliza.common.CommonVariables;
import io.reliza.common.CommonVariables.Removable;
import io.reliza.common.CommonVariables.TagRecord;
import io.reliza.common.LogSafe;
import io.reliza.common.UrlCredentials;
import io.reliza.common.Utils;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.ArtifactData;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.ArtifactData.BomFormat;
import io.reliza.model.ArtifactData.DigestScope;
import io.reliza.model.ArtifactData.StoredIn;
import io.reliza.model.ComponentData;
import io.reliza.model.ReleaseData;
import io.reliza.model.ReleaseSbomRef;
import io.reliza.model.ReleaseSbomWriter.Kind;
import io.reliza.model.ReleaseVex;
import io.reliza.model.ReleaseVexRef;
import io.reliza.model.ReleaseVexVersion;
import io.reliza.model.ReleaseVexVersionData;
import io.reliza.model.VdrMetadataProperty;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ArtifactDto;
import io.reliza.repositories.ReleaseVexRepository;
import io.reliza.repositories.ReleaseVexVersionRepository;
import io.reliza.service.TeaPublicationService.NamedBytes;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The living VEX identity (FDAW-25 3.2): one head per (release, SBOM profile name) whose uuid is the VEX
 * serial, and one immutable version row per content change, naming the release SBOM version it
 * describes. The only writer is the TEA publish, under the release's lease. The document says what a
 * customer may read: decided findings, no analyst free text ({@link #forCustomers}) and no URL
 * credential ({@link #stripCredentials}), both before the digest and the upload. A VEX that cannot be
 * generated is a skip, never a refusal of the publish. The digest reads a normalised copy
 * ({@link #vexContentDigest}); the uploaded document is never normalised.
 */
@Slf4j
@Service
public class ReleaseVexService {

	@Autowired private ReleaseVexRepository releaseVexRepository;
	@Autowired private ReleaseVexVersionRepository releaseVexVersionRepository;
	@Autowired private ReleaseService releaseService;
	@Autowired private SyntheticArtifactService syntheticArtifactService;
	@Autowired private ArtifactService artifactService;
	@Autowired private GetComponentService getComponentService;

	/** Through the proxy, so {@link #recordVersion} runs in its own transaction. */
	@Autowired @Lazy private ReleaseVexService self;

	/** The two metadata properties that change on every scan without any finding changing. */
	private static final Set<String> VOLATILE_PROPERTIES = Set.of(VdrMetadataProperty.VDR_KEV_CATALOG_SYNCED_AT.name(),
			VdrMetadataProperty.VDR_ANALYSIS_COMPLETED_AT.name());

	/**
	 * What one call did: the pin and whether a new version was written. On a skip the pin is null and
	 * {@code skipDetail} says why. The commit binds every pin through {@code stageBind}, which judges the
	 * bind itself, so no flag asks for it (FDAW-34 3.4 item 6).
	 */
	public record EnsureOutcome(ReleaseVexRef pin, boolean created, String skipDetail) {

		public EnsureOutcome(ReleaseVexRef pin, boolean created) {
			this(pin, created, null);
		}

		static EnsureOutcome skip(String detail) {
			return new EnsureOutcome(null, false, detail);
		}

		public boolean skipped() {
			return null == pin;
		}
	}

	/** The rows of one new version, written in their own transaction. */
	record VersionWrite(ReleaseVexVersionData version, boolean newHead) {}

	/**
	 * A document without its analyst text, how many NOT_AFFECTED and FALSE_POSITIVE statements have no impact
	 * statement left, and how many EXPLOITABLE statements have no response.
	 */
	record CustomerVex(JsonNode document, int withoutStatement, int withoutResponse) {}

	/** A document without URL credentials: the fields edited and components dropped, and the BOM-Link affects dropped. */
	public record StrippedVex(JsonNode document, int credentials, int bomLinksDropped) {}

	/**
	 * The VEX version of (release, profile name) that describes {@code describes}: the document is
	 * generated under the identity's serial; the latest version is reused when its digest and its
	 * described pin are equal; otherwise an in-place bump of the artifact row is uploaded with the version
	 * set to one more than the greater of the recorded latest and the row's own, read back and recorded.
	 * Uploads only: the commit binds the artifact. A generation that fails is a skip outcome.
	 *
	 * @throws IllegalArgumentException when {@code lease} is another release's
	 * @throws RelizaException when the head's row is gone, or the upload, the read-back or the rows fail;
	 *     nothing is pinned then
	 */
	public EnsureOutcome ensureVersion(ReleaseData rd, String profileName, ReleaseSbomRef describes, UUID publication,
			TeaPublishLock.Lease lease, WhoUpdated wu) throws RelizaException {
		if (null == lease || !rd.getUuid().equals(lease.release())) {
			throw new IllegalArgumentException("ensureVersion of release " + rd.getUuid()
					+ " was called with the lease of release " + (null == lease ? null : lease.release()));
		}
		ComponentData cd = getComponentService.getComponentData(rd.getComponent()).orElse(null);
		String label = (null == cd ? String.valueOf(rd.getComponent()) : cd.getName()) + " " + rd.getVersion() + " ("
				+ rd.getUuid() + ")";

		// 1. the head, else a fresh identity; the version is set from one number, so a row an attempt left
		// ahead of the head does not stay apart from it
		Optional<ReleaseVex> head = releaseVexRepository.findByReleaseAndProfileName(rd.getUuid(), profileName);
		UUID serial = head.map(ReleaseVex::getUuid).orElseGet(UUID::randomUUID);
		ArtifactData existing = head.flatMap(h -> artifactService.getArtifactData(h.getArtifact())).orElse(null);
		if (head.isPresent() && null == existing) {
			throw new RelizaException("release VEX " + serial + " of release " + label + ": its artifact "
					+ head.get().getArtifact() + " is missing");
		}
		int recorded = head.map(ReleaseVex::getLatestVersion).orElse(0);
		int rowVersion = null == existing ? 0 : TeaPublicationService.parseRevision(existing.getVersion()).orElse(0);
		int version = Math.max(recorded, rowVersion) + 1;

		// 2. the document: any failure here is a skip
		ObjectNode generated;
		try {
			JsonNode parsed = Utils.OM.readTree(releaseService.generateCdxVex(rd, true, false, null, null,
					"urn:uuid:" + serial, describes));
			if (!(parsed instanceof ObjectNode on)) return EnsureOutcome.skip("the generated VEX is not a JSON object");
			generated = on;
		} catch (Exception e) {
			if (isFault(e)) {
				log.error("TEA VEX of release {} ({}) profile {}: generating the document failed",
						LogSafe.text((null == cd ? String.valueOf(rd.getComponent()) : cd.getName()) + " " + rd.getVersion()),
						rd.getUuid(), LogSafe.text(profileName), e);
			}
			return EnsureOutcome.skip(detailOf(e));
		}
		generated.put("version", version);
		CustomerVex customer = forCustomers(generated);
		StrippedVex stripped = stripCredentials(customer.document());
		if (customer.withoutStatement() > 0) {
			log.info("TEA VEX of release {} profile {}: {} NOT_AFFECTED/FALSE_POSITIVE statement(s) carry neither a "
					+ "justification nor a detail", label, profileName, customer.withoutStatement());
		}
		if (customer.withoutResponse() > 0) {
			log.info("TEA VEX of release {} profile {}: {} EXPLOITABLE statement(s) carry no response once the "
					+ "recommendation and workaround are left out", label, profileName, customer.withoutResponse());
		}
		if (stripped.credentials() > 0 || stripped.bomLinksDropped() > 0) {
			log.warn("TEA VEX of release {} profile {}: {} credential(s) removed from purls, names, references and URL "
					+ "fields; {} BOM-Link affect(s) dropped for a credentialed bom-ref of the pinned SBOM", label, profileName,
					stripped.credentials(), stripped.bomLinksDropped());
		}
		JsonNode document = stripped.document();

		// 3. equal content that describes the same pin: reuse the latest version, upload nothing
		String digest = vexContentDigest(document);
		Optional<ReleaseVexVersionData> latest = head.flatMap(h -> releaseVexVersionRepository.latest(h.getUuid()))
				.map(ReleaseVexVersion::toData);
		if (latest.isPresent() && digest.equals(latest.get().getContentDigest())
				&& describes.serial().equals(latest.get().getSbomSerial())
				&& describes.version() == latest.get().getSbomVersion()) {
			return new EnsureOutcome(latest.get().toRef(), false);
		}

		// 4. a new revision of the row, read back: its version and the sha256 of the bytes sent
		if (null != existing && rowVersion > recorded) {
			log.warn("TEA VEX of release {} profile {}: artifact row at version {} is ahead of the recorded latest {}; "
					+ "continuing from the row", label, profileName, rowVersion, recorded);
		}
		byte[] bytes = Utils.OM.writeValueAsBytes(document);
		String sha256 = Utils.bytesToHexSha256(bytes);
		String componentName = null == cd ? String.valueOf(rd.getComponent()) : cd.getName();
		String fileName = null != existing && StringUtils.isNotBlank(existing.getDisplayIdentifier())
				? existing.getDisplayIdentifier()
				: componentName + "-" + rd.getVersion() + "-" + profileName + "-tea-vex.cdx.json";
		ArtifactDto dto = ArtifactDto.builder().uuid(null == existing ? null : existing.getUuid())
				.type(ArtifactType.VEX).bomFormat(BomFormat.CYCLONEDX).displayIdentifier(fileName)
				.version(String.valueOf(version)).storedIn(StoredIn.REARM).tags(tagsOf(profileName, publication)).build();
		UUID written = syntheticArtifactService.upload(rd.getUuid(), dto, new NamedBytes(bytes, fileName), null, wu);
		ArtifactData stored = artifactService.getArtifactData(written).orElse(null);
		Optional<String> sha = null == stored ? Optional.empty()
				: TeaPublicationService.digestOf(stored, DigestScope.ORIGINAL_FILE);
		if (null == stored || TeaPublicationService.parseRevision(stored.getVersion()).orElse(-1) != version
				|| sha.isEmpty() || !sha256.equalsIgnoreCase(sha.get())) {
			if (null == existing) archiveUnpinned(written, label, wu);
			throw new RelizaException("release VEX " + serial + " of release " + label
					+ ": the stored row does not hold version " + version + " of the bytes sent");
		}

		// 5. the rows, in their own transaction, before the caller's act commits
		ReleaseVexVersionData v = new ReleaseVexVersionData();
		v.setUuid(serial);
		v.setVersion(version);
		v.setOrg(rd.getOrg());
		v.setRelease(rd.getUuid());
		v.setProfileName(profileName);
		v.setArtifact(written);
		v.setSha256(sha256);
		v.setContentDigest(digest);
		v.setSbomSerial(describes.serial());
		v.setSbomVersion(describes.version());
		v.setCreatedBy(null == wu ? null : wu.getLastUpdatedBy());
		v.setWriter(Kind.TEA);
		try {
			record(new VersionWrite(v, head.isEmpty()), rd);
		} catch (RelizaException | RuntimeException e) {
			// no row names a first upload whose rows failed: it is nobody's pin, so it goes like a failed read-back
			if (null == existing) archiveUnpinned(written, label, wu);
			throw e;
		}
		return new EnsureOutcome(v.toRef(), true);
	}

	/** The recorded version {@code version} of {@code serial}: what a published entry of that revision states. */
	public Optional<ReleaseVexVersionData> versionOf(UUID serial, int version) {
		return releaseVexVersionRepository.findVersion(serial, version).map(ReleaseVexVersion::toData);
	}

	/** A fault, as opposed to a business message: not a RelizaException, or one that says nothing (FDAW-72). */
	public static boolean isFault(Exception e) {
		return !(e instanceof RelizaException) || StringUtils.isBlank(e.getMessage());
	}

	/** What a publisher reads about a document's failed step: a business message, else the constant (FDAW-72). */
	static String detailOf(Exception e) {
		return isFault(e) ? TeaPublicationService.DOCUMENT_FAULT_DETAIL : e.getMessage();
	}

	/** The tags of one upload, all {@code Removable.NO}; only this service writes them. */
	private static List<TagRecord> tagsOf(String profileName, UUID publication) {
		return List.of(new TagRecord(CommonVariables.TEA_VEX_TAG_KEY, "true", Removable.NO),
				new TagRecord(CommonVariables.TEA_PROFILE_NAME_TAG_KEY, profileName, Removable.NO),
				new TagRecord(CommonVariables.TEA_PUBLICATION_TAG_KEY, publication.toString(), Removable.NO));
	}

	/** {@link #recordVersion} through the proxy, a key conflict mapped to the defect it is. */
	private void record(VersionWrite w, ReleaseData rd) throws RelizaException {
		ReleaseVexVersionData v = w.version();
		try {
			self.recordVersion(w);
		} catch (DataIntegrityViolationException e) {
			String text = "release VEX " + v.getUuid() + " version " + v.getVersion()
					+ " already exists: a second writer ran without the lease of release " + rd.getUuid();
			log.error(text, e);
			throw new RelizaException(text);
		}
	}

	/**
	 * The version row (an INSERT) and the head (an INSERT for a new identity, an update of the stored head
	 * of this release and profile name for a bump), in their own transaction, so they commit before the
	 * caller's act and survive its failure.
	 */
	@Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = RelizaException.class)
	public void recordVersion(VersionWrite w) throws RelizaException {
		ReleaseVexVersionData v = w.version();
		releaseVexVersionRepository.save(new ReleaseVexVersion(v));
		if (w.newHead()) {
			releaseVexRepository.save(new ReleaseVex(v.getUuid(), v.getOrg(), v.getRelease(), v.getProfileName(),
					v.getArtifact(), v.getVersion()));
			return;
		}
		ReleaseVex h = releaseVexRepository.findByReleaseAndProfileName(v.getRelease(), v.getProfileName())
				.filter(x -> x.getUuid().equals(v.getUuid()))
				.orElseThrow(() -> new RelizaException("release VEX " + v.getUuid() + " of release " + v.getRelease()
						+ ": the head of profile " + v.getProfileName() + " is not this serial"));
		h.advance(v.getVersion(), v.getArtifact());
		releaseVexRepository.save(h);
	}

	private void archiveUnpinned(UUID artifact, String label, WhoUpdated wu) {
		log.warn("release VEX of release {}: archiving the unpinned upload {} that was not recorded", label, artifact);
		try {
			artifactService.archiveArtifact(artifact, wu);
		} catch (RuntimeException e) {
			log.error("release VEX of release {}: archiving the unpinned upload {} failed", label, artifact, e);
		}
	}

	// ------------------------------------------------------------------ the digest (3.2 item 2)

	/**
	 * The digest of a VEX: {@link TeaCollectionAssembler#contentDigest} of a normalised copy, so that only a
	 * changed claim moves it (FDAW-34 3.16). {@code contentDigest} drops {@code serialNumber}, {@code version}
	 * and {@code metadata.timestamp}. Before it, the copy also loses the two properties that change on every
	 * scan, the {@code bom-ref} of every vulnerability (random on a historically resolved finding; nothing
	 * refers to it), {@code metadata.tools} (the server's versions, in either shape), and the order of every
	 * array. Every other member stays, component {@code bom-ref}s included.
	 */
	public static String vexContentDigest(JsonNode document) {
		JsonNode copy = document.deepCopy();
		if (copy.get("metadata") instanceof ObjectNode metadata) {
			metadata.remove("tools");
			if (metadata.get("properties") instanceof ArrayNode properties) {
				for (int i = properties.size() - 1; i >= 0; i--) {
					if (VOLATILE_PROPERTIES.contains(textOf(properties.get(i).get("name")))) properties.remove(i);
				}
			}
		}
		for (JsonNode vulnerability : elements(copy.get("vulnerabilities"))) {
			if (vulnerability instanceof ObjectNode on) on.remove("bom-ref");
		}
		sortArrays(copy);
		return TeaCollectionAssembler.contentDigest(copy);
	}

	/** The members of an OpenVEX document and of each of its statements that a rebuild rewrites (FDAW-276). */
	private static final List<String> OPENVEX_VOLATILE_MEMBERS = List.of("@id", "version", "timestamp", "last_updated");

	/**
	 * The digest of an OpenVEX document (FDAW-276, FDAW-266 3.3 item 2), the rule of {@link #vexContentDigest} for
	 * that form: a copy without the document's {@code @id}, {@code version}, {@code timestamp} and
	 * {@code last_updated}, without each statement's {@code timestamp} and {@code last_updated}, every array sorted
	 * as {@link #vexContentDigest} sorts them, then {@link TeaCollectionAssembler#contentDigest}. Every other member
	 * stays: the context, the author, each statement's vulnerability, products, status, justification, impact and
	 * action statements and the {@code x_rearm_} members.
	 */
	public static String openVexContentDigest(JsonNode document) {
		JsonNode copy = document.deepCopy();
		if (copy instanceof ObjectNode on) on.remove(OPENVEX_VOLATILE_MEMBERS);
		for (JsonNode statement : elements(copy.get("statements"))) {
			if (statement instanceof ObjectNode on) {
				on.remove("timestamp");
				on.remove("last_updated");
			}
		}
		sortArrays(copy);
		return TeaCollectionAssembler.contentDigest(copy);
	}

	/**
	 * Every array under {@code node}, inner arrays first, sorted by the bytes of each element written with
	 * properties sorted. Duplicates stay, so a list holding an element twice never equals one holding it once.
	 */
	private static void sortArrays(JsonNode node) {
		node.forEach(ReleaseVexService::sortArrays);
		if (!(node instanceof ArrayNode array)) return;
		List<Map.Entry<byte[], JsonNode>> keyed = new ArrayList<>(array.size());
		array.forEach(e -> keyed.add(Map.entry(TeaCollectionAssembler.SORTED_WRITER.writeValueAsBytes(e), e)));
		keyed.sort(Map.Entry.comparingByKey(Arrays::compareUnsigned));
		array.removeAll();
		keyed.forEach(e -> array.add(e.getValue()));
	}

	// ------------------------------------------------------------------ what a customer reads (3.2 item 1)

	/**
	 * The assessment's content properties a customer never reads (FDAW-17 / FDAW-73 3.5): the analyst's
	 * control descriptions and the manufacturer's internal judgement. Matched by exact name; the KEV and
	 * suppressed markers stay.
	 */
	private static final Set<String> ASSESSMENT_CONTENT_PROPERTIES = Set.of(ReleaseService.ASSESSMENT_DISCOVERY_METHOD,
			ReleaseService.ASSESSMENT_RISK_LEVEL, ReleaseService.ASSESSMENT_CONTROL);

	/**
	 * A copy of {@code document} without the analyst's free text: {@code recommendation} and {@code workaround}
	 * of every vulnerability and {@code analysis.detail} of every statement; state, justification and response
	 * stay. Also without the assessment's content properties (discovery method, risk level, controls), and
	 * without a {@code properties} key that is left empty; the KEV and suppressed markers stay. Counts the
	 * NOT_AFFECTED and FALSE_POSITIVE statements left with neither a justification nor a detail, and the
	 * EXPLOITABLE statements with no response, whichever action text they had.
	 */
	static CustomerVex forCustomers(JsonNode document) {
		JsonNode copy = document.deepCopy();
		int withoutStatement = 0;
		int withoutResponse = 0;
		for (JsonNode vulnerability : elements(copy.get("vulnerabilities"))) {
			if (vulnerability instanceof ObjectNode on) {
				on.remove("recommendation");
				on.remove("workaround");
				removeAssessmentContent(on);
			}
			if (!(vulnerability.get("analysis") instanceof ObjectNode analysis)) continue;
			analysis.remove("detail");
			State state = State.fromString(textOf(analysis.get("state")));
			boolean decided = State.NOT_AFFECTED == state || State.FALSE_POSITIVE == state;
			if (decided && StringUtils.isBlank(textOf(analysis.get("justification")))) withoutStatement++;
			if (State.EXPLOITABLE == state && elements(analysis.get("response")).isEmpty()) withoutResponse++;
		}
		return new CustomerVex(copy, withoutStatement, withoutResponse);
	}

	/** Every property named in {@link #ASSESSMENT_CONTENT_PROPERTIES}, and the key when nothing is left. */
	private static void removeAssessmentContent(ObjectNode vulnerability) {
		if (!(vulnerability.get("properties") instanceof ArrayNode properties)) return;
		for (int i = properties.size() - 1; i >= 0; i--) {
			if (ASSESSMENT_CONTENT_PROPERTIES.contains(textOf(properties.get(i).get("name")))) properties.remove(i);
		}
		if (properties.isEmpty()) vulnerability.remove("properties");
	}

	// ------------------------------------------------------------------ credentials (3.2 item 6)

	/**
	 * The VEX with no URL credential in it, in three passes, every {@code pkg:} string judged on its own
	 * terms. Pass 1 edits the identities and builds one rename map, old string to new: {@code purl} and a
	 * {@code pkg:} {@code bom-ref}; a component {@code name} equal to an old string takes the new one, and two
	 * components that collapse to one {@code bom-ref} are merged, the first in document order kept. Pass 2
	 * applies the map to every reference site; a {@code pkg:} ref the map does not know is stripped on its
	 * own terms, and a BOM-Link whose fragment names a credentialed {@code bom-ref} of the pinned SBOM cannot
	 * be rewritten, so its affect is dropped. Pass 3 takes every other string value at any depth, the
	 * write-time check for what S10 never saw. {@code vex} itself when there is nothing to strip. TEA VEX: no kept link.
	 */
	public static StrippedVex stripCredentials(JsonNode vex) {
		return stripCredentials(vex, Set.of());
	}

	/**
	 * FDAW-462: the same three passes; a string value equal to an element of {@code keptLinks} is never edited or
	 * dropped (the package VDR and VEX keep the device BOM-Link exactly as the package SBOM's root is written). Exact
	 * string equality only: any other BOM-Link whose fragment names a credentialed bom-ref is dropped as before.
	 */
	public static StrippedVex stripCredentials(JsonNode vex, Set<String> keptLinks) {
		JsonNode copy = vex.deepCopy();
		Walk w = new Walk(null == keptLinks ? Set.of() : keptLinks);
		w.values(copy);
		w.collapseComponents(copy);
		w.references(copy);
		w.otherStrings(copy);
		if (0 == w.credentials && 0 == w.bomLinksDropped) return new StrippedVex(vex, 0, 0);
		return new StrippedVex(copy, w.credentials, w.bomLinksDropped);
	}

	/** One walk over one document: the rename map and the two counts. */
	private static final class Walk {

		/** The members pass 3 leaves to the rename map. */
		private static final Set<String> REFERENCE_MEMBERS = Set.of("purl", "bom-ref", "ref");

		private final Map<String, String> renames = new HashMap<>();
		private final Set<String> renamedRefs = new HashSet<>();
		/** The reference lists pass 2 walked, by identity: pass 3 leaves their strings to the rename map. */
		private final Set<JsonNode> referenceLists = Collections.newSetFromMap(new IdentityHashMap<>());
		/** FDAW-462: the strings passes 2 and 3 never edit or drop. */
		private final Set<String> keptLinks;
		private int credentials;
		private int bomLinksDropped;

		private Walk(Set<String> keptLinks) {
			this.keptLinks = keptLinks;
		}

		/** Pass 1. */
		private void values(JsonNode vex) {
			List<ObjectNode> components = componentsOf(vex);
			for (ObjectNode c : components) {
				String purl = textOf(c.get("purl"));
				if (null != purl) edit(c, "purl", UrlCredentials::stripPurl, true);
				String ref = textOf(c.get("bom-ref"));
				if (null != ref && ref.startsWith("pkg:") && edit(c, "bom-ref", UrlCredentials::stripPurl, true)) {
					renamedRefs.add(textOf(c.get("bom-ref")));
				}
			}
			for (ObjectNode c : components) {
				String next = renames.get(textOf(c.get("name")));
				if (null != next) {
					c.put("name", next);
					credentials++;
				}
			}
		}

		/** One string field through {@code strip}, counted; a renamed value enters the map when {@code mapped}. */
		private boolean edit(JsonNode node, String field, UnaryOperator<String> strip, boolean mapped) {
			if (!(node instanceof ObjectNode on)) return false;
			String old = textOf(on.get(field));
			if (null == old) return false;
			String next = strip.apply(old);
			if (next.equals(old)) return false;
			on.put(field, next);
			credentials++;
			if (mapped) renames.put(old, next);
			return true;
		}

		/**
		 * The collision rule: of the components that share a {@code bom-ref} once one of them was stripped,
		 * the first in document order stays and every later one goes, one count each. Components that
		 * shared a {@code bom-ref} with no strip involved are not this rule's to touch.
		 */
		private void collapseComponents(JsonNode vex) {
			if (renamedRefs.isEmpty()) return;
			Set<String> seen = new HashSet<>();
			if (vex.get("metadata") instanceof ObjectNode metadata && metadata.get("component") instanceof ObjectNode root) {
				collapse(root, seen);
			}
			if (vex instanceof ObjectNode on) collapseList(on.get("components"), seen);
		}

		private void collapse(ObjectNode component, Set<String> seen) {
			String ref = textOf(component.get("bom-ref"));
			if (null != ref && renamedRefs.contains(ref)) seen.add(ref);
			collapseList(component.get("components"), seen);
		}

		private void collapseList(JsonNode list, Set<String> seen) {
			if (!(list instanceof ArrayNode components)) return;
			Deque<Integer> dropped = new ArrayDeque<>();
			for (int i = 0; i < components.size(); i++) {
				if (!(components.get(i) instanceof ObjectNode c)) continue;
				String ref = textOf(c.get("bom-ref"));
				if (null != ref && renamedRefs.contains(ref) && !seen.add(ref)) {
					dropped.push(i);
					continue;
				}
				collapse(c, seen);
			}
			for (int i : dropped) {
				components.remove(i);
				credentials++;
			}
		}

		/** Pass 2: every reference site CycloneDX 1.6 defines; {@code buildVdrBom} emits only the affects today. */
		private void references(JsonNode vex) {
			for (JsonNode v : elements(vex.get("vulnerabilities"))) {
				if (v instanceof ObjectNode on) affects(on);
			}
			for (JsonNode d : elements(vex.get("dependencies"))) {
				editRef(d, "ref");
				refList(d.get("dependsOn"));
			}
			for (JsonNode c : elements(vex.get("compositions"))) {
				refList(c.get("assemblies"));
				refList(c.get("dependencies"));
			}
			for (ObjectNode c : componentsOf(vex)) {
				nestedRefs(c.get("pedigree"));
				nestedRefs(c.get("evidence"));
			}
		}

		private void affects(ObjectNode vulnerability) {
			if (!(vulnerability.get("affects") instanceof ArrayNode affects)) return;
			Map<String, JsonNode> byRef = new LinkedHashMap<>();
			List<JsonNode> kept = new ArrayList<>();
			for (JsonNode a : affects) {
				String ref = textOf(a.get("ref"));
				if (null != ref && ref.startsWith("urn:cdx:") && ref.indexOf('#') >= 0
						&& UrlCredentials.carriesCredential(BomLinkIndex.decodeFragment(ref.substring(ref.indexOf('#') + 1)))
						&& !keptLinks.contains(ref)) {
					bomLinksDropped++;
					continue;
				}
				editRef(a, "ref");
				String next = textOf(a.get("ref"));
				// two raw purls that differ only in their credential name one package version: the first's versions stand
				if (null != next && null != byRef.putIfAbsent(next, a)) continue;
				kept.add(a);
			}
			if (kept.size() == affects.size()) return;
			affects.removeAll();
			affects.addAll(kept);
		}

		/** A reference through the map, else, for a {@code pkg:} ref, on its own terms; any other ref is never touched. */
		private String renamed(String ref) {
			String mapped = renames.get(ref);
			if (null != mapped) return mapped;
			return ref.startsWith("pkg:") ? UrlCredentials.stripPurl(ref) : ref;
		}

		private void editRef(JsonNode node, String field) {
			edit(node, field, this::renamed, false);
		}

		/** A list of references, renamed, a duplicate the rename made dropped. */
		private void refList(JsonNode list) {
			if (!(list instanceof ArrayNode refs)) return;
			referenceLists.add(refs);
			Set<String> seen = new HashSet<>();
			List<JsonNode> kept = new ArrayList<>();
			boolean changed = false;
			for (JsonNode r : refs) {
				String ref = textOf(r);
				if (null == ref) {
					kept.add(r);
					continue;
				}
				String next = renamed(ref);
				if (!next.equals(ref)) {
					credentials++;
					changed = true;
				}
				if (seen.add(next)) {
					kept.add(refs.stringNode(next));
				} else {
					changed = true;
				}
			}
			if (!changed) return;
			refs.removeAll();
			refs.addAll(kept);
		}

		/** The {@code ref}, {@code bom-ref} and {@code purl} strings anywhere under a component's pedigree or evidence. */
		private void nestedRefs(JsonNode root) {
			if (null == root) return;
			Deque<JsonNode> stack = new ArrayDeque<>();
			stack.push(root);
			while (!stack.isEmpty()) {
				JsonNode n = stack.pop();
				if (n instanceof ObjectNode on) {
					editRef(on, "ref");
					editRef(on, "bom-ref");
					editRef(on, "purl");
				}
				n.forEach(stack::push);
			}
		}

		/**
		 * Pass 3: every string value the first two do not own, at any depth, each changed value counted once.
		 * Member names are not values. Iterative.
		 */
		private void otherStrings(JsonNode vex) {
			Deque<JsonNode> stack = new ArrayDeque<>();
			stack.push(vex);
			while (!stack.isEmpty()) {
				JsonNode n = stack.pop();
				if (n instanceof ObjectNode on) {
					for (String member : List.copyOf(on.propertyNames())) {
						if (!on.get(member).isString()) {
							stack.push(on.get(member));
						} else if (!REFERENCE_MEMBERS.contains(member) && !keptLinks.contains(on.get(member).asString())) {
							edit(on, member, Walk::withoutCredential, false);
						}
					}
				} else if (n instanceof ArrayNode an) {
					for (int i = 0; i < an.size(); i++) {
						if (!an.get(i).isString()) {
							stack.push(an.get(i));
						} else if (!referenceLists.contains(an)) {
							String old = an.get(i).asString();
							if (keptLinks.contains(old)) continue;
							String next = withoutCredential(old);
							if (next.equals(old)) continue;
							an.set(i, an.stringNode(next));
							credentials++;
						}
					}
				}
			}
		}

		/** {@code stripPurl} reads an encoded qualifier, {@code stripUserinfo} a raw URL token; each misses the other's. */
		private static String withoutCredential(String value) {
			return UrlCredentials.stripUserinfo(value.startsWith("pkg:") ? UrlCredentials.stripPurl(value) : value);
		}
	}

	/** {@code metadata.component}, then {@code components[]} at every depth, in document order. Iterative. */
	private static List<ObjectNode> componentsOf(JsonNode vex) {
		List<ObjectNode> out = new ArrayList<>();
		Deque<JsonNode> stack = new ArrayDeque<>();
		for (JsonNode c : reversed(vex.get("components"))) stack.push(c);
		JsonNode metadata = vex.get("metadata");
		if (null != metadata && null != metadata.get("component")) stack.push(metadata.get("component"));
		while (!stack.isEmpty()) {
			if (!(stack.pop() instanceof ObjectNode c)) continue;
			out.add(c);
			for (JsonNode child : reversed(c.get("components"))) stack.push(child);
		}
		return out;
	}

	private static List<JsonNode> reversed(JsonNode array) {
		List<JsonNode> out = new ArrayList<>(elements(array));
		Collections.reverse(out);
		return out;
	}

	private static List<JsonNode> elements(JsonNode array) {
		if (!(array instanceof ArrayNode a)) return List.of();
		List<JsonNode> out = new ArrayList<>(a.size());
		a.forEach(out::add);
		return out;
	}

	private static String textOf(JsonNode n) {
		return null != n && n.isString() ? n.asString() : null;
	}
}
