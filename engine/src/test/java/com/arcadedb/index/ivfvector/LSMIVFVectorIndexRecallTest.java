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
package com.arcadedb.index.ivfvector;

import com.arcadedb.TestHelper;
import com.arcadedb.database.RID;
import com.arcadedb.index.TypeIndex;
import com.arcadedb.log.LogManager;
import com.arcadedb.utility.Pair;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.logging.Level;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Recall@10 of the {@code LSM_IVF_VECTOR} index against a brute-force baseline on two corpora of 100K vectors: random
 * Gaussian 128-d (no cluster structure, the hard case for an inverted file) and clustered 512-d (the shape of real
 * embeddings). Both are asserted at {@code nprobe = 32}; the other probe widths are logged for the workstream document.
 * <p>
 * Tagged {@code vector}: it spends most of its time inserting 100K records twice and takes a minute or two.
 */
@Tag("vector")
class LSMIVFVectorIndexRecallTest extends TestHelper {
  private static final int ROWS    = 100_000;
  private static final int QUERIES = 100;
  private static final int K       = 10;

  @Test
  void random128dAtNprobe32() {
    final Random random = new Random(128);
    final float[][] rows = new float[ROWS][];
    for (int i = 0; i < ROWS; i++)
      rows[i] = LSMIVFVectorIndexTest.gaussian(random, 128);
    final float[][] queries = new float[QUERIES][];
    for (int q = 0; q < QUERIES; q++)
      queries[q] = LSMIVFVectorIndexTest.gaussian(random, 128);

    // Random data has no clusters for the probe to exploit: fewer, bigger lists and an int8 scan are what reach 0.9
    final double recall = measure("Rand128", 128, rows, queries, IVFSimilarity.COSINE, IVFScanCode.INT8, 128, 32, 10);
    assertThat(recall).as("recall@10 of 100K random 128-d at nprobe 32").isGreaterThanOrEqualTo(0.9);
  }

  @Test
  void clustered512dAtNprobe32() {
    final Random random = new Random(512);
    final float[][] centers = new float[1_000][];
    for (int i = 0; i < centers.length; i++)
      centers[i] = LSMIVFVectorIndexTest.gaussian(random, 512);
    final float[][] rows = new float[ROWS][];
    for (int i = 0; i < ROWS; i++)
      rows[i] = LSMIVFVectorIndexTest.around(centers[random.nextInt(centers.length)], random, 0.5f);
    final float[][] queries = new float[QUERIES][];
    for (int q = 0; q < QUERIES; q++)
      queries[q] = LSMIVFVectorIndexTest.around(centers[random.nextInt(centers.length)], random, 0.5f);

    final double recall = measure("Clu512", 512, rows, queries, IVFSimilarity.COSINE, IVFScanCode.BINARY, 0, 32, 10);
    assertThat(recall).as("recall@10 of 100K clustered 512-d at nprobe 32").isGreaterThanOrEqualTo(0.9);
  }

  private double measure(final String type, final int dims, final float[][] rows, final float[][] queries, final IVFSimilarity similarity,
      final IVFScanCode scanCode, final int nlist, final int assertedNprobe, final int oversample) {
    database.command("sql", "CREATE DOCUMENT TYPE " + type + " BUCKETS 1");
    database.command("sql", "CREATE PROPERTY " + type + ".vec ARRAY_OF_FLOATS");
    final List<RID> rids = new ArrayList<>(rows.length);
    final long insertStart = System.currentTimeMillis();
    for (int start = 0; start < rows.length; start += 2_000) {
      final int from = start;
      database.transaction(() -> {
        for (int i = from; i < Math.min(rows.length, from + 2_000); i++)
          rids.add(database.newDocument(type).set("vec", rows[i]).save().getIdentity());
      });
    }
    final long buildStart = System.currentTimeMillis();
    database.command("sql", "CREATE INDEX ON " + type + " (vec) LSM_IVF_VECTOR METADATA { dimensions: " + dims + ", similarity: '" + similarity
        + "', scanCode: '" + scanCode + "', nlist: " + nlist + ", rerankOversample: " + oversample + " }");
    final long built = System.currentTimeMillis();
    final LSMIVFVectorIndex index = (LSMIVFVectorIndex) ((TypeIndex) database.getSchema().getIndexByName(type + "[vec]")).getIndexesOnBuckets()[0];
    assertThat(index.countEntries()).isEqualTo(rows.length);

    final List<float[]> vectors = List.of(rows);
    final List<Set<RID>> truth = new ArrayList<>(queries.length);
    for (final float[] q : queries)
      truth.add(new HashSet<>(LSMIVFVectorIndexTest.bruteForce(q, vectors, rids, K, similarity)));

    double asserted = 0d;
    for (final int nprobe : new int[] { 8, 16, 32, 64 }) {
      int hits = 0;
      final long start = System.nanoTime();
      for (int q = 0; q < queries.length; q++) {
        final List<Pair<RID, Float>> found = index.findNeighbors(queries[q], K, nprobe, oversample, null);
        for (final Pair<RID, Float> p : found)
          if (truth.get(q).contains(p.getFirst()))
            hits++;
      }
      final double recall = (double) hits / (queries.length * K);
      LogManager.instance().log(this, Level.SEVERE, "%s: %d rows, %d centroids, scan=%s nprobe=%d recall@10=%.3f avg=%.2f ms (insert %d ms, build %d ms)",
          type, rows.length, index.getCentroids().size(), scanCode, nprobe, recall, (System.nanoTime() - start) / 1e6 / queries.length,
          buildStart - insertStart, built - buildStart);
      if (nprobe == assertedNprobe)
        asserted = recall;
    }
    return asserted;
  }
}
