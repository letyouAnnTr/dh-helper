package tw.goodw.caculate.mixin;

import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerInteractionManager;
import net.minecraft.util.math.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import tw.goodw.caculate.ChatMathHelperClient;

@Mixin(ClientPlayerInteractionManager.class)
public abstract class ClientPlayerInteractionManagerMixin {
    @Unique private BlockState caculate$minedState;
    @Unique private BlockPos caculate$minedPos;

    @Inject(method = "breakBlock", at = @At("HEAD"))
    private void caculate$captureMinedBlock(BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        MinecraftClient client = MinecraftClient.getInstance();
        caculate$minedPos = pos.toImmutable();
        caculate$minedState = client.world == null ? null : client.world.getBlockState(pos);
    }

    @Inject(method = "breakBlock", at = @At("TAIL"))
    private void caculate$recordMinedBlock(BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        if (cir.getReturnValueZ() && caculate$minedPos != null && caculate$minedPos.equals(pos) && caculate$minedState != null) {
            ChatMathHelperClient.onOreMined(pos, caculate$minedState);
        }
        caculate$minedPos = null;
        caculate$minedState = null;
    }
}
