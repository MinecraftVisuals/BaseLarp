package com.schematicbuilder.client;

import com.schematicbuilder.Config;
import com.schematicbuilder.litematic.LitematicParser;
import com.schematicbuilder.litematic.Schematic;
import com.schematicbuilder.net.UploadChunkPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.stream.Stream;

/**
 * The menu opened with C. Drop a .litematic file onto it (or pick one from the .minecraft/schematics folder),
 * choose a position and press Build.
 */
public class SchematicScreen extends Screen {
    private static final int SLOTS = 4;
    private static final int WHITE = 0xFFFFFFFF;
    private static final int GRAY = 0xFFAAAAAA;
    private static final int GREEN = 0xFF55FF55;
    private static final int RED = 0xFFFF5555;

    private record Loaded(byte[] bytes, Schematic schematic, long nonAir) {}

    // Survives window resizes / re-opening the screen
    private static Loaded loaded;
    private static String loadedName = "";
    private static int rotation = 0;
    private static boolean includeAir = false;

    private String posX = "0", posY = "64", posZ = "0";
    private final List<Path> files = new ArrayList<>();
    private final ButtonWidget[] slots = new ButtonWidget[SLOTS];
    private int page = 0;
    private String status = "";
    private int statusColor = GRAY;
    private boolean loading = false;
    private ButtonWidget rotationButton;
    private ButtonWidget airButton;

    public SchematicScreen() {
        super(Text.literal("Schematic Builder"));
        scanFolder();
        // default position = the block the player is standing on
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player != null) {
            BlockPos p = mc.player.getBlockPos();
            posX = String.valueOf(p.getX());
            posY = String.valueOf(p.getY());
            posZ = String.valueOf(p.getZ());
        }
    }

    private Path schematicsDir() {
        return FabricLoader.getInstance().getGameDir().resolve("schematics");
    }

    private void scanFolder() {
        files.clear();
        Path dir = schematicsDir();
        try {
            Files.createDirectories(dir);
            try (Stream<Path> stream = Files.list(dir)) {
                stream.filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".litematic"))
                        .sorted(Comparator.comparing(p -> p.getFileName().toString().toLowerCase(Locale.ROOT)))
                        .forEach(files::add);
            }
        } catch (IOException ignored) {
            // folder not readable - drag and drop still works
        }
    }

    @Override
    protected void init() {
        int cx = width / 2;
        int left = cx - 110;
        int top = Math.max(8, height / 2 - 108);

        // file slots
        for (int i = 0; i < SLOTS; i++) {
            final int slot = i;
            slots[i] = addDrawableChild(ButtonWidget.builder(Text.empty(), b -> {
                int fileIndex = page * SLOTS + slot;
                if (fileIndex < files.size()) {
                    loadFile(files.get(fileIndex));
                }
            }).dimensions(left, top + 52 + i * 20, 220, 18).build());
        }

        // pager
        addDrawableChild(ButtonWidget.builder(Text.literal("<"), b -> {
            if (page > 0) {
                page--;
                refreshSlots();
            }
        }).dimensions(left, top + 134, 24, 16).build());
        addDrawableChild(ButtonWidget.builder(Text.literal(">"), b -> {
            if ((page + 1) * SLOTS < files.size()) {
                page++;
                refreshSlots();
            }
        }).dimensions(left + 196, top + 134, 24, 16).build());

        // position fields
        addDrawableChild(coordField(left + 24, top + 154, "X", posX, s -> posX = s));
        addDrawableChild(coordField(left + 90, top + 154, "Y", posY, s -> posY = s));
        addDrawableChild(coordField(left + 156, top + 154, "Z", posZ, s -> posZ = s));

        // options
        rotationButton = addDrawableChild(ButtonWidget.builder(rotationText(), b -> {
            rotation = (rotation + 1) % 4;
            b.setMessage(rotationText());
        }).dimensions(left, top + 176, 108, 18).build());
        airButton = addDrawableChild(ButtonWidget.builder(airText(), b -> {
            includeAir = !includeAir;
            b.setMessage(airText());
        }).dimensions(left + 112, top + 176, 108, 18).build());

        // actions
        addDrawableChild(ButtonWidget.builder(Text.literal("Build (real blocks)"), b -> build())
                .dimensions(left, top + 198, 108, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("Undo last build"), b -> undo())
                .dimensions(left + 112, top + 198, 108, 20).build());

        refreshSlots();
    }

    private TextFieldWidget coordField(int x, int y, String label, String value, java.util.function.Consumer<String> onChange) {
        TextFieldWidget field = new TextFieldWidget(textRenderer, x, y, 60, 16, Text.literal(label));
        field.setTextPredicate(s -> s.matches("-?\\d{0,9}"));
        field.setText(value);
        field.setChangedListener(onChange);
        return field;
    }

    private Text rotationText() {
        return Text.literal("Rotation: " + (rotation * 90) + "\u00B0");
    }

    private Text airText() {
        return Text.literal("Paste air: " + (includeAir ? "ON" : "OFF"));
    }

    private void refreshSlots() {
        int pages = Math.max(1, (files.size() + SLOTS - 1) / SLOTS);
        page = Math.max(0, Math.min(page, pages - 1));
        for (int i = 0; i < SLOTS; i++) {
            int fileIndex = page * SLOTS + i;
            if (fileIndex < files.size()) {
                String name = files.get(fileIndex).getFileName().toString();
                slots[i].setMessage(Text.literal(textRenderer.trimToWidth(name, 208)));
                slots[i].visible = true;
            } else {
                slots[i].visible = false;
            }
        }
    }

    // ------------------------------------------------------------------ drag & drop

    // The exact method name differs between mapping versions; having both guarantees one of them is called.
    public void filesDragged(List<Path> paths) {
        handleDrop(paths);
    }

    public void onFilesDropped(List<Path> paths) {
        handleDrop(paths);
    }

    private void handleDrop(List<Path> paths) {
        for (Path path : paths) {
            if (path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".litematic")) {
                loadFile(path);
                return;
            }
        }
        setStatus("That is not a .litematic file.", RED);
    }

    // ------------------------------------------------------------------ loading

    private void setStatus(String text, int color) {
        this.status = text;
        this.statusColor = color;
    }

    private void loadFile(Path path) {
        if (loading) {
            return;
        }
        String name = path.getFileName().toString();
        loading = true;
        setStatus("Reading " + name + "...", GRAY);

        CompletableFuture
                .supplyAsync(() -> {
                    try {
                        if (Files.size(path) > Config.maxUploadBytes()) {
                            throw new IOException("File is larger than " + Config.maxUploadMb + " MB");
                        }
                        byte[] bytes = Files.readAllBytes(path);
                        Schematic schematic = LitematicParser.parse(bytes, Config.maxDecompressedBytes(), Config.maxBlocks);
                        return new Loaded(bytes, schematic, schematic.countNonAir());
                    } catch (IOException e) {
                        throw new CompletionException(e);
                    }
                })
                .whenComplete((result, error) -> MinecraftClient.getInstance().execute(() -> {
                    loading = false;
                    if (error != null) {
                        Throwable cause = error.getCause() != null ? error.getCause() : error;
                        setStatus("Could not read " + name + ": " + cause.getMessage(), RED);
                        return;
                    }
                    loaded = result;
                    loadedName = name;
                    setStatus("Loaded " + name, GREEN);
                }));
    }

    // ------------------------------------------------------------------ actions

    private void build() {
        if (loaded == null) {
            setStatus("Load a schematic first (drop a .litematic file here).", RED);
            return;
        }
        if (!ClientPlayNetworking.canSend(UploadChunkPayload.ID)) {
            setStatus("This server does not have the Schematic Builder mod installed.", RED);
            return;
        }
        int x, y, z;
        try {
            x = Integer.parseInt(posX.trim());
            y = Integer.parseInt(posY.trim());
            z = Integer.parseInt(posZ.trim());
        } catch (NumberFormatException e) {
            setStatus("Enter a valid X / Y / Z position.", RED);
            return;
        }
        if (UploadSender.active()) {
            setStatus("An upload is already running.", RED);
            return;
        }
        UploadSender.start(loaded.bytes(), "schematicbuilder paste " + x + " " + y + " " + z + " " + rotation + " " + includeAir);
        close();
    }

    private void undo() {
        if (client != null && client.getNetworkHandler() != null) {
            client.getNetworkHandler().sendChatCommand("schematicbuilder undo");
        }
        close();
    }

    // ------------------------------------------------------------------ rendering

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        super.render(context, mouseX, mouseY, delta);

        int cx = width / 2;
        int left = cx - 110;
        int top = Math.max(8, height / 2 - 108);

        context.drawCenteredTextWithShadow(textRenderer, title, cx, top, WHITE);
        context.drawCenteredTextWithShadow(textRenderer, Text.literal("Drop a .litematic file onto this window"), cx, top + 14, GRAY);

        if (loaded != null) {
            Schematic s = loaded.schematic();
            context.drawCenteredTextWithShadow(textRenderer,
                    Text.literal(textRenderer.trimToWidth(loadedName, 220)), cx, top + 28, GREEN);
            context.drawCenteredTextWithShadow(textRenderer,
                    Text.literal(s.sizeX + " x " + s.sizeY + " x " + s.sizeZ + "  |  " + loaded.nonAir() + " blocks"),
                    cx, top + 39, WHITE);
        } else {
            context.drawCenteredTextWithShadow(textRenderer, Text.literal("Nothing loaded yet"), cx, top + 28, GRAY);
        }

        int pages = Math.max(1, (files.size() + SLOTS - 1) / SLOTS);
        context.drawCenteredTextWithShadow(textRenderer,
                Text.literal(files.isEmpty() ? "schematics/ folder is empty" : "schematics/ folder  " + (page + 1) + "/" + pages),
                cx, top + 138, GRAY);

        context.drawTextWithShadow(textRenderer, Text.literal("X"), left + 12, top + 158, WHITE);
        context.drawTextWithShadow(textRenderer, Text.literal("Y"), left + 78, top + 158, WHITE);
        context.drawTextWithShadow(textRenderer, Text.literal("Z"), left + 144, top + 158, WHITE);

        if (!status.isEmpty()) {
            String shown = textRenderer.trimToWidth(status, Math.max(120, width - 16));
            context.drawCenteredTextWithShadow(textRenderer, Text.literal(shown), cx, top + 222, statusColor);
        }
    }
}
