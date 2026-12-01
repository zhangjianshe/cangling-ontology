package cn.cangling.ontology.server;

import cn.cangling.ontology.core.*;
import com.fasterxml.jackson.databind.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.*;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;
import java.util.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers @ActiveProfiles("postgres") @AutoConfigureMockMvc
@SpringBootTest
class SecurityProjectsTest {
    @Container static final PostgreSQLContainer<?> postgres=new PostgreSQLContainer<>("postgres:16-alpine");
    @DynamicPropertySource static void database(DynamicPropertyRegistry registry) {
        registry.add("ontology.bootstrap-admin.password", () -> "bootstrap-test-password");
        registry.add("spring.datasource.url",postgres::getJdbcUrl);
        registry.add("spring.datasource.username",postgres::getUsername);
        registry.add("spring.datasource.password",postgres::getPassword);
    }
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired AccountService accounts;
    @Autowired ProjectService projects;
    @Autowired PasswordEncoder passwords;
    @Autowired AdministratorBootstrap bootstrap;
    @Autowired TeamService teams;
    @Autowired OntologyCatalogService catalog;
    private AccountService.Account account() { return accounts.register("u_"+UUID.randomUUID()+"@example.com","Test user","test-password-12345"); }
    private String payload(Object body) throws Exception { return json.writeValueAsString(body); }
    private String project(UUID user) { return projects.create(user,"Private project",null).id().toString(); }
    private JsonNode result(MvcResult result) throws Exception { return json.readTree(result.getResponse().getContentAsString()); }
    @Test void registrationNormalizesEmailHashesPasswordsAndRejectsBadInput() throws Exception {
        String email=" U_"+UUID.randomUUID()+"@EXAMPLE.COM ";
        var response=mvc.perform(post("/api/v1/auth/register").with(csrf()).contentType("application/json")
                .content(payload(Map.of("email",email,"displayName","Person","password","test-password-12345"))))
                .andExpect(status().isCreated()).andReturn();
        assertThat(response.getResponse().getContentAsString()).doesNotContain("password","password_hash");
        String normalized=email.trim().toLowerCase(Locale.ROOT);
        assertThat(result(response).get("email").asText()).isEqualTo(normalized);
        String hash=jdbc.queryForObject("SELECT password_hash FROM ontology_account WHERE email=?",String.class,normalized);
        assertThat(hash).isNotEqualTo("test-password-12345"); assertThat(passwords.matches("test-password-12345",hash)).isTrue();
        mvc.perform(post("/api/v1/auth/register").with(csrf()).contentType("application/json")
                .content(payload(Map.of("email",normalized,"displayName","Another","password","test-password-12345")))).andExpect(status().isConflict());
        for(String password:List.of("short","中".repeat(30))) mvc.perform(post("/api/v1/auth/register").with(csrf()).contentType("application/json")
                .content(payload(Map.of("email","new@example.com","displayName","Person","password",password)))).andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/auth/register").with(csrf()).contentType("application/json")
                .content(payload(Map.of("email","not-an-email","displayName","Person","password","test-password-12345")))).andExpect(status().isBadRequest());
    }
    @Test void realSessionLoginCsrfRotationAndLogout() throws Exception {
        var account=account();
        mvc.perform(post("/api/v1/auth/login").param("email",account.email()).param("password","test-password-12345")).andExpect(status().isForbidden());
        var csrfResult=mvc.perform(get("/api/v1/auth/csrf")).andExpect(status().isOk()).andReturn();
        var before=(MockHttpSession)csrfResult.getRequest().getSession(false); String oldId=before.getId();
        String token=result(csrfResult).get("token").asText();
        var login=mvc.perform(post("/api/v1/auth/login").session(before).header("X-CSRF-TOKEN",token)
                .param("email",account.email().toUpperCase(Locale.ROOT)).param("password","test-password-12345"))
                .andExpect(status().isOk()).andReturn();
        var session=(MockHttpSession)login.getRequest().getSession(false); assertThat(session.getId()).isNotEqualTo(oldId);
        mvc.perform(get("/api/v1/auth/me").session(session)).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(account.id().toString()));
        mvc.perform(post("/api/v1/projects").session(session).header("X-CSRF-TOKEN",token).contentType("application/json").content("{\"name\":\"stale\"}"))
                .andExpect(status().isForbidden());
        var fresh=mvc.perform(get("/api/v1/auth/csrf").session(session)).andReturn();
        mvc.perform(post("/api/v1/auth/logout").session(session).header("X-CSRF-TOKEN",result(fresh).get("token").asText())).andExpect(status().isNoContent());
        assertThat(session.isInvalid()).isTrue();
        mvc.perform(get("/api/v1/auth/me")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/auth/login").with(csrf()).param("email",account.email()).param("password","wrong"))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.detail").value("Invalid email or password"));
    }
    @Test void unauthenticatedClientsCannotReadMetadataAndWritesRequireCsrf() throws Exception {
        mvc.perform(get("/api/v1/projects")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/ontologies")).andExpect(status().isUnauthorized());
        mvc.perform(get("/workspace.html")).andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/account.html?next=%2Fworkspace.html"));
        mvc.perform(post("/api/v1/auth/register").contentType("application/json").content("{}" )).andExpect(status().isForbidden());
        var account=account();
        mvc.perform(post("/api/v1/projects").with(user(account.id().toString())).contentType("application/json").content("{\"name\":\"unsafe\"}"))
                .andExpect(status().isForbidden());
    }
    @Test void projectsIsolateListsAndAllDirectOntologyRoutes() throws Exception {
        var owner=account(); var outsider=account(); String project=project(owner.id());
        var ontology=projects.createOntology(owner.id(),UUID.fromString(project),"hazard","Hazard model");
        mvc.perform(get("/api/v1/projects").with(user(outsider.id().toString()))).andExpect(status().isOk()).andExpect(content().json("[]"));
        mvc.perform(get("/api/v1/ontologies").with(user(outsider.id().toString()))).andExpect(content().json("[]"));
        mvc.perform(get("/api/v1/ontologies").with(user(owner.id().toString()))).andExpect(jsonPath("$[0].id").value(ontology.id().toString()));
        String base="/api/v1/ontologies/"+ontology.id();
        for(String suffix:List.of("/object-types","/link-types","/object-types/"+UUID.randomUUID()+"/versions","/object-types/"+UUID.randomUUID()+"/versions/1"))
            mvc.perform(get(base+suffix).with(user(outsider.id().toString()))).andExpect(status().isNotFound());
        mvc.perform(post(base+"/object-types").with(user(outsider.id().toString())).with(csrf()).contentType("application/json").content("{}"))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/projects/"+project+"/ontologies").with(user(outsider.id().toString())).with(csrf()).contentType("application/json")
                .content("{\"apiName\":\"stolen\",\"displayName\":\"Stolen\"}")).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/projects/"+project+"/members").with(user(outsider.id().toString()))).andExpect(status().isNotFound());
    }
    @Test void viewerCannotWriteAndOnlyOwnerCanManageMembership() throws Exception {
        var owner=account();var viewer=account();var editor=account();String project=project(owner.id()); UUID id=UUID.fromString(project);
        projects.addMember(owner.id(),id,viewer.email(),ProjectService.Role.VIEWER);
        projects.addMember(owner.id(),id,editor.email(),ProjectService.Role.EDITOR);
        var ontology=projects.createOntology(owner.id(),id,"hazard","Hazard"); String base="/api/v1/ontologies/"+ontology.id();
        mvc.perform(get(base+"/object-types").with(user(viewer.id().toString()))).andExpect(status().isOk());
        for(String suffix:List.of("/object-types","/link-types","/object-types/"+UUID.randomUUID()+"/versions/1/publish"))
            mvc.perform(post(base+suffix).with(user(viewer.id().toString())).with(csrf()).contentType("application/json").content("{}"))
                    .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/projects/"+project+"/members").with(user(editor.id().toString())).with(csrf()).contentType("application/json")
                .content(payload(Map.of("email",owner.email(),"role","VIEWER")))).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/projects/"+project+"/members").with(user(owner.id().toString())).with(csrf()).contentType("application/json")
                .content(payload(Map.of("email",viewer.email(),"role","OWNER")))).andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/projects/"+project+"/members").with(user(owner.id().toString())).with(csrf()).contentType("application/json")
                .content(payload(Map.of("email",viewer.email(),"role","VIEWER")))).andExpect(status().isConflict());
        mvc.perform(post("/api/v1/projects/"+project+"/ontologies").with(user(editor.id().toString())).with(csrf()).contentType("application/json")
                .content("{\"apiName\":\"editor_model\",\"displayName\":\"Editor model\"}")).andExpect(status().isForbidden());
    }
    @Test void ontologyNamesAreScopedToProjectsAndLegacyIsNotClaimedByRegistration() throws Exception {
        var account=account(); UUID one=UUID.fromString(project(account.id())),two=UUID.fromString(project(account.id()));
        projects.createOntology(account.id(),one,"same_name","One"); projects.createOntology(account.id(),two,"same_name","Two");
        mvc.perform(get("/api/v1/projects/"+one+"/ontologies").with(user(account.id().toString()))).andExpect(jsonPath("$.length()").value(1));
        mvc.perform(get("/api/v1/projects/00000000-0000-0000-0000-000000000001/ontologies").with(user(account.id().toString())))
                .andExpect(status().isNotFound());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ontology_project_member WHERE project_id='00000000-0000-0000-0000-000000000001' AND account_id=?",Integer.class,account.id())).isZero();
    }
    @Test void startupCreatesAdministratorAndNeverResetsAnExistingPassword() throws Exception {
        var admin=jdbc.queryForMap("SELECT id,display_name,password_hash FROM ontology_account WHERE email='admin@cangling.cn'");
        assertThat(admin.get("display_name")).isEqualTo("管理员");
        assertThat(passwords.matches("bootstrap-test-password",admin.get("password_hash").toString())).isTrue();
        bootstrap.initialize("changed-password");
        assertThat(jdbc.queryForObject("SELECT password_hash FROM ontology_account WHERE id=?",String.class,admin.get("id")))
                .isEqualTo(admin.get("password_hash"));
        assertThat(jdbc.queryForObject("SELECT owner_account_id FROM ontology_project WHERE id='00000000-0000-0000-0000-000000000001'",UUID.class))
                .isEqualTo(admin.get("id"));
        mvc.perform(post("/api/v1/auth/register").with(csrf()).contentType("application/json")
                .content(payload(Map.of("email","ADMIN@CANGLING.CN","displayName","Attacker","password","test-password-12345"))))
                .andExpect(status().isConflict());
    }
    @Test void administratorBootstrapAcceptsExplicitEightCharacterPassword() {
        // An independent pre-existing migration schema, not the live application's admin.
        String schema="admin_"+UUID.randomUUID().toString().replace("-","");
        var ds=new org.springframework.jdbc.datasource.DriverManagerDataSource(postgres.getJdbcUrl()+"&currentSchema="+schema,postgres.getUsername(),postgres.getPassword());
        org.flywaydb.core.Flyway.configure().dataSource(ds).schemas(schema).defaultSchema(schema).load().migrate();
        var isolatedJdbc=new JdbcTemplate(ds); var isolatedAccounts=new AccountService(isolatedJdbc,passwords);
        var isolatedBootstrap=new AdministratorBootstrap(isolatedAccounts,isolatedJdbc,"Unit123!");
        isolatedBootstrap.initialize("Unit123!");
        String hash=isolatedJdbc.queryForObject("SELECT password_hash FROM ontology_account WHERE email='admin@cangling.cn'",String.class);
        assertThat(passwords.matches("Unit123!",hash)).isTrue();
        isolatedBootstrap.initialize("");
        assertThat(isolatedJdbc.queryForObject("SELECT count(*) FROM ontology_account",Integer.class)).isEqualTo(1);
        UUID admin=isolatedJdbc.queryForObject("SELECT id FROM ontology_account WHERE email='admin@cangling.cn'",UUID.class);
        var isolatedTeams=new TeamService(isolatedJdbc);var team=isolatedTeams.create(admin,"bootstrap_team","Bootstrap team",null);
        var isolatedProjects=new ProjectService(isolatedJdbc,isolatedTeams);
        isolatedProjects.transfer(admin,UUID.fromString("00000000-0000-0000-0000-000000000001"),1,null,team.id());
        isolatedBootstrap.initialize("");
        assertThat(isolatedJdbc.queryForObject("SELECT owner_team_id FROM ontology_project WHERE id='00000000-0000-0000-0000-000000000001'",UUID.class)).isEqualTo(team.id());

    }

    private TeamService.Team team(UUID owner){return teams.create(owner,"t_"+UUID.randomUUID().toString().replace("-",""),"Test team",null);}
    private int failure(Runnable action){try{action.run();return 204;}catch(org.springframework.web.server.ResponseStatusException error){return error.getStatusCode().value();}}
    @Test void teamCreationAndMembershipAreScopedAndOwnerManaged() throws Exception {
        var owner=account();var member=account();var outsider=account();var team=team(owner.id());
        teams.add(owner.id(),team.id(),member.email(),TeamService.Role.MEMBER);
        assertThat(teams.list(member.id(),100,0)).extracting(TeamService.Team::id).contains(team.id());
        assertThat(teams.list(outsider.id(),100,0)).isEmpty();
        mvc.perform(get("/api/v1/teams/"+team.id()+"/members").with(user(outsider.id().toString()))).andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/teams/"+team.id()+"/members").with(user(member.id().toString())).with(csrf()).contentType("application/json")
                .content(payload(Map.of("email",outsider.email(),"role","OWNER")))).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/projects").with(user(member.id().toString())).with(csrf()).contentType("application/json")
                .content(payload(Map.of("name","Not authorized","ownerTeamId",team.id())))).andExpect(status().isForbidden());
        assertThat(failure(()->teams.create(owner.id(),team.slug(),"Duplicate",null))).isEqualTo(409);
        assertThat(failure(()->teams.create(owner.id(),"Bad slug","Invalid",null))).isEqualTo(400);
        var created=mvc.perform(post("/api/v1/teams").with(user(owner.id().toString())).with(csrf()).contentType("application/json")
                .content(payload(Map.of("slug","api_"+UUID.randomUUID().toString().replace("-",""),"name","API team"))))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.role").value("OWNER")).andReturn();
        String apiTeam=result(created).get("id").asText();String members="/api/v1/teams/"+apiTeam+"/members";
        mvc.perform(post(members).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(payload(Map.of("email",outsider.email(),"role","MEMBER"))))
                .andExpect(status().isCreated());
        mvc.perform(patch(members+"/"+outsider.id()).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content("{\"role\":\"OWNER\"}"))
                .andExpect(status().isNoContent());
        mvc.perform(delete(members+"/"+outsider.id()).with(user(owner.id().toString())).with(csrf())).andExpect(status().isNoContent());

    }
    @Test void teamProjectInheritanceAppliesToEveryExistingMetadataRoute() throws Exception {
        var owner=account();var member=account();var team=team(owner.id());teams.add(owner.id(),team.id(),member.email(),TeamService.Role.MEMBER);
        var project=projects.create(owner.id(),"Team project",null,team.id(),null);
        assertThat(project.ownerType()).isEqualTo("TEAM");assertThat(project.ownerAccountId()).isNull();assertThat(project.ownerTeamId()).isEqualTo(team.id());
        assertThat(projects.require(member.id(),project.id(),false)).isEqualTo(ProjectService.Role.VIEWER);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ontology_project_member WHERE project_id=?",Integer.class,project.id())).isZero();
        var ontology=projects.createOntology(owner.id(),project.id(),"team_model","Team model");String base="/api/v1/ontologies/"+ontology.id();
        mvc.perform(get(base+"/object-types").with(user(member.id().toString()))).andExpect(status().isOk());
        String body="{\"apiName\":\"hazard\",\"displayName\":\"Hazard\",\"properties\":[{\"apiName\":\"name\",\"displayName\":\"Name\",\"type\":\"STRING\",\"required\":false}]}";
        mvc.perform(post(base+"/object-types").with(user(member.id().toString())).with(csrf()).contentType("application/json").content(body)).andExpect(status().isForbidden());
        projects.addMember(owner.id(),project.id(),member.email(),ProjectService.Role.EDITOR);
        mvc.perform(post(base+"/object-types").with(user(member.id().toString())).with(csrf()).contentType("application/json").content(body)).andExpect(status().isForbidden());
        catalog.grant(owner.id(),ontology.id(),member.email(),ProjectService.Role.EDITOR);
        var created=mvc.perform(post(base+"/object-types").with(user(member.id().toString())).with(csrf()).contentType("application/json").content(body)).andExpect(status().isCreated()).andReturn();
        String type=result(created).get("id").asText();
        mvc.perform(post(base+"/object-types/"+type+"/versions/1/publish").with(user(member.id().toString())).with(csrf()).contentType("application/json").content("{\"expectedRevision\":1}")).andExpect(status().isOk());
        teams.change(owner.id(),team.id(),member.id(),null,true);
        assertThat(projects.list(member.id(),100,0)).isEmpty();
        mvc.perform(get(base+"/object-types/"+type+"/versions").with(user(member.id().toString()))).andExpect(status().isNotFound());
        mvc.perform(post(base+"/object-types/"+type+"/drafts").with(user(member.id().toString())).with(csrf()).contentType("application/json").content("{\"expectedPublishedVersion\":1}")).andExpect(status().isNotFound());
    }
    @Test void basePermissionsAndDirectGrantsUseHighestPermissionWithoutDuplicates() {
        var owner=account();var member=account();var outside=account();var team=team(owner.id());teams.add(owner.id(),team.id(),member.email(),TeamService.Role.MEMBER);
        var p=projects.create(owner.id(),"Restricted",null,team.id(),ProjectService.TeamAccess.NONE);
        assertThat(projects.list(member.id(),100,0)).isEmpty();
        p=projects.update(owner.id(),p.id(),p.revision(),p.name(),null,ProjectService.TeamAccess.EDITOR);
        projects.addMember(owner.id(),p.id(),member.email(),ProjectService.Role.VIEWER);
        assertThat(projects.require(member.id(),p.id(),true)).isEqualTo(ProjectService.Role.EDITOR);
        assertThat(projects.list(member.id(),100,0)).hasSize(1);
        assertThat(projects.members(owner.id(),p.id()).stream().filter(m->m.accountId().equals(member.id())).findFirst().orElseThrow().source()).isEqualTo("TEAM_BASE");
        projects.update(owner.id(),p.id(),p.revision(),p.name(),null,ProjectService.TeamAccess.NONE);
        assertThat(projects.require(member.id(),p.id(),false)).isEqualTo(ProjectService.Role.VIEWER);
        projects.removeMember(owner.id(),p.id(),member.id());assertThat(projects.list(member.id(),100,0)).isEmpty();
        projects.addMember(owner.id(),p.id(),outside.email(),ProjectService.Role.EDITOR);
        assertThat(projects.require(outside.id(),p.id(),true)).isEqualTo(ProjectService.Role.EDITOR);
        assertThat(teams.list(outside.id(),100,0)).isEmpty();
    }
    @Test void personalAndTeamTransfersPreserveOntologyIdentityAndRejectStaleOrUnauthorizedTargets() {
        var owner=account();var member=account();var team=team(owner.id());teams.add(owner.id(),team.id(),member.email(),TeamService.Role.MEMBER);
        var p=projects.create(owner.id(),"Personal",null);var ontology=projects.createOntology(owner.id(),p.id(),"same","Same");
        assertThat(p.ownerType()).isEqualTo("PERSONAL");assertThat(p.ownerAccountId()).isEqualTo(owner.id());
        UUID project=p.id();long revision=p.revision();
        assertThat(failure(()->projects.transfer(owner.id(),project,revision,member.id(),null))).isEqualTo(400);
        var teamProject=projects.transfer(owner.id(),project,revision,null,team.id());
        assertThat(teamProject.ownerType()).isEqualTo("TEAM");assertThat(projects.ontologies(member.id(),project,100,0)).extracting(OntologyDefinition::id).contains(ontology.id());
        assertThat(failure(()->projects.transfer(owner.id(),project,revision,owner.id(),null))).isEqualTo(409);
        var personal=projects.transfer(owner.id(),project,teamProject.revision(),owner.id(),null);
        assertThat(personal.ownerType()).isEqualTo("PERSONAL");assertThat(projects.list(member.id(),100,0)).isEmpty();
        var other=team(member.id());teams.add(member.id(),other.id(),owner.email(),TeamService.Role.MEMBER);
        assertThat(failure(()->projects.transfer(owner.id(),project,personal.revision(),null,other.id()))).isEqualTo(403);
    }
    @Test void teamOwnersControlProjectsAndRemovingOriginalCreatorDoesNotRetainOwnership() {
        var first=account();var second=account();var team=team(first.id());teams.add(first.id(),team.id(),second.email(),TeamService.Role.OWNER);
        var p=projects.create(first.id(),"Owned by team",null,team.id(),ProjectService.TeamAccess.NONE);
        assertThat(projects.require(second.id(),p.id(),true)).isEqualTo(ProjectService.Role.OWNER);
        teams.change(first.id(),team.id(),first.id(),null,true);
        assertThat(projects.list(first.id(),100,0)).isEmpty();assertThat(projects.require(second.id(),p.id(),true)).isEqualTo(ProjectService.Role.OWNER);
        assertThat(failure(()->teams.change(second.id(),team.id(),second.id(),null,true))).isEqualTo(409);
        assertThat(failure(()->teams.change(second.id(),team.id(),second.id(),TeamService.Role.MEMBER,false))).isEqualTo(409);
    }
    @Test void concurrentOwnerRemovalCannotLeaveATeamWithoutOwner() throws Exception {
        var first=account();var second=account();var team=team(first.id());teams.add(first.id(),team.id(),second.email(),TeamService.Role.OWNER);
        try(var executor=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var gate=new java.util.concurrent.CountDownLatch(1);
            var one=executor.submit(()->{gate.await();return failure(()->teams.change(first.id(),team.id(),first.id(),null,true));});
            var two=executor.submit(()->{gate.await();return failure(()->teams.change(second.id(),team.id(),second.id(),null,true));});
            gate.countDown();assertThat(List.of(one.get(20,java.util.concurrent.TimeUnit.SECONDS),two.get(20,java.util.concurrent.TimeUnit.SECONDS))).containsExactlyInAnyOrder(204,409);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ontology_team_member WHERE team_id=? AND role='OWNER'",Integer.class,team.id())).isEqualTo(1);
    }
    @Test void projectSettingsAreOwnerOnlyAndRevisionChecked() throws Exception {
        var owner=account();var viewer=account();var p=projects.create(owner.id(),"Original",null);projects.addMember(owner.id(),p.id(),viewer.email(),ProjectService.Role.VIEWER);
        String url="/api/v1/projects/"+p.id();
        mvc.perform(patch(url).with(user(viewer.id().toString())).with(csrf()).contentType("application/json").content(payload(Map.of("name","Stolen","expectedRevision",p.revision())))).andExpect(status().isForbidden());
        mvc.perform(patch(url).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(payload(Map.of("name","Updated","expectedRevision",p.revision())))).andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Updated"));
        mvc.perform(patch(url).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(payload(Map.of("name","Stale","expectedRevision",p.revision())))).andExpect(status().isConflict());
        mvc.perform(patch(url+"/members/"+viewer.id()).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content("{\"role\":\"EDITOR\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.directRole").value("EDITOR"));
        mvc.perform(delete(url+"/members/"+viewer.id()).with(user(owner.id().toString())).with(csrf())).andExpect(status().isNoContent());
        assertThat(projects.list(viewer.id(),100,0)).isEmpty();
    }
    @Test void v5MigrationPreservesTheEarliestOwnerAndCollaborators() {
        String schema="ownership_"+UUID.randomUUID().toString().replace("-","");
        var ds=new org.springframework.jdbc.datasource.DriverManagerDataSource(postgres.getJdbcUrl()+"&currentSchema="+schema,postgres.getUsername(),postgres.getPassword());
        org.flywaydb.core.Flyway.configure().dataSource(ds).schemas(schema).defaultSchema(schema).target("5").load().migrate();
        var db=new JdbcTemplate(ds);UUID first=UUID.randomUUID(),second=UUID.randomUUID(),viewer=UUID.randomUUID(),project=UUID.randomUUID();
        db.update("INSERT INTO ontology_account(id,email,display_name,password_hash,created_at) VALUES (?,'first@example.test','First','unused','2020-01-01'),(?,'second@example.test','Second','unused','2021-01-01'),(?,'viewer@example.test','Viewer','unused','2022-01-01')",first,second,viewer);
        db.update("INSERT INTO ontology_project(id,name) VALUES (?,'Existing')",project);
        db.update("INSERT INTO ontology_project_member(project_id,account_id,role) VALUES (?,?,'OWNER'),(?,?,'OWNER'),(?,?,'VIEWER')",project,first,project,second,project,viewer);
        UUID ontology=UUID.randomUUID();db.update("INSERT INTO ontology_catalog(id,project_id,api_name,display_name) VALUES (?,?,'existing','Existing')",ontology,project);
        org.flywaydb.core.Flyway.configure().dataSource(ds).schemas(schema).defaultSchema(schema).load().migrate();
        assertThat(db.queryForObject("SELECT owner_account_id FROM ontology_project WHERE id=?",UUID.class,project)).isEqualTo(first);
        assertThat(db.queryForObject("SELECT role FROM ontology_project_member WHERE project_id=? AND account_id=?",String.class,project,second)).isEqualTo("EDITOR");
        assertThat(db.queryForObject("SELECT access_level FROM ontology_project_access WHERE project_id=? AND account_id=?",Integer.class,project,first)).isEqualTo(3);
        assertThat(db.queryForObject("SELECT access_level FROM ontology_project_access WHERE project_id=? AND account_id=?",Integer.class,project,viewer)).isEqualTo(1);
        assertThat(db.queryForObject("SELECT project_id FROM ontology_project_reference WHERE ontology_id=?",UUID.class,ontology)).isEqualTo(project);
        assertThat(db.queryForObject("SELECT owner_account_id FROM ontology_catalog WHERE id=?",UUID.class,ontology)).isEqualTo(first);
        assertThat(db.queryForObject("SELECT access_level FROM ontology_intrinsic_access WHERE ontology_id=? AND account_id=?",Integer.class,ontology,second)).isEqualTo(2);
        assertThat(db.queryForObject("SELECT access_level FROM ontology_intrinsic_access WHERE ontology_id=? AND account_id=?",Integer.class,ontology,viewer)).isEqualTo(1);
        assertThat(db.queryForObject("SELECT count(*) FROM information_schema.columns WHERE table_schema=? AND table_name='ontology_catalog' AND column_name='project_id'",Integer.class,schema)).isZero();
        UUID teamId=UUID.randomUUID();db.update("INSERT INTO ontology_team(id,slug,name) VALUES (?,'constraint_team','Constraint team')",teamId);
        assertThatThrownBy(()->db.update("UPDATE ontology_project SET owner_team_id=? WHERE id=?",teamId,project)).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThatThrownBy(()->db.update("UPDATE ontology_project SET owner_account_id=NULL WHERE id=?",project)).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);

    }

    @Test void independentPersonalAndTeamOntologiesNeedNoProject() throws Exception {
        var owner=account();var member=account();var team=team(owner.id());teams.add(owner.id(),team.id(),member.email(),TeamService.Role.MEMBER);
        var personal=catalog.create(owner.id(),"standalone","Standalone",null,null,null);
        assertThat(catalog.get(owner.id(),personal.id()).ownerAccountId()).isEqualTo(owner.id());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ontology_project_reference WHERE ontology_id=?",Integer.class,personal.id())).isZero();
        var shared=catalog.create(owner.id(),"team_owned","Team owned",team.id(),ProjectService.TeamAccess.EDITOR,null);
        assertThat(catalog.get(member.id(),shared.id()).role()).isEqualTo("EDITOR");
        assertThat(failure(()->catalog.create(member.id(),"denied","Denied",team.id(),null,null))).isEqualTo(403);
        mvc.perform(get("/api/v1/ontologies/"+personal.id()).with(user(member.id().toString()))).andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/ontologies").with(user(owner.id().toString())).with(csrf()).contentType("application/json").content("{\"apiName\":\"api_independent\",\"displayName\":\"Independent\"}"))
            .andExpect(status().isCreated());
    }
    @Test void crossOwnerProjectReferenceRequiresOwnerAuthorizationAndNeverGrantsWrite() throws Exception {
        var ontologyOwner=account();var projectOwner=account();var editor=account();
        var ontology=catalog.create(ontologyOwner.id(),"shared_model","Shared",null,null,null);
        var p=projects.create(projectOwner.id(),"Consumer",null);projects.addMember(projectOwner.id(),p.id(),editor.email(),ProjectService.Role.EDITOR);
        String reference="/api/v1/projects/"+p.id()+"/ontologies/"+ontology.id(),base="/api/v1/ontologies/"+ontology.id();
        mvc.perform(put(reference).with(user(projectOwner.id().toString())).with(csrf())).andExpect(status().isForbidden());
        // Direct VIEWER access is not permission to redistribute an ontology.
        catalog.grant(ontologyOwner.id(),ontology.id(),projectOwner.email(),ProjectService.Role.VIEWER);
        assertThat(failure(()->catalog.reference(projectOwner.id(),p.id(),ontology.id()))).isEqualTo(403);
        catalog.removeGrant(ontologyOwner.id(),ontology.id(),projectOwner.id());
        mvc.perform(post(base+"/project-shares").with(user(ontologyOwner.id().toString())).with(csrf()).contentType("application/json").content(payload(Map.of("projectId",p.id())))).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/projects/"+p.id()+"/ontology-options").with(user(projectOwner.id().toString()))).andExpect(jsonPath("$[0].id").value(ontology.id().toString()));
        mvc.perform(put(reference).with(user(editor.id().toString())).with(csrf())).andExpect(status().isForbidden());
        mvc.perform(put(reference).with(user(projectOwner.id().toString())).with(csrf())).andExpect(status().isNoContent());
        mvc.perform(put(reference).with(user(projectOwner.id().toString())).with(csrf())).andExpect(status().isNoContent());
        mvc.perform(get(base+"/object-types").with(user(editor.id().toString()))).andExpect(status().isOk());
        mvc.perform(post(base+"/object-types").with(user(editor.id().toString())).with(csrf()).contentType("application/json").content("{}" )).andExpect(status().isForbidden());
        assertThat(catalog.get(projectOwner.id(),ontology.id()).role()).isEqualTo("VIEWER");
        for(String privatePath:List.of("/members","/project-shares"))
            mvc.perform(get(base+privatePath).with(user(projectOwner.id().toString()))).andExpect(status().isForbidden());

        catalog.revoke(ontologyOwner.id(),ontology.id(),p.id());
        assertThat(projects.ontologies(projectOwner.id(),p.id(),100,0)).isEmpty();
        mvc.perform(get(base+"/object-types").with(user(editor.id().toString()))).andExpect(status().isNotFound());
        assertThat(catalog.get(ontologyOwner.id(),ontology.id()).role()).isEqualTo("OWNER");
    }
    @Test void sameOntologyCanBeReferencedByMultipleProjectsAndUnlinkPreservesData() throws Exception {
        var owner=account();var user=account();var o=catalog.create(owner.id(),"reusable","Reusable",null,null,null);
        var one=projects.create(owner.id(),"One",null);var two=projects.create(owner.id(),"Two",null);
        catalog.reference(owner.id(),one.id(),o.id());catalog.reference(owner.id(),two.id(),o.id());projects.addMember(owner.id(),one.id(),user.email(),ProjectService.Role.EDITOR);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ontology_project_reference WHERE ontology_id=?",Integer.class,o.id())).isEqualTo(2);
        assertThat(failure(()->catalog.delete(owner.id(),o.id()))).isEqualTo(409);
        catalog.grant(owner.id(),o.id(),user.email(),ProjectService.Role.EDITOR);
        assertThat(catalog.get(user.id(),o.id()).role()).isEqualTo("EDITOR");
        catalog.unreference(owner.id(),one.id(),o.id());assertThat(projects.ontologies(owner.id(),one.id(),100,0)).isEmpty();
        assertThat(projects.ontologies(owner.id(),two.id(),100,0)).extracting(OntologyDefinition::id).containsExactly(o.id());
        assertThat(catalog.get(user.id(),o.id()).role()).isEqualTo("EDITOR");
        catalog.removeGrant(owner.id(),o.id(),user.id());assertThat(failure(()->catalog.get(user.id(),o.id()))).isEqualTo(404);
        catalog.unreference(owner.id(),two.id(),o.id());catalog.delete(owner.id(),o.id());
        assertThat(failure(()->catalog.get(owner.id(),o.id()))).isEqualTo(404);
    }
    @Test void projectTransferLeavesOntologyOwnershipAndEditingIndependent() {
        var owner=account();var teammate=account();var team=team(owner.id());teams.add(owner.id(),team.id(),teammate.email(),TeamService.Role.OWNER);
        var p=projects.create(owner.id(),"Personal",null);var o=projects.createOntology(owner.id(),p.id(),"mine","Mine");
        projects.transfer(owner.id(),p.id(),p.revision(),null,team.id());
        assertThat(catalog.get(owner.id(),o.id()).ownerAccountId()).isEqualTo(owner.id());
        assertThat(catalog.get(teammate.id(),o.id()).role()).isEqualTo("VIEWER");
        assertThat(failure(()->{projects.requireOntology(teammate.id(),o.id(),true);})).isEqualTo(403);
        catalog.revoke(owner.id(),o.id(),p.id());assertThat(failure(()->catalog.get(teammate.id(),o.id()))).isEqualTo(404);
    }
    @Test void failedCreationAndReferenceDoNotLeavePartialOntologies() {
        var owner=account();var other=account();var p=projects.create(other.id(),"Other",null);
        int before=jdbc.queryForObject("SELECT count(*) FROM ontology_catalog",Integer.class);
        assertThat(failure(()->catalog.create(owner.id(),"partial","Partial",null,null,p.id()))).isEqualTo(404);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ontology_catalog",Integer.class)).isEqualTo(before);
    }

    @Test void deletingProjectNeverDeletesTheReferencedOntology() throws Exception {
        var owner=account();var p=projects.create(owner.id(),"Disposable",null);var o=projects.createOntology(owner.id(),p.id(),"keep","Keep");
        mvc.perform(delete("/api/v1/projects/"+p.id()).with(user(owner.id().toString())).with(csrf())).andExpect(status().isNoContent());
        assertThat(catalog.get(owner.id(),o.id()).ownerAccountId()).isEqualTo(owner.id());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ontology_project_reference WHERE ontology_id=?",Integer.class,o.id())).isZero();
    }
    @Test void v6MigrationRetainsTeamOwnershipDuplicateNamesAndPublishedModels() {
        String schema="independent_"+UUID.randomUUID().toString().replace("-","");
        var ds=new org.springframework.jdbc.datasource.DriverManagerDataSource(postgres.getJdbcUrl()+"&currentSchema="+schema,postgres.getUsername(),postgres.getPassword());
        org.flywaydb.core.Flyway.configure().dataSource(ds).schemas(schema).defaultSchema(schema).target("6").load().migrate();
        var db=new JdbcTemplate(ds);UUID owner=UUID.randomUUID(),member=UUID.randomUUID(),team=UUID.randomUUID(),p1=UUID.randomUUID(),p2=UUID.randomUUID(),o1=UUID.randomUUID(),o2=UUID.randomUUID(),type=UUID.randomUUID();
        db.update("INSERT INTO ontology_account(id,email,display_name,password_hash) VALUES (?,'owner@example.test','Owner','unused'),(?,'member@example.test','Member','unused')",owner,member);
        db.update("INSERT INTO ontology_team(id,slug,name) VALUES (?,'migration_team','Migration team')",team);
        db.update("INSERT INTO ontology_team_member VALUES (?,?,'OWNER'),(?,?,'MEMBER')",team,owner,team,member);
        db.update("INSERT INTO ontology_project(id,name,owner_team_id,team_access) VALUES (?,'One',?,'EDITOR'),(?,'Two',?,'NONE')",p1,team,p2,team);
        db.update("INSERT INTO ontology_catalog(id,project_id,api_name,display_name) VALUES (?,?,'duplicate','One'),(?,?,'duplicate','Two')",o1,p1,o2,p2);
        UUID legacyOntology=UUID.randomUUID();
        db.update("INSERT INTO ontology_catalog(id,project_id,api_name,display_name) VALUES (?,'00000000-0000-0000-0000-000000000001','legacy_unassigned','Legacy')",legacyOntology);
        db.update("INSERT INTO ontology_project_member VALUES (?,?,'EDITOR')",p2,member);
        db.update("INSERT INTO ontology_object_type(id,ontology_id,api_name,display_name,properties) VALUES (?,?,'hazard','Hazard','[{\"apiName\":\"name\",\"displayName\":\"Name\",\"type\":\"STRING\",\"required\":false}]'::jsonb)",type,o1);
        db.update("INSERT INTO ontology_object_type_version(object_type_id,version,status,revision,display_name,properties,published_at) VALUES (?,1,'PUBLISHED',4,'Hazard','[{\"apiName\":\"name\",\"displayName\":\"Name\",\"type\":\"STRING\",\"required\":false}]'::jsonb,CURRENT_TIMESTAMP)",type);
        org.flywaydb.core.Flyway.configure().dataSource(ds).schemas(schema).defaultSchema(schema).load().migrate();
        assertThat(db.queryForObject("SELECT count(*) FROM ontology_catalog WHERE owner_team_id=? AND api_name='duplicate'",Integer.class,team)).isEqualTo(2);
        assertThat(db.queryForObject("SELECT revision FROM ontology_object_type_version WHERE object_type_id=?",Integer.class,type)).isEqualTo(4);
        assertThat(db.queryForObject("SELECT status FROM ontology_object_type_version WHERE object_type_id=?",String.class,type)).isEqualTo("PUBLISHED");
        assertThat(db.queryForObject("SELECT access_level FROM ontology_intrinsic_access WHERE ontology_id=? AND account_id=?",Integer.class,o1,member)).isEqualTo(2);
        assertThat(db.queryForObject("SELECT role FROM ontology_member WHERE ontology_id=? AND account_id=?",String.class,o2,member)).isEqualTo("EDITOR");
        assertThat(db.queryForObject("SELECT count(*) FROM ontology_project_reference WHERE ontology_id IN (?,?)",Integer.class,o1,o2)).isEqualTo(2);
        assertThatThrownBy(()->db.update("UPDATE ontology_catalog SET owner_account_id=? WHERE id=?",owner,o1)).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThat(db.queryForObject("SELECT legacy_unassigned FROM ontology_catalog WHERE id=?",Boolean.class,legacyOntology)).isTrue();
        var accountsForUpgrade=new AccountService(db,passwords);var boot=new AdministratorBootstrap(accountsForUpgrade,db,"Unit123!");boot.initialize("Unit123!");
        UUID admin=db.queryForObject("SELECT id FROM ontology_account WHERE email='admin@cangling.cn'",UUID.class);
        assertThat(db.queryForObject("SELECT owner_account_id FROM ontology_catalog WHERE id=?",UUID.class,legacyOntology)).isEqualTo(admin);
        boot.initialize("");
        assertThat(db.queryForObject("SELECT owner_team_id FROM ontology_catalog WHERE id=?",UUID.class,o1)).isEqualTo(team);

    }

    @Test void independentPageRoutesRequireLoginAndPreserveTheReturnAddress() throws Exception {
        String id=UUID.randomUUID().toString();
        for(String path:List.of("/ontologies","/projects","/ontologies/"+id,"/projects/"+id,"/ontologies/"+id+"/","/projects/"+id+"/")) {
            mvc.perform(get(path).queryParam("space","personal")).andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location","/account.html?next="+java.net.URLEncoder.encode(path+"?space=personal",java.nio.charset.StandardCharsets.UTF_8)));
            mvc.perform(get(path).with(user(account().id().toString()))).andExpect(status().isOk()).andExpect(forwardedUrl("/workspace.html"));
        }
        String tabPath="/projects/"+id+"?space=personal&tab=members";
        mvc.perform(get(tabPath)).andExpect(status().is3xxRedirection()).andExpect(header().string("Location","/account.html?next="+java.net.URLEncoder.encode(tabPath,java.nio.charset.StandardCharsets.UTF_8)));
        mvc.perform(get("/projects/"+id+"?tab=settings").with(user(account().id().toString()))).andExpect(status().isOk()).andExpect(forwardedUrl("/workspace.html"));
        String ontologyTabPath="/ontologies/"+id+"?space=personal&view=permissions";
        mvc.perform(get(ontologyTabPath)).andExpect(status().is3xxRedirection()).andExpect(header().string("Location","/account.html?next="+java.net.URLEncoder.encode(ontologyTabPath,java.nio.charset.StandardCharsets.UTF_8)));
        mvc.perform(get("/workspace-router.js")).andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString("safeNext")));
        mvc.perform(get("/api/v1/ontologies")).andExpect(status().isUnauthorized());
        mvc.perform(get("/not-an-application-page").with(user(account().id().toString()))).andExpect(status().isForbidden());
    }

    @Autowired OntologyReleaseService releases;
    @Autowired cn.cangling.ontology.metadata.MetadataService metadata;
    private List<PropertyDefinition> releaseProperties(){return List.of(new PropertyDefinition("name","Name",PropertyType.STRING,false));}
    private UUID releaseOntology(AccountService.Account owner){return catalog.create(owner.id(),"release_"+UUID.randomUUID().toString().replace("-",""),"Release test",null,null,null).id();}
    @Test void changeSetPublishesCompleteImmutableManifestAndRejectsStaleBaseline() {
        var owner=account();var ontology=releaseOntology(owner);var a=metadata.createObjectType(ontology,"first","First",null,releaseProperties());
        var b=metadata.createObjectType(ontology,"second","Second",null,releaseProperties());
        var set=releases.create(ontology,owner.id(),"First release",0);UUID id=(UUID)set.get("id");
        releases.select(ontology,id,new OntologyReleaseService.Selection("OBJECT_TYPE",a.id(),1,1,1));
        releases.select(ontology,id,new OntologyReleaseService.Selection("OBJECT_TYPE",b.id(),1,1,2));
        var stale=releases.create(ontology,owner.id(),"Stale",0);
        var result=releases.publish(ontology,id,owner.id(),3);
        assertThat(result.get("number")).isEqualTo(1);
        assertThat(metadata.getVersion(ontology,a.id(),1).status()).isEqualTo(VersionStatus.PUBLISHED);
        assertThat(((Map<?,?>)result.get("manifest")).get("resources")).asList().hasSize(2);
        assertThatThrownBy(()->releases.remove(ontology,id,"OBJECT_TYPE",a.id(),4)).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        UUID staleId=(UUID)stale.get("id");releases.select(ontology,staleId,new OntologyReleaseService.Selection("OBJECT_TYPE",a.id(),1,2,1));
        assertThatThrownBy(()->releases.publish(ontology,staleId,owner.id(),2)).hasMessageContaining("baseline");
        assertThatThrownBy(()->jdbc.update("UPDATE ontology_release SET title='changed' WHERE ontology_id=?",ontology)).isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThatThrownBy(()->jdbc.update("UPDATE ontology_resource_version SET definition='{}'::jsonb WHERE ontology_id=?",ontology)).isInstanceOf(org.springframework.dao.DataAccessException.class);
    }
    @Test void failingChangeSetRollsBackEveryDraftAndResourceSnapshot() {
        var owner=account();var ontology=releaseOntology(owner);
        var a=metadata.createObjectType(ontology,"first","First",null,releaseProperties());var b=metadata.createObjectType(ontology,"second","Second",null,releaseProperties());
        releases.publishObject(ontology,owner.id(),a.id(),1,1);releases.publishObject(ontology,owner.id(),b.id(),1,1);
        var ad=metadata.createDraft(ontology,a.id(),1);var bd=metadata.createDraft(ontology,b.id(),1);
        // Both entries are selected at their current revisions; one definition is intentionally incompatible.
        var invalid=metadata.updateDraft(ontology,b.id(),2,bd.revision(),"Second",null,List.of(new PropertyDefinition("name","Name",PropertyType.INTEGER,false)));
        var c=releases.create(ontology,owner.id(),"Atomic failure",2);UUID id=(UUID)c.get("id");
        releases.select(ontology,id,new OntologyReleaseService.Selection("OBJECT_TYPE",a.id(),2,ad.revision(),1));releases.select(ontology,id,new OntologyReleaseService.Selection("OBJECT_TYPE",b.id(),2,invalid.revision(),2));
        assertThatThrownBy(()->releases.publish(ontology,id,owner.id(),3)).isInstanceOf(MetadataException.class);
        assertThat(metadata.getVersion(ontology,a.id(),2).status()).isEqualTo(VersionStatus.DRAFT);assertThat(metadata.getVersion(ontology,b.id(),2).status()).isEqualTo(VersionStatus.DRAFT);
        assertThat(releases.releases(ontology,100,0)).hasSize(2);assertThat(releases.change(ontology,id).get("status")).isEqualTo("OPEN");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ontology_resource_version WHERE ontology_id=? AND version=2",Integer.class,ontology)).isZero();
    }
    @Test void resourceAndChangeRevisionsAreCheckedAndCrossOntologySelectionIsRejected() {
        var owner=account();var ontology=releaseOntology(owner);var other=releaseOntology(owner);var type=metadata.createObjectType(ontology,"item","Item",null,releaseProperties());
        var c=releases.create(ontology,owner.id(),"Revision test",0);UUID id=(UUID)c.get("id");
        assertThatThrownBy(()->releases.publish(ontology,id,owner.id(),1)).hasMessageContaining("empty");
        assertThatThrownBy(()->releases.select(other,id,new OntologyReleaseService.Selection("OBJECT_TYPE",type.id(),1,1,1))).hasMessageContaining("not found");
        releases.select(ontology,id,new OntologyReleaseService.Selection("OBJECT_TYPE",type.id(),1,1,1));
        assertThatThrownBy(()->releases.select(ontology,id,new OntologyReleaseService.Selection("OBJECT_TYPE",type.id(),1,1,1))).hasMessageContaining("revision");
        metadata.updateDraft(ontology,type.id(),1,1,"Changed",null,releaseProperties());
        assertThatThrownBy(()->releases.publish(ontology,id,owner.id(),2)).hasMessageContaining("Resource revision");
        assertThatThrownBy(()->releases.select(ontology,id,new OntologyReleaseService.Selection("ACTION_TYPE",UUID.randomUUID(),1,1,2))).hasMessageContaining("not implemented");
    }
    @Test void linksPinOldDependenciesWhileObjectPrimaryVersionAdvances() {
        var owner=account();var ontology=releaseOntology(owner);var type=metadata.createObjectType(ontology,"item","Item",null,releaseProperties());releases.publishObject(ontology,owner.id(),type.id(),1,1);
        releases.publishLink(ontology,owner.id(),()->metadata.createLinkType(ontology,"related","Related",null,type.id(),1,type.id(),1,LinkCardinality.MANY_TO_MANY));
        var draft=metadata.createDraft(ontology,type.id(),1);releases.publishObject(ontology,owner.id(),type.id(),2,draft.revision());
        var manifest=(Map<?,?>)releases.release(ontology,3).get("manifest");assertThat(manifest.get("resources")).asList().hasSize(2);assertThat(manifest.get("dependencies")).asList().hasSize(1);
        assertThat(manifest.toString()).contains("sourceVersion=1");
    }
    @Test void releaseRoutesRequireWriteAccessCsrfAndOntologyVisibility() throws Exception {
        var owner=account();var viewer=account();var outsider=account();var ontology=releaseOntology(owner);catalog.grant(owner.id(),ontology,viewer.email(),ProjectService.Role.VIEWER);
        String base="/api/v1/ontologies/"+ontology;
        mvc.perform(get(base+"/releases").with(user(viewer.id().toString()))).andExpect(status().isOk());
        mvc.perform(post(base+"/change-sets").with(user(viewer.id().toString())).with(csrf()).contentType("application/json").content("{\"title\":\"No\",\"expectedBaseRelease\":0}")).andExpect(status().isForbidden());
        mvc.perform(post(base+"/change-sets").with(user(owner.id().toString())).contentType("application/json").content("{\"title\":\"No\",\"expectedBaseRelease\":0}")).andExpect(status().isForbidden());
        mvc.perform(get(base+"/change-sets").with(user(outsider.id().toString()))).andExpect(status().isNotFound());
        mvc.perform(post(base+"/change-sets").with(user(owner.id().toString())).with(csrf()).contentType("application/json").content("{\"title\":\"Yes\",\"expectedBaseReleaseRelease\":0}")).andExpect(status().isBadRequest());
        mvc.perform(post(base+"/change-sets").with(user(owner.id().toString())).with(csrf()).contentType("application/json").content("{\"title\":\"Yes\",\"expectedBaseRelease\":0}")).andExpect(status().isCreated());
    }

    @Test void concurrentChangeSetPublicationsHaveOneWinnerWithoutPartialSecondRelease() throws Exception {
        var owner=account();var ontology=releaseOntology(owner);var type=metadata.createObjectType(ontology,"item","Item",null,releaseProperties());
        UUID first=(UUID)releases.create(ontology,owner.id(),"First",0).get("id"),second=(UUID)releases.create(ontology,owner.id(),"Second",0).get("id");
        for(UUID change:List.of(first,second))releases.select(ontology,change,new OntologyReleaseService.Selection("OBJECT_TYPE",type.id(),1,1,1));
        var start=new java.util.concurrent.CountDownLatch(1);var pool=java.util.concurrent.Executors.newFixedThreadPool(2);
        try{
            var results=new ArrayList<java.util.concurrent.Future<Boolean>>();
            for(UUID change:List.of(first,second))results.add(pool.submit(()->{start.await();try{releases.publish(ontology,change,owner.id(),2);return true;}catch(org.springframework.web.server.ResponseStatusException error){assertThat(error.getStatusCode().value()).isEqualTo(409);return false;}}));
            start.countDown();assertThat(results.get(0).get(10,java.util.concurrent.TimeUnit.SECONDS)^results.get(1).get(10,java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            assertThat(releases.releases(ontology,100,0)).hasSize(1);
        }finally{pool.shutdownNow();}
    }

    @Test void linkDraftLifecycleKeepsStableIdentityAndImmutableHistory() {
        var owner=account();var ontology=releaseOntology(owner);var type=metadata.createObjectType(ontology,"site","Site",null,releaseProperties());releases.publishObject(ontology,owner.id(),type.id(),1,1);
        var link=metadata.createLinkTypeDraft(ontology,"related","Related",null,type.id(),1,type.id(),1,LinkCardinality.ONE_TO_ONE);
        assertThat(link.status()).isEqualTo(VersionStatus.DRAFT);assertThat(releases.releases(ontology,100,0)).hasSize(1);
        var edited=metadata.updateLinkDraft(ontology,link.id(),1,1,"Related sites","First draft",type.id(),1,type.id(),1,LinkCardinality.ONE_TO_MANY);
        assertThat(edited.revision()).isEqualTo(2);
        assertThatThrownBy(()->metadata.updateLinkDraft(ontology,link.id(),1,1,"Stale",null,type.id(),1,type.id(),1,LinkCardinality.ONE_TO_ONE)).hasMessageContaining("revision");
        releases.publishLinkVersion(ontology,owner.id(),link.id(),1,2);
        var first=metadata.getLinkVersion(ontology,link.id(),1);var draft=metadata.createLinkDraft(ontology,link.id(),1);
        assertThat(draft.version()).isEqualTo(2);assertThat(draft.displayName()).isEqualTo("Related sites");
        assertThat(metadata.getLinkType(ontology,link.id()).version()).isEqualTo(1);
        metadata.updateLinkDraft(ontology,link.id(),2,1,"Broader relations",null,type.id(),1,type.id(),1,LinkCardinality.MANY_TO_MANY);
        releases.publishLinkVersion(ontology,owner.id(),link.id(),2,2);
        assertThat(metadata.getLinkType(ontology,link.id()).apiName()).isEqualTo("related");assertThat(metadata.getLinkType(ontology,link.id()).version()).isEqualTo(2);
        assertThat(metadata.getLinkVersion(ontology,link.id(),1)).isEqualTo(first);
        assertThatThrownBy(()->metadata.updateLinkDraft(ontology,link.id(),1,3,"Forbidden",null,type.id(),1,type.id(),1,LinkCardinality.ONE_TO_ONE)).hasMessageContaining("revision");
        assertThatThrownBy(()->jdbc.update("UPDATE ontology_link_type_version SET display_name='bad' WHERE link_type_id=? AND version=1",link.id())).isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThatThrownBy(()->jdbc.update("DELETE FROM ontology_link_type_version WHERE link_type_id=? AND version=1",link.id())).isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThat(((Map<?,?>)releases.release(ontology,2).get("manifest")).toString()).contains("ONE_TO_MANY");
    }
    @Test void mixedReleasePublishesObjectDraftEndpointsBeforeRelationshipDraft() {
        var owner=account();var ontology=releaseOntology(owner);var from=metadata.createObjectType(ontology,"from_type","From",null,releaseProperties());var to=metadata.createObjectType(ontology,"to_type","To",null,releaseProperties());
        var link=metadata.createLinkTypeDraft(ontology,"connects","Connects",null,from.id(),1,to.id(),1,LinkCardinality.MANY_TO_ONE);
        assertThatThrownBy(()->releases.publishLinkVersion(ontology,owner.id(),link.id(),1,1)).hasMessageContaining("published object");
        UUID set=(UUID)releases.create(ontology,owner.id(),"Objects and relation",0).get("id");
        releases.select(ontology,set,new OntologyReleaseService.Selection("LINK_TYPE",link.id(),1,1,1));
        releases.select(ontology,set,new OntologyReleaseService.Selection("OBJECT_TYPE",from.id(),1,1,2));
        releases.select(ontology,set,new OntologyReleaseService.Selection("OBJECT_TYPE",to.id(),1,1,3));
        var result=releases.publish(ontology,set,owner.id(),4);var manifest=(Map<?,?>)result.get("manifest");
        assertThat(manifest.get("resources")).asList().hasSize(3);assertThat(manifest.get("dependencies")).asList().hasSize(2);
        assertThat(metadata.getLinkVersion(ontology,link.id(),1).status()).isEqualTo(VersionStatus.PUBLISHED);
        assertThat(metadata.getVersion(ontology,from.id(),1).status()).isEqualTo(VersionStatus.PUBLISHED);
    }
    @Test void incompatibleLinkPublicationRollsBackObjectPublicationAndPreservesRelease() {
        var owner=account();var ontology=releaseOntology(owner);var type=metadata.createObjectType(ontology,"site","Site",null,releaseProperties());releases.publishObject(ontology,owner.id(),type.id(),1,1);
        var link=releases.publishLink(ontology,owner.id(),()->metadata.createLinkType(ontology,"related","Related",null,type.id(),1,type.id(),1,LinkCardinality.MANY_TO_MANY));
        metadata.createDraft(ontology,type.id(),1);metadata.createLinkDraft(ontology,link.id(),1);
        metadata.updateLinkDraft(ontology,link.id(),2,1,"Narrow relation",null,type.id(),2,type.id(),2,LinkCardinality.ONE_TO_ONE);
        UUID set=(UUID)releases.create(ontology,owner.id(),"Must rollback",2).get("id");
        releases.select(ontology,set,new OntologyReleaseService.Selection("OBJECT_TYPE",type.id(),2,1,1));releases.select(ontology,set,new OntologyReleaseService.Selection("LINK_TYPE",link.id(),2,2,2));
        assertThatThrownBy(()->releases.publish(ontology,set,owner.id(),3)).hasMessageContaining("narrowed");
        assertThat(metadata.getVersion(ontology,type.id(),2).status()).isEqualTo(VersionStatus.DRAFT);assertThat(metadata.getVersion(ontology,type.id(),2).revision()).isEqualTo(1);
        assertThat(metadata.getLinkVersion(ontology,link.id(),2).status()).isEqualTo(VersionStatus.DRAFT);assertThat(releases.releases(ontology,100,0)).hasSize(2);
        metadata.updateLinkDraft(ontology,link.id(),2,2,"Compatible",null,type.id(),2,type.id(),2,LinkCardinality.MANY_TO_MANY);
        assertThatThrownBy(()->releases.publish(ontology,set,owner.id(),3)).hasMessageContaining("Resource revision");
        releases.select(ontology,set,new OntologyReleaseService.Selection("LINK_TYPE",link.id(),2,3,3));releases.publish(ontology,set,owner.id(),4);
        var manifest=(Map<?,?>)releases.release(ontology,3).get("manifest");assertThat(manifest.toString()).contains("sourceVersion=2");
        assertThat(((Map<?,?>)releases.release(ontology,2).get("manifest")).toString()).contains("sourceVersion=1");
    }
    @Test void linkVersionRoutesEnforceReadOnlyCsrfAndCrossOntologyIsolation() throws Exception {
        var owner=account();var viewer=account();var ontology=releaseOntology(owner);var other=releaseOntology(owner);catalog.grant(owner.id(),ontology,viewer.email(),ProjectService.Role.VIEWER);
        var type=metadata.createObjectType(ontology,"site","Site",null,releaseProperties());var link=metadata.createLinkTypeDraft(ontology,"related","Related",null,type.id(),1,type.id(),1,LinkCardinality.ONE_TO_ONE);
        String base="/api/v1/ontologies/"+ontology+"/link-types/"+link.id();
        mvc.perform(get(base+"/versions").with(user(viewer.id().toString()))).andExpect(status().isOk()).andExpect(jsonPath("$[0].status").value("DRAFT"));
        mvc.perform(get("/api/v1/ontologies/"+other+"/link-types/"+link.id()+"/versions/1").with(user(owner.id().toString()))).andExpect(status().isNotFound());
        for(String suffix:List.of("/drafts","/versions/1/publish"))mvc.perform(post(base+suffix).with(user(viewer.id().toString())).with(csrf()).contentType("application/json").content("{\"expectedRevision\":1}")).andExpect(status().isForbidden());
        mvc.perform(put(base+"/versions/1").with(user(viewer.id().toString())).with(csrf()).contentType("application/json").content("{}")).andExpect(status().isForbidden());
        mvc.perform(post(base+"/versions/1/publish").with(user(owner.id().toString())).contentType("application/json").content("{\"expectedRevision\":1}")).andExpect(status().isForbidden());
        assertThatThrownBy(()->metadata.createLinkTypeDraft(other,"foreign","Foreign",null,type.id(),1,type.id(),1,LinkCardinality.ONE_TO_ONE)).hasMessageContaining("not found");
        assertThatThrownBy(()->metadata.createLinkDraft(ontology,link.id(),1)).hasMessageContaining("initial draft");
    }
    @Test void concurrentLinkDraftCreationAndEditsHaveOneWinner() throws Exception {
        var owner=account();var ontology=releaseOntology(owner);var type=metadata.createObjectType(ontology,"site","Site",null,releaseProperties());releases.publishObject(ontology,owner.id(),type.id(),1,1);
        var link=releases.publishLink(ontology,owner.id(),()->metadata.createLinkType(ontology,"related","Related",null,type.id(),1,type.id(),1,LinkCardinality.ONE_TO_ONE));
        var pool=java.util.concurrent.Executors.newFixedThreadPool(2);
        try{
            var start=new java.util.concurrent.CountDownLatch(1);var results=new ArrayList<java.util.concurrent.Future<Boolean>>();
            for(int i=0;i<2;i++)results.add(pool.submit(()->{start.await();try{metadata.createLinkDraft(ontology,link.id(),1);return true;}catch(MetadataException ex){assertThat(ex.kind()).isEqualTo(MetadataException.Kind.CONFLICT);return false;}}));
            start.countDown();assertThat(results.get(0).get(10,java.util.concurrent.TimeUnit.SECONDS)^results.get(1).get(10,java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            var editStart=new java.util.concurrent.CountDownLatch(1);results.clear();
            for(int i=0;i<2;i++)results.add(pool.submit(()->{editStart.await();try{metadata.updateLinkDraft(ontology,link.id(),2,1,"Edited",null,type.id(),1,type.id(),1,LinkCardinality.MANY_TO_ONE);return true;}catch(MetadataException ex){assertThat(ex.kind()).isEqualTo(MetadataException.Kind.CONFLICT);return false;}}));
            editStart.countDown();assertThat(results.get(0).get(10,java.util.concurrent.TimeUnit.SECONDS)^results.get(1).get(10,java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            assertThat(metadata.listLinkVersions(ontology,link.id(),100,0)).hasSize(2);assertThat(metadata.getLinkVersion(ontology,link.id(),2).revision()).isEqualTo(2);
        }finally{pool.shutdownNow();}
    }

    @Test void reusedResourceVersionUsesItsOriginalSealedSnapshot() throws Exception {
        var owner=account();var ontology=releaseOntology(owner);var type=metadata.createObjectType(ontology,"site","Site",null,releaseProperties());metadata.publish(ontology,type.id(),1,1);
        var sealed=Map.of("apiName","site","displayName","Site","version",1,"revision",2,"status","PUBLISHED","properties",releaseProperties());
        jdbc.update("INSERT INTO ontology_resource_version(ontology_id,kind,resource_id,version,definition) VALUES (?,'OBJECT_TYPE',?,1,?::jsonb)",ontology,type.id(),payload(sealed));
        UUID set=(UUID)releases.create(ontology,owner.id(),"Reuse snapshot",0).get("id");releases.select(ontology,set,new OntologyReleaseService.Selection("OBJECT_TYPE",type.id(),1,2,1));
        var result=releases.publish(ontology,set,owner.id(),2);var manifest=(Map<?,?>)result.get("manifest");var entry=(Map<?,?>)((List<?>)manifest.get("resources")).get(0);
        JsonNode actualSnapshot=json.valueToTree(entry.get("definition"));assertThat(actualSnapshot).isEqualTo(json.valueToTree(sealed));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ontology_resource_version WHERE ontology_id=?",Integer.class,ontology)).isEqualTo(1);
    }

    @Test void objectIconPersistsAndUsesOptimisticRevisionWithoutChangingSchemaVersions() throws Exception {
        var owner=account();var ontology=releaseOntology(owner);var type=metadata.createObjectType(ontology,"site","Site",null,releaseProperties());
        String base="/api/v1/ontologies/"+ontology+"/object-types/"+type.id()+"/presentation";
        mvc.perform(get(base).with(user(owner.id().toString()))).andExpect(status().isOk()).andExpect(jsonPath("$.icon").value("diamond")).andExpect(jsonPath("$.revision").value(0));
        mvc.perform(put(base).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content("{\"icon\":\"pin\",\"expectedRevision\":0}")).andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(1));
        mvc.perform(put(base).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content("{\"icon\":\"task\",\"expectedRevision\":0}")).andExpect(status().isConflict());
        mvc.perform(put(base).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content("{\"icon\":\"task\",\"expectedRevision\":1}")).andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(2));
        mvc.perform(get(base).with(user(owner.id().toString()))).andExpect(jsonPath("$.icon").value("task"));
        mvc.perform(get("/api/v1/ontologies/"+ontology+"/object-type-presentations").with(user(owner.id().toString()))).andExpect(jsonPath("$[0].objectTypeId").value(type.id().toString()));
        assertThat(metadata.getVersion(ontology,type.id(),1).revision()).isEqualTo(1);assertThat(releases.releases(ontology,100,0)).isEmpty();
    }
    @Test void objectIconRejectsReadonlyCrossScopeUnknownIconsAndMissingCsrf() throws Exception {
        var owner=account();var viewer=account();var ontology=releaseOntology(owner);var other=releaseOntology(owner);catalog.grant(owner.id(),ontology,viewer.email(),ProjectService.Role.VIEWER);
        var type=metadata.createObjectType(ontology,"site","Site",null,releaseProperties());String path="/api/v1/ontologies/"+ontology+"/object-types/"+type.id()+"/presentation";
        mvc.perform(get(path).with(user(viewer.id().toString()))).andExpect(status().isOk());
        mvc.perform(put(path).with(user(viewer.id().toString())).with(csrf()).contentType("application/json").content("{\"icon\":\"pin\",\"expectedRevision\":0}")).andExpect(status().isForbidden());
        mvc.perform(put(path).with(user(owner.id().toString())).contentType("application/json").content("{\"icon\":\"pin\",\"expectedRevision\":0}")).andExpect(status().isForbidden());
        mvc.perform(put(path).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content("{\"icon\":\"<svg/onload=alert(1)>\",\"expectedRevision\":0}")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/ontologies/"+other+"/object-types/"+type.id()+"/presentation").with(user(owner.id().toString()))).andExpect(status().isNotFound());
    }

    @Test void canvasLayoutPersistsWithRevisionAndAccessChecks() throws Exception {
        var owner=account();var viewer=account();var outsider=account();var ontology=releaseOntology(owner);
        catalog.grant(owner.id(),ontology,viewer.email(),ProjectService.Role.VIEWER);
        String path="/api/v1/ontologies/"+ontology+"/canvas-layout";
        String body="{\"layout\":{\"positions\":{},\"view\":{\"x\":24,\"y\":-40,\"scale\":1.2}},\"expectedRevision\":0}";
        mvc.perform(get(path).with(user(owner.id().toString()))).andExpect(jsonPath("$.revision").value(0));
        mvc.perform(put(path).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(body)).andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(1));
        mvc.perform(get(path).with(user(viewer.id().toString()))).andExpect(jsonPath("$.layout.view.x").value(24)).andExpect(jsonPath("$.layout.view.scale").value(1.2));
        mvc.perform(put(path).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(body)).andExpect(status().isConflict());
        mvc.perform(put(path).with(user(viewer.id().toString())).with(csrf()).contentType("application/json").content(body)).andExpect(status().isForbidden());
        mvc.perform(put(path).with(user(owner.id().toString())).contentType("application/json").content(body)).andExpect(status().isForbidden());
        mvc.perform(get(path).with(user(outsider.id().toString()))).andExpect(status().isNotFound());
        mvc.perform(put(path).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(body.replace("1.2","20"))).andExpect(status().isBadRequest());
        assertThat(releases.releases(ontology,100,0)).isEmpty();
    }

    @Test void environmentalIconsPersistAcrossAllSupportedChoices() throws Exception {
        var owner=account();var ontology=releaseOntology(owner);var type=metadata.createObjectType(ontology,"site","Site",null,releaseProperties());
        String path="/api/v1/ontologies/"+ontology+"/object-types/"+type.id()+"/presentation";int revision=0;
        for(String icon:List.of("leaf","tree","water","wind","recycle","solar","factory","fish")){
            mvc.perform(put(path).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(payload(Map.of("icon",icon,"expectedRevision",revision++)))).andExpect(status().isOk()).andExpect(jsonPath("$.icon").value(icon));
            mvc.perform(get(path).with(user(owner.id().toString()))).andExpect(jsonPath("$.icon").value(icon));
        }
    }

    @Test void projectDataSpacesPinReleasesAndUpgradeIndependently() throws Exception {
        var owner=account();var ontology=releaseOntology(owner);var type=metadata.createObjectType(ontology,"site","Site",null,releaseProperties());
        releases.publishObject(ontology,owner.id(),type.id(),1,1);
        var one=projects.create(owner.id(),"One",null);var two=projects.create(owner.id(),"Two",null);
        catalog.reference(owner.id(),one.id(),ontology);catalog.reference(owner.id(),two.id(),ontology);
        UUID first=jdbc.queryForObject("SELECT id FROM ontology_data_space WHERE project_id=?",UUID.class,one.id());
        assertThat(first).isNotEqualTo(jdbc.queryForObject("SELECT id FROM ontology_data_space WHERE project_id=?",UUID.class,two.id()));
        metadata.createDraft(ontology,type.id(),1);releases.publishObject(ontology,owner.id(),type.id(),2,1);
        String base="/api/v1/projects/"+one.id()+"/runtime",path=base+"/bindings/"+ontology;
        mvc.perform(get(base).with(user(owner.id().toString()))).andExpect(jsonPath("$.bindings[0].release_number").value(1));
        mvc.perform(get(path+"/manifest").with(user(owner.id().toString()))).andExpect(jsonPath("$.number").value(1));
        mvc.perform(put(path).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content("{\"releaseNumber\":2,\"expectedRevision\":1}")).andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(2));
        mvc.perform(get(path+"/manifest").with(user(owner.id().toString()))).andExpect(jsonPath("$.number").value(2));
        assertThat(jdbc.queryForObject("SELECT release_number FROM ontology_project_binding WHERE project_id=? AND ontology_id=?",Integer.class,two.id(),ontology)).isEqualTo(1);
        mvc.perform(put(path).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content("{\"releaseNumber\":2,\"expectedRevision\":1}")).andExpect(status().isConflict());
        mvc.perform(put(path).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content("{\"releaseNumber\":1,\"expectedRevision\":2}")).andExpect(status().isConflict());
    }
    @Test void runtimeBindingsEnforceProjectScopeCsrfAndReferenceLifecycle() throws Exception {
        var owner=account();var modelOwner=account();var viewer=account();var editor=account();var outsider=account();var ontology=releaseOntology(modelOwner);
        var type=metadata.createObjectType(ontology,"site","Site",null,releaseProperties());releases.publishObject(ontology,modelOwner.id(),type.id(),1,1);
        var project=projects.create(owner.id(),"Consumer",null);catalog.share(modelOwner.id(),ontology,project.id());catalog.reference(owner.id(),project.id(),ontology);
        projects.addMember(owner.id(),project.id(),viewer.email(),ProjectService.Role.VIEWER);projects.addMember(owner.id(),project.id(),editor.email(),ProjectService.Role.EDITOR);
        String base="/api/v1/projects/"+project.id()+"/runtime",path=base+"/bindings/"+ontology,body="{\"releaseNumber\":1,\"expectedRevision\":1}";
        mvc.perform(get(base).with(user(viewer.id().toString()))).andExpect(status().isOk());
        mvc.perform(get(base).with(user(outsider.id().toString()))).andExpect(status().isNotFound());
        for(var member:List.of(viewer,editor))mvc.perform(put(path).with(user(member.id().toString())).with(csrf()).contentType("application/json").content(body)).andExpect(status().isForbidden());
        mvc.perform(put(path).with(user(owner.id().toString())).contentType("application/json").content(body)).andExpect(status().isForbidden());
        mvc.perform(put(path).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(body.replace(":1,",":999,"))).andExpect(status().isNotFound());
        // Project owners can manage bindings without gaining ontology schema editing access.
        mvc.perform(put(path).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(body)).andExpect(status().isOk());
        UUID space=jdbc.queryForObject("SELECT id FROM ontology_data_space WHERE project_id=?",UUID.class,project.id());
        catalog.revoke(modelOwner.id(),ontology,project.id());
        mvc.perform(get(path+"/manifest").with(user(owner.id().toString()))).andExpect(status().isNotFound());
        assertThat(jdbc.queryForObject("SELECT active FROM ontology_project_binding WHERE project_id=? AND ontology_id=?",Boolean.class,project.id(),ontology)).isFalse();
        catalog.share(modelOwner.id(),ontology,project.id());catalog.reference(owner.id(),project.id(),ontology);
        assertThat(jdbc.queryForObject("SELECT id FROM ontology_data_space WHERE project_id=?",UUID.class,project.id())).isEqualTo(space);
        mvc.perform(get(path+"/manifest").with(user(owner.id().toString()))).andExpect(jsonPath("$.number").value(1));
        catalog.unreference(owner.id(),project.id(),ontology);projects.delete(owner.id(),project.id());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ontology_data_space WHERE id=?",Integer.class,space)).isZero();
    }
    @Test void unpublishedBindingsRequireExplicitFirstReleaseSelection() throws Exception {
        var owner=account();var project=projects.create(owner.id(),"New runtime",null);var ontology=projects.createOntology(owner.id(),project.id(),"initial","Initial");
        String path="/api/v1/projects/"+project.id()+"/runtime/bindings/"+ontology.id();
        mvc.perform(get(path+"/manifest").with(user(owner.id().toString()))).andExpect(status().isConflict());
        var type=metadata.createObjectType(ontology.id(),"site","Site",null,releaseProperties());releases.publishObject(ontology.id(),owner.id(),type.id(),1,1);
        mvc.perform(get(path+"/manifest").with(user(owner.id().toString()))).andExpect(status().isConflict());
        mvc.perform(put(path).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content("{\"releaseNumber\":1,\"expectedRevision\":1}")).andExpect(status().isOk());
    }

    private String objectsPath(UUID project,UUID ontology,UUID type){return "/api/v1/projects/"+project+"/runtime/bindings/"+ontology+"/object-types/"+type+"/objects";}
    @Test void objectInstancesPersistFilterAndStayIsolatedByProjectAndPinnedModel() throws Exception {
        var owner=account();var ontology=releaseOntology(owner);var type=metadata.createObjectType(ontology,"site","Site",null,releaseProperties());releases.publishObject(ontology,owner.id(),type.id(),1,1);
        var one=projects.create(owner.id(),"Instances One",null);var two=projects.create(owner.id(),"Instances Two",null);catalog.reference(owner.id(),one.id(),ontology);catalog.reference(owner.id(),two.id(),ontology);
        String path=objectsPath(one.id(),ontology,type.id());String body=payload(Map.of("objectKey","A001","properties",Map.of("name","Station"),"expectedBindingRevision",1));
        var result=mvc.perform(post(path).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(body)).andExpect(status().isCreated()).andExpect(jsonPath("$.type_version").value(1)).andReturn();
        String id=json.readTree(result.getResponse().getContentAsString()).get("id").asText();
        mvc.perform(get(path+"/"+id).with(user(owner.id().toString()))).andExpect(jsonPath("$.properties.name").value("Station"));
        mvc.perform(get(path).param("property","name").param("value","Station").with(user(owner.id().toString()))).andExpect(jsonPath("$.length()").value(1));
        mvc.perform(get(path).param("objectKey","missing").with(user(owner.id().toString()))).andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get(path).param("limit","1").param("offset","1").with(user(owner.id().toString()))).andExpect(jsonPath("$.length()").value(0));
        mvc.perform(post(path).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(body)).andExpect(status().isConflict());
        String other=objectsPath(two.id(),ontology,type.id());
        mvc.perform(get(other+"/"+id).with(user(owner.id().toString()))).andExpect(status().isNotFound());
        mvc.perform(post(other).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(body)).andExpect(status().isCreated());
        metadata.createDraft(ontology,type.id(),1);releases.publishObject(ontology,owner.id(),type.id(),2,1);
        mvc.perform(put("/api/v1/projects/"+one.id()+"/runtime/bindings/"+ontology).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content("{\"releaseNumber\":2,\"expectedRevision\":1}")).andExpect(status().isOk());
        assertThat(failure(()->projects.delete(owner.id(),one.id()))).isEqualTo(409);
        catalog.unreference(owner.id(),one.id(),ontology);mvc.perform(get(path).with(user(owner.id().toString()))).andExpect(status().isNotFound());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ontology_object_instance WHERE id=?",Integer.class,UUID.fromString(id))).isEqualTo(1);
    }
    @Test void objectInstanceAccessUsesProjectRoleAndRequiresBoundPublishedTypeAndCsrf() throws Exception {
        var modelOwner=account();var owner=account();var editor=account();var viewer=account();var outsider=account();var ontology=releaseOntology(modelOwner);
        var type=metadata.createObjectType(ontology,"site","Site",null,releaseProperties());releases.publishObject(ontology,modelOwner.id(),type.id(),1,1);
        var project=projects.create(owner.id(),"Operational",null);catalog.share(modelOwner.id(),ontology,project.id());catalog.reference(owner.id(),project.id(),ontology);
        projects.addMember(owner.id(),project.id(),editor.email(),ProjectService.Role.EDITOR);projects.addMember(owner.id(),project.id(),viewer.email(),ProjectService.Role.VIEWER);
        String path=objectsPath(project.id(),ontology,type.id()),body=payload(Map.of("objectKey","A","properties",Map.of("name","Site"),"expectedBindingRevision",1));
        mvc.perform(post(path).with(user(editor.id().toString())).with(csrf()).contentType("application/json").content(body)).andExpect(status().isCreated());
        mvc.perform(get(path).with(user(viewer.id().toString()))).andExpect(status().isOk());
        mvc.perform(post(path).with(user(viewer.id().toString())).with(csrf()).contentType("application/json").content(body)).andExpect(status().isForbidden());
        mvc.perform(get(path).with(user(outsider.id().toString()))).andExpect(status().isNotFound());
        mvc.perform(post(path).with(user(owner.id().toString())).contentType("application/json").content(body)).andExpect(status().isForbidden());
        var draft=metadata.createObjectType(ontology,"new_type","Not in pinned release",null,releaseProperties());
        mvc.perform(get(objectsPath(project.id(),ontology,draft.id())).with(user(owner.id().toString()))).andExpect(status().isNotFound());
        mvc.perform(post(path).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(body.replace("Revision\":1","Revision\":99"))).andExpect(status().isConflict());
        mvc.perform(get(path).param("property","unknown").param("value","x").with(user(owner.id().toString()))).andExpect(status().isBadRequest());
    }
    @Test void objectInstanceValidationCoversScalarTypesRequiredUnknownAndRangeErrors() throws Exception {
        var owner=account();var ontology=releaseOntology(owner);var fields=new ArrayList<PropertyDefinition>();
        for(var type:PropertyType.values())fields.add(new PropertyDefinition(type.name().toLowerCase(),type.name(),type,true));
        var type=metadata.createObjectType(ontology,"typed","Typed",null,fields);releases.publishObject(ontology,owner.id(),type.id(),1,1);var project=projects.create(owner.id(),"Typed",null);catalog.reference(owner.id(),project.id(),ontology);
        String path=objectsPath(project.id(),ontology,type.id());
        Map<String,Object> valid=new LinkedHashMap<>(Map.of("attachment","https://example.com/image.png","text","Long text","string","value","boolean",false,"integer",42,"long",Long.MAX_VALUE,"decimal",1.25,"date","2026-12-01","timestamp","2026-12-01T10:00:00+08:00"));
        mvc.perform(post(path).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(payload(Map.of("objectKey","valid","properties",valid,"expectedBindingRevision",1)))).andExpect(status().isCreated());
        for(var bad:List.<Map.Entry<String,Object>>of(Map.entry("string",12),Map.entry("text",12),Map.entry("attachment","javascript:alert(1)"),Map.entry("boolean","true"),Map.entry("integer",2147483648L),Map.entry("long",1.2),Map.entry("decimal","1.2"),Map.entry("date","2026-02-30"),Map.entry("timestamp","2026-12-01T10:00:00"),Map.entry("unknown","x"))){
            var values=new LinkedHashMap<>(valid);values.put(bad.getKey(),bad.getValue());
            mvc.perform(post(path).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(payload(Map.of("objectKey",UUID.randomUUID().toString(),"properties",values,"expectedBindingRevision",1)))).andExpect(status().isBadRequest());
        }
        valid.remove("string");mvc.perform(post(path).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(payload(Map.of("objectKey","missing","properties",valid,"expectedBindingRevision",1)))).andExpect(status().isBadRequest());
    }

    @Test void objectEditsValidateScopeRoleAndRevisionWithoutChangingIdentity() throws Exception {
        var owner=account();var viewer=account();var editor=account();var ontology=releaseOntology(owner);var type=metadata.createObjectType(ontology,"site","Site",null,releaseProperties());releases.publishObject(ontology,owner.id(),type.id(),1,1);
        var project=projects.create(owner.id(),"Editable objects",null);var other=projects.create(owner.id(),"Other space",null);catalog.reference(owner.id(),project.id(),ontology);catalog.reference(owner.id(),other.id(),ontology);
        projects.addMember(owner.id(),project.id(),viewer.email(),ProjectService.Role.VIEWER);projects.addMember(owner.id(),project.id(),editor.email(),ProjectService.Role.EDITOR);
        String base=objectsPath(project.id(),ontology,type.id());
        var created=mvc.perform(post(base).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(payload(Map.of("objectKey","A001","properties",Map.of("name","Before"),"expectedBindingRevision",1)))).andExpect(status().isCreated()).andReturn();
        String id=json.readTree(created.getResponse().getContentAsString()).get("id").asText(),path=base+"/"+id,body=payload(Map.of("properties",Map.of("name","After"),"expectedRevision",1,"expectedBindingRevision",1));
        mvc.perform(put(path).with(user(viewer.id().toString())).with(csrf()).contentType("application/json").content(body)).andExpect(status().isForbidden());
        mvc.perform(put(path).with(user(editor.id().toString())).contentType("application/json").content(body)).andExpect(status().isForbidden());
        mvc.perform(put(objectsPath(other.id(),ontology,type.id())+"/"+id).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(body)).andExpect(status().isNotFound());
        mvc.perform(put(path).with(user(editor.id().toString())).with(csrf()).contentType("application/json").content(body)).andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(2)).andExpect(jsonPath("$.object_key").value("A001")).andExpect(jsonPath("$.id").value(id));
        mvc.perform(put(path).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(body)).andExpect(status().isConflict());
        mvc.perform(put(path).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(payload(Map.of("properties",Map.of("unknown","x"),"expectedRevision",2,"expectedBindingRevision",1)))).andExpect(status().isBadRequest());
        mvc.perform(get(path).with(user(viewer.id().toString()))).andExpect(jsonPath("$.properties.name").value("After")).andExpect(jsonPath("$.type_version").value(1));
    }

    @Test void compatibleUpgradeMigratesDataAtomicallyAndRejectsStaleEditsAndDowngrade() throws Exception {
        var owner=account();var ontology=releaseOntology(owner);var type=metadata.createObjectType(ontology,"site","Site",null,releaseProperties());releases.publishObject(ontology,owner.id(),type.id(),1,1);
        var project=projects.create(owner.id(),"Upgrade with data",null);catalog.reference(owner.id(),project.id(),ontology);String base="/api/v1/projects/"+project.id()+"/runtime/bindings/"+ontology;
        String objects=objectsPath(project.id(),ontology,type.id());
        var created=mvc.perform(post(objects).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(payload(Map.of("objectKey","A1","properties",Map.of("name","Preserved"),"expectedBindingRevision",1)))).andExpect(status().isCreated()).andReturn();
        String id=json.readTree(created.getResponse().getContentAsString()).get("id").asText();
        metadata.createDraft(ontology,type.id(),1);var fields=new ArrayList<>(releaseProperties());fields.add(new PropertyDefinition("status","Status",PropertyType.STRING,false));metadata.updateDraft(ontology,type.id(),2,1,"Site",null,fields);releases.publishObject(ontology,owner.id(),type.id(),2,2);
        mvc.perform(get(base+"/upgrade-preview").param("releaseNumber","2").with(user(owner.id().toString()))).andExpect(jsonPath("$.objectCount").value(1)).andExpect(jsonPath("$.compatible").value(true));
        mvc.perform(put(base).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content("{\"releaseNumber\":2,\"expectedRevision\":1}")).andExpect(status().isOk());
        mvc.perform(get(objects+"/"+id).with(user(owner.id().toString()))).andExpect(jsonPath("$.id").value(id)).andExpect(jsonPath("$.properties.name").value("Preserved")).andExpect(jsonPath("$.type_version").value(2)).andExpect(jsonPath("$.revision").value(2));
        mvc.perform(get(base+"/upgrades").with(user(owner.id().toString()))).andExpect(jsonPath("$[0].object_count").value(1));
        mvc.perform(put(objects+"/"+id).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(payload(Map.of("properties",Map.of("name","stale"),"expectedRevision",1,"expectedBindingRevision",2)))).andExpect(status().isConflict());
        mvc.perform(put(base).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content("{\"releaseNumber\":1,\"expectedRevision\":2}")).andExpect(status().isConflict());
    }
    @Test void failedUpgradeLeavesBindingObjectsAndHistoryUnchanged() throws Exception {
        var owner=account();var ontology=releaseOntology(owner);var type=metadata.createObjectType(ontology,"site","Site",null,releaseProperties());releases.publishObject(ontology,owner.id(),type.id(),1,1);
        var project=projects.create(owner.id(),"Invalid data",null);catalog.reference(owner.id(),project.id(),ontology);
        String objects=objectsPath(project.id(),ontology,type.id());mvc.perform(post(objects).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(payload(Map.of("objectKey","A1","properties",Map.of("name","Valid"),"expectedBindingRevision",1)))).andExpect(status().isCreated());
        // Simulate legacy invalid data bypassing the application validator.
        jdbc.update("UPDATE ontology_object_instance SET properties='{\"name\":123}'::jsonb WHERE data_space_id=(SELECT id FROM ontology_data_space WHERE project_id=?)",project.id());
        metadata.createDraft(ontology,type.id(),1);releases.publishObject(ontology,owner.id(),type.id(),2,1);
        String base="/api/v1/projects/"+project.id()+"/runtime/bindings/"+ontology;
        mvc.perform(put(base).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content("{\"releaseNumber\":2,\"expectedRevision\":1}")).andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("SELECT release_number FROM ontology_project_binding WHERE project_id=? AND ontology_id=?",Integer.class,project.id(),ontology)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT revision FROM ontology_object_instance WHERE data_space_id=(SELECT id FROM ontology_data_space WHERE project_id=?)",Long.class,project.id())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ontology_binding_upgrade WHERE project_id=?",Integer.class,project.id())).isZero();
    }

    @Test void enumUpgradeRequiresExplicitMappingsAndPreservesLegacyValuesInAudit() throws Exception {
        var owner=account();var viewer=account();var ontology=releaseOntology(owner);
        var type=metadata.createObjectType(ontology,"task","Task",null,List.of(new PropertyDefinition("status","状态",PropertyType.STRING,false)));
        releases.publishObject(ontology,owner.id(),type.id(),1,1);
        var project=projects.create(owner.id(),"Enums",null);catalog.reference(owner.id(),project.id(),ontology);projects.addMember(owner.id(),project.id(),viewer.email(),ProjectService.Role.VIEWER);
        String objects=objectsPath(project.id(),ontology,type.id()),base="/api/v1/projects/"+project.id()+"/runtime/bindings/"+ontology;
        var created=mvc.perform(post(objects).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(payload(Map.of("objectKey","A1","properties",Map.of("status","待执行"),"expectedBindingRevision",1)))).andExpect(status().isCreated()).andReturn();
        String id=result(created).path("id").asText();
        metadata.createDraft(ontology,type.id(),1);
        var options=List.of(new PropertyDefinition.EnumOption("pending","待执行"),new PropertyDefinition.EnumOption("done","已完成"));
        metadata.updateDraft(ontology,type.id(),2,1,"Task",null,List.of(new PropertyDefinition("status","状态",PropertyType.STRING,false,options)));
        releases.publishObject(ontology,owner.id(),type.id(),2,2);
        mvc.perform(get(base+"/upgrade-preview").param("releaseNumber","2").with(user(owner.id().toString()))).andExpect(status().isOk()).andExpect(jsonPath("$.compatible").value(false)).andExpect(jsonPath("$.enumIssues[0].fromValue").value("待执行")).andExpect(jsonPath("$.enumIssues[0].count").value(1));
        var body=new HashMap<String,Object>();body.put("releaseNumber",2);body.put("expectedRevision",1);
        mvc.perform(put(base).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(payload(body))).andExpect(status().isConflict());
        body.put("enumMappings",List.of(Map.of("objectTypeId",type.id(),"property","status","fromValue","待执行","toValue","invalid")));
        mvc.perform(put(base).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(payload(body))).andExpect(status().isBadRequest());
        mvc.perform(get(objects+"/"+id).with(user(owner.id().toString()))).andExpect(jsonPath("$.properties.status").value("待执行")).andExpect(jsonPath("$.revision").value(1));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ontology_binding_upgrade WHERE project_id=?",Integer.class,project.id())).isZero();
        body.put("enumMappings",List.of(Map.of("objectTypeId",type.id(),"property","status","fromValue","待执行","toValue","pending")));
        mvc.perform(post(base+"/upgrade-preview").with(user(viewer.id().toString())).with(csrf()).contentType("application/json").content(payload(body))).andExpect(status().isForbidden());
        mvc.perform(post(base+"/upgrade-preview").with(user(owner.id().toString())).contentType("application/json").content(payload(body))).andExpect(status().isForbidden());
        mvc.perform(post(base+"/upgrade-preview").with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(payload(body))).andExpect(status().isOk()).andExpect(jsonPath("$.compatible").value(true));
        mvc.perform(put(base).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(payload(body))).andExpect(status().isOk());
        mvc.perform(get(objects+"/"+id).with(user(owner.id().toString()))).andExpect(jsonPath("$.id").value(id)).andExpect(jsonPath("$.properties.status").value("pending")).andExpect(jsonPath("$.type_version").value(2)).andExpect(jsonPath("$.revision").value(2));
        assertThat(jdbc.queryForObject("SELECT before_state->0->'properties'->>'status' FROM ontology_binding_upgrade WHERE project_id=?",String.class,project.id())).isEqualTo("待执行");
        mvc.perform(put(objects+"/"+id).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(payload(Map.of("properties",Map.of("status","bad"),"expectedRevision",2,"expectedBindingRevision",2)))).andExpect(status().isBadRequest());
        mvc.perform(put(objects+"/"+id).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(payload(Map.of("properties",Map.of("status","done"),"expectedRevision",2,"expectedBindingRevision",2)))).andExpect(status().isOk()).andExpect(jsonPath("$.properties.status").value("done"));
        mvc.perform(post(objects).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(payload(Map.of("objectKey","A2","properties",Map.of("status","bad"),"expectedBindingRevision",2)))).andExpect(status().isBadRequest());
        mvc.perform(post(objects).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(payload(Map.of("objectKey","A2","properties",Map.of(),"expectedBindingRevision",2)))).andExpect(status().isCreated());
        // Removing an unused option is safe, but removing a used option requires another explicit mapping.
        metadata.createDraft(ontology,type.id(),2);metadata.updateDraft(ontology,type.id(),3,1,"Task",null,List.of(new PropertyDefinition("status","状态",PropertyType.STRING,false,List.of(options.get(1)))));releases.publishObject(ontology,owner.id(),type.id(),3,2);
        mvc.perform(get(base+"/upgrade-preview").param("releaseNumber","3").with(user(owner.id().toString()))).andExpect(jsonPath("$.compatible").value(true));
        mvc.perform(put(base).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(payload(Map.of("releaseNumber",3,"expectedRevision",2)))).andExpect(status().isOk());
        metadata.createDraft(ontology,type.id(),3);metadata.updateDraft(ontology,type.id(),4,1,"Task",null,List.of(new PropertyDefinition("status","状态",PropertyType.STRING,false,List.of(options.get(0)))));releases.publishObject(ontology,owner.id(),type.id(),4,2);
        mvc.perform(get(base+"/upgrade-preview").param("releaseNumber","4").with(user(owner.id().toString()))).andExpect(jsonPath("$.compatible").value(false)).andExpect(jsonPath("$.enumIssues[0].fromValue").value("done"));
    }

    @Test void stringLengthAndLongTextPersistAndUpgradeSafely() throws Exception {
        var owner=account();var ontology=releaseOntology(owner);
        var fields=List.of(new PropertyDefinition("name","Name",PropertyType.STRING,false,List.of(),3),new PropertyDefinition("notes","Notes",PropertyType.TEXT,false));
        var type=metadata.createObjectType(ontology,"text_test","Text",null,fields);releases.publishObject(ontology,owner.id(),type.id(),1,1);
        var project=projects.create(owner.id(),"Length",null);catalog.reference(owner.id(),project.id(),ontology);String path=objectsPath(project.id(),ontology,type.id()),base="/api/v1/projects/"+project.id()+"/runtime/bindings/"+ontology;
        mvc.perform(post(path).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(payload(Map.of("objectKey","bad","properties",Map.of("name","abcd"),"expectedBindingRevision",1)))).andExpect(status().isBadRequest());
        var created=mvc.perform(post(path).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(payload(Map.of("objectKey","ok","properties",Map.of("name","abc","notes","x".repeat(8000)),"expectedBindingRevision",1)))).andExpect(status().isCreated()).andReturn();
        String id=result(created).path("id").asText();mvc.perform(get(path+"/"+id).with(user(owner.id().toString()))).andExpect(jsonPath("$.properties.notes").value("x".repeat(8000)));
        metadata.createDraft(ontology,type.id(),1);metadata.updateDraft(ontology,type.id(),2,1,"Text",null,List.of(new PropertyDefinition("name","Name",PropertyType.STRING,false,List.of(),2),fields.get(1)));releases.publishObject(ontology,owner.id(),type.id(),2,2);
        mvc.perform(put(base).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(payload(Map.of("releaseNumber",2,"expectedRevision",1)))).andExpect(status().isBadRequest());
        mvc.perform(get(path+"/"+id).with(user(owner.id().toString()))).andExpect(jsonPath("$.type_version").value(1)).andExpect(jsonPath("$.properties.name").value("abc"));
        metadata.createDraft(ontology,type.id(),2);metadata.updateDraft(ontology,type.id(),3,1,"Text",null,List.of(new PropertyDefinition("name","Name",PropertyType.TEXT,false),fields.get(1)));releases.publishObject(ontology,owner.id(),type.id(),3,2);
        mvc.perform(put(base).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(payload(Map.of("releaseNumber",3,"expectedRevision",1)))).andExpect(status().isOk());
        mvc.perform(get(path+"/"+id).with(user(owner.id().toString()))).andExpect(jsonPath("$.type_version").value(3)).andExpect(jsonPath("$.properties.name").value("abc"));
    }

    @Test void attachmentReferencesAreStringsWithSafeHttpUrlsAndVersionedRequiredRules() throws Exception {
        var owner=account();var ontology=releaseOntology(owner);var type=metadata.createObjectType(ontology,"attachment_test","Attachment",null,List.of(new PropertyDefinition("file","File",PropertyType.ATTACHMENT,true)));
        releases.publishObject(ontology,owner.id(),type.id(),1,1);var project=projects.create(owner.id(),"Attachments",null);catalog.reference(owner.id(),project.id(),ontology);String path=objectsPath(project.id(),ontology,type.id());
        for(Object bad:List.of("javascript:alert(1)","file:///tmp/file","not-a-url","https://user:password@example.com/file",123,Map.of("url","https://example.com/file"))){
            mvc.perform(post(path).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(payload(Map.of("objectKey",UUID.randomUUID().toString(),"properties",Map.of("file",bad),"expectedBindingRevision",1)))).andExpect(status().isBadRequest());
        }
        mvc.perform(post(path).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(payload(Map.of("objectKey","missing","properties",Map.of(),"expectedBindingRevision",1)))).andExpect(status().isBadRequest());
        var created=mvc.perform(post(path).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(payload(Map.of("objectKey","file1","properties",Map.of("file","https://example.com/photo.png?token=sample"),"expectedBindingRevision",1)))).andExpect(status().isCreated()).andExpect(jsonPath("$.properties.file").value("https://example.com/photo.png?token=sample")).andReturn();
        String id=result(created).path("id").asText();mvc.perform(put(path+"/"+id).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(payload(Map.of("properties",Map.of("file","https://example.com/other.pdf"),"expectedRevision",1,"expectedBindingRevision",1)))).andExpect(status().isOk());
        mvc.perform(get(path+"/"+id).with(user(owner.id().toString()))).andExpect(jsonPath("$.properties.file").value("https://example.com/other.pdf"));
    }

    @Test void numericRangeUpgradeRejectsOutliersAndRetainsVersionsUntilDataIsCompatible() throws Exception {
        var owner=account();var ontology=releaseOntology(owner);var type=metadata.createObjectType(ontology,"range_test","Range",null,List.of(new PropertyDefinition("score","Score",PropertyType.INTEGER,false)));
        releases.publishObject(ontology,owner.id(),type.id(),1,1);var project=projects.create(owner.id(),"Ranges",null);catalog.reference(owner.id(),project.id(),ontology);String path=objectsPath(project.id(),ontology,type.id()),base="/api/v1/projects/"+project.id()+"/runtime/bindings/"+ontology;
        var created=mvc.perform(post(path).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(payload(Map.of("objectKey","R1","properties",Map.of("score",100),"expectedBindingRevision",1)))).andExpect(status().isCreated()).andReturn();String id=result(created).path("id").asText();
        metadata.createDraft(ontology,type.id(),1);metadata.updateDraft(ontology,type.id(),2,1,"Range",null,List.of(new PropertyDefinition("score","Score",PropertyType.INTEGER,false,List.of(),null,new PropertyDefinition.NumericRange("0","100",true,false))));releases.publishObject(ontology,owner.id(),type.id(),2,2);
        mvc.perform(get(base+"/upgrade-preview").param("releaseNumber","2").with(user(owner.id().toString()))).andExpect(status().isBadRequest());
        mvc.perform(put(base).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(payload(Map.of("releaseNumber",2,"expectedRevision",1)))).andExpect(status().isBadRequest());
        mvc.perform(get(path+"/"+id).with(user(owner.id().toString()))).andExpect(jsonPath("$.type_version").value(1)).andExpect(jsonPath("$.revision").value(1)).andExpect(jsonPath("$.properties.score").value(100));
        assertThat(jdbc.queryForObject("SELECT revision FROM ontology_project_binding WHERE project_id=?",Long.class,project.id())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ontology_binding_upgrade WHERE project_id=?",Integer.class,project.id())).isZero();
        mvc.perform(put(path+"/"+id).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(payload(Map.of("properties",Map.of("score",99),"expectedRevision",1,"expectedBindingRevision",1)))).andExpect(status().isOk());
        mvc.perform(put(base).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(payload(Map.of("releaseNumber",2,"expectedRevision",1)))).andExpect(status().isOk());
        mvc.perform(put(path+"/"+id).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(payload(Map.of("properties",Map.of("score",100),"expectedRevision",3,"expectedBindingRevision",2)))).andExpect(status().isBadRequest());
        mvc.perform(post(path).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(payload(Map.of("objectKey","outside","properties",Map.of("score",-1),"expectedBindingRevision",2)))).andExpect(status().isBadRequest());
        mvc.perform(post(path).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(payload(Map.of("objectKey","inside","properties",Map.of("score",0),"expectedBindingRevision",2)))).andExpect(status().isCreated());
    }

    @Test void defaultsOnlyFillOmittedCreatePropertiesAndNeverBackfillExistingObjects() throws Exception {
        var owner=account();var ontology=releaseOntology(owner);
        var original=List.of(new PropertyDefinition("status","Status",PropertyType.STRING,false),new PropertyDefinition("count","Count",PropertyType.INTEGER,false),new PropertyDefinition("enabled","Enabled",PropertyType.BOOLEAN,false),new PropertyDefinition("notes","Notes",PropertyType.TEXT,false),new PropertyDefinition("sequence","Sequence",PropertyType.LONG,false),new PropertyDefinition("weight","Weight",PropertyType.DECIMAL,false));
        var type=metadata.createObjectType(ontology,"defaults_test","Defaults",null,original);releases.publishObject(ontology,owner.id(),type.id(),1,1);var project=projects.create(owner.id(),"Defaults",null);catalog.reference(owner.id(),project.id(),ontology);String path=objectsPath(project.id(),ontology,type.id()),base="/api/v1/projects/"+project.id()+"/runtime/bindings/"+ontology;
        var old=mvc.perform(post(path).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(payload(Map.of("objectKey","old","properties",Map.of(),"expectedBindingRevision",1)))).andExpect(status().isCreated()).andReturn();String oldId=result(old).path("id").asText();
        var defaults=new ArrayList<PropertyDefinition>();String[] literals={"pending","0","false","","9223372036854775807","0.10000000000000000001"};
        for(int index=0;index<original.size();index++){var field=original.get(index);defaults.add(new PropertyDefinition(field.apiName(),field.displayName(),field.type(),false,List.of(),null,null,new PropertyDefinition.DefaultValue(literals[index])));}
        metadata.createDraft(ontology,type.id(),1);metadata.updateDraft(ontology,type.id(),2,1,"Defaults",null,defaults);releases.publishObject(ontology,owner.id(),type.id(),2,2);
        mvc.perform(put(base).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(payload(Map.of("releaseNumber",2,"expectedRevision",1)))).andExpect(status().isOk());
        mvc.perform(get(path+"/"+oldId).with(user(owner.id().toString()))).andExpect(jsonPath("$.properties").isEmpty());
        var created=mvc.perform(post(path).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(payload(Map.of("objectKey","defaults","properties",Map.of(),"expectedBindingRevision",2)))).andExpect(status().isCreated()).andExpect(jsonPath("$.properties.count").value(0)).andExpect(jsonPath("$.properties.enabled").value(false)).andExpect(jsonPath("$.properties.notes").value("")).andExpect(jsonPath("$.properties.status").value("pending")).andReturn();String createdId=result(created).path("id").asText();
        assertThat(jdbc.queryForObject("SELECT properties->>'weight' FROM ontology_object_instance WHERE id=?",String.class,UUID.fromString(createdId))).isEqualTo("0.10000000000000000001");
        assertThat(jdbc.queryForObject("SELECT properties->>'sequence' FROM ontology_object_instance WHERE id=?",String.class,UUID.fromString(createdId))).isEqualTo("9223372036854775807");
        var explicit=new HashMap<String,Object>();explicit.put("status",null);explicit.put("count",0);explicit.put("enabled",false);explicit.put("notes","");
        mvc.perform(post(path).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(payload(Map.of("objectKey","explicit","properties",explicit,"expectedBindingRevision",2)))).andExpect(status().isCreated()).andExpect(jsonPath("$.properties.status").value(org.hamcrest.Matchers.nullValue())).andExpect(jsonPath("$.properties.notes").value(""));
        mvc.perform(put(path+"/"+oldId).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(payload(Map.of("properties",Map.of("count",50),"expectedRevision",2,"expectedBindingRevision",2)))).andExpect(status().isOk()).andExpect(jsonPath("$.properties.status").doesNotExist()).andExpect(jsonPath("$.properties.enabled").doesNotExist());
        metadata.createDraft(ontology,type.id(),2);metadata.updateDraft(ontology,type.id(),3,1,"Defaults",null,original);releases.publishObject(ontology,owner.id(),type.id(),3,2);
        mvc.perform(put(base).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(payload(Map.of("releaseNumber",3,"expectedRevision",2)))).andExpect(status().isOk());
        mvc.perform(get(path+"/"+createdId).with(user(owner.id().toString()))).andExpect(jsonPath("$.properties.status").value("pending")).andExpect(jsonPath("$.properties.count").value(0));
        mvc.perform(post(path).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(payload(Map.of("objectKey","no-defaults","properties",Map.of(),"expectedBindingRevision",3)))).andExpect(status().isCreated()).andExpect(jsonPath("$.properties").isEmpty());
    }
    @Test void requiredDefaultsDoNotOverrideExplicitNull() throws Exception {
        var owner=account();var ontology=releaseOntology(owner);var field=new PropertyDefinition("name","Name",PropertyType.STRING,true,List.of(),null,null,new PropertyDefinition.DefaultValue("Default"));
        var type=metadata.createObjectType(ontology,"required_default","Default",null,List.of(field));releases.publishObject(ontology,owner.id(),type.id(),1,1);var project=projects.create(owner.id(),"Required",null);catalog.reference(owner.id(),project.id(),ontology);String path=objectsPath(project.id(),ontology,type.id());
        mvc.perform(post(path).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(payload(Map.of("objectKey","auto","properties",Map.of(),"expectedBindingRevision",1)))).andExpect(status().isCreated()).andExpect(jsonPath("$.properties.name").value("Default"));
        var values=new HashMap<String,Object>();values.put("name",null);mvc.perform(post(path).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(payload(Map.of("objectKey","null","properties",values,"expectedBindingRevision",1)))).andExpect(status().isBadRequest());
    }

    @Test void tabulatorPageSortsTypedValuesAcrossAllRowsAndReportsFilteredTotals() throws Exception {
        var owner=account();var viewer=account();var outsider=account();var ontology=releaseOntology(owner);var fields=List.of(new PropertyDefinition("score","Score",PropertyType.INTEGER,false),new PropertyDefinition("date","Date",PropertyType.DATE,false));
        var type=metadata.createObjectType(ontology,"measured","Measured",null,fields);releases.publishObject(ontology,owner.id(),type.id(),1,1);var project=projects.create(owner.id(),"Grid",null);catalog.reference(owner.id(),project.id(),ontology);projects.addMember(owner.id(),project.id(),viewer.email(),ProjectService.Role.VIEWER);
        String base=objectsPath(project.id(),ontology,type.id());
        for(int score:List.of(10,2,100))mvc.perform(post(base).with(user(owner.id().toString())).with(csrf()).contentType("application/json").content(payload(Map.of("objectKey","S"+score,"properties",Map.of("score",score,"date","2026-12-01"),"expectedBindingRevision",1)))).andExpect(status().isCreated());
        mvc.perform(get(base+"/page").param("page","1").param("size","2").param("sortField","properties.score").param("sortDir","asc").with(user(viewer.id().toString()))).andExpect(status().isOk()).andExpect(jsonPath("$.last_page").value(2)).andExpect(jsonPath("$.last_row").value(3)).andExpect(jsonPath("$.data[0].properties.score").value(2)).andExpect(jsonPath("$.data[1].properties.score").value(10));
        mvc.perform(get(base+"/page").param("page","2").param("size","2").param("sortField","properties.score").param("sortDir","asc").with(user(owner.id().toString()))).andExpect(jsonPath("$.data[0].properties.score").value(100));
        mvc.perform(get(base+"/page").param("property","score").param("value","10").param("sortField","properties.date").with(user(owner.id().toString()))).andExpect(jsonPath("$.last_row").value(1));
        mvc.perform(get(base+"/page").param("objectKey","missing").with(user(owner.id().toString()))).andExpect(jsonPath("$.last_row").value(0)).andExpect(jsonPath("$.last_page").value(1));
        for(var query:List.of(Map.of("sortField","properties.unknown"),Map.of("sortField","object_key; DROP TABLE ontology_account"),Map.of("sortDir","desc;--"),Map.of("size","101"),Map.of("page","0"))){var builder=get(base+"/page").with(user(owner.id().toString()));query.forEach(builder::param);mvc.perform(builder).andExpect(status().isBadRequest());}
        mvc.perform(get(base+"/page").with(user(outsider.id().toString()))).andExpect(status().isNotFound());
    }
}
