package pdk.util.task;

/**
 * For use with Runnable implementations and ThreadPoolExecutorWithExceptions,
 * to allow throwing checked exceptions and then seeing them in the
 * ThreadPoolExecutorWithExceptions to trigger thread pool shutdown.*
 *
 * @author Jiawei Mao
 * @version 1.0.0
 * @since 22 Dec 2026, 10:53 AM
 */
public interface ExceptionCapturer {
    /**
     * @return true if exception has been thrown
     */
    boolean hasException();

    /**
     * @return thrown exception
     */
    Throwable getException();
}
