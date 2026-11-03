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

/**
 * A bounded min-heap of scan candidates on parallel primitive arrays: the score, the RID as (bucket, position) and where
 * the entry sits (page, slot) so the rerank can read its code back without having kept it. Same role as the sparse
 * index's {@code RidScoreMinHeap}, without a {@code RID} object per candidate: a scan offers every live entry of every
 * probed posting here, and at {@code nprobe * 200} offers per query an allocation each would be the GC's whole budget.
 * <p>
 * Ties on the score are broken on the RID ascending, so the retained set does not depend on posting order.
 */
final class IVFCandidateHeap {
  private final int     capacity;
  private final float[] score;
  private final int[]   bucket;
  private final long[]  position;
  private final int[]   page;
  private final int[]   slot;
  private       int     size;

  IVFCandidateHeap(final int capacity) {
    this.capacity = Math.max(1, capacity);
    score = new float[this.capacity];
    bucket = new int[this.capacity];
    position = new long[this.capacity];
    page = new int[this.capacity];
    slot = new int[this.capacity];
  }

  int size() {
    return size;
  }

  boolean isFull() {
    return size == capacity;
  }

  /** The score a candidate has to beat once the heap is full. */
  float minScore() {
    return score[0];
  }

  float scoreAt(final int i) {
    return score[i];
  }

  int bucketAt(final int i) {
    return bucket[i];
  }

  long positionAt(final int i) {
    return position[i];
  }

  int pageAt(final int i) {
    return page[i];
  }

  int slotAt(final int i) {
    return slot[i];
  }

  void clear() {
    size = 0;
  }

  boolean offer(final float s, final int b, final long p, final int pg, final int sl) {
    if (size < capacity) {
      score[size] = s;
      bucket[size] = b;
      position[size] = p;
      page[size] = pg;
      slot[size] = sl;
      siftUp(size++);
      return true;
    }
    if (compare(s, b, p, 0) <= 0)
      return false;
    score[0] = s;
    bucket[0] = b;
    position[0] = p;
    page[0] = pg;
    slot[0] = sl;
    siftDown(0);
    return true;
  }

  /** Positive when {@code (s, b, p)} ranks ABOVE entry {@code i}: higher score, or equal score and lower RID. */
  private int compare(final float s, final int b, final long p, final int i) {
    final int c = Float.compare(s, score[i]);
    if (c != 0)
      return c;
    if (b != bucket[i])
      return b < bucket[i] ? 1 : -1;
    return p == position[i] ? 0 : (p < position[i] ? 1 : -1);
  }

  private void siftUp(int i) {
    while (i > 0) {
      final int parent = (i - 1) >>> 1;
      // The heap root is the entry ranked LAST; a child ranked below its parent moves up
      if (compare(score[i], bucket[i], position[i], parent) >= 0)
        break;
      swap(i, parent);
      i = parent;
    }
  }

  private void siftDown(int i) {
    final int half = size >>> 1;
    while (i < half) {
      int child = (i << 1) + 1;
      final int right = child + 1;
      if (right < size && compare(score[right], bucket[right], position[right], child) < 0)
        child = right;
      if (compare(score[child], bucket[child], position[child], i) >= 0)
        break;
      swap(i, child);
      i = child;
    }
  }

  private void swap(final int a, final int b) {
    final float ts = score[a];
    score[a] = score[b];
    score[b] = ts;
    final int tb = bucket[a];
    bucket[a] = bucket[b];
    bucket[b] = tb;
    final long tp = position[a];
    position[a] = position[b];
    position[b] = tp;
    final int tpg = page[a];
    page[a] = page[b];
    page[b] = tpg;
    final int tsl = slot[a];
    slot[a] = slot[b];
    slot[b] = tsl;
  }

  /** The retained candidates' indexes ordered best first (by score descending, RID ascending). */
  int[] orderBestFirst() {
    final int[] order = new int[size];
    for (int i = 0; i < size; i++)
      order[i] = i;
    // Insertion sort is enough: the heap is k * oversample entries, a few hundred at most
    for (int i = 1; i < size; i++) {
      final int v = order[i];
      int j = i - 1;
      while (j >= 0 && compare(score[v], bucket[v], position[v], order[j]) > 0) {
        order[j + 1] = order[j];
        j--;
      }
      order[j + 1] = v;
    }
    return order;
  }
}
