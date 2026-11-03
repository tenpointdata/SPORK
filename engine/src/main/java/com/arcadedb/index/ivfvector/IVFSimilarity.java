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

import java.util.Locale;

/**
 * Similarity functions of a {@code LSM_IVF_VECTOR} index. The index scores "higher is closer" internally and maps the
 * final score to the distance convention of {@code LSM_VECTOR} ({@code vector.neighbors} answers a {@code distance}
 * column that sorts ascending), so a caller switching index types sees the same numbers for the same vectors:
 * {@code 2 * (1 - cos)} for COSINE, the squared L2 distance for EUCLIDEAN, the negated dot product for DOT_PRODUCT and
 * the number of differing bits for HAMMING.
 */
public enum IVFSimilarity {
  COSINE((byte) 0), DOT_PRODUCT((byte) 1), EUCLIDEAN((byte) 2), HAMMING((byte) 3);

  private final byte code;

  IVFSimilarity(final byte code) {
    this.code = code;
  }

  public byte code() {
    return code;
  }

  public static IVFSimilarity fromCode(final byte code) {
    for (final IVFSimilarity s : values())
      if (s.code == code)
        return s;
    throw new IllegalArgumentException("Unknown IVF similarity code: " + code);
  }

  public static IVFSimilarity parse(final String value) {
    if (value == null)
      return COSINE;
    final String normalized = value.trim().toUpperCase(Locale.ROOT);
    try {
      return valueOf(normalized);
    } catch (final IllegalArgumentException e) {
      throw new IllegalArgumentException(
          "Invalid LSM_IVF_VECTOR similarity: '" + value + "'. Supported values: COSINE, DOT_PRODUCT, EUCLIDEAN, HAMMING");
    }
  }

  /**
   * Maps an internal "higher is closer" score to the distance {@code vector.neighbors} reports.
   *
   * @param score for COSINE the cosine itself (the index normalizes its vectors), for DOT_PRODUCT the dot product, for
   *              EUCLIDEAN the NEGATED squared distance and for HAMMING the negated bit count
   */
  public float scoreToDistance(final float score) {
    return switch (this) {
      case COSINE -> 2.0f * (1.0f - score);
      case DOT_PRODUCT -> -score;
      case EUCLIDEAN, HAMMING -> -score;
    };
  }
}
