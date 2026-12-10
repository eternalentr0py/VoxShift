package dev.voxshift.core.audio;

/** Simple float ring buffer. Not thread-safe by itself. */
public final class FloatFifo {
    private final float[] buf;
    private int head;
    private int size;

    public FloatFifo(int capacity) {
        if (capacity < 1) throw new IllegalArgumentException("capacity");
        this.buf = new float[capacity];
    }

    public int capacity() { return buf.length; }
    public int size() { return size; }
    public int free() { return buf.length - size; }

    public void clear() {
        head = 0;
        size = 0;
    }

    public void write(float[] src, int off, int len) {
        if (len > free()) throw new IllegalStateException("fifo full");
        int first = Math.min(len, buf.length - ((head + size) % buf.length));
        System.arraycopy(src, off, buf, (head + size) % buf.length, first);
        if (first < len) {
            System.arraycopy(src, off + first, buf, 0, len - first);
        }
        size += len;
    }

    public int read(float[] dst, int off, int len) {
        int n = Math.min(len, size);
        if (n == 0) return 0;
        int first = Math.min(n, buf.length - head);
        System.arraycopy(buf, head, dst, off, first);
        if (first < n) {
            System.arraycopy(buf, 0, dst, off + first, n - first);
        }
        head = (head + n) % buf.length;
        size -= n;
        return n;
    }

    public void peek(float[] dst, int off, int len) {
        if (len > size) throw new IllegalArgumentException("peek past size");
        int first = Math.min(len, buf.length - head);
        System.arraycopy(buf, head, dst, off, first);
        if (first < len) {
            System.arraycopy(buf, 0, dst, off + first, len - first);
        }
    }
}
