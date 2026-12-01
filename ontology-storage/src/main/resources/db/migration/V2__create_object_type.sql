CREATE TABLE ontology_object_type (
    id UUID PRIMARY KEY,
    ontology_id UUID NOT NULL REFERENCES ontology_catalog(id),
    api_name VARCHAR(128) NOT NULL CHECK (api_name ~ '^[a-z][a-z0-9_]*$'),
    display_name VARCHAR(256) NOT NULL CHECK (length(btrim(display_name)) > 0),
    description VARCHAR(4000),
    properties JSONB NOT NULL CHECK (
        jsonb_typeof(properties) = 'array' AND jsonb_array_length(properties) BETWEEN 1 AND 256
    ),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (ontology_id, api_name)
);
