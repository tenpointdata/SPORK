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
import com.arcadedb.database.Document;
import com.arcadedb.database.Identifiable;
import com.arcadedb.database.RID;
import com.arcadedb.database.Record;
import com.arcadedb.database.TransactionContext;
import com.arcadedb.database.TransactionIndexContext;
import com.arcadedb.engine.Bucket;
import com.arcadedb.engine.ComponentFile;
import com.arcadedb.engine.PaginatedComponent;
import com.arcadedb.exception.NeedRetryException;
import com.arcadedb.exception.RecordNotFoundException;
import com.arcadedb.index.Index;
import com.arcadedb.index.IndexCursor;
import com.arcadedb.index.IndexException;
import com.arcadedb.index.IndexFactoryHandler;
import com.arcadedb.index.IndexInternal;
import com.arcadedb.index.TypeIndex;
import com.arcadedb.index.lsm.LSMTreeIndex;
import com.arcadedb.index.lsm.LSMTreeIndexAbstract;
import com.arcadedb.index.vector.VectorUtils;
import com.arcadedb.log.LogManager;
import com.arcadedb.schema.IndexBuilder;
import com.arcadedb.schema.IndexMetadata;
import com.arcadedb.schema.LSMIVFVectorIndexMetadata;
import com.arcadedb.schema.LocalSchema;
import com.arcadedb.schema.Schema;
import com.arcadedb.schema.Type;
import com.arcadedb.serializer.json.JSONObject;
import com.arcadedb.utility.Pair;
import com.arcadedb.utility.RidHashSet;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;

/**
 * {@code LSM_IVF_VECTOR}: a SPANN-style inverted-file ANN index for corpus-scale dense vectors (issue: SPORK System 1
 * index, design note section 5.6 item 2).
 * <p>
 * <b>Shape.</b> {@code k} centroids, one posting list each. A vector is assigned to its nearest centroid and appended to
 * that posting as {@code RID + scan code (+ rerank code)}; a search probes the {@code nprobe} nearest centroids, scans
 * their postings on the scan code (Hamming over 1-bit codes, or int8 dot products), keeps {@code k * rerankOversample}
 * candidates, reranks them on the int8 code and answers the top {@code k}. Where {@code LSM_VECTOR} keeps ~1.1 KB of
 * graph per vector on the heap to build and a location index per vector to serve, this index keeps NOTHING per vector
 * resident: the postings are pages of an {@link IVFPostingComponent}, the centroids and the posting directory pages of
 * an {@link IVFCentroidComponent}, and only the {@link IVFCentroids} (a few KB per centroid) live on the heap.
 * <p>
 * <b>Writes.</b> A put inside a transaction queues an {@link IVFEntryReplayKey} with the codes already computed; the
 * commit replays it as one page append ({@link IVFPostingStore#appendEntry}). A delete queues the same key without
 * codes and the replay flips the entry's liveness bit in place. Both are page writes of the transaction, so they are in
 * the WAL, survive a crash through the ordinary recovery and reach the HA followers as page deltas, which is what
 * closes the "{@code .vecgraph} is not replicated" gap of {@code LSM_VECTOR}. The centroids are written the same way by
 * the build, so a follower picks up a retrain by the generation stamped in the header (see {@link IVFPostingStore#centroids}).
 * <p>
 * <b>Build.</b> {@link #build} samples the bucket (reservoir, {@code trainingSampleLimit} vectors), trains the centroids
 * with a two-level k-means ({@link IVFCentroids#train}), writes them, then indexes every record through the ordinary put
 * path in chunked commits. An index created over an empty type starts with one centroid ({@link IVFCentroids#flat}) and
 * scans that single posting whole until {@code REBUILD INDEX} trains it over the data; there is no automatic retrain.
 * <p>
 * <b>Spike boundaries</b> (see {@code docs/spork/workstreams/ivf-vector.md}): no posting split on overflow, PRODUCT scan
 * code refused, centroid selection by a two-level tree rather than a jvector graph, no grouped search, one search
 * thread.
 */
public class LSMIVFVectorIndex implements Index, IndexInternal {
  static final String CENTROID_SUFFIX = "_ivfc";
  static final String POSTING_SUFFIX  = "_ivfp";

  /** Below this many allow-listed records a filtered search scores them exactly off their records instead of probing. */
  static final int EXACT_ALLOWLIST_MAX = 2_048;
  /** How far the probe widens for a selective allow-list, as a multiple of the requested {@code nprobe}. */
  static final int FILTERED_NPROBE_MAX_FACTOR = 32;

  private static final int DEFAULT_PAGE_SIZE = 65536;

  private final LSMTreeIndex              underlyingIndex;
  private final DatabaseInternal          database;
  private       LSMIVFVectorIndexMetadata ivfMetadata;
  private       TypeIndex                 typeIndex;
  private       IVFPostingStore           store;

  public static class LSMIVFVectorIndexFactoryHandler implements IndexFactoryHandler {
    @Override
    public IndexInternal create(final IndexBuilder<? extends Index> builder) {
      if (builder.isUnique())
        throw new IllegalArgumentException("LSM_IVF_VECTOR index cannot be unique");
      final Type[] keyTypes = builder.getKeyTypes();
      if (keyTypes == null || keyTypes.length != 1)
        throw new IllegalArgumentException("LSM_IVF_VECTOR index requires exactly one vector property (ARRAY_OF_FLOATS)");
      if (!(builder.getMetadata() instanceof LSMIVFVectorIndexMetadata metadata))
        throw new IllegalArgumentException("LSM_IVF_VECTOR index requires LSMIVFVectorIndexMetadata (dimensions is mandatory)");
      validate(metadata, builder.getIndexName());
      return new LSMIVFVectorIndex(builder.getDatabase(), builder.getIndexName(), builder.getFilePath(), ComponentFile.MODE.READ_WRITE,
          builder.getPageSize(), builder.getNullStrategy(), metadata);
    }
  }

  static void validate(final LSMIVFVectorIndexMetadata metadata, final String indexName) {
    if (metadata.dimensions < 1)
      throw new IndexException("LSM_IVF_VECTOR index '" + indexName + "' requires a positive 'dimensions' setting (got "
          + metadata.dimensions + "), e.g. METADATA {\"dimensions\": 512}");
    if (metadata.scanCode == IVFScanCode.PRODUCT)
      throw new IndexException("LSM_IVF_VECTOR index '" + indexName
          + "': scanCode PRODUCT is reserved and not implemented by this spike. Use BINARY or INT8");
    if (metadata.similarity == IVFSimilarity.HAMMING) {
      // The bits ARE the vector: the scan is exact, nothing to rerank with
      metadata.scanCode = IVFScanCode.BINARY;
      metadata.rerankCode = IVFRerankCode.NONE;
    }
  }

  /** Loading time: wraps the LSM-Tree shell the schema loaded, with the metadata of the schema definition. */
  public LSMIVFVectorIndex(final LSMTreeIndex shell, final LSMIVFVectorIndexMetadata metadata) {
    this.underlyingIndex = shell;
    this.database = shell.getMutableIndex().getDatabase();
    this.ivfMetadata = metadata;
    this.store = openStore(shell.getName(), shell.getPageSize());
  }

  /** Creation time: allocates the shell and the two paged components. */
  public LSMIVFVectorIndex(final DatabaseInternal database, final String name, final String filePath, final ComponentFile.MODE mode,
      final int pageSize, final LSMTreeIndexAbstract.NULL_STRATEGY nullStrategy, final LSMIVFVectorIndexMetadata metadata) {
    this.database = database;
    this.ivfMetadata = metadata;
    // The LSM-Tree is a registration shell only, as for LSM_SPARSE_VECTOR: no entry ever enters it
    this.underlyingIndex = new LSMTreeIndex(database, name, false, filePath, mode, new Type[] { Type.LINK }, pageSize, nullStrategy);
    this.store = openStore(name, pageSize);
  }

  private IVFPostingStore openStore(final String name, final int shellPageSize) {
    if (ivfMetadata == null)
      return null;
    final int pageSize = Math.max(shellPageSize, DEFAULT_PAGE_SIZE);
    final LocalSchema schema = database.getSchema().getEmbedded();
    final IVFCentroidComponent centroids = (IVFCentroidComponent) openOrCreate(schema, name + CENTROID_SUFFIX, pageSize, true);
    final IVFPostingComponent postings = (IVFPostingComponent) openOrCreate(schema, name + POSTING_SUFFIX, pageSize, false);
    return new IVFPostingStore(database, centroids, postings, scanBytes(ivfMetadata), rerankBytes(ivfMetadata));
  }

  private PaginatedComponent openOrCreate(final LocalSchema schema, final String componentName, final int pageSize,
      final boolean centroid) {
    final Object existing = schema.getFileByName(componentName);
    if (existing instanceof PaginatedComponent component)
      return component;
    try {
      final String filePath = database.getDatabasePath() + File.separator + componentName;
      final PaginatedComponent created = centroid ?
          new IVFCentroidComponent(database, componentName, filePath, ComponentFile.MODE.READ_WRITE, pageSize) :
          new IVFPostingComponent(database, componentName, filePath, ComponentFile.MODE.READ_WRITE, pageSize);
      schema.registerFile(created);
      return created;
    } catch (final IOException e) {
      throw new IndexException("Failed to allocate IVF component '" + componentName + "'", e);
    }
  }

  static int scanBytes(final LSMIVFVectorIndexMetadata metadata) {
    return metadata.scanCode == IVFScanCode.INT8 ? IVFCodes.int8Bytes(metadata.dimensions) : IVFCodes.binaryBytes(metadata.dimensions);
  }

  static int rerankBytes(final LSMIVFVectorIndexMetadata metadata) {
    // With an INT8 scan the rerank code would be the scan code again
    return metadata.rerankCode == IVFRerankCode.INT8 && metadata.scanCode != IVFScanCode.INT8 ? IVFCodes.int8Bytes(metadata.dimensions) : 0;
  }

  @Override
  public Schema.INDEX_TYPE getType() {
    return Schema.INDEX_TYPE.LSM_IVF_VECTOR;
  }

  public LSMIVFVectorIndexMetadata getIVFMetadata() {
    return ivfMetadata;
  }

  public LSMTreeIndex getUnderlyingIndex() {
    return underlyingIndex;
  }

  IVFPostingStore getStore() {
    return store;
  }

  /** The centroids of the committed state, or the flat single-centroid layout when nothing was written yet. */
  public IVFCentroids getCentroids() {
    final IVFCentroids committed = store.centroids();
    if (committed != null)
      return committed;
    final IVFCentroids resident = store.residentCentroids();
    return resident != null ? resident : IVFCentroids.flat(ivfMetadata.dimensions, ivfMetadata.similarity, 1L);
  }

  // ---------------------------------------------------------------- writes

  @Override
  public void put(final Object[] keys, final RID[] rids) {
    if (rids == null || rids.length == 0)
      return;
    if (isReplayKey(keys)) {
      applyReplay((IVFEntryReplayKey) keys[0], true);
      return;
    }
    if (keys == null || keys.length == 0 || keys[0] == null)
      return;
    checkIsValid();
    final float[] vector = toVector(keys[0]);
    final float[] prepared = IVFCodes.prepare(vector, ivfMetadata.similarity);
    final IVFCentroids centroids = getCentroids();
    final int centroid = centroids.assign(prepared);
    final byte[] codes = encode(prepared, centroids);
    for (final RID rid : rids)
      queueOrApply(TransactionIndexContext.IndexKey.IndexKeyOperation.ADD, new IVFEntryReplayKey(centroid, rid, prepared, codes), rid);
  }

  @Override
  public void remove(final Object[] keys) {
    if (isReplayKey(keys)) {
      applyReplay((IVFEntryReplayKey) keys[0], false);
      return;
    }
    LogManager.instance().log(this, Level.WARNING,
        "%s.remove(keys) called without a RID; the IVF vector index needs the per-RID variant. No entry was removed", null, getName());
  }

  @Override
  public void remove(final Object[] keys, final Identifiable rid) {
    if (rid == null)
      return;
    if (isReplayKey(keys)) {
      applyReplay((IVFEntryReplayKey) keys[0], false);
      return;
    }
    if (keys == null || keys.length == 0 || keys[0] == null)
      return;
    checkIsValid();
    final float[] vector = toVector(keys[0]);
    final float[] prepared = IVFCodes.prepare(vector, ivfMetadata.similarity);
    final int centroid = getCentroids().assign(prepared);
    final RID actual = rid.getIdentity();
    queueOrApply(TransactionIndexContext.IndexKey.IndexKeyOperation.REMOVE, new IVFEntryReplayKey(centroid, actual, null, null), actual);
  }

  private float[] toVector(final Object key) {
    final float[] vector;
    try {
      vector = VectorUtils.toFloatArray(key);
    } catch (final IllegalArgumentException e) {
      throw new IndexException("Expected a float array as key for the IVF vector index '" + getName() + "', got " + key.getClass(), e);
    }
    if (vector.length != ivfMetadata.dimensions)
      throw new IndexException("Vector of " + vector.length + " dimensions does not match index '" + getName() + "' with dimensions="
          + ivfMetadata.dimensions);
    return vector;
  }

  private byte[] encode(final float[] prepared, final IVFCentroids centroids) {
    final byte[] codes = new byte[store.scanBytes() + store.rerankBytes()];
    if (ivfMetadata.scanCode == IVFScanCode.INT8)
      IVFCodes.encodeInt8(prepared, codes, 0);
    else
      IVFCodes.encodeBinary(prepared, centroids.thresholds(), codes, 0);
    if (store.rerankBytes() > 0)
      IVFCodes.encodeInt8(prepared, codes, store.scanBytes());
    return codes;
  }

  private void queueOrApply(final TransactionIndexContext.IndexKey.IndexKeyOperation operation, final IVFEntryReplayKey key, final RID rid) {
    final TransactionContext tx = database.getTransactionIfExists();
    if (tx != null && tx.getStatus() == TransactionContext.STATUS.BEGUN) {
      tx.addIndexOperation(this, operation, new Object[] { key }, rid);
      return;
    }
    final boolean add = operation == TransactionIndexContext.IndexKey.IndexKeyOperation.ADD;
    if (tx != null && tx.isActive()) {
      // A commit in flight: its pages are the ones to write
      applyReplay(key, add);
      return;
    }
    database.transaction(() -> applyReplay(key, add));
  }

  private void applyReplay(final IVFEntryReplayKey key, final boolean add) {
    if (store.centroids() == null && store.residentCentroids() == null)
      // First write ever: the flat layout the queueing side assigned against
      store.writeCentroids(IVFCentroids.flat(ivfMetadata.dimensions, ivfMetadata.similarity, 1L));
    final RID rid = key.rid();
    if (add)
      store.appendEntry(key.centroid(), rid.getBucketId(), rid.getPosition(), key.codes());
    else if (!store.tombstone(key.centroid(), rid.getBucketId(), rid.getPosition()))
      LogManager.instance().log(this, Level.FINE, "IVF index '%s': no live entry for %s in posting %d to remove", null, getName(), rid,
          key.centroid());
  }

  private static boolean isReplayKey(final Object[] keys) {
    return keys != null && keys.length == 1 && keys[0] instanceof IVFEntryReplayKey;
  }

  // ---------------------------------------------------------------- search

  /**
   * The {@code k} nearest records to {@code queryVector}, nearest first, with the distance of
   * {@link IVFSimilarity#scoreToDistance}.
   *
   * @param nprobe           postings to probe, or {@code <= 0} for the index default
   * @param rerankOversample candidates per requested neighbour kept for the rerank, or {@code <= 0} for the index default
   * @param allowedRIDs      optional allow-list; null for none, empty for "nothing can match"
   */
  public List<Pair<RID, Float>> findNeighbors(final float[] queryVector, final int k, final int nprobe, final int rerankOversample,
      final Set<RID> allowedRIDs) {
    checkIsValid();
    if (queryVector == null)
      throw new IndexException("Query vector is null");
    if (queryVector.length != ivfMetadata.dimensions)
      throw new IndexException("Query vector of " + queryVector.length + " dimensions does not match index '" + getName()
          + "' with dimensions=" + ivfMetadata.dimensions);
    if (k <= 0 || (allowedRIDs != null && allowedRIDs.isEmpty()))
      return new ArrayList<>(0);

    final IVFSimilarity similarity = ivfMetadata.similarity;
    final float[] prepared = IVFCodes.prepare(queryVector, similarity);
    final IVFTransactionOverlay overlay = transactionOverlay();
    final RidHashSet allowed = allowedRIDs == null ? null : toRidSet(allowedRIDs);
    final boolean reranks = store.rerankBytes() > 0;
    final int oversample = rerankOversample > 0 ? rerankOversample : ivfMetadata.rerankOversample;

    final IVFCandidateHeap finalHeap = new IVFCandidateHeap(k);

    if (allowedRIDs != null && allowedRIDs.size() <= EXACT_ALLOWLIST_MAX) {
      // Few enough to score exactly off the records, as the dense index's pre-filter plan does
      scoreAllowedExactly(allowedRIDs, prepared, similarity, overlay, finalHeap);
    } else {
      final IVFCentroids centroids = getCentroids();
      int probes = nprobe > 0 ? nprobe : ivfMetadata.nprobe;
      if (allowed != null) {
        // A selective allow-list leaves few admissible entries per posting: widen the probe in proportion, bounded
        final long bucketCount = Math.max(1L, bucketRecordCount());
        final double selectivity = Math.min(1d, (double) allowedRIDs.size() / bucketCount);
        final long widened = (long) Math.ceil(probes / Math.max(selectivity, 1e-6));
        probes = (int) Math.min(Math.min(widened, (long) probes * FILTERED_NPROBE_MAX_FACTOR), Integer.MAX_VALUE);
      }
      final int[] probeIds = new int[Math.min(probes, centroids.size())];
      final int probeCount = centroids.probe(prepared, probes, probeIds);

      final IVFCandidateHeap scanHeap = reranks ? new IVFCandidateHeap(Math.max(k, (int) Math.min((long) k * oversample, 1_000_000L))) : finalHeap;
      final byte[] pageBuffer = new byte[store.contentSize()];
      final long[] queryWords = ivfMetadata.scanCode == IVFScanCode.BINARY ? IVFCodes.encodeBinaryWords(prepared, centroids.thresholds()) : null;
      final float querySquaredNorm = IVFCodes.squaredNorm(prepared);
      final int dims = ivfMetadata.dimensions;

      final IVFPostingStore.EntryVisitor visitor = (buf, off, page, slot) -> {
        final int bucketId = IVFCodes.getInt(buf, off + IVFPostingStore.ENTRY_BUCKET);
        final long position = IVFCodes.getLong(buf, off + IVFPostingStore.ENTRY_POSITION);
        if (allowed != null && !allowed.contains(bucketId, position))
          return;
        if (overlay != null && overlay.isTouched(bucketId, position))
          return;
        final float score = queryWords != null ?
            IVFCodes.binaryScanScore(IVFCodes.hamming(queryWords, buf, off + IVFPostingStore.ENTRY_CODES), dims, similarity) :
            IVFCodes.scoreInt8(prepared, querySquaredNorm, buf, off + IVFPostingStore.ENTRY_CODES, similarity);
        scanHeap.offer(score, bucketId, position, page, slot);
      };
      for (int i = 0; i < probeCount; i++)
        store.scan(probeIds[i], pageBuffer, visitor);

      if (reranks) {
        final byte[] code = new byte[store.rerankBytes()];
        for (int i = 0; i < scanHeap.size(); i++) {
          store.readEntry(scanHeap.pageAt(i), scanHeap.slotAt(i), IVFPostingStore.ENTRY_CODES + store.scanBytes(), code, code.length);
          final float score = IVFCodes.scoreInt8(prepared, querySquaredNorm, code, 0, similarity);
          finalHeap.offer(score, scanHeap.bucketAt(i), scanHeap.positionAt(i), scanHeap.pageAt(i), scanHeap.slotAt(i));
        }
      }
    }

    if (overlay != null)
      overlay.offerPending(prepared, similarity, allowed, finalHeap);

    final int[] order = finalHeap.orderBestFirst();
    final List<Pair<RID, Float>> result = new ArrayList<>(order.length);
    for (final int i : order)
      result.add(new Pair<>(new RID(finalHeap.bucketAt(i), finalHeap.positionAt(i)), similarity.scoreToDistance(finalHeap.scoreAt(i))));
    return result;
  }

  private void scoreAllowedExactly(final Set<RID> allowedRIDs, final float[] prepared, final IVFSimilarity similarity,
      final IVFTransactionOverlay overlay, final IVFCandidateHeap heap) {
    final String property = getPropertyNames().getFirst();
    for (final RID rid : allowedRIDs) {
      if (overlay != null && overlay.isTouched(rid.getBucketId(), rid.getPosition()))
        continue;
      final Record record;
      try {
        record = database.lookupByRID(rid, true);
      } catch (final RecordNotFoundException e) {
        continue;
      }
      if (!(record instanceof Document document))
        continue;
      final Object value = document.get(property);
      if (value == null)
        continue;
      final float[] vector;
      try {
        vector = VectorUtils.toFloatArray(value);
      } catch (final IllegalArgumentException e) {
        continue;
      }
      if (vector.length != prepared.length)
        continue;
      heap.offer(IVFCodes.exactScore(prepared, IVFCodes.prepare(vector, similarity), similarity), rid.getBucketId(), rid.getPosition(), -1, -1);
    }
  }

  private long bucketRecordCount() {
    final Bucket bucket = database.getSchema().getBucketById(getAssociatedBucketId());
    return bucket == null ? 0L : bucket.count();
  }

  private static RidHashSet toRidSet(final Set<RID> rids) {
    final RidHashSet set = new RidHashSet(rids.size());
    for (final RID rid : rids)
      set.add(rid);
    return set;
  }

  /** What the transaction bound to this thread has queued for this index, cached on the transaction (issue #7966). */
  IVFTransactionOverlay transactionOverlay() {
    final TransactionContext tx = database.getTransactionIfExists();
    if (tx == null || tx.getStatus() != TransactionContext.STATUS.BEGUN)
      return null;
    final TransactionIndexContext changes = tx.getIndexChanges();
    final Object cached = changes.cachedIndexView(this);
    if (cached != null)
      return cached == TransactionIndexContext.NO_VIEW ? null : (IVFTransactionOverlay) cached;
    final IVFTransactionOverlay built = IVFTransactionOverlay.of(changes.getUnorderedIndexKeys(getName()));
    changes.cacheIndexView(this, built);
    return built;
  }

  // ---------------------------------------------------------------- build

  @Override
  public long build(final int buildIndexBatchSize, final boolean sharesCallerTransaction, final BuildIndexCallback callback) {
    checkIsValid();
    final List<String> propertyNames = getPropertyNames();
    if (propertyNames == null || propertyNames.isEmpty())
      throw new IndexException("Cannot build index '" + getName() + "' because metadata information are missing");
    if (!setStatus(new INDEX_STATUS[] { INDEX_STATUS.AVAILABLE }, INDEX_STATUS.UNAVAILABLE))
      throw new NeedRetryException("Error on building index '" + getName() + "' because not available");

    final boolean ownsTransaction = !database.isTransactionActive();
    if (ownsTransaction)
      database.begin();
    final AtomicLong total = new AtomicLong();
    try {
      final String bucketName = database.getSchema().getBucketById(getAssociatedBucketId()).getName();
      final String property = propertyNames.getFirst();
      final long startTime = System.currentTimeMillis();
      LogManager.instance().log(this, Level.INFO, "Building IVF vector index '%s' on %s...", getName(), getTypeName() + propertyNames);

      // Phase 1: sample, train, write the centroids
      final IVFCentroids centroids = trainOnBucket(bucketName, property, sharesCallerTransaction);
      store.writeCentroids(centroids);
      store.ensurePostingHeader();
      LogManager.instance().log(this, Level.INFO, "IVF vector index '%s': trained %d centroids (%d coarse) in %dms", getName(),
          centroids.size(), centroids.coarseCount(), System.currentTimeMillis() - startTime);

      // Phase 2: every record through the ordinary put path, in chunked commits
      database.scanBucket(bucketName, record -> {
        final Document source = IndexInternal.buildSourceRecord(database, record, sharesCallerTransaction);
        database.getIndexer().addToIndex(LSMIVFVectorIndex.this, record.getIdentity(), source);
        final long indexed = total.incrementAndGet();
        IndexInternal.commitBuildBatch(database, indexed, buildIndexBatchSize, sharesCallerTransaction);
        if (callback != null)
          callback.onDocumentIndexed(source, indexed);
        return true;
      }, (rid, exception) -> {
        if (exception instanceof RuntimeException re)
          throw re;
        throw new IndexException("Error on building index '" + getName() + "' at record " + rid, exception);
      });

      if (ownsTransaction)
        database.commit();
      LogManager.instance().log(this, Level.INFO, "Completed building IVF vector index '%s': processed %d records in %dms", getName(),
          total.get(), System.currentTimeMillis() - startTime);
    } catch (final RuntimeException e) {
      if (ownsTransaction && database.isTransactionActive())
        database.rollback();
      throw e;
    } finally {
      setStatus(new INDEX_STATUS[] { INDEX_STATUS.UNAVAILABLE }, INDEX_STATUS.AVAILABLE);
    }
    return total.get();
  }

  /** Reservoir-samples the bucket's vectors and trains the centroids on them. */
  private IVFCentroids trainOnBucket(final String bucketName, final String property, final boolean sharesCallerTransaction) {
    final int dims = ivfMetadata.dimensions;
    final IVFSimilarity similarity = ivfMetadata.similarity;
    final long estimate = Math.max(1L, database.getSchema().getBucketByName(bucketName).count());
    final int capacity = (int) Math.min(ivfMetadata.trainingSampleLimit, estimate);
    final float[] sample = new float[capacity * dims];
    final int[] sampled = new int[1];
    final long[] seen = new long[1];
    final Random random = new Random(42L);

    database.scanBucket(bucketName, record -> {
      final Document source = IndexInternal.buildSourceRecord(database, record, sharesCallerTransaction);
      final Object value = source.get(property);
      if (value == null)
        return true;
      final float[] vector;
      try {
        vector = VectorUtils.toFloatArray(value);
      } catch (final IllegalArgumentException e) {
        return true;
      }
      if (vector.length != dims)
        return true;
      final long n = seen[0]++;
      final int slot;
      if (sampled[0] < capacity)
        slot = sampled[0]++;
      else {
        final long r = (long) (random.nextDouble() * (n + 1));
        if (r >= capacity)
          return true;
        slot = (int) r;
      }
      final float[] prepared = IVFCodes.prepare(vector, similarity);
      System.arraycopy(prepared, 0, sample, slot * dims, dims);
      return true;
    }, (rid, exception) -> true);

    final long records = seen[0];
    final int wanted = ivfMetadata.nlist > 0 ? ivfMetadata.nlist : (int) Math.max(1L, (records + ivfMetadata.targetPostingSize - 1) / ivfMetadata.targetPostingSize);
    final IVFCentroids previous = store.centroids();
    final long generation = previous == null ? 1L : previous.generation() + 1L;
    return IVFCentroids.train(sample, sampled[0], dims, wanted, similarity, generation, 42L);
  }

  // ---------------------------------------------------------------- delegation and lifecycle

  @Override
  public IndexCursor get(final Object[] keys) {
    return get(keys, -1);
  }

  @Override
  public IndexCursor get(final Object[] keys, final int limit) {
    throw new UnsupportedOperationException(
        "Direct lookup is not supported on LSM_IVF_VECTOR indexes; use vector.neighbors(...) for top-K retrieval");
  }

  @Override
  public long countEntries() {
    checkIsValid();
    return store.liveEntries();
  }

  @Override
  public boolean compact() {
    return false;
  }

  @Override
  public IndexMetadata getMetadata() {
    return underlyingIndex.getMetadata();
  }

  @Override
  public IndexMetadata getMetadataForNewFile() {
    return ivfMetadata != null ? ivfMetadata : underlyingIndex.getMetadata();
  }

  @Override
  public boolean isCompacting() {
    return false;
  }

  @Override
  public boolean scheduleCompaction() {
    return false;
  }

  @Override
  public String getMostRecentFileName() {
    return underlyingIndex.getMostRecentFileName();
  }

  @Override
  public void setMetadata(final IndexMetadata metadata) {
    underlyingIndex.setMetadata(metadata);
  }

  @Override
  public void setMetadata(final JSONObject indexJSON) {
    underlyingIndex.setMetadata(indexJSON);
    final LSMIVFVectorIndexMetadata m = new LSMIVFVectorIndexMetadata(underlyingIndex.getMetadata().typeName,
        underlyingIndex.getPropertyNames() != null ? underlyingIndex.getPropertyNames().toArray(new String[0]) : new String[0],
        underlyingIndex.getMetadata().associatedBucketId);
    m.fromJSON(indexJSON);
    this.ivfMetadata = m;
    if (store == null)
      store = openStore(underlyingIndex.getName(), underlyingIndex.getPageSize());
  }

  @Override
  public boolean setStatus(final INDEX_STATUS[] expectedStatuses, final INDEX_STATUS newStatus) {
    return underlyingIndex.setStatus(expectedStatuses, newStatus);
  }

  @Override
  public IndexInternal getAssociatedIndex() {
    return null;
  }

  @Override
  public String getTypeName() {
    return underlyingIndex.getTypeName();
  }

  @Override
  public List<String> getPropertyNames() {
    return underlyingIndex.getPropertyNames();
  }

  @Override
  public void close() {
    if (store != null)
      store.close();
    underlyingIndex.close();
  }

  @Override
  public void drop() {
    if (store != null)
      store.drop();
    underlyingIndex.drop();
  }

  @Override
  public String getName() {
    return underlyingIndex.getName();
  }

  @Override
  public Map<String, Long> getStats() {
    final Map<String, Long> stats = new HashMap<>();
    final IVFCentroids centroids = store.centroids();
    stats.put("centroids", centroids == null ? 0L : (long) centroids.size());
    stats.put("centroidHeapBytes", centroids == null ? 0L : centroids.heapBytes());
    stats.put("postingPages", (long) store.postingComponent().getCommittedPageCount());
    stats.put("centroidPages", (long) store.centroidComponent().getCommittedPageCount());
    stats.put("entrySize", (long) store.entrySize());
    return stats;
  }

  @Override
  public LSMTreeIndexAbstract.NULL_STRATEGY getNullStrategy() {
    return underlyingIndex.getNullStrategy();
  }

  @Override
  public void setNullStrategy(final LSMTreeIndexAbstract.NULL_STRATEGY nullStrategy) {
    underlyingIndex.setNullStrategy(nullStrategy);
  }

  @Override
  public int getFileId() {
    return underlyingIndex.getFileId();
  }

  @Override
  public boolean isUnique() {
    return false;
  }

  /** Entries ride the append-only lane: never unique, replayed in insertion order, read back only by the overlay. */
  @Override
  public boolean isTransactionKeyOrderRequired() {
    return false;
  }

  @Override
  public boolean isResultApproximate() {
    return true;
  }

  @Override
  public PaginatedComponent getComponent() {
    return underlyingIndex.getComponent();
  }

  @Override
  public Type[] getKeyTypes() {
    return new Type[] { Type.ARRAY_OF_FLOATS };
  }

  @Override
  public byte[] getBinaryKeyTypes() {
    return underlyingIndex.getBinaryKeyTypes();
  }

  @Override
  public int getAssociatedBucketId() {
    return underlyingIndex.getAssociatedBucketId();
  }

  @Override
  public boolean supportsOrderedIterations() {
    return false;
  }

  @Override
  public boolean isAutomatic() {
    return underlyingIndex.isAutomatic();
  }

  @Override
  public int getPageSize() {
    return underlyingIndex.getPageSize();
  }

  /** Every file the commit must lock: the shell and the two paged components the replay writes. */
  @Override
  public List<Integer> getFileIds() {
    final List<Integer> ids = new ArrayList<>(underlyingIndex.getFileIds());
    if (store != null) {
      ids.add(store.centroidComponent().getFileId());
      ids.add(store.postingComponent().getFileId());
    }
    return ids;
  }

  @Override
  public void setTypeIndex(final TypeIndex typeIndex) {
    this.typeIndex = typeIndex;
  }

  @Override
  public TypeIndex getTypeIndex() {
    return typeIndex;
  }

  @Override
  public void updateTypeName(final String newTypeName) {
    underlyingIndex.updateTypeName(newTypeName);
  }

  @Override
  public boolean isValid() {
    return underlyingIndex.isValid();
  }

  private void checkIsValid() {
    if (!isValid())
      throw new IndexException("Index '" + getName() + "' is not valid. Probably has been drop or rebuilt");
  }

  @Override
  public JSONObject toJSON() {
    final JSONObject json = new JSONObject();
    json.put("type", getType());
    json.put("bucket", database.getSchema().getBucketById(getAssociatedBucketId()).getName());
    json.put("properties", getPropertyNames());
    json.put("nullStrategy", getNullStrategy());
    json.put("unique", isUnique());
    if (ivfMetadata != null)
      ivfMetadata.toJSON(json);
    return json;
  }
}
