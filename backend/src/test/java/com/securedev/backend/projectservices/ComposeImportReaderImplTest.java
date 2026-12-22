package com.securedev.backend.projectservices;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Feature I3 (S.2, S.5): the safe subset of a compose file, and a report of everything left out (names only). */
class ComposeImportReaderImplTest {

    private final ComposeImportReader composeImportReader = new ComposeImportReaderImpl(
            ProjectServicesFileReaderImplTest.PROPERTIES,
            new ProjectServicesFileReaderImpl(ProjectServicesFileReaderImplTest.PROPERTIES));

    @Test
    void approvedImagesWithTheirDevEnvAreImportedAndEverythingElseIsReported() {
        ComposeImportReader.ComposeImport composeImport = composeImportReader.readComposeFile("""
                version: "3.9"
                services:
                  db:
                    image: docker.io/library/mongo:7
                    ports: ["27017:27017"]
                    volumes: ["./data:/data/db"]
                    environment:
                      MONGO_INITDB_DATABASE: app
                      MONGO_INITDB_ROOT_PASSWORD: AKIAIOSFODNN7EXAMPLE
                      FROM_HOST:
                  cache:
                    image: redis:7
                    environment:
                      - REDIS_ARGS=--save ""
                      - HOST_ONLY
                    restart: always
                  api:
                    build: ./api
                    environment: [NODE_ENV=development]
                  search:
                    image: elasticsearch:8.15.0
                    privileged: true
                volumes:
                  data: {}
                """);

        ProjectServicesDefinition proposal = composeImport.proposal();
        assertEquals(List.of("mongo:7", "redis:7"), proposal.services().stream().map(service -> service.image()).toList());
        assertEquals(List.of("db", "cache"), proposal.services().stream().map(service -> service.alias()).toList());
        assertEquals(java.util.Map.of("MONGO_INITDB_DATABASE", "app"), proposal.services().getFirst().env());
        assertEquals(java.util.Map.of("REDIS_ARGS", "--save \"\""), proposal.services().get(1).env());
        assertEquals(List.of(
                "volumes (top level): not supported",
                "service db: environment FROM_HOST: no value (taken from the host)",
                "service db: environment MONGO_INITDB_ROOT_PASSWORD: left out (" + DevEnvValues.SECRET_HINT + ")",
                "service db: ports: left out (services are reachable on localhost inside the workspace)",
                "service db: volumes: not supported",
                "service cache: environment HOST_ONLY: no value (taken from the host)",
                "service cache: restart: not supported",
                "service api: no image (build: is not supported)",
                "service search: image elasticsearch:8.15.0 is not on the approved list"), composeImport.leftOut());
        assertFalse(composeImport.leftOut().toString().contains("AKIAIOSFODNN7EXAMPLE"), "never a value");
    }

    @Test
    void anInvalidComposeFileIsRefused() {
        assertThrows(ProjectServicesFileRejectedException.class, () -> composeImportReader.readComposeFile("services: [a"));
    }
}
