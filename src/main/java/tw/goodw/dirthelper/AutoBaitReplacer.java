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
    private static boolean offhandHadBait = false; // 紀錄玩家是否曾自行在副手放過魚餌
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
        boolean currentIsBait = isBait(offHand, player);

        // 1. 若玩家自己手動把魚餌放入副手，啟用自動補魚餌機制
        if (currentIsBait) {
            offhandHadBait = true;
            return;
        }

        // 2. 若玩家從未在副手放過魚餌，不自動補充
        if (!offhandHadBait) return;

        // 3. 當副手魚餌用完 (變空手)，且手持釣魚竿時進行補充
        ItemStack mainHand = player.getMainHandStack();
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
            // 背包完全沒魚餌了，關閉補給狀態，等待下次手動放置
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
                if (text.contains("魚餌") || text.contains("放在副手")) {
                    return true;
                }
            }
        } catch (Exception ignored) {}

        return false;
    }
}