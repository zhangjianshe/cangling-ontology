package cn.cangling.ontology.core;

import java.util.*;
import java.time.Instant;

public record OntologyDefinition(UUID id, String apiName, String displayName, Instant createdAt) {
}
