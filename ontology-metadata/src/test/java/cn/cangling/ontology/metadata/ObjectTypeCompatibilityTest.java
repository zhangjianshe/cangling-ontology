package cn.cangling.ontology.metadata;

import cn.cangling.ontology.core.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class ObjectTypeCompatibilityTest {
    private PropertyDefinition property(String name, PropertyType type, boolean required) {
        return new PropertyDefinition(name, name, type, required);
    }
    private final PropertyDefinition original = new PropertyDefinition("risk", "风险", PropertyType.STRING, false);
    @Test void allowsOptionalAdditionsAndLabelEdits() {
        assertDoesNotThrow(() -> ObjectTypeCompatibility.validate(List.of(original), List.of(
                new PropertyDefinition("risk", "新名称", PropertyType.STRING, false), property("notes", PropertyType.STRING, false))));
    }
    @Test void allowsRelaxingRequiredProperty() {
        assertDoesNotThrow(() -> ObjectTypeCompatibility.validate(
                List.of(property("risk", PropertyType.STRING, true)), List.of(original)));
    }
    @Test void rejectsRemovalOrRename() {
        reject(List.of(property("new_risk", PropertyType.STRING, false)));
    }
    @Test void rejectsTypeChangesIncludingNumericWidening() {
        reject(List.of(property("risk", PropertyType.LONG, false)));
        assertThrows(MetadataException.class, () -> ObjectTypeCompatibility.validate(
                List.of(property("count", PropertyType.INTEGER, false)), List.of(property("count", PropertyType.LONG, false))));
    }
    @Test void rejectsRequiredAdditionsAndTightening() {
        reject(List.of(original, property("notes", PropertyType.STRING, true)));
        reject(List.of(property("risk", PropertyType.STRING, true)));
    }
    private void reject(List<PropertyDefinition> next) {
        assertEquals(MetadataException.Kind.VALIDATION, assertThrows(MetadataException.class,
                () -> ObjectTypeCompatibility.validate(List.of(original), next)).kind());
    }
}
