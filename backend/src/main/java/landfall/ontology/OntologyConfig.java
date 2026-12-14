package landfall.ontology;

import landfall.LandfallProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class OntologyConfig {
    @Bean
    Ontology ontology(LandfallProperties props) {
        return Ontology.load(props.ontologyPath());
    }
}
