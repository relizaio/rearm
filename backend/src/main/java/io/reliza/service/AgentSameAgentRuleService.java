/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-or-later
*/
package io.reliza.service;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import io.reliza.model.AgentActor;
import io.reliza.model.AgentBoardData;
import io.reliza.model.AgentTaskData;
import io.reliza.model.AgentTaskData.SignOff;
import io.reliza.model.AgentTaskData.TaskStatus;
import io.reliza.model.AgentTaskRoleConfigData;
import io.reliza.model.WhoUpdated;
import io.reliza.repositories.AgentTaskRepository;
import io.reliza.service.AgentSessionService.PolledSeat;
import lombok.extern.slf4j.Slf4j;

/**
 * What the board says about the same-agent rule when it bars an agent from the task it just reopened to (task
 * TPF-390): the notice to the barred agent, the ALERT to the coordinator, and the reason a queued task is not being
 * taken. All of it reads the one predicate, {@link AgentTaskData#barredBySameAgentRule}. The notice and the read
 * field write nothing; the alert writes one in-place stamp and one board event.
 */
@Slf4j
@Service
public class AgentSameAgentRuleService {

	/** A seat polled within this long is active; three times the poll-stamp throttle (D10). */
	static final Duration SEAT_ACTIVE = Duration.ofMinutes(15);
	/** A barred state must have stood this long before the coordinator is told (D8). */
	static final Duration ALERT_AFTER = Duration.ofMinutes(15);
	/** The same queued period alerts again after this long (D8). */
	static final Duration ALERT_REPEAT = Duration.ofMinutes(240);
	/** At most this many entries in the notice. */
	static final int NOTICE_LIMIT = 20;

	/** Why a queued task is not being taken (D11). */
	public enum NotTakenReason { SAME_AGENT_BARRED, NO_ACTIVE_SEAT }

	/** Why a task is in the notice; one value now, so that a later reason can join. */
	public enum BarReason { SAME_AGENT_AS_LAST_SIGNOFF }

	/** A queued task the polling agent is barred from, found by the offer's own walk. */
	public record Barred(AgentBoardData board, AgentTaskData task, AgentTaskRoleConfigData role) {}

	/** One entry of the notice to a barred agent: no title, agent, session or worker text. */
	public record Notice(UUID task, String key, UUID board, String role, UUID roleUuid, BarReason reason,
			String lastSignOffRole, ZonedDateTime lastSignOffAt, ZonedDateTime queuedSince, String message) {}

	/** The read field {@code notTaken} of a queued task: no agent and no session. */
	public record NotTaken(NotTakenReason reason, String role, ZonedDateTime queuedSince, boolean barStands,
			String lastSignOffRole, ZonedDateTime lastSignOffAt, ZonedDateTime alertedAt, String message) {}

	/** Who staffs a board's roles now, read once per board: the active seats and the agents holding a task. */
	public record SeatFacts(List<PolledSeat> seats, List<AgentTaskData> assigned) {

		/** The agents with an active seat of the role (D10): a poller declaring it or nothing, or a holder of a task in it. */
		Set<UUID> agentsOf(AgentTaskRoleConfigData rc) {
			Set<UUID> out = new HashSet<>();
			for (PolledSeat s : seats) {
				if (null != s.agent() && declares(s.roles(), rc)) out.add(s.agent());
			}
			for (AgentTaskData t : assigned) {
				if (null != t.getAssignment() && null != t.getAssignment().agent()
						&& rc.getName().equalsIgnoreCase(t.getAssignment().role())) {
					out.add(t.getAssignment().agent());
				}
			}
			return out;
		}

		/** An empty declaration takes every role; names match without case, or the role's uuid. */
		static boolean declares(List<String> declared, AgentTaskRoleConfigData rc) {
			if (null == declared || declared.isEmpty()) return true;
			for (String d : declared) {
				if (rc.getName().equalsIgnoreCase(d) || rc.getUuid().toString().equalsIgnoreCase(d)) return true;
			}
			return false;
		}
	}

	@Autowired @Lazy private AgentTaskService agentTaskService;
	@Autowired private AgentBoardService agentBoardService;
	@Autowired @Lazy private AgentSessionService agentSessionService;
	@Autowired private AgentTaskRepository taskRepository;

	/** The facts of one board at {@code now}: the sessions that polled it lately (the seat holder is never one) and its tasks in work. */
	public SeatFacts seatFacts(AgentBoardData board, ZonedDateTime now) {
		List<PolledSeat> seats = new ArrayList<>();
		for (PolledSeat s : agentSessionService.seatsPolledSince(board.getUuid(), now.minus(SEAT_ACTIVE))) {
			if (!agentBoardService.isSeatHolder(board, s.session())) seats.add(s);
		}
		return new SeatFacts(seats, agentTaskService.listByBoard(board.getUuid(), TaskStatus.ASSIGNED.name()));
	}

	// ---- the notice (2a) ----

	/** The notice entries for the tasks a walk found barred: oldest queued first, at most {@link #NOTICE_LIMIT}. */
	public List<Notice> notices(List<Barred> barred) {
		return barred.stream()
				.sorted(Comparator.comparing((Barred b) -> sinceOf(b.task()),
						Comparator.nullsLast(Comparator.naturalOrder())))
				.limit(NOTICE_LIMIT).map(AgentSameAgentRuleService::noticeOf).toList();
	}

	private static Notice noticeOf(Barred b) {
		AgentTaskData td = b.task();
		SignOff last = td.lastAgentSignOff();
		String role = b.role().getName();
		String message = td.keyOrUuid() + " is queued for " + role + ", but this agent made the task's last sign-off ("
				+ last.role() + ", " + words(last.signedOffAt()) + ") and " + role + " requires a distinct agent."
				+ " This seat can do nothing about it: the coordinator seat or a person with write access to the board"
				+ " can allow it with 'rearm agent task allow-same-agent', or a seat of another agent can take the task.";
		return new Notice(td.getUuid(), td.getKey(), td.getBoard(), role, b.role().getUuid(),
				BarReason.SAME_AGENT_AS_LAST_SIGNOFF, last.role(), last.signedOffAt(), sinceOf(td), message);
	}

	// ---- the ALERT (2b) ----

	/**
	 * Tell the coordinator about the tasks this poll found barred, when no other agent could take them (D8). Outside
	 * any lock, each task in its own try and catch: a failure is logged and never fails the poll.
	 */
	public void alertBarred(List<Barred> barred, ZonedDateTime now) {
		for (Barred b : barred) {
			try {
				alertOne(b, now);
			} catch (Exception e) {
				log.error("Could not evaluate the same-agent alert of task {}", b.task().getUuid(), e);
			}
		}
	}

	private void alertOne(Barred b, ZonedDateTime now) {
		AgentTaskData td = b.task();
		ZonedDateTime since = sinceOf(td);
		if (null == since || Duration.between(since, now).compareTo(ALERT_AFTER) < 0) return;
		ZonedDateTime told = td.getSameAgentAlertedAt();
		if (null != told && !told.isBefore(since) && told.plus(ALERT_REPEAT).isAfter(now)) return;
		UUID barredAgent = td.lastSignOffAgent();
		SeatFacts facts = seatFacts(b.board(), now);
		for (UUID agent : facts.agentsOf(b.role())) {
			if (!agent.equals(barredAgent)) return;
		}
		ZonedDateTime staleBefore = since.isAfter(now.minus(ALERT_REPEAT)) ? since : now.minus(ALERT_REPEAT);
		BigDecimal at = AgentSessionService.epochSecondsOf(now);
		if (0 == taskRepository.stampSameAgentAlert(td.getUuid(), at, AgentSessionService.epochSecondsOf(staleBefore))) return;
		try {
			agentBoardService.postEvent(td.getBoard(), AgentBoardData.BoardEventKind.ALERT, alertMessage(b),
					AgentActor.system("same-agent-rule"), WhoUpdated.getAutoWhoUpdated());
		} catch (Exception e) {
			log.error("Could not post the same-agent alert of task {}", td.getUuid(), e);
			taskRepository.clearSameAgentAlert(td.getUuid(), at);
		}
	}

	private static String alertMessage(Barred b) {
		AgentTaskData td = b.task();
		SignOff last = td.lastAgentSignOff();
		String role = b.role().getName();
		return td.keyOrUuid() + " is queued for " + role + " and no agent may take it: the only active " + role
				+ " seat belongs to the agent that made the task's last sign-off (" + last.role() + ", "
				+ words(last.signedOffAt()) + "), and " + role + " requires a distinct agent. Start a " + role
				+ " seat of another agent, or allow it: rearm agent task allow-same-agent " + td.keyOrUuid()
				+ " --session <coordinator session> --reason '<why>'";
	}

	// ---- notTaken (2c) ----

	/**
	 * Why this task is not being taken, or null (D11). Only for a QUEUED task whose role is configured, active and of
	 * kind AGENT.
	 */
	public NotTaken notTaken(AgentTaskData td, AgentTaskRoleConfigData rc, SeatFacts facts, ZonedDateTime now) {
		if (null == td || null == rc || TaskStatus.QUEUED != td.getStatus() || !rc.isActive()
				|| rc.getKind() != AgentTaskRoleConfigData.RoleKind.AGENTIC) return null;
		UUID last = td.lastSignOffAgent();
		boolean barStands = td.barredBySameAgentRule(rc, last);
		Set<UUID> agents = facts.agentsOf(rc);
		ZonedDateTime since = sinceOf(td);
		SignOff lastSo = td.lastAgentSignOff();
		String role = rc.getName();
		String lastRole = null == lastSo ? null : lastSo.role();
		ZonedDateTime lastAt = null == lastSo ? null : lastSo.signedOffAt();
		if (barStands && !agents.isEmpty() && agents.contains(last) && agents.size() == 1) {
			return new NotTaken(NotTakenReason.SAME_AGENT_BARRED, role, since, true, lastRole, lastAt,
					td.getSameAgentAlertedAt(), "Not being taken: the only active " + role + " seat belongs to the agent"
					+ " that made the last sign-off (" + lastRole + ", " + words(lastAt) + "), and " + role
					+ " requires a distinct agent. The coordinator seat or a person with write access to the board can"
					+ " allow it (rearm agent task allow-same-agent), or a seat of another agent can take it.");
		}
		if (agents.isEmpty() && null != since && Duration.between(since, now).compareTo(SEAT_ACTIVE) >= 0) {
			String message = "Not being taken: no " + role + " seat has polled this board in the last 15 minutes."
					+ (barStands ? " The agent that made the last sign-off (" + lastRole + ", " + words(lastAt)
							+ ") may not take it unless allowed (rearm agent task allow-same-agent)." : "");
			return new NotTaken(NotTakenReason.NO_ACTIVE_SEAT, role, since, barStands, lastRole, lastAt,
					td.getSameAgentAlertedAt(), message);
		}
		return null;
	}

	// ---- shared ----

	private static ZonedDateTime sinceOf(AgentTaskData td) {
		return BoardStalenessService.inStatusSince(td);
	}

	/** A time as the UTC instant, to the minute, as the staleness alerts write one. */
	static String words(ZonedDateTime at) {
		return null == at ? "?" : at.withZoneSameInstant(ZoneOffset.UTC).toInstant().truncatedTo(ChronoUnit.MINUTES).toString();
	}
}
