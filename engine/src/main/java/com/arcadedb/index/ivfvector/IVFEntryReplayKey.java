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

/**
 * What a {@code LSM_IVF_VECTOR} index queues on the transaction for one record, and what its commit replays (same role as
 * {@code SparsePostingReplayKey}): the posting the vector belongs to, the record and the entry's codes, already encoded,
 * so the replay is one page append and nothing is recomputed under the commit lock. {@code prepared} is the vector the
 * codes were made from, kept only for the read-your-writes overlay of the transaction that queued it; it is
 * {@code null} on a REMOVE, whose replay only needs the posting and the RID.
 *
 * @param centroid the posting list
 * @param rid      the record
 * @param prepared the prepared vector ({@link IVFCodes#prepare}), or null on a REMOVE
 * @param codes    the scan code followed by the rerank code, or null on a REMOVE
 */
public record IVFEntryReplayKey(int centroid, RID rid, float[] prepared, byte[] codes) implements Comparable<IVFEntryReplayKey> {
  @Override
  public int compareTo(final IVFEntryReplayKey o) {
    final int c = Integer.compare(centroid, o.centroid);
    return c != 0 ? c : rid.compareTo(o.rid);
  }
}
