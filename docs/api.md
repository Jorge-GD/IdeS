# IdeFalso — API HTTP (Entrega 3)

Referencia de las rutas HTTP servidas por `ide serve`.

## Seguridad y formato

- **Dirección:** escucha únicamente en `127.0.0.1:<puerto>` (puerto aleatorio).
- **Host permitido:** `127.0.0.1:<puerto>` o `localhost:<puerto>`. Cualquier otro `Host` devuelve `403`.
- **Origin permitido (métodos distintos de `GET`):** si existe cabecera `Origin`, debe ser `http://127.0.0.1:<puerto>` o `http://localhost:<puerto>`. Cualquier otro devuelve `403`.
- **Autenticación:** la primera petición lleva `?token=<64hex>`; el servidor responde con `Set-Cookie: idefalso_token=<token>; Path=/; HttpOnly; SameSite=Strict`. Las siguientes peticiones usan esa cookie. Sin token o con token inválido devuelve `401`.
- **Rutas de repositorio:** confinadas a la raíz real del repo tras resolver enlaces simbólicos. `..`, rutas absolutas o enlaces fuera del repo devuelven `403`.
- **Cuerpo de peticiones:** texto plano UTF-8. **Respuestas:** JSON UTF-8 (`Content-Type: application/json; charset=utf-8`).

## Tabla de rutas

| Método | Ruta | Parámetros query | Cuerpo | Respuesta principal | Errores |
|---|---|---|---|---|---|
| `GET` | `/` | `token` (1ª vez) | — | `302` a `/` con cookie o `200` `text/html` de la ventana (`src/ide/web/index.html`) | `401`, `403` |
| `GET` | `/web/<archivo>` | — | — | `200` recurso estático (`styles.css`, `core.js`, `app.js`) | `401`, `403`, `404` |
| `GET` | `/api/repos` | — | — | `{"repos":[{"id","path","javaHome","jdk","branch","model","handoffBytes","handoffUpdatedAt","pendingHandoff"}]}` | `401`, `403`, `500` |
| `GET` | `/api/files/tree` | `repo`, `path` (opcional, relativo) | — | `{"repo","path","entries":[{"name","path","dir","size","mtime"}]}` (sin `target/`, `build/`, `.git/`) | `400`, `401`, `403`, `404` |
| `GET` | `/api/files/read` | `repo`, `path` | — | `{"repo","path","mtime","size","encoding","eol","lines","content"}` | `400`, `401`, `403`, `404`, `415` |
| `PUT` | `/api/files/write` | `repo`, `path`, `expectedMtime`, `encoding` (opc.), `eol` (opc.), `force` (opc. `true`/`false`) | Texto plano del fichero | `{"ok":true,"repo","path","mtime","size","encoding","eol"}` | `400`, `401`, `403`, `409` |
| `GET` | `/api/files/search` | `repo`, `q`, `mode` (`name`\|`text`), `limit` (opc.) | — | `{"repo","mode","query","truncated","matches":[...]}` | `400`, `401`, `403`, `404` |
| `GET` | `/api/nav/outline` | `repo`, `file` | — | `{"repo","file","packageName","types":[...],"methods":[...],"fields":[...]}` | `400`, `401`, `403`, `404` |
| `GET` | `/api/nav/definition` | `repo`, `file`, `line`, `column` | — | `{"repo","file","line","column","candidates":[{"file","line","qualifiedName","kind","signature"}]}` | `400`, `401`, `403`, `404` |
| `GET` | `/api/nav/symbols` | `repo`, `q`, `kind` (`all`\|`type`\|`method`), `limit` (opc.) | — | `{"repo","query","types":[...],"methods":[...]}` | `400`, `401`, `403`, `404` |
| `GET` | `/api/nav/usages` | `repo`, `name`, `limit` (opc.) | — | `{"repo","name","usages":[{"file","line","column","snippet"}]}` | `400`, `401`, `403`, `404` |
| `POST` | `/api/agent/ask` | `repo`, `write` (opc.), `model` (opc.), `effort` (opc.), `noUpdate` (opc.) | Texto plano de la tarea | `202` `{"runId","repo","status":"running","redactions"}` | `400`, `401`, `403`, `404`, `409` |
| `GET` | `/api/agent/runs/<runId>/output` | `offset` (opc., def. `0`), `maxBytes` (opc.) | — | `{"runId","repo","status","done","exitCode","timedOut","offset","nextOffset","totalBytes","hasMore","text","replyRedactions","handoffStatus","handoffPending","handoffError"}` | `400`, `401`, `403`, `404` |
| `POST` | `/api/agent/runs/<runId>/cancel` | — | — | `{"ok":true,"runId","repo","cancelled","pids":[...]}` | `400`, `401`, `403`, `404` |
| `GET` | `/api/agent/context` | `repo` | — | `{"repo","model","globalInstructions","globalUpdatedAt","repoInstructions","repoInstructionsUpdatedAt","handoff","handoffUpdatedAt","chat":[{"timestamp","user","assistant"}],"pendingHandoff"}` | `400`, `401`, `403`, `404` |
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
