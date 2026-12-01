/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.reliza.model.ImportOverrideOutcome;
import io.reliza.model.IssuerClass;

/**
 * SAFE-1 REQ-103, the full table: every binding x override (none, each class) x Finding Analysis
 * write at the target. Lowering is honoured without the permission; raising is not.
 */
class ImportIssuerPolicyTest {

    static Stream<Arguments> table() {
        IssuerClass S = IssuerClass.SELF, V = IssuerClass.VENDOR, T = IssuerClass.THIRD_PARTY;
        ImportOverrideOutcome NONE = ImportOverrideOutcome.NONE, UNCHANGED = ImportOverrideOutcome.UNCHANGED,
            LOWERED = ImportOverrideOutcome.LOWERED, RAISED = ImportOverrideOutcome.RAISED,
            IGNORED = ImportOverrideOutcome.IGNORED;
        List<Arguments> rows = new ArrayList<>();
        // binding, override, fawAtTarget, effective, outcome
        rows.add(Arguments.of(S, null, true, S, NONE));
        rows.add(Arguments.of(S, null, false, S, NONE));
        rows.add(Arguments.of(S, S, true, S, UNCHANGED));
        rows.add(Arguments.of(S, S, false, S, UNCHANGED));
        rows.add(Arguments.of(S, V, true, V, LOWERED));
        rows.add(Arguments.of(S, V, false, V, LOWERED));
        rows.add(Arguments.of(S, T, true, T, LOWERED));
        rows.add(Arguments.of(S, T, false, T, LOWERED));
        rows.add(Arguments.of(V, null, true, V, NONE));
        rows.add(Arguments.of(V, null, false, V, NONE));
        rows.add(Arguments.of(V, S, true, S, RAISED));
        rows.add(Arguments.of(V, S, false, V, IGNORED));
        rows.add(Arguments.of(V, V, true, V, UNCHANGED));
        rows.add(Arguments.of(V, V, false, V, UNCHANGED));
        rows.add(Arguments.of(V, T, true, T, LOWERED));
        rows.add(Arguments.of(V, T, false, T, LOWERED));
        rows.add(Arguments.of(T, null, true, T, NONE));
        rows.add(Arguments.of(T, null, false, T, NONE));
        rows.add(Arguments.of(T, S, true, S, RAISED));
        rows.add(Arguments.of(T, S, false, T, IGNORED));
        rows.add(Arguments.of(T, V, true, V, RAISED));
        rows.add(Arguments.of(T, V, false, T, IGNORED));
        rows.add(Arguments.of(T, T, true, T, UNCHANGED));
        rows.add(Arguments.of(T, T, false, T, UNCHANGED));
        return rows.stream();
    }

    @ParameterizedTest(name = "binding {0}, override {1}, faw {2} -> {3} {4}")
    @MethodSource("table")
    void decide(IssuerClass binding, IssuerClass override, boolean fawAtTarget, IssuerClass effective,
            ImportOverrideOutcome outcome) {
        ImportIssuerPolicy.IssuerDecision d = ImportIssuerPolicy.decide(binding, override, fawAtTarget);
        assertEquals(effective, d.effective());
        assertEquals(outcome, d.outcome());
    }
}
