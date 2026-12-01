CREATE TABLE ontology_resource_version (
 ontology_id UUID NOT NULL REFERENCES ontology_catalog(id),
 kind VARCHAR(32) NOT NULL CHECK(kind IN ('OBJECT_TYPE','LINK_TYPE','ACTION_TYPE')),
 resource_id UUID NOT NULL, version INTEGER NOT NULL CHECK(version>0),
 definition JSONB NOT NULL CHECK(jsonb_typeof(definition)='object'),
 PRIMARY KEY(ontology_id,kind,resource_id,version)
);
CREATE TABLE ontology_change_set (
 id UUID PRIMARY KEY, ontology_id UUID NOT NULL REFERENCES ontology_catalog(id),
 title VARCHAR(256) NOT NULL CHECK(length(btrim(title))>0),
 base_release INTEGER NOT NULL CHECK(base_release>=0), revision BIGINT NOT NULL DEFAULT 1,
 status VARCHAR(16) NOT NULL DEFAULT 'OPEN' CHECK(status IN ('OPEN','PUBLISHED')),
 created_by UUID REFERENCES ontology_account(id), created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
 UNIQUE(ontology_id,id)
);
CREATE TABLE ontology_change_entry (
 change_set_id UUID NOT NULL REFERENCES ontology_change_set(id),
 kind VARCHAR(32) NOT NULL CHECK(kind IN ('OBJECT_TYPE','LINK_TYPE','ACTION_TYPE')),
 resource_id UUID NOT NULL, version INTEGER NOT NULL CHECK(version>0), expected_resource_revision BIGINT NOT NULL CHECK(expected_resource_revision>0),
 PRIMARY KEY(change_set_id,kind,resource_id)
);
CREATE TABLE ontology_release (
 ontology_id UUID NOT NULL REFERENCES ontology_catalog(id), number INTEGER NOT NULL CHECK(number>0),
 title VARCHAR(256) NOT NULL, change_set_id UUID REFERENCES ontology_change_set(id),
 created_by UUID REFERENCES ontology_account(id), created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
 manifest JSONB NOT NULL CHECK(jsonb_typeof(manifest)='object'),
 PRIMARY KEY(ontology_id,number), UNIQUE(change_set_id)
);
INSERT INTO ontology_resource_version
SELECT o.ontology_id,'OBJECT_TYPE',v.object_type_id,v.version,
 jsonb_build_object('objectTypeId',v.object_type_id,'apiName',o.api_name,'version',v.version,'revision',v.revision,'status',v.status,'displayName',v.display_name,'description',v.description,'properties',v.properties)
FROM ontology_object_type_version v JOIN ontology_object_type o ON o.id=v.object_type_id WHERE v.status='PUBLISHED';
INSERT INTO ontology_resource_version
SELECT ontology_id,'LINK_TYPE',id,1,to_jsonb(l)||jsonb_build_object('apiName',api_name,'displayName',display_name,'sourceObjectTypeId',source_object_type_id,'sourceVersion',source_version,'targetObjectTypeId',target_object_type_id,'targetVersion',target_version,'version',1,'revision',1) FROM ontology_link_type l;
WITH latest AS (
 SELECT DISTINCT ON(ontology_id,kind,resource_id) * FROM ontology_resource_version ORDER BY ontology_id,kind,resource_id,version DESC
), manifests AS (
 SELECT ontology_id,jsonb_agg(jsonb_build_object('kind',kind,'resourceId',resource_id,'version',version,'definition',definition) ORDER BY kind,resource_id) resources FROM latest GROUP BY ontology_id
)
INSERT INTO ontology_release(ontology_id,number,title,manifest)
SELECT m.ontology_id,1,'Historical baseline',jsonb_build_object('resources',m.resources,'dependencies',COALESCE((SELECT jsonb_agg(jsonb_build_object('kind',r.kind,'resourceId',r.resource_id,'version',r.version,'definition',r.definition) ORDER BY r.resource_id,r.version) FROM ontology_resource_version r WHERE r.ontology_id=m.ontology_id AND r.kind='OBJECT_TYPE' AND EXISTS(SELECT 1 FROM ontology_link_type l WHERE l.ontology_id=m.ontology_id AND ((l.source_object_type_id=r.resource_id AND l.source_version=r.version) OR (l.target_object_type_id=r.resource_id AND l.target_version=r.version)))),'[]'::jsonb)) FROM manifests m;
CREATE FUNCTION protect_ontology_release() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN RAISE EXCEPTION 'Published resource snapshots and releases are immutable' USING ERRCODE='23514'; END; $$;
CREATE TRIGGER immutable_resource_version BEFORE UPDATE OR DELETE ON ontology_resource_version FOR EACH ROW EXECUTE FUNCTION protect_ontology_release();
CREATE TRIGGER immutable_ontology_release BEFORE UPDATE OR DELETE ON ontology_release FOR EACH ROW EXECUTE FUNCTION protect_ontology_release();
CREATE FUNCTION protect_ontology_change_set() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF OLD.status='PUBLISHED' THEN RAISE EXCEPTION 'Published change sets are immutable' USING ERRCODE='23514'; END IF;
 IF TG_OP='DELETE' THEN RETURN OLD; END IF; RETURN NEW;
END; $$;
CREATE TRIGGER immutable_published_change_set BEFORE UPDATE OR DELETE ON ontology_change_set FOR EACH ROW EXECUTE FUNCTION protect_ontology_change_set();
CREATE FUNCTION protect_ontology_change_entry() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE parent_status VARCHAR;
BEGIN
 SELECT status INTO parent_status FROM ontology_change_set WHERE id=COALESCE(NEW.change_set_id,OLD.change_set_id) FOR UPDATE;
 IF parent_status='PUBLISHED' THEN RAISE EXCEPTION 'Published change entries are immutable' USING ERRCODE='23514'; END IF;
 IF TG_OP='DELETE' THEN RETURN OLD; END IF; RETURN NEW;
END; $$;
CREATE TRIGGER immutable_published_change_entry BEFORE INSERT OR UPDATE OR DELETE ON ontology_change_entry FOR EACH ROW EXECUTE FUNCTION protect_ontology_change_entry();
