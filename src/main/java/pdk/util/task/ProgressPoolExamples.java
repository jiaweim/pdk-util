package pdk.util.task;

import pdk.util.InfoTask;

import java.beans.PropertyChangeListener;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.*;

import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static java.util.concurrent.TimeUnit.SECONDS;
import static pdk.util.task.ThreadPoolExecutorWithProgress.newFixedThreadPool;

/**
 * 在 pdk-core 的 JDK 25 类路径下运行 main。每个示例使用独立的线程池。
 */
public class ProgressPoolExamples {

    static void main() throws Throwable {
        monitor();
        batches();
        cancelAndRemove();
        failFast(false);
        failFast(true);
    }

    static final class Scan extends InfoTask<Void> implements Callable<Integer> {
        @Override
        public Integer call() throws InterruptedException {
            for (int i = 1; i <= 10; i++) {
                Thread.sleep(80);
                updateProgress(i, 10);
            }
            return 10;
        }
    }

    static void print(ThreadPoolExecutorWithProgress pool) {
        var s = pool.snapshot();
        System.out.printf("进度 %.1f%% | 已结束 %d/%d | 已提交 %d | 运行 %d | 排队 %d | 成功 %d | 失败 %d | 取消 %d | %d ms%n",
                100 * s.progress(), s.completed(), s.total(), s.submitted(), s.running(),
                s.queued(), s.succeeded(), s.failed(), s.cancelled(), s.elapsed().toMillis());
    }

    static void monitor() throws Throwable {
        try (var pool = newFixedThreadPool(2)) {
            pool.setTaskName("Spectrum search");
            pool.setTaskCount(4);
            var reporter = pool.progressReporter();
            PropertyChangeListener progress = e ->
                    System.out.printf("监听 %.1f%%%n", ((Number) e.getNewValue()).doubleValue() * 100);
            PropertyChangeListener message = e -> System.out.println(e.getNewValue());
            reporter.addProgressListener(progress);
            reporter.addMessageListener(message);
            try {
                Future<Integer> scan = pool.submit(new Scan());
                Future<?> plain = pool.submit(() -> {
                    System.out.println("准备数据");
                });
                Future<String> label = pool.submit(() -> {
                }, "OK");
                pool.execute(() -> System.out.println("无返回值任务"));
                pool.shutdown();
                while (!pool.awaitTerminationWithExceptions(200, MILLISECONDS)) print(pool);
                print(pool);
                plain.get();
                System.out.println("结果 " + scan.get() + ", " + label.get());
                System.out.println("直接查询 " + pool.getProgress());
                pool.outputProgressReport(); // 使用项目的 SLF4J 日志配置
                reporter.run(); // 主动采样，属性未变化时不一定产生新事件
                System.out.println("最后采样 " + reporter.getProgress() + " / " + reporter.getMessage());
            } finally {
                reporter.removeProgressListener(progress);
                reporter.removeMessageListener(message);
            }
        }
    }

    static void batches() throws Exception {
        try (var pool = newFixedThreadPool(2)) {
            for (int expected : new int[]{2, 0}) {
                pool.setTaskCount(expected); // 0 表示动态总数
                List<Callable<Integer>> jobs = List.of(() -> 1, () -> 2);
                for (var future : pool.invokeAll(jobs)) System.out.println(future.get());
                print(pool);
            }
        }
    }

    static void cancelAndRemove() throws Exception {
        try (var pool = newFixedThreadPool(1)) {
            var started = new CountDownLatch(1);
            var gate = new CountDownLatch(1);
            try {
                pool.submit(() -> {
                    started.countDown();
                    try {
                        gate.await(5, SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                });
                if (!started.await(2, SECONDS)) throw new TimeoutException();
                Runnable command = () -> {
                };
                pool.execute(command);
                System.out.println("移除 execute 任务 " + pool.remove(command));
                var queued = pool.submit(() -> 1);
                System.out.println("移除 submit 任务 " + pool.remove((Runnable) queued));
                var cancelled = pool.submit(() -> 2);
                cancelled.cancel(false);
                pool.purge();
                var pending = pool.submit(() -> 3);
                var drained = pool.shutdownNow();
                System.out.println("清出队列 " + drained.size() + "，已取消 " + pending.isCancelled());
            } finally {
                gate.countDown();
            }
            if (!pool.awaitTermination(2, SECONDS)) throw new TimeoutException();
            print(pool);
        }
    }

    static final class Captured implements Runnable, ExceptionCapturer {

        private IOException problem;

        public void run() {problem = new IOException("模拟自行记录的异常");}

        public boolean hasException() {return problem != null;}

        public Throwable getException() {return problem;}
    }

    static void failFast(boolean captured) throws Throwable {
        try (var pool = newFixedThreadPool(1)) {
            Future<?> bad = captured ? pool.submit(new Captured())
                    : pool.submit((Callable<Void>) () -> {
                throw new IOException("模拟读取失败");
            });
            pool.shutdown();
            try {
                bad.get();
            } catch (ExecutionException e) {
                System.out.println("单任务异常 " + e.getCause());
            }
            try {
                if (!pool.awaitTerminationWithExceptions(2, SECONDS)) throw new TimeoutException();
            } catch (IOException e) {
                System.out.println("线程池首个异常 " + e);
            }
            if (pool.hasThrownData()) System.out.println(pool.getThrownData());
            print(pool);
        }
    }
}
