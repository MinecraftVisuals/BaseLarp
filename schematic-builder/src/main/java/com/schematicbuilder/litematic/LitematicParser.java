package com.schematicbuilder.litematic;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Reads Litematica's .litematic format (gzip-compressed NBT). */
public final class LitematicParser {
    private LitematicParser() {}

    public static Schematic parse(byte[] bytes, long maxDecompressedBytes, long maxBlocks) throws IOException {
        Map<String, Object> root = NbtReader.readGzipped(new ByteArrayInputStream(bytes), maxDecompressedBytes);

        Map<String, Object> meta = compound(root, "Metadata");
        Map<String, Object> regions = compound(root, "Regions");
        if (regions.isEmpty()) {
            throw new IOException("This file has no regions - is it really a .litematic?");
        }

        Schematic schematic = new Schematic(str(meta, "Name", "schematic"));
        long totalBlocks = 0;

        for (Map.Entry<String, Object> entry : regions.entrySet()) {
            if (!(entry.getValue() instanceof Map)) {
                continue;
            }
            Map<String, Object> region = castMap(entry.getValue());
            Map<String, Object> pos = compound(region, "Position");
            Map<String, Object> size = compound(region, "Size");

            int px = intOf(pos, "x"), py = intOf(pos, "y"), pz = intOf(pos, "z");
            int sx = intOf(size, "x"), sy = intOf(size, "y"), sz = intOf(size, "z");
            if (sx == 0 || sy == 0 || sz == 0) {
                continue;
            }
            // Sizes can be negative: the region then extends in the negative direction from Position.
            int ax = Math.abs(sx), ay = Math.abs(sy), az = Math.abs(sz);
            int minX = sx < 0 ? px + sx + 1 : px;
            int minY = sy < 0 ? py + sy + 1 : py;
            int minZ = sz < 0 ? pz + sz + 1 : pz;

            long volume = (long) ax * ay * az;
            totalBlocks += volume;
            if (totalBlocks > maxBlocks) {
                throw new IOException("Schematic is too big (limit is " + maxBlocks + " blocks)");
            }

            List<Object> rawPalette = list(region, "BlockStatePalette");
            if (rawPalette.isEmpty()) {
                throw new IOException("Region '" + entry.getKey() + "' has an empty block palette");
            }
            Schematic.PaletteEntry[] palette = new Schematic.PaletteEntry[rawPalette.size()];
            for (int i = 0; i < palette.length; i++) {
                if (!(rawPalette.get(i) instanceof Map)) {
                    throw new IOException("Corrupt block palette");
                }
                Map<String, Object> p = castMap(rawPalette.get(i));
                Map<String, String> props = new LinkedHashMap<>();
                for (Map.Entry<String, Object> pe : compound(p, "Properties").entrySet()) {
                    props.put(pe.getKey(), String.valueOf(pe.getValue()));
                }
                palette[i] = new Schematic.PaletteEntry(str(p, "Name", "minecraft:air"), props);
            }

            Object statesObj = region.get("BlockStates");
            if (!(statesObj instanceof long[] data)) {
                throw new IOException("Region '" + entry.getKey() + "' has no block data");
            }
            int bits = Math.max(2, 32 - Integer.numberOfLeadingZeros(palette.length - 1));
            long neededLongs = (volume * bits + 63L) / 64L;
            if (data.length < neededLongs) {
                throw new IOException("Region '" + entry.getKey() + "' has truncated block data");
            }

            schematic.regions.add(new Schematic.Region(entry.getKey(), minX, minY, minZ, ax, ay, az, palette, data, bits));
        }

        if (schematic.regions.isEmpty()) {
            throw new IOException("This file contains no blocks");
        }
        schematic.finish();
        return schematic;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Object o) {
        return (Map<String, Object>) o;
    }

    private static Map<String, Object> compound(Map<String, Object> m, String key) {
        Object o = m.get(key);
        return o instanceof Map ? castMap(o) : Collections.emptyMap();
    }

    @SuppressWarnings("unchecked")
    private static List<Object> list(Map<String, Object> m, String key) {
        Object o = m.get(key);
        return o instanceof List ? (List<Object>) o : Collections.emptyList();
    }

    private static String str(Map<String, Object> m, String key, String fallback) {
        Object o = m.get(key);
        return o instanceof String s ? s : fallback;
    }

    private static int intOf(Map<String, Object> m, String key) {
        Object o = m.get(key);
        return o instanceof Number n ? n.intValue() : 0;
    }
}
