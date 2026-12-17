# Uso de Copilot CLI en scripts-anteriores (integra) y gary

Fecha: 2026-12-03. Solo lectura: no se ha tocado ningún repo. Rutas de repo: `scripts-anteriores-wt/integra/` = J/, `gary/` = G/.

## 1. Sitios donde se lanza copilot

| Fichero:línea | Función | Para qué | Flags |
|---|---|---|---|
| J/comun.ps1:278-286 | `Get-ArgsCopilot` | Arma todas las llamadas `-p` | `-p <texto>` + CopilotArgs + `--model=` + `--effort=` + `--no-custom-instructions` (si SinInstr) + `--add-dir=` por carpeta que exista |
| J/<script anterior>:3387-3392 | `Invoke-Copilot` | Lotes de arreglo, revisión previa, consejo, reflexión (<script anterior>:3624, 3947, 4606, 4621) | igual; cwd = RepoRoot (worktree); add-dir = PlantillaRoot, LegacyRoot |
| J/<script anterior>:3615-3630 | `Invoke-SoloLectura` | Revisión previa, consejo y reflexión (solo leen) | llama a Invoke-Copilot y vigila huella de plantilla y original (exit 4) |
| J/<script anterior>:91-141 | `Start-Llamada` / `Invoke-Llamadas` | Fichas, definición de job, resumen, prueba en pre, comparar, arreglos de practicas/propiedades/tests-reglas/configmap, prueba-local (las llamadas usan Invoke-Llamadas) | `Get-ArgsCopilot ... $true` (add-dir = LegacyRoot; `--no-custom-instructions`) |
| J/<script anterior>:311-320, 371-374 | `Get-ArgsPasoCopilot`, `Invoke-PasoCopilot` | Un paso de <script anterior> | `--add-dir` de cada carpeta del batch + PasoCarpetas + `--add-dir=$PSScriptRoot`; con «solo lee»: `--deny-tool=shell(git commit)` (<script anterior>:316) y `--deny-tool=write` salvo «solo escribes» (<script anterior>:317) |
| J/<script anterior>:273, 671-717, 888-964 | `Invoke-Lectura`, `Invoke-Arreglo`, sondas | Preflight: `--version`, `--help`, y sondas de cada bandera (`--max-ai-credits=1`, `--usage-output-file`, `--effort=low`...) | sondas: <script anterior>:949-959 |
| J/configmap.ps1:1629-1631 | `Invoke-TareasConfigMap` (vía Invoke-Llamadas) | Escribe el repo de configmap | añade `--deny-tool=shell` a CopilotArgs |
| J/prueba-local.ps1:1071-1082 | `Invoke-Lote` | Arneses, casos y reparar | usa Invoke-Llamadas |
| J/prueba-local.ps1:4448 | `Get-Lanzable` | Comprobación de arranque | sin llamada |

Gary (G/gary/copilot.py es la única forma de llamar; `build_command` copilot.py:156-181):

| Fichero:línea | Quién | Perfil | Timeout |
|---|---|---|---|
| G/gary/tools/oneshot.py:82-83 | mensajes de commit y PR | read | `TIMEOUT_S` = 300 s (oneshot.py:19) |
| G/gary/doctor/live.py:122 | diagnóstico (doctor) | `profile` del caller | `TIMEOUT_S` = 180 s (live.py:24) |
| G/gary/engine/runner.py:269-273 | motor de tareas (worker) | `self.kind.profile` | `timeout_min` del arquetipo: 30 min (archetypes.py:54), recipe 60 (recipe.py:30), answering 15 (answering.py:28), apply 60 (tasks.py:35) |
| G/gary/tools/delegate.py:264-268 | delegar | `PROFILES` (delegate.py:33): explorar/revisar/explicar=read, editar=edit | `timeout_min` por defecto 30 (delegate.py:37) |

## 2. Permisos

| Dónde | Qué da o niega | Motivo (comentario) |
|---|---|---|
| J/comun.ps1:16 | `-s --allow-all-tools --no-ask-user --deny-tool=shell(git push)` | Sin preguntas (-p no tiene quien apruebe). Se niega solo el push. FLUJO.md:391: no quitar ese deny |
| J/<script anterior>:12-15 | Copilot solo llega a sus `--add-dir` | «Con -p no hay nadie que apruebe» (README.md:338); PasoCarpetas para fuera del batch |
| J/<script anterior>:315-317 | «solo lee» → deny git commit y deny write | Texto del paso |
| J/configmap.ps1:1629-1631 | deny shell | «Copilot no ejecuta nada en la terminal» |
| J/<script anterior>:721, 131 | Lectura: add-dir del original; **sin** deny write ni deny shell (solo los de CopilotArgs) | La escritura fuera del fichero se detecta después: <script anterior>:432-441 («La lectura toco ficheros del repositorio», «hizo un commit») |
| J/<script anterior>:3390 | add-dir plantilla y original | Solo lectura; la huella de cada carpeta se mira antes y después (<script anterior>:3615-3630, exit 4) |
| J/FLUJO.md:274, 304 | Configmap: no usa consola; tests solo en src/test | Reglas de negocio |
| G/gary/copilot.py:25-33 perfil `read` | `--available-tools=view`, deny write, shell, url, `--disable-builtin-mcps`, `--no-custom-instructions` | «Sin el MCP y sin instrucciones, ~18.000 tokens menos» (copilot.py:22-23) |
| G/gary/copilot.py:34-39 perfil `edit` | allow write; deny shell (también git: fsmonitor), deny url | Comentario en copilot.py:36 |
| G/gary/copilot.py:68 | `SUBAGENT_TOOLS = ("task",)` excluido en delegate (delegate.py:293-300) | Subagentes nativos fuera |
| G/gary/copilot.py:163-170 | `--no-ask-user --no-auto-update --output-format json` siempre | Cola nocturna sin cambio de versión |

`--allow-all-paths`: no aparece en ningún fichero de J/ ni G/. «solo lee»: J/<script anterior>:310-317, J/donde-estoy.ps1:3 (su propio «solo lee» no llama a Copilot).

## 3. Modelo, esfuerzo y créditos

| Parámetro | Dónde | Valor por defecto |
|---|---|---|
| Modelo (J) | J/<script anterior>:187 lista `Modelos`; J/<script anterior>:1080-1083 y 257-266 | Se pregunta (Select-Modelo, Read-Host); si Copilot, «el que tenga Copilot» |
| `-Modelo` / `-ModeloB` / `-ModeloDudas` (J) | J/<script anterior>:137-142, 247, 5044 | '' = el de Copilot; ModeloB '' = sin reserva |
| Esfuerzo lotes (J) | J/<script anterior>:140 | '' = el de Copilot |
| EsfuerzoPlan / EsfuerzoDudas (J) | J/<script anterior>:141, 143 | Dudas = `max` (README.md:128) |
| EsfuerzoReintento (J) | J/<script anterior>:258 | `high`; <script anterior>:44 `high` |
| Esfuerzo lectura / redacción (J) | J/<script anterior>:42-43 | `medium` / `high` |
| Esfuerzo arnes / caso / reparar (J) | J/prueba-local.ps1:215, 216, 223 | `high` / `medium` / `high` |
| Esfuerzo fijo de arreglos (J) | J/arreglo-practicas.ps1:394, J/tests-reglas.ps1:372 | `medium` |
| Créditos (J) | No se pasa `--max-ai-credits` en ninguna llamada real. Solo en las sondas (J/<script anterior>:958). Se lee el gasto con `--usage-output-file` (J/comun.ps1:772-793; <script anterior>:678, 717) | Sin tope |
| Modelo (G) | G/gary/copilot.py:156-181; sin `--max-ai-credits` en ningún caller (solo el default None) | `gary/default_models.json` (`worker` = modelo-medio, xhigh) |
| Créditos (G) | `MIN_CREDITS = 30` (copilot.py:53) si se pasa; ledger lee `totalNanoAiu` | Sin tope |

## 4. Tiempos, reintentos y fallos

| Caso | J (scripts-anteriores) | G (gary) |
|---|---|---|
| Tope por llamada | rescate: `MinutosCopilot` = 20 (J/comun.ps1:22; <script anterior>:3392); tareas: `SegundosPorLlamada` = 900 (J/<script anterior>:37, mata en 138-141); preflight lo limita a 600 (J/<script anterior>:862); arnes y reparar 1800 s (J/prueba-local.ps1:217, 224) | 30 min por defecto (ver §1) |
| Paso de <script anterior> | **Sin tope**: `Invoke-Proceso ... ([int]::MaxValue)` (J/<script anterior>:374) | — |
| Cuelgue | Se mata el proceso y sus hijos (J/comun.ps1:157-192, Stop-Proceso); mensaje «se ha pasado del tope» (<script anterior>:3399) | `proc.run` con `timeout_s` (copilot.py:493) |
| Reintentos (rescate) | `MaxIntentos` = 3 (<script anterior>:148); si el fallo no tocó nada, repite una vez sin contar (<script anterior>:4614-4622); si iba con esfuerzo alto, baja un escalón (Get-EsfuerzosMenores) | — |
| Reintentos (tareas) | `Intentos` = 2 (J/<script anterior>:38); el segundo lleva el motivo | — |
| Racha de fallos | `FallosSeguidos` = 6 (J/<script anterior>:188; J/prueba-local.ps1:222): para la fase con «copilot-no-responde» (J/<script anterior>:457-463) | Motor: fallos de entorno no gastan intento; `INFRA_LIMIT` = 3 y backoff 60 s (G/gary/engine/runner.py:29, 51) |
| Cuota agotada | No hay rama propia: entra en la racha («sesion, cuota o red», <script anterior>:463). Texto de prueba: «exceeded your monthly quota» (copilot.ps1:326) | Familia «cuota agotada» (G/gary/engine/infra.py:13-17): para la cola entera (runner.py:229-230) |
| Sin sesión | Sin rama propia; mismo mensaje genérico. Patrón solo en gary: «not authenticated|please log in|401» (infra.py:20) | Familia «autenticación» (infra.py:20) |
| Rechazo de modelo | Ninguna rama específica en J | `rejection()` (copilot.py:418-446): modelo no disponible; esfuerzo rechazado → repite una vez con el nivel que admite (runner.py:282-290) |
| Copilot no instalado | `Get-Lanzable`: mensaje «No puedo lanzar...» (J/comun.ps1:86-104); rescate sale con 1 (J/<script anterior>:3366-3367); preflight lo mide (J/<script anterior>:888-901) | `FileNotFoundError` (G/gary/copilot.py:82-83); oneshot sale con EXIT_NOT_FOUND (G/gary/tools/oneshot.py:86-88) |

## 5. Validación de la salida

| Fichero:línea | Qué comprueba |
|---|---|
| J/<script anterior>:588-604 | `Test-Salida` por tipo: ficha de job, resumen, prueba en pre, comparar, revisión, propiedades |
| J/<script anterior>:291-300 | `Test-Citas`: cada cita tiene que salir en el fichero (CitaMax = 120, <script anterior>:41) |
| J/<script anterior>:301 | `Test-Ficha`: JSON con campos y datos; una ficha sin dato probado no vale (<script anterior>:1475-1497) |
| J/<script anterior>:432-441 | Lectura que cambia el repo: `invalida` |
| J/<script anterior>:3456-3470 | `Get-Guardas`: cuenta @Disabled/@Ignore y asserts/verify en src/test (no pueden bajar) |
| J/<script anterior>:4786-4807 | Lote que no pasa tras los intentos se deshace («DESHECHO») |
| J/configmap.ps1:1629 | git status del migrado antes y después |
| G/gary/copilot.py:425-446 | Rechazo de modelo y de esfuerzo a partir del texto de salida |
| G/gary/engine/infra.py:31-45 | Clasifica el fallo como entorno (cuota, red, autenticación, modelo) si el código no es 0 |

## 6. Prompts

| Dónde | Qué es |
|---|---|
| J/tareas/*.md (20 ficheros, p. ej. tareas/ficha-clase.md, reparar.md) | Plantillas; `Get-Plantilla` (J/<script anterior>:160-169) y `Get-Prompt` (J/<script anterior>:210) |
| J/<script anterior>:3252-3255, 2160, 2565, 3315 | `New-Prompt`, `New-PromptSonar`, `New-PromptCobertura`, `New-PromptReparacion` |
| J/sonar-reglas.ps1:4, 18, 333, 357 | `$SonarPromptReal`, recetas, no automatizar, prohibido (generado; no editar a mano, línea 3) |
| J/<script anterior> (114 menciones) | Textos de los pasos que lanza <script anterior> |
| J/<script anterior>:311-320 | El texto va a un fichero y `-p` solo dice «Lee el fichero ...» |
| J/<script anterior>:121-123 | Se escribe en `.rescate/tareas/<id>.prompt.md` y `-p` lo nombra |
| G | Prompt por stdin (G/gary/copilot.py:461-494), nunca en argv; `prompt.md` en run_dir (copilot.py:490) |

## 7. Paralelismo

| Dónde | Límite |
|---|---|
| J/<script anterior>:36 `Paralelo` = 4 | Todas las llamadas de un lote salen a la vez (<script anterior>:119-141) |
| Rondas (J) | `Select-Object -First Paralelo`: J/<script anterior>:406, configmap.ps1:819, tests-reglas.ps1:468, arreglo-practicas.ps1:490, prueba-local.ps1:2574 |
| rescate (J) | Un lote a la vez: Invoke-Copilot es síncrono (<script anterior>:4597-4606) |
| paso (J) | Una llamada (<script anterior>:485-487) |
| gary | No verificado: no he buscado la cola de concurrencia |

## 8. Registros

| Dónde | Qué guarda |
|---|---|
| J/<script anterior>:5034 `.rescate/` | `lote-<paso>-<n>-<i>.log` (<script anterior>:4606), `prompt.md`, `plan-*.md`; **intentos.tsv** (<script anterior>:4091: fecha, paso, lote, intento, ficheros, hallazgos, reglas, seg_copilot, seg_maven, resultado, puerta) y su escritura (<script anterior>:4106-4116) |
| J/<script anterior>:121-123, 735 | `.rescate/tareas/<id>.prompt.md`, `<id>.json`; `registros/<id>-<n>.log` con prompt, código y segundos |
| J/<script anterior>:1011 | `registros/` de la salida |
| J/<script anterior> | `preflight-resultado.txt` (README.md:34); uso por combinación |
| G/gary/copilot.py:490-494 | `run_dir/prompt.md`, `run_dir/copilot.jsonl` (salida entera) |
| G/gary/ledger.py:1, 159 | `GARY_HOME/registro/AAAA-MM.jsonl`: una línea por llamada (modelo, esfuerzo, créditos, tokens) |

En gary no hay ningún intentos.tsv (búsqueda en todo el repo sin resultados).

## 9. Copilot falso de scripts-anteriores (tests/falsos/)

| Fichero:línea | Qué simula |
|---|---|
| J/tests/falsos/copilot.ps1:26-66 | Lista de guiones (`RESCATE_FALSO`). Cuota: `sin-cuota` (326) «exceeded your monthly quota», código 1. Sesión: `falla-siempre` / `falla-una-vez` (325) «no hay sesion iniciada». Cuelgue: `colgado` (330, 120 s). JSON roto: `json-roto`, `una-vez-roto` (459). JSON de otro tipo: `json-lista`, `json-texto` (456-457). Lento: `lento` (331). Toca el repo o el original: `toca-codigo`, `toca-original`, `toca-y-calla`. Error privado: `error-privado` (327). Citas inventadas, datos vacíos, papel/tipo libre |
| J/tests/falsos/copilot.ps1:105-121 | `--version` y `--help`; `rechaza-bandera:<bandera>` devuelve «error: unexpected argument» (106-112) |
| J/tests/falsos/copilot-dormido.ps1 | Se cuelga de verdad y deja el PID del hijo (`RESCATE_COP_CUELGA`, `RESCATE_COP_PIDS`), para probar MinutosCopilot |
| J/tests/falsos/copilot-m6.ps1 | Guiones de consejo, reflexión y atascados (duda-plan, consejo-*, rechazo) |
| J/tests/falsos/sonar-copilot.ps1 | Incidencias de Sonar: deja, atasca; `--version` 1.0.112 |
| J/tests/falsos/copilot-local.ps1, arnes-copilot.ps1 | Arneses de prueba-local; arnes-copilot se cuelga o falla tras escribir |
| J/tests/falsos/ otros (`*copilot*.ps1`, 30 en total) | Por paso/milestone (m20a, m22, m23…). No los he leído todos |

Gary (G/tests/fakes/):

| Fichero:línea | Qué simula |
|---|---|
| G/tests/fakes/copilot_fake.py:75-76 | `GARY_FAKE_REJECT_MODEL`: «Model ... is not available» |
| G/tests/fakes/copilot_fake.py:78-84 | `GARY_FAKE_REJECT_EFFORT`: esfuerzo no soportado (400) |
| G/tests/fakes/copilot_fake.py:113-120 | Hijo dormido con pidfile (cuelgue) |
| G/tests/fakes/copilot_fake.py:52-68, 122-125 | Evento de uso real (`usage_checkpoint`) |
| G/tests/fakes/copilot_fake.py:132 | `sleep_s` (lento) |
| G/tests/fakes/copilot_sequence.py | Configuración distinta por llamada |
| — | No simula cuota, ni sesión, ni JSON roto |

## 10. Gary (resumen)

- Una sola puerta: `copilot.run_copilot` (G/gary/copilot.py:461). Cuatro callers (§1).
- Perfiles de permisos: `read` y `edit` (copilot.py:25-39). Sin add-dir ni allow-all-paths.
- Créditos: `--max-ai-credits` solo existe en `build_command` y no lo usa ningún caller.
- Tiempos: timeouts de cada caller; cuota y autenticación son familias de `infra.py`.
- Registro: `GARY_HOME/registro/AAAA-MM.jsonl` y `copilot.jsonl` por ejecución.
- Fake: `tests/fakes/copilot_fake.py`, sin cuota ni cuelgue propio (el cuelgue lo da `sleep_s`).

## Anotaciones

- Hueco: en J, la lectura de `tareas` (fichas, comparar, revisión) corre con `--allow-all-tools` y sin `--deny-tool=write`. La protección es posterior (<script anterior>:432-441).
- Hueco: `<script anterior>` no tiene tope por llamada (<script anterior>:374).
- Hueco: J no distingue cuota ni sesión de un fallo de red: todo es «racha de fallos» (<script anterior>:463).
- `--no-color` no aparece en ninguna llamada a Copilot (solo en git diff, <script anterior>:2252). J usa `--effort`; gary usa `--reasoning-effort`.
