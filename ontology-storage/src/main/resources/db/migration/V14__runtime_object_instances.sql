ALTER TABLE ontology_project_binding ADD CONSTRAINT ontology_binding_space_ontology UNIQUE(data_space_id,ontology_id);
CREATE TABLE ontology_object_instance (
 id UUID PRIMARY KEY,
 data_space_id UUID NOT NULL REFERENCES ontology_data_space(id),
 ontology_id UUID NOT NULL,
 object_type_id UUID NOT NULL,
 type_version INTEGER NOT NULL,
 release_number INTEGER NOT NULL,
 object_key VARCHAR(128) NOT NULL CHECK(length(btrim(object_key))>0),
 properties JSONB NOT NULL CHECK(jsonb_typeof(properties)='object'),
 created_by UUID NOT NULL REFERENCES ontology_account(id),
 created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
 revision BIGINT NOT NULL DEFAULT 1 CHECK(revision>0),
 UNIQUE(data_space_id,ontology_id,object_type_id,object_key),
 FOREIGN KEY(data_space_id,ontology_id) REFERENCES ontology_project_binding(data_space_id,ontology_id),
 FOREIGN KEY(ontology_id,object_type_id) REFERENCES ontology_object_type(ontology_id,id),
 FOREIGN KEY(object_type_id,type_version) REFERENCES ontology_object_type_version(object_type_id,version),
 FOREIGN KEY(ontology_id,release_number) REFERENCES ontology_release(ontology_id,number)
);
CREATE INDEX ontology_instance_scope ON ontology_object_instance(data_space_id,ontology_id,object_type_id,created_at,id);
CREATE INDEX ontology_instance_properties ON ontology_object_instance USING GIN(properties);
