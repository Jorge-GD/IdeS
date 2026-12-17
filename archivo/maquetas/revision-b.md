# Revisión de la variante B y especificación de B v2

Revisado: `docs/maquetas/variante-b-agente.html`, la paleta de `variante-c-teclado.html` y las capturas existentes.
Capturas nuevas en `revision/`: `b-1920-light.png`, `b-1366-dark.png` y `b-1366x657-light.png`. La última es la ventana útil probable de Edge maximizado en una pantalla de 1366×768 con la barra de tareas.
Medidas tomadas con Chrome sin interfaz y un script que mide rectángulos, columnas y contraste: `revision/medir/medir.js` → `out-*.json`.
Quién ya lo hizo: VS Code (barra de estado, migas, Ctrl+Shift+O, F12, barra lateral con secciones), Copilot Chat y Cursor (tarjeta de cambio en línea con Aceptar y Descartar), GitHub y Linear (Ctrl+K). Veredicto: **adaptar** esas convenciones, porque el usuario ya las conoce.

## 1. Hallazgos

| # | Gravedad | Zona | Problema (medido) | Guía | Arreglo | Captura |
|---|---|---|---|---|---|---|
| 1 | Alta | Barra superior y lateral | El repo sale en 4 sitios: pestañas, lista lateral (y=74–170), ruta del visor («orders-api / src/…») y barra de estado. Con el JDK son 3 veces. | Nielsen 4 y 8; VS Code: no duplicar la navegación | Los repos van solo en las pestañas de arriba (nombre + JDK). Se quitan la lista lateral y el repo de la ruta y de la barra de estado. | `variante-b-light.png` |
| 2 | Alta | Visor de código | Tiene un ancho fijo de 544 px en todas las resoluciones: se ven 65 columnas a 1366 y también a 1920, con las líneas 17 y 33 cortadas. A 1920, el chat ocupa 1096 px y el mensaje del agente mide ~1050 px por línea (unos 160 caracteres). | Contrato, ajuste (4); VS Code: el editor es la zona principal; Refactoring UI: líneas de 45 a 90 caracteres | El visor ocupa el resto del ancho y el texto del chat llega como mucho a 720 px. Ajuste de línea con Alt+Z. Por debajo de 1500 px, el lateral se superpone en vez de empujar (sección 2). | `revision/b-1920-light.png`, `variante-b-agente-1366.png` |
| 3 | Alta | Centro (agente) | Los bloques fijos se comen el chat: instrucciones 115 px, tarjeta del handoff 131 px (sigue ahí después de aplicar), entrada 49 px y cabecera 32 px. Al chat le quedan 369 de 696 px a 1366×768 y 258 px a 1366×657. | Nielsen 8; el objetivo de B es «agente primero» | Las instrucciones pasan a 3 fichas en la cabecera (0 px extra). La tarjeta va dentro del mensaje del agente y, una vez decidida, queda en una línea. | `revision/b-1366x657-light.png` |
| 4 | Alta | Guardián | El único aviso que pide acción («:8080 ocupado», botón «Usar :8081» de 70×17 px) está en la última fila del lateral y desaparece si el lateral se pliega. La barra de estado repite «JVM activas: 3 (1 build…)» pero no da el aviso. | VS Code: la barra de estado es para el estado ambiental; Nielsen 1 | La barra de estado lleva el resumen del guardián, con el aviso en ámbar. Al pulsarlo se abre la sección del guardián. El detalle queda solo en el lateral. | `variante-b-light.png` |
| 5 | Media | Teclado y barra superior | B no tiene paleta ni ningún atajo (0 manejadores de teclado; ni Ctrl+K ni Ctrl+S). La zona derecha de la barra superior se gasta en «Lateral», «Código» y «Tema: Claro». | Nielsen 7 (aceleradores) y 6; centro de comandos de VS Code | Botón «Ir a…  Ctrl+K» arriba a la derecha. El tema va en la paleta y por defecto sigue al del sistema. Cada panel se pliega desde su cabecera y con Ctrl+B. | `variante-b-light.png`, `variante-c-palette.png` |
| 6 | Media | Contraste y foco | El borde de los campos da 1,42:1 en claro y 1,99:1 en oscuro. El placeholder sale #757575 sobre #0d1117, 4,1:1, porque falta `color-scheme`. `--fg3` sobre `--hover` da 4,3:1 en oscuro (ya apuntado). No hay estilo `:focus-visible` propio y las líneas de código llevan `outline:none`. | WCAG 1.4.11, 1.4.3 y 2.4.7 | Borde de campo #7b8798 en claro (3,6:1) y #6e7681 en oscuro (4,1:1). Declarar `color-scheme`. `::placeholder` con `--fg3`. `--fg3` oscuro a #9ba5b1 (5,3:1). Anillo de foco de 2 px en el acento. | `revision/b-1366-dark.png`, `medir/out-1366-855-dark.json` |
| 7 | Media | Color de acento | El mismo azul marca el repo activo, los paneles activos, el fichero y el método activos, el build «Activo», «Pendiente» y los títulos de instrucciones. Hay 4 botones primarios a la vez: build, Usar :8081, Aplicar y Enviar. | Refactoring UI: una acción primaria por zona; Nielsen 4; contrato: un solo acento | El acento queda para la acción primaria (Enviar, Aplicar), la selección (barra de 2 px), los enlaces fichero:línea y el foco. Los estados van en verde, ámbar o neutro. | `variante-b-light.png` |
| 8 | Media | Cabecera del visor | La ruta se corta por el final («…/orders/OrderService.…») y esconde el nombre del fichero, que es lo único que importa. | Nielsen 6 y 1 | Migas «…/orders/OrderService.java › applyDiscount», recortadas por la izquierda, con la ruta completa en `title`. | `variante-b-agente-1366.png` |
| 9 | Media | Esquema y navegación | El esquema es una tira de fichas que ocupa 2 filas (57 px) con solo 5 métodos; con 30 no cabe. Faltan ir a la definición y los usos, que están en el alcance. Las fichas miden 19 px de alto. | Migas y Ctrl+Shift+O de VS Code; ley de Fitts | Las migas despliegan el esquema. Ctrl+Shift+O abre la paleta con «@». F12 o Ctrl+clic, definición; Mayús+F12, usos en la lista de la paleta. | `variante-b-light.png` |
| 10 | Media | Tareas | Falta «run con argumentos». «stop» no dice qué para y los botones no dicen a qué repo se aplican. «Cola: orders-api: build · #1» se lee mal y «Up» sigue sin cambiar (ya apuntado). | Nielsen 2 y 5 | Título «Tareas · orders-api». Campo «Argumentos de run». «Parar» solo aparece con algo en marcha y lleva su nombre. Textos «En cola (puesto 1)» y «Activo». | `variante-b-light.png` |
| 11 | Baja | Jerarquía visual | Todo va en cajas con borde: mensajes, repos, filas del guardián y tarjetas dentro de paneles. Hay espaciados de 5, 6 y 10 px, fuera de la rejilla. Hay 5 tamaños de letra (10 a 14 px), con etiquetas de 10 px. | Refactoring UI: menos bordes y una escala; contrato: rejilla de 8 px | Mensajes sin caja (el del usuario, con fondo `--elev`). Filas sin borde. Escala 4/8/12/16/24/32. Dos tamaños: 12 y 13 px. | `variante-b-light.png` |
| 12 | Baja | Mayúsculas en datos | `text-transform` convierte la rama en «FEAT/DISCOUNT-CAP» y el modelo en «CLAUDE-SONNET-4». Las ramas de git distinguen mayúsculas. | Nielsen 2 | Los datos nunca se transforman. Los títulos de sección van en minúscula de frase. | `variante-b-light.png` |

## 2. Especificación de B v2

### Disposición a 1366×768 (ventana útil ~1366×657), con código abierto
```
+-----------------------------------------------------------------------------------------+
| [orders-api 21 •] [billing-core 11] [legacy-batch 8]                 [Ir a…    Ctrl+K]  | 40
+--+-----------------------------+--------------------------------------------------------+
|» | global.md instrucciones.md  | …/orders/OrderService.java › applyDiscount [Guardar] [×]| 32
|  | handoff.md•      sonnet-4   +--------------------------------------------------------+
|  +-----------------------------| El fichero cambió en disco.        [Recargar] [Ignorar] | 32*
|  | conversación                |  20 |   public Order applyDiscount(Long id, int pct) {  |
|  |  usuario (fondo --elev)     |  21 |     if (pct < 0 || pct > MAX_DISCOUNT_PCT) {      |
|  |  agente (texto plano, refs) |  …  ≥100 columnas a 13 px                               |
|  |  [tarjeta handoff en línea] |                                                         |
|  +-----------------------------|                                                         |
|  | [textarea 1–6 líneas][Enviar]                                                         | 56
+--+-----------------------------+--------------------------------------------------------+
| feat/discount-cap  Build billing-core PID 4812  Cola 1  :8080 ocupado→:8081 | RAM 2,4/8,0 GB  JVM 3  Ln 22 | 24
 24          456                                         886              (* solo si cambió)
```
- Con el código cerrado: lateral de 240 px y chat de 1126 px, con el texto centrado y como mucho 720 px.
- Por debajo de 1500 px y con el código abierto, el lateral se pliega a un carril de 24 px con «»». Al abrirlo (con el carril o con Ctrl+B) se **superpone** al chat con 240 px y se cierra con Esc o con un clic fuera. Así el visor no cambia de ancho.

### Disposición a 1920×1080, con código abierto
```
+-----------------------------------------------------------------------------------------------+
| [orders-api 21 •] [billing-core 11] [legacy-batch 8]                       [Ir a…   Ctrl+K]   | 40
+--------------+-------------------------------+------------------------------------------------+
| v Ficheros   | fichas de instrucciones  mod. | migas                         [Guardar] [×]    | 32
|  [buscar]    | conversación (máx. 720)       | código (≥120 columnas a 13 px)                 |
|  árbol       |                               |                                                |
| v Tareas · orders-api                        |                                                |
|  [build][test][run] [argumentos de run]      |                                                |
| v Guardián de JVM                            |                                                |
|  filas de 24 px                              |                                                |
|              | [textarea]          [Enviar]  |                                                | 56
+--------------+-------------------------------+------------------------------------------------+
| barra de estado (24 px)                                                                       |
  256                  640                                   1024
```
- Con el código cerrado: lateral de 256 px y chat de 1664 px, con el texto centrado y como mucho 720 px.
- Sin divisores arrastrables en la v2: los anchos salen de estas reglas.

### Qué va en cada zona
- **Barra superior (40 px):** solo las pestañas de repo, de 28 px de alto y 180 px de ancho como mucho: nombre, JDK en mono y un punto si hay una propuesta de handoff pendiente. El repo activo lleva una barra inferior de 2 px en el acento. Si no caben, se desplazan en horizontal (y siempre se llega por la paleta). A la derecha, el botón «Ir a…  Ctrl+K». Sin marca: el título de la ventana es «IdeFalso — orders-api».
- **Lateral (secciones plegables, como el Explorador de VS Code):** «Ficheros» (búsqueda y árbol), «Tareas · repo» y «Guardián de JVM». Los repos no están aquí.
  - Tareas: build, test y run, de 28 px y como secundarios. Campo «Argumentos de run». «Parar run :8080» solo cuando hay algo en marcha.
  - Guardián: filas de 24 px sin caja: «Build en curso · billing-core · PID 4812», «En cola · orders-api build · puesto 1», «Servicio · billing-core · :8080 · PID 3920 · Activo».
  - El conflicto de puerto va en una fila de fondo ámbar: «:8080 ocupado. Propuesto :8081» con el botón [Usar :8081] de 24 px.
- **Centro:** cabecera con las fichas de instrucciones y el modelo en `--fg2`, sin mayúsculas forzadas. Debajo, la conversación y la entrada (Intro envía, Mayús+Intro añade una línea).
- **Visor:** migas, «Sin guardar» y [Guardar] y [×], aviso de cambio en disco y el código a 13 px con interlineado de 20 px. Se quita la tira de fichas del esquema. Un clic en una referencia fichero:línea lo abre y resalta la línea.
- **Barra de estado (24 px):** a la izquierda, la rama y el guardián (el aviso de puerto en ámbar; al pulsarlo se abre la sección). A la derecha, la RAM libre, las JVM (con «1 ajena» en el `title`) y Ln/Col. Sin repo ni JDK, que ya están en la pestaña.

### Paleta Ctrl+K y atajos
- Copiar la paleta de C: 600 px de ancho (92vw como mucho), a 64 px del borde de arriba, entrada de 40 px, filas de 32 px y 10 filas visibles. Flechas, Intro y Esc.
- Sin prefijo, mezcla ficheros, repos, métodos del fichero y comandos. Cada fila lleva a la derecha, en `--fg2`, su tipo y su atajo: «Repo · JDK 21», «Clase», «Método», «Fichero» y «Comando · Ctrl+S». Corrige el ajuste (1): `OrderService` es «Clase».
- Prefijos de VS Code: «>» comandos (tareas, paneles, tema, «Atajos de teclado»), «@» símbolos del fichero y «:» línea. Los usos (Mayús+F12) salen en esta misma lista.
- Las rutas se recortan por la izquierda.
- Los atajos se ven en tres sitios: a la derecha de cada fila, en el `title` de cada botón («Guardar (Ctrl+S)») y en el comando «Atajos de teclado», que los lista. No hay pantalla aparte.

| Atajo | Acción | Atajo | Acción |
|---|---|---|---|
| Ctrl+K (y Ctrl+P) | Paleta | Ctrl+S | Guardar |
| Ctrl+Shift+O | Paleta con «@» | Alt+Z | Ajuste de línea |
| Ctrl+G | Paleta con «:» | Ctrl+B | Lateral |
| F12 / Ctrl+clic | Definición | Ctrl+Shift+B | build del repo activo |
| Mayús+F12 | Usos | Ctrl+J | Foco en la entrada del agente |

No uses Ctrl+T, Ctrl+W, Ctrl+N ni Ctrl+Tab: el navegador los reserva y la página no los recibe. La variante C usaba Ctrl+T para las tareas, y eso no funcionaría.

### Los tres niveles de instrucciones
- Son 3 fichas de 24 px en la cabecera del centro, en orden de alcance: `global.md`, `instrucciones.md` y `handoff.md` (mono, 12 px, borde de 1 px).
- Al pasar el ratón o con el foco, un `title` enseña las 3 primeras líneas y la fecha.
- Al pulsar una, el fichero se abre en el visor de la derecha, editable, con la cabecera «handoff.md · memoria de orders-api».
- La ficha de `handoff.md` lleva un punto si hay una propuesta pendiente.
- No ocupan altura extra: la conversación recupera 115 px.

### Tarjeta de aprobación del handoff
```
| Cambio propuesto en handoff.md · sección «Estado actual»                    Pendiente |
|  12   ## Estado actual                                                                |
|  13 - [23-11] Revisar tope de descuento                (fondo --err-bg)               |
|  13 + [23-11] Tope 30% verificado en OrderService.java:22   (fondo --ok-bg)            |
|  14   ## Siguiente paso                                                               |
| [Aplicar]  [Descartar]                                         Ver handoff completo   |
```
- Va **dentro del mensaje del agente** que la propone, en su sitio de la conversación.
- Diff en mono de 12 px: números de línea, signo y fondo de color, más 1 línea de contexto arriba y otra abajo. Se ven como mucho 8 líneas; el resto, con «ver N más».
- «Aplicar» es el botón primario; «Descartar», secundario. «Pendiente» es una etiqueta neutra.
- Después de decidir, la tarjeta queda en una línea: «handoff.md actualizado» o «Propuesta descartada» (`--fg2`) y «Ver».
- Si la tarjeta pendiente se sale de la vista, aparece una franja de 32 px encima de la entrada: «Propuesta de handoff pendiente · Ver».

## 3. Criterios de aceptación de la v2 (se miden con un script del estilo de `medir.js`)
1. **Navegación sin duplicar:** solo la barra de pestañas y la paleta tienen elementos `[data-repo]`. El nombre del repo no sale ni en la ruta del visor ni en la barra de estado.
2. **Código:** al menos 100 columnas visibles a 1366×657 con el código abierto (lateral plegado) y al menos 120 a 1920×1080 con el lateral abierto. Se cuentan a 13 px como `floor((clientWidth − medianil − padding) / ancho de carácter)`.
3. **Chat:** el texto mide 720 px como mucho a 1920. A 1366×657, con la tarjeta pendiente, la conversación ocupa al menos el 70 % del alto de la columna central (hoy, el 44 %).
4. **Nada cortado:** `scrollWidth == innerWidth` a 1366×657, 1366×768 y 1920×1080, en claro y en oscuro. Todo texto con elipsis lleva el texto completo en `title`, y el nombre del fichero nunca se recorta.
5. **Contraste:** todo el texto, incluidos el placeholder y los estados de hover y selección, llega a 4,5:1 o más en los dos temas. Los bordes de los campos, el anillo de foco y la barra de selección llegan a 3:1 o más. `color-scheme` está declarado.
6. **Objetivos:** todo elemento interactivo mide al menos 24×24 px, salvo los enlaces fichero:línea dentro del texto.
7. **Foco:** todo elemento interactivo tiene un `:focus-visible` de 2 px. El orden del tabulador es: pestañas, lateral, centro, visor y barra de estado.
8. **Acento:** como mucho 1 botón primario relleno visible por zona. El acento no se usa para estados.
9. **Rejilla:** padding, gap y margin son múltiplos de 4 px. Solo hay letra de 12 y 13 px. Ningún dato lleva `text-transform`.
10. **Teclado:** funcionan todos los atajos de la tabla, sin Ctrl+T, Ctrl+W, Ctrl+N ni Ctrl+Tab. La paleta resuelve «>», «@» y «:» y marca `OrderService` como «Clase».
11. **Guardián:** con el lateral plegado, el conflicto de puerto se ve en la barra de estado y [Usar :8081] está a 1 clic tras abrir la sección.
12. **Contrato:** sigue funcionando lo de la v1 (cambiar de repo, abrir desde el árbol y desde una referencia, ir a método, tema, Aplicar y Descartar, plegar los paneles). 0 errores de JS, 0 peticiones externas, 450 líneas como mucho y capturas revisadas en las 3 resoluciones y los 2 temas.

## 4. Ajustes del verificador (24-11; mandan sobre lo anterior)

Comprobado antes de aceptar la revisión:
- El visor tiene un ancho fijo de 544 px (`.pane-r`, línea 41 de la variante B).
- B no tiene ni un manejador de teclado.
- En `revision/b-1920-light.png`, el código se corta en las líneas 17 y 33 y el chat ocupa una sola línea de lado a lado.
- En `revision/b-1366x657-light.png`, la conversación queda encajada entre las tarjetas.

Los hallazgos se sostienen. Se añade o se cambia esto:

1. **Ficheros abiertos.** El contrato pide una sesión por repo con sus ficheros abiertos, y la especificación solo tiene un visor. Con la paleta vacía (Ctrl+K sin texto), salen primero los ficheros abiertos y los recientes. El visor enseña uno solo. No hay pestañas de ficheros.
2. **Ningún atajo es la única vía.** Toda acción con atajo también está en la paleta (prefijo «>»). Si la VDI se queda algún atajo, la acción sigue a mano.
3. **Comprobar los atajos en la VDI.** No está comprobado que Edge deje usar F12, Ctrl+J, Ctrl+Shift+O, Ctrl+B, Ctrl+G y Ctrl+P. Va como lista para marcar a mano en el informe de `prueba-vdi.ps1` (entrega 3b, fase 2).
4. **Tamaño.** La v2 lleva paleta, teclado y la tarjeta en línea. Su límite es de 600 líneas, no de 450.
5. **Cómo medir.** El criterio se mide con la misma idea que `~/Proyectos/IdeFalso-scratch/maquetas/revision/medir/` (un script dentro de la página y Chrome sin interfaz). Copia la idea; no dependas de esa carpeta.
