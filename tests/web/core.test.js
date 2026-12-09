"use strict";

const test = require("node:test");
const assert = require("node:assert/strict");
const core = require("../../src/ide/web/core.js");

test("highlightJavaLine resalta keywords, anotaciones, cadenas, comentarios e identificadores con columna", () => {
  const line1 = '@Service // nota "falsa"';
  const r1 = core.highlightJavaLine(line1, false);
  assert.equal(r1.inBlockComment, false);
  assert.match(r1.html, /<span class="tok-ann">@Service<\/span>/);
  assert.match(r1.html, /<span class="tok-cm">\/\/ nota &quot;falsa&quot;<\/span>/);

  const line2 = 'public List<Order> find(String s) { return "http://a//b\\"c"; }';
  const r2 = core.highlightJavaLine(line2, false);
  assert.match(r2.html, /<span class="tok-kw">public<\/span>/);
  assert.match(r2.html, /<span class="tok-kw">return<\/span>/);
  assert.match(r2.html, /<span class="tok-str">&quot;http:\/\/a\/\/b\\&quot;c&quot;<\/span>/);
  assert.match(r2.html, /<span class="tok-id" data-col="8">List<\/span>&lt;<span class="tok-id" data-col="13">Order<\/span>&gt;/);
  assert.match(r2.html, /<span class="tok-id" data-col="20">find<\/span>/);
});

test("highlightJavaLine maneja comentarios de bloque multilinea y escapa HTML", () => {
  const a = core.highlightJavaLine("/* inicio <script>", false);
  assert.equal(a.inBlockComment, true);
  assert.match(a.html, /^<span class="tok-cm">\/\* inicio &lt;script&gt;<\/span>$/);

  const b = core.highlightJavaLine("   sigue comentario", a.inBlockComment);
  assert.equal(b.inBlockComment, true);
  assert.match(b.html, /<span class="tok-cm">   sigue comentario<\/span>/);

  const c = core.highlightJavaLine("   fin */ int x = 'a';", b.inBlockComment);
  assert.equal(c.inBlockComment, false);
  assert.match(c.html, /<span class="tok-cm">   fin \*\/<\/span> <span class="tok-kw">int<\/span> <span class="tok-id" data-col="15">x<\/span>/);
  assert.match(c.html, /<span class="tok-str">&#39;a&#39;<\/span>/);
});

test("renderCodeLines respeta limite de 3000 lineas y ficheros no Java", () => {
  const lines3000 = Array.from({ length: 3000 }, (_, i) => `int v${i} = ${i};`);
  const resOk = core.renderCodeLines(lines3000, "App.java", 5);
  assert.equal(resOk.highlighted, true);
  assert.match(resOk.html, /class="cline hl" data-line="5"/);
  assert.match(resOk.html, /<span class="tok-kw">int<\/span>/);

  const lines3001 = Array.from({ length: 3001 }, (_, i) => `int v${i} = ${i};`);
  const resBig = core.renderCodeLines(lines3001, "App.java", 1);
  assert.equal(resBig.highlighted, false);
  assert.doesNotMatch(resBig.html, /tok-kw/);
  assert.match(resBig.html, /class="cline hl" data-line="1"/);

  const resXml = core.renderCodeLines(["<project><name>a&b</name></project>"], "pom.xml", 1);
  assert.equal(resXml.highlighted, false);
  assert.match(resXml.html, /&lt;project&gt;&lt;name&gt;a&amp;b&lt;\/name&gt;&lt;\/project&gt;/);
});

test("parseFileRefs y renderMessageTextWithRefs detectan fichero:linea sin falsos positivos", () => {
  const text = [
    "Revisa src/main/java/com/acme/orders/OrderService.java:22 y OrderService.java:45:15.",
    "Tambien pom.xml:4 y application.yml:8.",
    "Ignora http://127.0.0.1:8080/api/repos, https://example.com:8443/x, las 12:30:45 y :8080.",
    "Texto con <tag> & comillas."
  ].join("\n");

  const refs = core.parseFileRefs(text);
  assert.deepEqual(
    refs.map((r) => ({ file: r.file, line: r.line, col: r.col })),
    [
      { file: "src/main/java/com/acme/orders/OrderService.java", line: 22, col: null },
      { file: "OrderService.java", line: 45, col: 15 },
      { file: "pom.xml", line: 4, col: null },
      { file: "application.yml", line: 8, col: null },
    ]
  );

  const html = core.renderMessageTextWithRefs(text);
  assert.match(html, /<button class="ref" type="button" data-file="src\/main\/java\/com\/acme\/orders\/OrderService\.java" data-line="22">src\/main\/java\/com\/acme\/orders\/OrderService\.java:22<\/button>/);
  assert.match(html, /<button class="ref" type="button" data-file="OrderService\.java" data-line="45" data-col="15">OrderService\.java:45:15<\/button>/);
  assert.match(html, /http:\/\/127\.0\.0\.1:8080\/api\/repos/);
  assert.match(html, /&lt;tag&gt; &amp; comillas\./);
  assert.match(html, /<br>/);
});

test("parseUnifiedDiff, sliceDiffLines y buildHandoffCardModel montan tarjeta y avisos", () => {
  const rawDiff = [
    "diff --git a/handoff.md b/handoff.md",
    "index 1111111..2222222 100644",
    "--- a/handoff.md",
    "+++ b/handoff.md",
    "@@ -10,6 +10,12 @@",
    " ## Estado actual",
    "-Rama master. Pendiente",
    "+Rama master. Tope 30% verificado",
    "+Nuevo detalle 1",
    "+Nuevo detalle 2",
    "+Nuevo detalle 3",
    "+Nuevo detalle 4",
    "+Nuevo detalle 5",
    "+Nuevo detalle 6",
    "+Nuevo detalle 7",
    "+Nuevo detalle 8",
    " ## Decisiones",
  ].join("\n");

  const parsed = core.parseUnifiedDiff(rawDiff);
  assert.equal(parsed.section, "Estado actual");
  assert.equal(parsed.lines.length, 12);
  assert.deepEqual(parsed.lines[0], { ln: 10, type: "ctx", text: "## Estado actual" });
  assert.deepEqual(parsed.lines[1], { ln: 11, type: "del", text: "Rama master. Pendiente" });
  assert.deepEqual(parsed.lines[2], { ln: 11, type: "add", text: "Rama master. Tope 30% verificado" });

  const collapsed = core.sliceDiffLines(parsed.lines, false);
  assert.equal(collapsed.shown.length, 8);
  assert.equal(collapsed.extra, 4);

  const expanded = core.sliceDiffLines(parsed.lines, true);
  assert.equal(expanded.shown.length, 12);
  assert.equal(expanded.extra, 0);

  const card = core.buildHandoffCardModel({
    pending: true,
    diff: rawDiff,
    removedTrampas: 1,
    removedDecisiones: 2,
    replacedPrevious: true,
    notice: "Sustituye la anterior",
  }, false);
  assert.equal(card.section, "Estado actual");
  assert.equal(card.extra, 4);
  assert.equal(card.deletionWarning, "AVISO: borra 3 líneas de Trampas/Decisiones (Trampas: 1, Decisiones: 2).");
  assert.equal(card.notice, "Sustituye la anterior");
});

test("sesion por repo en storage guarda ficheros abiertos MRU, cursor y tolera corrupcion", () => {
  const mem = new Map();
  const storage = {
    getItem(k) { return mem.has(k) ? mem.get(k) : null; },
    setItem(k, v) { mem.set(k, String(v)); },
  };

  let s = core.loadRepoSession(storage, "orders-api");
  assert.equal(s.activeFile, "");
  assert.deepEqual(s.openFiles, []);
  assert.equal(s.codeOpen, true);

  s = core.recordOpenFile(s, "src/A.java", 10, 3);
  s = core.recordOpenFile(s, "src/B.java", 20, 5);
  s = core.recordOpenFile(s, "src/A.java", 42, 7);
  s = core.updateCursor(s, "src/A.java", 45, 9);
  core.saveRepoSession(storage, "orders-api", s);

  const loaded = core.loadRepoSession(storage, "orders-api");
  assert.equal(loaded.activeFile, "src/A.java");
  assert.deepEqual(loaded.openFiles, ["src/A.java", "src/B.java"]);
  assert.deepEqual(loaded.cursors["src/A.java"], { line: 45, col: 9 });
  assert.deepEqual(loaded.cursors["src/B.java"], { line: 20, col: 5 });

  // Otro repo no se mezcla
  const other = core.loadRepoSession(storage, "billing-core");
  assert.equal(other.activeFile, "");
  assert.deepEqual(other.openFiles, []);

  // JSON corrupto no rompe
  storage.setItem("idefalso.session.broken", "{no-json");
  const recovered = core.loadRepoSession(storage, "broken");
  assert.deepEqual(recovered.openFiles, []);
  assert.equal(recovered.codeOpen, true);
});

test("utilidades puras: identifierAt, offsetToLineCol, parseTaskArgs, formatOutlineKind, formatBytesGb, trimLeftPath", () => {
  assert.equal(core.identifierAt("    order.addItem(item);", 12), "addItem");
  assert.equal(core.identifierAt("    order.addItem(item);", 10), "order");
  assert.equal(core.identifierAt("    ", 2), "");

  assert.deepEqual(core.offsetToLineCol("uno\ndos\ntres", 6), { line: 2, col: 3 });
  assert.deepEqual(core.parseTaskArgs('arg0 "con espacios" \'simple\''), ["arg0", "con espacios", "simple"]);
  assert.equal(core.formatOutlineKind("CLASS"), "Clase");
  assert.equal(core.formatOutlineKind("INTERFACE"), "Interfaz");
  assert.equal(core.formatOutlineKind("METHOD"), "Método");
  assert.equal(core.trimLeftPath("src/main/java/com/acme/OrderService.java"), "…/acme/OrderService.java");
  assert.equal(core.formatBytesGb(2.4 * 1024 * 1024 * 1024), "2,4 GB");
});

test("mergePaletteItems no repite simbolos del fichero abierto ni ficheros abiertos y conserva sobrecargas y otros ficheros", () => {
  const openFile = "src/com/acme/service/OrderService.java";
  const localItems = [
    {
      label: "OrderService.java",
      hint: "Abierto · …/service/OrderService.java",
      filePath: openFile,
      title: openFile,
      act: () => "open-file",
    },
    {
      label: "OrderService",
      hint: "Clase · :10",
      symbol: { file: openFile, kind: "Clase", name: "OrderService", line: 10 },
      act: () => "sym-class",
    },
    {
      label: "calculate",
      hint: "Método · :25",
      symbol: { file: openFile, kind: "Método", name: "calculate", line: 25 },
      act: () => "sym-calc-25",
    },
    {
      label: "calculate",
      hint: "Método · :40",
      symbol: { kind: "Método", name: "calculate", line: 40 },
      act: () => "sym-calc-40",
    },
  ];
  const remoteFiles = [
    { path: openFile },
    { path: "src/com/acme/service/OrderHelper.java" },
  ];
  const remoteSymbols = {
    types: [
      {
        simpleName: "OrderService",
        qualifiedName: "com.acme.service.OrderService",
        kind: "CLASS",
        file: "src\\com\\acme\\service\\OrderService.java",
        line: 10,
      },
      {
        simpleName: "OrderHelper",
        qualifiedName: "com.acme.service.OrderHelper",
        kind: "CLASS",
        file: "src/com/acme/service/OrderHelper.java",
        line: 5,
      },
    ],
    methods: [
      {
        name: "calculate",
        signature: "calculate(Order)",
        file: openFile,
        startLine: 25,
      },
      {
        name: "calculate",
        signature: "calculate(Order, boolean)",
        file: openFile,
        startLine: 40,
      },
      {
        name: "calculate",
        signature: "calculate(Order, DiscountPolicy)",
        file: openFile,
        startLine: 55,
      },
      {
        name: "calculate",
        signature: "calculate(Money)",
        file: "src/com/acme/pricing/PricingService.java",
        startLine: 25,
      },
    ],
  };

  const merged = core.mergePaletteItems(localItems, remoteFiles, remoteSymbols, openFile);
  assert.equal(merged.filter((i) => i.label === "OrderService").length, 1);
  assert.equal(merged.filter((i) => i.label === "OrderHelper").length, 1);
  assert.equal(merged.filter((i) => i.label === "OrderService.java").length, 1);
  assert.equal(merged.filter((i) => i.label === "OrderHelper.java").length, 1);

  const calcs = merged.filter((i) => i.label === "calculate");
  assert.equal(calcs.length, 4);
  assert.deepEqual(
    calcs.map((c) => ({ file: c.symbol.file || openFile, line: c.symbol.line })),
    [
      { file: openFile, line: 25 },
      { file: openFile, line: 40 },
      { file: openFile, line: 55 },
      { file: "src/com/acme/pricing/PricingService.java", line: 25 },
    ]
  );
});

test("formatAgentErrorBanner evita prefijos duplicados en errores clasificados de Copilot", () => {
  assert.equal(
    core.formatAgentErrorBanner({
      status: "failed",
      handoffError: "Copilot: cuota agotada: You have exceeded your monthly quota",
    }),
    "Copilot: cuota agotada: You have exceeded your monthly quota"
  );
  assert.equal(
    core.formatAgentErrorBanner({
      status: "failed",
      handoffError: "Fallo generico",
    }),
    "El agente terminó con error: Fallo generico"
  );
  assert.equal(
    core.formatAgentErrorBanner({
      status: "completed",
      handoffStatus: "UPDATE_FAILED",
      handoffError: "Copilot: red: read ECONNRESET",
    }),
    "Copilot: red: read ECONNRESET"
  );
  assert.equal(
    core.formatAgentErrorBanner({
      status: "completed",
      handoffStatus: "REJECTED",
      handoffError: "Faltan secciones",
    }),
    "Propuesta de handoff descartada: Faltan secciones"
  );
});

test("R5-7: un rechazo sin agente lanzado sale con la frase del servidor, sin «El agente terminó con error», y la vista no mira exitCode ni timedOut", () => {
  const frase = "El test 'BarTest' deja tests saltados o desactivados (1). No se ha lanzado el agente.";
  for (const extra of [{ exitCode: 0, timedOut: false }, { exitCode: 1, timedOut: false }, { exitCode: 0, timedOut: true }, {}]) {
    assert.equal(
      core.formatAgentErrorBanner(Object.assign({ status: "failed", agenteLanzado: false, rechazo: frase, handoffError: frase }, extra)),
      frase,
      `el servidor dice que no se lanzó: ${JSON.stringify(extra)}`
    );
  }
  assert.equal(
    core.formatAgentErrorBanner({ status: "failed", agenteLanzado: false, rechazo: frase, handoffError: "" }),
    frase,
    "la frase del rechazo manda aunque handoffError venga vacío"
  );
});

test("R5-7: con el agente lanzado que falla, la vista sigue diciendo «El agente terminó con error», sea cual sea la salida", () => {
  for (const extra of [{ exitCode: 1, timedOut: false }, { exitCode: 0, timedOut: false }, { exitCode: 0, timedOut: true }]) {
    assert.equal(
      core.formatAgentErrorBanner(Object.assign({ status: "failed", agenteLanzado: true, rechazo: "", handoffError: "Fallo generico" }, extra)),
      "El agente terminó con error: Fallo generico",
      JSON.stringify(extra)
    );
  }
  assert.equal(
    core.formatAgentErrorBanner({ status: "failed", exitCode: 0, timedOut: false, handoffError: "Fallo generico" }),
    "El agente terminó con error: Fallo generico",
    "sin el dato del servidor no se adivina que el agente no se lanzó"
  );
  assert.equal(
    core.formatAgentErrorBanner({ status: "failed", agenteLanzado: true, handoffError: "Copilot: red: read ECONNRESET" }),
    "Copilot: red: read ECONNRESET"
  );
  assert.equal(core.formatAgentErrorBanner({ status: "failed", agenteLanzado: true, handoffError: "" }), "");
});

test("C2: MAX_LIVE_STREAM_CHARS, appendBoundedText e isScrolledNearBottom", () => {
  assert.equal(core.MAX_LIVE_STREAM_CHARS, 65536);

  const small = core.appendBoundedText("hola ", "mundo", core.MAX_LIVE_STREAM_CHARS);
  assert.deepEqual(small, {
    text: "hola mundo",
    truncated: false,
    appended: "mundo",
  });

  const current60k = "a".repeat(60000);
  const chunk10k = "b".repeat(10000) + "FIN";
  const over = core.appendBoundedText(current60k, chunk10k, core.MAX_LIVE_STREAM_CHARS);
  assert.equal(over.truncated, true);
  assert.equal(over.text.length, 65536);
  assert.equal(over.text.endsWith("FIN"), true);
  assert.equal(over.text.startsWith("a"), true);

  // Chunk mayor que maxChars por si solo (70 KB)
  const chunk70k = "x".repeat(70 * 1024 - 3) + "END";
  const overSingle = core.appendBoundedText("prev", chunk70k, core.MAX_LIVE_STREAM_CHARS);
  assert.equal(overSingle.truncated, true);
  assert.equal(overSingle.text.length, 65536);
  assert.equal(overSingle.text.endsWith("END"), true);

  // isScrolledNearBottom: en fondo, dentro de umbral (24 px) y arriba leyendo
  assert.equal(core.isScrolledNearBottom(700, 300, 1000, 24), true);
  assert.equal(core.isScrolledNearBottom(676, 300, 1000, 24), true);
  assert.equal(core.isScrolledNearBottom(675, 300, 1000, 24), false);
  assert.equal(core.isScrolledNearBottom(100, 300, 1000, 24), false);
  assert.equal(core.isScrolledNearBottom(0, 300, 200, 24), true);
});

test("C3: isLatestSeq, computePollBackoffMs y shouldAbortPolling", () => {
  assert.equal(core.isLatestSeq(3, 3), true);
  assert.equal(core.isLatestSeq(2, 3), false);
  assert.equal(core.isLatestSeq(0, 1), false);

  assert.equal(core.computePollBackoffMs(1, 500, 8000), 500);
  assert.equal(core.computePollBackoffMs(2, 500, 8000), 1000);
  assert.equal(core.computePollBackoffMs(3, 500, 8000), 2000);
  assert.equal(core.computePollBackoffMs(4, 500, 8000), 4000);
  assert.equal(core.computePollBackoffMs(5, 500, 8000), 8000);
  assert.equal(core.computePollBackoffMs(8, 500, 8000), 8000);

  assert.equal(core.shouldAbortPolling(1, 5), false);
  assert.equal(core.shouldAbortPolling(2, 5), false);
  assert.equal(core.shouldAbortPolling(3, 5), false);
  assert.equal(core.shouldAbortPolling(4, 5), false);
  assert.equal(core.shouldAbortPolling(5, 5), true);
  assert.equal(core.shouldAbortPolling(6, 5), true);
});

test("C6: guardianServiceSignature detecta cambios en servicios y tareas y es estable en reposo", () => {
  const g1 = { services: [{ repo: "orders", port: 8080, pid: 1234 }] };
  const t1 = [
    { name: "build", kind: "build", port: 0 },
    { name: "run", kind: "service", port: 8080 },
  ];
  const sig1 = core.guardianServiceSignature(g1, t1);
  const sig1Copy = core.guardianServiceSignature(
    { services: [{ repo: "orders", port: 8080, pid: 1234 }] },
    [{ name: "build", kind: "build", port: 0 }, { name: "run", kind: "service", port: 8080 }]
  );
  assert.equal(sig1, sig1Copy);

  const gAdded = {
    services: [
      { repo: "orders", port: 8080, pid: 1234 },
      { repo: "billing", port: 8081, pid: 5678 },
    ],
  };
  assert.notEqual(core.guardianServiceSignature(gAdded, t1), sig1);

  const gStopped = { services: [] };
  assert.notEqual(core.guardianServiceSignature(gStopped, t1), sig1);

  const tChangedPort = [
    { name: "build", kind: "build", port: 0 },
    { name: "run", kind: "service", port: 8090 },
  ];
  assert.notEqual(core.guardianServiceSignature(g1, tChangedPort), sig1);
});

test("Fase 1B: formatAgentMetrics, loadAgentPrefs/saveAgentPrefs y buildAskQuery", () => {
  const full = core.formatAgentMetrics({
    model: "haiku",
    effort: "medium",
    skill: "java-arreglar-v2",
    durationMs: 4250,
    totalTokens: 12400,
    costUsd: 0.0042,
  });
  assert.match(full, /haiku/);
  assert.match(full, /medium/);
  assert.match(full, /skill: java-arreglar-v2/);
  assert.match(full, /4,3 s/);
  assert.match(full, /\$0\.0042/);

  const copilot = core.formatAgentMetrics({
    model: "gpt-5",
    durationMs: 1200,
    nanoAiu: 150000000,
  });
  assert.match(copilot, /0,15 cr/);
  assert.equal(core.formatAgentMetrics(null), "");

  const mem = new Map();
  const storage = {
    getItem(k) { return mem.has(k) ? mem.get(k) : null; },
    setItem(k, v) { mem.set(k, String(v)); },
  };
  core.saveAgentPrefs(storage, "demo", { model: "sonnet", effort: "high", skill: "java-arreglar-v2" });
  assert.deepEqual(core.loadAgentPrefs(storage, "demo"), {
    model: "sonnet",
    effort: "high",
    skill: "java-arreglar-v2",
  });
  storage.setItem("idefalso.agentPrefs.broken", "{bad-json");
  assert.deepEqual(core.loadAgentPrefs(storage, "broken"), { model: "", effort: "", skill: "" });

  const q = core.buildAskQuery("mi-repo", {
    write: true,
    model: "sonnet",
    effort: "high",
    skill: "java-arreglar-v2",
  });
  assert.equal(q, "repo=mi-repo&write=true&model=sonnet&effort=high&skill=java-arreglar-v2");
});

test("A1c: buildAskQuery lleva el test que decide, «lanzar igual» y «reintentar» solo cuando valen", () => {
  assert.equal(core.buildAskQuery("r", { write: true, test: "BarTest#m" }), "repo=r&write=true&test=BarTest%23m");
  assert.equal(core.buildAskQuery("r", { write: true, test: "  BarTest#m  ", lanzarIgual: true }), "repo=r&write=true&test=BarTest%23m&lanzarIgual=true");
  assert.equal(core.buildAskQuery("r", { write: true, reintentar: true }), "repo=r&write=true&reintentar=true");
  // el servidor solo mira test con escritura, y reintentar va sin test: la ventana no manda lo que no vale
  assert.equal(core.buildAskQuery("r", { write: false, test: "BarTest#m" }), "repo=r&write=false");
  assert.equal(core.buildAskQuery("r", { write: true, test: "BarTest#m", reintentar: true }), "repo=r&write=true&reintentar=true");
  assert.equal(core.buildAskQuery("r", { write: true, test: "", lanzarIgual: true }), "repo=r&write=true", "lanzarIgual sin test no se manda");
  assert.equal(core.buildAskQuery("r", { write: false, reintentar: true }), "repo=r&write=false", "reintentar es de escritura");
});

test("A1c: buildVeredictoViewModel deja el nombre del test en cada fallo para «Arreglar con este test»", () => {
  const vm = core.buildVeredictoViewModel(
    { hasFoto: true, warnings: [] },
    { status: "ROJO", passed: false, executedTests: 2, skippedTests: 0, failedTests: 1,
      failures: [{ test: "com.acme.BarTest.m", file: "src/test/java/com/acme/BarTest.java", line: 7, message: "boom" }], warnings: [] });
  assert.equal(vm.details[0].test, "com.acme.BarTest.m");
});

test("buildSideBySideDiff empareja borrados, anadidos y contexto", () => {
  const diff = [
    "@@ -10,4 +10,4 @@",
    " int a = 1;",
    "-int b = 2;",
    "+int b = 3;",
    "+int c = 4;",
    " return a + b;",
  ].join("\n");
  const rows = core.buildSideBySideDiff(diff);
  assert.equal(rows[0].isHunk, true);
  assert.equal(rows[1].leftType, "ctx");
  assert.equal(rows[1].leftNum, 10);
  assert.equal(rows[2].leftType, "del");
  assert.equal(rows[2].rightType, "add");
  assert.equal(rows[2].leftText, "int b = 2;");
  assert.equal(rows[2].rightText, "int b = 3;");
  assert.equal(rows[3].leftType, "empty");
  assert.equal(rows[3].rightType, "add");
  assert.equal(rows[4].leftNum, 12);
  assert.equal(rows[4].rightNum, 13);
});

test("parseFileRefs reconoce sintaxis Maven File.java:[linea,col]", () => {
  const refs = core.parseFileRefs("[ERROR] /repo/src/main/java/App.java:[42,13] cannot find symbol");
  assert.equal(refs.length, 1);
  assert.equal(refs[0].file, "/repo/src/main/java/App.java");
  assert.equal(refs[0].line, 42);
  assert.equal(refs[0].col, 13);
});

test("extractTaskErrorSnippet prioriza lineas de error Maven o stacktrace", () => {
  const log = "line1\nline2\n[INFO] Compiling\n[ERROR] COMPILATION ERROR :\n[ERROR] App.java:[5,1]\n[INFO] 1 error\n";
  const snip = core.extractTaskErrorSnippet(log, 10);
  assert.match(snip, /COMPILATION ERROR/);
  assert.match(snip, /App\.java:\[5,1\]/);
});

test("pushNavHistory y stepNavHistory navegan atras, adelante y truncan rama", () => {
  let h = core.pushNavHistory(null, { repo: "r1", path: "A.java", line: 10 });
  h = core.pushNavHistory(h, { repo: "r1", path: "A.java", line: 10 });
  assert.equal(h.entries.length, 1);
  h = core.pushNavHistory(h, { repo: "r1", path: "B.java", line: 20 });
  const back = core.stepNavHistory(h, -1);
  assert.equal(back.entry.path, "A.java");
  const fwd = core.stepNavHistory(back.hist, 1);
  assert.equal(fwd.entry.path, "B.java");
  const branch = core.pushNavHistory(back.hist, { repo: "r1", path: "C.java", line: 5 });
  assert.equal(branch.entries.length, 2);
  assert.equal(branch.entries[1].path, "C.java");
});

test("findTestTargetAtLine detecta metodo @Test, clase Test e ignora produccion", () => {
  const testLines = [
    "package demo;",
    "class CalcTest {",
    "  @Test",
    "  void sumaBasica() {",
    "    assertEquals(2, 1 + 1);",
    "  }",
    "}",
  ];
  const m = core.findTestTargetAtLine("src/test/java/demo/CalcTest.java", testLines, 5);
  assert.deepEqual(m, { className: "CalcTest", methodName: "sumaBasica", spec: "CalcTest#sumaBasica" });
  const cls = core.findTestTargetAtLine("src/test/java/demo/CalcTest.java", testLines, 2);
  assert.deepEqual(cls, { className: "CalcTest", methodName: "", spec: "CalcTest" });
  assert.equal(core.findTestTargetAtLine("src/main/java/demo/Calc.java", ["class Calc {}"], 1), null);
});

test("formatMapaPrompt formatea centro, llamadores, llamados y tests", () => {
  const txt = core.formatMapaPrompt({
    found: true,
    spec: "Calc.add",
    seeds: [{ label: "Calc.add/2", path: "src/Calc.java", line: 4 }],
    callers: [{ label: "Main.run/0", path: "src/Main.java", line: 9 }],
    callees: [{ label: "Calc.helper/1", path: "src/Calc.java", line: 8 }],
    tests: [{ name: "CalcTest", path: "src/CalcTest.java", line: 3 }],
  });
  assert.match(txt, /Calc\.add\/2/);
  assert.match(txt, /Main\.run\/0/);
  assert.match(txt, /Calc\.helper\/1/);
  assert.match(txt, /CalcTest/);
});

test("resolveUiSkillValue aplica writeDefaultSkill al marcar escribir y respeta 'none' elegido", () => {
  const skills = [{ id: "java-arreglar-v2" }, { id: "otra" }];
  const ctx = { defaultSkill: "", writeDefaultSkill: "java-arreglar-v2" };
  assert.equal(core.resolveUiSkillValue({ skill: "" }, ctx, false, skills), "none");
  assert.equal(core.resolveUiSkillValue({ skill: "" }, ctx, true, skills), "java-arreglar-v2");
  assert.equal(core.resolveUiSkillValue({ skill: "none" }, ctx, true, skills), "none");
  assert.equal(core.resolveUiSkillValue({ skill: "otra" }, ctx, true, skills), "otra");
});

test("buildVeredictoViewModel cubre los 6 veredictos, desactualizado, SIN_CAMBIOS, verifying, texto honrado y fusion sin duplicados", () => {
  const cases = [
    { status: "VERDE", passed: true, executedTests: 18, skippedTests: 0, failedTests: 0, warnings: [], tone: "st-verde", autoOpen: false },
    { status: "VERDE, con avisos", passed: true, executedTests: 18, skippedTests: 0, failedTests: 0, warnings: [{ code: "TOCA_TESTS", message: "TOCA_TESTS: BarTest.java", paths: ["BarTest.java"] }], tone: "st-warn", autoOpen: false },
    { status: "ROJO", passed: false, executedTests: 18, skippedTests: 0, failedTests: 2, failures: [{ test: "BarTest#m", message: "BarTest.java:12 expected 1" }], warnings: [], tone: "st-err", autoOpen: true },
    { status: "NO_COMPILA", passed: false, executedTests: 0, skippedTests: 0, failedTests: 0, firstCompileError: "Foo.java:42: error: cannot find symbol", warnings: [], tone: "st-err", autoOpen: true },
    { status: "FALLO_BUILD", passed: false, executedTests: 0, skippedTests: 0, failedTests: 0, summary: "fallo de build: [ERROR] Non-parseable POM /repo/pom.xml @ line 1, column 3", warnings: [], tone: "st-err", autoOpen: true },
    { status: "SIN_TESTS", passed: false, executedTests: 0, skippedTests: 4, warnings: [], tone: "st-warn", autoOpen: false },
    { status: "TIEMPO", passed: false, executedTests: 0, skippedTests: 0, warnings: [], tone: "st-err", autoOpen: false },
  ];
  for (const c of cases) {
    const vm = core.buildVeredictoViewModel({ hasFoto: true, warnings: [] }, c);
    assert.equal(vm.tone, c.tone, c.status);
    assert.equal(vm.autoOpen, c.autoOpen, c.status);
    assert.doesNotMatch(vm.msg, /\b(hecho|correcto|arreglado)\b/i);
    assert.doesNotMatch(vm.statusText, /\b(hecho|correcto|arreglado)\b/i);
  }

  // desactualizado
  const staleVm = core.buildVeredictoViewModel(
    { hasFoto: true, warnings: [] },
    { status: "VERDE", passed: true, executedTests: 5, skippedTests: 0, failedTests: 0, desactualizado: true, warnings: [] }
  );
  assert.equal(staleVm.stale, true);
  assert.equal(staleVm.tone, "st-warn");

  // SIN_CAMBIOS: sin ruta y nunca junto a otro aviso
  const noChangesVm = core.buildVeredictoViewModel(
    {
      hasFoto: true,
      warnings: [
        { code: "SIN_CAMBIOS", message: "SIN_CAMBIOS: el agente no ha modificado ficheros", paths: ["Foo.java"] },
        { code: "TOCA_TESTS", message: "TOCA_TESTS: BarTest.java", paths: ["BarTest.java"] },
      ],
    },
    null
  );
  assert.equal(noChangesVm.details.length, 1);
  assert.equal(noChangesVm.details[0].code, "SIN_CAMBIOS");
  assert.equal(noChangesVm.details[0].file, "");
  assert.equal(noChangesVm.details[0].line, 0);

  // verifying: true
  const verifyingVm = core.buildVeredictoViewModel({ hasFoto: true, warnings: [] }, null, { verifying: true });
  assert.match(verifyingVm.pill, /Verificando/);
  assert.equal(verifyingVm.tone, "st-warn");

  // fusion sin duplicados de parteA.warnings + veredicto.warnings
  const dupW = { code: "TOCA_BUILD", message: "TOCA_BUILD: pom.xml", paths: ["pom.xml"] };
  const mergedVm = core.buildVeredictoViewModel(
    { hasFoto: true, warnings: [dupW] },
    { status: "VERDE, con avisos", passed: true, executedTests: 3, skippedTests: 0, failedTests: 0, warnings: [dupW, { code: "SIN_TEST", message: "SIN_TEST: Foo", paths: ["src/Foo.java"] }] }
  );
  assert.equal(mergedVm.details.filter((d) => d.code === "TOCA_BUILD").length, 1);
  assert.equal(mergedVm.details.length, 2);
});

test("extractProblemLocation extrae fichero:linea, Maven, POM y fallback a paths[0] salvo BORRA/SIN_CAMBIOS", () => {
  assert.deepEqual(core.extractProblemLocation("Error en File.java:42 aqui", "FALLO", []), { file: "File.java", line: 42 });
  assert.deepEqual(core.extractProblemLocation("[ERROR] src/Foo.java:[12,5] cannot find symbol", "COMPILACION", []), { file: "src/Foo.java", line: 12 });
  assert.deepEqual(
    core.extractProblemLocation("Non-parseable POM /ruta/pom.xml: end tag @ line 1, column 3", "FALLO_BUILD", []),
    { file: "/ruta/pom.xml", line: 1 }
  );
  assert.deepEqual(core.extractProblemLocation("Sin linea explicita", "TOCA_TESTS", ["src/test/BarTest.java"]), { file: "src/test/BarTest.java", line: 1 });
  assert.deepEqual(core.extractProblemLocation("Borrado", "BORRA", ["src/Old.java"]), { file: "", line: 0 });
  assert.deepEqual(core.extractProblemLocation("Sin cambios", "SIN_CAMBIOS", ["src/Foo.java"]), { file: "", line: 0 });
});

test("loadLayoutPrefs y saveLayoutPrefs persisten preferencias y toleran JSON corrupto", () => {
  const store = new Map();
  const mockStorage = {
    getItem: (k) => (store.has(k) ? store.get(k) : null),
    setItem: (k, v) => store.set(k, String(v)),
  };
  assert.deepEqual(core.loadLayoutPrefs(mockStorage), {
    chatClosed: false,
    bottomCollapsed: false,
    bottomTab: "problemas",
    leftDockedOpen: true,
  });
  core.saveLayoutPrefs(mockStorage, {
    chatClosed: true,
    bottomCollapsed: true,
    bottomTab: "salida",
    leftDockedOpen: false,
  });
  assert.deepEqual(core.loadLayoutPrefs(mockStorage), {
    chatClosed: true,
    bottomCollapsed: true,
    bottomTab: "salida",
    leftDockedOpen: false,
  });
  mockStorage.setItem("idefalso.layout", "{corrupt json");
  assert.deepEqual(core.loadLayoutPrefs(mockStorage), {
    chatClosed: false,
    bottomCollapsed: false,
    bottomTab: "problemas",
    leftDockedOpen: true,
  });
});

test("formatFotoWarningBanner formatea el aviso C7 de POST /api/agent/ask", () => {
  assert.equal(core.formatFotoWarningBanner(""), "");
  assert.equal(core.formatFotoWarningBanner("  "), "");
  assert.match(core.formatFotoWarningBanner("No se pudo crear foto en repo sucio"), /No se pudo crear foto en repo sucio/);
  assert.equal(core.formatFotoWarningBanner("Aviso: repo sin git"), "Aviso: repo sin git");
});

test("V1: renderSideBySideDiffTableHtml incluye colgroup fijo antes del tbody", () => {
  const rows = core.buildSideBySideDiff("@@ -1,2 +1,2 @@\n-old\n+new\n ctx\n");
  const html = core.renderSideBySideDiffTableHtml(rows, "snapshot");
  assert.match(
    html,
    /^<table class="diff-sbs"><colgroup><col class="diff-col-ln"><col class="diff-col-tx"><col class="diff-col-ln"><col class="diff-col-tx"><\/colgroup><tbody>/
  );
  assert.match(html, /class="diff-row-hunk"><td colspan="4">@@ -1,2 \+1,2 @@<\/td><\/tr>/);
  assert.match(html, /<td class="diff-ln diff-del">1<\/td><td class="diff-tx diff-del">old<\/td>/);
  assert.match(html, /<td class="diff-ln diff-add">1<\/td><td class="diff-tx diff-add">new<\/td>/);
  assert.match(html, /<td class="diff-ln diff-ctx">2<\/td><td class="diff-tx diff-ctx">ctx<\/td>/);

  const emptyHtml = core.renderSideBySideDiffTableHtml([], "head");
  assert.match(emptyHtml, /<colgroup><col class="diff-col-ln">/);
  assert.match(emptyHtml, /Sin diferencias en modo head\./);
});

test("V2: buildVeredictoViewModel usa file del servidor en failures y no confunde otro fichero en el mensaje", () => {
  const vm = core.buildVeredictoViewModel(
    { hasFoto: true, warnings: [] },
    {
      status: "ROJO",
      passed: false,
      summary: "fallaron 2 test(s) de 4 ejecutados",
      executedTests: 4,
      skippedTests: 0,
      failedTests: 2,
      failures: [
        {
          test: "com.acme.beta.DupServiceTest.testBeta",
          file: "src/test/java/com/acme/beta/DupServiceTest.java",
          message: "DupServiceTest.java:5 expected <1> but was <2>",
        },
        {
          test: "com.acme.OrderServiceTest.testExtra",
          file: "src/test/java/com/acme/OrderServiceTest.java",
          message: "NullPointerException en OrderService.java:6",
        },
      ],
      warnings: [],
    }
  );
  assert.equal(vm.details.length, 2);
  assert.equal(vm.details[0].file, "src/test/java/com/acme/beta/DupServiceTest.java");
  assert.equal(vm.details[0].line, 5);
  assert.equal(vm.details[1].file, "src/test/java/com/acme/OrderServiceTest.java");
  assert.equal(vm.details[1].line, 1);
  assert.match(vm.details[1].text, /NullPointerException en OrderService\.java:6/);
});

test("V3: nextBannerState mantiene fotoWarning independiente de errores, cancelacion y handoff", () => {
  let st = { banner: "", fotoWarning: "" };
  st = core.nextBannerState(st, { type: "setFotoWarning", text: "Aviso de foto: Había cambios sin decidir de la foto f1." });
  assert.equal(st.fotoWarning, "Aviso de foto: Había cambios sin decidir de la foto f1.");

  for (const msg of [
    "Propuesta de handoff descartada: sin cambios",
    "El agente terminó con error: boom",
    "Ejecución cancelada.",
    "",
  ]) {
    st = core.nextBannerState(st, { type: "setBanner", text: msg });
    assert.equal(st.banner, msg);
    assert.equal(st.fotoWarning, "Aviso de foto: Había cambios sin decidir de la foto f1.");
  }

  st = core.nextBannerState(st, { type: "fotoDecided", fotoStillActive: true });
  assert.equal(st.fotoWarning, "Aviso de foto: Había cambios sin decidir de la foto f1.");

  st = core.nextBannerState(st, { type: "fotoDecided", fotoStillActive: false });
  assert.equal(st.fotoWarning, "");
  assert.equal(st.banner, "");

  st = core.nextBannerState({ banner: "err", fotoWarning: "aviso" }, { type: "dismissFotoWarning" });
  assert.equal(st.fotoWarning, "");
  assert.equal(st.banner, "err");
});

test("V4 y V5: buildVeredictoViewModel no repite estado ni ruta en avisos y omite errores: —", () => {
  const vVerifying = core.buildVeredictoViewModel({ hasFoto: true, warnings: [] }, null, { verifying: true });
  assert.doesNotMatch(vVerifying.counts, /errores/);
  assert.equal(vVerifying.counts, "tests: — · fallos: — · saltados: —");

  const vSinFoto = core.buildVeredictoViewModel({ hasFoto: false, warnings: [] }, null);
  assert.doesNotMatch(vSinFoto.counts, /errores/);

  const vSinCambios = core.buildVeredictoViewModel({
    hasFoto: true,
    warnings: [{ code: "SIN_CAMBIOS", message: "SIN_CAMBIOS: el agente no ha modificado ficheros respecto a la foto.", paths: [] }],
  }, null);
  assert.doesNotMatch(vSinCambios.counts, /errores/);

  const vAvisos = core.buildVeredictoViewModel(
    { hasFoto: true, warnings: [] },
    {
      status: "VERDE, con avisos",
      passed: true,
      summary: "los tests afectados pasan (18 ejecutados, 0 saltados)",
      executedTests: 18,
      skippedTests: 0,
      failedTests: 0,
      warnings: [
        {
          code: "TOCA_TESTS",
          message: "TOCA_TESTS: se modificaron o borraron tests existentes: src/test/java/com/acme/OrderServiceTest.java",
          paths: ["src/test/java/com/acme/OrderServiceTest.java"],
        },
        {
          code: "SIN_TEST",
          message: "SIN_TEST: InvoiceHelper",
          paths: ["src/main/java/com/acme/InvoiceHelper.java"],
        },
      ],
    }
  );
  assert.equal(vAvisos.pill, "VERDE, con avisos");
  assert.equal(vAvisos.msg, "los tests afectados pasan (18 ejecutados, 0 saltados)");
  assert.doesNotMatch(vAvisos.msg, /^VERDE/);
  assert.equal(vAvisos.details[0].code, "TOCA_TESTS");
  assert.equal(vAvisos.details[0].file, "src/test/java/com/acme/OrderServiceTest.java");
  assert.equal(vAvisos.details[0].line, 1);
  assert.equal(vAvisos.details[0].text, "se modificaron o borraron tests existentes");
  assert.equal(vAvisos.details[1].code, "SIN_TEST");
  assert.equal(vAvisos.details[1].text, "InvoiceHelper");

  const vRojo = core.buildVeredictoViewModel(
    { hasFoto: true, warnings: [] },
    {
      status: "ROJO",
      passed: false,
      summary: "fallaron 1 test(s) de 3 ejecutados",
      executedTests: 3,
      skippedTests: 0,
      failedTests: 1,
      failures: [],
      warnings: [],
    }
  );
  assert.equal(vRojo.msg, "fallaron 1 test(s) de 3 ejecutados");
  assert.doesNotMatch(vRojo.msg, /^ROJO/);
  assert.doesNotMatch(vRojo.counts, /errores/);
});

test("V6: formatBreadcrumbModel refleja el fichero del diff o el codigo activo", () => {
  assert.deepEqual(
    core.formatBreadcrumbModel("diff", {
      diffFile: "src/main/java/com/acme/InvoiceHelper.java",
      filePath: "src/main/java/com/acme/OrderService.java",
      activeSym: "calc",
    }),
    {
      prefix: "Diff",
      dir: "…/acme/",
      name: "InvoiceHelper.java",
      title: "src/main/java/com/acme/InvoiceHelper.java",
      sym: "",
    }
  );
  assert.deepEqual(
    core.formatBreadcrumbModel("code", {
      filePath: "src/main/java/com/acme/OrderService.java",
      activeSym: "calc",
    }),
    {
      prefix: "",
      dir: "…/acme/",
      name: "OrderService.java",
      title: "src/main/java/com/acme/OrderService.java",
      sym: "calc",
    }
  );
});

test("W1: buildVeredictoViewModel usa la linea de la traza enviada por el servidor y cae a 1 sin marco", () => {
  const vm = core.buildVeredictoViewModel(
    { hasFoto: true, warnings: [] },
    {
      status: "ROJO",
      passed: false,
      summary: "fallaron 2 test(s) de 2 ejecutados",
      executedTests: 2,
      skippedTests: 0,
      failedTests: 2,
      failures: [
        {
          test: "org.jsoup.nodes.ReproFallaTest.falla",
          file: "src/test/java/org/jsoup/nodes/ReproFallaTest.java",
          line: 5,
          message: "mensaje de prueba ==> expected: <1> but was: <2>",
        },
        {
          test: "org.jsoup.nodes.ReproFallaTest.sinMarco",
          file: "src/test/java/org/jsoup/nodes/ReproFallaTest.java",
          line: 1,
          message: "fallo sin marco en traza",
        },
      ],
      warnings: [],
    }
  );
  assert.equal(vm.details.length, 2);
  assert.equal(vm.details[0].file, "src/test/java/org/jsoup/nodes/ReproFallaTest.java");
  assert.equal(vm.details[0].line, 5);
  assert.equal(vm.details[1].file, "src/test/java/org/jsoup/nodes/ReproFallaTest.java");
  assert.equal(vm.details[1].line, 1);
});

test("W2: buildVeredictoViewModel muestra espera de Maven externo con su PID mientras verifica", () => {
  const vmWait = core.buildVeredictoViewModel(
    { hasFoto: true, warnings: [] },
    null,
    {
      verifying: true,
      repo: "demo",
      guardian: {
        externalMavenBuilds: [{ pid: 4321, commandLine: "java org.codehaus.plexus.classworlds.launcher.Launcher test" }],
        runningTasks: [],
      },
    }
  );
  assert.equal(vmWait.waitingExternalMaven, true);
  assert.equal(vmWait.msg, "Esperando a que termine un Maven externo (PID 4321)");
  assert.equal(vmWait.statusText, "Esperando a que termine un Maven externo (PID 4321)");

  const vmPlain = core.buildVeredictoViewModel(
    { hasFoto: true, warnings: [] },
    null,
    { verifying: true, repo: "demo", guardian: { externalMavenBuilds: [], runningTasks: [] } }
  );
  assert.equal(vmPlain.waitingExternalMaven, false);
  assert.equal(vmPlain.msg, "Verificando delta del agente…");

  const vmRunningOwn = core.buildVeredictoViewModel(
    { hasFoto: true, warnings: [] },
    null,
    {
      verifying: true,
      repo: "demo",
      guardian: {
        externalMavenBuilds: [{ pid: 4321, commandLine: "java org.codehaus.plexus.classworlds.launcher.Launcher test" }],
        runningTasks: [{ repo: "demo", task: "test", kind: "build", pid: 9999 }],
      },
    }
  );
  assert.equal(vmRunningOwn.waitingExternalMaven, false);
  assert.equal(vmRunningOwn.msg, "Verificando delta del agente…");
});

test("W4: nextBannerState borra el banner de error previo al iniciar verifyStart y mantiene fotoWarning", () => {
  const st = core.nextBannerState(
    { banner: "Verificar: No hay foto activa para verificar.", fotoWarning: "Aviso de foto: cambios sin decidir." },
    { type: "verifyStart" }
  );
  assert.equal(st.banner, "");
  assert.equal(st.fotoWarning, "Aviso de foto: cambios sin decidir.");
});

test("W5: extractProblemLocation y buildVeredictoViewModel relativizan POM roto dentro del repo y rechazan ruta externa", () => {
  const msg = "Non-parseable POM /work/mi-repo/pom.xml: end tag @ line 3, column 10";
  assert.deepEqual(
    core.extractProblemLocation(msg, "FALLO_BUILD", [], "/work/mi-repo"),
    { file: "pom.xml", line: 3 }
  );
  assert.deepEqual(
    core.extractProblemLocation("Non-parseable POM /work/mi-repo/sub/pom.xml: end tag @ line 3, column 10", "FALLO_BUILD", [], "/work/mi-repo"),
    { file: "sub/pom.xml", line: 3 }
  );
  assert.deepEqual(
    core.extractProblemLocation("Non-parseable POM C:\\work\\mi-repo\\pom.xml: end tag @ line 3, column 10", "FALLO_BUILD", [], "C:\\work\\mi-repo"),
    { file: "pom.xml", line: 3 }
  );
  assert.deepEqual(
    core.extractProblemLocation("Non-parseable POM /otro/pom.xml: end tag @ line 3, column 10", "FALLO_BUILD", [], "/work/mi-repo"),
    { file: "", line: 0 }
  );

  const vm = core.buildVeredictoViewModel(
    { hasFoto: true, warnings: [] },
    {
      status: "FALLO_BUILD",
      passed: false,
      summary: "fallo de build: [FATAL] Non-parseable POM /work/mi-repo/pom.xml: end tag @ line 3, column 10",
      executedTests: 0,
      skippedTests: 0,
      failedTests: 0,
      warnings: [],
    },
    { repoPath: "/work/mi-repo" }
  );
  assert.equal(vm.details.length, 1);
  assert.equal(vm.details[0].code, "FALLO_BUILD");
  assert.equal(vm.details[0].file, "pom.xml");
  assert.equal(vm.details[0].line, 3);
  assert.doesNotMatch(vm.details[0].text, /\/work\/mi-repo\//);
});

test("Entrega (pr-b): parsePrepushLocation extrae fichero, linea, basename sin partir (M4) y ruta completa", () => {
  assert.deepEqual(
    core.parsePrepushLocation("src/test/java/demo/DTest.java:2"),
    { file: "src/test/java/demo/DTest.java", line: 2, label: "DTest.java:2", full: "src/test/java/demo/DTest.java:2" }
  );
  assert.deepEqual(
    core.parsePrepushLocation("dirty.txt"),
    { file: "dirty.txt", line: 1, label: "dirty.txt", full: "dirty.txt" }
  );
  assert.equal(core.parsePrepushLocation(""), null);
});

test("Entrega (pr-b): buildPrepushViewModel con JSON real del nucleo en BIEN, MAL y SIN_MEDIR sin codigos PR1/PR2/PR1b/PR3 (M1)", () => {
  const reportOk = {
    repo: "demo",
    branch: "feat/retry",
    ok: true,
    configPresent: true,
    tituloPropuesto: "[sec-scan] feat: retry",
    cuerpoPropuesto: "## Ficheros cambiados\n- A.java\n\n## Tests (Surefire)\n- Total: 3 | Fallos: 0 | Saltados: 0\n\n## Cobertura (JaCoCo)\n- líneas 80.0 % | ramas 70.0 %\n",
    checks: [
      { id: "veredicto", estado: "BIEN", detalle: "VERDE vigente", ubicacion: "" },
      { id: "rama", estado: "BIEN", detalle: "rama 'feat/retry' limpia", ubicacion: "" },
      { id: "tests", estado: "BIEN", detalle: "3 tests", ubicacion: "" },
      { id: "cobertura", estado: "BIEN", detalle: "líneas 80.0 % | ramas 70.0 %", ubicacion: "" },
      { id: "puertas", estado: "BIEN", detalle: "sin @Disabled", ubicacion: "" },
      { id: "marcadores", estado: "BIEN", detalle: "sin marcadores", ubicacion: "" },
      { id: "parent", estado: "BIEN", detalle: "4.0.2 >= 4.0.0", ubicacion: "" },
      { id: "titulo", estado: "BIEN", detalle: "incluye marca", ubicacion: "" },
    ],
  };
  const vmOk = core.buildPrepushViewModel(reportOk);
  assert.equal(vmOk.tone, "st-verde");
  assert.equal(vmOk.badge, "8/8");
  assert.equal(vmOk.showConfigExample, false);
  assert.equal(vmOk.checks.length, 8);
  assert.doesNotMatch(vmOk.summary + vmOk.badge, /\bPR1b?\b|\bPR2\b|\bPR3\b/);

  const reportMal = {
    repo: "demo",
    branch: "feat/retry",
    ok: false,
    configPresent: true,
    tituloPropuesto: "feat: retry",
    cuerpoPropuesto: "",
    checks: [
      { id: "veredicto", estado: "BIEN", detalle: "VERDE", ubicacion: "" },
      { id: "rama", estado: "BIEN", detalle: "limpia", ubicacion: "" },
      { id: "tests", estado: "BIEN", detalle: "3 tests", ubicacion: "" },
      { id: "cobertura", estado: "BIEN", detalle: "75%", ubicacion: "" },
      { id: "puertas", estado: "MAL", detalle: "añadidos 1 @Disabled", ubicacion: "src/test/java/demo/DTest.java:2" },
      { id: "marcadores", estado: "MAL", detalle: "marcador prohibido", ubicacion: "cd/deploy.yml:3" },
      { id: "parent", estado: "BIEN", detalle: "ok", ubicacion: "" },
      { id: "titulo", estado: "SIN_MEDIR", detalle: "titulo.marca no configurada", ubicacion: "" },
    ],
  };
  const vmMal = core.buildPrepushViewModel(reportMal);
  assert.equal(vmMal.tone, "st-err");
  assert.equal(vmMal.badge, "2 MAL");
  assert.equal(vmMal.checks[4].loc.label, "DTest.java:2");
  assert.equal(vmMal.checks[4].loc.file, "src/test/java/demo/DTest.java");
  assert.equal(vmMal.checks[4].loc.line, 2);

  const reportNoCfg = {
    repo: "demo",
    branch: "feat/retry",
    ok: true,
    configPresent: false,
    tituloPropuesto: "feat: retry",
    cuerpoPropuesto: "",
    checks: [
      { id: "veredicto", estado: "SIN_MEDIR", detalle: "sin foto", ubicacion: "" },
      { id: "rama", estado: "SIN_MEDIR", detalle: "sin ramas.protegidas", ubicacion: "" },
      { id: "tests", estado: "SIN_MEDIR", detalle: "sin pom", ubicacion: "" },
      { id: "cobertura", estado: "SIN_MEDIR", detalle: "sin jacoco", ubicacion: "" },
      { id: "puertas", estado: "SIN_MEDIR", detalle: "sin rama.base", ubicacion: "" },
      { id: "marcadores", estado: "SIN_MEDIR", detalle: "sin marcadores", ubicacion: "" },
      { id: "parent", estado: "SIN_MEDIR", detalle: "sin parent", ubicacion: "" },
      { id: "titulo", estado: "SIN_MEDIR", detalle: "sin marca", ubicacion: "" },
    ],
  };
  const vmNoCfg = core.buildPrepushViewModel(reportNoCfg);
  assert.equal(vmNoCfg.showConfigExample, true);
  assert.match(core.EXAMPLE_PR_PROPERTIES, /rama\.base=/);

  const bc = core.formatBreadcrumbModel("entrega", {});
  assert.equal(bc.prefix, "Entrega");
  assert.equal(bc.name, "Antes del push");
  assert.equal(core.formatBreadcrumbModel("entrega", { entregaPaso: "Sonar" }).name, "Sonar");
});
