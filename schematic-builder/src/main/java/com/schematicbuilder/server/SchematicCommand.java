package com.schematicbuilder.server;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.tree.LiteralCommandNode;
import com.schematicbuilder.Config;
import com.schematicbuilder.litematic.LitematicParser;
import com.schematicbuilder.litematic.Schematic;
import net.minecraft.command.argument.BlockPosArgumentType;
import net.minecraft.command.permission.LeveledPermissionPredicate;
import net.minecraft.command.permission.PermissionPredicate;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.math.BlockPos;

import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/**
 * /schematicbuilder paste &lt;pos&gt; [rotation 0-3] [air true|false]
 * /schematicbuilder undo
 * /schematicbuilder cancel
 *
 * The GUI simply uploads the file and then runs the paste command for you, so vanilla permission rules
 * (and permission mods that hook commands) decide who may build. Requires permission level 2 (game master).
 */
public final class SchematicCommand {
    private SchematicCommand() {}

    public static boolean hasPermission(PermissionPredicate permissions) {
        return permissions instanceof LeveledPermissionPredicate leveled
                && leveled.getLevel().ordinal() >= LeveledPermissionPredicate.GAMEMASTERS.getLevel().ordinal();
    }

    public static boolean canUse(ServerPlayerEntity player, MinecraftServer server) {
        return hasPermission(player.getCommandSource(server.getOverworld()).getPermissions());
    }

    public static void register(CommandDispatcher<ServerCommandSource> dispatcher) {
        LiteralCommandNode<ServerCommandSource> root = dispatcher.register(
                CommandManager.literal("schematicbuilder")
                        .requires(source -> hasPermission(source.getPermissions()))
                        .then(CommandManager.literal("paste")
                                .then(CommandManager.argument("pos", BlockPosArgumentType.blockPos())
                                        .executes(ctx -> paste(ctx, 0, false))
                                        .then(CommandManager.argument("rotation", IntegerArgumentType.integer(0, 3))
                                                .executes(ctx -> paste(ctx, IntegerArgumentType.getInteger(ctx, "rotation"), false))
                                                .then(CommandManager.argument("air", BoolArgumentType.bool())
                                                        .executes(ctx -> paste(ctx,
                                                                IntegerArgumentType.getInteger(ctx, "rotation"),
                                                                BoolArgumentType.getBool(ctx, "air")))))))
                        .then(CommandManager.literal("undo").executes(SchematicCommand::undo))
                        .then(CommandManager.literal("cancel").executes(SchematicCommand::cancel)));

        dispatcher.register(CommandManager.literal("sbuild")
                .requires(source -> hasPermission(source.getPermissions()))
                .redirect(root));
    }

    private static int paste(CommandContext<ServerCommandSource> ctx, int rotation, boolean air) throws CommandSyntaxException {
        ServerCommandSource source = ctx.getSource();
        ServerPlayerEntity player = source.getPlayerOrThrow();
        UUID id = player.getUuid();
        BlockPos origin = BlockPosArgumentType.getBlockPos(ctx, "pos");
        MinecraftServer server = source.getServer();
        ServerWorld world = source.getWorld();

        byte[] bytes = UploadManager.get(id);
        if (bytes == null) {
            source.sendError(Text.literal("No schematic uploaded yet. Open the Schematic Builder menu (default key: C) and drop a .litematic file."));
            return 0;
        }
        if (!PasteManager.reserve(id)) {
            source.sendError(Text.literal("You already have a build running. Use /schematicbuilder cancel to stop it."));
            return 0;
        }

        source.sendFeedback(() -> Text.literal("Reading schematic..."), false);

        // Parsing can take a while for big files, so do it off the server thread.
        CompletableFuture
                .supplyAsync(() -> {
                    try {
                        return LitematicParser.parse(bytes, Config.maxDecompressedBytes(), Config.maxBlocks);
                    } catch (IOException e) {
                        throw new CompletionException(e);
                    }
                })
                .whenCompleteAsync((schematic, error) -> {
                    if (error != null) {
                        PasteManager.release(id);
                        Throwable cause = error.getCause() != null ? error.getCause() : error;
                        PasteManager.tell(server, id, Text.literal("Could not read schematic: " + cause.getMessage())
                                .formatted(Formatting.RED));
                        return;
                    }
                    if (server.getPlayerManager().getPlayer(id) == null) {
                        PasteManager.release(id);
                        return;
                    }
                    PasteManager.start(server, world, id, schematic, origin, rotation, air);
                }, server);

        return 1;
    }

    private static int undo(CommandContext<ServerCommandSource> ctx) throws CommandSyntaxException {
        ServerCommandSource source = ctx.getSource();
        ServerPlayerEntity player = source.getPlayerOrThrow();
        if (!PasteManager.startUndo(source.getServer(), player.getUuid())) {
            source.sendError(Text.literal("Nothing to undo (or a build is still running)."));
            return 0;
        }
        return 1;
    }

    private static int cancel(CommandContext<ServerCommandSource> ctx) throws CommandSyntaxException {
        ServerCommandSource source = ctx.getSource();
        ServerPlayerEntity player = source.getPlayerOrThrow();
        if (!PasteManager.cancel(player.getUuid())) {
            source.sendError(Text.literal("You have no build running."));
            return 0;
        }
        return 1;
    }
}
