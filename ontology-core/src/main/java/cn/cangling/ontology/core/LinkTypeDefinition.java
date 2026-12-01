package cn.cangling.ontology.core;

import java.time.Instant;
import java.util.UUID;

public record LinkTypeDefinition(UUID id, UUID ontologyId, String apiName, String displayName,
        String description, UUID sourceObjectTypeId, int sourceVersion, UUID targetObjectTypeId,
        int targetVersion, LinkCardinality cardinality, Instant createdAt, int version, VersionStatus status, long revision) {}
