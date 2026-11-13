#!/bin/bash
# Compiles and unit-tests every pure-JVM part of the app (core, engine, engine/ml, data/remote, data mappers + all
# tests) WITHOUT Gradle/Maven, for workspaces where Maven/Google repos are blocked but PyPI works.
# The Kotlin compiler comes from the PyPI wheel `kotlin-jupyter-kernel` (bundles kotlinc 2.3.x, coroutines,
# kotlinx-serialization + its compiler plugin). Compiled with -language-version 2.0 -api-version 2.0 (project uses 2.0.20).
# Stand-ins in stubs/: JUnit Assert/@Test + reflective runner, Room annotations, AppDatabase.peek(), OkHttp 4 surface.
# NOT covered: ui/ (Compose), work/, ai/, Room repositories, AppContainer — those only compile in Android Studio.
# Usage: bash tools/jvm-check/run.sh   (from the project root)
set -e
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
W=${WORK:-/tmp/jvm-check}; mkdir -p $W
if [ ! -f $W/jars/kotlin-stdlib.jar ]; then
  pip download --no-deps -q kotlin-jupyter-kernel -d $W
  rm -rf $W/whl && unzip -q -o $W/kotlin_jupyter_kernel-*.whl -d $W/whl && mkdir -p $W/jars
  cp $W/whl/run_kotlin_kernel/jars/kotlin-jupyter-kernel-*-all.jar $W/jars/all.jar
  cp $W/whl/run_kotlin_kernel/jars/kotlin-stdlib-*.jar $W/jars/kotlin-stdlib.jar
  cp $W/whl/run_kotlin_kernel/jars/kotlinx-serialization-core-jvm-*.jar $W/jars/ser-core.jar
  cp $W/whl/run_kotlin_kernel/jars/kotlinx-serialization-json-jvm-*.jar $W/jars/ser-json.jar
  # serialization compiler plugin only (the all-jar also registers a scripting plugin that clashes)
  rm -rf $W/sp && mkdir -p $W/sp && (cd $W/sp && unzip -q -o ../jars/all.jar 'org/jetbrains/kotlinx/serialization/*' 'META-INF/services/org.jetbrains.kotlin.compiler.plugin.*' \
    && for f in META-INF/services/*; do grep -i serializ $f > $f.n || true; mv $f.n $f; [ -s $f ] || rm $f; done && jar cf ../jars/serplugin.jar .)
fi
J=$W/jars; CP="$J/kotlin-stdlib.jar:$J/ser-core.jar:$J/ser-json.jar:$J/all.jar"
cd $ROOT
SRC=$(find app/src/main/java/com/rk/betanalyst/core app/src/main/java/com/rk/betanalyst/engine app/src/main/java/com/rk/betanalyst/data/remote -name '*.kt' ! -name AppContainer.kt
      echo app/src/main/java/com/rk/betanalyst/data/Entities.kt app/src/main/java/com/rk/betanalyst/data/Daos.kt app/src/main/java/com/rk/betanalyst/data/Mappers.kt
      find app/src/test/java -name '*.kt')
rm -rf $W/out
java -Xmx3g -cp $J/all.jar org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 17 \
  -language-version 2.0 -api-version 2.0 -Xplugin=$J/serplugin.jar -classpath "$CP" $SRC tools/jvm-check/stubs/*.kt -d $W/out 2>&1 \
  | grep -v JAVA_TOOL | grep -v "^warning" || true
cd app && java -cp "$W/out:$CP:src/test/resources" testrunner.RunnerKt $W/out com.rk.betanalyst 2>&1 | grep -v JAVA_TOOL
