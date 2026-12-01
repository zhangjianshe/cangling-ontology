package cn.cangling.ontology.server;

import cn.cangling.ontology.core.OntologyDefinition;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.jdbc.core.*;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.web.server.ResponseStatusException;
import java.time.Instant;
import java.util.*;
import static org.springframework.http.HttpStatus.*;

@Service @Profile("postgres")
public class ProjectService {
    public enum Role { OWNER, EDITOR, VIEWER }
    public enum TeamAccess { NONE, VIEWER, EDITOR }
    public record Project(UUID id,String name,String description,Role role,Instant createdAt,
            String ownerType,UUID ownerAccountId,UUID ownerTeamId,String ownerName,TeamAccess teamAccess,long revision) {}
    public record Member(UUID accountId,String email,String displayName,Role role,String source,Role directRole) {}
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final TeamService teams;
    public ProjectService(JdbcTemplate jdbc,TeamService teams) {
        this.jdbc=jdbc;this.teams=teams;this.ontologyCatalog=new OntologyCatalogService(jdbc,teams);this.transactions=new TransactionTemplate(new DataSourceTransactionManager(Objects.requireNonNull(jdbc.getDataSource())));
    }
    private static Role role(int level) { return level==3?Role.OWNER:level==2?Role.EDITOR:Role.VIEWER; }
    private final RowMapper<Project> mapper=(rs,row)->new Project(rs.getObject("id",UUID.class),rs.getString("name"),rs.getString("description"),role(rs.getInt("access_level")),rs.getTimestamp("created_at").toInstant(),
            rs.getObject("owner_team_id")==null?"PERSONAL":"TEAM",rs.getObject("owner_account_id",UUID.class),rs.getObject("owner_team_id",UUID.class),rs.getString("owner_name"),TeamAccess.valueOf(rs.getString("team_access")),rs.getLong("revision"));
    private static final String VISIBLE="""
            SELECT p.*,v.access_level,COALESCE(t.name,a.display_name) AS owner_name FROM ontology_project p
            JOIN ontology_project_access v ON v.project_id=p.id
            LEFT JOIN ontology_account a ON a.id=p.owner_account_id LEFT JOIN ontology_team t ON t.id=p.owner_team_id
            WHERE v.account_id=?
            """;
    public List<Project> list(UUID user,int limit,int offset) { page(limit,offset);return jdbc.query(VISIBLE+" ORDER BY p.created_at,p.id LIMIT ? OFFSET ?",mapper,user,limit,offset); }
    public Project get(UUID user,UUID project) { return jdbc.query(VISIBLE+" AND p.id=?",mapper,user,project).stream().findFirst().orElseThrow(()->new ResponseStatusException(NOT_FOUND,"Project not found")); }
    public Project create(UUID user,String name,String description) { return create(user,name,description,null,null); }
    public Project create(UUID user,String name,String description,UUID team,TeamAccess access) {
        validate(name,description);
        return transactions.execute(status->{
            if(team!=null){teams.lock(team);teams.require(user,team,true);}
            else if(access!=null)throw new ResponseStatusException(BAD_REQUEST,"Team access requires a team-owned project");
            UUID id=UUID.randomUUID();
            jdbc.update("INSERT INTO ontology_project(id,name,description,owner_account_id,owner_team_id,team_access) VALUES (?,?,?,?,?,?)",
                    id,name.trim(),description,team==null?user:null,team,(access==null?TeamAccess.VIEWER:access).name());
            return get(user,id);
        });
    }
    private static void validate(String name,String description) {
        if(name==null||name.isBlank()||name.length()>256||description!=null&&description.length()>4000)throw new ResponseStatusException(BAD_REQUEST,"Project name is required (max 256); description max 4000 characters");
    }
    private void lock(UUID project) {
        if(jdbc.query("SELECT id FROM ontology_project WHERE id=? FOR UPDATE",(rs,row)->rs.getObject(1,UUID.class),project).isEmpty())throw new ResponseStatusException(NOT_FOUND,"Project not found");
    }
    private Project manage(UUID user,UUID id) {
        var project=get(user,id);if(project.role()!=Role.OWNER)throw new ResponseStatusException(FORBIDDEN,"Only the project owner can manage access");return project;
    }
    public Role require(UUID user,UUID project,boolean write) {
        Role role=jdbc.query("SELECT access_level FROM ontology_project_access WHERE account_id=? AND project_id=?",(rs,row)->role(rs.getInt(1)),user,project).stream().findFirst().orElseThrow(()->new ResponseStatusException(NOT_FOUND,"Project not found"));
        if(write&&role==Role.VIEWER)throw new ResponseStatusException(FORBIDDEN,"Project is read only for this account");return role;
    }
    public void requireOntology(UUID user,UUID ontology,boolean write) {
        var level=jdbc.query("SELECT access_level FROM ontology_access WHERE account_id=? AND ontology_id=?",(rs,row)->rs.getInt(1),user,ontology).stream().findFirst().orElseThrow(()->new ResponseStatusException(NOT_FOUND,"Ontology not found"));
        if(write&&level<2)throw new ResponseStatusException(FORBIDDEN,"Ontology is read only for this account");
    }
    public List<Member> members(UUID user,UUID project) {
        require(user,project,false);
        return jdbc.query("""
                SELECT a.id,a.email,a.display_name,v.access_level,p.owner_account_id,tm.role AS team_role,dm.role AS direct_role,p.team_access
                FROM ontology_project_access v JOIN ontology_account a ON a.id=v.account_id JOIN ontology_project p ON p.id=v.project_id
                LEFT JOIN ontology_team_member tm ON tm.team_id=p.owner_team_id AND tm.account_id=a.id
                LEFT JOIN ontology_project_member dm ON dm.project_id=p.id AND dm.account_id=a.id
                WHERE p.id=? ORDER BY a.email
                """,(rs,row)->{
                    Role effective=role(rs.getInt("access_level"));String source;
                    if(rs.getObject("id").equals(rs.getObject("owner_account_id")))source="PERSONAL_OWNER";
                    else if("OWNER".equals(rs.getString("team_role")))source="TEAM_OWNER";
                    else if(rs.getString("direct_role")!=null && ("EDITOR".equals(rs.getString("direct_role"))||!"EDITOR".equals(rs.getString("team_access"))||rs.getString("team_role")==null))source="DIRECT";
                    else source="TEAM_BASE";
                    return new Member(rs.getObject("id",UUID.class),rs.getString("email"),rs.getString("display_name"),effective,source,rs.getString("direct_role")==null?null:Role.valueOf(rs.getString("direct_role")));
                },project);
    }
    public Member addMember(UUID user,UUID project,String email,Role role) {
        return transactions.execute(status->{
            lock(project);manage(user,project);
            if(role==null||role==Role.OWNER)throw new ResponseStatusException(BAD_REQUEST,"Choose EDITOR or VIEWER");
            var account=jdbc.query("SELECT id,email,display_name FROM ontology_account WHERE email=?",(rs,row)->new Member(rs.getObject("id",UUID.class),rs.getString("email"),rs.getString("display_name"),role,"DIRECT",role),AccountService.normalize(email)).stream().findFirst().orElseThrow(()->new ResponseStatusException(NOT_FOUND,"Registered account not found"));
            if(get(user,project).ownerAccountId()!=null && account.accountId().equals(get(user,project).ownerAccountId()))throw new ResponseStatusException(CONFLICT,"Account already owns this project");
            try{jdbc.update("INSERT INTO ontology_project_member(project_id,account_id,role) VALUES (?,?,?)",project,account.accountId(),role.name());}
            catch(DuplicateKeyException ex){throw new ResponseStatusException(CONFLICT,"Account is already a project member");}
            return members(user,project).stream().filter(m->m.accountId().equals(account.accountId())).findFirst().orElseThrow();
        });
    }
    public Member changeMember(UUID user,UUID project,UUID account,Role role) {
        return transactions.execute(status->{lock(project);manage(user,project);
            if(role==null||role==Role.OWNER)throw new ResponseStatusException(BAD_REQUEST,"Choose EDITOR or VIEWER");
            if(jdbc.update("UPDATE ontology_project_member SET role=? WHERE project_id=? AND account_id=?",role.name(),project,account)==0)
                throw new ResponseStatusException(NOT_FOUND,"Direct project grant not found");
            return members(user,project).stream().filter(m->m.accountId().equals(account)).findFirst().orElseThrow();
        });
    }
    public void removeMember(UUID user,UUID project,UUID account) {
        transactions.executeWithoutResult(status->{lock(project);manage(user,project);
            if(jdbc.update("DELETE FROM ontology_project_member WHERE project_id=? AND account_id=?",project,account)==0)throw new ResponseStatusException(NOT_FOUND,"Direct project grant not found");
        });
    }
    public Project update(UUID user,UUID project,long revision,String name,String description,TeamAccess access) {
        validate(name,description);
        return transactions.execute(status->{lock(project);var current=manage(user,project);checkRevision(current,revision);
            if(current.ownerTeamId()==null&&access!=null)throw new ResponseStatusException(BAD_REQUEST,"Team access requires a team-owned project");
            jdbc.update("UPDATE ontology_project SET name=?,description=?,team_access=?,revision=revision+1 WHERE id=?",name.trim(),description,(access==null?current.teamAccess():access).name(),project);return get(user,project);
        });
    }
    public Project transfer(UUID user,UUID project,long revision,UUID account,UUID team) {
        if((account==null)==(team==null))throw new ResponseStatusException(BAD_REQUEST,"Choose exactly one personal or team owner");
        if(account!=null&&!account.equals(user))throw new ResponseStatusException(BAD_REQUEST,"Personal transfer target must be your own account");
        return transactions.execute(status->{
            // Team operations always lock team before project to avoid inversion with member removal.
            if(team!=null){teams.lock(team);teams.require(user,team,true);}
            lock(project);var current=manage(user,project);checkRevision(current,revision);
            jdbc.update("UPDATE ontology_project SET owner_account_id=?,owner_team_id=?,revision=revision+1 WHERE id=?",account,team,project);
            if(account!=null)jdbc.update("DELETE FROM ontology_project_member WHERE project_id=? AND account_id=?",project,account);
            return get(user,project);
        });
    }
    public void delete(UUID user,UUID project){transactions.executeWithoutResult(status->{
        lock(project);manage(user,project);
        if(jdbc.queryForObject("SELECT count(*) FROM ontology_object_instance i JOIN ontology_data_space d ON d.id=i.data_space_id WHERE d.project_id=?",Integer.class,project)>0)throw new ResponseStatusException(CONFLICT,"Project contains objects; archive or migrate data before deleting");
        jdbc.update("DELETE FROM ontology_project_reference WHERE project_id=?",project);
        jdbc.update("DELETE FROM ontology_project_share WHERE project_id=?",project);
        jdbc.update("DELETE FROM ontology_project_member WHERE project_id=?",project);
        jdbc.update("DELETE FROM ontology_project WHERE id=?",project);
    });}
    private static void checkRevision(Project current,long revision) {
        if(revision<1)throw new ResponseStatusException(BAD_REQUEST,"expectedRevision must be positive");
        if(current.revision()!=revision)throw new ResponseStatusException(CONFLICT,"Project changed; refresh and try again");
    }
    public OntologyDefinition createOntology(UUID user, UUID project, String apiName, String displayName) {
        if(project==null)throw new ResponseStatusException(BAD_REQUEST,"projectId is required");
        return transactions.execute(status->{
            var p=manage(user,project);
            return ontologyCatalog.create(user,apiName,displayName,p.ownerTeamId(),null,project);
        });
    }
    private final OntologyCatalogService ontologyCatalog;
    public List<OntologyDefinition> ontologies(UUID user, UUID project, int limit, int offset) {
        page(limit,offset); if(project!=null)require(user,project,false);
        return ontologyCatalog.list(user,project,limit,offset).stream().map(o->new OntologyDefinition(o.id(),o.apiName(),o.displayName(),o.createdAt())).toList();
    }
    static void page(int limit,int offset) { if(limit<1||limit>100||offset<0) throw new ResponseStatusException(BAD_REQUEST,"limit must be 1..100 and offset nonnegative"); }
}
