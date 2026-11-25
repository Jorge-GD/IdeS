package ide;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * Gestiona el historial de conversacion por repositorio en chat.md y su archivado.
 */
public final class ChatStore {

    public record Turn(String timestamp, String user, String assistant) {}

    private static final String TURN_PREFIX = "<!-- idefalso:turn ";
    private static final String MARKER_SUFFIX = " -->";
    private static final String REPLY_MARKER = "<!-- idefalso:reply -->";
    private static final String USER_HEADER = "### Usuario";
    private static final String AGENT_HEADER = "### Agente";

    private static final DateTimeFormatter TURN_TS =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault());
    private static final DateTimeFormatter ARCHIVE_TS =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS");

    private final AppConfig config;

    public ChatStore(AppConfig config) {
        this.config = config;
    }

    public List<Turn> readTurns(String repoId) throws IOException {
        Path chatFile = config.chatFile(repoId);
        if (!Files.isRegularFile(chatFile)) {
            return List.of();
        }
        String raw = Files.readString(chatFile, StandardCharsets.UTF_8);
        if (raw.isBlank()) {
            return List.of();
        }
        return parseTurns(raw.replace("\r\n", "\n"));
    }

    public String formatForPrompt(String repoId, int maxTurns) throws IOException {
        return formatForPrompt(repoId, maxTurns, Integer.MAX_VALUE);
    }

    public String formatForPrompt(String repoId, int maxTurns, int maxBytes) throws IOException {
        List<Turn> turns = new ArrayList<>(trimTurns(readTurns(repoId), maxTurns));
        if (turns.isEmpty()) {
            return "";
        }
        String rendered = renderTurns(turns);
        if (maxBytes <= 0 || utf8Length(rendered) <= maxBytes) {
            return rendered;
        }

        // 1. Recortar primero las respuestas mas viejas a su primer y ultimo KB
        for (int i = 0; i < turns.size() && utf8Length(rendered) > maxBytes; i++) {
            Turn t = turns.get(i);
            String compacted = compactReply(t.assistant(), 1024);
            if (!compacted.equals(t.assistant())) {
                turns.set(i, new Turn(t.timestamp(), t.user(), compacted));
                rendered = renderTurns(turns);
            }
        }

        // 2. Si aun supera maxBytes, eliminar turnos mas viejos manteniendo el ultimo
        while (turns.size() > 1 && utf8Length(rendered) > maxBytes) {
            turns.remove(0);
            rendered = renderTurns(turns);
        }

        // 3. Si el unico turno restante aun supera maxBytes, mantener la ultima pregunta intacta
        if (utf8Length(rendered) > maxBytes && turns.size() == 1) {
            Turn last = turns.get(0);
            String prefix = USER_HEADER + "\n" + last.user().stripTrailing() + "\n\n" + AGENT_HEADER + "\n";
            int budget = Math.max(0, maxBytes - utf8Length(prefix));
            String clippedReply = fitReplyToBudget(last.assistant().stripTrailing(), budget);
            turns.set(0, new Turn(last.timestamp(), last.user(), clippedReply));
            rendered = renderTurns(turns);
        }
        return rendered;
    }

    private static String renderTurns(List<Turn> turns) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < turns.size(); i++) {
            if (i > 0) {
                sb.append("\n\n");
            }
            Turn turn = turns.get(i);
            sb.append(USER_HEADER).append('\n').append(turn.user().stripTrailing())
                    .append("\n\n")
                    .append(AGENT_HEADER).append('\n').append(turn.assistant().stripTrailing());
        }
        return sb.toString();
    }

    private static String compactReply(String reply, int keepBytesEachEnd) {
        String clean = reply == null ? "" : reply.stripTrailing();
        String marker = "\n\n[… recortado …]\n\n";
        int markerBytes = utf8Length(marker);
        if (utf8Length(clean) <= keepBytesEachEnd * 2 + markerBytes) {
            return clean;
        }
        return utf8Prefix(clean, keepBytesEachEnd) + marker + utf8Suffix(clean, keepBytesEachEnd);
    }

    private static String fitReplyToBudget(String reply, int budgetBytes) {
        if (budgetBytes <= 0) {
            return "";
        }
        if (utf8Length(reply) <= budgetBytes) {
            return reply;
        }
        String marker = "\n\n[… recortado …]\n\n";
        int markerBytes = utf8Length(marker);
        if (budgetBytes <= markerBytes + 16) {
            return utf8Prefix(reply, budgetBytes);
        }
        int half = (budgetBytes - markerBytes) / 2;
        return utf8Prefix(reply, half) + marker + utf8Suffix(reply, budgetBytes - markerBytes - half);
    }

    private static int utf8Length(String s) {
        return s.getBytes(StandardCharsets.UTF_8).length;
    }

    private static String utf8Prefix(String s, int maxBytes) {
        int bytes = 0;
        int i = 0;
        while (i < s.length()) {
            int cp = s.codePointAt(i);
            int charBytes = cp <= 0x7F ? 1 : cp <= 0x7FF ? 2 : cp <= 0xFFFF ? 3 : 4;
            if (bytes + charBytes > maxBytes) {
                break;
            }
            bytes += charBytes;
            i += Character.charCount(cp);
        }
        return s.substring(0, i);
    }

    private static String utf8Suffix(String s, int maxBytes) {
        int bytes = 0;
        int i = s.length();
        while (i > 0) {
            int cp = s.codePointBefore(i);
            int charBytes = cp <= 0x7F ? 1 : cp <= 0x7FF ? 2 : cp <= 0xFFFF ? 3 : 4;
            if (bytes + charBytes > maxBytes) {
                break;
            }
            bytes += charBytes;
            i -= Character.charCount(cp);
        }
        return s.substring(i);
    }

    public void appendTurn(String repoId, String userText, String assistantText, int maxTurns) throws IOException {
        List<Turn> updated = new ArrayList<>(readTurns(repoId));
        updated.add(new Turn(
                TURN_TS.format(Instant.now()),
                userText == null ? "" : userText.replace("\r\n", "\n").stripTrailing(),
                assistantText == null ? "" : assistantText.replace("\r\n", "\n").stripTrailing()
        ));
        List<Turn> trimmed = trimTurns(updated, maxTurns);
        writeChatAtomically(config.chatFile(repoId), serializeTurns(trimmed));
    }

    public Path archiveAndReset(String repoId) throws IOException {
        Path chatFile = config.chatFile(repoId);
        Path archived = null;
        if (Files.isRegularFile(chatFile)) {
            String current = Files.readString(chatFile, StandardCharsets.UTF_8);
            if (!current.isBlank()) {
                Path historyDir = config.historyDir(repoId);
                Files.createDirectories(historyDir);
                archived = allocateArchiveFile(historyDir);
                Files.writeString(archived, current, StandardCharsets.UTF_8);
            }
        }
        writeChatAtomically(chatFile, "");
        return archived;
    }

    private static List<Turn> trimTurns(List<Turn> turns, int maxTurns) {
        if (maxTurns <= 0 || turns.isEmpty()) {
            return List.of();
        }
        if (turns.size() <= maxTurns) {
            return turns;
        }
        return turns.subList(turns.size() - maxTurns, turns.size());
    }

    private static String serializeTurns(List<Turn> turns) {
        if (turns.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < turns.size(); i++) {
            if (i > 0) {
                sb.append("\n\n");
            }
            Turn t = turns.get(i);
            sb.append(TURN_PREFIX).append(t.timestamp()).append(MARKER_SUFFIX).append('\n')
                    .append(USER_HEADER).append('\n')
                    .append(t.user().stripTrailing()).append("\n\n")
                    .append(REPLY_MARKER).append('\n')
                    .append(AGENT_HEADER).append('\n')
                    .append(t.assistant().stripTrailing()).append('\n');
        }
        return sb.toString();
    }

    private static List<Turn> parseTurns(String content) {
        String[] lines = content.split("\n", -1);
        List<Turn> turns = new ArrayList<>();
        String currentTs = null;
        boolean inReply = false;
        StringBuilder userBuf = null;
        StringBuilder replyBuf = null;

        for (String line : lines) {
            if (line.startsWith(TURN_PREFIX) && line.endsWith(MARKER_SUFFIX)) {
                if (currentTs != null) {
                    turns.add(buildTurn(currentTs, userBuf, replyBuf));
                }
                currentTs = line.substring(TURN_PREFIX.length(), line.length() - MARKER_SUFFIX.length()).trim();
                inReply = false;
                userBuf = new StringBuilder();
                replyBuf = new StringBuilder();
            } else if (currentTs != null && !inReply && line.equals(REPLY_MARKER)) {
                inReply = true;
            } else if (currentTs != null) {
                if (inReply) {
                    appendLine(replyBuf, line);
                } else {
                    appendLine(userBuf, line);
                }
            }
        }
        if (currentTs != null) {
            turns.add(buildTurn(currentTs, userBuf, replyBuf));
        }
        return turns;
    }

    private static void appendLine(StringBuilder buf, String line) {
        if (buf.length() > 0) {
            buf.append('\n');
        }
        buf.append(line);
    }

    private static Turn buildTurn(String ts, StringBuilder userBuf, StringBuilder replyBuf) {
        String user = stripRoleHeader(userBuf.toString(), USER_HEADER).stripTrailing();
        String assistant = stripRoleHeader(replyBuf.toString(), AGENT_HEADER).stripTrailing();
        return new Turn(ts, user, assistant);
    }

    private static String stripRoleHeader(String raw, String header) {
        if (raw.equals(header)) {
            return "";
        }
        String prefix = header + "\n";
        if (raw.startsWith(prefix)) {
            return raw.substring(prefix.length());
        }
        return raw;
    }

    private static void writeChatAtomically(Path chatFile, String content) throws IOException {
        Path parent = chatFile.getParent();
        Files.createDirectories(parent);
        Path tmp = Files.createTempFile(parent, "chat.md." + ProcessHandle.current().pid() + ".", ".tmp");
        try {
            Files.writeString(tmp, content, StandardCharsets.UTF_8);
            try {
                Files.move(tmp, chatFile, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, chatFile, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    private static Path allocateArchiveFile(Path historyDir) {
        String base = "chat-" + ARCHIVE_TS.format(LocalDateTime.now());
        Path candidate = historyDir.resolve(base + ".md");
        int seq = 1;
        while (Files.exists(candidate)) {
            candidate = historyDir.resolve(base + "-" + seq + ".md");
            seq++;
        }
        return candidate;
    }
}
