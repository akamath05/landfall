package landfall;

import java.nio.file.Path;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param ontology path to ontology.yaml
 * @param dataDir pipeline output (data/out)
 * @param elasticsearchUrl e.g. http://localhost:9200
 * @param loadOnStart load datasets into Postgres when it is empty, and rebuild
 *     Elasticsearch when its counts do not match Postgres
 */
@ConfigurationProperties("landfall")
public record LandfallProperties(String ontology, String dataDir, String elasticsearchUrl, boolean loadOnStart) {
    public Path ontologyPath() {
        return Path.of(ontology);
    }

    public Path dataPath() {
        return Path.of(dataDir);
    }
}
