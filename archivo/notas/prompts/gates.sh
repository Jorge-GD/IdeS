#!/usr/bin/env bash
# Uso: gates.sh <worktree> <etiqueta>
# Corre las 4 baterías en el worktree, con la salida en ronda8/bat-<etiqueta>-*.log,
# y escribe una línea por batería. Lánzalo dentro de la jaula.
set -u
WT=$1; TAG=$2
OUT=$HOME/Proyectos/IdeFalso-scratch/ronda8
B=$OUT/bclasses-$TAG
cd "$WT" || exit 2
java tests/RunTests.java      > "$OUT/bat-$TAG-runtests.log" 2>&1; r1=$?
java tests/NavTests.java      > "$OUT/bat-$TAG-navtests.log" 2>&1; r2=$?
node --test tests/web/*.test.js > "$OUT/bat-$TAG-webtests.log" 2>&1; r3=$?
rm -rf "$B"; mkdir -p "$B"
{ java --module jdk.compiler/com.sun.tools.javac.Main -encoding UTF-8 -d "$B" \
    $(find src -name '*.java') tests/FakeAgent.java tests/BenchOracleRunner.java tests/BenchEvidenciasTests.java \
  && java -cp "$B" BenchEvidenciasTests; } > "$OUT/bat-$TAG-bench.log" 2>&1; r4=$?
echo "RunTests rc=$r1 $(grep -h '^Resumen' "$OUT/bat-$TAG-runtests.log" | tail -n 1)"
echo "NavTests rc=$r2 $(grep -h '^Resumen' "$OUT/bat-$TAG-navtests.log" | tail -n 1)"
echo "web      rc=$r3 $(grep -hE '^# (pass|fail) ' "$OUT/bat-$TAG-webtests.log" | tr '\n' ' ')"
echo "Bench    rc=$r4 $(grep -h '^Resumen' "$OUT/bat-$TAG-bench.log" | tail -n 1)"
for f in runtests navtests bench; do grep -h '^FAIL' "$OUT/bat-$TAG-$f.log" | head -n 5; done
grep -hE '^not ok' "$OUT/bat-$TAG-webtests.log" | head -n 5
