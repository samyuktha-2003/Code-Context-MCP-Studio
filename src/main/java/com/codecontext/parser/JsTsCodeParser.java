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
 * Brace- and JSDoc-aware structural parser for JavaScript and TypeScript files.
 */
public class JsTsCodeParser implements CodeParser {

    private static final Pattern IMPORT_PATTERN = Pattern.compile("^import\\s+.+?from\\s+['\"]([^'\"]+)['\"];?");
    private static final Pattern CLASS_OR_IFACE = Pattern.compile(
            "^\\s*(?:export\\s+(?:default\\s+)?)?(?:abstract\\s+)?(class|interface|enum)\\s+([A-Za-z_$][A-Za-z0-9_$]*)(?:<[^>]*>)?(?:\\s+extends\\s+([A-Za-z0-9_$.]+))?(?:\\s+implements\\s+([A-Za-z0-9_$,\\s.]+))?.*\\{?\\s*$");
    private static final Pattern FUNC_DECL = Pattern.compile(
            "^\\s*(?:export\\s+(?:default\\s+)?)?(?:async\\s+)?function\\s+([A-Za-z_$][A-Za-z0-9_$]*)\\s*(?:<[^>]*>)?\\s*\\(([^)]*)\\).*\\{\\s*$");
    private static final Pattern ARROW_DECL = Pattern.compile(
            "^\\s*(?:export\\s+)?(?:const|let|var)\\s+([A-Za-z_$][A-Za-z0-9_$]*)\\s*(?::[^=]+)?=\\s*(?:async\\s+)?\\([^)]*\\)(?:\\s*:[^=]+)?\\s*=>\\s*\\{\\s*$");

    @Override
    public Set<String> supportedLanguages() {
        return Set.of("javascript", "typescript");
    }

    @Override
    public ParseResult parse(String repoId, ScannedFile file) {
        List<String> lines = ChunkSupport.splitLines(file.content());
        List<String> imports = new ArrayList<>();
        for (String line : lines) {
            Matcher imp = IMPORT_PATTERN.matcher(line.trim());
            if (imp.find()) {
                imports.add(imp.group(1));
            }
        }

        List<CodeChunk> chunks = new ArrayList<>();
        List<CodeRelation> relations = new ArrayList<>();

        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            int lineNum = i + 1;

            Matcher typeMatcher = CLASS_OR_IFACE.matcher(line);
            if (typeMatcher.matches() && lineContainsBraceSoon(lines, i)) {
                String kw = typeMatcher.group(1);
                String name = typeMatcher.group(2);
                ChunkType chunkType = switch (kw) {
                    case "interface" -> ChunkType.INTERFACE;
                    case "enum" -> ChunkType.ENUM;
                    default -> ChunkType.CLASS;
                };
                int endLine = ChunkSupport.findClosingBraceLine(lines, lineNum);
                String doc = extractLeadingJsDoc(lines, i);
                String slice = ChunkSupport.sliceLines(lines, lineNum, endLine);

                Map<String, String> meta = new LinkedHashMap<>();
                meta.put("lineCount", String.valueOf(endLine - lineNum + 1));

                String chunkId = ChunkSupport.chunkId(repoId, file.relativePath(), chunkType, name, lineNum);
                chunks.add(new CodeChunk(
                        chunkId, repoId, file.relativePath(), file.language(), chunkType,
                        name, name, "", lineNum, endLine, line.trim(), doc,
                        List.of(), line.contains("export") ? List.of("export") : List.of(),
                        imports, slice, ChunkSupport.contentHash(slice), meta, null
                ));

                if (typeMatcher.group(3) != null) {
                    relations.add(ChunkSupport.makeRelation(
                            repoId, chunkId, name, file.relativePath(),
                            RelationType.EXTENDS, typeMatcher.group(3).trim(), lineNum
                    ));
                }
                if (typeMatcher.group(4) != null) {
                    for (String impl : typeMatcher.group(4).split(",")) {
                        String trimmed = impl.trim();
                        if (!trimmed.isEmpty()) {
                            relations.add(ChunkSupport.makeRelation(
                                    repoId, chunkId, name, file.relativePath(),
                                    RelationType.IMPLEMENTS, trimmed, lineNum
                            ));
                        }
                    }
                }
                for (String imp : imports) {
                    relations.add(ChunkSupport.makeRelation(
                            repoId, chunkId, name, file.relativePath(),
                            RelationType.IMPORTS, imp, 1
                    ));
                }
                continue;
            }

            String fnName = null;
            Matcher fnMatcher = FUNC_DECL.matcher(line);
            if (fnMatcher.matches()) {
                fnName = fnMatcher.group(1);
            } else {
                Matcher arrowMatcher = ARROW_DECL.matcher(line);
                if (arrowMatcher.matches()) {
                    fnName = arrowMatcher.group(1);
                }
            }

            if (fnName != null) {
                int endLine = ChunkSupport.findClosingBraceLine(lines, lineNum);
                String doc = extractLeadingJsDoc(lines, i);
                String slice = ChunkSupport.sliceLines(lines, lineNum, endLine);
                Map<String, String> meta = new LinkedHashMap<>();
                meta.put("lineCount", String.valueOf(endLine - lineNum + 1));

                String chunkId = ChunkSupport.chunkId(repoId, file.relativePath(), ChunkType.FUNCTION, fnName, lineNum);
                chunks.add(new CodeChunk(
                        chunkId, repoId, file.relativePath(), file.language(), ChunkType.FUNCTION,
                        fnName, fnName, "", lineNum, endLine, line.trim(), doc,
                        List.of(), line.contains("export") ? List.of("export") : List.of(),
                        imports, slice, ChunkSupport.contentHash(slice), meta, null
                ));

                for (String call : ChunkSupport.extractCallTargets(slice, fnName)) {
                    relations.add(ChunkSupport.makeRelation(
                            repoId, chunkId, fnName, file.relativePath(),
                            RelationType.CALLS, call, lineNum
                    ));
                }
            }
        }

        if (chunks.isEmpty()) {
            return ChunkSupport.fallbackWindowChunks(repoId, file.relativePath(), file.language(), file.content(), null);
        }
        return new ParseResult(chunks, relations, false, null);
    }

    private static boolean lineContainsBraceSoon(List<String> lines, int idx) {
        for (int i = idx; i < Math.min(lines.size(), idx + 3); i++) {
            if (lines.get(i).contains("{")) {
                return true;
            }
        }
        return false;
    }

    private static String extractLeadingJsDoc(List<String> lines, int declIdx) {
        if (declIdx <= 0) {
            return "";
        }
        int end = declIdx - 1;
        while (end >= 0 && lines.get(end).trim().isEmpty()) {
            end--;
        }
        if (end < 0 || !lines.get(end).trim().endsWith("*/")) {
            return "";
        }
        List<String> collected = new ArrayList<>();
        for (int i = end; i >= Math.max(0, end - 25); i--) {
            String t = lines.get(i).trim();
            collected.add(0, t.replaceAll("^/\\*\\*?\\s?", "")
                    .replaceAll("\\*/$", "")
                    .replaceAll("^\\*\\s?", "").trim());
            if (t.startsWith("/*")) {
                return String.join(" ", collected).trim();
            }
        }
        return "";
    }
}
