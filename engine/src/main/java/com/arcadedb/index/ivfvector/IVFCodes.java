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
 * The code arithmetic of a {@code LSM_IVF_VECTOR} index, on primitive arrays and page buffers only: nothing here
 * allocates on the per-entry path. Codes are written big-endian by hand so a page buffer is scored in place.
 * <ul>
 *   <li>{@link #prepare} normalizes the stored vector for COSINE (the dot of two unit vectors is their cosine) and leaves
 *   the other similarities as they are, so the same prepared vector feeds the k-means, the codes and the rerank.</li>
 *   <li>BINARY: bit {@code d} is set when {@code prepared[d] > threshold[d]}; the threshold is the per-dimension mean of
 *   the training sample (0.5 under HAMMING, whose inputs are 0/1 components), so the Hamming distance between two codes
 *   approximates the angle between the centered vectors.</li>
 *   <li>INT8: a per-vector symmetric scale ({@code maxAbs / 127}) followed by one signed byte per dimension; scored
 *   against the float query by dequantizing on the fly.</li>
 * </ul>
 * Scores are "higher is closer": the dot product for COSINE and DOT_PRODUCT, the negated squared L2 distance for
 * EUCLIDEAN, the negated bit count for HAMMING. {@link IVFSimilarity#scoreToDistance} maps them to the reported distance.
 */
public final class IVFCodes {
  public static final int INT8_SCALE_BYTES = 4;

  private IVFCodes() {
  }

  public static int binaryWords(final int dimensions) {
    return (dimensions + 63) >>> 6;
  }

  public static int binaryBytes(final int dimensions) {
    return binaryWords(dimensions) << 3;
  }

  public static int int8Bytes(final int dimensions) {
    return INT8_SCALE_BYTES + dimensions;
  }

  /**
   * The vector as the index stores and scores it: a unit-length copy under COSINE, a 0/1 copy under HAMMING (any
   * component above 0.5 is a set bit), the vector itself otherwise.
   *
   * @return a NEW array for COSINE and HAMMING, {@code vector} itself for the others
   */
  public static float[] prepare(final float[] vector, final IVFSimilarity similarity) {
    switch (similarity) {
    case COSINE -> {
      double norm = 0d;
      for (final float v : vector)
        norm += (double) v * v;
      final float[] out = new float[vector.length];
      if (norm > 0d) {
        final float inv = (float) (1d / Math.sqrt(norm));
        for (int i = 0; i < vector.length; i++)
          out[i] = vector[i] * inv;
      }
      return out;
    }
    case HAMMING -> {
      final float[] out = new float[vector.length];
      for (int i = 0; i < vector.length; i++)
        out[i] = vector[i] > 0.5f ? 1f : 0f;
      return out;
    }
    default -> {
      return vector;
    }
  }
  }

  // ---------------------------------------------------------------- BINARY

  /** Writes the one-bit code of {@code prepared} at {@code buf[off..off+binaryBytes)}. */
  public static void encodeBinary(final float[] prepared, final float[] thresholds, final byte[] buf, int off) {
    final int words = binaryWords(prepared.length);
    for (int w = 0; w < words; w++) {
      long word = 0L;
      final int first = w << 6;
      final int last = Math.min(prepared.length, first + 64);
      for (int d = first; d < last; d++)
        if (prepared[d] > thresholds[d])
          word |= 1L << (d - first);
      putLong(buf, off, word);
      off += 8;
    }
  }

  /** The one-bit code of {@code prepared} as words, for the query side of a scan. */
  public static long[] encodeBinaryWords(final float[] prepared, final float[] thresholds) {
    final int words = binaryWords(prepared.length);
    final long[] out = new long[words];
    for (int w = 0; w < words; w++) {
      long word = 0L;
      final int first = w << 6;
      final int last = Math.min(prepared.length, first + 64);
      for (int d = first; d < last; d++)
        if (prepared[d] > thresholds[d])
          word |= 1L << (d - first);
      out[w] = word;
    }
    return out;
  }

  /** Hamming distance between the query words and the code stored at {@code buf[off..]}. */
  public static int hamming(final long[] query, final byte[] buf, int off) {
    int distance = 0;
    for (final long q : query) {
      distance += Long.bitCount(q ^ getLong(buf, off));
      off += 8;
    }
    return distance;
  }

  // ---------------------------------------------------------------- INT8

  /** Writes the scale and the signed bytes of {@code prepared} at {@code buf[off..off+int8Bytes)}. */
  public static void encodeInt8(final float[] prepared, final byte[] buf, final int off) {
    float maxAbs = 0f;
    for (final float v : prepared) {
      final float a = Math.abs(v);
      if (a > maxAbs)
        maxAbs = a;
    }
    final float scale = maxAbs / 127f;
    putInt(buf, off, Float.floatToRawIntBits(scale));
    final int base = off + INT8_SCALE_BYTES;
    if (scale == 0f) {
      for (int d = 0; d < prepared.length; d++)
        buf[base + d] = 0;
      return;
    }
    final float inv = 1f / scale;
    for (int d = 0; d < prepared.length; d++) {
      int q = Math.round(prepared[d] * inv);
      if (q > 127)
        q = 127;
      else if (q < -127)
        q = -127;
      buf[base + d] = (byte) q;
    }
  }

  /**
   * Scores the float query against the INT8 code at {@code buf[off..]}: the dot product for COSINE and DOT_PRODUCT, the
   * negated squared L2 distance for EUCLIDEAN. {@code querySquaredNorm} is only read for EUCLIDEAN.
   */
  public static float scoreInt8(final float[] query, final float querySquaredNorm, final byte[] buf, final int off,
      final IVFSimilarity similarity) {
    final float scale = Float.intBitsToFloat(getInt(buf, off));
    final int base = off + INT8_SCALE_BYTES;
    final int dims = query.length;
    // Four accumulators: the JIT vectorizes the independent chains where one would serialize on the add
    float a0 = 0f, a1 = 0f, a2 = 0f, a3 = 0f;
    int d = 0;
    for (; d + 3 < dims; d += 4) {
      a0 += query[d] * buf[base + d];
      a1 += query[d + 1] * buf[base + d + 1];
      a2 += query[d + 2] * buf[base + d + 2];
      a3 += query[d + 3] * buf[base + d + 3];
    }
    for (; d < dims; d++)
      a0 += query[d] * buf[base + d];
    final float dot = (a0 + a1 + a2 + a3) * scale;
    if (similarity != IVFSimilarity.EUCLIDEAN)
      return dot;
    // |q - x|^2 = |q|^2 - 2 q.x + |x|^2, with |x|^2 = scale^2 * sum(c^2)
    int s0 = 0, s1 = 0, s2 = 0, s3 = 0;
    d = 0;
    for (; d + 3 < dims; d += 4) {
      final int c0 = buf[base + d], c1 = buf[base + d + 1], c2 = buf[base + d + 2], c3 = buf[base + d + 3];
      s0 += c0 * c0;
      s1 += c1 * c1;
      s2 += c2 * c2;
      s3 += c3 * c3;
    }
    for (; d < dims; d++) {
      final int c = buf[base + d];
      s0 += c * c;
    }
    final float codeSquaredNorm = (s0 + s1 + s2 + s3) * scale * scale;
    return -(querySquaredNorm - 2f * dot + codeSquaredNorm);
  }

  // ---------------------------------------------------------------- float helpers

  public static float dot(final float[] a, final float[] b) {
    float a0 = 0f, a1 = 0f, a2 = 0f, a3 = 0f;
    int d = 0;
    final int n = a.length;
    for (; d + 3 < n; d += 4) {
      a0 += a[d] * b[d];
      a1 += a[d + 1] * b[d + 1];
      a2 += a[d + 2] * b[d + 2];
      a3 += a[d + 3] * b[d + 3];
    }
    for (; d < n; d++)
      a0 += a[d] * b[d];
    return a0 + a1 + a2 + a3;
  }

  /** Dot product of {@code a} against the vector stored at {@code flat[off..off+a.length)}. */
  public static float dot(final float[] a, final float[] flat, final int off) {
    float a0 = 0f, a1 = 0f, a2 = 0f, a3 = 0f;
    int d = 0;
    final int n = a.length;
    for (; d + 3 < n; d += 4) {
      a0 += a[d] * flat[off + d];
      a1 += a[d + 1] * flat[off + d + 1];
      a2 += a[d + 2] * flat[off + d + 2];
      a3 += a[d + 3] * flat[off + d + 3];
    }
    for (; d < n; d++)
      a0 += a[d] * flat[off + d];
    return a0 + a1 + a2 + a3;
  }

  public static float squaredNorm(final float[] a) {
    return dot(a, a);
  }

  /** Squared norm of the vector stored at {@code flat[off..off+dims)}. */
  public static float squaredNorm(final float[] flat, final int off, final int dims) {
    float s = 0f;
    for (int d = 0; d < dims; d++) {
      final float v = flat[off + d];
      s += v * v;
    }
    return s;
  }

  /** The exact "higher is closer" score of two prepared float vectors. */
  public static float exactScore(final float[] query, final float[] prepared, final IVFSimilarity similarity) {
    switch (similarity) {
    case COSINE, DOT_PRODUCT -> {
      return dot(query, prepared);
    }
    case EUCLIDEAN -> {
      float s = 0f;
      for (int d = 0; d < query.length; d++) {
        final float diff = query[d] - prepared[d];
        s += diff * diff;
      }
      return -s;
    }
    case HAMMING -> {
      int h = 0;
      for (int d = 0; d < query.length; d++)
        if ((query[d] > 0.5f) != (prepared[d] > 0.5f))
          h++;
      return -h;
    }
    default -> throw new IllegalStateException("Unknown similarity " + similarity);
    }
  }

  /**
   * The score a BINARY scan assigns to a Hamming distance, for an index that reranks on nothing: the cosine the bit
   * agreement implies under COSINE ({@code 1 - 2 h / dims}), the negated bit count otherwise.
   */
  public static float binaryScanScore(final int hamming, final int dimensions, final IVFSimilarity similarity) {
    if (similarity == IVFSimilarity.COSINE)
      return 1f - 2f * hamming / dimensions;
    return -hamming;
  }

  // ---------------------------------------------------------------- byte helpers (big-endian)

  public static void putLong(final byte[] buf, final int off, final long v) {
    buf[off] = (byte) (v >>> 56);
    buf[off + 1] = (byte) (v >>> 48);
    buf[off + 2] = (byte) (v >>> 40);
    buf[off + 3] = (byte) (v >>> 32);
    buf[off + 4] = (byte) (v >>> 24);
    buf[off + 5] = (byte) (v >>> 16);
    buf[off + 6] = (byte) (v >>> 8);
    buf[off + 7] = (byte) v;
  }

  public static long getLong(final byte[] buf, final int off) {
    return ((long) buf[off] << 56) | ((buf[off + 1] & 0xFFL) << 48) | ((buf[off + 2] & 0xFFL) << 40)
        | ((buf[off + 3] & 0xFFL) << 32) | ((buf[off + 4] & 0xFFL) << 24) | ((buf[off + 5] & 0xFFL) << 16)
        | ((buf[off + 6] & 0xFFL) << 8) | (buf[off + 7] & 0xFFL);
  }

  public static void putInt(final byte[] buf, final int off, final int v) {
    buf[off] = (byte) (v >>> 24);
    buf[off + 1] = (byte) (v >>> 16);
    buf[off + 2] = (byte) (v >>> 8);
    buf[off + 3] = (byte) v;
  }

  public static int getInt(final byte[] buf, final int off) {
    return (buf[off] << 24) | ((buf[off + 1] & 0xFF) << 16) | ((buf[off + 2] & 0xFF) << 8) | (buf[off + 3] & 0xFF);
  }
}
