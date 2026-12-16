#!/usr/bin/env bash
# Temporary CI diagnostics wrapper: captures Gradle output and emits a check annotation
# with the error lines so failures can be diagnosed without private step logs.
set -u

name="$1"
shift
mkdir -p ci-logs
log="ci-logs/${name}.log"

set +e
./gradlew "$@" --stacktrace > "$log" 2>&1
status=$?

cat "$log"

if [ "$status" -ne 0 ]; then
  summary="$(
    awk '
      /The following files had format violations:/ { capture=1; count=0 }
      capture { print; count++; if (count > 160) capture=0; next }
      /^e: |error:|FAILED|What went wrong|Execution failed|Caused by:|Unresolved|expected|MissingTranslation|ExtraTranslation|HardcodedText|Lint found|There were failing tests/ { print }
    ' "$log" \
      | head -180 \
      | tr -d '\r' \
      | sed 's/%/%25/g' \
      | tr '\n' '|'
  )"
  echo "::error title=gradle-${name}::${summary}"
  exit "$status"
fi
