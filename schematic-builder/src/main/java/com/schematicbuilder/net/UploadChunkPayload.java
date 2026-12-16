package com.schematicbuilder.net;

import com.schematicbuilder.SchematicBuilder;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.codec.PacketCodecs;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * One slice of a .litematic file travelling client -> server. Serverbound custom payloads are capped at
 * 32 KiB by vanilla, so the file is cut into {@link #MAX_DATA} byte pieces.
 */
public record UploadChunkPayload(int index, int total, byte[] data) implements CustomPayload {
    public static final int MAX_DATA = 30_000;

    public static final CustomPayload.Id<UploadChunkPayload> ID =
            new CustomPayload.Id<>(Identifier.of(SchematicBuilder.MOD_ID, "upload_chunk"));

    public static final PacketCodec<RegistryByteBuf, UploadChunkPayload> CODEC = PacketCodec.tuple(
            PacketCodecs.VAR_INT, UploadChunkPayload::index,
            PacketCodecs.VAR_INT, UploadChunkPayload::total,
            PacketCodecs.BYTE_ARRAY, UploadChunkPayload::data,
            UploadChunkPayload::new);

    @Override
    public CustomPayload.Id<? extends CustomPayload> getId() {
        return ID;
    }
}
