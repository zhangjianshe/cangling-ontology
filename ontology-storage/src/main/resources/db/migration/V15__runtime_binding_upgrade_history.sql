CREATE TABLE ontology_binding_upgrade (
 id UUID PRIMARY KEY,
 project_id UUID NOT NULL REFERENCES ontology_project(id) ON DELETE CASCADE,
 ontology_id UUID NOT NULL REFERENCES ontology_catalog(id),
 from_release INTEGER NOT NULL,
 to_release INTEGER NOT NULL CHECK(to_release>from_release),
 executed_by UUID NOT NULL REFERENCES ontology_account(id),
 executed_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
 object_count INTEGER NOT NULL CHECK(object_count>=0),
 before_state JSONB NOT NULL,
 FOREIGN KEY(ontology_id,from_release) REFERENCES ontology_release(ontology_id,number),
 FOREIGN KEY(ontology_id,to_release) REFERENCES ontology_release(ontology_id,number)
);
