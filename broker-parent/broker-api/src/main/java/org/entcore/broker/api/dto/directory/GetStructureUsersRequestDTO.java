package org.entcore.broker.api.dto.directory;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.beans.Transient;

/**
 * DTO for requesting user by its ENT ID with basic profile information, classes informations and hobbies
 * @deprecated Replaced by the contract io.edifice.directory.v1 of edifice-events-definition (generated DTOs and io.edifice.directory.events.DirectoryBrokerListener).
 */
@Deprecated
public class GetStructureUsersRequestDTO {
    private final String structureId;

    @JsonCreator
    public GetStructureUsersRequestDTO(@JsonProperty("structureId") String structureId) {
        this.structureId = structureId;
    }

    public String getStructureId() {
        return structureId;
    }

    @Transient
    public boolean isValid() {
        return structureId != null && !structureId.trim().isEmpty();
    }
}
