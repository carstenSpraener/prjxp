package de.spraener.prjxp.common.util;

/**
 * Open-addressing set for 64-bit values: no boxing, no per-element object.
 * <p>
 * A {@code HashSet<Long>} costs ~48 bytes per entry (boxed value plus node); for the identity
 * and edge bookkeeping of large batches that alone is hundreds of MB. This set keeps a
 * {@code long[]} plus a {@code byte[]} state array and grows at 60 % load.
 * <p>
 * Used by the streaming chunk reader (duplicate store identities) and by the semantic edge set
 * (unordered pair deduplication).
 */
public final class LongOpenHashSet {

    private long[] keys;
    private byte[] used;
    private int size;
    private int mask;

    public LongOpenHashSet() {
        this(64);
    }

    public LongOpenHashSet(int expectedSize) {
        int capacity = 64;
        while (capacity < expectedSize * 2) {
            capacity <<= 1;
        }
        keys = new long[capacity];
        used = new byte[capacity];
        mask = capacity - 1;
    }

    /** @return true when the value was not present yet */
    public boolean add(long value) {
        int slot = slotOf(value);
        while (used[slot] != 0) {
            if (keys[slot] == value) {
                return false;
            }
            slot = (slot + 1) & mask;
        }
        used[slot] = 1;
        keys[slot] = value;
        if (++size * 10 >= keys.length * 6) {
            grow();
        }
        return true;
    }

    public boolean contains(long value) {
        int slot = slotOf(value);
        while (used[slot] != 0) {
            if (keys[slot] == value) {
                return true;
            }
            slot = (slot + 1) & mask;
        }
        return false;
    }

    public int size() {
        return size;
    }

    private int slotOf(long value) {
        int mixed = (int) (value ^ (value >>> 32));
        mixed *= 0x9E3779B1;
        return mixed & mask;
    }

    private void grow() {
        long[] oldKeys = keys;
        byte[] oldUsed = used;
        int capacity = oldKeys.length << 1;
        keys = new long[capacity];
        used = new byte[capacity];
        mask = capacity - 1;
        size = 0;
        for (int i = 0; i < oldKeys.length; i++) {
            if (oldUsed[i] != 0) {
                add(oldKeys[i]);
            }
        }
    }
}
