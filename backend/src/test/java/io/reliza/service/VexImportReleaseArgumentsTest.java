/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

import io.reliza.exceptions.RelizaException;
import io.reliza.model.AnalysisScope;
import io.reliza.model.ImportMode;
import io.reliza.model.ReleaseData;
import io.reliza.model.WhoUpdated;
import io.reliza.model.dto.ReleaseVexImport.ReleaseVexImportRowRef;

/**
 * FDAW-345: the release VEX import's mode and scope refusals live once, in the service; the resolver calls them.
 * Unit test, no Spring, no database.
 */
class VexImportReleaseArgumentsTest {

    /** A CycloneDX JSON document: formatOf passes it, so a check that is skipped reaches the parser. */
    private static final byte[] CDX = "{\"bomFormat\":\"CycloneDX\",\"specVersion\":\"1.6\",\"vulnerabilities\":[]}"
            .getBytes(StandardCharsets.UTF_8);
    private static final List<ReleaseVexImportRowRef> ONE_ROW = List.of(new ReleaseVexImportRowRef(0, "k"));

    private UUID releaseUuid;
    private ReleaseData rd;
    private CdxVexParser cdx;
    private OpenVexParser openVex;

    /** The service as VexImportServiceCheckOrderTest builds it, with parser mocks that must never be called. */
    private VexImportService service() {
        VexImportService svc = new VexImportService();
        cdx = mock(CdxVexParser.class);
        openVex = mock(OpenVexParser.class);
        svc.cdxVexParser = cdx;
        svc.openVexParser = openVex;
        releaseUuid = UUID.randomUUID();
        rd = mock(ReleaseData.class);
        when(rd.getUuid()).thenReturn(releaseUuid);
        when(rd.getOrg()).thenReturn(UUID.randomUUID());
        when(rd.getComponent()).thenReturn(UUID.randomUUID());
        return svc;
    }

    private String apply(VexImportService svc, AnalysisScope scope, ImportMode mode, String digest,
            List<ReleaseVexImportRowRef> rows) {
        RelizaException e = assertThrows(RelizaException.class, () -> svc.applyToRelease(rd, CDX, "v.json", scope,
                null, null, mode, digest, rows, ImportAuthority.NONE, null, WhoUpdated.getAutoWhoUpdated()));
        verifyNoInteractions(cdx, openVex);
        return e.getMessage();
    }

    @Test
    void theModeCheckRefusesRejectAndNull() throws Exception {
        VexImportService.requireReleaseImportMode(ImportMode.AUTO_ACCEPT);
        VexImportService.requireReleaseImportMode(ImportMode.STAGE);
        RelizaException reject = assertThrows(RelizaException.class,
                () -> VexImportService.requireReleaseImportMode(ImportMode.REJECT));
        assertEquals("Mode must be AUTO_ACCEPT or STAGE", reject.getMessage());
        RelizaException missing = assertThrows(RelizaException.class,
                () -> VexImportService.requireReleaseImportMode(null));
        assertEquals(reject.getMessage(), missing.getMessage());
    }

    @Test
    void theScopeCheckReadsNullAsReleaseAndRefusesTheResourceGroup() throws Exception {
        assertEquals(AnalysisScope.RELEASE, VexImportService.releaseImportScope(null));
        for (AnalysisScope s : List.of(AnalysisScope.RELEASE, AnalysisScope.BRANCH, AnalysisScope.COMPONENT,
                AnalysisScope.ORG)) {
            assertEquals(s, VexImportService.releaseImportScope(s));
        }
        RelizaException e = assertThrows(RelizaException.class,
                () -> VexImportService.releaseImportScope(AnalysisScope.RESOURCE_GROUP));
        assertEquals("A VEX cannot be imported at the resource group scope", e.getMessage());
    }

    @Test
    void theSourceHoldsOneCopyAndCallsTheChecks() throws Exception {
        String resolver = Files.readString(Path.of("src/main/java/io/reliza/ws/ReleaseVexImportDataFetcher.java"));
        assertTrue(resolver.contains("package io.reliza.ws;"), "sanity: the resolver was read");
        assertFalse(resolver.contains("\"Mode must be"), "the resolver holds no copy of the mode text");
        assertFalse(resolver.contains("resource group scope"), "the resolver holds no copy of the scope text");
        assertTrue(resolver.contains("VexImportService.requireReleaseImportMode("));
        assertTrue(resolver.contains("VexImportService.releaseImportScope("));
        String service = Files.readString(Path.of("src/main/java/io/reliza/service/VexImportService.java"));
        assertTrue(service.contains("package io.reliza.service;"), "sanity: the service was read");
        for (String text : List.of(VexImportService.MODE_MESSAGE, VexImportService.RESOURCE_GROUP_MESSAGE)) {
            String quoted = '"' + text + '"';
            assertEquals(1, service.split(Pattern.quote(quoted), -1).length - 1,
                    "one copy of " + text);
        }
    }

    @Test
    void releaseTargetRefusesTheResourceGroupAndReadsNullAsRelease() throws Exception {
        service();
        RelizaException e = assertThrows(RelizaException.class,
                () -> VexImportService.releaseTarget(rd, AnalysisScope.RESOURCE_GROUP));
        assertEquals(VexImportService.RESOURCE_GROUP_MESSAGE, e.getMessage());
        VexImportService.ReleaseTarget t = VexImportService.releaseTarget(rd, null);
        assertEquals(AnalysisScope.RELEASE, t.scope());
        assertEquals(releaseUuid, t.scopeUuid());
    }

    @Test
    void previewAtTheResourceGroupScopeIsRefusedBeforeTheFileIsParsed() {
        VexImportService svc = service();
        RelizaException e = assertThrows(RelizaException.class,
                () -> svc.preview(rd, CDX, AnalysisScope.RESOURCE_GROUP, null, null));
        assertEquals(VexImportService.RESOURCE_GROUP_MESSAGE, e.getMessage());
        verifyNoInteractions(cdx, openVex);
    }

    @Test
    void applyRefusesTheModeAfterTheDigestAndRowChecksAndBeforeTheScope() {
        VexImportService svc = service();
        String digest = VexImportService.sha256Hex(CDX);
        // The digest wins over rows and mode.
        assertEquals(VexImportService.DIGEST_MISMATCH_MESSAGE,
                apply(svc, AnalysisScope.RELEASE, ImportMode.REJECT, "00", List.of()));
        // The row checks win over mode.
        assertEquals(VexImportService.NO_ROWS_MESSAGE,
                apply(svc, AnalysisScope.RELEASE, ImportMode.REJECT, digest, List.of()));
        assertEquals(VexImportService.TOO_MANY_ROWS_MESSAGE, apply(svc, AnalysisScope.RELEASE, ImportMode.REJECT,
                digest, Collections.nCopies(5001, ONE_ROW.get(0))));
        // Digest and rows pass: mode is refused, REJECT and null alike.
        assertEquals(VexImportService.MODE_MESSAGE,
                apply(svc, AnalysisScope.RELEASE, ImportMode.REJECT, digest, ONE_ROW));
        assertEquals(VexImportService.MODE_MESSAGE, apply(svc, AnalysisScope.RELEASE, null, digest, ONE_ROW));
        // Mode wins over the scope; with a good mode the scope refusal of releaseTarget is reached.
        assertEquals(VexImportService.MODE_MESSAGE,
                apply(svc, AnalysisScope.RESOURCE_GROUP, ImportMode.REJECT, digest, ONE_ROW));
        assertEquals(VexImportService.RESOURCE_GROUP_MESSAGE,
                apply(svc, AnalysisScope.RESOURCE_GROUP, ImportMode.AUTO_ACCEPT, digest, ONE_ROW));
    }
}
