package cn.cangling.ontology.server;

import cn.cangling.ontology.core.MetadataRepository;
import cn.cangling.ontology.metadata.MetadataService;
import cn.cangling.ontology.storage.JdbcMetadataRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;

@Configuration
@Profile("postgres")
public class MetadataConfiguration {
    @Bean MetadataRepository metadataRepository(JdbcTemplate jdbc, ObjectMapper json) {
        return new JdbcMetadataRepository(jdbc, json);
    }
    @Bean MetadataService metadataService(MetadataRepository repository) { return new MetadataService(repository); }
}
