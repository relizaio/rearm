/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;

import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.springframework.core.io.Resource;

import io.reliza.common.Utils;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.dto.ArtifactUploadResponseDto;
import io.reliza.model.dto.OASResponseDto;
import reactor.core.publisher.Mono;

/**
 * The artifact store of a context test of ingested documents (TPF-182 child 4): the push of a spied
 * {@link ArtifactService} keeps the bytes it is given by their SHA-256 and records what the store received (tag, file
 * name, digest), and the pull of a spied {@link SharedArtifactService} answers the bytes kept under a digest. Both
 * methods are package-private, so the stubs live in this package.
 */
public final class IngestedArtifactSpies {

	/** One push the store received: the tag (object key), the resource's file name, the SHA-256 of the bytes and the digest the caller declared. */
	public record Push(String tag, String fileName, String sha256, int size, String declaredSha256) {}

	private IngestedArtifactSpies() {}

	/** Every push is kept in {@code kept} by SHA-256 and recorded in {@code pushes}; it answers that digest. */
	public static void registryKeeps(ArtifactService spy, Map<String, byte[]> kept, List<Push> pushes) {
		doAnswer(inv -> {
			Resource r = inv.getArgument(0);
			String tag = inv.getArgument(1);
			byte[] bytes = r.getContentAsByteArray();
			String sha = Utils.bytesToHexSha256(bytes);
			kept.put(sha, bytes);
			pushes.add(new Push(tag, r.getFilename(), sha, bytes.length, inv.getArgument(2)));
			ArtifactUploadResponseDto oci = new ArtifactUploadResponseDto();
			oci.setDigest("sha256:" + sha);
			oci.setSize(Integer.toString(bytes.length));
			OASResponseDto push = new OASResponseDto();
			push.setOciResponse(oci);
			push.setOciRepositoryName("downloadable-artifacts-test");
			return push;
		}).when(spy).uploadFileToConfiguredOci(any(Resource.class), anyString(), any());
	}

	/** Every push fails, as an unreachable store. */
	public static void registryFails(ArtifactService spy) {
		doAnswer(inv -> {
			throw new IllegalStateException("the store is down");
		}).when(spy).uploadFileToConfiguredOci(any(Resource.class), anyString(), any());
	}

	/** Every push is answered with what {@code answer} makes (null, or a response a store could give). */
	public static void registryAnswers(ArtifactService spy, Supplier<OASResponseDto> answer) {
		doAnswer(inv -> answer.get()).when(spy).uploadFileToConfiguredOci(any(Resource.class), anyString(), any());
	}

	/** The pull of a stored blob answers the bytes kept under its digest, or fails as a missing blob. */
	public static void registryServes(SharedArtifactService spy, Map<String, byte[]> kept) {
		doAnswer(inv -> {
			String digest = inv.getArgument(1);
			byte[] bytes = kept.get(digest);
			if (null == bytes) return Mono.error(new RelizaException("no blob " + digest));
			return Mono.just(bytes);
		}).when(spy).pullOciBlob(anyString(), anyString());
	}
}
