package tw.goodw.dirthelper;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.LoreComponent;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import org.lwjgl.glfw.GLFW;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class AutoSellManager {
    private static boolean initialized = false;
    private static boolean enabled = false;
    private static KeyBinding toggleKey;
    private static KeyBinding guiKey;

    private static final Pattern FULL_INV_PATTERN = Pattern.compile("(背包.*(滿|空間不足|無法)|空間不足)");
    private static final Pattern SELL_PRICE_PATTERN = Pattern.compile("可售:\\s*\\$?([\\d,]+)");

    private static long lastSellTime = 0;
    private static final long COOLDOWN_MS = 2_000;

    private static final boolean AUTO_DISABLE_ON_UNEQUIP = true;
    private static final long GRACE_PERIOD_MS = 3_000;
    private static long unequippedStartTime = 0;

    // 🎯 浮標狀態鎖 (記錄上一 Tick 浮標是否存在)
    private static boolean wasBobberActive = false;

    private AutoSellManager() {}

    public static void initialize() {
        if (initialized) return;
        initialized = true;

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
                    player.sendMessage(Text.literal("✦ 無法開啟自動出售：請先手持工具（主手：鋤頭/鎬子/鏟子/釣竿）！").formatted(Formatting.RED, Formatting.BOLD), true);
                }
            } else {
                enabled = false;
                unequippedStartTime = 0;
                player.sendMessage(Text.literal("✦ 自動出售 (/sell)：").formatted(Formatting.AQUA, Formatting.BOLD)
                        .append(Text.literal("已關閉").formatted(Formatting.RED, Formatting.BOLD)), true);
            }
        }

        // 快捷鍵 B 開啟黑名單與門檻 GUI
        while (guiKey.wasPressed()) {
            client.setScreen(new SellBlacklistScreen());
        }

        // 離手切換工具緩衝檢測 (切離工具 3 秒後自動關閉)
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

        // 🎯 精準釣魚邏輯：偵測浮標「拉竿收回 (Retract)」瞬間
        if (enabled && player.getMainHandStack().isOf(Items.FISHING_ROD)) {
            boolean isBobberActive = (player.fishHook != null && !player.fishHook.isRemoved());

            // 當浮標從「存在 (true)」變成「收回/消失 (false)」的瞬間
            if (wasBobberActive && !isBobberActive) {
                // 檢查收竿當下身上背包是否 100% 全滿 (無任何空格)
                if (player.getInventory().getEmptySlot() == -1) {
                    if (now - lastSellTime >= COOLDOWN_MS) {
                        lastSellTime = now;
                        SellBlacklistManager.executeProtectedSell(client);
                    }
                }
            }
            wasBobberActive = isBobberActive;
        } else {
            wasBobberActive = false;
        }
    }

    private static void onMessage(Text message) {
        if (!enabled || message == null) return;
        MinecraftClient client = MinecraftClient.getInstance();
        ClientPlayerEntity player = client.player;
        if (player == null) return;

        String raw = message.getString().replaceAll("§.", "").trim();

        // 挖礦、採集時若系統提示「背包已滿」發送 /sell
        if (FULL_INV_PATTERN.matcher(raw).find()) {
            long now = System.currentTimeMillis();
            if (now - lastSellTime >= COOLDOWN_MS) {
                lastSellTime = now;
                SellBlacklistManager.executeProtectedSell(client);
            }
        }
    }

    /**
     * 判定主手是否手持工作工具 (僅主手)
     */
    private static boolean isHoldingTool(ClientPlayerEntity player) {
        ItemStack mainHand = player.getMainHandStack();
        if (mainHand.isEmpty()) return false;

        return mainHand.isIn(ItemTags.HOES)
                || mainHand.isIn(ItemTags.PICKAXES)
                || mainHand.isIn(ItemTags.SHOVELS)
                || mainHand.isOf(Items.FISHING_ROD);
    }

    /**
     * 判斷物品是否被保護 (手動黑名單 OR 售價超過高價防賣門檻)
     */
    public static boolean isProtected(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;

        // 1. 手動黑名單比對
        if (SellBlacklistManager.isBlacklisted(stack)) return true;

        // 2. Lore 可售金額門檻比對
        long price = extractSellPrice(stack);
        long maxAllowedPrice = SellBlacklistManager.getMaxAutoSellPriceThreshold();

        if (maxAllowedPrice > 0 && price >= maxAllowedPrice) {
            return true;
        }

        return false;
    }

    /**
     * 從物品 Lore 解析 "可售: <數字>"
     */
    public static long extractSellPrice(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return 0;
        LoreComponent lore = stack.get(DataComponentTypes.LORE);
        if (lore == null) return 0;

        for (Text lineText : lore.lines()) {
            String line = lineText.getString().replaceAll("§.", "").trim();
            Matcher matcher = SELL_PRICE_PATTERN.matcher(line);

            if (matcher.find()) {
                try {
                    String cleanPrice = matcher.group(1).replaceAll(",", "");
                    return Long.parseLong(cleanPrice);
                } catch (NumberFormatException ignored) {}
            }
        }
        return 0;
    }
}