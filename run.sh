#!/usr/bin/env bash
set -e
cd "$(dirname "$0")"

echo "=================================================="
echo "  Student ID Benefits Management System (Java)   "
echo "=================================================="

mkdir -p out

if command -v javac >/dev/null 2>&1; then
  echo "[1/2] Compiling Java classes in dependency order..."
  javac -encoding UTF-8 -d out -cp "lib/*" \
    src/sibms/Config.java \
    src/sibms/Auth.java \
    src/sibms/Json.java \
    src/sibms/StaticFiles.java \
    src/sibms/Db.java \
    src/sibms/Api.java \
    src/sibms/Main.java
  echo "[Compilation successful!]"
else
  if [ -f "out/sibms/Main.class" ]; then
    echo "javac not found, using pre-compiled classes in 'out'..."
  else
    echo "ERROR: Java JDK not found. Install JDK 11 or newer." >&2
    exit 1
  fi
fi

echo "[2/2] Starting server..."
java -cp "out:lib/*" sibms.Main
