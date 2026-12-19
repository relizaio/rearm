/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

import io.reliza.exceptions.IdentifierValueRefusedException;
import io.reliza.model.tea.TeaComplianceDocumentType;
import io.reliza.model.tea.TeaIdentifierType;

public class RearmIdentifierVocabularyTest {

	private static final RearmIdentifierType CD = RearmIdentifierType.COMPLIANCE_DOCUMENT;

	/** components.schemas.compliance-document-type.enum of the TEA 1.0.0 specification file, in order. */
	@SuppressWarnings("unchecked")
	private static List<String> specificationComplianceValues() throws Exception {
		try (InputStream in = RearmIdentifierVocabularyTest.class.getResourceAsStream("/schema/tea-1.0.0-openapi.yaml")) {
			assertNotNull(in, "the TEA 1.0.0 specification file is a test resource");
			Map<String, Object> doc = new Yaml().load(in);
			Map<String, Object> schemas = (Map<String, Object>) ((Map<String, Object>) doc.get("components")).get("schemas");
			return (List<String>) ((Map<String, Object>) schemas.get("compliance-document-type")).get("enum");
		}
	}

	// T-2200
	@Test
	void complianceDocumentValuesAreTeasInTheSpecificationsOrder() throws Exception {
		assertEquals(21, RearmIdentifier.COMPLIANCE_DOCUMENT_VALUES.size());
		assertEquals(specificationComplianceValues(), RearmIdentifier.COMPLIANCE_DOCUMENT_VALUES);
		assertEquals(Arrays.stream(TeaComplianceDocumentType.values()).map(TeaComplianceDocumentType::getValue).toList(),
				RearmIdentifier.COMPLIANCE_DOCUMENT_VALUES);
		assertEquals(RearmIdentifier.COMPLIANCE_DOCUMENT_VALUES, RearmIdentifier.allowedValues(CD));
	}

	// T-2201
	@Test
	void complianceDocumentMembershipIsExact() {
		for (String v : RearmIdentifier.COMPLIANCE_DOCUMENT_VALUES) {
			assertTrue(RearmIdentifier.valueAllowed(CD, v), v);
		}
		List<String> refused = Arrays.asList("FedRAMP", "fedramp", "FEDRAMP ", " FEDRAMP", "", null, "SOC2",
				"https://example.com/doc", "FEDR\u0410MP");
		for (String v : refused) {
			assertFalse(RearmIdentifier.valueAllowed(CD, v), String.valueOf(v));
		}
	}

	// T-2202 (replaces specificationValuesMustComeFromTheVocabulary and everyOtherTypeCarriesSomebodyElsesNamespace)
	@Test
	void specificationIsConstrainedAndNoThirdTypeIs() {
		assertTrue(RearmIdentifier.valueAllowed(RearmIdentifierType.SPECIFICATION, "REQUIREMENTS"));
		assertFalse(RearmIdentifier.valueAllowed(RearmIdentifierType.SPECIFICATION, "requirements"));
		assertFalse(RearmIdentifier.valueAllowed(RearmIdentifierType.SPECIFICATION, null));
		for (RearmIdentifierType t : List.of(RearmIdentifierType.PURL, RearmIdentifierType.CPE, RearmIdentifierType.TEI,
				RearmIdentifierType.UDI, RearmIdentifierType.SERIAL)) {
			assertTrue(RearmIdentifier.valueAllowed(t, "anything at all"), t.name());
			assertTrue(RearmIdentifier.valueAllowed(t, null), t.name());
		}
		assertTrue(RearmIdentifier.valueAllowed(null, "anything"));
		assertTrue(RearmIdentifier.valueAllowed(null, null));
		Set<String> constrained = Arrays.stream(RearmIdentifierType.values()).filter(RearmIdentifier::constrains)
				.map(RearmIdentifierType::name).collect(Collectors.toSet());
		assertEquals(Set.of("SPECIFICATION", "COMPLIANCE_DOCUMENT"), constrained);
		assertTrue(RearmIdentifier.allowedValues(RearmIdentifierType.PURL).isEmpty());
		assertEquals(Arrays.stream(RearmSpecificationType.values()).map(RearmSpecificationType::name).toList(),
				RearmIdentifier.allowedValues(RearmIdentifierType.SPECIFICATION));
	}

	@Test
	void specificationIsInternalToRearm() {
		// the TEA boundary keeps only types the generated TEA enum knows; SPECIFICATION is ours
		// until TEA standardises a document identifier of its own
		assertTrue(Arrays.stream(TeaIdentifierType.values())
				.noneMatch(t -> "SPECIFICATION".equals(t.name())));
	}

	// T-2104 (TPF-307): SYSTEM_MODEL is on the SPECIFICATION list, directly after THREAT_MODEL, and an
	// unknown value is still refused. The names are written out: the list compared with values() above
	// is true with or without the new constant.
	@Test
	void systemModelIsASpecificationValueAfterThreatModel() {
		RearmIdentifierType s = RearmIdentifierType.SPECIFICATION;
		String literal = "THREAT_MODEL, SYSTEM_MODEL, BOARD_REVIEW_ITEMS";
		assertTrue(RearmIdentifier.valueAllowed(s, "SYSTEM_MODEL"));
		for (String near : List.of("system_model", "SYSTEM-MODEL", "SYSTEM_MODEL ", "NOT_A_MODEL")) {
			assertFalse(RearmIdentifier.valueAllowed(s, near), "'" + near + "'");
		}
		assertTrue(String.join(", ", RearmIdentifier.allowedValues(s)).contains(literal));
		String message = new IdentifierValueRefusedException("p", s, "system_model").getMessage();
		assertTrue(message.startsWith("p: unknown SPECIFICATION identifier value 'system_model'; expected one of "), message);
		assertTrue(message.contains(literal), message);
		assertEquals(RearmSpecificationType.SYSTEM_MODEL, RearmSpecificationType.fromValue("SYSTEM_MODEL"));
		assertFalse(RearmIdentifier.valueAllowed(RearmIdentifierType.COMPLIANCE_DOCUMENT, "SYSTEM_MODEL"));
	}

	@Test
	void fromValueMatchesExactlyAndReportsUnknown() {
		assertEquals(RearmSpecificationType.CONOPS, RearmSpecificationType.fromValue("CONOPS"));
		assertNull(RearmSpecificationType.fromValue("Conops"));
		assertNull(RearmSpecificationType.fromValue(null));
	}
}
