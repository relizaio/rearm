/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import graphql.language.Description;
import graphql.language.EnumTypeDefinition;
import graphql.language.FieldDefinition;
import graphql.language.ObjectTypeDefinition;
import graphql.schema.idl.SchemaParser;
import graphql.schema.idl.TypeDefinitionRegistry;

/**
 * The descriptions TPF-352 child 2 adds or changes in {@code user.graphqls} (design 3.4; mutation round 1), word for
 * word: the three queries that now list branch links, the supersession enum and its two fields. The client
 * generators and the API reference are made from them. Whitespace and line breaks of a description are not compared.
 */
class ReleaseReferenceBranchReadDescriptionsTest {

	private static TypeDefinitionRegistry registry;

	@BeforeAll
	static void parse() throws IOException {
		try (InputStream in = ReleaseReferenceBranchReadDescriptionsTest.class.getResourceAsStream("/schema/user.graphqls")) {
			assertNotNull(in, "user.graphqls is on the classpath");
			registry = new SchemaParser().parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
		}
	}

	private static String text(Description d) {
		assertNotNull(d, "a description");
		return d.getContent().replaceAll("\\s+", " ").trim();
	}

	private static String ofField(String type, String field) {
		ObjectTypeDefinition t = registry.getTypeOrNull(type, ObjectTypeDefinition.class);
		assertNotNull(t, type);
		FieldDefinition f = t.getFieldDefinitions().stream().filter(x -> field.equals(x.getName())).findFirst()
				.orElse(null);
		assertNotNull(f, type + "." + field);
		return text(f.getDescription());
	}

	@Test
	void theQueryOfASourceReleaseSaysItAlsoHoldsTheLiveLinksOfItsBranch() {
		assertEquals("The release references of a source release with a status, newest first (TPF-306): at most 400 of the"
				+ " links the caller may see, a live one with its scope. Read on the release; a link is served only when the"
				+ " caller reads both of its components. With status ACTIVE the list also holds the live links of the"
				+ " release's branch, each with its supersession for this release.",
				ofField("Query", "releaseReferencesOfSource"));
	}

	@Test
	void theQueryToAReleaseSaysWhatABranchLinkIsListedWith() {
		assertEquals("The live release references of a type that reach a release (TPF-306): pins on it and, for DESCRIBES,"
				+ " ranges of its component that hold its version. Without scope. Read on the release; a link is served"
				+ " only when the caller reads both of its components. A link that starts at a branch is listed with the"
				+ " release it resolves to now as source, and with source null while no release of the branch has reached"
				+ " its minLifecycle.", ofField("Query", "releaseReferencesToRelease"));
	}

	@Test
	void theNewQueryOfABranchIsDescribed() {
		assertEquals("The release references that start at a branch or feature set, with a status, newest first (TPF-352):"
				+ " at most 400 of the links the caller may see, a live one with its scope, its resolved release and its"
				+ " supersession. Read on the branch; a link is served only when the caller reads both of its components.",
				ofField("Query", "releaseReferencesOfSourceBranch"));
	}

	@Test
	void theSupersessionEnumStatesTheRuleOfEachValue() {
		EnumTypeDefinition e = registry.getTypeOrNull("ReleaseReferenceSupersession", EnumTypeDefinition.class);
		assertNotNull(e);
		assertEquals("Whether a live DESCRIBES link has been superseded, for the release in question: in"
				+ " releaseReferencesOfSource the release asked for, elsewhere the release the link is served with. A release"
				+ " link is CURRENT, or SUPERSEDED once a newer release of its source release's branch has reached ASSEMBLED."
				+ " A branch link is judged by its own minLifecycle. With L the newest release of the branch that has reached"
				+ " it: in releaseReferencesOfSource CURRENT on L, SUPERSEDED on a release older than L, NOT_IN_EFFECT on a"
				+ " release newer than L and when there is no L; in the other queries CURRENT when there is an L and"
				+ " NOT_IN_EFFECT when there is none.", text(e.getDescription()));
	}

	@Test
	void theTwoFieldsOfALinkSayWhenTheyAreSet() {
		assertEquals("Live DESCRIBES links only; null on an archived link and on a DERIVED_FROM link.",
				ofField("ReleaseReference", "supersession"));
		assertEquals("Set exactly when supersession is SUPERSEDED. For a release link: the newest release of its branch that"
				+ " has reached ASSEMBLED. For a branch link: the release it resolves to, the newest that has reached its"
				+ " minLifecycle.", ofField("ReleaseReference", "supersededBy"));
	}
}
