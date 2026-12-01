package cn.cangling.ontology.core;

import java.util.*;
import java.time.Instant;

public record PropertyDefinition(String apiName, String displayName, PropertyType type, boolean required) {
}
