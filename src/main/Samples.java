package main;

import java.io.*;
import java.nio.ByteBuffer;
import java.util.*;

import static main.Fields.uint;

/** One sample table per track. Keep encoded rows and expand only the requested prefix. */
final class Samples {
    private final Map<String, ByteBuffer> tables = new HashMap<>();

    private long unresolved;
    private boolean external;

    void references(long entries) {
        unresolved += entries;
    }

    void add(String type, ByteBuffer data) throws IOException {
        if (type.equals("url ") || type.equals("urn ")) {
            unresolved--;
            external |= (data.getInt(0) & 1) == 0;
            return;
        }
        if (!Set.of("stsc", "stsz", "stts", "stss", "stco", "co64").contains(type)) return;
        if ((type.equals("stco") && tables.containsKey("co64")) ||
                (type.equals("co64") && tables.containsKey("stco"))) {
            throw new IOException("conflicting chunk offset tables");
        }
        if (tables.putIfAbsent(type, data.position(8)) != null) throw new IOException("duplicate " + type);
    }

    void preview(Parser parser, PrintStream out, String indent, int limit) throws IOException {
        ByteBuffer sizes = tables.get("stsz");
        ByteBuffer chunks = tables.get("stsc");
        ByteBuffer times = tables.get("stts");
        ByteBuffer sync = tables.get("stss");
        boolean wide = tables.containsKey("co64");
        ByteBuffer offsets = tables.get(wide ? "co64" : "stco");
        if (sync != null) {
            long last = 0;
            long maximum = sizes == null ? 0xffffffffL : Integer.toUnsignedLong(sizes.getInt(8));
            for (ByteBuffer rows = sync.duplicate(); rows.hasRemaining();) {
                long entry = uint(rows);
                if (entry <= last || entry > maximum) throw new IOException("invalid stss sample " + entry);
                last = entry;
            }
        }
        if (sizes == null || chunks == null || times == null || offsets == null) return;
        long fixed = Integer.toUnsignedLong(sizes.getInt(4));
        long count = uint(sizes);
        long chunkCount = offsets.remaining() / (wide ? 8 : 4);
        if (external || unresolved != 0) {
            out.println(indent + "preview skipped: external or unknown data reference");
            return;
        }
        long mapped = 0;
        long first = 1;
        for (ByteBuffer rows = chunks.duplicate(); rows.hasRemaining();) {
            if (uint(rows) != first) throw new IOException("invalid first chunk");
            long perChunk = uint(rows);
            uint(rows);
            long next = rows.hasRemaining() ? Integer.toUnsignedLong(rows.getInt(rows.position())) : chunkCount + 1;
            if (next <= first || next > chunkCount + 1 || perChunk == 0) throw new IOException("invalid chunk range");
            mapped += (next - first) * perChunk;
            first = next;
        }
        long timed = 0;
        for (ByteBuffer rows = times.duplicate(); rows.hasRemaining();) {
            timed += uint(rows);
            uint(rows);
        }
        if (mapped != count || timed != count) throw new IOException("inconsistent sample counts");

        long perChunk = 0, duration = 0, remaining = 0;
        int sample = 0;
        for (int chunk = 1; sample < Math.min(count, limit); chunk++) {
            if (chunks.hasRemaining() && chunks.getInt(chunks.position()) == chunk) {
                uint(chunks);
                perChunk = uint(chunks);
                uint(chunks);
            }
            long offset = wide ? offsets.getLong() : uint(offsets);
            for (int i = 0; i < perChunk && sample < Math.min(count, limit); i++) {
                while (remaining == 0) {
                    remaining = uint(times);
                    duration = uint(times);
                }
                remaining--;
                sample++;
                long size = fixed == 0 ? uint(sizes) : fixed;
                boolean key = sync == null || (sync.hasRemaining() && sync.getInt(sync.position()) == sample);
                if (key && sync != null) uint(sync);
                if (offset < 0 || size > parser.size() - offset) throw new IOException("sample outside file");
                byte[] bytes = parser.read(offset, Math.min(size, 16)).array();
                out.println(indent + "sample=" + sample + " offset=" + offset + " size=" + size
                        + " duration=" + duration + " sync=" + key + " data=" + HexFormat.of().formatHex(bytes));
                offset += size;
            }
        }
    }
}
