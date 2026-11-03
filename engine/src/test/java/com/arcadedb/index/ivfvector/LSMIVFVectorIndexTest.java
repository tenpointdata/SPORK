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
import com.arcadedb.index.IndexException;
import com.arcadedb.index.TypeIndex;
import com.arcadedb.query.sql.executor.Result;
import com.arcadedb.query.sql.executor.ResultSet;
import com.arcadedb.schema.DocumentType;
import com.arcadedb.schema.LSMIVFVectorIndexMetadata;
import com.arcadedb.schema.Schema;
import com.arcadedb.schema.Type;
import com.arcadedb.serializer.json.JSONObject;
import com.arcadedb.utility.Pair;
import org.assertj.core.data.Offset;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The {@code LSM_IVF_VECTOR} index end to end: creation by SQL and by the Java API, insert/search/delete round trips,
 * read-your-writes inside a transaction, the allow-list on both plans, reopen from disk, REBUILD INDEX retraining and the
 * similarity functions against a brute-force baseline.
 */
@Tag("vector")
class LSMIVFVectorIndexTest extends TestHelper {
  private static final String TYPE = "Doc";

  @Test
  void createBySqlInsertSearchDelete() {
    database.command("sql", "CREATE DOCUMENT TYPE " + TYPE + " BUCKETS 1");
    database.command("sql", "CREATE PROPERTY " + TYPE + ".vec ARRAY_OF_FLOATS");
    database.command("sql", "CREATE INDEX ON " + TYPE + " (vec) LSM_IVF_VECTOR METADATA { dimensions: 16, similarity: 'COSINE', scanCode: 'INT8' }");

    final TypeIndex typeIndex = (TypeIndex) database.getSchema().getIndexByName(TYPE + "[vec]");
    assertThat(typeIndex.getType()).isEqualTo(Schema.INDEX_TYPE.LSM_IVF_VECTOR);
    final LSMIVFVectorIndex index = (LSMIVFVectorIndex) typeIndex.getIndexesOnBuckets()[0];
    assertThat(index.getIVFMetadata().scanCode).isEqualTo(IVFScanCode.INT8);
    assertThat(index.getIVFMetadata().rerankCode).isEqualTo(IVFRerankCode.INT8);

    final Random random = new Random(1);
    final List<float[]> vectors = new ArrayList<>();
    final List<RID> rids = new ArrayList<>();
    database.transaction(() -> {
      for (int i = 0; i < 200; i++) {
        final float[] v = gaussian(random, 16);
        vectors.add(v);
        rids.add(database.newDocument(TYPE).set("id", i).set("vec", v).save().getIdentity());
      }
    });
    assertThat(index.countEntries()).isEqualTo(200);

    final List<RID> found = neighborsBySql(vectors.get(7), 5, null);
    assertThat(found).hasSize(5);
    assertThat(found.getFirst()).as("the self query returns the record itself first").isEqualTo(rids.get(7));
    final List<RID> truth = bruteForce(vectors.get(7), vectors, rids, 5, IVFSimilarity.COSINE);
    assertThat(found).containsExactlyElementsOf(truth);

    // Deleting the record removes it from the answer and from the count: the entry's liveness bit is cleared in place
    database.transaction(() -> database.command("sql", "DELETE FROM " + TYPE + " WHERE id = 7"));
    assertThat(index.countEntries()).isEqualTo(199);
    final List<RID> afterDelete = neighborsBySql(vectors.get(7), 5, null);
    assertThat(afterDelete).doesNotContain(rids.get(7)).hasSize(5);

    // Updating the vector moves the record: the old entry dies, the new one is found
    database.transaction(() -> database.command("sql", "UPDATE " + TYPE + " SET vec = ? WHERE id = 8", vectors.get(9)));
    assertThat(index.countEntries()).isEqualTo(199);
    final List<RID> afterUpdate = neighborsBySql(vectors.get(9), 2, null);
    assertThat(afterUpdate).containsExactlyInAnyOrder(rids.get(8), rids.get(9));

    final JSONObject json = index.toJSON();
    assertThat(json.getString("type")).isEqualTo("LSM_IVF_VECTOR");
    assertThat(json.getInt("dimensions")).isEqualTo(16);
    assertThat(json.getString("scanCode")).isEqualTo("INT8");
  }

  @Test
  void buildOverExistingRecordsTrainsCentroidsAndMatchesBruteForce() {
    final int dims = 32;
    final Random random = new Random(2);
    final float[][] centers = new float[8][];
    for (int i = 0; i < centers.length; i++)
      centers[i] = gaussian(random, dims);
    final List<float[]> vectors = new ArrayList<>();
    final List<RID> rids = new ArrayList<>();
    database.transaction(() -> {
      final DocumentType type = database.getSchema().buildDocumentType().withName(TYPE).withTotalBuckets(1).create();
      type.createProperty("vec", Type.ARRAY_OF_FLOATS);
      for (int i = 0; i < 3_000; i++) {
        final float[] v = around(centers[random.nextInt(centers.length)], random, 0.3f);
        vectors.add(v);
        rids.add(database.newDocument(TYPE).set("vec", v).save().getIdentity());
      }
    });

    final TypeIndex typeIndex = database.getSchema().buildTypeIndex(TYPE, new String[] { "vec" }).withIVFVectorType().withDimensions(dims)
        .withNList(24).withSimilarity(IVFSimilarity.EUCLIDEAN).withScanCode(IVFScanCode.BINARY).withRerankCode(IVFRerankCode.INT8).create();
    final LSMIVFVectorIndex index = (LSMIVFVectorIndex) typeIndex.getIndexesOnBuckets()[0];
    assertThat(index.countEntries()).isEqualTo(3_000);
    assertThat(index.getCentroids().size()).isEqualTo(24);
    assertThat(index.getStats().get("centroids")).isEqualTo(24L);

    // Every list probed: the binary scan plus the int8 rerank must reproduce the exact answer up to int8 rounding
    int hits = 0;
    final int queries = 50;
    for (int q = 0; q < queries; q++) {
      final float[] query = around(centers[random.nextInt(centers.length)], random, 0.3f);
      final List<RID> truth = bruteForce(query, vectors, rids, 10, IVFSimilarity.EUCLIDEAN);
      final List<Pair<RID, Float>> found = index.findNeighbors(query, 10, 24, 20, null);
      assertThat(found).hasSize(10);
      for (int i = 1; i < found.size(); i++)
        assertThat(found.get(i).getSecond()).isGreaterThanOrEqualTo(found.get(i - 1).getSecond());
      final Set<RID> truthSet = new HashSet<>(truth);
      for (final Pair<RID, Float> p : found)
        if (truthSet.contains(p.getFirst()))
          hits++;
    }
    assertThat((double) hits / (queries * 10)).as("recall@10 with every list probed").isGreaterThanOrEqualTo(0.95);

    // Few lists probed still finds the record itself: it sits in the list its own vector is assigned to
    final List<Pair<RID, Float>> self = index.findNeighbors(vectors.get(100), 1, 1, 1, null);
    assertThat(self).hasSize(1);
    assertThat(self.getFirst().getFirst()).isEqualTo(rids.get(100));
    assertThat(self.getFirst().getSecond()).isCloseTo(0f, Offset.offset(0.05f));
  }

  @Test
  void readsOwnWritesInsideTheTransaction() {
    createIndexedType(8, "COSINE", "BINARY");
    final float[] a = { 1, 0, 0, 0, 0, 0, 0, 0 };
    final float[] b = { 0, 1, 0, 0, 0, 0, 0, 0 };
    final float[] c = { 0, 0, 1, 0, 0, 0, 0, 0 };
    final RID[] ridA = new RID[1];
    database.transaction(() -> ridA[0] = database.newDocument(TYPE).set("id", 1).set("vec", a).save().getIdentity());

    database.begin();
    final RID ridB = database.newDocument(TYPE).set("id", 2).set("vec", b).save().getIdentity();
    List<RID> found = neighborsBySql(b, 1, null);
    assertThat(found).as("the transaction sees its own uncommitted insert").containsExactly(ridB);
    // An update inside the transaction supersedes the committed entry
    database.command("sql", "UPDATE " + TYPE + " SET vec = ? WHERE id = 1", c);
    found = neighborsBySql(c, 1, null);
    assertThat(found).containsExactly(ridA[0]);
    found = neighborsBySql(a, 2, null);
    assertThat(found).as("the committed entry of the updated record is hidden").doesNotContain(ridA[0]);
    database.rollback();

    found = neighborsBySql(b, 2, null);
    assertThat(found).as("a rolled back insert leaves nothing behind").containsExactly(ridA[0]);
    found = neighborsBySql(a, 1, null);
    assertThat(found).containsExactly(ridA[0]);
  }

  @Test
  void allowListRestrictsTheAnswerOnBothPlans() {
    createIndexedType(16, "COSINE", "BINARY");
    final Random random = new Random(3);
    final List<float[]> vectors = new ArrayList<>();
    final List<RID> rids = new ArrayList<>();
    final int total = LSMIVFVectorIndex.EXACT_ALLOWLIST_MAX + 1_000;
    database.transaction(() -> {
      for (int i = 0; i < total; i++) {
        final float[] v = gaussian(random, 16);
        vectors.add(v);
        rids.add(database.newDocument(TYPE).set("id", i).set("vec", v).save().getIdentity());
      }
    });
    final LSMIVFVectorIndex index = (LSMIVFVectorIndex) ((TypeIndex) database.getSchema().getIndexByName(TYPE + "[vec]")).getIndexesOnBuckets()[0];

    // Small allow-list: scored exactly off the records
    final Set<RID> small = new HashSet<>(rids.subList(0, 50));
    final List<Pair<RID, Float>> exact = index.findNeighbors(vectors.get(500), 10, 0, 0, small);
    assertThat(exact).hasSize(10);
    for (final Pair<RID, Float> p : exact)
      assertThat(small).contains(p.getFirst());
    assertThat(exact.stream().map(Pair::getFirst).toList())
        .containsExactlyElementsOf(bruteForce(vectors.get(500), vectors.subList(0, 50), rids.subList(0, 50), 10, IVFSimilarity.COSINE));

    // Large allow-list: applied during the posting scan
    final Set<RID> large = new HashSet<>(rids.subList(0, LSMIVFVectorIndex.EXACT_ALLOWLIST_MAX + 500));
    final List<Pair<RID, Float>> scanned = index.findNeighbors(vectors.get(total - 1), 10, 0, 0, large);
    assertThat(scanned).hasSize(10);
    for (final Pair<RID, Float> p : scanned)
      assertThat(large).contains(p.getFirst());
    assertThat(scanned.stream().map(Pair::getFirst).toList()).doesNotContain(rids.get(total - 1));

    // Through SQL, the `filter` option
    final List<RID> bySql = neighborsBySql(vectors.get(500), 3, Map.of("filter", new ArrayList<>(rids.subList(0, 50))));
    assertThat(bySql).hasSize(3).isSubsetOf(small);

    // An empty allow-list matches nothing
    assertThat(index.findNeighbors(vectors.get(500), 10, 0, 0, Set.of())).isEmpty();
  }

  @Test
  void survivesReopenAndKeepsIndexingAfterIt() {
    createIndexedType(12, "DOT_PRODUCT", "INT8");
    final Random random = new Random(4);
    final List<float[]> vectors = new ArrayList<>();
    final List<RID> rids = new ArrayList<>();
    database.transaction(() -> {
      for (int i = 0; i < 500; i++) {
        final float[] v = gaussian(random, 12);
        vectors.add(v);
        rids.add(database.newDocument(TYPE).set("id", i).set("vec", v).save().getIdentity());
      }
    });
    database.command("sql", "REBUILD INDEX `" + TYPE + "[vec]`");

    reopenDatabase();

    final TypeIndex typeIndex = (TypeIndex) database.getSchema().getIndexByName(TYPE + "[vec]");
    assertThat(typeIndex.getType()).isEqualTo(Schema.INDEX_TYPE.LSM_IVF_VECTOR);
    final LSMIVFVectorIndex index = (LSMIVFVectorIndex) typeIndex.getIndexesOnBuckets()[0];
    assertThat(index.getIVFMetadata().similarity).isEqualTo(IVFSimilarity.DOT_PRODUCT);
    assertThat(index.getIVFMetadata().scanCode).isEqualTo(IVFScanCode.INT8);
    assertThat(index.countEntries()).isEqualTo(500);
    assertThat(index.getCentroids().size()).isEqualTo(3); // 500 records at 200 per posting

    final List<RID> found = neighborsBySql(vectors.get(42), 5, Map.of("nprobe", 3));
    assertThat(found).containsExactlyElementsOf(bruteForce(vectors.get(42), vectors, rids, 5, IVFSimilarity.DOT_PRODUCT));

    database.transaction(() -> {
      final float[] v = gaussian(random, 12);
      vectors.add(v);
      rids.add(database.newDocument(TYPE).set("id", 500).set("vec", v).save().getIdentity());
    });
    assertThat(index.countEntries()).isEqualTo(501);
    assertThat(neighborsBySql(vectors.get(500), 1, null)).containsExactly(rids.get(500));
  }

  @Test
  void rebuildIndexRetrainsTheFlatLayout() {
    createIndexedType(8, "COSINE", "BINARY");
    final LSMIVFVectorIndex before = (LSMIVFVectorIndex) ((TypeIndex) database.getSchema().getIndexByName(TYPE + "[vec]")).getIndexesOnBuckets()[0];
    final Random random = new Random(5);
    final List<float[]> vectors = new ArrayList<>();
    final List<RID> rids = new ArrayList<>();
    database.transaction(() -> {
      for (int i = 0; i < 1_000; i++) {
        final float[] v = gaussian(random, 8);
        vectors.add(v);
        rids.add(database.newDocument(TYPE).set("id", i).set("vec", v).save().getIdentity());
      }
    });
    assertThat(before.getCentroids().size()).as("an index created over an empty type starts flat").isEqualTo(1);
    assertThat(before.countEntries()).isEqualTo(1_000);
    assertThat(neighborsBySql(vectors.get(3), 1, null)).containsExactly(rids.get(3));

    database.command("sql", "REBUILD INDEX `" + TYPE + "[vec]`");

    final LSMIVFVectorIndex after = (LSMIVFVectorIndex) ((TypeIndex) database.getSchema().getIndexByName(TYPE + "[vec]")).getIndexesOnBuckets()[0];
    assertThat(after.getCentroids().size()).isEqualTo(5);
    assertThat(after.countEntries()).isEqualTo(1_000);
    assertThat(neighborsBySql(vectors.get(3), 1, null)).containsExactly(rids.get(3));
    assertThatThrownBy(() -> before.findNeighbors(vectors.get(3), 1, 0, 0, null)).isInstanceOf(IndexException.class);
  }

  @Test
  void hammingSimilarityIsExactOnBits() {
    createIndexedType(64, "HAMMING", "BINARY");
    final LSMIVFVectorIndex index = (LSMIVFVectorIndex) ((TypeIndex) database.getSchema().getIndexByName(TYPE + "[vec]")).getIndexesOnBuckets()[0];
    assertThat(index.getIVFMetadata().rerankCode).as("nothing to rerank with: the bits are the vector").isEqualTo(IVFRerankCode.NONE);
    final Random random = new Random(6);
    final List<float[]> vectors = new ArrayList<>();
    final List<RID> rids = new ArrayList<>();
    database.transaction(() -> {
      for (int i = 0; i < 300; i++) {
        final float[] bits = new float[64];
        for (int d = 0; d < 64; d++)
          bits[d] = random.nextBoolean() ? 1f : 0f;
        vectors.add(bits);
        rids.add(database.newDocument(TYPE).set("vec", bits).save().getIdentity());
      }
    });
    final float[] query = vectors.get(10).clone();
    query[0] = 1f - query[0];
    query[5] = 1f - query[5];
    final List<Pair<RID, Float>> found = index.findNeighbors(query, 5, 0, 0, null);
    assertThat(found.getFirst().getFirst()).isEqualTo(rids.get(10));
    assertThat(found.getFirst().getSecond()).as("the distance is the number of differing bits").isEqualTo(2f);
    assertThat(found.stream().map(Pair::getFirst).toList()).containsExactlyElementsOf(bruteForce(query, vectors, rids, 5, IVFSimilarity.HAMMING));
  }

  @Test
  void productScanCodeIsRefusedByTheSpike() {
    database.command("sql", "CREATE DOCUMENT TYPE " + TYPE + " BUCKETS 1");
    database.command("sql", "CREATE PROPERTY " + TYPE + ".vec ARRAY_OF_FLOATS");
    assertThatThrownBy(() -> database.command("sql",
        "CREATE INDEX ON " + TYPE + " (vec) LSM_IVF_VECTOR METADATA { dimensions: 16, scanCode: 'PRODUCT' }"))
        .hasMessageContaining("PRODUCT");
    assertThatThrownBy(() -> database.command("sql", "CREATE INDEX ON " + TYPE + " (vec) LSM_IVF_VECTOR"))
        .hasMessageContaining("dimensions");
    assertThatThrownBy(() -> database.command("sql", "CREATE INDEX ON " + TYPE + " (vec) LSM_IVF_VECTOR METADATA { dimensions: 16, bogus: 1 }"))
        .hasMessageContaining("bogus");
  }

  @Test
  void metadataRoundTripsThroughJson() {
    final LSMIVFVectorIndexMetadata metadata = new LSMIVFVectorIndexMetadata(TYPE, new String[] { "vec" }, -1);
    metadata.fromUserMetadata(new JSONObject().put("dimensions", 256).put("similarity", "euclidean").put("nlist", 100)
        .put("targetPostingSize", 150).put("scanCode", "int8").put("rerankCode", "none").put("nprobe", 8).put("rerankOversample", 4)
        .put("trainingSampleLimit", 5000), Schema.INDEX_TYPE.LSM_IVF_VECTOR);
    final JSONObject json = new JSONObject();
    metadata.toJSON(json);
    final LSMIVFVectorIndexMetadata read = new LSMIVFVectorIndexMetadata(TYPE, new String[] { "vec" }, -1);
    read.fromJSON(json);
    assertThat(read.dimensions).isEqualTo(256);
    assertThat(read.similarity).isEqualTo(IVFSimilarity.EUCLIDEAN);
    assertThat(read.nlist).isEqualTo(100);
    assertThat(read.targetPostingSize).isEqualTo(150);
    assertThat(read.scanCode).isEqualTo(IVFScanCode.INT8);
    assertThat(read.rerankCode).isEqualTo(IVFRerankCode.NONE);
    assertThat(read.nprobe).isEqualTo(8);
    assertThat(read.rerankOversample).isEqualTo(4);
    assertThat(read.trainingSampleLimit).isEqualTo(5000);
    assertThat(read.findUserSettingMismatches(json, Schema.INDEX_TYPE.LSM_IVF_VECTOR)).isEmpty();
  }

  // ---------------------------------------------------------------- helpers

  private void createIndexedType(final int dims, final String similarity, final String scanCode) {
    database.command("sql", "CREATE DOCUMENT TYPE " + TYPE + " BUCKETS 1");
    database.command("sql", "CREATE PROPERTY " + TYPE + ".vec ARRAY_OF_FLOATS");
    database.command("sql", "CREATE INDEX ON " + TYPE + " (vec) LSM_IVF_VECTOR METADATA { dimensions: " + dims + ", similarity: '" + similarity
        + "', scanCode: '" + scanCode + "' }");
  }

  private List<RID> neighborsBySql(final float[] query, final int k, final Map<String, Object> options) {
    final List<RID> found = new ArrayList<>();
    try (final ResultSet rs = options == null ?
        database.query("sql", "SELECT expand(vector.neighbors('" + TYPE + "[vec]', ?, ?))", query, k) :
        database.query("sql", "SELECT expand(vector.neighbors('" + TYPE + "[vec]', ?, ?, ?))", query, k, options)) {
      while (rs.hasNext()) {
        final Result row = rs.next();
        found.add(row.getIdentity().get());
        assertThat(row.<Object>getProperty("distance")).isNotNull();
      }
    }
    return found;
  }

  static List<RID> bruteForce(final float[] query, final List<float[]> vectors, final List<RID> rids, final int k, final IVFSimilarity similarity) {
    final float[] q = IVFCodes.prepare(query, similarity);
    final List<Pair<RID, Float>> scored = new ArrayList<>(vectors.size());
    for (int i = 0; i < vectors.size(); i++)
      scored.add(new Pair<>(rids.get(i), IVFCodes.exactScore(q, IVFCodes.prepare(vectors.get(i), similarity), similarity)));
    scored.sort((x, y) -> {
      final int c = Float.compare(y.getSecond(), x.getSecond());
      return c != 0 ? c : x.getFirst().compareTo(y.getFirst());
    });
    final List<RID> out = new ArrayList<>(k);
    for (int i = 0; i < Math.min(k, scored.size()); i++)
      out.add(scored.get(i).getFirst());
    return out;
  }

  static float[] gaussian(final Random random, final int dims) {
    final float[] v = new float[dims];
    for (int d = 0; d < dims; d++)
      v[d] = (float) random.nextGaussian();
    return v;
  }

  static float[] around(final float[] center, final Random random, final float spread) {
    final float[] v = new float[center.length];
    for (int d = 0; d < center.length; d++)
      v[d] = center[d] + spread * (float) random.nextGaussian();
    return v;
  }
}
