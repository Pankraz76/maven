# RCA: apache/maven#14176, reports fork lifecycle phases that already ran

**Status:** WIP analysis only, no fix on this branch.
**Issue:** https://github.com/apache/maven/issues/14176
**Date:** 2026-12-20
**Analysed:** `master` [`bff9e8e`](https://github.com/apache/maven/commit/bff9e8e4772e2fd44b7e011ac7627cca8c5ab9f6),
`maven-3.10.x` [`4e65fca`](https://github.com/apache/maven/commit/4e65fca94c61d265b6e3b76e876efe0ecb3ef78b),
`maven-reporting-exec` [`f689ecb`](https://github.com/apache/maven-reporting-exec/commit/f689ecb809a6a61a0878e9e05207b4512760d912)
**Run with:** Maven 3.10.2 and a 4.2.0-SNAPSHOT built from `bff9e8e`, JDK 21.0.13.1, macOS arm64

## 1. Summary

- **The bug is real.** `mvn clean test site` runs `resources` and `compile` three times, and `testResources`, `testCompile`
  and `surefire:test` twice, on both 3.10.2 and master.
- **Root cause.** `calculateForkedExecutions` is asked "what must be forked?" without being told what has already
  completed, and core keeps no such record. The empty `HashSet` the issue points at is where this shows, not the whole
  cause.
- **The proposal should not be implemented as written.** It removes the repeats, but in a prototype it broke four of
  four other builds: one fails to compile, three succeed with a goal, test results or classes missing. It stores the
  wrong fact (goal *planned*) under the wrong key (goal ID only).
- **Master already has that flaw.** The internal skip logic the proposal wants to extend silently drops a goal
  execution that never ran (section 4). That is a separate bug and should be fixed first.
- **Recommendation.** Reuse only executions that *completed*, matched on goal, execution ID, configuration and project
  instance. Open PR [#14231](https://github.com/apache/maven/pull/14231) does this, since `65d3ffbd9e` in both builders
  (tests in section 8). Users can avoid the repeats today with the no-fork report goals (section 7).

## 2. Symptom, reproduced

`repro/issue-case`, `mvn clean test site`, default report sets of maven-javadoc-plugin 3.11.2 and
maven-surefire-report-plugin 3.5.3. Goal invocations:

| Goal | Main build | `test-javadoc` fork | `surefire-report` fork | Total |
|---|---|---|---|---|
| `resources:resources` | 1 | 1 | 1 | **3** |
| `compiler:compile` | 1 | 1 | 1 | **3** |
| `resources:testResources` | 1 | | 1 | **2** |
| `compiler:testCompile` | 1 | | 1 | **2** |
| `surefire:test` | 1 | | 1 | **2** |

The counts are the same on 3.10.2 and master.

**Impact is smaller than the counts suggest.** The *tests* do not run twice: the second `surefire:test` logs `Skipping
execution of surefire because it has already been run for this configuration`. In six offline runs each on this tiny project,
the median wall time was 8.6 s on master and 8.6 s with the repeats removed, so no difference above the noise. The cost
matters for goals that do not skip themselves (code generators, antrun, exec) and on large modules; that was not measured.

## 3. Root cause

1. `maven-reporting-exec` handles each report separately: it calls `calculateForkedExecutions` and then
   `executeForkedExecutions`
   ([DefaultMavenReportExecutor L357-L379](https://github.com/apache/maven-reporting-exec/blob/f689ecb809a6a61a0878e9e05207b4512760d912/src/main/java/org/apache/maven/reporting/exec/DefaultMavenReportExecutor.java#L357-L379)).
2. The public method starts from an empty set
   ([master L347-L352](https://github.com/apache/maven/blob/bff9e8e4772e2fd44b7e011ac7627cca8c5ab9f6/impl/maven-core/src/main/java/org/apache/maven/lifecycle/internal/DefaultLifecycleExecutionPlanCalculator.java#L347-L352),
   [3.10.x L300](https://github.com/apache/maven/blob/4e65fca94c61d265b6e3b76e876efe0ecb3ef78b/maven-core/src/main/java/org/apache/maven/lifecycle/internal/DefaultLifecycleExecutionPlanCalculator.java#L300)),
   so every goal bound up to the forked phase goes into the fork.
3. On master, only the internal path fills that set, from the goals of the plan being set up
   ([L147-L170](https://github.com/apache/maven/blob/bff9e8e4772e2fd44b7e011ac7627cca8c5ab9f6/impl/maven-core/src/main/java/org/apache/maven/lifecycle/internal/DefaultLifecycleExecutionPlanCalculator.java#L147-L170)).
   It is a local variable, gone once the plan is built.
4. **Underlying cause:** nothing in the session records which executions *completed*, on which project and with which
   configuration. The caller cannot supply this, and core cannot look it up.

Why it stayed hidden: the skip logic was added for plugins bound to or called in the main plan (MNG-6566, 2020,
[`d8c2cc7`](https://github.com/apache/maven/commit/d8c2cc7e4ae8e1c82be49aa264f0a0ae026b1f5a)). Its integration test covers
a direct goal call and a phase binding, not the public API.

**Confidence: high.** Reproduced on both lines, traced in the code, and the repeats disappear when the record is added.

### The issue's statements, checked

| Statement | Verdict |
|---|---|
| The public API starts with an empty set | **Confirmed** on both lines |
| `resources`/`compile` run three times, the test goals twice | **Confirmed** as goal invocations with the default report sets. The tests themselves run once |
| On 3.10.x the set is only for cycle detection | **Confirmed**: entries are added and removed again ([L317, L341](https://github.com/apache/maven/blob/4e65fca94c61d265b6e3b76e876efe0ecb3ef78b/maven-core/src/main/java/org/apache/maven/lifecycle/internal/DefaultLifecycleExecutionPlanCalculator.java#L317-L341)) |
| "Every report forks the phases it needs again" | **Mostly**: on master a fork with nothing to run is dropped, so `javadoc` (`generate-sources`) forks nothing here |
| `alreadyPlannedExecutions` was introduced for MNG-7163 | **Contradicted**: it was MNG-6566. MNG-7163 ([#8291](https://github.com/apache/maven/issues/8291)) is the still open multi-module gap of that fix |
| Callers would get "the same skipping behaviour core already gets internally", alike on 3.10.x, 4.0.x and master | **Contradicted for 3.10.x**: its internal path passes an empty set too ([L171](https://github.com/apache/maven/blob/4e65fca94c61d265b6e3b76e876efe0ecb3ef78b/maven-core/src/main/java/org/apache/maven/lifecycle/internal/DefaultLifecycleExecutionPlanCalculator.java#L171)), so there is no such behaviour to share |

## 4. Related bug already in master: an execution that never ran is skipped

Filed as [#14366](https://github.com/apache/maven/issues/14366).

The skip check compares `MojoDescriptor.getId()`, which is plugin, version and goal, without the execution ID
([L431-L432](https://github.com/apache/maven/blob/bff9e8e4772e2fd44b7e011ac7627cca8c5ab9f6/impl/maven-core/src/main/java/org/apache/maven/lifecycle/internal/DefaultLifecycleExecutionPlanCalculator.java#L431-L432)).
Two executions of one goal therefore count as the same thing.

`repro/second-execution` binds `antrun:run` twice: `early` in `generate-sources`, `late` in `generate-test-resources`.

```
mvn compile org.apache.maven.plugins:maven-surefire-report-plugin:3.5.3:report
```

| | `early` | `late` |
|---|---|---|
| 3.10.2 | runs twice | runs |
| master | runs once | **never runs, no warning, BUILD SUCCESS** |

With `-b concurrent`, master skips `late` as well; the cause there was not traced.

The same would hit `exec:java`, code generators or any other goal bound twice. `mvn compile site` is correct today only
*because* the public API does not use this logic.

## 5. Review of the proposal

The proposal: (1) store the plan's goal IDs in session data when `setupMojoExecutions` runs, and add each forked goal's ID
when it executes; (2) start the public method from that set; (3) keep the signature, same behaviour on all lines.

**Pros**

- Fixes the reported case completely: no repeated goal after `site` starts.
- Small, with no API change. `maven-reporting-exec` and the site plugin benefit without a release.
- Puts the fix in core, where the knowledge belongs, not in each caller.

**Cons**, measured with a prototype of steps 1 and 2 on master:

| # | Build | Master today | With the proposal | Why |
|---|---|---|---|---|
| 1 | `second-execution`: `mvn compile site` | `late` runs | **`late` never runs**, BUILD SUCCESS | Goal ID ignores the execution ID (section 4) |
| 2 | `generated-sources`: `mvn site` | succeeds | **BUILD FAILURE**, `cannot find symbol class G` | Each fork works on a *clone* of the project ([MojoExecutor L558](https://github.com/apache/maven/blob/bff9e8e4772e2fd44b7e011ac7627cca8c5ab9f6/impl/maven-core/src/main/java/org/apache/maven/lifecycle/internal/MojoExecutor.java#L558)). The source root added in the first fork is gone in the second, but `add-source` counts as done |
| 3 | `two-reports`: `mvn site test` | report lists `ATest` | **report without `ATest`**, BUILD SUCCESS | `test` is *planned* but has not run when the report needs it |
| 4 | `two-reports`: `mvn test clean site` | `target/classes` is there | **`target/classes` missing**, BUILD SUCCESS | `clean` removed the output, the stored ID stays |

Also:

- **Concurrent builder (`-b concurrent`):** it builds its own plan and never calls `setupMojoExecutions`
  ([BuildPlanExecutor L1399](https://github.com/apache/maven/blob/bff9e8e4772e2fd44b7e011ac7627cca8c5ab9f6/impl/maven-core/src/main/java/org/apache/maven/lifecycle/internal/concurrent/BuildPlanExecutor.java#L1399)).
  The main plan is not recorded: 5 of 7 repeated goals remain.
- **Instrumenting reports** (coverage tools that fork their own lifecycle) run `surefire:test` with a different
  configuration. The goal ID is the same, so that run would be skipped. From reading the code, not run.
- **3.10.x:** this would be new behaviour in a maintenance line, not an alignment.

**Verdict: right place, wrong design.** Certain for cases 1 to 4, which are measured. Three of them leave a green build
with wrong output, which is worse than the repeated work they save.

## 6. Options compared

This compares PR #14231 as it was at `dee5763ef8`. Its next commit, `65d3ffbd9e`, removed the phase from the key;
section 8 has the results for it.

The **alternative** records an execution when it *succeeds*, through the existing `MojoExecutionListener`, per project
instance. The public method then drops from the *start* of a fork each execution with the same goal, execution ID and
configuration. At the first one that differs, the rest of the fork stays. `clean` empties the record.

| | Proposal | PR #14231 | Alternative (prototype) |
|---|---|---|---|
| Stores | planned goals | completed executions | completed executions |
| Matches on | goal | goal, execution ID, **phase**, configuration | goal, execution ID, configuration |
| Recorded in | calculator and `MojoExecutor` | `MojoExecutor` | existing listener |
| Goals repeated after `site` starts (7 on master) | **0** | 1 | 1 |
| Same with `-b concurrent` (7 on master) | 5 | **7, no effect** | **1** |
| Case 1, second execution | lost | correct | correct |
| Case 2, generated sources | build fails | correct | correct |
| Case 3, `site test` | results missing | correct | correct |
| Case 4, `test clean site` | classes missing | correct | correct |

The one remaining goal is `surefire:test`: the report's `[surefire]` lifecycle changes its configuration, so it is kept on
purpose, and surefire then skips itself.

**Why PR #14231 has no effect in the concurrent builder:** its key contains the phase name. The fork asks for
phase `after:resources`, but the concurrent builder recorded `resources:resources` under `process-resources`. The first lookup
misses, so the whole fork is kept. Dropping the phase from the key is enough: the PR then repeats one goal in both builders,
like the alternative. Reported to the author in
[a comment on the PR](https://github.com/apache/maven/pull/14231#issuecomment-7887568794).

**Why the listener:** `DefaultBuildPluginManager` calls it after every successful goal, in both builders
([L247](https://github.com/apache/maven/blob/bff9e8e4772e2fd44b7e011ac7627cca8c5ab9f6/impl/maven-core/src/main/java/org/apache/maven/plugin/DefaultBuildPluginManager.java#L247))
and on 3.10.x too. No change to `MojoExecutor` is needed.

**Pros of the alternative:** correct in all four cases, works in both builders, reuses an existing hook, keeps the API.

**Cons and limits:**

- `mvn site` alone still repeats goals between reports, because each fork's project clone is discarded. Safe, not optimal.
- More code than the proposal, and it compares configurations.
- The prototype lacks one safeguard that PR #14231 has: forgetting the record when a fork with its own lifecycle may
  have changed shared output. A real fix needs it.
- `MojoExecutionListener` is documented as work in progress. That is acceptable inside core.

**Rejected:** doing it in `maven-reporting-exec`
([PR 194](https://github.com/apache/maven-reporting-exec/pull/194), closed without merge). It has to guess the main plan
from the command line, uses the goal ID alone, and helps only one caller.

## 7. Recommendation

1. **Now, no core change:** where `test` is part of the build anyway, use the no-fork reports. `repro/no-fork-reports`
   repeats no goal on 3.10.2 or master, and the site still has the test results and both Javadoc sets.
   Limit: `mvn site` alone then has no test results.

   ```xml
   <report>javadoc-no-fork</report> <report>test-javadoc-no-fork</report>   <!-- maven-javadoc-plugin -->
   <report>report-only</report>                                             <!-- maven-surefire-report-plugin -->
   ```
2. **First fix, [#14366](https://github.com/apache/maven/issues/14366):** match on goal *and* execution ID in master's internal check (section 4). It loses work
   silently, so it matters more than the repeats.
3. **Then #14176:** build on PR #14231 rather than start a competing one. The phase is out of the key and a
   `-b concurrent` test is in since `65d3ffbd9e`. The listener stays an optional simplification.
4. **3.10.x:** leave it alone and point to the no-fork reports.

### Acceptance cases for any fix

- `clean test site`: nothing before `surefire:test` repeats, in both builders.
- Cases 1 to 4 of section 5 behave as on master today.
- A report with an instrumenting lifecycle still runs its own tests.
- A failed goal is never treated as completed.

## 8. Remaining tests, PR #14231 at `65d3ffbd9e`

Asked for in [the issue](https://github.com/apache/maven/issues/14176#issuecomment-7888773290). Compared with the PR's own
merge base `f091185ff5`, so every difference comes from the PR.

Goals repeated (base → PR). All 48 builds succeeded on both versions, and each test class ran once.

| Build | Default builder | `-b concurrent` |
|---|---|---|
| `issue-case`: `clean test site` | 7 → 1 | 7 → 1 |
| `second-execution`: `compile site` | 1 → 0, `late` runs | 1 → 0, `late` runs |
| `generated-sources`: `site` | 1 → 1, compiles | 1 → 1, compiles |
| `issue-case`: `site test` | 7 → 7, results in the report | 7 → 7, results in the report |
| `issue-case`: `test clean site` | 7 → 7, classes present | 7 → 1, see below |
| `multi-module`: `clean test site` | 14 → 2 | 14 → 2 |
| the same with `-T 4` | 14 → 2 | 14 → 2 |
| `multi-module`: `-Paggregate clean test site` | 26 → 14 | 26 → 4 |
| the same with `-T 4` | 26 → 14 | 26 → 5 (depends on timing) |
| `instrumented`: `clean test site` | 18 → 10 | 18 → 10 |
| `instrumented`: `clean site` | 12 → 12 | 12 → 12 |

- **Parallel builds repeated:** `multi-module` with `-T 4` 5 times, with `-b concurrent -T 4` 12 times, and the same with
  `-Paggregate` 12 times, on both versions. Every run succeeded with all classes, test results and Javadoc pages.
- **Instrumented lifecycle:** the PR runs the plain goal again after the instrumented fork, as master does, so no report
  reuses instrumented output.
- **Aggregators:** with the default builder the parent's site runs before the modules and their `clean`, so those
  14 repeats are needed.
- **`-b concurrent test clean site`** runs `clean` last and leaves no `target/`. The base version does the same, so it is
  not caused by the PR.

**Maven's own tests:** the full `Java CI` workflow on master `bff9e8e` plus the PR,
[run 50645591398](https://github.com/Pankraz76/maven/actions/runs/50645591398), branch `WIP-ci-14231` (the PR and a
one-line CI trigger, not for merging). All jobs are green on the second attempt: Linux, macOS and Windows with JDK 17, 25
and 27, and Linux with 28-ea. Each integration job runs 1183 tests, including the PR's own `MavenITgh14176ReportForkTest`
with its `-b concurrent` case.

In the first attempt, five macOS jobs never got a runner, and one test failed on Windows with JDK 25:
`MavenITmng5102MixinsTest.testWithPath`, "groupId cannot be null". That is the known intermittent failure
[#14297](https://github.com/apache/maven/issues/14297), also seen on master. The re-run passed.

### Still not verified

- The time saved on a large project.
- `maven-4.0.x` was not built. It contains the MNG-6566 commit, so section 4 should apply.

## 9. Reproduce

Run in the named folder below `repro/`:

| Folder | Command | Look for |
|---|---|---|
| `issue-case` | `mvn clean test site` | goals listed after `site:site` |
| `second-execution` | `mvn compile org.apache.maven.plugins:maven-surefire-report-plugin:3.5.3:report` | `RAN late`, missing on master |
| `second-execution` | `mvn compile site` | `RAN late` |
| `generated-sources` | `mvn site` | BUILD SUCCESS |
| `two-reports` | `mvn site test` | `ATest` in `target/site/surefire.html` |
| `two-reports` | `mvn test clean site` | `target/classes/A.class` |
| `no-fork-reports` | `mvn clean test site` | no goal after `site:site` |
| `multi-module` | `mvn clean test site`, also with `-T 4`, `-b concurrent`, `-Paggregate` | goals listed after each `site:site` |
| `instrumented` | `mvn install` in `plugin`, then `mvn clean test site` in `project` | `MARK plain` after `MARK instrumented` |
