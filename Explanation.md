# Explanation of Project Yggdrasil

## Zero Dependency Hackathon — August 28–31
### Track: Data & Storage

This project is a literal intermediate between several hackathon tracks, but the most prominent and natural mapping is **Data & Storage**. The project is fundamentally about physical persistence, structured file layouts, page-level encryption, B+Tree indexing, crash recovery, and durable record storage.

It still touches adjacent tracks directly:

- **Data & Storage** — primary identity; the whole system is a custom storage engine.
- **Parser** — the project includes custom binary protocol parsing for transport and request framing.
- **Developer Tools** — the GUI dashboard and telemetry panels are built for live inspection, debugging, and observability.
- **Web & Security** — the HTTP dashboard and authenticated page validation connect it to security and browser-facing tooling.
- **Open** — this is an exploratory low-level systems project built to teach and prototype core database engineering from scratch.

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

## 1. Introduction

This project was built not to compete with major commercial databases, but to bridge the gap between database theory and actual implementation. It served as a practical learning tool to experience firsthand how challenging it is to build a production-grade system core from scratch. We deliberately engineered it with zero external dependencies and zero-knowledge storage at rest while implementing NIST-standard lightweight AEAD cryptography (ASCON-128). Even though a standard cipher could have sufficed the requirement, we specifically chose an AEAD scheme to guarantee tamper-proof integrity alongside privacy. Though it was designed with minimal overhead, the engine can easily evolve for IoT devices and can already run on single-board processors like the Raspberry Pi.

## 2. Project Scope & Goal

### Core Philosophy & Motivation

Most modern developers treat a database as a black box—a magical piece of infrastructure where you drop in queries, and it somehow handles indexing, memory layouts, disk persistence, and hardware security under the hood[cite: 10]. The primary objective of **Project Yggdrasil** was to completely dismantle this black box[cite: 10].

By stripping away the heavy abstractions of ORMs, and bloated third-party frameworks common in enterprise stacks, the project explores what it truly takes to engineer a production-grade storage engine core from scratch[cite: 10]. It serves as a zero-dependency journey into physical byte manipulation, hardware alignment, and low-level durability[cite: 10].

### Key Architectural Pillars

#### 1. Zero-Dependency Systems Engineering
* **The Principle:** Completely eliminate external libraries, enterprise database frameworks, and third-party utility suites[cite: 10].
* **The Impact:** Everything from binary wire serialization to buffer management to cryptographic operations—is authored directly without relying on anything just standard java frameworks[cite: 10]. This ensures a small, absolute execution transparency, zero intermediate supply-chain vulnerabilities, and complete control at the byte level[cite: 10].

#### 2. Zero-Knowledge at Rest via ASCON-128 AEAD
* **The Principle:** Enforce cryptographic blind storage directly at the page frame boundary using NIST-standard lightweight authenticated encryption (ASCON-128)[cite: 10].
* **The Impact:** Raw database files on disk (`storage.db`) are completely blind to DB administrators, host operating systems, and malicious actors[cite: 10].
* **The Query Trade-off:** To avoid the massive performance penalties of querying encrypted ciphertext (Homomorphic Encryption), the engine uses **On-the-Fly Transient Decryption**[cite: 10]. Data remains fully encrypted on disk and is decrypted inside volatile system RAM only during active query evaluation, preserving $O(\log N)$ i.e B+Tree search efficiency[cite: 10].

#### 3. Sector-Aligned Fixed Page Geometry (4KB Frames)
* **The Principle:** Enforce a strict 4096-byte physical page layout modeled directly after modern OS page sizes which are the same and physical disk sector geometries[cite: 10].
* **The Impact:** Fixed-size framing minimizes page-fault penalties, aligns perfectly with operating system virtual memory management, and optimizes hardware cache hits during B+Tree node traversals[cite: 10].

#### 4. Slotted-Page Layouts & Dynamic Data Slotting
* **The Principle:** Implement slotted-page architectures to manage variable-length record tuples within fixed 4 KB frames[cite: 10].
* **The Impact:** Indirection offset vectors at the head of each page grow downward while record payloads grow upward from the bottom, preventing internal fragmentation, allowing clean record deletion/compaction, and maintaining strict pointer stability (`TupleID`)[cite: 10].

#### 5. ACID Durability & Write-Ahead Logging (`WalManager`)
* **The Principle:** Construct a dedicated Write-Ahead Logging (WAL) subsystem using non-blocking NIO channels and explicit flush (`fsync`) policies[cite: 10].
* **The Impact:** Ensures absolute crash resilience[cite: 10]. Every data modification is sequentially appended to `engine.wal` before touching the physical database file, allowing deterministic log replay and recovery after sudden power disruptions or kernel failures[cite: 10].

#### 6. Database Concurrency & Isolated Lock Mechanics
* **The Principle:** Manage concurrent access across B+Tree nodes, page buffers, and log channels without relying on heavy framework wrappers[cite: 10].
* **The Impact:** Deconstructs how real-world engines handle multi-threaded reads and writes using page-level latching, pin counts, dirty flag tracking, and atomic sequence allocations to prevent dirty reads, race conditions, and corrupted page writes[cite: 10].

## 3. Basics: How Memory and Hardware Storage Actually Work

Before understanding why databases are structured the way they are, we have to look at how different hardware media physically read and write data[cite: 10].

RAM is fast and byte-addressable[cite: 10]. You can think of RAM as a massive grid or space of rows and columns[cite: 10]. The CPU can ask for any byte number and will fetch it almost instantly—in constant time, or $O(1)$[cite: 10]. Under the guidance of the OS, processes are allocated specific regions of this grid to work in[cite: 10]. RAM is built for speed, but it is volatile i.e Once machines turn off; Data into the ram disappears with it[cite: 10].

### 1. Hard Disk Drives (HDDs)
HDDs store data magnetically on spinning platters or a disk[cite: 10]. To read a byte, a physical mechanical arm must swing across the disk (Seek Time) and wait for the right sector to spin under it (Rotational Latency)[cite: 10]. This mechanical movement takes milliseconds—an eternity to a modern CPU[cite: 10]. If a database attempted millions of random single-byte reads on an HDD, your system performance would grind to a halt[cite: 10].

### 2. Solid State Drives (SSDs)
SSDs use flash memory with no moving parts, making them vastly faster than HDDs[cite: 10]. However, they cannot modify a single random byte on disk efficiently[cite: 10]. Flash memory is physically grouped into **Pages** (4 KB) and **Blocks** (containing many pages)[cite: 10].
* To read data, an SSD must read an entire 4 KB page chunk at once[cite: 10].
* To update even a single byte, the SSD must read the full 4 KB page into RAM, modify it, write it to a new location, and mark the old page for deletion later (a bottleneck called *Write Amplification*)[cite: 10].

### The Database Problem
Because both HDDs and SSDs operate in chunks, **databases cannot treat disks like RAM**[cite: 10]. Reading or writing individual bytes sequentially across a file is a recipe for terrible performance[cite: 10].

To run fast on real hardware, a database engine must structure its data on disk to match the physical device: in **fixed, aligned 4 KB blocks**[cite: 10].

### Magic Numbers: The Database’s Gatekeeper
*(Note: Disk sees file in a continuous byte stream)*[cite: 10]

When a database engine opens a binary file from a disk directory packed with hundreds of files, it faces an immediate challenge: **How does it know this raw byte stream actually belongs to its own system?**[cite: 10]

If your engine attempts to read a random file, a corrupted payload, or an invalid node as if it were a legitimate data page, the system will crash, throw execution errors, or silently corrupt the index[cite: 10].

To solve this, traditional storage engines use a **Magic Number**—a hardcoded sequence of signature bytes placed at the absolute start of every database file (Offset 0)[cite: 10]. But in **Yggdrasil**, placing an unencrypted signature at Byte 0 of a disk file would ruin our **Zero-Knowledge at Rest** guarantee[cite: 10]. Instead, our magic number sits at the **absolute start of the inner decrypted payload** (`OFFSET_MAGIC = 0` inside the 4064-byte decrypted block, located physically at outer frame offset 16 on disk once decrypted)[cite: 10].

It acts as a strict gatekeeper across three fronts:
* **Identity Verification:** When the engine opens the control page (Page 0), it decrypts the frame using ASCON-128 and reads the first 4 bytes of the plain buffer[cite: 10]. If format doesn’t match then execution halts immediately with an "Invalid storage format" exception[cite: 10].
* **Corrupt File Protection:** If an encrypted block is tampered with, an alien file format is loaded, or a wrong decryption key is provided, the signature check fails instantly, protecting internal indexes from processing garbage binary data[cite: 10].
* **Format & Version Guard:** Magic numbers allow the engine to distinguish valid system control metadata from unformatted pages, tracking storage engine compatibility safely behind the AEAD encryption shield[cite: 10].

| Hexadecimal Byte | Binary Value | ASCII Character |
| :--- | :--- | :--- |
| `0x41` | `01000001` | **A** |
| `0x53` | `01010011` | **S** |
| `0x4C` | `01000011` | **C** |
| `0x4F` | `01001111` | **O** |

### Physical Page Boundary Layout

Because every 4 KB page frame opens with this gatekeeper signature, the physical layout at the very start of a page looks like this[cite: 10]:

**Outer 4KB Encrypted Disk Frame (`Page.java`):**[cite: 10]

| Byte 0 - 15 | Byte 16 - 4079 | Byte 4080 - 4095 |
| :--- | :--- | :--- |
| Public Nonce (16B) | ASCON-128 Encrypted Ciphertext Payload | AEAD Auth Tag |

$$\downarrow$$  
**ASCON-128 Decryption Pass**[cite: 10]  
$$\downarrow$$

**Inner 4064-Byte Decrypted Payload (`Metadata.java`):**[cite: 10]

| Payload Offset 0 - 3 | Payload Offset 4 - 7 | Payload Offset 8 - 11 | Payload Offset 12 |
| :--- | :--- | :--- | :--- |
| `MAGIC_NUMBER` | Available Page Pointer | Root Page ID | Data Page Directory |

### Page Identity & Physical Memory Alignment

Every 4KB page frame in Yggdrasil uses two distinct identification metrics: **Page ID** and **Page Number**[cite: 10].

To a physical storage or a database file on disk (`storage.db`) is simply one continuous, unbroken stream of raw binary bytes[cite: 10]. If your database occupies 12 KB of storage, the physical drive does not see three distinct boxes—it sees an unsegmented byte sequence running from Byte 0 to Byte 12287[cite: 10].

To establish order over this continuous byte stream, we segment or split disk space into fixed 4096-byte physical page frames[cite: 10]:

**PHYSICAL DISK BYTE STREAM (`storage.db`)**[cite: 10]

| Bytes 0 – 4095 | Bytes 4096 – 8191 | Bytes 8192 – 12287 |
| :--- | :--- | :--- |
| **Page Number 0** (Physical Offset: 0B) | **Page Number 1** (Physical Offset: 4096B) | **Page Number 2** (Physical Offset: 8192B) |

### The Dual Identity System: Page ID vs. Page Number

* **Page Number (Physical Offset):** The physical slot where a page frame currently resides on disk[cite: 10]. Because pages are fixed at 4KB, finding the exact byte offset of any page is calculated directly via:  
  $$\text{Physical Location} = \text{Page Number} \times 4096$$[cite: 10]
* **Page ID (Logical Identifier):** The immutable, unique identifier assigned to a logical node when it is created, regardless of where it is physically moved, split, or stored in the B+Tree hierarchy[cite: 10].

### Why Do We Need Both? (Preventing Cascading Updates & Page-Swapping Attacks)

#### 1. Preventing Cascading Updates During Splits and Deletions
When a B+Tree leaf node becomes full, it splits[cite: 10]. When records are deleted, pages are compacted, leaving physical gaps (tombstones)[cite: 10].

If internal B+Tree parent pointers stored raw physical file offsets instead of logical Page IDs, moving a node from physical **Page Number 500** to **Page Number 2** would force the engine to update every parent node, child pointer, and index reference across the entire tree[cite: 10].

By referencing nodes exclusively via their logical **Page ID**, physical data pages can be copied, defragmented, or moved across physical offsets on disk without causing cascading updates throughout the higher levels of the B+Tree[cite: 10].

#### 2. Defeating Page-Swapping Attacks via Cryptographic Binding
In an untrusted or zero-knowledge storage environment, a malicious host DB admin could attempt a **Page-Swapping Attack**—taking physical Page Number 5 (containing encrypted high-value records) and copying it over physical Page Number 12[cite: 10].

Because the Page ID is cryptographically tied to the authentication tag, if an attacker moves an encrypted 4 KB block to a different logical location, ASCON-128 authentication fails immediately during page fetch, rendering page-swapping attacks completely impossible[cite: 10].

### The Base Class & Metadata Control Architecture

To keep the codebase clean and avoid redundancy, `Page.java` acts as a top-level abstract class[cite: 10]. It encapsulates shared buffer mechanics—such as buffer pool latches (`pin()`, `unpin()`), WAL sequence tracking (`lsn`), and dirty state management (`isDirty`)—allowing sub-classes to inherit core systems plumbing effortlessly[cite: 10].

## 4. The Complete Engine Startup Sequence

The easiest way to understand the project is to follow what happens when the engine starts[cite: 10]. The files are separated by responsibility, but they form one continuous path from a Java method call to an authenticated disk page[cite: 10].

### Step 1: `SupervisorConsole.java` Starts the System

`SupervisorConsole.java` is the main coordinator for the graphical application[cite: 10]. Its boot process creates the storage manager, opens the write-ahead log, constructs the B+Tree and record manager, replays any recoverable WAL records, connects the observer panels, and starts the network server[cite: 10].

The GUI is therefore not the storage engine itself[cite: 10]. It is a supervisor placed around the engine so that page fetches, flushes, tree changes, authentication failures, and throughput can be observed while the system is running[cite: 10].

### Step 2: `StorageManager.java` Opens the Database File

`StorageManager.java` owns the `storage.db` file and the in-memory page cache[cite: 10]. It allocates new physical pages, loads existing pages, tracks which pages are pinned, and flushes dirty pages back to disk[cite: 10].

The manager uses an access-ordered cache so recently used pages remain available in memory[cite: 10]. A page cannot be safely evicted while another operation has pinned it[cite: 10]. Once the final user releases the page, the manager can flush it if dirty and remove it from the cache when space is needed[cite: 10].

### Step 3: `Metadata.java` Reconstructs the Database Map

Page 0 is reserved for encrypted metadata[cite: 10]. `Metadata.java` stores the next available page number, the root page identifier of the B+Tree, the count of data pages, and the directory of heap data pages[cite: 10].

The directory begins inside Page 0 and continues through authenticated overflow pages when it becomes too large[cite: 10]. This allows the engine to find its data pages again after a restart without scanning the entire database file byte by byte[cite: 10]. The trade-off is that startup currently reconstructs the directory chain in full, so this is a clear educational implementation rather than a scalable free-space map[cite: 10].

### Step 4: `PageFactory.java` Identifies Each Page

`PageFactory.java` receives a physical encrypted frame from the storage manager[cite: 10]. It decrypts and authenticates the frame, checks the page type stored in the plaintext header, and creates the correct Java representation[cite: 10].

That representation may be a `SlottedPage`, a `LeafNode`, or an `InternalNode`[cite: 10]. If the authentication tag does not verify, `PageAuthenticationException.java` provides the explicit failure path instead of allowing corrupted bytes to become an apparently valid page[cite: 10].

## 5. How a Record Is Stored

The record path is deliberately divided into a logical record layer, a physical heap layer, and an index layer[cite: 10]. Each file below owns one step of that process[cite: 10].

### Step 1: `RecordManager.java` Provides the Public CRUD Layer

`RecordManager.java` is the high-level entry point for inserting, finding, scanning, and deleting records[cite: 10]. It coordinates the B+Tree, the heap file, and the WAL so callers do not need to manually perform each low-level operation[cite: 10].

For an insert, the record manager first obtains a physical location from the heap file[cite: 10]. It records the operation in the WAL and flushes that log record before allowing the index and heap changes to become durable[cite: 10]. It then places the key and the resulting tuple location into the B+Tree[cite: 10].

For a lookup, it asks the B+Tree for the tuple location and then uses that location to read the record from the heap[cite: 10]. For a delete, it removes the logical index entry and marks the physical record as deleted through the coordinated storage path[cite: 10].

### Step 2: `HeapFile.java` Chooses a Data Page

`HeapFile.java` manages the collection of pages that contain user records[cite: 10]. When a record is inserted, it probes up to eight recently allocated data pages looking for enough free space[cite: 10]. If none of those pages can hold the record, it requests a new page from `StorageManager.java` and adds that page to the metadata directory[cite: 10].

This bounded probe keeps normal insert-page selection at $O(1)$ instead of scanning every data page[cite: 10]. It also means that space freed in an old page may not be reused immediately if that page is outside the recent eight-page window[cite: 10].

### Step 3: `SlottedPage.java` Places the Record

`SlottedPage.java` implements the variable-length record layout inside one fixed-size page[cite: 10]. The slot directory grows down from the page header while record bytes are written upward from the bottom of the page[cite: 10].

Each slot records the location and length of its payload[cite: 10]. A record can therefore move during compaction without changing the logical slot reference held by the caller[cite: 10]. Deletion creates a tombstone, and later inserts can reuse tombstoned slots or compact the page when fragmented space needs to be recovered[cite: 10].

### Step 4: `TupleID.java` Creates a Stable Location

`TupleID.java` packs a 32-bit page number and a 32-bit slot index into one `long` value[cite: 10]. The B+Tree stores this packed value instead of storing the entire record inline[cite: 10].

This gives the index a small, fixed-width value while the heap remains free to store records of different lengths[cite: 10]. The tuple identifier is a logical address to a slot, not a raw byte pointer into the file[cite: 10].

## 6. How the B+Tree Finds Data

### `BTreeNode.java`: Common Node State

`BTreeNode.java` contains the shared state and serialization rules for both types of B+Tree nodes[cite: 10]. It stores the page type, key count, parent identifier, and common header fields[cite: 10].

### `LeafNode.java`: Keys and Tuple Locations

`LeafNode.java` stores sorted integer keys alongside their packed `TupleID` values[cite: 10]. Leaf nodes also contain a link to the next leaf node[cite: 10]. This linked sequence makes ordered range scans possible without repeatedly returning to the root of the tree[cite: 10].

When a new key belongs in a leaf, the node inserts it in sorted order and marks its page dirty[cite: 10]. If the node no longer fits, the B+Tree divides it into two leaves and promotes a separator key toward the parent[cite: 10].

### `InternalNode.java`: Routing Through the Tree

`InternalNode.java` does not hold the user records themselves[cite: 10]. It stores separator keys and child page numbers that tell the search which branch to follow[cite: 10]. Its `findChildPageNumber()` method uses binary routing over the sorted separators[cite: 10].

When a child splits, `insert()` adds a new separator and child reference to the internal node[cite: 10]. If the internal node also becomes full, the split propagates upward until it reaches a node with room or causes a new root to be created[cite: 10].

### `BPlusTree.java`: The Index Coordinator

`BPlusTree.java` is the layer that turns these node structures into database operations[cite: 10]. It performs point lookups, ordered range queries, insertion, deletion, leaf splits, internal splits, borrowing from siblings, merging underfull nodes, and root reset behavior[cite: 10].

The search begins at the root page recorded in `Metadata.java`[cite: 10]. Internal nodes route the key downward until a leaf is reached. The leaf returns the packed tuple identifier, and `RecordManager.java` follows that identifier into the heap[cite: 10].

Deletion is more involved than insertion because removing a key can leave a node below its minimum occupancy[cite: 10]. The tree first attempts to borrow entries from a sibling; if that is not possible, it merges nodes and updates the parent separators[cite: 10]. When the final entries disappear, the root can be reset to represent an empty tree[cite: 10].

## 7. The Security Boundary

### `Ascon128Engine.java`: Authenticated Encryption

`Ascon128Engine.java` contains the project’s direct implementation of the Ascon-128 AEAD construction[cite: 10]. It uses 16-byte keys, 16-byte nonces, and 16-byte authentication tags[cite: 10]. Encryption produces ciphertext plus a tag, while failed authentication returns no trusted plaintext[cite: 10].

### `Page.java`: Encrypting the Frame

`Page.java` turns a plaintext page object into the physical 4096-byte frame described earlier[cite: 10]. It keeps the nonce, encrypted payload, and tag in their fixed positions and tracks the page’s logical identity, physical number, pin count, LSN, and dirty state[cite: 10].

The page number is supplied as authenticated associated data[cite: 10]. If an attacker copies a valid encrypted frame into a different physical page position, the associated-data check no longer matches and the page is rejected[cite: 10]. In the current allocation path, logical page IDs and physical page numbers are closely coupled, so the stronger claim that they can be independently moved is an architectural direction rather than a broadly exercised feature[cite: 10].

This protection applies to storage at rest[cite: 10]. During active work, decrypted pages and encryption keys necessarily exist in the engine process memory[cite: 10]. The network layer also remains a separate concern: page encryption does not provide client authentication, authorization, TLS, or replay protection for TCP requests[cite: 10].

## 8. Write-Ahead Logging and Recovery

### `WalManager.java`: The Durable History

`WalManager.java` appends insert, delete, and page-update records to `engine.wal`[cite: 10]. Each record receives a monotonically increasing log sequence number (LSN)[cite: 10]. The log is written before the corresponding dirty database pages are flushed, which gives recovery a durable history to follow after an interrupted write[cite: 10].

On startup, the WAL manager reads the log sequentially and discards an incomplete trailing record rather than treating a torn write as valid[cite: 10]. It replays the complete records with WAL recording temporarily suspended so that recovery does not recursively append new recovery records[cite: 10].

The implemented WAL path is redo-oriented and tested for the supported crash scenarios[cite: 10]. It is not a complete transaction manager: there are no transaction commit records, undo records, rollback processing, or general multi-operation isolation guarantees[cite: 10]. The safest description is crash-recovery support for the coordinated record-manager operations, not an unconditional claim of full ACID transactions[cite: 10].

## 9. The Network Request Path

### `NioServer.java`: The Selector-Based Server

`NioServer.java` provides the non-blocking TCP layer[cite: 10]. A selector watches listening and client channels, accepts connections, handles readable and writable events, and submits storage work to a bounded worker queue[cite: 10]. Connection and queue limits allow the server to return a busy response instead of accepting unlimited work into memory[cite: 10].

### `ConnectionContext.java`: Per-Client State

`ConnectionContext.java` groups the socket channel, its selection key, and the client’s frame accumulator[cite: 10]. It also controls when `OP_WRITE` is enabled so queued responses are sent without blocking the selector thread[cite: 10].

### `FrameAccumulator.java`: Reassembling TCP Bytes

TCP does not preserve application message boundaries[cite: 10]. `FrameAccumulator.java` therefore keeps an expandable read buffer, preserves incomplete frames, parses multiple complete frames when they arrive together, and queues outbound buffers for the connection[cite: 10].

### `WireProtocol.java`: The Binary Contract

`WireProtocol.java` defines the binary request and response format[cite: 10]. Its fixed header carries frame length and operation information, while status codes describe successful results, invalid requests, server saturation, and authentication failures[cite: 10]. The accepted request operations are `PUT`, `GET`, `DELETE`, and `AUDIT_CHECK`[cite: 10].

### `RequestDispatcher.java`: Translating Frames to CRUD

`RequestDispatcher.java` validates a decoded frame and maps it to the corresponding `RecordManager.java` operation[cite: 10]. It converts the result or exception into a protocol response, including a distinct status for page-authentication tampering[cite: 10]. The WAL-backed record-manager constructor is the supported path; the older direct B+Tree/heap constructor deliberately fails rather than allowing writes that bypass WAL coordination[cite: 10].

## 10. The Dashboard and Swing Supervisor

### `DashboardServer.java` and `web/index.html`

`DashboardServer.java` is a small HTTP server that serves the dashboard and exposes monitoring endpoints such as `/api/stats`, `/api/nodes`, and `/api/events`[cite: 10]. It can inspect a live engine or run in an explicitly simulated standalone mode[cite: 10]. Simulated values are useful for demonstrating the interface, but they are not measurements of a production database[cite: 10].

The dashboard also contains an IoT registration sketch that issues a logical page identifier and a session subkey[cite: 10]. Those sessions are held in memory and the endpoint is not a complete identity or device-security system[cite: 10].

`web/index.html` is the browser-side dashboard surface[cite: 10]. It presents the telemetry, tree information, event stream, and security state returned by the dashboard server[cite: 10]. It is an inspection and demonstration interface, separate from the binary TCP storage protocol[cite: 10].

### `EngineObserver.java` and `EngineTelemetry.java`

`EngineObserver.java` defines the callback contract for page flushes, page fetches, and authentication failures[cite: 10]. `EngineTelemetry.java` maintains thread-safe counters and an observer registry for cache activity, disk I/O, flushes, and security events[cite: 10].

### `ControlPanel.java`: Manual Engine Operations

`ControlPanel.java` provides the operator controls for manual `PUT`, `GET`, and `DELETE` actions[cite: 10]. It also displays counters and can launch a synthetic workload so the rest of the supervisor can be watched under activity[cite: 10].

### `BPlusTreeCanvas.java`: Visualizing the Index

`BPlusTreeCanvas.java` loads snapshots of the live tree in the background and renders internal nodes, leaf nodes, parent links, leaf links, keys, and page selections[cite: 10]. It includes zoom and pan behavior so the index can be inspected as it grows and splits[cite: 10].

### `HexInspectorPanel.java`: Looking at Page Bytes

`HexInspectorPanel.java` displays page contents as hexadecimal and ASCII views[cite: 10]. Page 0 is shown through a reconstructed metadata view, while ordinary pages combine their display header with decrypted page content[cite: 10]. This panel is intended to make the relationship between the logical structures and their byte layout visible[cite: 10].

### `SecurityPanel.java`: Observing Authentication

`SecurityPanel.java` displays security telemetry, authentication failures, and a controlled tampering simulation[cite: 10]. The simulation flips and restores a disk byte so the operator can see the authentication failure path without permanently damaging the database file[cite: 10].

## 11. What the Test Files Verify

The test package is arranged as a set of focused experiments rather than one opaque test class[cite: 10]. Each file exercises a different layer of the engine[cite: 10].

* `AsconNistVectorTest.java` checks the Ascon implementation against a known-answer vector, including the empty-message case[cite: 10].
* `ComprehensiveEngineTestSuite.java` covers slotted pages, persistence, WAL replay, B+Tree splits and merges, range queries, duplicate handling, and root reset behavior[cite: 10].
* `EngineTestSuite.java` runs the baseline engine CRUD and persistence checks[cite: 10].
* `EngineMetricsTestSuite.java` checks telemetry counters, cache reloads, large records, metadata restart behavior, range boundaries, and atomic counters[cite: 10].
* `FuzzyEngineTestSuite.java` applies deterministic churn, variable payloads, crash replay, and serialized concurrent record-manager access[cite: 10].
* `StorageSecurityTest.java` checks metadata validation, page identity binding, and security-related failure behavior[cite: 10].
* `TamperSecurityTest.java` flips encrypted bytes and verifies that authentication rejects the modified page[cite: 10].
* `TcpIntegrationTest.java` exercises the complete TCP path through `PUT`, `GET`, `AUDIT_CHECK`, and `DELETE`[cite: 10].
* `ServerConcurrencyTest.java` checks connection limits and the worker-saturation setup[cite: 10].
* `WalManagerSelfTest.java` checks WAL formatting, record reading, and LSN progression[cite: 10].
* `WalCrashDebugTest.java` and `WalManagerRegressionTest.java` focus on replay behavior, fragmented reads, and torn-tail truncation[cite: 10].
* `MemoryLeakDetectionTest.java` provides a heap-growth smoke check, but it should not be read as a formal proof that no memory leaks exist[cite: 10].
* `EngineBenchmarkSuite.java` performs a warmup followed by a 10,000-record read/write workload[cite: 10]. It is a performance smoke test, not proof of the maximum storage capacity[cite: 10].
* `StorageCapacityTest.java` verifies the arithmetic behind the signed page-number address span[cite: 10]. It does not allocate or fill an 8.7 TB database[cite: 10].
* `RunTests.java` acts as the aggregate entry point for the test suites[cite: 10].

## 12. The Whole Request, From Start to Finish

Putting the files together, a normal write follows this sequence[cite: 10]:

1. A caller uses the GUI, the TCP server, or the embedded `RecordManager` API[cite: 10].
2. `WireProtocol.java` and `FrameAccumulator.java` decode a network request when the caller is remote[cite: 10].
3. `RequestDispatcher.java` translates the request into a record operation[cite: 10].
4. `RecordManager.java` coordinates the heap, index, and WAL[cite: 10].
5. `WalManager.java` appends and flushes the recovery record[cite: 10].
6. `HeapFile.java` chooses a `SlottedPage.java`, which stores the payload and returns a `TupleID.java`[cite: 10].
7. `BPlusTree.java` places the key and tuple identifier into `LeafNode.java` or propagates a split through `InternalNode.java`[cite: 10].
8. `StorageManager.java` tracks dirty pages and eventually asks `Page.java` to serialize them[cite: 10].
9. `Ascon128Engine.java` encrypts and authenticates the 4 KB frame before it is written to `storage.db`[cite: 10].
10. `EngineTelemetry.java` and the observer panels report what happened to the operator[cite: 10].

On restart, the order reverses into recovery[cite: 10]. `StorageManager.java` opens the file, `Metadata.java` reconstructs the page directory and root pointer, `PageFactory.java` authenticates pages as they are loaded, and `WalManager.java` replays complete log records before normal operations continue[cite: 10]. This is the central lesson of Yggdrasil: a database is not one algorithm, but a chain of carefully coordinated representations moving between application data, memory, pages, disk, and recovery history[cite: 10].