/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.Test;

import graphql.language.AstPrinter;
import graphql.language.InputObjectTypeDefinition;
import graphql.language.InputValueDefinition;
import graphql.schema.idl.SchemaParser;
import graphql.schema.idl.TypeDefinitionRegistry;

/**
 * TPF-275 5.3, mutation round for TPF-276: the words of the descriptions that tell a client what a
 * component reference may be (a uuid or a name), what an unknown name does, what a name sent with
 * vcsUri must be, what createComponentIfMissing and createComponentName do with a name, and what the
 * pull request upsert does with one. The descriptions are the only change the schema file gets, and
 * a field taken out of the schema stops the application (so only a test that reads the file fails
 * by an assertion); the types of the described fields are pinned beside their words.
 */
class ComponentByNameSchemaTest {

	private static final String COMPONENT = "Component UUID, or for an organization-scoped or FREEFORM key the name of the "
			+ "component: matched ignoring case and surrounding spaces among the active components and products of the "
			+ "organization, and it must match exactly one. An unknown name is an error unless createComponentIfMissing is "
			+ "true, which then creates the component under that name. When vcsUri is also sent, a name must be the name of "
			+ "a component of that repository (a component with no repository and a product are refused).";

	private static final String CREATE_IF_MISSING = "Create the component when it does not exist: looked up by component when "
			+ "that is a name, otherwise by vcsUri and repoPath. Needs vcsUri. Two calls that create the same name, or the same "
			+ "repository and path, at once get one component; a call that waits longer than 30 seconds for the other is told "
			+ "to retry. An ambiguous name never creates.";

	private static final String CREATE_NAME = "Name of a component created through createComponentIfMissing when component "
			+ "is not a name (otherwise derived from vcsUri and repoPath). With a name in component leave it out: that name is "
			+ "used, and a different value is refused. Ignored when the component already exists.";

	private static final String SYNCHRONIZE = "Component UUID, or for an organization-scoped or FREEFORM key the unique name "
			+ "of an active component or product of the organization (never created here). When vcsUri is also sent, a name "
			+ "must be the name of a component of that repository.";

	private static final String PULL_REQUEST = "Target VCS resolution. With a COMPONENT API key the component is implicit (the "
			+ "key identifies it) -- `component` / `vcsUri` are not needed. With an ORGANIZATION_RW or FREEFORM key, supply "
			+ "either `component` (UUID or unique name of the target component, whose VCS is used) or the (`vcsUri`, "
			+ "`repoPath`) pair plus optionally `vcsDisplayName`. A name is matched ignoring case and surrounding spaces "
			+ "among the active components and products of the organization; an unknown name is an error, nothing is created "
			+ "and the pull request is not registered by repository instead. When both are present, `component` wins and "
			+ "repoPath is ignored; vcsUri is ignored with a UUID, and with a name it must be that component's repository.";

	private static InputObjectTypeDefinition input(String name) throws Exception {
		try (Reader r = new InputStreamReader(ComponentByNameSchemaTest.class.getResourceAsStream("/schema/programmatic.graphqls"),
				StandardCharsets.UTF_8)) {
			TypeDefinitionRegistry registry = new SchemaParser().parse(r);
			return registry.getTypes(InputObjectTypeDefinition.class).stream().filter(t -> t.getName().equals(name)).findFirst()
					.orElseThrow(() -> new AssertionError("no input type " + name));
		}
	}

	private static InputValueDefinition field(InputObjectTypeDefinition t, String name) {
		return t.getInputValueDefinitions().stream().filter(f -> f.getName().equals(name)).findFirst()
				.orElseThrow(() -> new AssertionError("no field " + name + " on " + t.getName()));
	}

	private static String words(InputValueDefinition f) {
		assertNotNull(f.getDescription(), f.getName() + " has a description");
		return f.getDescription().getContent().trim().replaceAll("\\s+", " ");
	}

	private static void assertDescribed(InputObjectTypeDefinition t, String field, String type, String words) {
		InputValueDefinition f = field(t, field);
		assertEquals(type, AstPrinter.printAst(f.getType()), t.getName() + "." + field + " type");
		assertNull(f.getDefaultValue(), t.getName() + "." + field + " has no default");
		assertEquals(words, words(f), t.getName() + "." + field);
	}

	@Test
	void getNewVersionInputTellsWhatAComponentReferenceAndTheCreationFieldsDo() throws Exception {
		InputObjectTypeDefinition t = input("GetNewVersionInput");
		assertDescribed(t, "component", "ID", COMPONENT);
		assertDescribed(t, "createComponentIfMissing", "Boolean", CREATE_IF_MISSING);
		assertDescribed(t, "createComponentName", "String", CREATE_NAME);
	}

	@Test
	void releaseInputProgTellsTheSame() throws Exception {
		InputObjectTypeDefinition t = input("ReleaseInputProg");
		assertDescribed(t, "component", "ID", COMPONENT);
		assertDescribed(t, "createComponentIfMissing", "Boolean", CREATE_IF_MISSING);
		assertDescribed(t, "createComponentName", "String", CREATE_NAME);
	}

	@Test
	void synchronizeBranchInputSaysItNeverCreates() throws Exception {
		assertDescribed(input("SynchronizeBranchInput"), "component", "String", SYNCHRONIZE);
	}

	@Test
	void theUpsertAcceptsANameAndSaysWhatAnUnknownOneAndAVcsUriDo() throws Exception {
		InputObjectTypeDefinition t = input("PullRequestUpsertProgrammaticInput");
		assertDescribed(t, "component", "ID", PULL_REQUEST);
		// the fields the description speaks of are the ones the input has
		List<String> names = t.getInputValueDefinitions().stream().map(InputValueDefinition::getName).toList();
		assertTrue(names.containsAll(List.of("component", "vcsUri", "repoPath", "vcsDisplayName")), names.toString());
		assertEquals("String", AstPrinter.printAst(field(t, "vcsUri").getType()));
		assertEquals("String", AstPrinter.printAst(field(t, "repoPath").getType()));
		assertEquals("String", AstPrinter.printAst(field(t, "vcsDisplayName").getType()));
	}

	/** The component description of the two creating inputs is one text; the neighbours of the creation fields keep their place. */
	@Test
	void theCreationFieldsStayWhereTheyWere() throws Exception {
		for (String name : new String[] { "GetNewVersionInput", "ReleaseInputProg" }) {
			List<String> names = input(name).getInputValueDefinitions().stream().map(InputValueDefinition::getName).toList();
			int created = names.indexOf("createComponentIfMissing");
			assertEquals("vcsDisplayName", names.get(created - 1), name);
			assertEquals("createComponentName", names.get(created + 1), name);
			assertEquals("createComponentVersionSchema", names.get(created + 2), name);
			assertEquals("createComponentFeatureBranchVersionSchema", names.get(created + 3), name);
		}
	}
}
