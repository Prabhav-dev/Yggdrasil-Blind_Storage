package Yggdrasil.core;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public class RecordManager {

    private final HeapFile heapFile;
    private final BPlusTree indexTree;
    private final StorageManager storageManager;
    private final WalManager walManager;

    public RecordManager(StorageManager storageManager, BPlusTree indexTree, WalManager walManager) {
        this.storageManager = Objects.requireNonNull(storageManager, "StorageManager is required");
        this.indexTree = Objects.requireNonNull(indexTree, "BPlusTree is required");
        this.walManager = Objects.requireNonNull(walManager, "WalManager is required");
        if (storageManager.getWalManager() != walManager) {
            throw new IllegalArgumentException("RecordManager and StorageManager must use the same WalManager.");
        }
        this.heapFile = new HeapFile(storageManager);
    }

    public synchronized void insert(int searchKey, byte[] recordPayload) throws IOException {
        // Duplicate keys are idempotent; avoid allocating an unreachable heap record.
        if (indexTree.search(searchKey) != null) return;

        long txId = walManager.beginTransaction();
        Long packedTID = null;
        long opLsn = 0;
        try {
            packedTID = heapFile.insertRecord(recordPayload);
            opLsn = walManager.logTupleInsert(txId, searchKey, packedTID, recordPayload);
            walManager.flush();

            int dataPageNum = TupleID.getPageNumber(packedTID);
            Page dataPage = storageManager.getPage(-1, dataPageNum);
            try {
                dataPage.setLsn(opLsn);
                dataPage.setDirty(true);
            } finally {
                storageManager.unpinPage(dataPageNum);
            }

            indexTree.insert(searchKey, packedTID);
            walManager.logCommit(txId);
            walManager.flush();
        } catch (IOException | RuntimeException e) {
            try {
                walManager.logAbort(txId);
            } catch (IOException abortFailure) {
                e.addSuppressed(abortFailure);
            }
            if (packedTID != null) {
                try {
                    rollbackInsert(searchKey, packedTID, opLsn);
                } catch (IOException | RuntimeException rollbackFailure) {
                    e.addSuppressed(rollbackFailure);
                }
            }
            throw e;
        }
    }

    public synchronized void delete(int searchKey) throws IOException {
        Long packedTID = indexTree.search(searchKey);
        if (packedTID == null) return;

        byte[] beforeImage = heapFile.selectRecord(packedTID);
        if (beforeImage == null) {
            throw new IOException("Indexed tuple is missing from the heap: " + packedTID);
        }

        long txId = walManager.beginTransaction();
        long opLsn = 0;
        try {
            opLsn = walManager.logTupleDelete(txId, searchKey, packedTID, beforeImage);
            walManager.flush();

            indexTree.delete(searchKey);
            heapFile.deleteRecord(packedTID);
            stampTuplePage(packedTID, opLsn);

            walManager.logCommit(txId);
            walManager.flush();
        } catch (IOException | RuntimeException e) {
            try {
                walManager.logAbort(txId);
            } catch (IOException abortFailure) {
                e.addSuppressed(abortFailure);
            }
            try {
                rollbackDelete(searchKey, packedTID, beforeImage, opLsn);
            } catch (IOException | RuntimeException rollbackFailure) {
                e.addSuppressed(rollbackFailure);
            }
            throw e;
        }
    }

    private void rollbackInsert(int searchKey, long packedTID, long opLsn) throws IOException {
        Long indexedTuple = indexTree.search(searchKey);
        if (indexedTuple != null && indexedTuple.longValue() == packedTID) {
            indexTree.delete(searchKey);
        }
        if (heapFile.hasRecord(packedTID, null)) {
            heapFile.deleteRecord(packedTID);
        }
        if (opLsn > 0) stampTuplePage(packedTID, opLsn);
    }

    private void rollbackDelete(int searchKey, long packedTID, byte[] beforeImage, long opLsn) throws IOException {
        Long indexedTuple = indexTree.search(searchKey);
        if (indexedTuple != null && indexedTuple.longValue() != packedTID) return;

        if (!heapFile.hasRecord(packedTID, beforeImage)) {
            if (heapFile.hasRecord(packedTID, null)) {
                throw new IOException("Cannot restore deleted tuple; its heap slot was reused: " + packedTID);
            }
            heapFile.insertRecordAt(packedTID, beforeImage);
        }
        if (indexedTuple == null) indexTree.insert(searchKey, packedTID);
        if (opLsn > 0) stampTuplePage(packedTID, opLsn);
    }

    private void stampTuplePage(long packedTID, long opLsn) throws IOException {
        if (opLsn <= 0) return;
        int dataPageNum = TupleID.getPageNumber(packedTID);
        Page dataPage = storageManager.getPage(-1, dataPageNum);
        try {
            dataPage.setLsn(opLsn);
            dataPage.setDirty(true);
        } finally {
            storageManager.unpinPage(dataPageNum);
        }
    }

    public synchronized void redoRecovery() throws IOException {
        walManager.recover(storageManager, indexTree, heapFile);
    }

    public synchronized byte[] find(int searchKey) throws IOException {
        Long packedTID = indexTree.search(searchKey);
        if (packedTID == null) return null;
        return heapFile.selectRecord(packedTID);
    }

    public synchronized boolean containsKey(int searchKey) throws IOException {
        return indexTree.search(searchKey) != null;
    }

    public synchronized List<byte[]> scan(int targetKey, BPlusTree.Operator operator) throws IOException {
        List<Long> matchedTIDs = indexTree.query(targetKey, operator);
        List<byte[]> recordResults = new ArrayList<>();
        for (long tid : matchedTIDs) {
            byte[] record = heapFile.selectRecord(tid);
            if (record != null) recordResults.add(record);
        }
        return recordResults;
    }

    public synchronized void auditIntegrity() throws IOException {
        storageManager.auditIntegrity();
    }
}