# Open work details

This is the detailed record referenced by [HANDOFF.md](../../HANDOFF.md#open-work). Update both the index and this record as work changes. GitHub issues are disabled; migrate these records when enabled.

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
<a id="work-58-directory-read"></a>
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
