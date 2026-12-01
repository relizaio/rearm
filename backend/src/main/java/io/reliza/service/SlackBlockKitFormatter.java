/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.service;

import io.reliza.model.dto.notifications.LicenseSeatEventPayload;
import io.reliza.model.dto.notifications.UpstreamAlertPayload;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import io.reliza.common.Utils;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.NotificationEventType;
import io.reliza.model.dto.notifications.AffectedRelease;
import io.reliza.model.dto.notifications.ApprovalRequestEntryRef;
import io.reliza.model.dto.notifications.ApprovalRequestedPayload;
import io.reliza.model.dto.notifications.ApprovalResolvedPayload;
import io.reliza.model.dto.notifications.BomComponentChange;
import io.reliza.model.dto.notifications.InstanceDeploymentChangedPayload;
import io.reliza.model.dto.notifications.InstanceDeploymentItem;
import io.reliza.model.dto.notifications.InstanceRef;
import io.reliza.model.dto.UpdateStatus;
import io.reliza.model.dto.notifications.NewVulnAffectsReleasesPayload;
import io.reliza.model.dto.notifications.ReleaseBomDiffPayload;
import io.reliza.model.dto.notifications.ReleaseCreatedPayload;
import io.reliza.model.dto.notifications.ReleaseLifecycleChangedPayload;
import io.reliza.model.dto.notifications.ReleaseRef;
import io.reliza.model.dto.notifications.ReleaseTeaPublicationPayload;
import io.reliza.model.dto.notifications.ReleaseSubmissionPayload;
import io.reliza.model.NotificationOutboxEvent;
import io.reliza.model.NotificationSeverity;
import io.reliza.model.dto.notifications.VexStateChangedPayload;
import io.reliza.model.dto.notifications.VulnerabilityRecordUpdatedPayload;
import lombok.extern.slf4j.Slf4j;

/**
 * Renders a {@link NotificationOutboxEvent} into a Slack Block Kit
 * payload suitable for POSTing to an incoming-webhook URL.
 *
 * <p>The output is the structured-blocks form (not the plain-text
 * {@code {"text":"..."}} form the existing {@code IntegrationService}
 * uses) -- Block Kit supports headers, fact lists, and link buttons.
 *
 * <p>Always emits a {@code text} fallback alongside {@code blocks} so
 * Slack mobile + screen readers + push notifications render something
 * useful even when blocks render as a no-op.
 *
 * <p><b>Link-back to ReARM:</b> when {@code relizaprops.baseuri} is
 * configured, per-release lines render as Slack mrkdwn links to the
 * release detail page and an {@code actions} block adds a "View in
 * ReARM" button at the bottom. When the property is empty (e.g. unit
 * tests without a Spring context), links are skipped silently -- the
 * card still renders with the same fact set, just without the deep
 * links.
 *
 * <p><b>Encoding (TPF-214):</b> every block that reads markup takes a
 * {@link SlackText}, never a joined string. A payload value enters it
 * as a value: one line, cut, and entity-encoded in mrkdwn, so no
 * mention or link token typed into a name survives; the header shows
 * the same text unencoded in {@code plain_text}. Every mrkdwn object is
 * {@code verbatim}, and link targets pass {@link CardText#linkTarget}.
 */
@Component
@Slf4j
public class SlackBlockKitFormatter {

    private final String webBaseUri;
    private final NotificationLabelProvider labels;

    // Single-constructor form: Spring 4.3+ auto-injects without @Autowired.
    // Do NOT add a no-arg constructor here -- Spring would pick that one
    // silently and webBaseUri would always be empty, breaking link enrichment.
    // Tests should call `new SlackBlockKitFormatter("", new NotificationLabelProvider())`
    // to construct without a base URI.
    public SlackBlockKitFormatter(@Value("${relizaprops.baseuri:}") String webBaseUri,
            NotificationLabelProvider labels) {
        // Strip trailing slashes so concatenation produces clean URLs.
        this.webBaseUri = StringUtils.defaultString(webBaseUri).replaceAll("/+$", "");
        this.labels = labels;
    }

    /**
     * Build the JSON payload Slack expects. Returns a Map ready to hand
     * to a WebClient {@code .bodyValue(...)} call.
     */
    public Map<String, Object> format(NotificationOutboxEvent event) {
        Map<String, Object> payload = new HashMap<>();
        if (event.getEventType() == null) {
            renderFallback(event, payload);
            return payload;
        }
        switch (event.getEventType()) {
            case NEW_VULN_AFFECTS_RELEASES -> renderNewVulnAffectsReleases(event, payload);
            case VULNERABILITY_RECORD_UPDATED -> renderVulnerabilityRecordUpdated(event, payload);
            case VEX_STATE_CHANGED -> renderVexStateChanged(event, payload);
            case RELEASE_CREATED -> renderReleaseCreated(event, payload);
            case RELEASE_LIFECYCLE_CHANGED -> renderReleaseLifecycleChanged(event, payload);
            case RELEASE_BOM_DIFF -> renderReleaseBomDiff(event, payload);
            case RELEASE_TEA_PUBLISHED, RELEASE_TEA_HIDDEN -> renderReleaseTeaPublication(event, payload);
            case RELEASE_SUBMISSION_CREATED -> renderReleaseSubmission(event, payload);
            case RELEASE_SUBMISSION_WITHDRAWN -> renderReleaseSubmission(event, payload);
            case APPROVAL_REQUESTED -> renderApprovalRequested(event, payload);
            case APPROVAL_RESOLVED -> renderApprovalResolved(event, payload);
            case INSTANCE_DEPLOYMENT_CHANGED, INSTANCE_DEPLOYMENT_FAILED -> renderInstanceDeployment(event, payload);
            case AGENT_BOARD_ALERT, AGENT_TASK_NEEDS_PERSON, AGENT_TASK_RETURNED, AGENT_TASK_QUEUE_AGE, AGENT_SESSION_IDLE_WARNING -> renderAgentBoard(event, payload);
            case LICENSE_SEAT_EVENT -> renderLicenseSeat(event, payload);
            case UPSTREAM_ALERT -> renderUpstreamAlert(event, payload);
        }
        return payload;
    }

    private void renderNewVulnAffectsReleases(NotificationOutboxEvent event, Map<String, Object> out) {
        NewVulnAffectsReleasesPayload p = deserialize(event, NewVulnAffectsReleasesPayload.class);
        if (p == null) { renderFallback(event, out); return; }

        NotificationSeverity severity = p.severity();
        String severityLabel = severity != null ? severity.name() : "UNKNOWN";
        String emoji = severityEmoji(severity);
        int releaseCount = p.affectedReleases() != null ? p.affectedReleases().size() : 0;
        String releaseWord = releaseCount == 1 ? "release" : "releases";

        SlackText headerText = new SlackText().fixed(emoji + " " + severityLabel + " vulnerability ")
                .append(vulnId(p.vulnPrimaryId()))
                .fixed(" affects " + releaseCount + " " + releaseWord);

        List<Map<String, Object>> blocks = new ArrayList<>();
        blocks.add(headerBlock(headerText));

        // Facts section: severity / CVSS / EPSS / KEV / fix version
        List<SlackText> facts = new ArrayList<>();
        if (p.cvssScore() != null) facts.add(new SlackText().fixed("*CVSS:* " + p.cvssScore()));
        if (p.epssScore() != null) facts.add(new SlackText().fixed("*EPSS:* " + p.epssScore()));
        if (Boolean.TRUE.equals(p.kevListed())) facts.add(new SlackText().fixed(":rotating_light: *CISA KEV listed*"));
        if (StringUtils.isNotBlank(p.fixVersion())) facts.add(new SlackText().fixed("*Fix:* ").value(p.fixVersion()));
        if (p.affectedComponent() != null && StringUtils.isNotBlank(p.affectedComponent().name())) {
            facts.add(new SlackText().fixed("*Component:* ").value(p.affectedComponent().name())
                    .fixed(" ").value(p.affectedComponent().version()));
        }
        if (!facts.isEmpty()) {
            blocks.add(sectionBlock(SlackText.join("\n", facts)));
        }

        // Per-release lines, truncated to 10 (Block Kit caps at ~50 blocks anyway)
        if (releaseCount > 0) {
            List<SlackText> releaseLines = new ArrayList<>();
            int cap = Math.min(releaseCount, 10);
            for (int i = 0; i < cap; i++) {
                var r = p.affectedReleases().get(i);
                if (r == null) continue;
                String lifecycle = r.lifecycle() != null ? r.lifecycle().name() : "";
                SlackText line = new SlackText().fixed("\u2022 *").append(componentLabel(r))
                        .fixed("* ").value(r.version())
                        .fixed(" (" + lifecycle + ")");
                if (r.deployedEnvs() != null && !r.deployedEnvs().isEmpty()) {
                    line.fixed(" \u2014 deployed: ").append(valueList(r.deployedEnvs()));
                }
                releaseLines.add(line);
            }
            if (releaseCount > cap) {
                releaseLines.add(new SlackText().fixed("_\u2026and " + (releaseCount - cap) + " more_"));
            }
            blocks.add(sectionBlock(SlackText.join("\n", releaseLines)));
        }

        addViewInReARMAction(blocks, event, p.affectedReleases());

        out.put("text", capText(headerText));
        out.put("blocks", blocks);
    }

    private void renderVulnerabilityRecordUpdated(NotificationOutboxEvent event, Map<String, Object> out) {
        VulnerabilityRecordUpdatedPayload p = deserialize(event, VulnerabilityRecordUpdatedPayload.class);
        if (p == null) { renderFallback(event, out); return; }

        NotificationSeverity severity = p.newSeverity();
        String emoji = severityEmoji(severity);

        SlackText headerText = new SlackText().fixed(emoji + " Vulnerability ")
                .append(vulnId(p.vulnPrimaryId()))
                .fixed(" " + labels.humanizeChangeType(p.changeType()));

        List<Map<String, Object>> blocks = new ArrayList<>();
        blocks.add(headerBlock(headerText));

        List<SlackText> facts = new ArrayList<>();
        if (p.changeType() != null && p.oldSeverity() != null && p.newSeverity() != null
                && !Objects.equals(p.oldSeverity(), p.newSeverity())) {
            facts.add(new SlackText().fixed("*Severity:* " + p.oldSeverity() + " \u2192 " + p.newSeverity()));
        }
        if (p.oldEpssScore() != null && p.newEpssScore() != null
                && !Objects.equals(p.oldEpssScore(), p.newEpssScore())) {
            facts.add(new SlackText().fixed("*EPSS:* " + p.oldEpssScore() + " \u2192 " + p.newEpssScore()));
        }
        if (Boolean.TRUE.equals(p.kevListedNow())) {
            facts.add(new SlackText().fixed(":rotating_light: *Now CISA KEV listed*"));
        }
        if (!facts.isEmpty()) {
            blocks.add(sectionBlock(SlackText.join("\n", facts)));
        }

        addViewInReARMAction(blocks, event, p.affectedReleases());

        out.put("text", capText(headerText));
        out.put("blocks", blocks);
    }

    private void renderVexStateChanged(NotificationOutboxEvent event, Map<String, Object> out) {
        VexStateChangedPayload p = deserialize(event, VexStateChangedPayload.class);
        if (p == null) { renderFallback(event, out); return; }

        SlackText headerText = new SlackText().fixed(":memo: VEX state changed for ")
                .append(vulnId(p.vulnPrimaryId()));

        List<Map<String, Object>> blocks = new ArrayList<>();
        blocks.add(headerBlock(headerText));

        List<SlackText> facts = new ArrayList<>();
        facts.add(new SlackText().fixed("*State:* `").value(p.oldState())
                .fixed("` \u2192 `").value(p.newState()).fixed("`"));
        if (StringUtils.isNotBlank(p.componentPurl())) {
            facts.add(new SlackText().fixed("*Component:* ").value(p.componentPurl()));
        }
        if (p.releaseUuid() != null) {
            facts.add(new SlackText().fixed("*Release:* " + p.releaseUuid()));
        }
        blocks.add(sectionBlock(SlackText.join("\n", facts)));

        // VEX events are scoped to a (vuln x release) pair; if we have the
        // release UUID, link straight to it. Otherwise fall back to the
        // org-wide vuln analysis page.
        if (p.releaseUuid() != null && hasBaseUri()) {
            blocks.add(actionsBlock("View Release in ReARM",
                    webBaseUri + "/release/show/" + p.releaseUuid()));
        } else {
            addViewInReARMAction(blocks, event, List.of());
        }

        out.put("text", capText(headerText));
        out.put("blocks", blocks);
    }

    private void renderReleaseCreated(NotificationOutboxEvent event, Map<String, Object> out) {
        ReleaseCreatedPayload p = deserialize(event, ReleaseCreatedPayload.class);
        if (p == null || p.release() == null) { renderFallback(event, out); return; }
        ReleaseRef r = p.release();

        String noun = labels.componentNoun(r.componentType());
        String verb = p.scheduled() ? "scheduled" : "created";
        SlackText headerText = new SlackText().fixed(":rocket: New " + noun + " release " + verb + ": ")
                .append(releaseTitle(r));

        List<Map<String, Object>> blocks = new ArrayList<>();
        blocks.add(headerBlock(headerText));
        List<SlackText> facts = releaseFacts(r);
        if (r.lifecycle() != null) facts.add(0, new SlackText().fixed("*Lifecycle:* " + r.lifecycle().name()));
        if (!facts.isEmpty()) blocks.add(sectionBlock(SlackText.join("\n", facts)));
        addReleaseAction(blocks, r);

        out.put("text", capText(headerText));
        out.put("blocks", blocks);
    }

    private void renderReleaseLifecycleChanged(NotificationOutboxEvent event, Map<String, Object> out) {
        ReleaseLifecycleChangedPayload p = deserialize(event, ReleaseLifecycleChangedPayload.class);
        if (p == null || p.release() == null) { renderFallback(event, out); return; }
        ReleaseRef r = p.release();

        String noun = labels.componentNoun(r.componentType());
        String verb = labels.humanizeLifecycleVerb(p.newLifecycle());
        SlackText headerText = new SlackText().fixed(":arrows_counterclockwise: " + StringUtils.capitalize(noun)
                + " release " + verb + ": ").append(releaseTitle(r));

        List<Map<String, Object>> blocks = new ArrayList<>();
        blocks.add(headerBlock(headerText));
        List<SlackText> facts = new ArrayList<>();
        if (p.oldLifecycle() != null && p.newLifecycle() != null) {
            facts.add(new SlackText().fixed("*Lifecycle:* " + p.oldLifecycle().name() + " \u2192 " + p.newLifecycle().name()));
        }
        facts.addAll(releaseFacts(r));
        if (!facts.isEmpty()) blocks.add(sectionBlock(SlackText.join("\n", facts)));
        addReleaseAction(blocks, r);

        out.put("text", capText(headerText));
        out.put("blocks", blocks);
    }

    /**
     * Task TEA-35: the TEA case's shape (header, the release facts, the release action) and nothing
     * else. The payload carries no free text (decision E14). The headline is a sentence around the
     * component's name and the release facts carry member-typed names, so both go in as values
     * (TPF-214 D1): one line, cut, and entity-encoded in every mrkdwn object.
     */
    private void renderReleaseSubmission(NotificationOutboxEvent event, Map<String, Object> out) {
        ReleaseSubmissionPayload p = deserialize(event, ReleaseSubmissionPayload.class);
        if (p == null || p.release() == null) { renderFallback(event, out); return; }
        ReleaseRef r = p.release();
        SlackText headerText = new SlackText().fixed(":clipboard: ").value(p.headline(), CardText.MAX_HEADLINE);
        List<Map<String, Object>> blocks = new ArrayList<>();
        blocks.add(headerBlock(headerText));
        List<SlackText> facts = new ArrayList<>(releaseFacts(r));
        if (!facts.isEmpty()) blocks.add(sectionBlock(SlackText.join("\n", facts)));
        addReleaseAction(blocks, r);
        out.put("text", capText(headerText));
        out.put("blocks", blocks);
    }

    private void renderReleaseTeaPublication(NotificationOutboxEvent event, Map<String, Object> out) {
        ReleaseTeaPublicationPayload p = deserialize(event, ReleaseTeaPublicationPayload.class);
        if (p == null || p.release() == null) { renderFallback(event, out); return; }
        ReleaseRef r = p.release();
        SlackText headerText = new SlackText().fixed(":globe_with_meridians: ")
                .value(p.headline(), CardText.MAX_HEADLINE);
        List<Map<String, Object>> blocks = new ArrayList<>();
        blocks.add(headerBlock(headerText));
        List<SlackText> facts = new ArrayList<>();
        if (StringUtils.isNotBlank(p.publicUrl())) facts.add(new SlackText().fixed("*TEA URL:* ").url(p.publicUrl()));
        facts.addAll(releaseFacts(r));
        if (!facts.isEmpty()) blocks.add(sectionBlock(SlackText.join("\n", facts)));
        addReleaseAction(blocks, r);
        out.put("text", capText(headerText));
        out.put("blocks", blocks);
    }

    private void renderReleaseBomDiff(NotificationOutboxEvent event, Map<String, Object> out) {
        ReleaseBomDiffPayload p = deserialize(event, ReleaseBomDiffPayload.class);
        if (p == null || p.release() == null) { renderFallback(event, out); return; }
        ReleaseRef r = p.release();

        String noun = labels.componentNoun(r.componentType());
        SlackText headerText = new SlackText().fixed(":mag: BOM diff on " + noun + ": ").append(releaseTitle(r));

        List<Map<String, Object>> blocks = new ArrayList<>();
        blocks.add(headerBlock(headerText));
        List<SlackText> facts = releaseFacts(r);
        if (!facts.isEmpty()) blocks.add(sectionBlock(SlackText.join("\n", facts)));
        SlackText added = bomList(p.added());
        if (added != null) blocks.add(sectionBlock(new SlackText().fixed("*Added components:*\n").append(added)));
        SlackText removed = bomList(p.removed());
        if (removed != null) blocks.add(sectionBlock(new SlackText().fixed("*Removed components:*\n").append(removed)));
        addReleaseAction(blocks, r);

        out.put("text", capText(headerText));
        out.put("blocks", blocks);
    }

    private void renderApprovalRequested(NotificationOutboxEvent event, Map<String, Object> out) {
        ApprovalRequestedPayload p = deserialize(event, ApprovalRequestedPayload.class);
        if (p == null || p.release() == null) { renderFallback(event, out); return; }
        ReleaseRef r = p.release();

        String noun = labels.componentNoun(r.componentType());
        SlackText headerText = new SlackText().fixed(":bell: Approval requested on " + noun + " release: ")
                .append(releaseTitle(r));

        List<Map<String, Object>> blocks = new ArrayList<>();
        blocks.add(headerBlock(headerText));
        List<SlackText> facts = new ArrayList<>();
        SlackText entryNames = entryNames(p.entries());
        if (entryNames != null) facts.add(new SlackText().fixed("*Approvals:* ").append(entryNames));
        if (StringUtils.isNotBlank(p.requestedByName())) {
            facts.add(new SlackText().fixed("*Requested by:* ").value(p.requestedByName()));
        }
        facts.addAll(releaseFacts(r));
        if (!facts.isEmpty()) blocks.add(sectionBlock(SlackText.join("\n", facts)));
        addReleaseAction(blocks, r);

        out.put("text", capText(headerText));
        out.put("blocks", blocks);
    }

    private void renderApprovalResolved(NotificationOutboxEvent event, Map<String, Object> out) {
        ApprovalResolvedPayload p = deserialize(event, ApprovalResolvedPayload.class);
        if (p == null || p.release() == null) { renderFallback(event, out); return; }
        ReleaseRef r = p.release();

        String noun = labels.componentNoun(r.componentType());
        String verb = labels.humanizeResolution(p.resolution());
        String emoji = p.resolution() == ApprovalResolvedPayload.Resolution.DISAPPROVED
                ? ":x:" : ":white_check_mark:";
        SlackText headerText = new SlackText().fixed(emoji + " Approval " + verb + " on " + noun + " release: ")
                .append(releaseTitle(r));

        List<Map<String, Object>> blocks = new ArrayList<>();
        blocks.add(headerBlock(headerText));
        List<SlackText> facts = new ArrayList<>();
        if (StringUtils.isNotBlank(p.approvalEntryName())) {
            facts.add(new SlackText().fixed("*Approval:* ").value(p.approvalEntryName()));
        }
        if (StringUtils.isNotBlank(p.resolvedByName())) {
            facts.add(new SlackText().fixed("*Resolved by:* ").value(p.resolvedByName()));
        }
        facts.addAll(releaseFacts(r));
        if (!facts.isEmpty()) blocks.add(sectionBlock(SlackText.join("\n", facts)));
        addReleaseAction(blocks, r);

        out.put("text", capText(headerText));
        out.put("blocks", blocks);
    }

    /** A board notification: the headline linked to the task page, the board's own words below it. */
    private void renderLicenseSeat(NotificationOutboxEvent event, Map<String, Object> out) {
        LicenseSeatEventPayload p = LicenseSeatRenderSupport.payload(event);
        if (p == null) { renderFallback(event, out); return; }
        List<Map<String, Object>> blocks = new ArrayList<>();
        blocks.add(sectionBlock(new SlackText().fixed("*" + LicenseSeatRenderSupport.HEADLINE + "*")));
        String body = LicenseSeatRenderSupport.body(p);
        if (StringUtils.isNotBlank(body)) blocks.add(contextBlock(new SlackText().body(body, CardText.MAX_BODY)));
        out.put("text", capText(new SlackText().fixed(LicenseSeatRenderSupport.HEADLINE + ": ")
                .body(body, CardText.MAX_BODY)));
        out.put("blocks", blocks);
    }

    /**
     * An upstream alert (TPF-183 design 3.2, F-6): the fixed headline in a mrkdwn section; the lines, which carry
     * supplier and administrator text, only in {@code plain_text} section blocks, cut per block at a line boundary
     * under 3000 characters; the top-level {@code text}, which Slack reads as mrkdwn, is the headline and the
     * source's name as a value (TPF-214 D9), so its entities are escaped there.
     */
    private void renderUpstreamAlert(NotificationOutboxEvent event, Map<String, Object> out) {
        UpstreamAlertPayload p = UpstreamAlertRenderSupport.payload(event);
        if (p == null) { renderFallback(event, out); return; }
        String headline = UpstreamAlertRenderSupport.headline(p);
        List<Map<String, Object>> blocks = new ArrayList<>();
        blocks.add(sectionBlock(new SlackText().fixed("*" + headline + "*")));
        StringBuilder chunk = new StringBuilder();
        for (String line : UpstreamAlertRenderSupport.plainLines(p)) {
            if (chunk.length() > 0 && chunk.length() + 1 + line.length() >= PLAIN_SECTION_MAX) {
                blocks.add(plainTextSectionBlock(chunk.toString()));
                chunk.setLength(0);
            }
            if (chunk.length() > 0) chunk.append('\n');
            chunk.append(line);
        }
        if (chunk.length() > 0) blocks.add(plainTextSectionBlock(chunk.toString()));
        out.put("text", capText(new SlackText().fixed(headline + ": ")
                .value(UpstreamAlertRenderSupport.sourceName(p), UpstreamAlertRenderSupport.MAX_VALUE_CODE_POINTS)));
        out.put("blocks", blocks);
    }

    /** A section block's text object holds at most 3000 characters; a plain-text block stays below it. */
    static final int PLAIN_SECTION_MAX = 3000;

    /**
     * {@code text} made safe for a Slack mrkdwn context: {@code &}, {@code <} and {@code >} replaced by
     * {@code &amp;}, {@code &lt;} and {@code &gt;}, in that order, so no mention, link or entity of the input
     * survives. Null is the empty string. Its one caller in main code is {@link SlackText}, the builder every
     * value of a card goes through once (TPF-214 D2).
     */
    public static String escapeMrkdwn(String text) {
        if (text == null) return "";
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private void renderAgentBoard(NotificationOutboxEvent event, Map<String, Object> out) {
        io.reliza.model.dto.notifications.AgentBoardEventPayload p = AgentBoardRenderSupport.payload(event);
        if (p == null) { renderFallback(event, out); return; }
        String headline = AgentBoardRenderSupport.headline(event.getEventType(), p);
        String url = AgentBoardRenderSupport.url(webBaseUri, p);
        List<Map<String, Object>> blocks = new ArrayList<>();
        blocks.add(sectionBlock(CardText.linkTarget(url) != null
                ? new SlackText().link(url, headline, CardText.MAX_HEADLINE)
                : new SlackText().fixed("*").value(headline, CardText.MAX_HEADLINE).fixed("*")));
        String body = AgentBoardRenderSupport.body(p);
        if (StringUtils.isNotBlank(body)) blocks.add(contextBlock(new SlackText().body(body, CardText.MAX_BODY)));
        out.put("text", capText(new SlackText().value(headline, CardText.MAX_HEADLINE)));
        out.put("blocks", blocks);
    }

    private void renderInstanceDeployment(NotificationOutboxEvent event, Map<String, Object> out) {
        InstanceDeploymentChangedPayload p = deserialize(event, InstanceDeploymentChangedPayload.class);
        if (p == null) { renderFallback(event, out); return; }

        boolean failed = event.getEventType() == NotificationEventType.INSTANCE_DEPLOYMENT_FAILED;
        InstanceRef instance = p.instance();
        String instanceLabel = instanceLabel(instance);
        String instanceUrl = instanceUrl(event, instance);
        // Instance appears ONCE, linked, on the title line (a section, not a plain
        // header block, so it can carry the link) -- no separate "Instance:" line
        // and no "View instance" button repeating it.
        SlackText linkedInstance = CardText.linkTarget(instanceUrl) != null
                ? new SlackText().link(instanceUrl, instanceLabel)
                : new SlackText().fixed("*").value(instanceLabel).fixed("*");

        // Title is a TOP-LEVEL block (not inside the attachment). With top-level
        // blocks present Slack uses the message `text` only as a notification
        // fallback and does not print it in the body -- so the instance title no
        // longer appears twice (once as `text`, once in the card). Only the
        // details carry the colour bar, so they go in the attachment below.
        Map<String, Object> titleBlock = sectionBlock(new SlackText()
                .fixed(failed ? ":x: *Deployment error* on instance " : ":floppy_disk: *Event for the instance* ")
                .append(linkedInstance));

        List<Map<String, Object>> detail = new ArrayList<>();
        // One compact meta line: summary | environment | settled-at.
        List<SlackText> meta = new ArrayList<>();
        String summary = InstanceDeploymentRenderSupport.summarize(p.items());
        if (StringUtils.isNotBlank(summary)) meta.add(new SlackText().fixed(summary));
        if (instance != null && StringUtils.isNotBlank(instance.environment())) {
            meta.add(new SlackText().fixed("Env: ").value(instance.environment()));
        }
        if (event.getOccurredAt() != null) meta.add(new SlackText().fixed("Settled " + slackDate(event.getOccurredAt())));
        if (!meta.isEmpty()) detail.add(contextBlock(SlackText.join("  |  ", meta)));

        List<InstanceDeploymentItem> items = p.items();
        int itemCount = items != null ? items.size() : 0;
        if (itemCount > 0) {
            List<SlackText> itemLines = new ArrayList<>();
            int cap = Math.min(itemCount, 10);
            for (int i = 0; i < cap; i++) {
                InstanceDeploymentItem item = items.get(i);
                if (item == null) continue;
                SlackText line = new SlackText().fixed("- ");
                String emoji = statusShortcode(item.status());
                if (!emoji.isEmpty()) line.fixed(emoji + " ");
                // The leading emoji is the status; no redundant "Status: X" text.
                // Link the component name (like the legacy format) and the version.
                line.fixed(componentTypeLabel(item.componentType()) + ": ").append(componentNameLink(event, item))
                        .fixed(". Namespace: ").value(item.namespace());
                if (StringUtils.isNotBlank(item.version())) {
                    line.fixed(". Version: ");
                    if (StringUtils.isNotBlank(item.fromVersion())) {
                        line.value(item.fromVersion()).fixed(" -> ");
                    }
                    line.append(versionLink(item));
                }
                if (StringUtils.isNotBlank(item.failureReason())) {
                    line.fixed(". Reason: ").value(item.failureReason());
                }
                itemLines.add(line);
            }
            if (itemCount > cap) {
                itemLines.add(new SlackText().fixed("_\u2026and " + (itemCount - cap) + " more_"));
            }
            detail.add(sectionBlock(SlackText.join("\n", itemLines)));
        }

        // Colour bar via an attachment: green all-converged / red on error / amber churn.
        String color = InstanceDeploymentRenderSupport.colorHex(
                InstanceDeploymentRenderSupport.tone(p.statuses()));
        Map<String, Object> attachment = new HashMap<>();
        attachment.put("color", color);
        attachment.put("blocks", detail);
        // `text` is the notification/accessibility fallback only (hidden from the
        // body because top-level `blocks` are present).
        out.put("text", capText(new SlackText()
                .fixed(failed ? "Deployment error on instance " : "Event for the instance ")
                .value(instanceLabel)));
        out.put("blocks", List.of(titleBlock));
        out.put("attachments", List.of(attachment));
    }

    /**
     * Slack-native date token: renders in the viewer's timezone (e.g. "Aug 21,
     * 2026 at 11:47 AM") instead of a raw ISO string; the pipe fallback shows if
     * a client can't format it.
     */
    private static String slackDate(ZonedDateTime t) {
        return "<!date^" + t.toEpochSecond() + "^{date_short_pretty} {time}|" + t.toInstant() + ">";
    }

    /** Component/project name linked to its ReARM page, or plain when links are off. */
    private SlackText componentNameLink(NotificationOutboxEvent event, InstanceDeploymentItem item) {
        String url = hasBaseUri() && item.componentUuid() != null && event.getOrg() != null
                ? webBaseUri + "/componentsOfOrg/" + event.getOrg() + "/" + item.componentUuid()
                : null;
        return new SlackText().link(url, item.name());
    }

    /** Settled version linked to its release page, or plain when links are off. */
    private SlackText versionLink(InstanceDeploymentItem item) {
        String url = hasBaseUri() && item.releaseUuid() != null
                ? webBaseUri + "/release/show/" + item.releaseUuid()
                : null;
        return new SlackText().link(url, item.version());
    }

    /** Slack-shortcode status indicator; empty for internal (REQUESTED/NONE). */
    private static String statusShortcode(UpdateStatus status) {
        if (status == null) return "";
        return switch (status) {
            case CONVERGED -> ":white_check_mark:";
            case ERROR -> ":x:";
            case IN_PROGRESS -> ":hourglass_flowing_sand:";
            case UNDEPLOYED -> ":arrow_down:";
            case RECOVERED -> ":leftwards_arrow_with_hook:";
            case NEW -> ":new:";
            case REQUESTED, NONE -> "";
        };
    }

    /** A context block of one mrkdwn element: cut by {@link #capMrkdwn} and {@code verbatim} (TPF-214 D4, D7). */
    private Map<String, Object> contextBlock(SlackText text) {
        Map<String, Object> block = new HashMap<>();
        block.put("type", "context");
        block.put("elements", List.of(mrkdwnObject(text)));
        return block;
    }

    /** Deep-link to the instance page, or null when links are disabled / data is missing. */
    private String instanceUrl(NotificationOutboxEvent event, InstanceRef instance) {
        if (!hasBaseUri() || instance == null || instance.uuid() == null || event.getOrg() == null) {
            return null;
        }
        return webBaseUri + "/instancesOfOrg/" + event.getOrg() + "/" + instance.uuid();
    }

    /** Instance display label: uri, then name, then uuid. */
    private static String instanceLabel(InstanceRef instance) {
        if (instance == null) return "(unknown instance)";
        if (StringUtils.isNotBlank(instance.uri())) return instance.uri();
        if (StringUtils.isNotBlank(instance.name())) return instance.name();
        return instance.uuid() != null ? instance.uuid().toString() : "(unknown instance)";
    }

    /**
     * Customer-facing component-type label. Switches on {@link ComponentType}
     * directly (no default) so a future enum value compiles-errors rather than
     * silently mislabelling. PRODUCT reads as "Product", COMPONENT as "Component".
     */
    private static String componentTypeLabel(ComponentType componentType) {
        if (componentType == null) return "Component";
        return switch (componentType) {
            case PRODUCT -> "Product";
            case COMPONENT -> "Component";
            case ANY -> "Component";
        };
    }

    /** Comma-joined approval entry names (capped at 10), one value each; null when none are usable. */
    private static SlackText entryNames(List<ApprovalRequestEntryRef> entries) {
        if (entries == null || entries.isEmpty()) return null;
        List<String> names = new ArrayList<>();
        int cap = Math.min(entries.size(), 10);
        for (int i = 0; i < cap; i++) {
            ApprovalRequestEntryRef e = entries.get(i);
            if (e == null || StringUtils.isBlank(e.approvalEntryName())) continue;
            names.add(e.approvalEntryName());
        }
        if (names.isEmpty()) return null;
        SlackText joined = valueList(names);
        if (entries.size() > cap) joined.fixed(" \u2026and " + (entries.size() - cap) + " more");
        return joined;
    }

    /** Names, one value each, joined by fixed commas. */
    private static SlackText valueList(List<String> names) {
        return SlackText.join(", ", names.stream().map(n -> new SlackText().value(n)).toList());
    }

    /** A vulnerability id as a value; the fixed placeholder when the payload has none. */
    private static SlackText vulnId(String vulnPrimaryId) {
        return vulnPrimaryId == null
                ? new SlackText().fixed("(unknown CVE)")
                : new SlackText().value(vulnPrimaryId);
    }

    /** The release title: the component's name and the version, each a value, a fixed space between. */
    private static SlackText releaseTitle(ReleaseRef r) {
        return new SlackText().value(r.componentName()).fixed(" ").value(r.version());
    }

    /** Branch / commit / author facts shared by all three release cards (lifecycle handled per-card). */
    private List<SlackText> releaseFacts(ReleaseRef r) {
        List<SlackText> facts = new ArrayList<>();
        if (StringUtils.isNotBlank(r.branchName())) {
            facts.add(new SlackText().fixed("*" + StringUtils.capitalize(labels.branchNoun(r.componentType())) + ":* ")
                    .value(r.branchName()));
        }
        if (StringUtils.isNotBlank(r.commitHash())) {
            // The commit link's URL holds the repository URI a member typed: CardText.linkTarget decides whether it
            // may be linked at all (TPF-214 D8); a refused or missing one leaves the bare hash.
            SlackText commit = new SlackText().fixed("*Commit:* ").link(r.commitUri(), r.commitHash());
            if (StringUtils.isNotBlank(r.commitMessage())) {
                commit.fixed(" ").value(r.commitMessage(), CardText.MAX_COMMIT_MESSAGE);
            }
            facts.add(commit);
        }
        if (StringUtils.isNotBlank(r.updatedByName())) facts.add(new SlackText().fixed("*By:* ").value(r.updatedByName()));
        return facts;
    }

    /** Renders up to 10 BOM-change lines; null when the list is empty. */
    private static SlackText bomList(List<BomComponentChange> changes) {
        if (changes == null || changes.isEmpty()) return null;
        List<SlackText> lines = new ArrayList<>();
        int cap = Math.min(changes.size(), 10);
        for (int i = 0; i < cap; i++) {
            BomComponentChange c = changes.get(i);
            if (c == null) continue;
            SlackText line = new SlackText().fixed("\u2022 ").value(c.purl());
            if (StringUtils.isNotBlank(c.version())) line.fixed(" : ").value(c.version());
            lines.add(line);
        }
        if (changes.size() > cap) lines.add(new SlackText().fixed("\u2026and " + (changes.size() - cap) + " more"));
        return SlackText.join("\n", lines);
    }

    private void addReleaseAction(List<Map<String, Object>> blocks, ReleaseRef r) {
        if (hasBaseUri() && r.releaseUuid() != null) {
            blocks.add(actionsBlock("View Release in ReARM", webBaseUri + "/release/show/" + r.releaseUuid()));
        }
    }

    /**
     * Generic fallback. Used when the typed payload can't be deserialized
     * or the event type isn't yet special-cased -- channel worker still
     * delivers something so we have a paper trail.
     */
    private void renderFallback(NotificationOutboxEvent event, Map<String, Object> out) {
        SlackText text = new SlackText().fixed("ReARM notification: "
                + (event.getEventType() != null ? event.getEventType().name() : "(unknown event type)")
                + " \u2014 ").value(StringUtils.defaultString(event.getDedupKey(), event.getUuid().toString()));
        out.put("text", capText(text));
    }

    /** The most characters a Slack text object holds, and the cap on the top-level {@code text}. */
    static final int MRKDWN_MAX = 3000;
    /** The most characters of a header block's text. */
    static final int HEADER_MAX = 150;

    /**
     * Cap the top-level {@code text} fallback, which Slack reads as mrkdwn. Slack rejects payloads
     * over 40,000 chars; we cap well below that as a defensive bound against pathological event
     * input, and never through an entity or a link token ({@link #capMrkdwn}).
     */
    private static String capText(SlackText text) {
        return capMrkdwn(text.mrkdwn(), MRKDWN_MAX);
    }

    /**
     * {@code s} when it is not longer than {@code max} UTF-16 characters; otherwise a prefix of at most {@code max}
     * characters that ends in no half unit (TPF-214 design 3.5). The cut at {@code max} moves back, in this order: off
     * a high surrogate left alone at the end; to before the last {@code <} when no {@code >} follows it in the kept
     * part (after the encoding a literal {@code <} only opens a token ReARM wrote); to before the last {@code &} when
     * it lies in the last four characters and neither {@code ;} nor {@code >} follows it there (a literal {@code &} is
     * inside the URL of a whole link token, or opens an entity).
     */
    static String capMrkdwn(String s, int max) {
        if (s == null || s.length() <= max) return s;
        String kept = CardText.cutChars(s, max);
        int lt = kept.lastIndexOf('<');
        if (lt >= 0 && kept.indexOf('>', lt) < 0) kept = kept.substring(0, lt);
        int amp = kept.lastIndexOf('&');
        if (amp >= 0 && amp >= kept.length() - 4) {
            String tail = kept.substring(amp);
            if (tail.indexOf(';') < 0 && tail.indexOf('>') < 0) kept = kept.substring(0, amp);
        }
        return kept;
    }

    /**
     * A header block: the plain rendering of the text, cut at 150 UTF-16 characters with no half
     * pair at the end (TPF-214 D7), so a long id or a title of emoji does not get the message
     * rejected. Not a code-point cut: 150 code points can be 300 characters.
     */
    private Map<String, Object> headerBlock(SlackText text) {
        Map<String, Object> block = new HashMap<>();
        block.put("type", "header");
        Map<String, Object> textObj = new HashMap<>();
        textObj.put("type", "plain_text");
        textObj.put("text", CardText.cutChars(text.plain(), HEADER_MAX));
        textObj.put("emoji", true);
        block.put("text", textObj);
        return block;
    }

    /**
     * Wraps a release's component name as a Slack mrkdwn link to its
     * release detail page when a base URI is configured. Returns the
     * plain component name otherwise -- link-skipping is silent so
     * unit-test contexts (no Spring DI) still render valid cards.
     */
    private SlackText componentLabel(AffectedRelease r) {
        String url = hasBaseUri() && r.uuid() != null ? webBaseUri + "/release/show/" + r.uuid() : null;
        return new SlackText().link(url, r.component());
    }

    /**
     * Appends a single-button {@code actions} block linking back to the
     * relevant ReARM page. Heuristic: if there's exactly one release with
     * a UUID, link directly to that release; otherwise link to the org's
     * vulnerability analysis page so the user can pivot to any affected
     * release. No-op when {@code relizaprops.baseuri} is empty.
     */
    private void addViewInReARMAction(List<Map<String, Object>> blocks,
                                       NotificationOutboxEvent event,
                                       List<AffectedRelease> releases) {
        if (!hasBaseUri()) return;
        UUID singleRelease = singleReleaseUuid(releases);
        if (singleRelease != null) {
            blocks.add(actionsBlock("View Release in ReARM",
                    webBaseUri + "/release/show/" + singleRelease));
        } else if (event.getOrg() != null) {
            blocks.add(actionsBlock("View in ReARM",
                    webBaseUri + "/vulnerabilityAnalysis/" + event.getOrg()));
        }
    }

    private static UUID singleReleaseUuid(List<AffectedRelease> releases) {
        if (releases == null || releases.size() != 1) return null;
        AffectedRelease only = releases.get(0);
        return only != null ? only.uuid() : null;
    }

    private boolean hasBaseUri() {
        return StringUtils.isNotBlank(webBaseUri);
    }

    private Map<String, Object> actionsBlock(String label, String url) {
        Map<String, Object> block = new HashMap<>();
        block.put("type", "actions");
        Map<String, Object> button = new HashMap<>();
        button.put("type", "button");
        Map<String, Object> textObj = new HashMap<>();
        textObj.put("type", "plain_text");
        // Slack button labels max 75 chars
        textObj.put("text", StringUtils.truncate(label, 75));
        textObj.put("emoji", true);
        button.put("text", textObj);
        button.put("url", url);
        block.put("elements", List.of(button));
        return block;
    }

    /** A section whose text Slack shows as it is: no mrkdwn, no mention, no link. */
    private Map<String, Object> plainTextSectionBlock(String text) {
        Map<String, Object> block = new HashMap<>();
        block.put("type", "section");
        Map<String, Object> textObj = new HashMap<>();
        textObj.put("type", "plain_text");
        textObj.put("text", text);
        textObj.put("emoji", false);
        block.put("text", textObj);
        return block;
    }

    private Map<String, Object> sectionBlock(SlackText text) {
        Map<String, Object> block = new HashMap<>();
        block.put("type", "section");
        block.put("text", mrkdwnObject(text));
        return block;
    }

    /**
     * A mrkdwn text object: the mrkdwn rendering cut by {@link #capMrkdwn} (Slack section and context texts accept
     * max 3000 chars), with {@code verbatim} true so Slack does not turn plain words of a value into links, channel
     * names or mentions (TPF-214 D4); the markup ReARM writes (bold, links, date tokens) still renders.
     */
    private static Map<String, Object> mrkdwnObject(SlackText text) {
        Map<String, Object> textObj = new HashMap<>();
        textObj.put("type", "mrkdwn");
        textObj.put("text", capMrkdwn(text.mrkdwn(), MRKDWN_MAX));
        textObj.put("verbatim", true);
        return textObj;
    }

    /**
     * Switches on the {@link NotificationSeverity} enum directly so a
     * future rename of an enum value compiles-errors instead of
     * silently falling through to the info-emoji default. Convention
     * from coding_principles.md section 1.
     */
    private String severityEmoji(NotificationSeverity severity) {
        if (severity == null) return ":information_source:";
        return switch (severity) {
            case CRITICAL -> ":rotating_light:";
            case HIGH -> ":warning:";
            case MEDIUM -> ":large_orange_diamond:";
            case LOW -> ":large_yellow_circle:";
            case INFO, NONE -> ":information_source:";
        };
    }

    private <T> T deserialize(NotificationOutboxEvent event, Class<T> klass) {
        if (event.getRecordData() == null) return null;
        try {
            return Utils.OM.convertValue(event.getRecordData(), klass);
        } catch (Exception e) {
            log.warn("Slack formatter failed to deserialize {} payload for event {}: {}",
                    klass.getSimpleName(), event.getUuid(), e.getMessage());
            return null;
        }
    }
}
