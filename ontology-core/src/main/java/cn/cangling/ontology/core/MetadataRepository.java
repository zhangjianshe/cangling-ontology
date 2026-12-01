package cn.cangling.ontology.core;

import java.util.*;

public interface MetadataRepository {
    Optional<OntologyDefinition> findOntology(UUID id);
    ObjectTypeDefinition createObjectType(UUID ontologyId, String apiName, String displayName,
            String description, List<PropertyDefinition> properties);
    Optional<ObjectTypeDefinition> findObjectType(UUID ontologyId, UUID id);
    List<ObjectTypeDefinition> listObjectTypes(UUID ontologyId, int limit, int offset);
    Optional<ObjectTypeVersion> findVersion(UUID ontologyId, UUID id, int version);
    Optional<ObjectTypeVersion> findLatestPublishedVersion(UUID ontologyId, UUID id);
    List<ObjectTypeVersion> listVersions(UUID ontologyId, UUID id, int limit, int offset);
    ObjectTypeVersion createDraft(UUID ontologyId, UUID id, int expectedPublishedVersion);
    ObjectTypeVersion updateDraft(UUID ontologyId, UUID id, int version, long expectedRevision,
            String displayName, String description, List<PropertyDefinition> properties);
    /** Atomically compare draft revision and the published baseline used by compatibility validation. */
    ObjectTypeVersion publish(UUID ontologyId, UUID id, int version, long expectedRevision,
            int expectedPreviousPublishedVersion);
    LinkTypeDefinition createLinkType(UUID ontologyId, String apiName, String displayName, String description,
            UUID sourceId, int sourceVersion, UUID targetId, int targetVersion, LinkCardinality cardinality);
    Optional<LinkTypeDefinition> findLinkType(UUID ontologyId, UUID id);
    List<LinkTypeDefinition> listLinkTypes(UUID ontologyId, int limit, int offset);
    LinkTypeDefinition createLinkTypeDraft(UUID ontologyId,String apiName,String displayName,String description,
            UUID sourceId,int sourceVersion,UUID targetId,int targetVersion,LinkCardinality cardinality);
    Optional<LinkTypeVersion> findLinkVersion(UUID ontologyId,UUID id,int version);
    Optional<LinkTypeVersion> findLatestPublishedLinkVersion(UUID ontologyId,UUID id);
    List<LinkTypeVersion> listLinkVersions(UUID ontologyId,UUID id,int limit,int offset);
    LinkTypeVersion createLinkDraft(UUID ontologyId,UUID id,int expectedPublishedVersion);
    LinkTypeVersion updateLinkDraft(UUID ontologyId,UUID id,int version,long expectedRevision,String displayName,
            String description,UUID sourceId,int sourceVersion,UUID targetId,int targetVersion,LinkCardinality cardinality);
    LinkTypeVersion publishLinkVersion(UUID ontologyId,UUID id,int version,long expectedRevision,int expectedPreviousPublishedVersion);
}
