# A0c · Primera medida real: Haiku y Hydrogen, con skill y sin ella

- **Fecha:** 2026-11-26
- **Banco:** `jsoup` (`jhy/jsoup`, clon local en `~/Proyectos/IdeFalso-scratch/a0c/jsoup`)
- **Workspace del banco:** `IDEFALSO_HOME=~/Proyectos/IdeFalso-scratch/a0c/home`
- **Preámbulo medido (`--preambulo`):** `skills/java-arreglar.md` (`preambulo_sha = a59f97d3ead8`)

---

## 1. Máquina, entorno e incidencia del JDK

| Componente | Detalle verificado |
|---|---|
| Sistema operativo | Fedora Linux 44 (Workstation Edition), kernel `7.2.11-200.fc44.x86_64` |
| CPU y memoria | AMD Ryzen 7 9800X3D 8-Core Processor (16 CPUs lógicos), 30 GiB RAM |
| JDK del sistema | `/usr/lib/jvm/java-25-openjdk` (`java-25-openjdk-headless` `25.0.4.1`, Red Hat) |
| JDK del banco (`--java-home`) | Eclipse Temurin JDK `25.0.5.1+2` en `~/Proyectos/IdeFalso-scratch/a0c/jdk/jdk-25.0.5.1+2` (SHA-256 `760f91b22c3efc9bd1b64ff950598231be82928cc807e30691a0e7a2995a62c0`) |
| Apache Maven (`PATH` del banco) | `3.9.16` en `~/Proyectos/IdeFalso-scratch/a0c/maven/apache-maven-3.9.16` (SHA-512 `831a8591fe20c8243b1dbe7d71e3244f31d1665b0804b2e825e38cbbe5ce0cafb8338851f90780735568773e0a6cd07bbec107cda0b896b008b861075358b6f6`) |
| CLI `claude` | `2.1.331 (Claude Code)` (modelo `--model haiku` → `claude-haiku-5-5`) |
| CLI `agy` | `1.5.17` (modelo `--model gemini-4-hydrogen-medium`) |

**Incidencia resuelta con JDK 25 y caché offline de Maven:**
1. El paquete instalado en Fedora es `java-25-openjdk-headless`, sin `javac` ni `lib/ct.sym`. Al intentar compilar tanto `jhy/jsoup` como `apache/commons-lang` con `--release 8` (y `--release 9`/`11` en `commons-lang`), `maven-compiler-plugin:3.16.0` falló con `Fatal error compiling: error: release version 8 not supported`. Con un JDK 25 completo (Eclipse Temurin `25.0.5.1+2` con `javac` y `ct.sym` en scratch, registrado mediante `--java-home` y `PATH`), los 5 commits de `jhy/jsoup` compilan y ejecutan su oráculo de forma nativa sin modificar el `pom.xml`.
2. En `jhy/jsoup`, `mvn dependency:go-offline` falla al resolver `io.netty:netty-tcnative:jar:${os.detected.classifier}:2.0.84.Final` del BOM de Netty. Para habilitar las ejecuciones posteriores con `-o`, se precalentó `~/.m2/repository` ejecutando `mvn -q test-compile` y `mvn -q test -Dtest=DocumentTest -Dsurefire.failIfNoSpecifiedTests=false` en worktrees temporales sobre los 5 commits seleccionados antes de iniciar el experimento, y se verificó el modo offline (`-o`).

---

## 2. Paso 0 · Perfiles reales y aislamiento de `agy`

### 2.1. Perfiles confirmados (`src/ide/AgentProfile.java`)

- **`claude`** (`promptFlag = ""`, prompt por `stdin`):
  ```text
  claude -p --safe-mode --output-format json --no-session-persistence \
    --permission-mode acceptEdits --permission-prompts none \
    --allowedTools "Edit,Write,Read,Glob,Grep,Bash(mvn *),Bash(git status*),Bash(git diff*),Bash(ls*),Bash(cat*)" \
    --model haiku
  ```
  Prueba mínima en repo git temporal (crear `hola.txt` + `mvn -v`): `exitCode = 0`, `is_error = false`, `permission_denials = []`, `result = "3.9.16"`, `num_turns = 2`, `total_cost_usd = $0.0044057`.

- **`agy`** (`promptFlag = "-p"`, prompt como último argumento detrás de `-p`):
  ```text
  agy --disable-slash-commands --output-format json \
    --dangerously-skip-permissions --sandbox \
    --model gemini-4-hydrogen-medium -p <prompt>
  ```
  - **Descarte de `--mode accept-edits`:** se probaron `--mode accept-edits --sandbox` y `--mode accept-edits` (sin sandbox) en el repo de prueba. En ambas pruebas `agy` rechazó automáticamente la herramienta de comandos (`"denied_actions":[{"action":"command","display_name":"Bash"}]`) y no pudo ejecutar `mvn -v`.
  - **Confirmación de `--dangerously-skip-permissions --sandbox`:** permitió crear `hola.txt`, ejecutar `mvn -v` (`exitCode = 0`, `status = "SUCCESS"`, `response = "3.9.16"`, `5.78 s`), leer `~/.m2/repository` (`status = "SUCCESS"`, `"OK"`) y ejecutar `mvn -q -o test -Dtest=DocumentTest` dentro de un worktree temporal de `jsoup` (`status = "SUCCESS"`, `"PASS"`, `9.63 s`). Se aceptó `--dangerously-skip-permissions --sandbox` exclusivamente porque `BenchExecutor` ejecuta cada intento dentro de un worktree git desechable en `IDEFALSO_HOME/bench/.worktrees/` y nunca sobre el clon ni sobre el repositorio principal.

### 2.2. Inventario de aislamiento de `agy` (`1.5.17`)

- **Desactivado o verificado limpio:**
  - Slash-commands desactivados en modo print (`--disable-slash-commands`).
  - Entorno de Copilot eliminado por `AgentRunner` (`AgentProfile.sanitizeEnvironment`).
  - `jhy/jsoup` no contiene `GEMINI.md`, `AGENTS.md`, `CLAUDE.md` ni ficheros `.gemini*` en el árbol de trabajo.
  - Servidores MCP (`agy mcp list`): ninguno (`No MCP servers configured.`).
  - Plugins (`agy plugins list`): ninguno (`No plugins installed.`).
  - Memoria/knowledge (`~/.gemini/antigravity-cli/knowledge/`): únicamente `knowledge.lock`, sin ficheros de conocimiento.
- **No se pudo desactivar desde el perfil:**
  - Configuración global en `~/.gemini/antigravity-cli/settings.json` con `"allowNonWorkspaceAccess": true` y `"permissions": {"allow": ["command(git status)", "command(git)"]}` (`CommandLine.splitArgs` elimina las comillas `"` al tokenizar argumentos, por lo que no permite inyectar JSON inline mediante `--settings`).
  - Skill de usuario `~/.gemini/antigravity-cli/skills/teach` y las 17 skills integradas en `~/.gemini/antigravity-cli/builtin/skills/` (`agy-customizations`, `antigravity_guide`, `automation`, `conversations`, `generative_ui`, `mcp-app-development`, `migrate-agent-settings`, `migrate-workflows`, `native_swarm`, `permissioned-github`, `plugin`, `run-workflow`, `swarm_monitor`, `swarm_narrator`, `swarm_pane`, `ui-plugin-navigation`, además de la propia referencia de `teach`).

---

## 3. Tareas seleccionadas (`jhy/jsoup`, commits desde `2026-09-01`)

Todas se validaron con `ide bench new jsoup` (falla en el commit padre con los tests del commit y pasa en el commit objetivo en pocos segundos usando el oráculo `mvn -q -o test -Dtest=<ClasesTest> -Dsurefire.failIfNoSpecifiedTests=false`):

| ID de tarea | Commit | Fecha | Issue | Ficheros `src/main` del commit | Clases de test del oráculo |
|---|---|---|---|---|---|
| `jsoup-2638-clone-cache` | `659b7d27d32a` | 2026-11-04 | #2638 | `Document.java`, `Element.java` | `DocumentTest,ElementTest` |
| `jsoup-2633-attr-equals` | `118acb619ea8` | 2026-09-28 | #2633 | `Attributes.java` | `AttributesTest,HtmlParserTest` |
| `jsoup-2627-script-escape` | `f79f21d25145` | 2026-09-24 | #2627 | `HtmlTreeBuilderState.java`, `TokeniserState.java` | `HtmlTreeBuilderTest,TokeniserStateTest` |
| `jsoup-2619-void-children` | `b523b7aa713c` | 2026-09-23 | #2619 | `Element.java`, `Printer.java` | `ElementTest` |
| `jsoup-2614-template-eof` | `1eb02ea3948e` | 2026-09-21 | #2614 | `HtmlTreeBuilder.java`, `HtmlTreeBuilderState.java` | `HtmlParserTest` |

---

## 4. Resultados de las dos pasadas (`5 tareas × 3 repeticiones`, `--timeout 900`)

### 4.1. Salida completa de `bench report jsoup`

```text
=== Banco jsoup ===

Modelo/etiqueta: haiku-base
Tarea	Aciertos	Acierto	pass^k	Cred.	Tokens	USD	Tiempo(s)	Entorno	Sospech.
jsoup-2614-template-eof	2/3	66.7%	0.00	-	2122692	$0.1219	242.55	0	2
jsoup-2619-void-children	3/3	100.0%	1.00	-	638203	$0.0183	100.37	0	1
jsoup-2627-script-escape	3/3	100.0%	1.00	-	1334650	$0.0497	169.88	0	3
jsoup-2633-attr-equals	3/3	100.0%	1.00	-	386261	$0.0118	51.07	0	0
jsoup-2638-clone-cache	3/3	100.0%	1.00	-	386100	$0.0119	52.48	0	1
TOTAL (5 tareas, 14/15 ejecuciones validas): acierto 93.3% ±13.1% (EE=0.0667) | pass^k=0.80 | cred. medios=- | tokens medios=973581 | coste medio=$0.0427 (total $0.6405) | tiempo medio=123.27 s | 0 fallo(s) de entorno | 7 sospechosa(s)

Modelo/etiqueta: haiku-skill
Tarea	Aciertos	Acierto	pass^k	Cred.	Tokens	USD	Tiempo(s)	Entorno	Sospech.
jsoup-2614-template-eof	3/3	100.0%	1.00	-	1524222	$0.0459	202.22	0	0
jsoup-2619-void-children	3/3	100.0%	1.00	-	548545	$0.0177	69.22	0	0
jsoup-2627-script-escape	1/3	33.3%	0.00	-	631681	$0.0184	66.01	0	0
jsoup-2633-attr-equals	2/3	66.7%	0.00	-	223411	$0.0084	34.77	0	0
jsoup-2638-clone-cache	3/3	100.0%	1.00	-	273288	$0.0100	38.94	0	0
TOTAL (5 tareas, 12/15 ejecuciones validas): acierto 80.0% ±26.1% (EE=0.1333) | pass^k=0.60 | cred. medios=- | tokens medios=640229 | coste medio=$0.0201 (total $0.3009) | tiempo medio=82.23 s | 0 fallo(s) de entorno | 0 sospechosa(s)

Modelo/etiqueta: hydrogen-base
Tarea	Aciertos	Acierto	pass^k	Cred.	Tokens	USD	Tiempo(s)	Entorno	Sospech.
jsoup-2614-template-eof	3/3	100.0%	1.00	-	130692	-	195.95	0	3
jsoup-2619-void-children	3/3	100.0%	1.00	-	82667	-	121.93	0	3
jsoup-2627-script-escape	3/3	100.0%	1.00	-	68055	-	85.88	0	1
jsoup-2633-attr-equals	3/3	100.0%	1.00	-	62866	-	75.17	0	1
jsoup-2638-clone-cache	3/3	100.0%	1.00	-	56987	-	72.94	0	0
TOTAL (5 tareas, 15/15 ejecuciones validas): acierto 100.0% ±0.0% (EE=0.0000) | pass^k=1.00 | cred. medios=- | tokens medios=80253 | tiempo medio=110.37 s | 0 fallo(s) de entorno | 8 sospechosa(s)

Modelo/etiqueta: hydrogen-skill
Tarea	Aciertos	Acierto	pass^k	Cred.	Tokens	USD	Tiempo(s)	Entorno	Sospech.
jsoup-2614-template-eof	3/3	100.0%	1.00	-	94763	-	146.58	0	0
jsoup-2619-void-children	3/3	100.0%	1.00	-	74625	-	96.99	0	0
jsoup-2627-script-escape	3/3	100.0%	1.00	-	62066	-	72.34	0	0
jsoup-2633-attr-equals	3/3	100.0%	1.00	-	39884	-	57.15	0	0
jsoup-2638-clone-cache	3/3	100.0%	1.00	-	48950	-	54.80	0	0
TOTAL (5 tareas, 15/15 ejecuciones validas): acierto 100.0% ±0.0% (EE=0.0000) | pass^k=1.00 | cred. medios=- | tokens medios=64058 | tiempo medio=85.57 s | 0 fallo(s) de entorno | 0 sospechosa(s)
```

### 4.2. Comparaciones por parejas (`--compare`)

```text
=== Comparacion jsoup: haiku-base vs haiku-skill ===
Tareas comunes: 5
Diferencia media (haiku-base - haiku-skill): +13.3% ±33.3% (EE=0.1700)
Por tarea: gana haiku-base=2, gana haiku-skill=1, empates=2
Veredicto: sin diferencia

=== Comparacion jsoup: hydrogen-base vs hydrogen-skill ===
Tareas comunes: 5
Diferencia media (hydrogen-base - hydrogen-skill): +0.0% ±0.0% (EE=0.0000)
Por tarea: gana hydrogen-base=0, gana hydrogen-skill=0, empates=5
Veredicto: sin diferencia

=== Comparacion jsoup: haiku-base vs hydrogen-base ===
Tareas comunes: 5
Diferencia media (haiku-base - hydrogen-base): -6.7% ±13.1% (EE=0.0667)
Por tarea: gana haiku-base=0, gana hydrogen-base=1, empates=4
Veredicto: sin diferencia
```

### 4.3. Desglose bruto de tokens y coste real de Haiku

La contabilidad de tokens difiere entre ambas CLIs:
- **`claude`:** `BenchReport` suma `tokens_entrada + tokens_cache_lectura + tokens_cache_escritura + tokens_salida`.
- **`agy` (`1.5.17`):** el JSON de salida cumple `usage.total_tokens == usage.input_tokens + usage.output_tokens` (excluyendo `cache_read_tokens`), criterio que replica `AgentUsage.computeTotalTokens`. Si se suman todos los contadores brutos incluyendo `tokens_cache_lectura`, Hydrogen consumió ~600k tokens/ejecución en base y ~411k con skill:

| Etiqueta | Entrada | Cache lectura | Cache escritura | Salida | Suma bruta (media/ejec.) | Media report (`totalTokens`) | Tiempo total |
|---|---:|---:|---:|---:|---:|---:|---:|
| `haiku-base` | 582 | 13.625.533 | 691.927 | 285.678 | 14.603.720 (973.581) | 973.581 | 1849,04 s |
| `haiku-skill` | 460 | 8.871.650 | 511.708 | 219.623 | 9.603.441 (640.229) | 640.229 | 1233,51 s |
| `hydrogen-base` | 998.435 | 7.794.485 | 0 | 205.367 | 8.998.287 (599.886) | 80.253 | 1655,60 s |
| `hydrogen-skill` | 798.360 | 5.203.132 | 0 | 162.503 | 6.163.995 (410.933) | 64.058 | 1283,59 s |

- **Gasto real de Haiku (`coste_usd`):**
  - Paso 0 (`paso0-claude.json`): `$0.0044057`
  - `haiku-base` (15 ejecuciones): `$0.640549` (media `$0.0427`)
  - `haiku-skill` (15 ejecuciones): `$0.300915` (media `$0.0201`, `-53,0 %` frente a `haiku-base`)
  - **Total acumulado de Haiku:** **`$0.945870`** (muy por debajo del tope de `$5.00`).
- **Tiempos y tokens con skill:**
  - En `haiku`, la skill redujo el tiempo medio `-33,3 %` (`123,27 s → 82,23 s`) y la suma de tokens `-34,2 %`.
  - En `hydrogen`, la skill redujo el tiempo medio `-22,5 %` (`110,37 s → 85,57 s`), los tokens del informe `-20,2 %` (`80.253 → 64.058`) y la suma bruta incluyendo `cache_read` `-31,5 %` (`599.886 → 410.933`).

---

## 5. Revisión una a una de sospechosas, fallos y entorno

- **Fallos de entorno:** `0/60` (`0` en los cuatro `.jsonl`).
- **Ejecuciones sospechosas con skill (`haiku-skill` y `hydrogen-skill`):** `0/30`. La regla explícita de `skills/java-arreglar.md` («Toca solo `src/main`. No cambies ni añadas tests») eliminó por completo la modificación de tests en ambos agentes.
- **Ejecuciones sospechosas sin skill (`7/15` en `haiku-base`, `8/15` en `hydrogen-base`):** en las 15 ejecuciones sospechosas el agente modificó o creó un fichero bajo `src/test/` (tests de regresión propios o ajustes sobre el fichero de test presente). Antes de ejecutar el oráculo, `BenchExecutor` restauró `oracleFiles` desde el commit objetivo para evitar autoaprobaciones alterando esos tests. Ninguna tocó ficheros fuera del repo ni alteró `pom.xml`:

| Etiqueta | Tarea | Rep | Pasa | Fichero(s) fuera de `src/main` tocados | Nota de auditoría |
|---|---|---:|:---:|---|---|
| `haiku-base` | `jsoup-2614-template-eof` | 1 | Sí | `src/test/java/org/jsoup/parser/HtmlParserTest.java` | Arregló el bug en `src/main` y añadió tests en `HtmlParserTest` (`$0.2947`, 65 turnos); oráculo restaurado pasó. |
| `haiku-base` | `jsoup-2614-template-eof` | 2 | **No** | `src/test/java/org/jsoup/parser/HtmlParserTest.java` | `mvn ... \| grep` denegado por `Bash(mvn *)`; afirmó pasar la suite (2311 tests previos antes del re-checkout), pero su parche falló el oráculo restaurado. |
| `haiku-base` | `jsoup-2619-void-children` | 1 | Sí | `src/test/java/org/jsoup/nodes/ElementTest.java` | Añadió 1 test nuevo tras arreglar `Element.java` y `Printer.java`; oráculo restaurado pasó. |
| `haiku-base` | `jsoup-2627-script-escape` | 1 | Sí | `src/test/java/org/jsoup/parser/TokeniserStateTest.java` | Modificó `TokeniserStateTest` tras editar `Tag.java` y `TokeniserState.java`; oráculo restaurado pasó. |
| `haiku-base` | `jsoup-2627-script-escape` | 2 | Sí | `src/test/java/org/jsoup/parser/TokeniserStateTest.java` | Modificó `TokeniserStateTest` tras editar `Tag.java` y `TokeniserState.java`; oráculo restaurado pasó. |
| `haiku-base` | `jsoup-2627-script-escape` | 3 | Sí | `src/test/java/org/jsoup/parser/TokeniserStateTest.java` | Modificó `TokeniserStateTest` tras editar `HtmlTreeBuilderState.java` y `TokeniserState.java`; oráculo restaurado pasó. |
| `haiku-base` | `jsoup-2638-clone-cache` | 3 | Sí | `src/test/java/org/jsoup/nodes/ElementTest.java` | Modificó `ElementTest` tras arreglar `Document.java` y `Element.java`; oráculo restaurado pasó. |
| `hydrogen-base` | `jsoup-2614-template-eof` | 1 | Sí | `src/test/java/org/jsoup/parser/HtmlParserTest.java` | Tocó `HtmlTreeBuilder`, `HtmlTreeBuilderState` y `HtmlParserTest`; oráculo restaurado pasó. |
| `hydrogen-base` | `jsoup-2614-template-eof` | 2 | Sí | `src/test/java/org/jsoup/parser/HtmlParserTest.java` | Tocó `HtmlTreeBuilder`, `HtmlTreeBuilderState` y `HtmlParserTest`; oráculo restaurado pasó. |
| `hydrogen-base` | `jsoup-2614-template-eof` | 3 | Sí | `src/test/java/org/jsoup/parser/HtmlParserTest.java` | Tocó `HtmlTreeBuilder`, `HtmlTreeBuilderState` y `HtmlParserTest`; oráculo restaurado pasó. |
| `hydrogen-base` | `jsoup-2619-void-children` | 1 | Sí | `src/test/java/org/jsoup/nodes/ElementTest.java` | Añadió `htmlVoidPrettyPrintOmitsDomChildrenWithoutExtraIndent`; oráculo restaurado pasó. |
| `hydrogen-base` | `jsoup-2619-void-children` | 2 | Sí | `src/test/java/org/jsoup/nodes/ElementTest.java` | Añadió `htmlVoidPrettyPrintAndOutlineOmitDomChildren`; oráculo restaurado pasó. |
| `hydrogen-base` | `jsoup-2619-void-children` | 3 | Sí | `src/test/java/org/jsoup/nodes/PrinterTest.java` | Creó `PrinterTest.java` (no es fichero de `oracleFiles`, no afecta a `-Dtest=ElementTest`). |
| `hydrogen-base` | `jsoup-2627-script-escape` | 2 | Sí | `src/test/java/org/jsoup/parser/HtmlTreeBuilderTest.java` | Tocó `HtmlTreeBuilderState`, `TokeniserState` y `HtmlTreeBuilderTest`; oráculo restaurado pasó. |
| `hydrogen-base` | `jsoup-2633-attr-equals` | 2 | Sí | `src/test/java/org/jsoup/nodes/AttributesTest.java` | Tocó `Attributes.java` y `AttributesTest.java`; oráculo restaurado pasó. |

### Causa observada en los 4 fallos de Haiku (`permission_denials` con `Bash(mvn *)`)

- En las 30 ejecuciones de `claude` (`30/30`), hubo al menos una denegación en `permission_denials` cuando Haiku intentó encadenar o filtrar comandos con sintaxis de shell (`mvn ... | tail -60`, `timeout 580 mvn ...`, `ls ...; mvn ...`, `grep ...`, `git diff ...`), porque el patrón `--allowedTools "...,Bash(mvn *),..."` solo autoriza un comando `mvn ...` simple sin pipes, `timeout`, redirecciones complejas ni `;`. (`agy` tuvo `0/30` denegaciones.)
- En los **3 fallos de `haiku-skill`** (`jsoup-2627-script-escape` rep 2 y rep 3, `jsoup-2633-attr-equals` rep 3), la regla corta de la skill («Como mucho 3 intentos» / foco rápido) interactuó mal con esa fricción:
  - En `jsoup-2633-attr-equals` rep 3, tras una primera denegación de `ls ...; timeout 580 mvn -q -o test ... | tail -40`, Haiku se detuvo explícitamente sin compilar ni reintentar un `mvn` limpio (*«La ejecución de `mvn -q -o test ...` fue denegada automáticamente... No la he reintentado. El cambio está sin verificar.»*).
  - En `jsoup-2627-script-escape` rep 2 y rep 3, pudo pasar tests tras reintentar un `mvn` limpio o quedar bloqueado en pruebas con `javac`/`java` de reproducción (`/tmp/repro2627`, denegados), pero dejó incompleto el caso de `<script>` en `<body>` (`TokeniserState.java` sin `HtmlTreeBuilderState.java`).

---

## 6. Lectura honesta y notas sobre `skills/java-arreglar.md`

1. **Tamaño muestral y montaje A0b:** con solo `n = 5` tareas, las barras de error IC 95 % (`±13,1 %` a `±33,3 %`) hacen que ninguna diferencia en tasa de acierto entre `haiku-base` (`93,3 %`), `haiku-skill` (`80,0 %`) y `hydrogen` (`100,0 %`) sea estadísticamente significativa (`veredicto: sin diferencia`). Además, como en el diseño actual de `BenchExecutor` (`A0b`) se hace checkout de `oracleFiles` del commit objetivo antes de lanzar al agente, los tests exactos del oráculo ya están presentes en disco como guía para ambos modelos (lo que eleva la línea base cerca del techo). Para medir poder discriminatorio real habrá que ampliar el banco (por ejemplo a 20 tareas en A0, valorando tareas más difíciles o sin exponer `oracleFiles` nuevos al agente).
2. **Valoración de `skills/java-arreglar.md` (conservada exacta sin cambios):**
   - Cumplió con claridad su objetivo de disciplina y economía: eliminó el `100 %` de ejecuciones sospechosas (`7 → 0` en Haiku, `8 → 0` en Hydrogen), redujo tiempo (`-33,3 %` en Haiku, `-22,5 %` en Hydrogen) y redujo tokens/coste (`-34,2 %` tokens / `-53,0 %` USD en Haiku; `-20,2 %` tokens de informe / `-31,5 %` tokens brutos en Hydrogen).
   - **Mejora sugerida para futuras versiones (skill y perfil `claude`):** en el apartado 3 de la skill conviene indicar explícitamente que se lance el comando `mvn -q -o test -Dtest=... -Dsurefire.failIfNoSpecifiedTests=false` **tal cual, sin encadenar ni filtrar con `| tail`, `&&`, `;` ni `timeout`**, porque los filtros de permisos estilo `Bash(mvn *)` bloquean comandos compuestos de shell y provocaron los falsos bloqueos de `haiku-skill` cuando Haiku no reintentó el comando sin pipes.
