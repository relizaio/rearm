/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/
package io.reliza.model;

/**
 * Producer-side event type emitted into {@link NotificationOutboxEvent}.
 * v1 scope — three producers only (see §4.1 of the design doc); future
 * event types are added by inserting enum constants and updating producer
 * code, no schema migration needed.
 */
public enum NotificationEventType {
	/** New vulnerability record affects one or more existing releases. */
	NEW_VULN_AFFECTS_RELEASES,
	/** Existing vulnerability record changed (severity bump, KEV listing added, EPSS spike). */
	VULNERABILITY_RECORD_UPDATED,
	/** VEX statement transitioned between affected / not_affected / under_investigation / fixed. */
	VEX_STATE_CHANGED,
	/** A new release was created (or scheduled, when it lands PENDING). */
	RELEASE_CREATED,
	/**
	 * Any release lifecycle transition; the payload carries the old -> new
	 * lifecycle. Emitted whenever the two differ, so a re-save that does not
	 * move the lifecycle is silent.
	 *
	 * <p>Phase 2b-2 originally restricted this to the four the legacy
	 * Slack/Teams path sent (DRAFT / ASSEMBLED / CANCELLED / REJECTED) so that
	 * migration changed no behaviour. That left an event named for lifecycle
	 * changes silent on READY_TO_SHIP, GENERAL_AVAILABILITY and every
	 * end-of-life stage, and it now covers all of them.
	 */
	RELEASE_LIFECYCLE_CHANGED,
	/** Once-per-release BOM diff (added / removed components) on the ASSEMBLED reconcile. */
	RELEASE_BOM_DIFF,
	/**
	 * Someone with write permission on a release explicitly requested approvals
	 * on it. Fan-out targets the snapshot of users who can approve the requested
	 * entries (per-user inbox rows), in addition to any matching subscriptions.
	 */
	APPROVAL_REQUESTED,
	/**
	 * An approval entry on a release reached a terminal state — satisfied
	 * (APPROVED) or disapproved (terminal DISAPPROVED). Separate from
	 * APPROVAL_REQUESTED per the locked Q2 model (b): resolution is its own
	 * auditable event that channels can route differently.
	 */
	APPROVAL_RESOLVED,
	/**
	 * An instance's actual-state deployment settled with one or more
	 * project/bundle status transitions (NEW / IN_PROGRESS / CONVERGED /
	 * UNDEPLOYED / RECOVERED). Emitted once per deploy by the producer-side
	 * coalesce flush (see ai-plans/instance-event-notifications.md sec 6), carrying
	 * the net diff from the pre-burst revision to the settled state. Digest-
	 * eligible; ERROR items are split into {@link #INSTANCE_DEPLOYMENT_FAILED}.
	 */
	INSTANCE_DEPLOYMENT_CHANGED,
	/**
	 * An instance's actual-state deployment settled with one or more items in
	 * ERROR. Its own type (not a status inside {@link #INSTANCE_DEPLOYMENT_CHANGED})
	 * so it can be {@link #isActionable() actionable} -- sent immediately, bypassing
	 * email-digest batching -- since {@code isActionable()} is decided per event
	 * type, not per item.
	 */
	INSTANCE_DEPLOYMENT_FAILED,
	/**
	 * An agent board posted an ALERT, or was locked (task 82880ea6, gaps §1.1): exhaustion,
	 * budget, a stale pass, a coordinator escalation, a return that needs a decision. Deduplicated
	 * on the message, so the same alert twice inside the dedup window is one notification.
	 */
	AGENT_BOARD_ALERT,
	/**
	 * A board task was held for a person: a human gate, an OPERATOR hold (by routing or by a
	 * person), or a question nobody on the board can answer.
	 */
	AGENT_TASK_NEEDS_PERSON,
	/** A hop returned its task for any reason but its session closing. */
	AGENT_TASK_RETURNED,
	/** A task has waited on a person longer than its board's humanQueueAgeMinutes. */
	AGENT_TASK_QUEUE_AGE,
	/**
	 * An agent session will be closed by the idle sweep within the warning lead (task 6e7fe6fe):
	 * any call with its session id, or a touch, keeps it open.
	 */
	AGENT_SESSION_IDLE_WARNING,
	/**
	 * A release was published or re-published on TEA, or a hidden publication was published again
	 * (task TEA-5). One per act, on the release the act was invoked on; a product cascade's
	 * component releases get none of their own.
	 */
	RELEASE_TEA_PUBLISHED,
	/** A release's TEA publication was hidden (task TEA-5). */
	RELEASE_TEA_HIDDEN,
	/**
	 * A regulatory submission version was written (task TEA-35): a first version or a resubmission,
	 * the payload's {@code act} says which.
	 */
	RELEASE_SUBMISSION_CREATED,
	/** A regulatory submission was withdrawn (task TEA-35). */
	RELEASE_SUBMISSION_WITHDRAWN,
	/**
	 * A license seat event for the organization's admins (TPF-167, TPF-165 D9): a sign-in refused
	 * (NO_ROLE, SEAT_FULL, OVER_LIMIT) or an SSO group lift skipped for want of a seat. Targeted at the
	 * admins snapshotted in the payload; sent immediately.
	 */
	LICENSE_SEAT_EVENT,
	/**
	 * An alert of the upstream follows for the organization's admins (TPF-183 design 3.2): releases held for drift, a
	 * follow adapted to drift, a new component, a failing source, a later SBOM version not stored. One type with the
	 * kind in the payload; targeted at the admins snapshotted in the payload; sent immediately.
	 */
	UPSTREAM_ALERT;

	/**
	 * Actionable events ask a specific person to do something now, so they
	 * bypass email digest batching (always sent immediately) and are excluded
	 * from the rolling-cap "last counted send" computation.
	 */
	public boolean isActionable () {
		return this == APPROVAL_REQUESTED || this == APPROVAL_RESOLVED
				|| this == INSTANCE_DEPLOYMENT_FAILED
				|| this == AGENT_TASK_NEEDS_PERSON || this == AGENT_TASK_QUEUE_AGE
				|| this == AGENT_SESSION_IDLE_WARNING
				|| this == LICENSE_SEAT_EVENT
				|| this == UPSTREAM_ALERT;
	}

	/**
	 * Does an event of this type carry the affected components an ownership rule
	 * can resolve?
	 *
	 * <p>Producers stamp {@code affectedReleases} -- which names a component --
	 * on every family except VEX: {@code VexStateChangedPayload} carries a
	 * component PURL and nothing else, and the vuln enrichment path does not
	 * apply to it. Anything that reasons about ownership therefore cannot match a
	 * VEX event, and a team's owned-component subscription must not offer it.
	 *
	 * <p>Lives on the enum so the day a VEX producer ships and stamps affected
	 * releases, ONE line changes -- rather than a hardcoded skip inside a team's
	 * event-list computation that nobody would think to look for.
	 *
	 * <p>Instance-deployment events are org/instance-scoped, not component-owner
	 * scoped: they carry deployed items but no {@code affectedReleases} array, so
	 * ownership rules cannot match them and a team's owned-component subscription
	 * must not offer them (see ai-plans/instance-event-notifications.md sec 5).
	 */
	public boolean carriesAffectedComponents() {
		return this != VEX_STATE_CHANGED
				&& this != INSTANCE_DEPLOYMENT_CHANGED
				&& this != INSTANCE_DEPLOYMENT_FAILED
				&& this != LICENSE_SEAT_EVENT
				&& this != UPSTREAM_ALERT
				&& !isAgentBoardEvent();
	}

	/** The agent-board family: org-scoped, no releases, read through the board and task in the payload. */
	public boolean isAgentBoardEvent() {
		return this == AGENT_BOARD_ALERT || this == AGENT_TASK_NEEDS_PERSON
				|| this == AGENT_TASK_RETURNED || this == AGENT_TASK_QUEUE_AGE
				|| this == AGENT_SESSION_IDLE_WARNING;
	}
}
