/*
 * Copyright (c) 2025-2026. caoccao.com Sam Cao
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.caoccao.qjs4j;

import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSRuntime;
import com.caoccao.qjs4j.core.JSRuntimeOptions;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The living documentation names Java types and source files, and a reader acts on those names. Every file name
 * {@code Name.java}, and every type-like name in a code span, of the README, {@code CLAUDE.md},
 * {@code docs/performance.md} and the migration documents must be a type under {@code src}, a JavaScript global or
 * {@code Intl} or {@code Temporal} member, a JDK type, a QuickJS C type or a host API. Release notes and the migration
 * archive record history, so they may name types that have since been removed.
 */
public class DocumentationReferenceTest {
    private static final Pattern CODE_SPAN = Pattern.compile("`([^`]+)`");
    private static final Pattern CODE_SPAN_TYPE = Pattern
            .compile("^([A-Z][a-z0-9]+(?:[A-Z][a-z0-9]+)+|JS[A-Z][a-z][A-Za-z0-9]*)(?:[.#(<].*)?$");
    private static final Pattern JAVA_FILE = Pattern.compile("\\b([A-Z][A-Za-z0-9]*)\\.java\\b");
    private static final List<String> JDK_PACKAGES = List.of("java.lang.", "java.lang.invoke.", "java.nio.",
            "java.util.", "java.util.concurrent.");
    /**
     * Names that are neither Java nor ECMAScript: QuickJS C types, which the documents cite when they explain what a
     * Java type corresponds to, and host APIs, which the README says an embedder provides.
     */
    private static final Set<String> OTHER_NAMES = Set.of("JSAtom", "JSFunctionDef", "JSModuleDef", "TextDecoder",
            "TextEncoder");
    private static final Pattern TYPE_DECLARATION = Pattern
            .compile("\\b(?:class|interface|record|enum)\\s+([A-Z][A-Za-z0-9]*)");

    @Test
    public void testLivingDocumentsNameOnlyExistingTypes() throws IOException {
        Path root = Paths.get("").toAbsolutePath();
        Set<String> declared = declaredTypes(root);
        Set<String> globals = javaScriptGlobals();
        assertThat(globals).as("the JavaScript names the check accepts").contains("DisposableStack", "WeakRef",
                "DateTimeFormat", "PlainDate", "Packages", "Java");
        List<String> missing = new ArrayList<>();
        for (Path document : livingDocuments(root)) {
            List<String> lines = Files.readAllLines(document, StandardCharsets.UTF_8);
            for (int index = 0; index < lines.size(); index++) {
                for (String name : namesIn(lines.get(index))) {
                    if (!declared.contains(name) && !globals.contains(name) && !OTHER_NAMES.contains(name)
                            && !isJdkType(name)) {
                        missing.add(root.relativize(document) + ":" + (index + 1) + " " + name);
                    }
                }
            }
        }
        assertThat(missing).as("types named in the documentation that do not exist").isEmpty();
    }

    private static Set<String> declaredTypes(Path root) throws IOException {
        Set<String> names = new HashSet<>();
        try (Stream<Path> paths = Files.walk(root.resolve("src"))) {
            for (Path path : (Iterable<Path>) paths.filter(path -> path.toString().endsWith(".java"))::iterator) {
                String fileName = path.getFileName().toString();
                names.add(fileName.substring(0, fileName.length() - ".java".length()));
                Matcher matcher = TYPE_DECLARATION.matcher(Files.readString(path, StandardCharsets.UTF_8));
                while (matcher.find()) {
                    names.add(matcher.group(1));
                }
            }
        }
        return names;
    }

    private static boolean isJdkType(String name) {
        for (String javaPackage : JDK_PACKAGES) {
            try {
                Class.forName(javaPackage + name, false, DocumentationReferenceTest.class.getClassLoader());
                return true;
            } catch (ClassNotFoundException ignored) {
                // Not in this package; try the next one.
            }
        }
        return false;
    }

    private static Set<String> javaScriptGlobals() {
        JSRuntimeOptions options = new JSRuntimeOptions().setShadowRealmEnabled(true).setTemporalEnabled(true)
                .setJavaInteropEnabled(true);
        try (JSRuntime runtime = new JSRuntime(options); JSContext context = runtime.createContext()) {
            return Set.of(context.eval("""
                    Object.getOwnPropertyNames(globalThis).concat(Object.getOwnPropertyNames(Intl),
                      Object.getOwnPropertyNames(Temporal)).join()""").toString().split(","));
        }
    }

    private static List<Path> livingDocuments(Path root) throws IOException {
        List<Path> documents = new ArrayList<>(
                List.of(root.resolve("README.md"), root.resolve("CLAUDE.md"), root.resolve("docs/performance.md")));
        try (Stream<Path> paths = Files.list(root.resolve("docs/migration"))) {
            paths.filter(path -> path.toString().endsWith(".md")).sorted().forEach(documents::add);
        }
        return documents;
    }

    private static List<String> namesIn(String line) {
        List<String> names = new ArrayList<>();
        Matcher javaFile = JAVA_FILE.matcher(line);
        while (javaFile.find()) {
            names.add(javaFile.group(1));
        }
        Matcher span = CODE_SPAN.matcher(line);
        while (span.find()) {
            Matcher type = CODE_SPAN_TYPE.matcher(span.group(1));
            if (type.matches()) {
                names.add(type.group(1));
            }
        }
        return names;
    }
}
