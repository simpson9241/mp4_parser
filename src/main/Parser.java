package main;

import java.io.*;
import java.nio.*;
import java.nio.channels.SeekableByteChannel;
import java.util.*;

import static main.Fields.*;

final class Parser {
    private final SeekableByteChannel file;
    private final PrintStream out;
    private final int limit;
    private int boxes;

    Parser(SeekableByteChannel file, PrintStream out, int limit) {
        this.file = file;
        this.out = out;
        this.limit = limit;
    }

    long size() throws IOException { return file.size(); }

    void parse() throws IOException {
        long size = file.size();
        if (size == 0) throw new IOException("empty file");
        walk(0, size, 0, null);
    }

    // Read only requested fields. Positions and box ends are absolute, exclusive at the end.
    ByteBuffer read(long offset, long length) throws IOException {
        if (length < 0 || length > 16 * 1024 * 1024) throw new IOException("invalid metadata length " + length);
        ByteBuffer data = ByteBuffer.allocate((int) length);
        file.position(offset);
        while (data.hasRemaining()) {
            if (file.read(data) <= 0) throw new EOFException("short read at " + file.position());
        }
        return data.flip();
    }

    private int walk(long start, long end, int depth, Samples samples) throws IOException {
        if (depth > 32) throw new IOException("nesting limit at " + start);
        int count = 0;
        for (long pos = start; pos < end; count++) {
            if (++boxes > 100_000) throw new IOException("box limit at " + pos);
            if (end - pos < 8) throw new IOException("truncated header at " + pos);
            ByteBuffer header = read(pos, 8);
            long size = uint(header);
            String type = code(header);
            int width = 8;
            if (size == 1) {
                width = 16;
                if (end - pos < width) throw new IOException("truncated extended header at " + pos);
                size = read(pos + 8, 8).getLong();
            } else if (size == 0) {
                size = file.size() - pos;
            }
            if (type.equals("uuid")) width += 16;
            if (size < width || size > end - pos) throw new IOException("invalid " + type + " size at " + pos);
            String indent = "  ".repeat(depth);
            out.print(indent + type + " @" + pos + " size=" + size);
            try {
                inspect(type, pos + width, pos + size, depth, samples, indent);
            } catch (IOException e) {
                throw new IOException(type + " at " + pos + ": " + e.getMessage(), e);
            } catch (BufferUnderflowException | IndexOutOfBoundsException | IllegalArgumentException e) {
                throw new IOException("invalid or truncated " + type + " at " + pos, e);
            }
            pos += size;
        }
        return count;
    }

    private void inspect(String type, long start, long end, int depth, Samples samples, String indent)
            throws IOException {
        long length = end - start;
        int prefix = switch (type) {
            case "moov", "mvex", "moof", "traf", "trak", "mfra", "edts", "mdia", "minf", "dinf", "stbl" -> 0;
            case "stsd", "dref" -> 8;
            case "avc1", "avc3" -> 78;
            case "mp4a" -> 28;
            default -> -1;
        };
        if (prefix >= 0) {
            if (length < prefix) throw new IOException("short " + type + " at " + start);
            ByteBuffer data = read(start, prefix);
            long entries = -1;
            if (prefix == 8) {
                entries = Integer.toUnsignedLong(data.getInt(4));
                out.print(" entries=" + entries);
            } else if (prefix == 78) {
                out.print(" width=" + ushort(data.position(24)) + " height=" + ushort(data));
            } else if (prefix == 28) {
                int version = data.getShort(8);
                prefix += switch (version) {
                    case 0 -> 0;
                    case 1 -> 16;
                    case 2 -> 36;
                    default -> throw new IOException("unsupported audio version");
                };
                if (prefix > length) throw new IOException("short audio extension");
                if (version == 2) {
                    ByteBuffer extension = read(start + 32, 12);
                    double rate = extension.getDouble();
                    out.print(" channels=" + uint(extension) + " rate=" + rate);
                } else {
                    out.print(" channels=" + ushort(data.position(16)) + " rate=" + ushort(data.position(24)));
                }
            }
            out.println();
            // dref can follow stbl. Defer previews until all siblings in minf have been read.
            boolean owner = type.equals("minf") || (type.equals("stbl") && samples == null);
            Samples local = owner ? new Samples() : samples;
            if (type.equals("dref") && local != null) local.references(entries);
            int actual = walk(start + prefix, end, depth + 1, local);
            if (entries >= 0 && actual != entries) throw new IOException(type + " entry count mismatch");
            if (owner) local.preview(this, out, indent + "  ", limit);
        } else if (Fields.supported(type)) {
            ByteBuffer data = read(start, length);
            Fields.describe(type, data, out, indent, limit);
            if (samples != null) samples.add(type, data.rewind());
        } else {
            out.println();
        }
    }
}
