-- Shared visual metadata is independent of immutable schema versions and releases.
CREATE TABLE ontology_object_type_presentation (
 ontology_id UUID NOT NULL, object_type_id UUID NOT NULL,
 icon VARCHAR(32) NOT NULL CHECK(icon IN ('diamond','pin','sensor','user','building','document','alert','task','layers','globe')),
 revision BIGINT NOT NULL DEFAULT 1 CHECK(revision>0),
 PRIMARY KEY(object_type_id),
 FOREIGN KEY(ontology_id,object_type_id) REFERENCES ontology_object_type(ontology_id,id)
);
CREATE INDEX ontology_presentation_scope ON ontology_object_type_presentation(ontology_id,object_type_id);
