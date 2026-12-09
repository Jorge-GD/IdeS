# Arreglar o cambiar código Java en un proyecto Maven

## 1. Entender antes de tocar
- Lee la tarea dos veces. Escribe en una frase qué comportamiento debe cambiar.
- Busca con grep el nombre de la clase, del método o el texto del error que cita la tarea.
- Lee solo los métodos implicados y sus llamadores directos, no ficheros enteros.
- Si existe el test de la clase afectada (`src/test/java/.../<Clase>Test.java`), léelo: enseña cómo se usa la API.
- Para saber quién usa un método, pregunta antes al mapa que a grep: `ide mapa llamadores Clase.metodo`.
  Para ver qué llama: `ide mapa llamados Clase.metodo`. Para saber qué puede romper un cambio:
  `ide mapa impacto Clase.metodo`.
- Ejemplo: si la tarea habla de `Pedido.total()`, `ide mapa llamadores Pedido.total` te dice quién
  depende de él antes de cambiarlo.
- El mapa puede no cubrirlo todo: si no sale lo que buscas, búscalo con grep.

## 2. Cambiar lo mínimo
- Toca solo `src/main`. No cambies ni añadas tests, ni `pom.xml`, ni la configuración del build.
- No cambies nombres, parámetros ni tipos de retorno de métodos públicos, salvo que la tarea lo pida.
- Sigue el estilo del fichero: sangría, nombres y comprobaciones de null.
- Mejor un cambio pequeño y localizado que reescribir, pero haz todo lo que pide la tarea, aunque toque varios ficheros.
- Los tests de la tarea son la especificación: no están mal ni son de otra rama. Si no compilan porque usan clases, métodos o constantes que no existen, crearlos en `src/main` es parte de la tarea.

## 3. Comprobar con el compilador y los tests
- Ejecuta los tests de las clases que has tocado:
  `mvn -q -o test -Dtest=<Clase>Test -Dsurefire.failIfNoSpecifiedTests=false`
- Si falla, lee el primer error entero y corrige eso. Como mucho 3 intentos.
- Nadie va a contestar preguntas: no pidas decisiones. Si dos tests parecen contradecirse, manda el de la tarea. Si tras 3 intentos sigue el mismo error, cambia de enfoque antes de rendirte; si aun así no sale, explica qué falta. No desactives ni te saltes tests.
- Termina con dos líneas: qué cambiaste y qué tests pasaron.
