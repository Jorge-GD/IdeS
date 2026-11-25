package ide;

import java.nio.charset.StandardCharsets;
import java.util.List;

public final class HandoffValidator {

    public record ValidationResult(boolean valid, String content, String error) {}

    public ValidationResult validate(String agentOutput, int maxBytes) {
        if (agentOutput == null || agentOutput.isBlank()) {
            return new ValidationResult(false, null, "La salida del agente está vacía.");
        }

        String normalizedOut = agentOutput.replace("\r\n", "\n");
        String extracted = extractBetweenMarkers(normalizedOut);
        if (extracted == null) {
            return new ValidationResult(false, null,
                    "Faltan las marcas " + HandoffTemplate.BEGIN_MARKER + " y/o " + HandoffTemplate.END_MARKER + ".");
        }
        return validateContent(extracted, maxBytes);
    }

    public ValidationResult validateContent(String rawContent, int maxBytes) {
        if (rawContent == null || rawContent.isBlank()) {
            return new ValidationResult(false, null, "El contenido entre marcas está vacío.");
        }
        String content = rawContent.replace("\r\n", "\n").trim() + "\n";
        if (content.isBlank()) {
            return new ValidationResult(false, null, "El contenido entre marcas está vacío.");
        }

        int byteCount = content.getBytes(StandardCharsets.UTF_8).length;
        if (byteCount > maxBytes) {
            return new ValidationResult(false, null,
                    "Tamaño excesivo (" + byteCount + " bytes > máximo " + maxBytes + " bytes).");
        }

        String[] lines = content.split("\n", -1);
        List<String> sections = HandoffTemplate.SECTIONS;
        int[] lineIndices = new int[sections.size()];
        for (int i = 0; i < lineIndices.length; i++) {
            lineIndices[i] = -1;
        }

        for (int lineIdx = 0; lineIdx < lines.length; lineIdx++) {
            String trimmedLine = lines[lineIdx].stripTrailing();
            for (int secIdx = 0; secIdx < sections.size(); secIdx++) {
                if (trimmedLine.equals(sections.get(secIdx))) {
                    if (lineIndices[secIdx] >= 0) {
                        return new ValidationResult(false, null,
                                "Sección duplicada: " + sections.get(secIdx));
                    }
                    lineIndices[secIdx] = lineIdx;
                }
            }
        }

        int previousLine = -1;
        for (int secIdx = 0; secIdx < sections.size(); secIdx++) {
            if (lineIndices[secIdx] < 0) {
                return new ValidationResult(false, null,
                        "Falta la sección obligatoria: " + sections.get(secIdx));
            }
            if (lineIndices[secIdx] <= previousLine) {
                return new ValidationResult(false, null,
                        "Sección fuera de orden: " + sections.get(secIdx));
            }
            previousLine = lineIndices[secIdx];
        }

        return new ValidationResult(true, content, null);
    }

    private static String extractBetweenMarkers(String text) {
        String[] lines = text.split("\n", -1);
        int startLine = -1;
        int endLine = -1;
        for (int i = 0; i < lines.length; i++) {
            String t = lines[i].trim();
            if (startLine < 0 && t.equals(HandoffTemplate.BEGIN_MARKER)) {
                startLine = i;
            } else if (startLine >= 0 && t.equals(HandoffTemplate.END_MARKER)) {
                endLine = i;
                break;
            }
        }
        if (startLine >= 0 && endLine > startLine) {
            StringBuilder sb = new StringBuilder();
            for (int i = startLine + 1; i < endLine; i++) {
                sb.append(lines[i]).append('\n');
            }
            return sb.toString();
        }

        int startIdx = text.indexOf(HandoffTemplate.BEGIN_MARKER);
        int endIdx = text.lastIndexOf(HandoffTemplate.END_MARKER);
        if (startIdx >= 0 && endIdx > startIdx) {
            return text.substring(startIdx + HandoffTemplate.BEGIN_MARKER.length(), endIdx);
        }
        return null;
    }
}
