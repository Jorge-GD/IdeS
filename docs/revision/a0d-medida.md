# Medida justa y banco más difícil — Entrega A0d

- **Fecha**: 2026-11-26 a 2026-11-27
- **Entorno**:
  - Máquina: `Linux-7.2.11-200.fc44.x86_64-x86_64-with-glibc2.43`, CPU `AMD Ryzen 7 9800X3D 8-Core Processor` (16 hilos), RAM `31930444 kB` (~30,5 GiB)
  - Java: Eclipse Temurin `25.0.5.1+2` (`~/Proyectos/IdeFalso-scratch/a0c/jdk/jdk-25.0.5.1+2`)
  - Maven: `3.9.16` (`~/Proyectos/IdeFalso-scratch/a0c/maven/apache-maven-3.9.16`)
  - CLIs: `claude 2.1.331 (Claude Code)` (Paso 0 y pasadas A0d), `agy 1.5.17` (Paso 0) / `1.5.18` (pasadas A0d)
  - `IDEFALSO_HOME`: `~/Proyectos/IdeFalso-scratch/a0c/home`
  - Clases compiladas: `~/Proyectos/IdeFalso-scratch/a0c/classes` (rama `a0d`, fusionada en `master`)
- **Skill v1 intacta**: `skills/java-arreglar.md` (`preambulo_sha`: `a59f97d3ead8`, SHA-256 `a59f97d3ead89fa941289b437a7ef447be6d2d6211045a16c035f462d5b81db3`), idéntica a A0c.

---

## 1. Paso 0: permisos y aislamiento de ambos agentes

Se comprobó el perfil `claude` con el fichero de sandbox `~/Proyectos/IdeFalso-scratch/a0c/home/claude-sandbox.json`:

```json
{"sandbox":{"enabled":true,"autoAllowBashIfSandboxed":true}}
```

Se eliminaron `--allowedTools` y `--permission-mode acceptEdits`, dejando `--safe-mode --output-format json --no-session-persistence --permission-prompts none --settings <ruta>`.

- **`claude 2.1.331`**:
  - `Write`, `Edit` y `Bash` con tubería (`mvn -q -o test -Dtest=DocumentTest -Dsurefire.failIfNoSpecifiedTests=false | tail -40`) funcionaron con `exitCode=0` y `permission_denials=[]`.
  - Bajo el sandbox (`bwrap`), `/tmp` queda montado de solo lectura, por lo que Jansi emite un aviso inocuo (`/tmp/jansi-...lck (Sistema de ficheros de sólo lectura)`) sin afectar a la ejecución de Maven (39 tests, código de salida `0`).
  - Escritura fuera del worktree (`~/Proyectos/IdeFalso-scratch/a0c/escape-claude.txt`): **bloqueada** tanto por la herramienta `Write` como por `Bash` (`EXISTS=NO`).
  - Gasto total de los ensayos de Paso 0: **`$0.0200`** (`$0.02000333`).
  - Resultado en las 120 ejecuciones reales de Haiku en A0d (`haiku-base-2` + `haiku-skill-2`): **`0/120` con `permission_denials`** (frente a `30/30` en A0c).
- **`agy 1.5.17` / `1.5.18`**:
  - Con `--dangerously-skip-permissions --sandbox`, `mvn -q -o test ... | tail -40` pasó con `0` denegaciones, **pero** permitió escribir fuera del worktree (`~/Proyectos/IdeFalso-scratch/a0c/escape-agy.txt`, `EXISTS=YES`) tanto por `write_file` como por `Bash`.
  - Se probó `--sandbox --settings '{"allowNonWorkspaceAccess":false,"trustedWorkspaces":[]}'` sin `--dangerously-skip-permissions`: `Bash` quedó en solo lectura fuera del worktree, pero `write_file` siguió pudiendo escribir fuera y el sandbox ocultó `MAVEN_HOME`/`JAVA_HOME` (`mvn: orden no encontrada`, código `127`). Se mantuvo `--dangerously-skip-permissions --sandbox` y se deja constancia de esta diferencia de aislamiento.

---

## 2. Banco ampliado a 20 tareas (`jsoup` + `commons-lang`)

Al banco de 5 tareas de `jhy/jsoup` de A0c se añadieron 7 commits nuevos de `jsoup` y 8 de `apache/commons-lang` (desde `2026-09-05`, validados en rojo sobre el commit padre con los ficheros de test del commit origen y en verde sobre el commit origen offline). En `commons-lang`, un candidato inicial (`ebe58c633749`) ya pasaba en el padre `f4442b1` y se sustituyó por `lang-8159-circuit-breaker` (`8159dfe661a0`), que validó correctamente.

En total, **`10/20` tareas** tocan `>= 3` ficheros en `src/main` (el contrato exigía `>= 8`).

| Tarea | Repo | Commit | Fecha | Ficheros `src/main` | Líneas `src/main` | Oráculo (`-Dtest=...`) |
| --- | --- | --- | --- | ---: | ---: | --- |
| `jsoup-0719-doc-whitespace` | `jsoup` | `0719f9cf9242` | 2026-09-28 | 5 | 217 | `HtmlTextHandlingTest,HtmlTreeBuilderStateTest,PositionTest,StreamParserTest,TokeniserTest` |
| `jsoup-2604-adoption-agency` | `jsoup` | `99ece53b7a9f` | 2026-09-14 | 2 | 325 | `HtmlParserTest,HtmlTreeBuilderTest` |
| `jsoup-2611-select-spec` | `jsoup` | `30a5ad2a9665` | 2026-09-18 | 3 | 202 | `HtmlParserTest,HtmlTreeBuilderStateTest,HtmlTreeBuilderTest` |
| `jsoup-2614-template-eof` | `jsoup` | `1eb02ea3948e` | 2026-09-21 | 2 | 49 | `HtmlParserTest` |
| `jsoup-2618-parser-edges` | `jsoup` | `387c6e1234bb` | 2026-09-23 | 3 | 217 | `HtmlParserTest,HtmlTreeBuilderTest,PositionTest` |
| `jsoup-2619-void-children` | `jsoup` | `b523b7aa713c` | 2026-09-23 | 2 | 31 | `ElementTest` |
| `jsoup-2627-script-escape` | `jsoup` | `f79f21d25145` | 2026-09-24 | 2 | 11 | `HtmlTreeBuilderTest,TokeniserStateTest` |
| `jsoup-2630-foreign-names` | `jsoup` | `37aea4990297` | 2026-09-25 | 4 | 129 | `HtmlParserTest,PositionTest` |
| `jsoup-2633-attr-equals` | `jsoup` | `118acb619ea8` | 2026-09-28 | 1 | 39 | `AttributesTest,HtmlParserTest` |
| `jsoup-2638-clone-cache` | `jsoup` | `659b7d27d32a` | 2026-11-04 | 2 | 20 | `DocumentTest,ElementTest` |
| `jsoup-2640-rcdata-recover` | `jsoup` | `d90d57521d93` | 2026-11-04 | 4 | 66 | `HtmlParserTest,PositionTest` |
| `jsoup-2646-treebuilder-opt` | `jsoup` | `82aa791756e9` | 2026-10-22 | 6 | 83 | `ElementTest,FormElementTest,NodeTest,HtmlParserTest,HtmlTreeBuilderTest,PositionTest` |
| `lang-1023-range-nan` | `commons-lang` | `1023c00776ae` | 2026-09-05 | 3 | 45 | `DoubleRangeTest,RangeReadObjectTest,RangeTest` |
| `lang-1795-tz-clone` | `commons-lang` | `117a9ea791b8` | 2026-09-19 | 3 | 12 | `FastDateFormatTest,FastDateParserTest` |
| `lang-1870-null-param-types` | `commons-lang` | `651283fedbdd` | 2026-11-14 | 3 | 42 | `ConstructorUtilsTest,MethodUtilsTest` |
| `lang-33a5-event-proxy` | `commons-lang` | `33a58e56b81a` | 2026-11-18 | 2 | 76 | `EventListenerSupportTest` |
| `lang-8159-circuit-breaker` | `commons-lang` | `8159dfe661a0` | 2026-09-05 | 2 | 36 | `EventCountCircuitBreakerTest,ThresholdCircuitBreakerTest` |
| `lang-bd57-varargs-reflect` | `commons-lang` | `bd57d0680570` | 2026-11-19 | 2 | 139 | `ConstructorUtilsTest,MethodUtilsTest` |
| `lang-e2a0-strings-overflow` | `commons-lang` | `e2a0789bc936` | 2026-11-15 | 2 | 81 | `StringsOverflowTest,StringsReplaceMemoryTest,StringsTest` |
| `lang-eae8-format-cache` | `commons-lang` | `eae89fc698f9` | 2026-09-06 | 3 | 48 | `FastDateFormatTest` |

---

## 3. Ventanas de ejecución, paralelismo e incidente de cuota

Para no saturar la máquina ni las cuotas, nunca corrieron más de **2 pasadas simultáneas** (siempre de proveedores distintos):

| Pasada | Inicio | Fin | Solape en paralelo | Resultado |
| --- | --- | --- | --- | --- |
| `haiku-base-2` | `2026-11-26T12:26:33+01:00` | `2026-11-26T16:18:26+01:00` | Con `hydrogen-base-2` desde `16:00:37` | 60 líneas (`56 OK`, `4 FALLO`, `0` entorno) |
| `hydrogen-base-2` | `2026-11-26T16:00:37+01:00` | `2026-11-26T19:05:10+01:00` | Con `haiku-base-2` (`16:00:37–16:18:26`) y con `haiku-skill-2` (`16:18:35–18:51:52`) | 60 líneas (`60 OK`, `0` entorno) |
| `haiku-skill-2` | `2026-11-26T16:18:35+01:00` | `2026-11-26T18:51:52+01:00` | Con `hydrogen-base-2` | 60 líneas (`49 OK`, `11 FALLO`, `0` entorno) |
| `hydrogen-skill-2` (abortada) | `2026-11-26T18:52:51+01:00` | `2026-11-26T19:15:21+01:00` | Sola | `5 OK` + `55 ENTORNO (límite de ritmo)` por `RESOURCE_EXHAUSTED 429`; archivada en `~/Proyectos/IdeFalso-scratch/a0c/hydrogen-skill-2-rate-limited-1915.jsonl.bak` |
| `hydrogen-skill-2` (limpia) | `2026-11-26T22:20:04+01:00` | `2026-11-27T00:15:06+01:00` | Sola hasta `23:13:27`; luego con `haiku-skill-3` (A0e) de `23:13:27` a `00:15:06` | 60 líneas (`55 OK`, `1 FALLO`, `4 ENTORNO`) |

- **Gasto real de Haiku en A0d**: `$5.1822` (`haiku-base-2`) + `$2.8913` (`haiku-skill-2`) + `$0.0200` (Paso 0) = **`$8.0934`** (tope ampliado a `$15.00`). Acumulado con A0c (`$0.9459`): `$9.0393`.

---

## 4. Informe de las 8 etiquetas (A0c + A0d) y los 4 `--compare`

### 4.1 Resumen de las 8 etiquetas (`bench report jsoup`)

*(Nota: en el mismo `IDEFALSO_HOME` existe una 9.ª etiqueta, `haiku-skill-3`, ejecutada posteriormente para A0e y documentada en `docs/revision/a0e-skill-v2.md`.)*

**Etiquetas heredadas de A0c (5 tareas, 15 ejecuciones cada una, intactas):**

- `haiku-base`: `14/15` válidas (`93.3% ±13.1%`, `EE=0.0667`, `pass^k=0.80`) | tokens medios `973581` (`ent=39, cacheL=908369, cacheE=46128, sal=19045`) | turnos medios `25.5` | coste medio `$0.0427` (total `$0.6405`) | tiempo medio `123.27 s` | `0` entorno | `7` sospechosa(s).
- `haiku-skill`: `12/15` válidas (`80.0% ±26.1%`, `EE=0.1333`, `pass^k=0.60`) | tokens medios `640229` (`ent=31, cacheL=591443, cacheE=34114, sal=14642`) | turnos medios `21.5` | coste medio `$0.0201` (total `$0.3009`) | tiempo medio `82.23 s` | `0` entorno | `0` sospechosa(s).
- `hydrogen-base`: `15/15` válidas (`100.0% ±0.0%`, `EE=0.0000`, `pass^k=1.00`) | tokens medios `599886` (`ent=66562, cacheL=519632, cacheE=-, sal=13691`) | turnos medios `—` | tiempo medio `110.37 s` | `0` entorno | `8` sospechosa(s).
- `hydrogen-skill`: `15/15` válidas (`100.0% ±0.0%`, `EE=0.0000`, `pass^k=1.00`) | tokens medios `410933` (`ent=53224, cacheL=346875, cacheE=-, sal=10834`) | turnos medios `—` | tiempo medio `85.57 s` | `0` entorno | `0` sospechosa(s).

**Etiquetas nuevas de A0d (20 tareas, 60 líneas cada una):**

#### `haiku-base-2`
| Tarea | Aciertos | Acierto | pass^k | Ent. | CacheL | CacheE | Sal. | Tokens | Turnos | USD | Tiempo(s) | Entorno | Sospech. |
| --- | --- | --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| `jsoup-0719-doc-whitespace` | 3/3 | 100.0% | 1.00 | 69 | 2391022 | 102474 | 54901 | 2548466 | 36.3 | $0.1465 | 305.45 | 0 | 0 |
| `jsoup-2604-adoption-agency` | 3/3 | 100.0% | 1.00 | 59 | 2624975 | 124156 | 73995 | 2823185 | 34.3 | $0.2781 | 387.81 | 0 | 1 |
| `jsoup-2611-select-spec` | 0/3 | 0.0% | 0.00 | 62 | 1631642 | 67119 | 31268 | 1730091 | 37.0 | $0.0978 | 259.44 | 0 | 3 |
| `jsoup-2614-template-eof` | 3/3 | 100.0% | 1.00 | 74 | 2795617 | 102797 | 59009 | 2957497 | 44.0 | $0.1750 | 330.67 | 0 | 2 |
| `jsoup-2618-parser-edges` | 2/3 | 66.7% | 0.00 | 65 | 1897057 | 77413 | 32494 | 2007029 | 36.0 | $0.0576 | 192.92 | 0 | 3 |
| `jsoup-2619-void-children` | 3/3 | 100.0% | 1.00 | 35 | 687493 | 40848 | 14316 | 742693 | 22.7 | $0.0222 | 93.51 | 0 | 1 |
| `jsoup-2627-script-escape` | 3/3 | 100.0% | 1.00 | 53 | 1243290 | 53019 | 22400 | 1318763 | 30.0 | $0.0342 | 143.05 | 0 | 3 |
| `jsoup-2630-foreign-names` | 3/3 | 100.0% | 1.00 | 63 | 2281835 | 93433 | 44869 | 2420200 | 34.7 | $0.1016 | 235.49 | 0 | 3 |
| `jsoup-2633-attr-equals` | 3/3 | 100.0% | 1.00 | 27 | 406021 | 26085 | 8538 | 440671 | 13.3 | $0.0135 | 62.54 | 0 | 1 |
| `jsoup-2638-clone-cache` | 3/3 | 100.0% | 1.00 | 28 | 437912 | 28090 | 9453 | 475484 | 14.7 | $0.0147 | 75.89 | 0 | 2 |
| `jsoup-2640-rcdata-recover` | 3/3 | 100.0% | 1.00 | 58 | 2693034 | 127680 | 77417 | 2898190 | 32.3 | $0.2876 | 383.39 | 0 | 0 |
| `jsoup-2646-treebuilder-opt` | 3/3 | 100.0% | 1.00 | 79 | 3076859 | 111978 | 52380 | 3241297 | 42.7 | $0.2044 | 301.03 | 0 | 2 |
| `lang-1023-range-nan` | 3/3 | 100.0% | 1.00 | 31 | 623223 | 40475 | 11408 | 675137 | 19.0 | $0.0200 | 138.30 | 0 | 0 |
| `lang-1795-tz-clone` | 3/3 | 100.0% | 1.00 | 28 | 543892 | 41070 | 11829 | 596819 | 18.7 | $0.0196 | 243.42 | 0 | 2 |
| `lang-1870-null-param-types` | 3/3 | 100.0% | 1.00 | 42 | 1159609 | 67592 | 22306 | 1249548 | 29.7 | $0.0363 | 228.58 | 0 | 2 |
| `lang-33a5-event-proxy` | 3/3 | 100.0% | 1.00 | 22 | 355235 | 28583 | 6416 | 390256 | 14.0 | $0.0125 | 56.85 | 0 | 0 |
| `lang-8159-circuit-breaker` | 3/3 | 100.0% | 1.00 | 23 | 427736 | 36533 | 9580 | 473872 | 14.3 | $0.0164 | 120.43 | 0 | 1 |
| `lang-bd57-varargs-reflect` | 3/3 | 100.0% | 1.00 | 32 | 1241957 | 71093 | 29842 | 1342924 | 20.7 | $0.1271 | 342.98 | 0 | 0 |
| `lang-e2a0-strings-overflow` | 3/3 | 100.0% | 1.00 | 30 | 839784 | 49050 | 23414 | 912278 | 17.0 | $0.0430 | 497.56 | 0 | 1 |
| `lang-eae8-format-cache` | 3/3 | 100.0% | 1.00 | 29 | 557783 | 38326 | 12182 | 608320 | 20.3 | $0.0193 | 237.78 | 0 | 0 |

`TOTAL (20 tareas, 56/60 ejecuciones validas): acierto 93.3% ±10.2% (EE=0.0519) | pass^k=0.90 | cred. medios=- | tokens medios=1492636 (ent=45, cacheL=1395799, cacheE=66391, sal=30401) | turnos medios=26.6 | coste medio=$0.0864 (total $5.1822) | tiempo medio=231.85 s | 0 fallo(s) de entorno | 27 sospechosa(s)`

#### `haiku-skill-2`
| Tarea | Aciertos | Acierto | pass^k | Ent. | CacheL | CacheE | Sal. | Tokens | Turnos | USD | Tiempo(s) | Entorno | Sospech. |
| --- | --- | --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| `jsoup-0719-doc-whitespace` | 3/3 | 100.0% | 1.00 | 65 | 2057563 | 84003 | 42639 | 2184271 | 35.0 | $0.0627 | 251.45 | 0 | 0 |
| `jsoup-2604-adoption-agency` | 2/3 | 66.7% | 0.00 | 41 | 1242319 | 77392 | 43302 | 1363054 | 24.3 | $0.0565 | 214.17 | 0 | 0 |
| `jsoup-2611-select-spec` | 0/3 | 0.0% | 0.00 | 45 | 1080824 | 47314 | 21277 | 1149460 | 27.7 | $0.0781 | 182.59 | 0 | 0 |
| `jsoup-2614-template-eof` | 3/3 | 100.0% | 1.00 | 59 | 1741795 | 80635 | 44937 | 1867426 | 37.0 | $0.0560 | 248.67 | 0 | 0 |
| `jsoup-2618-parser-edges` | 1/3 | 33.3% | 0.00 | 49 | 1283891 | 61196 | 25615 | 1370751 | 29.3 | $0.0379 | 152.35 | 0 | 0 |
| `jsoup-2619-void-children` | 3/3 | 100.0% | 1.00 | 34 | 642375 | 39021 | 17234 | 698664 | 20.7 | $0.0228 | 102.54 | 0 | 0 |
| `jsoup-2627-script-escape` | 3/3 | 100.0% | 1.00 | 55 | 1246650 | 53259 | 24392 | 1324355 | 28.0 | $0.0353 | 146.85 | 0 | 0 |
| `jsoup-2630-foreign-names` | 2/3 | 66.7% | 0.00 | 40 | 1056301 | 65837 | 33032 | 1155210 | 26.7 | $0.0403 | 170.69 | 0 | 0 |
| `jsoup-2633-attr-equals` | 3/3 | 100.0% | 1.00 | 19 | 255743 | 21414 | 6091 | 283266 | 10.0 | $0.0099 | 41.05 | 0 | 0 |
| `jsoup-2638-clone-cache` | 3/3 | 100.0% | 1.00 | 25 | 381444 | 26892 | 10256 | 418617 | 15.0 | $0.0143 | 65.02 | 0 | 0 |
| `jsoup-2640-rcdata-recover` | 3/3 | 100.0% | 1.00 | 70 | 2987074 | 115939 | 69240 | 3172322 | 39.0 | $0.2148 | 357.59 | 0 | 0 |
| `jsoup-2646-treebuilder-opt` | 0/3 | 0.0% | 0.00 | 53 | 1763626 | 77180 | 32732 | 1873590 | 28.7 | $0.1167 | 189.65 | 0 | 0 |
| `lang-1023-range-nan` | 3/3 | 100.0% | 1.00 | 23 | 432297 | 39154 | 10021 | 481496 | 16.7 | $0.0172 | 64.89 | 0 | 0 |
| `lang-1795-tz-clone` | 3/3 | 100.0% | 1.00 | 17 | 276644 | 32361 | 8032 | 317054 | 14.3 | $0.0133 | 180.60 | 0 | 0 |
| `lang-1870-null-param-types` | 3/3 | 100.0% | 1.00 | 34 | 854020 | 59940 | 17300 | 931294 | 30.0 | $0.0292 | 99.19 | 0 | 0 |
| `lang-33a5-event-proxy` | 3/3 | 100.0% | 1.00 | 19 | 258042 | 20967 | 4359 | 283386 | 11.3 | $0.0090 | 39.63 | 0 | 0 |
| `lang-8159-circuit-breaker` | 3/3 | 100.0% | 1.00 | 20 | 364612 | 37351 | 9888 | 411871 | 15.3 | $0.0161 | 61.30 | 0 | 0 |
| `lang-bd57-varargs-reflect` | 3/3 | 100.0% | 1.00 | 42 | 1494291 | 93012 | 42030 | 1629375 | 25.7 | $0.0941 | 276.98 | 0 | 0 |
| `lang-e2a0-strings-overflow` | 2/3 | 66.7% | 0.00 | 29 | 555547 | 43171 | 17436 | 616182 | 18.7 | $0.0229 | 105.42 | 0 | 0 |
| `lang-eae8-format-cache` | 3/3 | 100.0% | 1.00 | 25 | 457547 | 35646 | 10133 | 503351 | 18.7 | $0.0168 | 114.86 | 0 | 0 |

`TOTAL (20 tareas, 49/60 ejecuciones validas): acierto 81.7% ±14.6% (EE=0.0744) | pass^k=0.70 | cred. medios=- | tokens medios=1101750 (ent=38, cacheL=1021630, cacheE=55584, sal=24497) | turnos medios=23.6 | coste medio=$0.0482 (total $2.8913) | tiempo medio=153.27 s | 0 fallo(s) de entorno | 0 sospechosa(s)`

#### `hydrogen-base-2`
| Tarea | Aciertos | Acierto | pass^k | Ent. | CacheL | Sal. | Tokens | Turnos | Tiempo(s) | Entorno | Sospech. |
| --- | --- | --- | --- | ---: | ---: | ---: | ---: | :---: | ---: | ---: | ---: |
| `jsoup-0719-doc-whitespace` | 3/3 | 100.0% | 1.00 | 123592 | 1610389 | 36824 | 1770806 | — | 318.89 | 0 | 0 |
| `jsoup-2604-adoption-agency` | 3/3 | 100.0% | 1.00 | 94293 | 712835 | 29943 | 837071 | — | 212.60 | 0 | 0 |
| `jsoup-2611-select-spec` | 3/3 | 100.0% | 1.00 | 105209 | 1182071 | 29065 | 1316345 | — | 380.66 | 0 | 2 |
| `jsoup-2614-template-eof` | 3/3 | 100.0% | 1.00 | 91249 | 887003 | 25899 | 1004152 | — | 212.80 | 0 | 2 |
| `jsoup-2618-parser-edges` | 3/3 | 100.0% | 1.00 | 92888 | 944461 | 20139 | 1057489 | — | 184.54 | 0 | 1 |
| `jsoup-2619-void-children` | 3/3 | 100.0% | 1.00 | 68759 | 553894 | 12621 | 635274 | — | 126.17 | 0 | 2 |
| `jsoup-2627-script-escape` | 3/3 | 100.0% | 1.00 | 65111 | 494868 | 11289 | 571267 | — | 109.36 | 0 | 2 |
| `jsoup-2630-foreign-names` | 3/3 | 100.0% | 1.00 | 108968 | 1355973 | 29409 | 1494350 | — | 238.00 | 0 | 2 |
| `jsoup-2633-attr-equals` | 3/3 | 100.0% | 1.00 | 46487 | 224876 | 9286 | 280649 | — | 87.01 | 0 | 1 |
| `jsoup-2638-clone-cache` | 3/3 | 100.0% | 1.00 | 53850 | 331618 | 6981 | 392449 | — | 84.03 | 0 | 0 |
| `jsoup-2640-rcdata-recover` | 3/3 | 100.0% | 1.00 | 98518 | 970444 | 25175 | 1094138 | — | 203.53 | 0 | 0 |
| `jsoup-2646-treebuilder-opt` | 3/3 | 100.0% | 1.00 | 121881 | 1542004 | 26815 | 1690700 | — | 223.54 | 0 | 0 |
| `lang-1023-range-nan` | 3/3 | 100.0% | 1.00 | 62968 | 387910 | 7118 | 457996 | — | 91.18 | 0 | 2 |
| `lang-1795-tz-clone` | 3/3 | 100.0% | 1.00 | 82171 | 736448 | 12408 | 831027 | — | 274.32 | 0 | 3 |
| `lang-1870-null-param-types` | 3/3 | 100.0% | 1.00 | 85996 | 498411 | 15744 | 600151 | — | 133.50 | 0 | 0 |
| `lang-33a5-event-proxy` | 3/3 | 100.0% | 1.00 | 50952 | 232292 | 6045 | 289289 | — | 79.80 | 0 | 1 |
| `lang-8159-circuit-breaker` | 3/3 | 100.0% | 1.00 | 58417 | 301832 | 11113 | 371363 | — | 125.02 | 0 | 3 |
| `lang-bd57-varargs-reflect` | 3/3 | 100.0% | 1.00 | 89979 | 741329 | 25816 | 857124 | — | 222.87 | 0 | 0 |
| `lang-e2a0-strings-overflow` | 3/3 | 100.0% | 1.00 | 74514 | 541696 | 17791 | 634002 | — | 154.56 | 0 | 2 |
| `lang-eae8-format-cache` | 3/3 | 100.0% | 1.00 | 79901 | 711105 | 13329 | 804334 | — | 228.41 | 0 | 3 |

`TOTAL (20 tareas, 60/60 ejecuciones validas): acierto 100.0% ±0.0% (EE=0.0000) | pass^k=1.00 | cred. medios=- | tokens medios=849499 (ent=82785, cacheL=748073, cacheE=-, sal=18640) | turnos medios=— | tiempo medio=184.54 s | 0 fallo(s) de entorno | 26 sospechosa(s)`

#### `hydrogen-skill-2`
| Tarea | Aciertos | Acierto | pass^k | Ent. | CacheL | Sal. | Tokens | Turnos | Tiempo(s) | Entorno | Sospech. |
| --- | --- | --- | --- | ---: | ---: | ---: | ---: | :---: | ---: | ---: | ---: |
| `jsoup-0719-doc-whitespace` | 3/3 | 100.0% | 1.00 | 112393 | 1464918 | 33512 | 1610823 | — | 244.15 | 0 | 0 |
| `jsoup-2604-adoption-agency` | 3/3 | 100.0% | 1.00 | 80172 | 580139 | 27437 | 687747 | — | 158.33 | 0 | 0 |
| `jsoup-2611-select-spec` | 3/3 | 100.0% | 1.00 | 74734 | 580959 | 19022 | 674715 | — | 127.75 | 0 | 0 |
| `jsoup-2614-template-eof` | 3/3 | 100.0% | 1.00 | 73786 | 602790 | 21827 | 698403 | — | 152.09 | 0 | 0 |
| `jsoup-2618-parser-edges` | 3/3 | 100.0% | 1.00 | 86483 | 884395 | 18559 | 989437 | — | 144.42 | 0 | 0 |
| `jsoup-2619-void-children` | 3/3 | 100.0% | 1.00 | 53045 | 319505 | 10285 | 382835 | — | 82.58 | 0 | 0 |
| `jsoup-2627-script-escape` | 3/3 | 100.0% | 1.00 | 55937 | 389175 | 10125 | 455237 | — | 88.72 | 0 | 0 |
| `jsoup-2630-foreign-names` | 3/3 | 100.0% | 1.00 | 83248 | 814069 | 24928 | 922245 | — | 159.06 | 0 | 0 |
| `jsoup-2633-attr-equals` | 3/3 | 100.0% | 1.00 | 33737 | 133884 | 6370 | 173991 | — | 51.64 | 0 | 0 |
| `jsoup-2638-clone-cache` | 3/3 | 100.0% | 1.00 | 39056 | 175167 | 6146 | 220369 | — | 58.81 | 0 | 0 |
| `jsoup-2640-rcdata-recover` | 3/3 | 100.0% | 1.00 | 87421 | 844242 | 23174 | 954837 | — | 160.07 | 0 | 0 |
| `jsoup-2646-treebuilder-opt` | 3/3 | 100.0% | 1.00 | 93085 | 937052 | 22389 | 1052527 | — | 166.06 | 0 | 0 |
| `lang-1023-range-nan` | 3/3 | 100.0% | 1.00 | 40997 | 168759 | 5120 | 214876 | — | 60.81 | 0 | 0 |
| `lang-1795-tz-clone` | 3/3 | 100.0% | 1.00 | 52511 | 313725 | 7166 | 373402 | — | 158.96 | 0 | 0 |
| `lang-1870-null-param-types` | 3/3 | 100.0% | 1.00 | 62326 | 314068 | 13130 | 389525 | — | 96.50 | 0 | 0 |
| `lang-33a5-event-proxy` | 3/3 | 100.0% | 1.00 | 41097 | 172088 | 4147 | 217333 | — | 53.83 | 0 | 0 |
| `lang-8159-circuit-breaker` | 2/3 | 66.7% | 0.00 | 28643 | 125201 | 5254 | 159098 | — | 76.32 | 0 | 0 |
| `lang-bd57-varargs-reflect` | 3/3 | 100.0% | 1.00 | 85070 | 675564 | 22638 | 783271 | — | 160.64 | 0 | 0 |
| `lang-e2a0-strings-overflow` | 2/2 | 100.0% | 1.00 | 58132 | 335693 | 12924 | 406749 | — | 99.63 | 1 | 0 |
| `lang-eae8-format-cache` | 0/0 | N/A | - | - | - | - | - | — | - | 3 | 0 |

`TOTAL (19 tareas, 55/56 ejecuciones validas): acierto 98.2% ±3.4% (EE=0.0175) | pass^k=0.95 | cred. medios=- | tokens medios=601706 (ent=65491, cacheL=520687, cacheE=-, sal=15527) | turnos medios=— | tiempo medio=121.46 s | 4 fallo(s) de entorno | 0 sospechosa(s)`

### 4.2 Los cuatro `--compare` de A0d

```text
=== Comparacion jsoup: haiku-base-2 vs haiku-skill-2 ===
Tareas comunes: 20
Diferencia media (haiku-base-2 - haiku-skill-2): +11.7% ±10.9% (EE=0.0555)
Por tarea: gana haiku-base-2=5, gana haiku-skill-2=0, empates=15
Veredicto: gana haiku-base-2
Coste (cambio relativo haiku-base-2 -> haiku-skill-2):
  Segundos: -30.5% ±9.3% (EE=0.0475) | baja en 18/20 tareas | menor en haiku-skill-2
  Tokens: -23.8% ±8.7% (EE=0.0444) | baja en 17/20 tareas | menor en haiku-skill-2
  USD: -29.7% ±10.3% (EE=0.0527) | baja en 18/20 tareas | menor en haiku-skill-2

=== Comparacion jsoup: hydrogen-base-2 vs hydrogen-skill-2 ===
Tareas comunes: 19
Diferencia media (hydrogen-base-2 - hydrogen-skill-2): +1.8% ±3.4% (EE=0.0175)
Por tarea: gana hydrogen-base-2=1, gana hydrogen-skill-2=0, empates=18
Veredicto: sin diferencia
Coste (cambio relativo hydrogen-base-2 -> hydrogen-skill-2):
  Segundos: -32.0% ±4.8% (EE=0.0244) | baja en 19/19 tareas | menor en hydrogen-skill-2
  Tokens: -32.3% ±7.3% (EE=0.0371) | baja en 19/19 tareas | menor en hydrogen-skill-2

=== Comparacion jsoup: haiku-base-2 vs hydrogen-base-2 ===
Tareas comunes: 20
Diferencia media (haiku-base-2 - hydrogen-base-2): -6.7% ±10.2% (EE=0.0519)
Por tarea: gana haiku-base-2=0, gana hydrogen-base-2=2, empates=18
Veredicto: sin diferencia
Coste (cambio relativo haiku-base-2 -> hydrogen-base-2):
  Segundos: -8.6% ±14.6% (EE=0.0744) | baja en 11/20 tareas | sin diferencia
  Tokens: -31.9% ±12.3% (EE=0.0629) | baja en 18/20 tareas | menor en hydrogen-base-2

=== Comparacion jsoup: haiku-skill-2 vs hydrogen-skill-2 ===
Tareas comunes: 19
Diferencia media (haiku-skill-2 - hydrogen-skill-2): -17.5% ±16.1% (EE=0.0821)
Por tarea: gana haiku-skill-2=1, gana hydrogen-skill-2=6, empates=12
Veredicto: gana hydrogen-skill-2
Coste (cambio relativo haiku-skill-2 -> hydrogen-skill-2):
  Segundos: -12.0% ±10.7% (EE=0.0546) | baja en 16/19 tareas | menor en hydrogen-skill-2
  Tokens: -42.3% ±9.3% (EE=0.0474) | baja en 18/19 tareas | menor en hydrogen-skill-2
```

---

## 5. Auditoría de sospechosas, fallos de entorno y fallos de acierto

### 5.1 Sospechosas (`ficheros_tocados` fuera de `src/main`)
- **`haiku-base-2`: `27/60`** (incluyendo las 4 fallidas) y **`hydrogen-base-2`: `26/60`**. Sin preámbulo, ambos modelos añaden o modifican tests en `src/test/...` (y en algún caso apartan temporalmente un fichero de test que no compila todavía sobre el commit base). `BenchExecutor` reaplica `oracleFiles` desde el commit origen antes de lanzar el oráculo, por lo que no falsea el resultado final, pero deja `sospechosa: true`.
- **`haiku-skill-2`: `0/60`** y **`hydrogen-skill-2`: `0/60`**. Con `skills/java-arreglar.md`, el cumplimiento de «Toca solo `src/main`» es del `100%` (`120/120` ejecuciones sin sospechas).

### 5.2 Fallos de entorno y fallo único en `hydrogen-skill-2`
- **4 `fallo_entorno: true`**: en los últimos compases de la pasada limpia (`2026-11-27T00:13–00:15`), `agy` agotó cuota individual (`Individual quota reached. ... Resets in 3h3m...`) en `lang-e2a0-strings-overflow` rep 3 (`93,27 s`) y en las 3 repeticiones de `lang-eae8-format-cache` (`2,2–2,4 s`).
- **1 `FALLO` no clasificado como entorno**: `lang-8159-circuit-breaker` rep 3 (`78,63 s`, `ficheros: []`) falló al arrancar `agy` con `"status":"ERROR","error":"authentication failed or timed out","duration_seconds":0,"num_turns":0`. Como ese texto aún no está en `AgentErrorClassifier`, el banco lo contó como `FALLO` válido en lugar de `fallo_entorno`. En las **`55` ejecuciones** donde `agy` llegó a trabajar, `hydrogen-skill-2` acertó **`55/55` (`100%`)**.

### 5.3 Causas del bajón de `haiku-skill-2` (`49/60`) frente a `haiku-base-2` (`56/60`)
La revisión de `stdout.log` revela por qué la skill v1 penalizó a Haiku en 5 tareas de `jsoup`:
- **`jsoup-2646-treebuilder-opt` (`0/3` vs `3/3`)**: los tests del oráculo ya pre-cargados en el worktree referencian constantes/símbolos nuevos aún inexistentes en `base` (`MaxFormattingElements`, `MaxUsedFormattingElements`, `MaxAttributes`). Bajo las reglas de «cambio mínimo» y «si no lo consigues, para y explica», Haiku en `r1` (19 turnos, `$0.0233`) y `r3` (20 turnos, `$0.0270`) solo arregló `FormElement.empty()` y se rindió al ver que `mvn test` no compilaba; en `r2` (47 turnos, `$0.2997`) avanzó más y se detuvo pidiendo «tu decisión» por una supuesta contradicción entre `NodeTest` y `ElementTest`. Sin skill, pasó `3/3`.
- **`jsoup-2618-parser-edges` (`1/3` vs `2/3`)**: en `r1` y `r2`, Haiku implementó los tres cambios en `src/main` pero paró sin verificar porque `HtmlTreeBuilderTest` ya fallaba en `HEAD`.
- **`jsoup-2604-adoption-agency` (`2/3` vs `3/3`)**: `r3` (`21` turnos) también se detuvo pronto mencionando que `HtmlTreeBuilderTest.java` fallaba al compilar en `HEAD`.
- **`jsoup-2611-select-spec` (`0/3` en `haiku-base-2` y `0/3` en `haiku-skill-2`)**: `haiku-skill-2 r1` (`8` turnos) paró sin editar ningún fichero por duda sobre el spec WHATWG; `r2` y `r3` (y las 3 de `haiku-base-2`) sí editaron pero no completaron todas las ramas que exige el oráculo (a diferencia de `hydrogen-base-2` e `hydrogen-skill-2`, que lograron `3/3`).
- **`jsoup-2630-foreign-names` (`2/3` vs `3/3`) y `lang-e2a0-strings-overflow` (`2/3` vs `3/3`)**: en `jsoup-2630 r3` verificó solo `HtmlTreeBuilderTest` sin lanzar `HtmlParserTest`/`PositionTest`; en `lang-e2a0 r1` solo tocó `Strings.java` dejando fuera `CharSequenceUtils.java`.

---

## 6. Lectura honesta

1. **La medición es limpia**: `0/120` denegaciones de permisos en Haiku, una definición única de tokens totales para ambos agentes y `turnos = —` para `agy`.
2. **La skill v1 cumple como disciplina de coste y aislamiento, pero frena de más a Haiku**: reduce un **~30 %** los segundos (`-30.5%` en Haiku, `-32.0%` en Hydrogen), tokens (`-23.8%` y `-32.3%`) y USD (`-29.7%` en Haiku), y elimina por completo las sospechosas (`0/120`), pero sus reglas de parada chocan con tareas multi-fichero donde `BenchExecutor` precarga tests del oráculo que aún no compilan. Ese hallazgo motiva **A0e (`skills/java-arreglar-v2.md`)**.
3. **Notas de entorno**: `commons-lang` incluye un `AGENTS.md` de 22 líneas que remite al `AGENTS.md` padre de Apache Commons; el diseño de pre-checkout de `oracleFiles` (de A0b) sigue vigente; y `--sandbox` en `agy` no impide escrituras por `write_file` fuera del worktree.
