package cn.cangling.ontology.server;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;
import static org.springframework.http.HttpStatus.*;

@RestController @Profile("postgres") @RequestMapping("/api/v1/ontologies/{ontologyId}")
public class ObjectTypePresentationController {
    private static final Set<String> ICONS=Set.of("diamond","pin","sensor","user","building","document","alert","task","layers","globe","leaf","tree","water","wind","recycle","solar","factory","fish");
    private final JdbcTemplate db;
    public ObjectTypePresentationController(JdbcTemplate db){this.db=db;}
    public record Presentation(UUID objectTypeId,String icon,long revision) {}
    public record Update(String icon,long expectedRevision) {}
    private void requireType(UUID ontology,UUID type){if(db.queryForObject("SELECT count(*) FROM ontology_object_type WHERE ontology_id=? AND id=?",Integer.class,ontology,type)==0)throw new ResponseStatusException(NOT_FOUND,"Object type not found");}
    @GetMapping("/object-type-presentations")
    public List<Presentation> list(@PathVariable UUID ontologyId,@RequestParam(defaultValue="50") int limit,@RequestParam(defaultValue="0") int offset){ProjectService.page(limit,offset);return db.query("SELECT * FROM ontology_object_type_presentation WHERE ontology_id=? ORDER BY object_type_id LIMIT ? OFFSET ?",(rs,row)->new Presentation(rs.getObject("object_type_id",UUID.class),rs.getString("icon"),rs.getLong("revision")),ontologyId,limit,offset);}
    @GetMapping("/object-types/{id}/presentation")
    public Presentation get(@PathVariable UUID ontologyId,@PathVariable UUID id){requireType(ontologyId,id);return db.query("SELECT * FROM ontology_object_type_presentation WHERE ontology_id=? AND object_type_id=?",(rs,row)->new Presentation(id,rs.getString("icon"),rs.getLong("revision")),ontologyId,id).stream().findFirst().orElse(new Presentation(id,"diamond",0));}
    @PutMapping("/object-types/{id}/presentation")
    public Presentation update(@PathVariable UUID ontologyId,@PathVariable UUID id,@RequestBody Update input){
        requireType(ontologyId,id);if(input.icon()==null||!ICONS.contains(input.icon())||input.expectedRevision()<0)throw new ResponseStatusException(BAD_REQUEST,"Invalid object icon");
        int count=db.update("""
            INSERT INTO ontology_object_type_presentation(ontology_id,object_type_id,icon,revision)
            SELECT ?,?,?,1 WHERE ?=0
            ON CONFLICT(object_type_id) DO NOTHING
            """,ontologyId,id,input.icon(),input.expectedRevision());
        if(count==0)count=db.update("UPDATE ontology_object_type_presentation SET icon=?,revision=revision+1 WHERE ontology_id=? AND object_type_id=? AND revision=?",input.icon(),ontologyId,id,input.expectedRevision());
        if(count==0)throw new ResponseStatusException(CONFLICT,"Object icon has changed; reload and try again");
        return get(ontologyId,id);
    }
}
