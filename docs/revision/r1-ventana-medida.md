# Medida R1-a Ola 1 — Carril `r1-ventana`

- **Commit base:** `4d19a1f`
- **Rama / worktree:** `r1-ventana`
- **IDs cubiertos:** C2, C3 y C6 (lado ventana)
- **Ficheros modificados:**
  - `src/ide/web/core.js` (677 líneas)
  - `src/ide/web/app.js` (1733 líneas)
  - `tests/web/core.test.js` (395 líneas)

## Comparativa `Bench.java` (antes vs después)

| Métrica | Antes (`4d19a1f`, `master`) | Después (`r1-ventana`) | Diferencia |
|---|---:|---:|---|
| Arranque CLI (`./ide.sh repo list`, mediana 10) | 99 ms | 73 ms | -26 ms |
| Arranque CLI directo (`-Xmx96m`, mediana 10) | 82 ms | 56 ms | -26 ms |
| Arranque servidor (`./ide.sh serve`, mediana 3) | 108 ms | 71 ms | -37 ms |
| RSS servidor en reposo (30 s) | 52,52 MB (`53776 kB`) | 52,57 MB (`53828 kB`) | +0,05 MB |
| RSS servidor tras sesión con guion | 92,28 MB (`94492 kB`) | 92,91 MB (`95136 kB`) | +0,63 MB |
| Peticiones HTTP/min en reposo (0 `service`) | 24 req/min | 24 req/min | = |
| Indexación `nav-repo` (1ª / caliente / inc.) | 25 / 6 / 4 ms | 10 / 3 / 2 ms | -15 / -3 / -2 ms |
| `java tests/RunTests.java` | 152,74 s (`74/74`) | 104,65 s (`74/74`) | -48,09 s (`74/74` PASS) |
| `java tests/NavTests.java` | 2,52 s (`7/7`) | 1,50 s (`7/7`) | -1,02 s (`7/7` PASS) |
| `node --test tests/web/*.test.js` | 9/9 PASS | 12/12 PASS (107,51 ms) | +3 tests PASS |
| Total `src/ide/**` | 53 ficheros / 11019 L | 53 ficheros / 11019 L | = |
| Métodos > 60 L / Ciclos paquetes | 18 / 1 | 18 / 1 | = |

## Verificación en navegador real (`google-chrome --headless=new` + CDP)

Probado contra `ide serve` real del worktree con 2 repos (`alpha` con tarea `run` `kind=service` en puerto `19876`, tarea `logtask` con `FakeTask`, `BigService.java` de 2.500 líneas, `SlowFile.java`, `FastFile.java`; y `beta`):

1. **Clic en línea O(1) en `BigService.java` (2.500 líneas, línea 1 → línea 1500):**
   - `dtMs = 0,40 ms` (< 5 ms), identidad de nodos DOM conservada (`sameNode1500 = true`, `sameNode100 = true`), `.hl` movida sin re-resaltar, `#cursorStatus = 'Ln 1500, Col 1'`, breadcrumb `'compute29 ▾'`.
2. **`#taskLog` incremental y preservación de scroll:**
   - Con `scrollTop = 10` durante 6,2 s de sondeo de guardián + nueva salida: longitud pasó de `1751` a `1943` (`scrollHeight` `1288 → 1416`) manteniendo `scrollTop = 10`.
   - Estando en el fondo durante 1,6 s: longitud pasó de `1943` a `1992` y siguió al final (`gap = 0`, `scrollTop = 1354`, `clientHeight = 94`, `scrollHeight = 1448`).
3. **Resiliencia C3 (`fileSeq`, `bannerByRepo`, backoff en `pollTaskRun`):**
   - `fileSeq`: respuesta retenida de `SlowFile.java` descartada al abrir `FastFile.java`.
   - `bannerByRepo`: banner visible en `alpha`, oculto al cambiar a `beta`, restaurado al volver a `alpha`.
   - 5 fallos HTTP 500 seguidos en `pollTaskRun`: 5 intentos con deltas `[502, 1006, 2004, 4004]` ms, `#stopTaskBtn` liberado/oculto y `#taskFeedback` en error.
4. **C6 en reposo con `kind=service` (`run.port=19876`) durante 12,2 s:**
   - `0` peticiones extra a `/api/guardian/port` (`2` a `/api/guardian/status`).
5. **Errores JS:** `0` excepciones, `0` errores de consola.

## Qué no se ha podido probar

- Comportamiento interactivo con ratón/teclado de usuario humano en Edge sobre Windows VDI (solo probado en Linux con Chrome headless vía CDP y `node --test`).
