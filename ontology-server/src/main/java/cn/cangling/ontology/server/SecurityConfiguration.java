package cn.cangling.ontology.server;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.*;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.savedrequest.NullRequestCache;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Map;

@Configuration
public class SecurityConfiguration {
    @Bean PasswordEncoder passwordEncoder() { return new BCryptPasswordEncoder(12) {
        @Override public boolean matches(CharSequence raw, String encoded) {
            return raw != null && raw.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= 72 && super.matches(raw, encoded);
        }
    }; }
    @Bean @Profile("!postgres") UserDetailsService noLocalAccounts() { return new InMemoryUserDetailsManager(); }
    @Bean SecurityFilterChain security(HttpSecurity http, ObjectMapper json) throws Exception {
        http.authorizeHttpRequests(auth -> auth
                .requestMatchers("/", "/index.html", "/account.html", "/styles.css", "/app.js", "/mark.svg",
                        "/i18n.js", "/workspace.css", "/workspace.js", "/workspace-router.js", "/canvas-geometry.js", "/vendor/tabulator-6.7.1/**", "/property-defaults.js", "/numeric-constraints.js", "/version-diff.js", "/auth-client.js", "/account.js", "/account.css", "/error", "/actuator/health",
                        "/api/v1/auth/csrf", "/api/v1/auth/register").permitAll()
                .requestMatchers("/api/**", "/workspace.html", "/ontologies", "/ontologies/", "/ontologies/*", "/ontologies/*/", "/projects", "/projects/", "/projects/*", "/projects/*/").authenticated().anyRequest().denyAll());
        http.requestCache(cache -> cache.requestCache(new NullRequestCache()));
        http.formLogin(login -> login.loginPage("/account.html").loginProcessingUrl("/api/v1/auth/login")
                .usernameParameter("email").passwordParameter("password")
                .successHandler((request, response, authentication) -> {
                    response.setContentType("application/json"); json.writeValue(response.getWriter(), Map.of("authenticated", true));
                })
                .failureHandler((request, response, error) -> problem(response, json, 401, "Invalid email or password")));
        http.logout(logout -> logout.logoutUrl("/api/v1/auth/logout").invalidateHttpSession(true).deleteCookies("JSESSIONID")
                .logoutSuccessHandler((request, response, authentication) -> response.setStatus(204)));
        http.exceptionHandling(errors -> errors.authenticationEntryPoint((request, response, error) -> {
            if (request.getRequestURI().startsWith("/api/")) problem(response, json, 401, "Sign in required");
            else response.sendRedirect("/account.html?next="+java.net.URLEncoder.encode(request.getRequestURI()+(request.getQueryString()==null?"":"?"+request.getQueryString()),java.nio.charset.StandardCharsets.UTF_8));
        }).accessDeniedHandler((request, response, error) -> problem(response, json, 403, "Access denied or invalid CSRF token")));
        return http.build();
    }
    private static void problem(HttpServletResponse response, ObjectMapper json, int status, String detail) throws java.io.IOException {
        response.setStatus(status); response.setContentType("application/problem+json");
        json.writeValue(response.getWriter(), Map.of("status", status, "detail", detail));
    }
}
