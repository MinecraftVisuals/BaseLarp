package com.schematicbuilder;

import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/** Simple properties config: config/schematicbuilder.properties (created on first start). */
public final class Config {
    /** Max blocks placed per server tick. Lower this if your server lags while building. */
    public static int blocksPerTick = 8192;
    /** Max size of an uploaded .litematic file in MB. */
    public static int maxUploadMb = 32;
    /** Max size of the decompressed NBT in MB (protects against zip bombs). */
    public static int maxDecompressedMb = 256;
    /** Max volume of a schematic in blocks. */
    public static long maxBlocks = 50_000_000L;

    private Config() {}

    public static long maxUploadBytes() {
        return maxUploadMb * 1024L * 1024L;
    }

    public static long maxDecompressedBytes() {
        return maxDecompressedMb * 1024L * 1024L;
    }

    public static void load() {
        Path file = FabricLoader.getInstance().getConfigDir().resolve("schematicbuilder.properties");
        Properties p = new Properties();
        if (Files.exists(file)) {
            try (InputStream in = Files.newInputStream(file)) {
                p.load(in);
            } catch (IOException e) {
                SchematicBuilder.LOGGER.warn("Could not read {}: {}", file, e.getMessage());
            }
        }

        blocksPerTick = clamp(readLong(p, "blocksPerTick", blocksPerTick), 64, 500_000);
        maxUploadMb = clamp(readLong(p, "maxUploadMb", maxUploadMb), 1, 256);
        maxDecompressedMb = clamp(readLong(p, "maxDecompressedMb", maxDecompressedMb), 8, 2048);
        maxBlocks = Math.max(1000L, readLong(p, "maxBlocks", maxBlocks));

        p.setProperty("blocksPerTick", String.valueOf(blocksPerTick));
        p.setProperty("maxUploadMb", String.valueOf(maxUploadMb));
        p.setProperty("maxDecompressedMb", String.valueOf(maxDecompressedMb));
        p.setProperty("maxBlocks", String.valueOf(maxBlocks));
        try (OutputStream out = Files.newOutputStream(file)) {
            p.store(out, "Schematic Builder config");
        } catch (IOException e) {
            SchematicBuilder.LOGGER.warn("Could not write {}: {}", file, e.getMessage());
        }
    }

    private static long readLong(Properties p, String key, long fallback) {
        try {
            return Long.parseLong(p.getProperty(key, String.valueOf(fallback)).trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static int clamp(long v, int min, int max) {
        return (int) Math.max(min, Math.min(max, v));
    }
}
