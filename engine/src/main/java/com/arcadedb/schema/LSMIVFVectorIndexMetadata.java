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
package com.arcadedb.schema;

import com.arcadedb.index.IndexException;
import com.arcadedb.index.ivfvector.IVFRerankCode;
import com.arcadedb.index.ivfvector.IVFScanCode;
import com.arcadedb.index.ivfvector.IVFSimilarity;
import com.arcadedb.serializer.json.JSONObject;

import java.util.Set;

/**
 * Metadata of the {@link Schema.INDEX_TYPE#LSM_IVF_VECTOR LSM_IVF_VECTOR} index type (SPANN-style IVF over LSM pages).
 * <p>
 * Modeled on {@link LSMSparseVectorIndexMetadata}: every setting a user may write in the {@code METADATA} clause is a public
 * field, read key by key by {@link #applyUserMetadata} and persisted by the index's {@code toJSON()}.
 * <ul>
 *   <li>{@code dimensions}: the vector length, mandatory and positive.</li>
 *   <li>{@code similarity}: COSINE (default), DOT_PRODUCT, EUCLIDEAN or HAMMING.</li>
 *   <li>{@code nlist}: the number of centroids (posting lists). {@code 0} (default) derives it from
 *   {@code targetPostingSize} at build time: {@code ceil(records / targetPostingSize)}.</li>
 *   <li>{@code targetPostingSize}: entries per posting the auto-derived {@code nlist} aims for (default 200).</li>
 *   <li>{@code scanCode}: BINARY (default), INT8 or PRODUCT (reserved).</li>
 *   <li>{@code rerankCode}: INT8 (default) or NONE.</li>
 *   <li>{@code nprobe}: postings probed per query by default (32); a query overrides it with the {@code nprobe} option.</li>
 *   <li>{@code rerankOversample}: candidates per requested neighbour kept from the scan for the rerank (default 10).</li>
 *   <li>{@code trainingSampleLimit}: vectors the k-means is trained on at most (default 200,000).</li>
 * </ul>
 */
public class LSMIVFVectorIndexMetadata extends IndexMetadata {
  public static final int DEFAULT_TARGET_POSTING_SIZE   = 200;
  public static final int DEFAULT_NPROBE                = 32;
  public static final int DEFAULT_RERANK_OVERSAMPLE     = 10;
  public static final int DEFAULT_TRAINING_SAMPLE_LIMIT = 200_000;
  public static final int MAX_RERANK_OVERSAMPLE         = 1_000;

  private static final Set<String> USER_METADATA_KEYS = Set.of("dimensions", "similarity", "nlist", "targetPostingSize",
      "scanCode", "rerankCode", "nprobe", "rerankOversample", "trainingSampleLimit");

  public int           dimensions;
  public IVFSimilarity similarity          = IVFSimilarity.COSINE;
  public int           nlist;
  public int           targetPostingSize   = DEFAULT_TARGET_POSTING_SIZE;
  public IVFScanCode   scanCode            = IVFScanCode.BINARY;
  public IVFRerankCode rerankCode          = IVFRerankCode.INT8;
  public int           nprobe              = DEFAULT_NPROBE;
  public int           rerankOversample    = DEFAULT_RERANK_OVERSAMPLE;
  public int           trainingSampleLimit = DEFAULT_TRAINING_SAMPLE_LIMIT;

  public LSMIVFVectorIndexMetadata(final String typeName, final String[] propertyNames, final int bucketId) {
    super(typeName, propertyNames, bucketId);
  }

  @Override
  public void fromJSON(final JSONObject metadata) {
    if (metadata.has("typeName"))
      super.fromJSON(metadata);
    dimensions = metadata.getInt("dimensions", 0);
    similarity = IVFSimilarity.parse(metadata.getString("similarity", IVFSimilarity.COSINE.name()));
    nlist = metadata.getInt("nlist", 0);
    targetPostingSize = metadata.getInt("targetPostingSize", DEFAULT_TARGET_POSTING_SIZE);
    scanCode = IVFScanCode.parse(metadata.getString("scanCode", IVFScanCode.BINARY.name()));
    rerankCode = IVFRerankCode.parse(metadata.getString("rerankCode", IVFRerankCode.INT8.name()));
    nprobe = metadata.getInt("nprobe", DEFAULT_NPROBE);
    rerankOversample = metadata.getInt("rerankOversample", DEFAULT_RERANK_OVERSAMPLE);
    trainingSampleLimit = metadata.getInt("trainingSampleLimit", DEFAULT_TRAINING_SAMPLE_LIMIT);
  }

  /** Writes the user-facing settings into {@code json}, the inverse of {@link #fromJSON}. Shared with the index's toJSON(). */
  public void toJSON(final JSONObject json) {
    json.put("dimensions", dimensions);
    json.put("similarity", similarity.name());
    json.put("nlist", nlist);
    json.put("targetPostingSize", targetPostingSize);
    json.put("scanCode", scanCode.name());
    json.put("rerankCode", rerankCode.name());
    json.put("nprobe", nprobe);
    json.put("rerankOversample", rerankOversample);
    json.put("trainingSampleLimit", trainingSampleLimit);
  }

  @Override
  public LSMIVFVectorIndexMetadata copy(final String typeName, final String[] propertyNames, final int bucketId) {
    final LSMIVFVectorIndexMetadata copy = copyCommonTo(new LSMIVFVectorIndexMetadata(typeName, propertyNames, bucketId));
    copy.dimensions = dimensions;
    copy.similarity = similarity;
    copy.nlist = nlist;
    copy.targetPostingSize = targetPostingSize;
    copy.scanCode = scanCode;
    copy.rerankCode = rerankCode;
    copy.nprobe = nprobe;
    copy.rerankOversample = rerankOversample;
    copy.trainingSampleLimit = trainingSampleLimit;
    return copy;
  }

  @Override
  public Set<String> getUserMetadataKeys() {
    return USER_METADATA_KEYS;
  }

  @Override
  protected void applyUserMetadata(final JSONObject json) {
    // Key by key, as the sparse metadata does: an absent key leaves the creation-time default alone
    if (json.has("dimensions"))
      setDimensions(metadataInt(json, "dimensions"));
    if (json.has("similarity"))
      similarity = IVFSimilarity.parse(json.getString("similarity"));
    if (json.has("nlist"))
      setNList(metadataInt(json, "nlist"));
    if (json.has("targetPostingSize"))
      setTargetPostingSize(metadataInt(json, "targetPostingSize"));
    if (json.has("scanCode"))
      scanCode = IVFScanCode.parse(json.getString("scanCode"));
    if (json.has("rerankCode"))
      rerankCode = IVFRerankCode.parse(json.getString("rerankCode"));
    if (json.has("nprobe"))
      setNProbe(metadataInt(json, "nprobe"));
    if (json.has("rerankOversample"))
      setRerankOversample(metadataInt(json, "rerankOversample"));
    if (json.has("trainingSampleLimit"))
      setTrainingSampleLimit(metadataInt(json, "trainingSampleLimit"));
  }

  @Override
  protected Object getUserMetadataValue(final String key) {
    return switch (key) {
      case "dimensions" -> dimensions;
      case "similarity" -> similarity;
      case "nlist" -> nlist;
      case "targetPostingSize" -> targetPostingSize;
      case "scanCode" -> scanCode;
      case "rerankCode" -> rerankCode;
      case "nprobe" -> nprobe;
      case "rerankOversample" -> rerankOversample;
      case "trainingSampleLimit" -> trainingSampleLimit;
      default -> null;
    };
  }

  public void setDimensions(final int dimensions) {
    if (dimensions < 1)
      throw new IndexException("LSM_IVF_VECTOR index requires a positive 'dimensions' setting (got " + dimensions + ")");
    this.dimensions = dimensions;
  }

  public void setNList(final int nlist) {
    if (nlist < 0)
      throw new IndexException("Invalid LSM_IVF_VECTOR nlist: " + nlist + ". Use 0 to derive it from targetPostingSize");
    this.nlist = nlist;
  }

  public void setTargetPostingSize(final int targetPostingSize) {
    if (targetPostingSize < 1)
      throw new IndexException("Invalid LSM_IVF_VECTOR targetPostingSize: " + targetPostingSize + ". Must be >= 1");
    this.targetPostingSize = targetPostingSize;
  }

  public void setNProbe(final int nprobe) {
    if (nprobe < 1)
      throw new IndexException("Invalid LSM_IVF_VECTOR nprobe: " + nprobe + ". Must be >= 1");
    this.nprobe = nprobe;
  }

  public void setRerankOversample(final int rerankOversample) {
    if (rerankOversample < 1 || rerankOversample > MAX_RERANK_OVERSAMPLE)
      throw new IndexException(
          "Invalid LSM_IVF_VECTOR rerankOversample: " + rerankOversample + ". Supported values: 1 to " + MAX_RERANK_OVERSAMPLE);
    this.rerankOversample = rerankOversample;
  }

  public void setTrainingSampleLimit(final int trainingSampleLimit) {
    if (trainingSampleLimit < 1)
      throw new IndexException("Invalid LSM_IVF_VECTOR trainingSampleLimit: " + trainingSampleLimit + ". Must be >= 1");
    this.trainingSampleLimit = trainingSampleLimit;
  }
}
