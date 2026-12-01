ALTER TABLE ontology_object_type ADD CONSTRAINT ontology_object_type_scoped_id UNIQUE (ontology_id, id);
CREATE TABLE ontology_link_type (
    id UUID PRIMARY KEY,
    ontology_id UUID NOT NULL REFERENCES ontology_catalog(id),
    api_name VARCHAR(128) NOT NULL CHECK (api_name ~ '^[a-z][a-z0-9_]*$'),
    display_name VARCHAR(256) NOT NULL CHECK (length(btrim(display_name)) > 0),
    description VARCHAR(4000),
    source_object_type_id UUID NOT NULL,
    source_version INTEGER NOT NULL CHECK (source_version > 0),
    target_object_type_id UUID NOT NULL,
    target_version INTEGER NOT NULL CHECK (target_version > 0),
    cardinality VARCHAR(32) NOT NULL CHECK (cardinality IN ('ONE_TO_ONE','ONE_TO_MANY','MANY_TO_ONE','MANY_TO_MANY')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (ontology_id, api_name),
    FOREIGN KEY (ontology_id, source_object_type_id) REFERENCES ontology_object_type(ontology_id, id),
    FOREIGN KEY (ontology_id, target_object_type_id) REFERENCES ontology_object_type(ontology_id, id),
    FOREIGN KEY (source_object_type_id, source_version) REFERENCES ontology_object_type_version(object_type_id, version),
    FOREIGN KEY (target_object_type_id, target_version) REFERENCES ontology_object_type_version(object_type_id, version)
);
CREATE FUNCTION validate_link_type() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP <> 'INSERT' THEN
        RAISE EXCEPTION 'Link type definitions are immutable' USING ERRCODE = '23514';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM ontology_object_type_version WHERE object_type_id=NEW.source_object_type_id AND version=NEW.source_version AND status='PUBLISHED')
       OR NOT EXISTS (SELECT 1 FROM ontology_object_type_version WHERE object_type_id=NEW.target_object_type_id AND version=NEW.target_version AND status='PUBLISHED') THEN
        RAISE EXCEPTION 'Link endpoints must be published versions' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER validate_link_type BEFORE INSERT OR UPDATE OR DELETE ON ontology_link_type
FOR EACH ROW EXECUTE FUNCTION validate_link_type();
