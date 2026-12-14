package landfall.api;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import landfall.ontology.Ontology;
import landfall.ontology.Ontology.LinkEnd;
import landfall.store.LinkedObject;
import landfall.store.ObjectStore;
import landfall.store.OntologyObject;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
class ObjectController {
    record LinkSummary(String linkType, String displayName, String otherType, boolean forward, long count) {}

    record ObjectDetail(OntologyObject object, List<LinkSummary> links) {}

    record Stats(Map<String, Long> objects, long links) {}

    private final Ontology ontology;
    private final ObjectStore store;

    ObjectController(Ontology ontology, ObjectStore store) {
        this.ontology = ontology;
        this.store = store;
    }

    @GetMapping("/ontology")
    Ontology ontology() {
        return ontology;
    }

    @GetMapping("/stats")
    Stats stats() {
        return new Stats(store.countsByType(), store.countLinks());
    }

    @GetMapping("/objects/{type}")
    List<OntologyObject> many(@PathVariable String type, @RequestParam String ids) {
        ontology.objectType(type);
        List<String> list = Arrays.stream(ids.split(",")).map(String::strip).filter(s -> !s.isEmpty()).toList();
        if (list.size() > 1000) {
            throw new IllegalArgumentException("at most 1000 ids");
        }
        return store.findAll(type, list);
    }

    @GetMapping("/objects/{type}/{id}")
    ObjectDetail one(@PathVariable String type, @PathVariable String id) {
        ontology.objectType(type);
        OntologyObject o = store.get(type, id);
        List<LinkSummary> links = ontology.linksOf(type).stream()
                .map(end -> new LinkSummary(end.link().name(), end.displayName(), end.otherType(), end.forward(),
                        store.countLinked(end, id)))
                .toList();
        return new ObjectDetail(o, links);
    }

    @GetMapping("/objects/{type}/{id}/links/{linkType}")
    List<LinkedObject> linked(@PathVariable String type, @PathVariable String id, @PathVariable String linkType,
                              @RequestParam(defaultValue = "500") int limit) {
        ontology.objectType(type);
        var link = ontology.linkType(linkType);
        LinkEnd end;
        if (link.from().equals(type)) {
            end = new LinkEnd(link, true);
        } else if (link.to().equals(type)) {
            end = new LinkEnd(link, false);
        } else {
            throw new IllegalArgumentException(linkType + " does not connect to " + type);
        }
        return store.linked(end, id, Limits.clamp(limit));
    }
}
