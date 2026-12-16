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
    grep -nE '(Step .* found problem|\.(kt|kts|xml|properties):[0-9]+|\.java:[0-9]+|^e: |error:|FAILED|What went wrong|Execution failed|Caused by:|Unresolved|expected|MissingTranslation|ExtraTranslation|HardcodedText|Lint found)' "$log" \
      | head -60 \
      | sed 's/%/%25/g' \
      | tr '\n' '~'
  )"
  summary="${summary//\r/%0D}"
  summary="${summary//~/%0A}"
  echo "::error title=gradle-${name}::${summary}"
  exit "$status"
fi
