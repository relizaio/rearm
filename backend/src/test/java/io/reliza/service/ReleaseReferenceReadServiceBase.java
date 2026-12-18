/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.common.Utils;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.ComponentData;
import io.reliza.model.ReleaseReference;
import io.reliza.model.ReleaseReferenceData;
import io.reliza.model.ReleaseReferenceStatus;
import io.reliza.model.ReleaseReferenceType;
import io.reliza.model.dto.ReleaseReferenceView;
import io.reliza.repositories.ReleaseReferenceRepository;
import io.reliza.repositories.ReleaseRepository.BranchReleaseMark;
import io.reliza.repositories.ReleaseRepository.ReleaseMark;
import io.reliza.repositories.ReleaseRepository;

/**
 * The rig of the release reference read service tests (TPF-306, design 3.7; mutation round): the three repositories
 * and the component service as recorded fakes around a real {@code ReleaseReferenceService}, with the components,
 * release marks and scan answers the test puts in the stores.
 */
abstract class ReleaseReferenceReadServiceBase {
	static final UUID ORG = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
	static final UUID SRC = UUID.fromString("00000000-0000-0000-0000-0000000000b1");
	static final UUID TGT = UUID.fromString("00000000-0000-0000-0000-0000000000b2");
	static final UUID HIDDEN = UUID.fromString("00000000-0000-0000-0000-0000000000b3");
	static final UUID TGT2 = UUID.fromString("00000000-0000-0000-0000-0000000000b4");
	static final UUID SRC_REL = UUID.fromString("00000000-0000-0000-0000-0000000000c1");
	static final UUID TGT_REL = UUID.fromString("00000000-0000-0000-0000-0000000000c2");
	static final String RANGE = "vers:semver/>=1.0.0";

	final ReleaseReferenceRepository repository = mock(ReleaseReferenceRepository.class);
	final ReleaseRepository releaseRepository = mock(ReleaseRepository.class);
	final GetComponentService components = mock(GetComponentService.class);
	final ReleaseReferenceService service = new ReleaseReferenceService();
	/** Every call that reaches a repository or the component service, as one line. */
	final List<String> calls = new ArrayList<>();
	final List<Collection<UUID>> componentReads = new ArrayList<>();
	final Map<UUID, ComponentData> componentStore = new HashMap<>();
	final Map<UUID, BranchReleaseMark> markStore = new HashMap<>();
	final Map<String, List<ReleaseMark>> scanStore = new HashMap<>();
	List<ReleaseReference> found = List.of();

	record Mark(UUID uuid, String org, String component, String version, String lifecycle, Instant createdDate,
			String branch, String lineOrder) implements BranchReleaseMark {
		Mark(UUID uuid, String org, String component, String version, String lifecycle, Instant createdDate) {
			this(uuid, org, component, version, lifecycle, createdDate, null, null);
		}
		@Override public String getBranch() { return branch; }
		@Override public String getLineOrder() { return lineOrder; }
		@Override public UUID getUuid() { return uuid; }
		@Override public String getOrg() { return org; }
		@Override public String getComponent() { return component; }
		@Override public String getVersion() { return version; }
		@Override public String getLifecycle() { return lifecycle; }
		@Override public Instant getCreatedDate() { return createdDate; }
	}

	static String texts(String[] a) {
		return new TreeSet<>(Arrays.asList(a)).toString();
	}

	@BeforeEach
	void wire() {
		ReflectionTestUtils.setField(service, "repository", repository);
		ReflectionTestUtils.setField(service, "releaseRepository", releaseRepository);
		ReflectionTestUtils.setField(service, "getComponentService", components);
		when(repository.findBySource(anyString(), anyString(), anyString(), anyInt())).thenAnswer(i -> {
			calls.add("findBySource " + i.getArgument(0) + " " + i.getArgument(1) + " " + i.getArgument(2) + " "
					+ i.getArgument(3));
			return found;
		});
		when(repository.findBySourceAmongTargets(anyString(), anyString(), anyString(), any(), anyInt())).thenAnswer(i -> {
			calls.add("findBySourceAmongTargets " + i.getArgument(0) + " " + i.getArgument(1) + " " + i.getArgument(2)
					+ " " + texts(i.getArgument(3)) + " " + i.getArgument(4));
			return found;
		});
		when(repository.findLivePinsOfTarget(anyString(), anyString(), anyString(), anyInt())).thenAnswer(i -> {
			calls.add("findLivePinsOfTarget " + i.getArgument(0) + " " + i.getArgument(1) + " " + i.getArgument(2) + " "
					+ i.getArgument(3));
			return found;
		});
		when(repository.findLiveRangesOfTargetComponent(anyString(), anyString(), anyString(), anyInt()))
				.thenAnswer(i -> {
					calls.add("findLiveRangesOfTargetComponent " + i.getArgument(0) + " " + i.getArgument(1) + " "
							+ i.getArgument(2) + " " + i.getArgument(3));
					return found;
				});
		when(repository.findLiveOfTargetComponent(anyString(), anyString(), anyString(), anyInt(), anyInt()))
				.thenAnswer(i -> {
					calls.add("findLiveOfTargetComponent " + i.getArgument(0) + " " + i.getArgument(1) + " "
							+ i.getArgument(2) + " " + i.getArgument(3) + " " + i.getArgument(4));
					return found;
				});
		when(repository.findLiveOfTargetComponentAmongSources(anyString(), anyString(), anyString(), any(), anyInt(),
				anyInt())).thenAnswer(i -> {
					calls.add("findLiveOfTargetComponentAmongSources " + i.getArgument(0) + " " + i.getArgument(1) + " "
							+ i.getArgument(2) + " " + texts(i.getArgument(3)) + " " + i.getArgument(4) + " "
							+ i.getArgument(5));
					return found;
				});
		when(components.getListOfComponentData(any())).thenAnswer(i -> {
			Collection<UUID> asked = i.getArgument(0);
			componentReads.add(new ArrayList<>(asked));
			calls.add("components");
			return asked.stream().map(componentStore::get).filter(c -> null != c).toList();
		});
		when(releaseRepository.findReleaseMarks(anyString())).thenAnswer(i -> {
			calls.add("marks");
			return Arrays.stream(((String) i.getArgument(0)).split(",")).map(UUID::fromString).map(markStore::get)
					.filter(m -> null != m).toList();
		});
		when(releaseRepository.findReleaseMarksOfComponent(anyString(), anyInt())).thenAnswer(i -> {
			calls.add("scan " + i.getArgument(0) + " " + i.getArgument(1));
			return scanStore.getOrDefault(i.getArgument(0), List.of());
		});
		component(SRC, "semver");
		component(TGT, "semver");
		component(HIDDEN, "semver");
		component(TGT2, "semver");
		mark(SRC_REL, SRC, "1.0.0");
		mark(TGT_REL, TGT, "1.5.0");
	}

	ComponentData component(UUID uuid, String versionSchema) {
		ComponentData c = new ComponentData();
		c.setUuid(uuid);
		c.setOrg(ORG);
		c.setName("c-" + uuid.toString().substring(31));
		c.setType(ComponentType.COMPONENT);
		c.setVersionSchema(versionSchema);
		componentStore.put(uuid, c);
		return c;
	}

	BranchReleaseMark mark(UUID uuid, UUID component, String version) {
		Mark m = new Mark(uuid, ORG.toString(), component.toString(), version, "ASSEMBLED", Instant.parse("2026-01-01T00:00:00Z"));
		markStore.put(uuid, m);
		return m;
	}

	ReleaseReference link(UUID sourceComponent, UUID targetComponent, UUID targetRelease, String range) {
		ReleaseReferenceData d = new ReleaseReferenceData();
		d.setOrg(ORG);
		d.setType(ReleaseReferenceType.DESCRIBES);
		d.setStatus(ReleaseReferenceStatus.ACTIVE);
		d.setSourceRelease(SRC_REL);
		d.setSourceComponent(sourceComponent);
		d.setTargetComponent(targetComponent);
		d.setTargetRelease(targetRelease);
		d.setTargetRange(range);
		ReleaseReference row = new ReleaseReference();
		row.setRecordData(Utils.dataToRecord(d));
		return row;
	}

	static ComponentReadFilter only(UUID... readable) {
		return ComponentReadFilter.of(Set.of(readable));
	}

	static List<UUID> ids(List<ReleaseReferenceView> views) {
		return views.stream().map(ReleaseReferenceView::uuid).toList();
	}


	List<ReleaseMark> releases(UUID component, int n) {
		List<ReleaseMark> out = new ArrayList<>();
		for (int i = 0; i < n; i++) {
			out.add(new Mark(UUID.randomUUID(), ORG.toString(), component.toString(), "1." + (n - i) + ".0", "ASSEMBLED",
					Instant.parse("2026-01-01T00:00:00Z")));
		}
		return out;
	}


	List<ReleaseReference> rows(int n) {
		List<ReleaseReference> out = new ArrayList<>();
		for (int i = 0; i < n; i++) out.add(link(HIDDEN, TGT, TGT_REL, null));
		return out;
	}

}
