package org.entcore.broker.api.dto.directory;

import java.util.Map;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * DTO for responding with user display names mapped to their ENT IDs.
 * @deprecated Replaced by the contract io.edifice.directory.v1 of edifice-events-definition (generated DTOs and io.edifice.directory.events.DirectoryBrokerListener).
 */
@Deprecated
public class GetUserDisplayNamesResponseDTO {
    private final Map<String, String> userDisplayNames;

    @JsonCreator
    public GetUserDisplayNamesResponseDTO(@JsonProperty("userDisplayNames") Map<String, String> userDisplayNames) {
        this.userDisplayNames = userDisplayNames;
    }

    public Map<String, String> getUserDisplayNames() {
        return userDisplayNames;
    }

    public String toString() {
        return "GetUserDisplayNamesResponseDTO{" +
                "userDisplayNames=" + userDisplayNames +
                '}';
    }
}