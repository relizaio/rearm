/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model.dto;

import java.time.ZonedDateTime;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnore;

/**
 * In-memory mirror of one OpenVEX statement. Field names match the OpenVEX 0.2.0 spec. The six serialised components
 * are the statement JSON and its hash; the trailing ones (FDAW-211 / FDAW-175 3.2a) travel beside them and are not
 * serialised: the statement's position in {@code statements[]}, its product references (subcomponents with their
 * product), {@code vulnerability.aliases} and its timestamp (else the document's).
 */
public record OpenVexStatement(
    String vulnerability,
    List<String> products,
    String status,
    String justification,
    String impactStatement,
    String actionStatement,
    @JsonIgnore int index,
    @JsonIgnore List<StatementRef> references,
    @JsonIgnore List<String> aliases,
    @JsonIgnore ZonedDateTime statedAt
) {

    public OpenVexStatement(String vulnerability, List<String> products, String status, String justification,
            String impactStatement, String actionStatement) {
        this(vulnerability, products, status, justification, impactStatement, actionStatement, 0, List.of(),
            List.of(), null);
    }
}
