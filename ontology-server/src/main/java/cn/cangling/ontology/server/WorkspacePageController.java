package cn.cangling.ontology.server;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/** Explicit application pages; API and unknown paths never use a catch-all SPA fallback. */
@Controller
public class WorkspacePageController {
    @GetMapping({"/ontologies", "/ontologies/", "/ontologies/{id}", "/ontologies/{id}/",
            "/projects", "/projects/", "/projects/{id}", "/projects/{id}/"})
    public String page() { return "forward:/workspace.html"; }
}
