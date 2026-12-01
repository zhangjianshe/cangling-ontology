package cn.cangling.ontology.server;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.core.Authentication;
import org.springframework.http.HttpStatus;
import java.util.*;

@RestController @Profile("postgres") @RequestMapping("/api/v1/teams")
public class TeamController {
    private final TeamService teams;
    public TeamController(TeamService teams){this.teams=teams;}
    public record CreateTeam(String slug,String name,String description){}
    public record AddMember(String email,TeamService.Role role){}
    public record ChangeRole(TeamService.Role role){}
    @GetMapping public List<TeamService.Team> list(Authentication a,@RequestParam(defaultValue="50")int limit,@RequestParam(defaultValue="0")int offset){return teams.list(UUID.fromString(a.getName()),limit,offset);}
    @PostMapping @ResponseStatus(HttpStatus.CREATED) public TeamService.Team create(Authentication a,@RequestBody CreateTeam b){return teams.create(UUID.fromString(a.getName()),b.slug(),b.name(),b.description());}
    @GetMapping("/{team}/members") public List<TeamService.Member> members(Authentication a,@PathVariable UUID team){return teams.members(UUID.fromString(a.getName()),team);}
    @PostMapping("/{team}/members") @ResponseStatus(HttpStatus.CREATED) public TeamService.Member add(Authentication a,@PathVariable UUID team,@RequestBody AddMember b){return teams.add(UUID.fromString(a.getName()),team,b.email(),b.role());}
    @PatchMapping("/{team}/members/{account}") @ResponseStatus(HttpStatus.NO_CONTENT) public void role(Authentication a,@PathVariable UUID team,@PathVariable UUID account,@RequestBody ChangeRole b){teams.change(UUID.fromString(a.getName()),team,account,b.role(),false);}
    @DeleteMapping("/{team}/members/{account}") @ResponseStatus(HttpStatus.NO_CONTENT) public void remove(Authentication a,@PathVariable UUID team,@PathVariable UUID account){teams.change(UUID.fromString(a.getName()),team,account,null,true);}
}
