/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.github.packageurl.MalformedPackageURLException;
import com.github.packageurl.PackageURL;

import io.reliza.model.ArtifactSbomComponent;
import io.reliza.model.JustifiedUnknownReason;
import io.reliza.model.LevelOfSupport;
import io.reliza.model.OverlayRuleStatus;
import io.reliza.model.SbomOverlayRule;
import io.reliza.model.SupportBulkAct;
import io.reliza.model.SupportBulkSelector;
import io.reliza.model.SupportGapBasis;
import io.reliza.model.SupportGapBulkActRef;
import io.reliza.model.SupportGapFact;
import io.reliza.model.SupportGapFactSummary;
import io.reliza.model.SupportGapFilter;
import io.reliza.model.SupportGapGroup;
import io.reliza.model.SupportGapGroupKind;
import io.reliza.model.SupportGapNamespaceForm;
import io.reliza.model.SupportGapRuleRef;
import io.reliza.model.SupportGapRuleState;
import io.reliza.model.SupportGaps;
import io.reliza.model.SupportMilestoneType;
import io.reliza.model.SupportParty;
import io.reliza.model.SupportSource;
import io.reliza.model.SupportState;
import io.reliza.model.UserData;
import io.reliza.repositories.SbomOverlayRuleRepository;
import io.reliza.repositories.SupportBulkActRepository;
import io.reliza.repositories.SupportGapRepository;
import io.reliza.repositories.SupportGapRepository.GapGroupRow;

/**
 * The gap editor's read (FDAW-22 3.3): per fact, the total, the filled count by source (each rule and version,
 * each bulk act, entered one by one, stated) and the missing count by purl type and namespace, capped for long
 * tails. Every number is a count of {@link SupportGapRepository#GAP_ROWS}, the body the page filter reads too.
 * Read-only: no lock, no write.
 */
@Service
public class SupportGapService {

	public static final int SOURCES_MAX = 200;
	public static final int TYPES_MAX = 50;
	public static final int NAMESPACES_MAX = 100;

	@Autowired private SbomComponentService sbomComponentService;
	@Autowired private SupportGapRepository supportGapRepository;
	@Autowired private SbomOverlayRuleRepository ruleRepository;
	@Autowired private SupportBulkActRepository bulkActRepository;
	@Autowired private UserService userService;

	/** The three facts of the release's non-root components, PRODUCT unwind included (3.3 item 1). */
	@Transactional(readOnly = true)
	public SupportGaps summarise(UUID orgUuid, UUID releaseUuid) {
		Set<UUID> ids = new LinkedHashSet<>();
		for (ArtifactSbomComponent r : sbomComponentService.resolveReleaseArtifactComponents(releaseUuid)) {
			ids.add(r.getSbomComponentUuid());
		}
		if (ids.isEmpty()) return emptyGaps(releaseUuid);
		List<SupportGapFactSummary> facts = new ArrayList<>();
		String joined = SbomComponentService.joinUuids(ids);
		Map<SupportGapFact, List<Group>> groups = new LinkedHashMap<>();
		for (SupportGapFact f : SupportGapFact.values()) {
			groups.put(f, supportGapRepository.groupsOf(orgUuid.toString(), joined, f.name(),
					names(LevelOfSupport.values()), names(SupportParty.values()), names(SupportState.values()),
					names(SupportSource.values()), names(SupportMilestoneType.values()))
					.stream().map(Group::of).toList());
		}
		Map<UUID, SbomOverlayRule> rules = rulesOf(orgUuid, groups);
		Map<UUID, SupportBulkAct> acts = actsOf(orgUuid, groups);
		Map<UUID, String> names = new HashMap<>();
		for (SupportGapFact f : SupportGapFact.values()) {
			facts.add(summary(f, groups.get(f), rules, acts, names));
		}
		return new SupportGaps(releaseUuid, facts);
	}

	/** The arguments of the gap page's two statements: the filter's members, as the SQL compares them. */
	public record PageArgs(String fact, String kind, String rule, String ruleVersion, String bulkAct, String basis,
			String reason, String form, String type, String namespaceKey) {
		public static PageArgs of(SupportGapFilter f) {
			return new PageArgs(f.fact().name(), f.kind().name(), str(f.rule()), str(f.ruleVersion()), str(f.bulkAct()),
					str(f.basis()), str(f.reason()), str(f.namespaceForm()), f.type(), f.namespaceKey());
		}

		private static String str(Object o) {
			return null == o ? null : o.toString();
		}
	}

	/** One row of the aggregate, typed. */
	record Group(SupportGapGroupKind kind, UUID rule, Integer ruleVersion, UUID bulkAct, SupportGapBasis basis,
			JustifiedUnknownReason reason, String type, String namespaceKey, int count) {
		static Group of(GapGroupRow r) {
			SupportGapGroupKind kind;
			try {
				kind = SupportGapGroupKind.valueOf(r.getKind());
			} catch (RuntimeException e) {
				throw new IllegalStateException("support gaps: a group of unknown kind " + r.getKind());
			}
			return new Group(kind, uuidOrNull(r.getRuleUuid()), intOrNull(r.getRuleVersion()),
					uuidOrNull(r.getBulkAct()),
					null == r.getBasis() ? null : SupportGapBasis.valueOf(r.getBasis()),
					reasonOrNull(r.getReason()), r.getPurlType(), r.getNamespaceKey(), Math.toIntExact(r.getCnt()));
		}
	}

	private SupportGapFactSummary summary(SupportGapFact fact, List<Group> groups, Map<UUID, SbomOverlayRule> rules,
			Map<UUID, SupportBulkAct> acts, Map<UUID, String> names) {
		int total = 0;
		int filled = 0;
		int missingDev = 0;
		int withdrawn = 0;
		int missingTyped = 0;
		List<SupportGapGroup> sources = new ArrayList<>();
		Map<SupportGapBasis, Integer> withdrawnByBasis = new LinkedHashMap<>();
		Map<String, Integer> byType = new LinkedHashMap<>();
		List<Group> namespaced = new ArrayList<>();
		for (Group g : groups) {
			total += g.count();
			switch (g.kind()) {
				case RULE, BULK, MANUAL, STATED -> {
					filled += g.count();
					sources.add(sourceGroup(g, rules, acts, names));
				}
				case WITHDRAWN -> {
					if (SupportGapFact.END_OF_SUPPORT != fact) {
						throw new IllegalStateException("support gaps: a WITHDRAWN group of " + fact);
					}
					withdrawn += g.count();
					withdrawnByBasis.merge(g.basis(), g.count(), Integer::sum);
				}
				case MISSING_DEV -> missingDev += g.count();
				case MISSING -> {
					missingTyped += g.count();
					byType.merge(g.type(), g.count(), Integer::sum);
					if (null != g.type()) namespaced.add(g);
				}
			}
		}
		int missing = missingDev + missingTyped;

		sources.sort(SOURCE_ORDER);
		List<SupportGapGroup> typeEntries = byType.entrySet().stream()
				.map(e -> new SupportGapGroup(SupportGapGroupKind.MISSING, e.getValue(), null, null, null, null,
						SupportGapNamespaceForm.TYPE, e.getKey(), null, null))
				.sorted(Comparator.comparing((SupportGapGroup g) -> null == g.type())
						.thenComparing(SupportGapGroup::count, Comparator.reverseOrder())
						.thenComparing(SupportGapGroup::type, Comparator.nullsLast(Comparator.naturalOrder())))
				.toList();
		List<SupportGapGroup> nsEntries = namespaced.stream()
				.map(g -> new SupportGapGroup(SupportGapGroupKind.MISSING, g.count(), null, null, null, null,
						null == g.namespaceKey() ? SupportGapNamespaceForm.NO_NAMESPACE : SupportGapNamespaceForm.NAMESPACE,
						g.type(), decodedNamespace(g.type(), g.namespaceKey()), g.namespaceKey()))
				.sorted(Comparator.comparing(SupportGapGroup::count, Comparator.reverseOrder())
						.thenComparing(SupportGapGroup::type)
						.thenComparing(SupportGapGroup::namespaceKey, Comparator.nullsFirst(Comparator.naturalOrder())))
				.toList();
		List<SupportGapGroup> withdrawnGroups = withdrawnByBasis.entrySet().stream()
				.sorted(Map.Entry.comparingByKey(Comparator.nullsLast(Comparator.naturalOrder())))
				.map(e -> new SupportGapGroup(SupportGapGroupKind.WITHDRAWN, e.getValue(), null, null, e.getKey(), null,
						null, null, null, null))
				.toList();

		// The invariants of 3.3 item 3, before any cap: a mismatch is a bug in the CASE, and a wrong number is
		// never served.
		int sourceSum = sources.stream().mapToInt(SupportGapGroup::count).sum();
		int typeSum = typeEntries.stream().mapToInt(SupportGapGroup::count).sum();
		int nsSum = nsEntries.stream().mapToInt(SupportGapGroup::count).sum();
		int untyped = byType.getOrDefault(null, 0);
		if (filled != sourceSum || missing != missingDev + typeSum || total != filled + missing + withdrawn
				|| typeSum != nsSum + untyped
				|| (SupportGapFact.END_OF_SUPPORT != fact && withdrawn != 0)) {
			throw new IllegalStateException("support gaps: the counts of " + fact + " do not add up");
		}

		List<SupportGapGroup> shownSources = cap(sources, SOURCES_MAX);
		List<SupportGapGroup> shownTypes = cap(typeEntries, TYPES_MAX);
		List<SupportGapGroup> shownNs = cap(nsEntries, NAMESPACES_MAX);
		return new SupportGapFactSummary(fact, total, filled, missing, missingDev, withdrawn,
				shownSources, sources.size() > SOURCES_MAX, rest(sources, SOURCES_MAX),
				withdrawnGroups,
				shownTypes, typeEntries.size() > TYPES_MAX,
				shownNs, nsEntries.size() > NAMESPACES_MAX, rest(nsEntries, NAMESPACES_MAX),
				Math.max(0, nsEntries.size() - NAMESPACES_MAX));
	}

	/** count descending, then kind, then rule name or bulk date, then the members, so the order is total. */
	static final Comparator<SupportGapGroup> SOURCE_ORDER = Comparator
			.comparing(SupportGapGroup::count, Comparator.reverseOrder())
			.thenComparing(SupportGapGroup::kind)
			.thenComparing(g -> null == g.rule() ? null : g.rule().name(), Comparator.nullsLast(Comparator.naturalOrder()))
			.thenComparing(g -> null == g.bulkAct() ? null : g.bulkAct().assertedDate(),
					Comparator.nullsLast(Comparator.naturalOrder()))
			.thenComparing(g -> null == g.rule() ? null : g.rule().uuid(), Comparator.nullsLast(Comparator.naturalOrder()))
			.thenComparing(g -> null == g.rule() ? 0 : g.rule().version())
			.thenComparing(g -> null == g.bulkAct() ? null : g.bulkAct().uuid(),
					Comparator.nullsLast(Comparator.naturalOrder()))
			.thenComparing(SupportGapGroup::basis, Comparator.nullsLast(Comparator.naturalOrder()))
			.thenComparing(SupportGapGroup::reason, Comparator.nullsLast(Comparator.naturalOrder()));

	private SupportGapGroup sourceGroup(Group g, Map<UUID, SbomOverlayRule> rules, Map<UUID, SupportBulkAct> acts,
			Map<UUID, String> names) {
		SupportGapRuleRef rule = null;
		if (SupportGapGroupKind.RULE == g.kind() && null != g.rule()) {
			int version = null == g.ruleVersion() ? 0 : g.ruleVersion();
			SbomOverlayRule r = rules.get(g.rule());
			rule = new SupportGapRuleRef(g.rule(), null == r ? null : r.getName(), version, stateOf(r, version),
					null == r ? null : r.getVersion());
		}
		SupportGapBulkActRef act = null;
		if (SupportGapGroupKind.BULK == g.kind() && null != g.bulkAct()) {
			SupportBulkAct a = acts.get(g.bulkAct());
			if (null != a) act = actRef(a, names);
		}
		return new SupportGapGroup(g.kind(), g.count(), rule, act, g.basis(), g.reason(), null, null, null, null);
	}

	/** The rule's state now against the version the group's rows were written at (3.3 item 5). */
	static SupportGapRuleState stateOf(SbomOverlayRule r, int rowVersion) {
		if (null == r || OverlayRuleStatus.DISABLED == r.getStatus()) return SupportGapRuleState.DISABLED;
		if (rowVersion < r.getVersion()) {
			return r.getAppliedVersion() < r.getVersion() ? SupportGapRuleState.APPLYING
					: SupportGapRuleState.OLDER_VERSION;
		}
		return SupportGapRuleState.CURRENT;
	}

	private SupportGapBulkActRef actRef(SupportBulkAct a, Map<UUID, String> names) {
		Map<String, Object> sel = null == a.getSelector() ? Map.of() : a.getSelector();
		String form = null == sel.get("form") ? SupportBulkSelector.EXPLICIT_RECEIPT_FORM : sel.get("form").toString();
		boolean explicit = SupportBulkSelector.EXPLICIT_RECEIPT_FORM.equals(form);
		String type = explicit || null == sel.get("type") ? null : sel.get("type").toString();
		String namespace = explicit || null == sel.get("namespace") ? null
				: decodedNamespace(type, sel.get("namespace").toString());
		String asserter = null == a.getAssertedBy() ? null
				: names.computeIfAbsent(a.getAssertedBy(),
						u -> userService.getUserData(u).map(UserData::getName).orElse(null));
		return new SupportGapBulkActRef(a.getUuid(), a.getKind(), form, type, namespace, asserter,
				utcInstantOf(a.getAssertedDate()));
	}

	private Map<UUID, SbomOverlayRule> rulesOf(UUID org, Map<SupportGapFact, List<Group>> groups) {
		Set<UUID> ids = idsOf(groups, SupportGapGroupKind.RULE, Group::rule);
		if (ids.isEmpty()) return Map.of();
		return ruleRepository.findByOrgAndUuidIn(org, ids).stream()
				.collect(Collectors.toMap(SbomOverlayRule::getUuid, Function.identity()));
	}

	private Map<UUID, SupportBulkAct> actsOf(UUID org, Map<SupportGapFact, List<Group>> groups) {
		Set<UUID> ids = idsOf(groups, SupportGapGroupKind.BULK, Group::bulkAct);
		if (ids.isEmpty()) return Map.of();
		return bulkActRepository.findByOrgAndUuidIn(org, ids).stream()
				.collect(Collectors.toMap(SupportBulkAct::getUuid, Function.identity()));
	}

	private static Set<UUID> idsOf(Map<SupportGapFact, List<Group>> groups, SupportGapGroupKind kind,
			Function<Group, UUID> id) {
		return groups.values().stream().flatMap(List::stream).filter(g -> kind == g.kind()).map(id)
				.filter(Objects::nonNull).collect(Collectors.toCollection(LinkedHashSet::new));
	}

	/**
	 * The decoded display form of a stored namespace ({@code %40babel} to {@code @babel}), as the purl parser
	 * reads it; the stored spelling when it does not parse. The filter takes the stored spelling back.
	 */
	static String decodedNamespace(String type, String namespaceKey) {
		if (null == namespaceKey) return null;
		try {
			return new PackageURL(("pkg:" + type + "/" + namespaceKey + "/x").replace("+", "%2B")).getNamespace();
		} catch (MalformedPackageURLException | RuntimeException e) {
			return namespaceKey;
		}
	}

	/** Every fact with zeros and empty lists: a release with no components (3.3 item 1). */
	public static SupportGaps emptyGaps(UUID releaseUuid) {
		return new SupportGaps(releaseUuid, Arrays.stream(SupportGapFact.values()).map(SupportGapService::empty).toList());
	}

	private static SupportGapFactSummary empty(SupportGapFact f) {
		return new SupportGapFactSummary(f, 0, 0, 0, 0, 0, List.of(), false, 0, List.of(), List.of(), false, List.of(),
				false, 0, 0);
	}

	private static <T> List<T> cap(List<T> all, int max) {
		return all.size() > max ? List.copyOf(all.subList(0, max)) : List.copyOf(all);
	}

	private static int rest(List<SupportGapGroup> all, int max) {
		return all.size() > max ? all.subList(max, all.size()).stream().mapToInt(SupportGapGroup::count).sum() : 0;
	}

	private static List<String> names(Enum<?>[] values) {
		return Arrays.stream(values).map(Enum::name).toList();
	}

	private static String utcInstantOf(ZonedDateTime zdt) {
		return null == zdt ? null : zdt.toInstant().truncatedTo(ChronoUnit.SECONDS).toString();
	}

	private static UUID uuidOrNull(String s) {
		try {
			return null == s ? null : UUID.fromString(s);
		} catch (IllegalArgumentException e) {
			return null;
		}
	}

	private static Integer intOrNull(String s) {
		try {
			return null == s ? null : Integer.valueOf(s);
		} catch (NumberFormatException e) {
			return null;
		}
	}

	private static JustifiedUnknownReason reasonOrNull(String s) {
		try {
			return null == s ? null : JustifiedUnknownReason.valueOf(s);
		} catch (IllegalArgumentException e) {
			return null;
		}
	}
}
