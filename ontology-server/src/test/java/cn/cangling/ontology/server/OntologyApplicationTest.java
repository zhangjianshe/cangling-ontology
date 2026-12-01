package cn.cangling.ontology.server;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.profiles.active=local")
class OntologyApplicationTest {
    @Autowired private TestRestTemplate http;

    @Test
    void healthEndpointIsAvailableWithoutDatabase() {
        var response = http.getForEntity("/actuator/health", String.class);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).contains("\"status\":\"UP\"");
    }

    @Test
    void landingPageAndAssetsAreServedWithoutDatabase() {
        var page = http.getForEntity("/", String.class);
        assertThat(page.getStatusCode().value()).isEqualTo(200);
        assertThat(page.getBody()).contains("Cangling Ontology", "id=\"platform\"", "id=\"quickstart\"");
        for (String asset : new String[]{"/styles.css", "/app.js", "/mark.svg", "/workspace.css", "/workspace.js", "/workspace-router.js", "/canvas-geometry.js", "/vendor/tabulator-6.7.1/tabulator.min.js", "/vendor/tabulator-6.7.1/tabulator.min.css", "/property-defaults.js", "/numeric-constraints.js", "/version-diff.js", "/account.html", "/account.js", "/account.css", "/auth-client.js", "/i18n.js"}) {
            var response = http.getForEntity(asset, String.class);
            assertThat(response.getStatusCode().value()).isEqualTo(200);
            assertThat(response.getBody()).isNotBlank();
        }
    }
}
