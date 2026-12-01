-- Ontologies and projects are siblings. Preserve IDs and every legacy reference.
ALTER TABLE ontology_catalog
 ADD COLUMN owner_account_id UUID REFERENCES ontology_account(id),
 ADD COLUMN owner_team_id UUID REFERENCES ontology_team(id),
 ADD COLUMN team_access VARCHAR(16) NOT NULL DEFAULT 'VIEWER' CHECK(team_access IN ('NONE','VIEWER','EDITOR')),
 ADD COLUMN legacy_unassigned BOOLEAN NOT NULL DEFAULT FALSE;
UPDATE ontology_catalog o SET owner_account_id=p.owner_account_id,owner_team_id=p.owner_team_id,team_access=p.team_access,
 legacy_unassigned=(p.owner_account_id IS NULL AND p.owner_team_id IS NULL)
FROM ontology_project p WHERE o.project_id=p.id;
ALTER TABLE ontology_catalog ADD CONSTRAINT ontology_exactly_one_owner CHECK(
 (owner_account_id IS NOT NULL AND owner_team_id IS NULL AND NOT legacy_unassigned)
 OR(owner_account_id IS NULL AND owner_team_id IS NOT NULL AND NOT legacy_unassigned)
 OR(owner_account_id IS NULL AND owner_team_id IS NULL AND legacy_unassigned));
CREATE TABLE ontology_member(
 ontology_id UUID NOT NULL REFERENCES ontology_catalog(id),
 account_id UUID NOT NULL REFERENCES ontology_account(id),
 role VARCHAR(16) NOT NULL CHECK(role IN ('VIEWER','EDITOR')),
 PRIMARY KEY(ontology_id,account_id));
INSERT INTO ontology_member SELECT o.id,m.account_id,m.role FROM ontology_catalog o JOIN ontology_project_member m ON m.project_id=o.project_id;
CREATE TABLE ontology_project_share(
 ontology_id UUID NOT NULL REFERENCES ontology_catalog(id),
 project_id UUID NOT NULL REFERENCES ontology_project(id),
 PRIMARY KEY(ontology_id,project_id));
CREATE TABLE ontology_project_reference(
 project_id UUID NOT NULL REFERENCES ontology_project(id),
 ontology_id UUID NOT NULL REFERENCES ontology_catalog(id),
 PRIMARY KEY(project_id,ontology_id),
 FOREIGN KEY(ontology_id,project_id) REFERENCES ontology_project_share(ontology_id,project_id) ON DELETE CASCADE);
INSERT INTO ontology_project_share SELECT id,project_id FROM ontology_catalog;
INSERT INTO ontology_project_reference SELECT project_id,id FROM ontology_catalog;
ALTER TABLE ontology_catalog DROP CONSTRAINT ontology_catalog_project_name;
-- Existing projects could reuse names under the same new owner. Keep names and IDs intact;
-- API names are ontology-local labels, not owner-global identifiers.
ALTER TABLE ontology_catalog DROP COLUMN project_id;
CREATE INDEX ontology_reference_ontology ON ontology_project_reference(ontology_id,project_id);
CREATE VIEW ontology_intrinsic_access AS
SELECT ontology_id,account_id,MAX(access_level) AS access_level FROM(
 SELECT id AS ontology_id,owner_account_id AS account_id,3 AS access_level FROM ontology_catalog WHERE owner_account_id IS NOT NULL
 UNION ALL
 SELECT o.id,m.account_id,CASE WHEN m.role='OWNER' THEN 3 WHEN o.team_access='EDITOR' THEN 2 ELSE 1 END
 FROM ontology_catalog o JOIN ontology_team_member m ON m.team_id=o.owner_team_id
 WHERE m.role='OWNER' OR o.team_access<>'NONE'
 UNION ALL
 SELECT ontology_id,account_id,CASE WHEN role='EDITOR' THEN 2 ELSE 1 END FROM ontology_member
) g GROUP BY ontology_id,account_id;
CREATE VIEW ontology_access AS
SELECT ontology_id,account_id,MAX(access_level) AS access_level FROM(
 SELECT * FROM ontology_intrinsic_access
 UNION ALL
 SELECT r.ontology_id,a.account_id,1 AS access_level FROM ontology_project_reference r JOIN ontology_project_access a ON a.project_id=r.project_id
) g GROUP BY ontology_id,account_id;
