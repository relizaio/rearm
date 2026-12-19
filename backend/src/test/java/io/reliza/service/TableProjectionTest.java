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

		JsonNode expected = json("""
				{'components':[
				  {'name':'a','group':'g','version':'1','purl':'pkg:npm/g/a@1','author':'au','publisher':'pu',
				   'licenses':[{'license':{'id':'MIT'}},{'license':{'name':'Custom'}},{'expression':'MIT OR Apache-2.0'}]},
				  {'name':'b','version':'2'}
				]}
				""");
		assertEquals(expected, TableProjection.of(bom));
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
