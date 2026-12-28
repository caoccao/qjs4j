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

package com.caoccao.qjs4j.performance;

import com.caoccao.javet.interop.V8Host;
import com.caoccao.javet.interop.V8Runtime;
import com.caoccao.javet.interop.loader.JavetLibLoader;
import com.caoccao.javet.interop.options.V8RuntimeOptions;
import com.caoccao.javet.values.V8Value;
import com.caoccao.javet.values.primitive.V8ValueString;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSRuntime;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.JSValue;
import com.sun.management.OperatingSystemMXBean;

import java.io.IOException;
import java.io.InputStream;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.TimeUnit;

/**
 * Times the operations in {@code performance/common-operations.js} in QuickJS, qjs4j and V8 (Javet), checks that every
 * engine computed the same checksums, and writes the comparison as Markdown. {@code docs/performance.md} describes the
 * method and publishes the results.
 * <p>
 * Run with {@code ./gradlew commonOperationsBenchmark}, passing options with {@code --args="..."}:
 * <ul>
 * <li>{@code --engines=quickjs,qjs4j,v8}: the engines to run, in that order;</li>
 * <li>{@code --runs=N}: how many times to run every engine, 1 by default. The runs are interleaved, so a change in the
 * machine's load affects all engines alike, and each operation reports the median of its per-run medians;</li>
 * <li>{@code --quickjs=PATH}: the {@code qjs} binary, {@code ../quickjs/qjs} by default; QuickJS is skipped when it is
 * missing;</li>
 * <li>{@code --output=PATH}: the report, {@code build/reports/performance/common-operations.md} by default;</li>
 * <li>{@code --filter}, {@code --prewarm-ms}, {@code --warmup-ms}, {@code --sample-ms} and {@code --samples}: passed to
 * the harness.</li>
 * </ul>
 * QuickJS runs as a child process, so it pays no JVM cost. qjs4j and V8 run in this JVM one after the other, never at
 * the same time, each run in a new runtime.
 */
public final class CommonOperationsBenchmark {
    private static final String ENGINE_QJS4J = "qjs4j";
    private static final String ENGINE_QUICKJS = "QuickJS";
    private static final String ENGINE_V8 = "V8 (Javet)";
    private static final List<String> HARNESS_OPTIONS = List.of("filter", "prewarm-ms", "warmup-ms", "sample-ms",
            "samples");
    private static final String HARNESS_RESOURCE = "performance/common-operations.js";
    private static final long RESULT_TIMEOUT_MINUTES = 60;
    private static final List<String> RUNNER_OPTIONS = List.of("engines", "output", "quickjs", "runs");
    private static boolean v8FlagsSet;

    private CommonOperationsBenchmark() {
    }

    private static String camelCase(String option) {
        StringBuilder builder = new StringBuilder();
        boolean upper = false;
        for (char character : option.toCharArray()) {
            if (character == '-') {
                upper = true;
            } else {
                builder.append(upper ? Character.toUpperCase(character) : character);
                upper = false;
            }
        }
        return builder.toString();
    }

    private static EngineSummary combine(List<EngineRun> runs) {
        EngineRun first = runs.get(0);
        List<Measurement> measurements = new ArrayList<>();
        for (Result result : first.results()) {
            double[] medians = runs.stream().mapToDouble(run -> run.find(result).medianNanoseconds()).sorted()
                    .toArray();
            double[] sampleSpreads = runs.stream().map(run -> run.find(result)).mapToDouble(
                    measured -> (measured.maxNanoseconds() - measured.minNanoseconds()) / measured.medianNanoseconds())
                    .sorted().toArray();
            measurements.add(new Measurement(result.group(), result.name(), result.code(), median(medians),
                    median(sampleSpreads), medians[medians.length - 1] / medians[0] - 1));
        }
        Duration elapsed = runs.stream().map(EngineRun::elapsed).reduce(Duration.ZERO, Duration::plus);
        return new EngineSummary(first.engine(), first.version(), measurements, elapsed, runs.size());
    }

    private static String commandOutput(String... command) {
        try {
            Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
            if (!process.waitFor(30, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return "";
            }
            return output;
        } catch (IOException e) {
            return "";
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "";
        }
    }

    private static String cpuDescription() {
        String osName = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (osName.contains("mac")) {
            return commandOutput("sysctl", "-n", "machdep.cpu.brand_string");
        }
        if (osName.contains("linux")) {
            try {
                for (String line : Files.readAllLines(Path.of("/proc/cpuinfo"))) {
                    if (line.startsWith("model name")) {
                        return line.substring(line.indexOf(':') + 1).trim();
                    }
                }
            } catch (IOException e) {
                return "";
            }
        }
        return System.getenv().getOrDefault("PROCESSOR_IDENTIFIER", "");
    }

    private static String environment(Map<String, String> options, List<EngineSummary> summaries) {
        OperatingSystemMXBean operatingSystem = (OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
        String commit = commandOutput("git", "rev-parse", "--short", "HEAD");
        String dirty = commandOutput("git", "status", "--porcelain", "--untracked-files=no").isEmpty()
                ? ""
                : " (with local changes)";
        StringBuilder builder = new StringBuilder();
        builder.append("| Item | Value |\n|---|---|\n");
        builder.append("| Date | ")
                .append(ZonedDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm z"))).append(" |\n");
        builder.append("| CPU | ").append(cpuDescription()).append(", ")
                .append(Runtime.getRuntime().availableProcessors()).append(" logical processors |\n");
        builder.append("| Memory | ").append(operatingSystem.getTotalMemorySize() >> 30).append(" GB |\n");
        builder.append("| OS | ").append(System.getProperty("os.name")).append(' ')
                .append(System.getProperty("os.version")).append(" (").append(System.getProperty("os.arch"))
                .append(") |\n");
        builder.append("| JVM | ").append(System.getProperty("java.vm.vendor")).append(' ')
                .append(System.getProperty("java.vm.name")).append(' ')
                .append(System.getProperty("java.runtime.version")).append(" |\n");
        builder.append("| JVM options | `")
                .append(String.join(" ", ManagementFactory.getRuntimeMXBean().getInputArguments())).append("` |\n");
        builder.append("| qjs4j | ").append(System.getProperty("qjs4j.version", "unknown")).append(", commit ")
                .append(commit.isEmpty() ? "unknown" : commit).append(dirty).append(" |\n");
        builder.append("| Javet | ").append(JavetLibLoader.LIB_VERSION).append(" |\n");
        builder.append("| Harness | `").append(harnessSettings(options)).append("` |\n");
        builder.append("\n| Engine | Version | Runs | Run time |\n|---|---|--:|--:|\n");
        for (EngineSummary summary : summaries) {
            builder.append("| ").append(summary.engine()).append(" | ").append(summary.version()).append(" | ")
                    .append(summary.runs()).append(" | ").append(formatDuration(summary.elapsed())).append(" |\n");
        }
        return builder.toString();
    }

    private static String escapeCode(String code) {
        String escaped = code.replace("|", "\\|");
        return code.contains("`") ? "`` " + escaped + " ``" : "`" + escaped + "`";
    }

    private static Optional<EngineSummary> findEngine(List<EngineSummary> summaries, String engine) {
        return summaries.stream().filter(summary -> summary.engine().equals(engine)).findFirst();
    }

    private static String formatDuration(Duration duration) {
        long seconds = duration.toSeconds();
        return seconds >= 60 ? (seconds / 60) + " min " + (seconds % 60) + " s" : seconds + " s";
    }

    private static String formatNanoseconds(double nanoseconds) {
        if (nanoseconds >= 1e6) {
            return String.format(Locale.ROOT, "%.2f ms", nanoseconds / 1e6);
        }
        if (nanoseconds >= 1e3) {
            return String.format(Locale.ROOT, "%.2f µs", nanoseconds / 1e3);
        }
        if (nanoseconds >= 100) {
            return String.format(Locale.ROOT, "%.0f ns", nanoseconds);
        }
        if (nanoseconds >= 10) {
            return String.format(Locale.ROOT, "%.1f ns", nanoseconds);
        }
        return String.format(Locale.ROOT, "%.2f ns", nanoseconds);
    }

    private static String formatPercent(double fraction) {
        return String.format(Locale.ROOT, "%.1f%%", fraction * 100);
    }

    private static String formatRatio(double ratio) {
        if (ratio >= 100) {
            return String.format(Locale.ROOT, "%,.0f×", ratio);
        }
        return String.format(Locale.ROOT, ratio >= 10 ? "%.1f×" : "%.2f×", ratio);
    }

    private static String harnessConfig(Map<String, String> options) {
        StringBuilder builder = new StringBuilder("globalThis.benchmarkConfig = { tsv: false");
        for (String option : HARNESS_OPTIONS) {
            String value = options.get(option);
            if (value != null) {
                builder.append(", ").append(camelCase(option)).append(": ");
                if (option.equals("filter")) {
                    builder.append('\'').append(value.replace("\\", "\\\\").replace("'", "\\'")).append('\'');
                } else {
                    builder.append(Double.parseDouble(value));
                }
            }
        }
        return builder.append(" };").toString();
    }

    private static String harnessSettings(Map<String, String> options) {
        StringJoiner joiner = new StringJoiner(" ");
        joiner.add("--runs=" + options.getOrDefault("runs", "1"));
        joiner.add("--prewarm-ms=" + options.getOrDefault("prewarm-ms", "50"));
        joiner.add("--warmup-ms=" + options.getOrDefault("warmup-ms", "500"));
        joiner.add("--sample-ms=" + options.getOrDefault("sample-ms", "100"));
        joiner.add("--samples=" + options.getOrDefault("samples", "5"));
        if (options.containsKey("filter")) {
            joiner.add("--filter=" + options.get("filter"));
        }
        return joiner.toString();
    }

    public static void main(String[] args) throws Exception {
        Map<String, String> options = parseOptions(args);
        String harness;
        try (InputStream stream = CommonOperationsBenchmark.class.getClassLoader()
                .getResourceAsStream(HARNESS_RESOURCE)) {
            harness = new String(Objects.requireNonNull(stream, HARNESS_RESOURCE).readAllBytes(),
                    StandardCharsets.UTF_8);
        }
        Path quickJs = Path.of(options.getOrDefault("quickjs", "../quickjs/qjs"));
        List<String> engines = new ArrayList<>();
        for (String engine : options.getOrDefault("engines", "quickjs,qjs4j,v8").split(",")) {
            String name = engine.trim().toLowerCase(Locale.ROOT);
            if (!List.of("quickjs", "qjs4j", "v8").contains(name)) {
                throw new IllegalArgumentException("Unknown engine " + engine);
            }
            if (name.equals("quickjs") && !Files.isExecutable(quickJs)) {
                System.out.println("Skipping QuickJS: " + quickJs.toAbsolutePath() + " is not executable.");
            } else {
                engines.add(name);
            }
        }
        int runCount = Integer.parseInt(options.getOrDefault("runs", "1"));
        Map<String, List<EngineRun>> runsByEngine = new LinkedHashMap<>();
        for (int run = 1; run <= runCount; run++) {
            for (String engine : engines) {
                System.out.println("Run " + run + " of " + runCount + ": " + engine + " ...");
                EngineRun engineRun = switch (engine) {
                    case "quickjs" -> runQuickJs(quickJs, harness, options);
                    case "qjs4j" -> runQjs4j(harness, options);
                    default -> runV8(harness, options);
                };
                runsByEngine.computeIfAbsent(engineRun.engine(), key -> new ArrayList<>()).add(engineRun);
            }
        }
        List<String> mismatches = verifyChecksums(runsByEngine.values());
        List<EngineSummary> summaries = runsByEngine.values().stream().map(CommonOperationsBenchmark::combine).toList();
        String report = report(options, summaries, mismatches);
        Path output = Path.of(options.getOrDefault("output", "build/reports/performance/common-operations.md"));
        if (output.getParent() != null) {
            Files.createDirectories(output.getParent());
        }
        Files.writeString(output, report, StandardCharsets.UTF_8);
        System.out.println(report);
        System.out.println("Report written to " + output.toAbsolutePath());
        if (!mismatches.isEmpty()) {
            System.err.println("The engines computed different checksums; the timings above are not comparable.");
            System.exit(1);
        }
    }

    private static double median(double[] sorted) {
        int middle = sorted.length / 2;
        return sorted.length % 2 == 1 ? sorted[middle] : (sorted[middle - 1] + sorted[middle]) / 2;
    }

    private static Map<String, String> parseOptions(String[] args) {
        Map<String, String> options = new LinkedHashMap<>();
        for (String arg : args) {
            int separator = arg.indexOf('=');
            if (!arg.startsWith("--") || separator < 0) {
                throw new IllegalArgumentException("Expected --name=value, got " + arg);
            }
            String name = arg.substring(2, separator);
            if (!HARNESS_OPTIONS.contains(name) && !RUNNER_OPTIONS.contains(name)) {
                throw new IllegalArgumentException("Unknown option " + arg);
            }
            options.put(name, arg.substring(separator + 1));
        }
        return options;
    }

    private static List<Result> parseResults(String engine, String tsv) {
        List<Result> results = new ArrayList<>();
        for (String line : tsv.split("\n")) {
            String[] fields = line.split("\t", -1);
            if (fields.length == 7) {
                results.add(new Result(fields[0], fields[1], fields[2], Double.parseDouble(fields[3]),
                        Double.parseDouble(fields[4]), Double.parseDouble(fields[5]), fields[6]));
            }
        }
        if (results.isEmpty()) {
            throw new IllegalStateException(engine + " reported no results:\n" + tsv);
        }
        return results;
    }

    private static List<EngineSummary[]> ratioPairs(List<EngineSummary> summaries) {
        List<EngineSummary[]> pairs = new ArrayList<>();
        String[][] names = {{ENGINE_QJS4J, ENGINE_QUICKJS}, {ENGINE_QJS4J, ENGINE_V8}, {ENGINE_QUICKJS, ENGINE_V8}};
        for (String[] pair : names) {
            Optional<EngineSummary> numerator = findEngine(summaries, pair[0]);
            Optional<EngineSummary> denominator = findEngine(summaries, pair[1]);
            if (numerator.isPresent() && denominator.isPresent()) {
                pairs.add(new EngineSummary[]{numerator.get(), denominator.get()});
            }
        }
        return pairs;
    }

    private static String report(Map<String, String> options, List<EngineSummary> summaries, List<String> mismatches) {
        List<EngineSummary[]> columnPairs = ratioPairs(summaries).stream()
                .filter(pair -> pair[0].engine().equals(ENGINE_QJS4J)).toList();
        StringBuilder builder = new StringBuilder();
        builder.append("# Common operations\n\n");
        builder.append(environment(options, summaries));
        builder.append("\nMedian time per operation; lower is better. ");
        builder.append("The ratio columns divide qjs4j's time by the other engine's: below 1.00× qjs4j is faster.\n");
        String currentGroup = null;
        for (Measurement measurement : summaries.get(0).results()) {
            if (!measurement.group().equals(currentGroup)) {
                currentGroup = measurement.group();
                builder.append("\n### ").append(currentGroup).append("\n\n| Operation | Code |");
                for (EngineSummary summary : summaries) {
                    builder.append(' ').append(summary.engine()).append(" |");
                }
                for (EngineSummary[] pair : columnPairs) {
                    builder.append(" qjs4j ÷ ").append(shortName(pair[1].engine())).append(" |");
                }
                builder.append("\n|---|---|").append("--:|".repeat(summaries.size() + columnPairs.size())).append('\n');
            }
            builder.append("| ").append(measurement.name()).append(" | ").append(escapeCode(measurement.code()))
                    .append(" |");
            for (EngineSummary summary : summaries) {
                builder.append(' ').append(formatNanoseconds(summary.find(measurement).medianNanoseconds()))
                        .append(" |");
            }
            for (EngineSummary[] pair : columnPairs) {
                double ratio = pair[0].find(measurement).medianNanoseconds()
                        / pair[1].find(measurement).medianNanoseconds();
                builder.append(' ').append(formatRatio(ratio)).append(" |");
            }
            builder.append('\n');
        }
        builder.append(summary(summaries));
        if (!mismatches.isEmpty()) {
            builder.append("\n## Checksum mismatches\n\n");
            for (String mismatch : mismatches) {
                builder.append("- ").append(mismatch).append('\n');
            }
        }
        return builder.toString();
    }

    private static EngineRun runQjs4j(String harness, Map<String, String> options) {
        long start = System.nanoTime();
        try (JSRuntime runtime = new JSRuntime(); JSContext context = runtime.createContext()) {
            context.eval(harnessConfig(options));
            context.eval(harness, "common-operations.js", false);
            context.processMicrotasks();
            JSValue error = context.getGlobalObject().get("benchmarkError");
            if (error instanceof JSString) {
                throw new IllegalStateException("qjs4j failed: " + error);
            }
            JSValue result = context.getGlobalObject().get("benchmarkResult");
            if (!(result instanceof JSString)) {
                throw new IllegalStateException("qjs4j finished without a result");
            }
            return new EngineRun(ENGINE_QJS4J, System.getProperty("qjs4j.version", "unknown"),
                    parseResults(ENGINE_QJS4J, result.toString()), Duration.ofNanos(System.nanoTime() - start));
        }
    }

    private static EngineRun runQuickJs(Path quickJs, String harness, Map<String, String> options)
            throws IOException, InterruptedException {
        String version = commandOutput(quickJs.toString(), "-h").lines().findFirst().orElse("")
                .replace("QuickJS version ", "");
        Path script = Files.createTempFile("common-operations", ".js");
        try {
            Files.writeString(script, harness, StandardCharsets.UTF_8);
            List<String> command = new ArrayList<>(List.of(quickJs.toString(), script.toString(), "--tsv"));
            for (String option : HARNESS_OPTIONS) {
                if (options.containsKey(option)) {
                    command.add("--" + option + "=" + options.get(option));
                }
            }
            long start = System.nanoTime();
            Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (!process.waitFor(RESULT_TIMEOUT_MINUTES, TimeUnit.MINUTES) || process.exitValue() != 0) {
                process.destroyForcibly();
                throw new IllegalStateException("QuickJS failed:\n" + output);
            }
            return new EngineRun(ENGINE_QUICKJS, version, parseResults(ENGINE_QUICKJS, output),
                    Duration.ofNanos(System.nanoTime() - start));
        } finally {
            Files.deleteIfExists(script);
        }
    }

    private static EngineRun runV8(String harness, Map<String, String> options) throws Exception {
        // V8 reads its flags once, when the first runtime starts.
        Path icuDataFile = Path.of("icu/icudtl.dat").toAbsolutePath().normalize();
        if (!v8FlagsSet && Files.isRegularFile(icuDataFile)) {
            V8RuntimeOptions.V8_FLAGS.setIcuDataFile(icuDataFile.toString());
        }
        v8FlagsSet = true;
        long start = System.nanoTime();
        try (V8Runtime v8Runtime = V8Host.getV8I18nInstance().createV8Runtime()) {
            v8Runtime.getExecutor(harnessConfig(options)).executeVoid();
            v8Runtime.getExecutor(harness).setResourceName("common-operations.js").executeVoid();
            long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(RESULT_TIMEOUT_MINUTES);
            for (;;) {
                String error = v8String(v8Runtime, "benchmarkError");
                if (error != null) {
                    throw new IllegalStateException("V8 failed: " + error);
                }
                String result = v8String(v8Runtime, "benchmarkResult");
                if (result != null) {
                    return new EngineRun(ENGINE_V8, v8Runtime.getVersion(), parseResults(ENGINE_V8, result),
                            Duration.ofNanos(System.nanoTime() - start));
                }
                if (System.nanoTime() > deadline) {
                    throw new IllegalStateException("V8 did not finish within " + RESULT_TIMEOUT_MINUTES + " minutes");
                }
                v8Runtime.await();
            }
        }
    }

    private static String shortName(String engine) {
        return engine.equals(ENGINE_V8) ? "V8" : engine;
    }

    private static String summary(List<EngineSummary> summaries) {
        int operations = summaries.get(0).results().size();
        StringBuilder builder = new StringBuilder("\n## Summary\n\n");
        builder.append("Geometric mean of the per-operation time ratios over ").append(operations)
                .append(" operations:\n\n");
        builder.append("| Ratio | Geometric mean | Numerator faster in | Range |\n|---|--:|--:|--:|\n");
        for (EngineSummary[] pair : ratioPairs(summaries)) {
            double logSum = 0;
            double minimum = Double.MAX_VALUE;
            double maximum = 0;
            int faster = 0;
            for (Measurement measurement : pair[0].results()) {
                double ratio = measurement.medianNanoseconds() / pair[1].find(measurement).medianNanoseconds();
                logSum += Math.log(ratio);
                minimum = Math.min(minimum, ratio);
                maximum = Math.max(maximum, ratio);
                if (ratio < 1) {
                    faster++;
                }
            }
            builder.append("| ").append(shortName(pair[0].engine())).append(" ÷ ").append(shortName(pair[1].engine()))
                    .append(" | ").append(formatRatio(Math.exp(logSum / operations))).append(" | ").append(faster)
                    .append(" of ").append(operations).append(" | ").append(formatRatio(minimum)).append(" – ")
                    .append(formatRatio(maximum)).append(" |\n");
        }
        builder.append("\nVariation. Within a run: (max − min) ÷ median over its samples. ");
        builder.append("Between runs: largest ÷ smallest per-run median − 1.\n\n");
        builder.append("| Engine | Within a run, median | Between runs, median | Between runs, largest |\n");
        builder.append("|---|--:|--:|---|\n");
        for (EngineSummary summary : summaries) {
            double[] sampleSpreads = summary.results().stream().mapToDouble(Measurement::sampleSpread).sorted()
                    .toArray();
            double[] runSpreads = summary.results().stream().mapToDouble(Measurement::runSpread).sorted().toArray();
            Measurement widest = summary.results().stream().max(Comparator.comparingDouble(Measurement::runSpread))
                    .orElseThrow();
            builder.append("| ").append(summary.engine()).append(" | ").append(formatPercent(median(sampleSpreads)))
                    .append(" | ");
            if (summary.runs() > 1) {
                builder.append(formatPercent(median(runSpreads))).append(" | ")
                        .append(formatPercent(widest.runSpread())).append(" (").append(widest.group()).append(" / ")
                        .append(widest.name()).append(") |\n");
            } else {
                builder.append("— | — |\n");
            }
        }
        return builder.toString();
    }

    private static String v8String(V8Runtime v8Runtime, String name) throws Exception {
        try (V8Value value = v8Runtime.getGlobalObject().get(name)) {
            return value instanceof V8ValueString string ? string.getValue() : null;
        }
    }

    private static List<String> verifyChecksums(Collection<List<EngineRun>> runsByEngine) {
        List<EngineRun> runs = runsByEngine.stream().flatMap(List::stream).toList();
        List<String> mismatches = new ArrayList<>();
        for (Result result : runs.get(0).results()) {
            Set<String> checksums = new LinkedHashSet<>();
            StringJoiner detail = new StringJoiner(", ");
            for (EngineRun run : runs) {
                String checksum = run.find(result).checksum();
                checksums.add(checksum);
                detail.add(run.engine() + "=" + checksum);
            }
            if (checksums.size() > 1) {
                mismatches.add(result.group() + " / " + result.name() + ": " + detail);
            }
        }
        return mismatches;
    }

    /** One engine's results from one run of the harness. */
    private record EngineRun(String engine, String version, List<Result> results, Duration elapsed) {
        Result find(Result other) {
            for (Result result : results) {
                if (result.group().equals(other.group()) && result.name().equals(other.name())) {
                    return result;
                }
            }
            throw new IllegalStateException(engine + " has no result for " + other.group() + " / " + other.name());
        }
    }

    /** One engine's results combined over all of its runs. */
    private record EngineSummary(String engine, String version, List<Measurement> results, Duration elapsed, int runs) {
        Measurement find(Measurement other) {
            for (Measurement measurement : results) {
                if (measurement.group().equals(other.group()) && measurement.name().equals(other.name())) {
                    return measurement;
                }
            }
            throw new IllegalStateException(engine + " has no result for " + other.group() + " / " + other.name());
        }
    }

    /**
     * One operation over all runs of one engine: the median of the per-run medians, the median spread of the samples
     * within a run, and how far the per-run medians lie apart.
     */
    private record Measurement(String group, String name, String code, double medianNanoseconds, double sampleSpread,
            double runSpread) {
    }

    /** One operation in one run: the median, fastest and slowest sample in nanoseconds, and the checksum. */
    private record Result(String group, String name, String code, double medianNanoseconds, double minNanoseconds,
            double maxNanoseconds, String checksum) {
    }
}
