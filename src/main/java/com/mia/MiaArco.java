package com.mia;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.Comparator;
import java.util.Set;

/** Arco: cristales del End, el dragón y monstruos a distancia. */
final class MiaArco {
    private static final Set<String> NO_DISPARAR = Set.of("enderman", "zombified_piglin", "piglin");

    private MiaArco() {}

    /** Un tick con el arco. Devuelve true si está apuntando. */
    static boolean disparar(MiaManager.Companion c, MiaPlayer mia, ServerPlayer owner, long ahora) {
        ServerLevel nivel = (ServerLevel) mia.level();
        boolean tensando = mia.isUsingItem() && mia.getUseItem().is(Items.BOW);
        if (mia.isUsingItem() && !tensando && !mia.getUseItem().is(Items.SHIELD)) return false; // está comiendo
        if (ahora % 10 == 0) c.blanco = tieneArco(mia) && tieneFlechas(mia) ? buscarBlanco(mia, nivel) : null;
        Entity b = c.blanco;
        if (b == null || !b.isAlive() || b.level() != nivel || hayEnemigoCerca(mia, nivel)
                || !MiaRuta.ver(nivel, mia.getEyePosition(), centro(b)) || estorba(mia, owner, b)) {
            c.blanco = null;
            if (tensando) mia.stopUsingItem(); // baja el arco sin disparar
            return false;
        }
        if (!empunar(mia)) return false;
        apuntar(mia, b);
        if (!tensando) {
            if (mia.isUsingItem()) mia.stopUsingItem();
            mia.startUsingItem(InteractionHand.MAIN_HAND);
        } else if (mia.getTicksUsingItem() >= 22) {
            mia.releaseUsingItem(); // suelta la flecha
        }
        return true;
    }

    private static boolean tieneArco(MiaPlayer mia) {
        return mia.getMainHandItem().is(Items.BOW) || MiaObras.buscar(mia, Items.BOW) >= 0;
    }

    private static boolean tieneFlechas(MiaPlayer mia) {
        ItemStack s = mia.getOffhandItem();
        return s.is(Items.ARROW) || s.is(Items.SPECTRAL_ARROW) || s.is(Items.TIPPED_ARROW)
            || MiaObras.buscar(mia, Items.ARROW) >= 0 || MiaObras.buscar(mia, Items.SPECTRAL_ARROW) >= 0
            || MiaObras.buscar(mia, Items.TIPPED_ARROW) >= 0;
    }

    private static boolean empunar(MiaPlayer mia) {
        if (mia.getMainHandItem().is(Items.BOW)) return true;
        int j = MiaObras.buscar(mia, Items.BOW);
        if (j < 0) return false;
        if (mia.isUsingItem()) mia.stopUsingItem();
        MiaObras.cambiar(mia, EquipmentSlot.MAINHAND, j);
        return true;
    }

    private static String tipo(Entity e) {
        return BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).getPath();
    }

    private static Vec3 centro(Entity e) {
        return e.position().add(0, e.getBbHeight() / 2.0, 0);
    }

    private static boolean hayEnemigoCerca(MiaPlayer mia, ServerLevel nivel) {
        return !nivel.getEntitiesOfClass(Mob.class, mia.getBoundingBox().inflate(5),
            m -> m instanceof Enemy && m.isAlive() && mia.distanceTo(m) < 5).isEmpty();
    }

    /** true si el jugador está en la línea de tiro. */
    private static boolean estorba(MiaPlayer mia, ServerPlayer owner, Entity b) {
        if (owner.level() != mia.level()) return false;
        Vec3 a = mia.getEyePosition(), d = centro(b).subtract(a), p = centro(owner).subtract(a);
        double t = p.dot(d) / d.lengthSqr();
        return t > 0 && t < 1 && p.subtract(d.scale(t)).length() < 1.5;
    }

    /** Primero los cristales (solo en el End), luego el dragón, luego monstruos. */
    private static Entity buscarBlanco(MiaPlayer mia, ServerLevel nivel) {
        boolean end = nivel.dimension() == Level.END;
        return nivel.getEntities(mia, mia.getBoundingBox().inflate(end ? 80 : 32), e -> {
                if (!e.isAlive() || mia.distanceTo(e) < 8) return false; // los cristales explotan
                String t = tipo(e);
                boolean sirve = (end && (t.equals("end_crystal") || t.equals("ender_dragon")))
                    || (e instanceof Mob && e instanceof Enemy && !NO_DISPARAR.contains(t) && mia.distanceTo(e) <= 32);
                return sirve && MiaRuta.ver(nivel, mia.getEyePosition(), centro(e));
            }).stream()
            .min(Comparator.<Entity>comparingInt(e -> tipo(e).equals("end_crystal") ? 0 : tipo(e).equals("ender_dragon") ? 1 : 2)
                .thenComparingDouble(e -> e.distanceToSqr(mia)))
            .orElse(null);
    }

    /** Apunta compensando la caída de la flecha y el movimiento del blanco. */
    private static void apuntar(MiaPlayer mia, Entity b) {
        Vec3 ojos = mia.getEyePosition().add(0, -0.1, 0);
        Vec3 meta = centro(b);
        double vuelo = meta.distanceTo(ojos) / 2.8;
        meta = meta.add(b.getDeltaMovement().x * vuelo, 0, b.getDeltaMovement().z * vuelo);
        double dx = meta.x - ojos.x, dz = meta.z - ojos.z, dy = meta.y - ojos.y;
        double largo = Math.hypot(dx, dz);
        double alto = dy, angulo = Math.atan2(alto, largo);
        for (int i = 0; i < 6; i++) { // simula el tiro y corrige la altura
            double x = 0, y = 0, vx = 3.0 * Math.cos(angulo), vy = 3.0 * Math.sin(angulo);
            for (int t = 0; t < 100 && x < largo; t++) {
                x += vx;
                y += vy;
                vx *= 0.99;
                vy = vy * 0.99 - 0.05;
            }
            alto += dy - y;
            angulo = Math.atan2(alto, largo);
        }
        float yaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0F;
        mia.setYRot(yaw);
        mia.setYHeadRot(yaw);
        mia.setXRot((float) -Math.toDegrees(angulo));
    }
}
