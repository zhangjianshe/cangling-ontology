package cn.cangling.ontology.server;

import cn.cangling.ontology.core.OntologyDefinition;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.jdbc.core.*;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import java.time.Instant;
import java.util.*;
import static org.springframework.http.HttpStatus.*;

@Service @Profile("postgres")
public class OntologyCatalogService {
    public record Catalog(UUID id,String apiName,String displayName,Instant createdAt,String ownerType,
            UUID ownerAccountId,UUID ownerTeamId,String ownerName,String role,String teamAccess) {}
    private final JdbcTemplate jdbc;
    private final TeamService teams;
    private final TransactionTemplate tx;
    public OntologyCatalogService(JdbcTemplate jdbc,TeamService teams){this.jdbc=jdbc;this.teams=teams;tx=new TransactionTemplate(new DataSourceTransactionManager(Objects.requireNonNull(jdbc.getDataSource())));}
    private final RowMapper<Catalog> mapper=(rs,row)->new Catalog(rs.getObject("id",UUID.class),rs.getString("api_name"),rs.getString("display_name"),rs.getTimestamp("created_at").toInstant(),rs.getObject("owner_team_id")==null?"PERSONAL":"TEAM",rs.getObject("owner_account_id",UUID.class),rs.getObject("owner_team_id",UUID.class),rs.getString("owner_name"),rs.getInt("access_level")==3?"OWNER":rs.getInt("access_level")==2?"EDITOR":"VIEWER",rs.getString("team_access"));
    private static final String VISIBLE="""
        SELECT o.*,a.access_level,COALESCE(t.name,u.display_name) owner_name FROM ontology_catalog o
        JOIN ontology_access a ON a.ontology_id=o.id
        LEFT JOIN ontology_account u ON u.id=o.owner_account_id LEFT JOIN ontology_team t ON t.id=o.owner_team_id
        WHERE a.account_id=?
        """;
    public Catalog get(UUID user,UUID ontology){return jdbc.query(VISIBLE+" AND o.id=?",mapper,user,ontology).stream().findFirst().orElseThrow(()->new ResponseStatusException(NOT_FOUND,"Ontology not found"));}
    public List<Catalog> list(UUID user,UUID project,int limit,int offset){
        ProjectService.page(limit,offset);
        if(project!=null)projectLevel(user,project,false);
        return jdbc.query(VISIBLE+" AND (?::uuid IS NULL OR EXISTS(SELECT 1 FROM ontology_project_reference r WHERE r.ontology_id=o.id AND r.project_id=?)) ORDER BY o.api_name,o.id LIMIT ? OFFSET ?",mapper,user,project,project,limit,offset);
    }
    private void lock(UUID ontology){if(jdbc.query("SELECT id FROM ontology_catalog WHERE id=? FOR UPDATE",(rs,row)->rs.getObject(1,UUID.class),ontology).isEmpty())throw new ResponseStatusException(NOT_FOUND,"Ontology not found");}
    private void owner(UUID user,UUID ontology){if(!get(user,ontology).role().equals("OWNER"))throw new ResponseStatusException(FORBIDDEN,"Only the ontology owner can manage access");}
    private void projectLevel(UUID user,UUID project,boolean owner){
        int level=jdbc.query("SELECT access_level FROM ontology_project_access WHERE project_id=? AND account_id=?",(rs,row)->rs.getInt(1),project,user).stream().findFirst().orElseThrow(()->new ResponseStatusException(NOT_FOUND,"Project not found"));
        if(owner&&level!=3)throw new ResponseStatusException(FORBIDDEN,"Only the project owner can manage access");
    }
    public OntologyDefinition create(UUID user,String api,String name,UUID team,ProjectService.TeamAccess access,UUID project){
        if(api==null||!api.matches("[a-z][a-z0-9_]{0,127}")||name==null||name.isBlank()||name.length()>256)throw new ResponseStatusException(BAD_REQUEST,"Invalid ontology name");
        return tx.execute(status->{
            if(team!=null){teams.lock(team);teams.require(user,team,true);}else if(access!=null)throw new ResponseStatusException(BAD_REQUEST,"Team access requires a team-owned ontology");
            if(project!=null)projectLevel(user,project,true);
            UUID id=UUID.randomUUID();
            var result=jdbc.queryForObject("INSERT INTO ontology_catalog(id,api_name,display_name,owner_account_id,owner_team_id,team_access) VALUES (?,?,?,?,?,?) RETURNING *",(rs,row)->new OntologyDefinition(id,rs.getString("api_name"),rs.getString("display_name"),rs.getTimestamp("created_at").toInstant()),id,api,name.trim(),team==null?user:null,team,(access==null?ProjectService.TeamAccess.VIEWER:access).name());
            if(project!=null){jdbc.update("INSERT INTO ontology_project_share VALUES (?,?)",id,project);jdbc.update("INSERT INTO ontology_project_reference VALUES (?,?)",project,id);}
            return result;
        });
    }
    public record Share(UUID projectId,String name){}
    public List<Share> shares(UUID user,UUID ontology){owner(user,ontology);return jdbc.query("SELECT p.id,p.name FROM ontology_project_share s JOIN ontology_project p ON p.id=s.project_id WHERE s.ontology_id=? ORDER BY p.created_at,p.id",(rs,row)->new Share(rs.getObject(1,UUID.class),rs.getString(2)),ontology);}
    public void share(UUID user,UUID ontology,UUID project){tx.executeWithoutResult(status->{lock(ontology);owner(user,ontology);
        if(jdbc.queryForObject("SELECT count(*) FROM ontology_project WHERE id=?",Integer.class,project)==0)throw new ResponseStatusException(NOT_FOUND,"Project not found");
        jdbc.update("INSERT INTO ontology_project_share VALUES (?,?) ON CONFLICT DO NOTHING",ontology,project);
    });}
    public void revoke(UUID user,UUID ontology,UUID project){tx.executeWithoutResult(status->{lock(ontology);owner(user,ontology);jdbc.update("DELETE FROM ontology_project_share WHERE ontology_id=? AND project_id=?",ontology,project);});}
    public void reference(UUID user,UUID project,UUID ontology){tx.executeWithoutResult(status->{lock(ontology);projectLevel(user,project,true);
        boolean owns=jdbc.queryForObject("SELECT count(*) FROM ontology_intrinsic_access WHERE ontology_id=? AND account_id=? AND access_level=3",Integer.class,ontology,user)>0;
        if(owns)jdbc.update("INSERT INTO ontology_project_share VALUES (?,?) ON CONFLICT DO NOTHING",ontology,project);
        if(jdbc.queryForObject("SELECT count(*) FROM ontology_project_share WHERE ontology_id=? AND project_id=?",Integer.class,ontology,project)==0)throw new ResponseStatusException(FORBIDDEN,"Ontology owner must authorize this project first");
        jdbc.update("INSERT INTO ontology_project_reference VALUES (?,?) ON CONFLICT DO NOTHING",project,ontology);
    });}
    public void unreference(UUID user,UUID project,UUID ontology){tx.executeWithoutResult(status->{lock(ontology);projectLevel(user,project,true);jdbc.update("DELETE FROM ontology_project_reference WHERE ontology_id=? AND project_id=?",ontology,project);});}
    public record ReferenceOption(UUID id,String apiName,String displayName,String ownerName){}
    public List<ReferenceOption> options(UUID user,UUID project){projectLevel(user,project,true);
        return jdbc.query("""
            SELECT o.*,COALESCE(t.name,u.display_name) owner_name FROM ontology_catalog o
            LEFT JOIN ontology_account u ON u.id=o.owner_account_id LEFT JOIN ontology_team t ON t.id=o.owner_team_id
            WHERE EXISTS(SELECT 1 FROM ontology_intrinsic_access a WHERE a.ontology_id=o.id AND a.account_id=? AND a.access_level=3)
            OR EXISTS(SELECT 1 FROM ontology_project_share s WHERE s.ontology_id=o.id AND s.project_id=?) ORDER BY o.created_at,o.id
            """,(rs,row)->new ReferenceOption(rs.getObject("id",UUID.class),rs.getString("api_name"),rs.getString("display_name"),rs.getString("owner_name")),user,project);
    }
    public record Grant(UUID accountId,String email,String displayName,String role){}
    public List<Grant> grants(UUID user,UUID ontology){owner(user,ontology);return jdbc.query("SELECT a.id,a.email,a.display_name,m.role FROM ontology_member m JOIN ontology_account a ON a.id=m.account_id WHERE m.ontology_id=? ORDER BY a.email",(rs,row)->new Grant(rs.getObject(1,UUID.class),rs.getString(2),rs.getString(3),rs.getString(4)),ontology);}
    public void grant(UUID user,UUID ontology,String email,ProjectService.Role role){tx.executeWithoutResult(status->{lock(ontology);owner(user,ontology);
        if(role==null||role==ProjectService.Role.OWNER)throw new ResponseStatusException(BAD_REQUEST,"Choose EDITOR or VIEWER");
        UUID account=jdbc.query("SELECT id FROM ontology_account WHERE email=?",(rs,row)->rs.getObject(1,UUID.class),AccountService.normalize(email)).stream().findFirst().orElseThrow(()->new ResponseStatusException(NOT_FOUND,"Registered account not found"));
        jdbc.update("INSERT INTO ontology_member VALUES (?,?,?) ON CONFLICT(ontology_id,account_id) DO UPDATE SET role=excluded.role",ontology,account,role.name());
    });}
    public void removeGrant(UUID user,UUID ontology,UUID account){tx.executeWithoutResult(status->{lock(ontology);owner(user,ontology);jdbc.update("DELETE FROM ontology_member WHERE ontology_id=? AND account_id=?",ontology,account);});}
    public void delete(UUID user,UUID ontology){tx.executeWithoutResult(status->{lock(ontology);owner(user,ontology);
        if(jdbc.queryForObject("SELECT count(*) FROM ontology_project_reference WHERE ontology_id=?",Integer.class,ontology)>0)throw new ResponseStatusException(CONFLICT,"Ontology is referenced by projects");
        if(jdbc.queryForObject("SELECT count(*) FROM ontology_object_type WHERE ontology_id=?",Integer.class,ontology)>0)throw new ResponseStatusException(CONFLICT,"Ontology still contains object types");
        if(jdbc.queryForObject("SELECT count(*) FROM ontology_change_set WHERE ontology_id=?",Integer.class,ontology)>0)throw new ResponseStatusException(CONFLICT,"Ontology still contains change sets");
        jdbc.update("DELETE FROM ontology_member WHERE ontology_id=?",ontology);jdbc.update("DELETE FROM ontology_project_share WHERE ontology_id=?",ontology);jdbc.update("DELETE FROM ontology_catalog WHERE id=?",ontology);
    });}
}
