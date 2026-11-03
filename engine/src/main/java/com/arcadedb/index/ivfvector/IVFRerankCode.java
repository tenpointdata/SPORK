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
 * The code the top {@code k * rerankOversample} candidates of a scan are scored AGAIN with before the answer is cut to
 * {@code k}. {@link #INT8} stores one byte per dimension plus a scale next to the scan code; {@link #NONE} answers the
 * scan scores as they are (HAMMING forces it: the scan is exact there).
 */
public enum IVFRerankCode {
  INT8((byte) 0), NONE((byte) 1);

  private final byte code;

  IVFRerankCode(final byte code) {
    this.code = code;
  }

  public byte code() {
    return code;
  }

  public static IVFRerankCode fromCode(final byte code) {
    for (final IVFRerankCode s : values())
      if (s.code == code)
        return s;
    throw new IllegalArgumentException("Unknown IVF rerank code: " + code);
  }

  public static IVFRerankCode parse(final String value) {
    if (value == null)
      return INT8;
    try {
      return valueOf(value.trim().toUpperCase(Locale.ROOT));
    } catch (final IllegalArgumentException e) {
      throw new IllegalArgumentException("Invalid LSM_IVF_VECTOR rerankCode: '" + value + "'. Supported values: INT8, NONE");
    }
  }
}
