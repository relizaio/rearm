/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import io.reliza.common.Utils;
import tools.jackson.databind.JsonNode;

/** FDAW-280 4.1 S6: the projection ReARM sends rebom's table renderers. */
class TableProjectionTest {

	private static JsonNode json(String s) {
		return Utils.OM.readTree(s.replace('\'', '"'));
	}

	@Test
	void keepsExactlyTheRenderedMembersOfEachTopLevelComponentInOrder() {
		JsonNode bom = json("""
				{'bomFormat':'CycloneDX','metadata':{'component':{'name':'root'},'properties':[{'name':'a','value':'b'}]},
				 'components':[
				  {'type':'library','bom-ref':'r1','name':'a','group':'g','version':'1','purl':'pkg:npm/g/a@1',
				   'author':'au','publisher':'pu','description':'d',
				   'licenses':[{'license':{'id':'MIT'}},{'license':{'name':'Custom'}},{'expression':'MIT OR Apache-2.0'}],
				   'properties':[{'name':'reliza:x','value':'y'}],'hashes':[{'alg':'SHA-256','content':'00'}],
				   'components':[{'name':'nested','purl':'pkg:npm/nested@1'}]},
				  'not an object',
				  {'name':'b','version':'2'}
				 ],
				 'dependencies':[{'ref':'r1','dependsOn':[]}]}
				""");

		// FDAW-416: bom-ref is a rendered member now, and the nested component is kept under its holder
		JsonNode expected = json("""
				{'components':[
				  {'name':'a','group':'g','version':'1','purl':'pkg:npm/g/a@1','author':'au','publisher':'pu',
				   'licenses':[{'license':{'id':'MIT'}},{'license':{'name':'Custom'}},{'expression':'MIT OR Apache-2.0'}],
				   'bom-ref':'r1','components':[{'name':'nested','purl':'pkg:npm/nested@1'}]},
				  {'name':'b','version':'2'}
				]}
				""");
		assertEquals(expected, TableProjection.of(bom));
	}

	/** FDAW-416 T-7: the tree is kept at every depth, each object with only the members, bom-ref included. */
	@Test
	void theTreeIsKeptAtEveryDepthWithOnlyTheRenderedMembers() {
		String full = "'name':'%s','group':'g','version':'1','purl':'pkg:npm/%s@1','author':'au','publisher':'pu',"
				+ "'licenses':[{'license':{'id':'MIT'}}],'bom-ref':'%s','description':'x',"
				+ "'properties':[{'name':'p','value':'v'}],'hashes':[{'alg':'SHA-256','content':'00'}]";
		String kept = "'name':'%s','group':'g','version':'1','purl':'pkg:npm/%s@1','author':'au','publisher':'pu',"
				+ "'licenses':[{'license':{'id':'MIT'}}],'bom-ref':'%s'";
		JsonNode bom = json("{'components':[{" + full.formatted("D", "D", "D") + ",'components':[{"
				+ full.formatted("n1", "n1", "n1") + ",'components':[{" + full.formatted("m", "m", "m")
				+ "}, 7]}, 'text', {'name':'odd','components':{'not':'an array'}}]}]}");
		JsonNode expected = json("{'components':[{" + kept.formatted("D", "D", "D") + ",'components':[{"
				+ kept.formatted("n1", "n1", "n1") + ",'components':[{" + kept.formatted("m", "m", "m")
				+ "}]}, {'name':'odd'}]}]}");
		assertEquals(expected, TableProjection.of(bom));
	}

	/** FDAW-416 T-7: 10000 levels deep returns without a StackOverflowError (explicit deque). */
	@Test
	void aVeryDeepTreeIsProjectedWithoutRecursion() {
		int depth = 10_000;
		tools.jackson.databind.node.ObjectNode bom = Utils.OM.createObjectNode();
		tools.jackson.databind.node.ObjectNode holder = bom.putArray("components").addObject();
		holder.put("bom-ref", "c0");
		for (int i = 1; i < depth; i++) {
			holder = holder.putArray("components").addObject();
			holder.put("bom-ref", "c" + i);
			holder.put("hashes", "dropped");
		}
		JsonNode node = TableProjection.of(bom).get("components").get(0);
		for (int i = 0; i < depth; i++) {
			assertEquals("c" + i, node.get("bom-ref").asText());
			assertEquals(i == depth - 1 ? 1 : 2, node.size());
			if (i < depth - 1) {
				node = node.get("components").get(0);
			}
		}
	}

	@Test
	void anAbsentMemberStaysAbsentAndNoNullIsWritten() {
		JsonNode p = TableProjection.of(json("{'components':[{'name':'only'}]}"));
		assertEquals(1, p.get("components").get(0).size());
		assertEquals(json("{'components':[{'name':'only'}]}"), p);
	}

	@Test
	void aDocumentWithoutComponentsAnswersAnEmptyList() {
		assertEquals(json("{'components':[]}"), TableProjection.of(json("{'bomFormat':'CycloneDX'}")));
		assertEquals(json("{'components':[]}"), TableProjection.of(json("{'components':{}}")));
		assertEquals(json("{'components':[]}"), TableProjection.of(null));
	}
}
