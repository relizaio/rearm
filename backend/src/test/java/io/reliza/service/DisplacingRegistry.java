/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.commons.lang3.StringUtils;
import org.springframework.core.io.Resource;
import org.springframework.web.reactive.function.client.WebClientResponseException;

import io.reliza.common.Utils;
import io.reliza.model.dto.ArtifactUploadResponseDto;
import io.reliza.model.dto.OASResponseDto;
import reactor.core.publisher.Mono;

/**
 * FDAW-79 design section 4: a registry model with zot {@code v2.1.18}'s tag rule, for a spied
 * {@link ArtifactService} and {@link SharedArtifactService}. A tag pushed with another digest drops
 * the earlier digest from that repository's live set (zot's {@code CheckIfIndexNeedsUpdate}); the
 * same digest changes nothing; tags and live digests are per repository. The manifest digest is a
 * function of tag and content, as the storage service's is. A pull of a digest that is not live in
 * the repository answers 404, as the storage service does for the registry's not-found.
 */
final class DisplacingRegistry {

	static final String FIRST_REPOSITORY = "downloadable-artifacts-test";
	private static final Pattern CONTENT_TAG = Pattern.compile("^(.+)-[0-9a-f]{64}$");

	/** One push the rig saw: the repository, the tag as the product gave it, its inputDigest and the manifest digest. */
	record Push(String repository, String tag, String inputDigest, String digest) {}

	/** repository -> tag -> manifest digest. */
	private final Map<String, Map<String, String>> tags = new HashMap<>();
	/** repository -> manifest digests in its index. */
	private final Map<String, Set<String>> live = new HashMap<>();
	/** manifest digest -> the bytes. */
	private final Map<String, byte[]> blobs = new HashMap<>();
	private final Map<String, Throwable> failures = new HashMap<>();
	private final Map<String, byte[]> corrupted = new HashMap<>();
	private final List<Push> pushes = new ArrayList<>();
	private String current = FIRST_REPOSITORY;
	private boolean legacyTags;
	private boolean storeThenFail;

	static String sha(byte[] bytes) {
		return Utils.bytesToHexSha256(bytes);
	}

	/** The repository the next pushes go to. */
	synchronized DisplacingRegistry repository(String name) {
		this.current = name;
		return this;
	}

	/** On: a push whose tag is {@code <uuid>-<64 hex>} is filed under {@code <uuid>} alone, as the code before FDAW-79 tagged. */
	synchronized DisplacingRegistry legacyTags(boolean on) {
		this.legacyTags = on;
		return this;
	}

	/** The next push stores (re-pointing included), then throws: the registry has the bytes, the product never hears. */
	synchronized DisplacingRegistry storeThenFail() {
		this.storeThenFail = true;
		return this;
	}

	synchronized void drop(String digest) {
		live.values().forEach(s -> s.remove(digest));
	}

	synchronized void fail(String digest, Throwable error) {
		failures.put(digest, error);
	}

	synchronized void corrupt(String digest) {
		corrupted.put(digest, ("corrupted " + digest).getBytes(StandardCharsets.UTF_8));
	}

	synchronized void heal(String digest) {
		failures.remove(digest);
		corrupted.remove(digest);
	}

	synchronized List<Push> pushes() {
		return List.copyOf(pushes);
	}

	synchronized boolean isLive(String repository, String digest) {
		return live.getOrDefault(repository, Set.of()).contains(digest);
	}

	OASResponseDto push(Resource file, String tag, String inputDigest) throws Exception {
		byte[] bytes = file.getContentAsByteArray();
		String fileSha = sha(bytes);
		synchronized (this) {
			if (StringUtils.isNotEmpty(inputDigest) && !inputDigest.equals(fileSha)) {
				throw new RuntimeException("inputDigest " + inputDigest + " does not match the bytes received");
			}
			String filed = tag;
			if (legacyTags) {
				Matcher m = CONTENT_TAG.matcher(tag);
				if (m.matches()) filed = m.group(1);
			}
			String fullTag = filed.startsWith("rearm") ? filed : "rearm-" + filed;
			String digest = sha((fullTag + "\n" + fileSha).getBytes(StandardCharsets.UTF_8));
			Map<String, String> repoTags = tags.computeIfAbsent(current, r -> new HashMap<>());
			Set<String> repoLive = live.computeIfAbsent(current, r -> new HashSet<>());
			String before = repoTags.get(fullTag);
			if (null != before && !before.equals(digest)) repoLive.remove(before);
			repoTags.put(fullTag, digest);
			repoLive.add(digest);
			blobs.put(digest, bytes);
			pushes.add(new Push(current, tag, inputDigest, digest));
			if (storeThenFail) {
				storeThenFail = false;
				throw new RuntimeException("the registry stored the push and the answer was lost");
			}
			ArtifactUploadResponseDto oci = new ArtifactUploadResponseDto();
			oci.setDigest("sha256:" + digest);
			oci.setMediaType("application/octet-stream");
			oci.setSize(String.valueOf(bytes.length));
			OASResponseDto r = new OASResponseDto();
			r.setOciResponse(oci);
			r.setFileSHA256Digest(fileSha);
			r.setOriginalSize((long) bytes.length);
			r.setOciRepositoryName(current);
			return r;
		}
	}

	Mono<byte[]> pull(String repository, String digest) {
		String repo = repository.substring(repository.lastIndexOf('/') + 1);
		synchronized (this) {
			Throwable failure = failures.get(digest);
			if (null != failure) return Mono.error(failure);
			if (!live.getOrDefault(repo, Set.of()).contains(digest)) {
				return Mono.error(WebClientResponseException.create(404, "Not Found", null, null, null));
			}
			byte[] c = corrupted.get(digest);
			return Mono.just(null != c ? c : blobs.get(digest));
		}
	}

	/** Stubs the push and the pull of the spied beans with this rig and puts the real raw download back. */
	DisplacingRegistry install(ArtifactService artifactSpy, SharedArtifactService sharedSpy) throws Exception {
		doAnswer(inv -> push(inv.getArgument(0), inv.getArgument(1), inv.getArgument(2)))
				.when(artifactSpy).uploadFileToConfiguredOci(any(), anyString(), any());
		doAnswer(inv -> pull(inv.getArgument(0), inv.getArgument(1))).when(sharedSpy).pullOciBlob(anyString(), anyString());
		doCallRealMethod().when(sharedSpy).downloadRawArtifact(any());
		return this;
	}
}
