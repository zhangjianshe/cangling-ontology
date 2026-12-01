package cn.cangling.ontology.metadata;

import cn.cangling.ontology.core.*;
import java.util.*;
import static cn.cangling.ontology.core.MetadataException.Kind.*;

/** Validation belongs here so non-HTTP callers use the same contract. */
public final class MetadataService {
    private final MetadataRepository repository;
    public MetadataService(MetadataRepository repository) { this.repository = repository; }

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
    public LinkTypeDefinition createLinkType(UUID ontologyId, String apiName, String displayName, String description,
            UUID sourceId, int sourceVersion, UUID targetId, int targetVersion, LinkCardinality cardinality) {
        name(apiName); validateLink(ontologyId,displayName,description,sourceId,sourceVersion,targetId,targetVersion,cardinality,true);
        return repository.createLinkType(ontologyId, apiName, displayName, description,
                sourceId, sourceVersion, targetId, targetVersion, cardinality);
    }
    public LinkTypeDefinition getLinkType(UUID ontologyId, UUID id) {
        requireOntology(ontologyId);
        return repository.findLinkType(ontologyId, id)
                .orElseThrow(() -> new MetadataException(NOT_FOUND, "Link type not found"));
    }
    public List<LinkTypeDefinition> listLinkTypes(UUID ontologyId, int limit, int offset) {
        pagination(limit, offset); requireOntology(ontologyId);
        return repository.listLinkTypes(ontologyId, limit, offset);
    }
    private void validateLink(UUID ontology,String name,String description,UUID sourceId,int sourceVersion,
            UUID targetId,int targetVersion,LinkCardinality cardinality,boolean publishedEndpoints){
        text(name,"displayName",256);if(description!=null&&description.length()>4000)invalid("description exceeds 4000 characters");
        if(sourceId==null||targetId==null)invalid("Both endpoint object type IDs are required");
        if(sourceVersion<1||targetVersion<1)invalid("Endpoint versions must be positive");if(cardinality==null)invalid("cardinality is required");
        var source=getVersion(ontology,sourceId,sourceVersion);var target=getVersion(ontology,targetId,targetVersion);
        if(publishedEndpoints&&(source.status()!=VersionStatus.PUBLISHED||target.status()!=VersionStatus.PUBLISHED))invalid("Both endpoints must reference published object type versions");
    }
    public LinkTypeDefinition createLinkTypeDraft(UUID ontology,String apiName,String name,String description,UUID source,int sourceVersion,UUID target,int targetVersion,LinkCardinality cardinality){
        name(apiName);validateLink(ontology,name,description,source,sourceVersion,target,targetVersion,cardinality,false);
        return repository.createLinkTypeDraft(ontology,apiName,name,description,source,sourceVersion,target,targetVersion,cardinality);
    }
    public LinkTypeVersion getLinkVersion(UUID ontology,UUID id,int version){
        if(version<1)invalid("version must be positive");getLinkType(ontology,id);
        return repository.findLinkVersion(ontology,id,version).orElseThrow(()->new MetadataException(NOT_FOUND,"Link version not found"));
    }
    public List<LinkTypeVersion> listLinkVersions(UUID ontology,UUID id,int limit,int offset){pagination(limit,offset);getLinkType(ontology,id);return repository.listLinkVersions(ontology,id,limit,offset);}
    public LinkTypeVersion createLinkDraft(UUID ontology,UUID id,int expectedPublishedVersion){
        if(expectedPublishedVersion<1)invalid("expectedPublishedVersion must be positive");getLinkType(ontology,id);return repository.createLinkDraft(ontology,id,expectedPublishedVersion);
    }
    public LinkTypeVersion updateLinkDraft(UUID ontology,UUID id,int version,long revision,String name,String description,UUID source,int sourceVersion,UUID target,int targetVersion,LinkCardinality cardinality){
        if(version<1||revision<1)invalid("version and expectedRevision must be positive");getLinkType(ontology,id);
        validateLink(ontology,name,description,source,sourceVersion,target,targetVersion,cardinality,false);
        return repository.updateLinkDraft(ontology,id,version,revision,name,description,source,sourceVersion,target,targetVersion,cardinality);
    }
    public LinkTypeVersion publishLinkVersion(UUID ontology,UUID id,int version,long revision){
        if(revision<1)invalid("expectedRevision must be positive");var draft=getLinkVersion(ontology,id,version);
        if(draft.status()!=VersionStatus.DRAFT||draft.revision()!=revision)throw new MetadataException(CONFLICT,"Draft state or revision has changed");
        validateLink(ontology,draft.displayName(),draft.description(),draft.sourceObjectTypeId(),draft.sourceVersion(),draft.targetObjectTypeId(),draft.targetVersion(),draft.cardinality(),true);
        var previous=repository.findLatestPublishedLinkVersion(ontology,id);previous.ifPresent(value->LinkTypeCompatibility.validate(value,draft));
        return repository.publishLinkVersion(ontology,id,version,revision,previous.map(LinkTypeVersion::version).orElse(0));
    }
    private static void pagination(int limit, int offset) {
        if (limit < 1 || limit > 100 || offset < 0) invalid("limit must be 1..100 and offset must be nonnegative");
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
            validateRange(property);
            if(property.maxLength()!=null&&(property.type()!=PropertyType.STRING||property.maxLength()<1))invalid("maxLength requires STRING and a positive integer");
            if(!property.enumValues().isEmpty()){
                if(property.type()!=PropertyType.STRING)invalid("Enum constraints currently require STRING: "+property.apiName());
                if(property.enumValues().size()>200)invalid("Enum options cannot exceed 200");
                Set<String> values=new HashSet<>();
                for(var option:property.enumValues()){
                    if(option==null)invalid("Enum option cannot be null");
                    text(option.value(),"enum.value",128);text(option.label(),"enum.label",256);
                    if(option.value().length()>(property.maxLength()==null?4000:property.maxLength()))invalid("Enum code exceeds maxLength: "+property.apiName());
                    if(!option.value().equals(option.value().trim()))invalid("Enum codes cannot have surrounding whitespace");
                    if(!values.add(option.value()))invalid("Duplicate enum code: "+option.value());
                }
            }
            try{PropertyDefaults.value(property);}catch(IllegalArgumentException error){invalid(error.getMessage());}
            if (!names.add(property.apiName())) invalid("duplicate property: " + property.apiName());
        }
    }
    private static void validateRange(PropertyDefinition property){
        var range=property.numericRange();if(range==null)return;
        if(!Set.of(PropertyType.INTEGER,PropertyType.LONG,PropertyType.DECIMAL).contains(property.type()))invalid("Numeric range requires a numeric type");
        var min=rangeBound(range.minimum(),property.type());var max=rangeBound(range.maximum(),property.type());
        if(min!=null&&max!=null&&(min.compareTo(max)>0||min.compareTo(max)==0&&(!range.minimumInclusive()||!range.maximumInclusive())))invalid("Numeric range is empty or reversed");
        if(property.type()!=PropertyType.DECIMAL){
            var lower=java.math.BigDecimal.valueOf(property.type()==PropertyType.INTEGER?Integer.MIN_VALUE:Long.MIN_VALUE);
            var upper=java.math.BigDecimal.valueOf(property.type()==PropertyType.INTEGER?Integer.MAX_VALUE:Long.MAX_VALUE);
            if(min!=null)lower=range.minimumInclusive()?min:min.add(java.math.BigDecimal.ONE);
            if(max!=null)upper=range.maximumInclusive()?max:max.subtract(java.math.BigDecimal.ONE);
            if(lower.compareTo(upper)>0)invalid("Numeric range contains no integer values");
        }
    }
    private static java.math.BigDecimal rangeBound(String value,PropertyType type){
        if(value==null)return null;
        if(value.length()>100||!value.matches("[+-]?[0-9]+(?:\\.[0-9]+)?"))invalid("Invalid numeric range bound");
        var number=new java.math.BigDecimal(value);
        if(type!=PropertyType.DECIMAL){
            if(value.contains("."))invalid("Integer range bounds must be integers");
            var lower=java.math.BigDecimal.valueOf(type==PropertyType.INTEGER?Integer.MIN_VALUE:Long.MIN_VALUE);var upper=java.math.BigDecimal.valueOf(type==PropertyType.INTEGER?Integer.MAX_VALUE:Long.MAX_VALUE);
            if(number.compareTo(lower)<0||number.compareTo(upper)>0)invalid("Numeric range bound exceeds type limits");
        }
        return number;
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
