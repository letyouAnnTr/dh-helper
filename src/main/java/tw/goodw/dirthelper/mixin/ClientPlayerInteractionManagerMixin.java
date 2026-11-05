package tw.goodw.dirthelper.mixin;

import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerInteractionManager;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.ActionResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import tw.goodw.dirthelper.DailyStatsTracker;
import tw.goodw.dirthelper.DirtHelperClient;

@Mixin(ClientPlayerInteractionManager.class)
public abstract class ClientPlayerInteractionManagerMixin {
    @Unique private BlockState dirtHelper$minedState;
    @Unique private BlockPos dirtHelper$minedPos;


    // ─── 每日統計與動作紀錄 ───
    @Inject(method = "interactBlock", at = @At("HEAD"))
    private void dirtHelper$recordLocalBrush(ClientPlayerEntity player, Hand hand, BlockHitResult hit,
                                             CallbackInfoReturnable<ActionResult> cir) {
        DailyStatsTracker.onLocalBrush(hit.getBlockPos(), player.getStackInHand(hand));
    }

    @Inject(method = "interactItem", at = @At("HEAD"))
    private void dirtHelper$recordCaughtFish(PlayerEntity player, Hand hand,
                                             CallbackInfoReturnable<ActionResult> cir) {
        if (player instanceof ClientPlayerEntity clientPlayer
                && player.getStackInHand(hand).isOf(net.minecraft.item.Items.FISHING_ROD)) {
            DailyStatsTracker.onFishingRodUse(clientPlayer);
        }
    }

    @Inject(method = "breakBlock", at = @At("HEAD"))
    private void dirtHelper$captureMinedBlock(BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        MinecraftClient client = MinecraftClient.getInstance();
        dirtHelper$minedPos = pos.toImmutable();
        dirtHelper$minedState = client.world == null ? null : client.world.getBlockState(pos);
    }

    @Inject(method = "breakBlock", at = @At("TAIL"))
    private void dirtHelper$recordMinedBlock(BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        if (cir.getReturnValueZ() && dirtHelper$minedPos != null && dirtHelper$minedPos.equals(pos) && dirtHelper$minedState != null) {
            DirtHelperClient.onOreMined(pos, dirtHelper$minedState);
        }
        dirtHelper$minedPos = null;
        dirtHelper$minedState = null;
    }
}