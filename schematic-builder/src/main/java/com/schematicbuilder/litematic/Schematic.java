package com.schematicbuilder.litematic;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** A parsed .litematic file. Pure Java (no Minecraft classes) so it can be unit tested anywhere. */
public final class Schematic {
    public final String name;
    public final List<Region> regions = new ArrayList<>();
    /** Bounding box of all regions together. */
    public int sizeX, sizeY, sizeZ;

    public Schematic(String name) {
        this.name = name;
    }

    public record PaletteEntry(String name, Map<String, String> properties) {
        public boolean isAir() {
            return name.equals("minecraft:air") || name.equals("minecraft:cave_air") || name.equals("minecraft:void_air");
        }
    }

    public static final class Region {
        public final String name;
        /** Minimum corner of the region in schematic space. */
        public final int minX, minY, minZ;
        public final int sizeX, sizeY, sizeZ;
        /** Offset of this region's min corner from the schematic's overall min corner. */
        public int offX, offY, offZ;
        public final PaletteEntry[] palette;
        private final long[] data;
        private final int bits;
        private final long mask;

        Region(String name, int minX, int minY, int minZ, int sizeX, int sizeY, int sizeZ,
               PaletteEntry[] palette, long[] data, int bits) {
            this.name = name;
            this.minX = minX;
            this.minY = minY;
            this.minZ = minZ;
            this.sizeX = sizeX;
            this.sizeY = sizeY;
            this.sizeZ = sizeZ;
            this.palette = palette;
            this.data = data;
            this.bits = bits;
            this.mask = (1L << bits) - 1L;
        }

        public long volume() {
            return (long) sizeX * sizeY * sizeZ;
        }

        /** Palette index of the block at linear index (y * sizeZ + z) * sizeX + x. */
        public int paletteIndex(long index) {
            long bitPos = index * bits;
            int start = (int) (bitPos >>> 6);
            int end = (int) (((index + 1) * bits - 1) >>> 6);
            int offset = (int) (bitPos & 63L);
            if (start == end) {
                return (int) ((data[start] >>> offset) & mask);
            }
            int endOffset = 64 - offset;
            return (int) (((data[start] >>> offset) | (data[end] << endOffset)) & mask);
        }
    }

    void finish() {
        int gx = Integer.MAX_VALUE, gy = Integer.MAX_VALUE, gz = Integer.MAX_VALUE;
        for (Region r : regions) {
            gx = Math.min(gx, r.minX);
            gy = Math.min(gy, r.minY);
            gz = Math.min(gz, r.minZ);
        }
        sizeX = sizeY = sizeZ = 0;
        for (Region r : regions) {
            r.offX = r.minX - gx;
            r.offY = r.minY - gy;
            r.offZ = r.minZ - gz;
            sizeX = Math.max(sizeX, r.offX + r.sizeX);
            sizeY = Math.max(sizeY, r.offY + r.sizeY);
            sizeZ = Math.max(sizeZ, r.offZ + r.sizeZ);
        }
    }

    public long volume() {
        long v = 0;
        for (Region r : regions) {
            v += r.volume();
        }
        return v;
    }

    /** Counts blocks that are not air. Can take a moment for huge schematics - call off-thread. */
    public long countNonAir() {
        long n = 0;
        for (Region r : regions) {
            boolean[] air = new boolean[r.palette.length];
            for (int i = 0; i < air.length; i++) {
                air[i] = r.palette[i].isAir();
            }
            long v = r.volume();
            for (long i = 0; i < v; i++) {
                int p = r.paletteIndex(i);
                if (p < air.length && !air[p]) {
                    n++;
                }
            }
        }
        return n;
    }
}
