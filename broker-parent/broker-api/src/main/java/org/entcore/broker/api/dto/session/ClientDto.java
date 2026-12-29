package org.entcore.broker.api.dto.session;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * This class represents an application authenticated without any user, for instance a cron job.
 */
public class ClientDto {
    /**
     * The ID of the application, i.e. its name in the ENT.
     */
    private final String id;

    /**
     * What the application is allowed to call,
     * for instance org.entcore.timeline.controllers.TaskController|dailyMailing.
     */
    private final List<String> scopes;

    @JsonCreator
    public ClientDto(
            @JsonProperty("id") String id,
            @JsonProperty("scopes") List<String> scopes) {
        this.id = id;
        this.scopes = scopes;
    }

    public String getId() { return id; }

    public List<String> getScopes() { return scopes; }
}
