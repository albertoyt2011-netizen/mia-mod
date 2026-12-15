package com.mia;

import com.mojang.authlib.GameProfile;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/** Mía: un jugador de verdad (sin cliente) al que el mod mueve y le da órdenes. */
public class MiaPlayer extends ServerPlayer {
    public MiaPlayer(MinecraftServer server, ServerLevel level, GameProfile profile, ClientInformation info) {
        super(server, level, profile, info);
    }

    @Override
    public void tick() {
        MinecraftServer server = this.level().getServer();
        if (server != null && server.getTickCount() % 10 == 0) {
            this.connection.resetPosition();
            ((ServerLevel) this.level()).getChunkSource().move(this);
        }
        super.tick();
        this.doTick();
    }

    public void parar() {
        this.xxa = 0;
        this.zza = 0;
        this.setSprinting(false);
        this.setJumping(false);
    }

    public void caminarHacia(Vec3 destino, boolean correr) {
        double dx = destino.x - this.getX();
        double dz = destino.z - this.getZ();
        float yaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0F;
        this.setYRot(yaw);
        this.setYHeadRot(yaw);
        this.setXRot(0.0F);
        this.zza = 1.0F;
        this.setSprinting(correr);
        this.setJumping((this.horizontalCollision && this.onGround()) || this.isInWater());
    }

    /** Para reaparecer tras morir sin guardar el estado "muerta". */
    public void revivir() {
        this.deathTime = 0;
        this.setHealth(this.getMaxHealth());
    }
}
