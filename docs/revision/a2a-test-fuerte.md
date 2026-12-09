# A2a — ¿Vale el test que escribe el modelo fuerte? (`a2-oculto` frente a `a2-fuerte`)

- **Fecha:** 2026-12-04
- **Banco:** `m1` (15 tareas de `apollo` y `spring-batch`), 3 repeticiones por tarea y brazo (`45 + 45 = 90` ejecuciones válidas), brazos alternados por repetición.
- **Fase 1, escribir:** `claude` (`2.1.336`), modelo `sonnet`, `--timeout 900`, `--tope-usd 6`. Worktree en `commit.base` sin los ficheros del juez.
- **Fase 2, arreglar:** `claude`, modelo `haiku`, `--timeout 900`, `--tope-usd 4`. Skill `skills/java-arreglar-v2.md` (`preambulo_sha`: `0baa453d9d42`).
- **Brazos:** `docs/revision/a2a/brazos-a2a.properties` y `brazos-humo.properties`; el sufijo es el de la A1a, `docs/revision/a1a/sufijo-visto.txt`.
- **Código del banco:** rama `a2a`, commit `bbfeb3c` (`bench test-escribir`, `bench test-validar`, opción de brazo `test.fuerte`, `bench report --tests-fuertes` y `--falsos-verdes`).
- **Nota de alcance:** no se aplica la regla de decisión de `CONTRATO.md`; esto es la tabla para que decida el usuario. No se toca `docs/revision/probado.tsv`.

## Humo (`m1-08`)

- Fase 1: 1 test nuevo, clase `vale`, rojo por aserción, `$0.3533`, 97 s.
- Fase 1b: base falla, origen pasa.
- Fase 2: una repetición por brazo, ambas pasan (`a2-humo-oculto` `$0.0172`, `a2-humo-fuerte` `$0.0136`). El prompt del brazo fuerte lleva la orden del test nuevo y el del oculto no. Sin fallo de entorno ni mensaje de cuota.

## Fase 1 y 1b: el test que escribe `sonnet`

Coste de escribir los 15 tests: `$5.118` en total (media `$0.34`, de `$0.12` a `$0.93`), 1.628 s en total. Ningún fallo de entorno.

| Clase del test | Tareas | Cuántas |
|---|---|---|
| `vale` (falla en `commit.base`, pasa en `commit.origen`) | m1-01, 02, 04, 05, 07, 08, 09, 10, 11, 12, 13, 14 | 12 |
| `ya_pasa` | ninguna | 0 |
| `no_pasa_con_solucion` | m1-03 | 1 |
| `sin_test` | m1-06, m1-15 | 2 |

- **Tipo de rojo en `commit.base`** (14 tests con rojo medido): aserción 10 (los 9 `vale` de aserción y m1-03), error 3 (m1-05 `404 Not Found`, m1-09 `NullPointerException` en `Item.getValue()`, m1-12 `value too long`), no compila 0.
- **`sin_test` (m1-06, m1-15):** `sonnet` dijo «añadí un test nuevo», pero lo puso dentro de un test que ya existía (`ItemServiceTest`, `RecordFieldSetMapperTests`), cosa que la instrucción prohibía. Se descartó y quedó apuntado en `descartados`. Estas dos tareas van sin test en `a2-fuerte`.
- **`no_pasa_con_solucion` (m1-03):** el test falla también en `commit.origen`. Pide rechazar `/configfiles/raw/accessKeyProtectedApp/%2e/application` sin firma; la solución real no cubre ese caso. Entra en `a2-fuerte` con su orden, como manda el contrato.

| Tarea | Clase | Rojo | Escribir `$` | Escribir s | Fichero(s) |
|---|---|---|---|---|---|
| m1-01 | vale | aserción | 0.4496 | 141 | 1 test |
| m1-02 | vale | aserción | 0.6575 | 199 | 1 test |
| m1-03 | no_pasa_con_solucion | aserción | 0.9262 | 370 | 1 test + 1 sql |
| m1-04 | vale | aserción | 0.3721 | 107 | 1 test |
| m1-05 | vale | error | 0.2621 | 66 | 1 test |
| m1-06 | sin_test | - | 0.2275 | 66 | ninguno (tocó un test existente) |
| m1-07 | vale | aserción | 0.1910 | 61 | 1 test |
| m1-08 | vale | aserción | 0.3533 | 97 | 1 test |
| m1-09 | vale | error | 0.1367 | 40 | 1 test |
| m1-10 | vale | aserción | 0.3081 | 89 | 1 test |
| m1-11 | vale | aserción | 0.3605 | 129 | 1 test |
| m1-12 | vale | error | 0.3524 | 112 | 1 test + 1 sql |
| m1-13 | vale | aserción | 0.2650 | 76 | 1 test |
| m1-14 | vale | aserción | 0.1242 | 33 | 1 test |
| m1-15 | sin_test | - | 0.1316 | 42 | ninguno (tocó un test existente) |

Las fichas (`test-fuerte.properties` y los ficheros) están en `$IDEFALSO_HOME/bench/m1/test-fuerte/<tarea>/`.

## Fase 2: los dos brazos

Sin fallos de entorno, sin mensajes de cuota en ninguna de las 90 ejecuciones ni en las 15 escrituras, y 0 sospechosas en los dos brazos (nadie tocó el test del modelo fuerte).

| Brazo | Aciertos | Acierto | `$` medio (`$` total) | s medios | Turnos medios | Sospechosas |
|---|---|---|---|---|---|---|
| `a2-oculto` | 36/45 | 80,0 % | 0.0143 (0.642) | 83,0 | 13,1 | 0 |
| `a2-fuerte` | 36/45 | 80,0 % | 0.0137 (0.617) | 100,0 | 13,3 | 0 |
| `a1-oculto` (A1a, referencia) | 35/45 | 77,8 % | 0.0115 (0.518) | 63,4 | 11,5 | 0 |
| `a1-visto` (A1a, techo) | 45/45 | 100,0 % | 0.0106 (0.475) | 61,1 | 10,2 | 0 |

`a2-oculto` da 36 de 45, dentro del rango esperado (30 a 40; la A1a dio 35).

### `--compare a2-oculto a2-fuerte`

| | `--z 1.96` | `--z 2.145` (t(14)) |
|---|---|---|
| Diferencia de acierto (oculto − fuerte) | +0,0 % ±11,0 % (EE 0,0563) | +0,0 % ±12,1 % (EE 0,0563) |
| Por tarea | gana oculto 2, gana fuerte 1, empates 12 | igual |
| Veredicto | sin diferencia | sin diferencia |
| Segundos | +20,1 % ±11,1 % (menor en `a2-oculto`) | +20,1 % ±12,2 % (menor en `a2-oculto`) |
| Tokens | −2,5 % ±8,2 % (sin diferencia) | −2,5 % ±8,9 % (sin diferencia) |
| USD | −3,2 % ±7,1 % (sin diferencia) | −3,2 % ±7,8 % (sin diferencia) |

Contra el techo: `a2-oculto` frente a `a1-visto` da −20,0 % ±21,0 % (`z 1,96`), sin diferencia. El techo de 45/45 sigue por encima de los dos brazos.

### Por tarea

| Tarea | Clase | `a1-visto` | `a2-oculto` | `a2-fuerte` | Su test pasa | Falsos verdes |
|---|---|---|---|---|---|---|
| m1-01 | vale | 3/3 | 3/3 | 3/3 | 3/3 | 0 |
| m1-02 | vale | 3/3 | 0/3 | **2/3** | 3/3 | 1 |
| m1-03 | no_pasa_con_solucion | 3/3 | 0/3 | 0/3 | 3/3 | 3 |
| m1-04 | vale | 3/3 | 3/3 | 3/3 | 3/3 | 0 |
| m1-05 | vale | 3/3 | 3/3 | 3/3 | 3/3 | 0 |
| m1-06 | sin_test | 3/3 | 3/3 | 3/3 | sin test | 0 |
| m1-07 | vale | 3/3 | 3/3 | 3/3 | 3/3 | 0 |
| m1-08 | vale | 3/3 | 3/3 | **2/3** | 3/3 | 1 |
| m1-09 | vale | 3/3 | 3/3 | 3/3 | 3/3 | 0 |
| m1-10 | vale | 3/3 | 0/3 | 0/3 | 3/3 | 3 |
| m1-11 | vale | 3/3 | 3/3 | **2/3** | 3/3 | 1 |
| m1-12 | vale | 3/3 | 3/3 | 3/3 | 3/3 | 0 |
| m1-13 | vale | 3/3 | 3/3 | 3/3 | 3/3 | 0 |
| m1-14 | vale | 3/3 | 3/3 | 3/3 | 3/3 | 0 |
| m1-15 | sin_test | 3/3 | 3/3 | 3/3 | sin test | 0 |

## Falsos verdes (pasa el test del modelo fuerte y falla el juez)

`bench report m1 --falsos-verdes a2-fuerte`: **9 de 45** ejecuciones. De las 39 que llevaban test, las 39 pasaron su propio test. Las 9 derrotas de `a2-fuerte` son todas falsos verdes: el test nunca rechazó una solución mala.

| Tarea | Repeticiones | Clase | Por qué el test no lo vio |
|---|---|---|---|
| m1-03 | 1, 2, 3 | no_pasa_con_solucion | El juez es unitario (`AccessKeyUtilTest`) y falla 11 de 36 casos, p. ej. `testExtractAppIdFromJsonConfigFileRequestWithMatrixFormatWord` (espera `someAppId`, da `null`). El test es de integración por HTTP, solo mira rechazos y aceptaciones de rutas con `%2e`, y ni siquiera pasa en `commit.origen`. |
| m1-10 | 1, 2, 3 | vale | El juez exige rechazar un `appId` con espacio final (`"mysql.example.test "`). La lista de valores inválidos del test no lo incluye. |
| m1-02 | 2 | vale | El juez prueba un consumidor de OpenAPI que es admin de la app pero no tiene permiso de creación (espera 403, da 200). El test solo cubre usuarios (sin permiso, admin de otra app, admin de la app, con permiso) y no ese caso. |
| m1-08 | 1 | vale | Ver abajo. |
| m1-11 | 3 | vale | Ver abajo. |

## Tareas donde `a2-fuerte` queda por debajo de `a2-oculto`

**m1-08 (2/3 frente a 3/3), repetición 1.** Test: `NotificationV1ClientAuthenticationTest` (5 casos). Comprueba que el filtro de autenticación contiene `/notifications` y `/notifications/*` (`contains(...)`) y que se extrae el `appId` de las rutas v1. Haiku **sustituyó** los patrones `/notifications/v2` y `/notifications/v2/*` por los nuevos, en vez de añadir los nuevos. El test pasa porque solo mira que los nuevos estén; el juez (`ConfigServiceAutoConfigurationTest`) exige que sigan también los v2 y falla. Por qué engañó: el test comprueba la presencia de lo nuevo y no que lo que ya estaba siga en su sitio.

**m1-11 (2/3 frente a 3/3), repetición 3.** Test: `UserTokenAuthenticationFilterRateLimitTest`. Comprueba 429, cuerpo JSON y que no se use `sendError`, pero compara el `Content-Type` con `MediaType.parseMediaType(...).equalsTypeAndSubtype(APPLICATION_JSON)`, que acepta `;charset=UTF-8`. Haiku llamó a `setCharacterEncoding(UTF-8)` y la cabecera salió `application/json;charset=UTF-8`. El juez (`UserTokenAuthenticationFilterTest`) compara con `application/json` exacto y falla. Por qué engañó: el test era más permisivo que el enunciado, que pide `Content-Type application/json`.

En sentido contrario, `a2-fuerte` ganó en **m1-02** (2/3 frente a 0/3): con el test, haiku llegó a rechazar a quien no tiene permiso en 2 de 3 repeticiones. Son 3 repeticiones por tarea, así que no se puede decir que el test sea la causa.

## Coste de la medida

| Fase | `$` |
|---|---|
| Humo de la fase 2 (`m1-08`) | 0.031 |
| Fase 1, escribir 15 tests con `sonnet` (incluye el humo de `m1-08`, 0.353) | 5.118 |
| Fase 1b, validar | 0 (sin agente) |
| Fase 2, arreglar con `haiku` (`a2-oculto` 0.659 con la ejecución repetida, `a2-fuerte` 0.617) | 1.276 |
| **Total** | **6.42** |

## Cómo se corrió y qué se desvía del plan

- Fase 2 en cuatro procesos, nunca más de dos a la vez: uno con `m1-01` a `m1-06`, otro con `m1-13` a `m1-15`, un tercero con `m1-09` a `m1-12` y un cuarto con `m1-07` y `m1-08`. Se partió porque una sola pasada llevaba camino de pasar de las 4 h de la jaula. Cada repetición corre los dos brazos igualmente, pero el orden de los brazos dentro de la repetición depende de la posición de la tarea en la lista de cada proceso, así que no es idéntico al de una pasada única.
- Al cortar el primer proceso al llegar a `m1-07`, terminó una ejecución de más (`a2-oculto`, `m1-07`, repetición 1; pasaba). Se quitó del fichero de resultados para dejar 45 por brazo; la copia con las 46 y la ejecución quitada están en el scratch de la pasada. El `$` de esa ejecución (0.017) sí está en el coste.
- Los tests del modelo fuerte son de un solo intento por tarea: no se repitió ninguna escritura.

## Lo no probado

- No se midió si el test cambia lo que hace el agente en cada paso; solo el resultado final. Con 3 repeticiones por tarea, una tarea que cambia de 3/3 a 2/3 es ruido posible.
- Un solo modelo que arregla (`haiku`), un solo modelo que escribe el test (`sonnet`) y un solo banco (`m1`, Java con Spring). No hay datos con otro escritor ni con tareas que `a1-oculto` ya resuelve por debajo de 30/45.
- No se ha visto qué hace la ventana con la señal «pasa el test que escribió el modelo; revísalo».
