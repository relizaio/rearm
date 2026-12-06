/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static io.reliza.ws.CompressedUploadTestSupport.gzip;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;

import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;

import io.reliza.common.CdxType;
import io.reliza.common.VcsType;
import io.reliza.model.AgentData;
import io.reliza.model.AgentIdentityCredential.IdentityType;
import io.reliza.model.AgentSessionData;
import io.reliza.model.ApiKey;
import io.reliza.model.ApiKey.ApiTypeEnum;
import io.reliza.model.ArtifactData.ArtifactType;
import io.reliza.model.Branch;
import io.reliza.model.Component;
import io.reliza.model.Organization;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.ReleaseData.ReleaseStatus;
import io.reliza.model.UserData;
import io.reliza.model.UserPermission.PermissionDto;
import io.reliza.model.UserPermission.PermissionFunction;
import io.reliza.model.UserPermission.PermissionScope;
import io.reliza.model.UserPermission.PermissionType;
import io.reliza.model.dto.DeliverableDto;
import io.reliza.model.dto.ReleaseDto;
import io.reliza.model.dto.SceDto;
import io.reliza.service.AgentIdentityService;
import io.reliza.service.AgentService;
import io.reliza.service.AgentSessionService;
import io.reliza.service.ApiKeyService;
import io.reliza.service.DeliverableService;
import io.reliza.service.SourceCodeEntryService;
import io.reliza.service.VariantService;
import io.reliza.service.VcsRepositoryService;

/**
 * TPF-281 architecture section 4, row T-1466: the round trip per upload mutation, on a real Tomcat. The same 100 KB
 * file is sent raw and sent gzipped with the marker; both answers are HTTP 200 without errors, and what the upload read
 * from the {@code Resource} (bytes, length, file name) and the dto it received are equal between the two sends and
 * equal to the original file (decision 5: every reader gets the original bytes and name). The import case also
 * compares the bytes the import was handed. Each send of a pair targets a release of its own, so the second is never a
 * new version of the first's artifact.
 */
class CompressedUploadRoundTripIntegrationTest extends CompressedUploadServerTestBase {

	private static final String FILE_NAME = "bom.cdx.json";
	private static final byte[] DOC = cycloneDx(100 * 1024);

	@Autowired private DeliverableService deliverableService;
	@Autowired private VariantService variantService;
	@Autowired private SourceCodeEntryService sourceCodeEntryService;
	@Autowired private VcsRepositoryService vcsRepositoryService;
	@Autowired private AgentIdentityService agentIdentityService;
	@Autowired private AgentService agentService;
	@Autowired private AgentSessionService agentSessionService;

	/** A CycloneDX JSON document of exactly {@code bytes} bytes. */
	private static byte[] cycloneDx(int bytes) {
		StringBuilder sb = new StringBuilder("{\"bomFormat\":\"CycloneDX\",\"specVersion\":\"1.6\",\"version\":1,\"components\":[");
		int i = 0;
		String end = "]}";
		while (true) {
			String c = (i > 0 ? "," : "") + "{\"type\":\"library\",\"name\":\"tpf281-lib-" + i + "\",\"version\":\"1." + (i % 97) + "\"}";
			if (sb.length() + c.length() + end.length() > bytes) break;
			sb.append(c);
			i++;
		}
		while (sb.length() + end.length() < bytes) sb.append(' ');
		return sb.append(end).toString().getBytes(StandardCharsets.US_ASCII);
	}

	/** Builds the request of one send; {@code marked} chooses the raw or the compressed one. */
	@FunctionalInterface
	private interface Send {
		HttpResponse<String> send(boolean marked) throws Exception;
	}

	/** The part list of a send: part i holds the file, raw or gzipped. */
	private static FilePart[] parts(boolean marked, int count) {
		FilePart[] parts = new FilePart[count];
		for (int i = 0; i < count; i++) parts[i] = new FilePart(String.valueOf(i), FILE_NAME, marked ? gzip(DOC) : DOC);
		return parts;
	}

	private void roundTrip(String what, int files, Send send) throws Exception {
		roundTrip(what, files, 0, send);
	}

	/** Sends raw, then compressed, and compares every read of the upload and of the {@code imports} imports. */
	private void roundTrip(String what, int files, int imports, Send send) throws Exception {
		reads.clear();
		importReads.clear();
		assertGraphqlOk(send.send(false), what + ", raw");
		List<Read> raw = new ArrayList<>(reads);
		List<byte[]> rawImports = new ArrayList<>(importReads);
		reads.clear();
		importReads.clear();
		assertGraphqlOk(send.send(true), what + ", compressed");
		List<Read> packed = new ArrayList<>(reads);
		List<byte[]> packedImports = new ArrayList<>(importReads);
		assertEquals(files, raw.size(), what + ": uploads read, raw");
		assertEquals(files, packed.size(), what + ": uploads read, compressed");
		for (int i = 0; i < files; i++) assertSameRead(raw.get(i), packed.get(i), DOC, FILE_NAME, what + " #" + i);
		assertEquals(imports, rawImports.size(), what + ": imports dispatched, raw");
		assertEquals(imports, packedImports.size(), what + ": imports dispatched, compressed");
		for (int i = 0; i < imports; i++) {
			assertArrayEquals(DOC, rawImports.get(i), what + ": import bytes, raw");
			assertArrayEquals(DOC, packedImports.get(i), what + ": import bytes, compressed");
		}
	}

	private static Map<String, List<String>> map(String... paths) {
		Map<String, List<String>> m = new LinkedHashMap<>();
		for (int i = 0; i < paths.length; i++) m.put(String.valueOf(i), List.of(paths[i]));
		return m;
	}

	private static Map<String, Object> bom(boolean marked) {
		return artifactInput(ArtifactType.BOM, "tpf281-round-trip", marked);
	}

	// ---- fixtures --------------------------------------------------------------------------------

	private Branch branchOf(Component c) {
		return branchService.getBaseBranchOfComponent(c.getUuid()).orElseThrow();
	}

	private static String commit() {
		return UUID.randomUUID().toString().replace("-", "") + "00000000";
	}

	/** A DRAFT release of the fixture's component with a source code entry and an outbound deliverable. */
	private record Shipped(UUID release, UUID deliverable, UUID sce) {}

	private Shipped shipped(Fixture f) throws Exception {
		Organization org = f.org();
		Component c = f.component();
		UUID vcs = vcsRepositoryService.provisionVcsRepository(org.getUuid(),
				"github.com/example/tpf281-" + UUID.randomUUID(), VcsType.GIT, WU);
		UUID sce = sourceCodeEntryService.createSourceCodeEntry(SceDto.builder().branch(branchOf(c).getUuid()).vcs(vcs)
				.commit(commit()).organizationUuid(org.getUuid()).build(), WU).getUuid();
		UUID release = ossReleaseService.createRelease(ReleaseDto.builder().component(c.getUuid()).org(org.getUuid())
				.branch(branchOf(c).getUuid()).version(nextVersion()).sourceCodeEntry(sce)
				.status(ReleaseStatus.ACTIVE).lifecycle(ReleaseLifecycle.DRAFT).build(), WU).getUuid();
		UUID deliverable = deliverableService.createDeliverable(DeliverableDto.builder()
				.displayIdentifier("tpf281-" + UUID.randomUUID()).branch(branchOf(c).getUuid())
				.type(CdxType.CONTAINER).build(), WU).getUuid();
		variantService.addOutboundDeliverables(List.of(deliverable),
				variantService.getBaseVariantForRelease(release).getUuid(), WU);
		return new Shipped(release, deliverable, sce);
	}

	// ---- the mutations ---------------------------------------------------------------------------

	@Test
	void addReleaseProgrammatic() throws Exception {
		Fixture f = fixture();
		String auth = bearer(exchanged(f.key()));
		roundTrip("addReleaseProgrammatic", 1, marked -> send(PROGRAMMATIC_GRAPHQL, multipart(
				"mutation ($releaseInputProg: ReleaseInputProg!) { addReleaseProgrammatic(release: $releaseInputProg) { uuid } }",
				obj("releaseInputProg", obj("component", f.component().getUuid().toString(), "branch", f.branch(),
						"version", nextVersion(), "artifacts", List.of(bom(marked)))),
				map("variables.releaseInputProg.artifacts.0.file"), parts(marked, 1)), HttpHeaders.AUTHORIZATION, auth));
	}

	@Test
	void addReleasesProgrammaticTwoReleasesAFileInEach() throws Exception {
		Fixture f = fixture();
		String auth = basic(f.key());
		roundTrip("addReleasesProgrammatic", 2, marked -> send(PROGRAMMATIC_GRAPHQL, multipart(
				"mutation ($releaseInputsProg: [ReleaseInputProg!]!) { addReleasesProgrammatic(releases: $releaseInputsProg) { uuid } }",
				obj("releaseInputsProg", List.of(
						obj("component", f.component().getUuid().toString(), "branch", f.branch(), "version", nextVersion(),
								"artifacts", List.of(bom(marked))),
						obj("component", f.component().getUuid().toString(), "branch", f.branch(), "version", nextVersion(),
								"artifacts", List.of(bom(marked))))),
				map("variables.releaseInputsProg.0.artifacts.0.file", "variables.releaseInputsProg.1.artifacts.0.file"),
				parts(marked, 2)), HttpHeaders.AUTHORIZATION, auth));
	}

	private static final String ADD_ARTIFACT = "mutation ($artifactInput: AddArtifactInput) "
			+ "{ addArtifactProgrammatic(artifactInput: $artifactInput) { uuid } }";

	@Test
	void addArtifactProgrammaticReleaseDeliverableSceAndImport() throws Exception {
		Fixture f = fixture();
		String auth = bearer(exchanged(f.key()));
		roundTrip("addArtifactProgrammatic, a release artifact", 1, marked -> {
			Shipped s = shipped(f);
			return send(PROGRAMMATIC_GRAPHQL, multipart(ADD_ARTIFACT, obj("artifactInput", obj("release", s.release().toString(),
					"releaseArtifacts", List.of(bom(marked)))), map("variables.artifactInput.releaseArtifacts.0.file"),
					parts(marked, 1)), HttpHeaders.AUTHORIZATION, auth);
		});
		roundTrip("addArtifactProgrammatic, a deliverable artifact", 1, marked -> {
			Shipped s = shipped(f);
			return send(PROGRAMMATIC_GRAPHQL, multipart(ADD_ARTIFACT, obj("artifactInput", obj("release", s.release().toString(),
					"deliverableArtifacts", List.of(obj("deliverable", s.deliverable().toString(), "artifacts", List.of(bom(marked)))))),
					map("variables.artifactInput.deliverableArtifacts.0.artifacts.0.file"), parts(marked, 1)),
					HttpHeaders.AUTHORIZATION, auth);
		});
		roundTrip("addArtifactProgrammatic, an SCE artifact", 1, marked -> {
			Shipped s = shipped(f);
			return send(PROGRAMMATIC_GRAPHQL, multipart(ADD_ARTIFACT, obj("artifactInput", obj("release", s.release().toString(),
					"sceArtifacts", List.of(obj("sce", s.sce().toString(), "artifacts", List.of(bom(marked)))))),
					map("variables.artifactInput.sceArtifacts.0.artifacts.0.file"), parts(marked, 1)),
					HttpHeaders.AUTHORIZATION, auth);
		});
		roundTrip("addArtifactProgrammatic, an imported VEX (captureImportUploads)", 1, 1, marked -> {
			Shipped s = shipped(f);
			return send(PROGRAMMATIC_GRAPHQL, multipart(ADD_ARTIFACT, obj("artifactInput", obj("release", s.release().toString(),
					"releaseArtifacts", List.of(artifactInput(ArtifactType.VEX, "tpf281-round-trip-vex", marked)))),
					map("variables.artifactInput.releaseArtifacts.0.file"), parts(marked, 1)), HttpHeaders.AUTHORIZATION, auth);
		});
	}

	@Test
	void addOutboundDeliverablesProgrammatic() throws Exception {
		Fixture f = fixture();
		String auth = bearer(exchanged(f.key()));
		roundTrip("addOutboundDeliverablesProgrammatic", 1, marked -> {
			Shipped s = shipped(f);
			Map<String, Object> deliverable = obj("displayIdentifier", "tpf281-odel-" + UUID.randomUUID(),
					"type", CdxType.CONTAINER.name(), "artifacts", List.of(bom(marked)));
			return send(PROGRAMMATIC_GRAPHQL, multipart(
					"mutation ($addODeliverableInput: AddODeliverableInput!) { addOutboundDeliverablesProgrammatic(deliverables: $addODeliverableInput) { uuid } }",
					obj("addODeliverableInput", obj("release", s.release().toString(), "deliverables", List.of(deliverable))),
					map("variables.addODeliverableInput.deliverables.0.artifacts.0.file"), parts(marked, 1)),
					HttpHeaders.AUTHORIZATION, auth);
		});
	}

	@Test
	void getNewVersionProgrammaticWithAnSceArtifact() throws Exception {
		Fixture f = fixture();
		String auth = bearer(exchanged(f.key()));
		roundTrip("getNewVersionProgrammatic", 1, marked -> send(PROGRAMMATIC_GRAPHQL, multipart(
				"mutation ($GetNewVersionInput: GetNewVersionInput!) { getNewVersionProgrammatic(newVersionInput: $GetNewVersionInput) { version } }",
				obj("GetNewVersionInput", obj("component", f.component().getUuid().toString(), "branch", f.branch(),
						"sourceCodeEntry", obj("uri", "github.com/example/tpf281-" + UUID.randomUUID(), "type", "git",
								"commit", commit(), "artifacts", List.of(bom(marked))))),
				map("variables.GetNewVersionInput.sourceCodeEntry.artifacts.0.file"), parts(marked, 1)),
				HttpHeaders.AUTHORIZATION, auth));
	}

	@Test
	void sessionAddArtifactProgrammatic() throws Exception {
		Fixture f = fixture();
		UUID org = f.org().getUuid();
		ApiKey key = apiKeyService.createObjectApiKey(org, ApiTypeEnum.FREEFORM, org, UUID.randomUUID().toString(),
				"tpf281 agent", WU);
		apiKeyService.setPermissionsOnApiKey(key.getUuid(), null, List.of(new PermissionDto(org, PermissionScope.ORGANIZATION,
				org, PermissionType.ADMIN, Set.of(PermissionFunction.AGENT), null)), WU);
		String secret = apiKeyService.addApiKeySecret(key.getUuid(), null, WU);
		ApiKey stored = apiKeyService.getApiKey(key.getUuid()).orElseThrow();
		Key agentKey = new Key(stored, ApiKeyService.keyIdOf(stored), secret);
		UUID identity = agentIdentityService.findOrRegisterByCredential(org, IdentityType.REARM_API_KEY,
				key.getUuid().toString(), WU).getUuid();
		AgentData agent = agentService.findOrRegisterRootAgent(org, identity, "tpf281-" + UUID.randomUUID(), null, null, null, WU);
		String auth = bearer(exchanged(agentKey));
		roundTrip("sessionAddArtifactProgrammatic", 1, marked -> {
			AgentSessionData session = agentSessionService.initialize(org, agent.getUuid(), key.getUuid(),
					"tpf281-" + UUID.randomUUID(), "tpf281 session", null, null, WU);
			return send(PROGRAMMATIC_GRAPHQL, multipart(
					"mutation ($addArtifact: SessionAddArtifactInput!) { sessionAddArtifactProgrammatic(addArtifact: $addArtifact) { uuid } }",
					obj("addArtifact", obj("sessionUuid", session.getUuid().toString(), "artifacts", List.of(bom(marked)))),
					map("variables.addArtifact.artifacts.0.file"), parts(marked, 1)), HttpHeaders.AUTHORIZATION, auth);
		});
	}

	@Test
	void addArtifactManualOnTheLegacyPathAsASignedInUser() throws Exception {
		Fixture f = fixture();
		UserData admin = admin(f.org());
		doReturn(Optional.of(admin)).when(userService).getUserDataByAuth(any());
		roundTrip("addArtifactManual", 1, marked -> {
			Shipped s = shipped(f);
			Csrf csrf = csrf();
			return send(LEGACY_GRAPHQL, multipart(
					"mutation ($artifactInput: CreateArtifactInput, $artifactUuid: ID) { addArtifactManual(artifactInput: $artifactInput, artifactUuid: $artifactUuid) { uuid } }",
					obj("artifactInput", obj("release", s.release().toString(), "artifact", bom(marked))),
					map("variables.artifactInput.artifact.file"), parts(marked, 1)),
					HttpHeaders.AUTHORIZATION, bearer(idpToken), csrf.headerName(), csrf.token(), HttpHeaders.COOKIE, csrf.cookies());
		});
	}
}
