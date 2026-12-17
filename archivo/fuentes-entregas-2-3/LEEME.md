# Fuentes para las entregas 2 y 3 del kit

Copias de los scripts anteriores, limpias de datos del trabajo. No se ejecutan desde aquí: son el punto de partida de las piezas que faltan en el kit (ver su contrato, sección 8).

| Fichero | Para qué pieza | Qué tiene |
|---|---|---|
| `sonar-lector.ps1` | 8.3 `lib/xlsx.ps1`, `sonar.ps1` | Lectura del .xlsx de Sonar sin dependencias (zip + XML), cabecera por alias, filtro por severidad y tipo, la «unidad» de una incidencia, «¿sigue ahí?» y lo que un intento no puede tocar |
| `sonar-reglas.ps1` | 8.3 | Recetas por regla, mensajes que no se automatizan y prohibiciones en el diff |
| `sonar-xlsx-de-prueba.ps1` | 8.3, pruebas | Fabrica un .xlsx de prueba con `System.IO.Compression`: nunca hay un binario en el repo |
| `checks-pr-fragmentos.txt` | 8.4 `checks-pr.ps1` | `gh pr checks --json`, `gh run view --log-failed` y cómo se leían los fallos |
| `COPILOT-LECCIONES.md` | todas | Lo aprendido con Copilot CLI: opciones, créditos, fallos que dio por buenos, Sonar y escáneres |
| `copilot-codigo.md` | todas | El detalle de esas lecciones, con fichero:línea de los scripts anteriores (que ya no existen) |
