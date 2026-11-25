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
