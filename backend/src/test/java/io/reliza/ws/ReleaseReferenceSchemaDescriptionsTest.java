/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import graphql.language.Description;
import graphql.language.EnumTypeDefinition;
import graphql.language.FieldDefinition;
import graphql.language.InputObjectTypeDefinition;
import graphql.language.ObjectTypeDefinition;
import graphql.schema.idl.SchemaParser;
import graphql.schema.idl.TypeDefinitionRegistry;

/**
 * The descriptions TPF-352 adds to {@code user.graphqls} (design 3.4, mutation round 1), word for word: the client
 * generators and the API reference are made from them, so what a field says about a branch link is part of the
 * schema. Whitespace and line breaks of a description are not compared.
 */
class ReleaseReferenceSchemaDescriptionsTest {

	private static TypeDefinitionRegistry registry;

	@BeforeAll
	static void parse() throws IOException {
		try (InputStream in = ReleaseReferenceSchemaDescriptionsTest.class.getResourceAsStream("/schema/user.graphqls")) {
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

	private static String ofInput(String field) {
		InputObjectTypeDefinition t = registry.getTypeOrNull("ReleaseReferenceInput", InputObjectTypeDefinition.class);
		assertNotNull(t);
		return text(t.getInputValueDefinitions().stream().filter(x -> field.equals(x.getName())).findFirst()
				.orElseThrow().getDescription());
	}

	@Test
	void theLifecycleOfABranchLinkSaysWhatHasReachedMeans() {
		EnumTypeDefinition e = registry.getTypeOrNull("ReleaseReferenceMinLifecycle", EnumTypeDefinition.class);
		assertNotNull(e);
		assertEquals("The lifecycle of a branch link: the link stands for the newest release of its branch that has"
				+ " reached it. A release has reached a lifecycle when it is at that lifecycle or at a later one; a"
				+ " cancelled, rejected or pending release has reached none.", text(e.getDescription()));
	}

	@Test
	void theBranchAndTheFieldsOfABranchLinkAreDescribed() {
		ObjectTypeDefinition branch = registry.getTypeOrNull("ReleaseReferenceBranch", ObjectTypeDefinition.class);
		assertNotNull(branch);
		assertEquals("A branch or feature set as a link shows it.", text(branch.getDescription()));
		assertEquals("The release that is the source of the link now: of a release link its source release; of a branch"
				+ " link the release it resolves to, and null while no release of the branch has reached minLifecycle"
				+ " (and on an archived branch link).", ofField("ReleaseReference", "source"));
		assertEquals("BRANCH only.", ofField("ReleaseReference", "sourceBranch"));
		assertEquals("BRANCH only.", ofField("ReleaseReference", "minLifecycle"));
	}

	@Test
	void theInputSaysWhichSourceAndWhichLifecycleItTakes() {
		assertEquals("Exactly one of sourceRelease and sourceBranch.", ofInput("sourceRelease"));
		assertEquals("sourceBranch only; ASSEMBLED when absent.", ofInput("minLifecycle"));
	}

	@Test
	void theMutationSaysThatABranchMayBeTheSource() {
		String create = ofField("Mutation", "createReleaseReference");
		assertTrue(create.endsWith("A DESCRIBES link may name sourceBranch instead of sourceRelease: it then stands for the"
				+ " newest release of that branch that has reached minLifecycle (ASSEMBLED when absent)."), create);
		assertTrue(create.contains("A refusal of a rule carries extensions.code RELEASE_REFERENCE_REFUSED and"
				+ " extensions.reason."), create);
	}
}
