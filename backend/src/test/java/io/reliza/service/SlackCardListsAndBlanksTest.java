/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.service;

import static io.reliza.service.SlackCardTestSupport.AT;
import static io.reliza.service.SlackCardTestSupport.BASE;
import static io.reliza.service.SlackCardTestSupport.LINKED;
import static io.reliza.service.SlackCardTestSupport.RELEASE;
import static io.reliza.service.SlackCardTestSupport.UNLINKED;
import static io.reliza.service.SlackCardTestSupport.attachmentBlocks;
import static io.reliza.service.SlackCardTestSupport.blocks;
import static io.reliza.service.SlackCardTestSupport.event;
import static io.reliza.service.SlackCardTestSupport.mrkdwnTexts;
import static io.reliza.service.SlackCardTestSupport.text;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;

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
import io.reliza.model.dto.notifications.ReleaseCreatedPayload;
import io.reliza.model.dto.notifications.ReleaseRef;
import io.reliza.model.dto.notifications.VexStateChangedPayload;
import io.reliza.model.dto.notifications.VulnerabilityRecordUpdatedPayload;
import io.reliza.model.dto.notifications.VulnerabilityRecordUpdatedPayload.ChangeType;

/**
 * TPF-214 mutation round: how the cards join and cut their lists (ten lines and a count of the rest), and what they
 * leave out when an optional value is null, empty or only blanks. The text of every line is exact.
 */
class SlackCardListsAndBlanksTest {

	private static final UUID INSTANCE = UUID.fromString("66666666-6666-6666-6666-666666666666");
	private static final UUID COMPONENT = UUID.fromString("77777777-7777-7777-7777-777777777777");
	private static final UUID SECOND = UUID.fromString("22222222-2222-2222-2222-222222222222");
	private static final String MORE = "\u2026and ";

	private static ReleaseRef release(String branch, String hash, String message, String by) {
		return new ReleaseRef(RELEASE, "1.0", UUID.randomUUID(), "app", ComponentType.COMPONENT, UUID.randomUUID(), branch,
				ReleaseLifecycle.DRAFT, hash, null, message, by, "u@example.com");
	}

	private static List<String> facts(Map<String, Object> out) {
		return mrkdwnTexts(blocks(out));
	}

	// ---------- approval entries ----------

	private static ApprovalRequestedPayload requested(List<ApprovalRequestEntryRef> entries) {
		return new ApprovalRequestedPayload(release("main", null, null, null), UUID.randomUUID(), UUID.randomUUID(), "alice",
				"alice@example.com", entries, List.of());
	}

	private static List<ApprovalRequestEntryRef> entries(int n) {
		List<ApprovalRequestEntryRef> out = new ArrayList<>();
		for (int i = 1; i <= n; i++) out.add(new ApprovalRequestEntryRef(UUID.randomUUID(), "n" + i));
		return out;
	}

	private static String approvals(List<ApprovalRequestEntryRef> entries) {
		return facts(LINKED.format(event(NotificationEventType.APPROVAL_REQUESTED, requested(entries)))).get(0);
	}

	@Test
	void approvalEntriesAreCutAtTenWithTheCountOfTheRest() {
		assertEquals("*Approvals:* n1, n2, n3, n4, n5, n6, n7, n8, n9, n10 " + MORE + "2 more\n*Requested by:* alice\n*Branch:* main",
				approvals(entries(12)));
		assertEquals("*Approvals:* n1, n2, n3, n4, n5, n6, n7, n8, n9, n10 " + MORE + "1 more\n*Requested by:* alice\n*Branch:* main",
				approvals(entries(11)));
		assertEquals("*Approvals:* n1, n2, n3, n4, n5, n6, n7, n8, n9, n10\n*Requested by:* alice\n*Branch:* main",
				approvals(entries(10)), "ten fit: no count");
		assertEquals("*Approvals:* n1, n2, n3, n4, n5, n6, n7, n8, n9\n*Requested by:* alice\n*Branch:* main",
				approvals(entries(9)));
	}

	@Test
	void approvalEntriesWithoutAUsableNameAreSkippedOneByOne() {
		List<ApprovalRequestEntryRef> mixed = Arrays.asList(new ApprovalRequestEntryRef(UUID.randomUUID(), "QA"), null,
				new ApprovalRequestEntryRef(UUID.randomUUID(), "  "), new ApprovalRequestEntryRef(UUID.randomUUID(), null),
				new ApprovalRequestEntryRef(UUID.randomUUID(), "Sec"));
		assertEquals("*Approvals:* QA, Sec\n*Requested by:* alice\n*Branch:* main",
				assertDoesNotThrow(() -> approvals(mixed)), "a null entry is skipped, not read");
	}

	@Test
	void noApprovalLineWhenThereIsNoUsableEntry() {
		String none = "*Requested by:* alice\n*Branch:* main";
		assertEquals(none, approvals(List.of()));
		assertEquals(none, approvals(null));
		assertEquals(none, approvals(Arrays.asList(null, new ApprovalRequestEntryRef(UUID.randomUUID(), " "))));
	}

	// ---------- BOM lists ----------

	private static List<BomComponentChange> changes(int n) {
		List<BomComponentChange> out = new ArrayList<>();
		for (int i = 1; i <= n; i++) out.add(new BomComponentChange("p" + i, "v" + i));
		return out;
	}

	private static String lines(int from, int to) {
		List<String> out = new ArrayList<>();
		for (int i = from; i <= to; i++) out.add("\u2022 p" + i + " : v" + i);
		return String.join("\n", out);
	}

	@Test
	void aBomListHoldsTenLinesAndTheCountOfTheRest() {
		ReleaseBomDiffPayload p = new ReleaseBomDiffPayload(release("main", null, null, null), changes(12), changes(10));
		List<String> texts = facts(LINKED.format(event(NotificationEventType.RELEASE_BOM_DIFF, p)));
		assertEquals(List.of("*Branch:* main", "*Added components:*\n" + lines(1, 10) + "\n" + MORE + "2 more",
				"*Removed components:*\n" + lines(1, 10)), texts);
		ReleaseBomDiffPayload one = new ReleaseBomDiffPayload(release("main", null, null, null), changes(11), null);
		assertEquals(List.of("*Branch:* main", "*Added components:*\n" + lines(1, 10) + "\n" + MORE + "1 more"),
				facts(LINKED.format(event(NotificationEventType.RELEASE_BOM_DIFF, one))));
		ReleaseBomDiffPayload nine = new ReleaseBomDiffPayload(release("main", null, null, null), changes(9), List.of());
		assertEquals(List.of("*Branch:* main", "*Added components:*\n" + lines(1, 9)),
				facts(LINKED.format(event(NotificationEventType.RELEASE_BOM_DIFF, nine))));
	}

	// ---------- release facts ----------

	@Test
	void aReleaseWithBlankBranchCommitAndAuthorShowsOnlyItsLifecycle() {
		Map<String, Object> out = LINKED.format(event(NotificationEventType.RELEASE_CREATED,
				new ReleaseCreatedPayload(release(" ", "  ", "a message", "\t"), false)));
		assertEquals(List.of("*Lifecycle:* DRAFT"), facts(out));
	}

	@Test
	void aBlankCommitMessageLeavesTheBareHashAndAnEmptyBranchOrAuthorLeavesNothing() {
		Map<String, Object> out = LINKED.format(event(NotificationEventType.RELEASE_CREATED,
				new ReleaseCreatedPayload(release("", "abc1234", "   ", "bob"), false)));
		assertEquals(List.of("*Lifecycle:* DRAFT\n*Commit:* abc1234\n*By:* bob"), facts(out));
		Map<String, Object> nulls = LINKED.format(event(NotificationEventType.RELEASE_CREATED,
				new ReleaseCreatedPayload(release(null, "abc1234", null, null), false)));
		assertEquals(List.of("*Lifecycle:* DRAFT\n*Commit:* abc1234"), facts(nulls));
	}

	// ---------- vulnerability cards ----------

	private static AffectedRelease affected(UUID uuid, String name, String version, ReleaseLifecycle lifecycle,
			List<String> envs) {
		return new AffectedRelease(uuid, name, version, "main", lifecycle, envs);
	}

	@Test
	void theReleaseLinesOfANewVulnerabilityAreJoinedAndCutAtTen() {
		List<AffectedRelease> releases = new ArrayList<>();
		releases.add(affected(RELEASE, "app1", "1.0", ReleaseLifecycle.DRAFT, List.of()));
		releases.add(affected(SECOND, "app2", "2.0", ReleaseLifecycle.GENERAL_AVAILABILITY, null));
		for (int i = 3; i <= 12; i++) releases.add(affected(null, "app" + i, "v" + i, ReleaseLifecycle.DRAFT, List.of("prod")));
		NewVulnAffectsReleasesPayload p = new NewVulnAffectsReleasesPayload("CVE-1", List.of(), null, null, null, null, " ",
				NotificationSeverity.LOW, new AffectedComponent("pkg:x", " ", "1"), releases);
		Map<String, Object> out = LINKED.format(event(NotificationEventType.NEW_VULN_AFFECTS_RELEASES, p));
		StringBuilder expected = new StringBuilder("\u2022 *<" + BASE + "/release/show/" + RELEASE + "|app1>* 1.0 (DRAFT)\n")
				.append("\u2022 *<" + BASE + "/release/show/" + SECOND + "|app2>* 2.0 (GENERAL_AVAILABILITY)");
		for (int i = 3; i <= 10; i++) expected.append("\n\u2022 *app" + i + "* v" + i + " (DRAFT) \u2014 deployed: prod");
		expected.append("\n_" + MORE + "2 more_");
		assertEquals(List.of(expected.toString()), facts(out), "no fix, no component: both blank; releases cut at ten");
		assertEquals(":large_yellow_circle: LOW vulnerability CVE-1 affects 12 releases", text(out));
	}

	@Test
	void theFactsOfAVulnerabilityRecordUpdateAreJoinedOnePerLine() {
		VulnerabilityRecordUpdatedPayload p = new VulnerabilityRecordUpdatedPayload("CVE-2", ChangeType.SEVERITY_BUMPED,
				NotificationSeverity.MEDIUM, NotificationSeverity.CRITICAL, 0.1, 0.2, true, List.of());
		Map<String, Object> out = LINKED.format(event(NotificationEventType.VULNERABILITY_RECORD_UPDATED, p));
		assertEquals(List.of("*Severity:* MEDIUM \u2192 CRITICAL\n*EPSS:* 0.1 \u2192 0.2\n:rotating_light: *Now CISA KEV listed*"),
				facts(out));
	}

	@Test
	void aVexCardWithABlankPurlHasNoComponentLine() {
		for (String purl : new String[] { " ", "", null }) {
			Map<String, Object> out = LINKED.format(event(NotificationEventType.VEX_STATE_CHANGED,
					new VexStateChangedPayload("CVE-3", RELEASE, purl, "old", "new")));
			assertEquals(List.of("*State:* `old` \u2192 `new`\n*Release:* " + RELEASE), facts(out), String.valueOf(purl));
		}
	}

	// ---------- instance cards ----------

	private static InstanceDeploymentItem item(String n, UpdateStatus status, String version, String from, String reason) {
		return new InstanceDeploymentItem(ComponentType.COMPONENT, "n" + n, "ns", status, version, from, reason, COMPONENT,
				SECOND);
	}

	private static Map<String, Object> instance(String environment, List<InstanceDeploymentItem> items) {
		InstanceDeploymentChangedPayload p = new InstanceDeploymentChangedPayload(new InstanceRef(INSTANCE, "inst", null,
				environment, null), 1, 2, items, List.of("CONVERGED"), NotificationSeverity.LOW);
		return UNLINKED.format(event(NotificationEventType.INSTANCE_DEPLOYMENT_CHANGED, p));
	}

	private static final String SETTLED = "Settled <!date^" + AT.toEpochSecond() + "^{date_short_pretty} {time}|" + AT.toInstant() + ">";

	@Test
	void anItemShowsOnlyTheVersionReasonAndStatusItHas() {
		List<InstanceDeploymentItem> items = List.of(
				item("1", UpdateStatus.NONE, "2.0", " ", " "),
				item("2", UpdateStatus.CONVERGED, " ", "1.0", "boom"),
				item("3", null, "3.0", "2.9", null),
				item("4", UpdateStatus.REQUESTED, null, null, null));
		List<String> texts = mrkdwnTexts(attachmentBlocks(instance("prod", items)));
		assertEquals(List.of(InstanceDeploymentRenderSupport.summarize(items) + "  |  Env: prod  |  " + SETTLED,
				"- Component: n1. Namespace: ns. Version: 2.0\n"
				+ "- :white_check_mark: Component: n2. Namespace: ns. Reason: boom\n"
				+ "- Component: n3. Namespace: ns. Version: 2.9 -> 3.0\n"
				+ "- Component: n4. Namespace: ns"), texts);
	}

	@Test
	void theMetaLineHasNoEnvironmentWhenThereIsNoneOrOnlyBlanks() {
		List<InstanceDeploymentItem> items = List.of(item("1", UpdateStatus.CONVERGED, "1.0", null, null));
		String summary = InstanceDeploymentRenderSupport.summarize(items);
		for (String env : new String[] { null, "", "  " }) {
			assertEquals(summary + "  |  " + SETTLED, mrkdwnTexts(attachmentBlocks(instance(env, items))).get(0),
					String.valueOf(env));
		}
	}

	@Test
	void anInstanceCardListsTenItemsAndTheCountOfTheRest() {
		List<InstanceDeploymentItem> items = new ArrayList<>();
		for (int i = 1; i <= 12; i++) items.add(item(String.valueOf(i), UpdateStatus.CONVERGED, "1.0", null, null));
		StringBuilder expected = new StringBuilder();
		for (int i = 1; i <= 10; i++) {
			expected.append("- :white_check_mark: Component: n" + i + ". Namespace: ns. Version: 1.0\n");
		}
		expected.append("_" + MORE + "2 more_");
		assertEquals(expected.toString(), mrkdwnTexts(attachmentBlocks(instance("prod", items))).get(1));
		List<InstanceDeploymentItem> eleven = items.subList(0, 11);
		assertEquals(expected.toString().replace("2 more", "1 more"),
				mrkdwnTexts(attachmentBlocks(instance("prod", eleven))).get(1));
		List<InstanceDeploymentItem> ten = items.subList(0, 10);
		assertEquals(expected.substring(0, expected.indexOf("_" + MORE)).trim(),
				mrkdwnTexts(attachmentBlocks(instance("prod", ten))).get(1), "ten fit: no count");
	}

	// ---------- the fallback ----------

	@Test
	void theFallbackNamesTheEventWhenThereIsNoKey() {
		NotificationOutboxEvent e = event(NotificationEventType.NEW_VULN_AFFECTS_RELEASES, Map.of());
		e.setRecordData(null);
		e.setDedupKey(null);
		assertEquals("ReARM notification: NEW_VULN_AFFECTS_RELEASES \u2014 " + e.getUuid(), text(LINKED.format(e)));
		e.setDedupKey("a key");
		assertEquals("ReARM notification: NEW_VULN_AFFECTS_RELEASES \u2014 a key", text(LINKED.format(e)));
	}
}
