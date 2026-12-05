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
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Comments in the engine sources and the build script describe the code as it is (CLAUDE.md, "Code Style"): the account
 * of how it used to be wrong belongs in the commit message, where {@code git blame} finds it.
 */
public class SourceCommentTest {
    /**
     * Lines where one of the phrases describes a state the code is in, not its history: an entry that has left a list,
     * a collection that has stopped changing, a length comparison.
     */
    private static final Set<String> CURRENT_STATE_PHRASES = Set.of("The popped entry no longer owns a slot",
            "their contents no longer change", "A no longer than B", "the list is no longer reachable");
    /**
     * A Javadoc comment followed by another, or by the end of its class, documents nothing: member sorting or an edit
     * separated it from its member.
     */
    private static final Pattern DETACHED_JAVADOC = Pattern
            .compile("\\n[ \\t]*/\\*\\*(?:(?!\\*/).)*?\\*/[ \\t]*\\n(?=\\s*(?:/\\*\\*|\\}))", Pattern.DOTALL);
    private static final Pattern HISTORY = Pattern.compile("\\b(?:used to|no longer|was once|formerly|previously)\\b",
            Pattern.CASE_INSENSITIVE);

    /**
     * "X is used to keep …", "bits used to represent …", "the name, used to resolve …", and a sentence that opens with
     * "Used to": purpose, not history.
     */
    private static final Pattern PURPOSE = Pattern
            .compile("(?:\\b(?:is|are|be|been|being|bits)|,)\\s+used to\\b|(?:^|[.*/])\\s*Used to\\b");

    @Test
    public void testCommentsDescribeTheCodeAsItIs() throws IOException {
        List<String> found = new ArrayList<>(historyComments(Paths.get("build.gradle.kts")));
        try (Stream<Path> files = Files.walk(Paths.get("src/main/java"))) {
            for (Path file : files.filter(path -> path.toString().endsWith(".java")).sorted().toList()) {
                found.addAll(historyComments(file));
            }
        }
        assertThat(found).isEmpty();
    }

    @Test
    public void testEveryJavadocPrecedesItsMember() throws IOException {
        List<String> found = new ArrayList<>();
        try (Stream<Path> files = Files.walk(Paths.get("src/main/java"))) {
            for (Path file : files.filter(path -> path.toString().endsWith(".java")).sorted().toList()) {
                String text = Files.readString(file, StandardCharsets.UTF_8);
                var matcher = DETACHED_JAVADOC.matcher(text);
                while (matcher.find()) {
                    found.add(file + ": " + matcher.group().strip().lines().findFirst().orElse(""));
                }
            }
        }
        assertThat(found).isEmpty();
    }

    private static String commentText(String line) {
        String trimmed = line.trim();
        if (trimmed.startsWith("*") || trimmed.startsWith("/*") || trimmed.startsWith("//")) {
            return trimmed;
        }
        int lineComment = line.indexOf("// ");
        return lineComment >= 0 ? line.substring(lineComment) : "";
    }

    private static List<String> historyComments(Path file) throws IOException {
        List<String> found = new ArrayList<>();
        List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        for (int i = 0; i < lines.size(); i++) {
            String comment = commentText(lines.get(i));
            if (HISTORY.matcher(comment).find() && !PURPOSE.matcher(comment).find()
                    && CURRENT_STATE_PHRASES.stream().noneMatch(comment::contains)) {
                found.add(file + ":" + (i + 1) + ": " + comment);
            }
        }
        return found;
    }
}
