package cn.cangling.ontology.server;

import org.springframework.web.bind.annotation.*;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.core.Authentication;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import java.util.*;

@RestController
public class AuthController {
    @GetMapping("/api/v1/auth/csrf")
    public Map<String, String> csrf(CsrfToken csrf) { return Map.of("token", csrf.getToken(), "headerName", csrf.getHeaderName()); }
}
