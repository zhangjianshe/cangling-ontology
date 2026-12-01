CREATE TABLE ontology_team (
    id UUID PRIMARY KEY,
    slug VARCHAR(64) NOT NULL UNIQUE CHECK (slug ~ '^[a-z][a-z0-9_-]{1,62}[a-z0-9]$'),
    name VARCHAR(256) NOT NULL CHECK (length(btrim(name)) > 0),
    description VARCHAR(4000),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE TABLE ontology_team_member (
    team_id UUID NOT NULL REFERENCES ontology_team(id),
    account_id UUID NOT NULL REFERENCES ontology_account(id),
    role VARCHAR(16) NOT NULL CHECK (role IN ('OWNER','MEMBER')),
    PRIMARY KEY (team_id,account_id)
);
CREATE INDEX ontology_team_member_account ON ontology_team_member(account_id,team_id);
ALTER TABLE ontology_project
    ADD COLUMN owner_account_id UUID REFERENCES ontology_account(id),
    ADD COLUMN owner_team_id UUID REFERENCES ontology_team(id),
    ADD COLUMN team_access VARCHAR(16) NOT NULL DEFAULT 'VIEWER' CHECK (team_access IN ('NONE','VIEWER','EDITOR')),
    ADD COLUMN revision BIGINT NOT NULL DEFAULT 1 CHECK (revision > 0);
-- Old projects had ownership in the membership table. Pick the earliest owner deterministically.
UPDATE ontology_project p SET owner_account_id=(
    SELECT m.account_id FROM ontology_project_member m JOIN ontology_account a ON a.id=m.account_id
    WHERE m.project_id=p.id AND m.role='OWNER' ORDER BY a.created_at,a.id LIMIT 1
);
ALTER TABLE ontology_project ADD CONSTRAINT project_exactly_one_owner CHECK (
    (owner_account_id IS NOT NULL AND owner_team_id IS NULL)
    OR (owner_account_id IS NULL AND owner_team_id IS NOT NULL)
    OR (id='00000000-0000-0000-0000-000000000001' AND owner_account_id IS NULL AND owner_team_id IS NULL)
);
DELETE FROM ontology_project_member m USING ontology_project p WHERE m.project_id=p.id AND m.account_id=p.owner_account_id;
UPDATE ontology_project_member SET role='EDITOR' WHERE role='OWNER';
ALTER TABLE ontology_project_member DROP CONSTRAINT ontology_project_member_role_check;
ALTER TABLE ontology_project_member ADD CONSTRAINT ontology_project_member_role_check CHECK(role IN ('EDITOR','VIEWER'));
-- One authoritative, live permission calculation for listings and direct resource access.
CREATE VIEW ontology_project_access AS
SELECT project_id,account_id,MAX(access_level) AS access_level FROM (
    SELECT id AS project_id,owner_account_id AS account_id,3 AS access_level FROM ontology_project WHERE owner_account_id IS NOT NULL
    UNION ALL
    SELECT p.id,m.account_id,CASE WHEN m.role='OWNER' THEN 3 WHEN p.team_access='EDITOR' THEN 2 ELSE 1 END
    FROM ontology_project p JOIN ontology_team_member m ON p.owner_team_id=m.team_id
    WHERE m.role='OWNER' OR p.team_access<>'NONE'
    UNION ALL
    SELECT project_id,account_id,CASE WHEN role='EDITOR' THEN 2 ELSE 1 END FROM ontology_project_member
) grants GROUP BY project_id,account_id;
