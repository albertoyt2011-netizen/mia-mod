package com.mia;

import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.Set;

/** Dormir de noche en una cama y reaparecer en ella al morir (su punto de reaparición propio). */
final class MiaCama {
    static final class Estado {
        BlockPos cama;
        long ini, proximo;
        int intentos;
        boolean durmio, soloFijar;
    }

    private MiaCama() {}

    // ---------- noche y camas ----------

    /** De noche: mira la luz del cielo en la superficie (sin depender de la hora del juego). */
    static boolean esNoche(ServerLevel nivel, BlockPos pos) {
        if (nivel.dimension() != Level.OVERWORLD) return false;
        BlockPos cielo = nivel.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING, pos);
        return nivel.getMaxLocalRawBrightness(cielo) <= 7;
    }

    static boolean esCama(ServerLevel nivel, BlockPos p) {
        if (!nivel.hasChunkAt(p)) return false;
        BlockState s = nivel.getBlockState(p);
        return s.is(BlockTags.BEDS) && s.getValue(BedBlock.PART) == BedPart.HEAD;
    }

    /** Su cama guardada o, si no hay, la más cercana en 24 bloques. */
    static BlockPos buscar(ServerLevel nivel, MiaPlayer mia, MiaMemory.Data mem) {
        if (!mem.cama.isBlank() && MiaLugar.mismaDim(mem.cama, nivel)) {
            BlockPos p = MiaLugar.pos(mem.cama);
            if (p != null && esCama(nivel, p)) return p;
        }
        BlockPos base = mia.blockPosition(), mejor = null;
        for (BlockPos p : BlockPos.betweenClosed(base.offset(-24, -6, -24), base.offset(24, 6, 24))) {
            if (!esCama(nivel, p)) continue;
            if (mejor == null || p.distSqr(base) < mejor.distSqr(base)) mejor = p.immutable();
        }
        return mejor;
    }

    // ---------- empezar ----------

    static void iniciar(MiaManager.Companion c, BlockPos cama, boolean soloFijar, long ahora) {
        Estado st = c.cama;
        st.cama = cama;
        st.ini = ahora;
        st.intentos = 0;
        st.durmio = false;
        st.soloFijar = soloFijar;
        c.tarea = "dormir";
        c.objetivo = null;
        MiaManager.limpiarRuta(c);
    }

    /** Orden directa (del jugador o de la IA). Devuelve lo que ella contesta. */
    static String ordenar(MiaManager.Companion c, MiaPlayer mia, MiaMemory.Data mem, long ahora) {
        ServerLevel nivel = (ServerLevel) mia.level();
        if (nivel.dimension() != Level.OVERWORLD) return "Aquí no puedo dormir: las camas explotan fuera del Overworld.";
        BlockPos cama = buscar(nivel, mia, mem);
        if (cama == null && ponerCama(mia)) cama = buscar(nivel, mia, mem);
        if (cama == null) return "No tengo ninguna cama cerca ni en la mochila.";
        boolean noche = esNoche(nivel, mia.blockPosition());
        iniciar(c, cama, !noche, ahora);
        return noche ? "Me voy a la cama." : "Aún es de día: voy a marcar mi cama como punto de reaparición.";
    }

    /** Si de noche le toca dormir, empieza la tarea. true si se ha ocupado del turno. */
    static boolean auto(MiaManager.Companion c, MiaPlayer mia, ServerPlayer owner, MiaMemory.Data mem, long ahora) {
        Estado st = c.cama;
        if (c.pvp || ahora % 40 != 0 || ahora < st.proximo || mia.isSleeping()) return false;
        ServerLevel nivel = (ServerLevel) mia.level();
        if (!esNoche(nivel, mia.blockPosition())) return false;
        boolean conJugador = owner.level() == nivel && owner.isSleeping() && mia.distanceTo(owner) < 32;
        boolean libre = "free".equals(c.modo), quieta = "stay".equals(c.modo);
        if (!libre && !quieta && !conJugador) return false;
        BlockPos cama = buscar(nivel, mia, mem);
        if (cama == null) {
            st.proximo = ahora + 1200;
            return false;
        }
        double d = Math.sqrt(cama.distSqr(mia.blockPosition()));
        if (d > 120 || (quieta && !conJugador && d > 16)) {
            st.proximo = ahora + 1200;
            return false;
        }
        iniciar(c, cama, false, ahora);
        return true;
    }

    // ---------- la tarea ----------

    static void dormir(MiaManager.Companion c, MiaPlayer mia, MiaMemory.Data mem, long ahora) {
        Estado st = c.cama;
        ServerLevel nivel = (ServerLevel) mia.level();
        if (mia.isSleeping()) {
            st.durmio = true;
            return;
        }
        if (st.durmio) { // se ha levantado (amanecer o la han despertado)
            st.durmio = false;
            st.proximo = ahora + 200;
            MiaManager.terminarTarea(c, "te has levantado de la cama");
            return;
        }
        if (st.cama == null || !esCama(nivel, st.cama)) {
            MiaManager.terminarTarea(c, "tu cama ya no está");
            return;
        }
        if (ahora - st.ini > 2400) {
            st.proximo = ahora + 1200;
            MiaManager.terminarTarea(c, "no has conseguido llegar a tu cama");
            return;
        }
        Vec3 centro = Vec3.atCenterOf(st.cama);
        if (mia.getEyePosition().distanceToSqr(centro) <= 9.0) {
            if (ahora % 10 != 0) return;
            usar(mia, nivel, st.cama);
            mem.cama = MiaLugar.guardar(nivel, st.cama); // tocar la cama la fija como su punto de reaparición
            MiaManager.guardarMemoria();
            if (mia.isSleeping()) {
                st.durmio = true;
                return;
            }
            if (st.soloFijar || !esNoche(nivel, mia.blockPosition())) {
                MiaManager.terminarTarea(c, "has marcado tu cama como punto de reaparición");
            } else if (++st.intentos >= 3) {
                st.proximo = ahora + 1200;
                MiaManager.terminarTarea(c, "no has podido dormir (quizá hay monstruos cerca), pero tu cama es tu punto de reaparición");
            }
            return;
        }
        BlockPos cama = st.cama;
        MiaManager.navegar(c, mia, ahora, cama, p -> p.distSqr(cama) <= 5, false);
    }

    private static void usar(MiaPlayer mia, ServerLevel nivel, BlockPos cama) {
        if (mia.isUsingItem()) mia.stopUsingItem();
        mia.setShiftKeyDown(false); // agachada no se abre la cama
        Vec3 centro = Vec3.atCenterOf(cama);
        mia.lookAt(EntityAnchorArgument.Anchor.EYES, centro);
        mia.gameMode.useItemOn(mia, nivel, mia.getMainHandItem(), InteractionHand.MAIN_HAND,
            new BlockHitResult(centro.add(0, 0.2, 0), Direction.UP, cama, false));
        mia.brazo(InteractionHand.MAIN_HAND);
    }

    /** Si lleva una cama en la mochila, la pone en el suelo junto a ella. */
    private static boolean ponerCama(MiaPlayer mia) {
        int j = -1;
        for (int i = 0; i < 36 && j < 0; i++) if (mia.getInventory().getItem(i).is(ItemTags.BEDS)) j = i;
        if (j < 0) return false;
        ServerLevel nivel = (ServerLevel) mia.level();
        BlockPos pies = mia.blockPosition();
        for (Direction d : Direction.Plane.HORIZONTAL) {
            BlockPos a = pies.relative(d), b = a.relative(d);
            if (!despejada(nivel, a) || !despejada(nivel, b)) continue;
            mia.setYRot(d.toYRot());
            mia.setYHeadRot(d.toYRot());
            MiaObras.cambiar(mia, EquipmentSlot.MAINHAND, j);
            boolean puesta = MiaObras.colocar(mia, a, InteractionHand.MAIN_HAND);
            MiaObras.cambiar(mia, EquipmentSlot.MAINHAND, j);
            if (puesta) return true;
        }
        return false;
    }

    private static boolean despejada(ServerLevel nivel, BlockPos p) {
        BlockPos suelo = p.below();
        return nivel.getBlockState(p).canBeReplaced() && nivel.getFluidState(p).isEmpty()
            && !nivel.getBlockState(suelo).getCollisionShape(nivel, suelo).isEmpty();
    }

    // ---------- reaparecer en la cama ----------

    /** Tras reaparecer, la lleva a su cama si sigue en pie y está en la misma dimensión. Devuelve texto para su evento. */
    static String alReaparecer(MiaManager.Companion c, MiaMemory.Data mem) {
        if (mem.cama.isBlank()) return "";
        MiaPlayer mia = c.mia;
        ServerLevel nivel = (ServerLevel) mia.level();
        BlockPos cama = MiaLugar.pos(mem.cama);
        if (cama == null || !MiaLugar.mismaDim(mem.cama, nivel)) return "";
        nivel.getChunkAt(cama); // carga la zona aunque esté lejos
        if (!esCama(nivel, cama)) {
            mem.cama = "";
            MiaManager.guardarMemoria();
            return " Tu cama ya no existe, así que has reaparecido junto al jugador.";
        }
        for (BlockPos q : BlockPos.betweenClosed(cama.offset(-1, 0, -1), cama.offset(1, 1, 1))) {
            if (!MiaRuta.sePuedeEstar(nivel, q)) continue;
            mia.teleportTo(nivel, q.getX() + 0.5, q.getY(), q.getZ() + 0.5, Set.of(), mia.getYRot(), 0.0F, false);
            return " Has reaparecido en tu cama (tu punto de reaparición).";
        }
        return "";
    }
}
