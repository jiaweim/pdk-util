package pdk.util.task;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import pdk.util.InfoTask;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.*;

import static java.util.Objects.requireNonNull;

/**
 * Fixed-size executor with an unbounded queue and equal-weight batch progress.
 * Use {@link #snapshot()} for consistent counters or {@link #progressReporter()}
 * for asynchronous notifications. Polling alone starts no reporting thread.
 *
 * <p>Submit tasks via {@link #execute(Runnable)} or {@code submit}. A running
 * {@link InfoTask} contributes its fractional progress. Other tasks contribute
 * only on completion. Failure and cancellation count as terminal outcomes,
 * so a progress value of one does not guarantee success. For nested wrappers
 * such as {@link ExecutorCompletionService}, only the outer command is observed.
 * Do not mutate {@link #getQueue()} directly.
 *
 * <p>The first observed failure triggers {@link #shutdownNow()}. Interrupts
 * are cooperative. A cancelled future may be terminal while its body still
 * runs. Use {@link #awaitTermination(long, TimeUnit)} to wait for worker exit.
 *
 * <pre>{@code
 * try (var pool = ThreadPoolExecutorWithProgress.newFixedThreadPool(4)) {
 *     pool.setTaskCount(2);
 *     var a = pool.submit(() -> 10);
 *     var b = pool.submit(() -> 20);
 *     System.out.println(pool.snapshot());
 *     int sum = a.get() + b.get();
 * }
 * }</pre>
 */
public final class ThreadPoolExecutorWithProgress extends ThreadPoolExecutor {

    private static final Logger LOG = LoggerFactory.getLogger(ThreadPoolExecutorWithProgress.class);

    /**
     * Immutable view of a single batch. Counts refer to logical tasks, not threads.
     *
     * @param total     larger of the configured count and submissions
     * @param submitted number of registered tasks, including submissions in flight
     * @param running   number of started tasks that have not reached a terminal state
     * @param succeeded number of normally completed tasks
     * @param failed    number of tasks that reported an exception
     * @param cancelled number of canceled tasks, including removed queue entries
     * @param progress  fraction in [0, 1], zero for an empty batch
     * @param elapsed   time from first submission to sampling or last terminal outcome
     */
    public record Snapshot(long total, long submitted, long running, long succeeded,
                           long failed, long cancelled, double progress, Duration elapsed) {
        /**
         * Counts all terminal outcomes.
         *
         * @return number of terminal tasks, including failed and cancelled tasks
         */
        public long completed() {return succeeded + failed + cancelled;}

        /**
         * Counts outstanding tasks that have not started.
         *
         * @return submitted tasks still waiting to start, excluding cancellation
         */
        public long queued() {return submitted - running - completed();}
    }

    /**
     * Serializes submission and rollback with shutdown so a rejected task cannot remain in the batch.
     */
    private final Object admission = new Object();

    /**
     * Number of shutdownNow calls still settling internal queue entries. Awaiters wait for zero under {@link
     * #lock}.
     */
    private int draining;

    /**
     * Cancelled tasks whose run methods have not yet exited. A nonzero count prevents batch reset. Guarded by
     * {@link #lock}.
     */
    private int unwinding;

    /**
     * Guards batch counters, timing, active tasks and reporter lifecycle. Never call superclass lifecycle
     * methods while holding this monitor because terminated() acquires it under the worker-management lock.
     */
    private final Object lock = new Object();

    /**
     * Started tasks whose terminal outcomes have not been counted. Iterated under {@link #lock} to sample
     * partial progress.
     */
    private final Set<Tracked<?>> active = new HashSet<>();

    /**
     * Configured batch size. Zero selects the current submission count. Guarded by {@link #lock}.
     */
    private long expected;

    /**
     * Registered tasks in this batch, including in-flight submissions until rejection rolls them back.
     * Guarded by {@link #lock}.
     */
    private long submitted;

    /**
     * Tasks that completed normally in this batch. Guarded by {@link #lock}.
     */
    private long succeeded;

    /**
     * Tasks that reported a failure in this batch, including concurrent failures after the first. Guarded by
     * {@link #lock}.
     */
    private long failed;

    /**
     * Tasks counted as cancelled, including queued tasks removed before execution. Guarded by {@link #lock}.
     */
    private long cancelled;

    /**
     * First submission time from {@link System#nanoTime()} for the current batch. Guarded by {@link #lock}.
     */
    private long start;

    /**
     * Monotonic timestamp when all submissions became terminal. Zero resumes elapsed-time sampling. Guarded
     * by {@link #lock}.
     */
    private long end;

    /**
     * First observed task failure, or null. Written under {@link #lock} and visible to readers without
     * locking.
     */
    private volatile Throwable failure;

    /**
     * Message prefix shared by the logging and reporting threads. Changes are visible on subsequent reads.
     */
    private volatile String title = "Progress";

    /**
     * Shared listener source retained across batches, even when periodic sampling is disabled.
     */
    private final ProgressReporter reporter = new ProgressReporter();

    /**
     * Single-thread scheduler created on demand for periodic and final samples. Guarded by {@link #lock}.
     */
    private ScheduledExecutorService timer;

    /**
     * Set by the termination hook under {@link #lock}. Final reporting also requires all queued outcomes to
     * be counted.
     */
    private boolean workersStopped;

    /**
     * Creates a pool with no preset task count.
     *
     * @param nThreads number of worker threads
     * @return a new executor owned by the caller
     * @throws IllegalArgumentException if the size is not positive
     */
    public static ThreadPoolExecutorWithProgress newFixedThreadPool(int nThreads) {
        return new ThreadPoolExecutorWithProgress(nThreads);
    }

    private ThreadPoolExecutorWithProgress(int size) {
        super(size, size, 0, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>());
    }

    /**
     * Resets counters and elapsed time for the next batch. Coordinate batch
     * boundaries with all producers. The expected count is not a submission limit.
     *
     * @param count expected batch size, or zero to use submissions so far
     * @throws IllegalArgumentException for a negative count
     * @throws IllegalStateException    if closed, failed, or previous work is still running
     */
    public void setTaskCount(int count) {
        if (count < 0) {
            throw new IllegalArgumentException("Negative task count");
        }

        synchronized (lock) {
            if (failure != null || isShutdown() || unwinding != 0 || submitted != succeeded + failed + cancelled)
                throw new IllegalStateException("Pool closed or previous batch still active");
            expected = count;
            submitted = succeeded = failed = cancelled = start = end = 0;
        }
    }

    /**
     * Samples running tasks under the accounting lock in O(running tasks).
     * Unknown progress contributes zero. Submissions beyond the expected count
     * grow the denominator and can decrease progress.
     *
     * @return current batch counters and sampled task progress
     */
    public Snapshot snapshot() {
        synchronized (lock) {
            long total = Math.max(expected, submitted);
            double work = succeeded + failed + cancelled;
            for (Tracked<?> task : active) {
                if (task.source instanceof InfoTask<?> info)
                    work += Math.max(0, info.getProgress());
            }
            long elapsed = submitted == 0 ? 0 : (end == 0 ? System.nanoTime() : end) - start;
            return new Snapshot(total, submitted, active.size(), succeeded, failed, cancelled,
                    total == 0 ? 0 : Math.min(1, work / total), Duration.ofNanos(elapsed));
        }
    }

    /**
     * Return the current progress.
     *
     * @return the real-time progress from {@link #snapshot()}, without rounding
     */
    public double getProgress() {
        return snapshot().progress();
    }

    @Override
    protected <V> RunnableFuture<V> newTaskFor(Callable<V> task) {
        return new Tracked<>(task, task, false);
    }

    @Override
    protected <V> RunnableFuture<V> newTaskFor(Runnable task, V value) {
        return new Tracked<>(Executors.callable(task, value), task, false);
    }

    @Override
    public void execute(Runnable command) {
        requireNonNull(command);
        synchronized (admission) {
            if (failure != null || isShutdown()) {
                throw new RejectedExecutionException("Pool closed", failure);
            }
            Tracked<?> task = command instanceof Tracked<?> t && t.owner() == this && !t.registered
                    ? t : new Tracked<>(Executors.callable(command, null), command, true);
            long previousEnd;
            synchronized (lock) {
                previousEnd = end;
                if (submitted++ == 0) {
                    start = System.nanoTime();
                }
                end = 0;
                task.registered = true;
            }
            try {
                super.execute(task);
            } catch (RuntimeException | Error ex) {
                synchronized (lock) {
                    task.registered = false;
                    submitted--;
                    if (submitted == succeeded + failed + cancelled)
                        end = previousEnd == 0 ? System.nanoTime() : previousEnd;
                }
                throw ex;
            }
        }
    }

    /**
     * Only the standard throwing policy guarantees rollback on rejection.
     *
     * @throws IllegalArgumentException if the handler is not the standard abort policy
     */
    @Override
    public void setRejectedExecutionHandler(RejectedExecutionHandler handler) {
        if (requireNonNull(handler).getClass() != AbortPolicy.class)
            throw new IllegalArgumentException("Progress tracking requires AbortPolicy");
        super.setRejectedExecutionHandler(handler);
    }

    @Override
    public void shutdown() {
        synchronized (admission) {
            super.shutdown();
        }
    }

    private final class Tracked<V> extends FutureTask<V> {
        /**
         * Original command used for progress sampling and queue removal. Cleared after accounting to release the
         * reference.
         */
        private volatile Object source;

        /**
         * True while the registered wrapper is executing its future. Guarded by the pool monitor used for
         * accounting.
         */
        private boolean executing;

        /**
         * True for a direct execute command whose identity and uncaught exception behavior must be preserved.
         */
        private final boolean direct;

        /**
         * True if this wrapper was registered for counting. Nested wrappers created by a completion service
         * remain unregistered.
         */
        private volatile boolean registered;

        /**
         * Prevents get() and done() from counting the same outcome twice. Guarded by the pool accounting lock.
         */
        private boolean accounted;

        Tracked(Callable<V> body, Object source, boolean direct) {
            super(() -> {
                V result = body.call();
                if (source instanceof ExceptionCapturer c && c.hasException()) {
                    Throwable cause = c.getException();
                    if (cause instanceof Exception ex) throw ex;
                    if (cause instanceof Error error) throw error;
                    throw new CompletionException(cause);
                }
                return result;
            });
            this.source = source;
            this.direct = direct;
        }

        ThreadPoolExecutorWithProgress owner() {return ThreadPoolExecutorWithProgress.this;}

        @Override
        public void run() {
            // ExecutorCompletionService uses newTaskFor but executes a
            // different outer command. Only the registered command counts.
            if (!registered) {
                super.run();
                return;
            }
            synchronized (lock) {
                if (isDone() || executing) return;
                if (failure != null) {
                    cancel(false);
                    return;
                }
                executing = true;
                active.add(this);
            }
            try {
                super.run();
            } finally {
                synchronized (lock) {
                    executing = false;
                    if (accounted && isCancelled()) unwinding--;
                }
            }
            // Preserve execute()'s uncaught-exception behavior.
            if (direct && state() == State.FAILED) {
                Throwable cause = exceptionNow();
                if (cause instanceof Error error) throw error;
                if (cause instanceof RuntimeException ex) throw ex;
                throw new CompletionException(cause);
            }
        }

        @Override
        protected void done() {account();}

        // FutureTask may wake get() callers before invoking done(). Account
        // idempotently so the caller can immediately start the next batch.
        @Override
        public V get() throws InterruptedException, ExecutionException {
            try {
                return super.get();
            } finally {
                if (isDone()) account();
            }
        }

        @Override
        public V get(long timeout, TimeUnit unit)
                throws InterruptedException, ExecutionException, TimeoutException {
            try {
                return super.get(timeout, unit);
            } finally {
                if (isDone()) account();
            }
        }

        private void account() {
            boolean stop = false;
            synchronized (lock) {
                if (!registered || accounted) return;
                accounted = true;
                active.remove(this);
                Throwable cause = state() == State.FAILED ? exceptionNow() : null;
                if (isCancelled()) {
                    cancelled++;
                    if (executing) unwinding++;
                } else {
                    if (cause == null) succeeded++;
                    else {
                        failed++;
                        if (failure == null) {
                            failure = cause;
                            stop = true;
                        }
                    }
                }
                source = null;
                if (submitted == succeeded + failed + cancelled) {
                    end = System.nanoTime();
                    finishReportingIfReady();
                }
            }
            if (stop) shutdownNow();
        }
    }

    /**
     * Removes a queued command by identity and cancels its future. For submit,
     * pass the returned future cast to Runnable. For execute, pass the original command.
     */
    @Override
    public boolean remove(Runnable command) {
        for (Runnable queued : getQueue()) {
            if (queued instanceof Tracked<?> task
                    && (task == command || (task.direct && task.source == command))
                    && super.remove(task)) {
                Object original = task.direct ? task.source : null;
                task.cancel(false);
                if (original instanceof Future<?> future) future.cancel(false);
                return true;
            }
        }
        return false;
    }

    /**
     * Interrupts workers and cancels drained futures. Returned direct commands
     * retain their identity. Futures from submit are returned in cancelled state.
     *
     * @return commands that had not started
     */
    @Override
    public List<Runnable> shutdownNow() {
        synchronized (lock) {
            draining++;
        }
        List<Runnable> result;
        try {
            List<Runnable> pending;
            synchronized (admission) {
                pending = super.shutdownNow();
            }
            result = cancelPending(pending);
        } finally {
            synchronized (lock) {
                draining--;
                lock.notifyAll();
            }
        }
        // External Future.cancel may run arbitrary user callbacks, including awaitTermination.
        for (Runnable task : result) {
            if (task instanceof Future<?> future && !(task instanceof Tracked<?>)) {
                try {
                    future.cancel(false);
                } catch (RuntimeException ex) {
                    LOG.warn("External future rejected cancellation", ex);
                }
            }
        }
        return result;
    }

    private List<Runnable> cancelPending(List<Runnable> pending) {
        List<Runnable> result = new ArrayList<>(pending.size());
        for (Runnable task : pending) {
            if (task instanceof Tracked<?> tracked) {
                Runnable original = tracked.direct ? (Runnable) tracked.source : null;
                tracked.cancel(false);
                result.add(original == null ? task : original);
            } else {
                result.add(task);
            }
        }
        return result;
    }

    /**
     * Waits for worker termination and cancellation of tasks drained by shutdownNow.
     * A timeout or interruption does not shut down the reporter.
     */
    @Override
    public boolean awaitTermination(long timeout, TimeUnit unit) throws InterruptedException {
        long started = System.nanoTime();
        if (!super.awaitTermination(timeout, unit)) return false;
        synchronized (lock) {
            while (draining != 0) {
                long budget = unit.toNanos(timeout);
                long spent = System.nanoTime() - started;
                if (budget <= spent) return false;
                TimeUnit.NANOSECONDS.timedWait(lock, budget - spent);
            }
        }
        return true;
    }

    /**
     * Checks for task failure.
     *
     * @return whether the pool has recorded a failure
     */
    public boolean hasThrownData() {return failure != null;}

    /**
     * Reads the failure without blocking.
     *
     * @return the first recorded failure or null if none was observed
     */
    public Throwable getThrownData() {return failure;}

    /**
     * Waits without initiating shutdown. A recorded failure takes precedence over timeout.
     *
     * @param timeout maximum wait
     * @param unit    time unit of the timeout
     * @return true on termination, false on timeout without a recorded failure
     * @throws InterruptedException if interrupted while waiting
     * @throws Throwable            the first recorded task failure, without an execution wrapper
     */
    public boolean awaitTerminationWithExceptions(long timeout, TimeUnit unit) throws Throwable {
        boolean result = awaitTermination(timeout, unit);
        if (failure != null) throw failure;
        return result;
    }

    /**
     * Changes the label for progress messages.
     *
     * @param name label prefixed to subsequent messages
     */
    public void setTaskName(String name) {title = name + " progress";}

    private String message(Snapshot s) {
        return String.format("%s: %d/%d (%.2f%%), %.2f s, failed=%d, cancelled=%d",
                title, s.completed(), s.total(), s.progress() * 100,
                s.elapsed().toMillis() / 1000.0, s.failed(), s.cancelled());
    }

    /**
     * Logs one immediate snapshot without enabling periodic reporting.
     */
    public void outputProgressReport() {LOG.info(message(snapshot()));}

    /**
     * Observable progress and message source. Listeners run synchronously on
     * the reporting thread and should return promptly. Treat this as read-only.
     */
    public final class ProgressReporter extends InfoTask<Void> implements Runnable {
        /**
         * Monotonic timestamp of the last message update, or zero before the first. Accessed under the reporter
         * monitor.
         */
        private long lastMessage;

        /**
         * Last successfully processed snapshot. Used under the reporter monitor to skip unchanged samples.
         */
        private Snapshot lastSample;

        /**
         * Creates a standalone reporter. Prefer the shared {@link ThreadPoolExecutorWithProgress#progressReporter()} instance.
         */
        public ProgressReporter() {}

        /**
         * Publishes one sample on the calling thread.
         */
        @Override
        public synchronized void run() {
            Snapshot sample = snapshot();
            try {
                if (sample.equals(lastSample) && !isTerminated()) return;
                updateProgress(sample.progress());
                long now = System.nanoTime();
                if (lastMessage == 0 || now - lastMessage >= TimeUnit.SECONDS.toNanos(30)
                        || sample.completed() == sample.total() || isTerminated()) {
                    updateMessage(message(sample));
                    lastMessage = now;
                }
                lastSample = sample;
            } catch (RuntimeException ex) {
                LOG.warn("Progress listener failed", ex);
            }
        }
    }

    /**
     * Enables sampling with a 250 ms delay between updates until termination.
     * Messages are normally throttled to 30 seconds. Final delivery is asynchronous
     * and may occur after awaitTermination returns. A first call after termination
     * starts no sampler. Use {@link #snapshot()} for an immediate final result.
     *
     * @return the shared reporter for this pool
     */
    public ProgressReporter progressReporter() {
        synchronized (lock) {
            if (timer == null && !workersStopped) {
                timer = Executors.newSingleThreadScheduledExecutor(
                        Thread.ofPlatform().daemon().name("pool-progress").factory());
                timer.scheduleWithFixedDelay(reporter, 250, 250, TimeUnit.MILLISECONDS);
            }
            return reporter;
        }
    }

    // shutdownNow may terminate workers before it returns the drained queue.
    // Publish only after the drained tasks have also been accounted for.
    private void finishReportingIfReady() {
        if (workersStopped && timer != null && !timer.isShutdown()
                && submitted == succeeded + failed + cancelled) {
            timer.execute(reporter);
            timer.shutdown();
        }
    }

    @Override
    protected void terminated() {
        synchronized (lock) {
            workersStopped = true;
            finishReportingIfReady();
        }
        super.terminated();
    }
}
