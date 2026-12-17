# Lo aprendido usando GitHub Copilot CLI

Fecha: 03-12-2026. Proyectos: `scripts-anteriores`, que migra batch de Java 8/11 a 21, y Gary, que automatiza encargos.
Periodo: del 17-11 al 03-12, con cinco batch (B1 a B5) en paralelo.

**Fuentes**
- El código: el detalle con fichero:línea está en `informes/copilot-codigo.md`.
- Las notas del scratch: `TRASPASO.md`, `BACKLOG-revision-30-11.md`, `carriles/INICIO.md` y `carriles/B*/`.
- Las fotos del usuario, ya resumidas en esas notas.

Sin datos reales: ni empresa, ni hosts, ni nombres de batch.

Cada dato lleva entre paréntesis su fuente: (código), (nota, fecha) o (medido, fecha).

---

## 1. Las 12 reglas que copiaría en otro proyecto

| # | Regla | Por qué |
|---|---|---|
| 1 | **Una sola función monta la llamada a Copilot.** Aquí es `Get-ArgsCopilot` en `comun.ps1:278`; en Gary, `run_copilot` en `copilot.py:461`. | Los flags, permisos, modelo, esfuerzo y carpetas se cambian en un sitio. (código) |
| 2 | **El prompt va en un fichero. `-p` solo dice «Lee el fichero X y sigue sus instrucciones».** Gary lo pasa por stdin. | En Windows, cmd.exe corta los saltos de línea y la línea tiene un tope de 32 K. Pegar en consola también falla: `Read-Host` se comió líneas pegadas. (código; nota 01-12) |
| 3 | **Modo desatendido: `-s --allow-all-tools --no-ask-user`, con un `--deny-tool=shell(git push)` fijo.** | Con `-p` no hay nadie que apruebe. Lo que no está permitido o dentro de un `--add-dir` se niega sin preguntar. (código) |
| 4 | **Permisos por perfil, no por texto.** Gary tiene «read» (`--available-tools=view`, sin write, shell ni url, `--disable-builtin-mcps`, `--no-custom-instructions`) y «edit» (write sí; shell y url no). | En Gary, quitar los MCP y las instrucciones ahorra unos 18.000 tokens por llamada. (código) |
| 5 | **Tope de tiempo por llamada. Al pasarlo, se mata el árbol de procesos entero.** Escribe un latido cada minuto. | Aquí son 20 min en los arreglos y 15 en las tareas de lectura. Un Copilot colgado deja procesos hijos vivos. (código) |
| 6 | **Un script valida cada respuesta.** Mira el formato (JSON), que cada cita exista de verdad en el fichero, que compile, que pasen los tests y las puertas del diff (no pueden bajar los asserts ni subir los `@Disabled`). También mira la huella de las carpetas que no debe tocar. | Si falla: un reintento con el motivo y más esfuerzo. Si vuelve a fallar, se deshace el lote y se sigue. (código) |
| 7 | **Clasifica los fallos del entorno: cuota, sesión, red y modelo o esfuerzo rechazado.** No gastan intento. Con la cuota agotada, para la cola entera. | Gary lo hace (`engine/infra.py`). scripts-anteriores lo mete todo en «racha de 6 fallos» y es un hueco. (código) |
| 8 | **Mide el gasto de cada llamada con `--usage-output-file`. Lleva un registro por llamada.** | Así se elige el modelo con datos. Registros: `intentos.tsv` aquí y `registro/AAAA-MM.jsonl` en Gary. (código) |
| 9 | **Tareas pequeñas y cerradas para modelos pequeños.** Un objetivo, una lista cerrada de ficheros, una salida con formato fijo y un ejemplo. | El modelo pequeño acierta en lo cerrado y falla en «lee el repo y explícalo». (plan 17-11) |
| 10 | **Hasta 4 llamadas a la vez, en rondas.** | 4 llamadas a la vez tardaron 41 s, 2,3 veces más rápido que en serie. (medido, 18-11) |
| 11 | **Un Copilot falso en el banco de tests.** Simula cuota agotada, sin sesión, cuelgue con hijos vivos, JSON roto y flag desconocido. | Cada rama de fallo tiene su test sin gastar créditos. (código: `tests/falsos/copilot.ps1`) |
| 12 | **No te creas el «hecho» de Copilot sin una prueba que haya estado en rojo.** | Ver §5: tres veces dio por bueno algo que no arrancaba o no probaba nada. |

---

## 2. Cómo se llama a Copilot en el código

| Qué | Valor | Dónde |
|---|---|---|
| Base de cada llamada | `-p <texto> -s --allow-all-tools --no-ask-user --deny-tool=shell(git push)` | `comun.ps1:16`, `comun.ps1:278` |
| Modelo y esfuerzo | `--model=<id>`, `--effort=<nivel>` (en Gary, `--reasoning-effort`) | `comun.ps1:280-281` |
| Sin las instrucciones del usuario | `--no-custom-instructions` | `comun.ps1:282` |
| Carpetas | Un `--add-dir=<carpeta>` por cada carpeta que exista | `comun.ps1:283` |
| Paso de solo lectura | `--deny-tool=shell(git commit)` y `--deny-tool=write` | `<script anterior>:315-317` |
| Configmap | `--deny-tool=shell`: no ejecuta nada en la terminal | `configmap.ps1:1631` |
| Gasto | `--usage-output-file=<json>` (lee `totalNanoAiu`) | `comun.ps1:772` |
| Tope de créditos | `--max-ai-credits` existe, pero **ninguna llamada real lo usa** (solo la sonda del preflight) | `<script anterior>:958` |
| Si el modelo no admite el esfuerzo | Baja un escalón: max → xhigh → high | `comun.ps1:289` |
| Gary, siempre | `--no-ask-user --no-auto-update --output-format json` | `copilot.py:163-170` |

**Tiempos y reintentos**

| | scripts-anteriores | Gary |
|---|---|---|
| Tope por llamada | 20 min en arreglos; 900 s en tareas; 1.800 s en arneses; **sin tope** en `<script anterior>:374` (hueco) | De 3 a 60 min según el tipo de tarea |
| Reintentos | 3 por lote; 2 por tarea; el segundo lleva el motivo del fallo | Un fallo del entorno no gasta intento; 3 como mucho, con 60 s de espera |
| Racha | 6 fallos seguidos paran la fase («copilot no responde») | La cuota agotada para la cola |

**Esfuerzo por defecto** (código)

| Esfuerzo | Para qué |
|---|---|
| medium | Leer y arreglar |
| high | Redactar, reintentar, planificar, escribir arneses y reparar |
| max | Las dudas |

---

## 3. Modelos, créditos y cuota

**Examen del preflight, en el equipo del trabajo** (medido el 18-11, fotos del usuario). Fue una tarea con respuesta conocida: 36 claves y 2 arreglos.

| Modelo | Esfuerzo | Claves bien | Arreglos | Tiempo | Créditos |
|---|---|---|---|---|---|
| claude-haiku-5.5 | medium | 36/36 | 2/2 | 241 s | 4,118 |
| modelo-medio | medium | 34/36 | 2/2 | 235 s | 1,682 |
| modelo pequeno (*) | medium | 35/36 | 2/2 | 217 s | 1,061 |
| modelo pequeno (*) | high | 35/36 | — | 272 s | 1,277 |
| modelo-medio | high | 33/36 | — | 344 s | 2,596 |

Los créditos están tal como los da el fichero de uso. Lo útil es la proporción: Haiku gastó unas 4 veces lo del modelo pequeno.

(*) modelo pequeno: el modelo pequeño y rápido que eligió el preflight. Su id no se escribe aquí porque es del entorno del trabajo; lo tienes en tu `<script anterior>`.

**Lo que salió de esa tabla y de la cuota**
- **Recomendación:** el modelo pequeno a esfuerzo medio para arreglar, `high` para planificar y Haiku de reserva. Subir el esfuerzo no mejoró los aciertos y gastó más.
- **Los id de modelo van exactos:** el id del modelo pequeno escrito sin uno de sus guiones falla (nota, 18-11). La ayuda de Copilot (`--help`) lista los modelos.
- **Cuota del trabajo: <cifra> créditos al mes.** El 22-11 iban <cifra>, sobre todo por nuestro script. El usuario decidió no recortar el uso de IA por el coste: solo cuenta el tiempo.
- **Las pestañas abiertas de antes enseñan el cupo del mes anterior** (nota, 01-12).

---

## 4. Cómo escribir los textos para Copilot

**Lo que funcionó**
- **Un paso, una tarea cerrada,** con su comprobación final dentro del texto: el comando que tiene que dar verde.
- **Terminar con «¿qué te ha faltado?».** Es la mejor fuente de mejoras de la herramienta. Copilot pidió, por ejemplo:
  - la versión de Spring Boot;
  - la ruta del fichero de estado;
  - el destino del configmap;
  - permiso para `javap` y `jar tf`;
  - el análisis de Sonar actual.
- **Los textos van en un fichero de la rama de GitHub (`<script anterior>`), genéricos y sin datos reales.**
  - `<script anterior>` los lanza en una ventana nueva y guarda el log.
  - El usuario no copia ni pega.
  - Desde el 03-12, `<script anterior>` los lee de GitHub sin `git pull`.
- **Una ventana nueva por paso,** salvo que sea un seguimiento del mismo.
- **Darle el contexto que no puede deducir:** las versiones (Spring Boot), las carpetas y qué lado es el bueno.
- **Sonar:** una sola regla dura, «no cambies la lógica de negocio». Además:
  - recetas por regla;
  - una lista de mensajes que no se mandan al modelo;
  - patrones prohibidos en el diff (`sonar-reglas.ps1`).

**Lo que falló**

| Qué | Qué pasó | Regla |
|---|---|---|
| Un texto que nombra otro texto («sigue con el PROMPT 12») | Copilot no ve ese fichero y se para a preguntar (23-11) | Cada texto es completo |
| Un texto que dice al revés qué lado está roto | Copilot lo pilló, pero perdió tiempo (23-11) | Releer el dato antes de escribirlo |
| «solo lee» en cualquier parte del texto de un paso que escribe | Nuestro script le quitó la escritura y perdió 11 min (02-12) | Solo en pasos que no escriben |
| Sin la versión de Spring Boot | Compiló mal dos veces buscando una clase que cambió de paquete (03-12) | Darle la versión del pom |
| Copilot sin las instrucciones del usuario | Con `-p` no puede leer ficheros fuera de sus carpetas. Reintentó y se paró (02-12) | Añadir esa carpeta, o «si no puedes leerlo, sigue y dilo» |
| Búsqueda en carpetas ignoradas | Respeta `.gitignore`: no encontró la carpeta de la prueba (02-12) | En el texto, la ruta directa |

---

## 5. Lo que Copilot dio por bueno y no lo era

| Fecha | Qué pasó | Qué lo cazó | Regla que salió |
|---|---|---|---|
| 02-12 | B5 tenía los tests, la prueba local y los checks de la PR en verde, y ya estaba junto en `development`. **El jar real no arrancaba**, por tres fallos: el main era web, los listeners estaban duplicados y faltaba un bean con dos bases. | El usuario arrancó el jar en local con Copilot y un SFTP simulado | Un test que arranque el contexto como el main, sin el arnés de pruebas |
| 03-12 | Los tests de arranque nuevos de B1, B2 y B3 pasaban **con el main en modo web**: se construían el arranque a su manera, con `.web(NONE)`. | Mutantes en una copia: meter el fallo a propósito y ver si el test falla | Todo test nuevo que nunca estuvo en rojo se prueba con mutantes |
| 03-12 | B1: el test de arranque tenía el SFTP apagado. Con el SFTP encendido, como en pre, faltaba un bean y el pod no habría arrancado. | La revisión final con Copilot, leyendo | El test de arranque usa los interruptores como en pre |
| 03-12 | B1: un valor fijo en el migrado; el original lo cambiaba en pre. En pre se habrían borrado informes. | La revisión final con Copilot. **Nuestra comprobación sin IA no lo vio**: solo miraba claves con dos valores distintos. | Comparar ajuste a ajuste, con la línea en los dos lados |
| 01-12 | B3: la prueba dio «iguales» con la base vacía, porque los jobs del migrado solo escribían un log. | Contar el trabajo del batch, no solo comparar salidas | «0 distintos» no basta: mirar que el job haga algo |
| 01-12 | Una ventana de Copilot abierta por el usuario en una copia del repo hizo **commit, push y una PR contra main**, aunque el texto decía que no. | El usuario lo vio en GitHub | Una ventana interactiva no lleva nuestros `--deny-tool`: nunca Copilot en una copia con el mismo remoto |
| 02-12 | Copilot cambió el `pom` en la rama de la PR sin pasar la prueba, y `mvn clean verify` falló. | La CI | El código solo se cambia en la carpeta de rescate, con la prueba y el cierre detrás |
| 01-12 | El resumen de la PR decía 171 tests; eran 185. | Revisión | Las cifras salen del log, no de la memoria del modelo |
| 01-12 | Un modelo pequeño haciendo de revisor dio dos falsos positivos. | Revisión | La revisión, con un modelo mayor o con una cita que se compruebe |
| 03-12 | 5 casos distintos falsos: dos pruebas a la vez chocaban en el puerto 8080 de la librería. | Leer la causa: `BindException` | Puerto 0 en pruebas y tests; un fallo por puerto no cuenta |

---

## 6. El flujo con la persona y los tiempos

- **El usuario lanza cada paso y manda una foto del resumen.** Sin foto, ningún paso se da por hecho.
- **Cola «QUÉ TOCA AHORA»** al principio de `<script anterior>`, con dos pasos activos como mucho. Los pasos que solo leen pueden ir a la vez que los que escriben.
- **Herramienta congelada mientras se cierran los batch.** Cada cambio obligaba a hacer `git pull` y a repetir un paso.
- **Tiempos medidos**

  | Qué | Duración |
  |---|---|
  | Un paso con Copilot | De 5 a 58 min |
  | Una prueba completa | De 43 a 77 min |
  | `-Sonar` en B3 | 37 de 47 incidencias en 36 intentos: 110 min de Copilot y 30 de Maven |

- **La pregunta del usuario el 22-11 fue «¿por qué tarda tanto cada fix?»:** unas 4 horas de la foto al push. Lo que más pesa:
  - repetir pruebas completas cuando cambia el código;
  - los pasos que esperan a otro.

---

## 7. Los checks de la CI: Sonar, el Excel, escaner de imagenes y escaner de seguridad

- **Quality:** el build de Maven y el análisis de Sonar, con su quality gate.
- **Security:** la imagen del contenedor, con su análisis de CVE (escaner de imagenes), y escaner de seguridad.
- **Integration**, entre otros.

Todo lo que sigue viene de las notas de los carriles y de las fotos del usuario, del 01-12 al 03-12.

### escaner de seguridad
| Qué pasó | Regla |
|---|---|
| escaner de seguridad **solo se activa si el título de la PR lleva `[escaner-seguridad]`**. Sin esa marca, el check no corre y nadie lo ve (usuario, 03-12). | Ponerlo en el título de cada PR del migrado al abrirla. Que el texto de la PR lo diga. |
| La clave de escaner de seguridad y la de Sonar, el nombre de la tarea de CI y el de la imagen salen del nombre de la carpeta del migrado. Si la carpeta tiene un sufijo que el repo remoto no tiene, salen mal (nota, 01-12). | Tomar el nombre del remoto, no de la carpeta. Está en el backlog. |

### escaner de imagenes y las CVE de la imagen
| Qué pasó | Regla |
|---|---|
| B3: el parent del pom era más viejo que el de la referencia (Spring Boot 3.5 frente a 4). Salieron **46 CVE en el análisis de dependencias y la imagen quedó bloqueada** (01-12). | El parent, el mismo que la referencia. Decidido el 01-12: Spring Boot 4 en todos, con un paso de Copilot en rescate. |
| El primer texto para las CVE subía de versión mayor sin medirlo (01-12). | Se reescribió para arreglar las CVE dependencia a dependencia. Antes del salto a Boot 4, se midió en una copia lo que costaba: 27 ficheros, casi todo imports. |
| Spring Boot 3.5 ya no tiene soporte libre desde el 30-06-2026. | Otro motivo para ir a Boot 4. |
| B5 pasó Sonar, escaner de seguridad y escaner de imagenes en su PR (01-12). | Con el parent de la referencia, la imagen pasa. |

### Sonar y su quality gate
| Qué pasó | Regla |
|---|---|
| Nadie marca falsos positivos en Sonar (usuario, 01-12). | Todo se arregla en el código, con receta por regla. Por ejemplo, S3749: el campo se asigna en el constructor. |
| B1: el check Quality falló con el build y los 185 tests bien. El log tenía 2.387 líneas de ruido. Al final ponía `<check>`, `<check>` y `excepcion-status`: quality gate en rojo y **sin excepción aprobada (excepcion)** (02-12). | Leer esas tres líneas del final, no el log entero. |
| Un arreglo de Sonar creó otro problema: cambiar un enum por switches de 15 casos (para S3749) dio 3 Critical de complejidad en el análisis siguiente (02-12). | Las recetas dicen qué forma usar. Un arreglo de Sonar se mira en el análisis siguiente. |
| Sonar trae reglas de fb-contrib que el IDE no enseña: 12 Bug nuevos tras el push en B1 (02-12). | Hasta que no hay análisis de la PR, no se sabe qué saldrá. |
| La herramienta medía la cobertura solo por líneas. Sonar cuenta líneas y ramas (01-12). | `-Cobertura` sube al 80 % de líneas, que da más del 65 % de Sonar. |

### El Excel de Sonar (.xlsx)
| Qué pasó | Regla |
|---|---|
| El .xlsx tiene que salir del **último análisis de la rama de la PR**. En un Sonar sin ramas, ese análisis aparece como `main` y vale (01-12). | Mirar la fecha del análisis y que la columna Path tenga rutas del migrado. |
| B2 con un .xlsx viejo: 11 h 26 min, 404 resueltas y **86 atascadas**. Las líneas ya no eran las del código: muchas pedían Javadoc que ya estaba puesto (01-12). | Antes de lanzar, comprobar sin IA que cada regla sigue en su línea. Si no cuadra: push, nuevo análisis y .xlsx nuevo. Está en el backlog. |
| Copilot echó en falta el análisis actual para confirmar que un aviso ya no salía. Se fiaba de la lista guardada (01-12). | El script comprueba en el código que la incidencia ya no está, sin volver a pasar Sonar (`Test-SonarSigueAhi`). El análisis de verdad lo da la CI. |
| El orden importa: sin análisis de la PR, no hay .xlsx que valga. | Si la PR ya tiene análisis: `-Sonar`, después la prueba con `-Cobertura`, el cierre y el push. Si no lo tiene: push, análisis, `.xlsx`, `-Sonar` y otro push a la misma rama. |
| El lector no necesita Excel: abre el .xlsx como zip, busca la hoja «Issues Breakdown» y las columnas por nombre y alias. | `Read-SonarXlsx` en `<script anterior>:1628`. |
| B3: `-Sonar` arregló 37 de 47 incidencias en 36 intentos, con 110 min de Copilot y 30 de Maven (01-12). | — |

### Otros tropiezos con la CI
| Qué pasó | Regla |
|---|---|
| B5: el despliegue falló porque el CD del migrado y el del configmap llevaban el **marcador del ID de CI de la plantilla**, que no existe en gestion de versiones (01-12). | Antes de pedir el merge, buscar el marcador en las carpetas de CI y CD y cambiarlo por el ID real. |
| `gh pr checks` en una rama sin checks, como la del configmap, sale con código 1 («no checks reported») (02-12). | Eso no es un fallo. |
| Que los checks estén en verde no basta: B5 los tenía en verde, estaba junto en `development` y su jar no arrancaba (02-12). | Ver §5: un test de arranque real. |
| La PR necesita la revisión del dueño del código, y una PR en borrador no se puede juntar. | El merge no lo hacemos nosotros. |

---

## 8. Huecos conocidos (sin arreglar el 03-12)

| Hueco | Dónde | Arreglo propuesto |
|---|---|---|
| `<script anterior>` no tiene tope de tiempo por llamada | `<script anterior>:374` | El mismo tope que en rescate (20 min) o uno por paso |
| No se distingue cuota, sesión y red | `<script anterior>:463` | Copiar la clasificación de Gary (`engine/infra.py`) |
| Las lecturas de `<script anterior>` corren sin denegar la escritura | `<script anterior>:131` | Perfil «read» como en Gary; hoy solo se detecta después, por la huella |
| `--max-ai-credits` no se usa | todas las llamadas | Ponerlo por tipo de tarea |
| `--add-dir` de la carpeta de la herramienta deja ver los resultados de los otros batch | `<script anterior>:313` | Solo la carpeta de resultados del batch del paso |

---

## 9. Dónde está cada cosa

| Qué | Ruta |
|---|---|
| El repo, público | `Jorge-GD/scripts-anteriores`, rama `feat/<rama anterior>` |
| La llamada a Copilot | `comun.ps1` (`Get-ArgsCopilot`, `Invoke-Proceso`, `Stop-Proceso`) |
| Lotes de arreglo con puertas | `<script anterior>` (`Invoke-Copilot`, `Get-Guardas`, `intentos.tsv`) |
| Tareas pequeñas en paralelo | `<script anterior>` (`Invoke-Llamadas`, `Test-Salida`, `Test-Citas`) y las plantillas en `tareas/*.md` |
| Pasos para la persona | `<script anterior>` y `<script anterior>` |
| Sonar | `<script anterior>:1469-2340` y `sonar-reglas.ps1` |
| Examen de modelos y flags | `<script anterior>` |
| Copilot falso | `tests/falsos/copilot*.ps1` |
| Gary (perfiles, fallos de entorno, registro) | `gary/copilot.py`, `gary/engine/infra.py`, `gary/ledger.py`, `tests/fakes/copilot_fake.py` |
| Inventario con fichero:línea | `scripts-anteriores-scratch/informes/copilot-codigo.md` |
