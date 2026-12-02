package io.github.falconts50.racelogger.infrastructure.persistence;

/**
 * Bounded single-producer/single-consumer queue.
 * Volatile tail publishes each filled slot; volatile head releases each cleared slot.
 * Only producer writes tail, only consumer writes head. Never block the producer.
 */
final class SpscRingBuffer<T> {
    private final Object[] slots;
    private final int mask;
    private volatile long head;
    private volatile long tail;

    SpscRingBuffer(int capacity) {
        if (capacity < 2 || Integer.bitCount(capacity) != 1)
            throw new IllegalArgumentException("Capacity must be a power of two");
        slots = new Object[capacity];
        mask = capacity - 1;
    }

    /** Return occupancy immediately after enqueue (upper bound), or -1 if full. */
    int offer(T value) {
        java.util.Objects.requireNonNull(value);
        long t = tail;
        long used = t - head;
        if (used == slots.length) return -1;
        slots[(int) t & mask] = value;
        tail = t + 1;
        return (int) used + 1;
    }

    @SuppressWarnings("unchecked")
    T poll() {
        long h = head;
        if (h == tail) return null;
        int index = (int) h & mask;
        T value = (T) slots[index];
        slots[index] = null;
        head = h + 1;
        return value;
    }

    boolean isEmpty() { return head == tail; }
}
