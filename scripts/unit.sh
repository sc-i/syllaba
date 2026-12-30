#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
src=app/src/main/java/ru/stormcage/syllaba
mkdir -p build/unit
javac --release 17 -encoding UTF-8 -d build/unit \
  "$src"/{AutoStartGate,DraftCheck,SmartReplacement,TermRules,SpokenCommands,PassDiff,VersionSelection,Ideographs}.java \
  tests/{AutoStart,Commit,Replacement,TermRule,SpokenCommand,PassDiff}Checks.java
for name in AutoStart Commit TermRule SpokenCommand PassDiff; do
  java -cp build/unit "ru.stormcage.syllaba.${name}Checks"
done
java -cp build/unit ReplacementChecks
