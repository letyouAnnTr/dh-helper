package tw.goodw.caculate.mixin;

import net.minecraft.block.BlockState;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.math.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.goodw.caculate.ChatMathHelperClient;

import java.util.HashMap;
import java.util.Map;

@Mixin(ClientWorld.class)
public abstract class ClientWorldMixin {
    @Unique private static final Map<BlockPos, BlockState> caculate$previousStates = new HashMap<>();

    @Inject(method = "handleBlockUpdate", at = @At("HEAD"))
    private void caculate$captureOldState(BlockPos pos, BlockState state, int flags, CallbackInfo ci) {
        ClientWorld world = (ClientWorld)(Object)this;
        caculate$previousStates.put(pos.toImmutable(), world.getBlockState(pos));
    }

    @Inject(method = "handleBlockUpdate", at = @At("TAIL"))
    private void caculate$detectOreBreak(BlockPos pos, BlockState state, int flags, CallbackInfo ci) {
        BlockState old = caculate$previousStates.remove(pos);
        if (old != null) ChatMathHelperClient.onBlockChanged(pos, old, state);
    }
}
