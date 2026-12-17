#!/bin/sh
# Runs the OBD2 parser check on this computer (needs only a JDK). From anywhere.
set -e
here="$(cd "$(dirname "$0")" && pwd)"
out="$(mktemp -d)"
javac -d "$out" "$here/../../src/com/woody/trucktools/Obd.java" "$here/ObdTest.java"
java -cp "$out" com.woody.trucktools.ObdTest
rm -rf "$out"
