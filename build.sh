#!/usr/bin/env sh
set -eu

cd "$(dirname "$0")"
mkdir -p build/classes

if command -v javac >/dev/null 2>&1; then
    javac --release 21 -encoding UTF-8 -d build/classes src/*.java
else
    java -m jdk.compiler/com.sun.tools.javac.Main -source 21 -target 21 -encoding UTF-8 -d build/classes src/*.java
fi

if command -v jar >/dev/null 2>&1; then
    jar --create --file build/battleship.jar --main-class Battleship -C build/classes .
else
    java -m jdk.jartool/sun.tools.jar.Main --create --file build/battleship.jar --main-class Battleship -C build/classes .
fi

printf '%s\n' 'Готово: build/battleship.jar'
