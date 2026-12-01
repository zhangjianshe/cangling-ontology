package cn.cangling.ontology.storage;

import cn.cangling.ontology.core.*;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.function.Supplier;
import java.sql.*;
import java.util.*;
import static cn.cangling.ontology.core.MetadataException.Kind.*;

public final class JdbcMetadataRepository implements MetadataRepository {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final TransactionTemplate transactions;
    public JdbcMetadataRepository(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc; this.json = json;
        this.transactions = new TransactionTemplate(new DataSourceTransactionManager(Objects.requireNonNull(jdbc.getDataSource())));
    }
    private static final String CURRENT_TYPES = """
            SELECT t.id, t.ontology_id, t.api_name, t.created_at, v.display_name, v.description, v.properties
            FROM ontology_object_type t JOIN LATERAL (
                SELECT * FROM ontology_object_type_version WHERE object_type_id=t.id
                ORDER BY (status = 'PUBLISHED') DESC, version DESC LIMIT 1
            ) v ON true
            """;
    private final RowMapper<OntologyDefinition> ontologyMapper = (rs, row) -> new OntologyDefinition(
            rs.getObject("id", UUID.class), rs.getString("api_name"), rs.getString("display_name"),
            rs.getTimestamp("created_at").toInstant());

    public Optional<OntologyDefinition> findOntology(UUID id) {
        return jdbc.query("SELECT * FROM ontology_catalog WHERE id = ?", ontologyMapper, id).stream().findFirst();
    }
    public ObjectTypeDefinition createObjectType(UUID ontologyId, String apiName, String displayName,
            String description, List<PropertyDefinition> properties) {
        try {
            return transactions.execute(status -> {
                UUID id = UUID.randomUUID();
                jdbc.update("""
                        INSERT INTO ontology_object_type(id, ontology_id, api_name, display_name, description, properties)
                        VALUES (?, ?, ?, ?, ?, ?::jsonb)
                        """, id, ontologyId, apiName, displayName, description, encode(properties));
                jdbc.update("""
                        INSERT INTO ontology_object_type_version(object_type_id, version, status, display_name, description, properties)
                        VALUES (?, 1, 'DRAFT', ?, ?, ?::jsonb)
                        """, id, displayName, description, encode(properties));
                return findObjectType(ontologyId, id).orElseThrow();
            });
        } catch (DuplicateKeyException ex) { throw new MetadataException(CONFLICT, "Object type apiName already exists in this ontology"); }
    }
    public Optional<ObjectTypeDefinition> findObjectType(UUID ontologyId, UUID id) {
        return jdbc.query(CURRENT_TYPES + " WHERE t.ontology_id = ? AND t.id = ?",
                this::objectType, ontologyId, id).stream().findFirst();
    }
    public List<ObjectTypeDefinition> listObjectTypes(UUID ontologyId, int limit, int offset) {
        return jdbc.query(CURRENT_TYPES + " WHERE t.ontology_id = ? ORDER BY t.api_name, t.id LIMIT ? OFFSET ?",
                this::objectType, ontologyId, limit, offset);
    }
    public Optional<ObjectTypeVersion> findVersion(UUID ontologyId, UUID id, int version) {
        return jdbc.query("""
                SELECT v.* FROM ontology_object_type_version v JOIN ontology_object_type t ON t.id=v.object_type_id
                WHERE t.ontology_id=? AND t.id=? AND v.version=?
                """, this::version, ontologyId, id, version).stream().findFirst();
    }
    public Optional<ObjectTypeVersion> findLatestPublishedVersion(UUID ontologyId, UUID id) {
        return jdbc.query("""
                SELECT v.* FROM ontology_object_type_version v JOIN ontology_object_type t ON t.id=v.object_type_id
                WHERE t.ontology_id=? AND t.id=? AND v.status='PUBLISHED' ORDER BY v.version DESC LIMIT 1
                """, this::version, ontologyId, id).stream().findFirst();
    }
    public List<ObjectTypeVersion> listVersions(UUID ontologyId, UUID id, int limit, int offset) {
        return jdbc.query("""
                SELECT v.* FROM ontology_object_type_version v JOIN ontology_object_type t ON t.id=v.object_type_id
                WHERE t.ontology_id=? AND t.id=? ORDER BY v.version DESC LIMIT ? OFFSET ?
                """, this::version, ontologyId, id, limit, offset);
    }
    public ObjectTypeVersion createDraft(UUID ontologyId, UUID id, int expectedPublishedVersion) {
        return locked(ontologyId, id, () -> {
            var published = findLatestPublishedVersion(ontologyId, id).orElseThrow(() -> conflict("Publish the initial draft first"));
            if (published.version() != expectedPublishedVersion) throw conflict("Published version has changed");
            if (jdbc.queryForObject("SELECT count(*) FROM ontology_object_type_version WHERE object_type_id=? AND status='DRAFT'", Integer.class, id) > 0)
                throw conflict("A draft already exists");
            int next = published.version() + 1;
            jdbc.update("""
                    INSERT INTO ontology_object_type_version(object_type_id, version, status, display_name, description, properties)
                    VALUES (?, ?, 'DRAFT', ?, ?, ?::jsonb)
                    """, id, next, published.displayName(), published.description(), encode(published.properties()));
            return findVersion(ontologyId, id, next).orElseThrow();
        });
    }
    public ObjectTypeVersion updateDraft(UUID ontologyId, UUID id, int version, long expectedRevision,
            String displayName, String description, List<PropertyDefinition> properties) {
        return locked(ontologyId, id, () -> {
            requireDraft(ontologyId, id, version, expectedRevision);
            jdbc.update("""
                    UPDATE ontology_object_type_version SET display_name=?, description=?, properties=?::jsonb, revision=revision+1
                    WHERE object_type_id=? AND version=?
                    """, displayName, description, encode(properties), id, version);
            return findVersion(ontologyId, id, version).orElseThrow();
        });
    }
    public ObjectTypeVersion publish(UUID ontologyId, UUID id, int version, long expectedRevision, int expectedPreviousPublishedVersion) {
        return locked(ontologyId, id, () -> {
            requireDraft(ontologyId, id, version, expectedRevision);
            int previous = findLatestPublishedVersion(ontologyId, id).map(ObjectTypeVersion::version).orElse(0);
            if (previous != expectedPreviousPublishedVersion) throw conflict("Published version has changed; validate again");
            jdbc.update("""
                    UPDATE ontology_object_type_version SET status='PUBLISHED', published_at=CURRENT_TIMESTAMP, revision=revision+1
                    WHERE object_type_id=? AND version=?
                    """, id, version);
            return findVersion(ontologyId, id, version).orElseThrow();
        });
    }
    private <T> T locked(UUID ontologyId, UUID id, Supplier<T> work) {
        return transactions.execute(status -> {
            if (jdbc.query("SELECT id FROM ontology_object_type WHERE ontology_id=? AND id=? FOR UPDATE",
                    (rs, row) -> rs.getObject(1, UUID.class), ontologyId, id).isEmpty())
                throw new MetadataException(NOT_FOUND, "Object type not found");
            return work.get();
        });
    }
    private void requireDraft(UUID ontologyId, UUID id, int version, long expectedRevision) {
        var current = findVersion(ontologyId, id, version)
                .orElseThrow(() -> new MetadataException(NOT_FOUND, "Object type version not found"));
        if (current.status() != VersionStatus.DRAFT || current.revision() != expectedRevision)
            throw conflict("Draft state or revision has changed");
    }
    private MetadataException conflict(String message) { return new MetadataException(CONFLICT, message); }
    private String encode(List<PropertyDefinition> properties) {
        try { return json.writeValueAsString(properties); }
        catch (Exception ex) { throw new IllegalStateException("Cannot encode property definitions", ex); }
    }
    private ObjectTypeVersion version(ResultSet rs, int row) throws SQLException {
        var publishedAt = rs.getTimestamp("published_at");
        return new ObjectTypeVersion(rs.getObject("object_type_id", UUID.class), rs.getInt("version"),
                VersionStatus.valueOf(rs.getString("status")), rs.getLong("revision"), rs.getString("display_name"),
                rs.getString("description"), properties(rs), rs.getTimestamp("created_at").toInstant(),
                publishedAt == null ? null : publishedAt.toInstant());
    }
    private List<PropertyDefinition> properties(ResultSet rs) throws SQLException {
        try { return json.readValue(rs.getString("properties"), new TypeReference<List<PropertyDefinition>>() {}); }
        catch (Exception ex) { throw new SQLException("Cannot decode stored property definitions", ex); }
    }
    private static final String CURRENT_LINKS="""
        SELECT t.id,t.ontology_id,t.api_name,t.created_at,v.display_name,v.description,v.source_object_type_id,
        v.source_version,v.target_object_type_id,v.target_version,v.cardinality,v.version,v.status,v.revision
        FROM ontology_link_type t JOIN LATERAL (
          SELECT * FROM ontology_link_type_version WHERE link_type_id=t.id
          ORDER BY (status='PUBLISHED') DESC,version DESC LIMIT 1
        ) v ON true
        """;
    public LinkTypeDefinition createLinkType(UUID ontologyId,String apiName,String displayName,String description,
            UUID sourceId,int sourceVersion,UUID targetId,int targetVersion,LinkCardinality cardinality){
        return createLink(ontologyId,apiName,displayName,description,sourceId,sourceVersion,targetId,targetVersion,cardinality,true);
    }
    public LinkTypeDefinition createLinkTypeDraft(UUID ontologyId,String apiName,String displayName,String description,
            UUID sourceId,int sourceVersion,UUID targetId,int targetVersion,LinkCardinality cardinality){
        return createLink(ontologyId,apiName,displayName,description,sourceId,sourceVersion,targetId,targetVersion,cardinality,false);
    }
    private LinkTypeDefinition createLink(UUID ontologyId,String apiName,String displayName,String description,
            UUID sourceId,int sourceVersion,UUID targetId,int targetVersion,LinkCardinality cardinality,boolean published){
        try{return transactions.execute(status->{
            UUID id=UUID.randomUUID();
            jdbc.update("""
                INSERT INTO ontology_link_type(id,ontology_id,api_name,display_name,description,source_object_type_id,
                  source_version,target_object_type_id,target_version,cardinality) VALUES (?,?,?,?,?,?,?,?,?,?)
                """,id,ontologyId,apiName,displayName,description,sourceId,sourceVersion,targetId,targetVersion,cardinality.name());
            jdbc.update("""
                INSERT INTO ontology_link_type_version(ontology_id,link_type_id,version,status,display_name,description,
                  source_object_type_id,source_version,target_object_type_id,target_version,cardinality,published_at)
                VALUES (?,?,1,?,?,?,?,?,?,?,?,CASE WHEN ? THEN CURRENT_TIMESTAMP ELSE NULL END)
                """,ontologyId,id,published?"PUBLISHED":"DRAFT",displayName,description,sourceId,sourceVersion,targetId,targetVersion,cardinality.name(),published);
            return findLinkType(ontologyId,id).orElseThrow();
        });}catch(DuplicateKeyException ex){throw conflict("Link type apiName already exists in this ontology");}
    }
    public Optional<LinkTypeDefinition> findLinkType(UUID ontologyId,UUID id){return jdbc.query(CURRENT_LINKS+" WHERE t.ontology_id=? AND t.id=?",this::linkType,ontologyId,id).stream().findFirst();}
    public List<LinkTypeDefinition> listLinkTypes(UUID ontologyId,int limit,int offset){return jdbc.query(CURRENT_LINKS+" WHERE t.ontology_id=? ORDER BY t.api_name,t.id LIMIT ? OFFSET ?",this::linkType,ontologyId,limit,offset);}
    public Optional<LinkTypeVersion> findLinkVersion(UUID ontologyId,UUID id,int version){return jdbc.query("SELECT * FROM ontology_link_type_version WHERE ontology_id=? AND link_type_id=? AND version=?",this::linkVersion,ontologyId,id,version).stream().findFirst();}
    public Optional<LinkTypeVersion> findLatestPublishedLinkVersion(UUID ontologyId,UUID id){return jdbc.query("SELECT * FROM ontology_link_type_version WHERE ontology_id=? AND link_type_id=? AND status='PUBLISHED' ORDER BY version DESC LIMIT 1",this::linkVersion,ontologyId,id).stream().findFirst();}
    public List<LinkTypeVersion> listLinkVersions(UUID ontologyId,UUID id,int limit,int offset){return jdbc.query("SELECT * FROM ontology_link_type_version WHERE ontology_id=? AND link_type_id=? ORDER BY version DESC LIMIT ? OFFSET ?",this::linkVersion,ontologyId,id,limit,offset);}
    private <T> T lockedLink(UUID ontologyId,UUID id,Supplier<T> work){return transactions.execute(status->{
        if(jdbc.queryForList("SELECT id FROM ontology_link_type WHERE ontology_id=? AND id=? FOR UPDATE",ontologyId,id).isEmpty())throw new MetadataException(NOT_FOUND,"Link type not found");return work.get();
    });}
    private LinkTypeVersion requireLinkDraft(UUID ontology,UUID id,int version,long revision){
        var current=findLinkVersion(ontology,id,version).orElseThrow(()->new MetadataException(NOT_FOUND,"Link version not found"));
        if(current.status()!=VersionStatus.DRAFT||current.revision()!=revision)throw conflict("Draft state or revision has changed");return current;
    }
    public LinkTypeVersion createLinkDraft(UUID ontology,UUID id,int expectedPublishedVersion){return lockedLink(ontology,id,()->{
        var previous=findLatestPublishedLinkVersion(ontology,id).orElseThrow(()->conflict("Publish the initial draft first"));
        if(previous.version()!=expectedPublishedVersion)throw conflict("Published version has changed");
        if(jdbc.queryForObject("SELECT count(*) FROM ontology_link_type_version WHERE link_type_id=? AND status='DRAFT'",Integer.class,id)>0)throw conflict("A draft already exists");
        jdbc.update("""
            INSERT INTO ontology_link_type_version(ontology_id,link_type_id,version,status,display_name,description,source_object_type_id,source_version,target_object_type_id,target_version,cardinality)
            VALUES (?,?,?,'DRAFT',?,?,?,?,?,?,?)
            """,ontology,id,previous.version()+1,previous.displayName(),previous.description(),previous.sourceObjectTypeId(),previous.sourceVersion(),previous.targetObjectTypeId(),previous.targetVersion(),previous.cardinality().name());
        return findLinkVersion(ontology,id,previous.version()+1).orElseThrow();
    });}
    public LinkTypeVersion updateLinkDraft(UUID ontology,UUID id,int version,long revision,String name,String description,
            UUID source,int sourceVersion,UUID target,int targetVersion,LinkCardinality cardinality){return lockedLink(ontology,id,()->{
        requireLinkDraft(ontology,id,version,revision);
        jdbc.update("""
            UPDATE ontology_link_type_version SET display_name=?,description=?,source_object_type_id=?,source_version=?,
              target_object_type_id=?,target_version=?,cardinality=?,revision=revision+1 WHERE link_type_id=? AND version=?
            """,name,description,source,sourceVersion,target,targetVersion,cardinality.name(),id,version);
        return findLinkVersion(ontology,id,version).orElseThrow();
    });}
    public LinkTypeVersion publishLinkVersion(UUID ontology,UUID id,int version,long revision,int expectedPreviousPublishedVersion){return lockedLink(ontology,id,()->{
        requireLinkDraft(ontology,id,version,revision);
        if(findLatestPublishedLinkVersion(ontology,id).map(LinkTypeVersion::version).orElse(0)!=expectedPreviousPublishedVersion)throw conflict("Published version has changed; validate again");
        jdbc.update("UPDATE ontology_link_type_version SET status='PUBLISHED',published_at=CURRENT_TIMESTAMP,revision=revision+1 WHERE link_type_id=? AND version=?",id,version);
        return findLinkVersion(ontology,id,version).orElseThrow();
    });}
    private LinkTypeVersion linkVersion(ResultSet rs,int row) throws SQLException {
        var published=rs.getTimestamp("published_at");
        return new LinkTypeVersion(rs.getObject("link_type_id",UUID.class),rs.getInt("version"),VersionStatus.valueOf(rs.getString("status")),rs.getLong("revision"),rs.getString("display_name"),rs.getString("description"),rs.getObject("source_object_type_id",UUID.class),rs.getInt("source_version"),rs.getObject("target_object_type_id",UUID.class),rs.getInt("target_version"),LinkCardinality.valueOf(rs.getString("cardinality")),rs.getTimestamp("created_at").toInstant(),published==null?null:published.toInstant());
    }
    private LinkTypeDefinition linkType(ResultSet rs,int row) throws SQLException {
        return new LinkTypeDefinition(rs.getObject("id",UUID.class),rs.getObject("ontology_id",UUID.class),rs.getString("api_name"),rs.getString("display_name"),rs.getString("description"),rs.getObject("source_object_type_id",UUID.class),rs.getInt("source_version"),rs.getObject("target_object_type_id",UUID.class),rs.getInt("target_version"),LinkCardinality.valueOf(rs.getString("cardinality")),rs.getTimestamp("created_at").toInstant(),rs.getInt("version"),VersionStatus.valueOf(rs.getString("status")),rs.getLong("revision"));
    }
    private ObjectTypeDefinition objectType(ResultSet rs, int row) throws SQLException {
        return new ObjectTypeDefinition(rs.getObject("id", UUID.class), rs.getObject("ontology_id", UUID.class),
                rs.getString("api_name"), rs.getString("display_name"), rs.getString("description"), properties(rs),
                rs.getTimestamp("created_at").toInstant());
    }
}
