/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

/**
 * The kind of credential behind an inbound import or a VEX proposal accept (SAFE-1 REQ-100,
 * REQ-115): a signed-in user, or a programmatic key by its type. A CLI browser-login session is the
 * key it is bound to. Used in logs, on the accepted VEX proposal and by the import authority report.
 */
public enum ImportPrincipal {
	USER, USER_KEY, FREEFORM_KEY, FEDERATED_KEY, COMPONENT_KEY, ORGANIZATION_RW_KEY, OTHER_KEY, NONE
}
