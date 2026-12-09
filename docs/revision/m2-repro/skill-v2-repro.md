# Arreglar o cambiar código Java en un proyecto Maven

## 1. Entender antes de tocar
- Lee la tarea dos veces. Escribe en una frase qué comportamiento debe cambiar.
- Busca con grep el nombre de la clase, del método o el texto del error que cita la tarea.
- Lee solo los métodos implicados y sus llamadores directos, no ficheros enteros.
- Si existe el test de la clase afectada (`src/test/java/.../<Clase>Test.java`), léelo: enseña cómo se usa la API.
- Si la tarea no trae un test que falle, escribe uno antes de tocar `src/main`. Va en una clase nueva, `src/test/java/<paquete de la clase afectada>/Repro<Nombre>Test.java`, con un test por cada comportamiento que pide la tarea. Copia los imports y el estilo de un test vecino.
- Ejecútalo antes de arreglar nada: tiene que fallar, o no compilar, por lo que describe la tarea. Si pasa a la primera, no reproduce el fallo: corrígelo antes de seguir.
- Si la tarea ya trae un test que falla, ese es el test: no escribas otro.

## 2. Cambiar lo mínimo
- Toca solo `src/main` y tu clase `Repro…Test`. No cambies los tests que ya existen, ni `pom.xml`, ni la configuración del build.
- No cambies nombres, parámetros ni tipos de retorno de métodos públicos, salvo que la tarea lo pida.
- Sigue el estilo del fichero: sangría, nombres y comprobaciones de null.
- Mejor un cambio pequeño y localizado que reescribir, pero haz todo lo que pide la tarea, aunque toque varios ficheros.
- Los tests de la tarea son la especificación: no están mal ni son de otra rama. Si no compilan porque usan clases, métodos o constantes que no existen, crearlos en `src/main` es parte de la tarea.

## 3. Comprobar con el compilador y los tests
- Ejecuta tu test `Repro…Test` y los tests de las clases que has tocado:
  `mvn -q -o test -Dtest=Repro<Nombre>Test,<Clase>Test -Dsurefire.failIfNoSpecifiedTests=false`
- Si falla, lee el primer error entero y corrige eso. Como mucho 3 intentos.
- Nadie va a contestar preguntas: no pidas decisiones. Si dos tests parecen contradecirse, manda el de la tarea. Si tras 3 intentos sigue el mismo error, cambia de enfoque antes de rendirte; si aun así no sale, explica qué falta. No desactives ni te saltes tests.
- Termina con dos líneas: qué cambiaste y qué tests pasaron.
