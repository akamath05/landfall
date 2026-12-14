package landfall.store;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import landfall.NotFoundException;
import landfall.ontology.Ontology.LinkEnd;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Postgres is the source of truth for objects and links. */
@Repository
public class ObjectStore {
    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {};
    private static final String COLUMNS = "o.type, o.id, o.title, o.properties, o.geometry";

    private final JdbcClient jdbc;
    private final JdbcTemplate template;
    private final JsonMapper json;

    public ObjectStore(JdbcClient jdbc, JdbcTemplate template, JsonMapper json) {
        this.jdbc = jdbc;
        this.template = template;
        this.json = json;
    }

    public Optional<OntologyObject> find(String type, String id) {
        return jdbc.sql("select " + COLUMNS + " from objects o where o.type = ? and o.id = ?")
                .params(type, id)
                .query(this::object)
                .optional();
    }

    public OntologyObject get(String type, String id) {
        return find(type, id).orElseThrow(() -> new NotFoundException(type + " " + id + " not found"));
    }

    public List<OntologyObject> findAll(String type, Collection<String> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("select " + COLUMNS + " from objects o where o.type = :type and o.id in (:ids)")
                .param("type", type)
                .param("ids", ids)
                .query(this::object)
                .list();
    }

    public List<OntologyObject> all(String type) {
        return jdbc.sql("select " + COLUMNS + " from objects o where o.type = ?")
                .param(type)
                .query(this::object)
                .list();
    }

    /** Reads an object and locks its row until the surrounding transaction ends. */
    public OntologyObject lockForUpdate(String type, String id) {
        return jdbc.sql("select " + COLUMNS + " from objects o where o.type = ? and o.id = ? for update")
                .params(type, id)
                .query(this::object)
                .optional()
                .orElseThrow(() -> new NotFoundException(type + " " + id + " not found"));
    }

    public void update(OntologyObject o) {
        jdbc.sql("update objects set title = ?, properties = ?::jsonb, updated_at = now() where type = ? and id = ?")
                .params(o.title(), json.writeValueAsString(o.properties()), o.type(), o.id())
                .update();
    }

    public List<LinkedObject> linked(LinkEnd end, String id, int limit) {
        String self = end.forward() ? "from_id" : "to_id";
        String other = end.forward() ? "to_id" : "from_id";
        return jdbc.sql("select " + COLUMNS + ", l.properties as link_properties"
                        + " from links l join objects o on o.type = :otherType and o.id = l." + other
                        + " where l.link_type = :linkType and l." + self + " = :id"
                        + " order by o.title limit :limit")
                .param("otherType", end.otherType())
                .param("linkType", end.link().name())
                .param("id", id)
                .param("limit", limit)
                .query((rs, i) -> new LinkedObject(object(rs, i), map(rs.getString("link_properties"))))
                .list();
    }

    public long countLinked(LinkEnd end, String id) {
        String self = end.forward() ? "from_id" : "to_id";
        return jdbc.sql("select count(*) from links where link_type = ? and " + self + " = ?")
                .params(end.link().name(), id)
                .query(Long.class)
                .single();
    }

    public Map<String, Long> countsByType() {
        var counts = new LinkedHashMap<String, Long>();
        jdbc.sql("select type, count(*) as n from objects group by type order by type")
                .query((ResultSet rs) -> {
                    counts.put(rs.getString("type"), rs.getLong("n"));
                });
        return counts;
    }

    public long countLinks() {
        return jdbc.sql("select count(*) from links").query(Long.class).single();
    }

    public void insertObjects(List<OntologyObject> batch) {
        template.batchUpdate(
                "insert into objects (type, id, title, properties, geometry) values (?, ?, ?, ?::jsonb, ?::jsonb)",
                batch, batch.size(), (ps, o) -> {
                    ps.setString(1, o.type());
                    ps.setString(2, o.id());
                    ps.setString(3, o.title());
                    ps.setString(4, json.writeValueAsString(o.properties()));
                    ps.setString(5, o.geometry());
                });
    }

    public void insertLinks(List<Link> batch) {
        template.batchUpdate(
                "insert into links (link_type, from_id, to_id, properties) values (?, ?, ?, ?::jsonb)"
                        + " on conflict do nothing",
                batch, batch.size(), (ps, l) -> {
                    ps.setString(1, l.linkType());
                    ps.setString(2, l.fromId());
                    ps.setString(3, l.toId());
                    ps.setString(4, l.propertiesJson());
                });
    }

    private OntologyObject object(ResultSet rs, int row) throws SQLException {
        return new OntologyObject(
                rs.getString("type"),
                rs.getString("id"),
                rs.getString("title"),
                map(rs.getString("properties")),
                rs.getString("geometry"));
    }

    private Map<String, Object> map(String text) {
        return text == null ? Map.of() : json.readValue(text, MAP);
    }
}
