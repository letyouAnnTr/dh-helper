package tw.goodw.dirthelper;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.item.tooltip.TooltipType;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

import java.util.List;

public final class AutoBaitReplacer {
    private static boolean initialized = false;
    private static boolean offhandHadBait = false; // 紀錄副手是否處於「啟用自動補充」狀態
    private static long lastSwapTime = 0;
    private static final long SWAP_COOLDOWN_MS = 1_000;

    private AutoBaitReplacer() {}

    public static void initialize() {
        if (initialized) return;
        initialized = true;

        ClientTickEvents.END_CLIENT_TICK.register(AutoBaitReplacer::tick);
    }

    private static void tick(MinecraftClient client) {
        ClientPlayerEntity player = client.player;
        if (player == null || client.interactionManager == null) return;

        ItemStack offHand = player.getOffHandStack();
        ItemStack mainHand = player.getMainHandStack();
        boolean currentIsBait = isBait(offHand, player);

        // 1. 若玩家打開任何選單介面 (如背包 GUI)，且副手不是魚餌 -> 判定手動拿掉，關閉自動補充
        if (client.currentScreen != null) {
            if (!currentIsBait) {
                offhandHadBait = false;
            } else {
                offhandHadBait = true;
            }
            return; // 打開介面時不執行自動補充
        }

        // 2. 若副手裝備了非魚餌物品 (例如盾牌、火把、食物等) -> 取消自動補充
        if (!offHand.isEmpty() && !currentIsBait) {
            offhandHadBait = false;
            return;
        }

        // 3. 若玩家按 F 鍵將魚餌切換到了主手 -> 取消自動補充
        if (isBait(mainHand, player)) {
            offhandHadBait = false;
            return;
        }

        // 4. 若副手目前放著魚餌 -> 保持啟用狀態
        if (currentIsBait) {
            offhandHadBait = true;
            return;
        }

        // 5. 到這裡代表副手為空 (!currentIsBait && offHand.isEmpty())
        // 若 offhandHadBait 為 false (代表手動拿掉或未曾放過)，直接跳過
        if (!offhandHadBait) return;

        // 6. 主手必須持有釣魚竿才觸發自動補充
        if (!mainHand.isOf(Items.FISHING_ROD)) return;

        long now = System.currentTimeMillis();
        if (now - lastSwapTime < SWAP_COOLDOWN_MS) return;

        // 掃描背包尋找魚餌
        int baitSlot = findBaitSlot(player);
        if (baitSlot != -1) {
            lastSwapTime = now;

            client.interactionManager.clickSlot(
                    player.playerScreenHandler.syncId,
                    baitSlot,
                    40, // 40 = OFFHAND
                    SlotActionType.SWAP,
                    player
            );

            player.sendMessage(
                    Text.literal("✦ ").formatted(Formatting.AQUA, Formatting.BOLD)
                            .append(Text.literal("副手魚餌已耗盡，已自動補充背包魚餌！").formatted(Formatting.GREEN)),
                    false
            );
        } else {
            // 背包沒魚餌了，關閉自動補充狀態，等待下次手動裝備
            offhandHadBait = false;
        }
    }

    private static int findBaitSlot(ClientPlayerEntity player) {
        for (int slot = 9; slot <= 44; slot++) {
            ItemStack stack = player.playerScreenHandler.getSlot(slot).getStack();
            if (isBait(stack, player)) {
                return slot;
            }
        }
        return -1;
    }

    private static boolean isBait(ItemStack stack, ClientPlayerEntity player) {
        if (stack == null || stack.isEmpty()) return false;

        String name = stack.getName().getString();
        if (name.contains("魚餌")) return true;

        try {
            List<Text> tooltip = stack.getTooltip(Item.TooltipContext.DEFAULT, player, TooltipType.BASIC);
            for (Text line : tooltip) {
                String text = line.getString();
                if (text.contains("魚餌") && text.contains("放在副手")) {
                    return true;
                }
            }
        } catch (Exception ignored) {}

        return false;
    }
}