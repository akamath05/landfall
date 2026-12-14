package landfall;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.closeTo;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Path;
import landfall.search.SearchOutbox;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.elasticsearch.ElasticsearchContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** The whole API against real Postgres and Elasticsearch, loaded from src/test/resources/dataset. */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class LandfallApiIT {
    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    @Container
    static final ElasticsearchContainer ELASTICSEARCH =
            new ElasticsearchContainer("docker.elastic.co/elasticsearch/elasticsearch:9.5.6")
                    .withEnv("xpack.security.enabled", "false")
                    .withEnv("ES_JAVA_OPTS", "-Xms512m -Xmx512m");

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("landfall.elasticsearch-url", () -> "http://" + ELASTICSEARCH.getHttpHostAddress());
        r.add("landfall.data-dir", () -> Path.of("src/test/resources/dataset").toAbsolutePath().toString());
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    SearchOutbox outbox;

    @Test
    void readsAnObjectWithLinkCounts() throws Exception {
        mvc.perform(get("/api/objects/Storm/AL092022"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.object.title").value("Ian (2022)"))
                .andExpect(jsonPath("$.object.geometry.type").value("LineString"))
                .andExpect(jsonPath("$.links[?(@.linkType == 'stormTrack')].count").value(2))
                .andExpect(jsonPath("$.links[?(@.linkType == 'declarationForStorm')].displayName")
                        .value("FEMA declarations"));
        mvc.perform(get("/api/objects/Storm/NOPE")).andExpect(status().isNotFound());
        mvc.perform(get("/api/objects/Spaceship/1")).andExpect(status().isNotFound());
    }

    @Test
    void followsLinksBothWays() throws Exception {
        mvc.perform(get("/api/objects/Storm/AL092022/links/stormAffectsCounty"))
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].object.id").value("12071"))
                .andExpect(jsonPath("$[0].linkProperties.windKt").value(64));
        mvc.perform(get("/api/objects/County/12071/links/hospitalInCounty"))
                .andExpect(jsonPath("$[0].object.id").value("100244"));
    }

    @Test
    void searchesTextWithFiltersAndSort() throws Exception {
        mvc.perform(get("/api/search").param("q", "ian").param("type", "Storm"))
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.hits[0].id").value("AL092022"));
        mvc.perform(get("/api/search").param("q", "cape cor"))
                .andExpect(jsonPath("$.hits[0].id").value("100244"));
        mvc.perform(get("/api/search").param("type", "Storm").param("filter", "season<=1900"))
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.hits[0].id").value("AL011853"));
        mvc.perform(get("/api/search").param("filter", "nonsense:1")).andExpect(status().isBadRequest());
    }

    @Test
    void findsHospitalsByDistanceAndInsideASwath() throws Exception {
        mvc.perform(get("/api/near").param("type", "Hospital")
                        .param("lat", "26.7").param("lon", "-82.2").param("radiusMi", "50"))
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.hits[0].id").value("100244"))
                .andExpect(jsonPath("$.hits[0].distanceMi").value(closeTo(17.0, 2.0)));
        mvc.perform(get("/api/within").param("type", "Hospital")
                        .param("shapeType", "WindSwath").param("shapeId", "AL092022-64"))
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.hits[0].id").value("100244"));
        mvc.perform(get("/api/within").param("type", "Hospital")
                        .param("shapeType", "WindSwath").param("shapeId", "AL999999-64"))
                .andExpect(status().isNotFound());
    }

    @Test
    void evacuateAndReopenValidateUpdateAndAudit() throws Exception {
        String body = """
                {"objectId": "450068", "parameters": {"reason": "Flooding on Fannin St"}}""";
        mvc.perform(post("/api/actions/markEvacuating").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fields.actor").exists());
        mvc.perform(post("/api/actions/markEvacuating").contentType(MediaType.APPLICATION_JSON)
                        .header("X-Landfall-User", "tester")
                        .content("""
                                {"objectId": "450068", "parameters": {"reason": ""}}"""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fields.reason").value("required"));

        mvc.perform(post("/api/actions/markEvacuating").contentType(MediaType.APPLICATION_JSON)
                        .header("X-Landfall-User", "tester").content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.object.properties.status").value("evacuating"))
                .andExpect(jsonPath("$.audit.actor").value("tester"))
                .andExpect(jsonPath("$.audit.before.status").value("open"))
                .andExpect(jsonPath("$.audit.after.statusNote").value("Flooding on Fannin St"));

        mvc.perform(post("/api/actions/markEvacuating").contentType(MediaType.APPLICATION_JSON)
                        .header("X-Landfall-User", "tester").content(body))
                .andExpect(status().isConflict());

        mvc.perform(get("/api/objects/Hospital/450068"))
                .andExpect(jsonPath("$.object.properties.status").value("evacuating"));
        mvc.perform(get("/api/search").param("type", "Hospital").param("filter", "status:evacuating"))
                .andExpect(jsonPath("$.hits[0].id").value("450068"));
        mvc.perform(get("/api/actions/log").param("objectType", "Hospital").param("objectId", "450068"))
                .andExpect(jsonPath("$", hasSize(1)));
        assertThat(jdbc.sql("select count(*) from search_outbox").query(Long.class).single()).isZero();

        String reopen = """
                {"objectId": "450068", "parameters": {}}""";
        mvc.perform(post("/api/actions/reopen").contentType(MediaType.APPLICATION_JSON)
                        .header("X-Landfall-User", "tester").content(reopen))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.object.properties.status").value("open"))
                .andExpect(jsonPath("$.audit.before.statusNote").value("Flooding on Fannin St"));
        mvc.perform(post("/api/actions/reopen").contentType(MediaType.APPLICATION_JSON)
                        .header("X-Landfall-User", "tester").content(reopen))
                .andExpect(status().isConflict());
        mvc.perform(get("/api/search").param("type", "Hospital").param("filter", "status:evacuating"))
                .andExpect(jsonPath("$.total").value(0));
        mvc.perform(get("/api/actions/log").param("objectType", "Hospital").param("objectId", "450068"))
                .andExpect(jsonPath("$", hasSize(2)));
    }

    @Test
    void outboxRetriesWhenTheSearchUpdateWasMissed() throws Exception {
        jdbc.sql("update objects set properties = jsonb_set(properties, '{status}', '\"closed\"')"
                + " where type = 'Hospital' and id = '100244'").update();
        jdbc.sql("insert into search_outbox (type, id) values ('Hospital', '100244')").update();

        assertThat(outbox.flushAll()).isEqualTo(1);
        mvc.perform(get("/api/search").param("type", "Hospital").param("filter", "status:closed"))
                .andExpect(jsonPath("$.hits[0].id").value("100244"));
    }
}
