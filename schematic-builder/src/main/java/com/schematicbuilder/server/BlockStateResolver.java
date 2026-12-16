package com.schematicbuilder.server;

import com.schematicbuilder.litematic.Schematic;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.registry.Registries;
import net.minecraft.state.property.Property;
import net.minecraft.util.Identifier;

import java.util.Map;
import java.util.Optional;

/** Turns a litematic palette entry ("minecraft:oak_stairs" + facing=north ...) into a real BlockState. */
final class BlockStateResolver {
    private BlockStateResolver() {}

    /** @return the state, or null if the block does not exist in this game (e.g. a missing mod). */
    static BlockState resolve(Schematic.PaletteEntry entry) {
        Identifier id = Identifier.tryParse(entry.name());
        if (id == null || !Registries.BLOCK.containsId(id)) {
            return null;
        }
        Block block = Registries.BLOCK.get(id);
        BlockState state = block.getDefaultState();
        for (Map.Entry<String, String> prop : entry.properties().entrySet()) {
            Property<?> property = block.getStateManager().getProperty(prop.getKey());
            if (property != null) {
                state = apply(state, property, prop.getValue());
            }
        }
        return state;
    }

    private static <T extends Comparable<T>> BlockState apply(BlockState state, Property<T> property, String value) {
        Optional<T> parsed = property.parse(value);
        return parsed.isPresent() ? state.with(property, parsed.get()) : state;
    }
}
