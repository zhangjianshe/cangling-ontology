package cn.cangling.ontology.server;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.web.server.ResponseStatusException;
import java.time.Instant;
import java.util.*;
import static org.springframework.http.HttpStatus.*;

@Service @Profile("postgres")
public class TeamService {
    public enum Role { OWNER, MEMBER }
    public record Team(UUID id,String slug,String name,String description,Role role,Instant createdAt) {}
    public record Member(UUID accountId,String email,String displayName,Role role) {}
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    public TeamService(JdbcTemplate jdbc) { this.jdbc=jdbc; this.transactions=new TransactionTemplate(new DataSourceTransactionManager(Objects.requireNonNull(jdbc.getDataSource()))); }
    public List<Team> list(UUID user,int limit,int offset) {
        ProjectService.page(limit,offset);
        return jdbc.query("""
                SELECT t.*,m.role FROM ontology_team t JOIN ontology_team_member m ON t.id=m.team_id
                WHERE m.account_id=? ORDER BY t.slug,t.id LIMIT ? OFFSET ?
                """,(rs,row)->new Team(rs.getObject("id",UUID.class),rs.getString("slug"),rs.getString("name"),rs.getString("description"),Role.valueOf(rs.getString("role")),rs.getTimestamp("created_at").toInstant()),user,limit,offset);
    }
    public Team create(UUID user,String slug,String name,String description) {
        if(slug==null||!slug.matches("[a-z][a-z0-9_-]{1,62}[a-z0-9]")) throw new ResponseStatusException(BAD_REQUEST,"Team slug must contain 3 to 64 lowercase letters, digits, hyphens or underscores");
        if(name==null||name.isBlank()||name.length()>256||description!=null&&description.length()>4000) throw new ResponseStatusException(BAD_REQUEST,"Invalid team name or description");
        try {
            return transactions.execute(status->{
                UUID id=UUID.randomUUID();
                jdbc.update("INSERT INTO ontology_team(id,slug,name,description) VALUES (?,?,?,?)",id,slug,name.trim(),description);
                jdbc.update("INSERT INTO ontology_team_member(team_id,account_id,role) VALUES (?,?,'OWNER')",id,user);
                return new Team(id,slug,name.trim(),description,Role.OWNER,jdbc.queryForObject("SELECT created_at FROM ontology_team WHERE id=?",java.sql.Timestamp.class,id).toInstant());
            });
        } catch(DuplicateKeyException ex) { throw new ResponseStatusException(CONFLICT,"Team slug is already in use"); }
    }
    public Role require(UUID user,UUID team,boolean owner) {
        Role role=jdbc.query("SELECT role FROM ontology_team_member WHERE team_id=? AND account_id=?",(rs,row)->Role.valueOf(rs.getString(1)),team,user).stream().findFirst()
                .orElseThrow(()->new ResponseStatusException(NOT_FOUND,"Team not found"));
        if(owner&&role!=Role.OWNER)throw new ResponseStatusException(FORBIDDEN,"Only team owners can manage the team");
        return role;
    }
    void lock(UUID team) {
        if(jdbc.query("SELECT id FROM ontology_team WHERE id=? FOR UPDATE",(rs,row)->rs.getObject(1,UUID.class),team).isEmpty())throw new ResponseStatusException(NOT_FOUND,"Team not found");
    }
    public List<Member> members(UUID user,UUID team) {
        require(user,team,false);
        return jdbc.query("SELECT a.id,a.email,a.display_name,m.role FROM ontology_account a JOIN ontology_team_member m ON m.account_id=a.id WHERE m.team_id=? ORDER BY a.email",
                (rs,row)->new Member(rs.getObject("id",UUID.class),rs.getString("email"),rs.getString("display_name"),Role.valueOf(rs.getString("role"))),team);
    }
    public Member add(UUID user,UUID team,String email,Role role) {
        return transactions.execute(status->{
            lock(team);require(user,team,true);
            if(role==null)throw new ResponseStatusException(BAD_REQUEST,"Team role is required");
            var account=jdbc.query("SELECT id,email,display_name FROM ontology_account WHERE email=?",(rs,row)->new Member(rs.getObject("id",UUID.class),rs.getString("email"),rs.getString("display_name"),role),AccountService.normalize(email))
                    .stream().findFirst().orElseThrow(()->new ResponseStatusException(NOT_FOUND,"Registered account not found"));
            try{jdbc.update("INSERT INTO ontology_team_member(team_id,account_id,role) VALUES (?,?,?)",team,account.accountId(),role.name());}
            catch(DuplicateKeyException ex){throw new ResponseStatusException(CONFLICT,"Account is already a team member");}
            return account;
        });
    }
    public void change(UUID user,UUID team,UUID account,Role role,boolean remove) {
        transactions.executeWithoutResult(status->{
            lock(team);
            if(remove&&user.equals(account))require(user,team,false);else require(user,team,true);
            Role existing=jdbc.query("SELECT role FROM ontology_team_member WHERE team_id=? AND account_id=?",(rs,row)->Role.valueOf(rs.getString(1)),team,account).stream().findFirst()
                    .orElseThrow(()->new ResponseStatusException(NOT_FOUND,"Team member not found"));
            if(!remove&&role==null)throw new ResponseStatusException(BAD_REQUEST,"Team role is required");
            if(existing==Role.OWNER && (remove||role!=Role.OWNER) && jdbc.queryForObject("SELECT count(*) FROM ontology_team_member WHERE team_id=? AND role='OWNER'",Integer.class,team)<=1)
                throw new ResponseStatusException(CONFLICT,"A team must retain at least one owner");
            if(remove) {
                jdbc.update("DELETE FROM ontology_team_member WHERE team_id=? AND account_id=?",team,account);
                jdbc.update("DELETE FROM ontology_project_member m USING ontology_project p WHERE m.project_id=p.id AND p.owner_team_id=? AND m.account_id=?",team,account);
                jdbc.update("DELETE FROM ontology_member m USING ontology_catalog o WHERE m.ontology_id=o.id AND o.owner_team_id=? AND m.account_id=?",team,account);
            } else jdbc.update("UPDATE ontology_team_member SET role=? WHERE team_id=? AND account_id=?",role.name(),team,account);
        });
    }
}
