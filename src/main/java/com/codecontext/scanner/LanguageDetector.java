package com.codecontext.scanner;

import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Maps file extensions and names to normalized programming/config language identifiers.
 */
public final class LanguageDetector {

    private static final Map<String, String> EXTENSION_TO_LANG = Map.ofEntries(
            Map.entry("java", "java"),
            Map.entry("py", "python"),
            Map.entry("js", "javascript"),
            Map.entry("mjs", "javascript"),
            Map.entry("cjs", "javascript"),
            Map.entry("jsx", "javascript"),
            Map.entry("ts", "typescript"),
            Map.entry("tsx", "typescript"),
            Map.entry("go", "go"),
            Map.entry("sql", "sql"),
            Map.entry("md", "markdown"),
            Map.entry("markdown", "markdown"),
            Map.entry("yml", "yaml"),
            Map.entry("yaml", "yaml"),
            Map.entry("json", "json"),
            Map.entry("xml", "xml"),
            Map.entry("properties", "properties")
    );

    private static final Set<String> KNOWN_BINARY_EXTENSIONS = Set.of(
            "class", "jar", "war", "ear", "zip", "tar", "gz", "7z", "rar",
            "png", "jpg", "jpeg", "gif", "bmp", "ico", "svg", "webp",
            "pdf", "exe", "dll", "so", "dylib", "bin", "dat", "db", "mv.db",
            "woff", "woff2", "ttf", "eot", "mp3", "mp4", "wav", "pyc", "o", "a"
    );

    private LanguageDetector() {
    }

    public static Optional<String> detectLanguage(Path filePath) {
        String fileName = filePath.getFileName().toString().toLowerCase();
        if (fileName.equals("dockerfile")) {
            return Optional.of("docker");
        }
        int dot = fileName.lastIndexOf('.');
        if (dot < 0 || dot == fileName.length() - 1) {
            return Optional.empty();
        }
        String ext = fileName.substring(dot + 1);
        return Optional.ofNullable(EXTENSION_TO_LANG.get(ext));
    }

    public static boolean isKnownBinaryExtension(Path filePath) {
        String fileName = filePath.getFileName().toString().toLowerCase();
        int dot = fileName.lastIndexOf('.');
        if (dot < 0 || dot == fileName.length() - 1) {
            return false;
        }
        String ext = fileName.substring(dot + 1);
        return KNOWN_BINARY_EXTENSIONS.contains(ext);
    }

    public static Set<String> supportedLanguages() {
        return Set.copyOf(EXTENSION_TO_LANG.values());
    }
}
