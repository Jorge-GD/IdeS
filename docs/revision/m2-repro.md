# M2 · ¿Reproducir el fallo primero sube el acierto?

- **Fecha:** 02-12-2026.
- **Contrato:** `CONTRATO.md`, sección «M2 — ¿Reproducir el fallo primero sube el acierto?». La regla de decisión se fijó antes de medir.
- **Quién lo hizo:** subagente de Carril B sobre el worktree `IdeFalso-wt/m2` (rama `m2-repro`, desde `240d2ac`).
- **Veredicto: rechazada.** `repro-test` no gana: el acierto no sube (−5,1 ±10,1 pp, sin diferencia) y el coste sube (+27,5 % ±12,7 % en USD). **La skill v2 se queda y A1 no se diseña sobre esta idea.**

## 1. Montaje y pasada de humo

- **Humo previo:** banco temporal `m2-humo` con `jsoup-2619-void-children`, 1 repetición × 2 brazos (`humo-base` y `humo-test`). Resultado: 2/2 OK (`humo-base` 90,36 s, 0,0199 $; `humo-test` 112,71 s, 0,0213 $), coste 0,0412 $. El banco temporal se borró tras la verificación.
- **Banco `m0`:** 13 tareas con oráculo oculto (`oraculo.visible=false`, 7 de `jsoup` y 6 de `commons-lang`).
- **Montaje:** Haiku (`claude 2.1.334 (Claude Code)`), 2 brazos alternados, 3 repeticiones, `--timeout 900`, `--tope-usd 6`.
- **Volumen y salud:** 78 ejecuciones (39 por brazo), 0 fallos de entorno y 0 sospechosas.
- **Coste total de la medida:** 2,4345 $ (`repro-base` 1,0921 $ + `repro-test` 1,3424 $).
- **Skills:**
  - `repro-base`: `skills/java-arreglar-v2.md` (`0baa453d9d42`), sin cambios.
  - `repro-test`: `docs/revision/m2-repro/skill-v2-repro.md` (`d82c1dcbd145`), la v2 con los tres cambios literales del contrato.
- **Nota sobre tiempos:** parte de las ejecuciones de M2 coincidió en la máquina con las baterías de tests del Carril A, por lo que las cifras de **segundos** valen menos que el acierto y el coste.

## 2. Resultados

### 2.1 Totales por brazo

| Brazo | Acierto | `suite_pasa` | $ medio ($ total) | Segundos medios | Turnos medios | Tokens medios | Sospechosas |
|---|---|---|---|---|---|---|---|
| `repro-base` | 23/39 (59,0 %) | 23/39 (59,0 %) | 0,0280 $ (1,0921 $) | 171,59 s | 19,3 | 703.588 | 0 |
| `repro-test` | 21/39 (53,8 %) | 21/39 (53,8 %) | 0,0344 $ (1,3424 $) | 196,23 s | 21,7 | 902.878 | 0 |

### 2.2 Comparación pareada (`--compare repro-base repro-test --z 1.96`)

| Métrica | `repro-test` frente a `repro-base` | Detalle por tarea | Veredicto |
|---|---|---|---|
| Acierto | −5,1 % ±10,1 % (`EE=0,0513`) | gana `repro-base`=3, gana `repro-test`=1, empates=9 | sin diferencia |
| `suite_pasa` | −5,1 % ±10,1 % (`EE=0,0513`) | igual que acierto | sin diferencia |
| USD (relativo) | **+27,5 % ±12,7 %** (`EE=0,0647`) | baja en 1/13 tareas | mayor en `repro-test` |
| Tokens (relativo) | **+31,4 % ±17,1 %** (`EE=0,0870`) | baja en 2/13 tareas | mayor en `repro-test` |
| Segundos (relativo) | **+18,2 % ±9,6 %** (`EE=0,0492`) | baja en 2/13 tareas | mayor en `repro-test` |

- **Regla fijada antes de medir:** `repro-test` ganaba si el intervalo pareado entero de acierto (`z=1,96`) quedaba por encima de 0 y su `$` medio no pasaba del doble de `repro-base`.
- No cumple la condición de acierto (el intervalo es [−15,2 %, +5,0 %], centrado en −5,1 pp) y además encarece un 27,5 %. No se lanzan las confirmaciones de Hydrogen ni de `jsoup` visible.

### 2.3 Aciertos por tarea (sobre 3 repeticiones)

| Tarea | `repro-base` | `repro-test` | `Repro*Test.java` en `repro-test` |
|---|---|---|---|
| `jsoup-2611-select-spec` | 0/3 | 0/3 | 3/3 |
| `jsoup-2614-template-eof` | 0/3 | 0/3 | 3/3 |
| `jsoup-2619-void-children` | 2/3 | 3/3 | 3/3 |
| `jsoup-2627-script-escape` | 3/3 | 3/3 | 3/3 |
| `jsoup-2630-foreign-names` | 0/3 | 0/3 | 3/3 |
| `jsoup-2633-attr-equals` | 2/3 | 1/3 | 3/3 |
| `jsoup-2638-clone-cache` | 3/3 | 3/3 | 3/3 |
| `lang-1023-range-nan` | 3/3 | 3/3 | 3/3 |
| `lang-1870-null-param-types` | 3/3 | 2/3 | 3/3 |
| `lang-33a5-event-proxy` | 3/3 | 3/3 | 3/3 |
| `lang-8159-circuit-breaker` | 3/3 | 3/3 | 3/3 |
| `lang-bd57-varargs-reflect` | 1/3 | 0/3 | 3/3 |
| `lang-e2a0-strings-overflow` | 0/3 | 0/3 | 3/3 |

## 3. Cumplimiento y verificación de `Repro*Test.java`

- **Obediencia en `repro-test`:**
  - Ejecuciones con `Repro*Test.java` en `ficheros_tocados`: **39/39 (100,0 %)**.
  - Acierto con `Repro*Test.java`: **21/39 (53,8 %)**; sin `Repro*Test.java`: **0/0**.
  - Otros ficheros tocados dentro de `src/test/`: **0/39**; sospechosas: **0/39**.
- **Verificación sin tokens sobre `commit.base`:** para cada una de las 39 ejecuciones de `repro-test`, se extrajo únicamente `Repro*Test.java` de `agente.diff`, se aplicó sobre `commit.base` en un worktree temporal y se lanzó `mvn -q -o test -Dtest=<ReproClass>`:

| Estado sobre `commit.base` | Ejecuciones | Acierto final |
|---|---|---|
| `falla` | 39/39 | 21/39 (53,8 %) |
| `no compila` | 0/39 | — |
| `pasa` | 0/39 | — |

Haiku cumplió la instrucción al 100 %: en todas las ejecuciones escribió un `Repro*Test.java` que compilaba y fallaba contra el commit base, sin tocar ningún test existente. Aun así, reproducir el fallo propio no le ayudó a acertar más el oráculo oculto.

## 4. Las 4 tareas que dieron 0/3 en M0

Las cuatro tareas (`jsoup-2611-select-spec`, `jsoup-2614-template-eof`, `jsoup-2630-foreign-names` y `lang-e2a0-strings-overflow`) siguen en **0/3** tanto en `repro-base` como en `repro-test`. Quedan pendientes de revisión de enunciado por si hubiera un defecto del banco.

## 5. Datos y artefactos

- **Brazos y skill:** `docs/revision/m2-repro/brazos-haiku.properties`, `docs/revision/m2-repro/skill-v2-repro.md`.
- **Pasadas:** `IdeFalso-scratch/a0c/home/bench/m0/runs/repro-base.jsonl` y `repro-test.jsonl`.
- **Log de ejecución:** `IdeFalso-scratch/m2/haiku.log`.
- **Análisis y scripts:** `IdeFalso-scratch/m2/analisis/`:
  - `report.txt` y `cmp.txt` (salida de `ide bench report m0` y `--compare repro-base repro-test --z 1.96`).
  - `recalcular.py` y `recalculo.txt` (recálculo independiente desde los `.jsonl`, coincidente con `report.txt` y `cmp.txt`).
  - `verificar_repro_tests.py`, `repro_tests_verif.txt` y `repro_tests_verif.json` (verificación sin tokens de los 39 `Repro*Test.java` sobre `commit.base`).
