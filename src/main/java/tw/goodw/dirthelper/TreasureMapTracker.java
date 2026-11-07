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

    public static boolean isTitleNotificationEnabled() {
        return titleNotificationEnabled;
    }

    public static void setTitleNotificationEnabled(boolean enabled) {
        titleNotificationEnabled = enabled;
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

            // 2. 精細紀錄：活動 + 品質 (例如: 藏寶圖_詳細_挖土_傳說)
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

    private static void triggerEffects(String category, String rarity) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player == null || client.world == null) return;

        // 🎵 播放升級音效：傳說為 Pitch 0.0f，破舊/古老為 Pitch 1.0f
        float pitch = "傳說".equals(rarity) ? 0.0f : 1.0f;
        client.player.playSound(SoundEvents.ENTITY_PLAYER_LEVELUP, 1.0f, pitch);

        // 🎯 只有在開關開啟時才顯示畫面中央 Title 通知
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