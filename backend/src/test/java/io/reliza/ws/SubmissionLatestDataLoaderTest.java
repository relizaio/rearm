/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.model.SubmissionVersionData;
import io.reliza.service.SubmissionHook;
import io.reliza.service.SubmissionHook.VersionRef;

/** FDAW-349 4.2: the DataLoader contract of Submission.latest (order, duplicates, nulls, one read per org). */
class SubmissionLatestDataLoaderTest {

	static final UUID ORG_A = UUID.randomUUID();
	static final UUID ORG_B = UUID.randomUUID();
	static final UUID H1 = UUID.randomUUID();
	static final UUID H2 = UUID.randomUUID();
	static final UUID H3 = UUID.randomUUID();
	static final UUID H4 = UUID.randomUUID();

	SubmissionHook hook;
	SubmissionLatestDataLoader loader;
	final SubmissionVersionData v12 = new SubmissionVersionData();
	final SubmissionVersionData v21 = new SubmissionVersionData();
	final SubmissionVersionData v41 = new SubmissionVersionData();

	@BeforeEach
	void setUp() {
		hook = mock(SubmissionHook.class);
		loader = new SubmissionLatestDataLoader();
		ReflectionTestUtils.setField(loader, "hook", hook);
		Map<VersionRef, SubmissionVersionData> ofA = Map.of(new VersionRef(H1, 2), v12, new VersionRef(H2, 1), v21);
		Map<VersionRef, SubmissionVersionData> ofB = Map.of(new VersionRef(H4, 1), v41);
		when(hook.getVersions(eq(ORG_A), any())).thenAnswer(i -> answer(ofA, i.getArgument(1)));
		when(hook.getVersions(eq(ORG_B), any())).thenAnswer(i -> answer(ofB, i.getArgument(1)));
	}

	static Map<VersionRef, SubmissionVersionData> answer(Map<VersionRef, SubmissionVersionData> stored,
			Collection<VersionRef> refs) {
		Map<VersionRef, SubmissionVersionData> out = new LinkedHashMap<>();
		for (VersionRef r : refs) if (stored.containsKey(r)) out.put(r, stored.get(r));
		return out;
	}

	List<SubmissionVersionData> load(SubmissionLatestDataLoader.Key... keys) throws Exception {
		return loader.load(Arrays.asList(keys)).toCompletableFuture().get();
	}

	@SuppressWarnings({ "unchecked", "rawtypes" })
	@Test
	void oneReadForTheBatchAnswersInKeyOrderWithDuplicatesAndNulls() throws Exception {
		SubmissionLatestDataLoader.Key k1 = new SubmissionLatestDataLoader.Key(ORG_A, H1, 2);
		SubmissionLatestDataLoader.Key k2 = new SubmissionLatestDataLoader.Key(ORG_A, H2, 1);
		SubmissionLatestDataLoader.Key k3 = new SubmissionLatestDataLoader.Key(ORG_A, H3, 1);
		List<SubmissionVersionData> out = load(k1, k2, k1, k3);
		assertEquals(4, out.size());
		assertSame(v12, out.get(0));
		assertSame(v21, out.get(1));
		assertSame(v12, out.get(2));
		assertEquals(null, out.get(3));
		ArgumentCaptor<Collection> refs = ArgumentCaptor.forClass(Collection.class);
		verify(hook, times(1)).getVersions(eq(ORG_A), refs.capture());
		assertEquals(List.of(new VersionRef(H1, 2), new VersionRef(H2, 1), new VersionRef(H3, 1)),
				new ArrayList<>(refs.getValue()));
		verify(hook, never()).getVersion(any(), any(), anyInt());
	}

	@SuppressWarnings({ "unchecked", "rawtypes" })
	@Test
	void keysOfTwoOrganisationsReadOncePerOrganisationWithOnlyTheirOwnRefs() throws Exception {
		SubmissionLatestDataLoader.Key a1 = new SubmissionLatestDataLoader.Key(ORG_A, H1, 2);
		SubmissionLatestDataLoader.Key b4 = new SubmissionLatestDataLoader.Key(ORG_B, H4, 1);
		SubmissionLatestDataLoader.Key a2 = new SubmissionLatestDataLoader.Key(ORG_A, H2, 1);
		SubmissionLatestDataLoader.Key bOfA = new SubmissionLatestDataLoader.Key(ORG_B, H1, 2);
		List<SubmissionVersionData> out = load(a1, b4, a2, bOfA);
		assertSame(v12, out.get(0));
		assertSame(v41, out.get(1));
		assertSame(v21, out.get(2));
		assertEquals(null, out.get(3), "org A's head under org B finds nothing");
		ArgumentCaptor<Collection> ofA = ArgumentCaptor.forClass(Collection.class);
		ArgumentCaptor<Collection> ofB = ArgumentCaptor.forClass(Collection.class);
		verify(hook, times(1)).getVersions(eq(ORG_A), ofA.capture());
		verify(hook, times(1)).getVersions(eq(ORG_B), ofB.capture());
		assertEquals(Set.of(new VersionRef(H1, 2), new VersionRef(H2, 1)), Set.copyOf(ofA.getValue()));
		assertEquals(Set.of(new VersionRef(H4, 1), new VersionRef(H1, 2)), Set.copyOf(ofB.getValue()));
		verify(hook, never()).getVersion(any(), any(), anyInt());
	}

	@Test
	void withoutAHookEveryKeyAnswersNullAndNothingIsRead() throws Exception {
		SubmissionHook unused = hook;
		ReflectionTestUtils.setField(loader, "hook", null);
		List<SubmissionVersionData> out = load(new SubmissionLatestDataLoader.Key(ORG_A, H1, 2),
				new SubmissionLatestDataLoader.Key(ORG_B, H4, 1), new SubmissionLatestDataLoader.Key(ORG_A, H1, 2));
		assertEquals(Arrays.asList(null, null, null), out);
		Mockito.verifyNoInteractions(unused);
	}
}
