package com.schematicbuilder;

import com.schematicbuilder.net.UploadChunkPayload;
import com.schematicbuilder.server.PasteManager;
import com.schematicbuilder.server.SchematicCommand;
import com.schematicbuilder.server.UploadManager;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Runs on both client and server (a dedicated server needs this mod too, to place the real blocks). */
public class SchematicBuilder implements ModInitializer {
    public static final String MOD_ID = "schematicbuilder";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    @Override
    public void onInitialize() {
        Config.load();

        PayloadTypeRegistry.playC2S().register(UploadChunkPayload.ID, UploadChunkPayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(UploadChunkPayload.ID,
                (payload, context) -> UploadManager.receive(context.player(), context.server(), payload));

        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
                SchematicCommand.register(dispatcher));

        ServerTickEvents.END_SERVER_TICK.register(PasteManager::tick);

        LOGGER.info("Schematic Builder loaded");
    }
}
