package main;

import java.io.*;
import java.nio.ByteBuffer;
import java.util.*;

final class Fields {
    private static final Set<String> TYPES = Set.of(
        "ftyp", "styp", "mvhd", "tkhd", "mdhd", "hdlr", "vmhd", "smhd", "elst", "avcC",
        "mehd", "trex", "mfhd", "tfhd", "tfdt", "trun", "sidx", "tfra", "mfro", "url ", "urn ",
        "stsc", "stco", "co64", "stsz", "stts", "ctts", "sbgp", "stss");

    static boolean supported(String type) {
        return TYPES.contains(type);
    }

    static long uint(ByteBuffer b) { return Integer.toUnsignedLong(b.getInt()); }
    static int ushort(ByteBuffer b) { return Short.toUnsignedInt(b.getShort()); }
    static int octet(ByteBuffer b) { return Byte.toUnsignedInt(b.get()); }
    static String time(ByteBuffer b, int version) {
        return Long.toUnsignedString(version == 1 ? b.getLong() : uint(b));
    }

    private static long number(ByteBuffer b, int width) {
        long value = 0;
        for (int i = 0; i < width; i++) value = (value << 8) | octet(b);
        return value;
    }

    static String code(ByteBuffer b) {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < 4; i++) {
            int c = octet(b);
            s.append(c >= 32 && c <= 126 ? (char) c : '?');
        }
        return s.toString();
    }

    private static String text(ByteBuffer b) {
        StringBuilder value = new StringBuilder();
        while (b.hasRemaining()) {
            int c = octet(b);
            if (c == 0) break;
            if (value.length() < 128) value.append(c >= 32 && c <= 126 ? (char) c : '?');
        }
        return value.toString();
    }

    private static void requireRows(ByteBuffer b, long count, int width) throws IOException {
        if (count * width != b.remaining()) throw new IOException("table length mismatch");
    }

    static void describe(String type, ByteBuffer b, PrintStream out, String indent, int limit) throws IOException {
        if (type.equals("ftyp") || type.equals("styp")) {
            out.print(" brand=" + code(b) + " minor=" + uint(b) + " compatible=");
            if (b.remaining() % 4 != 0) throw new IOException("incomplete compatible brand");
            for (int i = 0; b.hasRemaining() && i <= 16; i++) {
                String brand = code(b);
                if (i < 16) out.print((i == 0 ? "" : ",") + brand);
                else if (i == 16) out.print("...");
            }
            out.println();
            return;
        }
        if (type.equals("avcC")) {
            out.print(" config=" + octet(b) + " profile=" + octet(b) + " compatibility=" + octet(b)
                    + " level=" + octet(b) + " nalBytes=" + ((octet(b) & 3) + 1));
            parameterSets(b, octet(b) & 31, "sps", out);
            parameterSets(b, octet(b), "pps", out);
            out.println();
            return;
        }
        int full = b.getInt();
        int version = full >>> 24;
        int flags = full & 0xffffff;
        if (version > 1) throw new IOException("unsupported " + type + " version " + version);
        out.print(" v=" + version + " flags=0x" + Integer.toHexString(flags));
        switch (type) {
            case "mvhd", "mdhd", "tkhd" -> {
                out.print(" created=" + time(b, version) + " modified=" + time(b, version));
                if (type.equals("tkhd")) {
                    out.print(" track=" + uint(b));
                    b.getInt();
                    out.print(" duration=" + time(b, version));
                    b.position(b.position() + 8);
                    out.print(" layer=" + b.getShort() + " group=" + b.getShort() + " volume=" + b.getShort() / 256.0);
                    b.position(b.position() + 38);
                    out.print(" width=" + uint(b) / 65536.0 + " height=" + uint(b) / 65536.0);
                } else {
                    out.print(" timescale=" + uint(b) + " duration=" + time(b, version));
                    if (type.equals("mvhd")) {
                        out.print(" rate=" + b.getInt() / 65536.0 + " volume=" + b.getShort() / 256.0);
                        b.position(b.position() + 70);
                        out.print(" nextTrack=" + uint(b));
                    } else {
                        out.print(" language=" + ushort(b));
                        b.getShort();
                    }
                }
            }
            case "hdlr" -> {
                b.getInt();
                out.print(" handler=" + code(b));
                b.position(b.position() + 12);
                out.print(" name=" + text(b));
            }
            case "vmhd" -> out.print(" mode=" + ushort(b) + " color=" + ushort(b) + "," + ushort(b) + "," + ushort(b));
            case "smhd" -> {
                out.print(" balance=" + b.getShort() / 256.0);
                b.getShort();
            }
            case "mehd", "tfdt" -> out.print(" " + (type.equals("mehd") ? "duration" : "decodeTime") + "=" + time(b, version));
            case "mfhd" -> out.print(" sequence=" + uint(b));
            case "mfro" -> out.print(" mfraSize=" + uint(b));
            case "trex" -> out.print(" track=" + uint(b) + " description=" + uint(b)
                    + " duration=" + uint(b) + " sampleSize=" + uint(b) + " sampleFlags=" + uint(b));
            case "tfhd" -> {
                out.print(" track=" + uint(b));
                if ((flags & 1) != 0) out.print(" baseOffset=" + Long.toUnsignedString(b.getLong()));
                if ((flags & 2) != 0) out.print(" description=" + uint(b));
                if ((flags & 8) != 0) out.print(" duration=" + uint(b));
                if ((flags & 16) != 0) out.print(" sampleSize=" + uint(b));
                if ((flags & 32) != 0) out.print(" sampleFlags=" + uint(b));
            }
            case "trun" -> {
                long n = uint(b);
                out.print(" samples=" + n);
                if ((flags & 1) != 0) out.print(" dataOffset=" + b.getInt());
                if ((flags & 4) != 0) out.print(" firstFlags=" + uint(b));
                int width = Integer.bitCount(flags & 0xf00) * 4;
                requireRows(b, n, width);
                for (int i = 0; i < Math.min(n, limit) && width > 0; i++) {
                    out.print("\n" + indent + "  runSample=" + (i + 1));
                    if ((flags & 256) != 0) out.print(" duration=" + uint(b));
                    if ((flags & 512) != 0) out.print(" size=" + uint(b));
                    if ((flags & 1024) != 0) out.print(" flags=" + uint(b));
                    if ((flags & 2048) != 0) out.print(" cto=" + (version == 1 ? b.getInt() : uint(b)));
                }
            }
            case "url ", "urn " -> {
                out.print(" selfContained=" + ((flags & 1) != 0));
                if (type.equals("urn ")) out.print(" name=" + text(b));
                if (b.hasRemaining()) out.print(" location=" + text(b));
            }
            default -> table(type, b, version, out, limit);
        }
        out.println();
    }

    private static void parameterSets(ByteBuffer b, int n, String name, PrintStream out) {
        out.print(" " + name + "=" + n);
        for (int i = 0; i < n; i++) {
            int size = ushort(b);
            if (i == 0) out.print("[" + HexFormat.of().formatHex(b.array(), b.position(), b.position() + Math.min(size, 32)) + "]");
            b.position(b.position() + size);
        }
    }

    private static void table(String type, ByteBuffer b, int version, PrintStream out, int limit) throws IOException {
        int sizes = 0;
        int width = switch (type) {
            case "stsz" -> {
                long fixed = uint(b);
                out.print(" fixedSize=" + fixed);
                yield fixed == 0 ? 4 : 0;
            }
            case "stco", "stss" -> 4;
            case "stsc" -> 12;
            case "elst" -> version == 1 ? 20 : 12;
            case "sbgp" -> {
                out.print(" grouping=" + code(b));
                if (version == 1) out.print(" parameter=" + uint(b));
                yield 8;
            }
            case "tfra" -> {
                out.print(" track=" + uint(b));
                sizes = b.getInt();
                yield (version == 1 ? 16 : 8) + 3 + ((sizes >> 4) & 3) + ((sizes >> 2) & 3) + (sizes & 3);
            }
            case "sidx" -> {
                out.print(" reference=" + uint(b) + " timescale=" + uint(b)
                        + " earliest=" + time(b, version) + " firstOffset=" + time(b, version));
                b.getShort();
                yield 12;
            }
            default -> 8;
        };
        long n = type.equals("sidx") ? ushort(b) : uint(b);
        requireRows(b, n, width);
        out.print(" entries=" + n);
        for (int i = 0; i < Math.min(limit, n) && width > 0; i++) {
            out.print(i == 0 ? " rows=" : ",");
            switch (type) {
                case "co64" -> out.print(Long.toUnsignedString(b.getLong()));
                case "tfra" -> {
                    out.print(time(b, version) + "/" + time(b, version));
                    for (int shift = 4; shift >= 0; shift -= 2) {
                        out.print("/" + number(b, 1 + ((sizes >> shift) & 3)));
                    }
                }
                case "sidx" -> {
                    int reference = b.getInt();
                    long duration = uint(b);
                    int sap = b.getInt();
                    out.print("reference_type=" + (reference >>> 31)
                            + " referenced_size=" + (reference & 0x7fffffff)
                            + " duration=" + duration + " starts_with_SAP=" + (sap >>> 31)
                            + " SAP_type=" + ((sap >>> 28) & 7) + " SAP_delta_time=" + (sap & 0xfffffff));
                }
                case "elst" -> out.print(time(b, version) + "/" + (version == 1 ? b.getLong() : b.getInt())
                        + "/" + b.getInt() / 65536.0);
                case "ctts" -> out.print(uint(b) + "/" + (version == 1 ? b.getInt() : uint(b)));
                default -> {
                    for (int j = 0; j < width; j += 4) out.print((j == 0 ? "" : "/") + uint(b));
                }
            }
        }
    }
}
