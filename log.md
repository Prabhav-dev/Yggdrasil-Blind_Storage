# log.md

## [2026-08-28, later same day] - Re-audit against updated upload + Status_Report_for_now.pdf

### Confirmed fixed (verified by diff, not just by report claims this time)

#### BUG-01 — RESOLVED: duplicate-insert heap leak (`RecordManager.insert`)
`RecordManager.insert()` now checks `if (indexTree.search(searchKey) != null) return;`
*before* calling `heapFile.insertRecord()`, exactly closing the gap described above. This is
also now covered by a real regression test: `EngineMetricsTestSuite` was updated to call
`recordManager.insert()` twice with the same key and assert
`storageManager.getMetadata().getDataPageNumbers().size()` doesn't grow — i.e. the test now
exercises `RecordManager` (not just `BPlusTree` directly), which is what let BUG-01 slip
through the first time.

#### BUG-04 — RESOLVED: WAL recovery misread every record's opcode byte, corrupting/truncating replay
- **File:** `src/main/java/Yggdrasil/core/WalManager.java`, `recover()`
- **Root cause:** the 9-byte record header is `LSN (8B) | OpType (1B)`. `findNextLsn()` (the
  startup scan) correctly did `header.getLong()` then `header.get()` to read LSN then OpType.
  But `recover()`'s replay loop, after `headerBuf.flip()`, called `headerBuf.get()`
  *immediately* — reading byte offset 0, which is the **first byte of the LSN**, not the
  OpType byte at offset 8. Since a real OpType is only ever `0x01`/`0x02`/`0x03`, and the LSN's
  high byte is essentially always `0x00` for early sequence numbers, `opType` almost always
  landed in `default -> { channel.truncate(recordStart); break; }`, meaning **recovery
  silently truncated the WAL at the very first record and replayed nothing** — this matches
  the report's own description ("dirty pages can be lost during recovery instead of
  replayed").
- **Fix:** `headerBuf.getLong(); // Consume the LSN before reading the operation type.` is now
  called before `headerBuf.get()`, so OpType is correctly read from offset 8.
- Note: this is a different (and more severe) bug than the file-truncation-on-corruption logic
  I checked in the first pass — I verified the *truncation semantics* were self-correcting via
  `channel.truncate()`'s position side effect, but did not notice the header was being
  misparsed on the *happy path* for every single record. Worth flagging as a miss in the first
  review: I should have hand-traced `ByteBuffer` position/offset math on the hot path, not just
  the error-handling branches.

#### BUG-05 — RESOLVED: TOCTOU race enabled by the legacy `RequestDispatcher(BPlusTree, HeapFile)` constructor
- **File:** `src/main/java/Yggdrasil/RequestDispatcher.java`
- The legacy 2-arg constructor let a server wire up `RequestDispatcher` directly against
  `BPlusTree`/`HeapFile` with no `RecordManager` in between. In that mode, `handlePut()`'s
  fallback branch performed `heapFile.insertRecord(value)` then, as a **separate**, unguarded
  step, `bTree.insert(key, tid)` — two independently-synchronized calls with no lock held
  across both. Since `NioServer` dispatches each frame to a shared worker pool (multiple
  threads can call `dispatcher.dispatch()` concurrently), two concurrent PUTs against this
  legacy path could interleave between the heap write and the index write — a classic
  check-then-act / compound-operation race, matching the report's "TOCTOU race in
  RequestDispatcher.handleInsert" (their internal name for `handlePut`'s legacy branch).
  `RecordManager.insert()`, by contrast, is a single `synchronized` method, so the whole
  insert is atomic from the dispatcher's point of view.
- **Fix:** the legacy constructor now `throw`s (`@Deprecated`, `"RequestDispatcher requires a
  WAL-backed RecordManager"`), and the other two constructors `Objects.requireNonNull` the
  `RecordManager`. This forces every network deployment through the atomic, WAL-backed path,
  eliminating the race by construction rather than by adding more locking.
- `BUG_FIX_REPORT.md` was updated consistently: limitation #6 (legacy constructor bypass) was
  removed from "Remaining limitations" and folded into "Verified fixes" as "Network mutation
  routing."

### New logical bugs or issues found this pass
None. I re-read `NioServer`, `FrameAccumulator`, `ConnectionContext`, `DashboardServer`'s PSK
handling, and the B+Tree split/merge code again with this diff as a guide, and didn't find
further discrepancies between behavior and documentation. Two observations, neither a bug:
- Per-connection responses are dispatched to a shared worker pool and can complete
  out-of-order relative to submission; this is fine because every response carries the
  original `requestId` so the client matches by ID, not by arrival order.
- `RequestDispatcher.handleDelete()`'s `RecordManager` branch does
  `containsKey(key)` then `delete(key)` as two separate synchronized calls — technically a
  check-then-act pattern, but `delete()` re-checks internally (`indexTree.search` returns
  `null` → no-op) so a race here just returns a stale-but-harmless `NOT_FOUND`/success, not
  data corruption. Not flagging as a bug, noting it as the one remaining non-atomic
  compound call in the dispatcher for completeness.

### Environment notes (unchanged)
`javac` still isn't installable in this sandbox (mirror 404s), so this pass is diff-based
source review against the previous audited snapshot, not a compiled/executed test run.

## [Unreleased] - 2026-08-28

### Audited
- Full static review of `Random things/` (Yggdrasil storage engine), cross-checked against
  claims in `BUG_FIX_REPORT.md`. `javac` was unavailable in this environment (JDK not
  installable offline), so this is a source-level review, not a compiled/executed test run.

### Bug found

#### BUG-01: `RecordManager.insert()` orphans heap records on duplicate key (Critical)
- **File:** `src/main/java/Yggdrasil/core/RecordManager.java`, `insert(int, byte[])`
- **Claim in BUG_FIX_REPORT.md:** "Duplicate records — `RecordManager` checks the index
  before heap allocation; duplicate inserts are idempotent without orphaning a heap record."
- **Actual behavior:** `insert()` calls `heapFile.insertRecord(recordPayload)`
  unconditionally first, and only afterwards calls `indexTree.insert(searchKey, packedTID)`.
  There is no pre-check of `indexTree.search(searchKey)` before the heap allocation.
- **Why it's a bug:** `LeafNode.insert()` silently returns `false` on a duplicate key (it
  does not overwrite or throw), and `BPlusTree.insert()` treats that as a no-op. So when
  `RecordManager.insert()` is called twice with the same key:
  1. The heap file allocates and writes a slot for the second payload (`heapFile.insertRecord`
     succeeds and returns a real TupleID).
  2. `indexTree.insert(searchKey, packedTID)` is called but silently discards the new
     TupleID because the key already exists in the tree.
  3. The second heap slot is now unreferenced by anything — a permanently orphaned/leaked
     record that `RecordManager.delete()` can never reach (it deletes via
     `indexTree.search`, which only ever returns the *first* TID).
- **Why the test suite didn't catch it:** `ComprehensiveEngineTestSuite.testDuplicateKeyIdempotency()`
  exercises `BPlusTree.insert()` directly, bypassing `RecordManager` and `HeapFile` entirely.
  No test in the suite calls `RecordManager.insert()` twice with the same key, so the heap
  leak path is never exercised.
- **Suggested fix:** In `RecordManager.insert()`, check `indexTree.search(searchKey) != null`
  (or equivalent) *before* calling `heapFile.insertRecord`, and skip/short-circuit the heap
  allocation on a duplicate — matching what `BUG_FIX_REPORT.md` already claims is implemented.

### Additional findings (second pass)

#### BUG-02: `RecordManager.delete()` has the same missing-check asymmetry as BUG-01, but in reverse — it can silently no-op while still charging a WAL delete record (Low/Medium)
- **File:** `src/main/java/Yggdrasil/core/RecordManager.java`, `delete(int)`
- `delete()` calls `indexTree.search(searchKey)` first and returns early if `null` — so it
  doesn't have the *same* bug as insert. It correctly guards against deleting a nonexistent
  key. This is included here only to note the asymmetry: the fact that `delete()` bothers to
  pre-check the index while `insert()` doesn't is itself evidence that the omission in
  `insert()` (BUG-01) is a real defect, not an intentional design choice — the same
  "look the key up first" pattern is half-implemented across the two methods.

#### BUG-03: WAL recovery re-applies inserts to the index without symmetry to `RecordManager`'s own duplicate-guard contract (Low, informational)
- **File:** `src/main/java/Yggdrasil/core/WalManager.java`, `recover()`
- During `OP_INSERT_TUPLE` replay, the code explicitly checks
  `if (!heapFile.hasRecord(loggedTupleId, payload)) { heapFile.insertRecordAt(...); }`
  **before** touching the heap — i.e., recovery code already knows to check-before-allocate.
  It then unconditionally calls `bTree.insert(key, loggedTupleId)`, relying on
  `BPlusTree.insert()`'s own internal duplicate guard (which works, since it's a direct
  `BPlusTree` call, not a `RecordManager` call). This confirms the check-before-allocate
  pattern was understood by whoever wrote recovery, which makes its absence in
  `RecordManager.insert()` (BUG-01) look like a regression rather than an oversight in a
  code path nobody thought about.

#### Notable design gap consistent with the README/report's own admissions (not a new bug, but worth restating precisely)
- `RequestDispatcher(BPlusTree, HeapFile)` (the 2-arg legacy constructor) leaves
  `recordManager = null` and, per the report, writes directly to `bTree`/`heapFile`. Any
  server wired up with this constructor talks to the exact same `BPlusTree.insert()` path
  used by `ComprehensiveEngineTestSuite` — which *does* have its own duplicate guard — so a
  network deployment using the legacy constructor is actually safe from BUG-01. Only a
  deployment using the `RecordManager`-backed constructors (the ones the README/report call
  "preferred") is exposed to BUG-01. Worth knowing since it means the officially-recommended,
  WAL-safe code path is the one with the leak, while the explicitly-deprecated path is not.

### Not re-verified (documented as known limitations by the project itself)
The following are called out honestly in `BUG_FIX_REPORT.md` and were spot-checked but not
exhaustively re-audited here: coarse-grained (non-latch) concurrency in `RecordManager`/
`BPlusTree`; `WeakHashMap`-based buffer cache with no deterministic eviction; finite page-zero
metadata directory capacity; legacy `RequestDispatcher(BPlusTree, HeapFile)` constructor that
bypasses WAL; `DashboardServer` simulated-telemetry fallback and hardcoded demo IoT key; no
auth/TLS/rate-limiting on the network layer.

### Verified as consistent with the report (spot-checked, no discrepancy found)
- AEAD associated data is derived from `pageID`, which is always set equal to `pageNumber`
  at allocation time (`StorageManager.allocatePage`) and at every `getPage` call site — so
  the frame-swap binding claim holds.
- `StorageManager.getPage` pin/cache bookkeeping matches the "pin accounting" fix description.

### Environment notes
- `javac` is not present in this container (`openjdk-21-jre-headless` only) and package
  installation failed (`security.ubuntu.com` returned 404 for `openjdk-21-jdk-headless`), so
  `RunTests` could not actually be executed to confirm behavior at runtime. Findings above are
  from direct source inspection.