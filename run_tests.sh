#!/usr/bin/env bash
# Desktop-JVM unit test for the OCR timetable parser.
set -euo pipefail
cd "$(dirname "$0")"
export JAVA_HOME="${JAVA_HOME:-$HOME/workspace/android-toolchain/jdk-17}"
export PATH="$JAVA_HOME/bin:$PATH"
mkdir -p build/test-classes
javac -encoding UTF-8 -d build/test-classes \
  src/com/lzg/studentschedule/BlockDetector.java \
  src/com/lzg/studentschedule/CropPreprocess.java \
  src/com/lzg/studentschedule/TimetableParser.java \
  src/com/lzg/studentschedule/UpdateFeed.java \
  src/com/lzg/studentschedule/ImportReplacer.java \
  test/ParserTest.java test/UpdateFeedTest.java test/ImportReplaceTest.java
java -Dfile.encoding=UTF-8 -cp build/test-classes ParserTest
java -Dfile.encoding=UTF-8 -cp build/test-classes UpdateFeedTest
java -Dfile.encoding=UTF-8 -cp build/test-classes ImportReplaceTest
