# C4: cuántas filas de Sonar caben en la memoria de la ventana y de la orden

- **Fecha:** 2026-12-04
- **Máquina:** AMD Ryzen 7 9800X3D (16 hilos), 31 GB de RAM, Fedora (Linux 7.2.11), OpenJDK 25.0.4.1. Las pruebas corrieron dentro de `jaula.sh` (4 GB, 300 procesos).
- **Qué se medía:** el mayor número de filas de un informe real que carga sin quedarse sin memoria, con la memoria de la ventana (`-Xmx48m`, la de `ide.sh`) y la de la orden (`-Xmx96m`).
- **Resultado:** la ventana carga **49.000 filas**. El tope pasa de 200.000 a **24.000** (la mitad, 24.500, redondeada a miles hacia abajo; el mínimo de 20.000 no actúa).

## Método

1. **Fila real.** 8 columnas (Severity, Message, Language, Issue Type, Resource, Path, Line Number, Tags) y un mensaje propio de 120 caracteres por fila, como cadena compartida única. Lo escribe `Pr3SonarTests.writeBigXlsx(..., messageChars = 120)`.
2. **La carga, con el código de verdad.**
   - Ventana: `POST /api/sonar/cargar` contra `ide serve` con `-Xmx48m -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -XX:ReservedCodeCacheSize=16m`. Cada prueba arranca una ventana nueva. «Cabe» es HTTP 200 con el informe.
   - Orden: `ide sonar demo <xlsx>` con `-Xmx96m -XX:+UseSerialGC`. «Cabe» es salida 0 o 1 (1 es «el informe parece viejo») con el resumen escrito. Se mide aparte con `--json`, que además escribe todas las filas en una sola cadena.
3. **Búsqueda.** Se dobla desde 10.000 filas hasta que falla y se biseca a pasos de 1.000. Una sola pasada por modo: la resolución es de 1.000 filas.
4. **Repetir la medida.** Con las clases compiladas por `RunTests` en `.test-home/suite`:
   - Ventana: `java -cp test-classes:classes ServerHttpTests c4_medir_ventana <dir> <java> <classes> <test-classes> <repo>`
   - Orden: `java -cp test-classes:classes Pr3SonarTests <dir> <classes> medir-orden`
   - Ninguna de las dos la llama la batería.

## Cifras

| Modo | Memoria | Caben | Primera que falla | Tiempo cerca del límite |
|---|---|---|---|---|
| Ventana (HTTP) | `-Xmx48m` | **49.000** | 50.000: «demasiado grande para la memoria» | 21,8 s a 49.000 (el GC casi no avanza) |
| Orden en texto | `-Xmx96m` | 107.000 | 108.000: «demasiado grande para la memoria» | 40,1 s a 107.000 |
| Orden con `--json` | `-Xmx96m` | 33.000 | 34.000: `OutOfMemoryError` en `SonarJson.write` (`SonarJson.java:106`), sin atajo | 1,5 s |

Tiempos de carga, para ver la pendiente:

| Filas | Ventana | Orden (texto) |
|---|---|---|
| 10.000 | 1,2 s | 0,6 s |
| 20.000 | 2,3 s | 0,9 s |
| 40.000 | 9,6 s | 1,8 s |
| 80.000 | falla | 3,4 s |

## Qué dicen las cifras

- **El tope de 200.000 no se podía alcanzar.** Con filas reales, el límite de 50 MB descomprimidos (`MAX_UNCOMPRESSED_BYTES`) salta antes: con 160.000 filas ya sale con «supera el límite de 50 MB». La ventana se quedaba sin memoria con 50.000 y la orden con 108.000. Un informe de 60.000 filas no daba el aviso de «demasiadas filas»: daba el de memoria, que no dice cuántas filas valen.
- **Mitad de lo que cabe.** A 49.000 la ventana tarda unos 22 s y casi no queda memoria para el resto de la ventana (editor, git, chat). Con 20.000 filas la carga tarda 2,3 s y a 24.000 queda en esa escala, con holgura. La orden con `--json` cabe hasta 33.000, por encima del tope nuevo.
- **Hallazgo sin arreglar.** `ide sonar --json` con más de 33.000 filas muere con `OutOfMemoryError` y traza (`SonarJson.write`, `SonarJson.java:106`). Con el tope de 24.000 no se llega a ese caso; si el tope se subiera por encima de 33.000, esa salida habría que escribirla en flujo.

## Qué cambia

- `XlsxReader.MAX_ROWS_PER_SHEET`: 200.000 a 24.000. La fila de cabecera cuenta: el tope son 23.999 filas de datos.
- El mensaje de rechazo dice «24.000 filas». Es el mismo texto con otro número.
- Tests nuevos, con filas reales y con el tope leído de `XlsxReader.MAX_ROWS_PER_SHEET`: en el tope carga por la orden (test 119, `Pr3SonarTests` caso «tope de filas») y por la ventana (test 123); con una fila más sale con 2, o con 400 por HTTP, en menos de 5 s.
