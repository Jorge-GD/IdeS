#!/usr/bin/env sh
set -eu
SCRIPT_DIR="$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)"
SRC_DIR="$SCRIPT_DIR/src"
BUILD_DIR="$SCRIPT_DIR/build"
CLASSES_DIR="$BUILD_DIR/classes"
STAMP="$CLASSES_DIR/.compiled"
JAR_FILE="$BUILD_DIR/idefalso.jar"
AOT_CLI="$BUILD_DIR/ide-cli.aot"
AOT_SRV="$BUILD_DIR/ide-serve.aot"
AOT_STAMP="$BUILD_DIR/.aot.stamp"

WEB_DIR="$SRC_DIR/ide/web"

if [ -n "${IDEFALSO_JAVA_HOME:-}" ]; then
  JAVA_BIN="${IDEFALSO_JAVA_HOME%/}/bin/java"
  if [ ! -x "$JAVA_BIN" ]; then
    printf 'IdeFalso necesita Java 25. No se encontró java ejecutable en IDEFALSO_JAVA_HOME (%s). Define IDEFALSO_JAVA_HOME con la carpeta del JDK 25.\n' "$JAVA_BIN" >&2
    exit 1
  fi
else
  JAVA_BIN="$(command -v java 2>/dev/null || true)"
  if [ -z "$JAVA_BIN" ]; then
    printf 'IdeFalso necesita Java 25. No se encontró java en el PATH. Define IDEFALSO_JAVA_HOME con la carpeta del JDK 25.\n' >&2
    exit 1
  fi
fi

JAVA_VER_OUT="$("$JAVA_BIN" -version 2>&1 || true)"
JAVA_VER_STR="$(printf '%s\n' "$JAVA_VER_OUT" | sed -n 's/.*version "\([^"]*\)".*/\1/p' | head -n 1)"
if [ -z "$JAVA_VER_STR" ]; then
  JAVA_VER_STR="$(printf '%s\n' "$JAVA_VER_OUT" | sed -n 's/^[^"]*"\([^"]*\)".*/\1/p' | head -n 1)"
fi
case "$JAVA_VER_STR" in
  1.*) JAVA_MAJOR="$(printf '%s' "$JAVA_VER_STR" | sed -n 's/^1\.\([0-9][0-9]*\).*/\1/p')" ;;
  *)   JAVA_MAJOR="$(printf '%s' "$JAVA_VER_STR" | sed -n 's/^\([0-9][0-9]*\).*/\1/p')" ;;
esac

case "$JAVA_MAJOR" in
  ''|*[!0-9]*)
    printf 'IdeFalso necesita Java 25. Está usando %s (versión desconocida). Define IDEFALSO_JAVA_HOME con la carpeta del JDK 25.\n' "$JAVA_BIN" >&2
    exit 1
    ;;
  *)
    if [ "$JAVA_MAJOR" -lt 25 ]; then
      printf 'IdeFalso necesita Java 25. Está usando %s (versión %s). Define IDEFALSO_JAVA_HOME con la carpeta del JDK 25.\n' "$JAVA_BIN" "$JAVA_MAJOR" >&2
      exit 1
    fi
    ;;
esac

NEEDS_BUILD=0
if [ ! -f "$STAMP" ] || [ -n "$(find "$SRC_DIR" -name '*.java' -newer "$STAMP" 2>/dev/null)" ] || { [ -d "$WEB_DIR" ] && [ -n "$(find "$WEB_DIR" -type f -newer "$STAMP" 2>/dev/null)" ]; }; then
  NEEDS_BUILD=1
  rm -rf "$CLASSES_DIR"
  mkdir -p "$CLASSES_DIR"
  find "$SRC_DIR" -name '*.java' -exec "$JAVA_BIN" --module jdk.compiler/com.sun.tools.javac.Main -encoding UTF-8 -d "$CLASSES_DIR" {} +
  if [ -d "$WEB_DIR" ]; then
    mkdir -p "$CLASSES_DIR/ide/web"
    cp "$WEB_DIR"/* "$CLASSES_DIR/ide/web/"
  fi
  touch "$STAMP"
  rm -f "$JAR_FILE" "$AOT_CLI" "$AOT_SRV" "$AOT_STAMP" 2>/dev/null || true
fi

AOT_KEY="$JAVA_BIN|$JAVA_VER_STR"
SAVED_AOT_KEY=""
if [ -f "$AOT_STAMP" ]; then
  IFS= read -r SAVED_AOT_KEY < "$AOT_STAMP" || true
  SAVED_AOT_KEY="$(printf '%s' "$SAVED_AOT_KEY" | tr -d '\r')"
fi

NEEDS_AOT=0
if [ "$NEEDS_BUILD" = "1" ] || [ ! -f "$JAR_FILE" ] || [ ! -f "$AOT_STAMP" ] || [ "$SAVED_AOT_KEY" != "$AOT_KEY" ] || [ -n "$(find "$STAMP" -newer "$AOT_STAMP" 2>/dev/null)" ]; then
  NEEDS_AOT=1
fi

if [ "$NEEDS_AOT" = "1" ]; then
  TMP_JAR="$BUILD_DIR/.tmp-idefalso-$$.jar"
  TMP_CLI="$BUILD_DIR/.tmp-cli-$$.aot"
  TMP_SRV="$BUILD_DIR/.tmp-srv-$$.aot"
  TRAIN_HOME="$BUILD_DIR/.aot-train-home-$$"
  rm -f "$TMP_JAR" "$TMP_CLI" "$TMP_SRV" 2>/dev/null || true
  rm -rf "$TRAIN_HOME" 2>/dev/null || true

  if "$JAVA_BIN" --module jdk.jartool/sun.tools.jar.Main --create --file "$TMP_JAR" -C "$CLASSES_DIR" . >/dev/null 2>&1 && mv -f "$TMP_JAR" "$JAR_FILE" 2>/dev/null; then
    mkdir -p "$TRAIN_HOME" 2>/dev/null || true
    if IDEFALSO_HOME="$TRAIN_HOME" "$JAVA_BIN" -XX:+UseSerialGC -Xmx96m -Xlog:disable -Xlog:all=warning:stderr "-XX:AOTCacheOutput=$TMP_CLI" -cp "$JAR_FILE" ide.Ide repo list >/dev/null 2>&1 && [ -f "$TMP_CLI" ]; then
      mv -f "$TMP_CLI" "$AOT_CLI" 2>/dev/null || rm -f "$TMP_CLI" 2>/dev/null || true
    else
      rm -f "$TMP_CLI" "$AOT_CLI" 2>/dev/null || true
    fi
    if IDEFALSO_HOME="$TRAIN_HOME" "$JAVA_BIN" -XX:+UseSerialGC -Xmx48m -XX:TieredStopAtLevel=1 -XX:ReservedCodeCacheSize=16m -Xlog:disable -Xlog:all=warning:stderr "-XX:AOTCacheOutput=$TMP_SRV" -cp "$JAR_FILE" ide.Ide serve --aot-train >/dev/null 2>&1 && [ -f "$TMP_SRV" ]; then
      mv -f "$TMP_SRV" "$AOT_SRV" 2>/dev/null || rm -f "$TMP_SRV" 2>/dev/null || true
    else
      rm -f "$TMP_SRV" "$AOT_SRV" 2>/dev/null || true
    fi
    rm -rf "$TRAIN_HOME" 2>/dev/null || true
    printf '%s\n' "$AOT_KEY" > "$AOT_STAMP" 2>/dev/null || true
  else
    rm -f "$TMP_JAR" "$JAR_FILE" "$AOT_CLI" "$AOT_SRV" "$AOT_STAMP" 2>/dev/null || true
  fi
fi

CP="$CLASSES_DIR"
if [ -f "$JAR_FILE" ]; then
  CP="$JAR_FILE"
fi

if [ "${1:-}" = "serve" ]; then
  if [ "$CP" = "$JAR_FILE" ] && [ -f "$AOT_SRV" ] && [ "${2:-}" != "--aot-train" ]; then
    exec "$JAVA_BIN" -XX:+UseSerialGC -Xmx48m -XX:TieredStopAtLevel=1 -XX:ReservedCodeCacheSize=16m -Xlog:disable -Xlog:all=warning:stderr "-XX:AOTCache=$AOT_SRV" -cp "$CP" ide.Ide "$@"
  fi
  exec "$JAVA_BIN" -XX:+UseSerialGC -Xmx48m -XX:TieredStopAtLevel=1 -XX:ReservedCodeCacheSize=16m -Xlog:disable -Xlog:all=warning:stderr -cp "$CP" ide.Ide "$@"
fi
if [ "$CP" = "$JAR_FILE" ] && [ -f "$AOT_CLI" ]; then
  exec "$JAVA_BIN" -XX:+UseSerialGC -Xmx96m -Xlog:disable -Xlog:all=warning:stderr "-XX:AOTCache=$AOT_CLI" -cp "$CP" ide.Ide "$@"
fi
exec "$JAVA_BIN" -XX:+UseSerialGC -Xmx96m -Xlog:disable -Xlog:all=warning:stderr -cp "$CP" ide.Ide "$@"
