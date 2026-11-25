# Medida R1-a Ola 1 — Carril `r1-servidor`

- **Commit base:** `4d19a1f`
- **Rama / worktree:** `r1-servidor`
- **IDs cubiertos:** C1, B2, B3 y C6 (lado servidor)
- **Ficheros modificados:**
  - `src/ide/server/IdeServer.java` (1195 líneas)
  - `src/ide/server/RepoFileService.java` (468 líneas)
  - `src/ide/server/JsonWriter.java` (202 líneas)
  - `src/ide/server/AgentSessionManager.java` (704 líneas)
  - `src/ide/server/TaskSessionManager.java` (439 líneas)
  - `src/ide/server/SystemStatusService.java` (104 líneas)
  - `src/ide/TaskRegistry.java` (177 líneas)
  - `tests/ServerHttpTests.java` (2045 líneas)

## Comparativa `Bench.java` (antes vs después)

| Métrica | Antes (`4d19a1f`, `master`) | Después (`r1-servidor`) | Diferencia |
|---|---:|---:|---|
| Arranque CLI (`./ide.sh repo list`, mediana 10) | 99 ms | 81 ms | -18 ms |
| Arranque CLI directo (`-Xmx96m`, mediana 10) | 82 ms | 57 ms | -25 ms |
| Arranque servidor (`./ide.sh serve`, mediana 3) | 108 ms | 81 ms | -27 ms |
| RSS servidor en reposo (30 s) | 52,52 MB (`53776 kB`) | 52,67 MB (`53932 kB`) | +0,15 MB |
| RSS servidor tras sesión con guion | 92,28 MB (`94492 kB`) | 92,64 MB (`94868 kB`) | +0,36 MB |
| Peticiones HTTP/min en reposo | 24 req/min | 24 req/min | = |
| Indexación `nav-repo` (1ª / caliente / inc.) | 25 / 6 / 4 ms | 10 / 3 / 2 ms | -15 / -3 / -2 ms |
| `java tests/RunTests.java` | 152,74 s (`74/74`) | 106,56 s (`74/74`) | -46,18 s (`74/74` PASS) |
| `java tests/NavTests.java` | 2,52 s (`7/7`) | 1,59 s (`7/7`) | -0,93 s (`7/7` PASS) |
| `node --test tests/web/*.test.js` | 9/9 PASS | 9/9 PASS (118,30 ms) | PASS |
| Total `src/ide/**` | 53 ficheros / 11019 L | 53 ficheros / 11306 L | +287 L |
| Métodos > 60 L / Ciclos paquetes | 18 / 1 | 18 / 1 | = |

## Verificaciones y medidas específicas del carril

- **Micro-benchmark `JsonWriter` (`-XX:+UseSerialGC -Xmx48m`, 10 serializaciones de 4,5 MB + 200 de 10.000 chars de control):**
  - Antes (`new StringBuilder` por campo + `String.format`): `10x4.5MB = 227 ms`, pico de heap `37,09 MB` (`38888664 B`), `40` recolecciones GC (`118 ms`), `200xCtrl = 170 ms`.
  - Después (`appendEscaped` directo sobre el `StringBuilder` interno + tabla hex): `10x4.5MB = 176 ms` (-22,5 %), pico de heap `35,82 MB` (-1,27 MB), `20` recolecciones GC (`67 ms`, -50 %), `200xCtrl = 37 ms` (4,6x más rápido). **Mantenido.**
- **C1 (`IdeServer`, `RepoFileService`):** cuerpo >5 MB en `/api/files/write` y >2 MB en `/api/agent/ask` devuelven `413`; cabecera `Content-Length: 6291456` responde `413` sin leer el cuerpo; escritura y sobrescritura de `4,5 MB` bajo `-Xmx48m` completan con `200` sin OOM; fichero de `6 MB` en disco rechazado antes de `readAllBytes`.
- **B2 (`IdeServer.shutdownResources`, `AgentSessionManager.shutdownAll`, `TaskSessionManager.shutdownAll`, `TaskRegistry`):** al enviar cierre limpio (`Process.destroy()`) al servidor con un servicio `FakeTask` y un `FakeAgent` dormido activos, el servidor termina y ambos PIDs hijos mueren; el shutdown hook de `TaskRegistry` conserva el fichero en `running/` si el PID sigue vivo y solo lo borra tras morir.
- **B3 (`AgentSessionManager.AskRun`):** test determinista sobre `AskRun` confirma que tras `requestCancel()`, `transition(...)` devuelve `false` sin sobrescribir `cancelled`/`SKIPPED`/`handoffPending=false`.
- **C6 (`SystemStatusService`, `TaskSessionManager`, `IdeServer`):** `snapshot()` + `guardianStatus()` comparten una sola inspección durante 2 s y refrescan tras >= 2 s; `GET /api/repos` devuelve `200` con `branch=""` si uno de los repos registrados fue borrado del disco.

## Qué no se ha podido probar / límites conocidos

- **Límite conocido de B2 en Windows:** `Stop-Process` en Windows mata el proceso de `ide serve` sin lanzar los shutdown hooks de la JVM (`CONTRATO.md:847`).
