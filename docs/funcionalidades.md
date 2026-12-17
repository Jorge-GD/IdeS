# Todo lo que hace IdeS

La lista completa, una funcionalidad por línea. El [README](../README.md) cuenta lo importante; aquí está todo.

La lista se comprueba contra el código: `java tests/ReadmeCheck.java` saca del código cada orden, opción, acción de la ventana y clave de configuración, y falla si alguna no sale aquí o en el README. El inventario en bruto, con fichero y línea, está en [funcionalidades.tsv](funcionalidades.tsv). Lo que no se cuenta, con su motivo, está en [readme-fuera.tsv](readme-fuera.tsv).

Las órdenes se lanzan con `./ide.sh <orden>` en Linux y macOS, o con `ide.ps1 <orden>` en Windows. Donde pone `<id>` o `<repo>` va el nombre con el que registraste el repo.

**Índice:** [Navegar](#navegar-por-el-código) · [Ventana y editor](#ventana-y-editor) · [Agente](#el-agente) · [Memoria del repo](#memoria-del-repo-y-conversación) · [Foto y tests](#la-foto-el-diff-y-el-resultado-de-los-tests) · [Tareas y Maven](#tareas-y-maven) · [Git y entrega](#git-y-entrega) · [Sonar](#sonar) · [Mapa de llamadas](#mapa-de-llamadas) · [Banco de pruebas](#banco-de-pruebas) · [Arranque y configuración](#arranque-lanzadores-y-configuración) · [Rutas HTTP](#rutas-http) · [Cómo está hecho](#cómo-está-hecho)

## Navegar por el código

El índice se hace con el analizador del propio compilador de Java. No necesita el classpath, no lanza Maven y funciona aunque el fichero tenga errores de sintaxis.

- **Paleta de comandos** (Ctrl+K o Ctrl+P): un solo cuadro para buscar ficheros, comandos y atajos.
- **Ir a símbolo en fichero (@)** (Ctrl+Shift+O): clases, métodos y campos del fichero abierto.
- **Ir a línea (:)** (Ctrl+G): salta a un número de línea.
- **Buscar texto en repo (?)**: busca un texto en todo el repo, desde la paleta.
- **Ir a definición** (F12 o Ctrl+clic): salta a la definición; si hay varias, abre la lista.
- **Buscar usos** (Shift+F12): lista los usos del método bajo el cursor, cada uno con su línea. En la paleta se llama «Buscar usos del símbolo».
- **Navegar atrás / adelante** (Alt+← y Alt+→): vuelve a las posiciones por las que pasaste.
- **Mapa de llamadas** (Alt+M, o «Abrir mapa de llamadas» en la paleta): quién llama al método, a quién llama, qué impacto tiene y qué tests lo cubren.

## Ventana y editor

- **Guardar fichero** (Ctrl+S): guarda el fichero abierto.
- **Ajuste de línea** (Alt+Z, o «Alternar ajuste de línea» en la paleta): parte las líneas largas en la pantalla.
- **Alternar panel lateral** (Ctrl+B): oculta o muestra la lista de ficheros.
- **Plegar o abrir chat** (Ctrl+J): oculta o muestra el chat con el agente.
- **Alternar visor de código**: oculta o muestra el editor.
- **Alternar edición del fichero**: pasa el fichero abierto de solo lectura a edición, y al revés.
- **Cambiar tema claro/oscuro**: cambia los colores de la ventana.
- **Nuevo fichero**: crea un fichero en el repo.
- **Editar instrucciones globales**: abre las instrucciones que recibe el agente en todos los repos.
- **Atajos de teclado**: enseña la lista de atajos.
- Vista **Ficheros**: el editor con la lista de ficheros.
- Vista **Entrega**: los pasos de antes del push, la PR y Sonar.
- Panel **Problemas**: los fallos de test, cada uno con un enlace a su línea.
- Panel **Salida**: el log de la tarea en curso; las trazas de error se pueden pulsar para ir a la línea.

## El agente

El agente es un programa aparte; por defecto, GitHub Copilot CLI (`copilot`). Por defecto trabaja en solo lectura. Solo escribe si se lo pides, y ni así puede hacer push.

- `ide ask [<id>] "<tarea>"`: le haces una pregunta al agente sobre el repo, en solo lectura.
- `ide ask --model <modelo>`: elige el modelo para esta pregunta.
- `ide ask --effort <nivel>`: elige cuánto razona el modelo.
- `ide ask --skill <nombre>`: usa una guía de pasos guardada (una «skill»).
- `ide ask --preambulo <fichero>`: usa como guía un fichero tuyo.
- `ide ask --write`: deja que el agente cambie ficheros. Antes, IdeS saca una «foto»: una copia de cómo estaba el código.
- `ide ask --write --test <Clase#método>`: el agente arregla hasta que pase ese test, y el test decide si está bien.
- `ide ask --write --test <Clase> --lanzar-igual`: lanza el agente aunque el test ya pase antes de empezar.
- `ide ask --reintentar`: otra sesión con la misma tarea, el mismo test y el fallo anterior.
- `ide ask --json`: devuelve el resultado en JSON, para scripts.
- `ide ask --no-update`: no propone actualizar la memoria del repo al terminar.
- **Modelo del agente** (ventana): elige el modelo de la lista.
- **Esfuerzo de razonamiento** (ventana): elige cuánto razona el modelo.
- **Skill o preámbulo activo** (ventana): elige la guía de pasos. Al escribir en un repo Maven se usa `java-arreglar-v2`.
- **Test que decide** (ventana): el test (clase o método) que tiene que pasar para dar la tarea por buena.
- **Cancelar ejecución del agente**: para al agente en mitad del trabajo.
- Antes de enviar una pregunta y antes de guardar una respuesta, IdeS tapa claves privadas, cabeceras `Authorization`, tokens JWT, claves de AWS, contraseñas e IP privadas.

Cómo se lanza el agente, en `config.properties`:

- `agent.command`: el programa del agente (por defecto `copilot`).
- `agent.command.<agente>`: otro programa con nombre propio, para tener varios agentes.
- `agent.args.base`, `agent.args.readonly` y `agent.args.write`: los argumentos comunes, los de solo lectura y los de escritura.
- `agent.flag.model`, `agent.flag.effort` y `agent.flag.agent`: cómo se le pasan al programa el modelo, el esfuerzo y el agente.
- `agent.model` y `agent.effort`: el modelo y el esfuerzo por defecto.
- `agent.reasoningEffort`: otro nombre aceptado para el esfuerzo por defecto.
- `agent.models` y `agent.efforts`: las listas que salen en la ventana.
- `agent.skill`: la guía de pasos por defecto.
- `agent.skill.write`: la guía de pasos al escribir (por defecto `java-arreglar-v2`).
- `agent.noCustomInstructions`: no carga las instrucciones propias de Copilot del repo.
- `agent.writeShellTools`: deja al agente usar la terminal cuando escribe (por defecto no).
- `agent.timeoutSec`: tiempo máximo de una llamada al agente (300 s).
- `agent.retries`: reintentos si la llamada falla (1).

Las guías de pasos que trae IdeS:

- `skills/java-arreglar-v2.md`: la que se usa al escribir. Pasos fijos, toca solo `src/main`, no añade tests y da tres intentos antes de cambiar de enfoque.
- `skills/java-arreglar.md`: la primera versión, que se guarda para comparar.

## Memoria del repo y conversación

Cada repo tiene un fichero corto de memoria, `handoff.md`, con lo que el agente debe saber: qué es el repo, en qué estado está, las decisiones, las trampas, el siguiente paso y un registro. IdeS lo comprueba sin IA, te enseña cada cambio como un diff para que lo apruebes y guarda las 20 versiones anteriores. El agente la recibe al empezar cada pregunta.

- `ide handoff init [<id>]`: crea la memoria del repo con el agente.
- `ide handoff show [<id>]`: la enseña.
- `ide handoff update [<id>]`: propone añadir lo aprendido en la conversación.
- `ide handoff compact [<id>]`: propone una versión más corta.
- `ide handoff history [<id>]`: lista las versiones guardadas.
- `ide handoff link [<id>]`: la copia como instrucciones de Copilot en el repo y la deja fuera de git.
- **Actualizar memoria (handoff) a partir de esta conversación** (ventana): propone el cambio y lo enseña como diff.
- **Cerrar tarea (actualizar handoff)** (paleta): lo mismo, desde la paleta.
- **Editar handoff** (paleta): abre la memoria para editarla a mano.
- `ide chat new [<id>]`: guarda la conversación en el historial y empieza otra limpia.
- **Archivar conversación actual y empezar una nueva** (ventana): lo mismo que `ide chat new`.
- **Nuevo chat** (paleta): empieza otra conversación.
- `handoff.model` y `handoff.effort`: el modelo y el esfuerzo que escriben la memoria.
- `handoff.update`: cuándo se propone actualizarla: `auto` (tras una tarea que cambió ficheros), `siempre` o `nunca`.
- `handoff.maxBytes`: su tamaño máximo (12.000 bytes).
- `chat.turns` y `chat.maxBytes`: cuánta conversación se le pasa al agente (6 turnos y 12.000 bytes como mucho).

## La foto, el diff y el resultado de los tests

Antes de que el agente escriba, IdeS saca una «foto»: guarda en disco una copia de los ficheros cambiados o nuevos (no los que ignora `.gitignore`) y del índice de git. Conserva las cinco últimas.

- **Ver diff / cambios Git** (paleta): el diff lado a lado de lo que cambió; aceptas o descartas por fichero o todo.
- **Crear snapshot Git** (paleta): saca una foto a mano, sin el agente.
- **Verificar delta del agente** (paleta): pasa los tests afectados por lo que cambió el agente.
- `ide descartar [--repo <id>] <fichero>`: deja un fichero como estaba en la última foto.
- `ide descartar --todo`: deja todos los ficheros como estaban.
- `ide verificar [--repo <id>]`: compila y pasa solo los tests afectados por el cambio, sin llamar al agente.
- `ide verificar --no-wait`: si hay otro build en marcha, sale con error en vez de esperar.
- `foto.maxBytes`: tamaño máximo de la foto (200 MB).
- `verificar.timeoutSeg`: tiempo máximo para pasar los tests (600 s).

Lo que dice `ide verificar`:

| Resultado | Significa |
|---|---|
| `VERDE` | Compila y los tests afectados pasan |
| `ROJO` | Algún test falla |
| `NO_COMPILA` o `FALLO_BUILD` | El build no llega a los tests |
| `SIN_TESTS` o `TIEMPO` | No hay tests que pasar, o se acabó el tiempo |

Lo que dice `ide ask --write --test`:

| Resultado | Significa |
|---|---|
| `PASA` | El test que decide pasa después del cambio |
| `NO_PASA` | No pasa; sale el fichero y la línea del fallo |
| `TEST_TOCADO` | El agente cambió el test, así que no vale |
| `TEST_YA_PASA` | El test ya pasaba antes; no se lanza el agente |
| `SIN_TEST` | No se eligió test |

Al tercer intento, IdeS avisa de que hay que replantear la tarea o el test.

## Tareas y Maven

Las tareas son las órdenes de cada repo (build, tests, arrancar el servicio), escritas en su `tareas.properties`. Pasan por una cola: los builds van de uno en uno para no agotar la RAM, IdeS ve los builds de Maven lanzados por fuera, mira qué puertos están ocupados y, al parar una tarea, mata todos sus procesos hijos.

- `ide tasks [<id>]`: lista las tareas del repo.
- `ide run [<id>] <tarea>`: lanza una tarea en la cola.
- `ide run --no-wait`: si hay otro build en marcha, sale con error en vez de esperar.
- `ide run --port-auto`: busca un puerto libre si el suyo está ocupado.
- `ide ps`: las tareas en marcha y los demás procesos Java de la máquina.
- `ide stop <id> <tarea>`: para la tarea y todos sus procesos.
- **Ejecutar build del repo activo** (Ctrl+Shift+B): lanza la tarea `build`.
- **Editar tareas.properties** (paleta): abre las tareas del repo para editarlas.
- **Abrir sección Guardián de JVM** (paleta): abre en el panel lateral la lista de tareas y procesos Java en marcha.
- `jdk.<versión>`: la ruta de un JDK, para que cada repo compile con el suyo.

## Git y entrega

Todo sin modelo. El push y la PR piden el commit de la rama que viste, y se niegan si la rama ha cambiado desde entonces.

- **Antes del push** (vista Entrega): las comprobaciones, con lo que está mal en rojo y enlazado a su línea; debajo, commit, push y PR.
- **PR y checks** (vista Entrega): la PR y sus checks; del que falla, enseña las líneas clave del log.
- `ide prepush <repo>`: las comprobaciones de antes del push: resultado de la última tarea, rama, tests, cobertura, tests desactivados o borrados en el diff, aserciones perdidas, textos prohibidos, versión del `parent` del pom y título de la PR.
- `ide prepush --titulo "<texto>"`: comprueba también el título que vas a poner a la PR.
- `ide prepush --json`: el resultado en JSON.
- `ide commit <repo> -m "<mensaje>" <fichero>...`: commit solo de los ficheros que nombras.
- `ide commit` no acepta `--no-verify`, `-A` ni `--all`: sale con error 2.
- `ide push <repo> --visto <hash>`: push de la rama, solo si sigue en el commit que viste.
- `ide push --remoto <nombre>`: elige el remoto.
- `ide push --confirmar-mal`: hace falta para empujar con alguna comprobación en rojo.
- `ide push` no acepta `--force`, `-f` ni `--force-with-lease`: sale con error 2.
- `ide pr crear <repo> --visto <hash>`: crea la PR, siempre en borrador. Ninguna orden la fusiona.
- `ide pr crear --titulo "<texto>"`: el título de la PR.
- `ide pr crear --cuerpo-fichero <fichero>`: la descripción de la PR, sacada de un fichero.
- `ide pr <repo>`: la PR de la rama y el estado de sus checks.
- `ide pr --json`: lo mismo en JSON.
- `gh.command`: el programa `gh` que se usa para hablar con GitHub.

## Revisión antes del push

Un agente de solo lectura lee lo que va a subir la rama (`<rama.base>...HEAD`) y busca fallos de una lista cerrada de ocho reglas (R1 a R8: configuración, bean o arranque, test que no puede fallar, borrar o mover, lógica sin explicar, error que se pierde, transacción o Batch, otro fallo). Cada hallazgo trae `fichero:línea` y una cita literal; un código sin modelo comprueba que la cita está en ese fichero, y lo que no sale se descarta. Solo avisa: no cambia `ide prepush` ni `ide push`, no escribe en el repo y no llama a `gh`. Se lanza a mano, gasta créditos del modelo y tarda minutos.

- `ide revisar <repo>`: lanza la revisión y espera. Sale con 1 si hay hallazgos, 0 si no hay, 3 si no vale, la pararon o falla por dentro, y 2 si la rechaza antes de llamar al agente (árbol sucio, HEAD suelta, sin base, sin modelo, perfil `agy`, una clave `revision.*` mal escrita…). El 1 es solo para los hallazgos.
- `ide revisar --json`: el resultado en JSON.
- `ide revisar --ultimo`: enseña la última revisión guardada sin lanzar nada; dice si sigue vigente para el HEAD de ahora.
- `revision.model`: el modelo de la revisión. Si está vacío vale `agent.model`; si los dos están vacíos no se lanza.
- `revision.agent`: `copilot` (por defecto) o `claude`; `agy` no vale.
- `revision.effort`: el esfuerzo (`medium` por defecto); escrito y vacío, la llamada no lleva opción de esfuerzo.
- `revision.maxChars`: el tope del diff que se manda (80.000 caracteres); los ficheros que no caben se nombran y la revisión es parcial, aunque el diff entero sea enorme. Solo se rechaza si no cabe ninguno.
- `revision.timeoutSec`: el tiempo máximo de la llamada (600 s).
- `revision.maxCredits`: el tope de créditos de Copilot (`--max-ai-credits`), un número mayor que 0; vacío por defecto, sin tope. Una clave `revision.*` mal escrita rechaza la revisión con su nombre y no afecta a `ide prepush` ni a `ide push`.
- Si mientras corre cambia HEAD, la rama, la rama base (su referencia local), `.git/config`, un gancho de `.git/hooks` o el estado del árbol (con los ficheros nuevos), la revisión no vale y el motivo dice qué cambió. Un push, un fetch (también con etiquetas nuevas), un commit en otra rama, un build o un fichero ignorado no la invalidan.
- La llamada al agente se construye con lista blanca: de `agent.command`, `agent.args.base` y `agent.args.readonly` solo pasan el ejecutable (y los argumentos del lanzador que no son opciones largas), las negaciones de solo lectura (`--deny-tool=…`, `--disable-…`) y el tope de créditos. El resto se quita y el resultado lo dice (`opcionesIgnoradas`; `ide revisar` lo escribe en una línea). Si `agent.args.base` trae `--max-ai-credits N` y no hay `revision.maxCredits`, vale N.

Las reglas de cada repo van en su `.idefalso/pr.properties`:

- `rama.base`: la rama contra la que se abre la PR.
- `ramas.protegidas`: ramas donde no se hace push (`main`, `master`, `development` y `develop` lo son siempre).
- `titulo.marca`: el texto que debe llevar el título de la PR.
- `cobertura.minima.lineas` y `cobertura.minima.ramas`: la cobertura mínima, leída del informe de JaCoCo.
- `marcadores.prohibidos`: el texto que no puede aparecer en el código (una expresión regular).
- `marcadores.carpetas`: las carpetas donde se busca.
- `pom.parent.artefacto` y `pom.parent.minimo`: el `parent` del pom y su versión mínima.
- `checks.esperados`: los checks que debe tener la PR.
- `checks.pista.<check>`: qué hacer si falta ese check.
- `log.lineas.clave`: qué líneas del log de un check en rojo se enseñan.

Una comprobación sin su regla sale «SIN_MEDIR», no «BIEN».

## Sonar

- `ide sonar <repo> <fichero.xlsx>`: lee el Excel del análisis de Sonar, lo agrupa por fichero y por familia de reglas, y avisa si el código cambió después del análisis.
- `ide sonar --json`: lo mismo en JSON.
- Paso **Sonar** (vista Entrega): cargas el Excel y lo ves agrupado, con filtros.
- `sonar.tipos` y `sonar.gravedades`: qué hallazgos entran (por defecto, `BUG` y `VULNERABILITY` de gravedad `BLOCKER`, `CRITICAL` o `MAJOR`).
- `sonar.viejo.porcentaje`: desde qué porcentaje de hallazgos que ya no cuadran con el código se avisa de que el informe está viejo (10 %).
- `sonar.alias.<alias>`: otros nombres para las columnas del Excel.

IdeS no se conecta a Sonar: trabaja con el Excel que cargas.

## Mapa de llamadas

`ide mapa` responde quién llama a qué, sin ventana y sin ejecutar el código. Solo mira `src/main`; las llamadas al JDK y a librerías no salen.

- `ide mapa llamadores <Clase.metodo>`: quién llama al método.
- `ide mapa llamados <Clase.metodo>`: a quién llama el método.
- `ide mapa camino <A> <B>`: la cadena de llamadas más corta de A a B, de 6 saltos como mucho.
- `ide mapa impacto <fichero o Clase.metodo>`: quién lo llama, hasta 2 saltos, y qué tests lo usan.
- `ide mapa ficha --instruccion <fichero>`: un resumen corto del mapa para meter en la pregunta al agente, a partir de una instrucción.
- `ide mapa ficha --presupuesto <tokens>`: el tamaño máximo del resumen (1.000 tokens por defecto).
- `ide mapa ficha --formato f1|f2`: un bloque por método (f1, por defecto) o una llamada por línea (f2).
- `ide mapa --dir <ruta>`: la carpeta del repo (por defecto, la actual).
- `ide mapa --detallado`: añade la firma de cada método.
- `ide mapa --json`: el resultado en JSON.
- `ide mapa --sin-registro`: no apunta la consulta en el registro de uso.

Cada fila es «Clase.metodo/nParams fichero:línea». Un «?» marca un destino dudoso: una interfaz con varias implementaciones o una sobrecarga que no se distingue. Salen 30 resultados como mucho y después «+N más».

## Banco de pruebas

El banco de pruebas sirve para medir si un cambio en cómo se usa el agente (otra guía, otro modelo, otra forma de pedir) mejora de verdad. Convierte commits reales en tareas: el agente recibe el código de antes del commit y tiene que dejarlo pasar los tests que el commit añadió, que el agente no ve. Cada tarea se repite varias veces y se compara con margen de error.

- `ide bench new <repo> --from-commit <sha>`: crea una tarea a partir de un commit y comprueba que sus tests fallan antes del commit y pasan después.
- `ide bench new --bench <banco>`: el banco donde se guarda la tarea.
- `ide bench new --id <id>`: el nombre de la tarea.
- `ide bench new --oracle "<orden>"`: la orden que decide si la tarea está resuelta (por defecto, los tests del commit).
- `ide bench new --instruction "<texto>"`: lo que se le pide al agente.
- `ide bench new --mode agente`: el modo de la tarea (hoy solo existe `agente`).
- `ide bench new --timeout <seg>`: el tiempo máximo de la tarea.
- `ide bench new --oculto`: el agente no ve los tests que deciden.
- `ide bench new --suite "<orden>"`: la orden de la suite completa, para ver si el arreglo rompe otra cosa.
- `ide bench new --suite-modo completa|paquetes`: pasar la suite entera o solo los paquetes tocados.
- `ide bench check <banco>`: cuenta las tareas que valen con los tests ocultos, sin gastar en agentes.
- `ide bench run <banco>`: pasa todas las tareas con el agente, cada una en una copia desechable del repo.
- `ide bench run --agente copilot|claude|agy`: qué agente se prueba.
- `ide bench run --model <modelo>` y `ide bench run --effort <nivel>`: el modelo y el esfuerzo.
- `ide bench run --repeat <k>`: cuántas veces se repite cada tarea.
- `ide bench run --label <etiqueta>`: el nombre de la pasada, para compararla después.
- `ide bench run --preambulo <fichero.md>`: la guía de pasos que recibe el agente.
- `ide bench run --brazos <fichero.properties>`: varias configuraciones a comparar en la misma pasada, alternadas tarea a tarea.
- `ide bench run --tope-usd <x>`: para la pasada si el gasto llega a ese tope.
- `ide bench run --timeout <seg>`: el tiempo máximo de cada ejecución.
- `ide bench run --tareas a,b`: solo esas tareas.
- `ide bench run --tmp-dir <dir>`: la carpeta temporal de cada ejecución.
- `ide bench run --max-tmp-mib <n>`: corta la ejecución si su carpeta temporal pasa de ese tamaño.
- `ide bench run --min-libre-gib <n>`: no empieza si queda menos disco libre.
- `ide bench report <banco>`: acierto, acierto estable en todas las repeticiones (`pass^k`), tokens, tiempos y ejecuciones sospechosas (las que tocaron los tests o el build).
- `ide bench report --compare <a> <b>`: compara dos pasadas tarea a tarea.
- `ide bench report --z <valor>`: la anchura del margen de error (1,96 por defecto).
- `ide bench report --tests-fuertes`: el resultado de los tests escritos por otro modelo.
- `ide bench report --falsos-verdes <etiqueta>`: las ejecuciones que pasan su propio test pero fallan el de verdad.
- `ide bench test-escribir <banco>`: pide a un agente que escriba el test que decide de cada tarea.
- `ide bench test-escribir --agente`, `--model`, `--timeout`, `--tope-usd`, `--tareas` y `--tmp-dir`: como en `ide bench run`.
- `ide bench test-escribir --rehacer`: vuelve a escribir los tests que ya existen.
- `ide bench test-escribir --max-tmp-mib` y `--min-libre-gib`: los mismos límites de disco que en `ide bench run`.
- `ide bench test-validar <banco>`: comprueba esos tests sin gastar tokens.
- `ide bench test-validar --timeout`, `--tareas`, `--tmp-dir`, `--max-tmp-mib` y `--min-libre-gib`: como en `ide bench run`.
- `bench.lanzador`: el lanzador de IdeS que usa el banco.

Una primera pasada:

```sh
./ide.sh repo add mi-repo /ruta/al/repo
./ide.sh bench new mi-repo --from-commit <sha> --bench mi-banco
./ide.sh bench run mi-banco --model <modelo> --repeat 3 --label base
./ide.sh bench report mi-banco
./ide.sh bench report mi-banco --compare base experimento
```

Cada ejecución queda apuntada en `IDEFALSO_HOME/bench/mi-banco/runs/<etiqueta>.jsonl`: si acertó, cuánto tardó, cuánto gastó y si es sospechosa.

## Arranque, lanzadores y configuración

- `ide.sh` (Linux y macOS) e `ide.ps1` (Windows): compilan `src/`, empaquetan el jar y preparan la caché de arranque del JDK cuando cambian las fuentes o el JDK.
- `ide serve`: arranca la ventana en `127.0.0.1` con un enlace de un solo uso.
- `ide serve --open`: además la abre en el navegador.
- `ide serve --aot-train`: prepara la caché de arranque de la ventana (los lanzadores lo hacen solos).
- `ide help`: la lista de órdenes.
- `ide repo add <id> <ruta>`: registra un repo; detecta el `pom.xml`, Spring Boot y el JDK, y crea un `tareas.properties` inicial.
- `ide repo add <id> <ruta> --java-home <ruta>`: fija el JDK del repo.
- `ide repo list`: los repos registrados, con su rama y el tamaño de su memoria.
- `IDEFALSO_HOME`: la carpeta de datos (por defecto `~/.idefalso/`), con `config.properties`.
- `IDEFALSO_JAVA_HOME`: el JDK con el que corre IdeS, si no está en el `PATH`.

## Rutas HTTP

La ventana habla con el proceso Java por HTTP en `127.0.0.1`, con un token de un solo uso. Las 49 rutas son internas de la ventana y están descritas en [api.md](api.md).

## Cómo está hecho

| Técnica | De dónde sale | Por qué aquí |
|---|---|---|
| Java 25 sin dependencias | [OpenJDK JDK 25](https://openjdk.org/projects/jdk/25/), [JEP 458](https://openjdk.org/jeps/458) y los módulos `jdk.compiler` y `jdk.jartool` | Sin permisos de instalación ni red para bajar librerías; la ventana va en HTML, CSS y JS sin librerías |
| Servidor HTTP del JDK con hilos virtuales | [`jdk.httpserver`](https://docs.oracle.com/en/java/javase/25/docs/api/jdk.httpserver/com/sun/net/httpserver/package-summary.html) y [JEP 444](https://openjdk.org/jeps/444); token en la URL, cookie `HttpOnly; SameSite=Strict` y comprobación de `Host` y `Origin`, como Jupyter | Sin frameworks. Se midió que la alternativa reactiva es un 41 % más lenta y usa 9,9 MB más ([B-concurrencia.md](revision/B-concurrencia.md)) |
| Topes de memoria y `SerialGC` | [Recolector serie de HotSpot](https://docs.oracle.com/en/java/javase/25/gctuning/available-collectors.html): `-Xmx48m` la ventana y `-Xmx96m` las órdenes | Cabe en un presupuesto de RAM estricto |
| Caché de arranque del JDK | Project Leyden: [JEP 483](https://openjdk.org/jeps/483), [JEP 514](https://openjdk.org/jeps/514) y [JEP 515](https://openjdk.org/jeps/515) | Arranque más corto |
| Navegación con el analizador de `javac` | [`com.sun.source.tree`](https://docs.oracle.com/en/java/javase/25/docs/api/jdk.compiler/com/sun/source/tree/package-summary.html) | Índice incremental, sin classpath y aunque haya errores de sintaxis |
| Comillas de Windows | [`CommandLineToArgvW`](https://learn.microsoft.com/en-us/windows/win32/api/shellapi/nf-shellapi-commandlinetoargvw) y [`cmd`](https://learn.microsoft.com/en-us/windows-server/administration/windows-commands/cmd) | Rutas con espacios o paréntesis; las preguntas al agente van por la entrada estándar en UTF-8 |
| Filtro de secretos | Propio, en [SecretRedactor.java](../src/ide/SecretRedactor.java) | Tapa secretos antes de enviar y antes de guardar |
| Cola de builds y vigilancia de puertos | Como `pueue` o `task-spooler`, en [JvmLock.java](../src/ide/JvmLock.java), [PortInspector.java](../src/ide/PortInspector.java) y [ProcessInspector.java](../src/ide/ProcessInspector.java) | Builds de uno en uno; lee `netstat` sin depender del idioma de Windows |
| Banco de tareas desde commits | El método de [SWE-bench](https://arxiv.org/abs/2310.06770) | Tareas reproducibles con commits propios |
| `pass^k` y márgenes de error | [τ-bench](https://arxiv.org/abs/2406.12045) y [Miller 2024](https://arxiv.org/abs/2411.00640) | Mide si el agente acierta siempre, no solo una vez, y compara por parejas sobre las mismas tareas |
| Ejecuciones sospechosas | [SWE-Bench+](https://arxiv.org/abs/2410.06992) | Marca la ejecución si el agente tocó los tests o el build |
