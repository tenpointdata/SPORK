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
 * The code a posting entry of a {@code LSM_IVF_VECTOR} index is SCANNED with: every entry of every probed posting pays
 * one comparison on this code, so it is the smallest one the similarity tolerates.
 * <ul>
 *   <li>{@link #BINARY}: one bit per dimension, the sign of the centered component; Hamming distance via
 *   {@code Long.bitCount}. 32 bytes for 256 dimensions.</li>
 *   <li>{@link #INT8}: one byte per dimension plus a per-vector scale; scored against the float query directly. With
 *   this scan code a rerank code is redundant and not stored.</li>
 *   <li>{@link #PRODUCT}: product quantization, reserved. Not implemented by the spike: creating an index with it is
 *   refused with a message saying so.</li>
 * </ul>
 */
public enum IVFScanCode {
  BINARY((byte) 0), INT8((byte) 1), PRODUCT((byte) 2);

  private final byte code;

  IVFScanCode(final byte code) {
    this.code = code;
  }

  public byte code() {
    return code;
  }

  public static IVFScanCode fromCode(final byte code) {
    for (final IVFScanCode s : values())
      if (s.code == code)
        return s;
    throw new IllegalArgumentException("Unknown IVF scan code: " + code);
  }

  public static IVFScanCode parse(final String value) {
    if (value == null)
      return BINARY;
    try {
      return valueOf(value.trim().toUpperCase(Locale.ROOT));
    } catch (final IllegalArgumentException e) {
      throw new IllegalArgumentException(
          "Invalid LSM_IVF_VECTOR scanCode: '" + value + "'. Supported values: BINARY, INT8, PRODUCT");
    }
  }
}
