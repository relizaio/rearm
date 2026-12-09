/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Configurator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.core.io.Resource;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.common.CommonVariables.Removable;
import io.reliza.common.CommonVariables.TagRecord;
import io.reliza.common.Utils;
import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.ArtifactData;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.ArtifactData.DigestRecord;
import io.reliza.model.ArtifactData.DigestScope;
import io.reliza.model.ComponentData;
import io.reliza.model.DigestAlgorithm;
import io.reliza.model.OrganizationData;
import io.reliza.model.Rebom.InternalBom;
import io.reliza.model.Rebom.RebomOptions;
import io.reliza.model.ReleaseData;
import io.reliza.model.ReleaseSbomVersion;
import io.reliza.model.ReleaseSbomVersionData;
import io.reliza.model.ReleaseSbomWriter;
import io.reliza.model.SbomProfileData;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ArtifactDto;
import io.reliza.service.ReleaseSbomService.EnsureOutcome;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * FDAW-7 row 2, the rig: {@link ReleaseSbomService#ensureVersion} with every collaborator mocked and the
 * two tables in memory ({@link ReleaseSbomStoreFixture}); the mocked upload stores what rebom and the
 * registry would leave on the artifact row, and a case may tamper with it. FDAW-70: the mocked upload
 * refuses a version that is not above the newest {@link #rebom} holds for its serial, as rebom does, and
 * {@code getArtifactBomLatestVersion} answers that number.
 */
abstract class ReleaseSbomServiceTestBase {

	static final UUID ORG = UUID.randomUUID();
	static final WhoUpdated WU = WhoUpdated.getAutoWhoUpdated();
	static final String PROFILE = "default";

	ReleaseSbomStoreFixture store;
	ReleaseSbomService service;
	SyntheticArtifactService synthetic;
	ArtifactService artifactService;
	GetOrganizationService orgs;
	GetComponentService components;
	RebomService rebomService;
	ReleaseData rd;
	TeaPublishLock.Lease lease;
	final Map<UUID, ArtifactData> artifacts = new HashMap<>();
	final List<ArtifactDto> dtos = new ArrayList<>();
	final List<JsonNode> uploadedDocuments = new ArrayList<>();
	/** Applied to the stored row after each upload: the read-back cases' tampering. */
	Consumer<ArtifactData> tamper = a -> {};
	/** FDAW-70: the highest version the mocked rebom stored, per serial. */
	final Map<UUID, Integer> rebom = new HashMap<>();
	/** FDAW-70: every call of the mocked upload, refused or not. */
	int attempts;
	/** FDAW-70: the sha256 of the bytes of each accepted upload, in order. */
	final List<String> shas = new ArrayList<>();
	final List<LogEvent> logs = Collections.synchronizedList(new ArrayList<>());
	AbstractAppender appender;
	Level levelBefore;

	@BeforeEach
	void setUp() throws Exception {
		store = new ReleaseSbomStoreFixture();
		synthetic = mock(SyntheticArtifactService.class);
		artifactService = mock(ArtifactService.class);
		orgs = mock(GetOrganizationService.class);
		components = mock(GetComponentService.class);
		rebomService = mock(RebomService.class);
		service = store.service(synthetic, artifactService, orgs, components, rebomService);

		ComponentData cd = new ComponentData();
		cd.setUuid(UUID.randomUUID());
		cd.setOrg(ORG);
		cd.setName("pump");
		when(components.getComponentData(cd.getUuid())).thenReturn(Optional.of(cd));
		OrganizationData od = new OrganizationData();
		ReflectionTestUtils.setField(od, "name", "Acme");
		when(orgs.getOrganizationData(any())).thenReturn(Optional.of(od));
		rd = spy(new ReleaseData());
		ReflectionTestUtils.setField(rd, "uuid", UUID.randomUUID());
		ReflectionTestUtils.setField(rd, "org", ORG);
		ReflectionTestUtils.setField(rd, "component", cd.getUuid());
		rd.setVersion("1.2.3");
		lease = new TeaPublishLock.Lease(null, rd.getUuid());

		when(synthetic.findByTags(any(ReleaseData.class), any())).thenReturn(Optional.empty());
		when(synthetic.upload(any(UUID.class), any(ArtifactDto.class), any(Resource.class), any(RebomOptions.class),
				any())).thenAnswer(inv -> store(inv.getArgument(1), inv.getArgument(2)));
		when(artifactService.getArtifactBomLatestVersion(any(), any())).thenAnswer(inv -> {
			Integer n = rebom.get(inv.<UUID>getArgument(0));
			return null == n ? null : String.valueOf(n);
		});
		when(artifactService.getArtifactData(any(UUID.class)))
				.thenAnswer(inv -> Optional.ofNullable(artifacts.get(inv.<UUID>getArgument(0))));
		when(artifactService.mergeSystemTags(any(UUID.class), any(), any())).thenAnswer(inv -> {
			ArtifactData ad = artifacts.get(inv.<UUID>getArgument(0));
			List<TagRecord> merged = inv.getArgument(1);
			Set<String> keys = merged.stream().map(TagRecord::key).collect(Collectors.toSet());
			List<TagRecord> tags = new ArrayList<>(ad.getTags());
			tags.removeIf(t -> keys.contains(t.key()));
			tags.addAll(merged);
			ad.setTags(tags);
			return null;
		});

		appender = new AbstractAppender("fdaw7-" + UUID.randomUUID(), null, null, true, null) {
			@Override
			public void append(LogEvent event) {
				logs.add(event.toImmutable());
			}
		};
		appender.start();
		var logger = (org.apache.logging.log4j.core.Logger) LogManager.getLogger(ReleaseSbomService.class);
		levelBefore = logger.getLevel();
		// without a Spring context in the JVM yet, the root level would drop the WARN and INFO lines
		Configurator.setLevel(ReleaseSbomService.class.getName(), Level.INFO);
		logger.addAppender(appender);
	}

	@AfterEach
	void tearDown() {
		((org.apache.logging.log4j.core.Logger) LogManager.getLogger(ReleaseSbomService.class)).removeAppender(appender);
		appender.stop();
		Configurator.setLevel(ReleaseSbomService.class.getName(), levelBefore);
	}

	UUID store(ArtifactDto dto, Resource file) throws Exception {
		attempts++;
		byte[] bytes = file.getContentAsByteArray();
		JsonNode doc = Utils.OM.readTree(bytes);
		UUID serial = UUID.fromString(doc.get("serialNumber").asString().replace("urn:uuid:", ""));
		int sent = doc.get("version").asInt();
		if (sent <= rebom.getOrDefault(serial, 0)) {
			throw new RelizaException("Uploaded bom should have an incremented version");
		}
		rebom.put(serial, sent);
		shas.add(Utils.bytesToHexSha256(bytes));
		dtos.add(dto);
		uploadedDocuments.add(doc);
		UUID uuid = null == dto.getUuid() ? UUID.randomUUID() : dto.getUuid();
		ArtifactData ad = artifacts.containsKey(uuid) ? artifacts.get(uuid) : new ArtifactData();
		ReflectionTestUtils.setField(ad, "uuid", uuid);
		ad.setOrg(ORG);
		ad.setType(ArtifactType.BOM);
		ad.setDisplayIdentifier(dto.getDisplayIdentifier());
		ad.setVersion(doc.get("version").asString());
		ad.setInternalBom(new InternalBom(UUID.fromString(doc.get("serialNumber").asString().replace("urn:uuid:", "")),
				ArtifactBelongsTo.SYNTHETIC));
		ad.setDigestRecords(new LinkedHashSet<>(Set.of(new DigestRecord(DigestAlgorithm.SHA_256,
				Utils.bytesToHexSha256(bytes), DigestScope.AS_UPLOADED))));
		ad.setTags(new ArrayList<>(dto.getTags()));
		tamper.accept(ad);
		artifacts.put(uuid, ad);
		return uuid;
	}

	static JsonNode doc(String purl) {
		ObjectNode d = Utils.OM.createObjectNode();
		d.put("bomFormat", "CycloneDX");
		d.put("specVersion", "1.6");
		d.putObject("metadata").putObject("component").put("name", "pump");
		d.putArray("components").addObject().put("purl", purl);
		return d;
	}

	static SbomProfileData recipe(UUID uuid, int revision) {
		SbomProfileData p = SbomProfileData.builtInDefault(ORG);
		p.setUuid(uuid);
		p.setRevision(revision);
		return p;
	}

	EnsureOutcome ensure(JsonNode document, ReleaseSbomWriter writer) throws RelizaException {
		return service.ensureVersion(rd, PROFILE, document, lease, writer, WU);
	}

	static ReleaseSbomWriter tea(UUID publication) {
		return ReleaseSbomWriter.tea(publication, null);
	}

	static ReleaseSbomWriter pkg() {
		return ReleaseSbomWriter.pkg(null);
	}

	static Map<String, String> tagMap(List<TagRecord> tags) {
		Map<String, String> m = new HashMap<>();
		for (TagRecord t : tags) {
			assertEquals(Removable.NO, t.removable(), t.key());
			assertNull(m.put(t.key(), t.value()), "one tag per key: " + t.key());
		}
		return m;
	}

	long logged(Level level, String text) {
		return logs.stream().filter(e -> level == e.getLevel() && e.getMessage().getFormattedMessage().contains(text))
				.count();
	}

	// ---------------------------------------------------------------- FDAW-70 (section 4, rows 1 to 3)

	/** The serial and the row of version 1, set by {@link #first}. */
	UUID S;
	UUID R;

	static JsonNode d(String x) {
		return doc("pkg:generic/" + x + "@1");
	}

	static String cd(String x) {
		return TeaCollectionAssembler.contentDigest(d(x));
	}

	/** Version 1 of {@code d(x)} by a package writer; sets {@link #S} and {@link #R}. */
	EnsureOutcome first(String x) throws RelizaException {
		EnsureOutcome o = ensure(d(x), pkg());
		S = o.pin().serial();
		R = o.pin().artifact();
		return o;
	}

	/** The sha256 of the k-th accepted upload. */
	String sha(int k) {
		return shas.get(k - 1);
	}

	/** A bump of {@code d(x)} whose record fails: stored on the row (and in rebom), never recorded. */
	void wedge(String x) {
		store.failNextVersionSave = new IllegalStateException("injected");
		IllegalStateException e = assertThrows(IllegalStateException.class, () -> ensure(d(x), pkg()));
		assertEquals("injected", e.getMessage());
	}

	/** The version row {@code v} of {@link #S}. */
	ReleaseSbomVersionData row(int v) {
		return store.versionRows.get(S + ":" + v).toData();
	}

	/**
	 * The whole identity: the head of {@link #S} at {@code h}, its version rows exactly {@code vs} (each on
	 * {@link #R}), the row's version {@code rv} and AS_UPLOADED digest {@code dg} (null: none), rebom's
	 * newest {@code rb} and {@code up} accepted uploads.
	 */
	void state(int h, Set<Integer> vs, String rv, String dg, int rb, int up) {
		assertEquals(h, store.headRows.get(S).getLatestVersion(), "the head");
		Set<Integer> versions = new TreeSet<>();
		for (ReleaseSbomVersion v : store.versionRows.values()) {
			if (!S.equals(v.getUuid())) continue;
			versions.add(v.getVersion());
			assertEquals(R, v.toData().getArtifact(), "version row " + v.getVersion() + " is on the row");
		}
		assertEquals(new TreeSet<>(vs), versions, "the version rows");
		ArtifactData row = artifacts.get(R);
		assertEquals(rv, row.getVersion(), "the row's version");
		assertEquals(Optional.ofNullable(dg), TeaPublicationService.digestOf(row, DigestScope.AS_UPLOADED),
				"the row's upload digest");
		assertEquals(rb, rebom.get(S), "rebom's newest");
		assertEquals(up, dtos.size(), "the accepted uploads");
	}

	/** Version {@code v} of the pin with the row's sha256 and {@link #R}. */
	void assertPin(EnsureOutcome o, int v, String sha) {
		assertEquals(S, o.pin().serial());
		assertEquals(v, o.pin().version());
		assertEquals(sha, o.pin().sha256());
		assertEquals(R, o.pin().artifact());
	}

	long loggedAny(String text) {
		return logs.stream().filter(e -> e.getMessage().getFormattedMessage().contains(text)).count();
	}

	long errors() {
		return logs.stream().filter(e -> Level.ERROR == e.getLevel()).count();
	}
}
