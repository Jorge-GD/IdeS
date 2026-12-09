(function (root) {
  "use strict";

  const JAVA_KEYWORDS = new Set([
    "abstract", "assert", "boolean", "break", "byte", "case", "catch", "char",
    "class", "const", "continue", "default", "do", "double", "else", "enum",
    "extends", "final", "finally", "float", "for", "goto", "if", "implements",
    "import", "instanceof", "int", "interface", "long", "native", "new",
    "non-sealed", "package", "permits", "private", "protected", "public",
    "record", "return", "sealed", "short", "static", "strictfp", "super",
    "switch", "synchronized", "this", "throw", "throws", "transient", "try",
    "var", "void", "volatile", "while", "yield", "true", "false", "null"
  ]);

  const MAX_HIGHLIGHT_LINES = 3000;
  const MAX_OPEN_FILES = 20;
  const MAX_LIVE_STREAM_CHARS = 65536;
  const SESSION_PREFIX = "idefalso.session.";

  function escapeHtml(s) {
    return String(s == null ? "" : s)
      .replace(/&/g, "&amp;")
      .replace(/</g, "&lt;")
      .replace(/>/g, "&gt;")
      .replace(/"/g, "&quot;")
      .replace(/'/g, "&#39;");
  }

  function isIdentStart(ch) {
    return (ch >= "A" && ch <= "Z") || (ch >= "a" && ch <= "z") || ch === "_" || ch === "$";
  }

  function isIdentPart(ch) {
    return isIdentStart(ch) || (ch >= "0" && ch <= "9");
  }

  function highlightJavaLine(line, inBlockComment) {
    const text = String(line == null ? "" : line);
    const len = text.length;
    let i = 0;
    let out = "";
    let block = Boolean(inBlockComment);

    if (block) {
      const endIdx = text.indexOf("*/");
      if (endIdx < 0) {
        return { html: `<span class="tok-cm">${escapeHtml(text)}</span>`, inBlockComment: true };
      }
      out += `<span class="tok-cm">${escapeHtml(text.slice(0, endIdx + 2))}</span>`;
      i = endIdx + 2;
      block = false;
    }

    while (i < len) {
      const ch = text[i];
      const next = i + 1 < len ? text[i + 1] : "";

      if (ch === "/" && next === "/") {
        out += `<span class="tok-cm">${escapeHtml(text.slice(i))}</span>`;
        i = len;
        break;
      }

      if (ch === "/" && next === "*") {
        const closeIdx = text.indexOf("*/", i + 2);
        if (closeIdx < 0) {
          out += `<span class="tok-cm">${escapeHtml(text.slice(i))}</span>`;
          block = true;
          i = len;
          break;
        }
        out += `<span class="tok-cm">${escapeHtml(text.slice(i, closeIdx + 2))}</span>`;
        i = closeIdx + 2;
        continue;
      }

      if (ch === '"' || ch === "'") {
        const quote = ch;
        let j = i + 1;
        while (j < len) {
          if (text[j] === "\\") {
            j += 2;
            continue;
          }
          if (text[j] === quote) {
            j++;
            break;
          }
          j++;
        }
        out += `<span class="tok-str">${escapeHtml(text.slice(i, j))}</span>`;
        i = j;
        continue;
      }

      if (ch === "@" && i + 1 < len && isIdentStart(text[i + 1])) {
        let j = i + 2;
        while (j < len && isIdentPart(text[j])) {
          j++;
        }
        out += `<span class="tok-ann">${escapeHtml(text.slice(i, j))}</span>`;
        i = j;
        continue;
      }

      if (isIdentStart(ch)) {
        let j = i + 1;
        while (j < len && isIdentPart(text[j])) {
          j++;
        }
        const word = text.slice(i, j);
        if (JAVA_KEYWORDS.has(word)) {
          out += `<span class="tok-kw">${escapeHtml(word)}</span>`;
        } else {
          out += `<span class="tok-id" data-col="${i + 1}">${escapeHtml(word)}</span>`;
        }
        i = j;
        continue;
      }

      out += escapeHtml(ch);
      i++;
    }

    return { html: out, inBlockComment: block };
  }

  function renderCodeLines(lines, fileName, hlLine) {
    const arr = Array.isArray(lines) ? lines : String(lines == null ? "" : lines).split("\n");
    const isJava = typeof fileName === "string" && fileName.toLowerCase().endsWith(".java");
    const highlighted = isJava && arr.length <= MAX_HIGHLIGHT_LINES;
    let inBlockComment = false;
    const chunks = new Array(arr.length);

    for (let i = 0; i < arr.length; i++) {
      const ln = i + 1;
      let inner;
      if (highlighted) {
        const res = highlightJavaLine(arr[i], inBlockComment);
        inBlockComment = res.inBlockComment;
        inner = res.html;
      } else {
        inner = escapeHtml(arr[i]);
      }
      const cls = ln === hlLine ? "cline hl" : "cline";
      chunks[i] = `<div class="${cls}" data-line="${ln}"><span class="ln">${ln}</span><span class="lc">${inner || " "}</span></div>`;
    }

    return { html: chunks.join(""), highlighted };
  }

  function parseFileRefs(text) {
    const src = String(text == null ? "" : text);
    const urlRanges = [];
    const urlRe = /https?:\/\/[^\s<>"'`]+/gi;
    let um;
    while ((um = urlRe.exec(src)) !== null) {
      urlRanges.push([um.index, um.index + um[0].length]);
    }

    const inUrl = (pos) => {
      for (const [s, e] of urlRanges) {
        if (pos >= s && pos < e) return true;
      }
      return false;
    };

    const refRe = /(^|[^A-Za-z0-9_./:-])(\/?(?:[A-Za-z0-9._-]+\/)*[A-Za-z0-9._-]+\.(?:java|xml|yml|yaml|properties|md|txt|json|sql|sh|ps1|js|ts|css|html|gradle|kt)):(?:\[(\d+),(\d+)\]|(\d+)(?::(\d+))?)(?![A-Za-z0-9_])/gi;
    const refs = [];
    let m;
    while ((m = refRe.exec(src)) !== null) {
      const prefixLen = m[1].length;
      const start = m.index + prefixLen;
      const full = m[0].slice(prefixLen);
      const end = start + full.length;
      if (inUrl(start)) {
        continue;
      }
      const lineStr = m[3] || m[5];
      const colStr = m[4] || m[6];
      const line = Number.parseInt(lineStr, 10);
      if (!Number.isFinite(line) || line <= 0) {
        continue;
      }
      const col = colStr ? Number.parseInt(colStr, 10) : null;
      refs.push({
        start,
        end,
        raw: full,
        file: m[2],
        line,
        col: Number.isFinite(col) && col > 0 ? col : null,
      });
    }
    return refs;
  }

  function renderMessageTextWithRefs(text) {
    const src = String(text == null ? "" : text);
    const refs = parseFileRefs(src);
    if (refs.length === 0) {
      return escapeHtml(src).replace(/\r?\n/g, "<br>");
    }
    let out = "";
    let cursor = 0;
    for (const r of refs) {
      if (r.start > cursor) {
        out += escapeHtml(src.slice(cursor, r.start)).replace(/\r?\n/g, "<br>");
      }
      const colAttr = r.col ? ` data-col="${r.col}"` : "";
      out += `<button class="ref" type="button" data-file="${escapeHtml(r.file)}" data-line="${r.line}"${colAttr}>${escapeHtml(r.raw)}</button>`;
      cursor = r.end;
    }
    if (cursor < src.length) {
      out += escapeHtml(src.slice(cursor)).replace(/\r?\n/g, "<br>");
    }
    return out;
  }

  function parseUnifiedDiff(rawDiff) {
    const raw = String(rawDiff == null ? "" : rawDiff).replace(/\r\n/g, "\n");
    if (!raw.trim()) {
      return { section: "handoff.md", lines: [] };
    }
    const rawLines = raw.split("\n");
    const lines = [];
    let oldLn = 0;
    let newLn = 0;
    let inHunk = false;
    let currentSection = "";
    let changeSection = "";

    for (const line of rawLines) {
      if (line.startsWith("@@")) {
        const hm = /^@@ -(\d+)(?:,\d+)? \+(\d+)(?:,\d+)? @@(.*)$/.exec(line);
        if (hm) {
          oldLn = Number.parseInt(hm[1], 10);
          newLn = Number.parseInt(hm[2], 10);
          inHunk = true;
          const hdr = hm[3] ? hm[3].trim() : "";
          if (hdr.startsWith("## ")) {
            currentSection = hdr.slice(3).trim();
          }
          continue;
        }
      }
      if (!inHunk) {
        continue;
      }
      if (line.startsWith("\\ No newline")) {
        continue;
      }
      if (line.startsWith("-")) {
        const txt = line.slice(1);
        if (txt.trim().startsWith("## ")) {
          currentSection = txt.trim().slice(3).trim();
        } else if (!changeSection && currentSection) {
          changeSection = currentSection;
        }
        lines.push({ ln: oldLn, type: "del", text: txt });
        oldLn++;
      } else if (line.startsWith("+")) {
        const txt = line.slice(1);
        if (txt.trim().startsWith("## ")) {
          currentSection = txt.trim().slice(3).trim();
        } else if (!changeSection && currentSection) {
          changeSection = currentSection;
        }
        lines.push({ ln: newLn, type: "add", text: txt });
        newLn++;
      } else if (line.startsWith(" ")) {
        const txt = line.slice(1);
        if (txt.trim().startsWith("## ")) {
          currentSection = txt.trim().slice(3).trim();
        }
        lines.push({ ln: newLn, type: "ctx", text: txt });
        oldLn++;
        newLn++;
      }
    }

    return {
      section: changeSection || currentSection || "handoff.md",
      lines,
    };
  }

  function sliceDiffLines(lines, expanded) {
    const arr = Array.isArray(lines) ? lines : [];
    if (expanded || arr.length <= 8) {
      return { shown: arr.slice(), extra: 0 };
    }
    return {
      shown: arr.slice(0, 8),
      extra: arr.length - 8,
    };
  }

  function buildHandoffCardModel(pending, expanded) {
    const p = pending || {};
    const parsed = parseUnifiedDiff(p.diff || "");
    const sliced = sliceDiffLines(parsed.lines, Boolean(expanded));
    const remT = Number(p.removedTrampas || 0);
    const remD = Number(p.removedDecisiones || 0);
    const totalRemoved = remT + remD;
    const deletionWarning = totalRemoved > 0
      ? `AVISO: borra ${totalRemoved} ${totalRemoved === 1 ? "línea" : "líneas"} de Trampas/Decisiones (Trampas: ${remT}, Decisiones: ${remD}).`
      : "";
    return {
      section: parsed.section,
      shown: sliced.shown,
      extra: sliced.extra,
      totalLines: parsed.lines.length,
      deletionWarning,
      notice: p.replacedPrevious ? (p.notice || "Sustituye a la propuesta anterior.") : (p.notice || ""),
    };
  }

  function defaultRepoSession() {
    return {
      activeFile: "",
      openFiles: [],
      cursors: {},
      codeOpen: true,
    };
  }

  function loadRepoSession(storage, repoId) {
    const def = defaultRepoSession();
    if (!storage || !repoId) return def;
    try {
      const raw = storage.getItem(SESSION_PREFIX + repoId);
      if (!raw) return def;
      const parsed = JSON.parse(raw);
      if (!parsed || typeof parsed !== "object") return def;
      return {
        activeFile: typeof parsed.activeFile === "string" ? parsed.activeFile : "",
        openFiles: Array.isArray(parsed.openFiles)
          ? parsed.openFiles.filter((f) => typeof f === "string" && f.length > 0).slice(0, MAX_OPEN_FILES)
          : [],
        cursors: parsed.cursors && typeof parsed.cursors === "object" ? parsed.cursors : {},
        codeOpen: parsed.codeOpen !== false,
      };
    } catch (_) {
      return def;
    }
  }

  function saveRepoSession(storage, repoId, session) {
    if (!storage || !repoId || !session) return;
    try {
      storage.setItem(SESSION_PREFIX + repoId, JSON.stringify({
        activeFile: session.activeFile || "",
        openFiles: Array.isArray(session.openFiles) ? session.openFiles.slice(0, MAX_OPEN_FILES) : [],
        cursors: session.cursors || {},
        codeOpen: session.codeOpen !== false,
      }));
    } catch (_) {
    }
  }

  function recordOpenFile(session, filePath, line, col) {
    const base = session ? {
      activeFile: session.activeFile || "",
      openFiles: Array.isArray(session.openFiles) ? session.openFiles.slice() : [],
      cursors: Object.assign({}, session.cursors || {}),
      codeOpen: session.codeOpen !== false,
    } : defaultRepoSession();

    if (!filePath) return base;
    base.activeFile = filePath;
    base.openFiles = [filePath, ...base.openFiles.filter((f) => f !== filePath)].slice(0, MAX_OPEN_FILES);
    const prev = base.cursors[filePath] || { line: 1, col: 1 };
    base.cursors[filePath] = {
      line: line && line > 0 ? line : prev.line,
      col: col && col > 0 ? col : prev.col,
    };
    return base;
  }

  function updateCursor(session, filePath, line, col) {
    const base = session ? {
      activeFile: session.activeFile || "",
      openFiles: Array.isArray(session.openFiles) ? session.openFiles.slice() : [],
      cursors: Object.assign({}, session.cursors || {}),
      codeOpen: session.codeOpen !== false,
    } : defaultRepoSession();
    if (!filePath) return base;
    base.cursors[filePath] = {
      line: line && line > 0 ? line : 1,
      col: col && col > 0 ? col : 1,
    };
    return base;
  }

  function identifierAt(lineText, col1Based) {
    const text = String(lineText == null ? "" : lineText);
    if (!text) return "";
    let idx = Math.max(0, Math.min(text.length - 1, (col1Based || 1) - 1));
    if (!isIdentPart(text[idx])) {
      if (idx > 0 && isIdentPart(text[idx - 1])) {
        idx--;
      } else {
        return "";
      }
    }
    let start = idx;
    while (start > 0 && isIdentPart(text[start - 1])) {
      start--;
    }
    let end = idx + 1;
    while (end < text.length && isIdentPart(text[end])) {
      end++;
    }
    const word = text.slice(start, end);
    return isIdentStart(word[0]) ? word : "";
  }

  function offsetToLineCol(text, offset) {
    const src = String(text == null ? "" : text);
    const clamped = Math.max(0, Math.min(src.length, offset || 0));
    let line = 1;
    let col = 1;
    for (let i = 0; i < clamped; i++) {
      if (src[i] === "\n") {
        line++;
        col = 1;
      } else {
        col++;
      }
    }
    return { line, col };
  }

  function parseTaskArgs(raw) {
    const src = String(raw == null ? "" : raw).trim();
    if (!src) return [];
    const args = [];
    let current = "";
    let quote = "";
    let inToken = false;

    for (let i = 0; i < src.length; i++) {
      const ch = src[i];
      if (quote) {
        if (ch === "\\" && i + 1 < src.length) {
          current += src[++i];
        } else if (ch === quote) {
          quote = "";
        } else {
          current += ch;
        }
      } else if (ch === '"' || ch === "'") {
        quote = ch;
        inToken = true;
      } else if (/\s/.test(ch)) {
        if (inToken) {
          args.push(current);
          current = "";
          inToken = false;
        }
      } else {
        current += ch;
        inToken = true;
      }
    }
    if (inToken) {
      args.push(current);
    }
    return args;
  }

  function formatOutlineKind(kind) {
    const k = String(kind == null ? "" : kind).toUpperCase();
    switch (k) {
      case "CLASS": return "Clase";
      case "INTERFACE": return "Interfaz";
      case "ENUM": return "Enum";
      case "RECORD": return "Record";
      case "ANNOTATION": return "Anotación";
      case "METHOD": return "Método";
      case "FIELD": return "Campo";
      default: return kind || "Símbolo";
    }
  }

  function trimLeftPath(path) {
    const p = String(path == null ? "" : path).replace(/\\/g, "/");
    const parts = p.split("/");
    return parts.length > 2 ? "…/" + parts.slice(-2).join("/") : p;
  }

  function formatBytesGb(bytes) {
    const n = Number(bytes);
    if (!Number.isFinite(n) || n < 0) return "?";
    const gb = n / (1024 * 1024 * 1024);
    return gb.toFixed(1).replace(".", ",") + " GB";
  }

  function normalizeRepoPath(path) {
    return String(path == null ? "" : path).replace(/\\/g, "/").replace(/^\.\//, "");
  }

  function paletteSymbolKey(file, kind, name, line) {
    return `${normalizeRepoPath(file)}|${String(kind || "").toLowerCase()}|${String(name || "")}|${Number(line) || 0}`;
  }

  function mergePaletteItems(localItems, remoteFiles, remoteSymbols, openFile) {
    const merged = [];
    const seenFallback = new Set();
    const seenFiles = new Set();
    const seenSymbols = new Set();

    for (const item of Array.isArray(localItems) ? localItems : []) {
      merged.push(item);
      seenFallback.add(`${item.label}|${item.hint}`);
      if (item.filePath) {
        seenFiles.add(normalizeRepoPath(item.filePath));
      }
      if (item.symbol) {
        const symFile = item.symbol.file || openFile || "";
        seenSymbols.add(paletteSymbolKey(symFile, item.symbol.kind, item.symbol.name, item.symbol.line));
      }
    }

    for (const f of Array.isArray(remoteFiles) ? remoteFiles : []) {
      const filePath = normalizeRepoPath(f && f.path);
      if (!filePath || seenFiles.has(filePath)) continue;
      const label = filePath.split("/").pop();
      const hint = `Fichero · ${trimLeftPath(filePath)}`;
      const fallbackKey = `${label}|${hint}`;
      if (seenFallback.has(fallbackKey)) continue;
      seenFiles.add(filePath);
      seenFallback.add(fallbackKey);
      merged.push({
        label,
        hint,
        title: filePath,
        filePath,
        target: { type: "file", file: filePath },
      });
    }

    const syms = remoteSymbols || {};
    for (const t of Array.isArray(syms.types) ? syms.types : []) {
      const filePath = normalizeRepoPath(t && t.file);
      const kind = formatOutlineKind(t && t.kind);
      const key = paletteSymbolKey(filePath, kind, t && t.simpleName, t && t.line);
      if (seenSymbols.has(key)) continue;
      seenSymbols.add(key);
      merged.push({
        label: t.simpleName,
        hint: `${kind} · ${trimLeftPath(filePath)}:${t.line}`,
        title: `${t.qualifiedName} — ${filePath}:${t.line}`,
        symbol: { file: filePath, kind, name: t.simpleName, line: t.line },
        target: { type: "symbol", file: filePath, line: t.line },
      });
    }

    for (const m of Array.isArray(syms.methods) ? syms.methods : []) {
      const filePath = normalizeRepoPath(m && m.file);
      const kind = "Método";
      const key = paletteSymbolKey(filePath, kind, m && m.name, m && m.startLine);
      if (seenSymbols.has(key)) continue;
      seenSymbols.add(key);
      merged.push({
        label: m.name,
        hint: `Método · ${trimLeftPath(filePath)}:${m.startLine}`,
        title: `${m.signature} — ${filePath}:${m.startLine}`,
        symbol: { file: filePath, kind, name: m.name, line: m.startLine },
        target: { type: "symbol", file: filePath, line: m.startLine },
      });
    }

    return merged;
  }

  function formatAgentErrorBanner(snap) {
    if (!snap || typeof snap !== "object") return "";
    const rechazo = snap.agenteLanzado === false ? String(snap.rechazo || "").trim() : "";
    const msg = rechazo || String(snap.handoffError || "").trim();
    if (!msg) return "";
    if (snap.status === "failed") {
      if (msg.startsWith("Copilot: ")) return msg;
      // R5-7: que el agente no se lanzara lo dice el servidor (agenteLanzado, rechazo); aqui no se deduce de la salida
      if (snap.agenteLanzado === false) return msg;
      return `El agente terminó con error: ${msg}`;
    }
    if (snap.handoffStatus === "UPDATE_FAILED") {
      return msg.startsWith("Copilot: ") ? msg : `Fallo al actualizar handoff: ${msg}`;
    }
    if (snap.handoffStatus === "REJECTED") {
      return `Propuesta de handoff descartada: ${msg}`;
    }
    return "";
  }

  function appendBoundedText(current, chunk, maxChars) {
    const limit = Number.isFinite(maxChars) && maxChars > 0 ? maxChars : MAX_LIVE_STREAM_CHARS;
    const cur = String(current == null ? "" : current);
    const add = String(chunk == null ? "" : chunk);
    const combined = cur + add;
    if (combined.length <= limit) {
      return { text: combined, truncated: false, appended: add };
    }
    return { text: combined.slice(-limit), truncated: true, appended: add };
  }

  function isScrolledNearBottom(scrollTop, clientHeight, scrollHeight, threshold) {
    const tol = Number.isFinite(threshold) && threshold >= 0 ? threshold : 24;
    const top = Number(scrollTop) || 0;
    const client = Number(clientHeight) || 0;
    const height = Number(scrollHeight) || 0;
    return height - (top + client) <= tol;
  }

  function isLatestSeq(captured, current) {
    return captured === current;
  }

  function computePollBackoffMs(errors, baseMs, maxMs) {
    const base = Number.isFinite(baseMs) && baseMs > 0 ? baseMs : 500;
    const max = Number.isFinite(maxMs) && maxMs > 0 ? maxMs : 8000;
    const count = Math.max(1, Number(errors) || 1);
    return Math.min(max, base * Math.pow(2, count - 1));
  }

  function shouldAbortPolling(errors, maxErrors) {
    const limit = Number.isFinite(maxErrors) && maxErrors > 0 ? maxErrors : 5;
    return (Number(errors) || 0) >= limit;
  }

  function guardianServiceSignature(guardian, tasks) {
    const svcs = Array.isArray(guardian && guardian.services)
      ? guardian.services
          .map((s) => `${s && s.repo ? s.repo : ""}:${s && s.port ? s.port : 0}:${s && s.pid ? s.pid : 0}`)
          .sort()
      : [];
    const tks = Array.isArray(tasks)
      ? tasks
          .map((t) => `${t && t.name ? t.name : ""}:${t && t.kind ? t.kind : ""}:${t && t.port ? t.port : 0}`)
          .sort()
      : [];
    return `${svcs.join("|")}::${tks.join("|")}`;
  }

  const AGENT_PREFS_PREFIX = "idefalso.agentPrefs.";

  function formatAgentMetrics(snap) {
    if (!snap || typeof snap !== "object") return "";
    const parts = [];
    if (snap.model) parts.push(String(snap.model));
    if (snap.effort) parts.push(String(snap.effort));
    if (snap.skill) parts.push(`skill: ${snap.skill}`);
    if (Number.isFinite(snap.durationMs) && snap.durationMs > 0) {
      const secs = (snap.durationMs / 1000).toFixed(1).replace(".", ",");
      parts.push(`${secs} s`);
    }
    if (Number.isFinite(snap.totalTokens) && snap.totalTokens > 0) {
      parts.push(`${Math.round(snap.totalTokens).toLocaleString("en-US").replace(/,/g, ".")} tok`);
    }
    if (Number.isFinite(snap.costUsd)) {
      parts.push(`$${snap.costUsd.toFixed(4)}`);
    } else if (Number.isFinite(snap.nanoAiu) && snap.nanoAiu > 0) {
      const cred = (snap.nanoAiu / 1e9).toFixed(2).replace(".", ",");
      parts.push(`${cred} cr`);
    } else if (Number.isFinite(snap.premiumRequests) && snap.premiumRequests > 0) {
      parts.push(`${snap.premiumRequests} req`);
    }
    return parts.join(" · ");
  }

  function loadAgentPrefs(storage, repoId) {
    if (!storage || !repoId) return { model: "", effort: "", skill: "" };
    try {
      const raw = storage.getItem(`${AGENT_PREFS_PREFIX}${repoId}`);
      if (!raw) return { model: "", effort: "", skill: "" };
      const parsed = JSON.parse(raw);
      return {
        model: typeof parsed.model === "string" ? parsed.model : "",
        effort: typeof parsed.effort === "string" ? parsed.effort : "",
        skill: typeof parsed.skill === "string" ? parsed.skill : "",
      };
    } catch (_) {
      return { model: "", effort: "", skill: "" };
    }
  }

  function saveAgentPrefs(storage, repoId, prefs) {
    if (!storage || !repoId || !prefs) return;
    try {
      storage.setItem(`${AGENT_PREFS_PREFIX}${repoId}`, JSON.stringify({
        model: typeof prefs.model === "string" ? prefs.model : "",
        effort: typeof prefs.effort === "string" ? prefs.effort : "",
        skill: typeof prefs.skill === "string" ? prefs.skill : "",
      }));
    } catch (_) {
    }
  }

  function buildAskQuery(repoId, opts) {
    const o = opts || {};
    const params = new URLSearchParams();
    params.set("repo", repoId || "");
    params.set("write", o.write ? "true" : "false");
    if (o.model) params.set("model", o.model);
    if (o.effort) params.set("effort", o.effort);
    if (o.skill) params.set("skill", o.skill);
    if (o.noUpdate) params.set("noUpdate", "true");
    // A1c: el servidor solo mira «test» con escritura; «reintentar» repite el ultimo NO_PASA y va sin test;
    // «lanzarIgual» solo tiene sentido con test. La ventana no manda lo que el servidor rechazaria.
    const test = o.write && !o.reintentar ? String(o.test || "").trim() : "";
    if (test) params.set("test", test);
    if (test && o.lanzarIgual) params.set("lanzarIgual", "true");
    if (o.write && o.reintentar) params.set("reintentar", "true");
    return params.toString();
  }

  function buildSideBySideDiff(unifiedText) {
    const raw = String(unifiedText == null ? "" : unifiedText).replace(/\r\n/g, "\n");
    if (!raw.trim()) return [];
    const lines = raw.split("\n");
    const rows = [];
    let oldLn = 0;
    let newLn = 0;
    let inHunk = false;
    let delBuf = [];
    let addBuf = [];

    function flushChanges() {
      const count = Math.max(delBuf.length, addBuf.length);
      for (let i = 0; i < count; i++) {
        const d = delBuf[i] || null;
        const a = addBuf[i] || null;
        rows.push({
          isHunk: false,
          leftNum: d ? d.ln : "",
          leftText: d ? d.text : "",
          leftType: d ? "del" : "empty",
          rightNum: a ? a.ln : "",
          rightText: a ? a.text : "",
          rightType: a ? "add" : "empty",
        });
      }
      delBuf = [];
      addBuf = [];
    }

    for (const line of lines) {
      if (line.startsWith("@@")) {
        flushChanges();
        const hm = /^@@ -(\d+)(?:,\d+)? \+(\d+)(?:,\d+)? @@(.*)$/.exec(line);
        if (hm) {
          oldLn = Number.parseInt(hm[1], 10);
          newLn = Number.parseInt(hm[2], 10);
          inHunk = true;
          rows.push({
            isHunk: true,
            leftNum: "",
            leftText: line,
            leftType: "hunk",
            rightNum: "",
            rightText: "",
            rightType: "hunk",
          });
          continue;
        }
      }
      if (!inHunk || line.startsWith("\\ No newline")) continue;
      if (line.startsWith("-")) {
        delBuf.push({ ln: oldLn++, text: line.slice(1) });
      } else if (line.startsWith("+")) {
        addBuf.push({ ln: newLn++, text: line.slice(1) });
      } else if (line.startsWith(" ")) {
        flushChanges();
        const txt = line.slice(1);
        rows.push({
          isHunk: false,
          leftNum: oldLn++,
          leftText: txt,
          leftType: "ctx",
          rightNum: newLn++,
          rightText: txt,
          rightType: "ctx",
        });
      }
    }
    flushChanges();
    return rows;
  }

  function renderSideBySideDiffTableHtml(rows, mode) {
    const arr = Array.isArray(rows) ? rows : [];
    const rowsHtml = arr.length
      ? arr.map((r) => {
          if (r.isHunk) {
            return `<tr class="diff-row-hunk"><td colspan="4">${escapeHtml(r.leftText)}</td></tr>`;
          }
          return `<tr>`
            + `<td class="diff-ln diff-${r.leftType}">${escapeHtml(r.leftNum)}</td>`
            + `<td class="diff-tx diff-${r.leftType}">${escapeHtml(r.leftText)}</td>`
            + `<td class="diff-ln diff-${r.rightType}">${escapeHtml(r.rightNum)}</td>`
            + `<td class="diff-tx diff-${r.rightType}">${escapeHtml(r.rightText)}</td>`
            + `</tr>`;
        }).join("")
      : `<tr><td colspan="4" class="diff-empty">Sin diferencias en modo ${escapeHtml(mode || "")}.</td></tr>`;
    return `<table class="diff-sbs"><colgroup><col class="diff-col-ln"><col class="diff-col-tx"><col class="diff-col-ln"><col class="diff-col-tx"></colgroup><tbody>${rowsHtml}</tbody></table>`;
  }

  function extractTaskErrorSnippet(logText, maxLines = 45) {
    const raw = String(logText == null ? "" : logText).replace(/\r\n/g, "\n").trim();
    if (!raw) return "";
    const lines = raw.split("\n");
    const errIdx = lines.findIndex((l) =>
      /(\[ERROR\]|BUILD FAILURE|Exception|AssertionError|Caused by:|COMPILATION ERROR)/i.test(l)
    );
    let slice;
    if (errIdx >= 0) {
      const start = Math.max(0, errIdx - 2);
      slice = lines.slice(start, start + maxLines);
    } else {
      slice = lines.slice(Math.max(0, lines.length - maxLines));
    }
    return slice.join("\n").trim();
  }

  function pushNavHistory(hist, entry, max = 50) {
    const base = hist && Array.isArray(hist.entries)
      ? hist
      : { entries: [], index: -1 };
    if (!entry || !entry.path) return base;
    const item = {
      repo: String(entry.repo || ""),
      path: normalizeRepoPath(entry.path),
      line: Number(entry.line) > 0 ? Number(entry.line) : 1,
      col: Number(entry.col) > 0 ? Number(entry.col) : 1,
    };
    const head = base.entries.slice(0, base.index + 1);
    const prev = head[head.length - 1];
    if (prev && prev.repo === item.repo && prev.path === item.path && prev.line === item.line) {
      return { entries: head, index: head.length - 1 };
    }
    head.push(item);
    const trimmed = head.length > max ? head.slice(head.length - max) : head;
    return { entries: trimmed, index: trimmed.length - 1 };
  }

  function stepNavHistory(hist, delta) {
    const base = hist && Array.isArray(hist.entries) ? hist : { entries: [], index: -1 };
    const nextIdx = base.index + Number(delta || 0);
    if (nextIdx < 0 || nextIdx >= base.entries.length) {
      return { hist: base, entry: null };
    }
    return {
      hist: { entries: base.entries, index: nextIdx },
      entry: base.entries[nextIdx],
    };
  }

  function findTestTargetAtLine(path, lines, line) {
    const norm = normalizeRepoPath(path);
    if (!norm.endsWith(".java")) return null;
    const fileName = norm.split("/").pop() || "";
    const className = fileName.replace(/\.java$/i, "");
    const arr = Array.isArray(lines) ? lines : [];
    const idx = Math.max(0, Math.min(arr.length - 1, (Number(line) || 1) - 1));
    const isTestFile = /(Test|Tests|IT)\.java$/.test(fileName) || norm.includes("src/test/");
    if (!isTestFile && !arr.some((l) => /@(Test|ParameterizedTest|RepeatedTest)\b/.test(l))) {
      return null;
    }

    let methodName = "";
    const minSearch = Math.max(0, idx - 25);
    let sawTestAnn = false;
    for (let i = idx; i >= minSearch; i--) {
      const txt = arr[i] || "";
      if (/@(Test|ParameterizedTest|RepeatedTest)\b/.test(txt)) {
        sawTestAnn = true;
        break;
      }
      const mm = /(?:public|protected|private)?\s*(?:static\s+)?void\s+([A-Za-z_$][A-Za-z0-9_$]*)\s*\(/.exec(txt);
      if (mm && !methodName) {
        methodName = mm[1];
      }
    }
    if (sawTestAnn && !methodName) {
      const maxSearch = Math.min(arr.length - 1, idx + 8);
      for (let i = idx; i <= maxSearch; i++) {
        const mm = /(?:public|protected|private)?\s*(?:static\s+)?void\s+([A-Za-z_$][A-Za-z0-9_$]*)\s*\(/.exec(arr[i] || "");
        if (mm) {
          methodName = mm[1];
          break;
        }
      }
    }
    if (sawTestAnn && methodName) {
      return { className, methodName, spec: `${className}#${methodName}` };
    }
    if (isTestFile && className) {
      return { className, methodName: "", spec: className };
    }
    return null;
  }

  function resolveUiSkillValue(prefs, ctx, writeChecked, availableSkills) {
    const p = prefs || {};
    const c = ctx || {};
    const list = Array.isArray(availableSkills) ? availableSkills : [];
    const wanted = p.skill || (writeChecked ? (c.writeDefaultSkill || c.defaultSkill) : c.defaultSkill) || "none";
    const exists = wanted === "none" || list.some((s) => s.id === wanted);
    return exists ? wanted : "none";
  }

  function formatMapaPrompt(n) {
    if (!n || !n.found) return "";
    const lines = [`Contexto de llamadas (${n.spec || "método"}):`];
    if (Array.isArray(n.seeds) && n.seeds.length) {
      lines.push("- Centro: " + n.seeds.map((s) => `${s.label} (${s.path}:${s.line})`).join(", "));
    }
    if (Array.isArray(n.callers) && n.callers.length) {
      lines.push("- Llamadores: " + n.callers.slice(0, 12).map((c) => `${c.label} (${c.path}:${c.line})`).join(", "));
    }
    if (Array.isArray(n.callees) && n.callees.length) {
      lines.push("- Llamados: " + n.callees.slice(0, 12).map((c) => `${c.label} (${c.path}:${c.line})`).join(", "));
    }
    if (Array.isArray(n.tests) && n.tests.length) {
      lines.push("- Tests afectados: " + n.tests.slice(0, 10).map((t) => `${t.name} (${t.path}:${t.line})`).join(", "));
    }
    return lines.join("\n");
  }

  function relativizeRepoFile(rawFile, repoPath) {
    const raw = String(rawFile || "").trim();
    if (!raw) return "";
    const normRaw = raw.replace(/\\/g, "/");
    const normRepo = String(repoPath || "").trim().replace(/\\/g, "/").replace(/\/+$/, "");
    if (!normRepo) {
      return normRaw.replace(/^\.\//, "");
    }
    if (normRaw === normRepo) {
      return "";
    }
    const prefix = normRepo + "/";
    if (normRaw.startsWith(prefix)) {
      return normRaw.slice(prefix.length);
    }
    if (/^[A-Za-z]:\//.test(normRaw) || normRaw.startsWith("/")) {
      return "";
    }
    return normRaw.replace(/^\.\//, "");
  }

  function stripRepoPrefixInText(text, repoPath) {
    let out = String(text || "");
    const rawRepo = String(repoPath || "").trim();
    if (!rawRepo) return out;
    const slash = rawRepo.replace(/\\/g, "/").replace(/\/+$/, "");
    const back = slash.replace(/\//g, "\\");
    if (slash) out = out.split(slash + "/").join("");
    if (back) out = out.split(back + "\\").join("");
    return out;
  }

  function extractProblemLocation(text, code, paths, repoPath) {
    const s = String(text || "");
    const pomM = /Non-parseable POM\s+((?:[A-Za-z]:)?[^\s:]+).*?@\s*line\s+(\d+)(?:,\s*column\s+(\d+))?/i.exec(s);
    if (pomM) {
      const file = repoPath ? relativizeRepoFile(pomM[1], repoPath) : pomM[1];
      return file ? { file, line: Number(pomM[2]) || 1 } : { file: "", line: 0 };
    }
    const mvnM = /([A-Za-z0-9_./\\-]+\.[A-Za-z0-9]+):\[(\d+),(\d+)\]/.exec(s);
    if (mvnM) {
      return { file: mvnM[1], line: Number(mvnM[2]) || 1 };
    }
    const refM = /([A-Za-z0-9_./\\-]+\.[A-Za-z0-9]+):(\d+)/.exec(s);
    if (refM) {
      return { file: refM[1], line: Number(refM[2]) || 1 };
    }
    if (code !== "BORRA" && code !== "SIN_CAMBIOS" && Array.isArray(paths) && paths.length > 0 && paths[0]) {
      return { file: String(paths[0]), line: 1 };
    }
    return { file: "", line: 0 };
  }

  function formatVeredictoTime(iso) {
    if (!iso) return "";
    const d = new Date(iso);
    if (Number.isNaN(d.getTime())) return String(iso);
    return [d.getHours(), d.getMinutes(), d.getSeconds()]
      .map((n) => String(n).padStart(2, "0"))
      .join(":");
  }

  function baseFileName(p) {
    const s = normalizeRepoPath(p);
    if (!s) return "";
    const idx = s.lastIndexOf("/");
    return idx >= 0 ? s.slice(idx + 1) : s;
  }

  function cleanWarningText(code, message, linkedFile, paths) {
    let txt = String(message || code || "").trim();
    if (code) {
      const prefixRe = new RegExp(`^${code.replace(/[.*+?^${}()|[\]\\]/g, "\\$&")}\\s*:\\s*`);
      txt = txt.replace(prefixRe, "").trim();
    }
    const pathList = Array.isArray(paths) ? paths.filter(Boolean).map(normalizeRepoPath) : [];
    const normLinked = normalizeRepoPath(linkedFile);
    if (normLinked && pathList.length === 1 && pathList[0] === normLinked) {
      const escaped = normLinked.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
      const suffixRe = new RegExp(`(?:\\s*:\\s*|\\s+)${escaped}$`);
      const stripped = txt.replace(suffixRe, "").trim();
      if (stripped) {
        txt = stripped;
      } else if (txt === normLinked) {
        txt = "";
      }
    }
    return txt;
  }

  function buildVeredictoViewModel(parteA, veredicto, opts) {
    const o = opts || {};
    if (o.verifying) {
      const g = o.guardian || null;
      const extBuilds = g && Array.isArray(g.externalMavenBuilds) ? g.externalMavenBuilds : [];
      const runningTasks = g && Array.isArray(g.runningTasks) ? g.runningTasks : [];
      const ownBuildRunning = Boolean(
        o.repo && runningTasks.some((t) => t && t.repo === o.repo && t.kind === "build")
      );
      const extPid = (!ownBuildRunning && extBuilds.length > 0 && extBuilds[0] && extBuilds[0].pid)
        ? Number(extBuilds[0].pid)
        : 0;
      const waitingExternalMaven = extPid > 0;
      const waitMsg = waitingExternalMaven
        ? `Esperando a que termine un Maven externo (PID ${extPid})`
        : "Verificando delta del agente…";
      return {
        tone: "st-warn",
        pill: "Verificando…",
        topText: "Verificando…",
        statusText: waitingExternalMaven ? waitMsg : "Verificando…",
        msg: waitMsg,
        waitingExternalMaven,
        counts: "tests: — · fallos: — · saltados: —",
        time: "…",
        stale: false,
        autoOpen: false,
        badge: "…",
        details: [],
      };
    }

    const paWarnings = (parteA && Array.isArray(parteA.warnings)) ? parteA.warnings : [];
    const vWarnings = (veredicto && Array.isArray(veredicto.warnings)) ? veredicto.warnings : [];
    const seen = new Set();
    const mergedWarnings = [];
    for (const w of [...paWarnings, ...vWarnings]) {
      if (!w) continue;
      const key = `${w.code || ""}|${w.message || ""}`;
      if (seen.has(key)) continue;
      seen.add(key);
      mergedWarnings.push(w);
    }

    const sinCambios = mergedWarnings.find((w) => w.code === "SIN_CAMBIOS");
    const effectiveWarnings = sinCambios ? [sinCambios] : mergedWarnings;

    const details = [];
    if (veredicto && Array.isArray(veredicto.failures)) {
      for (const f of veredicto.failures) {
        if (!f) continue;
        const txt = f.message ? `${f.test || "FALLO"} — ${f.message}` : String(f.test || "FALLO");
        const serverFile = normalizeRepoPath(f.file || "");
        const serverLineRaw = Number(f.line);
        const serverLine = Number.isFinite(serverLineRaw) && serverLineRaw > 0 ? serverLineRaw : 0;
        const msgLoc = extractProblemLocation(f.message || "", "FALLO", []);
        let file = serverFile || msgLoc.file;
        let line = msgLoc.line;
        if (serverFile) {
          if (serverLine > 1) {
            line = serverLine;
          } else {
            const msgBase = baseFileName(msgLoc.file);
            const srvBase = baseFileName(serverFile);
            line = (msgLoc.file && msgBase === srvBase && msgLoc.line > 0) ? msgLoc.line : (serverLine || 1);
          }
        }
        details.push({ code: "FALLO", file, line, text: txt, tone: "st-err", test: String(f.test || "") });
      }
    }
    if (veredicto && veredicto.status === "NO_COMPILA" && veredicto.firstCompileError) {
      const loc = extractProblemLocation(veredicto.firstCompileError, "COMPILACION", []);
      details.push({
        code: "COMPILACION",
        file: loc.file,
        line: loc.line,
        text: veredicto.firstCompileError,
        tone: "st-err",
      });
    }
    if (veredicto && veredicto.status === "FALLO_BUILD" && veredicto.summary) {
      const rawBuild = String(veredicto.summary).replace(/^fallo de build\s*:\s*/i, "").trim();
      const cleanBuild = o.repoPath ? stripRepoPrefixInText(rawBuild, o.repoPath) : rawBuild;
      const loc = extractProblemLocation(cleanBuild, "FALLO_BUILD", [], o.repoPath);
      details.push({
        code: "FALLO_BUILD",
        file: loc.file,
        line: loc.line,
        text: cleanBuild || veredicto.summary,
        tone: "st-err",
      });
    }
    for (const w of effectiveWarnings) {
      const code = w.code || "AVISO";
      const loc = code === "SIN_CAMBIOS"
        ? { file: "", line: 0 }
        : extractProblemLocation(w.message, code, w.paths);
      details.push({
        code,
        file: loc.file,
        line: loc.line,
        text: cleanWarningText(code, w.message, loc.file, w.paths),
        tone: "st-warn",
      });
    }

    if (!veredicto) {
      if (sinCambios) {
        return {
          tone: "st-warn",
          pill: "SIN_CAMBIOS",
          topText: "SIN_CAMBIOS",
          statusText: "SIN_CAMBIOS",
          msg: cleanWarningText("SIN_CAMBIOS", sinCambios.message, "", []) || "el delta no tiene cambios efectivos",
          counts: "tests: — · fallos: — · saltados: —",
          time: "",
          stale: false,
          autoOpen: false,
          badge: "0",
          details,
        };
      }
      const hasFoto = Boolean(parteA && parteA.hasFoto);
      const warnCount = details.length;
      return {
        tone: warnCount > 0 ? "st-warn" : "st-neutral",
        pill: hasFoto ? "Sin verificar" : "Sin foto",
        topText: hasFoto ? (warnCount > 0 ? `Sin verificar · ${warnCount} avisos` : "Sin verificar") : "Sin foto",
        statusText: hasFoto ? (warnCount > 0 ? `Sin verificar · avisos: ${warnCount}` : "Sin verificar") : "Sin foto activa",
        msg: hasFoto ? "Pulsa Verificar para ejecutar los tests afectados" : "Sin foto activa del agente",
        counts: "tests: — · fallos: — · saltados: —",
        time: "",
        stale: false,
        autoOpen: false,
        badge: String(warnCount),
        details,
      };
    }

    const status = String(veredicto.status || "");
    const stale = Boolean(veredicto.desactualizado);
    const exec = Number(veredicto.executedTests || 0);
    const skip = Number(veredicto.skippedTests || 0);
    const fail = Number(veredicto.failedTests || 0);
    const counts = (status === "NO_COMPILA" || status === "FALLO_BUILD" || status === "TIEMPO")
      ? "tests: — · fallos: — · saltados: —"
      : `tests: ${exec} · fallos: ${fail} · saltados: ${skip}`;

    let tone = "st-warn";
    let pill = status;
    let topText = status;
    let statusText = status;
    let autoOpen = false;

    if (status === "VERDE" || status === "VERDE, con avisos") {
      const hasWarnings = details.length > 0 || status === "VERDE, con avisos";
      pill = hasWarnings ? "VERDE, con avisos" : "VERDE";
      tone = (stale || hasWarnings) ? "st-warn" : "st-verde";
      if (stale) {
        topText = "VERDE · Desactualizado";
        statusText = `VERDE (Desactualizado) · tests: ${exec}`;
      } else if (hasWarnings) {
        topText = `VERDE · ${details.length} aviso${details.length === 1 ? "" : "s"}`;
        statusText = `VERDE · tests: ${exec} · avisos: ${details.length}`;
      } else {
        topText = `VERDE · ${exec}/${exec} OK`;
        statusText = `VERDE · tests: ${exec} · fallos: 0`;
      }
    } else if (status === "ROJO") {
      tone = "st-err";
      topText = `ROJO · ${fail} fallo${fail === 1 ? "" : "s"}`;
      statusText = `ROJO · tests: ${exec} · fallos: ${fail}`;
      autoOpen = !stale;
    } else if (status === "NO_COMPILA") {
      tone = "st-err";
      topText = "NO_COMPILA · error de compilación";
      statusText = "NO_COMPILA · error de compilación";
      autoOpen = !stale;
    } else if (status === "FALLO_BUILD") {
      tone = "st-err";
      topText = "FALLO_BUILD · Maven";
      statusText = "FALLO_BUILD · Maven";
      autoOpen = !stale;
    } else if (status === "TIEMPO") {
      tone = "st-err";
      topText = "TIEMPO · agotado";
      statusText = "TIEMPO · tiempo máximo superado";
    } else if (status === "SIN_TESTS") {
      tone = "st-warn";
      topText = "SIN_TESTS · 0 ejec.";
      statusText = `SIN_TESTS · 0 ejecutados · ${skip} saltados`;
    }

    let msg = veredicto.summary ? String(veredicto.summary) : status;
    if (status === "NO_COMPILA" && veredicto.firstCompileError) {
      msg = "error de compilación";
    } else if (status === "FALLO_BUILD" && details.some((d) => d.code === "FALLO_BUILD")) {
      msg = "fallo de build";
    }
    return {
      tone,
      pill,
      topText,
      statusText,
      msg,
      counts,
      time: formatVeredictoTime(veredicto.updatedAt),
      stale,
      autoOpen,
      badge: String(details.length),
      details,
    };
  }

  const LAYOUT_PREFS_KEY = "idefalso.layout";

  function loadLayoutPrefs(storage) {
    const defaults = { chatClosed: false, bottomCollapsed: false, bottomTab: "problemas", leftDockedOpen: true };
    if (!storage || typeof storage.getItem !== "function") return defaults;
    try {
      const raw = storage.getItem(LAYOUT_PREFS_KEY);
      if (!raw) return defaults;
      const parsed = JSON.parse(raw);
      if (!parsed || typeof parsed !== "object") return defaults;
      return {
        chatClosed: Boolean(parsed.chatClosed),
        bottomCollapsed: Boolean(parsed.bottomCollapsed),
        bottomTab: parsed.bottomTab === "salida" ? "salida" : "problemas",
        leftDockedOpen: parsed.leftDockedOpen === undefined ? true : Boolean(parsed.leftDockedOpen),
      };
    } catch (_) {
      return defaults;
    }
  }

  function saveLayoutPrefs(storage, prefs) {
    if (!storage || typeof storage.setItem !== "function") return;
    const p = prefs || {};
    const norm = {
      chatClosed: Boolean(p.chatClosed),
      bottomCollapsed: Boolean(p.bottomCollapsed),
      bottomTab: p.bottomTab === "salida" ? "salida" : "problemas",
      leftDockedOpen: p.leftDockedOpen === undefined ? true : Boolean(p.leftDockedOpen),
    };
    try {
      storage.setItem(LAYOUT_PREFS_KEY, JSON.stringify(norm));
    } catch (_) {}
  }

  function formatFotoWarningBanner(warning) {
    const s = String(warning || "").trim();
    if (!s) return "";
    return /^aviso\b/i.test(s) ? s : `Aviso de foto: ${s}`;
  }

  function nextBannerState(current, event) {
    const cur = {
      banner: current && typeof current.banner === "string" ? current.banner : "",
      fotoWarning: current && typeof current.fotoWarning === "string" ? current.fotoWarning : "",
    };
    const ev = event || {};
    switch (ev.type) {
      case "setBanner":
        return { banner: String(ev.text || ""), fotoWarning: cur.fotoWarning };
      case "setFotoWarning":
        return { banner: cur.banner, fotoWarning: String(ev.text || "") };
      case "dismissFotoWarning":
        return { banner: cur.banner, fotoWarning: "" };
      case "fotoDecided":
        return { banner: cur.banner, fotoWarning: ev.fotoStillActive ? cur.fotoWarning : "" };
      case "verifyStart":
        return { banner: "", fotoWarning: cur.fotoWarning };
      default:
        return cur;
    }
  }

  function splitPathForBreadcrumb(rawPath) {
    const norm = normalizeRepoPath(rawPath);
    if (!norm) return { dir: "", name: "" };
    const parts = norm.split("/");
    const name = parts.pop() || "";
    const dir = parts.length > 1 ? `…/${parts[parts.length - 1]}/` : (parts.length ? `${parts[0]}/` : "");
    return { dir, name };
  }

  function formatBreadcrumbModel(view, opts) {
    const o = opts || {};
    const v = view || "code";
    if (v === "diff") {
      const df = normalizeRepoPath(o.diffFile || "");
      if (!df) {
        return { prefix: "Diff", dir: "", name: "Sin cambios", title: "", sym: "" };
      }
      const sp = splitPathForBreadcrumb(df);
      return { prefix: "Diff", dir: sp.dir, name: sp.name, title: df, sym: "" };
    }
    if (v === "mapa") {
      const fp = normalizeRepoPath(o.filePath || "");
      const sp = splitPathForBreadcrumb(fp);
      return { prefix: "Mapa", dir: sp.dir, name: sp.name || "Sin fichero", title: fp, sym: "" };
    }
    if (v === "entrega") {
      const nombre = o.entregaPaso || "Antes del push";
      return { prefix: "Entrega", dir: "", name: nombre, title: nombre, sym: "" };
    }
    if (o.docView) {
      const dt = String(o.docTitle || o.docView || "");
      return { prefix: "", dir: "", name: dt, title: dt, sym: "" };
    }
    const fp = normalizeRepoPath(o.filePath || "");
    if (!fp) {
      return { prefix: "", dir: "", name: "", title: "", sym: "" };
    }
    const sp = splitPathForBreadcrumb(fp);
    return { prefix: "", dir: sp.dir, name: sp.name, title: fp, sym: String(o.activeSym || "") };
  }

  const EXAMPLE_PR_PROPERTIES = [
    "# .idefalso/pr.properties",
    "rama.base=development",
    "ramas.protegidas=main,master,development,develop",
    "titulo.marca=[sec-scan]",
    "cobertura.minima.lineas=65",
    "cobertura.minima.ramas=65",
    "marcadores.prohibidos=FIXME_DEPLOY",
    "marcadores.carpetas=ci,cd",
    "pom.parent.artefacto=spring-boot-starter-parent",
    "pom.parent.minimo=4.0.0",
  ].join("\n");

  const PREPUSH_NOMBRES = {
    veredicto: "Veredicto de la última tarea",
    rama: "Rama y árbol",
    tests: "Tests",
    cobertura: "Cobertura",
    puertas: "Tests quitados o apagados",
    marcadores: "Marcadores prohibidos",
    parent: "Parent del pom",
    titulo: "Título de la PR",
  };

  const PREPUSH_PISTAS = {
    veredicto: { texto: "Pulsa Verificar", accion: "verificar" },
    tests: { texto: "Pasa los tests con cobertura", accion: "" },
    cobertura: { texto: "Pasa los tests con cobertura", accion: "" },
    rama: { texto: "Define ramas.protegidas en .idefalso/pr.properties", accion: "" },
    puertas: { texto: "Define rama.base en .idefalso/pr.properties", accion: "" },
    marcadores: { texto: "Define marcadores.prohibidos y marcadores.carpetas en .idefalso/pr.properties", accion: "" },
    parent: { texto: "Define pom.parent.artefacto y pom.parent.minimo en .idefalso/pr.properties", accion: "" },
    titulo: { texto: "Define titulo.marca en .idefalso/pr.properties", accion: "" },
  };
  const PREPUSH_PISTA_SIN_COMMITS = { texto: "Haz un commit en la rama", accion: "" };

  function parsePrepushLocation(raw) {
    const text = normalizeRepoPath(raw || "").trim();
    if (!text) return null;
    const m = /^(.+?):(\d+)$/.exec(text);
    const file = m ? m[1] : text;
    const line = m ? Math.max(1, Number.parseInt(m[2], 10) || 1) : 1;
    const base = baseFileName(file) || file;
    const label = m ? `${base}:${line}` : base;
    return { file, line, label, full: text };
  }

  function buildPrepushViewModel(report) {
    const r = report || {};
    const list = Array.isArray(r.checks) ? r.checks : [];
    let okCount = 0;
    let malCount = 0;
    let sinMedirCount = 0;
    const sinCommitsPropios = r.hasOwnCommits === false;
    const checks = list.map((c) => {
      const st = String(c && c.estado || "SIN_MEDIR");
      let cls = "warn";
      let rowCls = "is-warn";
      let lbl = "SIN MEDIR";
      if (st === "BIEN") {
        okCount++;
        cls = "ok";
        rowCls = "";
        lbl = "BIEN";
      } else if (st === "MAL") {
        malCount++;
        cls = "err";
        rowCls = "is-err";
        lbl = "MAL";
      } else {
        sinMedirCount++;
      }
      const id = String(c && c.id || "");
      const detalle = String(c && c.detalle || "");
      const pista = st === "BIEN" || st === "MAL"
        ? null
        : (id === "titulo" && sinCommitsPropios ? PREPUSH_PISTA_SIN_COMMITS : PREPUSH_PISTAS[id]) || null;
      return {
        id,
        nombre: PREPUSH_NOMBRES[id] || id,
        estado: st,
        cls,
        rowCls,
        lbl,
        detalle,
        pista: pista ? pista.texto : "",
        accion: pista ? pista.accion : "",
        texto: pista ? pista.texto : detalle,
        loc: parsePrepushLocation(c && c.ubicacion),
      };
    });

    const total = checks.length || 8;
    let tone = "st-verde";
    let stepCls = "ok";
    let badge = `${okCount}/${total}`;
    const summary = `${okCount} bien · ${malCount} mal · ${sinMedirCount} sin medir`;
    if (malCount > 0) {
      tone = "st-err";
      stepCls = "err";
      badge = `${malCount} MAL`;
    } else if (sinMedirCount > 0) {
      tone = "st-warn";
      stepCls = "warn";
      badge = okCount > 0 ? `${okCount}/${total}` : "SIN MEDIR";
    }

    return {
      repo: String(r.repo || ""),
      branch: String(r.branch || ""),
      ok: Boolean(r.ok) && malCount === 0,
      configPresent: r.configPresent !== false,
      showConfigExample: r.configPresent === false,
      sinCommitsPropios,
      tituloPropuesto: String(r.tituloPropuesto || ""),
      cuerpoPropuesto: String(r.cuerpoPropuesto || ""),
      tone,
      stepCls,
      badge,
      summary,
      checks,
    };
  }

  const api = {
    MAX_HIGHLIGHT_LINES,
    MAX_LIVE_STREAM_CHARS,
    escapeHtml,
    highlightJavaLine,
    renderCodeLines,
    parseFileRefs,
    renderMessageTextWithRefs,
    parseUnifiedDiff,
    sliceDiffLines,
    buildHandoffCardModel,
    loadRepoSession,
    saveRepoSession,
    recordOpenFile,
    updateCursor,
    identifierAt,
    offsetToLineCol,
    parseTaskArgs,
    formatOutlineKind,
    trimLeftPath,
    formatBytesGb,
    paletteSymbolKey,
    mergePaletteItems,
    formatAgentErrorBanner,
    appendBoundedText,
    isScrolledNearBottom,
    isLatestSeq,
    computePollBackoffMs,
    shouldAbortPolling,
    guardianServiceSignature,
    formatAgentMetrics,
    loadAgentPrefs,
    saveAgentPrefs,
    buildAskQuery,
    buildSideBySideDiff,
    renderSideBySideDiffTableHtml,
    extractTaskErrorSnippet,
    pushNavHistory,
    stepNavHistory,
    findTestTargetAtLine,
    formatMapaPrompt,
    resolveUiSkillValue,
    extractProblemLocation,
    buildVeredictoViewModel,
    loadLayoutPrefs,
    saveLayoutPrefs,
    formatFotoWarningBanner,
    nextBannerState,
    formatBreadcrumbModel,
    EXAMPLE_PR_PROPERTIES,
    PREPUSH_NOMBRES,
    parsePrepushLocation,
    buildPrepushViewModel,
  };

  if (typeof module === "object" && module.exports) {
    module.exports = api;
  }
  root.IdeCore = api;
})(typeof globalThis !== "undefined" ? globalThis : this);
