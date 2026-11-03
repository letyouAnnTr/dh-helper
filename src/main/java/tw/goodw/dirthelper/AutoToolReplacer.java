package tw.goodw.dirthelper;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

public final class AutoToolReplacer {
    private static boolean initialized = false;

    private static ToolCategory lastToolCategory = ToolCategory.NONE;
    private static int lastSelectedSlot = -1;

    // 延遲替換機制：防止伺服器同步衝突導致物品彈回
    private static ToolCategory pendingCategory = ToolCategory.NONE;
    private static int pendingTargetHotbarSlot = -1;
    private static int pendingTicks = 0;

    private static long lastSwapTime = 0;
    private static final long SWAP_COOLDOWN_MS = 1_000;

    private enum ToolCategory {
        BRUSH("刷子"),
        FISHING_ROD("釣魚竿"),
        HOE("鋤頭"),
        PICKAXE("鎬子"),
        SHOVEL("鏟子"),
        NONE("");

        final String label;
        ToolCategory(String label) { this.label = label; }
    }

    private AutoToolReplacer() {}

    public static void initialize() {
        if (initialized) return;
        initialized = true;

        ClientTickEvents.END_CLIENT_TICK.register(AutoToolReplacer::tick);
    }

    private static void tick(MinecraftClient client) {
        ClientPlayerEntity player = client.player;
        if (player == null || client.interactionManager == null) return;

        int currentSlot = player.getInventory().getSelectedSlot();
        ItemStack mainHand = player.getMainHandStack();
        ToolCategory currentCategory = getToolCategory(mainHand);
        long now = System.currentTimeMillis();

        // 1. 處理延遲發送的工具替換 (延遲 3 ticks 等待打破封包結算)
        if (pendingCategory != ToolCategory.NONE) {
            pendingTicks--;
            if (pendingTicks <= 0) {
                if (currentSlot == pendingTargetHotbarSlot && player.getMainHandStack().isEmpty()) {
                    int replacementSlot = findReplacementToolSlot(player, pendingCategory);
                    if (replacementSlot != -1) {
                        lastSwapTime = now;
                        client.interactionManager.clickSlot(
                                player.playerScreenHandler.syncId,
                                replacementSlot,
                                pendingTargetHotbarSlot, // 替換至目標快捷欄
                                SlotActionType.SWAP,
                                player
                        );

                        player.sendMessage(
                                Text.literal("✦ ").formatted(Formatting.AQUA, Formatting.BOLD)
                                        .append(Text.literal(pendingCategory.label + " 已損壞，已自動補充背包備用工具！").formatted(Formatting.GREEN)),
                                false
                        );
                    }
                }
                pendingCategory = ToolCategory.NONE;
                pendingTargetHotbarSlot = -1;
            }
            return;
        }

        // 2. 偵測工具打破：上一刻手持工具、同欄位、這一刻變為空手
        if (lastSelectedSlot == currentSlot
                && lastToolCategory != ToolCategory.NONE
                && mainHand.isEmpty()
                && (now - lastSwapTime > SWAP_COOLDOWN_MS)) {

            // 排程延遲 3 ticks 後才執行替換
            pendingCategory = lastToolCategory;
            pendingTargetHotbarSlot = currentSlot;
            pendingTicks = 3;
        }

        lastSelectedSlot = currentSlot;
        lastToolCategory = currentCategory;
    }

    private static ToolCategory getToolCategory(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return ToolCategory.NONE;
        if (stack.isOf(Items.BRUSH)) return ToolCategory.BRUSH;
        if (stack.isOf(Items.FISHING_ROD)) return ToolCategory.FISHING_ROD;
        if (stack.isIn(ItemTags.HOES)) return ToolCategory.HOE;
        if (stack.isIn(ItemTags.PICKAXES)) return ToolCategory.PICKAXE;
        if (stack.isIn(ItemTags.SHOVELS)) return ToolCategory.SHOVEL;
        return ToolCategory.NONE;
    }

    private static int findReplacementToolSlot(ClientPlayerEntity player, ToolCategory targetCategory) {
        for (int slot = 9; slot <= 44; slot++) {
            ItemStack stack = player.playerScreenHandler.getSlot(slot).getStack();
            if (getToolCategory(stack) == targetCategory) {
                return slot;
            }
        }
        return -1;
    }
}