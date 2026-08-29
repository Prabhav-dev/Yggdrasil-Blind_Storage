package Yggdrasil.core;

import java.io.IOException;

/**
 * Base abstract class for all 4KB page types in the Yggdrasil storage engine and some important functionality.
 * Supports zero-knowledge blind storage framing (ASCON-128 AEAD) and
 * provides common buffer management, pinning, and LSN tracking.
 * 
 * 0B                       16B                                            4080B           4096B
 *   +────────────────────────┬──────────────────────────────────────────────┬───────────────────+
    | Nonce / IV             | Encrypted Ciphertext Payload                 | Auth Tag          |
    | (16 Bytes)             | (4048 Bytes)                                 | (16 Bytes)        |
    +────────────────────────┴──────────────────────────────────────────────┴───────────────────+
    │                                                                                           │
    │◄──────────────────────── Inner Decrypted Payload (4064 Bytes) ───────────────────────────►│
 */

public abstract class Page {

    // Physical Frame Dimensions
    public static final int PAGE_SIZE = 4096;
    public static final int NONCE_SIZE = 16;
    public static final int TAG_SIZE = 16;
    public static final int CRYPTO_HEADER_SIZE = NONCE_SIZE + TAG_SIZE;
    public static final int PAYLOAD_SIZE = PAGE_SIZE - CRYPTO_HEADER_SIZE;

    // Page State
    private final int pageID;
    private final int pageNumber;
    private int pinCount = 0;
    private long lsn = 0;
    private boolean isDirty = false;

    public Page(int pageID, int pageNumber) {
        this.pageID = pageID;
        this.pageNumber = pageNumber;
    }

    // Buffer Pool / Pinning
    public synchronized void pin() {
        this.pinCount++;
    }

    public synchronized void unpin() {
        if (this.pinCount > 0) {
            this.pinCount--;
        }
    }

    public synchronized int getPinCount() {
        return this.pinCount;
    }

    // State Tracking
    public synchronized boolean isDirty() {
        return this.isDirty;
    }

    public synchronized void setDirty(boolean dirty) {
        this.isDirty = dirty;
    }

    public synchronized long getLsn() {
        return this.lsn;
    }

    public synchronized void setLsn(long lsn) {
        this.lsn = lsn;
        this.isDirty = true;
    }

    // Addressing
    public long getPhysicalLocation() {
        return (long) this.pageNumber * PAGE_SIZE;
    }

    public int getPageID() {
        return this.pageID;
    }

    public int getPageNumber() {
        return this.pageNumber;
    }

    // Serialization Contracts (Implementations pending engine integration)
    public abstract byte[] getPayloadBytes();

    public abstract void parsePayloadBytes(byte[] payload) throws IOException;
}