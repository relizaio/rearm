/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.registryhash;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.common.Utils;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.OrganizationData;
import io.reliza.model.RegistryHashOrgSettings;
import io.reliza.model.WhoUpdated;
import io.reliza.service.GetOrganizationService;
import io.reliza.service.OrganizationService;
import io.reliza.ws.RelizaConfigProps;

/**
 * FDAW-168 T-6 (built as FDAW-207): the organization setting's refusals, each with its text (architecture 3.7), the
 * patterns trimmed and de-duplicated in order, and (panel 4: every new key boxed) the setting read from organization
 * JSON written before it existed.
 */
class RegistryHashSettingsTest {

	static final UUID ORG = UUID.randomUUID();
	static final WhoUpdated WU = WhoUpdated.getAutoWhoUpdated();

	RegistryHashService service;
	RelizaConfigProps props;
	OrganizationService organizationService;

	@BeforeEach
	void setUp() {
		service = new RegistryHashService();
		props = new RelizaConfigProps();
		props.getRegistryHashes().setEnabled(true);
		organizationService = mock(OrganizationService.class);
		GetOrganizationService orgs = mock(GetOrganizationService.class);
		when(orgs.getOrganizationData(any())).thenReturn(Optional.of(new OrganizationData()));
		ReflectionTestUtils.setField(service, "relizaConfigProps", props);
		ReflectionTestUtils.setField(service, "organizationService", organizationService);
		ReflectionTestUtils.setField(service, "getOrganizationService", orgs);
	}

	String refusal(boolean enabled, List<String> patterns) {
		return assertThrows(RelizaException.class, () -> service.setSettings(ORG, enabled, patterns, WU)).getMessage();
	}

	@Test
	void eachRefusalHasItsText() throws Exception {
		props.getRegistryHashes().setEnabled(false);
		assertEquals("Package registry lookups are not available on this installation", refusal(true, List.of()));
		service.setSettings(ORG, false, List.of("@acme/"), WU);
		verify(organizationService).setRegistryHashSettings(eq(ORG),
				eq(new RegistryHashOrgSettings(false, List.of("@acme/"))), any());

		props.getRegistryHashes().setEnabled(true);
		List<String> many = new ArrayList<>(Collections.nCopies(101, "x"));
		assertEquals("At most 100 skip patterns are allowed", refusal(true, many));
		assertEquals("A skip pattern is blank", refusal(true, List.of("@acme/", "   ")));
		assertEquals("A skip pattern is longer than 256 characters", refusal(true, List.of("a".repeat(257))));
		assertEquals("A skip pattern holds a control or format character", refusal(true, List.of("a\u0007b")));
		assertEquals("A skip pattern holds a control or format character", refusal(true, List.of("a\u200Bb")));
		assertEquals("A skip pattern holds a control or format character", refusal(true, List.of("a\u202Eb")));
		verify(organizationService, never()).setRegistryHashSettings(eq(ORG),
				eq(new RegistryHashOrgSettings(true, many)), any());
	}

	@Test
	void patternsAreTrimmedAndDeduplicatedInOrder() throws Exception {
		assertEquals(List.of("@acme/", "internal", "@ACME/"),
				RegistryHashService.normalizedPatterns(List.of(" @acme/ ", "internal", "@acme/", "\t@ACME/\n")));
		assertEquals(List.of(), RegistryHashService.normalizedPatterns(null));
		assertEquals(List.of("x"), RegistryHashService.normalizedPatterns(Collections.nCopies(100, "x")), "100 is allowed");
		assertEquals(List.of("a".repeat(256)), RegistryHashService.normalizedPatterns(List.of("a".repeat(256))));
		service.setSettings(ORG, true, List.of(" b ", "a", "b"), WU);
		verify(organizationService).setRegistryHashSettings(eq(ORG),
				eq(new RegistryHashOrgSettings(true, List.of("b", "a"))), any());
	}

	@Test
	void anOrganizationWrittenBeforeTheSettingReadsOff() throws Exception {
		OrganizationData.Settings old = Utils.OM.readValue("{\"defaultView\":\"SECURITY\",\"fdaPremarketOn\":true}",
				OrganizationData.Settings.class);
		assertNull(old.getRegistryHashes());
		RegistryHashOrgSettings partial = Utils.OM.readValue("{\"enabled\":true}", RegistryHashOrgSettings.class);
		assertTrue(partial.isOn());
		assertEquals(List.of(), partial.patternsOrEmpty());
		RegistryHashOrgSettings empty = Utils.OM.readValue("{}", RegistryHashOrgSettings.class);
		assertFalse(empty.isOn());
		assertNull(empty.enabled());
		OrganizationData.Settings round = Utils.OM.readValue(Utils.OM.writeValueAsString(withSetting()),
				OrganizationData.Settings.class);
		assertEquals(new RegistryHashOrgSettings(true, List.of("@acme/")), round.getRegistryHashes());
		assertFalse(Utils.OM.writeValueAsString(round.getRegistryHashes()).contains("on\""),
				"no derived field is written");
	}

	static OrganizationData.Settings withSetting() {
		OrganizationData.Settings s = new OrganizationData.Settings();
		s.setRegistryHashes(new RegistryHashOrgSettings(true, List.of("@acme/")));
		return s;
	}
}
