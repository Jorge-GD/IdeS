#!/usr/bin/env bash
# Uso: prep-verif.sh <pieza> <commit> <contrato.md>
# Monta verif/<pieza>/A y B: arbol (git archive), lanz (copia escribible), classes, compila.sh, ./ide, bin/gh falso, home.
set -eu
P=$1; C=$2; K=$3
JDK=~/Proyectos/IdeFalso-scratch/a0c/jdk/jdk-25.0.5.1+2
REPO=~/Proyectos/IdeFalso
for X in A B; do
  D=~/Proyectos/IdeFalso-scratch/verif/$P/$X
  [ -e "$D" ] && { echo "ya existe $D"; exit 1; }
  mkdir -p "$D"/{arbol,lanz,classes,bin,home,fake}
  git -C $REPO archive "$C" | tar -x -C "$D/arbol"
  git -C $REPO archive "$C" | tar -x -C "$D/lanz"
  cp "$K" "$D/contrato.md"
  cat > "$D/compila.sh" <<EOC
#!/usr/bin/env bash
# Compila arbol/src en classes/ (Java sin dependencias). Uso: ./compila.sh
set -e
D=\$(cd "\$(dirname "\$0")" && pwd); JH=$JDK
mkdir -p "\$D/classes"
"\$JH/bin/javac" -nowarn -encoding UTF-8 -d "\$D/classes" \$(find "\$D/arbol/src" -name '*.java')
(cd "\$D/arbol/src" && find . -type f ! -name '*.java' -exec cp --parents {} "\$D/classes/" \;)
echo "compilado en \$D/classes"
EOC
  cat > "$D/ide" <<EOI
#!/bin/bash
# Lanza IdeFalso con el PATH (bin de esta carpeta primero) y el IDEFALSO_HOME de esta carpeta.
# Sin IDE_MEM: el lanzador entregado (lanz/ide.sh, copia de arbol/). Con IDE_MEM (p. ej. -Xmx96m): java directo sobre classes/.
B="PATH=$D/bin:$JDK/bin:/usr/bin:/bin IDEFALSO_HOME=$D/home IDEFALSO_JAVA_HOME=$JDK"
if [ -n "\${IDE_MEM:-}" ]; then exec /usr/bin/env \$B $JDK/bin/java -XX:+UseSerialGC \$IDE_MEM -cp $D/classes ide.Ide "\$@"; fi
exec /usr/bin/env \$B $D/lanz/ide.sh "\$@"
EOI
  cat > "$D/bin/gh" <<EOG
#!/bin/bash
# gh falso: apunta cada llamada en fake/gh.log. Escena en fake/scene (por defecto nopr); ficheros en fake/scenes/<escena>/.
F=$D/fake
printf '%s|%s|%s\n' "\$(date +%s.%N)" "\$PWD" "\$*" >> \$F/gh.log
S=\$(cat \$F/scene 2>/dev/null || echo nopr); SD=\$F/scenes/\$S
case "\$1 \$2" in
 "pr view") if [ -f \$SD/view.json ]; then cat \$SD/view.json; exit \$(cat \$SD/view.code 2>/dev/null || echo 0)
            else echo "no pull requests found for branch \"\$(git rev-parse --abbrev-ref HEAD)\"" >&2; exit 1; fi;;
 "pr checks") [ -f \$SD/checks.json ] && cat \$SD/checks.json; exit \$(cat \$SD/checks.code 2>/dev/null || echo 0);;
 "run view") [ -f \$SD/log.txt ] && { cat \$SD/log.txt; exit 0; }; echo "no log" >&2; exit 1;;
 "run list") echo '[]'; exit 0;;
 "pr create") echo "\$@" > \$F/last-create.args; echo "https://github.com/acme/demo/pull/77"; exit 0;;
 "auth status") echo "Logged in"; exit 0;;
 *) [ "\$1" = "--version" ] && { echo "gh version 2.91.0 (2025-01-01)"; exit 0; }; echo "fake gh: unknown \$*" >&2; exit 1;;
esac
EOG
  chmod +x "$D/compila.sh" "$D/ide" "$D/bin/gh"
  "$D/compila.sh" >/dev/null
done
echo "listo: verif/$P/A y B sobre $C"
