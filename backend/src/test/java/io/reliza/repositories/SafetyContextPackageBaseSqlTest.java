/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.repositories;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import io.reliza.common.Utils;
import io.reliza.model.SafetyContextData;
import io.reliza.ws.App;

/** SAFE-2 REQ-211: the SQL package-base expression (V124's index expression) equals SafetyContextData.packageBase. */
@SpringBootTest(classes = {App.class})
class SafetyContextPackageBaseSqlTest {

	@Autowired private NamedParameterJdbcTemplate jdbc;

	@Test
	void sqlPackageBaseEqualsJava() {
		for (String purl : List.of("pkg:npm/%40acme/pump@1.1.0", "pkg:maven/g/a@1.0?type=jar", "pkg:generic/a@1#sub/dir",
				"pkg:generic/a", "pkg:deb/debian/curl@7.0%2B1?arch=amd64", "pkg:generic/a#sub@x?y")) {
			String sql = jdbc.queryForObject("SELECT " + VariableQueries.SAFETY_CONTEXT_PACKAGE_BASE
					+ " FROM (SELECT CAST(:j AS jsonb) AS record_data) r",
				Map.of("j", Utils.OM.writeValueAsString(Map.of("componentPurl", purl))), String.class);
			assertEquals(SafetyContextData.packageBase(purl), sql, purl);
		}
	}
}
