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

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Random;

/**
 * The only per-index state a {@code LSM_IVF_VECTOR} index keeps on the heap: the centroids, as a two-level tree.
 * <p>
 * {@code ncoarse} coarse centroids partition the {@code k} fine centroids (one posting list each); the fine centroids are
 * stored grouped by their coarse parent ({@code coarseStart[g]..coarseStart[g+1]}). Assigning a vector walks the two
 * nearest coarse groups and takes the nearest fine centroid in them; probing a query ranks the fine centroids of enough
 * coarse groups to fill {@code nprobe}. With {@code k <= BRUTE_FORCE_MAX} both are brute force over every fine centroid:
 * cheaper than the tree and exact. The design note proposed a jvector graph over the centroids for this step; the spike
 * answers it with this tree instead (see the workstream document) and keeps the graph as a follow-up.
 * <p>
 * Heap: {@code 4 * dims} bytes per fine centroid plus one float of squared norm, so ~2 KB per centroid at 512 dimensions
 * and ~1.5M centroids (300M vectors at 200 per posting) cost ~3 GB. An int8 copy of the centroids would quarter that and
 * is the obvious next step for the extrapolation in the workstream document.
 * <p>
 * The whole structure is serialized to the centroid component's pages ({@link #toBytes}/{@link #fromBytes}) in the
 * transaction that trains it, which is what makes the centroids replicate through the WAL like any other page.
 */
public final class IVFCentroids {
  static final int BRUTE_FORCE_MAX    = 4096;
  static final int TWO_LEVEL_MIN      = 64;
  static final int SERIAL_VERSION     = 1;
  private static final int HEADER_BYTES = 4 * 6 + 8;

  final int           dims;
  final int           k;
  final int           ncoarse;
  final long          generation;
  final IVFSimilarity similarity;
  final float[]       thresholds;
  final float[]       coarse;
  final float[]       coarseNorms;
  final int[]         coarseStart;
  final float[]       fine;
  final float[]       fineNorms;

  IVFCentroids(final int dims, final IVFSimilarity similarity, final long generation, final float[] thresholds, final float[] coarse,
      final int[] coarseStart, final float[] fine) {
    this.dims = dims;
    this.similarity = similarity;
    this.generation = generation;
    this.thresholds = thresholds;
    this.coarse = coarse;
    this.coarseStart = coarseStart;
    this.fine = fine;
    this.ncoarse = coarseStart.length - 1;
    this.k = fine.length / dims;
    this.coarseNorms = norms(coarse, dims, ncoarse);
    this.fineNorms = norms(fine, dims, k);
  }

  private static float[] norms(final float[] flat, final int dims, final int count) {
    final float[] out = new float[count];
    for (int i = 0; i < count; i++)
      out[i] = IVFCodes.squaredNorm(flat, i * dims, dims);
    return out;
  }

  public int size() {
    return k;
  }

  public int dimensions() {
    return dims;
  }

  public long generation() {
    return generation;
  }

  public int coarseCount() {
    return ncoarse;
  }

  float[] thresholds() {
    return thresholds;
  }

  /** The approximate heap footprint, for the stats and the benchmark. */
  public long heapBytes() {
    return 4L * (thresholds.length + coarse.length + coarseNorms.length + fine.length + fineNorms.length + coarseStart.length);
  }

  // ---------------------------------------------------------------- training

  /**
   * The untrained layout of a fresh index: one centroid at the origin, zero thresholds, so every vector goes to posting 0
   * and a search scans it whole. {@code REBUILD INDEX} (or the build at creation over existing records) trains the real one.
   */
  static IVFCentroids flat(final int dims, final IVFSimilarity similarity, final long generation) {
    final float[] thresholds = new float[dims];
    if (similarity == IVFSimilarity.HAMMING)
      Arrays.fill(thresholds, 0.5f);
    return new IVFCentroids(dims, similarity, generation, thresholds, new float[dims], new int[] { 0, 1 }, new float[dims]);
  }

  /**
   * Trains {@code k} centroids on {@code n} prepared sample vectors (see {@link IVFCodes#prepare}).
   *
   * @param sample {@code n * dims} floats, prepared
   */
  static IVFCentroids train(final float[] sample, final int n, final int dims, final int k, final IVFSimilarity similarity,
      final long generation, final long seed) {
    if (n == 0 || k <= 1)
      return trainFlat(sample, n, dims, similarity, generation);

    final Random random = new Random(seed);
    final int clusters = Math.min(k, n);

    final float[] thresholds = new float[dims];
    if (similarity == IVFSimilarity.HAMMING)
      Arrays.fill(thresholds, 0.5f);
    else
      IVFKMeans.mean(sample, null, n, dims, thresholds);

    if (clusters < TWO_LEVEL_MIN) {
      final float[] fine = IVFKMeans.cluster(sample, null, n, dims, clusters, IVFKMeans.DEFAULT_ITERATIONS, random);
      final float[] coarse = new float[dims];
      IVFKMeans.mean(sample, null, n, dims, coarse);
      return new IVFCentroids(dims, similarity, generation, thresholds, coarse, new int[] { 0, fine.length / dims }, fine);
    }

    // Level 1: sqrt(k) coarse groups
    final int wantedCoarse = (int) Math.ceil(Math.sqrt(clusters));
    final float[] coarse = IVFKMeans.cluster(sample, null, n, dims, wantedCoarse, IVFKMeans.DEFAULT_ITERATIONS, random);
    final int ncoarse = coarse.length / dims;
    final float[] coarseNorms = norms(coarse, dims, ncoarse);

    // Group the sample by coarse centroid
    final int[] group = new int[n];
    final int[] groupSize = new int[ncoarse];
    for (int i = 0; i < n; i++) {
      final int g = IVFKMeans.nearest(sample, i * dims, dims, coarse, coarseNorms, ncoarse);
      group[i] = g;
      groupSize[g]++;
    }
    final int[][] rowsByGroup = new int[ncoarse][];
    for (int g = 0; g < ncoarse; g++)
      rowsByGroup[g] = new int[groupSize[g]];
    final int[] fill = new int[ncoarse];
    for (int i = 0; i < n; i++)
      rowsByGroup[group[i]][fill[group[i]]++] = i;

    // Level 2: fine centroids per group, proportional to the group's share of the sample, summing to `clusters`
    final int[] fineCount = new int[ncoarse];
    int assigned = 0;
    for (int g = 0; g < ncoarse; g++) {
      fineCount[g] = groupSize[g] == 0 ? 0 : Math.max(1, Math.min(groupSize[g], Math.round((float) clusters * groupSize[g] / n)));
      assigned += fineCount[g];
    }
    // Settle the rounding on the largest groups
    while (assigned != clusters) {
      final int step = assigned < clusters ? 1 : -1;
      int target = -1;
      for (int g = 0; g < ncoarse; g++) {
        if (step > 0 && fineCount[g] >= groupSize[g])
          continue;
        if (step < 0 && fineCount[g] <= 1)
          continue;
        if (target < 0 || (step > 0 ? groupSize[g] - fineCount[g] > groupSize[target] - fineCount[target] : fineCount[g] > fineCount[target]))
          target = g;
      }
      if (target < 0)
        break;
      fineCount[target] += step;
      assigned += step;
    }

    final int[] coarseStart = new int[ncoarse + 1];
    for (int g = 0; g < ncoarse; g++)
      coarseStart[g + 1] = coarseStart[g] + fineCount[g];
    final float[] fine = new float[coarseStart[ncoarse] * dims];
    for (int g = 0; g < ncoarse; g++) {
      if (fineCount[g] == 0)
        continue;
      final float[] sub = IVFKMeans.cluster(sample, rowsByGroup[g], groupSize[g], dims, fineCount[g], IVFKMeans.DEFAULT_ITERATIONS,
          random);
      System.arraycopy(sub, 0, fine, coarseStart[g] * dims, sub.length);
    }
    return new IVFCentroids(dims, similarity, generation, thresholds, coarse, coarseStart, fine);
  }

  private static IVFCentroids trainFlat(final float[] sample, final int n, final int dims, final IVFSimilarity similarity,
      final long generation) {
    final float[] thresholds = new float[dims];
    final float[] centroid = new float[dims];
    if (similarity == IVFSimilarity.HAMMING)
      Arrays.fill(thresholds, 0.5f);
    else
      IVFKMeans.mean(sample, null, n, dims, thresholds);
    IVFKMeans.mean(sample, null, n, dims, centroid);
    return new IVFCentroids(dims, similarity, generation, thresholds, centroid.clone(), new int[] { 0, 1 }, centroid);
  }

  // ---------------------------------------------------------------- assignment and probing

  /** The fine centroid (posting list) a prepared vector belongs to. */
  public int assign(final float[] prepared) {
    if (k <= BRUTE_FORCE_MAX)
      return IVFKMeans.nearest(prepared, 0, dims, fine, fineNorms, k);
    // The two nearest coarse groups, then the nearest fine centroid among them: a vector near a coarse boundary is
    // otherwise assigned to a list its query will probe from the other side
    int g0 = -1, g1 = -1;
    float s0 = Float.MAX_VALUE, s1 = Float.MAX_VALUE;
    for (int g = 0; g < ncoarse; g++) {
      final float s = coarseNorms[g] - 2f * IVFCodes.dot(prepared, coarse, g * dims);
      if (s < s0) {
        s1 = s0;
        g1 = g0;
        s0 = s;
        g0 = g;
      } else if (s < s1) {
        s1 = s;
        g1 = g;
      }
    }
    int best = -1;
    float bestScore = Float.MAX_VALUE;
    for (int pass = 0; pass < 2; pass++) {
      final int g = pass == 0 ? g0 : g1;
      if (g < 0)
        continue;
      for (int c = coarseStart[g]; c < coarseStart[g + 1]; c++) {
        final float s = fineNorms[c] - 2f * IVFCodes.dot(prepared, fine, c * dims);
        if (s < bestScore) {
          bestScore = s;
          best = c;
        }
      }
    }
    return best < 0 ? 0 : best;
  }

  /**
   * The {@code nprobe} fine centroids nearest to a prepared query, nearest first, written to {@code out}.
   *
   * @return how many were written ({@code min(nprobe, k)})
   */
  public int probe(final float[] prepared, final int nprobe, final int[] out) {
    final int wanted = Math.min(nprobe, k);
    if (wanted <= 0)
      return 0;
    if (k <= BRUTE_FORCE_MAX)
      return selectNearest(prepared, null, 0, k, wanted, out);

    // Rank the coarse groups, take enough of them to hold 3x the probes wanted (at least 2), rank their fine centroids
    final int[] coarseOrder = new int[ncoarse];
    final float[] coarseScore = new float[ncoarse];
    for (int g = 0; g < ncoarse; g++) {
      coarseOrder[g] = g;
      coarseScore[g] = coarseNorms[g] - 2f * IVFCodes.dot(prepared, coarse, g * dims);
    }
    sortByScore(coarseOrder, coarseScore, ncoarse);
    int candidates = 0;
    int groups = 0;
    final int minCandidates = Math.max(wanted * 3, wanted + 1);
    while (groups < ncoarse && (groups < 2 || candidates < minCandidates)) {
      final int g = coarseOrder[groups++];
      candidates += coarseStart[g + 1] - coarseStart[g];
    }
    final int[] candidateIds = new int[candidates];
    int n = 0;
    for (int i = 0; i < groups; i++) {
      final int g = coarseOrder[i];
      for (int c = coarseStart[g]; c < coarseStart[g + 1]; c++)
        candidateIds[n++] = c;
    }
    return selectNearest(prepared, candidateIds, 0, n, wanted, out);
  }

  /** Writes to {@code out} the {@code wanted} nearest of the fine centroids {@code ids[from..to)} ({@code ids == null}: 0..to). */
  private int selectNearest(final float[] prepared, final int[] ids, final int from, final int to, final int wanted, final int[] out) {
    final int n = to - from;
    final int[] order = new int[n];
    final float[] score = new float[n];
    for (int i = 0; i < n; i++) {
      final int c = ids == null ? from + i : ids[from + i];
      order[i] = c;
      score[i] = fineNorms[c] - 2f * IVFCodes.dot(prepared, fine, c * dims);
    }
    final int count = Math.min(wanted, n);
    // Partial selection: a max-heap of the `count` best would be O(n log count); n is a few thousand at most here, so the
    // plain sort of two primitive arrays wins on constant factors and is simpler to read
    sortByScore(order, score, n);
    System.arraycopy(order, 0, out, 0, count);
    return count;
  }

  /** Sorts {@code ids[0..n)} by ascending {@code score}, in place, without boxing (heap sort on parallel arrays). */
  static void sortByScore(final int[] ids, final float[] score, final int n) {
    for (int i = (n >>> 1) - 1; i >= 0; i--)
      siftDown(ids, score, i, n);
    for (int end = n - 1; end > 0; end--) {
      swap(ids, score, 0, end);
      siftDown(ids, score, 0, end);
    }
  }

  private static void siftDown(final int[] ids, final float[] score, int i, final int n) {
    while (true) {
      int child = (i << 1) + 1;
      if (child >= n)
        return;
      if (child + 1 < n && score[child + 1] > score[child])
        child++;
      if (score[i] >= score[child])
        return;
      swap(ids, score, i, child);
      i = child;
    }
  }

  private static void swap(final int[] ids, final float[] score, final int a, final int b) {
    final int ti = ids[a];
    ids[a] = ids[b];
    ids[b] = ti;
    final float ts = score[a];
    score[a] = score[b];
    score[b] = ts;
  }

  // ---------------------------------------------------------------- serialization

  public int serializedBytes() {
    return HEADER_BYTES + 4 * (thresholds.length + coarse.length + coarseStart.length + fine.length);
  }

  public byte[] toBytes() {
    final ByteBuffer buffer = ByteBuffer.allocate(serializedBytes());
    buffer.putInt(SERIAL_VERSION);
    buffer.putInt(dims);
    buffer.putInt(k);
    buffer.putInt(ncoarse);
    buffer.putInt(similarity.code());
    buffer.putInt(0); // reserved
    buffer.putLong(generation);
    buffer.asFloatBuffer().put(thresholds);
    buffer.position(buffer.position() + 4 * thresholds.length);
    buffer.asFloatBuffer().put(coarse);
    buffer.position(buffer.position() + 4 * coarse.length);
    buffer.asIntBuffer().put(coarseStart);
    buffer.position(buffer.position() + 4 * coarseStart.length);
    buffer.asFloatBuffer().put(fine);
    buffer.position(buffer.position() + 4 * fine.length);
    return buffer.array();
  }

  public static IVFCentroids fromBytes(final byte[] bytes) {
    final ByteBuffer buffer = ByteBuffer.wrap(bytes);
    final int version = buffer.getInt();
    if (version != SERIAL_VERSION)
      throw new IllegalStateException("Unsupported IVF centroid serialization version " + version);
    final int dims = buffer.getInt();
    final int k = buffer.getInt();
    final int ncoarse = buffer.getInt();
    final IVFSimilarity similarity = IVFSimilarity.fromCode((byte) buffer.getInt());
    buffer.getInt();
    final long generation = buffer.getLong();
    final float[] thresholds = new float[dims];
    buffer.asFloatBuffer().get(thresholds);
    buffer.position(buffer.position() + 4 * dims);
    final float[] coarse = new float[ncoarse * dims];
    buffer.asFloatBuffer().get(coarse);
    buffer.position(buffer.position() + 4 * coarse.length);
    final int[] coarseStart = new int[ncoarse + 1];
    buffer.asIntBuffer().get(coarseStart);
    buffer.position(buffer.position() + 4 * coarseStart.length);
    final float[] fine = new float[k * dims];
    buffer.asFloatBuffer().get(fine);
    return new IVFCentroids(dims, similarity, generation, thresholds, coarse, coarseStart, fine);
  }
}
