# Ronda 7 (09-12): traspaso

Quien orquesta: sesión Opus (ade5603f). Coste medido: 15,05 $ (orquesta 2,14; carril S 2,15; arreglo D1/O1 0,97; maquetas 3,25; agente que decide 3,24; verificador 3,30).

## Fusionado en master
- 248ac5e: r7-sexta, R6-1 a R6-6 (80c98b2, c0d1450, 6d94dd9).
- c308747: r7-d1, D1 (rama base leída entera con etiqueta igual) y O1 (carpeta surefire-reports ilegible = informe ilegible, código 2).
- 8cc108a: r7-maquetas, docs/maquetas/pr4/ (pr4-a, pr4-b, pr4-c, index).
- Gates: r7-sexta 156/17/184/19; r7-d1 159/17/184/19; r7-maquetas 156/17/184/19; master tras fusión: ver bat-master-r7-*.log.

## Verificación
- Un verificador Opus xhigh sobre 248ac5e: verif/r7-sexta/A (informe.md, repite.sh). 26/29; los 3 FALLA = D1.
- Tras el arreglo, repite.sh sin modelo sobre 5cfc72a: verif/r7-d1/A, 29/29.
- R6-5: `git symbolic-ref --short HEAD` también da `heads/v1` con git 2.56 (comprobado). El contrato dice esa orden; vale el efecto.
- Observaciones sin trabajo (para el agente que decide): O2 HEAD a refs/tags (forzado), O3 la frase dice «HEAD suelto», O4 rechazo en el plan deja el resultado anterior, O5 push -u reescribe el upstream.

## Contrato
- El agente que decide escribió «PR4a — Revisión antes del push» (CONTRATO.md:2221-2396, sin commit). Copia previa en decide/.
- Preguntas para el usuario: ¿frena el push o solo avisa? (rec.: avisa); ¿a mano o sola? (rec.: a mano); id de revision.model (rec.: el mayor de copilot --help, nunca el modelo pequeno); elegir maqueta A, B o C.
- Dudas de la maqueta: PARADA dibujada como variante de «No vale»; nombres cortos de R1-R8 inventados; B amplía el panel de abajo a 332 px.

## Siguiente
El usuario elige maqueta y responde las preguntas. Después: agente que decide en modo «escribe» cierra la vista; Sonnet construye el núcleo PR4a (T1-T25) con agente falso; verifican dos (pieza nueva).

## Segunda parte (09-12, tarde)
- Usuario: PR4a solo avisa, a mano, modelo pequeño elegido por el compañero, maqueta C. README: nada del trabajo, sin coste, autoría Jorge (Jorge-GD) con asistencia de IA, git clone.
- Agente que decide: PR4a cerrada (CONTRATO.md ~2398-2647), P2 README (~998-1131), PV prueba real (~1132-1174).
- Fusionado: f584d11 r7-pv (PV + arreglo de 12 defectos de los dos verificadores; casos A 47/47, B 21 ok), b8457ef r7-readme (P2 + arreglo de 8 defectos del verificador), a35029d nombre neutro en PvTests. Gates master: 161/17/184/19; ReadmeCheck 0; privado-patrones 0.
- Publicado: foto 3a58288 en IdeS main, con el README anterior.
- Coste de la sesión hasta aquí: 60,47 $.
- Siguiente: el usuario lanza prueba-vdi.ps1 en la VDI y pega el informe; después se publica el README nuevo (con su visto) y se construye PR4a (núcleo + vista C).

## 09-12, tarde (ronda 8)
- README: r7-readme2 fusionada en master 418e023 (3 pasadas; pruebas de lectura 6/10 ×3; gates 161/17/184/19). Sin publicar: espera VDI + OK del usuario.
- Usuario: la automatización (H4) entra ya, antes de enseñar IdeS. Contrato H4 escrito: CONTRATO.md 3786-4138 (extracto ronda7/contrato-h4.md); fases 1 banco+preguntas, 2 fábrica tras medida M-H4.
- Maquetas H4: rama r8-maquetas-h4 8b23b31 (docs/maquetas/h4/), capturas y galeria.html en ronda8/maquetas-h4/. Espera elección del usuario + 4 preguntas del contrato (3786-4138, final).
- Carril PR4a núcleo (Sonnet) en marcha: worktree IdeFalso-wt/r8-pr4a; gates ronda8/gates.sh.
- 10-12: PR4a núcleo r8-pr4a: 1021c19, da80a2d + arreglo cd0a161, ded076a, ceda9a0. Gates 163/17/184/19. Verificadores A (8 def.) y B (7 def.) en verif/r8-pr4a/; repite.sh tras el arreglo: solo quedan los límites aceptados (nieto huérfano, 401 en T23, texto HEAD suelta) y C72u (vigente tras checkout -b: coincide con el contrato, observación para quien decide). Verificador del arreglo (opus xhigh) en verif/r8-pr4a-fix/A, en marcha.
- Pendiente para quien decide: T23 401 vs 403; vigente con cambio de rama; H4 dudas de las maquetas (OK 1/2/3, tope 12 → NO_SALE, dos ficheros de entrada).
- Cola: arreglar AgentMetrics.java:64 (chat lee nanoAiu, Copilot da totalNanoAiu) antes de medir con Copilot. Propuesta al usuario: A/B en la VDI Copilot solo vs IdeS con el banco.
- 10-12: verificador del arreglo (verif/r8-pr4a-fix/A): 9 defectos, el peor NO_VALE falso por la huella ancha (refs/remotes, ignorados) que pedí yo. Segunda corrección enviada al mismo Sonnet: huella estrecha (HEAD, rama, status sin ignorados, ref de rama y base, tags, hash de .git/config y hooks), argv por lista blanca con opcionesIgnoradas, D9 regresión DiffIndex, rutas en formato C. Límites anotados: ignorados, skip-worktree/sparse, tags por URL, worktree add, fuera del repo, diff >256 MB.
- Para quien decide (contrato PR4a): definición nueva de la huella, lista blanca de argv, 401 en T23, vigente con cambio de rama, límites anteriores.
- 10-12: segunda corrección PR4a e355981/c8ce7e2: gates verdes (138_c2Http falló una vez: dos líneas cortadas de 2024 juntas = 4049; intermitente, 21 pasadas antes; investigar aparte: ¿se pierde un salto al leer la salida por trozos?). Fallos restantes en repite.sh: límites aceptados y cambios de diseño (T14 ya no rechaza, cascada en T15s/«la última no cambia»). Ajuste final pedido: quitar tags de la huella.
- 10-12: flaky 138_c2Http: rama 1/20 mal, master 0/20 (script ronda8/flaky/c2.sh; worktree IdeFalso-wt/master-c2 desacoplado). PR4a no toca la ruta de salida. Hipótesis sin reproducir: LogTailReader corta cada trozo por separado; si un trozo parte una línea larga, la ventana junta dos recortes (2025+2024=4049). Cola: arreglarlo junto con AgentMetrics totalNanoAiu.
- Final PR4a núcleo: 67de749 (tags fuera de la huella). Gates finales y repite del verificador del arreglo en marcha antes de fusionar.
- 10-12: FUSIONADO en master 2a609f0 (r8-pr4a, núcleo de la revisión) + 6ead400 (comentario con referencia interna quitado; grep privado 0). Gates finales 163/17/184/19.
- En marcha: carril r8-pr4a-vista (Sonnet, vista maqueta C, V1-V14) y carril r8-arreglos (Sonnet: AgentMetrics totalNanoAiu; LogTailReader líneas partidas, flaky c2Http). Después: verificadores de la vista (dos), uno para los arreglos.
- 10-12: el usuario PARÓ el carril de la vista (r8-pr4a-vista: 1 commit 3d8eb18 + 24 ficheros sin commit en el worktree) y el verificador de los arreglos (verif/r8-arreglos/A, a medias). r8-arreglos (35eed87, ca7ba86) con mis gates en verde 163/17/184/19, SIN verificar ni fusionar. Duda abierta: el chat no recibe uso de Copilot con -s (probar --usage-output-file en la VDI).
