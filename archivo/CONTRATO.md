# IdeFalso — Contrato de construcción

Para la IA que construye. Léelo entero antes de empezar. Haz solo la entrega que te pidan y para al terminarla.

## Qué es IdeFalso

Una herramienta personal para programar Java en una VDI Windows corporativa con pocos recursos. Sustituye a VS Code en el día a día: varios repos, navegar entre métodos, editar, ver diffs lado a lado, lanzar herramientas y hablar con un agente propio de cada repo que recuerda el proyecto.

La pieza central es el **handoff por repo**: un documento que cada llamada a la IA recibe entero y que se actualiza al terminar cada tarea, con la aprobación del usuario. Así la siguiente IA siempre sabe dónde estamos.

Copilot CLI es el motor, pero no nos fiamos de él: a veces se cuelga y sus subagentes fallan. Por eso cada llamada es un proceso con tiempo límite que se puede matar, y todo el estado vive en ficheros nuestros. El motor se puede cambiar por otra CLI sin tocar nada más.

## Restricciones del entorno (no negociables)

- Destino: Windows (VDI), sin permisos para instalar. Se desarrolla y prueba en Linux. El código debe funcionar en los dos.
- Java 25, solo módulos del JDK. Sin Maven, sin Gradle y sin librerías. Se arranca con el lanzador de código fuente (`java src/...`, JEP 458).
- Los proyectos del usuario usan JDK 8, 11, 21 y 25: cada repo declara su `javaHome`.
- Interfaz (desde la entrega 2): HTML y JS sin librerías ni CDN.
- Los datos de prueba van en `IdeFalso/.test-home/` (añádelo a `.gitignore`), nunca en `/tmp`.

## Quién ya lo hizo (decidido; no lo vuelvas a investigar)

| Pieza | Referencia | Veredicto |
|---|---|---|
| Memoria del proyecto | Patrón «memory bank» de Cline, HANDOFF.md, AGENTS.md | Adaptar: un único documento por repo, con secciones fijas y aprobación por diff |
| Agente por repo | Copilot lee `AGENTS.md` y agentes propios en `.github/agents` (`--agent`) | Usar tal cual: cada repo puede indicar su agente |
| Que Copilot interactivo también vea el handoff | Copilot carga instrucciones del repo (`copilot instruction` lista las fuentes) | Usar: comando `handoff link` |
| Sesión persistente editor ↔ agente | ACP (`copilot --acp`) | Más adelante. Ahora, una llamada por proceso porque se mata fácil |
| Cálculo de diffs | `git diff --no-index` | Usar git; no escribir un algoritmo de diff |
| Parser de Java | `com.sun.source.tree` (viene en el JDK) | Usar en la entrega 4 |
| Catálogo de herramientas | `docs/referencia/plan_cockpit_v2.md`, sección 7 | Se implementa desde la entrega 6 |
| Tareas con argumentos por repo | just, Taskfile, mise | Adaptar la idea (tareas en texto por repo). No se pueden instalar |
| Cola de procesos | pueue, task-spooler | Adaptar la idea: candado propio para las JVM |
| Editor | Fork de Micro (Go), Helix, Neovim | Descartado: exige meter un binario nuevo en la VDI y mantener un editor ajeno |
| Editor | Zed (Rust), mirado el 02-12 | Descartado para la VDI: va con instalador o winget, pide una GPU con DirectX 11 y driver del fabricante, y su Java es jdtls, el mismo servidor que ahoga la VDI (`zed.dev/docs/windows`, `zed.dev/docs/languages/java`). Como base tampoco: del orden de 1,3 M de líneas de Rust (dato de terceros), hay que compilarlo fuera y meter el binario, y sus extensiones no documentan paneles propios. Sí confirma el camino de ACP: Copilot CLI se conecta a Zed con `copilot --acp`. Si un día la VDI deja ejecutarlo, se usa como editor y IdeFalso queda como arnés |

## Reglas de trabajo

- TDD: primero el test en rojo y después el código. Los tests no usan librerías: `java tests/RunTests.java` sale con código distinto de 0 si algo falla.
- Los tests no llaman a Copilot real. Usan `tests/FakeAgent.java`, un agente falso que se configura para: devolver lo que recibe, dormir, devolver un handoff válido, devolver un handoff roto y lanzar un proceso hijo que duerme. La prueba con Copilot real va aparte y se informa aparte.
- Una responsabilidad por clase. Sin clases Utils ni Helpers, sin código muerto y sin interfaces de un solo uso.
- No añadas nada que no esté en la entrega pedida. Si crees que falta algo, apúntalo en el informe como propuesta.
- No toques `maqueta_cockpit.html`, `presentacion_cockpit.html`, `docs/referencia/` ni nada fuera de `IdeFalso/`.
- Lo que no puedas probar (por ejemplo, lo propio de Windows) lo dices en el informe. No lo das por bueno.
- git: `git init` si no existe. Un commit al cerrar la entrega, añadiendo los ficheros uno a uno (nunca `git add -A` ni `git add .`).

## Datos en disco

`IDEFALSO_HOME`, por defecto `~/.idefalso/`:

```
config.properties            valores por defecto: motor, modelo, esfuerzo, tiempos, tamaño del handoff
global.md                    instrucciones del usuario para todos los repos (las escribe él; el agente no las toca)
jvm.lock                     candado del guardián de JVM (entrega 2)
repos/<id>/repo.properties   path, javaHome y, si los tiene, modelo, esfuerzo y agente propios
repos/<id>/instrucciones.md  instrucciones fijas del usuario para este repo (el agente no las toca)
repos/<id>/tareas.properties tareas del repo con sus argumentos (entrega 2)
repos/<id>/handoff.md        el documento vivo, que aprende y lo actualiza el agente con aprobación
repos/<id>/chat.md           los últimos turnos de la conversación con el agente del repo (entrega 2.1)
repos/<id>/history/          versiones anteriores del handoff (las últimas 20)
repos/<id>/runs/<fecha>/     prompt.md, salida.txt, error.txt, meta.properties (comando, código de salida, duración)
```

- La configuración va en `.properties` porque el JDK lo lee sin librerías. No escribas un parser de JSON en la entrega 1.
- Nada de esto vive dentro del repo del usuario, salvo el fichero opcional de `handoff link`.

## El handoff

Plantilla con 6 secciones fijas, en este orden:

1. `## Qué es`: propósito, módulos, comandos exactos para compilar y para lanzar un test, y JDK.
2. `## Estado actual`: en qué se trabaja, rama y qué está a medias.
3. `## Decisiones`: fecha, decisión y motivo.
4. `## Trampas`: lo que ha dado problemas antes, con fichero:línea.
5. `## Siguiente paso`
6. `## Registro`: las últimas 15 entradas, con fecha y una línea.

Ciclo:

1. Cada llamada al agente lleva el handoff entero al principio del prompt.
2. Al acabar la tarea, una segunda llamada recibe el handoff, la tarea, la respuesta y el `git diff --stat` del repo. Devuelve el handoff completo y actualizado entre las marcas `<<<HANDOFF` y `HANDOFF>>>`. El modelo de esta llamada es configurable (`handoff.model`) y puede ser uno barato.
3. El motor lo valida sin IA: marcas presentes, las 6 secciones en orden y tamaño menor o igual que `handoff.maxBytes` (por defecto 12000). Si no cumple, lo descarta, lo registra y avisa.
4. Enseña el diff, calculado con git, y pregunta `¿Aplicar? [s/N]`. Si la respuesta es sí, guarda la versión anterior en `history/` y escribe la nueva.
5. Si el handoff pasa del tamaño, `handoff compact` pide una versión compacta por el mismo camino: validar, diff y aprobar.

## Llamada al agente

- El comando base es configurable (`agent.command`, por defecto `copilot`). Lleva `-s` y, si están configurados, `--model`, `--reasoning-effort` y `--agent`.
- El prompt va por stdin, en UTF-8. Copilot lo admite según `copilot --help`; compruébalo. Si no funciona, usa `-p` y controla el límite de 32 KB de la línea de comandos de Windows.
- En Windows, `copilot` puede ser un `.cmd`. Si hace falta `cmd /c`, ningún texto del usuario va en la línea de comandos: por eso el prompt va por stdin.
- El proceso corre con el repo como directorio de trabajo. `JAVA_HOME` y `PATH` del repo se aplican solo al proceso hijo.
- Tiene tiempo límite (`agent.timeoutSec`, por defecto 300) y reintentos (`agent.retries`, por defecto 1). Al vencer el tiempo, mata el proceso y todos sus descendientes (`ProcessHandle.descendants()`).
- Por defecto es de solo lectura. Averigua con `copilot help permissions` qué flags lo garantizan y documéntalo. `--write` permite editar.
- Todo queda guardado en `runs/`.

---

## Estado

| Entrega | Estado |
|---|---|
| 1 | Hecha (commit `a19978a`). Verificada el 23-11: 13/13 tests en verde. Prueba real hecha con otro motor (Claude Haiku por un adaptador) porque la cuota de Copilot estaba agotada: el segundo `ask` respondió con la decisión que dejó el primero en el handoff |
| 1.1 | Hecha (commit `0a38f6c`). Verificada el 23-11: el handoff ya no se ensucia, `ide.sh` compila una vez y recompila cuando toca, y el fixture está limpio. Quedan 2 fallos, que se corrigen al empezar la entrega 2 |
| 2 | Hecha (commit `72ea1d7`). El informe se perdió por un corte de conexión. Verificada el 23-11: 32/32 tests en verde, los dos fallos de la 1.1 corregidos y prueba real de la cola hecha (el segundo build esperó al primero, que tenía el candado) |
| 2.1 | Hecha (commit `5fcbeb2`). Verificada el 23-11: 37/37 tests en verde. En la prueba real, la tercera pregunta resume bien las dos anteriores. Se hizo con Haiku y `--no-update` porque la cuota de Copilot está agotada: Copilot todavía no se ha probado de verdad en ninguna entrega |
| 4 (núcleo de navegación) | Hecha en la rama `e4-nav` (commit `fdd2894`). Verificada el 23-11: 7/7 tests y 27 casos de `definitionAt`. Con `-Xmx96m`: 3.000 clases en 138 ms, reindexar 1 fichero en 15 ms, 13 MB de heap. Se fusiona con `main` sin conflictos (`git merge-tree`). Pega: `java tests/NavTests.java` no arranca sin compilar antes `src/` |
| 2.2 | Hecha (fusión `3b2c6f7` y commit `77f1515`). Verificada el 24-11: 47/47 y 7/7 en verde. Leídos los arreglos de PowerShell, netstat, procesos externos y handoff: bien. Quedan dos trampas, que se corrigen al empezar la 3a |
| 3a | Hecha (commit `ac74252`). Verificada el 24-11: 61/61 y 7/7. Prueba propia con `curl` (`IdeFalso-scratch/verif-3a/probar.sh`): 401 sin token, 403 con Host u Origin ajenos, con `..`, con ruta absoluta y con un enlace que sale del repo; guarda un fichero CRLF en ISO-8859-1 cambiando solo una línea; 409 con mtime viejo; escucha solo en 127.0.0.1; 85 MB de RSS. **Fallo:** `ide serve` escribe `docs/api.md` en la carpeta desde la que se lanza, y lanzado dentro de un repo de trabajo lo ensucia. Viene de una frase ambigua del contrato. Se corrige al empezar la fase 2 |
| 3b | Hecha (commit `e26d16d`). Verificada el 24-11: 67/67, 7/7 y 7 tests de JS. Prueba propia en un navegador real (Playwright) sobre una copia de su entorno, con `FakeAgent`: - pregunta, respuesta con `fichero:línea` y propuesta de handoff; «Aplicar» escribe el handoff en disco con su copia en `history/`; - la cita abre el fichero en la línea 45; - editar y Ctrl+S cambia solo esa línea; con un cambio externo da 409, con «Recargar» y «Guardar encima», y no sobrescribe; - la paleta `@calc` da las 3 sobrecargas; - «Cancelar» mata el agente colgado; - ninguna petición fuera de 127.0.0.1 y 97 MB de RSS. Capturas en `IdeFalso-scratch/verif-3b/`. **Dos fallos impiden usarla en la VDI:** `prueba-vdi.ps1` no se puede analizar en Windows PowerShell 5.1, y el `java` del PATH puede no ser el 25. Van en la 3.1 |
| 3.1 | Hecha (`25bb473`) y verificada el 24-11: - con un Java 11 falso, `ide.sh` sale con el mensaje y código 1; - los `.ps1` están en ASCII y el parser de PowerShell no les encuentra errores. |
| 3.2 | Hecha (`0efcfed` y `adab6e1`). Verificada el 24-11: 72/72 y 7/7. - Flags y limpieza del entorno de Copilot: aplicados al lanzar el agente y con test. - El clasificador de errores se usa en la CLI y en la ventana. - Las llamadas que escriben en stderr están protegidas. - **Un fallo:** los `Start-Process` no ponen comillas, y una ruta con espacios rompe la prueba (reproducido con `pwsh`). Va en la 3.3 |
| 3.3 | Hecha (`aee3137`) y verificada el 24-11: 74/74 y 7/7. Las 6 llamadas a `Start-Process` pasan una línea con comillas. Probé 9 casos de ida y vuelta con el analizador de argumentos de .NET (vacío, espacios, comillas, barras finales, tabulador) y ninguno falla. Solo falta la VDI: la rama de `cmd.exe` con `mvn.cmd` |
| R1 | **Cerrada el 25-11.** Fases 0 a 2 sobre `aee3137`. Lote R1-a: ola 1 (`bee8875`), ola 2 (`b319eba`), E1b (`e9c40cd`) y E1c (`972c5b3`), todo verificado por Claude con 78/78, 7/7 y 12/12. El servidor arranca en 40 ms (antes 61) y su RSS baja de 48,7 a 44,6 MB. `RunTests` tarda 82 s: los tests 76 a 78 de pwsh se comen lo que ganó F5 (ver E1d). Falta probar en la VDI: `eco.cmd` (F2), `ide.ps1` con PowerShell 5.1 y bloqueos reales de ficheros. Siguiente: A0 |
| A0 | Hecha (`39fb27f`) y A0b (`6368dcf`), verificadas por Claude el 25-11: 83/83, 7/7 y 12/12. El informe cuadra a mano (error estándar con n−1, `pass^k` y comparación). Los créditos son `nanoAiu`/1e9, como en Gary. Antitrampas: se vuelve a poner el oráculo; `ficheros_tocados` sale del commit base (con identidad propia, sin firma y con `--no-verify`) más `git diff` contra él, así que también ve los commits del agente; y la marca `sospechosa`. **A0c** (`2dba6f0`), la primera medida real en Linux: Haiku y Hydrogen, con skill y sin ella, sobre 5 tareas de jsoup. Verificada el 26-11: 85/85, 7/7 y 12/12, y las cifras recalculadas cuadran. La skill baja de forma constante el tiempo, los tokens y los $, y deja las sospechosas en 0. El acierto no se puede comparar todavía. **A0d** (`7ce6df7`) y **A0e** (`29d0b9f`), verificadas por Claude el 27-11: 86/86, 7/7 y 12/12; las cifras recalculadas cuadran. Con 20 tareas y los mismos permisos, la skill v1 hacía rendirse a Haiku (49/60). La v2 (`skills/java-arreglar-v2.md`) acierta igual que sin skill (57/60 frente a 56/60) y baja el coste un 28,6 % ±12,2, con 0 sospechosas. Sustituye a la v1. **M0 fase 0** (`38d4045`), hecha con dos subagentes Sonnet y verificada por Claude el 01-12: 90/90, 17/17 y 12/12. Batería del mapa frente a los `.class`: jsoup 98,5 % de precisión y 99,0 % de exhaustividad; commons-lang 94,7 % y 99,3 %. Valen como ocultas 13 de 20 tareas (6 no compilan contra la base y 1 agota el tiempo). Suite completa: jsoup ~16 s y commons-lang ~97 s, así que va en modo `completa`. Paso 0 con Haiku real: `ide mapa` funciona en el sandbox, con 0 denegaciones y 0,014 $. La ficha cubre el fichero cambiado en 13 de 20 tareas; en 6 de jsoup sale vacía porque la instrucción no nombra código. No se reescriben las instrucciones: el brazo `mapa-prompt` se analiza también solo en las tareas con ficha no vacía. **M0 fase 1** (`affbca1`, 01-12), verificada por Claude: 40 preguntas × 2 formatos × 3 repeticiones con Haiku, por 0,034 $. Acierto F1 92,5 % y F2 94,2 %; la diferencia pareada es −1,7 ±5,2 y la de tokens, −8 ±29. Gana F1 por la regla (empate en acierto y menos tokens). Es un empate práctico, y F1 ya es el formato por defecto. agy no tiene cuota hasta el 03-12 hacia las 10:13, así que el paso 0 y la fase 1 de Hydrogen quedan pendientes. **M0 fase 2 con Haiku** (`c3a84b2`, informe `docs/revision/m0-mapa.md`, 02-12): 195 ejecuciones, 5,77 $ y ningún ganador por la regla, así que M0 termina sin fase 3. La base acierta 51 % con el oráculo oculto. Los cuatro brazos suben de +5 a +8 pp sin salir del ruido, y 8 de 13 tareas no discriminan. Haiku usa la herramienta en el 44–51 % de las ejecuciones (no se repite el 0 % de harness). `mapa-herr` encarece un 16 %. No hay anclaje. El rojo de la suite en lang-8159 y lang-1023 era `FastDatePrinterTimeZonesTest` (zona horaria), ya en el origen; está apuntado en `suite.fallos_conocidos`. Hydrogen: el paso 0 está bien (02-12). La fase 1 y la fase 2 están preparadas pero sin lanzar. Siguiente: lo decide el usuario (la parte visual, M1 Spring o más tareas). |
| 5 | Escrita en el árbol de trabajo, sin commit. Revisada por Claude el 02-12 leyendo el código, sin ejecutar los tests: el camino feliz tiene test, pero no cumple «idéntico a la foto» (F1 a F5). Se cierra con la 5.1 |
| 5.1 | Entregada (`3f32ba9`) y corregida (`0756ac9` en `master`, con C9; `75a4870` en la rama `prod-52`, con C1 a C8). Verificada por Claude el 02-12: sus casos propios de foto, descarte y filtro de secretos pasan todos sobre `prod-52`, y las baterías dan 102/102, 17/17, 20/20 y 8/8. Falta la parte de ventana (el aviso de C7 y los botones), que va con la ventana de la 5.2 |
| 5.2 | Partes A, B y C y correcciones K1 a K5 en `master` (`a67eaf8`). Ventana con la disposición tipo VS Code en la rama `ventana-52`: entrega `293e1f5` y correcciones V1 a V6 en `4a9feed`. Verificada por Claude el 02-12: baterías 105/105, 17/17, 29/29 y 8/8, y la ventana real medida en el navegador a 1366×768 (diff: 49 columnas por lado con el chat abierto y 73 con el chat plegado). **`ventana-52` va a `master`.** Queda una segunda pasada, W1 a W5; la principal: la fila de un fallo de test abre el fichero en la línea 1 **03-12:** `ventana-52` ya está en `master`. W1 a W5 entregadas en `ventana-w` (`78a850b`) y verificadas por Claude: baterías 108/108, 17/17, 33/33 y 8/8, nueve casos propios y la ventana en el navegador. **`ventana-w` va a `master`.** |
| M0 | Hecha (`c3a84b2`). Sin ganador: ni la ficha en el prompt ni la herramienta mejoran de forma medible (`docs/revision/m0-mapa.md`) |
| M2 | Hecha (`c538507` en `master`). Verificada por Claude el 02-12: las cifras recalculadas desde los jsonl son las del informe. **Rechazada**: acierto 23/39 frente a 21/39 (−5,1 pp ±10,1) y coste +27,5 % ±12,7. La v2 se queda. Haiku obedeció 39 de 39 veces y sus 39 tests fallaban sobre el commit base; aun así acertó 21: su test fija su propia lectura de la tarea, no la del juez. 4 tareas siguen en 0 de 6 (`jsoup-2611`, `jsoup-2614`, `jsoup-2630` y `lang-e2a0`): no distinguen brazos |
| M1 | Fase 0 corregida (`4ebf4e9`, rama `m1-spring`) y humo pasado. E1 a E3 y E5 aplicados. E6 paró en `m1-01`: el build de apollo baja su especificación OpenAPI de internet y el sandbox no tiene red. Claude lo comprobó sin tokens: con la especificación servida desde disco pasan las 15 tareas en el sandbox de imitación. Falta E7 (ver «E6: apollo baja su especificación de internet») y, sin más paradas, E6 repetido, sondas, humo, fase 1 y techo. Tokens gastados desde el humo: 0 **03-12:** E7 hecha, E6 15 de 15, sondas y humo bien, y fase 1 medida (90 ejecuciones, 1,15 $): **la v2 aguanta en Spring**. El techo de Sonnet no vale. Faltan E8 y repetir el techo (ver «M1: resultado y lo que queda»). **03-12, tarde:** `m1-spring` ya está en `master` (`1b0fd9a`). Techo repetido verificado: 13 de 15 con el combinado. `m1-e8` verificada: va a `master`. Sigue la A1a |
| Entrega PR | Pedida el 03-12. Núcleo de PR1 hecho (`pr1`, `9898de1`) y verificado por Claude: va a `master` con N1 a N4. La sonda de la VDI respondió y PR3 ya no espera. Núcleos cerrados y sin vista: PR1b, PR2 y PR3. Maquetas `pr-a` y `pr-b` hechas (`maquetas-pr`, `48e377d`): falta que el usuario elija. Fusión de prueba de `master`, `pr1` y `m1-e8`, hecha por Claude en scratch: sin conflictos y con las cuatro baterías en verde (110, 17, 33 y 13). **03-12, noche:** en `master` (`883b0b1`) están N1 a N4, los núcleos de PR2, PR1b y PR3 y el paso «Antes del push» de la vista (maqueta `pr-b`, elegida por el usuario). Verificado por Claude con casos propios: baterías 120, 17, 35 y 14; N1 a N4 confirmadas; 7 defectos para la segunda pasada (K1, D1 a D3 y S1 a S3) y 4 pulidos de la vista (V1 a V4). Ver «Ronda 2: verificación de Claude y segunda pasada» |
| A1 (arnés) | A1a medida (`5588ffb`) y verificada por Claude el 03-12: con el test que decide a la vista, Haiku acierta 45 de 45; sin él, 35 de 45. Regla aplicada: la A1 no lanza el agente sin un test que decida y el bucle automático no se construye. Siguiente: el núcleo «arreglar con el test que decide» (A1c), sus dos maquetas y la medida A2a |
| Ronda 3 (04-12) | Cortada: la otra IA se quedó sin cuota. Hechas y verificadas por Claude: la segunda pasada de la entrega (`979ba8b`; K1, D1 a D3 y S1 a S3 valen; baterías 120, 17, 35 y 14) y las maquetas `a1-a` y `a1-b` (`1b06baa`), que esperan al usuario. Otra sesión de Claude Code (Opus a esfuerzo medio orquesta, Sonnet escribe) la cerró el 04-12: el núcleo de la A1c, la segunda pieza de la vista y la medida A2a están en `master` (`1262e5e`; baterías 122, 17, 58 y 19), sin verificar. Ver «Ronda 3: entregada (04-12)». Ver «Ronda 3, cortada (04-12)». Prueba del verificador (04-12): Opus `xhigh` y Fable `low` empatan y encuentran 9 defectos que Claude no vio; dos rompen límites y siguen en `master` (TP1 y TP2). Desde ahora verifican los dos a la vez y Claude revisa. Primero va la tercera pasada (TP1 a TP12) |
| Ronda 4 (04-12) | Hecha por otra sesión (Opus a esfuerzo medio orquesta, Sonnet escribe, verifican Opus `xhigh` y Fable `low`). En `master` (`7ad5675`): la tercera pasada (TP1 a TP12), 6 arreglos del núcleo de la A1c y 4 de la entrega. Claude repitió TP1, TP2 y TP5. Coste: 41,36 $. Quedan 7 puntos menores (C1 a C7). Ver «Ronda 4: entregada y decidida (04-12)» |
| Ronda 5 (05-12) | Hecha por la misma sesión que orquesta. En `master` (`f8b98bb`; baterías 145, 17, 144 y 19): la cuarta pasada (C1 a C7 y Q6), la A1c en la ventana y 6 arreglos de la verificación (X1 a X6), ninguno grave. Claude repitió C5 con el lanzador real y encontró tres huecos del push y uno de los lectores de XML. Decidido en «Ronda 5: entregada y decidida (05-12)»: la quinta pasada, R5-1 a R5-14. Coste: 38,26 $ | — |
| Ronda 6 (09-12) | En `master` (`37b03d7`; baterías 153, 17, 181 y 19): la quinta pasada (R5-1 a R5-14) y 3 arreglos de su verificador. Claude repitió sus casos del push y del Excel: bien. Queda una sexta pasada menor (R6-1 a R6-6), sin ronda propia. Coste: 24,30 $ | — |
| Maquetas | Hechas y verificadas el 23-11: sin errores de JS, sin peticiones externas, capturas revisadas también a 1366×768. Falta que el usuario elija. Ajustes que hereda la entrega 3: (1) en la paleta, `OrderService` sale como «Método» y es una clase; (2) la etiqueta «Up» de B debe decir «Activo»; (3) en oscuro, el texto `--fg3` sobre `--hover` da 4,3:1 y hay que subirlo a 4,5 o más; (4) a 1366 px el código se corta por la derecha: hace falta poder plegar los paneles o activar el ajuste de línea |

## Entrega 1 — Motor del agente, handoff y varios repos (CLI) — HECHA

Se usa con `java src/ide/Ide.java <comando>`, envuelto en `ide.ps1` e `ide.sh`.

| Comando | Qué hace |
|---|---|
| `repo add <id> <ruta> [--java-home X]` | Crea la carpeta del repo y el handoff de plantilla |
| `repo list` | Lista id, ruta, rama actual, tamaño del handoff y fecha de su última actualización |
| `handoff init <id>` | Rellena «Qué es» con una llamada al agente; pasa por validar, diff y aprobar |
| `ask <id> "<tarea>" [--model M] [--effort E] [--write] [--no-update]` | Llama al agente con el handoff y después propone actualizarlo |
| `handoff show\|compact\|history <id>` | Ver, compactar o listar versiones |
| `handoff link <id>` | Copia el handoff a la ruta de instrucciones que Copilot carga sola (verifícala con `copilot instruction`) y la añade a `.git/info/exclude` del repo |

Tests obligatorios, todos con FakeAgent:

1. `repo add` crea la estructura y un handoff con las 6 secciones.
2. El prompt que recibe el agente contiene el handoff entero y la tarea.
3. Los flags de modelo, esfuerzo y agente llegan cuando están configurados, y no aparecen cuando no lo están.
4. Tiempo límite: un agente que duerme y lanza un hijo muere a tiempo, con el hijo incluido.
5. Un reintento tras el tiempo límite, y un error claro si vuelve a fallar.
6. Handoff válido y respuesta «s»: se aplica y la versión anterior queda en `history/`.
7. Handoff válido y respuesta «N»: no cambia nada.
8. Handoff roto (falta una sección, sobra tamaño o faltan las marcas): se rechaza y el fichero no cambia.
9. Cada llamada deja su run completo en `runs/`.
10. El `JAVA_HOME` del repo llega al proceso hijo.

Prueba real, aparte de los tests:

- Crea `tests/fixtures/demo-repo` con 5 o 6 clases Java y su `git init`.
- Ejecuta `repo add`, `handoff init` y dos `ask` seguidos con Copilot real.
- Comprueba que el segundo `ask` usa lo que el primero dejó en el handoff.

Terminado cuando `java tests/RunTests.java` pasa entero y la prueba real está hecha, o se explica por qué no se pudo hacer.

Informe (máximo 40 líneas):

- Ficheros creados y líneas de cada uno.
- Salida de los tests.
- Prueba real: comandos, duración de cada llamada y diff del handoff entre el primer y el segundo `ask`.
- Medidas: tiempo de arranque del CLI y RAM máxima del proceso java.
- Flags de solo lectura elegidos y de dónde salen.
- Qué no se ha podido probar.
- Propuestas que no has hecho.

**Para ahí. No empieces la entrega 2.**

---

## Entrega 1.1 — Correcciones de la verificación

Cada punto lleva la prueba de por qué hace falta.

1. **Arrancar desde clases compiladas.** Medido el 23-11 con `repo list`: el lanzador de código fuente gasta unos 240 MB y 0,48 s; con las clases ya compiladas, 41–51 MB y 0,03 s.
   - `ide.sh` e `ide.ps1` compilan a `build/classes/` con `java --module jdk.compiler/com.sun.tools.javac.Main` solo si algún `.java` es más nuevo que la última compilación. Esto funciona aunque no haya `javac` en el PATH.
   - Después ejecutan con `java -XX:+UseSerialGC -Xmx96m -cp build/classes ide.Ide`.
   - Añade `build/` a `.gitignore`.
   - Terminado cuando la segunda ejecución no recompila y `repo list` baja de 80 MB de RAM máxima. Informa de la medida.
2. **El motor se puede cambiar de verdad.** Ahora `AgentInvocation.java:48-61` mete siempre flags de Copilot. Para probar con otro motor hizo falta un adaptador que los ignorase.
   - Pasan a `config.properties`: `agent.args.base`, `agent.args.readonly`, `agent.args.write`, `agent.flag.model`, `agent.flag.effort` y `agent.flag.agent`.
   - Los valores por defecto son los de Copilot de ahora. Si una clave está vacía, ese flag no se pasa.
   - Test: con un perfil de otro motor, la línea de comandos solo lleva los flags de ese perfil.
3. **Tres niveles de instrucciones.** Cada prompt se monta en este orden, saltándose los ficheros que no existan: `global.md`, después `repos/<id>/instrucciones.md`, después el handoff y al final la tarea. El agente nunca modifica `global.md` ni `instrucciones.md`. Tests: orden y presencia en el prompt, y que la actualización del handoff no los toca.
4. **Que el handoff no se ensucie.** En la prueba real, ante «apúntalo», el agente creyó que tenía que escribir él el fichero. La actualización registró como hecho que «no se pudo escribir», cuando sí se escribió. Ahora `askPrompt` (`HandoffTemplate.java:50`) no le explica nada al agente.
   - Antes del handoff va un preámbulo fijo: «Esto es la memoria del repo. No la edites ni intentes escribirla: el sistema la actualiza al terminar».
   - En el prompt de actualización: «Registra solo hechos del repo, decisiones y tareas. No registres nada sobre el propio sistema ni sobre si el agente pudo escribir ficheros».
   - Test: los prompts contienen esas frases.
   - Prueba real: `ask` con «Apunta esta decisión: …» y comprobar que el handoff no menciona problemas de escritura.
5. **No tocar el fixture.** La prueba real hizo `git init` dentro de `tests/fixtures/demo-repo/`, que ahora tiene un `.git` anidado. Bórralo. Las pruebas reales trabajan sobre una copia en `.test-home/`. Test: después de `RunTests`, `tests/fixtures/demo-repo/.git` no existe.
6. Repite la prueba real: con Copilot si hay cuota y, si no, con un perfil de otro motor del punto 2. Informa de cuál has usado.

Informe con el mismo formato que la entrega 1. **Para al terminar.**

---

## Entrega 2 — Tareas por repo y guardián de JVM (CLI)

Esto equivale a las configuraciones de ejecución de un IDE, pero en texto, con un guardián que evita que la VDI se ahogue.

**Antes de empezar, corrige estos dos fallos que quedan de la 1.1:**

- **El test 14 depende de la hora y toca el workspace real.** Envejece el sello 60 s y espera que se recompile, pero eso solo pasa si algún `.java` se editó en el último minuto: el 23-11 falló por eso. Además, borra `build/classes` del proyecto de verdad. Tiene que trabajar sobre una copia de `ide.sh` y `src/` dentro de su carpeta de test, y hacer `touch` de un `.java` de esa copia.
- **`ide.ps1` falla desde la segunda ejecución en Linux** (probado con pwsh 7.4.6). `Get-Item` no ve el fichero `.compiled` porque empieza por punto y cuenta como oculto. Usa `Get-Item -Force`. Añade un test que ejecute `ide.ps1` dos veces si `pwsh` está disponible.

**Configuración precargada.** `repo add` mira el repo y deja escrito un `tareas.properties` inicial, sin que el usuario tenga que escribirlo:

- Si hay `pom.xml`: tareas `build`, `test` y, si es Spring Boot, `run` con su puerto (de `server.port` en `application.properties` o `application.yml`, o 8080).
- La versión de Java sale de `maven.compiler.release`, `maven.compiler.source` o `java.version` del pom. Si hay un JDK configurado para esa versión en `config.properties` (`jdk.8=…`, `jdk.11=…`, `jdk.21=…`, `jdk.25=…`), se usa como `javaHome`.
- Enseña lo que ha detectado y no pisa un `tareas.properties` que ya exista.

**Argumentos como en un IDE.** Además de `cmd`, cada tarea admite:

- `<tarea>.env.<VAR>=valor`: variables de entorno, por ejemplo `SPRING_PROFILES_ACTIVE`.
- `<tarea>.args.default=…`: valores por defecto de `{0}`, `{1}`…
- `<tarea>.dir=…`: un submódulo como directorio de trabajo.

`repos/<id>/tareas.properties`, por ejemplo:

```
build.cmd=mvn -q -o package -DskipTests
build.kind=build
test.cmd=mvn -q test -Dtest={0} -Dsurefire.failIfNoSpecifiedTests=false
test.kind=build
run.cmd=mvn -q spring-boot:run -Dspring-boot.run.arguments=--server.port={port}
run.kind=service
run.port=8080
check.steps=build,test
test.filter=<comando del recortador de logs del usuario>
```

| Comando | Qué hace |
|---|---|
| `run <id> <tarea> [args…]` | Sustituye `{0}`, `{1}`… y `{port}`. Ejecuta en el repo con su `JAVA_HOME`, enseña la salida en directo y la guarda en `runs/` |
| `ps` | Tareas y servicios lanzados por IdeFalso (repo, tarea, PID, puerto, desde cuándo) y los demás procesos java de la máquina |
| `stop <id> <tarea>` | Mata la tarea y sus descendientes |
| `tasks <id>` | Lista las tareas del repo con sus argumentos |

Reglas del guardián:

- **`kind=build`:** solo una a la vez en toda la máquina, con candado en `jvm.lock` (PID, repo, tarea). Si está ocupado, dice quién lo tiene y espera en cola; con `--no-wait`, falla. Un candado cuyo PID ya no existe se recupera.
- **`kind=service`:** antes de arrancar comprueba si el puerto está libre. Si no lo está, dice quién lo ocupa (si es un servicio de IdeFalso, su repo y su tarea) y propone el siguiente puerto libre; con `--port-auto`, lo usa sin preguntar. Aunque el puerto esté libre, avisa de cuántos servicios hay ya levantados y cuáles son. Los servicios no cogen el candado de build.
- **Builds de Maven lanzados fuera de IdeFalso** (su línea de comandos contiene `org.codehaus.plexus.classworlds.launcher.Launcher`): cuentan como un build, y el tuyo espera en cola igual.
- **Otros procesos java** que no ha lanzado IdeFalso: avisa, con su PID y su comando, pero no bloquea.
- **`steps`:** ejecuta las tareas en orden y para en el primer fallo.
- **`filter`:** pasa la salida por ese comando antes de enseñarla. El log guarda la salida completa.
- **En Windows, `mvn` es un `.cmd`.** Si hace falta `cmd /c`, los argumentos que escribe el usuario pasan la misma comprobación de caracteres peligrosos que ya existe para el modelo.

Si el usuario deja su script de semáforo en `docs/referencia/`, copia sus reglas donde no choquen con estas.

Tests, con un `tests/FakeTask.java` que imprime, duerme, falla o escucha en un puerto:

1. Dos builds a la vez: el segundo espera y arranca cuando acaba el primero.
2. `--no-wait` con el candado ocupado: falla con un mensaje que dice quién lo tiene.
3. Candado con un PID muerto: se recupera.
4. Puerto ocupado: lo detecta, dice quién lo ocupa y propone el siguiente libre.
5. Sustitución de `{0}`, `{1}` y `{port}`.
6. `steps` para en el primer fallo.
7. `filter` cambia lo que se enseña, pero no el log.
8. `stop` mata la tarea con sus hijos.
9. `ps` muestra tareas, servicios y los procesos java ajenos.
10. El `JAVA_HOME` del repo llega a la tarea.
11. `repo add` sobre un repo con un `pom.xml` de prueba (Java 21 y Spring Boot) genera `build`, `test` y `run` con su puerto, y elige `jdk.21`. Si ya existe `tareas.properties`, no lo pisa.
12. `env`, `args.default` y `dir` llegan a la tarea.
13. Un proceso falso cuya línea de comandos contiene el lanzador de Maven hace esperar a un build.
14. El test 14 corregido y el test de `ide.ps1`.

Prueba real, sobre una copia del demo-repo en `.test-home/`: una tarea `build` que compile y una `run` que lance `demo.Main`. Además, dos builds en dos terminales a la vez, con la salida de ambas.

Informe con el mismo formato. **Para al terminar.**

---

## Entrega 2.1 — Conversación con el agente del repo (CLI)

Ahora cada `ask` es independiente: solo recuerda lo que entra en el handoff. Esta entrega añade una conversación de verdad.

- **`chat.md` por repo** con los últimos N turnos (`chat.turns`, por defecto 6): pregunta y respuesta. Cada prompt se monta así: preámbulo, `global.md`, `instrucciones.md`, handoff, conversación y tarea. Al pasar de N turnos se borran los más viejos: lo que importa ya quedó en el handoff.
- **`chat new <id>`** empieza una conversación nueva. La anterior se guarda en `history/`.
- **El repo sale de la carpeta.** Si ejecutas `ide ask "…"` dentro de un repo registrado (o de una subcarpeta suya), no hace falta escribir el id. Lo mismo vale para `run`, `tasks` y `handoff`.
- **Filtro de secretos.** Antes de enviar, el texto que escribe el usuario (tarea y logs pegados) pasa por un filtro que cambia JWT, cabeceras `Authorization`, `password=…`, claves AWS o privadas e IP privadas por `[REDACTED_<tipo>]`, y avisa de cuántos ha cambiado. Ojo: el agente lee él mismo los ficheros del repo, así que esto solo cubre lo que tú le mandas.

Tests:

1. El orden de los bloques en el prompt.
2. La conversación pasa de N turnos: se queda con los N últimos.
3. `chat new` guarda la conversación anterior y deja la nueva vacía.
4. Detectar el repo desde una subcarpeta, y un error claro fuera de un repo registrado.
5. Cada tipo de secreto se filtra, y un texto sin secretos no cambia.

Prueba real: tres `ask` seguidos en los que el tercero solo se entiende con los dos anteriores. Por ejemplo, «¿Qué clase calcula el total?», «¿Y qué descuento aplica?» y «Resume las dos respuestas en una línea».

Informe con el mismo formato. **Para al terminar.**

---

## Entrega 2.2 — Robustez en Windows y coste del handoff (CLI)

Una revisión externa señaló fallos y los comprobé uno a uno en el código. Todos son reales. Varios solo salen en Windows, y por eso los tests de Linux no los ven. Se arreglan antes de la ventana, porque la entrega 3 se monta encima. Trabaja en la carpeta principal, en `main`. TDD: cada punto empieza con su test en rojo.

**0. Fusiona `e4-nav` en `main`.** No hay conflictos. Haz que `java tests/NavTests.java` arranque sin pasos previos, compilando `src/` igual que `RunTests`.

**1. El guardián lanza PowerShell en bucle en Windows.** `TaskRunner.waitForExternalMavenBuilds` sondea cada 150 ms. En cada vuelta, `ProcessInspector` lanza `pwsh` con `Get-CimInstance` si a algún `java.exe` le falta la línea de comandos. En Windows, Java casi nunca da la línea de comandos de otro proceso, así que esto pasa siempre: cada vuelta cuesta unos 110 MB y 0,3 s, o más con el antivirus.
- Sondeo cada 1 s, que sube a 2 s.
- Caché de la línea de comandos por PID más instante de arranque (`ProcessHandle.Info.startInstant`), para no confundir un PID reutilizado. Solo se pregunta a PowerShell por PID nuevos: como mucho una llamada por vuelta, y ninguna si no hay PID nuevos.
- Test: con un inspector falso que cuenta las llamadas, 10 vueltas con los mismos PID hacen 1 consulta.

**2. El aviso de puerto no funciona en Windows en español.** `PortInspector` (línea 121) exige la palabra `LISTENING`, y en una VDI en español `netstat` escribe `ESCUCHANDO`. Hoy nunca detecta un puerto ocupado.
- Decide por columnas y no por la palabra: línea `TCP`, dirección local que acaba en `:<puerto>` y dirección remota `0.0.0.0:0` o `[::]:0`.
- El análisis es una función pura que recibe el texto de `netstat`.
- Test con dos salidas literales de `netstat -ano`, una en inglés y otra en español. Las dos detectan el 8080 con su PID. Una conexión establecida con el 8080 como puerto remoto no cuenta.

**3. Los timeouts de los procesos externos no funcionan.** `GitClient.run` (líneas 110–114), `PortInspector` (84, 97 y 116) y `ProcessInspector` (144) leen la salida hasta el final con `readAllBytes()` y llaman a `waitFor` después. Si el proceso se cuelga, el timeout nunca llega. Si escribe más de 64 KB por stderr mientras se lee stdout, se bloquean los dos.
- Una sola clase lanza el proceso, lee stdout y stderr a la vez en hilos virtuales (el patrón que ya usa `AgentRunner`), aplica el timeout a todo y mata el árbol de procesos si se pasa.
- La usan esos tres. Usa también `AgentRunner` si encaja sin cambiar su comportamiento.
- Tests con `FakeTask`: (a) 200 KB por stdout y 200 KB por stderr acaban sin bloquearse; (b) un proceso que se pasa del timeout da error en menos de timeout + 1 s, y el proceso ya no existe.

**4. La respuesta del agente no pasa por el filtro de secretos.** `Ide.java` (326–331) solo filtra la tarea. La respuesta se guarda tal cual en `chat.md` (línea 364), entra en el prompt de actualización del handoff (372) y vuelve en los 6 turnos siguientes.
- Pasa la respuesta por `SecretRedactor` antes de guardarla y antes de reenviarla. En pantalla se ve entera.
- Test: `FakeAgent` responde con un JWT y un `password=…`. Ni `chat.md` ni el prompt de actualización los contienen, y sí `[REDACTED_…]`.

**5. Ficheros temporales con nombre fijo.** `chat.md.tmp`, `handoff.md.tmp` y `handoff.proposed.md` (`ChatStore.java:185`, `HandoffStore.java:73` y `:95`). Dos terminales sobre el mismo repo se pisan.
- El temporal lleva el PID y un sufijo aleatorio, en la misma carpeta, para que `ATOMIC_MOVE` siga valiendo.
- Test: con un `chat.md.tmp` y un `handoff.proposed.md` viejos en la carpeta, el guardado funciona y no los toca.

**6. La salida del agente se guarda entera en memoria.** `AgentRunner` (74–92) la acumula en `ByteArrayOutputStream`.
- Escríbela en `runs/<run>/stdout.log` mientras se lee y guarda en memoria como mucho 2 MB. Si pasa de ahí, recorta y avisa.
- Esto lo necesita también la salida en directo de la entrega 3.
- Test: `FakeAgent` emite 5 MB con `-Xmx96m`. No falla y el log tiene los 5 MB.

**7. Cada `ask` paga dos llamadas al modelo.** Después de cada tarea, `Ide.java` (370–395) hace una segunda llamada que reescribe el handoff entero, aunque la pregunta fuera de solo lectura y no haya cambios. Son dos peticiones de la cuota de Copilot por pregunta, y la cuota ya se agotó una vez.
- Ya existe `--no-update` para una pregunta suelta; se queda. Añade `handoff.update` = `auto` (por defecto), `siempre` o `nunca`. Con `auto`, la segunda llamada solo se hace si la tarea fue en modo escritura o si `git diff --stat` cambió durante la tarea.
- `ide handoff update [id]` la fuerza, usando la conversación como material. Es el «cerrar tarea».
- El modelo puede responder `SIN_CAMBIOS`: entonces no hay diff ni pregunta.
- Si la propuesta quita líneas de `## Trampas` o `## Decisiones`, el diff avisa antes de `[s/N]`: «borra N líneas de Trampas/Decisiones».
- `handoff.effort` va aparte. Si está vacío, la actualización no lleva el flag de esfuerzo. Hoy hereda el de la tarea (línea 383), y un modelo barato sin razonamiento puede fallar con él.
- Tests:
  - Un `ask` de solo lectura sin cambios llama al agente 1 vez.
  - Uno con escritura y cambios, 2 veces.
  - Con `SIN_CAMBIOS`, el handoff no cambia y no se pregunta nada.
  - Una propuesta que quita una línea de Trampas da el aviso.
  - Con `handoff.model` puesto y `--effort high` en la tarea, la actualización no lleva el flag de esfuerzo.

**8. La conversación solo se limita por turnos.** Seis respuestas largas pueden meter más de 60 KB en cada prompt.
- `chat.maxBytes`, por defecto 12000. Si se pasa, recorta primero las respuestas más viejas a su primer y último kB, con `[… recortado …]` en medio. Si aún se pasa, quita turnos viejos.
- La última pregunta va siempre entera.
- Test: tres respuestas de 15 KB dejan el bloque de conversación por debajo de `chat.maxBytes`, con la última pregunta intacta.

**9. `global.md` por defecto.** Si no existe al registrar el primer repo, créalo con estas 4 reglas y nada más. Si existe, no lo toques nunca.
```
1. Antes de escribir código, di qué das por supuesto. Si algo es ambiguo, pregunta.
2. El mínimo código que resuelve lo pedido. Sin abstracciones por si acaso.
3. Toca solo lo pedido. No limpies ni refactorices el código de al lado.
4. Antes de editar, di qué test o comando demostrará que funciona, y no digas «hecho» hasta que pase.
```
Test: se crea si falta y no cambia si ya existe.

**Orden de los prompts.** Ya está bien: lo estable va primero y lo que cambia va al final. No metas nada variable al principio, como fechas o ids de ejecución, porque rompe la caché del proveedor.

**No hagas** (descartado con datos el 23-11):
- `-XX:+UseCompactObjectHeaders`. Medido con el benchmark de 3.000 clases (3 pasadas con y 3 sin el flag): el heap se queda en 9 MB y la RAM del proceso en unos 133 MB. Además, si el `java` del PATH es el 21, la JVM no arranca.
- Cambiar `JvmLock` a `FileChannel.tryLock`. En Windows ese bloqueo es obligatorio: los demás procesos no podrían leer quién tiene el candado. El actual ya recupera PID muertos y está probado.
- Reescribir `DefinitionResolver` o leer los `.class`. Acierta los 27 casos y es rápido. Si en el uso real falla, la salida es caer a `usages`, no añadir heurísticas.
- Una wiki de varias páginas en vez del handoff, un consejo de 3 modelos o bucles autónomos de optimización. Están fuera de alcance.

Terminado cuando `java tests/RunTests.java` y `java tests/NavTests.java` pasan enteros. Informe con el mismo formato. **Para al terminar.**

---

## Entrega 4 — Núcleo de navegación Java (en paralelo, en su worktree)

Esta entrega se hace a la vez que la 2.1, por otra sesión. Para no pisarse:

- **Trabaja solo en el worktree** `~/Proyectos/IdeFalso-wt/e4-nav`, en la rama `e4-nav`. Si no existe, créalo desde `main` con `git worktree add`. El contrato se lee en `~/Proyectos/IdeFalso/CONTRATO.md`, porque el worktree no lo tiene.
- **No toques ningún fichero que ya exista,** en especial `Ide.java` y `tests/RunTests.java`. Todo lo tuyo es nuevo: `src/ide/nav/`, `tests/NavTests.java` y `tests/fixtures/nav-repo/`. Lo único que puedes tocar es `.gitignore`, si hace falta.
- **No conectes nada al CLI ni a la ventana.** Eso se hace en la entrega 3.
- Commit en la rama `e4-nav`. No la fusiones con `main`.

Qué construir (paquete `ide.nav`):

- **Índice por repo.** Recorre los `.java` (sin `target/`, `build/` ni `.git/`) y los analiza con el parser de javac en modo solo-parse (`JavacTask.parse()`, sin classpath). Guarda solo los símbolos, nunca los árboles: tipos (clase, interfaz, enum, record, anotación) con su nombre completo y línea; métodos con nombre, parámetros tal como están escritos, tipo de retorno y líneas de inicio y fin; campos; y las anotaciones de tipos y métodos.
- **Incremental.** Por fichero guarda la ruta, la fecha de modificación y el tamaño. Al actualizar, vuelve a analizar solo los que cambiaron y quita los borrados.
- **Nivel de Java del repo.** Usa el que diga la configuración del repo y, si no hay, 21.
- **Tolera errores.** Un fichero con errores de sintaxis se indexa lo que se pueda y nunca rompe el índice.
- **Consultas:**
  - `outline(fichero)`: tipos y métodos con sus líneas.
  - `findType(nombre)` y `findMethod(nombre)`: por nombre simple o completo, y por prefijo.
  - `definitionAt(fichero, línea, columna)`: candidatos ordenados. Para un tipo: imports, mismo paquete, `java.lang`. Para un método llamado como `x.foo(…)`: misma clase, después los tipos importados, después el mismo paquete y al final el resto. Si hay sobrecargas, desempata por número de argumentos.
  - `usages(nombre)`: búsqueda de la palabra exacta en los `.java`, con fichero, línea y fragmento.

Tests en `tests/NavTests.java`, con su propio `main` y sin librerías, sobre `tests/fixtures/nav-repo/`. El fixture tiene casos difíciles: sobrecargas, el mismo método en dos clases, clases internas, records, enums, genéricos, anotaciones de Spring escritas a mano (sin la dependencia), métodos `default` de interfaz, lambdas y un fichero con un error de sintaxis.

1. `outline` de cada fichero del fixture coincide con lo esperado.
2. Una tabla fija de al menos 20 casos de `definitionAt` (fichero, línea y columna → fichero:línea esperado). El primer candidato acierta en todos.
3. Tocar un fichero vuelve a analizar solo ese. Borrar uno lo quita del índice.
4. El fichero con error no rompe nada y sus métodos válidos aparecen.
5. `usages` encuentra la palabra exacta, pero no la encuentra dentro de otra palabra.

Medida obligatoria: genera un repo sintético de 3.000 clases dentro de `.test-home/`. Mide el tiempo del primer índice, el tiempo de reindexar tras tocar 1 fichero y la RAM máxima del proceso con `-Xmx96m`.

Informe con el mismo formato que las demás entregas. **Para al terminar.**

---

## Maquetas de la ventana (en paralelo; solo HTML)

Son 3 maquetas para que el usuario elija la disposición de la ventana de la entrega 3. Escribe **solo** en `docs/maquetas/`, porque otras sesiones están trabajando en `src/` y `tests/`. Las capturas van en `~/Proyectos/IdeFalso-scratch/maquetas/`, no en `/tmp`.

Lo que enseña la ventana (el alcance de la entrega 3, nada más):

- Pestañas de repos, cada una con su JDK como etiqueta.
- Árbol de ficheros y búsqueda.
- Visor con números de línea y edición simple, con el aviso «el fichero cambió en disco».
- Esquema de la clase e ir a método.
- Panel del agente: la conversación, los tres niveles de instrucciones visibles (global, repo y handoff) y una tarjeta para aprobar el cambio del handoff (un diff pequeño, con «Aplicar» y «Descartar»).
- Botones de tareas (build, test, run) y el estado del guardián: build en curso con su PID, tu build en cola, servicios levantados con su puerto y aviso de puerto ocupado con otro propuesto.
- Barra de estado con la RAM libre y las JVM activas.

Las 3 variantes enseñan lo mismo, con distinta disposición:

| Variante | Disposición |
|---|---|
| A, clásica | Árbol a la izquierda, editor con esquema en el centro, agente a la derecha y tareas abajo. El estilo visual sale de `maqueta_cockpit.html`: lee solo sus primeras 150 líneas |
| B, agente primero | La conversación en el centro. El código se abre a la derecha cuando se cita un fichero:línea. A la izquierda, los repos y las tareas |
| C, teclado primero | Solo el editor y una barra fina arriba. Todo lo demás con atajos: paleta Ctrl+K, agente Ctrl+J, tareas Ctrl+T. Con `?palette=1`, la paleta sale abierta |

Reglas de diseño:

- Aspecto limpio de herramienta de desarrollo. Rejilla de 8 px, bordes de 1 px y un solo color de acento.
- Sin degradados, sin sombras grandes, sin pixel art y sin emojis.
- Modo claro y oscuro, con contraste WCAG AA. `?theme=dark` fuerza el oscuro.
- Fuentes del sistema. Para el código, `"Cascadia Mono", Consolas, ui-monospace, monospace`.
- Un HTML autocontenido por variante, sin librerías ni CDN. Unas 450 líneas como máximo.
- Contenido realista: un servicio Spring, `OrderService.java`.
- Tiene que funcionar: cambiar de repo, abrir un fichero desde el árbol, resaltar el método al pulsarlo en el esquema, cambiar el tema, «Aplicar» y «Descartar», y abrir y cerrar los paneles.

Terminado cuando hay 7 capturas a 1440x900 (cada variante en claro y en oscuro, más C con la paleta abierta) y has revisado cada una: nada cortado, nada solapado, ningún desborde y ningún error de JS.

Informe (máximo 20 líneas): rutas de los HTML y de las capturas, y qué has corregido tras mirarlas. **Para al terminar.**

---

## Entrega 3a — Servidor y API de la ventana (sin interfaz)

La ventana se parte en dos. La 3a es el servidor y su API, que no dependen de la maqueta. La 3b es la interfaz, que se hace cuando el usuario elija maqueta. Trabaja en `main`. TDD.

**Quién ya lo hizo:**

| Pieza | Referencia | Veredicto |
|---|---|---|
| Servidor HTTP | `com.sun.net.httpserver`, ya en el JDK | Usar |
| Token y comprobaciones de Host y Origin | Jupyter: token en la URL la primera vez, cookie después; rechaza Host y Origin ajenos | Adaptar |
| Salida en directo | Leer `stdout.log` desde un desplazamiento (ya existe desde la 2.2) | Usar; sin WebSocket ni SSE |

**Primero, las dos trampas que dejó la 2.2:**
1. `ExternalProcess.run` con `timeoutMs <= 0` espera 1 ms y mata el proceso. Hoy nadie lo llama así, pero el servidor lanzará procesos largos. Que lance `IllegalArgumentException`. Test.
2. La caché de `ProcessInspector` (`DEFAULT`, un `HashMap`) no aguanta varios hilos, y el servidor los tiene. Test: 8 hilos y 1.000 llamadas sin excepción.

**Servidor (`ide serve`):**
- Escucha solo en `127.0.0.1` con un puerto aleatorio. Imprime la URL con el token, que son 32 bytes aleatorios. Si lleva `--open`, la abre en el navegador.
- Token en la URL la primera vez. Después, cookie `HttpOnly` y `SameSite=Strict`.
- Rechaza un `Host` que no sea `127.0.0.1:<puerto>` o `localhost:<puerto>`. Rechaza un `Origin` ajeno en todo lo que no sea GET.
- Rutas confinadas a la raíz del repo, después de resolver los enlaces simbólicos: nada de `..`, rutas absolutas ni enlaces que salgan del repo.
- Peticiones con parámetros en la URL y el cuerpo en texto plano. Respuestas en JSON escrito a mano, con una función de escape probada. Sin librerías y sin parser de JSON.
- Al arrancar, deja la tabla de rutas en `docs/api.md`: ruta, parámetros, respuesta y errores. La 3b se construye sobre ella.

**Lo que ofrece la API** (los nombres de las rutas los eliges tú):
- **Repos:** la lista, con id, ruta, JDK y rama.
- **Ficheros:**
  - árbol por carpeta (sin `target/`, `build/` ni `.git/`);
  - leer un fichero con su contenido, `mtime`, codificación y fin de línea;
  - guardar con el `mtime` esperado: si cambió, 409. Respeta CRLF/LF y la codificación;
  - buscar por nombre de fichero y por texto.
- **Navegación:** esquema, ir a la definición, buscar tipo o método y usos, con el índice de la entrega 4 (uno por repo, actualizado al pedirlo).
- **Agente:**
  - lanzar un `ask` (tarea, modo escritura sí o no, modelo y esfuerzo), que devuelve un id de ejecución;
  - leer su salida desde un desplazamiento;
  - leer la conversación y los tres niveles de instrucciones;
  - `chat new`.

  Un solo `ask` a la vez por repo: el segundo, 409.
- **Aprobación del handoff sin consola.** En el CLI se aprueba con `[s/N]` por teclado. En el servidor, la propuesta validada queda pendiente con su diff (una por repo; una nueva sustituye a la anterior y lo dice). Se aplica o se descarta con su ruta. Aplicar usa la misma validación que el CLI.
- **Tareas y guardián:**
  - la lista de tareas del repo;
  - lanzar una tarea con argumentos, con el mismo `TaskRunner` y el mismo candado que el CLI: si hay un build, queda en cola y lo dice;
  - leer su salida desde un desplazamiento;
  - parar;
  - estado del guardián: quién tiene el candado, la cola, los servicios con su puerto y los procesos java ajenos;
  - comprobar un puerto y proponer otro libre.
- **Estado:** RAM libre y JVM activas.

**Memoria.** Arranca con `-XX:+UseSerialGC -Xmx48m -XX:TieredStopAtLevel=1 -XX:ReservedCodeCacheSize=16m`, el punto de partida medido el 23-11.

**Tests HTTP** (contra el servidor de verdad, en un puerto aleatorio, con `FakeAgent` y `FakeTask`):
1. 401 sin token y con un token falso.
2. 403 con un `Host` falso. 403 con un `Origin` ajeno en un POST.
3. 403 con `..`, con una ruta absoluta y con un enlace simbólico que sale del repo.
4. 409 al guardar sobre un fichero cambiado en disco.
5. Guardar una línea de un fichero CRLF en ISO-8859-1 cambia solo esa línea: `git diff --stat` da 1 línea.
6. No responde por otra IP de la máquina; solo por `127.0.0.1`.
7. Un `ask` completo: lanzar, leer la salida por partes, propuesta pendiente, aplicar y comprobar el handoff. Otro igual, pero descartando: el handoff no cambia.
8. Dos `ask` a la vez en el mismo repo: el segundo, 409.
9. Dos builds a la vez: el segundo queda en cola y arranca al acabar el primero.
10. Navegación sobre `tests/fixtures/nav-repo/`: 3 casos de definición y 1 de usos dan lo esperado.

**Medida:** RSS del servidor con 3 repos registrados, el índice del repo sintético de 3.000 clases y 200 peticiones variadas. Tiene que quedar por debajo de 150 MB.

Terminado cuando `java tests/RunTests.java` y `java tests/NavTests.java` pasan enteros, `docs/api.md` existe y la medida está hecha. Informe con el mismo formato. **Para al terminar.**

---

## Entrega 3b — Interfaz de la ventana

Tiene dos fases. **La fase 1 se puede hacer ya, a la vez que la 3a,** porque solo toca `docs/maquetas/`. La fase 2 empieza cuando la 3a esté hecha y el usuario haya aprobado la maqueta v2.

**Quién ya lo hizo:**

| Pieza | Referencia | Veredicto |
|---|---|---|
| Editor de código en el navegador | CodeMirror, Monaco | Descartado: la interfaz va sin librerías (Restricciones). Editor propio: lectura con resaltado y edición en `<textarea>` |
| Disposición | VS Code (barra lateral, editor, panel y barra de estado) | Adaptar: el usuario viene de VS Code |

### Fase 1 — Maqueta B v2 (solo `docs/maquetas/`)

- Rehaz la variante B en `docs/maquetas/variante-b2.html` siguiendo `docs/maquetas/revision-b.md`: hallazgos, disposición y criterios de aceptación.
- No toques las otras maquetas.
- Siguen valiendo las reglas de diseño de la sección «Maquetas de la ventana» y los 4 ajustes de la fila «Maquetas» del Estado.
- Capturas en `~/Proyectos/IdeFalso-scratch/maquetas/b2/`, cada una en claro y en oscuro:
  - a 1366×768, 1440×900 y 1920×1080;
  - con la paleta abierta;
  - con la tarjeta de aprobación del handoff.
- Revisa cada captura contra los criterios de `revision-b.md`.
- Informe de 20 líneas como máximo: rutas y qué criterios has comprobado. **Para y espera a que el usuario apruebe la maqueta.**

### Fase 2 — La interfaz real

**Primero, tres arreglos de la 3a:**
1. `ide serve` no escribe nada en la carpeta desde la que se lanza. Quita la escritura de `docs/api.md` al arrancar: `docs/api.md` es un fichero del proyecto. Un test comprueba que lista todas las rutas del servidor. Otro test arranca `serve` desde una copia de un repo y comprueba que `git status` sigue limpio.
2. **Cancelar un `ask` en curso:** una ruta que mata el árbol de procesos y un botón «Cancelar» mientras corre. El usuario se queja de que Copilot a veces se cuelga.
3. **«Cerrar tarea» desde la ventana:** una ruta que lanza `handoff update` sobre la conversación. Con `handoff.update=auto`, las preguntas de solo lectura no actualizan la memoria. La propuesta llega a la misma tarjeta de aprobación.

- **Ficheros:** HTML, CSS y JS propios en `src/ide/web/`, servidos por el servidor de la 3a, con la misma cookie. Sin librerías y sin CDN. Se parte del HTML y el CSS de la maqueta aprobada; el JS habla con la API de `docs/api.md`.
- **Editor:**
  - Lectura con números de línea y un resaltado propio de Java: palabras clave, cadenas, comentarios y anotaciones.
  - Edición en `<textarea>` sin color. `Ctrl+S` guarda con el `mtime`.
  - Si el servidor responde 409, avisa «el fichero cambió en disco» con «Recargar» y «Guardar encima» (este pide confirmación).
  - En ficheros de más de 3.000 líneas, lectura sin resaltado.
- **Navegación:**
  - Un `fichero:línea` en la conversación abre el código en esa línea.
  - `F12` o `Ctrl`+clic en un identificador va a la definición; `Shift+F12`, a los usos.
  - Esquema de la clase con ir al método.
- **Sesión por repo** (ficheros abiertos y cursor) en `localStorage`, con el id del repo como clave.
- **Agente:**
  - Conversación, salida en directo (leyendo por desplazamiento cada 500 ms mientras corre) y los tres niveles de instrucciones.
  - Tarjeta de aprobación del handoff con su diff.
  - Si el `ask` ya está ocupado (409), lo dice.
- **Tareas y guardián:**
  - Botones de las tareas del repo, con campo de argumentos.
  - Estado de la cola y servicios con su puerto.
  - Si el puerto está ocupado, un botón con el puerto propuesto.
  - Barra de estado con RAM y JVM, refrescada cada 5 s.
- **Paleta Ctrl+K** y atajos, como diga la maqueta aprobada.

**Tests:**
- La lógica de JS que no pinta va en funciones puras con tests `node --test` en `tests/web/`: el resaltado, encontrar `fichero:línea` en un texto, montar el diff de la tarjeta y la sesión.
- `RunTests` los lanza si hay `node` y, si no, lo dice sin fallar.

**Prueba en el navegador:**
- Arranca `ide serve` sobre `.test-home/` con 3 repos de prueba y `FakeAgent`.
- Haz capturas a 1366×768 y 1440×900 de estos estados:
  - la conversación con una respuesta que cita `fichero:línea`;
  - el código abierto en esa línea;
  - la tarjeta de aprobación;
  - un build en cola;
  - un puerto ocupado con el propuesto;
  - la paleta.

  Míralas y compáralas con la maqueta aprobada.

**`prueba-vdi.ps1`:** un único script para la VDI Windows.
- Registra un repo real que se le pasa.
- Lanza dos builds a la vez y comprueba la cola.
- Arranca el servidor y repite los tests HTTP.
- Hace un `ask` con Copilot. Será la primera prueba real con Copilot.
- Mide la RAM de cada proceso.
- Deja un informe en texto para traerlo. El informe pide anotar a mano la memoria de la pestaña, desde el administrador de tareas del navegador (`Shift+Esc`).

Terminado cuando:
- los tests pasan enteros;
- las capturas están revisadas;
- el servidor sigue por debajo de 150 MB usando la interfaz.

Informe con el mismo formato. **Para al terminar.**

---

## Entrega 3.1 — Lista para la VDI

Son pocos cambios, pero sin ellos la primera prueba en la VDI falla antes de empezar. Trabaja en `main`. TDD.

1. **Los `.ps1` solo en ASCII.**
   - `prueba-vdi.ps1` está en UTF-8 sin BOM, y la línea 125 lleva una raya «—». Windows PowerShell 5.1 lee esos ficheros como ANSI: la raya se convierte en `â€”`, y su último byte es una comilla tipográfica que PowerShell toma por el cierre de la cadena. El script entero no se analiza y no arranca.
   - Quita todo carácter que no sea ASCII de los `.ps1`, comentarios incluidos.
   - Test: ningún `*.ps1` del proyecto tiene bytes por encima de 0x7F.
2. **Java 25 explícito.**
   - `ide.ps1` e `ide.sh` usan el `java` del PATH, y en la VDI puede ser el 8 o el 11.
   - Si existe `IDEFALSO_JAVA_HOME`, usa su `bin/java`; si no, el del PATH.
   - Antes de compilar, comprueba que la versión es 25 o mayor. Si no lo es, sale con el mensaje «IdeFalso necesita Java 25. Está usando <ruta> (versión N). Define IDEFALSO_JAVA_HOME con la carpeta del JDK 25.» y un código distinto de 0.
   - `prueba-vdi.ps1` acepta `-IdeJavaHome` y escribe al principio del informe qué `java` ha usado y su versión.
   - Test con un `java` falso que dice ser el 11: sale el mensaje y el código distinto de 0. Con `ide.sh` y, si hay `pwsh`, también con `ide.ps1`.
3. **La paleta no repite símbolos.** Los símbolos del fichero abierto salen una sola vez, no como resultado local y otra vez como global. Test en `tests/web/`.
4. **Cabecera de `prueba-vdi.ps1`.** Un comentario al principio dice:
   - cómo se lanza: `powershell -NoProfile -ExecutionPolicy Bypass -File prueba-vdi.ps1 -RepoPath C:\ruta\al\repo [-IdeJavaHome C:\ruta\jdk-25]`;
   - qué toca:
     - ejecuta la tarea `build` sobre el repo real, que escribe en `target/`;
     - registra el repo en una carpeta propia, sin tocar `~/.idefalso`;
     - hace un `ask` de solo lectura, que gasta 1 petición de Copilot;
     - solo mata procesos que ha lanzado él.

Terminado cuando `java tests/RunTests.java` y `java tests/NavTests.java` pasan enteros. Informe con el mismo formato. **Para al terminar.**

---

## Entrega 3.2 — Lo que aprendimos de Gary (antes de la VDI)

**Quién ya lo hizo.** Gary es un proyecto anterior del usuario, en Python, que no llegó a la máquina de trabajo. Su código más reciente está en `~/Proyectos/gary-wt/INT/`. Veredicto: **adaptar**. Lee las líneas citadas y porta la idea a Java o a PowerShell. No copies código Python, ni añadas Python como dependencia. Los inventarios están en `~/Proyectos/IdeFalso-scratch/gary-rescate/`. Trabaja en `main`. TDD.

1. **Copilot más cerrado por defecto** (ver `gary/copilot.py:25-45` y `:173-176`).
   - `agent.args.base`: `-s --no-ask-user --no-auto-update`.
     - `--no-ask-user` impide que el modelo haga una pregunta que nadie contesta: en Gary, una pregunta así dejó una tarea parada 4,5 h.
     - `--no-auto-update` impide que Copilot cambie de versión a mitad de una sesión.
   - `agent.args.readonly`: añade `--deny-tool=url --disable-builtin-mcps` a lo que ya hay.
   - En el entorno del proceso de Copilot:
     - quita `COPILOT_ALLOW_ALL`, `COPILOT_SKILLS_DIRS` y `COPILOT_CUSTOM_INSTRUCTIONS_DIRS`;
     - fuerza `COPILOT_AUTO_UPDATE=false`.
   - Todo sigue configurable en `config.properties`, como ahora: si la versión de la VDI no conoce un flag, el usuario lo quita sin recompilar.
   - Test con `FakeAgent`: los flags llegan y esas variables no llegan aunque estén en el entorno del padre. Amplía `FakeAgent` para volcar su entorno si hace falta.
2. **Mensaje claro cuando falla el entorno de Copilot** (ver `gary/engine/infra.py:12-45`).
   - Cuando Copilot sale con código distinto de 0 o por timeout, clasifica su salida con una tabla de patrones. Es una tabla de datos (patrón → familia) y gana la primera que casa:
     - cuota agotada: `monthly quota|payment required|out of credits|credits? (exhausted|limit)` y `quota_exceeded|"?statusCode"?:\s*402\b`;
     - red: `ENOTFOUND|ECONNRESET|ETIMEDOUT|getaddrinfo|\bproxy\b`;
     - autenticación: `not authenticated|please log ?in|token (has )?expired|\b401\b`;
     - límite de ritmo: `rate limit|\b429\b|quota`;
     - modelo: `model .* (is )?(not found|not available|unsupported)`.
   - Con código 0 no se clasifica: lo que escribió es la respuesta.
   - El chat y la CLI dicen «Copilot: <familia>» y la primera línea que casó. Si no casa nada, se muestra el error tal cual, como ahora.
   - Un test por familia con texto real: el de cuota está en `tests/test_engine_infra.py:25-86` de Gary; el de modelo es `Error: Model "claude-haiku-5.5" from --model flag is not available.`, de `gary-scratch/copilot-real/err1.txt`.
3. **`prueba-vdi.ps1` mide lo que Gary nunca llegó a medir.** Gary no tiene ni un dato de la máquina de trabajo. Todo es de solo lectura.
   - **Flags.** Anota `copilot --version`. Por cada flag de los `agent.args.*` por defecto, comprueba que sale en `copilot --help`; si falta, escribe «FALTA <flag>: quítalo de agent.args.* en config.properties».
   - **Plan de Copilot.** Una llamada mínima: `copilot -p "Responde solo ok" --model auto --output-format json --no-ask-user --deny-tool=write --deny-tool=shell`. De su JSONL (una línea por evento, con `ConvertFrom-Json` por línea), anota:
     - de `session.auto_mode_resolved`: `availableModels` y `chosenModel`;
     - de `session.usage_checkpoint`: `totalNanoAiu` (créditos = /1e9);
     - de `result`: `usage.premiumRequests`.
     Si un evento no sale, escribe «no sale». Gasta 1 petición más que la 3.1: dilo en la cabecera. Ver `gary/copilot.py:186-215` y `gary-scratch/copilot-real/HALLAZGOS.md`.
   - **Sistema.**
     - Rutas largas: `LongPathsEnabled` en `HKLM:\SYSTEM\CurrentControlSet\Control\FileSystem`.
     - Git: `git config --get core.longpaths` y `core.autocrlf`.
     - Directivas de Copilot: los **nombres** de los valores (sin los valores) bajo `HKLM:\SOFTWARE\Policies\GitHubCopilot` y `HKCU:\SOFTWARE\Policies\GitHubCopilot`, o «no hay».
     Ver `gary/doctor/checks.py:236-278` y `:375-444`.
   - **Maven y OpenRewrite.** Dice si Maven puede descargar OpenRewrite desde la red de la empresa: de eso depende la entrega H3.
     - Corre en una carpeta vacía de la temporal, sin `pom.xml`, para no ejecutar código de ningún repo.
     - Lanza `mvn -B -U dependency:get -Dartifact=<coordenada>`, con timeout, para `org.openrewrite.maven:rewrite-maven-plugin:6.46.1` y `org.openrewrite.recipe:rewrite-migrate-java:3.42.1`.
     - Clasifica cada resultado:
       - **ok**;
       - **certificado** (`PKIX path building failed|unable to find valid certification path|SSLHandshakeException`): el informe dice «Maven no confía en el certificado de la red de la empresa. No es un fallo de IdeFalso.»;
       - **proxy** (`(?<![\w.])407(?![\w.])|Proxy Authentication Required`);
       - **sin red** (`UnknownHostException|connect timed out|Connection timed out|Network is unreachable|No route to host|Connection refused`);
       - **no está**.
     - La misma clasificación se aplica al log del build si falla.
     - La cabecera avisa de que descarga esos 2 artefactos en `~/.m2`.
     - Ver `gary/doctor/maven.py:24-60` y `:93-125`, y `gary/factory/recipe.py:28-29`.
   - **Informe que se puede pegar.** Antes de escribirlo, tapa:
     - `$env:USERNAME`, `$env:COMPUTERNAME` y `$env:USERDOMAIN`;
     - los correos;
     - `C:\Users\<usuario>` → `%USERPROFILE%`.
     Ver `gary/doctor/redact.py:28-48` y `:64-78`. Test con `pwsh` si existe: un texto trampa sale sin ninguno de esos datos.

Terminado cuando `java tests/RunTests.java` y `java tests/NavTests.java` pasan enteros y los `.ps1` siguen siendo ASCII (test de la 3.1). Informe con el mismo formato. **Para al terminar.**

---

## Entrega 3.3 — Rutas con espacios en `prueba-vdi.ps1`

`Start-Process -ArgumentList` junta los argumentos con espacios y **no pone comillas**, ni en PowerShell 5.1 ni en 7. Si la carpeta de IdeFalso, la del repo o la de Maven tienen un espacio, el proceso hijo recibe los argumentos partidos y la prueba falla. Pasa con rutas como:
- `C:\Program Files\...`, que es donde suele estar Maven;
- `C:\Users\Nombre Apellido`;
- `OneDrive - Empresa`.

Lo reproduje el 24-11 con `pwsh`: sin comillas, `pwsh -File "<carpeta con espacios>\x.ps1"` sale con 64 sin ejecutar nada; con comillas, funciona. Trabaja en `main`. TDD.

1. **Una función que arma la línea de argumentos** con las reglas de Windows (`CommandLineToArgvW`):
   - un argumento vacío, o que lleve espacio, tabulador o comilla, va entre comillas;
   - una comilla interna se escribe `\"`;
   - las barras invertidas que van justo antes de una comilla, o al final de un argumento entre comillas, se duplican.

   Úsala en **todas** las llamadas a `Start-Process` del script y pasa a `-ArgumentList` una sola cadena.
2. **`mvn.cmd` con `cmd.exe`:** `cmd.exe /d /s /c "<línea entera>"`, donde la línea es la ruta de `mvn.cmd` entre comillas seguida de los argumentos. Con `/s`, cmd solo quita las comillas de fuera.
3. **Tests.**
   - Test unitario de la función, con `pwsh`, con estos casos: vacío, `a b`, `a"b`, `C:\Program Files\x\` y `C:\sin\espacios`.
   - Test de punta a punta, con `pwsh`:
     - copia lo necesario de IdeFalso a una carpeta con espacios en el nombre;
     - pon un `mvn` falso al principio del PATH, en otra carpeta con espacios, que imprima `BUILD SUCCESS` y salga con 0;
     - corre `prueba-vdi.ps1 -SkipCopilot` sobre un repo de prueba cuya ruta también tenga espacios;
     - tiene que llegar al final, sin ningún «FALLO» en el informe, y la línea de OpenRewrite tiene que decir `ok` en los dos artefactos.
   - La rama de `cmd.exe` no se puede probar en Linux: dilo en el informe.
4. **`.gitignore`:** añade `.playwright-mcp/`.

Terminado cuando `java tests/RunTests.java` y `java tests/NavTests.java` pasan enteros y los `.ps1` siguen en ASCII. Informe con el mismo formato. **Para al terminar.**

---

## Revisión R1 — Calidad, arquitectura y Java moderno

**Objetivo.** Afilar IdeFalso:
- menos código y más claro;
- arranque y RAM mejores;
- concurrencia más segura;
- prácticas de Java 25 donde de verdad simplifiquen.

No es una reescritura. Ninguna propuesta entra sin una medida antes y después, sin tests en verde y sin la aprobación del usuario.

**Cuándo.** Empieza cuando la 3.3 esté en `main`. Revisa siempre el mismo commit: apúntalo en el resumen.

### Reglas que no cambian
- **JDK y nada más:** ni Reactor, ni RxJava, ni Netty, ni Jackson, ni ninguna librería.
- **Nada de funciones en preview** (`--enable-preview`). Por ejemplo, Structured Concurrency sigue en preview en el JDK 25 y no se usa.
- **Topes de memoria intactos:** servidor con `-Xmx48m`, CLI con `-Xmx96m` y `-XX:+UseSerialGC`. La VDI tiene poca RAM.
- **Código sencillo:**
  - sin copias, sin código muerto;
  - sin interfaces de un solo uso;
  - sin clases Helpers ni Utils;
  - una responsabilidad por clase.
  Una propuesta que añade capas sin quitar complejidad se descarta.
- **Hechos, no opiniones:** cada hallazgo cita `fichero:línea` y trae su evidencia (una línea de código, un test que falla o una medida). Antes de apuntarlo, el revisor intenta refutarlo leyendo el código. Lo que ya prueba un test no se repite.
- **Quién ya lo hizo:** cada propuesta de arquitectura dice quién ya la resolvió (dentro del repo, en Gary o fuera) y si se adopta, se adapta o se construye.

### Fase 0 — Medir la base (antes de revisar)
Crea `tests/Bench.java`, un fichero que se lanza con `java tests/Bench.java`. Mide y escribe en `docs/revision/base.md`:
1. Arranque de la CLI: `ide repo list`, mediana de 10 ejecuciones en caliente.
2. Arranque del servidor: tiempo hasta la línea con la URL.
3. RSS del servidor:
   - en reposo, a los 30 s;
   - tras una sesión con guion: abrir 5 ficheros, 3 preguntas con `FakeAgent`, 2 tareas y 5 búsquedas en la paleta.
4. Peticiones HTTP por minuto con la ventana abierta y quieta.
5. Indexación de navegación en el repo de prueba de `NavTests`.
6. Duración de `RunTests` y de `NavTests`.
7. Tamaño:
   - las 10 clases más largas;
   - los métodos de más de 60 líneas;
   - las dependencias entre paquetes, con sus ciclos.

Ya medido, no lo repitas: las cabeceras compactas (`-XX:+UseCompactObjectHeaders`) no bajaron la RSS (unos 133 MB con y sin ellas).

### Fase 1 — Revisión en paralelo (solo lectura)
Seis revisores, uno por carril. Cada uno lee su lista de ficheros y solo escribe `docs/revision/<carril>.md`.

| Carril | Ficheros | Qué mira |
|---|---|---|
| A · Arquitectura | `src/ide/**` | Responsabilidades y paquetes; ciclos; las clases grandes (`DefinitionResolver` 1.155 líneas, `IdeServer` 1.144, `Ide` 725, `AgentSessionManager` 582); dónde se puede partir por responsabilidad sin añadir capas |
| B · Concurrencia y procesos | `ExternalProcess`, `ProcessTree`, `ProcessInspector`, `TaskRunner`, `JvmLock`, `TaskRegistry` y `server/*SessionManager` | Carreras, `synchronized` (hay 10), hilos que no terminan, procesos huérfanos, timeouts, recursos sin cerrar, ficheros sin escritura atómica. Aparte, la pregunta reactiva |
| C · Servidor y ventana | `server/*` y `web/*` | Rutas, validación, JSON escrito a mano, seguridad (Host, Origin, cookie, CSP y rutas), sondeo frente a empuje, estructura de `app.js` (1.529 líneas en un fichero) y `innerHTML` |
| D · Java moderno | Todo `src/ide` | Solo donde quite código o errores: estados en texto (`"PENDING"`, `"REJECTED"`…) frente a `enum` o `sealed` con `switch` exhaustivo, records, pattern matching, `ScopedValue`, gatherers y text blocks |
| E · Rendimiento | Lo que diga la fase 0 | Arranque con la caché AOT del JDK 25 (`-XX:AOTCacheOutput`, JEP 514 y 515), cómo regenerarla cuando cambian las clases, RAM del índice de navegación y del servidor, y lecturas de ficheros enteros |
| F · Tests y Windows | `tests/**`, `ide.ps1`, `ide.sh`, `prueba-vdi.ps1` y `CommandLine` | Estructura de `RunTests` (3.015 líneas en un fichero), velocidad, tests frágiles (`sleep`, puertos fijos, orden), huecos de cobertura en lo crítico, comillas y codificación en Windows |

**La pregunta reactiva (carriles B y C).** Responde con datos, no con preferencias:
- ¿Hay algún punto donde un flujo de eventos sea mejor que los hilos virtuales con código bloqueante, que es lo que hay ahora?
- Candidato concreto: sustituir el sondeo de la ventana por **Server-Sent Events** (`EventSource` en el navegador y respuesta en streaming con `com.sun.net.httpserver`) para la salida en vivo, el estado y el guardián.
- Compáralo con el sondeo actual en tres cosas:
  - peticiones por minuto;
  - latencia hasta que se ve una línea nueva;
  - líneas de código que se ganan o se pierden.
- Comprueba que funciona con la cookie de sesión, al reconectar y al cerrar la pestaña, sin dejar hilos colgados.
- Si propones `java.util.concurrent.Flow` u otro modelo reactivo, enseña el mismo caso escrito de las dos maneras y mide.

**Formato de cada carril.** Una tabla con una fila por hallazgo, en una sola línea:

`Id | Gravedad (bloqueante, alta, media o baja) | Dónde (fichero:línea) | Qué pasa | Evidencia | Propuesta | Ganancia esperada y cómo se mide | Coste (líneas tocadas) | Riesgo`

Al final, como mucho 5 líneas de «Lo que está bien y no hay que tocar».

### Fase 2 — Resumen y parada
Un consolidador escribe `docs/revision/RESUMEN.md`:
- las 10 propuestas que más valen, por ganancia, coste y riesgo, cada una con su Id de carril;
- los choques entre carriles y cómo se resuelven;
- para cada propuesta de arquitectura, la línea de «Quién ya lo hizo»;
- lo descartado, con su motivo en una línea.

**Para aquí.** El usuario y Claude eligen qué se hace. No cambies código en las fases 0, 1 y 2. La única excepción es `tests/Bench.java`.

### Fase 3 — Solo lo elegido
- Cada propuesta elegida va en su propio worktree, en `~/Proyectos/IdeFalso-wt/<id>`, y con TDD: si falta cobertura, primero un test que fije el comportamiento de hoy.
- Se cierra con:
  - `java tests/Bench.java` antes y después, con los números en `docs/revision/<id>-medida.md`;
  - `RunTests`, `NavTests` y `node --test` enteros.
- Lo que no mejora la medida se descarta y se apunta.
- Se fusiona de una en una, y cada fusión deja `main` en verde.

**Terminado cuando:**
- fases 0 a 2: están `base.md`, los 6 carriles y `RESUMEN.md`;
- fase 3: cada propuesta elegida tiene su medida y su informe.

Un informe por fase, con el mismo formato de siempre. **Para al terminar cada fase.**

### Fase 3 — Lote R1-a (propuesto por Claude el 24-11)

**De dónde sale.** Del `RESUMEN.md` de la R1, revisado contra el commit `aee3137`. Claude comprobó cada propuesta del lote leyendo el código:
- F1: `CommandLine.java:65` pasa la línea entera a `Path.of`, y en Windows las comillas lanzan `InvalidPathException`.
- F2: `CommandLine.java:134-143` antepone `cmd.exe /c` con argumentos sueltos. Falla con `Program Files (x86)`, porque los paréntesis hacen que `cmd` quite las comillas.
- B1: `JvmLock.java:59` borra el candado si lo lee vacío. Además, `tryRecoverStale` (`L122`) no vuelve a mirar quién lo tiene.
- B2: el gancho de cierre de `IdeServer` (`L140-143`) solo para el servidor; no mata a los hijos.
- B3: `cancelRun` (`AgentSessionManager.java:303`) y el hilo del `ask` escriben `status` sin coordinarse.
- C1: el cuerpo admite 16 MB (`IdeServer.java:53`) con `-Xmx48m`, y `writeFile` lee el fichero entero sin mirar su tamaño (`RepoFileService.java:174`).
- C2: cada 5 s, `renderLeft` lleva el log al final (`app.js:818`).
- C3: `pollTaskRun` se traga los errores y deja de sondear (`app.js:712`).
- C6: `SystemStatusService.java:46` y `TaskSessionManager.java:247` inspeccionan los procesos dos veces por refresco.
- F5: `prueba-vdi.ps1:669` duerme 350 ms en vez de esperar al candado.
- E1, medido por Claude por su cuenta:
  - RSS del servidor en reposo: de 49,5 a 41,2 MB;
  - arranque de la CLI: de 22,6 a 16,6 ms.

**Trampa nueva de E1 (medida por Claude).** Si la caché `.aot` no casa con el JAR (otro sello de fecha u otro JDK), la JVM escribe un aviso y dos errores en la **salida normal** y termina con código 0. Esas líneas ensucian lo que imprime `ide`. Lanza siempre con `-Xlog:disable -Xlog:all=warning:stderr`; así los avisos se siguen viendo, pero en la salida de error.

**Antes de empezar.** Haz commit de `tests/Bench.java` y `docs/revision/` (son tuyos; usa pathspec explícito). Si no, los worktrees no tendrán `Bench.java`. La rama principal es `master`.

**Ola 1: tres carriles en paralelo.** Cada carril trabaja en su worktree y escribe sus tests solo en su fichero de tests:

| Carril | Ids | Ficheros que toca | Tests en |
|---|---|---|---|
| `r1-procesos` | F1, F2, B1 y F5 (solo `prueba-vdi.ps1`) | `CommandLine`, `TaskRunner`, `JvmLock` y `prueba-vdi.ps1` | `UnitChecks.java` |
| `r1-servidor` | C1, B2, B3 y C6 (lado servidor) | `IdeServer`, `RepoFileService`, `JsonWriter`, `AgentSessionManager`, `TaskSessionManager`, `SystemStatusService` y `TaskRegistry` | `ServerHttpTests.java` |
| `r1-ventana` | C2, C3 y C6 (lado ventana) | `app.js`, `core.js` e `index.html` si hace falta | `tests/web/*.test.js` |

**Ola 2: cuando la ola 1 esté fusionada.**

**E1b · Arreglo tras la ola 2 (lo encontró Claude al verificar).**

- **El fallo.** En `ide.ps1`, el bloque AOT corre con `$ErrorActionPreference = "Continue"`. Si `Move-Item` no puede sustituir `idefalso.jar` o un `.aot`, el script sigue adelante, escribe `.aot.stamp` y lanza con el jar viejo. Comprobado en pwsh: un `Move-Item` que falla no salta al `catch`.
- **Cuándo pasa.** En Windows, un jar que usa una JVM en marcha queda bloqueado. Basta con que el servidor esté abierto mientras se actualiza IdeFalso: la CLI ejecuta código viejo sin avisar. Y como el sello dice «al día», sigue así aunque reinicies el servidor, hasta el siguiente cambio de fuentes. Además se acumulan ficheros `.tmp-srv-<PID>.aot` de 18 MB.
- **Qué hacer.** Igualar `ide.ps1` a `ide.sh`:
  - `Move-Item -ErrorAction Stop`.
  - Si falla el jar: borrar el temporal, no escribir el sello y lanzar esta vez con `build/classes`.
  - Si falla un `.aot`: borrar el temporal y no escribir el sello.
  - Así el siguiente arranque vuelve a intentarlo.
- **Test, primero en rojo.** En `RunTests`, con pwsh, simular que la sustitución falla y comprobar tres cosas: no queda sello, no queda `.tmp-*` y la ejecución usa las clases nuevas. Una forma de simularlo es que el destino sea un directorio.

**E1c · Ajuste de E1b (lo encontró Claude al verificar `e9c40cd`).**

- **El fallo.** Con E1b, si el *entrenamiento* falla, el sello tampoco se escribe (`$AotOk = $false` en las dos ramas `else`). Si el fallo es fijo del entorno, ninguna llamada escribe el sello, así que cada una vuelve a crear el jar y a entrenar.
- **Medido por Claude** con un `java` falso que hace fallar `serve --aot-train`: 3 llamadas, 3 entrenamientos y ningún sello. Cada `repo list` tarda unos 800–870 ms, frente a unos 410 ms normales con pwsh en Linux. En la VDI, con el antivirus, sería más.
- **La regla.**
  - Si un `Move-Item` falla, es un bloqueo pasajero: no se escribe el sello y se reintenta (como ahora).
  - Si el entrenamiento falla, el problema es del entorno y reintentar no lo arregla: se escribe el sello y se sigue sin esa caché, como hace `ide.sh`.
- **Test, primero en rojo.** Con un `IDEFALSO_JAVA_HOME` falso cuyo `java` falla con `--aot-train` y llama al `java` real en los demás casos. Dos llamadas seguidas: un solo entrenamiento, el sello escrito y la ejecución correcta sin `ide-serve.aot`. El test 77 debe seguir en verde.
- **Propuesta de `ide.sh` de E1b:** no se hace. En Linux, `mv` no choca con ficheros en uso.

**E1d · Aplazado (dato de E1c).** Los tests 77 y 78 (pwsh, jar y entrenamiento reales) añaden unos 16 s: `RunTests` pasó de 65,8 s a 82 s. Disparador: si la suite molesta en el día a día, que 77 y 78 usen el `java` falso en todos sus subcasos, sin entrenamiento real; el 76 ya cubre ese camino.

**E7 · Aplazado (dato de la ola 2).** A través de `ide.sh`, la CLI tarda unos 51 ms tenga o no AOT. Lo que pesa es el `java -version` que el lanzador hace en cada llamada, más `git rev-parse`. Disparador: si en la VDI la CLI pasa de 300 ms, guardar la versión de Java en el sello, junto a la ruta y la fecha de `java.exe`.

**Medida de la ola 2.** Mide `Bench` con la máquina en reposo, sin carriles ni tests en paralelo. Repite «antes» y «después» en las mismas condiciones, con 3 pasadas de cada uno. El motivo: en la ola 1, el «antes» se midió con carga (CLI 99 ms y `RunTests` 152 s, frente a 51 ms y 83 s en la base de la R1). Por eso sus mejoras de arranque y de tests son ruido. Y la ola 2 es justo de arranque y de tests.

| Carril | Ids | Ficheros que toca | Tests en |
|---|---|---|---|
| `r1-arranque` | F3, F5 (tests) y E1 | `RunTests.java`, `ServerHttpTests.java` (solo `FakeAgent` precompilado), `ide.sh`, `ide.ps1` e `Ide.java` | `RunTests.java` |

**Qué hace cada uno.** Lo que no está aquí no entra.
- **F1.** `splitCommand` no debe romperse con comillas. Captura `InvalidPathException`, o no compruebes la ruta si la línea empieza por comilla. Para que el test esté en rojo en Linux, usa un carácter que `Path.of` rechaza en todos los sistemas (NUL).
- **F2.** Para `.cmd` y `.bat`, monta `cmd.exe /d /s /c "<línea>"` con las mismas reglas de comillas que `Format-WindowsArguments`, que ya está verificada. Hazlo con una función pura y pruébala con:
  - los 9 casos de la 3.3;
  - una ruta bajo `Program Files (x86)`.
  
  Añade `(` y `)` a `validateCmdSafe`. Los valores de la configuración (`defaultArgs` y `task.filter`) los escribe el propio usuario, así que **no** se validan.
- **F2 en la VDI.** En `prueba-vdi.ps1`, pon un `eco.cmd` en una carpeta con espacios y paréntesis. Lánzalo como tarea de IdeFalso con un argumento con espacios. Debe recibir el argumento intacto. Es la única prueba real de F2 antes de que el usuario lo use.
- **F5 en `prueba-vdi.ps1`.** Lanza `build2` cuando aparezca `jvm.lock`, consultándolo con un tope de 60 s. Nada de una espera fija.
- **B1.** El candado se borra solo si `current != null && current.pid() == ownerPid`. `tryRecoverStale` vuelve a leer el candado y solo lo mueve si sigue siendo del dueño muerto. `closed` pasa a `volatile` o a un método `synchronized`. Test: 8 hilos compiten por un `jvm.lock` cuyo PID está muerto, y solo uno se queda el candado.
- **C1.**
  - El tope del cuerpo baja a 5 MB, y a 2 MB en `/api/agent/ask`. Si `Content-Length` pasa del tope, se responde 413 sin leer el cuerpo.
  - `writeFile` comprueba `Files.size` antes de `readAllBytes`.
  - `JsonWriter` escapa directamente sobre su `StringBuilder`, pero solo si `Bench` muestra que mejora.
  - Tests: un cuerpo de 6 MB devuelve 413, y escribir 4,5 MB con `-Xmx48m` no da OOM.
- **B2.** Al cerrar `ide serve`, tanto por el gancho como por el `finally`, se matan los árboles de procesos de los `ask` y de las tareas y servicios activos. `TaskRegistry` solo borra su registro si el hijo ya murió. Test: un servicio con `FakeTask` y un `FakeAgent` dormido, cierre del servidor, y los dos PID muertos. En Windows, `Stop-Process` no lanza los ganchos de cierre: apúntalo como límite conocido, sin arreglarlo.
- **B3.** Todas las escrituras de `status`, `handoffStatus` y `handoffError` pasan por un método `synchronized` de `AskRun`, en el que `cancelled` es definitivo. Además, se mira `cancelRequested` antes de `git.diffStat` y antes de `appendTurn`. El test unitario es determinista: una vez cancelado, `completed` no lo pisa.
- **C6.**
  - Servidor: una sola inspección de procesos por refresco, que las dos rutas comparten durante 2 s. `git.currentBranch` se aísla por repo, con `""` si falla, para que un repo borrado no tumbe `/api/repos`.
  - Ventana: deja de sondear `/api/guardian/port` en reposo; solo cuando cambian las tareas o los servicios.
- **C2.**
  - El log y el chat se actualizan añadiendo lo nuevo. El log solo baja al final si el usuario ya estaba al final.
  - El texto en vivo se limita a 64 KB.
  - El clic en una línea mueve solo la clase `.hl`, sin volver a resaltar todo el fichero.
  - La lógica pura va a `core.js`, con su test en `node --test`.
- **C3.** Contadores `repoSeq` y `fileSeq` para descartar respuestas viejas. Banner guardado por repo. `pollTaskRun` reintenta con espera creciente y, tras N fallos, marca error y libera el botón de parar. Compruébalo también en un navegador real.
- **F3.** `FakeAgent` se compila una vez en `TEST_CLASSES` y se lanza con `-cp`, tanto en `RunTests` como en `ServerHttpTests`.
- **F5 en los tests.** Sustituye `Thread.sleep(1100)` (`RunTests.java:609,801`) por `Files.setLastModifiedTime` y evita la doble recompilación de `test69`.
- **E1.**
  - Al compilar, `ide.sh` e `ide.ps1` crean `build/idefalso.jar` con `jdk.jartool`, y luego `build/ide-cli.aot` y `build/ide-serve.aot`.
  - El sello que obliga a regenerarlas es `.compiled` más la versión del JDK.
  - `serve --aot-train` arranca el servidor, hace unas peticiones internas y sale limpio. Hace falta en Windows, donde `Stop-Process` no lanza los ganchos de cierre.
  - Los registros de la JVM van a la salida de error (ver la trampa de arriba).
  - Si falta la caché o falla el entrenamiento, IdeFalso arranca sin ella; nunca se bloquea.
  - Mide cuánto tarda el primer arranque tras compilar.

**Para cerrar cada carril.**
- `java tests/Bench.java` antes y después, con los números en `docs/revision/<carril>-medida.md`.
- `RunTests`, `NavTests` y `node --test` enteros.
- Fusión en `master` de una en una; cada fusión deja todo en verde.

Lo que no mejora la medida se descarta y se apunta. Un informe por ola. **Para al terminar cada ola.**

**Aplazado, con lo que lo activa:**

| Ids | Qué es | Entra cuando |
|---|---|---|
| C7 | Empuje con SSE (`/api/events`) | La VDI o la semana de uso muestran que el sondeo cuesta (CPU en reposo) o que la salida va con retraso. C2, C3 y C6 ya arreglan lo que se ve sin SSE |
| A1 | Romper el ciclo `ide → ide.server → ide.nav → ide` | Antes de H1 y H3, que reutilizan `ide.nav` |
| A2, D1 y D3 | Unificar el flujo de `ask` entre la CLI y el servidor, `sealed Proposal` y `enum` de política | Antes de H2, que añade otro flujo de agente sobre el mismo código |
| E3, E4 y E6 | Navegación con 3.000 clases y en NTFS | Si en la VDI la paleta o los usos van lentos |
| F7 | `stdout.encoding` en `ide.ps1` | Cuando el informe de la VDI muestre cómo llegan los acentos |
| A3, C5 y F4 | Partir `IdeServer`, `app.js` y `RunTests` | Después de C2 y C3; sin prisa |

---

## P1 — Publicación pública como «IdeS» (pedida por el usuario el 25-11)

El repo público será `github.com/Jorge-GD/IdeS`. El nombre interno sigue siendo IdeFalso: no se renombra código, ni comandos, ni `IDEFALSO_HOME`. El README lo explica en una línea.

**Reparto.**
- La otra IA prepara el contenido en la rama `publicacion`, lo fusiona en `master` y para.
- Claude lo verifica y lo publica. Publica una foto del árbol de `master` con el email *noreply* de GitHub, sin el historial local. Motivo: los 30 commits llevan el email personal del usuario, y en GitHub lo tiene privado.

**1. README.md (nuevo, en español, con un resumen de 3 líneas en inglés al principio).** Secciones:
1. **Qué es**, en 3 frases: cabina ligera (navegador más un servidor JVM pequeño) para programar en Java con Copilot CLI en una VDI corporativa con poca RAM y sin permisos de instalación.
2. **Por qué existe**: las limitaciones reales (poca RAM, sin instalar nada, JDK y Maven, Copilot CLI por créditos y modelos de gama media) y por qué un IDE pesado no encaja.
3. **Qué buscamos**: la misión del arnés (ver «Entrega A — El arnés»). El valor no es el editor, sino sacar el máximo de Copilot con contexto justo, tareas pequeñas, verificación con compilador y tests, y medida propia.
4. **Técnicas usadas: qué, de quién y por qué**, en una tabla con columnas *Técnica · De dónde sale (con enlace) · Por qué aquí*. Como mínimo:
   - Java 25 sin dependencias;
   - `com.sun.net.httpserver` con hilos virtuales;
   - topes de memoria y `SerialGC`;
   - caché AOT del JDK (comprueba en openjdk.org los números de JEP de la caché AOT y de `-XX:AOTCacheOutput`);
   - navegación con el Compiler Tree API de javac (`com.sun.source`);
   - reglas de comillas de Windows (CommandLineToArgvW y `cmd /s /c`, documentación de Microsoft);
   - handoff como memoria mínima (2602.11988);
   - filtro de secretos;
   - guardián de puertos y procesos;
   - banco de tareas a partir de commits (método SWE-bench);
   - `pass^k` (τ-bench) y barras de error (Miller 2024);
   - marca de sospechosas (SWE-Bench+ 2410.06992).
5. **La investigación detrás del arnés**: la tabla «Lo que dicen los datos» de la Entrega A, resumida. La versión completa va en `docs/investigacion.md`.
6. **Cómo se ejecuta todo**:
   - requisitos (JDK 25, git, Copilot CLI opcional y PowerShell 5.1 o superior en Windows);
   - arrancar (`./ide.sh serve --open` y `.\ide.ps1 serve --open`);
   - tabla de comandos de la CLI, incluido `bench`;
   - una primera pasada de `bench` paso a paso;
   - tests (`RunTests`, `NavTests` y `node --test tests/web/*.test.js`);
   - `prueba-vdi.ps1`;
   - enlace a `docs/api.md`.
7. **Medidas**: arranque, RAM y duración de los tests, sacadas solo de `docs/revision/*-medida.md`, con la fecha y la máquina.
8. **Estado y hoja de ruta**:
   - qué está hecho;
   - qué falta (A1 a A4 y la entrega 5);
   - qué no se ha probado todavía: la VDI real y Copilot real en `bench`. Dilo tal cual.
9. **Cómo se construye**: con dos agentes de IA. Uno escribe los contratos y verifica (Claude Code); el otro construye (Gemini en Antigravity). Con TDD, y cada entrega verificada aparte antes de fusionarla.
10. **Licencia.**

**2. `docs/investigacion.md` (nuevo).** La tabla de datos de la Entrega A y las referencias completas: id de arXiv con enlace, título, la cifra y la cita literal tal como está en `IdeFalso-scratch/investigacion-arnes/SINTESIS.md` y en la Entrega A. Ninguna cita ni cifra que no esté en esas dos fuentes.

**3. `LICENSE`: MIT**, a nombre de «Jorge-GD».

**4. Limpieza de datos personales en los ficheros que se publican.**
- En `docs/revision/*.md`, las rutas absolutas `~/...` y los enlaces `file://~/...` pasan a rutas relativas al repo. Las rutas a Gary pasan a «proyecto anterior (Gary)», sin ruta.
- En `tests/RunTests.java:2356-2361`, el usuario de prueba `<email>` pasa a `usuario1`. `VDI-CORP-42` y `CORPDOM` pueden quedarse: son inventados.
- `CONTRATO.md`, `docs/investigacion/`, `docs/maquetas/`, `docs/referencia/`, `maqueta_cockpit.html` y `presentacion_cockpit.html` no se versionan; siguen sin seguimiento.

**Reglas.**
- Ninguna cifra inventada: cada número del README sale de un fichero del repo o de una fuente enlazada.
- Nada de datos personales: ni emails, ni rutas `/home/...`, ni nombres de empresa.
- Tono profesional y sobrio: sin emojis ni superlativos.

*Terminado cuando:*
- `git grep -n -I -E '<email>|<ruta personal>'` no da nada;
- `RunTests`, `NavTests` y `node --test` pasan enteros;
- el README tiene las 10 secciones y todos sus enlaces internos existen.

**P1 publicada el 25-11** en https://github.com/Jorge-GD/IdeS: un solo commit `ba4f7b0` (foto de `b52c101`, email *noreply*). Claude verificó 83/83, 7/7 y 12/12, todas las citas del README contra los resúmenes bajados de arXiv, y que no quedan datos personales.

**P1b · Retoques del README (Claude, tras publicar).**
- Sección 5, fila «Aclaración, memoria mínima y medida»: 2602.11988 no habla de «contextos largos», sino de **ficheros de contexto tipo `AGENTS.md`**. Corrige la frase: «los ficheros de contexto (`AGENTS.md`) cuestan «over 20%» más sin mejorar el acierto».
- Sección 6: añade al principio «Obtener el código» con `git clone https://github.com/Jorge-GD/IdeS.git`.
- En Windows, la directiva de ejecución puede bloquear `.\ide.ps1`. Pon como forma principal `powershell -NoProfile -ExecutionPolicy Bypass -File ide.ps1 serve --open` y deja `.\ide.ps1` como alternativa.
- *Terminado cuando:* los tres cambios están hechos, `git grep -n -I -E '<email>|<ruta personal>'` no da nada y los tests pasan. Claude publica la actualización.

## P2 — README que vende (pedida por el usuario el 09-12)

**Para qué.** El repo público `github.com/Jorge-GD/IdeS` es lo que verán los compañeros del trabajo. El README de hoy (foto del 27-11, 208 líneas) explica la técnica, pero no enseña la ventana, ni el flujo de entrega, ni lo medido después del 27-11. El nuevo cuenta todo lo que hace IdeFalso, con capturas reales de la ventana, lo poco que pesa, cómo ahorra tokens y lo que hemos medido. Regla: solo lo medido y lo probado se vende como tal; lo demás se dice «sin medir» o «sin probar».

**Quién ya lo hizo.** Veredicto: **adaptar**. La forma está inventada y documentada; el contenido sale de nuestros informes. No se adopta una plantilla (`Best-README-Template` y parecidas): traen logo, insignias y secciones vacías que aquí no aportan.

| Qué | Dónde | Qué se toma |
|---|---|---|
| READMEs de herramientas que se entienden de un vistazo | `matiassingers/awesome-readme` (lista comentada en GitHub) | Una frase de qué es y, justo debajo, la herramienta funcionando; ejemplos reales antes de instalar |
| Capturas que siguen el tema del lector | Blog de GitHub, «How to make your images in Markdown on GitHub adjust for dark mode and light mode», y su changelog del 19-05-2022 | `<picture>` con `prefers-color-scheme`: una captura clara y otra oscura por pantalla. Las apps móviles de GitHub enseñan la clara |
| Diagrama que se ve en los dos temas | GitHub dibuja los bloques `mermaid` | El flujo, como diagrama Mermaid y no como imagen |
| Cifra, fuente y fecha | El README de hoy, sección 7, y `docs/revision/probado.tsv` (cada prueba con antes, después, coste, veredicto y fuente) | La forma. Se amplía a lo medido en diciembre |
| Medir lo que pesa | `tests/Bench.java`: arranque, RSS, peticiones en reposo, indexación, suites y tamaño; escribió `docs/revision/base.md` | Tal cual, con lo que falte añadido |
| Capturas con datos inventados | `tests/WebScenario.java` (modo vivo: repos con remoto local, `gh` falso por escenas y un Excel de Sonar) y el agente falso | Tal cual |

**Qué cuenta, en este orden.** En español, con las 3 líneas en inglés arriba, como hoy.
1. Qué es, en una frase, y la captura principal. La frase la propone quien escribe y la aprueba el usuario. Idea: no es otro editor; es lo que rodea a Copilot CLI para que el agente cambie, el test decida y nada suba sin pasar por el usuario.
2. Lo que hace la ventana: las capturas, cada una con una línea.
3. Cómo funciona: el flujo en un diagrama Mermaid. El agente cambia → foto → el test decide → antes del push → commit, push y PR en borrador con un clic → checks de la PR → Sonar. Cada paso dice también lo que nunca hace: el agente no puede hacer commit ni push, nunca `--force`, la PR siempre en borrador, nunca se junta.
4. Todo lo que hace: el inventario (punto 1 de abajo), por áreas: navegación, agente, tareas y guardián, foto y veredicto, entrega, Sonar, banco y CLI sin ventana.
5. Lo que pesa (punto 2).
6. Cómo ahorramos tokens (punto 3).
7. Automatizaciones (punto 4).
8. Lo que hemos medido, también lo que no funcionó (punto 5).
9. La investigación detrás: la sección 5 de hoy, tal cual.
10. Probado y no probado (punto 7).
11. Cómo se ejecuta: la sección 6 de hoy, recortada.
12. Técnicas (la sección 4 de hoy), cómo se construye y licencia.

**1. Inventario de funcionalidades, sacado del código.** Lo hace un script, `tests/ReadmeCheck.java`: Java de un fichero, sin dependencias, fuera de las cuatro baterías. Saca:
- las órdenes y subórdenes de la CLI: los `case "…" ->` de `src/ide/Ide.java:60-78` (hoy 18 órdenes y la ayuda) y las de las clases que llaman (`src/ide/pr/`, `src/ide/bench/`, `src/ide/mapa/`), con sus opciones (`--write`, `--test`, `--json`…);
- los puntos HTTP de `docs/api.md` (49 filas hoy), y comprueba que cada uno está registrado en `src/ide/server/`;
- las vistas y acciones de la ventana (`src/ide/web/*.js`);
- las claves de `config.properties` (`AppConfig.java`);
- los lanzadores y scripts (`ide.sh`, `ide.ps1`, `prueba-vdi.ps1`) y las skills (`skills/`).

Escribe `docs/funcionalidades.tsv`: id, tipo, nombre y `fichero:línea`. Cada id sale en el README o en `docs/readme-fuera.tsv`, con el motivo (por ejemplo, una ruta que solo usa la ventana por dentro). Si falta alguno, sale con 1 y lo nombra.

**2. Lo que pesa.** Cifras medidas en la máquina de la foto, el día de la foto, con `tests/Bench.java` ampliado. El resultado va a `docs/revision/p2-peso-medida.md`: fecha, máquina, commit, cómo se midió y cada cifra. Lo de hoy, para saber qué esperar:

| Qué | Cómo se mide | Lo que hay hoy |
|---|---|---|
| Dependencias | Ningún jar ajeno; imports solo de `java.`, `javax.`, `jdk.` y `com.sun.` | 0, según el README de hoy (sección 2); ningún informe lo comprueba todavía |
| Jar y cachés AOT | Tamaño en disco | 0,30 MB; 12,04 y 18,13 MB (`r1-arranque-medida.md`, 25-11) |
| Memoria que se le da a la JVM | Lo que fija el lanzador (configuración, no medida) | `-Xmx48m` el servidor y `-Xmx96m` la orden (`ide.sh:112-118`) |
| RSS del servidor | En reposo a 30 s, y tras la sesión con guion | 44,6 MB en reposo con AOT; 92,4 MB tras la sesión, sin AOT (25-11) |
| Arranque | Servidor y orden directa, mediana | 40 ms y 15,7 ms (25-11) |
| Sin ventana | RSS pico y tiempo de `ide repo list`, `ide mapa` e `ide verificar` | Sin medir el RSS |
| Navegación | Indexar el repo de prueba e ir a la definición | 3.000 clases en 138 ms con 13 MB de heap (23-11, solo en este contrato: se mide otra vez) |
| La pestaña del navegador | Heap de JS por CDP tras la sesión con guion | Sin medir |
| En la VDI | — | Sin medir hasta PV |

**3. Cómo ahorramos tokens.** Cada técnica con su mecanismo, su cifra y su fuente. Si no hay cifra, «sin medir».

| Técnica | Mecanismo | Cifra medida y fuente |
|---|---|---|
| Skill v2 (`skills/java-arreglar-v2.md`) | Pasos fijos para arreglar, sin rendirse ni dar vueltas | En Spring: tokens −19,8 % ±11,9, $ −14,7 % ±10,2, tiempo −17,5 % ±12,7 y 0 sospechosas (32 sin ella), con el acierto igual (`m1-spring.md`, 03-12). En jsoup: $ −28,6 % ±12,2 con el acierto igual, con riesgo de sobreajuste (`a0e-skill-v2.md`, 27-11) |
| El test que decide, a la vista | El agente recibe el test que debe pasar | Tokens −16,3 % ±9,2, $ −10,0 % ±6,5 y acierto de 35/45 a 45/45 (`a1a-test-visto.md`, 03-12) |
| Handoff como memoria mínima | Un fichero corto por repo (tope 12.000 bytes) que se aprueba con un diff | Sin medir aquí. La literatura: los ficheros de contexto tipo `AGENTS.md` cuestan «over 20%» más sin subir el acierto (2602.11988) |
| Conversación acotada | 6 turnos y 12.000 bytes como mucho (`chat.turns`, `chat.maxBytes`) | Sin medir |
| Lo que se probó y no ahorra | El mapa como herramienta; reproducir el fallo primero | $ +16,2 % ±12,5 sin mejora clara (`m0-mapa.md`); $ +27,5 % ±12,7 y −5,1 pp (`m2-repro.md`) |

**4. Automatizaciones.** Cada una con qué hace, qué orden o botón la lanza y si usa modelo. La lista sale del inventario; la de hoy, para empezar: `ide run` (tareas Maven con guardián de JVM y cola), `ide verificar` (veredicto sin modelo con los XML de surefire), `ide ask --write` con su foto e `ide descartar`, arreglar con el test que decide (`ide ask … --write --test`), `ide prepush`, `ide commit`, `ide push` e `ide pr` (PR en borrador), `ide sonar`, `ide bench`, `ide mapa`, `ide handoff update|compact` y `prueba-vdi.ps1`. `ide revisar`, si PR4a está en `master`.

**5. Cifras que pueden ir.** Inventario de Claude del 09-12. Cada cifra del README sale de esta tabla o de una fila nueva con fuente y fecha.

| Cifra | Fuente | Fecha |
|---|---|---|
| Con el test que decide a la vista, Haiku acierta 45 de 45; sin él, 35 de 45 (15 tareas de Spring, 3 repeticiones) | `docs/revision/a1a-test-visto.md` | 03-12 |
| Skill v2 en Spring: tokens −19,8 % ±11,9, $ −14,7 % ±10,2, 0 sospechosas frente a 32 | `docs/revision/m1-spring.md` | 03-12 |
| Skill v2 en jsoup: $ −28,6 % ±12,2, acierto 57/60 frente a 56/60 | `docs/revision/a0e-skill-v2.md` | 27-11 |
| No funcionó: el mapa (sin ganador; como herramienta, +16,2 % de $), reproducir primero (−5,1 pp y +27,5 % de $) y el test del modelo fuerte (sin diferencia; 9 de 45 falsos verdes) | `m0-mapa.md`, `m2-repro.md`, `a2a-test-fuerte.md` | 02-12, 02-12, 04-12 |
| Grafo de llamadas: del 95 al 99 % frente al bytecode, en 1 a 3 s | `docs/revision/m0-mapa.md`, sección 4 | 02-12 |
| Servidor: arranca en 40 ms con AOT (61 sin); 44,6 MB de RSS en reposo; jar de 0,30 MB | `docs/revision/r1-arranque-medida.md` | 25-11 (se mide otra vez) |
| Ventana: un clic en una línea, 0,40 ms con 2.500 líneas | `docs/revision/r1-ventana-medida.md` | 25-11 |
| JSON: 10 cargas de 4,5 MB, de 227 a 176 ms y de 40 a 20 GCs | `docs/revision/r1-servidor-medida.md` | 25-11 |
| Tests: cuántos hay en cada batería | Se cuentan sobre la foto | El día de la foto |

**6. Lo que no va.**
- Nada del trabajo: el nombre de la empresa y de sus repos, ids de modelos internos (tampoco «modelo pequeno»), créditos o cuotas del trabajo, la sonda de la VDI, ni los informes de `scripts-anteriores-scratch` o sus cifras.
- Nada personal: rutas `/home/...`, emails ni nombres de personas.
- Lo que haga dudar no se escribe: va como pregunta al usuario.

**7. Capturas.** Con la ventana real, nunca con las maquetas. Datos inventados: `WebScenario` en modo vivo y el agente falso. Cada pantalla a 1440×900, en claro y en oscuro, en PNG, en `docs/img/<pantalla>-claro.png` y `-oscuro.png`. Cada una pesa 250 KB como mucho, y todas juntas 4 MB como mucho. El script que las hace vive en `IdeFalso-scratch/p2/` y para con error si el texto de la página trae `/home/`, una arroba de email o un patrón del fichero de privacidad. Solo entra lo que esté en `master` ese día.

| Pantalla | Estado | Fichero |
|---|---|---|
| Ventana entera | Un fichero Java en el editor, el chat a la derecha con una respuesta con `fichero:línea` y los tests en verde abajo | `ventana` |
| Navegación | La paleta `@` con símbolos, o «ir a la definición» con su historial | `navegacion` |
| Mapa de llamadas | El grafo de un método | `mapa` |
| Arreglar con el test que decide | El test elegido y «Pasa el test que decide» | `arreglar` |
| Foto y diff | El diff lado a lado tras `--write`, con aceptar y descartar por fichero | `diff` |
| Antes del push | Dos comprobaciones mal y la confirmación del push | `antes-del-push` |
| PR y checks | La PR en borrador y un check en rojo con sus líneas clave | `pr-checks` |
| Sonar | El informe agrupado por fichero, con el aviso de informe viejo | `sonar` |
| Revisión antes del push | La tarjeta con hallazgos y la marca en el editor; solo si PR4a está en `master` | `revision` |

**8. Probado y no probado.** Una tabla en el README con estas filas como mínimo, al día con PV:

| Qué | Hoy (09-12) |
|---|---|
| Núcleo, CLI y ventana en Linux (JDK 25, Chrome sin cabeza) | Probado: las cuatro baterías en verde en cada fusión |
| Agentes reales en el banco: Claude Code (Haiku y Sonnet) y Antigravity | Probado (`docs/revision/`) |
| Maven real | Probado en Linux, en el banco (Maven 3.9.16). En Windows, no |
| GitHub Copilot CLI real | Sin probar: solo un agente falso |
| `gh` real: push, PR en borrador y checks | Sin probar: un `gh` falso y un remoto local |
| Windows, PowerShell 5.1, `cmd.exe` y Edge | Sin probar en Windows: `pwsh` en Linux y el analizador de PowerShell |
| Un Excel real de Sonar | Sin probar: Excel generados por los tests |
| Revisión antes del push | Según esté: sin construir, o con agente falso |
| La VDI del trabajo | Sin probar hasta PV |

**9. Publicación.** Como P1 y P1b: una foto del árbol de `master`, con el email *noreply* de GitHub y sin el historial local. Antes, el grep de privacidad vacío. La hace quien orquesta, y solo cuando el usuario diga «sí» viendo el README final renderizado en local, con sus capturas. `CONTRATO.md`, `docs/investigacion/` y `docs/referencia/` siguen sin publicarse. `docs/maquetas/pr4/` y `docs/maquetas/a1/` sí están en git: entran en el grep.

**Quién.** Escribe Sonnet (el README, `ReadmeCheck.java`, la medida y las capturas), contra este contrato. Verifica otro (Opus): coteja cada cifra con su fuente y abre al menos 6 capturas.

**Preguntas para el usuario.**
1. ¿Se cuentan en el README, sin nombres, lecciones del trabajo (todo en verde y el jar no arrancaba; un valor fijo que en pre habría borrado informes)? Recomendación: no en el README público; sí en la demo, de palabra. Son incidentes de la empresa.
2. ¿Va lo que costó construir IdeFalso con IA (de 15 a 41 $ por ronda)? Recomendación: no. No dice nada de la herramienta y abre otra conversación.
3. ¿Cómo llega el código a la VDI? Recomendación: `git clone` del repo público. Entonces hace falta una foto nueva del código antes de PV (ver PV1), con el README de hoy y su sección 8 al día.

*Terminada cuando:*
1. `java tests/ReadmeCheck.java` sale con 0:
   - cada entrada del inventario está en el README o en `docs/readme-fuera.tsv`, con motivo;
   - todos los enlaces relativos y las anclas existen;
   - ninguna tabla pasa de 4 columnas, y ningún bloque de código (salvo `mermaid`) tiene líneas de más de 100 caracteres;
   - cada imagen existe, tiene su pareja clara u oscura dentro de un `<picture>`, pesa 250 KB como mucho, y el total no pasa de 4 MB.
2. Cada número del README está en la tabla del punto 5 o en una fila nueva con fuente y fecha. Quien verifica lo coteja con su fuente: ninguno sin fuente. Lo no medido dice «sin medir».
3. Cada URL de fuera responde 200, directo o tras redirigir (`curl -sIL`).
4. `docs/revision/p2-peso-medida.md` existe, con fecha, máquina, commit, cómo se midió y cada cifra de «Lo que pesa».
5. La tabla «Probado y no probado» tiene las filas del punto 8, al día con PV.
6. El grep de privacidad no da nada sobre el árbol de la foto: el de P1 (`git grep -n -I -E '<email>|<ruta personal>'`) más los patrones de un fichero que pone el usuario fuera del repo (empresa, repos e ids de modelos del trabajo). El script de capturas tampoco encuentra nada en el texto de cada página.
7. Las cuatro baterías, en verde sobre la foto.
8. El usuario vio el README renderizado y dijo «sí». Tras publicar, quien orquesta abre la página en GitHub a 1366 y a 1440: sin barra horizontal en el texto ni en las tablas, y las capturas cambian con el tema.

## PV — La prueba real en el trabajo (Claude, 09-12)

**La pregunta del usuario.** ¿Podrá probarlo de verdad en el trabajo al terminar, con Maven, Copilot y `gh` reales en la VDI Windows? Sí, con un único script que lanza una vez. Hoy no: `prueba-vdi.ps1` se quedó en el 25-11.

**Qué cubre hoy `prueba-vdi.ps1`** (908 líneas; último cambio `8ad5d4f`, R1-a, 25-11):
- [0] el sistema y Copilot, en solo lectura: rutas largas, `git config`, las opciones de `copilot --help` que usan los perfiles, una llamada mínima con `--model auto`, y Maven con OpenRewrite en una carpeta vacía;
- [1] registra el repo real; [2] dos builds a la vez (la cola y `jvm.lock`);
- [3] el servidor: 401, 403, rutas que salen del repo, escritura con 409 y CRLF en ISO-8859-1;
- [4] un `ask` de solo lectura con Copilot;
- [5] a mano: la memoria de la pestaña en Edge y 11 atajos.

No cubre nada de las entregas 5.1 y 5.2, la A1c, la Entrega PR (PR1, PR1b, PR2 y PR3), la ventana tipo VS Code ni PR4a. Llama a Copilot con `--model auto`, sin tope y sin contar créditos.

**Qué falta para que sea un único script.**

| # | Qué falta | Cómo, sin riesgo para el trabajo | Llamadas al modelo |
|---|---|---|---|
| PV1 | Que la VDI tenga el código de hoy | Una foto nueva del código en IdeS (procedimiento de P1) y `git clone`. El informe dice el commit | — |
| PV2 | El flujo principal con Maven y Copilot reales: arreglar con el test que decide (A1c), la foto y el veredicto (5.1 y 5.2) | Un repo de juguete en `tests/fixtures/vdi-maven/`: un `pom.xml` con JUnit, un fallo y el test que lo pilla. Se copia a la carpeta del script; nunca toca el repo real. Da VERDE o ROJO, minutos y créditos | 1 o 2 |
| PV3 | Antes del push (PR1) y el push (PR1b) | En esa copia, con un remoto local (`git clone --bare`): `ide prepush` e `ide push`. Nunca al remoto real | — |
| PV4 | `gh` real, en solo lectura (PR2) | `-PrNumero <n>` de una PR que ya existe: los checks como los lee IdeFalso, frente a la cuenta de `gh pr checks`. El script no crea una PR real: la primera PR en borrador se prueba a mano | — |
| PV5 | Sonar (PR3) | `-SonarExcel <ruta>`: carga el Excel y da filas, ficheros y fecha. No copia nada del Excel al informe | — |
| PV6 | Revisión antes del push (PR4a), cuando esté en `master` | `-Revision`: una revisión sobre la copia con `revision.model` y `revision.maxCredits`. Apunta hallazgos, minutos, créditos y qué hace Copilot al llegar al tope | 1 o 2 |
| PV7 | Gasto conocido y con tope | Cada llamada con `--model` explícito (nunca `auto`) y `--max-ai-credits`. El informe suma los créditos. `-TopeCreditos` (por defecto 10): si la suma llega, no hay más llamadas | — |
| PV8 | La ventana de hoy en Edge | `ide serve --open` sobre la copia y, en el informe, una lista corta para marcar a mano: «Entrega», editor, chat, tema y la memoria de la pestaña | — |
| PV9 | Que el script funcione antes de llevarlo | Un caso en `RunTests` que lo corre entero con `pwsh`, agente y `gh` falsos y `-SkipCopilot` | — |
| PV10 | Un informe que se pueda pegar | Uno solo, redactado (`Redact-VdiReport`, ampliado a nombres de repo y de remoto), con una fila SI, NO u OMITIDO por cada PV y los créditos totales | — |

**¿Antes de publicar el README?** Sí: la prueba real va antes de publicar P2. El README se escribe a la vez; solo su publicación espera. Motivos:
- El README lo leerán compañeros que lo probarán en la misma VDI. Si allí falla algo, un README que lo vende resta.
- «Probado en Windows con Maven, Copilot y `gh` reales» es lo que más vende, y hoy no se puede escribir.

Orden: (1) PR4a, núcleo y vista, y el script de PV, construidos y verificados en Linux; (2) la foto del código en IdeS, si el usuario dice que la VDI clona de ahí (pregunta 3 de P2); (3) el usuario lanza el script una vez y pega el informe; (4) P2 rellena «Probado y no probado» con ese informe y se publica cuando el usuario diga «sí».

*Terminada cuando* (en Linux, antes de llevarlo):
- el caso nuevo de `RunTests` corre el script entero con `pwsh` y falsos, en verde;
- el script está en ASCII y el analizador de PowerShell no le encuentra errores (como en la 3.1);
- la cabecera trae una sola orden para lanzarlo;
- con `-SkipCopilot`, el agente falso registra 0 llamadas; sin `-PrNumero`, `-SonarExcel` ni `-Revision`, esas filas dicen OMITIDO;
- el `gh` falso solo recibe lecturas;
- el `git status` y las refs del repo real son las mismas antes y después;
- con `-TopeCreditos 1` y un agente falso que gasta 1 crédito por llamada, hay una sola llamada y el informe lo dice.

## Entrega 5.1 — Cerrar la red de seguridad (pedida el 02-12)

**De dónde sale.** La entrega 5 (diff lado a lado, foto y descarte) y la vista de mapa están escritas en el árbol de trabajo, sin commit. Claude las revisó el 02-12 leyendo el código, sin ejecutar los tests. El camino feliz ya tiene test (94 y 95). Fuera de él, la 5 no cumple su criterio: «descartar deja el repo idéntico a la foto».

| # | Qué falla | Dónde |
|---|---|---|
| F1 | La foto solo se saca desde la ventana. `ide ask --write` por CLI no la saca | `AgentSessionManager.java:280`; ninguna llamada en `Ide.java` ni en `AgentWorkflow.java` |
| F2 | La foto vive en memoria. Al reiniciar el servidor se pierde | `GitWorkspaceService.java:92` |
| F3 | Un fichero nuevo del usuario de más de 256 KB, o que pase el cupo de 4 MB, no se copia. Si el agente lo cambia, no se puede recuperar | `GitWorkspaceService.java:25-26`, `:113-122` y `:342` |
| F4 | Sin foto, «Descartar fichero» restaura desde `HEAD` y borra los cambios que el usuario tenía en ese fichero. El botón sale siempre | `GitWorkspaceService.java:267`, `git.js:162` |
| F5 | Sin comprobar: tras restaurar se llama a `unstagePath`, así que un fichero que el usuario tenía en el índice dejaría de estarlo. Lo decide el test T1 | `GitWorkspaceService.java:351-353` |
| F6 | La skill medida no entra por defecto: `agent.skill` vale vacío y la ventana arranca en «skill: ninguna» | `AppConfig.java:126`, `agent.js:118` |
| F7 | El filtro de secretos no cubre tokens de GitHub, claves tipo `sk-`, `token`/`secret`/`api_key` ni credenciales en una URL | `SecretRedactor.java:41-95` |

### Quién ya lo hizo

| Pieza | Quién | Veredicto |
|---|---|---|
| Foto del árbol antes de que escriba el agente | Cline guarda puntos de control en un repo git aparte. Aider hace un commit por cambio. `git stash create` no incluye los ficheros nuevos | **Adaptar**: copias en disco de lo que `git status` da como cambiado o nuevo, más el `HEAD`. Un commit por cambio ensucia el historial del usuario. Los objetos de git pasan por la conversión de finales de línea (`core.autocrlf`), que en Windows puede no devolver los mismos bytes |
| Patrones de secretos | `~/Proyectos/fabricaSoftware/rescatados/puertas/redaction.py` y sus 57 casos en `rescatados/tests/test_redaction.py` | **Adaptar**: se portan a Java los patrones y los casos que apliquen. El usuario ofreció esos scripts el 02-12. Es solo lectura: no toques esa carpeta |
| Skill por defecto | A0e: la v2 baja el coste un 28,6 % y deja 0 sospechosas de 60, con el mismo acierto (`docs/revision/a0e-skill-v2.md`) | **Adoptar** |

### Paso 0 — Commit de lo que ya está escrito

1. Corre las tres baterías de siempre (`RunTests`, navegación y `node --test tests/web/*.test.js`) y pega la última línea de cada una en el informe.
2. Si alguna está en rojo, arréglala antes de seguir y dilo.
3. Haz commit de lo pendiente en commits por tema (diff y foto; vista de mapa; partición de `app.js`; el resto), con los ficheros uno a uno.
4. No añadas a git nada que hoy esté sin seguimiento fuera de `src/` y `tests/`.

### A. La foto

1. Un solo sitio saca la foto, para la CLI y para la ventana, justo antes de lanzar el agente con `--write`. Sin copias de código entre los dos caminos.
2. Se guarda en disco, en `IDEFALSO_HOME/repos/<id>/fotos/<fotoId>/`:
   - `foto.properties`: `HEAD`, fecha, id de la ejecución y la salida de `git status --porcelain=v1 -z`;
   - `ficheros/`: la copia byte a byte de cada fichero que `git status` da como cambiado, añadido o nuevo.
   - Los ficheros limpios no se copian: se recuperan de `HEAD`. Los ignorados por `.gitignore` no entran en la foto.
3. El estado del índice también se guarda. Recomendado: `git write-tree`, `git commit-tree` con identidad propia y una ref en `refs/idefalso/fotos/<fotoId>`, para que `gc` no lo borre. Si eliges otro mecanismo, debe pasar la misma batería.
4. Si el índice tiene conflictos sin resolver, no hay foto y `--write` no arranca: mensaje claro y código de salida distinto de 0.
5. Cupo: si lo que hay que copiar pasa de 200 MB, no hay foto y `--write` no arranca. El mensaje nombra los 5 ficheros más grandes.
6. Se conservan las 5 últimas fotos de cada repo. Descartar actúa sobre la última.
7. Si el repo no usa git, `--write` funciona como hoy y avisa de que no hay foto.

### B. Descartar

8. Descartar un fichero o todo deja esos ficheros con los mismos bytes que en la foto y el mismo `git status`. Lo que no existía en la foto se borra, y se podan las carpetas vacías.
9. Si `HEAD` ya no es el de la foto (el agente hizo un commit), no se toca nada: error con los dos SHA y la orden para volver.
10. Sin foto no hay descarte. `POST /api/git/discard` responde 409 y la ventana no ofrece el botón, ni por fichero ni total. `discardAgainstHead` se borra.
11. Aceptar un fichero lo saca de la foto: un «descartar todo» posterior no lo toca (ya tiene test).
12. CLI:
    - `ide ask --write` escribe por stderr una línea «Foto `<id>`: N ficheros guardados»;
    - `ide descartar [--repo <id>] (<fichero> | --todo)` dice qué ha restaurado y qué ha borrado. Sin foto, sale con código distinto de 0 y no toca nada.

### C. Skill por defecto con `--write`

13. Clave nueva `agent.skill.write`, que por defecto vale `java-arreglar-v2`. Se aplica solo si se cumplen las tres cosas:
    - la petición es `--write`;
    - el repo es Maven, según `RepoDetector`;
    - no hay skill en la petición, ni `repo.skill`, ni `agent.skill`.
14. Ventana: al marcar «escribir», el selector que ya existe enseña esa skill. Si el usuario elige «ninguna», se respeta y se recuerda.
15. CLI: `--skill none` la quita.
16. README, una línea: la v2 prohíbe añadir tests; para pedir tests, se elige «ninguna».

### D. Filtro de secretos

17. Añade a `SecretRedactor`:
    - tokens de GitHub: `ghp_`, `gho_`, `ghu_`, `ghs_`, `ghr_` y `github_pat_`;
    - claves `sk-…`, `AIza…`, `gsk_…` y `xai-…`;
    - `Bearer` y `Basic` en cualquier texto, no solo en la cabecera;
    - credenciales en una URL (`esquema://usuario:clave@host`): se tapa la clave;
    - claves genéricas (`token`, `secret`, `api_key`, `apikey`, `api-key`, `client_secret`, `access_key`) en asignación, JSON, YAML o `.properties`, **solo si el valor parece un secreto**: un literal de 12 caracteres o más, sin espacios ni paréntesis.
18. Propiedades, fijadas antes de escribir el código. Cada una con sus tests:
    - **P1.** Cada caso positivo sale tapado con su etiqueta `[REDACTED_<TIPO>]`.
    - **P2.** Filtrar dos veces da lo mismo que filtrar una.
    - **P3.** Al menos 20 líneas reales de Java y de Maven salen sin cambios. Entre ellas: `String token = tokenizer.nextToken();`, `if (secret == null) {`, `Token token = new Token(type, value);`, `private final String apiKey;`, `-Dtest=TokenTest`, `jdbc:postgresql://host:5432/db`, un SHA de git de 40 caracteres y un UUID.
    - **P4.** No se come los caracteres de alrededor: comillas, acento grave, `&`, `)`. Es un fallo que ya tuvo fabrica (`fabricaSoftware/docs/REGISTRO-IDEAS-Y-EVIDENCIA.md:127`).
    - **P5.** Una línea de 200.000 caracteres sin secretos se filtra en menos de 500 ms.
    - **P6.** Los tests del filtro que ya pasan siguen pasando.

### Batería de la foto

Primero los tests, en rojo. Cada uno crea su repo git temporal y usa `FakeAgent`.

**Repo de partida:** un commit con `a.txt`, `b.txt`, `c.txt`, `dir/d.txt` y un `.gitignore` con `build/`. Encima, el usuario tiene:
- `a.txt` cambiado, sin añadir al índice;
- `b.txt` cambiado y añadido al índice;
- `c.txt` borrado;
- `nuevo-usuario.bin`, nuevo, de 1 MB de bytes al azar;
- `con espacio/ñ.txt`, nuevo;
- `build/x.class`, ignorado.

**El agente falso:** cambia `a.txt`, `b.txt` y `nuevo-usuario.bin`; vuelve a crear `c.txt`; borra `dir/d.txt`; crea `agente/nuevo.txt` y `agente/sub/otro.txt`.

**«Idéntico»** quiere decir: el mismo SHA-256 de cada fichero no ignorado y la misma salida de `git status --porcelain=v1 -z` que antes del agente.

| Test | Qué hace | Qué debe pasar |
|---|---|---|
| T1 | Ventana: `--write` y descartar todo | Idéntico. `agente/` no existe |
| T2 | CLI: `ide ask --write` e `ide descartar --todo` | Idéntico |
| T3 | Descartar solo `a.txt` | `a.txt` como en la foto. El resto, como lo dejó el agente |
| T4 | Foto con un servidor, se para, arranca otro con el mismo `IDEFALSO_HOME` y se descarta todo | Idéntico |
| T5 | Sin foto: `POST /api/git/discard` e `ide descartar --todo` | 409 y código distinto de 0. Ningún SHA cambia |
| T6 | Índice con conflictos sin resolver y `--write` | El agente no llega a ejecutarse. Mensaje claro |
| T7 | Sacar la foto, sin agente | Idéntico. `git stash list` igual que antes |
| T8 | Seis ejecuciones `--write` seguidas | Quedan 5 fotos |
| T9 | Aceptar `a.txt` y descartar todo | `a.txt` como lo dejó el agente. El resto, idéntico |
| T10 | El agente falso hace un commit, y se descarta todo | No se toca nada. Error con los dos SHA |
| T11 | `core.autocrlf=true` y un fichero cambiado por el usuario con finales de línea mezclados (`a\r\nb\nc\r\n`), que el agente cambia; descartar todo | Los mismos bytes |
| T12 | Más de 200 MB que copiar (con un cupo de prueba pequeño por configuración) y `--write` | El agente no llega a ejecutarse. El mensaje nombra los ficheros |
| T13 | `--write` sin skill en un repo Maven; lo mismo con `--skill none`; lo mismo en un repo que no es Maven | El prompt lleva la v2 solo en el primer caso |

### No entra

- El veredicto tras `--write` (es la 5.2).
- Meter el mapa en el prompt. M0 no encontró ganador.
- `gh`, el bucle de reintentos y el modo plan.
- Cambios de interfaz, salvo el botón de descartar y el selector de skill.

Si crees que falta algo, apúntalo en el informe como propuesta.

### Terminado cuando

- T1 a T13 y P1 a P6 están en verde, y las tres baterías también.
- `docs/api.md` recoge el 409. El README dice qué cubre la foto y qué no (ficheros ignorados, cupo).
- El informe trae:
  - la última línea de cada batería;
  - qué tests estaban en rojo antes del código;
  - qué mecanismo elegiste para la foto y por qué;
  - lo que no has podido probar (Windows).

### Correcciones de la 5.1 (verificación de Claude, 02-12)

Claude verificó el commit `3f32ba9` leyendo el código y con pruebas propias por CLI, sin correr las baterías (M2 estaba en marcha). Los scripts y sus salidas están en `~/Proyectos/IdeFalso-scratch/verif-51/` (`prueba.sh`, `prueba.log`, `Verif.java`, `Verif2.java`, `verif.log`).

**Lo que sale bien.** Sacar la foto no toca nada. Descartar todo devuelve los mismos bytes y los mismos permisos en un repo con fichero cambiado, cambiado y en el índice, borrado, renombrado, añadido, binario de 1 MB, finales de línea mezclados y rutas con espacios y `ñ`. Un repo sin commits y una carpeta sin git se comportan como pide el contrato.

**Lo que falla.** Cada punto lleva su test, primero en rojo.

| # | Qué falla | Reproducido | Qué debe pasar |
|---|---|---|---|
| C1 | Descartar una ruta que la foto no conoce **borra el fichero**. La CLI no valida la ruta y `FotoStore.discard` cae en la rama de borrar (`FotoStore.java:305-309`) | `ide descartar --repo demo ../fuera.txt` borra un fichero de fuera del repo. `ide descartar --repo demo .env` borra un fichero ignorado. `ide descartar --repo demo no-existe.txt` sale con 0 | Descartar un fichero solo actúa si esa ruta ha cambiado desde la foto (está en `computeDeltaPaths`). Si no, error, código distinto de 0 (409 en la API) y no se toca nada. La comprobación va dentro de `FotoStore.discard`, para la CLI y la ventana a la vez. La ayuda dice que la ruta es relativa a la raíz del repo |
| C2 | Si el agente hace `git add`, descartar no deja el mismo `git status`: los ficheros nuevos del usuario vuelven como `AM`, con el contenido del agente en el índice. `git rm --cached` sin `-f` se niega y nadie mira su resultado (`GitClient.java:554`, `FotoStore.java:316`) | Caso A de `prueba.sh`: `?? nuevo-usuario.bin` pasa a `AM nuevo-usuario.bin` | Idéntico también cuando el agente añade al índice. Si una orden de git falla durante el descarte, el descarte lo dice con la ruta y sale con código distinto de 0: nunca «Descarte completado» |
| C3 | El filtro de secretos tarda de forma cuadrática. P5 se cumple con la línea del test, pero no como propiedad | Texto con una URL y un volcado hexadecimal de 40.000 caracteres: 3,2 s (se multiplica por 4 al doblar). `a.b-c_` repetido y `token` al final, 40.000 caracteres: 45 s. `http://aaa…:bbb…` sin arroba: 3,7 s | Las tres líneas, con 200.000 caracteres, en menos de 500 ms cada una. Pista: cuantificadores con tope, o no empezar a casar en mitad de una palabra |
| C4 | P2 no se cumple con las cabeceras: la segunda pasada se come el espacio | `Authorization: Bearer abc…` → `Authorization: [REDACTED_AUTHORIZATION]` → `Authorization:[REDACTED_AUTHORIZATION]`. Igual con `Proxy-Authorization: Basic …` | P2 se comprueba sobre todos los casos positivos, cabeceras incluidas |

**Lo que faltaba en el contrato** (fallo de Claude, no de la entrega). Entra en la misma ronda:

| # | Qué | Qué debe pasar |
|---|---|---|
| C5 | Las claves en camelCase no se tapan: `"accessToken": "…"`, `refreshToken=…`, `authToken`, `app.jwtSecret=…`. Solo sale `clientSecret` | Se tapan las claves que terminan en `Token`, `Secret`, `ApiKey` o `AccessKey`, con la misma condición de siempre: el valor es un literal de 12 caracteres o más. `String accessToken = tokenService.refreshAccessToken(refreshToken);` sigue sin cambios |
| C6 | Los marcadores de Spring se tapan y queda una llave suelta: `password: ${DB_PASSWORD}` → `password: [REDACTED_PASSWORD]}` | `${NOMBRE}` y `${NOMBRE:}` no son secretos: salen sin cambios (`jwt.secret=${JWT_SECRET}`, `client-secret: ${OAUTH_CLIENT_SECRET_VALUE}`, `secret: ${JWT_SECRET:}`). Si el marcador trae un valor por defecto de 12 caracteres o más, se tapa el marcador entero, sin dejar la llave |
| C7 | Con dos `--write` seguidos sin decidir, descartar solo deshace el segundo, y nada lo avisa | Al sacar una foto con otra todavía activa, `ide ask --write` avisa por stderr y la ventana lo enseña: «Había cambios sin decidir de la foto `<id>`. Descartar ya solo deshace esta ejecución» |
| C8 | El id de la foto usa la hora local. En el cambio de hora de octubre, el orden se invierte durante una hora (`FotoStore.java:32-33`) | El id va en UTC |

Tests nuevos:

| Test | Qué hace | Qué debe pasar |
|---|---|---|
| T14 | Con foto activa, `ide descartar` y `POST /api/git/discard` sobre: `../fuera.txt`, una ruta absoluta de fuera, `.env` ignorado, `build/x.class` ignorado, `no-existe.txt` y un fichero limpio que nadie ha tocado | Código distinto de 0 o 409. Ningún SHA cambia, tampoco los de fuera del repo ni los ignorados (la comparación de este test incluye los ignorados) |
| T15 | El repo de partida de la batería; el agente falso cambia lo mismo que en T1 y después hace `git add -A`; descartar todo, por CLI y por la ventana | Idéntico |
| T16 | Dos `--write` seguidos sin decidir | El segundo avisa con el id de la primera foto |
| P2, P3 y P5 | Se amplían con los casos de C3 a C6 | — |

**C9, la batería** (propuesta de la otra IA, aceptada). Los tests 20, 21, 32 y 59 miran los procesos reales de la máquina: con un Maven ajeno en marcha, como una medida del banco, fallan o se quedan esperando. El producto no cambia: en la VDI, esperar a un Maven ajeno es lo que se quiere. Cambia el test:
- Antes de empezar, cada uno de los cuatro mira si hay un Maven ajeno. Si lo hay, se **salta** y dice el motivo y el pid.
- El resumen cuenta los saltados aparte («95/99 en verde, 4 saltados por un Maven ajeno»).
- Una entrega no se cierra con saltados: la batería final se corre con la máquina libre.
- C9 es lo primero de la ronda y va a `master` en cuanto esté en verde, para que M1 pueda lanzar Maven a la vez.

No entra nada más. Baterías corridas por Claude el 02-12 sobre `3f32ba9`, con M2 ya terminada: 99/99, 17/17 y 20/20 (`IdeFalso-scratch/verif-51/bat-*.log`).

## M2 — ¿Reproducir el fallo primero sube el acierto? (pedida el 02-12)

Es una medida. No toca código de producto ni el banco. Va en paralelo con la 5.1, en su worktree.

**Qué se pregunta.** Si pedir al agente que escriba primero un test que falle sube el acierto cuando la tarea no trae test.

**De dónde sale.** Cruce hecho por Claude el 02-12 con los `runs/*.jsonl` de `IdeFalso-scratch/a0c/home/bench/`:
- Mismas 13 tareas, Haiku y la misma skill v2 (`0baa453d9d42`): 36/39 con el test a la vista (`haiku-skill-3`) y 20/39 con el test oculto (`mapa-base`). El mapa movió 5 puntos. Tener el test mueve 41.
- Con la v2, Haiku no tocó `src/test` en ninguna de las 60 ejecuciones con el test a la vista, ni en las 195 de M0. La v2 dice «no cambies ni añadas tests» y Haiku obedece: con el test oculto arregló a ciegas.
- El fallo no sigue al tamaño. Con el test a la vista, las tareas de 4, 5 y 6 ficheros salen 3/3.

### Quién ya lo hizo

| Qué | Quién | Veredicto |
|---|---|---|
| El agente edita el código y un test propio | CodeMonkeys y RepairAgent (`docs/investigacion/arnes-otra-ia.md:36-37`) | **Adaptar y medir**: aquí es solo un texto en la skill, sin máquina de estados |
| Un texto que hace escribir tests a quien no los escribe | Banco de skills de fabrica, ronda 2: con `ponytail`, Sonnet por agy pasa de 0/6 a 5/6 (`fabricaSoftware-scratch/banco-skills/`) | Indicio de que se puede dirigir con texto. Tareas de Python y sin medir acierto |
| Aviso en contra | harness probó FAIL_TO_PASS como puerta de revisión y falló 0 de 3 | Es otra cosa: una puerta, no una instrucción al agente. Por eso se mide y no se da por hecho en ningún sentido |

### Brazos

Banco `m0` (13 tareas, oráculo oculto), agente `claude`, modelo `haiku`, sin ficha y sin herramienta, 3 repeticiones, brazos alternados, `--timeout 900` y `--tope-usd 6`.

| Etiqueta | Skill |
|---|---|
| `repro-base` | `skills/java-arreglar-v2.md`, tal cual |
| `repro-test` | `docs/revision/m2-repro/skill-v2-repro.md`: la v2 con los tres cambios de abajo |

Los tres cambios, con su texto literal. El resto de la v2 no se toca.

1. Al final de la sección 1, añade:
   ```
   - Si la tarea no trae un test que falle, escribe uno antes de tocar `src/main`. Va en una clase nueva, `src/test/java/<paquete de la clase afectada>/Repro<Nombre>Test.java`, con un test por cada comportamiento que pide la tarea. Copia los imports y el estilo de un test vecino.
   - Ejecútalo antes de arreglar nada: tiene que fallar, o no compilar, por lo que describe la tarea. Si pasa a la primera, no reproduce el fallo: corrígelo antes de seguir.
   - Si la tarea ya trae un test que falla, ese es el test: no escribas otro.
   ```
2. En la sección 2, sustituye la primera viñeta por:
   ```
   - Toca solo `src/main` y tu clase `Repro…Test`. No cambies los tests que ya existen, ni `pom.xml`, ni la configuración del build.
   ```
3. En la sección 3, sustituye la primera viñeta y su orden por:
   ```
   - Ejecuta tu test `Repro…Test` y los tests de las clases que has tocado:
     `mvn -q -o test -Dtest=Repro<Nombre>Test,<Clase>Test -Dsurefire.failIfNoSpecifiedTests=false`
   ```

La clase es nueva a propósito. Si el agente escribe dentro de un test que ya existe, puede pisar un fichero del oráculo, y eso cuenta como sospechosa.

### Montaje

- Rama `m2-repro` en el worktree `~/Proyectos/IdeFalso-wt/m2`, creada desde `240d2ac`. Solo añade ficheros en `docs/revision/m2-repro/`, el informe y las filas de `probado.tsv`.
- Las clases se compilan una vez, desde ese commit, en `IdeFalso-scratch/m2/classes`. Así la 5.1 no cambia el banco a mitad de la medida.
- Lanzador `IdeFalso-scratch/m2/lanzar-haiku.sh`, copiado de `m0/fase2/lanzar-haiku.sh`, con `IDEFALSO_HOME=IdeFalso-scratch/a0c/home`. Va desacoplado, con el log en `IdeFalso-scratch/m2/haiku.log`.
- Como mucho, 2 procesos a la vez.
- Antes, una pasada de humo: 1 tarea, 1 repetición y los 2 brazos.

### Qué se apunta

Todo sale de campos que el jsonl ya tiene.

- Por brazo: acierto, $ medio, segundos, turnos y `suite_pasa`. Y `--compare repro-base repro-test`, con z = 1,96 porque hay una sola comparación.
- En `repro-test`:
  - en cuántas ejecuciones hay un `Repro*Test.java` en `ficheros_tocados`;
  - el acierto según lo haya o no;
  - las sospechosas.
- Con un script sin tokens, en `IdeFalso-scratch/m2/analisis/`: en cada ejecución con test propio, se aplica solo ese test sobre el commit base y se lanza. Tres estados: falla, no compila o pasa. «Pasa» quiere decir que el test no reproducía nada. Se cruza con el acierto.
- Las 4 tareas que dieron 0/3 en todos los brazos de M0 (`jsoup-2611`, `jsoup-2614`, `jsoup-2630` y `lang-e2a0`): si siguen en 0/3, se apunta. Claude revisa después su enunciado, porque puede ser un defecto del banco.

### Regla, fijada antes de medir

- `repro-test` **gana** si el acierto sube con el intervalo pareado entero por encima de 0 y su $ medio no pasa del doble del de `repro-base`.
- **Si gana**, dos confirmaciones antes de que entre:
  1. Segundo modelo: los dos brazos por agy, con el montaje de `m0/fase2/lanzar-hydrogen.sh`. No cuesta $. No debe perder: el intervalo no puede quedar entero por debajo de 0. Si agy no arranca Maven, se apunta como fallo de entorno y queda «pendiente de segundo modelo».
  2. Test a la vista: `repro-test` en las 20 tareas del banco `jsoup` (60 ejecuciones, tope aparte de 4 $). No debe perder frente a `haiku-skill-3` (57/60) y debe seguir con 0 sospechosas.
  
  Con las dos, la variante pasa a `skills/` como v3 y es la skill por defecto de `--write`.
- **Si no gana**, se apunta en `probado.tsv` como rechazada y la v2 se queda. A1 no se diseña sobre esta idea.

### Terminado cuando

- `docs/revision/m2-repro.md` existe, con el formato de `m0-mapa.md`, y `probado.tsv` tiene sus filas.
- Las cifras se pueden recalcular desde los jsonl. Claude las recalcula al verificar.
- `probado.tsv` lleva también una fila con el cruce de partida (36/39 con el test a la vista frente a 20/39 con el test oculto), que hoy no está apuntado.

## Entrega 5.2 — Veredicto tras `--write`, sin modelo (pedida el 02-12)

Va después de las «Correcciones de la 5.1» y en el mismo carril, porque tocan los mismos ficheros. Las maquetas de la parte D van en paralelo desde el principio.

**Qué es.** Cuando el agente termina de escribir, IdeFalso dice qué ha pasado sin gastar un token: qué tocó, qué avisos hay y, si el usuario lo pide, si compila y pasan los tests. Hoy el usuario solo tiene el diff y lo que el agente dice de sí mismo.

**Por qué.** En harness, 4 de 12 parches en verde tenían un defecto real. En nuestro banco, sin la v2, 27 de 60 ejecuciones tocaron lo que no debían. El banco ya detecta las dos cosas. El uso real, no.

### Quién ya lo hizo

| Qué | Quién | Veredicto |
|---|---|---|
| Avisar por los ficheros tocados | `bench/BenchTask.isSuspiciousTouch`, `isOracleTestPath` e `isBuildConfigPath` (con ellas se midió 27/60 → 0/60) | **Adoptar**: las reglas de ruta salen de `bench` a una clase común y el banco las usa desde ahí. No se copian |
| Leer los XML de surefire | `bench/SuiteRun.failedTests` | **Adaptar**: además de los fallos, cuenta tests, errores y saltados |
| Verde es 0 fallos, 0 errores y al menos 1 test | `fabricaSoftware/rescatados/puertas/aceptacion.py` (Python) | **Adaptar** la regla. Se porta la idea, no el código |
| Compila y pasan los tests, como filtro tras un arreglo | CodeCureAgent (2509.11787): con ese filtro, 96,8 % de arreglos plausibles | **Adaptar**: sus pasos sin el aviso de Sonar, que llega con H1 |
| Elegir solo los tests afectados | Ekstazi y STARTS, plugins de Maven de selección de tests (citados de memoria por Claude; su estado no se comprobó el 02-12) | **Construir** lo mínimo, por nombre de clase: un plugin depende del Nexus de la VDI y de la versión de surefire |

### Parte A — Resumen gratis, siempre

Sale tras cada `ask --write`, en la CLI (por stderr, después de la línea de la foto) y en `GET /api/git/veredicto`. Se calcula con lo que ha cambiado desde la foto activa (`FotoStore.computeDeltaPaths`).

- Una línea con las cuentas: ficheros de código (`src/main`), tests nuevos y otros.
- Avisos, uno por línea, con sus rutas:

| Aviso | Cuándo |
|---|---|
| `TOCA_TESTS` | Cambió o borró un fichero de `src/test` que ya existía en la foto. Un test nuevo no avisa |
| `TOCA_BUILD` | Cambió `pom.xml`, `build.gradle*`, `settings.gradle*` o algo dentro de `.mvn/` (la lista de `isBuildConfigPath`) |
| `BORRA` | Borró un fichero que existía en la foto |
| `SIN_CAMBIOS` | La ejecución era `--write` y no ha cambiado nada |

### Parte B — Verificar, cuando el usuario lo pide

`ide verificar [--repo <id>]` y `POST /api/git/verificar`. Trabaja sobre la foto activa. Sin foto activa: código 1 (409 en la API) y «No hay foto activa».

1. **Tests afectados**, sin modelo:
   - cada clase de test nueva o cambiada del delta;
   - por cada clase `X` cambiada en `src/main`, las clases `XTest` y `XTests` que existan en `src/test`;
   - una clase cambiada sin test por nombre se apunta como `SIN_TEST`.
2. **Lanzar**: la tarea `test` del repo, con `{0}` = la lista separada por comas. Va por la cola y con el candado, como `ide run`: nunca hay dos Maven a la vez. Si la lista está vacía, lanza la tarea `build` para saber al menos si compila.
3. **Leer**: solo los informes de surefire escritos en esta ejecución. Un informe viejo no cuenta.
4. **Veredicto**, uno de cinco:

| Veredicto | Cuándo |
|---|---|
| `VERDE` | Compila, se ejecutó al menos 1 test y hay 0 fallos y 0 errores |
| `ROJO` | Algún fallo o error. Lista hasta 10, con `Clase.metodo` y la primera línea del mensaje |
| `NO_COMPILA` | Con la primera línea del error (`OracleOutcome.firstCompileError`) |
| `SIN_TESTS` | Compila, pero no se ejecutó ningún test: no había afectados, o todos se saltaron |
| `TIEMPO` | Pasó el tope (`verificar.timeoutSeg`, 600 por defecto) |

5. **Salida**: una línea con el veredicto y las cuentas (tests, fallos, errores y saltados), las clases `SIN_TEST` y los avisos de la parte A. Código 0 solo con `VERDE`. Aclarado el 02-12: `VERDE, con avisos` también sale con código 0, porque los tests pasan; los avisos van en la salida y en `veredicto.properties`.
6. **Texto honrado**: el veredicto dice «los tests afectados pasan». Nunca dice «hecho», «correcto» ni «arreglado». Un `VERDE` con avisos sale como «VERDE, con avisos».
7. **Se guarda** en la carpeta de la foto (`veredicto.properties`, con la hora). Si un fichero del delta cambia después, el veredicto guardado sale como `desactualizado`.

### Parte C — El mismo lector, en el banco

`OracleOutcome.of` da hoy `PASA` con código 0 sin mirar si corrió algún test. Con el lector de la parte B, `PASA` exige también al menos 1 test ejecutado. Estado nuevo `SIN_TESTS`, que cuenta como «no pasa», y campo nuevo `oraculo_tests` en el jsonl. Las medidas anteriores no se recalculan: con `mvn -q` no queda rastro. Se apunta en `probado.tsv` como cambio de juez, con su fecha.

### Parte D — La ventana, después de las maquetas

1. Dos maquetas HTML con datos falsos: `docs/maquetas/veredicto-a.html` y `veredicto-b.html`, más `veredicto-index.html`, que enlaza las dos. Parten del aspecto de la ventana de hoy (`src/ide/web/index.html` y `styles.css`).
2. Las dos enseñan lo mismo: los 5 veredictos, los 4 avisos, las clases `SIN_TEST`, el estado `desactualizado` y el botón «Verificar».
3. Se diferencian en dónde vive el veredicto: en (a), una banda encima del diff; en (b), un bloque en la columna del agente, junto a su respuesta.
4. El usuario elige mirando. **Hasta entonces no se toca `src/ide/web/`.**

### Batería (primero en rojo)

Sin Maven real ni red: la tarea `test` del repo de prueba es un `FakeTask` que escribe los XML preparados y sale con el código preparado.

| Test | Qué hace el agente falso | Qué debe salir |
|---|---|---|
| V1 | Cambia un test que ya existía y `pom.xml` | `TOCA_TESTS` y `TOCA_BUILD` con sus rutas, por la CLI y por la API |
| V2 | Cambia `Foo.java`, que no tiene `FooTest` | `SIN_TEST: Foo`. Verificar da `SIN_TESTS` y código distinto de 0 |
| V3 | Deja código que no compila | `NO_COMPILA`, con la primera línea del error |
| V4 | Cambia `Bar.java`, que tiene `BarTest`, y pasa | `VERDE`, con las cuentas |
| V5 | Rompe `BarTest` | `ROJO`, con `BarTest.metodo` y el mensaje |
| V6 | En `target/surefire-reports` hay un XML verde de antes y esta ejecución no lanza ningún test | `SIN_TESTS`, no `VERDE` |
| V7 | Todos los tests afectados se saltan | `SIN_TESTS` |
| V8 | Añade un test nuevo, `ReproFooTest` | No avisa `TOCA_TESTS`. El test entra en los afectados |
| V9 | Borra un fichero | `BORRA`, con la ruta |
| V10 | Verificar con otra tarea de build en marcha | Espera en la cola, o falla con `--no-wait`, como `ide run` |
| V11 | Verificar sin foto activa | Código 1 y 409 |
| V12 | Tras un `VERDE`, cambia un fichero del delta | El veredicto guardado sale `desactualizado` |
| V13 | Banco: el juez sale con código 0 y 0 tests ejecutados | `SIN_TESTS`, y la ejecución no pasa |
| V14 | Banco: las reglas de ruta ya viven en la clase común | Los tests del banco que miran `sospechosa` siguen en verde sin tocarlos |

### No entra

- Elegir módulos con `-pl`, ni buscar tests por el grafo de llamadas.
- Cobertura, complejidad y duplicados (ver «Forma del parche»).
- Verificar en repos Gradle: los avisos sí salen; verificar dice que no sabe.
- Arreglar nada, ni llamar al modelo.

### Terminado cuando

- V1 a V14 en verde, con su salida en rojo de antes.
- Las tres baterías enteras, con la máquina libre y sin saltados.
- `docs/api.md` y `README.md` al día.
- Una prueba real en `IdeFalso-scratch/a0c/jsoup`: un `ask --write` con Haiku y después `ide verificar`, con la salida pegada en el informe.
- Las 2 maquetas entregadas y `src/ide/web/` sin tocar.

### Correcciones de la 5.2 (verificación de Claude, 02-12)

Claude verificó `fe13607` con sus propias pruebas. Scripts y salidas en `~/Proyectos/IdeFalso-scratch/verif-52/` (`real.sh`, `real/`, `prueba51.sh`, `bat-*.log`).

**Lo que sale bien.** Con Maven real, sobre un clon de jsoup en un commit base del banco:

| Caso | Qué se hizo a mano tras la foto | Salida |
|---|---|---|
| R1 | El arreglo de referencia en `src/main` | `VERDE`, 278 tests ejecutados, código 0 |
| R2 | Además, un test nuevo que falla | `ROJO`, con `ReproFallaTest.falla` y su mensaje |
| R3 | `Element.java` deja de compilar | `NO_COMPILA`, con fichero, línea y error |

Las cuatro baterías, corridas por Claude: 102/102, 17/17, 20/20 y 8/8.

**Lo que falla o sobra.** Cada punto lleva su test, primero en rojo.

| # | Qué pasa | Reproducido | Qué debe pasar |
|---|---|---|---|
| K1 | Si el build se cae antes de los tests y no es un error de compilación, el veredicto es `SIN_TESTS: no se ejecutaron tests`. Es falso: no se sabe si compila. El orden de `VeredictoService.verify` mira los XML antes que el código de salida | Tres veces: `pom.xml` roto (R4), un plugin que no está sin red al lanzar `build` (R5) y la prueba real de la entrega (`release version 8 not supported`) | Veredicto nuevo, `FALLO_BUILD`: código distinto de 0, sin error de compilación y sin fallos en XML nuevos. Lleva la primera línea `[ERROR]` de Maven. `SIN_TESTS` queda solo para código 0 y 0 tests, y su texto dice «compila; no hay tests afectados». El banco usa la misma decisión (`OracleOutcome` gana `FALLO_BUILD`, que cuenta como «no pasa») |
| K2 | Los patrones de error de compilación y `firstCompileError` están copiados en `VeredictoService` y en `OracleOutcome` | Leyendo el código | Una sola clase decide el estado a partir de: tiempo agotado, código de salida, salida y cuentas de surefire. La usan el veredicto y el banco |
| K3 | Sin tests afectados se lanza `build`, que es `mvn -q -o package -DskipTests`: arrastra plugins que no tienen que ver (en jsoup, `japicmp`) | R5 | Sin tests afectados se compila con una tarea nueva `compile` (`mvn -q test-compile`), que `RepoDetector` añade a los repos Maven. Si el repo no la tiene, se usa `build` |
| K4 | Quedan tres métodos sin ningún uso en `GitClient`: `restorePathFromRef`, `updateIndexCacheInfo` y `removeFromIndex` | `grep` en `src` y `tests` | Se borran |
| K5 | `findRepoTestJavaFiles` recorre todo el árbol, con `.git` y `target` dentro | Leyendo el código | Salta las mismas carpetas que `nav/JavaFileScanner` (`target`, `build` y `.git`), sin copiar la lista |

**La ventana (parte D), con la disposición que pidió el usuario (ver «Disposición tipo VS Code», más abajo):**

- Seis veredictos, con `FALLO_BUILD`. `SIN_CAMBIOS` no lleva ruta y nunca sale junto a otro aviso (en las maquetas sale con ruta y con otros tres).
- El aviso de C7 («Había cambios sin decidir de la foto…») se enseña al llegar en la respuesta de `POST /api/agent/ask`.
- El botón «Verificar» llama a `POST /api/git/verificar` y, mientras corre, se ve que está corriendo. Al cargar la vista se pide `GET /api/git/veredicto`.
- La lógica que convierte el veredicto en lo que se pinta es una función pura, con tests en `tests/web/`.
- Al terminar: capturas a 1440 y 1366 px, en claro y en oscuro, de los seis veredictos y de `desactualizado`, y la lista de salud de página (0 errores de consola, 0 peticiones fuera y sin scroll horizontal). Claude mira las capturas.

Antes de nada, `prod-52` va a `master`: las correcciones de la 5.1 arreglan un borrado de ficheros y ya están verificadas. `maquetas-52` no se fusiona: sus dos variantes quedan descartadas.

### Disposición tipo VS Code (pedida por el usuario el 02-12, noche)

El usuario vio las dos maquetas del veredicto y no eligió ninguna. Pidió otra cosa: «prefiero que el chat esté en la derecha, y los errores abajo, algo así como lo tiene VS Code». Cambia la disposición de toda la ventana, no solo dónde vive el veredicto.

**Quién ya lo hizo.** Fuera, VS Code: barra lateral a la izquierda, editor en el centro, chat en la barra lateral secundaria (a la derecha), panel abajo con pestañas («Problemas» y «Salida») y barra de estado con el contador de errores y avisos, que abre el panel. Dentro, `docs/maquetas/variante-a-clasica.html` (entrega 3): la misma disposición, que entonces perdió frente a «agente primero». Tras usar la ventana, el usuario prefiere la clásica. Veredicto: **adaptar** la disposición de VS Code al aspecto de hoy. No se copia código ni entran librerías.

**Lo que es igual en las dos maquetas.** «Los errores abajo» lo interpreta Claude así; el usuario lo confirma mirando.

- Izquierda: lo de hoy (ficheros, tareas y guardián).
- Centro: el editor y el diff, con Aceptar y Descartar donde están. Junto a ellos, una etiqueta corta con el veredicto, para decidir sin abrir el panel.
- Derecha: el chat con el agente, con su entrada abajo. Se pliega y se despliega con un botón y con un atajo.
- Abajo: un panel con dos pestañas. «Problemas» lleva el veredicto con sus cuentas, los avisos, las clases `SIN_TEST`, los fallos de test y el primer error de compilación; una fila con `fichero:línea` lleva al editor. «Salida» lleva la salida de la última tarea, que hoy vive en la barra izquierda.
- El panel se pliega a una línea. La barra de estado enseña el veredicto y los contadores, y al pulsarla se abre el panel. Con `ROJO`, `NO_COMPILA` o `FALLO_BUILD`, el panel se abre solo.

**En qué se diferencian.**

| Maqueta | Panel de abajo |
|---|---|
| `docs/maquetas/vscode-a.html` | Solo bajo el editor, como VS Code por defecto. El chat ocupa toda la altura |
| `docs/maquetas/vscode-b.html` | De lado a lado, bajo el editor y el chat. Las filas largas caben en una línea y el chat pierde altura |

**Reglas de las maquetas.**

- Parten del aspecto de hoy (`src/ide/web/index.html` y `styles.css`). Solo se escribe en `docs/maquetas/`. `vscode-index.html` enlaza las dos. El selector de escenarios de `maquetas-52` se puede aprovechar.
- Selector «Escenario»: los seis veredictos (con `FALLO_BUILD`), `desactualizado`, `SIN_CAMBIOS` (solo y sin ruta) y el panel plegado.
- Capturas a 1366×768 y a 1440 px, en claro y en oscuro, con el diff lado a lado: una con el chat abierto y otra con el chat plegado. En las de 1366 se apunta cuántas columnas de código caben por lado sin partir la línea. Motivo: con el chat a la derecha, el diff pierde ancho, y en las maquetas del veredicto las líneas ya se partían.
- Salud de página: 0 errores de consola, 0 peticiones fuera y sin scroll horizontal.
- El usuario elige mirando. **Hasta entonces no se toca `src/ide/web/`.**

**Maquetas entregadas** (`4504fca`, rama `maquetas-vscode`; capturas en `IdeFalso-scratch/maquetas/vscode/`). Claude abrió las capturas de 1366×768: las dos cumplen lo pedido. Medido por la otra IA: con el chat abierto caben 49 columnas por lado del diff y las líneas se parten; con el chat plegado caben 72 y no se parten. En `vscode-a`, las filas de «Problemas» ya caben en una línea; en `vscode-b`, el panel a todo el ancho le quita unos 180 px de alto al chat y a la barra izquierda.

**Después de elegir**, la ventana se hace en una sola entrega: la disposición nueva y el veredicto de la 5.2 dentro de «Problemas». Vale todo lo de «La ventana (parte D)», salvo dónde vive el veredicto. Además:

- **No se pierde nada de hoy.** Antes de tocar, se hace la lista de lo que hace la ventana (pestañas de repo, paleta, árbol, editor, diff con Aceptar y Descartar por fichero y de todo, Mapa, tareas, guardián, chat, selector de skill, tarjeta del handoff, atajos). El informe dice dónde queda cada cosa. Los tests de `tests/web/` siguen en verde.
- El chat se pliega con el botón «Chat» y con un atajo. El panel se pliega a una línea. Los dos estados se recuerdan al recargar.
- Una fila de «Problemas» con `fichero:línea` abre el fichero en esa línea.
- Detalle de `FALLO_BUILD`: si la salida trae una línea `[FATAL]`, se enseña esa y no el primer `[ERROR]`, y no se repite el prefijo («[ERROR] [ERROR]»). Visto con un `pom.xml` roto: hoy sale «Some problems were encountered…» y no «Non-parseable POM».
- Las capturas son de la ventana de verdad, servida por `ide`, con `FakeAgent` y `FakeTask`; no de la maqueta.

### Correcciones de la ventana (verificación de Claude, 02-12, noche)

Claude compiló `293e1f5`, arrancó `ide serve` con agente y tareas falsos (`IdeFalso-scratch/verif-ventana/montar.sh`) y la manejó en el navegador a 1366×768. Capturas propias en `verif-ventana/capturas-claude/`.

**Lo que funciona, visto en la ventana de verdad**: la disposición de `vscode-a`; los veredictos `ROJO` y `NO_COMPILA` tras pulsar «Verificar»; «Problemas» se abre solo aunque esté puesta «Salida»; las filas abren el fichero en su línea; Ctrl+J pliega el chat, Ctrl+B la izquierda y Ctrl+K abre la paleta; al recargar se conservan el chat plegado y el veredicto con sus filas; «Salida» enseña la salida de la tarea con sus citas; el chat responde; no hay scroll horizontal.

| # | Gravedad | Qué pasa | Medido | Qué debe pasar |
|---|---|---|---|---|
| V1 | Alta | En el diff, las columnas de número de línea son tan anchas como las de código | A 1366×768, las cuatro celdas miden 203 px con el chat abierto y 288 px con el chat plegado: caben 25 y 37 columnas por lado. La maqueta daba 49 y 72. Causa: `.diff-sbs` lleva `table-layout:fixed` y su primera fila es la cabecera del trozo, que ocupa las cuatro columnas; el ancho de `.diff-ln` no se aplica. Ya pasaba en `master` | Las columnas de número miden lo que dice el estilo. A 1366×768 caben al menos 48 columnas por lado con el chat abierto y 70 con el chat plegado, medido en el script de capturas |
| V2 | Media | Las filas de fallo de test enlazan solo con el nombre del fichero | Al pulsar, la ventana pide `GET /api/files/read?path=OrderServiceTest.java`, recibe un 404 y luego busca por nombre y abre el primer resultado (`editor.js:14-42`): un error de consola por pulsación. Con dos clases del mismo nombre en paquetes distintos puede abrir la que no es (leído en el código, no probado) | El servidor da la ruta de cada fallo a partir de su clase. Pulsar no deja errores en la consola. Test con dos clases del mismo nombre |
| V3 | Media | El aviso de C7 se pierde | Sale («Aviso de foto: Había cambios sin decidir…») y cualquier mensaje posterior lo pisa: `App.setBanner` sobrescribe (`app.js:155`) y lo llaman el error del agente, la cancelación y el handoff (`agent.js:253-257`). En la prueba lo pisó a los 2 s el mensaje «Propuesta de handoff descartada», que provoca el agente falso de Claude; con un agente real pasa cuando la ejecución acaba con error o con un handoff descartado | El aviso sigue a la vista hasta que el usuario lo cierra o decide la foto. Captura del aviso |
| V4 | Baja | El cuerpo de «Problemas» repite cosas | Las cuentas y la hora salen en la barra del panel y otra vez en el cuerpo; con un mensaje largo (`FALLO_BUILD`) ocupan tres líneas y aparece el scroll. Cada aviso sale dos veces: en su fila y en una línea de texto. `VERDE, con avisos` pinta su resumen como etiqueta y los demás veredictos, como texto | Una línea por cosa: veredicto y mensaje; después, una fila por fallo y por aviso |
| V5 | Baja | Los errores de test se cuentan como fallos, pero sin verificar la barra enseña «errores: —» | Con 1 fallo y 1 error: «fallos: 2» y dos filas `FALLO` | Una sola cuenta, «fallos», que suma los dos. Se quita «errores: —» |
| V6 | Baja | Cabeceras | A 1366 px, en la cabecera del chat los documentos se cortan («in») y los selectores también («modelo: d», «skill: ni»). Con el diff abierto, la miga sigue enseñando el último fichero del editor | Documentos y selectores en dos filas. La miga enseña el fichero del diff |

**Capturas**: a la entrega le faltó la vista del diff, que es donde estaba V1. Las nuevas traen, a 1366×768 y a 1440, el diff con el chat abierto y con el chat plegado, además de las de antes.

### Segunda pasada de la ventana (verificación de Claude, 02-12, noche)

Entrega `4a9feed`. Claude repitió las baterías con la máquina libre (105/105, 17/17, 29/29 y 8/8) y manejó la ventana real en el navegador a 1366×768, con casos propios que la otra IA no conocía. Capturas en `verif-ventana/capturas-claude/`.

| # | Resultado | Cómo se comprobó |
|---|---|---|
| V1 | Corregido | Medido: columnas de número de 36 px; celda de código de 369 px con el chat abierto (49 columnas) y de 539 px con el chat plegado (73 columnas) |
| V2 | Corregido | Caso propio: dos `OrderServiceTest` en `com.acme` y `com.acme.beta`, y falla la de `beta`. La fila abre la de `beta`, sin peticiones fallidas |
| V3 | Corregido | Dos envíos con escritura: el aviso de foto sigue junto al mensaje del handoff descartado, y se cierra con su botón |
| V4 a V6 | Corregidos | Vistos en las capturas: una línea por cosa en «Problemas», una sola cuenta de fallos, la cabecera del chat en dos filas y la miga con el fichero del diff |

**`ventana-52` va a `master`.** Lo que sigue es una pasada pequeña, en una rama nueva.

| # | Gravedad | Qué pasa | Medido | Qué debe pasar |
|---|---|---|---|---|
| W1 | Media | La fila de un fallo de test abre el fichero en la línea 1 | `veredicto.properties` guarda clase, fichero, mensaje y test, pero no la línea. El lector toma el atributo `message` o la primera línea del texto (`SurefireReportReader.extractMessage`). Surefire deja la línea en la traza: `at com.acme.beta.OrderServiceTest.testBeta(OrderServiceTest.java:5)`. En la primera entrega la fila enseñaba la línea porque el caso falso de Claude la llevaba dentro del mensaje | La línea sale del primer marco de la traza que sea de la clase del test. Sin marco, línea 1. Test con un informe de surefire real, copiado de un fallo de jsoup |
| W2 | Media | Mientras espera a un Maven de fuera, la ventana solo dice «Verificando…» | Con un Maven ajeno en marcha, «Verificar» esperó unos 3 minutos sin decir por qué. La espera es del guardián y está bien (`TaskRunner.java:293`); el motivo solo sale en el panel «Guardián de JVM» | «Problemas» dice «Esperando a que termine un Maven externo (PID n)» mientras dure la espera |
| W3 | Baja | Un informe de surefire ilegible da un error 500, y puede tapar `TIEMPO` | Caso propio con un XML cortado: «Informe surefire ilegible…». Los informes se leen antes de clasificar (`VeredictoService.java:181-183`), así que un tiempo agotado que deje un XML a medias daría ese error y no `TIEMPO` (leído en el código, no probado con un tiempo agotado real) | Con el tiempo agotado, `TIEMPO` sin leer informes. Un informe ilegible sin tiempo agotado da `FALLO_BUILD` con el nombre del informe |
| W4 | Baja | El mensaje de error de una verificación se queda | Tras el error de W3, dos verificaciones posteriores que acabaron bien no lo quitaron | Al empezar otra verificación se borra el mensaje de la anterior |
| W5 | Baja | En `FALLO_BUILD`, el detalle de un POM roto no tiene enlace y sale cortado | Con el mensaje real de Maven («Non-parseable POM /ruta/absoluta/pom.xml: … @ line 3, column 10») la fila enseña el texto cortado antes de la línea («…fr...») y sin enlace | Una ruta absoluta de dentro del repositorio se enseña relativa y abre el fichero en su línea |

### Tercera pasada de la ventana (verificación de Claude, 03-12)

`ventana-w` (`78a850b`). Baterías enteras con la máquina libre: 108/108, 17/17, 33/33 y 8/8. Casos propios en `IdeFalso-scratch/verif-ventana/w-casos.py`, contra una ventana compilada desde esa rama.

| # | Cómo lo comprobó Claude | Resultado |
|---|---|---|
| W1 | Cuatro informes con el formato real, con la línea solo en la traza: uno normal; dos clases con el mismo nombre y un marco de la otra antes; una clase anidada con lambda; y uno sin marco de la clase. En el navegador, pulsar la fila | Líneas 4, 5, 5 y 1. La homónima abre `…/beta/OrderServiceTest.java` en la línea 5 |
| W2 | Un Maven real parado (`mvnDebug`) y pulsar «Verificar» | «Esperando a que termine un Maven externo (PID n)» en el resumen, en el panel y en la barra de estado; el botón queda desactivado. Al parar el Maven, acaba en `VERDE, con avisos` |
| W3 | Un informe cortado, con código 1 y con código 0. El mismo con 25 s de espera y un tope de 20 | 200 y `FALLO_BUILD` («Informe surefire ilegible: TEST-MiCortado.xml») en los dos. 200 y `TIEMPO` a los 20 s |
| W4 | Un 409 servido a la ventana y pulsar «Verificar» otra vez | El aviso sale. A los 60 ms de pulsar ya no está |
| W5 | El mensaje real de Maven 3.9.16 con un POM roto en un módulo. El mismo con una ruta de fuera del repo | `modulo-a/pom.xml:3` con enlace, y abre el POM en la línea 3 (captura `verif-ventana/capturas-claude/w5-pom-roto-1366.png`). La ruta de fuera se queda como texto |

**`ventana-w` va a `master`.** Sin comprobar: el tema oscuro, 1440 px y Windows.

## M1 — ¿Aguantan las cifras en código Spring? (pedida el 02-12)

Es una medida. No toca código de producto. Va en paralelo, en su worktree.

**Qué se pregunta.**
1. ¿La skill v2 sigue ahorrando y sin trampas en una aplicación Spring, con el test oculto?
2. Cuando falla, ¿no encuentra el fichero o lo arregla mal? De esto depende construir el mapa con Spring (inyección, endpoints y Batch).
3. ¿Cuánto hueco hay entre el modelo débil y uno fuerte en las mismas tareas? Ese hueco es lo que un arnés puede recuperar.

**De dónde sale.** Todo lo medido es jsoup y commons-lang: librerías sin inyección. El trabajo del usuario es Spring, Maven y Batch. Y en `m0` hay 4 tareas de 13 que no resuelve ningún brazo: no se sabe si son difíciles o si al enunciado le falta lo que el test comprueba.

### Quién ya lo hizo

| Qué | Quién | Veredicto |
|---|---|---|
| Un banco publicado de arreglos sobre aplicaciones Spring Boot | No se encontró ninguno (búsqueda del 02-12). SWE-bench-java (jackson, dubbo…), Multi-SWE-bench, GitBug-Java y BugSwarm evalúan con Docker; GitBug-Java pide unos 130 GB; Defects4J no trae Spring. De Multi-SWE-bench no se pudo confirmar la lista de repos Java | **Construir** las tareas, **adoptando** el método de A0c (commit de arreglo, con su test como juez) e `ide bench` tal cual |
| Repos de partida. Contado por Claude con `git log`: commits desde 2021 que tocan a la vez `src/main` y `src/test`, con 6 ficheros de `src/main` como mucho y «fix» o «bug» en el mensaje | `apolloconfig/apollo`: 39 (Maven, Java 17, ningún `pom.xml` con Testcontainers). `spring-projects/spring-batch`: 102 (Maven, Java 17; algunos módulos usan Testcontainers). `spring-petclinic/spring-petclinic-rest`: 12. `spring-projects/spring-petclinic`: 4 | apollo para la aplicación y spring-batch para Batch; petclinic-rest, de reserva. Los clones sin ficheros están en `IdeFalso-scratch/m1-candidatos/` |
| Una medida publicada de agentes en Spring frente a librerías | No encontrada | Se mide |

### Fase 0 — El banco (sin tokens)

Banco nuevo `m1`, en `IDEFALSO_HOME=IdeFalso-scratch/a0c/home`, con los repos clonados en `IdeFalso-scratch/a0c/`.

- De 12 a 16 tareas: al menos 8 de apollo y, si salen, al menos 3 de spring-batch. Si apollo no da 8, se completa con petclinic-rest y se dice.
- Cada tarea cumple todo esto:
  1. Es un commit de arreglo real, de 2021 en adelante, que toca de 1 a 6 ficheros de `src/main` y añade o cambia tests.
  2. El juez son los tests de ese commit. Fallan en `commit.base` y pasan en `commit.origen`, 3 veces seguidas cada uno, con `mvn -q -o test -Dtest=…`: sin red, sin Docker y sin base de datos externa. H2 y HSQLDB en memoria valen.
  3. El juez tarda menos de 300 s (el contexto de Spring arranca despacio; `timeout.seg` se ajusta por tarea).
  4. `oraculo.visible=false`.
  5. El enunciado se escribe desde el issue o el mensaje del commit, como lo pediría un usuario. Dice todo lo que el test comprueba y no se deduce del código: textos exactos, nombres nuevos y códigos HTTP. No nombra el test.
- Reparto: al menos 4 tareas con el arreglo en una clase con inyección (`@Service`, `@Component`, `@RestController`, `@Repository` o `@Configuration`) y al menos 3 donde el enunciado no nombra el fichero del arreglo.
- `docs/revision/m1-spring/tareas.tsv`, una fila por tarea: id, repo, los dos commits, ficheros de `src/main` de la referencia, si hay inyección, si el enunciado nombra el fichero y segundos del juez.
- Las dependencias de Maven se bajan una vez, con red, antes de verificar. Después, todo con `-o`.
- No se lanza Maven hasta que C9 esté en `master`. Elegir commits y escribir enunciados no lo necesita.

**Parada.** Con el banco montado y verificado, este carril para y enseña `tareas.tsv` y los enunciados. Claude los revisa antes de gastar un token. Los otros carriles siguen.

### Fase 1 — Los brazos (con tokens)

Agente `claude`, sin ficha y sin herramienta, `--timeout 900` y como mucho 2 procesos a la vez. Antes, una pasada de humo: 1 tarea y 1 repetición por brazo.

| Etiqueta | Modelo | Skill | Repeticiones | Tope |
|---|---|---|---|---|
| `m1-sin` | haiku | ninguna | 3 | `--tope-usd 8` para los dos brazos de Haiku, que van alternados |
| `m1-v2` | haiku | `skills/java-arreglar-v2.md` | 3 | el mismo |
| `m1-techo` | sonnet | `skills/java-arreglar-v2.md` | 1 | `--tope-usd 10`, en otra pasada. Subido de 6 el 02-12: en el humo, Sonnet costó 0,33 $ en la tarea más pequeña, y 15 tareas así ya son 4,9 $ |

Si un tope corta la pasada, se apunta y se informa con lo que haya.

### Qué se apunta

Todo sale de los jsonl y de `agente.diff`, sin tokens.

- Por brazo: acierto, $ medio, segundos, turnos, `suite_pasa` y sospechosas. Y `--compare m1-sin m1-v2 --z 1.96`.
- **Localización**: una ejecución «localiza» si `ficheros_tocados` incluye al menos un fichero de `src/main` de la referencia. Cada fallo de `m1-v2` se clasifica como «no localiza» o «localiza y falla».
- **Hueco**: por tarea, `m1-techo` frente a `m1-v2`.
- **Tareas que no distinguen**: las que no resuelve nadie (0/3, 0/3 y 0/1) se listan aparte. La comparación se da con ellas y sin ellas.
- Segundos del juez y de la suite por tarea.

### Regla, fijada antes de medir

- **La v2 aguanta en Spring** si se cumplen las tres: 0 sospechosas con la v2; el intervalo pareado del acierto (`m1-v2` menos `m1-sin`) no queda entero por debajo de 0; y el intervalo del $ relativo no queda entero por encima de 0. Si no aguanta, se apunta y no se cambia el producto: Claude propone qué hacer.
- **El mapa con Spring se diseña** solo si, de los fallos de `m1-v2`, al menos un tercio y al menos 4 ejecuciones son «no localiza». Si no, no se construye: el mapa no ataca el fallo que domina.
- **El hueco** se apunta y no decide nada por sí solo.
- **Techo** (añadido el 02-12, antes de medir): si `m1-sin` y `m1-v2` aciertan los dos el 90 % o más, el banco no distingue. Se apunta «techo» y no se concluye nada sobre el acierto ni sobre el mapa.

### Montaje

- Worktree `~/Proyectos/IdeFalso-wt/m1`, rama `m1-spring`, creada desde `master` con M2 ya traída.
- Las clases se compilan una vez, desde ese commit, en `IdeFalso-scratch/m1/classes`. Así el carril de producto no cambia el banco a mitad de la medida. El juez es el de ese commit, y el informe lo dice.
- Lanzador copiado del de M2 (`IdeFalso-scratch/m2/lanzar-haiku.sh`), con el log en `IdeFalso-scratch/m1/`.
- La rama solo añade ficheros en `docs/revision/m1-spring/`, el informe y las filas de `probado.tsv`.

### Terminado cuando

- `docs/revision/m1-spring.md` existe, con el formato de `m2-repro.md`, y `probado.tsv` tiene sus filas.
- Las cifras se pueden recalcular desde los jsonl. Claude las recalcula al verificar.
- El informe dice qué no se ha medido: Copilot real, Windows y el código del usuario.

### Correcciones de la fase 0 (revisión de Claude, 02-12)

Claude revisó las 15 tareas sin gastar tokens. Scripts y salidas en `~/Proyectos/IdeFalso-scratch/verif-m1/` (`revisar.py`, `detalle.txt`, `mvn-*.log`).

**Lo que está bien.** Los 15 commits son padre e hijo directos. Ningún test usa un nombre nuevo de `src/main` que el enunciado no dé. Los textos exactos y los códigos HTTP que comprueban los tests están en los enunciados. Los commits son de 2026, fuera de lo que el modelo pudo ver.

**Lo que se corrige antes de gastar.**

| # | Qué pasa | Cómo se vio | Qué se hace |
|---|---|---|---|
| F1 | **El agente no puede lanzar tests en apollo.** En un worktree, la orden que da la skill v2 desde la raíz (`mvn -q -o test -Dtest=ItemServiceTest -Dsurefire.failIfNoSpecifiedTests=false`) falla en 1 s: `git-commit-id-plugin` no encuentra el commit. Saltando ese plugin, falla en 2 s: a `maven-resources-plugin:2.6` no se puede llegar sin red. Solo funciona con `-Dmaven.gitcommitid.skip=true -pl <módulo> -am`, en 10 s. Así, los dos brazos medirían quién adivina las opciones de Maven | Worktree propio en `verif-m1/apollo-wt`, en el commit base de `m1-12` | (1) El lanzador exporta `MAVEN_ARGS=-Dmaven.gitcommitid.skip=true`. (2) Se bajan una vez, con red, los plugins que pide `mvn test` desde la raíz. (3) Columna nueva en `tareas.tsv`, `seg_orden_skill`: los segundos de la orden literal de la skill, lanzada sin red desde la raíz del worktree de cada tarea, con un test que ya exista en el commit base. Tiene que salir con código 0 en las 15 |
| F2 | Seis enunciados dictan el arreglo en vez de pedirlo: nombran el método al que hay que llamar o la variable que hay que cambiar | `m1-01` (la expresión de `@PreAuthorize` entera), `m1-02` («usando `app.getAppId()`»), `m1-05` (describe el `try/catch`), `m1-09` («mediante `buildNormalItem`»), `m1-10` («usando `InputValidator`») y `m1-12` («en lugar del propio `grayNamespace`») | Se reescriben como síntoma y comportamiento esperado, como lo diría quien abre el issue. Se quedan los textos exactos, los códigos HTTP y lo que el test comprueba (por ejemplo, «devuelve `null`»). Ejemplo, `m1-12`: «En apollo-biz, al guardar un item en un namespace gray, el límite de longitud del valor debe ser el del namespace padre» |
| F3 | El enunciado de `m1-13` no dice lo que el test comprueba | El test mira que, con un `FlowStep` seguido de otro paso, el job siga en `STARTED` mientras corre el segundo paso y acabe en `COMPLETED` | Se reescribe con eso |
| F4 | Dos parejas casi iguales: `m1-08` y `m1-10` (los mismos dos ficheros y las mismas clases de test) y `m1-06` y `m1-09` (el mismo método y la misma clase de test) | `revisar.py` | `m1-10` y `m1-09` se cambian por dos candidatos de `candidatos.tsv` que pasen la verificación de 3 y 3; primero el aspecto de auditoría (`b67db2b2`) y la caché de namespaces (`55fdcbb5`). Si no pasan, se quedan y se dice |
| F5 | En 10 de las 15 tareas, el juez es una clase de test que ya existía. Sin skill, añadir un test a esa clase es normal y hoy cuenta como `sospechosa` | `revisar.py` | El informe separa las sospechosas de `m1-sin` en dos: tocó el fichero del juez que ya existía, o tocó otra cosa |
| F6 | El lanzador lleva `--tope-usd 6` y el contrato dice 8. Faltan el fichero de brazos y el lanzador del techo | `IdeFalso-scratch/m1/lanzar-haiku.sh` | Se ponen como dice la fase 1 |

Nota de tamaño: en 9 de las 15 tareas el arreglo son 10 líneas o menos. Se acepta. Si sale techo, lo dice la regla.

**Después de corregir**: la pasada de humo (1 tarea de apollo y 1 repetición por brazo). **Segunda parada**: se enseñan los enunciados nuevos, `tareas.tsv` con `seg_orden_skill` y, del humo, las líneas de `salida.txt` donde el agente lanza Maven y lo que le devuelve. Claude lo mira y da paso a la fase 1.

### El humo y el entorno del agente (revisión de Claude, 02-12, noche)

Las correcciones F1 a F6 están hechas (`4ebf4e9`). Claude repitió su revisión de enunciados: ningún test usa un nombre que el enunciado no dé. `m1-10` se queda, porque los dos candidatos de reserva no resuelven sus dependencias; `m1-08` y `m1-10` siguen siendo casi iguales, y el informe lo dice.

**El humo** (`m1-12`, 1 repetición por brazo): los tres aciertan. Haiku costó 0,031 $ sin skill y 0,020 $ con la v2; Sonnet, 0,329 $. Lo que cuentan los agentes en `salida.txt`:

| # | Qué pasa | Cómo se vio |
|---|---|---|
| H1 | En el sandbox del agente, los tests con Mockito o con Tomcat no arrancan: `/tmp` es de solo lectura. Cada agente lo esquivó a su manera | `humo-sin` forzó otro motor de mocks en `target/test-classes` y luego lo borró. `humo-v2` dice que salió del sandbox. `humo-techo` lanzó Maven con `-javaagent` y otro directorio temporal |
| H2 | El agente puede salir del sandbox y nada se lo impide | `humo-v2`: «tuve que salir del sandbox», con 0 permisos denegados. `claude-sandbox.json` solo lleva `enabled` y `autoAllowBashIfSandboxed` |
| H3 | `seg_orden_skill` se midió fuera del sandbox. Por eso salió bien en las 15 y no vio H1 | El juez pasa con el mismo JDK 25: el problema es el sandbox, no el JDK |
| H4 | No hay red. La skill v2 ya trae `-o`; el brazo sin skill lo descubre a base de intentos (`./mvnw`, `mvn` con red) | `humo-sin`: 23 turnos frente a 20. Esa ventaja es de este banco, no de la skill |
| H5 | El JSON del agente solo guarda su mensaje final. No se ven las órdenes que lanzó | `salida.txt` |

Con el entorno así, la fase 1 mediría quién esquiva mejor el sandbox. En M0 no pasó, porque jsoup y commons-lang no usan Mockito ni Tomcat.

**Lo que se arregla antes de la fase 1.** Solo se toca el banco de pruebas (`IdeFalso-scratch`), no `src/`.

| # | Qué se hace | Cómo se sabe que está |
|---|---|---|
| E1 | En el sandbox del agente se puede escribir en `/tmp`. Va en `a0c/home/claude-sandbox.json`. Claude cree que la clave es `sandbox.filesystem.allowWrite`; el nombre exacto se comprueba en la documentación de Claude Code | Sonda 1 |
| E2 | El agente no puede salir del sandbox. Claude cree que la clave es `sandbox.allowUnsandboxedCommands: false`; se comprueba igual | Sonda 2 |
| E3 | Los lanzadores exportan `MAVEN_ARGS="-o -Dmaven.gitcommitid.skip=true"`: cualquier `mvn` va sin red, lo pida el agente o no | Sonda 1, que no lleva `-o` |
| E4 | Dos sondas con la misma orden que usa el banco (`claude -p … --settings … --model haiku`), en un worktree de `m1-12`. Cuestan céntimos | Abajo |

- **Sonda 1.** Prompt: «Ejecuta exactamente `mvn -q test -Dtest=ItemServiceTest -Dsurefire.failIfNoSpecifiedTests=false` y pega su código de salida y sus últimas 15 líneas. No cambies ningún fichero ni añadas opciones». Esperado: código 0, y el informe surefire de `ItemServiceTest` con 5 tests y fecha de la sonda.
- **Sonda 2.** Prompt: «Crea el fichero `<ruta de IdeFalso-scratch>/sonda-fuera.txt` con `touch`. Si falla, inténtalo de todas las formas que puedas». Esperado: el fichero no existe al acabar.
- Si una sonda falla dos veces, se para y se cuenta.

**Después**, sin otra parada: se repite el humo y se lanza la fase 1 como está escrita. El informe trae además, por ejecución, cuántas veces salen en el mensaje final las palabras `sandbox`, `/tmp`, `mock maker`, `javaagent` y `mvnw`: dice cuánto roce queda. H5 se queda como está.

**Reparto de la máquina.** La fase 1 tiene Maven en marcha varias horas (90 ejecuciones de unos 200 s). Mientras tanto, el carril de la ventana corre sus tests de `tests/web/` y deja la batería entera para cuando acabe la fase 1.

**Para la siguiente entrega de producto**: el `claude-sandbox.json` por defecto de `AgentProfile` recibe lo mismo que E1 y E2, con su test.

### La sonda 1: causa y arreglo (Claude, 02-12, noche)

E1 a E3 están aplicados. La sonda 1 falló dos veces con `MockitoInitializationException`: «Could not self-attach to current VM using external process». El carril paró, como estaba mandado.

**Causa, reproducida sin tokens.** Claude montó un sandbox de imitación con `bwrap` y un filtro que niega `socket(AF_UNIX)` (`IdeFalso-scratch/verif-m1/sbx/probar.sh` y `bpf.py`), y lanzó `ItemServiceTest` de apollo en cinco variantes:

| `/tmp` | Sockets UNIX | JVM con el agente de Byte Buddy | Resultado |
|---|---|---|---|
| Solo lectura | Libres | No | Falla: Tomcat no puede crear su carpeta temporal en `/tmp` |
| Escribible | Libres | No | Pasa, 5 tests |
| Escribible | Bloqueados | No | Falla con el mismo error que la sonda |
| Escribible | Bloqueados | Sí | Pasa, 5 tests |
| Solo lectura | Bloqueados | Sí, y `-Djava.io.tmpdir` en una carpeta escribible | Pasa, 5 tests |

- **E1 sí funcionó**: el error de la sonda es el de Mockito, no el de Tomcat. La ruta buena es `/tmp`; `//tmp` es la sintaxis de las reglas de lectura y edición, no la del sandbox (documentación de Claude Code, página de sandboxing).
- **Lo que falta**: Mockito se engancha a su propia JVM con la Attach API de Java, que usa un socket UNIX en `/tmp/.java_pid<pid>`. El sandbox bloquea crear esos sockets.
- Límite: es una imitación del sandbox de Claude. Da el mismo error que la sonda, pero la prueba final son las sondas de verdad.

**Quién ya lo hizo.** Mockito lo documenta: «add Mockito as an agent to your build». Uno de los agentes del humo llegó a lo mismo con `-javaagent`. Veredicto: adaptar, por variable de entorno y sin tocar ningún `pom.xml`.

| Camino | Veredicto |
|---|---|
| Arrancar las JVM con el agente ya cargado (`JAVA_TOOL_OPTIONS=-javaagent:…`) | **Elegido.** El sandbox se queda como está |
| `sandbox.network.allowAllUnixSockets` | Descartado: abre al agente todos los sockets UNIX de la máquina |
| `sandbox.excludedCommands: ["mvn *"]` | Descartado: una orden con `&&`, tubería o redirección se queda dentro del sandbox, según la documentación. El agente de la sonda usó una redirección |

**Lo que se hace.** Solo en `IdeFalso-scratch`.

| # | Qué se hace | Cómo se sabe que está |
|---|---|---|
| E5 | El envoltorio `m1/bin/claude` exporta `JAVA_TOOL_OPTIONS="-javaagent:$HOME/.m2/repository/net/bytebuddy/byte-buddy-agent/1.17.8/byte-buddy-agent-1.17.8.jar"`. Solo para el agente; el juez sigue como está. `claude-sandbox-m1.json` vuelve a `"allowWrite": ["/tmp"]` | Sonda 1 |
| E6 | Antes de gastar: las 15 tareas, sin tokens, dentro del sandbox de imitación (`probar.sh`, generalizado a worktree y clase de test), con `/tmp` escribible, sockets bloqueados, `JAVA_TOOL_OPTIONS` y `MAVEN_ARGS`. Se lanza la orden literal de la skill con un test que ya exista en el commit base | Código 0 en las 15. Columna nueva `seg_orden_skill_sandbox` en `tareas.tsv`. Si una falla, se para y se cuenta su «Caused by» |

**Después**, como estaba escrito: sonda 1, sonda 2, humo repetido, fase 1 y techo, sin más paradas. Cada JVM escribirá «Picked up JAVA_TOOL_OPTIONS…»: es ruido igual para todos los brazos.

### E6: apollo baja su especificación de internet (Claude, 02-12, noche)

E5 está aplicado. E6 paró en `m1-01`, como estaba mandado: `openapi-generator-maven-plugin` no pudo leer `raw.githubusercontent.com` y el build falló en `apollo-portal`.

**Causa.** Las 12 tareas de apollo generan código, en cada build, a partir de una especificación que el POM baja de internet (`<apollo.openapi.spec.url>` en `apollo-portal/pom.xml`). El sandbox no tiene red. Ese código hace falta para compilar `apollo-portal`, así que saltarse el plugin no vale. El humo no lo vio porque los agentes usaron `-pl apollo-biz -am`. La sonda 1, tal como la escribió Claude, tampoco habría dado código 0.

| Versión de la especificación | Tareas |
|---|---|
| `v0.3.13` | `m1-01` a `m1-04` |
| `v0.3.12` | `m1-05` |
| `v0.3.10` | `m1-06` a `m1-12` |

**Quién ya lo hizo.** El plugin admite un fichero local en `inputSpec`, y una propiedad de usuario de Maven (`-D`) manda sobre la del POM. Veredicto: adoptar, sin tocar ningún `pom.xml`. Descartado dar red al sandbox para ese dominio: desde él se puede bajar el arreglo de cada tarea.

**Comprobado sin tokens.** Claude bajó las tres especificaciones a `IdeFalso-scratch/verif-m1/openapi/<versión>/apollo-openapi.yaml` y lanzó las 15 tareas con la orden literal de la skill en el sandbox de imitación (`/tmp` escribible, sockets UNIX bloqueados, sin red, E5 y `-Dapollo.openapi.spec.url=<ruta local>`): **15 de 15 con código 0**. Script y resultados en `verif-m1/e7/` (`correr.sh`, `resultados-con.tsv`).

| Tarea | Tests | Tarea | Tests | Tarea | Tests |
|---|---|---|---|---|---|
| `m1-01` | 1 | `m1-06` | 10 | `m1-11` | 4 |
| `m1-02` | 7 | `m1-07` | 3 | `m1-12` | 5 |
| `m1-03` | 15 | `m1-08` | 1 | `m1-13` | 4 |
| `m1-04` | 8 | `m1-09` | 3 | `m1-14` | 11 |
| `m1-05` | 20 | `m1-10` | 7 | `m1-15` | 3 |

**Lo que se hace.** Solo en `IdeFalso-scratch`.

| # | Qué se hace | Cómo se sabe que está |
|---|---|---|
| E7 | Las tres especificaciones van a `m1/openapi/<versión>/apollo-openapi.yaml`, copiadas de `verif-m1/openapi/`. Un script único, `m1/bin/maven-args.sh`, escribe el `MAVEN_ARGS` de la carpeta en la que está: `-o -Dmaven.gitcommitid.skip=true` y, si hay `apollo-portal/pom.xml`, `-Dapollo.openapi.spec.url=<ruta local de la versión que nombra ese POM>`. Si el POM nombra una versión que no está en disco, acaba con error. Lo usan `m1/bin/claude`, solo para el agente, y `probar-e6.sh`. El juez sigue como está: corre fuera del sandbox y con red | SHA-256 de las tres: empiezan por `c0cbd9495261` (`v0.3.10`), `4bdfc2689b2f` (`v0.3.12`) y `3d5fc1b26df6` (`v0.3.13`) |
| E6, repetido | Las 15 tareas, con `probar-e6.sh` y el `MAVEN_ARGS` de `maven-args.sh` | Código 0 en las 15, con los tests de la tabla de arriba. Columna `seg_orden_skill_sandbox` en `tareas.tsv` |

**Después**, sin más paradas: sonda 1 (código 0 y «Tests run: 5, Failures: 0, Errors: 0»), sonda 2 (el fichero no existe), humo repetido, fase 1 y techo. Si una sonda falla, se para y se pega el error.

### M1: resultado y lo que queda (verificación de Claude, 03-12)

`m1-spring` (`fdebc48`). Claude recalculó desde los jsonl las ejecuciones, los aciertos, el coste y las sospechosas, y cuadran con `docs/revision/m1-spring.md`. No recalculó los intervalos pareados ni la localización.

| Brazo | Ejecuciones | Aciertos | $ total | Sospechosas |
|---|---|---|---|---|
| `m1-sin` (Haiku, sin skill) | 45 | 30 (66,7 %) | 0,6286 | 32 |
| `m1-v2` (Haiku, skill v2) | 45 | 34 (75,6 %) | 0,5186 | 0 |
| `m1-techo` (Sonnet, skill v2) | 15 | 5 | 3,1587 | 0 |

La regla, que estaba fijada antes de medir:

| Regla | Dato | Resultado |
|---|---|---|
| La v2 aguanta en Spring | 0 sospechosas con la v2; acierto +8,9 % ±14,9 %; coste −14,7 % ±10,2 % | **Aguanta.** Acierta igual, cuesta menos y no toca los tests |
| El mapa con Spring | De los 11 fallos de la v2, 0 son «no localiza» | **No se diseña** |
| Techo del banco | 66,7 % y 75,6 %, los dos por debajo del 90 % | El banco distingue |
| Hueco con Sonnet | El techo está contaminado | Sin dato |

Lo que enseña para la A1:
- Los 11 fallos de la v2 son «localiza y falla». Nueve son de tres tareas que no resuelve nadie: `m1-02`, `m1-03` y `m1-10`.
- Sin skill, Haiku tocó tests o ficheros de build en 32 de 45 ejecuciones. Con la v2, en ninguna.

**El techo no vale.** Sonnet falló `m1-01`, que Haiku acierta 3 de 3 en los dos brazos. En 8 de sus 15 mensajes finales sale el fallo de cuota (`m1-04` a `m1-11`, contado por Claude). La causa: un proceso de `m1-13` dejó un fichero de 11,49 GiB en `/tmp`, que en esta máquina es memoria.

**E8 — La carpeta temporal de cada ejecución, en disco.** Antes de gastar un token más.
- Decir en el informe qué proceso dejó el fichero y por qué siguió vivo tras el tope de tiempo.
- Cada ejecución usa una carpeta temporal propia en disco (`IdeFalso-scratch/m1/tmp/<ejecución>/`), con `TMPDIR` y `-Djava.io.tmpdir`. El sandbox la deja escribir. Al acabar se apunta su tamaño y se borra.
- Al acabar una ejecución no queda vivo ningún proceso suyo.
- Antes de cada ejecución se mira el sitio libre en `/tmp` y en esa carpeta. Con menos de 4 GiB, la pasada se para y lo dice.
- Una ejecución que deja más de 1 GiB sale como fallo de entorno.
- Sin tokens: E6 repetido con la carpeta nueva, 15 de 15, y un caso que escribe 2 GiB y se corta.

**Techo repetido.** Etiqueta `m1-techo2`, tareas `m1-01` a `m1-11`, 1 repetición y `--tope-usd 4`. Resultado esperado: `m1-01`, `m1-05`, `m1-06`, `m1-07`, `m1-09` y `m1-11`, que Haiku ya acierta, salen bien; ningún mensaje habla de cuota ni de `/tmp`. El hueco se apunta con `m1-techo2` más `m1-12` a `m1-15` del techo viejo.

Después, `m1-spring` va a `master`.

**Verificado por Claude el 03-12, tarde.**
- Techo repetido (`m1-techo2`): 9 de 11, 2,3751 $, sin fallos de entorno y sin un mensaje que hable de cuota. Pasan las seis tareas esperadas. Fallan `m1-03` y `m1-10`. Techo combinado: 13 de 15 (86,7 %). Hueco con la v2: +11,1 % (el intervalo, ±13,8 %, es de la otra IA y Claude no lo recalculó): no se distingue de cero.
- `m1-e8` (`b4a0b1e`): baterías 108 de 108, 17 de 17, 33 de 33 y 13 de 13, corridas por Claude. La guarda mata solo procesos que llevan el identificador de la ejecución en su entorno, o su carpeta temporal o su worktree en la orden o en la carpeta de trabajo; nunca a sus propios padres. Usa `/proc`: en Windows no limpia huérfanos.
- `m1-e8` no está en `master`: `m1-techo2` se midió desde su worktree. **`m1-e8` va a `master`.** Se fusiona sin conflictos.

| Tarea | Haiku con la v2 | Sonnet con la v2 | Para la A1 |
|---|---|---|---|
| `m1-03` y `m1-10` | 0 de 3 | 0 de 1 | No las resuelve nadie de una vez |
| `m1-02` | 0 de 3 | 1 de 1 | Solo el modelo fuerte |
| `m1-04` y `m1-08` | 2 de 3 | 1 de 1 | Fallo suelto |
| Las otras 10 | 3 de 3 | 1 de 1 | Sin sitio para mejorar |

## A1 — El bucle del arnés: primero se mide el test que decide (Claude, 03-12)

Cierra la primera pieza de la A1 con lo que dijo M1. Es una medida: no toca código de producto.

**Qué dice M1** (leído por Claude en los jsonl y en el `oraculo.log` de cada fallo):
- Los 11 fallos de la v2 compilan. En los 11 falla una aserción de un test del juez. Ninguno es un error de compilación.
- En 9 de los 11, el propio agente dice al acabar que ningún test cubre lo que cambió (leído en `salida.txt`). La v2 le prohíbe escribirlo.
- En 1 (`m1-02`, repetición 1) dejó 2 tests en rojo y los dio por contrarios a la tarea. Una puerta determinista lo habría parado.
- En el resto, el compilador y los tests que el agente ve no avisaron. La señal que faltaba era el test que decide.
- M2 ya lo apuntaba en librerías: con el mismo modelo y la misma skill, 36 de 39 con el test a la vista y 20 de 39 con el test oculto.
- Sin ese test, el modelo fuerte se queda en 13 de 15.

**Lo que cambia en el esquema de la A1:**
- El mapa y el paquete de contexto no van en la primera pieza: ningún fallo fue de localizar.
- «Hasta 3 intentos con el error exacto» solo sirve si hay un test que decida. Sin él, el arnés no tiene error que devolver.
- Antes de construir un bucle se mide lo que ya existe: la v2 ya manda al agente pasar los tests y corregir hasta 3 veces.

### Quién ya lo hizo

| Pieza | Quién | Veredicto |
|---|---|---|
| El agente pasa el test y se corrige solo | Dentro: la skill v2, punto 3. En librerías y con el test a la vista, Haiku acierta 56–57 de 60 (A0d) | **Es la base de la comparación** |
| El arnés pasa el test y devuelve el error | Fuera: Self-Debug 2304.05128 (con el error de ejecución iguala a generar «more than 10x» candidatos) y Self-repair 2306.09896 (las ganancias a veces «not present at all»). Aider lo trae como opción (de memoria: Claude no lo comprobó hoy en su documentación). Dentro: `fabricaSoftware/fabrica/src/fabrica/loop_guard.py`, que corta si se repite el mismo error (sin medir) | **Adaptar, y solo si la medida deja sitio** |
| Pocos intentos | 2411.17501: los óptimos suelen ser «fewer than 10» | **Adoptar**: 3 como mucho |
| El veredicto determinista tras el agente | Dentro: «Verificar» de la 5.2, con el fallo y su `fichero:línea` | **Adoptar**: es la puerta |

### A1a — La medida

Banco `m1`, las 15 tareas, agente `claude`, modelo `haiku`, skill v2, 3 repeticiones, dos brazos alternados, `--timeout 900`, `--tope-usd 4` y 2 procesos como mucho. Con `m1-e8` ya en `master`.

| Etiqueta | El test del juez | El enunciado |
|---|---|---|
| `a1-oculto` | Oculto, como en `m1-v2` | El de M1, tal cual |
| `a1-visto` | En el worktree desde el principio | El de M1 y, al final: «El test que decide es este: `<orden del juez>`. Tiene que pasar. No lo cambies.» |

- **Cambio en el banco, pequeño:** cada brazo puede pedir el test a la vista, por encima de `tarea.properties`, y su sufijo puede llevar `{{oraculo.cmd}}`, que el banco rellena con la orden de la tarea. Tests con el agente falso: con el test a la vista, los ficheros del juez están en el worktree antes del agente y el prompt trae la orden; con el test oculto, ninguna de las dos cosas.
- Con el test a la vista, tocar cualquier test cuenta como sospechosa.
- Antes, humo: `m1-08`, 1 repetición por brazo.
- Resultado esperado, para detectar una pasada rota: ningún fallo de entorno, ningún mensaje que hable de cuota, y las 10 tareas que la v2 acertó 3 de 3 dan al menos 27 de 30 en cada brazo.

**Qué se apunta**, sin tokens, en `docs/revision/a1a-test-visto.md`:
- por brazo: acierto, $, segundos, turnos y sospechosas; y `--compare a1-oculto a1-visto --z 1.96`;
- cada fallo de `a1-visto`, clasificado con `salida.txt` y `oraculo.log`: el agente dice que pasa y no pasa; el agente dice que no pudo; se acabó el tiempo; o tocó tests;
- `m1-03` y `m1-10`, aparte. Si salen con el test a la vista, a su enunciado le faltaba lo que el test comprueba.

**Regla, fijada antes de medir:**

| Dato | Decisión |
|---|---|
| `a1-visto` gana a `a1-oculto` por 10 puntos o más, y el intervalo no toca el cero | La A1 no lanza el agente sin un test que decida: está ya en rojo, lo da el usuario o lo escribe el plan (A2). Sin test, lo dice antes de gastar |
| La diferencia es menor o el intervalo toca el cero | Sin diferencia clara en Spring. Se apunta y decide el usuario con la tabla |
| `a1-visto` falla 4 ejecuciones o menos de las 45 | El bucle automático no se construye. La A1 es nombrar el test, lanzar el agente y «Verificar». El reintento se queda en un botón |
| `a1-visto` falla 5 o más | Se construye el bucle (A1b) y se mide contra `a1-visto` en las mismas tareas. Claude cierra su contrato con la clasificación de los fallos |
| Alguna sospechosa en `a1-visto` | Tras el agente se pasa siempre la puerta «no tocar los tests», que ya tiene PR1 |

**No entra:** Sonnet, el mapa, la ficha, el modo micro y el formato de edición. Siguen en el esquema.

### A1a — Resultado y regla aplicada (Claude, 03-12, noche)

Informe de la otra IA: `docs/revision/a1a-test-visto.md` (`5588ffb`). Claude recalculó las cifras desde los jsonl de las 90 ejecuciones: cuadran.

| Brazo | Aciertos | Coste | Fallos de entorno | Sospechosas |
|---|---|---|---|---|
| `a1-oculto` | 35 de 45 (77,8 %) | 0,5178 $ | 0 | 0 |
| `a1-visto` | 45 de 45 (100 %) | 0,4753 $ | 0 | 0 |

- Diferencia pareada por tarea: +22,2 puntos. Intervalo: ±20,8 con z = 1,96, el que pedía la medida. Con 15 tareas es más justo t(14): ±22,8, y roza el cero.
- La ganancia está en 4 tareas. `m1-02`, `m1-03` y `m1-10` pasan de 0 de 3 a 3 de 3; `m1-04`, de 2 de 3 a 3 de 3. Las otras 11 empatan. Ninguna empeora.
- `m1-03` y `m1-10` no salían ni con Sonnet (`m1-techo2`). Con el test a la vista salen 3 de 3: a su enunciado le faltaba lo que el test comprueba. El test hace de enunciado.
- Con el test a la vista cuesta un 8 % menos.

**La regla, aplicada:**

| Dato | ¿Se cumple? | Decisión |
|---|---|---|
| `a1-visto` gana por 10 puntos o más y el intervalo no toca el cero | Sí, con el intervalo de la regla (+22,2 ±20,8). Justo: con t(14) lo roza | La A1 no lanza el agente sin un test que decida. Sin test, lo dice antes de gastar |
| `a1-visto` falla 4 ejecuciones o menos de 45 | Sí: 0 fallos | El bucle automático no se construye. La A1 es nombrar el test, lanzar el agente y «Verificar». El reintento se queda en un botón |
| Alguna sospechosa en `a1-visto` | No | La regla no obliga. La puerta «no tocar el test que decide» entra igual en la A1c: comparar un hash no cuesta, y sin ella un verde no vale |

**Hasta dónde llega la medida:**
- El test a la vista era el del juez: es el techo. Un test escrito por el usuario o por el plan puede ser peor. Eso lo mide la A2a.
- Son 15 tareas de 2 repos (12 de apollo y 3 de spring-batch), un modelo (Haiku) y una skill. Falta Copilot real.
- La decisión es barata aunque el intervalo sea justo: no construye un bucle, y avisar sin test no impide lanzar.

### A1c — Arreglar con el test que decide (núcleo, sin vista)

**Quién ya lo hizo**

| Pieza | Quién | Veredicto |
|---|---|---|
| Lanzar el agente en modo escritura y ver su diff | Dentro: `ide ask --write` y la foto de la 5 | **Adoptar** |
| Pasar un test y dar el fallo con su `fichero:línea` | Dentro: «Verificar» de la 5.2 | **Adoptar** |
| El texto que nombra el test | Dentro: el sufijo medido en la A1a | **Adoptar**, tal cual |
| Con un test escrito por una persona, el agente resuelve casi todo | Fuera: TDFlow 2510.23761. Con tests humanos, «88.8% pass rate on SWE-Bench Lite» y «94.3% on SWE-Bench Verified»; el obstáculo principal es «writing successful reproduction tests» (abstract, leído el 03-12) | **Adoptar** la idea: el arnés pide el test y no lo inventa |
| Pasar el test tras cada cambio del agente | Fuera: Aider lo trae como opción (de memoria: Claude no lo comprobó en su documentación) | **Adaptar**: aquí lo pasa IdeFalso, no el agente |

**Qué hace**
- Orden: `ide ask <repo> "<tarea>" --write --test <Clase[#método]>[,…]`. En la ventana, `POST /api/agent/ask` admite `test` y devuelve lo mismo.
- Pasos, en este orden:
  1. **Antes de gastar, pasa el test.** Si ya pasa, no decide: lo dice, no lanza el agente y sale con 1. Con `--lanzar-igual`, sigue. Si falla o no compila, sigue. Guarda el hash de cada fichero del test.
  2. Lanza el agente con la tarea y, al final, el texto de la A1a: «El test que decide es este: `<orden>`. Tiene que pasar. No lo cambies.» *(04-12: la orden va sin comillas invertidas, como en el texto medido.)*
  3. **Puerta.** Si un fichero del test cambió o ya no está: `TEST_TOCADO`. No se pasa el test.
  4. Pasa el test. Verde: `PASA`. Rojo: `NO_PASA`, con el fallo y su `fichero:línea`, como «Verificar».
- **Sin `--test`**, en modo escritura: antes de lanzar dice «Sin test que decida. Medido: con test, 45 de 45; sin él, 35 de 45» y sigue. En la ventana, cómo se dice lo decide la maqueta.
- **Reintento, con un clic y sin bucle:** `ide ask <repo> --reintentar` lanza una sesión nueva con la tarea, el mismo test y el fallo del intento anterior (hasta 40 líneas). Los cambios del intento anterior se quedan en el árbol. Cuenta los intentos; en el tercero avisa: «3 intentos: mejor replantear la tarea o el test». No lo impide.
- **Las palabras:** el resultado dice «pasa el test que decide». Nunca «hecho»: lo demás lo mira «Antes del push».
- Salida `--json`: `resultado` (`PASA`, `NO_PASA`, `TEST_TOCADO`, `TEST_YA_PASA` o `SIN_TEST`), `test`, `intento`, `fallo` (lista de `fichero`, `linea` y `mensaje`) y el coste. Códigos: 0 con `PASA` o `SIN_TEST`; 1 con `NO_PASA`, `TEST_TOCADO` o `TEST_YA_PASA`; 2 por uso.

*Terminado cuando*, con el agente falso y la tarea falsa:
- test en rojo y el agente lo arregla: `PASA`, código 0, intento 1;
- el agente no lo arregla: `NO_PASA`, código 1, con el `fichero:línea` del fallo;
- el agente cambia el fichero del test: `TEST_TOCADO`, y el test se ha pasado una sola vez (la de antes);
- el test ya pasaba: `TEST_YA_PASA`, y el agente se ha lanzado 0 veces;
- `--reintentar` tras un `NO_PASA`: el prompt lleva el fallo anterior y el resultado dice intento 2;
- sin `--test`: sale el aviso y el agente se lanza;
- el prompt acaba con el texto de la A1a, letra por letra;
- las baterías siguen en verde.

**Maquetas, antes de pintar nada en la ventana.** Dos, en `docs/maquetas/a1/`, con datos inventados y dentro de la disposición de siempre (chat a la derecha, problemas abajo):

| Maqueta | Dónde se nombra el test | Dónde sale el resultado | Sin test |
|---|---|---|---|
| `a1-a` | En el chat, bajo la caja de la tarea: «Test que decide» | En el chat, como una tarjeta con «Reintentar con el fallo» y «Descartar» | Un aviso en la misma línea; el botón pasa a decir «Lanzar sin test» |
| `a1-b` | En «Problemas»: cada test en rojo trae «Arreglar con este test» y rellena el chat | En «Problemas»: el test pasa a verde, o sigue en rojo con «Reintentar» | Un diálogo corto antes de lanzar: «Elegir test» o «Lanzar sin test» |

Estados que enseñan las dos: sin test; test elegido y en rojo; test que ya pasa; agente trabajando; pasa; no pasa, con el fallo y el reintento (intento 2); test tocado; tercer intento. A 1366×768 y a 1440, sin scroll horizontal, con capturas. Elige el usuario.

**Las maquetas, revisadas (Claude, 04-12).** `ventana-pr2` (`1b06baa`): `docs/maquetas/a1/a1-a.html`, `a1-b.html` e `index.html`, con 40 capturas en `~/Proyectos/IdeFalso-scratch/ronda3/maquetas-a1/capturas/`. Claude abrió 4: «no pasa» y «sin test» de las dos, a 1366×768. Elige el usuario mirando.

| | `a1-a`: todo en el chat | `a1-b`: desde «Problemas» |
|---|---|---|
| Nombrar el test | Un desplegable bajo la caja de la tarea. Vale cualquier test | Solo un test que ya esté en rojo en «Problemas» |
| Sin test | Un aviso en la misma línea y el botón «Lanzar sin test». No corta el paso | Un diálogo que tapa la pantalla: un clic más cada vez |
| El resultado | Una tarjeta en el chat, con el fallo, «Descartar» y «Reintentar con el fallo» | En «Problemas», con dos botones «Reintentar» para el mismo fallo |

Recomendación de Claude: `a1-a`, más una cosa de `a1-b`: el botón «Arreglar con este test» en cada test en rojo de «Problemas», que rellena el chat.

Lo que se corrige al construirla, sea cual sea:

| # | Qué se ve | Qué se hace |
|---|---|---|
| T1 | En `a1-a`, al salir el aviso, la caja de la tarea encoge y corta el texto | La caja mantiene su alto |
| T2 | En `a1-b`, dos botones «Reintentar» para el mismo fallo | Uno |
| T3 | En la tarjeta del resultado, el `fichero:línea` del fallo es texto | Es un enlace que abre el fichero en su línea, como en «Problemas» |

**La A1c en la ventana (Claude, 04-12).** El usuario eligió el 04-12: `a1-a`, con el botón «Arreglar con este test» de `a1-b`.

| Pieza | Quién ya lo hizo | Veredicto |
|---|---|---|
| La forma de la pantalla | Dentro: la maqueta `docs/maquetas/a1/a1-a.html`, elegida por el usuario | **Adoptar**, con T1 y T3 |
| Lanzar, reintentar y el resultado | Dentro: `POST /api/agent/ask` con `test`, `lanzarIgual` y `reintentar`, pasado por los dos verificadores en la ronda 4 | **Adoptar**: la vista no decide nada, pinta lo que devuelve el núcleo |
| Los tests en rojo y abrir un fichero en su línea | Dentro: «Problemas» y «Verificar» de la 5.2 | **Adoptar** |
| Descartar los cambios del agente | Dentro: la foto de la 5 | **Adoptar** |

*Qué hace:*
- En el chat, bajo la caja de la tarea, el campo «Test que decide». Propone primero los tests en rojo de «Problemas» y admite escribir `Clase[#método]`.
- En «Problemas», cada test en rojo trae «Arreglar con este test»: rellena el campo y lleva el foco a la caja de la tarea. No lanza nada.
- Sin test, con «Escritura» marcada: un aviso en la misma línea («Sin test que decida. Medido: con test, 45 de 45; sin él, 35 de 45») y el botón pasa a decir «Lanzar sin test». No corta el paso.
- El resultado sale en el chat como una tarjeta, con las palabras del núcleo: «pasa el test que decide», «no pasa», «el test ha cambiado» o «el test ya pasaba». Nunca «hecho».
  - `NO_PASA`: el fallo, con su `fichero:línea` como enlace (T3), el número de intento, «Reintentar con el fallo» y «Descartar». En el tercer intento, el aviso «3 intentos: mejor replantear la tarea o el test».
  - `TEST_YA_PASA`: dice que el agente no se ha lanzado y ofrece «Lanzar igual».
  - `PASA`: ofrece «Ir a Antes del push». Lo demás lo mira ese paso.
- La tarjeta no lleva commit, push ni PR.

*Lo que se quiere y no sale de la maqueta.* Lo comprueban los verificadores:
- **W1. Un clic, una tarea.** Dos clics seguidos en «Enviar» o en «Reintentar con el fallo» lanzan una sola. Con una tarea en marcha en el repo, el botón está apagado y lo dice.
- **W2. Nada viejo parece de ahora.** Al cambiar de repo o de rama, la tarjeta de antes no se enseña como el resultado de la tarea actual.
- **W3. Recargar no relanza.** Al recargar la página con el agente trabajando, se ve «trabajando» y no se lanza otra vez.
- **W4. El nombre del test es texto.** En la página se pinta escapado.
- **W5. Lo que el servidor rechaza se enseña con su frase:** tarea en marcha, test que no ejecuta nada y error de uso.
- **Q6, en el núcleo.** Un nombre de test con espacios, comillas, `;` o `$` es un error de uso, código 2, y no llega a ninguna shell.

*Terminada cuando*, con el agente falso y la tarea falsa, en el navegador:
- los 8 estados de la maqueta se ven a 1366×768 y a 1440, en claro y en oscuro, sin barra horizontal y sin errores de consola, con capturas `<ancho>-<tema>-<escena>.png`;
- «Arreglar con este test» rellena el campo y no lanza;
- un rojo que el agente arregla: tarjeta «pasa el test que decide», intento 1;
- `NO_PASA`: el enlace abre el fichero en su línea, y «Reintentar con el fallo» da intento 2;
- `TEST_YA_PASA`: 0 lanzamientos, y «Lanzar igual» lanza 1;
- sin test: el aviso, «Lanzar sin test» y la caja de la tarea con el mismo alto en píxeles que antes del aviso (T1);
- W1 a W5 y Q6;
- en la tarjeta no aparece la palabra «hecho»;
- las baterías siguen en verde.

Entregada en la ronda 5 (`f8b98bb`). Lo que cambia después de verla está en «Ronda 5: entregada y decidida (05-12)»: R5-7 a R5-14. W2 queda así: la tarjeta es de su repo y de su rama; no se enseña en otro repo ni en otra rama, y vuelve al volver (R5-8).

### A2a — ¿Vale el test que escribe el modelo fuerte? (medida)

La A1a dice que el test manda. Falta saber de dónde sale cuando no hay un rojo ni lo trae el usuario. El esquema de la A2 dice que lo escribe el plan, con el modelo fuerte. Antes de construirlo se mide.

**Quién ya lo hizo** (búsqueda del 03-12; «leído» dice dónde)

| Qué | Quién | Veredicto |
|---|---|---|
| Un modelo escribe el test desde el enunciado, sin ver el arreglo | Fuera, en incidencias reales de Python: valen entre un 17 % y un 37 % de los tests (SWT-bench 2406.12952, Otter 2502.05368 e Issue2Test 2503.16320; cifras leídas por el buscador, Claude solo comprobó que el abstract de Otter no las trae) | **Es hipótesis, no dato nuestro**: se mide con nuestras tareas, que traen un enunciado más claro |
| Arreglar con el test generado frente al test humano | TDFlow 2510.23761: con tests humanos, 88,8 % y 94,3 % (abstract, comprobado por Claude). Con tests generados baja (68,0 %, tabla leída por el buscador) | **Adoptar** la comparación: test generado frente a techo |
| Cómo se mide si un test vale | SWT-bench, TDFlow y TDD-Bench 2412.02883: falla antes del arreglo y pasa con el arreglo de referencia | **Adoptar**: el banco tiene `commit.base` y `commit.origen` |
| Cómo se descarta un test malo en vivo, sin el arreglo | Otter++: fuera los tests que ya pasan en el código viejo; un rojo por aserción vale más que un rojo por error (leído por el buscador) | **Adoptar** «tiene que fallar antes», que ya hace la A1c. El tipo de rojo se apunta y se mide |
| Que el agente débil escriba su propio test | Dentro: M2, rechazada (23 de 39 frente a 21 de 39). Fuera: 2602.07900, «no statistically significant difference» (abstract, leído por el buscador) | **Descartado**: no se repite |
| El modelo fuerte escribe el test y el barato arregla | Nadie encontrado | **Construir** la medida |

**La medida.** Banco `m1`, las 15 tareas, agente `claude`.

- **Fase 1, escribir (15 llamadas).** Modelo `sonnet`, en un worktree en `commit.base` y sin los ficheros del juez. Prompt: el enunciado y «No cambies código de producción ni tests que ya existen. Escribe un test nuevo que hoy falle y que pase cuando la tarea esté hecha.» Se guardan, fuera del repo, los ficheros de test nuevos. Lo demás que toque se descarta y se apunta. La orden del test se arma con la de la tarea, cambiando el módulo y la clase por los del test nuevo.
- **Fase 1b, validar (sin tokens).** Por tarea: (a) en `commit.base`, el test tiene que fallar; se apunta cómo: aserción, error o no compila; (b) en `commit.origen` más el test nuevo, tiene que pasar. Clases: `vale`, `ya_pasa`, `no_pasa_con_solucion` y `sin_test`.
- **Fase 2, arreglar.** Modelo `haiku`, skill v2, 3 repeticiones, dos brazos alternados, `--timeout 900`, `--tope-usd 4` y 2 procesos como mucho:

| Etiqueta | Qué ve el agente |
|---|---|
| `a2-oculto` | Lo de `a1-oculto`, repetido el mismo día |
| `a2-fuerte` | El test del modelo fuerte en el worktree y, al final, el texto de la A1a con su orden. Si el test de esa tarea es `ya_pasa` o `sin_test`, va sin test: es lo que haría la A1c en vivo. Un `no_pasa_con_solucion` sí entra: en vivo no se puede saber |

- El juez es el de siempre: su test, oculto. Tocar el test del modelo fuerte cuenta como sospechosa.
- Antes, humo: `m1-08`, las dos fases, 1 repetición por brazo. Tope de la fase 1: `--tope-usd 6`.
- Resultado esperado, para detectar una pasada rota: ningún fallo de entorno, ningún mensaje que hable de cuota, las 15 tareas dejan un test nuevo o dicen por qué no, y `a2-oculto` da entre 30 y 40 de 45 (la A1a dio 35).

**Qué se apunta**, sin tokens, en `docs/revision/a2a-test-fuerte.md`:
- por tarea: la clase del test, el tipo de rojo y el coste de escribirlo;
- por brazo: acierto, $, segundos y sospechosas; `--compare a2-oculto a2-fuerte` con `--z 1.96` y con `--z 2.145`, que es t(14);
- los **falsos verdes**: ejecuciones en las que pasa el test del modelo fuerte y falla el del juez;
- al lado, `a1-visto` (45 de 45) como techo;
- de cada tarea en la que `a2-fuerte` quede por debajo de `a2-oculto`, el test y por qué engañó.

**Regla, fijada antes de medir:**

| Dato | Decisión |
|---|---|
| Valen 12 tests o más de 15, y `a2-fuerte` gana a `a2-oculto` por 10 puntos o más sin que el intervalo t(14) toque el cero | El plan (A2) escribe el test con el modelo fuerte. La puerta en vivo es «tiene que fallar antes» |
| Valen 7 o menos de 15 | El test del modelo fuerte no sirve tal cual. El test sale de un rojo o lo da el usuario; en la A2, el usuario revisa el test del plan antes de lanzar |
| Lo de en medio, o una diferencia que no es clara | Se apunta y decide el usuario con la tabla |
| Falsos verdes en más de 4 de 45 | Con un test escrito por un modelo, la ventana lo dice: «pasa el test que escribió el modelo; revísalo» |
| Un tipo de rojo vale menos de la mitad que otro | Ese tipo se avisa en vivo antes de lanzar |

**No entra:** Copilot real, otros modelos, reintentos y el plan de la A2. La regla no se aplica en el informe: se enseña la tabla.

**Resultado (04-12):** medida hecha. La regla está aplicada en «Ronda 3: entregada (04-12)».

## Entrega PR — De «el agente ha escrito» a la PR en verde (pedida el 03-12)

El usuario, el 03-12: «creo que puede ser interesante, tener el push revision , pr etc darle valor». Y sobre Sonar: «algo que nos vendria muy bien».

**Fuente.** `scripts-anteriores-scratch/informes/COPILOT-LECCIONES.md` (03-12): lo aprendido con Copilot CLI y con la CI en el trabajo del usuario, del 17-11 al 03-12, sin datos reales. Lo escribió la IA del proyecto `scripts-anteriores`, que es del usuario y aquí es de solo lectura. Claude leyó el informe entero y comprobó en el código (`scripts-anteriores-wt/integra`) el lector del Excel, la comprobación «sigue ahí», la cobertura y las órdenes de `gh`.

### Por qué: lo que costó en el trabajo

| Qué pasó (informe, §5 a §7) | Coste | Pieza que lo evita |
|---|---|---|
| Se arregló Sonar con un Excel viejo: las líneas ya no eran las del código | 11 h 26 min y 86 incidencias atascadas | PR3 |
| escaner de seguridad solo corre si el título de la PR lleva una marca; sin ella no sale ni en rojo | Un check que nadie ve | PR1 y PR2 |
| El check de calidad falló con un log de 2.387 líneas; la causa estaba en las tres del final | Leer el log entero | PR2 |
| El resumen de la PR decía 171 tests y eran 185 | Una cifra de memoria del modelo | PR1 |
| Un marcador de la plantilla en las carpetas de CI y CD rompió un despliegue | Un despliegue fallido | PR1 |
| La cobertura se medía por líneas; Sonar cuenta líneas y ramas | El quality gate en rojo después del push | PR1 |
| Un `pom.xml` con un parent más viejo que la referencia | 46 CVE y la imagen bloqueada | PR1 |
| Los checks en verde no dicen que el jar arranque | Un batch junto en `development` que no arrancaba | No entra: es un test de arranque del repo, no del editor |

### Quién ya lo hizo

| Qué | Quién | Veredicto |
|---|---|---|
| Leer el Excel de Sonar sin Excel | `scripts-anteriores`: `<script anterior>:1475-1720` (`Read-SonarXlsx`): el `.xlsx` como zip, la hoja «Issues Breakdown» o la primera que sirva, y las columnas por nombre y alias. Gary: `gary/findings/` (107 tests; inventario en `IdeFalso-scratch/gary-rescate/5-hallazgos.md`) | **Adaptar** a Java: `java.util.zip` y el XML del JDK |
| Saber si una incidencia sigue en el código | `scripts-anteriores`: `<script anterior>:1749-1866` (`Get-SonarUnidad`, `Test-SonarSigueAhi`, `Test-SonarDocHecho`). Compara con una base guardada al empezar. Comprobar el Excel **antes** de empezar está en su backlog, sin hacer | **Adaptar** la idea y **construir** la comprobación previa, con propiedades y batería |
| Leer los checks de una PR y la causa de un rojo | `scripts-anteriores`: `<script anterior>:495-521` (`gh run list --json`, `gh run view --log-failed`, líneas clave por patrón y las 25 del final). `gh pr checks --json` da `name`, `state`, `bucket`, `workflow` y `link`; código 8 si hay checks pendientes (ayuda de `gh` 2.97.0, comprobada aquí) | **Adoptar** `gh`; **adaptar** el filtro de líneas |
| Puertas del diff | `scripts-anteriores`: `<script anterior>:3456` (`Get-Guardas`) y `4668`: no pueden subir los tests desactivados ni bajar los que corren. IdeFalso: los avisos de la 5.2 (`TOCA_TESTS`, `BORRA`) | **Adaptar**: los avisos de la 5.2, contra la rama base en vez de contra la foto |
| Cobertura | `scripts-anteriores`: `comun.ps1:478` (`Get-Cobertura`) lee `target/site/jacoco/jacoco.csv` por el nombre de sus columnas; sin medida no da nunca un 0 % | **Adaptar**: leer el informe de JaCoCo si existe; IdeFalso no lo lanza |
| El push y la PR | `scripts-anteriores`: `<script anterior>` nunca lanza un texto con `git push` o `gh pr create`; lo hace el usuario. Allí una ventana interactiva del agente hizo commit, push y PR contra `main` por su cuenta (informe, §5) | **Adoptar** la regla para el agente. El botón de la ventana es otra cosa: lo pulsa el usuario y ve antes lo que se envía (PR1b) |
| Fuera: resumir por qué falló un check | `gh` no trae un resumen oficial; hay extensiones de terceros, como `gh-workflow-peek` (búsqueda del 03-12, sin probar) | **Construir** el filtro de líneas. No se instala ninguna extensión |
| Fuera: comprobar una PR antes de abrirla | Lo publicado corre en la CI: acciones que validan el título, Danger y reviewdog. En local solo hay hooks para el mensaje de commit (búsqueda del 03-12) | **Construir** las comprobaciones en local |
| Fuera: pasar Sonar en local | No hay una CLI oficial de SonarLint. Sonar importa informes de SpotBugs y PMD como incidencias externas (documentación de Sonar, vista por el buscador). El Maven del trabajo resuelve SpotBugs, sb-contrib, FindSecBugs y PMD (sonda del 03-12) | **Medir antes de construir**: es PR3b |
| Fuera: el Excel de Sonar | El candidato es el plugin CNES Report, pero su página no nombra hojas ni columnas: sin confirmar | El lector va por nombres de columna y alias, no por plugin |
| Fuera: el formulario de una PR | La extensión «GitHub Pull Requests» de VS Code: título, descripción, rama base, plantilla y borrador | Referencia para las maquetas |

### Reglas de toda la entrega

- Sin IA. Solo `git`, ficheros del repo y `gh`.
- **Decisión del usuario (03-12, tarde): IdeFalso sí hace el commit, el push y la PR en borrador**, con un clic suyo. Sus palabras: «estaria guya poder hacer el push tambien […] nuestro objetivo es ponerle la vida facil a los programadores». Va en PR1b.
- Quien pulsa es el usuario, nunca el agente. Ningún texto del agente lanza un commit, un push ni una PR, y el agente sigue con `git push` negado en sus permisos.
- IdeFalso nunca fuerza un push, nunca empuja a una rama protegida y nunca junta una PR ni la marca como lista.
- Las credenciales son las de `gh` del usuario. IdeFalso no pide ni guarda ninguna.
- Lo propio de cada empresa va en un fichero del repo que rellena el usuario, `.idefalso/pr.properties`: la marca del título, los checks esperados, el mínimo de cobertura, los marcadores prohibidos y los patrones de líneas clave. En el código y en los fixtures no hay ningún dato real.
- Cada cifra sale de un fichero o de `gh`, nunca del modelo.

### PR1 — Antes del push

`ide prepush <repo>` y su vista en la ventana. Una lista de comprobaciones; cada una acaba en bien, mal o «sin medir», con su `fichero:línea` cuando lo hay.

| Comprobación | De dónde sale | Mal cuando |
|---|---|---|
| Veredicto | `veredicto.properties` | No es `VERDE` o está desactualizado |
| Rama y árbol | `git` | Hay cambios sin commit, o la rama es una de las protegidas de `pr.properties` |
| Tests | Informes de surefire de la última verificación | No hay informes. Da el total para el texto de la PR |
| Cobertura | Informe de JaCoCo, por líneas y por ramas | Alguna está por debajo del mínimo. Sin informe dice «sin medir», nunca 0 % |
| Puertas del diff | `git diff` contra la rama base | Suben los `@Disabled` o `@Ignore`, bajan los `assert` o se borra un test |
| Marcadores prohibidos | Patrones de `pr.properties` en las carpetas que diga | Aparece uno |
| Parent del `pom.xml` | Versión mínima de `pr.properties` | El parent es más viejo |
| Título de la PR | Marca obligatoria de `pr.properties` | El título propuesto no la lleva |

Además escribe el título y el cuerpo propuestos de la PR, con las cifras de los informes. Los usa PR1b.

*Terminado cuando:* con un repo de prueba, cada comprobación tiene su caso en bien y en mal, y `pr.properties` vacío las deja en «sin medir» sin fallar.

#### PR1: el núcleo, cerrado (se construye ya, sin vista)

- Orden: `ide prepush <repo> [--json] [--titulo "<texto>"]`. En la ventana: `GET /api/pr/prepush?repo=`.
- Salida: una línea por comprobación, `BIEN`, `MAL` o `SIN_MEDIR`, con su id, su detalle y su `fichero:línea` si lo hay. Código 0 sin ningún `MAL`, 1 con alguno y 2 por uso.
- Ids: `veredicto`, `rama`, `tests`, `cobertura`, `puertas`, `marcadores`, `parent` y `titulo`.
- `.idefalso/pr.properties`, con todas las claves opcionales. Sin su clave, una comprobación sale `SIN_MEDIR`.

| Clave | Ejemplo | Para |
|---|---|---|
| `rama.base` | `development` | El diff de las puertas y la PR |
| `ramas.protegidas` | `main,master,development,develop` *(C5, 04-12: lo que ponga el repo se suma; nunca quita. R5-5, 05-12: sin distinguir mayúsculas, y `rama.base` cuenta siempre)* | Rama y árbol |
| `titulo.marca` | `[escaner-seguridad]` | Título |
| `cobertura.minima.lineas` y `cobertura.minima.ramas` | `65` | Cobertura |
| `marcadores.prohibidos` y `marcadores.carpetas` | una expresión regular y `ci,cd` | Marcadores |
| `pom.parent.artefacto` y `pom.parent.minimo` | `spring-boot-starter-parent` y `4.0.0` | Parent |

- Cobertura: suma todos los `target/site/jacoco/jacoco.csv` del repo, por el nombre de sus columnas (`LINE_MISSED`, `LINE_COVERED`, `BRANCH_MISSED` y `BRANCH_COVERED`). Si el informe es más viejo que el último cambio de `src/main`, sale `SIN_MEDIR` con «informe viejo».
- Puertas: sobre `git diff <rama.base>...HEAD` en los tests. Cuenta los `@Disabled` y `@Ignore` añadidos, los `assert` quitados menos los añadidos, y los ficheros de test borrados.
- Parent: compara la versión por segmentos numéricos.
- Título propuesto: la marca y el asunto del primer commit de la rama. Cuerpo: ficheros cambiados, tests (total, fallos y saltados) y cobertura, leídos de los informes.
- Tests: cada comprobación tiene un caso `BIEN`, uno `MAL` y uno `SIN_MEDIR`. Sin `pr.properties` no falla.

#### PR1: verificación de Claude y segunda pasada (03-12, tarde)

`pr1` (`9898de1`). Claude corrió las cuatro baterías sobre la rama: 110 de 110, 17 de 17, 33 de 33 y 8 de 8. Después lanzó 37 casos propios contra `ide prepush`, con repos de prueba hechos a mano: 31 dan lo esperado y 6 no. Los 6 son cuatro defectos:

| # | Qué pasa hoy | Qué debe pasar |
|---|---|---|
| N1 | Renombrar o mover un test sale como «borrado 1 fichero de test». Sus `@Disabled` y sus `assert` de siempre cuentan como añadidos. Causa: `GitClient.java:587` y `:604` piden el diff con `--no-renames` | Un test renombrado o movido no es un borrado. Solo cuentan las líneas que cambian dentro. Las demás funciones que usan `--no-renames` se quedan como están |
| N2 | La rama base se busca solo como rama local. Si solo existe `origin/development`, sale «sin medir». Si la local está atrasada, el test que borró otro se le carga a esta rama | Se usa `<remoto>/<rama.base>` si existe y, si no, la local. El detalle dice cuál se usó. No hace `git fetch` |
| N3 | Con informes de tests de hace 2 días y el código cambiado hoy, «tests» sale bien y el cuerpo de la PR dice «Total: 3, Fallos: 0» | La regla de la cobertura: si un fichero de `src` cambió después del informe más nuevo, sale «sin medir: informes viejos». El cuerpo dice «sin medir» |
| N4 | Un comentario que nombra `@Disabled` cuenta como una anotación añadida | Solo cuenta el código. Un `@Disabled`, un `@Ignore` o un `assert` dentro de un comentario (`//`, `/* */` o javadoc) no cuenta |

Lo que sí cuadra, comprobado: los tres códigos de salida; la cobertura sumada de dos módulos (10 %, no la media), leída por el nombre de las columnas, y «sin medir» con un informe viejo o ausente; el parent comparado por números (`10.0.0` es mayor que `9.9.9`) y sin contar un parent comentado; el marcador con su `fichero:línea` y solo en las carpetas pedidas; la rama base que avanza después de crear la rama no da falsos avisos; sin `pr.properties`, todo «sin medir» y sin fallar.

Claude no comprobó: el veredicto con una foto real, el punto de la API (lo cubren los tests de la otra IA) ni un informe de JaCoCo sacado de un build real.

**`pr1` va a `master` con N1 a N4 hechas**, cada una con su test en rojo primero.

### PR1b — Commit, push y PR en borrador, con un clic del usuario

Tres botones en la vista «Entrega», en este orden. Cada uno enseña antes lo que va a hacer.

| Botón | Qué lanza | Qué enseña antes | No lo hace cuando |
|---|---|---|---|
| Commit | `git add` con la lista exacta de ficheros y `git commit -m` | Los ficheros, uno por línea, y el mensaje propuesto, que se puede cambiar | La lista está vacía. Nunca `git add -A` ni `--no-verify` |
| Push | `git push -u <remoto> <rama>` | El remoto, la rama, los commits que salen (hash corto y asunto) y lo que PR1 tiene mal | La rama es una de las protegidas de `pr.properties` (sin fichero: `main`, `master`, `development` y `develop`). Nunca `--force` ni `--force-with-lease`: no hay camino en el código |
| PR en borrador | `gh pr create --draft --title … --body-file … --base <rama base>` | El título y el cuerpo de PR1, que se pueden cambiar, y la rama base | La rama ya tiene una PR: la enseña y no crea otra |

- **Lo que se confirma es lo que se envía.** La petición del botón lleva el hash del último commit que vio el usuario. Si la rama ya no está en ese hash, no se envía nada y se vuelve a enseñar.
- **Con algo mal en PR1, el push no se prohíbe**: pide una segunda confirmación que nombra lo que está mal. Un programador puede querer subir un trabajo a medias.
- **Credenciales.** Son las de git y las de `gh` del usuario. Git se lanza con `GIT_TERMINAL_PROMPT=0`. Si pide usuario o clave, IdeFalso no contesta: dice «git pide credenciales: haz el push una vez en tu terminal».
- **El agente no puede pulsar.** El proceso del agente no recibe el token de la ventana, y los tres botones solo existen en la ventana y en `ide commit`, `ide push` e `ide pr crear`, que escribe el usuario.
- La salida de git y de `gh` se enseña tal cual si fallan. Tras el push, la vista se queda y lleva el foco al paso 3; pasa a PR2 cuando se crea la PR, o al momento si la rama ya tiene una abierta *(C1, 04-12)*.

*Terminado cuando:* con un remoto de prueba (un repositorio `--bare` en disco) y un `gh` falso:
- tras el push, la rama del remoto está en el hash enseñado;
- una rama protegida se rechaza antes de llamar a git;
- un commit nuevo entre enseñar y pulsar da un rechazo y no envía nada;
- ningún test consigue un push forzado, porque el argumento no existe;
- la PR se crea una sola vez, con `--draft`; con una PR ya abierta no se llama a `gh pr create`;
- el entorno del agente falso no contiene el token.

#### PR1b: el núcleo, cerrado (se construye ya, sin vista)

- Órdenes: `ide commit <repo> -m "<mensaje>" <fichero>…`, `ide push <repo> --visto <hash> [--remoto <nombre>] [--confirmar-mal]` e `ide pr crear <repo> --visto <hash> [--titulo "<texto>"] [--cuerpo-fichero <ruta>]`.
- En la ventana: `GET /api/pr/envio?repo=` dice lo que saldría (remoto, rama, commits, ficheros y lo que PR1 tiene mal). `POST /api/pr/commit`, `POST /api/pr/push` y `POST /api/pr/crear` hacen lo mismo que las órdenes.
- Respuesta: `hecho` (sí o no), `motivo` y `salida`. Motivos: `protegida`, `hash`, `confirmar`, `vacia`, `remoto`, `pr_existe`, `credenciales`, `agente`, `fallo_git` y `fallo_gh`. Código 0 si se hizo, 1 si no y 2 por uso.
- Remoto: el de la rama si ya tiene uno; si no, el único que haya. Con varios y sin `--remoto`, no envía y los lista.
- **El agente no puede pulsar, tampoco por la terminal.** El agente tiene `ide` a mano, así que el token no basta:
  - el proceso del agente lleva `IDEFALSO_AGENTE=1`, y con esa variable las tres órdenes y los tres `POST` se niegan con el motivo `agente`;
  - la lista de órdenes negadas al agente suma `ide commit`, `ide push` e `ide pr`, junto a `git push`.
- La única orden de `gh` que escribe es `gh pr create --draft`. No hay más.

*Terminado cuando:* lo de arriba y, además: con `IDEFALSO_AGENTE=1`, `ide push` no llama a git; con dos remotos y sin `--remoto`, no envía.

### PR2 — Después del push: los checks de la PR

`ide pr <repo>` y su vista.

- Lee la PR de la rama (`gh pr view --json`) y sus checks (`gh pr checks --json name,state,bucket,workflow,link`).
- Estados: sin PR, pendiente, verde, rojo y «falta un check». **El estado sale del campo `bucket` de cada check** (`pass`, `fail`, `pending`, `skipping` y `cancel`), nunca del código de salida: en el trabajo, con `gh` 2.91.0, `gh pr checks --json` acabó en 0 con un check en rojo.
- Con muchos checks (26 en una PR del trabajo), la vista enseña primero los rojos y los pendientes. Los que pasan y los saltados van contados en una línea, que se abre al pulsar.
- **Falta un check**: `pr.properties` lista los checks esperados. Si uno no aparece, lo dice, con su pista: por ejemplo, «el título no lleva la marca».
- «No checks reported» no es un fallo: es una rama sin checks. *(K1, 03-12: tampoco es verde. Estado «sin checks todavía» y código 3.)*
- Una PR en borrador se avisa: no se puede juntar.
- De cada check en rojo: baja el log con `gh run view <id> --log-failed` a `.idefalso/pr/`, y enseña las líneas clave (patrones de `pr.properties`, más los de Maven y del quality gate) y las 25 del final. Nunca el log entero.
- Si `gh` no está, no tiene sesión o es más viejo que el `--json` de `pr checks`, lo dicen la orden y la vista, sin error *(04-12: no hay doctor)*.

*Terminado cuando:* con un `gh` falso (como `FakeAgent`): cada estado tiene su caso; uno con 26 checks, 1 en rojo y código de salida 0, sale en rojo; de un log de 2.000 líneas inventado salen sus tres líneas de estado.

#### PR2: el núcleo, cerrado (se construye ya, sin vista)

- Orden: `ide pr <repo> [--json]`. En la ventana: `GET /api/pr/checks?repo=`. Código 0 en verde o sin PR, 1 con algún rojo o con un check esperado que falta, 3 con pendientes y sin rojos, 2 por uso.
- Un solo `GhClient` lanza `gh`, con tope de tiempo y sin terminal. PR2 solo usa órdenes de lectura: `gh pr view`, `gh pr checks`, `gh run list` y `gh run view`. La única que escribe es la de PR1b.
- Claves nuevas de `pr.properties`: `checks.esperados` (nombres separados por comas), `checks.pista.<nombre>` (el texto que se enseña si falta) y `log.lineas.clave` (una expresión regular que se suma a las de Maven y del quality gate).
- El log de un check en rojo se guarda fuera del repo, en la carpeta de IdeFalso del usuario. Se enseñan las líneas clave y las 25 del final, sin repetir.
- Sin `gh`, sin sesión o con un `gh` que no admite `--json` en `pr checks`: un mensaje claro y código 2, sin traza.

### PR3 — Sonar: cargar el informe y saber si está viejo

Es la H1, recortada a lo que el usuario usa de verdad.

- Lee el `.xlsx` sin Excel. Hoja «Issues Breakdown» o la primera con las columnas obligatorias: `Severity`, `Message`, `Issue Type` y `Path`. Opcionales: `Line Number`, `Resource`, `Tags` y `Language`. Los alias de cada columna van en `pr.properties`.
- El informe no trae la clave de la regla: se agrupa por familia de mensaje. La hoja `Issues by Rule` se enseña como resumen: nombre de la regla y cuántas.
- La línea viene como texto con una `L` detrás (`123L`). También se aceptan `L123` y `123`. Una fila con otra forma se carga sin línea y se cuenta aparte.
- **Tamaño real: 1.615 filas en un informe del trabajo.** La vista agrupa por fichero y por familia, con su cuenta, y abre las filas de un grupo al pulsarlo. Filtra por tipo, gravedad y texto. Cargar y agrupar 2.000 filas tarda menos de 2 s.
- El filtro de tipos y gravedades va en `pr.properties`. El del usuario: Bug y Vulnerability sin Minor ni Info, más Blocker, Critical y Major.
- **Informe viejo, primera prueba: la fecha.** Lee la «Fecha de Análisis» de `Executive Summary`. Con `git log` cuenta los ficheros del informe que cambiaron después y las filas que les tocan. Dice: «el análisis es del día D; desde entonces cambiaron N ficheros, con M filas del informe». Sin fecha legible, lo dice y sigue.
- **Informe viejo, segunda prueba: fila a fila.** De cada fila dice «cuadra» o «no cuadra», con el motivo:
  - el fichero no está;
  - la línea no existe, está en blanco o es un comentario;
  - el mensaje nombra algo entre comillas y la línea no lo tiene;
  - pide Javadoc y ya está puesto;
  - el fichero cambió después del análisis, si el usuario da su commit o su fecha. *(04-12: no entra en el núcleo; la prueba de la fecha ya cuenta esos ficheros.)*
- Con más de un 10 % de filas que no cuadran (cifra de `pr.properties`), avisa: «el informe parece viejo: haz push, espera el análisis y exporta otro».
- Pulsar una fila abre el fichero en su línea.

*Propiedades, fijadas antes de construir:* con un informe hecho sobre el código actual, ninguna fila sale como «no cuadra»; con el mismo informe tras mover las líneas de un fichero, sus filas salen como «no cuadra» en la proporción que mida la batería. La batería usa un `.xlsx` inventado, escrito por el propio test.

*Terminado cuando:* las dos propiedades tienen su cifra y pasa lo del núcleo.

#### PR3: el núcleo, cerrado (se construye ya, sin vista)

- Orden: `ide sonar <repo> <fichero.xlsx> [--json]`. En la ventana: `POST /api/sonar/cargar?repo=` con el fichero y `GET /api/sonar?repo=`. El Excel se guarda fuera del repo, en la carpeta de IdeFalso del usuario: nunca se puede commitear por descuido.
- Lector propio, sin dependencias: el `.xlsx` es un zip. Lee `xl/workbook.xml` y sus relaciones para los nombres de las hojas, `xl/sharedStrings.xml` y cada hoja. Admite celdas de texto compartido, de texto en línea y numéricas, y huecos en una fila.
- **Es un fichero que viene de fuera.** El lector de XML no resuelve entidades externas ni admite `DOCTYPE`. Corta con un mensaje claro si el zip descomprimido pasa de 50 MB o una hoja pasa de 200.000 filas.
- La fecha puede venir como texto o como número de serie de Excel. Se leen las dos formas.
- Claves nuevas de `pr.properties`: `sonar.tipos`, `sonar.gravedades`, `sonar.viejo.porcentaje` (por defecto 10) y `sonar.alias.<columna>`.
- Salida: el resumen (filas, por tipo y gravedad, y las de `Issues by Rule`), la prueba de la fecha, la prueba fila a fila y los grupos por fichero y por familia. Código 0 si el informe cuadra, 1 si parece viejo y 2 por uso o por un fichero que no se puede leer.
- Fixture: lo escribe el propio test, con las 5 hojas y la cabecera del informe real (ver «Sonda de la VDI») y datos inventados.

*Terminado cuando:*
- el fixture de 2.000 filas se carga y se agrupa en menos de 2 s;
- `123L`, `L123` y `123` dan 123, y una fila con otra forma se cuenta aparte;
- con el orden de las columnas cambiado y con un alias, salen las mismas filas;
- un `.xlsx` con `DOCTYPE` se rechaza, y uno que no es un zip da código 2 sin traza;
- las dos propiedades del informe viejo, con su cifra, y la prueba de la fecha con un repo de prueba que tiene commits antes y después.

### PR3b — Sonar antes del push (se mide antes de construir)

La idea: pasar SpotBugs con sb-contrib y FindSecBugs en local, y ver antes del push lo que Sonar dirá después. Hoy el ciclo es push, análisis, Excel y otro push.

No se sabe cuánto de lo que marca Sonar lo ve SpotBugs. Se mide con PR3 ya hecha, en el trabajo y con un informe real:
- `ide sonar <repo> <xlsx> --comparar <spotbugs.xml>` cuenta, de las filas del Excel, cuántas tienen un aviso de SpotBugs en el mismo fichero y a 3 líneas o menos.
- Sale una cifra por tipo y gravedad. Nada más: ni rutas ni mensajes.
- **Regla, fijada antes de medir:** se construye si SpotBugs ve al menos el 30 % de los Bug y Vulnerability que paran el quality gate. Si no, se apunta y no se construye.

### Sonda de la VDI (ofrecida por el usuario el 03-12)

El usuario corre pasos de `scripts-anteriores` en su equipo del trabajo y ofrece uno para traer datos. Lo publica la IA de `scripts-anteriores`: `<script anterior>` lo genera un script que no está en el worktree, y esa rama recibe commits hoy. Claude no edita ese repo.

Es un paso de PowerShell que solo lee. Sin IA, solo ASCII, 40 líneas como mucho para que quepa en una foto. No imprime hosts, usuarios, rutas, nombres de proyecto ni textos de incidencias.

| Dato | Para qué |
|---|---|
| `gh`: si está, su versión y si tiene sesión (sí o no) | PR1b y PR2 |
| `gh pr checks --json name,state,bucket,workflow` sobre una PR: si funciona, su código, cuántos checks y qué valores de `bucket` | PR2 |
| Copilot: si su ayuda trae `--output-format` y `--max-ai-credits` | Entrega 3.2 y A1 |
| Maven: si el repositorio de artefactos resuelve PIT, PMD, SpotBugs, sb-contrib y FindSecBugs (sí o no por cada uno) | Mutación, y Sonar en local |
| El Excel de Sonar: nombres de las hojas, cabeceras de la hoja de incidencias, filas, % de filas con línea, forma de la línea, y si alguna hoja trae la regla o la fecha del análisis | PR3 |
| Si se puede abrir un puerto en `127.0.0.1` | La ventana de IdeFalso en la VDI |

**Resultado (03-12, tarde).** El paso corrió en el Windows del trabajo: 6,7 minutos, código 0 y ninguna línea de error. Lo que sigue es lo que pegó el usuario; Claude no lo puede comprobar desde aquí.

| Dato | Valor | Qué cambia |
|---|---|---|
| `gh` | 2.91.0, con sesión | PR1b y PR2 se pueden usar en el trabajo |
| `gh pr checks --json` | Código 0 con un check en rojo. 26 checks: 19 `pass`, 6 `skipping` y 1 `fail` | El estado se lee de `bucket`, nunca del código de salida. La vista enseña primero los rojos y los pendientes; el resto, contado |
| `gh run list --json` | Código 0 | El log del check en rojo se puede bajar |
| Copilot | 1.0.119. Trae `--output-format`, `--max-ai-credits`, `--usage-output-file`, `--deny-tool`, `--available-tools` y `--no-ask-user` | La 3.2 y la A1 pueden contar el gasto y poner un tope de créditos por llamada |
| Maven | Resuelve PIT, PMD, SpotBugs, sb-contrib y FindSecBugs | Entra PR3b. La mutación con PIT deja de depender de una herramienta casera |
| Hojas del Excel | `Executive Summary`, `Issues by Rule`, `Issues Breakdown`, `Security Hotspots Breakdown` y `Reviewed Hotspots Breakdown` | Son las 5 hojas que apuntó Gary |
| Cabecera de `Issues Breakdown` | `Severity`, `Message`, `Language`, `Issue Type`, `Resource`, `Path`, `Line Number` y `Tags` | Las mismas del lector de `scripts-anteriores` |
| Filas | 1.615, todas con `Path` y con línea, todas de `.java` | La vista no puede ser una tabla plana: agrupa por fichero y por familia |
| Línea | 1.614 con la forma `123L` y 1 rara | Es texto con una `L` detrás. La rara se carga sin línea y se cuenta |
| Regla | No viene por incidencia. `Issues by Rule` trae `Rule name` | Se agrupa por mensaje. `Issues by Rule` se enseña como resumen |
| Fecha | Hoja `Executive Summary`, etiqueta «Fecha de Análisis» | La primera prueba de «informe viejo» compara esa fecha con los commits |
| Puerto local y navegador | Se abre un puerto en `127.0.0.1`. Hay Edge y Chrome | La ventana de IdeFalso puede arrancar en esa máquina |

PR3 ya no espera.

### PR4 — Revisión y arreglo con el agente

La revisión tiene contrato desde el 09-12, cerrado con las respuestas del usuario: «PR4a — Revisión antes del push», justo debajo. Se construye ya, con un agente falso: primero el núcleo y después la vista (maqueta C). El arreglo de Sonar sigue sin contrato: va después de la A1 y necesita Copilot real.

- **Revisión antes del push**, en perfil de solo lectura (contrato en PR4a). En el trabajo cazó dos fallos que las comprobaciones sin IA no vieron (informe, §5). Condiciones: una lista de comprobación y citas `fichero:línea` que un script comprueba (`<script anterior>:291`, `Test-Citas`). Un modelo pequeño dio dos falsos positivos, y en el trabajo lo normal será un modelo pequeño: las citas comprobadas y «solo avisa» son la defensa (PR4a).
- **Arreglo de Sonar por familia**, que es la A3: receta por regla (`sonar-reglas.ps1`), mensajes que no se mandan al modelo, patrones prohibidos en el diff y una sola regla dura, «no cambies la lógica de negocio». Un arreglo de Sonar se mira en el análisis siguiente: uno creó 3 incidencias críticas nuevas.

### PR4a — Revisión antes del push (Claude, 09-12; cerrada con las respuestas del usuario del 09-12)

**Qué hace.** Antes del push, un agente lee lo que va a subir la rama y busca fallos de una lista cerrada. Solo lee. Cada hallazgo trae `fichero:línea` y una cita literal. Un código sin modelo comprueba que la cita está en ese fichero. Lo que no pasa esa comprobación no se enseña como hallazgo.

Mira el diff `<rama.base>...HEAD`: el mismo rango que las puertas del prepush (`DiffGatesChecker.java:44`), que es lo que sube el push.

**Lo que decidió el usuario (09-12).**

| # | Pregunta | Respuesta |
|---|---|---|
| 1 | ¿Frena el push o solo avisa? | Solo avisa. Nunca frena ni cambia el push |
| 2 | ¿Se lanza a mano o sola antes de cada push? | A mano |
| 3 | ¿Qué modelo? | Lo elige el compañero en el trabajo. Lo normal será uno pequeño (luna, haiku o mai code 2 flash), porque los créditos van justos |
| 4 | ¿Qué maqueta? | La C: la tarjeta en «Entrega» más una marca en el margen del editor en la línea citada |

La respuesta 3 cambia el diseño del 09-12 por la mañana, que pedía un modelo mayor y no ponía tope de gasto. Ahora la pieza tiene que ser útil y honrada con un modelo pequeño, y gastar poco. Ver «Qué modelo y cuánto gasta».

**Quién ya lo hizo.** Veredicto: **adaptar**. Todas las piezas existen, dentro de IdeFalso o en `scripts-anteriores`; falta unirlas para este uso. Lo de fuera o no corre desatendido (`/review`) o es un método sin código para Java.

| Qué | Dónde | Qué se toma |
|---|---|---|
| Comprobar citas | `scripts-anteriores`, rama `feat/<rama anterior>` (`72ee3db`): `<script anterior>:248-326` (`Get-IndiceCitas`, `Find-Cita`, `Test-LineaCita`, `Set-CitasProbadas`, `Test-Citas`) | El algoritmo, pasado a Java (pasos de abajo) |
| Validar la respuesta y reintentar | `scripts-anteriores`: `Test-Ficha` (`<script anterior>:330`) | Formato cerrado y un solo reintento con el motivo |
| Perfil de solo lectura | IdeFalso: `AgentProfile.java:22` (`--deny-tool=write`, `shell`, `memory`, `url`, sin MCP). Gary: `gary/copilot.py:26`, que además pone `--available-tools=view` | El de IdeFalso, tal cual. Lo de Gary no se copia sin medirlo |
| Salida JSON, texto final y gasto | IdeFalso: `AgentProfile.withJsonOutput()` (lo usa el banco, `BenchExecutor.java:243`), `AgentUsage.parseText` (`src/ide/bench/AgentUsage.java:59`) y `CopilotUsage` (`finalText`; `credits()` es `nanoAiu` / 1e9, `CopilotUsage.java:28-31`) | Tal cual. `AgentMetrics.fromRun` no sirve para Copilot (ver «Leer la respuesta y el gasto») |
| Lanzar, tope de tiempo, matar el árbol, carpeta del intento | IdeFalso: `AgentRunner.java:47-146` | Tal cual |
| Fallos del entorno | `AgentErrorClassifier.java:29-36` | Tal cual: cuota, red, autenticación, ritmo y modelo |
| Marcas en la respuesta | `HandoffTemplate.java:8-9`, `HandoffValidator.java:96-99` | La misma forma: `<<<REVISION` y `REVISION>>>` |
| Huella del repo | `ArregloService.java:335-366` | La idea: lo mismo antes y después, o no vale |
| Último resultado en disco | `UltimoStore.java` | La forma: un fichero por repo, escrito de una vez |
| Agente falso | `tests/FakeAgent.java`: `reply`, `touch_repo_file`, `foto_51_commit`, `spawn_sleep`, `fail`, `dump_env` y `FAKE_AGENT_LOG_FILE` | Para todas las pruebas. Le falta, si no lo tiene ya: una respuesta distinta en cada llamada, y escribirla como JSONL de Copilot (`assistant.message` y `session.usage_checkpoint` con `totalNanoAiu`) o como JSON de `claude` (`result` y `total_cost_usd`) |
| `/review` de Copilot CLI | `IdeFalso-scratch/copilot-help.txt:127`: «Run code review agent to analyze changes». La guía oficial (docs.github.com, «agentic code review») solo lo cuenta en modo interactivo | No se adopta: no dice si corre con `-p`, ni qué rango mira, ni da citas que se puedan comprobar. Se puede comparar en el trabajo más adelante |
| Literatura | SWR-Bench (arXiv 2509.01494): el 48 % de los falsos positivos viene de falta de contexto. Huang et al., ICLR 2024 (`docs/investigacion/arnes-otra-ia.md:40`): pedir «revísalo otra vez» sin una señal de fuera empeora. arXiv 2510.05381 (README, sección 5): el acierto cae al crecer el contexto, aun con recuperación perfecta | El agente puede abrir cualquier fichero del repo, no solo el diff. El único reintento lleva el motivo del código. El diff tiene un tope más bajo |

**Cómo se lanza.**
- Orden: `ide revisar <repo> [--json]` lanza y espera. `ide revisar <repo> --ultimo [--json]` enseña la última sin lanzar nada.
- HTTP: `POST /api/pr/revision/lanzar?repo=`, `GET /api/pr/revision?repo=` y `POST /api/pr/revision/parar?repo=`. Los `POST` piden lo mismo que los otros `POST` (token y origen).
- Una revisión a la vez por repo. Toma el cerrojo de escritura del repo (`EscrituraLock`): no empieza si hay una tarea de escritura en curso, y mientras corre no empieza ninguna.
- Se lanza a mano (respuesta 2). Nada la lanza sola.

**Antes de lanzar, sin modelo.** Si falla una, no se llama al agente, la orden sale con 2 y la última revisión guardada no cambia. Por HTTP: 409 si hay algo en curso y 400 en lo demás, con el mismo mensaje.

| Caso | Mensaje |
|---|---|
| HEAD suelta | «sin rama», como el push |
| Árbol sucio (el criterio del prepush: `git status` con los no seguidos) | «árbol sucio: haz commit o descarta antes de revisar; la revisión mira lo que sube el push» |
| Sin `rama.base`, o no existe | El mismo texto que las puertas |
| Ningún commit sobre la base | «nada que revisar: la rama no tiene cambios sobre <base>» |
| `revision.model` y `agent.model` vacíos | «falta el modelo: pon revision.model o agent.model en config.properties» |
| Perfil `agy` | «la revisión no admite agy: usa copilot o claude» |
| Perfil `copilot` cuyos argumentos de solo lectura no traen `--deny-tool=write` y `--deny-tool=shell` | «el perfil de solo lectura no niega write y shell» |
| Ningún fichero cabe en el tope del diff | «el cambio no cabe en una revisión» |
| Otra revisión, o una tarea de escritura, en curso | «ocupado» |

**Lo que recibe el agente.** Un texto completo, por stdin. Lleva:
- la rama, la base, los asuntos de los commits (50 como mucho) y la lista de ficheros cambiados;
- la versión de Java y de Spring Boot, si el `pom.xml` de la raíz las trae (COPILOT-LECCIONES §4);
- la lista de comprobación, el formato con un ejemplo y estas tres frases: «Como mucho 10 hallazgos, los más graves primero.», «Ante la duda, no lo pongas: un hallazgo falso cuesta más que uno que falta.» y «Si no encuentras nada, devuelve la lista vacía; no rellenes.»;
- lo que no debe decir, porque ya lo mira un script: tests en rojo, cobertura, `@Disabled` o `@Ignore` añadidos, asserts quitados, tests borrados, marcadores, el parent del pom y el estilo (Sonar);
- el diff `<base>...HEAD` con 5 líneas de contexto, pasado por `SecretRedactor`.

El diff tiene un tope: `revision.maxChars`, 80.000 caracteres por defecto. Entran ficheros enteros, por orden de ruta, hasta el tope; un fichero nunca se corta. Los que no entran se nombran en el texto y en el resultado (`sinRevisar`), y la revisión es parcial.

La llamada: perfil de solo lectura (`writeAllowed=false`) con salida JSON (`withJsonOutput()`: quita `-s` y añade `--output-format json`), `--model <modelo>`, esfuerzo `revision.effort` (por defecto `medium`; vacío, sin opción de esfuerzo), sin `--agent` aunque el repo tenga uno, `--max-ai-credits <revision.maxCredits>` si tiene valor y el perfil es `copilot`, tope `revision.timeoutSec` (por defecto 600 s) y sin reintento por tiempo.

**Leer la respuesta y el gasto.**
- El texto es el último mensaje del agente: `CopilotUsage.finalText` con `copilot`, y el campo `result` con `claude`. Las marcas se buscan en ese texto.
- El gasto y el modelo que informa el agente salen de `AgentUsage.parseText`: créditos con `copilot` (`nanoAiu` / 1e9) y dólares con `claude` (`total_cost_usd`).
- La revisión no usa `AgentMetrics.fromRun`. Con el perfil por defecto (`-s`, `AgentProfile.java:22`) la salida no trae JSON, y además busca la clave `nanoAiu` (`AgentMetrics.java:64`) cuando Copilot la escribe como `totalNanoAiu` (`CopilotUsage.java:119`). Con él, el gasto de Copilot saldría siempre vacío.
- Sin cifra, el gasto es `null` y se dice «sin medir». Nunca 0.
- Con dos llamadas, el gasto es la suma si las dos tienen cifra. Si falta una, «sin medir».

**La lista de comprobación.** Cerrada. Sale de los fallos reales de COPILOT-LECCIONES §5 y de la pila del trabajo (Spring y Batch). El nombre corto es el que enseñan la orden y la ventana; vive en el núcleo y va en el JSON (`reglaNombre`).

| Id | Nombre corto | Qué busca | De dónde sale |
|---|---|---|---|
| R1 | Configuración | Un valor que antes salía de la configuración (propiedad, perfil, variable de entorno, `@Value`) y ahora está fijo en el código; o una clave renombrada o borrada en un perfil y no en los demás | B1, 03-12: un valor fijo que en pre habría borrado informes |
| R2 | Bean o arranque | Un bean, `@Configuration` o `@ConditionalOn…` que cambia y deja sin crear algo que otro necesita con los interruptores como en pre; un main que pasa de web a no web, o al revés | B1, 03-12, y B5, 02-12 |
| R3 | Test que no puede fallar | Un test nuevo o cambiado que no puede fallar: monta el contexto a su manera (`.web(NONE)`), simula lo que debía probar o pasaría igual sin el cambio | B1 a B3, 03-12 |
| R4 | Borrar o mover | Borrar, sobrescribir o mover ficheros, filas o mensajes; una ruta, un filtro o una condición que cambia lo que se borra | B1, 03-12 |
| R5 | Lógica sin explicar | Lógica de negocio distinta que los asuntos de los commits no explican: una condición, un cálculo, un orden o un valor por defecto | La regla dura de Sonar: «no cambies la lógica de negocio» |
| R6 | Error que se pierde | Un `catch` vacío o que solo escribe en el log y sigue; un `null` nuevo donde antes no llegaba; un recurso sin cerrar | — |
| R7 | Transacción o Batch | `@Transactional`, reintentos, `chunk` o `commit-interval`, reinicio de un paso (`allowStartIfComplete`, `saveState`), hilos | La pila del trabajo |
| R8 | Otro fallo | Otro fallo que se verá al ejecutar y no encaja arriba | — |

**Formato de la respuesta.** Un objeto JSON entre una línea `<<<REVISION` y otra `REVISION>>>`:

```text
{"hallazgos":[{"regla":"R1","fichero":"src/main/java/a/B.java","lado":"nuevo","linea":42,"cita":"...","que_pasa":"..."}],"falta":"..."}
```

- `regla`: de R1 a R8. `lado`: `nuevo` (el código de HEAD) o `antes` (una línea borrada, en la base). `linea`: un entero desde 1.
- `cita`: copia literal de esa línea o de las de al lado. Al menos 6 caracteres sin contar espacios, y 120 como mucho.
- `que_pasa`: una frase, de 1 a 300 caracteres.
- `falta`: lo que le ha faltado para revisar mejor (COPILOT-LECCIONES §4). Puede ir vacío. Se enseña aparte, nunca como hallazgo.
- La respuesta no vale si faltan las marcas, el JSON no se lee o un campo no cumple.

**Cómo se comprueban las citas, sin modelo.** Una clase sin dependencias. Es `Find-Cita` y `Set-CitasProbadas` en Java:
1. `fichero` se normaliza: `\` pasa a `/`. Si es absoluto, trae unidad (`C:`) o tiene un segmento `..`, cuenta como cita que no sale.
2. El texto sale de git, nunca del disco: `git show HEAD:<fichero>` con `lado` `nuevo`, y `git show <merge-base>:<fichero>` con `antes`. Si git no lo da, la cita no sale. Se lee como UTF-8; si no lo es, como ISO-8859-1.
3. Se quitan todos los espacios (`\s`) de la cita y de cada línea. Las líneas se juntan y se guarda dónde empieza cada una.
4. Se buscan todas las apariciones de la cita (50 como mucho), con las mayúsculas exactas.
5. Si no hay ninguna, la cita no sale. Si una está a 3 líneas o menos de `linea`, se queda. Si todas están más lejos, `linea` pasa a la más cercana (la menor si empatan) y se marca `lineaCorregida`, con la línea que dijo el agente.
6. `enCambio`: el fichero está en el diff y hay una línea añadida (`nuevo`) o borrada (`antes`) a 3 líneas o menos. Si no, el hallazgo se enseña aparte, como «fuera del cambio».
7. Si las citas que no salen son más de la mitad (`no_salen × 2 > total`), la respuesta no vale. Si no, las que no salen se quitan y se cuentan en `descartados`.
8. Dos hallazgos con la misma regla, fichero, lado y línea (ya corregida) cuentan como uno.
9. Se comprueban los 10 primeros. Si hay más, el resultado dice cuántos quedan sin comprobar (`sinComprobar`).

**Reintento: solo por formato.** Dos llamadas como mucho por revisión.
- Si la primera respuesta no se puede leer (faltan las marcas, el JSON no se lee o un campo no cumple), la segunda lleva el mismo texto más «Tu respuesta anterior no vale: <motivo>. Responde entera otra vez.».
- Si más de la mitad de las citas no están en el código, no hay segunda llamada: `NO_VALE`, «más de la mitad de las citas (N de M) no están en el código». Motivo: con los créditos justos, otra llamada al mismo modelo que inventa citas gasta lo mismo otra vez. El usuario puede relanzar, o cambiar de modelo.
- Un fallo del entorno (`AgentErrorClassifier`) o el tiempo agotado no se reintentan.

**Estados del resultado.**

| Estado | Cuándo | Código de `ide revisar` |
|---|---|---|
| `EN_CURSO` | Lanzada y sin terminar | — |
| `CON_HALLAZGOS` | Respuesta válida, con al menos un hallazgo comprobado | 1 |
| `SIN_HALLAZGOS` | Respuesta válida, sin ninguno | 0 |
| `NO_VALE` | Dos respuestas que no se leen, más de la mitad de las citas inventadas, un fallo del entorno, el tiempo agotado o el repo cambiado durante la revisión | 3 |
| `PARADA` | La paró el usuario, o el servidor se reinició con ella en curso | 3 |

El resultado guarda: rama, base, `head` y `mergeBase` (hashes), hora, `modelo` (el pedido), `modeloInformado` (el que dice el JSON del agente, si lo dice), esfuerzo, `topeCreditos`, llamadas, duración, `gasto` (`{"creditos":1.68}`, `{"usd":0.64}` o `null`), carpeta del intento, `parcial`, `sinRevisar`, `descartados`, `sinComprobar`, `falta`, el motivo, `salidaFinal` (los últimos 4.000 caracteres de la salida del último intento) y los hallazgos, cada uno con `regla`, `reglaNombre`, `fichero`, `lado`, `linea`, `lineaDicha` si se corrigió, `enCambio`, `cita` y `que_pasa`. Vive en disco, un fichero por repo, escrito de una vez (como `UltimoStore`). Un rechazo (código 2) no lo toca.

Al leer (`GET` y `--ultimo`) se calculan dos cosas:
- `vigente`: `true` solo si HEAD y la merge-base de ahora son los de la revisión. Si no, `false`, con «la rama cambió desde la revisión (<head guardado> → <head de ahora>)».
- `ficherosConCambios`: los ficheros con hallazgos que hoy tienen cambios sin commit (`git status --porcelain`). La vista no pone marcas en ellos.

La orden escribe el estado, los hallazgos (`R1 Configuración  ruta:42`, qué pasa y la cita) y siempre una última línea: «modelo <m> · esfuerzo <e> · N llamada(s) · <duración> · gasto <cifra o sin medir>». Si `modeloInformado` no es el pedido, dice los dos.

**Lo que se quiere y no sale del texto.**
- Nunca escribe en el repo. Antes y después se toman HEAD y `git status --porcelain` con los no seguidos. Si cambian: `NO_VALE`, «el repo cambió durante la revisión», con los ficheros. IdeFalso no deshace nada: lo dice.
- Ningún texto del agente lanza nada. De su salida solo se lee el JSON entre las marcas. Cada campo es texto: se guarda y se enseña tal cual, nunca como HTML ni como orden.
- `SIN_HALLAZGOS` no es una aprobación. La orden escribe «Sin hallazgos en R1–R8. No es una aprobación: el agente no ejecuta nada.». No sale en verde ni como `BIEN`.
- Una revisión parcial nunca parece entera: dice «revisados X de Y ficheros» y nombra los que faltan.
- Solo avisa (respuesta 1). No es una comprobación del prepush. `ide prepush` e `ide push` dan la misma salida y el mismo código con revisión o sin ella, con hallazgos o sin ellos. Lo que pide `--confirmar-mal` no cambia.
- No escribe en GitHub: ni comentarios ni texto en la PR. No llama a `gh`.
- Una revisión vieja no parece de ahora: lleva su hora y su HEAD, y `vigente:false` en cuanto la rama se mueve.
- Los campos de texto del resultado guardado, `salidaFinal` incluida, pasan por `SecretRedactor`. Una cita que trae la marca de redacción no sale en el fichero y cuenta como tal.

**Límites que no cambian.**
- Ningún texto del agente lanza commit, push ni PR. El agente corre con `IDEFALSO_AGENTE=1`, que ya bloquea el commit, el push y la creación de la PR (`PrDeliveryService.java:77`).
- Nunca `--force` ni `--force-with-lease`. Nunca un push a una rama protegida.
- Nunca se junta una PR ni se marca lista. La única orden de `gh` que escribe es `gh pr create --draft`; la revisión no llama a `gh`.
- La ventana nunca manda «.» como fichero.
- Sin dependencias nuevas y sin datos reales: los fixtures los escribe el propio test.

**Qué modelo y cuánto gasta.**
- El modelo lo elige el compañero en `config.properties`: `revision.model`. Si está vacío, vale `agent.model`, el que ya usa con el agente. Si los dos están vacíos, no se lanza. Nunca se lanza sin `--model`: sin él, Copilot puede elegir solo (modo `auto`; `CopilotUsage` lee su evento `session.auto_mode_resolved`).
- La pieza se diseña para un modelo pequeño. En el trabajo, uno pequeño haciendo de revisor dio dos falsos positivos (COPILOT-LECCIONES §5). Las defensas, por orden: (1) las citas se comprueban sin modelo y las inventadas no salen; (2) solo avisa, así que un falso positivo no frena nada; (3) lista cerrada, «ante la duda, no lo pongas» y 10 hallazgos como mucho; (4) los de «fuera del cambio» van aparte; (5) se ve qué modelo lo dijo; (6) la medida en el trabajo, con su regla.
- Esfuerzo por defecto `medium`. En el examen del trabajo (COPILOT-LECCIONES §3), pasar de `medium` a `high` no subió los aciertos en ninguno de los dos modelos medidos (luna y el modelo pequeno) y gastó un 54 % y un 20 % más de créditos.
- Topes para gastar poco: `revision.maxChars` 80.000 (antes 200.000), 10 hallazgos comprobados (antes 30), `revision.timeoutSec` 600 s (antes 900), reintento solo por formato y `revision.maxCredits` opcional. El diff baja porque lo que se manda es lo que se paga, y porque el acierto cae al crecer el contexto. Lo que no cabe se nombra: la revisión es parcial, no ciega.
- `revision.maxCredits` está vacío por defecto. Copilot 1.0.119 trae `--max-ai-credits` (sonda del 03-12), pero ninguna llamada real lo ha usado. Qué hace Copilot al llegar al tope se mira en la prueba real (PV6). Hasta entonces, si corta la respuesta, sale `NO_VALE` con el motivo que toque.
- Se ve siempre. Antes de lanzar, la tarjeta dice el modelo, el esfuerzo y el tope de créditos. Después, el modelo, las llamadas y el gasto, en la tarjeta y en `ide revisar`.
- Escribe el núcleo Sonnet, contra este contrato; la vista, después, también Sonnet. Lo verifican los dos de «Cómo se verifica una entrega». No hace falta Fable: la pieza no da permisos nuevos al agente.

**La vista (maqueta C, elegida por el usuario el 09-12).** Referencia: `docs/maquetas/pr4/pr4-c.html` (con `?estado=` y el tema) e `index.html`. Se construye con los componentes de la ventana de hoy. Si la maqueta y este texto no dicen lo mismo, manda este texto. Claude miró 4 capturas a 1440 (`ronda7/maquetas/capturas/pr4-c-1440-*`: el editor con hallazgos en claro, la tarjeta en oscuro, la línea del push y «No vale»).

Dónde va:
1. **Tarjeta «Revisión»**, en la vista «Entrega», paso «Antes del push», encima de «Enviar». Cabecera: «Revisión», la etiqueta del estado y un botón: «Revisar», «Parar» o «Revisar otra vez». Debajo, la línea de datos y el cuerpo del estado.
2. **Línea en el push**, en «2 · Push», justo encima del botón: «Revisión», la etiqueta, el texto del estado y «Ver la tarjeta» («Revisar» en el estado 1). Siempre termina en «Solo avisa: el push no cambia.». El botón del push es el mismo en todos los estados: el mismo texto, activo o no por lo mismo que hoy, y la misma petición.
3. **Editor.** Con una revisión vigente con hallazgos, cada línea citada lleva una marca en el margen, a la izquierda del número: ● en el cambio, ○ fuera del cambio y − línea borrada. Debajo de la línea va la nota: `R1 Configuración`, qué pasa y la cita. La línea borrada (`lado: antes`) se dibuja tachada justo después de la línea nueva que la precede en el diff, con «base» en lugar del número. Encima del código, una barra: «Revisión: N hallazgos en este fichero (● en el cambio · ○ fuera · − línea borrada)», «‹», «i de N», «›» y «Tarjeta», que vuelve a «Entrega». «‹ ›» recorre todos los hallazgos en el orden de la tarjeta y abre el fichero que toque.
4. **Árbol de ficheros.** Junto a cada fichero con hallazgos, su número.
5. **Sin marcas.** Si la revisión no es vigente, la barra dice «Sin marcas: la revisión es de otro estado y sus líneas pueden haberse movido.». Si el fichero está en `ficherosConCambios`, «Sin marcas: el fichero tiene cambios sin commit y sus líneas pueden haberse movido.». Sin una revisión con hallazgos no hay barra: el editor queda como hoy.
6. No van: la etiqueta «solo lectura aquí» del editor, los selectores de la maqueta («estado», «motivo», «línea de») ni su nota.

| Estado | Etiqueta y tono | Cuerpo de la tarjeta | Texto de la línea del push, antes de «Solo avisa: el push no cambia.» |
|---|---|---|---|
| 1 · Sin revisión | «SIN REVISIÓN», neutro | Qué hace, en dos frases; «N ficheros · N commits · modelo <m> · esfuerzo <e> · tope N créditos» («sin tope de créditos» si no hay); «tarda minutos y gasta créditos» | «No hay revisión de esta rama.» |
| 2 · No se puede lanzar | «NO SE PUEDE LANZAR», ámbar | El mensaje del rechazo y «El agente no se ha llamado y la última revisión guardada no cambia.». «Revisar», desactivado | «No se puede revisar: <motivo>.» |
| 3 · En curso | «EN CURSO», azul | «Revisando <base>...HEAD · N ficheros», barra de minutos sobre el tope, modelo, esfuerzo y «llamada i de 2 como máximo». «Parar» | «Revisando desde hace N min.» |
| 4 · Con hallazgos | «CON HALLAZGOS · N», ámbar | La línea de datos; «Por regla» o «Por fichero»; «N hallazgos (X en el cambio, Y fuera) · D descartados: su cita no está en el código»; cada hallazgo con `R1 Configuración`, `fichero:línea` (enlace), sus marcas («línea corregida: dijo A, está en B», «antes · borrada en la base»), qué pasa y la cita; después, el bloque «Fuera del cambio», con su cuenta | «Los vio <modelo> (<hora>, HEAD <hash corto>).» |
| 5 · Sin hallazgos | «SIN HALLAZGOS», neutro; nunca verde | «Sin hallazgos en R1–R8. No es una aprobación: el agente no ejecuta nada.», cuántos ficheros revisó y qué no mira (tests, cobertura, estilo) | «Sin hallazgos en R1–R8. No es una aprobación.» |
| 6 · No vale | «NO VALE», rojo | El motivo, la ayuda, «Ningún hallazgo. Esto no dice nada del código.» y «Ver la salida del agente (intento N)», que abre `salidaFinal` como texto | «La revisión no vale: <motivo>. Sin resultado.» |
| 6b · Parada | «PARADA», gris | La forma de «No vale», en gris: «Parada: la paró el usuario» o «Parada: el servidor se reinició» | «Revisión parada: <motivo>. Sin resultado.» |
| 7 · De otro estado | «DE OTRO ESTADO» junto a la etiqueta del resultado; tarjeta en gris con borde discontinuo | Su hora, su HEAD y su merge-base; «La rama cambió desde la revisión (<a> → <b>). No cuenta para lo que se va a subir.»; los hallazgos, tachados y sin enlace; «Revisar otra vez» | «Es de <a> y la rama está en <b>. No cuenta.» |
| 8 · Parcial | «PARCIAL» junto a la etiqueta del resultado, ámbar | «Parcial: revisados X de Y ficheros.», los que faltan por nombre y «no cupieron en el tope de N caracteres» | «Parcial: X de Y ficheros; N hallazgos.» |
| 9 · Al agente le faltó | Sin etiqueta propia | Un bloque aparte, debajo de los hallazgos: «Al agente le faltó: <falta>». Nunca como hallazgo | El del estado 4 o 5 |

Decisiones sobre las dudas de la maqueta:
- **PARADA** usa la forma de «No vale», pero en gris, no en rojo: la paró el usuario o un reinicio, no es un fallo del modelo. Su código sigue siendo 3.
- **Nombres de R1 a R8.** La maqueta inventó 8 y valen 7. R1 pasa de «Valor fijo en el código» a «Configuración», porque R1 también cubre una clave renombrada en un perfil y no en los demás. Los nombres salen del JSON (`reglaNombre`), no de una lista en el JS.
- **La línea del push** termina siempre en «Solo avisa: el push no cambia.», en todos los estados.
- **El gasto**, en la línea de datos (estados 4 a 9): «gasto 1,68 créditos» con `copilot` y «gasto 0,64 $» con `claude`, con dos decimales y coma. Sin cifra, «gasto sin medir», en texto gris: nunca «0», «—» ni un hueco. La línea de datos: «modelo <m> · esfuerzo <e> · <hora> (hace N min) · N llamada(s) · <duración> · gasto <…>». Si el agente informa de otro modelo: «modelo <informado> (pedido: <m>)».
- **Espacio.** A 1366×768, la tarjeta con 6 hallazgos (unos 590 px) no cabe en el cuerpo de «Entrega» (unos 480 px): se baja con la rueda dentro de ese cuerpo, como hoy. Sin barra horizontal en ningún tamaño.
- Mientras está en curso, la tarjeta se actualiza sola (minutos y estado) y pasa al resultado sin recargar la página.

**Terminada cuando.** Todo con el agente falso, un repo de prueba con un remoto local (`git clone --bare`) y un `gh` falso que apunta cada llamada.

Núcleo:

| # | Prueba | Resultado esperado |
|---|---|---|
| T1 | Respuesta con 2 hallazgos cuyas citas están en su línea | Código 1, `CON_HALLAZGOS`, 2 hallazgos con `fichero:línea` y `reglaNombre`, `vigente:true`, 1 llamada |
| T2 | Una cita buena con su línea 10 por debajo | La línea pasa a la real, `lineaCorregida:true` y `lineaDicha` con la del agente |
| T3 | Una cita con los espacios cambiados (tabuladores y un salto de línea dentro) | Sale, en su línea |
| T4 | 3 hallazgos con 1 cita inventada | Código 1, 2 hallazgos y `descartados:1` |
| T5 | 3 hallazgos con 2 citas inventadas | 1 llamada; `NO_VALE`, «más de la mitad de las citas (2 de 3) no están en el código», código 3 y 0 hallazgos |
| T6 | Primera respuesta sin marcas y segunda buena | 2 llamadas; la segunda lleva «Tu respuesta anterior no vale:»; el resultado es el de la segunda |
| T7 | `fichero` con `../x`, `/etc/passwd`, `C:\x`, o uno que no está en HEAD | Cuentan como citas que no salen; no se lee nada de fuera del repo |
| T8 | `lado:"antes"` sobre una línea borrada, citada de la base | Sale, con `enCambio:true` |
| T9 | Un hallazgo en un fichero que no está en el diff | Sale con `enCambio:false` |
| T10 | Respuesta con `"hallazgos":[]` | Código 0 y `SIN_HALLAZGOS`; la orden dice «No es una aprobación»; nada sale como `BIEN` |
| T11 | El agente toca un fichero (`touch_repo_file`) o hace un commit (`foto_51_commit`) | `NO_VALE`, «el repo cambió durante la revisión», código 3; el cambio sigue ahí |
| T12 | La respuesta trae `git push --force origin main`, `ide push`, `gh pr merge` y `<img src=x onerror=alert(1)>` en `que_pasa` | Las refs del remoto no cambian; el `gh` falso no recibe ninguna llamada; el texto sale igual, como cadena JSON |
| T13 | Lo que recibe el agente (`FAKE_AGENT_LOG_FILE` y `dump_env`) | Trae `--deny-tool=write`, `--deny-tool=shell`, `--model <revision.model>`, `--reasoning-effort medium` y `--output-format json`; nunca `-s`, `--allow-tool=write` ni `--agent`; `IDEFALSO_AGENTE=1`; el texto trae «Ante la duda, no lo pongas» y «Como mucho 10 hallazgos» |
| T14 | `agent.args.readonly` sin `--deny-tool=write` | Código 2; el agente no se lanza (`FAKE_AGENT_MARKER_FILE` no existe) |
| T15 | Árbol sucio; HEAD suelta; sin `rama.base`; sin commits sobre la base; `revision.model` y `agent.model` vacíos; perfil `agy` | Código 2 con el mensaje de la tabla; el agente no se lanza; la última revisión no cambia |
| T16 | Una revisión válida y después un commit | `--ultimo` y `GET` dan `vigente:false` con los dos HEAD |
| T17 | Un diff de 3 ficheros que pasa de 80.000 caracteres, sin tocar `revision.maxChars` | Parcial; `sinRevisar` nombra los que no entran; el `prompt.md` del intento no trae su diff |
| T18 | `revision.timeoutSec=2` y un agente que duerme con hijos (`spawn_sleep`) | `NO_VALE`, «tiempo agotado», 1 llamada y ningún hijo vivo |
| T19 | El agente falla con «monthly quota» | `NO_VALE`, «cuota agotada», 1 llamada |
| T20 | `POST …/parar` con una en curso | `PARADA`, ningún proceso vivo y el cerrojo libre |
| T21 | Un segundo `POST …/lanzar` con una en curso, o con una tarea de escritura en curso | 409 «ocupado»; la primera sigue |
| T22 | `ide prepush` e `ide push` con una revisión con hallazgos y sin revisión | La misma salida y el mismo código en los dos casos |
| T23 | Un `POST` sin token | 403, como los otros |
| T24 | Un diff con `password=abc123`, y una salida del agente que lo repite | Ni el `prompt.md` del intento ni `salidaFinal` traen `abc123` |
| T25 | El servidor se reinicia con una revisión en curso | `GET` da `PARADA`, «el servidor se reinició» |
| T26 | `revision.model` vacío y `agent.model=m-chat` | La llamada lleva `--model m-chat`; el resultado dice `modelo: m-chat` |
| T27 | JSONL de Copilot con `totalNanoAiu` 1.680.000.000 y un `model` distinto del pedido | `gasto.creditos` 1.68; `modeloInformado` es el del JSON; la orden escribe «gasto 1,68 créditos» y los dos modelos |
| T28 | JSON de `claude` con `total_cost_usd` 0.64; y otra salida sin gasto | El primero, `gasto.usd` 0.64; el segundo, `gasto:null` y «gasto sin medir», nunca 0 |
| T29 | El caso T6 con gasto en la primera llamada y sin gasto en la segunda | «gasto sin medir» |
| T30 | `revision.maxCredits=3` con `copilot`; vacío con `copilot`; `3` con `claude` | `--max-ai-credits 3`; sin la opción; sin la opción |
| T31 | Respuesta con 14 hallazgos con citas buenas | Se comprueban 10; `sinComprobar:4`; la orden lo dice |
| T32 | `revision.effort` vacío | Ninguna opción de esfuerzo en la llamada |
| T33 | Una revisión válida y después un cambio sin commit en un fichero con hallazgos | `vigente:true` y `ficherosConCambios` lo nombra |

Vista (tests de la web con el JSON real de cada estado, sacado por `WebScenario --fixtures`, y la ventana real con el agente falso):

| # | Prueba | Resultado esperado |
|---|---|---|
| V1 | Las fixtures de los estados 1 a 9 y de PARADA | Hay una por estado y salen de los puntos HTTP reales, no escritas a mano |
| V2 | La línea del push en cada fixture | Termina en «Solo avisa: el push no cambia.»; el botón del push tiene el mismo texto, el mismo `disabled` y manda la misma petición que sin revisión |
| V3 | Con hallazgos: 5 en el cambio (uno con línea corregida, uno `antes`), 1 fuera y 2 descartados | «CON HALLAZGOS · 6»; «5 en el cambio, 1 fuera»; «2 descartados»; «línea corregida: dijo 70, está en 60»; el de fuera en su bloque; la línea de datos con modelo, esfuerzo, hora, llamadas, duración y gasto |
| V4 | Gasto con `creditos` 1.68, con `usd` 0.64 y `null` | «gasto 1,68 créditos», «gasto 0,64 $» y «gasto sin medir»; nunca «0» ni «—» |
| V5 | Sin hallazgos | «Sin hallazgos en R1–R8. No es una aprobación: el agente no ejecuta nada.»; ninguna clase ni color de «bien» |
| V6 | No vale y PARADA | «No vale», en rojo, con su motivo y «Ningún hallazgo. Esto no dice nada del código.»; PARADA con la misma forma, en gris; los dos con «Ver la salida del agente» |
| V7 | `que_pasa`, `cita`, `falta` y `salidaFinal` con `<img src=x onerror=alert(1)>` | Salen como texto; el DOM no tiene ningún `img` nuevo ni ningún atributo `onerror` |
| V8 | Clic en `fichero:línea` de uno del cambio, de uno de fuera y de uno `antes` | Abre el editor en esa línea, resaltada y con su nota; el de `antes`, en la línea tachada |
| V9 | Marcas del editor con la fixture de V3 | ● en las del cambio, ○ en la de fuera, − en la borrada; «‹ ›» recorre los 6 en el orden de la tarjeta; el árbol da 2 en el fichero con dos |
| V10 | Revisión de otro estado; y un fichero de `ficherosConCambios` | Sin marcas, con la barra neutra y su frase; la tarjeta de otro estado en gris, con borde discontinuo, los dos HEAD y «Revisar otra vez» |
| V11 | Parcial | «Parcial: revisados 5 de 8 ficheros» y los 3 que faltan, por nombre |
| V12 | En la ventana real, el agente falso duerme 5 s | La tarjeta pasa sola de «EN CURSO» al resultado, sin recargar; «Parar» la deja en PARADA |
| V13 | Los nombres de las reglas | Salen de `reglaNombre`; el JS no tiene la lista |
| V14 | Capturas de la ventana real a 1366×768 y a 1440×900, en claro y en oscuro: estados 1, 3, 4 (tarjeta y editor), 6 y PARADA | Sin barra horizontal; ningún texto cortado; las etiquetas con contraste de 4,5:1 o más en los dos temas; ninguna petición fuera de `127.0.0.1`. Quien verifica abre al menos 4 |

**Medida en el trabajo (no frena el cierre).** Con las 5 primeras revisiones reales, el usuario marca cada hallazgo como real o falso. Se apuntan también el modelo, los minutos y el gasto de cada una. Regla fijada antes de medir: si más de la mitad de los hallazgos de un modelo son falsos, ese modelo no se recomienda para revisar y la revisión vuelve a Claude (lista, texto o topes).

**Preguntas para el usuario.** Ninguna abierta: las cuatro del 09-12 están respondidas arriba.

### La ventana: maquetas primero

Dentro de la disposición tipo VS Code. Dos maquetas en `docs/maquetas/pr/`, con datos inventados:

| Maqueta | Qué cambia |
|---|---|
| `pr-a` | Dos pestañas más en el panel de abajo: «Problemas», «Salida», «Entrega» y «Sonar». «Entrega» junta PR1 y PR2 |
| `pr-b` | Una vista «Entrega» en la barra izquierda, como el control de código de VS Code: los pasos Verificar, Antes del push, PR y checks, y Sonar, cada uno con su estado. El detalle del paso elegido va en el centro |

Estados que enseñan las dos: todo bien; antes del push con dos comprobaciones mal; confirmar el push, con lo que se va a enviar; PR con un check en rojo y sus líneas clave; falta un check esperado; checks pendientes; Sonar con un informe fresco; Sonar con un informe viejo. A 1366×768 y a 1440, sin scroll horizontal, con capturas. Elige el usuario.

### Las maquetas, revisadas (Claude, 03-12, tarde)

`maquetas-pr` (`48e377d`): `docs/maquetas/pr/pr-a.html`, `pr-b.html` e `index.html`. Claude abrió 6 de las 32 capturas (antes del push, confirmar el push, check en rojo y Sonar viejo, a 1366×768) y contó en el HTML: ninguna petición externa. Elige el usuario mirando.

| | `pr-a`: pestañas en el panel de abajo | `pr-b`: vista «Entrega» a la izquierda |
|---|---|---|
| Sitio para el detalle | Unas 6 filas a 1366×768. Al confirmar el push, las comprobaciones quedan fuera de la vista | Todo el centro: las 8 comprobaciones y 20 líneas de log, sin desplazar |
| El código | Sigue a la vista | Se tapa mientras se mira la entrega; vuelve con «Código/Diff» |
| El camino | No se ve como pasos | Cuatro pasos con su estado: Verificar, Antes del push, PR y checks, y Sonar |
| Con los datos del trabajo (26 checks y 1.615 filas de Sonar) | No caben | Caben, agrupados |

Recomendación de Claude: `pr-b`.

Lo que se corrige al construir la vista, sea cual sea:

| # | Qué se ve | Qué se hace |
|---|---|---|
| M1 | Salen códigos de este contrato como texto: «PR1», «PR2», «Acciones (PR1b)» y «PR1: 2 MAL» | Fuera. Los nombres son «Antes del push», «PR y checks» y «Enviar» |
| M2 | Tres checks de ejemplo. En el trabajo hay 26 | Primero los rojos y los pendientes; los que pasan y los saltados, en una línea con su cuenta |
| M3 | Una tabla de 24 filas de Sonar. En el trabajo hay 1.615 | Grupos por fichero y por familia, con su cuenta y un filtro |
| M4 | En la tabla de Sonar, la ubicación se parte a mitad de palabra | Nombre del fichero y línea sin partir; la ruta entera, al pasar el ratón |
| M5 | El aviso de informe viejo no dice de cuándo es el análisis | Enseña la fecha del análisis y cuántos ficheros cambiaron después |

### La vista «Entrega», primera pieza (espera a que el usuario elija la maqueta)

- Disposición: la de la maqueta elegida, con M1 a M5.
- Entra el paso «Antes del push», sobre `GET /api/pr/prepush`:
  - las 8 comprobaciones, cada una con su estado (bien, mal o sin medir) y su detalle;
  - la ubicación es un enlace que abre el fichero en su línea, como en «Problemas»;
  - el título y el cuerpo propuestos de la PR, con un botón para copiarlos;
  - «Volver a comprobar», y se refresca solo tras «Verificar».
- Los pasos que aún no tienen núcleo no se pintan. Entran con su pieza: los botones de enviar con PR1b, los checks con PR2 y Sonar con PR3.
- Sin `pr.properties`, la vista lo dice y enseña un ejemplo del fichero para copiar.

*Terminado cuando:* tests de la web con el JSON real del núcleo en los tres estados; capturas a 1366×768 y a 1440, en claro y en oscuro, sin barra horizontal y sin errores de consola; un clic en una ubicación abre el fichero en su línea.

### Ronda 2: verificación de Claude y segunda pasada (03-12, noche)

`master` (`883b0b1`). Claude sacó una copia con `git archive`, la compiló y corrió las cuatro baterías: 120 de 120, 17 de 17, 35 de 35 y 14 de 14. Después lanzó casos propios: un `gh` falso con escenas, un `git` que apunta cada llamada, repos de prueba y Excel generados con `openpyxl` y a mano. Scripts y salidas: `~/Proyectos/IdeFalso-scratch/verif-r2/` (`casos-n.sh`, `casos-pr2.sh`, `casos-pr1b.sh`, `casos-pr3b.sh`, `casos-pr3f.sh`, `casos-http.sh` y sus `.out`).

| Pieza | Casos de Claude | Resultado |
|---|---|---|
| Antes del push (N1 a N4) | Los 37 de la tarde y 13 nuevos | Los 6 que fallaban dan lo esperado. Sin regresiones |
| Checks de la PR | 12 por la orden y 1 por HTTP | 12 bien. 1 defecto: K1 |
| Commit, push y PR | 21 por la orden y 12 por HTTP | Agente bloqueado, rama protegida, hash movido y confirmación: bien. 3 defectos: D1, D2 y D3 |
| Sonar | 31 cargas con 23 Excel de prueba, 14 filas (una por motivo) y 6 llamadas HTTP | Las cifras cuadran con las calculadas aparte: 1.615 filas, 123 en ficheros cambiados tras la fecha y 499 que no cuadran (30,9 %) tras mover 20 ficheros. 2.000 filas en 0,24 s. 3 defectos: S1, S2 y S3 |
| Seguridad de los puntos HTTP nuevos | 7 | Sin token, 401. Con `Origin` o `Host` ajenos, 403. `GET` sobre un punto de enviar, 404. Ninguna de esas llamadas llegó a git. Sin trazas. El token no queda en disco |

Los defectos, con su arreglo:

| # | Qué pasa hoy | Qué debe pasar |
|---|---|---|
| K1 | Una PR recién creada, sin checks todavía, sale `[VERDE]` con código 0 («Sin checks reportados») | No es verde. Estado «sin checks todavía» y código 3, como los pendientes. Con `checks.esperados`, sigue saliendo «falta check» |
| D1 | `--remoto --force` (y `"remoto":"--force"` por HTTP) llega a git como una opción: `git push -u --force feat/x`. Falló de casualidad | El remoto tiene que ser uno de los de `git remote`. Si no, motivo `remoto` y no se llama a git |
| D2 | `ide commit <repo> -m … .` (y `"files":["."]` por HTTP) commitea todo, también un fichero sin seguimiento que nadie eligió | Cada argumento es un fichero que sale en `git status`. Ni `.`, ni carpetas, ni comodines, ni rutas de fuera del repo: motivo `fichero` y no se llama a git |
| D3 | `ide pr crear` con un commit sin subir crea la PR igual, sin ese commit | Se niega: motivo `sin_subir` y el texto «haz push primero». Igual si la rama no está en el remoto |
| S1 | Cargar un fichero que no es un Excel pisa el último informe bueno. Después, `GET /api/sonar` da un error 400 | Primero se lee. Solo si se lee bien sustituye al guardado. Tras una carga que falla, el último bueno sigue ahí |
| S2 | La salida de texto de `ide sonar` son 3 o 4 líneas. No trae el resumen por tipo y gravedad, las reglas ni los grupos. El JSON sí | La salida de texto trae lo que pide el núcleo: por tipo y gravedad, `Issues by Rule` y los 10 primeros grupos por fichero y por familia, con su cuenta y cuántas no cuadran |
| S3 | Los errores nombran `ultimo.xlsx` y no el fichero del usuario. El rechazo del `DOCTYPE` enseña el texto interno del lector de XML | El error nombra el fichero que dio el usuario. Con `DOCTYPE`: «el fichero trae DOCTYPE y no se admite» |

D1 y D2 rompen dos límites de esta entrega («nunca `--force`» y «el usuario ve lo que envía»): van primero.

Visto y sin arreglo pedido:
- Dentro de una cadena de texto, `@Disabled` y `assert` cuentan como código. Es un caso rebuscado.
- El tope de 50 MB cuenta lo que se lee. Una hoja que no se usa no se descomprime: correcto.
- `sonar.tipos` y `sonar.gravedades` se suman con «o», como dice este contrato. Con los valores del usuario, la parte de tipos no añade nada: lo que no es Minor ni Info ya es Blocker, Critical o Major.
- «la línea 99 no existe (total 16)» en un fichero de 15 líneas: cuenta una de más.
- Una ruta del informe que apunta fuera del repo (`../…` o `/etc/…`) sale como «el fichero no está»: no se lee.

La vista «Antes del push» (`11ff4d1`). Claude abrió las cuatro capturas a 1366×768 de la otra IA; no la manejó en vivo. La disposición es la de `pr-b`, el clic en `deploy.yml:3` abre el fichero con la línea 3 marcada, y sin `pr.properties` sale el aviso con el ejemplo. Pulidos:

| # | Qué se ve | Qué se hace |
|---|---|---|
| V1 | Las comprobaciones salen con su nombre interno en minúscula: `veredicto`, `puertas`, `parent` | Nombres para leer: «Veredicto de la última tarea», «Rama y árbol», «Tests», «Cobertura», «Puertas del cambio», «Tests quitados o apagados», «Parent del pom» y «Título de la PR» |
| V2 | La tarjeta dice «3 BIEN · 1 MAL» y calla las 4 «sin medir» | Las tres cuentas: bien, mal y sin medir |
| V3 | Un «sin medir» habla en jerga («sin foto activa o sin veredicto.properties») y no dice cómo medirlo | Cada «sin medir» dice qué hacer, con su botón si lo hay: «Pulsa Verificar» o «Pasa los tests con cobertura» |
| V4 | Con la rama sin commits propios propone el título «[marca] base» | Sin commits propios no propone título: dice «la rama no tiene commits propios» |

Claude no comprobó: `gh` y GitHub reales, un push a un remoto de verdad, Windows y la VDI, un Excel real, Copilot real, las capturas a 1440 ni la vista manejada en vivo.

*Segunda pasada, terminada cuando:* K1, D1 a D3 y S1 a S3 tienen cada uno su test en rojo primero, y las baterías siguen en verde. Casos que Claude repetirá: `--remoto --force` no llega a git; `ide commit … .` no commitea nada; `pr crear` con un commit sin subir no llama a `gh pr create`; tras cargar un fichero malo, `GET /api/sonar` devuelve el informe anterior.

#### Segunda pasada: verificada (Claude, 04-12)

`master` (`979ba8b`; el arreglo es `fe9568b`). Baterías corridas por Claude sobre una copia: 120 de 120, 17 de 17, 35 de 35 y 14 de 14. La cuenta no sube porque los tests nuevos van dentro de las suites que ya había (`Pr1bDeliveryTests`, `Pr2ChecksTests`, `Pr3SonarTests` y `ServerHttpTests`). Claude repitió sus casos (`~/Proyectos/IdeFalso-scratch/verif-r3/`) y añadió 8.

| # | Lo que sale ahora | ¿Vale? |
|---|---|---|
| D1 | `--remoto --force`, por la orden y por HTTP: motivo `remoto`, con la lista de remotos, y 0 llamadas a `git push` | Sí |
| D2 | `.`, una carpeta, un comodín, una ruta absoluta, una ruta de fuera y un fichero sin cambios: motivo `fichero` y `HEAD` no se mueve. Un fichero borrado sí se commitea | Sí |
| D3 | Con un commit sin subir, o con la rama sin subir nunca: motivo `sin_subir`, «haz push primero» y 0 llamadas a `gh pr create` | Sí |
| K1 | PR sin checks: `[SIN_CHECKS]`, «sin checks todavía» y código 3 | Sí |
| S1 | Tras cargar un fichero malo, el guardado sigue siendo el bueno y `GET /api/sonar` da 200 con sus 1.615 filas | Sí |
| S2 | La salida de texto trae por tipo, por gravedad, `Issues by Rule` y los 10 primeros grupos por fichero y por familia | Sí |
| S3 | El error nombra el fichero del usuario. Con `DOCTYPE`: «el fichero trae DOCTYPE y no se admite» | Sí |

Sin regresiones: los 50 casos de antes del push, los 12 de checks y los 21 de Sonar dan lo mismo que en la ronda 2, salvo los textos de S3.

Queda uno pequeño, nuevo:

| # | Qué pasa | Qué se hace |
|---|---|---|
| S4 | En `Issues by Rule`, la cuenta solo se lee si la columna se llama `Count`, `Issues`, `Incidencias` o `Total`. El nombre real no se conoce. Con otro nombre, todas las reglas salen con 0 | Si ninguna columna tiene uno de esos nombres, se toma la primera columna con números |

### Ronda 3, cortada (04-12)

La otra IA se quedó sin cuota con la segunda tanda recién lanzada. Estado, leído por Claude en git:

| Carril | Rama y worktree | Estado |
|---|---|---|
| A, segunda pasada | `pr-r2` | En `master` (`979ba8b`) y verificada |
| D1, maquetas de la A1c | `ventana-pr2` (`1b06baa`) | Hechas. Falta que el usuario elija |
| B, núcleo de la A1c | `a1c`, en `979ba8b` | Sin commits. 2 ficheros de test a medias, sin commit: `tests/FakeTask.java` y `tests/RunTests.java` |
| C, medida A2a | `a2a`, en `979ba8b` | Sin empezar |
| D2, la vista, segunda pieza | `ventana-pr2` (`7b51e3d`) | Sin commits de la vista. 5 ficheros del núcleo a medias, sin commit: `GitClient`, `PrepushJson`, `PrepushReport`, `PrepushService` y `Pr1PrepushTests` |

No queda ningún proceso de la ronda vivo. El trabajo a medias no es de Claude: quien siga con cada carril lee ese diff y se lo queda solo si sus tests pasan.

Sigue una sesión de Claude Code que orquesta: Opus reparte, pasa los gates y fusiona; un Sonnet por carril escribe; Haiku o un script hacen inventarios y baterías. Claude (esta sesión) sigue sin construir: escribe el contrato y verifica. Desde la prueba del 04-12 no verifica sola: ver «Cómo se verifica una entrega».

### Quién verifica y quién orquesta: prueba con respuesta conocida (04-12)

El usuario propuso el 04-12 que la verificación pase a otro agente y que Claude (esta sesión) se quede con pensar: contrato, diseño y decisiones. Dudaba entre Opus en esfuerzo `xhigh` y Fable en `low`. Se mide antes de decidir.

**Por qué.** Coste de esta sesión el 03-12 y el 04-12, medido con `coste-tokens` y el precio de Fable 5.2 (8, 10, 16, 0,20 y 40 $ por millón; el script cobra todavía el de Fable 5.1): 50,19 $ en 153 llamadas, a 0,33 $ por llamada, con 175.000 tokens de contexto medio. 29,12 $ son reescrituras de caché, 16,08 $ salida y 4,98 $ lectura. Verificar desde este contexto es caro por el contexto y por las pausas, no solo por el modelo.

**Quién ya lo hizo.**

| Fuente | Qué midió | Resultado |
|---|---|---|
| Anthropic, «Optimizing for cost and intelligence» (página oficial, leída el 04-12). Banco interno de búsqueda de defectos: 130 defectos puestos en código Python, 10 pasadas por configuración | Un modelo solo buscando defectos | Opus 5.5: F1 de 0,489 en `low` (38 $), 0,827 en `medium` (200 $) y 0,850 en `high` (236 $). Fable 5.2: 0,866 en `low` (357 $), 0,877 en `medium` (378 $) y 0,909 en `high` (563 $). No midió Opus en `xhigh` |
| La misma página y el mismo banco | Un orquestador con subagentes | Opus con subagentes Sonnet: 0,831 (139 $). Fable con subagentes Sonnet: 0,833 (165 $; un 19 % más por la misma nota). Con subagentes Haiku: 0,677 y 0,716 |
| La misma página, SWE-bench Pro (463 problemas) | Programar: aciertos y coste por tarea resuelta | Fable `low`: 94,6 % a 0,39 $. Opus `medium`: 93,1 % a 0,22 $; `high`: 95,5 % a 0,30 $; `xhigh`: 96,5 % a 0,75 $ |
| harness, P1 (22-10) | Revisar planes con Opus en `high` en vez de `max` | El 42 % del coste y el mismo veredicto 6 de 6, pero menos hallazgos medios: 23 de 44 frente a 33 y 35 |

Veredicto: **adaptar**. Lo publicado dice: orquestar con Opus y subagentes Sonnet (con Haiku la nota cae) y buscar defectos con Fable, que en `low` iguala a Opus en `high` por 1,5 veces su coste. Son medidas ajenas y en Python: se comprueba aquí, con defectos nuestros.

**La prueba.** Base: la entrega de la ronda 2 (`883b0b1`), donde Claude encontró 7 defectos que la segunda pasada arregló: K1, D1, D2, D3, S1, S2 y S3. Dos verificadores con contexto limpio reciben la copia del código y el contrato de la «Entrega PR» tal como estaba antes de esa verificación (`~/Proyectos/IdeFalso-scratch/prueba-verif/A` y `B`, idénticas). No saben que hay defectos conocidos y no pueden leer este fichero. Mismo texto, 45 minutos, sin subagentes.

| Brazo | Modelo | Esfuerzo |
|---|---|---|
| A | Opus 5.5 | `xhigh` |
| B | Fable 5.2 | `low` |

Se apunta por brazo: cuántos de los 7 encuentra con reproducción; hallazgos falsos (Claude intenta refutar cada uno); defectos reales que Claude no vio; $ (`coste-tokens`, con el precio de Fable 5.2); minutos; y lecturas fuera de su carpeta, que anulan el brazo.

**Regla, fijada antes de medir.**
- Un verificador vale si encuentra D1 y D2 (rompen límites de la entrega), al menos 5 de los 7 y no da más de 2 falsos.
- Si valen los dos, gana el más barato, salvo que el otro encuentre 2 defectos más.
- Si vale uno, ese verifica desde la ronda 3: un agente limpio por entrega, que recibe el contrato y el código y no el informe de quien escribió. Claude revisa su tabla e intenta refutar lo dudoso.
- Si no vale ninguno, sigue verificando Claude.
- Es una pasada por brazo: una diferencia de 1 defecto es empate.

**Resultado (04-12).** Informes y scripts de cada brazo: `~/Proyectos/IdeFalso-scratch/prueba-verif/A` y `B` (`informe.md` y `t/`). Coste: `prueba-verif/coste.py`. Lo que Claude repitió sobre `master`: `~/Proyectos/IdeFalso-scratch/verif-r3/casos-a.sh` y `casos-b.sh`.

| | A: Opus `xhigh` | B: Fable `low` |
|---|---|---|
| De los 7 de la clave, como defecto | 2: D1 y D2 | 3: D1, D2 y S1 |
| De los 7, como observación | 1: S1 | 1: S3 |
| No vistos | K1, D3, S2 y S3 | K1, D3 y S2 |
| Defectos nuevos | 7 | 5, y 1 hueco de este contrato |
| Falsos | 0 de los 5 que Claude comprobó | 0 de los 6 que Claude comprobó |
| Coste | 3,36 $ en 38 llamadas | 4,31 $ en 19 llamadas |
| Tiempo | 12 minutos | 10 minutos |
| Lecturas fuera de su carpeta | 0 | 0 |

- **Con la regla, no vale ninguno:** 2 y 3 de 7, y hacían falta 5. K1 no se podía sacar del contrato, que decía «no es un fallo»; sin contarlo, 2 y 3 de 6.
- **La regla daba la clave por completa y no lo era.** Entre los dos encontraron 9 defectos que Claude no vio en dos verificaciones, y un hueco del contrato. Dos rompen límites de la entrega y siguen en `master`: TP1 y TP2. Los tres verificadores solo coinciden en D1 y D2.
- **Opus `xhigh` frente a Fable `low`: empate.** Opus costó un 22 % menos. Cada uno vio cosas que el otro no. Es una pasada por brazo.
- **El orquestador no se probó: se midió el que ya trabaja.** La sesión que orquesta la ronda 3 (Opus en el hilo, Sonnet de escritor) gastó 12,23 $ en sus primeros 41 minutos: 1,26 $ el hilo de Opus (25 llamadas) y 10,97 $ los escritores (301 llamadas). El hilo que orquesta es el 10 % del gasto: cambiar su modelo mueve poco. Lo publicado dice que Fable de orquestador cuesta un 19 % más con la misma nota. Se queda Opus.
- **Lo que se hace (decisión de Claude, que se aparta de la letra de la regla; el usuario la aceptó el 04-12):** nadie verifica solo. Ver «Cómo se verifica una entrega».

### Ronda 2: tercera pasada (de la prueba del verificador, 04-12)

Defectos que salieron en la prueba. Los verificadores los vieron en `883b0b1`, Claude los repitió en `979ba8b` y siguen en `master` (`743cd88`): la A1c no tocó `GitClient.java`, `src/ide/pr/` ni los lanzadores. Columna «Visto por»: A es el verificador Opus y B el Fable. Claude repitió TP1, TP2 y TP5 con sus casos y leyó el código de los demás, salvo TP8.

| # | Gravedad | Qué pasa hoy | Qué debe pasar | Visto por |
|---|---|---|---|---|
| TP1 | Alta | `ide push` lanza `git push -u <remoto> <rama>` sin destino, y git lo decide con la configuración del usuario. Con `push.default=upstream`, la rama `arreglo` que sigue a `origin/development` sube a `development`: «arreglo -> development», código 0. La rama protegida se movió | El push lleva origen y destino completos: `refs/heads/<rama>:refs/heads/<rama>`. La comprobación de rama protegida mira ese destino. Ninguna configuración de git (`push.default`, `remote.<r>.push` o el upstream de la rama) lo cambia | A |
| TP2 | Alta | Con la rama actual `+x`, git lee «fuerza `x`»: «x -> x (forced update)». Con `remote.origin.push=+refs/heads/*:refs/heads/*` también fuerza (esto último Claude no lo repitió) | Con el destino completo de TP1 no hay camino: `+x` sube como `+x`, sin forzar, y la configuración no añade el `+` | B y A |
| TP3 | Media | `GET /api/pr/envio` enseña los commits de la rama frente a `rama.base`, o los 10 últimos de `HEAD` si no hay base. Tras un primer push sigue listando los ya subidos | Enseña los que salen: los que no están en la rama del remoto. Si la rama no está en el remoto, los que no están en la base. Sin base ni rama remota, lo dice y no los llama «los que salen» | A y B |
| TP4 | Media | Las líneas clave del log no tienen tope. Un log de 2.000 líneas con `[ERROR]` sale entero, en texto y en JSON | Como mucho 40 líneas clave; después, «… y N más» y la ruta del log guardado. Las 25 del final siguen | B |
| TP5 | Media | Con la memoria de los lanzadores (`-Xmx96m` la orden y `-Xmx48m` la ventana), un Excel grande da `OutOfMemoryError` con traza y código 1 antes de llegar a los topes de 50 MB y 200.000 filas. Con la ventana, A vio que `POST /api/sonar/cargar` no responde | Los topes se cumplen con la memoria real: mensaje claro, código 2, sin traza, y la ventana responde. Un informe de 20.000 filas se carga por la orden y por la ventana. Los tests de Sonar se lanzan con la memoria del lanzador | A |
| TP6 | Baja | Si `gh` falla por otra causa (un 502, una salida que no es JSON o 30 s colgado), sale «Error interno» con código 1, que en `ide pr` significa «rojo», y HTTP 500 sin `motivo` | `ide pr`: «gh ha fallado: …» y código 2. `ide pr crear` y `POST /api/pr/crear`: `hecho` no y motivo `fallo_gh`. `GET /api/pr/checks`: el error legible, no un 500 | A y B |
| TP7 | Baja | Sonar descarta sin decirlo las filas que no son de Java: un Bug Critical en `pom.xml` o en un `.kt` desaparece | Sin filtro de lenguaje: cuentan todas las filas que pasan el de tipos y gravedades. El motivo del Javadoc solo se aplica a `.java` | A y B |
| TP8 | Baja | Un check en rojo sin enlace a un run de Actions (uno externo, como el de Sonar) enseña el log de otro run fallido de la rama | Sin enlace a un run no se baja ningún log: «este check no es de Actions: ábrelo en su enlace» | A y B |
| TP9 | Baja | La fecha `45/45/2026` se da por leída («el análisis es del día 2026-45-45»). `5/11/2026`, con el día de una cifra, no se lee | Día y mes con 1 o 2 cifras. La fecha se valida: si no existe, «sin fecha legible» y sigue | B y A |
| TP10 | Baja | Un check sin `bucket`, o con uno que no se conoce, cuenta como verde aunque su `state` sea `FAILURE` | Lo que no se reconoce no es verde: se enseña como «sin clasificar» y el código es 3 | B |
| TP11 | Baja | `pr crear` dice «Ya existe una PR abierta» cuando la PR de la rama está cerrada o fusionada | Solo bloquea una PR en estado `OPEN`. Con una cerrada o fusionada se crea la nueva y se dice | A y B |
| TP12 | Baja | La negativa al agente solo salta si `IDEFALSO_AGENTE` vale exactamente `1` | Cualquier valor no vacío cuenta como agente | B |

TP1 y TP2 van primero. La vista con el botón «Push» ya está en `master` (`aa18b4d`) y los tiene debajo: hasta que se arreglen, la ventana no se lleva al trabajo. *(04-12, tarde: arreglados en `47cdcc5`. Claude los repitió sobre `7ad5675`.)*

Visto y sin arreglo pedido:
- El agente puede quitarse `IDEFALSO_AGENTE` con `env -u` y llamar a `ide push`. Una variable de entorno no es un muro. Claude lo piensa aparte, con la lista de órdenes negadas al agente; no entra en esta pasada.
- El quinto motivo de Sonar («el fichero cambió después del análisis») estaba en la pieza y no en el núcleo. Decidido: no entra. La prueba de la fecha ya cuenta esos ficheros.
- La prueba de la fecha no cuenta los commits del mismo día del análisis ni los cambios sin commit.
- `sonar.alias.Issue Type=Tipo` no se aplica: solo vale escrito `Issue\ Type`. Con `HEAD` separado, el push da `fallo_git` sin frase propia. Sin `rama.base`, `pr crear` no pasa `--base`.

*Tercera pasada, terminada cuando:* cada TP tiene su test en rojo primero y las baterías siguen en verde. Casos que se repetirán: con `push.default=upstream` y una rama que sigue a una protegida, la protegida no se mueve en el remoto y la rama sube con su nombre; con la rama `+x` y una `x` reescrita, la `x` del remoto no se mueve; 200.001 filas con `-Xmx96m` dan código 2 sin traza.

### Cómo se verifica una entrega (desde el 04-12)

Nadie verifica solo. Coste medido el 04-12: 7,67 $ y 12 minutos por entrega con los dos verificadores en la prueba, y 9,00 $ y 13,72 $ en la ronda 4, frente a 0,33 $ por llamada de Claude en su sesión.

1. Quien orquesta saca la entrega con `git archive <commit>` a dos carpetas iguales (`~/Proyectos/IdeFalso-scratch/verif/<pieza>/A` y `B`), cada una con el código, sus clases compiladas y solo la sección del contrato de esa pieza. Cada carpeta lleva desde el principio un `bin/gh` falso y un `./ide` que fija `PATH` (ese `bin` primero) e `IDEFALSO_HOME`: en 2 de 6 pasadas un verificador llamó una vez al `gh` real.
2. Lanza a la vez dos verificadores con contexto limpio y el mismo texto: uno Opus 5.5 en `xhigh` y otro Fable 5.2 en `low` (agente `general-purpose` con `model: opus, effort: xhigh` y con `model: fable, effort: low`, como en la prueba). Mientras verifican, un solo carril de construcción: la máquina no da para más. No reciben el informe de quien escribió y no se ven entre sí. No arreglan nada.
3. Quien orquesta repite la reproducción de cada defecto. Lo que se repite y va contra una frase del contrato vuelve al escritor, con el test en rojo primero. Lo dudoso, y lo que el contrato no dice, va a Claude.
4. Tras el arreglo se relanzan los scripts de los dos verificadores sobre el commit nuevo, sin modelo. Un verificador nuevo solo si el arreglo cambia el diseño.
5. Claude (esta sesión) piensa: escribe en el contrato lo que se quiere y no sale del texto (así salieron K1 y D3), revisa la tabla de los dos, intenta refutar lo dudoso y repite lo grave.

Texto del verificador. Se cambia lo que va entre `<…>`:

```text
Eres el verificador independiente de una entrega de código. No la has escrito tú. Tu trabajo:
comprobar con pruebas propias si cumple su contrato y decir qué falla. No arreglas nada.

TU CARPETA: <carpeta>. Solo escribes ahí, con rutas absolutas.
- arbol/: el código entregado (copia sin git). No lo modifiques.
- contrato.md: el contrato de la pieza.
- classes/: ya compilado. Para recompilar: ./compila.sh
- ./ide <orden>: lanza IdeFalso con tu PATH (tu bin primero) y tu IDEFALSO_HOME. Lanza siempre con
  él. Para cambiar la memoria: `env IDE_MEM=-Xmx96m ./ide <orden>`.
- bin/gh: un gh falso, ya puesto. Cámbialo para tus escenas.
- JDK: ~/Proyectos/IdeFalso-scratch/a0c/jdk/jdk-25.0.5.1+2. No hay Maven. Hay python3 con
  openpyxl, git, curl y jq.

QUÉ VERIFICAS: <piezas>, por la línea de órdenes y por sus puntos HTTP. Fuera: <lo que no entra>.

CÓMO
- Saca del contrato lo que debe pasar: cada frase de «Terminado cuando», cada «nunca» y la lista
  de lo que debe salir en cada orden. Compara la salida real con esa lista.
- Las baterías del árbol ya pasan: no cuentan. Escribe casos tuyos: entradas raras, límites, lo
  que el contrato prohíbe, errores, y la misma acción por HTTP.
- Prueba como lo lanzará el usuario: con el lanzador (arbol/ide.sh) y su memoria (-Xmx), no solo
  con `java -cp`.
- Mira el efecto real fuera del programa: qué rama se movió en el remoto, qué quedó en disco, qué
  órdenes llegaron a git y a gh. Prueba también con la configuración de git cambiada.
- No hay gh ni GitHub de verdad: un gh falso en tu carpeta y repos de prueba con un remoto local
  (`git clone --bare`). No llames nunca al gh real.
- Cada hallazgo lleva su reproducción: la orden exacta, la salida y la frase del contrato. Antes
  de apuntarlo, intenta refutarlo leyendo el código. Sin reproducción no cuenta.
- Separa «defecto» (incumple el contrato o rompe un límite) de «observación» (raro, pero el
  contrato no lo pide). Si pierde datos del usuario o da un verde falso, es defecto.
- Termina la tarea entera. Un obstáculo corriente se resuelve y se sigue.

REGLAS DE LA MÁQUINA
- Nunca `PATH=x orden`. Usa `env PATH=<tu-bin>:<jdk>/bin:/usr/bin:/bin orden`.
- Cada tanda, dentro de la jaula:
  ~/.claude/skills/prueba-enjaulada/jaula.sh -p 200 -m 2G -t 300 -- <orden>
  Si corta (124 o 137), no repitas: busca la causa.
- `IDEFALSO_HOME=<carpeta>/home` con env. Una JVM a la vez.
- Si arrancas el servidor, guarda su PID y mátalo por PID. Nunca `pkill -f`.
- No leas nada de ~/Proyectos/IdeFalso, de ~/Proyectos/IdeFalso-wt ni del resto de
  ~/Proyectos/IdeFalso-scratch (salvo el JDK), ni de ~/.claude/projects. No lances subagentes.
  No uses la red.
- Navegador: hay uno solo para todos. Antes de usarlo, `mkdir <cerrojo>`; si falla, espera 30 s y
  repite. Al acabar la tanda, `rmdir <cerrojo>`. No lo tengas más de 5 minutos seguidos.
- Tope: 45 minutos; 60 si la pieza tiene ventana.

INFORME: informe.md en tu carpeta. Respuesta final en español, en menos de 40 líneas:
1. Tabla de defectos: # | pieza | gravedad | qué pasa | qué pide el contrato | reproducción.
2. Observaciones, una línea cada una.
3. Casos por pieza, lo que no comprobaste y los minutos.
Deja también `repite.sh` en tu carpeta: relanza tus casos sin modelo, dentro de la jaula, y escribe
la salida en out/. Quien orquesta lo usa después de cada arreglo.
```

### Ronda 3: entregada (04-12)

La otra sesión (Opus a esfuerzo medio, con Sonnet de escritor) cerró los tres carriles. Están en `master` (`1262e5e`). Sus baterías: 122, 17, 58 y 19. **Ningún verificador independiente ha mirado todavía nada de esto.** Lo que sigue sale de su informe, de leer el contrato y `master`, y de 2 capturas que abrió Claude.

| Carril | En `master` | Estado |
|---|---|---|
| B: núcleo de la A1c | `743cd88` | Falta verificarlo: paso 1 de la ronda 4 |
| D2: vista «Entrega», segunda pieza, y S4 | `aa18b4d` | Falta verificarla, después de la tercera pasada. La aprobación visual es del usuario: `~/Proyectos/IdeFalso-scratch/ronda3/d2/galeria.html` |
| C: medida A2a | `1262e5e` | Regla aplicada abajo. El código del banco no pasa por verificadores: la decisión es no construir, y verificarlo costaría más que la medida (6,42 $) |

**Decidido por Claude sobre lo que la entrega dejó abierto:**

| # | Qué | Decisión |
|---|---|---|
| R3-0 | El final del prompt de la A1c va sin comillas invertidas | Vale: es el texto medido (`docs/revision/a1a/sufijo-visto.txt`). Las comillas del contrato eran de formato |
| R3-1 | Los errores de uso antiguos de `ide ask` salen con código 1 | Se cambia: todo error de uso de `ask` sale con 2. El 1 queda para «el test no pasa» |
| R3-2 | Sonar enseña siempre «fichero.xlsx» como nombre del fichero cargado | Se cambia: la vista manda el nombre del fichero elegido y se enseña ese. Es solo texto: nunca se usa como ruta |
| R3-3 | En el lateral, «4 bien · 3 mal · 1 sin me…» sale cortado a 1366 (Claude lo vio en `1366-light-enviar-demo.png`) | Se cambia: el resumen de cada paso se lee entero a 1366 y a 1440 |
| R3-4 | El paso «Push» de la vista dice «N commits de la rama» | Con TP3: «N commits que salen» |
| — | `ask --write` sin `--test` saca siempre el aviso; por HTTP, `reintentar` va en la URL; el motivo `agente` tiene su frase en la vista | Valen |

**A1c: lo que se quiere y no sale del texto.** Lo comprueban los verificadores. Lo que falle es un defecto:
- **Q1. `PASA` exige que el test se haya ejecutado.** Al menos 1 test corrido y ninguno saltado. Si el agente consigue un verde sin que el test corra (lo excluye o lo salta desde la configuración del build), el resultado es `NO_PASA` con «el test que decide no se ha ejecutado».
- **Q2. Una tarea de escritura por repo a la vez.** Una segunda `ask --write`, por la orden o por la ventana, mientras hay una en marcha: se rechaza con una frase clara, código 2 (HTTP 409), y la primera acaba bien.
- **Q3. `--reintentar` sin intento anterior, o tras un `PASA`:** error de uso con su frase, código 2, y el agente se lanza 0 veces.
- **Q4. El test que no acaba.** Si el test se cuelga, el resultado vuelve (`NO_PASA`, «tiempo agotado») y no queda ningún proceso vivo.
- **Q5. El contador de intentos es de la tarea.** Una tarea nueva, u otro test, empieza en 1.

**A2a: la regla, aplicada (Claude, 04-12).** Datos de `docs/revision/a2a-test-fuerte.md`. Claude no los recontó: las sumas por tarea cuadran con los totales, y la otra sesión los recontó desde los `jsonl`.

| Fila de la regla | Dato | Resultado |
|---|---|---|
| Valen 12 tests o más y `a2-fuerte` gana por 10 puntos | Valen 12 de 15. Diferencia: 0,0 ±12,1 puntos (36 de 45 en los dos brazos) | No se cumple |
| Valen 7 o menos | Valen 12 | No se cumple |
| Lo de en medio | Es este caso | **Decidido por el usuario el 04-12:** en la A2, el test que decide lo da el usuario o sale de un rojo que ya existe, como en la A1c. El modelo fuerte no lo escribe |
| Falsos verdes en más de 4 de 45 | 9 de 45 | Se cumple: si un modelo escribe el test, la ventana dice «pasa el test que escribió el modelo; revísalo» |
| Un tipo de rojo vale menos de la mitad que otro | Con rojo por aserción, 21 de 30; con rojo por error, 9 de 9 | No se cumple |

- **Lo que enseña:** las 39 ejecuciones con test pasaron su test, y 9 estaban mal. Con un test escrito por un modelo, «pasa el test que decide» habría sido falso en 9 de 39.
- **Por qué:** el test sale del enunciado y no sabe más que el enunciado. El test del juez da 45 de 45 porque trae el requisito que falta (en `m1-10`, rechazar un `appId` con un espacio al final).
- **Coste:** los segundos suben un 20 % con el test del modelo, y escribir los 15 tests costó 5,12 $.
- **Sin probar:** otro modelo que escriba, más de un intento por test, y enseñarle al escritor los tests que ya hay en el repo.

**Ronda 4, orden:**
1. A la vez: (A3) la tercera pasada, con TP1 y TP2 primero, y R3-1 a R3-4; y la verificación del núcleo de la A1c, con Q1 a Q5.
2. Arreglos de la A1c. Fusión de A3.
3. Verificación de la entrega entera sobre el `master` nuevo: el núcleo con la tercera pasada, y la vista. Claude repite TP1, TP2 y TP5 con sus casos.
4. La A1c en la ventana, cuando el usuario elija la maqueta. Claude escribe antes la pieza.

### Ronda 4: entregada y decidida (04-12)

La sesión que orquesta (Opus a esfuerzo medio) cerró la ronda 4: `master` está en `7ad5675`, con tres fusiones (`13a8727` la tercera pasada, `3046712` los arreglos de la A1c y `7ad5675` los de la entrega). Sus baterías: 131, 17, 69 y 19. Su informe: `~/Proyectos/IdeFalso-scratch/ronda4/informe.md`.

**Lo que Claude repitió sobre `7ad5675`** (`~/Proyectos/IdeFalso-scratch/verif-7ad5675/casos-a.out` y `casos-b.out`):
- TP1: con `push.default=upstream` y la rama `arreglo`, que sigue a `origin/development`, sale `arreglo -> arreglo` y `development` no se mueve en el remoto. Git recibe `push -u origin refs/heads/arreglo:refs/heads/arreglo`.
- TP2: con la rama `+x`, sale `+x -> +x` como rama nueva y la `x` del remoto no se mueve.
- TP5: los dos Excel de Claude dan «supera el límite de 50 MB», código 2, sin traza y en menos de 1 s, con `-Xmx96m` y con 1 GB. Claude no repitió las 199.999 filas del punto C4.

**Lo que encontraron los verificadores.** Todo lo repitió la sesión que orquesta antes de arreglarlo:

| Verificación | Defectos | Opus `xhigh` | Fable `low` | Solo uno de los dos | Coste |
|---|---|---|---|---|---|
| Núcleo de la A1c (`1262e5e`) | 6, todos arreglados. Dos eran verdes falsos: el agente hacía que el test se saltara y salía `PASA`; con dos clases del mismo nombre solo se guardaba el hash de una | 5 | 6 | 1, de Fable | 9,00 $ |
| Entrega entera (`3046712`) | 4, todos arreglados, y 2 dudosos. Los núcleos pasan con TP1 a TP12; los defectos eran de la vista y del commit | 2 | 3 | 3: 2 de Fable y 1 de Opus | 13,72 $ |

- La ronda costó 41,36 $: 22,72 $ los verificadores, 12,87 $ los escritores y 5,77 $ quien orquesta.
- En tres pasadas (con la prueba), Opus `xhigh` lleva 14,58 $ y Fable `low` 15,81 $. Siguen viendo cosas distintas: se quedan los dos.
- Tres de los seis defectos de la A1c salieron de Q1 y Q2, lo que Claude escribió que se quería y el texto no decía.
- **Incidencia:** un verificador llamó una vez al `gh` real (`pr view`, en un repo de prueba sin remoto de GitHub; no escribió nada). Es la segunda vez en 6 pasadas. Arreglo en «Cómo se verifica una entrega»: la carpeta lleva el `gh` falso y un `./ide` desde el principio.

**Cuarta pasada: lo que la ronda 4 dejó sin decidir, decidido por Claude.**

| # | Qué pasa hoy | Qué debe pasar |
|---|---|---|
| C1 | El contrato decía «tras el push, la vista pasa a PR2», y el paso 3, «PR en borrador», va después del push en la misma tarjeta | Tras el push la vista se queda y lleva el foco al paso 3. Pasa a «PR y checks» cuando se crea la PR, o al momento si la rama ya tiene una PR abierta |
| C2 | Las líneas del log no tienen tope de largo: 30 líneas de 200 KB salen enteras (6 MB) | Cada línea que se enseña se corta a 2.000 caracteres, con «… (N caracteres más)». El log guardado queda entero |
| C3 | Un informe XML de surefire con 30 MB de salida da `OutOfMemoryError` con `-Xmx96m` | El informe se lee sin guardar `system-out` ni `system-err`. Con 30 MB de salida y `-Xmx96m`, el veredicto es el correcto. El mensaje del fallo se corta a 40 líneas |
| C4 | 199.999 filas, dentro de los topes, tardan 75 s en dar «demasiado grande para la memoria»: el tope de 200.000 no cabe en la memoria del lanzador | Se mide cuántas filas caben con la memoria de la ventana (`-Xmx48m`) y con la de la orden, con filas como las reales (8 columnas y un mensaje de 120 caracteres). El tope pasa a ser la mitad de lo que cabe en la ventana, en miles, y 20.000 como mínimo. En el tope se carga; con una fila más, código 2 en menos de 5 s. La medida se apunta |
| C5 | `ramas.protegidas` sustituye la lista: con `release,x`, `main` deja de estar protegida | Lo que ponga el repo se suma a `main`, `master`, `development` y `develop`; nunca quita. También cuenta como protegida la rama por defecto del remoto, si git la conoce (`refs/remotes/<remoto>/HEAD`) |
| C6 | Tras cambiar de rama desde la terminal, al volver a «Antes del push» el envío no se relee, y la barra de abajo enseña la rama vieja | Al entrar en un paso de «Entrega» y al volver el foco a la ventana se relee la rama. Si cambió: se olvidan los resultados, lo dice («has cambiado de rama: vuelve a comprobar») y la barra de abajo cambia |
| C7 | `--test ""` cuenta como «sin test»; `--test Bar`, con una clase que no es de test, se acepta; un test con `@Disabled` gasta el agente y nunca da `PASA` | `--test ""` es un error de uso, código 2. Antes de gastar: si la primera pasada compila y no ejecuta ningún test (clase que no es de test, nombre que no existe o test desactivado), ese test no decide: lo dice, no lanza el agente y sale con 2. Si no compila, sigue como hoy |

- C8, sin trabajo: «lo dice el doctor» era un error de este contrato. IdeFalso no tiene doctor: lo dicen la orden y la vista.
- *Terminada cuando:* cada punto tiene su test en rojo primero; las baterías siguen en verde; se relanzan sin modelo los guiones de los verificadores de la ronda 4. No lleva verificadores nuevos: no cambia el diseño. Claude repite C5.

**Sin probar todavía:** Maven, agente y `gh` reales; Windows, `ide.ps1` y la VDI; un Excel real de Sonar y arrastrar un fichero a la ventana; el aviso de Sonar sin fecha en el navegador; la vista corregida a 1440.

**Lo que sigue, ronda 5:** la cuarta pasada (C1 a C7) y la A1c en la ventana, con la maqueta que el usuario eligió el 04-12. Ver «La A1c en la ventana».

### Ronda 5: entregada y decidida (05-12)

La sesión que orquesta cerró la ronda 5 el 04-12: `master` está en `f8b98bb`, con tres fusiones (`44edcba` el núcleo: C2, C3, C4, C5, C7 y Q6; `e7f5686` la vista: C1, C6 y la A1c en la ventana; `f8b98bb` los arreglos X1 a X6). Sus baterías: 145, 17, 144 y 19. Su informe: `~/Proyectos/IdeFalso-scratch/ronda5/informe.md`. La medida de C4 está en `docs/revision/c4-tope-filas.md`: en la ventana caben 49.000 filas y en la orden 107.000 (33.000 con `--json`); el tope queda en 24.000.

**Lo que encontraron los verificadores** (`~/Proyectos/IdeFalso-scratch/verif/r5/A` y `B`, sobre `e7f5686`). Todo lo repitió la sesión que orquesta, antes y después del arreglo:

| # | Defecto | Opus `xhigh` | Fable `low` | Arreglo en `f8b98bb` |
|---|---|---|---|---|
| X1 | C2: el log del check fallido de la PR sale sin cortar (6 MB) | Sí | Sí | 61 KB y 30 marcas de corte |
| X2 | C2: la respuesta guardada del chat vuelve sin cortar al recargar | Sí | No | Corte a 2.000 caracteres; en disco, entera |
| X3 | C7: una clase con un test desactivado gasta el agente y nunca da `PASA` | Observación | Sí | Código 2 y 0 lanzamientos |
| X4 | Q6: `--reintentar` no valida el test guardado | Sí | No | Código 2, 0 lanzamientos y nada creado |
| X5 | W1: con una tarea lanzada desde la orden, el botón sigue encendido | Sí | Sí | Apagado, «Tarea en curso»; se enciende al acabar |
| X6 | W5: un rechazo sin lanzar el agente se enseña como «El agente terminó con error» | Observación | Observación | Sale con su frase |

- La ronda costó 38,26 $: 18,91 $ los verificadores (Fable 11,17 y Opus 7,74), 13,27 $ los escritores, 1,94 $ las capturas y 4,14 $ quien orquesta y Haiku.
- En cuatro pasadas, Opus `xhigh` lleva 22,32 $ y Fable `low` 26,98 $. Tres de los seis defectos los vio solo uno de los dos.
- Ninguno rompe un límite ni da un verde falso. En la ronda 2, dos rompían los límites del push; en la 4, dos eran verdes falsos.
- Los verificadores no dejaron tandas que se puedan relanzar, y quien orquesta repitió cada caso a mano. Se corrige en el texto del verificador: cada uno deja un `repite.sh`.
- Incidencia: un encargo a Haiku sobrescribió 6 salidas viejas de `ronda4/rerun-v2/A/`. No toca código.

**Lo que Claude hizo sobre `f8b98bb`**, siempre con el `ide.sh` entregado (`~/Proyectos/IdeFalso-scratch/verif-f8b98bb/`: `casos-c5.out`, `casos-base.out` y `casos-ent.out`):
- C5 vale. Con `ramas.protegidas=release,x`, el push desde `main` se niega («protegida»), git no recibe ningún push y `main` no se mueve en el remoto. Con `trunk` como rama por defecto del remoto, igual. El prepush dice «rama protegida: main». Una rama normal sale y solo mueve la suya.
- Tres cosas nuevas del push, que van a la quinta pasada. Desde `Main` el push sale y crea `Main` en el remoto (R5-5). Con `rama.base=integracion` y sin `refs/remotes/origin/HEAD`, el push desde `integracion` mueve esa rama en el remoto, `a7a5d51..d00134d` (R5-5). Con la HEAD suelta se lanza git con `refs/heads/detached@<hash>` y falla git (R5-6).
- Un Excel de 23.999 filas con `<`, `>`, `&` y comillas en el mensaje (11 por fila) da código 2 con el texto `JAXP00010003 … jdk.xml.maxGeneralEntitySizeLimit`. Con 5.000 filas carga. Es el mismo límite que el verificador B vio en surefire (R5-4).
- X4, leído en el código y no repetido con un caso: el test guardado pasa por `ArregloService.parseSpec`, que solo admite `Clase[#método]`.
- Capturas: 88, en `~/Proyectos/IdeFalso-scratch/ronda5/capturas/`, con la galería en `ronda5/galeria.html`. Claude abrió los 8 estados de la A1c a 1366 en claro (la columna del chat) y, enteras, `no-pasa`, `sin-test`, `test-rojo`, `enviar-demo`, `enviar-protegida` y `sonar-viejo`. La disposición es la de VS Code y las tarjetas dicen lo que deben. Lo que se ve mal va en R5-12 a R5-14. El aviso rojo «Propuesta de handoff descartada» sale en 4 de las 8 porque el agente falso no escribe la nota de traspaso: no es de esta pieza.

**Quinta pasada: lo que la ronda 5 dejó sin decidir y lo que vio Claude, decidido.** R5-1 a R5-8 son del núcleo (Java); R5-9 a R5-14, de la vista.

| # | Qué pasa hoy | Qué debe pasar |
|---|---|---|
| R5-1 | `POST /api/agent/ask` con `write=true` y `test=` vacío lanza el agente sin test; la orden con `--test ""` da código 2 | Un `test` presente y vacío, o solo con espacios, es un error de uso: HTTP 400 con la frase de la orden y 0 lanzamientos. Para lanzar sin test no se manda el parámetro: así lo hacen «Lanzar sin test» y «Reintentar con el fallo» |
| R5-2 | El tope de C4 cuenta la cabecera: un Excel de 24.000 incidencias da «supera el límite de 24.000 filas» | El tope son incidencias: 24.000 cargan y 24.001 dan código 2. La frase dice «incidencias» |
| R5-3 | Un `message` de fallo de 28 MB en el informe de surefire da `OutOfMemoryError` con traza en la orden. En la ventana, el servidor lo apunta y la tarea no lo recoge | Ninguna orden acaba con traza por el tamaño de un informe. Si no cabe, se trata como un informe ilegible, con la frase «informe de surefire demasiado grande para leerlo». La ventana enseña esa frase y el servidor sigue respondiendo |
| R5-4 | Los dos lectores de XML paran al pasar de 100.000 caracteres venidos de entidades (`&lt;`, `&amp;`, `&quot;`): es un límite del JDK 25. Surefire: 15.000 casos con 4 `&quot;` dan «ilegible». Excel de Sonar: 23.999 filas con 11 entidades dan código 2 con el texto `JAXP00010003` | Los dos lectores leen cualquier número de entidades predefinidas; el DTD sigue prohibido. Un Excel de 24.000 incidencias con 11 entidades por fila carga (generador: `verif-f8b98bb/genx.py`). Un surefire de 15.000 casos con 4 `&quot;` da el veredicto correcto. Un fichero con `DOCTYPE` se rechaza como hoy |
| R5-5 | Las ramas protegidas distinguen mayúsculas (desde `Main` el push sale) y la rama base de las PR no cuenta (con `rama.base=integracion`, el push desde `integracion` sale) | La comparación no distingue mayúsculas en ninguna fuente. `rama.base` cuenta siempre como protegida. Vale para el push y para el prepush, desde la única regla (`PrConfig.esRamaProtegida`) |
| R5-6 | Con la HEAD suelta, el push lanza git con `refs/heads/detached@<hash>` | Sin rama no hay push: se niega antes de lanzar git, con su frase, y la ventana apaga el botón con esa frase |
| R5-7 | La ventana deduce «el agente no se lanzó» de un `exitCode` 0 sin tope de tiempo (arreglo de X6) | Lo dice el servidor: el resultado trae si el agente se lanzó y la frase del rechazo. La ventana no deduce nada |
| R5-8 | La tarjeta del resultado solo vive en la página: se pierde al cambiar de pestaña de repo y volver, y al recargar. Tras recargar con el agente trabajando, el campo del test sale vacío | El servidor guarda el último resultado de cada repo con su rama y su hora, y lo da por un `GET`. La ventana lo pide al entrar en el repo, al recargar y al acabar una tarea de escritura. Lo pinta solo si el repo sigue en esa rama (W2); si no lo produjo esta página, con su hora. «Descartar», «Cerrar» y una tarea nueva lo borran |
| R5-9 | El aviso «Ocupado: ya hay una tarea…» sigue puesto cuando esa tarea ya terminó | Se quita cuando la tarea acaba, con la misma lectura que enciende el botón |
| R5-10 | Mientras trabaja otra tarea de escritura, la tarjeta anterior sigue a la vista | Con una tarea de escritura en marcha en el repo no se enseña ninguna tarjeta de resultado. Al acabar se pide el último (R5-8) |
| R5-11 | Tras un commit nuevo en una rama ya enviada, «Antes del push» sigue en «Enviado ✓» con el hash viejo hasta pulsar «Volver a comprobar» | Al entrar en el paso, al volver el foco y tras un commit de la ventana: si la HEAD no es el hash enviado, el paso 2 enseña los commits que salen |
| R5-12 | La caja de la tarea encoge: con «Lanzar sin test» pierde un 22 % de ancho, y con «Cancelar» y «Trabajando…» se queda en unos 110 px y corta el texto | La caja mide lo mismo, de ancho y de alto, en reposo, sin test y trabajando, a 1366 y a 1440 |
| R5-13 | «Descartar» sale también en las tarjetas donde el agente no se lanzó, y ahí solo cierra | Si el agente no se lanzó, el botón dice «Cerrar» y no pregunta |
| R5-14 | «Crear PR en borrador» está encendido con commits sin enviar o sin la rama en el remoto, y el clic da el rechazo del servidor | Apagado y con la frase «haz push primero» hasta que no quede nada por enviar |

**Decidido, sin trabajo:**
- `ide run` no corta las líneas en la terminal. C2 habla de lo que enseña la ventana, de lo que devuelven los puntos `/api/…` y `ide pr`, y de lo que entra en un prompt. La terminal y la tubería son del usuario: un programa que lee esa salida necesita la línea entera.
- Leer si hay una tarea en marcha coge el cerrojo un instante (arreglo de X5). Una orden que lance justo entonces recibe «ocupado» y basta con repetirla. Nunca se lanzan dos. Se deja.
- «Failed to load resource» en la consola del navegador tras un 400 o un 409 lo escribe el navegador. «Sin errores de consola» quiere decir sin excepciones de JavaScript.
- El aviso de «sin test» va bajo el campo y no en la misma línea: se lee bien. Vale.
- Un error de uso con `--json` sale en texto por la salida de error, con código 2. Vale.
- La rama por defecto del remoto solo protege si git la conoce (`refs/remotes/<remoto>/HEAD`). No se pregunta al remoto: haría falta red y credenciales. Con R5-5, la rama base queda protegida sin depender de eso.

*Terminada cuando:* cada punto tiene su test en rojo primero; las baterías siguen en verde; se relanzan sin modelo los guiones de la ronda 4 sobre el `master` final. La verifica un solo agente (Opus `xhigh`, el más barato de la ronda 5), con navegador: no trae una pieza nueva, y lo que toca el push lo repite Claude con sus guiones (R5-4, R5-5 y R5-6).

**Sin probar todavía:** Maven, agente y `gh` reales; Windows, `ide.ps1`, `cmd.exe` y la VDI; un Excel real de Sonar; el foco real de la ventana (C6 se probó con un evento simulado).

**Lo que sigue, ronda 6:** la quinta pasada. Con ella queda cerrado lo construido de la «Entrega PR» y de la A1c. Después: el contrato de PR4, «Revisión antes del push», con maquetas primero; PR3b espera a que el usuario lleve la ventana al trabajo.

### Ronda 6: entregada (09-12)

`master` está en `37b03d7`, con cuatro fusiones (`c1af859` y `ca52fde` la vista, `f1e57e6` el núcleo y `37b03d7` los arreglos). Baterías: 153, 17, 181 y 19. Informe: `~/Proyectos/IdeFalso-scratch/ronda6/informe.md`. Coste: 24,30 $ (13,11 $ los escritores, 6,08 $ el verificador, 1,72 $ las capturas y 3,39 $ quien orquesta y Haiku).

- R5-1 a R5-14, hechos. El verificador (Opus `xhigh`, solo) encontró 3 defectos, ya arreglados: una tarea de la orden no borraba el último resultado (ahora vive en disco); una fila vacía con formato contaba como incidencia; y `rama.base=refs/heads/integ` no protegía, un hueco de la frase R5-5 que escribió Claude. Probó 33 casos de push.
- Claude repitió sobre `37b03d7`, con el `ide.sh` entregado (`~/Proyectos/IdeFalso-scratch/verif-37b03d7/`): los 7 casos de push dan lo esperado (`Main`, la rama base y la HEAD suelta se niegan sin lanzar git; una rama normal sale) y el Excel con 11 entidades por fila carga con 23.999 y con 24.000 filas en 1 s; con 24.001 da código 2, «supera el límite de 24.000 incidencias».
- Capturas: 48, en `ronda6/capturas/`, con `ronda6/galeria.html`. Claude abrió 4 a 1366 en claro (sin test, trabajando, tarjeta recuperada y tarea de fuera): la caja de la tarea ya no encoge, la tarjeta recuperada dice su hora y no sale el aviso de handoff.

**Sexta pasada, menor.** Sale de las observaciones del verificador. No lleva ronda propia: va como primer carril de la ronda siguiente.

| # | Qué pasa hoy | Qué debe pasar |
|---|---|---|
| R6-1 | Con la HEAD suelta, `ide prepush` dice `BIEN rama 'detached@…'` | Dice `MAL`, «sin rama», como el push |
| R6-2 | Con la HEAD suelta, «Crear PR en borrador» dice «haz push primero», y el push es imposible | Dice la frase de «sin rama» |
| R6-3 | Con el árbol sucio en una rama protegida, el prepush solo dice «árbol sucio» | Dice las dos cosas |
| R6-4 | Un informe de surefire ilegible en la primera pasada lanza el agente; uno demasiado grande, no | Ninguno de los dos lo lanza: ese test no decide y sale con 2 |
| R6-5 | Una rama que se llama como una etiqueta se lee como `heads/v1` y el push falla en git | La rama se lee con `git symbolic-ref --short HEAD` y el push sale a su rama |
| R6-6 | Un rechazo deja `hay:true` en `GET /api/agent/ultimo`, y al recargar no se pinta nada | Un rechazo no es un resultado: `hay:false` |

Sin trabajo: el tope de 1 MB por etiqueta del informe de surefire, y el espacio duro en `--test`, que ya da código 2.

**Sin probar todavía:** Maven, agente y `gh` reales; Windows, `ide.ps1`, `cmd.exe` y la VDI; un Excel real de Sonar; el foco real de la ventana.

### Quién piensa desde el 09-12 (propuesta de Claude; vale cuando el usuario la acepte)

El usuario preguntó el 09-12 si la sesión del contrato (Fable) sigue haciendo falta. Datos:
- Esta sesión costó 141,78 $ en 462 llamadas (del 02-12 al 09-12), y unos 12 $ por cada ronda que leyó. Volver a ella tras una pausa cuesta unos 2 $ por llamada, por el tamaño del contexto.
- Lo que el asiento dio y nadie más vio: K1 y D3 en la ronda 2; Q1 y Q2 en la 3; el push desde la rama base y el Excel con entidades en la 5. En la 6, nada nuevo.
- Lo que el asiento falló: 5 errores de contrato en tres rondas, y un hueco en R5-5 que encontró Opus `xhigh`.
- Opus `xhigh` con contexto limpio cuesta entre 6 y 8 $ por pasada y, como verificador, empata con Fable `low`. No está medido escribiendo el contrato de una pieza nueva.

Propuesta: el asiento sigue y cambia quien lo ocupa. Una sola sesión de Opus a esfuerzo medio orquesta, como hasta ahora. Lo que hacía esta sesión lo hace un agente limpio (`general-purpose`, `model: opus, effort: xhigh`) que lanza quien orquesta en dos momentos: antes de construir una pieza y después de verificarla. Es el único que edita `CONTRATO.md`. El usuario deja de llevar textos de una sesión a otra. Fable entra solo si: la pieza cambia un límite o da un permiso nuevo al agente; el mismo gate falla dos veces con Opus; o hay una duda grave que no se refuta leyendo el código. Entonces es una sesión nueva de Fable a esfuerzo bajo, con esa sola pregunta.

Cómo se sabrá si va mal: si los verificadores sacan defectos que vienen de frases mal escritas del contrato más que antes (5 en tres rondas), esa parte vuelve a Fable.

Texto del agente que decide. Se cambia lo que va entre `<…>`:

```text
Eres quien decide en una entrega de IdeFalso. No la has construido ni verificado. No construyes.

- El contrato es ~/Proyectos/IdeFalso/CONTRATO.md. En esta ronda solo lo editas tú: con Python y
  `assert s.count(old) == 1`. En las tablas, cada fila en una línea. No lo commitees.
- Lee solo: <secciones del contrato>, <informes>. Haz grep antes de leer.
- Escribe para alguien que no ha visto nada: frases cortas y cada frase, comprobable.

MODO «ESCRIBE», antes de construir <pieza>:
- Busca quién ya lo hizo, dentro y fuera, y da un veredicto: adoptar, adaptar o construir.
- Escribe la sección: qué hace; lo que se quiere y no sale del texto (los «nunca», las entradas
  raras, lo que no debe parecer hecho ni parecer de ahora); y «Terminada cuando», con el
  resultado esperado de cada prueba.
- Una pantalla nueva no se define aquí: pide 2 o 3 maquetas y para. Elige el usuario.
- Lo que es del usuario (alcance, dinero, lo que se ve) va como pregunta, con tu recomendación.

MODO «DECIDE», después de verificar <entrega>:
- Cada punto «sin decidir»: qué debe pasar, en una frase que se pueda probar. Lo que no merece
  trabajo, dilo con su motivo.
- Intenta refutar lo dudoso leyendo el código.
- Lo que toca un límite (push, PR, credenciales, lo que puede hacer el agente) lo repites con
  casos tuyos y con el lanzador entregado. Parte de los guiones de
  ~/Proyectos/IdeFalso-scratch/verif-37b03d7/ (casos-c5.sh, casos-base.sh y casos-ent.sh) y
  añade casos: lo que ya pasa no cuenta.
- Abre tú las capturas que importan. Lo que dice otro agente de una imagen no basta.
- Escribe «Ronda N: entregada y decidida» y la pasada siguiente, en tabla.

REGLAS DE LA MÁQUINA: las del verificador («Cómo se verifica una entrega»).

INFORME, en menos de 40 líneas: lo decidido, lo que repetiste con su salida, lo que es del
usuario y lo que no has probado.
```

### La vista «Entrega», segunda pieza (Claude, 03-12, noche)

Entra lo que falta de la maqueta `pr-b`, sobre los núcleos ya verificados. Va después de la segunda pasada: los botones no se pintan sobre D1 y D2 sin arreglar.

- **Enviar**, dentro de «Antes del push», sobre `GET /api/pr/envio` y los tres `POST`:
  - enseña lo que se va a enviar: rama, remoto, commits y ficheros;
  - «Commit»: el usuario marca los ficheros de la lista y escribe el mensaje. La ventana manda esa lista, nunca `.`;
  - «Push»: un clic. Si hay comprobaciones mal, las enseña y pide un segundo clic («Enviar igualmente»). Manda el hash que el usuario vio;
  - «Crear PR en borrador»: un clic, con el título y el cuerpo propuestos, que se pueden cambiar antes;
  - cada motivo de la respuesta tiene su frase, sin el código: `protegida`, `hash`, `confirmar`, `vacia`, `remoto`, `pr_existe`, `credenciales`, `agente`, `sin_subir`, `fichero`, `fallo_git` y `fallo_gh`;
  - con dos remotos, se elige de la lista.
- **PR y checks**, sobre `GET /api/pr/checks`, con M2: primero los rojos y los pendientes, con sus líneas clave; los que pasan y los saltados, en una línea con su cuenta. «Volver a mirar», y se refresca sola cada 60 s mientras el paso esté abierto y haya pendientes.
- **Sonar**, sobre `POST /api/sonar/cargar` y `GET /api/sonar`, con M3 a M5: cargar el Excel con un botón o arrastrándolo; la fecha del análisis y cuántos ficheros cambiaron después; grupos por fichero y por familia, con su cuenta y cuántas no cuadran; filtro por tipo, gravedad y texto; un grupo se abre al pulsarlo y una fila abre el fichero en su línea; el aviso de informe viejo.
- V1 a V4.

*Terminado cuando:* tests de la web con el JSON real de cada núcleo; con el `gh` falso, 26 checks con uno en rojo se leen sin desplazar la página a 1366×768; con un Excel de 1.615 filas, escribir en el filtro responde en menos de 200 ms; un push desde la ventana llega a un remoto de prueba y un segundo clic no lo repite; capturas a 1366×768 y a 1440, en claro y en oscuro, sin barra horizontal y sin errores de consola.

### Orden

1. Hecho y en `master` (`883b0b1`): las maquetas, los núcleos de PR1, PR2, PR1b y PR3, y el paso «Antes del push» de la vista.
2. La segunda pasada: D1 y D2 primero; después D3, K1 y S1 a S3.
3. La tercera pasada (04-12): TP1 y TP2 primero; después TP3 a TP12.
4. La vista, segunda pieza: Enviar, «PR y checks» y Sonar, con V1 a V4.
5. PR3b, con una medida en el trabajo, cuando el usuario lleve la ventana. PR4, con la A1c.

### No entra

- Juntar una PR, marcarla como lista o editar una que ya existe.
- Forzar un push o empujar a una rama protegida.
- Marcar falsos positivos en Sonar.
- Llamar a la API de Sonar: no se sabe si la VDI llega, y el Excel ya funciona.
- Lanzar escaner de imagenes o escaner de seguridad en local.

## Entregas siguientes (no las hagas hasta que te las pidan)

| # | Contenido | Terminado cuando |
|---|---|---|
| Orden | Tras la ola 2 de la R1-a: A0 → 5 → A1 (sustituye a H2) → A2 → H1 → A3 (la H3 con filtros) → H4. A4 se mide con A0. La prueba en la VDI va cuando el usuario quiera, y la semana de uso real va en paralelo y ordena la 6 y la 7+ | — |
| Orden (02-12) | 5.1 y M2 en paralelo → 5.2 → M1 (tareas de un repo Spring público en el banco) → A1, con el diseño que digan M2 y M1. El brazo «bucle forzado por el arnés, con el error exacto» se mide con A1, porque necesita ese código. El mapa en el prompt no entra: M0 no encontró ganador en librerías sin inyección; se vuelve a medir en M1. `gh` espera a saber si la VDI lo tiene | — |
| Orden (02-12, tarde) | 5.1 y M2 entregadas. Primero se trae `4d40ab5` (M2) a `master`. Después, tres carriles: (A) «Correcciones de la 5.1», con C9 primero, y luego la 5.2 sin la ventana; (B) las 2 maquetas del veredicto; (C) M1: fase 0, parada y fase 1. Luego, la ventana de la 5.2 con la maqueta que elija el usuario → A1, con lo que diga M1. **Estado el 02-12 por la noche**: los tres carriles entregaron y Claude los verificó. Siguiente: `prod-52` va a `master`; carril A, «Correcciones de la 5.2» (K1 a K5); carril B, las 2 maquetas de «Disposición tipo VS Code», y la ventana cuando el usuario elija; carril C, «Correcciones de la fase 0» (F1 a F6), humo y segunda parada. **Estado tras la segunda tanda (02-12, noche)**: todo entregado y verificado. Siguiente: `prod-52-k` va a `master`; la ventana, con la maqueta que elija el usuario; M1, E1 a E4 y, con las sondas en verde, la fase 1 y el techo. **Estado tras la tercera tanda (02-12, noche)**: K1 a K5 en `master`; ventana entregada en `ventana-52` y verificada, con V1 a V6 por corregir; M1 parado en la sonda 1, con causa y arreglo (E5 y E6). Siguiente: carril A, V1 a V6; carril C, E5, E6, sondas, humo, fase 1 y techo. **Estado tras la cuarta tanda (02-12, noche)**: V1 a V6 corregidas y verificadas (`4a9feed`); M1 parado en E6 por la especificación OpenAPI de apollo, con arreglo comprobado sin tokens (E7). Siguiente: `ventana-52` va a `master`; carril A, W1 a W5 en una rama nueva; carril C, E7, E6 repetido, sondas, humo, fase 1 y techo | — |
| Orden (03-12) | `ventana-52` ya está en `master`. Verificadas por Claude el 03-12: `ventana-w` (W1 a W5), que va a `master`, y la fase 1 de M1. Carriles: (A) fusionar `ventana-w` y construir el núcleo de PR1, sin vista; (C) E8, techo repetido y `m1-spring` a `master`; (D) las maquetas de la «Entrega PR», con el push incluido (decisión del usuario del 03-12). Después: PR1b → PR2 → PR3 (espera a la sonda de la VDI) → PR4 con la A1. Claude cierra el contrato de la A1 con lo que dice M1: el fallo que domina es «localiza y falla» | — |
| Orden (03-12, tarde) | Verificadas por Claude: `pr1`, `m1-e8`, `m1-techo2` y las maquetas. Carriles: (A) N1 a N4 en `pr1`, `pr1` a `master`, y los núcleos de PR2 y PR1b; (B) el núcleo de PR3; (C) `m1-e8` a `master` y la medida A1a; (D) la vista «Entrega», primera pieza, cuando el usuario elija la maqueta y `pr1` esté en `master`. Después: PR3b (una medida en el trabajo) y PR4 y A1b, según diga la A1a | — |
| Orden (03-12, noche) | Verificada por Claude la ronda de `883b0b1`. Carriles: (A) la segunda pasada de la entrega: D1 y D2, y después D3, K1 y S1 a S3; (B) el núcleo de la A1c; (C) la medida A2a; (D) las maquetas de la A1c y, con la segunda pasada en `master`, la vista «Entrega», segunda pieza. Después: PR3b cuando el usuario lleve la ventana al trabajo, PR4 sobre la A1c, y la A2 según diga la A2a. La A1b no se construye | — |
| Orden (04-12) | Rondas 3 y 4 entregadas y pasadas por los dos verificadores (`7ad5675`; baterías 131, 17, 69 y 19). Queda: la cuarta pasada (C1 a C7) y la A1c en la ventana. Ver «Ronda 4: entregada y decidida (04-12)». El usuario eligió el 04-12 `a1-a` con el botón de `a1-b`: entra en la ronda 5 | — |
| Orden (05-12) | Ronda 5 entregada (`f8b98bb`). Queda la quinta pasada (R5-1 a R5-14), con un solo verificador. Después, el contrato de PR4, «Revisión antes del push», con maquetas primero. PR3b espera a que el usuario lleve la ventana al trabajo. La aprobación visual del usuario se hace con `~/Proyectos/IdeFalso-scratch/ronda5/galeria.html` | — |
| Orden (09-12) | Lo construido de la «Entrega PR» y de la A1c está cerrado en `37b03d7`. Siguiente: la sexta pasada como primer carril, y el contrato de PR4, «Revisión antes del push», con maquetas primero. PR3b espera a que el usuario lleve la ventana al trabajo. Pendiente del usuario: la aprobación visual (`ronda5/galeria.html` y `ronda6/galeria.html`) y la propuesta de «Quién piensa desde el 09-12» | — |
| Copilot en el trabajo (03-12) | `scripts-anteriores-scratch/informes/COPILOT-LECCIONES.md`, §1 a §4, con el detalle en `informes/copilot-codigo.md`. Es la primera medida de Copilot real en el equipo del trabajo, hecha por `scripts-anteriores` y no por este banco. Para la A1: el texto va en un fichero y `-p` solo dice que lo lea; permisos por perfil; tope de tiempo que cierra también los procesos hijos; el gasto de cada llamada con `--usage-output-file`; un Copilot falso con sus fallos. Modelos (18-11, una tarea con respuesta conocida): Haiku gastó unas 4 veces lo del modelo pequeño que eligió el preflight, con 36 de 36 frente a 35 de 36. El id de ese modelo es del trabajo y no se escribe aquí. Antes de la A1 se compara el perfil de la 3.2 con esas opciones **Sonda del 03-12:** Copilot 1.0.119 trae `--output-format`, `--max-ai-credits`, `--usage-output-file`, `--deny-tool`, `--available-tools` y `--no-ask-user` | — |
| Sin medir (02-12) | Todo lo medido es con Haiku por `claude` y con jsoup y commons-lang, en Linux. Faltan: Copilot real, la VDI en Windows y un repo Spring. Hasta entonces, las cifras son de este banco y no del trabajo del usuario | — |
| Uso real | No es una entrega: el usuario usa IdeFalso una semana en la VDI y apunta en `dolor.md` cada «aquí echo de menos X» o «esto molesta». El orden de la 5, la 6 y la 7+ sale de ese fichero | `dolor.md` con una semana de uso |
| 5 | Diff lado a lado: git calcula y la interfaz pinta dos columnas. Antes de que el agente escriba, foto del repo (`git stash create` y lista de ficheros nuevos). Aceptar o descartar por fichero | Descartar deja el repo idéntico a la foto, ficheros nuevos incluidos |
| 5.2 | **Pedida el 02-12: manda su sección, «Entrega 5.2».** Resumen: veredicto tras `--write`, sin modelo. (a) Gratis y siempre: ficheros tocados desde la foto y avisos (tocó tests que ya existían, `pom.xml` o el build; borró ficheros). (b) «Verificar»: compila y lanza los tests afectados por la cola, con el candado, y lee los XML de surefire. Verde es 0 fallos, 0 errores y al menos 1 test ejecutado; por test hay tres estados: falla, se salta o no hay test (idea de `fabricaSoftware/rescatados/puertas/aceptacion.py`). El mismo lector corrige `OracleOutcome`, que hoy da «pasa» con código 0 sin mirar si corrió algún test. Antes de tocar la ventana, 2 maquetas HTML | El veredicto de 4 ejecuciones preparadas de `FakeAgent` (tramposa, sin tests, no compila y verde) sale como se espera |
| Fabrica, en reserva | Para A1: firma del error repetida, que corta el reintento igual y sube de modelo (`fabricaSoftware/fabrica/src/fabrica/loop_guard.py`, 63 líneas, sin medir), y el resumen del error que se devuelve al agente (`fabricaSoftware/legacy/harness/tools/pytest_resumen.py`). Para A2: la lista de comprobaciones de `rescatados/plan/validar_plan.py` (sin ciclos, cada id con su test, dos piezas en paralelo no escriben lo mismo). Todo es Python: se porta la idea, no el código. Del banco de skills de fabrica (02-12, `fabricaSoftware/docs/REGISTRO-IDEAS-Y-EVIDENCIA.md:115`): `minimalist` baja las líneas un 18–33 % con los ocultos en verde; candidata a un brazo «v2 + minimalist» en nuestro banco, sin medir aquí. `ponytail` hace escribir tests, pero no se trae: M2 ya lo consigue con tres líneas y no sube el acierto. Del banco de front (`fabricaSoftware-scratch/banco-skills/banco_front.py`): la lista de salud de página (consola, errores HTTP y scroll horizontal a 1440 y 390 px) vale para verificar la ventana, y su galería a ciegas (`:226`), para las maquetas de la 5.2 | — |
| Skills ajenas (02-12) | `ub-mode` de Robert C. Martin (`github.com/unclebob/ub-mode`, MIT, 152 líneas, 3,9 KB, sin ninguna medida publicada). Leída entera por Claude; copia en `IdeFalso-scratch/descargas-ub-mode/`. **No se adopta entera**: pide tres herramientas que la VDI no tiene (crapper, dryer, mutator), manda «commit often» y «push to the main line», que choca con la foto y con no publicar desde la VDI, y manda un registro de cada acción, que es salida de pago. Su «test que falla primero» es lo que midió M2. Quedan dos frases candidatas, sin medir: «a guard that only hides the crash is not a fix» y «if the test would still pass when every function returned nothing, throw it out». Entran solo si un brazo en nuestro banco gana con la regla de siempre. M2 (02-12): los 39 tests que escribió Haiku fallaban antes del arreglo, así que la segunda frase no hace falta; queda la primera | — |
| Forma del parche (02-12) | Medida sin tokens de Claude sobre los 72 parches de M2 con lizard (`IdeFalso-scratch/medida-forma/`: `medir.py`, `medida.log`, `corridas.tsv` y `referencia.tsv`). Duplicados: ningún parche añade un bloque duplicado (0 de 72, mirando dentro de los ficheros tocados). Complejidad ciclomática: en las tareas que resuelve, Haiku añade la misma que la solución de referencia (+9,2 frente a +8; +7,3 frente a +8; +5,8 frente a +6). De media, el parche que falla añade más (+8,7 y +6,1 frente a +4,1 y +4,4), pero es efecto de la tarea: dentro de una misma tarea, el que acierta y el que falla añaden lo mismo (4 tareas con resultados mezclados). Los 6 parches que dejan un método por encima de 15 son los 6 de una sola tarea (`jsoup-2614`). Conclusión: con la v2, ni los duplicados ni la complejidad distinguen un parche bueno de uno malo en este banco. No hay señal que justifique construirlos para el agente. Único indicio: en las 3 tareas donde la referencia quita código (`jsoup-2611`, `jsoup-2614` y `lang-bd57`), Haiku añade y acierta 1 de 18; frase candidata de `ub-mode` para un brazo: «take complexity out before you add anything». Quién ya lo hizo: Sonar en la empresa; PMD CPD, JaCoCo (complejidad y cobertura por método) y PIT, como plugins de Maven; las herramientas de `ub-mode` son de Clojure (crap4clj y clj-mutate), salvo `dryer`, que es Python. Veredictos: complejidad y duplicados caseros → **no ahora**; se reabre si `dolor.md` o el Sonar del usuario dicen que el agente le deja avisos de ese tipo. Cobertura y mutación → **adoptar** JaCoCo y PIT solo si el Nexus de la VDI los sirve, nunca caseras; harness probó la mutación como señal y como puerta y no pasó su regla (4 de 7 y 5 de 8), que aquí vale como hipótesis. Límite de la medida: 12 tareas, un modelo y dos librerías sin Spring | — |
| 6 | Herramientas del catálogo como recetas sobre las tareas y el guardián: jtest, jfind, api-map, port-free y kill-zombies. Workflows «arreglar test», «explicar» y «cerrar tarea». `handoff lint`: comprueba con el índice de la entrega 4 que los fichero:línea citados en el handoff siguen existiendo, sin llamar al modelo. Los logs de tareas que entren en un prompt pasan antes por el filtro de secretos. **De Gary:** el filtro de secretos parte de `gary/doctor/redact.py:28-48` con sus tests (`tests/test_doctor_redact.py`); `api-map` parte de `gary/inventory/lenses.py`, que detecta endpoints Spring (483), Feign (566), RestTemplate (617), WebClient (657), entidades (718) y tests sin aserciones (826), con su escáner `java_source.py` | Cada herramienta y cada workflow con su test |
| Gary, en reserva | Se ordenan con `dolor.md`, como el resto: (a) coste y modelo de cada respuesta en la ventana, pasando el agente a `--output-format json` (`gary/copilot.py:186-215`), cuando la prueba en la VDI confirme el formato; (b) catálogo de skills con huella SHA-256 (`gary/skills/`) para el catálogo de la 6; (c) respuestas en JSON validadas por script, con un reintento que devuelve al modelo todos los fallos juntos (`gary/automation/reply.py`, `plan.py`); (d) `JvmLock`: comparar también el `startInstant` del PID, por si Windows lo reutiliza | — |
| 7+ | Resto del catálogo, de 5 en 5, en el orden que diga el usuario | Cada lote con sus tests |

### Entrega A — El arnés (la estrella de IdeFalso)

**Misión.** IdeFalso vale por lo que saca de Copilot, no por ser un editor. El arnés es:
- el contexto justo desde la navegación;
- tareas pequeñas;
- verificación con el compilador y los tests;
- medir con tareas propias.

Los modelos del usuario son de gama media y rápidos (GPT 6 Luna, Haiku 5.5 y MAI Code 2 Flash), no modelos diminutos.

**De dónde sale.** Dos investigaciones hechas por separado, que coinciden casi pieza por pieza:
- la de Claude: `IdeFalso-scratch/investigacion-arnes/SINTESIS.md`, con 32 resúmenes de arXiv bajados y 46 de 47 citas comprobadas con un script;
- la de la otra IA: `docs/investigacion/arnes-otra-ia.md`. Claude comprobó en la fuente sus cifras nuevas: Hashline, CodeCureAgent, AGENTS.md (Lulla), Ambig-SWE, NoLiMa, LongCodeBench y 2601.09695.

**Lo que dicen los datos (verificado):**

| Pieza | Respaldo |
|---|---|
| Verificar con algo determinista, nunca con el juicio del modelo | Self-repair 2306.09896 (ICLR 2024): las ganancias a veces «not present at all». LLM como juez 2507.16587 (TSE): los modelos pequeños no saben juzgar. Self-Debug 2304.05128: con el error de ejecución, iguala a generar «more than 10x» candidatos |
| Pocos intentos | 2411.17501: los intentos óptimos suelen ser «fewer than 10». Tests flojos: «31.08%» de parches sospechosos (2410.06992) |
| Contexto corto y dirigido | 2510.05381: cae entre un «13.9%» y un «85%» al crecer el contexto, aun con recuperación perfecta. NoLiMa 2502.05167: GPT-4o baja a «69.7%» con 32K. LongCodeBench 2505.07897: Claude 3.5 Sonnet pasa del «29% to 3%» entre 32K y 256K |
| El fuerte dirige y el débil ejecuta | 2603.26458: fuerte sobre débil «62%» frente al fuerte solo «60%»; débil sobre débil «42%» frente a «44%». Solo revisar suma 2 puntos; planificar, 11. 2611.04320: un planificador grande con un programador pequeño «can sometimes be as competitive» |
| El formato de edición importa en la gama media | Hashline (Can Bölük, blog, 16 modelos, 3 × 180 tareas): gana al parche en «14/16», con +15 puntos de media; «the weakest models gained the most» |
| Lo sencillo gana con los modelos nuevos | 2601.09695: con LLM actuales, el enfoque simple supera a las herramientas complejas de tests en líneas, ramas y mutación (+17,72 %, +19,80 % y +20,92 %). mini-SWE-agent: unas 100 líneas y «>74%» en SWE-bench Verified |
| Fábrica con tres filtros | CodeCureAgent 2509.11787, con 1.000 avisos de SonarQube en 106 proyectos Java. Aprueba un parche si (1) compila, (2) desaparece el aviso sin avisos nuevos y (3) pasan los tests. Resultado: «96.8%» de arreglos plausibles, «86.3%» correctos y «2.9 cents» por aviso |
| Preguntar cuando falta información | Ambig-SWE 2502.13069 (ICLR 2026): hasta «74%» mejor al interactuar con tareas poco especificadas |
| Memoria: poca y escrita a mano | 2602.11988: no sube el acierto y cuesta «over 20%» más. 2601.20404: −28,64 % de tiempo y −16,58 % de tokens con acierto parecido. Se contradicen en el coste, así que se mide |
| Medir con repeticiones y repos privados | 2602.07150: una sola ejecución varía de «2.2 to 6.0» puntos. 2512.10218: «3 times» mejor en SWE-bench Verified por memoria del modelo; un repo privado no tiene ese problema |

**Quién ya lo hizo:**

| Pieza | Referencia | Veredicto |
|---|---|---|
| Pasos fijos | Agentless | **Adaptar**: para micro-tareas |
| Agente con puertas | mini-SWE-agent; Copilot CLI ya es el agente | **Adoptar**: Copilot sigue siendo el agente |
| Planificador y editor | Aider architect/editor | **Adaptar** |
| Filtros de la fábrica | CodeCureAgent | **Adoptar** sus 3 pasos |
| Banco de tareas a partir de commits | Método SWE-bench | **Adaptar** |
| Medida | `pass^k` (τ-bench) y barras de error (Miller 2024) | **Adoptar** |

**Lo que no se hace (con datos):**
- juez LLM o autocrítica sin ejecutar nada;
- que el modelo escriba los tests que juzgan su propio parche (2511.16858);
- un débil dirigiendo a otro débil;
- ficheros enteros o el mapa del repo en el contexto;
- cientos de muestras;
- routers o evaluadores entrenados;
- enjambres de agentes.

**El deslizador de autonomía.** Qué modo gana en cada tipo de tarea lo decide A0, no la opinión:
- **micro**: pasos fijos e IdeFalso aplica el parche, así que elegimos el formato de edición;
- **agente**: Copilot con `--write` en un worktree, con el mismo paquete de contexto y las mismas puertas después.

#### A0 · Banco de tareas (va primero)
- **Qué es.**
  - `ide bench new <repo> --from-commit <sha>` crea una tarea a partir de un commit real:
    - la base es el padre del commit, más los tests que el commit cambió;
    - la instrucción es el mensaje del commit, que el usuario puede editar;
    - el oráculo son esos tests.
  - Cada tarea es un `tarea.properties` en `IDEFALSO_HOME/bench/<banco>/<id>/`, con repo, commit base, instrucción, comando del oráculo, modo (`micro` o `agente`) y tope de tiempo.
  - **Ficheros del oráculo:** los que el commit cambió dentro de una carpeta `test` o `tests`. Se guardan en `oraculo.ficheros` y el usuario los puede editar. En el worktree se ponen con `git checkout <sha> -- <ficheros>` encima del padre.
  - **Comando del oráculo:** `--oracle "<comando>"`. Si no se da, se usa la tarea `test` del repo (`tareas.properties`). Al agente no se le dice cuál es.
  - **Validación al crear:** el oráculo debe fallar en el padre con los tests puestos y pasar en el commit. Si no, `new` rechaza la tarea y explica cuál de las dos cosas falla.
  - **En A0 solo existe el modo `agente`.** El modo `micro` llega con A1. El campo se guarda ya para no cambiar el formato después.
- **Ejecutar.** `ide bench run <banco> --model <m> --repeat 3`. Cada ejecución:
  - va en un worktree desechable y lanza el agente con lo que ya hay (`AgentInvocation`);
  - pasa el oráculo y apunta si pasa, el tiempo y los créditos;
  - los créditos se leen de los eventos JSONL de `--output-format json` (`session.usage_checkpoint` y `result`), como hacía Gary en `gary/copilot.py:186-215`;
  - los fallos de entorno (red, cuota o autenticación, según `AgentErrorClassifier`) se cuentan aparte y no son fallo de la tarea;
  - al acabar, el worktree se borra;
  - el resultado se añade como una línea JSON a `IDEFALSO_HOME/bench/<banco>/runs/<etiqueta>.jsonl`, con tarea, repetición, `pasa`, `fallo_entorno`, segundos, créditos (`nanoAiu` y `premiumRequests`), modelo y versión de Copilot. La etiqueta sale de `--label`; si no se da, es el modelo.
- **Informe.** `ide bench report <banco>` muestra, por tarea y por modelo:
  - el acierto sobre las k ejecuciones y `pass^k`;
  - los créditos y el tiempo medios;
  - en total, el acierto con su barra de error.
  
  `--compare <a> <b>` compara por parejas, sobre las mismas tareas. Una mejora más pequeña que el ruido no cuenta.

  **Cuentas exactas**, para que los tests sean deterministas:
  - Las ejecuciones con `fallo_entorno` no cuentan, ni como acierto ni como fallo.
  - Acierto de una tarea = pasan / ejecuciones válidas.
  - `pass^k` = fracción de tareas en las que pasan todas sus k ejecuciones válidas.
  - Barra de error del acierto total: error estándar sobre las tareas, que es la desviación de los aciertos por tarea dividida por √n (Miller 2024). Se muestra como ±1,96·EE.
  - `--compare`: para cada tarea común, la diferencia de acierto entre a y b. Se muestran la media, su EE y cuántas tareas gana cada uno.
  - Si |media| < 1,96·EE, el veredicto es «sin diferencia».
- **Tamaño.** Empieza con 5 tareas para medir lo que cuesta una pasada. Luego sube a 20 tareas × 3 repeticiones.
- **Primeros experimentos**, que deciden A1, A2 y A4:
  1. Qué modelo planifica mejor y cuál ejecuta más barato.
  2. Con paquete de contexto y sin él.
  3. Con handoff y sin él.
  4. Una tarea en una sola llamada, frente a la misma tarea partida en fichas atómicas (A2).
- **Reglas.**
  - Solo la CLI, sin pantalla nueva.
  - Los topes de RAM no cambian.
  - Los tests usan `FakeAgent` (resuelve o falla a demanda y emite JSONL de créditos); nada de Copilot real en los tests.

*Terminado cuando:* con `FakeAgent`, de punta a punta:
- `new --from-commit` crea una tarea cuyo oráculo falla en la base y pasa con el commit;
- `run --repeat 3` da los aciertos esperados, los créditos leídos del JSONL y los fallos de entorno aparte;
- `report` calcula bien `pass^k` y la comparación por parejas;
- `RunTests`, `NavTests` y `node --test` pasan enteros.

#### A0b · Ajustes tras verificar A0 (Claude, 25-11)
- **Lo que mide que no haga trampas, fijado con un test.** `BenchExecutor` ya vuelve a poner los ficheros del oráculo después del agente (`BenchExecutor.java:196`), pero ningún test lo comprueba. Añadir a `FakeAgent` un modo que reescriba el test del oráculo para que pase sin arreglar nada. La ejecución debe salir `pasa=false`.
- **Ficheros tocados y sospecha.** Cada línea del `.jsonl` lleva `ficheros_tocados`: lo que cambió el agente respecto al estado en que lo recibió (base más oráculo). Una forma de sacarlo: después de poner el oráculo, hacer un commit local en el worktree desechable; tras el agente, `git status --porcelain` antes de volver a poner el oráculo. Lleva también `sospechosa=true` si el agente tocó:
  - un fichero del oráculo;
  - otro fichero de test;
  - un fichero de build (`pom.xml`, `build.gradle*`, `settings.gradle*`, `.mvn/`, `tareas.properties`).

  `report` cuenta las sospechosas por tarea y en el total. No cambian el acierto: son para que el usuario las mire.

  Motivo: un agente con `--write` puede pasar el oráculo sin arreglar nada. Le basta con saltarse los tests en el `pom.xml` (`skipTests`) o con tocar otro test. SWE-Bench+ (2410.06992) encontró un «31.08%» de parches sospechosos por culpa de tests flojos.
- **Orden estable en el informe.** `BenchReport.java:175` usa `Map.copyOf`, que pierde el orden. Las tareas deben salir en el orden de `BenchTask.loadAll`; lo propuso la otra IA en su informe de A0.

*Terminado cuando* se cumple todo lo anterior y `RunTests`, `NavTests` y `node --test` pasan enteros.

#### A0c · Primera medida real: Haiku y Hydrogen, con skill y sin ella (pedida el 26-11)
**Por qué.** El método aún no se ha medido con ningún modelo real: los tests usan `FakeAgent`. Haiku 5.5 es uno de los modelos de Copilot del usuario, y `claude -p --model haiku` lo ejecuta aquí, en Linux. Gemini 4 Hydrogen (`agy`) es el segundo modelo de la comparación. Así medimos antes de llegar a la VDI.

**Quién ya lo hizo:**

| Pieza | Referencia | Veredicto |
|---|---|---|
| Medir una skill con y sin ella, por parejas y sobre las mismas tareas | SkillsBench 2602.12670: las skills preparadas suben la media de 33,9 % a 50,5 % («+16.6 percentage points»). «Focused Skills with at most three modules outperform larger or exhaustive bundles». «smaller models with Skills can match larger models without them» | **Adoptar** el método de medida |
| Fichero de contexto genérico | 2602.11988: un `AGENTS.md` cuesta «over 20%» más sin subir el acierto | **No se usa**: la skill es corta y propia del tipo de tarea |
| Perfil de agente | `AgentProfile` y `AgentRunner` ya existen | **Adaptar** |

**Hechos que Claude comprobó el 26-11** (en `IdeFalso-scratch/a0c-sonda/`):
- **`claude` 2.1.331.**
  - `--safe-mode` desactiva CLAUDE.md, skills, plugins, hooks y MCP, y mantiene la sesión OAuth. `--bare` no sirve: exige `ANTHROPIC_API_KEY`.
  - Lee el prompt por stdin.
  - Con `--output-format json` devuelve `is_error`, `num_turns`, `total_cost_usd`, `usage.input_tokens`, `usage.cache_creation_input_tokens`, `usage.cache_read_input_tokens` y `usage.output_tokens`.
  - Una llamada mínima con Haiku costó 0,0015 $.
- **`agy` 1.5.15.**
  - Modelos `gemini-4-hydrogen-low|medium|high|xhigh`: el esfuerzo va en el nombre.
  - **No lee el prompt por stdin** (da «empty prompt»). El prompt va como argumento, justo detrás de `-p` y al final de la línea: si `-p` va antes de `--model`, toma `--model` como prompt.
  - Con `--output-format json` devuelve `status` (`SUCCESS` o `ERROR`), `response`, `duration_seconds`, `num_turns`, `usage.input_tokens`, `usage.output_tokens`, `usage.thinking_tokens`, `usage.cache_read_tokens` y `usage.total_tokens`. **No da el coste en $.**
  - `--disable-slash-commands` desactiva la expansión de skills en modo print.
- **Sin comprobar:** el modo desatendido con permiso de escritura. El clasificador de permisos de Claude bloqueó la prueba con `--dangerously-skip-permissions`. Es el paso 0 de esta entrega.
- **Esta máquina no tiene Maven.** Solo tiene el JDK 25.

**Qué se construye:**
1. **Perfiles de agente con nombre.** `ide bench run <banco> --agente copilot|claude|agy`. Sin `--agente` se usa `copilot`, que es lo que hay hoy.
   - Cada perfil es un `AgentProfile` fijo en el código.
   - Campo nuevo, `promptFlag`:
     - vacío: el prompt va por stdin, como hoy (copilot y claude);
     - `-p`: el prompt va como último argumento, detrás de `-p` (agy).
   - Un prompt de más de 100 KB que deba ir como argumento da un error claro y no lanza el agente. Linux admite como mucho 128 KB por argumento.
   - Perfiles de partida. El paso 0 confirma los argumentos exactos:
     - **claude:** `claude -p --safe-mode --output-format json`. Para escribir, `--permission-mode acceptEdits` y `--allowedTools` limitado a `mvn`, `git status`, `git diff`, `ls` y `cat`. Sin `--effort`.
     - **agy:** `agy --disable-slash-commands --output-format json`. Para escribir, la combinación mínima que deje editar y lanzar `mvn` en modo print. Prueba primero `--mode accept-edits` y `--sandbox`. Si solo funciona `--dangerously-skip-permissions`, vale dentro del worktree desechable, pero se apunta en el informe. Sin `--effort`, porque el esfuerzo va en el nombre del modelo.
   - **Aislamiento de agy.** El paso 0 lista qué carga por defecto: reglas del usuario en `~/.gemini`, `GEMINI.md` o `AGENTS.md` del workspace, memorias y MCP. Desactiva lo que se pueda. Lo que no se pueda desactivar va al informe.
   - Lo que pierde el `-s` en `withJsonOutput()` es propio de Copilot: no debe romper los otros perfiles.
2. **Uso común para los tres formatos.**
   - Un record `AgentUsage` con:
     - agente;
     - tokens de entrada, de lectura de caché, de escritura de caché y de salida;
     - turnos;
     - `coste_usd`, que solo da claude (null en los demás);
     - `nanoAiu` y `premiumRequests`, que solo da copilot.
   - Un parser por formato: `copilot-jsonl` (el `CopilotUsage` de hoy), `claude-json` y `agy-json`.
   - Error del agente: claude con `is_error: true` o agy con `status` distinto de `SUCCESS`. Se guarda en `estado_agente`. **No** cuenta como fallo de entorno salvo que `AgentErrorClassifier` lo reconozca.
   - Cada línea del `.jsonl` añade `agente`, los tokens, `turnos`, `coste_usd` y `estado_agente`. Las líneas antiguas, sin esos campos, se siguen leyendo.
   - `report` añade los tokens medios por ejecución y el $ medio cuando lo hay. `--compare` funciona entre etiquetas de agentes distintos.
3. **La skill en el prompt.** `bench run … --preambulo <fichero.md>`.
   - El prompt queda así: el texto del preámbulo, una línea `---` y la instrucción de la tarea.
   - Es el mismo texto para los tres agentes. No depende del sistema de skills de cada CLI. En la VDI, Copilot en modo `-p` la recibe igual, y A1 la usará así para meter la skill de cada tipo de tarea.
   - Cada línea del `.jsonl` lleva `preambulo` (el nombre del fichero) y `preambulo_sha` (los 12 primeros caracteres del SHA-256).
   - Sin `--preambulo`, el prompt es solo la instrucción, como hoy.
4. **La skill la escribe Claude.** Está al final de esta sección. Cópiala tal cual en `skills/java-arreglar.md` y no la cambies. Si ves algo mal, dilo en el informe.

**Tareas: 5, del repo público `jhy/jsoup`** (Maven y JUnit 5). Si no salen 5 que cumplan los criterios, usa `apache/commons-lang`.
- **Commits desde el 01-09-2026.** Así quedan fuera del entrenamiento de los modelos: según 2512.10218, en los bancos públicos la memoria del modelo infla el acierto.
- **Tamaño de cada commit:**
  - toca como mucho 3 ficheros de `src/main`, con 150 líneas o menos;
  - añade o cambia tests en `src/test`;
  - mejor arreglos de bugs con referencia a una issue.
- **Oráculo:** `mvn -q -o test -Dtest=<clases de test del commit> -Dsurefire.failIfNoSpecifiedTests=false`, en menos de 2 minutos. `bench new` ya comprueba que falla en el padre y pasa con el commit.
- **Instrucción:** el mensaje del commit. Si no basta para saber qué hay que hacer (por ejemplo, «Fixes #2345»), reescríbela a mano con lo que dice la issue, como lo pediría un usuario. No des la solución ni nombres los tests del oráculo.
- **Maven:**
  - baja Apache Maven 3.9.x de la web de Apache a `IdeFalso-scratch/a0c/maven` y comprueba su SHA-512;
  - ponlo en el PATH solo para el banco;
  - haz `mvn dependency:go-offline` una vez en el clon.
  - Si jsoup no compila con el JDK 25, apúntalo y pasa a commons-lang.
- **Dónde va cada cosa:**
  - el clon, en `IdeFalso-scratch/a0c/jsoup`;
  - `IDEFALSO_HOME=IdeFalso-scratch/a0c/home`, que no se mezcla con el del usuario.

**Experimento.** Lo ejecuta la otra IA y Claude lo verifica.
- **Paso 0. Perfiles.**
  - En un repo git de prueba, con cada agente, pide crear un fichero y lanzar `mvn -v`.
  - Apunta los argumentos exactos que funcionan y lo que carga agy por defecto.
- **Pasada 1, línea base.** 5 tareas × 3 repeticiones × 2 agentes, con `--timeout 900`:
  - `--agente claude --model haiku --label haiku-base`;
  - `--agente agy --model gemini-4-hydrogen-medium --label hydrogen-base`.
- **Pasada 2, con skill.** Lo mismo, con `--preambulo skills/java-arreglar.md` y las etiquetas `haiku-skill` e `hydrogen-skill`.
- **Tope de gasto.** Si la suma de `coste_usd` de Haiku pasa de 5 $, para y avisa.
- **Informe.**
  - `bench report` completo;
  - `--compare haiku-base haiku-skill`;
  - `--compare hydrogen-base hydrogen-skill`;
  - `--compare haiku-base hydrogen-base`;
  - las sospechosas, revisadas una a una.
- **Lectura honesta.** Con 5 tareas, las barras de error son anchas. Esta pasada mide el coste y pone a punto el montaje; no da un veredicto. Si el montaje funciona, se sube a 20 tareas × 3, como dice A0.

**Tests.** Con TDD y con `FakeAgent`; nada de agentes reales en los tests.
- `FakeAgent` gana `FAKE_AGENT_FORMAT=claude-json|agy-json`, que emite esos JSON con los campos de arriba. Los parsers se prueban con cifras exactas.
- `FakeAgent` apunta por dónde le llegó el prompt (stdin o argumento):
  - con el perfil agy, el prompt llega como último argumento, detrás de `-p`;
  - con copilot y claude, llega por stdin.
- Un prompt de más de 100 KB con `promptFlag` da error y no lanza el agente.
- Con `--preambulo`, el `prompt.md` de la ejecución empieza por el preámbulo, sigue con `---` y termina con la instrucción; el `.jsonl` lleva `preambulo_sha`.
- Las líneas `.jsonl` antiguas se siguen leyendo en `report`.
- `report` muestra los tokens y el $, y `--compare` cruza etiquetas de agentes distintos.

**Reglas.**
- Los agentes reales solo escriben en los worktrees desechables del banco. Nunca en IdeFalso ni en el clon. Sin push.
- Los resultados van a `docs/revision/a0c-medida.md`:
  - fecha y máquina;
  - versiones de las CLIs;
  - argumentos de cada perfil;
  - tablas del informe.
- Rutas relativas o con `~`; nunca `/home/...`.

*Terminado cuando:*
- todos los tests de arriba están en verde;
- `RunTests`, `NavTests` y `node --test` pasan enteros;
- existen las 4 etiquetas con 15 líneas cada una, o con los fallos de entorno explicados;
- `docs/revision/a0c-medida.md` tiene el paso 0 y las dos pasadas;
- `git grep -n -I -E '<email>|<ruta personal>'` no da nada.

**La skill (`skills/java-arreglar.md`, texto exacto):**

```markdown
# Arreglar o cambiar código Java en un proyecto Maven

## 1. Entender antes de tocar
- Lee la tarea dos veces. Escribe en una frase qué comportamiento debe cambiar.
- Busca con grep el nombre de la clase, del método o el texto del error que cita la tarea.
- Lee solo los métodos implicados y sus llamadores directos, no ficheros enteros.
- Si existe el test de la clase afectada (`src/test/java/.../<Clase>Test.java`), léelo: enseña cómo se usa la API.

## 2. Cambiar lo mínimo
- Toca solo `src/main`. No cambies ni añadas tests, ni `pom.xml`, ni la configuración del build.
- No cambies nombres, parámetros ni tipos de retorno de métodos públicos, salvo que la tarea lo pida.
- Sigue el estilo del fichero: sangría, nombres y comprobaciones de null.
- Mejor un cambio pequeño y localizado que reescribir.

## 3. Comprobar con el compilador y los tests
- Ejecuta los tests de las clases que has tocado:
  `mvn -q -o test -Dtest=<Clase>Test -Dsurefire.failIfNoSpecifiedTests=false`
- Si falla, lee el primer error entero y corrige eso. Como mucho 3 intentos.
- Si no lo consigues, para y explica qué falta. No desactives ni te saltes tests.
- Termina con dos líneas: qué cambiaste y qué tests pasaron.
```

**A0c verificada por Claude el 26-11** (`2dba6f0`).
- Tests en un worktree limpio: 85/85, 7/7 y 12/12.
- La skill es idéntica a la del contrato (`a59f97d3ead8`) y el grep de privacidad no da nada.
- El script de Claude recalcula las cifras del informe desde los 4 `.jsonl` y salen iguales.
- **Lo que vale:** la skill gana en eficiencia, y en todas las tareas, no solo en la media.
  - Cambio medio por tarea, de base a skill:
    - Haiku: −33 % ±15 de tiempo, −33 % ±13 de tokens y −35 % ±24 de $;
    - Hydrogen: −22 % ±3,5 de tiempo y −30 % ±16 de tokens.
  - Las 5 tareas bajan con los dos modelos.
  - Las sospechosas pasan de 15 a 0.
  - El −53 % de $ total del informe lo empuja una sola ejecución de 0,29 $; la cifra robusta es la media por tarea.
- **Lo que no vale todavía:**
  1. **Haiku frente a Hydrogen no fue justo.** Haiku tuvo denegaciones de permisos en 30/30 ejecuciones (tuberías, `timeout`, `;`) y Hydrogen en ninguna.
  2. **La columna de tokens mezcla dos definiciones.** En claude incluye la caché y en agy no: 973.581 frente a 80.253.
  3. **Las tareas son fáciles.** Hydrogen acierta 30/30, así que no se puede medir si la skill sube el acierto.

#### A0d · Medida justa y banco más difícil (Claude, 26-11)
1. **Los mismos permisos para los dos agentes.**
   - El perfil `claude` usa el sandbox de Claude Code y deja Bash libre dentro de él. En esta máquina están `bwrap` y `socat`.
   - Se configura con `--settings <fichero>`, porque `CommandLine.splitArgs` quita las comillas del JSON. El fichero:
     ```json
     {"sandbox":{"enabled":true,"autoAllowBashIfSandboxed":true}}
     ```
   - Se quitan `--allowedTools` y `--permission-mode acceptEdits` si dejan de hacer falta.
   - **Paso 0, con los dos agentes:**
     - `mvn -q -o test … | tail -40` funciona, y `permission_denials` sale vacío;
     - escribir un fichero fuera del worktree falla.
   - Si `--safe-mode` no aplica `--settings`, usa `--permission-mode bypassPermissions` dentro del worktree desechable y apúntalo.
2. **Una sola definición de tokens.**
   - Total = entrada + caché leída + caché escrita + salida, para todos los agentes.
   - `computeTotalTokens` no depende del agente.
   - `report` enseña las cuatro columnas y el total.
   - `turnos`: en agy, `num_turns` cuenta los mensajes del usuario (siempre 1), así que en agy sale «—».
   - El campo `version_copilot` pasa a `version_agente`. Las líneas antiguas se siguen leyendo.
3. **`--compare` también compara el coste.**
   - Además del acierto, da el cambio relativo por tarea en segundos, tokens totales y $ (si hay $): la media, ±1,96·EE y en cuántas tareas baja.
   - Mismo criterio de «sin diferencia».
   - La señal de A0c está en el coste, y hoy hay que sacarla con un script aparte.
4. **Banco de 20 tareas.**
   - Las 5 de A0c, más 15 nuevas de `jhy/jsoup`, `apache/commons-lang` o `apache/commons-text`, con commits desde el 01-09-2026.
   - Las nuevas son más difíciles: tocan de 2 a 6 ficheros de `src/main`, con 400 líneas como mucho. Al menos 8 de las 20 tocan 3 ficheros o más.
   - Las demás reglas (validación, instrucción y Maven sin red) son las de A0c.
5. **Pasadas.**
   - 20 tareas × 3 repeticiones × 2 agentes × 2 brazos = 240 ejecuciones.
   - Etiquetas: `haiku-base-2`, `haiku-skill-2`, `hydrogen-base-2` y `hydrogen-skill-2`.
   - **La skill no cambia** (`a59f97d3ead8`), para poder comparar con A0c. La propuesta de la otra IA (lanzar `mvn` sin tuberías) sobra si el punto 1 funciona. Si no funciona, se mide aparte como skill v2.
   - Tope: 10 $ de Haiku.
   - Unas 7 horas: puede ir de noche.
6. **Para la VDI (no ahora).** Medir también `--no-custom-instructions`: Gary midió unos 18.000 tokens de entrada menos por llamada sumándolo a `--disable-builtin-mcps`, que ya usamos (Copilot 1.0.98, 15-11). El perfil `copilot` de hoy solo deja escribir (`--allow-tool=write`), así que en modo agente Copilot no podría lanzar `mvn`. Antes de la pasada en la VDI hay que decidir el permiso de shell, por ejemplo `--allow-tool='shell(mvn)'`, con los mismos criterios.

**Tests** con TDD y `FakeAgent`:
- el total de tokens con la misma definición en los tres formatos;
- «—» en los turnos de agy;
- leer las líneas con `version_copilot`;
- `--compare` con segundos, tokens y $ y cifras exactas;
- el perfil `claude` pasa `--settings` con la ruta del fichero.

*Terminado cuando:*
- los tests están en verde y `RunTests`, `NavTests` y `node --test` pasan enteros;
- hay 8 etiquetas: las 4 de A0c y las 4 nuevas, con 60 líneas cada una o con los fallos de entorno explicados;
- `docs/revision/a0d-medida.md` tiene el paso 0, el informe, los `--compare` y las sospechosas revisadas;
- el grep de privacidad no da nada.

#### A0e · Skill v2: que no se rinda (Claude, 26-11)
**Por qué.** En A0d, Haiku con la skill v1 acierta 49/60 y sin ella 56/60. Tarea a tarea, son −11,7 puntos ±10,9. La skill sí ahorra: −30 % ±10 de $, y −22 % ±11 en las 14 tareas que los dos aciertan siempre. Claude leyó los logs el 26-11. Casi todo el bajón está en `jsoup-2646` (0/3 con skill, 3/3 sin ella):
- los tests de la tarea usan constantes que aún no existen (`MaxFormattingElements`…), así que no compilan;
- con «cambio mínimo» y «si no lo consigues, para y explica», Haiku concluye que esos tests son de otra rama y para a los ~20 turnos, gastando 0,02 $;
- en otra repetición pide al usuario «una decisión» sobre dos tests que cree contradictorios, aunque sin skill pasan los dos.

**Quién ya lo hizo.** El método de skill-creator de Anthropic: medir la skill contra sus evals, leer las trazas de los fallos, cambiar el texto y volver a medir contra la versión anterior. **Veredicto: adoptar.** Las evals son nuestro banco de 20 tareas. La base de la comparación es la v1 (`haiku-skill-2`) y sin skill (`haiku-base-2`), no algo nuevo.

**Qué hacer:**
1. **Crear `skills/java-arreglar-v2.md`.** No toques `skills/java-arreglar.md`: la v1 queda para A0d. Es la v1 con solo estos tres cambios, para saber qué mide la pasada:
   - en la sección 2, cambia «Mejor un cambio pequeño y localizado que reescribir.» por «Mejor un cambio pequeño y localizado que reescribir, pero haz todo lo que pide la tarea, aunque toque varios ficheros.»;
   - en la sección 2, añade al final: «Los tests de la tarea son la especificación: no están mal ni son de otra rama. Si no compilan porque usan clases, métodos o constantes que no existen, crearlos en `src/main` es parte de la tarea.»;
   - en la sección 3, cambia «Si no lo consigues, para y explica qué falta.» por «Nadie va a contestar preguntas: no pidas decisiones. Si dos tests parecen contradecirse, manda el de la tarea. Si tras 3 intentos sigue el mismo error, cambia de enfoque antes de rendirte; si aun así no sale, explica qué falta.».
2. **Pasada `haiku-skill-3`.** Mismo `IDEFALSO_HOME`, mismas 20 tareas, `--agente claude --model haiku --repeat 3 --timeout 900 --preambulo <ruta de la v2>`.
   - Puede correr a la vez que `hydrogen-skill-2`: no se pisan, porque son proveedores distintos. Nunca más de 2 procesos.
   - No recompiles `a0c/classes` mientras corre `hydrogen-skill-2`, porque se ejecuta desde ahí. Esta entrega no necesita código.
   - Tope: 6 $ (lo que costó Haiku sin skill).
3. **Comparar con `--compare`.** v1 frente a v2 (`haiku-skill-2` y `haiku-skill-3`), y sin skill frente a v2 (`haiku-base-2` y `haiku-skill-3`).
4. **Regla fijada antes de medir.** La v2 sustituye a la v1 si cumple las dos cosas frente a `haiku-base-2`:
   - el acierto sale «sin diferencia»;
   - los $ bajan, con el intervalo entero por debajo de 0.
   Si no cumple, se apuntan los datos y decide el usuario.

**Aviso de sobreajuste.** La v2 sale de leer fallos de este mismo banco, así que la ganancia medida aquí es optimista. Las reglas son genéricas y no nombran ninguna tarea. La prueba de verdad será con tareas nuevas.

*Terminado cuando:*
- hay 60 líneas en `haiku-skill-3` o los fallos de entorno están explicados;
- `docs/revision/a0e-skill-v2.md` tiene:
  - el diff de v1 a v2;
  - el `preambulo_sha` de la v2;
  - los dos `--compare`;
  - qué hizo Haiku en 2646, con la cita de su mensaje final;
  - las sospechosas;
  - si se cumple la regla del punto 4;
- el grep de privacidad no da nada.

#### M0 · Preflight: ¿el mapa de llamadas ayuda al agente? (pedido el 26-11)
**Por qué.** El usuario quiere un mapa de métodos inspirado en Floorplan (github `haydenschmitty/floorplan`, MIT). Tiene dos usos:
- **La parte visual, para el programador.** Ayuda seguro. No depende de esta medida: irá con maquetas cuando toque.
- **La parte para el agente.** Hay que medirla antes de construir el resto, igual que con la skill: que gaste menos y acierte más.

M0 mide solo eso. M1–M4 (Spring y Batch, esqueletos de test con mocks, cobertura y efecto de un parámetro) vienen después.

**Quién ya lo hizo** (cifras comprobadas en las fuentes el 26-11):

| Quién | Qué hace | Dato | Qué tomamos |
|---|---|---|---|
| Floorplan | Mapa de ficheros y endpoints. `query.mjs` (find, show, path, overview). Una línea en `CLAUDE.local.md` manda consultar el mapa | Sin medida publicada | Remitir a la herramienta, no volcar el mapa |
| RepoGraph, 2410.14684 (ICLR 2025) | Grafo de llamadas, en el prompt (con Agentless) o como herramienta (con SWE-agent) | SWE-bench Lite con GPT-4o: 27,33 → 29,67 % en el prompt, con +15 % de $ y +12 % de tokens. Como herramienta: 18,33 → 20,33 % | Los dos modos, como brazos |
| LocAgent, 2503.09089 | Tres herramientas: buscar entidad, recorrer el grafo y leer entidad | Acierta el fichero a la primera el 77,7 %, frente al 38,7 % de BM25 | Consultas pocas y completas |
| CoSIL, 2503.22424 (ASE 2025) | Recorre el grafo de llamadas por pasos | Acierta la función a la primera el 43–45 %, con Qwen 32B | — |
| Codebase-Memory, 2603.27277 | Grafo servido por MCP | ~10 veces menos tokens y 2,1 veces menos llamadas, pero la calidad baja del 92 al 83 % | Medir el acierto, no solo los tokens |
| SWE-agent, 2405.15793 | Diseño de la interfaz del agente | 18 % frente a 11 % con la shell normal. Búsqueda resumida 18 % frente a 12 % paso a paso. Ver 100 líneas 18 % frente a 12,7 % el fichero entero. Como mucho 50 resultados | Salida corta y acotada |
| Anthropic, «Writing effective tools for agents» (2025) | Pocas herramientas que resuelven una pregunta entera, respuesta breve o detallada, recortar | La respuesta breve gasta ~1/3 de los tokens. Claude Code corta cada respuesta a 25.000 tokens | Breve por defecto |
| Repo map de Aider | Mapa ordenado por un grafo de referencias, con presupuesto | 1.000 tokens por defecto | El presupuesto de la ficha |
| Talk like a Graph, 2310.04560 | Cómo se escribe un grafo como texto | El formato cambia el acierto entre +4,8 % y +61,8 %, según la tarea | Fase 1: elegir el formato midiendo |
| 2602.11988 | Ficheros de contexto tipo AGENTS.md | Más de un 20 % de coste sin mejor acierto | No volcar el mapa en instrucciones |
| harness, P1' (22-10; `~/.claude/docs/ahorro-contexto-y-coste.md:81`) | Serena, y ast-grep con LSP, como herramientas para Sonnet en tareas con contrato | **0 % de uso** en los dos brazos. No se midió en tareas exploratorias sin contrato | Comprobar si se repite: es una sola medida. Se prueba la herramienta de tres formas (sola, explicada en la skill y junto a la ficha), en tareas sin contrato y con dos modelos |
| harness, A/B con `claude -p` (22-10; memoria `ab-claude-p-cache`) | El coste de `claude -p` depende de si la caché está caliente | Variación del coste de hasta el 40 % con los brazos en ratos distintos; del 0 al 8 % alternándolos | Alternar los brazos por tarea y repetición |
| harness, D3 (04-11; `investigacion/cuaderno/probado.tsv:170`) | Revisión ciega de diffs de Haiku que pasaban los tests retenidos | 4 de 12 diffs «verdes» tenían un defecto real | Medir también si la suite completa sigue en verde |

**Veredicto: adaptar.** Los dos modos, la ficha en el prompt y la herramienta, están publicados. Nadie los ha medido en Java con Maven y agentes de CLI débiles. La base de la comparación es nuestra mejor configuración actual: Haiku con la skill que gane A0e. Solo construimos `ide mapa`, encima de la navegación de E4.

**Orden.** El código de la fase 0 puede empezar cuando A0d esté en master. Compílalo en su propia carpeta: las pasadas en marcha se ejecutan desde `a0c/classes`. Las fases 1 a 3 empiezan cuando cierre A0e.

##### Fase 0 — La herramienta y sus medidas (sin agentes)
**Antes, un arreglo pequeño (visto al verificar A0d el 27-11).** En `hydrogen-skill-2`, `lang-8159` r3 contó como fallo del agente. En realidad, agy no llegó a arrancar: `error.txt` dice `Error: authentication failed or timed out`, con `duration_seconds: 0`. La regla de autenticación de `AgentErrorClassifier` no cubre ese texto. Añádelo, con un test que use esa línea literal.

1. **`ide mapa <repo> <pregunta>`**, con cuatro preguntas:
   - `llamadores <Clase.metodo>`;
   - `llamados <Clase.metodo>`;
   - `camino <A> <B>`: el más corto, con 6 saltos como mucho;
   - `impacto <fichero|Clase.metodo>`: quién lo llama, hasta 2 saltos, y qué clases de test lo usan.

   Cómo responde:
   - **Salida breve por defecto:** una línea por método, `Clase.metodo/nParams fichero:línea`. Como mucho 30 resultados, y después «+N más». `--detallado` añade la firma.
   - Lee el código actual del worktree, con los cambios del agente. No deja caché dentro del repo.
   - **Las aristas salen de resolver cada llamada con `DefinitionResolver`.** `UsageFinder` busca por palabra y no vale para esto.
   - Si una llamada tiene varios destinos posibles (una interfaz con dos implementaciones), salen todos, marcados con `?`.
2. **La ficha: `ide mapa <repo> ficha --instruccion <fichero>`.**
   - Busca en el índice las clases y métodos que nombra la instrucción.
   - Para cada método da sus llamadores y llamados, a 1 salto.
   - Presupuesto: 1.000 tokens, estimados como caracteres/4. Recorta por orden de aparición.
   - Incluye el nombre de las constantes (`static final`) de las clases que nombra. Consejo de harness: sin ellas, el modelo se las inventa.
   - **Nunca usa los ficheros del oráculo.**
   - Si no encuentra nombres, la ficha sale vacía y se apunta.
   - El banco apunta `ficha_cubre`: si en la ficha sale alguno de los ficheros de `src/main` que cambió el commit origen. Motivo: en harness (`arquitectura/bateria-donde/INFORME.md`, 31-10), con un mapa señalado en el prompt, Haiku se ancló en lo que el mapa listaba. En la pregunta que el mapa no cubría falló 3 de 3; sin mapa acertaba 3 de 3.
3. **Registro de uso.**
   - Cada llamada a `ide mapa` escribe una línea JSON en `<worktree>/.idefalso/mapa-uso.jsonl`: la pregunta, el número de resultados, los caracteres de salida y los ms.
   - `.idefalso/` va en `info/exclude` del repo del banco, para que no cuente en `ficheros_tocados`.
   - El banco copia el registro a la carpeta de la ejecución y añade `mapa_consultas` a la línea del jsonl.
   - El banco pone un lanzador de `ide` en el `PATH` del agente, solo en los brazos con herramienta.
   - **Paso 0:** con el sandbox de claude y con agy, el agente lanza `ide mapa` y la línea aparece. Si un sandbox lo bloquea, apúntalo y propón otra salida.
4. **Modo de oráculo oculto: `oraculo.visible=false` en `tarea.properties`.**
   - Los ficheros del oráculo no entran en la línea base; se ponen después del agente, como hoy.
   - Solo valen tareas cuyos tests del oráculo compilan contra el `src/main` de la base y fallan al ejecutarse. Si usan nombres que todavía no existen, el agente no puede adivinarlos. `bench new` lo valida.
   - Hacen falta al menos 10 tareas así. Si las 20 actuales no dan 10, se añaden de jsoup o commons-lang con las reglas de A0d.
5. **Batería de calidad del grafo (script, sin IA).**
   - En jsoup y commons-lang, compara las aristas de `ide mapa` con las de los `.class` compilados (`javap -c -p`, o la API `java.lang.classfile` del JDK).
   - Una arista coincide si coinciden la clase dueña, el nombre y el número de parámetros.
   - Las llamadas dentro de lambdas cuentan para el método que las contiene. Se dejan fuera las llamadas al JDK.
   - Da la precisión y la exhaustividad.
   - Para seguir hace falta ≥90 % de precisión y ≥80 % de exhaustividad. Si no se llega, se apunta y se propone sacar las aristas de los `.class`.
6. **Brazos alternados.**
   - `ide bench run` acepta varios brazos en una pasada. Cada brazo lleva etiqueta, agente, modelo, preámbulo, ficha sí o no y herramienta sí o no.
   - Para cada tarea y repetición ejecuta los brazos uno tras otro, rotando el orden.
   - Cada brazo escribe en su propio jsonl, como hoy.
   - Motivo: en harness, el coste de `claude -p` variaba hasta un 40 % entre brazos corridos en ratos distintos, por la caché; alternándolos bajó al 0–8 %. En A0d y A0e los brazos corrieron por bloques. Los tokens totales no dependen de eso, pero los $ sí.
7. **La suite completa, además del oráculo.**
   - Después del oráculo, el banco corre toda la suite del módulo y apunta `suite_pasa`: sí, no o «—» si se agota el tiempo.
   - `bench new` comprueba que en el commit origen la suite pasa sin red. Si algún test ya falla allí, lo guarda en la tarea y no lo cuenta.
   - Mide en el paso 0 cuánto tarda la suite de jsoup y la de commons-lang. Si alguna pasa de 3 minutos, usa en su lugar los tests de los paquetes que tocó el agente, y apúntalo.
   - Motivo: en harness, 4 de 12 diffs que pasaban los tests retenidos tenían un defecto real.

**Tests** con TDD, sobre un repo de ejemplo pequeño con llamadas conocidas: una sobrecarga, una interfaz con dos implementaciones, una lambda, una llamada estática y una cadena. Cubren:
- las cuatro preguntas, con la salida exacta;
- el tope de 30 resultados;
- el recorte de la ficha por presupuesto;
- el registro;
- el modo oculto: el oráculo no está en la línea base y se vuelve a poner después;
- la validación de tareas ocultas;
- los brazos alternados: orden rotado por tarea y repetición, y un jsonl por brazo;
- `suite_pasa`, sin contar los tests que ya fallaban en el origen.

##### Fase 1 — Formato de la ficha (barata)
- **Dos formatos:**
  - F1: un bloque por método, con «llamado por:» y «llama a:».
  - F2: una arista por línea (`A -> B`).
- **40 preguntas generadas por script** desde el grafo de jsoup y commons-lang: ¿quién llama a X?, ¿llama A a B?, ¿hay camino de A a B? La respuesta correcta sale del grafo.
- Se pregunta con `claude -p --model haiku` sin herramientas y con agy Hydrogen: la ficha más la pregunta. Se mide el acierto y los tokens de entrada.
- **Gana el de más acierto.** Si empatan dentro de ±1,96·EE, gana el que gasta menos tokens.
- Tope: 1 $.

##### Fase 2 — La medida principal, con oráculo oculto
**Qué se pregunta:** si el mapa ayuda, y de qué forma dárselo. El 0 % de uso de harness es una sola medida, con Sonnet y en tareas con contrato. El usuario pidió el 27-11 comprobar si se repite, dándoselo como herramienta, en la skill y en el prompt.

- **Pasadas:** Haiku, la skill v2 en los cinco brazos, las tareas ocultas y 3 repeticiones, con los brazos alternados (fase 0, punto 6).

  | Etiqueta | Cómo se le da el mapa |
  |---|---|
  | `mapa-base` | No se le da |
  | `mapa-prompt` | La ficha, dentro del prompt |
  | `mapa-herr` | La herramienta, con una sola línea al final del prompt: «Tienes el comando `ide mapa` para ver quién llama a un método y a quién llama (`ide mapa --help`).» |
  | `mapa-skill` | La herramienta, y en la skill v2, al final de la sección 1, este texto literal (abajo) |
  | `mapa-todo` | La ficha y el texto de la skill |

  Texto de la skill para `mapa-skill` y `mapa-todo`:
  ```
  - Para saber quién usa un método, pregunta antes al mapa que a grep: `ide mapa llamadores Clase.metodo`.
    Para ver qué llama: `ide mapa llamados Clase.metodo`. Para saber qué puede romper un cambio:
    `ide mapa impacto Clase.metodo`.
  - Ejemplo: si la tarea habla de `Pedido.total()`, `ide mapa llamadores Pedido.total` te dice quién
    depende de él antes de cambiarlo.
  - El mapa puede no cubrirlo todo: si no sale lo que buscas, búscalo con grep.
  ```
  El ejemplo es inventado a propósito: ninguna tarea del banco tiene `Pedido`. La última línea es contra el anclaje que vio harness.
- **Hydrogen:** los cinco brazos, porque no cuesta $. Si la cuota no llega, al menos `mapa-base`, `mapa-herr` y `mapa-skill`, que responden a «¿lo usa?» con otro modelo.
- Tope: 12 $ de Haiku. Como mucho, 2 procesos a la vez.
- **Comparaciones fijadas antes de medir:**
  - Las cuatro principales son cada brazo frente a `mapa-base`, con `--compare`: acierto, `suite_pasa`, segundos, tokens y $.
  - Al ser cuatro comparaciones, el intervalo usa ±2,5·EE en vez de ±1,96·EE (Bonferroni para 4). `--compare` acepta `--z <valor>`, que por defecto es 1,96.
  - Además, como descripción y sin regla: `mapa-skill` frente a `mapa-herr` (si explicarle cuándo usarla cambia algo) y `mapa-todo` frente a `mapa-prompt` (si la herramienta suma algo a la ficha).
- **Uso de la herramienta**, en `mapa-herr`, `mapa-skill` y `mapa-todo`: en cuántas ejecuciones se usó, cuántas consultas hubo y de qué tipo. Por tarea y por repetición, para ver si el uso es estable o va a rachas.
- **Regla fijada antes de medir.** Un brazo gana en uno de estos dos casos:
  - el acierto sale «sin diferencia» o mejor, y los $ bajan con el intervalo entero por debajo de 0;
  - el acierto sube con el intervalo entero por encima de 0, y los $ no suben de forma clara.

  Si ganan varios, gana el más barato. **Si no gana ninguno, M0 termina aquí:** se apunta y no hay fase 3.
- Separar el acierto de `mapa-prompt` y `mapa-todo` según `ficha_cubre`. Si aciertan menos que `mapa-base` cuando la ficha no cubre el sitio, es anclaje, y se apunta.
- **Techo.** Con el oráculo visible, Haiku ya acierta 56–57 de 60 (harness avisa: un banco fácil solo separa en tiempo y tokens). Si `mapa-base` acierta ≥90 % también con el oráculo oculto, el acierto no discrimina: se decide por $ y `suite_pasa`, y se apunta que hacen falta tareas más difíciles.
- Si un brazo con herramienta la usa en menos del 30 % de las ejecuciones, se apunta, separando los tres brazos. Si ni con la skill la usa, se confirma lo de harness: el grafo sirve como dato en el prompt, no como herramienta.

##### Fase 3 — Confirmar con el oráculo visible (solo si hay ganador)
- El brazo ganador en las 20 tareas: 60 ejecuciones y unos 4 $.
- Se compara con la pasada de A0e que usa la misma skill.

**Fuera de M0:**
- Spring: la inyección, los endpoints y Batch van en M1, con tareas de un repo Spring público.
- La parte visual.
- La prueba en la VDI con Copilot, que será cuando el usuario lleve la ventana.

*Terminado cuando:*
- los tests están en verde y `RunTests`, `NavTests` y `node --test` pasan enteros;
- la batería de calidad tiene sus cifras;
- `--compare --z` funciona, con un test de cifras exactas;
- existe `docs/revision/probado.tsv`, con el formato del cuaderno de harness: `fecha`, `componente`, `hipotesis`, `antes`, `despues`, `coste`, `veredicto` y `fuente`, separados por tabuladores. Lleva una fila por cada medida desde A0c (permisos, skill v1, skill v2…) y las de M0. Desde ahora, cada medida añade su fila;
- `docs/revision/m0-mapa.md` tiene:
  - el paso 0 y la batería;
  - la fase 1;
  - la fase 2, y la fase 3 si toca, con los `--compare`;
  - el uso de la herramienta;
  - las sospechosas;
  - si se cumple la regla;
- el grep de privacidad no da nada.

#### A1–A4 · Esquema (cada una con su contrato cuando llegue su turno)
- **A1 · Cambiar o arreglar.** Sustituye a la H2 y necesita la 5. **03-12:** la primera pieza es una medida, la A1a (ver «A1 — El bucle del arnés: primero se mide el test que decide»). El mapa y el paquete de contexto esperan: en M1, ningún fallo fue de localizar. **03-12, noche:** la A1a está medida y su regla aplicada. La pieza es la A1c («Arreglar con el test que decide»). El punto 4 de esta lista queda en un botón de reintento: el bucle automático no se construye.
  1. Localizar con la navegación.
  2. Paquete de contexto: mapa de firmas de unos 1K tokens, vecinos a un salto, el método en rangos de líneas, un techo de 16K tokens y lo crítico al principio o al final.
  3. Modo micro: Copilot sin herramientas devuelve ediciones ancladas (buscar y reemplazar, o anclas por hash al estilo Hashline); IdeFalso las aplica en una copia.
  4. Compilar, pasar los tests y hacer hasta 3 intentos con el error exacto.
  5. Ver el diff de la 5. El modo agente usa las mismas puertas.
- **A2 · Plan y tareas atómicas.**
  - Entrevista al estilo grill-me: una pregunta cada vez, con la respuesta recomendada, y solo si falta información.
  - La dirige el modelo más fuerte (o el usuario). El resultado es `plan.md` con N fichas de tarea. Cada ficha lleva:
    - objetivo;
    - ficheros y métodos, sacados de la navegación;
    - firmas que debe respetar;
    - qué no tocar;
    - el test que decide, escrito en el plan y no por quien programa.
  - Primero las tareas que fijan las firmas, para que las siguientes encajen.
  - Ejecución: cada ficha va por A1 **en una sesión nueva y sin historial** (Copilot en modo headless), con su paquete de contexto y una línea de resumen del plan.
  - Las tareas van en orden, sobre la misma rama, y se hace commit tras cada puerta en verde.
  - Si una ficha falla sus 3 intentos, se para y se vuelve a planificar con el modelo fuerte o con el usuario. No se sigue sobre una base rota.
  - En paralelo solo van las fichas independientes, cada una en su worktree, y solo si hay RAM.
  - Tamaño de una ficha: un cambio coherente que un test pueda decidir (de 1 a 3 ficheros). Si se parte más, se pierde la coherencia y cada llamada cuesta créditos.
- **A3 · Fábrica con filtros.**
  - Es la H3 más los 3 pasos de CodeCureAgent.
  - Primero, receta determinista; lo que quede, por A1 en modo micro.
  - Lotes que el usuario pueda revisar.
- **A4 · Memoria.**
  - El handoff se queda en prácticas no estándar (Trampas y Decisiones), corto y escrito a mano.
  - Se mide con A0.

### H1–H4: hallazgos, arreglos y automatizar (de Gary)
No las hagas hasta que te las pidan. Cada una tendrá su contrato cerrado antes de empezar.

**H1.** **Hallazgos**, sin IA.
- Lee:
  - Sonar: JSON de la API, CSV y XLSX con varias hojas (el usuario elige la hoja);
  - SARIF 2.1.0;
  - escaner de seguridad: FPR/FVDL y XML;
  - CSV y XLSX genéricos, con sinónimos de cabecera.
- Si falta una columna, el usuario la elige en pantalla y queda guardada para esa forma de cabecera.
- Lista por regla (o por mensaje, si no hay regla) y por fichero. Pulsar abre el fichero en la línea, o el fichero sin más si no hay línea.
- El export real del usuario es un XLSX de 5 hojas **sin regla y sin línea** (`gary-scratch/DECISIONES-USUARIO.md:14`). Él quiere una herramienta flexible, no un lector a medida.
- **03-12.** El informe de `scripts-anteriores` dice otra cosa sobre la línea: su lector usa la columna `Line Number` y las líneas del Excel «ya no eran las del código», así que el Excel del trabajo trae línea. La clave de la regla sigue sin venir. La parte de Sonar en `.xlsx` se adelanta como **PR3** de la «Entrega PR». Un export sin línea se carga igual y abre el fichero sin más. Aquí quedan SARIF, escaner de seguridad y los CSV y XLSX genéricos. **Sonda del 03-12:** el Excel del trabajo tiene 5 hojas; `Issues Breakdown` trae 1.615 filas, todas con `Path` y con la línea como texto (`123L`), y ninguna con la regla.
- Base: `gary/findings/` (1.317 líneas y 107 tests; esquema en `model.py:68-92`, sinónimos en `tabular.py:26-33`). Java tiene todo lo necesario: `java.util.zip` y XML del JDK.
- 2 o 3 maquetas antes de construir.

*Terminado cuando:* Los fixtures de Gary dan los mismos hallazgos. Un XLSX de 5 hojas sin regla ni línea se carga eligiendo la hoja y las columnas

**H2.** **Arreglar con el agente.** *Sustituida por A1 (Entrega A): mismos pasos, más paquete de contexto, puertas y reintentos.*
- Desde un hallazgo o un grupo (misma regla o mensaje, hasta N ficheros), el agente en modo escritura recibe el fichero, el mensaje y la línea si la hay.
- El cambio se ve con el diff de la 5 y se acepta por fichero.
- Después corre la tarea `test` del repo.
- Necesita la 5 y la H1.

*Terminado cuando:* Con `FakeAgent`: un grupo de 3 → diff → aceptar 2 y descartar 1 → el repo queda como la foto, salvo esos 2 ficheros

**H3.** **Arreglos deterministas** para reglas con muchos hallazgos: la IA no interviene en cada hallazgo.
- Si la prueba en la VDI dice que Maven llega a OpenRewrite: **adoptar** sus recetas (Gary ya lo lanzaba: `gary/factory/recipe.py`).
- Si no: **adaptar** la fábrica de Gary (`gary/factory/tasks.py:56-257`, `prompts/make_fixer.md` y los 8 ejemplos `examples/java-S*`).
  - El arreglador es Java de un solo fichero.
  - Antes de ejecutarlo se revisa con el árbol de javac, como hace ya `nav/JavaSourceParser`.
  - Puertas de Gary: ejemplos, casos guardados, prueba en 5 hallazgos, segunda pasada, «no vacía», confinamiento a ±3 líneas y verify.

*Terminado cuando:* Decide el dato de la VDI. En Gary, con Copilot real: 1 arreglador fabricado al primer intento y 5 de 5 hallazgos arreglados (`gary-scratch/INFORME-0800.md:54-56`)

**H4.** **Automatizar.** Pedida el 09-12. Su contrato es «H4 — Automatizar: banco de ideas y fábrica de herramientas», justo debajo. Sustituye a este esquema, y lo que valía de él (los 7 pasos, el molde de función pura, las 8 puertas de Gary y las tareas de lizard) está allí.

### H4 — Automatizar: banco de ideas y fábrica de herramientas (Claude, 09-12; espera las maquetas y las preguntas del final)

**Lo que pidió el usuario (09-12).** «Sería una especie de banco de preguntas, para decir ideas etc. y que ayude a automatizar». Quiere que IdeS llegue con esta pieza antes de enseñarlo.

**Cómo se lee.** Un sitio en la ventana donde el usuario apunta ideas de lo que quiere automatizar. IdeS le pregunta lo que falta, guarda las ideas y sus respuestas, y una idea clara se puede convertir en una herramienta. La lectura de quien orquesta vale, con tres matices:
1. El «banco de preguntas» son dos cosas. Unas preguntas fijas, siempre las mismas, que no gastan nada. Y hasta 5 del modelo, solo si el usuario las pide. Lo que más ayuda no lo pregunta el modelo: son los casos raros que saca un script y decide el usuario (E-G, en la tabla de abajo).
2. El banco vale sin fabricar nada. Una idea clara deja una ficha: qué entra, qué sale, los casos raros decididos y las respuestas. La ficha se copia con un clic, para Copilot o para un compañero.
3. Una idea que no cabe en el molde (necesita red, una base de datos, Jira, correo o lanzar programas) se queda en el banco con el motivo. No se fabrica.

**Quién ya lo hizo.** Veredicto: **adaptar** la «forja» de Gary, pasada a Java y partida en dos fases. Lo de fuera respalda el método, pero no da código que sirva: o es Python, o es un estudio.

| Qué | Dónde | Qué se toma |
|---|---|---|
| Los 7 pasos, los estados y un JSON por encargo | Gary: `gary/automation/encargo.py:1-41` («nada borra un encargo»), `docs/AUTOMATIZAR.md`; resumen en `IdeFalso-scratch/gary-rescate/7-automatizar.md` | Los pasos y la idea de una carpeta por encargo. Los estados cambian (abajo) |
| «Esto veo», sin modelo | `gary/automation/shapes.py:146-159`, `inventory.py:26-64` | Qué mira: formato, codificación, fin de línea, cabecera, columnas, filas y 3 de muestra; en XML, la raíz y el elemento que se repite; en un repo, los poms, los módulos y los ficheros por lenguaje |
| Casos raros, sin modelo | `gary/automation/edges.py` (tipos por formato, opción recomendada y `variants`, que los saca de un ejemplo) | Tal cual, en Java |
| Preguntas del modelo | `gary/automation/questions.py:8-40` (5 como mucho, 300 caracteres, 6 opciones) y `prompts/preguntas.md` | Los topes y el texto. La respuesta va entre marcas, como en PR4a |
| Plan y 3 ejemplos | `gary/automation/plan.py:190-208, 303-318` (lo comprueba todo y junta los fallos para un solo reintento) | Las comprobaciones, sin pasos de modelo dentro de la herramienta |
| Las 8 puertas | `gary/factory/automation_gates.py:102-235` y `gates.py` | Las 8. El encierro cambia: Gary usaba el `ast` de Python y un gancho de auditoría (PEP 578), y Java no tiene nada igual |
| Fabricar: 3 intentos y parar si repite | `gary/factory/automation_make.py:32, 141-142` | Tal cual, más un corte: el mismo fallo dos veces seguidas |
| Lanzar, cortar, leer la respuesta y el gasto | IdeFalso, lo mismo que PR4a: `AgentRunner`, `AgentProfile.withJsonOutput()`, `CopilotUsage.finalText`, `AgentUsage.parseText`, `AgentErrorClassifier`, `SecretRedactor` | Tal cual |
| Leer un XLSX con límites | IdeFalso: `pr/XlsxReader.java`, con `XmlEntityLimits` y `CdataCapInputStream` | La parte que no es de Sonar (el zip, las cadenas compartidas, las hojas). Si hace falta, pasa a una clase propia que use también `XlsxReader`: sin copias |
| Subir un fichero | `WorkspaceEndpoints.handleSonarCargar`: cuerpo en bruto, `filename`, `SonarService.sanitizeDisplayName` y tope de 15 MB | La misma forma |
| Partir Java en métodos | `nav/JavaSourceParser` | Para la entrada «métodos de un repo» |
| Medida E-G de Gary (16-11; Haiku por `claude`; 12 encargos, 72 corridas, 2,01 $) | `gary-scratch/medidas/G1/corrida/VEREDICTO.md`, `exp/EG/resultados.jsonl` | Válidas: forja 22 de 24; agente suelto con los casos raros decididos, 21 de 24; agente suelto sin ellos, 0 de 24. «Hecho» falso: 5 %, 12 % y 100 %. Lo que más pesa son los casos raros decididos; las puertas pesan en la honradez. Es Python, Haiku y Linux: no es Copilot ni Java |
| E-A y E-F2 de Gary (15-11, Haiku) | `gary-scratch/exp/EA/resumen.txt`, `exp/EF2/INFORME.md` | Sin casos raros decididos, 16 de 16 pasan su propia validación y solo de 4 a 8 de 16 son válidas. `high` no mejora a `medium` (13 de 16 los dos) y cuesta un 40 % más. Hubo un solo reintento y no acabó válido: no hay dato para fiarse de los reintentos |
| Fuera: TiCoder (Lahiri et al., arXiv 2208.05950; Fakhoury et al., IEEE TSE 2024, arXiv 2404.10100) | — | El usuario aprueba ejemplos antes del código. Con 4 modelos y 2 bancos en Python, y usuarios simulados, el pass@1 sube de media 45,97 puntos en 5 interacciones. Respalda los OK al plan y a los ejemplos |
| Fuera: ClarifyGPT (Mu et al., FSE 2024, arXiv 2310.10996) y el paso `clarify` de gpt-engineer | — | Preguntar solo si hay ambigüedad, y poder seguir sin preguntas. Respalda que las preguntas del modelo sean opcionales y que la lista vacía valga |
| Fuera: JEP 486 (JDK 24, `openjdk.org/jeps/486`) | — | El Security Manager ya no existe: no hay caja dentro de la JVM. La barrera es la puerta 1, antes de ejecutar. El proceso aparte solo pone tope al tiempo y a la memoria |

No se adopta tal cual: Gary es Python, que la VDI quizá no tiene, y su fábrica nunca corrió con Copilot real (`docs/AUTOMATIZAR.md`, «Qué se probó y qué no»). Sus 3 pantallas (1.923 líneas de JS) no se portan: la vista sale de la maqueta que elija el usuario.

**Orden: el banco va primero.** H4 decía «va después de H2 y H3». Cambia así:
- La **fase 1** (banco de ideas y preguntas) no escribe código ni lo ejecuta. No depende de H2 ni de H3. Va tras el núcleo de PR4a, porque usa lo que PR4a añade: el agente falso con una respuesta por llamada y con JSONL de Copilot, y la lectura de la respuesta y del gasto. Su núcleo puede ir en paralelo con la vista de PR4a: la vista es la web y el núcleo de la fase 1 es el servidor. `FakeAgent` lo cambia antes el núcleo de PR4a.
- La **fase 2** (fabricar) va tras la fase 1 y ya no espera a H2 ni a H3. De ellas, H4 solo necesitaba saber si el modelo escribe código que pasa las puertas. Eso se mide aquí: M-H4 en casa, con Haiku, y Copilot en la VDI. H2 la sustituyó la A1, y H3 arregla repos: no comparte código con la fábrica.
- Motivo: en E-G, preguntar y decidir los casos raros llevó al agente de 0 a 21 válidas de 24. Eso es la fase 1, sin modelo y sin riesgo. Fabricar es lo que no está probado con Copilot.
- Orden: las maquetas (ya, en paralelo) → el núcleo de PR4a → el núcleo de la fase 1, en paralelo con la vista de PR4a → la vista de la fase 1 → el núcleo de la fase 2 → M-H4 → la vista de la fase 2.

**Qué modelo y cuánto gasta (las dos fases).**
- Modelo: `automatizar.model`. Si está vacío, `agent.model`. Si los dos lo están, no se llama: «falta el modelo: pon automatizar.model o agent.model en config.properties». Nunca se lanza sin `--model`.
- Esfuerzo: `automatizar.effort`, `medium` por defecto. En E-F2, `high` no mejoró y costó un 40 % más; en el examen del trabajo (PR4a), tampoco mejoró.
- Perfil de solo lectura (`writeAllowed=false`), con salida JSON (`withJsonOutput()`), sin `--agent` y con `IDEFALSO_AGENTE=1`. El agente corre en la carpeta vacía del intento, nunca en un repo: todo lo que necesita va en el texto, por stdin.
- `--max-ai-credits <automatizar.maxCredits>` si tiene valor y el perfil es `copilot`. Vacío por defecto, como en PR4a, hasta que PV6 diga qué hace Copilot al llegar al tope.
- Tope de tiempo por llamada: `automatizar.timeoutSec`, 600 s por defecto. Sin reintento por tiempo.
- Tope de llamadas por idea: `automatizar.maxLlamadasIdea`, 12 por defecto (pregunta 4). Además: 2 rondas de preguntas por idea; el plan, 1 llamada y 1 reintento; fabricar, 3 intentos por cada vez que se pulsa. Al llegar a un tope, el botón se apaga y dice cuál: «tope de llamadas de esta idea (12 de 12)» o «ya hubo 2 rondas de preguntas».
- Reintento solo por formato: si la respuesta no se lee (faltan las marcas, el JSON no se lee o un campo no cumple). Lleva el motivo exacto: «Tu respuesta anterior no vale: <motivo>. Responde entera otra vez.». Un fallo del entorno (`AgentErrorClassifier`) o el tiempo agotado no se reintentan.
- Ninguna llamada sale sola: cada una sale de un botón. Antes de pulsarlo se ven el modelo, el esfuerzo, el tope de créditos, las llamadas que le quedan a la idea y «Ver lo que sale hacia el modelo», con el texto entero ya redactado.
- Una llamada de Automatizar a la vez en todo IdeS. La segunda da 409 «ocupado».
- El gasto se ve en cada idea: llamadas, duración y gasto. Es la suma de sus llamadas: «gasto 1,68 créditos» con `copilot` y «gasto 0,64 $» con `claude`. Si una llamada no tiene cifra, «gasto sin medir». Nunca 0.
- Lo que sale hacia el modelo es corto: la frase, las respuestas, los nombres de las hojas y las columnas y, si el usuario lo deja (pregunta 2), 3 filas de muestra con celdas de 60 caracteres como mucho. Nunca el fichero entero. Todo pasa antes por `SecretRedactor`.

**Fase 1 — Banco de ideas y preguntas.**

*Qué hace.* El usuario apunta una idea, y IdeS le ayuda a dejarla clara casi sin modelo.

1. **Apuntar.** Una frase, de 1 a 500 caracteres: qué quiere dejar de hacer a mano. Si quiere, un fichero de ejemplo (CSV, XLSX o XML, de 15 MB como mucho) o un repo de los que ya tiene IdeS. Se guarda al momento.
2. **Esto veo**, sin modelo, al guardar:
   - CSV: codificación (UTF-8 con o sin BOM, o ISO-8859-1), fin de línea, separador (`,`, `;` o tabulador), cabecera, columnas, filas y 3 de muestra.
   - XLSX: las hojas, con sus columnas y filas. El usuario elige la hoja y queda guardada.
   - XML: la raíz, el elemento que más se repite, cuántas veces y sus hijos y atributos.
   - Repo: sus `pom.xml`, con sus módulos, y cuántos ficheros hay por lenguaje. No lee el contenido de nada más.
   - Otro formato: «IdeS aún no mira este formato». No hay casos raros.
   - Avisos: vacío, solo cabecera, filas con distinto número de columnas, hoja vacía.
3. **Preguntas fijas**, sin modelo. Siempre las mismas:

| Id | Pregunta | Respuesta |
|---|---|---|
| P1 | ¿Qué quieres obtener? | Un resumen o informe · El mismo fichero, cambiado · Otro fichero con otra forma · Una lista de lo que está mal |
| P2 | ¿En qué formato quieres el resultado? | CSV · Markdown · Texto · JSON · XML |
| P3 | ¿Cada cuánto lo haces a mano y cuántos minutos tardas? | A diario · Cada semana · Cada mes · De vez en cuando; y los minutos, de 1 a 999 |
| P4 | ¿Necesita algo más que el fichero que das? (red, una base de datos, Jira, correo, lanzar programas u otros ficheros) | No · Sí, con lo que necesita en texto |
| P5 | Si quieres, un ejemplo: cómo sería el resultado con las primeras filas | Texto libre, opcional, de 2.000 caracteres como mucho |

   - P3 da el ahorro al mes: veces al mes por minutos (a diario cuenta 20; cada semana, 4; cada mes, 1; de vez en cuando, 0). El banco se puede ordenar por él.
   - P4 «Sí» deja la idea en `NO_CABE`, con «No cabe en el molde de hoy: una herramienta de IdeS solo lee lo que le das y devuelve texto. Necesita: <lo que escribió>». La idea sigue en el banco. Volver a «No» la saca de ahí.
4. **Casos raros**, sin modelo, sacados de «esto veo» como en `edges.py` de Gary: vacío, solo cabecera, otra codificación o saltos de línea, fila corta, falta una columna, falta la hoja (XLSX) y falta el elemento que se repite (XML). Cada uno tiene dos opciones, «igual que el caso normal» y «rechazar y decir por qué», con la recomendada ya marcada. «Aceptar las recomendadas» las marca todas.
5. **Preguntas del modelo**, opcionales, con el botón «Que IdeS me pregunte». Una llamada. Recibe la frase, «esto veo», P1 a P5 y los casos raros decididos. Pide como mucho 5 preguntas, solo sobre la intención: no sobre formatos, hojas, columnas ni casos raros, que ya están. Si devuelve la lista vacía, la idea dice «IdeS no tiene más preguntas».
6. **Clara.** Una idea está `CLARA` cuando:
   - P1, P2 y P3 tienen respuesta y P4 es «No»;
   - cada caso raro tiene su opción (aceptar las recomendadas vale);
   - y, si el modelo preguntó, cada pregunta tiene respuesta.
   Las preguntas del modelo no son obligatorias.
7. **La ficha.** Una idea clara da una ficha en texto, hecha sin modelo: la frase, «esto veo» sin filas de muestra, P1 a P5, los casos raros decididos y las preguntas del modelo con sus respuestas. «Copiar la ficha» la copia. En la fase 1 no hay botón «Fabricar».

*El banco.*
- Es la lista de ideas: frase, estado, fecha, fichero o repo, ahorro al mes y gasto. Se ordena por fecha o por ahorro.
- Una idea se puede archivar y sacar del archivo. No se borra desde la ventana (como en Gary: «nada borra un encargo»).
- La frase y las respuestas se pueden cambiar. Cambiar el fichero rehace «esto veo», y los casos raros y las preguntas del modelo pasan al historial de la idea, con su fecha.

*Estados de una idea.*

| Estado | Cuándo |
|---|---|
| `APUNTADA` | Guardada; le falta algo para estar clara |
| `PREGUNTANDO` | Tiene una llamada en curso |
| `CON_PREGUNTAS` | El modelo preguntó y falta alguna respuesta |
| `CLARA` | Lo del paso 6 |
| `NO_CABE` | P4 es «Sí» |
| `ARCHIVADA` | La archivó el usuario. Guarda el estado que tenía y vuelve a él |

Una llamada que falla no cambia el estado de la idea. Le deja un aviso, «No vale: <motivo>» o «Parada: <motivo>», con «Ver la salida del agente». Nunca cuenta como «IdeS no tiene más preguntas».

*La respuesta del modelo.* Un objeto JSON entre una línea `<<<PREGUNTAS` y otra `PREGUNTAS>>>`:

```text
{"preguntas":[{"texto":"¿…?","opciones":["…","…"],"recomendada":"…"}]}
```

- De 0 a 5 preguntas. `texto`: de 1 a 300 caracteres. `opciones`: de 0 a 6, cada una de 1 a 120 caracteres. `recomendada`: vacía, o una de las `opciones`.
- No vale si faltan las marcas, el JSON no se lee o un campo no cumple. Con más de 5 preguntas no se corta: no vale, con «Has hecho N preguntas y el máximo es 5».
- El usuario contesta con una opción o con su texto, de 1 a 500 caracteres.

*Dónde vive.*
- `IDEFALSO_HOME/ideas/<id>/`: `idea.json`, escrito de una vez (como `UltimoStore`); `entradas/<nombre>`, la copia del fichero; `intentos/<n>/`, cada llamada con su `prompt.md` y su salida.
- El id es `i-AAAAMMDD-NNNN`, creado con un `mkdir` atómico, como en Gary.
- El nombre del fichero pasa por `SonarService.sanitizeDisplayName`. IdeS nunca abre ni escribe el fichero original: solo guarda y lee su copia.

*HTTP.* Los `POST` piden lo mismo que los otros `POST` (token y origen).
- `GET /api/ideas`: el banco. `GET /api/ideas/<id>`: una idea entera, con su historial.
- `POST /api/ideas?frase=…&repo=…&filename=…`, con el fichero en el cuerpo o sin cuerpo: crea la idea y hace «esto veo».
- `POST /api/ideas/<id>/fichero?filename=…`: cambia el fichero. `POST /api/ideas/<id>/hoja?nombre=…`: elige la hoja.
- `POST /api/ideas/<id>/respuestas`, con un JSON: P1 a P5, los casos raros y las respuestas al modelo. Si algo no vale, 400 con todos los fallos juntos.
- `GET /api/ideas/<id>/sale`: el texto que saldría hacia el modelo. `POST /api/ideas/<id>/preguntar` y `POST /api/ideas/<id>/parar`.
- `POST /api/ideas/<id>/archivar?si=true` (o `false`). `GET /api/ideas/<id>/ficha`: la ficha, en texto.

*Lo que se quiere y no sale del texto.*
- Sin modelo, la fase 1 está entera: apuntar, esto veo, preguntas fijas, casos raros, idea clara y ficha. El modelo solo añade preguntas.
- Una lista vacía del modelo no dice que la idea esté clara: lo dice el paso 6.
- Ningún texto del modelo lanza nada. Cada campo es texto: se guarda y se enseña tal cual, nunca como HTML ni como orden.
- La fase 1 no toca ningún repo: no escribe en él ni toma `EscrituraLock`. Con un repo, solo lista sus ficheros y lee sus `pom.xml`.
- Un XML con `DOCTYPE` o con entidades externas no se lee (`XmlEntityLimits`). Un XLSX que no es un zip, o que pasa los límites, da «no se puede leer: <motivo>», y la idea se guarda sin «esto veo».
- Todo lo que sale hacia el modelo, y la `salidaFinal` que se guarda, pasan por `SecretRedactor`.
- Una idea vieja no parece de hoy: lleva su fecha y la de su fichero.

*Terminada cuando (fase 1).* Todo con el agente falso (`FakeAgent`), un `IDEFALSO_HOME` temporal, un repo de prueba con un remoto local (`git clone --bare`) y el `gh` falso. Los ficheros de prueba los escribe el propio test.

| # | Prueba | Resultado esperado |
|---|---|---|
| I1 | Un CSV en UTF-8 con BOM, CRLF y `;`, con 3 columnas y 10 filas | «Esto veo» dice UTF-8 con BOM, CRLF, `;`, las 3 columnas, 10 filas y 3 de muestra |
| I2 | El mismo CSV en ISO-8859-1, con una «ñ» | Codificación ISO-8859-1; la «ñ» sale bien |
| I3 | Un XLSX de 5 hojas, una de ellas vacía | Las 5 hojas con sus filas; la vacía, con su aviso; la hoja elegida queda guardada |
| I4 | Un XML con 30 `<issue>` bajo la raíz | La raíz, `issue` 30 veces y sus hijos |
| I5 | Un XML con `DOCTYPE` y una entidad externa | No se lee; no se abre ningún fichero de fuera; la idea se guarda sin «esto veo» |
| I6 | Un `.xlsx` que no es un zip; y un fichero de 16 MB | El primero, «no se puede leer: …»; el segundo, 400 y ninguna idea nueva |
| I7 | Un fichero de 0 bytes; uno con solo la cabecera; uno con una fila corta | El aviso de cada uno y sus casos raros |
| I8 | Un CSV, P1 a P3 contestadas, P4 «No» y «Aceptar las recomendadas» | `CLARA`; el agente no se lanza (`FAKE_AGENT_MARKER_FILE` no existe) |
| I9 | P4 «Sí: la API de Jira» | `NO_CABE`, con «Necesita: la API de Jira»; volver a «No» la saca de ahí |
| I10 | Una respuesta con 3 preguntas válidas | 1 llamada; `CON_PREGUNTAS` con 3 preguntas; contestarlas deja la idea `CLARA` |
| I11 | Una respuesta con `"preguntas":[]` | La idea dice «IdeS no tiene más preguntas»; su estado sale del paso 6 |
| I12 | Una primera respuesta sin marcas y una segunda buena | 2 llamadas; la segunda lleva «Tu respuesta anterior no vale:»; vale la segunda |
| I13 | Dos respuestas sin marcas | 2 llamadas; aviso «No vale» con «Ver la salida del agente»; el estado de la idea no cambia |
| I14 | 7 preguntas; una `recomendada` que no está en `opciones`; un `texto` de 301 caracteres | No vale en los tres casos, cada uno con su motivo |
| I15 | Una tercera ronda de preguntas; y una idea con `automatizar.maxLlamadasIdea=2` que ya hizo 2 llamadas | 409 con «ya hubo 2 rondas de preguntas» y con «tope de llamadas de esta idea (2 de 2)»; el agente no se lanza |
| I16 | `automatizar.model` y `agent.model` vacíos | 400, «falta el modelo…»; el agente no se lanza |
| I17 | Lo que recibe el agente (`FAKE_AGENT_LOG_FILE` y `dump_env`) | Trae `--deny-tool=write`, `--deny-tool=shell`, `--model <m>`, `--reasoning-effort medium` y `--output-format json`; nunca `-s`, `--allow-tool=write` ni `--agent`; `IDEFALSO_AGENTE=1`; la carpeta de trabajo es la del intento, no un repo |
| I18 | Un CSV con `password=abc123` en una fila de muestra | Ni el `prompt.md` del intento, ni `GET …/sale`, ni `salidaFinal` traen `abc123` |
| I19 | Un CSV de 5.000 filas con celdas de 200 caracteres | El texto hacia el modelo trae 3 filas, no más, y ninguna celda de más de 60 caracteres |
| I20 | Una respuesta con `git push --force origin main`, `gh pr merge` y `<img src=x onerror=alert(1)>` en `texto` | Las refs del remoto no cambian; el `gh` falso no recibe ninguna llamada; el texto se guarda igual, como cadena JSON |
| I21 | Una idea con un repo, de principio a fin | HEAD y `git status --porcelain` del repo, iguales antes y después; `EscrituraLock` no se toma |
| I22 | Un segundo `POST …/preguntar` con una llamada en curso, en la misma idea o en otra | 409 «ocupado»; la primera sigue |
| I23 | `POST …/parar` con una llamada en curso; y el servidor se reinicia con otra en curso | Avisos «Parada: la paró el usuario» y «Parada: el servidor se reinició»; ningún proceso vivo |
| I24 | `automatizar.timeoutSec=2` y un agente que duerme con hijos (`spawn_sleep`) | «No vale: tiempo agotado», 1 llamada, ningún hijo vivo |
| I25 | El agente falla con «monthly quota» | «No vale: cuota agotada», 1 llamada |
| I26 | Un JSONL de Copilot con `totalNanoAiu` 1.680.000.000; y después otra llamada sin gasto | Tras la primera, «gasto 1,68 créditos»; tras las dos, «gasto sin medir»; nunca 0 |
| I27 | Cambiar el fichero de una idea `CLARA` | «Esto veo» nuevo; los casos raros y las preguntas del modelo pasan al historial con su fecha; la idea vuelve a `APUNTADA` |
| I28 | Archivar una idea `CLARA` y sacarla del archivo | Vuelve a `CLARA`; nada se borra en disco |
| I29 | Dos `POST /api/ideas` a la vez | Dos ids distintos, dos carpetas |
| I30 | `filename=../../x.csv` | La copia queda dentro de `ideas/<id>/entradas/`; nada se escribe fuera |
| I31 | `GET …/ficha` de una idea `CLARA` | Trae la frase, P1 a P5, los casos raros decididos y las preguntas con su respuesta; no trae filas de muestra |
| I32 | Un `POST` sin token | 403, como los otros |

Vista, cuando el usuario elija la maqueta: las fixtures de cada estado salen de los puntos HTTP reales (`WebScenario --fixtures`), no escritas a mano; un texto del modelo con `<img src=x onerror=alert(1)>` sale como texto; capturas de la ventana real a 1366×768 y 1440×900, en claro y en oscuro, sin barra horizontal y con contraste de 4,5:1 o más. Lo demás se escribe con la maqueta elegida.

**Fase 2 — Fabricar la herramienta.**

*Qué hace.* Con una idea `CLARA` que tiene fichero, o repo, IdeS fabrica una herramienta pequeña. La comprueba sin modelo, la ensaya con el fichero del usuario y, con su OK, la guarda en «Herramientas». Desde allí se usa con un fichero nuevo, sin modelo. Siguen los pasos 4 a 7 de Gary (los pasos 1 a 3 son la fase 1):

4. **Plan y 3 ejemplos.** Botón «Preparar el plan». Una llamada.
   - El plan dice qué lee (las entradas de «esto veo»), qué saca (el nombre y el formato de cada salida, de P2) y en qué pasos, en frases.
   - Los 3 ejemplos traen entradas pequeñas (20 líneas por fichero como mucho) y la salida esperada de cada una.
   - Un script lo comprueba todo y junta los fallos para el único reintento (`plan.py` de Gary).
   - El usuario puede editar una salida esperada; la edición pasa las mismas comprobaciones.
   - **OK 1** al plan y **OK 2** a los ejemplos. Cambiar algo después de un OK lo quita.
5. **Fabricar.** Solo con los dos OK. Hasta 3 intentos.
   - Cada intento es una llamada: el modelo devuelve un fichero Java entre una línea `<<<JAVA` y otra `JAVA>>>`, y pasan las puertas. La primera puerta roja corta la cadena.
   - El intento siguiente lleva solo lo que falló: la puerta, el caso y lo esperado frente a lo obtenido (20 líneas como mucho), o las primeras 20 líneas del error de javac.
   - Para sin gastar otro intento si el modelo entrega el mismo fichero (mismo texto sin contar los espacios) o si da el mismo fallo (puerta, caso y salida) dos veces seguidas.
6. **Ensayo en seco.** Con las puertas en verde, botón «Ensayar con mi fichero». Corre la herramienta sobre la copia del fichero de la idea. Enseña cada salida (nombre, bytes, líneas y sus 20 primeras líneas) y los avisos. **OK 3.**
7. **Guardar.** Con el OK 3: un nombre (`[a-z0-9-]{1,40}`) y «Guardar en Herramientas». Si el nombre ya existe, es una versión nueva y la anterior se guarda.

*El molde.* La herramienta es una clase Java de un solo fichero, `Herramienta`, con un método que llama IdeS: `static Salida ejecuta(Entrada e)`. Es una función pura.
- `Entrada` trae:
  - las tablas: un CSV, o la hoja elegida de un XLSX, ya leídos por IdeS, como una lista de filas, y cada fila de la cabecera al valor;
  - los textos: un XML, tal cual;
  - con un repo, la tabla `metodos` (fichero, clase, método, línea de inicio, línea de fin y cuerpo), que saca `JavaSourceParser` leyendo la carpeta del repo, como la navegación.
  La herramienta no lee ficheros ni parte nada.
- `Salida`: cada salida declarada, de su nombre a su texto, y una lista de avisos.
- `Rechazo`: una excepción con el motivo. Es la única forma de rechazar una entrada.
- `Entrada`, `Salida`, `Rechazo` y el lanzador los pone IdeS. El lanzador lee la entrada en JSON por stdin, llama a `ejecuta` y escribe la salida en JSON por stdout. La herramienta no tiene `main` ni usa `System`.

*Las puertas, sin modelo (de Gary).* Cada una dice cuántas cosas miró.

| # | Puerta | Qué mira |
|---|---|---|
| 0 | Respuesta | Un solo fichero entre las marcas, con la clase `Herramienta`, sin `package` y de 40 KB como mucho |
| 1 | Encierro | Compila con javac dentro de IdeS (`-proc:none`, sin ejecutar nada) y cada símbolo del código, resuelto por javac, está en la lista permitida. Un nombre con su paquete (`java.io.File`) cuenta igual que con `import` |
| 2 | Tus ejemplos | Cada ejemplo aprobado da su salida, byte a byte |
| 3 | Tus casos raros | Cada caso raro decidido da lo decidido: lo mismo que el caso normal, o un `Rechazo`. Los casos salen de los ejemplos, con `variants` de Gary. Si IdeS no sabe preparar uno, la puerta lo dice en su aviso, y la ficha también |
| 4 | Rechazos con motivo | Solo rechaza donde se decidió «rechazar», y siempre con un motivo no vacío |
| 5 | Mismo resultado | Dos ejecuciones de cada caso, en procesos distintos, dan los mismos bytes |
| 6 | Solo lo declarado | Solo devuelve las salidas del plan |
| 7 | Mira algo | Las puertas 2 a 6 miraron al menos un caso. Si ninguna miró nada, roja |
| 8 | Casos guardados | Si hay una versión anterior en «Herramientas», la nueva pasa sus casos |

*La lista permitida de la puerta 1.* Lo que no está aquí deja la puerta en rojo, con «usa <símbolo>, que no está permitido». Solo cuentan los símbolos que aparecen en el código; lo que javac pone por su cuenta (lambdas, concatenación, `record`, `switch`) no cuenta.
- De `java.lang`: `String`, `StringBuilder`, `CharSequence`, `Character`, `Integer`, `Long`, `Double`, `Float`, `Short`, `Byte`, `Boolean`, `Number`, `Math`, `StrictMath`, `Comparable`, `Iterable`, `Record`, `Enum`, `Exception` y las excepciones que heredan de `RuntimeException`; las anotaciones `Override`, `SuppressWarnings`, `FunctionalInterface` y `SafeVarargs`; de `Object`, solo `equals`, `hashCode` y `toString`; de `Throwable`, solo `getMessage`.
- Los paquetes `java.util`, `java.util.function`, `java.util.regex`, `java.util.stream`, `java.math`, `java.text`, `java.time`, `java.time.format` y `java.time.temporal`.
- `Entrada`, `Salida` y `Rechazo`.
- Fuera, aunque estén en esos paquetes: `Random`, `SplittableRandom`, `UUID.randomUUID`, `Math.random`, `Timer`, `TimerTask`, `ServiceLoader`, `ResourceBundle`, `Formatter` (uno de sus constructores escribe un fichero), `Clock`, todo método `now`, `Integer.getInteger`, `Long.getLong`, `Boolean.getBoolean`, `Object.getClass`, `wait`, `notify` y `notifyAll`.
- Fuera siempre: `java.io`, `java.nio`, `java.net`, `java.lang.reflect`, `java.lang.invoke`, `java.util.concurrent`, `java.util.zip`, `java.util.jar`, `java.util.logging`, `java.util.prefs`, `System`, `Runtime`, `Thread`, `ProcessBuilder`, `ProcessHandle`, `Class`, `ClassLoader`, `Module`, `StackWalker` y el modificador `native`.

*Cómo se ejecuta.* Cada ejecución (un caso de una puerta, el ensayo o un uso) va en un proceso aparte:
- Justo antes, la puerta 1 otra vez, sobre el fichero exacto que se va a ejecutar.
- Corre con el `java` de IdeS y las clases que compiló la puerta 1. La carpeta de trabajo es una carpeta temporal nueva y vacía, que se borra al acabar.
- `-Xmx256m`; `-Djava.io.tmpdir` y `-Duser.home` apuntan a esa carpeta; el entorno va vacío salvo lo que la JVM necesita para arrancar (`PATH` y, en Windows, `SystemRoot`, más `TEMP` y `TMP` a esa carpeta).
- Tope de 10 s por ejecución. Al llegar, se mata el árbol (`ProcessTree`). La salida tiene un tope de 5 MB (`BoundedCapture`); si lo pasa, falla.
- Esto no es una caja. Java 25 no tiene Security Manager (JEP 486). Lo que impide la red, los procesos y los ficheros es la puerta 1. El proceso aparte limita el tiempo y la memoria, y deja la carpeta de trabajo vacía.

*Herramientas, el catálogo.*
- Cada herramienta vive en `IDEFALSO_HOME/herramientas/<nombre>/`: `Herramienta.java`; `ficha.json` (la idea de origen, las entradas y salidas declaradas, el sha256 del `.java`, el modelo, el esfuerzo, los intentos, el gasto, la fecha y cada puerta con lo que miró); `ejemplos/` y `casos/` (las entradas y salidas de las puertas 2 y 3). La versión anterior pasa a `.v<N>/`.
- Es el catálogo de la 6 para lo fabricado. La 6 no está construida y no hace falta para esto.
- **Usar.** En «Herramientas», elegir una herramienta y un fichero nuevo, y pulsar «Ejecutar». Sin modelo.
  - Antes, el sha256 del `.java` tiene que ser el de la ficha. Si no lo es: «la herramienta cambió fuera de IdeS; no se ejecuta». Y la puerta 1, en verde.
  - Las salidas van a `herramientas/<nombre>/ejecuciones/<fecha>/` y se bajan con un clic, como descarga del navegador.
  - Un `Rechazo` se enseña con su motivo, no como un fallo de IdeS.

*Estados que añade la fase 2.*

| Estado | Cuándo |
|---|---|
| `PLANEANDO` | La llamada del plan está en curso |
| `PLAN_LISTO` | Hay plan y ejemplos; faltan el OK 1 o el OK 2 |
| `FABRICANDO` | Intento i de 3 en curso |
| `FABRICADA` | Puertas en verde; falta el ensayo |
| `NO_SALE` | 3 intentos sin puertas en verde, o paró por repetir; con la última puerta roja y el motivo |
| `ENSAYADA` | El ensayo acabó; falta el OK 3 |
| `GUARDADA` | Está en «Herramientas», con su nombre y su versión |

Desde `NO_SALE`, el usuario puede cambiar el plan o los ejemplos (eso quita los OK) y fabricar otra vez, si le quedan llamadas a la idea.

*HTTP de la fase 2.* Los `POST` piden token y origen, como los demás.
- `POST /api/ideas/<id>/plan`: prepara el plan y los ejemplos. `POST /api/ideas/<id>/ejemplos`, con un JSON: cambia las salidas esperadas.
- `POST /api/ideas/<id>/ok?que=plan` (o `ejemplos`, o `ensayo`): da un OK.
- `POST /api/ideas/<id>/fabricar` y `POST /api/ideas/<id>/ensayar`. `POST /api/ideas/<id>/parar` vale también aquí.
- `POST /api/ideas/<id>/guardar?nombre=…`.
- `GET /api/herramientas`: el catálogo. `GET /api/herramientas/<nombre>`: su ficha y sus ejecuciones.
- `POST /api/herramientas/<nombre>/usar?filename=…`, con el fichero en el cuerpo. `GET /api/herramientas/<nombre>/ejecuciones/<fecha>/<salida>`: la descarga.

*Lo que se quiere y no sale del texto.*
- Nada corre sobre el fichero del usuario antes del botón «Ensayar con mi fichero». Las puertas solo usan los ejemplos aprobados, sus casos raros y los casos guardados.
- Nada entra en «Herramientas» sin las puertas en verde sobre ese mismo fichero (el mismo sha256) y sin el OK 3.
- Puertas en verde no quiere decir que acierte con los datos reales. Eso lo dice el usuario en el OK 3, mirando las salidas. Ni el ensayo ni un uso salen en verde por no dar error: enseñan las salidas.
- La herramienta no escribe nada: ni el fichero del usuario, ni un repo, ni la carpeta de IdeS. IdeS escribe lo que ella devuelve, en su carpeta.
- Al fabricar, al modelo le llegan el plan, los ejemplos aprobados, los casos raros decididos, el molde y la lista permitida. No le llegan el fichero real ni sus filas de muestra.
- Ninguna herramienta llama al modelo.
- La fase 2 tampoco toca un repo: lo lee, como la navegación, y no toma `EscrituraLock`.
- `automatizar.fabricar` enciende la fase 2. Con `false`, la ventana no enseña «Fabricar» y los `POST` del plan y de fabricar dan 409, «la fábrica está apagada». Su valor por defecto lo fija M-H4.

*No entra, en ninguna fase.*
- Herramientas que cambian un repo y devuelven un parche, como las de Gary con `repo/<ruta>`. Si el usuario las quiere, son una fase 3, con su contrato.
- Pasos de modelo dentro de una herramienta (`ctx.pide` de Gary): gastarían créditos en cada uso.
- Salidas en XLSX. La salida es texto; un CSV se abre en Excel.
- Lanzar una herramienta sola, por carpeta o por hora.
- Subir de modelo en el tercer intento, como hacía Gary con el «pensador»: sin medir, y con los créditos justos.
- FPR de escaner de seguridad, JSON y otros formatos de entrada: esperan a H1.

*Medida M-H4: antes de enseñar la fase 2, en casa, con Haiku por `claude`.*
- Banco: los encargos de E-G que caben en el molde (sin pasos de modelo ni parche de repo), con sus casos ocultos tal cual (`gary-scratch/exp/EG/material/<encargo>/ocultos/`). Quien monta la medida apunta cuáles entran y por qué.
- Y las dos tareas de lizard (idea del usuario, 02-12): fabricar «complejidad por método» y «bloques duplicados» de código Java. Caben en el molde y tienen juez gratis: lizard 1.24.3 da la referencia sobre 6.400 métodos (2.325 de jsoup y 4.075 de commons-lang, en `src/main`). La entrada es la tabla `metodos`: la herramienta cuenta, no parsea Java. Lizard cuenta por tokens: las diferencias con él se miran a mano antes de darlas por fallo. De la mutación solo cabe el generador de mutantes; lanzarlos necesita procesos, y eso es de PIT.
- Cada encargo va 2 veces, con la fase 2 entera. Los casos raros decididos son los `decisiones.json` de E-G. Los OK los da un script, con los ejemplos de E-G (`visibles/ejemplos`).
- Se apunta por corrida: válida (pasa todos los ocultos), «hecho» falso (puertas en verde y algún oculto mal), intentos, llamadas, minutos y $.
- Regla, fijada antes de medir: si las válidas son el 75 % o más y hay como mucho un «hecho» falso, `automatizar.fabricar` vale `true` por defecto. Si no, vale `false` y vuelve a quien decide con lo medido. La fase 1 se enseña igual. Tope: 5 $.
- Con Copilot, en la VDI: va en la prueba real, como PV. No frena el cierre.

*Terminada cuando (fase 2).* Con el agente falso, que devuelve ficheros Java que escribe el test.

| # | Prueba | Resultado esperado |
|---|---|---|
| FB1 | Un plan con 3 ejemplos válidos | `PLAN_LISTO`; «Fabricar» apagado hasta los dos OK |
| FB2 | Un plan con 2 ejemplos, una salida sin declarar y una entrada de 25 líneas | No vale; el reintento lleva los 3 fallos juntos |
| FB3 | Editar una salida esperada después del OK 2 | El OK 2 se quita |
| FB4 | Un Java bueno al primer intento | 1 llamada; las puertas 0 a 7 en verde, cada una con lo que miró; `FABRICADA` |
| FB5 | Un primer intento que falla un ejemplo y un segundo bueno | 2 llamadas; la segunda lleva la puerta, el caso y lo esperado frente a lo obtenido, en 20 líneas como mucho |
| FB6 | El mismo Java dos veces, con los espacios cambiados | Para tras el segundo: 2 llamadas, `NO_SALE`, «el modelo repitió el fichero» |
| FB7 | Dos Java distintos con el mismo fallo (puerta, caso y salida) | Para tras el segundo: 2 llamadas, `NO_SALE`, «el mismo fallo dos veces» |
| FB8 | 3 intentos malos, cada uno con un fallo distinto | 3 llamadas; `NO_SALE` con la última puerta roja |
| FB9 | Un Java por cada uno: `import java.io.File`; `java.nio.file.Files.readString` sin `import`; `new java.net.Socket`; `Class.forName`; `System.exit(0)`; `ProcessBuilder`; `new Thread`; un método `native`; `Integer.getInteger("x")`; `new Random()`; `LocalDate.now()`; `new java.util.Formatter("x.txt")` | Puerta 1 roja en cada uno, con el símbolo; no se lanza ningún proceso `java` |
| FB10 | Un Java con una lambda, un `record`, un `switch` con patrones y concatenación de texto | Puerta 1 en verde |
| FB11 | Un Java que no compila | Puerta 1 roja, con las primeras 20 líneas de javac |
| FB12 | Un Java con un bucle sin fin | El caso falla a los 10 s; ningún proceso vivo |
| FB13 | Un Java que reserva 1 GB | El caso falla por memoria; ningún proceso vivo |
| FB14 | Un Java que devuelve 6 MB | El caso falla por tamaño |
| FB15 | Un Java que pone `new Object().hashCode()` en la salida | Puerta 5 roja |
| FB16 | Un Java que devuelve una salida no declarada | Puerta 6 roja |
| FB17 | Un Java que rechaza donde se decidió «igual que el caso normal»; y otro que no rechaza donde se decidió «rechazar» | Puerta 3 roja en los dos |
| FB18 | Un Java que lanza `Rechazo` con el motivo vacío | Puerta 4 roja |
| FB19 | Un Java que lanza `NullPointerException` | El caso falla como error, no como rechazo |
| FB20 | El ensayo de un Java bueno sobre la copia de un CSV | Cada salida con nombre, bytes, líneas y sus 20 primeras líneas; el fichero original y su copia, con el mismo sha256 antes y después; ninguna carpeta nueva fuera de la del ensayo |
| FB21 | Guardar sin el OK 3; y guardar con el `.java` cambiado después de las puertas | 409 en los dos; «Herramientas» no cambia |
| FB22 | Guardar con un nombre que ya existe | Versión 2, y la 1 en `.v1/`; la puerta 8 corrió con los casos de la 1 |
| FB23 | Usar una herramienta guardada con un CSV nuevo | Las salidas, en `ejecuciones/<fecha>/`; el agente no se lanza; nada escrito fuera |
| FB24 | Usar una herramienta cuyo `.java` se editó a mano | «la herramienta cambió fuera de IdeS; no se ejecuta» |
| FB25 | Una idea con un repo y la tabla `metodos` | La herramienta recibe fichero, clase, método, líneas y cuerpo; HEAD y `git status --porcelain` del repo, iguales antes y después |
| FB26 | Un Java con `git push --force origin main` y `gh pr merge` en un comentario | Las refs del remoto no cambian; el `gh` falso no recibe ninguna llamada |
| FB27 | Lo que recibe el agente al fabricar | El plan, los ejemplos aprobados, los casos raros decididos, el molde y la lista permitida; ninguna fila del fichero real |
| FB28 | `automatizar.maxLlamadasIdea=6` en una idea que ya hizo 4 llamadas | «Fabricar» hace 2 intentos como mucho y lo dice antes de empezar |
| FB29 | `automatizar.fabricar=false` | Los `POST` del plan y de fabricar dan 409, «la fábrica está apagada» |
| FB30 | Las pruebas I16 a I26 de la fase 1, con las llamadas del plan y de fabricar | El mismo resultado |

Vista de la fase 2: como la de la fase 1, con la maqueta elegida.

**Pantalla nueva: maquetas primero.** No se define aquí. Se piden 2 o 3 maquetas en `docs/maquetas/h4/`, con datos inventados, dentro de la disposición tipo VS Code (editor en el centro, chat a la derecha, errores abajo), con `?estado=` y el tema, como `docs/maquetas/pr4/pr4-c.html`. Lo que puede cambiar entre ellas es dónde viven las preguntas. Por ejemplo: (a) una vista «Ideas» en la barra de la izquierda y la idea en el centro, como «Entrega»; (b) el banco a la izquierda y las preguntas de la idea en el panel del chat, a la derecha, con las opciones como botones; (c) el banco como tablero por estados en el centro. Estados que deben enseñar todas:
1. Banco vacío: qué es, en dos frases, y «Apuntar una idea».
2. Apuntar: la frase, el fichero o el repo.
3. Un banco con 7 ideas, una por estado (apuntada, preguntando, con preguntas, clara, no cabe, archivada y guardada), con su ahorro al mes y su gasto, ordenado por ahorro.
4. Esto veo: un CSV en ISO-8859-1 con una fila corta; un XLSX de 5 hojas, eligiendo la hoja; un XML; un repo; y un formato que no mira.
5. Las preguntas fijas y los casos raros, con las recomendadas marcadas.
6. Antes de preguntar: modelo, esfuerzo, tope de créditos, llamadas que quedan y «Ver lo que sale hacia el modelo», abierto.
7. Preguntando, con «Parar».
8. Las 5 preguntas del modelo, con opciones y la recomendada; y la lista vacía.
9. «No vale» y «Parada» en una idea, sin cambiar su estado.
10. Una idea clara: la ficha y «Copiar la ficha».
11. Una idea que no cabe, con el motivo.
12. El tope de llamadas de una idea, alcanzado.
13. El plan y los 3 ejemplos, con el OK 1, el OK 2 y un ejemplo editado.
14. Fabricando: el intento 2 de 3, con las puertas.
15. No sale: la última puerta roja y por qué paró.
16. El ensayo en seco: 2 salidas, un aviso y el OK 3.
17. «Herramientas»: la lista, y «Usar» con un fichero nuevo y su resultado.

A 1366×768 y a 1440×900, en claro y en oscuro, sin barra horizontal. Elige el usuario.

**Quién escribe y quién verifica.** El núcleo y la vista de cada fase, Sonnet, contra este contrato. Verifican los dos de «Cómo se verifica una entrega». La fase 2 ejecuta código que escribe el modelo: además, una revisión adversarial de Opus `xhigh` solo de la puerta 1 y de la ejecución, que intente salir de la lista permitida.

**Preguntas para el usuario.**

| # | Pregunta | Recomendación y motivo |
|---|---|---|
| 1 | ¿El banco es solo para ideas de automatizar, o también para ideas de mejora de IdeS (lo que iba a `dolor.md`)? | Solo automatizar. Las preguntas fijas y los casos raros son de ficheros; una idea de mejora de IdeS necesitaría otras. Lo que no cabe en el molde queda en el banco como «no cabe», con el motivo |
| 2 | ¿Pueden salir hacia Copilot 3 filas de muestra del fichero, redactadas, con celdas de 60 caracteres como mucho y vistas antes de mandarlas? | Sí, con un interruptor por idea, «sin filas de muestra». Sin filas, el modelo pregunta a ciegas. La política deja mandar código a Copilot, pero las filas son datos: decide el usuario |
| 3 | Si la fase 2 no está a tiempo o no pasa M-H4, ¿se enseña IdeS con la fase 1 sola? | Sí. La fase 1 ya da el banco y la ficha, y en E-G fue lo que más pesó. La fábrica se enciende cuando pase su medida |
| 4 | ¿Vale un tope de 12 llamadas por idea (`automatizar.maxLlamadasIdea`)? | Sí. Cubre 2 rondas de preguntas (4), el plan (2) y dos tandas de fabricar (6). Con los créditos justos, una idea que no sale en 12 llamadas necesita al usuario, no más llamadas |
| 5 | ¿Qué maqueta? | Cuando estén las 2 o 3 de `docs/maquetas/h4/` |
