package landfall.sync;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;
import landfall.LandfallProperties;
import landfall.ontology.LinkType;
import landfall.ontology.ObjectType;
import landfall.ontology.Ontology;
import landfall.search.SearchIndex;
import landfall.search.SearchOutbox;
import landfall.store.Link;
import landfall.store.ObjectStore;
import landfall.store.OntologyObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * On startup: if Postgres is empty, load the pipeline's datasets into it (one
 * transaction). Then rebuild any Elasticsearch index whose document count does not
 * match Postgres, so search can always be recreated from the source of truth.
 */
@Component
class DatasetLoader implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(DatasetLoader.class);
    private static final TypeReference<LinkedHashMap<String, Object>> MAP = new TypeReference<>() {};
    private static final int BATCH = 2000;

    private final LandfallProperties props;
    private final Ontology ontology;
    private final ObjectStore store;
    private final SearchIndex search;
    private final SearchOutbox outbox;
    private final TransactionTemplate tx;
    private final JsonMapper json;

    DatasetLoader(LandfallProperties props, Ontology ontology, ObjectStore store, SearchIndex search,
                  SearchOutbox outbox, TransactionTemplate tx, JsonMapper json) {
        this.props = props;
        this.ontology = ontology;
        this.store = store;
        this.search = search;
        this.outbox = outbox;
        this.tx = tx;
        this.json = json;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!props.loadOnStart()) {
            return;
        }
        if (store.countsByType().isEmpty()) {
            tx.executeWithoutResult(s -> load(props.dataPath()));
        }
        syncSearch();
        outbox.flushAll();
    }

    void load(Path dir) {
        long start = System.nanoTime();
        int objects = 0;
        int links = 0;
        for (ObjectType t : ontology.objectTypes().values()) {
            var batch = new ArrayList<OntologyObject>(BATCH);
            int n = readLines(dir.resolve("objects").resolve(t.name()), row -> {
                Object geometry = row.remove("geometry");
                batch.add(new OntologyObject(t.name(), String.valueOf(row.get(t.primaryKey())),
                        String.valueOf(row.get(t.titleProperty())), row, (String) geometry));
                if (batch.size() == BATCH) {
                    store.insertObjects(batch);
                    batch.clear();
                }
            });
            store.insertObjects(batch);
            objects += n;
        }
        for (LinkType l : ontology.linkTypes().values()) {
            var batch = new ArrayList<Link>(BATCH);
            int n = readLines(dir.resolve("links").resolve(l.name()), row -> {
                String from = String.valueOf(row.remove("from"));
                String to = String.valueOf(row.remove("to"));
                batch.add(new Link(l.name(), from, to, row.isEmpty() ? null : json.writeValueAsString(row)));
                if (batch.size() == BATCH) {
                    store.insertLinks(batch);
                    batch.clear();
                }
            });
            store.insertLinks(batch);
            links += n;
        }
        log.info("loaded {} objects and {} links from {} in {} ms", objects, links, dir, (System.nanoTime() - start) / 1_000_000);
    }

    void syncSearch() {
        Map<String, Long> counts = store.countsByType();
        for (ObjectType t : ontology.objectTypes().values()) {
            long inStore = counts.getOrDefault(t.name(), 0L);
            if (search.count(t) == inStore) {
                continue;
            }
            long start = System.nanoTime();
            search.recreate(t);
            int rejected = search.indexAll(t, store.all(t.name()));
            log.info("indexed {} {} ({} rejected) in {} ms", inStore, t.name(), rejected,
                    (System.nanoTime() - start) / 1_000_000);
        }
    }

    /** Reads every part-*.json file (JSON lines) in a Spark output folder. */
    private int readLines(Path folder, Consumer<LinkedHashMap<String, Object>> sink) {
        if (!Files.isDirectory(folder)) {
            throw new IllegalStateException(folder + " is missing; run the pipeline first");
        }
        int n = 0;
        try (Stream<Path> parts = Files.list(folder)) {
            for (Path part : parts.filter(p -> p.getFileName().toString().startsWith("part-")).sorted().toList()) {
                for (String line : Files.readAllLines(part)) {
                    if (!line.isBlank()) {
                        sink.accept(json.readValue(line, MAP));
                        n++;
                    }
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return n;
    }
}
