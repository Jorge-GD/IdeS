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

    const refRe = /(^|[^A-Za-z0-9_./:-])((?:[A-Za-z0-9._-]+\/)*[A-Za-z0-9._-]+\.(?:java|xml|yml|yaml|properties|md|txt|json|sql|sh|ps1|js|ts|css|html|gradle|kt)):(\d+)(?::(\d+))?(?![A-Za-z0-9_])/gi;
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
      const line = Number.parseInt(m[3], 10);
      if (!Number.isFinite(line) || line <= 0) {
        continue;
      }
      const col = m[4] ? Number.parseInt(m[4], 10) : null;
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
    const msg = String(snap.handoffError || "").trim();
    if (!msg) return "";
    if (snap.status === "failed") {
      return msg.startsWith("Copilot: ") ? msg : `El agente terminó con error: ${msg}`;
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
  };

  if (typeof module === "object" && module.exports) {
    module.exports = api;
  }
  root.IdeCore = api;
})(typeof globalThis !== "undefined" ? globalThis : this);
