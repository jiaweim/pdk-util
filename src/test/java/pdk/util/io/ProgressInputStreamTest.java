package pdk.util.io;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 *
 *
 * @author Jiawei Mao
 * @version 1.0.0
 * @since 27 Nov 2026, 10:47 AM
 */
class ProgressInputStreamTest {

    @TempDir
    Path tempDir;

    private static final byte[] DATA = {10, 20, 30, 40, 50};

    @Test
    void testConstructorWithUnknownSize() {
        try (ProgressInputStream in =
                     new ProgressInputStream(new ByteArrayInputStream(DATA))) {

            assertEquals(-1, in.getMaximum());
            assertEquals(0, in.getProgress());
            assertTrue(Double.isNaN(in.getProgressPercentage()));
        } catch (IOException e) {
            fail(e);
        }
    }

    @Test
    void testConstructorWithMaximum() {
        try (ProgressInputStream in =
                     new ProgressInputStream(new ByteArrayInputStream(DATA), DATA.length)) {

            assertEquals(DATA.length, in.getMaximum());
            assertEquals(0, in.getProgress());
            assertEquals(0.0, in.getProgressPercentage());
        } catch (IOException e) {
            fail(e);
        }
    }

    @Test
    void testConstructorWithNegativeMaximum() {
        assertThrows(IllegalArgumentException.class,
                () -> new ProgressInputStream(new ByteArrayInputStream(DATA), -2));
    }

    @Test
    void testConstructorWithNullInputStream() {
        assertThrows(NullPointerException.class,
                () -> new ProgressInputStream((InputStream) null));
    }

    @Test
    void testConstructorWithFile() throws IOException {
        Path file = tempDir.resolve("test.dat");
        Files.write(file, DATA);

        try (ProgressInputStream in = new ProgressInputStream(file)) {
            assertEquals(DATA.length, in.getMaximum());
            assertEquals(0, in.getProgress());

            assertEquals(DATA[0] & 0xFF, in.read());
            assertEquals(1, in.getProgress());
        }
    }

    @Test
    void testConstructorWithNullPath() {
        assertThrows(NullPointerException.class,
                () -> new ProgressInputStream((Path) null));
    }

    @Test
    void testReadSingleByte() throws IOException {
        try (ProgressInputStream in =
                     new ProgressInputStream(new ByteArrayInputStream(DATA), DATA.length)) {

            for (int i = 0; i < DATA.length; i++) {
                assertEquals(DATA[i] & 0xFF, in.read());
                assertEquals(i + 1, in.getProgress());
            }

            // EOF must not increase the counter.
            assertEquals(-1, in.read());
            assertEquals(DATA.length, in.getProgress());
        }
    }

    @Test
    void testReadByteArray() throws IOException {
        try (ProgressInputStream in =
                     new ProgressInputStream(new ByteArrayInputStream(DATA), DATA.length)) {

            byte[] buffer = new byte[3];

            assertEquals(3, in.read(buffer));
            assertArrayEquals(new byte[]{10, 20, 30}, buffer);
            assertEquals(3, in.getProgress());

            assertEquals(2, in.read(buffer));
            assertArrayEquals(new byte[]{40, 50, 30}, buffer);
            assertEquals(5, in.getProgress());

            assertEquals(-1, in.read(buffer));
            assertEquals(5, in.getProgress());
        }
    }

    @Test
    void testReadByteArrayWithOffsetAndLength() throws IOException {
        try (ProgressInputStream in =
                     new ProgressInputStream(new ByteArrayInputStream(DATA), DATA.length)) {

            byte[] buffer = new byte[6];

            assertEquals(3, in.read(buffer, 1, 3));
            assertArrayEquals(
                    new byte[]{0, 10, 20, 30, 0, 0}, buffer);

            assertEquals(3, in.getProgress());
        }
    }

    @Test
    void testReadZeroLength() throws IOException {
        try (ProgressInputStream in =
                     new ProgressInputStream(new ByteArrayInputStream(DATA), DATA.length)) {

            byte[] buffer = new byte[5];

            assertEquals(0, in.read(buffer, 0, 0));
            assertEquals(0, in.getProgress());
        }
    }

    @Test
    void testSkip() throws IOException {
        try (ProgressInputStream in =
                     new ProgressInputStream(new ByteArrayInputStream(DATA), DATA.length)) {

            assertEquals(2, in.skip(2));
            assertEquals(2, in.getProgress());

            assertEquals(30, in.read());
            assertEquals(3, in.getProgress());

            assertEquals(2, in.skip(100));
            assertEquals(5, in.getProgress());

            assertEquals(0, in.skip(1));
            assertEquals(5, in.getProgress());
        }
    }

    @Test
    void testSkipNegativeValue() throws IOException {
        try (ProgressInputStream in =
                     new ProgressInputStream(new ByteArrayInputStream(DATA), DATA.length)) {

            assertEquals(0, in.skip(-1));
            assertEquals(0, in.getProgress());
        }
    }

    @Test
    void testProgressPercentage() throws IOException {
        try (ProgressInputStream in =
                     new ProgressInputStream(new ByteArrayInputStream(DATA), DATA.length)) {

            assertEquals(0.0, in.getProgressPercentage());

            in.read();
            assertEquals(20.0, in.getProgressPercentage());

            in.skip(2);
            assertEquals(60.0, in.getProgressPercentage());

            in.read();
            assertEquals(80.0, in.getProgressPercentage());

            in.read();
            assertEquals(100.0, in.getProgressPercentage());
        }
    }

    @Test
    void testProgressPercentageWithZeroMaximum() throws IOException {
        try (ProgressInputStream in =
                     new ProgressInputStream(new ByteArrayInputStream(new byte[0]), 0)) {

            assertEquals(100.0, in.getProgressPercentage());
            assertEquals(-1, in.read());
            assertEquals(100.0, in.getProgressPercentage());
        }
    }

    @Test
    void testProgressPercentageCanExceedOneHundred() throws IOException {
        try (ProgressInputStream in =
                     new ProgressInputStream(new ByteArrayInputStream(DATA), 2)) {

            in.read(new byte[5]);

            assertEquals(5, in.getProgress());
            assertEquals(250.0, in.getProgressPercentage());
        }
    }

    @Test
    void testMarkAndReset() throws IOException {
        try (ProgressInputStream in =
                     new ProgressInputStream(new ByteArrayInputStream(DATA), DATA.length)) {

            assertEquals(10, in.read());
            assertEquals(1, in.getProgress());

            in.mark(DATA.length);

            assertEquals(20, in.read());
            assertEquals(30, in.read());
            assertEquals(3, in.getProgress());

            in.reset();

            assertEquals(1, in.getProgress());
            assertEquals(20, in.read());
            assertEquals(2, in.getProgress());
        }
    }

    @Test
    void testResetWithoutMark() throws IOException {
        try (ProgressInputStream in =
                     new ProgressInputStream(new ByteArrayInputStream(DATA), DATA.length)) {

            IOException exception = assertThrows(IOException.class, in::reset);

            assertEquals("Mark not set", exception.getMessage());
        }
    }

    @Test
    void testResetWhenMarkNotSupported() throws IOException {
        Path file = tempDir.resolve("no-mark.dat");
        Files.write(file, DATA);

        try (ProgressInputStream in = new ProgressInputStream(file)) {
            assertFalse(in.markSupported());

            // mark() is allowed to be a no-op when mark is unsupported.
            in.mark(DATA.length);

            IOException exception = assertThrows(IOException.class, in::reset);

            assertEquals("Mark not supported", exception.getMessage());
        }
    }

    @Test
    void testMarkAgainReplacesPreviousMark() throws IOException {
        try (ProgressInputStream in =
                     new ProgressInputStream(new ByteArrayInputStream(DATA), DATA.length)) {

            in.read();
            in.mark(DATA.length);

            in.read();
            in.read();

            in.mark(DATA.length);

            in.read();
            assertEquals(4, in.getProgress());

            in.reset();

            assertEquals(3, in.getProgress());
            assertEquals(40, in.read());
        }
    }

}