/*
 * Copyright (c) 2025-2027. caoccao.com Sam Cao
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

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Every method and constant declared in the engine is named somewhere other than its declaration, in the engine or its
 * tests. A name that occurs once in both source trees is dead code, except the few below, kept on purpose.
 */
public class UnusedDeclarationTest {
    /** Declared for embedders and kept although the engine itself does not call them. */
    private static final Set<String> API = Set.of(
            // AST accessors, the parser's public result.
            "getDeclaration", "getExported", "getImported",
            // JSContext, the embedding entry point.
            "createJSDataView", "evalDirect", "getCurrentThis", "getStackDepth", "setCurrentThis",
            "throwAggregateError", "throwEvalError",
            // What a host reads from the objects a script hands it.
            "getWeakReference", "isCollected", "getErrors", "getSuppressed",
            // JSTypeChecking, for the arguments of a host's native functions.
            "requireFunction",
            // Float16 mirrors the constants of Float.
            "LOWEST_VALUE", "MAX_EXPONENT", "MIN_EXPONENT");
    private static final Pattern CONSTANT = Pattern.compile(
            "^\\s+(?:(?:public|protected|private|static|final)\\s+)+[\\w<>\\[\\], ?.]+\\s+([A-Z_][A-Z0-9_]+)\\s*[=;]",
            Pattern.MULTILINE);
    /** The Unicode property tables mirror QuickJS's generated libunicode tables entry for entry. */
    private static final String GENERATED_TABLES = "UnicodePropertyTables.java";
    private static final Pattern METHOD = Pattern.compile(
            "^\\s+(?:@\\w+\\s+)*(?:(?:public|protected|private|static|final|abstract|synchronized|default)\\s+)+"
                    + "(?:<[^>]+>\\s+)?[\\w<>\\[\\], ?.]+\\s+(\\w+)\\s*\\(",
            Pattern.MULTILINE);
    /**
     * A member of a top-level class without a modifier: a package-private method, record or constructor-like
     * declaration. The four-space indent keeps statements inside methods out.
     */
    private static final Pattern PACKAGE_PRIVATE_MEMBER = Pattern.compile(
            "^ {4}(?!return\\b|new\\b|throw\\b|else\\b|case\\b|yield\\b)(?:<[^>]+>\\s+)?[\\w<>\\[\\], ?.]+\\s+(\\w+)\\s*\\(",
            Pattern.MULTILINE);
    private static final Pattern WORD = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

    @Test
    public void testEveryDeclarationIsUsed() throws IOException {
        Map<Path, String> main = read("src/main/java");
        Map<Path, String> all = new TreeMap<>(main);
        all.putAll(read("src/test/java"));
        all.keySet().removeIf(path -> path.endsWith(UnusedDeclarationTest.class.getSimpleName() + ".java"));
        Map<String, Integer> counts = new HashMap<>();
        for (String text : all.values()) {
            Matcher matcher = WORD.matcher(text);
            while (matcher.find()) {
                counts.merge(matcher.group(), 1, Integer::sum);
            }
        }
        Set<String> unused = new TreeSet<>();
        for (Map.Entry<Path, String> entry : main.entrySet()) {
            if (entry.getKey().endsWith(GENERATED_TABLES)) {
                continue;
            }
            String text = entry.getValue();
            for (Pattern pattern : List.of(METHOD, PACKAGE_PRIVATE_MEMBER, CONSTANT)) {
                Matcher matcher = pattern.matcher(text);
                while (matcher.find()) {
                    String name = matcher.group(1);
                    String annotations = text.substring(Math.max(0, matcher.start() - 40), matcher.start())
                            + matcher.group();
                    if (counts.getOrDefault(name, 0) == 1 && !API.contains(name)
                            && !annotations.contains("@Override")) {
                        unused.add(entry.getKey() + ": " + name);
                    }
                }
            }
        }
        assertThat(unused).isEmpty();
    }

    private static Map<Path, String> read(String root) throws IOException {
        Map<Path, String> sources = new TreeMap<>();
        try (Stream<Path> files = Files.walk(Paths.get(root))) {
            for (Path file : files.filter(path -> path.toString().endsWith(".java")).toList()) {
                sources.put(file, Files.readString(file, StandardCharsets.UTF_8));
            }
        }
        return sources;
    }
}
