package main;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.*;

public final class Main {
    private static final String USAGE = "Usage: java -jar build/mp4.jar [--samples N] FILE";

    public static void main(String[] args) {
        System.exit(run(args, System.out, System.err));
    }

    static int run(String[] args, PrintStream out, PrintStream err) {
        if (args.length == 1 && (args[0].equals("--help") || args[0].equals("-h"))) {
            out.println(USAGE);
            out.println("Show box offsets and metadata. Preview 0-100 samples per table or run (default 5).");
            return 0;
        }
        try {
            int limit = 5;
            if (args.length == 3 && args[0].equals("--samples")) {
                limit = Integer.parseInt(args[1]);
            } else if (args.length != 1) {
                throw new IllegalArgumentException();
            }
            String name = args[args.length - 1];
            if (limit < 0 || limit > 100 || name.startsWith("-")) throw new IllegalArgumentException();
            Path file = Path.of(name);
            if (!Files.isRegularFile(file)) throw new IOException("Not a regular file: " + file);
            try (var channel = Files.newByteChannel(file)) {
                new Parser(channel, out, limit).parse();
            }
            return 0;
        } catch (IllegalArgumentException e) {
            err.println(USAGE);
            return 2;
        } catch (IOException e) {
            err.println("mp4: " + e.getMessage());
            return 1;
        }
    }
}
