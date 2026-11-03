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

import com.arcadedb.GlobalConfiguration;
import com.arcadedb.TestHelper;
import com.arcadedb.database.DatabaseInternal;
import com.arcadedb.database.RID;
import com.arcadedb.index.TypeIndex;
import com.arcadedb.utility.Pair;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Every byte of an {@code LSM_IVF_VECTOR} index is a page the transaction wrote, so a crash after the commit loses nothing:
 * the WAL replays the centroid pages, the posting pages and the liveness bits alike. The crash is simulated as the other
 * vector recovery tests do, {@link DatabaseInternal#kill()} without a close, so the pages still in the write cache are
 * recovered from the WAL at the next open.
 */
@Tag("vector")
class LSMIVFVectorIndexRecoveryTest extends TestHelper {
  private static final String TYPE = "Doc";
  private static final int    DIMS = 24;

  @Test
  void walReplayRestoresCentroidsPostingsAndTombstones() {
    // Pages flushed only by the WAL replay: nothing reaches the files between the commit and the kill
    GlobalConfiguration.TX_WAL_FLUSH.setValue(1);

    database.command("sql", "CREATE DOCUMENT TYPE " + TYPE + " BUCKETS 1");
    database.command("sql", "CREATE PROPERTY " + TYPE + ".vec ARRAY_OF_FLOATS");
    final Random random = new Random(11);
    final List<float[]> vectors = new ArrayList<>();
    final List<RID> rids = new ArrayList<>();
    database.transaction(() -> {
      for (int i = 0; i < 1_200; i++) {
        final float[] v = LSMIVFVectorIndexTest.gaussian(random, DIMS);
        vectors.add(v);
        rids.add(database.newDocument(TYPE).set("id", i).set("vec", v).save().getIdentity());
      }
    });
    // The build trains 6 centroids over the 1,200 records and writes them in the build's transactions
    database.command("sql", "CREATE INDEX ON " + TYPE + " (vec) LSM_IVF_VECTOR METADATA { dimensions: " + DIMS + ", scanCode: 'INT8' }");

    // Writes after the build: appends to the postings, and one tombstone
    database.transaction(() -> {
      for (int i = 1_200; i < 1_300; i++) {
        final float[] v = LSMIVFVectorIndexTest.gaussian(random, DIMS);
        vectors.add(v);
        rids.add(database.newDocument(TYPE).set("id", i).set("vec", v).save().getIdentity());
      }
      database.command("sql", "DELETE FROM " + TYPE + " WHERE id = 5");
    });

    final LSMIVFVectorIndex before = index();
    final int centroidsBefore = before.getCentroids().size();
    assertThat(centroidsBefore).isEqualTo(6);
    assertThat(before.countEntries()).isEqualTo(1_299);
    final List<RID> expected = before.findNeighbors(vectors.get(1_250), 10, 6, 0, null).stream().map(Pair::getFirst).toList();
    assertThat(expected).hasSize(10).contains(rids.get(1_250));

    ((DatabaseInternal) database).kill();
    database = factory.open();

    final LSMIVFVectorIndex after = index();
    assertThat(after.getCentroids().size()).as("the centroid pages came back through the WAL").isEqualTo(centroidsBefore);
    assertThat(after.countEntries()).as("the appended entries and the tombstone came back through the WAL").isEqualTo(1_299);
    final List<RID> recovered = after.findNeighbors(vectors.get(1_250), 10, 6, 0, null).stream().map(Pair::getFirst).toList();
    assertThat(recovered).containsExactlyElementsOf(expected);
    assertThat(after.findNeighbors(vectors.get(5), 3, 6, 0, null).stream().map(Pair::getFirst).toList()).doesNotContain(rids.get(5));

    // And the index keeps taking writes
    database.transaction(() -> {
      final float[] v = LSMIVFVectorIndexTest.gaussian(random, DIMS);
      vectors.add(v);
      rids.add(database.newDocument(TYPE).set("id", 1_300).set("vec", v).save().getIdentity());
    });
    assertThat(after.countEntries()).isEqualTo(1_300);
    assertThat(after.findNeighbors(vectors.get(1_300), 1, 6, 0, null).getFirst().getFirst()).isEqualTo(rids.get(1_300));
  }

  private LSMIVFVectorIndex index() {
    return (LSMIVFVectorIndex) ((TypeIndex) database.getSchema().getIndexByName(TYPE + "[vec]")).getIndexesOnBuckets()[0];
  }
}
