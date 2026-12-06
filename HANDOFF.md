# SPORK handoff

**Last updated:** 2026-12-06 09:59 MST, by codex-mcp-client: Moved detailed open-work records to docs/engineering/open-work-details.md and retained a one-line linked index in HANDOFF.md. Earlier hand-offs are under Deltas and in `ej handoff log`.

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

On 2026-11-28, WAL recovery was corrected to reload indexes whose headers were absent during the initial schema load; the deterministic full-text crash regression passed. After merging the time-series census fix, the engine, network, integration and server unit lanes completed successfully: respectively 25,509, 658, 844 and 3,071 tests, with no failures or errors (32 skipped in total). The earlier interrupted run's directory-read errors did not recur, but their cause remains unconfirmed; see open work 59.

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
the retrieval-speed worktrees named in [their records](docs/engineering/open-work-details.md#work-29). Re-rank when you finish: drop what you closed, add what you found,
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

GitHub issues are disabled on `tenpointdata/SPORK`. Until they are enabled, the [detailed records](docs/engineering/open-work-details.md) and this index track open work; file each item as an issue when enabled. Stable `work-N` anchors link triage to these
local records; they are not GitHub issue numbers. Sizes and gates are in
[01-architecture.md section 8](docs/spork/01-architecture.md).

### Train 1, Q1 (Recon onto SPORK, until about 2027-01-29)

1. <a id="work-1"></a> [Phase 0 measurements and drills](docs/engineering/open-work-details.md#work-1)

2. <a id="work-2"></a> [IVF recall gate](docs/engineering/open-work-details.md#work-2)

3. <a id="work-3"></a> [WS1 infrastructure](docs/engineering/open-work-details.md#work-3)

4. <a id="work-4"></a> [WS2 follow-ups](docs/engineering/open-work-details.md#work-4)

5. <a id="work-5"></a> [WS3 `spork-recon`, remaining slices](docs/engineering/open-work-details.md#work-5)

6. <a id="work-6"></a> [WS4](docs/engineering/open-work-details.md#work-6)

7. <a id="work-7"></a> [WS5](docs/engineering/open-work-details.md#work-7)

8. <a id="work-8"></a> [WS6](docs/engineering/open-work-details.md#work-8)

9. <a id="work-9"></a> [WS12 follow-ups](docs/engineering/open-work-details.md#work-9)

10. <a id="work-10"></a> [WS13 follow-ups](docs/engineering/open-work-details.md#work-10)

11. <a id="work-11"></a> [E19 and WS15a, the System 1 first spaces](docs/engineering/open-work-details.md#work-11)


### Train 2, Q2

12. <a id="work-12"></a> [E1 cold install (before 2027-02-15) with E0.5 Raft log preservation](docs/engineering/open-work-details.md#work-12)

13. <a id="work-13"></a> [WS7 retention](docs/engineering/open-work-details.md#work-13)

14. <a id="work-14"></a> [WS11 ObjectSet service and graph procedures; WS11b intel-platform writes; E20 allow-list bitmaps in the IVF scan](docs/engineering/open-work-details.md#work-14)

15. <a id="work-15"></a> [ROC tier, face and scene processing, vector spaces and calibration](docs/engineering/open-work-details.md#work-15)

16. <a id="work-16"></a> [E8a and E8 block-max full-text postings](docs/engineering/open-work-details.md#work-16)

17. <a id="work-17"></a> [WS14 decision layer; WS9 Outbox detectors; WS10 watch and mission state](docs/engineering/open-work-details.md#work-17)

18. <a id="work-18"></a> [Replication robustness](docs/engineering/open-work-details.md#work-18)

19. <a id="work-19"></a> [W3d backups streamed to the object store; CSV subgraph export; registry-only GAV on n4](docs/engineering/open-work-details.md#work-19)

20. <a id="work-20"></a> [Recon cutover behind `SPORK_*` flags, paced by the shadow-diff harness; Recon S1 panels](docs/engineering/open-work-details.md#work-20)


### Train 3, Q3

21. <a id="work-21"></a> [E26 warm partitions in production](docs/engineering/open-work-details.md#work-21)

22. <a id="work-22"></a> [E17 plugin-keyed FULL_TEXT, then valves 4 and 2 (warm text and the non-representative gallery to the object store)](docs/engineering/open-work-details.md#work-22)

23. <a id="work-23"></a> [E4 listener role, E16 forced installs off the apply thread, W3e restore-then-join, E15 replicated commit events](docs/engineering/open-work-details.md#work-23)

24. <a id="work-24"></a> [E13 engine row and property filters (markings); E23 per-edge-type adjacency chains](docs/engineering/open-work-details.md#work-24)


### Housekeeping

58. <a id="work-58"></a> [DatabaseChecker post-drop rebuild retry coverage](docs/engineering/open-work-details.md#work-58)

25. <a id="work-25"></a> [Refresh the engine work documentation](docs/engineering/open-work-details.md#work-25)

26. <a id="work-26"></a> [Delete the superseded branch `worktree-agent-abfed0420842cfa29` and prune merged worktrees under...](docs/engineering/open-work-details.md#work-26)

27. <a id="work-27"></a> [Enable GitHub issues on `tenpointdata/SPORK` (owner) and move this list into issues](docs/engineering/open-work-details.md#work-27)

28. <a id="work-28"></a> [Resolve the commit-policy conflict](docs/engineering/open-work-details.md#work-28)


### Retrieval speed (read path), as of 2026-11-04

29. <a id="work-29"></a> [Ordered index scan with early LIMIT](docs/engineering/open-work-details.md#work-29)

30. <a id="work-30"></a> [Filtered vector kNN allow-lists](docs/engineering/open-work-details.md#work-30)

31. <a id="work-31"></a> [IVF defaults on low-dimensional vectors](docs/engineering/open-work-details.md#work-31)

32. <a id="work-32"></a> [Latency A/B on a cluster node](docs/engineering/open-work-details.md#work-32)

33. <a id="work-33"></a> [HA hazard with `arcadedb.backup.enabled=false`](docs/engineering/open-work-details.md#work-33)


### Analyst workflow fit (Recon, from the 2026-11-05 analyst requirements)

34. <a id="work-34"></a> [Evidence rows: completed 2026-11-09](docs/engineering/open-work-details.md#work-34)

35. <a id="work-35"></a> [The association question cannot be scoped to a period](docs/engineering/open-work-details.md#work-35)

36. <a id="work-36"></a> [A rejected candidate comes back on the next call](docs/engineering/open-work-details.md#work-36)

37. <a id="work-37"></a> [Re-ingest of the same source is not an indexed question](docs/engineering/open-work-details.md#work-37)

38. <a id="work-38"></a> [Record grouping for review is not a route](docs/engineering/open-work-details.md#work-38)

39. <a id="work-39"></a> [There is no analyst assessment state](docs/engineering/open-work-details.md#work-39)

40. <a id="work-40"></a> [Listed location is not distinguished from corroborated presence](docs/engineering/open-work-details.md#work-40)

41. <a id="work-41"></a> [A shared selector scores the same whatever kind of number it is](docs/engineering/open-work-details.md#work-41)

42. <a id="work-42"></a> [Thresholds that drop candidate rows, rather than rank them](docs/engineering/open-work-details.md#work-42)

43. <a id="work-43"></a> [The provenance ladder is not enforced at the boundary](docs/engineering/open-work-details.md#work-43)

44. <a id="work-44"></a> [Reserve the assessment type in schema v1 (Q1), ahead of the product decision in 39](docs/engineering/open-work-details.md#work-44)


### Stress report 2026-11-11 (sarah-clusters, 4-node cluster df1db5 to df1db8)

48. <a id="work-48"></a> [Leader crash after about 15 h of sustained writes (report issue 8)](docs/engineering/open-work-details.md#work-48)

49. <a id="work-49"></a> [HA same-file commit pipelining (report issue 4)](docs/engineering/open-work-details.md#work-49)

50. <a id="work-50"></a> [Hub edge-list head conflicts (report issue 5)](docs/engineering/open-work-details.md#work-50)

51. <a id="work-51"></a> [Heap per upload (report issue 5)](docs/engineering/open-work-details.md#work-51)

52. <a id="work-52"></a> [More client errors to surface (report issue 3 follow-up)](docs/engineering/open-work-details.md#work-52)

53. <a id="work-53"></a> [Two `docs/spork/config/` files edited outside their owner](docs/engineering/open-work-details.md#work-53)

54. <a id="work-54"></a> [The Composite pipeline runs the unit lane only](docs/engineering/open-work-details.md#work-54)

55. <a id="work-55"></a> [Wildcard-bound test fixtures lose their traffic on a busy Mac](docs/engineering/open-work-details.md#work-55)

56. <a id="work-56"></a> [Engine unit-lane flakes under machine load (2026-11-14, load average 10 to 16)](docs/engineering/open-work-details.md#work-56)

59. <a id="work-59"></a> [Investigate directory-read failures (2026-11-28)](docs/engineering/open-work-details.md#work-59)


### Waiting on the owner (gates)

- 4 TB replacement drives on every node by about 2027-01-15, ideally before the cluster is first formed.
- One idle cluster node for the retrieval latency benchmark (item 32), once the nodes are provisioned.
- Object store: S3-compatible or not, free capacity, Object Lock, who holds the encryption keys (gates plan E and backups).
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
- **2026-12-06 09:59 MST** · codex-mcp-client · `ej/20261206-095743-e47556` at `4fd9627`, no commits · `h-3ffcac` — Moved detailed open-work records to docs/engineering/open-work-details.md and retained a one-line linked index in HANDOFF.md. **Next:** Maintain the index and detail records together; migrate them to GitHub issues when enabled. **Decided:** Preserve every existing record and stable triage anchor; distinguish the two previously duplicated work-58 anchors.
- **2026-11-30 11:03 MST** · codex-mcp-client · `claude/vector-parallel-search-f7403e` `c638a15`→`867139d` (50 commits) · `h-ec40a7` — Recovered vector parallel-search worktree; implementation and identical report were already on main. Preserved report in branch history and merged main; 39 engine and 14 server focused tests passed. **Next:** Branch is ready for the requested integration; the tree differs only in this handoff update. **Decided:** Kept the original report intact and merged main without rewriting history.
- **2026-11-30 11:03 MST** · codex-mcp-client · `claude/read-bench-63f0a8` `9363c1e`→`ecc34f9` (1 commit) · `h-920919` — Recovered retrieval CPU-cost benchmark, tests and profiling report; merged current main and retained its OrientDB comparison. JDK 26 reactor and five benchmark tests passed. **Next:** Run CPU-cost measurements on the intended dataset when needed. **Decided:** Retained the baseline implementation's explicit IVF refusal; exposed cpucost in the current driver and preserved both reports.
- **2026-11-28 18:53 MST** · me · `ej/20261128-183912-b222a8` `9aed6ef`→`1886891` (1 commit) · `h-77e704` — Restore indexes whose headers WAL replay recovers after the initial schema load; deterministic crash regression passes. **Next:** Engine unit suite is running; inspect /tmp/spork-engine-suite.log for final result. **Decided:** Reload schema only when index definitions were unavailable, then invalidate recovered BM25 counters.
- _Older hand-offs, a line each; `ej handoff log` has them whole:_
- **2026-11-28 18:48 MST** · me · `h-0740aa` — Fixed time-series ingestion census scanning hidden run-directory copies; added nested-module and hidden-directory regression. **Next:** Time-series suite verification in progress.
- **2026-11-28 10:01 MST** · codex-mcp-client · `h-5cd56f` — Linked all ranked triage entries to stable local numbered open-work records; checked 55 unique anchors and 19 links. **Next:** Owner enables GitHub issues and migrates the open work (item 27); checker still requires issue references.
- **2026-11-28 09:55 MST** · codex-mcp-client · `h-bb4519` — Investigated c-322ebc: prior loginwindow evidence identified macOS Quit of the AWT-registered fork; existing c341a80f9 headless fix and guard remain in place. **Next:** Separate load flakes remain in open work 56; a full suite with the headless fix was not run in this investigation.
- **2026-11-28 09:33 MST** · codex-mcp-client · `h-d0191c` — Verified card c-d29648 was already diagnosed and fixed by c341a80f9: macOS Quit reached an AWT-registered test fork. **Next:** The other load flakes in open work 56 remain under active investigation; a full suite with the headless fix was not run in this investigation.
- **2026-11-28 08:06 MST** · codex-mcp-client · `h-cb01f8` — Verified the current handoff check and documented its remaining issue-tracker limitation. **Next:** Owner enables GitHub issues (open work 27), then migrate the numbered work and triage to real issue references.
- **2026-11-28 07:53 MST** · codex-mcp-client · `h-65822c` — Consolidated the existing Current state section and shortened the handoff stamp. **Next:** Enable GitHub issues before migrating the recorded open work; DatabaseChecker post-drop retry coverage remains open.
- **2026-11-28 07:43 MST** · codex-mcp-client · `h-7a8991` — Reviewed DatabaseChecker's post-drop index rebuild retries against the SQL failure; no matching invalid TypeIndex call found. **Next:** Add a deterministic checker test that injects a retryable failure during index creation after drop, including full-text metadata and counters.
- **2026-11-18 11:09 MST** · claude-code · `h-04ed06` — The goal was to fix a failing test case involving index rebuilding under live ingestion.
- **2026-11-15 21:56 MST** · claude-code · `h-cb0e7d` — The spork maven suite passes again: `mvn -B verify -DexcludedGroups=slow,benchmark,vector -Dsurefire.rerunFailingTestsCount=2 -pl !e2e` gave BUILD SUCCESS in 1 h 09 min, 0 failures, 0 flakes. **Next:** The intermittent engine fork exit (code 0, no dump) seen once on PdqBandsTest stays under Open work 56.
- **2026-11-15 08:11 MST** · claude-code · `h-e6557c` — Finished the spork maven suite fix begun by agent 20261114-141834-412462 (fork h-0f50d8). **Next:** Open work 57: write a deterministic reproduction of a bucket index losing its header page after kill() and reopen (Issue10051Bm25CounterRepairTest), then fix recovery or explain the loss.
- **2026-11-09 09:06 MST** · local-agent-mode-eng-journal · `h-bc7d3a` — Built HANDOFF open work 34: every SHARED evidence row of identity.compare, cohesion, candidates and features now names the records behind it (recordsA / recordsB as {record, at} per member, cut at the new evidenceRecords option, default 10) and each side's fi… **Next:** 37 (the (website, urlHash) index on Record) and 35 (a from/to window on identity.compare) are the next small items in the agents' lane; 42 is now unblocked, since a candidate row explains itself. **Issues:** closed #34.
<!-- /composite:deltas -->

