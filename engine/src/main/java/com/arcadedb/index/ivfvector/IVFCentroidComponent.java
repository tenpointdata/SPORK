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

import com.arcadedb.database.DatabaseInternal;
import com.arcadedb.engine.ComponentFactory;
import com.arcadedb.engine.ComponentFile;
import com.arcadedb.engine.PaginatedComponent;

import java.io.IOException;

/**
 * The paged file holding the centroids and the posting directory of a {@code LSM_IVF_VECTOR} index ({@code .ivfcent}).
 * Page 0 is the header, pages {@code 1..streamPages} the serialized {@link IVFCentroids}, the pages after them the
 * directory: one {@code (headPage, tailPage, liveCount)} triple per centroid. See {@link IVFPostingStore} for the layout.
 */
public class IVFCentroidComponent extends PaginatedComponent {
  public static final String FILE_EXT        = "ivfcent";
  public static final int    CURRENT_VERSION = 1;

  public IVFCentroidComponent(final DatabaseInternal database, final String name, final String filePath, final ComponentFile.MODE mode,
      final int pageSize) throws IOException {
    super(database, name, filePath, FILE_EXT, mode, pageSize, CURRENT_VERSION);
  }

  public IVFCentroidComponent(final DatabaseInternal database, final String name, final String filePath, final int id,
      final ComponentFile.MODE mode, final int pageSize, final int version) throws IOException {
    super(database, name, filePath, id, mode, pageSize, version);
  }

  public static class PaginatedComponentFactoryHandler implements ComponentFactory.PaginatedComponentFactoryHandler {
    @Override
    public PaginatedComponent createOnLoad(final DatabaseInternal database, final String name, final String filePath, final int id,
        final ComponentFile.MODE mode, final int pageSize, final int version) throws IOException {
      return new IVFCentroidComponent(database, name, filePath, id, mode, pageSize, version);
    }
  }

  @Override
  public Object getMainComponent() {
    return this;
  }
}
