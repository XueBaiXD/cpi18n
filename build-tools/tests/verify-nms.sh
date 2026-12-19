#!/usr/bin/env bash
# Give this script an packaged release jar. Do not recompile plugin sources.
set -euo pipefail
cd "$(dirname "$0")/../.."
: "${1:?Usage: bash build-tools/tests/verify-nms.sh target/<release>.jar}"
jar=$1
test -f "$jar" || { echo "Missing artifact: $jar" >&2; exit 1; }
java21=${JAVA21_HOME:-'/c/Program Files/Java/jdk-21'}
java8=${JAVA8_HOME:-'/c/Program Files/Java/azul-1.8.0_492'}
case $(uname -s) in MINGW*|MSYS*|CYGWIN*) sep=';' ;; *) sep=':' ;; esac
mkdir -p target
out=$(mktemp -d target/nms-check-XXXXXXXX)
"$java21/bin/javac" --release 8 -Xlint:-options -proc:none -encoding UTF-8 -classpath "$jar" -sourcepath build-tools/tests/nms -d "$out" build-tools/tests/nms/net/bai/cpi18n/tests/nms/NmsRegressionTest.java
for jdk in "$java8" "$java21"; do
    echo "Checking NMS with $jdk against $jar"
    "$jdk/bin/java" -Xverify:all -cp "$jar$sep$out" net.bai.cpi18n.tests.nms.NmsRegressionTest
done
