package com.schematicbuilder.client;

import com.schematicbuilder.net.UploadChunkPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.MinecraftClient;
import net.minecraft.text.Text;

import java.util.Arrays;

/** Sends a file to the server a few chunks per tick (so strict servers don't kick for packet spam), then runs the paste command. */
public final class UploadSender {
    private static final int CHUNKS_PER_TICK = 8;

    private static byte[] data;
    private static int total;
    private static int next;
    private static String commandAfter;

    private UploadSender() {}

    public static boolean active() {
        return data != null;
    }

    public static void start(byte[] bytes, String command) {
        data = bytes;
        total = Math.max(1, (bytes.length + UploadChunkPayload.MAX_DATA - 1) / UploadChunkPayload.MAX_DATA);
        next = 0;
        commandAfter = command;
    }

    public static void tick(MinecraftClient client) {
        if (data == null) {
            return;
        }
        if (client.player == null || client.getNetworkHandler() == null) {
            data = null;
            return;
        }

        int sent = 0;
        while (next < total && sent < CHUNKS_PER_TICK) {
            int from = next * UploadChunkPayload.MAX_DATA;
            int to = Math.min(data.length, from + UploadChunkPayload.MAX_DATA);
            ClientPlayNetworking.send(new UploadChunkPayload(next, total, Arrays.copyOfRange(data, from, to)));
            next++;
            sent++;
        }

        client.player.sendMessage(Text.literal("Uploading schematic " + next + "/" + total), true);

        if (next >= total) {
            String command = commandAfter;
            data = null;
            commandAfter = null;
            client.getNetworkHandler().sendChatCommand(command);
        }
    }
}
