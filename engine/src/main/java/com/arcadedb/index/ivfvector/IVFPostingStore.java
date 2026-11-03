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
import com.arcadedb.database.TransactionContext;
import com.arcadedb.engine.BasePage;
import com.arcadedb.engine.MutablePage;
import com.arcadedb.engine.PageId;
import com.arcadedb.engine.PaginatedComponent;
import com.arcadedb.index.IndexException;

import java.io.IOException;

/**
 * The page layout of a {@code LSM_IVF_VECTOR} index: every per-item byte lives in the pages of two
 * {@link PaginatedComponent}s and every write goes through the transaction, so the WAL, the crash recovery and the HA
 * page replication carry them exactly as they carry a bucket page. Nothing per item is resident; the only heap state is
 * the {@link IVFCentroids} loaded from the centroid component and checked against its generation on every search.
 *
 * <h3>Centroid component ({@code .ivfcent})</h3>
 * <pre>
 * page 0        header: magic, version, generation (long), dims, k, streamPages, dirFirstPage, dirPerPage, streamBytes
 * 1..streamPages the serialized IVFCentroids, filling each page
 * dirFirstPage.. the directory: per centroid {headPage int, tailPage int, liveCount int}, dirPerPage per page
 * </pre>
 *
 * <h3>Posting component ({@code .ivfpost})</h3>
 * <pre>
 * page 0        header: magic, version, entrySize, scanBytes, rerankBytes
 * page n &gt; 0  one centroid's chain link: centroid int, nextPage int, entryCount int, liveCount int, then entries
 * entry         flags byte (bit 0 = live), bucketId int, position long, scan code, rerank code
 * </pre>
 * Entries are fixed size, so a posting is scanned straight off the page buffer and a delete flips one byte in place
 * (the "liveness bit"). Appends go to the centroid's tail page; a full tail links a new page and the directory's tail
 * pointer moves, which is the only directory write an insert ever makes. Posting split on overflow (SPFresh) is not
 * implemented by the spike: a posting grows as a chain of pages.
 * <p>
 * Reads of the committed state (searches) go through the page manager, never the transaction, so a search inside a
 * transaction costs that transaction no pinned pages; the transaction's own uncommitted vectors are answered by the
 * {@link IVFTransactionOverlay}. Writes and the reads that serve them (the tail page, the entry a delete flips) go
 * through the transaction, because they run at commit replay and must see the pages this same commit created.
 */
final class IVFPostingStore {
  static final int CENTROID_MAGIC = 0x49564643; // "IVFC"
  static final int POSTING_MAGIC  = 0x49564650; // "IVFP"
  static final int FORMAT_VERSION = 1;

  // centroid header page offsets
  private static final int H_MAGIC        = 0;
  private static final int H_VERSION      = 4;
  private static final int H_GENERATION   = 8;
  private static final int H_DIMS         = 16;
  private static final int H_K            = 20;
  private static final int H_STREAM_PAGES = 24;
  private static final int H_DIR_FIRST    = 28;
  private static final int H_DIR_PER_PAGE = 32;
  private static final int H_STREAM_BYTES = 36;

  static final int DIR_ENTRY_BYTES = 12;

  // posting page offsets
  static final int P_CENTROID = 0;
  static final int P_NEXT     = 4;
  static final int P_COUNT    = 8;
  static final int P_LIVE     = 12;
  static final int P_ENTRIES  = 16;

  static final int ENTRY_FLAGS    = 0;
  static final int ENTRY_BUCKET   = 1;
  static final int ENTRY_POSITION = 5;
  static final int ENTRY_CODES    = 13;
  static final byte FLAG_LIVE     = 1;

  private static final int NO_PAGE = -1;

  private final DatabaseInternal     database;
  private final IVFCentroidComponent centroidComponent;
  private final IVFPostingComponent  postingComponent;
  private final int                  pageSize;
  private final int                  contentSize;
  private final int                  scanBytes;
  private final int                  rerankBytes;
  private final int                  entrySize;
  private final int                  entriesPerPage;
  private final int                  dirPerPage;

  private volatile IVFCentroids resident;

  /** Visits one entry of a posting, in place on the page buffer: {@code off} is the entry's first byte (its flags). */
  interface EntryVisitor {
    void entry(byte[] buf, int off, int page, int slot);
  }

  IVFPostingStore(final DatabaseInternal database, final IVFCentroidComponent centroidComponent,
      final IVFPostingComponent postingComponent, final int scanBytes, final int rerankBytes) {
    this.database = database;
    this.centroidComponent = centroidComponent;
    this.postingComponent = postingComponent;
    this.pageSize = postingComponent.getPageSize();
    this.contentSize = pageSize - BasePage.PAGE_HEADER_SIZE;
    this.scanBytes = scanBytes;
    this.rerankBytes = rerankBytes;
    this.entrySize = ENTRY_CODES + scanBytes + rerankBytes;
    this.entriesPerPage = (contentSize - P_ENTRIES) / entrySize;
    this.dirPerPage = contentSize / DIR_ENTRY_BYTES;
    if (entriesPerPage < 1)
      throw new IndexException("IVF posting entry of " + entrySize + " bytes does not fit a page of " + pageSize + " bytes");
  }

  int entrySize() {
    return entrySize;
  }

  int scanBytes() {
    return scanBytes;
  }

  int rerankBytes() {
    return rerankBytes;
  }

  int entriesPerPage() {
    return entriesPerPage;
  }

  int contentSize() {
    return contentSize;
  }

  IVFCentroidComponent centroidComponent() {
    return centroidComponent;
  }

  IVFPostingComponent postingComponent() {
    return postingComponent;
  }

  // ---------------------------------------------------------------- centroids

  /**
   * The centroids of the committed state, loaded from the pages on the first call and whenever the generation written in
   * the header differs from the resident copy's (a {@code REBUILD} on this node, or pages replicated from another one).
   * {@code null} while nothing has ever been written.
   */
  IVFCentroids centroids() {
    final IVFCentroids current = resident;
    if (centroidComponent.getCommittedPageCount() == 0)
      return current;
    try {
      final BasePage header = committedPage(centroidComponent, 0);
      if (header.readInt(H_MAGIC) != CENTROID_MAGIC)
        return current;
      final long generation = header.readLong(H_GENERATION);
      if (current != null && current.generation() == generation)
        return current;
      final IVFCentroids loaded = loadCentroids(header);
      resident = loaded;
      return loaded;
    } catch (final IOException e) {
      throw new IndexException("Error on reading the IVF centroids of '" + centroidComponent.getName() + "'", e);
    }
  }

  /** The resident copy, whatever the pages say: what a build that has trained but not committed yet assigns with. */
  IVFCentroids residentCentroids() {
    return resident;
  }

  private IVFCentroids loadCentroids(final BasePage header) throws IOException {
    final int streamPages = header.readInt(H_STREAM_PAGES);
    final int streamBytes = header.readInt(H_STREAM_BYTES);
    final byte[] bytes = new byte[streamBytes];
    int copied = 0;
    for (int p = 1; p <= streamPages && copied < streamBytes; p++) {
      final BasePage page = committedPage(centroidComponent, p);
      final int len = Math.min(contentSize, streamBytes - copied);
      page.readByteArray(0, bytes, copied, len);
      copied += len;
    }
    return IVFCentroids.fromBytes(bytes);
  }

  /**
   * Writes {@code centroids} and an EMPTY directory for them to the centroid component, in the active transaction, and
   * makes them the resident copy. Every posting chain the directory pointed at before is forgotten: the caller rebuilds
   * them (the index build does) or starts from no entries.
   */
  void writeCentroids(final IVFCentroids centroids) {
    final TransactionContext tx = activeTransaction();
    try {
      final byte[] stream = centroids.toBytes();
      final int streamPages = (stream.length + contentSize - 1) / contentSize;
      final int dirFirst = 1 + streamPages;
      final int dirPages = Math.max(1, (centroids.size() + dirPerPage - 1) / dirPerPage);

      final MutablePage header = writablePage(tx, centroidComponent, 0);
      header.writeInt(H_MAGIC, CENTROID_MAGIC);
      header.writeInt(H_VERSION, FORMAT_VERSION);
      header.writeLong(H_GENERATION, centroids.generation());
      header.writeInt(H_DIMS, centroids.dimensions());
      header.writeInt(H_K, centroids.size());
      header.writeInt(H_STREAM_PAGES, streamPages);
      header.writeInt(H_DIR_FIRST, dirFirst);
      header.writeInt(H_DIR_PER_PAGE, dirPerPage);
      header.writeInt(H_STREAM_BYTES, stream.length);

      for (int p = 0; p < streamPages; p++) {
        final MutablePage page = writablePage(tx, centroidComponent, 1 + p);
        final int from = p * contentSize;
        page.writeByteArray(0, stream, from, Math.min(contentSize, stream.length - from));
      }

      final byte[] emptyDirectory = new byte[dirPerPage * DIR_ENTRY_BYTES];
      for (int i = 0; i < dirPerPage; i++) {
        IVFCodes.putInt(emptyDirectory, i * DIR_ENTRY_BYTES, NO_PAGE);
        IVFCodes.putInt(emptyDirectory, i * DIR_ENTRY_BYTES + 4, NO_PAGE);
      }
      for (int p = 0; p < dirPages; p++) {
        final MutablePage page = writablePage(tx, centroidComponent, dirFirst + p);
        page.writeByteArray(0, emptyDirectory);
      }
      resident = centroids;
    } catch (final IOException e) {
      throw new IndexException("Error on writing the IVF centroids of '" + centroidComponent.getName() + "'", e);
    }
  }

  /** Writes the posting header page when the component is empty. Idempotent, in the active transaction. */
  void ensurePostingHeader() {
    final TransactionContext tx = activeTransaction();
    if (postingComponent.getTotalPages() > 0)
      return;
    final MutablePage header = tx.addPage(new PageId(database, postingComponent.getFileId(), 0), pageSize);
    header.writeInt(0, POSTING_MAGIC);
    header.writeInt(4, FORMAT_VERSION);
    header.writeInt(8, entrySize);
    header.writeInt(12, scanBytes);
    header.writeInt(16, rerankBytes);
  }

  // ---------------------------------------------------------------- directory

  private int dirPage(final BasePage header, final int centroid) {
    return header.readInt(H_DIR_FIRST) + centroid / header.readInt(H_DIR_PER_PAGE);
  }

  private int dirOffset(final BasePage header, final int centroid) {
    return (centroid % header.readInt(H_DIR_PER_PAGE)) * DIR_ENTRY_BYTES;
  }

  /** The number of centroids the committed directory holds, 0 before anything was written. */
  int directorySize() {
    if (centroidComponent.getCommittedPageCount() == 0)
      return 0;
    try {
      final BasePage header = committedPage(centroidComponent, 0);
      return header.readInt(H_MAGIC) == CENTROID_MAGIC ? header.readInt(H_K) : 0;
    } catch (final IOException e) {
      throw new IndexException("Error on reading the IVF directory of '" + centroidComponent.getName() + "'", e);
    }
  }

  /** Sum of the live counts of every posting, from the committed directory: a full read of the directory pages. */
  long liveEntries() {
    if (centroidComponent.getCommittedPageCount() == 0)
      return 0L;
    try {
      final BasePage header = committedPage(centroidComponent, 0);
      if (header.readInt(H_MAGIC) != CENTROID_MAGIC)
        return 0L;
      final int k = header.readInt(H_K);
      long total = 0L;
      for (int c = 0; c < k; c++) {
        final BasePage dir = committedPage(centroidComponent, dirPage(header, c));
        total += dir.readInt(dirOffset(header, c) + 8);
      }
      return total;
    } catch (final IOException e) {
      throw new IndexException("Error on reading the IVF directory of '" + centroidComponent.getName() + "'", e);
    }
  }

  /** The number of pages a posting's chain has in the committed state, for the stats and the tests. */
  int postingPages(final int centroid) {
    if (centroidComponent.getCommittedPageCount() == 0)
      return 0;
    try {
      final BasePage header = committedPage(centroidComponent, 0);
      final BasePage dir = committedPage(centroidComponent, dirPage(header, centroid));
      int page = dir.readInt(dirOffset(header, centroid));
      int pages = 0;
      while (page != NO_PAGE) {
        pages++;
        page = committedPage(postingComponent, page).readInt(P_NEXT);
      }
      return pages;
    } catch (final IOException e) {
      throw new IndexException("Error on reading the IVF posting of '" + postingComponent.getName() + "'", e);
    }
  }

  // ---------------------------------------------------------------- writes (commit replay)

  /** Appends one live entry to the posting of {@code centroid}, in the active transaction. */
  void appendEntry(final int centroid, final int bucketId, final long position, final byte[] codes) {
    final TransactionContext tx = activeTransaction();
    try {
      ensurePostingHeader();
      final BasePage header = tx.getPage(new PageId(database, centroidComponent.getFileId(), 0), pageSize);
      final int dirPageNum = dirPage(header, centroid);
      final int dirOff = dirOffset(header, centroid);
      BasePage dir = tx.getPage(new PageId(database, centroidComponent.getFileId(), dirPageNum), pageSize);
      int tail = dir.readInt(dirOff + 4);

      MutablePage page = null;
      if (tail != NO_PAGE) {
        final BasePage tailPage = tx.getPage(new PageId(database, postingComponent.getFileId(), tail), pageSize);
        if (tailPage.readInt(P_COUNT) < entriesPerPage)
          page = tx.getPageToModify(tailPage);
      }
      if (page == null) {
        // New chain link: allocated at the end of the file, linked from the old tail, published in the directory
        final int newPageNum = postingComponent.getTotalPages();
        page = tx.addPage(new PageId(database, postingComponent.getFileId(), newPageNum), pageSize);
        page.writeInt(P_CENTROID, centroid);
        page.writeInt(P_NEXT, NO_PAGE);
        page.writeInt(P_COUNT, 0);
        page.writeInt(P_LIVE, 0);
        final MutablePage dirW = tx.getPageToModify(dir);
        if (tail == NO_PAGE)
          dirW.writeInt(dirOff, newPageNum);
        else
          tx.getPageToModify(tx.getPage(new PageId(database, postingComponent.getFileId(), tail), pageSize)).writeInt(P_NEXT, newPageNum);
        dirW.writeInt(dirOff + 4, newPageNum);
        dir = dirW;
        tail = newPageNum;
      }

      final int count = page.readInt(P_COUNT);
      final int off = P_ENTRIES + count * entrySize;
      page.writeByte(off + ENTRY_FLAGS, FLAG_LIVE);
      page.writeInt(off + ENTRY_BUCKET, bucketId);
      page.writeLong(off + ENTRY_POSITION, position);
      page.writeByteArray(off + ENTRY_CODES, codes);
      page.writeInt(P_COUNT, count + 1);
      page.writeInt(P_LIVE, page.readInt(P_LIVE) + 1);

      final MutablePage dirW = tx.getPageToModify(dir);
      dirW.writeInt(dirOff + 8, dirW.readInt(dirOff + 8) + 1);
    } catch (final IOException e) {
      throw new IndexException("Error on appending to the IVF posting " + centroid + " of '" + postingComponent.getName() + "'", e);
    }
  }

  /**
   * Clears the liveness bit of the entry of {@code (bucketId, position)} in the posting of {@code centroid}, in the active
   * transaction.
   *
   * @return false when the posting holds no live entry for that record
   */
  boolean tombstone(final int centroid, final int bucketId, final long position) {
    final TransactionContext tx = activeTransaction();
    try {
      if (centroidComponent.getTotalPages() == 0 || postingComponent.getTotalPages() == 0)
        return false;
      final BasePage header = tx.getPage(new PageId(database, centroidComponent.getFileId(), 0), pageSize);
      if (centroid >= header.readInt(H_K))
        return false;
      final int dirPageNum = dirPage(header, centroid);
      final int dirOff = dirOffset(header, centroid);
      final BasePage dir = tx.getPage(new PageId(database, centroidComponent.getFileId(), dirPageNum), pageSize);
      int pageNum = dir.readInt(dirOff);
      while (pageNum != NO_PAGE) {
        final BasePage page = tx.getPage(new PageId(database, postingComponent.getFileId(), pageNum), pageSize);
        final int count = page.readInt(P_COUNT);
        for (int i = 0; i < count; i++) {
          final int off = P_ENTRIES + i * entrySize;
          if (page.readByte(off + ENTRY_FLAGS) != FLAG_LIVE || page.readInt(off + ENTRY_BUCKET) != bucketId
              || page.readLong(off + ENTRY_POSITION) != position)
            continue;
          final MutablePage w = tx.getPageToModify(page);
          w.writeByte(off + ENTRY_FLAGS, (byte) 0);
          w.writeInt(P_LIVE, w.readInt(P_LIVE) - 1);
          final MutablePage dirW = tx.getPageToModify(dir);
          dirW.writeInt(dirOff + 8, dirW.readInt(dirOff + 8) - 1);
          return true;
        }
        pageNum = page.readInt(P_NEXT);
      }
      return false;
    } catch (final IOException e) {
      throw new IndexException("Error on deleting from the IVF posting " + centroid + " of '" + postingComponent.getName() + "'", e);
    }
  }

  // ---------------------------------------------------------------- reads (search)

  /**
   * Visits every LIVE entry of the committed posting of {@code centroid}. {@code buf} is a scratch buffer of at least
   * {@link #contentSize()} bytes the page content is copied into, one page at a time.
   *
   * @return the live entries visited
   */
  int scan(final int centroid, final byte[] buf, final EntryVisitor visitor) {
    if (centroidComponent.getCommittedPageCount() == 0 || postingComponent.getCommittedPageCount() == 0)
      return 0;
    try {
      final BasePage header = committedPage(centroidComponent, 0);
      if (centroid >= header.readInt(H_K))
        return 0;
      final BasePage dir = committedPage(centroidComponent, dirPage(header, centroid));
      int pageNum = dir.readInt(dirOffset(header, centroid));
      int visited = 0;
      while (pageNum != NO_PAGE) {
        final BasePage page = committedPage(postingComponent, pageNum);
        final int count = page.readInt(P_COUNT);
        final int next = page.readInt(P_NEXT);
        final int len = P_ENTRIES + count * entrySize;
        page.readByteArray(0, buf, 0, len);
        for (int i = 0; i < count; i++) {
          final int off = P_ENTRIES + i * entrySize;
          if (buf[off + ENTRY_FLAGS] != FLAG_LIVE)
            continue;
          visitor.entry(buf, off, pageNum, i);
          visited++;
        }
        pageNum = next;
      }
      return visited;
    } catch (final IOException e) {
      throw new IndexException("Error on scanning the IVF posting " + centroid + " of '" + postingComponent.getName() + "'", e);
    }
  }

  /** Copies {@code len} bytes of the entry at {@code (page, slot)}, from {@code fieldOffset} within the entry, into {@code dst}. */
  void readEntry(final int page, final int slot, final int fieldOffset, final byte[] dst, final int len) {
    try {
      final BasePage p = committedPage(postingComponent, page);
      p.readByteArray(P_ENTRIES + slot * entrySize + fieldOffset, dst, 0, len);
    } catch (final IOException e) {
      throw new IndexException("Error on reading the IVF posting page " + page + " of '" + postingComponent.getName() + "'", e);
    }
  }

  // ---------------------------------------------------------------- lifecycle

  void drop() {
    resident = null;
    dropComponent(postingComponent);
    dropComponent(centroidComponent);
  }

  private void dropComponent(final PaginatedComponent component) {
    // Same sequence as LSMTreeIndexAbstract.drop(): cached pages, the file, the schema's slot
    try {
      database.getPageManager().deleteFile(database, component.getFileId());
      database.getFileManager().dropFile(component.getFileId());
      database.getSchema().getEmbedded().removeFile(component.getFileId());
    } catch (final IOException e) {
      throw new IndexException("Failed to drop IVF component '" + component.getName() + "'", e);
    }
  }

  void close() {
    resident = null;
    centroidComponent.close();
    postingComponent.close();
  }

  // ---------------------------------------------------------------- page access

  private TransactionContext activeTransaction() {
    final TransactionContext tx = database.getTransactionIfExists();
    if (tx == null || !tx.isActive())
      throw new IndexException("IVF index '" + postingComponent.getName() + "' writes require an active transaction");
    return tx;
  }

  /** The page {@code pageNum} of {@code component} for writing: created when it is past the end, modified otherwise. */
  private MutablePage writablePage(final TransactionContext tx, final PaginatedComponent component, final int pageNum)
      throws IOException {
    final PageId pageId = new PageId(database, component.getFileId(), pageNum);
    if (pageNum >= component.getTotalPages())
      return tx.addPage(pageId, pageSize);
    return tx.getPageToModify(pageId, pageSize, false);
  }

  private BasePage committedPage(final PaginatedComponent component, final int pageNum) throws IOException {
    return database.getPageManager().getImmutablePage(new PageId(database, component.getFileId(), pageNum), pageSize, false, false);
  }
}
