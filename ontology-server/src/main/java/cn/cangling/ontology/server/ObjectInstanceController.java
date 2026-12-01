package cn.cangling.ontology.server;

import com.fasterxml.jackson.databind.*;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;
import java.time.*;
import static org.springframework.http.HttpStatus.*;

/** Runtime access is scoped by project data space and its pinned release. */
@RestController @Profile("postgres")
@RequestMapping("/api/v1/projects/{projectId}/runtime/bindings/{ontologyId}/object-types/{typeId}/objects")
public class ObjectInstanceController {
    private final JdbcTemplate db;private final ProjectService projects;private final ObjectMapper json;
    public ObjectInstanceController(JdbcTemplate db,ProjectService projects,ObjectMapper json){this.db=db;this.projects=projects;this.json=json;}
    public record Create(String objectKey,JsonNode properties,long expectedBindingRevision) {}
    private record Scope(UUID space,int release,long revision,JsonNode definition) {}
    private JsonNode parse(String input){try{return json.readTree(input);}catch(java.io.IOException e){throw new IllegalStateException(e);}}
    private Scope scope(Authentication auth,UUID project,UUID ontology,UUID type,boolean write){
        if(write)db.queryForList("SELECT id FROM ontology_project WHERE id=? FOR UPDATE",project);
        projects.require(UUID.fromString(auth.getName()),project,write);
        if(db.queryForList("SELECT ontology_id FROM ontology_project_reference WHERE project_id=? AND ontology_id=?"+(write?" FOR UPDATE":""),project,ontology).isEmpty())throw new ResponseStatusException(NOT_FOUND,"Active ontology reference not found");
        var rows=db.queryForList("SELECT b.*,r.manifest::text AS manifest_json FROM ontology_project_binding b LEFT JOIN ontology_release r ON r.ontology_id=b.ontology_id AND r.number=b.release_number WHERE b.project_id=? AND b.ontology_id=? AND b.active",project,ontology);
        if(rows.isEmpty()||rows.get(0).get("release_number")==null)throw new ResponseStatusException(CONFLICT,"This binding has no published release");
        var binding=rows.get(0);JsonNode definition=null;
        for(var resource:parse(binding.get("manifest_json").toString()).path("resources"))if(resource.path("kind").asText().equals("OBJECT_TYPE")&&resource.path("resourceId").asText().equals(type.toString()))definition=resource.path("definition");
        if(definition==null)throw new ResponseStatusException(NOT_FOUND,"Object type is not in the bound release");
        return new Scope((UUID)binding.get("data_space_id"),((Number)binding.get("release_number")).intValue(),((Number)binding.get("revision")).longValue(),definition);
    }
    private Map<String,Object> decode(Map<String,Object> row){var result=new LinkedHashMap<>(row);result.put("properties",parse(row.get("properties").toString()));return result;}
    private record Query(String where,List<Object> args) {}
    private Query query(Scope scope,UUID ontology,UUID type,String key,String property,String value){
        String where=" FROM ontology_object_instance WHERE data_space_id=? AND ontology_id=? AND object_type_id=?";
        List<Object> args=new ArrayList<>(List.of(scope.space(),ontology,type));
        if(key!=null){where+=" AND object_key=?";args.add(key);}
        if(property!=null||value!=null){
            if(property==null||value==null||value.length()>4000)throw new ResponseStatusException(BAD_REQUEST,"Property and value are required together");
            property(scope,property);where+=" AND properties ->> ? = ?";args.add(property);args.add(value);
        }
        return new Query(where,args);
    }
    private JsonNode property(Scope scope,String name){
        for(var field:scope.definition().path("properties"))if(field.path("apiName").asText().equals(name))return field;
        throw new ResponseStatusException(BAD_REQUEST,"Unknown filter or sort property");
    }
    private List<Map<String,Object>> rows(Scope scope,Query query,int limit,int offset,String sortField,String sortDir){
        if(!Set.of("asc","desc").contains(sortDir))throw new ResponseStatusException(BAD_REQUEST,"Invalid sort direction");
        List<Object> args=new ArrayList<>(query.args());String order;
        if(Set.of("object_key","revision","created_at").contains(sortField))order=sortField;
        else if(sortField.startsWith("properties.")){
            String key=sortField.substring(11),type=property(scope,key).path("type").asText();
            String cast=switch(type){case "INTEGER","LONG","DECIMAL"->"numeric";case "BOOLEAN"->"boolean";case "DATE"->"date";case "TIMESTAMP"->"timestamptz";default->null;};
            order=cast==null?"properties ->> ?":"(properties ->> ?)::"+cast;args.add(key);
        }else throw new ResponseStatusException(BAD_REQUEST,"Invalid sort field");
        args.add(limit);args.add(offset);
        return db.queryForList("SELECT *"+query.where()+" ORDER BY "+order+" "+sortDir+" NULLS LAST,id ASC LIMIT ? OFFSET ?",args.toArray()).stream().map(this::decode).toList();
    }
    @GetMapping public List<Map<String,Object>> list(Authentication auth,@PathVariable UUID projectId,@PathVariable UUID ontologyId,@PathVariable UUID typeId,@RequestParam(defaultValue="50") int limit,@RequestParam(defaultValue="0") int offset,@RequestParam(required=false) String objectKey,@RequestParam(required=false) String property,@RequestParam(required=false) String value,@RequestParam(defaultValue="created_at") String sortField,@RequestParam(defaultValue="asc") String sortDir){
        ProjectService.page(limit,offset);var scope=scope(auth,projectId,ontologyId,typeId,false);return rows(scope,query(scope,ontologyId,typeId,objectKey,property,value),limit,offset,sortField,sortDir);
    }
    @GetMapping("/page") @Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Map<String,Object> page(Authentication auth,@PathVariable UUID projectId,@PathVariable UUID ontologyId,@PathVariable UUID typeId,@RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="20") int size,@RequestParam(required=false) String objectKey,@RequestParam(required=false) String property,@RequestParam(required=false) String value,@RequestParam(defaultValue="created_at") String sortField,@RequestParam(defaultValue="asc") String sortDir){
        if(page<1||(long)(page-1)*size>Integer.MAX_VALUE)throw new ResponseStatusException(BAD_REQUEST,"Invalid page");ProjectService.page(size,0);
        var scope=scope(auth,projectId,ontologyId,typeId,false);var query=query(scope,ontologyId,typeId,objectKey,property,value);
        long total=db.queryForObject("SELECT count(*)"+query.where(),Long.class,query.args().toArray());
        return Map.of("last_page",Math.max(1,(total+size-1)/size),"last_row",total,"data",rows(scope,query,size,(page-1)*size,sortField,sortDir));
    }
    @GetMapping("/{id}") public Map<String,Object> get(Authentication auth,@PathVariable UUID projectId,@PathVariable UUID ontologyId,@PathVariable UUID typeId,@PathVariable UUID id){
        var scope=scope(auth,projectId,ontologyId,typeId,false);return find(scope.space(),ontologyId,typeId,id);
    }
    private Map<String,Object> find(UUID space,UUID ontology,UUID type,UUID id){return db.queryForList("SELECT * FROM ontology_object_instance WHERE data_space_id=? AND ontology_id=? AND object_type_id=? AND id=?",space,ontology,type,id).stream().findFirst().map(this::decode).orElseThrow(()->new ResponseStatusException(NOT_FOUND,"Object instance not found"));}
    @PostMapping @ResponseStatus(CREATED) @Transactional
    public Map<String,Object> create(Authentication auth,@PathVariable UUID projectId,@PathVariable UUID ontologyId,@PathVariable UUID typeId,@RequestBody Create input){
        var scope=scope(auth,projectId,ontologyId,typeId,true);
        if(input.expectedBindingRevision()!=scope.revision())throw new ResponseStatusException(CONFLICT,"Binding changed; reload before creating objects");
        if(input.objectKey()==null||input.objectKey().isBlank()||input.objectKey().length()>128)throw new ResponseStatusException(BAD_REQUEST,"Object key is required (max 128)");
        JsonNode properties=withDefaults(scope.definition(),input.properties());validate(scope.definition(),properties);UUID id=UUID.randomUUID();
        int count=db.update("INSERT INTO ontology_object_instance(id,data_space_id,ontology_id,object_type_id,type_version,release_number,object_key,properties,created_by) VALUES (?,?,?,?,?,?,?,?::jsonb,?) ON CONFLICT(data_space_id,ontology_id,object_type_id,object_key) DO NOTHING",id,scope.space(),ontologyId,typeId,scope.definition().path("version").asInt(),scope.release(),input.objectKey().trim(),properties.toString(),UUID.fromString(auth.getName()));
        if(count==0)throw new ResponseStatusException(CONFLICT,"Object key already exists in this data space");
        return find(scope.space(),ontologyId,typeId,id);
    }
    public record Update(JsonNode properties,long expectedRevision,long expectedBindingRevision) {}
    @PutMapping("/{id}") @Transactional
    public Map<String,Object> update(Authentication auth,@PathVariable UUID projectId,@PathVariable UUID ontologyId,@PathVariable UUID typeId,@PathVariable UUID id,@RequestBody Update input){
        var scope=scope(auth,projectId,ontologyId,typeId,true);
        if(input.expectedBindingRevision()!=scope.revision())throw new ResponseStatusException(CONFLICT,"Binding changed; reload before creating objects");
        var current=find(scope.space(),ontologyId,typeId,id);
        if(input.expectedRevision()<1||((Number)current.get("revision")).longValue()!=input.expectedRevision())throw new ResponseStatusException(CONFLICT,"Object changed; reload before saving");
        validate(scope.definition(),input.properties());
        int count=db.update("UPDATE ontology_object_instance SET properties=?::jsonb,revision=revision+1 WHERE id=? AND data_space_id=? AND ontology_id=? AND object_type_id=? AND revision=?",input.properties().toString(),id,scope.space(),ontologyId,typeId,input.expectedRevision());
        if(count==0)throw new ResponseStatusException(CONFLICT,"Object changed; reload before saving");
        return find(scope.space(),ontologyId,typeId,id);
    }
    private JsonNode withDefaults(JsonNode definition,JsonNode input){
        if(input==null||!input.isObject())return input;
        var result=(com.fasterxml.jackson.databind.node.ObjectNode)input.deepCopy();
        for(var field:definition.path("properties"))if(!result.has(field.path("apiName").asText())&&field.hasNonNull("defaultValue")){
            var property=json.convertValue(field,cn.cangling.ontology.core.PropertyDefinition.class);
            result.set(property.apiName(),json.valueToTree(cn.cangling.ontology.core.PropertyDefaults.value(property)));
        }
        return result;
    }
    static void validate(JsonNode definition,JsonNode values){validate(definition,values,true);}
    static void validate(JsonNode definition,JsonNode values,boolean checkEnums){
        if(values==null||!values.isObject()||values.toString().length()>100_000)throw new ResponseStatusException(BAD_REQUEST,"Object properties must be an object (max 100 KB)");
        Set<String> names=new HashSet<>();
        for(var property:definition.path("properties")){
            String key=property.path("apiName").asText(),type=property.path("type").asText();names.add(key);JsonNode value=values.get(key);
            if(value==null||value.isNull()){if(property.path("required").asBoolean())throw new ResponseStatusException(BAD_REQUEST,"Required property: "+key);continue;}
            boolean valid=switch(type){
                case "STRING" -> value.isTextual()&&value.textValue().length()<=(property.path("maxLength").isIntegralNumber()?property.path("maxLength").asInt():4000);
                case "ATTACHMENT" -> validAttachment(value);
                case "TEXT" -> value.isTextual();
                case "BOOLEAN" -> value.isBoolean();
                case "INTEGER" -> value.isIntegralNumber()&&value.canConvertToInt();
                case "LONG" -> value.isIntegralNumber()&&value.canConvertToLong();
                case "DECIMAL" -> value.isNumber()&&Double.isFinite(value.doubleValue());
                case "DATE","TIMESTAMP" -> validDate(value,type);
                default -> false;
            };
            if(!valid)throw new ResponseStatusException(BAD_REQUEST,"Invalid property "+key+"; expected "+type);
            var range=property.path("numericRange");
            if(!range.isMissingNode()&&!range.isNull()&&value.isNumber()){
                var number=value.decimalValue();
                for(String side:List.of("minimum","maximum")){
                    var bound=range.path(side);if(bound.isNull()||bound.isMissingNode())continue;
                    int comparison=number.compareTo(new java.math.BigDecimal(bound.asText()));boolean inclusive=range.path(side+"Inclusive").asBoolean(true);
                    if(side.equals("minimum")?(comparison<0||comparison==0&&!inclusive):(comparison>0||comparison==0&&!inclusive))throw new ResponseStatusException(BAD_REQUEST,"Value outside numeric range: "+key);
                }
            }
            if(checkEnums&&property.path("enumValues").isArray()&&!property.path("enumValues").isEmpty()){
                boolean allowed=false;for(var option:property.path("enumValues"))if(option.path("value").asText().equals(value.asText()))allowed=true;
                if(!allowed)throw new ResponseStatusException(BAD_REQUEST,"Invalid enum value for property: "+key);
            }
        }
        values.fieldNames().forEachRemaining(key->{if(!names.contains(key))throw new ResponseStatusException(BAD_REQUEST,"Unknown property: "+key);});
    }
    private static boolean validAttachment(JsonNode value){
        if(!value.isTextual()||value.textValue().length()>4000)return false;
        try{var uri=new java.net.URI(value.textValue());return ("https".equalsIgnoreCase(uri.getScheme())||"http".equalsIgnoreCase(uri.getScheme()))&&uri.getHost()!=null&&uri.getRawUserInfo()==null;}catch(java.net.URISyntaxException e){return false;}
    }
    private static boolean validDate(JsonNode value,String type){
        if(!value.isTextual())return false;
        try{if(type.equals("DATE"))LocalDate.parse(value.textValue());else OffsetDateTime.parse(value.textValue());return true;}catch(java.time.format.DateTimeParseException e){return false;}
    }
}
