/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model.dto.notifications;

import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import io.reliza.model.NotificationOutboxEvent;
import io.reliza.model.PackageKind;
import io.reliza.model.SubmissionActKind;
import io.reliza.model.SubmissionState;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.annotation.JsonDeserialize;
import tools.jackson.databind.deser.std.StdDeserializer;

/**
 * Typed accessor for the JSONB payload on {@link NotificationOutboxEvent} when {@code eventType}
 * is {@code RELEASE_SUBMISSION_CREATED} or {@code RELEASE_SUBMISSION_WITHDRAWN} (task TEA-35).
 * Decision E14: the shared release ref, then identifiers and enums, and no free text of its own,
 * because the chat formatters escape nothing; a consumer reads the version record through GraphQL
 * with the uuids named here.
 *
 * @param version the version written, the one a cancellation tombstones, or the Sent version a withdrawal withdraws
 * @param act FINALIZE, CANCEL or WITHDRAW (FDAW-10); read through {@link ActReader}, so a value an
 *     instance of the old build writes still reads, and one nobody knows reads as null
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ReleaseSubmissionPayload(
        ReleaseRef release,
        UUID submission,
        PackageKind kind,
        SubmissionState state,
        int version,
        @JsonDeserialize(using = ActReader.class) SubmissionActKind act) {

    /**
     * The one plain rendering every channel uses: "Release c 1.0: FDA premarket submission v2
     * finalized (new version)" (FDAW-78 R22: the kind by its label; a null kind reads "regulatory").
     */
    @JsonIgnore
    public String headline() {
        String name = null == release ? "release" : (release.componentName() + " " + release.version());
        String what = SubmissionActKind.FINALIZE == act ? (1 == version ? "finalized" : "finalized (new version)")
                : SubmissionActKind.CANCEL == act ? "cancelled" : SubmissionActKind.WITHDRAW == act ? "withdrawn" : "updated";
        return "Release " + name + ": " + (null == kind ? "regulatory" : kind.label()) + " submission v" + version + " " + what;
    }

    /**
     * The tolerant reader of {@code act} (FDAW-31 3.9): {@code CREATED} and {@code RESUBMITTED} read as
     * FINALIZE, {@code WITHDRAWN} and {@code CANCELLED} as CANCEL (an instance of the old build may write
     * them after V107 ran), a {@link SubmissionActKind} name as itself, and anything else (another
     * string, a number, an object) as null. Case-sensitive, as V107 is.
     */
    public static final class ActReader extends StdDeserializer<SubmissionActKind> {

        public ActReader() {
            super(SubmissionActKind.class);
        }

        @Override
        public SubmissionActKind deserialize(JsonParser p, DeserializationContext ctxt) {
            if (JsonToken.VALUE_STRING != p.currentToken()) {
                p.skipChildren();
                return null;
            }
            return of(p.getString());
        }

        static SubmissionActKind of(String name) {
            switch (name) {
            case "CREATED", "RESUBMITTED":
                return SubmissionActKind.FINALIZE;
            case "WITHDRAWN", "CANCELLED":
                return SubmissionActKind.CANCEL;
            default:
                for (SubmissionActKind k : SubmissionActKind.values()) {
                    if (k.name().equals(name)) return k;
                }
                return null;
            }
        }
    }
}
