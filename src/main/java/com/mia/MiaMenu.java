package com.mia;

import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.function.Supplier;

/**
 * Interfaz que se abre al hacer clic derecho sobre Mía (cofre de 6 filas, sin instalar nada en el cliente):
 * fila 1 = estado (vida, armadura, hambre, qué hace); fila 2 = lo que lleva puesto y en las manos;
 * filas 3-6 = su mochila.
 */
public class MiaMenu extends AbstractContainerMenu {
    private static final int HUECOS_MIA = 54;
    private final MiaPlayer mia;
    private final Supplier<String> quehace;

    public MiaMenu(int id, Inventory jugador, MiaPlayer mia, Supplier<String> quehace) {
        super(MenuType.GENERIC_9x6, id);
        this.mia = mia;
        this.quehace = quehace;
        Container nada = new SimpleContainer(1);

        // fila 1: estado (solo se mira)
        addSlot(new EstadoSlot(nada, this::itemVida));
        addSlot(new EstadoSlot(nada, this::itemArmadura));
        addSlot(new EstadoSlot(nada, this::itemHambre));
        addSlot(new EstadoSlot(nada, this::itemTarea));
        for (int i = 4; i < 9; i++) addSlot(new EstadoSlot(nada, MiaMenu::relleno));

        // fila 2: equipo
        addSlot(new EquipoSlot(nada, mia, EquipmentSlot.HEAD, true));
        addSlot(new EquipoSlot(nada, mia, EquipmentSlot.CHEST, true));
        addSlot(new EquipoSlot(nada, mia, EquipmentSlot.LEGS, true));
        addSlot(new EquipoSlot(nada, mia, EquipmentSlot.FEET, true));
        addSlot(new EquipoSlot(nada, mia, EquipmentSlot.OFFHAND, false));
        addSlot(new EquipoSlot(nada, mia, EquipmentSlot.MAINHAND, false));
        for (int i = 15; i < 18; i++) addSlot(new EstadoSlot(nada, MiaMenu::relleno));

        // filas 3-6: mochila de Mía (primero el interior, luego la barra rápida)
        Inventory suya = mia.getInventory();
        for (int i = 9; i < 36; i++) addSlot(new Slot(suya, i, 0, 0));
        for (int i = 0; i < 9; i++) addSlot(new Slot(suya, i, 0, 0));

        // inventario del jugador
        for (int i = 9; i < 36; i++) addSlot(new Slot(jugador, i, 0, 0));
        for (int i = 0; i < 9; i++) addSlot(new Slot(jugador, i, 0, 0));
    }

    @Override
    public ItemStack quickMoveStack(Player jugador, int indice) {
        if (indice < 9 || (indice >= 15 && indice < 18)) return ItemStack.EMPTY; // estado y relleno
        Slot slot = this.slots.get(indice);
        if (slot == null || !slot.hasItem()) return ItemStack.EMPTY;
        ItemStack original = slot.getItem();
        ItemStack copia = original.copy();
        boolean movido;
        if (indice < HUECOS_MIA) {
            movido = moveItemStackTo(original, HUECOS_MIA, HUECOS_MIA + 36, true); // de Mía al jugador
        } else {
            movido = moveItemStackTo(original, 18, HUECOS_MIA, false); // del jugador a la mochila de Mía
        }
        if (!movido) return ItemStack.EMPTY;
        if (original.isEmpty()) slot.setByPlayer(ItemStack.EMPTY);
        else slot.setChanged();
        return copia;
    }

    @Override
    public boolean stillValid(Player jugador) {
        return mia.isAlive() && !mia.isRemoved() && jugador.distanceTo(mia) < 8.0F;
    }

    // ---------- objetos de estado ----------

    private static ItemStack nombrar(ItemStack s, String texto, ChatFormatting color) {
        s.set(DataComponents.CUSTOM_NAME, Component.literal(texto).withStyle(color));
        return s;
    }

    private static ItemStack relleno() {
        return nombrar(new ItemStack(Items.GRAY_STAINED_GLASS_PANE), " ", ChatFormatting.GRAY);
    }

    private ItemStack itemVida() {
        int v = Math.round(mia.getHealth());
        int max = Math.round(mia.getMaxHealth());
        return nombrar(new ItemStack(Items.RED_DYE, Math.max(1, (v + 1) / 2)), "Vida: " + v + "/" + max, ChatFormatting.RED);
    }

    private ItemStack itemArmadura() {
        int a = mia.getArmorValue();
        return nombrar(new ItemStack(Items.IRON_CHESTPLATE, Math.max(1, a)), "Armadura: " + a + "/20", ChatFormatting.AQUA);
    }

    private ItemStack itemHambre() {
        int h = mia.getFoodData().getFoodLevel();
        return nombrar(new ItemStack(Items.COOKED_BEEF, Math.max(1, (h + 1) / 2)), "Hambre: " + h + "/20 (20 = llena)", ChatFormatting.GOLD);
    }

    private ItemStack itemTarea() {
        return nombrar(new ItemStack(Items.COMPASS), "Ahora: " + quehace.get(), ChatFormatting.LIGHT_PURPLE);
    }

    // ---------- huecos ----------

    /** Hueco que solo muestra un objeto calculado: no se puede coger ni poner nada. */
    private static final class EstadoSlot extends Slot {
        private final Supplier<ItemStack> fuente;

        EstadoSlot(Container c, Supplier<ItemStack> fuente) {
            super(c, 0, 0, 0);
            this.fuente = fuente;
        }

        @Override
        public ItemStack getItem() {
            return fuente.get();
        }

        @Override
        public boolean mayPlace(ItemStack s) {
            return false;
        }

        @Override
        public boolean mayPickup(Player p) {
            return false;
        }

        @Override
        public void set(ItemStack s) {
        }

        @Override
        public ItemStack remove(int cantidad) {
            return ItemStack.EMPTY;
        }
    }

    /** Hueco ligado a una pieza de equipo real de Mía (armadura, mano principal o secundaria). */
    private static final class EquipoSlot extends Slot {
        private final MiaPlayer mia;
        private final EquipmentSlot pieza;
        private final boolean armadura;

        EquipoSlot(Container c, MiaPlayer mia, EquipmentSlot pieza, boolean armadura) {
            super(c, 0, 0, 0);
            this.mia = mia;
            this.pieza = pieza;
            this.armadura = armadura;
        }

        @Override
        public ItemStack getItem() {
            return mia.getItemBySlot(pieza);
        }

        @Override
        public void set(ItemStack s) {
            mia.setItemSlot(pieza, s);
        }

        @Override
        public ItemStack remove(int cantidad) {
            return mia.getItemBySlot(pieza).split(cantidad);
        }

        @Override
        public boolean mayPlace(ItemStack s) {
            return !armadura || MiaManager.cabeEn(pieza, s);
        }

        @Override
        public int getMaxStackSize() {
            return armadura ? 1 : super.getMaxStackSize();
        }
    }
}
