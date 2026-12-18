package Yggdrasil;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.channels.ReadableByteChannel;
import java.util.Arrays;
import java.nio.charset.StandardCharsets;
import Yggdrasil.core.*;

/**
 * Regression suite covering edge cases in WAL parsing, channel reading,
 * torn-write truncations, and LSN sequence tracking.
 */
public final class WalManagerRegressionTest {

    private static final String WORKING_DIR = "engine_test_data";

    private WalManagerRegressionTest() {
    }

    public static void main(String[] args) throws Exception {
        new File(WORKING_DIR).mkdirs();
        verifyFragmentedReadHelper();
        verifyTornTailIsDiscarded();
        verifyPageUpdateAdvancesLsn();
        verifyActiveInsertAndDeleteAreUndone();
        System.out.println("[SUCCESS] WAL manager regression tests passed cleanly.");
    }

    private static void verifyFragmentedReadHelper() throws Exception {
        ReadableByteChannel fragmentedChannel = new ReadableByteChannel() {
            private final byte[] dataSource = {1, 2, 3, 4, 5};
            private int readIndex = 0;

            @Override
            public int read(ByteBuffer destination) {
                if (readIndex == dataSource.length) return -1;
                int chunkSize = Math.min(1 + (readIndex % 2), Math.min(destination.remaining(), dataSource.length - readIndex));
                destination.put(dataSource, readIndex, chunkSize);
                readIndex += chunkSize;
                return chunkSize;
            }

            @Override
            public boolean isOpen() { return true; }

            @Override
            public void close() { }
        };

        ByteBuffer readBuffer = ByteBuffer.allocate(5);
        if (!WalManager.readFullyFrom(fragmentedChannel, readBuffer)) {
            throw new AssertionError("Fragmented WAL channel read was unexpectedly rejected.");
        }
    }

    private static void verifyTornTailIsDiscarded() throws Exception {
        File targetWalFile = new File(WORKING_DIR, "engine.wal");

        // Ensure clean slate without relying on non-deterministic System.gc() call
        if (targetWalFile.exists()) {
            try (RandomAccessFile raf = new RandomAccessFile(targetWalFile, "rw")) {
                raf.setLength(0);
            }
        }

        WalManager wal = new WalManager(WORKING_DIR);
        wal.open();
        wal.logTupleInsert(7, 0x00010001L, new byte[] {9, 8, 7, 6});
        wal.flush();
        wal.close();

        // Truncate file mid-record to simulate a torn write / un-flushed tail
        try (RandomAccessFile raf = new RandomAccessFile(targetWalFile, "rw")) {
            raf.setLength(raf.length() - 3);
        }

        WalManager recoveryManager = new WalManager(WORKING_DIR);
        recoveryManager.open();

        long expectedValidLength = 17 + 17 + 16 + 4;
        if (targetWalFile.length() != expectedValidLength) {
            recoveryManager.close();
            throw new AssertionError("Torn WAL tail was not discarded while preserving complete transaction records.");
        }
        recoveryManager.close();
    }

    private static void verifyPageUpdateAdvancesLsn() throws Exception {
        File targetWalFile = new File(WORKING_DIR, "engine.wal");
        
        WalManager wal = new WalManager(WORKING_DIR);
        wal.open();
        wal.truncateLog(); // Start with empty state

        long lsn1 = wal.logPageUpdate(3, new byte[] {1, 2});
        long lsn2 = wal.logTupleDelete(4, 5L);

        if (lsn1 != 2 || lsn2 != 5) {
            wal.close();
            throw new AssertionError("Transaction control records were not included in LSN progression.");
        }

        wal.close();

        if (targetWalFile.length() == 0) {
            throw new AssertionError("Page update entry was not flushed to disk.");
        }

        if (!targetWalFile.delete()) {
            targetWalFile.deleteOnExit();
        }
    }

    private static void verifyActiveInsertAndDeleteAreUndone() throws Exception {
        String recoveryDir = WORKING_DIR + "_undo";
        File directory = new File(recoveryDir);
        directory.mkdirs();
        truncateFile(new File(directory, "engine.wal"));
        truncateFile(new File(directory, StorageManager.DATABASE));

        WalManager wal = new WalManager(recoveryDir);
        wal.open();
        StorageManager storage = new StorageManager(new byte[16], recoveryDir, wal);
        storage.boot();
        BPlusTree tree = new BPlusTree(storage);
        RecordManager records = new RecordManager(storage, tree, wal);
        HeapFile heap = new HeapFile(storage);

        int committedKey = 40;
        byte[] committedPayload = "committed".getBytes(StandardCharsets.UTF_8);
        records.insert(committedKey, committedPayload);
        long committedTupleId = tree.search(committedKey);

        int uncommittedInsertKey = 41;
        byte[] uncommittedPayload = "uncommitted insert".getBytes(StandardCharsets.UTF_8);
        long insertTxId = wal.beginTransaction();
        long insertedTupleId = heap.insertRecord(uncommittedPayload);
        long insertLsn = wal.logTupleInsert(insertTxId, uncommittedInsertKey, insertedTupleId, uncommittedPayload);
        wal.flush();
        stampTuplePage(storage, insertedTupleId, insertLsn);
        tree.insert(uncommittedInsertKey, insertedTupleId);

        byte[] beforeImage = heap.selectRecord(committedTupleId);
        long deleteTxId = wal.beginTransaction();
        long deleteLsn = wal.logTupleDelete(deleteTxId, committedKey, committedTupleId, beforeImage);
        wal.flush();
        tree.delete(committedKey);
        heap.deleteRecord(committedTupleId);
        stampTuplePage(storage, committedTupleId, deleteLsn);

        storage.close();
        wal.close();

        wal = new WalManager(recoveryDir);
        wal.open();
        storage = new StorageManager(new byte[16], recoveryDir, wal);
        storage.boot();
        tree = new BPlusTree(storage);
        records = new RecordManager(storage, tree, wal);
        records.redoRecovery();

        if (records.find(uncommittedInsertKey) != null) {
            throw new AssertionError("Recovery retained an uncommitted tuple insert.");
        }
        if (!Arrays.equals(committedPayload, records.find(committedKey))) {
            throw new AssertionError("Recovery failed to undo an uncommitted tuple delete.");
        }

        storage.close();
        wal.close();
    }

    private static void stampTuplePage(StorageManager storage, long tupleId, long lsn) throws IOException {
        int pageNumber = TupleID.getPageNumber(tupleId);
        Page page = storage.getPage(-1, pageNumber);
        try {
            page.setLsn(lsn);
        } finally {
            storage.unpinPage(pageNumber);
        }
    }

    private static void truncateFile(File file) throws IOException {
        if (file.exists()) {
            try (RandomAccessFile raf = new RandomAccessFile(file, "rw")) {
                raf.setLength(0);
            }
        }
    }
}