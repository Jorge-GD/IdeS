# IdeFalso — API HTTP (Entrega 3)

Referencia de las rutas HTTP servidas por `ide serve`.

## Seguridad y formato

- **Dirección:** escucha únicamente en `127.0.0.1:<puerto>` (puerto aleatorio).
- **Host permitido:** `127.0.0.1:<puerto>` o `localhost:<puerto>`. Cualquier otro `Host` devuelve `403`.
- **Origin permitido (métodos distintos de `GET`):** si existe cabecera `Origin`, debe ser `http://127.0.0.1:<puerto>` o `http://localhost:<puerto>`. Cualquier otro devuelve `403`.
- **Autenticación:** la primera petición lleva `?token=<64hex>`; el servidor responde con `Set-Cookie: idefalso_token=<token>; Path=/; HttpOnly; SameSite=Strict`. Las siguientes peticiones usan esa cookie. Sin token o con token inválido devuelve `401`.
- **Cabeceras defensivas:** todas las respuestas incluyen `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `Referrer-Policy: no-referrer` y `Cache-Control: no-store`. `GET /` incluye `Content-Security-Policy` con `frame-ancestors 'none'`, `base-uri 'none'` y `form-action 'none'`.
- **Rutas de repositorio:** confinadas a la raíz real del repo tras resolver enlaces simbólicos. `..`, rutas absolutas o enlaces fuera del repo devuelven `403`.
- **Cuerpo de peticiones:** texto plano UTF-8 (máximo `5 MB`; `2 MB` en `/api/agent/ask`). **Respuestas:** JSON UTF-8 (`Content-Type: application/json; charset=utf-8`).

## Tabla de rutas

| Método | Ruta | Parámetros query | Cuerpo | Respuesta principal | Errores |
|---|---|---|---|---|---|
| `GET` | `/` | `token` (1ª vez) | — | `302` a `/` con cookie o `200` `text/html` de la ventana (`src/ide/web/index.html`) | `401`, `403` |
| `GET` | `/web/<archivo>` | — | — | `200` recurso estático (`styles.css`, `core.js`, `app.js`, `editor.js`, `agent.js`, `palette.js`, `git.js`, `entrega.js`) | `401`, `403`, `404` |
| `GET` | `/api/repos` | — | — | `{"repos":[{"id","path","javaHome","jdk","branch","model","handoffBytes","handoffUpdatedAt","pendingHandoff"}]}` | `401`, `403`, `500` |
| `GET` | `/api/skills` | — | — | `{"skills":[{"id","title","sha12","source"}]}` | `401`, `403`, `500` |
| `GET` | `/api/files/tree` | `repo`, `path` (opcional, relativo) | — | `{"repo","path","entries":[{"name","path","dir","size","mtime"}]}` (sin `target/`, `build/`, `.git/`) | `400`, `401`, `403`, `404` |
| `GET` | `/api/files/read` | `repo`, `path` | — | `{"repo","path","mtime","size","encoding","eol","lines","content"}` | `400`, `401`, `403`, `404`, `415` |
| `PUT` | `/api/files/write` | `repo`, `path`, `expectedMtime`, `encoding` (opc.), `eol` (opc.), `force` (opc. `true`/`false`) | Texto plano del fichero | `{"ok":true,"repo","path","mtime","size","encoding","eol"}` | `400`, `401`, `403`, `409` |
| `DELETE` | `/api/files/delete` | `repo`, `path` | — | `{"ok":true,"deleted":true,"path"}` | `400`, `401`, `403`, `404` |
| `GET` | `/api/files/search` | `repo`, `q`, `mode` (`name`\|`text`), `limit` (opc.) | — | `{"repo","mode","query","truncated","matches":[...]}` | `400`, `401`, `403`, `404` |
| `GET` | `/api/nav/outline` | `repo`, `file` | — | `{"repo","file","packageName","types":[...],"methods":[...],"fields":[...]}` | `400`, `401`, `403`, `404` |
| `GET` | `/api/nav/definition` | `repo`, `file`, `line`, `column` | — | `{"repo","file","line","column","candidates":[{"file","line","qualifiedName","kind","signature"}]}` | `400`, `401`, `403`, `404` |
| `GET` | `/api/nav/symbols` | `repo`, `q`, `kind` (`all`\|`type`\|`method`), `limit` (opc.) | — | `{"repo","query","types":[...],"methods":[...]}` | `400`, `401`, `403`, `404` |
| `GET` | `/api/nav/usages` | `repo`, `name`, `limit` (opc.) | — | `{"repo","name","usages":[{"file","line","column","snippet"}]}` | `400`, `401`, `403`, `404` |
| `GET` | `/api/nav/mapa` | `repo`, `spec` o (`file` y `line`) o (`from` y `to`) | — | Vecindario (`seeds`, `callers`, `callees`, `impactCallers`, `tests`) o camino (`steps`) | `400`, `401`, `403`, `404` |
| `GET` | `/api/git/status` | `repo` | — | `{"repo","gitRepo","branch","headSha","snapshot":{"hasSnapshot","id","createdAt","headSha","changedCount"},"files":[{"path","code","xy","inSnapshotDelta","origPath"}]}` | `400`, `401`, `403`, `404` |
| `GET` | `/api/git/diff` | `repo`, `path`, `mode` (`snapshot`\|`head`, opc.) | — | `{"repo","gitRepo","path","mode","hasSnapshot","diff"}` | `400`, `401`, `403`, `404` |
| `POST` | `/api/git/snapshot` | `repo` | — | `{"ok":true,"repo","snapshot":{...}}` | `400`, `401`, `403`, `404` |
| `POST` | `/api/git/accept` | `repo`, `path` (opc.) | — | `{"ok":true,"repo","message","affectedPaths":[...],"snapshot":{...}}` | `400`, `401`, `403`, `404` |
| `POST` | `/api/git/discard` | `repo`, `path` (opc.) | — | `{"ok":true,"repo","message","affectedPaths":[...],"snapshot":{...}}` | `400`, `401`, `403`, `404`, `409` |
| `GET` | `/api/git/veredicto` | `repo` | — | `{"repo","hasFoto","fotoId","codeCount","newTestsCount","otherCount","warnings":[...],"veredicto":{...}}` | `400`, `401`, `404` |
| `POST` | `/api/git/verificar` | `repo`, `noWait` (opc.) | — | `{"repo","veredicto":{"status","passed","summary","executedTests","skippedTests","failedTests","warnings":[...],"failures":[...],"desactualizado"}}` | `400`, `401`, `404`, `409` |
| `GET` | `/api/pr/prepush` | `repo`, `titulo` (opc.) | — | `{"repo","branch","ok","hasOwnCommits","tituloPropuesto","cuerpoPropuesto","checks":[{"id","estado","detalle","ubicacion"}]}` | `400`, `401`, `403`, `404` |
| `GET` | `/api/pr/checks` | `repo` | — | `{"repo","branch","estado","ghAvailable","ghError","hasPr","prNumber","prTitle","prUrl","draft","baseBranch","noChecksReported","checks":[...],"missingChecks":[...],"failedLogs":[...]}` | `400`, `401`, `403`, `404` |
| `GET` | `/api/pr/envio` | `repo` | — | `{"repo","branch","headSha","remote","baseBranch","protectedBranch","ramaSuelta","ramaSueltaMotivo","tituloPropuesto","cuerpoPropuesto","remotes":[...],"commits":[...],"files":[...],"pr1Mal":[...]}` | `400`, `401`, `403`, `404` |
| `POST` | `/api/pr/commit` | `repo` | JSON `{"message","files":[...]}` | `{"hecho","motivo","salida"}` | `400`, `401`, `403`, `404` |
| `POST` | `/api/pr/push` | `repo` | JSON `{"visto","remoto","confirmarMal"}` | `{"hecho","motivo","salida"}`; con el HEAD suelto, `{"hecho":false,"motivo":"sin_rama"}` antes de llamar a git | `400`, `401`, `403`, `404` |
| `POST` | `/api/pr/crear` | `repo` | JSON `{"visto","titulo","cuerpo"}` | `{"hecho","motivo","salida"}`; con el HEAD suelto, `{"hecho":false,"motivo":"sin_rama"}` con la misma frase que el push (no `sin_subir`) | `400`, `401`, `403`, `404` |
| `POST` | `/api/sonar/cargar` | `repo` | Binario `.xlsx` | `{"repo","loaded":true,"analysisDateIso","pareceViejo","avisoViejo","byFile":[...],"byFamily":[...],"rows":[...]}`; con más de 24.000 incidencias (filas de datos, sin la cabecera) es un `400` que dice «24.000 incidencias» | `400`, `401`, `403`, `404`, `413` |
| `GET` | `/api/sonar` | `repo` | — | `{"repo","loaded",...}` | `400`, `401`, `403`, `404` |
| `POST` | `/api/agent/ask` | `repo`, `write` (opc.), `model` (opc.), `effort` (opc.), `skill` (opc., `"none"` desactiva), `noUpdate` (opc.), `test` (opc., `Clase[#método][,…]`, solo con `write`: el test que decide; si se manda y está vacío o en blanco es un `400` con la frase de la orden, no «sin test»: para no tener test, no se manda), `lanzarIgual` (opc., con `test`), `reintentar` (opc., sin cuerpo: repite el último `NO_PASA` con su fallo; `409` si ya hay una tarea de escritura en el repo, de otra ventana o de `ide ask`) | Texto plano de la tarea | `202` `{"runId","repo","status":"running","redactions"}` (y opc. `fotoId`, `fotoWarning`; en modo escritura, `test`, `intento` y `avisos`) | `400`, `401`, `403`, `404`, `409` |
| `GET` | `/api/agent/runs/<runId>/output` | `offset` (opc., def. `0`), `maxBytes` (opc.) | — | `{"runId","repo","status","done","exitCode","timedOut","offset","nextOffset","totalBytes","hasMore","text","replyRedactions","handoffStatus","handoffPending","handoffError","durationMs","model","effort","skill","totalTokens","costUsd","nanoAiu","premiumRequests"}`; en modo escritura añade el resultado de «Arreglar con el test que decide», el mismo de `ide ask --json`: `{"resultado" (`PASA`, `NO_PASA`, `TEST_TOCADO`, `TEST_YA_PASA`, `SIN_TEST`; `null` mientras trabaja),"test","orden","intento","fallo":[{"fichero","linea","mensaje"}],"avisos":[...],"agenteLanzado" (`true` si llegó a arrancar el agente; `false` si no se lanzó),"rechazo" (la frase de por qué no se lanzó, p. ej. un test que no ejecuta nada; `""` si no hubo rechazo),"coste":{...}}` | `400`, `401`, `403`, `404` |
| `POST` | `/api/agent/runs/<runId>/cancel` | — | — | `{"ok":true,"runId","repo","cancelled","pids":[...]}` | `400`, `401`, `403`, `404` |
| `GET` | `/api/agent/ultimo` | `repo` | — | `{"repo","hay"}`; con `hay:true`, también los campos del resultado (`resultado`,`test`,`orden`,`intento`,`fallo`,`avisos`,`agenteLanzado`,`rechazo`,`coste`) y `rama` (la rama al acabar) y `hora` (ISO-8601 UTC): el último resultado de una tarea de escritura del repo, lance la tarea la ventana o la orden (`ide ask --write`). Está en disco (`repos/<id>/ultimo.json`), así que sobrevive a reiniciar el servidor. Un rechazo (el test no decide nada y no se lanzó el agente) no es un resultado: no se guarda y da `hay:false` | `400`, `401`, `403`, `404` |
| `DELETE` | `/api/agent/ultimo` | `repo` | — | `{"ok":true,"repo"}`: el servidor olvida el último resultado (cerrar la tarjeta). También lo olvidan `POST /api/git/discard` sin `path`, `POST /api/handoff/update`, `ide descartar --todo` y empezar otra tarea de escritura (desde la ventana o desde la orden) | `400`, `401`, `403`, `404` |
| `GET` | `/api/agent/escritura` | `repo` | — | `{"repo","enCurso"}`: `true` si hay una tarea de escritura en curso en el repo (de la ventana, de otra ventana o de `ide ask --write`); lo lee del mismo cerrojo que da el `409` | `400`, `401`, `403`, `404` |
| `GET` | `/api/agent/context` | `repo` | — | `{"repo","model","effort","defaultSkill","writeDefaultSkill","availableModels":[...],"availableEfforts":[...],"globalInstructions","globalUpdatedAt","repoInstructions","repoInstructionsUpdatedAt","handoff","handoffUpdatedAt","tasksContent","tasksUpdatedAt","chat":[{"timestamp","user","assistant"}],"pendingHandoff"}`; cada línea del chat va cortada a 2.000 caracteres con «… (N caracteres más)» (`chat.md` queda entero) | `400`, `401`, `403`, `404` |
| `PUT` | `/api/agent/doc` | `repo`, `kind` (`global`\|`repo`\|`handoff`\|`tasks`) | Texto plano del documento | `{"ok":true,"repo","kind","content","updatedAt"}` | `400`, `401`, `403`, `404` |
| `POST` | `/api/agent/chat/new` | `repo` | — | `{"ok":true,"repo","archivedFile"}` | `400`, `401`, `403`, `404` |
| `GET` | `/api/handoff/pending` | `repo` | — | `{"repo","pending","runId","replacedPrevious","notice","diff","removedTrampas","removedDecisiones"}` | `400`, `401`, `403`, `404` |
| `POST` | `/api/handoff/update` | `repo` | — | `202` `{"runId","repo","status":"running"}` | `400`, `401`, `403`, `404`, `409` |
| `POST` | `/api/handoff/pending/apply` | `repo` | — | `{"ok":true,"repo","applied":true}` | `400`, `401`, `403`, `404`, `409` |
| `POST` | `/api/handoff/pending/discard` | `repo` | — | `{"ok":true,"repo","discarded":true}` | `400`, `401`, `403`, `404` |
| `GET` | `/api/tasks` | `repo` | — | `{"repo","tasks":[{"name","kind","port","dir","defaultArgs","envKeys","filter","steps","cmd"}]}` | `400`, `401`, `403`, `404` |
| `POST` | `/api/tasks/run` | `repo`, `task`, `arg` (repetible), `noWait` (opc.), `portAuto` (opc.) | — | `202` `{"runId","repo","task","kind","status","queued","message","lockHolder"}` | `400`, `401`, `403`, `404` |
| `GET` | `/api/tasks/runs/<runId>/output` | `offset` (opc.), `maxBytes` (opc.) | — | `{"runId","repo","task","kind","status","done","queued","pid","port","exitCode","message","offset","nextOffset","totalBytes","hasMore","text"}` | `400`, `401`, `403`, `404` |
| `POST` | `/api/tasks/stop` | `runId` o (`repo` y `task`) | — | `{"ok":true,"stopped":true,"pids":[...]}` | `400`, `401`, `403`, `404` |
| `GET` | `/api/guardian/status` | — | — | `{"lock","queue":[...],"runningTasks":[...],"services":[...],"externalMavenBuilds":[...],"externalJavaProcesses":[...]}` | `401`, `403`, `500` |
| `GET` | `/api/guardian/port` | `port` | — | `{"port","occupied","ownerType","owner","pid","proposedPort"}` | `400`, `401`, `403` |
| `GET` | `/api/status` | — | — | `{"ramFreeBytes","ramTotalBytes","heapUsedBytes","heapMaxBytes","managedActiveCount","externalJavaCount","activeJvms"}` | `401`, `403`, `500` |
