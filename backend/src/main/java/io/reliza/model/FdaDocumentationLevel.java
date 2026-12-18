/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

/**
 * The FDA documentation level the manufacturer states for a version (FDAW-230, FDA premarket software guidance
 * 2023). ReARM records it and does not check it; null wherever it is stored means "not stated".
 */
public enum FdaDocumentationLevel {
	BASIC, ENHANCED
}
