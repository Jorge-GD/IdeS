# Hallazgos medidos de harness para IdeFalso

Lectura: 2026-11-27. Solo lectura sobre harness y ~/.claude. Cifras tal como están en la fuente. Si la fuente no tiene número, pone «sin cifra».

Abreviaturas (rutas absolutas; el número tras los dos puntos es la línea):
- UN = ~/Proyectos/harness-scratch/duelo-haiku/v2/UN-HARNESS-27-11.md
- MEM = ~/.claude/projects/-home-usuario-Proyectos-harness/memory/ (fichero.md)
- PQ = ~/Proyectos/harness-scratch/investigacion/squad/PORQUES.md (línea de la fila P#)
- PB = ~/Proyectos/harness-scratch/investigacion/cuaderno/probado.tsv (número de línea)
- CU = ~/Proyectos/harness-scratch/investigacion/cuaderno/CUADERNO.md
- VED = ~/Proyectos/harness/docs/ideas-vedadas.tsv
- AHO = ~/.claude/docs/ahorro-contexto-y-coste.md

Aviso: la cifra «skill corta en el prompt de Haiku, -28,6 %» que cita IdeFalso no aparece en las seis fuentes asignadas. No se cuenta aquí.

## Tabla A. Hallazgos medidos

Relevancia alta son las diez primeras filas. El resto va en media o baja.

| # | Hallazgo | Cifra (fuente) | Fecha | Fuente | Relevancia y motivo |
|---|---|---|---|---|---|
| A1 | Haiku solo casi iguala a Squad con Opus y cuesta 2,5 veces menos; Haiku dirigiendo a Haiku queda por debajo de Haiku solo | «S … 97 / 95 / 87 … media 93/97 … 3,47 $»; «Q4 97/97 … 8,70 $ (Opus 6,18 $)»; «H1 39/97 … 2,18 $»; «H1 40 % frente a S 96 %» | 27-11 | UN:10-17 | Alta: IdeFalso ya es Haiku solo. Avisa contra poner un jefe débil. |
| A2 | Variación entre corridas del mismo brazo | «S varía de 87 a 97»; «Q4 es una sola corrida (n = 1)» | 27-11 | UN:18; UN:58 (recomienda 3 corridas) | Alta: el banco necesita más de una corrida por brazo. |
| A3 | Grafo o LSP como herramienta para el agente: no se usa | Serena y ast-grep: «Sonnet los usó 0 veces»; «Uso de la herramienta: 0 % en los dos» | 22-10 | AHO:81; UN:69 | Alta: medido en flujo con contrato. Lo que no se mide es exploración sin contrato (AHO:81, «Salvedad»). |
| A4 | Skill de revisión en el prompt: no mejora y añade rupturas | «aceptados de 34 (24 %), 3 ROMPE» (control) frente a «6 aceptados de 23 (26 %) … 0 ROMPE»; «n=10» | 30-10 | PB:105 | Alta: prueba directa de skill en prompt con Sonnet y Haiku; n pequeño. |
| A5 | Un ejemplo o una pista en el prompt sube la cobertura de Haiku; una autocomprobación no | «0/9 (prompt normal)» → «5/9» (ejemplo de otro dominio); «0/14» → «4/4» (pista de alcance, Haiku 3/3); autocomprobación «2/9, solo síntomas»; frase explícita «0 cazas» → «3/3» | 30-10 | PB:63, 64, 65, 95 | Alta: escribir bien el prompt de un débil. Medido sobre un solo dominio. |
| A6 | Haiku escribiendo una pieza en contexto grande cuesta caro | «87 min con 150 llamadas y 188K de contexto»; «por encima de 100K Haiku cobra 5×» | 01-11 (y 22-10) | MEM haiku-worker-harness:23; MEM analisis-tokens-octubre:46 | Alta: IdeFalso con Copilot tiene el mismo tope de contexto. Encargos pequeños. |
| A7 | «Verde» de los tests no equivale a hecho | «4 de 12 diffs «verdes» con un defecto REAL»; 5 DUDOSO, 1 FALSO | 04-11 | PB:170; CU:152 | Alta: el banco de tareas debe mirar tests retenidos y revisión ciega, no solo verde. |
| A8 | Haiku con registro de ficheros y revisión cuesta más y no gana | «B 4/6 verdes, 0,399 $ (2,4× A)»; «A 3/6 verdes … 0,165 $»; «FALLA por coste» | 04-11 | PB:154; CU:155 | Alta: añadir andamiaje a un débil no siempre compensa. Medido en 6 piezas. |
| A9 | Alternar brazos A/B reduce el ruido de coste de `claude -p` por la caché compartida | «CV hasta el 40 %» → «CV 0–8 %» | 22-10 | MEM ab-claude-p-cache:12-13; PB:22 | Alta: cómo medir coste en el banco. Vale para Copilot CLI si comparte caché. |
| A10 | Gates con el log a fichero: el contexto solo recibe el resumen | «de 442K a 1,6K tokens por ejecución» | 22-10 | AHO:41; AHO:72 | Alta: patrón directo para los gates de IdeFalso. |
| A11 | Revisión con Haiku: recall igual que Sonnet pero con falsos positivos | «Haiku: 99 % de recall (piloto)» (PB:4); «Haiku: ~4 falsos positivos» frente a «Sonnet 3/3 reglas, 0 FP» (PB:9) | 22-10 / 24-10 | PB:4; PB:9 | Media: la revisión con Haiku pide un segundo filtro. |
| A12 | Modelo barato con prompt de preguntas más completo | «A: cobertura 10/3/3/5; 4,8 preguntas»; «B: 10/9/8/10 con 5,6 preguntas»; «G: 10/7/8/10 con 9,2» | 29-10 | PB:24 | Media: prompt de análisis para débil. Un solo caso. |
| A13 | Juez con la tabla de cifras diseñada para él | «falso «tope 30 incumplido» 3/5» → «0/8» | 30-10 | PB:66 | Media: diseño de entrada para el juez. |
| A14 | Propiedades ejecutables escritas por Haiku detectan fallos sin ejemplo | «23/24 corridas con fallo cazadas, 0 falsas en 12 limpias» | 30-10 | PB:74 | Media: detector de fallos con modelo barato. Un proyecto. |
| A15 | Verificador sin LLM detecta los fallos sembrados | «caza los 3 … 0 falsas alarmas; 0 $ de modelo, ~43 min CPU» | 30-10 | PB:53 | Media: gates deterministas, 0 $ de modelo. |
| A16 | Ingesta incremental de métricas en SQLite | «1,66 s desde cero, 0,02-0,1 s sin cambios, RSS 45 MB» (52.751 llamadas) | 30-10 | PB:62 | Media: almacén de métricas de IdeFalso. |
| A17 | Trazador del juez: el coste de medir multiplicaba el tiempo | «con trazador: 129 s (×37)»; sys.monitoring «≈1,02×» | 29-10 y 30-10 | PB:48-49 | Media: el monitoreo no debe cambiar lo medido. |
| A18 | Cálculo de precio de caché corregido | «8.050 $ … 7.411 $ (−7,9 %)» | 22-10 | PB:45 | Media: validar la tabla de precios antes de comparar. |
| A19 | Reparto del coste de octubre | «La lectura de caché es el 52 % del gasto de octubre y el 43 % del 22-10» | 22-10 | MEM analisis-tokens-octubre:46 | Media: el contexto releído domina el coste. |
| A20 | Prefijo estable en la caché (lo estable al sistema) | «escribe 58.499 … escribe 6.365 (−89 %)»; Haiku, «n = 1 par de lotes» | 01-11 | PB:126 | Media: mecanismo bien medido, n=1. |
| A21 | Lote del jefe: mismo modelo, cuesta 3 veces más | «0,96 $/decisión … frente a mis 0,32 $»; «con el mismo modelo y esfuerzo» | 31-10 | PQ:28 | Media: el tamaño del contexto cambia el coste. |
| A22 | Espera en la puerta de tests afectados | «1.435 min … espera hasta el resultado de afectados se lleva 699 (49 %)» | 01-11 | PQ:31 | Media: el tiempo de gates pesa más que el modelo. |
| A23 | Selección de tests casi total | «la mediana es 171,5 tests de ~176; 168 entran solo por una arista de mención» | 05-11 | PQ:44 | Media: la selección por imports no recorta. |
| A24 | Revisión de planes por Opus antes de usarlos | «12 hallazgos, 4 bloqueantes» en un plan de 6 olas | 01-11 | PB:128 | Media: fuerte revisa plan de débil. Sin medir el efecto después. |
| A25 | Escape de piezas aceptadas | «9 hallazgos reproducidos con test en rojo en 5 de 10 piezas»; «5,52 $» | 30-10 | PB:99 | Media: auditoría ciega encuentra lo que el lote dejó pasar. |
| A26 | Revisor Sonnet por pieza no se paga solo | «NO se paga solo por la regla fijada» | 30-10 | PB:100 | Media: coste de revisión frente a su valor. |
| A27 | Modelos grandes en el sistema, pequeños en la pieza: el coste baja si el reparto es por papel | «Sonnet … 2,0 M frente a Opus 4,7 M por ola, con la misma tasa de aprobados» | 14-21/10 | AHO:73 | Media: reparto de modelos por papel. |
| A28 | Duelo anterior: Haiku solo frente a Bucle con Haiku | «Haiku solo 95 frente a Bucle con Haiku 69/97» | sin fecha (v1) | MEM squad-premisa-fuerte-pequenos:18 | Media: el orquestador de Haiku pierde en la v1. |
| A29 | Ronda 14-11 | «S1 96/97 en 1 h 13 min, S2 94 en 3 h 53 min, B2 69 al tope de 10 h» | 14-11 | MEM duelo-haiku:22 | Baja: reglas viejas. |
| A30 | Coste del jefe en lotes | «P1 … 63,60 $ de 232,87 $»; «el mayor gasto» | 30-31/10 | PQ:16 | Baja: específico de Squad. |
| A31 | Llamadas de jefe por encima de 200K | «32 % de llamadas > 200 K (9,97 $ de 21,70 $)» (dato); ahorro «sin medir» | 29-10 | PB:47 | Baja: el dato existe, la acción no se midió. |
| A32 | Esperas y reanudaciones de la caché fría | «78 K tokens (0,31 $, tras 68 min)» | 31-10 | PQ:30 | Baja: específico de Squad. |
| A33 | Ventana de 5 h de la suscripción | «≈1,05 $ por 1 %» → «≈100-105 $ por ventana» | 04-11 | MEM ventana-5h-calibracion:13 | Baja: calibración de la cuota de Claude. |
| A34 | Ping de calentamiento de la caché del jefe, en lotes fríos | «3 de 12 lotes fríos a 1,28 $ (reescribir el sistema 0,94 $)»; el ping no se midió | 05-11 | PB:203 | Baja: el ahorro del ping está sin medir. |

## Tabla B. Probado y descartado

| Qué | Por qué se descartó (cifra si la hay) | Fuente |
|---|---|---|
| Serena, ast-grep y LSP en el flujo con contrato | 0 % de uso; 1,13 y 1,34 $ por corrida; el contrato ya da los rangos | AHO:81; MEM ab-claude-p-cache:22 |
| Grafo de llamadas como herramienta del modelo (RepoGraph, LocAgent, Serena) | «0 usos medidos»; el grafo sirve como dato que el código calcula | UN:69; UN:114 |
| rtk como hook de Bash | «B/A 0,99»; techo ≈2–3 % del gasto | AHO:80 |
| Panel de 3 papeles más síntesis para decidir ideas | 5/10 frente a 5/10 de Sonnet solo; coste 1,8× y 3,5× | PB:97 |
| High en vez de xhigh para revisar planes | coste 42 %, «no pasa» (la revisión no mantiene ALTA) | AHO:82; PB:2 |
| High en vez de xhigh para redactar contratos | coste 64 %; ALTA 8 frente a 6; el juez prefiere xhigh 3/3 | AHO:83; PB:3 |
| Haiku con esfuerzo max | «max = ×11 de coste y ningún brazo cabe en 10 h y 15 $» | MEM squad-premisa-fuerte-pequenos:16 |
| Cascada Haiku→Sonnet con detector | «techo 0,735 × S» (26 % menos con detector perfecto y gratis); «ni el techo llega al 0,70» | PB:178 |
| Aceptar piezas por «tests afectados verdes» | «aceptó 9/9 runs; 5 estaban rojos en retenidos» | PB:155 |
| Tester Sonnet o Haiku para la aceptación | «0 de 3 malas» (Sonnet y Haiku) | PB:159; PB:161 |
| Mutación solo del diff como señal | «NO PASA 4 de 7» | PB:167; CU:153 |
| Sonnet como refutador | «G2 no cumple: 9 de 13 no-REAL vivos» (criterio ≤ 6) | PB:166 |
| Haiku como oráculo de corrección | «Haiku marca v6 6/6» (falsa alarma en la versión buena); «no sirve (Haiku)» | PB:73 |
| Juez de entrega verify_candidate | «1/5 cazadas, 0/2 falsas»; retirado | PB:76 |
| Gravedad del juez como orden | «daño propio … 13/13; alcance … 13/13: no ordena» | PB:67 |
| Sonda de entradas extremas sin política | «0 de 24 turnos con daño» | PB:68 |
| Poda de herramientas en el esquema | «≈ 2 % de 2,52 $ por pieza» | PB:195 |
| Corte temprano de rachas de fallo | «0 rachas de ≥ 3 errores seguidos» | PB:194 |
| Prefijo de caché compartido entre carriles | «≈ 0,8 % (0,011 $ de 1,35 $)» | PB:186 |
| TTL de 5 min como causa de la caché fría | «la hipótesis de 5 min es falsa» (escritura de 1 h) | PB:187 |
| `claude -p --setting-sources` para quitar la configuración | «6.687 … 6.688 tokens (0 de ahorro)» | PB:98 |
| Viñeta de preguntas en el prompt | «52 preguntas … 48 preguntas (sin efecto)» | PB:23 |
| Puntuación de mutación como puerta | «5/8 (regla ≥ 6/8): NO CUMPLE» | PB:102 |
| Autocomprobación en el prompt de propiedades | «2/9, solo síntomas» | PB:65 |
| Caché de 1 h en subagentes | «+7,2 % de coste: descartada» | AHO:75 |
| Caché de 1 h en agentes de gate | «workflow −228 $, general-purpose −264 $» (ahorro negativo) | AHO:78 |
| maxTurns en subagentes | «corta trabajo a medias» (sin cifra) | AHO:76 |
| A/B en vivo por olas | «variación del 58 %»; ~130 olas por brazo | AHO:79 |
| Modelo local gemma-4-12b en E4 | «gemma 1/4, 2 FP» frente a Qwen3.6 4/4 | PB:14 |
| Ornith APEX-I-Mini como constructor local | «ref-f1 60/85, plazo agotado» | PB:12 |
| settrace como trazador | «×37» (129 s frente a 3,5 s); sustituido por sys.monitoring | PB:48-49 |

## Tabla C. Sin medir pero recomendado

| Regla o práctica | Fuente |
|---|---|
| Un modelo fuerte coordina y los pequeños construyen; no subir todo a Opus | MEM squad-premisa-fuerte-pequenos:14,52 (la premisa del usuario) |
| Contrato cerrado por pieza (ids, tests y ficheros); «hecho» = suite verde + test por id + tests protegidos | UN:53 |
| Bloquear borrados de tests y bajadas de aserciones | UN:151 (sin cifra) |
| Mutantes sobre copia de vez en cuando, nunca en el repo | UN:96 (sin cifra; parcial en PB:101) |
| El número lo saca un script de los datos, no un modelo; si depende de un juez, se marca aparte | MEM medir-todo-usuario:20 |
| Haiku en esfuerzo medio o bajo, sin topes pequeños por pasada | MEM haiku-worker-harness:19-20 |
| Encargos pequeños y agente nuevo por commit, no reanudar el grande | MEM haiku-worker-harness:23 (la cifra está en A6) |
| Informe de subagente de ~40 líneas; lo grande a fichero | AHO:61 |
| Traspaso al día (HANDOFF) para que la sesión siguiente lea una página | AHO:54-55 |
| Grep antes de leer; `jq -c` con JSON | AHO:62 |
| Pruebas caras solo si el cambio las toca | AHO:63 |
| Trabajos largos con run_in_background o Monitor, nunca a ciegas | MEM velocidad-y-deteccion:26-27 |
| Verdades selladas y casos reservados que los colectores no abren | VED:2-5 |
| Revisar cada regla de gate si no caza nada en 2 semanas | UN:66 |
| Medir antes y después; lo que no mejora se descarta con su dato | UN:116-118 |
| Quién ya lo hizo antes de construir (veredicto adoptar, adaptar o construir) | PB:131 (sin medir) |
| Preregistrar criterios antes de medir | PQ:10; UN:145-147 |
| Tres corridas por brazo y comparar la dispersión | UN:58 |
| Seis controles por ola frente a tres: bajar a tres ahorró más | AHO:74 (sin cifra) |

## Notas para el que use este inventario

- Varias cifras son de una sola corrida o de n <= 4 (A1, A2, A6, A8, A12, A20): lo indica la fila o la fuente.
- Los números de PB son filas del cuaderno, no comprobadas en su fuente primaria por mí.
- PQ es de Squad y de la cola de jefe; muchas filas valen solo como ejemplo de por qué sube el coste.
