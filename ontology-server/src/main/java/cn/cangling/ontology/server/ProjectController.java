package cn.cangling.ontology.server;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.core.Authentication;
import org.springframework.http.HttpStatus;
import cn.cangling.ontology.core.OntologyDefinition;
import java.util.*;

@RestController @Profile("postgres") @RequestMapping("/api/v1/projects")
public class ProjectController {
    private final ProjectService projects;
    private final OntologyCatalogService catalog;
    public ProjectController(ProjectService projects,OntologyCatalogService catalog) { this.projects=projects;this.catalog=catalog; }
    public record CreateProject(String name,String description,UUID ownerTeamId,ProjectService.TeamAccess teamAccess) {}
    public record AddMember(String email,ProjectService.Role role) {}
    public record CreateOntology(String apiName,String displayName) {}
    @GetMapping public List<ProjectService.Project> list(Authentication auth,@RequestParam(defaultValue="50") int limit,@RequestParam(defaultValue="0") int offset) {
        return projects.list(UUID.fromString(auth.getName()),limit,offset);
    }
    @PostMapping @ResponseStatus(HttpStatus.CREATED) public ProjectService.Project create(Authentication auth,@RequestBody CreateProject body) {
        return projects.create(UUID.fromString(auth.getName()),body.name(),body.description(),body.ownerTeamId(),body.teamAccess());
    }
    @GetMapping("/{projectId}/members") public List<ProjectService.Member> members(Authentication auth,@PathVariable UUID projectId) { return projects.members(UUID.fromString(auth.getName()),projectId); }
    @PostMapping("/{projectId}/members") @ResponseStatus(HttpStatus.CREATED) public ProjectService.Member add(Authentication auth,@PathVariable UUID projectId,@RequestBody AddMember body) { return projects.addMember(UUID.fromString(auth.getName()),projectId,body.email(),body.role()); }
    @GetMapping("/{projectId}/ontologies") public List<OntologyCatalogService.Catalog> ontologies(Authentication auth,@PathVariable UUID projectId,@RequestParam(defaultValue="50") int limit,@RequestParam(defaultValue="0") int offset) { return catalog.list(UUID.fromString(auth.getName()),projectId,limit,offset); }
    @PostMapping("/{projectId}/ontologies") @ResponseStatus(HttpStatus.CREATED) public OntologyDefinition ontology(Authentication auth,@PathVariable UUID projectId,@RequestBody CreateOntology body) { return projects.createOntology(UUID.fromString(auth.getName()),projectId,body.apiName(),body.displayName()); }
    public record UpdateProject(String name,String description,ProjectService.TeamAccess teamAccess,long expectedRevision) {}
    public record Transfer(UUID ownerAccountId,UUID ownerTeamId,long expectedRevision) {}
    @GetMapping("/{projectId}") public ProjectService.Project get(Authentication auth,@PathVariable UUID projectId){return projects.get(UUID.fromString(auth.getName()),projectId);}
    @PatchMapping("/{projectId}") public ProjectService.Project update(Authentication auth,@PathVariable UUID projectId,@RequestBody UpdateProject body){return projects.update(UUID.fromString(auth.getName()),projectId,body.expectedRevision(),body.name(),body.description(),body.teamAccess());}
    @PostMapping("/{projectId}/transfer") public ProjectService.Project transfer(Authentication auth,@PathVariable UUID projectId,@RequestBody Transfer body){return projects.transfer(UUID.fromString(auth.getName()),projectId,body.expectedRevision(),body.ownerAccountId(),body.ownerTeamId());}
    @DeleteMapping("/{projectId}/members/{accountId}") @ResponseStatus(HttpStatus.NO_CONTENT) public void remove(Authentication auth,@PathVariable UUID projectId,@PathVariable UUID accountId){projects.removeMember(UUID.fromString(auth.getName()),projectId,accountId);}
    public record ChangeGrant(ProjectService.Role role) {}
    @PatchMapping("/{projectId}/members/{accountId}") public ProjectService.Member changeGrant(Authentication auth,@PathVariable UUID projectId,@PathVariable UUID accountId,@RequestBody ChangeGrant body){return projects.changeMember(UUID.fromString(auth.getName()),projectId,accountId,body.role());}
    @GetMapping("/{projectId}/ontology-options") public List<OntologyCatalogService.ReferenceOption> options(Authentication auth,@PathVariable UUID projectId){return catalog.options(UUID.fromString(auth.getName()),projectId);}
    @PutMapping("/{projectId}/ontologies/{ontologyId}") @ResponseStatus(HttpStatus.NO_CONTENT) public void reference(Authentication auth,@PathVariable UUID projectId,@PathVariable UUID ontologyId){catalog.reference(UUID.fromString(auth.getName()),projectId,ontologyId);}
    @DeleteMapping("/{projectId}/ontologies/{ontologyId}") @ResponseStatus(HttpStatus.NO_CONTENT) public void unreference(Authentication auth,@PathVariable UUID projectId,@PathVariable UUID ontologyId){catalog.unreference(UUID.fromString(auth.getName()),projectId,ontologyId);}
    @DeleteMapping("/{projectId}") @ResponseStatus(HttpStatus.NO_CONTENT) public void delete(Authentication auth,@PathVariable UUID projectId){projects.delete(UUID.fromString(auth.getName()),projectId);}
}
