package com.codecontext.scanner;

import java.io.IOException;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Walks a local repository, applies ignore rules, detects supported files, and reads UTF-8 source safely.
 */
public class RepositoryScanner {

    private static final Set<String> DEFAULT_IGNORED_DIRS = Set.of(
            ".git", ".svn", ".hg", ".idea", ".vscode", ".gradle", ".mvn",
            "target", "build", "dist", "out", "node_modules", "__pycache__",
            ".venv", "venv", ".code-context", ".code-context-mcp", "bin", "obj"
    );

    public record ScanOutcome(
            List<ScannedFile> supportedFiles,
            List<SkippedFile> unsupportedOrSkipped,
            List<FailedScan> readFailures
    ) {
    }

    public record SkippedFile(String relativePath, String reason) {
    }

    public record FailedScan(String relativePath, String reason) {
    }

    private final long maxFileSizeBytes;

    public RepositoryScanner(long maxFileSizeBytes) {
        this.maxFileSizeBytes = maxFileSizeBytes;
    }

    public ScanOutcome scan(Path repoRoot, List<String> extraIgnorePatterns) throws IOException {
        Path normalizedRoot = repoRoot.toAbsolutePath().normalize();
        if (!Files.exists(normalizedRoot) || !Files.isDirectory(normalizedRoot)) {
            throw new IOException("Repository path does not exist or is not a directory: " + normalizedRoot);
        }

        List<PathMatcher> ignoreMatchers = buildIgnoreMatchers(normalizedRoot, extraIgnorePatterns);
        List<ScannedFile> supported = new ArrayList<>();
        List<SkippedFile> unsupported = new ArrayList<>();
        List<FailedScan> failures = new ArrayList<>();

        Files.walkFileTree(normalizedRoot, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                if (dir.equals(normalizedRoot)) {
                    return FileVisitResult.CONTINUE;
                }
                String dirName = dir.getFileName().toString();
                if (DEFAULT_IGNORED_DIRS.contains(dirName)) {
                    return FileVisitResult.SKIP_SUBTREE;
                }
                String rel = toUnixPath(normalizedRoot.relativize(dir));
                if (isIgnored(rel, dirName, ignoreMatchers)) {
                    return FileVisitResult.SKIP_SUBTREE;
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                String rel = toUnixPath(normalizedRoot.relativize(file));
                String fileName = file.getFileName().toString();
                if (isIgnored(rel, fileName, ignoreMatchers)) {
                    return FileVisitResult.CONTINUE;
                }
                if (LanguageDetector.isKnownBinaryExtension(file)) {
                    unsupported.add(new SkippedFile(rel, "Binary file extension"));
                    return FileVisitResult.CONTINUE;
                }
                Optional<String> language = LanguageDetector.detectLanguage(file);
                if (language.isEmpty()) {
                    unsupported.add(new SkippedFile(rel, "Unsupported file type"));
                    return FileVisitResult.CONTINUE;
                }
                if (attrs.size() > maxFileSizeBytes) {
                    unsupported.add(new SkippedFile(rel, "File exceeds max size limit (" + attrs.size() + " bytes)"));
                    return FileVisitResult.CONTINUE;
                }
                if (attrs.size() == 0) {
                    unsupported.add(new SkippedFile(rel, "Empty file"));
                    return FileVisitResult.CONTINUE;
                }

                try {
                    byte[] rawBytes = Files.readAllBytes(file);
                    if (containsNullByte(rawBytes)) {
                        unsupported.add(new SkippedFile(rel, "Detected binary content (NUL byte)"));
                        return FileVisitResult.CONTINUE;
                    }
                    String content = decodeUtf8Strictly(rawBytes);
                    String sha256 = sha256Hex(rawBytes);
                    supported.add(new ScannedFile(
                            file,
                            rel,
                            language.get(),
                            content,
                            sha256,
                            attrs.lastModifiedTime().toMillis(),
                            rawBytes.length
                    ));
                } catch (CharacterCodingException e) {
                    failures.add(new FailedScan(rel, "Invalid UTF-8 encoding: " + e.getMessage()));
                } catch (IOException e) {
                    failures.add(new FailedScan(rel, "Failed to read file: " + e.getMessage()));
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException exc) {
                String rel = toUnixPath(normalizedRoot.relativize(file));
                failures.add(new FailedScan(rel, "Access error: " + exc.getMessage()));
                return FileVisitResult.CONTINUE;
            }
        });

        return new ScanOutcome(supported, unsupported, failures);
    }

    private List<PathMatcher> buildIgnoreMatchers(Path root, List<String> extraPatterns) {
        List<String> patterns = new ArrayList<>();
        if (extraPatterns != null) {
            patterns.addAll(extraPatterns);
        }
        Path gitignore = root.resolve(".gitignore");
        if (Files.isRegularFile(gitignore)) {
            try {
                for (String line : Files.readAllLines(gitignore, StandardCharsets.UTF_8)) {
                    String trimmed = line.trim();
                    if (!trimmed.isEmpty() && !trimmed.startsWith("#") && !trimmed.startsWith("!")) {
                        patterns.add(trimmed);
                    }
                }
            } catch (IOException ignored) {
                // Ignore unreadable .gitignore gracefully
            }
        }

        List<PathMatcher> matchers = new ArrayList<>();
        for (String rawPattern : patterns) {
            String clean = rawPattern.replace('\\', '/').trim();
            if (clean.endsWith("/")) {
                clean = clean.substring(0, clean.length() - 1);
            }
            if (clean.startsWith("/")) {
                clean = clean.substring(1);
            }
            if (clean.isEmpty()) {
                continue;
            }
            addGlob(matchers, clean);
            if (!clean.contains("/")) {
                addGlob(matchers, "**/" + clean);
                addGlob(matchers, "**/" + clean + "/**");
            } else {
                addGlob(matchers, clean + "/**");
            }
        }
        return matchers;
    }

    private void addGlob(List<PathMatcher> matchers, String glob) {
        try {
            matchers.add(FileSystems.getDefault().getPathMatcher("glob:" + glob));
        } catch (IllegalArgumentException ignored) {
            // Skip malformed ignore pattern safely
        }
    }

    private boolean isIgnored(String relativeUnixPath, String fileName, List<PathMatcher> matchers) {
        Path relPath = Path.of(relativeUnixPath);
        Path namePath = Path.of(fileName);
        for (PathMatcher matcher : matchers) {
            if (matcher.matches(relPath) || matcher.matches(namePath)) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsNullByte(byte[] bytes) {
        int checkLen = Math.min(bytes.length, 4096);
        for (int i = 0; i < checkLen; i++) {
            if (bytes[i] == 0) {
                return true;
            }
        }
        return false;
    }

    private static String decodeUtf8Strictly(byte[] bytes) throws CharacterCodingException {
        return StandardCharsets.UTF_8
                .newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(java.nio.ByteBuffer.wrap(bytes))
                .toString();
    }

    public static String sha256Hex(byte[] bytes) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private static String toUnixPath(Path path) {
        return path.toString().replace('\\', '/');
    }
}
