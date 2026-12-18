/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import java.util.Map;

import io.reliza.common.Utils;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.AnalysisScope;
import io.reliza.model.AssessmentFields;
import io.reliza.model.VulnAnalysis;
import io.reliza.model.VulnAnalysisData;
import io.reliza.model.dto.CreateVulnAnalysisDto;
import io.reliza.model.WhoUpdated;
import io.reliza.repositories.VulnAnalysisRepository;
import tools.jackson.core.type.TypeReference;

/**
 * FDAW-222 T-8: a record as stored before FDAW-222; never in main sources. Since FDAW-222 the service refuses a
 * residual risk conclusion field sent at ORG or RESOURCE_GROUP scope, so a test that needs an organization-wide
 * record holding a conclusion (legacy data, which the service still reads, carries forward and withdraws) seeds it
 * here: the record is created through the service with the four conclusion fields of {@code dto} set to null, and
 * those four values are then written onto the record's single history entry and its mirror fields, exactly as
 * {@link VulnAnalysisData#addAnalysisHistoryEntry} would have stored them (a blank text stored as null, a Not
 * acceptable conclusion without a plan stored with Out-of-cycle), and the same entity is saved through the
 * repository: the revision is unchanged and the record keeps one history entry.
 */
public final class LegacyOrgConclusion {

	private LegacyOrgConclusion() {}

	/** True when {@code dto} is a write the service now refuses: a conclusion field at ORG or RESOURCE_GROUP. */
	public static boolean needed(CreateVulnAnalysisDto dto) {
		return (AnalysisScope.ORG == dto.getScope() || AnalysisScope.RESOURCE_GROUP == dto.getScope())
				&& (null != dto.getResidualRiskAcceptability() || null != dto.getResidualRiskRationale()
						|| null != dto.getRiskFileReference() || null != dto.getPatchDisposition());
	}

	/** {@link #seed} when {@link #needed}, else the ordinary create. */
	public static VulnAnalysisData create(VulnAnalysisService service, VulnAnalysisRepository repository,
			CreateVulnAnalysisDto dto, WhoUpdated wu) throws RelizaException {
		return needed(dto) ? seed(service, repository, dto, wu) : service.createVulnAnalysis(dto, wu);
	}

	public static VulnAnalysisData seed(VulnAnalysisService service, VulnAnalysisRepository repository,
			CreateVulnAnalysisDto dto, WhoUpdated wu) throws RelizaException {
		AssessmentFields conclusion = new AssessmentFields(null, null, null, dto.getResidualRiskAcceptability(),
				dto.getResidualRiskRationale(), dto.getRiskFileReference(), dto.getPatchDisposition())
				.validated().withUpdatePlanRule(null);
		CreateVulnAnalysisDto withoutConclusion = Utils.OM.convertValue(dto, CreateVulnAnalysisDto.class);
		withoutConclusion.setResidualRiskAcceptability(null);
		withoutConclusion.setResidualRiskRationale(null);
		withoutConclusion.setRiskFileReference(null);
		withoutConclusion.setPatchDisposition(null);
		VulnAnalysisData created = service.createVulnAnalysis(withoutConclusion, wu);
		VulnAnalysis va = repository.findById(created.getUuid()).orElseThrow();
		VulnAnalysisData vad = VulnAnalysisData.dataFromRecord(va);
		String rationale = blankAsNull(conclusion.residualRiskRationale());
		String reference = blankAsNull(conclusion.riskFileReference());
		vad.setResidualRiskAcceptability(conclusion.residualRiskAcceptability());
		vad.setResidualRiskRationale(rationale);
		vad.setRiskFileReference(reference);
		vad.setPatchDisposition(conclusion.patchDisposition());
		VulnAnalysisData.AnalysisHistory only = vad.getAnalysisHistory().get(0);
		only.setResidualRiskAcceptability(conclusion.residualRiskAcceptability());
		only.setResidualRiskRationale(rationale);
		only.setRiskFileReference(reference);
		only.setPatchDisposition(conclusion.patchDisposition());
		va.setRecordData(Utils.OM.convertValue(vad, new TypeReference<Map<String, Object>>() {}));
		return VulnAnalysisData.dataFromRecord(repository.save(va));
	}

	private static String blankAsNull(String text) {
		return null == text || text.isBlank() ? null : text;
	}
}
