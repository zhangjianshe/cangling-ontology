#!/usr/bin/env bash
set -euo pipefail
task_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
task_env_file="${ONTOLOGY_ENV_FILE:-$HOME/.config/cangling-ontology/dev.env}"
if [ -f "$task_env_file" ]; then
  set -a
  source "$task_env_file"
  set +a
fi
: "${JAVA_HOME:?Set JAVA_HOME to a Java 21 installation}"
cd "$task_root"
# Keep the running classpath immutable while Maven rebuilds target/.
task_source_jar="$task_root/ontology-server/target/ontology-server-0.1.0-SNAPSHOT.jar"
read -r task_jar_hash task_checksum_path < <(sha256sum "$task_source_jar")
task_runtime_dir="${XDG_CACHE_HOME:-$HOME/.cache}/cangling-ontology/runtime"
mkdir -p "$task_runtime_dir"
chmod 700 "$task_runtime_dir"
task_runtime_jar="$task_runtime_dir/$task_jar_hash.jar"
if [ ! -f "$task_runtime_jar" ]; then
  task_pending_jar="$(mktemp "$task_runtime_dir/.pending.XXXXXX")"
  cp "$task_source_jar" "$task_pending_jar"
  mv -n "$task_pending_jar" "$task_runtime_jar"
  rm -f "$task_pending_jar"
fi
exec "$JAVA_HOME/bin/java" -jar "$task_runtime_jar" \
  --spring.profiles.active=postgres --server.address=127.0.0.1 --server.port="${SERVER_PORT:-4174}" \
  --spring.web.resources.static-locations="file:$task_root/ontology-server/src/main/resources/static/"
