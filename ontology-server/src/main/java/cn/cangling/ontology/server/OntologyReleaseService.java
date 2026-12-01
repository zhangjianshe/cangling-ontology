package cn.cangling.ontology.server;

import cn.cangling.ontology.core.*;
import cn.cangling.ontology.metadata.MetadataService;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.core.type.TypeReference;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;
import static org.springframework.http.HttpStatus.*;

@Service @Profile("postgres")
public class OntologyReleaseService {
    private final JdbcTemplate db; private final ObjectMapper json; private final MetadataService metadata; private final TransactionTemplate tx;
    public record Selection(String kind, UUID resourceId, int version, long expectedResourceRevision, long expectedRevision) {}
    public OntologyReleaseService(JdbcTemplate db,ObjectMapper json,MetadataService metadata){this.db=db;this.json=json;this.metadata=metadata;tx=new TransactionTemplate(new DataSourceTransactionManager(Objects.requireNonNull(db.getDataSource())));}
    private void fail(org.springframework.http.HttpStatus status,String message){throw new ResponseStatusException(status,message);}
    private void lock(UUID ontology){if(db.queryForList("SELECT id FROM ontology_catalog WHERE id=? FOR UPDATE",ontology).isEmpty())fail(NOT_FOUND,"Ontology not found");}
    private int latest(UUID ontology){return db.queryForObject("SELECT COALESCE(MAX(number),0) FROM ontology_release WHERE ontology_id=?",Integer.class,ontology);}
    private Map<String,Object> decode(String value){try{return json.readValue(value,new TypeReference<>(){});}catch(Exception e){throw new IllegalStateException(e);}}
    private String encode(Object value){try{return json.writeValueAsString(value);}catch(Exception e){throw new IllegalStateException(e);}}
    private Map<String,Object> row(Map<String,Object> value){var result=new LinkedHashMap<>(value);if(result.containsKey("manifest"))result.put("manifest",decode(result.get("manifest").toString()));return result;}
    public List<Map<String,Object>> releases(UUID ontology,int limit,int offset){ProjectService.page(limit,offset);return db.queryForList("SELECT * FROM ontology_release WHERE ontology_id=? ORDER BY number DESC LIMIT ? OFFSET ?",ontology,limit,offset).stream().map(this::row).toList();}
    public Map<String,Object> release(UUID ontology,int number){return db.queryForList("SELECT * FROM ontology_release WHERE ontology_id=? AND number=?",ontology,number).stream().findFirst().map(this::row).orElseThrow(()->new ResponseStatusException(NOT_FOUND,"Release not found"));}
    public List<Map<String,Object>> changes(UUID ontology,int limit,int offset){ProjectService.page(limit,offset);return db.queryForList("SELECT * FROM ontology_change_set WHERE ontology_id=? ORDER BY created_at DESC,id LIMIT ? OFFSET ?",ontology,limit,offset);}
    public Map<String,Object> change(UUID ontology,UUID id){var change=db.queryForList("SELECT * FROM ontology_change_set WHERE ontology_id=? AND id=?",ontology,id).stream().findFirst().orElseThrow(()->new ResponseStatusException(NOT_FOUND,"Change set not found"));change.put("resources",db.queryForList("SELECT * FROM ontology_change_entry WHERE change_set_id=? ORDER BY CASE kind WHEN 'OBJECT_TYPE' THEN 0 ELSE 1 END,resource_id",id));return change;}
    public Map<String,Object> create(UUID ontology,UUID user,String title,int base){
        if(title==null||title.isBlank()||title.length()>256||base<0)fail(BAD_REQUEST,"Invalid change set title or baseline");
        return tx.execute(status->{lock(ontology);if(latest(ontology)!=base)fail(CONFLICT,"Ontology release baseline has changed");UUID id=UUID.randomUUID();db.update("INSERT INTO ontology_change_set(id,ontology_id,title,base_release,created_by) VALUES (?,?,?,?,?)",id,ontology,title.trim(),base,user);return change(ontology,id);});
    }
    private Map<String,Object> writable(UUID ontology,UUID id,long revision){
        db.queryForList("SELECT id FROM ontology_change_set WHERE ontology_id=? AND id=? FOR UPDATE",ontology,id);
        var c=change(ontology,id);if(!"OPEN".equals(c.get("status"))||((Number)c.get("revision")).longValue()!=revision)fail(CONFLICT,"Change set revision or status has changed");return c;
    }
    private Map<String,Object> definition(UUID ontology,String kind,UUID id,int version,long revision,boolean publish){
        if(id==null||version<1||revision<1)fail(BAD_REQUEST,"Invalid resource selection");
        if("OBJECT_TYPE".equals(kind)){
            var value=metadata.getVersion(ontology,id,version);
            if(value.revision()!=revision)fail(CONFLICT,"Resource revision has changed");
            if(publish&&value.status()==VersionStatus.DRAFT)value=metadata.publish(ontology,id,version,revision);
            var map=decode(encode(value));map.put("apiName",metadata.getObjectType(ontology,id).apiName());return map;
        }
        if("LINK_TYPE".equals(kind)){
            var value=metadata.getLinkVersion(ontology,id,version);
            if(value.revision()!=revision)fail(CONFLICT,"Resource revision has changed");
            if(publish&&value.status()==VersionStatus.DRAFT)value=metadata.publishLinkVersion(ontology,id,version,revision);
            var map=decode(encode(value));map.put("apiName",metadata.getLinkType(ontology,id).apiName());return map;
        }
        fail(BAD_REQUEST,"Action type definitions are not implemented");return Map.of();
    }
    public Map<String,Object> select(UUID ontology,UUID id,Selection input){
        return tx.execute(status->{lock(ontology);writable(ontology,id,input.expectedRevision());definition(ontology,input.kind(),input.resourceId(),input.version(),input.expectedResourceRevision(),false);
            db.update("INSERT INTO ontology_change_entry(change_set_id,kind,resource_id,version,expected_resource_revision) VALUES (?,?,?,?,?) ON CONFLICT(change_set_id,kind,resource_id) DO UPDATE SET version=EXCLUDED.version,expected_resource_revision=EXCLUDED.expected_resource_revision",id,input.kind(),input.resourceId(),input.version(),input.expectedResourceRevision());
            db.update("UPDATE ontology_change_set SET revision=revision+1 WHERE id=?",id);return change(ontology,id);});
    }
    public Map<String,Object> remove(UUID ontology,UUID id,String kind,UUID resource,long revision){return tx.execute(status->{lock(ontology);writable(ontology,id,revision);if(db.update("DELETE FROM ontology_change_entry WHERE change_set_id=? AND kind=? AND resource_id=?",id,kind,resource)==0)fail(NOT_FOUND,"Change entry not found");db.update("UPDATE ontology_change_set SET revision=revision+1 WHERE id=?",id);return change(ontology,id);});}
    private Map<String,Object> snapshot(UUID ontology,String kind,UUID id,int version,Map<String,Object> definition){db.update("INSERT INTO ontology_resource_version(ontology_id,kind,resource_id,version,definition) VALUES (?,?,?,?,?::jsonb) ON CONFLICT DO NOTHING",ontology,kind,id,version,encode(definition));return Map.of("kind",kind,"resourceId",id.toString(),"version",version,"definition",decode(db.queryForObject("SELECT definition::text FROM ontology_resource_version WHERE ontology_id=? AND kind=? AND resource_id=? AND version=?",String.class,ontology,kind,id,version)));}
    @SuppressWarnings("unchecked")
    public Map<String,Object> publish(UUID ontology,UUID id,UUID user,long revision){return tx.execute(status->{
        lock(ontology);var c=writable(ontology,id,revision);int base=((Number)c.get("base_release")).intValue();if(base!=latest(ontology))fail(CONFLICT,"Ontology release baseline has changed");
        var entries=db.queryForList("SELECT * FROM ontology_change_entry WHERE change_set_id=? ORDER BY CASE kind WHEN 'OBJECT_TYPE' THEN 0 ELSE 1 END,resource_id",id);if(entries.isEmpty())fail(BAD_REQUEST,"Cannot publish an empty change set");
        Map<String,Map<String,Object>> resources=new TreeMap<>();
        if(base>0)for(var item:(List<Map<String,Object>>) ((Map<String,Object>)release(ontology,base).get("manifest")).get("resources"))resources.put(item.get("kind")+"/"+item.get("resourceId"),item);
        for(var entry:entries){String kind=entry.get("kind").toString();UUID resource=(UUID)entry.get("resource_id");int version=((Number)entry.get("version")).intValue();String key=kind+"/"+resource;var previous=resources.get(key);if(previous!=null&&((Number)previous.get("version")).intValue()>version)fail(CONFLICT,"Resource downgrade is not allowed");var definition=definition(ontology,kind,resource,version,((Number)entry.get("expected_resource_revision")).longValue(),true);resources.put(key,snapshot(ontology,kind,resource,version,definition));}
        Map<String,Map<String,Object>> dependencies=new TreeMap<>();
        for(var resource:resources.values())if(resource.get("kind").equals("LINK_TYPE")){
            var def=(Map<String,Object>)resource.get("definition");for(String end:List.of("source","target")){
                UUID type=UUID.fromString(def.get(end+"ObjectTypeId").toString());int version=((Number)def.get(end+"Version")).intValue();var value=metadata.getVersion(ontology,type,version);if(value.status()!=VersionStatus.PUBLISHED)fail(BAD_REQUEST,"Link endpoints must be published");
                var dependency=definition(ontology,"OBJECT_TYPE",type,version,value.revision(),false);dependencies.put(type+"/"+version,snapshot(ontology,"OBJECT_TYPE",type,version,dependency));
            }
        }
        var manifest=Map.of("resources",resources.values(),"dependencies",dependencies.values());
        db.update("INSERT INTO ontology_release(ontology_id,number,title,change_set_id,created_by,manifest) VALUES (?,?,?,?,?,?::jsonb)",ontology,base+1,c.get("title"),id,user,encode(manifest));
        db.update("UPDATE ontology_change_set SET status='PUBLISHED',revision=revision+1 WHERE id=?",id);return release(ontology,base+1);
    });}
    public ObjectTypeVersion publishObject(UUID ontology,UUID user,UUID type,int version,long revision){return tx.execute(status->{lock(ontology);if(metadata.getVersion(ontology,type,version).status()!=VersionStatus.DRAFT)fail(CONFLICT,"Only draft versions can be published");var c=create(ontology,user,"Object type publication",latest(ontology));UUID id=(UUID)c.get("id");select(ontology,id,new Selection("OBJECT_TYPE",type,version,revision,1));publish(ontology,id,user,2);return metadata.getVersion(ontology,type,version);});}
    public LinkTypeDefinition publishLink(UUID ontology,UUID user,java.util.function.Supplier<LinkTypeDefinition> createLink){return tx.execute(status->{lock(ontology);var link=createLink.get();var c=create(ontology,user,"Link type publication",latest(ontology));UUID id=(UUID)c.get("id");select(ontology,id,new Selection("LINK_TYPE",link.id(),1,1,1));publish(ontology,id,user,2);return link;});}
    public LinkTypeVersion publishLinkVersion(UUID ontology,UUID user,UUID type,int version,long revision){return tx.execute(status->{
        lock(ontology);if(metadata.getLinkVersion(ontology,type,version).status()!=VersionStatus.DRAFT)fail(CONFLICT,"Only draft versions can be published");
        var c=create(ontology,user,"Link type publication",latest(ontology));UUID id=(UUID)c.get("id");
        select(ontology,id,new Selection("LINK_TYPE",type,version,revision,1));publish(ontology,id,user,2);return metadata.getLinkVersion(ontology,type,version);
    });}
}
