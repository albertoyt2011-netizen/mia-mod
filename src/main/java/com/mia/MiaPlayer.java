package com.mia;

import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.GameType;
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
        // sin cliente nadie confirma el cambio de dimensión: se queda invulnerable
        if (this.isChangingDimension()) {
            this.hasChangedDimension();
            this.setGameMode(GameType.SURVIVAL);
        }
        frenarAlBorde();
        double antesY = this.getY();
        super.tick();
        this.doTick();
        if (this.onGround() || this.isInWater()) this.caida = 0;
        else if (this.getY() < antesY) this.caida += antesY - this.getY();
        this.fallDistance = this.caida;
    }

    /** Aparta la vista si está mirando a un enderman tranquilo. Devuelve true si la movió. */
    public boolean noMirarEndermans() {
        Vec3 ojos = this.getEyePosition();
        for (Mob m : this.level().getEntitiesOfClass(Mob.class, this.getBoundingBox().inflate(64),
                m -> BuiltInRegistries.ENTITY_TYPE.getKey(m.getType()).getPath().equals("enderman"))) {
            Vec3 hacia = m.getEyePosition().subtract(ojos).normalize();
            if (m.getTarget() != this && this.getViewVector(1.0F).dot(hacia) > 0.97
                    && MiaRuta.ver((ServerLevel) this.level(), ojos, m.getEyePosition())) {
                this.setXRot(hacia.y < -0.5 ? -60.0F : 70.0F);
                return true;
            }
        }
        return false;
    }

    /** Está saltando un hueco a propósito. */
    private boolean saltando;

    /** No camina hacia una caída peligrosa: se agacha y se para en el borde. */
    private void frenarAlBorde() {
        if (this.saltando || this.zza == 0 || !this.onGround() || this.isInWater()) return;
        double rad = Math.toRadians(this.getYRot()), paso = this.zza > 0 ? 0.6 : -0.6;
        BlockPos delante = BlockPos.containing(this.getX() - Math.sin(rad) * paso, this.getY(),
            this.getZ() + Math.cos(rad) * paso);
        if (!this.level().getBlockState(delante).getCollisionShape(this.level(), delante).isEmpty()) return;
        if (!MiaPuente.caida(this.level(), delante)) return;
        this.zza = 0;
        this.setJumping(false);
        this.setSprinting(false);
        this.setShiftKeyDown(true);
        this.setDeltaMovement(0, this.getDeltaMovement().y, 0);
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
        this.setShiftKeyDown(false);
        this.saltando = false;
    }

    /** Camina en línea recta hacia un punto (salta si choca con un bloque). */
    public void caminarHacia(Vec3 destino, boolean correr) {
        mirarYAvanzar(destino, correr);
        this.setJumping((this.horizontalCollision && this.onGround()) || this.isInWater());
    }

    /** Camina hacia el siguiente punto de una ruta: además salta si ese punto está más alto. */
    public void caminarRuta(Vec3 destino, boolean correr) {
        mirarYAvanzar(destino, correr);
        double cerca = Math.hypot(destino.x - this.getX(), destino.z - this.getZ());
        boolean subir = destino.y - this.getY() > 0.6 && cerca < 1.8;
        this.setJumping((this.onGround() && (subir || this.horizontalCollision)) || this.isInWater());
    }

    /** Salta un hueco: avanza hasta el borde y salta (con carrera si el hueco es de 2). */
    public void saltarHueco(Vec3 destino, boolean correr) {
        mirarYAvanzar(destino, correr);
        this.saltando = true;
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

    /** Gira de forma natural (no de golpe) hacia el destino y avanza; si tiene que dar media vuelta, gira primero. */
    private void mirarYAvanzar(Vec3 destino, boolean correr) {
        double dx = destino.x - this.getX();
        double dz = destino.z - this.getZ();
        float objetivo = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0F;
        float dif = Mth.wrapDegrees(objetivo - this.getYRot());
        float yaw = this.getYRot() + Mth.clamp(dif, -45.0F, 45.0F);
        this.setYRot(yaw);
        this.setYHeadRot(yaw);
        float xr = this.getXRot();
        this.setXRot(xr + Mth.clamp(-xr, -20.0F, 20.0F)); // endereza la cabeza poco a poco
        this.zza = Math.abs(dif) > 75.0F ? 0.0F : 1.0F;
        this.setSprinting(correr && Math.abs(dif) < 30.0F);
    }

    /** Para reaparecer tras morir sin guardar el estado "muerta". */
    public void revivir() {
        this.deathTime = 0;
        this.setHealth(this.getMaxHealth());
    }
}
