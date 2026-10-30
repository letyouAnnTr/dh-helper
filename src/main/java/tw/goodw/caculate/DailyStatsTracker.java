package tw.goodw.caculate;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.item.Item;
import net.minecraft.item.tooltip.TooltipType;
import net.minecraft.registry.Registries;
import net.minecraft.scoreboard.ScoreboardDisplaySlot;
import net.minecraft.stat.Stats;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Queue;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class DailyStatsTracker {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("chat-math-helper/daily-stats.json");
    private static final Pattern DATE = Pattern.compile("(?<!\\d)(20\\d{2})\\s*[-/.年]\\s*(\\d{1,2})\\s*[-/.月]\\s*(\\d{1,2})\\s*日?(?!\\d)");
    private static final Pattern SHORT_DATE = Pattern.compile("(?<!\\d)(\\d{1,2})\\s*月\\s*(\\d{1,2})\\s*日?(?!\\d)");
    private static final Pattern FARM_COUNT = Pattern.compile("^\\s*[（(]\\s*(\\d+)\\s*[）)]");
    private static final Pattern ROUND_ZERO = Pattern.compile("本\\s*輪\\s*[:：]?\\s*0(?:\\D|$)");
    private static final Pattern WIN_TEXT = Pattern.compile("答對|正確|獲勝|勝利|贏|贏得|獲得|\uD83C\uDFC6|\\bwon\\b|\\bwin\\b", Pattern.CASE_INSENSITIVE);
    private static final long FARM_WINDOW_MS = 4_000;
    private static final long TOAST_MS = 1_700;
    private static final long DATE_CHECK_INTERVAL_MS = 1_000;
    private static final long SAVE_INTERVAL_MS = 2_000;
    private static final Map<String, DailyRecord> RECORDS = new HashMap<>();
    private static final Queue<Toast> TOASTS = new ArrayDeque<>();
    private static String activeDate;
    private static boolean usingScoreboardDate;
    private static ClientPlayerEntity statPlayer;
    private static int lastFishStat;
    private static int lastMobKillStat;
    private static Integer lastFarmCounter;
    private static long farmWindowUntil;
    private static long roundZeroUntil;
    private static long nextDateCheckAt;
    private static long nextSaveAt;
    private static boolean dirty;
    private static String lastMathMessage = "";
    private static long lastMathMessageAt;
    private static String lastDiceMessage = "";
    private static long lastDiceMessageAt;

    private DailyStatsTracker() {}

    public static void initialize() {
        load();
        refreshDate(MinecraftClient.getInstance());
        ClientTickEvents.END_CLIENT_TICK.register(DailyStatsTracker::tick);
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> saveNow());
        ClientReceiveMessageEvents.CHAT.register((message, signedMessage, sender, params, receptionTimestamp) -> onChat(message));
        ClientReceiveMessageEvents.GAME.register(DailyStatsTracker::onGameMessage);
        HudRenderCallback.EVENT.register(DailyStatsTracker::renderToasts);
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

    public static void recordBlockTransition(BlockPos pos, BlockState before, BlockState after) {
        String oldId = Registries.BLOCK.getId(before.getBlock()).getPath();
        String newId = Registries.BLOCK.getId(after.getBlock()).getPath();
        boolean suspicious = oldId.equals("suspicious_sand") || oldId.equals("suspicious_gravel");
        boolean resolved = after.isAir() || (oldId.equals("suspicious_sand") && newId.equals("sand"))
                || (oldId.equals("suspicious_gravel") && newId.equals("gravel"));
        if (suspicious && resolved) increment(Category.ARCHAEOLOGY, 1);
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
        if (client.player == null) {
            statPlayer = null;
            lastFarmCounter = null;
            return;
        }
        ClientPlayerEntity player = client.player;
        if (statPlayer != player) {
            statPlayer = player;
            lastFishStat = player.getStatHandler().getStat(Stats.CUSTOM, Stats.FISH_CAUGHT);
            lastMobKillStat = player.getStatHandler().getStat(Stats.CUSTOM, Stats.MOB_KILLS);
            lastFarmCounter = null;
        } else {
            int fish = player.getStatHandler().getStat(Stats.CUSTOM, Stats.FISH_CAUGHT);
            int fishDelta = Math.max(0, fish - lastFishStat);
            if (fishDelta > 0) increment(Category.FISHING, fishDelta);
            lastFishStat = fish;

            int kills = player.getStatHandler().getStat(Stats.CUSTOM, Stats.MOB_KILLS);
            int killDelta = Math.max(0, kills - lastMobKillStat);
            if (killDelta > 0) increment(Category.HUNTING, killDelta);
            lastMobKillStat = kills;
        }
    }

    private static void onChat(Text message) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player == null) return;
        String raw = clean(message.getString());
        String ownName = client.player.getGameProfile().name();
        if (ownName.isBlank() || !containsOwnName(raw, ownName)) return;
        if (!WIN_TEXT.matcher(raw).find() || !raw.matches("(?is).*(答|數學|答案|\u6b63\u78ba|correct|won|win|獲得|獲勝).*")) return;
        long now = System.currentTimeMillis();
        if (!raw.equals(lastMathMessage) || now - lastMathMessageAt > 1_500) {
            increment(Category.MATH, 1);
            lastMathMessage = raw;
            lastMathMessageAt = now;
        }
    }

    private static void onGameMessage(Text message, boolean overlay) {
        if (!overlay) return;
        String raw = clean(message.getString());
        long now = System.currentTimeMillis();
        if (ROUND_ZERO.matcher(raw).find()) roundZeroUntil = now + 5_000;
        if (now <= roundZeroUntil && WIN_TEXT.matcher(raw).find()) {
            if (!raw.equals(lastDiceMessage) || now - lastDiceMessageAt > 1_500) {
                increment(Category.DICE, 1);
                lastDiceMessage = raw;
                lastDiceMessageAt = now;
            }
            roundZeroUntil = 0;
        }
        Matcher farm = FARM_COUNT.matcher(raw);
        if (farm.find()) {
            try {
                int current = Integer.parseInt(farm.group(1));
                if (now <= farmWindowUntil && lastFarmCounter != null && current > lastFarmCounter) {
                    increment(Category.FARMING, current - lastFarmCounter);
                }
                lastFarmCounter = current;
            } catch (NumberFormatException ignored) {
                lastFarmCounter = null;
            }
        } else if (now > farmWindowUntil) {
            lastFarmCounter = null;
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
        TOASTS.add(new Toast(category.label, amount, System.currentTimeMillis()));
        while (TOASTS.size() > 4) TOASTS.remove();
    }

    private static void renderToasts(DrawContext context, net.minecraft.client.render.RenderTickCounter counter) {
        MinecraftClient client = MinecraftClient.getInstance();
        long now = System.currentTimeMillis();
        TOASTS.removeIf(toast -> now - toast.createdAt > TOAST_MS);
        if (TOASTS.isEmpty() || client.player == null) return;
        int screenHeight = client.getWindow().getScaledHeight();
        int y = screenHeight - 58;
        int index = 0;
        for (Toast toast : TOASTS) {
            int width = client.textRenderer.getWidth(toast.label) + 58;
            int x = 8;
            int top = y - index * 22;
            int alpha = MathHelper.clamp((int)(255 * Math.min(1, (TOAST_MS - (now - toast.createdAt)) / 220.0)), 0, 235);
            int background = (alpha << 24) | 0x101821;
            context.fill(x, top, x + width, top + 18, background);
            context.fill(x, top, x + 2, top + 18, 0xFF42D9C8);
            context.drawTextWithShadow(client.textRenderer, "+" + toast.amount + "  " + toast.label,
                    x + 8, top + 5, 0xFFEAF4F4);
            index++;
        }
    }

    private static DailyRecord recordFor(String date) {
        return RECORDS.computeIfAbsent(date, ignored -> new DailyRecord());
    }

    private static void load() {
        if (!Files.exists(FILE)) return;
        try {
            Map<String, DailyRecord> saved = GSON.fromJson(Files.readString(FILE),
                    new com.google.gson.reflect.TypeToken<Map<String, DailyRecord>>() {}.getType());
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
