# P2 — Lo que pesa IdeFalso (medido)

- **Fecha:** 2026-12-09
- **Commit del código medido:** `8cc108a` (`8cc108a19b61d697a7120e466ab1e7189696f7c1`; el `src/` es el de ese commit y `tests/Bench.java` es el de la rama `r7-readme`, que añade el modo `--p2`)
- **Máquina:** Linux 7.2.11-200.fc44.x86_64 (amd64), JDK 25.0.4.1+1, 16 CPUs, 30,5 GB de RAM
- **Cómo se midió:** `java tests/Bench.java --p2` (modo `--p2` de `tests/Bench.java`), dentro de una jaula con tope de memoria y de procesos, con una JVM pesada cada vez. Cada cifra con varias repeticiones es la mediana; el resto lleva su recuento. Lo que no se midió figura como «sin medir».

## 1. Dependencias

Se cuentan los `import` de los 136 ficheros `.java` de `src/`, los ficheros rastreados por git y las referencias a recursos externos de la ventana.

| Qué | Resultado |
|---|---:|
| Jar rastreado en git | 0 |
| `pom.xml`, `build.gradle*` o `package.json` en la raíz | 0 |
| Imports de fuera del JDK (ni `java.`, `javax.`, `jdk.`, `com.sun.`, ni un paquete del JDK, ni el propio `ide.`) | 0 |
| Recursos de la ventana cargados de fuera (`src=`, `href=`, `url()`, `import` con `http`) | 0 |

Imports por origen (1365 en total): `com.sun.` 53, `ide. (propio)` 214, `java.` 1065, `javax.` 21, `otro` 12.

Los de origen «otro» son paquetes del propio JDK, resueltos contra el JDK en ejecución: módulo `java.xml` (7 imports: `org.w3c.dom.Document`, `org.w3c.dom.Element`, `org.w3c.dom.Node`, `org.w3c.dom.NodeList`, `org.xml.sax.Attributes`, `org.xml.sax.SAXException`, `org.xml.sax.helpers.DefaultHandler`).

## 2. Jar y cachés AOT

| Fichero | Tamaño |
|---|---:|
| `build/idefalso.jar` | 866745 B (0,83 MB) |
| `build/ide-cli.aot` | 12742656 B (12,15 MB) |
| `build/ide-serve.aot` | 19603456 B (18,70 MB) |

Se miden en disco tras `rm -rf build && ./ide.sh repo list`, que compila, empaqueta el jar y entrena las dos cachés. Ese primer arranque tardó 2241, 2305, 2291 ms (3 pasadas; mediana 2291 ms) y ocurre una sola vez por cambio de fuentes o de JDK.

## 3. Memoria que se le da a la JVM

| Qué | Valor | Dónde |
|---|---|---|
| Servidor (`serve`) | `-Xmx48m`, `-XX:+UseSerialGC`, `-XX:TieredStopAtLevel=1`, `-XX:ReservedCodeCacheSize=16m` | `ide.sh:112` |
| Orden (cualquier otra) | `-Xmx96m`, `-XX:+UseSerialGC` | `ide.sh:117` |

Es configuración del lanzador, no una medida.

## 4. Arranque

| Qué | Mediana | Pasadas |
|---|---:|---|
| Servidor, `./ide.sh serve` con caché AOT | 40 ms | 5: 40, 40, 40, 40, 40 |
| Servidor, `-cp build/classes` sin AOT | 50 ms | 5: 50, 50, 50, 60, 60 |
| Orden directa, `idefalso.jar` + `ide-cli.aot`, `repo list` con la carpeta de datos vacía | 15 ms | 15: 16, 15, 15, 15, 15, 14, 15, 15, 15, 16, 16, 15, 15, 15, 14 |
| Orden directa, `-cp build/classes` sin AOT, igual | 22 ms | 15: 24, 23, 24, 23, 22, 23, 22, 22, 22, 22, 22, 22, 22, 22, 22 |

«Servidor» es el tiempo hasta que imprime la línea con la dirección. «Orden directa» es el tiempo de pared del proceso `java`, sin el envoltorio `ide.sh`.

## 5. RSS del servidor

| Qué | En reposo a 30 s (mediana) | Tras la sesión con guion (mediana) | Las 3 pasadas (reposo / sesión) |
|---|---:|---:|---|
| Con caché AOT (`./ide.sh serve`) | 52,71 MB | 88,41 MB | 47,4 / 85,3; 53,2 / 88,4; 52,7 / 88,9 MB |
| Sin AOT (`-cp build/classes`) | 55,83 MB | 86,69 MB | 55,8 / 86,9; 55,7 / 86,7; 55,9 / 85,4 MB |

Pico del proceso (`VmHWM`) tras la sesión, mediana: 88,41 MB con AOT y 86,69 MB sin AOT. Heap Java usado tras la sesión, mediana: 7,3 MB con AOT y 7,1 MB sin AOT, con un tope de 46 MB.

La sesión con guion es la de siempre: 5 ficheros leídos con su esquema, 3 consultas al agente falso, 2 tareas y 5 búsquedas en la paleta. `RSS` es la memoria residente que lee el sistema en `/proc/<pid>/status`. Cada pasada arranca un servidor nuevo; el RSS en reposo cambia unos megas de una a otra.

## 6. Órdenes sin ventana

| Orden | Tiempo (mediana) | RSS pico (mediana) | Mínimo y máximo |
|---|---:|---:|---|
| `ide repo list` (2 repos) | 55 ms | 51,9 MB | 53 – 57 ms |
| `ide mapa llamadores Printer.print` (8 ficheros) | 167 ms | 79,3 MB | 163 – 174 ms |
| `ide verificar --repo vrf` (foto activa, test falso en verde) | 136 ms | 61,0 MB | 132 – 140 ms |

Siete pasadas por orden con `./ide.sh` (incluye el envoltorio de shell). El RSS pico es el mayor `VmHWM` que se lee del proceso `java` mientras corre (lectura cada milisegundo); no cuenta los subprocesos (el test falso de `ide verificar`). `ide verificar` corre el test de un repo con un test falso, no Maven.

## 7. Navegación

Un repo sintético de 3000 clases (60 paquetes, 4 métodos y una llamada a otra clase cada una; 3000 ficheros indexados), indexado con `ide.nav.JavaIndex` dentro del proceso de `Bench`.

| Qué | Valor |
|---|---:|
| Indexar el repo en frío (mediana de 5 índices nuevos) | 80 ms (pasadas: 140, 84, 80, 71, 68) |
| Heap retenido por el índice (tras `System.gc()`, índice vivo menos antes de abrirlo) | 9,2 MB |
| Ir a la definición de una llamada, con el índice caliente (mediana de 50) | 384 µs (1 candidato) |

El heap se mide dentro del proceso de `Bench` (G1 por defecto, no el `SerialGC` del servidor); es una estimación del tamaño del índice, no un tope. El servidor real corre con `-Xmx48m`.

## 8. La pestaña del navegador

| Qué | Valor |
|---|---:|
| Heap de JS usado tras la sesión con guion | 2,6 MB |
| Heap de JS reservado | 2,9 MB |
| Nodos del DOM | 1046 |
| Escuchadores de eventos | 99 |

Medido por el protocolo de Chrome (`Performance.getMetrics`) con Chrome sin cabeza, tras la sesión con guion: abrir la ventana, abrir 5 ficheros, lanzar 3 consultas al agente falso, 2 ejecuciones de la tarea de test y 5 búsquedas en la paleta. El script de Node que lo hace no forma parte del repositorio (usa `playwright-core`, que no es una dependencia del proyecto).

## 9. En Windows con poca RAM

Sin medir: todas las cifras de este informe son de Linux.
