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
        properties.add("ontology.bootstrap-admin.password", () -> "bootstrap-test-password");
        properties.add("spring.datasource.url", postgres::getJdbcUrl);
        properties.add("spring.datasource.username", postgres::getUsername);
        properties.add("spring.datasource.password", postgres::getPassword);
    }
    @Autowired TestRestTemplate http;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    private static final String ROOT = "/api/v1/ontologies";

    private String projectId;
    private volatile String sessionCookie, csrfToken;
    @BeforeEach void signIn() {
        http.getRestTemplate().getInterceptors().clear();
        var csrf = http.getForEntity("/api/v1/auth/csrf", JsonNode.class);
        sessionCookie = csrf.getHeaders().getFirst(HttpHeaders.SET_COOKIE).split(";",2)[0];
        csrfToken = csrf.getBody().get("token").asText();
        http.getRestTemplate().getInterceptors().add((request,body,execution) -> {
            request.getHeaders().set(HttpHeaders.COOKIE,sessionCookie);
            request.getHeaders().set("X-CSRF-TOKEN",csrfToken);
            return execution.execute(request,body);
        });
        String email="test_"+UUID.randomUUID()+"@example.com";
        assertThat(http.postForEntity("/api/v1/auth/register",Map.of("email",email,"displayName","Test owner","password","test-password-12345"),String.class).getStatusCode()).isEqualTo(HttpStatus.CREATED);
        var headers=new HttpHeaders(); headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);
        var body=new org.springframework.util.LinkedMultiValueMap<String,String>(); body.add("email",email); body.add("password","test-password-12345");
        var login=http.postForEntity("/api/v1/auth/login",new HttpEntity<>(body,headers),String.class);
        assertThat(login.getStatusCode()).isEqualTo(HttpStatus.OK);
        sessionCookie=login.getHeaders().getFirst(HttpHeaders.SET_COOKIE).split(";",2)[0];
        csrfToken=http.getForObject("/api/v1/auth/csrf",JsonNode.class).get("token").asText();
        var project=http.postForEntity("/api/v1/projects",Map.of("name","Test project"),JsonNode.class);
        assertThat(project.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        projectId=project.getBody().get("id").asText();
    }
    private String ontology() {
        var response = http.postForEntity(ROOT, Map.of("apiName", "o_" + UUID.randomUUID().toString().replace("-", ""),
                "displayName", "地灾防治", "projectId", projectId), JsonNode.class);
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
        assertThat(jdbc.queryForObject("SELECT count(*) FROM flyway_schema_history WHERE success", Integer.class)).isEqualTo(15);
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
        assertThat(http.postForEntity(ROOT, Map.of("apiName", existing.get("api_name"), "displayName", existing.get("display_name"), "projectId", projectId), String.class)
                .getStatusCode()).isEqualTo(HttpStatus.CREATED);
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


    private ObjectTypeDefinition publishedType(String ontology, String name) {
        var response = http.postForEntity(types(ontology), definition(name), ObjectTypeDefinition.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        publish(response.getHeaders().getLocation().toString(), 1, 1);
        return response.getBody();
    }
    private Map<String, Object> linkDefinition(UUID source, UUID target, String name, LinkCardinality cardinality) {
        return Map.of("apiName", name, "displayName", "监测", "description", "设备监测隐患点",
                "sourceObjectTypeId", source, "sourceVersion", 1, "targetObjectTypeId", target, "targetVersion", 1,
                "cardinality", cardinality);
    }
    @Test void linksArePersistentDirectedVersionedAndScoped() {
        String ontology = ontology(), url = ROOT + "/" + ontology + "/link-types";
        var source = publishedType(ontology, "sensor"); var target = publishedType(ontology, "hazard");
        for (var cardinality : LinkCardinality.values()) {
            var response = http.postForEntity(url, linkDefinition(source.id(), target.id(), cardinality.name().toLowerCase(), cardinality), LinkTypeDefinition.class);
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
            var link = response.getBody();
            assertThat(link.sourceObjectTypeId()).isEqualTo(source.id());
            assertThat(link.targetObjectTypeId()).isEqualTo(target.id());
            assertThat(link.sourceVersion()).isEqualTo(1);
            assertThat(link.cardinality()).isEqualTo(cardinality);
            assertThat(http.getForObject(response.getHeaders().getLocation(), LinkTypeDefinition.class)).isEqualTo(link);
            assertThat(new JdbcMetadataRepository(new JdbcTemplate(jdbc.getDataSource()), json)
                    .findLinkType(UUID.fromString(ontology), link.id())).contains(link);
            assertThat(http.getForEntity(ROOT + "/" + ontology() + "/link-types/" + link.id(), String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
            assertThatThrownBy(() -> jdbc.update("UPDATE ontology_link_type SET display_name='changed' WHERE id=?", link.id()))
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
        assertThat(http.getForObject(url + "?limit=1&offset=1", LinkTypeDefinition[].class))
                .extracting(LinkTypeDefinition::apiName).containsExactly("many_to_one");
        var self = http.postForEntity(url, linkDefinition(source.id(), source.id(), "related_sensors", LinkCardinality.MANY_TO_MANY), String.class);
        assertThat(self.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        String typeUrl = types(ontology) + "/" + source.id();
        http.postForEntity(typeUrl + "/drafts", Map.of("expectedPublishedVersion", 1), String.class);
        publish(typeUrl, 2, 1);
        assertThat(http.getForObject(url, LinkTypeDefinition[].class)).allMatch(link -> link.sourceVersion() == 1);
    }
    @Test void linksRejectDraftForeignOrMissingEndpointsAndInvalidDefinitions() {
        String ontology = ontology(), url = ROOT + "/" + ontology + "/link-types";
        var source = publishedType(ontology, "sensor");
        var draft = http.postForEntity(types(ontology), definition("draft"), ObjectTypeDefinition.class).getBody();
        var foreign = publishedType(ontology(), "foreign");
        var draftRequest = linkDefinition(source.id(), draft.id(), "monitors", LinkCardinality.MANY_TO_ONE);
        assertThat(http.postForEntity(url, draftRequest, String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(http.postForEntity(url, linkDefinition(source.id(), foreign.id(), "monitors", LinkCardinality.ONE_TO_ONE), String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(http.postForEntity(url, linkDefinition(source.id(), UUID.randomUUID(), "monitors", LinkCardinality.ONE_TO_ONE), String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        var valid = linkDefinition(source.id(), source.id(), "monitors", LinkCardinality.ONE_TO_ONE);
        for (var field : List.of("apiName", "displayName", "sourceObjectTypeId", "targetObjectTypeId", "sourceVersion", "targetVersion", "cardinality")) {
            var invalid = new HashMap<>(valid); invalid.remove(field);
            assertThat(http.postForEntity(url, invalid, String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        }
        for (var field : List.of("sourceVersion", "targetVersion")) {
            var invalid = new HashMap<>(valid); invalid.put(field, -1);
            assertThat(http.postForEntity(url, invalid, String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
            invalid.put(field, 1.5);
            assertThat(http.postForEntity(url, invalid, String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
            invalid.put(field, 99);
            assertThat(http.postForEntity(url, invalid, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        }
        var badName = new HashMap<>(valid); badName.put("apiName", "Bad-name");
        assertThat(http.postForEntity(url, badName, String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        var badEnum = new HashMap<>(valid); badEnum.put("cardinality", "UNKNOWN");
        assertThat(http.postForEntity(url, badEnum, String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(http.getForObject(url, LinkTypeDefinition[].class)).isEmpty();
        assertThat(http.getForEntity(url + "?limit=101", String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        // Draft endpoints are legal for drafts, but the database rejects publishing them.
        var draftLink=http.postForEntity(url+"/drafts",draftRequest,LinkTypeDefinition.class);
        assertThat(draftLink.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThatThrownBy(()->jdbc.update("UPDATE ontology_link_type_version SET status='PUBLISHED',published_at=CURRENT_TIMESTAMP WHERE link_type_id=?",draftLink.getBody().id()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO ontology_link_type(id, ontology_id, api_name, display_name, source_object_type_id,
                    source_version, target_object_type_id, target_version, cardinality)
                VALUES (?, ?, 'foreign', '关系', ?, 1, ?, 1, 'ONE_TO_ONE')
                """, UUID.randomUUID(), UUID.fromString(ontology), source.id(), foreign.id()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
    @Test void concurrentLinkNamesHaveExactlyOneWinnerAndAreScopedToOntology() throws Exception {
        String ontology = ontology(); var type = publishedType(ontology, "hazard");
        String url = ROOT + "/" + ontology + "/link-types";
        var definition = linkDefinition(type.id(), type.id(), "related", LinkCardinality.MANY_TO_MANY);
        race(() -> http.postForEntity(url, definition, String.class).getStatusCode(), HttpStatus.CREATED);
        assertThat(http.getForObject(url, LinkTypeDefinition[].class)).hasSize(1);
        String other = ontology(); var otherType = publishedType(other, "hazard");
        assertThat(http.postForEntity(ROOT + "/" + other + "/link-types",
                linkDefinition(otherType.id(), otherType.id(), "related", LinkCardinality.ONE_TO_MANY), String.class).getStatusCode()).isEqualTo(HttpStatus.CREATED);
    }
    @Test void ontologyListSupportsBoundedPagination() {
        String id = ontology();
        var ontologies = http.getForObject(ROOT + "?limit=100", OntologyCatalogService.Catalog[].class);
        assertThat(ontologies).extracting(o -> o.id().toString()).contains(id);
        assertThat(ontologies).extracting(OntologyCatalogService.Catalog::apiName).isSorted();
        assertThat(http.getForEntity(ROOT + "?offset=-1", String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test void upgradesV7IntoReleaseBaselineWithoutPublishingDraftsOrChangingPinnedLinks() {
        String schema="release_upgrade_"+UUID.randomUUID().toString().replace("-","");
        var ds=new DriverManagerDataSource(postgres.getJdbcUrl()+"&currentSchema="+schema,postgres.getUsername(),postgres.getPassword());
        Flyway.configure().dataSource(ds).schemas(schema).defaultSchema(schema).target("7").load().migrate();
        var old=new JdbcTemplate(ds);UUID ontology=UUID.randomUUID();
        old.update("INSERT INTO ontology_catalog(id,api_name,display_name,legacy_unassigned) VALUES (?,'legacy_release','Legacy release',true)",ontology);
        var repo=new JdbcMetadataRepository(old,json);var service=new cn.cangling.ontology.metadata.MetadataService(repo);
        var type=service.createObjectType(ontology,"hazard","Hazard",null,originalProperties());service.publish(ontology,type.id(),1,1);
        UUID link=UUID.randomUUID();old.update("INSERT INTO ontology_link_type(id,ontology_id,api_name,display_name,source_object_type_id,source_version,target_object_type_id,target_version,cardinality) VALUES (?,?,'related','Related',?,1,?,1,'MANY_TO_MANY')",link,ontology,type.id(),type.id());
        service.createDraft(ontology,type.id(),1);
        var before=old.queryForList("SELECT object_type_id,version,status,revision,properties::text FROM ontology_object_type_version ORDER BY version");
        Flyway.configure().dataSource(ds).schemas(schema).defaultSchema(schema).load().migrate();
        assertThat(old.queryForList("SELECT object_type_id,version,status,revision,properties::text FROM ontology_object_type_version ORDER BY version")).isEqualTo(before);
        assertThat(old.queryForObject("SELECT count(*) FROM ontology_resource_version",Integer.class)).isEqualTo(2);
        assertThat(old.queryForObject("SELECT count(*) FROM ontology_release",Integer.class)).isEqualTo(1);
        assertThat(old.queryForObject("SELECT manifest::text FROM ontology_release",String.class)).contains(type.id().toString(),link.toString(),"dependencies");
        assertThat(old.queryForObject("SELECT status FROM ontology_object_type_version WHERE version=2",String.class)).isEqualTo("DRAFT");
        assertThat(old.queryForObject("SELECT source_version FROM ontology_link_type WHERE id=?",Integer.class,link)).isEqualTo(1);
    }

    @Test void upgradesExistingV8RelationshipsWithoutChangingIdentitySnapshotsOrManifests() {
        String schema="link_upgrade_"+UUID.randomUUID().toString().replace("-","");
        var ds=new DriverManagerDataSource(postgres.getJdbcUrl()+"&currentSchema="+schema,postgres.getUsername(),postgres.getPassword());
        Flyway.configure().dataSource(ds).schemas(schema).defaultSchema(schema).target("8").load().migrate();
        var old=new JdbcTemplate(ds);UUID ontology=UUID.randomUUID(),link=UUID.randomUUID();
        old.update("INSERT INTO ontology_catalog(id,api_name,display_name,legacy_unassigned) VALUES (?,'legacy_links','Legacy links',true)",ontology);
        var service=new cn.cangling.ontology.metadata.MetadataService(new JdbcMetadataRepository(old,json));
        var type=service.createObjectType(ontology,"site","Site",null,originalProperties());service.publish(ontology,type.id(),1,1);
        old.update("INSERT INTO ontology_link_type(id,ontology_id,api_name,display_name,source_object_type_id,source_version,target_object_type_id,target_version,cardinality) VALUES (?,?,'monitors','监测',?,1,?,1,'MANY_TO_ONE')",link,ontology,type.id(),type.id());
        old.update("INSERT INTO ontology_resource_version SELECT ontology_id,'LINK_TYPE',id,1,to_jsonb(l) FROM ontology_link_type l");
        old.update("INSERT INTO ontology_release(ontology_id,number,title,manifest) VALUES (?,1,'Preserve','{\"resources\":[],\"dependencies\":[]}'::jsonb)",ontology);
        var identities=old.queryForList("SELECT row_to_json(l)::text value FROM ontology_link_type l");var snapshots=old.queryForList("SELECT definition::text value FROM ontology_resource_version");var manifests=old.queryForList("SELECT manifest::text value FROM ontology_release");
        Flyway.configure().dataSource(ds).schemas(schema).defaultSchema(schema).load().migrate();
        assertThat(old.queryForList("SELECT row_to_json(l)::text value FROM ontology_link_type l")).isEqualTo(identities);
        assertThat(old.queryForList("SELECT definition::text value FROM ontology_resource_version")).isEqualTo(snapshots);assertThat(old.queryForList("SELECT manifest::text value FROM ontology_release")).isEqualTo(manifests);
        var migrated=service.getLinkVersion(ontology,link,1);assertThat(migrated.status()).isEqualTo(VersionStatus.PUBLISHED);assertThat(migrated.revision()).isEqualTo(1);assertThat(migrated.cardinality()).isEqualTo(LinkCardinality.MANY_TO_ONE);
        assertThat(migrated.sourceObjectTypeId()).isEqualTo(type.id());assertThat(migrated.createdAt()).isEqualTo(migrated.publishedAt());
        assertThat(service.getLinkType(ontology,link).id()).isEqualTo(link);assertThat(service.getLinkType(ontology,link).version()).isEqualTo(1);
    }

    @Test void upgradesExistingReferencesIntoIsolatedPinnedRuntimeBindings() {
        String schema="runtime_upgrade_"+UUID.randomUUID().toString().replace("-","");
        var ds=new DriverManagerDataSource(postgres.getJdbcUrl()+"&currentSchema="+schema,postgres.getUsername(),postgres.getPassword());
        Flyway.configure().dataSource(ds).schemas(schema).defaultSchema(schema).target("12").load().migrate();
        var old=new JdbcTemplate(ds);UUID ontology=UUID.randomUUID(),draftOntology=UUID.randomUUID(),one=UUID.randomUUID(),two=UUID.randomUUID();
        old.update("INSERT INTO ontology_catalog(id,api_name,display_name,legacy_unassigned) VALUES (?,'released','Released',true),(?,'draft_only','Draft',true)",ontology,draftOntology);
        UUID owner=UUID.randomUUID();old.update("INSERT INTO ontology_account(id,email,display_name,password_hash) VALUES (?,'migration@example.test','Owner','test')",owner);
        old.update("INSERT INTO ontology_project(id,name,owner_account_id) VALUES (?,'One',?),(?,'Two',?)",one,owner,two,owner);
        old.update("INSERT INTO ontology_project_share VALUES (?,?),(?,?),(?,?)",ontology,one,ontology,two,draftOntology,one);
        old.update("INSERT INTO ontology_project_reference VALUES (?,?),(?,?),(?,?)",one,ontology,two,ontology,one,draftOntology);
        old.update("INSERT INTO ontology_release(ontology_id,number,title,manifest) VALUES (?,1,'First','{\"resources\":[],\"dependencies\":[]}'),(?,2,'Second','{\"resources\":[],\"dependencies\":[]}')",ontology,ontology);
        var before=old.queryForList("SELECT * FROM ontology_project_reference ORDER BY project_id,ontology_id");
        var releasesBefore=old.queryForList("SELECT ontology_id,number,manifest::text FROM ontology_release ORDER BY number");
        Flyway.configure().dataSource(ds).schemas(schema).defaultSchema(schema).load().migrate();
        assertThat(old.queryForList("SELECT * FROM ontology_project_reference ORDER BY project_id,ontology_id")).isEqualTo(before);
        assertThat(old.queryForList("SELECT ontology_id,number,manifest::text FROM ontology_release ORDER BY number")).isEqualTo(releasesBefore);
        assertThat(old.queryForObject("SELECT count(DISTINCT id) FROM ontology_data_space WHERE project_id IN (?,?)",Integer.class,one,two)).isEqualTo(2);
        assertThat(old.queryForList("SELECT release_number FROM ontology_project_binding WHERE ontology_id=?",Integer.class,ontology)).containsExactly(2,2);
        assertThat(old.queryForObject("SELECT release_number FROM ontology_project_binding WHERE ontology_id=?",Integer.class,draftOntology)).isNull();
        UUID space=old.queryForObject("SELECT id FROM ontology_data_space WHERE project_id=?",UUID.class,two);
        assertThatThrownBy(()->old.update("UPDATE ontology_project_binding SET data_space_id=? WHERE project_id=? AND ontology_id=?",space,one,ontology)).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }
}
