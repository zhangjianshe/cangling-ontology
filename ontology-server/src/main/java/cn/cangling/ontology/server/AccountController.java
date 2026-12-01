package cn.cangling.ontology.server;

import org.springframework.web.bind.annotation.*;
import org.springframework.security.core.Authentication;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import java.util.UUID;

@RestController
@Profile("postgres")
@RequestMapping("/api/v1/auth")
public class AccountController {
    private final AccountService accounts;
    public AccountController(AccountService accounts) { this.accounts = accounts; }
    public record Register(String email, String displayName, String password) {}
    @PostMapping("/register") @ResponseStatus(HttpStatus.CREATED)
    public AccountService.Account register(@RequestBody Register request) { return accounts.register(request.email(), request.displayName(), request.password()); }
    @GetMapping("/me") public AccountService.Account me(Authentication auth) { return accounts.get(UUID.fromString(auth.getName())); }
}
