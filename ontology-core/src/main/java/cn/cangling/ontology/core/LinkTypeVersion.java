package cn.cangling.ontology.core;

import java.time.Instant;
import java.util.UUID;

public record LinkTypeVersion(UUID linkTypeId,int version,VersionStatus status,long revision,
        String displayName,String description,UUID sourceObjectTypeId,int sourceVersion,
        UUID targetObjectTypeId,int targetVersion,LinkCardinality cardinality,
        Instant createdAt,Instant publishedAt) {}
