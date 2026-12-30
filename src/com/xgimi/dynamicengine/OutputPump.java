package com.xgimi.dynamicengine;

/**
 * Owns all laser + LUT writes on a separate thread so slow hardware writes never delay frame capture.
 * Only the newest frame is written.
 * Pure Java so ordering can be unit tested.
 */
final class OutputPump {
    static final class Frame {
        final char[][] lut; // R, G, B
        final int laser;

        Frame(char[][] lut, int laser) {
            this.lut = lut;
            this.laser = laser;
        }
    }

    interface Sink { void write(Frame f); }

    private final Sink sink;
    private final Object state = new Object();
    private final Object io = new Object();
    private final Thread thread;
    private Frame pending;
    private long generation;
    private volatile boolean closed;
    private volatile Throwable error;

    OutputPump(Sink sink) {
        this.sink = sink;
        this.thread = new Thread(this::run, "DynEngineOutput");
    }

    void start() { thread.start(); }

    /** Queues a frame, replacing any frame that has not been written yet. */
    void submit(Frame f) {
        synchronized (state) {
            pending = f;
            state.notifyAll();
        }
    }

    /** Drops queued work, waits for a write in progress, then runs the action with no other writes possible. */
    void runExclusive(Runnable action) {
        synchronized (state) {
            generation++;
            pending = null;
        }
        synchronized (io) {
            if (!closed) action.run();
        }
    }

    /** Rethrows a failure from the output thread on the caller's thread. */
    void throwIfFailed() {
        Throwable t = error;
        if (t != null) throw new IllegalStateException("Output thread failed: " + t, t);
    }

    /** Stops all writes. Once this returns, a write in progress has finished and no new one can start. */
    void close() {
        closed = true;
        synchronized (state) { state.notifyAll(); }
        synchronized (io) { pending = null; }
    }

    private void run() {
        try {
            while (!closed) {
                Frame f;
                long gen;
                synchronized (state) {
                    while (!closed && pending == null) state.wait();
                    if (closed) return;
                    gen = generation;
                    f = pending;
                    pending = null;
                }
                synchronized (io) {
                    boolean current;
                    synchronized (state) { current = (gen == generation); }
                    if (!closed && current) sink.write(f);
                }
            }
        } catch (InterruptedException ignored) {
            // Only used for shutdown
        } catch (Throwable t) {
            error = t;
        }
    }
}