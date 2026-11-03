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

import com.arcadedb.database.DatabaseInternal;
import com.arcadedb.index.IndexException;
import com.arcadedb.index.ivfvector.IVFRerankCode;
import com.arcadedb.index.ivfvector.IVFScanCode;
import com.arcadedb.index.ivfvector.IVFSimilarity;
import com.arcadedb.serializer.json.JSONObject;

/**
 * Builder for {@link Schema.INDEX_TYPE#LSM_IVF_VECTOR LSM_IVF_VECTOR} indexes. Same shape as
 * {@link TypeLSMSparseVectorIndexBuilder}: every setter writes into a {@link LSMIVFVectorIndexMetadata}.
 */
public class TypeLSMIVFVectorIndexBuilder extends TypeIndexBuilder {

  protected TypeLSMIVFVectorIndexBuilder(final TypeIndexBuilder copyFrom) {
    super(copyFrom, Schema.INDEX_TYPE.LSM_IVF_VECTOR,
        new LSMIVFVectorIndexMetadata(copyFrom.metadata.typeName, copyFrom.metadata.propertyNames.toArray(new String[0]),
            copyFrom.metadata.associatedBucketId));
  }

  protected TypeLSMIVFVectorIndexBuilder(final DatabaseInternal database, final String typeName, final String[] propertyNames) {
    super(database, typeName, propertyNames);
    this.indexType = Schema.INDEX_TYPE.LSM_IVF_VECTOR;
    this.metadata = new LSMIVFVectorIndexMetadata(typeName, propertyNames, -1);
  }

  public TypeLSMIVFVectorIndexBuilder withDimensions(final int dimensions) {
    ivfMetadata().setDimensions(dimensions);
    return this;
  }

  public TypeLSMIVFVectorIndexBuilder withSimilarity(final IVFSimilarity similarity) {
    ivfMetadata().similarity = similarity == null ? IVFSimilarity.COSINE : similarity;
    return this;
  }

  public TypeLSMIVFVectorIndexBuilder withSimilarity(final String similarity) {
    return withSimilarity(IVFSimilarity.parse(similarity));
  }

  public TypeLSMIVFVectorIndexBuilder withNList(final int nlist) {
    ivfMetadata().setNList(nlist);
    return this;
  }

  public TypeLSMIVFVectorIndexBuilder withTargetPostingSize(final int targetPostingSize) {
    ivfMetadata().setTargetPostingSize(targetPostingSize);
    return this;
  }

  public TypeLSMIVFVectorIndexBuilder withScanCode(final IVFScanCode scanCode) {
    ivfMetadata().scanCode = scanCode == null ? IVFScanCode.BINARY : scanCode;
    return this;
  }

  public TypeLSMIVFVectorIndexBuilder withRerankCode(final IVFRerankCode rerankCode) {
    ivfMetadata().rerankCode = rerankCode == null ? IVFRerankCode.INT8 : rerankCode;
    return this;
  }

  public TypeLSMIVFVectorIndexBuilder withNProbe(final int nprobe) {
    ivfMetadata().setNProbe(nprobe);
    return this;
  }

  public TypeLSMIVFVectorIndexBuilder withRerankOversample(final int rerankOversample) {
    ivfMetadata().setRerankOversample(rerankOversample);
    return this;
  }

  public TypeLSMIVFVectorIndexBuilder withTrainingSampleLimit(final int trainingSampleLimit) {
    ivfMetadata().setTrainingSampleLimit(trainingSampleLimit);
    return this;
  }

  @Override
  public TypeLSMIVFVectorIndexBuilder withMetadata(final IndexMetadata metadata) {
    if (metadata != null && !(metadata instanceof LSMIVFVectorIndexMetadata))
      throw new IllegalArgumentException(
          "An LSM_IVF_VECTOR index requires LSMIVFVectorIndexMetadata but got " + metadata.getClass().getName());
    this.metadata = metadata;
    return this;
  }

  public TypeLSMIVFVectorIndexBuilder withMetadata(final JSONObject json) {
    ivfMetadata().fromUserMetadata(json, Schema.INDEX_TYPE.LSM_IVF_VECTOR);
    return this;
  }

  public TypeLSMIVFVectorIndexBuilder withPersistedMetadata(final JSONObject json) {
    if (json != null)
      ivfMetadata().fromJSON(json);
    return this;
  }

  public LSMIVFVectorIndexMetadata getIVFMetadata() {
    return ivfMetadata();
  }

  private LSMIVFVectorIndexMetadata ivfMetadata() {
    if (metadata instanceof LSMIVFVectorIndexMetadata m)
      return m;
    throw new IndexException(
        "IVF vector index metadata expected but was " + (metadata == null ? "null" : metadata.getClass().getSimpleName()));
  }
}
