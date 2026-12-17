package com.mia;

import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/** Consciencia del terreno: no cavar donde no debe y saber salir de un hoyo (camino, columna de bloques o escalera). */
final class MiaSubir {
    static final int NADA = Integer.MIN_VALUE;

    private MiaSubir() {}

    // ---------- no meterse en líos al cavar ----------

    /** ¿Puede romper ese bloque sin caerse, inundarse o quedar demasiado hondo? */
    static boolean segura(MiaManager.Companion c, ServerLevel nivel, BlockPos pos) {
        BlockPos pies = c.mia.blockPosition();
        if (pos.getX() == pies.getX() && pos.getZ() == pies.getZ() && pos.getY() < pies.getY()) return false;
        if (c.anclaY != NADA && pos.getY() < c.anclaY - 2) return false;
        return !liquidoJunto(nivel, pos);
    }

    /** Lava por cualquier lado, o agua encima. */
    private static boolean liquidoJunto(ServerLevel nivel, BlockPos pos) {
        for (Direction d : Direction.values()) {
            if (nivel.getFluidState(pos.relative(d)).is(FluidTags.LAVA)) return true;
        }
        return !nivel.getFluidState(pos.above()).isEmpty();
    }

    // ---------- decidir cuándo subir ----------

    static void empezar(MiaManager.Companion c, int altura) {
        c.subirY = altura;
        c.subirIni = 0;
        c.pilar = null;
        c.subirAndando = false;
        MiaManager.limpiarRuta(c);
    }

    static void olvidar(MiaManager.Companion c) {
        c.subirY = NADA;
        c.anclaY = NADA;
        c.pilar = null;
    }

    /** Recuerda a qué altura empezó a recolectar y, si acaba hundida, vuelve a subir. */
    static void vigilar(MiaManager.Companion c, ServerPlayer owner, long ahora) {
        if (c.subirY != NADA) return;
        MiaPlayer mia = c.mia;
        ServerLevel nivel = (ServerLevel) mia.level();
        BlockPos pies = mia.blockPosition();
        int y = pies.getY();
        boolean recolecta = "minar".equals(c.tarea) || "buscar".equals(c.tarea) || "madera".equals(c.tarea);
        if (!mia.onGround()) return;
        if (recolecta) {
            if (c.anclaY == NADA) c.anclaY = y;
            else if (ahora % 40 == 0) {
                // bajar una cuesta no es estar atrapada: mientras pueda irse andando, ese es su suelo
                if (!encerrada(nivel, pies)) c.anclaY = y;
                else if (y < c.anclaY) empezar(c, c.anclaY);
            }
            return;
        }
        if (c.anclaY == NADA) return;
        int ancla = c.anclaY;
        c.anclaY = NADA;
        boolean conElJugador = owner.level() == mia.level() && mia.distanceTo(owner) < 8 && owner.getY() < ancla - 1;
        if (y < ancla - 1 && !"stay".equals(c.modo) && !conElJugador && encerrada(nivel, pies)) empezar(c, ancla);
    }

    /** true si no puede alejarse andando 8 bloques: está en un hoyo. */
    private static boolean encerrada(ServerLevel nivel, BlockPos pies) {
        Predicate<BlockPos> lejos = p -> Math.abs(p.getX() - pies.getX()) + Math.abs(p.getZ() - pies.getZ()) >= 8;
        List<BlockPos> r = MiaRuta.buscar(nivel, pies, lejos, pies.offset(12, 0, 0), 800);
        return r == null || r.isEmpty() || !lejos.test(r.get(r.size() - 1));
    }

    /** ¿Se puede llegar andando y saltando hasta esa altura? */
    private static boolean hayCamino(ServerLevel nivel, BlockPos pies, int altura) {
        List<BlockPos> r = MiaRuta.buscar(nivel, pies, p -> p.getY() >= altura,
            new BlockPos(pies.getX(), altura, pies.getZ()), 800);
        return r != null && (r.isEmpty() || r.get(r.size() - 1).getY() >= altura);
    }

    // ---------- subir ----------

    static void subir(MiaManager.Companion c, ServerPlayer owner, long ahora) {
        MiaPlayer mia = c.mia;
        ServerLevel nivel = (ServerLevel) mia.level();
        BlockPos pies = mia.blockPosition();
        if (c.subirIni == 0) c.subirIni = ahora;

        if (c.pilar != null) { // en pleno salto: pone el bloque bajo sus pies
            if (mia.getY() >= c.pilar.getY() + 1.0) {
                poner(mia, c.pilar);
                c.pilar = null;
            } else if (mia.onGround() && ahora - c.pilarIni > 10) {
                c.pilar = null;
            }
            return;
        }
        if (mia.isInWater()) {
            mia.setJumping(true);
        } else if (!mia.onGround()) {
            return;
        }
        if (pies.getY() >= c.subirY) {
            c.subirY = NADA;
            MiaManager.limpiarRuta(c);
            return;
        }
        if (ahora - c.subirIni > 900) { // 45 s sin conseguirlo
            c.subirY = NADA;
            if (owner.level() == mia.level()) {
                mia.teleportTo(nivel, owner.getX(), owner.getY(), owner.getZ(), Set.of(), mia.getYRot(), 0.0F, false);
                MiaManager.decir(owner, "No conseguía salir de ese agujero, así que he vuelto contigo.");
            }
            MiaManager.limpiarRuta(c);
            return;
        }
        if (ahora % 20 == 0) c.subirAndando = hayCamino(nivel, pies, c.subirY);
        if (c.subirAndando) {
            int altura = c.subirY;
            MiaManager.navegar(c, mia, ahora, new BlockPos(pies.getX(), altura, pies.getZ()), p -> p.getY() >= altura, false);
            return;
        }
        if (!columna(c, nivel, pies, ahora)) escalera(c, nivel, pies, ahora);
    }

    /** Salta y pone un bloque debajo. false si no tiene bloques o no puede abrir el techo. */
    private static boolean columna(MiaManager.Companion c, ServerLevel nivel, BlockPos pies, long ahora) {
        MiaPlayer mia = c.mia;
        if (!esRelleno(mia.getMainHandItem()) && casillaRelleno(mia) < 0) return false;
        for (BlockPos p : new BlockPos[]{pies.above(2), pies}) { // techo y estorbos en sus pies
            boolean estorba = p.equals(pies) ? !nivel.getBlockState(p).canBeReplaced() : solido(nivel, p);
            if (!estorba) continue;
            if (!rompible(mia, nivel, p)) return false;
            picar(c, nivel, p, ahora);
            return true;
        }
        if (mia.onGround()) {
            c.pilar = pies.immutable();
            c.pilarIni = ahora;
            mia.jumpFromGround();
        }
        return true;
    }

    /** Sin bloques: talla un escalón en la pared y sube por él. */
    private static void escalera(MiaManager.Companion c, ServerLevel nivel, BlockPos pies, long ahora) {
        MiaPlayer mia = c.mia;
        Direction d = c.escalera;
        for (int i = 0; i < 4; i++, d = d.getClockWise()) {
            BlockPos escalon = pies.relative(d);
            if (!solido(nivel, escalon)) continue;
            BlockPos estorbo = null;
            boolean imposible = false;
            for (BlockPos p : new BlockPos[]{pies.above(2), escalon.above(), escalon.above(2)}) {
                if (!solido(nivel, p)) continue;
                if (!rompible(mia, nivel, p)) imposible = true;
                else if (estorbo == null) estorbo = p;
            }
            if (imposible) continue;
            c.escalera = d;
            if (estorbo != null) picar(c, nivel, estorbo, ahora);
            else mia.caminarRuta(Vec3.atBottomCenterOf(escalon.above()), false);
            return;
        }
        // no hay pared al lado: camina hasta encontrar una
        BlockPos delante = pies.relative(c.escalera);
        if (MiaRuta.sePuedeEstar(nivel, delante)) mia.caminarRuta(Vec3.atBottomCenterOf(delante), false);
        else c.escalera = c.escalera.getClockWise();
    }

    private static void picar(MiaManager.Companion c, ServerLevel nivel, BlockPos p, long ahora) {
        c.mia.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atCenterOf(p));
        MiaObras.picar(c, nivel, p, ahora);
    }

    private static boolean solido(ServerLevel nivel, BlockPos p) {
        return !nivel.getBlockState(p).getCollisionShape(nivel, p).isEmpty();
    }

    /** Para salir de un apuro vale romper aunque no tenga pico, pero nunca hacia la lava. */
    private static boolean rompible(MiaPlayer mia, ServerLevel nivel, BlockPos p) {
        return nivel.getBlockState(p).getDestroyProgress(mia, nivel, p) > 0.0F && !liquidoJunto(nivel, p);
    }

    private static boolean esRelleno(ItemStack s) {
        if (s.isEmpty()) return false;
        return s.is(Items.COBBLESTONE) || s.is(Items.DIRT) || s.is(Items.COBBLED_DEEPSLATE) || s.is(Items.NETHERRACK)
            || s.is(Items.STONE) || s.is(Items.ANDESITE) || s.is(Items.DIORITE) || s.is(Items.GRANITE)
            || s.is(Items.TUFF) || s.is(Items.END_STONE) || s.is(ItemTags.PLANKS) || s.is(ItemTags.LOGS);
    }

    private static int casillaRelleno(MiaPlayer mia) {
        for (int j = 0; j < 36; j++) if (esRelleno(mia.getInventory().getItem(j))) return j;
        return -1;
    }

    private static void poner(MiaPlayer mia, BlockPos pos) {
        if (mia.isUsingItem()) mia.stopUsingItem();
        int j = esRelleno(mia.getMainHandItem()) ? -1 : casillaRelleno(mia);
        if (j >= 0) MiaObras.cambiar(mia, EquipmentSlot.MAINHAND, j);
        MiaObras.colocar(mia, pos, InteractionHand.MAIN_HAND);
        if (j >= 0) MiaObras.cambiar(mia, EquipmentSlot.MAINHAND, j);
    }
}
