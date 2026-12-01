package cn.cangling.ontology.server;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.*;

/** Explicit startup provisioning; public registration cannot claim this address. */
@Component @Profile("postgres")
public class AdministratorBootstrap implements ApplicationRunner {
    private final AccountService accounts;
    private final JdbcTemplate jdbc;
    private final String initialPassword;
    public AdministratorBootstrap(AccountService accounts, JdbcTemplate jdbc,
            @Value("${ontology.bootstrap-admin.password:}") String initialPassword) {
        this.accounts=accounts; this.jdbc=jdbc; this.initialPassword=initialPassword;
    }
    @Override public void run(ApplicationArguments arguments) { initialize(initialPassword); }
    void initialize(String password) {
        var admin=accounts.ensureAdministrator(password);
        var transactions=new TransactionTemplate(new DataSourceTransactionManager(Objects.requireNonNull(jdbc.getDataSource())));
        transactions.executeWithoutResult(status -> {
            UUID legacy=UUID.fromString("00000000-0000-0000-0000-000000000001");
            jdbc.query("SELECT id FROM ontology_project WHERE id=? FOR UPDATE",(rs,row)->rs.getObject(1,UUID.class),legacy);
            jdbc.update("""
                    UPDATE ontology_project SET owner_account_id=?, description='Preserved models migrated from the original workspace.'
                    WHERE id=? AND owner_account_id IS NULL AND owner_team_id IS NULL
                    """,admin.id(),legacy);
            jdbc.update("UPDATE ontology_catalog SET owner_account_id=?,legacy_unassigned=FALSE WHERE legacy_unassigned AND owner_account_id IS NULL AND owner_team_id IS NULL",admin.id());
        });
    }
}
