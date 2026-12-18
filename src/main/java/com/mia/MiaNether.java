package com.mia;

import com.google.gson.JsonParser;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Portal al Nether: consigue obsidiana (14) y un mechero, monta el marco de 4x5, lo enciende y entra.
 * Cada tick sin tarea decide el siguiente paso (así puede ir a buscar materiales y volver a esto).
 */
final class MiaNether {
    private static final int OBSIDIANA = 14;
    private static final long MAX_TICKS = 36000;
    /** Marco de 4x5 (con esquinas) en el plano del jugador: x = derecha, y = arriba, z = delante. */
    private static final String PLANO = """
        [{"b":"obsidian","de":[0,0,0],"a":[0,4,0]},{"b":"obsidian","de":[3,0,0],"a":[3,4,0]},
         {"b":"obsidian","de":[1,0,0],"a":[2,0,0]},{"b":"obsidian","de":[1,4,0],"a":[2,4,0]}]
        """;

    static final class Estado {
        BlockPos origen, interior;
        Direction frente;
        boolean construido, listo, registrado;
        int encendidos, intentos;
        long ini, espera, entrarIni;
    }

    private MiaNether() {}

    static String iniciar(MiaManager.Companion c, MiaPlayer mia, long ahora) {
        ServerLevel nivel = (ServerLevel) mia.level();
        if (nivel.dimension() == Level.NETHER) return "Ya estoy en el Nether.";
        if (nivel.dimension() != Level.OVERWORLD) return "El portal se construye desde el Overworld.";
        Estado st = new Estado();
        st.ini = ahora;
        c.viajes.clear();
        BlockPos portal = buscarPortal(nivel, mia);
        if (portal != null) {
            st.interior = portal;
            st.listo = true;
        }
        c.nether = st;
        c.tarea = null;
        c.obra = null;
        MiaManager.limpiarRuta(c);
        return null;
    }

    private static BlockPos buscarPortal(ServerLevel nivel, MiaPlayer mia) {
        BlockPos base = mia.blockPosition(), mejor = null;
        for (BlockPos p : BlockPos.betweenClosed(base.offset(-32, -12, -32), base.offset(32, 12, 32))) {
            if (!nivel.hasChunkAt(p) || !nivel.getBlockState(p).is(Blocks.NETHER_PORTAL)) continue;
            if (mejor == null || p.distSqr(base) < mejor.distSqr(base)) mejor = p.immutable();
        }
        return mejor;
    }

    /** Si hay un portal en marcha decide el siguiente paso. true si se ha ocupado del turno. */
    static boolean paso(MiaManager.Companion c, MiaPlayer mia, ServerPlayer owner, MiaMemory.Data mem, long ahora) {
        Estado st = c.nether;
        if (st == null || c.tarea != null) return false;
        ServerLevel nivel = (ServerLevel) mia.level();
        if (nivel.dimension() == Level.NETHER) { // ¡lo ha conseguido!
            c.nether = null;
            if (c.juego != null) { // en campaña no se queda esperando: sigue con lo suyo
                MiaManager.limpiarRuta(c);
                MiaManager.decir(owner, "¡Estoy en el Nether!");
                return true;
            }
            c.modo = "stay";
            MiaManager.limpiarRuta(c);
            c.evento = "acabas de entrar al Nether por el portal que construiste; te quedas esperando junto al portal";
            c.ultimoPensar = 0;
            MiaManager.decir(owner, "¡Estoy en el Nether! Me quedo junto al portal. Dime \"sigue\" cuando quieras que vuelva.");
            return true;
        }
        if (nivel.dimension() != Level.OVERWORLD) {
            abortar(c, owner, "esto no es el Overworld");
            return true;
        }
        if (ahora - st.ini > MAX_TICKS) {
            abortar(c, owner, "se me está haciendo muy largo");
            return true;
        }
        if (!st.listo) {
            if (!st.construido) {
                if (ahora < st.espera) return true;
                st.espera = ahora + 20;
                if (!materiales(c, mia, owner, st)) return true;
                montar(c, mia, owner, nivel, st);
            } else {
                encender(c, mia, owner, nivel, st, ahora);
            }
            return true;
        }
        entrar(c, mia, owner, mem, nivel, st, ahora);
        return true;
    }

    private static boolean tieneMechero(MiaPlayer mia) {
        return mia.getMainHandItem().is(Items.FLINT_AND_STEEL) || mia.getOffhandItem().is(Items.FLINT_AND_STEEL)
            || MiaObras.buscar(mia, Items.FLINT_AND_STEEL) >= 0;
    }

    /** true cuando ya tiene mechero y obsidiana; si no, va a buscarlos (o se rinde). */
    private static boolean materiales(MiaManager.Companion c, MiaPlayer mia, ServerPlayer owner, Estado st) {
        if (!tieneMechero(mia)) {
            if (MiaCraft.fabricar(mia, Items.FLINT_AND_STEEL, 1) > 0) return false; // lo tendrá en el siguiente paso
            Item falta = MiaMinar.contar(mia, s -> s.is(Items.IRON_INGOT)) == 0 ? Items.IRON_INGOT : Items.FLINT;
            if (!MiaRecursos.empezar(c, falta)) abortar(c, owner, "no consigo fabricar el mechero (hierro y pedernal)");
            return false;
        }
        if (!MiaManager.materialesInfinitos() && MiaMinar.contar(mia, s -> s.is(Items.OBSIDIAN)) < OBSIDIANA) {
            if (!MiaRecursos.empezar(c, Items.OBSIDIAN)) {
                abortar(c, owner, "no consigo la obsidiana: necesito " + OBSIDIANA + ", ¿me las dejas en mi mochila?");
            }
            return false;
        }
        return true;
    }

    private static boolean sitioValido(ServerLevel nivel, BlockPos o, Direction f) {
        Direction der = f.getClockWise();
        for (int x = 0; x <= 3; x++) {
            BlockPos suelo = o.relative(der, x).below();
            if (nivel.getBlockState(suelo).getCollisionShape(nivel, suelo).isEmpty() || !nivel.getFluidState(suelo).isEmpty()) return false;
            for (int y = 0; y <= 4; y++) {
                BlockPos p = o.relative(der, x).above(y);
                if (!nivel.getBlockState(p).canBeReplaced() || !nivel.getFluidState(p).isEmpty()) return false;
            }
        }
        return true;
    }

    private static boolean elegirSitio(ServerLevel nivel, MiaPlayer mia, Estado st) {
        BlockPos pies = mia.blockPosition();
        Direction a = mia.getDirection();
        Direction[] dirs = {a, a.getClockWise(), a.getOpposite(), a.getCounterClockWise()};
        for (int dist : new int[]{4, 6, 8, 11}) {
            for (Direction f : dirs) {
                for (int lado = -2; lado <= 2; lado += 2) {
                    for (int dy : new int[]{0, -1, 1}) {
                        BlockPos o = pies.relative(f, dist).relative(f.getClockWise(), lado).above(dy);
                        if (sitioValido(nivel, o, f)) {
                            st.origen = o;
                            st.frente = f;
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    private static void montar(MiaManager.Companion c, MiaPlayer mia, ServerPlayer owner, ServerLevel nivel, Estado st) {
        if (!elegirSitio(nivel, mia, st)) {
            abortar(c, owner, "no encuentro un sitio llano y despejado para el portal");
            return;
        }
        BlockPos jugador = st.origen.relative(st.frente, -3); // preparar() coloca el plano 3 bloques por delante
        int n = MiaObras.preparar(c, jugador, st.frente, JsonParser.parseString(PLANO));
        if (n == 0) {
            abortar(c, owner, "no me ha salido el plano del portal");
            return;
        }
        c.tarea = "construir";
        c.registro = null;
        st.construido = true;
        MiaManager.limpiarRuta(c);
        MiaManager.decir(owner, "Voy a montar el marco del portal.");
    }

    private static void encender(MiaManager.Companion c, MiaPlayer mia, ServerPlayer owner, ServerLevel nivel, Estado st, long ahora) {
        BlockPos base = st.origen.relative(st.frente.getClockWise(), 1); // obsidiana inferior de dentro del marco
        if (!nivel.getBlockState(base).is(Blocks.OBSIDIAN)) {
            abortar(c, owner, "el marco del portal no ha quedado bien");
            return;
        }
        Vec3 cara = Vec3.atCenterOf(base).add(0, 0.5, 0);
        Vec3 ojos = mia.getEyePosition();
        if (ojos.distanceToSqr(cara) > 12.0 || !MiaRuta.ver(nivel, ojos, cara.add(0, 0.2, 0))) {
            BlockPos delante = base.relative(st.frente, -2);
            MiaManager.navegar(c, mia, ahora, delante, p -> p.distSqr(base) >= 2 && p.distSqr(base) <= 8, false);
            return;
        }
        if (ahora < st.espera) return;
        st.espera = ahora + 20;
        InteractionHand mano;
        if (mia.getMainHandItem().is(Items.FLINT_AND_STEEL)) mano = InteractionHand.MAIN_HAND;
        else if (mia.getOffhandItem().is(Items.FLINT_AND_STEEL)) mano = InteractionHand.OFF_HAND;
        else {
            int j = MiaObras.buscar(mia, Items.FLINT_AND_STEEL);
            if (j >= 0) MiaObras.cambiar(mia, EquipmentSlot.MAINHAND, j);
            else abortar(c, owner, "he perdido el mechero");
            return;
        }
        if (mia.isUsingItem()) mia.stopUsingItem();
        mia.lookAt(EntityAnchorArgument.Anchor.EYES, cara);
        mia.gameMode.useItemOn(mia, nivel, mia.getItemInHand(mano), mano, new BlockHitResult(cara, Direction.UP, base, false));
        mia.brazo(mano);
        st.encendidos++;
        BlockPos dentro = base.above();
        if (nivel.getBlockState(dentro).is(Blocks.NETHER_PORTAL)) {
            st.interior = dentro;
            st.listo = true;
        } else if (st.encendidos >= 4) {
            abortar(c, owner, "no consigo encender el portal");
        }
    }

    private static void entrar(MiaManager.Companion c, MiaPlayer mia, ServerPlayer owner, MiaMemory.Data mem,
                               ServerLevel nivel, Estado st, long ahora) {
        BlockPos meta = st.interior;
        if (!nivel.getBlockState(meta).is(Blocks.NETHER_PORTAL)) { // se apagó o no era un portal de verdad
            st.listo = false;
            st.interior = null;
            if (++st.intentos > 2 || !st.construido) abortar(c, owner, "el portal no se mantiene encendido");
            return;
        }
        if (st.entrarIni == 0) st.entrarIni = ahora;
        if (ahora - st.entrarIni > 900) {
            abortar(c, owner, "no consigo meterme en el portal");
            return;
        }
        int r = MiaManager.navegar(c, mia, ahora, meta, p -> p.equals(meta), false);
        if (r == MiaManager.LLEGO && !st.registrado) { // ya está dentro: se queda quieta hasta que el portal la lleve
            st.registrado = true;
            if (mem.lugares.size() < 40 || mem.lugares.containsKey("portal al Nether")) {
                mem.lugares.put("portal al Nether", meta.getX() + " " + meta.getY() + " " + meta.getZ() + " (Overworld)");
            }
            MiaManager.guardarMemoria();
        }
    }

    private static void abortar(MiaManager.Companion c, ServerPlayer owner, String motivo) {
        c.nether = null;
        MiaManager.decir(owner, "Lo del portal al Nether no me sale: " + motivo + ".");
        MiaManager.terminarTarea(c, "has dejado el portal al Nether: " + motivo);
    }
}
