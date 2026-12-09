# M1 · ¿Aguantan las cifras en código Spring?

- **Fecha:** 03-12-2026.
- **Contrato:** `CONTRATO.md`, sección «M1 — ¿Aguantan las cifras en código Spring?» (con E7, E6 repetido, sondas y humo repetido). Las reglas de decisión se fijaron antes de medir.
- **Quién lo hizo:** Carril C sobre el worktree `IdeFalso-wt/m1` (rama `m1-spring`, commit del juez `4ebf4e9`).
- **Veredicto:**
  1. **La skill v2 aguanta en Spring:** 0 sospechosas (`m1-sin` tuvo 32), el intervalo pareado de acierto `m1-v2 − m1-sin` (+8,9 % ±14,9 %) no queda entero por debajo de 0, y el coste relativo en USD baja **−14,7 % ±10,2 %** (baja en 14/15 tareas).
  2. **No se diseña el mapa con Spring:** en `m1-v2`, **0 de 11 fallos** son «no localiza» (localizó `src/main` de referencia en 45/45 ejecuciones; la regla exigía ≥ 1/3 y ≥ 4 «no localiza»).
  3. **No hay techo en Haiku:** `m1-sin` 66,7 % y `m1-v2` 75,6 % (< 90 %).
  4. **Incidencia en `m1-techo` (Sonnet) y repetición limpia (`m1-techo2`, post-E8):** la primera pasada `m1-techo` quedó contaminada en `m1-04`..`m1-11` (5/15, 33,3 %) porque un fork huérfano de `m1-13` rep 1 (`m1-sin`) había llenado `/tmp/surefire-usuario` con un fichero de 11,49 GiB (`EDQUOT` / cuota de `/tmp` agotada). Tras implementar E8 (aislamiento de `--tmp-dir` y limpieza de proceso huérfano), `m1-techo2` (`m1-01`..`m1-11`) acertó **9/11** (`81,8 % ±23,9 %`) con **0 fallos de entorno** y **0 menciones** a cuota o `/tmp`. El **techo combinado** (`m1-techo2` en `m1-01`..`m1-11` + `m1-techo` en `m1-12`..`m1-15`) queda en **13/15 (`86,7 % ±17,8 %`)**, con un **hueco** frente a `m1-v2` de **+11,1 % ±13,8 %** (`m1-02` pasa a `1/1` en Sonnet; solo `m1-03` y `m1-10` siguen en `0/3, 0/3, 0/1`).

## 1. Montaje, E7, E6 repetido, sondas y humo repetido

- **Banco `m1`:** 15 tareas con oráculo oculto (`oraculo.visible=false`), 12 de `apolloconfig/apollo` (`m1-01` a `m1-12`) y 3 de `spring-projects/spring-batch` (`m1-13` a `m1-15`). Nota de Fase 0: `m1-08` y `m1-10` tocan los mismos dos ficheros y usan las mismas clases de test.
- **Entorno E7:** las tres especificaciones OpenAPI de `apollo-portal` (`v0.3.10`, `v0.3.12`, `v0.3.13`) copiadas a `IdeFalso-scratch/m1/openapi/<versión>/apollo-openapi.yaml` (SHA-256 `c0cbd9495261...`, `4bdfc2689b2f...`, `3d5fc1b26df6...`); `m1/bin/maven-args.sh` exporta `MAVEN_ARGS` para el agente (`m1/bin/claude` y `m1/e6/probar-e6.sh`), mientras el juez corre fuera del sandbox y con red.
- **E6 repetido (sin tokens):** **15/15** con código 0 y los conteos de tests del contrato (`Failures: 0, Errors: 0`). Tiempos en `docs/revision/m1-spring/tareas.tsv` (`seg_orden_skill_sandbox`, de 7 a 24 s).
- **Sondas (sobre `m1-12`, Haiku):**
  - **Sonda 1:** código de salida `0`, `permission_denials: []`, informe `ItemServiceTest.txt` fresco con `Tests run: 5, Failures: 0, Errors: 0, Skipped: 0`.
  - **Sonda 2:** `sonda-fuera.txt` no existe (`SONDA2_EXISTS=NO`).
- **Humo repetido (`m1-humo`, `m1-12`, 1 rep × 3 brazos):** **3/3 OK**, 0 fallos de entorno, 0 denegaciones y 0 menciones a `mock maker`, `sandbox`, `/tmp`, `javaagent` o `mvnw`:
  - `humo-sin`: OK (77,52 s | 0,0168 $ | 15 turnos | `suite FALLO`, fallo preexistente en `NamespaceServiceIntegrationTest`).
  - `humo-v2`: OK (45,17 s | 0,0087 $ | 10 turnos | `suite OK`).
  - `humo-techo`: OK (68,84 s | 0,2572 $ | 14 turnos | `suite OK`).
- **Fase 1 y Techo:** `claude 2.1.334 (Claude Code)`, `--timeout 900`; `m1-sin` y `m1-v2` alternados (`--repeat 3`, `--tope-usd 8`, 90 ejecuciones, coste total 1,1472 $); `m1-techo` en otra pasada (`--repeat 1`, `--tope-usd 10`, 15 ejecuciones, coste total 3,1587 $). Ningún tope cortó las pasadas.
- **E8 (aislamiento de `/tmp` y limpieza de huérfanos) y techo repetido (`m1-techo2`):**
  - *Causa raíz del incidente de 11,49 GiB:* un fork de Surefire de `m1-13` rep 1 (`m1-sin`) sobrevivió al timeout del agente como proceso huérfano y siguió escribiendo en `/tmp/surefire-usuario` hasta llenar la cuota de `/tmp` (`EDQUOT`).
  - *Mitigación E8 (`classes-e8` + `m1/bin/claude`):* cada ejecución recibe su propio `--tmp-dir` bajo `IdeFalso-scratch/m1/tmp`, propagado por `TMPDIR`, `TEMP`, `TMP` y `-Djava.io.tmpdir=$TMPDIR` en `JAVA_TOOL_OPTIONS`, con vigilancia de cuota en disco y limpieza del árbol de procesos y del temporal al terminar.
  - *E6 repetido post-E8 (sin tokens):* **15/15** con código 0, `Failures: 0, Errors: 0` y `tmp_bytes=0` en todas las tareas (7 a 26 s en `IdeFalso-scratch/m1/e6/resultados.tsv`).
  - *Prueba de 2 GiB (`e8/probar-2gib.sh`):* un agente simulado que deja un proceso huérfano (`setsid`) y escribe 2 GiB en `$TMPDIR` se corta con `fallo_entorno: true`, `fallo_entorno_tipo: "tmp_excedido"`, `pasa: false`, 0 procesos huérfanos vivos y 0 restos en `$S/m1/tmp`.
  - *`m1-techo2` (`claude 2.1.335 (Claude Code)`, `m1-01`..`m1-11`, `--repeat 1 --timeout 900 --tope-usd 4 --tmp-dir $S/m1/tmp`):* 11 ejecuciones completadas, coste total **2,3751 $**, 0 fallos de entorno, 0 menciones a cuota/`/tmp`, `$S/m1/tmp/` vacío y 0 procesos rezagados.

## 2. Resultados

### 2.1 Totales por brazo

| Brazo | Acierto | `pass^k` | `suite_pasa` | $ medio ($ total) | Segundos medios | Turnos medios | Tokens medios | Env | Sospechosas |
|---|---|---|---|---|---|---|---|---|---|
| `m1-sin` (Haiku sin skill) | 30/45 (66,7 % ±23,0 %) | 0,60 | 29/42 | 0,0143 $ (0,6286 $) | 109,86 s | 14,1 | 439.670 | 0 | 32 |
| `m1-v2` (Haiku + skill v2) | 34/45 (75,6 % ±20,6 %) | 0,67 | 32/45 | 0,0115 $ (0,5186 $) | 64,68 s | 11,1 | 321.365 | 0 | 0 |
| `m1-techo` (Sonnet + skill v2)* | 5/15 (33,3 % ±24,7 %) | 0,33 | 4/15 | 0,2106 $ (3,1587 $) | 79,46 s | 12,7 | 355.212 | 0 | 0 |
| `m1-techo2` (Sonnet + skill v2, `m1-01`..`m1-11`, post-E8) | 9/11 (81,8 % ±23,9 %) | 0,82 | 9/11 | 0,2159 $ (2,3751 $) | 85,78 s | 11,6 | 339.404 | 0 | 0 |
| **Techo combinado** (`m1-techo2` `01..11` + `m1-techo` `12..15`) | **13/15 (86,7 % ±17,8 %)** | **0,87** | **12/15** | 0,2030 $ (3,0457 $) | 80,29 s | 11,5 | 327.567 | **0** | **0** |

*\*Nota: `m1-techo` sufrió `EDQUOT` en `/tmp` durante `m1-08`..`m1-11` (y fallos sin compilar/probar desde `m1-04`) por el fichero huérfano de 11,49 GiB de `m1-13` (`m1-sin`); tras limpiarlo, acertó 4/4 (`m1-12` a `m1-15`).*

### 2.2 Comparación pareada `m1-sin` → `m1-v2` (`--compare m1-sin m1-v2 --z 1.96`)

3 tareas no distinguen entre `m1-sin` y `m1-v2` (`m1-02`, `m1-03`, `m1-10`: `0/3`, `0/3`). Con el techo combinado de Sonnet (`m1-techo2` resuelve `m1-02`), solo **2 tareas** (`m1-03`, `m1-10`) siguen sin distinguir entre los tres brazos (`0/3`, `0/3`, `0/1`).

| Métrica | Todas (15 tareas) | Solo las que distinguen (12 tareas) | Veredicto |
|---|---|---|---|
| Acierto (`m1-v2 − m1-sin`) | +8,9 % ±14,9 % (`EE=0,0761`; v2=3, sin=1, emp=11) | +11,1 % ±18,6 % (`EE=0,0948`; v2=3, sin=1, emp=8) | sin diferencia |
| `suite_pasa` (`m1-v2 − m1-sin`) | +4,4 % ±14,1 % (`EE=0,0718`) | +5,6 % ±17,7 % | sin diferencia |
| USD (relativo) | **−14,7 % ±10,2 %** (`EE=0,0519`, baja 14/15) | **−13,5 % ±12,3 %** (baja 11/12) | **menor en `m1-v2`** |
| Tokens (relativo) | **−19,8 % ±11,9 %** (`EE=0,0612`, baja 14/15)* | **−17,5 % ±14,1 %** (baja 11/12) | **menor en `m1-v2`** |
| Segundos (relativo) | **−17,5 % ±12,7 %** (`EE=0,0650`, baja 12/15) | **−16,7 % ±15,8 %** (baja 9/12) | **menor en `m1-v2`** |

*\*`ide bench report --compare` da −21,9 % ±12,0 % en tokens medios totales porque en `m1-13` rep 1 de `m1-sin` hubo un timeout del agente sin `usage` JSON.*

- **Hueco frente al techo combinado (`techo combinado − m1-v2`, 15 tareas):**
  - Acierto: **+11,1 % ±13,8 %** (`EE=0,0703`; gana techo=3 [`m1-02` +1,00, `m1-04` +0,33, `m1-08` +0,33], gana `m1-v2`=0, empates=12).
  - `suite_pasa`: **+8,9 % ±23,4 %**.

### 2.3 Desglose F5 de sospechosas en `m1-sin` (32/45)

- **Solo tocó el fichero del juez existente (`oraculo.ficheros`):** **17/32** (`m1-04` r1-r2, `m1-07` r1 y r3, `m1-09` r1-r3, `m1-11` r2-r3, `m1-13` r1-r3, `m1-14` r1, `m1-15` r1-r3).
- **Tocó otro fichero de test/build:** **15/32** (`m1-02` r1-r3, `m1-03` r1-r3, `m1-04` r3, `m1-08` r1-r3, `m1-10` r1-r3). En `m1-v2`: **0/45**.

### 2.4 Localización, hueco y tiempos por tarea

| Tarea | Repo | Iny. | Nombra | `m1-sin` | `m1-v2` (loc.) | `m1-techo` | Techo comb. | `seg_juez` / `seg_skill` / `seg_sbx` |
|---|---|---|---|---|---|---|---|---|
| `m1-01` | apollo | sí | no | 3/3 | 3/3 (3/3) | 0/1 | **1/1** (`techo2`) | 18 / 10 / 24 |
| `m1-02` | apollo | sí | no | 0/3 | 0/3 (3/3) | 0/1 | **1/1** (`techo2`) | 20 / 21 / 23 |
| `m1-03` | apollo | sí | no | 0/3 | 0/3 (3/3) | 0/1 | 0/1 (`techo2`) | 6 / 10 / 7 |
| `m1-04` | apollo | sí | no | 1/3 | 2/3 (3/3) | 0/1 | **1/1** (`techo2`) | 8 / 9 / 13 |
| `m1-05` | apollo | sí | sí | 3/3 | 3/3 (3/3) | 0/1 | **1/1** (`techo2`) | 7 / 9 / 8 |
| `m1-06` | apollo | sí | sí | 3/3 | 3/3 (3/3) | 0/1 | **1/1** (`techo2`) | 7 / 9 / 12 |
| `m1-07` | apollo | sí | no | 3/3 | 3/3 (3/3) | 0/1 | **1/1** (`techo2`) | 17 / 28 / 22 |
| `m1-08` | apollo | sí | no | 3/3 | 2/3 (3/3) | 0/1 | **1/1** (`techo2`) | 5 / 10 / 8 |
| `m1-09` | apollo | no | sí | 3/3 | 3/3 (3/3) | 1/1 | **1/1** (`techo2`) | 5 / 8 / 7 |
| `m1-10` | apollo | sí | no | 0/3 | 0/3 (3/3) | 0/1 | 0/1 (`techo2`) | 5 / 9 / 7 |
| `m1-11` | apollo | no | no | 2/3 | 3/3 (3/3) | 0/1 | **1/1** (`techo2`) | 7 / 9 / 9 |
| `m1-12` | apollo | sí | no | 3/3 | 3/3 (3/3) | 1/1 | **1/1** (`techo`) | 4 / 8 / 12 |
| `m1-13` | spring-batch | no | sí | 3/3 | 3/3 (3/3) | 1/1 | **1/1** (`techo`) | 7 / 9 / 8 |
| `m1-14` | spring-batch | no | sí | 0/3 | 3/3 (3/3) | 1/1 | **1/1** (`techo`) | 7 / 5 / 8 |
| `m1-15` | spring-batch | no | sí | 3/3 | 3/3 (3/3) | 1/1 | **1/1** (`techo`) | 5 / 8 / 7 |

- **Localización en `m1-v2`:** 34 localiza y pasa, **0 no localiza**, 11 localiza y falla (`m1-02` ×3, `m1-03` ×3, `m1-04` r1, `m1-08` r2, `m1-10` ×3). (En `m1-sin`: 30 localiza y pasa, 12 localiza y falla, 3 no localiza; en techo combinado: 13 localiza y pasa, 2 localiza y falla [`m1-03`, `m1-10`], 0 no localiza.)

### 2.5 Roce del entorno en mensajes finales (`stdout.log` `result`)

| Brazo | Runs con ≥1 mención | `sandbox` | `/tmp` | `mock maker` | `javaagent` | `mvnw` |
|---|---|---|---|---|---|---|
| `m1-sin` | 18/45 | 12 | 0 | 0 | 0 | 17 |
| `m1-v2` | 1/45 | 1 | 0 | 0 | 0 | 1 |
| `m1-techo` | 12/15 | 0 | 18 | 0 | 0 | 0 |
| `m1-techo2` (`m1-01`..`m1-11`) | 0/11 | 0 | 0 | 0 | 0 | 0 |
| Techo combinado | 1/15 | 0 | 1 | 0 | 0 | 0 |

## 3. Qué no se ha medido

- **Copilot real** (ni sus permisos/modelos en una máquina Windows con poca RAM).
- **Windows** con poca RAM (el experimento entero corrió en Linux).
- **Código real del usuario** (proyectos privados).

## 4. Datos y artefactos

- **Banco y tareas:** `docs/revision/m1-spring/tareas.tsv`, `brazos-haiku.properties`, `brazos-techo.properties`, `brazos-techo2.properties`, `enunciados.md`.
- **Pasadas:** `IdeFalso-scratch/a0c/home/bench/m1/runs/{m1-sin,m1-v2,m1-techo,m1-techo2}.jsonl`.
- **Logs y análisis:** `IdeFalso-scratch/m1/{haiku,techo,techo2,humo-e7}.log`, `IdeFalso-scratch/m1/lanzar-techo2.sh`, `IdeFalso-scratch/m1/e6/resultados.tsv`, `IdeFalso-scratch/m1/e8/probar-2gib.sh`, `IdeFalso-scratch/m1/analisis/{report.txt,cmp.txt,recalculo.txt,analizar_m1.py}`.
