#!/usr/bin/env bash
# One-time copy of the whole database (public schema) from SOURCE_DB_URL to TARGET_DB_URL, then a row-count check.
# Both are postgres:// connection strings (with sslmode=require for Neon / Supabase). The source is only read.
# Refuses to run when the target already has tables, so it can never overwrite data.
set -euo pipefail
: "${SOURCE_DB_URL:?missing}" "${TARGET_DB_URL:?missing}"
work=$(mktemp -d)

counts() {   # "table rows" for every table in public, sorted
  psql "$1" -X -qAt -F ' ' -c "select table_name, (xpath('/row/c/text()', query_to_xml(format('select count(*) as c from public.%I', table_name), false, true, '')))[1]::text
    from information_schema.tables where table_schema = 'public' and table_type = 'BASE TABLE' order by 1"
}

echo "== target must be empty"
n=$(psql "$TARGET_DB_URL" -X -qAt -c "select count(*) from information_schema.tables where table_schema = 'public'")
if [ "$n" != "0" ]; then echo "The target already has $n tables in public. Nothing copied (use a fresh database)."; exit 1; fi

echo "== source tables"
counts "$SOURCE_DB_URL" | tee "$work/src.txt"

echo "== dump (source is only read)"
pg_dump "$SOURCE_DB_URL" --schema=public --no-owner --no-privileges -Fc -f "$work/db.dump"
pg_restore -l "$work/db.dump" | grep -v ' SCHEMA - public ' > "$work/list.txt"   # public already exists on the target

echo "== restore"
pg_restore --no-owner --no-privileges --exit-on-error -L "$work/list.txt" -d "$TARGET_DB_URL" "$work/db.dump"

echo "== check: every table, same number of rows"
counts "$TARGET_DB_URL" > "$work/dst.txt"
if diff "$work/src.txt" "$work/dst.txt"; then
  echo "OK: $(wc -l < "$work/src.txt") tables, $(awk '{s+=$2} END {print s}' "$work/src.txt") rows copied, all counts match."
else
  echo "MISMATCH: the counts above differ (left = source, right = target). Do not switch DB_URL."; exit 1
fi
