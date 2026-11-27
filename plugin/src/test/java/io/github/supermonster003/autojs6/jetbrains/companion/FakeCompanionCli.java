package io.github.supermonster003.autojs6.jetbrains.companion;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * A stand-in for the command line `autojs6-companion` in the tests (T168): `java -cp <test classes> FakeCompanionCli
 * <scenario dir> <arguments...>`. Plain Java, so that the child process needs nothing but the JDK.
 * <p>
 * The first argument after the scenario directory names the response: `--version`, `inspect`, `deploy` or `build` read
 * the files `version.*`, `inspect.*` ... of the scenario directory:
 * <ul>
 *     <li>`KEY.stderr`: lines written to stderr one by one (progress lines);</li>
 *     <li>`KEY.stdout`: written to stdout (the JSON report);</li>
 *     <li>`KEY.exit`: the exit status (0 without the file);</li>
 *     <li>`KEY.pack`: copied to the output file of `build` (its second argument);</li>
 *     <li>`KEY.hold`: wait for `KEY.release` before writing stdout and ending (tests of cancelling, P9.6);</li>
 *     <li>`KEY.events`: instead of `KEY.stdout`, the lines of `--events` one by one, with the safe cancel read from
 *     the standard input (P10.2, P10.5; see {@code events}).</li>
 * </ul>
 * Each call appends one line to `calls.txt`: the key, `pw:` and the SHA-256 of the password environment variable (or
 * `pw:-`), then the arguments, separated by tabs. The password itself is never written. `KEY.started` is created once
 * the call is recorded.
 */
public final class FakeCompanionCli {

    static final String PASSWORD_ENV = "AUTOJS6_COMPANION_PASSWORD";

    private FakeCompanionCli() {
    }

    public static void main(String[] argv) throws Exception {
        Path dir = Paths.get(argv[0]);
        List<String> args = new ArrayList<>();
        for (int i = 1; i < argv.length; i++) args.add(argv[i]);
        String key = args.isEmpty() ? "none" : args.get(0).replaceFirst("^-+", "");

        String password = System.getenv(PASSWORD_ENV);
        StringBuilder line = new StringBuilder(key).append("\tpw:").append(password == null ? "-" : sha256(password));
        for (String arg : args) line.append('\t').append(arg);
        line.append('\n');
        synchronized (FakeCompanionCli.class) {
            Files.write(dir.resolve("calls.txt"), line.toString().getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        }
        Files.write(dir.resolve(key + ".started"), new byte[0]);

        PrintStream err = new PrintStream(System.err, true, "UTF-8");
        Path stderr = dir.resolve(key + ".stderr");
        if (Files.isRegularFile(stderr)) {
            for (String text : Files.readAllLines(stderr, StandardCharsets.UTF_8)) {
                err.println(text);
            }
        }
        if (Files.exists(dir.resolve(key + ".hold"))) {
            long until = System.currentTimeMillis() + 120_000;
            while (!Files.exists(dir.resolve(key + ".release")) && System.currentTimeMillis() < until) {
                Thread.sleep(20);
            }
        }
        Path pack = dir.resolve(key + ".pack");
        if (Files.isRegularFile(pack) && args.size() > 1) {
            Files.copy(pack, Paths.get(args.get(1)), StandardCopyOption.REPLACE_EXISTING);
        }
        Path events = dir.resolve(key + ".events");
        if (Files.isRegularFile(events)) {
            System.exit(events(dir, key, events));
        }
        Path stdout = dir.resolve(key + ".stdout");
        if (Files.isRegularFile(stdout)) {
            System.out.write(Files.readAllBytes(stdout));
        } else if (key.equals("version")) {
            System.out.write("1.1.0\n".getBytes(StandardCharsets.UTF_8));
        }
        System.out.flush();
        Path exit = dir.resolve(key + ".exit");
        System.exit(Files.isRegularFile(exit) ? Integer.parseInt(read(exit).trim()) : 0);
    }

    /**
     * `--events` (command line 1.2.0, P10.2 / P10.5): writes the lines of [events] to stdout one by one, reading the
     * standard input meanwhile (each line appended to `KEY.stdin`). `#hold` waits for `KEY.release` or for the line
     * `cancel`; after `cancel` the lines of `KEY.cancel.events` follow instead of the rest, and the exit status is the
     * one of `KEY.cancel.exit` (32 without it). `#wait NAME` waits for the file `KEY.NAME`. Returns the exit status.
     */
    private static int events(Path dir, String key, Path events) throws Exception {
        AtomicBoolean cancelled = new AtomicBoolean();
        Thread input = new Thread(() -> {
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8))) {
                String text;
                while ((text = reader.readLine()) != null) {
                    Files.write(dir.resolve(key + ".stdin"), Collections.singletonList(text), StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
                    if (text.trim().equals("cancel")) cancelled.set(true);
                }
            } catch (IOException ignored) {
                // The standard input was closed: not a cancel (like the command line).
            }
        });
        input.setDaemon(true);
        input.start();
        PrintStream out = new PrintStream(System.out, true, "UTF-8");
        if (write(dir, key, Files.readAllLines(events, StandardCharsets.UTF_8), out, cancelled)) {
            Path rest = dir.resolve(key + ".cancel.events");
            if (Files.isRegularFile(rest)) write(dir, key, Files.readAllLines(rest, StandardCharsets.UTF_8), out, new AtomicBoolean());
            Path exit = dir.resolve(key + ".cancel.exit");
            return Files.isRegularFile(exit) ? Integer.parseInt(read(exit).trim()) : 32;
        }
        Path exit = dir.resolve(key + ".exit");
        return Files.isRegularFile(exit) ? Integer.parseInt(read(exit).trim()) : 0;
    }

    /** Writes [lines]; `true` when a `#hold` ended because of a cancel (the rest is not written). */
    private static boolean write(Path dir, String key, List<String> lines, PrintStream out, AtomicBoolean cancelled) throws Exception {
        for (String text : lines) {
            if (text.equals("#hold")) {
                long until = System.currentTimeMillis() + 120_000;
                while (!Files.exists(dir.resolve(key + ".release")) && !cancelled.get() && System.currentTimeMillis() < until) {
                    Thread.sleep(20);
                }
                if (cancelled.get()) return true;
            } else if (text.startsWith("#wait ")) {
                Path file = dir.resolve(key + "." + text.substring(6).trim());
                long until = System.currentTimeMillis() + 120_000;
                while (!Files.exists(file) && System.currentTimeMillis() < until) {
                    Thread.sleep(20);
                }
            } else if (!text.isEmpty()) {
                out.println(text);
            }
        }
        return false;
    }

    private static String read(Path file) throws IOException {
        return new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
    }

    static String sha256(String text) throws NoSuchAlgorithmException {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
        StringBuilder hex = new StringBuilder();
        for (byte b : digest) hex.append(String.format("%02x", b));
        return hex.toString();
    }
}
