# Revisión R1 — Fase 0: Medidas base

- **Commit:** `aee3137` (`aee3137c2a8aa1f35c4ef1c557441ccae9ac5772`, rama `master`)
- **Fecha:** 2026-11-24 18:36:17 CET
- **Entorno:** Linux 7.2.11-200.fc44.x86_64 (amd64), JDK 25.0.4.1 (OpenJDK 64-Bit Server VM), CPUs=16
- **Nota de contrato:** `-XX:+UseCompactObjectHeaders` ya fue medido y descartado (~133 MB RSS con y sin el flag) y no se repite.

## 1. Arranque de la CLI (`ide repo list`)

| Modo | Mediana (ms) | Mín (ms) | Máx (ms) | 10 ejecuciones en caliente (ms) |
|---|---:|---:|---:|---|
| `./ide.sh repo list` (wrapper + JVM `-Xmx96m -XX:+UseSerialGC`) | 51 | 50 | 51 | 51, 51, 50, 51, 51, 51, 51, 50, 51, 51 |
| `java -XX:+UseSerialGC -Xmx96m -cp build/classes ide.Ide repo list` | 39 | 38 | 41 | 38, 40, 40, 38, 38, 39, 38, 39, 41, 40 |

## 2. Arranque del servidor (`./ide.sh serve`)

- Tiempo hasta imprimir la línea con la URL (`IdeFalso escuchando en http://127.0.0.1:...`), 3 ejecuciones en caliente:
  - **Mediana:** **52 ms**
  - **Lecturas:** 52, 50, 60 ms

## 3. RSS y memoria del servidor (`-XX:+UseSerialGC -Xmx48m -XX:TieredStopAtLevel=1 -XX:ReservedCodeCacheSize=16m`)

| Momento | VmRSS (kB) | VmRSS (MB) | VmHWM (kB) | VmHWM (MB) | Heap usado (MB) | Heap máx (MB) |
|---|---:|---:|---:|---:|---:|---:|
| En reposo (30 s) | 53808 | 52.55 | 53808 | 52.55 | 7.91 | 46.44 |
| Tras sesión con guion (5 ficheros, 3 `ask` FakeAgent, 2 tareas, 5 búsquedas paleta) | 93536 | 91.34 | 93536 | 91.34 | 13.74 | 46.44 |

## 4. Peticiones HTTP por minuto con la ventana abierta y quieta

- **Navegador:** `/usr/bin/google-chrome` (headless, pestaña abierta y quieta 60 s tras 6 s de asentamiento).
- **Escenario:** 2 repos registrados (demo, nav), 0 tareas kind=service activas. Nota: app.js:1522 lanza refreshGuardianAndStatus cada 5 s (GET /api/guardian/status + GET /api/status); si el repo activo tuviera N tareas kind=service con puerto, checkServicePorts añadiria N*12 req/min adicionales.
- **Total en 60 s:** **24 peticiones/min**

| Ruta HTTP | Peticiones en 60 s |
|---|---:|
| `/api/guardian/status` | 12 |
| `/api/status` | 12 |

## 5. Indexación de navegación (`tests/fixtures/nav-repo`, 13 ficheros `.java`)

| Operación | Tiempo (ms) | Detalle |
|---|---:|---|
| 1ª indexación (fría en esta JVM) | 10 | parsed=13/13 |
| Indexación completa en caliente (mediana de 10) | 3 | valores: 4, 3, 3, 3, 3, 3, 3, 2, 2, 2 ms |
| Reindexado incremental (1 fichero tocado) | 2 | parsed=1, skipped=12 |

## 6. Duración de suites de tests

| Suite | Código salida | Duración (ms) | Duración (s) | Resumen |
|---|---:|---:|---:|---|
| `java tests/RunTests.java` | 0 | 82759 | 82.76 | Resumen: 74/74 tests en verde. |
| `java tests/NavTests.java` | 0 | 1094 | 1.09 | Resumen: 7/7 tests en verde. |

## 7. Tamaño y dependencias del código

- **Total en `src/ide/**`:** 53 ficheros `.java`, 11019 líneas.

### 7.1 Las 10 clases Java más largas (`src/ide/**`)

| # | Fichero | Paquete | Líneas |
|---:|---|---|---:|
| 1 | `src/ide/nav/DefinitionResolver.java` | `ide.nav` | 1155 |
| 2 | `src/ide/server/IdeServer.java` | `ide.server` | 1144 |
| 3 | `src/ide/Ide.java` | `ide` | 725 |
| 4 | `src/ide/server/AgentSessionManager.java` | `ide.server` | 582 |
| 5 | `src/ide/nav/JavaSourceParser.java` | `ide.nav` | 547 |
| 6 | `src/ide/TaskRunner.java` | `ide` | 490 |
| 7 | `src/ide/server/RepoFileService.java` | `ide.server` | 461 |
| 8 | `src/ide/server/TaskSessionManager.java` | `ide.server` | 394 |
| 9 | `src/ide/RepoDetector.java` | `ide` | 346 |
| 10 | `src/ide/AppConfig.java` | `ide` | 312 |

### 7.2 Otros ficheros relevantes (web, scripts y tests)

| Fichero | Líneas |
|---|---:|
| `src/ide/web/app.js` | 1529 |
| `src/ide/web/core.js` | 620 |
| `src/ide/web/index.html` | 107 |
| `src/ide/web/styles.css` | 155 |
| `ide.sh` | 61 |
| `ide.ps1` | 93 |
| `prueba-vdi.ps1` | 888 |
| `tests/RunTests.java` | 3015 |
| `tests/ServerHttpTests.java` | 1722 |
| `tests/NavSuite.java` | 440 |
| `tests/UnitChecks.java` | 415 |
| `tests/FakeAgent.java` | 334 |
| `tests/FakeTask.java` | 291 |
| `tests/web/core.test.js` | 311 |

### 7.3 Métodos de más de 60 líneas en `src/ide/**` (AST `JavacTask.parse`)

| # | Fichero | Clase | Método | Rango | Líneas |
|---:|---|---|---|---|---:|
| 1 | `src/ide/server/IdeServer.java` | `IdeServer` | `handleExchange` | L163-L343 | 181 |
| 2 | `src/ide/Ide.java` | `Ide` | `handleHandoff` | L157-L304 | 148 |
| 3 | `src/ide/Ide.java` | `Ide` | `handleAsk` | L306-L447 | 142 |
| 4 | `src/ide/server/AgentSessionManager.java` | `AgentSessionManager` | `executeAskAsync` | L321-L439 | 119 |
| 5 | `src/ide/nav/DefinitionResolver.java` | `DefinitionResolver` | `resolveExpressionTypes` | L649-L745 | 97 |
| 6 | `src/ide/TaskRunner.java` | `TaskRunner` | `launchAndStream` | L301-L391 | 91 |
| 7 | `src/ide/nav/DefinitionResolver.java` | `DefinitionResolver` | `resolveTypeSymbols` | L809-L893 | 85 |
| 8 | `src/ide/nav/DefinitionResolver.java` | `DefinitionResolver` | `definitionAt` | L64-L147 | 84 |
| 9 | `src/ide/Ide.java` | `Ide` | `handleRepo` | L77-L155 | 79 |
| 10 | `src/ide/ExternalProcess.java` | `ExternalProcess` | `run` | L64-L141 | 78 |
| 11 | `src/ide/ProcessInspector.java` | `ProcessInspector` | `listExternal` | L84-L161 | 78 |
| 12 | `src/ide/server/RepoFileService.java` | `RepoFileService` | `writeFile` | L143-L219 | 77 |
| 13 | `src/ide/server/TaskSessionManager.java` | `TaskSessionManager` | `executeTaskAsync` | L284-L358 | 75 |
| 14 | `src/ide/Ide.java` | `Ide` | `handleRun` | L472-L545 | 74 |
| 15 | `src/ide/server/RepoPathGuard.java` | `RepoPathGuard` | `resolveInside` | L21-L89 | 69 |
| 16 | `src/ide/AgentRunner.java` | `AgentRunner` | `runOnce` | L68-L134 | 67 |
| 17 | `src/ide/server/AgentSessionManager.java` | `AgentSessionManager` | `executeHandoffUpdateAsync` | L441-L504 | 64 |
| 18 | `src/ide/nav/JavaSourceParser.java` | `JavaSourceParser` | `extractClass` | L199-L259 | 61 |

### 7.4 Dependencias entre paquetes (`src/ide/**`) y ciclos

| Paquete | Ficheros `.java` |
|---|---:|
| `ide` | 26 |
| `ide.nav` | 16 |
| `ide.server` | 11 |

| Paquete origen | Paquete destino | Ficheros con dependencia |
|---|---|---:|
| `ide` | `ide.server` | 1 |
| `ide.nav` | `ide` | 2 |
| `ide.server` | `ide` | 5 |
| `ide.server` | `ide.nav` | 2 |

- **Ciclos entre paquetes detectados:** 1
  - `ide -> ide.server -> ide.nav -> ide` (SCC: `ide`, `ide.server`, `ide.nav`)
