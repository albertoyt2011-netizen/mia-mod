package com.mia;

import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;

/** Cuando le falta algo, sale a buscar la materia prima como un jugador. */
final class MiaRecursos {
    record Fuente(Predicate<BlockState> bloque, Predicate<ItemStack> recoge, int cantidad, boolean pico) {}

    private static final Item[] PICOS = {Items.NETHERITE_PICKAXE, Items.DIAMOND_PICKAXE, Items.IRON_PICKAXE,
        Items.STONE_PICKAXE, Items.GOLDEN_PICKAXE, Items.WOODEN_PICKAXE};
    private static final String[] MADERAS = {"dark_oak", "pale_oak", "oak", "spruce", "birch", "jungle", "acacia",
        "mangrove", "cherry"};

    private MiaRecursos() {}

    private static String id(ItemStack s) {
        return BuiltInRegistries.ITEM.getKey(s.getItem()).getPath();
    }

    private static int contar(MiaPlayer mia, Predicate<ItemStack> cual) {
        int n = 0;
        var inv = mia.getInventory();
        for (int i = 0; i < 36; i++) if (!inv.getItem(i).isEmpty() && cual.test(inv.getItem(i))) n += inv.getItem(i).getCount();
        return n;
    }

    private static Fuente troncos(String madera) {
        Predicate<ItemStack> cuenta = s -> madera == null
            ? id(s).endsWith("_log") : id(s).equals(madera + "_log");
        return new Fuente(b -> b.is(BlockTags.LOGS)
            && (madera == null || BuiltInRegistries.BLOCK.getKey(b.getBlock()).getPath().equals(madera + "_log")),
            cuenta, 6, false);
    }

    private static Fuente piedra() {
        return new Fuente(b -> b.is(Blocks.STONE) || b.is(Blocks.COBBLESTONE),
            s -> s.is(Items.COBBLESTONE), 12, true);
    }

    private static Fuente carbon() {
        return new Fuente(b -> b.is(Blocks.COAL_ORE) || b.is(Blocks.DEEPSLATE_COAL_ORE), s -> s.is(Items.COAL), 3, true);
    }

    /** Qué tiene que ir a buscar para conseguir ese objeto, o null si no sabe. */
    private static Fuente fuente(MiaPlayer mia, Item item) {
        String n = BuiltInRegistries.ITEM.getKey(item).getPath();
        if (n.contains("glass")) {
            if (contar(mia, s -> s.is(Items.SAND)) == 0) {
                return new Fuente(b -> b.is(Blocks.SAND), s -> s.is(Items.SAND), 12, false);
            }
            if (MiaCraft.fabricar(mia, Items.FURNACE, contar(mia, s -> s.is(Items.FURNACE)) > 0 ? 0 : 1) == 0
                    && contar(mia, s -> s.is(Items.FURNACE)) == 0) return piedra();
            return troncos(null); // combustible
        }
        if (n.equals("torch")) return contar(mia, s -> s.is(Items.COAL) || s.is(Items.CHARCOAL)) == 0 ? carbon() : troncos(null);
        if (n.startsWith("stone_") && (n.endsWith("_pickaxe") || n.endsWith("_axe") || n.endsWith("_sword")
                || n.endsWith("_shovel") || n.endsWith("_hoe"))) {
            return contar(mia, s -> s.is(Items.COBBLESTONE)) < 3 ? piedra() : troncos(null);
        }
        if (n.equals("furnace") || n.startsWith("cobblestone")) return piedra();
        for (String m : MADERAS) if (n.startsWith(m + "_")) return troncos(m);
        if (n.startsWith("wooden_") || n.equals("chest") || n.equals("crafting_table") || n.equals("ladder")
                || n.equals("stick") || n.equals("bowl")) return troncos(null);
        if (n.equals("dirt")) return new Fuente(b -> b.is(Blocks.DIRT) || b.is(Blocks.GRASS_BLOCK), s -> s.is(Items.DIRT), 16, false);
        if (n.equals("sand")) return new Fuente(b -> b.is(Blocks.SAND), s -> s.is(Items.SAND), 16, false);
        return null;
    }

    /** Funde arena en cristal si tiene horno y combustible (carbón: 8, tronco: 1). */
    private static boolean fundir(MiaPlayer mia) {
        var inv = mia.getInventory();
        if (contar(mia, s -> s.is(Items.FURNACE)) == 0) return false;
        ItemStack arena = null, fuego = null;
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getItem(i);
            if (s.is(Items.SAND)) arena = s;
            else if (s.is(Items.COAL) || s.is(Items.CHARCOAL) || (fuego == null && id(s).endsWith("_log"))) fuego = s;
        }
        if (arena == null || fuego == null) return false;
        int n = Math.min(arena.getCount(), fuego.is(Items.COAL) || fuego.is(Items.CHARCOAL) ? 8 : 1);
        arena.shrink(n);
        fuego.shrink(1);
        inv.add(new ItemStack(Items.GLASS, n));
        return true;
    }

    /** Empieza a buscar lo necesario para 'item'. false si no sabe o ya lo intentó demasiado. */
    static boolean empezar(MiaManager.Companion c, Item item) {
        MiaPlayer mia = c.mia;
        if (c.viajes.merge(item, 1, Integer::sum) > 12) return false;
        if (BuiltInRegistries.ITEM.getKey(item).getPath().contains("glass") && fundir(mia)) return true;
        Fuente f = fuente(mia, item);
        if (f == null) return false;
        if (f.pico() && contar(mia, s -> id(s).endsWith("_pickaxe")) == 0
                && MiaCraft.fabricar(mia, Items.WOODEN_PICKAXE, 1) == 0) f = troncos(null); // primero madera para el pico
        c.fuente = f;
        c.falta = item;
        c.meta = contar(mia, f.recoge()) + f.cantidad();
        c.tarea = "buscar";
        c.veta = null;
        c.buscaIni = 0;
        c.ignorados.clear();
        c.exploraMeta = null;
        c.exploraIntentos = 0;
        c.faltaAviso = "me falta " + new ItemStack(item).getHoverName().getString() + ", voy a buscar materiales";
        MiaManager.limpiarRuta(c);
        return true;
    }

    static void buscar(MiaManager.Companion c, ServerPlayer owner, long ahora) {
        MiaPlayer mia = c.mia;
        ServerLevel nivel = (ServerLevel) mia.level();
        Fuente f = c.fuente;
        if (c.buscaIni == 0) c.buscaIni = ahora;
        if (owner.level() != nivel || f == null || ahora - c.buscaIni > 2400) {
            volver(c, owner, false);
            return;
        }
        if (contar(mia, f.recoge()) >= c.meta) {
            volver(c, owner, true);
            return;
        }
        if (ahora % 20 == 0 && f.pico()) MiaManager.equiparMano(mia, PICOS);

        if (c.veta != null && !f.bloque().test(nivel.getBlockState(c.veta))) c.veta = null;
        if (c.veta == null && ahora < c.recogerHasta) { // recoge lo que cayó
            ItemEntity caido = MiaManager.dropCercano(nivel, mia);
            if (caido != null && mia.distanceTo(caido) > 1.0F) {
                BlockPos p = caido.blockPosition();
                MiaManager.navegar(c, mia, ahora, p, q -> q.distSqr(p) <= 2, false);
                return;
            }
        }
        if (c.veta == null) {
            if (ahora % 10 != 0) return;
            c.veta = visible(c, nivel, f);
            if (c.veta == null) {
                if (c.exploraIntentos >= 8) volver(c, owner, false);
                else MiaManager.explorar(c, mia, ahora);
                return;
            }
        }

        BlockPos pos = c.veta;
        Vec3 centro = Vec3.atCenterOf(pos), ojos = mia.getEyePosition();
        if (ojos.distanceToSqr(centro) <= 16) {
            mia.lookAt(EntityAnchorArgument.Anchor.EYES, centro);
            BlockHitResult golpe = nivel.clip(new ClipContext(ojos, centro,
                ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, mia));
            BlockPos toca = golpe.getType() == HitResult.Type.MISS ? pos : golpe.getBlockPos();
            if (MiaRuta.ver(nivel, ojos, centro)) {
                if (MiaObras.picar(c, nivel, toca, ahora) && toca.equals(pos)) {
                    c.veta = null;
                    c.recogerHasta = ahora + 60;
                }
                return;
            }
        }
        int r = MiaManager.navegar(c, mia, ahora, pos, p -> MiaManager.alcanza(nivel, p, centro), false);
        if (r != MiaManager.EN_CAMINO || c.atasco >= 4) {
            c.atasco = 0;
            c.ignorados.add(pos);
            c.veta = null;
        }
    }

    /** El bloque más cercano de esa clase que tiene a la vista y que no puso ella. */
    private static BlockPos visible(MiaManager.Companion c, ServerLevel nivel, Fuente f) {
        BlockPos base = c.mia.blockPosition();
        List<BlockPos> lista = new ArrayList<>();
        for (BlockPos p : BlockPos.betweenClosed(base.offset(-16, -6, -16), base.offset(16, 10, 16))) {
            if (f.bloque().test(nivel.getBlockState(p)) && !c.ignorados.contains(p) && !p.equals(base.below())) {
                lista.add(p.immutable());
            }
        }
        lista.sort(Comparator.comparingDouble(p -> p.distSqr(base)));
        int n = 0;
        for (BlockPos p : lista) {
            if (++n > 60) break;
            String sitio = p.getX() + " " + p.getY() + " " + p.getZ() + " ";
            if (c.registro != null && c.registro.stream().anyMatch(s -> s.startsWith(sitio))) continue;
            if (MiaRuta.ver(nivel, c.mia.getEyePosition(), Vec3.atCenterOf(p))) return p;
        }
        return null;
    }

    /** Vuelve a lo que estaba haciendo: la obra o el objeto que le pidieron. */
    private static void volver(MiaManager.Companion c, ServerPlayer owner, boolean conseguido) {
        Item item = c.falta;
        c.veta = null;
        if (!conseguido && item != null) c.imposibles.add(item);
        MiaManager.limpiarRuta(c);
        if (c.obra != null) {
            c.tarea = "construir";
            c.obraIntento = 0;
        } else if (c.encargo != null) {
            if (MiaCraft.fabricar(c.mia, c.encargo, c.cantidad) > 0) {
                MiaManager.decir(owner, "Listo, ya fabriqué " + new ItemStack(c.encargo).getHoverName().getString() + ".");
                c.encargo = null;
                MiaManager.terminarTarea(c, "has conseguido los materiales y fabricado lo que te pidieron");
            } else if (!conseguido || !empezar(c, c.encargo)) {
                c.encargo = null;
                MiaManager.terminarTarea(c, "no has conseguido los materiales para fabricarlo");
            }
        } else {
            c.tarea = null;
        }
    }
}
