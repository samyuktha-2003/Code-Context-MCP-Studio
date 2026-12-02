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
 * Structural parser for Go source files (structs, interfaces, functions, and receiver methods).
 */
public class GoCodeParser implements CodeParser {

    private static final Pattern TYPE_PATTERN = Pattern.compile("^type\\s+([A-Za-z_][A-Za-z0-9_]*)\\s+(struct|interface)\\s*\\{");
    private static final Pattern FUNC_PATTERN = Pattern.compile("^func\\s+(?:\\(([^)]+)\\)\\s+)?([A-Za-z_][A-Za-z0-9_]*)\\s*\\([^)]*\\).*\\{\\s*$");

    @Override
    public Set<String> supportedLanguages() {
        return Set.of("go");
    }

    @Override
    public ParseResult parse(String repoId, ScannedFile file) {
        List<String> lines = ChunkSupport.splitLines(file.content());
        List<CodeChunk> chunks = new ArrayList<>();
        List<CodeRelation> relations = new ArrayList<>();

        for (int i = 0; i < lines.size(); i++) {
            String trimmed = lines.get(i).trim();
            int lineNum = i + 1;

            Matcher typeMatcher = TYPE_PATTERN.matcher(trimmed);
            if (typeMatcher.find()) {
                String name = typeMatcher.group(1);
                ChunkType chunkType = "interface".equals(typeMatcher.group(2)) ? ChunkType.INTERFACE : ChunkType.CLASS;
                int endLine = ChunkSupport.findClosingBraceLine(lines, lineNum);
                String slice = ChunkSupport.sliceLines(lines, lineNum, endLine);
                Map<String, String> meta = new LinkedHashMap<>();
                meta.put("lineCount", String.valueOf(endLine - lineNum + 1));

                String chunkId = ChunkSupport.chunkId(repoId, file.relativePath(), chunkType, name, lineNum);
                chunks.add(new CodeChunk(
                        chunkId, repoId, file.relativePath(), "go", chunkType,
                        name, name, "", lineNum, endLine, trimmed, "",
                        List.of(), List.of(), List.of(), slice, ChunkSupport.contentHash(slice), meta, null
                ));
                continue;
            }

            Matcher funcMatcher = FUNC_PATTERN.matcher(trimmed);
            if (funcMatcher.matches()) {
                String receiver = funcMatcher.group(1) != null ? funcMatcher.group(1).trim() : "";
                String name = funcMatcher.group(2);
                ChunkType chunkType = receiver.isEmpty() ? ChunkType.FUNCTION : ChunkType.METHOD;
                String qualified = receiver.isEmpty() ? name : receiver + "." + name;
                int endLine = ChunkSupport.findClosingBraceLine(lines, lineNum);
                String slice = ChunkSupport.sliceLines(lines, lineNum, endLine);
                Map<String, String> meta = new LinkedHashMap<>();
                meta.put("lineCount", String.valueOf(endLine - lineNum + 1));

                String chunkId = ChunkSupport.chunkId(repoId, file.relativePath(), chunkType, qualified, lineNum);
                chunks.add(new CodeChunk(
                        chunkId, repoId, file.relativePath(), "go", chunkType,
                        name, qualified, receiver, lineNum, endLine, trimmed, "",
                        List.of(), List.of(), List.of(), slice, ChunkSupport.contentHash(slice), meta, null
                ));

                for (String call : ChunkSupport.extractCallTargets(slice, name)) {
                    relations.add(ChunkSupport.makeRelation(
                            repoId, chunkId, qualified, file.relativePath(),
                            RelationType.CALLS, call, lineNum
                    ));
                }
            }
        }

        if (chunks.isEmpty()) {
            return ChunkSupport.fallbackWindowChunks(repoId, file.relativePath(), "go", file.content(), null);
        }
        return new ParseResult(chunks, relations, false, null);
    }
}
