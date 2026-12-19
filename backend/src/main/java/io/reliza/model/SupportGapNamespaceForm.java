/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

/**
 * The form of a missing group (FDAW-22 3.3 item 2): a whole purl type (or the keys that are not purls), one
 * type and namespace, or the components of a type that have no namespace.
 */
public enum SupportGapNamespaceForm {
	TYPE, NAMESPACE, NO_NAMESPACE
}
