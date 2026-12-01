CREATE TABLE ontology_account (
    id UUID PRIMARY KEY,
    email VARCHAR(254) NOT NULL UNIQUE CHECK (email = lower(email)),
    display_name VARCHAR(100) NOT NULL CHECK (length(btrim(display_name)) > 0),
    password_hash VARCHAR(100) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE TABLE ontology_project (
    id UUID PRIMARY KEY,
    name VARCHAR(256) NOT NULL CHECK (length(btrim(name)) > 0),
    description VARCHAR(4000),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE TABLE ontology_project_member (
    project_id UUID NOT NULL REFERENCES ontology_project(id),
    account_id UUID NOT NULL REFERENCES ontology_account(id),
    role VARCHAR(16) NOT NULL CHECK (role IN ('OWNER','EDITOR','VIEWER')),
    PRIMARY KEY (project_id, account_id)
);
-- Old data is preserved, but never assigned to the first public registrant.
INSERT INTO ontology_project(id, name, description)
VALUES ('00000000-0000-0000-0000-000000000001', 'Historical models', 'Unassigned legacy data; administrator must assign an owner.');
ALTER TABLE ontology_catalog ADD COLUMN project_id UUID REFERENCES ontology_project(id);
UPDATE ontology_catalog SET project_id='00000000-0000-0000-0000-000000000001';
ALTER TABLE ontology_catalog ALTER COLUMN project_id SET NOT NULL;
ALTER TABLE ontology_catalog DROP CONSTRAINT ontology_catalog_api_name_key;
ALTER TABLE ontology_catalog ADD CONSTRAINT ontology_catalog_project_name UNIQUE (project_id, api_name);
CREATE INDEX ontology_member_account ON ontology_project_member(account_id, project_id);
