package com.securedev.backend.projectservices.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * One definition (confirmed or proposed). Members get images, aliases, ports and env NAMES only; the owner also
 * gets values, setup and run commands (null fields are left out of the JSON).
 *
 * @param problems a refused repo file: why (key names, never values)
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ServicesDefinitionResponse(
        Integer version,
        String source,
        Instant confirmedAt,
        Instant updatedAt,
        List<ServiceResponse> services,
        List<String> envKeys,
        Map<String, String> env,
        List<String> setup,
        Map<String, RunCommandResponse> run,
        List<String> problems
) {

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ServiceResponse(String image, String alias, Integer port, List<String> envKeys,
                                  Map<String, String> env, String init) {
    }

    public record RunCommandResponse(String command, int port) {
    }
}
