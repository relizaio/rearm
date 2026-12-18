/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static io.reliza.ws.OrientationText.section;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;

import org.junit.jupiter.api.Test;

/** T-5323 (task TPF-390, built by TPF-391): the orientation names the same-agent notice, the allowance and the verb. */
class OrientationSameAgentContractTest {

	@Test
	void takingATaskNamesTheBarAndTheAllowance() throws IOException {
		String doc = section("taking-a-task").replaceAll("\\s+", " ");
		assertTrue(doc.contains("allow-same-agent"), "the verb");
		assertTrue(doc.contains("barred"), "the notice");
		assertTrue(doc.contains("`task show` says so at once (`notTaken`)"), "the read field");
		assertTrue(doc.contains("ALERT"), "the alert");
	}

	@Test
	void waitingNamesTheBarredField() throws IOException {
		String doc = section("waiting").replaceAll("\\s+", " ");
		assertTrue(doc.contains("`barred` array"), "the field");
		assertTrue(doc.contains("a wait does not end on it"), "no wake on the notice");
	}

	/** Every sentence the barred worker reads in taking-a-task, whole: a changed word is a changed rule. */
	@Test
	void takingATaskStatesTheRuleTheBarredWorkerAndTheCoordinatorEachInFull() throws IOException {
		String doc = section("taking-a-task").replaceAll("\\s+", " ");
		for (String sentence : new String[] {
				"**Barred by the same-agent rule.** A role the board marks \"requires a distinct agent\" is never offered to"
						+ " the agent that made the task's last sign-off.",
				"A worker told it is `barred` (a `barred` entry beside the offer, printed by `wait` and `task next`) has"
						+ " nothing to do but go on waiting: the seat cannot lift the rule, and a seat of another agent or an"
						+ " allowance from the coordinator is what moves the task.",
				"`task assign` on such a task is refused with the rule's sentence, and says who can allow it.",
				"**The coordinator, when it sends a task back to the role that signed last.** Reopening, or lifting a hold,"
						+ " to the role that made the last sign-off, on a board with one seat of that role, leaves the task"
						+ " untaken: that seat is barred and no other agent is there to take it.",
				"`task show` says so at once (`notTaken`), and the board posts an ALERT about 15 minutes after the task was"
						+ " queued (\"<key> is queued for <role> and no agent may take it ...\").",
				"To let the same agent work again, allow it, with a reason: `rearm agent task allow-same-agent <task>"
						+ " --session <seat-session> --reason '<why>'`.",
				"The allowance is recorded on the task and on the sign-off made under it, covers that agent, that role and"
						+ " that sign-off only, and is used up by the next sign-off; a second reopen needs a new allowance.",
				"The seat cannot allow an agent it runs as; a person with write access to the board can allow it on the task"
						+ " page." }) {
			assertTrue(doc.contains(sentence), "taking-a-task lost: " + sentence);
		}
	}

	@Test
	void waitingStatesTheNoticeOnceOnStderrAndNeverAsWork() throws IOException {
		String doc = section("waiting").replaceAll("\\s+", " ");
		for (String sentence : new String[] {
				"A worker that is barred from a queued task by the same-agent rule (2.5) is told once: the wait prints one"
						+ " line on stderr, and its timeout object, or the watch object, carries a `barred` array (each entry"
						+ " as the server describes it, with `\"new\": true` the first time).",
				"`barred` is a notice, not work: a wait does not end on it, and the object has no `barred` key when nothing"
						+ " is barred." }) {
			assertTrue(doc.contains(sentence), "waiting lost: " + sentence);
		}
	}
}
