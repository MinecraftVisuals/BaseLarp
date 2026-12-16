package com.schematicbuilder.litematic;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/**
 * Tiny, dependency-free NBT reader with hard limits so that a malicious file
 * (decompression bomb, absurd array sizes, deep nesting) cannot hurt a server.
 *
 * Output types: Byte, Short, Integer, Long, Float, Double, String, byte[], int[], long[],
 * List&lt;Object&gt; and Map&lt;String,Object&gt;.
 */
public final class NbtReader {
    private static final int MAX_DEPTH = 64;

    private final DataInputStream in;
    private final long maxBytes;

    private NbtReader(DataInputStream in, long maxBytes) {
        this.in = in;
        this.maxBytes = maxBytes;
    }

    public static Map<String, Object> readGzipped(InputStream raw, long maxDecompressedBytes) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(
                new LimitedInputStream(new GZIPInputStream(raw, 65536), maxDecompressedBytes), 65536))) {
            NbtReader reader = new NbtReader(in, maxDecompressedBytes);
            int type = in.readUnsignedByte();
            if (type != 10) {
                throw new IOException("Not an NBT file (root is not a compound)");
            }
            in.readUTF(); // root name
            return reader.readCompound(0);
        }
    }

    private Map<String, Object> readCompound(int depth) throws IOException {
        if (depth > MAX_DEPTH) {
            throw new IOException("NBT nested too deeply");
        }
        Map<String, Object> map = new LinkedHashMap<>();
        while (true) {
            int type = in.readUnsignedByte();
            if (type == 0) {
                return map;
            }
            String name = in.readUTF();
            map.put(name, readPayload(type, depth + 1));
        }
    }

    private Object readPayload(int type, int depth) throws IOException {
        switch (type) {
            case 1: return in.readByte();
            case 2: return in.readShort();
            case 3: return in.readInt();
            case 4: return in.readLong();
            case 5: return in.readFloat();
            case 6: return in.readDouble();
            case 7: {
                int n = checkLength(in.readInt(), 1);
                byte[] b = new byte[n];
                in.readFully(b);
                return b;
            }
            case 8: return in.readUTF();
            case 9: {
                if (depth > MAX_DEPTH) {
                    throw new IOException("NBT nested too deeply");
                }
                int elementType = in.readUnsignedByte();
                int n = checkLength(in.readInt(), 1);
                if (n > 0 && elementType == 0) {
                    throw new IOException("Invalid NBT list");
                }
                List<Object> list = new ArrayList<>(Math.min(n, 1024));
                for (int i = 0; i < n; i++) {
                    list.add(readPayload(elementType, depth + 1));
                }
                return list;
            }
            case 10: return readCompound(depth);
            case 11: {
                int n = checkLength(in.readInt(), 4);
                int[] a = new int[n];
                for (int i = 0; i < n; i++) {
                    a[i] = in.readInt();
                }
                return a;
            }
            case 12: {
                int n = checkLength(in.readInt(), 8);
                long[] a = new long[n];
                byte[] buf = new byte[8 * 4096];
                int done = 0;
                while (done < n) {
                    int chunk = Math.min(4096, n - done);
                    in.readFully(buf, 0, chunk * 8);
                    ByteBuffer.wrap(buf, 0, chunk * 8).asLongBuffer().get(a, done, chunk);
                    done += chunk;
                }
                return a;
            }
            default:
                throw new IOException("Unknown NBT tag type " + type);
        }
    }

    private int checkLength(int n, int elementSize) throws IOException {
        if (n < 0 || (long) n * elementSize > maxBytes) {
            throw new IOException("Invalid NBT length " + n);
        }
        return n;
    }

    /** Stops reading after a fixed number of bytes (protects against gzip bombs). */
    private static final class LimitedInputStream extends FilterInputStream {
        private long remaining;

        LimitedInputStream(InputStream in, long limit) {
            super(in);
            this.remaining = limit;
        }

        @Override
        public int read() throws IOException {
            if (remaining <= 0) {
                throw new IOException("Schematic is too large once decompressed");
            }
            int b = super.read();
            if (b >= 0) {
                remaining--;
            }
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (remaining <= 0) {
                throw new IOException("Schematic is too large once decompressed");
            }
            int n = super.read(b, off, (int) Math.min(len, remaining));
            if (n > 0) {
                remaining -= n;
            }
            return n;
        }
    }
}
