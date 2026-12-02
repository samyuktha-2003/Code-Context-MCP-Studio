package com.codecontext.parser;

import com.codecontext.model.ChunkType;
import com.codecontext.model.CodeChunk;
import com.codecontext.scanner.ScannedFile;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Structural section/statement chunker for Markdown, SQL, YAML, JSON, XML, Properties, and Dockerfiles.
 */
public class DocumentBlockParser implements CodeParser {

    private static final Pattern MD_HEADING = Pattern.compile("^(#{1,4})\\s+(.+)$");
    private static final Pattern SQL_STMT = Pattern.compile("(?i)^\\s*CREATE\\s+(?:OR\\s+REPLACE\\s+)?(TABLE|VIEW|INDEX|FUNCTION|PROCEDURE)\\s+([A-Za-z0-9_.\"]+)");

    @Override
    public Set<String> supportedLanguages() {
        return Set.of("markdown", "sql", "yaml", "json", "xml", "properties", "docker");
    }

    @Override
    public ParseResult parse(String repoId, ScannedFile file) {
        if ("markdown".equals(file.language())) {
            return parseMarkdown(repoId, file);
        }
        if ("sql".equals(file.language())) {
            return parseSql(repoId, file);
        }
        return parseConfigDocument(repoId, file);
    }

    private ParseResult parseMarkdown(String repoId, ScannedFile file) {
        List<String> lines = ChunkSupport.splitLines(file.content());
        List<Integer> headingStarts = new ArrayList<>();
        List<String> headingTitles = new ArrayList<>();

        for (int i = 0; i < lines.size(); i++) {
            Matcher m = MD_HEADING.matcher(lines.get(i).trim());
            if (m.matches()) {
                headingStarts.add(i + 1);
                headingTitles.add(m.group(2).trim());
            }
        }

        if (headingStarts.isEmpty()) {
            return parseConfigDocument(repoId, file);
        }

        List<CodeChunk> chunks = new ArrayList<>();
        for (int idx = 0; idx < headingStarts.size(); idx++) {
            int start = headingStarts.get(idx);
            int end = (idx + 1 < headingStarts.size()) ? headingStarts.get(idx + 1) - 1 : lines.size();
            String title = headingTitles.get(idx);
            String slice = ChunkSupport.sliceLines(lines, start, end);
            if (!slice.isBlank()) {
                Map<String, String> meta = new LinkedHashMap<>();
                meta.put("lineCount", String.valueOf(end - start + 1));
                chunks.add(new CodeChunk(
                        ChunkSupport.chunkId(repoId, file.relativePath(), ChunkType.DOCUMENT_SECTION, title, start),
                        repoId, file.relativePath(), "markdown", ChunkType.DOCUMENT_SECTION,
                        title, file.relativePath() + "#" + title, file.relativePath(),
                        start, end, title, "", List.of(), List.of(), List.of(),
                        slice, ChunkSupport.contentHash(slice), meta, null
                ));
            }
        }
        return new ParseResult(chunks, List.of(), false, null);
    }

    private ParseResult parseSql(String repoId, ScannedFile file) {
        List<String> lines = ChunkSupport.splitLines(file.content());
        List<CodeChunk> chunks = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            Matcher m = SQL_STMT.matcher(lines.get(i));
            if (m.find()) {
                int start = i + 1;
                int end = start;
                for (int j = i; j < lines.size(); j++) {
                    end = j + 1;
                    if (lines.get(j).contains(";")) {
                        break;
                    }
                }
                String name = m.group(2).replace("\"", "");
                String slice = ChunkSupport.sliceLines(lines, start, end);
                Map<String, String> meta = new LinkedHashMap<>();
                meta.put("ddlType", m.group(1).toUpperCase());
                meta.put("lineCount", String.valueOf(end - start + 1));

                chunks.add(new CodeChunk(
                        ChunkSupport.chunkId(repoId, file.relativePath(), ChunkType.CONFIG_SECTION, name, start),
                        repoId, file.relativePath(), "sql", ChunkType.CONFIG_SECTION,
                        name, name, file.relativePath(),
                        start, end, lines.get(i).trim(), "", List.of(), List.of(), List.of(),
                        slice, ChunkSupport.contentHash(slice), meta, null
                ));
            }
        }
        if (chunks.isEmpty()) {
            return parseConfigDocument(repoId, file);
        }
        return new ParseResult(chunks, List.of(), false, null);
    }

    private ParseResult parseConfigDocument(String repoId, ScannedFile file) {
        List<String> lines = ChunkSupport.splitLines(file.content());
        int window = 100;
        List<CodeChunk> chunks = new ArrayList<>();
        int part = 1;
        for (int start = 1; start <= lines.size(); start += window) {
            int end = Math.min(lines.size(), start + window - 1);
            String slice = ChunkSupport.sliceLines(lines, start, end);
            if (!slice.isBlank()) {
                String symbol = file.relativePath() + (lines.size() > window ? "#section" + part : "");
                Map<String, String> meta = new LinkedHashMap<>();
                meta.put("lineCount", String.valueOf(end - start + 1));
                chunks.add(new CodeChunk(
                        ChunkSupport.chunkId(repoId, file.relativePath(), ChunkType.CONFIG_SECTION, symbol, start),
                        repoId, file.relativePath(), file.language(), ChunkType.CONFIG_SECTION,
                        symbol, symbol, file.relativePath(), start, end,
                        file.language() + " config (" + start + "-" + end + ")", "",
                        List.of(), List.of(), List.of(), slice, ChunkSupport.contentHash(slice), meta, null
                ));
                part++;
            }
        }
        return new ParseResult(chunks, List.of(), false, null);
    }
}
