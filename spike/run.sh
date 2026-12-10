#!/bin/sh
# Usage (from spike/): ALERTMODE=A|B|C ./run.sh [default|native]
# Runs the AUG-R-1 fault-case harness in a container; output in out/run-<factory>-<mode>.log
M2=${M2:-$HOME/.m2}
F=${1:-default}
M=${ALERTMODE:-B}
mkdir -p out
docker run --rm -e F="$F" -e M="$M" -v "$PWD":/s -v "$PWD/out":/o -v "$M2":/root/.m2 -w /s maven:3.9-eclipse-temurin-21 sh -c '
mvn -q -B -ntp dependency:copy-dependencies -DoutputDirectory=/s/target/lib >/dev/null 2>&1
mvn -q -B -ntp compile 2>&1 | tail -20
mkdir -p /tmpwatch && rm -rf /tmpwatch/*
timeout 250 java -Dalertmode=$M -Dfactory=$F -Djava.io.tmpdir=/tmpwatch -Dorg.slf4j.simpleLogger.defaultLogLevel=warn -cp "target/classes:target/lib/*" spike.Spike > /o/run-$F-$M.log 2>&1; echo exit=$?'
