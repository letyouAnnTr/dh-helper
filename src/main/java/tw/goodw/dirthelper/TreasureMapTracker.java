package tw.goodw.dirthelper;

import net.minecraft.client.MinecraftClient;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class TreasureMapTracker {

    private static final Pattern MAP_PATTERN = Pattern.compile("^\\[泥土商店\\] 你(.+?)(破舊|古老|傳說)藏寶圖！");
    public static final Map<String, Long> TODAY_MAP_STATS = new HashMap<>();

    // 🎯 Title 畫面通知開關 (預設關閉)
    private static boolean titleNotificationEnabled = false;

    // 🎵 階梯升音「燈燈燈燈」音效陣列 (0.5 -> 0.6 -> 0.7 -> 0.8)
    private static int remainingSoundCount = 0;
    private static int soundDelayTicks = 0;
    private static final float[] ASCENDING_PITCHES = {0.5f, 0.6f, 0.7f, 0.8f};

    public static boolean isTitleNotificationEnabled() {
        return titleNotificationEnabled;
    }

    public static void setTitleNotificationEnabled(boolean enabled) {
        titleNotificationEnabled = enabled;
    }

    // 🎯 每 Tick 呼叫一次，順序播放 Pitch 0.5 -> 0.6 -> 0.7 -> 0.8 (僅破舊與古老)
    public static void tick() {
        if (remainingSoundCount > 0) {
            if (soundDelayTicks <= 0) {
                MinecraftClient client = MinecraftClient.getInstance();
                if (client.player != null) {
                    int index = 4 - remainingSoundCount;
                    float pitch = ASCENDING_PITCHES[index];
                    client.player.playSound(SoundEvents.BLOCK_NOTE_BLOCK_BIT.value(), 1.0f, pitch);
                }
                remainingSoundCount--;
                soundDelayTicks = 2; // 間隔 2 Ticks (0.1秒)
            } else {
                soundDelayTicks--;
            }
        }
    }

    public static void onChatMessage(String rawMessage) {
        if (rawMessage == null) return;

        String cleanMsg = rawMessage.replaceAll("§.", "").trim();
        if (!cleanMsg.startsWith("[泥土商店]") || !cleanMsg.contains("藏寶圖！")) return;

        Matcher matcher = MAP_PATTERN.matcher(cleanMsg);
        if (matcher.find()) {
            String actionText = matcher.group(1);
            String rarity = matcher.group(2); // 破舊 / 古老 / 傳說
            String category = parseCategory(actionText); // 考古 / 釣魚 / 挖土 / 農耕 / 挖礦 / 狩獵 / 其他

            // 1. 總數與品質總計
            addStat("藏寶圖_總數");
            addStat("藏寶圖_品質_" + rarity);
            addStat("藏寶圖_來源_" + category);

            // 2. 精細紀錄
            addStat("藏寶圖_詳細_" + category + "_" + rarity);

            triggerEffects(category, rarity);
            DailyStatsTracker.saveConfig();
        }
    }

    private static void addStat(String key) {
        TODAY_MAP_STATS.put(key, TODAY_MAP_STATS.getOrDefault(key, 0L) + 1);
        DailyStatsTracker.CURRENT_STATS.put(key, DailyStatsTracker.CURRENT_STATS.getOrDefault(key, 0L) + 1);
    }

    private static String parseCategory(String actionText) {
        if (actionText.contains("沙土")) return "考古";
        if (actionText.contains("釣起")) return "釣魚";
        if (actionText.contains("土裡")) return "挖土";
        if (actionText.contains("田裡")) return "農耕";
        if (actionText.contains("礦石")) return "挖礦";
        if (actionText.contains("獵物")) return "狩獵";
        return "其他";
    }

    public static void triggerEffects(String category, String rarity) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player == null || client.world == null) return;

        // 🎯 音效處理：僅破舊 & 古老觸發 0.5 -> 0.6 -> 0.7 -> 0.8 階梯音效；傳說完全靜音
        if (!"傳說".equals(rarity)) {
            remainingSoundCount = 4;
            soundDelayTicks = 0; // 立即響第一聲 (Pitch 0.5)
        }

        // 🎯 畫面中央 Title 通知 (若開啟則顯示)
        if (titleNotificationEnabled) {
            Formatting rarityColor = switch (rarity) {
                case "傳說" -> Formatting.GOLD;
                case "古老" -> Formatting.LIGHT_PURPLE;
                default -> Formatting.YELLOW;
            };

            client.inGameHud.setTitleTicks(10, 40, 10);
            client.inGameHud.setTitle(Text.literal("✦ 尋獲藏寶圖！ ✦").formatted(rarityColor, Formatting.BOLD));
            client.inGameHud.setSubtitle(Text.literal("獲得 [" + category + "] " + rarity + "藏寶圖").formatted(Formatting.WHITE));
        }
    }
}