package com.aggregator.polling;

import com.aggregator.model.FetchOptions;
import com.aggregator.model.PollTask;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

class PollingSchedulerTest {

    private ExecutorService workerExecutor;
    private ScheduledExecutorService timerExecutor;
    private PollingScheduler scheduler;

    @BeforeEach
    void setUp() {
        workerExecutor = Executors.newFixedThreadPool(8);
        timerExecutor = Executors.newSingleThreadScheduledExecutor();
        scheduler = new PollingScheduler(workerExecutor, timerExecutor, Duration.ofSeconds(5));
    }

    @AfterEach
    void tearDown() {
        if (scheduler != null) {
            scheduler.stop();
        }
        timerExecutor.shutdownNow();
        workerExecutor.shutdownNow();
    }

    @Test
    void enforcesMaxConcurrencyLimitWhenTasksExceedN() throws Exception {
        List<PollTask> tasks = List.of(
                task("api", "1"), task("api", "2"), task("api", "3"),
                task("api", "4"), task("api", "5"), task("api", "6"));

        int limitN = 2;
        AtomicInteger activeCount = new AtomicInteger(0);
        AtomicInteger maxObserved = new AtomicInteger(0);
        AtomicInteger startedCount = new AtomicInteger(0);
        AtomicInteger completedCount = new AtomicInteger(0);

        CountDownLatch firstBatchEntered = new CountDownLatch(limitN);
        CountDownLatch releaseFirstBatch = new CountDownLatch(1);

        scheduler.start(tasks, limitN, Duration.ofSeconds(5), t -> {
            int current = activeCount.incrementAndGet();
            maxObserved.accumulateAndGet(current, Math::max);
            int runNum = startedCount.incrementAndGet();
            try {
                if (runNum <= limitN) {
                    firstBatchEntered.countDown();
                    releaseFirstBatch.await(5, TimeUnit.SECONDS);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                activeCount.decrementAndGet();
                completedCount.incrementAndGet();
            }
        });

        assertThat(firstBatchEntered.await(5, TimeUnit.SECONDS)).isTrue();
        // Verify that while the first 2 slots are occupied, no 3rd task starts
        await().during(Duration.ofMillis(80))
                .atMost(Duration.ofMillis(300))
                .untilAsserted(() -> {
                    assertThat(startedCount.get()).isEqualTo(limitN);
                    assertThat(maxObserved.get()).isEqualTo(limitN);
                });

        releaseFirstBatch.countDown();

        await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(completedCount.get()).isGreaterThanOrEqualTo(tasks.size()));

        scheduler.stop();
        assertThat(maxObserved.get()).isLessThanOrEqualTo(limitN);
    }

    @Test
    void enforcesCooldownIntervalStrictlyAfterTaskCompletion() throws Exception {
        PollTask singleTask = task("open-meteo", "moscow");
        Duration interval = Duration.ofMillis(150);

        AtomicInteger runCounter = new AtomicInteger(0);
        AtomicLong firstStartNanos = new AtomicLong();
        AtomicLong firstEndNanos = new AtomicLong();
        AtomicLong secondStartNanos = new AtomicLong();

        CountDownLatch firstEntered = new CountDownLatch(1);
        CountDownLatch releaseFirstRun = new CountDownLatch(1);
        CountDownLatch secondStarted = new CountDownLatch(1);

        ScheduledExecutorService helperTimer = Executors.newSingleThreadScheduledExecutor();
        try {
            scheduler.start(List.of(singleTask), 1, interval, t -> {
                int run = runCounter.incrementAndGet();
                if (run == 1) {
                    firstStartNanos.set(System.nanoTime());
                    firstEntered.countDown();
                    try {
                        releaseFirstRun.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    firstEndNanos.set(System.nanoTime());
                } else if (run == 2) {
                    secondStartNanos.set(System.nanoTime());
                    secondStarted.countDown();
                }
            });

            assertThat(firstEntered.await(5, TimeUnit.SECONDS)).isTrue();
            // Hold run #1 for 80ms via scheduled latch release (no bare Thread.sleep)
            helperTimer.schedule(releaseFirstRun::countDown, 80, TimeUnit.MILLISECONDS);

            assertThat(secondStarted.await(5, TimeUnit.SECONDS)).isTrue();
            scheduler.stop();

            long delayAfterCompletionMs = TimeUnit.NANOSECONDS.toMillis(secondStartNanos.get() - firstEndNanos.get());
            long delayAfterStartMs = TimeUnit.NANOSECONDS.toMillis(secondStartNanos.get() - firstStartNanos.get());

            assertThat(delayAfterCompletionMs).isGreaterThanOrEqualTo(140L);
            assertThat(delayAfterStartMs).isGreaterThanOrEqualTo(210L);
        } finally {
            helperTimer.shutdownNow();
        }
    }

    @Test
    void taskExceptionDoesNotCrashSchedulerOrCancelFutureRuns() throws Exception {
        PollTask singleTask = task("usgs-earthquake", "4.0");
        AtomicInteger runs = new AtomicInteger(0);
        CountDownLatch secondRunCompleted = new CountDownLatch(1);

        scheduler.start(List.of(singleTask), 1, Duration.ofMillis(40), t -> {
            int run = runs.incrementAndGet();
            if (run == 1) {
                throw new IllegalStateException("simulated failure");
            }
            if (run == 2) {
                secondRunCompleted.countDown();
            }
        });

        assertThat(secondRunCompleted.await(5, TimeUnit.SECONDS)).isTrue();
        scheduler.stop();
        assertThat(runs.get()).isGreaterThanOrEqualTo(2);
    }

    @Test
    void stopWaitsForInFlightTaskPreventsReschedulingAndAllowsCleanRestart() throws Exception {
        PollTask singleTask = task("hacker-news", "java");
        AtomicInteger firstSessionRuns = new AtomicInteger(0);
        CountDownLatch taskStarted = new CountDownLatch(1);
        CountDownLatch allowFinish = new CountDownLatch(1);

        scheduler.start(List.of(singleTask), 1, Duration.ofMillis(30), t -> {
            firstSessionRuns.incrementAndGet();
            taskStarted.countDown();
            try {
                allowFinish.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });

        assertThat(taskStarted.await(5, TimeUnit.SECONDS)).isTrue();

        try (ExecutorService stopper = Executors.newSingleThreadExecutor()) {
            Future<Boolean> stopFuture = stopper.submit(scheduler::stop);

            // Wait until stop() has flipped active=false while the worker is still blocked in-flight
            await().atMost(Duration.ofSeconds(5)).until(scheduler::isStopping);
            // isRunning() must remain true while in-flight tasks are still draining
            assertThat(scheduler.isRunning()).isTrue();

            // Release the in-flight task so it executes its finally block concurrently with stop()
            allowFinish.countDown();
            assertThat(stopFuture.get(5, TimeUnit.SECONDS)).isTrue();
            assertThat(scheduler.isRunning()).isFalse();
        }

        // Verify finally did NOT reschedule the task after stop()
        await().during(Duration.ofMillis(120))
                .atMost(Duration.ofMillis(400))
                .untilAsserted(() -> assertThat(firstSessionRuns.get()).isEqualTo(1));

        // Verify clean restart with new parameters
        CountDownLatch restartedRan = new CountDownLatch(1);
        scheduler.start(List.of(task("open-meteo", "berlin")), 2, Duration.ofMillis(100),
                t -> restartedRan.countDown());
        assertThat(restartedRan.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(scheduler.isRunning()).isTrue();
        assertThat(scheduler.stop()).isTrue();
        assertThat(scheduler.stop()).isFalse();
    }

    @Test
    void stopInterruptsStuckTaskAfterShutdownAwaitTimeout() throws Exception {
        PollingScheduler shortTimeoutScheduler = new PollingScheduler(
                workerExecutor, timerExecutor, Duration.ofMillis(120));

        CountDownLatch stuckStarted = new CountDownLatch(1);
        CountDownLatch neverReleased = new CountDownLatch(1);
        AtomicBoolean interrupted = new AtomicBoolean(false);

        shortTimeoutScheduler.start(List.of(task("open-meteo", "stuck")), 1, Duration.ofSeconds(5), t -> {
            stuckStarted.countDown();
            try {
                neverReleased.await();
            } catch (InterruptedException e) {
                interrupted.set(true);
                Thread.currentThread().interrupt();
            }
        });

        assertThat(stuckStarted.await(5, TimeUnit.SECONDS)).isTrue();

        assertThat(shortTimeoutScheduler.stop()).isTrue();
        assertThat(interrupted.get()).isTrue();
        assertThat(shortTimeoutScheduler.isRunning()).isFalse();
    }

    @Test
    void stopTimeoutKeepsSessionRunningUntilUninterruptibleTaskFinishes() throws Exception {
        PollingScheduler shortTimeoutScheduler = new PollingScheduler(
                workerExecutor, timerExecutor, Duration.ofMillis(50));

        CountDownLatch taskEntered = new CountDownLatch(1);
        CountDownLatch releaseUnwinding = new CountDownLatch(1);
        AtomicBoolean sawInterrupt = new AtomicBoolean(false);

        shortTimeoutScheduler.start(List.of(task("open-meteo", "uninterruptible")), 1, Duration.ofSeconds(5), t -> {
            taskEntered.countDown();
            while (true) {
                try {
                    if (releaseUnwinding.await(5, TimeUnit.SECONDS)) {
                        break;
                    }
                } catch (InterruptedException e) {
                    sawInterrupt.set(true);
                }
            }
        });

        assertThat(taskEntered.await(5, TimeUnit.SECONDS)).isTrue();

        assertThat(shortTimeoutScheduler.stop()).isTrue();
        assertThat(sawInterrupt.get()).isTrue();
        // Task is still unwinding after grace timeout -> session must stay busy and reject new start()
        assertThat(shortTimeoutScheduler.isRunning()).isTrue();
        assertThatThrownBy(() -> shortTimeoutScheduler.start(
                List.of(task("open-meteo", "second")), 1, Duration.ofSeconds(5), t -> {}))
                .isInstanceOf(PollingAlreadyRunningException.class);

        releaseUnwinding.countDown();
        await().atMost(Duration.ofSeconds(5)).until(() -> !shortTimeoutScheduler.isRunning());

        // Once the last unwinding task exits onTaskCompleted(), starting a new session succeeds cleanly
        CountDownLatch nextStarted = new CountDownLatch(1);
        shortTimeoutScheduler.start(
                List.of(task("open-meteo", "fresh")), 1, Duration.ofSeconds(5), t -> nextStarted.countDown());
        assertThat(nextStarted.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(shortTimeoutScheduler.stop()).isTrue();
        assertThat(shortTimeoutScheduler.isRunning()).isFalse();
    }

    @Test
    void startWhileRunningThrowsPollingAlreadyRunningException() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        scheduler.start(List.of(task("open-meteo", "moscow")), 1, Duration.ofSeconds(5), t -> started.countDown());
        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();

        assertThatThrownBy(() -> scheduler.start(
                List.of(task("open-meteo", "berlin")), 1, Duration.ofSeconds(5), t -> {}))
                .isInstanceOf(PollingAlreadyRunningException.class);
    }

    private static PollTask task(String source, String id) {
        return new PollTask(source, Map.of("id", id), FetchOptions.defaults());
    }
}
