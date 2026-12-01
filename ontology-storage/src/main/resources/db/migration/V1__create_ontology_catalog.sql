-- Initial catalog only. Object, link and action storage arrive in P2-P4.
CREATE TABLE ontology_catalog (
    id UUID PRIMARY KEY,
    api_name VARCHAR(128) NOT NULL UNIQUE,
    display_name VARCHAR(256) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ontology_api_name_format CHECK (api_name ~ '^[a-z][a-z0-9_]*$')
);
