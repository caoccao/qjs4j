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

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Code and Javadoc references name a type by its simple name and import it; a fully qualified name is spelled out only
 * in an {@code import} or {@code package} line, and in a string, where it is text.
 */
public class SourceImportTest {
    private static final Pattern JAVADOC_REFERENCE = Pattern.compile(
            "(?:\\{@(?:link|linkplain|value)|@see|@throws|@exception)\\s+((?:java|javax|jdk|sun|org|com|net)(?:\\.[a-z_][a-z0-9_]*)+\\.[A-Z]\\w*)");
    private static final Pattern QUALIFIED_TYPE = Pattern
            .compile("(?<![\\w.])((?:java|javax|jdk|sun|org|com|net)(?:\\.[a-z_][a-z0-9_]*)+\\.[A-Z]\\w*)");

    @Test
    public void testTypesAreImportedNotQualified() throws IOException {
        List<String> found = new ArrayList<>();
        for (String root : new String[]{"src/main/java", "src/test/java"}) {
            try (Stream<Path> files = Files.walk(Paths.get(root))) {
                for (Path file : files.filter(path -> path.toString().endsWith(".java")).sorted().toList()) {
                    String text = Files.readString(file, StandardCharsets.UTF_8);
                    String[] lines = code(text).split("\n", -1);
                    for (int i = 0; i < lines.length; i++) {
                        String line = lines[i].strip();
                        if (line.startsWith("import ") || line.startsWith("package ")) {
                            continue;
                        }
                        Matcher matcher = QUALIFIED_TYPE.matcher(lines[i]);
                        while (matcher.find()) {
                            found.add(file + ":" + (i + 1) + ": " + matcher.group(1));
                        }
                    }
                    Matcher matcher = JAVADOC_REFERENCE.matcher(text);
                    while (matcher.find()) {
                        found.add(file + ": Javadoc " + matcher.group(1));
                    }
                }
            }
        }
        assertThat(found).isEmpty();
    }

    /**
     * The source with every comment and string literal blanked out, line breaks kept.
     */
    private static String code(String text) {
        StringBuilder builder = new StringBuilder(text.length());
        int i = 0;
        while (i < text.length()) {
            int end;
            if (text.startsWith("//", i)) {
                end = text.indexOf('\n', i);
                end = end < 0 ? text.length() : end;
            } else if (text.startsWith("/*", i)) {
                end = text.indexOf("*/", i + 2);
                end = end < 0 ? text.length() : end + 2;
            } else if (text.startsWith("\"\"\"", i)) {
                end = text.indexOf("\"\"\"", i + 3);
                end = end < 0 ? text.length() : end + 3;
            } else if (text.charAt(i) == '"' || text.charAt(i) == '\'') {
                char quote = text.charAt(i);
                end = i + 1;
                while (end < text.length() && text.charAt(end) != quote) {
                    end += text.charAt(end) == '\\' ? 2 : 1;
                }
                end++;
            } else {
                builder.append(text.charAt(i++));
                continue;
            }
            for (int j = i; j < end; j++) {
                builder.append(text.charAt(j) == '\n' ? '\n' : ' ');
            }
            i = end;
        }
        return builder.toString();
    }
}
