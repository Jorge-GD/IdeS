package ide.pr;

import ide.XmlEntityLimits;
import org.xml.sax.Attributes;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

import javax.xml.XMLConstants;
import javax.xml.parsers.SAXParser;
import javax.xml.parsers.SAXParserFactory;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.text.Normalizer;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Lector propio y seguro de informes Sonar .xlsx (zip + SAX sin DTD ni entidades externas).
 */
public final class XlsxReader {

    public static final long MAX_UNCOMPRESSED_BYTES = 50L * 1024L * 1024L;
    /**
     * Incidencias por hoja (filas con algun texto; la cabecera y las filas vacias o de solo espacios no cuentan).
     * Medido el 04-12-2026 en docs/revision/c4-tope-filas.md: con filas reales
     * (8 columnas, mensaje de 120 caracteres) la memoria de la ventana (-Xmx48m) carga 49.000; el tope es la mitad,
     * a miles. Con 200.000 la ventana se quedaba sin memoria antes de llegar al tope.
     */
    public static final int MAX_INCIDENTS = 24_000;
    private static final String MAX_INCIDENTS_TEXT = String.format(Locale.GERMANY, "%,d", MAX_INCIDENTS);

    private static final Pattern CELL_COL_REF = Pattern.compile("^([A-Za-z]+)");
    private static final Pattern LINE_PATTERN = Pattern.compile("^(?:[Ll]\\s*(\\d+)|(\\d+)\\s*[Ll]?)$");
    private static final Pattern ISO_DATE = Pattern.compile("(\\d{4})-(\\d{2})-(\\d{2})");
    private static final Pattern DMY_DATE = Pattern.compile("(?<!\\d)(\\d{1,2})/(\\d{1,2})/(\\d{4})(?!\\d)");

    private static final List<String> ALL_COLUMNS = List.of(
            "Severity", "Message", "Issue Type", "Path", "Line Number", "Resource", "Tags", "Language");
    private static final List<String> REQUIRED_COLUMNS = List.of(
            "Severity", "Message", "Issue Type", "Path");

    public static final class InvalidXlsxException extends IOException {
        public InvalidXlsxException(String message) {
            super(message);
        }

        public InvalidXlsxException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    public record RawIssue(
            int rowNum,
            String severity,
            String message,
            String language,
            String issueType,
            String resource,
            String path,
            int line,
            boolean rareLine,
            List<String> tags) {}

    public record RuleSummary(String ruleName, int count) {}

    public record WorkbookData(
            String analysisDateIso,
            String rawDateText,
            List<RuleSummary> issuesByRule,
            List<RawIssue> issues,
            int rareLineCount) {}

    private record SheetMeta(String name, String rId, int pos) {}

    private XlsxReader() {}

    public static WorkbookData read(Path xlsxPath, SonarConfig config) throws IOException {
        return read(xlsxPath, config, null);
    }

    public static WorkbookData read(Path xlsxPath, SonarConfig config, String displayName) throws IOException {
        if (xlsxPath == null) {
            throw new InvalidXlsxException("Ruta de .xlsx vacía");
        }
        String fileName = (displayName != null && !displayName.isBlank())
                ? displayName.trim()
                : (xlsxPath.getFileName() == null ? xlsxPath.toString() : xlsxPath.getFileName().toString());
        long[] totalRead = {0L};
        try (ZipFile zip = new ZipFile(xlsxPath.toFile())) {
            rejectIfDeclaredSizeTooBig(zip, fileName);
            ZipEntry wbEntry = zip.getEntry("xl/workbook.xml");
            if (wbEntry == null) {
                throw new InvalidXlsxException(fileName + " no es un .xlsx válido (falta xl/workbook.xml)");
            }
            List<SheetMeta> sheets = parseWorkbook(zip, wbEntry, totalRead, fileName);
            Map<String, String> rels = new LinkedHashMap<>();
            String[] sharedPath = {"xl/sharedStrings.xml"};
            ZipEntry relsEntry = zip.getEntry("xl/_rels/workbook.xml.rels");
            if (relsEntry != null) {
                parseWorkbookRels(zip, relsEntry, rels, sharedPath, totalRead, fileName);
            }
            List<String> sharedStrings = new ArrayList<>();
            ZipEntry ssEntry = zip.getEntry(sharedPath[0]);
            if (ssEntry != null) {
                parseSharedStrings(zip, ssEntry, sharedStrings, totalRead, fileName);
            }

            // 1. Executive Summary -> Fecha de Analisis
            String rawDate = "";
            String dateIso = "";
            for (SheetMeta sm : sheets) {
                if ("executive summary".equals(fold(sm.name()))) {
                    Map<Integer, Map<Integer, String>> rows = parseSheet(zip, resolveSheetEntry(sm, rels), sharedStrings, totalRead, fileName);
                    String[] extracted = extractAnalysisDate(rows);
                    rawDate = extracted[0];
                    dateIso = extracted[1];
                    break;
                }
            }

            // 2. Issues by Rule
            List<RuleSummary> byRule = List.of();
            for (SheetMeta sm : sheets) {
                if ("issues by rule".equals(fold(sm.name()))) {
                    Map<Integer, Map<Integer, String>> rows = parseSheet(zip, resolveSheetEntry(sm, rels), sharedStrings, totalRead, fileName);
                    byRule = extractIssuesByRule(rows);
                    break;
                }
            }

            // 3. Issues Breakdown (o primera hoja con las 4 columnas obligatorias)
            List<SheetMeta> ordered = new ArrayList<>(sheets.size());
            for (SheetMeta sm : sheets) {
                if ("issues breakdown".equals(fold(sm.name()))) {
                    ordered.add(sm);
                }
            }
            for (SheetMeta sm : sheets) {
                if (!"issues breakdown".equals(fold(sm.name()))) {
                    ordered.add(sm);
                }
            }

            HeaderMatch chosenHeader = null;
            Map<Integer, Map<Integer, String>> chosenRows = null;
            String breakdownError = "";
            for (SheetMeta sm : ordered) {
                String entryName = resolveSheetEntry(sm, rels);
                if (zip.getEntry(entryName) == null) {
                    continue;
                }
                Map<Integer, Map<Integer, String>> rows = parseSheet(zip, entryName, sharedStrings, totalRead, fileName);
                HeaderMatch hdr = findHeader(rows, config);
                if (hdr != null && hdr.missing().isEmpty()) {
                    chosenHeader = hdr;
                    chosenRows = rows;
                    break;
                }
                if ("issues breakdown".equals(fold(sm.name()))) {
                    List<String> miss = hdr == null ? REQUIRED_COLUMNS : hdr.missing();
                    breakdownError = "En " + fileName + " la hoja '" + sm.name()
                            + "' no sirve: falta(n) columna(s) " + String.join(", ", miss);
                }
            }

            if (chosenHeader == null || chosenRows == null) {
                if (!breakdownError.isEmpty()) {
                    throw new InvalidXlsxException(breakdownError);
                }
                throw new InvalidXlsxException("En " + fileName
                        + " no hay hoja 'Issues Breakdown' ni otra con Severity, Message, Issue Type y Path.");
            }

            List<RawIssue> issues = new ArrayList<>();
            int rareLines = 0;
            Map<String, Integer> cols = chosenHeader.cols();
            for (Map.Entry<Integer, Map<Integer, String>> e : chosenRows.entrySet()) {
                int rNum = e.getKey();
                if (rNum <= chosenHeader.headerRow()) {
                    continue;
                }
                Map<Integer, String> cells = e.getValue();
                String sev = cell(cells, cols, "Severity").trim();
                String msg = cell(cells, cols, "Message");
                String path = cell(cells, cols, "Path").trim().replace('\\', '/');
                if (sev.isEmpty() && msg.isBlank() && path.isEmpty()) {
                    continue;
                }
                String lang = cell(cells, cols, "Language").trim();
                String type = cell(cells, cols, "Issue Type").trim();
                String res = cell(cells, cols, "Resource").trim();
                String rawLine = cell(cells, cols, "Line Number").trim();
                ParsedLine pl = parseLineNumber(rawLine);
                if (pl.rare()) {
                    rareLines++;
                }
                String rawTags = cell(cells, cols, "Tags");
                List<String> tags = parseTags(rawTags);
                issues.add(new RawIssue(rNum, sev, msg, lang, type, res, path, pl.line(), pl.rare(), tags));
            }
            return new WorkbookData(dateIso, rawDate, byRule, List.copyOf(issues), rareLines);
        } catch (InvalidXlsxException e) {
            throw e;
        } catch (Exception e) {
            if (hasDoctypeError(e)) {
                throw new InvalidXlsxException(fileName + ": el fichero trae DOCTYPE y no se admite");
            }
            throw new InvalidXlsxException(fileName + " no se puede leer como .xlsx: " + e.getMessage(), e);
        }
    }

    private static boolean hasDoctypeError(Throwable t) {
        Throwable cur = t;
        while (cur != null) {
            String msg = cur.getMessage();
            if (msg != null) {
                String lower = msg.toLowerCase(Locale.ROOT);
                if (lower.contains("disallow-doctype-decl") || lower.contains("doctype")) {
                    return true;
                }
            }
            cur = cur.getCause();
        }
        return false;
    }

    public record ParsedLine(int line, boolean rare) {}

    public static ParsedLine parseLineNumber(String raw) {
        if (raw == null || raw.isBlank()) {
            return new ParsedLine(0, false);
        }
        String trimmed = raw.trim();
        if (trimmed.endsWith(".0") && trimmed.length() > 2) {
            String intPart = trimmed.substring(0, trimmed.length() - 2);
            if (intPart.chars().allMatch(Character::isDigit)) {
                trimmed = intPart;
            }
        }
        Matcher m = LINE_PATTERN.matcher(trimmed);
        if (m.matches()) {
            String digits = m.group(1) != null ? m.group(1) : m.group(2);
            try {
                int ln = Integer.parseInt(digits);
                return ln > 0 ? new ParsedLine(ln, false) : new ParsedLine(0, true);
            } catch (NumberFormatException e) {
                return new ParsedLine(0, true);
            }
        }
        return new ParsedLine(0, true);
    }

    private static String cell(Map<Integer, String> cells, Map<String, Integer> cols, String colName) {
        Integer idx = cols.get(colName);
        if (idx == null) {
            return "";
        }
        return cells.getOrDefault(idx, "");
    }

    private static List<String> parseTags(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String p : raw.split(",")) {
            String t = p.trim();
            if (!t.isEmpty()) {
                out.add(t);
            }
        }
        return List.copyOf(out);
    }

    private static String resolveSheetEntry(SheetMeta sm, Map<String, String> rels) {
        if (!sm.rId().isEmpty() && rels.containsKey(sm.rId())) {
            return rels.get(sm.rId());
        }
        return "xl/worksheets/sheet" + sm.pos() + ".xml";
    }

    private static String[] extractAnalysisDate(Map<Integer, Map<Integer, String>> rows) {
        for (Map<Integer, String> cells : rows.values()) {
            List<Integer> colKeys = new ArrayList<>(cells.keySet());
            colKeys.sort(Integer::compareTo);
            for (int i = 0; i < colKeys.size(); i++) {
                String label = fold(cells.get(colKeys.get(i)));
                if (label.contains("fecha de analisis") || label.contains("analysis date")) {
                    for (int j = i + 1; j < colKeys.size(); j++) {
                        String val = cells.get(colKeys.get(j));
                        if (val != null && !val.isBlank()) {
                            return new String[]{val.trim(), parseDateValue(val.trim())};
                        }
                    }
                }
            }
        }
        return new String[]{"", ""};
    }

    /** La fecha en ISO, o "" si ese dia no existe (45/45/2026, 31/02/2026): mejor «sin fecha» que una inventada. */
    private static String existingDate(String year, String month, String day) {
        try {
            return LocalDate.of(Integer.parseInt(year), Integer.parseInt(month), Integer.parseInt(day))
                    .format(DateTimeFormatter.ISO_LOCAL_DATE);
        } catch (DateTimeException e) {
            return "";
        }
    }

    static String parseDateValue(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        Matcher iso = ISO_DATE.matcher(raw);
        if (iso.find()) {
            return existingDate(iso.group(1), iso.group(2), iso.group(3));
        }
        Matcher dmy = DMY_DATE.matcher(raw);
        if (dmy.find()) {
            return existingDate(dmy.group(3), dmy.group(2), dmy.group(1));
        }
        try {
            double serial = Double.parseDouble(raw.replace(',', '.'));
            if (serial >= 20_000 && serial <= 100_000) {
                long days = (long) Math.floor(serial);
                LocalDate date = LocalDate.of(1899, 12, 30).plusDays(days);
                return date.format(DateTimeFormatter.ISO_LOCAL_DATE);
            }
        } catch (NumberFormatException ignored) {
        }
        return "";
    }

    private static List<RuleSummary> extractIssuesByRule(Map<Integer, Map<Integer, String>> rows) {
        int ruleCol = -1;
        int countCol = -1;
        int hdrRow = -1;
        for (Map.Entry<Integer, Map<Integer, String>> e : rows.entrySet()) {
            for (Map.Entry<Integer, String> c : e.getValue().entrySet()) {
                String f = fold(c.getValue());
                if ("rule name".equals(f) || "regla".equals(f) || "rule".equals(f)) {
                    ruleCol = c.getKey();
                } else if ("count".equals(f) || "issues".equals(f) || "incidencias".equals(f) || "total".equals(f)) {
                    countCol = c.getKey();
                }
            }
            if (ruleCol > 0) {
                hdrRow = e.getKey();
                break;
            }
        }
        if (hdrRow < 0) {
            return List.of();
        }
        if (countCol < 0) {
            countCol = firstNumericColumn(rows, hdrRow, ruleCol);
        }
        List<RuleSummary> out = new ArrayList<>();
        for (Map.Entry<Integer, Map<Integer, String>> e : rows.entrySet()) {
            if (e.getKey() <= hdrRow) {
                continue;
            }
            String name = e.getValue().getOrDefault(ruleCol, "").trim();
            if (name.isEmpty()) {
                continue;
            }
            int cnt = 0;
            if (countCol > 0) {
                try {
                    cnt = Integer.parseInt(e.getValue().getOrDefault(countCol, "0").trim());
                } catch (NumberFormatException ignored) {
                }
            }
            out.add(new RuleSummary(name, cnt));
        }
        return List.copyOf(out);
    }

    /** Primera columna (distinta de la de la regla) con algun entero bajo la cabecera; -1 si no hay. */
    private static int firstNumericColumn(Map<Integer, Map<Integer, String>> rows, int hdrRow, int ruleCol) {
        int best = -1;
        for (Map.Entry<Integer, Map<Integer, String>> e : rows.entrySet()) {
            if (e.getKey() <= hdrRow) {
                continue;
            }
            for (Map.Entry<Integer, String> c : e.getValue().entrySet()) {
                if (c.getKey() != ruleCol && (best < 0 || c.getKey() < best) && isInteger(c.getValue())) {
                    best = c.getKey();
                }
            }
        }
        return best;
    }

    private static boolean isInteger(String v) {
        try {
            Integer.parseInt(v.trim());
            return true;
        } catch (NumberFormatException ex) {
            return false;
        }
    }

    private record HeaderMatch(int headerRow, Map<String, Integer> cols, List<String> missing, int requiredHits) {}

    private static HeaderMatch findHeader(Map<Integer, Map<Integer, String>> rows, SonarConfig config) {
        Map<String, List<String>> aliases = new LinkedHashMap<>();
        for (String col : ALL_COLUMNS) {
            List<String> list = new ArrayList<>();
            list.add(fold(col));
            if (config != null && config.aliasPorColumna().containsKey(col)) {
                for (String a : config.aliasPorColumna().get(col)) {
                    list.add(fold(a));
                }
            }
            aliases.put(col, list);
        }

        HeaderMatch best = null;
        for (Map.Entry<Integer, Map<Integer, String>> e : rows.entrySet()) {
            Map<Integer, String> cells = e.getValue();
            Map<String, Integer> cols = new LinkedHashMap<>();
            List<Integer> usedCols = new ArrayList<>();
            List<Integer> sortedColKeys = new ArrayList<>(cells.keySet());
            sortedColKeys.sort(Integer::compareTo);
            for (String colName : ALL_COLUMNS) {
                List<String> valid = aliases.get(colName);
                for (int ck : sortedColKeys) {
                    if (usedCols.contains(ck)) {
                        continue;
                    }
                    if (valid.contains(fold(cells.get(ck)))) {
                        cols.put(colName, ck);
                        usedCols.add(ck);
                        break;
                    }
                }
            }
            List<String> missing = new ArrayList<>();
            for (String req : REQUIRED_COLUMNS) {
                if (!cols.containsKey(req)) {
                    missing.add(req);
                }
            }
            int hits = REQUIRED_COLUMNS.size() - missing.size();
            if (hits == 0) {
                continue;
            }
            if (best == null || hits > best.requiredHits()
                    || (hits == best.requiredHits() && cols.size() > best.cols().size())) {
                best = new HeaderMatch(e.getKey(), cols, missing, hits);
            }
        }
        return best;
    }

    private static SAXParser newSecureSaxParser() throws Exception {
        SAXParserFactory spf = SAXParserFactory.newInstance();
        spf.setNamespaceAware(true);
        spf.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        spf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        spf.setFeature("http://xml.org/sax/features/external-general-entities", false);
        spf.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        spf.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
        SAXParser parser = spf.newSAXParser();
        XmlEntityLimits.lift(parser);
        return parser;
    }

    /**
     * Mira, antes de leer nada, lo que el zip dice que ocupa descomprimido: un solo texto de 60 MB agotaria la memoria
     * de la orden antes de que el contador de bytes leidos lo parase.
     */
    private static void rejectIfDeclaredSizeTooBig(ZipFile zip, String fileName) throws InvalidXlsxException {
        long declared = 0;
        var entries = zip.entries();
        while (entries.hasMoreElements()) {
            long size = entries.nextElement().getSize();
            if (size > 0) {
                declared += size;
            }
            if (declared > MAX_UNCOMPRESSED_BYTES) {
                throw tooBig(fileName);
            }
        }
    }

    private static InvalidXlsxException tooBig(String fileName) {
        return new InvalidXlsxException(fileName + ": el .xlsx descomprimido supera el límite de 50 MB.");
    }

    private static InputStream openBounded(ZipFile zip, ZipEntry entry, long[] totalRead, String fileName)
            throws IOException {
        InputStream raw = zip.getInputStream(entry);
        return new FilterInputStream(raw) {
            @Override
            public int read() throws IOException {
                int b = super.read();
                if (b >= 0) {
                    advance(1);
                }
                return b;
            }

            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                int n = super.read(b, off, len);
                if (n > 0) {
                    advance(n);
                }
                return n;
            }

            private void advance(int n) throws InvalidXlsxException {
                totalRead[0] += n;
                if (totalRead[0] > MAX_UNCOMPRESSED_BYTES) {
                    throw tooBig(fileName);
                }
            }
        };
    }

    private static List<SheetMeta> parseWorkbook(ZipFile zip, ZipEntry entry, long[] totalRead, String fileName)
            throws Exception {
        List<SheetMeta> sheets = new ArrayList<>();
        try (InputStream in = openBounded(zip, entry, totalRead, fileName)) {
            SAXParser parser = newSecureSaxParser();
            parser.parse(in, new DefaultHandler() {
                @Override
                public void startElement(String uri, String localName, String qName, Attributes attrs) {
                    String name = localName.isEmpty() ? qName : localName;
                    if ("sheet".equals(name)) {
                        String sName = attrs.getValue("name");
                        String rId = "";
                        for (int i = 0; i < attrs.getLength(); i++) {
                            if ("id".equals(attrs.getLocalName(i)) || attrs.getQName(i).endsWith(":id")) {
                                rId = attrs.getValue(i);
                                break;
                            }
                        }
                        sheets.add(new SheetMeta(sName == null ? "" : sName, rId == null ? "" : rId, sheets.size() + 1));
                    }
                }
            });
        }
        return sheets;
    }

    private static void parseWorkbookRels(
            ZipFile zip, ZipEntry entry, Map<String, String> rels, String[] sharedPath, long[] totalRead, String fileName)
            throws Exception {
        try (InputStream in = openBounded(zip, entry, totalRead, fileName)) {
            SAXParser parser = newSecureSaxParser();
            parser.parse(in, new DefaultHandler() {
                @Override
                public void startElement(String uri, String localName, String qName, Attributes attrs) {
                    String name = localName.isEmpty() ? qName : localName;
                    if ("Relationship".equals(name)) {
                        String id = attrs.getValue("Id");
                        String target = attrs.getValue("Target");
                        String type = attrs.getValue("Type");
                        if (id != null && target != null) {
                            String norm = normalizeTarget(target);
                            rels.put(id, norm);
                            if (type != null && type.endsWith("/sharedStrings")) {
                                sharedPath[0] = norm;
                            }
                        }
                    }
                }
            });
        }
    }

    private static String normalizeTarget(String target) {
        String raw = target.startsWith("/") ? target.substring(1) : "xl/" + target;
        List<String> parts = new ArrayList<>();
        for (String seg : raw.split("/")) {
            if ("..".equals(seg)) {
                if (!parts.isEmpty()) {
                    parts.remove(parts.size() - 1);
                }
            } else if (!seg.isEmpty() && !".".equals(seg)) {
                parts.add(seg);
            }
        }
        return String.join("/", parts);
    }

    private static void parseSharedStrings(
            ZipFile zip, ZipEntry entry, List<String> out, long[] totalRead, String fileName) throws Exception {
        try (InputStream in = openBounded(zip, entry, totalRead, fileName)) {
            SAXParser parser = newSecureSaxParser();
            parser.parse(in, new DefaultHandler() {
                final StringBuilder cur = new StringBuilder();
                boolean inSi = false;
                boolean inPhonetic = false;
                boolean inT = false;

                @Override
                public void startElement(String uri, String localName, String qName, Attributes attrs) {
                    String name = localName.isEmpty() ? qName : localName;
                    if ("si".equals(name)) {
                        inSi = true;
                        cur.setLength(0);
                    } else if (inSi && "rPh".equals(name)) {
                        inPhonetic = true;
                    } else if (inSi && !inPhonetic && "t".equals(name)) {
                        inT = true;
                    }
                }

                @Override
                public void characters(char[] ch, int start, int length) {
                    if (inSi && !inPhonetic && inT) {
                        cur.append(ch, start, length);
                    }
                }

                @Override
                public void endElement(String uri, String localName, String qName) {
                    String name = localName.isEmpty() ? qName : localName;
                    if ("t".equals(name)) {
                        inT = false;
                    } else if ("rPh".equals(name)) {
                        inPhonetic = false;
                    } else if ("si".equals(name)) {
                        out.add(cur.toString());
                        inSi = false;
                    }
                }
            });
        }
    }

    private static Map<Integer, Map<Integer, String>> parseSheet(
            ZipFile zip, String entryName, List<String> sharedStrings, long[] totalRead, String fileName) throws Exception {
        ZipEntry entry = zip.getEntry(entryName);
        if (entry == null) {
            return Map.of();
        }
        Map<Integer, Map<Integer, String>> rows = new LinkedHashMap<>();
        try (InputStream in = openBounded(zip, entry, totalRead, fileName)) {
            SAXParser parser = newSecureSaxParser();
            parser.parse(in, new DefaultHandler() {
                int lastRow = 0;
                int curRow = 0;
                Map<Integer, String> curCells;
                int curCol = 0;
                String cellType = "";
                boolean inCell = false;
                boolean inV = false;
                boolean inIs = false;
                boolean inPhonetic = false;
                boolean inT = false;
                final StringBuilder valBuf = new StringBuilder();

                @Override
                public void startElement(String uri, String localName, String qName, Attributes attrs)
                        throws SAXException {
                    String name = localName.isEmpty() ? qName : localName;
                    if ("row".equals(name)) {
                        String rAttr = attrs.getValue("r");
                        int rNum = lastRow + 1;
                        if (rAttr != null && !rAttr.isBlank()) {
                            try {
                                int parsed = Integer.parseInt(rAttr.trim());
                                if (parsed >= 1) {
                                    rNum = parsed;
                                }
                            } catch (NumberFormatException ignored) {
                            }
                        }
                        lastRow = rNum;
                        curRow = rNum;
                        curCells = new LinkedHashMap<>();
                        curCol = 0;
                    } else if ("c".equals(name) && curCells != null) {
                        inCell = true;
                        curCol++;
                        String ref = attrs.getValue("r");
                        if (ref != null && !ref.isEmpty()) {
                            int parsedCol = colIndexFromRef(ref);
                            if (parsedCol > 0) {
                                curCol = parsedCol;
                            }
                        }
                        String tAttr = attrs.getValue("t");
                        cellType = tAttr == null ? "" : tAttr;
                        valBuf.setLength(0);
                    } else if (inCell && "v".equals(name)) {
                        inV = true;
                        valBuf.setLength(0);
                    } else if (inCell && "inlineStr".equals(cellType) && "is".equals(name)) {
                        inIs = true;
                        valBuf.setLength(0);
                    } else if (inIs && "rPh".equals(name)) {
                        inPhonetic = true;
                    } else if (inIs && !inPhonetic && "t".equals(name)) {
                        inT = true;
                    }
                }

                @Override
                public void characters(char[] ch, int start, int length) {
                    if (inV || (inIs && !inPhonetic && inT)) {
                        valBuf.append(ch, start, length);
                    }
                }

                @Override
                public void endElement(String uri, String localName, String qName) throws SAXException {
                    String name = localName.isEmpty() ? qName : localName;
                    if ("v".equals(name)) {
                        inV = false;
                        if (inCell && !"inlineStr".equals(cellType)) {
                            String raw = valBuf.toString();
                            String text;
                            if ("s".equals(cellType)) {
                                int idx = Integer.parseInt(raw.trim());
                                if (idx < 0 || idx >= sharedStrings.size()) {
                                    throw new SAXException("Cadena compartida inválida: " + idx);
                                }
                                text = sharedStrings.get(idx);
                            } else if (cellType.isEmpty() || "n".equals(cellType)) {
                                text = formatNumeric(raw);
                            } else {
                                text = raw;
                            }
                            curCells.put(curCol, text);
                        }
                    } else if ("t".equals(name)) {
                        inT = false;
                    } else if ("rPh".equals(name)) {
                        inPhonetic = false;
                    } else if ("is".equals(name)) {
                        if (inCell && "inlineStr".equals(cellType)) {
                            curCells.put(curCol, valBuf.toString());
                        }
                        inIs = false;
                    } else if ("c".equals(name)) {
                        inCell = false;
                    } else if ("row".equals(name) && curCells != null) {
                        // Una fila vacia o de solo espacios (las que deja Excel con formato) ni se guarda ni cuenta para el tope
                        if (curCells.values().stream().anyMatch(text -> !text.isBlank())) {
                            rows.put(curRow, curCells);
                            if (rows.size() > MAX_INCIDENTS + 1) {
                                throw new SAXException(new InvalidXlsxException(
                                        fileName + ": la hoja supera el límite de " + MAX_INCIDENTS_TEXT + " incidencias."));
                            }
                        }
                        curCells = null;
                    }
                }
            });
        } catch (SAXException e) {
            if (e.getCause() instanceof InvalidXlsxException limit) {
                throw limit;
            }
            throw e;
        }
        return rows;
    }

    private static String formatNumeric(String raw) {
        try {
            double x = Double.parseDouble(raw.trim());
            if (x == Math.floor(x) && Math.abs(x) < 1e15) {
                return Long.toString((long) x);
            }
        } catch (NumberFormatException ignored) {
        }
        return raw;
    }

    private static int colIndexFromRef(String ref) {
        Matcher m = CELL_COL_REF.matcher(ref);
        if (!m.find()) {
            return 0;
        }
        String letters = m.group(1).toUpperCase(Locale.ROOT);
        int pos = 0;
        for (int i = 0; i < letters.length(); i++) {
            pos = pos * 26 + (letters.charAt(i) - 'A' + 1);
        }
        return pos;
    }

    private static String fold(String raw) {
        if (raw == null) {
            return "";
        }
        String norm = Normalizer.normalize(raw, Normalizer.Form.NFD)
                .replaceAll("\\p{InCombiningDiacriticalMarks}+", "");
        return norm.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
    }
}
