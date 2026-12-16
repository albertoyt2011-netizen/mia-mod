package com.mia;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.display.SlotDisplayContext;
import net.minecraft.world.level.block.Blocks;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Fabrica con las recetas del juego, haciendo antes las piezas intermedias (tablones, palos...). */
final class MiaCraft {
    private record Receta(CraftingRecipe datos, ItemStack sale) {}

    private final MiaPlayer mia;
    private final Map<Item, List<Receta>> recetas = new HashMap<>();
    private List<ItemStack> mochila = new ArrayList<>(); // copia: solo se aplica si todo sale bien
    private int intentos = 4000;

    private MiaCraft(MiaPlayer mia) {
        this.mia = mia;
        ServerLevel nivel = (ServerLevel) mia.level();
        var contexto = SlotDisplayContext.fromLevel(nivel);
        for (RecipeHolder<?> h : nivel.getServer().getRecipeManager().getRecipes()) {
            if (!(h.value() instanceof CraftingRecipe r) || r.display().isEmpty()) continue;
            ItemStack sale = r.display().get(0).result().resolveForFirstStack(contexto);
            if (!sale.isEmpty()) recetas.computeIfAbsent(sale.getItem(), k -> new ArrayList<>()).add(new Receta(r, sale));
        }
        for (int i = 0; i < 36; i++) mochila.add(mia.getInventory().getItem(i).copy());
    }

    /** Fabrica al menos 'cantidad'. Devuelve cuántos ha conseguido hacer. */
    static int fabricar(MiaPlayer mia, Item item, int cantidad) {
        MiaCraft taller = new MiaCraft(mia);
        int hechos = 0;
        while (hechos < cantidad) {
            List<ItemStack> antes = taller.copia();
            taller.intentos = 4000;
            int n = taller.una(item, new HashSet<>());
            if (n == 0) {
                taller.mochila = antes;
                break;
            }
            hechos += n;
        }
        if (hechos > 0) for (int i = 0; i < 36; i++) mia.getInventory().setItem(i, taller.mochila.get(i));
        return hechos;
    }

    private List<ItemStack> copia() {
        List<ItemStack> l = new ArrayList<>();
        for (ItemStack s : mochila) l.add(s.copy());
        return l;
    }

    /** Aplica una receta de 'item'. Devuelve cuántos salen, o 0 si no se puede. */
    private int una(Item item, Set<Item> enCurso) {
        if (enCurso.size() > 4 || !enCurso.add(item)) return 0; // evita bucles lingote <-> bloque
        try {
            for (Receta r : recetas.getOrDefault(item, List.of())) {
                if (--intentos < 0) return 0;
                List<ItemStack> antes = copia();
                if (preparar(r, enCurso) && meter(r.sale().copy())) return r.sale().getCount();
                mochila = antes;
            }
            return 0;
        } finally {
            enCurso.remove(item);
        }
    }

    private boolean preparar(Receta r, Set<Item> enCurso) {
        List<Ingredient> piezas = r.datos().placementInfo().ingredients();
        if (piezas.isEmpty()) return false;
        boolean grande = r.datos() instanceof ShapedRecipe s ? s.getWidth() > 2 || s.getHeight() > 2 : piezas.size() > 4;
        if (grande && !hayMesa() && una(Items.CRAFTING_TABLE, enCurso) == 0) return false;
        for (Ingredient pieza : piezas) {
            if (gastar(pieza)) continue;
            boolean hecha = false;
            for (var opcion : pieza.items().toList()) {
                if (una(opcion.value(), enCurso) > 0 && gastar(pieza)) {
                    hecha = true;
                    break;
                }
            }
            if (!hecha) return false;
        }
        return true;
    }

    private boolean gastar(Ingredient pieza) {
        for (ItemStack s : mochila) {
            if (s.isEmpty() || s.isDamaged() || s.isEnchanted() || !pieza.test(s)) continue;
            Item usado = s.getItem();
            s.shrink(1);
            // el envase vuelve a la mochila
            if (usado == Items.MILK_BUCKET || usado == Items.WATER_BUCKET) meter(new ItemStack(Items.BUCKET));
            if (usado == Items.HONEY_BOTTLE) meter(new ItemStack(Items.GLASS_BOTTLE));
            return true;
        }
        return false;
    }

    private boolean meter(ItemStack nuevo) {
        for (ItemStack s : mochila) {
            if (ItemStack.isSameItemSameComponents(s, nuevo) && s.getCount() + nuevo.getCount() <= s.getMaxStackSize()) {
                s.grow(nuevo.getCount());
                return true;
            }
        }
        for (int i = 0; i < mochila.size(); i++) {
            if (mochila.get(i).isEmpty()) {
                mochila.set(i, nuevo);
                return true;
            }
        }
        return false;
    }

    /** Lleva una mesa encima o tiene una cerca. */
    private boolean hayMesa() {
        for (ItemStack s : mochila) if (s.is(Items.CRAFTING_TABLE)) return true;
        BlockPos p = mia.blockPosition();
        for (BlockPos q : BlockPos.betweenClosed(p.offset(-4, -2, -4), p.offset(4, 2, 4))) {
            if (mia.level().getBlockState(q).is(Blocks.CRAFTING_TABLE)) return true;
        }
        return false;
    }

    /** Orden de la IA: id en inglés ("stone_pickaxe"). Devuelve lo que pasó de verdad. */
    static String pedir(MiaPlayer mia, String id, int cantidad) {
        String limpio = id.toLowerCase().replace("minecraft:", "").trim().replace(' ', '_');
        for (Item item : BuiltInRegistries.ITEM) {
            if (!BuiltInRegistries.ITEM.getKey(item).getPath().equals(limpio)) continue;
            int n = fabricar(mia, item, Math.max(1, Math.min(64, cantidad)));
            String nombre = new ItemStack(item).getHoverName().getString();
            return n > 0 ? "He fabricado " + n + " " + nombre + "."
                : "No puedo fabricar " + nombre + ": me faltan materiales, espacio o no se hace en mesa.";
        }
        return "No conozco ningún objeto llamado " + limpio + ".";
    }
}
