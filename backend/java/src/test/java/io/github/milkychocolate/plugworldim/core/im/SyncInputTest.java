package io.github.milkychocolate.plugworldim.core.im;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** Standalone regression checks; run without Spring or a database. */
public final class SyncInputTest {
    private static int checks;
    private static String normalize(String input) throws IOException {
        return new String(new SyncInput(new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)))
                .normalized(), StandardCharsets.UTF_8);
    }
    private static void equal(String input, String expected) throws IOException {
        String actual = normalize(input);
        if (!expected.equals(actual)) throw new AssertionError(input + " -> " + actual);
        checks++;
    }
    private static void invalid(String input) throws IOException {
        try { normalize(input); }
        catch (SyncInput.InvalidSyncInput expected) { checks++; return; }
        throw new AssertionError("Expected invalid numeric input or oversized buffer");
    }
    public static void main(String[] args) throws Exception {
        equal("0", "0");
        equal("-0e999", "0");
        equal("-42", "-1");
        equal("1.5", "0.5");
        equal("1200e-2", "12");
        equal("12e2", "1200");
        equal("100e-3", "0.5");
        equal("1e999999999999999999999", "9223372036854775807");
        equal("1e-999999999999999999999", "0.5");
        equal("9223372036854775808", "9223372036854775807");
        equal("9223372036854775806", "9223372036854775806");
        equal("{\"text\":\"中文 123 \\\" 4\",\"limit\":1e2}",
              "{\"text\":\"中文 123 \\\" 4\",\"limit\":100}");
        equal(" \n\t 1 \r\n", " 1 ");
        equal("1" + "0".repeat(100000), "9223372036854775807");
        invalid("01"); invalid("-"); invalid("1."); invalid("1e+"); invalid("1.2.3");
        invalid("1e2e3"); invalid("1e2.3"); invalid("0e1e2"); invalid("1e2true");
        equal("[1e2,2e1]", "[100,20]");
        equal("{\"limit\":1e2}", "{\"limit\":100}");
        invalid("\"" + "x".repeat(65536) + "\"");
        InputStream broken = new InputStream() {
            @Override public int read() throws IOException { throw new IOException("test read failure"); }
        };
        try { new SyncInput(broken).normalized(); throw new AssertionError("Swallowed I/O failure"); }
        catch (IOException expected) { checks++; }
        System.out.println("SyncInput checks passed: " + checks);
    }
}
