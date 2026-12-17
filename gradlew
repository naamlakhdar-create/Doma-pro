#!/usr/bin/env sh

APP_HOME=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
CLASSPATH=$APP_HOME/gradle/wrapper/gradle-wrapper.jar

JAVA_EXE=$JAVA_HOME/bin/java
if [ -z "$JAVA_HOME" ] || [ ! -x "$JAVA_EXE" ]; then
  JAVA_EXE=$(which java)
fi

exec "$JAVA_EXE" \
  -classpath "$CLASSPATH" \
  org.gradle.wrapper.GradleWrapperMain "$@"
