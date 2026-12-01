package cn.cangling.ontology.server;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.core.userdetails.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Service
@Profile("postgres")
public class AccountService implements UserDetailsService {
    public record Account(UUID id, String email, String displayName, Instant createdAt) {}
    private final JdbcTemplate jdbc;
    private final PasswordEncoder passwords;
    public AccountService(JdbcTemplate jdbc, PasswordEncoder passwords) { this.jdbc = jdbc; this.passwords = passwords; }
    public Account register(String email, String displayName, String password) {
        String normalized = normalize(email);
        if (normalized.length() > 254 || !normalized.matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+"))
            throw new ResponseStatusException(BAD_REQUEST, "A valid email is required");
        if (normalized.equals("admin@cangling.cn")) throw new ResponseStatusException(CONFLICT, "This account is reserved for startup initialization");
        if (displayName == null || displayName.isBlank() || displayName.length() > 100)
            throw new ResponseStatusException(BAD_REQUEST, "Display name must contain 1 to 100 characters");
        if (password == null || password.length() < 12 || password.getBytes(StandardCharsets.UTF_8).length > 72)
            throw new ResponseStatusException(BAD_REQUEST, "Password must be at least 12 characters and at most 72 UTF-8 bytes");
        return create(normalized, displayName.trim(), password);
    }
    Account ensureAdministrator(String initialPassword) {
        var existing=findByEmail("admin@cangling.cn");
        if(existing.isPresent())return existing.get();
        if(initialPassword==null || initialPassword.length()<8 || initialPassword.getBytes(StandardCharsets.UTF_8).length>72)
            throw new IllegalStateException("Set ONTOLOGY_BOOTSTRAP_ADMIN_PASSWORD (8 or more characters, at most 72 UTF-8 bytes) for initial administrator creation");
        try { return create("admin@cangling.cn", "管理员", initialPassword); }
        catch(ResponseStatusException ex) { if(ex.getStatusCode().value()==409)return findByEmail("admin@cangling.cn").orElseThrow(); throw ex; }
    }
    private Optional<Account> findByEmail(String email) {
        return jdbc.query("SELECT id FROM ontology_account WHERE email=?",(rs,row)->get(rs.getObject(1,UUID.class)),email).stream().findFirst();
    }
    private Account create(String normalized, String displayName, String password) {
        try {
            UUID id = UUID.randomUUID();
            jdbc.update("INSERT INTO ontology_account(id,email,display_name,password_hash) VALUES (?,?,?,?)",
                    id, normalized, displayName.trim(), passwords.encode(password));
            return get(id);
        } catch (DuplicateKeyException ex) { throw new ResponseStatusException(CONFLICT, "Email is already registered"); }
    }
    public Account get(UUID id) {
        return jdbc.query("SELECT id,email,display_name,created_at FROM ontology_account WHERE id=?", (rs, row) ->
                new Account(rs.getObject("id", UUID.class), rs.getString("email"), rs.getString("display_name"), rs.getTimestamp("created_at").toInstant()), id)
                .stream().findFirst().orElseThrow(() -> new ResponseStatusException(UNAUTHORIZED, "Sign in required"));
    }
    @Override public UserDetails loadUserByUsername(String email) throws UsernameNotFoundException {
        return jdbc.query("SELECT id,password_hash FROM ontology_account WHERE email=?", (rs, row) ->
                User.withUsername(rs.getString("id")).password(rs.getString("password_hash")).roles("USER").build(), normalize(email))
                .stream().findFirst().orElseThrow(() -> new UsernameNotFoundException("Invalid credentials"));
    }
    static String normalize(String email) { return email == null ? "" : email.trim().toLowerCase(Locale.ROOT); }
}
