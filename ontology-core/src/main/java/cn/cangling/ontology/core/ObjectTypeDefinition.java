package cn.cangling.ontology.core;

import java.util.*;
import java.time.Instant;

public record ObjectTypeDefinition(UUID id, UUID ontologyId, String apiName, String displayName, String description, List<PropertyDefinition> properties, Instant createdAt) {
    public ObjectTypeDefinition { properties = List.copyOf(properties); }
}
