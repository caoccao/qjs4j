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
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What a built-in function runs has the name of the function: {@code MathObject.RANDOM} if it is a constant field,
 * {@code MathObject::random} if it is a method. A keyword of Java gets an underscore at the end, as in {@code return_}.
 * A getter can have {@code get} in front of the name, and {@code [Symbol.match]} is {@code symbolMatch}. The constants
 * of enums have names of their own.
 */
public class SourceNameTest {
    /** The name, and a method that runs for it. What a constructor runs is {@code call}. */
    private static final Pattern CREATION = Pattern
            .compile("new JSNativeFunction\\(\\w+,\\s*\"(\\w+|\\[Symbol\\.\\w+])\",\\s*\\d+,\\s*\\w+::(?!call)(\\w+)");
    /**
     * The kind, the name, or null for the names in {@code Method}, the owner of the member that runs, and the member.
     */
    private static final Pattern REGISTRATION = Pattern.compile(
            "\\b(method|getter|pure|numeric|defineMethod|defineGetter|defineTransparentMethod)\\(\\s*(?:\\w+(?:\\.class)?,\\s*)?"
                    + "(?:\"([^\"]+)\"|Method\\.(\\w+))(?:,\\s*\\d+)?,\\s*([\\w.]+?)(?:::|\\.)(\\w+)\\s*[,)]");

    @Test
    public void testBuiltinFunctions() throws IOException {
        List<String> found = new ArrayList<>();
        int count = 0;
        try (Stream<Path> files = Files.walk(Paths.get("src/main/java"))) {
            for (Path file : files.filter(path -> path.toString().endsWith(".java")).sorted().toList()) {
                String text = Files.readString(file, StandardCharsets.UTF_8);
                Matcher creation = CREATION.matcher(text);
                while (creation.find()) {
                    count++;
                    if (!normalize(creation.group(2)).equals(normalize(creation.group(1)))) {
                        found.add(file.getFileName() + ": " + creation.group(1) + " runs " + creation.group(2));
                    }
                }
                Matcher registration = REGISTRATION.matcher(text);
                while (file.getParent().endsWith("global") && registration.find()) {
                    if (registration.group(4).contains(".")) {
                        // The constant of an enum in the owner.
                        continue;
                    }
                    count++;
                    String name = normalize(
                            registration.group(2) != null ? registration.group(2) : registration.group(3));
                    String member = normalize(registration.group(5));
                    if (!member.equals(name)
                            && !(registration.group(1).endsWith("etter") && member.equals("get" + name))) {
                        found.add(file.getFileName() + ": " + name + " runs " + registration.group(5));
                    }
                }
            }
        }
        assertThat(found).isEmpty();
        assertThat(count).isGreaterThan(500);
    }

    private static String normalize(String name) {
        return name.replaceAll("[_.\\[\\]]", "").toLowerCase(Locale.ROOT);
    }
}
