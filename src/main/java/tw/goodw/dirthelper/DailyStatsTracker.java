package tw.goodw.dirthelper;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.LoreComponent;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.slot.Slot;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class DailyStatsTracker {

    private static boolean initialized = false;
    public static String currentDateStr = "";
    public static String yesterdayDateStr = "";
    private static boolean hasScannedToday = false;
    private static boolean dungeonBlocked = false; // 標記在地牢中被伺服器限制指令
    private static String lastWorldRegistryKey = ""; // 記錄上一次的世界維度 ID

    // 地牢撤離聊天訊息正則：[泥土商店] 第 X 層撤離，Y 件 +Z$
    private static final Pattern DUNGEON_EVAC_PATTERN = Pattern.compile("\\[泥土商店\\] 第 (\\d+) 層撤離，(\\d+) 件 \\+([\\d,]+)\\$");

    // 今日數據
    public static final Map<String, Long> BASELINE_STATS = new HashMap<>();
    public static final Map<String, Long> CURRENT_STATS = new HashMap<>();

    // 昨天數據
    public static final Map<String, Long> YESTERDAY_BASELINE = new HashMap<>();
    public static final Map<String, Long> YESTERDAY_CURRENT = new HashMap<>();
    public static final Map<String, Long> YESTERDAY_MAP_STATS = new HashMap<>();

    // 維持原存檔路徑不變
    private static final Path CONFIG_FILE = FabricLoader.getInstance().getConfigDir().resolve("dirthelper_daily_stats.json");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public static class ConfigData {
        String date = "";
        String yesterdayDate = "";
        long maxAutoSellPriceThreshold = 10000;
        boolean mapTitleNotificationEnabled = false;

        Map<String, Long> baseline = new HashMap<>();
        Map<String, Long> current = new HashMap<>();
        Map<String, Long> mapStats = new HashMap<>();

        Map<String, Long> yesterdayBaseline = new HashMap<>();
        Map<String, Long> yesterdayCurrent = new HashMap<>();
        Map<String, Long> yesterdayMapStats = new HashMap<>();
    }

    public record StatMeta(String category, String displayName, String key) {}
    public static final List<StatMeta> METAS = new ArrayList<>();

    private static final Map<String, Map<String, Pattern>> CATEGORY_PATTERNS = new LinkedHashMap<>();

    private static boolean pendingDailyCommand = false;
    private static boolean pendingAutoScan = false;
    private static boolean isMidnightReset = false;
    private static long scanDelayTimer = 0;
    private static int scanTimeoutTicks = 0;

    static {
        reg("⛏️ 挖土", "挖土數據", "泥土數量", "挖土_泥土", "泥土數量:\\s*(\\d+)");
        reg("⛏️ 挖土", "挖土數據", "挖土寶箱", "挖土_寶箱", "寶箱數量:\\s*(\\d+)");

        reg("⛏️ 挖礦", "挖礦數據", "採礦總數", "挖礦_總數", "總數量:\\s*(\\d+)");
        reg("⛏️ 挖礦", "挖礦數據", "挖礦寶箱", "挖礦_寶箱", "寶箱數量:\\s*(\\d+)");

        reg("🌾 農耕", "農耕數據", "農耕總數", "農耕_總數", "總數量:\\s*(\\d+)");
        reg("🌾 農耕", "農耕數據", "農耕寶箱", "農耕_寶箱", "寶箱數量:\\s*(\\d+)");

        reg("🏹 狩獵", "狩獵數據", "狩獵總數", "狩獵_總數", "總數量:\\s*(\\d+)");
        reg("🏹 狩獵", "狩獵數據", "擊殺菁英", "狩獵_菁英", "菁英數量:\\s*(\\d+)");
        reg("🏹 狩獵", "狩獵數據", "狩獵寶箱", "狩獵_寶箱", "寶箱數量:\\s*(\\d+)");

        reg("🎣 釣魚", "釣魚數據", "釣魚總數", "釣魚_總數", "總數量:\\s*(\\d+)");
        reg("🎣 釣魚", "釣魚數據", "巨大化魚", "釣魚_巨大化", "巨大化數量:\\s*(\\d+)");
        reg("🎣 釣魚", "釣魚數據", "釣魚寶箱", "釣魚_寶箱", "寶箱數量:\\s*(\\d+)");

        // 新增：潛水數據
        reg("🤿 潛水", "潛水數據", "帶上岸", "潛水_帶上岸", "帶上岸:\\s*(\\d+)");
        reg("🤿 潛水", "潛水數據", "潛水寶箱", "潛水_寶箱", "寶箱數量:\\s*(\\d+)");

        // 新增：伐木數據
        reg("🪓 伐木", "伐木數據", "木材數量", "伐木_木材", "木材數量:\\s*(\\d+)");
        reg("🪓 伐木", "伐木數據", "伐木寶箱", "伐木_寶箱", "寶箱數量:\\s*(\\d+)");

        reg("🗺️ 尋寶", "尋寶數據", "挖出寶藏", "尋寶_寶藏", "挖出寶藏:\\s*(\\d+)");
        reg("🗺️ 尋寶", "尋寶數據", "獲得寶物", "尋寶_寶物", "寶物數量:\\s*(\\d+)");

        reg("🏺 考古", "考古數據", "出土數量", "考古_出土", "出土數量:\\s*(\\d+)");
        reg("🏺 考古", "考古數據", "考古寶箱", "考古_寶箱", "寶箱數量:\\s*(\\d+)");
        reg("🏺 考古", "考古數據", "古物數量", "考古_古物", "古物數量:\\s*(\\d+)");

        reg("⚔️ 地牢", "地牢數據", "地牢擊殺", "地牢_擊殺", "擊殺數:\\s*(\\d+)");
        reg("⚔️ 地牢", "地牢數據", "帶回遺物", "地牢_遺物", "帶回遺物:\\s*(\\d+)");
        reg("⚔️ 地牢", "地牢數據", "撤離層數", "地牢_撤離", "撤離層數:\\s*(\\d+)");

        reg("🏆 競技", "競技數據", "跑酷點數", "競技_跑酷點數", "跑酷完成點數:\\s*(\\d+)");
        reg("🏆 競技", "競技數據", "跑酷關卡", "競技_跑酷關卡", "跑酷通關關卡:\\s*(\\d+)");
        reg("🏆 競技", "競技數據", "無限跑酷", "競技_無限跑酷", "無限跑酷最高分:\\s*(\\d+)");

        reg("🎲 桌遊", "桌遊數據", "日麻勝場", "桌遊_日麻勝場", "日麻勝場:\\s*(\\d+)");
        reg("🎲 桌遊", "桌遊數據", "日麻最高", "桌遊_日麻最高點", "日麻和牌最高點:\\s*(\\d+)");
        reg("🎲 桌遊", "桌遊數據", "台麻勝場", "桌遊_台麻勝場", "台麻勝場:\\s*(\\d+)");
        reg("🎲 桌遊", "桌遊數據", "台麻最高", "桌遊_台麻最高台", "台麻和牌最高台:\\s*(\\d+)");
        reg("🎲 桌遊", "桌遊數據", "UNO勝場", "桌遊_UNO勝場", "UNO\\s*勝場:\\s*(\\d+)");
        reg("🎲 桌遊", "桌遊數據", "骰局勝場", "桌遊_骰局勝場", "骰局勝場:\\s*(\\d+)");

        reg("📜 其他", "其他數據", "數學答題", "其他_數學答題", "數學答題數:\\s*(\\d+)");

        reg("🗺️ 藏寶圖", "藏寶圖數據", "獲得總數", "藏寶圖_總數", "");
        reg("🗺️ 藏寶圖", "藏寶圖數據", "傳說總計", "藏寶圖_品質_傳說", "");
        reg("🗺️ 藏寶圖", "藏寶圖數據", "古老總計", "藏寶圖_品質_古老", "");
        reg("🗺️ 藏寶圖", "藏寶圖數據", "破舊總計", "藏寶圖_品質_破舊", "");

        String[] acts = {"挖土", "釣魚", "考古", "農耕", "挖礦", "狩獵", "其他"};
        String[] rars = {"破舊", "古老", "傳說"};

        for (String act : acts) {
            for (String rar : rars) {
                reg("🗺️ 藏寶圖", "藏寶圖數據", act + "-" + rar, "藏寶圖_詳細_" + act + "_" + rar, "");
            }
        }
    }

    private static void reg(String category, String cardHeader, String displayName, String key, String regex) {
        METAS.add(new StatMeta(category, displayName, key));
        if (!regex.isEmpty()) {
            CATEGORY_PATTERNS.computeIfAbsent(cardHeader, k -> new LinkedHashMap<>()).put(key, Pattern.compile(regex));
        }
    }

    private DailyStatsTracker() {}

    public static void initialize() {
        if (initialized) return;
        initialized = true;

        loadConfig();
        checkDateReset();

        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
            checkDateReset();
            if (BASELINE_STATS.isEmpty() && !hasScannedToday) {
                pendingAutoScan = true;
                isMidnightReset = false;
                dungeonBlocked = false;
                scanDelayTimer = System.currentTimeMillis() + 3000;
            }
        });

        // 🎯 監聽伺服器聊天訊息
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            String text = message.getString().replaceAll("§.", "").trim();

            // 1. 檢測是否在地牢中限制指令
            if (text.contains("地牢") && text.contains("無法使用指令")) {
                dungeonBlocked = true;
                pendingAutoScan = false;
            }

            // 2. 🎯 安全累加地牢撤離數據 (不受 BASELINE 是否存在 key 的限制)
            Matcher evacMatcher = DUNGEON_EVAC_PATTERN.matcher(text);
            if (evacMatcher.find()) {
                try {
                    long evacuatedFloor = Long.parseLong(evacMatcher.group(1));
                    long itemAmount = Long.parseLong(evacMatcher.group(2));

                    long currentRelics = CURRENT_STATS.getOrDefault("地牢_遺物", BASELINE_STATS.getOrDefault("地牢_遺物", 0L));
                    long currentEvacs = CURRENT_STATS.getOrDefault("地牢_撤離", BASELINE_STATS.getOrDefault("地牢_撤離", 0L));

                    CURRENT_STATS.put("地牢_遺物", currentRelics + itemAmount);
                    CURRENT_STATS.put("地牢_撤離", currentEvacs + evacuatedFloor);

                    saveConfig();
                } catch (Exception ignored) {}
            }

            // 3. 🎯 「重生市」安全區訊息處理：背景純解鎖，僅在今日完全沒記錄過起點時補掃
            if (text.contains("泥土商店") && text.contains("你現在位於")) {
                dungeonBlocked = false; // 解除地牢限制

                if (!hasScannedToday || BASELINE_STATS.isEmpty()) {
                    pendingAutoScan = true;
                    scanDelayTimer = System.currentTimeMillis() + 4000;
                }
            }
        });

        ClientTickEvents.END_CLIENT_TICK.register(DailyStatsTracker::onClientTick);
    }

    private static void loadConfig() {
        if (!Files.exists(CONFIG_FILE)) return;
        try (Reader reader = Files.newBufferedReader(CONFIG_FILE)) {
            ConfigData data = GSON.fromJson(reader, ConfigData.class);
            if (data != null) {
                currentDateStr = data.date != null ? data.date : "";
                yesterdayDateStr = data.yesterdayDate != null ? data.yesterdayDate : "";
                SellBlacklistManager.setMaxAutoSellPriceThreshold(data.maxAutoSellPriceThreshold);
                TreasureMapTracker.setTitleNotificationEnabled(data.mapTitleNotificationEnabled);

                if (data.baseline != null) BASELINE_STATS.putAll(data.baseline);
                if (data.current != null) CURRENT_STATS.putAll(data.current);
                if (data.mapStats != null) TreasureMapTracker.TODAY_MAP_STATS.putAll(data.mapStats);

                if (data.yesterdayBaseline != null) YESTERDAY_BASELINE.putAll(data.yesterdayBaseline);
                if (data.yesterdayCurrent != null) YESTERDAY_CURRENT.putAll(data.yesterdayCurrent);
                if (data.yesterdayMapStats != null) YESTERDAY_MAP_STATS.putAll(data.yesterdayMapStats);

                if (LocalDate.now().toString().equals(currentDateStr) && !BASELINE_STATS.isEmpty()) {
                    hasScannedToday = true;
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public static void saveConfig() {
        try {
            ConfigData data = new ConfigData();
            if (Files.exists(CONFIG_FILE)) {
                try (Reader reader = Files.newBufferedReader(CONFIG_FILE)) {
                    ConfigData loaded = GSON.fromJson(reader, ConfigData.class);
                    if (loaded != null) data = loaded;
                } catch (Exception ignored) {}
            }

            if (!currentDateStr.isEmpty()) data.date = currentDateStr;
            if (!yesterdayDateStr.isEmpty()) data.yesterdayDate = yesterdayDateStr;
            data.maxAutoSellPriceThreshold = SellBlacklistManager.getMaxAutoSellPriceThreshold();
            data.mapTitleNotificationEnabled = TreasureMapTracker.isTitleNotificationEnabled();

            data.baseline = new HashMap<>(BASELINE_STATS);
            data.current = new HashMap<>(CURRENT_STATS);
            data.yesterdayBaseline = new HashMap<>(YESTERDAY_BASELINE);
            data.yesterdayCurrent = new HashMap<>(YESTERDAY_CURRENT);

            data.mapStats = new HashMap<>(TreasureMapTracker.TODAY_MAP_STATS);
            data.yesterdayMapStats = new HashMap<>(YESTERDAY_MAP_STATS);

            try (Writer writer = Files.newBufferedWriter(CONFIG_FILE)) {
                GSON.toJson(data, writer);
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private static void checkDateReset() {
        String today = LocalDate.now().toString();

        if (!currentDateStr.isEmpty() && !today.equals(currentDateStr)) {
            yesterdayDateStr = currentDateStr;
            YESTERDAY_BASELINE.clear();
            YESTERDAY_BASELINE.putAll(BASELINE_STATS);

            YESTERDAY_CURRENT.clear();
            YESTERDAY_CURRENT.putAll(CURRENT_STATS);

            YESTERDAY_MAP_STATS.clear();
            YESTERDAY_MAP_STATS.putAll(TreasureMapTracker.TODAY_MAP_STATS);

            currentDateStr = today;
            BASELINE_STATS.clear();
            CURRENT_STATS.clear();
            TreasureMapTracker.TODAY_MAP_STATS.clear();
            hasScannedToday = false;
            dungeonBlocked = false;

            pendingAutoScan = true;
            isMidnightReset = true;
            scanDelayTimer = System.currentTimeMillis() + 1500;
            saveConfig();
        } else if (currentDateStr.isEmpty()) {
            currentDateStr = today;
            yesterdayDateStr = LocalDate.now().minusDays(1).toString();
        } else if (!BASELINE_STATS.isEmpty()) {
            hasScannedToday = true;
        }
    }

    private static void onClientTick(MinecraftClient client) {
        checkDateReset();

        // 世界/維度切換檢測：離開地牢時重置封鎖
        if (client.world != null) {
            String currentWorld = client.world.getRegistryKey().getValue().toString();
            if (!currentWorld.equals(lastWorldRegistryKey)) {
                lastWorldRegistryKey = currentWorld;
                dungeonBlocked = false;
            }
        }

        // 發送自動掃描指令 (僅在未在地牢中被封鎖時執行)
        if (pendingAutoScan && !dungeonBlocked && System.currentTimeMillis() >= scanDelayTimer) {
            if (client.currentScreen == null) {
                pendingAutoScan = false;
                if (client.getNetworkHandler() != null && client.player != null) {
                    String playerName = client.player.getNameForScoreboard();
                    client.getNetworkHandler().sendChatCommand("profile " + playerName);
                }
            }
        }

        if (client.currentScreen instanceof HandledScreen<?> screen) {
            Text titleText = screen.getTitle();
            String cleanTitle = titleText != null ? titleText.getString().replaceAll("§.", "").trim() : "";

            if (client.player != null) {
                String myName = client.player.getNameForScoreboard();
                if (!myName.isEmpty() && cleanTitle.contains(myName) && cleanTitle.contains("個人資料")) {
                    ScreenHandler handler = screen.getScreenHandler();
                    boolean scannedAny = false;

                    for (Slot slot : handler.slots) {
                        ItemStack stack = slot.getStack();
                        if (!stack.isEmpty()) {
                            if (parseItemStackLore(stack)) {
                                scannedAny = true;
                            }
                        }
                    }

                    if (scannedAny) {
                        boolean firstScan = !hasScannedToday;
                        hasScannedToday = true;
                        dungeonBlocked = false;
                        saveConfig();

                        if (pendingDailyCommand) {
                            pendingDailyCommand = false;
                            scanTimeoutTicks = 0;
                            if (client.player != null) client.player.closeHandledScreen();
                            client.setScreen(new DailyStatsScreen());
                        } else if (scanDelayTimer > 0) {
                            scanDelayTimer = 0;
                            if (client.player != null) {
                                client.player.closeHandledScreen();
                                // 🎯 僅在當天第一次自動紀錄時發送訊息
                                if (firstScan || isMidnightReset) {
                                    String msg = isMidnightReset ?
                                            "✦ [DirtHelper] 新的一天開始了！已自動記錄今日起算基準！" :
                                            "✦ [DirtHelper] 已自動記錄今日數據起算點！";
                                    client.player.sendMessage(Text.literal(msg).formatted(Formatting.GREEN), false);
                                }
                            }
                        }
                    }
                }
            }
        } else if (pendingDailyCommand) {
            scanTimeoutTicks++;
            if (scanTimeoutTicks > 100) {
                pendingDailyCommand = false;
                scanTimeoutTicks = 0;
            }
        }
    }

    private static boolean parseItemStackLore(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;

        String cardHeader = stack.getName().getString().replaceAll("§.", "").trim();
        LoreComponent lore = stack.get(DataComponentTypes.LORE);

        Map<String, Pattern> patternGroup = null;
        for (Map.Entry<String, Map<String, Pattern>> entry : CATEGORY_PATTERNS.entrySet()) {
            if (cardHeader.contains(entry.getKey())) {
                patternGroup = entry.getValue();
                break;
            }
        }

        if (patternGroup == null && lore != null && !lore.lines().isEmpty()) {
            String firstLoreLine = lore.lines().get(0).getString().replaceAll("§.", "").trim();
            for (Map.Entry<String, Map<String, Pattern>> entry : CATEGORY_PATTERNS.entrySet()) {
                if (firstLoreLine.contains(entry.getKey())) {
                    patternGroup = entry.getValue();
                    break;
                }
            }
        }

        if (patternGroup == null || lore == null) return false;

        boolean found = false;
        for (Text lineText : lore.lines()) {
            String line = lineText.getString().replaceAll("§.", "").replaceAll(",", "").trim();

            for (Map.Entry<String, Pattern> entry : patternGroup.entrySet()) {
                String key = entry.getKey();
                Matcher matcher = entry.getValue().matcher(line);

                if (matcher.find()) {
                    long val = Long.parseLong(matcher.group(1));
                    CURRENT_STATS.put(key, val);
                    BASELINE_STATS.putIfAbsent(key, val);
                    found = true;
                }
            }
        }
        return found;
    }

    public static void showToday(MinecraftClient client) {
        if (client == null || client.player == null) return;

        if (client.getNetworkHandler() != null) {
            pendingDailyCommand = true;
            scanTimeoutTicks = 0;
            dungeonBlocked = false;
            String playerName = client.player.getNameForScoreboard();
            client.getNetworkHandler().sendChatCommand("profile " + playerName);
        }
    }
}