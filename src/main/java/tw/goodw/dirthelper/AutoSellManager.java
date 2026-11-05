package tw.goodw.dirthelper;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;

import java.util.regex.Pattern;

public final class AutoSellManager {
    private static boolean initialized = false;
    private static boolean enabled = false;
    private static KeyBinding toggleKey;
    private static KeyBinding guiKey;
    private static final Pattern FULL_INV_PATTERN = Pattern.compile("背包已滿");
    private static long lastSellTime = 0;
    private static final long COOLDOWN_MS = 2_000;

    private static final boolean AUTO_DISABLE_ON_UNEQUIP = true;
    private static final long GRACE_PERIOD_MS = 3_000;
    private static long unequippedStartTime = 0;

    private AutoSellManager() {}
    public static void initialize() {
        if (initialized) return;
        initialized = true;

        // 建立單一共用分類，避免重複註冊觸發 Crash
        // 1. 自動出售切換快捷鍵 (Z 鍵)
        toggleKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.dirthelper.auto_sell",
                InputUtil.Type.KEYSYM,
                GLFW.GLFW_KEY_Z,
                DirtHelperClient.DIRT_HELPER_CATEGORY
        ));

        // 2. 開啟黑名單 GUI 快捷鍵 (B 鍵)
        guiKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.dirthelper.sell_blacklist_gui",
                InputUtil.Type.KEYSYM,
                GLFW.GLFW_KEY_B,
                DirtHelperClient.DIRT_HELPER_CATEGORY
        ));

        ClientTickEvents.END_CLIENT_TICK.register(AutoSellManager::tick);
        ClientReceiveMessageEvents.CHAT.register((message, signedMessage, sender, params, receptionTimestamp) -> onMessage(message));
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> onMessage(message));
    }

    private static void tick(MinecraftClient client) {
        ClientPlayerEntity player = client.player;
        if (player == null) return;

        long now = System.currentTimeMillis();

        // 快捷鍵 Z 切換開關
        while (toggleKey.wasPressed()) {
            if (!enabled) {
                if (!AUTO_DISABLE_ON_UNEQUIP || isHoldingTool(player)) {
                    enabled = true;
                    unequippedStartTime = 0;
                    player.sendMessage(Text.literal("✦ 自動出售 (/sell)：").formatted(Formatting.AQUA, Formatting.BOLD)
                            .append(Text.literal("已開啟").formatted(Formatting.GREEN, Formatting.BOLD)), true);
                } else {
                    player.sendMessage(Text.literal("✦ 無法開啟自動出售：請先手持鋤頭、釣魚竿或鏟子！").formatted(Formatting.RED, Formatting.BOLD), true);
                }
            } else {
                enabled = false;
                unequippedStartTime = 0;
                player.sendMessage(Text.literal("✦ 自動出售 (/sell)：").formatted(Formatting.AQUA, Formatting.BOLD)
                        .append(Text.literal("已關閉").formatted(Formatting.RED, Formatting.BOLD)), true);
            }
        }

        // 快捷鍵 B 開啟黑名單 GUI
        while (guiKey.wasPressed()) {
            client.setScreen(new SellBlacklistScreen());
        }

        // 工具緩衝離手關閉檢測
        if (enabled && AUTO_DISABLE_ON_UNEQUIP) {
            if (isHoldingTool(player)) {
                unequippedStartTime = 0;
            } else {
                if (unequippedStartTime == 0) {
                    unequippedStartTime = now;
                } else if (now - unequippedStartTime >= GRACE_PERIOD_MS) {
                    enabled = false;
                    unequippedStartTime = 0;
                    player.sendMessage(Text.literal("✦ 切離工具超過 " + (GRACE_PERIOD_MS / 1000) + " 秒，自動出售已自動關閉").formatted(Formatting.YELLOW), true);
                }
            }
        }

        // ─── 【新增功能】：釣魚時主動偵測背包全滿 ───
        if (enabled && isFishing(player) && isInventoryFull(player)) {
            if (now - lastSellTime >= COOLDOWN_MS) {
                lastSellTime = now;
                SellBlacklistManager.executeProtectedSell(client);
            }
        }
    }

    private static void onMessage(Text message) {
        if (!enabled || message == null) return;
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player == null) return;

        String raw = message.getString().replaceAll("§.", "").trim();

        if (FULL_INV_PATTERN.matcher(raw).find()) {
            long now = System.currentTimeMillis();
            if (now - lastSellTime >= COOLDOWN_MS) {
                lastSellTime = now;
                SellBlacklistManager.executeProtectedSell(client);
            }
        }
    }

    private static boolean isHoldingTool(ClientPlayerEntity player) {
        ItemStack mainHand = player.getMainHandStack();
        if (mainHand.isEmpty()) return false;
        return mainHand.isIn(ItemTags.HOES)
                || mainHand.isIn(ItemTags.SHOVELS)
                || mainHand.isOf(Items.FISHING_ROD);
    }

    // ─── 【新增輔助方法 1】：判斷玩家是否正在釣魚（浮標實體存在） ───
    private static boolean isFishing(ClientPlayerEntity player) {
        return player.fishHook != null;
    }

    // ─── 【新增輔助方法 2】：檢查主背包 (Slot 0 ~ 35) 是否完全填滿 ───
    private static boolean isInventoryFull(ClientPlayerEntity player) {
        for (int i = 0; i < 36; i++) {
            if (player.getInventory().getStack(i).isEmpty()) {
                return false; // 只要有一個欄位是空的，就代表尚未全滿
            }
        }
        return true;
    }
}