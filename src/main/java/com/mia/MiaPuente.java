package com.mia;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/** Caídas peligrosas y puentes agachada. */
final class MiaPuente {
    private static final Item[] BLOQUES = {Items.COBBLESTONE, Items.DIRT, Items.COBBLED_DEEPSLATE, Items.NETHERRACK,
        Items.END_STONE, Items.STONE, Items.OAK_PLANKS, Items.SPRUCE_PLANKS, Items.BIRCH_PLANKS};

    private MiaPuente() {}

    /** true si caer por esa casilla hace daño: más de 3 bloques, lava o vacío. */
    static boolean caida(Level nivel, BlockPos pies) {
        for (int i = 0; i <= 4; i++) {
            BlockPos p = i == 0 ? pies : pies.below(i);
            if (nivel.getFluidState(p).is(FluidTags.LAVA)) return true;
            if (!nivel.getFluidState(p).isEmpty()) return false; // agua: no pasa nada
            if (!nivel.getBlockState(p).getCollisionShape(nivel, p).isEmpty()) return false;
        }
        return true;
    }

    /** Pone el siguiente bloque hacia 'meta' y avanza agachada. Devuelve true si está puenteando. */
    static boolean puente(MiaPlayer mia, BlockPos meta, boolean gratis) {
        ServerLevel nivel = (ServerLevel) mia.level();
        if (!mia.onGround()) return false;
        BlockPos pies = mia.blockPosition();
        int dx = meta.getX() - pies.getX(), dz = meta.getZ() - pies.getZ();
        if (Math.abs(dx) + Math.abs(dz) <= 2 || meta.getY() < pies.getY() - 3 || meta.getY() > pies.getY() + 1) return false;
        Direction dir = Math.abs(dx) >= Math.abs(dz)
            ? (dx > 0 ? Direction.EAST : Direction.WEST) : (dz > 0 ? Direction.SOUTH : Direction.NORTH);
        BlockPos delante = pies.relative(dir);
        // si ya asoma sobre el vacío, primero el bloque de debajo de sus pies
        BlockPos hueco = caida(nivel, pies) ? pies.below() : caida(nivel, delante) ? delante.below() : null;
        if (hueco == null) return false;
        if (!nivel.getBlockState(delante).getCollisionShape(nivel, delante).isEmpty()) return false;
        if (!poner(mia, hueco, gratis)) return false;
        mia.caminarRuta(Vec3.atBottomCenterOf(delante), false);
        mia.setShiftKeyDown(true);
        return true;
    }

    private static boolean poner(MiaPlayer mia, BlockPos pos, boolean gratis) {
        if (mia.isUsingItem()) mia.stopUsingItem();
        for (Item item : BLOQUES) {
            int j = MiaObras.buscar(mia, item);
            if (j < 0 && !mia.getMainHandItem().is(item)) continue;
            if (!mia.getMainHandItem().is(item)) MiaObras.cambiar(mia, EquipmentSlot.MAINHAND, j);
            return MiaObras.colocar(mia, pos, InteractionHand.MAIN_HAND);
        }
        if (!gratis) return false;
        ItemStack antes = mia.getMainHandItem().copy();
        mia.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.COBBLESTONE));
        boolean puesto = MiaObras.colocar(mia, pos, InteractionHand.MAIN_HAND);
        mia.setItemSlot(EquipmentSlot.MAINHAND, antes);
        return puesto;
    }

    /** Lo que se le cuenta a la IA del terreno que la rodea. */
    static String entorno(MiaPlayer mia) {
        StringBuilder sb = new StringBuilder();
        String[] nombres = {"norte", "sur", "este", "oeste"};
        Direction[] dirs = {Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST};
        for (int k = 0; k < 4; k++) {
            for (int i = 1; i <= 4; i++) {
                BlockPos p = mia.blockPosition().relative(dirs[k], i);
                if (!mia.level().getBlockState(p).getCollisionShape(mia.level(), p).isEmpty()) break;
                if (caida(mia.level(), p)) {
                    sb.append("caída peligrosa o vacío al ").append(nombres[k]).append(" a ").append(i).append(" bloques; ");
                    break;
                }
            }
        }
        return sb.length() == 0 ? "sin caídas peligrosas cerca" : sb.toString();
    }
}
