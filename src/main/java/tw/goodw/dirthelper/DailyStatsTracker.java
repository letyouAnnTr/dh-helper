package tw.goodw.dirthelper;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.LoreComponent;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.slot.Slot;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.math.BlockPos;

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
    private static boolean tutorialCompleted = false; // 🎯 教學紀錄標籤

    public static final Map<String, Long> BASELINE_STATS = new HashMap<>();
    public static final Map<String, Long> CURRENT_STATS = new HashMap<>();

    private static final Path CONFIG_FILE = FabricLoader.getInstance().getConfigDir().resolve("dirthelper_daily_stats.json");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private static class ConfigData {
        String date = "";
        boolean tutorialCompleted = false; // JSON 存檔相容
        Map<String, Long> baseline = new HashMap<>();
        Map<String, Long> current = new HashMap<>();
    }

    public record StatMeta(String category, String displayName, String key) {}
    public static final List<StatMeta> METAS = new ArrayList<>();

    private static final Map<String, Map<String, Pattern>> CATEGORY_PATTERNS = new LinkedHashMap<>();

    private static boolean pendingDailyCommand = false;
    private static boolean pendingAutoScan = false;
    private static boolean isMidnightReset = false;
    private static boolean pendingTutorialPopup = false;
    private static long scanDelayTimer = 0;
    private static int scanTimeoutTicks = 0;

    static {
        // ⛏️ 挖土數據
        reg("⛏️ 挖土", "挖土數據", "泥土數量", "挖土_泥土", "泥土數量:\\s*(\\d+)");
        reg("⛏️ 挖土", "挖土數據", "挖土寶箱", "挖土_寶箱", "寶箱數量:\\s*(\\d+)");

        // ⛏️ 挖礦數據
        reg("⛏️ 挖礦", "挖礦數據", "採礦總數", "挖礦_總數", "總數量:\\s*(\\d+)");
        reg("⛏️ 挖礦", "挖礦數據", "挖礦寶箱", "挖礦_寶箱", "寶箱數量:\\s*(\\d+)");

        // 🌾 農耕數據
        reg("🌾 農耕", "農耕數據", "農耕總數", "農耕_總數", "總數量:\\s*(\\d+)");
        reg("🌾 農耕", "農耕數據", "農耕寶箱", "農耕_寶箱", "寶箱數量:\\s*(\\d+)");

        // 🏹 狩獵數據
        reg("🏹 狩獵", "狩獵數據", "狩獵總數", "狩獵_總數", "總數量:\\s*(\\d+)");
        reg("🏹 狩獵", "狩獵數據", "擊殺菁英", "狩獵_菁英", "菁英數量:\\s*(\\d+)");
        reg("🏹 狩獵", "狩獵數據", "狩獵寶箱", "狩獵_寶箱", "寶箱數量:\\s*(\\d+)");

        // 🎣 釣魚數據
        reg("🎣 釣魚", "釣魚數據", "釣魚總數", "釣魚_總數", "總數量:\\s*(\\d+)");
        reg("🎣 釣魚", "釣魚數據", "巨大化魚", "釣魚_巨大化", "巨大化數量:\\s*(\\d+)");
        reg("🎣 釣魚", "釣魚數據", "釣魚寶箱", "釣魚_寶箱", "寶箱數量:\\s*(\\d+)");

        // 🗺️ 尋寶數據
        reg("🗺️ 尋寶", "尋寶數據", "挖出寶藏", "尋寶_寶藏", "挖出寶藏:\\s*(\\d+)");
        reg("🗺️ 尋寶", "尋寶數據", "獲得寶物", "尋寶_寶物", "寶物數量:\\s*(\\d+)");

        // 🏺 考古數據
        reg("🏺 考古", "考古數據", "出土數量", "考古_出土", "出土數量:\\s*(\\d+)");
        reg("🏺 考古", "考古數據", "考古寶箱", "考古_寶箱", "寶箱數量:\\s*(\\d+)");
        reg("🏺 考古", "考古數據", "古物數量", "考古_古物", "古物數量:\\s*(\\d+)");

        // ⚔️ 地牢數據
        reg("⚔️ 地牢", "地牢數據", "地牢擊殺", "地牢_擊殺", "擊殺數:\\s*(\\d+)");
        reg("⚔️ 地牢", "地牢數據", "帶回遺物", "地牢_遺物", "帶回遺物:\\s*(\\d+)");
        reg("⚔️ 地牢", "地牢數據", "撤離層數", "地牢_撤離", "撤離層數:\\s*(\\d+)");

        // 🏆 競技數據
        reg("🏆 競技", "競技數據", "跑酷點數", "競技_跑酷點數", "跑酷完成點數:\\s*(\\d+)");
        reg("🏆 競技", "競技數據", "跑酷關卡", "競技_跑酷關卡", "跑酷通關關卡:\\s*(\\d+)");
        reg("🏆 競技", "競技數據", "無限跑酷", "競技_無限跑酷", "無限跑酷最高分:\\s*(\\d+)");
        reg("🏆 競技", "競技數據", "水果盒子", "競技_水果盒子", "水果盒子最高分:\\s*(\\d+)");
        reg("🏆 競技", "競技數據", "牆上有洞", "競技_牆上有洞", "牆上有洞最高分:\\s*(\\d+)");

        // 🎲 桌遊數據[cite: 6]
        reg("🎲 桌遊", "桌遊數據", "日麻勝場", "桌遊_日麻勝場", "日麻勝場:\\s*(\\d+)");
        reg("🎲 桌遊", "桌遊數據", "台麻勝場", "桌遊_台麻勝場", "台麻勝場:\\s*(\\d+)");
        reg("🎲 桌遊", "桌遊數據", "UNO 勝場", "桌遊_UNO勝場", "UNO\\s*勝場:\\s*(\\d+)");
        reg("🎲 桌遊", "桌遊數據", "骰局勝場", "桌遊_骰局勝場", "骰局勝場:\\s*(\\d+)");

        // 📜 其他數據[cite: 5]
        reg("📜 其他", "其他數據", "數學答題", "其他_數學答題", "數學答題數:\\s*(\\d+)");
        reg("📜 其他", "其他數據", "Minecraftle", "其他_解謎", "Minecraftle\\s*解謎:\\s*(\\d+)");
    }

    private static void reg(String category, String cardHeader, String displayName, String key, String regex) {
        METAS.add(new StatMeta(category, displayName, key));
        CATEGORY_PATTERNS.computeIfAbsent(cardHeader, k -> new LinkedHashMap<>()).put(key, Pattern.compile(regex));
    }

    private DailyStatsTracker() {}

    public static void initialize() {
        if (initialized) return;
        initialized = true;

        loadConfig();
        checkDateReset();

        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
            checkDateReset();
            if (BASELINE_STATS.isEmpty()) {
                pendingAutoScan = true;
                isMidnightReset = false;
                scanDelayTimer = System.currentTimeMillis() + 3000;
            }

            // 🎯 若從未完成教學，排定登入 4.5 秒後跳出教學介面
            if (!tutorialCompleted) {
                pendingTutorialPopup = true;
            }
        });

        ClientTickEvents.END_CLIENT_TICK.register(DailyStatsTracker::onClientTick);
    }

    public static void recordBlockTransition(BlockPos pos, BlockState oldState, BlockState newState) {}
    public static void recordMinedBlock(BlockState state, ItemStack tool) {}

    public static void setTutorialCompleted(boolean value) {
        tutorialCompleted = value;
        saveConfig();
    }

    private static void loadConfig() {
        if (!Files.exists(CONFIG_FILE)) return;
        try (Reader reader = Files.newBufferedReader(CONFIG_FILE)) {
            ConfigData data = GSON.fromJson(reader, ConfigData.class);
            if (data != null) {
                currentDateStr = data.date != null ? data.date : "";
                tutorialCompleted = data.tutorialCompleted;
                if (data.baseline != null) BASELINE_STATS.putAll(data.baseline);
                if (data.current != null) CURRENT_STATS.putAll(data.current);
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private static void saveConfig() {
        try {
            ConfigData data = new ConfigData();
            data.date = currentDateStr;
            data.tutorialCompleted = tutorialCompleted;
            data.baseline = BASELINE_STATS;
            data.current = CURRENT_STATS;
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
            currentDateStr = today;
            BASELINE_STATS.clear();
            CURRENT_STATS.clear();

            pendingAutoScan = true;
            isMidnightReset = true;
            scanDelayTimer = System.currentTimeMillis() + 1500;
            saveConfig();
        } else if (currentDateStr.isEmpty()) {
            currentDateStr = today;
            saveConfig();
        }
    }

    private static void onClientTick(MinecraftClient client) {
        checkDateReset();

        // 登入自動掃描觸發
        if (pendingAutoScan && System.currentTimeMillis() >= scanDelayTimer) {
            if (client.currentScreen == null) {
                pendingAutoScan = false;
                if (client.getNetworkHandler() != null && client.player != null) {
                    String playerName = client.player.getNameForScoreboard();
                    client.getNetworkHandler().sendChatCommand("profile " + playerName);
                }
            }
        }

        // 🎯 首次登入教學跳出觸發 (避開其他視窗)
        if (pendingTutorialPopup && System.currentTimeMillis() >= scanDelayTimer + 1500) {
            if (client.currentScreen == null) {
                pendingTutorialPopup = false;
                client.setScreen(new DirtHelperTutorialScreen());
            }
        }

        if (client.currentScreen instanceof HandledScreen<?> screen) {
            Text titleText = screen.getTitle();
            String cleanTitle = titleText != null ? titleText.getString().replaceAll("§.", "").trim() : "";

            if (cleanTitle.contains("個人資料") || (client.player != null && cleanTitle.contains(client.player.getNameForScoreboard()))) {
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
                            String msg = isMidnightReset ?
                                    "✦ [DirtHelper] 新的一天開始了！已自動記錄今日起算基準！" :
                                    "✦ [DirtHelper] 已自動記錄今日數據起算點！";
                            client.player.sendMessage(Text.literal(msg).formatted(Formatting.GREEN), false);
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
            String playerName = client.player.getNameForScoreboard();
            client.getNetworkHandler().sendChatCommand("profile " + playerName);
        }
    }
}