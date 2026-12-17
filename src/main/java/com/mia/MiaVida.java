package com.mia;

import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/** Cosas de jugador que sobrevive: cazar y cocinar, agua para amortiguar caídas y guardar cosas en cofres. */
final class MiaVida {
    private static final Set<String> PRESAS = Set.of("cow", "pig", "chicken", "sheep", "rabbit");
    private static final Set<Item> CRUDOS_COCINADOS = Set.of(Items.COOKED_BEEF, Items.COOKED_PORKCHOP,
        Items.COOKED_CHICKEN, Items.COOKED_MUTTON, Items.COOKED_RABBIT);
    private static final Set<Item> BASURA = Set.of(Items.ROTTEN_FLESH, Items.BONE, Items.SPIDER_EYE,
        Items.FEATHER, Items.GUNPOWDER, Items.FLINT);
    private static final Set<Item> NO_GUARDAR = Set.of(Items.TORCH, Items.CRAFTING_TABLE, Items.FURNACE, Items.CHEST);

    private MiaVida() {}

    /** Se llama en cada tick (es barato: casi todo está limitado por tiempo). */
    static void reflejos(MiaManager.Companion c, MiaPlayer mia, long ahora) {
        caidaConAgua(c, mia, ahora);
        if (ahora % 20 == 0) eventos(c, mia);
        if (mia.isUsingItem() || c.pvp || c.enemigo != null) return;
        if (ahora % 100 == 0 && c.tarea == null && mia.getFoodData().getFoodLevel() <= 14
                && comida(mia) < 3 && buscarPresa((ServerLevel) mia.level(), mia) != null) {
            empezarCaza(c, ahora);
        }
        if (ahora % 200 == 50 && c.tarea == null) guardarCosas(mia);
    }

    // ---------- comportamiento natural ----------

    /** Mientras está con el jugador no lo mira fijamente: gira suave y de vez en cuando mira a otro lado. */
    static void mirarAlrededor(MiaManager.Companion c, MiaPlayer mia, ServerPlayer owner, long ahora) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        if (ahora >= c.mirarProx) {
            c.mirarProx = ahora + 60 + r.nextInt(120);
            if (r.nextInt(3) > 0) {
                c.mirarYaw = r.nextInt(-80, 81);
                c.mirarPitch = r.nextInt(-15, 16);
                c.mirarHasta = ahora + 20 + r.nextInt(40);
            }
        }
        Vec3 yo = mia.getEyePosition(), el = owner.getEyePosition();
        double dx = el.x - yo.x, dz = el.z - yo.z, dy = el.y - yo.y;
        float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.hypot(dx, dz)));
        if (ahora < c.mirarHasta) {
            yaw += c.mirarYaw;
            pitch += c.mirarPitch;
        }
        float ny = mia.getYRot() + Mth.clamp(Mth.wrapDegrees(yaw - mia.getYRot()), -14.0F, 14.0F);
        mia.setYRot(ny);
        mia.setYHeadRot(ny);
        float xr = mia.getXRot();
        mia.setXRot(xr + Mth.clamp(Mth.clamp(pitch, -45.0F, 45.0F) - xr, -10.0F, 10.0F));
    }

    /** Anota cosas que pasan para que la IA las comente por su cuenta (sin esperar a que le hablen). */
    private static void eventos(MiaManager.Companion c, MiaPlayer mia) {
        ServerLevel nivel = (ServerLevel) mia.level();
        String ev = null;
        boolean llueve = nivel.isRaining();
        if (llueve && !c.llovia) ev = nivel.isThundering() ? "acaba de empezar una tormenta con rayos" : "acaba de empezar a llover";
        c.llovia = llueve;
        if (mia.getHealth() <= 6 && !c.vidaBajaAv) {
            c.vidaBajaAv = true;
            if (ev == null) ev = "te queda muy poca vida";
        } else if (mia.getHealth() >= 14) {
            c.vidaBajaAv = false;
        }
        int raros = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack s = mia.getInventory().getItem(i);
            if (s.is(Items.DIAMOND) || s.is(Items.EMERALD) || s.is(Items.NETHERITE_INGOT) || s.is(Items.ANCIENT_DEBRIS)) raros += s.getCount();
        }
        if (raros > c.rarosPrev && c.rarosPrev >= 0 && ev == null) ev = "acabas de conseguir un objeto muy valioso (diamante, esmeralda o netherita): ahora llevas " + raros;
        c.rarosPrev = raros;
        if (ev != null && c.evento == null && !c.pvp) {
            c.evento = ev;
            c.ultimoPensar = 0; // piensa pronto para comentarlo
        }
    }

    // ---------- agua para no morir de una caída ----------

    private static void caidaConAgua(MiaManager.Companion c, MiaPlayer mia, long ahora) {
        ServerLevel nivel = (ServerLevel) mia.level();
        if (c.aguaPos != null) {
            recogerAgua(c, mia, nivel, ahora);
            return;
        }
        if (mia.onGround() || mia.isInWater() || mia.caida < 8 || mia.getDeltaMovement().y > -0.5) return;
        BlockPos pies = mia.blockPosition(), suelo = null;
        for (int i = 1; i <= 4; i++) {
            BlockPos p = pies.below(i);
            if (nivel.getFluidState(p).is(FluidTags.LAVA)) return;
            if (!nivel.getBlockState(p).getCollisionShape(nivel, p).isEmpty()) {
                suelo = p;
                break;
            }
        }
        if (suelo == null) return;
        int j = MiaObras.buscar(mia, Items.WATER_BUCKET);
        if (j < 0 && !mia.getMainHandItem().is(Items.WATER_BUCKET)) return;
        if (mia.isUsingItem()) mia.stopUsingItem();
        if (!mia.getMainHandItem().is(Items.WATER_BUCKET)) MiaObras.cambiar(mia, EquipmentSlot.MAINHAND, j);
        mia.setXRot(90.0F);
        mia.gameMode.useItem(mia, nivel, mia.getMainHandItem(), InteractionHand.MAIN_HAND);
        mia.brazo(InteractionHand.MAIN_HAND);
        c.aguaPos = suelo.above();
        c.aguaTick = ahora;
    }

    /** Una vez a salvo, recoge el agua con el cubo vacío. */
    private static void recogerAgua(MiaManager.Companion c, MiaPlayer mia, ServerLevel nivel, long ahora) {
        if (ahora - c.aguaTick < 12) return;
        if (ahora - c.aguaTick > 200 || nivel.getFluidState(c.aguaPos).isEmpty() || mia.distanceToSqr(Vec3.atCenterOf(c.aguaPos)) > 16) {
            c.aguaPos = null;
            return;
        }
        if (!mia.onGround() && !mia.isInWater()) return;
        int j = MiaObras.buscar(mia, Items.BUCKET);
        if (j < 0 && !mia.getMainHandItem().is(Items.BUCKET)) {
            c.aguaPos = null;
            return;
        }
        if (!mia.getMainHandItem().is(Items.BUCKET)) MiaObras.cambiar(mia, EquipmentSlot.MAINHAND, j);
        mia.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atCenterOf(c.aguaPos));
        mia.gameMode.useItem(mia, nivel, mia.getMainHandItem(), InteractionHand.MAIN_HAND);
        mia.brazo(InteractionHand.MAIN_HAND);
        if (ahora - c.aguaTick > 40) c.aguaPos = null; // un intento y listo
    }

    // ---------- cazar y cocinar ----------

    static void empezarCaza(MiaManager.Companion c, long ahora) {
        c.tarea = "cazar";
        c.cazaIni = ahora;
        c.presa = null;
        c.cazaSin = 0;
        c.recogerHasta = 0;
        MiaManager.limpiarRuta(c);
    }

    static void cazar(MiaManager.Companion c, MiaPlayer mia, long ahora) {
        ServerLevel nivel = (ServerLevel) mia.level();
        if (comida(mia) >= 12) {
            cocinar(mia);
            c.presa = null;
            MiaManager.terminarTarea(c, "ya tienes comida de sobra: terminaste de cazar");
            return;
        }
        if (ahora - c.cazaIni > 2400) {
            cocinar(mia);
            c.presa = null;
            MiaManager.terminarTarea(c, "has cazado lo que pudiste");
            return;
        }
        // lo que suelta el animal
        if (c.presa != null && !c.presa.isAlive()) {
            c.presa = null;
            c.recogerHasta = ahora + 80;
        }
        if (c.presa == null && ahora < c.recogerHasta) {
            ItemEntity it = nivel.getEntitiesOfClass(ItemEntity.class, mia.getBoundingBox().inflate(8), e -> e.isAlive())
                .stream().min(Comparator.comparingDouble(e -> e.distanceToSqr(mia))).orElse(null);
            if (it != null && mia.distanceTo(it) > 1.0F) {
                BlockPos ip = it.blockPosition();
                MiaManager.navegar(c, mia, ahora, ip, p -> p.distSqr(ip) <= 2, false);
                return;
            }
        }
        if (c.presa == null) {
            if (ahora % 10 != 0) return;
            c.presa = buscarPresa(nivel, mia);
            if (c.presa == null) {
                if (++c.cazaSin >= 3) {
                    cocinar(mia);
                    MiaManager.terminarTarea(c, comida(mia) > 0 ? "has cazado y ya no ves más animales" : "no ves ningún animal cerca para cazar");
                }
                return;
            }
            c.cazaSin = 0;
        }
        Mob p = c.presa;
        double d = mia.distanceTo(p);
        if (d <= 2.8) {
            mia.lookAt(EntityAnchorArgument.Anchor.EYES, p.getEyePosition());
            if (mia.getAttackStrengthScale(0.5F) >= 1.0F) {
                mia.attack(p);
                mia.brazo(InteractionHand.MAIN_HAND);
            }
        } else {
            BlockPos hint = p.blockPosition();
            MiaManager.navegar(c, mia, ahora, hint, q -> q.distSqr(hint) <= 4, d > 6);
            if (c.atasco >= 4) { // no hay forma de llegar a esa presa
                c.presa = null;
                c.atasco = 0;
            }
        }
    }

    private static Mob buscarPresa(ServerLevel nivel, MiaPlayer mia) {
        Vec3 ojos = mia.getEyePosition();
        List<Mob> lista = nivel.getEntitiesOfClass(Mob.class, mia.getBoundingBox().inflate(24),
            m -> m.isAlive() && !m.isBaby()
                && PRESAS.contains(BuiltInRegistries.ENTITY_TYPE.getKey(m.getType()).getPath())
                && MiaRuta.ver(nivel, ojos, m.getEyePosition()));
        return lista.stream().min(Comparator.comparingDouble(m -> m.distanceToSqr(mia))).orElse(null);
    }

    /** Cuánta comida buena lleva. */
    static int comida(MiaPlayer mia) {
        int n = 0;
        for (int j = 0; j < 36; j++) {
            ItemStack s = mia.getInventory().getItem(j);
            if (s.isEmpty() || s.get(DataComponents.FOOD) == null) continue;
            if (s.is(Items.ROTTEN_FLESH) || s.is(Items.SPIDER_EYE) || s.is(Items.POISONOUS_POTATO)
                    || s.is(Items.PUFFERFISH) || s.is(Items.CHORUS_FRUIT)) continue;
            n += s.getCount();
        }
        return n;
    }

    /** Cocina la carne cruda si lleva horno y combustible. */
    static void cocinar(MiaPlayer mia) {
        Item[] cocinados = {Items.COOKED_BEEF, Items.COOKED_PORKCHOP, Items.COOKED_CHICKEN,
            Items.COOKED_MUTTON, Items.COOKED_RABBIT, Items.BAKED_POTATO};
        for (Item cocinado : cocinados) {
            for (int i = 0; i < 12 && MiaRecursos.fundir(mia, cocinado) > 0; i++) { /* hasta que no quede */ }
        }
    }

    // ---------- cofres ----------

    /** Con la mochila casi llena, deja lo que sobra en un cofre (lo pone ella si no hay uno cerca). */
    static void guardarCosas(MiaPlayer mia) {
        ServerLevel nivel = (ServerLevel) mia.level();
        int libres = 0;
        for (int i = 0; i < 36; i++) if (mia.getInventory().getItem(i).isEmpty()) libres++;
        if (libres > 3 || !mia.onGround()) return;
        BlockPos cofre = cofreCerca(nivel, mia.blockPosition(), 5);
        if (cofre == null) {
            if (!ponerCofre(mia)) return;
            cofre = cofreCerca(nivel, mia.blockPosition(), 5);
            if (cofre == null) return;
        }
        int n = depositar(mia, nivel, cofre);
        if (n > 0) MiaMod.LOGGER.info("Mía guardó {} objetos en un cofre", n);
    }

    private static BlockPos cofreCerca(ServerLevel nivel, BlockPos centro, int radio) {
        for (BlockPos q : BlockPos.betweenClosed(centro.offset(-radio, -2, -radio), centro.offset(radio, 2, radio))) {
            if (nivel.getBlockState(q).is(Blocks.CHEST)) return q.immutable();
        }
        return null;
    }

    private static boolean ponerCofre(MiaPlayer mia) {
        int j = MiaObras.buscar(mia, Items.CHEST);
        if (j < 0) {
            if (MiaCraft.fabricar(mia, Items.CHEST, 1) == 0) return false;
            j = MiaObras.buscar(mia, Items.CHEST);
            if (j < 0) return false;
        }
        ServerLevel nivel = (ServerLevel) mia.level();
        BlockPos pies = mia.blockPosition();
        for (Direction d : Direction.Plane.HORIZONTAL) {
            BlockPos pos = pies.relative(d);
            BlockPos suelo = pos.below();
            if (!nivel.getBlockState(pos).canBeReplaced()) continue;
            if (nivel.getBlockState(suelo).getCollisionShape(nivel, suelo).isEmpty()) continue;
            MiaObras.cambiar(mia, EquipmentSlot.MAINHAND, j);
            boolean puesto = MiaObras.colocar(mia, pos, InteractionHand.MAIN_HAND);
            MiaObras.cambiar(mia, EquipmentSlot.MAINHAND, j);
            if (puesto) return true;
        }
        return false;
    }

    private static int depositar(MiaPlayer mia, ServerLevel nivel, BlockPos cofre) {
        BlockEntity be = nivel.getBlockEntity(cofre);
        if (!(be instanceof Container cont)) return 0;
        Map<Item, Integer> guardado = new HashMap<>();
        int movidos = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack s = mia.getInventory().getItem(i);
            if (s.isEmpty() || s.isEnchanted() || s.isDamageableItem() || s.get(DataComponents.FOOD) != null) continue;
            Item it = s.getItem();
            if (NO_GUARDAR.contains(it) || it == Items.WATER_BUCKET || it == Items.BUCKET) continue;
            int reserva;
            if (BASURA.contains(it)) reserva = 0;
            else if (it instanceof BlockItem) reserva = 64;
            else continue;
            int ya = guardado.getOrDefault(it, 0);
            int quedan = Math.max(0, reserva - ya);
            int sobra = s.getCount() - quedan;
            guardado.merge(it, Math.min(s.getCount(), quedan), Integer::sum);
            if (sobra <= 0) continue;
            ItemStack mover = s.copy();
            mover.setCount(sobra);
            int antes = mover.getCount();
            meter(cont, mover);
            int pasaron = antes - mover.getCount();
            if (pasaron > 0) {
                s.shrink(pasaron);
                movidos += pasaron;
            }
        }
        if (movidos > 0) cont.setChanged();
        return movidos;
    }

    /** Mete lo que quepa en el contenedor; 'pila' queda con lo que no cupo. */
    private static void meter(Container cont, ItemStack pila) {
        for (int i = 0; i < cont.getContainerSize() && !pila.isEmpty(); i++) {
            ItemStack d = cont.getItem(i);
            if (d.isEmpty() || !ItemStack.isSameItemSameComponents(d, pila)) continue;
            int sitio = d.getMaxStackSize() - d.getCount();
            int n = Math.min(sitio, pila.getCount());
            if (n <= 0) continue;
            d.grow(n);
            pila.shrink(n);
        }
        for (int i = 0; i < cont.getContainerSize() && !pila.isEmpty(); i++) {
            if (!cont.getItem(i).isEmpty()) continue;
            int n = Math.min(pila.getMaxStackSize(), pila.getCount());
            ItemStack nuevo = pila.copy();
            nuevo.setCount(n);
            cont.setItem(i, nuevo);
            pila.shrink(n);
        }
    }
}
