package dev.voxshift.core.engine;

import java.util.Arrays;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Base class for engines whose conversion is slow or can stall (neural nets, network calls).
 *
 * {@link #process} never blocks: it hands the input block to a worker thread and returns the
 * oldest finished output block. The output queue starts with {@code prefillBlocks} blocks of
 * silence, which fixes the end-to-end delay at (prefillBlocks + 1) blocks and gives the worker
 * that much time per block. When the worker falls behind, the missing block is replaced by
 * silence (or, if {@code failOpen}, by the unconverted input - which leaks the real voice).
 */
public abstract class AsyncEngine implements VoiceEngine {
    private final String name;
    private final int rate;
    private final int block;
    private final int prefillBlocks;
    private final boolean failOpen;
    private final ArrayBlockingQueue<float[]> inQ = new ArrayBlockingQueue<>(16);
    private final ArrayBlockingQueue<float[]> outQ;
    private final AtomicLong underruns = new AtomicLong();
    private final AtomicLong dropped = new AtomicLong();
    private volatile boolean running = true;
    private volatile String lastError = null;
    private Thread worker;

    protected AsyncEngine(String name, int rate, int block, int prefillBlocks, boolean failOpen) {
        this.name = name;
        this.rate = rate;
        this.block = block;
        this.prefillBlocks = Math.max(0, prefillBlocks);
        this.failOpen = failOpen;
        this.outQ = new ArrayBlockingQueue<>(this.prefillBlocks + 16);
        for (int i = 0; i < this.prefillBlocks; i++) outQ.add(new float[block]);
    }

    /** Subclasses call this once their own fields are initialised. */
    protected final void startWorker() {
        worker = new Thread(this::loop, "voxshift-" + name);
        worker.setDaemon(true);
        worker.start();
    }

    /** Converts one block. Returns exactly {@link #blockSize()} samples. May block. */
    protected abstract float[] convert(float[] block) throws Exception;

    protected void onWorkerClosed() {}

    private void loop() {
        while (running) {
            float[] b;
            try {
                b = inQ.poll(100, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                break;
            }
            if (b == null) continue;
            float[] o;
            try {
                o = convert(b);
                if (o == null || o.length != block) throw new IllegalStateException("converter returned a bad block");
                lastError = null;
            } catch (Exception e) {
                lastError = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                o = failOpen ? b : new float[block];
            }
            while (!outQ.offer(o)) outQ.poll();
        }
        onWorkerClosed();
    }

    @Override public final String name() { return name; }
    @Override public final int sampleRate() { return rate; }
    @Override public final int blockSize() { return block; }
    @Override public int latencySamples() { return (prefillBlocks + 1) * block; }

    @Override
    public final void process(float[] in, float[] out) {
        float[] copy = Arrays.copyOf(in, block);
        while (!inQ.offer(copy)) {
            inQ.poll();
            dropped.incrementAndGet();
        }
        float[] r = outQ.poll();
        if (r == null) {
            underruns.incrementAndGet();
            if (failOpen) System.arraycopy(in, 0, out, 0, block);
            else Arrays.fill(out, 0, block, 0f);
        } else {
            System.arraycopy(r, 0, out, 0, block);
        }
    }

    @Override
    public String status() {
        String e = lastError;
        return e == null ? "ok" : e;
    }

    @Override public long underruns() { return underruns.get(); }

    public long dropped() { return dropped.get(); }

    @Override
    public void close() {
        running = false;
        if (worker != null) worker.interrupt();
    }
}
