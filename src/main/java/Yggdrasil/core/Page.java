package Yggdrasil.core;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.security.SecureRandom;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;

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