#!/usr/bin/env bash
# Build script that bypasses Maven (which is slow due to WSL/network plugins).
# Uses javac + a Python shade-equivalent to produce a fat jar.
set -euo pipefail

PROJECT_ROOT="/mnt/c/Users/bangsun/orca/projects/Agent-Scope/code-assistant"
REPO_DIR="/tmp/.m2/repository"
TARGET="${PROJECT_ROOT}/target"
CLASSES="${TARGET}/classes"
JAR="${TARGET}/code-assistant.jar"
MAIN_CLASS="io.agentscope.demo.CodeAssistantApp"
JAVA_HOME="/home/gaominggang/workspace/tools/jdk-17.0.19+10"

cd "${PROJECT_ROOT}"

echo "[1/4] clean"
rm -rf "${TARGET}"
mkdir -p "${CLASSES}"

echo "[2/4] build classpath from repo"
CP=$(find "${REPO_DIR}" -name "*.jar" | tr '\n' ':')

echo "[3/4] javac"
"${JAVA_HOME}/bin/javac" -d "${CLASSES}" -cp "${CP}" -encoding UTF-8 -Xlint:none \
    $(find src/main/java -name "*.java")
echo "  classes: $(find "${CLASSES}" -name '*.class' | wc -l)"

echo "[4/4] shade -> ${JAR}"
python3 /tmp/build-fat-jar.py \
    --classes "${CLASSES}" \
    --repo "${REPO_DIR}" \
    --out "${JAR}" \
    --main-class "${MAIN_CLASS}"

echo "DONE: ${JAR}"
ls -la "${JAR}"
