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

import java.util.Arrays;
import java.util.HashSet;
import java.util.Random;

/**
 * Lloyd's k-means on a flat {@code float[n * dims]} sample, squared L2 distance, random seeding, a bounded number of
 * iterations. Everything is a primitive array: the sample, the centroids, the assignment. An emptied cluster is re-seeded
 * from a random sample point so the requested {@code k} is always delivered.
 * <p>
 * Cost is {@code n * k * dims} per iteration, which is why {@link IVFCentroids#train} runs it twice on {@code sqrt(k)}
 * clusters each (a two-level tree) instead of once on {@code k}.
 */
final class IVFKMeans {
  static final int DEFAULT_ITERATIONS = 8;

  private IVFKMeans() {
  }

  /**
   * @param sample     {@code n} vectors of {@code dims} components, flattened
   * @param rows       which rows of {@code sample} to cluster, or {@code null} for all of them
   * @param rowCount   how many of {@code rows} (or of the sample) to use
   * @param dims       the dimensionality
   * @param k          the clusters wanted; clamped to {@code rowCount}
   * @param iterations Lloyd iterations
   * @param random     the seed source
   *
   * @return {@code k' * dims} centroids, {@code k' = min(k, rowCount)}
   */
  static float[] cluster(final float[] sample, final int[] rows, final int rowCount, final int dims, final int k,
      final int iterations, final Random random) {
    final int clusters = Math.max(1, Math.min(k, rowCount));
    final float[] centroids = new float[clusters * dims];
    if (rowCount == 0)
      return centroids;

    // Random distinct seeds
    final int[] seedRows = distinctRows(rowCount, clusters, random);
    for (int c = 0; c < clusters; c++)
      System.arraycopy(sample, row(rows, seedRows[c]) * dims, centroids, c * dims, dims);
    if (clusters == 1) {
      mean(sample, rows, rowCount, dims, centroids);
      return centroids;
    }

    final int[] assignment = new int[rowCount];
    final int[] counts = new int[clusters];
    final float[] sums = new float[clusters * dims];
    final float[] centroidNorms = new float[clusters];

    for (int iter = 0; iter < iterations; iter++) {
      for (int c = 0; c < clusters; c++)
        centroidNorms[c] = IVFCodes.squaredNorm(centroids, c * dims, dims);

      boolean changed = false;
      for (int i = 0; i < rowCount; i++) {
        final int off = row(rows, i) * dims;
        final int best = nearest(sample, off, dims, centroids, centroidNorms, clusters);
        if (assignment[i] != best) {
          assignment[i] = best;
          changed = true;
        }
      }
      if (!changed && iter > 0)
        break;

      Arrays.fill(sums, 0f);
      Arrays.fill(counts, 0);
      for (int i = 0; i < rowCount; i++) {
        final int c = assignment[i];
        counts[c]++;
        final int off = row(rows, i) * dims;
        final int sumOff = c * dims;
        for (int d = 0; d < dims; d++)
          sums[sumOff + d] += sample[off + d];
      }
      for (int c = 0; c < clusters; c++) {
        final int cOff = c * dims;
        if (counts[c] == 0) {
          // Re-seed from a random point: an empty posting is a wasted probe
          System.arraycopy(sample, row(rows, random.nextInt(rowCount)) * dims, centroids, cOff, dims);
          continue;
        }
        final float inv = 1f / counts[c];
        for (int d = 0; d < dims; d++)
          centroids[cOff + d] = sums[cOff + d] * inv;
      }
    }
    return centroids;
  }

  /** The nearest centroid of the vector at {@code sample[off..]}, by {@code |c|^2 - 2 x.c} (the {@code |x|^2} term is shared). */
  static int nearest(final float[] sample, final int off, final int dims, final float[] centroids, final float[] centroidNorms,
      final int clusters) {
    int best = 0;
    float bestScore = Float.MAX_VALUE;
    for (int c = 0; c < clusters; c++) {
      final float score = centroidNorms[c] - 2f * dotAt(sample, off, centroids, c * dims, dims);
      if (score < bestScore) {
        bestScore = score;
        best = c;
      }
    }
    return best;
  }

  static float dotAt(final float[] a, final int aOff, final float[] b, final int bOff, final int dims) {
    float a0 = 0f, a1 = 0f, a2 = 0f, a3 = 0f;
    int d = 0;
    for (; d + 3 < dims; d += 4) {
      a0 += a[aOff + d] * b[bOff + d];
      a1 += a[aOff + d + 1] * b[bOff + d + 1];
      a2 += a[aOff + d + 2] * b[bOff + d + 2];
      a3 += a[aOff + d + 3] * b[bOff + d + 3];
    }
    for (; d < dims; d++)
      a0 += a[aOff + d] * b[bOff + d];
    return a0 + a1 + a2 + a3;
  }

  static void mean(final float[] sample, final int[] rows, final int rowCount, final int dims, final float[] out) {
    Arrays.fill(out, 0, dims, 0f);
    if (rowCount == 0)
      return;
    for (int i = 0; i < rowCount; i++) {
      final int off = row(rows, i) * dims;
      for (int d = 0; d < dims; d++)
        out[d] += sample[off + d];
    }
    final float inv = 1f / rowCount;
    for (int d = 0; d < dims; d++)
      out[d] *= inv;
  }

  private static int row(final int[] rows, final int i) {
    return rows == null ? i : rows[i];
  }

  /** {@code count} distinct indexes in {@code [0, n)}: a partial Fisher-Yates when count is a large share of n, rejection otherwise. */
  static int[] distinctRows(final int n, final int count, final Random random) {
    final int[] out = new int[count];
    if (count * 4L >= n) {
      final int[] perm = new int[n];
      for (int i = 0; i < n; i++)
        perm[i] = i;
      for (int i = 0; i < count; i++) {
        final int j = i + random.nextInt(n - i);
        final int t = perm[i];
        perm[i] = perm[j];
        perm[j] = t;
        out[i] = perm[i];
      }
      return out;
    }
    final HashSet<Integer> picked = new HashSet<>(count * 2);
    for (int i = 0; i < count; i++) {
      int r;
      do {
        r = random.nextInt(n);
      } while (!picked.add(r));
      out[i] = r;
    }
    return out;
  }
}
