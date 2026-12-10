package dev.voxshift.core.audio;

/** Minimal growable float FIFO (single-threaded). */
public final class FloatFifo {
    private float[] data;
    private int head;
    private int size;

    public FloatFifo(int initialCapacity) {
        data = new float[Math.max(16, initialCapacity)];
    }

    public int size() {
        return size;
    }

    public void clear() {
        head = 0;
        size = 0;
    }

    public void push(float[] src, int off, int n) {
        if (n <= 0) return;
        ensure(size + n);
        int tail = (head + size) % data.length;
        int first = Math.min(n, data.length - tail);
        System.arraycopy(src, off, data, tail, first);
        if (first < n) System.arraycopy(src, off + first, data, 0, n - first);
        size += n;
    }

    public void pushZeros(int n) {
        if (n <= 0) return;
        push(new float[n], 0, n);
    }

    /** Pops up to n samples into dst; returns how many were actually available. */
    public int pop(float[] dst, int off, int n) {
        int k = Math.min(n, size);
        int first = Math.min(k, data.length - head);
        System.arraycopy(data, head, dst, off, first);
        if (first < k) System.arraycopy(data, 0, dst, off + first, k - first);
        head = (head + k) % data.length;
        size -= k;
        return k;
    }

    private void ensure(int needed) {
        if (needed <= data.length) return;
        int cap = data.length;
        while (cap < needed) cap *= 2;
        float[] nd = new float[cap];
        int first = Math.min(size, data.length - head);
        System.arraycopy(data, head, nd, 0, first);
        if (first < size) System.arraycopy(data, 0, nd, first, size - first);
        data = nd;
        head = 0;
    }
}
