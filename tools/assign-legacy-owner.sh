#!/usr/bin/env bash
# Administrative operation: requires local Docker access. Never runs on registration.
set -euo pipefail
if [ "$#" -ne 1 ]; then
  echo "Usage: $0 registered-owner-email" >&2
  exit 1
fi
docker exec -i "${ONTOLOGY_DB_CONTAINER:-cangling-ontology-dev}" \
  psql -X -U "${ONTOLOGY_DB_USER:-ontology}" -d "${ONTOLOGY_DB_NAME:-ontology}" \
  -v ON_ERROR_STOP=1 -v target_email="$1" <<'SQL'
BEGIN;
SELECT id FROM ontology_project WHERE id='00000000-0000-0000-0000-000000000001' FOR UPDATE;
SELECT EXISTS(SELECT 1 FROM ontology_account WHERE email=lower(:'target_email')) AS account_exists \gset
\if :account_exists
SELECT EXISTS(
 SELECT 1 FROM ontology_project p
 WHERE p.id='00000000-0000-0000-0000-000000000001'
 AND (p.owner_team_id IS NOT NULL OR p.owner_account_id IS NOT NULL AND p.owner_account_id<>(SELECT id FROM ontology_account WHERE email=lower(:'target_email')))
) AS has_other_owner \gset
\if :has_other_owner
ROLLBACK;
\echo 'Historical project already has another owner. Review it before changing ownership.'
\quit 2
\endif
UPDATE ontology_project SET owner_account_id=(SELECT id FROM ontology_account WHERE email=lower(:'target_email')),
 description='Preserved models migrated from the original workspace.',revision=revision+1
WHERE id='00000000-0000-0000-0000-000000000001'
 AND owner_account_id IS DISTINCT FROM (SELECT id FROM ontology_account WHERE email=lower(:'target_email'));
DELETE FROM ontology_project_member WHERE project_id='00000000-0000-0000-0000-000000000001'
 AND account_id=(SELECT id FROM ontology_account WHERE email=lower(:'target_email'));
UPDATE ontology_catalog SET owner_account_id=(SELECT id FROM ontology_account WHERE email=lower(:'target_email')),legacy_unassigned=FALSE
WHERE legacy_unassigned AND owner_account_id IS NULL AND owner_team_id IS NULL;
COMMIT;
\echo 'Historical project assigned. Refresh your project list.'
\else
ROLLBACK;
\echo 'Account not found. Register the target account first; no ownership was changed.'
\quit 3
\endif
SQL
