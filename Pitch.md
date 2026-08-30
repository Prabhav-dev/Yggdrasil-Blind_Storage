# Project Yggdrasil
### An encrypted, disk-resident B+Tree storage engine — built from zero dependencies

---

## What this actually is

Yggdrasil is a database storage engine, written from scratch in pure Java with **zero external dependencies** — no Netty, no Guava, no crypto library, no ORM. Every piece that a real database needs to not lose or leak your data, we built ourselves:

- A **4KB slotted-page storage layer** with its own on-disk binary format
- A **disk-resident B+Tree** for indexed lookups, insert, delete, and range queries
- **Write-Ahead Logging with crash recovery** — the engine can be killed mid-write and recover a consistent state on restart
- **Ascon-128 AEAD encryption at the page level** — every 4KB page is individually encrypted and authenticated, using the page ID as associated data so a swapped/replayed page fails authentication instead of silently loading
- A **non-blocking NIO TCP server** (reactor pattern) so the engine can be queried over the network, not just as an embedded library
- A **live monitoring dashboard**, built this weekend, that reads real telemetry off the running engine — actual page counts, an actual walk of the live B+Tree, actual connection counts — not mocked numbers

This is the part of a database most developers never see: the byte-level page format, the recovery log, the buffer manager with pin counts and dirty-page tracking. We wrote all of it, and we can explain any line of it.

## Why "zero dependency" matters here

Every layer most engineers reach for by default — a KV store, a crypto library, an HTTP framework — is a black box that hides exactly the mechanics a systems engineer needs to understand: how pages map to disk sectors, how WAL guarantees durability, how AEAD tags actually prevent tampering. Building it ourselves means every guarantee the engine makes is one we can prove, not one we're trusting a library to have gotten right.

## What's honestly still in progress

We'd rather tell you this than have you find it yourselves:

- The crash-recovery and encryption internals are the most mature part of the codebase; the network/dashboard layer is newer and less battle-tested.
- The engine still uses coarse synchronization rather than fine-grained transaction isolation, and WAL recovery is redo-oriented rather than a complete transactional protocol.
- The network layer has no client authentication, authorization, TLS, or per-client rate limiting, so it should be treated as an educational adapter rather than a hardened service.

We think a team that can name its own bugs precisely is more credible than one that claims a finished, bug-free system in a weekend.

## Where this could go: Yggdrasil as embeddable middleware

What we built is a **storage engine**, not (yet) a network product — but the architecture generalizes into two directions worth being explicit about, because they're vision, not built:

**1. As a library.** The core (`StorageManager`, `BPlusTree`, `Ascon128Engine`, `WalManager`) has no dependency on the network layer at all — `RequestDispatcher` and `NioServer` are a thin shell around it. That means the same engine that answers TCP requests today could be embedded directly inside another JVM process as a local encrypted key-value store, with no server, no network hop, no separate deployment — just a `.jar`.

**2. As edge middleware.** Positioned at a gateway between constrained IoT devices and a backend, an engine like this — small footprint, no dependencies, page-level authenticated encryption, works on constrained hardware — is a natural fit for locally buffering and encrypting sensor data before it goes upstream, especially on intermittent-connectivity links. Today's IoT onboarding endpoint (`/api/iot/register`, issuing a logical page ID and a session subkey per device) is a first sketch of that pattern, not a finished product. We're not claiming bandwidth or IP-pool savings we haven't measured — that's a real, testable roadmap item, not a shipped feature.

## The ask

We're not pitching a finished product. We're showing a from-scratch systems build — crash recovery, authenticated encryption, a real B+Tree, live introspection — with an honest map of what's done, what's broken, and what it could become.