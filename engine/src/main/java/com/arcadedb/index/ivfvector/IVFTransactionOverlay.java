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

import com.arcadedb.database.RID;
import com.arcadedb.database.TransactionIndexContext;
import com.arcadedb.utility.RidHashSet;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * What the calling transaction has queued for a {@code LSM_IVF_VECTOR} index and not committed yet, so a search inside
 * that transaction reads its own writes (the sparse index's {@code SparseTransactionOverlay}, for dense vectors). One
 * prepared vector per touched RID, {@code null} for a record the transaction removed; the last operation on a RID wins,
 * which is the replay order too.
 * <p>
 * A touched RID is excluded from the committed scan whatever the overlay holds for it: a vector the transaction updated
 * has a stale committed entry under the old codes, a vector it deleted has a committed entry a tombstone has yet to flip.
 */
final class IVFTransactionOverlay {
  private final Map<RID, float[]> pending;
  private final RidHashSet        touched;

  private IVFTransactionOverlay(final Map<RID, float[]> pending) {
    this.pending = pending;
    this.touched = new RidHashSet(pending.size());
    for (final RID rid : pending.keySet())
      touched.add(rid);
  }

  static IVFTransactionOverlay of(final List<TransactionIndexContext.IndexKey> lane) {
    if (lane == null || lane.isEmpty())
      return null;
    final Map<RID, float[]> pending = new HashMap<>();
    for (int i = 0; i < lane.size(); i++) {
      final TransactionIndexContext.IndexKey entry = lane.get(i);
      if (entry.keyValues == null || entry.keyValues.length == 0 || !(entry.keyValues[0] instanceof final IVFEntryReplayKey key))
        continue;
      if (entry.operation == TransactionIndexContext.IndexKey.IndexKeyOperation.REMOVE)
        pending.put(key.rid(), null);
      else
        pending.put(key.rid(), key.prepared());
    }
    return pending.isEmpty() ? null : new IVFTransactionOverlay(pending);
  }

  boolean isTouched(final int bucketId, final long position) {
    return touched.contains(bucketId, position);
  }

  int touchedCount() {
    return pending.size();
  }

  /** Offers every pending (not removed) vector to {@code heap} with its exact score. */
  void offerPending(final float[] preparedQuery, final IVFSimilarity similarity, final RidHashSet allowed, final IVFCandidateHeap heap) {
    for (final Map.Entry<RID, float[]> e : pending.entrySet()) {
      final float[] vector = e.getValue();
      if (vector == null)
        continue;
      final RID rid = e.getKey();
      if (allowed != null && !allowed.contains(rid))
        continue;
      heap.offer(IVFCodes.exactScore(preparedQuery, vector, similarity), rid.getBucketId(), rid.getPosition(), -1, -1);
    }
  }
}
