package com.codecontext.parser;

import com.codecontext.model.ChunkType;
import com.codecontext.model.CodeChunk;
import com.codecontext.model.CodeRelation;
import com.codecontext.model.RelationType;
import com.codecontext.scanner.ScannedFile;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Structural indentation-aware parser for Python source files.
 */
public class PythonCodeParser implements CodeParser {

    private static final Pattern CLASS_PATTERN = Pattern.compile("^(\\s*)class\\s+([A-Za-z_][A-Za-z0-9_]*)(?:\\(([^)]*)\\))?\\s*:");
    private static final Pattern DEF_PATTERN = Pattern.compile("^(\\s*)(?:async\\s+)?def\\s+([A-Za-z_][A-Za-z0-9_]*)\\s*\\(([^)]*)\\)(?:\\s*->\\s*([^:]+))?\\s*:");
    private static final Pattern IMPORT_PATTERN = Pattern.compile("^(?:from\\s+([A-Za-z0-9_.]+)\\s+import\\s+(.+)|import\\s+(.+))$");

    @Override
    public Set<String> supportedLanguages() {
        return Set.of("python");
    }

    @Override
    public ParseResult parse(String repoId, ScannedFile file) {
        List<String> lines = ChunkSupport.splitLines(file.content());
        List<String> imports = new ArrayList<>();
        for (String line : lines) {
            Matcher imp = IMPORT_PATTERN.matcher(line.trim());
            if (imp.matches()) {
                imports.add(line.trim());
            }
        }

        List<CodeChunk> chunks = new ArrayList<>();
        List<CodeRelation> relations = new ArrayList<>();

        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            Matcher classMatcher = CLASS_PATTERN.matcher(line);
            if (classMatcher.matches()) {
                int indent = classMatcher.group(1).length();
                String name = classMatcher.group(2);
                String bases = classMatcher.group(3) != null ? classMatcher.group(3).trim() : "";
                int startLine = findDecoratorStart(lines, i) + 1;
                int endLine = findIndentationBlockEnd(lines, i, indent);
                String slice = ChunkSupport.sliceLines(lines, startLine, endLine);
                List<String> decorators = collectDecorators(lines, startLine - 1, i);
                String docstring = extractPythonDocstring(lines, i + 1, endLine);

                Map<String, String> meta = new LinkedHashMap<>();
                meta.put("lineCount", String.valueOf(endLine - startLine + 1));
                if (!bases.isEmpty()) {
                    meta.put("bases", bases);
                }

                String chunkId = ChunkSupport.chunkId(repoId, file.relativePath(), ChunkType.CLASS, name, startLine);
                chunks.add(new CodeChunk(
                        chunkId, repoId, file.relativePath(), "python", ChunkType.CLASS,
                        name, name, "", startLine, endLine,
                        line.trim(), docstring, decorators, List.of(), imports,
                        slice, ChunkSupport.contentHash(slice), meta, null
                ));

                if (!bases.isEmpty()) {
                    for (String base : bases.split(",")) {
                        String b = base.trim();
                        if (!b.isEmpty()) {
                            relations.add(ChunkSupport.makeRelation(
                                    repoId, chunkId, name, file.relativePath(),
                                    RelationType.EXTENDS, b, i + 1
                            ));
                        }
                    }
                }
                continue;
            }

            Matcher defMatcher = DEF_PATTERN.matcher(line);
            if (defMatcher.matches()) {
                int indent = defMatcher.group(1).length();
                String name = defMatcher.group(2);
                String parentClass = findEnclosingClass(chunks, i + 1, indent);
                ChunkType chunkType = parentClass.isEmpty() ? ChunkType.FUNCTION : ChunkType.METHOD;
                String qualified = parentClass.isEmpty() ? name : parentClass + "#" + name;
                int startLine = findDecoratorStart(lines, i) + 1;
                int endLine = findIndentationBlockEnd(lines, i, indent);
                String slice = ChunkSupport.sliceLines(lines, startLine, endLine);
                List<String> decorators = collectDecorators(lines, startLine - 1, i);
                String docstring = extractPythonDocstring(lines, i + 1, endLine);

                Map<String, String> meta = new LinkedHashMap<>();
                meta.put("lineCount", String.valueOf(endLine - startLine + 1));
                if (defMatcher.group(4) != null) {
                    meta.put("returnType", defMatcher.group(4).trim());
                }

                String chunkId = ChunkSupport.chunkId(repoId, file.relativePath(), chunkType, qualified, startLine);
                chunks.add(new CodeChunk(
                        chunkId, repoId, file.relativePath(), "python", chunkType,
                        name, qualified, parentClass, startLine, endLine,
                        line.trim(), docstring, decorators, List.of(), imports,
                        slice, ChunkSupport.contentHash(slice), meta, null
                ));

                for (String callTarget : ChunkSupport.extractCallTargets(slice, name)) {
                    relations.add(ChunkSupport.makeRelation(
                            repoId, chunkId, qualified, file.relativePath(),
                            RelationType.CALLS, callTarget, startLine
                    ));
                }
            }
        }

        if (chunks.isEmpty()) {
            return ChunkSupport.fallbackWindowChunks(repoId, file.relativePath(), "python", file.content(), null);
        }
        return new ParseResult(chunks, relations, false, null);
    }

    private static int findDecoratorStart(List<String> lines, int defLineIdx) {
        int start = defLineIdx;
        while (start > 0 && lines.get(start - 1).trim().startsWith("@")) {
            start--;
        }
        return start;
    }

    private static List<String> collectDecorators(List<String> lines, int startIdx, int defLineIdx) {
        List<String> out = new ArrayList<>();
        for (int i = startIdx; i < defLineIdx; i++) {
            String t = lines.get(i).trim();
            if (t.startsWith("@")) {
                out.add(t);
            }
        }
        return out;
    }

    private static int findIndentationBlockEnd(List<String> lines, int headerIdx, int headerIndent) {
        int lastNonEmpty = headerIdx + 1;
        for (int i = headerIdx + 1; i < lines.size(); i++) {
            String raw = lines.get(i);
            String trimmed = raw.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            int indent = raw.indexOf(trimmed.charAt(0));
            if (indent <= headerIndent) {
                return lastNonEmpty;
            }
            lastNonEmpty = i + 1;
        }
        return lastNonEmpty;
    }

    private static String findEnclosingClass(List<CodeChunk> chunks, int line1Based, int defIndent) {
        if (defIndent == 0) {
            return "";
        }
        for (int i = chunks.size() - 1; i >= 0; i--) {
            CodeChunk c = chunks.get(i);
            if (c.chunkType() == ChunkType.CLASS && line1Based >= c.startLine() && line1Based <= c.endLine()) {
                return c.symbolName();
            }
        }
        return "";
    }

    private static String extractPythonDocstring(List<String> lines, int bodyStartIdx, int endLine1Based) {
        for (int i = bodyStartIdx; i < Math.min(lines.size(), endLine1Based); i++) {
            String trimmed = lines.get(i).trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            if (trimmed.startsWith("\"\"\"") || trimmed.startsWith("'''")) {
                String quote = trimmed.substring(0, 3);
                if (trimmed.length() > 6 && trimmed.endsWith(quote)) {
                    return trimmed.substring(3, trimmed.length() - 3).trim();
                }
                StringBuilder sb = new StringBuilder(trimmed.substring(3));
                for (int j = i + 1; j < Math.min(lines.size(), endLine1Based); j++) {
                    String next = lines.get(j).trim();
                    if (next.endsWith(quote)) {
                        sb.append(' ').append(next, 0, next.length() - 3);
                        return sb.toString().trim();
                    }
                    sb.append(' ').append(next);
                }
            }
            break;
        }
        return "";
    }
}
