package cn.cangling.ontology.server;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;
import com.fasterxml.jackson.databind.*;
import cn.cangling.ontology.core.PropertyDefinition;
import cn.cangling.ontology.metadata.ObjectTypeCompatibility;
import static org.springframework.http.HttpStatus.*;

/** Project runtime configuration is separate from ontology model ownership. */
@RestController @Profile("postgres")
@RequestMapping("/api/v1/projects/{projectId}/runtime")
public class ProjectRuntimeController {
    private final JdbcTemplate db;private final ProjectService projects;private final OntologyReleaseService ontologyReleases;private final ObjectMapper json;
    public ProjectRuntimeController(JdbcTemplate db,ProjectService projects,OntologyReleaseService ontologyReleases,ObjectMapper json){this.db=db;this.projects=projects;this.ontologyReleases=ontologyReleases;this.json=json;}
    private UUID user(Authentication auth){return UUID.fromString(auth.getName());}
    @GetMapping public Map<String,Object> get(Authentication auth,@PathVariable UUID projectId){
        projects.require(user(auth),projectId,false);
        var space=db.queryForMap("SELECT id,project_id,name,created_at FROM ontology_data_space WHERE project_id=?",projectId);
        var bindings=db.queryForList("SELECT b.*,o.display_name FROM ontology_project_binding b JOIN ontology_catalog o ON o.id=b.ontology_id WHERE b.project_id=? ORDER BY o.display_name,b.ontology_id",projectId);
        return Map.of("dataSpace",space,"bindings",bindings);
    }
    private void requireReference(UUID project,UUID ontology){
        if(db.queryForObject("SELECT count(*) FROM ontology_project_reference WHERE project_id=? AND ontology_id=?",Integer.class,project,ontology)==0)throw new ResponseStatusException(NOT_FOUND,"Active ontology reference not found");
    }
    @GetMapping("/bindings/{ontologyId}/releases")
    public List<Map<String,Object>> releases(Authentication auth,@PathVariable UUID projectId,@PathVariable UUID ontologyId){
        projects.require(user(auth),projectId,false);requireReference(projectId,ontologyId);
        return db.queryForList("SELECT number,title,created_at FROM ontology_release WHERE ontology_id=? ORDER BY number DESC",ontologyId);
    }
    @GetMapping("/bindings/{ontologyId}/manifest")
    public Map<String,Object> manifest(Authentication auth,@PathVariable UUID projectId,@PathVariable UUID ontologyId){
        projects.require(user(auth),projectId,false);requireReference(projectId,ontologyId);
        var rows=db.queryForList("SELECT release_number FROM ontology_project_binding WHERE project_id=? AND ontology_id=? AND active",projectId,ontologyId);
        if(rows.isEmpty()||rows.get(0).get("release_number")==null)throw new ResponseStatusException(CONFLICT,"This binding has no published release");
        return ontologyReleases.release(ontologyId,((Number)rows.get(0).get("release_number")).intValue());
    }
    public record EnumMapping(UUID objectTypeId,String property,String fromValue,String toValue) {}
    public record Bind(int releaseNumber,long expectedRevision,List<EnumMapping> enumMappings) {public Bind{enumMappings=enumMappings==null?List.of():enumMappings;}}
    @PutMapping("/bindings/{ontologyId}") @Transactional
    public Map<String,Object> bind(Authentication auth,@PathVariable UUID projectId,@PathVariable UUID ontologyId,@RequestBody Bind input){
        // Serialize with project transfers and removal of project members.
        db.queryForList("SELECT id FROM ontology_project WHERE id=? FOR UPDATE",projectId);
        if(projects.require(user(auth),projectId,false)!=ProjectService.Role.OWNER)throw new ResponseStatusException(FORBIDDEN,"Only the project owner can manage runtime bindings");
        // Lock the reference so revoke/remove cannot race a version upgrade.
        if(db.queryForList("SELECT ontology_id FROM ontology_project_reference WHERE project_id=? AND ontology_id=? FOR UPDATE",projectId,ontologyId).isEmpty())throw new ResponseStatusException(NOT_FOUND,"Active ontology reference not found");
        if(input.releaseNumber()<1||input.expectedRevision()<1)throw new ResponseStatusException(BAD_REQUEST,"A published release and positive revision are required");
        if(db.queryForObject("SELECT count(*) FROM ontology_release WHERE ontology_id=? AND number=?",Integer.class,ontologyId,input.releaseNumber())==0)throw new ResponseStatusException(NOT_FOUND,"Ontology release not found");
        var binding=db.queryForMap("SELECT * FROM ontology_project_binding WHERE project_id=? AND ontology_id=? AND active",projectId,ontologyId);
        if(((Number)binding.get("revision")).longValue()!=input.expectedRevision()||binding.get("release_number")!=null&&((Number)binding.get("release_number")).intValue()>input.releaseNumber())throw new ResponseStatusException(CONFLICT,"Binding changed or release downgrade is not allowed");
        var plan=upgradePlan(projectId,ontologyId,input.releaseNumber(),input.enumMappings());
        if(!Boolean.TRUE.equals(plan.get("compatible")))throw new ResponseStatusException(CONFLICT,"Enum value mappings are required before upgrading");
        Integer previous=(Integer)binding.get("release_number");
        if(previous!=null&&previous<input.releaseNumber()){
            UUID space=(UUID)binding.get("data_space_id");
            var before=db.queryForList("SELECT id,object_type_id,type_version,release_number,revision,properties::text AS properties FROM ontology_object_instance WHERE data_space_id=? AND ontology_id=? ORDER BY id",space,ontologyId);
            var definitions=objectDefinitions(ontologyReleases.release(ontologyId,input.releaseNumber()));
            for(var item:before){
                UUID type=(UUID)item.get("object_type_id");JsonNode properties=parse(item.get("properties").toString());item.put("properties",properties);
                JsonNode converted=applyMappings(type,properties,input.enumMappings());
                db.update("UPDATE ontology_object_instance SET type_version=?,release_number=?,revision=revision+1,properties=?::jsonb WHERE id=? AND data_space_id=?",definitions.get(type).path("version").asInt(),input.releaseNumber(),converted.toString(),item.get("id"),space);
            }
            db.update("INSERT INTO ontology_binding_upgrade(id,project_id,ontology_id,from_release,to_release,executed_by,object_count,before_state) VALUES (?,?,?,?,?,?,?,?::jsonb)",UUID.randomUUID(),projectId,ontologyId,previous,input.releaseNumber(),user(auth),before.size(),json.valueToTree(before).toString());
        }
        int count=db.update("UPDATE ontology_project_binding SET release_number=?,revision=revision+1 WHERE project_id=? AND ontology_id=? AND active AND revision=? AND (release_number IS NULL OR release_number<=?)",input.releaseNumber(),projectId,ontologyId,input.expectedRevision(),input.releaseNumber());
        if(count==0)throw new ResponseStatusException(CONFLICT,"Binding changed or release downgrade is not allowed");
        return db.queryForMap("SELECT * FROM ontology_project_binding WHERE project_id=? AND ontology_id=?",projectId,ontologyId);
    }

    private Map<UUID,JsonNode> objectDefinitions(Map<String,Object> release){
        Map<UUID,JsonNode> result=new LinkedHashMap<>();
        for(var resource:json.valueToTree(release.get("manifest")).path("resources"))if(resource.path("kind").asText().equals("OBJECT_TYPE"))result.put(UUID.fromString(resource.path("resourceId").asText()),resource.path("definition"));
        return result;
    }
    private Map<String,Object> upgradePlan(UUID project,UUID ontology,int target,List<EnumMapping> mappings){
        requireReference(project,ontology);
        var binding=db.queryForMap("SELECT * FROM ontology_project_binding WHERE project_id=? AND ontology_id=? AND active",project,ontology);
        Integer previous=(Integer)binding.get("release_number");
        if(target<1||previous!=null&&target<previous)throw new ResponseStatusException(CONFLICT,"Binding changed or release downgrade is not allowed");
        var next=objectDefinitions(ontologyReleases.release(ontology,target));
        if(previous!=null&&target==previous&&!mappings.isEmpty())throw new ResponseStatusException(BAD_REQUEST,"Enum mappings require a later release");
        if(mappings.size()>200)throw new ResponseStatusException(BAD_REQUEST,"Too many enum mappings");
        Set<String> mappingKeys=new HashSet<>();
        for(var mapping:mappings){
            if(mapping==null||mapping.objectTypeId()==null||mapping.property()==null||mapping.fromValue()==null||mapping.toValue()==null||mapping.fromValue().length()>4000)throw new ResponseStatusException(BAD_REQUEST,"Invalid enum mapping");
            var definition=next.get(mapping.objectTypeId());boolean allowed=false;
            if(definition!=null)for(var field:definition.path("properties"))if(field.path("apiName").asText().equals(mapping.property()))for(var option:field.path("enumValues"))if(option.path("value").asText().equals(mapping.toValue()))allowed=true;
            if(!allowed||!mappingKeys.add(mapping.objectTypeId()+"/"+mapping.property()+"/"+mapping.fromValue()))throw new ResponseStatusException(BAD_REQUEST,"Invalid or duplicate enum mapping");
        }
        if(previous!=null){
            for(var entry:objectDefinitions(ontologyReleases.release(ontology,previous)).entrySet()){
                var proposed=next.get(entry.getKey());if(proposed==null)throw new ResponseStatusException(CONFLICT,"Upgrade cannot remove an existing object type");
                ObjectTypeCompatibility.validate(Arrays.asList(json.convertValue(entry.getValue().path("properties"),PropertyDefinition[].class)),Arrays.asList(json.convertValue(proposed.path("properties"),PropertyDefinition[].class)));
            }
        }
        int count=db.queryForObject("SELECT count(*) FROM ontology_object_instance WHERE data_space_id=? AND ontology_id=?",Integer.class,binding.get("data_space_id"),ontology);
        if(count>10000)throw new ResponseStatusException(CONFLICT,"Upgrade exceeds 10000 objects; a batch migration is required");
        Map<String,Map<String,Object>> issues=new LinkedHashMap<>();
        db.query("SELECT object_type_id,properties::text FROM ontology_object_instance WHERE data_space_id=? AND ontology_id=?",(org.springframework.jdbc.core.RowCallbackHandler)rs->{
            UUID type=rs.getObject(1,UUID.class);var definition=next.get(type);if(definition==null)throw new ResponseStatusException(CONFLICT,"Upgrade cannot remove an existing object type");
            JsonNode values=applyMappings(type,parse(rs.getString(2)),mappings);ObjectInstanceController.validate(definition,values,false);
            for(var field:definition.path("properties")){
                String property=field.path("apiName").asText();var value=values.get(property);var options=field.path("enumValues");
                if(value==null||value.isNull()||options.isEmpty())continue;
                boolean allowed=false;for(var option:options)if(option.path("value").asText().equals(value.asText()))allowed=true;
                if(!allowed){String key=type+"/"+property+"/"+value.asText();var issue=issues.computeIfAbsent(key,k->{Map<String,Object> row=new LinkedHashMap<>();row.put("objectTypeId",type);row.put("property",property);row.put("propertyLabel",field.path("displayName").asText());row.put("fromValue",value.asText());row.put("count",0);row.put("options",options);return row;});issue.put("count",((Integer)issue.get("count"))+1);}
            }
        },binding.get("data_space_id"),ontology);
        return Map.of("fromRelease",previous==null?0:previous,"toRelease",target,"objectCount",count,"expectedRevision",binding.get("revision"),"compatible",issues.isEmpty(),"enumIssues",new ArrayList<>(issues.values()));
    }
    private JsonNode parse(String input){try{return json.readTree(input);}catch(java.io.IOException e){throw new IllegalStateException(e);}}
    private JsonNode applyMappings(UUID type,JsonNode input,List<EnumMapping> mappings){
        var result=input.deepCopy();for(var mapping:mappings)if(type.equals(mapping.objectTypeId())&&input.hasNonNull(mapping.property())&&input.get(mapping.property()).isTextual()&&input.get(mapping.property()).asText().equals(mapping.fromValue()))((com.fasterxml.jackson.databind.node.ObjectNode)result).put(mapping.property(),mapping.toValue());return result;
    }

    @GetMapping("/bindings/{ontologyId}/upgrade-preview")
    public Map<String,Object> preview(Authentication auth,@PathVariable UUID projectId,@PathVariable UUID ontologyId,@RequestParam int releaseNumber){
        if(projects.require(user(auth),projectId,false)!=ProjectService.Role.OWNER)throw new ResponseStatusException(FORBIDDEN,"Only the project owner can manage runtime bindings");
        return upgradePlan(projectId,ontologyId,releaseNumber,List.of());
    }
    @PostMapping("/bindings/{ontologyId}/upgrade-preview")
    public Map<String,Object> previewMappings(Authentication auth,@PathVariable UUID projectId,@PathVariable UUID ontologyId,@RequestBody Bind input){
        if(projects.require(user(auth),projectId,false)!=ProjectService.Role.OWNER)throw new ResponseStatusException(FORBIDDEN,"Only the project owner can manage runtime bindings");
        return upgradePlan(projectId,ontologyId,input.releaseNumber(),input.enumMappings());
    }
    @GetMapping("/bindings/{ontologyId}/upgrades")
    public List<Map<String,Object>> upgrades(Authentication auth,@PathVariable UUID projectId,@PathVariable UUID ontologyId){
        projects.require(user(auth),projectId,false);requireReference(projectId,ontologyId);
        return db.queryForList("SELECT id,from_release,to_release,executed_at,object_count FROM ontology_binding_upgrade WHERE project_id=? AND ontology_id=? ORDER BY executed_at DESC",projectId,ontologyId);
    }
}
