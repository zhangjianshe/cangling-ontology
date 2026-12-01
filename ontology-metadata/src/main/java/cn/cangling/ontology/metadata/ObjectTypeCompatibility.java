package cn.cangling.ontology.metadata;

import cn.cangling.ontology.core.*;
import java.util.*;
import static cn.cangling.ontology.core.MetadataException.Kind.VALIDATION;

/** Conservative structural compatibility; no implicit type conversions. */
public final class ObjectTypeCompatibility {
    private ObjectTypeCompatibility() {}
    public static void validate(List<PropertyDefinition> previous, List<PropertyDefinition> proposed) {
        Map<String, PropertyDefinition> next = new HashMap<>();
        proposed.forEach(p -> next.put(p.apiName(), p));
        Set<String> existing = new HashSet<>();
        for (var before : previous) {
            existing.add(before.apiName());
            var after = next.get(before.apiName());
            if (after == null) reject("Cannot remove property: " + before.apiName());
            if (before.type() != after.type() && !(before.type()==PropertyType.STRING && after.type()==PropertyType.TEXT)) reject("Cannot change property type: " + before.apiName());
            if (!before.required() && after.required()) reject("Cannot make property required: " + before.apiName());
        }
        for (var after : proposed) {
            if (!existing.contains(after.apiName()) && after.required())
                reject("New property must be optional: " + after.apiName());
        }
    }
    private static void reject(String message) { throw new MetadataException(VALIDATION, message); }
}
