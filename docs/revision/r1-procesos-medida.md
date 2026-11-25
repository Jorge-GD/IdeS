# Medida R1-a Ola 1 — Carril `r1-procesos`

- **Commit base:** `4d19a1f`
- **Rama / worktree:** `r1-procesos`
- **IDs cubiertos:** F1, F2, B1 y F5 (`prueba-vdi.ps1`)
- **Ficheros modificados:**
  - `src/ide/CommandLine.java` (262 líneas)
  - `src/ide/JvmLock.java` (223 líneas)
  - `prueba-vdi.ps1` (908 líneas)
  - `tests/UnitChecks.java` (545 líneas)

## Comparativa `Bench.java` (antes vs después)

| Métrica | Antes (`4d19a1f`, `master`) | Después (`r1-procesos`) | Diferencia |
|---|---:|---:|---|
| Arranque CLI (`./ide.sh repo list`, mediana 10) | 99 ms | 88 ms | -11 ms |
| Arranque CLI directo (`-Xmx96m`, mediana 10) | 82 ms | 77 ms | -5 ms |
| Arranque servidor (`./ide.sh serve`, mediana 3) | 108 ms | 113 ms | +5 ms |
| RSS servidor en reposo (30 s) | 52,52 MB (`53776 kB`) | 52,43 MB (`53684 kB`) | -0,09 MB |
| RSS servidor tras sesión con guion | 92,28 MB (`94492 kB`) | 90,85 MB (`93032 kB`) | -1,43 MB |
| Peticiones HTTP/min en reposo | 24 req/min | 24 req/min | = |
| Indexación `nav-repo` (1ª / caliente / inc.) | 25 / 6 / 4 ms | 13 / 3 / 5 ms | -12 / -3 / +1 ms |
| `java tests/RunTests.java` | 152,74 s (`74/74`) | 115,53 s (`74/74`) | -37,21 s (`74/74` PASS) |
| `java tests/NavTests.java` | 2,52 s (`7/7`) | 1,69 s (`7/7`) | -0,83 s (`7/7` PASS) |
| `node --test tests/web/*.test.js` | 9/9 PASS | 9/9 PASS (141,85 ms) | PASS |
| Total `src/ide/**` | 53 ficheros / 11019 L | 53 ficheros / 11124 L | +105 L |
| Métodos > 60 L / Ciclos paquetes | 18 / 1 | 18 / 1 | = |

## Verificaciones específicas del carril

- **F1 (`CommandLine.splitCommand`):** test en rojo previo con `InvalidPathException` en `"cmd-\0-bad arg1"` y paso a verde al omitir `Path.of` con `"` y capturar `InvalidPathException`.
- **F2 (`CommandLine.formatWindowsArguments`, `wrapCmdBatch`, `validateCmdSafe`):** probados en `UnitChecks command_line` los 9 casos de la 3.3, ruta con espacios y paréntesis bajo `C:\Program Files (x86)\...`, y rechazo de `(` / `)` en `validateCmdSafe` sin validar `defaultArgs` ni `task.filter`.
- **B1 (`JvmLock`):** probadas 20 rondas de 8 hilos concurrentes compitiendo por un `jvm.lock` con PID muerto (exactamente 1 ganador por ronda) y protección de ventana de 0 bytes en `releaseIfOwned`.
- **`pwsh` (`prueba-vdi.ps1`):** `41840` bytes, `0` bytes no ASCII (`> 0x7F`), `0` errores en `Parser::ParseFile`, y `6` llamadas a `Start-Process` todas con cadena única en `-ArgumentList`. En `RunTests.test74`, la prueba `prueba-vdi.ps1 -SkipCopilot` con rutas con espacios pasó tras cambiar la espera fija de 350 ms por sondeo de `jvm.lock`.

## Qué no se ha podido probar

- Ejecución real de `cmd.exe /d /s /c` con `mvn.cmd`, `copilot.cmd` y `Herramientas (x86) Prueba\eco.cmd` en Windows nativo (se desarrolla y verifica en Linux). En Linux/macOS `prueba-vdi.ps1` registra la prueba `eco.cmd` como omitida (`solo Windows`).
