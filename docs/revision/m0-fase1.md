# Formato de la ficha: F1 frente a F2 — Fase 1 de M0

- **Fecha**: 2026-12-01
- **Pregunta**: ¿qué formato de ficha de `ide mapa` lee mejor un modelo?
  - **F1**: un bloque por método, con «llamado por:» y «llama a:».
  - **F2**: una arista por línea, `A -> B`.
- **Programa**: `tests/MapaFase1.java` (un fichero, sin dependencias). Modos: `test`, `preguntas`, `medir`, `resumen`.
- **Datos**:
  - `ide mapa` de `master` en `38d4045` (clases compiladas con `javac` del JDK `25.0.5.1+2`).
  - `jsoup` en `d90d57521d93` y `commons-lang` en `dfc6c4c946c9` (clones de solo lectura).
  - Semilla fija `20261201` (más el `hashCode` del nombre del repo).
- **Modelo**: `claude 2.1.333 (Claude Code)` con `--model haiku` (`claude-haiku-5-5`).
- **Ficheros**: `docs/revision/m0-fase1/preguntas.jsonl` (40 preguntas con sus dos fichas), `haiku.jsonl` (240 llamadas).
- **Veredicto**: con la regla del contrato gana **F1**, pero por muy poco. El acierto empata y los tokens casi también (§4).

---

## 1. Las 40 preguntas

| Tipo | jsoup | commons-lang | Respuesta |
|---|---:|---:|---|
| `llamadores` (2 a 8 llamadores) | 7 | 7 | el conjunto de `ide mapa llamadores X` |
| `directo` | 7 (4 sí, 3 no) | 6 (3 sí, 3 no) | `si` / `no` |
| `camino2` | 6 (3 sí, 3 no) | 7 (3 sí, 4 no) | `si` / `no` |
| **Total** | **20** | **20** | |

- **De dónde sale cada pregunta**:
  - Candidatos: los métodos declarados en el primer nivel de cada clase de `src/main`, leídos con una expresión regular. Solo dan nombre y aridad.
  - Toda arista sale de `ide mapa` (`llamadores`, `llamados`), sin cálculo aparte. Se descarta cualquier lista con `?` o con «+N más».
  - `directo` sí: B es un llamado de A. `directo` no: B es un llamado de un llamado de A, sin ser llamado directo.
  - `camino2` sí: A→C→B y A no llama a B directamente. `camino2` no: A llega a B en 3 saltos (A→C→D→B) y en ninguno de 2 o menos.
- **La ficha** sale de una instrucción que nombra solo los métodos de la pregunta como `Clase.metodo()`, con `ide mapa ficha --formato f1|f2 --json --sin-registro` y el presupuesto por defecto (1000 tokens).
  - Lleva también un bloque de clase por cada clase nombrada, con sus constantes. Es ruido igual en los dos formatos.
- **Validez** (función `motivoInvalido`, con 9 pruebas): la pregunta vale si, en F1 y en F2, cada lista que hace falta sale entera y coincide con la de `ide mapa`.
  - `llamadores`: los llamadores de X. `directo`: los llamados de A. `camino2`: los llamados de A y los llamadores de B.
  - Sin «+N más», sin nombres con `?`, y en F1 con una sola cabecera por método.
- **Resultado de la validez**:

  | Repo | Borradores con ficha | Válidas | Descartes (por formato y motivo) |
  |---|---:|---:|---|
  | jsoup | 20 | 20 | ninguno |
  | commons-lang | 24 | 20 | F1 cabecera repetida ×2, F1 lista distinta ×2, F2 lista distinta ×2 |

  - Una cabecera repetida en F1 indica dos métodos con la misma etiqueta `Clase.metodo/n` (sobrecargas de la misma aridad o clases con el mismo nombre). No se guardó el detalle de las listas distintas.
  - Ningún borrador se descartó por recorte. Las listas se filtran antes (2 a 8 llamadores, hasta 10 llamados) y caben en el presupuesto. **No se midió ninguna ficha recortada.**
- **Tamaño de la ficha**: F1 717 caracteres de media (máx. 2178) y F2 696 (máx. 1658).

---

## 2. Cómo se mide

- **Comando**: `claude -p --model haiku --output-format json --no-session-persistence --safe-mode --tools ""`.
  - Sin herramientas y desde un directorio vacío, para que no cargue ningún `CLAUDE.md`. El prompt entra por la entrada estándar (`--tools` toma varios valores y se comería el prompt).
  - Con un prompt de una palabra, la entrada ya es de **3051 tokens**: es el sistema de Claude Code. Es igual en las dos ramas.
- **Prompt**, igual en los dos formatos salvo la ficha: «Ficha del grafo de llamadas de un repositorio Java:», la ficha, `Pregunta: …`, «Usa solo la ficha.» y el formato de respuesta.
  - `llamadores`: una línea por método, `Clase.metodo/n`, y nada más. `directo` y `camino2`: solo `si` o `no`.
- **Orden**: por repetición y pregunta, F1 y F2 seguidas. El primero alterna entre preguntas y entre repeticiones: 60 de los 120 pares empiezan por F1.
- **Corrección** (regla literal, fijada antes de medir):
  - `llamadores`: acierta solo si el conjunto es exacto. De cada línea se quitan viñetas, comillas, `**` y el `?`; vale lo que tiene forma `Clase.metodo/n`. Se guardan precisión y exhaustividad.
  - `si`/`no`: acierta si la **primera palabra** de la respuesta es `si`/`sí`/`no` y coincide.
- **Unidad de análisis**: la pregunta (n = 40). Cada pregunta aporta su acierto medio en las 3 repeticiones.
  - `EE = desviación (n−1) / √n` y el intervalo es `±1,96·EE`.
  - La comparación pareada es la media de `acierto F1 − acierto F2` por pregunta, con su EE.
- **Tokens de entrada** = entrada + caché leída + caché escrita.

---

## 3. Resultados con Haiku

- **Gasto real**: **0,0342 $** las 240 llamadas (`total_cost_usd`), 0,00014 $ por llamada. Con las pruebas previas (6 llamadas) suma 0,0363 $. El tope era 1 $.
- **Errores de ejecución**: 0. Todas las llamadas devolvieron respuesta.

### 3.1 Acierto (regla literal)

| Grupo | Preguntas | F1 | F2 | F1 − F2 (pareada, puntos) | Acierto |
|---|---:|---:|---:|---:|---|
| todas | 40 | 92,5 % ± 6,0 | 94,2 % ± 7,0 | −1,7 ± 5,2 | sin diferencia |
| `llamadores` | 14 | 88,1 % ± 14,7 | 85,7 % ± 19,0 | +2,4 ± 10,8 | sin diferencia |
| `directo` | 13 | 97,4 % ± 5,0 | 100,0 % ± 0,0 | −2,6 ± 5,0 | sin diferencia |
| `camino2` | 13 | 92,3 % ± 7,9 | 97,4 % ± 5,0 | −5,1 ± 10,1 | sin diferencia |
| jsoup | 20 | 95,0 % ± 5,4 | 93,3 % ± 10,2 | +1,7 ± 8,8 | sin diferencia |
| commons-lang | 20 | 90,0 % ± 10,7 | 95,0 % ± 9,8 | −5,0 ± 5,4 | sin diferencia |

- **Errores**: F1 falla 9 de 120 llamadas y F2, 7 de 120.
- **Precisión y exhaustividad** en `llamadores`:

  | Formato | Precisión media | Exhaustividad media |
  |---|---:|---:|
  | F1 | 98,2 % | 98,0 % |
  | F2 | 97,9 % | 96,4 % |

- **Preguntas en las que F1 y F2 no aciertan igual** (acierto en 3 repeticiones):

  | Pregunta | Tipo | F1 | F2 | Qué pasó |
  |---|---|---:|---:|---|
  | q01 | `llamadores` | 67 % | 100 % | F1 olvida un llamador (1 vez) |
  | q06 | `llamadores` | 67 % | **0 %** | F2 omite siempre `Attributes.userData/1` (3 de 3), un llamador de la misma clase |
  | q18 | `camino2` | 100 % | 67 % | F2 contesta con un párrafo que acaba en «no» (error de formato) |
  | q20 | `camino2` | 67 % | 100 % | F1 contesta con un párrafo que acaba en «no» (error de formato) |
  | q31 | `directo` | 67 % | 100 % | F1 escribe «Respuesta: **no**» (error de formato) |
  | q34 | `camino2` | 67 % | 100 % | F1 dice `no` cuando hay camino |
  | q36 | `camino2` | 67 % | 100 % | F1 dice `no` cuando hay camino |

### 3.2 Sensibilidad: regla indulgente

Al leer los fallos se vio que 5 de los 9 de F1 y 3 de los 7 de F2 eran de formato, no de lectura. La respuesta correcta iba dentro de un texto más largo.

- **Qué cambia**: se corrige otra vez, sobre las respuestas guardadas, con otra regla. `si`/`no` toma el último `si` o `no` de la respuesta. `llamadores` ignora las líneas que llevan algo que no es una etiqueta (por ejemplo «X es llamado por:», que la regla literal contaba como un llamador falso).
- **Es posterior a la medida.** La regla literal es la fijada antes. La indulgente se usa solo para ver si cambia la conclusión.

| Grupo | Preguntas | F1 | F2 | F1 − F2 (pareada, puntos) | Acierto |
|---|---:|---:|---:|---:|---|
| todas | 40 | 96,7 % ± 3,1 | 96,7 % ± 5,1 | −0,0 ± 4,7 | sin diferencia |
| `llamadores` | 14 | 95,2 % ± 6,3 | 90,5 % ± 14,4 | +4,8 ± 11,6 | sin diferencia |
| `directo` | 13 | 100,0 % ± 0,0 | 100,0 % ± 0,0 | +0,0 ± 0,0 | sin diferencia |
| `camino2` | 13 | 94,9 % ± 6,8 | 100,0 % ± 0,0 | −5,1 ± 6,8 | sin diferencia |

- La conclusión no cambia. Los dos formatos empatan, ahora a 96,7 %.
- Lo que queda son 4 fallos de F1 (q01, q06, q34, q36) y 4 de F2 (q06 ×3, q27).

### 3.3 Tokens y coste

| Formato | Llamadas | Entrada media (tokens) | Salida media (tokens) | Ficha media (caracteres) | Coste total ($) | Coste medio ($) |
|---|---:|---:|---:|---:|---:|---:|
| F1 | 120 | 3523 | 94,9 | 717 | 0,0178 | 0,00015 |
| F2 | 120 | 3531 | 72,3 | 696 | 0,0165 | 0,00014 |

- **Diferencia pareada de entrada**, F1 − F2 por pregunta: **−8,1 ± 29,2 tokens** (EE 14,9). Es ruido.
- F2 tiene menos caracteres pero más tokens: repite el nombre de cada método en cada arista.
- Quitando los 3051 tokens fijos, la ficha con la pregunta pesa unos 470 tokens. La diferencia es un 1,7 %.
- F2 genera un 24 % menos de tokens de salida (72 frente a 95). No entra en la regla.

---

## 4. Ganador

Regla del contrato: gana el de más acierto; si empatan dentro de ±1,96·EE, gana el que gasta menos tokens.

| Paso | Dato | Resultado |
|---|---|---|
| Acierto | F1 − F2 = −1,7 ± 5,2 puntos (literal); −0,0 ± 4,7 (indulgente) | Empate: la diferencia cabe en ±1,96·EE |
| Tokens de entrada | F1 3523 y F2 3531 de media | F1 gasta menos (8 tokens) |
| **Ganador por la regla** | | **F1** |

- **Lo que no dicen los datos**: que F1 sea mejor. Los 8 tokens de ventaja quedan dentro del ruido (−8,1 ± 29,2). En la práctica es un empate.
- **Recomendación**: dejar F1, que ya es el formato por defecto de `ide mapa ficha`. Con estos datos no hay motivo para cambiar a F2.
- **Poder de la medida**: con EE ≈ 2,6 puntos solo se verían diferencias de unos 5 puntos o más, y el acierto está cerca del techo (92 a 97 %).
  - Dentro de ese margen, F2 falla `q06` (los 3 intentos) y F1 falla tres `camino2` una vez cada una. No hay un patrón que aguante la prueba.

---

## 5. Hydrogen (agy): sin probar por la cuota

- Un único intento de `agy` (`--model gemini-4-hydrogen-medium`, desde el directorio vacío) devolvió `RESOURCE_EXHAUSTED (code 429): Individual quota reached` y «Resets in 53h». No se insistió y no se midió nada.
- **No hay `hydrogen.jsonl`.** Todo lo de Hydrogen está sin probar. El modo `medir --agente agy` lee el JSON de `agy` según el error de cuota visto (`status`, `response`, `error`, `usage.input_tokens`, `usage.cache_read_tokens`, `usage.output_tokens`). El formato de una respuesta con éxito es una suposición.
- **Cómo lanzarlo cuando haya cuota**: `~/Proyectos/IdeFalso-scratch/m0/fase1/lanzar-agy.sh [q01,q20]`.
  - Con una lista de preguntas hace la prueba corta. Sin ella, las 240 llamadas. Se puede reanudar: salta lo ya guardado en `hydrogen.jsonl`.
  - Se para en el primer error de `agy` (cuota, permiso denegado o fallo).
  - No usa `--dangerously-skip-permissions`. `agy` no tiene un interruptor para quitar las herramientas: si pide un permiso en modo `-p`, se deniega y falla. Hay que mirar el primer resultado de la prueba corta antes de lanzar todo.
  - Al final imprime las mismas tablas con `resumen --hydrogen`.

```bash
#!/usr/bin/env bash
set -euo pipefail
export JAVA_HOME=~/Proyectos/IdeFalso-scratch/a0c/jdk/jdk-25.0.5.1+2
export PATH="$JAVA_HOME/bin:$PATH"
CWD=~/Proyectos/IdeFalso-scratch/m0/fase1/cwd
mkdir -p "$CWD"
cd ~/Proyectos/IdeFalso-wt/m0-fase1
java tests/MapaFase1.java medir --agente agy --cwd "$CWD" --repeticiones 3 \
    --preguntas docs/revision/m0-fase1/preguntas.jsonl --salida docs/revision/m0-fase1/hydrogen.jsonl \
    ${1:+--solo "$1"}
java tests/MapaFase1.java resumen --hydrogen docs/revision/m0-fase1/hydrogen.jsonl
```

---

## 6. Pruebas de la lógica pura

- **TDD**: primero las pruebas en rojo y después el código.
  - Primera tanda: 0 de 27 pasaban (`UnsupportedOperationException` en todas las funciones). Tras implementar: 27 de 27.
  - Después, 3 pruebas del prompt y de la regla indulgente, también primero en rojo (error de compilación) y luego en verde.
- **Resultado final**: `java tests/MapaFase1.java test` → **30/30 pruebas pasan**.
- Cubren:
  - normalizar listas y `si`/`no`, con las dos reglas;
  - corregir (precisión y exhaustividad);
  - leer la salida de `ide mapa`;
  - validez de la ficha en F1 y en F2 (completa, «+N más», lista distinta, cabecera repetida, nombre dudoso, arista ya escrita en otro bloque);
  - media, desviación (n−1), EE y diferencia pareada;
  - la regla del ganador;
  - leer el JSON de `claude` (tokens y coste) y el de `agy`;
  - el orden rotado;
  - el prompt (mismo texto salvo la ficha) y el JSON.
- Lo que no tiene prueba: la generación de preguntas, las llamadas a `claude` y el cálculo de las tablas de `resumen`. Se comprobó a mano: el reparto de las 40 preguntas y la lista de fallos, con `jq` sobre los `.jsonl`.

---

## 7. Dos ejemplos (fichas recortadas)

**`q03`, `llamadores`** (jsoup). Pregunta: «¿Qué métodos llaman a `Attributes.comparisonKey/2`?». Respuesta: `Attributes.collectSourceKeys/1` y `Attributes.html/2`. Haiku acertó las 3 veces en los dos formatos.

```text
F1
Attributes.comparisonKey/2 src/main/java/org/jsoup/nodes/Attributes.java:584
  llamado por: Attributes.html/2, Attributes.collectSourceKeys/1
  llama a: Normalizer.asciiLowerCase/1?

F2
Attributes.html/2 -> Attributes.comparisonKey/2
Attributes.collectSourceKeys/1 -> Attributes.comparisonKey/2
Attributes.comparisonKey/2 -> Normalizer.asciiLowerCase/1?
```

**`q18`, `camino2` con respuesta `no`** (jsoup). Pregunta: «¿Hay un camino de llamadas de `Jsoup.isValid/2` a `TreeBuilder.parseFragment/4` de 2 saltos como mucho?». El camino real tiene 3 saltos: `Jsoup.isValid` → `Cleaner.isValidBodyHtml` → `Parser.parseFragment/4` → `TreeBuilder.parseFragment/4`. F1 acertó 3 de 3; F2, 2 de 3 (el fallo es de formato).

```text
F1
Jsoup.isValid/2 src/main/java/org/jsoup/Jsoup.java:434
  llamado por: -
  llama a: Cleaner.isValidBodyHtml/1
TreeBuilder.parseFragment/4 src/main/java/org/jsoup/parser/TreeBuilder.java:87
  llamado por: Parser.parseFragmentInput/3, Parser.parseFragment/3, Parser.parseFragment/4, Parser.parseXmlFragment/2
  llama a: TreeBuilder.initialiseParse/3, TreeBuilder.initialiseParseFragment/1, TreeBuilder.completeParseFragment/0, TreeBuilder.runParser/0

F2
Jsoup.isValid/2 -> Cleaner.isValidBodyHtml/1
Parser.parseFragmentInput/3 -> TreeBuilder.parseFragment/4
Parser.parseFragment/3 -> TreeBuilder.parseFragment/4
Parser.parseFragment/4 -> TreeBuilder.parseFragment/4
Parser.parseXmlFragment/2 -> TreeBuilder.parseFragment/4
TreeBuilder.parseFragment/4 -> TreeBuilder.initialiseParse/3
TreeBuilder.parseFragment/4 -> TreeBuilder.initialiseParseFragment/1
TreeBuilder.parseFragment/4 -> TreeBuilder.completeParseFragment/0
TreeBuilder.parseFragment/4 -> TreeBuilder.runParser/0
```

(Se omiten las cabeceras de clase, que van en las dos fichas.)

---

## 8. Límites y desviaciones del encargo

- **Hydrogen sin medir** (cuota agotada). Solo hay script.
- **Regla indulgente añadida después** de ver los fallos de formato. La conclusión principal usa la literal; la indulgente solo comprueba que no cambia nada.
- **Techo**: preguntas fáciles para Haiku. Las listas se filtran a 2 a 8 llamadores y hasta 10 llamados, así que no hay fichas recortadas. Una pregunta con listas largas, o una ficha con el presupuesto justo, podría separar los formatos.
- **Solo métodos de primer nivel** en las preguntas: la instrucción `Clase.metodo()` no puede nombrar los de clases internas. Sí salen como llamadores (`TypeUtils.GenericArrayTypeImpl.toString/0` en `q34`).
- **Los candidatos salen de una expresión regular** sobre `src/main` (solo nombre y aridad). Un fallo de la expresión solo descarta candidatos: toda arista y toda respuesta salen de `ide mapa`.
- **Ficha con ruido igual en los dos formatos**: el bloque de clase con sus constantes.
- **`camino2` sí** son siempre de 2 saltos exactos. El caso directo (1 salto) no se pregunta como `camino2`.
- **El sistema de Claude Code** pone 3051 tokens fijos en cada llamada. Diluye la diferencia relativa de tokens entre formatos; la diferencia pareada no se ve afectada.
- **Una sola familia de modelos** (Haiku 5.5). El ganador no se extiende a otros modelos sin probarlos.
