package landfall.search;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.json.jackson.Jackson3JsonpMapper;
import landfall.LandfallProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.json.JsonMapper;

@Configuration
class SearchConfig {
    @Bean(destroyMethod = "close")
    ElasticsearchClient elasticsearchClient(LandfallProperties props, JsonMapper json) {
        return ElasticsearchClient.of(b -> b.host(props.elasticsearchUrl()).jsonMapper(new Jackson3JsonpMapper(json)));
    }
}
