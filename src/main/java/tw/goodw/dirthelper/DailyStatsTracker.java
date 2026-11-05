package tw.goodw.dirthelper;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityStatuses;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.entity.projectile.FishingBobberEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.scoreboard.ScoreboardDisplaySlot;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import tw.goodw.dirthelper.mixin.FishingBobberAccessor;

import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Queue;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class DailyStatsTracker {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("dirt_helper/daily-stats.json");

    // 使用 TypeToken.getParameterized 免除泛型擦除與匿名類別帶來的 IDE 報錯
    private static final Type RECORD_MAP_TYPE = TypeToken.getParameterized(Map.class, String.class, DailyRecord.class).getType();

    private static final Pattern DATE = Pattern.compile("(?<!\\d)(20\\d{2})\\s*[-/.年]\\s*(\\d{1,2})\\s*[-/.月]\\s*(\\d{1,2})\\s*日?(?!\\d)");
    private static final Pattern SHORT_DATE = Pattern.compile("(?<!\\d)(\\d{1,2})\\s*月\\s*(\\d{1,2})\\s*日?(?!\\d)");

    // 匹配 Action Bar 上的農耕總數，如 "（1,421,190）"
    private static final Pattern FARM_COUNT = Pattern.compile("[（(]\\s*([0-9][0-9,]*)\\s*[）)]");

    private static final Pattern FISH_CATCH_NOTICE = Pattern.compile("釣到了|釣獲|捕獲了|caught\\s+", Pattern.CASE_INSENSITIVE);
    private static final Pattern DICE_MARKER = Pattern.compile("本\\s*輪");
    private static final Pattern DICE_WIN = Pattern.compile("獲勝|勝利|贏|\\bwon\\b|\\bwin\\b", Pattern.CASE_INSENSITIVE);
    private static final long FARM_WINDOW_MS = 10_000;
    private static final long BRUSH_COMPLETION_WINDOW_MS = 30_000;
    private static final long TOAST_MS = 1_700;
    private static final long DATE_CHECK_INTERVAL_MS = 1_000;
    private static final long SAVE_INTERVAL_MS = 2_000;

    private static final Map<String, DailyRecord> RECORDS = new HashMap<>();
    private static final Queue<Toast> TOASTS = new ArrayDeque<>();
    private static String activeDate;
    private static boolean usingScoreboardDate;
    private static Integer lastFarmCounter;
    private static long farmWindowUntil;
    private static long nextDateCheckAt;
    private static long nextSaveAt;
    private static boolean dirty;
    private static String lastMathMessage = "";
    private static long lastMathMessageAt;
    private static String lastDiceMessage = "";
    private static long lastDiceMessageAt;
    private static String lastFishActionbar = "";
    private static long lastFishActionbarAt;
    private static long lastFishReelAt;
    private static int lastReeledBobberId = -1;
    private static final Map<UUID, Long> RECENT_LOCAL_ATTACKS = new HashMap<>();
    private static final Map<BlockPos, Long> LOCAL_BRUSH_TARGETS = new HashMap<>();

    private DailyStatsTracker() {}

    public static void initialize() {
        load();
        refreshDate(MinecraftClient.getInstance());
        ClientTickEvents.END_CLIENT_TICK.register(DailyStatsTracker::tick);
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> saveNow());
        ClientReceiveMessageEvents.CHAT.register((message, signedMessage, sender, params, receptionTimestamp) -> onChat(message));
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> onChat(message));
        HudElementRegistry.addLast(Identifier.of("dirt_helper", "daily_activity_toast"), DailyStatsTracker::renderToasts);
    }

    public static void recordMinedBlock(BlockState state, ItemStack tool) {
        MinecraftClient client = MinecraftClient.getInstance();
        refreshDate(client);
        String id = Registries.BLOCK.getId(state.getBlock()).getPath().toLowerCase(Locale.ROOT);
        if (isOre(id)) increment(Category.MINING, 1);
        if (id.equals("dirt") || id.equals("coarse_dirt") || id.equals("rooted_dirt")
                || id.equals("grass_block") || id.equals("podzol") || id.equals("mycelium")) {
            increment(Category.DIRT, 1);
        }
        if (tool.isIn(net.minecraft.registry.tag.ItemTags.HOES) && isCrop(id)) {
            farmWindowUntil = System.currentTimeMillis() + FARM_WINDOW_MS;
        }
    }

    public static void onLocalBrush(BlockPos pos, ItemStack stack) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.world == null || !stack.isOf(net.minecraft.item.Items.BRUSH)) return;
        String id = Registries.BLOCK.getId(client.world.getBlockState(pos).getBlock()).getPath();
        if (id.equals("suspicious_sand") || id.equals("suspicious_gravel")) {
            LOCAL_BRUSH_TARGETS.put(pos.toImmutable(), System.currentTimeMillis());
        }
    }

    public static void onEntityDamaged(Entity target, int causeId, int directId) {
        if (!(target instanceof MobEntity)) return;
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player == null) return;
        if (causeId == client.player.getId() || directId == client.player.getId()) {
            RECENT_LOCAL_ATTACKS.put(target.getUuid(), System.currentTimeMillis() + 10_000);
        } else {
            RECENT_LOCAL_ATTACKS.remove(target.getUuid());
        }
    }

    public static void onEntityStatus(Entity entity, byte status) {
        if (status != EntityStatuses.ADD_DEATH_PARTICLES || !(entity instanceof MobEntity)) return;
        Long expiresAt = RECENT_LOCAL_ATTACKS.remove(entity.getUuid());
        if (expiresAt != null && expiresAt >= System.currentTimeMillis()) increment(Category.HUNTING, 1);
    }

    public static void recordBlockTransition(BlockPos pos, BlockState before, BlockState after) {
        String oldId = Registries.BLOCK.getId(before.getBlock()).getPath();
        String newId = Registries.BLOCK.getId(after.getBlock()).getPath();
        boolean suspicious = oldId.equals("suspicious_sand") || oldId.equals("suspicious_gravel");
        boolean resolved = after.isAir() || (oldId.equals("suspicious_sand") && newId.equals("sand"))
                || (oldId.equals("suspicious_gravel") && newId.equals("gravel"));
        if (!suspicious || !resolved) return;
        Long interactedAt = LOCAL_BRUSH_TARGETS.remove(pos);
        if (interactedAt != null && System.currentTimeMillis() - interactedAt <= BRUSH_COMPLETION_WINDOW_MS) {
            increment(Category.ARCHAEOLOGY, 1);
        }
    }

    public static void showToday(MinecraftClient client) {
        refreshDate(client);
        DailyRecord record = recordFor(activeDate);
        String dateLabel = activeDate + (usingScoreboardDate ? "（伺服器日期）" : "（本機日期）");
        client.inGameHud.getChatHud().addMessage(Text.literal("✦ 每日活動  ·  " + dateLabel)
                .formatted(Formatting.AQUA, Formatting.BOLD));
        for (Category category : Category.values()) {
            int count = record.counts.getOrDefault(category.name(), 0);
            client.inGameHud.getChatHud().addMessage(Text.literal(category.label + "  ").formatted(Formatting.GRAY)
                    .append(Text.literal(String.format(Locale.ROOT, "%,d", count)).formatted(Formatting.WHITE, Formatting.BOLD)));
        }
    }

    private static void tick(MinecraftClient client) {
        refreshDate(client);
        long now = System.currentTimeMillis();
        if (dirty && now >= nextSaveAt) {
            saveNow();
            nextSaveAt = now + SAVE_INTERVAL_MS;
        }
        RECENT_LOCAL_ATTACKS.entrySet().removeIf(entry -> entry.getValue() < now);
        LOCAL_BRUSH_TARGETS.entrySet().removeIf(entry -> now - entry.getValue() > BRUSH_COMPLETION_WINDOW_MS);
        if (client.player == null) {
            lastFarmCounter = null;
        }
    }

    public static void onFishingRodUse(ClientPlayerEntity player) {
        FishingBobberEntity bobber = player.fishHook;
        if (bobber == null || !((FishingBobberAccessor) bobber).dirtHelper$isCaughtFish()) return;
        int bobberId = bobber.getId();
        if (bobberId == lastReeledBobberId) return;
        lastReeledBobberId = bobberId;
        long now = System.currentTimeMillis();
        if (now - lastFishActionbarAt > 2_000) increment(Category.FISHING, 1);
        lastFishReelAt = now;
    }

    private static void onChat(Text message) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player == null) return;
        String raw = clean(message.getString());
        String ownName = client.player.getGameProfile().name();
        if (ownName.isBlank() || !containsOwnName(raw, ownName)) return;
        boolean mathCue = Pattern.compile("數學|算式|答案|答題|答對|\\bmath\\b|\\banswer\\b", Pattern.CASE_INSENSITIVE).matcher(raw).find();
        boolean successCue = Pattern.compile("答對|正確|恭喜|獲勝|勝利|成功|\\bcorrect\\b|\\bwon\\b|\\bwin\\b", Pattern.CASE_INSENSITIVE).matcher(raw).find();
        if (!mathCue || !successCue) return;
        long now = System.currentTimeMillis();
        if (!raw.equals(lastMathMessage) || now - lastMathMessageAt > 1_500) {
            increment(Category.MATH, 1);
            lastMathMessage = raw;
            lastMathMessageAt = now;
        }
    }

    public static void onOverlayMessage(Text message) {
        String raw = clean(message.getString());
        long now = System.currentTimeMillis();
        MinecraftClient client = MinecraftClient.getInstance();

        if (FISH_CATCH_NOTICE.matcher(raw).find()) {
            if (now - lastFishReelAt > 2_000
                    && (!raw.equals(lastFishActionbar) || now - lastFishActionbarAt > 1_500)) {
                increment(Category.FISHING, 1);
            }
            lastFishActionbar = raw;
            lastFishActionbarAt = now;
        }

        if (client.player != null && DICE_MARKER.matcher(raw).find()
                && containsOwnName(raw, client.player.getGameProfile().name()) && DICE_WIN.matcher(raw).find()) {
            if (!raw.equals(lastDiceMessage) || now - lastDiceMessageAt > 2_500) {
                increment(Category.DICE, 1);
                lastDiceMessage = raw;
                lastDiceMessageAt = now;
            }
        }

        Matcher farm = FARM_COUNT.matcher(raw);
        if (farm.find() && client.player != null) {
            try {
                int current = Integer.parseInt(farm.group(1).replace(",", ""));

                // 1. 登入後或長時間未挖田，第一次抓到 current 時：對齊基準點並直接計算 +1
                if (lastFarmCounter == null) {
                    lastFarmCounter = current;
                    if (now <= farmWindowUntil) {
                        increment(Category.FARMING, 1);
                    }
                } else {
                    int diff = current - lastFarmCounter;

                    // 2. 正常連續採收 (1 ~ 100 內的增量)
                    if (diff > 0 && diff <= 100) {
                        if (now <= farmWindowUntil) {
                            increment(Category.FARMING, diff);
                        }
                        lastFarmCounter = current;
                    }
                    // 3. 跨度異常 (如斷線重新登入、換分流) -> 重新自動校正基準點，當次仍計 +1
                    else if (diff < 0 || diff > 100) {
                        lastFarmCounter = current;
                        if (now <= farmWindowUntil) {
                            increment(Category.FARMING, 1);
                        }
                    }
                }
            } catch (NumberFormatException ignored) {
                lastFarmCounter = null;
            }
        }
    }

    private static void refreshDate(MinecraftClient client) {
        long now = System.currentTimeMillis();
        if (activeDate != null && now < nextDateCheckAt) return;
        nextDateCheckAt = now + DATE_CHECK_INTERVAL_MS;
        String scoreboardDate = findScoreboardDate(client);
        usingScoreboardDate = scoreboardDate != null;
        String date = scoreboardDate != null ? scoreboardDate : LocalDate.now(ZoneId.systemDefault()).toString();
        if (!date.equals(activeDate)) {
            activeDate = date;
            recordFor(activeDate);
            dirty = true;
        }
    }

    private static String findScoreboardDate(MinecraftClient client) {
        if (client.world == null) return null;
        var scoreboard = client.world.getScoreboard();
        var objective = scoreboard.getObjectiveForSlot(ScoreboardDisplaySlot.SIDEBAR);
        if (objective == null) return null;
        ArrayList<String> lines = new ArrayList<>();
        lines.add(objective.getDisplayName().getString());
        for (var entry : scoreboard.getScoreboardEntries(objective)) lines.add(entry.name().getString());
        for (String raw : lines) {
            String line = clean(raw);
            Matcher full = DATE.matcher(line);
            if (full.find()) {
                try {
                    return LocalDate.of(Integer.parseInt(full.group(1)), Integer.parseInt(full.group(2)),
                            Integer.parseInt(full.group(3))).toString();
                } catch (RuntimeException ignored) { }
            }
            Matcher shortDate = SHORT_DATE.matcher(line);
            if (shortDate.find()) {
                try {
                    int year = LocalDate.now().getYear();
                    return LocalDate.of(year, Integer.parseInt(shortDate.group(1)), Integer.parseInt(shortDate.group(2))).toString();
                } catch (RuntimeException ignored) { }
            }
        }
        return null;
    }

    private static boolean containsOwnName(String message, String username) {
        return Pattern.compile("(?i)(?<![A-Za-z0-9_])" + Pattern.quote(username) + "(?![A-Za-z0-9_])")
                .matcher(message).find();
    }

    private static String clean(String value) {
        return value.replaceAll("§.", "").replace('\u00A0', ' ').replace('\u3000', ' ').trim();
    }

    private static boolean isOre(String id) {
        return id.endsWith("_ore") || id.equals("ancient_debris");
    }

    private static boolean isCrop(String id) {
        return id.equals("wheat") || id.equals("carrots") || id.equals("potatoes") || id.equals("beetroots")
                || id.equals("nether_wart") || id.equals("cocoa") || id.equals("sweet_berry_bush")
                || id.equals("torchflower_crop") || id.equals("pitcher_crop") || id.equals("melon_stem")
                || id.equals("pumpkin_stem") || id.equals("attached_melon_stem") || id.equals("attached_pumpkin_stem");
    }

    private static void increment(Category category, int amount) {
        if (amount <= 0) return;
        MinecraftClient client = MinecraftClient.getInstance();
        refreshDate(client);
        DailyRecord record = recordFor(activeDate);
        record.counts.merge(category.name(), amount, Integer::sum);
        dirty = true;
        addToast(category.label, amount);
    }

    private static void addToast(String label, int amount) {
        if (amount <= 0) return;
        long now = System.currentTimeMillis();
        Toast previous = TOASTS.peek();
        int shownAmount = (previous != null && previous.label.equals(label) && now - previous.createdAt <= TOAST_MS)
                ? previous.amount + amount
                : amount;
        TOASTS.clear();
        TOASTS.add(new Toast(label, shownAmount, now));
    }

    private static void renderToasts(DrawContext context, net.minecraft.client.render.RenderTickCounter counter) {
        MinecraftClient client = MinecraftClient.getInstance();
        long now = System.currentTimeMillis();
        TOASTS.removeIf(toast -> now - toast.createdAt > TOAST_MS);
        if (TOASTS.isEmpty() || client.player == null) return;
        Toast toast = TOASTS.peek();
        String label = "+" + toast.amount + "   " + toast.label;
        int width = client.textRenderer.getWidth(label) + 18;
        int x = client.getWindow().getScaledWidth() - width - 8;
        int y = client.getWindow().getScaledHeight() - 24;
        int remaining = (int) (255 * Math.min(1.0, (TOAST_MS - (now - toast.createdAt)) / 200.0));
        int background = (Math.max(0, Math.min(220, remaining)) << 24) | 0x101821;
        context.fill(x, y, x + width, y + 16, background);
        context.fill(x, y, x + width, y + 1, 0xFF42D9C8);
        context.drawTextWithShadow(client.textRenderer, label, x + 8, y + 4, 0xFFEAF4F4);
    }

    private static DailyRecord recordFor(String date) {
        return RECORDS.computeIfAbsent(date, ignored -> new DailyRecord());
    }

    private static void load() {
        if (!Files.exists(FILE)) return;
        try {
            Map<String, DailyRecord> saved = GSON.fromJson(Files.readString(FILE), RECORD_MAP_TYPE);
            if (saved != null) RECORDS.putAll(saved);
        } catch (IOException | RuntimeException exception) {
            System.err.println("Could not load daily activity: " + exception.getMessage());
        }
    }

    private static void saveNow() {
        try {
            Files.createDirectories(FILE.getParent());
            if (RECORDS.size() > 90) {
                RECORDS.keySet().stream().sorted().limit(RECORDS.size() - 90L).toList().forEach(RECORDS::remove);
            }
            Files.writeString(FILE, GSON.toJson(RECORDS));
            dirty = false;
        } catch (IOException exception) {
            System.err.println("Could not save daily activity: " + exception.getMessage());
        }
    }

    private enum Category {
        FISHING("釣魚"), MATH("數學題獲勝"), MINING("挖礦"), FARMING("農耕"),
        DICE("骰桌獲勝"), HUNTING("狩獵"), ARCHAEOLOGY("考古"), DIRT("挖土");
        final String label;
        Category(String label) { this.label = label; }
    }

    private static final class DailyRecord {
        Map<String, Integer> counts = new HashMap<>();
    }

    private record Toast(String label, int amount, long createdAt) {}
}