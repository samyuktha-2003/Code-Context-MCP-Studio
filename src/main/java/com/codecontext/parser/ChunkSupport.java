package com.codecontext.parser;

import com.codecontext.model.ChunkType;
import com.codecontext.model.CodeChunk;
import com.codecontext.model.CodeRelation;
import com.codecontext.model.RelationType;
import com.codecontext.scanner.RepositoryScanner;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Shared helpers for deterministic chunk IDs, line slicing, brace matching, and fallback chunking.
 */
public final class ChunkSupport {

    private static final Pattern CALL_PATTERN = Pattern.compile("\\b([A-Za-z_][A-Za-z0-9_]*(?:\\.[A-Za-z_][A-Za-z0-9_]*)?)\\s*\\(");
    private static final Set<String> CONTROL_KEYWORDS = Set.of(
            "if", "for", "while", "switch", "catch", "return", "throw", "sizeof",
            "typeof", "elif", "except", "with", "print", "super", "this", "new",
            "function", "def", "class", "interface", "import", "from", "await"
    );

    private ChunkSupport() {
    }

    public static String chunkId(String repoId, String filePath, ChunkType type, String qualifiedName, int startLine) {
        String raw = repoId + "|" + filePath + "|" + type.name() + "|" + qualifiedName + "|" + startLine;
        return RepositoryScanner.sha256Hex(raw.getBytes(StandardCharsets.UTF_8)).substring(0, 24);
    }

    public static String relationId(String sourceChunkId, RelationType type, String targetSymbol, int lineNumber) {
        String raw = sourceChunkId + "|" + type.name() + "|" + targetSymbol + "|" + lineNumber;
        return RepositoryScanner.sha256Hex(raw.getBytes(StandardCharsets.UTF_8)).substring(0, 24);
    }

    public static String contentHash(String text) {
        return RepositoryScanner.sha256Hex(text.getBytes(StandardCharsets.UTF_8));
    }

    public static List<String> splitLines(String content) {
        return List.of(content.split("\\R", -1));
    }

    public static String sliceLines(List<String> lines, int startLine1Based, int endLine1Based) {
        int start = Math.max(1, startLine1Based) - 1;
        int end = Math.min(lines.size(), endLine1Based);
        if (start >= end) {
            return "";
        }
        return String.join("\n", lines.subList(start, end));
    }

    /**
     * Finds the 1-based closing brace line starting from a line containing '{'.
     */
    public static int findClosingBraceLine(List<String> lines, int startLine1Based) {
        int depth = 0;
        boolean seenOpen = false;
        boolean inBlockComment = false;

        for (int i = startLine1Based - 1; i < lines.size(); i++) {
            String line = lines.get(i);
            boolean inSingleQuote = false;
            boolean inDoubleQuote = false;

            for (int c = 0; c < line.length(); c++) {
                char ch = line.charAt(c);
                char next = (c + 1 < line.length()) ? line.charAt(c + 1) : '\0';

                if (inBlockComment) {
                    if (ch == '*' && next == '/') {
                        inBlockComment = false;
                        c++;
                    }
                    continue;
                }
                if (!inSingleQuote && !inDoubleQuote) {
                    if (ch == '/' && next == '/') {
                        break;
                    }
                    if (ch == '/' && next == '*') {
                        inBlockComment = true;
                        c++;
                        continue;
                    }
                }
                if (ch == '\'' && !inDoubleQuote && (c == 0 || line.charAt(c - 1) != '\\')) {
                    inSingleQuote = !inSingleQuote;
                    continue;
                }
                if (ch == '"' && !inSingleQuote && (c == 0 || line.charAt(c - 1) != '\\')) {
                    inDoubleQuote = !inDoubleQuote;
                    continue;
                }
                if (!inSingleQuote && !inDoubleQuote) {
                    if (ch == '{') {
                        depth++;
                        seenOpen = true;
                    } else if (ch == '}') {
                        depth--;
                        if (seenOpen && depth <= 0) {
                            return i + 1;
                        }
                    }
                }
            }
        }
        return lines.size();
    }

    public static Set<String> extractCallTargets(String body, String ownSymbol) {
        Set<String> targets = new LinkedHashSet<>();
        Matcher matcher = CALL_PATTERN.matcher(body);
        while (matcher.find()) {
            String candidate = matcher.group(1);
            String base = candidate.contains(".") ? candidate.substring(candidate.lastIndexOf('.') + 1) : candidate;
            if (!CONTROL_KEYWORDS.contains(base) && !base.equals(ownSymbol)) {
                targets.add(candidate);
            }
        }
        return targets;
    }

    public static ParseResult fallbackWindowChunks(String repoId,
                                                   String filePath,
                                                   String language,
                                                   String content,
                                                   String warningMessage) {
        List<String> lines = splitLines(content);
        List<CodeChunk> chunks = new ArrayList<>();
        int windowSize = 80;
        int overlap = 10;
        int step = Math.max(1, windowSize - overlap);

        int part = 1;
        for (int start = 1; start <= lines.size(); start += step) {
            int end = Math.min(lines.size(), start + windowSize - 1);
            String slice = sliceLines(lines, start, end);
            if (!slice.isBlank()) {
                String symbol = filePath + "#part" + part;
                Map<String, String> meta = new LinkedHashMap<>();
                meta.put("fallback", "true");
                meta.put("lineCount", String.valueOf(end - start + 1));

                chunks.add(new CodeChunk(
                        chunkId(repoId, filePath, ChunkType.FILE_FALLBACK, symbol, start),
                        repoId,
                        filePath,
                        language,
                        ChunkType.FILE_FALLBACK,
                        symbol,
                        symbol,
                        filePath,
                        start,
                        end,
                        "lines " + start + "-" + end,
                        "",
                        List.of(),
                        List.of(),
                        List.of(),
                        slice,
                        contentHash(slice),
                        meta,
                        null
                ));
                part++;
            }
            if (end >= lines.size()) {
                break;
            }
        }
        return new ParseResult(chunks, List.of(), true, warningMessage);
    }

    public static CodeRelation makeRelation(String repoId,
                                            String sourceChunkId,
                                            String sourceSymbol,
                                            String sourceFilePath,
                                            RelationType type,
                                            String targetSymbol,
                                            int lineNumber) {
        return new CodeRelation(
                relationId(sourceChunkId, type, targetSymbol, lineNumber),
                repoId,
                sourceChunkId,
                sourceSymbol,
                sourceFilePath,
                type,
                targetSymbol,
                lineNumber
        );
    }
}
