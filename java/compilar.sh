#!/bin/sh
# Compila el motor (Java de la app de Android) a JavaScript con TeaVM y lo copia a js/engine.js.
# Necesita Java 17+ y Maven.
set -e
cd "$(dirname "$0")"
mvn -q -B package
cp target/js/engine.js ../js/engine.js
echo "Listo: js/engine.js"
