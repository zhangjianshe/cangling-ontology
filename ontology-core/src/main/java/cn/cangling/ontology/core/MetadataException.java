package cn.cangling.ontology.core;

public class MetadataException extends RuntimeException {
    public enum Kind { VALIDATION, NOT_FOUND, CONFLICT }
    private final Kind kind;
    public MetadataException(Kind kind, String message) { super(message); this.kind = kind; }
    public Kind kind() { return kind; }
}
