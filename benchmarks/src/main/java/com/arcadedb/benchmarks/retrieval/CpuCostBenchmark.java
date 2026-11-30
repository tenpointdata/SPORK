/*
 * Copyright © 2021-present Arcade Data Ltd (info@arcadedata.com)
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
 *
 * SPDX-FileCopyrightText: 2021-present Arcade Data Ltd (info@arcadedata.com)
 * SPDX-License-Identifier: Apache-2.0
 */
package com.arcadedb.benchmarks.retrieval;

import com.arcadedb.database.Database;
import com.arcadedb.database.DatabaseFactory;
import com.arcadedb.serializer.json.JSONArray;
import com.arcadedb.serializer.json.JSONObject;
import com.sun.management.OperatingSystemMXBean;
import com.sun.management.ThreadMXBean;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.lang.management.CompilationMXBean;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The contention-robust leg: what each query COSTS (CPU time and bytes allocated) rather than how long it takes. Latency on a
 * shared machine moves with whatever else runs on it; the CPU a query burns and the bytes it allocates move much less, so two
 * engine builds can be compared on a busy machine by their cost per query.
 * <p>
 * One query thread (this one), one query at a time: for each selected query, {@code cpuWarmup} executions (JIT), then
 * {@code cpuMeasured} executions over the measured parameter list twice. The first pass loads into ArcadeDB's page cache (empty in
 * every JVM) the pages those parameters touch, so it measures page loading as much as the query; the second pass over the very
 * same parameters is the headline. The first pass is reported too, in its own table, so the I/O share stays visible;
 * {@code cpuPrewarm=false} skips it and measures a single, cold pass. The parameters are drawn up front by
 * {@link QueryMix.ParamSampler}, one sampler per query seeded from {@code cpuSeed} and the query's parameter family
 * ({@link #paramFamily}), so every engine build and every root sees the same parameter sequence, and {@code vectorKnn20Ivf} sees
 * {@code vectorKnn20}'s vectors. The measured loop allocates nothing but what the query does. Per execution it records:
 * <ul>
 *   <li>wall time;</li>
 *   <li>process CPU time ({@code OperatingSystemMXBean.getProcessCpuTime}): includes the work the engine forks to its own pools
 *   (parallel vector search, parallel scans), and also GC, JIT and every other JVM thread;</li>
 *   <li>the query thread's CPU time ({@code ThreadMXBean.getCurrentThreadCpuTime}), and process minus thread ("off-thread");</li>
 *   <li>the query thread's allocated bytes ({@code getCurrentThreadAllocatedBytes});</li>
 *   <li>the JVM-wide allocated bytes ({@code getTotalThreadAllocatedBytes}, every thread including the engine's pools), unless
 *   {@code cpuJvmAlloc=false};</li>
 *   <li>the rows returned, every row drained as the embedded leg does ({@link QueryMix#execute}).</li>
 * </ul>
 * and reports median, p90, p99 and mean of each, plus the GC events and JIT time of the measured block, as
 * {@code <results>/cpucost-<engineLabel>-<records>[-ivf]-<cpuRun>.json|md}, never over an existing file ({@code cpuRun} defaults
 * to the start time, so repeated legs with one label keep every run). The first row ({@code (overhead)}) is the measurement
 * itself around no query.
 * <p>
 * Knobs: {@code root}, {@code results}, {@code queries} (default the nine queries both harnesses share, {@link #COMMON_QUERIES}),
 * {@code cpuWarmup} (50), {@code cpuMeasured} (300), {@code cpuPrewarm} (true), {@code cpuSeed} (7919), {@code cpuJvmAlloc}
 * (true), {@code cpuRun} (the UTC start time), {@code engineLabel} (arcadedb). With {@code ivf=true} the default adds {@link #IVF_QUERIES}: the queries of the IVF group run against the IVF root,
 * the others against the dataset, one database open at a time.
 */
public final class CpuCostBenchmark {
  /** The nine queries every version of the harness has, in mix order: the A/B comparison set. */
  public static final String COMMON_QUERIES = "identLookup,pivot1Hop,pivot2Hop,structured,feed24h,geoRadius14d,fulltextTop20,vectorKnn20,hydrate200";
  /** Added to {@link #COMMON_QUERIES} with {@code ivf=true}: the filtered graph kNN and both IVF queries. */
  public static final String IVF_QUERIES    = "vectorKnn20State14d,vectorKnn20Ivf,vectorKnn20IvfState14d";
  static final        String OVERHEAD       = "(overhead)";
  /** The pass of a {@link QueryCost}: the headline (the second pass over the parameters, or the only one without prewarm). */
  static final        String MEASURED_PASS  = "measured";
  /** The pass of a {@link QueryCost}: the first pass over the measured parameters, which fills the page cache. */
  static final        String FIRST_PASS     = "first";

  private static final DateTimeFormatter RUN_TAG = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);

  private static final ThreadMXBean          THREADS = (ThreadMXBean) ManagementFactory.getThreadMXBean();
  private static final OperatingSystemMXBean OS      = (OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();

  private CpuCostBenchmark() {
  }

  /**
   * The loop's shape: warm-up and measured executions per query, the sampler seed, whether to read the JVM-wide bytes, and
   * whether a first pass over the measured parameters fills the page cache before the headline pass.
   */
  public record Settings(int warmup, int measured, long seed, boolean jvmAlloc, boolean prewarm) {
    public static Settings fromProperties() {
      return new Settings(BenchProps.intValue("cpuWarmup", 50), BenchProps.intValue("cpuMeasured", 300),
          BenchProps.longValue("cpuSeed", 7919L), BenchProps.bool("cpuJvmAlloc", true), BenchProps.bool("cpuPrewarm", true));
    }
  }

  /** Nearest-rank median, p90, p99 and the mean of one metric over the measured executions, in the metric's unit. */
  public record Summary(long median, long p90, long p99, double mean) {
    static Summary of(final LatencyStats stats) {
      return new Summary(stats.percentileNanos(50), stats.percentileNanos(90), stats.percentileNanos(99), stats.meanNanos());
    }

    JSONObject toJson() {
      return new JSONObject().put("median", median).put("p90", p90).put("p99", p99).put("mean", mean);
    }
  }

  /**
   * One query's cost over one pass ({@link #MEASURED_PASS} or {@link #FIRST_PASS}). Times in nanoseconds, allocations in bytes;
   * {@code jvmAllocBytes} is null when not measured.
   */
  public record QueryCost(String query, String root, String pass, int n, Summary wallNs, Summary processCpuNs, Summary threadCpuNs,
                          Summary offThreadCpuNs, Summary threadAllocBytes, Summary jvmAllocBytes, Summary rows, long rowsTotal,
                          long gcEvents, long gcMs, JSONObject gcByCollector, long jitMs) {
  }

  /** The headline cost of one query and, with prewarm, its first pass over the same parameters (else null). */
  public record Measured(QueryCost measured, QueryCost firstPass) {
  }

  public static void main(final String[] args) throws IOException {
    final Settings settings = Settings.fromProperties();
    final List<QueryMix.Query> queries = selectedQueries();
    final String label = BenchProps.string("engineLabel", "arcadedb");
    System.out.println("Hardware: " + BenchReport.hardwareLine());
    final JSONObject report = run(sourceRoot(), ivfEnabled() ? ivfRoot() : null, queries, settings, label);
    final Path results = BenchProps.results();
    final String baseName = baseName(report, ivfEnabled(), BenchProps.string("cpuRun", ""));
    write(report, results, baseName);
    System.out.println(toMarkdown(report));
    System.out.println("Written " + results.resolve(baseName + ".json") + " and .md");
  }

  /**
   * {@code cpucost-<engineLabel>-<records>[-ivf]-<run>}, {@code run} defaulting to the report's UTC start time: every leg of an
   * A, B, A, B sequence gets its own files even when two legs share a label.
   */
  static String baseName(final JSONObject report, final boolean ivf, final String run) {
    final String tag = run == null || run.isBlank() ? RUN_TAG.format(Instant.parse(report.getString("startedAt"))) : run.trim();
    return "cpucost-" + report.getString("engineLabel") + "-" + report.getLong("records") + (ivf ? "-ivf" : "") + "-" + tag;
  }

  /** The ids of {@code queries}, else {@link #COMMON_QUERIES} (plus {@link #IVF_QUERIES} with {@code ivf=true}). */
  static List<QueryMix.Query> selectedQueries() {
    final String named = BenchProps.string("queries", "");
    final String ids = !named.isEmpty() ? named : ivfEnabled() ? COMMON_QUERIES + "," + IVF_QUERIES : COMMON_QUERIES;
    final List<QueryMix.Query> queries = new ArrayList<>();
    for (final String id : ids.split(","))
      queries.add(QueryMix.Query.byId(id.trim()));
    return queries;
  }

  /**
   * Measures {@code queries}: those of the IVF group against {@code ivfRoot} (required when there are any), the others against
   * {@code root}, each root opened once and closed before the next. Returns the report {@link #write} and {@link #toMarkdown}
   * take.
   */
  public static JSONObject run(final Path root, final Path ivfRoot, final List<QueryMix.Query> queries, final Settings settings,
      final String label) throws IOException {
    if (settings.measured() < 1 || settings.warmup() < 0)
      throw new IllegalArgumentException("cpuMeasured must be at least 1 and cpuWarmup at least 0, were " + settings);
    if (!THREADS.isCurrentThreadCpuTimeSupported() || !THREADS.isThreadAllocatedMemorySupported())
      throw new IllegalStateException("this JVM measures neither thread CPU time nor thread allocation");
    THREADS.setThreadCpuTimeEnabled(true);
    THREADS.setThreadAllocatedMemoryEnabled(true);

    final List<QueryMix.Query> onRoot = new ArrayList<>(), onIvf = new ArrayList<>();
    for (final QueryMix.Query q : queries)
      (onIvfRoot(q) ? onIvf : onRoot).add(q);
    if (!onIvf.isEmpty() && ivfRoot == null)
      throw new IllegalArgumentException(onIvf + " need the IVF root: pass -D" + BenchProps.PREFIX + "ivf=true");

    final DatasetManifest manifest = DatasetManifest.read(root);
    final boolean jvmAlloc = settings.jvmAlloc() && jvmAllocAvailable();
    final JSONObject report = new JSONObject();
    report.put("engineLabel", label);
    report.put("records", manifest.records);
    report.put("datasetSeed", manifest.seed);
    report.put("cpuSeed", settings.seed());
    report.put("warmup", settings.warmup());
    report.put("measured", settings.measured());
    report.put("prewarm", settings.prewarm());
    report.put("jvmAlloc", jvmAlloc);
    report.put("root", root.toAbsolutePath().toString());
    if (!onIvf.isEmpty())
      report.put("ivfRoot", ivfRoot.toAbsolutePath().toString());
    report.put("hardware", BenchReport.hardwareLine());
    report.put("jvmArgs", new JSONArray(ManagementFactory.getRuntimeMXBean().getInputArguments()));
    report.put("startedAt", Instant.now().toString());
    report.put("loadAverageStart", OS.getSystemLoadAverage());

    final List<Measured> costs = new ArrayList<>();
    costs.add(measure(null, null, List.of(),
        new Settings(settings.warmup(), Math.max(settings.measured(), 1_000), 0L, jvmAlloc, false), "-"));
    if (!onRoot.isEmpty())
      costs.addAll(measureRoot(root, onRoot, settings, jvmAlloc, "dataset"));
    if (!onIvf.isEmpty())
      costs.addAll(measureRoot(ivfRoot, onIvf, settings, jvmAlloc, "ivf"));

    report.put("loadAverageEnd", OS.getSystemLoadAverage());
    final JSONArray rows = new JSONArray(), firstPasses = new JSONArray();
    for (final Measured c : costs) {
      rows.put(toJson(c.measured()));
      if (c.firstPass() != null)
        firstPasses.put(toJson(c.firstPass()));
    }
    report.put("queries", rows);
    if (settings.prewarm())
      report.put("firstPass", firstPasses);
    return report;
  }

  private static List<Measured> measureRoot(final Path root, final List<QueryMix.Query> queries, final Settings settings,
      final boolean jvmAlloc, final String rootLabel) throws IOException {
    final QueryMix.Tables tables = new QueryMix.Tables(DatasetManifest.read(root));
    final Settings effective = new Settings(settings.warmup(), settings.measured(), settings.seed(), jvmAlloc, settings.prewarm());
    final List<Measured> costs = new ArrayList<>(queries.size());
    try (final Database database = new DatabaseFactory(DatasetManifest.databasePath(root).toString()).open()) {
      ReconSchema.warmVectorIndex(database);
      for (final QueryMix.Query query : queries) {
        final Measured cost = measure(database, query, draw(tables, database, query, settings.seed(),
            settings.warmup() + settings.measured()), effective, rootLabel);
        if (cost.firstPass() != null)
          print(cost.firstPass());
        print(cost.measured());
        costs.add(cost);
      }
    }
    return costs;
  }

  private static void print(final QueryCost cost) {
    System.out.printf(Locale.ROOT,
        "%-24s %-8s n=%d rows/q=%d wall p50=%s ms thread CPU p50=%s ms process CPU p50=%s ms alloc p50=%s%n", cost.query(),
        cost.pass(), cost.n(), cost.rows().median(), BenchReport.ms(cost.wallNs().median() / 1_000.0),
        BenchReport.ms(cost.threadCpuNs().median() / 1_000.0), BenchReport.ms(cost.processCpuNs().median() / 1_000.0),
        bytes(cost.threadAllocBytes().median()));
  }

  /**
   * The parameters of {@code count} executions of {@code query}, as {@link QueryMix.ParamSampler} draws them from
   * {@link #samplerSeed}: the same list on every engine build and every root.
   */
  static List<Map<String, Object>> draw(final QueryMix.Tables tables, final Database database, final QueryMix.Query query,
      final long seed, final int count) {
    final QueryMix.ParamSampler sampler = new QueryMix.ParamSampler(tables, samplerSeed(seed, query), database);
    final List<Map<String, Object>> params = new ArrayList<>(count);
    for (int i = 0; i < count; i++)
      params.add(sampler.params(query));
    return params;
  }

  /** One sampler per query, seeded by the run seed and the query's {@link #paramFamily}, so the selection does not shift it. */
  static long samplerSeed(final long seed, final QueryMix.Query query) {
    return seed * 1_000_003L + paramFamily(query).hashCode();
  }

  /** The id without {@code Ivf}: an IVF query draws the very parameters of its graph-index twin. */
  static String paramFamily(final QueryMix.Query query) {
    return query.id.replace("Ivf", "");
  }

  /**
   * Runs {@code settings.warmup()} executions over {@code params[0..warmup)}, then measures {@code settings.measured()} over
   * {@code params[warmup..warmup+measured)} on this thread: with prewarm, twice, the first pass loading the pages those very
   * parameters touch and the second (the headline) finding them cached. {@code query} null measures the measurement: the same
   * reads around no query.
   */
  static Measured measure(final Database database, final QueryMix.Query query, final List<Map<String, Object>> params,
      final Settings settings, final String rootLabel) {
    final int warmup = settings.warmup(), n = settings.measured();
    for (int i = 0; i < warmup; i++)
      execute(database, query, params, i);
    final QueryCost firstPass = settings.prewarm() ?
        measurePass(database, query, params, warmup, n, settings.jvmAlloc(), rootLabel, FIRST_PASS) :
        null;
    return new Measured(measurePass(database, query, params, warmup, n, settings.jvmAlloc(), rootLabel, MEASURED_PASS), firstPass);
  }

  /** Measures {@code n} executions over {@code params[from..from+n)}. */
  private static QueryCost measurePass(final Database database, final QueryMix.Query query, final List<Map<String, Object>> params,
      final int from, final int n, final boolean jvmAlloc, final String rootLabel, final String pass) {
    final LatencyStats wall = new LatencyStats(n), processCpu = new LatencyStats(n), threadCpu = new LatencyStats(n);
    final LatencyStats offThread = new LatencyStats(n), threadAlloc = new LatencyStats(n), rows = new LatencyStats(n);
    final LatencyStats jvmAllocStats = new LatencyStats(jvmAlloc ? n : 1);
    final List<GarbageCollectorMXBean> collectors = ManagementFactory.getGarbageCollectorMXBeans();
    final long[] gcCountBefore = new long[collectors.size()], gcTimeBefore = new long[collectors.size()];
    for (int c = 0; c < collectors.size(); c++) {
      gcCountBefore[c] = collectors.get(c).getCollectionCount();
      gcTimeBefore[c] = collectors.get(c).getCollectionTime();
    }
    final long jitBefore = jitMs();
    long rowsTotal = 0;

    // allocation-free apart from the query: primitive reads, presized primitive stats, parameters drawn beforehand
    for (int i = 0; i < n; i++) {
      final long jvm0 = jvmAlloc ? THREADS.getTotalThreadAllocatedBytes() : 0L;
      final long process0 = OS.getProcessCpuTime();
      final long wall0 = System.nanoTime();
      final long thread0 = THREADS.getCurrentThreadCpuTime();
      final long alloc0 = THREADS.getCurrentThreadAllocatedBytes();

      final int r = execute(database, query, params, from + i);

      final long alloc1 = THREADS.getCurrentThreadAllocatedBytes();
      final long thread1 = THREADS.getCurrentThreadCpuTime();
      final long wall1 = System.nanoTime();
      final long process1 = OS.getProcessCpuTime();
      final long jvm1 = jvmAlloc ? THREADS.getTotalThreadAllocatedBytes() : 0L;

      wall.add(wall1 - wall0);
      processCpu.add(process1 - process0);
      threadCpu.add(thread1 - thread0);
      offThread.add((process1 - process0) - (thread1 - thread0));
      threadAlloc.add(alloc1 - alloc0);
      if (jvmAlloc)
        jvmAllocStats.add(jvm1 - jvm0);
      rows.add(r);
      rowsTotal += r;
    }

    final long jitAfter = jitMs();
    long gcEvents = 0, gcMs = 0;
    final JSONObject gcByCollector = new JSONObject();
    for (int c = 0; c < collectors.size(); c++) {
      final GarbageCollectorMXBean gc = collectors.get(c);
      final long count = gc.getCollectionCount() - gcCountBefore[c], time = gc.getCollectionTime() - gcTimeBefore[c];
      gcEvents += count;
      gcMs += time;
      gcByCollector.put(gc.getName(), new JSONObject().put("count", count).put("ms", time));
    }
    return new QueryCost(query == null ? OVERHEAD : query.id, rootLabel, pass, n, Summary.of(wall), Summary.of(processCpu),
        Summary.of(threadCpu), Summary.of(offThread), Summary.of(threadAlloc), jvmAlloc ? Summary.of(jvmAllocStats) : null,
        Summary.of(rows), rowsTotal, gcEvents, gcMs, gcByCollector, jitBefore < 0 ? -1 : jitAfter - jitBefore);
  }

  private static int execute(final Database database, final QueryMix.Query query, final List<Map<String, Object>> params,
      final int index) {
    return query == null ? 0 : QueryMix.execute(database, query, params.get(index));
  }

  private static boolean jvmAllocAvailable() {
    try {
      THREADS.getTotalThreadAllocatedBytes();
      return true;
    } catch (final UnsupportedOperationException e) {
      return false;
    }
  }

  private static long jitMs() {
    final CompilationMXBean jit = ManagementFactory.getCompilationMXBean();
    return jit != null && jit.isCompilationTimeMonitoringSupported() ? jit.getTotalCompilationTime() : -1L;
  }

  static JSONObject toJson(final QueryCost c) {
    final JSONObject o = new JSONObject();
    o.put("query", c.query());
    o.put("root", c.root());
    o.put("pass", c.pass());
    o.put("n", c.n());
    o.put("wallNs", c.wallNs().toJson());
    o.put("processCpuNs", c.processCpuNs().toJson());
    o.put("threadCpuNs", c.threadCpuNs().toJson());
    o.put("offThreadCpuNs", c.offThreadCpuNs().toJson());
    o.put("threadAllocBytes", c.threadAllocBytes().toJson());
    if (c.jvmAllocBytes() != null)
      o.put("jvmAllocBytes", c.jvmAllocBytes().toJson());
    o.put("rows", c.rows().toJson());
    o.put("rowsTotal", c.rowsTotal());
    o.put("gcEvents", c.gcEvents());
    o.put("gcMs", c.gcMs());
    o.put("gcByCollector", c.gcByCollector());
    o.put("jitMs", c.jitMs());
    return o;
  }

  private static final String[][] METRICS = { { "wallNs", "wall", "ns" }, { "threadCpuNs", "thread CPU", "ns" },
      { "processCpuNs", "process CPU", "ns" }, { "offThreadCpuNs", "off-thread CPU", "ns" },
      { "threadAllocBytes", "thread alloc", "bytes" }, { "jvmAllocBytes", "JVM alloc", "bytes" }, { "rows", "rows", "rows" } };

  /**
   * A summary table of the medians, then every metric's median, p90, p99 and mean, then (with prewarm) the summary table of the
   * first pass. Times in ms, allocations in KB/MB.
   */
  public static String toMarkdown(final JSONObject report) {
    final StringBuilder sb = new StringBuilder();
    final boolean prewarm = report.getBoolean("prewarm", false);
    sb.append("CPU cost per query, ").append(report.getString("engineLabel", "")).append(", ").append(report.getLong("records", 0))
        .append(" records, ").append(report.getInt("warmup", 0)).append(" warm-up + ")
        .append(prewarm ? report.getInt("measured", 0) + " first-pass + " : "").append(report.getInt("measured", 0))
        .append(prewarm ? " measured executions (the same parameters again, page cache filled)" : " measured executions (cold page cache)")
        .append(" on one thread, cpuSeed ").append(report.getLong("cpuSeed", 0)).append(", load average ")
        .append(String.format(Locale.ROOT, "%.1f", report.getDouble("loadAverageStart", -1)))
        .append(" -> ").append(String.format(Locale.ROOT, "%.1f", report.getDouble("loadAverageEnd", -1))).append("\n\n");
    final JSONArray queries = report.getJSONArray("queries");
    summaryTable(sb, queries);
    sb.append("\n| query | metric | n | median | p90 | p99 | mean |\n|---|---|---:|---:|---:|---:|---:|\n");
    for (int i = 0; i < queries.length(); i++) {
      final JSONObject q = queries.getJSONObject(i);
      for (final String[] metric : METRICS) {
        if (!q.has(metric[0]))
          continue;
        final JSONObject s = q.getJSONObject(metric[0]);
        sb.append(String.format(Locale.ROOT, "| %s | %s | %d | %s | %s | %s | %s |%n", q.getString("query"), metric[1], q.getInt("n"),
            value(s.getLong("median"), metric[2]), value(s.getLong("p90"), metric[2]), value(s.getLong("p99"), metric[2]),
            value(s.getDouble("mean"), metric[2])));
      }
    }
    if (report.has("firstPass")) {
      sb.append("\nFirst pass over the same parameters (it loads the pages they touch into the page cache; the tables above are the")
          .append(" second pass, the headline):\n\n");
      summaryTable(sb, report.getJSONArray("firstPass"));
    }
    return sb.toString();
  }

  private static void summaryTable(final StringBuilder sb, final JSONArray queries) {
    sb.append("| query | root | n | rows/q | wall p50 ms | thread CPU p50 ms | process CPU p50 ms | process/thread | thread alloc p50 | JVM alloc p50 | GC events | JIT ms |\n");
    sb.append("|---|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|\n");
    for (int i = 0; i < queries.length(); i++) {
      final JSONObject q = queries.getJSONObject(i);
      final long threadCpu = q.getJSONObject("threadCpuNs").getLong("median");
      final long processCpu = q.getJSONObject("processCpuNs").getLong("median");
      sb.append(String.format(Locale.ROOT, "| %s | %s | %d | %d | %s | %s | %s | %s | %s | %s | %d | %d |%n", q.getString("query"),
          q.getString("root"), q.getInt("n"), q.getJSONObject("rows").getLong("median"),
          BenchReport.ms(q.getJSONObject("wallNs").getLong("median") / 1_000.0), BenchReport.ms(threadCpu / 1_000.0),
          BenchReport.ms(processCpu / 1_000.0), threadCpu > 0 ? String.format(Locale.ROOT, "%.2f", (double) processCpu / threadCpu) : "-",
          bytes(q.getJSONObject("threadAllocBytes").getLong("median")),
          q.has("jvmAllocBytes") ? bytes(q.getJSONObject("jvmAllocBytes").getLong("median")) : "-", q.getLong("gcEvents"),
          q.getLong("jitMs")));
    }
  }

  /** Writes {@code baseName.json} and {@code .md}; refuses, writing neither, when either exists, so a run never replaces another. */
  public static void write(final JSONObject report, final Path directory, final String baseName) throws IOException {
    Files.createDirectories(directory);
    final Path json = directory.resolve(baseName + ".json"), markdown = directory.resolve(baseName + ".md");
    for (final Path p : new Path[] { json, markdown })
      if (Files.exists(p))
        throw new FileAlreadyExistsException(p.toString(), null,
            "a cpucost run already wrote it: pass another -D" + BenchProps.PREFIX + "engineLabel or -D" + BenchProps.PREFIX + "cpuRun");
    Files.writeString(json, report.toString(2), StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
    Files.writeString(markdown, toMarkdown(report), StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
  }

  private static String value(final double v, final String unit) {
    return switch (unit) {
      case "ns" -> BenchReport.ms(v / 1_000.0) + " ms";
      case "bytes" -> bytes(v);
      default -> String.format(Locale.ROOT, "%.1f", v);
    };
  }

  static String bytes(final double b) {
    if (Math.abs(b) >= 1024.0 * 1024.0)
      return String.format(Locale.ROOT, "%.1f MB", b / (1024.0 * 1024.0));
    return String.format(Locale.ROOT, "%.1f KB", b / 1024.0);
  }

  // -------------------------------------------------------------------------------------------------------------------------
  // Where the two harness versions differ (the baseline harness has no LSM_IVF_VECTOR variant): the rest of the class is the
  // same source in both.

  static boolean ivfEnabled() {
    if (BenchProps.bool("ivf", false))
      throw new IllegalArgumentException("This harness has no LSM_IVF_VECTOR variant: measure the IVF queries with the SPORK main harness");
    return false;
  }

  static Path sourceRoot() {
    return BenchProps.root();
  }

  static Path ivfRoot() {
    throw new UnsupportedOperationException("This harness has no LSM_IVF_VECTOR variant");
  }

  static boolean onIvfRoot(final QueryMix.Query query) {
    return false;
  }
}
