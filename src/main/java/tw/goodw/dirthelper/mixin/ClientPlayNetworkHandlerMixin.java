package tw.goodw.dirthelper.mixin;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.entity.Entity;
import net.minecraft.network.packet.s2c.play.EntityStatusS2CPacket;
import net.minecraft.network.packet.s2c.play.EntityDamageS2CPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.goodw.dirthelper.DailyStatsTracker;

@Mixin(ClientPlayNetworkHandler.class)
public abstract class ClientPlayNetworkHandlerMixin {
    @Inject(method = "onEntityDamage", at = @At("HEAD"))
    private void dirtHelper$trackLastDamageSource(EntityDamageS2CPacket packet, CallbackInfo ci) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.world == null) return;
        Entity target = client.world.getEntityById(packet.entityId());
        if (target != null) {
            DailyStatsTracker.onEntityDamaged(target, packet.sourceCauseId(), packet.sourceDirectId());
        }
    }

    @Inject(method = "onEntityStatus", at = @At("HEAD"))
    private void dirtHelper$recordLocalMobDeath(EntityStatusS2CPacket packet, CallbackInfo ci) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.world == null) return;
        Entity entity = packet.getEntity(client.world);
        if (entity != null) DailyStatsTracker.onEntityStatus(entity, packet.getStatus());
    }
}
