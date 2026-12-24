package com.securedev.backend.toolchain;

import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A deliberately small line-based reader, not a full TOML parser: anything it does not fully understand
 * inside [tools] is rejected, never guessed.
 */
@Component
public class MiseToolsFileReaderImpl implements MiseToolsFileReader {

    private static final String TOOL_VERSIONS_FILE_NAME = ".tool-versions";
    private static final Pattern TABLE_HEADER_PATTERN = Pattern.compile("^\\[\\[?\\s*([^\\]]*?)\\s*]]?$");
    private static final Pattern KEY_VALUE_PATTERN =
            Pattern.compile("^(\"[^\"]*\"|'[^']*'|[A-Za-z0-9_:@/.+-]+)\\s*=\\s*(.+)$");
    private static final Pattern QUOTED_STRING_PATTERN = Pattern.compile("^\"([^\"\\\\]*)\"$|^'([^']*)'$");
    private static final Pattern ARRAY_PATTERN = Pattern.compile("^\\[\\s*(\"[^\"\\\\]*\"|'[^']*')\\s*(,.*)?]$");
    private static final Pattern VERSION_ONLY_INLINE_TABLE_PATTERN =
            Pattern.compile("^\\{\\s*version\\s*=\\s*(\"[^\"\\\\]*\"|'[^']*')\\s*,?\\s*}$");
    private static final Pattern UNSAFE_CHARACTER_PATTERN = Pattern.compile("[^A-Za-z0-9._:@/+-]");
    private static final int MAX_REJECTED_NAME_LENGTH = 40;
    private static final int MAX_REJECTED_ENTRIES = 20;
    static final String UNREADABLE_ENTRY = "unreadable-entry";

    @Override
    public MiseToolsFile readMiseToolsFile(String fileName, String fileContent) {
        if (!SUPPORTED_FILE_NAMES.contains(fileName)) {
            throw new MiseToolsFileRejectedException("Unsupported tool file");
        }
        String content = fileContent == null ? "" : fileContent;
        if (content.getBytes(StandardCharsets.UTF_8).length > MAX_FILE_BYTES) {
            throw new MiseToolsFileRejectedException("Tool file is larger than 64 KB");
        }
        ToolEntries toolEntries = new ToolEntries();
        if (TOOL_VERSIONS_FILE_NAME.equals(fileName)) {
            readToolVersionsLines(content, toolEntries);
        } else {
            readMiseTomlToolsTable(content, toolEntries);
        }
        return new MiseToolsFile(toolEntries.requestedVersions, toolEntries.rejectedEntries);
    }

    /** ".tool-versions": "node 22.11.0 20" → node = first version (the rest are fallbacks). */
    private static void readToolVersionsLines(String content, ToolEntries toolEntries) {
        for (String line : content.split("\\R")) {
            String withoutComment = stripComment(line).trim();
            if (withoutComment.isEmpty()) {
                continue;
            }
            String[] parts = withoutComment.split("\\s+");
            toolEntries.add(parts[0], parts.length > 1 ? parts[1] : null);
        }
    }

    /** mise.toml: only lines inside [tools]; every other table ([env], [tasks], [hooks], [settings], ...) is skipped. */
    private static void readMiseTomlToolsTable(String content, ToolEntries toolEntries) {
        boolean insideToolsTable = false;
        String[] lines = content.split("\\R");
        for (int lineIndex = 0; lineIndex < lines.length; lineIndex++) {
            String line = stripComment(lines[lineIndex]).trim();
            if (line.isEmpty()) {
                continue;
            }
            Matcher tableHeader = TABLE_HEADER_PATTERN.matcher(line);
            if (tableHeader.matches() && !line.contains("=")) {
                insideToolsTable = !line.startsWith("[[") && "tools".equals(tableHeader.group(1));
                continue;
            }
            if (!insideToolsTable) {
                continue;
            }
            Matcher keyValue = KEY_VALUE_PATTERN.matcher(line);
            if (!keyValue.matches()) {
                toolEntries.reject(UNREADABLE_ENTRY); // never the line itself: it is file content
                continue;
            }
            String toolName = unquote(keyValue.group(1));
            String value = keyValue.group(2).trim();
            if (startsMultiLineValue(value)) {
                toolEntries.reject(toolName);
                lineIndex = skipMultiLineValue(lines, lineIndex);
                continue;
            }
            toolEntries.add(toolName, versionOf(value));
        }
    }

    /** "22" | ["22", "20"] (first wins) | { version = "22" } (no other options: they include hooks). Else null. */
    private static String versionOf(String value) {
        Matcher quotedString = QUOTED_STRING_PATTERN.matcher(value);
        if (quotedString.matches()) {
            return quotedString.group(1) != null ? quotedString.group(1) : quotedString.group(2);
        }
        Matcher array = ARRAY_PATTERN.matcher(value);
        if (array.matches()) {
            return unquote(array.group(1));
        }
        Matcher inlineTable = VERSION_ONLY_INLINE_TABLE_PATTERN.matcher(value);
        if (inlineTable.matches()) {
            return unquote(inlineTable.group(1));
        }
        return null;
    }

    private static boolean startsMultiLineValue(String value) {
        return value.startsWith("\"\"\"") || value.startsWith("'''")
                || (value.startsWith("[") && !value.endsWith("]"))
                || (value.startsWith("{") && !value.endsWith("}"));
    }

    /** Skips to the line that closes the value (or the end); its content is never read as tools. */
    private static int skipMultiLineValue(String[] lines, int startLineIndex) {
        for (int lineIndex = startLineIndex + 1; lineIndex < lines.length; lineIndex++) {
            String line = stripComment(lines[lineIndex]).trim();
            if (line.endsWith("]") || line.endsWith("}") || line.endsWith("\"\"\"") || line.endsWith("'''")) {
                return lineIndex;
            }
        }
        return lines.length;
    }

    /** Removes "# ..." unless the # is inside quotes. */
    private static String stripComment(String line) {
        char openQuote = 0;
        for (int characterIndex = 0; characterIndex < line.length(); characterIndex++) {
            char character = line.charAt(characterIndex);
            if (openQuote == 0 && (character == '"' || character == '\'')) {
                openQuote = character;
            } else if (character == openQuote) {
                openQuote = 0;
            } else if (openQuote == 0 && character == '#') {
                return line.substring(0, characterIndex);
            }
        }
        return line;
    }

    private static String unquote(String token) {
        if (token.length() >= 2 && (token.startsWith("\"") && token.endsWith("\"")
                || token.startsWith("'") && token.endsWith("'"))) {
            return token.substring(1, token.length() - 1);
        }
        return token;
    }

    /** Collects accepted tools (first occurrence wins) and safe names of rejected ones. */
    private static final class ToolEntries {

        private final Map<String, String> requestedVersions = new LinkedHashMap<>();
        private final List<String> rejectedEntries = new ArrayList<>();

        void add(String toolName, String rawRequestedVersion) {
            String requestedVersion = ToolchainToolNames.normalizeRequestedVersion(toolName, rawRequestedVersion);
            // Plugin/backend syntax ("asdf:x", "ubi:owner/repo", "npm:pkg", URLs) never matches a plain tool name.
            if (!ToolchainToolNames.isSupportedTool(toolName)
                    || !ToolchainToolNames.isValidRequestedVersion(toolName, requestedVersion)) {
                reject(toolName);
                return;
            }
            requestedVersions.putIfAbsent(toolName, requestedVersion);
        }

        void reject(String entry) {
            if (rejectedEntries.size() >= MAX_REJECTED_ENTRIES) {
                return;
            }
            String safeEntry = UNSAFE_CHARACTER_PATTERN.matcher(entry == null ? "" : entry).replaceAll("");
            rejectedEntries.add(safeEntry.length() > MAX_REJECTED_NAME_LENGTH
                    ? safeEntry.substring(0, MAX_REJECTED_NAME_LENGTH)
                    : safeEntry);
        }
    }
}
