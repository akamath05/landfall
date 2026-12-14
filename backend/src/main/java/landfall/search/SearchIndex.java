package landfall.search;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.DistanceUnit;
import co.elastic.clients.elasticsearch._types.ElasticsearchException;
import co.elastic.clients.elasticsearch._types.FieldValue;
import co.elastic.clients.elasticsearch._types.GeoShapeRelation;
import co.elastic.clients.elasticsearch._types.Refresh;
import co.elastic.clients.elasticsearch._types.SortOptions;
import co.elastic.clients.elasticsearch._types.SortOrder;
import co.elastic.clients.elasticsearch._types.mapping.DynamicMapping;
import co.elastic.clients.elasticsearch._types.mapping.FieldType;
import co.elastic.clients.elasticsearch._types.mapping.Property;
import co.elastic.clients.elasticsearch._types.mapping.TypeMapping;
import co.elastic.clients.elasticsearch._types.query_dsl.Operator;
import co.elastic.clients.elasticsearch._types.query_dsl.Query;
import co.elastic.clients.elasticsearch._types.query_dsl.TextQueryType;
import co.elastic.clients.elasticsearch.core.BulkRequest;
import co.elastic.clients.elasticsearch.core.BulkResponse;
import co.elastic.clients.elasticsearch.core.SearchRequest;
import co.elastic.clients.elasticsearch.core.SearchResponse;
import co.elastic.clients.elasticsearch.core.bulk.BulkResponseItem;
import co.elastic.clients.json.JsonData;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import landfall.NotFoundException;
import landfall.ontology.ObjectType;
import landfall.ontology.Ontology;
import landfall.ontology.PropertyDef;
import landfall.ontology.PropertyType;
import landfall.store.OntologyObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Elasticsearch holds a copy of every object for text search and geo queries.
 * One index per object type; mappings come from the ontology. It can always be
 * rebuilt from Postgres.
 */
@Component
public class SearchIndex {
    private static final Logger log = LoggerFactory.getLogger(SearchIndex.class);
    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {};
    private static final List<String> INTERNAL = List.of("objectType", "objectTitle", "searchText", "location", "geometry");
    private static final int BULK_SIZE = 1000;

    private final ElasticsearchClient es;
    private final Ontology ontology;
    private final JsonMapper json;

    public SearchIndex(ElasticsearchClient es, Ontology ontology, JsonMapper json) {
        this.es = es;
        this.ontology = ontology;
        this.json = json;
    }

    public static String indexName(String type) {
        return "landfall-" + type.toLowerCase(Locale.ROOT);
    }

    // ---- writing ----

    public void recreate(ObjectType t) {
        String index = indexName(t.name());
        call(() -> {
            if (es.indices().exists(e -> e.index(index)).value()) {
                es.indices().delete(d -> d.index(index));
            }
            return es.indices().create(c -> c.index(index).mappings(mapping(t)));
        });
    }

    /** Bulk-indexes objects of one type. Returns how many Elasticsearch rejected. */
    public int indexAll(ObjectType t, List<OntologyObject> objects) {
        String index = indexName(t.name());
        int failed = 0;
        for (int i = 0; i < objects.size(); i += BULK_SIZE) {
            var br = new BulkRequest.Builder();
            for (OntologyObject o : objects.subList(i, Math.min(i + BULK_SIZE, objects.size()))) {
                Map<String, Object> doc = document(t, o);
                br.operations(op -> op.index(x -> x.index(index).id(o.id()).document(doc)));
            }
            BulkResponse r = call(() -> es.bulk(br.build()));
            if (r.errors()) {
                for (BulkResponseItem item : r.items()) {
                    if (item.error() != null) {
                        if (failed < 3) {
                            log.warn("{} {} not indexed: {}", t.name(), item.id(), item.error().reason());
                        }
                        failed++;
                    }
                }
            }
        }
        call(() -> es.indices().refresh(r -> r.index(index)));
        return failed;
    }

    /**
     * Indexes one changed object and makes it searchable before returning. An explicit
     * refresh takes milliseconds; wait_for would wait for the next scheduled refresh (1 s).
     * Fine at a few writes a second; at high write rates each refresh makes a tiny segment.
     */
    public void index(OntologyObject o) {
        ObjectType t = ontology.objectType(o.type());
        Map<String, Object> doc = document(t, o);
        call(() -> es.index(x -> x.index(indexName(t.name())).id(o.id()).document(doc).refresh(Refresh.True)));
    }

    public long count(ObjectType t) {
        String index = indexName(t.name());
        return call(() -> es.indices().exists(e -> e.index(index)).value()
                ? es.count(c -> c.index(index)).count()
                : -1L);
    }

    TypeMapping mapping(ObjectType t) {
        var props = new LinkedHashMap<String, Property>();
        props.put("objectType", Property.of(p -> p.keyword(k -> k)));
        props.put("objectTitle", Property.of(p -> p.text(x -> x.copyTo("searchText")
                .fields("raw", f -> f.keyword(k -> k)))));
        props.put("searchText", Property.of(p -> p.text(x -> x)));
        t.properties().forEach((name, def) -> props.put(name, property(def)));
        if (t.hasPointGeometry()) {
            props.put("location", Property.of(p -> p.geoPoint(g -> g)));
        }
        if (t.hasShapeGeometry()) {
            props.put("geometry", Property.of(p -> p.geoShape(g -> g)));
        }
        return TypeMapping.of(m -> m.dynamic(DynamicMapping.Strict).properties(props));
    }

    private static Property property(PropertyDef def) {
        return switch (def.type()) {
            case STRING, STRING_ARRAY -> Property.of(p -> p.keyword(k -> k));
            case TEXT -> Property.of(p -> p.text(x -> x.copyTo("searchText").fields("raw", f -> f.keyword(k -> k))));
            case INTEGER, INTEGER_ARRAY -> Property.of(p -> p.integer(i -> i));
            case DOUBLE -> Property.of(p -> p.double_(d -> d));
            case BOOLEAN -> Property.of(p -> p.boolean_(b -> b));
            case TIMESTAMP -> Property.of(p -> p.date(d -> d));
        };
    }

    private Map<String, Object> document(ObjectType t, OntologyObject o) {
        var doc = new LinkedHashMap<String, Object>(o.properties());
        doc.put("objectType", t.name());
        doc.put("objectTitle", o.title());
        if (t.hasPointGeometry() && o.properties().get("lat") instanceof Number lat
                && o.properties().get("lon") instanceof Number lon) {
            doc.put("location", Map.of("lat", lat, "lon", lon));
        }
        if (t.hasShapeGeometry() && o.geometry() != null) {
            doc.put("geometry", json.readValue(o.geometry(), MAP));
        }
        return doc;
    }

    // ---- reading ----

    /** Text search with optional filters, e.g. q=ian, types=[Storm], filters=[usLandfall:true]. */
    public SearchResult search(String text, List<String> types, List<Filter> filters, String sort, int limit) {
        List<ObjectType> ts = types.isEmpty()
                ? List.copyOf(ontology.objectTypes().values())
                : types.stream().map(ontology::objectType).toList();
        Query match = text == null || text.isBlank()
                ? Query.of(q -> q.matchAll(m -> m))
                : Query.of(q -> q.multiMatch(m -> m.query(text)
                        .fields("objectTitle^3", "searchText")
                        .type(TextQueryType.BoolPrefix)
                        .operator(Operator.And)));
        List<Query> fs = filters.stream().map(f -> filterQuery(ts, f)).toList();
        var req = SearchRequest.of(s -> s.index(ts.stream().map(t -> indexName(t.name())).toList())
                .query(q -> q.bool(b -> b.must(match).filter(fs)))
                .sort(sorts(ts, sort))
                .size(limit)
                .trackTotalHits(t -> t.enabled(true))
                .source(src -> src.filter(f -> f.excludes("geometry", "searchText"))));
        return result(call(() -> es.search(req, Doc.class)), false);
    }

    /** Objects of one point type within radiusMi of a location, nearest first. */
    public SearchResult near(String type, double lat, double lon, double radiusMi, int limit) {
        ObjectType t = pointType(type);
        var req = SearchRequest.of(s -> s.index(indexName(t.name()))
                .query(q -> q.bool(b -> b.filter(f -> f.geoDistance(g -> g.field("location")
                        .distance(radiusMi + "mi")
                        .location(l -> l.latlon(ll -> ll.lat(lat).lon(lon)))))))
                .sort(so -> so.geoDistance(g -> g.field("location")
                        .location(l -> l.latlon(ll -> ll.lat(lat).lon(lon)))
                        .order(SortOrder.Asc)
                        .unit(DistanceUnit.Miles)))
                .size(limit)
                .trackTotalHits(x -> x.enabled(true)));
        return result(call(() -> es.search(req, Doc.class)), true);
    }

    /** Objects of one point type inside the stored shape of another object, e.g. hospitals in a wind swath. */
    public SearchResult within(String type, String shapeType, String shapeId, List<Filter> filters, int limit) {
        ObjectType t = pointType(type);
        ObjectType st = ontology.objectType(shapeType);
        if (!st.hasShapeGeometry()) {
            throw new IllegalArgumentException(shapeType + " has no shape");
        }
        List<Query> fs = new ArrayList<>(filters.stream().map(f -> filterQuery(List.of(t), f)).toList());
        fs.add(Query.of(q -> q.geoShape(g -> g.field("location").shape(sh -> sh
                .indexedShape(l -> l.index(indexName(st.name())).id(shapeId).path("geometry"))
                .relation(GeoShapeRelation.Intersects)))));
        var req = SearchRequest.of(s -> s.index(indexName(t.name()))
                .query(q -> q.bool(b -> b.filter(fs)))
                .sort(so -> so.field(f -> f.field("objectTitle.raw")))
                .size(limit)
                .trackTotalHits(x -> x.enabled(true)));
        try {
            return result(es.search(req, Doc.class), false);
        } catch (ElasticsearchException e) {
            if (e.getMessage().contains("not found")) {
                throw new NotFoundException(shapeType + " " + shapeId + " not found");
            }
            throw e;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private ObjectType pointType(String type) {
        ObjectType t = ontology.objectType(type);
        if (!t.hasPointGeometry()) {
            throw new IllegalArgumentException(type + " objects are not points");
        }
        return t;
    }

    private Query filterQuery(List<ObjectType> types, Filter f) {
        PropertyDef def = types.stream()
                .map(t -> t.properties().get(f.field()))
                .filter(d -> d != null)
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("unknown filter field " + f.field()));
        String field = def.type() == PropertyType.TEXT ? f.field() + ".raw" : f.field();
        return switch (f.op()) {
            case ":" -> Query.of(q -> q.term(x -> x.field(field).value(FieldValue.of(f.value()))));
            case ">=" -> Query.of(q -> q.range(r -> r.untyped(u -> u.field(field).gte(JsonData.of(f.value())))));
            default -> Query.of(q -> q.range(r -> r.untyped(u -> u.field(field).lte(JsonData.of(f.value())))));
        };
    }

    private List<SortOptions> sorts(List<ObjectType> types, String sort) {
        var out = new ArrayList<SortOptions>();
        if (sort != null && !sort.isBlank()) {
            String[] parts = sort.split(":");
            PropertyDef def = types.stream()
                    .map(t -> t.properties().get(parts[0]))
                    .filter(d -> d != null)
                    .findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("unknown sort field " + parts[0]));
            String field = def.type() == PropertyType.TEXT ? parts[0] + ".raw" : parts[0];
            SortOrder order = parts.length > 1 && parts[1].equals("desc") ? SortOrder.Desc : SortOrder.Asc;
            out.add(SortOptions.of(s -> s.field(f -> f.field(field).order(order).unmappedType(FieldType.Keyword))));
        }
        out.add(SortOptions.of(s -> s.score(x -> x.order(SortOrder.Desc))));
        out.add(SortOptions.of(s -> s.field(f -> f.field("objectTitle.raw"))));
        return out;
    }

    private static SearchResult result(SearchResponse<Doc> r, boolean withDistance) {
        var hits = new ArrayList<SearchResult.Hit>();
        for (var h : r.hits().hits()) {
            Doc src = h.source();
            var props = new LinkedHashMap<String, Object>(src);
            INTERNAL.forEach(props::remove);
            Double dist = withDistance && !h.sort().isEmpty() ? h.sort().get(0).doubleValue() : null;
            hits.add(new SearchResult.Hit(
                    (String) src.get("objectType"), h.id(), (String) src.get("objectTitle"), props, dist));
        }
        long total = r.hits().total() == null ? hits.size() : r.hits().total().value();
        return new SearchResult(total, hits);
    }

    private interface EsCall<T> {
        T run() throws IOException;
    }

    private static <T> T call(EsCall<T> c) {
        try {
            return c.run();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
