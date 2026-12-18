package com.mia;

import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * Minería en rama: baja por una escalera hasta la altura de los diamantes, abre túneles de 1x2 en serpentín
 * (carriles separados 3 bloques), pone una antorcha cada 8 pasos, pica las menas que ve y esquiva la lava.
 */
final class MiaTunel {
    private static final int OBJETIVO_Y = -58, META_DIAMANTES = 5, LARGO = 32, SEPARACION = 3, MAX_PASOS = 200;
    private static final long MAX_TICKS = 16000;

    static final class Estado {
        int fase;                    // 0 bajar, 1 avanzar, 2 volver
        Direction dir;
        boolean horario = true, conector;
        BlockPos ini, destino, mena;
        int pasos, segmento, giros, diamantes0, sigAntorcha = 6;
        long t0, movIni, volverIni;
        String motivo = "";
    }

    private MiaTunel() {}

    static int diamantes(MiaPlayer mia) {
        return MiaMinar.contar(mia, s -> s.is(Items.DIAMOND));
    }

    /** Devuelve null si empieza, o lo que ella contesta si no puede. */
    static String iniciar(MiaManager.Companion c, MiaPlayer mia) {
        ServerLevel nivel = (ServerLevel) mia.level();
        if (nivel.dimension() != Level.OVERWORLD) return "Solo sé minar en túnel en el Overworld.";
        if (MiaMinar.mejorPico(mia) < 3) return "Para sacar diamantes necesito un pico de hierro.";
        Estado st = new Estado();
        st.dir = mia.getDirection();
        st.ini = mia.blockPosition();
        st.diamantes0 = diamantes(mia);
        // no empieza a bajar dentro ni junto a un lago: antes buscaba escalera allí y se daba la vuelta sin fin
        st.fase = mia.getBlockY() <= OBJETIVO_Y ? 1 : (sitioSeco(nivel, st.ini) && mia.onGround() ? 0 : 3);
        c.exploraMeta = null;
        c.exploraIntentos = 0;
        c.tunel = st;
        c.tarea = "tunel";
        c.objetivo = null;
        c.progreso = 0;
        MiaSubir.olvidar(c);
        MiaManager.limpiarRuta(c);
        return null;
    }

    static void tick(MiaManager.Companion c, MiaPlayer mia, long ahora) {
        Estado st = c.tunel;
        if (st == null) {
            c.tarea = null;
            return;
        }
        ServerLevel nivel = (ServerLevel) mia.level();
        if (nivel.dimension() != Level.OVERWORLD) {
            fin(c, st, "ya no estás en el Overworld", ahora);
            return;
        }
        if (st.t0 == 0) st.t0 = ahora;
        if (st.fase == 3) {
            buscarSitio(c, mia, nivel, st, ahora);
            return;
        }
        if (st.fase == 2) {
            volver(c, mia, st, ahora);
            return;
        }
        String motivo = null;
        if (ahora - st.t0 > MAX_TICKS) motivo = "se hizo tarde";
        else if (diamantes(mia) - st.diamantes0 >= META_DIAMANTES) motivo = "ya hay bastantes diamantes";
        else if (MiaMinar.mejorPico(mia) < 3) motivo = "te quedaste sin pico de hierro";
        else if (st.giros > 14 || st.pasos >= MAX_PASOS) motivo = "ya no hay por dónde seguir";
        if (motivo != null) {
            st.fase = 2;
            st.volverIni = ahora;
            st.destino = null;
            st.motivo = motivo;
            MiaManager.limpiarRuta(c);
            return;
        }

        // ¿ha llegado al punto al que iba?
        if (st.destino != null) {
            Vec3 d = Vec3.atBottomCenterOf(st.destino);
            if (Math.hypot(d.x - mia.getX(), d.z - mia.getZ()) < 0.5 && Math.abs(d.y - mia.getY()) < 1.3) {
                st.destino = null;
                st.pasos++;
                st.segmento++;
                if (st.fase == 1) cambiarCarril(st);
            } else if (ahora - st.movIni > 60) { // se atascó: prueba otro rumbo
                st.destino = null;
                girar(st);
            } else {
                mia.caminarRuta(d, false);
                return;
            }
        }

        // recoge lo que soltó la última mena
        if (st.mena == null && ahora < c.recogerHasta) {
            ItemEntity it = MiaManager.dropCercano(nivel, mia);
            if (it != null && MiaManager.recogerItem(c, mia, ahora, it)) return;
        }

        // menas a la vista (diamantes incluidos), siempre que no haya lava pegada
        if (st.mena != null) {
            BlockState s = nivel.getBlockState(st.mena);
            if (!MiaMinar.vale(s, "mena") || !MiaMinar.puede(mia, nivel, st.mena) || !MiaSubir.segura(c, nivel, st.mena)) st.mena = null;
        }
        if (st.mena == null && ahora % 5 == 0) st.mena = buscarMena(c, nivel, mia);
        if (st.mena != null) {
            mia.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atCenterOf(st.mena));
            if (MiaObras.picar(c, nivel, st.mena, ahora)) {
                st.mena = null;
                c.recogerHasta = ahora + 100;
            }
            return;
        }

        if (st.fase == 1 && st.pasos >= st.sigAntorcha) {
            st.sigAntorcha = st.pasos + 8;
            ponerAntorcha(mia, nivel);
        }
        if (st.fase == 0 && mia.getBlockY() <= OBJETIVO_Y) {
            st.fase = 1;
            st.segmento = 0;
            st.pasos = 0;
            st.sigAntorcha = 4;
            return;
        }
        avanzar(c, mia, nivel, st, ahora, st.fase == 0);
    }

    /** Sin agua ni lava en 4 bloques a la redonda ni en los 8 de debajo: buen sitio para empezar a bajar. */
    static boolean sitioSeco(ServerLevel nivel, BlockPos p) {
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                for (int dy = -8; dy <= 2; dy++) {
                    BlockPos q = p.offset(dx, dy, dz);
                    if (nivel.hasChunkAt(q) && !nivel.getFluidState(q).isEmpty()) return false;
                }
            }
        }
        return true;
    }

    /** Camina (explorando) hasta un terreno seco donde bajar. */
    private static void buscarSitio(MiaManager.Companion c, MiaPlayer mia, ServerLevel nivel, Estado st, long ahora) {
        if (ahora - st.t0 > 2400) {
            fin(c, st, "no encuentro un sitio seco donde empezar a bajar", ahora);
            return;
        }
        if (ahora % 10 == 0 && mia.onGround() && !mia.isInWater() && sitioSeco(nivel, mia.blockPosition())) {
            st.fase = 0;
            st.ini = mia.blockPosition();
            st.dir = mia.getDirection();
            c.exploraMeta = null;
            MiaManager.limpiarRuta(c);
            return;
        }
        if (c.exploraIntentos >= 9) c.exploraIntentos = 0; // aquí no se rinde: explorar() acabaría la tarea
        MiaManager.explorar(c, mia, ahora);
    }

    /** Si delante se abre una cueva: casilla donde puede aterrizar cayendo hasta 3 bloques (sin agua ni lava). */
    private static BlockPos aterrizaje(ServerLevel nivel, BlockPos desde) {
        for (int k = 0; k <= 3; k++) {
            BlockPos q = desde.below(k);
            if (!nivel.hasChunkAt(q) || !nivel.getFluidState(q).isEmpty()) return null;
            if (MiaRuta.sePuedeEstar(nivel, q)) return lava(nivel, q, 3) ? null : q;
            if (!nivel.getBlockState(q).getCollisionShape(nivel, q).isEmpty()) return null;
        }
        return null;
    }

    /** Un bloque por tick: abre el hueco por delante (escalera si baja) y da el paso. */
    private static void avanzar(MiaManager.Companion c, MiaPlayer mia, ServerLevel nivel, Estado st, long ahora, boolean bajando) {
        BlockPos col = mia.blockPosition().relative(st.dir);
        BlockPos nuevo = bajando ? col.below() : col;
        BlockPos[] cavar = bajando ? new BlockPos[]{col.above(), col, col.below()} : new BlockPos[]{col.above(), col};
        for (BlockPos p : cavar) {
            BlockState s = nivel.getBlockState(p);
            if (!s.getFluidState().isEmpty()) { // agua o lava en el camino: otro rumbo
                girar(st);
                return;
            }
            if (s.getCollisionShape(nivel, p).isEmpty()) continue;
            if (!MiaMinar.puede(mia, nivel, p) || !MiaSubir.segura(c, nivel, p)) {
                girar(st);
                return;
            }
            mia.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atCenterOf(p));
            MiaObras.picar(c, nivel, p, ahora);
            return;
        }
        if (bajando && !MiaRuta.sePuedeEstar(nivel, nuevo) && !lava(nivel, nuevo, 2)) { // ¡una cueva! entra por ella
            BlockPos cae = aterrizaje(nivel, nuevo);
            if (cae != null) {
                st.destino = cae;
                st.movIni = ahora;
                mia.caminarRuta(Vec3.atBottomCenterOf(cae), false);
                return;
            }
        }
        if (!MiaRuta.sePuedeEstar(nivel, nuevo) || lava(nivel, nuevo, 2)) { // sin suelo o con lava cerca
            girar(st);
            return;
        }
        st.destino = nuevo;
        st.movIni = ahora;
        mia.caminarRuta(Vec3.atBottomCenterOf(nuevo), false);
    }

    private static void girar(Estado st) {
        st.dir = st.dir.getClockWise();
        st.giros++;
    }

    /** Serpentín: carril largo, conector de 3 bloques y vuelta en sentido contrario. */
    private static void cambiarCarril(Estado st) {
        int largo = st.conector ? SEPARACION : LARGO;
        if (st.segmento < largo) return;
        st.segmento = 0;
        st.dir = st.horario ? st.dir.getClockWise() : st.dir.getCounterClockWise();
        if (st.conector) st.horario = !st.horario;
        st.conector = !st.conector;
    }

    private static boolean lava(ServerLevel nivel, BlockPos p, int r) {
        for (BlockPos q : BlockPos.betweenClosed(p.offset(-r, -r, -r), p.offset(r, r, r))) {
            if (nivel.hasChunkAt(q) && nivel.getFluidState(q).is(FluidTags.LAVA)) return true;
        }
        return false;
    }

    private static BlockPos buscarMena(MiaManager.Companion c, ServerLevel nivel, MiaPlayer mia) {
        BlockPos base = mia.blockPosition(), mejor = null;
        Vec3 ojos = mia.getEyePosition();
        double mejorD = Double.MAX_VALUE;
        for (BlockPos p : BlockPos.betweenClosed(base.offset(-4, -3, -4), base.offset(4, 3, 4))) {
            if (!MiaMinar.vale(nivel.getBlockState(p), "mena")) continue;
            double d = ojos.distanceToSqr(Vec3.atCenterOf(p));
            if (d > 16 || d >= mejorD) continue;
            if (!MiaMinar.puede(mia, nivel, p) || !MiaSubir.segura(c, nivel, p)
                    || !MiaRuta.ver(nivel, ojos, Vec3.atCenterOf(p))) continue;
            mejor = p.immutable();
            mejorD = d;
        }
        return mejor;
    }

    private static void ponerAntorcha(MiaPlayer mia, ServerLevel nivel) {
        if (MiaObras.buscar(mia, Items.TORCH) < 0 && !mia.getOffhandItem().is(Items.TORCH)
                && MiaCraft.fabricar(mia, Items.TORCH, 4) == 0) return;
        BlockPos pos = mia.blockPosition();
        if (!nivel.getBlockState(pos).canBeReplaced()) return;
        if (mia.isUsingItem()) mia.stopUsingItem();
        if (mia.getOffhandItem().is(Items.TORCH)) {
            MiaObras.colocar(mia, pos, InteractionHand.OFF_HAND);
            return;
        }
        int j = MiaObras.buscar(mia, Items.TORCH);
        if (j < 0) return;
        MiaObras.cambiar(mia, EquipmentSlot.OFFHAND, j);
        MiaObras.colocar(mia, pos, InteractionHand.OFF_HAND);
        MiaObras.cambiar(mia, EquipmentSlot.OFFHAND, j);
    }

    // ---------- volver a la superficie ----------

    private static void volver(MiaManager.Companion c, MiaPlayer mia, Estado st, long ahora) {
        BlockPos ini = st.ini;
        if (mia.blockPosition().distSqr(ini) <= 25) {
            fin(c, st, st.motivo, ahora);
            return;
        }
        if (ahora - st.volverIni > 3000) {
            MiaSubir.empezar(c, ini.getY()); // último recurso: abrirse paso hacia arriba
            fin(c, st, st.motivo + " y no encuentras el camino de vuelta", ahora);
            return;
        }
        int r = MiaManager.navegar(c, mia, ahora, ini, p -> p.distSqr(ini) <= 16, true);
        if (r == MiaManager.SIN_RUTA && c.atasco >= 4) {
            MiaSubir.empezar(c, ini.getY());
            fin(c, st, st.motivo + " y el camino de vuelta se cerró", ahora);
        }
    }

    private static void fin(MiaManager.Companion c, Estado st, String motivo, long ahora) {
        int n = Math.max(0, diamantes(c.mia) - st.diamantes0);
        c.tunel = null;
        c.tunelProx = ahora + 6000; // no repite enseguida en modo libre
        MiaManager.terminarTarea(c, "has terminado de minar en túnel (" + motivo + "): conseguiste " + n + " diamantes");
    }
}
