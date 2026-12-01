package cn.cangling.ontology.metadata;

import cn.cangling.ontology.core.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class MetadataServiceTest {
    // Invalid inputs must fail before invoking any persistence operation.
    private final MetadataService service = new MetadataService(null);
    @ParameterizedTest @NullAndEmptySource
    @ValueSource(strings = {"Hazard", "has space", "1hazard", "bad-name"})
    void rejectsInvalidNames(String name) {
        assertValidation(() -> service.createOntology(name, "地灾"));
    }
    @Test void rejectsLongNamesAndBlankLabels() {
        assertValidation(() -> service.createOntology("a".repeat(129), "地灾"));
        assertValidation(() -> service.createOntology("hazard", "  "));
        assertValidation(() -> service.createOntology("hazard", "a".repeat(257)));
    }
    @Test void rejectsMissingAndDuplicateProperties() {
        var p = new PropertyDefinition("risk", "风险", PropertyType.STRING, true);
        invalid(null); invalid(List.of()); invalid(Arrays.asList((PropertyDefinition) null));
        invalid(List.of(p, p)); invalid(Collections.nCopies(257, p));
    }
    @Test void rejectsInvalidPropertyFields() {
        invalid(List.of(new PropertyDefinition("bad-name", "风险", PropertyType.STRING, true)));
        invalid(List.of(new PropertyDefinition("risk", " ", PropertyType.STRING, true)));
        invalid(List.of(new PropertyDefinition("risk", "风险", null, true)));
        assertValidation(() -> service.createObjectType(UUID.randomUUID(), "hazard", "隐患点", "x".repeat(4001),
                List.of(new PropertyDefinition("risk", "风险", PropertyType.STRING, true))));
    }
    @Test void rejectsUnboundedPagination() {
        assertValidation(() -> service.listObjectTypes(UUID.randomUUID(), 101, 0));
        assertValidation(() -> service.listObjectTypes(UUID.randomUUID(), 0, 0));
        assertValidation(() -> service.listObjectTypes(UUID.randomUUID(), 10, -1));
    }
    private void invalid(List<PropertyDefinition> properties) {
        assertValidation(() -> service.createObjectType(UUID.randomUUID(), "hazard", "隐患点", null, properties));
    }
    private void assertValidation(org.junit.jupiter.api.function.Executable action) {
        assertEquals(MetadataException.Kind.VALIDATION, assertThrows(MetadataException.class, action).kind());
    }
}
