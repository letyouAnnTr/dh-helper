package tw.goodw.dirthelper.mixin;

import net.minecraft.block.BlockState;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.registry.Registries;
import net.minecraft.util.math.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.goodw.dirthelper.DirtHelperClient;

import java.util.HashMap;
import java.util.Map;

@Mixin(ClientWorld.class)
public abstract class ClientWorldMixin {
    @Unique private static final Map<BlockPos, BlockState> dirtHelper$previousStates = new HashMap<>();

    @Inject(method = "handleBlockUpdate", at = @At("HEAD"))
    private void dirtHelper$captureOldState(BlockPos pos, BlockState state, int flags, CallbackInfo ci) {
        ClientWorld world = (ClientWorld)(Object)this;
        BlockState oldState = world.getBlockState(pos);
        String id = Registries.BLOCK.getId(oldState.getBlock()).getPath();
        if (id.endsWith("_ore") || id.equals("ancient_debris")
                || id.equals("suspicious_sand") || id.equals("suspicious_gravel")) {
            dirtHelper$previousStates.put(pos.toImmutable(), oldState);
        }
    }

    @Inject(method = "handleBlockUpdate", at = @At("TAIL"))
    private void dirtHelper$detectOreBreak(BlockPos pos, BlockState state, int flags, CallbackInfo ci) {
        BlockState old = dirtHelper$previousStates.remove(pos);
        if (old != null) DirtHelperClient.onBlockChanged(pos, old, state);
    }
}
