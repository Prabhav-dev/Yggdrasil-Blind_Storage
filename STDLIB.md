**# Zero Dependency Architecture Report (STDLIB.md)**

**Project:** Yggdrasil Storage Engine & Server
**Language:** Java (JDK 17 or newer)
**Objective:** A high-performance, WAL-backed B+Tree database and NIO server built entirely without third-party dependencies.

### 1. Networking & Asynchronous I/O

* **Normally Used:** Netty, Tomcat, or Spring Boot.
* **Zero-Dependency Replacement:** Pure `java.nio.channels` API.
* **Implementation:** `NioServer.java` and `DashboardServer.java` utilize standard `Selector`, `ServerSocketChannel`, and `ByteBuffer` mechanisms to handle non-blocking concurrent client connections multiplexed onto a shared worker pool. `ConnectionContext.java` manages connection state natively without external session managers.



### 2. Storage Engine & File Management

* **Normally Used:** RocksDB, MapDB, or Apache Commons IO.
* **Zero-Dependency Replacement:** `java.nio.channels.FileChannel` and `java.io.RandomAccessFile`.
* **Implementation:** The entire database tier—including `HeapFile.java`, `BPlusTree.java`, and `WalManager.java`—is built from scratch. Page serialization and memory management operate on pure `ByteBuffer` manipulation within `SlottedPage.java` and `StorageManager.java`, enabling a custom 4KB slotted-page architecture without external caching libraries. `RecordManager.java` natively handles CRUD lifecycle operations.



### 3. Cryptography & Authentication

* **Normally Used:** BouncyCastle or Apache Commons Crypto.
* **Zero-Dependency Replacement:** Standard Java primitives combined with a custom algebraic implementation.
* **Implementation:** Lightweight authenticated encryption was implemented entirely from scratch in `Ascon128Engine.java` without relying on external cryptography modules. Page-level integrity and verification are natively handled by `PageAuthenticationException.java` and internal hashing mechanics.



### 4. Wire Protocol & Serialization

* **Normally Used:** Protocol Buffers, Jackson (JSON), or Gson.
* **Zero-Dependency Replacement:** Native byte-packing.
* **Implementation:** `WireProtocol.java` defines a strictly binary, byte-level application protocol utilizing `java.nio.ByteBuffer` to pack and unpack opcodes, TupleIDs, and payloads without any JSON or XML parsing overhead.



### 5. Testing Framework

* **Normally Used:** JUnit, Mockito, or TestNG.
* **Zero-Dependency Replacement:** Custom reflection and assertion runner.
* **Implementation:** A completely standalone testing suite was engineered, utilizing `RunTests.java` as the execution entry point. Custom regression, concurrency, and fuzzing suites (`ComprehensiveEngineTestSuite.java`, `ServerConcurrencyTest.java`, `FuzzyEngineTestSuite.java`) invoke assertions strictly through core Java language features.



### 6. User Interface & Observability

* **Normally Used:** JavaFX or external web telemetry suites.
* **Zero-Dependency Replacement:** `javax.swing` and `java.awt`.
* **Implementation:** `SupervisorConsole.java`, `HexInspectorPanel.java`, and `BPlusTreeCanvas.java` are built entirely on native AWT/Swing components for real-time visualization of the storage engine's memory map and telemetry data.



Would you like me to generate a matching `README.md` that includes the specific `javac` build commands needed to compile this exact file tree?