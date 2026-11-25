# Investigación detrás del arnés de IdeS

Este documento reúne la evidencia empírica verificada en la que se apoya el diseño del arnés de IdeS (incluidos los resultados negativos sobre qué evitar al trabajar con modelos de gama media y pequeña). Todas las citas literales y cifras proceden de la síntesis verificada sobre resúmenes de arXiv y fuentes primarias enlazadas.

## Lo que dicen los datos

| Pieza | Respaldo verificado |
|---|---|
| Verificar con algo determinista, nunca con el juicio del modelo | Self-repair ([arXiv:2306.09896](https://arxiv.org/abs/2306.09896), ICLR 2024): ganancias «sometimes not present at all», «bottlenecked by the model's ability to provide feedback». LLM como juez ([arXiv:2507.16587](https://arxiv.org/abs/2507.16587), TSE): los LLM «"smaller"» no saben juzgar. Self-Debug ([arXiv:2304.05128](https://arxiv.org/abs/2304.05128)): con el error de ejecución iguala a generar «more than 10x» candidatos y hasta «12%» más con tests. |
| Pocos intentos y tests fuertes | [arXiv:2411.17501](https://arxiv.org/abs/2411.17501): los intentos óptimos suelen ser «fewer than 10» y un verificador imperfecto impone un «upper bound». SWE-Bench+ ([arXiv:2410.06992](https://arxiv.org/abs/2410.06992)): «31.08%» de parches aprobados son sospechosos por tests débiles. |
| Contexto corto y dirigido | [arXiv:2510.05381](https://arxiv.org/abs/2510.05381) (Findings EMNLP 2025): cae entre un «13.9%» y un «85%» al crecer el contexto, aun con recuperación perfecta. NoLiMa ([arXiv:2502.05167](https://arxiv.org/abs/2502.05167)): GPT-4o baja a «69.7%» con 32K. LongCodeBench ([arXiv:2505.07897](https://arxiv.org/abs/2505.07897)): Claude 3.5 Sonnet pasa del «29% to 3%» entre 32K y 256K. |
| El fuerte dirige y el débil ejecuta | [arXiv:2603.26458](https://arxiv.org/abs/2603.26458) (SWE-bench Lite, 200 casos): fuerte sobre débil «62%» frente al fuerte solo «60%»; débil sobre débil «42%» frente a «44%»; solo revisar «adds just 2pp» y explorar/planificar «add 11pp». [arXiv:2611.04320](https://arxiv.org/abs/2611.04320): un planificador grande con un programador pequeño «can sometimes be as competitive». |
| El formato de edición importa en la gama media | [Hashline](https://blog.can.ac/2026/02/12/the-harness-problem/) (Can Bölük, blog, 16 modelos, 3 × 180 tareas): gana al parche en «14/16», con +15 puntos de media; «the weakest models gained the most». |
| Lo sencillo gana con los modelos nuevos | [arXiv:2601.09695](https://arxiv.org/abs/2601.09695): con LLM actuales, el enfoque simple supera a herramientas complejas de tests en líneas, ramas y mutación (+17,72 %, +19,80 % y +20,92 %). [mini-SWE-agent](https://github.com/SWE-agent/mini-swe-agent): unas 100 líneas y «>74%» en SWE-bench Verified. |
| Fábrica con tres filtros | CodeCureAgent ([arXiv:2509.11787](https://arxiv.org/abs/2509.11787)): 1.000 avisos de SonarQube en 106 proyectos Java. Aprueba un parche si (1) compila, (2) desaparece el aviso sin avisos nuevos y (3) pasan los tests. Resultado: «96.8%» de arreglos plausibles, «86.3%» correctos y «2.9 cents» por aviso. |
| Preguntar cuando falta información | Ambig-SWE ([arXiv:2502.13069](https://arxiv.org/abs/2502.13069), ICLR 2026): hasta «74%» mejor al interactuar con tareas poco especificadas. |
| Memoria: poca y escrita a mano | [arXiv:2602.11988](https://arxiv.org/abs/2602.11988): «does not generally improve task success rates» y cuesta «over 20%» más; los «repository overviews ... are not helpful». [arXiv:2601.20404](https://arxiv.org/abs/2601.20404): −28,64 % de tiempo y −16,58 % de tokens con acierto parecido. Se contradicen en el coste, así que se mide. |
| Medir con repeticiones y repos privados | [arXiv:2602.07150](https://arxiv.org/abs/2602.07150): el `pass@1` de una sola ejecución varía «2.2 to 6.0» puntos. [arXiv:2512.10218](https://arxiv.org/abs/2512.10218): «3 times» mejor en SWE-bench Verified que en conjuntos comparables por memoria del modelo; un repo privado no tiene ese problema. |

## Conclusiones adicionales verificadas (síntesis previa)

| Tema | Trabajo y cifra verificada |
|---|---|
| Pasos fijos frente a agente libre | Agentless ([arXiv:2407.01489](https://arxiv.org/abs/2407.01489)): «32.00%, 96 correct fixes» y «$0.70». Colaboración fuerte-débil ([arXiv:2505.20182](https://arxiv.org/abs/2505.20182)): «pipeline and context-based methods being most efficient», igualando al fuerte con «reducing the cost by 40%». |
| Tests débiles y sobreajuste | [arXiv:2503.15223](https://arxiv.org/abs/2503.15223): «29.6%» de los parches plausibles se comportan distinto. [arXiv:2511.16858](https://arxiv.org/abs/2511.16858): sobreajuste a los tests si el bucle toca código y tests a la vez. |
| Filtros en cascada (primero el barato) | Meta TestGen-LLM ([arXiv:2402.09171](https://arxiv.org/abs/2402.09171), FSE 2024): «75%» compila, «57%» pasa de forma fiable, «25%» sube la cobertura y «73%» se acepta en producción. [arXiv:2506.10056](https://arxiv.org/abs/2506.10056): «11.64x» más rendimiento poniendo un filtro ligero antes. |
| Competencia en contexto, poda y grafo de llamadas | [arXiv:2611.04169](https://arxiv.org/abs/2611.04169): la competencia entre contenidos explica hasta un «58%»; la longitud, como mucho un «8%». SWE-Pruner ([arXiv:2601.16746](https://arxiv.org/abs/2601.16746)): «23-54% token reduction» mejorando incluso el éxito. CoSIL ([arXiv:2503.22424](https://arxiv.org/abs/2503.22424), ASE 2025, con Qwen2.5-Coder-32B): «43.3» % de acierto top-1 en Lite y «44.6» % en Verified; sube Agentless entre un «2.98» y un «30.5» %. [Aider](https://aider.chat/): los modelos débiles se confunden con el mapa del repo. |
| Formato de edición en modelos pequeños | Diff-XYZ ([arXiv:2510.12487](https://arxiv.org/abs/2510.12487), JetBrains): «smaller open models benefit little from any formatting choice». |
| Fábrica de cambios y migraciones | CORE ([arXiv:2309.12938](https://arxiv.org/abs/2309.12938)): pasa el análisis estático en el «76.8%» de los ficheros Java, pero con cambios «subtle» que no se detectan. Google ([arXiv:2501.06972](https://arxiv.org/abs/2501.06972)): «∼87% of the code generated by AI ended up committed without any change»; limitaron los cambios por semana para no saturar a los revisores. MigrationBench ([arXiv:2505.09569](https://arxiv.org/abs/2505.09569) v3): 71,67 % en la mínima. |
| Evolución del arnés y aclaración previa | [arXiv:2607.03691](https://arxiv.org/abs/2607.03691): con el modelo fijo, cambiar solo el arnés (35 versiones de Qwen Code) cambia la calidad. ClarifyGPT ([arXiv:2310.10996](https://arxiv.org/abs/2310.10996)): con GPT-4, de 70,96 % a «80.80%» en MBPP. |

## Lo que no se hace (con datos)

- Juez LLM o autocrítica sin ejecutar nada ([arXiv:2306.09896](https://arxiv.org/abs/2306.09896), [arXiv:2507.16587](https://arxiv.org/abs/2507.16587)).
- Que el modelo escriba los tests que juzgan su propio parche ([arXiv:2511.16858](https://arxiv.org/abs/2511.16858)).
- Un modelo débil dirigiendo a otro débil ([arXiv:2603.26458](https://arxiv.org/abs/2603.26458)).
- Volcar ficheros enteros o el mapa completo del repo en el contexto ([arXiv:2510.05381](https://arxiv.org/abs/2510.05381), [Aider](https://aider.chat/)).
- Ficheros de contexto largos o resúmenes autogenerados del repo ([arXiv:2602.11988](https://arxiv.org/abs/2602.11988)).
- Cientos de muestras por tarea: no caben con cuota limitada y poca RAM ([arXiv:2407.21787](https://arxiv.org/abs/2407.21787) necesita 250).
- Routers, evaluadores entrenados o enjambres de agentes.

## Referencias completas

| Referencia | Título | Cifra y cita literal verificada |
|---|---|---|
| [arXiv:2304.05128](https://arxiv.org/abs/2304.05128) | *Teaching Large Language Models to Self-Debug* | Con feedback de ejecución iguala a generar «more than 10x» candidatos y mejora hasta «12%» con tests. |
| [arXiv:2306.09896](https://arxiv.org/abs/2306.09896) | *Is Self-Repair a Silver Bullet for Code Generation?* (ICLR 2024) | Ganancias «sometimes not present at all», «bottlenecked by the model's ability to provide feedback». |
| [arXiv:2309.12938](https://arxiv.org/abs/2309.12938) | *Frustrated with Code Quality Issues? LLMs can Help!* (CORE) | Pasa el análisis estático en el «76.8%» de los ficheros Java, pero con cambios «subtle» que no se detectan. |
| [arXiv:2310.06770](https://arxiv.org/abs/2310.06770) | *SWE-bench: Can Language Models Resolve Real-World GitHub Issues?* | Referencia de método para construir tareas a partir de commits reales con tests como oráculo. |
| [arXiv:2310.10996](https://arxiv.org/abs/2310.10996) | *ClarifyGPT: Empowering LLM-based Code Generation with Intention Clarification* | Con GPT-4, pasa de 70,96 % a «80.80%» en MBPP. |
| [arXiv:2402.09171](https://arxiv.org/abs/2402.09171) | *Automated Unit Test Improvement using Large Language Models at Meta* (FSE 2024) | «75%» compila, «57%» pasa de forma fiable, «25%» sube la cobertura y «73%» se acepta en producción. |
| [arXiv:2406.12045](https://arxiv.org/abs/2406.12045) | *τ-bench: A Benchmark for Tool-Agent-User Interaction in Real-World Domains* | Introduce la métrica de consistencia `pass^k` sobre `k` repeticiones. |
| [arXiv:2407.01489](https://arxiv.org/abs/2407.01489) | *Agentless: Demystifying LLM-based Software Engineering Agents* | Pasos fijos: «32.00%, 96 correct fixes» y «$0.70». |
| [arXiv:2407.21787](https://arxiv.org/abs/2407.21787) | *Large Language Monkeys: Scaling Inference Compute with Repeated Sampling* | Muestra escalado hasta 250 muestras por problema (cientos de muestras). |
| [arXiv:2410.06992](https://arxiv.org/abs/2410.06992) | *SWE-Bench+: Enhanced Coding Benchmark for LLMs* | «31.08%» de parches aprobados son sospechosos por culpa de tests débiles. |
| [arXiv:2411.00640](https://arxiv.org/abs/2411.00640) | *Adding Error Bars to Evals: A Statistical Approach to Language Model Evaluations* | Error estándar sobre las tareas (`EE = desviación / √n`) y comparación emparejada. |
| [arXiv:2411.17501](https://arxiv.org/abs/2411.17501) | *The Limits of Inference Scaling Through Resampling* | Los intentos óptimos suelen ser «fewer than 10», y un verificador imperfecto pone un «upper bound». |
| [arXiv:2501.06972](https://arxiv.org/abs/2501.06972) | *How is Google using AI for internal code migrations?* | En el cuerpo HTML: «∼87% of the code generated by AI ended up committed without any change»; limitaron los cambios por semana para no saturar a los revisores. |
| [arXiv:2502.05167](https://arxiv.org/abs/2502.05167) | *NoLiMa: Long-Context Evaluation Beyond Literal Matching* | GPT-4o baja a «69.7%» con 32K. |
| [arXiv:2502.13069](https://arxiv.org/abs/2502.13069) | *Ambig-SWE: Interactive Agents to Overcome Underspecificity in Software Engineering* (ICLR 2026) | Hasta «74%» mejor al interactuar con tareas poco especificadas. |
| [arXiv:2503.15223](https://arxiv.org/abs/2503.15223) | *Are "Solved Issues" in SWE-bench Really Solved Correctly? An Empirical Study* | «29.6%» de los parches plausibles se comportan distinto. |
| [arXiv:2503.22424](https://arxiv.org/abs/2503.22424) | *Issue Localization via LLM-Driven Iterative Code Graph Searching* (CoSIL, ASE 2025) | Con Qwen2.5-Coder-32B: «43.3» % de acierto top-1 en Lite y «44.6» % en Verified; sube Agentless entre un «2.98» y un «30.5» %. |
| [arXiv:2505.07897](https://arxiv.org/abs/2505.07897) | *LongCodeBench: Evaluating Coding LLMs at 1M Context Windows* | Claude 3.5 Sonnet pasa del «29% to 3%» entre 32K y 256K. |
| [arXiv:2505.09569](https://arxiv.org/abs/2505.09569) | *MigrationBench: Repository-Level Code Migration Benchmark from Java 8* | La migración completa no la resuelve ni un modelo fuerte (71,67 % en la mínima, v3). |
| [arXiv:2505.20182](https://arxiv.org/abs/2505.20182) | *An Empirical Study on Strong-Weak Model Collaboration for Repo-level Code Generation* | «pipeline and context-based methods being most efficient»; igual que el fuerte con «reducing the cost by 40%». |
| [arXiv:2506.10056](https://arxiv.org/abs/2506.10056) | *Pareto Optimal Code Generation* | «11.64x» más rendimiento poniendo un filtro ligero antes. |
| [arXiv:2507.16587](https://arxiv.org/abs/2507.16587) | *On the Effectiveness of LLM-as-a-judge for Code Generation and Summarization* (TSE) | Los LLM «"smaller"» no saben juzgar. |
| [arXiv:2509.11787](https://arxiv.org/abs/2509.11787) | *CodeCureAgent: Automatic Classification and Repair of Static Analysis Warnings* | 1.000 avisos de SonarQube en 106 proyectos Java; «96.8%» de arreglos plausibles, «86.3%» correctos y «2.9 cents» por aviso. |
| [arXiv:2510.05381](https://arxiv.org/abs/2510.05381) | *Context Length Alone Hurts LLM Performance Despite Perfect Retrieval* (Findings EMNLP 2025) | Aun con recuperación perfecta, el rendimiento cae entre «13.9%» y «85%» al crecer el contexto. |
| [arXiv:2510.12487](https://arxiv.org/abs/2510.12487) | *Diff-XYZ: A Benchmark for Evaluating Diff Understanding* | «smaller open models benefit little from any formatting choice». |
| [arXiv:2511.16858](https://arxiv.org/abs/2511.16858) | *Investigating Test Overfitting on SWE-bench* | Sobreajuste a los tests si el bucle toca código y tests a la vez. |
| [arXiv:2512.10218](https://arxiv.org/abs/2512.10218) | *Does SWE-Bench-Verified Test Agent Ability or Model Memory?* | «3 times» mejor en SWE-bench Verified que en conjuntos comparables, por memoria del modelo. |
| [arXiv:2601.09695](https://arxiv.org/abs/2601.09695) | *How well LLM-based test generation techniques perform with newer LLM versions?* | El enfoque simple supera a las herramientas complejas de tests en líneas, ramas y mutación (+17,72 %, +19,80 % y +20,92 %). |
| [arXiv:2601.16746](https://arxiv.org/abs/2601.16746) | *SWE-Pruner: Self-Adaptive Context Pruning for Coding Agents* | «23-54% token reduction» mejorando incluso el éxito. |
| [arXiv:2601.20404](https://arxiv.org/abs/2601.20404) | *On the Impact of AGENTS.md Files on the Efficiency of AI Coding Agents* | −28,64 % de tiempo y −16,58 % de tokens con acierto parecido. |
| [arXiv:2602.07150](https://arxiv.org/abs/2602.07150) | *On Randomness in Agentic Evals* | El `pass@1` de una sola ejecución varía «2.2 to 6.0» puntos. |
| [arXiv:2602.11988](https://arxiv.org/abs/2602.11988) | *Evaluating AGENTS.md: Are Repository-Level Context Files Helpful for Coding Agents?* | «does not generally improve task success rates», cuesta «over 20%» más; «repository overviews ... are not helpful». |
| [arXiv:2603.26458](https://arxiv.org/abs/2603.26458) | *Can AI Models Direct Each Other? Organizational Structure as a Probe into Training Limitations* | Fuerte dirigiendo a débil «62%» frente a fuerte solo «60%»; débil dirigiendo a débil «42%» frente a «44%»; solo revisar «adds just 2pp», explorar y planificar «add 11pp». |
| [arXiv:2607.03691](https://arxiv.org/abs/2607.03691) | *Don't Blame the Large Language Model: How Agent Harness Evolution Shapes Coding Agent Quality* | Con el modelo fijo, cambiar solo el arnés (35 versiones de Qwen Code) cambia la calidad. |
| [arXiv:2611.04169](https://arxiv.org/abs/2611.04169) | *Length Is Cheap, Competition Is Not: Attention Predicts Context Rot in Retrieval* | La competencia entre contenidos explica hasta un «58%»; la longitud, como mucho un «8%». |
| [arXiv:2611.04320](https://arxiv.org/abs/2611.04320) | *Planning-Coding Separation in LLM-Based Code Generation: An Empirical Study* | Un planificador grande con un programador pequeño «can sometimes be as competitive». |
| [Hashline](https://blog.can.ac/2026/02/12/the-harness-problem/) | *The Harness Problem* (Can Bölük, blog) | 16 modelos, 3 × 180 tareas; gana al parche en «14/16», +15 puntos de media; «the weakest models gained the most». |
| [mini-SWE-agent](https://github.com/SWE-agent/mini-swe-agent) | *mini-SWE-agent* | Unas 100 líneas y «>74%» en SWE-bench Verified. |
| [Aider](https://aider.chat/) | *Aider* (`architect/editor` y mapa del repo) | Los modelos débiles se confunden con el mapa del repo; patrón planificador/editor (`architect/editor`). |
