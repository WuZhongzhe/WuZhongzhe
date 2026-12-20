#!/usr/bin/env bash
# 打包成可执行 jar，lib 目录需与 jar 放在同一级
set -e
cd "$(dirname "$0")"

if [ ! -f out/com/team/studymate/Main.class ]; then
  bash build.sh
fi

rm -f study-mate.jar manifest.mf
printf 'Manifest-Version: 1.0\n' > manifest.mf
printf 'Main-Class: com.team.studymate.Main\n' >> manifest.mf
printf 'Class-Path: lib/sqlite-jdbc-3.45.3.0.jar lib/slf4j-api-1.7.36.jar lib/slf4j-nop-1.7.36.jar\n' >> manifest.mf
printf '\n' >> manifest.mf

jar --create --file study-mate.jar --manifest manifest.mf -C out .
rm -f manifest.mf
echo "打包完成：study-mate.jar"
echo "运行方式：java -jar study-mate.jar（需保留 lib 目录）"
