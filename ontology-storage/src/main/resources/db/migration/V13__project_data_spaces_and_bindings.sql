-- Projects organize work; data spaces own runtime data. Models remain independent.
CREATE TABLE ontology_data_space (
 id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
 project_id UUID NOT NULL UNIQUE REFERENCES ontology_project(id) ON DELETE CASCADE,
 name VARCHAR(256) NOT NULL DEFAULT 'Default data space',
 created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
 UNIQUE(id,project_id)
);
INSERT INTO ontology_data_space(project_id) SELECT id FROM ontology_project;
CREATE TABLE ontology_project_binding (
 project_id UUID NOT NULL,
 ontology_id UUID NOT NULL REFERENCES ontology_catalog(id) ON DELETE CASCADE,
 data_space_id UUID NOT NULL,
 release_number INTEGER,
 revision BIGINT NOT NULL DEFAULT 1 CHECK(revision>0),
 active BOOLEAN NOT NULL DEFAULT TRUE,
 PRIMARY KEY(project_id,ontology_id),
 FOREIGN KEY(data_space_id,project_id) REFERENCES ontology_data_space(id,project_id) ON DELETE CASCADE,
 FOREIGN KEY(ontology_id,release_number) REFERENCES ontology_release(ontology_id,number)
);
INSERT INTO ontology_project_binding(project_id,ontology_id,data_space_id,release_number)
 SELECT r.project_id,r.ontology_id,d.id,(SELECT MAX(number) FROM ontology_release WHERE ontology_id=r.ontology_id)
 FROM ontology_project_reference r JOIN ontology_data_space d ON d.project_id=r.project_id;
CREATE FUNCTION ontology_create_project_data_space() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 INSERT INTO ontology_data_space(project_id) VALUES(NEW.id);
 RETURN NEW;
END $$;
CREATE TRIGGER ontology_project_data_space AFTER INSERT ON ontology_project FOR EACH ROW EXECUTE FUNCTION ontology_create_project_data_space();
CREATE FUNCTION ontology_sync_project_binding() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF TG_OP='DELETE' THEN
  UPDATE ontology_project_binding SET active=FALSE,revision=revision+1 WHERE project_id=OLD.project_id AND ontology_id=OLD.ontology_id;
  RETURN OLD;
 END IF;
 INSERT INTO ontology_project_binding(project_id,ontology_id,data_space_id,release_number)
 SELECT NEW.project_id,NEW.ontology_id,d.id,(SELECT MAX(number) FROM ontology_release WHERE ontology_id=NEW.ontology_id)
 FROM ontology_data_space d WHERE d.project_id=NEW.project_id
 ON CONFLICT(project_id,ontology_id) DO UPDATE SET active=TRUE,revision=ontology_project_binding.revision+1;
 RETURN NEW;
END $$;
CREATE TRIGGER ontology_reference_binding AFTER INSERT OR DELETE ON ontology_project_reference FOR EACH ROW EXECUTE FUNCTION ontology_sync_project_binding();
