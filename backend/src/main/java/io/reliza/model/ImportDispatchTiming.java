/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

/**
 * When a programmatic upload part dispatches the imports of the artifacts it stored (SAFE-3
 * REQ-301). IN_PART: inside the part, as every upload did before. AFTER_ALL_PARTS: a type whose
 * handler asks for it ({@code ArtifactImportHandler.dispatchAfterInventoryCommit}) is returned
 * unimported and dispatched after the call's last part, once every part's attach and reconcile
 * marker have committed; the call attaches a BOM.
 */
public enum ImportDispatchTiming { IN_PART, AFTER_ALL_PARTS }
