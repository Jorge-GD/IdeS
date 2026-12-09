# M0 · Preflight: ¿el mapa de llamadas ayuda al agente?

- **Fechas:** del 01-12-2026 al 02-12-2026.
- **Contrato:** `CONTRATO.md`, sección «M0 · Preflight». La regla de decisión se fijó antes de medir.
- **Quién lo hizo:**
  - la fase 0 y la fase 1, dos subagentes Sonnet;
  - la verificación, el análisis y este informe, Claude (Opus).
- **Veredicto: no hay ganador.** Ninguna forma de darle el mapa a Haiku cumple la regla, así que **M0 termina aquí y no hay fase 3**.

## 1. Fase 0: la herramienta y el banco

| Pieza | Resultado |
|---|---|
| Tests (master `38d4045`) | RunTests 90/90, NavTests 17/17 y web 12/12 |
| Batería de `ide mapa` frente a los `.class` (`tests/MapaBateria.java`) | jsoup: precisión 98,5 % y exhaustividad 99,0 % (3.516 aristas). commons-lang: 94,7 % y 99,3 % (3.575). Umbral: 90 % y 80 % |
| Tiempo por pregunta, con la JVM | jsoup de 0,6 a 1,5 s. commons-lang de 1,1 a 3,2 s (`impacto` es la más lenta) |
| Tareas que valen con el oráculo oculto (`bench check`) | 13 de 20. 6 no compilan contra la base y 1 agota el tiempo |
| La ficha cubre el fichero cambiado | 13 de 20 tareas. En 6 de jsoup sale vacía, porque la instrucción no nombra código |
| Paso 0: ¿puede el agente ejecutar `ide mapa` en su sandbox? | Haiku sí (1 consulta, 0 denegaciones, 0,014 $). Hydrogen sí, probado el 02-12 (1 consulta) |

## 2. Fase 1: formato de la ficha

- **Montaje:** 40 preguntas generadas desde el grafo × 2 formatos × 3 repeticiones, con Haiku sin herramientas. Detalle en `docs/revision/m0-fase1.md`.

| | F1 (bloque por método) | F2 (`A -> B`) | F1 − F2, pareada |
|---|---|---|---|
| Acierto | 92,5 % ±6,0 | 94,2 % ±7,0 | −1,7 ±5,2 |
| Tokens de entrada | 3.523 | 3.531 | −8 ±29 |

- **Gana F1 por la regla:** empatan en acierto y F1 gasta menos tokens. En la práctica es un empate.
- **Coste:** 0,034 $.
- **Hydrogen:** sin medir. La cuota de agy estaba agotada hasta el 03-12.

## 3. Fase 2: la medida principal

- **Banco `m0`:** las 13 tareas que valen como ocultas (7 de jsoup y 6 de commons-lang), con `oraculo.visible=false`.
- **Montaje:** Haiku (`claude 2.1.333`), 5 brazos alternados, con el orden rotado por tarea y repetición, 3 repeticiones y `--timeout 900`.
- **Volumen:** 195 ejecuciones.
- **Fallos:** 0 de entorno y 0 sospechosas.
- **Coste:** 5,77 $ (el tope era 12 $).
- **Skills:**
  - `mapa-base`, `mapa-prompt` y `mapa-herr` usan la skill v2 (`0baa453d9d42`);
  - `mapa-skill` y `mapa-todo` usan la v2 con el texto del mapa (`d0d145876b60`).

### 3.1 Totales por brazo

| Brazo | Cómo recibe el mapa | Acierto | $ medio | Usa la herramienta | Consultas por ejecución |
|---|---|---|---|---|---|
| `mapa-base` | No lo recibe | 20/39 (51,3 %) | 0,0296 | — | — |
| `mapa-prompt` | La ficha, en el prompt | 22/39 (56,4 %) | 0,0277 | — | — |
| `mapa-herr` | La herramienta, con una línea | 23/39 (59,0 %) | 0,0355 | 17/39 (44 %) | 0,87 |
| `mapa-skill` | La herramienta, explicada en la skill | 22/39 (56,4 %) | 0,0282 | 20/39 (51 %) | 0,79 |
| `mapa-todo` | La ficha y la skill | 22/39 (56,4 %) | 0,0268 | 20/39 (51 %) | 0,79 |

### 3.2 Las cuatro comparaciones fijadas (`--compare mapa-base <brazo> --z 2.5`)

Las cifras son la diferencia del brazo frente a `mapa-base`, con ±2,5·EE (Bonferroni para 4 comparaciones).

| Brazo | Acierto | `suite_pasa` | Tokens | $ | ¿Gana? |
|---|---|---|---|---|---|
| `mapa-prompt` | +5,1 ±12,8 pp, sin diferencia | +2,6 ±11,4 | −3,2 % ±10,7 | −2,5 % ±7,7 | No: los $ no bajan con el intervalo entero por debajo de 0 |
| `mapa-herr` | +7,7 ±10,1 pp, sin diferencia | +5,1 ±8,7 | **+12,6 % ±10,6** | **+16,2 % ±12,5** | No: los $ suben de forma clara |
| `mapa-skill` | +5,1 ±8,7 pp, sin diferencia | +2,6 ±6,4 | +9,2 % ±10,4 | +3,9 % ±13,2 | No |
| `mapa-todo` | +5,1 ±8,7 pp, sin diferencia | +2,6 ±6,4 | +0,4 % ±13,0 | +1,0 % ±12,8 | No |

- **La regla** pedía una de dos cosas:
  - acierto igual o mejor y $ más bajos con el intervalo entero por debajo de 0;
  - acierto más alto con el intervalo entero por encima de 0, sin subir los $.
- **Ningún brazo la cumple.**
- **Los cuatro brazos apuntan en la misma dirección:** de +5 a +8 puntos de acierto. Ninguno sale del ruido, así que eso queda como hipótesis y no como resultado.

### 3.3 Por qué la medida no puede ver diferencias pequeñas

Aciertos por tarea, sobre 3 repeticiones:

| Tarea | base | prompt | herr | skill | todo |
|---|---|---|---|---|---|
| jsoup-2611, 2614, 2630; lang-e2a0 | 0 | 0 | 0 | 0 | 0 |
| jsoup-2627, 2638; lang-33a5, 8159 | 3 | 3 | 3 | 3 | 3 |
| jsoup-2619 | 2 | 3 | 3 | 3 | 3 |
| jsoup-2633 | 1 | 1 | 2 | 1 | 1 |
| lang-1023 | 2 | 3 | 3 | 3 | 3 |
| lang-1870 | 3 | 2 | 3 | 3 | 3 |
| lang-bd57 | 0 | 1 | 0 | 0 | 0 |

- **8 de 13 tareas no discriminan:** salen igual en todos los brazos, con 0/3 o 3/3. Toda la diferencia sale de 5 tareas y de 2 o 3 ejecuciones.
- **El techo no molesta.** Con el oráculo oculto, `mapa-base` acierta el 51 %, frente al 93 % con el oráculo visible en A0d. El acierto sí discrimina; lo que falta son tareas.

### 3.4 Uso de la herramienta

| Brazo | Ejecuciones con uso | Tareas con uso en las 3 repeticiones | Tareas sin uso | Consultas por tipo |
|---|---|---|---|---|
| `mapa-herr` | 17/39 | 2 | 4 | llamadores 22, impacto 11, llamados 1 |
| `mapa-skill` | 20/39 | 1 | 2 | llamadores 26, impacto 4, llamados 1 |
| `mapa-todo` | 20/39 | 4 | 3 | llamadores 23, impacto 8 |

- **Haiku sí usa la herramienta:** del 44 al 51 % de las ejecuciones, por encima del aviso del 30 %.
  - Esto **no repite** el 0 % de harness, medido con Sonnet en tareas con contrato. El usuario pidió el 27-11 no descartar la herramienta por esa medida, y esta medida le da la razón.
- **El uso va a rachas:** pocas tareas la usan en las 3 repeticiones.
- **Con una sola línea en el prompt** (`mapa-herr`), ya la usa el 44 %. Explicarla en la skill sube poco el uso (51 %), pero quita el sobrecoste: +16 % de $ con `mapa-herr` frente a +4 % ±13 con `mapa-skill`.

### 3.5 Anclaje

Acierto según si la ficha cubre el fichero que hay que cambiar:

| Brazo | La ficha cubre (9 tareas) | La ficha no cubre (4 tareas) |
|---|---|---|
| `mapa-base` | 17/27 | 3/12 |
| `mapa-prompt` | 19/27 | 3/12 |
| `mapa-todo` | 19/27 | 3/12 |

- **No hay anclaje.** Cuando la ficha no cubre el sitio, la ficha en el prompt no empeora el acierto (3/12 igual que la base).

### 3.6 `suite_pasa`: un fallo del banco, no del agente

- **Lo que se vio:** 29 ejecuciones pasan el oráculo y rompen la suite. Todas están en lang-8159 (15 de 15) y lang-1023 (14 de 14), y en todos los brazos por igual.
- **La causa:**
  - Corrí la suite completa en el commit origen de 8159, que en esa tarea equivale a la solución de referencia en las condiciones del banco.
  - Falla igual: 9 casos de `FastDatePrinterTimeZonesTest#testCalendarTimezoneRespected`, que espera «MDT» y recibe «MST», en la configuración regional española de la máquina.
  - En 1023 pasa lo mismo: los mismos 9 casos.
  - Es un test de zonas horarias que no tiene nada que ver con las tareas.
- **Por qué no se descontó:** estas tareas se crearon antes de que `bench new` guardara `suite.fallos_conocidos`, así que el banco no podía descontarlos.
- **Sin esas dos tareas, ningún brazo rompe la suite:** ninguna ejecución con el oráculo en verde tiene la suite en rojo.
- **Corrección:** quedan apuntados en `suite.fallos_conocidos` de las dos tareas del banco `m0` para las próximas pasadas.

## 4. Qué se aprende

1. **El grafo es fiable:** 95–99 % frente al bytecode, y rápido (1–3 s). Sirve como base para la parte visual y para M1 (Spring).
2. **Haiku usa la herramienta** cuando se la ofrecen, en la mitad de las ejecuciones. Pero en este banco no se nota en el acierto ni en el coste. Ofrecerla con una sola línea encarece un 16 %.
3. **La ficha en el prompt no hace daño:** no hay anclaje y el coste es el mismo. Tampoco demuestra ayudar.
4. **Para ver efectos de unos 5 puntos hacen falta más tareas que discriminen.** Hoy son 5 de 13. Se apunta como hipótesis para un banco más grande, no como resultado.
5. **Que el oráculo pase no basta, pero aquí no ha hecho falta mirar más allá:** quitado el fallo del banco, ninguna solución con el oráculo en verde rompió la suite.

## 5. Pendiente

- **Hydrogen:** la fase 1 y los brazos `base`, `herr` y `skill` de la fase 2 están preparados (`IdeFalso-scratch/m0/fase1/lanzar-agy.sh` y `m0/fase2/lanzar-hydrogen.sh`). Hydrogen no existe en una máquina Windows con poca RAM, y con Haiku no hay ganador: solo respondería a «¿lo usa otro modelo?».
- **Banco:**
  - guardar en el jsonl qué tests fallan en la suite: hoy no queda rastro y hubo que reproducirlo a mano;
  - que `bench check` calcule `suite.fallos_conocidos` en las tareas antiguas.

## 6. Datos

- **Pasadas:** `IdeFalso-scratch/a0c/home/bench/m0/runs/mapa-*.jsonl`.
- **Análisis:**
  - `IdeFalso-scratch/m0/fase2/analisis/`: `cmp-*.txt` y `report.txt` son de `ide bench report`; `mio.txt` es el recálculo independiente.
  - Las cifras de `--compare` y las del recálculo coinciden.
- **Suite de referencia:** `IdeFalso-scratch/verif-m0/suite8159.log` y `suite1023.log`.
