# SPORK handoff

**Last updated:** 2026-11-30 11:03 MST, by codex-mcp-client: Recovered retrieval CPU-cost benchmark, tests and profiling report; merged current main and retained its OrientDB comparison. Earlier hand-offs are under Deltas and in `ej handoff log`.

The single entry point for whoever picks this repository up next (Claude, Codex, Gemini, Antigravity or a human). Read
this first, then [docs/spork/README.md](docs/spork/README.md) for the design.

## What SPORK is

SPORK is the `tenpointdata` fork of ArcadeDB being turned into an identity-centric, multimodal database for
counter-human-trafficking work. Its primary consumer is DeliverFund's Redlight Recon, which moves onto SPORK in train 1
(Q1). A Palantir / Maltego / Kaseware-class link-analysis platform will be built on top. Owner directives, in priority
order: optimize for retrieval speed; retrieval is set-oriented (Recon's compare feature); replicate, do not shard, for
hot data.

## Where the pieces live

| Piece | Where |
|---|---|
| Engine changes (indexes, search, versioning, geo, vector, page cache) | `engine/` (upstream ArcadeDB layout), e.g. `com.arcadedb.index.ivfvector`, `com.arcadedb.query.structured` |
| Replication | `ha-raft/` (E26 patch: `HA_LOCAL_DATABASES`) |
| Recon plugin (HTTP API, Operating Context, audit) | `spork-recon/`; contract in `docs/spork/api/spork-recon-openapi.json` |
| Canonical keys and schema v1 | `spork-keys/` |
| Encoder sidecar client (ONNX text encoding) | `spork-encoder/` |
| Retrieval benchmark harness | `benchmarks/`; OrientDB 3.2.24 baseline in `benchmarks-orientdb/` (outside the reactor) |
| Design docs | `docs/spork/` (start at its README) |
| Inherited reactor, Studio and licensing guide | [docs/engineering/README.md](docs/engineering/README.md) |
| End-user requirements and the design principles they impose | `docs/spork/10-analyst-requirements.md` (Recon analyst, 2026-11-05) |
| Per-workstream docs with measured numbers | `docs/spork/workstreams/` |
| Capacity model (every capacity number comes from it) | `docs/spork/model/budget.py` (`python3 docs/spork/model/budget.py`) |
| Day-1 node configuration, JVM flags, OS tuning, schema DDL | `docs/spork/config/` |
| Remote | `https://github.com/tenpointdata/SPORK` (private). **GitHub issues are disabled on it**, so open work is tracked in this file (see below) |
| Deploy target | None yet. Production is a 4-node cluster (126 GB RAM each, no GPU, 4 TB drives); WS1 builds it |

## Current state

On 2026-11-30, the vector parallel-search worktree was recovered: its implementation and sizing report were already on main, and its preserved report was committed before merging main. On the merged tree, 39 focused engine tests and 14 server pool metrics tests passed with JDK 26.

On 2026-11-30, the abandoned retrieval CPU-cost benchmark and its profiling report were recovered from `claude/read-bench-63f0a8` and integrated with the OrientDB report. The benchmark measures per-query CPU and allocations and the `cpucost` driver stage runs it; IVF mode is not supported by this version. The JDK 26 reactor build and all five `CpuCostBenchmarkTest` tests passed.

On 2026-11-28, WAL recovery was corrected to reload indexes whose headers were absent during the initial schema load; the deterministic full-text crash regression passed. After merging the time-series census fix, the engine, network, integration and server unit lanes completed successfully: respectively 25,509, 658, 844 and 3,071 tests, with no failures or errors (32 skipped in total). The earlier interrupted run's directory-read errors did not recur, but their cause remains unconfirmed; see open work 58.

On 2026-11-28, the engine time-series suite passed 1,380 tests after the source census was corrected to ignore hidden run directories.

On 2026-11-28, the headless test-fork guard and `PdqBandsTest` passed together on macOS (3 tests, JDK 26), including
the c-322ebc recheck. The 2026-11-18 fix for the clean fork exit is already present; the prior investigation matched
the affected run to a loginwindow Quit, but did not identify its sender or rerun the full suite after the fix. The
separate load flakes in open work 56 remain open.

The following project and design status was recorded on 2026-11-09; see the dated updates below for later work.

- The architecture is at review round 10 ([01-architecture.md](docs/spork/01-architecture.md)). The plan is scheduled by
  gates (measurements, external answers, hardware, compute, data deadlines), never by engineering time.
- Every engine and train 1 worktree is merged into `main`. The only unmerged branch is
  `worktree-agent-abfed0420842cfa29`, an early `LSM_IVF_VECTOR` attempt superseded by the spike; it fails 4 of its 12
  tests and must not be merged.
- `docs/spork/README.md` still lists six worktrees "in review"; they are all merged now. That README belongs to the
  architecture session, so it has not been edited here.
- A Recon analyst set out the four workflows the move has to serve (2026-11-05). The design answers most of them; the
  seven parts it did not were items 34 to 40 under Open work. **34 is done** (evidence rows now name the records behind
  them, see Done); 35 to 40 are open, and the ones that need a product or governance decision before they can be built
  are in the human lane of Triage.
- `docs/spork/04-identity-resolution-design.md` 2.5 and 2.8 were edited here for the new output fields, although that
  doc belongs to the identity session: leaving the procedure contract wrong was the worse of the two. The edits are
  factual only (the new row fields and the `evidenceRecords` option), no design change.
- The requirements themselves, the design principles they impose and the questions to put back to the analyst are now
  a doc of their own, [docs/spork/10-analyst-requirements.md](docs/spork/10-analyst-requirements.md). It adds four
  requirements items 34 to 40 did not reach (41 selector class and interval, 42 candidate thresholds that rank rather
  than drop, 43 the provenance ladder enforced at the API and export boundary, 44 reserving the assessment type in
  schema v1). `docs/spork/README.md`'s document map does not list it yet: that README belongs to the architecture
  session.

### Done

Design:
- Architecture round 10, the capacity model, the day-1 config bundle and the Recon OpenAPI contract.
- Owner decisions: fixed hardware (4 nodes x 126 GB, no GPU, each 2 TB drive replaced by a 4 TB one); plan C then plan E
  for older data (sealed partitions on 2 of 4 nodes, warm text and the non-representative face gallery in the object
  store); scene and tattoo search on the hot window only; OCR on new images only.

Engine, on `main`:
- F1 saved selections (`RidBitmap`, `selection.*`, selection as a filter in the planner and in every search kind).
- Identity procedures (`identity.compare/cohesion/candidates/features`), the Senzing replacement.
- Stylometry port, perceptual hashes, Hamming band keys, `similarity.*`.
- F3 graph analytical views (CSR) on followers.
- E25 native record versioning (`ALTER TYPE ... VERSIONED`, `history.*`).
- Evidence rows that name their own records (open work 34, 2026-11-09): every SHARED row of `identity.compare`,
  `cohesion`, `candidates` and `features` carries `recordsA` / `recordsB` (`{record, at}` per member, cut at the new
  `evidenceRecords` option, default 10) and `firstA` to `lastB`, the ends of each side's sightings of that identifier;
  a DISJOINT row carries the kind's window. The members come off the profile the score already built
  (`ClusterProfile.members`), so no row costs a record read it was not already paying. Pinned by
  `IdentityEvidenceRecordsTest`.
- Geo kNN and metre radii (kNN 3 s to 5-9 ms on 5M points).
- Parallel per-bucket vector search (single-client p50 6-8x faster).
- Partial-text and fuzzy search, BM25 top-K, block-max sidecar.
- E18 `LSM_IVF_VECTOR`, spike plus hardening (default recall@10 0.914 at 5M; a 1% filter 109 ms to 19 ms).
- Page cache prefetch, read coalescing and background eviction; graph degree counters and edge-list layout; index-lock and
  record-read work (shared page views, permission verdict cache); projection and lazy vertex load.
- E26 spike: warm partitions as node-local databases outside the Raft group (stock ha-raft cannot host them; patched it
  can).
- P4 structured search core, count, rank order and the cardinality-table estimated total (D57: estimates by default).
- Retrieval benchmark harness, JFR profiles, regression gate, OrientDB baseline.

Train 1 modules, on `main`:
- WS2 `spork-keys` (Java key library, golden vectors, schema v1).
- WS3 `spork-recon` slices 1 and 2 (plugin core with OC/428/403 and audit, structured search route).
- WS12 PDQ library, band scheme and hash-gate hook.
- WS13 encoder sidecar (text encoding end to end at about 194 ms per ad; image stages are stubs).
- Entry identity and audit slice 1 (session proof, lifecycle receiver, hash-chained audit with actor = Entry account).

### Later updates

As of 2026-11-28: triage links to stable local open-work anchors. `ej handoff check .` recognizes Current state and the short stamp. It still reports no triage issues
and 64 open-work lines without issue references: the ranked triage and numbered open-work list are present, but GitHub
issues remain disabled. Item 27 is the owner gate for enabling issues and migrating the list; do not invent issue numbers
to silence the checker.

As of 2026-11-28: the reported live-ingest IVF rebuild failure was fixed by `94d920cec` and has a deterministic
post-drop retry regression. The handoff checker recognizes this Current state section, but still flags Triage and
64 open-work lines because it expects GitHub issue references. The repository API confirms issues are disabled;
the ranked local items below remain the tracking record until the owner enables them (item 27).

As of 2026-11-28: the DatabaseChecker index-rebuild retry was reviewed against the SQL post-drop retry fix. It does not call the invalidated TypeIndex operation that caused that failure; its post-drop path reads bucket index metadata and file IDs. A deterministic checker post-drop failure/retry test remains open below.

As of 2026-11-15: `main` holds the consolidated SPORK work (see Done above) plus the 2026-11-11 stress-report fixes.
Composite's build runs the CI unit lane from `composite.pipeline.json` (see Setup, run, test), saved in Composite with
the rerun flag, a 6600 s suite cap and the 7200 s build maximum. The old whole-reactor command always timed out without
a failing case. That exact command passed on 2026-11-15 in 1 h 15 min with no failures, after two flakes cleared on rerun
(Open work 56 and 57); Studio's `npm test` passed 525 of 525. Fixed on the way: `Issue10153AlreadyExistsTest`'s
allow-list, RoaringBitmap kept out of the gremlin uber-jar, loopback-bound network fixtures, `LeaderCommandForwarder`'s
timeout report, and the `LocalDatabaseLookupByRIDsTest` page-count flake. Open work 57 (an index header page possibly
lost in a crash) needs an engine investigation.

## Triage

What to pick up next, ranked. Links point to the numbered records under [Open work](#open-work). Take the top unclaimed item in the
agents' lane unless you were given a task; record its number in the handoff intent. Composite issue claims require a
real GitHub issue and cannot claim these local numbers. Items 29 to 31 are claimed by
the retrieval-speed worktrees named on their lines. Re-rank when you finish: drop what you closed, add what you found,
move items between lanes when that changed.

**For an agent**

| Item | Size | Done looks like |
|---|---|---|
| [37](#work-37) `(website, urlHash)` index on `Record` | small | The index is in schema v1 and a URL's capture set is one lookup |
| [35](#work-35) period window on the association question | small | `from` / `to` on compare, scored on the window, with in-window and out-of-window sighting counts per identifier |
| [36](#work-36) rejected candidates stay rejected | medium | `identity.candidates` excludes or flags groups with a rejected link or unlink decision, with an option to include them |
| [42](#work-42) candidate thresholds rank, never drop | small | No threshold on the `identity.candidates` path removes a group silently; caps are explicit, overridable and reported |
| [41](#work-41) selector class and interval discount the evidence weight | medium | A shared VoIP or aggregator number, or one whose sightings never overlap, scores below a shared private one, and the row says why |
| [43](#work-43) provenance rung enforced at the boundary | medium | The rung is typed and mandatory on every connection a route returns, and a test forbids rung-0/1 connections being described in rung-2/3 language |
| [4](#work-4) WS2 follow-ups (schema still to add, ETL, offline GraphBatch build) | medium | Each sub-item of the WS2 line, in that doc's order |
| [5](#work-5) WS3 next slices, in order from intake and `GET /records/{id}` | large | Each slice green with its tests, in the order the line gives |

**For a human (owner or product decision first)**

| Item | Why it needs a person |
|---|---|
| [39](#work-39) analyst assessment state | The shape is a Recon product decision (what a subject is, what states exist, who sees whose assessments) before it can be schema |
| [44](#work-44) reserve the assessment type in schema v1 | Owner call, narrower than 39: reserve the type and key in Q1 so the product decision needs no migration later |
| [38](#work-38) record-group route | Depends on 39, and on how Recon wants a group presented |
| [40](#work-40) basis on a place assertion | Someone has to define what counts as corroborated presence, and governance has to agree the label is not an assertion of fact |
| [27](#work-27) enable GitHub issues, then move Open work into issues | Owner-only on the remote |
| [28](#work-28) commit-policy conflict between `CLAUDE.md` and `docs/spork/README.md` | Owner call |
| [25](#work-25) refresh `docs/spork/README.md` "Engine work" | Owned by the architecture session |

**Blocked**

| Item | On what |
|---|---|
| [32](#work-32) latency A/B on a cluster node | One idle 126 GB node, about 2 hours |
| [2](#work-2) IVF recall gate | Phase 0 data and the 4 TB drives |
| [11](#work-11) E19 and WS15a first spaces | The 4 TB drives and the backfill window |
| [33](#work-33) HA hazard with `arcadedb.backup.enabled=false` | Needs a reproduction on a cluster, not the shared Mac |

## Setup, run, test

Java and Maven as for upstream ArcadeDB; see [CLAUDE.md](CLAUDE.md) "Build and Development Commands" for the traps,
which matter here:

- Full build: `mvn verify` (not `mvn test`: gremlin's shaded jar is consumed by other modules).
- A subset: always with `-am`, e.g. `mvn -o -pl spork-recon -am verify -Pintegration`. Without `-am` the run silently
  uses stale artifacts from `~/.m2`.
- Skip slow lanes with `-DexcludedGroups=benchmark,slow,vector`, never `-Dtest='!Foo'`.
- After any merge, run the full engine and server unit lanes (about 25 + 15 minutes), not just the feature's tests:
  whole-repo guard tests catch what targeted runs miss.
- Composite's build ([Builds & Deploys](#/pipelines?project=spork)) runs the suites in `composite.pipeline.json`:
  the CI unit lane, `mvn -B verify -DexcludedGroups=slow,benchmark,vector -Dsurefire.rerunFailingTestsCount=2 -pl !e2e` (42 to 75 minutes on this Mac depending on load, so the suite cap is 6600 s and the build's 7200 s, Composite's maximum; `load-tests` stays
  in because `e2e-ha` needs its test-jar, which CI gets from a prior install), then Studio's
  `npm test`. Change the suite there and re-save it with `configure_pipeline`; do not widen it to the whole reactor
  with every tag (it cannot fit any sane timeout, see Open work 54).
- Per-workstream commands are in each doc under `docs/spork/workstreams/`, e.g. `mvn -o -pl spork-encoder test`,
  `mvn -o -pl engine test -Dtest='LSMIVFVectorIndexTest,LSMIVFVectorIndexReviewTest'`, and the benchmark gate in
  `retrieval-bench.md`.

Deploy: there is no deployment yet. The node configuration to start from is `docs/spork/config/`.

## Open work

GitHub issues are disabled on `tenpointdata/SPORK`. Until they are enabled this list is the record of open work; when
they are, file each item as an issue and replace its line with a link. Stable `work-N` anchors link triage to these
local records; they are not GitHub issue numbers. Sizes and gates are in
[01-architecture.md section 8](docs/spork/01-architecture.md).

### Train 1, Q1 (Recon onto SPORK, until about 2027-01-29)

<a id="work-1"></a>
1. **Phase 0 measurements and drills.** P0a 10% rehearsal (29M records, bytes per record, Raft log bytes per day); P0b 1M
   image face sample (selects low, mid or high); P0c chaos drills (leader kill, empty-node replacement, formation at full
   size); P0d external answers. Done when each gate in section 8 has its number.
<a id="work-2"></a>
2. **IVF recall gate** on `LSM_IVF_VECTOR`: 90% recall at 100 with nprobe <= 128 and oversample <= 50, at no fewer than 66
   items per posting at mid. Due by the end of Phase 0 week 4. Fail path: re-scope E18 (4-bit or PQ codes) and ship the
   first spaces on the existing indexes. Notes: `docs/spork/workstreams/ivf-vector.md`.
<a id="work-3"></a>
3. **WS1 infrastructure.** LVM on LUKS, XFS, TLS/mTLS, 4-node Raft group with the E0 settings, Prometheus with Raft log
   alerts.
<a id="work-4"></a>
4. **WS2 follow-ups** (`docs/spork/workstreams/ws2-keys-schema.md`): TS port of `SporkKeys` in Recon with the golden
   files; the ETL from upstream NDJSON; offline GraphBatch build on n4 (10M-record gate); initial formation by
   leader-shipped snapshots; the schema still to add (`ops` and `audit` databases, df table, `ChainHead`, Outbox types,
   `Review`, `Image.pdq` and `pdqBands`); open questions on the `Url` key, `textHash` width, `ImageHash` packing,
   `stateCode`.
<a id="work-5"></a>
5. **WS3 `spork-recon`, remaining slices** (`docs/spork/workstreams/ws3-recon-plugin.md`, "Next slices"), in order:
   intake and `GET /records/{id}`; the rest of search (substring arms, `q`, `imageHash`, keyset pages, count); pivot and
   partial; group-by and timeline; feed and recent; board with OCC and deconfliction; audit API; image grants;
   read-consistency headers and the leader append route for audited follower reads; set-scoped routes; compaction
   scheduler. Also: per-tenant authorization, marking permission names, purpose gates, and adding the plugin to the
   `package` distribution.
<a id="work-6"></a>
6. **WS4** Recon `SporkSource` as a materializing cache, generated TS client, gateway routing, and the shadow-diff
   harness that accepts every train.
<a id="work-7"></a>
7. **WS5** continuous ingest saga (NDJSON route, Outbox, SSE change feed).
<a id="work-8"></a>
8. **WS6** full-text search v1 (derived property, RRF merge, df table, gram and phonetic lists, degree counters).
<a id="work-9"></a>
9. **WS12 follow-ups** (`docs/spork/workstreams/ws12-pdq.md`): the ingest hook in the enrichment worker, the `Image`
   PDQ properties, a real hash gate (PhotoDNA and known-hash lists are owner and legal decisions), S-PDQ on IVF.
<a id="work-10"></a>
10. **WS13 follow-ups** (`docs/spork/workstreams/ws13-encoder.md`): image stages (libvips, YuNet, AuraFace) once P0d
    answers; re-measure on the nodes in P0a; probe-cache warm-up; the sparse leg.
<a id="work-11"></a>
11. **E19 and WS15a, the System 1 first spaces**: `HAMMING` similarity for binary codes, S-PDQ and S-TEXT built over every
    partition, `/similar/pdq` and `/similar/text` behind `SPORK_S1_*` flags. Needs the 4 TB drives and the backfill
    (13.4 days of CPU, starting by about 2027-01-16).

### Train 2, Q2

<a id="work-12"></a>
12. E1 cold install (before 2027-02-15) with E0.5 Raft log preservation.
<a id="work-13"></a>
13. WS7 retention: DeletionOrder saga, aging protocol (before 2027-03-22).
<a id="work-14"></a>
14. WS11 ObjectSet service and graph procedures; WS11b intel-platform writes; E20 allow-list bitmaps in the IVF scan.
<a id="work-15"></a>
15. W8 ROC tier and the CPU face and scene pass; WS15b S-FACE; S-IMG, S-TATTOO, S-DOC; S-STYLE onto IVF; WS8 style
    vectors; E22 per-leg calibration.
<a id="work-16"></a>
16. E8a and E8 block-max full-text postings (a changed format: never on a Recon path before it).
<a id="work-17"></a>
17. WS14 decision layer; WS9 Outbox detectors; WS10 watch and mission state.
<a id="work-18"></a>
18. Replication robustness: E2, E14, E5, E3; E25b and E25c versioning follow-ups.
<a id="work-19"></a>
19. W3d backups streamed to the object store; CSV subgraph export; registry-only GAV on n4.
<a id="work-20"></a>
20. Recon cutover behind `SPORK_*` flags, paced by the shadow-diff harness; Recon S1 panels.

### Train 3, Q3

<a id="work-21"></a>
21. E26 in production by about 2027-07 (warm partitions on 2 of 4 nodes; patch already on `main`; open points in
    `docs/spork/workstreams/e26-spike.md`).
<a id="work-22"></a>
22. E17 plugin-keyed FULL_TEXT, then valves 4 and 2 (warm text and the non-representative gallery to the object store).
<a id="work-23"></a>
23. E4 listener role, E16 forced installs off the apply thread, W3e restore-then-join, E15 replicated commit events.
<a id="work-24"></a>
24. E13 engine row and property filters (markings); E23 per-edge-type adjacency chains.

### Housekeeping

<a id="work-58"></a>
58. **DatabaseChecker post-drop rebuild retry coverage**: existing lock-contention tests cover failures before drop, not a retryable failure during creation after drop. Add a deterministic regression that forces that path and checks the rebuilt bucket index and metadata, including full-text counters.

<a id="work-25"></a>
25. Refresh `docs/spork/README.md` "Engine work" now that every worktree is merged (owner: architecture session).
<a id="work-26"></a>
26. Delete the superseded branch `worktree-agent-abfed0420842cfa29` and prune merged worktrees under `.claude/worktrees/`
    once the owner agrees.
<a id="work-27"></a>
27. Enable GitHub issues on `tenpointdata/SPORK` (owner) and move this list into issues.
<a id="work-28"></a>
28. Resolve the commit-policy conflict: `CLAUDE.md` lets sessions commit and push (explicit paths only), while the
    `docs/spork/README.md` "Conventions" line still says no commits from Claude sessions.

### Retrieval speed (read path), as of 2026-11-04

Owner goal: optimize retrieval speed. The CPU-cost A/B (upstream `4bc577f11` engine vs main `6748abd4d`, 5M
Recon-shaped records, three interleaved rounds per leg) is in
`.claude/worktrees/bench-main-combined/target/cpucost/comparison.md`. Its harness changes (the `cpucost` stage and the
opt-in IVF variant) are uncommitted in the `bench-main-combined` and `read-bench-63f0a8` worktrees.

<a id="work-29"></a>
29. **Ordered index scan with early LIMIT** (worktree `wf_e48018eb-d84-1`, in progress): the `structured` query
    (equality on `state`, ranges, `ORDER BY tsPosted DESC LIMIT 100`) costs about 755 ms CPU at 5M, 96% of the mix.
    Done when the planner walks `Record[state,tsPosted]` newest-first and stops at the limit, with result-equivalence
    tests and no regression on `feed24h`.
<a id="work-30"></a>
30. **Filtered vector kNN allow-lists** (worktree `wf_e48018eb-d84-2`, in progress): about 280 ms CPU and 220 MB
    allocated per query because the `filter` subquery becomes a `HashSet<RID>` per call. Done when the allow-list is
    index-only and primitive, about 10x cheaper, same neighbors.
<a id="work-31"></a>
31. **IVF defaults on low-dimensional vectors** (worktree `wf_e48018eb-d84-3`, in progress): on 24-d style vectors the
    defaults give recall@20 0.47 against 0.91 for `LSM_VECTOR`, at 1.7x the CPU. Done at recall@20 >= 0.9 with CPU no
    worse than `LSM_VECTOR` and the filtered advantage (41% less CPU) kept. Related to item 2.
<a id="work-32"></a>
32. **Latency A/B on a cluster node**: latency (p50/p99 at 1, 8, 32 clients) cannot be measured on the shared Mac (it never
    had a quiet window in 18 hours). Needs one idle 126 GB node for about 2 hours, Java 21, about 20 GB disk. Blocked on
    node provisioning. The interleaved, contention-gated runner is
    `.claude/worktrees/bench-main-combined/target/gated/gated-ab.sh`.
<a id="work-33"></a>
33. **HA hazard with `arcadedb.backup.enabled=false`** (any chunked index build, not IVF-specific): a leader write during a
    session build longer than `HA_QUORUM_TIMEOUT` ships a `TX_ENTRY` for a file only the leader's uncommitted session
    has, so followers can diverge. Details in `docs/spork/workstreams/ivf-vector.md`, round 6/7.

### Analyst workflow fit (Recon, from the 2026-11-05 analyst requirements)

A Recon analyst (Alisha Willemssen) set out the four workflows the move onto SPORK has to serve and what each one needs:
discovery against assessment for identity, grouping without collapsing for duplicates, connections whose basis is
visible, and historical comparison that does not read as verified movement. Most of it the design already answers
(`04-identity-resolution-design.md` for the time-aware compare model with its honest interval and its DISJOINT and
CONFLICT terms, `01-architecture.md` 2.6 for soft edges that are never automatic and whose rejections are kept, 2.7 for
`_prov`, markings and the ontology, E25 for history). Items 34 to 40 are the parts it does not, each traced to the
workflow it blocks; 41 to 44 are what those seven do not reach. The requirements as stated, the design principles
they impose (records immutable, the four-rung provenance ladder, the four clocks, a selector is not an identity
anchor) and the open questions back to the analyst are in
[docs/spork/10-analyst-requirements.md](docs/spork/10-analyst-requirements.md).

<a id="work-34"></a>
34. ~~**Evidence rows name no supporting records and no sighting dates.**~~ **Done 2026-11-09** (see Current state and
    Done). Kept here with its number so the references to it elsewhere still land. What it was: `identity.compare`, `identity.cohesion` and
    `identity.candidates` return evidence as `{type, kind, identifier, countA, countB, frequency, gapDays, weight,
    stdDev}` (`IdentityMatchModel.Evidence`, rendered in `AbstractIdentityProcedure.java:380-400`). The analyst sees
    which phone and how many ads on each side, then has to go and find those ads and their dates. That is precisely the
    "unexplained connections still require me to reconstruct the work" cost the move is meant to remove, and the
    requirement is "supporting and conflicting information and sources and relevant dates". Done when each evidence row
    carries, under a cap, the supporting member RIDs per side and each side's first and last sighting of that
    identifier, with no extra record reads on the unshared path (`ClusterProfile` already holds the per-member sorted
    time arrays, and a shared identifier is already read once for its frequency).
<a id="work-35"></a>
35. **The association question cannot be scoped to a period.** The analyst's phone question is not "who owns this
    number" but "what supports the association of this person to this number during the relevant time period". Today
    the caller has to pre-filter both clusters to the window, and the evidence rows do not say which sightings fell
    inside it, so "this number ties to her through 2023 and not after" is not one call. Done when compare takes a
    `from` / `to` window (procedure option, and the plugin route over it) and reports in-window and out-of-window
    sighting counts per identifier, scored on the window while the out-of-window sightings stay visible.
<a id="work-36"></a>
36. **A rejected candidate comes back on the next call.** 2.6 keeps rejected soft edges "so recomputation never
    re-creates them", but `identity.candidates` blocks and scores straight off the graph with no filter on rejected
    links or prior `ResolutionDecision`s, so an identity the analyst has already ruled out is re-surfaced every time.
    The requirement is retaining reviewed and rejected matches to prevent repeated work "while allowing reassessment
    when new info appears". Done when candidates excludes, or returns flagged with the decision id and date, any group
    with a rejected link or an unlink decision against the cluster; an option includes them; and reassessment is a new
    decision that supersedes rather than an overwrite.
<a id="work-37"></a>
37. **Re-ingest of the same source is not an indexed question.** `Record.urlHash` is a property with no index (2.1
    schema table; the `Url` key is still an open question in `workstreams/ws2-keys-schema.md`), and `upstreamRid` only
    makes ingest idempotent when upstream minted the same rid. So the first of the three cases the analyst needs
    separated, "the same source being ingested more than once", cannot be answered without a scan. Done when
    `(website, urlHash)` is a NOTUNIQUE HASH index on `Record` and a capture set for a URL is one lookup.
<a id="work-38"></a>
38. **Record grouping for review is not a route.** Storage dedup (exact-byte `textHash` on `TextBody`, SHA-256 on
    `Image`, PDQ clusters) never collapses records, which is the right half of "grouped, not necessarily collapsed in a
    way that removes their individual value"; what is missing is the other half, a group an analyst can review once.
    The three cases have to be told apart and labelled: same source captured twice (37), separate ads sharing
    attributes, and records possibly referring to the same person. The example to hold onto is different ad sites,
    same number, different photos including tattoos, where the extra photos were the positive ID: the group must
    surface what each member adds, not hide it. Done when a WS3 record-group route returns, for a record, its capture
    siblings, its attribute-sharing siblings with the shared identifiers named, and its identity siblings, each with
    its basis and its review state (39), and search rows carry the group id.
<a id="work-39"></a>
39. **There is no analyst assessment state.** `Review` in the schema is the upstream RedLight ad review vertex, not
    analyst triage. `ResolutionDecision` covers identity merges, splits, links and unlinks, and `BoardLabel` covers
    board work, but nothing records "I have looked at this record, or this candidate pair, and it is supported,
    rejected or unresolved", which is where the analyst's workflow actually ends and the only thing that stops repeat
    review. Done when an assessment exists per (subject, counterpart, Operating Context) with state supported,
    rejected or unresolved, the evidence snapshot it was made against, the actor Entry account and its audit entry, a
    versioned type so a later reassessment supersedes rather than overwrites, and it is returned on every search row
    and every candidate row. 36 and 38 both depend on it.
<a id="work-40"></a>
40. **Listed location is not distinguished from corroborated presence.** `Record.placeId`, `city`, `lat` and `lon` are
    what the ad listed, and nothing marks a place as independently corroborated, so the timeline and geo routes present
    listed cities as a trajectory. Analysts need the patterns "without automatically treating it as verified
    movements": many post the cities they are travelling to next, or several cities at once, and the distinctions that
    matter are when an ad was reportedly posted, when it was collected, what location it listed, and whether the
    presence is corroborated. The first two are already separate indexed properties (`tsPosted`, `tsCollected`). Done
    when a place assertion carries its basis (listed in the ad, analyst corroborated, independently sourced), the
    timeline and geo routes return the basis per point and can filter on it, and no route labels a listed sequence as
    movement.

<a id="work-41"></a>
41. **A shared selector scores the same whatever kind of number it is.** The analyst's hardest cases are VoIP and
    burner accounts: "shared info is not automatically a verified identity or relationship", and "the use of VoIP makes
    this so much more difficult for me". A selector is a time-boxed, shared, reassignable handle, but
    `identity.compare` and `identity.cohesion` weight a shared phone by frequency and gap alone, with no notion of
    selector class and no discount when the two sides' sightings never overlap. Done when evidence weight is discounted
    by interval overlap and by a selector class (private, VoIP range, known aggregator or shared number, recycled
    handle), the class is on the evidence row so the analyst can see why a match was discounted, and the class table is
    data rather than code so it can be corrected without a release. Depends on 35 for the interval. The class tiers
    themselves are a question for the analyst (`docs/spork/10-analyst-requirements.md` 7.5).
<a id="work-42"></a>
42. **Thresholds that drop candidate rows, rather than rank them.** The analyst wants more potential connections to
    review, not fewer, on the condition that she can see what connects them: she would "generally prefer more potential
    connections I just have to review", provided she can "quickly see what exactly connects them". Every instinct
    during tuning runs the other way, so the candidate path needs an audit against the directive. Done when every
    threshold on the `identity.candidates` path is either a ranking input or an explicit, documented,
    caller-overridable cap, no scoring threshold silently removes a group from the result, and the result says how many
    were capped. Depended on 34, which is done, so a row now explains itself and recall is affordable.
<a id="work-43"></a>
43. **The provenance ladder is not enforced at the boundary.** Four rungs have to stay apart end to end: records
    sharing a selector, a source associating a selector with a person, an analyst having assessed that record, and an
    analyst asserting the relationship (`docs/spork/10-analyst-requirements.md` P3). Soft edges carry `method`,
    `evidence[]`, `createdBy` and `opContext` (2.2), which is the right struct, but the rung is not a typed property
    and nothing stops a route, a graph view or a CSV export from rendering a co-occurrence as "linked". One flattening
    layer anywhere destroys the distinction for every consumer above it. Done when the rung is a typed, mandatory
    property on every connection a route can return, the write routes refuse a connection without one, the export and
    expand paths carry it, and a test asserts that no response field describes a rung-0 or rung-1 connection in rung-2
    or rung-3 language.
<a id="work-44"></a>
44. **Reserve the assessment type in schema v1 (Q1), ahead of the product decision in 39.** 39 is correctly a product
    decision, but its *shape* should land with schema v1 rather than with its routes: every day Recon runs on SPORK
    without it is a day of analyst judgements that are not captured and cannot be recovered afterwards, and
    retrofitting a versioned judgement type onto sealed partitions is materially harder than reserving it now. Done
    when schema v1 carries the type and its key with the four states (unexamined by absence, unresolved, supported,
    rejected), versioned so a reassessment supersedes, with the actor Entry account and audit entry, and the fields
    that need the product decision left open. Owner decision, narrower than 39: reserve the type and its key now so the
    product decision can be made later without a migration.

### Stress report 2026-11-11 (sarah-clusters, 4-node cluster df1db5 to df1db8)

The report (8 issues) was worked on two branches off `main`: `optimization` (issues 4 to 7) and `fix/sql-errors` (1 to 3),
both pushed and green on their targeted lanes, neither merged yet. Design and guidance: 
`docs/spork/workstreams/ha-commit-pipelining.md` and `docs/spork/workstreams/http-client-guidance.md`.

<a id="work-48"></a>
48. **Leader crash after about 15 h of sustained writes (report issue 8).** df1db5 dropped all connections at
    2026-11-11 06:23:49 UTC and was back as leader by 06:35; no data lost. Blocked on the server log, journal / OOM
    killer output and any `hs_err_pid*.log` from df1db5 and the HA log of df1db6. Fix branch `fix/leader-crash` once
    the cause is known.
<a id="work-49"></a>
49. **HA same-file commit pipelining (report issue 4).** A leader commit keeps its file commit locks from phase 1 to
    `completeCommit`, across the Raft round trip, so one bucket caps at 1 / round trip. Design in
    `ha-commit-pipelining.md`, blocked on the six engine invariants listed there. Relief today: more buckets per type
    on HA databases (`typeDefaultBuckets` 8 to 16 before the schema); that operator note belongs in
    `docs/spork/config/README.md` (architecture session).
<a id="work-50"></a>
50. **Hub edge-list head conflicts (report issue 5).** Every whole-script retry in the in-JVM reproduction
    (`MultiTypeUploadConflictBenchmark`) is two transactions flipping the same hub vertex's edge-list head. Options:
    replay the head flip at commit under the edge-list lock, or a per-type initial chunk size (`edgeListInitialChunkSize=512`
    cut retries to 0.002/upload but is JVM-wide; see C7 and E24). First read `txRetries` and
    `pageConflictsByFile.top` on the cluster to confirm the lab numbers.
<a id="work-51"></a>
51. **Heap per upload (report issue 5).** About two 64 KB copies of every touched page per commit, 14 to 25 MB per
    upload with zero conflicts. Copy only the touched range, or smaller bucket pages.
<a id="work-52"></a>
52. **More client errors to surface (report issue 3 follow-up).** Plan-time `CommandExecutionException` refusals are
    still a bare 500 in production; move the ones a caller can fix to client-error types. `PageConflictStats` also has
    no HTTP reset route.
<a id="work-53"></a>
53. **Two `docs/spork/config/` files edited outside their owner.** `README.md` and `read-node.properties` gained the
    `httpQueryElevatedMaxResultRows` note on `optimization`; the architecture session should confirm or move them.
<a id="work-54"></a>
54. **The Composite pipeline runs the unit lane only.** `composite.pipeline.json` leaves out the `slow`, `vector` and
    `benchmark` tags, the `-Pintegration` ITs and `e2e`, which upstream CI runs as separate lanes
    (`.github/workflows/mvn-test.yml`). Done means: either optional (`"required": false`) Composite suites for the
    engine `slow` and `vector` lanes with their own timeouts, or a decision recorded here that GitHub CI alone covers
    them. The unit lane is also one sequential JVM per module; engine alone takes about 29 minutes on this Mac.
<a id="work-55"></a>
55. **Wildcard-bound test fixtures lose their traffic on a busy Mac.** A fixture that listens with
    `new ServerSocket(0)` (wildcard) and is dialled at `127.0.0.1` is bypassed when any other process binds
    `127.0.0.1` on the same port: macOS routes the connection to the specific bind (measured 2026-11-14). It made
    `Issue7796RemoteServerAdminCommandsTest` and `Issue8710RemoteServerSecurityRoutesFailoverTest` fail in full runs
    ("expected size N but was 0", "JSONObject[result] not found"). Every site under `network/src/test` now binds
    `InetAddress.getLoopbackAddress()`. Still bare: about 10 sites in `ha-raft` tests and `BoltPortConfigIT`. Done means
    those bind loopback too, and `HardcodedTestServerPortsTest` flags a bare `new ServerSocket(0)` in tests.
<a id="work-56"></a>
56. **Engine unit-lane flakes under machine load (2026-11-14, load average 10 to 16).** One full run of 3 failed
    these, each green 3 of 3 when rerun alone: `Issue5587TxRetryExponentialBackoffTest.laterRetriesBackOffFurtherThanEarlierOnes`
    (asserts measured millisecond gaps, "gaps [91, 38, 0, 31] ... [56, 0, 0, 28]": move it to
    `StallAwareStopwatch` or assert the computed delays), `WalCommitOrderingTest.publishFailureWithWalDisabledFencesAndKeepsTheIdentities`
    (expected 2 but was 1) and `QueryHeapBudgetIssue8591Test.concurrentQueriesCannotHoldMoreThanTheBudget` (a count of
    0 where 1 or 2 was expected). A later run added `PageManagerReadCoalescingTest.threadsMissingTheSamePageShareOnePhysicalRead`
    (2 physical reads where 1 was expected), and the known `Issue10915VectorIndexSizedOnFirstVectorTest` and
    `Issue7603LeaderForwardHopTest`. Done means each holds under a loaded full-lane run, with the race named in its fix.
    Fixed 2026-11-15: `LocalDatabaseLookupByRIDsTest.readsEveryPageOnceAndOnlyTheDistinctPages` (41 pages for 40; the
    `PageManager` counters are JVM-wide, so it now asserts the least of three measurements). Also seen once, cleared by
    the rerun: `Issue4712ReplicatedWriteLockTest.applyChangesRespectsPerPageIoLock`. Fixed 2026-11-18: the engine
    fork exiting with code 0 and no dump ("terminated without properly saying goodbye", three runs on 2026-11-15, in
    `Issue10548GAVVarLengthExpandTest`, `PdqBandsTest` and one more) was macOS quitting it. ImageIO in the similarity
    hashes made the non-headless fork a Dock app ("ForkedBooter" in loginwindow's log, two forks quit in the same
    second), and AWT answers Quit with `System.exit(0)`. The root pom now runs surefire and failsafe with
    `-Djava.awt.headless=true`, and `HeadlessTestForkTest` fails if that goes.
<a id="work-58"></a>
58. **Investigate directory-read failures (2026-11-28).** The post-merge
    `mvn -o -B -pl server -am test -DexcludedGroups=slow,benchmark,vector` run logged a cluster of openCypher test
    errors on `FileManager` directory `canRead()` around 20:03, then the `ej activity run` wrapper terminated with
    `sqlite3.OperationalError: database is locked` before the engine finished or server started. Three affected classes
    passed on recheck (180 tests); the cause of the directory errors is unconfirmed. Logs are `/tmp/spork-merged-suite.log`
    and `/tmp/spork-permission-recheck.log`. A subsequent direct Maven run passed engine and server (log
    `/tmp/spork-c3899e5-suite.log`), without reproducing the errors. Done when their cause is established.

### Waiting on the owner (gates)

- 4 TB replacement drives on every node by about 2027-01-15, ideally before the cluster is first formed.
- One idle cluster node for the retrieval latency benchmark (item 32), once the nodes are provisioned.
- Object store: S3-compatible or not, free capacity, Object Lock, who holds the encryption keys (gates plan E and
  backups).
- Faces: image counts per record, existing crops or embeddings, permitted purposes, rules for minor-flagged faces.
- Governance: marking model, link markings, 28 CFR Part 23, retention per data class, legal-hold authority, tenancy.
- Licences and partners: ROC EULA (Q-ROC1 to 5), DINOv3, TraffickCam / Hotels-50K.
- Whether Recon's move waits for the index if it is not ready at the Q1 exit.
- Warm-data deletion rewrite cadence (E26).
- The full list is section 9.2 of the architecture (25 questions) and 9.3 for ROC.

## Known issues and gotchas

- **Shared checkout.** Several Claude sessions work in this checkout and its worktrees at once. Stage by explicit path,
  never `git add -A`; check `git status` and recent mtimes before editing; run one Maven build at a time in the main
  checkout; never `mvn install` from a trial tree (it overwrites `~/.m2` for everyone).
- **Doc ownership.** Each file in `docs/spork` has one owning session: the architecture session owns 00, 01,
  02-retrieval-speed, `model/`, `research/`, `config/` (the S1 re-plan session edits 01, README and `budget.py` for owner
  decisions); feature roadmap, 03 and 09 belong to the Goal session; 04 and 05 to identity; 06 to stylometry; 07 to
  Entry; 08 to native versioning.
- **Maven here runs on Homebrew JDK 26** (`mvn -v`), CI on 21. `PostBatchHandlerForwardRequestTest` failed every run on
  26 because `BodyPublishers.ofInputStream` reports a failing supplier through `onError` there instead of throwing; the
  test now accepts both (2026-11-14). A test that passes on CI and fails here every time: check the JDK first. JDK 26
  also makes `HttpRequest.timeout()` bound the response body, so the JDK's timer races our own deadlines (it made
  `Issue7603LeaderForwardHopTest`'s stalled-stream case fail 2 of 3 attempts until 62bfe6966). Check a JDK-behaviour
  assertion on both with `JAVA_HOME=$(/usr/libexec/java_home -v 21)`.
- **Upstream flakes** that also fail on pre-SPORK `main`: `HaLeadershipTransferIT`,
  `SelectParallelIteratorTest.nonThrowingTimeoutTruncatesWhileStreaming`.
- **A new engine dependency must be added to the shade excludes in `gremlin/pom.xml`**, or `ShadedJarLayoutTest`
  (gremlin-it) fails because it is bundled unrelocated (RoaringBitmap, b06bc7a05). It only runs once `arcadedb-server`
  passes, so a server failure hides it.
- **A test listener must bind loopback, not the wildcard.** On macOS a `127.0.0.1:P` bind by any other process wins
  over a wildcard `*:P` one, so a fixture dialled at `127.0.0.1` sees nothing while a stranger answers (Open work 55).
  Use `new ServerSocket(0, n, InetAddress.getLoopbackAddress())`.
- **`Issue10153AlreadyExistsTest` allow-lists throw sites by exception type name.** Each entry of
  `noSourceRefusesATakenNameWithAnotherType` reads `file:ExceptionSimpleName:message prefix`, so narrowing a thrown
  exception to a subclass (as e82e953c4 did with `IndexDefinitionConflictException` in `CreateIndexStatement`) makes the
  site read as an offender that should throw `AlreadyExistsException`. Rename the entry in the same commit (566e86c2f).
- **Test forks must stay headless on a Mac.** A forked JVM that touches AWT without `-Djava.awt.headless=true`
  becomes a Dock app, and any Quit sent to it kills the run with exit code 0 and no dump. The root pom sets the flag;
  a module that overrides `argLine` must keep it.
- **Two green branches can fail to compile together** (seen in the consolidation); compile and run the full lanes after
  merging.
- **Benchmarks need a quiet machine.** Check `uptime` (load under about 4), run A and B interleaved in one window, and
  never compare legs measured hours apart. The 2026-11-03 5M A/B was ruined by contention and is not citable.
- **Commit an architecture worktree only when merging it**: its review loops keep editing after it is first reported
  clean.
- No em dash character in any doc or response (project `CLAUDE.md`).

## Recent decisions

- 2026-11-03: hardware fixed at 4 nodes x 126 GB, no GPU, 2 TB drives replaced by 4 TB (round 10).
- 2026-11-03: plan C (E26 warm partitions on 2 of 4 nodes) then plan E (C plus object-store valves 2 and 4, E17
  committed); "replicate, do not shard" now holds for hot data only.
- 2026-11-03: scene and tattoo search on the hot window only; OCR on new images only.
- 2026-11-03: the plan is scheduled by gates, not engineering time (round 9); the System 1 index ships from the
  beginning (round 8).
- 2026-11-03: one structured-search engine core with the plugin layered on top; search totals are estimates by default,
  exact count opt-in (D57).
- 2026-11-03: version history is native to the engine (E25), not modelled with assertion nodes or edge validity stamps.
- 2026-11-03: all work consolidated onto `main`; sessions may commit and push, staging explicit paths only.
- 2026-11-04: GitHub issues are disabled on the remote, so open work lives in this file until they are enabled.
- 2026-11-09: the records behind an evidence row ride on `SharedFeature`, not on a second lookup, because
  `compare = score(features(...))` is pinned by `IdentityFeaturesAndModelsTest` and anything the evidence shows has to
  reach it through the features. The member indices come off `ClusterProfile`, which already walks every (member,
  identifier) pair, so the row costs an `int` per pair and no extra read; the cap is applied when the row is rendered,
  so it never touches a weight.
- 2026-11-09: the 2026-11-05 analyst requirements are recorded as open work (34 to 40), not as architecture changes. The
  design already answers the bulk of them, the seven gaps are each traceable to a named route, index or procedure field,
  and 01 and 04 belong to other sessions. Assessment state (39), the record-group route (38) and the basis on a place
  assertion (40) are in the human lane because each needs a Recon product or governance decision before it is schema.
- 2026-11-14: `REBUILD INDEX` takes the index definition once, before the first drop, and an attempt that follows a
  post-drop `NeedRetryException` only re-creates the index from it (each creation gets its own
  `IndexMetadata.copyForRebuildAttempt`). The retry used to ask the dropped index `isCompacting()` and failed with "is not
  valid", which was the intermittent red of `LSMIVFVectorIndexReviewTest...WithoutTheDatabaseLock`; pinned by
  `RebuildIndexRetryAfterDropTest`. `DatabaseChecker`'s bucket-index rebuild loop has the same shape but asks nothing
  that refuses on a dropped bucket index, so it was left alone.
- 2026-11-14: Composite's spork test suite is the CI unit lane, recorded in `composite.pipeline.json`, not
  `mvn -B test` over everything. The old command ran every tag of every module in one JVM per module inside an 1800 s
  cap and always ended in "step 1 timed out" with no failing case (the last run sat in `ACIDTransactionTest`'s
  `@Tag("slow")` 100k-record case). The excluded lanes are Open work 54. The suite reruns a failed test up to twice
  (`-Dsurefire.rerunFailingTestsCount=2`, on the Composite command only, not in the pom): five full runs each met a
  different timing flake out of ~26,000 tests (Open work 56), so a single-shot run is red by chance; a rerun-pass is
  reported as flaky, and a test that fails every attempt still fails the build.
- 2026-11-14: `Issue10915VectorIndexSizedOnFirstVectorTest`'s PRODUCT case was a test flake, not an engine bug: the PQ
  search re-scores only `k * rerankOversample` candidates, so the test now reranks every candidate (cd7c891ed) and is off
  the upstream-flakes list.
- 2026-11-15: `Issue5587TxRetryExponentialBackoffTest.laterRetriesBackOffFurtherThanEarlierOnes` was a test flake, not a
  backoff bug: it compared late against early gap sums of a few ms each and discounted JVM stalls per gap, but
  `JvmStallMonitor` charges a stall when its sampler wakes, so a per-gap discount lands in the wrong gap (gaps of 45 ms
  in a 4 ms window, 0 ms in a 128 ms one). It now asserts a raw-wall-clock floor on the late half (noise only adds) and a
  stall-discounted tripwire on the early half as one span. Rule for timing tests: discount stalls over one span, never
  over gaps shorter than the sampler's 10 ms tick plus tolerance.

## Handoff policy

This policy applies to every project on this account. Keep it, in full, in every `HANDOFF.md` and mirror it in
`AGENTS.md`.

### Handoff policy: keep every project handoff-ready

Any repository you work in must stay in a state where another agent (Claude, Codex, Gemini, Antigravity, or a human) can
pick up the work cold, with no access to this conversation. Two things make that true, and you maintain both:

1. **`HANDOFF.md` at the repository root.** The single entry point for whoever comes next. It holds: what the project is
   and where its pieces live (code, data, services, deploy targets); the current state, under a dated stamp; how to set
   up, run, test and deploy; the open work, each item linked to its GitHub issue; known issues and gotchas; recent
   decisions and why; and this handoff policy itself, in full, so the instruction survives the handoff.
2. **GitHub issues for every open piece of work.** Anything unfinished, deferred, newly discovered, or decided against
   for now gets an issue with enough context to act on without this conversation: what, why, where in the code, and
   what done looks like. Close issues when the work lands and reference them from the commit or PR. The open-work list
   in `HANDOFF.md` points at issues; it never carries work that has no issue.

**When to update:** at the end of any session or turn that changed code, state, configuration, or plans, before the
final commit or push. Refresh the current-state stamp, add or close issues, and record decisions made. If a repository
has no `HANDOFF.md`, create it and the issues as your first act there. If it has no GitHub remote, say so in
`HANDOFF.md` and keep an `## Open work` list there until one exists.

**Propagation:** every `HANDOFF.md` you create or update contains this policy, so an agent that reads only the
repository learns to keep maintaining it. Also mirror it in the repository's `AGENTS.md` (read by Codex, Gemini CLI and
others) and have the repository's `CLAUDE.md` import that file with `@AGENTS.md`.

### Repository hosting and permissions

- **Where new repositories go:** work repositories live under the `tenpointdata` GitHub organization; `cybersicilian` is
  the owner's personal account. When a project needs a remote, propose the organization first. Private by default.
- **Creating a repository may be denied** by an agent's permission classifier even for a private repo. Do not work
  around it: prepare the exact commands (a `scripts/bootstrap-github.sh` that creates the repo, pushes, adds labels and
  files the drafted issues), record in `HANDOFF.md` that the remote is pending, and hand the command to the owner.
- **Repository-specific conventions win where stricter.** This policy is the floor, not the ceiling.
- **Shared folders:** when two sessions work in one checkout, stage by explicit path, never `git add -A`, and do not edit
  files the other session owns.
- **This repository:** the remote exists but has issues disabled; the open-work list above stands in for issues until
  they are enabled.
## Deltas

<!-- composite:deltas · newest first; Composite rewrites this block on every merge (ej handoff merge / merge_handoff) -->
- **2026-11-30 11:03 MST** · codex-mcp-client · `claude/vector-parallel-search-f7403e` `c638a15`→`867139d` (50 commits) · `h-ec40a7` — Recovered vector parallel-search worktree; implementation and identical report were already on main. Preserved report in branch history and merged main; 39 engine and 14 server focused tests passed. **Decided:** Kept the original report intact and merged main without rewriting history.
- **2026-11-30 11:03 MST** · codex-mcp-client · `claude/read-bench-63f0a8` `9363c1e`→`ecc34f9` (1 commit) · `h-920919` — Recovered retrieval CPU-cost benchmark, tests and profiling report; merged current main and retained its OrientDB comparison. JDK 26 reactor and five benchmark tests passed. **Next:** Run CPU-cost measurements on the intended dataset when needed. **Decided:** Retained the baseline implementation's explicit IVF refusal; exposed cpucost in the current driver and preserved both reports.
- **2026-11-28 18:53 MST** · me · `ej/20261128-183912-b222a8` `9aed6ef`→`1886891` (1 commit) · `h-77e704` — Restore indexes whose headers WAL replay recovers after the initial schema load; deterministic crash regression passes. **Next:** Engine unit suite is running; inspect /tmp/spork-engine-suite.log for final result. **Decided:** Reload schema only when index definitions were unavailable, then invalidate recovered BM25 counters.
- **2026-11-28 18:48 MST** · me · `ej/20261128-183955-a97512` at `9aed6ef`, no commits · `h-0740aa` — Fixed time-series ingestion census scanning hidden run-directory copies; added nested-module and hidden-directory regression. **Next:** Time-series suite verification in progress. **Decided:** Prune hidden directories during the production-source census while retaining normal nested module scanning.
- **2026-11-28 10:01 MST** · codex-mcp-client · `ej/20261128-100109-00cbc9` at `3c517ed`, no commits · `h-5cd56f` — Linked all ranked triage entries to stable local numbered open-work records; checked 55 unique anchors and 19 links. **Next:** Owner enables GitHub issues and migrates the open work (item 27); checker still requires issue references. Separate Maven flakes remain under item 56. **Decided:** Local anchors provide navigation without inventing GitHub issues or implying Composite can claim local numbers.
- _Older hand-offs, a line each; `ej handoff log` has them whole:_
- **2026-11-28 09:55 MST** · codex-mcp-client · `h-bb4519` — Investigated c-322ebc: prior loginwindow evidence identified macOS Quit of the AWT-registered fork; existing c341a80f9 headless fix and guard remain in place. **Next:** Separate load flakes remain in open work 56; a full suite with the headless fix was not run in this investigation.
- **2026-11-28 09:33 MST** · codex-mcp-client · `h-d0191c` — Verified card c-d29648 was already diagnosed and fixed by c341a80f9: macOS Quit reached an AWT-registered test fork. **Next:** The other load flakes in open work 56 remain under active investigation; a full suite with the headless fix was not run in this investigation.
- **2026-11-28 08:06 MST** · codex-mcp-client · `h-cb01f8` — Verified the current handoff check and documented its remaining issue-tracker limitation. **Next:** Owner enables GitHub issues (open work 27), then migrate the numbered work and triage to real issue references.
- **2026-11-28 07:53 MST** · codex-mcp-client · `h-65822c` — Consolidated the existing Current state section and shortened the handoff stamp. **Next:** Enable GitHub issues before migrating the recorded open work; DatabaseChecker post-drop retry coverage remains open.
- **2026-11-28 07:43 MST** · codex-mcp-client · `h-7a8991` — Reviewed DatabaseChecker's post-drop index rebuild retries against the SQL failure; no matching invalid TypeIndex call found. **Next:** Add a deterministic checker test that injects a retryable failure during index creation after drop, including full-text metadata and counters.
- **2026-11-18 11:09 MST** · claude-code · `h-04ed06` — The goal was to fix a failing test case involving index rebuilding under live ingestion.
- **2026-11-15 21:56 MST** · claude-code · `h-cb0e7d` — The spork maven suite passes again: `mvn -B verify -DexcludedGroups=slow,benchmark,vector -Dsurefire.rerunFailingTestsCount=2 -pl !e2e` gave BUILD SUCCESS in 1 h 09 min, 0 failures, 0 flakes. **Next:** The intermittent engine fork exit (code 0, no dump) seen once on PdqBandsTest stays under Open work 56.
- **2026-11-15 08:11 MST** · claude-code · `h-e6557c` — Finished the spork maven suite fix begun by agent 20261114-141834-412462 (fork h-0f50d8). **Next:** Open work 57: write a deterministic reproduction of a bucket index losing its header page after kill() and reopen (Issue10051Bm25CounterRepairTest), then fix recovery or explain the loss.
- **2026-11-09 09:06 MST** · local-agent-mode-eng-journal · `h-bc7d3a` — Built HANDOFF open work 34: every SHARED evidence row of identity.compare, cohesion, candidates and features now names the records behind it (recordsA / recordsB as {record, at} per member, cut at the new evidenceRecords option, default 10) and each side's fi… **Next:** 37 (the (website, urlHash) index on Record) and 35 (a from/to window on identity.compare) are the next small items in the agents' lane; 42 is now unblocked, since a candidate row explains itself. **Issues:** closed #34.
- **2026-11-09 08:13 MST** · local-agent-mode-eng-journal · `h-0184a1` — Wrote docs/spork/10-analyst-requirements.md: the 2026-11-05 Recon analyst requirements as stated, the design principles they impose, and the questions to put back to her. **Next:** 41, 42 and 43 are in the agents' lane behind 34 and 35 (42 depends on 34, 41 on 35).
- **2026-11-09 08:09 MST** · local-agent-mode-eng-journal · `h-f5b0fd` — Mapped the 2026-11-05 Recon analyst requirements (identity discovery vs assessment, grouping without collapsing, connections with a visible basis, historical comparison that is not verified movement) onto SPORK's design. **Next:** Items 34, 37 and 35 are the small self-contained engine wins in the agents' lane: evidence rows carrying their supporting record RIDs and sighting dates, a (website, urlHash) index on Record, and a f…
<!-- /composite:deltas -->

