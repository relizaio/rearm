/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.when;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;

import com.github.packageurl.PackageURL;

import io.reliza.model.ArtifactSbomComponent;
import io.reliza.model.OverlayRuleMatcher;
import io.reliza.model.OverlayRuleMatcherForm;
import io.reliza.model.SupportBulkAct;
import io.reliza.model.SupportBulkActKind;
import io.reliza.model.SupportBulkSelector;
import io.reliza.model.SupportBulkSelectorForm;
import io.reliza.model.SupportGapFact;
import io.reliza.model.SupportGapFactSummary;
import io.reliza.repositories.SbomOverlayRuleRepository;
import io.reliza.repositories.SupportBulkActRepository;
import io.reliza.repositories.SupportGapRepository;
import io.reliza.repositories.SupportGapRepository.GapGroupRow;

/**
 * FDAW-418 test 5: every caller of the stored-namespace decoder (the selector, the rule matcher, and the gap groups at
 * the namespace entries and at a bulk receipt's ref) decodes exactly once through the one helper,
 * {@link SupportBulkSelector#decodedNamespace(String, String)}. 5a and 5b run the real helper through each real path;
 * 5c to 5e hold each caller to the helper with a static mock and a marker answer, which a caller with its own copy of
 * the body cannot give.
 */
@ExtendWith(MockitoExtension.class)
class NamespaceDecoderCallersTest {

	private static final UUID ORG = UUID.randomUUID();
	private static final UUID RELEASE = UUID.randomUUID();

	@Mock private SbomComponentService sbomComponentService;
	@Mock private SupportGapRepository supportGapRepository;
	@Mock private SbomOverlayRuleRepository ruleRepository;
	@Mock private SupportBulkActRepository bulkActRepository;
	@Mock private UserService userService;
	@InjectMocks private SupportGapService supportGapService;

	/** A row of the gap aggregate: only the members a MISSING or a BULK group reads. */
	private record Row(String getKind, String getBulkAct, String getPurlType, String getNamespaceKey, long getCnt)
			implements GapGroupRow {
		@Override public String getRuleUuid() { return null; }
		@Override public String getRuleVersion() { return null; }
		@Override public String getBasis() { return null; }
		@Override public String getReason() { return null; }
	}

	/**
	 * The SUPPORT_DATA summary of a release with one MISSING group of {@code type}/{@code nsKey} and one BULK group
	 * whose NAMESPACE receipt names {@code type}/{@code actNs}.
	 */
	private SupportGapFactSummary gaps(String type, String nsKey, String actNs) {
		ArtifactSbomComponent c = new ArtifactSbomComponent();
		c.setSbomComponentUuid(UUID.randomUUID());
		when(sbomComponentService.resolveReleaseArtifactComponents(RELEASE)).thenReturn(List.of(c));
		UUID actUuid = UUID.randomUUID();
		List<GapGroupRow> supportData = List.of(new Row("MISSING", null, type, nsKey, 1),
				new Row("BULK", actUuid.toString(), null, null, 1));
		when(supportGapRepository.groupsOf(any(), any(), any(), any(), any(), any(), any(), any()))
				.thenAnswer(i -> SupportGapFact.SUPPORT_DATA.name().equals(i.getArgument(2)) ? supportData : List.of());
		SupportBulkAct act = new SupportBulkAct();
		act.setUuid(actUuid);
		act.setOrg(ORG);
		act.setKind(SupportBulkActKind.LEVEL_OF_SUPPORT);
		act.setAssertedBy(null);
		Map<String, Object> selector = new LinkedHashMap<>();
		selector.put("form", SupportBulkSelectorForm.NAMESPACE.name());
		selector.put("type", type);
		selector.put("namespace", actNs);
		act.setSelector(selector);
		when(bulkActRepository.findByOrgAndUuidIn(eq(ORG), any())).thenReturn(List.of(act));
		SupportGapFactSummary s = supportGapService.summarise(ORG, RELEASE).facts().get(0);
		assertEquals(SupportGapFact.SUPPORT_DATA, s.fact());
		return s;
	}

	private static MockedStatic<SupportBulkSelector> markedHelper() {
		MockedStatic<SupportBulkSelector> m = mockStatic(SupportBulkSelector.class, Mockito.CALLS_REAL_METHODS);
		m.when(() -> SupportBulkSelector.decodedNamespace(anyString(), anyString()))
				.thenAnswer(i -> "helper(" + i.getArgument(0) + "," + i.getArgument(1) + ")");
		return m;
	}

	@Test
	void eachCallerDecodesTheStoredNamespaceExactlyOnce() throws Exception {
		SupportBulkSelector selector = new SupportBulkSelector(SupportBulkSelectorForm.NAMESPACE, "npm", "%2540babel");
		assertEquals("%40babel", selector.decodedNamespace());
		assertTrue(selector.matches(new PackageURL("pkg:npm/%2540babel/x")));
		assertFalse(selector.matches(new PackageURL("pkg:npm/%40babel/x")));
		assertEquals("%40babel",
				new OverlayRuleMatcher(OverlayRuleMatcherForm.NAMESPACE, "npm", "%2540babel", null, null)
						.decodedNamespace());
		SupportGapFactSummary s = gaps("npm", "%2540babel", "%2540babel");
		assertEquals("%40babel", s.missingByNamespace().get(0).namespace());
		assertEquals("%2540babel", s.missingByNamespace().get(0).namespaceKey());
		assertEquals("%40babel", s.sources().get(0).bulkAct().namespace());
	}

	@Test
	void theGapGroupsDecodeANamespaceOfAPlusType() {
		SupportGapFactSummary s = gaps("c++", "%40acme", "%40acme");
		assertEquals("@acme", s.missingByNamespace().get(0).namespace());
		assertEquals("@acme", s.sources().get(0).bulkAct().namespace());
	}

	@Test
	void theSelectorDelegatesToTheOneDecoder() {
		try (MockedStatic<SupportBulkSelector> m = markedHelper()) {
			assertEquals("helper(npm,%40babel)",
					new SupportBulkSelector(SupportBulkSelectorForm.NAMESPACE, "npm", "%40babel").decodedNamespace());
			m.verify(() -> SupportBulkSelector.decodedNamespace(anyString(), anyString()), times(1));
		}
	}

	@Test
	void theRuleMatcherDelegatesToTheOneDecoder() {
		try (MockedStatic<SupportBulkSelector> m = markedHelper()) {
			assertEquals("helper(npm,%40babel)",
					new OverlayRuleMatcher(OverlayRuleMatcherForm.NAMESPACE, "npm", "%40babel", null, null)
							.decodedNamespace());
			m.verify(() -> SupportBulkSelector.decodedNamespace(anyString(), anyString()), times(1));
		}
	}

	@Test
	void theGapServiceDelegatesToTheOneDecoderAtBothSites() {
		try (MockedStatic<SupportBulkSelector> m = markedHelper()) {
			SupportGapFactSummary s = gaps("npm", "%40babel", "%40acme");
			assertEquals("helper(npm,%40babel)", s.missingByNamespace().get(0).namespace());
			assertEquals("helper(npm,%40acme)", s.sources().get(0).bulkAct().namespace());
			m.verify(() -> SupportBulkSelector.decodedNamespace("npm", "%40babel"), times(1));
			m.verify(() -> SupportBulkSelector.decodedNamespace("npm", "%40acme"), times(1));
			m.verify(() -> SupportBulkSelector.decodedNamespace(anyString(), anyString()), times(2));
		}
	}
}
