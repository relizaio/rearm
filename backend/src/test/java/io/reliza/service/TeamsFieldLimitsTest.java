/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.service;

import static io.reliza.service.SlackCardTestSupport.AT;
import static io.reliza.service.SlackCardTestSupport.event;
import static io.reliza.service.TeamsCardTestSupport.LINKED;
import static io.reliza.service.TeamsCardTestSupport.RELEASE;
import static io.reliza.service.TeamsCardTestSupport.UNLINKED;
import static io.reliza.service.TeamsCardTestSupport.fact;
import static io.reliza.service.TeamsCardTestSupport.facts;
import static io.reliza.service.TeamsCardTestSupport.textBlocks;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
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
import io.reliza.model.dto.notifications.ApprovalResolvedPayload;
import io.reliza.model.dto.notifications.ApprovalResolvedPayload.Resolution;
import io.reliza.model.dto.notifications.BomComponentChange;
import io.reliza.model.dto.notifications.InstanceDeploymentChangedPayload;
import io.reliza.model.dto.notifications.InstanceDeploymentItem;
import io.reliza.model.dto.notifications.InstanceRef;
import io.reliza.model.dto.notifications.NewVulnAffectsReleasesPayload;
import io.reliza.model.dto.notifications.ReleaseBomDiffPayload;
import io.reliza.model.dto.notifications.ReleaseCreatedPayload;
import io.reliza.model.dto.notifications.ReleaseRef;
import io.reliza.model.dto.notifications.ReleaseTeaPublicationPayload;
import io.reliza.model.dto.notifications.VexStateChangedPayload;
import io.reliza.model.dto.notifications.VulnerabilityRecordUpdatedPayload;
import io.reliza.model.dto.notifications.VulnerabilityRecordUpdatedPayload.ChangeType;
import io.reliza.service.TeaPublicationService.TeaExposureState;
import io.reliza.service.TeaPublicationService.TeaPublicationState;

/**
 * TPF-216 mutation round: every member-typed field of every Teams card is a value cut at 300 code points, on both
 * sides of the limit (299, 300, 301 and 302 long, each field its own letter so that a field taken for another shows),
 * and a text made of values is cut once, when each value is made: a joined list, a meta line or an escaped id longer
 * than 300 is shown whole.
 */
class TeamsFieldLimitsTest {

	private static final List<Integer> LENGTHS = List.of(299, 300, 301, 302);
	private static final String LABELS_ESCAPED = "]\\(".repeat(150);

	/** {@code length} copies of the letter. */
	private static String s(char letter, int length) {
		return String.valueOf(letter).repeat(length);
	}

	/** The same, as it must be shown: at most 300. */
	private static String shown(char letter, int length) {
		return s(letter, Math.min(length, CardText.MAX_VALUE));
	}

	private static ReleaseRef release(int n) {
		return new ReleaseRef(RELEASE, s('v', n), UUID.randomUUID(), s('n', n), ComponentType.COMPONENT, UUID.randomUUID(),
				s('b', n), ReleaseLifecycle.DRAFT, s('h', n), null, "m", s('u', n), null);
	}

	private static List<List<String>> releaseFacts(int n) {
		return List.of(fact("Branch", shown('b', n)), fact("Commit", shown('h', n) + " \u2014 m"), fact("By", shown('u', n)));
	}

	private static String releaseTitle(int n) {
		return shown('n', n) + " " + shown('v', n);
	}

	@Test
	void theVulnerabilityCardsCutEveryField() {
		for (int n : LENGTHS) {
			NewVulnAffectsReleasesPayload p = new NewVulnAffectsReleasesPayload(s('a', n), List.of(), null, null, null, null,
					s('f', n), NotificationSeverity.LOW, new AffectedComponent("pkg:x", s('c', n), s('d', n)),
					List.of(new AffectedRelease(RELEASE, s('e', n), s('g', n), "main", ReleaseLifecycle.DRAFT,
							List.of(s('h', n), s('i', n)))));
			Map<String, Object> out = LINKED.format(event(NotificationEventType.NEW_VULN_AFFECTS_RELEASES, p));
			assertEquals(List.of("LOW vulnerability " + shown('a', n), "Affects 1 release"), textBlocks(out), "id of " + n);
			assertEquals(List.of(fact("Fix", shown('f', n)), fact("Component", shown('c', n) + " " + shown('d', n)),
					fact(shown('e', n), shown('g', n) + " (DRAFT) \u2014 deployed: " + shown('h', n) + ", " + shown('i', n))),
					facts(out), "fields of " + n);
			VexStateChangedPayload vex = new VexStateChangedPayload(s('a', n), RELEASE, s('p', n), s('o', n), s('q', n));
			Map<String, Object> vexOut = LINKED.format(event(NotificationEventType.VEX_STATE_CHANGED, vex));
			assertEquals(List.of("VEX state changed for " + shown('a', n)), textBlocks(vexOut));
			assertEquals(List.of(fact("State", shown('o', n) + " \u2192 " + shown('q', n)), fact("Component", shown('p', n)),
					fact("Release", RELEASE.toString())), facts(vexOut), "VEX fields of " + n);
			VulnerabilityRecordUpdatedPayload rec = new VulnerabilityRecordUpdatedPayload(s('a', n), ChangeType.SEVERITY_BUMPED,
					null, null, null, null, false, List.of());
			String change = new NotificationLabelProvider().humanizeChangeType(ChangeType.SEVERITY_BUMPED);
			assertEquals(List.of(shown('a', n) + " " + change),
					textBlocks(LINKED.format(event(NotificationEventType.VULNERABILITY_RECORD_UPDATED, rec))));
		}
	}

	@Test
	void theReleaseCardsCutEveryField() {
		for (int n : LENGTHS) {
			Map<String, Object> created = LINKED.format(event(NotificationEventType.RELEASE_CREATED,
					new ReleaseCreatedPayload(release(n), false)));
			assertEquals(List.of("New component release created", releaseTitle(n)), textBlocks(created), "title of " + n);
			List<List<String>> expected = new ArrayList<>(List.of(fact("Lifecycle", "DRAFT")));
			expected.addAll(releaseFacts(n));
			assertEquals(expected, facts(created), "facts of " + n);
			ReleaseBomDiffPayload bom = new ReleaseBomDiffPayload(release(n), List.of(new BomComponentChange(s('p', n), s('q', n))),
					List.of(new BomComponentChange(s('r', n), s('t', n))));
			List<List<String>> bomExpected = new ArrayList<>(releaseFacts(n));
			bomExpected.add(fact(shown('p', n), shown('q', n)));
			bomExpected.add(fact(shown('r', n), shown('t', n)));
			assertEquals(bomExpected, facts(LINKED.format(event(NotificationEventType.RELEASE_BOM_DIFF, bom))), "BOM of " + n);
			ReleaseTeaPublicationPayload tea = new ReleaseTeaPublicationPayload(release(n), UUID.randomUUID(),
					TeaPublicationState.PUBLISHED, 3, TeaExposureState.PUBLIC, s('w', n), 0);
			List<List<String>> teaExpected = new ArrayList<>(List.of(fact("TEA URL", shown('w', n))));
			teaExpected.addAll(releaseFacts(n));
			assertEquals(teaExpected, facts(LINKED.format(event(NotificationEventType.RELEASE_TEA_PUBLISHED, tea))),
					"TEA url of " + n);
		}
	}

	@Test
	void theApprovalCardsCutEveryField() {
		for (int n : LENGTHS) {
			ApprovalRequestedPayload requested = new ApprovalRequestedPayload(release(n), UUID.randomUUID(), UUID.randomUUID(),
					s('r', n), null, List.of(new ApprovalRequestEntryRef(UUID.randomUUID(), s('x', n)),
							new ApprovalRequestEntryRef(UUID.randomUUID(), s('y', n))), List.of());
			List<List<String>> expected = new ArrayList<>(List.of(fact("Approvals", shown('x', n) + ", " + shown('y', n)),
					fact("Requested by", shown('r', n))));
			expected.addAll(releaseFacts(n));
			assertEquals(expected, facts(LINKED.format(event(NotificationEventType.APPROVAL_REQUESTED, requested))), "requested " + n);
			ApprovalResolvedPayload resolved = new ApprovalResolvedPayload(release(n), UUID.randomUUID(), s('x', n),
					Resolution.APPROVED, UUID.randomUUID(), s('t', n), null, List.of());
			List<List<String>> resolvedExpected = new ArrayList<>(List.of(fact("Approval", shown('x', n)),
					fact("Resolved by", shown('t', n))));
			resolvedExpected.addAll(releaseFacts(n));
			assertEquals(resolvedExpected, facts(LINKED.format(event(NotificationEventType.APPROVAL_RESOLVED, resolved))),
					"resolved " + n);
		}
	}

	@Test
	void theInstanceCardCutsEveryField() {
		for (int n : LENGTHS) {
			InstanceDeploymentItem item = new InstanceDeploymentItem(ComponentType.COMPONENT, s('c', n), s('s', n),
					UpdateStatus.ERROR, s('v', n), s('f', n), s('r', n), null, null);
			InstanceRef ref = new InstanceRef(UUID.randomUUID(), null, s('i', n), s('e', n), null);
			NotificationOutboxEvent ev = event(NotificationEventType.INSTANCE_DEPLOYMENT_FAILED,
					new InstanceDeploymentChangedPayload(ref, 1, 1, List.of(item), List.of("ERROR"), NotificationSeverity.HIGH));
			List<String> texts = textBlocks(UNLINKED.format(ev));
			assertEquals("Deployment error on instance " + shown('i', n), texts.get(0), "name of " + n);
			assertEquals(InstanceDeploymentRenderSupport.summarize(List.of(item)) + "  |  Env: " + shown('e', n)
					+ "  |  Settled " + AT.toInstant(), texts.get(1), "the meta line, whole, of " + n);
			assertEquals("\u274c Component: " + shown('c', n) + ". Namespace: " + shown('s', n) + ". Version: " + shown('f', n)
					+ " -> " + shown('v', n) + ". Reason: " + shown('r', n), texts.get(2), "item of " + n);
		}
	}

	@Test
	void theFallbackCutsItsKey() {
		for (int n : LENGTHS) {
			NotificationOutboxEvent ev = event(NotificationEventType.NEW_VULN_AFFECTS_RELEASES, Map.of());
			ev.setRecordData(null);
			ev.setDedupKey(s('k', n));
			assertEquals(List.of("ReARM notification: NEW_VULN_AFFECTS_RELEASES \u2014 " + shown('k', n)),
					textBlocks(LINKED.format(ev)), "key of " + n);
		}
	}

	// ---------- a text made of values is not made again ----------

	@Test
	void anEscapedIdLongerThan300IsShownWhole() {
		String id = "](".repeat(150);
		VexStateChangedPayload vex = new VexStateChangedPayload(id, RELEASE, null, null, null);
		assertEquals(List.of("VEX state changed for " + LABELS_ESCAPED),
				textBlocks(LINKED.format(event(NotificationEventType.VEX_STATE_CHANGED, vex))));
		NewVulnAffectsReleasesPayload vuln = new NewVulnAffectsReleasesPayload(id, List.of(), null, null, null, null, null,
				NotificationSeverity.LOW, null, List.of());
		assertEquals("LOW vulnerability " + LABELS_ESCAPED,
				textBlocks(LINKED.format(event(NotificationEventType.NEW_VULN_AFFECTS_RELEASES, vuln))).get(0));
	}

	@Test
	void aJoinedListLongerThan300IsShownWhole() {
		List<String> envs = List.of(s('a', 150), s('b', 150), s('c', 150));
		NewVulnAffectsReleasesPayload vuln = new NewVulnAffectsReleasesPayload("CVE-1", List.of(), null, null, null, null, null,
				NotificationSeverity.LOW, null, List.of(new AffectedRelease(RELEASE, "c", "v", "main", ReleaseLifecycle.DRAFT, envs)));
		assertEquals(List.of(fact("c", "v (DRAFT) \u2014 deployed: " + String.join(", ", envs))),
				facts(LINKED.format(event(NotificationEventType.NEW_VULN_AFFECTS_RELEASES, vuln))));
		List<ApprovalRequestEntryRef> entries = new ArrayList<>();
		List<String> names = new ArrayList<>();
		for (char c : "wxyz".toCharArray()) {
			names.add(s(c, 100));
			entries.add(new ApprovalRequestEntryRef(UUID.randomUUID(), s(c, 100)));
		}
		ReleaseRef r = new ReleaseRef(RELEASE, "1", UUID.randomUUID(), "app", ComponentType.COMPONENT, UUID.randomUUID(), null,
				null, null, null, null, null, null);
		ApprovalRequestedPayload requested = new ApprovalRequestedPayload(r, UUID.randomUUID(), UUID.randomUUID(), null, null,
				entries, List.of());
		assertEquals(List.of(fact("Approvals", String.join(", ", names))),
				facts(LINKED.format(event(NotificationEventType.APPROVAL_REQUESTED, requested))));
	}

	@Test
	void theValuesOfAListAreEscapedOnceAndNotCutAgain() {
		List<String> envs = List.of("](".repeat(100), "](".repeat(100));
		NewVulnAffectsReleasesPayload vuln = new NewVulnAffectsReleasesPayload("CVE-1", List.of(), null, null, null, null, null,
				NotificationSeverity.LOW, null, List.of(new AffectedRelease(RELEASE, "c", "v", "main", ReleaseLifecycle.DRAFT, envs)));
		String once = "]\\(".repeat(100);
		assertEquals(List.of(fact("c", "v (DRAFT) \u2014 deployed: " + once + ", " + once)),
				facts(LINKED.format(event(NotificationEventType.NEW_VULN_AFFECTS_RELEASES, vuln))));
	}
}
