/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

import org.dataloader.BatchLoader;
import org.springframework.beans.factory.annotation.Autowired;

import com.netflix.graphql.dgs.DgsDataLoader;

import io.reliza.model.SubmissionVersionData;
import io.reliza.service.SubmissionHook;
import io.reliza.service.SubmissionHook.VersionRef;

/**
 * Per-request batch of Submission.latest (FDAW-349): every head of a list answer gets its latest version from one
 * read, however many heads the page shows. A child of heads the caller already read: it authorizes nothing.
 */
@DgsDataLoader(name = SubmissionLatestDataLoader.NAME)
public class SubmissionLatestDataLoader implements BatchLoader<SubmissionLatestDataLoader.Key, SubmissionVersionData> {

	public static final String NAME = "submissionLatestLoader";

	/** The head's organisation, uuid and latestVersion as the head row holds them. */
	public record Key(UUID org, UUID submission, int version) {}

	@Autowired(required = false)
	private SubmissionHook hook;

	@Override
	public CompletionStage<List<SubmissionVersionData>> load(List<Key> keys) {
		if (null == hook) return CompletableFuture.completedFuture(new ArrayList<>(Collections.nCopies(keys.size(), null)));
		Map<UUID, Set<VersionRef>> refsByOrg = new LinkedHashMap<>();
		for (Key k : keys) {
			refsByOrg.computeIfAbsent(k.org(), o -> new LinkedHashSet<>()).add(new VersionRef(k.submission(), k.version()));
		}
		Map<UUID, Map<VersionRef, SubmissionVersionData>> foundByOrg = new LinkedHashMap<>();
		refsByOrg.forEach((org, refs) -> foundByOrg.put(org, hook.getVersions(org, refs)));
		List<SubmissionVersionData> out = new ArrayList<>(keys.size());
		for (Key k : keys) {
			out.add(foundByOrg.get(k.org()).get(new VersionRef(k.submission(), k.version())));
		}
		return CompletableFuture.completedFuture(out);
	}
}
