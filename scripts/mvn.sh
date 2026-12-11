#!/usr/bin/env bash
# Runs ./mvnw with the arguments given. Uses the local JDK when there is a Java 21 or newer; otherwise runs the same
# command in the eclipse-temurin:21-jdk image, so a machine without a JDK (and the git hooks on it) still works.
# Docker mode: the repository is mounted at /w, the Maven repository is $MVN_DOCKER_M2 (default ~/.m2), and the
# container runs as you, so target/ is not left owned by root.
set -euo pipefail
cd "$(dirname "$0")/.."

if java -version 2>&1 | grep -Eq 'version "(2[1-9]|[3-9][0-9])'; then
  exec ./mvnw "$@"
fi

command -v docker >/dev/null || { echo "mvn.sh: no Java 21 and no docker: install a JDK 21 or Docker" >&2; exit 1; }
m2="${MVN_DOCKER_M2:-$HOME/.m2}"
mkdir -p "$m2"
exec docker run --rm --user "$(id -u):$(id -g)" -e HOME=/tmp/home \
  -v "$PWD":/w -v "$m2":/tmp/home/.m2 -w /w \
  eclipse-temurin:21-jdk ./mvnw "$@"
