package cn.cangling.ontology.server;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.core.Authentication;
import org.springframework.http.HttpStatus;
import java.util.*;
@RestController @Profile("postgres") @RequestMapping("/api/v1/ontologies/{ontologyId}")
public class OntologyOwnershipController {
 private final OntologyCatalogService catalog;
 public OntologyOwnershipController(OntologyCatalogService catalog){this.catalog=catalog;}
 private UUID user(Authentication auth){return UUID.fromString(auth.getName());}
 @GetMapping public OntologyCatalogService.Catalog get(Authentication auth,@PathVariable UUID ontologyId){return catalog.get(user(auth),ontologyId);}
 @GetMapping("/project-shares") public List<OntologyCatalogService.Share> shares(Authentication auth,@PathVariable UUID ontologyId){return catalog.shares(user(auth),ontologyId);}
 public record ProjectShare(UUID projectId){}
 @PostMapping("/project-shares") @ResponseStatus(HttpStatus.NO_CONTENT) public void share(Authentication auth,@PathVariable UUID ontologyId,@RequestBody ProjectShare body){catalog.share(user(auth),ontologyId,body.projectId());}
 @DeleteMapping("/project-shares/{projectId}") @ResponseStatus(HttpStatus.NO_CONTENT) public void revoke(Authentication auth,@PathVariable UUID ontologyId,@PathVariable UUID projectId){catalog.revoke(user(auth),ontologyId,projectId);}
 @GetMapping("/members") public List<OntologyCatalogService.Grant> grants(Authentication auth,@PathVariable UUID ontologyId){return catalog.grants(user(auth),ontologyId);}
 public record Grant(String email,ProjectService.Role role){}
 @PostMapping("/members") @ResponseStatus(HttpStatus.NO_CONTENT) public void grant(Authentication auth,@PathVariable UUID ontologyId,@RequestBody Grant body){catalog.grant(user(auth),ontologyId,body.email(),body.role());}
 @DeleteMapping("/members/{accountId}") @ResponseStatus(HttpStatus.NO_CONTENT) public void remove(Authentication auth,@PathVariable UUID ontologyId,@PathVariable UUID accountId){catalog.removeGrant(user(auth),ontologyId,accountId);}
 @DeleteMapping @ResponseStatus(HttpStatus.NO_CONTENT) public void delete(Authentication auth,@PathVariable UUID ontologyId){catalog.delete(user(auth),ontologyId);}
}
