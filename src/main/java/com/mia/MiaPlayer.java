package com.mia;

import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.Vec3;

/** Mía: un jugador de verdad (sin cliente) al que el mod mueve y le da órdenes. */
public class MiaPlayer extends ServerPlayer {
    public MiaPlayer(MinecraftServer server, ServerLevel level, GameProfile profile, ClientInformation info) {
        super(server, level, profile, info);
    }

    /** Altura caída: sin cliente el juego no la cuenta, y sin ella no hay críticos ni golpe de mazo. */
    double caida;

    @Override
    public void tick() {
        MinecraftServer server = this.level().getServer();
        if (server != null && server.getTickCount() % 10 == 0) {
            this.connection.resetPosition();
            ((ServerLevel) this.level()).getChunkSource().move(this);
        }
        double antesY = this.getY();
        super.tick();
        this.doTick();
        if (this.onGround() || this.isInWater()) this.caida = 0;
        else if (this.getY() < antesY) this.caida += antesY - this.getY();
        this.fallDistance = this.caida;
    }

    /** Mueve el brazo (en 26.3 hay que indicar la animación del objeto que lleva). */
    public void brazo(InteractionHand mano) {
        this.swing(mano, this.getItemInHand(mano).getAttackAnimation(), false);
    }

    public void parar() {
        this.xxa = 0;
        this.zza = 0;
        this.setSprinting(false);
        this.setJumping(false);
    }

    /** Camina en línea recta hacia un punto (salta si choca con un bloque). */
    public void caminarHacia(Vec3 destino, boolean correr) {
        mirarYAvanzar(destino, correr);
        this.setJumping((this.horizontalCollision && this.onGround()) || this.isInWater());
    }

    /** Camina hacia el siguiente punto de una ruta: además salta si ese punto está más alto. */
    public void caminarRuta(Vec3 destino, boolean correr) {
        mirarYAvanzar(destino, correr);
        boolean subir = destino.y - this.getY() > 0.6;
        this.setJumping((this.onGround() && (subir || this.horizontalCollision)) || this.isInWater());
    }

    /** Salta un hueco: avanza hasta el borde y salta (con carrera si el hueco es de 2). */
    public void saltarHueco(Vec3 destino, boolean correr) {
        mirarYAvanzar(destino, correr);
        double dx = destino.x - this.getX(), dz = destino.z - this.getZ();
        double d = Math.hypot(dx, dz);
        if (d < 0.3) {
            this.zza = 0;
            return;
        }
        BlockPos delante = BlockPos.containing(this.getX() + dx / d * 0.45, this.getY() - 0.5, this.getZ() + dz / d * 0.45);
        boolean borde = this.level().getBlockState(delante).getCollisionShape(this.level(), delante).isEmpty();
        this.setJumping(this.onGround() && (borde || this.horizontalCollision));
    }

    private void mirarYAvanzar(Vec3 destino, boolean correr) {
        double dx = destino.x - this.getX();
        double dz = destino.z - this.getZ();
        float yaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0F;
        this.setYRot(yaw);
        this.setYHeadRot(yaw);
        this.setXRot(0.0F);
        this.zza = 1.0F;
        this.setSprinting(correr);
    }

    /** Para reaparecer tras morir sin guardar el estado "muerta". */
    public void revivir() {
        this.deathTime = 0;
        this.setHealth(this.getMaxHealth());
    }
}
