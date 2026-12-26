#!/usr/bin/env bash
# End-to-end desktop test of structure-first recognition on the five
# real timetable fixtures. Java does block detection + coordinate
# inference + text parsing (the exact code shipped in the APK);
# RapidOCR stands in for on-device ML Kit between the two Java phases.
# Requires: .ocrvenv with rapidocr-onnxruntime (see README).
set -euo pipefail
cd "$(dirname "$0")"
export JAVA_HOME="${JAVA_HOME:-$HOME/workspace/android-toolchain/jdk-17}"
export PATH="$JAVA_HOME/bin:$PATH"
PY="${OCR_PYTHON:-.ocrvenv/bin/python}"

mkdir -p build/test-classes build/fixture-out
javac -encoding UTF-8 -d build/test-classes \
  src/com/lzg/studentschedule/BlockDetector.java \
  src/com/lzg/studentschedule/CropPreprocess.java \
  src/com/lzg/studentschedule/TimetableParser.java \
  test/FixtureTest.java

for name in cuhk-english week7-chinese week11-chinese cuhksz-sis-fullscreen cusis-week wakeup-dark cuhksz-sis-tablet; do
  img="test-fixtures/$name.jpg"
  out="build/fixture-out/$name"
  mkdir -p "$out"
  echo "=== $name ==="
  "$PY" test/ocr_fixtures.py whole "$img" "$out/lines.tsv"
  java -Dfile.encoding=UTF-8 -cp build/test-classes FixtureTest \
    detect "$img" "$out/lines.tsv" "$out"
  "$PY" test/ocr_fixtures.py crops "$out"
  java -Dfile.encoding=UTF-8 -cp build/test-classes FixtureTest \
    assemble "$img" "$out/lines.tsv" "$out" > "$out/candidates.tsv"
  cat "$out/candidates.tsv"
  "$PY" test/score_fixtures.py "$name" "$out/candidates.tsv"
done
