#!/usr/bin/env sh
set -eu
cd "$(dirname "$0")/.."
./mvnw -q -DskipTests compile
exec java -Xms64m -Xmx192m -cp target/classes io.jvmdoctor.demo.DemoApp "${1:-mixed}" "${2:-180}"
