# IdeS

**IdeS pasa tu test antes y después de que el agente de IA cambie el código, te enseña el diff y nunca hace push sin tu clic.**

IdeS es una ventana en el navegador, y una línea de órdenes, donde GitHub Copilot CLI trabaja en tus repos Maven y Spring con una red de seguridad. No sustituye a IntelliJ: el editor es básico. Es para equipos con poca memoria, como un portátil de 8 GB o un escritorio remoto, donde un IDE completo, Maven y los tests no caben a la vez.

¿Por qué no basta con Copilot CLI en una terminal y tu IDE al lado? Porque nadie comprueba que el cambio pase el test, que el agente no haya tocado ese test ni que no haga push. Y el IDE se come la RAM.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/img/ventana-oscuro.png">
  <img alt="La ventana de IdeS: el editor Java en el centro, el chat con el agente a la derecha y, abajo, el resultado de los tests" src="docs/img/ventana-claro.png">
</picture>

*La ventana con el repo de ejemplo `facturas`: el editor, el chat con el agente y, abajo, el resultado de los tests. La cifra «RAM» de la barra de abajo es la memoria de todo el ordenador, no la de IdeS.*

> **Estado:** probado en Linux, con programas falsos en lugar de Copilot y de GitHub. Con Copilot real y en Windows, todavía sin probar ([detalle](#probado-y-sin-probar)).

**Índice:** [Pruébalo](#pruébalo-en-5-minutos) · [Palabras de la ventana](#palabras-de-la-ventana) · [El test manda](#el-test-manda) · [Menos tokens](#gasta-menos-tokens) · [Memoria del repo](#memoria-del-repo) · [Sonar](#sonar) · [Paso a paso](#paso-a-paso) · [Más funciones](#más-funciones) · [Lo que pesa](#lo-que-pesa) · [Probado](#probado-y-sin-probar)

## Pruébalo en 5 minutos

Necesitas:

- **Un JDK 25 completo** (no basta un JRE, porque IdeS se compila con el compilador del JDK), en el `PATH` o en la variable `IDEFALSO_JAVA_HOME`. Por ejemplo, [Eclipse Temurin](https://adoptium.net/).
- **git** y **Maven** (`mvn`) en el `PATH`. Solo Maven, no Gradle.
- **GitHub Copilot CLI** (`copilot`) con tu sesión iniciada, solo para hablar con el agente.

Con el repo de ejemplo de las capturas, `facturas` (inventado, sin datos reales):

```sh
git clone https://github.com/Jorge-GD/IdeS.git && cd IdeS
cp -r tests/fixtures/facturas ~/facturas
git -C ~/facturas init -q -b main && git -C ~/facturas add . && git -C ~/facturas commit -qm inicio
./ide.sh repo add facturas ~/facturas
./ide.sh serve --open
```

- `repo add` registra la carpeta con un nombre, detecta el `pom.xml`, Spring Boot y la versión de Java, y le crea un `tareas.properties`.
- `tareas.properties` guarda las órdenes del repo para compilar, pasar tests y arrancar. Por defecto usan `mvn`; si tu repo usa `./mvnw`, cámbialas ahí.
- `serve` compila IdeS la primera vez y escribe en la terminal un enlace como `http://127.0.0.1:<puerto>/?token=…`. Con `--open` lo abre en el navegador; si no, cópialo. El enlace es de un solo uso: solo tu navegador queda dentro.
- La primera compilación de `facturas` descarga Spring Boot y JUnit (unos 50 MB), así que necesita internet. Trae un test en rojo a propósito: `ServicioFacturacionTest#reintenta`.

**Sin Copilot** puedes probar la navegación, el mapa de llamadas, pasar los tests, el diff de tus propios cambios y las comprobaciones de antes del push. **Con Copilot**, además, el chat y el arreglo con el test que decide.

En este README, `ide` es `./ide.sh`. Para escribir solo `ide`, añade un alias: `alias ide="$HOME/IdeS/ide.sh"`. En Windows el lanzador es `ide.ps1` (`powershell -NoProfile -ExecutionPolicy Bypass -File ide.ps1 serve --open`): está escrito, pero sin probar en Windows. El código y las variables usan aún el nombre interno IdeFalso.

## Palabras de la ventana

| En la ventana | Qué significa |
|---|---|
| Foto | La copia de lo que el agente va a tocar, guardada antes de que escriba. «Descartar» vuelve a ella |
| Escritura | La casilla que deja al agente cambiar ficheros. Sin ella, solo lee |
| Test que decide | El test que tiene que pasar para dar la tarea por buena |
| Skill | La guía de pasos que recibe el agente |
| Handoff | La memoria del repo, un fichero corto que el agente lee al empezar |
| Veredicto | El resultado de pasar los tests afectados por el cambio: VERDE si pasan, ROJO si alguno falla |
| BIEN / MAL / SIN MEDIR | El resultado de cada comprobación de antes del push. SIN MEDIR es que falta su regla o su informe, y nunca cuenta como BIEN |
| No cuadra | Un hallazgo de Sonar que ya no coincide con el código actual |
| Entrega | La vista con las comprobaciones, el commit, el push, la PR y Sonar |

## El test manda

IdeS aplica TDD con el agente: primero un test que falla y después el código que lo hace pasar. El test lo pasa IdeS, no el agente.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/img/arreglar-oscuro.png">
  <img alt="La tarjeta «Pasa el test que decide» tras una tarea de escritura, con el aviso de una clase nueva sin test" src="docs/img/arreglar-claro.png">
</picture>

1. **Escribes la tarea, marcas «Escritura» y pones el test que decide**: una clase o un método de test que ya exista. Lo escribes tú, o se lo pides antes al agente como tarea aparte y lo revisas.
2. **IdeS pasa el test antes de lanzar al agente.** Tiene que fallar. Si ya pasa, la tarjeta dice «El test ya pasaba» y el agente no se lanza: no gastas tokens.
3. **IdeS saca la foto y el agente cambia el código.** El agente ve el test, pero no lo ejecuta: por defecto no tiene terminal.
4. **IdeS pasa el test otra vez y mira que el agente no lo haya tocado.** La tarjeta dice «Pasa el test que decide» (VERDE), «No pasa el test que decide» (ROJO, con el fichero y la línea) o «El test ha cambiado», que no vale.
5. **Si no pasa, pulsas «Reintentar con el fallo».** El agente recibe la misma tarea, el mismo test y las líneas clave del fallo. Al tercer intento, IdeS avisa de que toca replantear la tarea o el test.

¿Una función que aún no existe? Escribe el test que la llama. Como no compila, cuenta como fallo, y el agente crea el código hasta que compile y pase.

«Pasa el test que decide» dice solo eso. El resto lo miras tú en el diff y en las comprobaciones de antes del push.

## Gasta menos tokens

Cada técnica se midió repitiendo las mismas tareas con ella y sin ella: 15 commits reales de dos proyectos Spring de código abierto, 3 veces cada uno (45 ejecuciones). Se midió con Claude Code y su modelo Haiku, porque es lo que se podía lanzar cientos de veces; con Copilot se medirá con el mismo banco de pruebas. En esas medidas el agente sí podía pasar los tests él mismo.

| Técnica | Qué se mide | Sin ella | Con ella |
|---|---|---|---|
| El test a la vista | Ejecuciones resueltas | 35 de 45 | 45 de 45 |
| El test a la vista | Tokens | 100 % | 84 % |
| El test a la vista | Dinero | 100 % | 90 % |
| La guía de pasos | Tokens | 100 % | 80 % |
| La guía de pasos | Dinero | 100 % | 85 % |
| La guía de pasos | Ejecuciones en que el agente tocó tests o build | 32 de 45 | 0 de 45 |

- **El test a la vista** es darle al agente el test que debe pasar. Esto significa que resolvió las 15 tareas en las 3 repeticiones, frente a 10 fallos sin él. No es que acierte siempre: con tan pocas tareas, la mejora real está, con un 95 % de seguridad, entre 1 y 43 puntos. Y gastó entre un 10 % y un 16 % menos ([medida](docs/revision/a1a-test-visto.md)).
- **La guía de pasos** (la skill `java-arreglar-v2`) le dice cómo trabajar: leer solo lo implicado, tocar solo `src/main` y cambiar de enfoque tras tres intentos fallidos en vez de rendirse. Esto significa un 20 % menos de tokens con el mismo acierto, y que dejó de tocar los tests para que pasaran ([medida](docs/revision/m1-spring.md)). En otro proyecto, jsoup, el dinero bajó un 29 % ([medida](docs/revision/a0e-skill-v2.md)), aunque ahí la guía se ajustó con esas mismas tareas.
- **Sin modelo:** pasar los tests, las comprobaciones de antes del push y Sonar no gastan tokens.

**Lo que no funcionó**, medido igual: darle al agente el mapa de llamadas como herramienta (gastó un 16 % más sin acertar más) y pedirle que primero reproduzca el fallo con un test (un 28 % más, sin acertar más). Esas y las demás pruebas están en [probado.tsv](docs/revision/probado.tsv).

## Memoria del repo

Sin memoria, cada sesión con el agente empieza de cero: vuelves a explicarle el repo, las decisiones y las trampas. El handoff es un fichero corto por repo con eso: qué es, en qué estado está, decisiones, trampas, siguiente paso y registro.

- El agente lo lee al empezar cada pregunta.
- Al acabar una tarea que cambió ficheros, el agente propone qué añadir.
- IdeS comprueba la propuesta sin IA y te la enseña como un diff. Solo se guarda si la apruebas.

Cuánto ahorra en tokens está aún sin medir. Los límites y las órdenes están en [la lista completa](docs/funcionalidades.md#memoria-del-repo-y-conversación).

## Sonar

Cargas el Excel que exportas de Sonar y lo ves agrupado por fichero o por familia (los hallazgos con el mismo mensaje), con filtros. Trabaja con el fichero que ya tienes: no necesita token ni acceso a la API de Sonar.

Si el código cambió después del análisis, algunos hallazgos ya no cuadran: el fichero ya no está, la línea no existe o no contiene lo que nombra el mensaje. IdeS los cuenta y, si pasan del 10 %, avisa de que el informe está viejo.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/img/sonar-oscuro.png">
  <img alt="El informe de Sonar agrupado por fichero, con el aviso de informe viejo" src="docs/img/sonar-claro.png">
</picture>

## Paso a paso

1. **Pides el cambio** y el test decide ([cómo](#el-test-manda)).
2. **Revisas el diff** lado a lado y aceptas o descartas cada fichero, o todo.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/img/diff-oscuro.png">
  <img alt="El diff lado a lado de lo que cambió el agente, con aceptar y descartar por fichero" src="docs/img/diff-claro.png">
</picture>

3. **Antes del push**, en la vista Entrega, sin modelo. Lo que está MAL te lleva a la línea:
   - **Veredicto de la última tarea:** VERDE y posterior a tu última edición.
   - **Rama y árbol:** sin cambios sin commit y fuera de una rama protegida (`main`, `master`, `develop`…).
   - **Tests:** los últimos informes de tests no tienen fallos y no son más viejos que el código.
   - **Cobertura:** llega al mínimo que fijes, según JaCoCo.
   - **Tests quitados o apagados:** el diff no desactiva tests, no quita asserts y no borra tests.
   - **Marcadores prohibidos:** no aparece en el código el texto que prohíbas.
   - **Parent del pom:** su versión llega a la mínima que fijes.
   - **Título de la PR:** lleva la marca que pidas.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/img/antes-del-push-oscuro.png">
  <img alt="Las comprobaciones antes del push, con las que están mal en rojo, y las secciones de commit, push y PR" src="docs/img/antes-del-push-claro.png">
</picture>

4. **Commit y push, con un clic cada uno.** El commit lleva solo los ficheros que marcas. El push nunca fuerza, no va a una rama protegida, te pide confirmar si hay algo en MAL y se niega si la rama tiene commits que no estaban cuando la revisaste (por ejemplo, uno hecho desde otra terminal).
5. **PR en borrador.** IdeS nunca la fusiona.
6. **Checks de la PR:** del que falla ves solo las líneas clave de su log.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/img/pr-checks-oscuro.png">
  <img alt="La PR en borrador y un check en rojo con las líneas clave de su log" src="docs/img/pr-checks-claro.png">
</picture>

El agente no participa en la entrega. Por defecto, IdeS lanza Copilot con permisos que le niegan la terminal y le prohíben `git push`, `ide commit`, `ide push` e `ide pr` ([el perfil](src/ide/AgentProfile.java)); esos permisos están sin probar con Copilot real.

## Más funciones

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/img/navegacion-oscuro.png">
  <img alt="La paleta con los usos de un método" src="docs/img/navegacion-claro.png">
</picture>

- **Navegar:** ir a la definición (F12), buscar usos (Shift+F12) y una paleta (Ctrl+K) para ficheros, clases, métodos, líneas y texto. Funciona sin compilar y aunque el fichero tenga errores.
- **Mapa de llamadas** (Alt+M): para ti, no para el agente. Quién llama a un método, a quién llama, qué tests lo cubren y qué puede romper un cambio.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/img/mapa-oscuro.png">
  <img alt="El mapa de llamadas de un método: quién lo llama, a quién llama, su impacto y los tests afectados" src="docs/img/mapa-claro.png">
</picture>

- **Tareas y Maven:** los builds van de uno en uno para no agotar la RAM y, al parar una tarea, se cierran todos sus procesos.
- **Filtro de secretos:** antes de enviar nada al agente, IdeS tapa por patrones claves privadas, cabeceras de autorización, tokens conocidos, contraseñas e IP privadas. Tapa lo que reconoce, no todo.
- **Línea de órdenes:** todo sin ventana, con salida JSON. Incluye el banco de pruebas (`ide bench`), que convierte commits reales en tareas para medir cambios como los de arriba.

<details>
<summary><b>Las órdenes principales</b></summary>

| Orden | Qué hace |
|---|---|
| `ide ask <id> "<tarea>"` | Pregunta al agente, en solo lectura |
| `ide ask <id> "<tarea>" --write --test <Test>` | El agente arregla hasta que pase el test |
| `ide verificar` | Pasa los tests afectados por el cambio |
| `ide descartar --todo` | Deja el código como estaba en la foto |
| `ide prepush <repo>` | Las comprobaciones de antes del push |
| `ide revisar <repo>` | Un agente de solo lectura revisa lo que sube la rama; solo avisa |
| `ide commit`, `ide push`, `ide pr crear` | Commit, push y PR en borrador |
| `ide sonar <repo> <fichero.xlsx>` | El informe de Sonar |
| `ide mapa llamadores <Clase.metodo>` | Quién llama a un método |

</details>

Todas las funciones, órdenes y ajustes: **[docs/funcionalidades.md](docs/funcionalidades.md)**.

## Lo que pesa

- **Sin librerías:** solo el JDK; para tus repos, además, git y Maven.
- **Tamaño:** menos de 1 MB, y unos 30 MB más que genera la primera vez para arrancar antes.
- **Arranque:** la ventana está lista al instante (40 milisegundos).
- **Memoria:** unos 50 MB en reposo y unos 90 MB tras una sesión de trabajo, sin contar la pestaña del navegador.

Medido en Linux; en Windows, sin medir ([la medida](docs/revision/p2-peso-medida.md)).

## Probado y sin probar

**Probado en Linux:** la ventana, la línea de órdenes y el núcleo, con las baterías de tests en verde; Maven real, y agentes reales en el banco de pruebas (Claude Code y otro agente de línea de órdenes).

**Sin probar todavía:** Copilot CLI real (solo un agente falso), GitHub real (solo un `gh` falso y un remoto local), Windows (el lanzador `ide.ps1` está, sin probar) y un Excel real de Sonar. **Sin construir:** que un agente revise el cambio antes del push.

Las capturas usan el repo `facturas`, un agente falso y un `gh` falso.

Los tests del proyecto: `java tests/RunTests.java`, `java tests/NavTests.java` y `node --test tests/web/*.test.js` (con Node.js). La batería del banco de pruebas explica en la cabecera de `tests/BenchEvidenciasTests.java` cómo se corre.

## Más información

- [Todas las funciones](docs/funcionalidades.md), con cada orden, opción y ajuste, y cómo está hecho.
- [Las medidas](docs/revision/), una por informe, y [la investigación publicada](docs/investigacion.md) que hay detrás.
- [Las rutas HTTP](docs/api.md) entre la ventana y el programa Java.

## Autoría y licencia

Lo desarrolla Jorge ([Jorge-GD](https://github.com/Jorge-GD)) con asistencia de IA. Licencia MIT: consulta [LICENSE](LICENSE).
