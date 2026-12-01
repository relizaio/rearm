/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import io.reliza.common.CommonVariables.InstallationType;
import io.reliza.common.LogSafe;
import io.reliza.model.BrandingPreset;

/**
 * SAFE-38 t19 (REQ-3805): the refusal for a stored address the validator rejects names the address through
 * LogSafe, says it cannot be changed in the application, and names the remedy of the installation type.
 */
class UserServiceSignupMessageTest {

	private static final String STORED = "a@example.invalid";

	@Test
	void saasNamesTheBrandingSupportContact() {
		BrandingPreset b = BrandingPreset.DEFAULT;
		String expected = UserService.SIGNUP_ACCOUNT_EMAIL_INVALID_PREFIX + STORED
				+ UserService.SIGNUP_ACCOUNT_EMAIL_NOT_CHANGEABLE
				+ "Contact " + b.supportName() + " at " + b.supportEmail() + " to have it corrected.";
		assertEquals(expected, UserService.accountEmailInvalidMessage(STORED, InstallationType.SAAS, b));
	}

	@Test
	void everyOtherInstallationTypeNamesTheAdministrator() {
		for (InstallationType it : new InstallationType[] {InstallationType.OSS, InstallationType.DEMO,
				InstallationType.MANAGED_SERVICE}) {
			String msg = UserService.accountEmailInvalidMessage(STORED, it, BrandingPreset.DEFAULT);
			assertTrue(msg.startsWith(UserService.SIGNUP_ACCOUNT_EMAIL_INVALID_PREFIX + STORED
					+ UserService.SIGNUP_ACCOUNT_EMAIL_NOT_CHANGEABLE), it + ": " + msg);
			assertTrue(msg.endsWith(UserService.SIGNUP_REMEDY_SELF_HOSTED), it + ": " + msg);
			assertFalse(msg.contains(BrandingPreset.DEFAULT.supportEmail()), it + ": " + msg);
		}
	}

	@Test
	void theStoredAddressIsBoundedAndHasNoControlCharacter() {
		String stored = "x\ny" + "z".repeat(297);
		assertEquals(300, stored.length());
		String msg = UserService.accountEmailInvalidMessage(stored, InstallationType.OSS, BrandingPreset.DEFAULT);
		assertEquals(UserService.SIGNUP_ACCOUNT_EMAIL_INVALID_PREFIX + LogSafe.text(stored)
				+ UserService.SIGNUP_ACCOUNT_EMAIL_NOT_CHANGEABLE + UserService.SIGNUP_REMEDY_SELF_HOSTED, msg);
		assertFalse(msg.contains("\n"), msg);
		assertTrue(msg.contains("x?y"), msg);
		assertFalse(msg.contains("z".repeat(LogSafe.MAX_LENGTH)), msg);
	}
}
