package cn.cangling.ontology.metadata;

import cn.cangling.ontology.core.*;
import java.util.*;
import static cn.cangling.ontology.core.MetadataException.Kind.*;

/** Validation belongs here so non-HTTP callers use the same contract. */
public final class MetadataService {
    private final MetadataRepository repository;
    public MetadataService(MetadataRepository repository) { this.repository = repository; }

    public OntologyDefinition createOntology(String apiName, String displayName) {
        name(apiName); text(displayName, "displayName", 256);
        return repository.createOntology(apiName, displayName);
    }
    public ObjectTypeDefinition createObjectType(UUID ontologyId, String apiName, String displayName,
            String description, List<PropertyDefinition> properties) {
        name(apiName);
        validateDefinition(displayName, description, properties);
        requireOntology(ontologyId);
        return repository.createObjectType(ontologyId, apiName, displayName, description, properties);
    }
    public ObjectTypeDefinition getObjectType(UUID ontologyId, UUID id) {
        requireOntology(ontologyId);
        return repository.findObjectType(ontologyId, id)
                .orElseThrow(() -> new MetadataException(NOT_FOUND, "Object type not found"));
    }
    public List<ObjectTypeDefinition> listObjectTypes(UUID ontologyId, int limit, int offset) {
        if (limit < 1 || limit > 100 || offset < 0) invalid("limit must be 1..100 and offset must be nonnegative");
        requireOntology(ontologyId);
        return repository.listObjectTypes(ontologyId, limit, offset);
    }
    public ObjectTypeVersion getVersion(UUID ontologyId, UUID id, int version) {
        if (version < 1) invalid("version must be positive");
        getObjectType(ontologyId, id);
        return repository.findVersion(ontologyId, id, version)
                .orElseThrow(() -> new MetadataException(NOT_FOUND, "Object type version not found"));
    }
    public List<ObjectTypeVersion> listVersions(UUID ontologyId, UUID id, int limit, int offset) {
        if (limit < 1 || limit > 100 || offset < 0) invalid("limit must be 1..100 and offset must be nonnegative");
        getObjectType(ontologyId, id);
        return repository.listVersions(ontologyId, id, limit, offset);
    }
    public ObjectTypeVersion createDraft(UUID ontologyId, UUID id, int expectedPublishedVersion) {
        if (expectedPublishedVersion < 1) invalid("expectedPublishedVersion must be positive");
        getObjectType(ontologyId, id);
        return repository.createDraft(ontologyId, id, expectedPublishedVersion);
    }
    public ObjectTypeVersion updateDraft(UUID ontologyId, UUID id, int version, long expectedRevision,
            String displayName, String description, List<PropertyDefinition> properties) {
        if (version < 1 || expectedRevision < 1) invalid("version and expectedRevision must be positive");
        validateDefinition(displayName, description, properties);
        getObjectType(ontologyId, id);
        return repository.updateDraft(ontologyId, id, version, expectedRevision, displayName, description, properties);
    }
    public ObjectTypeVersion publish(UUID ontologyId, UUID id, int version, long expectedRevision) {
        if (expectedRevision < 1) invalid("expectedRevision must be positive");
        var draft = getVersion(ontologyId, id, version);
        if (draft.status() != VersionStatus.DRAFT || draft.revision() != expectedRevision)
            throw new MetadataException(CONFLICT, "Draft state or revision has changed");
        var previous = repository.findLatestPublishedVersion(ontologyId, id);
        previous.ifPresent(p -> ObjectTypeCompatibility.validate(p.properties(), draft.properties()));
        return repository.publish(ontologyId, id, version, expectedRevision,
                previous.map(ObjectTypeVersion::version).orElse(0));
    }
    private static void validateDefinition(String displayName, String description, List<PropertyDefinition> properties) {
        text(displayName, "displayName", 256);
        if (description != null && description.length() > 4000) invalid("description exceeds 4000 characters");
        if (properties == null || properties.isEmpty() || properties.size() > 256)
            invalid("properties must contain 1 to 256 entries");
        Set<String> names = new HashSet<>();
        for (PropertyDefinition property : properties) {
            if (property == null) invalid("property cannot be null");
            name(property.apiName()); text(property.displayName(), "property.displayName", 256);
            if (property.type() == null) invalid("property.type is required");
            if (!names.add(property.apiName())) invalid("duplicate property: " + property.apiName());
        }
    }
    private void requireOntology(UUID id) {
        if (id == null) invalid("ontologyId is required");
        repository.findOntology(id).orElseThrow(() -> new MetadataException(NOT_FOUND, "Ontology not found"));
    }
    private static void name(String value) {
        if (value == null || !value.matches("[a-z][a-z0-9_]{0,127}"))
            invalid("apiName must match [a-z][a-z0-9_]{0,127}");
    }
    private static void text(String value, String field, int max) {
        if (value == null || value.isBlank() || value.length() > max)
            invalid(field + " must contain 1 to " + max + " characters and cannot be blank");
    }
    private static void invalid(String message) { throw new MetadataException(VALIDATION, message); }
}
