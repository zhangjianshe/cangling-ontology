package cn.cangling.ontology.server;

import cn.cangling.ontology.core.*;
import cn.cangling.ontology.storage.JdbcMetadataRepository;
import com.fasterxml.jackson.databind.*;
import org.junit.jupiter.api.*;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.dao.DataIntegrityViolationException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@ActiveProfiles("postgres")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class MetadataPostgresTest {
    @Container static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");
    @DynamicPropertySource static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", postgres::getJdbcUrl);
        properties.add("spring.datasource.username", postgres::getUsername);
        properties.add("spring.datasource.password", postgres::getPassword);
    }
    @Autowired TestRestTemplate http;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    private static final String ROOT = "/api/v1/ontologies";

    private String ontology() {
        var response = http.postForEntity(ROOT, Map.of("apiName", "o_" + UUID.randomUUID().toString().replace("-", ""),
                "displayName", "地灾防治"), JsonNode.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        return response.getBody().get("id").asText();
    }
    private Map<String, Object> definition(String name) {
        return Map.of("apiName", name, "displayName", "隐患点", "description", "地质灾害隐患点",
                "properties", List.of(Map.of("apiName", "risk", "displayName", "风险", "type", "STRING", "required", true)));
    }
    private String types(String ontologyId) { return ROOT + "/" + ontologyId + "/object-types"; }

    @Test void migrationsAndRoundTripArePersistentAndScoped() {
        String ontology = ontology(), url = types(ontology);
        var created = http.postForEntity(url, definition("hazard"), ObjectTypeDefinition.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        var body = created.getBody();
        assertThat(body.properties()).containsExactly(new PropertyDefinition("risk", "风险", PropertyType.STRING, true));
        assertThat(body.createdAt()).isNotNull();
        assertThat(http.getForObject(created.getHeaders().getLocation(), ObjectTypeDefinition.class)).isEqualTo(body);
        // A fresh adapter reads the committed row, not a service cache.
        var fresh = new JdbcMetadataRepository(new JdbcTemplate(jdbc.getDataSource()), json);
        assertThat(fresh.findObjectType(UUID.fromString(ontology), body.id())).contains(body);
        assertThat(http.getForObject(url, ObjectTypeDefinition[].class)).containsExactly(body);
        assertThat(http.getForEntity(types(ontology()) + "/" + body.id(), String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM flyway_schema_history WHERE success", Integer.class)).isEqualTo(3);
        assertThat(http.getForEntity("/actuator/health", String.class).getStatusCode()).isEqualTo(HttpStatus.OK);
    }
    @Test void rejectsInvalidDefinitionsWithoutWritingRows() {
        String ontology = ontology(), url = types(ontology);
        var payloads = new ArrayList<Map<String, Object>>();
        for (String name : List.of("Bad", "has space", "a".repeat(129))) payloads.add(definition(name));
        for (Object properties : List.of(List.of(), List.of(Map.of("apiName", "risk", "displayName", "风险", "type", "UNKNOWN")),
                List.of(Map.of("apiName", "risk", "displayName", "风险", "type", "STRING"),
                        Map.of("apiName", "risk", "displayName", "风险", "type", "STRING")))) {
            var payload = new HashMap<>(definition("hazard")); payload.put("properties", properties); payloads.add(payload);
        }
        for (String field : List.of("properties", "displayName", "apiName")) {
            var missingField = new HashMap<>(definition("hazard")); missingField.remove(field); payloads.add(missingField);
        }
        for (Object invalidType : List.of(0, "UNKNOWN")) {
            var invalid = new HashMap<>(definition("hazard"));
            invalid.put("properties", List.of(Map.of("apiName", "risk", "displayName", "风险", "type", invalidType)));
            payloads.add(invalid);
        }
        var invalidBoolean = new HashMap<>(definition("hazard"));
        invalidBoolean.put("properties", List.of(Map.of("apiName", "risk", "displayName", "风险", "type", "STRING", "required", "true")));
        payloads.add(invalidBoolean);
        var unknown = new HashMap<>(definition("hazard")); unknown.put("typo", 1); payloads.add(unknown);
        for (var payload : payloads) assertThat(http.postForEntity(url, payload, String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(http.getForObject(url, ObjectTypeDefinition[].class)).isEmpty();
        var headers = new HttpHeaders(); headers.setContentType(MediaType.APPLICATION_JSON);
        assertThat(http.postForEntity(url, new HttpEntity<>("{", headers), String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(http.getForEntity(url + "?limit=101", String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(http.getForEntity(url + "/bad-uuid", String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        var missing = http.postForEntity(types(UUID.randomUUID().toString()), definition("hazard"), JsonNode.class);
        assertThat(missing.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(missing.getBody().get("code").asText()).isEqualTo("NOT_FOUND");
    }
    @Test void namesAreUniqueWithinOntologyAndListIsOrderedAndPaged() {
        String ontology = ontology(), url = types(ontology);
        assertThat(http.postForEntity(url, definition("z_hazard"), String.class).getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(http.postForEntity(url, definition("a_hazard"), String.class).getStatusCode()).isEqualTo(HttpStatus.CREATED);
        var conflict = http.postForEntity(url, definition("a_hazard"), JsonNode.class);
        assertThat(conflict.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(conflict.getBody().get("code").asText()).isEqualTo("CONFLICT");
        assertThat(http.postForEntity(types(ontology()), definition("a_hazard"), String.class).getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(http.getForObject(url + "?limit=1&offset=1", ObjectTypeDefinition[].class))
                .extracting(ObjectTypeDefinition::apiName).containsExactly("z_hazard");
        var existing = jdbc.queryForMap("SELECT api_name, display_name FROM ontology_catalog WHERE id=?", UUID.fromString(ontology));
        assertThat(http.postForEntity(ROOT, Map.of("apiName", existing.get("api_name"), "displayName", existing.get("display_name")), String.class)
                .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }
    @Test void concurrentCreatesHaveExactlyOneWinner() throws Exception {
        String url = types(ontology());
        try (var pool = Executors.newFixedThreadPool(2)) {
            var gate = new CountDownLatch(1);
            Callable<HttpStatusCode> create = () -> { gate.await(); return http.postForEntity(url, definition("hazard"), String.class).getStatusCode(); };
            var first = pool.submit(create); var second = pool.submit(create); gate.countDown();
            assertThat(List.of(first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(HttpStatus.CREATED, HttpStatus.CONFLICT);
        }
        assertThat(http.getForObject(url, ObjectTypeDefinition[].class)).hasSize(1);
    }
    private String newType() {
        return http.postForEntity(types(ontology()), definition("hazard"), ObjectTypeDefinition.class)
                .getHeaders().getLocation().toString();
    }
    private ObjectTypeVersion publish(String url, int version, long revision) {
        var response = http.postForEntity(url + "/versions/" + version + "/publish", Map.of("expectedRevision", revision), ObjectTypeVersion.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return response.getBody();
    }
    private Map<String, Object> edit(long revision, List<PropertyDefinition> properties) {
        return Map.of("expectedRevision", revision, "displayName", "新隐患点", "description", "新说明", "properties", properties);
    }
    private ResponseEntity<ObjectTypeVersion> update(String url, int version, long revision, List<PropertyDefinition> properties) {
        return http.exchange(url + "/versions/" + version, HttpMethod.PUT, new HttpEntity<>(edit(revision, properties)), ObjectTypeVersion.class);
    }
    private List<PropertyDefinition> originalProperties() {
        return List.of(new PropertyDefinition("risk", "风险", PropertyType.STRING, true));
    }
    @Test void draftEditPublishAndHistoryPreserveStableIdentity() {
        String url = newType();
        var first = http.getForObject(url + "/versions/1", ObjectTypeVersion.class);
        assertThat(first.status()).isEqualTo(VersionStatus.DRAFT);
        assertThat(first.revision()).isEqualTo(1);
        assertThat(first.publishedAt()).isNull();
        var published = publish(url, 1, 1);
        assertThat(published.status()).isEqualTo(VersionStatus.PUBLISHED);
        assertThat(published.publishedAt()).isNotNull();
        assertThat(published.revision()).isEqualTo(2);
        var draft = http.postForEntity(url + "/drafts", Map.of("expectedPublishedVersion", 1), ObjectTypeVersion.class);
        assertThat(draft.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(draft.getBody().version()).isEqualTo(2);
        assertThat(draft.getBody().objectTypeId()).isEqualTo(first.objectTypeId());
        var added = List.of(new PropertyDefinition("risk", "风险程度", PropertyType.STRING, false),
                new PropertyDefinition("notes", "说明", PropertyType.STRING, false));
        var edited = update(url, 2, 1, added);
        assertThat(edited.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(edited.getBody().revision()).isEqualTo(2);
        // Working draft must not change the currently published definition.
        assertThat(http.getForObject(url, ObjectTypeDefinition.class).properties()).isEqualTo(originalProperties());
        var second = publish(url, 2, 2);
        assertThat(http.getForObject(url, ObjectTypeDefinition.class).properties()).isEqualTo(added);
        assertThat(http.getForObject(url + "/versions/1", ObjectTypeVersion.class)).isEqualTo(published);
        assertThat(http.getForObject(url + "/versions?limit=1&offset=0", ObjectTypeVersion[].class)).containsExactly(second);
        assertThat(http.getForObject(url + "/versions?limit=1&offset=1", ObjectTypeVersion[].class)).containsExactly(published);
        assertThatThrownBy(() -> jdbc.update("UPDATE ontology_object_type_version SET display_name='tampered' WHERE object_type_id=? AND version=1", first.objectTypeId()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("DELETE FROM ontology_object_type_version WHERE object_type_id=? AND version=1", first.objectTypeId()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
    @Test void incompatiblePublishLeavesPublishedAndDraftUnchanged() {
        String url = newType(); var published = publish(url, 1, 1);
        http.postForEntity(url + "/drafts", Map.of("expectedPublishedVersion", 1), String.class);
        var incompatible = List.of(new PropertyDefinition("renamed", "风险", PropertyType.STRING, false));
        var edited = update(url, 2, 1, incompatible).getBody();
        var rejected = http.postForEntity(url + "/versions/2/publish", Map.of("expectedRevision", 2), JsonNode.class);
        assertThat(rejected.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(rejected.getBody().get("code").asText()).isEqualTo("VALIDATION");
        assertThat(http.getForObject(url + "/versions/1", ObjectTypeVersion.class)).isEqualTo(published);
        assertThat(http.getForObject(url + "/versions/2", ObjectTypeVersion.class)).isEqualTo(edited);
        assertThat(http.getForObject(url, ObjectTypeDefinition.class).properties()).isEqualTo(originalProperties());
        // Repair the draft, then publish using the new revision.
        assertThat(update(url, 2, 2, originalProperties()).getStatusCode()).isEqualTo(HttpStatus.OK);
        publish(url, 2, 3);
    }
    @Test void staleRequestsAndPublishedEditsAreRejected() {
        String url = newType();
        assertThat(http.postForEntity(url + "/drafts", Map.of("expectedPublishedVersion", 1), String.class).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(update(url, 1, 1, originalProperties()).getStatusCode()).isEqualTo(HttpStatus.OK);
        var stale = http.exchange(url + "/versions/1", HttpMethod.PUT, new HttpEntity<>(edit(1, originalProperties())), String.class);
        assertThat(stale.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(http.postForEntity(url + "/versions/1/publish", Map.of("expectedRevision", 1), String.class).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        publish(url, 1, 2);
        assertThat(http.exchange(url + "/versions/1", HttpMethod.PUT, new HttpEntity<>(edit(3, originalProperties())), String.class).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(http.postForEntity(url + "/versions/1/publish", Map.of("expectedRevision", 3), String.class).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(http.postForEntity(url + "/drafts", Map.of("expectedPublishedVersion", 2), String.class).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(http.postForEntity(url + "/drafts", Map.of("expectedPublishedVersion", 1), String.class).getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(http.postForEntity(url + "/drafts", Map.of("expectedPublishedVersion", 1), String.class).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }
    @Test void versionValidationAndOntologyIsolation() {
        String url = newType();
        assertThat(http.getForEntity(url + "/versions/0", String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(http.getForEntity(url + "/versions/99", String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(http.getForEntity(url + "/versions?limit=101", String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(http.postForEntity(url + "/versions/1/publish", Map.of(), String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(http.exchange(url + "/versions/1", HttpMethod.PUT, new HttpEntity<>(edit(1, List.of())), String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        String other = types(ontology()) + "/" + http.getForObject(url, ObjectTypeDefinition.class).id();
        assertThat(http.getForEntity(other + "/versions", String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(http.getForEntity(other + "/versions/1", String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(http.postForEntity(other + "/versions/1/publish", Map.of("expectedRevision", 1), String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(http.postForEntity(other + "/drafts", Map.of("expectedPublishedVersion", 1), String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(http.exchange(other + "/versions/1", HttpMethod.PUT, new HttpEntity<>(edit(1, originalProperties())), String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }
    @Test void concurrentUpdatesPublishingAndDraftCreationAreSerialized() throws Exception {
        String url = newType();
        race(() -> http.exchange(url + "/versions/1", HttpMethod.PUT, new HttpEntity<>(edit(1, originalProperties())), String.class).getStatusCode(), HttpStatus.OK);
        race(() -> http.postForEntity(url + "/versions/1/publish", Map.of("expectedRevision", 2), String.class).getStatusCode(), HttpStatus.OK);
        race(() -> http.postForEntity(url + "/drafts", Map.of("expectedPublishedVersion", 1), String.class).getStatusCode(), HttpStatus.CREATED);
        assertThat(http.getForObject(url + "/versions", ObjectTypeVersion[].class)).hasSize(2);
    }
    private void race(Callable<HttpStatusCode> request, HttpStatus success) throws Exception {
        try (var pool = Executors.newFixedThreadPool(2)) {
            var gate = new CountDownLatch(1);
            Callable<HttpStatusCode> work = () -> { gate.await(); return request.call(); };
            var first = pool.submit(work); var second = pool.submit(work); gate.countDown();
            assertThat(List.of(first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(success, HttpStatus.CONFLICT);
        }
    }
    @Test void upgradesExistingV2DefinitionsIntoInitialDraftWithoutDataLoss() {
        String schema = "upgrade_" + UUID.randomUUID().toString().replace("-", "");
        var dataSource = new DriverManagerDataSource(postgres.getJdbcUrl() + "&currentSchema=" + schema,
                postgres.getUsername(), postgres.getPassword());
        Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema).target("2").load().migrate();
        var old = new JdbcTemplate(dataSource); var ontologyId = UUID.randomUUID(); var typeId = UUID.randomUUID();
        old.update("INSERT INTO ontology_catalog(id, api_name, display_name) VALUES (?, 'legacy', '旧模型')", ontologyId);
        old.update("""
                INSERT INTO ontology_object_type(id, ontology_id, api_name, display_name, description, properties)
                VALUES (?, ?, 'hazard', '旧隐患点', '原说明', '[{"apiName":"risk","displayName":"风险","type":"STRING","required":true}]'::jsonb)
                """, typeId, ontologyId);
        Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema).load().migrate();
        var fresh = new JdbcMetadataRepository(old, json);
        var migrated = fresh.findVersion(ontologyId, typeId, 1).orElseThrow();
        assertThat(migrated.status()).isEqualTo(VersionStatus.DRAFT);
        assertThat(migrated.revision()).isEqualTo(1);
        assertThat(migrated.displayName()).isEqualTo("旧隐患点");
        assertThat(migrated.description()).isEqualTo("原说明");
        assertThat(migrated.properties()).isEqualTo(originalProperties());
        assertThat(fresh.findObjectType(ontologyId, typeId).orElseThrow().properties()).isEqualTo(originalProperties());
    }

}
