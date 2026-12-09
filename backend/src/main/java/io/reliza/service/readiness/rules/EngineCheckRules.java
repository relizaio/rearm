/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service.readiness.rules;

import java.util.List;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.reliza.service.readiness.ReadinessRule;
import io.reliza.service.readiness.ReadinessVerbs;

/**
 * Rows 1 to 10 of FDAW-16 3.5 as one literal table, each row a bean of {@link EngineCheckRule}; the order is ten
 * times the row number. {@link #ENGINE_IDS} is the ten engine ids in that order, what the check report reader takes
 * from the engine's fda-premarket profile.
 */
@Configuration
public class EngineCheckRules {

	public static final List<EngineCheckRule> TABLE = List.of(
			new EngineCheckRule("SBOM_AUTHOR", "fda.baseline.author-name", "SBOM author", null, 10),
			new EngineCheckRule("SBOM_TIMESTAMP", "fda.baseline.timestamp", "SBOM timestamp", null, 20),
			new EngineCheckRule("SBOM_SUPPLIER", "fda.baseline.supplier-name", "Supplier name",
					ReadinessVerbs.ADD_SUPPLIERS, 30),
			new EngineCheckRule("SBOM_COMPONENT_NAME", "fda.baseline.component-name", "Component name", null, 40),
			new EngineCheckRule("SBOM_VERSION", "fda.baseline.version-string", "Component version", null, 50),
			new EngineCheckRule("SBOM_HASH", EngineCheckRule.HASH_ENGINE_ID, "Component hash",
					ReadinessVerbs.JUSTIFY_HASHES, 60),
			new EngineCheckRule("SBOM_IDENTIFIER", "fda.baseline.unique-identifier", "Unique identifier",
					ReadinessVerbs.DESCRIBE_VENDORED, 70),
			new EngineCheckRule("SBOM_RELATIONSHIP", "fda.baseline.relationship", "Dependency relationships", null, 80),
			new EngineCheckRule("SUPPORT_LEVEL", "fda.component.support-level", "Level of support",
					ReadinessVerbs.ASSESS_SUPPORT, 90),
			new EngineCheckRule("SUPPORT_END_DATE", "fda.component.end-of-support", "End-of-support date",
					ReadinessVerbs.ASSESS_SUPPORT, 100));

	public static final List<String> ENGINE_IDS = TABLE.stream().map(EngineCheckRule::engineId).toList();

	@Bean
	ReadinessRule sbomAuthorRule() {
		return TABLE.get(0);
	}

	@Bean
	ReadinessRule sbomTimestampRule() {
		return TABLE.get(1);
	}

	@Bean
	ReadinessRule sbomSupplierRule() {
		return TABLE.get(2);
	}

	@Bean
	ReadinessRule sbomComponentNameRule() {
		return TABLE.get(3);
	}

	@Bean
	ReadinessRule sbomVersionRule() {
		return TABLE.get(4);
	}

	@Bean
	ReadinessRule sbomHashRule() {
		return TABLE.get(5);
	}

	@Bean
	ReadinessRule sbomIdentifierRule() {
		return TABLE.get(6);
	}

	@Bean
	ReadinessRule sbomRelationshipRule() {
		return TABLE.get(7);
	}

	@Bean
	ReadinessRule supportLevelRule() {
		return TABLE.get(8);
	}

	@Bean
	ReadinessRule supportEndDateRule() {
		return TABLE.get(9);
	}
}
