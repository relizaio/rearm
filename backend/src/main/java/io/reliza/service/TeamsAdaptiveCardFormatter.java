/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.service;

import io.reliza.model.dto.notifications.LicenseSeatEventPayload;
import io.reliza.model.dto.notifications.UpstreamAlertPayload;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import io.reliza.common.Utils;
import io.reliza.model.ComponentData.ComponentType;
import io.reliza.model.NotificationEventType;
import io.reliza.model.dto.notifications.AffectedRelease;
import io.reliza.model.dto.notifications.AgentBoardEventPayload;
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
 * Renders a {@link NotificationOutboxEvent} into the JSON envelope that
 * MS Teams expects from a Power Automate Workflows webhook (the modern
 * replacement for the deprecated O365 connector path):
 *
 * <pre>
 * {
 *   "type": "message",
 *   "attachments": [{
 *     "contentType": "application/vnd.microsoft.card.adaptive",
 *     "content": { ...AdaptiveCard v1.5... }
 *   }]
 * }
 * </pre>
 *
 * <p>Card shape uses TextBlock + FactSet for the body (rendered with
 * native Teams styling) and Action.OpenUrl for link-backs. Per Teams
 * mobile + web client constraints, ReARM writes no bold or italic
 * markdown in TextBlocks (Teams renders `**bold**` literally in some
 * mobile clients) -- emphasis comes from `weight` and `color` attributes.
 * The one markdown ReARM writes is a link on the instance card.
 *
 * <p><b>Link-back to ReARM:</b> when {@code relizaprops.baseuri} is
 * configured, per-release facts render as Action.OpenUrl entries and a
 * "View in ReARM" action is appended at the bottom. When the property
 * is empty (unit-test contexts without Spring DI), actions are skipped
 * silently -- the card still renders with the full fact set.
 *
 * <p><b>Encoding (TPF-214):</b> TextBlock text, fact titles and fact
 * values read markdown, so every one of them takes a {@link TeamsText},
 * never a joined string. A payload value enters it as a value: one line,
 * cut, and passed through {@link #escapeMarkdown}, so no link typed into
 * a name survives; link targets pass {@link CardText#linkTarget}. The
 * upstream alert's lines stay TextRuns ({@link #richLine}), which read
 * no markdown.
 */
@Component
@Slf4j
public class TeamsAdaptiveCardFormatter {

    private final String webBaseUri;
    private final NotificationLabelProvider labels;

    public TeamsAdaptiveCardFormatter(@Value("${relizaprops.baseuri:}") String webBaseUri,
            NotificationLabelProvider labels) {
        this.webBaseUri = StringUtils.defaultString(webBaseUri).replaceAll("/+$", "");
        this.labels = labels;
    }

    /**
     * Build the JSON payload Teams Workflows expects. Returns a Map
     * ready to hand to a WebClient {@code .bodyValue(...)} call.
     */
    public Map<String, Object> format(NotificationOutboxEvent event) {
        Map<String, Object> card = buildCardForEvent(event);
        Map<String, Object> attachment = new HashMap<>();
        attachment.put("contentType", "application/vnd.microsoft.card.adaptive");
        attachment.put("contentUrl", null);
        attachment.put("content", card);
        Map<String, Object> envelope = new HashMap<>();
        envelope.put("type", "message");
        envelope.put("attachments", List.of(attachment));
        return envelope;
    }

    private Map<String, Object> buildCardForEvent(NotificationOutboxEvent event) {
        if (event.getEventType() == null) return fallbackCard(event);
        return switch (event.getEventType()) {
            case NEW_VULN_AFFECTS_RELEASES -> renderNewVulnAffectsReleases(event);
            case VULNERABILITY_RECORD_UPDATED -> renderVulnerabilityRecordUpdated(event);
            case VEX_STATE_CHANGED -> renderVexStateChanged(event);
            case RELEASE_CREATED -> renderReleaseCreated(event);
            case RELEASE_LIFECYCLE_CHANGED -> renderReleaseLifecycleChanged(event);
            case RELEASE_BOM_DIFF -> renderReleaseBomDiff(event);
            case RELEASE_TEA_PUBLISHED, RELEASE_TEA_HIDDEN -> renderReleaseTeaPublication(event);
            case RELEASE_SUBMISSION_CREATED -> renderReleaseSubmission(event);
            case RELEASE_SUBMISSION_WITHDRAWN -> renderReleaseSubmission(event);
            case APPROVAL_REQUESTED -> renderApprovalRequested(event);
            case APPROVAL_RESOLVED -> renderApprovalResolved(event);
            case INSTANCE_DEPLOYMENT_CHANGED, INSTANCE_DEPLOYMENT_FAILED -> renderInstanceDeployment(event);
            case AGENT_BOARD_ALERT, AGENT_TASK_NEEDS_PERSON, AGENT_TASK_RETURNED, AGENT_TASK_QUEUE_AGE, AGENT_SESSION_IDLE_WARNING -> renderAgentBoard(event);
            case LICENSE_SEAT_EVENT -> renderLicenseSeat(event);
            case UPSTREAM_ALERT -> renderUpstreamAlert(event);
        };
    }

    private Map<String, Object> renderNewVulnAffectsReleases(NotificationOutboxEvent event) {
        NewVulnAffectsReleasesPayload p = deserialize(event, NewVulnAffectsReleasesPayload.class);
        if (p == null) return fallbackCard(event);

        NotificationSeverity severity = p.severity();
        String severityLabel = severity != null ? severity.name() : "UNKNOWN";
        int releaseCount = p.affectedReleases() != null ? p.affectedReleases().size() : 0;
        String releaseWord = releaseCount == 1 ? "release" : "releases";

        List<Map<String, Object>> body = new ArrayList<>();
        body.add(textBlock(words(severityLabel + " vulnerability ").append(vulnId(p.vulnPrimaryId())),
                "Large", "Bolder", severityColor(severity)));
        body.add(textBlock(words("Affects " + releaseCount + " " + releaseWord), "Medium", "Default", "Default"));

        List<Map<String, String>> facts = new ArrayList<>();
        if (p.cvssScore() != null) facts.add(fact(words("CVSS"), words(String.valueOf(p.cvssScore()))));
        if (p.epssScore() != null) facts.add(fact(words("EPSS"), words(String.valueOf(p.epssScore()))));
        if (Boolean.TRUE.equals(p.kevListed())) facts.add(fact(words("CISA KEV"), words("Listed")));
        if (StringUtils.isNotBlank(p.fixVersion())) facts.add(fact(words("Fix"), new TeamsText().value(p.fixVersion())));
        if (p.affectedComponent() != null && StringUtils.isNotBlank(p.affectedComponent().name())) {
            facts.add(fact(words("Component"), new TeamsText().value(p.affectedComponent().name())
                    .fixed(" ").value(p.affectedComponent().version())));
        }
        if (!facts.isEmpty()) body.add(factSet(facts));

        // Per-release fact list, truncated to 10 (mirrors Slack/Email formatters).
        if (releaseCount > 0) {
            List<Map<String, String>> releaseFacts = new ArrayList<>();
            int cap = Math.min(releaseCount, 10);
            for (int i = 0; i < cap; i++) {
                AffectedRelease r = p.affectedReleases().get(i);
                if (r == null) continue;
                String lifecycle = r.lifecycle() != null ? r.lifecycle().name() : "";
                TeamsText value = new TeamsText().value(r.version()).fixed(" (" + lifecycle + ")");
                if (r.deployedEnvs() != null && !r.deployedEnvs().isEmpty()) {
                    value.fixed(" \u2014 deployed: ").append(valueList(r.deployedEnvs()));
                }
                releaseFacts.add(fact(new TeamsText().value(r.component()), value));
            }
            if (releaseCount > cap) {
                releaseFacts.add(fact(words("\u2026and"), words((releaseCount - cap) + " more")));
            }
            body.add(factSet(releaseFacts));
        }

        return adaptiveCard(body, buildViewInReARMAction(event, p.affectedReleases()));
    }

    private Map<String, Object> renderVulnerabilityRecordUpdated(NotificationOutboxEvent event) {
        VulnerabilityRecordUpdatedPayload p = deserialize(event, VulnerabilityRecordUpdatedPayload.class);
        if (p == null) return fallbackCard(event);

        NotificationSeverity severity = p.newSeverity();
        String change = labels.humanizeChangeType(p.changeType());

        List<Map<String, Object>> body = new ArrayList<>();
        body.add(textBlock(vulnId(p.vulnPrimaryId()).fixed(" " + change), "Large", "Bolder", severityColor(severity)));

        List<Map<String, String>> facts = new ArrayList<>();
        if (p.oldSeverity() != null && p.newSeverity() != null
                && p.oldSeverity() != p.newSeverity()) {
            facts.add(fact(words("Severity"), words(p.oldSeverity().name() + " \u2192 " + p.newSeverity().name())));
        }
        if (p.oldEpssScore() != null && p.newEpssScore() != null
                && !p.oldEpssScore().equals(p.newEpssScore())) {
            facts.add(fact(words("EPSS"), words(p.oldEpssScore() + " \u2192 " + p.newEpssScore())));
        }
        if (Boolean.TRUE.equals(p.kevListedNow())) facts.add(fact(words("Now CISA KEV"), words("Listed")));
        if (!facts.isEmpty()) body.add(factSet(facts));

        return adaptiveCard(body, buildViewInReARMAction(event, p.affectedReleases()));
    }

    private Map<String, Object> renderVexStateChanged(NotificationOutboxEvent event) {
        VexStateChangedPayload p = deserialize(event, VexStateChangedPayload.class);
        if (p == null) return fallbackCard(event);

        List<Map<String, Object>> body = new ArrayList<>();
        body.add(textBlock(words("VEX state changed for ").append(vulnId(p.vulnPrimaryId())),
                "Large", "Bolder", "Default"));

        List<Map<String, String>> facts = new ArrayList<>();
        facts.add(fact(words("State"),
                new TeamsText().value(p.oldState()).fixed(" \u2192 ").value(p.newState())));
        if (StringUtils.isNotBlank(p.componentPurl())) {
            facts.add(fact(words("Component"), new TeamsText().value(p.componentPurl())));
        }
        if (p.releaseUuid() != null) facts.add(fact(words("Release"), words(p.releaseUuid().toString())));
        body.add(factSet(facts));

        List<Map<String, Object>> actions = new ArrayList<>();
        if (p.releaseUuid() != null && hasBaseUri()) {
            actions.add(openUrlAction("View Release in ReARM",
                    webBaseUri + "/release/show/" + p.releaseUuid()));
        } else {
            String fallback = orgVulnAnalysisUrl(event);
            if (fallback != null) actions.add(openUrlAction("View in ReARM", fallback));
        }
        return adaptiveCard(body, actions);
    }

    private Map<String, Object> renderReleaseCreated(NotificationOutboxEvent event) {
        ReleaseCreatedPayload p = deserialize(event, ReleaseCreatedPayload.class);
        if (p == null || p.release() == null) return fallbackCard(event);
        ReleaseRef r = p.release();

        String noun = labels.componentNoun(r.componentType());
        String verb = p.scheduled() ? "scheduled" : "created";

        List<Map<String, Object>> body = new ArrayList<>();
        body.add(textBlock(words("New " + noun + " release " + verb), "Large", "Bolder", "Good"));
        body.add(textBlock(releaseTitle(r), "Medium", "Default", "Default"));
        List<Map<String, String>> facts = releaseFacts(r);
        if (r.lifecycle() != null) facts.add(0, fact(words("Lifecycle"), words(r.lifecycle().name())));
        if (!facts.isEmpty()) body.add(factSet(facts));

        return adaptiveCard(body, releaseAction(r));
    }

    private Map<String, Object> renderReleaseLifecycleChanged(NotificationOutboxEvent event) {
        ReleaseLifecycleChangedPayload p = deserialize(event, ReleaseLifecycleChangedPayload.class);
        if (p == null || p.release() == null) return fallbackCard(event);
        ReleaseRef r = p.release();

        String noun = labels.componentNoun(r.componentType());
        String verb = labels.humanizeLifecycleVerb(p.newLifecycle());

        List<Map<String, Object>> body = new ArrayList<>();
        body.add(textBlock(words(StringUtils.capitalize(noun) + " release " + verb), "Large", "Bolder", "Accent"));
        body.add(textBlock(releaseTitle(r), "Medium", "Default", "Default"));
        List<Map<String, String>> facts = new ArrayList<>();
        if (p.oldLifecycle() != null && p.newLifecycle() != null) {
            facts.add(fact(words("Lifecycle"),
                    words(p.oldLifecycle().name() + " \u2192 " + p.newLifecycle().name())));
        }
        facts.addAll(releaseFacts(r));
        if (!facts.isEmpty()) body.add(factSet(facts));

        return adaptiveCard(body, releaseAction(r));
    }

    /**
     * Task TEA-35: the headline, the release facts and the release action; the payload carries no free
     * text (decision E14). The headline is a sentence around the component's name and the release facts
     * carry member-typed names, so both go in as values (TPF-214 D1): one line, cut, and markdown-escaped.
     */
    private Map<String, Object> renderReleaseSubmission(NotificationOutboxEvent event) {
        ReleaseSubmissionPayload p = deserialize(event, ReleaseSubmissionPayload.class);
        if (p == null || p.release() == null) return fallbackCard(event);
        ReleaseRef r = p.release();
        List<Map<String, Object>> body = new ArrayList<>();
        body.add(textBlock(new TeamsText().value(p.headline(), CardText.MAX_HEADLINE), "Large", "Bolder", "Accent"));
        List<Map<String, String>> facts = new ArrayList<>(releaseFacts(r));
        if (!facts.isEmpty()) body.add(factSet(facts));
        return adaptiveCard(body, releaseAction(r));
    }

    private Map<String, Object> renderReleaseTeaPublication(NotificationOutboxEvent event) {
        ReleaseTeaPublicationPayload p = deserialize(event, ReleaseTeaPublicationPayload.class);
        if (p == null || p.release() == null) return fallbackCard(event);
        ReleaseRef r = p.release();
        List<Map<String, Object>> body = new ArrayList<>();
        body.add(textBlock(new TeamsText().value(p.headline(), CardText.MAX_HEADLINE), "Large", "Bolder", "Accent"));
        List<Map<String, String>> facts = new ArrayList<>();
        if (StringUtils.isNotBlank(p.publicUrl())) {
            facts.add(fact(words("TEA URL"), new TeamsText().value(p.publicUrl())));
        }
        facts.addAll(releaseFacts(r));
        if (!facts.isEmpty()) body.add(factSet(facts));
        return adaptiveCard(body, releaseAction(r));
    }

    private Map<String, Object> renderReleaseBomDiff(NotificationOutboxEvent event) {
        ReleaseBomDiffPayload p = deserialize(event, ReleaseBomDiffPayload.class);
        if (p == null || p.release() == null) return fallbackCard(event);
        ReleaseRef r = p.release();

        String noun = labels.componentNoun(r.componentType());
        List<Map<String, Object>> body = new ArrayList<>();
        body.add(textBlock(words("BOM diff on " + noun), "Large", "Bolder", "Default"));
        body.add(textBlock(releaseTitle(r), "Medium", "Default", "Default"));
        List<Map<String, String>> facts = releaseFacts(r);
        if (!facts.isEmpty()) body.add(factSet(facts));
        appendBomFacts(body, "Added components", p.added());
        appendBomFacts(body, "Removed components", p.removed());

        return adaptiveCard(body, releaseAction(r));
    }

    private Map<String, Object> renderApprovalRequested(NotificationOutboxEvent event) {
        ApprovalRequestedPayload p = deserialize(event, ApprovalRequestedPayload.class);
        if (p == null || p.release() == null) return fallbackCard(event);
        ReleaseRef r = p.release();

        String noun = labels.componentNoun(r.componentType());
        List<Map<String, Object>> body = new ArrayList<>();
        body.add(textBlock(words("Approval requested on " + noun + " release"), "Large", "Bolder", "Accent"));
        body.add(textBlock(releaseTitle(r), "Medium", "Default", "Default"));
        List<Map<String, String>> facts = new ArrayList<>();
        TeamsText entryNames = entryNames(p.entries());
        if (entryNames != null) facts.add(fact(words("Approvals"), entryNames));
        if (StringUtils.isNotBlank(p.requestedByName())) {
            facts.add(fact(words("Requested by"), new TeamsText().value(p.requestedByName())));
        }
        facts.addAll(releaseFacts(r));
        if (!facts.isEmpty()) body.add(factSet(facts));

        return adaptiveCard(body, releaseAction(r));
    }

    private Map<String, Object> renderApprovalResolved(NotificationOutboxEvent event) {
        ApprovalResolvedPayload p = deserialize(event, ApprovalResolvedPayload.class);
        if (p == null || p.release() == null) return fallbackCard(event);
        ReleaseRef r = p.release();

        String noun = labels.componentNoun(r.componentType());
        String verb = labels.humanizeResolution(p.resolution());
        String color = p.resolution() == ApprovalResolvedPayload.Resolution.DISAPPROVED
                ? "Attention" : "Good";
        List<Map<String, Object>> body = new ArrayList<>();
        body.add(textBlock(words("Approval " + verb + " on " + noun + " release"), "Large", "Bolder", color));
        body.add(textBlock(releaseTitle(r), "Medium", "Default", "Default"));
        List<Map<String, String>> facts = new ArrayList<>();
        if (StringUtils.isNotBlank(p.approvalEntryName())) {
            facts.add(fact(words("Approval"), new TeamsText().value(p.approvalEntryName())));
        }
        if (StringUtils.isNotBlank(p.resolvedByName())) {
            facts.add(fact(words("Resolved by"), new TeamsText().value(p.resolvedByName())));
        }
        facts.addAll(releaseFacts(r));
        if (!facts.isEmpty()) body.add(factSet(facts));

        return adaptiveCard(body, releaseAction(r));
    }

    private Map<String, Object> renderInstanceDeployment(NotificationOutboxEvent event) {
        InstanceDeploymentChangedPayload p = deserialize(event, InstanceDeploymentChangedPayload.class);
        if (p == null || p.instance() == null) return fallbackCard(event);
        InstanceRef instance = p.instance();

        boolean failed = event.getEventType() == NotificationEventType.INSTANCE_DEPLOYMENT_FAILED;

        // Instance appears ONCE, linked, on the title line -- no separate
        // "Instance:" fact and no "View Instance" action repeating it. Adaptive
        // Card TextBlocks render markdown links reliably even where **bold** is
        // flaky, so the link rides the title text. The label is a value (TPF-214
        // D8): escaped like any value, so the link's only destination is ReARM's.
        TeamsText title = words(failed ? "Deployment error on instance " : "Event for the instance ")
                .link(instanceUrl(event, instance), instanceLabel(instance));

        // Inner blocks live inside a tone-styled Container so the whole card
        // carries a good/warning/attention accent (Adaptive Cards keep colour
        // to the named palette, so we map the shared Tone rather than a hex).
        List<Map<String, Object>> inner = new ArrayList<>();
        inner.add(textBlock(title, "Large", "Bolder", severityColor(p.severity())));

        // One compact, subtle meta line: summary | Env | settled-at, shared with Slack.
        List<TeamsText> meta = new ArrayList<>();
        String summary = InstanceDeploymentRenderSupport.summarize(p.items());
        if (StringUtils.isNotBlank(summary)) meta.add(words(summary));
        if (StringUtils.isNotBlank(instance.environment())) {
            meta.add(words("Env: ").value(instance.environment()));
        }
        // Teams renders unicode/text, so a readable RFC-3339 instant is fine here
        // (no Slack-style viewer-local date token). Post time can differ from
        // settle time because of the coalesce window.
        if (event.getOccurredAt() != null) meta.add(words("Settled " + event.getOccurredAt().toInstant()));
        if (!meta.isEmpty()) {
            Map<String, Object> metaBlock = textBlock(TeamsText.join("  |  ", meta), "Small", "Lighter", "Default");
            metaBlock.put("isSubtle", true);
            inner.add(metaBlock);
        }

        List<InstanceDeploymentItem> items = p.items();
        if (items != null && !items.isEmpty()) {
            int cap = Math.min(items.size(), 10);
            for (int i = 0; i < cap; i++) {
                InstanceDeploymentItem item = items.get(i);
                if (item == null) continue;
                TeamsText line = new TeamsText();
                String glyph = statusGlyph(item.status());
                if (!glyph.isEmpty()) line.fixed(glyph + " ");
                // The leading glyph is the status; no redundant "Status: X" text.
                // Link the component name and the settled version when ids exist.
                line.fixed(componentTypeLabel(item.componentType()) + ": ")
                        .append(componentNameLink(event, item))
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
                inner.add(textBlock(line, "Medium", "Default", "Default"));
            }
            if (items.size() > cap) {
                inner.add(textBlock(words("\u2026and " + (items.size() - cap) + " more"), "Medium", "Default", "Default"));
            }
        }

        Map<String, Object> container = new HashMap<>();
        container.put("type", "Container");
        container.put("style", toneStyle(InstanceDeploymentRenderSupport.tone(p.statuses())));
        container.put("items", inner);
        List<Map<String, Object>> body = new ArrayList<>();
        body.add(container);

        return adaptiveCard(body, List.of());
    }

    /** Instance display label: uri, then name, then uuid. */
    private static String instanceLabel(InstanceRef instance) {
        if (instance == null) return "(unknown instance)";
        if (StringUtils.isNotBlank(instance.uri())) return instance.uri();
        if (StringUtils.isNotBlank(instance.name())) return instance.name();
        return instance.uuid() != null ? instance.uuid().toString() : "(unknown instance)";
    }

    /** Deep-link URL to the instance page; null when links are disabled / data is missing. */
    private String instanceUrl(NotificationOutboxEvent event, InstanceRef instance) {
        if (!hasBaseUri() || instance == null || instance.uuid() == null || event.getOrg() == null) {
            return null;
        }
        return webBaseUri + "/instancesOfOrg/" + event.getOrg() + "/" + instance.uuid();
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

    /** Component/project name as a markdown link to its ReARM page, or the name as a value when links are off. */
    private TeamsText componentNameLink(NotificationOutboxEvent event, InstanceDeploymentItem item) {
        String url = hasBaseUri() && item.componentUuid() != null && event.getOrg() != null
                ? webBaseUri + "/componentsOfOrg/" + event.getOrg() + "/" + item.componentUuid()
                : null;
        return new TeamsText().link(url, item.name());
    }

    /** Settled version as a markdown link to its release page, or the version as a value when links are off. */
    private TeamsText versionLink(InstanceDeploymentItem item) {
        String url = hasBaseUri() && item.releaseUuid() != null
                ? webBaseUri + "/release/show/" + item.releaseUuid()
                : null;
        return new TeamsText().link(url, item.version());
    }

    /**
     * Unicode status glyph for an item -- Teams renders these natively in the
     * card body. Switches on {@link UpdateStatus} directly (no default) so a
     * future enum value compiles-errors rather than silently dropping its
     * glyph. REQUESTED / NONE are internal states with no user-facing glyph.
     */
    private static String statusGlyph(UpdateStatus status) {
        if (status == null) return "";
        return switch (status) {
            case CONVERGED -> "\u2705";      // white check mark
            case ERROR -> "\u274C";          // cross mark
            case IN_PROGRESS -> "\u23F3";    // hourglass
            case UNDEPLOYED -> "\u2B07";     // down arrow
            case RECOVERED -> "\u21A9";      // leftwards hook
            case NEW -> "\u2728";            // sparkles
            case REQUESTED, NONE -> "";
        };
    }

    /**
     * Maps the shared {@link InstanceDeploymentRenderSupport.Tone} to an
     * Adaptive Card Container {@code style}. Adaptive Cards keep colour to a
     * named palette, so the {@code colorHex} the other channels use isn't
     * applicable here -- GOOD/WARNING/DANGER become good/warning/attention.
     */
    private static String toneStyle(InstanceDeploymentRenderSupport.Tone tone) {
        return switch (tone) {
            case GOOD -> "good";
            case WARNING -> "warning";
            case DANGER -> "attention";
        };
    }

    /** Approval entry names (capped at 10), each a value, joined by fixed commas; null when none are usable. */
    private static TeamsText entryNames(List<ApprovalRequestEntryRef> entries) {
        if (entries == null || entries.isEmpty()) return null;
        List<TeamsText> names = new ArrayList<>();
        int cap = Math.min(entries.size(), 10);
        for (int i = 0; i < cap; i++) {
            ApprovalRequestEntryRef e = entries.get(i);
            if (e == null || StringUtils.isBlank(e.approvalEntryName())) continue;
            names.add(new TeamsText().value(e.approvalEntryName()));
        }
        if (names.isEmpty()) return null;
        TeamsText joined = TeamsText.join(", ", names);
        if (entries.size() > cap) joined.fixed(" \u2026and " + (entries.size() - cap) + " more");
        return joined;
    }

    /** Values joined by fixed commas. */
    private static TeamsText valueList(List<String> values) {
        List<TeamsText> parts = new ArrayList<>();
        for (String v : values) parts.add(new TeamsText().value(v));
        return TeamsText.join(", ", parts);
    }

    /** A vulnerability id as a value, or the fixed {@code (unknown CVE)} when there is none. */
    private static TeamsText vulnId(String vulnPrimaryId) {
        return null == vulnPrimaryId ? words("(unknown CVE)") : new TeamsText().value(vulnPrimaryId);
    }

    /** The release title: the component name and the version, two values and a fixed space. */
    private static TeamsText releaseTitle(ReleaseRef r) {
        return new TeamsText().value(r.componentName()).fixed(" ").value(r.version());
    }

    /** Branch / commit / author facts shared by all three release cards (lifecycle handled per-card). */
    private List<Map<String, String>> releaseFacts(ReleaseRef r) {
        List<Map<String, String>> facts = new ArrayList<>();
        if (StringUtils.isNotBlank(r.branchName())) {
            facts.add(fact(words(StringUtils.capitalize(labels.branchNoun(r.componentType()))),
                    new TeamsText().value(r.branchName())));
        }
        if (StringUtils.isNotBlank(r.commitHash())) {
            TeamsText commit = new TeamsText().value(r.commitHash());
            if (StringUtils.isNotBlank(r.commitMessage())) {
                commit.fixed(" \u2014 ").value(r.commitMessage(), CardText.MAX_COMMIT_MESSAGE);
            }
            facts.add(fact(words("Commit"), commit));
        }
        if (StringUtils.isNotBlank(r.updatedByName())) {
            facts.add(fact(words("By"), new TeamsText().value(r.updatedByName())));
        }
        return facts;
    }

    private void appendBomFacts(List<Map<String, Object>> body, String heading, List<BomComponentChange> changes) {
        if (changes == null || changes.isEmpty()) return;
        body.add(textBlock(words(heading), "Medium", "Bolder", "Default"));
        List<Map<String, String>> facts = new ArrayList<>();
        int cap = Math.min(changes.size(), 10);
        for (int i = 0; i < cap; i++) {
            BomComponentChange c = changes.get(i);
            if (c == null) continue;
            facts.add(fact(new TeamsText().value(c.purl()), new TeamsText().value(c.version())));
        }
        if (changes.size() > cap) facts.add(fact(words("\u2026and"), words((changes.size() - cap) + " more")));
        body.add(factSet(facts));
    }

    private List<Map<String, Object>> releaseAction(ReleaseRef r) {
        if (hasBaseUri() && r.releaseUuid() != null) {
            return List.of(openUrlAction("View Release in ReARM",
                    webBaseUri + "/release/show/" + r.releaseUuid()));
        }
        return List.of();
    }

    /** A license seat notification: the fixed headline and the seat message as a body. */
    private Map<String, Object> renderLicenseSeat(NotificationOutboxEvent event) {
        LicenseSeatEventPayload p = LicenseSeatRenderSupport.payload(event);
        if (p == null) return fallbackCard(event);
        List<Map<String, Object>> body = new ArrayList<>();
        body.add(textBlock(words(LicenseSeatRenderSupport.HEADLINE), "Medium", "Bolder", "Default"));
        String text = LicenseSeatRenderSupport.body(p);
        if (StringUtils.isNotBlank(text)) {
            body.add(textBlock(new TeamsText().body(text, CardText.MAX_BODY), "Default", "Default", "Default"));
        }
        return adaptiveCard(body, List.of());
    }

    /**
     * An upstream alert (TPF-183 design 3.2, F-6): the fixed headline in a {@code TextBlock}; every line, which carries
     * supplier and administrator text, a {@code RichTextBlock} of {@code TextRun}s, never a {@code TextBlock}.
     */
    private Map<String, Object> renderUpstreamAlert(NotificationOutboxEvent event) {
        UpstreamAlertPayload p = UpstreamAlertRenderSupport.payload(event);
        if (p == null) return fallbackCard(event);
        List<Map<String, Object>> body = new ArrayList<>();
        body.add(textBlock(words(UpstreamAlertRenderSupport.headline(p)), "Medium", "Bolder", "Default"));
        for (UpstreamAlertRenderSupport.Line line : UpstreamAlertRenderSupport.lines(p)) {
            body.add(richLine(line.texts()));
        }
        return adaptiveCard(body, List.of());
    }

    /** A board notification: the headline, the board's own words, and a link to the task page. */
    private Map<String, Object> renderAgentBoard(NotificationOutboxEvent event) {
        AgentBoardEventPayload p = AgentBoardRenderSupport.payload(event);
        if (p == null) return fallbackCard(event);
        List<Map<String, Object>> body = new ArrayList<>();
        body.add(textBlock(new TeamsText().value(AgentBoardRenderSupport.headline(event.getEventType(), p),
                CardText.MAX_HEADLINE), "Medium", "Bolder", "Default"));
        String text = AgentBoardRenderSupport.body(p);
        if (StringUtils.isNotBlank(text)) {
            body.add(textBlock(new TeamsText().body(text, CardText.MAX_BODY), "Default", "Default", "Default"));
        }
        String url = AgentBoardRenderSupport.url(webBaseUri, p);
        return adaptiveCard(body, url == null ? List.of() : List.of(openUrlAction("Open in ReARM", url)));
    }

    private Map<String, Object> fallbackCard(NotificationOutboxEvent event) {
        TeamsText text = words("ReARM notification: "
                + (event.getEventType() != null ? event.getEventType().name() : "(unknown event type)")
                + " \u2014 ")
                .value(StringUtils.defaultString(event.getDedupKey(),
                        event.getUuid() != null ? event.getUuid().toString() : ""));
        List<Map<String, Object>> body = new ArrayList<>();
        body.add(textBlock(text, "Medium", "Default", "Default"));
        return adaptiveCard(body, List.of());
    }

    // ---------- card primitives ----------

    /**
     * {@code text} made safe for card markdown (TPF-214 D6): a backslash is inserted after every {@code ]} whose
     * next character is {@code (} or {@code :}, which breaks the inline link {@code [text](url)} and the reference
     * definition {@code [ref]: url}, whether or not a client honours backslash escapes. Nothing else changes, so an
     * ordinary name with underscores, asterisks, brackets or parentheses is shown as typed. Null is the empty string.
     * Its one caller in main code is {@link TeamsText}, the builder every value of a card goes through once (D2).
     */
    public static String escapeMarkdown(String text) {
        if (text == null) return "";
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            out.append(c);
            if (']' == c && i + 1 < text.length()) {
                char next = text.charAt(i + 1);
                if ('(' == next || ':' == next) out.append('\\');
            }
        }
        return out.toString();
    }

    /** ReARM's own words as a text (see {@link TeamsText#fixed}). */
    private static TeamsText words(String fixed) {
        return new TeamsText().fixed(fixed);
    }

    private Map<String, Object> adaptiveCard(List<Map<String, Object>> body,
            List<Map<String, Object>> actions) {
        Map<String, Object> card = new HashMap<>();
        card.put("type", "AdaptiveCard");
        card.put("$schema", "http://adaptivecards.io/schemas/adaptive-card.json");
        card.put("version", "1.5");
        card.put("body", body);
        if (actions != null && !actions.isEmpty()) card.put("actions", actions);
        return card;
    }

    private Map<String, Object> textBlock(TeamsText text, String size, String weight, String color) {
        Map<String, Object> block = new HashMap<>();
        block.put("type", "TextBlock");
        block.put("text", text.markdown());
        block.put("size", size);
        block.put("weight", weight);
        block.put("color", color);
        block.put("wrap", true);
        return block;
    }

    /**
     * One line as a {@code RichTextBlock} with one {@code TextRun} per segment (card version 1.5). A {@code TextRun}
     * renders its text literally, with no markdown; the upstream alert writes its supplied segments here unescaped.
     * Every other card keeps its {@code TextBlock}s and facts and writes values into them through {@link TeamsText}.
     */
    public static Map<String, Object> richLine(List<String> segments) {
        List<Map<String, Object>> inlines = new ArrayList<>();
        for (String text : segments) {
            if (text == null) continue;
            Map<String, Object> run = new HashMap<>();
            run.put("type", "TextRun");
            run.put("text", text);
            inlines.add(run);
        }
        Map<String, Object> block = new HashMap<>();
        block.put("type", "RichTextBlock");
        block.put("inlines", inlines);
        return block;
    }

    private Map<String, String> fact(TeamsText title, TeamsText value) {
        Map<String, String> m = new HashMap<>();
        m.put("title", title.markdown());
        m.put("value", value.markdown());
        return m;
    }

    private Map<String, Object> factSet(List<Map<String, String>> facts) {
        Map<String, Object> block = new HashMap<>();
        block.put("type", "FactSet");
        block.put("facts", facts);
        return block;
    }

    private Map<String, Object> openUrlAction(String title, String url) {
        Map<String, Object> action = new HashMap<>();
        action.put("type", "Action.OpenUrl");
        action.put("title", title);
        action.put("url", url);
        return action;
    }

    private List<Map<String, Object>> buildViewInReARMAction(NotificationOutboxEvent event,
            List<AffectedRelease> releases) {
        if (!hasBaseUri()) return List.of();
        Optional<UUID> single = singleReleaseUuid(releases);
        if (single.isPresent()) {
            return List.of(openUrlAction("View Release in ReARM",
                    webBaseUri + "/release/show/" + single.get()));
        }
        String orgUrl = orgVulnAnalysisUrl(event);
        return orgUrl != null
                ? List.of(openUrlAction("View in ReARM", orgUrl))
                : List.of();
    }

    private static Optional<UUID> singleReleaseUuid(List<AffectedRelease> releases) {
        if (releases == null || releases.size() != 1) return Optional.empty();
        AffectedRelease only = releases.get(0);
        return only != null && only.uuid() != null
                ? Optional.of(only.uuid())
                : Optional.empty();
    }

    private String orgVulnAnalysisUrl(NotificationOutboxEvent event) {
        if (!hasBaseUri() || event.getOrg() == null) return null;
        return webBaseUri + "/vulnerabilityAnalysis/" + event.getOrg();
    }

    private boolean hasBaseUri() {
        return StringUtils.isNotBlank(webBaseUri);
    }

    /**
     * Maps a severity to an Adaptive Card "color" attribute value.
     * Teams renders these as semantic colors keyed to the host theme
     * (e.g. "Attention" = red on light theme, lighter red on dark).
     * Doesn't hex-code colors -- that would defeat the theme machinery.
     *
     * <p>Switches on the {@link NotificationSeverity} enum directly so a
     * future rename of an enum value compiles-errors instead of silently
     * flipping to the {@code "Default"} fallback -- convention from
     * coding_principles.md section 1.
     */
    private static String severityColor(NotificationSeverity severity) {
        if (severity == null) return "Default";
        return switch (severity) {
            case CRITICAL, HIGH -> "Attention";
            case MEDIUM -> "Warning";
            case LOW -> "Good";
            case INFO, NONE -> "Default";
        };
    }

    private <T> T deserialize(NotificationOutboxEvent event, Class<T> klass) {
        if (event.getRecordData() == null) return null;
        try {
            return Utils.OM.convertValue(event.getRecordData(), klass);
        } catch (Exception e) {
            log.warn("Teams formatter failed to deserialize {} payload for event {}: {}",
                    klass.getSimpleName(), event.getUuid(), e.getMessage());
            return null;
        }
    }
}
