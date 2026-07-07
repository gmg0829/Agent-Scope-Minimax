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
# Sync new deps (jline3) from Aliyun mirror into local repo. Idempotent.
ALIYUN="https://maven.aliyun.com/repository/public"
sync_artifact() {
  local coord="$1"
  IFS=':' read -r g a v ext <<< "$coord"
  local gpath="${g//.//}"
  local file
  case "$ext" in
    jar) file="${a}-${v}.jar" ;;
    pom) file="${a}-${v}.pom" ;;
    *) echo "unknown ext: $ext"; return 1 ;;
  esac
  local outdir="${REPO_DIR}/${gpath}/${a}/${v}"
  if [[ ! -f "${outdir}/${file}" ]]; then
    mkdir -p "${outdir}"
    echo "  fetch ${g}:${a}:${v}:${ext}"
    curl -fsSL --connect-timeout 30 -o "${outdir}/${file}"       "${ALIYUN}/${gpath}/${a}/${v}/${file}" || { echo "    FAIL"; rm -f "${outdir}/${file}"; return 1; }
  fi
}

declare -a NEED=(
  "org.jline:jline:3.30.4:pom"
  "org.jline:jline:3.30.4:jar"
  "org.jline:jline-reader:3.30.4:jar"
  "org.jline:jline-terminal:3.30.4:jar"
  "org.jline:jline-builtins:3.30.4:jar"
  "org.jline:jline-style:3.30.4:jar"
  "org.jline:jline-console:3.30.4:jar"
  "org.jline:jline-terminal-jna:3.30.4:jar"
  "org.jline:jline-terminal-jni:3.30.4:jar"
  "org.fusesource.jansi:jansi:2.4.2:jar"
  "net.java.dev.jna:jna:5.17.0:jar"
  "com.googlecode.juniversalchardet:juniversalchardet:1.0.3:jar"
  "com.google.code.findbugs:jsr305:3.0.2:jar"
)
for c in "${NEED[@]}"; do sync_artifact "$c" || true; done

CP=$(find "${REPO_DIR}" -name "*.jar" | tr '\n' ':')

echo "[3/4] javac"
"${JAVA_HOME}/bin/javac" -d "${CLASSES}" -cp "${CP}" -encoding UTF-8 -Xlint:none \
    $(find src/main/java -name "*.java")
echo "  classes: $(find "${CLASSES}" -name '*.class' | wc -l)"

echo "[3.5/4] copy resources"
if [[ -d src/main/resources ]]; then
    # Preserve compiled classes under io/ etc.; only overlay src/main/resources/* on top.
    # Use cp -R (no delete) so we never wipe application .class files.
    cp -R src/main/resources/. "${CLASSES}/"
    echo "  resource files: $(find "${CLASSES}" -maxdepth 2 -mindepth 1 \( -name '*.xml' -o -name '*.properties' -o -name '*.yaml' -o -name '*.yml' -o -name '*.json' \) -not -path '*/io/*' -not -path '*/META-INF/*' | wc -l)"
fi

echo "[4/4] shade -> ${JAR}"
python3 /tmp/build-fat-jar.py \
    --classes "${CLASSES}" \
    --repo "${REPO_DIR}" \
    --out "${JAR}" \
    --main-class "${MAIN_CLASS}"

echo "DONE: ${JAR}"
ls -la "${JAR}"
