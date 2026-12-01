package cn.cangling.ontology.core;

import java.time.Instant;
import java.util.*;

public record ObjectTypeVersion(UUID objectTypeId, int version, VersionStatus status, long revision,
        String displayName, String description, List<PropertyDefinition> properties,
        Instant createdAt, Instant publishedAt) {
    public ObjectTypeVersion { properties = List.copyOf(properties); }
}
