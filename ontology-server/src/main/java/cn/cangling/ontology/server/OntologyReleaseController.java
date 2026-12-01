package cn.cangling.ontology.server;

import org.springframework.context.annotation.Profile;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import java.util.*;

@RestController @Profile("postgres") @RequestMapping("/api/v1/ontologies/{ontologyId}")
public class OntologyReleaseController {
    private final OntologyReleaseService service;
    public OntologyReleaseController(OntologyReleaseService service){this.service=service;}
    public record Create(String title,int expectedBaseRelease) {}
    public record Publish(long expectedRevision) {}
    @GetMapping("/releases") public List<Map<String,Object>> releases(@PathVariable UUID ontologyId,@RequestParam(defaultValue="50") int limit,@RequestParam(defaultValue="0") int offset){return service.releases(ontologyId,limit,offset);}
    @GetMapping("/releases/{number}") public Map<String,Object> release(@PathVariable UUID ontologyId,@PathVariable int number){return service.release(ontologyId,number);}
    @GetMapping("/change-sets") public List<Map<String,Object>> changes(@PathVariable UUID ontologyId,@RequestParam(defaultValue="50") int limit,@RequestParam(defaultValue="0") int offset){return service.changes(ontologyId,limit,offset);}
    @PostMapping("/change-sets") @ResponseStatus(org.springframework.http.HttpStatus.CREATED) public Map<String,Object> create(Authentication auth,@PathVariable UUID ontologyId,@RequestBody Create body){return service.create(ontologyId,UUID.fromString(auth.getName()),body.title(),body.expectedBaseRelease());}
    @GetMapping("/change-sets/{id}") public Map<String,Object> change(@PathVariable UUID ontologyId,@PathVariable UUID id){return service.change(ontologyId,id);}
    @PutMapping("/change-sets/{id}/resources") public Map<String,Object> select(@PathVariable UUID ontologyId,@PathVariable UUID id,@RequestBody OntologyReleaseService.Selection body){return service.select(ontologyId,id,body);}
    @DeleteMapping("/change-sets/{id}/resources/{kind}/{resource}") public Map<String,Object> remove(@PathVariable UUID ontologyId,@PathVariable UUID id,@PathVariable String kind,@PathVariable UUID resource,@RequestParam long expectedRevision){return service.remove(ontologyId,id,kind,resource,expectedRevision);}
    @PostMapping("/change-sets/{id}/publish") public Map<String,Object> publish(Authentication auth,@PathVariable UUID ontologyId,@PathVariable UUID id,@RequestBody Publish body){return service.publish(ontologyId,id,UUID.fromString(auth.getName()),body.expectedRevision());}
}
