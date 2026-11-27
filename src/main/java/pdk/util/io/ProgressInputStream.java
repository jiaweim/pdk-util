package pdk.util.io;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import static java.util.Objects.requireNonNull;

/**
 * An InputStream that tracks the number of bytes read.
 *
 * @author Jiawei Mao
 * @version 1.0.0
 * @since 21 Jun 2024, 4:47 PM
 */
public class ProgressInputStream extends FilterInputStream {

    /**
     * Total number of bytes read or skipped.
     */
    private long bytesRead;
    /**
     * Total size of the input stream, or -1 if unknown.
     */
    private final long maximum;
    /**
     * Number of bytes read when mark() was called.
     */
    private long mark = -1;

    /**
     * Creates a progress-monitoring input stream with unknown size.
     *
     * @param in the input stream to monitor
     */
    public ProgressInputStream(InputStream in) {
        this(in, -1);
    }

    /**
     * Creates a progress-monitoring input stream.
     *
     * @param in      the input stream to monitor
     * @param maximum total size of the input stream, or -1 if unknown
     */
    public ProgressInputStream(InputStream in, long maximum) {
        super(requireNonNull(in, "InputStream must not be null"));

        if (maximum < -1) {
            throw new IllegalArgumentException("Maximum must be -1 or non-negative");
        }

        this.maximum = maximum;
    }

    /**
     * Creates a progress-monitoring input stream from a file.
     *
     * @param file file path to the file to read.
     */
    public ProgressInputStream(Path file) throws IOException {
        super(Files.newInputStream(requireNonNull(file)));
        this.maximum = Files.size(file);
    }

    /**
     * Returns the total size of the input stream.
     *
     * @return total size, or -1 if unknown
     */
    public long getMaximum() {
        return maximum;
    }

    /**
     * Returns the number of bytes read or skipped.
     *
     * @return number of bytes processed
     */
    public long getProgress() {
        return bytesRead;
    }

    /**
     * Returns the progress percentage.
     *
     * @return percentage, or {@link Double#NaN} if the total size is unknown
     */
    public double getProgressPercentage() {
        if (maximum < 0) {
            return Double.NaN;
        }

        if (maximum == 0) {
            return 100.0;
        }

        return (double) bytesRead / maximum * 100.0;
    }

    @Override
    public int read() throws IOException {
        int result = in.read();
        if (result != -1) {
            bytesRead++;
        }
        return result;
    }

    @Override
    public int read(byte[] b, int off, int len) throws IOException {
        int result = in.read(b, off, len);
        if (result != -1) {
            bytesRead += result;
        }
        return result;
    }

    @Override
    public long skip(long n) throws IOException {
        long result = in.skip(n);
        bytesRead += result;
        return result;
    }

    @Override
    public synchronized void mark(int readlimit) {
        in.mark(readlimit);
        mark = bytesRead;
    }

    @Override
    public synchronized void reset() throws IOException {
        if (!in.markSupported()) {
            throw new IOException("Mark not supported");
        }
        if (mark == -1) {
            throw new IOException("Mark not set");
        }
        in.reset();
        bytesRead = mark;
    }
}
