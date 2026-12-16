package com.schematicbuilder.server;

import com.schematicbuilder.Config;
import com.schematicbuilder.net.UploadChunkPayload;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Collects uploaded schematic chunks per player. Only ever touched from the server thread. */
public final class UploadManager {
    private static final class Partial {
        final byte[][] parts;
        int received;

        Partial(int total) {
            this.parts = new byte[total][];
        }
    }

    private static final Map<UUID, Partial> PARTIAL = new HashMap<>();
    private static final Map<UUID, byte[]> READY = new HashMap<>();

    private UploadManager() {}

    public static void receive(ServerPlayerEntity player, MinecraftServer server, UploadChunkPayload payload) {
        UUID id = player.getUuid();

        // Players without build permission may not store anything on the server.
        if (!SchematicCommand.canUse(player, server)) {
            PARTIAL.remove(id);
            return;
        }

        int maxChunks = (int) (Config.maxUploadBytes() / UploadChunkPayload.MAX_DATA) + 1;
        int index = payload.index();
        int total = payload.total();
        byte[] data = payload.data();

        if (total <= 0 || total > maxChunks || index < 0 || index >= total || data.length > UploadChunkPayload.MAX_DATA) {
            PARTIAL.remove(id);
            return;
        }

        Partial partial = PARTIAL.get(id);
        if (index == 0) {
            partial = new Partial(total);
            PARTIAL.put(id, partial);
        } else if (partial == null || partial.parts.length != total) {
            return; // out of sync, wait for a fresh upload starting at chunk 0
        }

        if (partial.parts[index] == null) {
            partial.parts[index] = data;
            partial.received++;
        }

        if (partial.received == total) {
            long size = 0;
            for (byte[] part : partial.parts) {
                size += part.length;
            }
            byte[] all = new byte[(int) size];
            int pos = 0;
            for (byte[] part : partial.parts) {
                System.arraycopy(part, 0, all, pos, part.length);
                pos += part.length;
            }
            PARTIAL.remove(id);
            READY.put(id, all);
            player.sendMessage(Text.literal("Schematic received (" + (all.length / 1024) + " KB)."), true);
        }
    }

    public static byte[] get(UUID id) {
        return READY.get(id);
    }

    /** Frees memory held for players that left. */
    public static void cleanup(MinecraftServer server) {
        PARTIAL.keySet().removeIf(id -> server.getPlayerManager().getPlayer(id) == null);
        READY.keySet().removeIf(id -> server.getPlayerManager().getPlayer(id) == null);
    }
}
