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
import com.arcadedb.utility.FileUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The CPU-cost mode at 3,000 records: every query of the selection is measured, with positive CPU and allocation, and answers
 * the rows its parameters answer when executed again outside the measurement. The SPORK main harness runs the same test plus the
 * IVF queries.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CpuCostBenchmarkTest {
  private static final Path ROOT     = Paths.get("target", "retrieval-bench-cpucost-test");
  private static final Path RESULTS  = Paths.get("target", "retrieval-results-cpucost-test");
  private static final long RECORDS  = 3_000;
  private static final int  WARMUP   = 2;
  private static final int  MEASURED = 6;
  private static final long SEED     = 7919L;

  @BeforeAll
  void generate() throws Exception {
    FileUtils.deleteRecursively(RESULTS.toFile());
    new ReconDataGenerator(ROOT, RECORDS, 42L, 1, 500).generate();
  }

  @AfterAll
  void cleanup() {
    FileUtils.deleteRecursively(ROOT.toFile());
    FileUtils.deleteRecursively(RESULTS.toFile());
  }

  @Test
  void everyQueryIsMeasuredWithPositiveCpuAndTheRowsItsParametersAnswer() throws Exception {
    final List<QueryMix.Query> queries = CpuCostBenchmark.selectedQueries();
    final JSONObject report = CpuCostBenchmark.run(ROOT, null, queries, new CpuCostBenchmark.Settings(WARMUP, MEASURED, SEED, true, true),
        "test");
    assertThat(report.getLong("records")).isEqualTo(RECORDS);
    assertThat(report.getBoolean("jvmAlloc")).isTrue();
    assertThat(report.getBoolean("prewarm")).isTrue();

    final JSONArray rows = report.getJSONArray("queries");
    assertThat(rows.length()).isEqualTo(queries.size() + 1);
    final JSONObject overhead = rows.getJSONObject(0);
    assertThat(overhead.getString("query")).isEqualTo(CpuCostBenchmark.OVERHEAD);
    assertThat(overhead.getLong("rowsTotal")).isZero();

    final Map<String, JSONObject> byId = new HashMap<>();
    for (int i = 1; i < rows.length(); i++) {
      final JSONObject row = rows.getJSONObject(i);
      final String id = row.getString("query");
      byId.put(id, row);
      assertThat(row.getInt("n")).as(id).isEqualTo(MEASURED);
      assertThat(row.getString("pass")).as(id).isEqualTo(CpuCostBenchmark.MEASURED_PASS);
      assertThat(row.getJSONObject("wallNs").getDouble("mean")).as(id).isPositive();
      assertThat(row.getJSONObject("threadCpuNs").getDouble("mean")).as(id).isPositive();
      assertThat(row.getJSONObject("processCpuNs").getDouble("mean")).as(id).isPositive();
      assertThat(row.getJSONObject("threadAllocBytes").getDouble("mean")).as(id).isPositive();
      assertThat(row.getJSONObject("jvmAllocBytes").getDouble("mean")).as(id).isPositive();
      assertThat(row.getJSONObject("threadCpuNs").getLong("median")).as(id).isLessThanOrEqualTo(row.getJSONObject("threadCpuNs").getLong("p99"));
      assertThat(row.getString("root")).as(id).isEqualTo("dataset");
    }
    assertThat(byId.keySet()).containsExactlyInAnyOrderElementsOf(queries.stream().map(q -> q.id).toList());

    // the first pass ran over the very parameters of the headline pass: same rows, its own row per query, none for the overhead
    final JSONArray firstPass = report.getJSONArray("firstPass");
    assertThat(firstPass.length()).isEqualTo(queries.size());
    for (int i = 0; i < firstPass.length(); i++) {
      final JSONObject first = firstPass.getJSONObject(i);
      final String id = first.getString("query");
      assertThat(first.getString("pass")).as(id).isEqualTo(CpuCostBenchmark.FIRST_PASS);
      assertThat(first.getInt("n")).as(id).isEqualTo(MEASURED);
      assertThat(first.getString("root")).as(id).isEqualTo(byId.get(id).getString("root"));
      assertThat(first.getLong("rowsTotal")).as(id).isEqualTo(byId.get(id).getLong("rowsTotal"));
      assertThat(first.getJSONObject("threadCpuNs").getDouble("mean")).as(id).isPositive();
    }

    // the shapes that do not depend on the draw
    assertThat(byId.get("identLookup").getLong("rowsTotal")).isEqualTo(MEASURED);
    assertThat(byId.get("vectorKnn20").getLong("rowsTotal")).isEqualTo((long) MEASURED * QueryMix.KNN_K);
    assertThat(byId.get("hydrate200").getLong("rowsTotal")).isEqualTo((long) MEASURED * QueryMix.HYDRATE_COUNT);

    // the measured rows are what the same parameters answer outside the measurement
    assertThat(byId.get("pivot1Hop").getLong("rowsTotal")).isPositive();
    for (final QueryMix.Query q : queries)
      assertThat(byId.get(q.id).getLong("rowsTotal")).as(q.id).isEqualTo(expectedRows(ROOT, q));

    CpuCostBenchmark.write(report, RESULTS, "cpucost-test-" + RECORDS);
    final String markdown = Files.readString(RESULTS.resolve("cpucost-test-" + RECORDS + ".md"), StandardCharsets.UTF_8);
    for (final QueryMix.Query q : queries)
      assertThat(markdown).contains("| " + q.id + " |");
    assertThat(markdown).contains("First pass over the same parameters");
    assertThat(markdown).contains("| vectorKnn20 | dataset | " + MEASURED + " | " + QueryMix.KNN_K + " |");
    final JSONObject reread = new JSONObject(Files.readString(RESULTS.resolve("cpucost-test-" + RECORDS + ".json"), StandardCharsets.UTF_8));
    assertThat(reread.getJSONArray("queries").length()).isEqualTo(queries.size() + 1);
  }

  @Test
  void withoutPrewarmThereIsOnePassAndNoFirstPassTable() throws Exception {
    final JSONObject report = CpuCostBenchmark.run(ROOT, null, List.of(QueryMix.Query.IDENT_LOOKUP),
        new CpuCostBenchmark.Settings(1, 3, SEED, false, false), "test");
    assertThat(report.getBoolean("prewarm")).isFalse();
    assertThat(report.has("firstPass")).isFalse();
    assertThat(report.getJSONArray("queries").getJSONObject(1).getString("pass")).isEqualTo(CpuCostBenchmark.MEASURED_PASS);
    assertThat(CpuCostBenchmark.toMarkdown(report)).doesNotContain("First pass").contains("cold page cache");
  }

  @Test
  void everyRunGetsItsOwnFilesAndNoneIsOverwritten() throws Exception {
    final JSONObject report = new JSONObject().put("engineLabel", "A-upstream").put("records", RECORDS)
        .put("startedAt", "2026-11-04T17:05:09.123456Z");
    assertThat(CpuCostBenchmark.baseName(report, false, "")).isEqualTo("cpucost-A-upstream-3000-20261104T170509Z");
    assertThat(CpuCostBenchmark.baseName(report, true, null)).isEqualTo("cpucost-A-upstream-3000-ivf-20261104T170509Z");
    assertThat(CpuCostBenchmark.baseName(report, false, "leg3")).isEqualTo("cpucost-A-upstream-3000-leg3");
    assertThat(CpuCostBenchmark.baseName(report.put("startedAt", "2026-11-04T17:05:10Z"), false, ""))
        .isEqualTo("cpucost-A-upstream-3000-20261104T170510Z");

    final JSONObject leg1 = CpuCostBenchmark.run(ROOT, null, List.of(QueryMix.Query.IDENT_LOOKUP),
        new CpuCostBenchmark.Settings(0, 1, SEED, false, false), "leg");
    final String name = CpuCostBenchmark.baseName(leg1, false, "");
    CpuCostBenchmark.write(leg1, RESULTS, name);
    final String written = Files.readString(RESULTS.resolve(name + ".json"), StandardCharsets.UTF_8);

    // a second write under the same name is refused and leaves both files of the first as they were
    final JSONObject leg3 = new JSONObject(leg1.toString()).put("loadAverageStart", 99.0);
    assertThatThrownBy(() -> CpuCostBenchmark.write(leg3, RESULTS, name)).isInstanceOf(FileAlreadyExistsException.class);
    assertThat(Files.readString(RESULTS.resolve(name + ".json"), StandardCharsets.UTF_8)).isEqualTo(written);
    Files.delete(RESULTS.resolve(name + ".json"));
    assertThatThrownBy(() -> CpuCostBenchmark.write(leg3, RESULTS, name)).isInstanceOf(FileAlreadyExistsException.class);
    assertThat(Files.exists(RESULTS.resolve(name + ".json"))).isFalse();
  }

  @Test
  void defaultSelectionIsTheCommonNineAndIvfIsRefused() {
    assertThat(CpuCostBenchmark.selectedQueries().stream().map(q -> q.id).toList())
        .containsExactly(CpuCostBenchmark.COMMON_QUERIES.split(","));
    System.setProperty(BenchProps.PREFIX + "ivf", "true");
    try {
      assertThatThrownBy(CpuCostBenchmark::selectedQueries).isInstanceOf(IllegalArgumentException.class);
    } finally {
      System.clearProperty(BenchProps.PREFIX + "ivf");
    }
  }

  @Test
  void theSameSeedDrawsTheSameParametersWhateverTheSelection() throws Exception {
    try (final Database database = new DatabaseFactory(DatasetManifest.databasePath(ROOT).toString()).open()) {
      final QueryMix.Tables tables = new QueryMix.Tables(DatasetManifest.read(ROOT));
      assertThat(CpuCostBenchmark.draw(tables, database, QueryMix.Query.STRUCTURED, SEED, 20)).isEqualTo(
          CpuCostBenchmark.draw(tables, database, QueryMix.Query.STRUCTURED, SEED, 20));
      assertThat(CpuCostBenchmark.samplerSeed(SEED, QueryMix.Query.VECTOR_KNN20))
          .isNotEqualTo(CpuCostBenchmark.samplerSeed(SEED, QueryMix.Query.HYDRATE_200));
    }
  }

  /** The rows of the measured executions' parameters (the draws after the warm-up), executed again on a fresh open. */
  private static long expectedRows(final Path root, final QueryMix.Query query) throws Exception {
    try (final Database database = new DatabaseFactory(DatasetManifest.databasePath(root).toString()).open()) {
      final List<Map<String, Object>> params = CpuCostBenchmark.draw(new QueryMix.Tables(DatasetManifest.read(root)), database, query, SEED,
          WARMUP + MEASURED);
      long rows = 0;
      for (int i = WARMUP; i < params.size(); i++)
        rows += QueryMix.execute(database, query, params.get(i));
      return rows;
    }
  }
}
