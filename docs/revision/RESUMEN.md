# Revisión R1 — Resumen consolidado (Fases 0–2)

- **Commit revisado:** `aee3137` (`aee3137c2a8aa1f35c4ef1c557441ccae9ac5772`, rama `master`, tras Entrega 3.3)
- **Fecha:** 2026-11-24
- **Entorno de medida:** Linux 7.2.11-200.fc44.x86_64 (amd64), OpenJDK 25.0.4.1, 16 CPUs, Google Chrome 155 headless, Node v22.23.1, `pwsh`
- **Informes base y por carril:**
  - Fase 0: [base.md](base.md) (`tests/Bench.java`)
  - Carril A (Arquitectura): [A-arquitectura.md](A-arquitectura.md)
  - Carril B (Concurrencia y procesos): [B-concurrencia.md](B-concurrencia.md)
  - Carril C (Servidor y ventana): [C-servidor-ventana.md](C-servidor-ventana.md)
  - Carril D (Java moderno): [D-java-moderno.md](D-java-moderno.md)
  - Carril E (Rendimiento): [E-rendimiento.md](E-rendimiento.md)
  - Carril F (Tests y Windows): [F-tests-windows.md](F-tests-windows.md)

## Foto de la línea base (`base.md`)

- **Arranque CLI (`ide repo list`):** `51 ms` con `ide.sh` (`39 ms` directo `-Xmx96m -XX:+UseSerialGC`).
- **Arranque servidor (`ide.sh serve`):** `52 ms` mediana hasta imprimir la URL.
- **RSS del servidor (`-Xmx48m -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -XX:ReservedCodeCacheSize=16m`):** `52,55 MB` en reposo (30 s, heap `7,91 MB`) → `91,34 MB` tras sesión con guion (heap `13,74 MB`). Salto principal medido en Carril E: `+29,13 MB` en la 1.ª petición `/api/nav/outline` al cargar `jdk.compiler` y faultar páginas del heap.
- **Peticiones HTTP/min con ventana abierta y quieta:** `24 req/min` con 0 servicios (`12` `/api/guardian/status` + `12` `/api/status`), o `24 + 12*N req/min` con `N` servicios activos (`+120 req/min` por cada `ask` o tarea en sondeo de 500 ms).
- **Indexación `nav-repo` (13 ficheros):** `10 ms` en frío, `3 ms` mediana en caliente, `2 ms` incremental (1 fichero). (`NavSuite --benchmark` 3.000 clases: `144 ms`, incremental `15 ms`, `13 MB` heap).
- **Tests en verde:** `RunTests.java` `74/74` en `82,76 s`; `NavTests.java` `7/7` en `1,09 s`; `node --test tests/web/core.test.js` `9/9` en `~180 ms`.
- **Tamaño y dependencias:** `53` ficheros `.java` (`11.019` líneas) + `2.411` líneas en `src/ide/web/*`; `18` métodos de >60 líneas; `1` ciclo de paquetes (`ide -> ide.server -> ide.nav -> ide`).

---

## Las 10 propuestas que más valen

Ordenadas por relación **ganancia real / coste / riesgo** (agrupando hallazgos equivalentes entre carriles):

| # | Ids | Gravedad | Qué resuelve y dónde | Ganancia esperada y cómo se mide | Coste | Riesgo |
|---:|---|---|---|---|---|---|
| 1 | **F1, F2** | alta (Windows) | **Windows `CommandLine` y seguridad `cmd /c`** (`CommandLine.java:65,117,134-143`, `TaskRunner.java:358`): no pasar cadenas entrecomilladas a `Path.of`, usar `cmd.exe /d /s /c "<línea>"` como `prueba-vdi.ps1`, bloquear `()` en `validateCmdSafe` y validar `defaultArgs`/`task.filter`. | Evita `InvalidPathException` al lanzar agente con comillas y soporta `mvn.cmd`/`copilot.cmd` en rutas con espacios (`Program Files`); medible con unit tests nuevos en `UnitChecks` y en Windows. | ~75 L | bajo / medio |
| 2 | **B1, B2, B3** | alta | **Tres fallos críticos de concurrencia y ciclo de vida**: (B1) cerrar ventana de 0 bytes y carrera TOCTOU en `JvmLock`; (B2) matar árboles hijos activos en cierre de `IdeServer` sin dejar huérfanos invisibles a `ps`/`stop`; (B3) sincronizar `cancelRun` frente a `executeAskAsync` para no pisar `cancelled` ni escribir `chat.md` tras cancelar. | Cero builds dobles por candado obsoleto, cero procesos huérfanos al cerrar `ide serve`, cero corrupción de estado al cancelar `ask`; medible con tests concurrentes y de cancelación/cierre en `UnitChecks` y `ServerHttpTests`. | ~85 L | bajo |
| 3 | **E1, E2** | alta | **Caché AOT JDK 25 + JAR en `ide.sh` e `ide.ps1`** (`build/idefalso.jar` vía `jdk.jartool` + `ide-cli.aot` / `ide-serve.aot` con sello `.compiled`+JDK; `--aot-train` en `Ide.java` para Windows). | Medido ya en `aee3137`: CLI `43,4 -> 24,4 ms` (**-44%**) y `52,41 -> 45,61 MB` maxrss; `serve` `39,8 -> 24,9 ms` (**-37%**) y `48,18 -> 39,76 MB` RSS (**-8,42 MB**; `-5,76 MB` tras `outline`), sustituyendo lecturas `.class` bajo antivirus en Windows; medible con `Bench.java`. | ~70 L | medio |
| 4 | **C1, E5** | alta | **Topes de memoria en cuerpo HTTP y `writeFile`** (`IdeServer.java:53,1086`, `RepoFileService.java:174`, `JsonWriter.java:145`): alinear `MAX_BODY_BYTES` de 16 MB a 5 MB (413 en exceso, 2 MB en `/ask`), validar `Files.size(target) <= 5 MB` antes de `readAllBytes` en `writeFile` y escapar JSON en el mismo `StringBuilder`. | Elimina `OutOfMemoryError` reproducido bajo `-Xmx48m` (fichero 12 MB en `OomProbe`) y reduce a la mitad picos de heap en escritura/JSON; medible con test HTTP >5 MB (`413`) y `4,5 MB` bajo `-Xmx48m`. | ~45 L | bajo |
| 5 | **F3, F5** | alta | **Acelerar `RunTests` de 82,76 s y quitar espera frágil en Windows** (`RunTests.java:609,801,2589,2655`, `ServerHttpTests.java:1389`, `prueba-vdi.ps1:669`): precompilar `FakeAgent` en `TEST_CLASSES`, quitar `Thread.sleep(1100)` y recompilaciones en `test69`, y esperar `jvm.lock` en `prueba-vdi.ps1:669` en vez de dormir 350 ms. | Medido: `FakeAgent` pasa de `268,7 ms` a `10,3 ms` (~20–25 s menos en `RunTests` + ~4–6 s de `sleep`/recompilación → ~52–58 s; ~15–25 s combinando con F4) y elimina condición de carrera en una máquina Windows lenta; medible con `Bench.java`. | ~60 L | bajo |
| 6 | **C7, C6, B-SSE** | media / alta | **Empuje SSE `GET /api/events` + unificar `ProcessInspector` en reposo** (`IdeServer`, `AgentSessionManager`, `TaskSessionManager`, `SystemStatusService`, `app.js`): sustituir sondeo de 5 s y 500 ms por SSE (`EventSource` + heartbeat 15 s + registro de cierre) y evitar doble consulta a `ProcessInspector` / `/api/guardian/port`. | Medido en Chrome 155 + JDK 25: peticiones en reposo `24 + 12*N -> 0 req/min`, en ejecución `264 + 12*N -> 0 req/min`, latencia `250–500 ms -> 0,14–1,09 ms`; medible con `Bench.java` apartado 4. | +110 Java / -50 JS | medio |
| 7 | **C2, C3** | alta | **Renderizado incremental del DOM y secuencias anti-carrera en `app.js`** (`app.js:208,214-334,574,595,705,712,1422`): separar `renderTree`/`renderTasks`/`renderGuardian`, anexar logs sin resetear scroll ni acumular sin cota, clic de línea O(1) sin re-resaltar 3.000 líneas, `repoSeq`/`fileSeq`, `bannerByRepo` y reintento en `pollTaskRun`. | Cero pérdida de scroll/selección, clic O(1) en ficheros grandes y fin de tareas/banners mezclados o congelados; medible con Playwright/Chrome y `node --test`. | ~160 L | bajo |
| 8 | **A1** | alta | **Romper el ciclo de paquetes `ide -> ide.server -> ide.nav -> ide`** (`JavaLevelResolver.java:3-5,103-114`, `JavaIndex.java:43-46`, `RepoDetector.java:44-69`): desacoplar `ide.nav` de `AppConfig`/`RepoConfig`/`RepoDetector` y quitar `.nonexistent-idefalso-cfg`. | `ide.nav` pasa a paquete hoja puro sin dependencias ascendentes; medible con análisis AST/Tarjan de `Bench.java` (`0` ciclos en `ide.nav`). | ~70 L | bajo |
| 9 | **E3, E4, E6** | alta / media | **Escalar navegación y búsquedas en repos de 3.000 clases y NTFS** (`NavService`, `JavaIndex`, `SymbolStore`, `UsageFinder`, `RepoFileService`): ventana de frescura 1–2 s invalidada por `writeFile`, eliminar doble `Set.copyOf`, cubetas `ArrayList(1)`, quitar `LinkedHashSet` en `findMethod`, `toRealPath` solo en symlinks/dirs, `searchByText` por streaming y corte por `limit` en `UsageFinder`. | `-80-90%` `walkFileTree` en ráfagas de paleta, `-1 a -2 MB` heap en 3.000 clases, `findMethod` y `usages` (`20 ms -> <2 ms`) mucho más rápidos y ~95% menos syscalls `realpath`; medible con `NavSuite --benchmark` y `ServerHttpTests --benchmark`. | ~80 L | bajo |
| 10 | **A2, D1, D3** | alta | **Unificar flujo `ask` / `handoff update` + `sealed Proposal` + `enum HandoffUpdatePolicy`** (`Ide.java:236-446`, `AgentSessionManager.java:166-547`, `HandoffStore.java:21-198`, `AppConfig.java:276-285`): extraer `AgentWorkflow` en `ide` con callbacks (estilo `TaskRunner.RunHooks`) y tipar `Proposal` (4 variantes) y `HandoffUpdatePolicy`. | Elimina ~150 líneas duplicadas/centinelas, quita el `default` mudo de `Proposal` y alinea avisos/reglas entre CLI y servidor; medible por `wc -l`, compilación JDK 25 sin preview y `RunTests` + `ServerHttpTests`. | ~210 L | medio |

*(Menciones relevantes fuera del Top 10, útiles si se desea lote adicional: **A3+C5** partir `IdeServer` con tabla única de rutas y `app.js` en 4 scripts; **F4** partir `RunTests`/`ServerHttpTests` con `TestEnv` común; **B4/B5/B6/B7/B8/B9** streams/atomicidad/reintentos y caché negativa de `ProcessInspector`; **F7/F8** `-Dstdout.encoding=UTF-8` en `ide.ps1` y huecos en `UnitChecks`; **D2/D4/D5/D6** `AppConfig` record, `TaskKind`, `TextEncoding`/`Eol`, `switch` en `isTypePosition`.)*

---

## Choques entre carriles y cómo se resuelven

1. **A2/A4 (refactorización de `Ide.java`, `AgentSessionManager`, `AppConfig`) vs D1/D2/D3/D4/D7 (`sealed` y `enum` sobre las mismas clases):**
   - *Choque:* Si dos worktrees tocan simultáneamente `HandoffStore.Proposal`, `AppConfig`, `Ide.handleAsk` y `AgentSessionManager.executeAskAsync`, habrá conflictos en casi cada método.
   - *Resolución:* En Fase 3, aplicar **D1 + D3** junto con (o inmediatamente antes de) **A2**, y dejar **D2/D4/D7** como paso posterior o separado sobre firmas ya estables.
2. **A3 vs C5 (estructura de `IdeServer.java` y `app.js`) vs `ServerHttpTests.test62`:**
   - *Choque:* A3/C5 proponen una tabla declarativa única de rutas en `IdeServer`, mientras `ServerHttpTests.java:878-884` (`test62`) exige que `IdeServer.registeredRoutes()` coincida exactamente con `docs/api.md` usando literales de ruta. Además, dividir `app.js` en 4 archivos (C5) choca con los cambios de estado/DOM/SSE de C2, C3 y C7.
   - *Resolución:* La tabla `ROUTES` en `IdeServer` debe mantener los mismos strings de ruta (`"GET /api/..."`) usados por `registeredRoutes()`. En la ventana, aplicar **C2/C3/C7** antes de trocear `app.js` en 4 módulos `<script defer>`.
3. **C7 (`docs/revision/C`) vs B-reactiva (`docs/revision/B`) sobre retirar `LogTailReader` y `/output`:**
   - *Choque:* C7 apunta que retirar `LogTailReader` y los endpoints `/output` ahorraría ~80 líneas netas al migrar a SSE. B demuestra que `LogTailReader` da *backpressure* en disco sin gastar heap `-Xmx48m`, permite reanudar tras `Last-Event-ID`, y además `ServerHttpTests` (`test57`, `test59`, `test64`, `test65`) prueba `/output`.
   - *Resolución:* **Conservar `LogTailReader` y los endpoints `/output`**; implementar `GET /api/events` encima (coste neto `+60 a +95 L`), con heartbeat de 15 s y cierre explícito de sesiones SSE en `IdeServer.runBlocking` (`B2`).
4. **E1 (AOT Cache + `idefalso.jar`) vs F5/F7 (`ide.sh`, `ide.ps1`, `test14`, `test19`, `test69`):**
   - *Choque:* E1 cambia `ide.sh`/`ide.ps1` para generar `build/idefalso.jar` y `.aot`, alterando tiempos de arranque en la primera ejecución post-compilación y el apagado de entrenamiento en Windows (`Stop-Process` no ejecuta shutdown hooks).
   - *Resolución:* Resolver primero **F5/F7** (quitar `sleep(1100)`, fijar `-Dstdout.encoding=UTF-8`, evitar recompilaciones dobles en `test69`), y en E1 añadir `serve --aot-train` limpio en `Ide.java` (o entrenar solo CLI en `ide.ps1` si se quiere evitar `serve` en arranque frío).
5. **C1/E5 (`MAX_BODY_BYTES = 5 MB`) vs `IdeServer`:**
   - *Choque:* Reducir el límite de cuerpo requiere código HTTP claro cuando un cliente envía >5 MB.
   - *Resolución:* Responder `413 Payload Too Large` comprobando `Content-Length` y el tope de lectura, y alinear `MAX_READ_BYTES = 5 MB` con `writeFile` (`2 MB` para `/api/agent/ask`).
6. **E3 (caché de frescura 1–2 s en `NavService`) vs ediciones y tests (`test60`):**
   - *Choque:* Omitir `JavaIndex.update()` podría devolver símbolos obsoletos tras guardar un fichero desde el editor.
   - *Resolución:* Invalidar explícitamente la marca de frescura del repo en `IdeServer.handleFilesWrite` y usar TTL corto (1–2 s) solo para cambios externos en disco.

---

## Quién ya lo hizo (propuestas de arquitectura)

| Propuesta | Quién ya lo resolvió | Veredicto | Notas |
|---|---|---|---|
| **A1** — Desacoplar `ide.nav` de `ide` | 14/16 clases de `src/ide/nav/` y `AppConfig.normalizeJavaVersion` en este repo | **Construye** | Ajustar firmas de `JavaLevelResolver`/`JavaIndex` y reutilizar desde `RepoDetector`. |
| **A2** — Unificar flujo `ask` / `handoff-update` CLI ↔ servidor | `src/ide/TaskRunner.java:29-74` (`RunHooks`) en este mismo repo | **Adapta** | Replicar el mismo patrón concreto (`AgentWorkflow` + hooks sin interfaz de un uso). |
| **A3 / C5** — Tabla declarativa `ROUTES` y handlers por dominio en `IdeServer` | proyecto anterior (Gary) | **Adapta** | Tabla única en `IdeServer` + 2 clases paquete-privadas; conservar rutas exactas de `docs/api.md`. |
| **C4** — Cabeceras de seguridad (`frame-ancestors`, `X-Frame-Options`, `Referrer-Policy`) y tope de query | proyecto anterior (Gary) | **Adapta** | Añadir cabeceras defensivas y `MAX_QUERY_PARAMS` manteniendo cookie `HttpOnly; SameSite=Strict`. |
| **C5** — Dividir `app.js` sin bundler | proyecto anterior (Gary) | **Adapta** | 4 `<script defer>` en `index.html`, manteniendo `core.js` puro bajo `node --test`. |
| **A4** — Separar grupos de subcomandos CLI en `Ide.java` | proyecto anterior (Gary) | **Adapta** | Delegar `run`/`tasks`/`ps`/`stop` y consolidar `handleHandoff` dejando `ide.Ide` como entrada única. |
| **A5** — Retención acotada e inventario único de procesos | `HandoffStore.pruneHistory`, `SystemStatusService` y `LinkedHashMap.removeEldestEntry` (JDK) | **Adopta / Adapta** | Eliminar `registerRun` duplicado y mover `guardianStatus`/`inspectPort` a `SystemStatusService`. |
| **A7 / B6** — Escritura atómica unificada y `allocateRunDir` | proyecto anterior (Gary) y `HandoffStore.java:83-97` | **Adapta** | Centralizar en `AppConfig` (dueño de `IDEFALSO_HOME`) y corregir `TaskRegistry` con `CREATE_NEW`/temporal único. |
| **B1** — Candado legible recuperable en Windows | proyecto anterior (Gary) vs `CONTRATO.md:354` | **Construye** | Mantener candado legible (sin `FileChannel.tryLock`) corrigiendo la carrera TOCTOU en `JvmLock`. |
| **C7 / B-SSE** — Empuje en vivo SSE sobre hilos virtuales | Estándar WHATWG `EventSource` + `HttpServer.sendResponseHeaders(200, 0)` + `LogTailReader` | **Adapta / Construye** | Endpoint `/api/events` con heartbeat periódico y registro de cierre limpio. |
| **E1** — Caché AOT JDK 25 sobre JAR autocontenido | JDK 25 JEP 514/515 (`-XX:AOTCacheOutput`) + `jdk.jartool` | **Adopta** | Empaquetar `build/idefalso.jar` al compilar y gestionar `.aot` tras `.compiled`. |

---

## Veredicto consolidado sobre la pregunta reactiva (Carriles B + C)

1. **`java.util.concurrent.Flow` frente a hilos virtuales bloqueantes — DESCARTADO:**
   - Medido en JDK 25 (`-Xmx48m -XX:TieredStopAtLevel=1 -XX:ReservedCodeCacheSize=16m`, 60.000 entregas a 3 suscriptores): `Flow.SubmissionPublisher` tarda **38 ms** y consume **54,4 MB VmRSS**, frente a **27 ms** y **44,5 MB VmRSS** con hilos virtuales + `LinkedBlockingQueue` (**+41% latencia** y **+9,9 MB RSS**). Además, los procesos y `HttpExchange` ya son bloqueantes y `LogTailReader` aporta *backpressure* en disco sin retener buffers en heap.
2. **Server-Sent Events (`EventSource` + `com.sun.net.httpserver`) frente al sondeo actual — VIABLE Y RECOMENDABLE (si se resuelve el cierre):**

| Métrica | Sondeo actual (`aee3137`) | SSE (`EventSource` + `HttpServer`) | Evidencia medida |
|---|---:|---:|---|
| Peticiones/min (ventana quieta) | **24 + 12·N req/min** | **0 nuevas req/min** | `base.md:32` vs `.test-home/rev-C` (Chrome 155) |
| Peticiones/min (1 `ask` + 1 tarea activos) | **264 + 12·N req/min** | **0 req/min de sondeo** | `app.js:598,708` (+120+120) vs stream único |
| Latencia hasta ver línea nueva | **~250 ms media (500 ms máx.)** | **0,14–1,09 ms** | B (`0,14 ms` socket) y C (`1,09 ms` Chrome 155 E2E) |
| Líneas de código (Java + JS) | ~101 L pollers JS + 142 L `/output` | **+60 a +95 L netas** (manteniendo `/output`) | +110–140 L Java / -40–55 L JS |
| Cookie / reconexión / cierre sin fugas | — | **Verificado con condiciones** | Cookie `SameSite=Strict` y `Last-Event-ID` funcionan en Chrome 155; **trampas medidas:** `HttpServer.stop(0)` no despierta hilos SSE y el cierre de socket solo falla en el 2.º `write` → obligatorio heartbeat (`: ping\n\n` c/15 s) y registro de cierre en `IdeServer.runBlocking`. |

---

## Lo descartado (motivo en una línea)

- `-XX:+UseCompactObjectHeaders`: ya medido y descartado en `CONTRATO.md:353` (~133 MB RSS con y sin flag, y falla en JDK 21).
- `StructuredTaskScope` (JEP 505): sigue en preview en JDK 25, prohibido por `CONTRATO.md:718`.
- `Flow.SubmissionPublisher` para streaming interno: un 41 % más lento y +9,9 MB RSS frente a hilos virtuales + `LinkedBlockingQueue` (Carril B).
- `ScopedValue` (JEP 506): oculta dependencias de 1–2 saltos, añade asignaciones por recursión en `DefinitionResolver` y no hereda en `Thread.startVirtualThread` (Carril D).
- Stream `Gatherers` (JEP 485): obliga a envolver `IOException` y copiar sublistas en `JavaSourceParser.parseBatch` frente al bucle actual (Carril D).
- `FileChannel.tryLock` en `JvmLock`: descartado en `CONTRATO.md:354` porque en Windows bloquea leer quién tiene el candado.
- Reescribir `DefinitionResolver` o partirlo antes de ampliar `ide.nav`: acierta 27/27 casos y es rápido (`CONTRATO.md:355`); solo quitar la rama muerta `L112-116` (A6).
- Cambiar `synchronized (nav)` a `ReadWriteLock` en `NavService`: en JDK 25 no fija carriers y las actualizaciones tardan 2–15 ms (Carril B).
- Renombrar ~40 `catch (... ignored)` a `_` y pasar `AgentErrorClassifier`/`SecretRedactor`/`PortCheckResult.ownerType` a `enum`: añade líneas sin quitar ramas ni errores (Carril D).
- Retirar `LogTailReader` y `/output` al introducir SSE: `LogTailReader` evita buffering en heap de 48 MB al reconectar y lo verifican 4 tests HTTP (Carriles B + C).

---

## Lo que está bien y no hay que tocar

- **Seguridad HTTP y confinamiento de rutas:** `HttpRequestSecurity` (Host, Origin, cookie `HttpOnly; SameSite=Strict`, `MessageDigest.isEqual`), `RepoPathGuard` y el escapado `C.escapeHtml` en las 10 inserciones `innerHTML` de `web/`.
- **Motor de ejecución y logs acotados:** `ExternalProcess` (límite de 2 MB en RAM + escritura continua en disco), `LogTailReader` (recorte seguro de UTF-8 por `FileChannel`) y `RepoFileService` (preservación de CRLF/LF y encoding/BOM).
- **Núcleo de navegación en memoria:** `JavaSourceParser` + `SymbolStore` + `UsageFinder` (10 ms en frío / 3 ms en caliente en `nav-repo`, 13 MB heap en 3.000 clases sin retener ASTs).
- **Modelo de datos y lanzadores base:** >30 `record` inmutables, `TypeKind`/`DefinitionCandidate.Kind`/`AuthOutcome` como `enum`, `ide.sh`/`ide.ps1` (comprobación JDK >= 25 y `Get-Item -Force`) y `Format-WindowsArguments` en `prueba-vdi.ps1`.
- **Tests autónomos sin librerías:** `FakeTask`, `NavTests`/`NavSuite` (1,09 s) y `tests/web/core.test.js` (9/9 en 180 ms).
