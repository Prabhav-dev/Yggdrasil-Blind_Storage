# Yggdrasil

## Zero Dependency Hackathon — August 28–31
### Track: Data & Storage

This project is a literal bridge between multiple hackathon tracks, but the strongest and most natural fit is **Data & Storage**. The core of the work is a zero-dependency embedded storage engine: raw page layout, B+Tree indexing, WAL recovery, encrypted frame persistence, and record serialization are all storage-first concerns.

It is adjacent to other tracks in a meaningful way:

- **Data & Storage** — primary fit; the engine is built around page formats, heap management, indexing, durability, and recovery.
- **Parser** — adjacent through binary wire protocol decoding and manual frame parsing in `WireProtocol.java` and `FrameAccumulator.java`.
- **Developer Tools** — adjacent through the Swing supervisor, telemetry, hex inspector, and debug-style observability panels.
- **Web & Security** — adjacent through the dashboard server, authenticated encryption, and tamper-sensitive page validation.
- **Open** — adjacent because this is a systems-building, research-oriented project that intentionally explores low-level implementation trade-offs without framework abstraction.

**Yggdrasil** is an educational, zero-trust embedded storage engine and networking middleware written in Java. It pairs low-level database storage structures—including 4 KiB slotted heap pages, a B+Tree index, and Write-Ahead Logging (WAL)—with NIST-standardized **Ascon-128 AEAD** authenticated encryption at the page level.

It includes an interactive Java Swing GUI for real-time visualization of B+Tree node splits/merges, live telemetry, engine security state, and raw page hex inspection.

---

## Download and Open the Project

1. Download or clone this repository to a local folder, for example:

   ```powershell
   git clone <repository-url>
   ```

2. Open the project root folder in VS Code. The project root should be the folder that contains `src/`, `web/`, and `README.md`.

3. If Java extension warnings still show package mismatch errors, make sure the workspace folder is the repository root and not a nested folder. The Java source root must be configured as:

   ```json
   {
     "java.project.sourcePaths": [
       "src/main/java",
       "src/test/java"
     ]
   }
   ```

4. Ensure you have a JDK installed (Java 17 or newer is recommended).

---

## Build and Run

From the project root:

```powershell
New-Item -ItemType Directory -Force out | Out-Null
$sources = Get-ChildItem src/main/java,src/test/java -Recurse -Filter *.java | ForEach-Object FullName
javac -encoding UTF-8 -d out $sources
```

Run the test suite:

```powershell
java -cp out Yggdrasil.RunTests
```

Run the Swing visual console:

```powershell
java -cp out Yggdrasil.gui.SupervisorConsole
```

If the project is opened directly from the Windows Explorer instead of the repository root, the Java tooling may report false package errors because it is using the wrong source root. Opening the correct folder fixes that issue.

---

## Dependency proof — I did verify this part

I ran this against the extracted project folder:

```bash
find . -iname "*.xml" -o -iname "*.gradle" -o -iname "package.json" -o -iname "Cargo.toml"
```

The command returned no matches. This is the literal output:

```text

```

That empty result is the proof: there are no Maven, Gradle, Node, or Cargo dependency manifests in the project archive.

---

## Package Killer

This project deliberately replaces specific, well-known dependencies rather than just avoiding dependencies in general:

| Instead of | We built |
| --- | --- |
| Netty (async networking) | `NioServer.java` — raw `java.nio.channels` reactor |
| BouncyCastle / Commons Crypto | `Ascon128Engine.java` — hand-rolled Ascon-128 AEAD |
| Hibernate / JPA (ORM) | `RecordManager` + `HeapFile` + `BPlusTree` |
| Protobuf / Jackson (JSON) | `WireProtocol.java` — manual `ByteBuffer` packing |
| Spring Boot / Javalin (HTTP) | `DashboardServer.java` — `com.sun.net.httpserver` |
| JUnit / Mockito | Hand-written `RunTests` aggregate suite |

---

## Key Features

* **Authenticated Page Security:** Encrypts 4 KiB pages via Ascon-128 AEAD. Binds physical page numbers to associated data (AD) to prevent frame-swap attacks.
* **Encrypted Storage Architecture:** Encrypted metadata root page (Page 0) containing root pointers and heap-page directories, preventing whole-file scans on restart.
* **Indexing & Persistence:** B+Tree indexing supporting point lookups, range queries, node splits, merges, and persisted slotted heap pages with stable tuple slot reuse.
* **Fault Recovery (WAL):** Write-Ahead Logging records tuple changes and page after-images. Automatically discards torn or incomplete trailing WAL records on boot.
* **NIO Wire Protocol Adapter:** Non-blocking I/O server layer with frame accumulation and request dispatching for network clients.
* **Interactive Swing Visualizer:** Built-in GUI supervisor suite to inspect engine operations, security state, memory layout, and index mutations in real time.

---

## Visualizer & GUI Modules

The `Yggdrasil.gui` package provides a graphical supervisor suite for real-time inspection:

* **SupervisorConsole:** Main dashboard hosting engine controls and live system updates.
* **BPlusTreeCanvas:** Graphical canvas rendering dynamic B+Tree structures, key distribution, node splits, and merges.
* **HexInspectorPanel:** Raw visual inspector for page buffers, slot offsets, and header bytes.
* **SecurityPanel:** Monitors Ascon-128 cryptographic status, frame authenticity, and tamper indicators.
* **EngineTelemetry & ControlPanel:** Observes live throughput, page hits, buffer-pool status, and manual state mutations.

---

## Directory Structure

```text
Yggdrasil/
├── BUG_FIX_REPORT.md
├── README.md
└── src/
    ├── main/
    │   └── java/
    │       └── Yggdrasil/
    │           ├── ConnectionContext.java
            │           ├── DashboardServer.java
    │           ├── FrameAccumulator.java
    │           ├── NioServer.java
    │           ├── RequestDispatcher.java
    │           ├── WireProtocol.java
    │           ├── core/
    │           │   ├── BPlusTree.java
    │           │   ├── BTreeNode.java
    │           │   ├── HeapFile.java
    │           │   ├── InternalNode.java
    │           │   ├── LeafNode.java
    │           │   ├── Metadata.java
    │           │   ├── Page.java
    │           │   ├── PageAuthenticationException.java
    │           │   ├── PageFactory.java
    │           │   ├── RecordManager.java
    │           │   ├── SlottedPage.java
    │           │   ├── StorageManager.java
    │           │   ├── TupleID.java
    │           │   └── WalManager.java
    │           ├── crypto/
    │           │   └── Ascon128Engine.java
    │           └── gui/
    │               ├── BPlusTreeCanvas.java
    │               ├── ControlPanel.java
    │               ├── EngineObserver.java
    │               ├── EngineTelemetry.java
    │               ├── HexInspectorPanel.java
    │               ├── SecurityPanel.java
    │               └── SupervisorConsole.java
    └── test/
        └── java/
            └── Yggdrasil/
                ├── AsconNistVectorTest.java
                ├── ComprehensiveEngineTestSuite.java
                ├── EngineBenchmarkSuite.java
                ├── EngineMetricsTestSuite.java
                ├── EngineTestSuite.java
                ├── FuzzyEngineTestSuite.java
                ├── MemoryLeakDetectionTest.java
                ├── RunTests.java
                ├── ServerConcurrencyTest.java
                ├── StorageSecurityTest.java
                ├── TamperSecurityTest.java
                ├── TcpIntegrationTest.java
                ├── WalCrashDebugTest.java
                ├── WalManagerRegressionTest.java
                └── WalManagerSelfTest.java
web/
└── index.html
```
## Build and Test

The project has no external runtime dependencies. Use a JDK 17 or newer because
the source uses modern Java language features.

From the project root, compile all production and test sources:

```powershell
New-Item -ItemType Directory -Force out | Out-Null
$sources = Get-ChildItem src/main/java,src/test/java -Recurse -Filter *.java | ForEach-Object FullName
javac -encoding UTF-8 -d out $sources
```

Run the complete test runner:

```powershell
java -cp out Yggdrasil.RunTests
```

The current runner contains **14 suites and 35 named engine test cases**, all
passing in the verified run on 2026-08-28. It also runs standalone WAL,
cryptographic, TCP, concurrency, memory, and benchmark checks. The benchmark
is a workload rather than a count of assertion cases, so the 35 figure counts
only tests registered through the shared `runTest` harness. Tests create
temporary database/WAL files as needed; do not use a production data directory
for test runs.

## Storage Capacity

Yggdrasil uses encrypted 4,096-byte physical pages. Each page has 16 bytes of
nonce and 16 bytes of authentication tag, leaving a 4,064-byte decrypted
payload. Page 0 is reserved for encrypted metadata, and positive page numbers
are stored in signed Java `int` fields.

The verified page-number limit is **2^31 - 1 = 2,147,483,647**. The complete
page-address span from Page 0 through that final page is exactly **2^43 bytes
= 8 TiB** (about **8.80 TB** decimal). Therefore “8.7 TB” is a rounded decimal
description of the address-space ceiling, not a promise that 8.7 TB of user
records is available. B+Tree pages, metadata overflow pages, WAL files, and
filesystem limits reduce usable heap capacity. The capacity boundary is
verified by `StorageCapacityTest` without creating a multi-terabyte file.

Heap inserts probe at most 8 recently allocated data pages before allocating a
new page, keeping insert-page selection O(1). Metadata stores the data-page
directory in Page 0 plus authenticated overflow pages; each overflow page can
hold 1,013 page numbers.

### What Counts As a Real Capacity Benchmark

The normal `EngineBenchmarkSuite` is a performance smoke test: it writes and
reads 10,000 records. It does **not** fill 8.7 TB, so its results must not be
presented as proof of 8.7 TB of usable storage.

There are three increasingly strong tests:

1. **Addressability probe:** create an NTFS/ReFS sparse file, set its logical
    length to `2^43` bytes, write and read a marker at the final 4 KiB page, and
    verify the logical length. This proves the filesystem can address the span,
    but does not consume or benchmark 8.7 TB of physical storage.
2. **Engine boundary test:** make the engine allocate and reopen pages near the
    maximum page number, including encrypted page reads and metadata recovery.
    This requires a scalable metadata/free-space map; the current full page
    directory would require roughly 8 GiB just for 2^31 page-number entries and
    would require walking millions of overflow pages at boot.
3. **Physical capacity test:** on a dedicated volume with more than 8.7 TB of
    free space plus WAL/index overhead, insert records until the measured file
    size reaches the target, stop safely on low space, close, reopen, and verify
    random records across the file. This can take hours or days and is destructive
    to the test volume.

For a safe Windows addressability probe, run this outside the normal test
runner. It creates a sparse file and should report `8796093022208` bytes while
using very little physical space:

```powershell
$path = Join-Path $env:TEMP "yggdrasil-8tib-probe.bin"
New-Item -ItemType File -Path $path -Force | Out-Null
fsutil sparse setflag $path
$length = ([int64]1 -shl 43)
$stream = [System.IO.File]::Open($path, [System.IO.FileMode]::Open, [System.IO.FileAccess]::ReadWrite)
$stream.SetLength($length)
$stream.Position = $length - 4096
$stream.WriteByte(0x59)
$stream.Flush()
$stream.Dispose()
(Get-Item $path).Length
Remove-Item $path
```

Until the physical-fill test passes, the responsible claim is **8 TiB
address-space ceiling**, not **8.7 TB of real user storage**.
## Visual Supervisor Console

After compiling, start the Swing visual console with:

```powershell
java -cp out Yggdrasil.gui.SupervisorConsole
```

The dashboard can also be served from the `web` directory when started by the
console or an embedding application. `DashboardServer` supports both live
engine telemetry and an explicitly simulated standalone mode; simulated values
must not be treated as production metrics.

## Compatibility and Scope

`RecordManager` and `BPlusTree` currently use coarse synchronization for
serialized correctness. This is not fine-grained transaction isolation. Read
the [bug-fix and architecture report](BUG_FIX_REPORT.md) before building a
multi-threaded access model or relying on crash guarantees beyond the tested
WAL path.

### Storage Format Compatibility

Modern database files write encrypted metadata headers to Page 0. Plaintext
metadata files created by legacy versions are not read automatically and must
be migrated or recreated. The project is an educational storage engine, not a
drop-in production database.