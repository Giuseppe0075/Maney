#!/bin/bash
# Runs Maven for the backend inside Docker, so no local JDK is needed. Testcontainers works through the Docker socket.
# Usage, from anywhere inside a checkout (worktrees included):  scripts/mvn-docker.sh verify
# It builds the checkout you run it from (the current directory), not the one the script lives in.
# Override the build image with MAVEN_IMAGE=... (default matches backend/Dockerfile's build stage).
set -euo pipefail
backend="$(git rev-parse --show-toplevel)/backend"
exec docker run --rm \
  -v "$backend":/app -w /app \
  -v maney-m2:/root/.m2 \
  -v /var/run/docker.sock:/var/run/docker.sock \
  -e TESTCONTAINERS_HOST_OVERRIDE=host.docker.internal \
  --add-host host.docker.internal:host-gateway \
  "${MAVEN_IMAGE:-maven:3.9-eclipse-temurin-21}" mvn -B "$@"
