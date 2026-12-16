package com.schematicbuilder.server;

import com.schematicbuilder.Config;
import com.schematicbuilder.SchematicBuilder;
import com.schematicbuilder.litematic.Schematic;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.BlockRotation;
import net.minecraft.util.Formatting;
import net.minecraft.util.math.BlockPos;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Places schematics as REAL blocks in the world, spread over several ticks so the server never freezes,
 * and remembers what was replaced so the last build can be undone.
 */
public final class PasteManager {
    /** Send the change to clients, but do not trigger neighbour updates (so torches/doors/plants don't pop off mid-build). */
    private static final int FLAGS = Block.NOTIFY_LISTENERS | Block.FORCE_STATE;

    private interface Job {
        boolean tick(MinecraftServer server, int budget);

        void cancel();
    }

    private static final class UndoRecord {
        final ServerWorld world;
        final LongArrayList positions = new LongArrayList();
        final ArrayList<BlockState> previous = new ArrayList<>();

        UndoRecord(ServerWorld world) {
            this.world = world;
        }

        int size() {
            return positions.size();
        }
    }

    private static final Map<UUID, Job> JOBS = new HashMap<>();
    private static final Set<UUID> PENDING = new HashSet<>();
    private static final Map<UUID, UndoRecord> UNDO = new HashMap<>();
    private static int tickCounter = 0;

    private PasteManager() {}

    // ---------------------------------------------------------------- public API (server thread only)

    /** Marks a player as busy while their schematic is being parsed. */
    public static boolean reserve(UUID id) {
        if (JOBS.containsKey(id) || PENDING.contains(id)) {
            return false;
        }
        PENDING.add(id);
        return true;
    }

    public static void release(UUID id) {
        PENDING.remove(id);
    }

    public static void start(MinecraftServer server, ServerWorld world, UUID id, Schematic schematic,
                             BlockPos origin, int rotation, boolean placeAir) {
        PENDING.remove(id);
        PasteJob job = new PasteJob(id, world, schematic, origin, rotation, placeAir);
        JOBS.put(id, job);
        tell(server, id, Text.literal("Building " + schematic.sizeX + "x" + schematic.sizeY + "x" + schematic.sizeZ
                + " schematic '" + schematic.name + "' at " + origin.getX() + " " + origin.getY() + " " + origin.getZ() + "..."));
    }

    public static boolean cancel(UUID id) {
        Job job = JOBS.get(id);
        if (job == null) {
            return false;
        }
        job.cancel();
        return true;
    }

    public static boolean startUndo(MinecraftServer server, UUID id) {
        if (JOBS.containsKey(id) || PENDING.contains(id)) {
            return false;
        }
        UndoRecord record = UNDO.remove(id);
        if (record == null) {
            return false;
        }
        JOBS.put(id, new UndoJob(id, record));
        tell(server, id, Text.literal("Undoing last build (" + record.size() + " blocks)..."));
        return true;
    }

    public static boolean hasUndo(UUID id) {
        return UNDO.containsKey(id);
    }

    public static void tell(MinecraftServer server, UUID id, Text text) {
        ServerPlayerEntity player = server.getPlayerManager().getPlayer(id);
        if (player != null) {
            player.sendMessage(text, false);
        }
    }

    // ---------------------------------------------------------------- ticking

    public static void tick(MinecraftServer server) {
        if (++tickCounter % 200 == 0) {
            UploadManager.cleanup(server);
            UNDO.keySet().removeIf(id -> server.getPlayerManager().getPlayer(id) == null && !JOBS.containsKey(id));
        }
        if (JOBS.isEmpty()) {
            return;
        }
        int share = Math.max(256, Config.blocksPerTick / JOBS.size());
        Iterator<Map.Entry<UUID, Job>> it = JOBS.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, Job> entry = it.next();
            boolean done;
            try {
                done = entry.getValue().tick(server, share);
            } catch (Throwable t) {
                SchematicBuilder.LOGGER.error("Schematic job failed", t);
                tell(server, entry.getKey(), Text.literal("Build stopped because of an internal error (see server log).")
                        .formatted(Formatting.RED));
                done = true;
            }
            if (done) {
                it.remove();
            }
        }
    }

    // ---------------------------------------------------------------- paste job

    private static final class PasteJob implements Job {
        private final UUID owner;
        private final ServerWorld world;
        private final Schematic schematic;
        private final BlockPos origin;
        private final int rotation;
        private final boolean placeAir;
        private final BlockState[][] states;
        private final Set<String> missing = new LinkedHashSet<>();
        private final UndoRecord undo;
        private final BlockPos.Mutable cursor = new BlockPos.Mutable();

        private int region = 0;
        private long index = 0;
        private long placed = 0;
        private long skipped = 0;
        private boolean cancelled = false;

        PasteJob(UUID owner, ServerWorld world, Schematic schematic, BlockPos origin, int rotation, boolean placeAir) {
            this.owner = owner;
            this.world = world;
            this.schematic = schematic;
            this.origin = origin.toImmutable();
            this.rotation = rotation & 3;
            this.placeAir = placeAir;
            this.undo = new UndoRecord(world);

            BlockRotation blockRotation = switch (this.rotation) {
                case 1 -> BlockRotation.CLOCKWISE_90;
                case 2 -> BlockRotation.CLOCKWISE_180;
                case 3 -> BlockRotation.COUNTERCLOCKWISE_90;
                default -> BlockRotation.NONE;
            };

            this.states = new BlockState[schematic.regions.size()][];
            for (int r = 0; r < states.length; r++) {
                Schematic.PaletteEntry[] palette = schematic.regions.get(r).palette;
                states[r] = new BlockState[palette.length];
                for (int i = 0; i < palette.length; i++) {
                    BlockState state = BlockStateResolver.resolve(palette[i]);
                    if (state == null) {
                        missing.add(palette[i].name());
                    } else if (blockRotation != BlockRotation.NONE) {
                        state = state.rotate(blockRotation);
                    }
                    states[r][i] = state;
                }
            }
        }

        @Override
        public void cancel() {
            cancelled = true;
        }

        @Override
        public boolean tick(MinecraftServer server, int budget) {
            if (cancelled) {
                finish(server, true);
                return true;
            }

            final int w = schematic.sizeX;
            final int d = schematic.sizeZ;
            int placedNow = 0;
            long scanned = 0;
            final long scanLimit = (long) budget * 32L;

            while (region < schematic.regions.size() && placedNow < budget && scanned < scanLimit) {
                Schematic.Region r = schematic.regions.get(region);
                BlockState[] palette = states[region];
                long volume = r.volume();

                while (index < volume && placedNow < budget && scanned < scanLimit) {
                    long i = index++;
                    scanned++;

                    int paletteIndex = r.paletteIndex(i);
                    BlockState state = paletteIndex < palette.length ? palette[paletteIndex] : null;
                    if (state == null) {
                        skipped++;
                        continue;
                    }
                    if (!placeAir && state.isAir()) {
                        continue;
                    }

                    int x = (int) (i % r.sizeX);
                    long q = i / r.sizeX;
                    int z = (int) (q % r.sizeZ);
                    int y = (int) (q / r.sizeZ);

                    int dx = r.offX + x;
                    int dy = r.offY + y;
                    int dz = r.offZ + z;

                    int rx;
                    int rz;
                    switch (rotation) {
                        case 1 -> { rx = (d - 1) - dz; rz = dx; }
                        case 2 -> { rx = (w - 1) - dx; rz = (d - 1) - dz; }
                        case 3 -> { rx = dz; rz = (w - 1) - dx; }
                        default -> { rx = dx; rz = dz; }
                    }

                    cursor.set(origin.getX() + rx, origin.getY() + dy, origin.getZ() + rz);
                    if (world.isOutOfHeightLimit(cursor.getY()) || !world.getWorldBorder().contains(cursor)) {
                        skipped++;
                        continue;
                    }

                    BlockState old = world.getBlockState(cursor);
                    if (old == state) {
                        continue;
                    }
                    undo.positions.add(cursor.asLong());
                    undo.previous.add(old);
                    world.setBlockState(cursor, state, FLAGS);
                    placed++;
                    placedNow++;
                }

                if (index >= volume) {
                    region++;
                    index = 0;
                }
            }

            if (region >= schematic.regions.size()) {
                finish(server, false);
                return true;
            }
            return false;
        }

        private void finish(MinecraftServer server, boolean wasCancelled) {
            if (undo.size() > 0) {
                UNDO.put(owner, undo);
            }
            StringBuilder sb = new StringBuilder();
            sb.append(wasCancelled ? "Build cancelled. " : "Build finished. ");
            sb.append("Placed ").append(placed).append(" blocks");
            if (skipped > 0) {
                sb.append(" (").append(skipped).append(" skipped: outside the world or unknown blocks)");
            }
            sb.append('.');
            if (!missing.isEmpty()) {
                sb.append(" Unknown blocks: ");
                int n = 0;
                for (String name : missing) {
                    if (n++ == 5) {
                        sb.append("...");
                        break;
                    }
                    sb.append(name).append(' ');
                }
            }
            if (undo.size() > 0) {
                sb.append(" Use /schematicbuilder undo to revert.");
            }
            tell(server, owner, Text.literal(sb.toString()).formatted(Formatting.GREEN));
        }
    }

    // ---------------------------------------------------------------- undo job

    private static final class UndoJob implements Job {
        private final UUID owner;
        private final UndoRecord record;
        private int i;

        UndoJob(UUID owner, UndoRecord record) {
            this.owner = owner;
            this.record = record;
            this.i = record.size() - 1;
        }

        @Override
        public void cancel() {
            // undo cannot be cancelled half way without leaving a mess; let it finish
        }

        @Override
        public boolean tick(MinecraftServer server, int budget) {
            int n = 0;
            while (i >= 0 && n < budget) {
                BlockPos pos = BlockPos.fromLong(record.positions.getLong(i));
                record.world.setBlockState(pos, record.previous.get(i), FLAGS);
                i--;
                n++;
            }
            if (i < 0) {
                tell(server, owner, Text.literal("Undo finished.").formatted(Formatting.GREEN));
                return true;
            }
            return false;
        }
    }
}
