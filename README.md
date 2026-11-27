# IdeS

> IdeS is a lightweight Java 25 cockpit and CLI harness with zero external dependencies, built for coding with GitHub Copilot CLI on low-RAM Windows VDIs.
> It combines a local browser UI over `com.sun.net.httpserver`, incremental `javac` AST navigation, a JVM/port build guardian, and diff-approved repository memory.
> It also includes a commit-based benchmark (`ide bench`) to measure prompt, context, and editing changes against real tasks before keeping them.

## 1. Qué es

IdeS es una cabina ligera —una interfaz web local servida por un servidor JVM pequeño y una interfaz de línea de comandos— para programar en Java con GitHub Copilot CLI en una VDI Windows corporativa con poca RAM y sin permisos de instalación. Reúne varios repositorios con su propio JDK, navegación sintáctica de Java, un guardián de builds y puertos, memoria viva por repositorio (`handoff.md`) aprobada mediante diff y un banco local de evaluación a partir de commits (`ide bench`). El repositorio público se llama **IdeS**, aunque el código fuente, los lanzadores y `IDEFALSO_HOME` conservan el nombre interno `IdeFalso`.

## 2. Por qué existe

En una VDI Windows corporativa sin permisos de administrador, un IDE tradicional o una aplicación Electron consumen demasiada memoria para convivir con compilaciones Maven, servidores locales y el navegador. Al mismo tiempo, los proyectos reales mezclan versiones de JDK (8, 11, 21 y 25) sobre Maven, y lanzar builds paralelos o dejar procesos Java colgados bloquea la sesión.

En ese entorno, GitHub Copilot CLI suele ejecutarse con cuota limitada y modelos de gama media y rápidos, y puede quedarse colgado o cambiar de comportamiento si no se acota cada llamada. IdeS encapsula cada invocación en un subproceso con tiempo límite y árbol matable, mantiene el estado en ficheros locales sencillos y prescinde de Maven, Gradle, librerías externas o dependencias de Node en producción.

## 3. Qué buscamos

El valor de IdeS no está en ser otro editor, sino en ser el arnés que rodea al modelo. La meta es extraer el máximo acierto y fiabilidad de Copilot CLI con modelos de gama media aplicando cuatro principios:

- **Contexto corto y dirigido:** extraer definiciones, usos y firmas con navegación sintáctica en lugar de volcar ficheros enteros o mapas del repositorio.
- **Tareas pequeñas y pasos fijos:** limitar el alcance de cada cambio antes de editar.
- **Verificación determinista:** validar siempre con compilador y tests reales (`javac`, Maven/JUnit), nunca con la autocrítica del modelo.
- **Medida propia:** probar cada pieza del arnés con repeticiones sobre tareas reales del usuario y barras de error antes de dar una mejora por buena.

## 4. Técnicas usadas: qué, de quién y por qué

| Técnica | De dónde sale | Por qué aquí |
|---|---|---|
| **Java 25 sin dependencias** | [OpenJDK JDK 25](https://openjdk.org/projects/jdk/25/), [JEP 458](https://openjdk.org/jeps/458) y módulos estándar `jdk.compiler` y `jdk.jartool`. | Sin permisos de instalación ni red para bajar librerías; compila en frío desde `ide.sh`/`ide.ps1` aunque `javac` no esté en el `PATH`, y la interfaz web va en HTML/CSS/JS sin librerías ni CDN. |
| **`com.sun.net.httpserver` con hilos virtuales** | Módulo [`jdk.httpserver`](https://docs.oracle.com/en/java/javase/25/docs/api/jdk.httpserver/com/sun/net/httpserver/package-summary.html) e hilos virtuales ([JEP 444](https://openjdk.org/jeps/444)); token inicial en URL, cookie `HttpOnly; SameSite=Strict` y comprobación de `Host`/`Origin` (patrón adaptado de Jupyter). | Servidor embebido en `127.0.0.1` sin frameworks; en [docs/revision/B-concurrencia.md](docs/revision/B-concurrencia.md) se midió que `Flow.SubmissionPublisher` es 41 % más lento y añade 9,9 MB de RSS frente a hilos virtuales bloqueantes. |
| **Topes de memoria y `SerialGC`** | [HotSpot Serial Collector](https://docs.oracle.com/en/java/javase/25/gctuning/available-collectors.html) (`-XX:+UseSerialGC`, `-Xmx48m`, `-XX:TieredStopAtLevel=1`, `-XX:ReservedCodeCacheSize=16m` en servidor; `-Xmx96m` en CLI). | Mantiene el servidor y la CLI dentro de un presupuesto estricto de RAM en la VDI sin hilos extra de recolección. |
| **Caché AOT del JDK** | Project Leyden: [JEP 483](https://openjdk.org/jeps/483) (JDK 24, `-XX:AOTCache`), [JEP 514](https://openjdk.org/jeps/514) (JDK 25, `-XX:AOTCacheOutput`) y [JEP 515](https://openjdk.org/jeps/515) (JDK 25). | Empaqueta `build/idefalso.jar` y entrena `ide-cli.aot` e `ide-serve.aot` (`serve --aot-train`), redirigiendo avisos AOT a `stderr` (`-Xlog:disable -Xlog:all=warning:stderr`); reduce arranque y RSS del servidor. |
| **Navegación con `com.sun.source`** | Compiler Tree API de `javac` ([`com.sun.source.tree`](https://docs.oracle.com/en/java/javase/25/docs/api/jdk.compiler/com/sun/source/tree/package-summary.html)) en `jdk.compiler`. | Indexa clases, métodos, campos y anotaciones de forma incremental con `JavacTask.parse()` sin classpath, sin retener árboles AST y tolerando errores de sintaxis. |
| **Comillas de Windows (`CommandLineToArgvW` y `cmd /d /s /c`)** | Microsoft Learn: [`CommandLineToArgvW`](https://learn.microsoft.com/en-us/windows/win32/api/shellapi/nf-shellapi-commandlinetoargvw) y [`cmd`](https://learn.microsoft.com/en-us/windows-server/administration/windows-commands/cmd). | Protege rutas con espacios o paréntesis (`Program Files (x86)`), filtra metacaracteres al invocar `.cmd`/`.bat` y envía los prompts por `stdin` en UTF-8 para esquivar el límite de línea de comandos de Windows. |
| **Handoff como memoria mínima** | Patrón *memory bank* y estudio de `AGENTS.md` ([arXiv:2602.11988](https://arxiv.org/abs/2602.11988)). | Un único `handoff.md` por repo (6 secciones fijas, tope de 12 KB, historial de 20 versiones), validado sin IA y aprobado por `git diff --no-index` para guardar solo decisiones y trampas reales. |
| **Filtro de secretos** | Implementación propia en [src/ide/SecretRedactor.java](src/ide/SecretRedactor.java). | Redacta claves privadas PEM, cabeceras `Authorization`, JWT, claves AWS, contraseñas e IP privadas RFC 1918 antes de enviar prompts y antes de guardar respuestas en `chat.md` o `handoff.md`. |
| **Guardián de puertos y procesos** | Cola local inspirada en `pueue`/`task-spooler`, implementada en [src/ide/JvmLock.java](src/ide/JvmLock.java), [src/ide/PortInspector.java](src/ide/PortInspector.java) y [src/ide/ProcessInspector.java](src/ide/ProcessInspector.java). | Serializa builds con `jvm.lock` legible y recuperable, detecta builds Maven externos, analiza `netstat` por columnas sin depender del idioma de Windows y mata árboles completos con `ProcessHandle.descendants()`. |
| **Banco de tareas desde commits (`ide bench`)** | Método [SWE-bench (arXiv:2310.06770)](https://arxiv.org/abs/2310.06770). | Convierte commits reales propios en tareas reproducibles: verifica que el oráculo falla en el commit padre con los tests y pasa en el commit destino, y ejecuta en `git worktree` desechables. |
| **`pass^k` y barras de error** | [τ-bench (arXiv:2406.12045)](https://arxiv.org/abs/2406.12045) y [Miller 2024 (arXiv:2411.00640)](https://arxiv.org/abs/2411.00640). | Mide estabilidad en `k` repeticiones (`pass^k`), reporta el margen ±1,96·EE entre tareas y compara dos configuraciones por parejas sobre las mismas tareas. |
| **Marca de ejecuciones sospechosas** | [SWE-Bench+ (arXiv:2410.06992)](https://arxiv.org/abs/2410.06992). | Restaura los ficheros del oráculo antes de evaluar y marca `sospechosa=true` si el agente tocó el oráculo, otro test o ficheros de build (`pom.xml`, `build.gradle*`, `settings.gradle*`, `.mvn/`, `tareas.properties`). |

## 5. La investigación detrás del arnés

Resumen de los hallazgos empíricos que guían las decisiones del arnés. La tabla completa, los resultados negativos y todas las referencias verificadas están en [docs/investigacion.md](docs/investigacion.md).

| Principio del arnés | Evidencia resumida |
|---|---|
| Verificación determinista | Self-repair ([arXiv:2306.09896](https://arxiv.org/abs/2306.09896)) muestra ganancias «sometimes not present at all» sin feedback externo; [arXiv:2507.16587](https://arxiv.org/abs/2507.16587) concluye que los modelos pequeños no saben juzgar; Self-Debug ([arXiv:2304.05128](https://arxiv.org/abs/2304.05128)) iguala con error de ejecución a generar «more than 10x» candidatos. |
| Pocos intentos y tests fuertes | [arXiv:2411.17501](https://arxiv.org/abs/2411.17501) sitúa los intentos óptimos en «fewer than 10»; SWE-Bench+ ([arXiv:2410.06992](https://arxiv.org/abs/2410.06992)) encuentra un «31.08%» de parches sospechosos por tests débiles. |
| Contexto corto y dirigido | Aun con recuperación perfecta, [arXiv:2510.05381](https://arxiv.org/abs/2510.05381) mide caídas de «13.9%» a «85%» al crecer el contexto; NoLiMa ([arXiv:2502.05167](https://arxiv.org/abs/2502.05167)) baja a GPT-4o a «69.7%» a 32K; LongCodeBench ([arXiv:2505.07897](https://arxiv.org/abs/2505.07897)) cae de «29% to 3%» entre 32K y 256K. |
| El fuerte dirige y el débil ejecuta | [arXiv:2603.26458](https://arxiv.org/abs/2603.26458): fuerte sobre débil logra «62%» frente a «60%» del fuerte solo, mientras débil sobre débil baja a «42%» frente a «44%»; [arXiv:2611.04320](https://arxiv.org/abs/2611.04320) confirma que un planificador grande con un programador pequeño «can sometimes be as competitive». |
| Formato de edición y sencillez | [Hashline](https://blog.can.ac/2026/02/12/the-harness-problem/) gana al parche en «14/16» modelos (+15 puntos de media); [arXiv:2601.09695](https://arxiv.org/abs/2601.09695) muestra que el bucle simple supera a pipelines complejos en líneas, ramas y mutación (+17,72 %, +19,80 % y +20,92 %). |
| Fábrica con tres filtros | CodeCureAgent ([arXiv:2509.11787](https://arxiv.org/abs/2509.11787)) sobre 1.000 avisos de SonarQube en 106 proyectos Java logra «96.8%» de arreglos plausibles y «86.3%» correctos («2.9 cents» por aviso) exigiendo compilar, limpiar el aviso sin regresiones y pasar tests. |
| Aclaración, memoria mínima y medida | Ambig-SWE ([arXiv:2502.13069](https://arxiv.org/abs/2502.13069)): hasta «74%» mejor interactuando ante ambigüedad; [arXiv:2602.11988](https://arxiv.org/abs/2602.11988): los ficheros de contexto (`AGENTS.md`) cuestan «over 20%» más sin mejorar el acierto; [arXiv:2602.07150](https://arxiv.org/abs/2602.07150): el `pass@1` varía «2.2 to 6.0» puntos entre ejecuciones; [arXiv:2512.10218](https://arxiv.org/abs/2512.10218): «3 times» mejor en benchmarks memorizados frente a repos no vistos. |

## 6. Cómo se ejecuta todo

### Obtener el código

```sh
git clone https://github.com/Jorge-GD/IdeS.git
cd IdeS
```

### Requisitos

- **JDK 25** (en `PATH` o definido en `IDEFALSO_JAVA_HOME`).
- **`git`** en el `PATH`.
- **GitHub Copilot CLI** (`copilot`, opcional para usar el servidor, la navegación y las tareas; el comando base es configurable en `IDEFALSO_HOME/config.properties`).
- **Windows:** PowerShell 5.1 o superior (`ide.ps1` y `prueba-vdi.ps1`). **Linux/macOS:** `sh` (`ide.sh`).
- **Node.js** (opcional, únicamente para ejecutar los tests unitarios de JS).

Los datos de usuario se guardan en `IDEFALSO_HOME` (por defecto `~/.idefalso/`).

### Arrancar la ventana local

En Linux o macOS:

```sh
./ide.sh serve --open
```

En Windows (PowerShell; usa `-ExecutionPolicy Bypass` para evitar bloqueos de la directiva de ejecución):

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File ide.ps1 serve --open
```

Si la directiva local ya permite ejecutar scripts, también funciona `.\ide.ps1 serve --open`.

El lanzador compila automáticamente `src/` a `build/classes/`, empaqueta `build/idefalso.jar`, genera las cachés AOT cuando cambian los fuentes o el JDK e imprime la URL local con el token de un solo uso (`http://127.0.0.1:<puerto>/?token=...`).

### Comandos de la CLI

| Comando | Qué hace |
|---|---|
| `repo add <id> <ruta> [--java-home X]` | Registra un repo, detecta `pom.xml`/Spring Boot/JDK y genera `tareas.properties` inicial. |
| `repo list` | Lista repos registrados, ruta, rama actual, tamaño del handoff y última actualización. |
| `handoff init [<id>]` | Inicializa la sección `## Qué es` del handoff mediante el agente y pasa por validación y diff. |
| `handoff show [<id>]` | Muestra el handoff actual del repositorio. |
| `handoff update [<id>]` | Fuerza la propuesta de actualización del handoff desde la conversación. |
| `handoff compact [<id>]` | Solicita una versión compactada del handoff y la somete a validación y diff. |
| `handoff history [<id>]` | Lista las versiones anteriores guardadas en `history/`. |
| `handoff link [<id>]` | Copia el handoff como instrucciones de Copilot y lo excluye en `.git/info/exclude`. |
| `ask [<id>] "<tarea>" [--model M] [--effort E] [--write] [--no-update]` | Ejecuta una consulta al agente (solo lectura por defecto) con memoria, chat y filtro de secretos. |
| `chat new [<id>]` | Archiva `chat.md` en `history/` e inicia una conversación limpia. |
| `tasks [<id>]` | Lista las tareas configuradas en `tareas.properties`. |
| `run [<id>] <tarea> [--no-wait] [--port-auto] [args...]` | Lanza una tarea bajo el guardián de `jvm.lock` y puertos. |
| `ps` | Muestra tareas/servicios gestionados y otros procesos Java activos en la máquina. |
| `stop <id> <tarea>` | Detiene la tarea y todo su árbol de procesos descendientes. |
| `bench new <repo> --from-commit <sha> [...]` | Crea una tarea de evaluación desde un commit real y valida el oráculo en base y commit. |
| `bench run <banco> [--model <m>] [--effort <e>] [--repeat <k>] [--label <etiqueta>]` | Ejecuta el banco sobre `git worktree` desechables y registra resultados en `.jsonl`. |
| `bench report <banco> [--compare <a> <b>]` | Resume acierto, `pass^k`, créditos, tiempos, sospechosas y comparación emparejada. |
| `serve [--open] [--aot-train]` | Arranca el servidor HTTP y la interfaz web en `127.0.0.1`. |

### Primera pasada de `bench` paso a paso

1. **Registrar el repositorio:**
   ```sh
   ./ide.sh repo add mi-repo /ruta/al/repo
   ```
2. **Crear una tarea desde un commit que incluya cambios en tests:**
   ```sh
   ./ide.sh bench new mi-repo --from-commit <sha> --bench mi-banco
   ```
   Valida que el oráculo (los ficheros modificados dentro de `test/` o `tests/`) falla sobre el commit padre y pasa sobre `<sha>`, y guarda `tarea.properties` en `IDEFALSO_HOME/bench/mi-banco/<id>/`.
3. **Ejecutar el banco con repeticiones:**
   ```sh
   ./ide.sh bench run mi-banco --model <modelo> --repeat 3 --label baseline
   ```
   Cada ejecución corre en un `git worktree` temporal, registra acierto, fallos de entorno, duración, créditos JSONL y marca `sospechosa` en `IDEFALSO_HOME/bench/mi-banco/runs/baseline.jsonl`.
4. **Consultar el informe o comparar dos pasadas:**
   ```sh
   ./ide.sh bench report mi-banco
   ./ide.sh bench report mi-banco --compare baseline experimento
   ```

### Tests y referencia de la API

```sh
java tests/RunTests.java
java tests/NavTests.java
node --test tests/web/*.test.js
```

También está disponible el banco de microbenchmarks del proyecto en `tests/Bench.java` (`java tests/Bench.java`).

En Windows, el script [prueba-vdi.ps1](prueba-vdi.ps1) automatiza la comprobación de extremo a extremo sobre un repositorio real (Java 25, cola de builds, pruebas HTTP de `serve`, políticas/rutas largas en registro, descarga de OpenRewrite con Maven y llamadas opcionales a Copilot):

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File prueba-vdi.ps1 -RepoPath C:\ruta\al\repo [-IdeJavaHome C:\ruta\jdk-25] [-SkipCopilot]
```

La especificación completa de las rutas HTTP del servidor local está documentada en [docs/api.md](docs/api.md).

## 7. Medidas

Todas las cifras siguientes proceden de los informes de medida registrados el **2026-11-25** (entorno documentado en [docs/revision/base.md](docs/revision/base.md): `Linux 7.2.11-200.fc44.x86_64 (amd64)`, OpenJDK `25.0.4.1`, 16 CPUs):

- **Arranque y caché AOT** ([docs/revision/r1-arranque-medida.md](docs/revision/r1-arranque-medida.md), mediana de 3 pasadas en reposo):
  - Arranque del servidor (`./ide.sh serve` con `ide-serve.aot`): pasa de `61 ms` a **`40 ms`** (`-34,4 %`).
  - Arranque directo de la CLI sobre `IDEFALSO_HOME` vacío (`ide-cli.aot` + `idefalso.jar` frente a `build/classes`): pasa de `21,3 ms` a **`15,7 ms`** (`-26,3 %`). A través de `./ide.sh repo list` (incluye `java -version` en shell y 2 subprocesos `git rev-parse`), la mediana es `51 ms`.
  - Primer arranque tras compilar (`rm -rf build && ./ide.sh repo list`): **`1737,5 ms`** una sola vez (frente a `798,8 ms` solo con `javac`), generando `build/idefalso.jar` (`0,30 MB`), `build/ide-cli.aot` (`12,04 MB`) y `build/ide-serve.aot` (`18,13 MB`).
  - RSS del servidor en reposo a los 30 s (`./ide.sh serve` con `ide-serve.aot` frente a `build/classes` sin AOT): baja de `48,72 MB` a **`44,64 MB`** (`-8,4 %`). En la sesión con guion de `Bench.java` sin AOT (`startServerDirect`: 5 ficheros, 3 `ask`, 2 tareas y 5 búsquedas en paleta), la mediana es `52,89 MB` en reposo y `92,35 MB` tras la sesión.
  - Suites de tests medidas en `r1-arranque-medida.md`: `RunTests.java` pasa de `83,35 s` (`74/74`) a **`65,83 s`** (`76/76`, `-21,0 %`); `NavTests.java` **`1,03 s`** (`7/7`); `node --test tests/web/*.test.js` `12/12` en `89,39 ms` *(entregas posteriores ampliaron `RunTests` a 83 tests)*.
- **Procesos, servidor y ventana** ([r1-procesos-medida.md](docs/revision/r1-procesos-medida.md), [r1-servidor-medida.md](docs/revision/r1-servidor-medida.md) y [r1-ventana-medida.md](docs/revision/r1-ventana-medida.md)):
  - Serialización JSON (`JsonWriter` bajo `-Xmx48m -XX:+UseSerialGC`): `10` cargas de `4,5 MB` pasan de `227 ms` (`40` GCs) a **`176 ms`** (`20` GCs, `-50 %`), y `200` cargas de control pasan de `170 ms` a **`37 ms`**.
  - Ventana web (Chrome headless): clic en línea sobre un fichero de 2.500 líneas en **`0,40 ms`** sin re-resaltar el DOM completo, y **`0` peticiones extra** a `/api/guardian/port` en reposo.

## 8. Estado y hoja de ruta

- **Qué está hecho:**
  - CLI multi-repositorio, detección automática de `pom.xml`/Spring Boot/JDK y lanzadores `ide.sh` / `ide.ps1` con compilación `jdk.compiler`, empaquetado JAR y caché AOT de JDK 25.
  - Handoff por repositorio (`handoff.md`) con validación estructural, diff por `git diff --no-index`, historial de 20 versiones y enlace a instrucciones de Copilot (`handoff link`).
  - Conversación acotada (`chat.md`), filtro de secretos (`SecretRedactor`) en entrada y salida y clasificador de errores de entorno (`AgentErrorClassifier`).
  - Guardián de JVM (`jvm.lock`), detección de builds Maven externos, inspección de puertos independiente del idioma de `netstat` y terminación de árboles de procesos.
  - Navegación Java incremental en memoria (`ide.nav`), servidor HTTP local en `127.0.0.1` y ventana web sin librerías externas.
  - Banco de evaluación `ide bench` (A0 y A0b) con validación de oráculo, registro JSONL de créditos, `pass^k`, barras de error y marca de ejecuciones sospechosas.
- **Qué falta:**
  - **Entrega 5:** diff lado a lado por columnas y foto previa del repositorio (`git stash create` + ficheros nuevos) para aceptar o descartar por fichero.
  - **A1:** flujo fijo de edición con paquete de contexto desde `ide.nav`, modo `micro` y bucle de compilar/probar hasta 3 intentos.
  - **A2:** planificación con fichas atómicas ejecutadas en sesiones limpias y commits por puerta en verde.
  - **A3:** fábrica de arreglos deterministas con recetas y triple filtro (compilar, eliminar aviso sin regresiones, pasar tests).
  - **A4:** ajuste fino del handoff a prácticas no estándar medido con `ide bench`.
- **Qué no se ha probado todavía:**
  - **La VDI Windows real:** la ejecución nativa bajo Windows PowerShell 5.1, `cmd.exe /d /s /c` con `mvn.cmd`/`copilot.cmd`/`eco.cmd`, los bloqueos reales de ficheros en Windows, el antivirus corporativo y Edge en la VDI no se han podido probar todavía (toda la verificación hasta ahora se ha hecho en Linux, incluyendo `pwsh` y Chrome headless).
  - **GitHub Copilot CLI real en `ide bench`:** la suite `ide bench` está verificada con `FakeAgent`; falta ejecutar la primera pasada real contra Copilot CLI.

## 9. Cómo se construye

El proyecto se desarrolla mediante dos agentes de IA con roles separados:

- **Claude Code** redacta los contratos técnicos de cada entrega y realiza la verificación independiente (tests, pruebas en navegador o scripts y revisión de medidas) antes de aceptar cada cambio.
- **Gemini en Antigravity** construye las entregas sobre ramas/worktrees aislados siguiendo TDD.

Cada entrega parte de tests en rojo y solo se fusiona en la rama principal cuando todas las suites (`RunTests`, `NavTests` y `node --test`) pasan completas.

## 10. Licencia

Distribuido bajo licencia MIT. Consulta el fichero [LICENSE](LICENSE).
