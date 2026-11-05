package tw.goodw.dirthelper;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.registry.tag.TagKey;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;

public final class AutoToolSwapper {

    private static boolean enabled = true;

    // 監控釣魚竿損壞狀態
    private static ItemStack lastMainHandStack = ItemStack.EMPTY;
    private static int lastDamage = 0;
    private static int lastMaxDamage = 0;

    private AutoToolSwapper() {}

    public static void initialize() {
        // 【關鍵修復】：改為 START_CLIENT_TICK！
        // 在原版遊戲處理攻擊/挖掘封包之前完成工具切換，防止伺服器防作弊擋下封包
        ClientTickEvents.START_CLIENT_TICK.register(client -> {
            if (!enabled || client.player == null || client.world == null) return;

            ClientPlayerEntity player = client.player;
            PlayerInventory inventory = player.getInventory();
            ItemStack currentStack = player.getMainHandStack();

            // 1. 釣魚竿爆掉自動切換：上一 Tick 為釣魚竿且快損壞，這 Tick 變空手
            if (currentStack.isEmpty() && !lastMainHandStack.isEmpty()) {
                if (lastMainHandStack.isOf(Items.FISHING_ROD) && lastDamage >= lastMaxDamage - 1) {
                    swapToNextFishingRod(inventory);
                }
            }

            // 更新上一 Tick 手持狀態
            if (!currentStack.isEmpty()) {
                lastMainHandStack = currentStack.copy();
                lastDamage = currentStack.getDamage();
                lastMaxDamage = currentStack.getMaxDamage();
            } else {
                lastMainHandStack = ItemStack.EMPTY;
                lastDamage = 0;
                lastMaxDamage = 0;
            }

            // 2. 鋤頭：瞄準即自動切換 (不需按左鍵)
            handleHoeAimSwap(client, player, inventory, currentStack);

            // 3. 鎬子 / 鏟子 / 斧頭：按住挖掘鍵 (左鍵) 時才切換
            if (client.options.attackKey.isPressed()) {
                handleMiningToolSwap(client, player, inventory, currentStack);
            }
        });
    }

    /**
     * 當釣魚竿損壞破裂時，自動切換至快捷欄 (0~8) 中的下一把釣魚竿
     */
    private static void swapToNextFishingRod(PlayerInventory inventory) {
        for (int slot = 0; slot < 9; slot++) {
            ItemStack stack = inventory.getStack(slot);
            if (!stack.isEmpty() && stack.isOf(Items.FISHING_ROD)) {
                inventory.setSelectedSlot(slot);
                return;
            }
        }
    }

    /**
     * 專屬【鋤頭】的瞄準自動切換邏輯 (無需按左鍵)
     */
    private static void handleHoeAimSwap(MinecraftClient client, ClientPlayerEntity player, PlayerInventory inventory, ItemStack currentStack) {
        HitResult hitResult = client.crosshairTarget;

        if (hitResult == null || hitResult.getType() != HitResult.Type.BLOCK) return;

        BlockHitResult blockHit = (BlockHitResult) hitResult;
        BlockState state = client.world.getBlockState(blockHit.getBlockPos());
        if (state.isAir()) return;

        // 【耕地保護】：當瞄準「耕地 (Farmland)」且手上拿著「鋤頭」時鎖定，絕不切換
        if (state.isOf(Blocks.FARMLAND) && !currentStack.isEmpty() && currentStack.isIn(ItemTags.HOES)) {
            return;
        }

        // 僅當目標為農作物 (CROPS) 或 適合鋤頭的方塊 (HOE_MINEABLE) 時處理
        if (state.isIn(BlockTags.CROPS) || state.isIn(BlockTags.HOE_MINEABLE)) {
            // 手上已經是鋤頭，保持鎖定不換
            if (!currentStack.isEmpty() && currentStack.isIn(ItemTags.HOES)) {
                return;
            }

            // 自動切換到快捷欄的第一把鋤頭
            for (int slot = 0; slot < 9; slot++) {
                ItemStack stack = inventory.getStack(slot);
                if (!stack.isEmpty() && stack.isIn(ItemTags.HOES)) {
                    inventory.setSelectedSlot(slot);
                    return;
                }
            }
        }
    }

    /**
     * 【鎬子 / 鏟子 / 斧頭】的挖掘切換邏輯 (按住左鍵且在 Tick 開頭優先預切換)
     */
    private static void handleMiningToolSwap(MinecraftClient client, ClientPlayerEntity player, PlayerInventory inventory, ItemStack currentStack) {
        HitResult hitResult = client.crosshairTarget;

        if (hitResult == null || hitResult.getType() != HitResult.Type.BLOCK) return;

        BlockHitResult blockHit = (BlockHitResult) hitResult;
        BlockState state = client.world.getBlockState(blockHit.getBlockPos());
        if (state.isAir()) return;

        // 【耕地保護】：挖掘耕地時，若手上有鋤頭，防止自動切換成鏟子
        if (state.isOf(Blocks.FARMLAND) && !currentStack.isEmpty() && currentStack.isIn(ItemTags.HOES)) {
            return;
        }

        TagKey<Item> requiredToolTag = null;

        if (state.isIn(BlockTags.PICKAXE_MINEABLE)) {
            requiredToolTag = ItemTags.PICKAXES;
        } else if (state.isIn(BlockTags.SHOVEL_MINEABLE)) {
            requiredToolTag = ItemTags.SHOVELS;
        } else if (state.isIn(BlockTags.AXE_MINEABLE)) {
            requiredToolTag = ItemTags.AXES;
        }

        if (requiredToolTag == null) return;

        // 手上已有合適工具，不做任何改變 (防止發送重複切換封包)
        if (!currentStack.isEmpty() && currentStack.isIn(requiredToolTag)) {
            return;
        }

        // 尋找快捷欄 (0~8) 裡的對應工具並切換
        for (int slot = 0; slot < 9; slot++) {
            ItemStack stack = inventory.getStack(slot);
            if (!stack.isEmpty() && stack.isIn(requiredToolTag)) {
                inventory.setSelectedSlot(slot);
                return;
            }
        }
    }

    public static void setEnabled(boolean state) {
        enabled = state;
    }

    public static boolean isEnabled() {
        return enabled;
    }
}