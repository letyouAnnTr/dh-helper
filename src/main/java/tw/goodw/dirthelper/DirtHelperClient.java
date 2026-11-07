package tw.goodw.dirthelper;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.text.Text;
import net.minecraft.text.MutableText;
import net.minecraft.util.Formatting;
import net.minecraft.scoreboard.ScoreboardDisplaySlot;
import com.mojang.brigadier.arguments.DoubleArgumentType;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.Map;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;

public final class DirtHelperClient implements ClientModInitializer {
    private static final Pattern EXPRESSION = Pattern.compile(
            "(?<![\\p{L}\\d.])([+\\-]?[0-9(][0-9\\s().+*/xX%\\-]*?)\\s*=\\s*\\?"
    );
    private static final Pattern SERVER_TIME_PATTERN = Pattern.compile("([0-2]?\\d)[:：]([0-5]\\d)[:：]([0-5]\\d)");
    private static final int ORE_TIMER_LIMIT = 4_096;

    private static long nextQuestionAt;
    private static long previewUntil;
    private static boolean timerDisplayEnabled = true;
    private static boolean marketTrackingEnabled = true;
    private static final Map<BlockPos, OreTimer> ORE_TIMERS = new LinkedHashMap<>(256, 0.75f, true);
    private static final Map<BlockPos, OreTimer> REMINDERS = new HashMap<>();
    public record OreTimer(String name, long duration, long started) {}

    @Override
    public void onInitializeClient() {
        if (marketTrackingEnabled) AuctionPriceTracker.initialize();
        DailyStatsTracker.initialize();
        AutoToolSwapper.initialize();
        AutoBaitReplacer.initialize();
        AutoSellManager.initialize();
        DungeonTrailRenderer.initialize();
        DungeonMapHud.initialize();
        FishTideTracker.initialize();
        SellBlacklistManager.initialize();

        // 訊息監聽：同時處理數學題與藏寶圖追蹤
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            capture(message);
            if (message != null) TreasureMapTracker.onChatMessage(message.getString());
        });
        ClientReceiveMessageEvents.CHAT.register((message, signedMessage, sender, params, receptionTimestamp) -> {
            capture(message);
            if (message != null) TreasureMapTracker.onChatMessage(message.getString());
        });

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            DirtHelperClient.tickReminders(client);
            TreasureMapTracker.tick(); // 🎯 新增此行以支援「燈燈燈燈」音效排程
        });
        HudRenderCallback.EVENT.register(DirtHelperClient::render);

        // ⛏️ 手持鎬子按右鍵切換礦物重生提醒 (支援基岩與未採掘礦石)
        UseBlockCallback.EVENT.register((player, world, hand, hitResult) -> {
            if (!world.isClient() || hand != Hand.MAIN_HAND) return ActionResult.PASS;

            ItemStack mainHandStack = player.getStackInHand(hand);
            if (!mainHandStack.isIn(ItemTags.PICKAXES)) return ActionResult.PASS;

            BlockPos pos = hitResult.getBlockPos().toImmutable();

            // 1. 優先取用歷史快取 (適用於已變成基岩的礦物)
            OreTimer timer = ORE_TIMERS.get(pos);

            // 2. 若無快取，從當前方塊狀態解析 (適用於尚未採掘的礦石)
            if (timer == null) {
                timer = createOreTimer(world.getBlockState(pos));
            }

            if (timer != null) {
                if (REMINDERS.remove(pos) != null) {
                    player.sendMessage(Text.literal("§c[DirtHelper] 已取消 " + timer.name + " 的重生提醒"), true);
                } else {
                    rememberOreTimer(pos, timer);
                    REMINDERS.put(pos, timer);
                    player.sendMessage(Text.literal("§a[DirtHelper] 已設定 " + timer.name + " 的重生提醒"), true);
                }
                return ActionResult.SUCCESS;
            }
            return ActionResult.PASS;
        });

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
                        .then(ClientCommandManager.literal("map")
                                .then(ClientCommandManager.literal("title")
                                        .then(ClientCommandManager.literal("on").executes(context -> {
                                            TreasureMapTracker.setTitleNotificationEnabled(true);
                                            DailyStatsTracker.saveConfig();
                                            context.getSource().sendFeedback(Text.literal("✦ 藏寶圖畫面 Title 通知：已開啟"));
                                            return 1;
                                        }))
                                        .then(ClientCommandManager.literal("off").executes(context -> {
                                            TreasureMapTracker.setTitleNotificationEnabled(false);
                                            DailyStatsTracker.saveConfig();
                                            context.getSource().sendFeedback(Text.literal("✦ 藏寶圖畫面 Title 通知：已關閉"));
                                            return 1;
                                        }))))
                        .then(ClientCommandManager.literal("preview").executes(context -> {
                            previewUntil = System.currentTimeMillis() + 5_000;
                            context.getSource().sendFeedback(Text.literal("計時器預覽顯示 5 秒"));
                            return 1;
                        }))
                        .then(ClientCommandManager.literal("daily").executes(context -> {
                            DailyStatsTracker.showToday(MinecraftClient.getInstance());
                            return 1;
                        }))
                        .then(ClientCommandManager.literal("market")
                                .then(ClientCommandManager.literal("normal").then(
                                        ClientCommandManager.argument("price", DoubleArgumentType.doubleArg()).executes(context -> {
                                            double price = DoubleArgumentType.getDouble(context, "price");
                                            if (price != -1 && price <= 0) {
                                                context.getSource().sendError(Text.literal("請輸入正數單價，或以 -1 取消設定"));
                                            } else if (!AuctionPriceTracker.setNormalPriceForHoveredItem(price)) {
                                                context.getSource().sendError(Text.literal("請先在拍賣頁面點選商品物品欄，再輸入指令"));
                                            } else if (price == -1) {
                                                context.getSource().sendFeedback(Text.literal("已取消此商品的正常單價"));
                                            } else {
                                                context.getSource().sendFeedback(Text.literal("正常單價已設為 " + String.format(Locale.ROOT, "%.2f$", price)));
                                            }
                                            return 1;
                                        }))))
        ));
    }

    public static void disableMarketTracking() {
        marketTrackingEnabled = false;
    }

    public static final KeyBinding.Category DIRT_HELPER_CATEGORY =
            KeyBinding.Category.create(Identifier.of("dirthelper", "general"));

    public static void onBlockChanged(BlockPos pos, BlockState oldState, BlockState newState) {
        // 🎯 1. 舊方塊若是礦石，將其型態寫入快取 (防止 AIR 轉折遺失)
        OreTimer oldOreTimer = createOreTimer(oldState);
        if (oldOreTimer != null) {
            rememberOreTimer(pos, oldOreTimer);
        }

        // 🎯 2. 當新方塊變成基岩 (BEDROCK) 時，正向繼承礦種並設定伺服器時間起算
        if (newState.isOf(Blocks.BEDROCK)) {
            OreTimer existing = ORE_TIMERS.get(pos);
            OreTimer baseTimer = (existing != null) ? existing : oldOreTimer;

            if (baseTimer != null) {
                long now = getCurrentServerTimeMs(MinecraftClient.getInstance());
                OreTimer newTimer = new OreTimer(baseTimer.name, baseTimer.duration, now);
                rememberOreTimer(pos, newTimer);
                if (REMINDERS.containsKey(pos)) {
                    REMINDERS.put(pos, newTimer);
                }
            }
        }
    }

    public static void onOreMined(BlockPos pos, BlockState state) {
        OreTimer timer = createOreTimer(state);
        if (timer == null) return;

        // ⛏️ 採掘瞬間寫入起算時間與快取 (對齊伺服器時間)
        long now = getCurrentServerTimeMs(MinecraftClient.getInstance());
        OreTimer newTimer = new OreTimer(timer.name, timer.duration, now);
        rememberOreTimer(pos, newTimer);

        if (REMINDERS.containsKey(pos)) {
            REMINDERS.put(pos, newTimer);
        }
    }

    private static OreTimer createOreTimer(BlockState state) {
        String id = net.minecraft.registry.Registries.BLOCK.getId(state.getBlock()).getPath().toLowerCase(Locale.ROOT);
        long duration;
        String name;
        if (id.contains("ancient_debris")) { duration = 450_000; name = "遠古遺骸"; }
        else if (id.contains("emerald")) { duration = 180_000; name = "綠寶石"; }
        else if (id.contains("diamond")) { duration = 120_000; name = "鑽石"; }
        else if (id.contains("gold")) { duration = 45_000; name = "金礦"; }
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
        if (text == null) return;
        String raw = text.getString()
                .replace('\u2212', '-')
                .replace('\u00D7', '*').replace('\uFF0A', '*')
                .replace('\uFF0B', '+').replace('\u00F7', '/')
                .replace('\uFF1D', '=').replace('\uFF1F', '?');
        if (EXPRESSION.matcher(raw).find()) {
            nextQuestionAt = System.currentTimeMillis() + (10 * 60 * 1000L);
        }
    }

    private static void render(DrawContext context, RenderTickCounter tickCounter) {
        long now = System.currentTimeMillis();
        boolean previewActive = now < previewUntil;
        MinecraftClient client = MinecraftClient.getInstance();
        long serverNow = getCurrentServerTimeMs(client);

        // 🎯 1. 準心瞄準基岩時渲染礦物倒數面板 (對齊伺服器時間)
        if (client.world != null && client.crosshairTarget instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK) {
            BlockPos pos = hit.getBlockPos();
            OreTimer timer = ORE_TIMERS.get(pos);

            if (timer != null && timer.started > 0 && client.world.getBlockState(pos).isOf(Blocks.BEDROCK)) {
                long elapsed = serverNow - timer.started;
                if (elapsed < 0) elapsed += 86_400_000L; // 自動處理跨日倒數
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

        // 🎯 2. 數學題倒數 HUD 畫面 (左下角)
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
            if (remaining <= (15 * 1000L)) {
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
        long now = getCurrentServerTimeMs(client);
        var reminderIterator = REMINDERS.entrySet().iterator();
        while (reminderIterator.hasNext()) {
            var entry = reminderIterator.next();
            OreTimer timer = entry.getValue();
            if (timer.started > 0) {
                long elapsed = now - timer.started;
                if (elapsed < 0) elapsed += 86_400_000L;

                if (elapsed >= timer.duration) {
                    reminderIterator.remove();
                    if (client.player != null) {
                        String location = findLocation(client);
                        MutableText notification = Text.literal("✦ ").formatted(Formatting.AQUA);
                        if (location != null) {
                            notification.append(Text.literal("你位於").formatted(Formatting.GRAY));
                            notification.append(Text.literal(location).formatted(Formatting.AQUA, Formatting.BOLD));
                            notification.append(Text.literal("的").formatted(Formatting.GRAY));
                        }
                        notification.append(Text.literal(timer.name).formatted(Formatting.GOLD, Formatting.BOLD));
                        notification.append(Text.literal("重生了！").formatted(Formatting.GREEN));
                        client.player.sendMessage(notification, false);
                        client.player.playSound(net.minecraft.sound.SoundEvents.BLOCK_NOTE_BLOCK_PLING.value(), 1.0f, 1.4f);
                    }
                }
            }
        }
    }

    /**
     * 🎯 讀取計分板中的伺服器時間 (HH:mm:ss) 並轉為毫秒戳記
     */
    public static long getCurrentServerTimeMs(MinecraftClient client) {
        if (client.world != null) {
            var scoreboard = client.world.getScoreboard();
            var objective = scoreboard.getObjectiveForSlot(ScoreboardDisplaySlot.SIDEBAR);
            if (objective != null) {
                for (var entry : scoreboard.getScoreboardEntries(objective)) {
                    String line = entry.name().getString().replaceAll("§.", "").trim();
                    Matcher matcher = SERVER_TIME_PATTERN.matcher(line);
                    if (matcher.find()) {
                        try {
                            int h = Integer.parseInt(matcher.group(1));
                            int m = Integer.parseInt(matcher.group(2));
                            int s = Integer.parseInt(matcher.group(3));
                            return (h * 3600L + m * 60L + s) * 1000L;
                        } catch (Exception ignored) {}
                    }
                }
            }
        }
        return System.currentTimeMillis();
    }

    public static String findLocation(MinecraftClient client) {
        if (client.world == null) return null;
        var scoreboard = client.world.getScoreboard();
        var objective = scoreboard.getObjectiveForSlot(ScoreboardDisplaySlot.SIDEBAR);
        if (objective == null) return null;

        for (var entry : scoreboard.getScoreboardEntries(objective)) {
            String line = entry.name().getString();
            int label = line.indexOf("所在地");
            if (label < 0) continue;

            int separator = Math.max(line.indexOf(':', label), line.indexOf('：', label));
            if (separator < 0) continue;
            String location = line.substring(separator + 1).replaceAll("[\\s\\u00A0\\u3000]+", " ").trim();
            int branch = location.indexOf("（分流");
            if (branch < 0) branch = location.indexOf("(分流");
            if (branch >= 0) location = location.substring(0, branch).trim();
            if (!location.isEmpty()) return location;
        }
        return null;
    }

    private static String formatTime(long totalSeconds) {
        return String.format(Locale.ROOT, "%02d:%02d", totalSeconds / 60, totalSeconds % 60);
    }

    public static String activeAnswer() {
        return null;
    }
}