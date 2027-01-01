package main;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.*;

public class PartialRead implements SeekableByteChannel {
    private final SeekableByteChannel source;
    private final long advertised;

    PartialRead(Path file, int extra) throws IOException {
        source = Files.newByteChannel(file);
        advertised = source.size() + extra;
    }

    public int read(ByteBuffer dst) throws IOException {
        int limit = dst.limit();
        dst.limit(dst.position() + 1);
        int n = source.read(dst);
        dst.limit(limit);
        return n;
    }

    public long size() { return advertised; }
    public long position() throws IOException { return source.position(); }
    public SeekableByteChannel position(long pos) throws IOException { source.position(pos); return this; }
    public int write(ByteBuffer b) { throw new UnsupportedOperationException(); }
    public SeekableByteChannel truncate(long size) { throw new UnsupportedOperationException(); }
    public boolean isOpen() { return source.isOpen(); }
    public void close() throws IOException { source.close(); }

    public static void main(String[] args) throws IOException {
        Path path = Path.of("fixtures/classic.mp4");
        var bytes = new ByteArrayOutputStream();
        try (var channel = new PartialRead(path, 0)) {
            new Parser(channel, new PrintStream(bytes), 5).parse();
        }
        if (!bytes.toString().contains("sample=1 offset=")) throw new AssertionError("missing preview");
        try (var channel = new PartialRead(path, 8)) {
            new Parser(channel, new PrintStream(OutputStream.nullOutputStream()), 0).parse();
            throw new AssertionError("missing EOF");
        } catch (EOFException expected) {
            // The advertised size exceeded the readable bytes.
        }
    }
}
