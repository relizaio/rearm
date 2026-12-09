/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

/**
 * What an upload's issuer class override did (SAFE-1 REQ-103): none sent, equal to the binding,
 * lowered trust (always applied), raised trust (applied with Finding Analysis write at the target),
 * or ignored (a raise without that permission).
 */
public enum ImportOverrideOutcome { NONE, UNCHANGED, LOWERED, RAISED, IGNORED }
