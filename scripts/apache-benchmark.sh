#!/usr/bin/env bash
set -euo pipefail

PORT="${1:-8080}"
REQUESTS="${2:-10000}"
CONCURRENCY="${3:-250}"

if ! command -v ab >/dev/null 2>&1; then
  echo "Apache Benchmark (ab) is not installed on this PATH."
  echo "Install via: sudo apt install apache2-utils  (or brew install httpd)"
  exit 1
fi

echo "Running Apache Benchmark against http://127.0.0.1:${PORT}/index.html"
ab -n "${REQUESTS}" -c "${CONCURRENCY}" -k "http://127.0.0.1:${PORT}/index.html"

echo "Running Apache Benchmark with dynamic header routing (X-API-Version: 2)"
ab -n "${REQUESTS}" -c "${CONCURRENCY}" -k -H "X-API-Version: 2" "http://127.0.0.1:${PORT}/api/info"
