#!/usr/bin/env bash
set -e
cd "$(dirname "$0")"

if [ ! -f src/com/team/studymate/Main.java ]; then
  echo "[ERROR] Cannot find src/com/team/studymate/Main.java"
  exit 1
fi

CP=""
for jar in lib/*.jar; do
  [ -e "$jar" ] || continue
  CP="$CP:$jar"
done
CP="${CP#:}"

rm -rf out && mkdir -p out
find src -name '*.java' > .sources.txt
javac -encoding UTF-8 -cp "$CP" -d out @.sources.txt
rm -f .sources.txt
echo "[OK] Compiled successfully. Output folder: out"
