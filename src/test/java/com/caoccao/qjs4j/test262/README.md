# Test262 Runner for qjs4j

This directory contains the Test262 ECMAScript conformance test runner for qjs4j.

## Overview

[Test262](https://github.com/tc39/test262) is the official ECMAScript conformance test suite maintained by TC39. This
runner allows qjs4j to validate its ECMAScript compliance against thousands of official tests.

## Setup

Clone the test262 repository alongside qjs4j, at `../test262` relative to the project root, and check out the revision
that `test262-revision.txt` pins:

```bash
git clone https://github.com/tc39/test262.git ../test262
git -C ../test262 checkout "$(cat test262-revision.txt)"
```

The runner refuses any other revision and a checkout with local changes, because a count of passed tests means something
only for a known suite. Pass `-Ptest262AllowAnyRevision=true` to run against another one deliberately.

## Running Tests

| Task | Tests |
|---|---|
| `./gradlew test262` | all tests |
| `./gradlew test262Quick` | all but the slow ones: `RegExp`, `decodeURI`, `encodeURI` and `staging/sm/Date` |
| `./gradlew test262LongRunning` | the slow ones that the quick subset leaves out |
| `./gradlew test262Language` | all tests in `test/language` |

Run a single test file (useful for profiling/hotspot analysis):

```bash
./gradlew test262 --args="../test262 --quick --single test/staging/sm/Date/dst-offset-caching-3-of-8.js"
```

Override worker threads:

```bash
./gradlew test262Quick --args="../test262 --quick --threads 16"
```

### JUnit Integration

`Test262Test` offers the quick subset as dynamic JUnit tests, for a debugger in an IDE. Its factory is `@Disabled`, so
neither `./gradlew test` nor a `--tests` filter runs it. Remove the annotation locally to use it.

## Configuration

[Test262Config.java](Test262Config.java) decides what runs:

- **Unsupported features**: tests that need one of them are skipped and counted as such. `source-phase-imports` is the
  only one.
- **Path patterns**: files that a task does not select are not discovered, so no count includes them. All tasks leave out
  the `_FIXTURE.js` files, which are the modules that tests import.
- **Limits**: the time for asynchronous tests and the number of worker threads.

## Components

- **Test262Runner.java** - Main command-line runner
- **Test262Test.java** - JUnit integration for IDE/Gradle execution
- **Test262Parser.java** - Parses YAML frontmatter and JavaScript code
- **Test262Executor.java** - Executes tests with proper flag handling
- **Test262Reporter.java** - Tracks and reports results
- **Test262Config.java** - Configuration and feature filtering
- **HarnessLoader.java** - Loads test262 harness files (assert.js, sta.js)

## Test Execution

The runner handles all test262 features:

- **Async tests**: Uses `$DONE()` callback with timeout
- **Module tests**: Executes as ES6 modules
- **Strict mode**: Applies `"use strict"` when required
- **Negative tests**: Validates expected errors
- **Harness files**: Loads assert.js, sta.js, and other helpers

A file without flags runs twice, in sloppy and in strict mode, so there are more executions than files.

## Results

After execution, you'll see:

```
========================================
Test262 Results Summary
========================================
Total tests:   1000
Executed:      800
Passed:        640 (80.0%)
Failed:        150 (18.8%)
Timeout:       10 (1.2%)
Skipped:       200
```

Failed tests are listed with their error messages to help identify issues.

## Documentation

The design of the runner is described in
[docs/migration/TEST262_PLAN.md](../../../../../../../docs/migration/TEST262_PLAN.md).
