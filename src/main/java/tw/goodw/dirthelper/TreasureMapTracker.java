package tw.goodw.dirthelper;

import net.minecraft.client.MinecraftClient;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class TreasureMapTracker {

    private static final Pattern MAP_PATTERN = Pattern.compile("[泥土商店] 你(.+?)(破舊|古老|傳說)藏寶圖！");
    public static final Map<String, Long> TODAY_MAP_STATS = new HashMap<>();

    public static void onChatMessage(String rawMessage) {
        if (!rawMessage.contains("藏寶圖！")) return;

        Matcher matcher = MAP_PATTERN.matcher(rawMessage);
        if (matcher.find()) {
            String actionText = matcher.group(1);
            String rarity = matcher.group(2); // 破舊 / 古老 / 傳說
            String category = parseCategory(actionText); // 考古 / 釣魚 / 挖土 / 農耕 / 挖礦 / 狩獵

            String sourceKey = "藏寶圖_來源_" + category;
            String rarityKey = "藏寶圖_品質_" + rarity;
            String detailKey = "藏寶圖_詳細_" + category + "_" + rarity;

            addStat(sourceKey);
            addStat(rarityKey);
            addStat(detailKey);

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

        Formatting rarityColor;

        switch (rarity) {
            case "傳說" -> {
                rarityColor = Formatting.GOLD;
                client.world.playSound(client.player, client.player.getBlockPos(),
                        SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundCategory.PLAYERS, 1.0f, 1.0f);
            }
            case "古老" -> {
                rarityColor = Formatting.LIGHT_PURPLE;
                client.world.playSound(client.player, client.player.getBlockPos(),
                        SoundEvents.ENTITY_PLAYER_LEVELUP, SoundCategory.PLAYERS, 0.9f, 1.0f);
            }
            default -> {
                rarityColor = Formatting.YELLOW;
                client.world.playSound(client.player, client.player.getBlockPos(),
                        SoundEvents.ENTITY_EXPERIENCE_ORB_PICKUP, SoundCategory.PLAYERS, 1.0f, 0.8f);
            }
        }

        client.inGameHud.setTitleTicks(10, 40, 10);
        client.inGameHud.setTitle(Text.literal("✦ 尋獲藏寶圖！ ✦").formatted(rarityColor, Formatting.BOLD));
        client.inGameHud.setSubtitle(Text.literal("獲得 [" + category + "] " + rarity + "藏寶圖").formatted(Formatting.WHITE));
    }
}