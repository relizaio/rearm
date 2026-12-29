/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

/** The state of a component's package registry lookup as GraphQL serves it (enum RegistryHashState, FDAW-168
 *  3.7): the stored RegistryHashState plus three states derived per component that no row holds. Output only;
 *  never stored. Constant names are the wire values. */
public enum RegistryHashLookupState {
    NOT_APPLICABLE, OFF, NOT_REQUESTED, PENDING, FOUND, NOT_FOUND, AMBIGUOUS, TOO_LARGE, MISMATCH, FAILED;

    /** The read-side state of a stored row. */
    public static RegistryHashLookupState of(RegistryHashState stored) {
        return switch (stored) {
            case PENDING -> PENDING;
            case FOUND -> FOUND;
            case NOT_FOUND -> NOT_FOUND;
            case AMBIGUOUS -> AMBIGUOUS;
            case TOO_LARGE -> TOO_LARGE;
            case MISMATCH -> MISMATCH;
            case FAILED -> FAILED;
        };
    }
}
