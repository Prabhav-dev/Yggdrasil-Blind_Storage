package Yggdrasil.core;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.ReadableByteChannel;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;

/**
 * WalManager handles Write-Ahead Logging (WAL) for Yggdrasil with full
 * transaction IDs, BEGIN/COMMIT/ABORT records, and REDO/UNDO crash recovery.
 */
public class WalManager {

    private static final Logger LOGGER = Logger.getLogger(WalManager.class.getName());

    private static final String DEFAULT_WAL_DIR = StorageManager.DATA;
    private static final String WAL_FILE_NAME = "engine.wal";

    // Operation Types
    public static final byte OP_INSERT_TUPLE = 0x01;
    public static final byte OP_DELETE_TUPLE = 0x02;
    public static final byte OP_PAGE_UPDATE  = 0x03;
    public static final byte OP_BEGIN_TX     = 0x04;
    public static final byte OP_COMMIT_TX    = 0x05;
    public static final byte OP_ABORT_TX     = 0x06;
    public static final byte OP_UNDO_RECORD  = 0x07;
    public static final byte OP_BEGIN = OP_BEGIN_TX;
    public static final byte OP_COMMIT = OP_COMMIT_TX;
    public static final byte OP_ABORT = OP_ABORT_TX;

    // Common Frame Header: LSN (8B) | TxID (8B) | OpType (1B) = 17 Bytes
    private static final int HEADER_SIZE = 17;

    private final File walFile;
    private RandomAccessFile raf;
    private FileChannel channel;
    private long nextLsn = 1;
    private long flushedLsn = 0;
    private long nextTxId = 1;

    private static final class WalRecord {
        final long lsn;
        final long txId;
        final byte opType;
        final int key;
        final long tupleId;
        final int pageId;
        final byte[] payload;

        WalRecord(long lsn, long txId, byte opType, int key, long tupleId, int pageId, byte[] payload) {
            this.lsn = lsn;
            this.txId = txId;
            this.opType = opType;
            this.key = key;
            this.tupleId = tupleId;
            this.pageId = pageId;
            this.payload = payload;
        }
    }

    private static boolean tupleIdEquals(Long indexedTupleId, long tupleId) {
        return indexedTupleId != null && indexedTupleId.longValue() == tupleId;
    }

    public WalManager(String dataDir) {
        File dir = new File(dataDir != null ? dataDir : DEFAULT_WAL_DIR);
        if (!dir.exists()) {
            dir.mkdirs();
        }
        this.walFile = new File(dir, WAL_FILE_NAME);
    }

    public WalManager() {
        this(DEFAULT_WAL_DIR);
    }

    public synchronized void open() throws IOException {
        this.raf = new RandomAccessFile(walFile, "rw");
        this.channel = raf.getChannel();
        long[] lsnAndTx = scanTail();
        this.nextLsn = lsnAndTx[0];
        this.flushedLsn = Math.max(0, this.nextLsn - 1);
        this.nextTxId = lsnAndTx[1];
        this.channel.position(channel.size());
    }

    /**
     * Scans the log file on startup to calculate the next LSN and TxID,
     * and truncates trailing corrupt/incomplete log frames.
     */
    private long[] scanTail() throws IOException {
        long highestLsn = 0;
        long highestTxId = 0;
        long position = 0;
        long fileSize = channel.size();
        ByteBuffer header = ByteBuffer.allocate(HEADER_SIZE);

        while (position + HEADER_SIZE <= fileSize) {
            header.clear();
            if (!readFullyAt(header, position)) break;

            header.flip();
            long lsn = header.getLong();
            long txId = header.getLong();
            byte operation = header.get();

            int bodySize;
            switch (operation) {
                case OP_BEGIN_TX, OP_COMMIT_TX, OP_ABORT_TX, OP_UNDO_RECORD -> bodySize = 0;
                case OP_INSERT_TUPLE, OP_DELETE_TUPLE -> bodySize = 16; // Key (4) + TID (8) + Len (4)
                case OP_PAGE_UPDATE -> bodySize = 8; // PageID (4) + Len (4)
                default -> bodySize = -1;
            }

            if (bodySize == -1) break;

            if (bodySize > 0) {
                ByteBuffer bodyHeader = ByteBuffer.allocate(bodySize);
                if (!readFullyAt(bodyHeader, position + HEADER_SIZE)) break;
                bodyHeader.flip();

                if (operation == OP_INSERT_TUPLE || operation == OP_DELETE_TUPLE) {
                    bodyHeader.position(12);
                    int payloadLength = bodyHeader.getInt();
                    if (payloadLength < 0) break;
                    bodySize += payloadLength;
                } else if (operation == OP_PAGE_UPDATE) {
                    int payloadLength = bodyHeader.getInt(4);
                    if (payloadLength < 0) break;
                    bodySize += payloadLength;
                }
            }

            long recordSize = HEADER_SIZE + bodySize;
            if (position + recordSize > fileSize) break;

            highestLsn = Math.max(highestLsn, lsn);
            highestTxId = Math.max(highestTxId, txId);
            position += recordSize;
        }

        if (position < fileSize) {
            channel.truncate(position);
        }

        return new long[]{highestLsn + 1, highestTxId + 1};
    }

    private boolean readFullyAt(ByteBuffer buffer, long position) throws IOException {
        while (buffer.hasRemaining()) {
            int bytesRead = channel.read(buffer, position);
            if (bytesRead < 0) return false;
            if (bytesRead == 0) throw new IOException("WAL file read made no progress.");
            position += bytesRead;
        }
        return true;
    }

    private boolean readFully(ByteBuffer buffer) throws IOException {
        return readFullyFrom(channel, buffer);
    }

    public static boolean readFullyFrom(ReadableByteChannel source, ByteBuffer buffer) throws IOException {
        while (buffer.hasRemaining()) {
            int bytesRead = source.read(buffer);
            if (bytesRead < 0) return false;
            if (bytesRead == 0) throw new IOException("WAL channel read made no progress.");
        }
        return true;
    }

    private void ensureOpen() throws IOException {
        if (channel == null || !channel.isOpen()) {
            throw new IOException("WAL channel is not open.");
        }
    }

    private void writeAll(ByteBuffer buffer) throws IOException {
        buffer.flip();
        while (buffer.hasRemaining()) {
            if (channel.write(buffer) == 0) {
                throw new IOException("WAL channel write made no progress.");
            }
        }
    }

    /**
     * Flushes buffered WAL data down to persistent physical storage.
     */
    public synchronized void flush() throws IOException {
        if (channel != null && channel.isOpen()) {
            channel.force(false);
            flushedLsn = Math.max(flushedLsn, nextLsn - 1);
        }
    }

    /**
     * Ensures the log is flushed at least up to {@code targetLsn} (WAL-before-page rule).
     */
    public synchronized void flushUpTo(long targetLsn) throws IOException {
        if (targetLsn > flushedLsn) {
            flush();
        }
    }

    public synchronized long getFlushedLsn() {
        return flushedLsn;
    }

    // --- Transaction Lifecycle Logging ---

    public synchronized long beginTransaction() throws IOException {
        ensureOpen();
        long txId = nextTxId++;
        long currentLsn = nextLsn++;
        ByteBuffer buffer = ByteBuffer.allocate(HEADER_SIZE);
        buffer.putLong(currentLsn);
        buffer.putLong(txId);
        buffer.put(OP_BEGIN_TX);
        writeAll(buffer);
        return txId;
    }

    public synchronized long logCommit(long txId) throws IOException {
        ensureOpen();
        long currentLsn = nextLsn++;
        ByteBuffer buffer = ByteBuffer.allocate(HEADER_SIZE);
        buffer.putLong(currentLsn);
        buffer.putLong(txId);
        buffer.put(OP_COMMIT_TX);
        writeAll(buffer);
        flush(); // Commit is durable once forced to disk
        return currentLsn;
    }

    public synchronized long logAbort(long txId) throws IOException {
        ensureOpen();
        long currentLsn = nextLsn++;
        ByteBuffer buffer = ByteBuffer.allocate(HEADER_SIZE);
        buffer.putLong(currentLsn);
        buffer.putLong(txId);
        buffer.put(OP_ABORT_TX);
        writeAll(buffer);
        flush();
        return currentLsn;
    }

    // --- Operation Logging ---

    /**
     * Logs a tuple insert within a transaction.
     * Frame: LSN (8B) | TxID (8B) | Op (1B) | Key (4B) | TupleID (8B) | RecordLen (4B) | RecordBytes (NB)
     */
    public synchronized long logTupleInsert(long txId, int key, long tupleID, byte[] recordPayload) throws IOException {
        ensureOpen();
        byte[] payload = recordPayload != null ? recordPayload : new byte[0];
        long currentLsn = nextLsn++;
        ByteBuffer buffer = ByteBuffer.allocate(HEADER_SIZE + 16 + payload.length);
        buffer.putLong(currentLsn);
        buffer.putLong(txId);
        buffer.put(OP_INSERT_TUPLE);
        buffer.putInt(key);
        buffer.putLong(tupleID);
        buffer.putInt(payload.length);
        buffer.put(payload);
        writeAll(buffer);
        return currentLsn;
    }

    /** Backward-compatible overload for standalone callers (auto-wrapped in a single Tx). */
    public synchronized long logTupleInsert(int key, long tupleID, byte[] recordPayload) throws IOException {
        long txId = beginTransaction();
        long lsn = logTupleInsert(txId, key, tupleID, recordPayload);
        logCommit(txId);
        return lsn;
    }

    /**
     * Logs a tuple deletion within a transaction, including the before-image for UNDO.
     * Frame: LSN (8B) | TxID (8B) | Op (1B) | Key (4B) | TupleID (8B) | BeforeLen (4B) | BeforeBytes (NB)
     */
    public synchronized long logTupleDelete(long txId, int key, long tupleID, byte[] beforeImage) throws IOException {
        ensureOpen();
        byte[] payload = beforeImage != null ? beforeImage : new byte[0];
        long currentLsn = nextLsn++;
        ByteBuffer buffer = ByteBuffer.allocate(HEADER_SIZE + 16 + payload.length);
        buffer.putLong(currentLsn);
        buffer.putLong(txId);
        buffer.put(OP_DELETE_TUPLE);
        buffer.putInt(key);
        buffer.putLong(tupleID);
        buffer.putInt(payload.length);
        buffer.put(payload);
        writeAll(buffer);
        return currentLsn;
    }

    /** Backward-compatible overload without before-image (auto-wrapped in a single Tx). */
    public synchronized long logTupleDelete(int key, long tupleID) throws IOException {
        long txId = beginTransaction();
        long lsn = logTupleDelete(txId, key, tupleID, null);
        logCommit(txId);
        return lsn;
    }

    /**
     * Logs a direct page update within a transaction.
     * Frame: LSN (8B) | TxID (8B) | Op (1B) | PageID (4B) | PayloadLen (4B) | PageBytes (NB)
     */
    public synchronized long logPageUpdate(long txId, int pageID, byte[] pagePayload) throws IOException {
        ensureOpen();
        byte[] payload = pagePayload != null ? pagePayload : new byte[0];
        long currentLsn = nextLsn++;
        ByteBuffer buffer = ByteBuffer.allocate(HEADER_SIZE + 8 + payload.length);
        buffer.putLong(currentLsn);
        buffer.putLong(txId);
        buffer.put(OP_PAGE_UPDATE);
        buffer.putInt(pageID);
        buffer.putInt(payload.length);
        buffer.put(payload);
        writeAll(buffer);
        return currentLsn;
    }

    /** Backward-compatible overload (auto-wrapped in a single Tx). */
    public synchronized long logPageUpdate(int pageID, byte[] pagePayload) throws IOException {
        long txId = beginTransaction();
        long lsn = logPageUpdate(txId, pageID, pagePayload);
        logCommit(txId);
        return lsn;
    }

    /**
     * Two-phase ARIES-style recovery:
     * 1. Analysis: read all valid records and classify transactions as committed, aborted, or active.
     * 2. REDO: replay operations for committed transactions.
     * 3. UNDO: roll back operations for active (uncommitted) and aborted transactions in reverse order.
     */
    public synchronized void recover(StorageManager storageManager, BPlusTree bTree, HeapFile heapFile) throws IOException {
        if (channel == null || channel.size() == 0) return;

        WalManager suspendedWal = storageManager.suspendWal();
        try {
            int rootPageID = bTree.getRootID();
            if (rootPageID != -1 && !storageManager.pageExists(rootPageID)) {
                storageManager.setRootPageID(-1);
            }

            List<WalRecord> records = new ArrayList<>();
            Set<Long> activeTxs = new HashSet<>();
            Set<Long> committedTxs = new HashSet<>();
            Set<Long> abortedTxs = new HashSet<>();
            Map<Long, List<WalRecord>> txRecords = new HashMap<>();

            channel.position(0);
            ByteBuffer headerBuf = ByteBuffer.allocate(HEADER_SIZE);
            while (channel.position() < channel.size()) {
                long recordStart = channel.position();
                headerBuf.clear();
                if (!readFully(headerBuf)) {
                    channel.truncate(recordStart);
                    break;
                }

                headerBuf.flip();
                long lsn = headerBuf.getLong();
                long txId = headerBuf.getLong();
                byte opType = headerBuf.get();

                if (opType == OP_BEGIN_TX) {
                    activeTxs.add(txId);
                    txRecords.computeIfAbsent(txId, ignored -> new ArrayList<>());
                    continue;
                }
                if (opType == OP_COMMIT_TX) {
                    activeTxs.remove(txId);
                    abortedTxs.remove(txId);
                    committedTxs.add(txId);
                    continue;
                }
                if (opType == OP_ABORT_TX) {
                    activeTxs.remove(txId);
                    committedTxs.remove(txId);
                    abortedTxs.add(txId);
                    continue;
                }
                if (opType == OP_UNDO_RECORD) {
                    continue;
                }

                WalRecord rec = readDataRecordBody(recordStart, lsn, txId, opType);
                if (rec == null) break;
                records.add(rec);
                txRecords.computeIfAbsent(txId, ignored -> new ArrayList<>()).add(rec);
            }

            int insertsApplied = 0;
            int deletesApplied = 0;
            int pageUpdatesApplied = 0;

            for (WalRecord rec : records) {
                if (!committedTxs.contains(rec.txId)) continue;
                switch (rec.opType) {
                    case OP_INSERT_TUPLE -> {
                        if (!heapFile.hasRecord(rec.tupleId, rec.payload)) {
                            heapFile.insertRecordAt(rec.tupleId, rec.payload);
                            insertsApplied++;
                        }
                        Long indexedTuple = bTree.search(rec.key);
                        if (indexedTuple == null) bTree.insert(rec.key, rec.tupleId);
                        else if (indexedTuple != rec.tupleId) {
                            throw new IOException("WAL insert conflicts with an existing key: " + rec.key);
                        }
                    }
                    case OP_DELETE_TUPLE -> {
                        if (heapFile.hasRecord(rec.tupleId, rec.payload)) {
                            heapFile.deleteRecord(rec.tupleId);
                            deletesApplied++;
                        }
                        if (tupleIdEquals(bTree.search(rec.key), rec.tupleId)) {
                            bTree.delete(rec.key);
                        }
                    }
                    case OP_PAGE_UPDATE -> {
                        storageManager.applyPageUpdate(rec.pageId, rec.payload);
                        pageUpdatesApplied++;
                    }
                }
            }

            Set<Long> transactionsToUndo = new HashSet<>(activeTxs);
            transactionsToUndo.addAll(abortedTxs);
            int undoneOps = 0;
            for (int i = records.size() - 1; i >= 0; i--) {
                WalRecord rec = records.get(i);
                if (!transactionsToUndo.contains(rec.txId)) continue;
                switch (rec.opType) {
                    case OP_INSERT_TUPLE -> {
                        if (heapFile.hasRecord(rec.tupleId, rec.payload)) {
                            heapFile.deleteRecord(rec.tupleId);
                        }
                        if (tupleIdEquals(bTree.search(rec.key), rec.tupleId)) {
                            bTree.delete(rec.key);
                        }
                        undoneOps++;
                    }
                    case OP_DELETE_TUPLE -> {
                        Long indexedTuple = bTree.search(rec.key);
                        if (indexedTuple != null && indexedTuple != rec.tupleId) continue;

                        if (!heapFile.hasRecord(rec.tupleId, rec.payload)) {
                            if (heapFile.hasRecord(rec.tupleId, null)) {
                                throw new IOException("Cannot undo tuple deletion; tuple slot was reused: " + rec.tupleId);
                            }
                            heapFile.insertRecordAt(rec.tupleId, rec.payload);
                        }
                        if (indexedTuple == null) bTree.insert(rec.key, rec.tupleId);
                        undoneOps++;
                    }
                    default -> {
                        // Page-level physical undo requires a before-image.
                    }
                }
            }

            channel.position(channel.size());
            for (long txId : activeTxs) {
                logAbort(txId);
            }
            storageManager.flushAllDirtyPagesNoWal();
            truncateLog();
            LOGGER.info("WAL recovery complete: REDO(inserts=" + insertsApplied
                    + ", deletes=" + deletesApplied + ", pageUpdates=" + pageUpdatesApplied
                    + "), UNDO(ops=" + undoneOps
                    + ", aborted/activeTxs=" + transactionsToUndo.size()
                    + ", trackedTxs=" + txRecords.size() + ")");
        } finally {
            storageManager.restoreWal(suspendedWal);
        }
    }

    private WalRecord readDataRecordBody(long recordStart, long lsn, long txId, byte opType) throws IOException {
        switch (opType) {
            case OP_INSERT_TUPLE, OP_DELETE_TUPLE -> {
                ByteBuffer bodyBuf = ByteBuffer.allocate(16);
                if (!readFully(bodyBuf)) {
                    channel.truncate(recordStart);
                    return null;
                }
                bodyBuf.flip();
                int key = bodyBuf.getInt();
                long loggedTupleId = bodyBuf.getLong();
                int payloadLen = bodyBuf.getInt();

                if (payloadLen < 0 || payloadLen > channel.size() - channel.position()) {
                    channel.truncate(recordStart);
                    return null;
                }

                byte[] payload = new byte[payloadLen];
                if (payloadLen > 0 && !readFully(ByteBuffer.wrap(payload))) {
                    channel.truncate(recordStart);
                    return null;
                }
                return new WalRecord(lsn, txId, opType, key, loggedTupleId, -1, payload);
            }
            case OP_PAGE_UPDATE -> {
                ByteBuffer bodyBuf = ByteBuffer.allocate(8);
                if (!readFully(bodyBuf)) {
                    channel.truncate(recordStart);
                    return null;
                }
                bodyBuf.flip();
                int pageID = bodyBuf.getInt();
                int payloadLen = bodyBuf.getInt();

                if (payloadLen < 0 || payloadLen > channel.size() - channel.position()) {
                    channel.truncate(recordStart);
                    return null;
                }

                byte[] payload = new byte[payloadLen];
                if (payloadLen > 0 && !readFully(ByteBuffer.wrap(payload))) {
                    channel.truncate(recordStart);
                    return null;
                }
                return new WalRecord(lsn, txId, opType, -1, -1, pageID, payload);
            }
            default -> {
                channel.truncate(recordStart);
                return null;
            }
        }
    }

    public synchronized void truncateLog() throws IOException {
        if (channel != null) {
            channel.truncate(0);
            channel.force(false);
            nextLsn = 1;
            flushedLsn = 0;
        }
    }

    public synchronized void close() throws IOException {
        if (channel != null) channel.close();
        if (raf != null) raf.close();
    }

    public File getWalFile() {
        return walFile;
    }
}