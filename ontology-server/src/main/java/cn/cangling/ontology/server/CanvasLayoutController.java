package cn.cangling.ontology.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.util.UUID;
import static org.springframework.http.HttpStatus.*;

/** Shared visual layout, independent from schema versions and releases. */
@RestController @Profile("postgres")
@RequestMapping("/api/v1/ontologies/{ontologyId}/canvas-layout")
public class CanvasLayoutController {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    public CanvasLayoutController(JdbcTemplate db,ObjectMapper json){this.db=db;this.json=json;}
    public record Layout(JsonNode layout,long revision) {}
    public record Update(JsonNode layout,long expectedRevision) {}
    @GetMapping public Layout get(@PathVariable UUID ontologyId){
        return db.query("SELECT layout_json,revision FROM ontology_canvas_layout WHERE ontology_id=?",(rs,row)->{
            try{return new Layout(json.readTree(rs.getString(1)),rs.getLong(2));}
            catch(java.io.IOException e){throw new IllegalStateException(e);}
        },ontologyId).stream().findFirst().orElse(new Layout(json.createObjectNode(),0));
    }
    private static void point(JsonNode node){
        for(String key:new String[]{"x","y"})if(node==null||!node.path(key).isNumber()||!Double.isFinite(node.path(key).asDouble())||Math.abs(node.path(key).asDouble())>1_000_000)throw new ResponseStatusException(BAD_REQUEST,"Invalid canvas coordinates");
    }
    @PutMapping public Layout save(@PathVariable UUID ontologyId,@RequestBody Update input){
        JsonNode value=input.layout();
        if(input.expectedRevision()<0||value==null||!value.isObject()||!value.path("positions").isObject()||value.path("positions").size()>5000||value.toString().length()>500_000)throw new ResponseStatusException(BAD_REQUEST,"Invalid canvas layout");
        point(value.get("view"));double scale=value.path("view").path("scale").asDouble(-1);
        if(!Double.isFinite(scale)||scale<.4||scale>2)throw new ResponseStatusException(BAD_REQUEST,"Invalid canvas scale");
        value.path("positions").fields().forEachRemaining(entry->{try{UUID.fromString(entry.getKey());}catch(IllegalArgumentException e){throw new ResponseStatusException(BAD_REQUEST,"Invalid object ID");}point(entry.getValue());});
        int count=db.update("INSERT INTO ontology_canvas_layout(ontology_id,layout_json,revision) SELECT ?,?,1 WHERE ?=0 ON CONFLICT(ontology_id) DO NOTHING",ontologyId,value.toString(),input.expectedRevision());
        if(count==0)count=db.update("UPDATE ontology_canvas_layout SET layout_json=?,revision=revision+1 WHERE ontology_id=? AND revision=?",value.toString(),ontologyId,input.expectedRevision());
        if(count==0)throw new ResponseStatusException(CONFLICT,"Canvas layout has changed; reload and try again");
        return get(ontologyId);
    }
}
