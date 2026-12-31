#!/usr/bin/env bash
# One-time bootstrap: create a Firebase service account key and store it in the Supabase
# app_secrets table (readable only with the service role). Run this inside the Firebase
# project's Cloud Shell, which is the only place with gcloud credentials for the project.
# Usage: bash fcm-key-setup.sh <SUPABASE_PAT>
set -euo pipefail
PAT="${1:?pass the Supabase access token}"
REF=ikrrdcyoeyzwedebgzbn
PROJECT=crazy-e-books

gcloud config set project "$PROJECT" >/dev/null
SA=$(gcloud iam service-accounts list --project "$PROJECT" --format='value(email)' | grep -m1 'firebase-adminsdk' || true)
if [ -z "$SA" ]; then
  echo "No firebase-adminsdk service account found. Accounts present:"
  gcloud iam service-accounts list --project "$PROJECT"
  exit 1
fi
echo "service account: $SA"

KEY=/tmp/ce-fcm-key.json
gcloud iam service-accounts keys create "$KEY" --iam-account="$SA" --project "$PROJECT"

python3 - "$KEY" <<'PY'
import json, sys
key = open(sys.argv[1]).read()
esc = key.replace("'", "''")
sql = ("insert into public.app_secrets (name, value, updated_at) "
       "values ('fcm_service_account', '%s', now()) "
       "on conflict (name) do update set value = excluded.value, updated_at = now();") % esc
open('/tmp/ce-body.json', 'w').write(json.dumps({"query": sql}))
print("payload bytes:", len(sql))
PY

curl -sS -X POST \
  -H "Authorization: Bearer $PAT" \
  -H "Content-Type: application/json" \
  -d @/tmp/ce-body.json \
  "https://api.supabase.com/v1/projects/$REF/database/query"
echo
shred -u "$KEY" /tmp/ce-body.json 2>/dev/null || rm -f "$KEY" /tmp/ce-body.json
echo "stored in Supabase app_secrets; local key removed"
