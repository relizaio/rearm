/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.ZonedDateTime;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import io.reliza.common.CommonVariables.ArtifactCoverageType;
import io.reliza.common.Utils;
import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.model.SbomProfileData.SbomComponentScope;
import io.reliza.model.SbomProfileData.SbomDependencyDepth;
import io.reliza.model.SbomProfileData.SbomExcludedScope;
import io.reliza.model.SbomProfileData.SbomInternalMetadata;
import io.reliza.model.SbomProfileData.SbomLocalPaths;
import io.reliza.model.SbomProfileData.SbomOptionalDependencies;
import io.reliza.model.SbomProfileData.SbomPersonalData;
import io.reliza.model.SbomProfileData.SbomSourceKind;
import io.reliza.model.SbomProfileData.SbomSupportMetadata;
import io.reliza.model.SbomProfileData.SbomVulnerabilityDocuments;
import io.reliza.service.RebomService.BomStructureType;

/** Task TEA-27, design 4.4: the SBOM profile data class, its key, defaults, round trip and adapters. */
class SbomProfileDataTest {

	private static SbomProfileData everyFieldSet() {
		SbomProfileData d = new SbomProfileData();
		d.setUuid(UUID.randomUUID());
		d.setOrg(UUID.randomUUID());
		d.setScope(SettingsScope.COMPONENT);
		d.setObject(UUID.randomUUID());
		d.setName("fda-premarket.v2");
		d.setMode(ScopedSettingsMode.OVERRIDE);
		d.setFollowedPerspective(UUID.randomUUID());
		d.setDescription("The premarket shape");
		d.setDependencyDepth(SbomDependencyDepth.TOP_LEVEL_ONLY);
		d.setComponentScope(SbomComponentScope.RUNTIME_ONLY);
		d.setStructure(BomStructureType.HIERARCHICAL);
		d.setSources(Set.of(SbomSourceKind.SOURCE_CODE, SbomSourceKind.DELIVERABLE));
		d.setExcludedCoverage(Set.of(ArtifactCoverageType.BUILD_TIME));
		d.setSupportMetadata(SbomSupportMetadata.INCLUDE);
		d.setInternalMetadata(SbomInternalMetadata.INCLUDE);
		d.setVulnerabilityDocuments(SbomVulnerabilityDocuments.NONE);
		d.setExcludedScope(SbomExcludedScope.INCLUDE);
		d.setPersonalData(SbomPersonalData.INCLUDE);
		d.setLocalPaths(SbomLocalPaths.INCLUDE);
		d.setLastUpdatedBy(UUID.randomUUID());
		return d;
	}

	/** The entity of {@code d} with its key columns, as a save writes them. */
	private static SbomProfile entityOf(SbomProfileData d) {
		SbomProfile e = new SbomProfile();
		e.setUuid(d.getUuid());
		e.setOrg(d.getOrg());
		e.setScope(d.getScope());
		e.setObjectUuid(d.getObject());
		e.setName(d.getName());
		e.setRevision(4);
		e.setCreatedDate(ZonedDateTime.now().minusDays(1));
		e.setRecordData(d.toRecordData());
		return e;
	}

	@Test
	void everyFieldSetRoundTrips() {
		SbomProfileData d = everyFieldSet();
		SbomProfile e = entityOf(d);
		SbomProfileData back = SbomProfileData.dataFromRecord(e);
		assertEquals(4, back.getRevision());
		assertEquals(e.getCreatedDate(), back.getCreatedDate());
		assertEquals(d.getLastUpdatedBy(), back.getLastUpdatedBy(), "RelizaDataParent fields survive");
		d.setRevision(4);
		d.setCreatedDate(e.getCreatedDate());
		assertEquals(d, back);
		assertEquals(SbomComponentScope.RUNTIME_ONLY, back.getComponentScope());
		assertEquals(SbomExcludedScope.INCLUDE, back.getExcludedScope());
		assertEquals(SbomPersonalData.INCLUDE, back.getPersonalData());
		assertEquals(SbomLocalPaths.INCLUDE, back.getLocalPaths());
		assertEquals(List.of(SbomSourceKind.DELIVERABLE, SbomSourceKind.SOURCE_CODE), List.copyOf(back.getSources()),
				"sets read back in enum order");
		assertFalse(e.getRecordData().containsKey("revision"), "the revision is the entity's, not the record's");
	}

	@Test
	void theColumnsAreTheKeyWhenTheRecordLacksThem() {
		// F-2: a record without uuid, org, scope, object and name still reads back keyed.
		SbomProfileData d = everyFieldSet();
		SbomProfile e = entityOf(d);
		Map<String, Object> record = d.toRecordData();
		for (String k : List.of("uuid", "org", "scope", "object", "name")) record.remove(k);
		e.setRecordData(record);
		SbomProfileData back = SbomProfileData.dataFromRecord(e);
		assertEquals(e.getUuid(), back.getUuid());
		assertEquals(e.getOrg(), back.getOrg());
		assertEquals(SettingsScope.COMPONENT, back.getScope());
		assertEquals(e.getObjectUuid(), back.getObject());
		assertEquals("fda-premarket.v2", back.getName());
	}

	@Test
	void theColumnsWinWhenTheRecordDisagrees() {
		SbomProfileData d = everyFieldSet();
		SbomProfile e = entityOf(d);
		Map<String, Object> record = d.toRecordData();
		record.put("uuid", UUID.randomUUID().toString());
		record.put("org", UUID.randomUUID().toString());
		record.put("scope", "PERSPECTIVE");
		record.put("object", UUID.randomUUID().toString());
		record.put("name", "other");
		e.setRecordData(record);
		SbomProfileData back = SbomProfileData.dataFromRecord(e);
		assertEquals(e.getUuid(), back.getUuid());
		assertEquals(e.getOrg(), back.getOrg());
		assertEquals(SettingsScope.COMPONENT, back.getScope());
		assertEquals(e.getObjectUuid(), back.getObject());
		assertEquals("fda-premarket.v2", back.getName());

		// At ORGANIZATION the object column is NULL and so is the object read back.
		e.setScope(SettingsScope.ORGANIZATION);
		e.setObjectUuid(null);
		SbomProfileData org = SbomProfileData.dataFromRecord(e);
		assertEquals(SettingsScope.ORGANIZATION, org.getScope());
		assertNull(org.getObject());
	}

	@Test
	void adaptersMapOntoTheMergePath() {
		// The TEA-2 cases of TeaProfileDataTest, moved with the adapters.
		SbomProfileData d = SbomProfileData.builtInDefault(UUID.randomUUID());
		assertTrue(d.belongsToFilter().isEmpty(), "all three sources: no filter");
		d.setSources(Set.of(SbomSourceKind.SOURCE_CODE));
		assertEquals(Set.of(ArtifactBelongsTo.SCE), d.belongsToFilter());
		d.setSources(Set.of(SbomSourceKind.DELIVERABLE, SbomSourceKind.RELEASE));
		assertEquals(Set.of(ArtifactBelongsTo.DELIVERABLE, ArtifactBelongsTo.RELEASE), d.belongsToFilter());

		assertFalse(d.tldOnly());
		d.setDependencyDepth(SbomDependencyDepth.TOP_LEVEL_ONLY);
		assertTrue(d.tldOnly());

		assertFalse(d.ignoreDev());
		d.setComponentScope(SbomComponentScope.RUNTIME_ONLY);
		assertTrue(d.ignoreDev());
		d.setComponentScope(null);
		assertFalse(d.ignoreDev(), "null reads ALL");

		// FDAW-19: each keep adapter is true iff its knob is INCLUDE; null reads EXCLUDE
		assertFalse(d.keepExcludedScope());
		assertFalse(d.keepPersonalData());
		assertFalse(d.keepLocalPaths());
		d.setExcludedScope(SbomExcludedScope.INCLUDE);
		assertTrue(d.keepExcludedScope());
		assertFalse(d.keepPersonalData());
		assertFalse(d.keepLocalPaths());
		d.setExcludedScope(null);
		d.setPersonalData(SbomPersonalData.INCLUDE);
		assertFalse(d.keepExcludedScope());
		assertTrue(d.keepPersonalData());
		assertFalse(d.keepLocalPaths());
		d.setPersonalData(null);
		d.setLocalPaths(SbomLocalPaths.INCLUDE);
		assertFalse(d.keepExcludedScope());
		assertFalse(d.keepPersonalData());
		assertTrue(d.keepLocalPaths());
		d.setLocalPaths(null);
		assertFalse(d.keepExcludedScope(), "null reads EXCLUDE");
		assertFalse(d.keepPersonalData(), "null reads EXCLUDE");
		assertFalse(d.keepLocalPaths(), "null reads EXCLUDE");
		d.setExcludedScope(SbomExcludedScope.EXCLUDE);
		d.setPersonalData(SbomPersonalData.EXCLUDE);
		d.setLocalPaths(SbomLocalPaths.EXCLUDE);
		assertFalse(d.keepExcludedScope());
		assertFalse(d.keepPersonalData());
		assertFalse(d.keepLocalPaths());

		assertEquals(List.of(ArtifactCoverageType.DEV, ArtifactCoverageType.TEST), d.excludeCoverageTypes());
		d.setExcludedCoverage(Set.of(ArtifactCoverageType.BUILD_TIME, ArtifactCoverageType.DEV));
		assertEquals(List.of(ArtifactCoverageType.DEV, ArtifactCoverageType.BUILD_TIME), d.excludeCoverageTypes(),
				"enum order");
		d.setExcludedCoverage(Set.of());
		assertTrue(d.excludeCoverageTypes().isEmpty());
	}

	@Test
	void copyIsDetached() {
		SbomProfileData d = everyFieldSet();
		d.setRevision(2);
		SbomProfileData c = d.copy();
		assertEquals(d, c);
		assertEquals(SbomComponentScope.RUNTIME_ONLY, c.getComponentScope(), "copy keeps the four (FDAW-19)");
		assertEquals(SbomExcludedScope.INCLUDE, c.getExcludedScope());
		assertEquals(SbomPersonalData.INCLUDE, c.getPersonalData());
		assertEquals(SbomLocalPaths.INCLUDE, c.getLocalPaths());
		c.setSupportMetadata(SbomSupportMetadata.EXCLUDE);
		assertEquals(SbomSupportMetadata.INCLUDE, d.getSupportMetadata());
	}

	@Test
	void builtInDefaultCarriesEveryDecidedDefault() {
		UUID org = UUID.randomUUID();
		SbomProfileData d = SbomProfileData.builtInDefault(org);
		assertEquals(org, d.getOrg());
		assertEquals(SettingsScope.ORGANIZATION, d.getScope());
		assertEquals("default", d.getName());
		assertEquals(SbomProfileData.DEFAULT_NAME, d.getName());
		assertNull(d.getUuid());
		assertNull(d.getObject());
		assertNull(d.getMode());
		assertEquals("Built-in defaults", d.getDescription());
		assertEquals(SbomDependencyDepth.FULL, d.getDependencyDepth());
		assertEquals(SbomComponentScope.ALL, d.getComponentScope());
		assertEquals(SbomOptionalDependencies.INCLUDE, d.getOptionalDependencies(), "the derived alias");
		assertEquals(BomStructureType.FLAT, d.getStructure());
		assertEquals(EnumSet.allOf(SbomSourceKind.class), d.getSources());
		assertEquals(EnumSet.of(ArtifactCoverageType.DEV, ArtifactCoverageType.TEST), d.getExcludedCoverage());
		assertEquals(SbomSupportMetadata.EXCLUDE, d.getSupportMetadata());
		assertEquals(SbomInternalMetadata.EXCLUDE, d.getInternalMetadata());
		assertEquals(SbomVulnerabilityDocuments.NONE, d.getVulnerabilityDocuments());
		assertEquals(SbomExcludedScope.EXCLUDE, d.getExcludedScope());
		assertEquals(SbomPersonalData.EXCLUDE, d.getPersonalData());
		assertEquals(SbomLocalPaths.EXCLUDE, d.getLocalPaths());
	}

	@Test
	void builtInFdaCarriesTheRecipe() {
		// FDAW-19 3.4: the FDA premarket recipe, BUILD_TIME in the coverage exclusion included.
		UUID org = UUID.randomUUID();
		SbomProfileData d = SbomProfileData.builtInFda(org);
		assertEquals(org, d.getOrg());
		assertEquals(SettingsScope.ORGANIZATION, d.getScope());
		assertEquals("fda", d.getName());
		assertEquals(SbomProfileData.FDA_NAME, d.getName());
		assertNull(d.getUuid());
		assertNull(d.getObject());
		assertNull(d.getMode());
		assertEquals("Built-in FDA premarket recipe", d.getDescription());
		assertEquals(SbomDependencyDepth.FULL, d.getDependencyDepth());
		assertEquals(SbomComponentScope.RUNTIME_ONLY, d.getComponentScope());
		assertEquals(SbomOptionalDependencies.EXCLUDE, d.getOptionalDependencies(), "the derived alias");
		assertEquals(BomStructureType.FLAT, d.getStructure());
		assertEquals(EnumSet.allOf(SbomSourceKind.class), d.getSources());
		assertEquals(EnumSet.of(ArtifactCoverageType.DEV, ArtifactCoverageType.TEST, ArtifactCoverageType.BUILD_TIME),
				d.getExcludedCoverage());
		assertEquals(SbomSupportMetadata.INCLUDE, d.getSupportMetadata());
		assertEquals(SbomInternalMetadata.EXCLUDE, d.getInternalMetadata());
		assertEquals(SbomExcludedScope.EXCLUDE, d.getExcludedScope());
		assertEquals(SbomPersonalData.EXCLUDE, d.getPersonalData());
		assertEquals(SbomLocalPaths.EXCLUDE, d.getLocalPaths());
		assertEquals(SbomVulnerabilityDocuments.NONE, d.getVulnerabilityDocuments());
		assertTrue(d.ignoreDev());
		assertFalse(d.keepExcludedScope() || d.keepPersonalData() || d.keepLocalPaths());
	}

	/** A record as the profile's own save writes it, with {@code changes} applied (null removes the key). */
	private static SbomProfile entityWithRecord(Object... changes) {
		SbomProfileData d = everyFieldSet();
		SbomProfile e = entityOf(d);
		Map<String, Object> record = d.toRecordData();
		for (int i = 0; i < changes.length; i += 2) {
			if (null == changes[i + 1]) record.remove((String) changes[i]);
			else record.put((String) changes[i], changes[i + 1]);
		}
		e.setRecordData(record);
		return e;
	}

	@Test
	void theLegacyKeyReadsAsComponentScope() {
		// FDAW-19 3.1 Stored: a record with the pre-rename key alone reads through the alias setter; a
		// record with both keys reads componentScope whatever the order; the new key alone reads it.
		assertEquals(SbomComponentScope.RUNTIME_ONLY, SbomProfileData.dataFromRecord(
				entityWithRecord("componentScope", null, "optionalDependencies", "EXCLUDE")).getComponentScope());
		assertEquals(SbomComponentScope.ALL, SbomProfileData.dataFromRecord(
				entityWithRecord("componentScope", null, "optionalDependencies", "INCLUDE")).getComponentScope());
		assertNull(SbomProfileData.dataFromRecord(
				entityWithRecord("componentScope", null, "optionalDependencies", null)).getComponentScope());

		// both keys, contradicting each other, in either order: componentScope wins
		SbomProfile newFirst = entityWithRecord("componentScope", null, "optionalDependencies", null);
		Map<String, Object> ordered = new LinkedHashMap<>(newFirst.getRecordData());
		ordered.put("componentScope", "ALL");
		ordered.put("optionalDependencies", "EXCLUDE");
		newFirst.setRecordData(ordered);
		assertEquals(SbomComponentScope.ALL, SbomProfileData.dataFromRecord(newFirst).getComponentScope());
		SbomProfile oldFirst = entityWithRecord("componentScope", null, "optionalDependencies", null);
		ordered = new LinkedHashMap<>(oldFirst.getRecordData());
		ordered.put("optionalDependencies", "EXCLUDE");
		ordered.put("componentScope", "ALL");
		oldFirst.setRecordData(ordered);
		assertEquals(SbomComponentScope.ALL, SbomProfileData.dataFromRecord(oldFirst).getComponentScope());

		assertEquals(SbomComponentScope.RUNTIME_ONLY, SbomProfileData.dataFromRecord(
				entityWithRecord("componentScope", "RUNTIME_ONLY", "optionalDependencies", null)).getComponentScope());
	}

	/** The record reader of the release before FDAW-19: optionalDependencies and nothing of the four. */
	@JsonIgnoreProperties(ignoreUnknown = true)
	static class PreRenameRecipe {
		public SbomOptionalDependencies optionalDependencies;
	}

	@Test
	void theRecordCarriesTheDerivedAliasThePreviousReleaseReads() {
		// FDAW-19 3.1, F-3: the record carries componentScope and the derived optionalDependencies, so a
		// rollback reads every row as saved.
		for (SbomComponentScope scope : SbomComponentScope.values()) {
			SbomProfileData d = everyFieldSet();
			d.setComponentScope(scope);
			Map<String, Object> record = d.toRecordData();
			SbomOptionalDependencies expected = SbomComponentScope.RUNTIME_ONLY == scope
					? SbomOptionalDependencies.EXCLUDE : SbomOptionalDependencies.INCLUDE;
			assertEquals(scope.name(), String.valueOf(record.get("componentScope")));
			assertEquals(expected.name(), String.valueOf(record.get("optionalDependencies")));
			assertEquals(expected, d.getOptionalDependencies());
			assertEquals(expected, Utils.OM.convertValue(record, PreRenameRecipe.class).optionalDependencies,
					"the previous release reads the row as saved");
		}
		SbomProfileData none = everyFieldSet();
		none.setComponentScope(null);
		assertNull(none.getOptionalDependencies());
		assertNull(none.toRecordData().get("optionalDependencies"));
	}

	@ParameterizedTest
	@ValueSource(strings = { "default", "fda-premarket.v2", "A", "0_x", "Default" })
	void theNamePatternAccepts(String name) {
		assertTrue(SbomProfileData.isValidName(name), name);
	}

	@Test
	void theNamePatternRefuses() {
		for (String name : List.of("", ".default", "-x", "_x", "two words", " default", "default ", "tab\tname",
				"a".repeat(65), "d\u00e9faut", "\u0430bc", "a/b", "a:b")) {
			assertFalse(SbomProfileData.isValidName(name), name);
		}
		assertFalse(SbomProfileData.isValidName(null));
		assertTrue(SbomProfileData.isValidName("a".repeat(64)), "64 characters is the most");
	}
}
