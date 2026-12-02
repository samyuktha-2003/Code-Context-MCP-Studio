package com.codecontext.parser;

import com.codecontext.model.ChunkType;
import com.codecontext.model.CodeChunk;
import com.codecontext.model.CodeRelation;
import com.codecontext.model.RelationType;
import com.codecontext.scanner.ScannedFile;
import com.github.javaparser.JavaParser;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.ImportDeclaration;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.body.CallableDeclaration;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.ConstructorDeclaration;
import com.github.javaparser.ast.body.EnumDeclaration;
import com.github.javaparser.ast.body.FieldDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.RecordDeclaration;
import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.ast.comments.JavadocComment;
import com.github.javaparser.ast.expr.AnnotationExpr;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.ObjectCreationExpr;
import com.github.javaparser.ast.nodeTypes.NodeWithAnnotations;
import com.github.javaparser.ast.nodeTypes.NodeWithJavadoc;
import com.github.javaparser.ast.nodeTypes.NodeWithModifiers;
import com.github.javaparser.ast.type.ClassOrInterfaceType;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Full AST parser for Java source files using JavaParser.
 */
public class JavaAstCodeParser implements CodeParser {

    private final JavaParser javaParser;

    public JavaAstCodeParser() {
        ParserConfiguration config = new ParserConfiguration()
                .setLanguageLevel(ParserConfiguration.LanguageLevel.JAVA_21);
        this.javaParser = new JavaParser(config);
    }

    @Override
    public Set<String> supportedLanguages() {
        return Set.of("java");
    }

    @Override
    public ParseResult parse(String repoId, ScannedFile file) {
        com.github.javaparser.ParseResult<CompilationUnit> parsed;
        try {
            parsed = javaParser.parse(file.content());
        } catch (Exception e) {
            return ChunkSupport.fallbackWindowChunks(
                    repoId, file.relativePath(), "java", file.content(),
                    "Java AST parser exception; used fallback chunks: " + e.getMessage()
            );
        }

        if (parsed.getResult().isEmpty()) {
            String problems = parsed.getProblems().stream()
                    .limit(3)
                    .map(p -> p.getMessage())
                    .reduce((a, b) -> a + "; " + b)
                    .orElse("Syntax error");
            return ChunkSupport.fallbackWindowChunks(
                    repoId, file.relativePath(), "java", file.content(),
                    "Java syntax issues (" + problems + "); used fallback chunks"
            );
        }

        CompilationUnit cu = parsed.getResult().get();
        List<String> lines = ChunkSupport.splitLines(file.content());
        String packageName = cu.getPackageDeclaration()
                .map(pd -> pd.getNameAsString())
                .orElse("");

        List<String> imports = cu.getImports().stream()
                .map(ImportDeclaration::getNameAsString)
                .toList();

        List<CodeChunk> chunks = new ArrayList<>();
        List<CodeRelation> relations = new ArrayList<>();

        for (TypeDeclaration<?> type : cu.getTypes()) {
            extractTypeRecursive(repoId, file, lines, packageName, "", imports, type, chunks, relations);
        }

        if (chunks.isEmpty()) {
            return ChunkSupport.fallbackWindowChunks(
                    repoId, file.relativePath(), "java", file.content(),
                    parsed.isSuccessful() ? null : "Java file had no top-level types; used fallback chunks"
            );
        }

        String warning = parsed.isSuccessful() ? null : "Java AST parsed with minor syntax recovery";
        return new ParseResult(chunks, relations, false, warning);
    }

    private void extractTypeRecursive(String repoId,
                                      ScannedFile file,
                                      List<String> lines,
                                      String packageName,
                                      String enclosingType,
                                      List<String> imports,
                                      TypeDeclaration<?> type,
                                      List<CodeChunk> chunks,
                                      List<CodeRelation> relations) {
        String simpleName = type.getNameAsString();
        String qualifiedName = buildQualifiedName(packageName, enclosingType, simpleName);
        ChunkType chunkType = determineTypeChunkKind(type);

        int startLine = type.getBegin().map(p -> p.line).orElse(1);
        int endLine = type.getEnd().map(p -> p.line).orElse(startLine);
        String sourceSlice = ChunkSupport.sliceLines(lines, startLine, endLine);

        List<String> annotations = extractAnnotations(type);
        List<String> modifiers = extractModifiers(type);
        String javadoc = extractJavadoc(type);
        String signature = buildTypeSignature(type, chunkType, simpleName);

        Map<String, String> meta = new LinkedHashMap<>();
        if (!packageName.isEmpty()) {
            meta.put("package", packageName);
        }
        meta.put("lineCount", String.valueOf(endLine - startLine + 1));

        String typeChunkId = ChunkSupport.chunkId(repoId, file.relativePath(), chunkType, qualifiedName, startLine);
        chunks.add(new CodeChunk(
                typeChunkId,
                repoId,
                file.relativePath(),
                "java",
                chunkType,
                simpleName,
                qualifiedName,
                enclosingType.isEmpty() ? packageName : enclosingType,
                startLine,
                endLine,
                signature,
                javadoc,
                annotations,
                modifiers,
                imports,
                sourceSlice,
                ChunkSupport.contentHash(sourceSlice),
                meta,
                null
        ));

        for (ImportDeclaration imp : importsAsNodes(type)) {
            relations.add(ChunkSupport.makeRelation(
                    repoId, typeChunkId, qualifiedName, file.relativePath(),
                    RelationType.IMPORTS, imp.getNameAsString(),
                    imp.getBegin().map(p -> p.line).orElse(1)
            ));
        }

        addInheritanceRelations(repoId, file.relativePath(), typeChunkId, qualifiedName, type, relations);

        // Extract field & constructor instantiation dependencies on the type itself
        Set<String> seenFieldTypes = new LinkedHashSet<>();
        for (FieldDeclaration field : type.getFields()) {
            field.findAll(ClassOrInterfaceType.class).forEach(t -> {
                String typeName = t.getNameAsString();
                if (seenFieldTypes.add(typeName)) {
                    relations.add(ChunkSupport.makeRelation(
                            repoId, typeChunkId, qualifiedName, file.relativePath(),
                            RelationType.USES_TYPE, typeName,
                            t.getBegin().map(p -> p.line).orElse(startLine)
                    ));
                }
            });
            field.findAll(ObjectCreationExpr.class).forEach(oce -> {
                String typeName = oce.getType().getNameAsString();
                if (seenFieldTypes.add(typeName)) {
                    relations.add(ChunkSupport.makeRelation(
                            repoId, typeChunkId, qualifiedName, file.relativePath(),
                            RelationType.USES_TYPE, typeName,
                            oce.getBegin().map(p -> p.line).orElse(startLine)
                    ));
                }
            });
        }

        // Extract constructors
        for (ConstructorDeclaration ctor : type.getConstructors()) {
            extractCallable(repoId, file, lines, packageName, qualifiedName, imports, ctor, ChunkType.CONSTRUCTOR, chunks, relations);
        }

        // Extract methods
        for (MethodDeclaration method : type.getMethods()) {
            extractCallable(repoId, file, lines, packageName, qualifiedName, imports, method, ChunkType.METHOD, chunks, relations);
        }

        // Extract nested types
        for (var member : type.getMembers()) {
            if (member instanceof TypeDeclaration<?> nested) {
                extractTypeRecursive(repoId, file, lines, packageName, qualifiedName, imports, nested, chunks, relations);
            }
        }
    }

    private void extractCallable(String repoId,
                                 ScannedFile file,
                                 List<String> lines,
                                 String packageName,
                                 String ownerQualifiedName,
                                 List<String> imports,
                                 CallableDeclaration<?> callable,
                                 ChunkType chunkType,
                                 List<CodeChunk> chunks,
                                 List<CodeRelation> relations) {
        String name = callable.getNameAsString();
        String qualifiedName = ownerQualifiedName + "#" + name + "(" + callable.getParameters().size() + ")";
        int startLine = callable.getBegin().map(p -> p.line).orElse(1);
        int endLine = callable.getEnd().map(p -> p.line).orElse(startLine);
        String sourceSlice = ChunkSupport.sliceLines(lines, startLine, endLine);

        String signature = callable.getDeclarationAsString(true, true, true);
        String javadoc = extractJavadoc(callable);
        List<String> annotations = extractAnnotations(callable);
        List<String> modifiers = extractModifiers(callable);

        Map<String, String> meta = new LinkedHashMap<>();
        if (!packageName.isEmpty()) {
            meta.put("package", packageName);
        }
        meta.put("parameterCount", String.valueOf(callable.getParameters().size()));
        meta.put("lineCount", String.valueOf(endLine - startLine + 1));
        if (callable instanceof MethodDeclaration md) {
            meta.put("returnType", md.getTypeAsString());
        }

        String chunkId = ChunkSupport.chunkId(repoId, file.relativePath(), chunkType, qualifiedName, startLine);
        chunks.add(new CodeChunk(
                chunkId,
                repoId,
                file.relativePath(),
                "java",
                chunkType,
                name,
                qualifiedName,
                ownerQualifiedName,
                startLine,
                endLine,
                signature,
                javadoc,
                annotations,
                modifiers,
                imports,
                sourceSlice,
                ChunkSupport.contentHash(sourceSlice),
                meta,
                null
        ));

        // Extract method calls & type references inside callable
        Set<String> seenCalls = new LinkedHashSet<>();
        callable.findAll(MethodCallExpr.class).forEach(call -> {
            String target = call.getScope()
                    .map(s -> s.toString() + "." + call.getNameAsString())
                    .orElse(call.getNameAsString());
            if (target.length() <= 120 && seenCalls.add(target)) {
                int line = call.getBegin().map(p -> p.line).orElse(startLine);
                relations.add(ChunkSupport.makeRelation(
                        repoId, chunkId, qualifiedName, file.relativePath(),
                        RelationType.CALLS, target, line
                ));
            }
        });

        Set<String> seenTypes = new LinkedHashSet<>();
        callable.findAll(ClassOrInterfaceType.class).forEach(t -> {
            String typeName = t.getNameAsString();
            if (seenTypes.add(typeName)) {
                int line = t.getBegin().map(p -> p.line).orElse(startLine);
                relations.add(ChunkSupport.makeRelation(
                        repoId, chunkId, qualifiedName, file.relativePath(),
                        RelationType.USES_TYPE, typeName, line
                ));
            }
        });
    }

    private void addInheritanceRelations(String repoId,
                                         String filePath,
                                         String typeChunkId,
                                         String qualifiedName,
                                         TypeDeclaration<?> type,
                                         List<CodeRelation> relations) {
        if (type instanceof ClassOrInterfaceDeclaration cid) {
            for (ClassOrInterfaceType ext : cid.getExtendedTypes()) {
                relations.add(ChunkSupport.makeRelation(
                        repoId, typeChunkId, qualifiedName, filePath,
                        RelationType.EXTENDS, ext.getNameAsString(),
                        ext.getBegin().map(p -> p.line).orElse(1)
                ));
            }
            for (ClassOrInterfaceType impl : cid.getImplementedTypes()) {
                relations.add(ChunkSupport.makeRelation(
                        repoId, typeChunkId, qualifiedName, filePath,
                        RelationType.IMPLEMENTS, impl.getNameAsString(),
                        impl.getBegin().map(p -> p.line).orElse(1)
                ));
            }
        } else if (type instanceof RecordDeclaration rd) {
            for (ClassOrInterfaceType impl : rd.getImplementedTypes()) {
                relations.add(ChunkSupport.makeRelation(
                        repoId, typeChunkId, qualifiedName, filePath,
                        RelationType.IMPLEMENTS, impl.getNameAsString(),
                        impl.getBegin().map(p -> p.line).orElse(1)
                ));
            }
        } else if (type instanceof EnumDeclaration ed) {
            for (ClassOrInterfaceType impl : ed.getImplementedTypes()) {
                relations.add(ChunkSupport.makeRelation(
                        repoId, typeChunkId, qualifiedName, filePath,
                        RelationType.IMPLEMENTS, impl.getNameAsString(),
                        impl.getBegin().map(p -> p.line).orElse(1)
                ));
            }
        }
    }

    private List<ImportDeclaration> importsAsNodes(TypeDeclaration<?> type) {
        Optional<CompilationUnit> cu = type.findCompilationUnit();
        if (cu.isPresent() && type.isTopLevelType()) {
            return cu.get().getImports();
        }
        return List.of();
    }

    private static ChunkType determineTypeChunkKind(TypeDeclaration<?> type) {
        if (type instanceof ClassOrInterfaceDeclaration cid) {
            return cid.isInterface() ? ChunkType.INTERFACE : ChunkType.CLASS;
        }
        if (type instanceof RecordDeclaration) {
            return ChunkType.RECORD;
        }
        if (type instanceof EnumDeclaration) {
            return ChunkType.ENUM;
        }
        return ChunkType.CLASS;
    }

    private static String buildQualifiedName(String pkg, String enclosing, String simpleName) {
        if (!enclosing.isEmpty()) {
            return enclosing + "." + simpleName;
        }
        if (!pkg.isEmpty()) {
            return pkg + "." + simpleName;
        }
        return simpleName;
    }

    private static String buildTypeSignature(TypeDeclaration<?> type, ChunkType kind, String name) {
        String mods = String.join(" ", extractModifiers(type));
        String kw = switch (kind) {
            case INTERFACE -> "interface";
            case RECORD -> "record";
            case ENUM -> "enum";
            default -> "class";
        };
        return (mods.isEmpty() ? "" : mods + " ") + kw + " " + name;
    }

    private static List<String> extractAnnotations(NodeWithAnnotations<?> node) {
        List<String> out = new ArrayList<>();
        for (AnnotationExpr ann : node.getAnnotations()) {
            out.add("@" + ann.getNameAsString());
        }
        return out;
    }

    private static List<String> extractModifiers(NodeWithModifiers<?> node) {
        return node.getModifiers().stream()
                .map(m -> m.getKeyword().asString())
                .toList();
    }

    private static String extractJavadoc(Node node) {
        if (node instanceof NodeWithJavadoc<?> withJavadoc) {
            return withJavadoc.getJavadocComment()
                    .map(JavadocComment::getContent)
                    .map(s -> s.replaceAll("(?m)^\\s*\\*\\s?", "").trim())
                    .orElse("");
        }
        return "";
    }
}
