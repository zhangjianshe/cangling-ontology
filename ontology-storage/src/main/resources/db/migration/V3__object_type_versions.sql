-- Keep the stable type identity; all model content is now stored in versions.
CREATE TABLE ontology_object_type_version (
    object_type_id UUID NOT NULL REFERENCES ontology_object_type(id),
    version INTEGER NOT NULL CHECK (version > 0),
    status VARCHAR(16) NOT NULL CHECK (status IN ('DRAFT', 'PUBLISHED')),
    revision BIGINT NOT NULL DEFAULT 1 CHECK (revision > 0),
    display_name VARCHAR(256) NOT NULL CHECK (length(btrim(display_name)) > 0),
    description VARCHAR(4000),
    properties JSONB NOT NULL CHECK (
        jsonb_typeof(properties) = 'array' AND jsonb_array_length(properties) BETWEEN 1 AND 256
    ),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    published_at TIMESTAMPTZ,
    PRIMARY KEY (object_type_id, version),
    CHECK ((status = 'PUBLISHED') = (published_at IS NOT NULL))
);
CREATE UNIQUE INDEX ontology_one_draft ON ontology_object_type_version(object_type_id) WHERE status = 'DRAFT';
INSERT INTO ontology_object_type_version(object_type_id, version, status, display_name, description, properties, created_at)
SELECT id, 1, 'DRAFT', display_name, description, properties, created_at FROM ontology_object_type;

CREATE FUNCTION protect_published_object_type_version() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.status = 'PUBLISHED' THEN
        RAISE EXCEPTION 'Published object type versions are immutable' USING ERRCODE = '23514';
    END IF;
    IF TG_OP = 'DELETE' THEN RETURN OLD; END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER protect_published_object_type_version
BEFORE UPDATE OR DELETE ON ontology_object_type_version
FOR EACH ROW EXECUTE FUNCTION protect_published_object_type_version();
