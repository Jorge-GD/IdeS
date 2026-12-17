# Cockpit: IDE ligero para Java en VDI (Plan Revisado v2)

> **Propósito:** Sustituir el binomio pesado `VS Code (Electron) + Java LSP (jdtls)` en VDIs corporativas con recursos limitados por un panel web ligero en el navegador ya abierto, respaldado por un motor local en **JDK 25 LTS** sin dependencias externas, un gestor de tareas con semáforo de JVMs y recetas declarativas sobre `copilot -p`.

---

## 1. Presupuesto de recursos revisado (con JDK 25 LTS)

Si una funcionalidad rompe cualquiera de estos límites, no entra en el proyecto:

| Recurso | Límite objetivo | Cómo se garantiza técnicamente |
|---|---|---|
| **RAM del servidor** | **≤ 120 MB RSS** | `-Xmx96m` (máx. `-Xmx128m`), `-XX:+UseCompactObjectHeaders` (**JEP 519**, ~20% menos memoria en nodos AST y grafo), `-XX:+UseSerialGC` |
| **Arranque en frío** | **< 0.5 s** | AOT Cache de JDK 25 (**JEPs 483 / 514 / 515**: `-XX:AOTCacheOutput`) + índice persistido en disco con carga incremental por `mtime` |
| **RAM de la pestaña** | **≤ 80 MB** | JS vanilla sin frameworks, DOM virtualizado (máx. ~200 líneas/nodos pintados simultáneamente aunque el archivo tenga 20.000) |
| **Procesos en reposo** | **1** (el motor Cockpit) | Todo lo demás (`mvn`, `git`, `copilot -p`, `jtest`) nace bajo demanda en `JobRunner` y muere al terminar |
| **Dependencias externas** | **0** | JDK estándar + HTML/CSS/JS puro. Cero `npm`, cero Maven para el servidor, cero CDNs (salvo `pretext.js` opcional vendoreado ~15 KB) |
| **Abrir archivo de código** | **< 50 ms** | Lectura directa por `java.nio` + renderizado solo de la ventana visible |
| **Abrir log de 500 MB** | **< 1 s** | Índice de offsets de salto de línea (`long[]`) en el servidor; solo viajan por HTTP los rangos visibles |

---

## 2. Arquitectura General y Estrategia Multi-JDK (8, 11, 21, 25)

La VDI dispone de **JDK 8, 11, 21 y 25**. En lugar de atar el proyecto a la versión más antigua (JDK 8), la arquitectura separa estrictamente el **Motor del Cockpit** de los **Toolchains de compilación/ejecución de cada proyecto**.

```mermaid
flowchart LR
  subgraph Navegador["Pestaña del navegador (HTML + ES Modules puro)"]
    UI["Pestañas multi-proyecto + Paleta Ctrl+K"]
    ED["Visor virtual / textarea seguro"]
    DF["Visor de diff (Working / PR / Agente)"]
    LG["Visor de logs por rangos + Word-Wrap"]
    AT["Atlas: grafo SVG (1-2 saltos) + fichas"]
    JB["Bandeja de tareas, respuestas IA y semáforo"]
  end

  subgraph Motor["Motor Cockpit — JDK 25 LTS (127.0.0.1:ephemeral, token 256-bit)"]
    SEC["Filtro seguridad: Host / Origin / Sec-Fetch-Site / Token / CSP"]
    FS["FileBridge: Path.toRealPath, mtime, CRLF/LF, UTF-8/CP1252"]
    IX["JavaIndex: com.sun.source.tree (-source por proyecto)"]
    BC["ClassFileGraph: java.lang.classfile (JEP 484)"]
    JR["JobRunner: Virtual Threads (JEP 491) + Semáforo JVM (1 a la vez)"]
    RC["Recipes & DLP: lista cerrada JSON + ai-redact + snapshot Git"]
  end

  subgraph Toolchains["Procesos hijos (JAVA_HOME aislado por proyecto)"]
    J8["JDK 8 / 11 / 21 / 25 → mvn / jtest / jstack"]
    GIT["git.exe"]
    AI["copilot -p (Consulta solo lectura | Agente acotado)"]
    PS["pwsh -NoProfile (solo integración Windows puntual)"]
  end

  Navegador <--> SEC
  SEC --> FS & IX & BC & JR & RC
  RC --> JR
  JR --> J8 & GIT & AI & PS
```

### 2.1 Por qué el Motor corre en JDK 25 LTS (con fallback a JDK 21)
1. **`java.lang.classfile` (JEP 484, estándar en JDK 24/25):** Sustituye el parser manual de bytecode de ~250 líneas por la API oficial del JDK (~40 líneas limpias). Lee archivos `.class` compilados bajo JDK 8, 11, 21 o 25 sin necesitar librerías externas como ASM.
2. **Compact Object Headers (JEP 519, productivo en JDK 25):** Reduce las cabeceras de objeto de 96–128 bits a 64 bits (`-XX:+UseCompactObjectHeaders`), bajando ~20% la huella de RAM de miles de nodos de AST, símbolos y aristas del grafo.
3. **AOT Cache (JEPs 483, 514, 515):** Permite generar una caché pre-enlazada de clases y perfiles en un solo comando (`-XX:AOTCacheOutput`), recortando el arranque del servidor por debajo de medio segundo.
4. **Virtual Threads sin pinning (JEP 444 + JEP 491):** En JDK 25 los bloques `synchronized` no pinnean el carrier thread; `JobRunner`, la lectura SSE y las consultas concurrentes escalan con un único pool ligero.
5. **Ejecución multi-archivo sin build tool (JEP 458):** En desarrollo podemos arrancar `java server/Main.java` directamente (o compilar con `javac -d out` para aprovechar la AOT Cache).

### 2.2 Aislamiento de Toolchains por proyecto
- Cada proyecto en `projects.json` declara su versión objetivo (`"jdk": "8" | "11" | "21" | "25"`), o el motor la autodetecta leyendo `<maven.compiler.source>` / `<java.version>` en el `pom.xml`.
- Un archivo local `cockpit.json` mapea cada versión al directorio instalado en la VDI (`jdkMap: { "8": "C:\\Java\\jdk8", ... }`).
- **`JobRunner` nunca muta variables de entorno globales:** al lanzar `mvn`, `jtest` o `jstack`, modifica únicamente el `Map<String, String>` del `ProcessBuilder` hijo inyectando `JAVA_HOME` y anteponiendo `%JAVA_HOME%\bin` al `PATH`.
- **Trampa mitigada al parsear código antiguo:** Al analizar fuentes de proyectos JDK 8/11 usando `com.sun.source.tree` dentro del motor JDK 25, se pasa explícitamente `-source <jdkProyecto>` a `JavacTask` para evitar falsos errores sintácticos con identificadores históricos (`var`, `yield`, `record`, `_`).

---

## 3. Análisis Crítico: ¿Evitar `http://127.0.0.1:puerto` o Blindarlo?

Se evaluaron las **4 vías arquitectónicas posibles** para evitar o justificar un socket HTTP local en la VDI corporativa:

| Vía | Cómo funciona | ¿Evita puerto? | Qué consigue | Por qué se descarta o se elige |
|---|---|---|---|---|
| **A. Navegador puro (`file://` + File System Access API)** | HTML abierto en disco usando `showDirectoryPicker()` | Sí | Cero procesos Java, cero puertos | **DESCARTADA.** El sandbox del navegador impide físicamente lanzar subprocesos (`mvn`, `git`, `copilot -p`, `jstack`). Además, exige HTTPS o `localhost` (no funciona en `file://`) y pide confirmaciones repetitivas de permisos |
| **B. Extensión de navegador + Native Messaging (`stdin/stdout`)** | Extensión Edge/Chrome comunicándose por pipes con `java.exe` | Sí | Comunicación bidireccional sin TCP | **DESCARTADA.** Las políticas GPO corporativas suelen bloquear extensiones sin firma/Developer Mode y la escritura en registro `HKCU\...\NativeMessagingHosts`; además impone límite de 1 MB por mensaje (inviable para rangos de logs/índices grandes) |
| **C1. App Desktop con Edge WebView2 (`FFM` / `.exe`)** | Ventana nativa hospedando WebView2 con `PostMessage` | Sí | UI web sin TCP usando el motor Edge de la máquina | **DESCARTADA como vía principal.** Requiere compilar un `.exe` wrapper sin firma digital (alerta inmediata de EDR) o mantener bindings COM complejos por FFM en Windows |
| **C2. App Desktop Java Swing / JavaFX puro sobre JDK 25** | Ventana nativa ejecutada con el `java.exe` ya aprobado | Sí | Cero puertos, cero EDR, cero navegador | **RESERVADA COMO PLAN B.** Viable técnicamente, pero multiplica ×4–×5 el coste de desarrollo para lograr diff virtualizado, logs de 500 MB con ajuste de línea, grafo SVG interactivo, Markdown y escalado HiDPI en RDP |
| **D. `127.0.0.1` en puerto efímero + Blindaje de 8 capas** | Servidor JDK 25 (`com.sun.net.httpserver`) + pestaña en navegador abierto | No (TCP loopback) | Reutiliza navegador y `java.exe` corporativos; 0 instalaciones, 0 binarios sin firmar, máximo rendimiento | **ELEGIDA.** Es la única vía que permite lanzar `mvn`/`git`/`copilot -p` y leer `java.lang.classfile` sin instalar software ni disparar alertas de `.exe` sin firmar |

### 3.1 Blindaje de Seguridad de 8 Capas (incluyendo VDI multi-sesión)
Si se abre un socket en `127.0.0.1`, debe ser inexpugnable frente a otras pestañas web, CSRF, DNS rebinding y otros usuarios en VDIs compartidas (RDS/Citrix):

1. **Loopback estricto + Puerto Efímero (`0`):** El servidor enlaza únicamente `InetAddress.getByAddress(new byte[]{127,0,0,1})` con puerto `0` (asignado dinámicamente por el SO). Evita colisiones entre sesiones en VDIs multi-usuario y bloquea el escaneo de puertos fijos conocidos.
2. **Token Criptográfico Efímero de 256 bits (`SecureRandom`):** Generado en cada arranque. Se entrega al navegador en el **fragmento URL (`#token=...`)** —que nunca viaja en cabeceras `Referer` ni logs HTTP—, se guarda en `sessionStorage` y la URL se limpia con `history.replaceState`. Toda petición API y SSE exige la cabecera personalizada `X-Cockpit-Token` (los formularios HTML y peticiones simples cross-origin no pueden enviar cabeceras personalizadas sin preflight CORS). Si hubiera un archivo de estado con el puerto/token para reconexión, se protege con ACL exclusiva del usuario propietario (`DosFileAttributeView` / `AclFileAttributeView`).
3. **Validación estricta de `Host`, `Origin` y `Sec-Fetch-Site`:** Se rechaza con `403 Forbidden` cualquier petición cuyo `Host` no sea exactamente `127.0.0.1:<puerto>` (anula **DNS rebinding**), o cuyo `Origin` / `Sec-Fetch-Site` indique origen externo (`cross-site`), sin cabeceras `Access-Control-Allow-Origin` permisivas.
4. **CSP Estricta en todas las respuestas HTML:** `Content-Security-Policy: default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; connect-src 'self'; object-src 'none'; frame-ancestors 'none'; base-uri 'none'`.
5. **Lista cerrada de Recetas (Cero Shell Libre):** El navegador nunca envía comandos de consola ni rutas arbitrarias de ejecutables; envía únicamente un `recipeId` predefinido en disco + parámetros tipados y validados. La carpeta `recipes/` es de **solo lectura desde la API HTTP**. `JobRunner` invoca `new ProcessBuilder(List<String>)` directamente, **sin `cmd.exe /c`**, erradicando la inyección de comandos.
6. **Confinamiento de rutas (`Path.toRealPath()`):** Toda operación de fichero resuelve el path real en disco y verifica `realPath.startsWith(allowedRootRealPath)` contra las raíces declaradas en `projects.json`, bloqueando traversal (`../`), symlinks y NTFS junctions.
7. **Auto-cierre por inactividad + apagado limpio:** `idleTimeout` configurable (p. ej. 4 horas sin actividad o botón explícito "Apagar Motor") para no dejar puertos abiertos olvidados.
8. **Middleware DLP (`ai-redact`) obligatorio:** Ningún prompt sale hacia `copilot -p` sin pasar antes por el filtro de secretos en el servidor.

### 3.2 Plan B Desacoplado (si InfoSec vetara cualquier puerto loopback)
Todos los paquetes de negocio (`JavaIndex`, `ClassFileGraph`, `LogIndexer`, `GitBridge`, `JobRunner`, `Recipes`, `SecretRedactor`) se diseñan **100% agnósticos a HTTP**. Solo una fina capa adaptadora (`HttpTransport`) expone JSON/SSE. Si una auditoría prohibiera abrir sockets `127.0.0.1`, se sustituye esa capa por una UI en **Java Swing** o **TUI** manteniendo intacto el 90% del motor.

---

## 4. Estrategia de Scripting: PowerShell vs. Bash (`.sh`) vs. Híbrida "Java-First"

| Criterio en VDI Windows | PowerShell puro (`pwsh` / `5.1`) | Bash / Git for Windows (`.sh`) | **Híbrida "Java-First" (ELEGIDA)** |
|---|---|---|---|
| **Arranque y RAM por llamada** | 250–600 ms y 40–70 MB por proceso `pwsh.exe` | Emulación `fork()` de MSYS2 muy lenta bajo antivirus/EDR Windows | **0 ms extra en el 85% de tareas:** corre dentro del motor JDK 25 ya vivo |
| **Fricción corporativa / EDR** | Alta si se abusa: Event ID 4104 (Script Block Logging), AMSI, riesgo de Constrained Language Mode | Baja-Media, pero genera decenas de subprocesos `sh.exe`/`grep.exe`/`sed.exe` auditados | **Mínima:** un único `java.exe` firmado por Oracle/Adoptium/Microsoft haciendo I/O nativa |
| **Rutas y codificación Windows** | PS 5.1 usa UTF-16/CP1252 con `>` por defecto; PS 7 es UTF-8 | Traducción frágil `C:\...` vs `/c/...` al invocar `mvn.cmd` o `copilot` | **Exacta:** `java.nio.file.Path` nativo y control explícito de UTF-8/CP1252 |
| **Capacidades nativas** | Muy buenas en WMI/procesos Windows (`Get-CimInstance`) | Pobres para procesos/puertos Windows | **`ProcessHandle` + `OperatingSystemMXBean` + `HttpClient` + `ClassFile`** cubren casi todo |

**Veredicto:**
- **85% Java nativo dentro del motor:** lectura/escritura, búsquedas de texto/AST, bytecode, índice de logs, cliente HTTP (`.http`), métricas VDI, listado/matado de procesos zombis (`ProcessHandle.allProcesses()`), diffs y filtro DLP.
- **10% invocación directa de binarios:** `ProcessBuilder` lanzando `mvn.cmd`, `git.exe`, `copilot`, `jstack.exe` sin shell intermedia.
- **5% PowerShell 7 (`pwsh -NoProfile -NonInteractive -File`):** únicamente cuando se requiera API específica de Windows (p. ej. resolver puertos ocupados vía `Get-NetTCPConnection` si no basta `netstat`, prioridad de procesos, o envolver scripts PowerShell que el usuario ya tenga y no merezca la pena reescribir). Se descarta `.sh` en producción en la VDI.

---

## 5. Mejoras Críticas Detectadas en el Reanálisis

1. **Principio de Mínimo Privilegio, Modelo y Esfuerzo para `copilot -p`:**
   Que la empresa permita todos los flags en `-p` no significa dárselos en todas las recetas. El registro de recetas impone dos perfiles duros:
   - **Recetas `Consulta`:** se lanzan deshabilitando explícitamente herramientas de escritura/shell (solo lectura o prompt con contexto ya empaquetado), garantizando `0` efectos colaterales.
   - **Recetas `Agente`:** escritura acotada a la raíz del proyecto activo, timeout estricto (p. ej. 120 s), presupuesto máximo de entrada y revisión obligatoria de diff.
   - **Selector de Modelo (`--model`) y Esfuerzo (`--reasoning-effort`):** `cockpit.json` declara la lista blanca `copilot.allowedModels` (los modelos habilitados por la empresa, indicando cuáles soportan esfuerzo de razonamiento), `defaultModel` y `defaultEffort` (`low` | `medium` | `high` | `xhigh` | `max`). Cada receta puede definir un perfil por defecto (p. ej. `low` en `gcommit`, `high` en `fix-loop`) que el usuario puede sobreescribir en caliente desde la barra de IA; si el modelo elegido no es razonador, `RecipeEngine` omite `--reasoning-effort` automáticamente.
   - **Conversación multi-turno con `copilot -s -p` + Archivo de Memoria (`.cockpit/chat/<hilo>.md`):** Sin PTY ni terminal residente, cada turno invoca `copilot -s --model <M> [--reasoning-effort=<E>] -p "..."` adjuntando `@.cockpit/chat/<hilo>.md` (previamente filtrado por `SecretRedactor`). El fichero Markdown separa `## Resumen y decisiones fijadas` de `## Turnos recientes` (ventana deslizante configurable, p. ej. 6 turnos), es editable por el usuario, incluye acción **Compactar memoria** para controlar tokens, permite cambiar de modelo/esfuerzo entre turnos y guarda opcionalmente el `sessionId` por si se desea `--resume`.
2. **Corrección del bug de `git stash create` con archivos nuevos (*untracked*):**
   `git stash create` solo captura archivos rastreados (*tracked*). Si un agente crea una clase de test nueva (`OrderServiceTest.java`) y el usuario pulsa *Descartar*, `git checkout` no la borraría. **Solución:** antes de lanzar una receta Agente, el servidor guarda `stashHash = git stash create` **y** la lista `preUntracked = git ls-files --others --exclude-standard`. Al *Descartar*, restaura los archivos rastreados y muestra/elimina los archivos nuevos creados durante la sesión del agente.
3. **Evitar la trampa de `WatchService` en Windows sobre `target/`:**
   En Windows, `WatchService` sobre un árbol de directorios mantiene *handles* abiertos del SO que bloquean `mvn clean` (`AccessDeniedException` al borrar `target/`). **Solución:** nunca registrar `WatchService` en `target/` ni de forma masiva; el reindexado incremental de `src/` se dispara por `mtime` al guardar, al finalizar una tarea `JobRunner` o cuando la pestaña recupera el foco (`visibilitychange`), y el grafo de `.class` se refresca tras compilaciones.
4. **Control de *Backpressure* en `JobRunner` (evitar OOM con `-Xmx128m`):**
   Si un test entra en bucle infinito imprimiendo logs, guardar toda la salida en memoria tumbaría el servidor. **Solución:** la salida se escribe en streaming directo al fichero `.cockpit/jobs/<id>.log`, mientras en RAM solo permanece un *ring-buffer* acotado (p. ej. últimas 2.000 líneas) para los clientes SSE recién conectados.
5. **Preservación de fin de línea (CRLF/LF) y codificación (UTF-8 / CP1252):**
   En proyectos Java corporativos antiguos (especialmente JDK 8) conviven ficheros en `windows-1252` y `UTF-8`, con `CRLF` o `LF`. Al abrir un archivo se detecta su codificación y estilo de salto de línea predominante, y al guardar desde el editor se respetan exactamente para evitar commits contaminados.
6. **Rol acotado y claro de Pretext:**
   Pretext (`@chenglou/pretext`, ~15 KB vendoreado en local) **no** se usa para código monoespaciado estándar (donde cada línea mide exactamente `lineHeight` px). Se usa exclusivamente en dos sitios donde hay **ajuste de línea (*word-wrap*) sobre texto masivo o proporcional**: el modo *Wrap* del visor de logs (trazas/JSON largos) y las fichas/respuestas Markdown de IA. Vive detrás de un adaptador `TextMeasurer.measure(text, width)` con alternativa aritmética monoespaciada para poder retirarlo sin impacto si fuera necesario.

---

## 6. La Idea Central: Tareas + Recetas Declarativas

- **Tarea (`Job`):** unidad de ejecución en `JobRunner` con ciclo de vida (`QUEUED → RUNNING → DONE / FAILED / CANCELLED`), log persistido en `.cockpit/jobs/<id>.log`, salida por SSE y estado que sobrevive a `F5`.
- **Semáforo de JVMs integrado:** toda receta declara `"jvm": true | false`. `JobRunner` mantiene un permiso exclusivo (1 JVM pesada simultánea por defecto, configurable) para que nunca arranquen dos Maven/Spring Boot a la vez y ahoguen la VDI, mientras tareas ligeras (`git`, `copilot -p` de consulta) corren en paralelo.
- **Receta (`recipes/*.json`):** archivo declarativo versionado. Añadir una utilidad nueva consiste en crear un JSON + plantilla Markdown en `prompts/`, sin recompilar el servidor.

Tipos de salida (`output`) soportados por el UI: `markdown` (bandeja de respuestas), `log` (visor por rangos con stacktraces clicables), `diff` (visor unificado/paralelo con *Aceptar / Descartar*), `table` (tabla ordenable) y `file:line[]` (lista de saltos al editor).

---

## 7. Auditoría Completa de Scripts y Herramientas (56 ítems de la conversación)

Incluye las **50 herramientas** del catálogo original más las **6 ideas/herramientas** tratadas en la conversación (recortador de Maven, semáforo JVM, terminal Rust/ConPTY, `Start-Transcript`, Pretext y enjambres IA para grafo).

**Resumen:** **25 Incluir** · **22 Adaptar** (absorbidos como funcionalidad nativa del motor/UI para no lanzar procesos extra) · **9 Descartar**.

| # | Herramienta / Idea | Categoría | Veredicto | Fase | Encaje en Cockpit / JobRunner | Motivo técnico |
|---|---|---|---|---|---|---|
| 1 | `kill-zombies` (★ TOP 15) | VDI | **Incluir** | F2 | Receta nativa Java (`ProcessHandle`) | Mata `java.exe`/`node.exe` huérfanos sin abrir `pwsh`; respeta PID del propio Cockpit |
| 2 | `prompt-ram` (★ TOP 15) | VDI | **Adaptar** | F0 | Barra de estado vía SSE (`OperatingSystemMXBean`) | Mejor telemetría continua en la UI que un prompt de consola |
| 3 | `mvn-cap / java-cap` (★ TOP 15) | VDI | **Adaptar** | F2 | Política interna en `JobRunner` | Calcula `-Xmx` según RAM libre e inyecta `JAVA_HOME` del proyecto automáticamente |
| 4 | `vsc-brief` | VDI | **Incluir** | F6 | Receta `jvm:false` | Lanza VS Code para la extensión obligatoria y al cerrar limpia subprocesos residuales |
| 5 | `disk-slim` | VDI | **Incluir** | F6 | Receta nativa Java (`table` + confirmación) | Escanea `target/` antiguos y `-SNAPSHOT` viejos en `~/.m2` en modo *dry-run* antes de borrar |
| 6 | `proc-freeze` | VDI | **Descartar** | — | — | Llamar a `NtSuspendProcess` en `ntdll.dll` dispara alertas EDR/antivirus y puede corromper sockets/estado de Edge |
| 7 | `port-free` (★ TOP 15) | VDI | **Incluir** | F2 | Receta (`table` + acción matar PID) | Libera puertos bloqueados (8080, etc.) en 1 clic sin `netstat` manual |
| 8 | `go-url` | VDI | **Descartar** | — | — | El propio navegador donde corre Cockpit ya gestiona marcadores nativos con 0 código |
| 9 | `vdi-evidence` | VDI | **Incluir** | F6 | Recolector ligero en segundo plano (CSV) | Registra CPU/RAM/latencia cada 5 min para justificar ampliación de VDI ante IT |
| 10 | `nice-build` | VDI | **Adaptar** | F2 | Flag `"priority": "below_normal"` en `JobRunner` | Aplica prioridad baja en Windows al arrancar builds pesados para no congelar RDP/Teams |
| 11 | `jfind` (★ TOP 15) | Java | **Adaptar** | F1 | Núcleo `JavaIndex` (`Ctrl+Shift+T`) | Mucho más rápido y exacto con AST `javac` en RAM que lanzando un script de búsqueda por disco |
| 12 | `jrefs` (★ TOP 15) | Java | **Adaptar** | F1/F5 | `JavaIndex` + `ClassFileGraph` (`Shift+F12`) | Combina AST con `.class` (JEP 484) para no mezclar métodos homónimos |
| 13 | `jtest` (★ TOP 15) | Java | **Adaptar** | F2 | Botón inline `▶` en `@Test` + receta `jvm:true` | Pasa por el semáforo JVM, inyecta JDK del proyecto y enlaza la salida al recortador |
| 14 | `pom-why` | Java | **Incluir** | F2 | Receta `jvm:true` (`table`) | Ejecuta `mvn dependency:tree` filtrado y resalta conflictos transitivos |
| 15 | `api-map` (★ TOP 15) | Java | **Adaptar** | F5 | Extractor AST `@*Mapping` en Atlas (`table`) | Extrae rutas reales combinadas clase+método sin falsos positivos de regex |
| 16 | `trace-open` | Java | **Adaptar** | F2 | Enlaces clicables en Visor Logs + acción "Pegar traza" | Convierte `at com.empresa...(X.java:42)` en salto directo al editor |
| 17 | `jpeek` | Java | **Adaptar** | F5 | Visor de firmas vía `java.lang.classfile` | Lee el `.class` dentro del JAR de `~/.m2` directamente en memoria sin lanzar `javap.exe` |
| 18 | `jnew` | Java | **Descartar** | — | — | El scaffolding rígido envejece mal; se resuelve mejor con una receta IA puntual o copiar patrón existente |
| 19 | `prop-diff` | Java | **Incluir** | F6 | Receta nativa Java (`table` / `diff`) | Compara `application-*.yml/properties` entre entornos detectando claves faltantes o pisadas |
| 20 | `jschema` | Java | **Adaptar** | F4 | Extractor AST integrado en empaquetador IA | Reduce ~70% los tokens de DTOs/Entidades quitando getters/setters antes de llamar a `copilot -p` |
| 21 | `ctx-pack` (★ TOP 15) | IA | **Adaptar** | F4 | Selector múltiple UI + `jschema` + `ai-redact` | Empaqueta nodos del Atlas o archivos con marcadores limpios sin copiar/pegar a mano |
| 22 | `repo-map` (★ TOP 15) | IA | **Incluir** | F5 | Receta IA Consulta por lotes (`.cockpit/maps/`) | Aprovecha tokens de fin de mes para generar fichas semánticas sobre el grafo ya indexado |
| 23 | `ask-java` (★ TOP 15) | IA | **Incluir** | F4 | Familia de recetas `Consulta` (`prompts/*.md`) | Inyecta JDK del proyecto, reglas del equipo y prohibiciones sin repetir prompts |
| 24 | `fix-loop` | IA | **Incluir** | F4 | Receta compuesta supervisada (máx. 3 rondas) | `jtest` → error recortado → Agente IA → `diff` → aprobación humana → re-test |
| 25 | `ai-redact` (★ TOP 15) | IA | **Adaptar** | F4 | Middleware DLP obligatorio en el servidor | Bloquea/enmascara JWTs, claves, correos e IPs corporativas antes de cualquier `copilot -p` |
| 26 | `tok-est` | IA | **Adaptar** | F4 | Contador en vivo en el modal de envío IA | Muestra estimación de tokens antes de disparar la receta para evitar desbordes |
| 27 | `ai-recap` | IA | **Incluir** | F4 | Receta IA Consulta → `AYER.md` | Resume commits y cambios del día para retomar contexto al día siguiente |
| 28 | `ai-check` | IA | **Incluir** | F4 | Receta post-agente (`jvm:true`, `mvn test-compile`) | Detecta imports rotos, métodos alucinados y `TODO`s justo después de un cambio IA |
| 29 | `bug-to-test` | IA | **Incluir** | F4 | Receta IA Agente (`diff`) | Genera un JUnit mínimo reproducible a partir de una traza o JSON erróneo |
| 30 | `ticket-split` | IA | **Incluir** | F4 | Receta IA Consulta (`markdown`) | Trocea un ticket de Jira usando las fichas del `repo-map` para acotar al agente |
| 31 | `repos-status` (★ TOP 15) | Git | **Adaptar** | F3 | Panel multi-repo + barra superior de proyectos | Ejecuta `git status --porcelain -b` en paralelo controlado al abrir o refrescar |
| 32 | `pr-preflight` (★ TOP 15) | Git | **Incluir** | F4 | Receta IA Consulta sobre `git diff main...HEAD` | Checklist Java (NPE, `@Transactional`, recursos sin cerrar, logs sensibles) |
| 33 | `diff-nav` | Git | **Adaptar** | F3 | Módulo nativo `Visor de Diff` virtualizado | Sustituye scripts de consola por diff unificado/paralelo con *Stage/Discard* |
| 34 | `gcommit` | Git | **Incluir** | F4 | Receta IA Consulta sobre `git diff --cached` | Extrae código de ticket de la rama y propone commit convencional editable |
| 35 | `branch-brief` | Git | **Incluir** | F3 | Receta `git log -n 5 --stat` (`markdown`) | Resume al momento qué se hizo en una rama antigua tras hacer checkout |
| 36 | `git-sweep` | Git | **Incluir** | F6 | Receta `table` + confirmación explícita | Lista ramas locales ya mergeadas para limpiarlas de forma segura |
| 37 | `git-archeo` | Git | **Incluir** | F3 | Receta `git log -S` (`file:line[]`) | Arqueología de código desde el editor (clic derecho en selección → quién lo metió y por qué) |
| 38 | `wt-hotfix` | Git | **Incluir** | F6 | Receta `git worktree` + abrir pestaña temporal | Crea worktree aislado para hotfix urgente sin invalidar compilaciones actuales |
| 39 | `merge-explain` | Git | **Incluir** | F4 | Receta IA Consulta sobre marcadores `<<<<<<<` | Extrae solo bloques en conflicto y explica la intención de cada rama |
| 40 | `repos-fetch` | Git | **Incluir** | F3 | Receta secuencial (`git fetch --all --prune`) | Actualiza repos en serie para no saturar red ni CPU de la VDI |
| 41 | `http-run` (★ TOP 15) | APIs | **Incluir** | F6 | Ejecutor nativo `java.net.http.HttpClient` sobre `.http` | Sustituye a Postman (+500 MB RAM) con variables de entorno y respuesta formateada |
| 42 | `jpath` | APIs | **Descartar** | — | — | Redundante cuando el visor web ya formatea, busca y navega JSON/XML interactivamente |
| 43 | `jwt-peek` | APIs | **Adaptar** | F6 | Utilidad 100% cliente JS offline | Decodifica header/payload/expiración sin enviar tokens fuera ni levantar procesos |
| 44 | `jhang` | APIs | **Incluir** | F6 | Receta (`jstack` del JDK del proceso objetivo) | Filtra hilos `BLOCKED/WAITING` en paquetes propios y detecta deadlocks |
| 45 | `log-watch` | APIs | **Adaptar** | F2 | Visor de Logs por rangos + SSE `tail -f` | Colorea niveles, pliega banners Spring, filtra regex y pausa si subes el scroll |
| 46 | `json-diff` | APIs | **Adaptar** | F6 | Modo "Normalizar JSON" del Visor de Diff | Ordena claves recursivamente y muestra diferencias reales de contrato |
| 47 | `sql-snap` | APIs | **Descartar** | — | — | Gestionar drivers JDBC, credenciales corporativas y riesgo de tocar PRO queda fuera de alcance seguro |
| 48 | `mock-gen` | APIs | **Descartar** | — | — | Bajo retorno como script dedicado; se resuelve al vuelo con IA o snippet rápido |
| 49 | `build-bench` | APIs | **Adaptar** | F2 | Telemetría automática en `JobRunner` | Registra duración de cada `mvn` por proyecto/JDK y muestra tendencia histórica |
| 50 | `gm-dev` | APIs | **Incluir** | F6 | Receta compuesta de arranque matutino | Ejecuta `kill-zombies` + `repos-status` + muestra `AYER.md` y estado de RAM en 1 clic |
| 51 | Recortador logs Maven *(ya existente)* | Existente | **Adaptar** | F2 | Pipeline de salida integrado en `JobRunner` | Se reutiliza su lógica para limpiar ruido Maven antes de pintar logs o enviarlos a IA |
| 52 | Semáforo JVMs *(ya existente)* | Existente | **Adaptar** | F2 | Cola FIFO nativa dentro de `JobRunner` | Evoluciona de fichero/lock manual a cola visual con prioridades y estado en vivo |
| 53 | Terminal Rust / Proxy ConPTY | Descartado | **Descartar** | — | — | Compilar `cargo` ahoga la VDI; binario sin firmar interceptando teclas parece keylogger para el EDR; no ataca el cuello de botella |
| 54 | `Start-Transcript` | Descartado | **Descartar** | — | — | Superado por los logs estructurados por tarea en `.cockpit/jobs/<id>.log` |
| 55 | `Pretext` (`@chenglou/pretext`) | UI Texto | **Adaptar** | F2 | Módulo opcional tras `TextMeasurer` (solo *word-wrap*) | Útil en logs largos con wrap y paneles Markdown; innecesario para código monoespaciado sin wrap |
| 56 | Enjambres IA para calcular grafo | Atlas | **Descartar** | — | — | Lento, quema cuota y alucina conexiones; `java.lang.classfile` da el grafo exacto a coste 0 |

---

## 8. Hoja de Ruta y Criterios de Validación

> **Regla de gobierno:** No se inicia una fase hasta haber usado la fase anterior **una semana completa de trabajo real** en la VDI.

| Fase | Entregables clave | Criterio binario de salida ("Hecho cuando…") |
|---|---|---|
| **F0 — Esqueleto seguro** | Servidor JDK 25 (`127.0.0.1:0` + 8 capas), `projects.json` multi-JDK, pestañas de proyecto, árbol de archivos, visor virtual + `<textarea>` (con `mtime`, CRLF, encoding), telemetría RAM | Editas un `application.yml` y navegas varios repositorios sin abrir VS Code, consumiendo < 200 MB totales |
| **F1 — Navegación Java** | `JavaIndex` con `com.sun.source.tree` (`-source` por proyecto), `Ctrl+P` archivos, `Ctrl+Shift+T` símbolos, `Ctrl+O` esquema, `F12` ir a definición, historial `Alt+←/→` | Sigues una petición desde un `@RestController` hasta su `Repository` solo con teclado |
| **F2 — Tareas, Semáforo y Logs** | `JobRunner` + Semáforo JVM + multi-JDK aislado, recetas JSON, paleta `Ctrl+K`, recortador Maven, `jtest` + `▶ @Test`, `kill-zombies`, `port-free`, visor de logs 500 MB por rangos + stacktraces clicables + Pretext opcional en wrap | Lanzas un test desde el visor, falla, y llegas a la línea exacta del código en 2 clics mientras otro repo espera en el semáforo |
| **F3 — Git y Diff** | Visor de diff virtualizado (copia de trabajo y rama), panel multi-repo (`repos-status`), `Stage`/`Discard`, `repos-fetch` secuencial, `git-archeo`, `branch-brief` | Revisas una PR completa de varios archivos directamente en el Cockpit |
| **F4 — IA (`copilot -p` dual)** | Recetas `Consulta` (solo lectura) vs `Agente` (escritura acotada + snapshot tracked/untracked + diff), selector `--model` / `--reasoning-effort`, chat multi-turno con memoria `.cockpit/chat/<hilo>.md` (`ChatMemory`), filtro DLP `ai-redact`, `tok-est`, `jschema`, `ctx-pack`, `fix-loop` (máx. 3 rondas) | Conversas con `copilot -p` usando un archivo de memoria compacto, cambias modelo/esfuerzo al vuelo y apruebas diffs con 1 clic sin fugas de secretos |
| **F5 — Atlas (Bytecode + Mapas)** | `ClassFileGraph` vía `java.lang.classfile` (JEP 484), `api-map`, `jpeek`, grafo SVG interactivo de vecindario (1–2 saltos), recetas `repo-map` para fichas semánticas | Entiendes el flujo completo de un microservicio desconocido en menos de 10 minutos |
| **F6 — Extras selectivos** | `http-run` (`.http` vía `HttpClient`), `jwt-peek`, `json-diff`, `prop-diff`, `jhang`, `vsc-brief`, `disk-slim`, `wt-hotfix`, `vdi-evidence`, `gm-dev` | Cierras Postman y herramientas auxiliares definitivas según dolor real |

---

## 9. Frontera de Alcance: Lo que NO Vamos a Hacer

Para no acabar reconstruyendo VS Code ni disparando el mantenimiento:
- ❌ Autocompletado tipo IntelliSense mientras se teclea (`jdtls` / LSP residente).
- ❌ Refactorizaciones automáticas complejas (renombrado global multi-archivo).
- ❌ Depurador gráfico con breakpoints (sustituido por tests unitarios quirúrgicos + `jhang`).
- ❌ Coloreado de sintaxis en tiempo real dentro del `<textarea>` en modo edición.
- ❌ Incrustar Monaco, CodeMirror, React/Angular/Vue o bundlers Node.js.
- ❌ Sistema de plugins de terceros ni sincronización en la nube.
- ❌ Uso de `WatchService` recursivo sobre `target/` ni clientes SQL contra BD corporativas.

---

## 10. Estructura de Archivos Prevista (para cuando se apruebe Fase 0)

```text
IdeFalso/
├─ presentacion_cockpit.html        # Informe interactivo para junta directiva (ya creado aparte)
├─ server/
│  ├─ Main.java                     # Arranque JDK 25, puerto efímero, token 256-bit, idle timeout
│  ├─ SecurityFilter.java           # Host, Origin, Sec-Fetch-Site, X-Cockpit-Token, CSP
│  ├─ FileBridge.java               # Path confinement, mtime, CRLF/LF, UTF-8/CP1252, LogIndexer
│  ├─ JavaIndex.java                # com.sun.source.tree (-source por proyecto) + jschema + api-map
│  ├─ ClassFileGraph.java           # java.lang.classfile (JEP 484) grafo exacto + jpeek
│  ├─ JobRunner.java                # Virtual threads, semáforo JVM, JAVA_HOME aislado, ring-buffer + SSE
│  ├─ RecipeEngine.java             # Carga read-only de recipes/*.json, DLP ai-redact, --model/--effort, snapshot Git
│  ├─ ChatMemory.java               # Hilos .cockpit/chat/*.md, ventana deslizante y compactación de memoria
│  └─ GitBridge.java                # Status, diff, stash+untracked snapshot, worktree, archeo
├─ web/
│  ├─ index.html
│  ├─ css/
│  └─ js/                           # Módulos ES: app, tabs, editor, virtual, logs, diff, atlas, jobs, palette, ai
│     └─ vendor/pretext.js          # Opcional vendoreado (~15 KB) tras adaptador TextMeasurer
├─ recipes/*.json                   # Definición declarativa de herramientas
├─ prompts/*.md                     # Plantillas de contexto y reglas Java corporativas
├─ projects.json                    # Raíces de repos y JDK objetivo (8/11/21/25)
└─ cockpit.json                     # Mapa de rutas JDK, límites RAM, puerto/timeout y copilot.allowedModels
# Por proyecto: <repo>/.cockpit/ (index, jobs, answers, maps, chat/*.md), añadido a .git/info/exclude
```
