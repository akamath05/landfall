package landfall.ontology;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import org.junit.jupiter.api.Test;

class OntologyTest {
    static final Path FILE = Path.of("../ontology/ontology.yaml");

    @Test
    void loadsTheProjectOntology() {
        Ontology o = Ontology.load(FILE);
        assertThat(o.objectTypes()).containsKeys("Storm", "Hospital", "County", "WindSwath");
        assertThat(o.objectType("Hospital").properties().get("status").canEdit()).isTrue();
        assertThat(o.actionType("markEvacuating").objectType()).isEqualTo("Hospital");
    }

    @Test
    void linksOfIncludesBothDirections() {
        Ontology o = Ontology.load(FILE);
        var ends = o.linksOf("County");
        assertThat(ends).anyMatch(e -> e.link().name().equals("hospitalInCounty") && !e.forward());
        assertThat(ends).anyMatch(e -> e.link().name().equals("stormAffectsCounty") && e.displayName().equals("Storms"));
    }

    @Test
    void rejectsLinkToUnknownType() {
        String yaml = """
                objectTypes:
                  A: {primaryKey: id, titleProperty: id, properties: {id: {type: string}}}
                linkTypes:
                  aToB: {from: A, to: B}
                """;
        assertThatThrownBy(() -> Ontology.parse(yaml))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("aToB: links unknown types A -> B");
    }

    @Test
    void rejectsEditOfReadOnlyProperty() {
        String yaml = """
                objectTypes:
                  A: {primaryKey: id, titleProperty: id, properties: {id: {type: string}, s: {type: string}}}
                actionTypes:
                  setS:
                    objectType: A
                    parameters: {v: {type: string}}
                    edits: {s: {param: v}}
                """;
        assertThatThrownBy(() -> Ontology.parse(yaml)).hasMessageContaining("s is not an editable property of A");
    }

    @Test
    void rejectsTyposInKeys() {
        String yaml = """
                objectTypes:
                  A: {primaryKey: id, titleProperty: id, properties: {id: {type: string, editabel: true}}}
                """;
        assertThatThrownBy(() -> Ontology.parse(yaml)).hasMessageContaining("editabel");
    }
}
