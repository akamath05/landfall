package landfall.ontology;

public record PropertyDef(PropertyType type, Boolean editable) {
    public boolean canEdit() {
        return Boolean.TRUE.equals(editable);
    }
}
