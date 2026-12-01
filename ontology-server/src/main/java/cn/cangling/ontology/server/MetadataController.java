package cn.cangling.ontology.server;

import cn.cangling.ontology.core.*;
import cn.cangling.ontology.metadata.MetadataService;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.net.URI;
import java.util.*;
import org.springframework.security.core.Authentication;

@RestController
@Profile("postgres")
@RequestMapping("/api/v1/ontologies")
public class MetadataController {
    private final MetadataService service;
    private final ProjectService projects;
    private final OntologyCatalogService catalog;
    private final OntologyReleaseService releases;
    public MetadataController(MetadataService service, ProjectService projects, OntologyCatalogService catalog, OntologyReleaseService releases) { this.service = service; this.projects = projects; this.catalog=catalog;this.releases=releases; }
    public record CreateOntology(String apiName, String displayName, UUID projectId, UUID ownerTeamId, ProjectService.TeamAccess teamAccess) {}
    public record CreateObjectType(String apiName, String displayName, String description,
            List<PropertyDefinition> properties) {}

    @PostMapping
    @ResponseStatus(org.springframework.http.HttpStatus.CREATED)
    public OntologyDefinition createOntology(Authentication auth, @RequestBody CreateOntology request) {
        return catalog.create(UUID.fromString(auth.getName()),request.apiName(),request.displayName(),request.ownerTeamId(),request.teamAccess(),request.projectId());
    }
    @PostMapping("/{ontologyId}/object-types")
    public ResponseEntity<ObjectTypeDefinition> create(@PathVariable UUID ontologyId, @RequestBody CreateObjectType request) {
        var result = service.createObjectType(ontologyId, request.apiName(), request.displayName(), request.description(), request.properties());
        return ResponseEntity.created(URI.create("/api/v1/ontologies/" + ontologyId + "/object-types/" + result.id())).body(result);
    }
    @GetMapping("/{ontologyId}/object-types/{id}")
    public ObjectTypeDefinition get(@PathVariable UUID ontologyId, @PathVariable UUID id) {
        return service.getObjectType(ontologyId, id);
    }
    @GetMapping("/{ontologyId}/object-types")
    public List<ObjectTypeDefinition> list(@PathVariable UUID ontologyId,
            @RequestParam(defaultValue = "50") int limit, @RequestParam(defaultValue = "0") int offset) {
        return service.listObjectTypes(ontologyId, limit, offset);
    }

    public record CreateDraft(int expectedPublishedVersion) {}
    public record UpdateDraft(long expectedRevision, String displayName, String description, List<PropertyDefinition> properties) {}
    public record Publish(long expectedRevision) {}

    @GetMapping("/{ontologyId}/object-types/{id}/versions")
    public List<ObjectTypeVersion> versions(@PathVariable UUID ontologyId, @PathVariable UUID id,
            @RequestParam(defaultValue = "50") int limit, @RequestParam(defaultValue = "0") int offset) {
        return service.listVersions(ontologyId, id, limit, offset);
    }
    @GetMapping("/{ontologyId}/object-types/{id}/versions/{version}")
    public ObjectTypeVersion version(@PathVariable UUID ontologyId, @PathVariable UUID id, @PathVariable int version) {
        return service.getVersion(ontologyId, id, version);
    }
    @PostMapping("/{ontologyId}/object-types/{id}/drafts")
    public ResponseEntity<ObjectTypeVersion> draft(@PathVariable UUID ontologyId, @PathVariable UUID id, @RequestBody CreateDraft request) {
        var draft = service.createDraft(ontologyId, id, request.expectedPublishedVersion());
        return ResponseEntity.created(URI.create("/api/v1/ontologies/" + ontologyId + "/object-types/" + id + "/versions/" + draft.version())).body(draft);
    }
    @PutMapping("/{ontologyId}/object-types/{id}/versions/{version}")
    public ObjectTypeVersion update(@PathVariable UUID ontologyId, @PathVariable UUID id, @PathVariable int version,
            @RequestBody UpdateDraft request) {
        return service.updateDraft(ontologyId, id, version, request.expectedRevision(), request.displayName(), request.description(), request.properties());
    }
    @PostMapping("/{ontologyId}/object-types/{id}/versions/{version}/publish")
    public ObjectTypeVersion publish(Authentication auth, @PathVariable UUID ontologyId, @PathVariable UUID id, @PathVariable int version,
            @RequestBody Publish request) {
        return releases.publishObject(ontologyId, UUID.fromString(auth.getName()), id, version, request.expectedRevision());
    }
    public record CreateLinkType(String apiName, String displayName, String description,
            UUID sourceObjectTypeId, int sourceVersion, UUID targetObjectTypeId, int targetVersion,
            LinkCardinality cardinality) {}

    @GetMapping
    public List<OntologyCatalogService.Catalog> ontologies(Authentication auth, @RequestParam(required=false) UUID projectId, @RequestParam(defaultValue = "50") int limit,
            @RequestParam(defaultValue = "0") int offset) {
        return catalog.list(UUID.fromString(auth.getName()), projectId, limit, offset);
    }
    @PostMapping("/{ontologyId}/link-types")
    public ResponseEntity<LinkTypeDefinition> createLink(Authentication auth, @PathVariable UUID ontologyId, @RequestBody CreateLinkType request) {
        var link = releases.publishLink(ontologyId,UUID.fromString(auth.getName()),()->service.createLinkType(ontologyId, request.apiName(), request.displayName(), request.description(),
                request.sourceObjectTypeId(), request.sourceVersion(), request.targetObjectTypeId(), request.targetVersion(), request.cardinality()));
        return ResponseEntity.created(URI.create("/api/v1/ontologies/" + ontologyId + "/link-types/" + link.id())).body(link);
    }
    @GetMapping("/{ontologyId}/link-types/{id}")
    public LinkTypeDefinition link(@PathVariable UUID ontologyId, @PathVariable UUID id) { return service.getLinkType(ontologyId, id); }
    @GetMapping("/{ontologyId}/link-types")
    public List<LinkTypeDefinition> links(@PathVariable UUID ontologyId, @RequestParam(defaultValue = "50") int limit,
            @RequestParam(defaultValue = "0") int offset) { return service.listLinkTypes(ontologyId, limit, offset); }

    public record UpdateLinkDraft(long expectedRevision,String displayName,String description,UUID sourceObjectTypeId,int sourceVersion,UUID targetObjectTypeId,int targetVersion,LinkCardinality cardinality) {}
    @PostMapping("/{ontologyId}/link-types/drafts")
    public ResponseEntity<LinkTypeDefinition> createLinkDraft(@PathVariable UUID ontologyId,@RequestBody CreateLinkType request){
        var link=service.createLinkTypeDraft(ontologyId,request.apiName(),request.displayName(),request.description(),request.sourceObjectTypeId(),request.sourceVersion(),request.targetObjectTypeId(),request.targetVersion(),request.cardinality());
        return ResponseEntity.created(URI.create("/api/v1/ontologies/"+ontologyId+"/link-types/"+link.id()+"/versions/1")).body(link);
    }
    @GetMapping("/{ontologyId}/link-types/{id}/versions")
    public List<LinkTypeVersion> linkVersions(@PathVariable UUID ontologyId,@PathVariable UUID id,@RequestParam(defaultValue="50") int limit,@RequestParam(defaultValue="0") int offset){return service.listLinkVersions(ontologyId,id,limit,offset);}
    @GetMapping("/{ontologyId}/link-types/{id}/versions/{version}")
    public LinkTypeVersion linkVersion(@PathVariable UUID ontologyId,@PathVariable UUID id,@PathVariable int version){return service.getLinkVersion(ontologyId,id,version);}
    @PostMapping("/{ontologyId}/link-types/{id}/drafts")
    public ResponseEntity<LinkTypeVersion> nextLinkDraft(@PathVariable UUID ontologyId,@PathVariable UUID id,@RequestBody CreateDraft request){
        var draft=service.createLinkDraft(ontologyId,id,request.expectedPublishedVersion());return ResponseEntity.created(URI.create("/api/v1/ontologies/"+ontologyId+"/link-types/"+id+"/versions/"+draft.version())).body(draft);
    }
    @PutMapping("/{ontologyId}/link-types/{id}/versions/{version}")
    public LinkTypeVersion updateLinkDraft(@PathVariable UUID ontologyId,@PathVariable UUID id,@PathVariable int version,@RequestBody UpdateLinkDraft request){return service.updateLinkDraft(ontologyId,id,version,request.expectedRevision(),request.displayName(),request.description(),request.sourceObjectTypeId(),request.sourceVersion(),request.targetObjectTypeId(),request.targetVersion(),request.cardinality());}
    @PostMapping("/{ontologyId}/link-types/{id}/versions/{version}/publish")
    public LinkTypeVersion publishLinkVersion(Authentication auth,@PathVariable UUID ontologyId,@PathVariable UUID id,@PathVariable int version,@RequestBody Publish request){return releases.publishLinkVersion(ontologyId,UUID.fromString(auth.getName()),id,version,request.expectedRevision());}
}
