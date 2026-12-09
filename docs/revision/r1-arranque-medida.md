# Revisión R1-a Ola 2 — Carril `r1-arranque`

- **Commit base:** `bee8875` (`master`)
- **Rama / worktree:** `r1-arranque`
- **IDs cubiertos:** F3, F5 (tests) y E1
- **Ficheros modificados:**
  - `src/ide/Ide.java` (830 líneas)
  - `ide.sh` (119 líneas)
  - `ide.ps1` (202 líneas)
  - `tests/RunTests.java` (3282 líneas)
  - `tests/ServerHttpTests.java` (2059 líneas)

## Comparativa `Bench.java` (3 pasadas antes vs 3 pasadas después, máquina en reposo)

| Métrica | Antes (`bee8875`, 3 pasadas) | Mediana antes | Después (`r1-arranque`, 3 pasadas) | Mediana después | Diferencia |
|---|---|---:|---|---:|---|
| Arranque CLI (`./ide.sh repo list`, mediana 10) | 58 / 51 / 51 ms | 51 ms | 52 / 51 / 51 ms | 51 ms | 0 ms *(ver nota CLI)* |
| Arranque CLI directo (`-cp build/classes`, sin AOT) | 45 / 39 / 39 ms | 39 ms | 40 / 39 / 40 ms | 40 ms | +1 ms |
| Arranque servidor (`./ide.sh serve`, mediana 3) | 61 / 61 / 60 ms | 61 ms | 40 / 40 / 40 ms | **40 ms** | **-21 ms (-34,4 %)** |
| RSS servidor `Bench` reposo 30 s (`startServerDirect`, sin AOT) | 52,76 / 52,74 / 52,87 MB | 52,76 MB | 52,89 / 52,74 / 52,95 MB | 52,89 MB | +0,13 MB |
| RSS servidor `Bench` tras sesión (`startServerDirect`, sin AOT) | 94,35 / 92,66 / 91,67 MB | 92,66 MB | 92,90 / 92,06 / 92,35 MB | 92,35 MB | -0,31 MB |
| Peticiones HTTP/min en reposo | 24 / 24 / 24 req/min | 24 req/min | 24 / 24 / 24 req/min | 24 req/min | = |
| Indexación `nav-repo` (1ª / caliente / inc.) | 11/3/2, 11/3/2, 11/3/2 ms | 11 / 3 / 2 ms | 11/3/2, 11/3/2, 11/3/2 ms | 11 / 3 / 2 ms | = |
| `java tests/RunTests.java` | 83,97 / 83,35 / 83,28 s (`74/74`) | 83,35 s | 65,83 / 65,70 / 65,89 s (`76/76`) | **65,83 s** | **-17,52 s (-21,0 %)** *(con +2 tests)* |
| `java tests/NavTests.java` | 1,06 / 1,04 / 1,04 s (`7/7`) | 1,04 s | 1,03 / 1,06 / 1,03 s (`7/7`) | 1,03 s | -0,01 s |
| `node --test tests/web/*.test.js` | 12/12 PASS (87,43 ms) | — | 12/12 PASS (89,39 ms) | — | PASS |
| Total `src/ide/**` | 53 ficheros / 11411 L | — | 53 ficheros / 11516 L | — | +105 L |
| Métodos > 60 L / Ciclos paquetes | 18 / 1 | — | 18 / 1 | — | = |

> **Nota sobre `Bench.java` apartado 3 y apartado 1:**
> - `Bench.java` (`startServerDirect`, líneas 990-999) arranca el servidor directamente con `-cp build/classes` sin pasar por `ide.sh`, por lo que no utiliza `idefalso.jar` ni `ide-serve.aot`. Medido aparte en reposo a los 30 s arrancando con `./ide.sh serve` (con `ide-serve.aot`) frente a `java -cp build/classes` (sin AOT): `VmRSS` baja de **48,72 MB** (`49.888 kB`) a **44,64 MB** (`45.708 kB`, **-4,08 MB / -8,4 %**; `VmHWM`: `49.888 -> 49.536 kB`).
> - En el apartado 1 de `Bench.java`, `./ide.sh repo list` ejecuta `java -version` + `find` en shell y 2 subprocesos `git rev-parse` (`demo` y `nav`), que dominan los 51 ms. Medido en directo sobre `IDEFALSO_HOME` vacío (sin subprocesos `git`), `java -XX:AOTCache=build/ide-cli.aot -cp build/idefalso.jar` baja de **21,3 ms** (`build/classes`) a **15,7 ms** (**-5,6 ms / -26,3 %**); con 2 repos `git`, el arranque directo pasa de `39,7 ms` a `38,2 ms`.

## Medidas específicas de E1 (primer arranque, tamaños y trampa `.aot`)

- **Primer arranque tras compilar (`rm -rf build && ./ide.sh repo list`, 3 pasadas):**
  - Antes (solo `javac`): `862,1 ms`, `787,2 ms`, `798,8 ms` (mediana **`798,8 ms`**).
  - Después (`javac` + `idefalso.jar` + `ide-cli.aot` + `ide-serve.aot`): `1730,3 ms`, `1737,5 ms`, `1743,8 ms` (mediana **`1737,5 ms`**, `+938,7 ms` una sola vez al compilar).
  - Con `pwsh -NoProfile -NonInteractive -File ./ide.ps1 repo list`: **`2143,5 ms`**.
- **Tamaños generados en `build/`:**
  - `build/idefalso.jar`: `313.047 B` (`0,30 MB`)
  - `build/ide-cli.aot`: `12.623.872 B` (`12,04 MB`)
  - `build/ide-serve.aot`: `19.013.632 B` (`18,13 MB`)
- **Trampa de E1 (`-Xlog:disable -Xlog:all=warning:stderr`):**
  - Con `build/idefalso.jar` reempaquetado sin actualizar `.aot.stamp`: `./ide.sh repo list` sale con código `0`, `stdout` intacta (`(sin repositorios registrados)`) y las 4 líneas de aviso AOT redirigidas a `stderr`.
  - Carga AOT verificada con `-Xlog:aot=info`: `Opened AOT cache build/ide-cli.aot` y `Opened AOT cache build/ide-serve.aot`.

## Verificaciones específicas del carril (TDD)

- **TDD en rojo previo (`74/76`):** `test75` falló al no existir `FakeAgent.class` en `TEST_CLASSES` y `test76` falló con `Error: Opción desconocida en serve: --aot-train`.
- **F3 (`RunTests.java`, `ServerHttpTests.java`):** `test75_precompiledFakeAgentInRunTestsAndServerHttpTests` verifica `FakeAgent.class` en `TEST_CLASSES` y que `agent.command` usa `-cp ... FakeAgent` sin `FakeAgent.java` en ambas suites.
- **F5 en tests (`RunTests.java`):** eliminados los `Thread.sleep(1100)` en `test14` y `test19` (sustituidos por `Files.setLastModifiedTime` sobre `.compiled`) y eliminada la doble compilación de `src/` en `test69` (`ide.ps1` reutiliza el `build/` compilado por `ide.sh`).
- **E1 (`Ide.java`, `ide.sh`, `ide.ps1`):** `test76_aotCacheJarServeTrainAndFallback` verifica `serve --aot-train` (< 10 s y `git status` limpio), creación de `idefalso.jar`, `ide-cli.aot`, `ide-serve.aot` y `.aot.stamp` tanto en `ide.sh` como en `ide.ps1`, `ide.sh serve` sirviendo `/` y `/api/status`, trampa de caché vieja (`stdout` limpio y aviso en `stderr`), arranque sin `.aot`, regeneración por cambio de `.aot.stamp` y tolerancia ante fallo de entrenamiento (`exitCode=0`). `test68_ps1FilesArePureAscii` y `Parser::ParseFile` en `pwsh` pasan en verde.

## Qué no se ha podido probar

- Ejecución nativa de `ide.ps1` bajo Windows PowerShell 5.1 y bajo el antivirus de una máquina Windows con poca RAM (se probó en Linux con `pwsh` 7.4.6).
