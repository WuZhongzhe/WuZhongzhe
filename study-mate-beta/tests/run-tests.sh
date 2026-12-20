#!/usr/bin/env bash
set -e
cd "$(dirname "$0")/.."

if [ ! -f out/com/team/studymate/Main.class ]; then
  echo "[INFO] Build output not found, compiling first..."
  bash build.sh
fi

CP="out"
for jar in lib/*.jar; do
  [ -e "$jar" ] || continue
  CP="$CP:$jar"
done

javac -encoding UTF-8 -cp "$CP" -d out tests/TestRunner.java
java -Dfile.encoding=UTF-8 -cp "$CP" com.team.studymate.tests.TestRunner
echo "[OK] All tests passed."
