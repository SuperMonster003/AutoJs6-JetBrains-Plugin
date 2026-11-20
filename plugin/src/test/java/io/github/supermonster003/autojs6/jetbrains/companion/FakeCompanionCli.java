package io.github.supermonster003.autojs6.jetbrains.companion;

import java.io.IOException;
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
import java.util.List;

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
 *     <li>`KEY.hold`: wait for `KEY.release` before writing stdout and ending (tests of cancelling, P9.6).</li>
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
