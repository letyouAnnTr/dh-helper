package tw.goodw.dirthelper;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.text.Text;
import net.minecraft.text.MutableText;
import net.minecraft.util.Formatting;
import net.minecraft.scoreboard.ScoreboardDisplaySlot;
import com.mojang.brigadier.arguments.DoubleArgumentType;

import java.util.Locale;
import java.util.regex.Pattern;
import java.util.Map;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;

public final class DirtHelperClient implements ClientModInitializer {
    private static final long QUESTION_INTERVAL_MS = 10 * 60 * 1_000L;
    private static final long QUESTION_WARNING_MS = 15 * 1_000L;
    private static final Pattern EXPRESSION = Pattern.compile(
            "(?<![\\p{L}\\d.])([+\\-]?[0-9(][0-9\\s().+*/xX%\\-]*?)\\s*=\\s*\\?"
    );
    private static final int ORE_TIMER_LIMIT = 4_096;

    private static long nextQuestionAt;
    private static long previewUntil;
    private static boolean timerDisplayEnabled = true;
    private static boolean marketTrackingEnabled = true;
    private static final Map<BlockPos, OreTimer> ORE_TIMERS = new LinkedHashMap<>(256, 0.75f, true);
    private static final Map<BlockPos, OreTimer> REMINDERS = new HashMap<>();
    private record OreTimer(String name, long duration, long started) {}

    @Override
    public void onInitializeClient() {
        if (marketTrackingEnabled) AuctionPriceTracker.initialize();
        DailyStatsTracker.initialize();
        AutoBaitReplacer.initialize();
        AutoSellManager.initialize();
        FishTideTracker.initialize();
        SellBlacklistManager.initialize();
        AutoToolReplacer.initialize();
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> capture(message));
        ClientReceiveMessageEvents.CHAT.register((message, signedMessage, sender, params, receptionTimestamp) -> capture(message));
        ClientTickEvents.END_CLIENT_TICK.register(DirtHelperClient::tickReminders);
        HudRenderCallback.EVENT.register(DirtHelperClient::render);
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(
                ClientCommandManager.literal("dh")
                        .then(ClientCommandManager.literal("timer")
                                .then(ClientCommandManager.literal("on").executes(context -> {
                                    timerDisplayEnabled = true;
                                    context.getSource().sendFeedback(Text.literal("計時顯示已開啟"));
                                    return 1;
                                }))
                                .then(ClientCommandManager.literal("off").executes(context -> {
                                    timerDisplayEnabled = false;
                                    context.getSource().sendFeedback(Text.literal("計時顯示已隱藏，背景仍持續計時"));
                                    return 1;
                                })))
                        .then(ClientCommandManager.literal("preview").executes(context -> {
                            previewUntil = System.currentTimeMillis() + 5_000;
                            context.getSource().sendFeedback(Text.literal("計時器預覽顯示 5 秒"));
                            return 1;
                        }))
                        .then(ClientCommandManager.literal("daily").executes(context -> {
                            DailyStatsTracker.showToday(MinecraftClient.getInstance());
                            return 1;
                        }))
                        .then(ClientCommandManager.literal("remind").executes(context -> {
                            MinecraftClient client = MinecraftClient.getInstance();
                            if (client.crosshairTarget instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK) {
                                BlockPos pos = hit.getBlockPos().toImmutable();
                                OreTimer timer = ORE_TIMERS.get(pos);
                                if (timer == null) {
                                    context.getSource().sendError(Text.literal("\u9019\u683c\u4e0d\u662f\u5df2\u8a18\u9304\u7684\u7916\u7269"));
                                } else if (REMINDERS.remove(pos) != null) {
                                    context.getSource().sendFeedback(Text.literal("\u5df2\u53d6\u6d88\u9019\u683c\u7684\u91cd\u751f\u63d0\u9192"));
                                } else {
                                    REMINDERS.put(pos, timer);
                                    context.getSource().sendFeedback(Text.literal("\u5df2\u65b0\u589e " + timer.name + " \u91cd\u751f\u63d0\u9192"));
                                }
                            } else {
                                context.getSource().sendError(Text.literal("\u8acb\u5148\u77c4\u6e96\u8a18\u9304\u7684\u77ff\u7269\u65b9\u584a"));
                            }
                            return 1;
                        }))
                        .then(ClientCommandManager.literal("market")
                                .then(ClientCommandManager.literal("normal").then(
                                        ClientCommandManager.argument("price", DoubleArgumentType.doubleArg()).executes(context -> {
                                            double price = DoubleArgumentType.getDouble(context, "price");
                                            if (price != -1 && price <= 0) {
                                                context.getSource().sendError(Text.literal("\u8acb\u8f38\u5165\u6b63\u6578\u55ae\u50f9\uff0c\u6216\u4ee5 -1 \u53d6\u6d88\u8a2d\u5b9a"));
                                            } else if (!AuctionPriceTracker.setNormalPriceForHoveredItem(price)) {
                                                context.getSource().sendError(Text.literal("\u8acb\u5148\u5728\u62cd\u8ce3\u9801\u9762\u9ede\u9078\u5546\u54c1\u7269\u54c1\u6b04\uff0c\u518d\u8f38\u5165\u6307\u4ee4"));
                                            } else if (price == -1) {
                                                context.getSource().sendFeedback(Text.literal("\u5df2\u53d6\u6d88\u6b64\u5546\u54c1\u7684\u6b63\u5e38\u55ae\u50f9"));
                                            } else {
                                                context.getSource().sendFeedback(Text.literal("\u6b63\u5e38\u55ae\u50f9\u5df2\u8a2d\u70ba " + String.format(Locale.ROOT, "%.2f$", price)));
                                            }
                                            return 1;
                                        }))))
        ));
    }

    public static void disableMarketTracking() {
        marketTrackingEnabled = false;
    }

    public static void onBlockChanged(BlockPos pos, BlockState oldState, BlockState newState) {
        DailyStatsTracker.recordBlockTransition(pos, oldState, newState);
        if (!newState.isOf(Blocks.BEDROCK)) return;
        OreTimer timer = createOreTimer(oldState);
        if (timer != null) rememberOreTimer(pos, new OreTimer(timer.name, timer.duration, System.currentTimeMillis()));
    }

    public static void onOreMined(BlockPos pos, BlockState state) {
        MinecraftClient miningClient = MinecraftClient.getInstance();
        if (miningClient.player != null) {
            DailyStatsTracker.recordMinedBlock(state, miningClient.player.getMainHandStack());
        }
        OreTimer timer = createOreTimer(state);
        if (timer == null) return;
        long now = System.currentTimeMillis();
        rememberOreTimer(pos, new OreTimer(timer.name, timer.duration, now));
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player != null) client.player.sendMessage(Text.literal(timer.name + " timer started"), true);
    }

    private static OreTimer createOreTimer(BlockState state) {
        String id = net.minecraft.registry.Registries.BLOCK.getId(state.getBlock()).getPath().toLowerCase(Locale.ROOT);
        long duration;
        String name;
        if (id.contains("ancient_debris")) { duration = 450_000; name = "\u9060\u53e4\u907a\u9ab8"; }
        else if (id.contains("emerald")) { duration = 180_000; name = "\u7da0\u5bf6\u77f3"; }
        else if (id.contains("diamond")) { duration = 120_000; name = "\u947d\u77f3"; }
        else if (id.contains("gold")) { duration = 45_000; name = "\u91d1\u7926"; }
        else return null;
        return new OreTimer(name, duration, 0);
    }

    private static void rememberOreTimer(BlockPos pos, OreTimer timer) {
        ORE_TIMERS.put(pos.toImmutable(), timer);
        if (ORE_TIMERS.size() > ORE_TIMER_LIMIT) {
            Iterator<BlockPos> iterator = ORE_TIMERS.keySet().iterator();
            iterator.next();
            iterator.remove();
        }
    }
    private static void capture(Text text) {
        String raw = text.getString()
                .replace('\u2212', '-')
                .replace('\u00D7', '*').replace('\uFF0A', '*')
                .replace('\uFF0B', '+').replace('\u00F7', '/')
                .replace('\uFF1D', '=').replace('\uFF1F', '?');
        if (EXPRESSION.matcher(raw).find()) {
            nextQuestionAt = System.currentTimeMillis() + QUESTION_INTERVAL_MS;
        }
    }

    private static void render(DrawContext context, RenderTickCounter tickCounter) {
        long now = System.currentTimeMillis();
        boolean previewActive = now < previewUntil;
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.world != null && client.crosshairTarget instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK) {
            BlockPos pos = hit.getBlockPos();
            OreTimer timer = ORE_TIMERS.get(pos);
            if (timer != null && client.world.getBlockState(pos).isOf(Blocks.BEDROCK)) {
                long elapsed = Math.max(0, now - timer.started);
                long remain = Math.max(0, timer.duration - elapsed);
                String line = timer.name + "  " + String.format(Locale.ROOT, "%d:%02d", remain / 60_000, (remain / 1_000) % 60);
                int panelX = 8;
                int panelY = 8;
                int panelWidth = 180;
                int panelHeight = 38;
                int textX = panelX + (panelWidth - client.textRenderer.getWidth(line)) / 2;
                int barX = panelX + 8;
                int barWidth = panelWidth - 16;
                int barY = panelY + 26;
                context.fill(panelX, panelY, panelX + panelWidth, panelY + panelHeight, 0xD010141C);
                context.fill(panelX, panelY, panelX + 2, panelY + panelHeight, 0xFFFFC857);
                context.drawTextWithShadow(client.textRenderer, line, textX, panelY + 6, 0xFFFFFFFF);
                context.fill(barX, barY, barX + barWidth, barY + 5, 0xFF363B45);
                int filledWidth = (int)(barWidth * Math.min(1.0, (double) elapsed / timer.duration));
                if (filledWidth > 0) context.fill(barX, barY, barX + filledWidth, barY + 5, remain == 0 ? 0xFF65D98A : 0xFFFFC857);
            }
        }
        if (!timerDisplayEnabled && !previewActive) return;
        if (nextQuestionAt == 0 && !previewActive) return;
        String line;
        int color;
        if (previewActive) {
            line = "下題  10:00";
            color = 0xFFB8C2CC;
        } else {
            long remaining = Math.max(0, nextQuestionAt - now);
            long seconds = remaining / 1_000;
            if (remaining <= QUESTION_WARNING_MS) {
                line = "數學題快出來！搶答倒數 " + formatTime(seconds);
                color = 0xFFFF7676;
            } else {
                line = "下題  " + formatTime(seconds);
                color = 0xFFB8C2CC;
            }
        }

        int x = 6;
        int y = client.getWindow().getScaledHeight() - 29;
        int width = client.textRenderer.getWidth(line);
        context.fill(x - 5, y - 4, x + width + 6, y + 10, 0xE010141C);
        context.fill(x - 5, y - 4, x - 3, y + 10, 0xFF778899);
        context.drawTextWithShadow(client.textRenderer, line, x, y, color);
    }

    private static void tickReminders(MinecraftClient client) {
        long now = System.currentTimeMillis();
        Iterator<Map.Entry<BlockPos, OreTimer>> reminderIterator = REMINDERS.entrySet().iterator();
        while (reminderIterator.hasNext()) {
            var entry = reminderIterator.next();
            OreTimer timer = entry.getValue();
            if (now >= timer.started + timer.duration) {
                reminderIterator.remove();
                if (client.player != null) {
                    String location = findLocation(client);
                    MutableText notification = Text.literal("\u2726 ").formatted(Formatting.AQUA);
                    if (location != null) {
                        notification.append(Text.literal("\u4f60\u4f4d\u65bc").formatted(Formatting.GRAY));
                        notification.append(Text.literal(location).formatted(Formatting.AQUA, Formatting.BOLD));
                        notification.append(Text.literal("\u7684").formatted(Formatting.GRAY));
                    }
                    notification.append(Text.literal(timer.name).formatted(Formatting.GOLD, Formatting.BOLD));
                    notification.append(Text.literal("\u91cd\u751f\u4e86\uff01").formatted(Formatting.GREEN));
                    client.player.sendMessage(notification, false);
                    client.player.playSound(net.minecraft.sound.SoundEvents.BLOCK_NOTE_BLOCK_PLING.value(), 1.0f, 1.4f);
                }
            }
        }
    }

    private static String findLocation(MinecraftClient client) {
        if (client.world == null) return null;
        var scoreboard = client.world.getScoreboard();
        var objective = scoreboard.getObjectiveForSlot(ScoreboardDisplaySlot.SIDEBAR);
        if (objective == null) return null;

        for (var entry : scoreboard.getScoreboardEntries(objective)) {
            String line = entry.name().getString();
            int label = line.indexOf("\u6240\u5728\u5730");
            if (label < 0) continue;

            int separator = Math.max(line.indexOf(':', label), line.indexOf('\uff1a', label));
            if (separator < 0) continue;
            String location = line.substring(separator + 1).replaceAll("[\\s\\u00A0\\u3000]+", " ").trim();
            int branch = location.indexOf("\uff08\u5206\u6d41");
            if (branch < 0) branch = location.indexOf("(\u5206\u6d41");
            if (branch >= 0) location = location.substring(0, branch).trim();
            if (!location.isEmpty()) return location;
        }
        return null;
    }

    private static String formatTime(long totalSeconds) {
        return String.format(Locale.ROOT, "%02d:%02d", totalSeconds / 60, totalSeconds % 60);
    }

    /** Kept for compatibility with the chat screen mixin; timer-only mode never fills answers. */
    public static String activeAnswer() {
        return null;
    }
}
