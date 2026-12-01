package cn.cangling.ontology.server;

import cn.cangling.ontology.core.*;
import cn.cangling.ontology.metadata.MetadataService;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.net.URI;
import java.util.*;

@RestController
@Profile("postgres")
@RequestMapping("/api/v1/ontologies")
public class MetadataController {
    private final MetadataService service;
    public MetadataController(MetadataService service) { this.service = service; }
    public record CreateOntology(String apiName, String displayName) {}
    public record CreateObjectType(String apiName, String displayName, String description,
            List<PropertyDefinition> properties) {}

    @PostMapping
    @ResponseStatus(org.springframework.http.HttpStatus.CREATED)
    public OntologyDefinition createOntology(@RequestBody CreateOntology request) {
        return service.createOntology(request.apiName(), request.displayName());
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
    public ObjectTypeVersion publish(@PathVariable UUID ontologyId, @PathVariable UUID id, @PathVariable int version,
            @RequestBody Publish request) {
        return service.publish(ontologyId, id, version, request.expectedRevision());
    }
}
