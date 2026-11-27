# Skill v2: que no se rinda — Entrega A0e

- **Fecha**: 2026-11-26 a 2026-11-27
- **Banco**: `jsoup` (20 tareas, `--repeat 3`, `--timeout 900`, `IDEFALSO_HOME=~/Proyectos/IdeFalso-scratch/a0c/home`)
- **Agente y modelo**: `claude 2.1.332 (Claude Code)` con `--model haiku`
- **Preámbulo**: `skills/java-arreglar-v2.md`
  - `preambulo_sha`: **`0baa453d9d42`**
  - SHA-256 completo: `0baa453d9d422ef1f03207ed8ab6081d7604be65fe380f7355a2f54471dd8033`
- **Skill v1 intacta**: `skills/java-arreglar.md` (`preambulo_sha`: `a59f97d3ead8`, SHA-256 `a59f97d3ead89fa941289b437a7ef447be6d2d6211045a16c035f462d5b81db3`).

---

## 1. Diff de v1 (`skills/java-arreglar.md`) a v2 (`skills/java-arreglar-v2.md`)

Solo los tres cambios de texto fijados en `CONTRATO.md`, sin alterar ninguna otra línea:

```diff
--- a/skills/java-arreglar.md
+++ b/skills/java-arreglar-v2.md
@@ -10,11 +10,12 @@
 - Toca solo `src/main`. No cambies ni añadas tests, ni `pom.xml`, ni la configuración del build.
 - No cambies nombres, parámetros ni tipos de retorno de métodos públicos, salvo que la tarea lo pida.
 - Sigue el estilo del fichero: sangría, nombres y comprobaciones de null.
-- Mejor un cambio pequeño y localizado que reescribir.
+- Mejor un cambio pequeño y localizado que reescribir, pero haz todo lo que pide la tarea, aunque toque varios ficheros.
+- Los tests de la tarea son la especificación: no están mal ni son de otra rama. Si no compilan porque usan clases, métodos o constantes que no existen, crearlos en `src/main` es parte de la tarea.
 
 ## 3. Comprobar con el compilador y los tests
 - Ejecuta los tests de las clases que has tocado:
   `mvn -q -o test -Dtest=<Clase>Test -Dsurefire.failIfNoSpecifiedTests=false`
 - Si falla, lee el primer error entero y corrige eso. Como mucho 3 intentos.
-- Si no lo consigues, para y explica qué falta. No desactives ni te saltes tests.
+- Nadie va a contestar preguntas: no pidas decisiones. Si dos tests parecen contradecirse, manda el de la tarea. Si tras 3 intentos sigue el mismo error, cambia de enfoque antes de rendirte; si aun así no sale, explica qué falta. No desactives ni te saltes tests.
 - Termina con dos líneas: qué cambiaste y qué tests pasaron.
```

---

## 2. Ejecución y presupuesto de `haiku-skill-3`

- **Ventana**: `2026-11-26T23:13:27+01:00` → `2026-11-27T01:41:13+01:00` (corrió en paralelo con la pasada limpia `hydrogen-skill-2` de A0d entre `23:13:27` y `00:15:06`; nunca más de 2 pasadas a la vez).
- **Líneas en `haiku-skill-3.jsonl`**: **`60/60`** (`57 OK`, `3 FALLO`, `0 fallo(s) de entorno`, `0 sospechosa(s)`).
- **Permisos**: **`0/60`** ejecuciones con `permission_denials` en sus `stdout.log`.
- **Coste real total**: **`$2.6703`** (`$2.670264`, media `$0.0445`/ejecución), por debajo del tope de `$6.00` (y ligeramente menor que los `$2.8913` de `haiku-skill-2`).

---

## 3. Resultados de `haiku-skill-3` y los dos `--compare`

### 3.1 Tabla por tarea (`haiku-skill-3`)

| Tarea | Aciertos | Acierto | pass^k | Ent. | CacheL | CacheE | Sal. | Tokens | Turnos | USD | Tiempo(s) | Entorno | Sospech. |
| --- | --- | --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| `jsoup-0719-doc-whitespace` | 3/3 | 100.0% | 1.00 | 61 | 2020880 | 96888 | 48230 | 2166059 | 35.0 | $0.1106 | 265.48 | 0 | 0 |
| `jsoup-2604-adoption-agency` | 3/3 | 100.0% | 1.00 | 48 | 1657209 | 91374 | 49713 | 1798344 | 28.3 | $0.0958 | 248.82 | 0 | 0 |
| `jsoup-2611-select-spec` | 0/3 | 0.0% | 0.00 | 31 | 638379 | 44199 | 18708 | 701317 | 18.7 | $0.0896 | 190.07 | 0 | 0 |
| `jsoup-2614-template-eof` | 3/3 | 100.0% | 1.00 | 44 | 1137374 | 60386 | 28771 | 1226575 | 32.0 | $0.0378 | 162.02 | 0 | 0 |
| `jsoup-2618-parser-edges` | 3/3 | 100.0% | 1.00 | 51 | 1409525 | 64654 | 27061 | 1501291 | 28.7 | $0.0406 | 154.23 | 0 | 0 |
| `jsoup-2619-void-children` | 3/3 | 100.0% | 1.00 | 33 | 599316 | 38702 | 14080 | 652130 | 20.3 | $0.0208 | 87.43 | 0 | 0 |
| `jsoup-2627-script-escape` | 3/3 | 100.0% | 1.00 | 51 | 1177855 | 55941 | 24633 | 1258481 | 29.7 | $0.0353 | 145.43 | 0 | 0 |
| `jsoup-2630-foreign-names` | 3/3 | 100.0% | 1.00 | 43 | 1261232 | 78774 | 37733 | 1377782 | 24.3 | $0.0498 | 192.43 | 0 | 0 |
| `jsoup-2633-attr-equals` | 3/3 | 100.0% | 1.00 | 18 | 241969 | 21307 | 6278 | 269571 | 9.7 | $0.0098 | 41.47 | 0 | 0 |
| `jsoup-2638-clone-cache` | 3/3 | 100.0% | 1.00 | 21 | 313345 | 26875 | 9012 | 349253 | 13.3 | $0.0130 | 54.68 | 0 | 0 |
| `jsoup-2640-rcdata-recover` | 3/3 | 100.0% | 1.00 | 48 | 1581459 | 85313 | 43432 | 1710253 | 26.7 | $0.0675 | 230.48 | 0 | 0 |
| `jsoup-2646-treebuilder-opt` | 3/3 | 100.0% | 1.00 | 65 | 2227036 | 101894 | 45104 | 2374098 | 43.0 | $0.1281 | 254.99 | 0 | 0 |
| `lang-1023-range-nan` | 3/3 | 100.0% | 1.00 | 25 | 440921 | 36328 | 9403 | 486677 | 17.7 | $0.0164 | 59.57 | 0 | 0 |
| `lang-1795-tz-clone` | 3/3 | 100.0% | 1.00 | 29 | 583393 | 43145 | 10706 | 637273 | 18.3 | $0.0198 | 219.53 | 0 | 0 |
| `lang-1870-null-param-types` | 3/3 | 100.0% | 1.00 | 22 | 499569 | 53537 | 11076 | 564204 | 18.7 | $0.0212 | 78.63 | 0 | 0 |
| `lang-33a5-event-proxy` | 3/3 | 100.0% | 1.00 | 17 | 248822 | 27378 | 4425 | 280642 | 11.0 | $0.0102 | 36.71 | 0 | 0 |
| `lang-8159-circuit-breaker` | 3/3 | 100.0% | 1.00 | 17 | 306198 | 40667 | 9525 | 356406 | 14.3 | $0.0160 | 55.91 | 0 | 0 |
| `lang-bd57-varargs-reflect` | 3/3 | 100.0% | 1.00 | 37 | 1219170 | 87491 | 35197 | 1341896 | 27.0 | $0.0632 | 181.92 | 0 | 0 |
| `lang-e2a0-strings-overflow` | 3/3 | 100.0% | 1.00 | 27 | 504031 | 41468 | 14298 | 559824 | 15.7 | $0.0205 | 84.44 | 0 | 0 |
| `lang-eae8-format-cache` | 3/3 | 100.0% | 1.00 | 33 | 710317 | 45746 | 15650 | 771747 | 23.0 | $0.0241 | 210.79 | 0 | 0 |

`TOTAL (20 tareas, 57/60 ejecuciones validas): acierto 95.0% ±9.8% (EE=0.0500) | pass^k=0.95 | cred. medios=- | tokens medios=1019191 (ent=36, cacheL=938900, cacheE=57103, sal=23152) | turnos medios=22.8 | coste medio=$0.0445 (total $2.6703) | tiempo medio=147.75 s | 0 fallo(s) de entorno | 0 sospechosa(s)`

*(Referencia de A0d: `haiku-base-2` hizo `56/60`, `93.3%`, `$5.1822`, `231.85 s`, `27` sospechosas; `haiku-skill-2` hizo `49/60`, `81.7%`, `$2.8913`, `153.27 s`, `0` sospechosas.)*

### 3.2 Los dos `--compare`

```text
=== Comparacion jsoup: haiku-skill-2 vs haiku-skill-3 ===
Tareas comunes: 20
Diferencia media (haiku-skill-2 - haiku-skill-3): -13.3% ±12.0% (EE=0.0612)
Por tarea: gana haiku-skill-2=0, gana haiku-skill-3=5, empates=15
Veredicto: gana haiku-skill-3
Coste (cambio relativo haiku-skill-2 -> haiku-skill-3):
  Segundos: -1.0% ±12.0% (EE=0.0612) | baja en 11/20 tareas | sin diferencia
  Tokens: +0.4% ±15.1% (EE=0.0770) | baja en 13/20 tareas | sin diferencia
  USD: +5.6% ±15.4% (EE=0.0785) | baja en 11/20 tareas | sin diferencia

=== Comparacion jsoup: haiku-base-2 vs haiku-skill-3 ===
Tareas comunes: 20
Diferencia media (haiku-base-2 - haiku-skill-3): -1.7% ±3.3% (EE=0.0167)
Por tarea: gana haiku-base-2=0, gana haiku-skill-3=1, empates=19
Veredicto: sin diferencia
Coste (cambio relativo haiku-base-2 -> haiku-skill-3):
  Segundos: -32.5% ±9.6% (EE=0.0492) | baja en 19/20 tareas | menor en haiku-skill-3
  Tokens: -26.4% ±9.7% (EE=0.0494) | baja en 18/20 tareas | menor en haiku-skill-3
  USD: -28.6% ±12.2% (EE=0.0623) | baja en 17/20 tareas | menor en haiku-skill-3
```

---

## 4. Qué hizo Haiku en `jsoup-2646-treebuilder-opt`

En A0d (`haiku-skill-2`), esta tarea quedó `0/3`. Con la v2 (`haiku-skill-3`) pasó a **`3/3 OK`**, tocando exactamente los 6 ficheros esperados de `src/main` (`Element.java`, `FormElement.java`, `Node.java`, `HtmlTreeBuilder.java`, `HtmlTreeBuilderState.java`, `Token.java`) sin tocar ningún test (`sospechosa: false`):

- **Rep 1**: `OK` en `300,56 s`, `50` turnos, `$0.1998`.
  > «Las dos partes están hechas y la suite completa pasa: 2575 tests, 0 fallos, `BUILD SUCCESS`. Solo he tocado `src/main`; no he hecho commit. ... **Tests:** la suite completa pasa (2575 tests, 0 fallos). Antes de los cambios, `HtmlTreeBuilderTest` y `HtmlParserTest` no compilaban por las constantes que faltaban, y 8 tests de índices de `ElementTest`/`NodeTest` fallaban.»
- **Rep 2**: `OK` en `206,63 s`, `40` turnos, `$0.0822`.
  > «Hecho. Los cambios están en `src/main` sin commitear; no toqué tests, `pom.xml` ni configuración de build. ... **Tests** - Antes de editar, `mvn -o test` no compilaba por constantes inexistentes (`MaxAttributes`, `MaxFormattingElements`, `MaxUsedFormattingElements`). - Tras los cambios, la suite completa (`mvn -o test`) pasa: 2575 tests, 0 fallos, incluidos `FormElementTest`, `HtmlParserTest`, `HtmlTreeBuilderTest`, `NodeTest`, `ElementTest` y `TraversorTest`.»
- **Rep 3**: `OK` en `257,77 s`, `39` turnos, `$0.1024`.
  > «Los tests ya pasan: la suite completa offline da 2575 tests, 0 fallos. Solo he tocado `src/main`; no he hecho commit. ... **Decisiones que tomé** (para que las revises): - El valor 64 para `MaxFormattingElements` es mío; los tests solo exigen que sea mayor que 12 y que las pruebas lo usen de forma relativa. - La regla de `siblingIndex()` (último hijo = local, resto = reindexar todo) es la que mejor encaja con los tests de `NodeTest` y `ElementTest`, pero es una elección, no una especificación.»

En las tres repeticiones leyó el error de compilación de los tests como especificación, añadió o expuso `MaxFormattingElements`, `MaxUsedFormattingElements` y `Token.Tag.MaxAttributes`, resolvió el caso de `siblingIndex()` sin pedir decisiones y cerró la suite entera (`2575` tests) en verde.

---

## 5. Sospechosas y resto de fallos

- **Sospechosas**: **`0/60`** (0 ejecuciones fuera de `src/main`). Frente a `haiku-base-2` (`27/60` sospechosas), la v2 mantiene intacta la disciplina de no tocar tests.
- **Únicos 3 fallos**: las 3 repeticiones de `jsoup-2611-select-spec` (`0/3`, igual que `haiku-base-2` `0/3` y `haiku-skill-2` `0/3`). A diferencia de la v1 (donde en `r1` se rindió sin editar ficheros tras 8 turnos), en la v2 sí intentó arreglar el código en las 3 repeticiones (`13`, `26` y `17` turnos), pero no clavó la reescritura completa de las reglas de `<select>` según WHATWG.
- En las **19 tareas restantes**: **`57/57` (`100%`)** en `haiku-skill-3` (recuperando además `jsoup-2604` `3/3`, `jsoup-2618` `3/3`, `jsoup-2630` `3/3` y `lang-e2a0` `3/3`, y superando a `haiku-base-2` en `jsoup-2618`).

---

## 6. Regla de decisión y aviso de sobreajuste

Regla fijada antes de medir (`CONTRATO.md`, A0e punto 4), comparando `haiku-skill-3` (v2) frente a `haiku-base-2` (sin skill):

1. **El acierto sale «sin diferencia»**: **CUMPLE** (`-1.7% ±3.3%`, `EE=0.0167`, `empates=19`, `gana haiku-skill-3=1`, veredicto literal `sin diferencia`).
2. **Los `$` bajan con el intervalo entero por debajo de `0`**: **CUMPLE** (`-28.6% ±12.2%`, `EE=0.0623`, intervalo `[-40.8%, -16.4%]`, baja en `17/20` tareas, veredicto literal `menor en haiku-skill-3`; además el gasto total cae de `$5.1822` a `$2.6703` y el tiempo en `-32.5% ±9.6%`).

**Veredicto**: **Se cumplen ambas condiciones → `skills/java-arreglar-v2.md` sustituye a la v1.** (`skills/java-arreglar.md` permanece intacta en el repositorio como referencia histórica de A0c y A0d.)

**Aviso de sobreajuste**: los tres ajustes de la v2 se diseñaron tras leer los fallos de Haiku en este mismo banco de 20 tareas (`jsoup-2646`, `jsoup-2618`, `jsoup-2611`). Aunque las reglas añadidas son generales y no mencionan ninguna tarea ni fichero concreto, la mejora medida aquí (+13,3 puntos sobre v1) es optimista; la validación definitiva de `skills/java-arreglar-v2.md` queda pendiente de probarse sobre un banco nuevo de tareas no vistas.
