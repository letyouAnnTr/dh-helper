package tw.goodw.dirthelper.mixin;

import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerInteractionManager;
import net.minecraft.util.math.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import tw.goodw.dirthelper.DirtHelperClient;

@Mixin(ClientPlayerInteractionManager.class)
public abstract class ClientPlayerInteractionManagerMixin {
    @Unique private BlockState dirtHelper$minedState;
    @Unique private BlockPos dirtHelper$minedPos;

    // ⛏️ 抓取玩家開始破壞方塊時的狀態
    @Inject(method = "breakBlock", at = @At("HEAD"))
    private void dirtHelper$captureMinedBlock(BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        MinecraftClient client = MinecraftClient.getInstance();
        dirtHelper$minedPos = pos.toImmutable();
        dirtHelper$minedState = client.world == null ? null : client.world.getBlockState(pos);
    }

    // ⛏️ 確認方塊已被成功破壞後，觸發礦物重生計時器
    @Inject(method = "breakBlock", at = @At("TAIL"))
    private void dirtHelper$recordMinedBlock(BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        if (cir.getReturnValueZ() && dirtHelper$minedPos != null && dirtHelper$minedPos.equals(pos) && dirtHelper$minedState != null) {
            DirtHelperClient.onOreMined(pos, dirtHelper$minedState);
        }
        dirtHelper$minedPos = null;
        dirtHelper$minedState = null;
    }
}