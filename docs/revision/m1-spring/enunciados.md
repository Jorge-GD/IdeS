# Banco `m1` (Spring / Spring Boot) — Enunciados y verificación Fase 0

## Resumen del reparto

- **Total tareas**: 15 (todas `oraculo.visible=false`, `suite.modo=paquetes`)
- **`apollo`**: 12
- **`spring-batch`**: 3
- **Con inyección Spring (`@Service`/`@Component`/`@RestController`/`@Configuration`)**: 10
- **Sin nombrar el fichero del arreglo (`nombra_fichero=no`)**: 9
- **`bench check m1`**: `Valen como ocultas: 15 de 15.`
- **Verificación 3× base (falla) / 3× origen (pasa)**: 15 de 15, tiempos `seg_juez` entre 4s y 20s (< 300s).
- **Medición `seg_orden_skill`** (desde raíz del worktree, sin red `-o`, con `MAVEN_ARGS=-Dmaven.gitcommitid.skip=true`): 15 de 15 con `rc=0`, entre 5s y 28s.

## Reglas F4 y F5 aplicadas

### F4 (Desolapado de tareas)
- **Candidatos probados sin red (`-o`)**:
  - `55fdcbb576eccfacb536b7ca5892d583ce2665e4` (`apollo-configservice`, `AppNamespaceServiceWithCacheTest`): **descartado** porque requiere `com.ctrip.framework.apollo:apollo-core:jar:2.5.0-SNAPSHOT`, artefacto snapshot no disponible en repositorios remotos ni en la caché local `.m2`.
  - `b67db2b20029a8e95377b599129d749dee19fb9b` (`apollo-audit/apollo-audit-impl`, `ApolloAuditSpanAspectTest`): **descartado** porque requiere `com.ctrip.framework.apollo:apollo-core:jar:2.2.0-SNAPSHOT`, artefacto snapshot no disponible en repositorios remotos ni en la caché local `.m2`.
  - `eec988382e4c90bbdaea7a9aacf3d2e8d0bb07a0` (base `735a70c75cf7b14d6b4ab3bc550912cb05e9f6bc`, `apollo-biz`, `ConfigChangeContentBuilderTest`): **aceptado** (pasa 3× en base `rc=1` y 3× en origen `rc=0`, `seg_juez=5s`, `seg_orden_skill=8s`, sin solapamiento de `ficheros_main` ni `commit_origen` con ninguna tarea).
- **Resultado**:
  - **`m1-09`** se sustituye por `eec988382e4c90bbdaea7a9aacf3d2e8d0bb07a0` (eliminando el solapamiento con `m1-06` en `apollo-portal/.../ItemService.java` y `ConfigServiceTest.java`).
  - **`m1-10`** conserva su definición original (`6b30c2c133b3c4eb63a0d5fb6ebaffd62a5208a2`..`d7cd9e7389648edd4dfe8a891a146f1d8c981f39`) al no haber otro candidato no solapado en `candidatos.tsv` que compile sin snapshot externo.

### F5 (Oráculo preexistente vs nuevo)
- **Regla**: Se clasifica cada tarea según si `oraculo.ficheros` en `commit.origen` contiene únicamente ficheros ya existentes en `commit.base` (`M`, preexistente) o al menos un fichero añadido (`A`, nuevo/mixto).
- **Recuento en el banco final (`m1-01`..`m1-15`)**:
  - **Oráculo solo preexistente (`M`)**: **9 tareas** (`m1-05`, `m1-06`, `m1-07`, `m1-08`, `m1-09`, `m1-11`, `m1-13`, `m1-14`, `m1-15`).
  - **Oráculo con al menos un fichero nuevo**: **6 tareas** (3 solo nuevo `A`: `m1-01`, `m1-04`, `m1-12`; y 3 mixto `A`+`M`: `m1-02`, `m1-03`, `m1-10`).

## Enunciados literales y trazabilidad

### m1-01 (`apollo`, `inyeccion=si`, `nombra_fichero=no`, `seg_juez=18s`, `seg_orden_skill=10s`)
- **Commit base**: `cd0d0ae4486b4e144030bf446e3dd7a2011bd71c`
- **Commit origen**: `4cbbdf7ed45487d28c9e059ad31021c5f43e4c33`
- **Ficheros main**: `apollo-portal/src/main/java/com/ctrip/framework/apollo/portal/controller/NamespaceController.java`
- **Oráculo**: `A` (nuevo)
- **Enunciado literal (`tarea.properties`)**:

> En el endpoint POST /apps/{appId}/envs/{env}/clusters/{clusterName}/missing-namespaces de apollo-portal, exige permiso de creacion de namespace para el appId indicado de modo que un usuario sin privilegios reciba HTTP 403 Forbidden.

### m1-02 (`apollo`, `inyeccion=si`, `nombra_fichero=no`, `seg_juez=20s`, `seg_orden_skill=21s`)
- **Commit base**: `254c0738a8285b63991380253664fafcd2179e5d`
- **Commit origen**: `cd0d0ae4486b4e144030bf446e3dd7a2011bd71c`
- **Ficheros main**: `apollo-portal/src/main/java/com/ctrip/framework/apollo/openapi/v1/controller/AppController.java, apollo-portal/src/main/java/com/ctrip/framework/apollo/portal/controller/AppController.java`
- **Oráculo**: `M, A` (mixto)
- **Enunciado literal (`tarea.properties`)**:

> En los controladores de creacion de aplicaciones en entorno (POST /apps/envs/{env} en portal y openapi v1), verifica el permiso usando el identificador de la aplicacion recibida para rechazar con HTTP 403 a usuarios sin permiso de creacion ni rol de admin de la app, permitiendo a admins de la app y usuarios con permiso.

### m1-03 (`apollo`, `inyeccion=si`, `nombra_fichero=no`, `seg_juez=6s`, `seg_orden_skill=10s`)
- **Commit base**: `cb86f52db6764daba5bbd74939b6ed812360fe68`
- **Commit origen**: `254c0738a8285b63991380253664fafcd2179e5d`
- **Ficheros main**: `apollo-configservice/src/main/java/com/ctrip/framework/apollo/configservice/util/AccessKeyUtil.java`
- **Oráculo**: `A, M` (mixto)
- **Enunciado literal (`tarea.properties`)**:

> Corrige la extraccion del appId en la autenticacion AccessKey para peticiones a /configfiles cuando la ruta contiene segmentos de cluster codificados o puntos (p.ej. %2e), evitando el bypass de firma y devolviendo 401 Unauthorized sin firma valida.

### m1-04 (`apollo`, `inyeccion=si`, `nombra_fichero=no`, `seg_juez=8s`, `seg_orden_skill=9s`)
- **Commit base**: `71fd30f345eb06bd47869a9ff67c6d8b2b06eb9f`
- **Commit origen**: `cb86f52db6764daba5bbd74939b6ed812360fe68`
- **Ficheros main**: `apollo-portal/src/main/java/com/ctrip/framework/apollo/openapi/v1/controller/NamespaceBranchController.java, apollo-portal/src/main/java/com/ctrip/framework/apollo/portal/controller/NamespaceBranchController.java`
- **Oráculo**: `A, A` (nuevo)
- **Enunciado literal (`tarea.properties`)**:

> Al consultar reglas de gray release en los controladores de ramas de namespace (portal y openapi v1), si la configuracion debe ocultarse al usuario actual, deniega el acceso lanzando AccessDeniedException con mensaje "Access is denied" sin invocar al servicio.

### m1-05 (`apollo`, `inyeccion=si`, `nombra_fichero=si`, `seg_juez=7s`, `seg_orden_skill=9s`)
- **Commit base**: `40a25df02afd4ac2050d15b2577ffbc4587d6f7c`
- **Commit origen**: `fdad94fe1b91a3bdfe824ecd1347d2ff1a8c8c26`
- **Ficheros main**: `apollo-portal/src/main/java/com/ctrip/framework/apollo/openapi/server/service/ServerItemOpenApiService.java`
- **Oráculo**: `M` (preexistente)
- **Enunciado literal (`tarea.properties`)**:

> En ServerItemOpenApiService (apollo-portal), al crear o actualizar un item, si la consulta previa del item existente falla con HttpStatusCodeException y estado 404 (NOT_FOUND), tratalo como item inexistente para crearlo; propaga cualquier otro codigo de error HTTP.

### m1-06 (`apollo`, `inyeccion=si`, `nombra_fichero=si`, `seg_juez=7s`, `seg_orden_skill=9s`)
- **Commit base**: `6ca0319decfacf886403d1eb4122ae29a0476003`
- **Commit origen**: `5d438a23f5b6604245b5f7a6b09a31781a3fdc34`
- **Ficheros main**: `apollo-portal/src/main/java/com/ctrip/framework/apollo/portal/service/ItemService.java`
- **Oráculo**: `M` (preexistente)
- **Enunciado literal (`tarea.properties`)**:

> En ItemService.revokeItem (apollo-portal), al comparar items existentes con los publicados, no incluyas en el changeSet de actualizacion los items cuyo valor no ha cambiado aunque difiera su lineNum.

### m1-07 (`apollo`, `inyeccion=si`, `nombra_fichero=no`, `seg_juez=17s`, `seg_orden_skill=28s`)
- **Commit base**: `cdaedad3cd85989e37c717e81ed050f46c6a8bcc`
- **Commit origen**: `a99e636d31e91191900e3d14b87204ccbd711d05`
- **Ficheros main**: `apollo-portal/src/main/java/com/ctrip/framework/apollo/portal/controller/ClusterController.java`
- **Oráculo**: `M` (preexistente)
- **Enunciado literal (`tarea.properties`)**:

> En la API legacy de creacion de clusters de apollo-portal, valida que el appId de la ruta coincida con el appId del payload; si no coinciden, lanza BadRequestException con el mensaje "AppId not equal. AppId in path = %s, AppId in payload = %s".

### m1-08 (`apollo`, `inyeccion=si`, `nombra_fichero=no`, `seg_juez=5s`, `seg_orden_skill=10s`)
- **Commit base**: `984ba07984b86ced6eb7af4cefd3fc816c7cf6e6`
- **Commit origen**: `cdaedad3cd85989e37c717e81ed050f46c6a8bcc`
- **Ficheros main**: `apollo-configservice/src/main/java/com/ctrip/framework/apollo/configservice/ConfigServiceAutoConfiguration.java, apollo-configservice/src/main/java/com/ctrip/framework/apollo/configservice/util/AccessKeyUtil.java`
- **Oráculo**: `M, M` (preexistente)
- **Enunciado literal (`tarea.properties`)**:

> En apollo-configservice, incluye los patrones /notifications y /notifications/* en el filtro de autenticacion de cliente y extrae correctamente el appId en peticiones de notificaciones v1 (rechazando appId invalidos como los que tienen espacios al final).

### m1-09 (`apollo`, `inyeccion=no`, `nombra_fichero=si`, `seg_juez=5s`, `seg_orden_skill=8s`)
- **Commit base**: `735a70c75cf7b14d6b4ab3bc550912cb05e9f6bc`
- **Commit origen**: `eec988382e4c90bbdaea7a9aacf3d2e8d0bb07a0`
- **Ficheros main**: `apollo-biz/src/main/java/com/ctrip/framework/apollo/biz/utils/ConfigChangeContentBuilder.java`
- **Verificación 3×/3×**: `base_rc=[1, 1, 1]`, `orig_rc=[0, 0, 0]`, `seg_juez=5`
- **Oráculo**: `M` (preexistente)
- **Enunciado literal (`tarea.properties`)**:

> En ConfigChangeContentBuilder (apollo-biz), al registrar una actualizacion de item, evita NullPointerException cuando el valor antiguo o el nuevo es null, registrando el cambio solo si ambos valores difieren.

### m1-10 (`apollo`, `inyeccion=si`, `nombra_fichero=no`, `seg_juez=5s`, `seg_orden_skill=9s`)
- **Commit base**: `6b30c2c133b3c4eb63a0d5fb6ebaffd62a5208a2`
- **Commit origen**: `d7cd9e7389648edd4dfe8a891a146f1d8c981f39`
- **Ficheros main**: `apollo-configservice/src/main/java/com/ctrip/framework/apollo/configservice/ConfigServiceAutoConfiguration.java, apollo-configservice/src/main/java/com/ctrip/framework/apollo/configservice/util/AccessKeyUtil.java`
- **Oráculo**: `A, M` (mixto)
- **Enunciado literal (`tarea.properties`)**:

> En apollo-configservice, registra /notifications/v2 en el filtro de autenticacion de cliente y valida que el appId extraido para rutas /configfiles/raw/ y notificaciones sea un identificador de cluster/namespace valido, devolviendo null si no lo es.

### m1-11 (`apollo`, `inyeccion=no`, `nombra_fichero=no`, `seg_juez=7s`, `seg_orden_skill=9s`)
- **Commit base**: `0d483cada192c15f3106cc7f4530e6523ea138b6`
- **Commit origen**: `09b8254afef21ab9c24325ef13324e98dcf45647`
- **Ficheros main**: `apollo-portal/src/main/java/com/ctrip/framework/apollo/portal/filter/UserTokenAuthenticationFilter.java`
- **Oráculo**: `M` (preexistente)
- **Enunciado literal (`tarea.properties`)**:

> En el filtro de autenticacion por token de usuario, cuando se supera el rate limit responde directamente con HTTP 429 (Too Many Requests), Content-Type application/json y cuerpo "{\"message\":\"Too Many Requests, the flow is limited\"}" sin usar sendError ni continuar la cadena de filtros.

### m1-12 (`apollo`, `inyeccion=si`, `nombra_fichero=no`, `seg_juez=4s`, `seg_orden_skill=8s`)
- **Commit base**: `eec988382e4c90bbdaea7a9aacf3d2e8d0bb07a0`
- **Commit origen**: `0d483cada192c15f3106cc7f4530e6523ea138b6`
- **Ficheros main**: `apollo-biz/src/main/java/com/ctrip/framework/apollo/biz/service/ItemService.java`
- **Oráculo**: `A` (nuevo)
- **Enunciado literal (`tarea.properties`)**:

> En apollo-biz, al guardar un item en un namespace gray, el limite de longitud del valor debe ser el del namespace padre.

### m1-13 (`spring-batch`, `inyeccion=no`, `nombra_fichero=si`, `seg_juez=7s`, `seg_orden_skill=9s`)
- **Commit base**: `02f38e239a43437893c4c077a743e1f4357300ce`
- **Commit origen**: `48b3235a6e41c9e9248acaa3875b47fe71aedf48`
- **Ficheros main**: `spring-batch-core/src/main/java/org/springframework/batch/core/job/flow/FlowStep.java`
- **Oráculo**: `M` (preexistente)
- **Enunciado literal (`tarea.properties`)**:

> En FlowStep, cuando un Job ejecuta un FlowStep seguido de un paso adicional, el estado del JobExecution debe mantenerse en BatchStatus.STARTED durante la ejecucion del paso adicional y terminar en BatchStatus.COMPLETED al finalizar el job.

### m1-14 (`spring-batch`, `inyeccion=no`, `nombra_fichero=si`, `seg_juez=7s`, `seg_orden_skill=5s`)
- **Commit base**: `2461e18f3c4f4ac61c4898032aec31d699993d4a`
- **Commit origen**: `87ef0291e775e88d5b93235ebc34927c3093e26b`
- **Ficheros main**: `spring-batch-core/src/main/java/org/springframework/batch/core/observability/BatchMetrics.java`
- **Oráculo**: `M` (preexistente)
- **Enunciado literal (`tarea.properties`)**:

> En el formateo de duraciones de observabilidad de Spring Batch (BatchMetrics), cuando la duracion es exactamente cero (Duration.ZERO), devuelve "0ms" en lugar de cadena vacia.

### m1-15 (`spring-batch`, `inyeccion=no`, `nombra_fichero=si`, `seg_juez=5s`, `seg_orden_skill=8s`)
- **Commit base**: `b0d1755fd5f6d3bc8c0db3ba9a0da76b64d74ba6`
- **Commit origen**: `8809b45188e8ef300835ff313467d96d18d5a70b`
- **Ficheros main**: `spring-batch-infrastructure/src/main/java/org/springframework/batch/item/file/mapping/RecordFieldSetMapper.java`
- **Oráculo**: `M` (preexistente)
- **Enunciado literal (`tarea.properties`)**:

> En RecordFieldSetMapper, soporta el mapeo de Java records vacios (sin componentes) devolviendo la instancia del record sin lanzar excepcion.
