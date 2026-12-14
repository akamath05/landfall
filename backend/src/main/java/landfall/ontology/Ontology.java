package landfall.ontology;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import landfall.NotFoundException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.dataformat.yaml.YAMLMapper;

/** The parsed ontology.yaml. Loading fails fast if the file is inconsistent. */
public record Ontology(
        Map<String, ObjectType> objectTypes,
        Map<String, LinkType> linkTypes,
        Map<String, ActionType> actionTypes) {

    /** A link type seen from one of its ends. */
    public record LinkEnd(LinkType link, boolean forward) {
        public String otherType() {
            return forward ? link.to() : link.from();
        }

        public String displayName() {
            return forward || link.reverseDisplayName() == null ? link.displayName() : link.reverseDisplayName();
        }
    }

    public static Ontology load(Path path) {
        try {
            return parse(Files.readString(path));
        } catch (IOException e) {
            throw new IllegalStateException("cannot read ontology " + path, e);
        }
    }

    public static Ontology parse(String yaml) {
        var mapper = YAMLMapper.builder().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
        Ontology raw = mapper.readValue(yaml, Ontology.class);
        var ontology = new Ontology(
                named(raw.objectTypes(), ObjectType::named),
                named(raw.linkTypes(), LinkType::named),
                named(raw.actionTypes(), ActionType::named));
        List<String> problems = ontology.problems();
        if (!problems.isEmpty()) {
            throw new IllegalStateException("invalid ontology: " + String.join("; ", problems));
        }
        return ontology;
    }

    private static <T> Map<String, T> named(Map<String, T> in, BiFunction<T, String, T> namer) {
        var out = new LinkedHashMap<String, T>();
        if (in != null) {
            in.forEach((k, v) -> out.put(k, namer.apply(v, k)));
        }
        return out;
    }

    public ObjectType objectType(String name) {
        ObjectType t = objectTypes.get(name);
        if (t == null) {
            throw new NotFoundException("unknown object type " + name);
        }
        return t;
    }

    public LinkType linkType(String name) {
        LinkType l = linkTypes.get(name);
        if (l == null) {
            throw new NotFoundException("unknown link type " + name);
        }
        return l;
    }

    public ActionType actionType(String name) {
        ActionType a = actionTypes.get(name);
        if (a == null) {
            throw new NotFoundException("unknown action " + name);
        }
        return a;
    }

    /** Every link type touching this object type, in both directions. */
    public List<LinkEnd> linksOf(String type) {
        var ends = new ArrayList<LinkEnd>();
        for (LinkType l : linkTypes.values()) {
            if (l.from().equals(type)) {
                ends.add(new LinkEnd(l, true));
            }
            if (l.to().equals(type)) {
                ends.add(new LinkEnd(l, false));
            }
        }
        return ends;
    }

    List<String> problems() {
        var p = new ArrayList<String>();
        objectTypes.forEach((name, t) -> {
            if (t.properties() == null || !t.properties().containsKey(t.primaryKey())) {
                p.add(name + ": primary key " + t.primaryKey() + " is not a property");
            } else if (!t.properties().containsKey(t.titleProperty())) {
                p.add(name + ": title " + t.titleProperty() + " is not a property");
            }
            if (t.hasPointGeometry() && !(t.properties().containsKey("lat") && t.properties().containsKey("lon"))) {
                p.add(name + ": point geometry needs lat and lon properties");
            }
        });
        linkTypes.forEach((name, l) -> {
            if (!objectTypes.containsKey(l.from()) || !objectTypes.containsKey(l.to())) {
                p.add(name + ": links unknown types " + l.from() + " -> " + l.to());
            }
        });
        actionTypes.forEach((name, a) -> {
            ObjectType t = objectTypes.get(a.objectType());
            if (t == null) {
                p.add(name + ": unknown object type " + a.objectType());
                return;
            }
            a.edits().forEach((prop, edit) -> {
                PropertyDef def = t.properties().get(prop);
                if (def == null || !def.canEdit()) {
                    p.add(name + ": " + prop + " is not an editable property of " + t.name());
                }
                if (edit.param() != null && !a.parameters().containsKey(edit.param())) {
                    p.add(name + ": edit uses unknown parameter " + edit.param());
                }
                if ((edit.param() == null) == (edit.value() == null)) {
                    p.add(name + ": edit of " + prop + " needs exactly one of value or param");
                }
            });
            for (ActionType.Precondition c : a.preconditions()) {
                if (!t.properties().containsKey(c.property())) {
                    p.add(name + ": precondition on unknown property " + c.property());
                }
            }
        });
        return p;
    }
}
