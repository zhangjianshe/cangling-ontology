package cn.cangling.ontology.server;

import org.springframework.context.annotation.*;
import org.springframework.web.servlet.config.annotation.*;
import org.springframework.web.servlet.*;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;
import jakarta.servlet.http.*;
import java.util.*;
import static org.springframework.http.HttpStatus.BAD_REQUEST;

@Configuration @Profile("postgres")
public class ProjectAccessConfiguration implements WebMvcConfigurer {
    private final ProjectService projects;
    public ProjectAccessConfiguration(ProjectService projects) { this.projects=projects; }
    @Override public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
            @Override public boolean preHandle(HttpServletRequest request,HttpServletResponse response,Object handler) {
                var variables=(Map<?,?>)request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
                if(variables!=null && variables.get("ontologyId")!=null) {
                    UUID ontology;
                    try { ontology=UUID.fromString(variables.get("ontologyId").toString()); }
                    catch(IllegalArgumentException ex) { throw new ResponseStatusException(BAD_REQUEST,"Invalid ontology ID"); }
                    var auth=SecurityContextHolder.getContext().getAuthentication();
                    projects.requireOntology(UUID.fromString(auth.getName()),ontology,!Set.of("GET","HEAD","OPTIONS").contains(request.getMethod()));
                }
                return true;
            }
        }).addPathPatterns("/api/v1/ontologies/**");
    }
}
