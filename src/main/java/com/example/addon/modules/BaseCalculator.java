package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.render.color.Color;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunk;

import java.util.ArrayList;
import java.util.List;

public class BaseCalculator extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgRender = settings.createGroup("Render");

    private final Setting<String> seedSetting = sgGeneral.add(new StringSetting.Builder()
        .name("seed")
        .description("World seed used for bedrock pattern comparison.")
        .defaultValue("6608149111735331168")
        .build()
    );

    private final Setting<Integer> radius = sgGeneral.add(new IntSetting.Builder()
        .name("radius")
        .description("Chunk radius to scan around the player.")
        .defaultValue(4)
        .min(1)
        .max(12)
        .sliderRange(1, 12)
        .build()
    );

    private final Setting<Integer> minErrors = sgGeneral.add(new IntSetting.Builder()
        .name("min-errors")
        .description("Minimum bedrock mismatches in a chunk before it is flagged.")
        .defaultValue(3)
        .min(1)
        .max(64)
        .sliderRange(1, 32)
        .build()
    );

    private final Setting<Boolean> onlyBelowZero = sgGeneral.add(new BoolSetting.Builder()
        .name("only-below-y0")
        .description("Only consider detections under y = 0.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> showBeams = sgRender.add(new BoolSetting.Builder()
        .name("beams")
        .description("Draw vertical beams above flagged locations.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Double> beamHeight = sgRender.add(new DoubleSetting.Builder()
        .name("beam-height")
        .description("How high the beam goes.")
        .defaultValue(120.0)
        .min(20.0)
        .max(320.0)
        .sliderRange(40.0, 200.0)
        .build()
    );

    private final Setting<SettingColor> beamColor = sgRender.add(new ColorSetting.Builder()
        .name("beam-color")
        .description("Color of the beams.")
        .defaultValue(new SettingColor(255, 50, 50, 180))
        .build()
    );

    private final Setting<Boolean> showBoxes = sgRender.add(new BoolSetting.Builder()
        .name("boxes")
        .description("Draw boxes around flagged error positions.")
        .defaultValue(true)
        .build()
    );

    private final Setting<SettingColor> boxColor = sgRender.add(new ColorSetting.Builder()
        .name("box-color")
        .description("Color of the error boxes.")
        .defaultValue(new SettingColor(255, 0, 0, 100))
        .build()
    );

    private final List<BlockPos> flagged = new ArrayList<>();
    private long parsedSeed = 6608149111735331168L;
    private int scanTimer = 0;

    public BaseCalculator() {
        super(AddonTemplate.CATEGORY, "base-calculator", "Scans bedrock pattern against the seed and marks mismatches with beams.");
    }

    @Override
    public void onActivate() {
        flagged.clear();
        parseSeed();
    }

    private void parseSeed() {
        try {
            parsedSeed = Long.parseLong(seedSetting.get().trim());
        } catch (NumberFormatException e) {
            parsedSeed = seedSetting.get().trim().hashCode();
            info("Invalid seed format, using hash instead.");
        }
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.player == null || mc.level == null) return;

        scanTimer++;
        if (scanTimer < 20) return;
        scanTimer = 0;

        parseSeed();
        flagged.clear();

        int playerChunkX = SectionPos.blockToSectionCoord(mc.player.getBlockX());
        int playerChunkZ = SectionPos.blockToSectionCoord(mc.player.getBlockZ());

        for (int cx = playerChunkX - radius.get(); cx <= playerChunkX + radius.get(); cx++) {
            for (int cz = playerChunkZ - radius.get(); cz <= playerChunkZ + radius.get(); cz++) {
                LevelChunk chunk = mc.level.getChunkSource().getChunkNow(cx, cz);
                if (chunk == null) continue;

                int errors = 0;
                BlockPos firstError = null;

                for (int x = 0; x < 16; x++) {
                    for (int z = 0; z < 16; z++) {
                        for (int y = -64; y <= -60; y++) {
                            if (onlyBelowZero.get() && y >= 0) continue;

                            BlockPos pos = new BlockPos((cx << 4) + x, y, (cz << 4) + z);
                            boolean actual = chunk.getBlockState(pos).is(Blocks.BEDROCK);
                            boolean expected = isExpectedBedrock(parsedSeed, pos.getX(), pos.getY(), pos.getZ());

                            if (actual != expected) {
                                errors++;
                                if (firstError == null) firstError = pos.immutable();
                                if (showBoxes.get()) {
                                    flagged.add(pos.immutable());
                                }
                            }
                        }
                    }
                }

                if (errors >= minErrors.get() && firstError != null) {
                    if (!showBoxes.get()) {
                        flagged.add(firstError);
                    }
                }
            }
        }
    }

    private boolean isExpectedBedrock(long seed, int x, int y, int z) {
        if (y < -64 || y > -59) return false;

        long hash = seed;
        hash ^= (long) x * 3129871L;
        hash ^= (long) z * 116129781L;
        hash ^= (long) y * 42317861L;
        hash = hash * hash * 42317861L + hash * 11L;

        double value = ((hash >> 24) & 0xFFFFFF) / (double) 0x1000000;
        double probability = (-59.0 - y) / 5.0;
        probability = Math.max(0.0, Math.min(1.0, probability));

        return value < probability;
    }

    @EventHandler
    private void onRender3d(Render3DEvent event) {
        if (flagged.isEmpty()) return;

        Color side = new Color(boxColor.get());
        Color line = new Color(boxColor.get());
        Color beam = new Color(beamColor.get());

        for (BlockPos pos : flagged) {
            if (showBoxes.get()) {
                event.renderer.box(pos, side, line, ShapeMode.Both, 0);
            }

            if (showBeams.get()) {
                double x = pos.getX() + 0.5;
                double z = pos.getZ() + 0.5;
                double startY = pos.getY() + 1.0;
                double endY = startY + beamHeight.get();

                event.renderer.line(x, startY, z, x, endY, z, beam);
            }
        }
    }

    @Override
    public String getInfoString() {
        return flagged.isEmpty() ? null : String.valueOf(flagged.size());
    }
}
