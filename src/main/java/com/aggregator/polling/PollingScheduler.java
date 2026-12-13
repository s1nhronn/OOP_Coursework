package com.aggregator.polling;

import com.aggregator.config.AggregatorProperties;
import com.aggregator.model.PollTask;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

@Component
public class PollingScheduler {

    private static final Logger log = LoggerFactory.getLogger(PollingScheduler.class);

    private static final long MIN_CANCEL_GRACE_NANOS = TimeUnit.MILLISECONDS.toNanos(200);
    private static final long MAX_CANCEL_GRACE_NANOS = TimeUnit.SECONDS.toNanos(2);

    private final ExecutorService workerExecutor;
    private final ScheduledExecutorService timerExecutor;
    private final Duration shutdownAwaitTimeout;

    private final ReentrantLock lifecycleLock = new ReentrantLock();
    private final AtomicReference<Session> activeSession = new AtomicReference<>();

    @Autowired
    public PollingScheduler(
            @Qualifier("pollingWorkerExecutor") ExecutorService workerExecutor,
            @Qualifier("pollingTimerExecutor") ScheduledExecutorService timerExecutor,
            AggregatorProperties properties) {
        this(
                workerExecutor,
                timerExecutor,
                Objects.requireNonNull(properties, "properties must not be null")
                        .polling()
                        .shutdownAwaitTimeout());
    }

    PollingScheduler(
            ExecutorService workerExecutor,
            ScheduledExecutorService timerExecutor,
            Duration shutdownAwaitTimeout) {
        this.workerExecutor = Objects.requireNonNull(workerExecutor, "workerExecutor must not be null");
        this.timerExecutor = Objects.requireNonNull(timerExecutor, "timerExecutor must not be null");
        this.shutdownAwaitTimeout = Objects.requireNonNull(shutdownAwaitTimeout, "shutdownAwaitTimeout must not be null");
        if (shutdownAwaitTimeout.isNegative() || shutdownAwaitTimeout.isZero()) {
            throw new IllegalArgumentException("shutdownAwaitTimeout must be positive");
        }
    }

    public void start(List<PollTask> tasks, int maxConcurrency, Duration interval, PollTaskExecutor taskExecutor)
            throws PollingAlreadyRunningException {
        Objects.requireNonNull(tasks, "tasks must not be null");
        Objects.requireNonNull(interval, "interval must not be null");
        Objects.requireNonNull(taskExecutor, "taskExecutor must not be null");
        if (tasks.isEmpty()) {
            throw new IllegalArgumentException("tasks must not be empty");
        }
        if (maxConcurrency < 1) {
            throw new IllegalArgumentException("maxConcurrency must be >= 1");
        }
        if (interval.isNegative() || interval.isZero()) {
            throw new IllegalArgumentException("interval must be positive");
        }

        lifecycleLock.lock();
        try {
            Session session = new Session(List.copyOf(tasks), maxConcurrency, interval, taskExecutor);
            if (!activeSession.compareAndSet(null, session)) {
                throw new PollingAlreadyRunningException("Polling is already running");
            }
            try {
                session.start();
            } catch (Throwable t) {
                activeSession.compareAndSet(session, null);
                throw t;
            }
        } finally {
            lifecycleLock.unlock();
        }
    }

    public boolean stop() {
        lifecycleLock.lock();
        try {
            Session session = activeSession.get();
            if (session == null) {
                return false;
            }
            session.stopAndAwait(shutdownAwaitTimeout);
            return true;
        } finally {
            lifecycleLock.unlock();
        }
    }

    public boolean isRunning() {
        return activeSession.get() != null;
    }

    boolean isStopping() {
        Session session = activeSession.get();
        return session != null && !session.isActive();
    }

    @PreDestroy
    public void shutdown() {
        stop();
    }

    private final class Session {

        private final List<PollTask> initialTasks;
        private final int maxConcurrency;
        private final Duration interval;
        private final PollTaskExecutor taskExecutor;

        private final ReentrantLock lock = new ReentrantLock();
        private final Condition drained = lock.newCondition();

        private volatile boolean active = true;
        private int inFlight = 0;
        private final Deque<PollTask> readyQueue = new ArrayDeque<>();
        private final Set<ScheduledFuture<?>> pendingTimers = new HashSet<>();
        private final Set<Future<?>> runningFutures = new HashSet<>();

        private Session(
                List<PollTask> initialTasks,
                int maxConcurrency,
                Duration interval,
                PollTaskExecutor taskExecutor) {
            this.initialTasks = initialTasks;
            this.maxConcurrency = maxConcurrency;
            this.interval = interval;
            this.taskExecutor = taskExecutor;
        }

        boolean isActive() {
            return active;
        }

        void start() {
            lock.lock();
            try {
                readyQueue.addAll(initialTasks);
                dispatchAvailableLocked();
            } finally {
                lock.unlock();
            }
        }

        private void dispatchAvailableLocked() {
            while (active && inFlight < maxConcurrency && !readyQueue.isEmpty()) {
                PollTask task = readyQueue.pollFirst();
                inFlight++;
                AtomicReference<Future<?>> futureRef = new AtomicReference<>();
                try {
                    Future<?> future = workerExecutor.submit(() -> runTask(task, futureRef));
                    futureRef.set(future);
                    runningFutures.add(future);
                } catch (RejectedExecutionException e) {
                    inFlight--;
                    log.error("Worker executor rejected polling task {} ({})",
                            task.sourceName(), task.formattedParams(), e);
                    if (!active && inFlight == 0) {
                        activeSession.compareAndSet(this, null);
                        drained.signalAll();
                    }
                }
            }
        }

        private void runTask(PollTask task, AtomicReference<Future<?>> futureRef) {
            try {
                taskExecutor.execute(task);
            } catch (Throwable t) {
                log.error("Unexpected error executing polling task {} ({})",
                        task.sourceName(), task.formattedParams(), t);
            } finally {
                onTaskCompleted(task, futureRef);
            }
        }

        private void onTaskCompleted(PollTask task, AtomicReference<Future<?>> futureRef) {
            lock.lock();
            try {
                Future<?> self = futureRef.get();
                if (self != null) {
                    runningFutures.remove(self);
                }
                inFlight--;
                if (active) {
                    scheduleCooldownLocked(task);
                    dispatchAvailableLocked();
                } else if (inFlight == 0) {
                    activeSession.compareAndSet(this, null);
                    drained.signalAll();
                }
            } finally {
                lock.unlock();
            }
        }

        private void scheduleCooldownLocked(PollTask task) {
            AtomicReference<ScheduledFuture<?>> timerRef = new AtomicReference<>();
            try {
                ScheduledFuture<?> future = timerExecutor.schedule(
                        () -> onCooldownElapsed(task, timerRef),
                        interval.toNanos(),
                        TimeUnit.NANOSECONDS);
                timerRef.set(future);
                pendingTimers.add(future);
            } catch (RejectedExecutionException e) {
                log.warn("Timer executor rejected cooldown for polling task {} ({})",
                        task.sourceName(), task.formattedParams(), e);
            }
        }

        private void onCooldownElapsed(PollTask task, AtomicReference<ScheduledFuture<?>> timerRef) {
            lock.lock();
            try {
                ScheduledFuture<?> self = timerRef.get();
                if (self != null) {
                    pendingTimers.remove(self);
                }
                if (!active) {
                    return;
                }
                readyQueue.addLast(task);
                dispatchAvailableLocked();
            } finally {
                lock.unlock();
            }
        }

        void stopAndAwait(Duration awaitTimeout) {
            boolean interrupted = false;
            lock.lock();
            try {
                active = false;
                readyQueue.clear();
                for (ScheduledFuture<?> timer : pendingTimers) {
                    timer.cancel(false);
                }
                pendingTimers.clear();

                interrupted = awaitDrainedLocked(awaitTimeout.toNanos());

                if (inFlight > 0) {
                    log.warn("Graceful polling stop timed out with {} in-flight task(s); interrupting remaining tasks",
                            inFlight);
                    List<Future<?>> remaining = List.copyOf(runningFutures);
                    for (Future<?> running : remaining) {
                        running.cancel(true);
                    }
                    long cancelGraceNanos = Math.min(
                            MAX_CANCEL_GRACE_NANOS,
                            Math.max(MIN_CANCEL_GRACE_NANOS, awaitTimeout.toNanos()));
                    interrupted |= awaitDrainedLocked(cancelGraceNanos);
                    if (inFlight > 0) {
                        log.warn("Polling stop finished with {} task(s) still unwinding after interruption", inFlight);
                    }
                }

                if (inFlight == 0) {
                    activeSession.compareAndSet(this, null);
                }
            } finally {
                lock.unlock();
                if (interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
        }

        private boolean awaitDrainedLocked(long timeoutNanos) {
            boolean interrupted = false;
            long remaining = timeoutNanos;
            while (inFlight > 0 && remaining > 0) {
                try {
                    remaining = drained.awaitNanos(remaining);
                } catch (InterruptedException e) {
                    interrupted = true;
                    break;
                }
            }
            return interrupted;
        }
    }
}
