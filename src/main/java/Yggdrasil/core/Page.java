package Yggdrasil.core;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.security.SecureRandom;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import Yggdrasil.crypto.Ascon128Engine;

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

    private static final SecureRandom NONCE_GENERATOR = new SecureRandom();

    // --- Physical Frame Dimensions ---
    public static final int PAGE_SIZE = 4096;

    // --- Cryptographic Layout Specs ---
    public static final int NONCE_SIZE = 16;
    public static final int TAG_SIZE = 16;
    public static final int CRYPTO_HEADER_SIZE = NONCE_SIZE + TAG_SIZE; // 32 Bytes overhead

    // --- Inner Decrypted Payload Capacity ---
    public static final int PAYLOAD_SIZE = PAGE_SIZE - CRYPTO_HEADER_SIZE; // 4064 Bytes

    // --- Outer Frame Offsets ---
    public static final int OFFSET_NONCE = 0;
    public static final int OFFSET_CIPHERTEXT = NONCE_SIZE;
    public static final int OFFSET_TAG = PAGE_SIZE - TAG_SIZE;

    // --- Page State Tracking ---
    private final int pageID;
    private final int pageNumber;
    private int pinCount = 0; 
    private long lsn = 0;
    private boolean isDirty = false;

    public Page(int pageID, int pageNumber) {
        this.pageID = pageID;
        this.pageNumber = pageNumber;
    }

    // --- Buffer Pool Control ---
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

    // --- Physical Disk Addressing ---
    public long getPhysicalLocation() {
        return (long) this.pageNumber * PAGE_SIZE;
    }

    public int getPageID() { 
        return this.pageID;
    }

    public int getPageNumber() {
        return this.pageNumber;
    }

    // --- Serialization Contracts ---
    public abstract byte[] getPayloadBytes();

    public abstract void parsePayloadBytes(byte[] payload) throws IOException;

    // --- Basic Encryption Hook ---

    /**
     * Binds pageID to Associated Data for AEAD authentication.
     */
    public static byte[] associatedData(int pageID) {
        ByteBuffer buffer = ByteBuffer.allocate(Integer.BYTES);
        buffer.putInt(pageID);
        return buffer.array();
    }

    /**
     * Encrypts the payload using ASCON-128 AEAD and writes the frame to disk.
     */
    public void writeToDisk(RandomAccessFile raf, byte[] secretKey) throws IOException {
        if (!isDirty) {
            return;
        }

        byte[] rawPayload = getPayloadBytes();
        if (rawPayload == null || rawPayload.length != PAYLOAD_SIZE) {
            throw new IllegalArgumentException("Payload size must be exactly " + PAYLOAD_SIZE + " bytes.");
        }

        // Generate 16-byte nonce
        byte[] nonce = new byte[NONCE_SIZE];
        NONCE_GENERATOR.nextBytes(nonce);

        // Encrypt payload (returns ciphertext + auth tag concatenated)
        byte[] encResult = Ascon128Engine.encryptPayload(secretKey, nonce, associatedData(pageID), rawPayload);

        // Construct complete 4096-byte frame
        byte[] diskFrame = new byte[PAGE_SIZE];
        System.arraycopy(nonce, 0, diskFrame, OFFSET_NONCE, NONCE_SIZE);
        System.arraycopy(encResult, 0, diskFrame, OFFSET_CIPHERTEXT, encResult.length);

        // Flush frame to file channel
        FileChannel channel = raf.getChannel();
        ByteBuffer buffer = ByteBuffer.wrap(diskFrame);
        long position = getPhysicalLocation();

        while (buffer.hasRemaining()) {
            position += channel.write(buffer, position);
        }

        this.isDirty = false;
    }
}