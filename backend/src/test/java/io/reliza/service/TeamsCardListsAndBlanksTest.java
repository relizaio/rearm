/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.service;

import static io.reliza.service.SlackCardTestSupport.event;
import static io.reliza.service.TeamsCardTestSupport.BASE;
import static io.reliza.service.TeamsCardTestSupport.LINKED;
import static io.reliza.service.TeamsCardTestSupport.ORG;
import static io.reliza.service.TeamsCardTestSupport.RELEASE;
import static io.reliza.service.TeamsCardTestSupport.UNLINKED;
import static io.reliza.service.TeamsCardTestSupport.fact;
import static io.reliza.service.TeamsCardTestSupport.facts;
import static io.reliza.service.TeamsCardTestSupport.textBlocks;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.IntFunction;

import org.junit.jupiter.api.Test;

import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.NotificationEventType;
import io.reliza.model.NotificationOutboxEvent;
import io.reliza.model.NotificationSeverity;
import io.reliza.model.ReleaseData.ReleaseLifecycle;
import io.reliza.model.dto.UpdateStatus;
import io.reliza.model.dto.notifications.AffectedComponent;
import io.reliza.model.dto.notifications.AffectedRelease;
import io.reliza.model.dto.notifications.ApprovalRequestEntryRef;
import io.reliza.model.dto.notifications.ApprovalRequestedPayload;
import io.reliza.model.dto.notifications.BomComponentChange;
import io.reliza.model.dto.notifications.InstanceDeploymentChangedPayload;
import io.reliza.model.dto.notifications.InstanceDeploymentItem;
import io.reliza.model.dto.notifications.InstanceRef;
import io.reliza.model.dto.notifications.NewVulnAffectsReleasesPayload;
import io.reliza.model.dto.notifications.ReleaseBomDiffPayload;
import io.reliza.model.dto.notifications.ReleaseRef;
import io.reliza.model.dto.notifications.VexStateChangedPayload;
import io.reliza.model.dto.notifications.VulnerabilityRecordUpdatedPayload;
import io.reliza.model.dto.notifications.VulnerabilityRecordUpdatedPayload.ChangeType;

/**
 * TPF-216 mutation round: the lists of the Teams cards at their caps (nine, ten, eleven and twelve entries: ten are
 * shown, the rest is counted), the blank and the missing optional values, the links of the instance card that need
 * each of their parts, and the fallback with nothing to name the event by.
 */
class TeamsCardListsAndBlanksTest {

	private static final UUID INSTANCE = UUID.fromString("66666666-6666-6666-6666-666666666666");
	private static final UUID COMPONENT = UUID.fromString("77777777-7777-7777-7777-777777777777");
	private static final UUID RELEASE_A = UUID.fromString("88888888-8888-8888-8888-888888888888");
	private static final String ELLIPSIS = "\u2026";

	private static <T> List<T> numbered(int count, IntFunction<T> make) {
		List<T> out = new ArrayList<>();
		for (int i = 1; i <= count; i++) out.add(make.apply(i));
		return out;
	}

	private static ReleaseRef release() {
		return new ReleaseRef(RELEASE, "1.0", UUID.randomUUID(), "app", ComponentType.COMPONENT, UUID.randomUUID(), null, null,
				null, null, null, null, null);
	}

	// ---------- the release list of the vulnerability card ----------

	private static List<List<String>> affectedFacts(int count) {
		List<AffectedRelease> releases = numbered(count, i -> new AffectedRelease(UUID.randomUUID(), "c" + i, "v" + i, "main",
				ReleaseLifecycle.DRAFT, List.of()));
		NewVulnAffectsReleasesPayload p = new NewVulnAffectsReleasesPayload("CVE-1", List.of(), null, null, null, null, null,
				NotificationSeverity.LOW, null, releases);
		return facts(LINKED.format(event(NotificationEventType.NEW_VULN_AFFECTS_RELEASES, p)));
	}

	@Test
	void theVulnerabilityCardShowsTenReleasesAndCountsTheRest() {
		for (int count : List.of(1, 3, 9, 10)) {
			List<List<String>> expected = numbered(count, i -> fact("c" + i, "v" + i + " (DRAFT)"));
			assertEquals(expected, assertDoesNotThrow(() -> affectedFacts(count)), count + " releases");
		}
		List<List<String>> eleven = new ArrayList<>(numbered(10, i -> fact("c" + i, "v" + i + " (DRAFT)")));
		eleven.add(fact(ELLIPSIS + "and", "1 more"));
		assertEquals(eleven, affectedFacts(11));
		List<List<String>> twelve = new ArrayList<>(numbered(10, i -> fact("c" + i, "v" + i + " (DRAFT)")));
		twelve.add(fact(ELLIPSIS + "and", "2 more"));
		assertEquals(twelve, affectedFacts(12));
	}

	// ---------- the BOM lists ----------

	private static Map<String, Object> bomCard(int added, int removed) {
		ReleaseBomDiffPayload p = new ReleaseBomDiffPayload(release(),
				numbered(added, i -> new BomComponentChange("pa" + i, "va" + i)),
				numbered(removed, i -> new BomComponentChange("pr" + i, "vr" + i)));
		return LINKED.format(event(NotificationEventType.RELEASE_BOM_DIFF, p));
	}

	private static List<List<String>> bomFacts(String prefix, int shown, int counted) {
		List<List<String>> out = new ArrayList<>(numbered(shown, i -> fact("p" + prefix + i, "v" + prefix + i)));
		if (counted > 0) out.add(fact(ELLIPSIS + "and", counted + " more"));
		return out;
	}

	@Test
	void theBomDiffShowsTenChangesOfEachListAndCountsTheRest() {
		for (int count : List.of(1, 5, 9, 10)) {
			List<List<String>> expected = new ArrayList<>(bomFacts("a", count, 0));
			expected.addAll(bomFacts("r", count, 0));
			assertEquals(expected, assertDoesNotThrow(() -> facts(bomCard(count, count))), count + " of each");
		}
		List<List<String>> eleven = new ArrayList<>(bomFacts("a", 10, 1));
		eleven.addAll(bomFacts("r", 10, 1));
		assertEquals(eleven, facts(bomCard(11, 11)));
		List<List<String>> twelve = new ArrayList<>(bomFacts("a", 10, 2));
		twelve.addAll(bomFacts("r", 10, 2));
		assertEquals(twelve, facts(bomCard(12, 12)));
		assertEquals(List.of("BOM diff on component", "app 1.0", "Added components"), textBlocks(bomCard(2, 0)),
				"an empty list has no heading");
		assertEquals(List.of("BOM diff on component", "app 1.0", "Removed components"), textBlocks(bomCard(0, 2)));
	}

	// ---------- the approval entries ----------

	private static List<List<String>> approvalFacts(List<ApprovalRequestEntryRef> entries) {
		ApprovalRequestedPayload p = new ApprovalRequestedPayload(release(), UUID.randomUUID(), UUID.randomUUID(), null, null,
				entries, List.of());
		return facts(LINKED.format(event(NotificationEventType.APPROVAL_REQUESTED, p)));
	}

	private static List<ApprovalRequestEntryRef> entries(int count) {
		return numbered(count, i -> new ApprovalRequestEntryRef(UUID.randomUUID(), "e" + i));
	}

	private static String names(int count) {
		List<String> out = new ArrayList<>(numbered(count, i -> "e" + i));
		return String.join(", ", out);
	}

	@Test
	void theApprovalCardNamesTenEntriesAndCountsTheRest() {
		for (int count : List.of(1, 2, 9, 10)) {
			assertEquals(List.of(fact("Approvals", names(count))), assertDoesNotThrow(() -> approvalFacts(entries(count))),
					count + " entries");
		}
		assertEquals(List.of(fact("Approvals", names(10) + " " + ELLIPSIS + "and 1 more")), approvalFacts(entries(11)));
		assertEquals(List.of(fact("Approvals", names(10) + " " + ELLIPSIS + "and 2 more")), approvalFacts(entries(12)));
		assertEquals(List.of(), approvalFacts(List.of()), "no entries, no fact");
		assertEquals(List.of(), approvalFacts(null), "no list, no fact");
	}

	@Test
	void anEntryWithoutAUsableNameIsLeftOut() {
		ApprovalRequestEntryRef blank = new ApprovalRequestEntryRef(UUID.randomUUID(), "");
		ApprovalRequestEntryRef spaces = new ApprovalRequestEntryRef(UUID.randomUUID(), "   ");
		ApprovalRequestEntryRef unnamed = new ApprovalRequestEntryRef(UUID.randomUUID(), null);
		List<ApprovalRequestEntryRef> mixed = new ArrayList<>(Arrays.asList(new ApprovalRequestEntryRef(UUID.randomUUID(), "a"),
				blank, spaces, unnamed, null, new ApprovalRequestEntryRef(UUID.randomUUID(), "b")));
		assertEquals(List.of(fact("Approvals", "a, b")), assertDoesNotThrow(() -> approvalFacts(mixed)));
		assertEquals(List.of(), assertDoesNotThrow(() -> approvalFacts(List.of(blank, spaces, unnamed))),
				"only blank names: no fact, not an empty one");
		assertEquals(List.of(), assertDoesNotThrow(() -> approvalFacts(Arrays.asList((ApprovalRequestEntryRef) null))));
	}

	// ---------- the instance items ----------

	private static List<InstanceDeploymentItem> items(int count) {
		return numbered(count, i -> new InstanceDeploymentItem(ComponentType.COMPONENT, "n" + i, "ns", UpdateStatus.CONVERGED,
				null, null, null, null, null));
	}

	private static InstanceRef instanceRef() {
		return new InstanceRef(INSTANCE, null, "inst", null, null);
	}

	private static List<String> instanceTexts(TeamsAdaptiveCardFormatter f, NotificationOutboxEvent ev) {
		return textBlocks(f.format(ev));
	}

	private static NotificationOutboxEvent instanceEvent(List<InstanceDeploymentItem> items) {
		return event(NotificationEventType.INSTANCE_DEPLOYMENT_CHANGED, new InstanceDeploymentChangedPayload(instanceRef(), 1,
				1, items, List.of("CONVERGED"), NotificationSeverity.LOW));
	}

	private static List<String> itemLines(int count) {
		return numbered(count, i -> "\u2705 Component: n" + i + ". Namespace: ns");
	}

	@Test
	void theInstanceCardShowsTenItemsAndCountsTheRest() {
		for (int count : List.of(1, 5, 9, 10)) {
			List<String> texts = assertDoesNotThrow(() -> instanceTexts(UNLINKED, instanceEvent(items(count))));
			assertEquals(itemLines(count), texts.subList(2, texts.size()), count + " items");
		}
		List<String> eleven = instanceTexts(UNLINKED, instanceEvent(items(11)));
		assertEquals(13, eleven.size());
		assertEquals(itemLines(10), eleven.subList(2, 12));
		assertEquals(ELLIPSIS + "and 1 more", eleven.get(12));
		List<String> twelve = instanceTexts(UNLINKED, instanceEvent(items(12)));
		assertEquals(itemLines(10), twelve.subList(2, 12));
		assertEquals(ELLIPSIS + "and 2 more", twelve.get(12));
	}

	// ---------- the links of an instance item need each of their parts ----------

	private static InstanceDeploymentItem linkedItem(UUID component, UUID release) {
		return new InstanceDeploymentItem(ComponentType.COMPONENT, "nm", "ns", UpdateStatus.CONVERGED, "v1", null, null,
				component, release);
	}

	private static String itemText(TeamsAdaptiveCardFormatter f, UUID org, UUID component, UUID release) {
		NotificationOutboxEvent ev = instanceEvent(List.of(linkedItem(component, release)));
		ev.setOrg(org);
		List<String> texts = instanceTexts(f, ev);
		return texts.get(texts.size() - 1);
	}

	@Test
	void aComponentLinkNeedsTheOrganizationAndTheComponentAndAReleaseLinkNeedsTheRelease() {
		String componentUrl = BASE + "/componentsOfOrg/" + ORG + "/" + COMPONENT;
		String releaseUrl = BASE + "/release/show/" + RELEASE_A;
		String head = "\u2705 Component: ";
		assertEquals(head + "[nm](" + componentUrl + "). Namespace: ns. Version: [v1](" + releaseUrl + ")",
				itemText(LINKED, ORG, COMPONENT, RELEASE_A));
		assertEquals(head + "nm. Namespace: ns. Version: [v1](" + releaseUrl + ")", itemText(LINKED, ORG, null, RELEASE_A),
				"no component uuid: no component link, the release link stays");
		assertEquals(head + "nm. Namespace: ns. Version: [v1](" + releaseUrl + ")", itemText(LINKED, null, COMPONENT, RELEASE_A),
				"no organization: no component link, the release link stays");
		assertEquals(head + "[nm](" + componentUrl + "). Namespace: ns. Version: v1", itemText(LINKED, ORG, COMPONENT, null),
				"no release uuid: no release link, the component link stays");
		assertEquals(head + "nm. Namespace: ns. Version: v1", itemText(UNLINKED, ORG, COMPONENT, RELEASE_A),
				"links off: neither");
	}

	@Test
	void aBlankOrSlashOnlyBaseUriGivesNoLinkAtAll() {
		for (String base : List.of("", " ", "   ", "/", "//")) {
			TeamsAdaptiveCardFormatter f = new TeamsAdaptiveCardFormatter(base, new NotificationLabelProvider());
			assertEquals("\u2705 Component: nm. Namespace: ns. Version: v1", itemText(f, ORG, COMPONENT, RELEASE_A), "[" + base + "]");
		}
	}

	// ---------- blank and missing optional values ----------

	@Test
	void aBlankVulnerabilityIdIsShownAsTypedAndOnlyAMissingOneIsTheUnknownWords() {
		for (String id : List.of("", " ", "   ")) {
			VexStateChangedPayload vex = new VexStateChangedPayload(id, RELEASE, null, null, null);
			assertEquals(List.of("VEX state changed for " + id),
					textBlocks(LINKED.format(event(NotificationEventType.VEX_STATE_CHANGED, vex))), "[" + id + "]");
			VulnerabilityRecordUpdatedPayload rec = new VulnerabilityRecordUpdatedPayload(id, ChangeType.SEVERITY_BUMPED, null,
					null, null, null, false, List.of());
			String change = new NotificationLabelProvider().humanizeChangeType(ChangeType.SEVERITY_BUMPED);
			assertEquals(List.of(id + " " + change),
					textBlocks(LINKED.format(event(NotificationEventType.VULNERABILITY_RECORD_UPDATED, rec))), "[" + id + "]");
			NewVulnAffectsReleasesPayload vuln = new NewVulnAffectsReleasesPayload(id, List.of(), null, null, null, null, null,
					NotificationSeverity.LOW, new AffectedComponent("pkg:x", "n", "1"), List.of());
			assertEquals(List.of("LOW vulnerability " + id, "Affects 0 releases"),
					textBlocks(LINKED.format(event(NotificationEventType.NEW_VULN_AFFECTS_RELEASES, vuln))), "[" + id + "]");
		}
		VexStateChangedPayload none = new VexStateChangedPayload(null, RELEASE, null, null, null);
		assertEquals(List.of("VEX state changed for (unknown CVE)"),
				textBlocks(LINKED.format(event(NotificationEventType.VEX_STATE_CHANGED, none))));
	}

	// ---------- the fallback ----------

	@Test
	void theFallbackWithNeitherAKeyNorAnEventUuidEndsAfterTheDash() {
		NotificationOutboxEvent bare = event(NotificationEventType.NEW_VULN_AFFECTS_RELEASES, Map.of());
		bare.setRecordData(null);
		bare.setUuid(null);
		bare.setDedupKey(null);
		assertEquals(List.of("ReARM notification: NEW_VULN_AFFECTS_RELEASES \u2014 "), textBlocks(LINKED.format(bare)));
		bare.setEventType(null);
		assertEquals(List.of("ReARM notification: (unknown event type) \u2014 "), textBlocks(LINKED.format(bare)));
		bare.setDedupKey("");
		assertEquals(List.of("ReARM notification: (unknown event type) \u2014 "), textBlocks(LINKED.format(bare)),
				"an empty key is the key, not a reason to name the uuid");
	}
}
