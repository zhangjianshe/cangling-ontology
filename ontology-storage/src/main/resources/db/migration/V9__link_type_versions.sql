-- Retain the immutable identity row and all historical releases; version content lives here.
ALTER TABLE ontology_link_type ADD CONSTRAINT ontology_link_type_scoped_id UNIQUE(ontology_id,id);
CREATE TABLE ontology_link_type_version (
 ontology_id UUID NOT NULL, link_type_id UUID NOT NULL,
 version INTEGER NOT NULL CHECK(version>0), status VARCHAR(16) NOT NULL CHECK(status IN ('DRAFT','PUBLISHED')),
 revision BIGINT NOT NULL DEFAULT 1 CHECK(revision>0), display_name VARCHAR(256) NOT NULL CHECK(length(btrim(display_name))>0), description VARCHAR(4000),
 source_object_type_id UUID NOT NULL, source_version INTEGER NOT NULL CHECK(source_version>0),
 target_object_type_id UUID NOT NULL, target_version INTEGER NOT NULL CHECK(target_version>0),
 cardinality VARCHAR(32) NOT NULL CHECK(cardinality IN ('ONE_TO_ONE','ONE_TO_MANY','MANY_TO_ONE','MANY_TO_MANY')),
 created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,published_at TIMESTAMPTZ,
 PRIMARY KEY(link_type_id,version), CHECK((status='PUBLISHED')=(published_at IS NOT NULL)),
 FOREIGN KEY(ontology_id,link_type_id) REFERENCES ontology_link_type(ontology_id,id),
 FOREIGN KEY(ontology_id,source_object_type_id) REFERENCES ontology_object_type(ontology_id,id),
 FOREIGN KEY(ontology_id,target_object_type_id) REFERENCES ontology_object_type(ontology_id,id),
 FOREIGN KEY(source_object_type_id,source_version) REFERENCES ontology_object_type_version(object_type_id,version),
 FOREIGN KEY(target_object_type_id,target_version) REFERENCES ontology_object_type_version(object_type_id,version)
);
CREATE UNIQUE INDEX ontology_one_link_draft ON ontology_link_type_version(link_type_id) WHERE status='DRAFT';
INSERT INTO ontology_link_type_version(ontology_id,link_type_id,version,status,display_name,description,source_object_type_id,source_version,target_object_type_id,target_version,cardinality,created_at,published_at)
SELECT ontology_id,id,1,'PUBLISHED',display_name,description,source_object_type_id,source_version,target_object_type_id,target_version,cardinality,created_at,created_at FROM ontology_link_type;
DROP TRIGGER validate_link_type ON ontology_link_type;
-- Existing identity content stays immutable, but new draft identities may reference object drafts.
CREATE TRIGGER immutable_link_identity BEFORE UPDATE OR DELETE ON ontology_link_type FOR EACH ROW EXECUTE FUNCTION protect_ontology_release();
CREATE FUNCTION validate_link_type_version() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF TG_OP<>'INSERT' AND OLD.status='PUBLISHED' THEN RAISE EXCEPTION 'Published link versions are immutable' USING ERRCODE='23514'; END IF;
 IF TG_OP='DELETE' THEN RETURN OLD; END IF;
 IF NEW.status='PUBLISHED' AND (
  NOT EXISTS(SELECT 1 FROM ontology_object_type_version WHERE object_type_id=NEW.source_object_type_id AND version=NEW.source_version AND status='PUBLISHED')
  OR NOT EXISTS(SELECT 1 FROM ontology_object_type_version WHERE object_type_id=NEW.target_object_type_id AND version=NEW.target_version AND status='PUBLISHED')
 ) THEN RAISE EXCEPTION 'Link endpoints must be published versions' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END; $$;
CREATE TRIGGER protect_link_type_version BEFORE INSERT OR UPDATE OR DELETE ON ontology_link_type_version FOR EACH ROW EXECUTE FUNCTION validate_link_type_version();
