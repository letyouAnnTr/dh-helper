package tw.goodw.dirthelper;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

public final class SellBlacklistManager {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("dirt_helper/sell_blacklist.json");
    private static final Set<String> BLACKLIST = new HashSet<>();
    // 🎯 1. 新增高價防賣門檻金額欄位 (預設 10000)
    private static long maxAutoSellPriceThreshold = 10000;

    // 🎯 2. 補上 Getter 方法
    public static long getMaxAutoSellPriceThreshold() {
        return maxAutoSellPriceThreshold;
    }

    // 🎯 3. 補上 Setter 方法 (更新時自動同步存檔)
    public static void setMaxAutoSellPriceThreshold(long threshold) {
        maxAutoSellPriceThreshold = threshold;
        DailyStatsTracker.saveConfig();
    }
    private SellBlacklistManager() {}

    public static void initialize() {
        load();
    }

    public static boolean isBlacklisted(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        String id = Registries.ITEM.getId(stack.getItem()).toString();
        return BLACKLIST.contains(id);
    }

    public static void toggleBlacklist(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return;
        String id = Registries.ITEM.getId(stack.getItem()).toString();
        if (BLACKLIST.contains(id)) {
            BLACKLIST.remove(id);
        } else {
            BLACKLIST.add(id);
        }
        save();
    }

    /**
     * 執行 /sell 防護：若背包內包含黑名單保護物品，直接中止並取消發送 /sell
     */
    public static void executeProtectedSell(MinecraftClient client) {
        ClientPlayerEntity player = client.player;
        if (player == null || player.networkHandler == null) return;

        // 檢查玩家背包 0~35 欄位 (包含快捷欄 0~8 與主背包 9~35)
        for (int i = 0; i < 36; i++) {
            ItemStack stack = player.getInventory().getStack(i);
            if (isBlacklisted(stack)) {
                // 發現黑名單物品：發送提示並完全中止出售指令
                player.sendMessage(
                        Text.literal("✦ ").formatted(Formatting.AQUA, Formatting.BOLD)
                                .append(Text.literal("自動出售已中止：背包內含有保護物品 [").formatted(Formatting.RED))
                                .append(stack.getName().copy().formatted(Formatting.GOLD))
                                .append(Text.literal("]！").formatted(Formatting.RED)),
                        false
                );
                return; // 直接 return，不執行下方 sendChatCommand
            }
        }

        // 背包內完全沒有黑名單物品才發送 /sell 指令
        player.networkHandler.sendChatCommand("sell");
    }

    private static void load() {
        if (!Files.exists(FILE)) return;
        try {
            Set<String> loaded = GSON.fromJson(Files.readString(FILE), new TypeToken<Set<String>>() {}.getType());
            if (loaded != null) BLACKLIST.addAll(loaded);
        } catch (IOException ignored) {}
    }

    private static void save() {
        try {
            Files.createDirectories(FILE.getParent());
            Files.writeString(FILE, GSON.toJson(BLACKLIST));
        } catch (IOException ignored) {}
    }
}