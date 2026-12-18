package com.mia;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.phys.AABB;

import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Tras morir, vuelve al sitio donde cayó su botín y lo recoge antes de que desaparezca (5 minutos). */
final class MiaBotin {
    static final class Estado {
        BlockPos meta;
        long ini, vacioDesde;
        boolean alli;
        int antes, fallos;
        final Map<Integer, Integer> intentos = new HashMap<>(); // objeto -> veces que se atascó yendo a por él
        final Set<Integer> imposibles = new HashSet<>();        // los que ya da por perdidos
    }

    private MiaBotin() {}

    private static int cuenta(MiaPlayer mia) {
        int n = 0;
        var inv = mia.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) if (!inv.getItem(i).isEmpty()) n++;
        return n;
    }

    private static boolean lava(ServerLevel nivel, BlockPos p, int r) {
        for (BlockPos q : BlockPos.betweenClosed(p.offset(-r, -r, -r), p.offset(r, r, r))) {
            if (nivel.hasChunkAt(q) && nivel.getFluidState(q).is(FluidTags.LAVA)) return true;
        }
        return false;
    }

    /** Empieza a ir a por sus cosas. false si no puede o no merece la pena. */
    static boolean iniciar(MiaManager.Companion c, ServerPlayer owner, MiaMemory.Data mem, long ahora, boolean manual) {
        MiaPlayer mia = c.mia;
        ServerLevel nivel = (ServerLevel) mia.level();
        if (mem.lugarMuerte.isBlank()) {
            if (manual) MiaManager.decir(owner, "No tengo anotado ningún sitio donde haya muerto con cosas.");
            return false;
        }
        BlockPos p = MiaLugar.pos(mem.lugarMuerte);
        String motivo = null;
        if (p == null) motivo = "";
        else if (!MiaLugar.mismaDim(mem.lugarMuerte, nivel)) motivo = "Morí en otra dimensión: desde aquí no puedo ir.";
        else if (p.getY() < -64) motivo = "Caí al vacío: mis cosas ya no están.";
        else if (lava(nivel, p, 3)) motivo = "Morí junto a lava: no me juego otra vida por unas cosas.";
        else if (Math.sqrt(p.distSqr(mia.blockPosition())) > 600) motivo = "Está demasiado lejos para llegar a tiempo.";
        if (motivo != null) {
            if (manual && !motivo.isEmpty()) MiaManager.decir(owner, motivo);
            if (!"Morí en otra dimensión: desde aquí no puedo ir.".equals(motivo)) mem.lugarMuerte = "";
            return false;
        }
        Estado st = new Estado();
        st.meta = p;
        st.ini = ahora;
        st.antes = cuenta(mia);
        c.botin = st;
        c.tarea = "botin";
        c.objetivo = null;
        MiaManager.limpiarRuta(c);
        MiaManager.decir(owner, "Voy a por mis cosas: caí en " + p.getX() + " " + p.getY() + " " + p.getZ() + ".");
        return true;
    }

    static void tick(MiaManager.Companion c, MiaPlayer mia, MiaMemory.Data mem, long ahora) {
        Estado st = c.botin;
        if (st == null) {
            c.tarea = null;
            return;
        }
        ServerLevel nivel = (ServerLevel) mia.level();
        if (ahora - st.ini > 6000) { // los objetos desaparecen a los 5 minutos
            fin(c, mem, "no has llegado a tiempo a recoger tus cosas");
            return;
        }
        BlockPos m = st.meta;
        if (!st.alli) {
            if (mia.blockPosition().distSqr(m) <= 36) {
                st.alli = true;
                st.vacioDesde = ahora;
            } else {
                MiaManager.navegar(c, mia, ahora, m, p -> p.distSqr(m) <= 25, true);
                if (c.atasco >= 8) fin(c, mem, "no consigues llegar hasta donde moriste");
                return;
            }
        }
        if (lava(nivel, m, 3)) {
            fin(c, mem, "donde moriste hay lava y no es seguro acercarse");
            return;
        }
        // todo lo que haya cerca (radio amplio: el botín rueda, cae por huecos y flota en el agua)
        List<ItemEntity> items = nivel.getEntitiesOfClass(ItemEntity.class, new AABB(m).inflate(24),
            e -> e.isAlive() && !st.imposibles.contains(e.getId()) && !lava(nivel, e.blockPosition(), 2));
        ItemEntity cerca = items.stream().min(Comparator.comparingDouble(e -> e.distanceToSqr(mia))).orElse(null);
        if (cerca != null) {
            st.vacioDesde = ahora;
            if (MiaManager.recogerItem(c, mia, ahora, cerca)) {
                int id = cerca.getId();
                if (c.atasco >= 4) {
                    // algo le cierra el paso: lo pica; si no puede, lo intenta unas veces y lo da por perdido
                    if (!MiaMinar.abrirHacia(c, mia, nivel, cerca.position(), ahora)) {
                        c.atasco = 0;
                        if (st.intentos.merge(id, 1, Integer::sum) >= 3) st.imposibles.add(id);
                    }
                }
            }
            return;
        }
        // acaba cuando lleva 10 segundos sin ver nada más que recoger
        if (ahora - st.vacioDesde > 200) {
            String resto = st.imposibles.isEmpty() ? "ya no queda nada más que recoger donde moriste"
                : "algunas de tus cosas no se pueden alcanzar";
            fin(c, mem, resto);
        }
    }

    private static void fin(MiaManager.Companion c, MiaMemory.Data mem, String texto) {
        Estado st = c.botin;
        boolean recuperado = st != null && cuenta(c.mia) > st.antes;
        c.botin = null;
        mem.lugarMuerte = "";
        mem.addSuceso(recuperado ? "recuperaste tus cosas tras morir" : "no recuperaste tus cosas tras morir");
        MiaManager.guardarMemoria();
        MiaManager.terminarTarea(c, recuperado ? "has recuperado tus cosas donde moriste" : texto);
    }
}
