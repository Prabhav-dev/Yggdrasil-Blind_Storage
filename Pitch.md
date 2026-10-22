# Project Yggdrasil
### An encrypted, disk-resident B+Tree storage engine with no external dependencies

---

## Overview

Yggdrasil is a Java database storage engine built without external runtime dependencies. It brings together:

- A **4 KiB slotted-page storage layer** with a defined on-disk format.
- A **disk-resident B+Tree** for indexed lookups, inserts, deletes, and range queries.
- **Write-ahead logging and redo recovery** for supported record-manager operations.
- **Ascon-128 AEAD page encryption** that authenticates encrypted frames and binds them to their physical page number.
- A **non-blocking NIO TCP server** for network access to the storage engine.
- A **monitoring dashboard** that can display live engine telemetry or explicitly simulated values.

The project exposes database internals such as page layouts, recovery records, and buffer-page pin and dirty-state tracking.

## Design goals

Implementing the storage and networking layers directly keeps their behavior visible and makes the underlying mechanisms easier to inspect. The cryptographic implementation is validated against NIST known-answer vectors, and the test suites cover storage, recovery, networking, and concurrency scenarios. These checks provide evidence for the tested behaviors; they are not a substitute for a production security audit.

## Current limitations

- The engine uses coarse synchronization and does not provide fine-grained transaction isolation.
- WAL recovery is redo-oriented; it does not implement a complete transaction protocol with commit records, undo, or rollback.
- The TCP service does not provide client authentication, authorization, TLS, or per-client rate limiting.
- The IoT registration endpoint is a demonstration workflow, not a complete device identity or security system.
- Dashboard telemetry may be simulated when the server is started without live engine components; simulated values are not production measurements.

These limitations should be addressed before using the network service or onboarding workflow in a production environment.

## Potential directions

The storage core can be embedded in another JVM process independently of the TCP server. The engine could also be evaluated as a component for edge data buffering, subject to platform testing, a hardened device-identity flow, and measured performance.
