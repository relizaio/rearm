/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.LinkedList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.common.Utils.ArtifactBelongsTo;
import io.reliza.model.IssuerClass;
import io.reliza.model.ReleaseData;

/** SAFE-1 REQ-104: the issuer class a binding implies, one assertion per row of the table. */
class ImportOriginTest {

    private final UUID inbound = UUID.randomUUID();
    private final UUID outbound = UUID.randomUUID();
    private final UUID both = UUID.randomUUID();
    private final Set<UUID> outboundOfVariants = Set.of(outbound, both);
    private final ReleaseData rd = release(List.of(inbound, both));

    @Test
    void releaseBindingIsSelf() {
        assertEquals(IssuerClass.SELF, ImportOrigin.of(ArtifactBelongsTo.RELEASE, rd, null, outboundOfVariants).bindingIssuer());
    }

    @Test
    void sceBindingIsSelf() {
        assertEquals(IssuerClass.SELF, ImportOrigin.of(ArtifactBelongsTo.SCE, rd, null, outboundOfVariants).bindingIssuer());
    }

    @Test
    void inboundDeliverableIsVendor() {
        assertEquals(IssuerClass.VENDOR, ImportOrigin.of(ArtifactBelongsTo.DELIVERABLE, rd, inbound, outboundOfVariants).bindingIssuer());
    }

    @Test
    void outboundDeliverableOfAVariantIsSelf() {
        assertEquals(IssuerClass.SELF, ImportOrigin.of(ArtifactBelongsTo.DELIVERABLE, rd, outbound, outboundOfVariants).bindingIssuer());
    }

    @Test
    void aDeliverableBothInboundAndOutboundIsVendor() {
        assertEquals(IssuerClass.VENDOR, ImportOrigin.of(ArtifactBelongsTo.DELIVERABLE, rd, both, outboundOfVariants).bindingIssuer());
    }

    @Test
    void aNullDeliverableIsVendor() {
        assertEquals(IssuerClass.VENDOR, ImportOrigin.of(ArtifactBelongsTo.DELIVERABLE, rd, null, outboundOfVariants).bindingIssuer());
    }

    @Test
    void aDeliverableNeitherInboundNorOutboundIsVendor() {
        assertEquals(IssuerClass.VENDOR,
            ImportOrigin.of(ArtifactBelongsTo.DELIVERABLE, rd, UUID.randomUUID(), outboundOfVariants).bindingIssuer());
    }

    @Test
    void anyOtherBindingIsThirdParty() {
        for (ArtifactBelongsTo b : ArtifactBelongsTo.values()) {
            if (b == ArtifactBelongsTo.RELEASE || b == ArtifactBelongsTo.SCE || b == ArtifactBelongsTo.DELIVERABLE) continue;
            assertEquals(IssuerClass.THIRD_PARTY, ImportOrigin.of(b, rd, null, outboundOfVariants).bindingIssuer(), b.name());
        }
        assertEquals(IssuerClass.THIRD_PARTY, ImportOrigin.of(null, rd, null, outboundOfVariants).bindingIssuer());
    }

    @Test
    void theOriginKeepsItsBinding() {
        assertEquals(ArtifactBelongsTo.DELIVERABLE,
            ImportOrigin.of(ArtifactBelongsTo.DELIVERABLE, rd, outbound, outboundOfVariants).belongsTo());
    }

    private static ReleaseData release(List<UUID> inboundDeliverables) {
        ReleaseData r = new ReleaseData();
        ReflectionTestUtils.setField(r, "uuid", UUID.randomUUID());
        r.setInboundDeliverables(new LinkedList<>(inboundDeliverables));
        return r;
    }
}
